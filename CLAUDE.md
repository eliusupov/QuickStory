# QuickStory — the owner's own MapleStory server

A private MapleStory server, descended from HeavenMS/OdinMS. Java, ~2,900 tests, a MySQL database
under Liquibase, and the game's own `.wz` data tree. **The owner plays on it.** That is the point of
the project and the constraint on everything in it.

**Current state:** the GMS v84 port is complete. Normal work happens on `master`; the workflow below
applies to every new task.

## How work gets done — read `docs/work-plan/WORKFLOW.md`

**Simple tasks are direct:** no ledger row, spec, ticket, review, `/implement`/custom agent, tier,
or delegation. The orchestrator edits, runs proportionate deterministic checks, and commits the
task changes. Simple means an exact owner outcome that is localized, mechanical, reversible,
low-blast-radius, and needs no research or design judgment.

Everything else defaults to **owner's task → ledger → `/implement` → done.** Spec, tickets and
independent `/code-review` remain opt-in. Implement agents commit their work; requested reviewers
commit their fixes; the orchestrator commits only the ledger for this normal workflow. Every row
names its agent.

Never classify DB/schema/Liquibase, client/WZ/binary writes, packets/protocol/buff masks,
auth/security, concurrency/persistence, dependency/build/architecture, destructive or human-gated
work as simple. Uncertainty promotes the task to the normal workflow before edits. The owner may
explicitly request planning or review. No workflow shortcut waives evidence rules or hard safety
constraints.

## The rule for v84-era behavior

For v84 behavior, ask: **is it in the v84 data?** If yes, the server should support it. If no, do
not call it a v84 parity gap. The owner: *"i want feature parity to v84 only."*

Exception, and it is labelled as one: a handful of v83-legacy defects are ticketed at the owner's
request. They are marked `v83 legacy` and must never be relabelled as parity gaps.

## Bots: every number comes from the real client

Bots must be indistinguishable from a real v84 client. Every number that shapes what a bot does or
sends - attack speed and delays, animations and stances, range and hit boxes, movement and jump
physics, packet cadence, reactions - comes from the v84 client binary, the WZ data, or the owner's
recorded real-client packets (`logs/client-truth.log`). Never a guess, a round number or a tuning
knob. Each such number gets a test against recorded client data. The owner: *"This is a given."*

**Bots are CPU-optimized, on every job.** Thousands run at once: per-tick work stays cheap (no
per-tick scans of maps, bags or markets; count, cache or reuse what is already tracked). A change
that adds per-tick cost says so and how much.

## Where the state lives — read these, do not re-derive them

| file | what it answers |
|---|---|
| `docs/RESTORE.md` | **new PC / lost PC:** what is in git, what is on Google Drive, how to restore and refresh the backup |
| `docs/work-plan/WORKFLOW.md` | **how any work gets done here.** Spec, tickets, agent tiers, who commits |
| `docs/work-plan/TICKET-LEDGER.tsv` | **the work queue.** What is done, what is next, what is blocked, and which agent runs each row |
| `docs/work-plan/tickets/NN-*.md` | one ticket each, with ids, precedent and acceptance criteria |
| `docs/work-plan/V84-REMAINING-SPEC.md` | why the remaining work exists |
| `docs/work-plan/SOURCES.md` | **what may be cited as evidence, and the traps this project has hit** |
| `docs/work-plan/V84-COVERAGE.md` | what v84 added vs what we carry, computed from `add-list/` |
| `docs/work-plan/ORCHESTRATOR-PROMPT.md` | how to run this project as an orchestrator |
| `docs/work-plan/AUTONOMY.md` | how to run the ticket queue unattended |
| `docs/work-plan/BOT-COMPANION.md` | **AI companion bots** (branch `bot-companion`): goal, owner rules, architecture, recipe for adding a class |
| `docs/work-plan/MASTER-CHECKLIST.md` | **the bot-world work list** (trade, market, LLM, social, perf): owner decisions and what's done; read with `GMS-2005-PLAYER-BRIEF.md` |

Everything above is regenerable or hand-maintained on purpose. **Do not create a new tracker.** Four
disagreeing status files were consolidated once already.

## Evidence rules

- **Never invent** a rate, a dropper, a coordinate, a script's behaviour, or a value. Copy a real
  analogue row and name it in the changeSet header.
- **Read the whole quest** — pre-accept text, objective, dialogue. A mob token is not a drop table.
- **Check `git log` before calling anything a defect.** Several "gaps" were deliberate removals.
- **A claim in a tracker is not evidence.** Verify against the tree. Tickets have been wrong,
  including one that proposed a fix already applied and cited its own fix commit as precedent.
- Per-AP HP/MP gain is **server-side and provably absent** from all client data. Settled; do not
  re-ask.

## Hard constraints

