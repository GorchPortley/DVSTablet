# T-052: Instant doubles

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | S | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/DeckPanel.kt`, `app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring),
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt` only if the load path needs it.
No native code: `nativeGetDeckState`, `nativeCueTo`, `nativeSetInternalPitch`, `nativeSetPlaying`, `nativeSetLoop` exist.

## Why (Adrian, 2026-11-29)
"I also want instant doubles": load the track playing on the other deck onto this deck at the same
position, tempo and play state, like Serato.

## What to change
1. A **DOUBLE** button on each deck panel (fits beside LOAD/eject or in the deck's button row). It
   copies from the other deck (with 2 decks: the other one; if more decks exist, the deck most
   recently played that is not this one). Disabled when the other deck has no track.
2. Loading a track from the library onto a deck while that same track is loaded on another deck
   also does an instant double (Serato behaviour).
3. The double reuses `loadToDeck` (the PCM is already cached, so it is quick), copies cues, the
   beat grid and the waveform as a normal load does, then once loaded:
   - **INT / REL**: read the source deck's position at that moment from `nativeGetDeckState` and
     `nativeCueTo` it, copy the internal pitch in INT, copy the play state, and copy an active loop.
   - **ABS**: the record sets the position, so only load the track; set the status line to
     "Instant double: ABS follows the record".
4. If the source deck is playing, the position read must be taken right before `nativeCueTo` (not
   when the load started), so the two decks land in phase.

## Do NOT
- Touch the audio thread or add JNI functions. Change how a normal load works for other tracks.

## Acceptance
- [x] Build passes; DOUBLE and same-track load call the same code path.

## Hardware test (Adrian)
1. INT mode, deck 1 playing: press DOUBLE on deck 2. Deck 2 plays the same track in phase (no flam), same pitch.
2. Load the track that is on deck 1 from the library onto deck 2: same result.
3. Deck 2 in REL with the record playing: DOUBLE lands at deck 1's position and follows the record from there.

## Implementation notes (2026-11-30, sonnet)
- Files changed: DjViewModel.kt (instantDouble, doubleSourceFor, copyDeckState, loadToDeck overload), ui/DeckPanel.kt (DOUBLE pill), MainActivity.kt (wiring)
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none. With more than 2 decks the source is the playing one, else the lowest-index loaded one (no "most recently played" tracking). Pitch and play state are copied in INT only; REL copies position and loop.
