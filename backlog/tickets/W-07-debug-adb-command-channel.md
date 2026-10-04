# W-07: Debug-only adb command channel (replace UI automation for testing)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P3 | M | sonnet | low | no | W-04 |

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
- [ ] The release APK's manifest has no DEBUG receiver.
