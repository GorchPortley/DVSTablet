# W-02: One-command build script + Gradle wrapper

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P0 | S | haiku | low | no | W-01 |

**Files you may touch:** `tools/build.ps1` (new), `gradlew`, `gradlew.bat`, `gradle/wrapper/*` (new), `CLAUDE.md` (Build section only).

## Why
The build command (JAVA_HOME + a hash-named `gradle.bat` path + an output
filter) was retyped ~140 times across sessions. It also depends on a Gradle
distribution in `~/.gradle/wrapper/dists` that Gradle's cache cleanup can
delete, at which point every documented build command breaks.

## What to change
1. Generate a wrapper pinned to the version in use (PowerShell tool):
   ```
   $env:JAVA_HOME='C:\Program Files\Android\Android Studio\jbr'; & 'C:\Users\Adrian\.gradle\wrapper\dists\gradle-9.7.0-bin\d4tj7w02tcgubx9zk9hbippn6\gradle-9.7.0\bin\gradle.bat' -p 'C:\Users\Adrian\Documents\Projects\DVSTablet' wrapper --gradle-version 9.7.0
   ```
2. Create `tools/build.ps1`:
   - `param([ValidateSet('release','debug')][string]$Variant='release', [switch]$Full)`
   - If `$env:JAVA_HOME` is empty, set it to `C:\Program Files\Android\Android Studio\jbr`.
   - Task name: `:app:assembleRelease` or `:app:assembleDebug`.
   - Run `& "$PSScriptRoot\..\gradlew.bat" -p "$PSScriptRoot\.." $task --console=plain`, capturing output.
   - Unless `-Full`, print only lines matching
     `^e: |error:|warning:.*\.(kt|cpp|h):|FAILED|BUILD ` (first 40).
   - On success print the APK path and its size in MB. Exit with gradle's exit code.
3. In `CLAUDE.md` → Build, replace the long command with
   `powershell -ExecutionPolicy Bypass -File tools/build.ps1` (add `-Variant debug`
   or `-Full` for the raw log). Keep the old command as a one-line fallback.

## Do NOT
- Change `app/build.gradle.kts`, versions, ABIs or compiler flags.

## Acceptance
- [ ] `tools/build.ps1` prints `BUILD SUCCESSFUL` and the APK path.
- [ ] `gradlew.bat` and `gradle/wrapper/gradle-wrapper.properties` exist and reference 9.7.0.

## Verify
- Run the script twice; the second run is fast (tasks up to date).

## Implementation notes (2026-10-04, Haiku 4.5)
- Files changed: tools/build.ps1 (new), gradlew, gradlew.bat, gradle/wrapper/gradle-wrapper.properties (new), CLAUDE.md
- Build: BUILD SUCCESSFUL (both first and second runs verified)
- Deviations from the ticket: none
