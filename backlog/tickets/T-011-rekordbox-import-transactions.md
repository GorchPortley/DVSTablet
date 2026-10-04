# T-011: Speed up rekordbox import: batch DB writes in transactions, fix playlist order

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | M | sonnet | low | no (a stick to measure) | T-005 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Library.kt`, `app/src/main/java/com/turntablet/dvs/data/RekordboxImporter.kt`.

## Why
Adrian: "rekordbox loading is kinda slow". There is no `beginTransaction`
anywhere in the app. Per track, the importer does `findByUri`, `upsertTrack`
(which calls `findByUri` again), another `findByUri` to get the id, then up to 8
separate `setCue` writes and the playlist inserts — every statement its own
autocommit (journal write + sync on cheap eMMC). For 2 000 tracks that is
tens of thousands of commits.

Playlist order: crate entries take their sort key from
`System.currentTimeMillis()`. Today each slow autocommit happens to land on a
new millisecond; batched, many entries share one value and playlist order
scrambles. Fix both together.

## What to change
1. `Library`: add
   ```kotlin
   fun <T> inTransaction(block: () -> T): T {
       val db = writableDatabase
       db.beginTransactionNonExclusive()
       try { val r = block(); db.setTransactionSuccessful(); return r } finally { db.endTransaction() }
   }
   ```
2. `Library`: enable WAL so readers (UI, analysis) are not blocked by an import
   batch — in the open-helper `init` call `setWriteAheadLoggingEnabled(true)`
   (or in `onConfigure`: `db.enableWriteAheadLogging()`).
3. `RekordboxImporter`: process tracks in chunks of 100; wrap each chunk's
   upserts + cue writes in `library.inTransaction { ... }`. Keep reading files
   (ANLZ) **outside** the transaction where the structure allows; if not, keep
   chunks at 100 so one chunk holds the lock for well under a second.
4. Use the id `upsertTrack` returns (check its return type) instead of a second
   `findByUri`. If it returns nothing useful, make it return the row id.
5. Playlists: give crate entries an explicit, increasing sort value from the
   playlist entry index (add a `sort: Long` parameter to the crate-insert
   method used by the importer, defaulting to the current behaviour for other callers).
6. Log total import time: `Log.i(TAG, "rekordbox import: N tracks in X ms")`.

## Do NOT
- Wrap the whole import in a single transaction.
- Change what is imported.

## Acceptance
- [ ] Import writes happen inside `inTransaction` chunks.
- [ ] Imported playlists keep rekordbox order.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. Before installing, note how long importing the stick takes; after, compare (logcat line `rekordbox import:` has the number).
2. Open a rekordbox playlist crate: order matches rekordbox.
