# T-029: Android-audio path: no disconnect detection, allocation in the callback

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P3 | S | sonnet | low | no | T-017 |

**Files you may touch:** `app/src/main/cpp/aaudio_device.cpp`, `app/src/main/cpp/aaudio_device.h`.

## Why
Only matters on the fallback "Android audio" path (built-in or class-compliant interface).
- No `AAudioStreamBuilder_setErrorCallback`: when the route changes or a USB
  DAC is unplugged the stream dies, `running_` stays true, the UI shows connected.
- `onOutput` grows `scratch_` with `assign` inside the real-time callback when
  a callback asks for more frames than before.

## What to change
1. Register an error callback on both streams that only does
   `disconnected_.store(true)` (a new `std::atomic<bool>`); make `running()`
   return false when it is set. Never stop/close streams from the callback.
   (T-017's poll then reports the disconnect.)
2. In `start()`, after opening, size `scratch_` from
   `AAudioStream_getBufferCapacityInFrames(out) * channels`; in the callback,
   if a request is still larger, output silence for that callback instead of allocating.

## Acceptance
- [x] No allocation in `onOutput`.
- [x] Standard build passes.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: aaudio_device.cpp, aaudio_device.h
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
