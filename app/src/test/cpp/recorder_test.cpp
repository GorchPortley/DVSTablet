// Host unit test for the set recorder's real-time pieces (T-075): the SPSC
// ring (strided push, wrap, all-or-nothing overflow) and the WAV header /
// size patch / 24-bit conversion. Header-only, so it builds with any C++17
// compiler. From the project root:
//
//   g++ -std=c++17 -Wall -I app/src/main/cpp app/src/test/cpp/recorder_test.cpp
//       -o build/recorder_test && build/recorder_test
//
// (one command; split here for width). Exits non-zero on any failure.

#include <cstdio>
#include <vector>

#include "recorder.h"

using namespace tt;

static int g_fail = 0;

static void expectTrue(const char* what, bool got) {
    std::printf("%s %s\n", got ? "ok  " : "FAIL", what);
    if (!got) g_fail++;
}

static uint32_t le32(const uint8_t* p) {
    return p[0] | (p[1] << 8) | (p[2] << 16) | (static_cast<uint32_t>(p[3]) << 24);
}
static uint16_t le16(const uint8_t* p) { return static_cast<uint16_t>(p[0] | (p[1] << 8)); }

static void testRing() {
    RecordRing r;
    r.allocate(16);
    expectTrue("capacity 16", r.capacity() == 16);

    // Interleaved 8-channel block, record pair 2 (channels 4/5).
    const unsigned ch = 8, pair = 2, frames = 10;
    std::vector<float> in(ch * frames);
    for (unsigned f = 0; f < frames; f++)
        for (unsigned c = 0; c < ch; c++) in[f * ch + c] = f * 100.0f + c;
    expectTrue("push 10 frames", r.push(in.data() + pair * 2, ch, frames));
    expectTrue("available 10", r.available() == 10);

    float out[64];
    uint32_t n = r.pop(out, 6);
    bool ok = n == 6;
    for (unsigned f = 0; f < n; f++) ok = ok && out[f * 2] == f * 100.0f + 4 && out[f * 2 + 1] == f * 100.0f + 5;
    expectTrue("pop 6 picks pair 2 in order", ok);

    // 4 queued; 12 more fit exactly (wraps), 13 would not.
    RecordRing r2;
    r2.allocate(16);
    r2.push(in.data(), ch, 10);
    r2.pop(out, 6);
    std::vector<float> blk(2 * 13);
    for (unsigned i = 0; i < 13; i++) { blk[i * 2] = 1000.0f + i; blk[i * 2 + 1] = -1000.0f - i; }
    expectTrue("13 frames do not fit (all or nothing)", !r2.push(blk.data(), 2, 13));
    expectTrue("nothing written on refusal", r2.available() == 4);
    expectTrue("12 frames fit across the wrap", r2.push(blk.data(), 2, 12));
    expectTrue("ring full", r2.available() == 16);
    n = r2.pop(out, 32);
    ok = n == 16;
    for (unsigned f = 0; f < 4; f++) ok = ok && out[f * 2] == (f + 6) * 100.0f;
    for (unsigned i = 0; i < 12; i++) ok = ok && out[(4 + i) * 2] == 1000.0f + i && out[(4 + i) * 2 + 1] == -1000.0f - i;
    expectTrue("wrapped data intact and in order", ok);

    // Index wrap modulo 2^32 is exercised by many small cycles.
    ok = true;
    for (unsigned k = 0; k < 100000 && ok; k++) {
        float v[6] = {float(k), -float(k), float(k) + 0.5f, 0, 0, 0};
        ok = r2.push(v, 2, 2) && r2.pop(out, 8) == 2 && out[0] == float(k) && out[2] == float(k) + 0.5f;
    }
    expectTrue("100k push/pop cycles", ok);
    r2.push(blk.data(), 2, 5);
    r2.discardAll();
    expectTrue("discardAll empties", r2.available() == 0);
}

static void testWav() {
    uint8_t h[kWavHeaderBytes];
    wavHeader(h, 48000, 2, 24, 0xFFFFFFFFu);
    expectTrue("RIFF/WAVE/fmt/data tags", std::memcmp(h, "RIFF", 4) == 0 && std::memcmp(h + 8, "WAVEfmt ", 8) == 0 &&
                                              std::memcmp(h + 36, "data", 4) == 0);
    expectTrue("placeholder sizes", le32(h + 4) == 0xFFFFFFFFu && le32(h + 40) == 0xFFFFFFFFu);
    expectTrue("PCM, 2 ch, 48k, 24 bit", le16(h + 20) == 1 && le16(h + 22) == 2 && le32(h + 24) == 48000 &&
                                            le16(h + 34) == 24);
    expectTrue("byte rate 288000, align 6", le32(h + 28) == 288000 && le16(h + 32) == 6);

    // Patch after 10 s.
    const uint32_t data = 48000u * 10u * kRecBlockAlign;
    wavHeader(h, 48000, 2, 24, data);
    expectTrue("patched data size", le32(h + 40) == data);
    expectTrue("patched RIFF size = 36 + data", le32(h + 4) == 36u + data);

    const uint64_t maxData = wavMaxDataBytes(kRecBlockAlign);
    expectTrue("4 GB limit whole frames", maxData % 6 == 0);
    expectTrue("4 GB limit fits RIFF", maxData + 36 <= 0xFFFFFFFFull && maxData + 36 + 6 > 0xFFFFFFFFull);

    const float s[6] = {0.0f, 1.0f, -1.0f, 2.0f, 0.5f, -0.25f};
    uint8_t p[18];
    const float pk = floatTo24(s, p, 6);
    auto v24 = [&](int i) {
        int32_t v = p[i * 3] | (p[i * 3 + 1] << 8) | (p[i * 3 + 2] << 16);
        if (v & 0x800000) v -= 0x1000000;
        return v;
    };
    expectTrue("24-bit: 0, +full, -full, clip", v24(0) == 0 && v24(1) == 8388607 && v24(2) == -8388607 &&
                                                   v24(3) == 8388607);
    expectTrue("24-bit: 0.5, -0.25", v24(4) == 4194304 && v24(5) == -2097152);
    expectTrue("peak reports pre-clip 2.0", pk == 2.0f);
}

int main() {
    testRing();
    testWav();
    std::printf(g_fail ? "%d FAILED\n" : "all passed\n", g_fail);
    return g_fail ? 1 : 0;
}
