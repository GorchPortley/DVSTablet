# T-031: README describes an output scheme the code no longer uses

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | XS | sonnet | low | no | W-01 |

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
- [ ] README's description of the current scheme matches `caiaq.cpp`.
