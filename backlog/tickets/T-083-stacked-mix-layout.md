# T-083: Stacked mix layout with tabbed deck controls (DVS modes)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | M | opus | low | tab | T-078 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt` (may split into `ui/deck/*.kt`),
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (mix layout only), `ui/Visuals.kt` (sizes only),
`DjViewModel.kt` (UI state only), `data/Settings.kt`.

## Why (Adrian, 2026-12-15)
"I don't like the way the mix looks, it's too cramped." Keep T-078's current side-by-side layout for the
**internal mixer** mode. For the other (DVS / external mixer) modes, stack everything vertically:

```
 [ Deck 1 controls  (tabs) ]   d1c
 [ Deck 1 overview         ]   d1p
 [ Deck 1 scrolling wave   ]   d1w
 [ Deck 2 scrolling wave   ]   d2w
 [ Deck 2 overview         ]   d2p
 [ Deck 2 controls  (tabs) ]   d2c
```
The two scrolling waveforms meet in the middle (easy beat matching), each framed by its own overview,
then its controls. Full screen width for every row.

## What to change
1. **Mode switch:** internal mixer on -> T-078 layout unchanged. Otherwise -> the stack above.
2. **Deck control block** (one per deck, mirrored order: deck 1's tabs sit above its header? No: keep
   the header row nearest the waveforms so track info is next to its waveform):
   - Header row, always visible: deck number/colour, title - artist, time elapsed/remaining, BPM and
     pitch, key chip, mode ABS/REL/INT, status (ZONES, signal), scope, LOAD / DOUBLE.
   - **Tabs** (performance first, default): **CUES** (8 hot cue pads + Q/SLIP), **LOOP** (auto sizes,
     IN/OUT, beat jump), **TEMPO** (PLAY, pitch steps, MT, RECUE), **GRID** (SET 1, 1.1/2.1, TAP).
     T-082 will add a **MEMORY** tab: leave the tab list easy to extend.
   - The tab switcher must be **obviously different from the buttons**: e.g. a full-width segmented bar
     or underlined tabs, taller text, its own background; the **active tab strongly marked** (filled with
     the deck colour, bold), inactive tabs clearly tabs, not buttons. Remember the open tab per deck.
3. Sizes: scrolling waveforms as tall as the remaining space allows (equal for both decks); overviews
   ~40 dp; control blocks only as tall as their tallest tab (no jumping height when switching tabs).
4. Keep every control reachable (list old -> new place in the ticket notes), every action unchanged,
   T-076 palette roles only, >= 44 dp performance targets, T-019/T-078 recomposition discipline.
5. More than 2 decks (if the deck count allows 4): fall back to the T-078 layout.

## Acceptance
- [ ] DVS mode shows d1c, d1p, d1w, d2w, d2p, d2c top to bottom; internal mixer mode unchanged.
- [ ] Tabs are unmistakable; the active tab stands out; switching does not resize the block.
- [ ] Every control reachable. Both themes. Standard build passes.

## Hardware test (Adrian)
1. DVS mode: deck 1 controls on top, waveforms meeting in the middle, deck 2 controls at the bottom; nothing cramped.
2. Switch tabs on both decks while playing: obvious which tab is open; nothing jumps.
3. Internal mixer mode: the previous layout.
