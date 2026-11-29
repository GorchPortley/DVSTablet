#include "mixer.h"

#include <algorithm>
#include <cmath>
#include <complex>
#include <cstring>

namespace tt {

namespace {

constexpr double kPi = 3.14159265358979323846;

float clamp01(float v) { return v < 0.0f ? 0.0f : (v > 1.0f ? 1.0f : v); }

// Anything this small in a filter state is a denormal on its way to zero.
inline float flushTiny(float v) { return std::fabs(v) < 1e-15f ? 0.0f : v; }

Biquad normalise(double b0, double b1, double b2, double a0, double a1, double a2) {
    Biquad q;
    q.b0 = static_cast<float>(b0 / a0);
    q.b1 = static_cast<float>(b1 / a0);
    q.b2 = static_cast<float>(b2 / a0);
    q.a1 = static_cast<float>(a1 / a0);
    q.a2 = static_cast<float>(a2 / a0);
    return q;
}

}  // namespace

// ---- pure helpers -------------------------------------------------------

// Curve 0 is a square law over the whole travel (roughly even in dB); as
// the curve goes towards 1 the channel reaches full level sooner, down to
// the first 10% of the travel.
float Mixer::faderGain(float pos, float curve) {
    pos = clamp01(pos);
    const float w = 1.0f - 0.9f * clamp01(curve);
    if (pos >= w) return 1.0f;
    const float t = pos / w;
    return t * t;
}

// Curve 0 is constant power across the whole travel (-3 dB each in the
// middle). Curve 1 is a scratch cut: both sides stay at full level until the
// last 3% of the travel, where the far side cuts out.
float Mixer::crossfaderGain(float x, float curve, int side) {
    x = clamp01(x);
    const float d = (side == 0) ? x : 1.0f - x;  // travel towards the other side
    const float w = 1.0f - 0.97f * clamp01(curve);
    if (d <= 1.0f - w) return 1.0f;
    const float t = (d - (1.0f - w)) / w;
    return static_cast<float>(std::cos(t * kPi * 0.5));
}

double Mixer::eqKnobToDb(float knob) {
    knob = clamp01(knob);
    if (knob >= 0.5f) return (knob - 0.5) / 0.5 * kEqMaxDb;
    if (knob <= 0.0f) return kEqKillDb;
    // Square-law cut, so the lower half of the knob behaves like a fader
    // and ends in the kill.
    return std::max(kEqKillDb, 40.0 * std::log10(knob / 0.5));
}

// RBJ Audio EQ Cookbook shelves with slope S = 1.
Biquad Mixer::lowShelf(double fs, double f0, double db) {
    const double A = std::pow(10.0, db / 40.0);
    const double w0 = 2.0 * kPi * f0 / fs;
    const double c = std::cos(w0), s = std::sin(w0);
    const double alpha = s / std::sqrt(2.0);
    const double k = 2.0 * std::sqrt(A) * alpha;
    return normalise(A * ((A + 1) - (A - 1) * c + k), 2 * A * ((A - 1) - (A + 1) * c),
                     A * ((A + 1) - (A - 1) * c - k), (A + 1) + (A - 1) * c + k,
                     -2 * ((A - 1) + (A + 1) * c), (A + 1) + (A - 1) * c - k);
}

Biquad Mixer::highShelf(double fs, double f0, double db) {
    const double A = std::pow(10.0, db / 40.0);
    const double w0 = 2.0 * kPi * f0 / fs;
    const double c = std::cos(w0), s = std::sin(w0);
    const double alpha = s / std::sqrt(2.0);
    const double k = 2.0 * std::sqrt(A) * alpha;
    return normalise(A * ((A + 1) + (A - 1) * c + k), -2 * A * ((A - 1) + (A + 1) * c),
                     A * ((A + 1) + (A - 1) * c - k), (A + 1) - (A - 1) * c + k,
                     2 * ((A - 1) - (A + 1) * c), (A + 1) - (A - 1) * c - k);
}

Biquad Mixer::peaking(double fs, double f0, double q, double db) {
    const double A = std::pow(10.0, db / 40.0);
    const double w0 = 2.0 * kPi * f0 / fs;
    const double c = std::cos(w0);
    const double alpha = std::sin(w0) / (2.0 * q);
    return normalise(1 + alpha * A, -2 * c, 1 - alpha * A, 1 + alpha / A, -2 * c, 1 - alpha / A);
}

double Mixer::magnitude(const Biquad& b, double f, double fs) {
    const double w = 2.0 * kPi * f / fs;
    const std::complex<double> z1 = std::polar(1.0, -w), z2 = std::polar(1.0, -2.0 * w);
    const std::complex<double> num = double(b.b0) + double(b.b1) * z1 + double(b.b2) * z2;
    const std::complex<double> den = 1.0 + double(b.a1) * z1 + double(b.a2) * z2;
    return std::abs(num / den);
}

float Mixer::softClip(float x) {
    constexpr float kKnee = 0.8f;
    const float a = std::fabs(x);
    if (a <= kKnee) return x;
    const float s = (a - kKnee) / (1.0f - kKnee);
    const float y = kKnee + (1.0f - kKnee) * s / (1.0f + s);
    return x < 0.0f ? -y : y;
}

// ---- parameters ---------------------------------------------------------

void Mixer::init(unsigned sampleRate) {
    std::lock_guard<std::mutex> lock(uiMutex_);
    sampleRate_ = sampleRate ? sampleRate : 48000;
    masterBus_.assign(kMaxFrames * 2, 0.0f);
    cueBus_.assign(kMaxFrames * 2, 0.0f);
    std::memset(z_, 0, sizeof(z_));
    for (auto& p : peak_) p.store(0.0f, std::memory_order_relaxed);
    publishLocked();
    // Not running yet, so start at the published values instead of ramping
    // to them from the defaults.
    cur_ = target_ = shared_;
    lastSeq_ = seq_.load(std::memory_order_relaxed);
}

void Mixer::publishLocked() {
    const double fs = sampleRate_;
    const double hiHz = std::min(kHighShelfHz, 0.45 * fs);
    Snapshot s;
    const Params& p = params_;
    for (int c = 0; c < kChannels; c++) {
        s.eq[c][0] = lowShelf(fs, kLowShelfHz, eqKnobToDb(p.eq[c][0]));
        s.eq[c][1] = peaking(fs, kMidPeakHz, kMidQ, eqKnobToDb(p.eq[c][1]));
        s.eq[c][2] = highShelf(fs, hiHz, eqKnobToDb(p.eq[c][2]));
        float xf = 1.0f;
        if (p.assign[c] == kAssignA) xf = crossfaderGain(p.xfader, p.xfCurve, 0);
        if (p.assign[c] == kAssignB) xf = crossfaderGain(p.xfader, p.xfCurve, 1);
        s.send[c] = p.trim[c] * faderGain(p.fader[c], p.chCurve) * xf;
        s.pfl[c] = p.cue[c] ? p.trim[c] : 0.0f;
    }
    s.master = p.master;
    s.cueMix = p.cueMix;
    s.cueLevel = p.cueLevel;

    // Seqlock write: odd while the snapshot is being replaced.
    const uint32_t q = seq_.load(std::memory_order_relaxed);
    seq_.store(q + 1, std::memory_order_relaxed);
    std::atomic_thread_fence(std::memory_order_release);
    shared_ = s;
    seq_.store(q + 2, std::memory_order_release);
}

void Mixer::setTrim(int ch, float gain) {
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.trim[clampCh(ch)] = std::max(0.0f, std::min(8.0f, gain));
    publishLocked();
}

void Mixer::setEq(int ch, int band, float knob) {
    if (band < 0 || band >= kBands) return;
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.eq[clampCh(ch)][band] = clamp01(knob);
    publishLocked();
}

void Mixer::setFader(int ch, float pos) {
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.fader[clampCh(ch)] = clamp01(pos);
    publishLocked();
}

void Mixer::setCue(int ch, bool on) {
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.cue[clampCh(ch)] = on;
    publishLocked();
}

void Mixer::setAssign(int ch, int assign) {
    if (assign < kAssignThru || assign > kAssignB) return;
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.assign[clampCh(ch)] = assign;
    publishLocked();
}

void Mixer::setCrossfader(float x) {
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.xfader = clamp01(x);
    publishLocked();
}

void Mixer::setCrossfaderCurve(float c) {
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.xfCurve = clamp01(c);
    publishLocked();
}

void Mixer::setChannelCurve(float c) {
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.chCurve = clamp01(c);
    publishLocked();
}

void Mixer::setMaster(float gain) {
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.master = std::max(0.0f, std::min(4.0f, gain));
    publishLocked();
}

void Mixer::setCueMix(float m) {
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.cueMix = clamp01(m);
    publishLocked();
}

void Mixer::setCueLevel(float gain) {
    std::lock_guard<std::mutex> lock(uiMutex_);
    params_.cueLevel = std::max(0.0f, std::min(4.0f, gain));
    publishLocked();
}

void Mixer::takePeaks(float* dst, int n) {
    for (int i = 0; i < n && i < kChannels + 2; i++) {
        dst[i] = peak_[i].exchange(0.0f, std::memory_order_relaxed);
    }
}

// ---- audio thread -------------------------------------------------------

void Mixer::process(const float* const* ch, int numCh, unsigned frames, float* out,
                    unsigned outChannels) {
    if (frames == 0 || frames > masterBus_.size() / 2 || outChannels < 2) return;
    if (numCh > kChannels) numCh = kChannels;

    // One try per block for a newer snapshot; if a write is in flight or
    // lands during the copy, keep last block's target and pick it up next
    // time.
    const uint32_t s1 = seq_.load(std::memory_order_acquire);
    if (s1 != lastSeq_ && (s1 & 1u) == 0) {
        staging_ = shared_;
        std::atomic_thread_fence(std::memory_order_acquire);
        if (seq_.load(std::memory_order_relaxed) == s1) {
            target_ = staging_;
            lastSeq_ = s1;
        }
    }

    const float inv = 1.0f / static_cast<float>(frames);
    float* mb = masterBus_.data();
    float* cb = cueBus_.data();
    std::memset(mb, 0, sizeof(float) * frames * 2);
    std::memset(cb, 0, sizeof(float) * frames * 2);

    for (int c = 0; c < numCh; c++) {
        const float* x = ch[c];
        if (!x) continue;

        // Coefficients and gains ramp linearly from last block's values to
        // this block's targets. Linear interpolation between two stable
        // biquads stays stable (the a1/a2 stability region is convex).
        float k[kBands][5], dk[kBands][5];
        for (int b = 0; b < kBands; b++) {
            const Biquad& f0 = cur_.eq[c][b];
            const Biquad& f1 = target_.eq[c][b];
            k[b][0] = f0.b0; dk[b][0] = (f1.b0 - f0.b0) * inv;
            k[b][1] = f0.b1; dk[b][1] = (f1.b1 - f0.b1) * inv;
            k[b][2] = f0.b2; dk[b][2] = (f1.b2 - f0.b2) * inv;
            k[b][3] = f0.a1; dk[b][3] = (f1.a1 - f0.a1) * inv;
            k[b][4] = f0.a2; dk[b][4] = (f1.a2 - f0.a2) * inv;
        }
        float gs = cur_.send[c];
        const float dgs = (target_.send[c] - gs) * inv;
        float gp = cur_.pfl[c];
        const float dgp = (target_.pfl[c] - gp) * inv;

        float z[kBands][2][2];
        std::memcpy(z, z_[c], sizeof(z));
        float pk = 0.0f;

        for (unsigned f = 0; f < frames; f++) {
            float l = x[f * 2];
            float r = x[f * 2 + 1];
            for (int b = 0; b < kBands; b++) {
                for (int i = 0; i < 5; i++) k[b][i] += dk[b][i];
                // Transposed direct form II.
                const float yl = k[b][0] * l + z[b][0][0];
                z[b][0][0] = k[b][1] * l - k[b][3] * yl + z[b][0][1];
                z[b][0][1] = k[b][2] * l - k[b][4] * yl;
                const float yr = k[b][0] * r + z[b][1][0];
                z[b][1][0] = k[b][1] * r - k[b][3] * yr + z[b][1][1];
                z[b][1][1] = k[b][2] * r - k[b][4] * yr;
                l = yl;
                r = yr;
            }
            gs += dgs;
            gp += dgp;
            const float sl = l * gs, sr = r * gs;
            mb[f * 2] += sl;
            mb[f * 2 + 1] += sr;
            cb[f * 2] += l * gp;
            cb[f * 2 + 1] += r * gp;
            pk = std::max(pk, std::max(std::fabs(sl), std::fabs(sr)));
        }

        for (int b = 0; b < kBands; b++)
            for (int s = 0; s < 2; s++)
                for (int i = 0; i < 2; i++) z_[c][b][s][i] = flushTiny(z[b][s][i]);
        for (int b = 0; b < kBands; b++) cur_.eq[c][b] = target_.eq[c][b];
        cur_.send[c] = target_.send[c];
        cur_.pfl[c] = target_.pfl[c];
        if (pk > peak_[c].load(std::memory_order_relaxed)) {
            peak_[c].store(pk, std::memory_order_relaxed);
        }
    }

    // Master to pair 0, cue (blended with the master) to pair 1 if present.
    const bool hasCue = outChannels >= 4;
    float gm = cur_.master;
    const float dgm = (target_.master - gm) * inv;
    float mix = cur_.cueMix;
    const float dmix = (target_.cueMix - mix) * inv;
    float lvl = cur_.cueLevel;
    const float dlvl = (target_.cueLevel - lvl) * inv;
    float pkM = 0.0f, pkC = 0.0f;

    for (unsigned f = 0; f < frames; f++) {
        gm += dgm;
        const float ml = mb[f * 2] * gm;
        const float mr = mb[f * 2 + 1] * gm;
        const float ol = softClip(ml), orr = softClip(mr);
        out[f * outChannels] = ol;
        out[f * outChannels + 1] = orr;
        pkM = std::max(pkM, std::max(std::fabs(ol), std::fabs(orr)));
        if (hasCue) {
            mix += dmix;
            lvl += dlvl;
            const float cl = softClip((cb[f * 2] * (1.0f - mix) + ml * mix) * lvl);
            const float cr = softClip((cb[f * 2 + 1] * (1.0f - mix) + mr * mix) * lvl);
            out[f * outChannels + 2] = cl;
            out[f * outChannels + 3] = cr;
            pkC = std::max(pkC, std::max(std::fabs(cl), std::fabs(cr)));
        }
    }
    cur_.master = target_.master;
    cur_.cueMix = target_.cueMix;
    cur_.cueLevel = target_.cueLevel;

    if (pkM > peak_[kChannels].load(std::memory_order_relaxed)) {
        peak_[kChannels].store(pkM, std::memory_order_relaxed);
    }
    if (pkC > peak_[kChannels + 1].load(std::memory_order_relaxed)) {
        peak_[kChannels + 1].store(pkC, std::memory_order_relaxed);
    }
}

}  // namespace tt
