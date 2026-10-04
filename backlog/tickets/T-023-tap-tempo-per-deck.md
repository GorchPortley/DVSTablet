# T-023: Tap tempo state is shared between decks

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | low | no | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/MainActivity.kt`, `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`.

## Why
`tapBpm`, `tapCount`, `tapTimes` and `tapCommitJob` (`DjViewModel.kt:1043-1080`)
are single values for both decks. Tapping deck 1 shows the running estimate on
deck 2's TAP pill too; tapping deck 1 then deck 2 within 2.5 s merges both into
one measurement applied to deck 2, and deck 1's live preview grid is never
committed or reverted.

## What to change
1. Add `var tapDeck by mutableStateOf(-1)`. In `tapTempo(deckIndex)`, if
   `tapDeck` is another deck with a run in progress, finish that run first
   (commit if it has ≥ `tapMinimum` taps, otherwise revert, exactly as the
   existing commit/discard code does), then start fresh for `deckIndex`.
2. Pass `tapBpm`/`tapCount` to a `DeckPanel` only when `tapDeck == deck.index`
   (0 otherwise).

## Do NOT
- Change the averaging, window, reset or commit timings.

## Acceptance
- [ ] Tapping deck 1 never changes deck 2's TAP label.
- [ ] Standard build passes.
