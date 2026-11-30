# T-048: Waveforms pulse light and dark (regression) + smoother playhead

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | S | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/Visuals.kt`.

## Why
Adrian (2026-11-29): "the waveform drawings now oscillate light and dark." This appeared after
T-020 (overview drawn once into a cached `ImageBitmap` via `drawWithCache`; scrolling waveform
columns on an absolute-time grid taking the per-band max) - check that change first. Likely
suspects: colour/alpha derived from a per-frame normalisation that changes as columns enter and
leave; the cached overview bitmap redrawn with alpha on top of itself; shading drawn twice; or the
column grid's phase jumping between frames so brightness alternates.

Also from the inbox: the scrolling waveform moves in 33 ms steps on a 60 Hz display (judder).
Interpolate the playhead between polls using the frame clock (`withFrameNanos`) and the deck's
current speed, snapping back to the polled position each update.

## What to change
1. Reproduce by reading the code paths; find the cause; fix it so brightness is stable for a
   steadily playing deck at every zoom. Keep T-020's performance gains (no per-frame full redraw of
   the overview) and T-038's drag gestures.
2. The playhead interpolation above.

## Acceptance
- [x] Cause identified in the notes; standard build passes.

## Hardware test (Adrian)
1. Play a deck at 4 s, 8 s and 32 s zoom: no pulsing brightness on either waveform; scrolling looks smooth.
2. Dragging the waveforms still works.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Cause: T-020 put scrolling columns on an absolute-time grid with fractional x (phase moves with position). Each column is a 2 px anti-aliased line spaced exactly 2 px apart; at a fractional phase every line leaks coverage into its neighbours and the alpha-blended overlap is dimmer (0.5 over 0.5 gives 0.75) than at integer phase (full). As the track scrolls the phase sweeps 0..1 px, so the whole body pulses. Before T-020 x was always a whole multiple of the step. Fix: round column x to whole pixels.
- Playhead: drawn position is extrapolated per frame (withFrameNanos) from the velocity observed between polls (EMA, jumps over 6x ignored, zeroed after 100 ms without a new poll, extrapolation capped at 80 ms), snapping to the polled value on each poll.
- Files changed: Visuals.kt
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: velocity estimated from successive polled positions instead of the deck speed field, as DeckUi.pitch semantics differ by mode.
