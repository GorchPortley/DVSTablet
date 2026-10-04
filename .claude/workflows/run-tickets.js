export const meta = {
  name: 'run-tickets',
  description: 'Implement TurnTablet backlog tickets one at a time with cheap agents (each ticket on its own Model column), one git commit per ticket, stopping at the first failure',
  whenToUse: 'Batch-implement backlog tickets unattended. args: ["T-001","T-002"] | "T-001 T-002" | {next: 3} | {ids: [...], includeHardware: true, allowOpus: true, review: false}',
  phases: [
    { title: 'Plan', detail: 'haiku reads BACKLOG.md and picks tickets' },
    { title: 'Implement', detail: 'one agent per ticket, sequential, model from the ticket' },
    { title: 'Review', detail: 'sonnet checks the commit against the ticket (risk medium/high only)' },
  ],
}

const ROOT = 'C:\\Users\\Adrian\\Documents\\Projects\\DVSTablet'
const opts = Array.isArray(args) ? { ids: args }
  : typeof args === 'string' ? { ids: args.split(/[\s,]+/).filter(Boolean) }
  : (args || {})
const ids = opts.ids && opts.ids.length ? opts.ids : null
const next = opts.next || 3

// ---------- Plan ----------
phase('Plan')
const PLAN_SCHEMA = {
  type: 'object',
  properties: {
    git: { type: 'boolean' },
    tickets: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          id: { type: 'string' }, title: { type: 'string' },
          model: { type: 'string', enum: ['haiku', 'sonnet', 'opus'] },
          risk: { type: 'string' }, needs_hardware: { type: 'boolean' },
          status: { type: 'string' }, deps_met: { type: 'boolean' },
        },
        required: ['id', 'title', 'model', 'risk', 'needs_hardware', 'status', 'deps_met'],
      },
    },
    skipped: { type: 'array', items: { type: 'string' }, description: 'id + reason for each excluded ticket' },
  },
  required: ['git', 'tickets', 'skipped'],
}

const plan = await agent(`In ${ROOT}: run "git rev-parse --is-inside-work-tree" to learn whether this is a git repo, then read backlog/BACKLOG.md. Read nothing else and modify nothing.
${ids ? `Return exactly these tickets, in this order: ${ids.join(', ')}.`
      : `Return the next ${next} tickets, in table order, whose Status is TODO and whose "Depends on" tickets are all DONE or VERIFIED (a ticket earlier in your returned list counts as satisfying a later one's dependency).`}
${opts.includeHardware ? '' : 'Exclude tickets whose HW column is "yes" (keep "tab" and "no"); list each in skipped.'}
${opts.allowOpus ? '' : 'Exclude tickets whose Model is opus; list each in skipped.'}
For each returned ticket give id, title, model, risk, needs_hardware, current status, and deps_met (true if every dependency is DONE/VERIFIED or earlier in your list).`,
  { label: 'plan', phase: 'Plan', schema: PLAN_SCHEMA, model: 'haiku', effort: 'low' })

if (!plan) return { stopped: 'Planner failed.' }
if (!plan.git && !(ids || []).includes('W-01')) {
  return { stopped: 'This folder is not a git repo, so a bad change could not be undone. Run W-01 first: /do-ticket W-01', skipped: plan.skipped }
}
log(`Plan: ${plan.tickets.map(t => `${t.id}(${t.model})`).join(' → ') || 'nothing to do'}${plan.skipped.length ? ` | skipped ${plan.skipped.length}` : ''}`)

// ---------- Implement, strictly one at a time ----------
const RESULT_SCHEMA = {
  type: 'object',
  properties: {
    status: { type: 'string', enum: ['DONE', 'NEEDS-HW-TEST', 'BLOCKED'] },
    build_ok: { type: 'boolean' },
    committed: { type: 'boolean' },
    files_changed: { type: 'array', items: { type: 'string' } },
    report: { type: 'string', description: 'the step-6 report from the protocol' },
    hardware_test: { type: 'string', description: 'verbatim from the ticket if NEEDS-HW-TEST, else empty' },
  },
  required: ['status', 'build_ok', 'committed', 'files_changed', 'report', 'hardware_test'],
}
const REVIEW_SCHEMA = {
  type: 'object',
  properties: {
    ok: { type: 'boolean' },
    problems: { type: 'array', items: { type: 'string' } },
  },
  required: ['ok', 'problems'],
}

const results = []
let stoppedAt = null
for (const t of plan.tickets) {
  if (t.status !== 'TODO') { results.push({ id: t.id, status: 'SKIPPED', report: `status is ${t.status}` }); continue }
  if (!t.deps_met) { stoppedAt = `${t.id}: dependencies not met`; break }

  const r = await agent(`Implement backlog ticket ${t.id} in ${ROOT}.
Read .claude/skills/do-ticket/SKILL.md and follow it exactly. CLAUDE.md is already loaded and holds the build command and the hard rules.
You are running unattended in a batch: never wait for an answer. Wherever the protocol says to stop and ask, mark the ticket BLOCKED with the question as the note instead.
Return the structured result; "report" is the protocol's step-6 report.`,
    { label: `${t.id} (${t.model})`, phase: 'Implement', schema: RESULT_SCHEMA, model: t.model })

  if (!r) { stoppedAt = `${t.id}: agent died or was skipped`; results.push({ id: t.id, status: 'UNKNOWN' }); break }
  results.push({ id: t.id, ...r })
  if (r.status === 'BLOCKED' || !r.build_ok) { stoppedAt = `${t.id}: ${r.status}${r.build_ok ? '' : ' (build failed)'}`; break }

  if (opts.review !== false && t.risk !== 'low' && r.committed) {
    const rv = await agent(`In ${ROOT}, review the most recent commit (git show HEAD) against backlog ticket ${t.id} (backlog/tickets/${t.id}-*.md).
Check only: (1) every change is inside the ticket's "Files you may touch" (backlog/ files excepted); (2) the "What to change" steps were applied; (3) nothing in the ticket's "Do NOT" list or CLAUDE.md's Hard rules was violated; (4) no unrelated edits, reformatting or version bumps. Do not modify anything.`,
      { label: `review ${t.id}`, phase: 'Review', schema: REVIEW_SCHEMA, model: 'sonnet', effort: 'medium' })
    results[results.length - 1].review = rv
    if (rv && !rv.ok) { stoppedAt = `${t.id}: review found problems — inspect before continuing (git show HEAD; revert with git revert HEAD)`; break }
  }
}

const hw = results.filter(r => r.status === 'NEEDS-HW-TEST').map(r => `${r.id}:\n${r.hardware_test}`)
return {
  done: results.filter(r => r.status === 'DONE' || r.status === 'NEEDS-HW-TEST').map(r => r.id),
  stoppedAt,
  skipped: plan.skipped,
  hardwareTests: hw,
  results,
}
