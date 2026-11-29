# T-047: Library: offline-only view, keep single tracks offline, multi-select to crates

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | M | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`, `app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/main/java/com/turntablet/dvs/data/Settings.kt`, `app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring).

## Why (Adrian, 2026-11-29)
1. "All tracks gets bloated with my non-DJ tracks": the synced Plex library holds everything he owns.
   He wants a view of only what is on the tablet.
2. Keep individual tracks offline, not only whole crates/playlists.
3. Multi-select tracks, or playlists/collections, and add them to a crate in one go.

## What to change
1. **ON TABLET filter**: a toggle chip in the library toolbar. On: hide Plex tracks that are not in
   the offline store (`offlineKeys`); local files and rekordbox-stick tracks always count as on the
   tablet. Applies to the track list, the grouped views (counts reflect the filter) and search.
   Persist it with the T-016 settings store.
2. **Single track offline**: in the selected-track bar (`TrackEditBar`), a KEEP OFFLINE / REMOVE OFFLINE
   button for a Plex track (`vm.keepOffline(listOf(t))`; add a `removeOffline(t)` that deletes the
   file from `PlexStore` and refreshes `offlineKeys`). Show progress like the crate version.
3. **Multi-select**: a SELECT toggle in the toolbar. In select mode, tapping a row toggles it (rows show
   a check), the load buttons hide, and a bar shows "N selected" with ADD TO CRATE (pick a user crate or
   + NEW), KEEP OFFLINE (for the Plex ones) and DONE. In the grouped views (playlists, collections,
   artists, albums, labels, genres) selecting a group selects all its tracks (respecting the filter).
   Add `Library.addToCrate(crateId, trackIds)` in one transaction, keeping the order selected.
4. Leaving select mode or changing facet clears the selection.

## Do NOT
- Change the A-Z strip, persistence of the other library state, or the Plex sync.

## Acceptance
- [x] Filter, single-track offline, multi-select to crate (tracks and groups) all work; standard build passes.

## Hardware test (Adrian)
1. Turn on ON TABLET: only local tracks and Plex tracks with a filled dot remain; ARTISTS counts shrink. Restart: still on.
2. Select a Plex track, KEEP OFFLINE: its dot fills. REMOVE OFFLINE: it empties.
3. SELECT, tick 5 tracks, ADD TO CRATE -> a crate: the crate has those 5, in that order.
4. PLAYLISTS, SELECT two playlists, ADD TO CRATE: the crate has all their tracks.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: LibraryPane.kt, DjViewModel.kt, data/Library.kt, data/Settings.kt (LIBRARY_ON_TABLET), MainActivity.kt (wiring).
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none. Group rows show a check box in select mode; ON TABLET is applied in Library.browse/groups (counts reflect it) and to playlist/collection counts via Library.crateCountsOnTablet.
