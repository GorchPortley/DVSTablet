# T-013: rekordbox import hides the real error (USB read failures look like "not a rekordbox stick")

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | low | no | T-012 |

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
- [ ] `catch (e: Throwable)` / `runCatching` no longer wraps reads in the importer.
- [ ] A read failure never triggers the folder-scan fallback.
- [ ] Standard build passes.
