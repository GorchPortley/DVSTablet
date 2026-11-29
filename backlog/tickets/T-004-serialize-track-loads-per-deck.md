# T-004: Two loads onto one deck can race (wrong track, or freed memory on the audio thread)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P0 | S | sonnet | medium | no | T-001 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/cpp/jni_bridge.cpp`, `app/src/main/cpp/player.cpp`, `app/src/main/cpp/player.h`.

## Why
- `loadToDeck` launches an IO coroutine per press with no per-deck
  cancellation. Load A (uncached, slow) then B (cached, instant) on deck 1:
  B starts playing, then A finishes and silently replaces it mid-mix.
- Natively, `Engine::loadTrack` replaces `tracks_[d]` (a `unique_ptr`) without a
  lock; two IO threads doing it at once can double-delete/munmap a `Track` or
  hand the deck a pointer that is freed a moment later → SIGSEGV on the USB thread.
  `loadPreview` (IO) vs `unloadPreview` (Main) has the same shape.
- `Player::snapshot()` (polled from Main every 33 ms) reads `track_->...`
  without the player lock, so an unload can free the `Track` mid-read.

## What to change
1. Kotlin: `private val deckLoadJobs = arrayOfNulls<Job>(4)` (use the deck
   count constant if there is one). In `loadToDeck(deck, ...)`:
   `deckLoadJobs[deck]?.cancel(); deckLoadJobs[deck] = viewModelScope.launch(...) { ... }`
   and call `ensureActive()` immediately before `NativeEngine.nativeLoadTrack(...)`
   so a superseded load never reaches the engine.
2. JNI: take `g_lifecycle` (added by T-001) in `nativeLoadTrack`,
   `nativeUnloadTrack`, `nativeLoadPreview`, `nativeUnloadPreview`. Track
   loading (mmap + populate) can take ~0.5 s; that only delays other control
   calls, never audio.
3. `Player`: in `setTrack(...)`, store `duration` and `loaded` into new
   `std::atomic<double> durationCache_` / `std::atomic<bool> loadedCache_`;
   `snapshot()` reads those instead of dereferencing `track_`.

## Do NOT
- Lock anything in `Player::collect`/render beyond what exists today.
- Add a "deck is playing" lock-out (separate UX decision — see INBOX).

## Acceptance
- [x] `snapshot()` no longer dereferences `track_`.
- [x] Rapid LOAD A, LOAD B on one deck always ends with B loaded.
- [x] Standard build passes.

## Verify
- `grep -n "track_->" app/src/main/cpp/player.cpp` — none inside `snapshot`.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: DjViewModel.kt, jni_bridge.cpp, player.cpp, player.h
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none (NUM_DECKS used as deck count)
