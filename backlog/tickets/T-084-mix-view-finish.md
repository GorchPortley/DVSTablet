# T-084: Mix view finish: tab spacing, eject per deck, clip colour on the record meter

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | S | sonnet | low | tab | T-083 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`, `ui/RecordBar.kt`,
`MainActivity.kt` (wiring only), `DjViewModel.kt` (UI state only).

## Why (Adrian, 2026-12-15, after T-083)
1. "Add some extra padding around the buttons in each tab, they are too close to the tab selectors."
2. "Need an eject button on each deck somewhere to clear it out." (`DjViewModel.unload(deck)` exists.)
3. "A clip signal (colour change) on the record display meter."

## What to change
1. Tab content row: clear space between the tab bar and the controls (e.g. 8-12 dp top, same around
   the row) without changing T-083's rule that a block's height does not change between tabs (raise
   the fixed height if needed; the waveforms take what is left).
2. **EJECT** on each deck header, beside LOAD/DOUBLE: unloads the deck. Disabled with no track; while
   the deck is playing (INT play, or vinyl moving) it needs a long-press or a two-tap confirm so a set
   is never killed by one stray tap. Hot cues etc. are already saved per track.
3. Record meter (T-075 RecordBar): colour by level - normal (MeterOk), hot above about -6 dBFS
   (MeterHot), and **clip** at or above -0.1 dBFS (MeterClip, T-076 roles) with a ~1.5 s peak hold so a
   short clip is seen. Also a small "CLIP" latch that stays lit until tapped.

## Acceptance
- [ ] Visible gap between tab bar and controls on every tab; blocks do not jump between tabs.
- [ ] EJECT clears a deck; a playing deck needs the confirm.
- [ ] Record meter turns the clip colour and latches on a clipped peak.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Load a track, EJECT: the deck empties. On a playing deck one tap does nothing harmful; the confirm ejects.
2. Record with the gain too hot: the meter turns red and CLIP stays lit until tapped.

## Implementation notes (2026-12-15, Sonnet 5.5)
- Files changed: MainActivity.kt (BatteryMeter in top bar), ui/DeckPanel.kt (tab row 72 dp tall with 10 dp top / 6 dp bottom padding so controls stay 56 dp; EJECT pill in StackedHeader, two-tap "SURE?" for 3 s when INT is playing or a vinyl-mode deck has signal above -50 dB), ui/RecordBar.kt (meter MeterOk/MeterHot above -6 dBFS/MeterClip at -0.1 dBFS with 1.5 s peak hold; CLIP latch cleared by tap).
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none. "Vinyl moving" is approximated by signalDb > -50 in ABS/REL.

## Battery meter (added 2026-12-15)
Top bar, visible everywhere: percentage, a small battery glyph and a charging bolt when plugged in. Read from the sticky
ACTION_BATTERY_CHANGED broadcast (null-receiver registration for the initial value, then a receiver only while the activity is
started); no polling, nothing in the deck poll. Colour: TextDim normal, Warn under 20%, Danger under 10% when not charging.
Implemented as `BatteryMeter()` in ui/RecordBar.kt, placed in the top bar in MainActivity.kt (right of the REC area).
- [ ] The top bar shows the battery % with glyph in mix, library and settings; a bolt appears when charging.

Hardware test (Adrian): The top bar shows the battery % in mix, library and settings; plug in the charger: a bolt appears.
