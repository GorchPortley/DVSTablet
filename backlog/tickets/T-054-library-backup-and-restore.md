# T-054: Back up and restore crates, tags, energy, cues and grids

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | M | sonnet | medium | tablet only | T-053 |

**Files you may touch:** new `app/src/main/java/com/turntablet/dvs/data/LibraryBackup.kt`,
`app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/SetupSheet.kt`,
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (activity-result launchers only).

## Why
Sorting 5000 tracks into crates is hours of listening, and all of it lives in
`library.db` inside app storage. Uninstalling, clearing app data, or a bad
migration loses it. There is no way to get it out.

A file format also opens a second path: export the library, prefill crates on
a PC with a script (by label/artist rules), and import the result. Import must
therefore accept files the app did not write itself.

## What to change
1. **Format** (`org.json`, as `Plex.kt` already uses):
   ```json
   {
     "format": "turntablet-library", "version": 1, "exported": "<ISO-8601>",
     "tracks": [
       {"uri": "...", "artist": "...", "title": "...", "album": "...", "label": "...",
        "genre": "...", "duration": 312.4, "bpm": 174.0, "firstBeat": 0.112,
        "musicalKey": "8A", "energy": 4, "tags": "#peak #roller",
        "cues": [{"index": 0, "position": 12.5, "label": ""}]}
     ],
     "crates": [{"name": "DS Spy", "tracks": [0, 5, 9]}]
   }
   ```
   `crates[].tracks` are indexes into `tracks`. Export only `Crate.KIND_USER` crates.
   Crate names go out verbatim, including the `" / "` folder separator that
   the rekordbox import already produces and T-059 exports as folders.
   T-057 will later add a per-crate `color`; read a missing `color` as 0 so
   files from either version import.
2. **Export** (`LibraryBackup.export(library, out: OutputStream)`): every track that
   is in a user crate, or has tags, energy or cues; plus every user crate in its
   `crate_tracks.sort` order. Also `exportCsv(...)`: one row per track with
   uri, artist, title, album, label, genre, bpm, musical_key, energy, tags, and
   crates joined by `|` (quote fields properly), for spreadsheets.
3. **Import** (`LibraryBackup.import(library, input): Report`). For each file
   track find the library row: by `uri` first; else by case-insensitive,
   trimmed artist + title with `|duration| <= 2 s` (skip the duration check if
   the file has none). Then **merge, never delete**:
   - crates: `crateNamed(name)`, `addToCrate` in file order;
   - tags: union with existing (reuse T-053's normaliser);
   - energy: file wins when it is non-zero;
   - cues: file wins per index;
   - grid (`bpm`, `firstBeat`) and `musicalKey`: file wins when present.
   One transaction per crate (see `RekordboxImporter.importPlaylists`).
   Report: crates touched, tracks matched, tracks not found (keep the first 20
   unmatched "artist - title" for the status line / log).
4. **UI.** A "LIBRARY BACKUP" section in `SetupSheet` with EXPORT, EXPORT CSV
   and IMPORT. Use `ActivityResultContracts.CreateDocument("application/json")`
   / `("text/csv")` with a default name `turntablet-library-YYYY-MM-DD.json`,
   and `OpenDocument` for import. Work on `Dispatchers.IO`; show the report in
   `scanStatus`; `refreshCrates()` and `refreshLibrary()` afterwards.

## Do NOT
- Copy `library.db` itself (WAL files make a raw copy unreliable), or write the DB file.
- Delete crates, memberships, tags or cues on import.
- Import Plex crates or create sources/tracks that are not already in the library.

## Acceptance
- [ ] Export writes valid JSON and CSV through the system file picker.
- [ ] Clear app data, rescan the same folder, import: crates, order, tags, energy, cues and edited grids are back.
- [ ] A hand-written file with only artist/title/duration (no uri) still matches tracks.
- [ ] Importing the same file twice changes nothing the second time.
- [x] Standard build passes.

## Verify
- JVM test for the matcher (uri hit, artist/title hit, duration mismatch miss) if it can be kept free of Android types; otherwise build only.

## Hardware test (Adrian)
1. Make two crates, tag a few tracks, set a cue. EXPORT to Downloads.
2. Clear the app's data in Android settings, re-add the folder, IMPORT. Everything back, with a "N matched, 0 not found" report.

## Implementation notes (2026-11-30, Sonnet 5.5)
- Files changed: new data/LibraryBackup.kt; data/Library.kt (allCues, setMusicalKey); DjViewModel.kt (exportLibrary, importLibrary); ui/SetupSheet.kt (LIBRARY BACKUP section); MainActivity.kt (CreateDocument json/csv + OpenDocument launchers); new JVM test LibraryBackupMatcherTest.
- Build: BUILD SUCCESSFUL; tools/test.ps1 66 run, 0 failed.
- The backup goes to a user-picked document (SAF), so it survives uninstall when saved to Downloads or a cloud folder.
- Deviations from the ticket: added the Verify step's JVM test under app/src/test. Edited grids are restored via updateAnalysis (marks the track analysed so re-analysis does not overwrite them). Only the build box is ticked; the rest need the tablet.
