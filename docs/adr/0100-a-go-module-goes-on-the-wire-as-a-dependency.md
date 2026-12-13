---
status: accepted
---

# A Go module goes on the wire as a dependency

Decided on 2026-12-13 with Luke, in the otherlode-go chunk 5 grilling.

otherlode-go reads the binary's module list from its build info and sends each dependency module as a `DependencyLocation` (its ADR 0017). The existing messages fit, with a module path as the artifact and no group.

- **`DependencyIdentitySource.GO_MODULE = 4`.** The identity is a Go module path from the build info, in `artifact_id`, with `group_id` empty.
- **`DependencyDiscoverySource.BUILD_INFO = 3`.** The dependency was listed from the binary's build info at startup.
- A Go agent's `referenced_classes` name package import paths, and `ExternalClass.class_name` maps such a path to its module.

This agent sends neither value and needs no release. Its codec rejects both, as it rejects the Go values of ADR 0097 and ADR 0098.

## Considered options

- **Reuse `FILENAME` and `STARTUP_CLASSPATH`.** Rejected: a server could not tell a Go module from a jar whose file name had no group, and the JVM's load-based statuses would apply to a module that has no loads.
- **Split the module path into a group and an artifact.** Rejected: a module path has no group, and splitting it at a slash is a guess no Go tool makes.

## Consequences

- A server whose bindings predate this schema reads both values as unknown. It stores what it can and makes no Go-specific judgement.
- A dependency's cross-instance identity is its group and artifact pairs, without the identity source. A Go module whose path has no slash or dot, such as a workspace module `shared`, and a jar identified by its file name as `shared` in the same service are one dependency. Accepted: a module path almost always has a dot or a slash.
