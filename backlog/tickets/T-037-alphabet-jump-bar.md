# T-037: A-Z jump bar for long lists

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | S | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`.

## Why
Adrian: "alphabet selection for large playlists." A synced Plex library or a
big playlist is thousands of rows, and the only way through it is flinging the
list or typing a search.

## What to change
1. A narrow vertical strip on the right edge of the track list (`LazyColumn`
   under "column headers" in `LibraryPane`) and of the grouped list
   (`GroupList`): `#` then `A`-`Z`, each letter a touch target, fitted to the
   available height (shrink the letter size rather than scroll the strip).
2. Tapping or dragging along the strip scrolls the list
   (`LazyListState.scrollToItem`) to the first row whose key starts with that
   letter, or the next letter that has one. `#` = digits and symbols. Show the
   letter being touched as a large overlay bubble while the finger is down.
3. The key is whatever the list is ordered by: artist when `sortBy` is
   "artist", title when "title", the group name in `GroupList`. For any other
   sort (BPM, key, added, a playlist's own order) hide the strip.
4. Compare case-insensitively, ignore a leading "The " (matching how people
   look for artists), and fold accents (`java.text.Normalizer`, NFD, strip
   combining marks) so "Æ"/"É" land under A/E rather than `#`.
5. Letters with no rows are drawn dimmed. Compute the letter -> first-index map
   with `remember(list, sortBy)`, not on every recomposition.

## Do NOT
- Change sorting or the database queries. If the SQL order disagrees with the
  key rule above (e.g. "The ..." artists), jump to the first row that matches
  and leave ordering alone.

## Acceptance
- [x] Strip appears for artist/title sort and grouped lists, hidden otherwise.
- [ ] Tap and drag both jump; the bubble shows the letter.
- [x] Standard build passes.

## Hardware test (Adrian)
1. LIBRARY, sort ARTIST, a big source: tap M - list jumps to the first M artist. Drag down the strip: list follows, bubble shows the letter.
2. BROWSE -> ARTISTS: same on the artist list. Sort BPM: strip gone.

## Implementation notes (2026-11-29, Sonnet 5.5)
- Files changed: app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt (private AlphaJumpStrip + helpers; each list got its own rememberLazyListState passed to the strip)
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none. Tap/drag and bubble not yet verified on device (box left unticked).
