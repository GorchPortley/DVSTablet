# T-021: Library search can show results for an older query; browse query is slower than needed

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | low | no | W-01 |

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
- [ ] Only the latest query's results are applied.
- [ ] Standard build passes.
