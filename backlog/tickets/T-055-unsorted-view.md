# T-055: "Unsorted" view - tracks in no crate yet

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | S | sonnet | low | tablet only | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/main/java/com/turntablet/dvs/data/Settings.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`,
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (passing callbacks only).

## Why
Sorting 5000 tracks needs an inbox: "everything I haven't filed yet", which
shrinks as Adrian works. Today the only views are All tracks or one crate
(`CrateBar` in `LibraryPane.kt`: an "All tracks" chip, then
`crates.filter { it.kind == Crate.KIND_USER }`).

## What to change
1. `Library.browse()` gets `unsortedOnly: Boolean = false`. When true, add
   ```sql
   AND NOT EXISTS (SELECT 1 FROM crate_tracks x JOIN crates c ON c.id = x.crate_id
                   WHERE x.track_id = t.id AND c.kind = 0)
   ```
   (Only the user's own crates count; Plex playlists and collections don't.)
   It composes with search, source and group drill-down like the other filters.
   `Library.unsortedCount(sourceId: Long?): Int` with the same condition.
2. ViewModel: `var unsortedView by mutableStateOf(false)`, mutually exclusive
   with `activeCrate` (selecting a crate clears it and vice versa). Persist it
   with a new `Settings.LIBRARY_UNSORTED` alongside `LIBRARY_CRATE_ID` in
   `saveLibraryState()` / `loadSettings()`. Keep `unsortedCount` fresh in
   `refreshCrates()`.
3. `CrateBar`: an "Unsorted (N)" chip right after "All tracks".
4. **Keep the flow moving.** When `addSelectedToCrate()` files a track while
   `unsortedView` is on, the track leaves the list on refresh. Select the row
   that was below it (or the new last row) so Adrian can keep filing without
   reaching for the list. Same after T-056's bulk filing: select the first row.

## Do NOT
- Count Plex crates as "sorted".
- Change how `activeCrate` behaves for Plex playlist/collection facets.

## Acceptance
- [ ] Unsorted chip shows the right count and lists only tracks in no user crate.
- [ ] Filing a track from Unsorted removes it from the view and selects the next one.
- [ ] Search and source filters narrow the Unsorted view.
- [ ] Restart keeps Unsorted selected.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Tap Unsorted: count matches the library minus filed tracks.
2. Highlight a track, tap `+` on a crate: it disappears, the next track is highlighted, the count drops by one.

## Implementation notes (2026-11-30, Sonnet 5.5)
- Files changed: Library.kt, Settings.kt, DjViewModel.kt, LibraryPane.kt, MainActivity.kt
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none. Bulk filing (T-047/T-056 `addSelectionToCrate`) refreshes the view and selects the first row. Unsorted applies to the flat/drilled track list only; grouped (artist/album...) rows are unfiltered.
- Remaining acceptance boxes need the tablet.
