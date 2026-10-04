# W-08: Keep reference sources locally (xwax, snd-usb-caiaq, crate-digger)

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| DONE | P3 | S | haiku | low | no | W-01 |

**Files you may touch:** `reference/` (new; git-ignored by W-01), `reference/INDEX.md`, `CLAUDE.md` (one line).

## Why
The xwax source, the kernel's `snd-usb-caiaq` driver and the rekordbox `.ksy`
specs were downloaded into temp scratchpads (since deleted) and re-fetched
repeatedly. WebFetch summarises rather than returning whole files, so the
specs were fetched several times per session.

## What to change
1. Download raw files with `curl -L` (not WebFetch) into `reference/`:
   - xwax: `timecoder.c`, `timecoder.h`, `lut.c`, `player.c` (github.com/xwax/xwax).
   - Linux: `sound/usb/caiaq/audio.c`, `device.c`, `device.h` (raw.githubusercontent.com/torvalds/linux/master/...).
   - Deep Symmetry crate-digger: `rekordbox_pdb.ksy`, `rekordbox_anlz.ksy`.
2. `reference/INDEX.md`: file → upstream URL → which TurnTablet file derives from it.
3. CLAUDE.md: "Upstream sources for timecode / caiaq / rekordbox are in `reference/` (git-ignored, GPL)."

## Do NOT
- Commit `reference/`.

## Acceptance
- [x] Every file in `reference/INDEX.md` exists on disk.
- [x] `git status` does not show `reference/`.

## Implementation notes (2026-10-04, haiku)
- Files changed: reference/INDEX.md (new), CLAUDE.md (+2 lines), backlog/BACKLOG.md, backlog/tickets/W-08-local-reference-sources.md
- Build: BUILD SUCCESSFUL
- Deviations from the ticket: none
