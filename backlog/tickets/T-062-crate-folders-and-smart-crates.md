# T-062: Crate folders in the strip, and smart crates (saved searches)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P3 | M | sonnet | low | tablet only | T-053 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`,
`app/src/main/java/com/turntablet/dvs/data/RekordboxExport.kt` (step 3 only),
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (passing callbacks only).

## Why
- With ~16 mood crates named `DS / ...` and `JG / ...`, the one-row
  `CrateBar` (`LazyRow` of chips) gets long and the shared prefix wastes space.
  `" / "` is already the folder separator on the rekordbox side.
- Some useful views are queries, not lists: "everything `#peak` with energy
  4+", "`#intro` tracks". T-053's word search can express them; saving one
  should make it a chip that stays current, and exportable to a stick.

## What to change
1. **Folders in the strip.** Group user crates by the part before the first
   `" / "`. Show one chip per folder (`DS ▸ (412)`, the count is distinct
   tracks); tapping it expands that folder's crates inline (showing only the
   part after the separator) and collapses the others. Crates without a
   separator show as now. Remember which folder is open in Settings.
2. **Smart crates.** Table `smart_crates(id INTEGER PRIMARY KEY, name TEXT UNIQUE NOT NULL, term TEXT NOT NULL)`
   (schema bump). When the search box is not empty, a `SAVE SEARCH` button
   names and stores the current term. Smart crates show as outlined chips
   (after the folders); tapping one clears the crate selection and sets the
   search term; a long-press offers delete. Names may use `" / "` too.
3. **Export.** In T-059's export picker, list smart crates as well; at export
   time resolve each to its current results (`library.browse(term, ...)`) and
   export it as a normal playlist.

## Do NOT
- Store smart-crate results; always re-run the query.
- Change how crates are stored or named; the grouping is display only.

## Acceptance
- [ ] `DS / ...` and `JG / ...` crates collapse under two folder chips; expanding works.
- [ ] Saving the search `#peak e:4+` makes a chip that shows the current matches.
- [ ] Smart crates can be exported to a stick as playlists.
- [x] Standard build passes.

## Hardware test (Adrian)
1. The crate strip shows DS and JG folders; tap DS: its crates appear without the prefix.
2. Search `#peak e:4+`, SAVE SEARCH as `Peak / 4+`; tag another track `#peak` with energy 5: it appears in the chip's view.

## Implementation notes (2026-11-30, Sonnet 5.5)
- Files changed: Library.kt (DB v7, `smart_crates` table + onUpgrade step, smartCrates/saveSmartCrate/deleteSmartCrate/folderCounts), DjViewModel.kt, LibraryPane.kt, MainActivity.kt (callbacks), plus LibraryBackup.kt (smart crates in JSON export/import, requested by the caller) and Settings.kt (one-line `LIBRARY_CRATE_FOLDER` key).
- Build: BUILD SUCCESSFUL; tools/test.ps1: 70 run, 0 failed.
- Smart crates export as a normal playlist of their CURRENT results (`library.browse(term)`); in the picker they carry the negative of their id and show "search" instead of a count. A " / " in a smart name makes a folder on the stick as for crates.
- Strip: plain crates, then one chip per folder (crates inline when open, prefix stripped), then outlined smart chips; long-press a smart chip then tap DELETE?. Folder counts are distinct tracks, computed off the main thread.
- Deviations from the ticket: LibraryBackup.kt and Settings.kt touched (see above); smart-crate chips show no count.
