// Host unit test for the needle-drop cue-zone mapping (T-067). Header-only,
// so it builds with any C++17 compiler. From the project root:
//
//   g++ -std=c++17 -Wall -I app/src/main/cpp app/src/test/cpp/cue_zones_test.cpp
//       -o build/cue_zones_test && build/cue_zones_test
//
// (one command; split here for width). Exits non-zero on any failure.

#include <cstdio>

#include "player.h"

using tt::cueZoneForDrop;

static int g_fail = 0;

static void expect(const char* what, int got, int want) {
    const bool ok = got == want;
    std::printf("%s %-52s got %3d want %3d\n", ok ? "ok  " : "FAIL", what, got, want);
    if (!ok) g_fail++;
}

int main() {
    // Drops (jumps beyond 2 s) map minute N to zone N-1 (cue N).
    expect("drop into first minute -> zone 0", cueZoneForDrop(30.0, 10.0), 0);
    expect("drop just after 2-minute marker -> zone 2", cueZoneForDrop(-90.0, 121.0), 2);
    expect("drop at exactly 3:00 -> zone 3", cueZoneForDrop(50.0, 180.0), 3);
    expect("drop into eighth minute -> zone 7", cueZoneForDrop(400.0, 479.9), 7);
    expect("drop past 8 minutes -> none", cueZoneForDrop(100.0, 480.0), -1);
    expect("drop before the start -> none", cueZoneForDrop(-5.0, -0.5), -1);

    // Scratches and back-cueing never move 2 s in a block: no zone.
    expect("small forward move -> none", cueZoneForDrop(0.2, 125.0), -1);
    expect("back-cue 1.9 s -> none", cueZoneForDrop(-1.9, 125.0), -1);
    expect("exactly the threshold -> none", cueZoneForDrop(2.0, 125.0), -1);
    expect("just past the threshold -> zone", cueZoneForDrop(2.01, 125.0), 2);

    // Sizes are named constants.
    expect("zone count", tt::kCueZoneCount, 8);
    expect("zone length (s)", static_cast<int>(tt::kCueZoneSeconds), 60);

    std::printf(g_fail ? "%d FAILED\n" : "all passed\n", g_fail);
    return g_fail ? 1 : 0;
}
