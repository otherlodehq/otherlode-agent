# Changelog

This file records every notable change to the agent and the testkit, which share a version, in the
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) format.

`scripts/release.sh` and the release workflow both require a `## [X.Y.Z]` section with a body for each release.
Keep link reference definitions (`[0.1.0]: https://...`) at the bottom of the file, since the first one ends
the section that the release tooling reads.

## [Unreleased]

## [0.1.4] - 2026-12-29

### Changed

- **The static baseline reads the modules packed inside a Spring Boot jar.** It opens the nested jars that hold a class your include rules cover. Classes in those modules that never loaded were missing from the report, so expect more of them after you upgrade.
- **A send that fails without a status names the address.** The message was the JVM's own, such as `java.net.ConnectException`, which didn't say where the agent had sent to.

### Fixed

- **Javalin's own servlet is no longer listed as an endpoint.** With Javalin 6.1 or later and Javalin 7, each call counted twice: at its route and at `* /*`.
- **The warnings about `sun.misc.Unsafe` on JDK 24 and later are gone.** The JVM printed four lines that named the agent.

## [0.1.3] - 2026-12-29

### Added

- **A warning when `includePackages` matches nothing.** The agent logged a healthy start and counted no method or branch. A minute or two after the start, or when the application ends, it now says that no loaded class matches, and suggests the package of your main class.

### Changed

- **A refused send says why.** The message ends with the receiver's reason, such as `this route needs an ingest key`.

### Fixed

- **The warning that a service or an environment isn't tracked.** Spring Boot drops log lines while it sets up logging, and when the warning fell in that moment the agent said nothing for an hour. It now logs the warning a second time, at least 30 seconds later. The line also links to the page that says how to free a place.

## [0.1.2] - 2026-12-23

### Changed

- **The agent starts without the `java.net.http` module.** An application on the module path, or in an image built with `jlink`, no longer needs `--add-modules java.net.http`. Where the JVM lacks the module, the agent sends over plain sockets, with the same proxy, truststore, timeout and redirect behaviour.
- **More classes are woven.** A class was skipped whole when a compiler had left a jump in it that nothing can reach. The agent now weaves the class and leaves out that jump.
- **Kotlin 2.5.0 and Scala 3.10.1 are read.** The agent tells their generated code from yours, as it does for earlier releases.

### Fixed

- **Kotlin `when (val x = …)` over an enum.** Its branches had no case names, and an exhaustive `when` listed a default branch that can't be taken, so it read as never run. The agent now names the cases and leaves that default out.
- **Spring MVC and Spring WebFlux requests that went uncounted.** When a filter, Spring Security or a tracing library looked up a request's route before Spring did, the request itself could go uncounted, so a route in use could read as never called. The agent now counts a request once Spring picks its handler. A request that first reaches its controller on an asynchronous dispatch counts too, and one that resumes counts once.
- **Spring WebFlux functional routes counted under a path you didn't write.** After such an earlier look, or when a handler forwarded the exchange, a request for `/a` could count under `/a/a`. It now counts under its own route.
- **Functional routes nested under a wildcard.** The agent listed a route in `nest(path("/v/*"), …)` under one path and counted it under another, in Spring MVC and Spring WebFlux, so it read as never called. Both now use the path Spring combines.
- **OpenTelemetry's Java agent listed before this one.** Three kinds of code went uncounted in that order, and are counted in either order now:
  - Classes of yours that OpenTelemetry's agent adds an interface to, such as those that implement `Runnable`. The agent logged `cannot be defined: its supertype … could not be read from its loader` and reported them as skipped.
  - Servlets that declare their own `service` method, such as Jersey's `ServletContainer`.
  - JAX-RS endpoints, when a resource class was one of those that OpenTelemetry's agent had changed. The agent reported its JAX-RS module as disabled.
- **Kotlin servlets that inherit `service` from an interface.** Compiled with Kotlin 2.2 or later, such a servlet was listed and its requests went uncounted, so it read as never called.
- **Inherited JAX-RS endpoints.** An override with no JAX-RS annotations of its own was left out of the list, with nothing logged, if it narrowed the return type, if it filled in a type parameter of the overridden method, or if the annotated method was on an interface that a superclass implements. It is now declared and counted. On Quarkus REST, so is an override whose only annotations are ones such as `@Produces`.
- **JAX-RS endpoints that Jersey doesn't serve.** An override with an annotation such as `@PathParam` on a parameter, or of an annotated method that isn't public, was listed and read as never called. It is now left out.
- **Servlets that inherit a `default` `service` method.** One of these switched the servlet module off for the whole application. It is now counted. A servlet whose `service` method can't be counted is left out, with a `WARNING` that names it.
- **An endpoint module that fails to load or install.** The agent logged the failure and never told Otherlode, so the framework's routes could read as never called. It now reports the module as disabled, with the reason, and Otherlode makes no claim about those routes.
- **Conditions in try-with-resources cleanup.** The null check that javac 11 and later writes to close a resource, and the similar checks from Eclipse's compiler, were listed as branches that never ran. The agent now marks them `FINALLY_COPY`, one of the [routine outcomes](https://otherlode.dev/docs/agent/methods-and-branches#routine-outcomes).
- **Branches that nothing can reach.** Eclipse's compiler can write a cleanup copy that no path leads to, and its conditions were listed as never run. The agent now leaves them out.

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

[Unreleased]: https://github.com/otherlodehq/otherlode-agent/compare/v0.1.4...HEAD
[0.1.4]: https://github.com/otherlodehq/otherlode-agent/compare/v0.1.3...v0.1.4
[0.1.3]: https://github.com/otherlodehq/otherlode-agent/compare/v0.1.2...v0.1.3
[0.1.2]: https://github.com/otherlodehq/otherlode-agent/compare/v0.1.1...v0.1.2
[0.1.1]: https://github.com/otherlodehq/otherlode-agent/compare/v0.1.0...v0.1.1
[0.1.0]: https://github.com/otherlodehq/otherlode-agent/releases/tag/v0.1.0
