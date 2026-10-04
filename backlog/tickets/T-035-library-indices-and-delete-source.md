# T-035: Missing DB indices make source/track deletion slow; deleteSource deletes while iterating

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P3 | S | sonnet | low | no | T-011 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Library.kt`.

## Why
- `crate_tracks` has primary key `(crate_id, track_id)`, so deleting by
  `track_id` scans the table; `tracks.source_id` has no index (used by
  `deleteSource` and the per-source count in `sources()`). Removing a
  2 000-track rekordbox source does thousands of full scans, each its own commit.
- `deleteSource` deletes rows from `tracks` while iterating a cursor over the
  same table; cursor window refills can skip rows on big sources.

## What to change
1. Bump the DB version by one. In `onUpgrade` (and `onCreate`):
   `CREATE INDEX IF NOT EXISTS idx_crate_tracks_track ON crate_tracks(track_id)` and
   `CREATE INDEX IF NOT EXISTS idx_tracks_source ON tracks(source_id)`.
2. `deleteSource`: collect the ids into a list first, close the cursor, then do
   all deletes inside `inTransaction { }` (added by T-011).

## Do NOT
- Change existing upgrade steps.

## Acceptance
- [x] Both indices exist after upgrade; `deleteSource` no longer deletes inside a cursor loop.
- [x] Standard build passes.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `app/src/main/java/com/turntablet/dvs/data/Library.kt` (DB version 2 -> 3; `createLookupIndices` called from `onCreate` and `onUpgrade` when `oldVersion < 3`, both indices `IF NOT EXISTS`, no tables dropped; `deleteSource` collects ids first, closes cursor, then deletes in `inTransaction`).
- Build: BUILD SUCCESSFUL; tools/test.ps1: 29 run, 0 failed.
- Deviations from the ticket: none (indices live in one small private helper shared by `onCreate`/`onUpgrade`).