- **Layout.** `D:\games\MapleStory\` holds the owner's **v83 HD client** at its root (`*.wz`,
  `MapleStory.exe`) *and* the server repo at `D:\games\MapleStory\Server\Cosmic`. `D:\games\MSv84\`
  holds the v84 side: `client\`, `client-hd\`, `opcodes\`, `bypass\`, and the Ezorsia fork.
- **Read-only, never write:** the client files at the ROOT of `D:\games\MapleStory\` (not
  `Server\`, which is the repo), `D:\games\MSv84\client\`, `D:\games\dreamms\`, and
  `D:\games\MapleStory\Server\porting-resources\wz-data\v84\` — the pristine v84 carve.
  Exception authorized by the owner on 2026-09-28: update the v84 client's
  `D:\games\MapleStory\edits\redirect.ini` and install `00-config-ip.dll` so `config.ini`
  controls the Hamachi redirect. This exception is limited to this task.
- **Owner can't log in / client freezes or drops after picking a character = Hamachi MTU.** Hamachi resets its
  MTU to 1404 on reconnect and then drops packets over ~1350 bytes (login/map packets never arrive; ping still works,
  SSH to the laptop times out). Check: `netsh interface ipv4 show subinterfaces` (Hamachi must be 1350). Fix (admin):
  `netsh interface ipv4 set subinterface "Hamachi" mtu=1350 store=persistent`. Scheduled task `Hamachi MTU 1350`
  (SYSTEM; startup, logon, every 5 min) runs `D:\games\MapleStory\Server\tools-local\hamachi-mtu.ps1` to keep it;
  if the task is missing, re-register it elevated with the full powershell.exe path. Not a server bug: don't restart.
- **The repo is `D:\games\MapleStory\Server\Cosmic`**, branch `master`. The completed v84 migration
  worktree is historical; do not use it for new work.
- **No worktrees, no repo copies, ever** (owner, 2026-12-17), unless he asks. One checkout, one branch per feature at most
  (default `master`). Parallel agents share the checkout and use `-Dbuild.dir=target-<name>`.
- **Work on `master`, and always push after committing** (`git push`, never `--force`); do not ask. Never merge, rebase or reset it without the owner asking in those words.
- **Never launch a game client** — it rewrites a shared registry key.
- **Paid LLM (Muse Ember, Meta Model API): no money is spent without the owner's yes.** Every LLM feature has a
  minimal daily budget in `docs/work-plan/BOT-LLM-PLAYER-INTERACTION.md` section 9. A feature needs more, a new
  feature needs a budget, or an agent/test wants a live paid call: ask the owner first, with the amount. Tests never
  reach the paid API; only an explicitly run `eval` does, inside its own cap.
- **Stopping the server:** always `powershell -ExecutionPolicy Bypass -File tools/stop-server/stop-server.ps1` (System.exit via an attach agent: the shutdown hook saves everyone, returns once the process is gone). Never Ctrl+C via AttachConsole: the console ignores it. Start only after it returns.
- **Changesets and resources ship INSIDE the jar.** A restart without `./mvnw -o package` applies
  nothing. Verify a change landed in the **database**, not in the log.
- **No ad-hoc scans of `bot_event` (8.8 GB) on the live DB while the server runs:** a 2-17 min scan starves MySQL and freezes the server (2026-12-18 07:24). Use the `id`/`char_id,at`/`kind` indexes with a LIMIT, or ask.
- **SELECT-only** on MySQL from agents (`cosmic`, root/root). Changes go through a new Liquibase
  changeSet. Never edit an applied changeSet.
- Never `git add -A`, never a bare `git stash` or `git reset`. Explicit pathspecs only.
- **Parallel agents collide on `target/`.** Either forbid maven in the fan-out, or let exactly one
  agent hold it.
- **Commit early.** Untracked files have no safety net — two agents once shared one file and 47 rows
  of work were nearly lost.
- Every character in the database is GM 2 or 6 **by design**. Never benchmark against another one.

## Working style

- **Orchestrate normal work; handle simple tasks directly.** Dispatch and verify normal work; for
  simple tasks, open only what is needed, edit, check, and commit.
- Outside simple tasks, the orchestrator reads the ledger and dispatches. Facts arrive as short
  structured reports. This is what keeps its context small.
- **Decide from the data.** The owner: *"None of them need my judgment."* Exhaust the v84 carve, the
  client binary, our tree, the database, `git log` and dated sources before asking anything.
- **Agent model and effort are picked per task** (owner, 2026-12-20): the cheapest `gp-*` agent that does the job solidly.
- **Answer the owner very short.** Bullets, no preamble, `**tldr:**` at the end. *"i cant read so
  much."* Decisions go as a short list with your pick in bold. Detail only if he asks.
- **Write short too.** Ledger cells and docs get the finding, not the transcript. One or two lines.
- **Every new feature is documented in `docs/`** (owner, 2026-12-13): in the same commit or the next, in the doc that owns its area (`docs/work-plan/BOT-*.md` for bots); a new doc only when none fits.
- **All tests are optimized for speed** (owner, 2026-12-27): simulate the least game time that proves the point, use the
  simulated clock instead of sleeps, stop as soon as the result is known, share setup, and run independent parts at the
  same time. Never by dropping a check or making its result less reliable.
- **Flag every slowdown, fix only on approval.** When a save, shutdown, startup, build or test run is
  slow, find the cause (missing index, full scan, lock waits, deadlocks) and tell the owner right away:
  "X is slow because Y; fix: Z." Start the fix only after he approves. Example: cash shop saves
  full-scanned `inventoryitems` by `accountid` (no index), so shutdown took 10+ minutes.
