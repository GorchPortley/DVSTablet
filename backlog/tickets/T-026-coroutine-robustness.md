# T-026: Background jobs can crash the app or get stuck (no error handling, no re-entry guard)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | low | no | T-003 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`.

## Why
- `purgeUnavailable` sets `purging = true` (`:469`) and resets it at `:509`
  outside a `finally`; an exception leaves the purge button dead until restart.
- `analyzePending`, `importRekordbox` and `addFolder` launch on
  `viewModelScope` + `Dispatchers.IO` with no exception handler: a
  `SQLiteException` or a SAF exception (stick pulled mid-import) crashes the app.
- None has a re-entry guard: pressing ANALYSE twice, or an import's
  automatic analysis pass overlapping a manual one, runs two passes over the
  same tracks at once.

## What to change
1. Add one `CoroutineExceptionHandler` that logs (tag `TurnTablet`) and sets
   the visible status text to "<operation> failed: <message>". Use it for the
   launches of the four operations above.
2. `purging`: move the reset into `finally`.
3. `analyzePending`: keep `private var analyzeJob: Job?`; if it is active,
   return (the running pass will pick up new tracks or the user can press again).
   Same pattern for `importRekordbox` (`importJob`).

## Acceptance
- [ ] An exception inside any of the four jobs shows a status message instead of crashing.
- [ ] Standard build passes.
