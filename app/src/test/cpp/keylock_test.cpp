// Host unit test for master tempo / key lock (T-074): the engage/release
// gate, the speed smoothing, and the stretcher itself (pitch kept, tempo
// followed, no clicks), plus a rough CPU benchmark. Both qualities: the
// WSOLA ("Light") and Signalsmith Stretch ("High", HqStretch: latency
// compensation, pitch by FFT peak, jumps). timestretch.cpp is included
// directly. From the project root:
//
//   g++ -std=c++17 -O2 -Wall -I app/src/main/cpp
//       -I app/src/main/cpp/third_party/signalsmith-stretch/include
//       -I app/src/main/cpp/third_party/signalsmith-linear/include
//       app/src/test/cpp/keylock_test.cpp -o build/keylock_test && build/keylock_test
//
// (one command; split here for width). Exits non-zero on any failure.

#include <chrono>
#include <cmath>
#include <complex>
#include <cstdio>
#include <cstdlib>
#include <vector>

#include "../../main/cpp/timestretch.cpp"

using tt::HqStretch;
using tt::KeyLockGate;
using tt::PcmSource;
using tt::TimeStretch;

static constexpr double kPi = 3.14159265358979323846;
static int g_fail = 0;

static void expectTrue(const char* what, bool got) {
    std::printf("%s %s\n", got ? "ok  " : "FAIL", what);
    if (!got) g_fail++;
}

static void expectNear(const char* what, double got, double want, double tol) {
    const bool ok = std::fabs(got - want) <= tol;
    std::printf("%s %-56s got %10.4f want %10.4f\n", ok ? "ok  " : "FAIL", what, got, want);
    if (!ok) g_fail++;
}

static constexpr unsigned kOut = 48000;
static constexpr unsigned kBlock = 192;
static constexpr double kDt = double(kBlock) / kOut;

// Feeds `seconds` of `speed(t)`; returns the fraction of blocks engaged.
template <class F>
static double feed(KeyLockGate& g, double seconds, bool exact, F speed, bool* last = nullptr) {
    int on = 0, n = 0;
    bool s = false;
    for (double t = 0.0; t < seconds; t += kDt, n++) {
        s = g.update(speed(t), kDt, exact);
        on += s ? 1 : 0;
    }
    if (last) *last = s;
    return n ? double(on) / n : 0.0;
}

static double jitter() { return (std::rand() % 2001 - 1000) / 1000.0; }  // -1..1

// ---- the gate ------------------------------------------------------------

