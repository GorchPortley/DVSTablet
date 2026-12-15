# T-069: Played history and "played" markers

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | S | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`,
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring), `app/src/main/java/com/turntablet/dvs/data/LibraryBackup.kt`.

## Why
While playing out, it helps to see what has already been played tonight (Serato/rekordbox dim
played tracks and keep a history).

## What to change
1. A track counts as played when a deck has played it for 30 s of audio. Record
   `(track_id, played_at)` in a new `history` table (schema bump with onUpgrade that only CREATEs;
   keep every existing row).
2. Library rows of tracks played in the current session (since app start, or since a manual NEW
   SESSION) are dimmed with a small check.
3. A **HISTORY** facet/view listing sessions newest first; inside, the tracks in play order with
   times. SELECT ALL / file into a crate works there (T-056).
4. History is included in LibraryBackup export/import.

## Acceptance
- [ ] Playing a track 30 s dims it in the library; loading without playing does not.
- [ ] HISTORY shows tonight's tracks in order; a crate can be made from it.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Play three tracks for a minute each: they are dimmed with a check. HISTORY lists them in order.

## Implementation notes (2026-12-14, Sonnet 5.5)
- Files changed: data/Library.kt (DB v8, `history` table, history queries), data/LibraryBackup.kt (export/import "history"), DjViewModel.kt (30 s detection in the existing UI poll loop, HISTORY facet, NEW SESSION), ui/LibraryPane.kt (dimmed row + check, HISTORY facet button, NEW SESSION button, play time), MainActivity.kt (wiring).
- onUpgrade (version 8) only runs `CREATE TABLE IF NOT EXISTS history (...)` and `CREATE INDEX IF NOT EXISTS idx_history_session`; also created in onCreate. No existing table or row is touched.
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none. Inside a session, a track played twice is listed once (first play time) because the list is keyed by track id; both plays stay in the table.
