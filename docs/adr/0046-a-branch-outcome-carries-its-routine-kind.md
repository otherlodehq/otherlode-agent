---
status: accepted
---

# A branch outcome carries its routine kind

Decided on 2026-09-26 in a grilling session with `otherlode-server` (server ADR 0039). This revises the last consequence of ADR 0025, and of ADR 0037, which left this call to the collector.

Some outcomes the adopter wrote are real but not worth a person's time when they never run. In the demo, four of the six conditions listed as never hit are null paths in `totalParam`: `query ?: return 0.0`, `?.getOrNull(1)`, `value?.toDoubleOrNull()` and `?: 0.0`. A backend sees only the condition text, and from text it would have to guess: a hand-written `if (x == null) throw …` reads like the compiler's own check. The agent reads the bytecode, where these shapes are exact. So the agent classifies each outcome, and the backend judges.

## The design

- `BranchOutcome` gains `RoutineKind routine = 7`, with `ROUTINE_KIND_NONE = 0` and three kinds. The agent sets it on each kept outcome.
- `NULL_DEFAULT`: the null side of a null check (`IFNULL`, `IFNONNULL`, or a compare against the `null` constant), when its path calls nothing before it rejoins the other path or leaves the method. It only yields null, a constant, or an early return. `value?.toDoubleOrNull()` on its null side, `?: 0.0` and `?: return 0.0` are routine. `?: loadFromDb(key)` runs a call, so it is not. The non-null side yields the value itself, so it is never `NULL_DEFAULT`. The rule applies to null checks only. `if (discounted > 100.0) total = 100.0` also calls nothing, but it is the adopter's logic.
- `THROW_ONLY`: an outcome whose path only builds an exception and throws it. The path may create the exception, build its message, and call the exception's constructor. Any other call, such as a log line, means it is not routine. This covers a `lateinit` check, the throwing `else` of an exhaustive `when`, `?: throw …`, `?: error("…")`, and a hand-written guard such as `if (amount < 0) throw BadRequest()`. A throw that never fired is a guard that held, not code to delete.
- `FINALLY_COPY`: an outcome of a site inside the exception-path copy of a `finally` body. That is a catch-any handler that ends by rethrowing what it caught, holding a copy of code the normal path also runs. Sites in an ordinary `catch` block are not routine: error handling that never ran can be a real lead.
- A site keeps its `site_index`, key and condition as before. Only the outcome carries the kind, so one side of a site can be routine and the other not.

## Considered options

- The backend classifies from the condition text. Rejected: text cannot tell a compiler's check from a hand-written one, and it cannot see what a path calls.
- No probe for routine outcomes, as ADR 0025 does for library copies. Rejected: a null path that never runs is still a fact (the value is never null), and a person may want it later. ADR 0026 kept generated methods' probes for the same reason.
- Every null side of `?.` and `?:` is routine. Rejected: `cache[key] ?: loadFromDb(key)` never taking its null side means the cache always hits, which is worth knowing.
- One `routine` flag with no kind. Rejected: a person who sees an outcome left out should see why.

## Consequences

- `!!` compiles to a call on current kotlinc, so it has no site. An older compiler's throwing branch is `THROW_ONLY`.
- The classification reads the path's instructions up to where it rejoins or leaves, so it runs where the guard analysis already walks the method's control flow.
- Refined in a review on 2026-10-03, each after a failing test. `FINALLY_COPY` needs a normal-path twin, a tracked site with the same opcode on the same line outside every `finally` handler: a `try` that can only leave by an exception has no normal-path copy, and its handler's copy is the adopter's only one. `THROW_ONLY` needs the throw to leave the method: a throw a typed handler in the same method catches leads to that handler's code, unless every path through the handler ends in a throw (a rethrow, or a wrap and throw), and a path that returns, falls out of the `try`, or goes round a loop again means the method carries on. A `FINALLY_COPY` twin must also share the condition's lead-up, so another condition on the same line is no twin. `NULL_DEFAULT` excludes `IINC`, as it already excluded other arithmetic: a null side that counts is the adopter's logic.
- Amended on 2026-10-03 by ADR 0052: the shapes this record reads are read from the class file, not the received bytes, so an earlier transformer such as JaCoCo leaves them unchanged.
- Amended on 2026-11-25: `FINALLY_COPY` also covers the cleanup a compiler writes for try-with-resources, found by the handler's exact shape and with no twin. A shape match marks the code as the compiler's, so the twin's job of keeping the adopter's only copy listed does not apply, and a body such as `while (true)` has no normal-path copy to pair with. Every site in a matched handler is `FINALLY_COPY` on every outcome.
  - javac 11 and later: a handler typed `java/lang/Throwable` whose code is `astore t; aload r; ifnull L; aload r; invoke close()V; goto L`, with a second `Throwable` handler over that `aload r; invoke close` pair whose code is `astore x; aload t; aload x; invokevirtual Throwable.addSuppressed`, and then `L: aload t; athrow`. Without this, each such resource listed one condition, "the resource was non-null when the body threw", until the body first threw.
  - ECJ 3.46: an `any` handler that opens with ECJ's suppressed-exception merge (`astore s; aload p; ifnonnull; aload s; astore p; goto; aload p; aload s; if_acmpeq; aload p; aload s; invokevirtual Throwable.addSuppressed`), then any cleanup copies of the enclosing resources, then `aload p; athrow`. Also an `any` handler of the form `astore t; aload r; ifnull; aload r; invoke close()V; aload t; athrow` that lies inside such a merge handler's range.
  - Only source that compiles to these bytes matches, which is a hand-written try-with-resources. A hand-written `catch (Throwable t) { if (r != null) r.close(); throw t; }` has no nested `addSuppressed` handler and stays ordinary. The same-line twin rule for `any` handlers is unchanged.
  - Rejected: a twin matched on the same local and `close()` across lines, since `while (true)` bodies and a try-with-resources inside a `finally` body's normal copy have none. Rejected: every `catch (Throwable)` that rethrows as a finally handler, since `catch (Throwable t) { if (tx != null) tx.rollback(); throw t; }` would fold although a rollback that never ran is a lead. Rejected: a new kind such as `RESOURCE_CLOSE`, a new value in the released wire enum for what is an implicit `finally`.
