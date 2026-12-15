# T-077: Library overhaul - clearer navigation, fewer buttons

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | L | opus | medium | tab | T-076 |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt` (may be split into
several `ui/library/*.kt` files), `app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring only),
`app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (UI state only), `app/src/main/java/com/turntablet/dvs/data/Settings.kt`.

## Why (Adrian, 2026-12-14)
"An overhaul of the library menus ... to be more intuitive and clean." The library grew ticket by
ticket: one toolbar row holds ~20 buttons (ON TABLET, SELECT, SELECT ALL, + FOLDER, + REKORDBOX USB,
PLEX, KEEP OFFLINE, PURGE MISSING, ANALYSE, SORT, FILE, UNDO, SAVE SEARCH, NEW SESSION...), and
sources, crates, folders, smart crates, Unsorted and History are spread over separate strips.

## What to change (keep every feature reachable; nothing removed)
1. **Left navigation column** (collapsible): Library (All), Unsorted, History, Sources (folders,
   rekordbox USB, Plex), Crates (with T-062 folders and smart crates, colour dots, counts). One
   place to pick what the list shows.
2. **One top bar:** search (T-053/T-064/T-071 tokens; a small "?" lists them), BROWSE facets
   (tracks/artists/albums/labels) as a segmented control, ON TABLET toggle, and SORT.
3. **Overflow menu (⋮)** for rare actions: add folder, add rekordbox USB, Plex, purge missing,
   analyse, export to USB, backup (moved from Setup? keep both), save search.
4. **Selection mode** shows its own contextual bar replacing the top bar: count, ALL/NONE, add to
   crate, keep offline, move, remove, export, UNDO (T-047/T-056/T-057).
5. **Track list:** consistent column widths, a header that sorts on tap, and a column picker
   (show/hide BPM, KEY, E, CUES, ADDED, LABEL...), saved in Settings. Played (T-069) and key-match
   (T-071) styling kept.
6. **Track edit bar** (energy, tags, BPM/grid) as a tidy bottom sheet or side panel, not a third row.
7. Touch targets >= 40 dp; labels in sentence case or consistent caps; spacing on a 4/8 dp grid.
   Use only T-076 palette roles.

## Do NOT
- Change library data, queries or DB schema. Drop any existing action.

## Acceptance
- [ ] Every action from before is reachable (list them in the ticket notes with their new place).
- [ ] The default view shows nav + one bar + the list, nothing else.
- [ ] Both themes look right. Standard build passes.

## Hardware test (Adrian)
1. Find a crate, open it, select all, file into another crate, undo - without hunting for buttons.
2. Add a folder and open Plex from the ⋮ menu. Change visible columns; they stay after a restart.
