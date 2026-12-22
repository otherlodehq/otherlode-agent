# Otherlode agent

A Java agent that finds code your application never uses: endpoints nobody
calls, methods and classes that never run, `if`s that only ever go one way, and
libraries on the classpath that nothing needs.

You attach it to a JVM with `-javaagent`. It counts what runs and sends the
counts to [Otherlode](https://otherlode.dev), directly or through
[otherlode-collector](https://github.com/otherlodehq/otherlode-collector).
Otherlode adds them up across all your instances and lists what was never hit.

- [Use it](#use-it)
- [Test your app against the agent](#test-your-app-against-the-agent)
- [Build and test](#build-and-test)
- [Try the demo](#try-the-demo)
- [Where things are](#where-things-are)

## Use it

The [quickstart](https://otherlode.dev/docs/start/quickstart) takes you from no
account to a first report. If you have an ingest key already, download
`dev.otherlode:otherlode-agent` from Maven Central and start your application
with it:

```bash
export OTHERLODE_AUTH_TOKEN=<your ingest key>
java \
	-javaagent:/opt/otherlode/otherlode-agent-0.1.1.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev \
	-jar shop.jar
```

`includePackages` is the one option you must set. It names the packages that
are your own code.

The agent needs JDK 17 or later, and has to be there when the JVM starts: it
can't attach to one that is already running. It counts methods and branches
whatever your framework. It counts endpoints for Spring MVC, Spring WebFlux,
Javalin, Micronaut, Ktor, Vert.x Web, JAX-RS, servlets and the JDK's
`HttpServer`.

The docs are at [otherlode.dev/docs/agent](https://otherlode.dev/docs/agent/attach),
and their source is in [`docs/site/`](docs/site/). These are the pages to start
with:

| Page | What it answers |
|---|---|
| [Attach the agent](docs/site/attach.md) | How to add the flag with Gradle, Spring Boot, Docker and Kubernetes |
| [Configuration](docs/site/configuration.md) | Every option, its default, and where a value can come from |
| [Compatibility](docs/site/compatibility.md) | Which JDKs, compilers, frameworks and other agents it works with |
| [What the agent sends](docs/site/data-sent.md) | Everything that leaves the JVM, and how to blank string literals |
| [Overhead](docs/site/overhead.md) | What it costs in CPU, memory and startup time |

## Test your app against the agent

The testkit is a small collector that runs inside your own tests, so that a
test can ask which methods and endpoints it exercised. Add
`dev.otherlode:otherlode-testkit` from Maven Central, at the same version as
the agent. [Test your app against the agent](docs/site/testkit.md) has the
setup, and [the testkit API](docs/site/testkit-api.md) lists every query.

You can also run the agent in your ordinary test JVM with `testRun=true`, so
that Otherlode can name the tests that call code production never does. See
[test runs](docs/site/test-runs.md).

## Build and test

Run Gradle on JDK 21. The build also compiles and tests against JDK 17 and 25,
and Gradle downloads the ones you don't have.

```bash
./gradlew build
```

This compiles everything, runs every test and writes the agent to
`build/libs/otherlode-agent-<version>.jar`. The file ending in `-plain.jar`
beside it is for the build's own use and won't work as an agent.

| To do this | Run |
|---|---|
| Build only the agent jar | `./gradlew shadowJar` |
| Build only the testkit jar | `./gradlew :testkit:shadowJar` |
| Run the main module's tests | `./gradlew :test` |
| Run one test class | `./gradlew :test --tests '*BranchInstrumentationTest'` |
| Run the tests on another JDK | Add `-Potherlode.testJdk=17`. CI runs 17, 21 and 25 |

The agent jar carries its own copies of Byte Buddy, protobuf and the Kotlin
standard library under `dev.otherlode.shaded`, so they can't clash with the
application's. The testkit jar does the same for protobuf, and brings only
`kotlin-stdlib` onto a test classpath.

### Benchmarks

`./gradlew jmh` runs the JMH benchmarks in `src/jmh/kotlin`, and writes the
scores to `build/results/jmh/results.txt`. The full set takes a while, so name
the one you want:

```bash
./gradlew jmh -Potherlode.benchmark.include=HotPathBenchmark
./gradlew jmh -Potherlode.benchmark.include=BranchSiteAnalyzerBenchmark -Potherlode.benchmark.corpus=demo,scala
```

| Benchmark | What it times |
|---|---|
| `HotPathBenchmark` | What a probe adds to a call |
| `FlushBenchmark` | Building and encoding a flush |
| `BranchSiteAnalyzerBenchmark` | Analysing the branches of a whole set of class files, as happens when classes load. It takes about 40 seconds for each set |

`-Potherlode.benchmark.corpus` applies to `BranchSiteAnalyzerBenchmark` and
picks its class files: `demo`, `demo-spring`, `scala`, `spring-webmvc` or
`ktor-server-core`. A score is the time for the whole set. The run prints how
many classes the set has, so divide by that for the time per class.

[`benchmark-overhead/`](benchmark-overhead/README.md) measures what the agent
costs a running application.

## Try the demo

```bash
./gradlew :demo:runDemo
```

This starts a small shop server with the agent attached, a client that calls
it, and a stand-in for the collector that prints a report at the end. The
client always calls `/checkout` the same way and never calls `/promo`, and the
report shows what follows from that. These lines are from a real run, with the
ids left out:

```text
NEVER HIT: handleCheckout (DemoServerMain.kt:45) `discounted > 100.0` was never true, only path to DemoServerMain.kt:46, partly to DemoServerMain.kt:54
NEVER CALLED: * /promo [jdk-httpserver, REGISTRATION] handler=com.example.demo.server.PromoHandler#handle
NEVER LOADED: com.example.demo.server.LegacyDiscountCalculator (methods: <init>, apply)
UNLOADED: org.jetbrains:annotations [13.0] loaded 0 of 32 classes (startup classpath)
```

It also groups never-hit code into unreached clusters. A cluster is one place
to make a decision, with everything that has no caller left once that place is
gone:

```text
UNREACHED CLUSTER: root com.example.demo.server.PromoHandler#handle (called from outside scope: overrides HttpHandler), 4 methods, 1 never-loaded classes routes=[* /promo]
  com.example.demo.server.PromoRepository (whole class, never loaded, 2 methods)
  applyPromoCode (DemoServerMain.kt)
  com.example.demo.server.PromoHandler#handle
```

The rest of the report covers optional arguments, class findings and outcomes
too routine to list as findings. [Methods and branches](docs/site/methods-and-branches.md),
[classes](docs/site/classes.md) and [the call graph](docs/site/call-graph.md)
explain each kind. The server's code is in
[`DemoServerMain.kt`](demo/src/main/kotlin/com/example/demo/server/DemoServerMain.kt).

Early in the run the server logs a `WARNING` with a stack trace, `failed to
send class listing`. The stand-in collector doesn't accept that payload, and
the report doesn't need it.

`./gradlew :demo:runSpringDemo` does the same with a Spring Boot fat jar.

### Run the demo against a real collector

These tasks run the demo applications against a real collector and Otherlode's
server, then print what the server reports. The server isn't public, so they
are of use only to people who have it.

| Task | What it runs |
|---|---|
| `:demo:runDemoStack` | The demo server and client, as the service `otherlode-demo` |
| `:demo:runSpringDemoStack` | The Spring Boot demo, as `otherlode-spring-demo` |
| `:demo:runShapesStack` | Three short programs: `otherlode-shapes` for Java and Kotlin code shapes, and `otherlode-fixtures-scala2` and `otherlode-fixtures-scala3` |

Start the stack with `docker compose --profile stack up --build` in
`otherlode-server`. The defaults match it, so the tasks then need no arguments.

| Property | Default |
|---|---|
| `-PotherlodeEndpoint` | `http://localhost:4319`, the collector |
| `-PotherlodeAgentToken` | `local-stack-agent-token` |
| `-PotherlodeServerUrl` | `http://localhost:4320`, the server's read API |
| `-PotherlodeServerReadApiKey` | `otl_stack-read-key-for-local-dev-only` |
| `-PotherlodeServiceVersion` | `stack-demo`, `spring-stack-demo` for the Spring demo, `shapes-stack-demo` for the shapes run |

The report covers every run of the service and version that the server still
holds. For a report on one run alone, pass a new `-PotherlodeServiceVersion`.
To run the services in a named namespace, set `OTHERLODE_SERVICE_NAMESPACE` in
the environment of the Gradle command.

## Where things are

| Path | What it holds |
|---|---|
| `src/main` | The agent: weaving, counting and sending |
| `src/main/proto/otherlode/v1/otherlode.proto` | The wire schema, published to the Buf Schema Registry as `buf.build/otherlode/otherlode` for other receivers to use |
| `endpoints-*` | One module for each web framework |
| `testkit` | The embeddable test collector |
| `demo`, `demo-spring` | The demo applications |
| `fixtures-*` | Code compiled by many compiler releases, for the tests to weave |
| `benchmark-overhead`, `soak` | Overhead measurements and long-running tests |
| `docs/site` | The customer docs, copied to otherlode.dev for each release |
| [`CONTEXT.md`](CONTEXT.md) | The glossary. The code and docs use its terms |
| [`CHANGELOG.md`](CHANGELOG.md) | What changed in each release |

To report a vulnerability, see [`SECURITY.md`](SECURITY.md).

## Licence

Apache License 2.0. See `LICENSE`. The agent jar bundles Byte Buddy (with
ASM), protobuf-java, the Kotlin standard library, and the JetBrains
annotations, relocated. Their licence texts are under `licenses/` here and
`META-INF/licenses/` in the jar, and `NOTICE` lists them.
