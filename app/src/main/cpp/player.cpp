// TurnTablet - deck implementation. Tracking logic after xwax, GPL-3.

#include "player.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace tt {
namespace {

// Catmull-Rom style cubic through four samples, evaluated at mu in [0,1).
// Cheap, and smooth enough that scratching does not alias audibly.
inline double cubicInterpolate(const double y[4], double mu) {
    const double a0 = y[3] - y[2] - y[0] + y[1];
    const double a1 = y[0] - y[1] - a0;
    const double a2 = y[2] - y[0];
    const double a3 = y[1];
    const double mu2 = mu * mu;
    return (mu * mu2 * a0) + (mu2 * a1) + (mu * a2) + a3;
}

}  // namespace

void Player::init(unsigned sampleRate) {
    sampleDt_ = 1.0 / sampleRate;
    position_ = 0.0;
    offset_ = 0.0;
    pitch_ = 0.0;
    syncPitch_ = 1.0;
    haveTarget_ = false;
    volume_ = 0.0;
    timecodeDisconnected_ = false;
    stretch_.init(sampleRate);
    hq_.init(sampleRate);  // allocates: engine setup only, never the audio thread
    klGate_.reset();
    klEngaged_ = false;
    klFade_ = 0;
}

void Player::setTrack(Track* t) {
    // The audio thread only ever try-locks, so blocking here is safe.
    while (lock_.test_and_set(std::memory_order_acquire)) {
    }
    track_ = t;
    durationCache_.store(t ? t->duration() : 0.0, std::memory_order_relaxed);
    loadedCache_.store(t && t->valid(), std::memory_order_relaxed);
    lock_.clear(std::memory_order_release);

    offset_ = position_;  // a freshly loaded track starts where the needle is
    haveTarget_ = false;
    syncPitch_ = 1.0;
    timecodeDisconnected_ = false;
    pendingCue_.store(-1.0, std::memory_order_relaxed);
    slipCancelReq_.store(true, std::memory_order_release);
    clearLoop();
}

void Player::syncToTimecode() {
    if (!timecoder_) {
        haveTarget_ = false;
        return;
    }

    double when = 0.0;
    const int32_t timecode = timecoder_->position(&when);

    // Past the safe zone we are into the run-out groove; stop trusting
    // absolute position but keep playing at the last known speed.
    if (timecode != -1 && static_cast<uint32_t>(timecode) > timecoder_->safe()) {
        timecodeDisconnected_ = true;
        haveTarget_ = false;
        return;
    }

    // Back in the playable zone: restore confidence in position tracking.
    if (timecode != -1 && static_cast<uint32_t>(timecode) <= timecoder_->safe()) {
        timecodeDisconnected_ = false;
    }

    pitch_ = timecoder_->pitch();

    // With cue zones on, Relative mode still tracks the needle so that a
    // drop can be detected; followNeedle() keeps it off the track.
    const bool zones =
        mode_ == DeckMode::Relative && cueZones_.load(std::memory_order_relaxed);
    if (!zones) zoneArmed_ = false;

    if (timecode == -1 || (mode_ == DeckMode::Relative && !zones)) {
        // Relative mode deliberately throws away absolute position, so a
        // needle drop does not move the track - only speed is followed.
        haveTarget_ = false;
    } else {
        const double tcpos = static_cast<double>(timecode) / timecoder_->resolution();
        // Extrapolate forward over the time since the code was read.
        targetPosition_ = tcpos + pitch_ * when;
        haveTarget_ = true;
    }
}

bool Player::skipToTarget() {
    const double diff = position_ - targetPosition_;
    lastDifference_ = diff;

    if (std::fabs(diff) > kSkipThreshold) {
        // Too far out to nudge - the needle was moved. Jump.
        position_ = targetPosition_;
        syncPitch_ = 1.0;
        return true;
    }
    return false;
}

bool Player::retarget() {
    if (skipToTarget()) return true;
    const double diff = lastDifference_;
    if (std::fabs(pitch_) > kSyncPitch) {
        // Bend the pitch slightly so we converge on the true position
        // over kSyncTime seconds rather than jumping audibly.
        syncPitch_ = pitch_ / (diff / kSyncTime + pitch_);
        // Near a direction change the denominator can pass through zero;
        // normal tracking stays well inside this range.
        syncPitch_ = std::clamp(syncPitch_, -kMaxSyncPitch, kMaxSyncPitch);
    }
    return false;
}

