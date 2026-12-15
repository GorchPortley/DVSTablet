// Host unit test for the quantize beat-grid helpers (T-072). Header-only,
// so it builds with any C++17 compiler. From the project root:
//
//   g++ -std=c++17 -Wall -I app/src/main/cpp app/src/test/cpp/quantize_test.cpp
//       -o build/quantize_test && build/quantize_test
//
// (one command; split here for width). Exits non-zero on any failure.

#include <cmath>
#include <cstdio>

#include "player.h"

using tt::nextBeatBoundary;
using tt::snapToBeat;

static int g_fail = 0;

static void expect(const char* what, double got, double want) {
    const bool ok = std::fabs(got - want) < 1e-9;
    std::printf("%s %-52s got %9.4f want %9.4f\n", ok ? "ok  " : "FAIL", what, got, want);
    if (!ok) g_fail++;
}

int main() {
    // 120 bpm: a beat every 0.5 s, first beat at 0.1 s.
    const double fb = 0.1, len = 0.5;

    expect("snap just after a beat -> that beat", snapToBeat(1.15, fb, len), 1.1);
    expect("snap just before a beat -> that beat", snapToBeat(1.55, fb, len), 1.6);
    expect("snap before the first beat -> grid extends back", snapToBeat(0.0, fb, len), 0.1);
    expect("snap before the first beat, far -> negative beat", snapToBeat(-0.3, fb, len), -0.4);
    expect("snap with no grid -> unchanged", snapToBeat(1.234, fb, 0.0), 1.234);

    expect("forward between beats -> next beat", nextBeatBoundary(1.2, true, fb, len), 1.6);
    expect("forward exactly on a beat -> the one after", nextBeatBoundary(1.1, true, fb, len), 1.6);
    expect("forward before first beat -> first beat", nextBeatBoundary(0.0, true, fb, len), 0.1);
    expect("reverse between beats -> previous beat", nextBeatBoundary(1.2, false, fb, len), 1.1);
    expect("reverse exactly on a beat -> the one before", nextBeatBoundary(1.1, false, fb, len), 0.6);

    // The render loop's split: frames to the boundary at a given step.
    const double step = 1.0 / 48000.0;
    const double pos = 1.6 - 100.5 * step;
    const double frames = (nextBeatBoundary(pos, true, fb, len) - pos) / step;
    expect("frames to beat at nominal speed", std::ceil(frames), 101.0);

    if (g_fail) std::printf("%d FAILED\n", g_fail);
    else std::printf("all passed\n");
    return g_fail ? 1 : 0;
}
