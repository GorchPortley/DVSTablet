# T-077: Library overhaul - clearer navigation, fewer buttons

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | L | opus | medium | tab | T-076 |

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
- [x] Every action from before is reachable (list them in the ticket notes with their new place).
- [ ] The default view shows nav + one bar + the list, nothing else.
- [ ] Both themes look right. Standard build passes.

## Hardware test (Adrian)
1. Find a crate, open it, select all, file into another crate, undo - without hunting for buttons.
2. Add a folder and open Plex from the ⋮ menu. Change visible columns; they stay after a restart.

## Design notes (2026-12-14, opus) - written before coding

```
+--[=]--[ Search title, artist, #tag ...           ?  x ]--[Tracks|Artists|Albums|Labels|Genres]--[On tablet]--[Select]--[Sort mode]--[Undo]--[:]--+
| LIBRARY          | (status line, only when there is one)                                                                       |
|   All tracks  n  | (preview bar, only while previewing)                                                                        |
|   Unsorted    n  | (< back   Artists / Name   - only when drilled into a group)                                               |
|   History        |  #  TITLE v            ARTIST            KEY   BPM    E  CUES  TIME            [Columns]                     |
| SOURCES          |  .  row ...                                                                    >  [1] [2]   A                 |
|   Music     123  |  .  row ...                                                                                B                 |
|   USB stick  45  |                                                                                           ...                |
|   Plex      900  |                                                                                                              |
|     Playlists    |                                                                                                              |
|     Collections  |                                                                                                              |
| CRATES        +  |                                                                                                              |
|   * Warmup   12 +|  (+ files the highlighted track; "Move here" in move mode)                                                 |
|   > Gigs     40  |                                                                                                              |
| SAVED SEARCHES   |                                                                                                              |
|   peak e:4+      |                                                                                                              |
+------------------+--------------------------------------------------------------------------------------------------------------+
| (highlighted track) cover  Title - Artist   128.00 BPM  8A   analysed            [Move] [Remove from crate]  [Edit ^]           |
|   expanded: grid preview | Tempo: /2 -1 -.1 +.1 +1 x2 [set][OK] | Grid: 1<-Deck1 1<-Deck2 << < > >> 1/2 | Energy 1-5 | Tags ... |
+---------------------------------------------------------------------------------------------------------------------------------+
Selection mode: the top bar is replaced by
[x Done] 12 selected [All|None]  [Add to crate v] [Keep offline (n)] [Export USB] [Undo]
```

Default view: nav + top bar + list. The track strip appears only once a track is
highlighted, collapsed to one 48 dp line; "Edit" expands it (state saved).
Column picker and nav open/closed are saved in Settings.

| Old place | Action | New place |
|---|---|---|
| toolbar | search | top bar (with ? token help, x clear) |
| toolbar | sort ARTIST/TITLE/KEY/BPM/NRG/ADDED | tap a column header (ADDED via column picker) |
| toolbar | NEW SESSION (history) | top bar while History is open, and in : menu |
| toolbar | ON TABLET | top bar toggle |
| toolbar | SELECT | top bar "Select" -> selection bar |
| toolbar | SELECT ALL | selection bar All/None (Select enters the mode; All ticks everything) and : menu "Select all" |
| toolbar | SORT (sort mode, T-058) | top bar "Sort mode" |
| toolbar | UNDO (T-056) | top bar and selection bar, when available |
| toolbar | MOVE / REMOVE (highlighted track in a user crate) | track strip: Move / Remove from crate |
| toolbar | + FOLDER, + REKORDBOX USB, PLEX | : menu (and "Add music" in the nav when empty) |
| toolbar | KEEP OFFLINE / FETCH n? / STOP FETCH | : menu with a confirm dialog; selection bar for ticked tracks |
| toolbar | EXPORT USB / STOP EXPORT | : menu; crate's own menu; selection bar |
| toolbar | PURGE MISSING, ANALYSE | : menu |
| Setup | library backup | : menu "Back up library" (Setup keeps it too) |
| source strip | All / pick source | nav SOURCES (tap again = all sources) |
| source strip | x SURE? remove | source's ... menu -> confirm dialog |
| browse strip | TRACKS/ARTISTS/ALBUMS/LABELS/GENRES | top bar segmented control |
| browse strip | PLAYLISTS / COLLECTIONS | nav under Plex |
| browse strip | HISTORY | nav LIBRARY > History |
| browse strip | < drill (close group) | back row above the list |
| crate strip | All tracks / Unsorted | nav LIBRARY |
| crate strip | crate, folder open/close, counts, colour dot | nav CRATES (folders expand in place) |
| crate strip | + (file highlighted track) / MOVE | + at the end of each crate row |
| crate strip | x SURE? delete crate | crate's ... menu -> confirm dialog |
| crate strip | EDIT (rename/colour) | crate's ... menu -> dialog with name + colour dots |
| crate strip | + CRATE | + in the CRATES header -> name dialog |
| crate strip | SAVE SEARCH | : menu and the search box's save icon -> name dialog |
| crate strip | smart crate tap / long-press delete | nav SAVED SEARCHES, ... menu -> Delete |
| selection bar | n selected, ALL/NONE, crate list, + NEW, KEEP OFFLINE, DONE | selection bar (crates in an "Add to crate" menu, + New crate inside it; > 50 asks first) |
| header | KEY/NOTE format (tap) | column picker "Key as Camelot / Musical" |
| edit bar | BPM, grid, re-analyse, energy, tags, keep/remove offline | track strip, expanded |
| row | preview, load 1/2, select | unchanged (40 dp targets) |

## Implementation notes (2026-12-14, opus)
- Files changed: `ui/LibraryPane.kt` split into `ui/library/LibraryPane.kt` (pane, top bar, selection bar,
  dialogs host), `LibraryNav.kt`, `TrackList.kt` (columns, header, rows, groups, A-Z), `TrackDetails.kt`
  (track strip/editor, preview bar), `LibraryWidgets.kt` (button, segmented, menu, dialogs, USB export);
  `MainActivity.kt` (import + `onBackupLibrary` wiring); `data/Settings.kt` (LIBRARY_COLUMNS, LIBRARY_NAV_OPEN,
  LIBRARY_DETAILS_OPEN).
- Build: BUILD SUCCESSFUL; tools/test.ps1 77 run, 0 failed.
- Deviations from the ticket: Move/Remove act on the highlighted track (track strip), not the selection,
  because the ViewModel has no batch move/remove and adding one would be a data change. Two-tap "SURE?"
  confirmations became dialogs. UI state (columns, nav open, editor open) is saved via Settings straight
  from the pane, so DjViewModel.kt is untouched. Pre-flight: T-076 is NEEDS-HW-TEST, not DONE, but the
  orchestrator assigned this ticket on top of it.
- Unticked: "default view" and "both themes" need a look on the tablet.