void Player::followNeedle() {
    // The needle-drop detector is retarget()'s skip test, without its
    // pitch nudge: REL takes only speed from the record. position_ drifts
    // from the needle between skips; a drift skip just moves the offset.
    const double from = position_;
    if (!skipToTarget()) {
        zoneArmed_ = true;
        return;
    }
    const double jump = position_ - from;
    const int zone = zoneArmed_ ? cueZoneForDrop(jump, position_) : -1;
    zoneArmed_ = true;

    if (zone >= 0 && cues_[zone] >= 0.0) {
        // A zone drop is a deliberate seek: it ends any slip event where
        // it stands, without the return (T-073).
        slipCancel();
        cueTo(cues_[zone]);
        lastZone_.store(zone, std::memory_order_relaxed);
        zoneJumps_.fetch_add(1, std::memory_order_release);
    } else {
        // Plain REL: move the mapping with the needle, so the track
        // carries on from where it was.
        offset_ += jump;
    }
}

// Slip (T-073). An event starts on a hot cue press (held), the first wrap
// of a loop, a pause in INT, or a scratch in REL; it lasts while any of
// them does. Starting records where the track is; from then slipPos_
// advances at slipSpeed() each rendered chunk. When the last cause ends,
// the track moves to slipPos_. A quantized cue press starts the event at
// the press, and the jump itself waits for the beat as usual; releasing
// before the beat drops the jump. Other seeks during an event (beat jump,
// a plain cue tap, waveform seek) are heard until the event ends.
void Player::slipStart(double trackPos) {
    if (slipActive_) return;
    slipActive_ = true;
    slipPos_ = trackPos;
}

void Player::slipCancel() {
    slipActive_ = false;
    slipCue_ = false;
    slipLoop_ = false;
    slipPause_ = false;
    slipScratch_ = false;
    scratch_.reset();
}

double Player::slipSpeed() const {
    if (mode_ == DeckMode::Internal) {
        // The pause itself does not stop the track underneath.
        return (playing_ || slipPause_) ? internalPitch_ : 0.0;
    }
    // REL: the record's last steady speed, never the scratch.
    return scratch_.nominal;
}

bool Player::slipUpdate(double dt, bool on) {
    const bool wasPlaying = prevPlaying_;
    prevPlaying_ = playing_;

    const int held = cueHold_.load(std::memory_order_acquire);
    const bool changed = held != cueHoldSeen_;
    cueHoldSeen_ = held;
    const bool pressed = changed && held >= 0;

    if (slipCancelReq_.exchange(false, std::memory_order_acq_rel) || !on) slipCancel();
    if (!on) {
        // Slip off or ABS: a held press is an ordinary trigger.
        if (pressed) jumpToCue(held);
        return false;
    }

    const double trackPos = position_ - offset_;

    if (pressed && cues_[held] >= 0.0) {
        slipStart(trackPos);
        slipCue_ = true;
        jumpToCue(held);
    } else if (changed && held < 0) {
        slipCue_ = false;
    }

    if (mode_ == DeckMode::Internal) {
        if (wasPlaying && !playing_) {
            slipStart(trackPos);
            slipPause_ = true;
        }
        if (playing_) slipPause_ = false;
    } else {
        slipPause_ = false;
    }

    if (mode_ == DeckMode::Relative) {
        if (scratch_.update(pitch_, dt)) {
            if (!slipScratch_) {
                slipStart(trackPos);
                slipScratch_ = true;
            }
        } else {
            slipScratch_ = false;
        }
    } else {
        scratch_.reset();
        slipScratch_ = false;
    }

    // The loop's part starts at its first wrap, in collect().
    if (!loopEnabled_) slipLoop_ = false;

    if (slipActive_ && !(slipCue_ || slipLoop_ || slipPause_ || slipScratch_)) {
        slipActive_ = false;
        // Also drops a quantized jump still waiting for its beat.
        cueTo(slipPos_);
        return true;
    }
    return false;
}

