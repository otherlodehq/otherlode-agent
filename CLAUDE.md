# Otherlode agent

A Java agent that finds code a running JVM app never exercises. It reports
observations to the server, straight or through a collector. The server
decides what is dead.

Read the code for how something works. This file holds rules, not a
description of the design, so it cannot go stale about the code.

## Where to look

- `docs/adr/`: why each decision was made, with the options rejected. Read
  the ADR before changing what it decided. Amendments sit at the end of a
  record, so its opening can describe a design later replaced.
- `AGENT-STATUS.md` in `otherlode-server`, which is private: what is in
  flight, parked or known to be wrong. This repo is public, so open work
  and plans go there, never here.
- `CONTEXT.md`: the glossary. Use its terms with its meanings.
- `docs/site/`: the customer docs, synced to otherlode.dev per release. A
  page's file name is its URL, so never rename one. The pages:
  - `attach`, `configuration`: getting the agent running, every option.
  - `methods-and-branches`, `endpoints`, `classes`, `dependencies`,
    `call-graph`: what the agent records and reports.
  - `testkit`, `testkit-api`, `test-runs`: testing against the agent.
  - `compatibility`, `overhead`, `data-sent`, `how-it-works`,
    `troubleshooting`: running it in production.

## Invariants

A change that breaks one of these needs an ADR first.

- **No silent absence.** Anything the agent does not count is reported as
  such. A fatal problem disables the agent entirely: a missing instance is
  visible, a zero-hit one reads as dead code.
- **A woven class loads, fails and reflects as the unwoven class does,
  apart from counting.** Keep received frames; never recompute one.
- **Shape comes from the class file**, not the received bytes, so other
  agents never change a result.
- **The hot path is one array increment.** No lock, map, allocation or
  atomic on a probe hit.
- **Nothing is published before it is confirmed.** The wire has no
  retraction.
- **The agent reports observations.** Thresholds and "dead" belong to the
  server.
- **Inlined code is Java and names no `kotlin.*` type.** The shaded jar
  relocates the Kotlin stdlib; `verifyAgentJar` fails the build on one.
- **Wire changes are additive**, checked by `buf breaking`. A new field
  needs the collector's bindings bumped, since its redaction strips fields
  it does not know.
- **Compiler shapes are recognised by exact body per read release.**
  Anything else is an unread shape, never a guess.
- **The testkit's public API only grows**, pinned by its ABI dump.

## Rules for a change

- **Test first.** Write a failing test that pins the intended behaviour,
  then implement, then refactor. For the instrumentation tiers, whose
  behaviour shows only once bytecode is woven, write an integration test
  that weaves a small fixture class and asserts on its probe hits.
- **Every code change gets an independent review before it lands on
  master.** A reviewer that did not write the change reads the diff and
  the code it touches, without the author's reasoning, and looks for
  bugs. Fix or answer each blocking finding before the change lands. A
  change to docs, the status file, an ADR or a copy guide alone needs none,
  and nor does a code edit with no behaviour in it, such as a typo or a
  rename inside one file.
- **A skill's process for building code applies too.** When a loaded
  skill prescribes how code is built and reviewed, such as `power-mode`'s
  review loop, follow it. It adds to the review rule above and never
  replaces it.
- **Docs follow behaviour, not every code change.** A change that adds
  behaviour a customer can see or set, or modifies behaviour a `docs/site`
  page documents, updates that page in the same commit. A refactor, a fix
  that restores documented behaviour, or an internal change needs none.
- **Docs voice and style.** Customer docs follow the `copy-style` skill's
  `docs.md`.
- **Run what a doc tells a reader to do.** A change to a how-to or a
  technical doc is done only after you run every command, step and check
  it describes and see the result it promises: the output, the log line,
  the page. When a step cannot run as written, such as a host or a release
  that does not exist yet, run the nearest local stand-in and name each
  substitute in the reply. Where the result differs, fix the doc. Reading
  the code is not enough.
- **Releases are deliberate.** Never cut a release or push a `v*` tag
  unless a maintainer asks.
- **No session ids or links in commit messages.** A commit message never
  carries a `Claude-Session` line, a session link or a session id.

## Comments

- **Code comments are rare.** Write one only for a hard constraint or
  surprising consequence that the code and its tests cannot convey. Keep
  it to one line where it fits, and never more than three. Never restate
  what the code does. Never explain why a choice was made or why one
  construct was picked over another (e.g. "use X, not Y"). That reasoning
  goes in an ADR.
- **KDoc/Javadoc goes on public types and functions only.** A `private`
  or `internal` declaration, a member of one, and test code get none. The
  rule above covers them.
- **A doc comment states the contract and stops.** Say what it does or
  returns, what the caller must supply, and any edge a caller would get
  wrong. Most fit in one to three lines. Leave out design history,
  rejected options, how the body works and who calls it.
- **A doc comment describes its own declaration.** It makes no claim
  about what another component does (the agent, collector, server or a
  framework), and it does not list rules or cases as if the list were
  complete: the code and its tests hold the full rules. A code comment
  may still name a value another component requires, as a hard
  constraint.
- **No comment or doc comment cites an ADR.** It says what the code
  does or must do. The reasons stay in the ADR.
- Run the `unslop` skill over any comment before treating it as
  finished: no em dashes, no stock AI phrasing ("crucial," "seamless,"
  "robust," "leverage"), no sentence that restates the code.
- Never describe code relative to time ("now," "currently," "previously
  did X," "new in this change"). Say what the code does; git holds when.
  The status file is the exception, since a tracker is about state.
