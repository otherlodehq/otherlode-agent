---
status: accepted
---

# A Go run says whether it recorded its call edges, and Go outside callers have kinds of their own

Decided on 2026-12-14 in the otherlode-go chunk 9 grilling, with otherlode-go ADR 0024 and ADR 0025 and server ADR 0112. The advisor approved it in Luke's place.

The server reads a method with no in-scope caller and no outside caller as uncalled. A JVM run always sends its call edges, so an empty caller list there is an observation. A Go run sent none before chunk 9, and a Go run whose edges name a callee the server cannot find loses that caller without a trace, since the server drops an edge it cannot resolve. A Go run needs to say that its edges are there and whole. Go also has reasons code outside scope may call a function that no JVM reason describes.

- **`ProbeManifest.call_edges_recorded`,** a bool at the next free field number (28). A Go run sets it when it sends its call edges and every edge whose callee package has probes resolved to a probe the run declares. It sends the same value on every manifest, one that carries no classes included, so a consumer can read the run as recorded only when every manifest set it. Unset means the edges are absent or not whole. A JVM run leaves it unset and the server reads JVM runs as before.
- **Four `OutsideCallerKind` values** at the next free numbers, each with one true sentence a reader sees:
  - `PACKAGE_VARIABLE` (3): a package-level variable's initialiser holds the function as a value, and it runs at program start. `type_name` is the variable, as its package's import path, a dot and its name.
  - `LINKNAME` (4): a `//go:linkname` directive names the function, so code the compiler does not see may call it. `type_name` is empty.
  - `CGO_EXPORT` (5): an `//export` directive exports the function to C. `type_name` is empty.
  - `ASSEMBLY` (6): the function's package has assembly, which may call it. `type_name` is the package's import path.
- **`OVERRIDES_METHOD` covers a Go method that implements an out-of-scope interface,** as it already covers a Java method that implements one. `type_name` is the interface, named as the run names a class.
- **One reason per method.** A Go run sends the first that applies: `OVERRIDES_METHOD`, `PACKAGE_VARIABLE`, `LINKNAME`, `CGO_EXPORT`, `ASSEMBLY`.

This agent sends none of these and needs no release. The decoder in `wire` rejects the four new kinds, as it rejects `TOO_MANY_ROUTES`, in the same commit as the proto.

## Considered options

- **Infer from the platform** that a Go run has no edges. Rejected: it cannot tell a Go run whose edges are whole from one whose edges failed to resolve.
- **A per-edge resolved mark.** Rejected: an edge the runtime could not resolve is the one the server never sees.
- **Reuse `CALLBACK_ANNOTATION` for directives.** Rejected: the server prints it as an annotation, which a Go directive is not.
- **One Go kind for every reason.** Rejected: the reader would get no sentence that is true of each row.

## Consequences

- A newer server that reads a Go run without the field holds back uncalled for it (server ADR 0112).
- The collector's bindings need the bump, or redaction strips the field.