void Player::renderChunk(float* out, unsigned frames, double step, double startVol,
                         double endVol) {
    if (frames == 0) return;

    // Snapshot the track pointer; if the UI is swapping it we output
    // silence for this block rather than blocking the audio thread.
    if (lock_.test_and_set(std::memory_order_acquire)) {
        std::memset(out, 0, sizeof(float) * frames * 2);
        return;
    }
    Track* tr = track_;

    if (!tr || !tr->valid()) {
        std::memset(out, 0, sizeof(float) * frames * 2);
        lock_.clear(std::memory_order_release);
        return;
    }

    const double rate = tr->rate();
    const int64_t length = tr->frames();

    double sample = (position_ - offset_) * rate;
    const double sampleStep = step * rate;

    double vol = startVol;
    const double gradient = (endVol - startVol) / frames;

    for (unsigned s = 0; s < frames; s++) {
        int64_t sa = static_cast<int64_t>(sample);
        if (sample < 0.0) sa--;
        const double f = sample - static_cast<double>(sa);
        sa--;  // start of the 4-sample window

        double win[2][4];
        for (int q = 0; q < 4; q++, sa++) {
            const int16_t* ts = (sa < 0 || sa >= length) ? nullptr : tr->at(sa);
            if (ts) {
                win[0][q] = ts[0];
                win[1][q] = ts[1];
            } else {
                win[0][q] = 0.0;
                win[1][q] = 0.0;
            }
        }

        const double inv = vol / 32768.0;
        out[s * 2] = static_cast<float>(cubicInterpolate(win[0], f) * inv);
        out[s * 2 + 1] = static_cast<float>(cubicInterpolate(win[1], f) * inv);

        sample += sampleStep;
        vol += gradient;
    }

    lock_.clear(std::memory_order_release);
}

void Player::renderStretched(float* out, unsigned frames, double step, double startVol,
                             double endVol) {
    if (frames == 0) return;
    if (lock_.test_and_set(std::memory_order_acquire)) {
        std::memset(out, 0, sizeof(float) * frames * 2);
        return;
    }
    Track* tr = track_;
    if (!tr || !tr->valid() || tr->frames() <= 0) {
        std::memset(out, 0, sizeof(float) * frames * 2);
        lock_.clear(std::memory_order_release);
        return;
    }
    PcmSource src;
    src.data = tr->at(0);
    src.frames = tr->frames();
    src.rate = tr->rate();
    if (klQualityUsed_ == static_cast<int>(StretchQuality::High)) {
        hq_.render(src, out, frames, position_ - offset_, step, klGate_.smooth, startVol, endVol);
    } else {
        stretch_.render(src, out, frames, position_ - offset_, step, klGate_.smooth, startVol,
                        endVol);
    }
    lock_.clear(std::memory_order_release);
}

void Player::renderPath(float* out, unsigned frames, double step, double startVol,
                        double endVol) {
    if (klFade_ == 0) {
        if (klEngaged_) {
            renderStretched(out, frames, step, startVol, endVol);
        } else {
            renderChunk(out, frames, step, startVol, endVol);
        }
        return;
    }
    // Crossfade between the vinyl and key-locked paths, in short runs on
    // the stack (no allocation here). Both read from position_, so it is
    // stepped along per run and put back for collect() to advance.
    constexpr unsigned kRun = 128;
    float vinyl[kRun * 2];
    float locked[kRun * 2];
    const double p0 = position_;
    unsigned done = 0;
    while (done < frames) {
        const unsigned n = std::min(kRun, frames - done);
        const double v0 = startVol + (endVol - startVol) * (double(done) / frames);
        const double v1 = startVol + (endVol - startVol) * (double(done + n) / frames);
        renderChunk(vinyl, n, step, v0, v1);
        renderStretched(locked, n, step, v0, v1);
        const float* to = klEngaged_ ? locked : vinyl;
        const float* from = klEngaged_ ? vinyl : locked;
        float* o = out + done * 2;
        for (unsigned s = 0; s < n; s++) {
            float g = 1.0f;
            if (klFade_ > 0) {
                g = 1.0f - (static_cast<float>(klFade_) - 0.5f) /
                               static_cast<float>(kKeyLockFadeFrames);
                klFade_--;
            }
            o[s * 2] = to[s * 2] * g + from[s * 2] * (1.0f - g);
            o[s * 2 + 1] = to[s * 2 + 1] * g + from[s * 2 + 1] * (1.0f - g);
        }
        position_ += step * n;
        done += n;
    }
    position_ = p0;
}

