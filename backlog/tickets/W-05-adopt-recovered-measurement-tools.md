# W-05: Move the recovered measurement tools into `tools/measure/`

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P2 | S | haiku | low | no | W-01 |

**Files you may touch:** `backlog/recovered-tools/*` → `tools/measure/*`, `README.md` (only lines naming these scripts), `CLAUDE.md` (the one line naming the analysers).

## Why
README says to use `scratchpad/phase.py`, `spec.py`, `scratchpad/cuetest.py` —
they lived in a temp scratchpad that has since been deleted. All 14 tool
scripts were recovered from old transcripts into `backlog/recovered-tools/`.
Some hard-code the dead scratchpad path and the wireless device address.

## What to change
1. `git mv backlog/recovered-tools tools/measure`.
2. Replace hard-coded `C:/Users/Adrian/AppData/Local/Temp/claude/...` paths with
   `Path(__file__).parent` or a CLI argument (`sweep.py` has one).
3. Add `tools/measure/README.md`: one line per script, taken from its docstring.
   Mark `depth.py`, `rates.py`, `rateload.py`, `loaded.py`, `reps.py`, `sweep.py`
   as "historical experiments — results are in the main README; do not re-run
   them to re-litigate settled settings".
4. In `README.md`, point the `phase.py` / `spec.py` / `cuetest.py` references at `tools/measure/`.
5. In `CLAUDE.md`, change `backlog/recovered-tools/` to `tools/measure/`.

## Do NOT
- Change any analysis logic.

## Acceptance
- [x] `python -m py_compile tools/measure/*.py` passes.
- [x] `grep -rn "AppData/Local/Temp" tools/` prints nothing.

## Implementation notes (2026-10-04, claude-haiku-4-5)
- Files changed: git mv backlog/recovered-tools → tools/measure; fixed hard-coded paths in loaded.py, rates.py, reps.py, sweep.py; created tools/measure/README.md; updated README.md and CLAUDE.md references.
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
