---
status: accepted, amends ADR 0030
---

# The agent reads the application's CycloneDX SBOM and sends its graph

Decided on 2026-11-18 in a grilling session with Luke, after a run of the agent on Spring PetClinic.

The agent can say that a jar never loaded a class, but not which of the application's own dependencies brought the jar onto the classpath. A person needs that before acting on an unloaded jar, since the fix is an exclusion on the dependency that brings it in. In the PetClinic run, six unloaded XML binding jars were blamed on PetClinic's `/vets` endpoint. Five of them came with `hibernate-core`.

ADR 0030 says the build file is not visible at runtime, and that direct and transitive dependencies look the same. The build's graph is visible when the application carries a software bill of materials. Since Spring Boot 3.3, a Boot jar built with the CycloneDX plugin holds one at `META-INF/sbom/application.cdx.json` and names it in its manifest with `Sbom-Location` and `Sbom-Format`. PetClinic's holds the resolved graph: 16 direct dependencies and an edge for each `dependsOn`, such as `hibernate-core` to `jaxb-runtime`.

Spring's own jars are built with Gradle and carry no `pom.properties`, so the agent knows them by their file name with no group. 56 of PetClinic's 93 jars read that way. The SBOM names their group.

## Decision

- **The agent looks for one CycloneDX JSON SBOM per run**, in this order: the file the `sbomPath` setting names; the `Sbom-Location` entry of the application jar's manifest when `Sbom-Format` is `CycloneDX`; `META-INF/sbom/application.cdx.json` in the application jar or the exploded application. It reads the first one it finds. A file that `sbomPath` names but the agent cannot read is unreadable. The agent does not fall back to another.
- **It reads the SBOM once per run, with the dependency listing**, off `premain`, as ADR 0030 amended on 2026-10-07 reads the listing.
- **It reports what it read and does not judge it.** The manifest carries an SBOM report: the state (`found`, `not-found` or `unreadable` with a reason), the root component, every component's reference, group, name and version, and every `dependsOn` edge. The server works out paths from it.
- **The SBOM report is delivered before any dependency entry.** The agent reads the SBOM first in the listing run, so every run that lists has a report, including one whose listing finds no dependencies or fails. The report travels whole on the next manifest after the listing runs, alone if nothing else is waiting. No dependency entry goes out until a manifest that carries the report is confirmed, and an unconfirmed report is offered again. So a run's dependencies never arrive before its report, and no path is worked out from part of the edges. The reader's size bound keeps the report inside one manifest chunk. A larger SBOM reads as unreadable. The reader keeps only the fields it sends or matches with, and stops as soon as the report passes its element bound or it has kept 300,000 values, so its memory stays bounded however the file is built.
- **Each listed dependency carries its match with the SBOM.** The match is `matched` with the component's reference, `not-listed` when no component fits, or `ambiguous` when the agent cannot single one out. A run with no readable SBOM sends no match.
- **A jar matches a component by its SHA-1 first.** CycloneDX's Maven and Gradle plugins give every component the SHA-1 of its jar, so the agent hashes each listed jar, nested jars included, when it has a readable SBOM. A jar matches the components whose SHA-1 equals its own. When no component carries that SHA-1, it matches by file name among the components that carry no SHA-1. The candidate names are `name-version.jar`, the same with `-classifier` from the component's package URL, and each of those with `group-` in front, and a jar with `pom.properties` must also agree on group and artifact. A match needs exactly one component; more than one reads ambiguous, and so does a jar whose own hash cannot be read when the SBOM gives hashes, since the agent cannot then single one out. A component with a classifier answers only to its classifier names. An SBOM that gives two components one bom-ref is unreadable. A hash is proof of the bytes. It matches a snapshot whose file name carries a timestamp, and it never matches a component the archive does not hold.
- **The SBOM never changes a dependency's identity.** The identity stays what `pom.properties` or the file name gives, so a jar keeps one key whether or not its run had an SBOM. The SBOM's coordinates travel beside the identity, in the match. They apply only to a jar the agent identified by file name, and never to a shaded jar with several identities.
- **The agent reads the JSON with a reader of its own**, bounded in size and nesting depth and tested against the JSONTestSuite corpus. A file over the bound reads as unreadable.
- **A new setting, `sbomPath`** (`otherlode.sbom.path`, `OTHERLODE_SBOM_PATH`), names a CycloneDX JSON file for an application that ships its SBOM outside its jar.

## Considered options

- **The build uploads the SBOM to the server from CI.** Deferred. It works for any build, but needs an upload route beside the collector's ingest handler and an API key in the customer's CI. It can come later for an application that cannot ship the file.
- **Infer edges from each jar's embedded `pom.xml`.** Rejected: those are declarations before version resolution and exclusions, and Spring's jars carry none. The agent would guess, and a guessed path is a false claim.
- **A Maven or Gradle plugin of Otherlode's own.** Rejected: CycloneDX already writes the graph, and Boot already packs it.
- **Match on artifact and version alone.** Rejected: two libraries with the same artifact and version would match one component.
- **Put the SBOM's group into the dependency's identity.** Rejected with Luke: a jar would get a new key the day its build first ships an SBOM, its dates would start again, and a service that runs old and new agents together would list it twice. The full coordinates still reach every label through the match.
- **Bundle Jackson to parse the JSON.** Rejected: it adds a library to an agent that sells fewer dependencies, and the reader needs only a bounded subset of JSON.
- **SPDX and CycloneDX XML.** Deferred. Boot packs CycloneDX JSON. Another format is an addition.

## Consequences

- The wire gains the SBOM report and the per-dependency match. Both are additive. The collector's bindings and the server's bindings must take them, or a redacting collector strips them and the server marks the run with unknown fields, and it claims nothing. So the fields land in the proto first, both bindings take them, and only then does the agent send them. A customer upgrades the collector before the agent.
- An application with no SBOM reports `not-found`, so every dependency path reads as missing for a stated reason, never as absent.
- A jar the build tool adds after the SBOM is written, such as Boot's `spring-boot-jarmode-tools`, reads `not-listed`. Real builds on Boot 4.1.0 showed it is the only nested jar their SBOMs leave out, with Maven and with Gradle. They also showed why the hash comes first:
  - Boot's Gradle plugin names a snapshot by its timestamped file, while the SBOM gives the base version.
  - Its `duplicatesStrategy = EXCLUDE` keeps one of two same-named jars while the SBOM lists both.
  - Its default fails the build on a duplicate name, and the Maven plugin renames the second to `groupId-` and the name.
- Waiting for the report delays a run's first dependency entries by one confirmed manifest.
- The testkit's `dependency(group, artifact)` is unchanged, since identities are unchanged.

## Amended on 2026-11-19: each component carries its scope

Spring PetClinic's SBOM lists `spring-boot-devtools` as a direct dependency with the CycloneDX scope `optional`. Boot's Maven plugin leaves optional dependencies out of the jar it builds, so a path through devtools names a dependency the application does not ship. Agreed with Luke.

- **The SBOM report carries each component's scope as written**: `required`, `optional`, `excluded`, or unspecified when the component gives none. The agent does not apply CycloneDX's default of `required`. CycloneDX's Maven plugin writes a scope on every component, and its Gradle plugin writes none.
- **A scope other than the three CycloneDX values is a shape error**, so the SBOM reads unreadable, as a field of the wrong type does.
- **The field lands as the report did**: in the proto first, then in both bindings, and only then does the agent send it.

Rejected: dropping optional and excluded components in the agent. The agent reports what it read, and which paths count belongs to the server (server ADR 0104).