void Player::collect(float* out, unsigned frames) {
    const double dt = sampleDt_ * frames;

    if (mode_ == DeckMode::Internal) {
        // Paused means the track does not advance. The volume ramp below
        // takes the level down with it, so the held sample is faded out
        // rather than left sitting there as a DC offset.
        pitch_ = playing_ ? internalPitch_ : 0.0;
        syncPitch_ = 1.0;
        haveTarget_ = false;
        zoneArmed_ = false;
    } else {
        syncToTimecode();

        if (haveTarget_ && mode_ != DeckMode::Relative) {
            retarget();
            haveTarget_ = false;
        } else {
            // haveTarget_ in Relative mode means cue zones are on; the
            // decay below still runs, so REL sounds the same either way.
            if (haveTarget_) {
                followNeedle();
                haveTarget_ = false;
            }
            // With nothing to aim at, let the correction decay back to
            // neutral so a stale value from a scratch does not persist.
            syncPitch_ += dt / (kSyncRc + dt) * (1.0 - syncPitch_);
        }
    }

    // Slip (T-073). Before the step is worked out, so that a return's
    // syncPitch_ reset and a held cue's jump both apply to this block.
    const bool slipOn = slip_.load(std::memory_order_relaxed) && mode_ != DeckMode::Absolute;
    const double offsetBefore = offset_;
    const bool slipReturned = slipUpdate(dt, slipOn);
    const double slipSpd = slipSpeed();

    // Fade with speed so that stopping the record is silent rather than
    // leaving a DC-ish tail, and so noise at a standstill is muted.
    double targetVolume;
    if (mode_ == DeckMode::Internal) {
        targetVolume = playing_ ? 1.0 : 0.0;
    } else {
        targetVolume = std::min(1.0, std::fabs(pitch_) * kVolumeRamp);
    }

    const double effPitch = pitch_ * syncPitch_;
    const double step = sampleDt_ * effPitch;

    // Master tempo (T-074): key-locked only while the deck runs steadily
    // near nominal speed; scratches, spin-backs, stops and big pitch
    // changes play as vinyl. With it off on this deck klEngaged_ stays
    // false and renderPath() is renderChunk(), exactly as before.
    bool klWant = false;
    if (keyLock_.load(std::memory_order_relaxed)) {
        klWant = klGate_.update(effPitch, dt, mode_ == DeckMode::Internal);
    } else {
        klGate_.reset();
    }
    // MT quality: switch stretchers only while neither is audible; if the
    // deck is key-locked, let go first (it re-engages on the new one).
    const int klQuality = klQuality_.load(std::memory_order_relaxed);
    if (klQuality != klQualityUsed_) {
        if (!klEngaged_ && klFade_ == 0) {
            klQualityUsed_ = klQuality;
        } else {
            klWant = false;
            klGate_.reset();
        }
    }
    if (klWant != klEngaged_) {
        klEngaged_ = klWant;
        klFade_ = kKeyLockFadeFrames;
        if (klWant) {
            stretch_.reset();
            hq_.reset();
        }
    }

    // A quantized cue jump (T-072) waits for the next beat below. If the
    // deck has since stopped, left REL/INT or lost its grid, there is no
    // beat to wait for: jump now, as an unquantized trigger would.
    double pending = pendingCue_.load(std::memory_order_acquire);
    if (pending >= 0.0 &&
        (mode_ == DeckMode::Absolute || bpm_ <= 0.0 || std::fabs(pitch_) <= kSyncPitch)) {
        cueTo(pending);
        pending = -1.0;
    }

    // Not moving and silent at both ends of the block (a stopped deck, an
    // idle preview): the interpolator would only multiply by zero.
    if (step == 0.0 && volume_ == 0.0 && targetVolume == 0.0) {
        std::memset(out, 0, sizeof(float) * frames * 2);
        klFade_ = 0;  // nothing audible to fade between
        if (slipActive_) slipPos_ = slipAdvance(slipPos_, slipSpd, frames, sampleDt_);
        slipGhost_.store(slipActive_ ? slipPos_ : -1.0, std::memory_order_relaxed);
        return;
    }

    unsigned done = 0;
    double vol = volume_;
    const double blockStart = position_;

    while (done < frames) {
        unsigned chunk = frames - done;

        // If a loop boundary falls inside this block, stop the run there
        // so the wrap is sample-accurate instead of block-quantised.
        if (loopEnabled_ && loopOut_ > loopIn_ && std::fabs(step) > 1e-12) {
            const double trackPos = position_ - offset_;
            double boundary;
            if (step > 0.0) {
                boundary = loopOut_;
            } else {
                boundary = loopIn_;
            }
            const double toBoundary = (boundary - trackPos) / step;
            if (toBoundary > 0.0 && toBoundary < static_cast<double>(chunk)) {
                chunk = static_cast<unsigned>(std::ceil(toBoundary));
                if (chunk == 0) chunk = 1;
                if (chunk > frames - done) chunk = frames - done;
            }
        }

        // Likewise stop at the beat a pending quantized jump waits for.
        bool fire = false;
        double beatAt = 0.0;
        if (pending >= 0.0 && std::fabs(step) > 1e-12) {
            const double trackPos = position_ - offset_;
            beatAt = nextBeatBoundary(trackPos, step > 0.0, firstBeat_, 60.0 / bpm_);
            const double toBeat = (beatAt - trackPos) / step;
            if (toBeat <= static_cast<double>(chunk)) {
                unsigned beatChunk = static_cast<unsigned>(std::ceil(toBeat));
                if (beatChunk == 0) beatChunk = 1;
                if (beatChunk < chunk) chunk = beatChunk;
                fire = true;
            }
        }

        const double chunkEndVol =
            volume_ + (targetVolume - volume_) * (double(done + chunk) / frames);

        renderPath(out + done * 2, chunk, step, vol, chunkEndVol);

        position_ += step * chunk;
        vol = chunkEndVol;
        done += chunk;
        if (slipActive_) slipPos_ = slipAdvance(slipPos_, slipSpd, chunk, sampleDt_);

        if (fire) {
            // Land as far past the cue as we are past the beat, so the
            // phase carries through the jump to the sample.
            cueTo(pending + (position_ - offset_ - beatAt));
            pending = -1.0;
        }

        // Wrap by moving the record-to-track mapping, so the record keeps
        // turning forwards while the track repeats. Whole loop lengths are
        // taken in one step, so a tiny loop cannot spin here.
        if (loopEnabled_ && loopOut_ > loopIn_) {
            const double len = loopOut_ - loopIn_;
            const double trackPos = position_ - offset_;
            if ((step > 0.0 && trackPos >= loopOut_) || (step < 0.0 && trackPos < loopIn_)) {
                // Slip: the first wrap is where the loop departs from the
                // track, so the event starts here, not at the loop's setting.
                if (slipOn) {
                    slipStart(trackPos);
                    slipLoop_ = true;
                }
                offset_ += std::floor((trackPos - loopIn_) / len) * len;
            }
        }
    }

    // Key-locked, the stretcher saw the jump and crossfades it itself.
    if (slipReturned && !klEngaged_) {
        // Crossfade out of where the event left the track, so the return
        // does not click. A fixed stack buffer: no allocation here.
        const unsigned n = std::min(frames, kSlipFadeFrames);
        float old[kSlipFadeFrames * 2];
        const double endPos = position_;
        const double endOffset = offset_;
        position_ = blockStart;
        offset_ = offsetBefore;
        renderChunk(old, n, step, volume_, volume_);
        position_ = endPos;
        offset_ = endOffset;
        for (unsigned s = 0; s < n; s++) {
            const float g = (static_cast<float>(s) + 0.5f) / static_cast<float>(n);
            out[s * 2] = out[s * 2] * g + old[s * 2] * (1.0f - g);
            out[s * 2 + 1] = out[s * 2 + 1] * g + old[s * 2 + 1] * (1.0f - g);
        }
    }
    slipGhost_.store(slipActive_ ? slipPos_ : -1.0, std::memory_order_relaxed);

    volume_ = targetVolume;
}