static void gateTests() {
    bool last = false;

    // REL/ABS start: from a standstill the record comes up to speed.
    {
        KeyLockGate g;
        feed(g, 0.1, false, [](double) { return 0.0; });
        expectTrue("stopped: not engaged", !g.on);
        feed(g, 0.12, false, [](double) { return 1.0; }, &last);
        expectTrue("just started: not yet (start-up is vinyl)", !last);
        feed(g, 0.5, false, [](double) { return 1.0; }, &last);
        expectTrue("steady at nominal: engaged", last);
    }

    // Turntable wow (0.3% at 0.55 Hz) and timecode jitter (+-1% per block)
    // must not let go.
    {
        KeyLockGate g;
        std::srand(1);
        feed(g, 1.0, false, [](double) { return 1.08; });
        double minSm = 9, maxSm = -9, minRaw = 9, maxRaw = -9;
        int off = 0;
        for (double t = 0.0; t < 10.0; t += kDt) {
            const double raw = 1.08 + 0.003 * std::sin(2 * kPi * 0.55 * t) + 0.01 * jitter();
            if (!g.update(raw, kDt, false)) off++;
            minSm = std::min(minSm, g.smooth);
            maxSm = std::max(maxSm, g.smooth);
            minRaw = std::min(minRaw, raw);
            maxRaw = std::max(maxRaw, raw);
        }
        expectTrue("wow + jitter at +8%: never lets go", off == 0);
        std::printf("     raw speed spread %.4f, smoothed %.4f\n", maxRaw - minRaw, maxSm - minSm);
        expectTrue("smoothing at least halves the speed spread",
                   (maxSm - minSm) < 0.5 * (maxRaw - minRaw));
        expectNear("smoothed speed centred on the record's", 0.5 * (maxSm + minSm), 1.08, 0.004);

        // A hand on the record: a scratch lets go at once.
        expectTrue("scratch back: lets go", !g.update(-0.8, kDt, false));
        feed(g, 0.1, false, [](double t) { return std::sin(t * 60.0) * 2.0; }, &last);
        expectTrue("scratching: stays vinyl", !last);
        // Letting go: back to nominal, key lock returns after settling.
        feed(g, 0.6, false, [](double) { return 1.08; }, &last);
        expectTrue("released at +8%: engaged again", last);

        // A slow brake to a stop.
        int offAt = -1, i = 0;
        for (double t = 0.0; t < 1.0; t += kDt, i++) {
            const double sp = std::max(0.0, 1.08 - 2.0 * t);
            if (!g.update(sp, kDt, false) && offAt < 0) offAt = i;
        }
        expectTrue("braking to a stop: lets go before 0.75x",
                   offAt >= 0 && 1.08 - 2.0 * offAt * kDt > 0.75);
    }

    // The band.
    {
        KeyLockGate g;
        expectTrue("+30% steady: vinyl", feed(g, 1.0, false, [](double) { return 1.30; }) == 0.0);
        g.reset();
        feed(g, 1.0, false, [](double) { return 1.20; }, &last);
        expectTrue("+20% steady: key locked", last);
        g.reset();
        feed(g, 1.0, false, [](double) { return 0.80; }, &last);
        expectTrue("-20% steady: key locked", last);
        g.reset();
        expectTrue("0.05x (barely moving): vinyl",
                   feed(g, 1.0, false, [](double) { return 0.05; }) == 0.0);
        g.reset();
        expectTrue("reverse play: vinyl", feed(g, 1.0, false, [](double) { return -1.0; }) == 0.0);
    }

    // INT: the speed is the fader; engage at once and follow fader moves.
    {
        KeyLockGate g;
        expectTrue("INT play at +8%: engaged on the first block", g.update(1.08, kDt, true));
        expectTrue("INT fader jump to -8%: stays engaged", g.update(0.92, kDt, true));
        expectTrue("INT paused: vinyl (fades out)", !g.update(0.0, kDt, true));
        expectTrue("INT fader past the band: vinyl", !g.update(1.30, kDt, true));
    }
}

// ---- the stretcher -------------------------------------------------------

static std::vector<int16_t> sine(double hz, double seconds, unsigned rate, double amp) {
    const size_t n = size_t(seconds * rate);
    std::vector<int16_t> v(n * 2);
    for (size_t i = 0; i < n; i++) {
        const int16_t s = int16_t(amp * std::sin(2 * kPi * hz * double(i) / rate));
        v[i * 2] = s;
        v[i * 2 + 1] = s;
    }
    return v;
}

// Renders `seconds` in kBlock blocks from track second `start` at `speed`.
template <class S>
static std::vector<float> run(S& ts, const PcmSource& src, double start, double speed,
                              double seconds) {
    std::vector<float> out;
    float buf[kBlock * 2];
    const double step = speed / kOut;
    double pos = start;
    for (double t = 0.0; t < seconds; t += kDt) {
        ts.render(src, buf, kBlock, pos, step, speed, 1.0, 1.0);
        out.insert(out.end(), buf, buf + kBlock * 2);
        pos += step * kBlock;
    }
    return out;
}

// Frequency from upward zero crossings of the left channel.
static double frequency(const std::vector<float>& v) {
    int crossings = 0;
    size_t first = 0, lastI = 0;
    for (size_t i = 1; i < v.size() / 2; i++) {
        if (v[(i - 1) * 2] < 0.0f && v[i * 2] >= 0.0f) {
            if (!crossings) first = i;
            lastI = i;
            crossings++;
        }
    }
    return crossings > 1 ? (crossings - 1) * double(kOut) / double(lastI - first) : 0.0;
}

static double maxStep(const std::vector<float>& v) {
    double m = 0.0;
    for (size_t i = 1; i < v.size() / 2; i++)
        m = std::max(m, double(std::fabs(v[i * 2] - v[(i - 1) * 2])));
    return m;
}

