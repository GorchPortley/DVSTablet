# T-022: Rapid grid nudges are lost or applied out of order

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | low | no | W-01 |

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
- [ ] Three quick +10 ms taps move the grid by 30 ms, in the UI and in the DB.
- [ ] Standard build passes.
