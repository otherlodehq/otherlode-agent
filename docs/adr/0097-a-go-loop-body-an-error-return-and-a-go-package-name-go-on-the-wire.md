---
status: accepted
---

# A Go loop body, an error return and a Go package name go on the wire

Decided on 2026-12-11 with Luke, in the otherlode-go chunk 3 grilling.

otherlode-go counts branch sites from Go source (its ADR 0012) on this agent's messages. Three facts it reports have no field or value yet.

- **`BranchRole.LOOP_BODY = 5`.** The outcome of a loop whose body ran, counted at the top of each iteration. The site's condition is the loop's header, such as `i < n` or `range items`. A `range` loop has no condition that is true or false, so `FALL_THROUGH` would misread it.
- **`RoutineKind.ERROR_RETURN = 4`.** The side of a Go error check that only passes the error up (otherlode-go ADR 0013). It is routine for the reason ADR 0046 gives: when it never runs, no error was seen. `THROW_ONLY` also covers a Go block that only panics with the error.
- **`ClassLocation.go_package_name = 9`.** The name in the Go class's `package` clause. The last element of an import path is not always the package's name: `gopkg.in/yaml.v3` holds package `yaml`, and `example.com/lib/v2` holds package `lib`. Unset for a JVM class.

This agent sends none of them and needs no release.

## Considered options

- **`FALL_THROUGH` with an invented condition for a `range` loop, such as `len(items) > 0`.** Rejected: the condition would not be the source, and it is wrong for a channel or an iterator function.
- **Reusing `THROW_ONLY` for an error return.** Rejected: the server and the UI would describe it as throwing.
- **The server deriving the package name from the path.** Rejected: only the source knows it.

## Consequences

- A collector with redaction on whose bindings predate this schema strips `go_package_name` and marks the payload `fields_stripped`. A server whose bindings predate it reads `ERROR_RETURN` as a kind it does not know, which server ADR 0106 makes unjudged, and `LOOP_BODY` as a role it does not know, which reads as an outcome that never ran.
