# T-044: Engine, player and driver safety fixes (from the inbox)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | M | opus | high | yes | — |

**Files you may touch:** `app/src/main/cpp/player.{h,cpp}`, `app/src/main/cpp/timecode.cpp`,
`app/src/main/cpp/caiaq.{h,cpp}` (logging and error-string items only), `app/src/main/cpp/aaudio_device.cpp`,
`app/src/main/cpp/engine.cpp` (only if an item needs it).

## Why (from backlog/INBOX.md; confirm each premise against the current code first)
1. `timecode.cpp` zero-crossing tracker: `v - zero` may overflow int32 on a clipped input (trim cranked up) and drift the zero estimate. Compute in int64/double.
2. `player.cpp` ABS retarget can give a huge or negative sync pitch near scratch direction changes. Clamp it to a sane range (e.g. +/-4x) without changing normal tracking.
3. `player.cpp`: a stopped deck and an idle preview still run full cubic interpolation at zero volume every block. Add a fast path that writes silence when the deck is not moving and not producing sound.
4. `player.cpp`: a tiny loop plus a far seek spins the wrap loop many iterations, and seeking past an active loop snaps back into it. Wrap with fmod-style arithmetic; a seek outside the loop leaves the loop (disables it) rather than snapping back. (T-051 adds manual loop in/out on top of this.)
5. `caiaq.cpp`: the periodic `LOGI` every 5 s from the USB thread writes to logd. Gate it behind a debug flag that defaults off in release; keep the counters for diagnostics.
6. `caiaq.cpp`: `error_` (std::string) is written on the USB thread and read from the UI (start-failure path). Make it safe (write before the thread starts, or a fixed char buffer + atomic flag).
7. `caiaq.cpp`: `awaitReply` retries can stretch a timeout to 4x. Make the overall deadline absolute.
8. `aaudio_device.cpp`: the engine reads `sampleRate()` before `start()` opens the stream; a different negotiated rate would be missed. Report the negotiated rate after open and make the engine use it.

## Do NOT
- Touch caiaq output scheduling (CLAUDE.md rule 5) or any settled knob (rule 2).
- Allocate, lock, log or do I/O on the audio/USB thread (rule 1).

## Acceptance
- [ ] Each item done or marked "premise did not hold" in the notes; standard build passes.

## Hardware test (Adrian)
1. Normal set with the Audio 8 for 10 minutes: tracking, needle drops, scratching feel unchanged, no new crackle.
2. Set a small auto-loop, then tap far ahead on the overview: the deck jumps there and the loop is off.

## Implementation notes (2026-11-29, Opus 5.5)
- Files changed: timecode.h, player.h, player.cpp, caiaq.h, caiaq.cpp, engine.cpp; backlog/INBOX.md (drive.py note).
- Build: BUILD SUCCESSFUL (assembleRelease); testDebugUnitTest passes.
- Item by item (all premises held after the feature/plex merge):
  1. The zero tracker lives in `timecode.h` (`TimecodeChannel::detectZeroCrossing`), not timecode.cpp. Difference and threshold compares now in int64; update via double. One-function deviation from the file list.
  2. `retarget()` clamps syncPitch_ to +/-4 (`kMaxSyncPitch`). Normal tracking (pitch>0.05, |diff|<=0.125 s) gives ~0.8-1.33 at nominal speed, untouched.
  3. `collect()` fast path: step == 0 and volume 0 -> 0 -> memset, return (stopped Internal deck, idle preview, exactly-still record).
  4. Loop wrap is one `floor((pos-in)/len)*len` offset move. `cueTo()` (seek, hot cue, preview seek) outside [in,out) disables the loop. `beatJump()` sets the offset directly so its carried loop is kept. Absolute-mode needle drops still wrap into the loop (unchanged behaviour, now O(1)).
  5. caiaqstat dump gated by `statLog_`, read once in start() from `debug.turntablet.caiaqstat` (system property, default off). Not NDEBUG: tools/measure/drive.py reads it from release builds, so a runtime switch keeps it usable (INBOX note added).
  6. The one USB-thread write of error_ (iso input start failure) now goes to a fixed `threadError_[128]` + atomic flag; lastError() prefers it. All other error_ writes are on the caller's thread before the thread starts.
  7. awaitReply uses an absolute CLOCK_MONOTONIC deadline; per-read timeout is min(50 ms, remaining).
  8. aaudio_device.cpp already stores the negotiated rate after open (line 55); the gap was in Engine::startDevice. It now re-checks dev->sampleRate() after start() and, on mismatch, stops, re-inits decks/preview/mixer/timecoders at that rate (device detached so setTimecodeFormat takes the direct path) and starts once more. aaudio_device.cpp unchanged.
- Deviations from the ticket: item 1 edited timecode.h (where the code is); item 8 fixed in engine.cpp instead of aaudio_device.cpp.
