# T-066: Sort starts at the track selected in the library

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P1 | S | opus | low | tab | — |

**Files you may touch:** `app/src/main/java/com/turntablet/dvs/DjViewModel.kt` (`startSort`).

## Why (Adrian, 2026-12-14)
"In Sort, let the sort list start at which song is selected in the library view, i.e. looking at
song 200 should start the sort view at song 200; it currently resets to song 1."

## Change
`startSort()` keeps the whole view as the queue but starts at the index of `selectedTrack`
(0 when nothing is selected or it is not in the view).

## Hardware test (Adrian)
1. Scroll to track 200 in Unsorted, select it, SORT: the sorter opens on that track; NEXT goes to 201.
