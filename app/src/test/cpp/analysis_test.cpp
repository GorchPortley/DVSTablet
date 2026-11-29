// Host unit test for the track analyser (T-042): silence, short files and
// the tempo octave choice on synthetic click tracks. analysis.cpp is included
// directly; Track (mmap) and android/log.h are replaced by host stand-ins.
// From the project root:
//
//   g++ -std=gnu++17 -O2 -I app/src/test/cpp/stub -I app/src/main/cpp
//     app/src/test/cpp/analysis_test.cpp -o build/analysis_test && build/analysis_test
//
// Exits non-zero on failure.

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

#include "track.h"

namespace tt {
static std::vector<int16_t> g_pcm;
Track::~Track() {}
bool Track::open(const std::string& path, unsigned rate) {
    FILE* f = fopen(path.c_str(), "rb");
    if (!f) return false;
    std::vector<int16_t> v(1 << 20);
    g_pcm.clear();
    size_t n;
    while ((n = fread(v.data(), sizeof(int16_t), v.size(), f)) > 0) {
        g_pcm.insert(g_pcm.end(), v.begin(), v.begin() + n);
    }
    fclose(f);
    data_ = g_pcm.data();
    frames_ = static_cast<int64_t>(g_pcm.size() / 2);
    rate_ = rate;
    return true;
}
void Track::close() { data_ = nullptr; }
}  // namespace tt

#include "../../main/cpp/analysis.cpp"

static int g_fail = 0;
static const unsigned kRate = 48000;

static void check(bool ok, const char* what, double got, double want) {
    std::printf("%s %-40s got %10.3f want %10.3f\n", ok ? "ok  " : "FAIL", what, got, want);
    if (!ok) g_fail++;
}

// kind 0 = silence, 1 = kick-like clicks every beat, 2 = noise
static tt::AnalysisResult run(const char* name, int kind, double bpm, double seconds) {
    const size_t frames = static_cast<size_t>(seconds * kRate);
    std::vector<int16_t> pcm(frames * 2, 0);
    if (kind == 1) {
        const double period = 60.0 / bpm * kRate;
        for (double t = 0.1 * kRate; t < frames; t += period) {
            const size_t s = static_cast<size_t>(t);
            for (size_t i = 0; i < 2400 && s + i < frames; i++) {
                const double env = std::exp(-static_cast<double>(i) / 400.0);
                const double v = env * (std::sin(2.0 * M_PI * 90.0 * i / kRate) +
                                        0.5 * ((rand() % 2000) / 1000.0 - 1.0));
                pcm[(s + i) * 2] = pcm[(s + i) * 2 + 1] = static_cast<int16_t>(14000 * v);
            }
        }
    } else if (kind == 2) {
        for (auto& x : pcm) x = static_cast<int16_t>((rand() % 2000) - 1000);
    }
    const std::string pcmPath = std::string(name) + ".pcm", wf = std::string(name) + ".wf";
    remove(wf.c_str());
    FILE* f = fopen(pcmPath.c_str(), "wb");
    fwrite(pcm.data(), 2, pcm.size(), f);
    fclose(f);
    tt::AnalysisResult r;
    const bool ok = tt::analyzeTrack(pcmPath, kRate, wf, &r);
    check(ok, "analyzeTrack returned true", ok, 1);
    remove(pcmPath.c_str());
    return r;
}

static bool exists(const char* path) {
    FILE* f = fopen(path, "rb");
    if (f) fclose(f);
    return f != nullptr;
}

int main() {
    const double sil = run("silence", 0, 0, 20).bpm;
    check(sil == 0.0, "silence -> 0 bpm", sil, 0);
    const double noi = run("noise", 2, 0, 20).bpm;
    check(noi == 0.0, "noise -> 0 bpm", noi, 0);
    const double targets[] = {174.0, 128.0, 140.0, 160.0, 90.0};
    for (double b : targets) {
        const double got = run("click", 1, b, 40).bpm;
        check(std::fabs(got - b) < 0.6, "click track bpm", got, b);
    }
    run("short", 1, 128, 0.5);
    check(exists("short.wf"), "0.5 s file writes waveform", exists("short.wf"), 1);
    remove("short.wf");
    return g_fail ? 1 : 0;
}
