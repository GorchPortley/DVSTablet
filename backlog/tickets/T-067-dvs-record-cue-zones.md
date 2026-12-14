# T-067: Needle-drop cue zones on the control record (REL mode)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | M | opus | medium | yes | — |

**Files you may touch:** `app/src/main/cpp/player.h`, `app/src/main/cpp/player.cpp`,
`app/src/main/cpp/engine.cpp`, `app/src/main/cpp/jni_bridge.cpp` + `NativeEngine.kt` (one setter at
most; grep first, CLAUDE.md rule 7), `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/SetupSheet.kt`, `app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`,
`app/src/main/java/com/turntablet/dvs/data/Settings.kt`, `README.md` (document the feature).

## Why (Adrian, 2026-12-14)
"Can we look at adding the special features of the DVS records themselves, like I believe
rekordbox/Serato allows you to use the 'tracks' on the DVS record to start at a specified hotcue
(in relative mode)."

rekordbox DJ's DVS has a hot-cue mode for control vinyl: the record surface is split into zones,
and dropping the needle into zone N jumps the track to hot cue N, then playback continues relative
from there. First check what Serato and rekordbox actually do (their manuals; anything in
`reference/`, see `reference/INDEX.md`), note it in the README, and match the closest behaviour that
fits this engine. If the research shows a different, better-established mapping, follow it and say so.

## What to change
1. A per-app setting **Cue zones (REL)**: Off (default) / On. With it on, in REL mode only:
   the first 8 minutes of timecode are 8 one-minute zones (Serato side A has a minute marker every
   minute, so the zones line up with the printed markers). Make the zone length and count named
   constants.
2. A **needle drop** is a jump in timecode position greater than ~2 s that is not explained by
   speed (the player already detects needle drops for ABS/REL re-sync: reuse that, do not add a
   second detector). When a needle drop lands in zone N and hot cue N is set, the relative offset
   is changed so the track position equals cue N at that instant. An unset cue does nothing
   (normal REL behaviour). Ordinary playing, scratching and back-cueing within a zone never
   trigger it.
3. The deck panel shows a small "ZONES" badge on decks where it is active, and the status line
   reports "Zone 3 -> cue 3" on a jump (via the existing deck-state poll, no logging on the audio
   path).
4. All of this runs where needle drops are already handled. CLAUDE.md hard rule 1: no locks the UI
   can hold, no allocation, logging, I/O or JNI on the USB thread / AAudio callback; the setting
   reaches the engine as an atomic. Rule 5: do not touch caiaq output scheduling.

## Do NOT
- Change ABS or INT behaviour, or REL behaviour with the setting off.

## Acceptance
- [ ] Setting off: REL behaves exactly as before.
- [ ] Setting on: needle drop into minute 3 jumps to hot cue 3; scratching within a zone never jumps.
- [ ] README documents the zones and where they sit on the record.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. Setup: Cue zones ON. Deck in REL, track with cues 1-4 set.
2. Drop the needle just after the 2-minute marker: the track jumps to cue 3 and plays from there. Scratch and back-cue: no jumps.
3. Drop into a zone whose cue is empty: plays on from where it was, as normal REL.
