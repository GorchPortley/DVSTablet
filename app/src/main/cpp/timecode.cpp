// TurnTablet - timecode decoder implementation.
// Derived from xwax by Mark Hills, GPL-3. See timecode.h.

#include "timecode.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace tt {
namespace {

// Control record definitions. These constants describe the physical
// records and are taken from xwax; they are cross-checked against the
// copy carried in Mixxx.
const TimecodeDef kDefs[] = {
    {"serato_2a", "Serato 2nd Ed., side A", 20, 1000, 0, 0x59017, 0x361e4, 712000, 707000},
    {"serato_2b", "Serato 2nd Ed., side B", 20, 1000, 0, 0x8f3c6, 0x4f0d8, 922000, 917000},
    {"serato_cd", "Serato CD", 20, 1000, 0, 0xd8b40, 0x34d54, 950000, 940000},
    {"traktor_a", "Traktor Scratch, side A", 23, 2000,
     TC_SWITCH_PRIMARY | TC_SWITCH_POLARITY | TC_SWITCH_PHASE, 0x134503, 0x041040, 1500000, 1497000},
    {"traktor_b", "Traktor Scratch, side B", 23, 2000,
     TC_SWITCH_PRIMARY | TC_SWITCH_POLARITY | TC_SWITCH_PHASE, 0x32066c, 0x041040, 2110000, 2107000},
    {"mixvibes_v2", "MixVibes V2", 20, 1300, TC_SWITCH_PHASE, 0x22c90, 0x00008, 950000, 947000},
    {"mixvibes_7inch", "MixVibes 7 inch", 20, 1300, TC_SWITCH_PHASE, 0x22c90, 0x00008, 312000, 309000},
    {"pioneer_a", "Pioneer RekordBox DVS, side A", 20, 1000, TC_SWITCH_POLARITY,
     0x78370, 0x7933a, 635000, 614000},
    {"pioneer_b", "Pioneer RekordBox DVS, side B", 20, 1000, TC_SWITCH_POLARITY,
     0xf7012, 0x2ef1c, 918500, 913000},
    {"algoriddim_a", "Algoriddim djay PRO AI, side A", 20, 1000, 0, 0x1ba77, 0x1a0f1b, 600000, 590000},
    {"algoriddim_b", "Algoriddim djay PRO AI, side B", 20, 1000, 0, 0xe4606, 0x1f1e7b, 900000, 890000},
};

// Parity of the tapped bits - the LFSR feedback bit.
inline uint32_t lfsrBit(uint32_t code, uint32_t taps) {
    // __builtin_parity is a single instruction on arm64.
    return static_cast<uint32_t>(__builtin_parity(code & taps));
}

// Advance the shift register; new bits arrive at the most significant end.
inline uint32_t fwd(uint32_t current, const TimecodeDef* def) {
    const uint32_t l = lfsrBit(current, def->taps | 0x1u);
    return (current >> 1) | (l << (def->bits - 1));
}

// Run the shift register backwards, for a record played in reverse.
inline uint32_t rev(uint32_t current, const TimecodeDef* def) {
    const uint32_t mask = (1u << def->bits) - 1;
    const uint32_t l = lfsrBit(current, (def->taps >> 1) | (0x1u << (def->bits - 1)));
    return ((current << 1) & mask) | l;
}

// Full-scale float to the 32-bit domain xwax's filters are tuned for.
// Matches xwax feeding `int16 << 16`.
inline int32_t toFixed(float v) {
    v = std::max(-1.0f, std::min(1.0f, v));
    return static_cast<int32_t>(v * 2147418112.0f);
}

}  // namespace

const TimecodeDef* timecodeDefs(size_t* count) {
    if (count) *count = sizeof(kDefs) / sizeof(kDefs[0]);
    return kDefs;
}

const TimecodeDef* findTimecodeDef(const std::string& name) {
    for (const auto& d : kDefs) {
        if (name == d.name) return &d;
    }
    return nullptr;
}

