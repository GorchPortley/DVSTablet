// TurnTablet - a single deck.
//
// Turns a timecode position/pitch into audio. The tracking behaviour
// (target position, sync pitch, skip threshold) follows xwax's player.c,
// which is GPL-3; this file is therefore GPL-3 too.

#pragma once

#include <atomic>
#include <cmath>
#include <cstdint>

#include "timecode.h"
#include "timestretch.h"
#include "track.h"

namespace tt {

// Needle-drop cue zones (T-067), REL mode only. The first kCueZoneCount
// minutes of the control record are one-minute zones; a needle drop into
// zone N plays hot cue N, the way Serato's "Drop to Cue Points" does.
constexpr double kCueZoneSeconds = 60.0;
constexpr int kCueZoneCount = 8;
// A position jump bigger than this is a needle drop, not a scratch.
constexpr double kCueZoneDropSeconds = 2.0;

// The zone (0-based) selected by a jump of `jumpSeconds` along the record
// that lands at `recordSeconds`, or -1 for none. Pure, for the host test.
inline int cueZoneForDrop(double jumpSeconds, double recordSeconds) {
    if (!(std::fabs(jumpSeconds) > kCueZoneDropSeconds)) return -1;
    if (!(recordSeconds >= 0.0)) return -1;
    const double z = recordSeconds / kCueZoneSeconds;
    if (z >= static_cast<double>(kCueZoneCount)) return -1;
    return static_cast<int>(z);
}

// Quantize (T-072). The grid is firstBeat + n * beatLen. Pure, for the
// host test.

// The beat nearest to `t`; `t` itself with no grid.
inline double snapToBeat(double t, double firstBeat, double beatLen) {
    if (!(beatLen > 0.0)) return t;
    return firstBeat + std::floor((t - firstBeat) / beatLen + 0.5) * beatLen;
}

// The first beat strictly ahead of `t` in the direction of play, so a
// quantized jump always has a boundary still to come.
inline double nextBeatBoundary(double t, bool forward, double firstBeat, double beatLen) {
    const double n = (t - firstBeat) / beatLen;
    const double k = forward ? std::floor(n) + 1.0 : std::ceil(n) - 1.0;
    return firstBeat + k * beatLen;
}

// Slip mode (T-073). While a slip event is active the track keeps running
// underneath at the deck's nominal speed; when it ends, playback returns
// to where it would have been. Pure parts here, for the host test.

// REL scratch detection, as fractions of the nominal speed.
constexpr double kSlipStartBand = 0.20;    // a departure beyond this is a scratch
constexpr double kSlipEndBand = 0.06;      // back within this counts as released
constexpr double kSlipEndSeconds = 0.10;   // ...for this long ends the scratch
constexpr double kSlipSettleSeconds = 0.25; // steady this long before arming
constexpr double kSlipMinSpeed = 0.5;      // below this the record is "stopped"
constexpr double kSlipSteadyRc = 0.1;      // smoothing of the steady speed
// `nominal` only follows within this band, so the start of a slow brake
// (hand on the platter) is not mistaken for a new nominal speed.
constexpr double kSlipTrackBand = 0.02;
// Crossfade from the event's audio to the slip position on return.
constexpr unsigned kSlipFadeFrames = 128;  // 2.7 ms at 48 kHz

// Where the slip position is `frames` samples later at `speed`.
inline double slipAdvance(double slipPos, double speed, unsigned frames, double sampleDt) {
    return slipPos + speed * sampleDt * static_cast<double>(frames);
}

// Tells a scratch from steady play by the record's speed alone. `nominal`
// is the record's last steady speed: it follows the record while it plays
// steadily and is frozen while a scratch is in progress.
struct ScratchDetector {
    double steady = 0.0;   // smoothed speed
    double nominal = 0.0;  // the speed the track runs at under a scratch
    double settled = 0.0;  // seconds near `steady` since the record last stopped
    double near = 0.0;     // seconds back near `nominal` during a scratch
    bool scratching = false;

