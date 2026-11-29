// Host unit test for the Pioneer DJM table, routing, descriptor parser and
// S24_3LE packing (T-040). Not part of the Gradle build - the device class is
// Android-only, but everything tested here is plain C++. Build and run with
// any host C++17 compiler, from the repo root:
//
//   g++ -std=c++17 -Wall -I app/src/main/cpp app/src/test/cpp/pioneer_djm_test.cpp
//       app/src/main/cpp/pioneer_djm.cpp -o djm_test && ./djm_test
//
// (one command; split here for width)
//
// Exits non-zero and prints the failing line on any failure.

#include <cmath>
#include <cstdio>
#include <cstring>
#include <vector>

#include "pioneer_djm.h"

using namespace tt::djm;

static int g_failures = 0;
#define CHECK(cond)                                                    \
    do {                                                               \
        if (!(cond)) {                                                 \
            std::printf("FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond); \
            g_failures++;                                              \
        }                                                              \
    } while (0)

static void testPackRoundTrip() {
    // Exact byte layout: little-endian, low byte first.
    uint8_t b[3];
    floatToS24le(0.0f, b);
    CHECK(b[0] == 0 && b[1] == 0 && b[2] == 0);
    floatToS24le(1.0f, b);  // full scale clamps to 0x7fffff
    CHECK(b[0] == 0xff && b[1] == 0xff && b[2] == 0x7f);
    floatToS24le(-1.0f, b);  // -8388607 = 0x800001
    CHECK(b[0] == 0x01 && b[1] == 0x00 && b[2] == 0x80);
    floatToS24le(2.5f, b);  // out of range clamps
    CHECK(b[0] == 0xff && b[1] == 0xff && b[2] == 0x7f);

    // Sign extension on unpack.
    const uint8_t minus1[3] = {0xff, 0xff, 0xff};
    CHECK(s24leToFloat(minus1) == -1.0f / 8388608.0f);
    const uint8_t mostNeg[3] = {0x00, 0x00, 0x80};
    CHECK(s24leToFloat(mostNeg) == -1.0f);
    const uint8_t half[3] = {0x00, 0x00, 0x40};
    CHECK(s24leToFloat(half) == 0.5f);

    // Round trip over a sweep stays within one LSB.
    for (int i = -1000; i <= 1000; i++) {
        const float v = i / 1000.0f;
        floatToS24le(v, b);
        CHECK(std::fabs(s24leToFloat(b) - v) <= 2.0f / 8388608.0f);
    }
}

static void testFrameInterleave() {
    // 3 frames x 12 channels (DJM-750MK2 capture): channel c of frame f
    // must land at float index f*12+c.
    const int ch = 12, frames = 3;
    std::vector<float> src(frames * ch), back(frames * ch);
    for (int f = 0; f < frames; f++)
        for (int c = 0; c < ch; c++) src[f * ch + c] = (c + 1) * 0.05f * (f % 2 ? -1 : 1);
    std::vector<uint8_t> wire(frames * ch * 3);
    packFrames(src.data(), frames, ch, wire.data());
    // Frame 1, channel 4 starts at byte (1*12+4)*3.
    float direct = s24leToFloat(&wire[(1 * 12 + 4) * 3]);
    CHECK(std::fabs(direct - src[1 * 12 + 4]) < 1e-6f);
    unpackFrames(wire.data(), frames, ch, back.data());
    for (int i = 0; i < frames * ch; i++) CHECK(std::fabs(back[i] - src[i]) < 1e-6f);
}

static void testImplicitFeedbackSizes() {
    // 750MK2: 12 in, 10 out. A 6-frame capture packet (216 B) clocks a
    // 6-frame playback packet (180 B).
    CHECK(outBytesForInPacket(6 * 36, 12, 10) == 6 * 30);
    CHECK(outBytesForInPacket(7 * 36, 12, 10) == 7 * 30);
    // A partial trailing frame contributes nothing.
    CHECK(outBytesForInPacket(6 * 36 + 5, 12, 10) == 6 * 30);
    CHECK(outBytesForInPacket(0, 12, 10) == 0);
    CHECK(outBytesForInPacket(24, 8, 8) == 24);
}

static void testTable() {
    size_t n = 0;
    const Model* all = models(&n);
    CHECK(n == 8);
    for (size_t i = 0; i < n; i++) {
        const Model& m = all[i];
        CHECK(m.iface == 0 && m.altsetting == 1);
        CHECK((m.epIn & 0x80) != 0 && (m.epOut & 0x80) == 0);
        CHECK(m.nControls > 0 && m.controls[0].wIndex == kWIndexCaptureLevel);
        // Every kernel default must be one of its own options.
        for (int k = 0; k < m.nControls; k++) {
            CHECK(controlHasOption(m.controls[k], m.controls[k].defaultValue));
        }
        CHECK(chooseRate(m, 48000) == 48000);
    }
    const Model* mk2 = findModel(0x2b73, 0x001b);
    CHECK(mk2 && std::strcmp(mk2->name, "Pioneer DJM-750MK2") == 0);
    CHECK(mk2 && mk2->outChannels == 10 && mk2->inChannels == 12);
    CHECK(mk2 && mk2->epOut == 0x01 && mk2->epIn == 0x82 && mk2->rateRequestEp == 0);
    const Model* old750 = findModel(0x08e4, 0x017f);
    CHECK(old750 && old750->epOut == 0x05 && old750->epIn == 0x86);
    CHECK(old750 && old750->rateRequestEp == 0x86);
    CHECK(old750 && chooseRate(*old750, 96000) == 96000);
    CHECK(old750 && chooseRate(*old750, 22050) == 48000);
    // No rate request -> always 48 kHz, whatever is asked for.
    const Model* a9 = findModel(0x2b73, 0x003c);
    CHECK(a9 && chooseRate(*a9, 44100) == 48000);
    CHECK(findModel(0x2b73, 0x0037) == nullptr);  // S11 deliberately absent
    CHECK(findModel(0x17cc, 0x1978) == nullptr);  // Audio 8 DJ is not a DJM
}

static bool hasRequest(const Request* r, int n, uint16_t wIndex, uint16_t wValue, int deck) {
    for (int i = 0; i < n; i++)
        if (r[i].wIndex == wIndex && r[i].wValue == wValue && r[i].deck == deck) return true;
    return false;
}

static void testRouting750Mk2() {
    const Model* m = findModel(0x2b73, 0x001b);
    Request r[64];
    const int in[2] = {0, 1}, out[2] = {0, 1};
    const int n = routingRequests(*m, in, out, 2, false, r, 64);
    // 9 kernel defaults first, in kernel order.
    CHECK(n == 9 + 4);
    CHECK(r[0].wIndex == kWIndexCaptureLevel && r[0].wValue == 0x0000 && r[0].deck == -1);
    CHECK(r[1].wValue == 0x0103 && r[8].wValue == 0x0304);
    // Deck 1: pair 1 <- CH1 phono, USB out 1 -> CH1. Deck 2 likewise CH2.
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0103, 0));
    CHECK(hasRequest(r, n, kWIndexPlayback, 0x0100, 0));
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0203, 1));
    CHECK(hasRequest(r, n, kWIndexPlayback, 0x0201, 1));

    // Line inputs; deck 2 plays out of USB pair 3 towards CH2.
    const int out2[2] = {0, 2};
    const int n2 = routingRequests(*m, in, out2, 2, true, r, 64);
    CHECK(hasRequest(r, n2, kWIndexCapture, 0x0100, 0));
    CHECK(hasRequest(r, n2, kWIndexCapture, 0x0200, 1));
    CHECK(hasRequest(r, n2, kWIndexPlayback, 0x0301, 1));

    // A deck on CH3 gets its capture but no playback switch (only CH1/CH2
    // exist as playback destinations).
    const int in3[1] = {2}, out3[1] = {2};
    const int n3 = routingRequests(*m, in3, out3, 1, false, r, 64);
    CHECK(n3 == 9 + 1);
    CHECK(hasRequest(r, n3, kWIndexCapture, 0x0303, 0));

    // maxOut is respected.
    CHECK(routingRequests(*m, in, out, 2, false, r, 3) == 3);
}

