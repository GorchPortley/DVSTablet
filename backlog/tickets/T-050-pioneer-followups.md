# T-050: Pioneer DJM follow-ups: replug reconnect, live routing, DJM-850

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | S | sonnet | medium | yes | — |

**Files you may touch:** `app/src/main/cpp/pioneer_djm.{h,cpp}`, `app/src/main/cpp/jni_bridge.cpp`,
`app/src/main/java/com/turntablet/dvs/NativeEngine.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`
(Pioneer block, setInputPair/setOutputPair), `app/src/main/java/com/turntablet/dvs/MainActivity.kt` (`handleUsbAttach`),
`app/src/main/java/com/turntablet/dvs/data/Settings.kt` (one key), `app/src/main/res/xml/usb_device_filter.xml`.

## Why (from backlog/INBOX.md, T-017 and T-040 notes)
1. A DJM replug does not auto-reconnect (only NI 0x17cc does). Save "last device was Pioneer" +
   its USB id in Settings; on attach, if it matches a supported model and permission is held,
   call `connectPioneer`.
2. Routing is sent only at connect, so changing a deck's pair while a DJM is connected needs a
   reconnect. Add a native call that re-sends the routing SET_FEATURE requests on the live device
   (control transfers on EP0 from the calling thread, never the streaming thread) and call it from
   `setInputPair`/`setOutputPair` when a Pioneer device is active.
3. DJM-850 (08e4:0163): the kernel has a full entry (EP 0x05/0x86, 8/8, rate request 0x86,
   `snd_djm_ctls_850` with LINE/CD-LINE codes swapped). Add the table row and a code-swap flag;
   fetch the kernel source to confirm values.

## Do NOT
- Change the streaming thread (rules 1 and 5).

## Acceptance
- [x] Items done; native packing tests still pass; standard build passes.

## Hardware test (Adrian, with a borrowed DJM)
1. Connect, then unplug and replug the DJM: it reconnects on its own.
2. Change deck 2's input pair in Setup while connected: tracking moves without reconnecting.

## Implementation notes (2026-11-29, sonnet)
- Files changed: pioneer_djm.{h,cpp} (DJM-850 row + `swapLineCodes`, `reroute`/`sendRouting`), jni_bridge.cpp (`nativePioneerReroute`), NativeEngine.kt, DjViewModel.kt (`autoConnectPioneer`, `reroutePioneer`, saved id in `connectPioneer`, calls in setInputPair/setOutputPair), MainActivity.kt (`handleUsbAttach`), Settings.kt (`LAST_PIONEER_ID`), usb_device_filter.xml (0x08e4:0x0163), host test (850 checks, table count 8).
- Kernel values confirmed from torvalds/linux master: 850 = EP 0x05/0x86, 8/8 ch, 44.1/48/96, rate request wIndex 0x0086, option lists `snd_djm_opts_850_cap1..4` (defaults idx 1,0,0,1), LINE = 0x01 / CD-LINE = 0x00. Capture-only controls (no playback switches). implicit.c's Pioneer implicit-FB test is class/iface based, so it covers the 850.
- Host test: pioneer_djm: all checks passed. Build: BUILD SUCCESSFUL
- Deviations from the ticket: none. Replug reconnect needs permission already held (attach intent from the device filter); it never prompts.