    void reset() { *this = ScratchDetector(); }

    // Feeds one block's speed; returns true while a scratch is in progress.
    bool update(double pitch, double dt) {
        if (scratching) {
            const bool back = pitch * nominal > 0.0 &&
                              std::fabs(pitch - nominal) <= kSlipEndBand * std::fabs(nominal);
            near = back ? near + dt : 0.0;
            if (near < kSlipEndSeconds) return true;
            // Released. Re-armed at once, so back-to-back scratches count.
            scratching = false;
            steady = nominal;
            settled = kSlipSettleSeconds;
            return false;
        }
        const double ref = std::fabs(nominal);
        if (settled >= kSlipSettleSeconds && ref >= kSlipMinSpeed &&
            (pitch * nominal < 0.0 || std::fabs(pitch - nominal) > kSlipStartBand * ref)) {
            scratching = true;
            near = 0.0;
            return true;
        }
        steady += dt / (kSlipSteadyRc + dt) * (pitch - steady);
        const bool moving = std::fabs(steady) >= kSlipMinSpeed;
        const double dev = std::fabs(pitch - steady);
        const bool inBand = moving && dev <= kSlipEndBand * std::fabs(steady);
        // Once settled, a departure keeps it armed (it is what is being
        // looked for); only a stopped record has to settle again.
        if (!moving) settled = 0.0;
        else if (inBand) settled += dt;
        if (!moving || dev <= kSlipTrackBand * std::fabs(steady)) nominal = steady;
        return false;
    }
};

enum class DeckMode {
    Absolute,  // needle position maps to track position - full needle drop
    Relative,  // only speed is taken from the record; needle drops ignored
    Internal,  // ignore the record entirely and play at the pitch fader
};

// Lightweight snapshot for the UI. Copied out under no lock; fields are
// individually atomic-ish (doubles written by the audio thread, read by
// the UI). Tearing is harmless for a display.
struct DeckState {
    double trackPosition = 0.0;  // seconds into the track
    double recordPosition = 0.0; // seconds into the control record
    double pitch = 0.0;          // 1.0 == nominal speed
    double duration = 0.0;
    double signalDb = -96.0;
    double bpm = 0.0;
    bool locked = false;         // timecode decoded and trusted
    bool loaded = false;
    bool loopEnabled = false;
    double loopIn = 0.0;
    double loopOut = 0.0;
    int mode = 0;
    bool playing = false;      // Internal-mode transport
    bool cueZones = false;     // T-067: zones on and the deck is in REL
    int zoneJumps = 0;         // count of zone-triggered cue jumps
    int lastZone = -1;         // 0-based zone of the latest one
    bool slip = false;         // T-073: slip on and the deck is not in ABS
    double slipPosition = -1.0; // where the track would be; -1 with no event
};

class Player {
public:
    static constexpr int kNumCues = 8;

    void init(unsigned sampleRate);

    // The timecoder feeding this deck. May be null for internal playback.
    void setTimecoder(Timecoder* tc) { timecoder_ = tc; }

    // Track ownership stays with the caller (the engine). Swapping is
    // done under a spinlock the audio thread only ever tries to take.
    void setTrack(Track* t);

    // Renders `frames` interleaved stereo float samples, replacing the
    // contents of `out`. Realtime-safe: never allocates, never blocks.
    void collect(float* out, unsigned frames);

    void setMode(DeckMode m) { mode_ = m; }
    DeckMode mode() const { return mode_; }

    // Pitch fader used in Internal mode, as a ratio (1.0 == nominal).
    void setInternalPitch(double p) { internalPitch_ = p; }
    double internalPitch() const { return internalPitch_; }

    // Transport for Internal mode. The vinyl modes take their transport
    // from the record, so this has no effect in either of them.
    void setPlaying(bool on) { playing_ = on; }
    bool playing() const { return playing_; }