static void stretchTests() {
    TimeStretch ts;
    ts.init(kOut);

    // Pitch: a 440 Hz tone stays 440 Hz at +8% and -8% (vinyl would be
    // 475 / 405), from a 44.1 kHz track as most files are.
    const unsigned rate = 44100;
    std::vector<int16_t> tone = sine(440.0, 30.0, rate, 16000.0);
    PcmSource src{tone.data(), int64_t(tone.size() / 2), rate};
    for (double speed : {1.08, 0.92, 1.0}) {
        ts.reset();
        const std::vector<float> o = run(ts, src, 5.0, speed, 3.0);
        char what[80];
        std::snprintf(what, sizeof what, "440 Hz tone at %.2fx keeps its pitch", speed);
        expectNear(what, frequency(o), 440.0, 2.0);
        // A clean join on a tone: no step bigger than the tone's own slope
        // (2 pi f A / fs ~ 0.028) by more than half again.
        const double slope = 2 * kPi * 440.0 * (16000.0 / 32768.0) / kOut;
        std::snprintf(what, sizeof what, "no clicks at %.2fx (max step / tone slope)", speed);
        expectNear(what, maxStep(o) / slope, 1.0, 0.5);
    }

    // Tempo and position: clicks every 0.5 s of track, played at +8%, must
    // be heard every 0.463 s, each within the stretcher's +-12 ms of where
    // the playhead says it is (so no latency compensation is needed).
    {
        const size_t n = size_t(30.0 * rate);
        std::vector<int16_t> clicks(n * 2, 0);
        for (double t = 0.5; t < 30.0; t += 0.5) {
            const size_t s = size_t(t * rate);
            for (size_t i = 0; i < 88 && s + i < n; i++) {  // 2 ms of 2 kHz
                const int16_t v = int16_t(20000.0 * std::sin(2 * kPi * 2000.0 * i / rate));
                clicks[(s + i) * 2] = v;
                clicks[(s + i) * 2 + 1] = v;
            }
        }
        PcmSource cs{clicks.data(), int64_t(n), rate};
        for (double speed : {1.08, 0.92}) {
            ts.reset();
            const double start = 3.9;
            const std::vector<float> o = run(ts, cs, start, speed, 8.0);
            double worst = 0.0;
            int found = 0;
            bool inClick = false;
            for (size_t i = 0; i < o.size() / 2; i++) {
                const bool loud = std::fabs(o[i * 2]) > 0.2f;
                if (loud && !inClick) {
                    // Expected: the playhead reaches the click's track time.
                    const double heard = double(i) / kOut;
                    const double trackT = start + heard * speed;
                    const double nearest = std::floor(trackT / 0.5 + 0.5) * 0.5;
                    const double expectAt = (nearest - start) / speed;
                    worst = std::max(worst, std::fabs(heard - expectAt));
                    found++;
                    inClick = true;
                    i += size_t(0.05 * kOut);  // skip the rest of this click
                    continue;
                }
                inClick = loud;
            }
            char what[80];
            std::snprintf(what, sizeof what, "clicks at %.2fx: all heard (count)", speed);
            expectNear(what, found, std::floor((start + 8.0 * speed) / 0.5) - std::floor(start / 0.5),
                       1.0);
            std::snprintf(what, sizeof what, "clicks at %.2fx: worst timing error, ms", speed);
            expectNear(what, worst * 1000.0, 0.0, 12.0);
        }
    }

    // A seek (cue jump, loop wrap) is followed at once, not a segment late.
    {
        ts.reset();
        float buf[kBlock * 2];
        const double step = 1.0 / kOut;
        ts.render(src, buf, kBlock, 5.0, step, 1.0, 1.0, 1.0);
        ts.render(src, buf, kBlock, 5.004, step, 1.0, 1.0, 1.0);
        // Jump 7.0 s later: a 440 Hz tone is periodic, so instead check the
        // stretcher's output stays continuous through the join.
        std::vector<float> o;
        for (int b = 0; b < 50; b++) {
            const double pos = (b == 0 ? 12.0 : 12.0 + b * kBlock * step);
            ts.render(src, buf, kBlock, pos, step, 1.0, 1.0, 1.0);
            o.insert(o.end(), buf, buf + kBlock * 2);
        }
        const double slope = 2 * kPi * 440.0 * (16000.0 / 32768.0) / kOut;
        expectNear("seek: continuous join (max step / tone slope)", maxStep(o) / slope, 1.0, 0.5);
    }

    // Track edges: reading off either end is silence, not a crash.
    {
        ts.reset();
        const std::vector<float> o = run(ts, src, 29.9, 1.08, 0.5);
        expectTrue("past the end: silence", std::fabs(o[o.size() - 2]) < 1e-6f);
        ts.reset();
        const std::vector<float> o2 = run(ts, src, -0.2, 1.0, 0.1);
        expectTrue("before the start: silence", std::fabs(o2[0]) < 1e-6f);
    }
}

