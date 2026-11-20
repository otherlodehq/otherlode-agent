# Status

Working notes on what is in flight and what is parked. Not a changelog; git
history covers that. `docs/adr/` holds one record per decision, `CONTEXT.md`
the glossary, `docs/site/` the customer docs, and `CLAUDE.md` the rules a
change follows.

## After the first release

Agent and testkit `0.1.0` and collector `v0.1.0` are released.
`otherlode-server` stays closed source and hosted (server ADR 0001).

1. **Run the quickstart's steps that need the front door:** creating an
   ingest key at `https://app.otherlode.dev`, sending to
   `https://ingest.otherlode.dev`, and the collector's page **Add a
   collector**, which forwards there. The Maven Central download and an
   agent start with the released jar ran on 2026-11-13.
2. **Before the first customer:** the server STATUS's "Go-live
   checklist" (the company, the privacy policy, the front door, the
   database tier, data handling, and catching false claims in early
   access). No agent or collector can be given an ingest URL until the
   front door exists.
3. **Whether a dropped Portal deployment frees its version** is still
   unknown. A `rehearsal/1-again` tag answers it. It matters when a
   release's upload has to be dropped and the release cut again.

Later: what "Parked" lists, the server's performance-only deferrals,
gzip, a collector config file, and agent-level redaction (the server
STATUS's parked "Redaction in the agent", with its trigger).

## TODO

### Dependency paths from the SBOM (ADR 0094, server ADR 0104)

Designed with Luke on 2026-11-18. The chunks land on master in this
order, each through the review loop, then Luke cuts the next agent and
collector releases with their change notes.

1. **Agent: the proto only.** Landed in `cff834b6`, published to the Buf
   registry as `v1.36.12-20261119001744-b3f7a0040674.2`. The review made
   a MATCHED dependency require a non-empty bom-ref, since proto3 drops
   an empty string. CycloneDX's `bom-ref` is optional, so chunk 3 must
   give a component without one a ref of its own or leave it unmatched.
   The agent sends neither field yet, so no run gains a field the
   bindings lack.
2. **Collector and server: the bindings bump.** Landed in collector
   `428021e` and server `5152557`. The server's identifier roles make
   the five bom-ref fields identifiers, so a ref over 768 bytes is
   shortened alike on both sides of a join. The collector's
   `deploy.md` says to upgrade it before the agent.
3. **Agent: the reader.** 3a landed in `74960b6f`: the bounded JSON
   reader (JSONTestSuite), finding the SBOM, and the SHA-1 match with
   the file-name fallback, held but not sent. The review made a jar with
   an unreadable hash ambiguous against a hashed SBOM, made duplicate
   bom-refs unreadable, and bounded the reader's memory by counting
   elements while it parses. 3b landed in `9665bd18`: the report goes
   out whole before any dependency entry and again until a manifest
   carrying it is confirmed, each dependency carries its match, and
   `sbomPath` names the file. The review made a reason hide the home
   folder only where a path starts with it.
4. **Server.** See its STATUS.
5. **Each component's scope** (ADR 0094 amended on 2026-11-19), so the
   server keeps paths off components the build marks optional or
   excluded, such as `spring-boot-devtools`. Landed: the proto field
   (`e16450eb`, published to the Buf registry), both bindings (collector
   `45a8885`, server `06016dd`) and the reader (`1b7cf669`). The review
   capped the value a reason quotes at 64 characters.

Deferred, each its own decision: an SBOM uploaded from CI for an
application that cannot ship the file, and SPDX or CycloneDX XML.

- **Testkit waits on a baseline-only instance: known.** An instance the
  testkit has heard from only through a static baseline never lists its
  dependencies or sends a flush, so `awaitDependenciesListed` and
  `awaitSettled` time out on it and the dependency queries refuse, as
  for any JVM killed before its first flush. A test session produces one
  only when a JVM dies between its baseline and its first manifest.

### References from a class with nothing to probe (ADR 0030, amended 2026-11-20)

Decided with Luke on 2026-11-20, and in 0.1.1: Luke cuts 0.1.1 only once
it lands. A class the agent has nothing to probe in, such as a Spring
Data repository interface, sent no references, so `spring-data-jpa` read
unreferenced on PetClinic. In order, each through the review loop:

1. The proto: a `NothingToProbeClass` list on the manifest,
   `UnprobedClass.referenced_classes` and
   `StaticBaseline.unprobed_references_recorded`, nothing sent.
2. Collector and server bindings. Landed: the proto in `cda4a14e`,
   collector `b97e9de`, server `bd40595`.
3. The server stores and judges them (its STATUS), before the agent
   sends, since server master deploys on push and would otherwise
   judge a new run while ignoring its new data. Landed: server
   `2422d70`.
4. The agent sends both and the flag; the testkit decodes the list.
   Landed in `0d85d8e6`. A later entry for a name carries only
   references not yet sent, confirmation is per name, and a class too
   large to send goes out as an oversize skipped record. Its proto
   comment changed, so both bindings take one more bump.
5. A PetClinic rerun shows `spring-data-jpa` as Used; both changelogs'
   0.1.1 sections gain the entry.

### Tooling: code principles and a refactoring playbook

From the comparison with pstack's poteto-mode (`cursor/plugins`, `190d287`).
Each lands in every repo as a shared path.

- Code-design principles as short leaf files under `power-mode`, cited in
  the reply wherever one shaped a choice: model the domain, subtract before
  you add, attack the premise (after two failed fixes, test the assumption
  they shared), test behaviour not implementation, make operations
  idempotent, encode lessons in structure. Leave out poteto's Laziness
  Protocol and Never Block on the Human, which pull against "correct over
  cheap" and the ask-first list.
- A Refactoring playbook: pin current behaviour with a characterisation
  test before moving anything, and revert a reshape that leaves the code no
  easier to read.

### The class listing's gaps

Known gaps in what it lists, all rare, all listing less than the JVM loads:

- JDK 17's `META-INF/INDEX.LIST`, which can name jars outside `Class-Path`
  (JDK 18 dropped it). The static baseline does not read it either: on JDK
  17 a jar with an index loads a class from the jar its index names, and
  the scan can declare a later copy instead. Rare: an index is deprecated,
  and the jar must also hold a copy-shadowing class.
- Boot `PropertiesLauncher` `loader.path` folders, a WAR deployed on an
  external Tomcat and plugin folders. The run marks its listing blind once
  an included class loads from one (ADR 0085). A root whose classes never
  load stays unseen: a jar of only dead classes in a folder where nothing
  else loads can still read removed. Reading `loader.path` would close it
  for Boot.

### Reminders for expiring keys and credentials: to decide

Raised 2026-10-05 by Luke while creating the release signing key. Nothing
reminds anyone when a key, token or certificate the project depends on is
about to expire, and an expired signing key stops releases cold (the Portal
rejects a signature from an expired key). To decide: where the reminders
live (a calendar, a scheduled job that opens an issue, the password
manager's own reminders) and how far ahead they fire, then inventory every
credential with an expiry or a rotation date across the three repos and the
hosted stack, each with its owner and renewal steps.

Known so far:

- **Release signing key**, `Otherlode Releases <releases@otherlode.dev>`,
  created 2026-10-05: primary (certify only) `6ADE E1CA E6B2 E45E 563B
  B72A 7ECB 167D B0FA 59B3`, signing subkey `62EB A55C 989D 53C1 7D6B C63F
  8CD7 0F20 BC8D 3F42`, both RSA 4096 and expiring on 2028-10-04. Published
  to keys.openpgp.org (identity verified) and keyserver.ubuntu.com, checked
  2026-10-05. Remind a month ahead, by 2028-09-04. Extending it needs the primary secret key and passphrase from
  the password manager; after `gpg --quick-set-expire`, re-send the public
  key to keys.openpgp.org and keyserver.ubuntu.com and replace the
  `SIGNING_KEY` secret (ADR 0063).
- **Central Portal user token**, "otherlode-agent GitHub release", created
  2026-10-05 on Luke's Portal account, expiring 2027-10-05. It is the
  `MAVEN_CENTRAL_USERNAME` and `MAVEN_CENTRAL_PASSWORD` pair in the agent
  repo's `release` environment (ADR 0063). Remind a month ahead, by
  2027-09-05: generate a new token, replace both secrets, revoke the old one.
  An expired token fails the release workflow at its upload, before anything
  is published.
- To inventory: the GitHub and Buf tokens CI uses, the WorkOS and GCP credentials behind the hosted server, and the
  `otherlode.dev` domain registration.

### HotSwap of a woven class with changed code: to grill

Raised 2026-10-04 while landing ADR 0060. A woven class whose class file
changed under a running JVM is refused on a re-weave (ADR 0053, amended): the
JVM rejects the redefinition and the old code keeps running woven, so with the
agent attached an IDE's HotSwap of edited code fails, all of a batch together.
Only development meets it, chiefly debugging a test with the agent on the test
task; the testkit page says so under "Debug a test with the agent attached". Below class-file version
55 nothing else was possible, since new bytes would need the probe field a
redefinition cannot add. From 55 a class carries nothing added, so the agent
could re-scan instead: analyse the new class file, weave it with a fresh plan
whose layout hash gives it a fresh registered array, and let the HotSwap
through, the new code counting. To settle: what the manifest says of the old
layout's probes, frozen beside a second entry for the same class (a method the
edit deleted would read as never hit unless a collector learns the old entry
is superseded, which may need a wire field), and whether that is worth it for a
development convenience.

### A local one-off run report: to consider

Raised by Luke on 2026-11-19, as a possible free tier like Gatling's open
source reports. A person attaches the agent to their own service, runs their
tests or a load script against it, and gets an HTML report at the end. It is
local only: nothing leaves their machine, so no security review stands
before it, and it can be a CI build artifact.

What was agreed so far:

- **It reports observations only, never a verdict.** The judging rules live
  in the server, and a second engine in the agent would drift from it. So
  the report says what one run saw: the dependencies that loaded no class
  during the run, each with its path from the SBOM, and the routes the run
  reached out of those the app registered. It never says "dead" or
  "unused", and it ends with what one run cannot judge, which production
  watching can. That also keeps it from standing in for the paid product.
- **Its value is mostly the dependency cleanup and endpoint coverage of the
  user's own test or load run.** Method-level results from a short run are
  what coverage tools already give.
- **It captures no lead**, so the first step is to try it by hand: offer
  leads a run on their staging app or CI and send them the report, and
  learn which findings they care about before building it.

To settle before building: an ADR (the agent writing a report is a new
decision, beside "the agent reports observations"), how the run ends and
writes the file, and the report's contents and wording.

### Flaky framework-marker fixtures

`FrameworkMarkerFixtureTest` forks framework apps that bind a port the
test chose earlier, and another process can take it first:
`BindException: Address already in use` (struts 7.4.0 on 2026-11-02), and
a Play app whose request saw the connection close (play-akka 2.9.12).
Both pass on rerun. Bind port 0 in the fixture and read the port back.

### Endpoint follow-ups

- A handler from Spring's Kotlin DSLs (`router {}`, `coRouter {}`) gets no
  join. Unwrapping to the adopter's lambda waits on reading its compiled
  shape.
- JAX-RS: an interface that inherits its class-level `@Path` from another
  interface is not followed, and a method inherited through a superclass's
  interface with no annotation of its own is not declared; Quarkus serves
  both, Jersey the second. Predates the Quarkus REST gate.
- JAX-RS on Quarkus REST: an abstract `@Path` class with two or more
  subclasses declares endpoints Quarkus never serves (ADR 0020's
  amendment). Reading Quarkus's runtime resource table at
  `RuntimeDeploymentManager.deploy` would be exact; it needs its own grill.
- Vert.x Web: a router mounted both at a literal path and at a parameterised
  path that matches the same request (`/u/1/*` and `/u/:id/*`) counts it
  against the literal one, since only the parent context's mount route,
  which Vert.x keeps private, tells them apart.
- The OTel route bridge gives a parameterised Vert.x mount one endpoint per
  matched value, since OpenTelemetry reports the concrete mount point; the
  bridge is off by default. A fix needs the bridge to recognise those
  values. Each such value is also request data that leaves the process,
  which `docs/site/data-sent.md` states since 2026-11-10 (review finding
  A3-01, reproduced with a Vert.x mount at `/u/:id/*`). Stopping the
  values at the bridge is open design work for Luke to grill: the bridge
  decides ownership by verb and template (`recordDispatchIfUnowned`), not
  by request, so it cannot tell at span end that `vertx-web` already
  counted this request under `/u/{id}/orders`. A per-request mark would
  have to survive to span end, which can be on another thread.
- The OTel route bridge, under OpenTelemetry's Java agent, with RESTEasy
  sub-resource locators: `ResteasyResourceLocatorInvokerInstrumentation`
  prepends the locator's path through `JaxrsContextPath`, so the prefix table
  records each step, and the transitive resolve ends on the sub-resource
  method's own path (`/details`), not `/items/{id}/details`. Read from the
  class files; no classic RESTEasy artifact is in the build to test it. The
  JAX-RS module counts the request on the locator (`* /items/{id}`), so the
  bridge only adds a misnamed duplicate, which can merge sub-resources of
  different locators under one name. No count is lost.
- The OTel route bridge, under OpenTelemetry's Java agent, with Vaadin:
  `VaadinHelper.updateServerSpanName` prepends the concrete view path (for
  example `/orders/42`), not a template, so every distinct view path takes a
  prefix-table entry, under a context path and at the root alike, since an
  unchanged route is recorded as a pair with itself (ADR 0019). A full table
  adds nothing more, so later translations are not learned and their routes
  read as duplicates. No count is lost. A fix needs the bridge to know the
  route is not a template.
- Vert.x Web 4.5.0's "a parameterised mount replaced by another" test failed
  once with no hits at all (1 run in 12). About 1,400 runs on 2026-10-31
  did not reproduce it: 4.5.0, 4.5.35, 5.0.12 and 5.2.1, fresh JVMs and
  in-JVM repeats, pinned to one busy core, with `-Xint` and with a 48 MB
  heap. The note landed in the same commit as `Harness.kt`'s per-test
  client, so the failure may predate that client. No cause is known.
- Spring MVC `resources(...)`: a lookup the adopter composes over Spring's
  path lookup that turns a found resource into none leaves the request
  marked, so the route that then serves it is not counted. A filtered nest
  whose composed resource lookup falls back to a resource counts against a
  route declared at the nest's own path. Both are rare.
- Plain servlets (ADR 0074, amended 2026-10-31): a mapped servlet that only
  a `getNamedDispatcher` forward or include reaches, as Spring's
  `ServletForwardingController` does, is declared and never counted, so it
  reads as never called. No container gives a named dispatch a mapping, so
  it cannot be told from a direct call. On Undertow 2.3 an include of a
  servlet mapped by extension, as the default servlet or at the context
  root counts nothing either, since Undertow's include mapping names the
  including servlet. Both need a servlet that nothing else reaches.

## Parked

### Deletion manifest over MCP, and why the CI skip was rejected

Explore, not designed. This started as a CI idea: use the fleet's never-hit
set to skip tests that only exercise dead paths. That form is rejected. What
survives is a deletion manifest served to an adopter's own coding agent.

Why the CI skip was rejected, any one of these being enough:

- It reverses ADR 0015. Classification and confidence live at the collector,
  and the testkit stops at query primitives on purpose, as the note below on
  the CI-gate helper already says. A skip is that same policy call made
  louder: a gate fails a build where a human looks, a skip quietly stops
  running something.
- The incentive runs backwards. A skip makes dead code cheaper to keep,
  because it stops costing CI time, which takes away the reason to delete
  it. Deleting the code gets the same CI saving and keeps the pressure on.
- The saving is unmeasured and probably small. A test is skippable only when
  every probe it reaches is never hit in the fleet, and shared setup code
  that production runs sits in almost every test's path.
- A wrongly skipped test is invisible. Nothing in the build says a
  regression went unguarded.

The report form, "these tests guard only dead code", was weighed as the safer
half and rejected too. On the JVM the compiler already finds every test that
names a deleted method, and IntelliJ's Safe Delete lists those tests and
offers to remove them in the same refactor, so the report restates what the
adopter's own tools give for free. It has the dilution problem as well: tests
reaching only never-hit methods is a near-empty set, and relaxing it to
"mostly dead" sets a threshold, which is the ADR 0015 line again.

One case survives both arguments: a test that reaches dead code without
naming it, usually an end-to-end test whose whole point was that path.
Deleting the code leaves it compiling and often passing, and it guards
nothing. Phase two below is the only part that needs per-test coverage.

What replaces it. Serve the server's dead-code findings as a manifest an
adopter's coding agent reads to open a deletion PR. The compiler argument
above is IDE-shaped: it holds for a human with a usage index and Safe
Delete, not for an agent writing a patch, which has neither until it
compiles.

Most of the data is already there. `/unreached-clusters` returns a rooted
connected group of never-hit methods with its routes, members and
never-loaded classes, which is already a deletion unit. With `/never-hit`,
`/never-loaded` and the unloaded rows from `/dependencies`, the manifest is a
composition of endpoints the server serves today, not a new data path. Scope
it per cluster rather than per service, so one cluster is one reviewable PR:
a service-wide manifest invites an agent to open a 400-deletion PR nobody
reads properly. A REST endpoint under `/api/v1` is the contract and the MCP
server a thin wrapper over it, so the contract outlives changes to the MCP
spec.

Age metadata, so the threshold stays the adopter's. The manifest carries how
long each finding has been dead and sets no threshold of its own. Otherlode
cannot know about a month-end batch job, a disaster recovery path or a flag
that is off until it is not, and the adopter can. This is the ADR 0015
posture on a new surface: report the observation and its span, and let the
consumer decide what is old enough to act on. This also answers most of the
trust problem with agent-raised PRs: the judgement sits with the party that
has the context for it.

The read path serves most of this already. Each `/never-hit` row carries
`first_known_at` and `dates_capped`, and each reply carries `watched_since`.
`service_probe_locations` keeps each probe location's first and last hit per
environment. `/unreached-clusters` filters on `known_for_days` but carries no
age on its rows, so per-cluster ages are read-path work, not a schema
change. Two facts have to
travel together, because either alone misleads: how long the finding has been
dead, and how long Otherlode has been watching. "Dead for 90 days" says nothing
until the reader knows whether the window is 90 days or three years.

The age gap this once waited on is closed. `otherlode-server` keeps location
dates once per service (server ADRs 0021 and 0027), so a method's age no
longer stops at the oldest in-scope instance or the retention window, and
every reply carries `watched_since`. The server also keeps service-wide
dates for each keyed branch outcome (its ADR 0025), so branch-level ages are
there too; only a keyless outcome stays capped. A first cut of the manifest
can still be method level, which the JaCoCo join below already assumes.

Phase two, JaCoCo for the vacuous test case. Needed only for the surviving
case above, and only once the manifest stands on its own. JaCoCo's runtime
dumps and resets execution data per test (`IAgent.getExecutionData(true)`),
which gives a test-to-method map to intersect with the never-hit set. Otherlode
never runs in the test JVM: the join is offline on class, method name and
descriptor, the key both already carry. The two agree more than they appear
to, since ADR 0003 takes its per-class count array from JaCoCo, ADR 0015 uses
JaCoCo's own `SyntheticFilter` allow-list with one refinement, and
`BranchSiteAnalyzer` tolerates JaCoCo-instrumented bytecode for the `$default`
and coroutine shapes, confirmed against 0.8.13's offline `Instrumenter`, though
not for the exact-body rules (ADRs 0052 and 0053). Branch level will not
join, because JaCoCo's branch identity is merge-point based while Otherlode's
slots are allocated in encounter order, so a first cut is method level only.
Inline probes stay excluded, as ADR 0025 and the server's rules exclude them
already. Set JaCoCo's `includes` to the agent's `includePackages`: it bounds
the per-test dump cost and lines the two sets up by construction.

Open before any of this is built:

- How the manifest shows a keyless branch outcome, whose dates stay capped
  (server ADR 0025).
- What the manifest says about a finding whose observation window has holes,
  an instance absent for a month.
- Whether the manifest carries the exclusions the server already tracks
  (inline probes, generated methods, disabled-module endpoints) as evidence
  beside a finding, rather than filtering them out where no reviewer sees
  them.
- Whether any of it sits behind publishing. Nothing is published anywhere,
  so no adopter can run the agent yet, let alone point an agent at its
  output.


### A merge check for pull requests that only delete what production never runs

Raised on 2026-10-26 by Luke, from Matt Pocock's idea of checking deterministically whether a PR can merge without review, under strict rules: it only reorganises code, leaves the module graph alone and does not lower test coverage. Those rules come from the diff and the build. Otherlode can add the one rule they cannot check: the PR changes or deletes no code that production ran.

The shape it would take is a check, in the adopter's CI or their coding agent, that reads the deletion manifest above. For each method, branch or class the PR deletes or changes, it confirms that the server lists it as dead, for at least a window the adopter sets, on a scope that is complete (no stripped runs, no counts behind, no skipped class). Anything else fails the check. Otherlode supplies the observation and how long it has held, and the adopter's rule sets the threshold, so it stays inside ADR 0015.

Two of the cases in `docs/site/call-graph.md` "Before you delete" could be hard rules of the check: refuse a deletion from a `Serializable` class without an explicit `serialVersionUID`, and from a method that carries a framework's registration annotation. A change, unlike a deletion, can alter code that ran through a renamed override, a changed constant or a reordered static initialiser, which is why deletion-only is the strong form.

Open: whether this is a server API, a CLI over it or a GitHub check; how a diff maps to the agent's identifiers (methods and branch keys, not lines); and whether "changes" can be allowed at all, or only deletions. It needs the deletion manifest first, and a grill before any design.

### A transformer later in the chain replacing the agent's bytes

The third failure past `onTransformation`, and the one ADR 0028 does not
cover. The class is defined and running, with the woven probes gone, so no
comparison against the loaded set can see it: it is present, and its counts
sit at zero exactly like a class that loaded and was never initialised.

The one signal that separates them is reading the loaded class for
`$otherlodeProbeCounts`, and `Class.getDeclaredFields()` resolves every field's
type. Confirmed on JDK 22: a field type `findLoadedClass` reported absent was
loaded by the call itself. A detector that manufactures class loads corrupts
the data it reports on, which is worse than the gap. It also needs a second
agent in the chain that discards its input bytes rather than building on them;
OpenTelemetry's agent carries the same exposure.

### JFR-sampled observed edges

An opt-in overlay marking which static call edges were actually taken, from
`jdk.ExecutionSample`. The wire shape leaves room for an additive marking on
an edge. It gets its own grill once real manifest sizes are known; per-call
dynamic edge tracking stays rejected.

### No CI-gate or threshold helper in the testkit

The testkit stops at query primitives on purpose. Baking in a rule for when
a count is low enough to fail a build is the confidence policy ADR 0015
keeps out of the agent, so composing one is an adopter's own call.

### An earlier first manifest

Server ADR 0087 holds back every never-loaded claim a run's classes would
make until the run delivers its first delta batch. The first flush waits a
random offset within the flush interval (`ExportScheduler`), so that window
lasts up to one interval: 14 to 44 seconds on the soak at 60 seconds. A
first manifest and delta batch sent soon after startup would shrink it to
about a second. Keep the jitter for every later flush, and spread the early
one over a few seconds so a fleet started together does not reach the
collector on one tick. Speed only: the hold-back is correct without it.

### Small gaps the landed work left

Each was recorded when its work landed and waits for a reason to touch the
code.

Settings:

- No WARNING for an `OTHERLODE_*` variable or `otherlode.*` property the
  agent does not know, so a typo is ignored without a sign.
- Option parsing and service-name detection still run with `enabled=false`.
- No warning for `otelBridgeEnabled=true` with `endpointsEnabled=false`.
- The service-name detector's YAML reader covers block mappings only. A
  Spring name written as a flow mapping is not detected, where
  OpenTelemetry's detector would find it.
- A blank OpenTelemetry system property falls through to its environment
  variable, where OpenTelemetry lets it hide the variable.

Endpoints:

- Ktor regex routes merge with their parent: `PathSegmentRegexRouteSelector`
  adds nothing to the template. It is absent from Ktor 2.0.3, and its
  `getRegex()` returns a `kotlin.text.Regex` the shaded jar renames, so a
  fix reads `toString()` and has to decide how a pattern holding `/` or `:`
  becomes one segment.
- The OTel bridge duplicates a route under a Spring WebFlux base path with
  OpenTelemetry's library instrumentation, which adds the base path where the
  bridge cannot see the unprefixed route (ADR 0019's 2026-10-18 amendment).
- A registered servlet whose superclass is defined in memory, with no class
  file, switches the servlet module off with `ROUTE_WALK_FAILED`: the
  declare-time walk reads class files by resource (ADR 0074's 2026-10-20
  amendment). It could read that superclass from the loaded class, as the
  type matcher does.
- JSP pages are not counted: each runs inside the container's one JSP
  servlet, which the servlet module leaves out (ADR 0074). Counting a page
  needs a hook in the JSP engine.
- The servlet module counts a request a second time when a servlet calls
  another servlet's `service` directly before the container initialised the
  other one, since the hook tells the matched servlet by the name in its
  `ServletConfig` (ADR 0074's second 2026-10-18 amendment).
- The OTel bridge records OpenTelemetry's `HTTP` verb for an unknown method
  as an endpoint of its own.
- An unclosed brace in a route template swallows the slashes after it, and
  a regex holding `}` (`{p:[^}]+}`) closes early. `RouteTemplateNormalizer`'s
  KDoc says an unclosed brace is kept as written.
- Weld's proxies are not recognised as runtime-generated, since their
  naming has not been read from Weld's source, so a JAX-RS resource under
  CDI counts twice.

Methods, branches and generated code:

- A class kotlinc regenerated from a library's inlined object
  (`Foo$bar$$inlined$sortedBy$1.compare`) keeps its METHOD probe at a
  library line, and reads as never hit when the sort saw one element.
- A nested `try`/`finally` written on one line loses one `FINALLY_COPY`,
  since kotlinc gives the outer copy no line number. Contrived.
- Routine outcomes (ADR 0046): a throw path whose message reads another
  class's Kotlin property, or formats with `String.format`, is not
  `THROW_ONLY`; javac's try-with-resources is read only at the resource's
  null check, which is `NULL_DEFAULT`; a `Throwable` the analyser cannot
  read counts as one when its name ends in `Exception` or `Error`.
- Mockito's named-module helpers (`$MockitoModuleProbe$`,
  `InjectionBase$<n>`) are not recognised as runtime-generated (ADR 0029).
- `LoadedClassSweep` drops every synthetic class, so a multi-file part that
  reached no transformer is not reported.
- Two narrow cases still read a woven class's class file through its loader
  (ADR 0052's amendment): a class with no code source or one of another
  shape, and a class transformed while its jar shape warms up. A loader that
  defines child-first but serves resources parent-first then hands the agent
  its parent's copy. Detecting the mismatch waits until a loader of that
  shape turns up.

Names:

- A Kotlin extension call reads as its static facade call
  (`StringsKt.toDoubleOrNull(value)`), and a mapped built-in as a Java call
  (`this.length()`). Telling an extension apart needs the callee's Kotlin
  metadata. A Scala `object` read through `MODULE$` is a placeholder until
  its shape is confirmed.
- A javac inner-class constructor with no generic types has no `Signature`
  to drop its outer instance by, so the server shows `this$0`. A flag read
  from the class's `InnerClasses` attribute would close it.
- A receiver lambda whose captured values come first gets no
  `extension_receiver` flag, since only the first parameter is read.
- `runDemoStack`'s printer prints JVM names on its endpoint and
  optional-parameter lines, and an any-verb route as `* /checkout` where the
  server shows `ANY /checkout`.

Dependencies and the testkit:

- A `byte-buddy-agent` jar flat in the `WEB-INF/lib` of a war an
  application server deploys is turned away by the sweep's agent-jar rule
  and reads as no dependency rather than as one. An unpacked Spring Boot
  application on the classpath lists it as one (ADR 0030, amended
  2026-10-14).
- A packed Spring Boot jar's nested jars are listed where the fat jar sits
  in the search order, though Boot's loader searches them after the whole
  system classpath. It changes which jar keeps a shared identity's location
  and class names only when the fat jar shares `java.class.path` with other
  entries, as in `java -cp app.jar:x.jar ...JarLauncher`; `java -jar` leaves
  only the fat jar.
- `withHomeAsTilde` turns a home of `C:\` into `C:`, so on Windows every
  `C:\...` location would read as `~\...`. A root home should change
  nothing.

Overhead and memory:

- The JMH micro suite runs in no workflow, so it has no leg on any JDK.
- Overhead results live in each run. Committing them to a results branch
  waits until a trend view across months is wanted.
- Condition text is not interned (`MetadataCompaction`), a possible saving.
- A Scala 3 enum costs, for each of its classes transformed, a read of its
  companion and of each parameterised case's class (only that class's
  `ordinal` body), which grows with the square of the case count: about
  6,900 reads for an 80-case enum, once, at load. Not measured since the
  reads were cut to `ordinal`; the 2026-10-15 review measured an 80-case
  enum's analysis pass at 210 ms with the field route these replaced, and
  at 273 ms with full case-class reads, an upper bound for this route. An
  all-singleton enum reads only its companion.
- A local Scala 3 enum's companion and cases each pair the companion by
  reading every class it lists, and the pairing runs two or three times per
  class: about 9 to 11 class reads for a companion and 7 to 9 for a case,
  once at load. Not measured, and local enums are rare.

Ideas nobody has asked for:

- A server-side counterpart to `VisibilityFloorTest`, run over fixture
  payloads.
- A "persistent field never read" finding: a stored column no application
  code reads. It would come from the adopter's own field reads and be
  mostly the server's work.

### Compiler shapes not yet read

What the compiler canary and the reviews found that the agent does not
read. Each reads as an unread shape, never a finding, unless it says
otherwise. ADRs 0054 and 0055 hold the rule.

- Kotlin: a top-level `data object` whose name holds a `$`, written in
  backticks. Its `toString`, `hashCode` and `equals` are not marked
  `DATA_CLASS`, so they read as never-hit rows, not as an unread shape
  (ADR 0026, 2026-11-09 amendment). The second analysis walk has no
  `InnerClasses` entry to take the simple name from.
- Kotlin: a delegation forwarder specialised for a type argument, as in
  `class StringFeed(inner: Feed<String>) : Feed<String> by inner`, calls
  another descriptor and adds a `checkcast` or a boxing call. A class that
  delegates through a property typed as a sub-interface,
  `class ViaSub(private val inner: Sub) : I by inner`, reads a field whose
  type the class does not implement directly. Neither is marked
  `CLASS_DELEGATION`, so both read as never-hit rows, not as an unread
  shape (ADR 0090).
- Scala 3: backticked case names, an enum that overrides or inherits
  `productPrefix`, and two case names with the same hash. An enum whose
  singleton never reads its name gets no `$name` field and a `$new` calling
  `<init>(I)V`, and every enum after it in the same source file gets
  singleton fields whose suffixes differ (`$name$1` beside `_$ordinal$2`),
  so its singleton's `ordinal` is held as an unread shape too. Scala 3.3
  at its default Java 8 target writes `valueOf` and `fromOrdinal` with a
  `StringBuilder`, which reads as unread shapes until it is read (ADR 0055,
  amended). A local enum declared in a static context, a constructor
  argument (`class Sub extends Base({ enum E ... })`) or a `@static` method
  at 3.10.0, has a singleton `readResolve` calling the host's lazy accessor
  with `invokestatic`, which reads as an unread shape. When a companion's
  `valueOf` reads as an unread shape, so does every other method there
  the JVM knows as `valueOf(String)`, the adopter's included, since which
  one is scalac's is not certain (ADR 0054, amended 2026-10-16).
- Unread shapes are recorded at transform time, before ADR 0007's commit
  point, so a transform that then fails is still counted in the first-flush
  summary, as are outcome counts and the received-bytes count. Classes
  first loaded after the summary are never logged.
- kotlinc: a string `when` whose `null` shares a branch with a literal
  (`"a", null -> ...`) is not read by ADR 0038's lowering, so its collision
  sides read as unread shapes; kotlinx-coroutines' `DebugKt` has one.
- kotlinc 2.2 and later under an explicit `-jvm-default=disable` make each
  implementing class's stub a bridge, which has no probe, so a call typed
  as a super-interface whose sub-interface overrides the default does not
  reach that sub-interface's `$DefaultImpls` body. The default mode from
  2.2 is unaffected.
- javac 25 at `--release 21` lowers an enum pattern switch through
  `typeSwitch` with ConstantDynamic `EnumDesc` arguments, and every javac
  lowers a qualified enum label the same way. `bootstrapSwitch` reads
  neither, so those cases keep numeric keys (readability only, ADR 0038's
  amendment).
- `$default`'s super-marker null check is not checked by the mask rule.
  Nothing has shown a body where that matters.

### Deliberate v1 boundaries

Not gaps, and not on anyone's list: static attach only (ADR 0013), no
redefinition of a woven class whose class file changed (ADR 0005, which
accepts one whose class file did not), the
static scan not opening `BOOT-INF/lib` nested dependency jars, the
classpath blind spot for app-server, OSGi and plugin-loaded deployments, and
include rules being required, with no `includePackages=*` to ask for every
class (ADR 0033).
Each ADR named has the reasoning and what it would take to change.

## Cloud session build notes

What a fresh cloud session needs for this repo's build:

- Maven Central has answered 429 through the sandbox proxy. A user-level
  Gradle init script in `~/.gradle/init.d` that points every repository
  at Google's mirror (`maven-central.storage-download.googleapis.com/maven2`)
  works. Never put it in the repo.
- The build compiles against JDK 17 and 25 toolchains, and their
  download through foojay gets 403. `apt-get install openjdk-17-jdk-headless
  openjdk-25-jdk-headless` works.
- The `ktlint` CLI the chunked-build command runs is not preinstalled; the
  1.5.0 release binary from GitHub works.
- `buf` is not preinstalled; `go install github.com/bufbuild/buf/cmd/buf@v1.50.0`
  works. Pushing to the Buf Schema Registry needs Luke's `BUF_TOKEN`.