    // Re-map so that the current point on the record plays `trackSeconds`.
    void cueTo(double trackSeconds);
    // Make the current point on the record the start of the track.
    void recue() { cueTo(0.0); }

    void setCuePoint(int index, double trackSeconds);
    void clearCuePoint(int index);
    double cuePoint(int index) const;
    // With quantize on and the deck playing in REL or INT, the jump waits
    // for the next beat boundary (see collect()); otherwise it is immediate.
    void jumpToCue(int index);

    // T-072 quantize, one app-wide setting applied to every deck.
    void setQuantize(bool on) { quantize_.store(on, std::memory_order_relaxed); }

    // T-067 needle-drop cue zones; only acts in Relative mode.
    void setCueZones(bool on) { cueZones_.store(on, std::memory_order_relaxed); }

    // T-073 slip mode, per deck; no effect in Absolute mode.
    void setSlip(bool on) { slip_.store(on, std::memory_order_relaxed); }
    bool slip() const { return slip_.load(std::memory_order_relaxed); }
    // Hot cue press-and-hold. With slip on (REL/INT) the press is a slip
    // event: it jumps to the cue (quantized as jumpToCue) and the release
    // returns. Otherwise the press is a plain jumpToCue. collect() acts on it.
    void holdCue(int index) {
        if (index >= 0 && index < kNumCues) cueHold_.store(index, std::memory_order_release);
    }
    void releaseCue(int index) {
        int held = index;
        cueHold_.compare_exchange_strong(held, -1, std::memory_order_acq_rel);
    }

    // T-074 master tempo (key lock), per deck. collect() decides block by
    // block whether it actually engages (KeyLockGate).
    void setKeyLock(bool on) { keyLock_.store(on, std::memory_order_relaxed); }
    // "MT quality", app-wide (StretchQuality). A change waits until the
    // deck is not key-locked; if it is, key lock lets go and re-engages.
    void setKeyLockQuality(StretchQuality q) {
        klQuality_.store(static_cast<int>(q), std::memory_order_relaxed);
    }

    void setLoop(double inSeconds, double outSeconds);
    void setLoopEnabled(bool on) { loopEnabled_ = on; }
    void clearLoop();
    // Sets a loop of `beats` starting at the current position.
    void autoLoop(double beats);

    // Jumps `beats` along the track, snapped to the grid, carrying any
    // active loop with it.
    //
    // Only meaningful in Relative and Internal modes: in Absolute the
    // offset is re-derived from the timecode every block, so a jump would
    // be undone before it was heard. Returns false when it did nothing.
    bool beatJump(double beats);

    void setBeatGrid(double bpm, double firstBeatSeconds);
    double bpm() const { return bpm_; }

    double trackPosition() const { return position_ - offset_; }
    DeckState snapshot() const;

private:
    void syncToTimecode();
    // Returns true when it jumped (a needle drop) rather than nudged.
    bool retarget();
    // retarget()'s skip test alone: jumps position_ if it is too far out.
    bool skipToTarget();
    // Relative mode with cue zones on: follow the needle, but keep the
    // track where it is unless a drop lands in a zone with a cue set.
    void followNeedle();
    // Renders one contiguous run with no loop boundary inside it.
    void renderChunk(float* out, unsigned frames, double step, double startVol,
                     double endVol);
    // renderChunk() at the track's own pitch, through the stretcher (T-074).
    void renderStretched(float* out, unsigned frames, double step, double startVol,
                         double endVol);
    // Whichever of the two the key lock state asks for, crossfading on a
    // change. With key lock off and no fade running it is renderChunk().
    void renderPath(float* out, unsigned frames, double step, double startVol,
                    double endVol);
    // Slip (T-073), all on the audio thread. slipUpdate() runs once per
    // block before rendering; it returns true when the event just ended
    // and the track has been moved back to the slip position.
    bool slipUpdate(double dt, bool on);
    void slipStart(double trackPos);
    void slipCancel();
    // The speed the track runs at underneath the event.
    double slipSpeed() const;

