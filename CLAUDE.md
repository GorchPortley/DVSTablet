# TurnTablet — agent brief

Android DVS host: Serato control vinyl → Native Instruments **Audio 8 DJ** →
tracks on a Samsung tablet. **No mixer by design**: each deck goes out its own
stereo pair to Adrian's hardware mixer. GPL-3 (xwax + Linux `snd-usb-caiaq`
derivation — not negotiable). `docs/DESIGN.md` records the design decisions and
measurements; read the relevant section before changing behaviour it describes.

## Work comes from the backlog
- Tickets live in `backlog/tickets/` and are indexed in `backlog/BACKLOG.md`.
- To implement one, follow `.claude/skills/do-ticket/SKILL.md` (`/do-ticket T-012`).
- One ticket per session. Stay inside the ticket's "Files you may touch".
- Found something else? Append it to `backlog/INBOX.md`; do not fix it in passing.

## Device facts (do not re-discover)
- **Current tablet (since 2026-11): onn 12 Tablet Pro**, model `100146663`,
  Android 14 / API 34, MediaTek MT8781 (mt6789), ABIs arm64-v8a + armeabi-v7a,
  2560x1600 landscape. Audio HAL: 48 kHz, 1024-frame HAL buffer (AAudio burst
  not yet measured). The installed app is signed with this PC's debug key
  (reinstalled 2026-11-30), so cloud / `/ship` APKs need an uninstall first.
- Old tablet: Galaxy Tab A 10.1 **SM-T510, Android 11 / API 30, armeabi-v7a ONLY**
  (32-bit Exynos 7904), AAudio 48 kHz / 192-frame burst. docs/DESIGN.md's latency
  and glitch measurements were taken on it; re-measure on the onn before
  relying on them. An APK without armeabi-v7a fails there with "App not installed".
- Audio 8 DJ needs a powered hub; failure to enumerate is usually power, not
  code. USB VID 0x17cc.
- adb: `C:/Users/adria/AppData/Local/Android/Sdk/platform-tools/adb.exe`. onn USB
  serial `6000387K2475002305` (Galaxy: `R52N50ZD57N`); onn wireless
  `192.168.0.58:5555` (DHCP; resets on every reboot, re-arm with `adb tcpip 5555`
  while on USB). The tablet has ONE USB port: while it is cabled to the PC
  the Audio 8 DJ is NOT attached, so hardware measurements are impossible then.
- **NEVER erase Adrian's library on the tablet** (Adrian, 2026-12-14: he has spent days
  sorting it). No `adb uninstall`, `pm clear`, "clear data", deleting the app's files, or a
  DB migration that drops/recreates tables. Install only with `adb install -r` (tt.py
  install). If an install fails (e.g. INSTALL_FAILED_UPDATE_INCOMPATIBLE, signature
  mismatch), STOP and ask Adrian; never uninstall to get past it. Schema changes must
  ALTER/migrate and keep every row. Ask him to run Setup → LIBRARY BACKUP → EXPORT before
  installing anything with a DB schema change.
- In Git Bash, prefix adb calls that take device paths with `MSYS_NO_PATHCONV=1`,
  or `/storage/...` gets rewritten to `C:/Program Files/Git/storage/...`.
- Use `python tools/tt.py` for adb work.
- Prefer `uiautomator dump` text over screenshots (each screenshot read costs
  1-2k tokens and stays in context). Never tap blind coordinates — resolve
  labels from a fresh dump (`tools/measure/drive.py` does this).
- Logcat tag for everything: `TurnTablet` (`logcat -d -s TurnTablet:*`). Crash
  buffer: `logcat -d -b crash`. Package `com.turntablet.dvs`.
- Capture file (Setup → diagnostics): `/storage/emulated/0/Android/data/com.turntablet.dvs/files/capture.raw`
  (float32 stereo LE). Analysers: `tools/measure/`.

## Reference sources
Upstream sources for timecode / caiaq / rekordbox are in `reference/` (git-ignored, GPL). See `reference/INDEX.md` for mappings.

