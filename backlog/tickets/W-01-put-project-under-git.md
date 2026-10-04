# W-01: Put the project under git (do this first)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P0 | XS | haiku | low | no | — |

**Files you may touch:** `.gitignore`, `.gitattributes` (new), git metadata.

## Why
There is no version control. Every other ticket is applied by a cheaper agent;
without git a bad change cannot be undone, and the `run-tickets` workflow
refuses to run. One commit per ticket also gives Adrian a readable history.

## What to change
1. Append to `.gitignore` (keep existing lines): `.kotlin/`, `*.apk`, `*.aab`,
   `*.jks`, `*.keystore`, `keystore.properties`, `reference/`, `__pycache__/`.
2. Create `.gitattributes` containing `* text=auto` and `*.py text eol=lf`.
3. `git init -b main`, then `git add -A`.
4. Check `git status --short`: nothing under `app/.cxx`, `app/build`, `build/`,
   `.gradle/`, `.kotlin/`. If generated files show up, fix `.gitignore` first.
5. `git commit -m "Baseline: TurnTablet 0.45 + backlog"` (append the
   attribution trailer your environment specifies, if any).

## Do NOT
- Add a remote or push anywhere.
- Commit `local.properties` (already ignored — keep it that way).

## Acceptance
- [ ] `git log --oneline` shows one commit; `git status` is clean.
- [ ] `backlog/`, `CLAUDE.md`, `.claude/` and all of `app/src` are tracked.

## Verify
- `git ls-files | grep -c app/src/main` is > 30.
- `git ls-files | grep -E "\.cxx/|/build/"` prints nothing.

## Implementation notes (2026-10-04, haiku)
- Files changed: .gitignore (appended), .gitattributes (new), git initialization and first commit
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
