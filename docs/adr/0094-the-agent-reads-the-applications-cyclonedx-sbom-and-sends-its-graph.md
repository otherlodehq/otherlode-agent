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
- **The SBOM report travels whole, in the first manifest that carries a dependency entry.** A run's dependencies therefore never arrive before its SBOM report, and a path is never worked out from part of the edges. The reader's size bound keeps the report inside one manifest chunk. A larger SBOM reads as unreadable.
- **Each listed dependency carries its match with the SBOM.** The match is `matched` with the component's reference, `not-listed` when no component fits, or `ambiguous` when more than one does. A run with no readable SBOM sends no match.
- **A jar matches a component by file name.** The candidate names are `name-version.jar`, the same with `-classifier` from the component's package URL, and each of those with `group-` in front. Boot's Maven plugin names a nested jar `artifactId-baseVersion[-classifier].jar`, and renames one whose file name another nested jar shares to `groupId-` and that name (`ArtifactsLibraries` in `spring-boot-maven-plugin` 4.1.0). When the jar has `pom.properties`, its group and artifact must also equal the component's. A match needs exactly one component. Comparing file names keeps the rule independent of the agent's own file-name parser, which cannot tell a classifier from a version.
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
- A jar the build tool adds after the SBOM is written, such as Boot's `spring-boot-jarmode-tools`, reads `not-listed`. So does any jar whose file name is none of the candidate names. Boot's Maven plugin names a snapshot by its base version. Whether the CycloneDX plugins write the base version or the timestamped one, and how Boot's Gradle plugin names a snapshot and a duplicate, are checked with fixtures when the reader is built. A mismatch reads `not-listed`, never a wrong match.
- The testkit's `dependency(group, artifact)` is unchanged, since identities are unchanged.