void TimecodeLut::build(const TimecodeDef* def) {
    if (def_ == def && built()) return;
    def_ = def;

    const size_t size = static_cast<size_t>(1) << def->bits;
    table_.assign(size, kEmpty);

    uint32_t current = def->seed;
    for (uint32_t n = 0; n < def->length; n++) {
        // A well-formed timecode never repeats a value before the end of
        // the record. If it did we would be unable to resolve position.
        table_[current] = n;
        current = fwd(current, def);
    }
}

void Timecoder::init(const TimecodeDef* def, TimecodeLut* lut, unsigned sampleRate,
                     bool phono, double speed) {
    def_ = def;
    lut_ = lut;
    speed_ = speed;
    sampleRate_ = sampleRate;

    dt_ = 1.0 / sampleRate;
    zeroAlpha_ = dt_ / (kZeroRc + dt_);

    threshold_ = 128 << 16;
    if (phono) threshold_ >>= 5;  // roughly -36dB, for un-preamped input

    primary_ = TimecodeChannel();
    secondary_ = TimecodeChannel();
    pitchFilter_.init(dt_);
    forwards_ = true;

    refLevel_ = 0;
    bitsSeen_ = 0;
    bitstream_ = 0;
    timecode_ = 0;
    validCounter_ = 0;
    timecodeTicker_ = 0;

    signalDb_ = -96.0;
    rmsAccum_ = 0.0;
    rmsCount_ = 0;
    scopeHead_ = 0;
    scopeFill_ = 0;
    scopeDecim_ = 0;
    std::memset(scope_, 0, sizeof(scope_));
}

void Timecoder::processBitstream(int32_t m) {
    const uint32_t b = (m > refLevel_) ? 1u : 0u;

    // bitstream_ is always kept in the order the bits are physically laid
    // down on the record, whichever way it is spinning.
    if (forwards_) {
        timecode_ = fwd(timecode_, def_);
        bitstream_ = (bitstream_ >> 1) + (b << (def_->bits - 1));
    } else {
        const uint32_t mask = (1u << def_->bits) - 1;
        timecode_ = rev(timecode_, def_);
        bitstream_ = ((bitstream_ << 1) & mask) + b;
    }

    if (timecode_ == bitstream_) {
        validCounter_++;
    } else {
        // We were wrong about where we are; resynchronise and start
        // counting confidence again from zero.
        timecode_ = bitstream_;
        validCounter_ = 0;
    }

    timecodeTicker_ = 0;

    // Track the peak level so the 0/1 decision threshold follows the
    // cartridge output rather than assuming a fixed level.
    //
    // xwax seeds this at INT_MAX and lets it decay, which costs about a
    // time constant (48 bits) before the first bit can read as 1. Using a
    // true running mean until the window is full instead converges in a
    // few bits, which measurably shortens the time from dropping the
    // needle to the deck tracking.
    if (bitsSeen_ < kRefPeaksAvg) bitsSeen_++;
    const int32_t n = static_cast<int32_t>(bitsSeen_);
    refLevel_ -= refLevel_ / n;
    refLevel_ += m / n;
}

