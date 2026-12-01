# T-051: Crash when the app opens with the Audio 8 already plugged in

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P0 | S | opus | low | yes | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`.

## Why (Adrian, 2026-11-29, 0.45.0)
"The app kept crashing on open when I had the Audio 8 plugged in already." Opening with it
unplugged and plugging it in afterwards worked.

## Cause
The main `init` block auto-connected the saved NI device when it was attached with permission
held. `connectNativeInstruments` launches on `deviceDispatcher`, which is declared ~200 lines
below that init, so it was still null at that point (Kotlin runs initialisers in source order):
NullPointerException on every launch with the device present. `lastNiDevice` / `activeUsbName`
were also reset to null by their own initialisers right after.

## Change
Moved the auto-connect into the last `init` block (after the internal-mixer restore), where all
properties exist. No crash log was available; the cause was found by reading the code.

## Hardware test (Adrian)
1. Audio 8 plugged in and powered, app fully closed: open TurnTablet. It opens without crashing and connects to the Audio 8 by itself.
2. Unplug and replug the Audio 8 with the app open: it reconnects as before.
