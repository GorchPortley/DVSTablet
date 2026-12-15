# T-071: Harmonic key matching in the library

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | S | sonnet | low | tab | — |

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
- [x] Parser covers the forms found in Adrian's library (sample `musical_key` values in a test).
- [ ] Load a track in 8A on a playing deck: 7A, 8A, 9A and 8B tracks are highlighted; `key:match` lists them.
- [x] Standard build passes; KeysTest passes.

## Hardware test (Adrian)
1. Play a track; the KEY column lights up compatible keys. Search `key:match`: only those.

## Implementation notes (2026-12-14, sonnet)
- Files changed: data/Keys.kt (new), KeysTest.kt (new), data/Library.kt (browse skips `key:` words), DjViewModel.kt (reference deck tracking + post-query filter), MainActivity.kt, ui/LibraryPane.kt.
- Build: BUILD SUCCESSFUL; tools/test.ps1 77 run, 0 failed.
- Deviations from the ticket: `key:` words are filtered in the ViewModel after the SQL query (they depend on the reference deck); the Library.kt change only makes browse() ignore them. Camelot/musical setting is toggled by tapping the KEY column header (stored under the raw pref key `library_key_camelot`) because SetupSheet.kt/Settings.kt are not in the file list. Reference deck = most recently started playing deck (vinyl: |pitch|>0.1; internal: playing flag). Smart-crate/export paths ignore `key:` words. Pitch shift uses whole semitones truncated (|pitch| >= ~6%). `key:match` with no deck playing lists nothing. Sample key spellings are those the importers/tags produce (rekordbox Am/F#m/Bb) plus Camelot/Open Key/long forms; not checked against Adrian's actual library.
