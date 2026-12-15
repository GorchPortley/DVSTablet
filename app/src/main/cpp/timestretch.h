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

//
// Since the follow-up to T-074 the default ("High") stretcher is Signalsmith
// Stretch (MIT, vendored under third_party/), wrapped by HqStretch below; the
// WSOLA (TimeStretch) stays as "Light". Both have the same render() call, so
// Player's release rules and crossfades do not care which one runs.

#pragma once

#include <cmath>
#include <cstdint>
#include <memory>

namespace tt {

// The "MT quality" setting, app-wide.
enum class StretchQuality : int {
    High = 0,   // Signalsmith Stretch (HqStretch)
    Light = 1,  // the in-house WSOLA (TimeStretch)
};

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

// Signalsmith Stretch, a streaming STFT stretcher, fed from the in-memory
// track. It has latency (inputLatency() + outputLatency(), ~140 ms), which
// is compensated by reading ahead rather than by moving the playhead: the
// input cursor runs inputLatency + speed * outputLatency ahead, so what
// comes out now is the audio at the playhead, and every position the deck
// reports (waveform, cues, quantize, slip, zones) stays as it is.
//
// The track is resampled to the output rate on the way in (same cubic as
// the vinyl path), so the stretcher transposes by exactly 1: speed changes
// tempo only.
//
// Engage and every jump of the playhead (seek, loop wrap, cue jump, slip
// return, zone jump, ABS skip) restart it with reset() + seek() at the new
// place: a buffer copy, no spectra computed in that block. Signalsmith's own
// outputSeek() would compute ~3 spectra at once (2.9 ms on the host for one
// block), a sure dropout on the tablet. A freshly seeked stretcher needs
// about one output latency before its output is whole, so for that long the
// WSOLA (`bridge_`, latency-free) plays, then crossfades into Signalsmith.
// The two are not phase-locked (on a tone at +8% they can half cancel), so
// the hand-over measures their correlation c over its first chunk and
// scales the linear fade to keep the level: g^2 + h^2 + 2ghc = 1.
// The stream being left fades out over kJumpFadeFrames.
//
// init() allocates (Signalsmith's configure() and the scratch buffers);
// call it only at engine setup, never on the audio thread. After that
// render() and reset() do not allocate, lock or log.
class HqStretch {
public:
    HqStretch();
    ~HqStretch();
    HqStretch(const HqStretch&) = delete;
    HqStretch& operator=(const HqStretch&) = delete;

    void init(unsigned outRate);
    // The next render primes at the playhead with no fade-in (the caller
    // crossfades from the vinyl path).
    void reset() { primed_ = false; }

    // Same contract as TimeStretch::render().
    void render(const PcmSource& src, float* out, unsigned frames, double startSec,
                double step, double speed, double startVol, double endVol);

    // inputLatency() + outputLatency(), output frames at unit speed: how far
    // ahead of the playhead the input is read.
    int latencyFrames() const;

    // Output frames rendered per process() call, the fade out of the stream
    // left on a jump, and the bridge-to-Signalsmith crossfade.
    static constexpr unsigned kChunk = 256;
    static constexpr unsigned kJumpFadeFrames = 256;    // 5.3 ms at 48 kHz
    static constexpr unsigned kBridgeFadeFrames = 256;  // 5.3 ms, one chunk
    // Limits the hand-over's level correction to +8 dB.
    static constexpr float kMinHandoverCorrelation = -0.68f;

private:
    struct Impl;
    // Fills `count` input frames starting at track frame `pos`, `inc` track
    // frames apart, into the planar input buffers.
    void fillInput(const PcmSource& src, double pos, double inc, int count);
    // reset() + seek() so the input history ends at track frame `inputAt`.
    void restart(const PcmSource& src, double inputAt, double inc, double speed);
    // One process() call of `n` output frames, feeding input up to `target`.
    void processTo(const PcmSource& src, double target, double inc, unsigned n,
                   float* outL, float* outR);

    std::unique_ptr<Impl> impl_;
    TimeStretch bridge_;     // plays while a restarted Signalsmith settles
    unsigned outRate_ = 48000;
    unsigned settle_ = 4320; // output frames from restart to a whole output
    bool primed_ = false;
    double in_ = 0.0;        // next input frame to feed, track frames
    double expectSec_ = 0.0; // playhead the next render should start at
    unsigned bridgeLeft_ = 0; // frames left of bridge-only output (settling)
    unsigned xfadeLeft_ = 0;  // frames left of the bridge-to-Signalsmith fade
    float xfadeCorr_ = 0.0f;  // their correlation, measured as it starts
    unsigned fadeLeft_ = 0;   // frames left of a jump's fade out
    unsigned fadePos_ = 0;    // read index into the old stream's tail
};

}  // namespace tt
