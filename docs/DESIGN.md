# TurnTablet — design notes and measurements

> The user-facing overview (features, requirements, install) is in the top-level [README](../README.md). This file is the engineering record: why things are built the way they are, what was measured, and what was tried and did not help.

A DVS (digital vinyl system) host for Android tablets. Control tracks on
the tablet with Serato control vinyl through a Native Instruments Audio 8
DJ — no laptop, no Rekordbox.

Two output modes (Setup → Output mode):

- **Separate outputs (DVS)** — the default, and the point of the project.
  There is deliberately **no mixer**: each deck goes straight out of its own
  stereo pair on the interface so your hardware mixer stays in charge. With
  this mode selected the engine never touches the mixer code (one atomic
  flag test per block), so render is the same as before the mixer existed.
- **Internal mixer** — for a controller with no hardware mixer (DDJ-FLX4,
  FLX6 and friends), where the faders and EQs are MIDI and the host mixes.
  Per channel: trim (±12 dB), 3-band EQ (low shelf 100 Hz, mid peak 1 kHz
  Q 0.7, high shelf 10 kHz; +6 dB at the top, kill (-40 dB) at the bottom),
  channel fader, PFL cue and crossfader A/thru/B assign; crossfader with a
  smooth (constant-power) or cut (scratch) curve; master gain into a soft
  clipper so the sum never wraps. Master goes to output pair 1/2; if the
  device has a second pair (the Audio 8 DJ does), the cue bus, blended with
  the master by CUE/MST, goes to pair 3/4. Gains and EQ coefficients are
  computed on the UI thread and handed to the audio thread through a
  seqlock it tries once per block; everything ramps across the block, so
  no zipper noise. Cost: about 16–24 µs per 192-frame block for two decks
  on a desktop x86 (`app/src/test/cpp/mixer_test.cpp`, which also checks
  the curves and EQ), i.e. well under 1% of the 4 ms budget there; on the
  SM-T510's 32-bit A53 cores expect several times that, still a few
  percent at most — not yet measured on the tablet. The mode is held in
  memory for now (persisted once the T-016 settings store lands), and the
  controller map (T-039) binds to the `mixer*` ViewModel functions.

  **Audio out with a DDJ-FLX4.** Pioneer says the FLX4 needs no audio driver
  on PC/Mac and that a phone connected by USB-C can "supply sound" to it, so
  its sound card is USB Audio Class compliant
  ([Pioneer DJ, DDJ-FLX4 product page](https://www.pioneerdj.com/en/product/controller/ddj-flx4/)).
  The page lists a master RCA out and a headphone out but does not publish
  the USB channel layout. Android's USB audio support is a UAC1 subset
  ([AOSP: USB digital audio](https://source.android.com/docs/core/audio/usb)),
  and TurnTablet's AAudio path opens a stereo stream, so with an FLX4 expect
  **master only** through Android audio, no cue bus. Sending cue to the
  tablet's own headphone jack would need a second concurrent AAudio stream
  pinned with `setDeviceId` plus drift correction between the two clocks;
  that has not been tried on the SM-T510 yet (needs the hardware), so for
  now there is no cue bus on a stereo-only device.

---

## The honest status

| Part | State |
|---|---|
| Timecode decoding (Serato/Traktor/Pioneer/MixVibes) | Implemented, algorithm + constants verified against synthetic signal |
| DVS tracking, scratch, needle drop, reverse | Implemented |
| Library, waveforms, BPM/beat grid, cues, loops | Implemented |
| Android audio backend (built-in + class-compliant USB) | **Verified running on a Galaxy Tab A (SM-T510): 48 kHz, ~12 ms** |
| **NI Audio 8 DJ USB driver** | **Runs on real hardware** — enumerates, streams, and timecode tracking works. Output packing still being dialled in; see Troubleshooting. |

The app installs, launches, opens the Audio 8 DJ and decodes timecode off
Serato control vinyl on a Galaxy Tab A. The remaining work is the byte
alignment of the outgoing audio stream.

## Device support

Builds for **armeabi-v7a and arm64-v8a**. The Galaxy Tab A 10.1 (SM-T510)
is 32-bit ARM only, so dropping armeabi-v7a makes the APK refuse to
install there with a bare "App not installed" — the installer finds no
matching native library. Check with:

```bash
adb shell getprop ro.product.cpu.abilist
```

Minimum Android 10 (API 29).

## Why the Audio 8 DJ needs a custom driver

The Audio 8 DJ is not USB Audio Class compliant, so Android's audio stack
does not see it at all. Plugging it in and hoping will not work, and no
setting changes that.

It is, however, fully documented: the Linux kernel's `snd-usb-caiaq`
driver (GPL-2) implements the protocol. Android hands out a usbdevfs file
descriptor for any USB device you grant permission to, and the NDK ships
`linux/usbdevice_fs.h`, so the whole protocol can be run from userspace
with the same ioctls libusb uses internally — no root, no kernel module.

That is what `app/src/main/cpp/caiaq.cpp` does:

1. Claim interface 0, select alternate setting 1
2. `EP1_CMD_GET_DEVICE_INFO` over bulk EP 0x01/0x81 to read the device
   spec (channel counts, data alignment)
3. `EP1_CMD_AUDIO_PARAMS` to negotiate rate, depth and bytes-per-packet
4. Stream isochronous URBs: EP 0x82 in, EP 0x06 out, 8 packets of 512
   bytes each, 32 URBs deep, output clocked by input completions

The sample packing (3-byte big-endian samples with check bytes) follows
the kernel driver's three alignment modes; which one your unit uses is
read from the device at runtime rather than assumed.

**Practical requirement:** the Audio 8 DJ is bus-powered but draws more
than a tablet's OTG port will supply. Use a **powered USB hub** or a
Y-cable. If it does not enumerate, that is almost always why.

## Troubleshooting the caiaq stream

The interface reports a `data_alignment` mode (0, 2 or 3) that decides how
samples are packed on the wire. Modes 0 and 2 do **not** start a packet on
a sample boundary, and the kernel driver compensates with a phase offset
that is easy to miss:

| alignment | input offset | output offset |
|---|---|---|
| 0 | 5 bytes | 4 bytes |
| 2 | 3 bytes | 4 bytes |
| 3 | 0 | 0 |

Getting these wrong produces two distinctive symptoms. A missing **input**
offset of 3 bytes is exactly half a 6-byte stereo frame, so the channels
arrive swapped and the deck tracks *backwards*. A missing **output**
offset misaligns every sample, so playback is white noise that still
follows the envelope of the track.

Setup -> Diagnostics shows the negotiated alignment, the offsets in use,
and a check-byte error count. Non-zero check-byte errors mean the input
stream is misaligned. The MODE 0/2/3 buttons force an alignment if the
device's own report turns out to be wrong; the test tone tells you
whether the output path is clean independently of the decks.

### Output glitching: found and fixed

Symptom: a crackle on the output that sounded exactly like a too-small
buffer in Rekordbox or Ableton, while timecode tracking stayed fast and
accurate. That description was the clue that cracked it - it is the sound
of late delivery, not of corrupted data.

**Cause.** Output URBs were submitted one per input URB completion. That
looks balanced, but completions are reaped in bursts, so between bursts
the isochronous OUT endpoint had *nothing queued at all*. An empty ISO
queue does not raise an error - with `USBDEVFS_URB_ISO_ASAP` the kernel
just reschedules - the device simply receives nothing for those frames
and repeats or holds the last sample. Measured: the queue hit zero about
**560 times a second**.

**Fix**, in two parts, each needed:

1. *Keep the queue non-empty.* Prime it with `outQueueDepth` URBs (default
   4) of correctly framed silence (not from the ring - priming from the
   ring drains the cushion before the engine has started producing, and it
   never comes back), then submit one output URB per input URB completion,
   so the depth stays where it was primed. A deeper queue (8, 12) was
   measured and is no better.
2. *Mirror the device's own packet layout.* Each output URB copies the
   packet layout of the input URB that just completed, slot for slot,
   **including its zero-length packets** - the device sends those on its
   own input stream, because the endpoint absorbs more frames per second
   than the engine makes. Input and output share the device's clock, so
   copying its cadence is rate-correct by construction: no assumed packet
   rate, no credit accumulator, nothing to tune or drift. Keeping the
   slots matters as much as the lengths - compacting the empty ones out
   packs the audio into fewer, earlier microframes and changes the timing
   being mirrored. Deciding the cadence locally (a fixed rate, a servo, a
   credit accumulator) only ever approximates this, and the device answers
   the mismatch by repeating samples.

The "credit from device clock, smoothed release" scheme in the table below
was the fix for a while and has been replaced by the mirror scheme above;
Adrian rated the mirror scheme "almost absolutely perfect" on hardware.
The table is kept as history.

Measured on hardware, 440 Hz through the loopback, phase-continuity
analysis (all rows up to and including "previous" predate the mirror
scheme):

| build | output scheme | events/s | samples disturbed | pitch error |
|---|---|---|---|---|
| baseline | one URB per input completion | 22.8 | 0.48% | - |
| | per-packet, chosen by ring level | 66.0 | 42.5% | - |
| | fixed cadence, assumed packet rate | 3.8 | 0.07% | -0.45% |
| | + PI servo on ring level | 3.0 | 0.04% | +0.56%, rang |
| | credit from device clock, unsmoothed | 264.7 | 6.36% | +0.01% |
| previous | + smoothed credit release | 2.0 - 5.8 | 0.03 - 0.16% | +0.00% |

With that credit scheme steady state held for minutes: output ring stable at ~1010 frames,
**0 underruns in 6.6M frames**, endpoint starvation down from 560/s to
1.2/s, pitch within 0.03%.

Two dead ends worth not repeating. A servo on the ring level cannot work
here, because the correction *is* the playback rate - it shows up as pitch
error, and with an integral term it rings (the level swung 54 to 916
frames and underran). And `urb->start_frame` is never written back on this
xHCI path, so any frame-continuity counter built on it reads zero no
matter what happens; that instrument has to be the in-flight URB count
instead.

### Input conditioning and the scope

The scope had two independent display faults, both of which made a healthy
control signal look broken:

* It plotted **one sample in sixteen**. A Serato carrier is ~1 kHz, so the
  phase step between plotted points is `16 * f / Fs` of a turn. At 48 kHz
  that is exactly one third and the display collapses to **three fixed
  dots**; at 96 kHz, six. At 44.1 kHz it aliases into a small number of
  clusters at particular platter speeds. None of that says anything about
  the signal. It now stores every sample - 256 points is 5.8 whole
  revolutions, which draws as an actual circle.
* It scaled against **full scale** while real control vinyl runs far below
  it. Measured on this rig the carrier is -21 dBFS, which drew a circle of
  radius ~8 px in a 74 px box - a blob in the middle of the window. It now
  normalises against the level the decoder has already settled on
  (`refLevel_`), with the boost capped so a dead input still draws small.

There is now a per-deck **input trim** (-24 to +30 dB, 1 dB steps; T-087
added the attenuation side for hot phono preamps / line-level input) in Setup, since the
Audio 8 DJ has no input gain of its own. Be clear about what it can and
cannot do: it is digital, so it lifts signal and noise together and
**cannot improve signal-to-noise**. It helps only where something
downstream has a fixed absolute threshold - the decoder's zero-crossing
`threshold_` is `128 << 16`, about -48 dBFS - so it is worth reaching for
with a genuinely quiet cartridge, and does nothing for a signal already
well above that. Negative values are for **level**, not noise: they shrink
a too-big scope ring but cannot undo clipping in the interface's converter
(turn the source down or switch LINE / PHONO). "Digital input trim as an SNR
fix" stays settled as no help.

Measured condition of the control signal on this rig, for reference:

```
peak -20.9 / -21.3 dBFS     carrier 998.6 Hz
channel balance -0.59 dB    L/R phase -86.3 deg (ideal +/-90)
```

That is a healthy signal: balance and quadrature are near ideal and it sits
27 dB above the detection threshold.

### Page faults on the audio thread

`Track` mmaps the decoded PCM cache. `MADV_WILLNEED` is only advisory, so
nothing kept those pages resident, and the engine renders **inline on the
USB thread** - a major fault while reading the cache stalls URB turnaround
for as long as storage takes to answer. That matched the measured
worst-case engine block of 2.6-3.5 ms against a 726 us budget, and it
explained why the glitch rate always scaled with engine load.

The mapping is now faulted in at load time (`MAP_POPULATE`, plus an
explicit touch of every page in case the kernel ignores it). Measured with
two decks rendering, the glitch rate went from tracking engine load to
being indistinguishable from idle.

### Settings that were tested and did NOT help

Run-to-run variance on this measurement is large - identical configurations
have measured anywhere from 1.8 to 9.0 events/s - so single captures cannot
rank two settings. Everything below is a mean of at least three runs.

| knob | result |
|---|---|
| output ring size (256 - 4096 frames) | no effect beyond noise |
| engine period (32 - 512 frames) | means 6.2 / 4.1 / 5.3 / 4.6, ranges overlap |
| sample rate, engine idle | 96k looked 50x better than 44.1k... |
| sample rate, under real load | ...but that reverses: at 96k the engine has half the time per frame |
| output queue depth 8 or 12 | starvation drops 18x and the audio gets **worse** |

That last row is worth keeping in mind: endpoint starvation and audible
glitches are not the same thing, and optimising the counter made the sound
worse. Depth 4 remains the default because it measured best.

### Measuring it

Patch an output back to an input, play the 440 Hz diagnostic tone, capture
that pair, then measure **phase continuity** of the returned sine. Lost or
re-sent samples step the carrier phase by `samples * omega`, so the count
is exact, and gain, DC offset and noise in the analog path do not affect
it. `tools/measure/phase.py` does this; `tools/measure/spec.py` reads the carrier
frequency by Goertzel scan, which is the rate check - a zero-crossing
estimate is skewed by the very glitches being measured and will report a
rate error that is not there.

Do NOT use a slow ramp as the test signal. It is sub-Hz, i.e. effectively
DC, and every audio interface is AC-coupled, so it is filtered out
completely and the capture is just noise.

Also verify the instrument before trusting a clean reading: several
counters here read zero because they were measuring nothing.

## Library

### Refreshing the list (2026-12-19)

The track list sometimes stayed on "No tracks yet" for a long time after
launch or a library change, then appeared on its own. Two causes together:

* **Each query ran many times over.** Android's cursor holds 2 MB of rows; a
  12k-track result needs ~10 windows, and every window after the first re-runs
  the whole statement (sort and per-row cue/memory counts included) just to
  skip to its rows. `Library.query()` now gives the cursor a 32 MB window so
  the statement runs once.
* **New requests threw away finished work.** `refreshLibrary()` cancelled the
  running query and dropped its result. At start-up the saved source, crate,
  offline set and Plex state each ask for a refresh in turn, and analysis,
  Plex and offline jobs ask again as they progress, so a slow query could be
  discarded several times in a row before one was allowed to land.

Now requests go into a conflated channel served by one worker
(`browseDispatcher`): a running query always finishes and publishes, and
however many requests arrive meanwhile, exactly one more query runs after it,
reading the view as it is then. The view (facet, drill, search, source,
crate, sort...) is read on the main thread, because init writes it inside the
first composition, where another thread cannot see it yet. A failed query is
logged and shown on the status line instead of stopping the worker. While a
query is pending the empty list says "Loading library…" rather than "No
tracks yet". Each query logs `library: <view> -> N rows in T ms` under the
`TurnTablet` tag, so slow queries show up in logcat.

### Rescanning

Opening the library view re-walks every folder already imported. Only URIs
the library has never seen get their tags read - `MediaMetadataRetriever`
costs tens of milliseconds a file, so touching every known track would make
the view crawl once a collection is any size, while enumerating a tree is
comparatively cheap.

Tracks whose file has gone are dropped, but only when the whole tree listed
cleanly and produced at least one file. An unplugged USB stick or a lapsed
permission reads as an empty folder, and must never be taken as "the user
deleted their library".

### Sources

Every imported folder or stick is a source, and tracks are tagged with the
one they came from, so a friend's USB shows on its own tab instead of mixing
into the tablet's music. Removing a source (the `x`, which asks twice) drops
it and everything that came from it.

`PURGE MISSING` drops tracks whose file can no longer be opened - but it
first works out which sources are actually mounted, and **skips anything
belonging to an offline one**. An unplugged stick has every track unreadable,
and purging those would destroy a whole imported library that would come back
the moment it was plugged in. Removing the source is the deliberate way to do
that; purge is for files that have genuinely gone.

Sources imported before this existed have no stored name, so one is derived
from the tree URI the first time they are listed, and written back.

### Plex

`PLEX` in the library toolbar links the tablet to a Plex account and mirrors
the server's music library: every track becomes a row under a Plex source,
and playlists and collections become crates. Sync moves text only. Audio is
fetched when a track is selected or loaded - the original file, no transcode
- and then decoded into the PCM cache like any local file, so nothing
streams while a deck is playing.

* **Sign-in** is Plex's code flow: the tablet shows four characters, you
  enter them at plex.tv/link on any device. The token lives in the app's
  private preferences.
* **Tailscale.** plex.tv only advertises a server's LAN and public
  addresses, never its tailnet one, so the sheet has an optional server
  address that is tried first. Enter the Tailscale IP or MagicDNS name;
  port 32400 is assumed. That address is plain HTTP, which is why the
  manifest allows cleartext - the tailnet is already encrypted.
* **Browse** switches the list between tracks, artists, albums, labels,
  genres, playlists and collections. The label is the album's `studio`
  field in Plex. A collection of artists or albums is opened out into the
  tracks it contains. Inside a synced playlist the default sort is the
  playlist's own order.
* **Keep offline** downloads the original files of every Plex track in
  view and analyses them, for playing where the server cannot be reached.
  These are the compressed originals, held until removed, separate from
  the PCM cache and never evicted by it. A filled dot marks a track that
  is on the tablet, a hollow one a track that will be fetched on load.
* `ANALYSE` and the automatic analysis pass skip Plex tracks that are not
  offline: analysing needs the audio, and that would download the server.
* `PURGE MISSING` and the folder rescan never touch Plex tracks. A server
  being out of reach is not evidence its tracks are gone; only a sync that
  listed the whole library prunes them.
* Plex tracks have no album art yet: art is read from a file's own tags,
  and the file is not on the tablet.

The library database moved to version 4 for this (a label and a server path
on tracks; a kind, owner and display title on crates).

### Crates

A track is filed into a crate with the `+` on that crate's chip, which
appears once a track is selected. Cue buttons say "hold to set" for the same
reason: setting a cue is a long press, and nothing on screen said so. The `x` deletes the crate, asking twice
first; the tracks themselves are untouched. This used to be a long press with nothing
on screen to suggest it, which meant nobody found it.

rekordbox playlists arrive as crates, named by their full path so
"House / Deep" stays distinguishable from "Techno / Deep". Note that
`createCrate` returns -1 for a name that already exists, so the import goes
through `crateNamed`, which returns the existing crate - otherwise a second
import of the same stick silently drops all its playlists.

### Beat jump

`JUMP` moves the deck a number of beats and lands on the grid, so repeated
jumps stay in phase, and it carries an active loop along with it rather than
snapping straight back into it.

It does nothing in Absolute mode, where the record decides the position and
the offset is re-derived from timecode every block - the row labels itself
"rel / int only" rather than silently failing. Verified on hardware: at
107.67 BPM, +16 beats moved 0:00 to 0:09 and back again, which is the
8.92 s those beats are worth.

### Cue zones (needle drop to hot cue, REL)

Setup → **Cue zones (REL)**, Off by default. With it on, a deck in REL treats
the first 8 minutes of the control record as 8 one-minute zones: dropping the
needle into minute N (between the N-1 and N minute markers printed on Serato
side A) jumps the track to hot cue N, and playback carries on relative from
there. A zone whose cue is empty does nothing - the track plays on from where
it was, as plain REL. Past 8 minutes, nothing. The deck shows a **ZONES**
badge while it is active, and the status line says "Zone 3 -> cue 3" on a jump.

What the others do (checked 2026-12): Serato DJ Pro's *Drop to Cue Points*
(Setup → CD/Vinyl, Needle Dropping, Relative mode only) is exactly this -
"the first 8 one-minute sections", minute 2 → cue 2, only if that cue is set.
Scratch Live had the same feature over the first 5 minutes (it had 5 cues).
rekordbox's DVS has no zone mode: in RELATIVE it ignores the needle except for
an option that returns to the track start when the needle is on the lead-in,
and in ABSOLUTE hot cues are disabled. So this follows Serato.

How: with zones on, REL reads the needle position and runs ABS's skip test
(`skipToTarget()`, split out of `retarget()`) as the needle-drop detector, but
not ABS's pitch nudge - REL still takes only speed from the record, so it
sounds the same as with zones off. A skip moves the record-to-track offset
along with the needle, so the track does not move.
Only a skip of more than 2 s (`kCueZoneDropSeconds`) that lands in a zone with
a cue set re-maps the offset to that cue; scratching and back-cueing never
move 2 s in one engine block. The first sync after entering REL or turning the
setting on only lines up, it never triggers. With the setting off REL is the
same code path as before. Zone length and count are `kCueZoneSeconds` /
`kCueZoneCount` in `player.h`; the mapping is tested in
`app/src/test/cpp/cue_zones_test.cpp`.

### Internal transport

The vinyl modes take their transport from the record, so PLAY/PAUSE and the
pitch trim only apply to Internal - the row says "vinyl" instead of a
percentage in the other two rather than sitting there doing nothing. Pressing
PLAY on a deck that is not in Internal switches it there first.

Paused means pitch goes to zero, and the volume ramp goes with it: holding a
sample at zero pitch without that would leave a DC offset rather than
silence. Verified on hardware at 1.007x speed against wall clock, with a
44.1 kHz track through a 48 kHz device.

### Master tempo (key lock, T-074)

The per-deck **MT** pill (saved, default off) changes tempo without changing
key. Two stretchers sit behind the same `render()` call (`timestretch.{h,cpp}`),
chosen by the app-wide **MT quality** setting (saved): long-press any MT pill
to switch. The pill reads `MT` for High and `MT·L` for Light.

**High (default): Signalsmith Stretch** (MIT, header-only, vendored with
Signalsmith Linear under `app/src/main/cpp/third_party/`, see
`VENDORED.txt`; built-in FFT only, no optional backends). MIT is
GPL-3-compatible; the licence files ship alongside the headers. Candidates
were also SoundTouch (LGPL-2.1) and Rubber Band (GPL-2+, R3 too heavy).

- Preset: `presetCheaper` (100 ms blocks, 40 ms hop) with split computation,
  which spreads each hop's FFT work over its ~10 audio blocks instead of one.
  `presetDefault` cost 1.5x as much on the host for no audible gain at DJ
  ratios. Configured once per deck in `Player::init()` (engine setup).
  Reading the header showed that `process()`/`seek()`/`reset()` only reuse
  buffers sized by `configure()` (vector `assign`/`resize` within capacity);
  pitch mapping, which would use the peak list, is off. The random engine is
  seeded at construction and only used beyond 2x stretch.
- Transpose is exactly 1: the track is resampled to the output rate on the
  way in (same cubic as the vinyl path), so speed changes tempo only. The
  stretch ratio follows the deck's own playhead per block, smoothed speed for
  the lead.
- **Latency** (input 50 ms + output 90 ms = 140 ms at 48 kHz) is compensated
  by reading ahead, not by moving the playhead: the input cursor runs
  `inputLatency + speed * outputLatency` ahead of the playhead, so the audio
  coming out is the audio at the playhead. Waveform, cues, quantize (T-072),
  slip (T-073) and cue zones (T-067) see the same position as before. Host
  test: clicks heard within 0.6 ms of the playhead at 0.92/1.0/1.08x and
  through a +-6% speed ride.
- Engage and every playhead jump (seek, cue, loop wrap, slip return, zone
  jump, ABS skip) restart it with `reset()` + `seek()` at the new place, a
  buffer copy. Signalsmith's `outputSeek()` would compute ~3 spectra in one
  block (2.9 ms on the host), a certain dropout on the tablet. A seeked
  stretcher needs ~60 ms before its output is whole, so for one output
  latency (90 ms) the Light WSOLA plays (it has no latency), then hands over
  in a 5 ms fade scaled by the two signals' measured correlation, so the
  level holds even when they are out of phase. The stream being left fades
  out over 5 ms. Loops shorter than ~100 ms therefore play on the WSOLA.
- Cost (host, two decks, 192-frame blocks): High ~115 us per block, Light
  ~27 us, vinyl ~6 us; a block with a jump costs no more than a normal one.
  Estimated on the onn: ~0.4-0.5 ms per 4 ms block on an A76 core, 1-1.5 ms
  if the audio thread lands on an A55. Not yet measured: compare the caiaq
  diagnostics' max process time and late blocks with MT on (High, Light) and
  off; if High crackles with two decks, use Light.

**Light: the in-house WSOLA** (GPL-3, the original T-074 stretcher). The
whole track is in memory, so 40 ms segments are read straight from the PCM,
each starting at the playhead (centred for the speed), nudged within +-8 ms
to the best join and crossfaded over 10 ms. No buffers and no latency to
compensate (host: worst 2.5 ms off the playhead). Clean on rhythmic material
at +-8%, some phasiness on sustained pads near the band edges.

Key lock lets go (plays as vinyl, 5 ms crossfade) when the speed is more than
25% off nominal, reversed, or more than 6% off its own smoothed value (a hand
on the record, a brake), and in ABS/REL returns only after 150 ms steady. In
INT the fader is exact, so it engages at once and follows fader moves. A
quality change on a key-locked deck lets go and re-engages on the new
stretcher. With MT off the deck renders through exactly the old code. The key
match (T-071) treats an MT deck as playing in its original key.

### Preview (PFL)

A third player, separate from both decks, for auditioning a track before
loading it. The play button on each library row cues it up; a transport
strip appears at the top of the library with play/pause, stop, elapsed time
and a scrub bar.

It is routed in Setup -> "Preview output (PFL)" to any output pair, or OFF.
The point is to give it a pair the decks are not using and take that into a
spare mixer channel, so a track can be checked there without touching what
is playing out. OFF stops it and routes it nowhere, which is the default -
a preview arriving unannounced on a deck's channel mid-set would be worse
than no preview at all.

There is no record driving it, so it runs Internal with its own transport,
and it is summed into its pair after the decks in `Engine::process`.

### Set recorder (T-075)

REC in the top bar records the set to a 24-bit stereo WAV at the device rate
(48 kHz: 288 kB/s, about 1 GB an hour) named `TurnTablet-set-YYYY-MM-DD-HHMM.wav`
in a folder picked once in Setup -> RECORDING. The source is the internal
mixer's master (pair 0, post-fader) in Internal mixer mode; in DVS mode it is
an input pair no deck uses, fed from the hardware mixer's REC/booth out.

The audio thread only copies the block's two channels into a lock-free ring
(2^19 frames, 10.9 s at 48 kHz, allocated on the first REC and kept); a full
ring drops the block and counts it ("LOST" in the top bar), it never waits.
A writer thread converts and writes. Kotlin creates the file through SAF and
hands native its fd (`detachFd`); native writes sequentially, `pwrite`s the
header sizes every 10 s (with `fdatasync`) and on stop, so a crash keeps all
but the last seconds, and asks for `-part2` etc. a minute before the 4 GB WAV
limit. Cost on the audio thread: one strided copy of 2 x block floats (~1-2 us
per 192-frame block, estimated; not measured on the tablet); off, one atomic load.

### Album art

Taken from the audio file's own tags rather than rekordbox's artwork table,
so one mechanism covers both import routes - a stick's tracks carry the same
embedded art as anything on the tablet. Shown as a thumbnail on every library
row and beside the title in the edit bar.

Art is cached beside the decoded PCM at thumbnail size (256 px longest edge).
A full-size cover from a modern release can be a megabyte or more and nothing
displays it larger than a couple of hundred pixels, so keeping originals
would cost far more disk and decode time than it is worth. Eviction removes
the waveform along with the PCM; the art is kept, since a thumbnail is tiny
and re-extracting it needs the source, which may be an unplugged stick.

A track with no embedded picture gets a zero-length marker file, so the
retriever is not reopened for it on every scroll. Worth knowing: much
DJ-prepared material has had its artwork stripped, so a lot of a collection
may legitimately show the placeholder.

### Musical key

`musical_key` has always been stored and imported from rekordbox, and was
never displayed. It now has its own column and sort. Only rekordbox supplies
it - files imported from a folder show an em dash, and the key sort puts
those last so it stays useful in a mixed library.

### Tap tempo

`TAP` on each deck taps a tempo in by hand, for tracks the analyser reads
wrong rather than merely offset. The label carries the running estimate, so
there is something to watch settle while tapping.

The estimate is the total span divided by the number of intervals, not the
last interval - one clumsy tap then costs a fraction of the error it would
otherwise. A rolling window of the last eight taps means a long tap-in
follows the recent ones rather than averaging in the first forever, and a gap
over 2.5 s starts a fresh measurement instead of skewing the old one.

From the fourth tap it is pushed to the deck live, so the grid lines move
under the tapping; it is only written to the library once the tapping stops,
otherwise every tap would cost a database round trip. A run that never
reaches four taps is discarded and the previous grid restored - a couple of
stray taps must not leave a deck on a tempo nobody asked for.

Verified on hardware: eight taps at a 958 ms cadence were read as 62.61 BPM,
which is that cadence to within the accuracy of the measurement driving it.

### Setting the "1"

`first_beat` is the seconds to the first **downbeat**, not merely to the
first beat.

That distinction is the whole grid editor. Folding the anchor into one beat
period - which is what this did originally, in the analyser, in
`setGridHere` and in the nudges - keeps every beat lined up but throws the
bar phase away. The "1" then lands wherever counting from the start of the
track happens to put it, and cannot be placed at all, while both waveform
displays go on drawing every fourth beat as though it were a downbeat.
Anchoring now folds into a bar (four beats) instead, so the "1" is a real,
settable thing and the bar lines on the deck mean something.

`SET 1` on each deck drops the downbeat on whatever is playing right now,
which is the only way to fix a grid by ear. It reads the position straight
from the engine rather than from the polled UI snapshot: at 170 BPM a beat
is 350 ms, so even one poll of staleness is a sizeable fraction of a beat
and lands the grid visibly off what was heard. The library keeps the same
action as `1 <- DECK 1` / `1 <- DECK 2`, plus the millisecond nudges.

rekordbox beats carry their position in the bar, so an imported grid takes
the first beat marked `1` and uses that - the downbeat is known there rather
than guessed.

Verified on hardware at 110 BPM: jumping a whole bar leaves the stored
downbeat unchanged, and jumping a single beat moves it by 545 ms, which is
60/110 to the millisecond.

### Grid preview

The library shows the highlighted track's waveform with its beat grid drawn
over it, so tempo and grid can be judged without loading the track onto a
deck to look at it. Two strips: the whole track on top, tap it to choose
where to look, and four seconds of detail below with a line on every beat
and a brighter one on each downbeat. A grid that is out shows immediately as
beat lines sitting beside the transients rather than on them, and the nudge
buttons move them while you watch.

### Overview playhead

A thin coloured line over a busy waveform is genuinely hard to find. The
playhead now shades the part of the track already played, draws a white line
with a dark halo either side so it reads against anything underneath, and
puts a wedge at the top and bottom so the position is findable even where
the waveform is loud right at the playhead.

### Beat grid

The grid is `bpm` plus `first_beat`, and loops snap to it, so a grid a few
milliseconds out makes every auto-loop land early or late. `SET 1` / `SET 2`
anchor the grid to wherever that deck is sitting, which is only as accurate
as the hand that stopped the platter; the `<<` `<` `>` `>>` buttons then trim
it by 10 ms and 1 ms, and `1/2` shifts by half a beat for when analysis
locked onto the off-beat. The current offset is shown in milliseconds beside
them. Edits reach a deck already playing that track immediately, before the
database round trip, so the change is audible on the next loop.

### rekordbox USB sticks

`+ REKORDBOX USB` reads a stick prepared by rekordbox: the track list from
`PIONEER/rekordbox/export.pdb`, and the beat grid and cue points from the
ANLZ files that database points at.

`export.pdb` is Pioneer's own DeviceSQL page store, not SQLite, so it is
walked by hand following Deep Symmetry's reverse-engineered specification.
Two details are easy to get wrong and worth stating:

* The page header packs `num_row_offsets` as **13 bits** and `num_rows` as
  **11 bits**, least-significant-bit first across the three bytes at 0x18 -
  not as two 16-bit fields.
* `export.pdb` is little-endian but the ANLZ files are **big-endian**.

Imported grids are trusted in place of our own analysis, since a rekordbox
grid is as good as anything we would compute; anything arriving without one
is queued for the normal analysis pass so its loops behave the same way.
Hot cues keep their own slot (A-H to 1-8) and memory cues fill whatever slots
are left, in time order.

Verified against the real rekordbox exports published in the `rekordcrate`
project: track titles, artists, keys, tempo and duration all read back
correctly, and the beat grid comes out at 128.00 BPM with 0.469 s spacing,
which is exactly 60/128. The cue path has no public fixture to test against -
none of the sample sticks carry cue points - so it is covered by a
round-trip test that builds PCOB and PCO2 sections from the specification
and reads them back (`tools/measure/cuetest.py`). It has not yet been run
against a real stick with cues on it.

### Exporting to a stick

`EXPORT USB` (shown while a crate, Plex playlist or Plex collection is open)
opens a checklist of crates (grouped by the part before the first ` / `, with
a tick per group, SELECT ALL, and the distinct track count and a rough size),
the open crate pre-ticked. CHOOSE STICK then asks for the stick's root and
writes the ticked crates to a FAT32/exFAT stick as a rekordbox library, so a
club's CDJs can play it with no laptop. A ` / ` in a crate name makes a
folder (`DS / Spy` is playlist Spy in folder DS); a track in several crates is
copied once. Tags go to the COMMENTS field, energy to the star rating and the
first coloured crate's colour to the track colour.

After a successful export `/PIONEER/turntablet.json` marks the stick as ours.
Exporting again to such a stick rewrites `export.pdb` (through
`export.pdb.tmp` and a rename) and the ANLZ files, and skips audio already on
the stick at the same path and size; audio of tracks no longer exported is
left behind. A stick with `PIONEER/rekordbox/export.pdb` but no marker (made
by rekordbox) is refused rather than merged into.

What lands on the stick:

* audio under `/Contents/<Artist>/<Album>/<file>` - FAT-illegal characters
  become `_`, trailing dots and spaces go, paths stay under 240 characters;
* one `/PIONEER/USBANLZ/P<3 hex>/<8 hex>/ANLZ0000.DAT` per track, holding the
  file path (PPTH), a beat grid (PQTZ) built from our BPM and "1" over the
  whole track, the preview waveforms (PWAV, PWV2) and our cue slots 1-8 as
  hot cues A-H (PCOB);
* an `ANLZ0000.EXT` beside it with the detail waveform (PWV3 mono, PWV5
  colour: bass red, mids green, treble blue, from our three-band analysis)
  and the nexus-2 cue list with the cue labels as comments (PCO2);
* `/PIONEER/rekordbox/export.pdb` with the tracks, artists, albums, genres,
  keys, labels, the colour and column tables a fresh rekordbox export has,
  and one playlist named after the crate, in crate order. All twenty table
  types are present, empty where there is nothing to put.

The database is written **last**, so a stick pulled part way has no database
pointing at missing files; exporting again skips audio already copied in
full. Plex tracks not yet on the tablet are fetched first, as KEEP OFFLINE
does. MP3, AAC/M4A, WAV and AIFF are copied; FLAC is copied too but the
summary warns that older players refuse it; anything else is skipped and
named. Tracks never analysed go without a grid, and the summary counts them.

The writer (`RekordboxPdbWriter`, `RekordboxAnlzWriter`) is checked by
round-trip tests through our own reader and by `tools/measure/pdbcheck.py`.
The fields nobody has decoded yet carry the values kimtore/rex writes, which
rekordbox accepts, and in the ANLZ files the fixed values djl-analysis and
rekordcrate record from real exports. Not written: PVBR (the seek index for
VBR MP3s), the PWV4 colour preview and PSSI phrases. **Not yet tried on a
CDJ.** `exportExt.pdb`, which newer
players (CDJ-3000X, Opus Quad) prefer, is not written; those players are
untested.

## Setup

1. Sideload the APK (Settings → allow install from unknown sources).
2. Connect the interface through a powered hub, then open **SETUP**. Your
   Audio 8 DJ should appear under *Native Instruments interface*. Tap it
   and grant USB permission.
   - No interface? You can still use **Android audio** with a
     class-compliant interface, or output-only to test the UI.
3. Pick your control record under **Control record** — for Serato 2nd
   edition vinyl that is *Serato 2nd Ed., side A* or *side B*, matching
   the side you actually play.
4. Turn on **Phono-level input** only if the decks are wired straight in
   with no preamp. Through the Audio 8's own phono inputs, leave it off.
5. Set **Channel routing**: deck 1 listens on inputs 1/2 and plays out
   1/2, deck 2 on 3/4, and so on.
6. **+ FOLDER** in the library to point at your music, then **ANALYSE**
   to build waveforms and beat grids.

**Appearance** (in SETUP): *Warm dark* (the default, warm black with no blue
cast), *Light* (warm off-white) or *Follow system*. It applies at once and is
remembered. Every colour comes from named roles in `ui/Theme.kt`; text roles
meet WCAG AA (4.5:1) on every surface in both themes.

## Using it

- **ABS** — absolute mode. Needle position maps to track position; drop
  the needle anywhere and the track follows. Normal DVS behaviour.
- **REL** — relative mode. Only speed is taken from the record, so needle
  drops are ignored and skips do not throw you off. Use on a rough deck.
- **INT** — internal. Ignores the record entirely.
- **Hot cues** — tap to jump, long press to set, long press again to clear.
  Cues are saved per track.
- **Auto loop** — 1/2/4/8/16 beats, snapped to the beat grid.
- The **scope** next to each deck shows the raw timecode signal. A clean
  circle means a healthy signal; a flat line means a dead channel, a small
  blob means the level is too low, a fuzzy ring means a dirty stylus.

## Building

```bash
gradle :app:assembleRelease
```

Requires Android SDK 37, NDK 27, CMake 4.1. The release APK is signed with
the debug key — fine for sideloading, not for distribution.

Builds are signed with `%USERPROFILE%\.android\debug.keystore`; a backup is in
`Dropbox\TurnTablet-signing\`. On a new PC, restore it before building or the
tablet will refuse the update.

### Building in the cloud (or anywhere without Android Studio)

```bash
bash tools/cloud-build.sh --commit
```

installs a JDK and exactly the SDK packages the build needs if they are
missing, builds the release APK, checks it has the 32-bit library, signs it
and commits `dist/TurnTablet.apk` plus `dist/BUILD_INFO.txt`; push, and the
APK downloads from GitHub. For it to install over the app already on the
tablet it must be signed with the same key: give the environment the
keystore as `TURNTABLET_KEYSTORE_B64` (one line of base64), and
`BUILD_INFO.txt` says whether the signature matches. The cloud environment
needs network access to `dl.google.com`, `maven.google.com`,
`services.gradle.org` and Maven Central.

## Layout

```
app/src/main/cpp/
  timecode.{h,cpp}   control-record decoding (LFSR, quadrature, pitch)
  player.{h,cpp}     one deck: tracking, interpolation, cues, loops
  engine.{h,cpp}     decks + routing + device
  caiaq.{h,cpp}      userspace NI Audio 8 DJ driver
  aaudio_device.*    Android audio backend
  analysis.cpp       BPM, beat grid, three-band waveform
  track.{h,cpp}      mmap'd PCM cache
app/src/main/java/com/turntablet/dvs/
  DjViewModel.kt     state, load/analyse orchestration
  ui/                Compose UI
```

Decoded audio is cached as raw PCM (about 10 MB per minute) under the
app's external cache, bounded by an LRU. Selecting a track in the browser
starts decoding it so loading is instant.

## Licence

GPL-3. The timecode decoder is derived from [xwax](https://xwax.org/) by
Mark Hills (GPL-3); the caiaq USB protocol is from the Linux kernel's
`snd-usb-caiaq` by Daniel Mack and Karsten Wiese (GPL-2). MP3 and FLAC
decoding uses David Reid's [dr_libs](https://github.com/mackron/dr_libs)
(`dr_mp3`, `dr_flac`; public domain / MIT-0), vendored in
`app/src/main/cpp/third_party/`.
