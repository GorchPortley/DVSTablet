# T-032: Deck shows "not locked" forever after the needle visits the run-out

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P3 | XS | haiku | low | yes | W-01 |

**Files you may touch:** `app/src/main/cpp/player.cpp`.

## Why
`timecodeDisconnected_` is set true when the record position passes the safe
zone (`player.cpp:~62`) and only cleared in `init`/`setTrack` (`:33`, `:46`).
After the needle touches the lead-out and is put back in the playable area,
tracking recovers but `snapshot().locked` (`:337`) stays false until a new
track is loaded, so the UI keeps reporting no lock.

## What to change
1. Next to where it is set true, clear it when the timecoder position is valid
   (≥ 0) and back before the safe-zone threshold (the inverse of the condition
   that sets it).

## Do NOT
- Change the keep-playing-at-last-speed behaviour while past the safe zone (deliberate, from xwax).

## Acceptance
- [ ] `timecodeDisconnected_` returns to false when the position is valid and inside the safe zone.
- [ ] Standard build passes.

## Hardware test (Adrian)
1. ABS mode: drop the needle into the run-out, then back into the record. The lock indicator returns within a second.

## Implementation notes (2026-10-04, haiku)
- Files changed: app/src/main/cpp/player.cpp
- Build: BUILD SUCCESSFUL
- Tests: 29 passed
- Deviations from the ticket: none
