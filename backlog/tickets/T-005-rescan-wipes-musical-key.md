# T-005: Re-scanning a folder erases imported musical keys

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P0 | XS | haiku | low | no | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Scanner.kt`.

## Why
`Scanner.importFile` builds a fresh `TrackEntry` and calls
`library.upsertTrack(...)` (`Scanner.kt:171-188`). It carries `bpm`,
`firstBeat`, `peak`, `analyzed`, `addedAt` and `sourceId` over from `existing`
but **not `musicalKey`**, so it is written back as the default (empty). Any
re-import of a known file — re-adding the same folder, or the rekordbox import
falling back to a folder scan after a read error — wipes every key that came
from rekordbox. Keys only come from rekordbox, so they never come back.

## What to change
1. In the `TrackEntry(...)` inside `importFile`, add
   `musicalKey = existing?.musicalKey ?: "",` (check the exact field name with
   `grep -n "musicalKey" app/src/main/java/com/turntablet/dvs/data/Library.kt`).
2. Compare the constructor's parameter list against the fields set here. Any
   other field that only an import or the user sets (not the file's tags) must
   also be carried from `existing` the same way. List what you carried in the
   implementation notes.

## Do NOT
- Change `Library.upsertTrack`.

## Acceptance
- [ ] `importFile` preserves `musicalKey` for existing rows.
- [ ] Standard build passes.
