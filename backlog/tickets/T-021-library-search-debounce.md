# T-021: Library search can show results for an older query; browse query is slower than needed

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | S | sonnet | low | no | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/data/Library.kt`.

## Why
`setSearch` (`DjViewModel.kt:524`) launches a new `refreshLibrary` query per
keystroke without cancelling the previous one. Shorter terms match more rows
and finish later, so typing "abc" quickly can end showing the results for "ab".
`Library.browse` calls `getColumnIndexOrThrow` (a linear name search) per
column per row.

## What to change
1. In `DjViewModel`: keep `private var browseJob: Job?`; `refreshLibrary`
   cancels it and starts the new query in it. In `setSearch`, `delay(150)`
   inside that job before querying (debounce).
2. In `Library.browse`: look up all column indices once before the row loop.

## Acceptance
- [x] Only the latest query's results are applied.
- [x] Standard build passes.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (`browseJob`, `refreshLibrary(debounceMs)`, `setSearch` passes 150, `ensureActive` import), `app/src/main/java/com/turntablet/dvs/data/Library.kt` (column indices hoisted in `query`).
- Build: BUILD SUCCESSFUL; `tools/test.ps1`: 29 run, 0 failed.
- Deviations from the ticket: (1) the debounce is a `debounceMs` parameter on `refreshLibrary` (default 0) rather than a `delay(150)` written inside `setSearch`, so the delay lives in the one cancellable job; behaviour is as specified. (2) Index hoisting is in `Library.query` (and `readTrack` was inlined into it) because `browse` has no row loop of its own; `browse` goes through `query`, so `allTracks`/`search`/`findByUri`/`unanalyzed` benefit too. (3) Added `ensureActive()` after the query, since the SQLite call itself cannot be cancelled.
