# T-073: Slip mode

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | M | opus | medium | yes | T-067 |

**Files you may touch:** `app/src/main/cpp/player.h`, `app/src/main/cpp/player.cpp`,
`app/src/main/cpp/engine.cpp`, `app/src/main/cpp/jni_bridge.cpp` + `NativeEngine.kt` (grep first, rule 7),
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/Visuals.kt` (ghost playhead only).

## Why (Adrian, 2026-12-14)
"Slip mode too." While slip is on, the track keeps running underneath scratches, loops, hot cue
jumps and pauses; releasing returns to where it would have been.

## What to change
1. A **SLIP** pill per deck. While on, the player keeps a `slipPosition` that advances at the
   deck's nominal speed (INT: internal pitch; REL: the record's last steady speed, not scratch
   motion) from the moment a "slip event" starts.
2. Slip events: a loop (auto or manual), a hot cue press-and-hold (release returns), a scratch in
   REL (detected as a speed departure from nominal beyond a threshold or a direction change; it
   ends when speed is back near nominal for ~100 ms), and a pause in INT.
3. When the event ends, the play position jumps to `slipPosition` (a short crossfade of a few ms
   to avoid a click, reusing any existing fade helper).
4. ABS mode: slip does not apply (the record is the position); the pill is disabled there.
5. The scrolling waveform shows a faint ghost playhead at `slipPosition` while an event is active.
6. Real-time rules (CLAUDE.md 1): all state lives in the player, advanced in the render loop; no
   locks, allocation, logging. With SLIP off, behaviour is exactly as now. T-067 (cue zones) changes
   REL needle-drop handling in the same file: build on it, do not fight it.

## Acceptance
- [ ] INT, SLIP on: a 1-beat loop for 4 bars, released, resumes exactly 4 bars later in phase.
- [ ] REL, SLIP on: a scratch, released, picks up where the track would have been.
- [ ] SLIP off: unchanged. Standard build passes.

## Hardware test (Adrian)
1. INT, SLIP on, track in time with the other deck. Hold a 1-beat loop for 4 bars, release: still in time with the other deck.
2. REL, SLIP on: scratch for a bar, let go: the track carries on as if you never scratched.
