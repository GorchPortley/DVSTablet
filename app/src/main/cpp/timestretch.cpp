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

// ---- High quality: Signalsmith Stretch -------------------------------------

#include <algorithm>
#include <vector>

#include "signalsmith-stretch/signalsmith-stretch.h"

namespace tt {
namespace {

// presetCheaper (100 ms blocks, 40 ms hop) rather than presetDefault (120 /
// 30 ms): about 0.6x the CPU, and at DJ ratios (+-8-16%) no audible
// difference on the host listening tests. Split computation spreads each
// hop's FFT work over the hop's output samples, so no single audio block
// carries a whole spectrum's worth (one hop is ~10 blocks of 192 frames);
// it costs one hop of extra output latency. Defining TT_HQ_PRESET_DEFAULT
// switches to presetDefault (host benchmark only).
#ifdef TT_HQ_PRESET_DEFAULT
constexpr bool kHqCheaper = false;
#else
constexpr bool kHqCheaper = true;
#endif

// Planar float buffers, in the shape Signalsmith's process() indexes.
struct Planar {
    float* ch[2];
    float* operator[](int c) const { return ch[c]; }
};

}  // namespace

struct HqStretch::Impl {
    // Seeded, so construction does not touch std::random_device (and the
    // host test is repeatable). The engine only draws on it beyond 2x
    // stretch, which key lock never reaches.
    signalsmith::stretch::SignalsmithStretch<float> st{0x7474L};
    std::vector<float> inL, inR;    // input, resampled to the output rate
    std::vector<float> outL, outR;  // one chunk of output
    std::vector<float> oldL, oldR;  // the old stream's tail on a jump
    std::vector<float> bridge;      // one chunk of the bridge, interleaved
    int maxIn = 0;                  // capacity of inL / inR
};

HqStretch::HqStretch() : impl_(new Impl) {}
HqStretch::~HqStretch() = default;

void HqStretch::init(unsigned outRate) {
    outRate_ = outRate ? outRate : 48000;
    Impl& m = *impl_;
    if (kHqCheaper) {
        m.st.presetCheaper(2, static_cast<float>(outRate_), true);
    } else {
        m.st.presetDefault(2, static_cast<float>(outRate_), true);
    }
    // Speed changes tempo only: the input is already at the output rate.
    m.st.setTransposeFactor(1.0f);
    // A restart seeks seekLength() frames; a chunk needs far less, but a
    // catch-up after a slow block may need more.
    m.maxIn = std::max<int>(m.st.seekLength(), static_cast<int>(kChunk) * 4);
    m.inL.assign(m.maxIn, 0.0f);
    m.inR.assign(m.maxIn, 0.0f);
    m.outL.assign(kChunk, 0.0f);
    m.outR.assign(kChunk, 0.0f);
    m.oldL.assign(kJumpFadeFrames, 0.0f);
    m.oldR.assign(kJumpFadeFrames, 0.0f);
    m.bridge.assign(kChunk * 2, 0.0f);
    m.st.reset();
    bridge_.init(outRate_);
    // Host test: whole output ~60 ms after a restart at 48 kHz; one output
    // latency (90 ms) leaves a margin.
    settle_ = static_cast<unsigned>(m.st.outputLatency());
    primed_ = false;
    bridgeLeft_ = xfadeLeft_ = fadeLeft_ = 0;
}

int HqStretch::latencyFrames() const {
    return impl_->st.inputLatency() + impl_->st.outputLatency();
}

void HqStretch::fillInput(const PcmSource& src, double pos, double inc, int count) {
    Impl& m = *impl_;
    for (int i = 0; i < count; i++, pos += inc) {
        double l, r;
        readFrame(src, pos, l, r);
        m.inL[i] = static_cast<float>(l * (1.0 / 32768.0));
        m.inR[i] = static_cast<float>(r * (1.0 / 32768.0));
    }
}

void HqStretch::restart(const PcmSource& src, double inputAt, double inc, double speed) {
    Impl& m = *impl_;
    const int len = std::min(m.st.seekLength(), m.maxIn);
    m.st.reset();
    fillInput(src, inputAt - len * inc, inc, len);
    Planar in{{m.inL.data(), m.inR.data()}};
    m.st.seek(in, len, speed);
    in_ = inputAt;
    primed_ = true;
}

void HqStretch::processTo(const PcmSource& src, double target, double inc, unsigned n,
                          float* outL, float* outR) {
    Impl& m = *impl_;
    // Whole input frames up to the target; the fraction carries over in in_.
    double want = std::floor((target - in_) / inc);
    if (!(want > 0.0)) want = 0.0;
    const int count = static_cast<int>(std::min(want, static_cast<double>(m.maxIn)));
    fillInput(src, in_, inc, count);
    in_ += count * inc;
    Planar in{{m.inL.data(), m.inR.data()}};
    Planar out{{outL, outR}};
    m.st.process(in, count, out, static_cast<int>(n));
}

void HqStretch::render(const PcmSource& src, float* out, unsigned frames, double startSec,
                       double step, double speed, double startVol, double endVol) {
    if (frames == 0) return;
    if (!src.data || src.frames <= 0 || src.rate == 0) {
        std::memset(out, 0, sizeof(float) * frames * 2);
        primed_ = false;
        return;
    }
    Impl& m = *impl_;
    const double rate = static_cast<double>(src.rate);
    const double inc = rate / static_cast<double>(outRate_);  // track frames per input frame
    if (speed < 1.0 - kKeyLockBand) speed = 1.0 - kKeyLockBand;
    if (speed > 1.0 + kKeyLockBand) speed = 1.0 + kKeyLockBand;
    // How far ahead of the playhead the input runs, track frames: what
    // comes out now went in this long ago.
    const double lead = (m.st.inputLatency() + speed * m.st.outputLatency()) * inc;

    double head = startSec * rate;
    const double headStep = step * rate;

    const bool jump = primed_ && (std::fabs(startSec - expectSec_) > 0.001 ||
                                  std::fabs(in_ - (head + lead)) > 0.1 * rate);
    if (!primed_ || jump) {
        if (!primed_) {
            // Engage: the caller fades in from the vinyl path.
            bridge_.reset();
            fadeLeft_ = 0;
        } else if (bridgeLeft_ == 0) {
            // Signalsmith was audible: take its next few ms to fade out of
            // (bounded: one short process() call) and start the bridge.
            processTo(src, in_ + speed * kJumpFadeFrames * inc, inc, kJumpFadeFrames,
                      m.oldL.data(), m.oldR.data());
            fadeLeft_ = kJumpFadeFrames;
            fadePos_ = 0;
            bridge_.reset();
        }
        // Otherwise the bridge is playing and crossfades the jump itself.
        restart(src, head + lead, inc, speed);
        bridgeLeft_ = settle_;
        xfadeLeft_ = 0;
    }

    double vol = startVol;
    const double gradient = (endVol - startVol) / frames;
    const float fadeInv = 1.0f / static_cast<float>(kJumpFadeFrames);
    const float xfadeInv = 1.0f / static_cast<float>(kBridgeFadeFrames);
    unsigned done = 0;
    while (done < frames) {
        const unsigned n = std::min(kChunk, frames - done);
        const bool bridging = bridgeLeft_ > 0 || xfadeLeft_ > 0;
        if (bridging) {
            bridge_.render(src, m.bridge.data(), n, head / rate, step, speed, 1.0, 1.0);
        }
        head += headStep * n;
        processTo(src, head + lead, inc, n, m.outL.data(), m.outR.data());

        // Which of the two this chunk plays, decided per chunk.
        bool bridgeOnly = false;
        if (bridgeLeft_ > 0) {
            bridgeOnly = true;
            bridgeLeft_ -= std::min(bridgeLeft_, n);
            if (bridgeLeft_ == 0) xfadeLeft_ = kBridgeFadeFrames;
        } else if (xfadeLeft_ == kBridgeFadeFrames) {
            // Hand-over starts this chunk: measure how the two correlate
            // (left channel), for the fade's level correction.
            float xy = 0.0f, xx = 0.0f, yy = 0.0f;
            for (unsigned s = 0; s < n; s++) {
                const float x = m.bridge[s * 2], y = m.outL[s];
                xy += x * y;
                xx += x * x;
                yy += y * y;
            }
            const float denom = std::sqrt(xx * yy);
            xfadeCorr_ = denom > 1e-9f ? xy / denom : 1.0f;
            xfadeCorr_ = std::max(kMinHandoverCorrelation, std::min(1.0f, xfadeCorr_));
        }

        float* o = out + done * 2;
        for (unsigned s = 0; s < n; s++) {
            float l = m.outL[s], r = m.outR[s];
            if (bridgeOnly) {
                l = m.bridge[s * 2];
                r = m.bridge[s * 2 + 1];
            } else if (xfadeLeft_ > 0) {
                // Linear fade, scaled so the sum of two signals correlating
                // by c keeps its level: g^2 + h^2 + 2ghc = 1.
                float g = (static_cast<float>(kBridgeFadeFrames - xfadeLeft_) + 0.5f) * xfadeInv;
                float h = 1.0f - g;
                const float k = 1.0f / std::sqrt(g * g + h * h + 2.0f * g * h * xfadeCorr_);
                g *= k;
                h *= k;
                l = l * g + m.bridge[s * 2] * h;
                r = r * g + m.bridge[s * 2 + 1] * h;
                xfadeLeft_--;
            }
            if (fadeLeft_ > 0) {
                const float g = (static_cast<float>(fadePos_) + 0.5f) * fadeInv;
                l = l * g + m.oldL[fadePos_] * (1.0f - g);
                r = r * g + m.oldR[fadePos_] * (1.0f - g);
                fadePos_++;
                fadeLeft_--;
            }
            const float k = static_cast<float>(vol);
            o[s * 2] = l * k;
            o[s * 2 + 1] = r * k;
            vol += gradient;
        }
        done += n;
    }
    expectSec_ = startSec + step * frames;
}

}  // namespace tt
