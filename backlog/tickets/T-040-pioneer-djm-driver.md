# T-040: Pioneer DJM mixers as the audio interface (userspace USB driver)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | XL | opus | high | yes (a DJM, borrowed - see below) | — |

**Target (Adrian, 2026-11-29):** friends bring their own setups, so the
hardware varies and is only on hand now and then. **DJM-750MK2 first** (and the
original DJM-750 if the Linux tables cover it), then the rest of the table
below, all through one table-driven driver. Because test time is scarce, the
driver must explain itself when it fails (see step 5).

**Files you may touch:** new `app/src/main/cpp/pioneer_djm.{h,cpp}`,
new `app/src/test/...` or native test sources for the packing code,
`app/src/main/cpp/CMakeLists.txt`, `app/src/main/cpp/jni_bridge.cpp`,
`app/src/main/java/com/turntablet/dvs/NativeEngine.kt`,
`app/src/main/java/com/turntablet/dvs/audio/Devices.kt`,
`app/src/main/res/xml/usb_device_filter.xml`, `DjViewModel.kt` / `SetupSheet.kt` (connect UI).

## Why
Adrian wants "the other Pioneer DVS supported products" to work, i.e. the DJM
mixers rekordbox DVS uses, as the tablet's audio interface instead of the NI
Audio 8.

