---
status: accepted
---

# A run names its platform, and a Go class names its kind

Decided on 2026-12-10 with Luke, in the otherlode-go chunk 2 grilling.

The Go agent, otherlode-go, sends the same messages as this agent. The server has to know which runtime's facts a run can carry: a Go run has no class listing, no class that fails to load and no verifier. `ResourceAttributes` gains `Platform platform = 12`. `PLATFORM_UNSPECIFIED`, the zero value, means JVM, so this agent sends nothing new and needs no release for it.

A Go class is either a named type (`example.com/shop/orders.Service`) or one source file's free functions (`example.com/shop/orders/place.go`). `ClassLocation` gains `GoKind go_kind = 8`, with `GO_KIND_NONE`, `GO_TYPE` and `GO_FILE`, so the server can show a file as its file, as it shows a Kotlin file facade.

## Considered options

- **A string `language`, as OpenTelemetry's `telemetry.sdk.language`.** Rejected: the server judges on it, and free text turns a typo into a new platform. "Platform" also fits a JVM run whose classes came from Kotlin or Scala.
- **No field, with the server guessing Go from the names.** Rejected for the reason server ADR 0035 rejected guessing a Kotlin facade: the agent knows the fact.
- **The server guessing a Go file from its name and `source_file`.** Rejected: a Go package can live in a directory named like a file, such as `place.go`.

## Consequences

- A server or collector whose bindings predate this schema strips `platform` and `go_kind`, and judges nothing from the run. The server's bindings move before any Go run counts.
