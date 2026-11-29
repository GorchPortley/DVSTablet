# T-040: Pioneer DJM mixers as the audio interface (userspace USB driver)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| BLOCKED | P2 | XL | opus | high | yes (the DJM itself, on the bench) | — |

**Blocked on:** which DJM Adrian has. Do not start until the ticket names one
device and he can test it. Write the design for that device first.

**Files you may touch (when unblocked):** new `app/src/main/cpp/pioneer_djm.{h,cpp}`,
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

## Shape of the work (for the device named)
Reuse the caiaq pattern: claim the interface over usbdevfs, select the alt
setting, send the routing SET_FEATURE calls, stream ISO in/out with output
packets mirroring input packet sizes, unpack/pack S24_3LE at N channels into
the engine's deck pairs. Start with the 250MK2/450 (8 ch, 48 kHz) if Adrian has
either; the S11's split interfaces need extra handling. All of it is
hardware-verified only; obey CLAUDE.md rules 1 and 5 on the streaming thread.

## Sources
- https://rekordbox.com/en/support/hardware-unlock/
- https://www.djbox.ie/blogs/news/pioneer-dj-rekordbox-7-hardware-unlock
- https://raw.githubusercontent.com/torvalds/linux/master/sound/usb/quirks-table.h
- https://raw.githubusercontent.com/torvalds/linux/master/sound/usb/mixer_quirks.c
- https://www.lkml.org/lkml/2020/4/18/283
- https://source.android.com/docs/core/audio/usb
- https://raw.githubusercontent.com/xwax/xwax/master/timecoder.c
