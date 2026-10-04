# W-07: Debug-only adb command channel (replace UI automation for testing)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P3 | M | sonnet | low | no | W-04 |

**Files you may touch:** `app/src/debug/AndroidManifest.xml` (new), `app/src/debug/java/com/turntablet/dvs/DebugCommands.kt` (new), `app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (a small hook only), `tools/tt.py`.

## Why
Agents spent a large share of tokens driving the UI over adb (dumps, scrolls,
taps, screenshots) just to flip a setting, start a capture or read state. A
debug-build broadcast receiver turns each of those into one adb call that
returns text.

## What to change
1. Debug source set only: a `BroadcastReceiver` for action
   `com.turntablet.dvs.DEBUG` (exported in the debug manifest only). Extras:
   `cmd` = `state` | `set` | `capture` | `tone`; for `set` also `key`, `value`.
2. Forward to a hook in `DjViewModel` (e.g. a companion
   `var debugSink: ((String, Map<String, String>) -> String)?` set in `init`,
   cleared in `onCleared`). `state` logs one line to tag `TurnTablet` starting
   `STATE ` with JSON: device, rate, per deck (mode, loaded, playing, position, bpm).
3. `tools/tt.py cmd state | set K V | capture | tone on|off` sends
   `adb shell am broadcast -a com.turntablet.dvs.DEBUG --es cmd ...` and prints the logcat line.

## Do NOT
- Ship any of this in release builds.
- Add app behaviour — only expose existing ViewModel functions.

## Acceptance
- [ ] `tt.py cmd state` prints JSON from a debug build.
- [x] The release APK's manifest has no DEBUG receiver.

(First box left unticked: not run on the tablet. A debug APK has the same applicationId and signing key as Adrian's release install, so installing it would replace that install; verified statically instead. See notes.)

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `app/src/debug/AndroidManifest.xml` (new), `app/src/debug/java/com/turntablet/dvs/DebugCommands.kt` (new), `app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (3-line hook), `tools/tt.py` (`cmd` command).
- Build: BUILD SUCCESSFUL (debug and release); `tools/test.ps1`: 29 run, 0 failed.
- Release check (aapt2 on `app-release.apk`): no `DebugCommands` receiver, no `com.turntablet.dvs.DEBUG` action; the only receiver is androidx `ProfileInstallReceiver`. The release dex has zero hits for `DebugCommands`, the action string, `debugHost` or `STATE `; the debug dex has them. The debug manifest has the receiver `exported=true`.
- Usage: `python tools/tt.py cmd state | set K V | capture [--pair N] [--seconds S] | tone on|off`. Each prints the app's one reply line (`STATE {json}` or `ACK {json}`; exit 1 if the ACK is not ok). Needs a debug build installed and the app running.
- Deviations from the ticket:
  - The hook is `DjViewModel.debugHost` (`@Volatile` companion var set in `init`, cleared in `onCleared`), not a `debugSink` lambda. The ticket's sink form puts the command handler in main (so in release); with a VM reference all command logic stays in `src/debug` and R8 removes the hook from release.
  - The receiver also carries `android:permission="android.permission.DUMP"` (held by the adb shell, not by other apps), so other apps on the tablet cannot drive a debug build. The androidx ProfileInstallReceiver uses the same gate and is driven from adb the same way.
  - `tt.py cmd` sends `am broadcast -p com.turntablet.dvs ...` (package-targeted, so Android 8+ implicit-broadcast limits cannot drop it) and tags each call with a random `id` extra so it finds its own reply instead of an older line.
  - `set` keys (existing Setup-sheet functions only): rate, buffer, block, queue, alignment, outoffset, format, phono, ramp, gain.N, inpair.N, outpair.N, swap.N.
- Not verified on the tablet (see above). To verify: build debug (`tools/build.ps1 -Variant debug`), `python tools/tt.py install app/build/outputs/apk/debug/app-debug.apk` (replaces the release install, data kept as the signing key is the same), launch, then `python tools/tt.py cmd state`.