// ---- High quality (Signalsmith Stretch) ----------------------------------

// Frequency of the strongest FFT bin of the left channel, from `skip`
// frames in (past any priming), Hann window, parabolic interpolation.
static double fftPeak(const std::vector<float>& v, size_t skip) {
    size_t n = 1;
    while (n * 2 <= v.size() / 2 - skip && n < 65536) n *= 2;
    std::vector<std::complex<double>> a(n);
    for (size_t i = 0; i < n; i++) {
        const double w = 0.5 - 0.5 * std::cos(2 * kPi * i / (n - 1));
        a[i] = v[(skip + i) * 2] * w;
    }
    for (size_t i = 1, j = 0; i < n; i++) {  // bit reversal
        size_t bit = n >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j ^= bit;
        if (i < j) std::swap(a[i], a[j]);
    }
    for (size_t len = 2; len <= n; len <<= 1) {
        const std::complex<double> wl = std::polar(1.0, -2 * kPi / len);
        for (size_t i = 0; i < n; i += len) {
            std::complex<double> w = 1.0;
            for (size_t k = 0; k < len / 2; k++, w *= wl) {
                const std::complex<double> u = a[i + k], t = a[i + k + len / 2] * w;
                a[i + k] = u + t;
                a[i + k + len / 2] = u - t;
            }
        }
    }
    size_t best = 1;
    for (size_t k = 1; k < n / 2 - 1; k++)
        if (std::abs(a[k]) > std::abs(a[best])) best = k;
    const double y0 = std::log(std::abs(a[best - 1]) + 1e-12);
    const double y1 = std::log(std::abs(a[best]) + 1e-12);
    const double y2 = std::log(std::abs(a[best + 1]) + 1e-12);
    const double d = 0.5 * (y0 - y2) / (y0 - 2 * y1 + y2);
    return (best + d) * double(kOut) / n;
}

static double rms(const std::vector<float>& v, size_t from, size_t to) {
    double e = 0.0;
    for (size_t i = from; i < to; i++) e += double(v[i * 2]) * v[i * 2];
    return to > from ? std::sqrt(e / (to - from)) : 0.0;
}

// Clicks (2 ms of 2 kHz) every 0.5 s of track.
static std::vector<int16_t> clickTrack(double seconds, unsigned rate) {
    const size_t n = size_t(seconds * rate);
    std::vector<int16_t> clicks(n * 2, 0);
    for (double t = 0.5; t < seconds; t += 0.5) {
        const size_t s = size_t(t * rate);
        for (size_t i = 0; i < size_t(0.002 * rate) && s + i < n; i++) {
            const int16_t v = int16_t(20000.0 * std::sin(2 * kPi * 2000.0 * i / rate));
            clicks[(s + i) * 2] = v;
            clicks[(s + i) * 2 + 1] = v;
        }
    }
    return clicks;
}

// Onsets of clicks in `o` (rendered from track second `start` at `speed`),
// compared with when the playhead reaches each click: the worst error in
// seconds, and how many were found.
static double clickTiming(const std::vector<float>& o, double start, double speed, int* found) {
    double worst = 0.0;
    *found = 0;
    for (size_t i = 0; i < o.size() / 2; i++) {
        if (std::fabs(o[i * 2]) > 0.2f) {
            const double heard = double(i) / kOut;
            const double trackT = start + heard * speed;
            const double nearest = std::floor(trackT / 0.5 + 0.5) * 0.5;
            const double expectAt = (nearest - start) / speed;
            worst = std::max(worst, std::fabs(heard - expectAt));
            (*found)++;
            i += size_t(0.1 * kOut);  // skip the rest of this click
        }
    }
    return worst;
}

