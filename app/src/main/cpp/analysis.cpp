#include "analysis.h"

#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <complex>
#include <cstdio>
#include <cstring>

#include "track.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "TurnTablet", __VA_ARGS__)

namespace tt {
namespace {

constexpr int kDecim = 4;      // analyse onsets at ~11 kHz
constexpr int kFftSize = 512;
constexpr int kHop = 128;
constexpr uint32_t kBucketSamples = 256;

// Twiddles exp(-2*pi*i*k/n) for k < n/2, computed once per analysis.
std::vector<std::complex<float>> makeTwiddles(size_t n) {
    std::vector<std::complex<float>> tw(n / 2);
    for (size_t k = 0; k < n / 2; k++) {
        const double ang = -2.0 * M_PI * static_cast<double>(k) / static_cast<double>(n);
        tw[k] = std::complex<float>(static_cast<float>(std::cos(ang)), static_cast<float>(std::sin(ang)));
    }
    return tw;
}

// In-place iterative radix-2 FFT.
void fft(std::vector<std::complex<float>>& a, const std::vector<std::complex<float>>& tw) {
    const size_t n = a.size();
    for (size_t i = 1, j = 0; i < n; i++) {
        size_t bit = n >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j ^= bit;
        if (i < j) std::swap(a[i], a[j]);
    }
    for (size_t len = 2; len <= n; len <<= 1) {
        const size_t stride = n / len;
        for (size_t i = 0; i < n; i += len) {
            for (size_t k = 0; k < len / 2; k++) {
                const std::complex<float> u = a[i + k];
                const std::complex<float> v = a[i + k + len / 2] * tw[k * stride];
                a[i + k] = u + v;
                a[i + k + len / 2] = u - v;
            }
        }
    }
}

// Scores a candidate beat period by how much onset energy lands on the
// grid it implies. Used to choose between a tempo and its harmonics.
double gridScore(const std::vector<float>& flux, double periodFrames, int* bestPhase) {
    if (periodFrames < 2.0) return 0.0;
    const int p = static_cast<int>(std::lround(periodFrames));
    const long n = static_cast<long>(flux.size());
    double best = -1.0;
    int bestPh = 0;
    for (int phase = 0; phase < p; phase++) {
        double sum = 0.0;
        int count = 0;
        // Beat k sits at phase + k * period in double, rounded per beat, so a
        // fractional period does not accumulate rounding error.
        for (long k = 0;; k++) {
            const long i = std::lround(phase + static_cast<double>(k) * periodFrames);
            if (i >= n) break;
            sum += flux[i];
            count++;
        }
        if (count > 0) {
            const double mean = sum / count;
            if (mean > best) {
                best = mean;
                bestPh = phase;
            }
        }
    }
    if (bestPhase) *bestPhase = bestPh;
    return best;
}

// On-beat minus off-beat mean onset at the given period and phase. A true
// beat grid has strong flux on the beats and little half a beat later.
double gridContrast(const std::vector<float>& flux, double periodFrames, int phase) {
    const long n = static_cast<long>(flux.size());
    double on = 0.0, off = 0.0;
    int count = 0;
    for (long k = 0;; k++) {
        const long i = std::lround(phase + static_cast<double>(k) * periodFrames);
        const long j = std::lround(phase + (static_cast<double>(k) + 0.5) * periodFrames);
        if (j >= n) break;
        on += flux[i];
        off += flux[j];
        count++;
    }
    return count > 0 ? (on - off) / count : 0.0;
}

// Writes the waveform sidecar: header then four bytes per bucket.
void writeWaveform(const std::string& path, const std::vector<uint8_t>& wave, uint32_t bucketCount,
                   unsigned rate) {
    if (FILE* fp = fopen(path.c_str(), "wb")) {
        const uint32_t header[5] = {0x46575454u /* "TTWF" */, 1u, kBucketSamples, bucketCount, rate};
        fwrite(header, sizeof(uint32_t), 5, fp);
        fwrite(wave.data(), 1, wave.size(), fp);
        fclose(fp);
    }
}

}  // namespace

bool analyzeTrack(const std::string& pcmPath, unsigned rate, const std::string& waveformPath,
                  AnalysisResult* out) {
    Track tr;
    if (!tr.open(pcmPath, rate)) return false;

    const int64_t frames = tr.frames();
    if (frames <= 0) return false;

    AnalysisResult res;
    res.duration = tr.duration();
    res.bucketSamples = kBucketSamples;
    res.bucketCount = static_cast<uint32_t>((frames + kBucketSamples - 1) / kBucketSamples);

    // --- Pass 1: waveform buckets and a decimated mono signal -----------
    //
    // Two one-pole lowpasses split the signal into bass / mid / treble.
    // Coefficients from the standard RC mapping at 200 Hz and 2 kHz.
    const double a1 = 1.0 - std::exp(-2.0 * M_PI * 200.0 / rate);
    const double a2 = 1.0 - std::exp(-2.0 * M_PI * 2000.0 / rate);
    double lp1 = 0.0, lp2 = 0.0;

    std::vector<uint8_t> wave(static_cast<size_t>(res.bucketCount) * 4, 0);
    std::vector<float> mono;
    mono.reserve(static_cast<size_t>(frames / kDecim) + 8);

    double peak = 0.0;
    double accLow = 0.0, accMid = 0.0, accHigh = 0.0, accPeak = 0.0;
    uint32_t bucket = 0;
    int inBucket = 0;
    double decimAcc = 0.0;
    int decimCount = 0;

    for (int64_t f = 0; f < frames; f++) {
        const int16_t* s = tr.at(f);
        const double l = s[0] / 32768.0;
        const double r = s[1] / 32768.0;
        const double m = 0.5 * (l + r);

        const double amag = std::fabs(m);
        if (amag > peak) peak = amag;
        if (amag > accPeak) accPeak = amag;

        lp1 += a1 * (m - lp1);
        lp2 += a2 * (m - lp2);
        const double low = lp1;
        const double mid = lp2 - lp1;
        const double high = m - lp2;

        accLow += low * low;
        accMid += mid * mid;
        accHigh += high * high;

        decimAcc += m;
        if (++decimCount == kDecim) {
            mono.push_back(static_cast<float>(decimAcc / kDecim));
            decimAcc = 0.0;
            decimCount = 0;
        }

        if (++inBucket == static_cast<int>(kBucketSamples) || f == frames - 1) {
            if (bucket < res.bucketCount) {
                auto q = [](double v) {
                    // sqrt compresses the range so quiet detail stays visible.
                    const double x = std::sqrt(std::min(1.0, std::max(0.0, v)));
                    return static_cast<uint8_t>(std::lround(x * 255.0));
                };
                const double n = inBucket;
                wave[bucket * 4 + 0] = q(accPeak);
                wave[bucket * 4 + 1] = q(std::sqrt(accLow / n) * 3.0);
                wave[bucket * 4 + 2] = q(std::sqrt(accMid / n) * 6.0);
                wave[bucket * 4 + 3] = q(std::sqrt(accHigh / n) * 10.0);
            }
            bucket++;
            inBucket = 0;
            accLow = accMid = accHigh = accPeak = 0.0;
        }
    }
    res.peak = peak;

    // --- Pass 2: spectral flux onset function ---------------------------
    const double frameRate = static_cast<double>(rate) / kDecim / kHop;
    std::vector<float> flux;
    std::vector<float> prevMag(kFftSize / 2, 0.0f);
    std::vector<std::complex<float>> buf(kFftSize);
    const std::vector<std::complex<float>> twiddles = makeTwiddles(kFftSize);

    std::vector<float> window(kFftSize);
    for (int i = 0; i < kFftSize; i++) {
        window[i] = 0.5f * (1.0f - std::cos(2.0f * static_cast<float>(M_PI) * i / (kFftSize - 1)));
    }

    for (size_t pos = 0; pos + kFftSize <= mono.size(); pos += kHop) {
        for (int i = 0; i < kFftSize; i++) {
            buf[i] = std::complex<float>(mono[pos + i] * window[i], 0.0f);
        }
        fft(buf, twiddles);

        float sum = 0.0f;
        for (int i = 0; i < kFftSize / 2; i++) {
            const float mag = std::sqrt(buf[i].real() * buf[i].real() + buf[i].imag() * buf[i].imag());
            const float d = mag - prevMag[i];
            if (d > 0.0f) sum += d;  // half-wave rectified: onsets only
            prevMag[i] = mag;
        }
        flux.push_back(sum);
    }

    if (flux.size() < 64) {
        writeWaveform(waveformPath, wave, res.bucketCount, rate);
        if (out) *out = res;
        return true;  // too short to find a tempo, but the waveform is valid
    }

    // Subtract a moving average so a loud section does not dominate.
    {
        const int w = 16;
        std::vector<float> smoothed(flux.size(), 0.0f);
        for (size_t i = 0; i < flux.size(); i++) {
            float sum = 0.0f;
            int n = 0;
            for (int k = -w; k <= w; k++) {
                const long j = static_cast<long>(i) + k;
                if (j < 0 || j >= static_cast<long>(flux.size())) continue;
                sum += flux[j];
                n++;
            }
            smoothed[i] = std::max(0.0f, flux[i] - sum / n);
        }
        flux.swap(smoothed);
    }

    // Silence or a track with no onsets has no tempo: report 0, not whatever
    // the shortest lag happens to score.
    double flux2 = 0.0;
    for (float v : flux) flux2 += static_cast<double>(v) * v;
    flux2 /= flux.size();
    if (peak < 1e-4 || flux2 < 1e-12) {
        writeWaveform(waveformPath, wave, res.bucketCount, rate);
        LOGI("analysis: no onsets (peak %.5f), no tempo", res.peak);
        if (out) *out = res;
        return true;
    }

    // --- Autocorrelation over plausible beat periods ---------------------
    const double minBpm = 70.0, maxBpm = 190.0;
    const int minLag = static_cast<int>(std::floor(60.0 * frameRate / maxBpm));
    const int maxLag = static_cast<int>(std::ceil(60.0 * frameRate / minBpm));

    double bestScore = -1.0;
    int bestLag = 0;
    const int minLagUsed = std::max(2, minLag);
    int maxLagUsed = minLagUsed - 1;
    std::vector<double> acf(maxLag + 2, 0.0);
    for (int lag = minLagUsed; lag <= maxLag && lag < static_cast<int>(flux.size() / 2); lag++) {
        double sum = 0.0;
        for (size_t i = 0; i + lag < flux.size(); i++) {
            sum += static_cast<double>(flux[i]) * flux[i + lag];
        }
        sum /= (flux.size() - lag);
        acf[lag] = sum;
        maxLagUsed = lag;
        if (sum > bestScore) {
            bestScore = sum;
            bestLag = lag;
        }
    }

    // Beatless: rhythmic material has a sharp autocorrelation peak well above
    // the mean; noise and ambient wash are flat (peak/mean ~1.1 vs >10).
    double acfMean = 0.0;
    for (int lag = minLagUsed; lag <= maxLagUsed; lag++) acfMean += acf[lag];
    if (maxLagUsed >= minLagUsed) acfMean /= (maxLagUsed - minLagUsed + 1);
    const bool beatless = bestScore < 0.05 * flux2 || bestScore < 1.5 * acfMean;
    double lagBpmLog = 0.0, marginLog = 0.0;
    if (bestLag > 0 && !beatless) {
        // The integer lag only resolves ~3 BPM around 128. Interpolate a
        // parabola through the peak and its neighbours for a fractional lag.
        double frac = bestLag;
        if (bestLag > minLagUsed && bestLag + 1 <= maxLagUsed) {
            const double a = acf[bestLag - 1], b = acf[bestLag], c = acf[bestLag + 1];
            const double den = a - 2.0 * b + c;
            if (den < 0.0) frac = bestLag + std::clamp(0.5 * (a - c) / den, -0.5, 0.5);
        }

        // Autocorrelation happily locks onto half or double time. Score the
        // implied grids and prefer the candidate that lands in the range a
        // DJ would actually call the tempo.
        double bestBpm = 60.0 * frameRate / frac;
        const double lagBpm = bestBpm;
        // 1.5x covers a lag that locked onto three half-beats (159.8 -> 106.6).
        const double candidates[4] = {bestBpm, bestBpm * 2.0, bestBpm * 0.5, bestBpm * 1.5};
        struct Cand {
            double bpm = 0.0, score = -1.0, contrast = 0.0;
            int phase = 0;
        } cs[4];
        int nc = 0;

        for (double c0 : candidates) {
            if (c0 < 60.0 || c0 > 200.0) continue;
            // Fine search around the lag estimate: the grid score is far more
            // sensitive to tempo error than the autocorrelation peak is.
            Cand cd;
            cd.bpm = c0;
            for (int step = -30; step <= 30; step++) {
                const double cand = c0 * (1.0 + 0.0005 * step);
                int ph = 0;
                const double s = gridScore(flux, 60.0 * frameRate / cand, &ph);
                if (s > cd.score) {
                    cd.score = s;
                    cd.bpm = cand;
                    cd.phase = ph;
                }
            }
            cd.contrast = gridContrast(flux, 60.0 * frameRate / cd.bpm, cd.phase);
            cs[nc++] = cd;
        }

        double chosen = bestBpm;
        double chosenScore = -1.0;
        double runnerUpScore = -1.0;
        int chosenPhase = 0;
        int chosenIdx = -1;
        for (int ci = 0; ci < nc; ci++) {
            double sc = cs[ci].score;
            // Mild preference for the 85-175 range where most dance music sits.
            if (cs[ci].bpm >= 85.0 && cs[ci].bpm <= 175.0) sc *= 1.15;
            if (sc > chosenScore) {
                runnerUpScore = chosenScore;
                chosenScore = sc;
                chosenIdx = ci;
            } else if (sc > runnerUpScore) {
                runnerUpScore = sc;
            }
        }
        if (chosenIdx >= 0) {
            // Octave pair both in 85-180: prefer the faster unless its on-beat
            // contrast is clearly worse (87 vs 174 DnB).
            for (int ci = 0; ci < nc; ci++) {
                const double ratio = cs[ci].bpm / cs[chosenIdx].bpm;
                if (ratio > 1.9 && ratio < 2.1 && cs[ci].bpm <= 180.0 &&
                    cs[chosenIdx].bpm >= 85.0 && cs[ci].contrast >= 0.7 * cs[chosenIdx].contrast) {
                    chosenIdx = ci;
                    break;
                }
            }
            // A 3/2 candidate must beat the chosen one's contrast outright.
            for (int ci = 0; ci < nc; ci++) {
                const double ratio = cs[ci].bpm / cs[chosenIdx].bpm;
                if (ratio > 1.4 && ratio < 1.6 && cs[ci].bpm <= 180.0 &&
                    cs[ci].contrast > 1.2 * cs[chosenIdx].contrast) {
                    chosenIdx = ci;
                    break;
                }
            }
            chosen = cs[chosenIdx].bpm;
            chosenPhase = cs[chosenIdx].phase;
        }
        lagBpmLog = lagBpm;
        marginLog = runnerUpScore > 0.0 ? chosenScore / runnerUpScore : 0.0;

        res.bpm = chosen;
        const double beatLen = 60.0 / res.bpm;
        const double period = 60.0 * frameRate / chosen;  // beat period in flux frames
        const double offset = (kFftSize * 0.5) / (double(rate) / kDecim);

        // The grid phase fixes the beat; pick which beat is the downbeat. Take
        // the first grid beat in the first 30 s whose onset reaches half the
        // strongest onset in that window (flux: no low band kept per frame here).
        const long windowEnd = std::min(static_cast<long>(flux.size()), static_cast<long>(30.0 * frameRate));
        float windowMax = 0.0f;
        for (long i = 0; i < windowEnd; i++) windowMax = std::max(windowMax, flux[i]);
        long beatIdx = 0;
        for (long k = 0;; k++) {
            const long i = std::lround(chosenPhase + static_cast<double>(k) * period);
            if (i >= windowEnd) break;
            if (i >= 0 && flux[i] > 0.5f * windowMax) {
                beatIdx = k;
                break;
            }
        }
        double t1 = (chosenPhase + static_cast<double>(beatIdx) * period) / frameRate + offset;

        // Fold into one bar (four beats) so the "1" is a real downbeat.
        const double barLen = 4.0 * beatLen;
        while (t1 >= barLen) t1 -= barLen;
        if (t1 < 0.0) t1 = 0.0;
        res.firstBeat = t1;
    }

    // --- Write the waveform sidecar --------------------------------------
    writeWaveform(waveformPath, wave, res.bucketCount, rate);

    LOGI("analysis: %.3f BPM (lag est %.2f, margin %.2f), first beat %.3fs, peak %.2f, %u buckets",
         res.bpm, lagBpmLog, marginLog, res.firstBeat, res.peak, res.bucketCount);

    if (out) *out = res;
    return true;
}

}  // namespace tt
