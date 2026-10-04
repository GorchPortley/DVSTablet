# T-014: Library rescan walks rekordbox's thousands of ANLZ folders every time

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P1 | XS | haiku | low | no | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Scanner.kt`.

## Why
Opening the library re-walks every imported tree (README "Rescanning"). The
walk loops (`Scanner.kt:~46` and `~104`, `dir.listFiles()` then recurse on
`isDirectory`) skip nothing. A rekordbox stick has `PIONEER/USBANLZ/Pxxx/xxxxxxxx/`
— one folder per track, ~10 000 entries for 2 000 tracks — and every
`DocumentFile` entry costs binder queries. That is tens of seconds of
pointless work each time the library opens, competing with the audio thread.
macOS-prepared sticks also carry `._name.mp3` AppleDouble files that look like audio.

## What to change
1. In both walk loops, before recursing into a directory, skip it when its name
   (case-insensitive) is `PIONEER`, `System Volume Information`, `LOST.DIR`, or
   starts with `.`.
2. Skip files whose name starts with `._`.
3. Put the rule in one private helper (`isSkippedDir(name)`, `isSkippedFile(name)`) used by both loops.

## Do NOT
- Change the "never prune on an empty or failed listing" guard.
- Replace DocumentFile with DocumentsContract here (bigger change; see INBOX).

## Acceptance
- [x] Neither walk descends into `PIONEER/` or dot-directories.
- [x] Standard build passes.

## Hardware test (Adrian)
1. With the rekordbox stick imported, open the library: the rescan finishes noticeably faster; no tracks vanish.

## Implementation notes (2026-10-04, Haiku 4.5)
- Files changed: `app/src/main/java/com/turntablet/dvs/data/Scanner.kt`
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
