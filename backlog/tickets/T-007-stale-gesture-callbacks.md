# T-007: Hold-to-clear cue and tap-to-seek use stale callbacks

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P1 | XS | sonnet | low | no | W-01 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`, `app/src/main/java/com/turntablet/dvs/ui/Visuals.kt`, `app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`.

## Why
- Cue buttons: `Modifier.pointerInputCue(index, onTap, onLongPress)` uses
  `pointerInput(index)` (`DeckPanel.kt:409-418`). The gesture coroutine starts
  once and keeps the `onLongPress` lambda from the **first** composition.
  MainActivity's lambda (`MainActivity.kt:258`) decides set-vs-clear from
  `deck.cues` captured in that lambda — i.e. the cues as they were when the
  button first appeared (usually none). Result: long-press keeps *setting*
  and never *clears*, contrary to README ("long press again to clear").
- Overview seek: `.pointerInput(deck.duration, onSeek)` (`Visuals.kt:167`).
  `onSeek` is a new lambda every 33 ms poll, so the gesture detector restarts
  constantly during playback and taps that span a restart are dropped.

## What to change
1. In the composable that applies `pointerInputCue` (`DeckPanel.kt:~378`):
   ```kotlin
   val tap by rememberUpdatedState(onTap)
   val long by rememberUpdatedState(onLongPress)
   ...
   .pointerInputCue(index, { tap(it) }, { long(it) })
   ```
   (import `androidx.compose.runtime.rememberUpdatedState` and `getValue`).
2. In `Visuals.kt:~167`: `val seek by rememberUpdatedState(onSeek)`, key the
   modifier as `.pointerInput(deck.duration, onSeek != null)`, and call
   `seek?.invoke(...)` inside.
3. Check the other `pointerInput` uses (`Visuals.kt:282`, `LibraryPane.kt:481`):
   if the lambda they call is a method reference or otherwise stable, leave
   them; if it captures per-frame state, apply the same pattern.

## Do NOT
- Change what the callbacks do.

## Acceptance
- [x] No `pointerInput` is keyed on a lambda.
- [x] Gesture handlers call the latest callback via `rememberUpdatedState`.
- [x] Standard build passes.

## Hardware test (Adrian, on the tablet)
1. Load a track; hold cue 1 → set. Hold cue 1 again → cleared.
2. Deck playing: tap different points of the overview 10 times — every tap seeks.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `DeckPanel.kt` (CueButton: `rememberUpdatedState` for onTap/onLongPress + imports), `Visuals.kt` (OverviewWaveform: `rememberUpdatedState(onSeek)`, key `onSeek != null`, `seek?.invoke` + imports).
- Step 3 check: `Visuals.kt` GridPreview `pointerInput(duration)` calls `onAnchor` = `vm::movePreviewAnchor`, and `LibraryPane.kt` PreviewBar `pointerInput(duration)` calls `onSeek` = `vm::seekPreview`; both are method references on the view model (stable), so left unchanged. `LibraryPane.kt` not touched.
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