void Timecoder::processSample(int32_t primary, int32_t secondary) {
    primary_.detectZeroCrossing(primary, zeroAlpha_, threshold_);
    secondary_.detectZeroCrossing(secondary, zeroAlpha_, threshold_);

    // The two channels are in quadrature. Which one crossed, and the
    // relative polarity of the other, tells us which way the record turns.
    if (primary_.swapped || secondary_.swapped) {
        bool forwards;
        if (primary_.swapped) {
            forwards = (primary_.positive != secondary_.positive);
        } else {
            forwards = (primary_.positive == secondary_.positive);
        }
        if (def_->flags & TC_SWITCH_PHASE) forwards = !forwards;

        if (forwards != forwards_) {
            forwards_ = forwards;
            validCounter_ = 0;  // bit order reverses; confidence is lost
        }
    }

    // Every crossing is a quarter of a carrier cycle of movement.
    if (!primary_.swapped && !secondary_.swapped) {
        pitchFilter_.observe(0.0);
    } else {
        double dx = 1.0 / def_->resolution / 4.0;
        if (!forwards_) dx = -dx;
        pitchFilter_.observe(dx);
    }

    // One bit is encoded per cycle, read as the amplitude of the primary
    // channel at the moment the secondary crosses zero.
    const bool wantPositive = ((def_->flags & TC_SWITCH_POLARITY) == 0);
    if (secondary_.swapped && primary_.positive == wantPositive) {
        // Halve both terms before subtracting so the difference cannot
        // overflow the signed range.
        const int32_t m = std::abs(primary / 2 - primary_.zero / 2);
        processBitstream(m);
    }

    timecodeTicker_++;
}

void Timecoder::updateScope(int32_t x, int32_t y) {
    if (++scopeDecim_ < kScopeDecim) return;
    scopeDecim_ = 0;

    // Normalise against the level the decoder has actually settled on
    // rather than against full scale. A cartridge running 30 dB below full
    // scale decodes perfectly well - refLevel_ adapts to it - but drawn
    // against full scale its circle is a dot in the corner of the window,
    // which reads as a broken signal when nothing is wrong. Scaled this
    // way the shape stays legible at any level, and the actual level is
    // reported separately as signalDb().
    float scale = 1.0f / 2147418112.0f;
    if (refLevel_ > 0) {
        const float ref = 1.0f / (static_cast<float>(refLevel_) * 1.6f);
        // Never magnify noise: cap the boost so a dead input stays small.
        scale = std::min(ref, scale * 512.0f);
    }
    scope_[scopeHead_ * 2] = x * scale;
    scope_[scopeHead_ * 2 + 1] = y * scale;
    scopeHead_ = (scopeHead_ + 1) % kScopePoints;
    if (scopeFill_ < kScopePoints) scopeFill_++;
}

void Timecoder::submit(const float* interleaved, size_t frames) {
    if (!def_ || !lut_) return;

    for (size_t n = 0; n < frames; n++) {
        const float lf = interleaved[n * 2];
        const float rf = interleaved[n * 2 + 1];

        const int32_t left = toFixed(lf);
        const int32_t right = toFixed(rf);

        int32_t primary, secondary;
        if (def_->flags & TC_SWITCH_PRIMARY) {
            primary = left;
            secondary = right;
        } else {
            primary = right;
            secondary = left;
        }

        processSample(primary, secondary);
        updateScope(left, right);

        rmsAccum_ += static_cast<double>(lf) * lf + static_cast<double>(rf) * rf;
        rmsCount_ += 2;
    }

    if (rmsCount_ >= 4096) {
        const double rms = std::sqrt(rmsAccum_ / rmsCount_);
        signalDb_ = rms > 1e-9 ? 20.0 * std::log10(rms) : -96.0;
        rmsAccum_ = 0.0;
        rmsCount_ = 0;
    }
}

int32_t Timecoder::position(double* when) const {
    if (validCounter_ <= kValidBits) return -1;
    if (!lut_) return -1;

    const int32_t r = lut_->lookup(bitstream_);
    if (r < 0) return -1;

    if (when) *when = timecodeTicker_ * dt_;
    return r;
}

size_t Timecoder::copyScope(float* xy, size_t maxPoints) const {
    const size_t n = std::min(scopeFill_, maxPoints);
    // Walk backwards from the write head so the newest point lands last.
    for (size_t i = 0; i < n; i++) {
        const size_t src = (scopeHead_ + kScopePoints - n + i) % kScopePoints;
        xy[i * 2] = scope_[src * 2];
        xy[i * 2 + 1] = scope_[src * 2 + 1];
    }
    return n;
}

}  // namespace tt
