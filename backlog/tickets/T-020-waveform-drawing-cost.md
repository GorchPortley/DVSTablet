# T-020: Overview waveform is recomputed every frame; scrolling waveform shimmers

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | M | sonnet | low | tablet only | T-019 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/Visuals.kt`.

## Why
- `OverviewWaveform` loops over every waveform bucket (~60 000 for a 6-minute
  track) for every frame, per deck, although only the playhead moves.
- `ScrollingWaveform` draws ~950 columns per frame and picks **one** bucket per
  column. At wide zooms a column spans several buckets, so transients flicker
  as the playhead moves (the overview already takes the max over the range).

## What to change
1. `OverviewWaveform`: draw the static waveform with `Modifier.drawWithCache`
   keyed on the waveform and size (build a `Path` or `ImageBitmap` once in the
   cache block); draw the played-region shade, playhead, halo and wedges in
   `onDrawWithContent`/`onDrawBehind` each frame.
2. `ScrollingWaveform`: for each column take the max (per band) over all buckets
   the column covers; anchor the column→bucket mapping to absolute track time
   (floor to a column-duration grid) so the mapping does not shift sub-column each frame.

## Do NOT
- Change colours, zoom levels or layout.

## Acceptance
- [x] The overview's bucket loop runs only when the waveform or size changes.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Play a deck at the widest zoom: transients no longer flicker; playhead still easy to find.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: app/src/main/java/com/turntablet/dvs/ui/Visuals.kt
- Overview: static waveform rendered once into an ImageBitmap inside `drawWithCache` (reads only the waveform state); per frame draws bitmap + shade/playhead/halo/wedges. T-038 gestures untouched.
- Scrolling: columns on an absolute-time grid, max per band over all covered buckets.
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none (ImageBitmap chosen over Path since colours vary per column)
