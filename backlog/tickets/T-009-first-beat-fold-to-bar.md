# T-009: Analyser folds the "1" into one beat, not a bar (README says bar)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P2 | S | sonnet | low | tablet only | T-008 |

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
- [ ] `res.firstBeat` is in `[0, 4 * beatLen)` and lies on the detected beat grid.
- [ ] Standard build passes.

## Hardware test (Adrian, on the tablet)
1. Re-analyse 5 tracks that start with a clear kick. The bar line (brighter grid line) should sit on the first kick of a phrase for most of them.
