---
status: accepted
---

# A Go loop body and an error return go on the wire

Decided on 2026-12-11 with Luke, in the otherlode-go chunk 3 grilling.

otherlode-go counts branch sites from Go source (its ADR 0012) on this agent's messages. Two facts it reports have no value yet.

- **`BranchRole.LOOP_BODY = 5`.** The outcome of a loop whose body ran, counted at the top of each iteration. The site's condition is the loop's header, such as `i < n` or `range items`. A `range` loop has no condition that is true or false, so `FALL_THROUGH` would misread it.
- **`RoutineKind.ERROR_RETURN = 4`.** The side of a Go error check that only passes the error up (otherlode-go ADR 0013). It is routine for the reason ADR 0046 gives: when it never runs, no error was seen. `THROW_ONLY` also covers a Go block that only panics with the error.

This agent sends neither and needs no release.

The grilling also agreed a `go_package_name` field on `ClassLocation`, the name in a Go class's `package` clause. It is left out: the server names a type in a signature by the last element of its import path, and most of those types belong to other packages, which one class's own package name does not cover.

## Considered options

- **`FALL_THROUGH` with an invented condition for a `range` loop, such as `len(items) > 0`.** Rejected: the condition would not be the source, and it is wrong for a channel or an iterator function.
- **Reusing `THROW_ONLY` for an error return.** Rejected: the server and the UI would describe it as throwing.

## Consequences

- A server whose bindings predate this schema reads `ERROR_RETURN` as a kind it does not know, which server ADR 0106 makes unjudged, and `LOOP_BODY` as a role it does not know, which reads as an outcome that never ran.

## Amended on 2026-12-12: the packages as a list

ADR 0099 adds the Go package names as a list on `ClassLocation`, one entry for each package a class's signatures name and one for its own.
