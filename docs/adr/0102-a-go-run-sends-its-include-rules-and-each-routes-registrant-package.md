---
status: accepted
---

# A Go run sends its include rules and each route's registrant package

Decided on 2026-12-14 in the otherlode-go chunk 7 grilling, with otherlode-go ADR 0020 and server ADR 0111.

otherlode-go counts `net/http` endpoints, `net/http/pprof`'s and `expvar`'s included. The server counts a route apart when its handler lies outside the run's include rules (server ADR 0080). A Go run needs two more facts on the wire for that test, and a way to say that its route slots ran out.

- **`ProbeManifest.include_rules`,** an `IncludeRules` at the next free field number. A Go run sets it on every manifest it sends, holding the include rules its binary was built with, as Go import paths. A JVM run leaves it unset: its rules travel on its class listing and its static baseline.
- **`EndpointLocation.registrant_package`,** an optional string at the next free field number. It is the import path of the code that registered the route, when the handler's own class does not settle whose route it is. A Go run sets it when it knows the registrant. It leaves it unset when an endpoint's registrations name two registrants. A JVM run leaves it unset.

- **`DisabledEndpointModuleKind.TOO_MANY_ROUTES`,** a new value at the next free number (8). A Go run sends it when a new route identity finds no free slot (otherlode-go ADR 0020), so the module is switched off whole and counts none of its routes. The route that found no slot may be missing from its declared endpoints. `ROUTES_NOT_COUNTED` would say the module declared nothing, which is false: it declared routes, and no slot was left to count them.

This agent sends none of the three and needs no release. The two fields and the new kind go to the proto in one commit.

## Considered options

- **The rules on a Go class listing or static baseline only.** Rejected: a test binary or a plain `-toolexec` build sends no baseline. Sending an empty listing or baseline just to carry rules would read as a claim about which classes exist.
- **The server infers the scope** from the classes a run's manifest names. Rejected: that is a guess, and a wrong guess moves a route between counts.
- **The handler class alone.** Rejected: a handler wrapped in another package's middleware, such as `otelhttp.NewHandler(h)`, names the wrapper, so the adopter's own route would read as outside.
- **The registrant in `handler_class`.** Rejected: one field would hold two facts, and the handler join would match the wrong method.

## Consequences

- A collector whose bindings predate this schema strips both fields under redaction and marks the run `fields_stripped`. A server whose bindings predate it does not judge a run that carried them. Both are bumped before otherlode-go sends them.
- The collector passes the new kind, since it arrives in a field its bindings know. A server that does not name it stores the wire value as sent. Its API names the kind `unknown`, with the label "A kind Otherlode does not name; a newer agent sent it", and its endpoints page lists the module with that label and the agent's reason. The module still shows as switched off, but the page does not say why. The server names `TOO_MANY_ROUTES` in the chunk 7 server work.
