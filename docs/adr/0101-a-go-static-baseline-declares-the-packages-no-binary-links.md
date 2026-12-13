---
status: accepted, amends ADR 0096 and ADR 0099
---

# A Go static baseline declares the packages no binary links

Decided on 2026-12-13 in the otherlode-go chunk 6 grilling, with otherlode-go ADR 0018 and server ADR 0110.

otherlode-go sends a `StaticBaseline` for a Go run: the classes of each in-scope package its binary did not link. A declared class needs the same Go fields a loaded class carries, so the server reads both the same way.

- **`DeclaredClass.go_kind = 10`** and **`DeclaredClass.go_packages = 11`**, the same fields `ClassLocation` carries for a loaded Go class, read the same way. `GO_KIND_NONE` and empty for a JVM class.
- **A Go baseline's `IncludeRules` hold Go import paths.** An entry with a `/` is kept, matched on path-segment boundaries. The JVM rule that drops such an entry applies to a JVM run only.
- **A Go `UnreadableClass` may name a package** by its import path. It covers every class of that package.

This agent sends no Go baseline and needs no release. Its codec ignores the new fields, as it ignores `go_kind` on `ClassLocation`.

## Considered options

- **A Go message of its own for unlinked packages.** Rejected: the static baseline already carries declared classes, unreadable classes, chunks and include rules, and the server already judges never loaded from it.

## Consequences

- A collector whose bindings predate this schema strips the new fields under redaction and marks the run `fields_stripped`. A server whose bindings predate it does not judge a run that carried them. Both are bumped before an agent sends them.
