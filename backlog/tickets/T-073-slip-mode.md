# T-073: Slip mode

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | M | opus | medium | yes | T-067 |

**Files you may touch:** `app/src/main/cpp/player.h`, `app/src/main/cpp/player.cpp`,
`app/src/main/cpp/engine.cpp`, `app/src/main/cpp/jni_bridge.cpp` + `NativeEngine.kt` (grep first, rule 7),
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/Visuals.kt` (ghost playhead only).

## Why (Adrian, 2026-12-14)
"Slip mode too." While slip is on, the track keeps running underneath scratches, loops, hot cue
jumps and pauses; releasing returns to where it would have been.

## What to change
1. A **SLIP** pill per deck. While on, the player keeps a `slipPosition` that advances at the
   deck's nominal speed (INT: internal pitch; REL: the record's last steady speed, not scratch
   motion) from the moment a "slip event" starts.
2. Slip events: a loop (auto or manual), a hot cue press-and-hold (release returns), a scratch in
   REL (detected as a speed departure from nominal beyond a threshold or a direction change; it
   ends when speed is back near nominal for ~100 ms), and a pause in INT.
3. When the event ends, the play position jumps to `slipPosition` (a short crossfade of a few ms
   to avoid a click, reusing any existing fade helper).
4. ABS mode: slip does not apply (the record is the position); the pill is disabled there.
5. The scrolling waveform shows a faint ghost playhead at `slipPosition` while an event is active.
6. Real-time rules (CLAUDE.md 1): all state lives in the player, advanced in the render loop; no
   locks, allocation, logging. With SLIP off, behaviour is exactly as now. T-067 (cue zones) changes
   REL needle-drop handling in the same file: build on it, do not fight it.

## Acceptance
- [ ] INT, SLIP on: a 1-beat loop for 4 bars, released, resumes exactly 4 bars later in phase.
- [ ] REL, SLIP on: a scratch, released, picks up where the track would have been.
- [ ] SLIP off: unchanged. Standard build passes.

## Hardware test (Adrian)
1. INT, SLIP on, track in time with the other deck. Hold a 1-beat loop for 4 bars, release: still in time with the other deck.
2. REL, SLIP on: scratch for a bar, let go: the track carries on as if you never scratched.

## Implementation notes (2026-12-14, Opus 5.5)
- Files changed: `player.h`, `player.cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `DjViewModel.kt`,
  `ui/DeckPanel.kt`, `ui/Visuals.kt`; new host test `app/src/test/cpp/slip_test.cpp`
  (`g++ -std=c++17 -Wall -I app/src/main/cpp app/src/test/cpp/slip_test.cpp -o build/slip_test && build/slip_test`).
- Build: BUILD SUCCESSFUL. `tools/test.ps1`: 77 run, 0 failed. Host tests slip / quantize / cue_zones: all passed.
- Design: state lives in `Player`, advanced per rendered chunk in `collect()`; the UI writes only atomics
  (`slip_`, `cueHold_`, `slipCancelReq_`). Event causes: hot cue held, loop (starts at its first wrap,
  which is where it departs from the track), INT pause (play -> pause edge), REL scratch
  (`ScratchDetector`: >20% off the last steady speed or a direction change, armed after 0.25 s steady;
  ends after 100 ms back within 6%). The event lasts while any cause does; at the end the track
  `cueTo()`s the slip position with a 128-frame (2.7 ms) crossfade from a stack buffer (no fade helper
  existed). Slip speed: INT internal pitch (0 if paused before the event); REL the detector's frozen
  nominal speed.
- T-072 quantize: a held cue under slip starts the event at the press; the jump itself waits for the
  beat as before; releasing before the beat drops the pending jump. The return is never quantized (it
  is in phase by construction).
- T-067 zones: a zone needle drop is a deliberate seek, so it cancels any slip event without the return.
- Other seeks during an event (beat jump, waveform seek, MIDI cue tap via `Mappings.kt`) are heard
  until the event ends, then the return applies. Turning SLIP off, switching to ABS, or loading a track
  cancels an event without returning.
- UI: SLIP pill per deck next to Q (disabled in ABS). With slip on, a set hot cue is press-and-hold
  (down jumps, up returns), so clearing a cue needs SLIP off; unset cues still long-press to set.
  Ghost playhead drawn at 40% alpha on the scrolling waveform while an event is active.
- Deviations from the ticket: T-067 is NEEDS-HW-TEST, not DONE (dependency waived by the dispatcher);
  `slip_test.cpp` added outside the listed files at the dispatcher's request; `engine.cpp` not needed.