static void hqTests() {
    HqStretch hq;
    hq.init(kOut);
    const int lat = hq.latencyFrames();
    std::printf("     High: latency (input + output) %d frames = %.1f ms, read ahead of the "
                "playhead\n", lat, 1000.0 * lat / kOut);
    expectTrue("High: latency reported (> 0)", lat > 0);

    // Pitch: a 1 kHz tone at 1.08 stays at 1 kHz (vinyl: 1080 Hz), from
    // 48 kHz and 44.1 kHz tracks; and at 0.92.
    for (unsigned rate : {48000u, 44100u}) {
        std::vector<int16_t> tone = sine(1000.0, 30.0, rate, 16000.0);
        PcmSource src{tone.data(), int64_t(tone.size() / 2), rate};
        for (double speed : {1.08, 0.92}) {
            hq.reset();
            const std::vector<float> o = run(hq, src, 5.0, speed, 2.0);
            char what[96];
            std::snprintf(what, sizeof what, "High: 1 kHz at %.2fx (%u Hz track), FFT peak Hz",
                          speed, rate);
            expectNear(what, fftPeak(o, kOut / 4), 1000.0, 1.5);
            // Output from the very first block: priming leaves no gap.
            const double first = rms(o, 0, kBlock), steady = rms(o, kOut, kOut + 4800);
            std::snprintf(what, sizeof what, "High: no gap at engage (%.2fx, %u Hz), rms ratio",
                          speed, rate);
            expectNear(what, first / steady, 1.0, 0.2);
        }
    }

    // Latency compensation: clicks are heard when the playhead reaches
    // them, not ~140 ms later, at both speeds and from both rates.
    for (unsigned rate : {44100u, 48000u}) {
        std::vector<int16_t> clicks = clickTrack(30.0, rate);
        PcmSource cs{clicks.data(), int64_t(clicks.size() / 2), rate};
        for (double speed : {1.08, 0.92, 1.0}) {
            hq.reset();
            const double start = 3.9;
            const std::vector<float> o = run(hq, cs, start, speed, 8.0);
            int found = 0;
            const double worst = clickTiming(o, start, speed, &found);
            char what[96];
            std::snprintf(what, sizeof what, "High clicks at %.2fx (%u Hz): all heard (count)",
                          speed, rate);
            expectNear(what, found,
                       std::floor((start + 8.0 * speed) / 0.5) - std::floor(start / 0.5), 0.0);
            std::snprintf(what, sizeof what, "High clicks at %.2fx (%u Hz): worst timing, ms",
                          speed, rate);
            expectNear(what, worst * 1000.0, 0.0, 3.0);
        }
    }

    // A jump (cue, loop wrap, slip return) is followed at once: after
    // jumping from 5.2 s to 12.2 s the click at 12.5 s is heard 0.3 s
    // later, on time, and nothing of the old place's click at 5.5 s.
    {
        const unsigned rate = 44100;
        std::vector<int16_t> clicks = clickTrack(30.0, rate);
        PcmSource cs{clicks.data(), int64_t(clicks.size() / 2), rate};
        hq.reset();
        run(hq, cs, 5.0, 1.0, 0.2);
        const std::vector<float> after = run(hq, cs, 12.2, 1.0, 1.0);
        int found = 0;
        const double worst = clickTiming(after, 12.2, 1.0, &found);
        expectNear("High jump: clicks after the jump (count)", found, 2.0, 0.0);
        expectNear("High jump: timing after the jump, ms", worst * 1000.0, 0.0, 3.0);
        expectTrue("High jump: first click at +0.3 s", [&] {
            for (size_t i = 0; i < after.size() / 2; i++)
                if (std::fabs(after[i * 2]) > 0.2f) return std::fabs(i - 0.3 * kOut) < 0.003 * kOut;
            return false;
        }());

        // A tone through a jump: the crossfade keeps it continuous.
        std::vector<int16_t> tone = sine(440.0, 30.0, rate, 16000.0);
        PcmSource src{tone.data(), int64_t(tone.size() / 2), rate};
        for (double speed : {1.0, 1.08}) {
        hq.reset();
        std::vector<float> t = run(hq, src, 5.0, speed, 0.5);
        const std::vector<float> t2 = run(hq, src, 12.0013, speed, 0.5);
        t.insert(t.end(), t2.begin(), t2.end());
        const double slope = 2 * kPi * 440.0 * (16000.0 / 32768.0) / kOut;
        char what[96];
        std::snprintf(what, sizeof what, "High jump at %.2fx: continuous (max step / tone slope)",
                      speed);
        expectNear(what, maxStep(std::vector<float>(t.begin() + kOut / 4 * 2, t.end())) / slope,
                   1.0, 0.5);
        // ...and no dip where the bridge (WSOLA) hands over to Signalsmith:
        // the quietest 5 ms window after the jump's own fade (two unrelated
        // phases meet there, as at any cue jump), against the tone's rms.
        double low = 1e9;
        for (size_t w = kOut / 2 + 2 * HqStretch::kJumpFadeFrames; w + 240 < t.size() / 2;
             w += 120)
            low = std::min(low, rms(t, w, w + 240));
        std::snprintf(what, sizeof what, "High hand-over at %.2fx: lowest 5 ms rms / tone rms",
                      speed);
        expectNear(what, low / (16000.0 / 32768.0 / std::sqrt(2.0)), 1.0, 0.25);
        }
    }

    // A speed ride (REL pitch fader, wow): input keeps up with the
    // playhead, so the click timing holds while the speed moves.
    {
        const unsigned rate = 44100;
        std::vector<int16_t> clicks = clickTrack(30.0, rate);
        PcmSource cs{clicks.data(), int64_t(clicks.size() / 2), rate};
        hq.reset();
        std::vector<float> o;
        std::vector<double> head;  // the playhead at each output frame
        float buf[kBlock * 2];
        double pos = 3.9;
        for (double t = 0.0; t < 8.0; t += kDt) {
            const double speed = 1.0 + 0.06 * std::sin(2 * kPi * t / 3.0);
            const double step = speed / kOut;
            hq.render(cs, buf, kBlock, pos, step, speed, 1.0, 1.0);
            o.insert(o.end(), buf, buf + kBlock * 2);
            for (unsigned s = 0; s < kBlock; s++) head.push_back(pos + s * step);
            pos += step * kBlock;
        }
        double worst = 0.0;
        int found = 0;
        for (size_t i = 0; i < head.size(); i++) {
            if (std::fabs(o[i * 2]) > 0.2f) {
                const double nearest = std::floor(head[i] / 0.5 + 0.5) * 0.5;
                worst = std::max(worst, std::fabs(head[i] - nearest));
                found++;
                i += size_t(0.1 * kOut);
            }
        }
        expectTrue("High speed ride +-6%: clicks found", found >= 12);
        expectNear("High speed ride +-6%: worst timing, ms", worst * 1000.0, 0.0, 5.0);
    }

    // Track edges: silence, not a crash.
    {
        std::vector<int16_t> tone = sine(440.0, 30.0, 44100, 16000.0);
        PcmSource src{tone.data(), int64_t(tone.size() / 2), 44100};
        hq.reset();
        const std::vector<float> o = run(hq, src, 29.9, 1.08, 0.5);
        expectTrue("High past the end: silence", std::fabs(o[o.size() - 2]) < 1e-4f);
        hq.reset();
        const std::vector<float> o2 = run(hq, src, -0.5, 1.0, 0.1);
        expectTrue("High before the start: silence", std::fabs(o2[0]) < 1e-4f);
    }
}