static void testRoutingFallbacks() {
    Request r[64];
    // V10 CH2 has no PHONO: falls back to LINE 0x0200. No playback switches.
    const Model* v10 = findModel(0x2b73, 0x0034);
    const int in[2] = {0, 1}, out[2] = {0, 1};
    int n = routingRequests(*v10, in, out, 2, false, r, 64);
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0103, 0));
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0200, 1));
    CHECK(n == v10->nControls + 2);

    // Original 750 CH1 has CD/LINE (0x01) but no LINE (0x00).
    const Model* old750 = findModel(0x08e4, 0x017f);
    n = routingRequests(*old750, in, out, 2, true, r, 64);
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0101, 0));
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0200, 1));

    // DJM-850: LINE is 0x01 and CD/LINE 0x00 (swapped). Phono CH1 has 0x03;
    // CH2 has no phono so it falls back to LINE (0x01), not CD/LINE.
    const Model* m850 = findModel(0x08e4, 0x0163);
    CHECK(m850 && m850->epOut == 0x05 && m850->epIn == 0x86 && m850->rateRequestEp == 0x86);
    CHECK(m850 && m850->swapLineCodes && !old750->swapLineCodes);
    n = routingRequests(*m850, in, out, 2, false, r, 64);
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0103, 0));
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0201, 1));
    CHECK(n == m850->nControls + 2);
    n = routingRequests(*m850, in, out, 2, true, r, 64);
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0100, 0));  // CH1 has no 0x01: CD/LINE
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0201, 1));

    // A9: pair 1 is the master, so a deck on pair index 0 gets nothing and
    // pair index 1 (capture pair 2) is CH1.
    const Model* a9 = findModel(0x2b73, 0x003c);
    const int a9in[2] = {0, 1};
    n = routingRequests(*a9, a9in, out, 2, false, r, 64);
    CHECK(n == a9->nControls + 1);
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0203, 1));
    // A9 has no LINE, so line inputs pick CD/LINE.
    n = routingRequests(*a9, a9in, out, 2, true, r, 64);
    CHECK(hasRequest(r, n, kWIndexCapture, 0x0201, 1));

    // 450: three capture switches only; a deck on pair index 3 gets none.
    const Model* m450 = findModel(0x2b73, 0x0013);
    const int in4[1] = {3}, out4[1] = {3};
    CHECK(routingRequests(*m450, in4, out4, 1, false, r, 64) == m450->nControls);
}

