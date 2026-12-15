# T-065: Two-step grid: tap 1.1, then 2.1, to get tempo and grid

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | S | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring),
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt` only if the grid editor there needs the same.
Existing anchors: `setTrackBpm`, `nudgeGrid`, `nudgeGridBeats`, the `SET 1` pill (`onSetGridHere`) and
`TAP` in `DeckPanel.kt`.

## Why (Adrian, 2026-12-14)
"We need to add a two step process for gathering BPM: first you set 1.1, then you set 2.1 and it
gets the tempo and grid from that."

## What to change
1. A **GRID** two-step on each deck (reuse the SET 1 pill's slot or add one beside it):
   - Tap 1 (label "1.1"): stores the deck's current position as the first downbeat. The label
     becomes "2.1".
   - Tap 2 (label "2.1"): stores the second position. BPM = 240 / (t2 - t1) (one bar of 4 beats),
     firstBeat = t1. Save with the same code path as `setTrackBpm` + grid start (DB write off the
     main thread, deck and library entry updated in memory), and push to the engine with
     `nativeSetBeatGrid`.
   - Long-press "2.1" cycles the target bar: 2.1 -> 5.1 -> 9.1 -> 17.1 (4, 16, 32, 64 beats), for
     accuracy over a longer span; the formula uses beats = 4 x (bar - 1).
   - Cancel: tapping the button within 300 ms of nothing, or loading another track, or 60 s idle.
2. Works when the track has no BPM yet (unlike SET 1, which needs one).
3. Sanity: reject results outside 50-220 BPM with a status message instead of saving. Show the
   result in the status line ("Grid: 174.02 BPM from bars 1-5").
4. Optional snap: if within 0.05 of a whole BPM, round to it.

## Do NOT
- Remove SET 1, TAP, or the nudge buttons. Touch native code.

## Acceptance
- [ ] On a track with no grid, 1.1 then 2.1 produces a grid whose lines sit on the beats.
- [ ] 1.1 then 9.1 gives a more precise BPM than 2.1 on the same track.
- [x] Standard build passes.

## Hardware test (Adrian)
1. INT mode on a track with no BPM: tap GRID on the first downbeat, then on the next bar's downbeat. The BPM appears and the grid lines sit on the kicks.
2. Repeat with long-press to 9.1: BPM matches the true tempo to two decimals.

## Implementation notes (2026-12-14, Sonnet 5.5)
- Files changed: DjViewModel.kt (gridTap, cycleGridBar, gridMarks/gridBars), DeckPanel.kt (GridPill + params), MainActivity.kt (wiring).
- Build: BUILD SUCCESSFUL; tools/test.ps1 70 passed.
- Deviations from the ticket: new GRID pill beside SET 1 (SET 1 kept). "Cancel within 300 ms" interpreted as a second tap <300 ms after tap 1 cancels; track change also cancels (label resets and mark ignored), 60 s idle clears. Saves via applyGrid (same path as nudges/TAP). Whole-BPM snap within 0.05 applied. LibraryPane not touched.
