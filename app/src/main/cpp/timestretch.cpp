// TurnTablet - master tempo / key lock (T-074). See timestretch.h.

#include "timestretch.h"

#include <cstring>

namespace tt {
namespace {

// Same Catmull-Rom style cubic as the vinyl path in player.cpp.
inline double cubicInterpolate(const double y[4], double mu) {
    const double a0 = y[3] - y[2] - y[0] + y[1];
    const double a1 = y[0] - y[1] - a0;
    const double a2 = y[2] - y[0];
    const double a3 = y[1];
    const double mu2 = mu * mu;
    return (mu * mu2 * a0) + (mu2 * a1) + (mu * a2) + a3;
}

// Both channels at fractional frame `pos`; silence outside the track.
inline void readFrame(const PcmSource& src, double pos, double& l, double& r) {
    const double fl = std::floor(pos);
    const double mu = pos - fl;
    const int64_t i = static_cast<int64_t>(fl) - 1;
    double wl[4], wr[4];
    if (i >= 0 && i + 3 < src.frames) {
        const int16_t* p = src.data + i * 2;
        for (int q = 0; q < 4; q++) {
            wl[q] = p[q * 2];
            wr[q] = p[q * 2 + 1];
        }
    } else {
        for (int q = 0; q < 4; q++) {
            const int64_t j = i + q;
            const bool in = j >= 0 && j < src.frames;
            wl[q] = in ? src.data[j * 2] : 0.0;
            wr[q] = in ? src.data[j * 2 + 1] : 0.0;
        }
    }
    l = cubicInterpolate(wl, mu);
    r = cubicInterpolate(wr, mu);
}

inline float mono(const int16_t* d, int64_t i) {
    return static_cast<float>(d[i * 2]) + static_cast<float>(d[i * 2 + 1]);
}

}  // namespace

void TimeStretch::init(unsigned outRate) {
    outRate_ = outRate ? outRate : 48000;
    seqFrames_ = static_cast<unsigned>(kSequenceMs * 0.001 * outRate_ + 0.5);
    fadeFrames_ = static_cast<unsigned>(kOverlapMs * 0.001 * outRate_ + 0.5);
    active_ = false;
}

double TimeStretch::bestJoin(const PcmSource& src, double from, double target) const {
    const int64_t seek = static_cast<int64_t>(kSeekMs * 0.001 * src.rate);
    const int64_t len = static_cast<int64_t>(kOverlapMs * 0.001 * src.rate);
    constexpr int64_t kCoarse = 4;  // candidate and sample stride of the first pass
    const int64_t a0 = static_cast<int64_t>(std::floor(from));
    const int64_t t0 = static_cast<int64_t>(std::floor(target));
    const double frac = from - std::floor(from);
    // Near either end of the track there is nothing worth matching: take
    // the playhead as it is.
    if (a0 < 0 || a0 + len > src.frames || t0 - seek - kCoarse < 0 ||
        t0 + seek + kCoarse + len > src.frames) {
        return target;
    }
    const int16_t* d = src.data;
    // Normalised cross-correlation of the old segment's continuation with
    // a candidate start, over one overlap.
    auto score = [&](int64_t c, int64_t stride) {
        float xy = 0.0f, yy = 0.0f;
        for (int64_t i = 0; i < len; i += stride) {
            const float x = mono(d, a0 + i);
            const float y = mono(d, c + i);
            xy += x * y;
            yy += y * y;
        }
        return yy > 0.0f ? xy / std::sqrt(yy) : 0.0f;
    };

    // Coarse pass over the window, then a fine pass around its best. The
    // playhead itself wins ties, so silence does not drift the segments.
    int64_t best = t0;
    float bestScore = score(t0, kCoarse);
    for (int64_t c = t0 - seek; c <= t0 + seek; c += kCoarse) {
        const float s = score(c, kCoarse);
        if (s > bestScore) {
            bestScore = s;
            best = c;
        }
    }
    const int64_t mid = best;
    bestScore = score(mid, 1);
    for (int64_t c = mid - (kCoarse - 1); c <= mid + (kCoarse - 1); c++) {
        if (c == mid) continue;
        const float s = score(c, 1);
        if (s > bestScore) {
            bestScore = s;
            best = c;
        }
    }
    // Keep the old cursor's sub-sample phase.
    return static_cast<double>(best) + frac;
}

void TimeStretch::render(const PcmSource& src, float* out, unsigned frames, double startSec,
                         double step, double speed, double startVol, double endVol) {
    if (frames == 0) return;
    if (!src.data || src.frames <= 0 || src.rate == 0) {
        std::memset(out, 0, sizeof(float) * frames * 2);
        active_ = false;
        return;
    }

    const double rate = static_cast<double>(src.rate);
    const double inc = rate / static_cast<double>(outRate_);  // track frames per output frame
    if (speed < 1.0 - kKeyLockBand) speed = 1.0 - kKeyLockBand;
    if (speed > 1.0 + kKeyLockBand) speed = 1.0 + kKeyLockBand;
    // A segment reads at unit speed while the playhead runs at `speed`, so
    // they drift apart by seq * (speed - 1) over it: start half that ahead
    // and the error averages out to zero.
    const double centre = 0.5 * seqFrames_ * inc * (speed - 1.0);

    double head = startSec * rate;
    const double headStep = step * rate;

    // A seek, loop wrap or needle drop moved the playhead: join to the new
    // place now rather than up to a segment later. Also a guard against the
    // cursor having wandered off the playhead for any other reason.
    bool jump = active_ && (std::fabs(startSec - expectSec_) > 0.001 ||
                            std::fabs(cur_ - (head + centre)) > 0.05 * rate);

    double vol = startVol;
    const double gradient = (endVol - startVol) / frames;
    const double fadeInv = 1.0 / static_cast<double>(fadeFrames_);

    for (unsigned s = 0; s < frames; s++) {
        if (!active_) {
            cur_ = head + centre;
            segLeft_ = seqFrames_;
            fadeLeft_ = 0;
            active_ = true;
        } else if (segLeft_ == 0 || jump) {
            old_ = cur_;
            cur_ = bestJoin(src, old_, head + centre);
            segLeft_ = seqFrames_;
            fadeLeft_ = fadeFrames_;
            jump = false;
        }

        double l, r;
        readFrame(src, cur_, l, r);
        if (fadeLeft_ > 0) {
            const double g = (static_cast<double>(fadeFrames_ - fadeLeft_) + 0.5) * fadeInv;
            double ol, orr;
            readFrame(src, old_, ol, orr);
            l = l * g + ol * (1.0 - g);
            r = r * g + orr * (1.0 - g);
            old_ += inc;
            fadeLeft_--;
        }

        const double k = vol / 32768.0;
        out[s * 2] = static_cast<float>(l * k);
        out[s * 2 + 1] = static_cast<float>(r * k);

        cur_ += inc;
        segLeft_--;
        head += headStep;
        vol += gradient;
    }
    expectSec_ = startSec + step * frames;
}

}  // namespace tt
