# T-068: Automatic library backup

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | S | sonnet | low | tab | T-054 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/LibraryBackup.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/ui/SetupSheet.kt`,
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (picker launcher), `app/src/main/java/com/turntablet/dvs/data/Settings.kt`.

## Why
Adrian lost his hand-set cues and grids once (2026-11-30, uninstall) and has since spent days
sorting. T-054's EXPORT only helps if he remembers to press it.

## What to change
1. Setup -> LIBRARY BACKUP: **AUTO BACKUP FOLDER** - pick a folder once (SAF
   `OpenDocumentTree`, take a persistable permission). Show the folder and the last backup time.
2. Write the same JSON as EXPORT to `turntablet-backup-YYYY-MM-DD.json` in that folder:
   when the app goes to the background (`onStop`) if the library changed since the last backup,
   at most once per hour, plus right before any DB schema upgrade runs (copy what exists first).
3. Keep the newest 14 files; delete older `turntablet-backup-*.json` only (never other files).
4. Never on the main thread; a failed write shows in the status line and does not crash.

## Do NOT
- Write to app-private or Android/data dirs (they die with an uninstall).

## Acceptance
- [ ] With a folder picked, backgrounding after an edit writes a dated backup; no edit, no write.
- [ ] More than 14 backups: the oldest are removed, nothing else in the folder is touched.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Setup: pick Download/TurnTablet as the auto backup folder. Tag a track, go to the home screen: a dated JSON appears there.

## Implementation notes (2026-12-14, sonnet)
- Files changed: data/LibraryBackup.kt (new `AutoBackup` object), DjViewModel.kt, MainActivity.kt (picker + onStop), ui/SetupSheet.kt. Settings.kt not needed (existing getString/getLong keys).
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: Library.kt is not a touchable file, so the pre-upgrade backup is not inside onUpgrade. Instead, before `Library` is constructed, if the app was (re)installed since the last run (PackageInfo.lastUpdateTime) and a folder is set, the raw library.db (+ -wal) is copied read-only to `turntablet-backup-pre-upgrade-v<N>-<date>.db` in the folder (synchronous on the VM-init thread, because it must precede the DB open). These .db files never match the delete pattern. "Library changed" is detected by hashing the export minus its timestamp. Pruning matches only `turntablet-backup-YYYY-MM-DD.json`.
