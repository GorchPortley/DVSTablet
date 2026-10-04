# How to work the backlog cheaply

Opus did the expensive part once: it reviewed the codebase, spot-checked the
key findings against the code, and wrote **43 tickets** that a cheaper model can
carry out without re-deriving anything. Every ticket starts with a premise
check, so an agent stops (BLOCKED) rather than "fixing" something that isn't
broken. Your job is dispatcher and hardware tester.

## The loop (one ticket ≈ one short Sonnet or Haiku session)

1. Open a **new** Claude Code session in `DVSTablet`. In the model picker,
   choose the model in the ticket's *Model* column (Haiku or Sonnet).
2. Type: `/do-ticket next` — or a specific one: `/do-ticket T-005`.
3. The agent reads only that ticket and the files it names, makes the change,
   builds, updates `BACKLOG.md`, and replies in ≤8 lines.
4. **Start a new session for the next ticket.** Do not keep one long session —
   see "Why it's cheap" below.
5. At each **Checkpoint** in `BACKLOG.md`, run `/ship`. It drops
   `TurnTablet-0.NN.apk` in your Dropbox and lists in `backlog/SHIPPED.md`
   which hardware tests to run with that build.
6. Test on the tablet. Pass → change that row's Status to `VERIFIED`.
   Fail → set it back to `TODO` and add a line under the ticket's
   implementation notes saying what you heard or saw.

Start with **Wave 0** (git, build script, key backup). W-01 (git) matters most:
afterwards every ticket is one commit, so a bad change is undone with
`git revert <commit>`.

## Running several tickets unattended

After W-01, in a fresh session (any model) type:

```
Run the run-tickets workflow with {"next": 3}
```

It plans with Haiku, then implements each ticket **one at a time** with the
model from its row, commits each one, and stops at the first failure. Tickets
marked medium/high risk get a short Sonnet review of the commit. Hardware
tickets and Opus tickets are skipped unless you add `"includeHardware": true`
or `"allowOpus": true`. You can also name tickets: `{"ids": ["T-005", "T-014"]}`.

Cost per ticket is about one cheap session, so 3 at a time is a sensible
batch. Read the summary it returns before running the next batch. If Claude
says there is no workflow by that name, say instead: *"Run the workflow script
at `.claude/workflows/run-tickets.js` with args `{"next": 3}`"*.

## Picking a model

| Ticket says | Use | Why |
|---|---|---|
| haiku | Haiku | Mechanical: one file, exact steps, no threading |
| sonnet | Sonnet | Normal fixes; the ticket has the design and a code sketch |
| opus | Opus | Only for USB timing or tricky lock-free code (none in the current list) |

Escalate a ticket to the next model up only if it comes back `BLOCKED` for a
reason that is not "the code changed": e.g. "could not make it compile".

## When an agent reports BLOCKED

The ticket gets a dated **Blocked** note. Either:
- fix the ticket text yourself if it is obvious (wrong file, renamed function), or
- ask a strong model once: *"Rewrite ticket T-0xx given its Blocked note. Do not implement it."* That is a short, cheap PM step, not a coding session.

## Adding new work

Drop a one-liner in `backlog/INBOX.md`. When a few have piled up, ask a strong
model to "turn the INBOX items worth doing into tickets using the existing
ticket template". Implementation then goes back to cheap models.

## Why it's cheap (from your own session history)

- Your past sessions were single conversations that ran for days. Every tool
  call re-read **700-800k tokens** of old context, and resuming after a usage
  limit cost up to **1.25M tokens** before any work started. A fresh session
  per ticket starts at a few thousand tokens plus `CLAUDE.md`.
- `CLAUDE.md` now holds the facts each session used to rediscover: build
  command, adb serial, logcat tag, the one-USB-port constraint, settled audio
  experiments, and rules that have broken the build before.
- `/do-ticket` makes the agent read one ticket and a few file regions instead of
  exploring a 10k-line codebase.
- Builds print only errors; `tools/tt.py` (W-04) replaces long adb strings and
  screenshots with short text output.

## What's where

| Path | What |
|---|---|
| `CLAUDE.md` | Project brief every session loads automatically |
| `backlog/BACKLOG.md` | The ordered list and status of every ticket |
| `backlog/tickets/` | One self-contained ticket per file |
| `backlog/INBOX.md` | Unticketed findings and ideas |
| `backlog/SHIPPED.md` | What went into each Dropbox build, what to test |
| `backlog/recovered-tools/` | Measurement scripts rescued from deleted sessions (moved to `tools/measure/` by W-05) |
| `.claude/skills/do-ticket/` | The implementer protocol (`/do-ticket`) |
| `.claude/skills/ship/` | Build + Dropbox delivery (`/ship`) |
| `.claude/agents/ticket-worker.md` | A Sonnet subagent that runs one ticket |
| `.claude/workflows/run-tickets.js` | Batch runner (see above) |

## Ticket template (for new tickets)

```
# T-0NN: <imperative title>

| Status | Priority | Size | Model | Risk | Needs hardware | Depends on |
|---|---|---|---|---|---|---|
| TODO | P0-P3 | XS-L | haiku/sonnet/opus | low/medium/high | no/tablet only/yes | — |

**Files you may touch:** ...

## Why
Problem, with file:line, a quoted code anchor, and the concrete failure.

## What to change
1. Numbered, concrete steps. Code sketch for anything non-trivial.

## Do NOT
- Scope limits and traps.

## Acceptance
- [ ] Checkable criteria.

## Verify
- How to check without hardware.

## Hardware test (Adrian)
1. Only if needed: what to press, what to listen for.
```
