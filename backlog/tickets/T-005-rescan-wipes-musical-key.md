# T-005: Re-scanning a folder erases imported musical keys

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P0 | XS | haiku | low | no | W-01 |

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
- [x] `importFile` preserves `musicalKey` for existing rows.
- [x] Standard build passes.

## Implementation notes (2026-10-04, haiku)
- Files changed: `app/src/main/java/com/turntablet/dvs/data/Scanner.kt`
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
- Fields carried over from existing: `bpm`, `firstBeat`, `musicalKey`, `peak`, `analyzed`, `addedAt`, `sourceId`. The fields not carried (title, artist, album, genre, duration, rate) come from file tags or are file-derived (uri, key); the fields set without carrying (id) are new or handled specially. No other fields beyond `musicalKey` required carrying.
