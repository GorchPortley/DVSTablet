# T-028: Starting a diagnostic capture can write into freed memory

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P3 | S | sonnet | low | yes | T-001 |

**Files you may touch:** `app/src/main/cpp/engine.cpp`, `app/src/main/cpp/engine.h`.

## Why
`Engine::startCapture` (non-audio thread) reallocates `capture_` while the
audio thread may be inside its copy loop writing to the old buffer;
`capturePair_` / `captureReady_` are plain variables with no ordering. Two
quick capture taps (or a new capture while one is stalled) can corrupt the heap.

## What to change
1. Make `capturePair_`, `captureReady_` and the write position `std::atomic`
   (`int`/`bool`/`size_t`).
2. Allocate `capture_` once at its largest size (the max capture length the UI
   offers) the first time a capture starts, and never reallocate it again.
   `startCapture` then only does: `capturePair_.store(-1, release)`, reset
   position, `captureReady_.store(false)`, `capturePair_.store(pair, release)`.
3. The audio thread loads `capturePair_` with `acquire` once per block and
   bounds-checks against the fixed buffer size.

## Acceptance
- [x] `capture_` is never resized after first allocation.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Setup → CAPTURE 5/6 twice quickly, then once more after it finishes: no crash; the capture file still pulls and analyses.

## Implementation notes (2026-11-29, sonnet)
- Files changed: app/src/main/cpp/engine.cpp, app/src/main/cpp/engine.h
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: fixed capacity is 16 s of stereo at 96 kHz (no UI max exists; seconds is clamped to it); added a start-side mutex and a capLimit_ atomic so a requested shorter length still ends the capture. captureFill_ is atomic and the audio thread loads it once per block.
