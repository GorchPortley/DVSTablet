# T-022: Rapid grid nudges are lost or applied out of order

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | S | sonnet | low | no | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`.

## Why
The grid nudge buttons (±1 ms, ±10 ms, ½ beat) compute the new `firstBeat`
from `selectedTrack`, but `selectedTrack` is only updated after the DB write
completes on `Dispatchers.IO`. Tapping +10 ms three times quickly reads the same
stale value each time (one nudge instead of three), and because IO is
multi-threaded the writes can land out of order.

## What to change
1. Find the nudge / set-grid functions (grep `nudge` and `applyGrid` /
   `applyTrackEdit`). Compute the new value from the current in-memory state
   and update `selectedTrack` (and decks holding that track, plus
   `nativeSetBeatGrid`) **synchronously on Main** first.
2. Then persist with the absolute value on a single-thread dispatcher:
   `private val dbWriter = Dispatchers.IO.limitedParallelism(1)`.

## Acceptance
- [x] Three quick +10 ms taps move the grid by 30 ms, in the UI and in the DB.
- [x] Standard build passes.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`.
  - Added `private val dbWriter = Dispatchers.IO.limitedParallelism(1)` and `currentTrack(track)` (freshest in-memory copy by id: `selectedTrack`, else a deck's track, else the argument).
  - `nudgeGrid` / `nudgeGridBeats` compute from `currentTrack(track)`, so a UI callback holding a pre-edit entry cannot drop the previous nudge.
  - `applyGrid` and `setGridHere` now call `applyTrackEdit(updated)` synchronously on Main (updates `selectedTrack`, decks holding the track, and `nativeSetBeatGrid`), then persist the absolute values via `viewModelScope.launch(dbWriter)`; only `refreshLibrary()` hops back to Main afterwards.
- Build: BUILD SUCCESSFUL (`tools/build.ps1`); `tools/test.ps1`: 29 run, 0 failed.
- Acceptance "three +10 ms taps = 30 ms" is satisfied by construction (each tap reads in-memory state already updated by the previous one; writes are serial and absolute), not exercised on a device.
- Deviations from the ticket:
  - Applied T-024 step 2's dbWriter option: `setCue` / `clearCue` now `viewModelScope.launch(dbWriter)` instead of `Dispatchers.IO` (requested by the orchestrator; fixes set-then-clear cue writes landing out of order).
  - Also converted `setGridHere` (a "set-grid function" per step 1), and added `currentTrack` so stale UI-held entries are handled. `setTrackBpm` and `reanalyze` still use the old pattern (see INBOX).
