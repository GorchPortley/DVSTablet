# T-039: Pioneer DDJ (and other USB MIDI) controllers drive the decks

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | L | sonnet | medium | yes (a DDJ controller) | T-016 |

**Files you may touch:** new `app/src/main/java/com/turntablet/dvs/control/` package
(`MidiInput.kt`, `ControllerMap.kt`, `Mappings.kt`), new
`app/src/main/assets/controllers/*.json`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`
(dispatching actions only), `app/src/main/java/com/turntablet/dvs/ui/SetupSheet.kt`
(a "Controller" section), `app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring),
`app/src/main/AndroidManifest.xml` (`android.software.midi` feature, not required),
new tests under `app/src/test/`.

## Why
Adrian wants Pioneer DJ controllers supported. Research (2026-11-29, see T-040
for the full notes): DDJ controllers present a USB MIDI interface; Pioneer
publishes a "List of MIDI messages" PDF per model (e.g.
https://www.pioneerdj.com/-/media/pioneerdj/software-info/controller/ddj-sb3/ddj-sb3_midi_message_list_e2.pdf);
Mixxx has mappings for many. Their built-in sound cards are vendor-specific
USB audio and are out of scope here - audio still goes out of the Audio 8 or
Android audio. The tablet has one USB port, so a controller plus an audio
interface needs a powered hub.

## What to change (stage 1: no native changes)
1. `MidiInput`: `android.media.midi.MidiManager` - list devices, open the
   first input port of a chosen device, re-open on attach (register a
   `DeviceCallback`), parse running status, note on/off, CC (7- and 14-bit
   MSB/LSB pairs), pitch bend. Deliver events on a single background thread.
2. `ControllerMap`: a JSON map from MIDI message (status, data1, optional
   channel) to an action with a deck index: play, cue, sync-less transport
   (`togglePlay`), hot cue 1-8 (set/jump/clear like the on-screen pads), loop
   1/2/4/8/16 and exit, beat jump +/-, load selected track, browse
   up/down/press (moves `selectedTrack`), mode ABS/REL/INT, pitch fader
   (14-bit -> `nativeSetInternalPitch` range), jog wheel.
3. Jog in stage 1 is **nudge only**: jog rotation while playing bends pitch
   briefly (as the existing nudge does, `nudgeInternalPitch`), jog with the
   platter touched while stopped moves the position (`nativeCueTo`, scaled like
   T-038's drag). No scratching - that needs native work (stage 2, separate ticket).
   Mixer actions (channel fader, crossfader, EQ low/mid/high, trim, cue, master)
   bind to T-041's ViewModel mixer functions; if T-041 has not landed, leave
   those actions defined but inert.
4. Ship maps for the DDJ-FLX4 and DDJ-FLX6 first (Adrian, 2026-11-29: the
   most common ones friends bring), then other DDJ models (ask before writing them;
   build them from Pioneer's PDF, cite it in the JSON). Plus a **MIDI learn**
   mode in Setup: pick an action, move a control, the message is bound; learned
   bindings saved per device name with the T-016 settings store, so an unmapped
   controller is usable without a code change.
5. Setup "Controller" section: detected MIDI devices, active map, learn mode,
   a live readout of the last message received (for debugging maps).
6. Unit tests for the MIDI parser (running status, 14-bit CC pairing) and map
   lookup.

## Do NOT
- Touch the native engine, `caiaq.cpp`, `player.cpp` or JNI (rule 1).
- Do any MIDI work on the main thread; post actions to the ViewModel.
- Try to use a controller's built-in audio interface.

## Acceptance
- [x] Parser and map tests pass.
- [x] With no MIDI device attached nothing changes and nothing logs per frame.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Powered hub: Audio 8 + DDJ attached. Setup -> Controller lists the DDJ and its map.
2. Play/cue/hot cues/loop/load on both decks from the controller.
3. Pitch fader moves deck pitch in INT mode; jog nudges while playing, moves the track when stopped and touched.
4. MIDI learn: bind an unmapped button to "load deck 2", restart the app, it still works.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: new control/ package (MidiInput, ControllerMap, Mappings, ControllerHost, ControllerSection), assets/controllers/ddj-flx4.json + ddj-flx6.json, ControllerTest, AndroidManifest (midi feature), DjViewModel (controller property + start/stop), SetupSheet (optional controller param + section), MainActivity (one arg).
- Maps: FLX6 from Pioneer official MIDI list (read via the pestrela/ddj mirror; pioneerdj.com redirects automated fetches). FLX4 from Mixxx (Pioneer PDF unreachable). FLX6 beat-jump pad sizes not stated in the PDF so unmapped; FLX6 master level (B6 08) read from a garbled table, verify.
- Mixer actions (vol, trim, eq, pfl, crossfader, master) are bound and shown in the readout but inert: T-041 not in this tree (ViewModelControls.mixer).
- Pitch fader direction (arg -8 = fader up is faster) is a guess; flip via the inverted learn chip or the JSON arg.
- Build: BUILD SUCCESSFUL; testDebugUnitTest passes (48 tests).
- Deviations from the ticket: none beyond the above.
