# T-027: Back up the key every build is signed with

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | XS | haiku | low | no | — |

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
- [ ] The backup exists and is byte-identical (`cmp` or file hash).
