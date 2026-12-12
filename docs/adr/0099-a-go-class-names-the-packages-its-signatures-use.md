---
status: accepted, amends ADR 0097
---

# A Go class names the packages its signatures use

Decided on 2026-12-12 with Luke, in the otherlode-go chunk 4 grilling.

A Go probe's descriptor names each type by its full import path. Go source names a type by its package's name, from the package's `package` clause, and the import path does not always end with that name: `gopkg.in/yaml.v3` is `yaml`, `math/rand/v2` is `rand`. ADR 0097 left out a field for the class's own package name, because most types in a signature belong to other packages.

- **`ClassLocation.go_packages`**, a repeated `GoPackage` with `import_path` and `name`. It lists the class's own package and each package its probes' descriptors name, each once (otherlode-go ADR 0016). It is empty for a JVM class.

This agent sends no Go class and needs no release. Its codec ignores the field, as it ignores `go_kind`.

## Considered options

- **The class's own package name only**, as ADR 0097 first agreed. Rejected: it names none of the other packages in a signature.
- **One table from path to name per manifest.** Rejected: a class would then need another part of the manifest to read its own signatures.

## Consequences

- A collector whose bindings predate this schema strips the field under redaction and marks the run `fields_stripped`. A server whose bindings predate it does not judge a run that carried it. Both are bumped before an agent sends it.
