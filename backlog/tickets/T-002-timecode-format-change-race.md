# T-002: Changing timecode format or phono while streaming can crash the audio thread

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P0 | M | sonnet | medium | yes | T-001 |

**Files you may touch:** `app/src/main/cpp/engine.cpp`, `app/src/main/cpp/engine.h`, `app/src/main/cpp/timecode.h` (only if a getter is needed).

## Why
`nativeSetTimecodeFormat` (`jni_bridge.cpp:112`) calls
`Engine::setTimecodeFormat` (`engine.cpp:42`) on a UI/background thread while
the USB thread is running `Timecoder::submit` → `lut_->lookup()`.
`setTimecodeFormat` does `lut_.build(def)` → `table_.assign(size, kEmpty)`
(`timecode.cpp:79`), which **reallocates** when the bit width changes (Serato
20-bit ≈ 4 MB ↔ Traktor 23-bit ≈ 32 MB) and frees the table the audio thread
is reading → SIGSEGV mid-set. Even same-size formats rebuild in place while
lookups run, and `timecoders_[i].init(...)` runs concurrently with `submit()`.
The phono toggle takes the same path.

## What to change
1. **Never free a LUT that might be in use.** Replace the single `lut_` member
   with a cache: `std::map<const TimecodeDef*, std::unique_ptr<TimecodeLut>> luts_;`
   plus `TimecodeLut* activeLut_ = nullptr;`. A helper
   `TimecodeLut* lutFor(const TimecodeDef* def)` builds into a *new* object the
   first time a def is requested and returns the cached one afterwards. LUTs
   live until the Engine is destroyed (2-3 formats max in practice).
2. **Apply format changes on the audio thread.** Add to `Engine`:
   ```cpp
   struct PendingTc { const TimecodeDef* def; TimecodeLut* lut; bool phono; };
   PendingTc pendingTc_{};
   std::atomic<bool> tcPending_{false};
   ```
   `setTimecodeFormat(name, phono)`:
   - look up `def`, `TimecodeLut* lut = lutFor(def)` (built on this thread — fine);
   - update `formatName_`, `phono_`;
   - if no device is running (`!device_`): call `timecoders_[i].init(def, lut, sampleRate_, phono)` directly, as today;
   - else: write `pendingTc_ = {def, lut, phono};` then `tcPending_.store(true, std::memory_order_release);`
3. At the very top of `Engine::process(...)` (the audio callback):
   ```cpp
   if (tcPending_.load(std::memory_order_acquire)) {
       const PendingTc p = pendingTc_;
       for (int i = 0; i < kMaxDecks; i++) timecoders_[i].init(p.def, p.lut, sampleRate_, p.phono);
       tcPending_.store(false, std::memory_order_release);
   }
   ```
4. **Check before relying on step 3:** read `Timecoder::init` (`timecode.cpp` ~line 85-100).
   It must not allocate (no `new`, `vector::assign/resize`, `std::string`). If it
   does, set this ticket BLOCKED and say what allocates.
5. Callers inside `Engine` that call `setTimecodeFormat` while stopped
   (`engine.cpp:39`, `:68`) keep working through the direct path.

## Do NOT
- Pre-build every format at startup (32 MB each for Traktor-style formats).
- Add a mutex the audio thread waits on.

## Acceptance
- [x] No code path calls `TimecodeLut::build` on a LUT that a timecoder currently points to.
- [x] While a device is running, `Timecoder::init` is only called from `Engine::process`.
- [x] Standard build passes.

## Verify
- `grep -n "lut_\b\|lutFor\|tcPending_" app/src/main/cpp/engine.*` matches the design above.

## Hardware test (Adrian, on the tablet)
1. Audio 8 connected, deck 1 tracking Serato vinyl in ABS.
2. In Setup switch Control record to a Traktor format, then back to Serato side A, 5 times while the record spins. No crash.
3. Toggle Phono-level input on/off a few times while spinning. Lock returns within a second each time.

## Implementation notes (2026-11-29, sonnet)
- Files changed: app/src/main/cpp/engine.cpp, app/src/main/cpp/engine.h
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: added a setter-side mutex and a bounded (200 ms) wait for a previous hand-off to be consumed, returning false if it is not, so a second quick change cannot overwrite pendingTc_ while the audio thread reads it. Premise re-checked against the post-mixer engine: Timecoder::init does not allocate; the tcPending_ check sits at the top of Engine::process, before the mixer branch.
