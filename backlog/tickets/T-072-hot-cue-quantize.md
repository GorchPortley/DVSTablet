# T-072: Quantize for hot cues (set and trigger on the beat grid)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | M | opus | medium | yes | — |

**Files you may touch:** `app/src/main/cpp/player.h`, `app/src/main/cpp/player.cpp`,
`app/src/main/cpp/engine.cpp`, `app/src/main/cpp/jni_bridge.cpp` + `NativeEngine.kt` (grep first, rule 7),
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (`setCue`, `jumpToCue`),
`app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`, `app/src/main/java/com/turntablet/dvs/data/Settings.kt`.

## Why (Adrian, 2026-12-14)
"Hot cue quantize." Serato/rekordbox quantize: cues snap to the grid, and triggering a cue while
playing waits for the beat so the jump stays in phase.

## What to change
1. A **Q** toggle (global, saved in Settings; per-deck pill or one in the top bar). Off by default.
2. **Set**: with Q on and the track gridded, a new hot cue is placed on the nearest beat
   (firstBeat + n * 60/bpm) instead of the raw position. Saved like any cue.
3. **Trigger** while playing in INT or REL: the jump is scheduled for the next beat boundary of the
   current position (within the same render block math, sample-accurate), landing on the cue at the
   same phase. When stopped, or in ABS mode (the record decides the position), jump immediately as now.
4. Loops (auto-loop, T-049 manual IN/OUT) snap IN/OUT to the grid when Q is on.
5. Real-time rules (CLAUDE.md 1): the pending jump is a plain field set from the UI through an
   atomic / the existing command path, consumed in the render loop; no locks, allocation, logging.
   With Q off, behaviour is exactly as now.

## Acceptance
- [ ] Q on: a cue set off-beat lands on the nearest beat line on the waveform (T-063 flags).
- [ ] Q on, INT playing: triggering a cue jumps on the next beat with no phase slip against the other deck.
- [ ] Q off: unchanged (needs hardware). Standard build passes (BUILD SUCCESSFUL).

## Hardware test (Adrian)
1. Q on, both decks synced by ear in INT/REL. Hammer hot cue 1 on one deck in time: it never drifts off the beat.
2. Set a cue slightly late: the flag snaps onto the beat line.

## Implementation notes (2026-12-14, claude-opus-5-5)
- Files changed: player.h/.cpp (pure `snapToBeat`/`nextBeatBoundary`; `quantize_` + atomic `pendingCue_`;
  collect() splits the block at the next beat and lands at cue + overshoot), jni_bridge.cpp +
  NativeEngine.kt (`nativeSetQuantize`, grepped first), DjViewModel.kt (`quantize`/`enableQuantize`,
  snapped `setCue`, manual loop IN/OUT), DeckPanel.kt (Q pill on the CUES header, app-wide),
  Settings.kt (`QUANTIZE`), new host test app/src/test/cpp/quantize_test.cpp (passes).
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: engine.cpp not needed. Auto-loops were already grid-snapped natively
  regardless of Q, so left as is. A pending jump fires immediately if the deck stops, leaves REL/INT
  or loses its grid before the beat; any other seek cancels it. DeckPanel reads the VM via
  `viewModel()` (as SetupSheet does) so MainActivity.kt was not touched. New test file added at the
  coordinator's request.