void Player::cueTo(double trackSeconds) {
    // Any seek supersedes a quantized jump still waiting for its beat.
    pendingCue_.store(-1.0, std::memory_order_relaxed);
    // A seek outside an active loop leaves the loop rather than being
    // snapped straight back into it by the wrap.
    if (loopEnabled_ && (trackSeconds < loopIn_ || trackSeconds >= loopOut_)) {
        loopEnabled_ = false;
    }
    // Keep the needle where it is and slide the track under it.
    offset_ = position_ - trackSeconds;
    syncPitch_ = 1.0;
}

void Player::setCuePoint(int index, double trackSeconds) {
    if (index < 0 || index >= kNumCues) return;
    cues_[index] = trackSeconds;
}

void Player::clearCuePoint(int index) {
    if (index < 0 || index >= kNumCues) return;
    cues_[index] = -1.0;
}

double Player::cuePoint(int index) const {
    if (index < 0 || index >= kNumCues) return -1.0;
    return cues_[index];
}

void Player::jumpToCue(int index) {
    const double p = cuePoint(index);
    if (p < 0.0) return;
    // Quantized: in REL/INT with the deck moving, collect() makes the jump
    // on the next beat. ABS takes its position from the record and a
    // stopped deck has no beat to wait for, so both jump now as before.
    const bool moving = mode_ == DeckMode::Internal
                            ? playing_ && internalPitch_ != 0.0
                            : std::fabs(pitch_) > kSyncPitch;
    if (quantize_.load(std::memory_order_relaxed) && bpm_ > 0.0 &&
        mode_ != DeckMode::Absolute && moving) {
        pendingCue_.store(p, std::memory_order_release);
        return;
    }
    cueTo(p);
}