## Build
Use `powershell -ExecutionPolicy Bypass -File tools/build.ps1` (or add `-Variant debug` for debug
build, or `-Full` for the raw log). Fallback (one line):
```
$env:JAVA_HOME='C:\Program Files\Android\Android Studio\jbr'; & 'C:\Users\adria\.gradle\wrapper\dists\gradle-9.7.0-bin\d4tj7w02tcgubx9zk9hbippn6\gradle-9.7.0\bin\gradle.bat' -p 'D:\Documents\Projects\DVSTablet' :app:assembleRelease --console=plain 2>&1 | Select-String -Pattern "^e: |error:|warning:.*\.(kt|cpp|h):|FAILED|BUILD " | Select-Object -First 25
```
Output: `app/build/outputs/apk/release/app-release.apk` (debug-signed, minified).
"The standard build" in a ticket means this. `BUILD SUCCESSFUL` is required
before reporting a ticket done.

**In a cloud session (Linux, no Android Studio):** `bash tools/cloud-build.sh`
installs the JDK/SDK/NDK it needs, builds, signs and writes `dist/TurnTablet.apk`
+ `dist/BUILD_INFO.txt`; `--commit` commits them so the APK downloads from GitHub.
It needs `TURNTABLET_KEYSTORE_B64` set to install over the tablet's app — check
the "Tablet key" line in `BUILD_INFO.txt` before telling Adrian it is ready.

Delivery is Adrian's call — use `/ship`, never bump the version inside a ticket.
Builds go to the Dropbox root as `TurnTablet-<major.minor>.apk` (old ones kept).

## Hard rules
1. **The engine renders inline on the USB thread** (`caiaq.cpp`) and on the
   AAudio callback. On those paths: no locks that the UI can hold, no
   allocation, no logging, no file I/O, no JNI calls, no unbounded loops. A
   stall there is an audible glitch.
2. **Settled — do not re-try** (each measured over 3+ runs; no help or worse):
   output ring size 256–4096, engine period 32–512, output queue depth 8/12
   (4 is best), defaulting to 96 kHz, a PI/servo on ring level,
   `urb->start_frame` continuity counters (never written back on this xHCI),
   priming output from the ring instead of framed silence, unsmoothed credit
   release, digital input trim as an SNR fix. Starvation counters ≠ audible
   glitches; run-to-run variance is 1.8–9.0 events/s, so never rank on one capture.
3. Keep `track.cpp`'s `MAP_POPULATE` + page touch — it fixed page-fault glitches.
4. Never drop `armeabi-v7a`. In the DVS output mode each deck keeps its own
   output pair with no mixing; a software mixer exists only in the separate
   "Internal mixer" mode for controller-only setups (Adrian, 2026-11-29, T-041).
5. Do not change caiaq output scheduling (output URBs mirror each input URB's
   packet layout, silence priming, queue depth) unless a ticket explicitly says
   so and is marked "Needs hardware: yes".
6. Kotlin: never add a `fun setX(...)` to a class that has a `var x by
   mutableStateOf(...)` — JVM signature clash, it has broken the build before.
7. Before adding a JNI function, grep `jni_bridge.cpp` and `NativeEngine.kt`
   for the name — duplicates have broken the build before.
8. `DjViewModel` init order: Kotlin initialises properties and `init {}` blocks
   in source order. Any property a function called from an `init` block uses
   (dispatchers, jobs, state) must be declared ABOVE that `init` block, or it
   is null there and the app crashes on every launch (T-051, and again
   2026-12-15 with `browseDispatcher`). When adding a property, check whether
   anything reachable from an earlier `init` uses it.

## Testing reality
- `tools/test.ps1` runs the JVM tests (parsers only so far). Most verification
  is: build succeeds + the ticket's static checks.
- Anything audible or USB-related is verified by Adrian on the tablet. Finish
  such tickets as `NEEDS-HW-TEST` and copy the ticket's hardware test into your
  report verbatim — short, numbered, what to press and what to listen for.

## Keep sessions cheap
- The #1 cost in past sessions was one giant never-cleared conversation: each
  tool call re-read 700-800k tokens of context, and resuming after a usage
  limit cost up to 1.25M tokens before any work. One task per session; start a
  new session (or `/clear`) when the task is done.
- Do not open generated dirs: `app/.cxx`, `app/build`, `build`, `.gradle`, `.kotlin`.
- Big files (`DjViewModel.kt` 1.2k lines, `caiaq.cpp` 1k, `LibraryPane.kt` 900):
  Grep for the ticket's anchor text, then Read only that region.
- Edit with the Edit tool. Do not write throwaway python string-replace scripts.
- Do not re-read a file after editing it to "check"; the build is the check.
- Report in ≤8 lines. No essays.
