# W-03: `tools/ship.ps1` — bump, build, check ABI, deliver to Dropbox

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | S | sonnet | low | no | W-02 |

**Files you may touch:** `tools/ship.ps1` (new), `.claude/skills/ship/SKILL.md` (only the first paragraph), `backlog/SHIPPED.md`.

## Why
Every delivery repeated the same manual steps: edit versionCode/versionName,
build, find the APK, copy it to `C:\Users\Adrian\Dropbox` as
`TurnTablet-0.NN.apk`, copy the README beside it. `/ship` documents the steps;
this makes them one command.

## What to change
Create `tools/ship.ps1` with `param([switch]$Install, [switch]$NoBump)`:
1. Read `versionCode = (\d+)` and `versionName = "0\.(\d+)\.0"` from
   `app/build.gradle.kts`. Unless `-NoBump`, write back code+1 and minor+1.
   If `Dropbox\TurnTablet-0.<minor>.apk` already exists, bump again — never overwrite.
2. Run `tools/build.ps1 -Variant release`; stop on failure.
3. Open the APK with `[System.IO.Compression.ZipFile]::OpenRead` and require an
   entry `lib/armeabi-v7a/libturntable.so`; otherwise stop with
   "APK has no armeabi-v7a library - the tablet is 32-bit only".
4. Copy the APK to `C:\Users\Adrian\Dropbox\TurnTablet-0.<minor>.apk` and
   `README.md` to `...\TurnTablet-0.<minor>-README.md`.
5. Append `- 0.<minor> (<yyyy-MM-dd>):` to `backlog/SHIPPED.md`. (The agent
   running `/ship` fills in ticket IDs and hardware tests after it.)
6. `-Install`: adb path from CLAUDE.md; use serial `R52N50ZD57N` if
   `adb devices` lists it, else `adb connect 192.168.1.16:5555`; then
   `adb install -r`. An install failure is reported but does not fail the ship.
7. Print version, Dropbox path and size in MB.
8. Edit the first paragraph of `.claude/skills/ship/SKILL.md` only if needed so it says to run this script.

## Do NOT
- Delete or overwrite any existing Dropbox file.

## Acceptance
- [x] Re-running with `-NoBump` for an already-delivered version bumps instead of overwriting.
- [x] Output names the Dropbox file and confirms the armeabi-v7a library.

## Verify
- Test once with the Dropbox path temporarily pointed at a scratch folder, then restore it.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `tools/ship.ps1` (new). `.claude/skills/ship/SKILL.md` already said to run the script, so it was not edited.
- Build: BUILD SUCCESSFUL (`tools/build.ps1`; `tools/test.ps1` 29 run, 0 failed)
- Verified against a scratch Dropbox folder only (seeded with 0.45 apk + 0.46 README-only): `-NoBump` skipped to 0.47 without overwriting either seeded file; a collision-free `-NoBump` run delivered 0.45; a missing folder stops with exit 1. The test bump to 0.47 and the SHIPPED.md lines were reverted with `git checkout`; the real Dropbox was not touched.
- `-Install` is untested (it would touch the tablet).
- Deviations from the ticket: added `-DropboxDir` (default `C:\Users\Adrian\Dropbox`) so the Verify step needs no source edit; a failure after the bump restores `app/build.gradle.kts`; a soft cross-check of the built APK's version against `output-metadata.json`; delivery also bumps if only the README name is taken.
