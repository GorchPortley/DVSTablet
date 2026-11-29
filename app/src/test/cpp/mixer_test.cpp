// Host unit test for the internal mixer's curves, EQ and render (T-041).
// mixer.cpp has no Android dependencies, so it builds with any C++17
// compiler. From the project root:
//
//   g++ -std=c++17 -O2 -I app/src/main/cpp app/src/test/cpp/mixer_test.cpp
//     app/src/main/cpp/mixer.cpp -o build/mixer_test && build/mixer_test
//
// Exits non-zero on the first failure. Also prints the render cost.

#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

#include "mixer.h"

using tt::Biquad;
using tt::Mixer;

static int g_fail = 0;

static void check(bool ok, const char* what, double got, double want) {
    std::printf("%s %-48s got %10.4f want %10.4f\n", ok ? "ok  " : "FAIL", what, got, want);
    if (!ok) g_fail++;
}

static void near(const char* what, double got, double want, double tol) {
    check(std::fabs(got - want) <= tol, what, got, want);
}

static double db(double lin) { return 20.0 * std::log10(lin); }

int main() {
    // ---- channel fader ----
    near("fader smooth: 0 -> 0", Mixer::faderGain(0.0f, 0.0f), 0.0, 1e-6);
    near("fader smooth: 1 -> 1", Mixer::faderGain(1.0f, 0.0f), 1.0, 1e-6);
    near("fader smooth: 0.5 -> 0.25 (square law)", Mixer::faderGain(0.5f, 0.0f), 0.25, 1e-6);
    near("fader sharp: 0.1 -> full", Mixer::faderGain(0.1f, 1.0f), 1.0, 1e-6);
    near("fader sharp: 0.05 -> 0.25", Mixer::faderGain(0.05f, 1.0f), 0.25, 1e-5);

    // ---- crossfader ----
    near("xf smooth: centre A = -3 dB", Mixer::crossfaderGain(0.5f, 0.0f, 0), std::sqrt(0.5), 1e-5);
    near("xf smooth: centre B = -3 dB", Mixer::crossfaderGain(0.5f, 0.0f, 1), std::sqrt(0.5), 1e-5);
    near("xf smooth: full A, B silent", Mixer::crossfaderGain(0.0f, 0.0f, 1), 0.0, 1e-6);
    near("xf smooth: full A, A unity", Mixer::crossfaderGain(0.0f, 0.0f, 0), 1.0, 1e-6);
    {
        const double a = Mixer::crossfaderGain(0.3f, 0.0f, 0), b = Mixer::crossfaderGain(0.3f, 0.0f, 1);
        near("xf smooth: constant power at 0.3", a * a + b * b, 1.0, 1e-5);
    }
    near("xf cut: centre A full", Mixer::crossfaderGain(0.5f, 1.0f, 0), 1.0, 1e-6);
    near("xf cut: centre B full", Mixer::crossfaderGain(0.5f, 1.0f, 1), 1.0, 1e-6);
    near("xf cut: 0.96 A still full", Mixer::crossfaderGain(0.96f, 1.0f, 0), 1.0, 1e-6);
    near("xf cut: 1.0 A cut", Mixer::crossfaderGain(1.0f, 1.0f, 0), 0.0, 1e-6);

    // ---- EQ knob ----
    near("eq knob 0.5 = 0 dB", Mixer::eqKnobToDb(0.5f), 0.0, 1e-9);
    near("eq knob 1.0 = +6 dB", Mixer::eqKnobToDb(1.0f), 6.0, 1e-9);
    near("eq knob 0.25 = -12 dB", Mixer::eqKnobToDb(0.25f), -12.04, 0.01);
    near("eq knob 0 = kill", Mixer::eqKnobToDb(0.0f), Mixer::kEqKillDb, 1e-9);

    // ---- EQ filters ----
    for (double fs : {44100.0, 48000.0}) {
        std::printf("-- fs %.0f\n", fs);
        const Biquad flatL = Mixer::lowShelf(fs, Mixer::kLowShelfHz, 0.0);
        const Biquad flatM = Mixer::peaking(fs, Mixer::kMidPeakHz, Mixer::kMidQ, 0.0);
        const Biquad flatH = Mixer::highShelf(fs, Mixer::kHighShelfHz, 0.0);
        for (double f : {30.0, 1000.0, 15000.0}) {
            near("flat low shelf is unity", Mixer::magnitude(flatL, f, fs), 1.0, 1e-4);
            near("flat mid peak is unity", Mixer::magnitude(flatM, f, fs), 1.0, 1e-4);
            near("flat high shelf is unity", Mixer::magnitude(flatH, f, fs), 1.0, 1e-4);
        }
        const Biquad boostL = Mixer::lowShelf(fs, Mixer::kLowShelfHz, 6.0);
        near("low +6: 20 Hz ~ +6 dB", db(Mixer::magnitude(boostL, 20.0, fs)), 6.0, 0.5);
        near("low +6: 5 kHz ~ 0 dB", db(Mixer::magnitude(boostL, 5000.0, fs)), 0.0, 0.1);
        const Biquad killL = Mixer::lowShelf(fs, Mixer::kLowShelfHz, Mixer::kEqKillDb);
        check(db(Mixer::magnitude(killL, 20.0, fs)) < -30.0, "low kill: 20 Hz below -30 dB",
              db(Mixer::magnitude(killL, 20.0, fs)), -30.0);
        near("low kill: 5 kHz ~ 0 dB", db(Mixer::magnitude(killL, 5000.0, fs)), 0.0, 0.5);
        const Biquad killM = Mixer::peaking(fs, Mixer::kMidPeakHz, Mixer::kMidQ, Mixer::kEqKillDb);
        near("mid kill: 1 kHz = -40 dB", db(Mixer::magnitude(killM, 1000.0, fs)), -40.0, 0.2);
        near("mid kill: 30 Hz within 1 dB", db(Mixer::magnitude(killM, 30.0, fs)), 0.0, 1.0);
        const Biquad killH = Mixer::highShelf(fs, Mixer::kHighShelfHz, Mixer::kEqKillDb);
        check(db(Mixer::magnitude(killH, 19000.0, fs)) < -20.0, "high kill: 19 kHz below -20 dB",
              db(Mixer::magnitude(killH, 19000.0, fs)), -20.0);
        near("high kill: 100 Hz ~ 0 dB", db(Mixer::magnitude(killH, 100.0, fs)), 0.0, 0.1);
    }

    // ---- soft clip ----
    near("soft clip transparent at 0.5", Mixer::softClip(0.5f), 0.5, 1e-7);
    check(Mixer::softClip(10.0f) < 1.0f, "soft clip of 10 stays below 1", Mixer::softClip(10.0f), 1.0);
    check(Mixer::softClip(-10.0f) > -1.0f, "soft clip of -10 stays above -1", Mixer::softClip(-10.0f), -1.0);

    // ---- render ----
    const unsigned fs = 48000, frames = 192;
    Mixer m;
    m.init(fs);
    std::vector<float> a(frames * 2), b(frames * 2), out(frames * 8);
    for (unsigned f = 0; f < frames; f++) {
        a[f * 2] = a[f * 2 + 1] = 0.25f;  // DC: the EQ is flat at DC when flat
        b[f * 2] = b[f * 2 + 1] = 0.0f;
    }
    const float* chs[2] = {a.data(), b.data()};
    // Default: thru, faders up, flat. Run a few blocks to settle.
    for (int i = 0; i < 4; i++) {
        std::fill(out.begin(), out.end(), 0.0f);
        m.process(chs, 2, frames, out.data(), 8);
    }
    near("render: unity path passes 0.25", out[(frames - 1) * 8], 0.25, 1e-3);
    near("render: cue silent with no PFL", out[(frames - 1) * 8 + 2], 0.0, 1e-6);
    m.setFader(0, 0.5f);
    for (int i = 0; i < 2; i++) {
        std::fill(out.begin(), out.end(), 0.0f);
        m.process(chs, 2, frames, out.data(), 8);
    }
    near("render: fader 0.5 gives 0.25 * 0.25", out[(frames - 1) * 8], 0.0625, 1e-3);
    m.setCue(0, true);
    for (int i = 0; i < 2; i++) {
        std::fill(out.begin(), out.end(), 0.0f);
        m.process(chs, 2, frames, out.data(), 8);
    }
    near("render: PFL is pre-fader", out[(frames - 1) * 8 + 2], 0.25, 1e-3);
    // The ramp: right after a fader jump the first sample is still close
    // to the old value (no zipper step).
    m.setFader(0, 1.0f);
    std::fill(out.begin(), out.end(), 0.0f);
    m.process(chs, 2, frames, out.data(), 8);
    check(out[0] < 0.07f, "render: fader change ramps over the block", out[0], 0.0625);

    // Cost: two channels, full EQ, 48 kHz / 192-frame blocks.
    {
        for (unsigned f = 0; f < frames; f++) {
            a[f * 2] = std::sin(f * 0.1f) * 0.5f;
            b[f * 2 + 1] = std::sin(f * 0.07f) * 0.5f;
        }
        const int blocks = 20000;
        const auto t0 = std::chrono::steady_clock::now();
        for (int i = 0; i < blocks; i++) {
            m.setEq(0, i % 3, (i % 100) / 100.0f);  // keep the coefficient ramps busy
            m.process(chs, 2, frames, out.data(), 8);
        }
        const double us = std::chrono::duration<double, std::micro>(std::chrono::steady_clock::now() - t0).count();
        const double budget = 1e6 * frames / fs;  // 4000 us per block
        std::printf("cost: %.2f us per %u-frame block (budget %.0f us, %.3f%% here)\n", us / blocks,
                    frames, budget, 100.0 * us / blocks / budget);
    }

    std::printf(g_fail ? "%d FAILED\n" : "all passed\n", g_fail);
    return g_fail ? 1 : 0;
}
