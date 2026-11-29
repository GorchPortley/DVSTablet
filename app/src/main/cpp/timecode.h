// TurnTablet - timecode (DVS control vinyl) decoder
//
// Derived from xwax (https://xwax.org/) by Mark Hills, GPL-3.
// The decoding algorithm, timecode definitions and alpha-beta pitch
// filter follow xwax's timecoder.c / pitch.h. Reimplemented in C++ for
// Android with float I/O and a direct-indexed lookup table.
//
// This file is therefore GPL-3. See LICENSE.

#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace tt {

// Per-format quirks, matching xwax's timecode flags.
enum TimecodeFlags {
    TC_SWITCH_PHASE = 0x1,     // reverse the sense of the direction test
    TC_SWITCH_PRIMARY = 0x2,   // primary channel is left, not right
    TC_SWITCH_POLARITY = 0x4,  // sample bits on the opposite polarity
};

struct TimecodeDef {
    const char* name;
    const char* desc;
    int bits;        // width of the LFSR code
    int resolution;  // carrier wave cycles per second at reference speed
    int flags;
    uint32_t seed;    // LFSR value at timecode zero
    uint32_t taps;    // central LFSR taps, excluding end taps
    uint32_t length;  // total cycles on the record
    uint32_t safe;    // last usable cycle before the run-out
};

// The set of control records we can decode. Traktor MK2 (110-bit) is
// deliberately absent: it needs a different, much larger lookup scheme.
const TimecodeDef* timecodeDefs(size_t* count);
const TimecodeDef* findTimecodeDef(const std::string& name);

// Maps a bitstream value back to its position on the record.
//
// For every format here bits <= 23, so a direct-indexed table costs at
// most 32MB and lookup is a single load. That is simpler and faster than
// xwax's chained hash table, at the cost of memory we can afford.
class TimecodeLut {
public:
    void build(const TimecodeDef* def);
    // Returns the cycle number, or -1 if this bitstream is not on the record.
    int32_t lookup(uint32_t bitstream) const {
        if (table_.empty() || bitstream >= table_.size()) return -1;
        const uint32_t v = table_[bitstream];
        return v == kEmpty ? -1 : static_cast<int32_t>(v);
    }
    bool built() const { return !table_.empty(); }
    const TimecodeDef* def() const { return def_; }

private:
    static constexpr uint32_t kEmpty = 0xffffffffu;
    const TimecodeDef* def_ = nullptr;
    std::vector<uint32_t> table_;
};

// Alpha-beta filter tracking position and velocity of the record.
// Observations are discrete (one per quarter cycle) so the filter
// smooths them into a continuous pitch. From xwax's pitch.h.
struct PitchFilter {
    double dt = 0.0, x = 0.0, v = 0.0;

    void init(double dtSeconds) {
        dt = dtSeconds;
        x = 0.0;
        v = 0.0;
    }

    void observe(double dx) {
        static constexpr double kAlpha = 1.0 / 512.0;
        static constexpr double kBeta = kAlpha / 256.0;

        const double predictedX = x + v * dt;
        const double residual = dx - predictedX;

        x = predictedX + residual * kAlpha;
        v = v + residual * kBeta / dt;
        x -= dx;  // keep x relative to the previous observation
    }

    double current() const { return v; }
};

// Zero-crossing state for one of the two stereo channels.
struct TimecodeChannel {
    bool positive = false;
    bool swapped = false;
    int32_t zero = 0;
    unsigned crossingTicker = 0;

    void detectZeroCrossing(int32_t v, double alpha, int32_t threshold) {
        crossingTicker++;
        swapped = false;
        // In int64: on a clipped input v - zero (and zero +/- threshold)
        // can leave the int32 range and drift the zero estimate.
        const int64_t d = static_cast<int64_t>(v) - zero;
        if (d > threshold && !positive) {
            swapped = true;
            positive = true;
            crossingTicker = 0;
        } else if (d < -static_cast<int64_t>(threshold) && positive) {
            swapped = true;
            positive = false;
            crossingTicker = 0;
        }
        zero += static_cast<int32_t>(alpha * static_cast<double>(d));
    }
};

// Decodes one stereo timecode signal into an absolute position and pitch.
//
// Feed it the raw audio coming off the turntable; ask it where the needle
// is. Position is reported in carrier cycles; divide by resolution() for
// seconds.
class Timecoder {
public:
    // `phono` drops the detection threshold ~36dB for un-preamped input.
    void init(const TimecodeDef* def, TimecodeLut* lut, unsigned sampleRate,
              bool phono, double speed = 1.0);

    // Feed interleaved stereo float samples in [-1, 1].
    void submit(const float* interleaved, size_t frames);

    // Last known position in cycles, or -1 if unknown / not enough valid
    // bits yet. If `when` is non-null it receives the seconds elapsed since
    // that position was actually read, so the caller can extrapolate.
    int32_t position(double* when) const;

    double pitch() const { return pitchFilter_.current() / speed_; }
    double resolution() const { return def_ ? def_->resolution * speed_ : 1.0; }
    uint32_t safe() const { return def_ ? def_->safe : 0; }
    const TimecodeDef* def() const { return def_; }

    // Signal level in dBFS of the carrier, for the calibration UI.
    double signalDb() const { return signalDb_; }
    // True once we are locked on and reading coherent timecode.
    bool locked() const { return validCounter_ > kValidBits; }

    // Recent (x, y) points of the stereo signal, for the scope display.
    // Returns the number of points copied (up to `maxPoints`).
    size_t copyScope(float* xy, size_t maxPoints) const;

private:
    void processSample(int32_t primary, int32_t secondary);
    void processBitstream(int32_t m);
    void updateScope(int32_t x, int32_t y);

    static constexpr unsigned kValidBits = 24;   // bits checked before we trust it
    static constexpr unsigned kRefPeaksAvg = 48; // wave cycles
    static constexpr double kZeroRc = 0.001;     // rumble filter time constant
    static constexpr size_t kScopePoints = 256;
    // The scope used to keep only every 16th sample. A Serato carrier is
    // ~1 kHz, so at 44.1 kHz that is 44.1 samples per revolution and the
    // decimated phase step is 16/44.1 * 360 = 130.6 degrees. Steps near a
    // simple fraction of a turn make the points pile into a handful of
    // clusters, so the display showed two or three dots drifting instead
    // of a circle - an artefact of the decimation, telling you nothing
    // about the signal. Storing every sample gives 256/44.1 = 5.8 whole
    // revolutions of history, which draws as an actual circle.
    static constexpr unsigned kScopeDecim = 1;

    const TimecodeDef* def_ = nullptr;
    TimecodeLut* lut_ = nullptr;

    double speed_ = 1.0;
    double dt_ = 0.0;
    double zeroAlpha_ = 0.0;
    unsigned sampleRate_ = 48000;
    int32_t threshold_ = 0;

    TimecodeChannel primary_, secondary_;
    PitchFilter pitchFilter_;
    bool forwards_ = true;

    int32_t refLevel_ = 0;
    unsigned bitsSeen_ = 0;  // warms the running mean above up to kRefPeaksAvg
    uint32_t bitstream_ = 0;  // bits as physically laid down on the record
    uint32_t timecode_ = 0;   // error-corrected expectation
    unsigned validCounter_ = 0;
    unsigned timecodeTicker_ = 0;

    double signalDb_ = -96.0;
    double rmsAccum_ = 0.0;
    unsigned rmsCount_ = 0;

    float scope_[kScopePoints * 2] = {0};
    size_t scopeHead_ = 0;
    size_t scopeFill_ = 0;
    unsigned scopeDecim_ = 0;
};

}  // namespace tt
