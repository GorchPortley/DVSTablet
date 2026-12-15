# T-086: Library tag list, all tags in sort, file into a crate from inside a crate

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P1 | S | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/ui/library/*.kt`, `ui/SortScreen.kt`,
`data/Library.kt` (queries only, no schema change), `DjViewModel.kt`, `MainActivity.kt` (wiring only).

## Why (Adrian, 2026-12-15)
1. "In library mode I want to be able to see a list of tags."
2. "You should be able to see all tags in the sort view" (it shows only the top/quick tags).
3. "There's no way to add a song to a crate from a crate view, so I have to find the song outside of
   the crates to add to another crate." (LibraryNav's `canFile` hides filing while a crate is open.)

## What to change
1. **TAGS in the left nav** (T-077): every tag with its track count, sorted by name (option: by count);
   tap one to show its tracks (same as searching `#tag`, combinable with search words); a small filter
   box when there are many.
2. **Sort view:** all tags available - the quick chips stay, plus a "more" control opening a scrollable,
   filterable list of every tag, and typing a new tag still works.
3. **Filing from inside a crate:** the crate rows' `+` (file the highlighted track) and the selection
   bar's Add to crate work while viewing another crate; the current crate is excluded as a target.
   MOVE (T-057) keeps working.

## Acceptance
- [ ] TAGS lists all tags with counts; tapping one filters to them.
- [ ] Sort view can apply any existing tag.
- [ ] Inside crate A, a highlighted track and a selection can be added to crate B.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. Library: open TAGS, tap a tag: its tracks. 2. Open a crate, highlight a track, + on another crate: it is added there too. 3. SORT: pick a tag that is not in the quick chips.
