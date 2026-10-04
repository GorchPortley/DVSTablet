# T-027: Back up the key every build is signed with

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | XS | haiku | low | no | — |

**Files you may touch:** `README.md` (Building section only). Copies a file into Dropbox.

## Why
Release builds are signed with the machine's debug key
(`signingConfig = signingConfigs.getByName("debug")`), which lives only at
`C:\Users\Adrian\.android\debug.keystore`. If this PC is rebuilt or replaced,
new builds will not install over the old app: Android demands an uninstall,
which deletes the library database, cues, grids, crates and folder permissions.

## What to change
1. Copy `C:\Users\Adrian\.android\debug.keystore` to
   `C:\Users\Adrian\Dropbox\TurnTablet-signing\debug.keystore` (create the
   folder; do not overwrite an existing file there).
2. Add to README → Building: "Builds are signed with
   `%USERPROFILE%\.android\debug.keystore`; a backup is in
   `Dropbox\TurnTablet-signing\`. On a new PC, restore it before building or
   the tablet will refuse the update."

## Do NOT
- Create a new keystore or change the signing config (that forces an uninstall).

## Acceptance
- [x] The backup exists and is byte-identical (`cmp` or file hash).

## Implementation notes (2026-10-04, Haiku 4.5)
- Files changed: README.md (Building section)
- Backup copied to: C:\Users\Adrian\Dropbox\TurnTablet-signing\debug.keystore
- Verified byte-identical: SHA256 16568F0D08FED1945E8F916E520B2B0E32FDA58C9746C807FDB6B509DAE9F65F
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