    // Tracking constants, from xwax.
    static constexpr double kSyncTime = 0.5;      // seconds to pull back into sync
    static constexpr double kSyncPitch = 0.05;    // don't correct below this speed
    static constexpr double kSyncRc = 0.05;       // decay to 1.0 with no timecode
    static constexpr double kSkipThreshold = 0.125; // seconds; beyond this, jump
    static constexpr double kVolumeRamp = 7.0 / 8.0;
    static constexpr double kMaxSyncPitch = 4.0;  // clamp on the retarget correction

    Timecoder* timecoder_ = nullptr;
    Track* track_ = nullptr;
    // Written by setTrack; snapshot() reads these instead of dereferencing track_.
    std::atomic<double> durationCache_{0.0};
    std::atomic<bool> loadedCache_{false};
    std::atomic_flag lock_ = ATOMIC_FLAG_INIT;

    double sampleDt_ = 1.0 / 48000.0;

    // position_ is where the needle is on the *record*; the track is
    // played from (position_ - offset_).
    double position_ = 0.0;
    double offset_ = 0.0;
    double pitch_ = 0.0;
    double syncPitch_ = 1.0;
    double targetPosition_ = 0.0;
    bool haveTarget_ = false;
    double lastDifference_ = 0.0;

    double volume_ = 0.0;
    double internalPitch_ = 1.0;
    bool playing_ = false;
    DeckMode mode_ = DeckMode::Absolute;
    bool timecodeDisconnected_ = false;

    double cues_[kNumCues] = {-1, -1, -1, -1, -1, -1, -1, -1};

    std::atomic<bool> cueZones_{false};
    // False until one block has lined position_ up with the needle, so the
    // first sync after entering REL (or turning zones on) is not a "drop".
    bool zoneArmed_ = false;
    std::atomic<int> zoneJumps_{0};
    std::atomic<int> lastZone_{-1};

    std::atomic<bool> quantize_{false};
    // Track seconds of a quantized cue jump waiting for the next beat, or
    // -1 for none. Set by the UI thread, taken by collect().
    std::atomic<double> pendingCue_{-1.0};

    // Slip (T-073). The UI writes only the atomics; the rest is the audio
    // thread's.
    std::atomic<bool> slip_{false};
    std::atomic<int> cueHold_{-1};          // index held, -1 for none
    std::atomic<bool> slipCancelReq_{false}; // a track load drops the event
    std::atomic<double> slipGhost_{-1.0};   // published slipPos_, -1 idle
    int cueHoldSeen_ = -1;
    bool slipActive_ = false;
    double slipPos_ = 0.0;                  // track seconds
    // What keeps the event going; it ends when none is left.
    bool slipCue_ = false;
    bool slipLoop_ = false;
    bool slipPause_ = false;
    bool slipScratch_ = false;
    bool prevPlaying_ = false;
    ScratchDetector scratch_;

    // Master tempo (T-074). The UI writes only keyLock_ and klQuality_.
    std::atomic<bool> keyLock_{false};
    std::atomic<int> klQuality_{static_cast<int>(StretchQuality::High)};
    int klQualityUsed_ = static_cast<int>(StretchQuality::High);  // audio thread's
    KeyLockGate klGate_;
    TimeStretch stretch_;  // Light
    HqStretch hq_;         // High (allocates in init())
    bool klEngaged_ = false;   // the path being faded to / playing
    unsigned klFade_ = 0;      // frames left of the path crossfade

    bool loopEnabled_ = false;
    double loopIn_ = 0.0;
    double loopOut_ = 0.0;

    double bpm_ = 0.0;
    double firstBeat_ = 0.0;
};

}  // namespace tt
