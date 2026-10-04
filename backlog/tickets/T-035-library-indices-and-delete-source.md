# T-035: Missing DB indices make source/track deletion slow; deleteSource deletes while iterating

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P3 | S | sonnet | low | no | T-011 |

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
- [ ] Both indices exist after upgrade; `deleteSource` no longer deletes inside a cursor loop.
- [ ] Standard build passes.
