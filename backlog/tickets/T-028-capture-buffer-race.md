# T-028: Starting a diagnostic capture can write into freed memory

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P3 | S | sonnet | low | yes | T-001 |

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
- [ ] `capture_` is never resized after first allocation.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. Setup → CAPTURE 5/6 twice quickly, then once more after it finishes: no crash; the capture file still pulls and analyses.