static void testDescriptors() {
    // Device, config, iface 0 alt 0 (no EPs), iface 0 alt 1 with the
    // 750MK2's endpoints, then an unrelated iface 1 alt 1.
    const uint8_t d[] = {
        18, 1, 0x00, 0x02, 0xff, 0x00, 0x00, 64, 0x73, 0x2b, 0x1b, 0x00, 0x00, 0x01, 1, 2, 3, 1,
        9, 2, 50, 0, 2, 1, 0, 0x80, 250,
        9, 4, 0, 0, 0, 0xff, 0, 0, 0,
        9, 4, 0, 1, 2, 0xff, 0, 0, 0,
        7, 5, 0x01, 0x05, 0xc8, 0x00, 1,             // OUT iso async, 200 B
        7, 5, 0x82, 0x25, 0x10, 0x09, 1,             // IN iso async implicit-fb, mult 1
        9, 4, 1, 1, 1, 0x01, 0, 0, 0,
        7, 5, 0x83, 0x01, 0x40, 0x00, 4,
    };
    EndpointInfo eps[4];
    int nEps = 0;
    uint8_t cls = 0;
    CHECK(findEndpoints(d, sizeof(d), 0, 1, eps, 4, &nEps, &cls));
    CHECK(nEps == 2 && cls == 0xff);
    CHECK(eps[0].address == 0x01 && eps[0].isIso() && !eps[0].isIn());
    CHECK(eps[0].maxPacketBytes() == 200);
    CHECK(eps[1].address == 0x82 && eps[1].isIn());
    CHECK(eps[1].maxPacketBytes() == 0x110 * 2);  // 0x0910: 272 bytes, 2 per microframe
    CHECK(!findEndpoints(d, sizeof(d), 0, 2, eps, 4, &nEps, &cls));
    CHECK(findEndpoints(d, sizeof(d), 0, 0, eps, 4, &nEps, &cls) && nEps == 0);

    const std::string text = describeDescriptors(d, sizeof(d));
    CHECK(text.find("vid 2b73 pid 001b") != std::string::npos);
    CHECK(text.find("ENDPOINT 0x82 IN iso sync async usage implicit-fb data") !=
          std::string::npos);
    // A truncated blob is reported, not overrun.
    const std::string bad = describeDescriptors(d, 20);
    CHECK(bad.find("malformed") != std::string::npos);
}

int main() {
    testPackRoundTrip();
    testFrameInterleave();
    testImplicitFeedbackSizes();
    testTable();
    testRouting750Mk2();
    testRoutingFallbacks();
    testDescriptors();
    if (g_failures) {
        std::printf("%d check(s) failed\n", g_failures);
        return 1;
    }
    std::printf("pioneer_djm: all checks passed\n");
    return 0;
}
