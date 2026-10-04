---
name: do-ticket
description: Implement exactly one TurnTablet backlog ticket (T-### or W-##) from backlog/tickets as written, build, verify, and record its status. Use when the user says "do T-012", "/do-ticket W-03", "next ticket", or "work the backlog".
---

# Implement one backlog ticket

You are an implementer, not a designer. The ticket was written and verified by
a senior reviewer. Your job is to apply it faithfully, prove it builds, and
report. If the ticket looks wrong, **stop and say so** — do not improvise a
different fix.

## 0. Pick the ticket
- Argument is an ID (`T-012`, `W-03`) → open `backlog/tickets/<ID>-*.md`.
- Argument is `next` or empty → open `backlog/BACKLOG.md`, take the first row
  with Status `TODO` whose "Depends on" tickets are all `DONE` or `VERIFIED`,
  skipping rows marked Needs hardware = yes unless the user said otherwise.
- If the ticket's Model column says `opus` and you are not Opus, tell the user
  and stop, unless they explicitly told you to go ahead anyway.

## 1. Pre-flight (cheap checks, all required)
1. Every ticket in "Depends on" is `DONE` or `VERIFIED` in `backlog/BACKLOG.md`.
   If not → stop, report which.
2. If the project is a git repo (`git rev-parse --is-inside-work-tree`):
   `git status --porcelain` must be empty apart from `backlog/` files. If it
   is dirty → stop and report; someone else's work is in progress.
   If it is not a git repo and the ticket is not W-01 → warn the user once
   that there is no undo, and continue only if they said to.
3. Set the ticket's Status to `IN PROGRESS` in both the ticket header table and
   `backlog/BACKLOG.md`.

## 2. Confirm the premise
- Grep for each quoted anchor in the ticket's "Why"/"What to change". Read only
  those regions (±40 lines), not whole files.
- If the code no longer matches (anchor missing, bug already fixed, structure
  materially different) → set Status `BLOCKED`, append a dated
  `**Blocked:** <one paragraph>` note to the ticket, and stop.

## 3. Implement
- Use the Edit tool. Smallest diff that satisfies the steps.
- Touch only files listed under "Files you may touch". Needing another file is
  a reason to stop and ask, unless it is a one-line import or declaration that
  the listed change cannot compile without.
- Obey the ticket's "Do NOT" list and the Hard rules in `CLAUDE.md`
  (audio-thread rules, settled knobs, armeabi-v7a).
- No drive-by refactors, renames, reformatting, comment rewrites or version
  bumps. Spotted another problem? Append one line to `backlog/INBOX.md`
  (`- [from <ID>] <file:line> <what>`), then move on.
- Match the surrounding code's style and comment density.

## 4. Build and verify
1. Run the standard build from `CLAUDE.md` (or `tools/build.ps1` if it exists).
2. If it fails because of your change, fix it. If it still fails after 3
   attempts, or fails for reasons unrelated to your change → `BLOCKED` with the
   first error lines in the note.
3. Run every item under "Verify". If `tools/test.ps1` or a `:app:testDebugUnitTest`
   task exists, run it too.
4. Tick the acceptance-criteria boxes you actually satisfied (`- [x]`). Leave
   unticked any you could not check, and say why in the report.

## 5. Record
- Status → `DONE` if "Needs hardware" is no, otherwise `NEEDS-HW-TEST`.
  Update both the ticket header table and the row in `backlog/BACKLOG.md`.
- Append to the ticket:
  ```
  ## Implementation notes (<date>, <model>)
  - Files changed: ...
  - Build: BUILD SUCCESSFUL
  - Deviations from the ticket: none | <what and why>
  ```
- If git exists: `git add -A` then
  `git commit -m "<ID>: <ticket title>"` (append the attribution trailer your
  environment specifies, if any). One commit per ticket.

## 6. Report to the user (≤8 lines)
```
<ID> <DONE|NEEDS-HW-TEST|BLOCKED> — <title>
Changed: <files>
Build: <result>
<If NEEDS-HW-TEST: the ticket's hardware test, verbatim>
<If BLOCKED: the reason, one sentence>
Next: <next TODO ticket ID whose deps are met>
```
Do not build/ship an APK for Adrian unless asked — that is `/ship`.
