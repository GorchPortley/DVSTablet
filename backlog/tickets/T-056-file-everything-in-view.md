# T-056: Select everything in view; file it into a crate or keep it offline, with undo

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | S | sonnet | low | tablet only | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`,
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (passing callbacks only).

## Why
Adrian (2026-11-30), deep-diving his library: "I can't select multiple items. I would like to be
able to select all the tracks in a view, i.e. artist or album, and be able to add to crates or
keep offline etc." Many tracks sort themselves by label or artist: drill into LABELS -> Deep Medi
and the whole list belongs in one mood crate. That should be one action, not hundreds.

T-047 already added a multi-select mode: the **SELECT** toolbar button (`selectMode`,
`selection`, `toggleTrackSelected`, `toggleGroupSelected`, `addSelectionToCrate` in
`DjViewModel.kt`; `SelectionBar` in `LibraryPane.kt` with ADD TO crate chips, + NEW and keep
offline). Ticking a group row in BROWSE selects its tracks, but once drilled into an artist,
album or label (or in search results, or inside a crate) there is no way to select the whole
list: every track must be tapped. Build on that mode; do not add a second one.

## What to change
1. **ALL / NONE** in `SelectionBar`: ALL adds every track in the current track list (the view:
   a search, a drilled artist/album/label, Unsorted (T-055) when it exists, a crate) to
   `selection`; when everything in view is already selected the button reads NONE and clears
   them. Respect ON TABLET the way `toggleGroupSelected` does (the list on screen is the truth).
2. Make SELECT easy to find from a drilled view: when a drilled group list or track list is
   showing, also show a SELECT ALL toolbar button that turns on select mode with ALL applied.
3. `Library.addAllToCrate(crateId: Long, trackIds: List<Long>): List<Long>` - one
   `inTransaction`, `sort` = a base timestamp + index (as `RekordboxImporter.importPlaylists`
   does). Return the ids **newly** added (query existing members first) so undo can't remove
   tracks that were already there. `Library.removeAllFromCrate(crateId, ids)`.
   `addSelectionToCrate` uses it, keeps `lastBatch = Pair(crateId, newIds)` and sets
   `scanStatus` to "Filed 214 tracks into DS / Temple (12 already there)".
4. A selection larger than 50 tracks asks the same two-tap confirm the delete uses
   ("214 -> SURE?") before filing.
5. After a batch, show **UNDO** in the toolbar for that batch until the next batch or a crate
   change; `undoLastBatch()` removes only the newly added ids.
6. Keep offline works on the whole selection as it does now (no change beyond ALL feeding it).
7. Only user crates (`Crate.KIND_USER`) are targets.

## Do NOT
- File into Plex crates. Run the insert on the main thread. Add a second selection mode.

## Acceptance
- [x] From a drilled artist, album or label: SELECT ALL -> crate -> SURE? files every listed track once; the chip count goes up by the number newly added.
- [x] ALL then keep offline fetches every Plex track in view that is not already offline.
- [x] UNDO removes only the tracks that batch added.
- [x] Works from search results and inside another crate.
- [x] Standard build passes.

## Hardware test (Adrian)
1. BROWSE -> ALBUMS -> open an album. SELECT ALL, tap a crate, SURE?: the crate count goes up by the album's track count.
2. UNDO: the count goes back.
3. BROWSE -> ARTISTS -> open an artist. SELECT ALL, then keep offline: every track downloads.

## Implementation notes (2026-11-30, Sonnet 5.5)
- Files changed: Library.kt (addAllToCrate, removeAllFromCrate), DjViewModel.kt (lastBatch, selectAllInView, undoLastBatch), LibraryPane.kt (ALL/NONE, SELECT ALL, UNDO, >50 SURE? confirm), MainActivity.kt (callbacks).
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none. No DB schema change. Acceptance items beyond the build await the hardware test.
