# T-017: Unplugging the Audio 8 (or a hub power blip) leaves the app showing "connected"

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | M | sonnet | medium | yes | T-016 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/MainActivity.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/NativeEngine.kt`, `app/src/main/cpp/jni_bridge.cpp`.

## Why
- When the device disappears, the caiaq stream loop sees POLLHUP/ENODEV and
  exits quietly; nothing reports it. No `ACTION_USB_DEVICE_DETACHED` receiver
  exists. The UI keeps saying connected while no audio flows — a cable knock
  mid-set gives silence with no hint to reconnect.
- The manifest has a `USB_DEVICE_ATTACHED` filter, but the activity is
  `singleTask` and never overrides `onNewIntent` or reads `EXTRA_DEVICE`, so
  plugging the interface back in does nothing.

## What to change
1. JNI: if there is no `nativeDeviceRunning()` yet (grep), add one returning
   `g_engine.device() && g_engine.device()->running()` (check the `AudioDevice`
   interface for the method name), taken under `g_lifecycle`.
2. `DjViewModel` poll loop: about once a second, if `audio.connected` and
   `!nativeDeviceRunning()`, set `audio = audio.copy(connected = false, error = "Audio interface disconnected - reconnect it")`.
3. `MainActivity`: register a receiver for `UsbManager.ACTION_USB_DEVICE_DETACHED`
   in `onCreate` (unregister in `onDestroy`); for a vendor `0x17cc` device call a
   new `vm.onUsbDetached(device)` that stops the device on the device dispatcher
   (from T-001) and sets the status above.
4. `MainActivity`: override `onNewIntent` and handle the launch intent in
   `onCreate`: for `ACTION_USB_DEVICE_ATTACHED` with a vendor `0x17cc`
   `EXTRA_DEVICE`, call `vm.connectNativeInstruments(this, device)` using the
   saved settings from T-016.

## Do NOT
- Retry reconnecting in a loop.
- Touch caiaq streaming code.

## Acceptance
- [ ] Unplug → status shows disconnected within ~1 s.
- [ ] Replug → reconnects with saved settings without opening Setup.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Play a track, unplug the Audio 8 USB cable: the app shows "Audio interface disconnected" within a second, no crash.
2. Plug it back in: it reconnects on its own (accept the system dialog if asked) and the deck tracks again.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: MainActivity.kt (detach receiver, onNewIntent + launch-intent attach), DjViewModel.kt (poll check ~1 s, onUsbDetached, activeUsbName), NativeEngine.kt, jni_bridge.cpp (nativeDeviceRunning).
- Build: BUILD SUCCESSFUL
- Pioneer: detach is covered (activeUsbName is set by connectPioneer too, same broadcast). Auto-reconnect on attach is NI-only per the ticket; Pioneer attach needs the support check, see INBOX.
- Unplug/replug acceptance boxes left unticked: need hardware.
- Deviations from the ticket: none
