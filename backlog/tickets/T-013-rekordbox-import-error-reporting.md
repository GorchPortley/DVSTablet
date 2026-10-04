# T-013: rekordbox import hides the real error (USB read failures look like "not a rekordbox stick")

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | S | sonnet | low | no | T-012 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/RekordboxImporter.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (status text only).

## Why
Adrian: "I keep getting errors with my USB". The importer's `readAll`
swallows every `Throwable` (including `OutOfMemoryError` and EIO from a
flaky stick) and returns null, so:
- a read error on `export.pdb` after `looksLikeRekordbox` succeeded is reported
  as "no export.pdb here - not a rekordbox stick", and the app may fall back to
  a plain folder scan (slow, no grids, and it rewrites rows — see T-005);
- an unreadable ANLZ file looks like "no grid", so the track is queued for full
  audio analysis over USB instead.
Nothing tells Adrian whether the stick, the hub power, or the parser is at fault.

## What to change
1. Make the read helper return a small sealed result:
   `Ok(bytes)`, `NotFound`, `IoError(message)` — catch `FileNotFoundException`
   → NotFound, other `IOException`/`SecurityException` → IoError. Let
   `OutOfMemoryError` propagate (do not catch `Throwable`).
2. If `export.pdb` gives `IoError`: stop the import with
   "Could not read export.pdb (<message>). Re-seat the stick; if the Audio 8 DJ
   shares the hub, stop audio and retry." — and do **not** fall back to a folder scan.
3. Count ANLZ failures separately from missing audio files, and log each with
   the exception class and message (`Log.w(TAG, ...)`).
4. Final status line: "Imported N tracks · M missing files · K unreadable analysis files".

## Do NOT
- Retry in loops or add delays.

## Acceptance
- [x] `catch (e: Throwable)` / `runCatching` no longer wraps reads in the importer.
- [x] A read failure never triggers the folder-scan fallback.
- [x] Standard build passes.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `app/src/main/java/com/turntablet/dvs/data/RekordboxImporter.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (status text only).
- Build: BUILD SUCCESSFUL (`tools/test.ps1`: 29 run, 0 failed).
- Deviations from the ticket:
  - `IllegalArgumentException` is also mapped to `NotFound`: SAF reports a missing document inside a tree that way ("Failed to determine if ... is child of ..."), so catching only `FileNotFoundException` would have killed the import on the first missing audio file.
  - The folder-scan fallback lives in `DjViewModel.importRekordbox`, driven by `looksLikeRekordbox`. To keep DjViewModel to status text, `looksLikeRekordbox` now returns true when export.pdb is present but its header read hits an `IoError`; `import()` then stops with the "Could not read export.pdb" message.
  - Also replaced the non-read `runCatching` in `directUri` / `DocumentFile.fromTreeUri` with `catch (IllegalArgumentException)` so no `runCatching` remains in the importer; dropped it around `DocumentFile.listFiles()` (which already swallows its own query failures).
  - Status line keeps the grid/cue/playlist counts, in parentheses after the track count: "Imported N tracks (G grids, C cued, P playlists) · M missing files (dirs) · K unreadable analysis files". The zero-import line also shows the missing count.
  - Unreadable = ANLZ `.DAT`/`.EXT` that exists but threw an I/O error; absent files (`.EXT` is often legitimately absent) are not counted. An unreadable audio file still counts as missing and is logged. If a direct-URI read fails and the listing fallback finds nothing, the I/O error is kept rather than reported as not found.
