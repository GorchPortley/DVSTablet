# T-060: rekordbox import reads comments, rating and colour into tags and energy

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | S | sonnet | low | tablet only | T-053, T-059 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/RekordboxPdb.kt`,
`app/src/main/java/com/turntablet/dvs/data/RekordboxImporter.kt`,
`app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/test/java/com/turntablet/dvs/data/RekordboxPdbTest.kt`,
`app/src/test/java/com/turntablet/dvs/data/RekordboxWriterTest.kt`.

## Why
Round trip: a stick exported by T-059 (or one prepared in rekordbox on a
computer, where comments and star ratings are easy to bulk-edit) should bring
its tags and energy back in. `RekordboxPdb.parse()` reads title, artist,
album, genre, key, BPM, duration, rate, path and analyze path, but not the
comment (`str(16)`), rating (byte `0x59`) or colour (byte `0x58`), and not the
label (`u4(row + 0x28)`, the label table).

## What to change
1. `PdbTrack` gains `comment: String`, `rating: Int`, `color: Int`, `label: String`.
   Read `str(16)`, `u1(row + 0x59)` (clamp 0..5), `u1(row + 0x58)` (0..8), and
   label names from the labels table the same way genres are read (check
   `rekordbox_pdb.ksy` / the writer's `idNameRow` for the row layout).
2. Importer (`RekordboxImporter`, where it builds `TrackEntry(...)`): set
   `label` on the entry. After `upsertTrack`:
   - energy: if the library's energy is 0 and rating > 0, `setEnergy(rating)`;
   - tags: take the `#words` out of the comment (ignore other text), union them
     with existing tags via `setTags`. If the comment has no `#words`, leave tags alone.
   - colour: ignore for now (crate colour is per crate, not per track).
3. Tests: extend the writer round-trip test so a written comment/rating/label
   reads back.

## Do NOT
- Overwrite a non-zero energy, or remove existing tags, on import.
- Put the raw comment text into tags.

## Acceptance
- [ ] Importing a T-059 stick into a fresh library restores tags and energy.
- [ ] A rekordbox-made stick with star ratings sets energy on unrated tracks only.
- [ ] Labels now show for rekordbox-imported tracks (BROWSE -> LABELS).
- [x] JVM tests pass; standard build passes.

## Hardware test (Adrian)
1. Export a tagged crate (T-059), clear app data, `+ REKORDBOX USB` the stick: crate, tags and energy back.

## Implementation notes (2026-11-30, Sonnet 5.5)
- Files changed: RekordboxPdb.kt (comment/rating/colour/label read), RekordboxImporter.kt (label on entry; energy/tags merge after upsert; hashTags), RekordboxWriterTest.kt (round-trip test).
- Build: BUILD SUCCESSFUL; tools/test.ps1: 70 run, 0 failed.
- Deviations from the ticket: Library.kt untouched (not needed). Label keeps the existing value when the stick has none. Energy/tags merge never overwrites non-zero energy or removes tags. Colour parsed but unused, as specified.
