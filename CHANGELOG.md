# Changelog

This file records every notable change to the agent and the testkit, which share a version, in the
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) format.

`scripts/release.sh` and the release workflow both require a `## [X.Y.Z]` section with a body for each release.
Keep link reference definitions (`[0.1.0]: https://...`) at the bottom of the file, since the first one ends
the section that the release tooling reads.

## [Unreleased]

## [0.1.1] - 2026-11-24

### Added

- **The application's SBOM.** The agent reads the CycloneDX JSON SBOM of your application once per run and sends it with the manifest, so Otherlode can show which dependency of yours brings a jar in. It reads the file `sbomPath` names when it is set, and otherwise the `Sbom-Location` entry of your Spring Boot jar or `META-INF/sbom/application.cdx.json`. The first place that applies decides, even when its file is missing or cannot be read. Each dependency carries its match with a component, by the jar's SHA-1 first and by file name for a component with no hash. A dependency's identity does not change. The report gives each component's `scope` as the SBOM writes it. The agent sends the report before any dependency of the run.
- **`sbomPath`**, `otherlode.sbom.path` and `OTHERLODE_SBOM_PATH`, names a CycloneDX JSON file for an application that ships its SBOM outside its jar.
- **Warnings for settings that do nothing.** The agent logs a `WARNING` for each `OTHERLODE_` environment variable and `otherlode.` system property that names no option, such as `otherlode: ignoring unknown environment variable 'OTHERLODE_SBOM_PTH' (no agent option has that name)`. The line never quotes the value. A property with an empty value, as a `-D` flag with no `=` gives, is counted and never named, since its name may hold the value. So is a property or variable whose name starts with an option's name and goes on past it, such as `otherlode.auth.token:abc`. Each of these cases gets one line with its count. It leaves alone `OTHERLODE_READ_KEY`, the variables that start with `OTHERLODE_COLLECTOR_`, `OTHERLODE_SERVER_` or `OTHERLODE_TESTKIT_`, and the properties that start with `otherlode.testkit.`. It also logs `otherlode: otelBridgeEnabled is true but endpointsEnabled is false, so the OpenTelemetry route bridge stays off` when `otelBridgeEnabled` is true and `endpointsEnabled` is false.

- **A GitLab release.** Each release's jar, its `.asc` signature and `SHA256SUMS` are attached to the release on `gitlab.com/otherlodehq/otherlode-agent`, as well as on GitHub.

### Fixed

- **A home folder at a drive root.** With `user.home` at the root of a drive, such as `C:\`, the agent wrote every dependency location on that drive with `~` in place of the drive. It now sends them in full.
- **A dependency that only an interface with nothing to probe references read unreferenced.** `spring-data-jpa`, for example, was referenced only through a Spring Data repository interface, which has no method to probe, so the agent dropped its references. The agent now sends the name and references of each loaded class with nothing to probe in the manifest, and the references of the static baseline's unprobed classes with their mappings. The testkit counts both. Because older agents send neither, the testkit reads `NO_LIVE_REFERENCE`, and its split queries throw, for a complete baseline that does not say it recorded the references of classes with nothing to probe.
- **A startup listing that fails before it starts.** An error while the agent set up its dependency listing left the listing neither finished nor failed, so dependency counting stayed off and nothing said why. The agent now marks the listing failed and logs `otherlode: the startup dependency listing failed; no dependencies will be reported` as a `WARNING`.

## [0.1.0] - 2026-11-13

The first release of the Otherlode agent and its testkit. The agent counts which methods, branches and endpoints your JVM application runs and sends the counts to Otherlode, straight or through an Otherlode collector, so Otherlode can show the code your traffic never reaches. The docs are at https://otherlode.dev/docs.

### Added

- **The agent**, `dev.otherlode:otherlode-agent` on Maven Central. It attaches with `-javaagent` on JDK 17 or later. `includePackages` is the one option you must set.
- **Methods and branches.** It counts each method body you wrote and each outcome of your own conditionals, in Java, Kotlin and Scala. It marks code that a compiler or a JPA enhancer generated, such as Kotlin's delegation and `@JvmStatic` forwarders, and does not count it as yours. It reports a shape it hasn't read as unread, never as dead.
- **Endpoints** for Spring MVC, Spring WebFlux, Javalin, Micronaut, Vert.x Web, Ktor, JAX-RS, servlets and the JDK `HttpServer`.
- **Classes, call graph and dependencies.** It reports which classes loaded or failed to, plus call edges and the jars each class references. From these, Otherlode groups never-hit code into clusters and names dependencies your code never uses. With `staticBaselineEnabled=true` the agent also sends a baseline, so Otherlode can name classes that never loaded.
- **Test runs.** With `testRun=true` a run records which tests reached your code and stays out of every finding.
- **The testkit**, `dev.otherlode:otherlode-testkit`, a JUnit 5 collector for asserting what a test reached.
- **Export** every 60 seconds and at a graceful shutdown, to Otherlode's ingest with an ingest key or to a collector, by default at `http://localhost:4319`. Only a `202` counts as stored. Counts stay in memory while the receiver is down. The agent sends names and string literals from your code in clear. A collector can redact them. With a key set, the agent refuses a plain `http` URL to Otherlode.
- **Native heap trim.** On Linux with glibc, the agent asks the JVM once an hour to return the native memory it has freed. `trimNativeHeapIntervalMinutes` sets the interval, and `0` turns it off.
- **Beside other agents.** A class it can't weave safely runs unwoven, and the agent reports it. It works alongside JaCoCo, OpenTelemetry's agent and APM agents that retransform classes.

[Unreleased]: https://github.com/otherlodehq/otherlode-agent/compare/v0.1.1...HEAD
[0.1.1]: https://github.com/otherlodehq/otherlode-agent/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/otherlodehq/otherlode-agent/releases/tag/v0.1.0
