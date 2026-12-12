---
status: accepted
---

# A Go generated file goes on the wire

Decided on 2026-12-12 with Luke, in the otherlode-go chunk 4 grilling.

otherlode-go marks every function in a file that carries Go's generated-code header (its ADR 0015). The mark travels in `ProbeLocation.origin` as `generated_by`, as this agent's marks do (ADR 0026), and a branch probe carries the mark of the function it sits in.

- **`GeneratedBy.GO_GENERATED_FILE = 14`.** One value for every Go generator: protoc-gen-go, sqlc, mockgen, stringer and the rest. The header text that names the generator is not sent.

This agent sends no Go value and needs no release. Its codec rejects the value, as it rejects the Go values of ADR 0097.

## Considered options

- **A value per generator, read from the header's free text.** Rejected: the header has no fixed form after "Code generated", so the list could never be complete, and anything outside it would be a guess.
- **One value plus the header text as a string.** Rejected: the text adds a string for redaction to classify, and the generator is named on the first line of the file the probe already names.

## Consequences

- A server whose bindings predate this schema reads the value as a generator it does not name. It stores the value as sent and never judges the function.
