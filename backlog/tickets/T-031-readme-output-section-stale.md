# T-031: README describes an output scheme the code no longer uses

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | XS | sonnet | low | no | W-01 |

**Files you may touch:** `README.md` (section "Output glitching: found and fixed" only), `CLAUDE.md` (remove the "(T-031)" note in Hard rule 5 when done).

## Why
README says the fix is "credit from device clock … smoothed credit release"
and its table marks that row **current**. The code (`caiaq.cpp:~860-930`) now
does something else: each output URB **mirrors the packet layout of the input
URB that just completed, including its zero-length packets** — "no assumed
packet rate, no credit accumulator, nothing to tune or drift", with the output
queue primed with framed silence. Future agents reading README will tune or
"restore" a mechanism that is gone.

## What to change
1. Read the comments in `caiaq.cpp` around the "Mirror this input URB's packet
   layout" anchor and the priming code (grep `prime`), and `outQueueDepth`'s default.
2. Rewrite only the **Fix** part of that README section to describe the
   mirroring scheme in the same plain style. Keep the measurement table as
   history: relabel the "credit … smoothed" row from **current** to "previous",
   and add a sentence that the mirror scheme replaced it (Adrian rated it
   "almost absolutely perfect" on hardware). Keep "Two dead ends worth not repeating".
3. Remove "(T-031)" from CLAUDE.md Hard rule 5.

## Do NOT
- Invent measurements. Do not change any code.

## Acceptance
- [x] README's description of the current scheme matches `caiaq.cpp`.

## Implementation notes (2026-10-04, Sonnet 5.5)
- Files changed: `README.md` (Output glitching section: Fix rewritten, table row relabelled "previous", history sentence added), `CLAUDE.md` (removed the stale-README note incl. "(T-031)" from Hard rule 5), ticket + `backlog/BACKLOG.md` status.
- Build: BUILD SUCCESSFUL (tools/test.ps1: 29 run, 0 failed)
- Deviations from the ticket: README's "Steady state now holds..." line reworded to "With that credit scheme steady state held..." so the old measurements are not read as current; steady-state depth described as prime-then-one-per-completion (matches code), not "top up to a target" (caiaq.h comment is stale on that point, not touched).