// ---- CPU -----------------------------------------------------------------

// Two decks of `S` at +8%, 192-frame blocks: mean and worst block, plus
// the worst block that contains a jump (re-prime).
template <class S>
static void benchStretcher(const char* name, const PcmSource& src, double* meanUs) {
    S a, b;
    a.init(kOut);
    b.init(kOut);
    float buf[kBlock * 2];
    const double seconds = 60.0;
    const int blocks = int(seconds / kDt);
    const double step = 1.08 / kOut;
    volatile float sink = 0.0f;
    double worst = 0.0;
    // Warm up (first render primes).
    a.render(src, buf, kBlock, 10.0, step, 1.08, 1.0, 1.0);
    b.render(src, buf, kBlock, 50.0, step, 1.08, 1.0, 1.0);
    const auto t0 = std::chrono::steady_clock::now();
    for (int i = 1; i <= blocks; i++) {
        const auto tb = std::chrono::steady_clock::now();
        a.render(src, buf, kBlock, 10.0 + i * kBlock * step, step, 1.08, 1.0, 1.0);
        sink = sink + buf[0];
        b.render(src, buf, kBlock, 50.0 + i * kBlock * step, step, 1.08, 1.0, 1.0);
        sink = sink + buf[0];
        worst = std::max(worst, std::chrono::duration<double>(std::chrono::steady_clock::now() - tb).count());
    }
    const double s = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    // Jumps: one deck re-primes in a block (a cue jump / loop wrap).
    double jump = 0.0;
    for (int i = 0; i < 50; i++) {
        const auto tb = std::chrono::steady_clock::now();
        a.render(src, buf, kBlock, 20.0 + i * 1.7, step, 1.08, 1.0, 1.0);
        sink = sink + buf[0];
        b.render(src, buf, kBlock, 50.0 + (blocks + i + 1) * kBlock * step, step, 1.08, 1.0, 1.0);
        jump = std::max(jump, std::chrono::duration<double>(std::chrono::steady_clock::now() - tb).count());
    }
    std::printf("     CPU (this host) %s: two decks key-locked, mean %.2f us, worst %.1f us per "
                "%u-frame block (%.3f%% of real time); worst block with a jump %.1f us\n",
                name, s * 1e6 / blocks, worst * 1e6, kBlock, 100.0 * s / seconds, jump * 1e6);
    *meanUs = s * 1e6 / blocks;
}

