# T-078: Mix view overhaul - grouped deck controls, bigger waveforms

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | L | opus | medium | yes | T-076 |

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
- [x] Every deck control from before is reachable (list old -> new place in the ticket notes).
- [ ] Waveforms are taller; performance controls are one tap; grid tools are one tap away.
- [ ] Both themes. Standard build passes.

## Hardware test (Adrian)
1. Play a set for 15 minutes using cues, loops, Q/SLIP/MT: everything is where you expect, nothing laggy.

## Design (2026-12-14, before coding)
Screen budget assumes the worst case, ~1280x800 dp, with the internal mixer
(each deck panel ~450 dp wide). Rows are 44 dp (cue pads 52 dp), 4 dp between
rows, 8 dp panel padding, a 40 dp label column on the left of every group.
```
TOP BAR (40 dp chips): TURNTABLET [device chip] [MIX|LIBRARY] ...... [REC] [4s|8s|16s|32s] [SETUP]
WAVEFORMS: deck 1 scrolling (all spare height) / overview 32 dp; deck 2 the same
DECK PANEL
 +--------------------------------------------------------------+-------+
 | [1] Title                                    [DOUBLE] [LOAD]  | scope |
 |     Artist                                                    |  88dp |
 | 1:23  -3:40   124.0 BPM +1.2%   [8A]   TRACKING -12 dB ZONES  |       |
 +--------------------------------------------------------------+-------+
 DECK  [ABS][REL][INT][RECUE]  [Q][SLIP][MT]  [GRID]  -> GRID opens a small
                                       panel above it: [SET 1][1.1][TAP][DONE]
 CUES  [ 1 ][ 2 ][ 3 ][ 4 ][ 5 ][ 6 ][ 7 ][ 8 ]   one row, 52 dp, T-063 colours
 LOOP  [1][2][4][8][16][OFF][IN][OUT]
 JUMP  [-16][-8][-4][-1][+1][+4][+8][+16]
 TEMPO [PLAY][-4][-1][-.1][+0.0% reset][+.1][+1][+4]     (INT only)
```
Old -> new placement of every deck control:
- Title/artist, deck badge: title row (unchanged) -> header line 1.
- DOUBLE, LOAD: top right of title row -> top right of header (same place, 44 dp).
- Elapsed / remaining time: big readout block -> header line 2, left.
- BPM + pitch %: right readout block -> header line 2, after the time.
- Key (T-071): not shown before -> header line 2 chip (Camelot or musical per library setting).
- Signal status + ZONES badge: own line -> header line 2, right.
- Timecode scope: 76 dp beside readouts -> 88 dp square at the header's right edge.
- Load progress bar: under status -> bottom of the header.
- ABS / REL / INT, RECUE: vinyl-mode row -> DECK row, left.
- SET 1, 1.1/2.1 (tap / long press), TAP tempo: vinyl-mode row -> GRID panel (DECK row, GRID button).
- SLIP, MT (long press = quality), Q: CUES header line -> DECK row, middle.
- 8 hot cues: two rows of four, 42 dp -> one row of eight, 52 dp, coloured per cue.
- PLAY/PAUSE, -4 -1 -.1 +.1 +1 +4: transport row -> TEMPO row.
- RESET + INT pitch readout: transport row (two cells) -> one TEMPO cell showing the
  readout; tapping it resets (same onPitch(0.0)).
- Auto loop 1/2/4/8/16, OFF, IN, OUT: LOOP row -> LOOP row (label on the left).
- Beat jump -16..+16: JUMP row -> JUMP row (label on the left; "rel / int only" note
  kept as a dimmed label when unusable).
Coordinator notes addressed: cue pads are 52 dp so "hold to set" is not clipped; the
1.1 pill is highlighted only while tap 1 is armed and is disabled with no track loaded.

## Implementation notes (2026-12-14, opus)
- Files changed: ui/DeckPanel.kt (new layout, slow/fast state split, GRID popup, coloured
  52 dp cue pads), MainActivity.kt (top bar with 36 dp chips + ZOOM label, DeckPanelFor passes
  a `() -> DeckUi` and derived canDouble/gridLabel, overview 32 dp), ui/MixerPanel.kt
  (8 dp radius/padding/gaps, 44 dp chips and crossfader).
- Recomposition: DeckPanel now reads the deck only through `derivedStateOf` over a slow
  data class (mode, cues, loop, track...) and in small children (time, BPM, status, scope,
  load bar), so the 30 Hz poll no longer recomposes the panel body or DeckPanelFor.
  Waveform/playhead path (Visuals.kt) untouched.
- Build: BUILD SUCCESSFUL; tools/test.ps1: 77 run, 0 failed.
- Deviations from the ticket: Q/SLIP/MT share the DECK row with ABS/REL/INT/RECUE/GRID
  (width, not a row of 3); the ±0.1% steps sit in the TEMPO row with PLAY and the coarse
  steps, and RESET is the readout cell. Grid "nudges" do not exist on the deck panel, so the
  GRID panel holds SET 1, 1.1/2.1 and TAP. DjViewModel.kt, RecordBar.kt, Visuals.kt and
  Settings.kt not touched. T-076 was NEEDS-HW-TEST, not DONE, when this started (coordinator
  said to build on it). Not checked on a device in either theme (colours are T-076 roles only).
