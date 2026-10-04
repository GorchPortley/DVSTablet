# T-019: The whole screen recomposes 30x/s; Setup re-queries USB/audio devices every frame

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | M | sonnet | low | tablet only | T-007 |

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
- [ ] `DjScreen`'s body no longer reads `vm.decks` directly.
- [ ] Device enumeration happens only on open/refresh.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. Play two decks: UI animation looks at least as smooth as before; buttons respond.
2. Open Setup while playing: the device list shows; Refresh updates it.