static void benchmark() {
    {
        const unsigned rate = 44100;
        std::srand(7);
        std::vector<int16_t> noise(size_t(120.0 * rate) * 2);
        for (auto& s : noise) s = int16_t(std::rand() % 20001 - 10000);
        PcmSource src{noise.data(), int64_t(noise.size() / 2), rate};
        double light = 0.0, high = 0.0;
        benchStretcher<TimeStretch>("Light (WSOLA)", src, &light);
        benchStretcher<HqStretch>("High (Signalsmith)", src, &high);
        std::printf("     CPU: High = %.1fx Light\n", high / light);
    }
    const unsigned rate = 44100;
    std::srand(7);
    std::vector<int16_t> noise(size_t(120.0 * rate) * 2);
    for (auto& s : noise) s = int16_t(std::rand() % 20001 - 10000);
    PcmSource src{noise.data(), int64_t(noise.size() / 2), rate};
    TimeStretch a, b;
    a.init(kOut);
    b.init(kOut);
    float buf[kBlock * 2];
    const double seconds = 60.0;
    const int blocks = int(seconds / kDt);
    const double step = 1.08 / kOut;
    volatile float sink = 0.0f;
    const auto t0 = std::chrono::steady_clock::now();
    for (int i = 0; i < blocks; i++) {
        a.render(src, buf, kBlock, 10.0 + i * kBlock * step, step, 1.08, 1.0, 1.0);
        sink = sink + buf[0];
        b.render(src, buf, kBlock, 50.0 + i * kBlock * step, step, 1.08, 1.0, 1.0);
        sink = sink + buf[0];
    }
    const double s = std::chrono::duration<double>(std::chrono::steady_clock::now() - t0).count();
    std::printf("     CPU (this host): two decks key-locked, %.2f us per %u-frame block, "
                "%.3f%% of real time\n",
                s * 1e6 / blocks, kBlock, 100.0 * s / seconds);

    // The vinyl path's equivalent (one cubic read per frame) for scale.
    const double inc = step * rate;
    const auto t1 = std::chrono::steady_clock::now();
    for (int i = 0; i < blocks; i++) {
        for (int d = 0; d < 2; d++) {
            double pos = (d ? 50.0 : 10.0) * rate + i * kBlock * inc;
            for (unsigned f = 0; f < kBlock; f++, pos += inc) {
                double l, r;
                tt::readFrame(src, pos, l, r);
                buf[f * 2] = float(l / 32768.0);
                buf[f * 2 + 1] = float(r / 32768.0);
            }
            sink = sink + buf[0];
        }
    }
    const double v = std::chrono::duration<double>(std::chrono::steady_clock::now() - t1).count();
    std::printf("     CPU (this host): two decks vinyl-equivalent, %.2f us per block (MT = %.1fx)\n",
                v * 1e6 / blocks, s / v);
}

int main() {
    gateTests();
    stretchTests();
    hqTests();
    benchmark();
    if (g_fail) std::printf("%d FAILED\n", g_fail);
    else std::printf("all passed\n");
    return g_fail ? 1 : 0;
}
