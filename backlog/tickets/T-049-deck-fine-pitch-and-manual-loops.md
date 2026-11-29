# T-049: Per-deck ±0.1% speed buttons and manual loop IN/OUT

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | S | sonnet | medium | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`,
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring), `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/NativeEngine.kt` / `app/src/main/cpp/jni_bridge.cpp` only if a binding is missing
(grep first - CLAUDE.md rule 7; `nativeSetLoop`, `nativeSetInternalPitch` already exist).

## Why (Adrian, 2026-11-29)
1. "A 0.1% speed modifier available on the mix view for each deck."
2. "Loop in/out buttons for each deck so it's not locked to grid all the time (for custom loops)."

## What to change
1. **-0.1% / +0.1%** buttons on each deck panel, beside the existing pitch readout, plus a small
   reset (tap the readout or a "0" button). They change the deck's internal pitch by 0.001 per tap
   (hold to repeat after ~400 ms). In INT mode this is the playback speed. In ABS/REL the record sets
   the speed, so either apply it as a fine offset on top if the engine already supports one (check
   `Player`), or show the buttons disabled with "INT only" like beat jump does - do not add native
   code for this. The readout shows the value to one decimal (e.g. "+0.3%").
2. **LOOP IN / LOOP OUT** buttons on each deck: IN stores the current position; OUT sets the loop
   from IN to the current position with `nativeSetLoop` (no grid snap) and enables it. A loop
   shorter than ~20 ms is ignored. Pressing OUT again while looping exits the loop (same as the
   existing exit). Show the loop region on the waveform the same way auto-loops show.
3. Keep the existing grid auto-loop buttons as they are.

## Do NOT
- Change the audio thread. Remove or move existing controls beyond what fits.

## Acceptance
- [ ] Buttons work; layout fits both decks at 1920x1200 without overlap; standard build passes.

## Hardware test (Adrian)
1. INT mode: +0.1% three times -> readout +0.3%, BPM readout rises accordingly; reset returns to 0.
2. LOOP IN on a vocal, LOOP OUT half a beat off-grid: the loop plays exactly between the two points; OUT again exits.
