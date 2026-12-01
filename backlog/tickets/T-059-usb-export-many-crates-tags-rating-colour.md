# T-059: USB export - many crates in a folder tree, with tags, energy and colours; re-export to the same stick

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | M | sonnet | medium | yes | T-053, T-057 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/RekordboxExport.kt`,
`app/src/main/java/com/turntablet/dvs/data/RekordboxPdbWriter.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`,
`app/src/test/java/com/turntablet/dvs/data/RekordboxExportTest.kt`,
`app/src/test/java/com/turntablet/dvs/data/RekordboxWriterTest.kt`,
`README.md` ("Exporting to a stick").

## Why
After sorting, Adrian wants the whole crate system on a stick for CDJs. The
T-036 export can't do that yet:
- **One crate per stick.** `RekordboxExport.export()` takes one
  `playlistName` and writes
  `listOf(RekordboxPdbWriter.Playlist(1, playlistName..., playlist))`;
  `DjViewModel.exportRekordbox(context, treeUri, crate)` passes one crate.
- **No re-export.** `if (stick.exists(RekordboxPdb.DB_PATH)) return Result(error = "stick already has a rekordbox library")`,
  so adding next week's sorting means wiping the stick and copying every file again.
- **Tags, energy and colour are dropped.** `trackRow()` writes
  `r.put(0x58, 0) // colour`, `r.put(0x59, 0) // rating`, and leaves string 16
  (comment) empty.

The writer already supports folders (`Playlist.parentId`, `isFolder`), and the
importer already flattens folders into `"Folder / Playlist"` crate names, so
`" / "` is the round-trip convention.

## What to change
1. **Track fields.** `RekordboxPdbWriter.Track` gains `comment: String = ""`,
   `rating: Int = 0` (0-5), `color: Int = 0` (0-8). `trackRow()`:
   `strings[16] = t.comment`, `r.put(0x58, color)`, `r.put(0x59, rating)`.
   Export maps: comment = the track's `tags` (T-053), rating = `energy`,
   color = the colour of the first user crate (in export order) that has a
   colour (T-057), else 0.
2. **Many crates.** `RekordboxExport.export()` takes
   `lists: List<Pair<String, List<Item>>>` (crate name -> items) instead of one
   name + items. Tracks are copied once (`idOf` already de-duplicates by
   library id across the whole export). Build the playlist tree by splitting
   each name on `" / "`: one folder node per distinct prefix path (parentId
   chain), the last part as the playlist. Keep crate order; sort siblings by
   name. Ids: folders and playlists share one id sequence, starting at 1.
3. **Picker.** Replace the single-crate `EXPORT USB` path with a dialog:
   a checklist of user crates grouped by top-level prefix, with group
   checkboxes ("all DS"), "select all", and the total distinct track count
   and size estimate. The current single-crate button can open this dialog
   with that crate pre-ticked. Plex crates stay exportable as before (tick
   them like any other; their tracks still go through `plexFetch`).
4. **Re-export.** After a successful export write `/PIONEER/turntablet.json`
   (`{"writer":"TurnTablet","exported":"<ISO>","version":1}`). If the stick
   has `export.pdb` **and** that marker, allow export again: rewrite
   `export.pdb` and the ANLZ files; audio already on the stick at the same
   path and size is skipped (the existing `existing.length() != info.size`
   check). Without the marker keep refusing - it's a stick from rekordbox
   itself and must not be overwritten.
5. Write the new export.pdb atomically: to `export.pdb.tmp`, then
   delete+rename, so a pulled stick never has a half-written database.
6. Tests: round-trip a two-folder, three-playlist export through
   `RekordboxPdb.parsePlaylistTree`/`parsePlaylistEntries` (names, parents,
   order) and read back strings[16], 0x58, 0x59 from the written rows.
   Run `tools/measure/pdbcheck.py` over a written file if Python is available.

## Do NOT
- Write `exportExt.pdb` or rekordbox "My Tag" data (out of scope, as in T-036). Tags go in COMMENTS.
- Overwrite a stick without the TurnTablet marker.
- Delete audio from the stick on re-export (orphans are acceptable; note them in the result count).

## Acceptance
- [x] Exporting `DS / Spy`, `DS / Temple`, `JG / Darkside` gives folders DS and JG with those playlists, in order.
- [x] A track in two crates is copied once and appears in both playlists.
- [ ] Comments show the tags, rating shows energy stars, colour matches the crate colour.
- [ ] Re-export to the same stick adds new tracks without recopying old ones; a rekordbox-made stick is still refused.
- [ ] Re-importing the stick with `+ REKORDBOX USB` reproduces the crate names.
- [x] JVM tests pass; standard build passes.

## Hardware test (Adrian)
1. Export three crates in two folders to an empty stick. On the CDJ: PLAYLIST -> DS -> Spy lists the tracks; track info shows the comment and stars; colour dots match.
2. File more tracks, export again to the same stick: quick, and the new tracks appear.
3. Open the stick in rekordbox on a computer (Devices): playlists, comments, ratings visible.

## Implementation notes (2026-11-30, Sonnet 5.5)
- Files changed: RekordboxExport.kt, RekordboxPdbWriter.kt, DjViewModel.kt, LibraryPane.kt, MainActivity.kt (see deviation), RekordboxExportTest.kt, RekordboxWriterTest.kt, README.md.
- Build: BUILD SUCCESSFUL; tools/test.ps1: 69 run, 0 failed.
- Folder tree, comment/rating/colour round trip verified by JVM tests only; stick I/O (re-export, marker, atomic rename) and the dialog are untested on hardware, so those acceptance boxes stay open.
- Deviations from the ticket: MainActivity.kt touched (about 6 lines) to wire the dialog's `onExportCrates` / `exportEstimate` into the existing folder picker; size estimate is duration x 40 kB/s (about 320 kbit/s), not real file sizes; orphaned audio on re-export is not counted in the result (only audio reused is); `export.pdb` is rewritten from the ticked crates only, so a re-export of a subset drops other crates from the database.
