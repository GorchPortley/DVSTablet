# T-041: Internal mixer for controller-only setups (DDJ-FLX and friends)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | L | opus | high | yes (an FLX controller, borrowed) | — |

**Decision (Adrian, 2026-11-29):** add a software mixer so a controller with no
hardware mixer (DDJ-FLX4/FLX6...) can be used on its own. CLAUDE.md rule 4 was
amended to match: the DVS path keeps one output pair per deck and no mixing;
the mixer exists only in this new output mode.

**Files you may touch:** `app/src/main/cpp/engine.{h,cpp}`, new
`app/src/main/cpp/mixer.{h,cpp}`, `app/src/main/cpp/CMakeLists.txt`,
`app/src/main/cpp/jni_bridge.cpp`, `app/src/main/java/com/turntablet/dvs/NativeEngine.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (mixer state + setters),
new `app/src/main/java/com/turntablet/dvs/ui/MixerPanel.kt`,
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (show the panel),
`app/src/main/java/com/turntablet/dvs/ui/SetupSheet.kt` (output-mode choice),
`README.md` (replace "There is deliberately no mixer" with the two modes).

## Why
Friends bring FLX controllers as often as turntables. An FLX has no analogue
mixer: its channel faders, crossfader and EQ knobs are MIDI, and the host does
the mixing. TurnTablet has never mixed, so with only a controller there is no
way to blend two decks.

## What to change
1. **Output mode** (Setup): "Separate outputs (DVS)" - today's behaviour and
   the default - or "Internal mixer". Persist it with the other settings if the
   T-016 settings store is present.
2. **Mixer DSP** (`mixer.cpp`, called from the engine's render after the decks
   render, only in mixer mode):
   - per channel: trim gain, 3-band EQ (low shelf ~70-200 Hz, mid peak ~1 kHz,
     high shelf ~10 kHz, kill at minimum), channel fader with a curve, PFL cue
     switch;
   - crossfader with A/B/thru assignment per channel and a curve setting
     (smooth / sharp-cut for scratching);
   - master gain, then a soft clip/limiter so the sum never wraps;
   - master to output pair 0; if the device has a second stereo pair, the cue
     bus (PFL'd channels, with a cue/master blend) goes to pair 1.
   - Coefficients computed off the audio thread, handed over by atomics (or a
     double-buffered struct swapped by an atomic index). Parameters ramp per
     block to avoid zipper noise. No allocation, locks, logging or JNI in
     render (CLAUDE.md rule 1). Check the cost at 44.1/48 kHz on the SM-T510's
     32-bit CPU: two decks + EQ must stay well inside the block budget.
3. **JNI/NativeEngine**: setters for each parameter and the mode.
4. **UI**: `MixerPanel` in the MIX view, shown only in mixer mode - two
   vertical channel faders, crossfader, EQ and trim knobs, cue buttons, master
   level, peak meters. Touch-friendly; follows the existing Palette.
5. **Controller binding**: expose the mixer setters as actions the T-039 map
   can target (channel fader, crossfader, EQ x3, trim, cue, master). If T-039
   has not landed yet, provide them as plain ViewModel functions and note in
   the ticket that T-039 must bind them.
6. **Audio out with a controller**: the FLX4's own sound card. Find out (cite a
   source) whether it is USB Audio Class compliant and how many outputs it
   exposes. Android's USB audio is UAC1 stereo, so expect master only through
   AAudio; if so, cue goes to the tablet's own headphone jack only if Android 11
   allows a second concurrent AAudio output (try `setDeviceId`), otherwise no
   cue bus. Write down what you find in the README section.

## Do NOT
- Change behaviour in "Separate outputs" mode in any way: the DVS path must be
  bit-identical to today when the mixer is off.
- Touch `caiaq.cpp`'s output scheduling (rule 5) or the settled knobs (rule 2).

## Acceptance
- [x] Mixer off: output identical to before (no extra work in render).
- [x] Unit/native test of the EQ and fader curves (gain at known settings).
- [x] Standard build passes.

## Hardware test (Adrian)
1. Setup -> Output mode: Internal mixer. Load two tracks in INT mode through any interface: the mixer panel appears; faders, crossfader and EQ (including kills) work with no clicks.
2. Push both channels to full with loud tracks: no harsh clipping.
3. With a DDJ-FLX4 (after T-039): its faders/EQ move the on-screen mixer; audio comes out of the FLX4.
4. Switch back to Separate outputs with the Audio 8: decks out of their own pairs exactly as before.

## Implementation notes (2026-11-29, opus)
- Files changed: new `app/src/main/cpp/mixer.{h,cpp}`, `engine.{h,cpp}` (mixer member, `processMixed`, one atomic branch in `process`), `CMakeLists.txt`, `jni_bridge.cpp` + `NativeEngine.kt` (appended mixer block), `DjViewModel.kt` (appended mixer state + `selectOutputMode` / `mixer*` functions), new `ui/MixerPanel.kt`, `MainActivity.kt` (panel between the decks, Setup wiring), `ui/SetupSheet.kt` (OUTPUT MODE section, defaulted params), `README.md`, new `app/src/test/cpp/mixer_test.cpp`.
- Build: BUILD SUCCESSFUL (assembleRelease; testDebugUnitTest also passes). Host test `mixer_test.cpp` (g++, command in its header): all passed; render cost ~16-24 us per 192-frame block for two decks on desktop x86 (not yet measured on the SM-T510).
- Deviations from the ticket:
  - Output mode is held in memory only: the T-016 settings store (`data/Settings.kt`) is not in this tree. Persist `DjViewModel.internalMixer` after merge.
  - T-039 has not landed: mixer actions are plain ViewModel functions (`mixerFader`, `mixerCrossfader`, `mixerEq(ch, band, knob)`, `mixerTrimDb`, `mixerCue`/`mixerToggleCue`, `mixerMasterDb`, plus `mixerAssign`, `mixerCrossfaderCurve`, `mixerCueMix`). **T-039 must bind them.**
  - Step 6: the second concurrent AAudio stream to the tablet jack (`setDeviceId`) was not tried - needs the tablet. Without it there is no cue bus on a stereo-only device (FLX4 over Android audio); cue goes to pair 3/4 only when the device has it. Logged in INBOX.
  - The native test is a host C++ file under `app/src/test/cpp/` (not in the listed files; the acceptance requires a test and the JVM tests cannot load the .so). It is not wired into Gradle.
  - The engine's "mixer off" loop is textually unchanged; it is now the `else` branch of one relaxed atomic load per block.
