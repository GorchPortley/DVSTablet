# T-018: After backing out and reopening, the old tracks are still live in the engine

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | XS | haiku | low | no | T-004 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`.

## Why
`g_engine` is a process-wide native singleton; `DjViewModel.onCleared()`
(`:~1201`) only stops the device. On Android 11, Back finishes the activity and
clears the ViewModel while the process stays cached. Reopening creates a new
ViewModel with empty decks, but the engine decks still hold the previous
tracks, cues, loops and play state — the next needle drop can play last
session's track on a deck the UI shows as empty, and ~100 MB mmaps per track stay mapped.

## What to change
1. In `onCleared()`, after `nativeStopDevice()`, call
   `NativeEngine.nativeUnloadTrack(d)` for every deck index and
   `NativeEngine.nativeUnloadPreview()` (grep the exact names and the deck count).

## Acceptance
- [x] `onCleared` unloads all decks and the preview.
- [x] Standard build passes.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: DjViewModel.kt
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none (NUM_DECKS used as deck count)
