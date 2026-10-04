# T-016: Settings reset on every launch — persist them and auto-connect

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | M | sonnet | low | yes | T-001 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/data/Settings.kt` (new).

## Why
There is no `SharedPreferences` anywhere. Control record, phono, per-deck
input/output pairs, input trims, channel swaps, preview output, sample rate,
buffer/block/queue settings and alignment overrides all reset on each launch,
and the Audio 8 must be reconnected by hand through Setup every time.

## What to change
1. `data/Settings.kt`: a thin wrapper over
   `context.getSharedPreferences("settings", MODE_PRIVATE)` with typed
   get/put helpers. Keys as constants.
2. In `DjViewModel`, find every setter that changes one of the settings above
   (grep `NativeEngine.nativeSet` and the Setup callbacks). After it applies the
   value, save it. Also save the last NI device's `productId` and the last
   Android-audio output/input ids.
3. In `init` (after `nativeInit`), load saved values into the ViewModel state
   and apply them to the engine with the same native calls the setters use.
4. Auto-connect at startup: if `UsbManager.deviceList` has a device with
   vendor `0x17cc` and the saved `productId`, and `usbManager.hasPermission(device)`,
   call `connectNativeInstruments(app, device, savedRate)`. Never trigger a
   permission dialog at startup.

## Do NOT
- Persist transient state (deck positions, loaded tracks, test tone, capture).
- Name a function `setX` where `x` is a `mutableStateOf` property (CLAUDE.md rule 6).

## Acceptance
- [ ] Changing each listed setting, force-stopping and relaunching restores it.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. Set control record, routing, trims and buffer to non-defaults. Force-stop the app and reopen: all restored.
2. With the Audio 8 attached and permission granted before, reopening connects automatically.
