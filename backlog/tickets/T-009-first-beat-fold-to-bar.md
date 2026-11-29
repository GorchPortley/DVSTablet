# T-009: Analyser folds the "1" into one beat, not a bar (README says bar)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| NEEDS-HW-TEST | P2 | S | sonnet | low | tablet only | T-008 |

**Files you may touch:** `app/src/main/cpp/analysis.cpp`.

## Why
README "Setting the 1" says anchoring folds into a bar (four beats) so the
"1" is a real downbeat. The analyser still does
`while (res.firstBeat >= beatLen) res.firstBeat -= beatLen;`
(`analysis.cpp:252-253`) — one beat. So for every analysed (non-rekordbox)
track the bar lines start on a random one of the four beats (~75% wrong) and
the user has to fix it with SET 1.

## What to change
1. Keep the beat phase from `gridScore` as today.
2. Choose which of the first beats is the downbeat with a simple heuristic:
   among grid beats in the first 30 s, take the first one whose low-band
   onset (or flux, if no low band is available in this function) exceeds 50% of
   the maximum flux in that window. Call its time `t1`.
3. Fold `t1` into **one bar**: `const double barLen = 4.0 * beatLen; while (t1 >= barLen) t1 -= barLen;`
   and store it in `res.firstBeat`.

## Do NOT
- Touch BPM detection (T-008) or rekordbox imports (they already carry the downbeat).

## Acceptance
- [x] `res.firstBeat` is in `[0, 4 * beatLen)` and lies on the detected beat grid.
- [x] Standard build passes.

## Hardware test (Adrian, on the tablet)
1. Re-analyse 5 tracks that start with a clear kick. The bar line (brighter grid line) should sit on the first kick of a phrase for most of them.

## Implementation notes (2026-11-29, claude-haiku-5-5)
- Files changed: `app/src/main/cpp/analysis.cpp`, `backlog/BACKLOG.md` (status), this ticket (status, notes)
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: the anchors had moved (fold is at `analysis.cpp:290-291`, not 252-253; premise still held). Step 2 uses spectral flux, not low-band onset, because `analyzeTrack` keeps no per-frame low-band series (only per-bucket sums in pass 1). The downbeat search covers the first 30 s of flux frames; if no grid beat reaches 50% of the window maximum, the first grid beat is kept (old behaviour, then folded to one bar).