## Research summary (2026-11-29, sources at the end)
- rekordbox DVS hardware (reseller copy of Pioneer's unlock list, May 2024):
  DJM-V10/V10-LF, DJM-A9, DJM-750MK2, DJM-450, DJM-250MK2, DJM-S11, DJM-S7,
  PLX-CRSS12, euphonia, DDJ-XP2, INTERFACE 2. DJM-900NXS2 and DJM-S9 are
  Serato-DVS devices, not on the rekordbox list.
- **Not class-compliant.** Linux matches every DJM with `USB_DEVICE_VENDOR_SPEC`
  and hard-codes the format: vendor-specific interface, S24_3LE, asynchronous
  isochronous endpoints, capture as the implicit-feedback source (playback
  packet sizes follow capture - the same shape as our caiaq "mirror each input
  URB" scheme). Android's USB audio supports only UAC1 stereo, so AAudio is
  not a route. Nobody reports a DJM working with stock Android audio.
- Channels (out/in), rates, USB id (Linux quirks-table.h):
  250MK2 2b73:0017 8/8 48k · 450 2b73:0013 8/8 48k · 750MK2 2b73:001b 10/12 48k ·
  900NXS2 2b73:000a 10/12 44.1/48/96k · A9 2b73:003c 10/12 44.1/48/96k ·
  V10 2b73:0034 12/12 44.1/48/96k · S11 2b73:0037 14/10 48k (split interfaces:
  1 = playback, 2 = capture). S7/S5/S3/S1/Interface 2: not found.
- Routing (Linux mixer_quirks.c, `snd_djm_controls_update`): a vendor control
  transfer on EP0, no data stage: bmRequestType OUT|VENDOR|DEVICE, bRequest
  `USB_REQ_SET_FEATURE`, wValue = option code (high byte = channel, e.g. Ch2
  phono 0x0203), wIndex 0x8002 capture source, 0x8003 master input level,
  0x8016 playback source. The capture source must be set to the channel's
  phono/line input or the capture channels will not carry the control tone
  (inference). No sample-rate request in that code.
- Timecode: xwax `pioneer_a`/`pioneer_b` (rekordbox control vinyl), 1000 Hz,
  20 bit, `SWITCH_POLARITY`; already in our decoder.

## What to build
1. A device table (USB id -> interface/alt numbers, endpoint addresses, channel
   counts in/out, rates, routing option codes) filled from the Linux
   `quirks-table.h` and `mixer_quirks.c` entries for: 750MK2, 750, 250MK2, 450,
   900NXS2, A9, V10 (S11 only if its split interfaces fit cleanly; otherwise
   leave it out and say so). Cite the kernel source lines in comments.
2. Streaming on the caiaq pattern (`caiaq.cpp` is the model to copy, and its
   README lessons apply): claim the interface over usbdevfs, set the alt
   setting, ISO in/out URBs, output packets sized from the input packets
   (implicit feedback), S24_3LE packed at N channels <-> the engine's float
   deck pairs. Device-clocked like caiaq; reuse its credit/cushion approach.
3. Routing at connect: SET_FEATURE vendor requests so each deck's capture pair
   carries that channel's phono/line input (the control tone), and each deck's
   playback pair goes to that mixer channel's USB input. Map the existing
   Setup "Channel routing" choices onto the mixer's channels.
4. Setup: Pioneer mixers appear in the same list as the NI interface, with
   permission handled the same way; `usb_device_filter.xml` gains vendor 0x2b73
   (and 0x08e4 if the older ids use it).
5. **Probe report**, because hardware time is rare: a Setup button that, for
   any attached USB device, writes `files/usb-probe.txt` (full descriptors,
   alt settings, endpoints, the table entry matched, each control request sent
   and its result, the first second of stream counters) and shows where it
   went. Whoever has the mixer runs it once; the file comes back to an agent.
6. JVM or native unit tests for the S24_3LE pack/unpack and the channel maps.

## Do NOT
- Change the caiaq driver or its output scheduling (rule 5), or the AAudio path.
- Allocate, lock, log or do file I/O on the streaming thread (rule 1).

## Acceptance
- [x] Builds; packing tests pass; with no Pioneer device attached nothing changes.
- [ ] Probe report works on the Audio 8 (proves the descriptor dump path on real hardware).

## Hardware test (Adrian, with a borrowed DJM-750MK2)
1. Tablet + DJM over USB (powered hub if needed). Setup lists the mixer; tap it, grant permission.
2. Run the probe report and keep the file whatever happens next.
3. Decks on channels 1 and 2 with rekordbox control vinyl (`pioneer_a`/`pioneer_b`) or Serato: scope shows a circle, decks track.
4. Each deck's audio comes up on its mixer channel; no crackle over a few minutes.

## Sources
- https://rekordbox.com/en/support/hardware-unlock/
- https://www.djbox.ie/blogs/news/pioneer-dj-rekordbox-7-hardware-unlock
- https://raw.githubusercontent.com/torvalds/linux/master/sound/usb/quirks-table.h
- https://raw.githubusercontent.com/torvalds/linux/master/sound/usb/mixer_quirks.c
- https://www.lkml.org/lkml/2020/4/18/283
- https://source.android.com/docs/core/audio/usb
- https://raw.githubusercontent.com/xwax/xwax/master/timecoder.c

## Implementation notes (2026-11-29, Opus 5.5)
- Files changed: new `app/src/main/cpp/pioneer_djm.{h,cpp}`, new `app/src/test/cpp/pioneer_djm_test.cpp`,
  `CMakeLists.txt`, `jni_bridge.cpp` (nativeStartPioneer, nativePioneerModelName, nativeUsbProbe,
  DJM diagnostics), `NativeEngine.kt`, `audio/Devices.kt` (findPioneerDevices, allDevices, probe),
  `usb_device_filter.xml` (0x2b73 x6, 0x08e4:017f), `DjViewModel.kt` (one block: connectPioneer,
  runUsbProbe, two state vars), `ui/SetupSheet.kt` (one self-contained PioneerAndProbeSection).
- Build: BUILD SUCCESSFUL. `:app:testDebugUnitTest` passes. Native test (host g++, command in the
  file header): "pioneer_djm: all checks passed".
- Table (from quirks-table.h / quirks.c / mixer_quirks.c): DJM-750MK2, DJM-750 (08e4:017f),
  DJM-250MK2, DJM-450, DJM-900NXS2, DJM-A9, DJM-V10. DJM-S11 left out (split interfaces 1/2 plus
  a UAC2 clock and standard mixer on iface 0 - not this driver's shape).
- Not in the kernel, so read at runtime and written to the probe report instead of guessed:
  wMaxPacketSize/bInterval (packet geometry), bus speed. Still TODO on hardware: what USB
  outputs beyond the playback switches (750MK2 pairs 4-5) feed; the A9's rate (no kernel rate
  request; driver uses 48 kHz); whether the 250MK2's control tone needs the undocumented
  handshake the kernel comment describes.
- Deviations from the ticket: the Setup section reads the DjViewModel itself (`viewModel()`)
  instead of new SetupSheet parameters, so MainActivity.kt (outside this ticket, being edited by
  T-016/T-037/T-038) is untouched. The stream thread never logs (the caiaq thread logs every
  5 s; rule 1 and this ticket's Do NOT forbid it) - counters go to diagnostics/the probe instead.
  Mixer routing is applied at connect only (INBOX note for live re-send).
