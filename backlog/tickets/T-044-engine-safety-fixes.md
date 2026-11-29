# T-044: Engine, player and driver safety fixes (from the inbox)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | M | opus | high | yes | — |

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
