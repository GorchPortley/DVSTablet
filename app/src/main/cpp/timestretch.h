// TurnTablet - master tempo / key lock (T-074).
//
// A WSOLA time-stretcher written for this project (GPL-3, like the rest).
// The whole track is already in memory (track.h), so instead of streaming
// input through FIFOs the stretcher reads short segments straight from the
// PCM at the track's own pitch, each one started at the deck's playhead and
// nudged within a small seek window to the point that best continues the
// previous segment. Consequences:
//   - no buffers at all: nothing to allocate, at load or ever;
//   - the audio stays anchored to the playhead (within half a segment plus
//     the seek window, about +-10 ms), so there is no latency to compensate
//     and loops, cue jumps, quantize and slip keep working unchanged;
//   - timecode jitter moves where a segment starts, never the pitch, so it
//     cannot warble the key.
// See README "Master tempo" for why this and not a vendored library.

#pragma once

#include <cmath>
#include <cstdint>

namespace tt {

// When key lock lets go (normal vinyl behaviour instead), as fractions of
// nominal speed.
constexpr double kKeyLockBand = 0.25;           // |speed - 1| beyond this: vinyl
constexpr double kKeyLockJitter = 0.06;         // this far off the smoothed speed: a hand on the record
constexpr double kKeyLockRc = 0.05;             // smoothing of the speed, seconds
constexpr double kKeyLockEngageSeconds = 0.15;  // steady this long before key lock takes over
// Crossfade between the vinyl and key-locked paths.
constexpr unsigned kKeyLockFadeFrames = 256;    // 5.3 ms at 48 kHz

// Decides, block by block, whether the deck plays key-locked. Pure, for the
// host test. `exact` is for Internal mode, whose speed is the fader itself:
// no jitter to reject, so it engages at once and follows fader moves.
struct KeyLockGate {
    double smooth = 0.0;  // smoothed speed; also what centres the segments
    double steady = 0.0;  // seconds in band and steady
    bool on = false;

    void reset() { *this = KeyLockGate(); }

    bool update(double speed, double dt, bool exact) {
        smooth = exact ? speed : smooth + dt / (kKeyLockRc + dt) * (speed - smooth);
        const bool inBand = std::fabs(speed - 1.0) <= kKeyLockBand;
        const bool calm = exact || std::fabs(speed - smooth) <= kKeyLockJitter;
        if (!inBand || !calm) {
            on = false;
            steady = 0.0;
            return false;
        }
        if (!on) {
            steady += dt;
            if (exact || steady >= kKeyLockEngageSeconds) on = true;
        }
        return on;
    }
};

// Interleaved 16-bit stereo PCM, as Track holds it.
struct PcmSource {
    const int16_t* data = nullptr;
    int64_t frames = 0;
    unsigned rate = 44100;
};

class TimeStretch {
public:
    // Segment layout, milliseconds.
    static constexpr double kSequenceMs = 40.0;  // one segment, start to start
    static constexpr double kOverlapMs = 10.0;   // crossfade between segments
    static constexpr double kSeekMs = 8.0;       // +- search for the best join

    void init(unsigned outRate);
    // The next render starts a fresh segment at the playhead, no fade-in
    // (the caller crossfades from the vinyl path).
    void reset() { active_ = false; }

    // Renders `frames` interleaved stereo floats of `src` at its own pitch
    // while the playhead runs from `startSec` (track seconds) by `step`
    // track seconds per output frame. `speed` is the smoothed speed (1.0
    // nominal), used only to centre each segment on the playhead. The
    // volume ramps from startVol to endVol. Realtime-safe: no allocation,
    // no locks, bounded work.
    void render(const PcmSource& src, float* out, unsigned frames, double startSec,
                double step, double speed, double startVol, double endVol);

private:
    // Start of the segment that best continues the one read from `from`,
    // searched within the seek window around `target` (track frames).
    double bestJoin(const PcmSource& src, double from, double target) const;

    unsigned outRate_ = 48000;
    unsigned seqFrames_ = 1920;   // output frames per segment
    unsigned fadeFrames_ = 480;   // output frames of crossfade
    bool active_ = false;
    double cur_ = 0.0;            // read cursor of the segment playing, track frames
    double old_ = 0.0;            // the previous segment, fading out
    unsigned segLeft_ = 0;
    unsigned fadeLeft_ = 0;
    double expectSec_ = 0.0;      // playhead the next render should start at
};

}  // namespace tt
