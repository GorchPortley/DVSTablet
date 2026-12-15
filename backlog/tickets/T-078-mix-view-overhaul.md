# T-078: Mix view overhaul - grouped deck controls, bigger waveforms

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | L | opus | medium | yes | T-076 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`, `ui/MixerPanel.kt`,
`ui/RecordBar.kt`, `ui/Visuals.kt` (layout sizes only), `app/src/main/java/com/turntablet/dvs/MainActivity.kt`
(top bar + mix layout), `app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (UI state only), `data/Settings.kt`.

## Why (Adrian, 2026-12-14)
"An overhaul of the ... mix views to be more intuitive and clean." Each deck panel now carries
~40 pills added ticket by ticket (ABS/REL/INT, RECUE, SET 1, 1.1/2.1, TAP, Q, SLIP, MT, DOUBLE,
±0.1%, LOOP IN/OUT, auto-loops, beat jump, 8 cues, ZONES badge...).

## What to change (keep every control reachable)
1. **Waveforms first:** the scrolling waveforms get more height; the overview stays full width.
2. **Deck panel in clear groups**, each with a small label:
   - Header: track title/artist, BPM, key (T-071), time elapsed/remaining, mode ABS/REL/INT.
   - Performance (always visible): 8 hot cues (T-063 colours), loop (auto sizes + IN/OUT), beat jump.
   - Toggles row: Q, SLIP, MT (long-press quality), DOUBLE, ±0.1% pitch with readout.
   - **Grid** tools (SET 1, 1.1/2.1, TAP, nudges) behind a GRID button that opens a small panel;
     they are set-up tools, not performance ones.
3. **Top bar:** app name, device status (connected / NO AUDIO DEVICE as a chip), zoom, REC
   (T-075), MIX/LIBRARY switch, Setup gear. Consistent heights.
4. Internal mixer view (T-041) aligned to the same grid and palette.
5. Touch targets >= 44 dp for performance controls; spacing on a 4/8 dp grid; T-076 roles only.
6. Performance: no extra recompositions per frame (the waveform/playhead path stays as is; check
   that the new layout does not read fast-changing state in big composables - see T-019 notes).

## Do NOT
- Change engine behaviour or any control's action. Touch the audio path.

## Acceptance
- [ ] Every deck control from before is reachable (list old -> new place in the ticket notes).
- [ ] Waveforms are taller; performance controls are one tap; grid tools are one tap away.
- [ ] Both themes. Standard build passes.

## Hardware test (Adrian)
1. Play a set for 15 minutes using cues, loops, Q/SLIP/MT: everything is where you expect, nothing laggy.
