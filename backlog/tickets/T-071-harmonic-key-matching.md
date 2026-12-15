# T-071: Harmonic key matching in the library

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | low | tab | — |

**Files you may touch:** new `app/src/main/java/com/turntablet/dvs/data/Keys.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/data/Library.kt` (search token only),
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring), new `app/src/test/java/com/turntablet/dvs/data/KeysTest.kt`.

## Why (Adrian, 2026-12-14)
"Add the key matching." Show which library tracks mix harmonically with what is playing.

## What to change
1. `Keys.kt`: parse `TrackEntry.musicalKey` in every form the library holds (Camelot `8A`/`08A`,
   Open Key `1m`/`1d`, musical `Am`, `A min`, `F#m`, `Gbm`, `A minor`, rekordbox/Serato
   spellings) to a Camelot number 1-12 + A/B. `compatible(a, b)`: same key, ±1 on the wheel,
   relative major/minor (same number, other letter). Optionally "energy boost" +2 marked as a
   weaker match. Unit-test the parser and the rule.
2. The KEY column shows Camelot (setting: Camelot / musical) and is tinted by match against the
   **reference deck**: the playing deck (if both play, the one with the higher channel... use the
   deck most recently started). Full match = accent colour, weaker = dim accent, none = normal.
3. Search token `key:match` (tracks compatible with the reference deck) and `key:8A`, combining
   with other words (T-053's word search).
4. Pitch-shifted decks: if the reference deck's pitch moves its key by a semitone or more
   (|pitch| >= ~6%), shift its Camelot key accordingly (7 steps per semitone), so the match follows
   what is audible. Key lock does not exist, so this is the true key.

## Acceptance
- [ ] Parser covers the forms found in Adrian's library (sample `musical_key` values in a test).
- [ ] Load a track in 8A on a playing deck: 7A, 8A, 9A and 8B tracks are highlighted; `key:match` lists them.
- [ ] Standard build passes; KeysTest passes.

## Hardware test (Adrian)
1. Play a track; the KEY column lights up compatible keys. Search `key:match`: only those.