void Player::setLoop(double inSeconds, double outSeconds) {
    if (outSeconds <= inSeconds) return;
    loopIn_ = inSeconds;
    loopOut_ = outSeconds;
    loopEnabled_ = true;
}

void Player::clearLoop() {
    loopEnabled_ = false;
    loopIn_ = 0.0;
    loopOut_ = 0.0;
}

void Player::autoLoop(double beats) {
    if (bpm_ <= 0.0 || beats <= 0.0) return;
    const double beatLen = 60.0 / bpm_;
    const double pos = trackPosition();

    // Snap the loop start to the beat grid so auto-loops stay musical.
    double start = pos;
    if (firstBeat_ >= 0.0) {
        const double n = std::floor((pos - firstBeat_) / beatLen + 0.5);
        start = firstBeat_ + n * beatLen;
    }
    setLoop(start, start + beats * beatLen);
}

bool Player::beatJump(double beats) {
    // Absolute mode ties the track to the record: the needle position IS
    // the track position, so there is nothing to jump.
    if (mode_ == DeckMode::Absolute) return false;
    if (bpm_ <= 0.0 || beats == 0.0) return false;

    const double beatLen = 60.0 / bpm_;
    const double from = trackPosition();
    double target = from + beats * beatLen;

    // Land on the grid rather than a beat-length away from wherever we
    // happened to be, so repeated jumps stay in phase.
    const double n = std::floor((target - firstBeat_) / beatLen + 0.5);
    target = firstBeat_ + n * beatLen;
    if (target < 0.0) target = 0.0;

    // Carry the loop along, the way every other DJ host does - otherwise
    // jumping with a loop active snaps straight back into it.
    if (loopEnabled_) {
        const double delta = target - from;
        loopIn_ += delta;
        loopOut_ += delta;
    }
    // Not cueTo(): the loop moved with us, so it must not be dropped.
    offset_ = position_ - target;
    syncPitch_ = 1.0;
    return true;
}

void Player::setBeatGrid(double bpm, double firstBeatSeconds) {
    bpm_ = bpm;
    firstBeat_ = firstBeatSeconds;
}

DeckState Player::snapshot() const {
    DeckState s;
    s.trackPosition = position_ - offset_;
    s.recordPosition = position_;
    s.pitch = pitch_;
    s.playing = playing_;
    s.duration = durationCache_.load(std::memory_order_relaxed);
    s.loaded = loadedCache_.load(std::memory_order_relaxed);
    s.signalDb = timecoder_ ? timecoder_->signalDb() : -96.0;
    s.locked = timecoder_ && timecoder_->locked() && !timecodeDisconnected_;
    s.bpm = bpm_;
    s.loopEnabled = loopEnabled_;
    s.loopIn = loopIn_;
    s.loopOut = loopOut_;
    s.mode = static_cast<int>(mode_);
    s.cueZones = mode_ == DeckMode::Relative && cueZones_.load(std::memory_order_relaxed);
    s.zoneJumps = zoneJumps_.load(std::memory_order_acquire);
    s.lastZone = lastZone_.load(std::memory_order_relaxed);
    s.slip = mode_ != DeckMode::Absolute && slip_.load(std::memory_order_relaxed);
    s.slipPosition = slipGhost_.load(std::memory_order_relaxed);
    return s;
}

}  // namespace tt
