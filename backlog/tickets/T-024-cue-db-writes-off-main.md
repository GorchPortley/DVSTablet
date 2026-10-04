# T-024: Setting or clearing a cue writes SQLite on the main thread

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | XS | haiku | low | no | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`.

## Why
`setCue` / `clearCue` in `DjViewModel` call `library.setCue` /
`library.clearCue` directly on Main. On cheap eMMC, with a decode or import
writing at the same time, a commit can take tens of milliseconds — a stutter
right when a cue is set mid-mix.

## What to change
1. Keep the native call and UI state update where they are (immediate).
2. Move only the `library.setCue(...)` / `library.clearCue(...)` call into
   `viewModelScope.launch(Dispatchers.IO) { ... }` (or the `dbWriter` from
   T-022 if it exists).

## Acceptance
- [x] No `library.` write in `setCue`/`clearCue` runs on Main.
- [x] Standard build passes.

## Implementation notes (2026-10-04, haiku)
- Files changed: DjViewModel.kt
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
