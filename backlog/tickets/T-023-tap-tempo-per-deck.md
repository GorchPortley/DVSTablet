# T-023: Tap tempo state is shared between decks

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | S | sonnet | low | no | W-01 |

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
- [x] Tapping deck 1 never changes deck 2's TAP label.
- [x] Standard build passes.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `DjViewModel.kt` (`tapDeck` state; `tapTempo` finishes the other deck's run via `commitTap` before starting; `commitTap` resets `tapDeck`), `MainActivity.kt` (tap label values passed only to the deck that owns the run). `DeckPanel.kt` untouched.
- Build: BUILD SUCCESSFUL; `tools/test.ps1`: 29 run, 0 failed.
- Deviations from the ticket: none (ticket's line numbers had drifted, anchors still matched).
