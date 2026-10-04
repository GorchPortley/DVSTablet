# T-019: The whole screen recomposes 30x/s; Setup re-queries USB/audio devices every frame

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | M | sonnet | low | tablet only | T-007 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/MainActivity.kt`, `app/src/main/java/com/turntablet/dvs/ui/SetupSheet.kt`, `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`.

## Why
The 33 ms poll replaces `vm.decks` every tick and `DjScreen` reads it in its
own body, so the top-level screen and everything passed fresh lambdas
recompose at 30 Hz on a budget GPU/CPU:
- Lambdas passed to `DeckPanel` capture the whole `deck` object, so they are
  new every tick and ~35 pills/cue buttons per deck recompose every frame.
- While Setup is open, the device lists it shows (USB device list, Android
  audio outputs/inputs) are computed during composition — binder IPC to
  UsbManager/AudioManager 30 times a second on the main thread.

## What to change
1. In `MainActivity`, lambdas passed to `DeckPanel` capture `deck.index` (an
   `Int`) rather than `deck`; anything that needs current deck state reads
   `vm.decks[index]` at call time.
2. In `SetupSheet` (or where its arguments are built), compute the device
   lists in `remember { mutableStateOf(...) }`, refreshed when the sheet opens
   and when its Refresh action runs — not on every recomposition.
3. Move reads of the per-frame deck list as far down as possible: pass
   `vm.decks[i]` into each `DeckPanel` from a small child composable instead of
   reading `vm.decks` in `DjScreen`'s top-level body.

## Do NOT
- Change the 33 ms poll interval or what is displayed.
- Introduce new state holders or architecture.

## Acceptance
- [x] `DjScreen`'s body no longer reads `vm.decks` directly.
- [x] Device enumeration happens only on open/refresh.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Play two decks: UI animation looks at least as smooth as before; buttons respond.
2. Open Setup while playing: the device list shows; Refresh updates it.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `app/src/main/java/com/turntablet/dvs/MainActivity.kt` only (SetupSheet.kt and DeckPanel.kt needed no change: with strong skipping, DeckPanel's pills/cue buttons are skipped once the lambdas passed in are stable).
- DjScreen's body no longer reads `vm.decks`. Per-deck reads moved into new private `DeckWaveforms(vm, index, zoomSeconds)` and `DeckPanelFor(vm, index)`; `NowPlayingStrip` now takes the view model and reads `vm.decks` itself. The DeckPanel callbacks capture only `vm` and `index`; `onCueLongPress` reads `vm.decks[index].cues` at call time. `tapBpm`/`tapCount` (T-023 `tapDeck`) are now read in `DeckPanelFor`.
- Setup device lists (`niDevices`, `outputs`, `inputs`) are `remember`ed inside the `if (showSetup)` block (so refreshed on open) and re-queried in `onRefresh`.
- Build: BUILD SUCCESSFUL; `tools/test.ps1`: 29 run, 0 failed.
- On-device (tablet on USB, no Audio 8): installed, MIX view renders, LOAD pill loads a track to deck 1, Setup lists appear on open and after REFRESH, no crash. gfxinfo A/B was not meaningful: without the Audio 8 (or an audio device) the decks never advance, so nothing recomposes at 30 Hz to measure; real smoothness is left to the hardware test.
- Deviations from the ticket: none.
