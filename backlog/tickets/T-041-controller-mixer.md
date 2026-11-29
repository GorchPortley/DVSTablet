# T-041: Internal mixer for controller-only setups (DDJ-FLX and friends)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | L | opus | high | yes (an FLX controller, borrowed) | — |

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
- [ ] Mixer off: output identical to before (no extra work in render).
- [ ] Unit/native test of the EQ and fader curves (gain at known settings).
- [ ] Standard build passes.

## Hardware test (Adrian)
1. Setup -> Output mode: Internal mixer. Load two tracks in INT mode through any interface: the mixer panel appears; faders, crossfader and EQ (including kills) work with no clicks.
2. Push both channels to full with loud tracks: no harsh clipping.
3. With a DDJ-FLX4 (after T-039): its faders/EQ move the on-screen mixer; audio comes out of the FLX4.
4. Switch back to Separate outputs with the Audio 8: decks out of their own pairs exactly as before.
