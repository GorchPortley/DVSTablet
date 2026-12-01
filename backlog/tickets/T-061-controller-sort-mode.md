# T-061: Drive sort mode from the controller

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | M | sonnet | low | yes | T-058 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/control/Mappings.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/SortScreen.kt`.

## Why
Sorting is hours of listening; hands on the controller beat reaching for the
tablet. The mappings already send pads, browse and load (`Act.HOTCUE`,
`Act.HOTCUE_CLEAR`, `Act.BROWSE`, `Act.BROWSE_PRESS`, `Act.LOAD`, `Act.PLAY`,
`Act.JOG` in `ControllerMap.kt`; e.g. `ddj-flx4.json` maps `97 00`.. to deck 0
hotcue pads). Two decks x 8 pads = 16 buttons, enough for one per mood crate.

## What to change
In the `DeckControls` implementation in `Mappings.kt` (the class whose methods
call `vm.togglePlay(deck)`, `vm.recue(deck)`...), when `vm.sortMode` is true,
route these instead of their deck actions:

| Control | Sort mode action |
|---|---|
| hotcue deck 0 pads 1-8 | toggle crate button 1-8 (grid order on screen) |
| hotcue deck 1 pads 1-8 | toggle crate button 9-16 |
| hotcue_clear (shift+pad) deck 0 pads 1-5 | energy 1-5 |
| browse (encoder) | previous / next track in the queue |
| browse_press | NEXT |
| load deck 0 / deck 1 | BACK / NEXT |
| play deck 0 | preview play/pause |
| jog deck 0 | scrub the preview (seek by a small fraction per tick) |
| cue deck 0 | UNDO |

Everything else (mixer, pitch, deck 1 play...) behaves as normal. On screen,
label crate buttons `A1`..`A8`, `B1`..`B8` in a small corner badge so the pad
mapping is visible. More than 16 crates: the first 16 in grid order get pads.

## Do NOT
- Change any mapping JSON or the MIDI parsing.
- Affect behaviour when sort mode is off.

## Acceptance
- [ ] With sort mode open, pads file/unfile to the matching crate button, shift+pads set energy, browse moves through the queue.
- [ ] Closing sort mode returns every control to its deck function.
- [x] Standard build passes; existing `ControllerTest` passes.

## Hardware test (Adrian)
1. Open SORT. Press deck 1 pad 1: button A1 lights and the queue advances. Shift+pad 4: energy 4.
2. Turn browse: tracks change. DONE, then pad 1 is a hot cue again.

## Implementation notes (2026-11-30, Sonnet 5.5)
- Files changed: `control/Mappings.kt` (sort-mode routing in `ViewModelControls`), `DjViewModel.kt` (`sortGridGroups`, `sortPadCrate`, `sortStep`, `sortScrub`), `ui/SortScreen.kt` (A1..B8 pad badges; grid order shared with the VM).
- Build: BUILD SUCCESSFUL; tools/test.ps1 70 run, 0 failed.
- Deviations from the ticket: none. Deck 0 shift+pads 6-8 and all deck 1 shift+pads keep normal clear-cue behaviour. No JNI added; controller calls are main-thread.
