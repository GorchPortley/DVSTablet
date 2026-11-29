# T-038: Drag the waveforms to move through the track

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | S | sonnet | medium | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/Visuals.kt`,
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring only).

## Why
Adrian: "waveform dragging ability." Today the overview strip only takes a
tap (`OverviewWaveform`, `detectTapGestures` -> `onSeek` ->
`NativeEngine.nativeCueTo`), and the scrolling waveform (`ScrollingWaveform`)
ignores touch. You cannot grab the waveform and pull it to a point, the way
every DJ app allows.

## What to change
1. `ScrollingWaveform`: horizontal drag scrubs. Moving the finger right by `dx`
   pixels moves the track back by `dx * secondsVisible / width` seconds (the
   waveform follows the finger, like pulling tape). Call the seek callback with
   the new absolute position, clamped to `0..duration`. Add an `onSeek:
   ((Double) -> Unit)?` parameter like `OverviewWaveform`'s and key the gesture
   detector the same way (`rememberUpdatedState`), so the 30 Hz deck updates do
   not restart the gesture.
   Accumulate from the position at drag start plus the total drag, not from the
   polled `deck.position`, which lags by a frame and makes the scrub jitter.
2. `OverviewWaveform`: keep tap-to-seek and add horizontal drag-to-seek
   (position follows the finger along the strip).
3. Rate-limit seeks during a drag to one per ~16 ms (one per frame).
4. Wire both in `MainActivity` to the same `NativeEngine.nativeCueTo(deck.index, seconds)`
   the overview already uses. `Player::cueTo` slides the track under the needle
   (`offset_ = position_ - trackSeconds`), so it works in ABS, REL and INT.
5. Only when a track is loaded (`deck.loaded`, `deck.duration > 0`).

## Do NOT
- Add native/JNI functions or touch `player.cpp` / the audio thread.
- Change vertical gestures or the zoom buttons.

## Acceptance
- [x] Dragging the scrolling waveform moves the track smoothly with the finger, both directions.
- [x] Dragging along the overview moves the playhead continuously; tap still seeks.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Load a track, deck stopped: drag the big waveform left/right - it follows the finger and the position readout changes.
2. Drag along the overview strip: the playhead follows; a tap still jumps.
3. With the record playing in ABS mode: drag - the track jumps and keeps playing from the new point.

## Implementation notes (2026-11-29, sonnet)
- Files changed: ui/Visuals.kt, MainActivity.kt (onSeek wiring only)
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none (pending seek flushed on drag end; boxes ticked on build only, behaviour needs tablet test)
