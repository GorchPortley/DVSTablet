// Host unit test for the slip mode helpers (T-073): the slip position
// advance and the REL scratch detector. Header-only, so it builds with any
// C++17 compiler. From the project root:
//
//   g++ -std=c++17 -Wall -I app/src/main/cpp app/src/test/cpp/slip_test.cpp
//       -o build/slip_test && build/slip_test
//
// (one command; split here for width). Exits non-zero on any failure.

#include <cmath>
#include <cstdio>

#include "player.h"

using tt::ScratchDetector;
using tt::slipAdvance;

static int g_fail = 0;

static void expect(const char* what, double got, double want, double tol = 1e-9) {
    const bool ok = std::fabs(got - want) < tol;
    std::printf("%s %-56s got %10.5f want %10.5f\n", ok ? "ok  " : "FAIL", what, got, want);
    if (!ok) g_fail++;
}

static void expectTrue(const char* what, bool got) {
    std::printf("%s %s\n", got ? "ok  " : "FAIL", what);
    if (!got) g_fail++;
}

static constexpr double kRate = 48000.0;
static constexpr unsigned kBlock = 192;
static constexpr double kDt = kBlock / kRate;

// Feeds `seconds` of constant `pitch`; returns true if any block scratched.
static bool feed(ScratchDetector& d, double pitch, double seconds, bool* endState = nullptr) {
    bool any = false, s = false;
    for (double t = 0.0; t < seconds; t += kDt) {
        s = d.update(pitch, kDt);
        any = any || s;
    }
    if (endState) *endState = s;
    return any;
}

int main() {
    const double sampleDt = 1.0 / kRate;

    // ---- slip position advance ----
    expect("one second at nominal", slipAdvance(10.0, 1.0, 48000, sampleDt), 11.0);
    expect("one second at +8%", slipAdvance(10.0, 1.08, 48000, sampleDt), 11.08);
    expect("a stopped track stays put", slipAdvance(10.0, 0.0, 48000, sampleDt), 10.0);

    // INT acceptance, in arithmetic: 120 bpm, a 1-beat loop held 4 bars.
    // The track wraps inside the loop while the slip position runs on in
    // blocks; on release it must be exactly 4 bars (8 s) on, on the grid.
    {
        const double firstBeat = 0.25, beat = 0.5;
        const double loopIn = firstBeat + 20 * beat, loopOut = loopIn + beat;
        double track = loopIn + 0.1;  // looped from mid-beat
        double slip = track;
        const unsigned blocks = static_cast<unsigned>(std::lround(8.0 * kRate / kBlock));
        for (unsigned b = 0; b < blocks; b++) {
            track += kBlock * sampleDt;
            if (track >= loopOut) track -= std::floor((track - loopIn) / beat) * beat;
            slip = slipAdvance(slip, 1.0, kBlock, sampleDt);
        }
        expect("loop held 4 bars: resume 8 s later", slip, loopIn + 0.1 + 8.0, 1e-6);
        const double phaseStart = std::fmod(loopIn + 0.1 - firstBeat, beat);
        const double phaseEnd = std::fmod(slip - firstBeat, beat);
        expect("loop held 4 bars: same phase in the beat", phaseEnd, phaseStart, 1e-6);
        expectTrue("loop held 4 bars: track stayed in the loop", track >= loopIn && track < loopOut);
    }

    // ---- scratch detector ----
    {
        ScratchDetector d;
        expectTrue("steady play is not a scratch", !feed(d, 1.0, 1.0));
        expect("nominal follows steady play", d.nominal, 1.0, 1e-3);
        expectTrue("a +8% nudge is not a scratch", !feed(d, 1.08, 0.05));
        feed(d, 1.0, 0.5);
        expectTrue("a direction change is a scratch", d.update(-0.5, kDt));
        expect("nominal frozen at the pre-scratch speed", d.nominal, 1.0, 1e-3);
        feed(d, 2.5, 0.3);
        expect("nominal still frozen mid-scratch", d.nominal, 1.0, 1e-3);
        bool still = false;
        feed(d, 1.0, 0.05, &still);
        expectTrue("released for 50 ms: still a scratch", still);
        feed(d, 1.0, 0.1, &still);
        expectTrue("released for 150 ms: scratch over", !still);
        expectTrue("re-armed at once: a second scratch counts", d.update(0.0, kDt));
    }
    {
        ScratchDetector d;
        feed(d, 1.0, 1.0);
        expectTrue("30% slow-down is a scratch", d.update(0.7, kDt));
    }
    {
        ScratchDetector d;
        feed(d, 1.0, 1.0);
        bool s = false;
        feed(d, 0.85, 0.02, &s);
        expectTrue("15% slow-down is not a scratch", !s);
    }
    {
        ScratchDetector d;
        bool any = false;
        // A motor start: 0 -> 1 over 0.5 s, then steady.
        for (double t = 0.0; t < 0.5; t += kDt) any = d.update(t / 0.5, kDt) || any;
        any = feed(d, 1.0, 1.0) || any;
        expectTrue("a motor start is not a scratch", !any);
    }
    {
        ScratchDetector d;
        feed(d, 1.0, 0.1);
        expectTrue("not armed before settling", !d.update(-1.0, kDt));
    }
    {
        ScratchDetector d;
        feed(d, 1.0, 1.0);
        // Pitch fader moved +6% slowly over 2 s: tracked, not a scratch.
        bool any = false;
        for (double t = 0.0; t < 2.0; t += kDt) any = d.update(1.0 + 0.06 * t / 2.0, kDt) || any;
        any = feed(d, 1.06, 1.0) || any;
        expectTrue("a slow pitch fader move is not a scratch", !any);
        expect("nominal follows the fader", d.nominal, 1.06, 2e-3);
    }
    {
        ScratchDetector d;
        feed(d, 1.0, 1.0);
        // A slow brake by hand: 1 -> 0 over 0.5 s.
        bool any = false;
        for (double t = 0.0; t < 0.5; t += kDt) any = d.update(1.0 - t / 0.5, kDt) || any;
        expectTrue("a slow hand brake is a scratch", any);
        expect("a slow hand brake keeps the nominal speed", d.nominal, 1.0, 1e-2);
    }
    {
        ScratchDetector d;
        feed(d, 1.0, 1.0);
        d.update(0.0, kDt);  // hand on the record
        bool s = false;
        feed(d, 0.0, 2.0, &s);
        expectTrue("record held still stays a scratch", s);
    }

    if (g_fail) std::printf("%d FAILED\n", g_fail);
    else std::printf("all passed\n");
    return g_fail ? 1 : 0;
}
