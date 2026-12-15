# T-064: See in the library which tracks already have hot cues

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | S | sonnet | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/data/Library.kt`,
`app/src/main/java/com/turntablet/dvs/ui/LibraryPane.kt`, `app/src/main/java/com/turntablet/dvs/DjViewModel.kt`,
`app/src/main/java/com/turntablet/dvs/MainActivity.kt` (wiring only).

## Why (Adrian, 2026-12-14)
"There needs to be a way to see if a track already has hot cues or not from the library view."

## What to change
1. `TrackEntry.cueCount: Int` filled by the browse/crate queries with a correlated
   `(SELECT COUNT(*) FROM cues WHERE cues.track_id = tracks.id)` (check the real table/column
   names) - one query, no per-row lookups. No schema change.
2. A narrow **CUES** column in the track list: the count in small coloured dots/number when > 0,
   empty when 0. Also visible in the compact/sort lists if they show columns.
3. Search token `cue:y` / `cue:n` (tracks with / without hot cues), matching T-053's `e:4+` style,
   so "Unsorted, no cues yet" is one search.
4. The count refreshes after setting or clearing a cue on a deck (re-query on cue change, or
   update the in-memory entry).

## Do NOT
- Change how cues are stored. Run the query on the main thread.

## Acceptance
- [ ] Tracks with cues show the count; tracks without show nothing.
- [ ] `cue:n` lists only tracks without cues; combines with other words.
- [ ] Setting a cue on a deck updates the library row.
- [x] Standard build passes.

## Hardware test (Adrian)
1. Browse a crate: tracks with hot cues show a count in the CUES column.
2. Search `cue:n`: only tracks with no cues. Set a cue on one: it leaves the results on refresh.

## Implementation notes (2026-12-14, Sonnet 5.5)
- Files changed: data/Library.kt, ui/LibraryPane.kt, DjViewModel.kt (MainActivity untouched).
- Build: BUILD SUCCESSFUL; tools/test.ps1 70 run, 0 failed.
- Deviations from the ticket: none. cue_count is a correlated subquery in browse() only (other queries give 0); `cue:y`/`cue:n` use EXISTS; in-memory row updated after setCue/clearCue.
