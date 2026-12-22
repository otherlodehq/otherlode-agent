# Otherlode

The Java agent counts which methods, branches and endpoints a running JVM application uses, and sends the counts to Otherlode, directly or through a collector. The agent records and reports; Otherlode adds the counts up and judges them. This glossary defines the words that the agent, the testkit, the collector and the Go agent share.

"In scope" here means inside the `includePackages` rules. The adopter is whoever runs the agent on their application.

## Language

### Recording

**Probe**:
One counter woven into a class when it loads, at a method's entry or on one outcome of a branch.
_Avoid_: counter, hook, instrumentation point

**Probe index**:
A probe's slot in its class's count array, fixed when the class is woven.
_Avoid_: probe ID

**Class ID**:
A small integer that stands for a class in a run's payloads. It means nothing outside that run.

**Layout hash**:
A hash of a class's method and branch signatures in slot order. It tells apart two loads of a class with the same name but different code.

**Branch site**:
One conditional jump or switch in a method's bytecode. In Go source, an `if`, a `switch` or type switch, a `select`, or a loop with a condition or a range clause.
_Avoid_: decision

**Branch outcome**:
One way out of a branch site: a conditional's true or false side, one case of a switch, or its default. A Go loop's one outcome is its body running.
_Avoid_: edge, branch (alone), arm

**Routine outcome**:
A branch outcome that isn't worth a person's time when it never runs: a null default, a path that only throws, the cleanup copy of a `finally` body, or in Go an error check that only passes the error up. It is counted and shown, but is never a finding.
_Avoid_: noise, false positive, uninteresting branch, defensive branch

**Condition**:
The expression that a branch site tests, written out in the source language.
_Avoid_: test, predicate

**Branch index**:
A branch outcome's number within its class, for one build. The same number can name another outcome in the next build; a branch key is what survives.
_Avoid_: branch id, stable branch index

**Branch key**:
An opaque token that names one branch outcome across builds and instances. It is absent when the agent can't name the outcome safely.
_Avoid_: branch id, stable branch index, branch hash

**Site key**:
An opaque token that names one branch site across builds and instances, as a branch key names one of its outcomes.
_Avoid_: site id, condition hash

**Guarded code**:
The lines and calls of a method that can run only through one branch outcome.
_Avoid_: region, dominated code, dead code

**Guard**:
The innermost branch outcome that a call edge or a branch site sits behind.
_Avoid_: parent branch

**Inlined copy**:
A branch site that the compiler copied into a caller from an inline function.
_Avoid_: inlined branch, foreign branch

**Coroutine machinery**:
The jumps, methods and continuation classes that kotlinc adds to run a suspend function or suspend lambda as a state machine. None of it is the adopter's code, so none of it is probed.
_Avoid_: coroutine noise, state-machine branches

**Generated method**:
A method that a compiler wrote from a declaration, such as a data class's `copy`, an enum's `values` or a Scala case class's `apply`. In Go, any function in a file with Go's generated-code header. It is probed and marked, and is never a finding.
_Avoid_: synthetic method (a JVM flag; these are not synthetic), compiler method

**Unread shape**:
Code that looks like compiler output but matches no shape the agent has read for that compiler. It is counted and listed apart, and is never a finding. The name says that the agent couldn't read the code, and claims nothing about who wrote it.
_Avoid_: unrecognised, unknown, suspected generated, unclassified

**Read release**:
A compiler release whose output the agent's shape rules were checked against.
_Avoid_: supported version, known compiler

**Runtime-generated class**:
A class that a framework made in memory and named after one of the adopter's, such as a Spring CGLIB proxy, a Hibernate proxy or a Mockito subclass. The agent never reports one.
_Avoid_: proxy class (a Spring bean proxy is one kind of it), synthetic class (a JVM flag; these are not synthetic), skipped class (one the agent wanted and could not have)

**Enhancement method**:
A method that a JPA enhancer added to an entity class the adopter wrote, such as Hibernate's `$$_hibernate_` methods. It is never probed.
_Avoid_: generated method (compiler output that stands for a declaration), synthetic method (a JVM flag; these are not synthetic)

**Skipped class**:
An in-scope class that the agent could not instrument. It is reported with a reason.
_Avoid_: failed class, excluded class (excluded means outside `includePackages`)

**Unconfirmed class**:
A class that the agent wove and has no evidence yet that the JVM defined. Its probes are held back until there is some.
_Avoid_: withheld class, undefined class, failed class (a skipped class is the one that failed)

**Class that failed to load**:
A class that the agent wove and the JVM tried to define and could not, for example because a supertype is missing. It is a deployment to fix, never dead code.
_Avoid_: failed class (a skipped class is the one that failed), never loaded (a status for code nothing used, and this class may have been used)

**Class that failed to initialise**:
A class that the JVM defined but can never run, because its verification or its static initialiser failed. It is a deployment to fix, never dead code.
_Avoid_: failed to load (the JVM defined this class), broken class, unrunnable class

**Class file**:
A class's bytes as the compiler wrote them, read through the class's own loader. The agent reads a body's shape from these.
_Avoid_: on-disk bytes (it may be a jar entry), original bytes, captured bytes

**Received bytes**:
A class's bytes as they reach this agent, after every earlier transformer. The agent weaves probes into these.
_Avoid_: captured bytes, transformed bytes

**Earlier transformer**:
Another agent's transformer that the JVM calls before this one on the same class, such as JaCoCo's or AspectJ's weaver.
_Avoid_: foreign agent, other instrumentation

### Export

**Flush**:
One scheduled send of a delta batch and any manifest entries not yet delivered.

**Complete flush**:
A flush whose earlier delta batches were all confirmed. Its last batch says so.
_Avoid_: successful flush, finished flush

**Delta batch**:
The payload that lists every probe whose hit total changed since the last confirmed delivery. An empty one says that the process is alive.
_Avoid_: metrics, snapshot

**Pending counts**:
Hits or manifest entries that a run sent and nothing confirmed. While a run has any, its zero counts are no evidence that code never ran.
_Avoid_: lost hits, dropped deltas

**Starting**:
The state of a run from the agent's start until the application's class loading settles. A live run's zero counts are no evidence while it is starting. It is reported apart from pending counts.
_Avoid_: pending, warming up

**Hit total**:
A probe's count since its process started. Every payload carries the total, never the hits since the last one.
_Avoid_: delta, hits since last flush, increment

**Probe manifest**:
The payload that says which class, method, line and branch each probe is in, and which classes were skipped. It arrives in parts, as classes load.
_Avoid_: metadata, symbol table

**Service**:
One program, known by its namespace and its name together, as in OpenTelemetry. The same name in two namespaces is two services.
_Avoid_: app, application, dataset

**Namespace**:
The group a service belongs to, such as one team's or one product's services. It is part of the service's identity.
_Avoid_: team, group, owner, project

**Unspecified namespace**:
The namespace of every service that names none. It is a namespace of its own and never matches a named one, even one called `none`.
_Avoid_: default namespace, no namespace, `none`

**Service instance**:
A process as Otherlode sees it, identified by `service.instance.id`. By default each process gets a new ID. An adopter can pin the ID, and one instance then has several runs.
_Avoid_: node, pod, host

**Run**:
One process, from the agent's start to its exit. Class IDs, endpoint IDs and hit totals mean something only within a run.
_Avoid_: session, boot, incarnation

**Run ID**:
A random ID that the agent makes for each process and puts on every payload. It differs between two runs of one pinned instance ID.
_Avoid_: process ID (the operating system's PID), boot ID

**Test run**:
A run of the adopter's tests, marked by the test-run setting. It names the tests that call production code and counts towards no finding.
_Avoid_: test environment (an environment is a deployment, and a test run is told apart by its flag), test JVM, test instance

**Receiver**:
Whatever `exportUrl` names: a collector, or Otherlode's ingest.
_Avoid_: backend, server, endpoint (an endpoint is an HTTP route the agent counts)

**Collector**:
A receiver that forwards to Otherlode. `otherlode-collector` is the production one. In this repo the demo's stub and the testkit's `OtherlodeTestCollector` stand in for it.
_Avoid_: ingest, backend

### Endpoints

**Endpoint**:
One HTTP verb and route template that a framework serves. The server, the port and the handler are not part of its identity.
_Avoid_: route (the template is the route; the endpoint is verb plus template), mapping, handler

**Route template**:
An endpoint's path pattern, rewritten into one form for every framework, such as `/orders/{id}`.
_Avoid_: path, pattern, URL

**Regex template**:
The template of an endpoint that a framework matches by a regular expression alone. It is the expression as written, and is not a path.
_Avoid_: regex route (the route is the endpoint; this is its template), raw path

**Servlet pattern template**:
The template of a servlet mapping that no path can express, such as `*.do` or the default mapping `/`. It is the pattern as written.
_Avoid_: servlet regex, wildcard route

**Endpoint ID**:
A small integer that stands for an endpoint in a run's payloads. Like a class ID, it means nothing outside that run.

**Handler**:
The method or object that the framework invokes for an endpoint.
_Avoid_: controller, action

**Registrant package**:
In Go, the import path of the code that registered an endpoint. It says whose route it is when the handler is someone else's, such as a middleware's.
_Avoid_: owner, caller package

**Forwarder table**:
The agent's own map from a pass-through that a framework can report as a handler to the probed method behind it. It is never sent.
_Avoid_: alias table, handler map

**Discovery source**:
How the agent learned of an endpoint: by registration, when the framework declared it, or by dispatch, when a request matched a route that nothing had declared.

**Endpoint module**:
The part of the agent that counts and lists the endpoints of one framework. One that can no longer vouch for its counts disables itself and is reported as disabled.

**Never called**:
An endpoint that the framework registered and that no request has matched, in any instance in scope.
_Avoid_: unused endpoint (the product phrase, not the observation), dead

**Owned servlet**:
A servlet whose routes another endpoint module counts, such as Spring's `DispatcherServlet`. The servlet module leaves it out.
_Avoid_: framework servlet (a framework servlet no module counts behind is an ordinary servlet)

**Route bridge**:
The endpoint module that counts the route OpenTelemetry worked out for a request, where the others hook a framework. It learns of an endpoint only by dispatch.
_Avoid_: OTel module, adapter

**Framework marker**:
A class whose loading shows that one framework's routing is set up to serve. In Go, a framework package that the binary links, which claims only that it is linked. The agent reports the marker; whether the routing is covered is for the server to decide.
_Avoid_: framework detection, uncovered framework (that is the server's verdict, not the observation)

**Inherited annotation**:
A JAX-RS annotation that a resource method takes from the method it overrides or implements, because it has none of its own.

### Optional parameters

**Optional parameter**:
A value parameter declared with a default, so that a caller may leave it out.
_Avoid_: default argument, defaulted parameter

**Omission**:
One call that left an optional parameter to its default.

**Omission probe**:
The counter of one optional parameter's omissions. It is reported under the function that the parameter belongs to, although it sits in a method the compiler made.
_Avoid_: argument probe, default probe

**Default-filling method**:
Kotlin's synthetic `f$default`, which fills in the omitted parameters of `f` and calls it.

**Default getter**:
Scala's `f$default$N`, which returns the default of one optional parameter.
_Avoid_: default method, default accessor

**Never supplied**:
An optional parameter that every caller left to its default.

**Always supplied**:
An optional parameter that every caller gave a value, so its default is never used.

**Inline method**:
A Kotlin `inline` function. Its body is copied into Kotlin callers, so its own count says little and it is never reported as never hit.

### Call graph

**Call edge**:
One caller method's static reference to one callee method, or to a class whose static initialiser the reference runs. It says that the caller can reach the callee, not that it did.
_Avoid_: call site (one invoke instruction; never on the wire), edge (one outcome of a branch site), dependency (a jar, never an edge)

**Creation edge**:
A call edge from a method to a body it hands to something else to run: a lambda body, a method passed by reference, or a method of a body class.
_Avoid_: defines edge, lambda edge

**Lambda body**:
The method that a compiler made from a lambda or a by-name argument, such as `main$lambda$0`. It holds the adopter's code and is probed like any method.
_Avoid_: synthetic method (kotlinc's bodies are not synthetic), anonymous function

**Supertypes**:
A class's superclass and direct interfaces, sent so that a call to a method can be widened to its overrides.

**Pass-through**:
A compiler-made method that only forwards, such as a bridge, an `access$` accessor or a `@JvmOverloads` overload. The call graph skips it and ties its callers to what it calls.

**File facade**:
The class that kotlinc makes for a file's top-level functions and properties, such as `DemoServerMainKt`. A person knows it as the file.
_Avoid_: Kt class, facade class, file class

**Static forwarder**:
A static method that scalac puts on a class only to call the same method on its object or companion.
_Avoid_: mirror method, forwarder alone (it also names scalac's `$adapted` boxing forwarder and the forwarder table's entries)

**Multi-file facade**:
The class that `@file:JvmMultifileClass` makes to join several files under one name. It holds only forwarders. The code is in one part class for each file.
_Avoid_: combined facade

**Body class**:
A class that exists only to carry code its creator hands to something else: an anonymous or local class, an object expression, or a Kotlin lambda or reference compiled to a class. Its creator counts as the caller of every method in it.
_Avoid_: lambda class for every body class (it names only the Kotlin lambda kind, and a Java lambda is a hidden class with no class file), adapter (Scala's boxing forwarder), callback

**Unreached cluster**:
A root and every never-hit method that would have no caller left if the root were deleted.
_Avoid_: dead cluster, dead code (a verdict, not an observation)

**Outside caller**:
A reason that code outside scope may call a method: it overrides a method of an out-of-scope type, such as `Runnable.run`, or carries an annotation that a framework calls methods by, such as `@EventListener`. It labels a root and changes nothing else.
_Avoid_: entry point (a root may be deep inside the code), framework method (`Object.toString` is no framework's)

**Root**:
The never-hit code that an unreached cluster starts from. A method root is *uncalled*, *called from outside scope*, *called only by tests*, *reached from hit*, or in Go *callers not recorded*. An *untaken outcome* root is one side of a condition in a method that ran. A *class finding* root is a class that holds a class finding.
_Avoid_: entry point (a root may be deep inside the code), node

### Dependencies

**Dependency**:
One jar on the classpath that holds none of the adopter's own code, identified by its `groupId:artifactId` where it names one. The version is not part of the identity. In Go, a module in the binary's build info, identified by its module path.
_Avoid_: library, artifact, jar (as synonyms), call edge (a dependency is never an edge)

**Reference**:
A mention of a class in the adopter's bytecode that the running JVM can need, such as a call, a cast, a supertype or a runtime-visible annotation. It is wider than a call edge. In Go, a use of a package outside the include rules, a blank import included.
_Avoid_: usage, import (on the JVM, a source-level notion with no bytecode trace)

**Absent reference**:
A reference to a class that no loader can find, such as one guarded by a check for an optional library.

**Live reference**:
A reference held by a method with hits, or by a class itself, such as its supertype or an annotation on it, when that class loaded.

**Unloaded dependency**:
A dependency on the startup classpath from which no class has loaded.
_Avoid_: never loaded (a class's status), unused dependency (the product phrase, not the observation)

**Unreferenced dependency**:
A dependency with a loaded class that nothing in the adopter's code references. It is often a library that another library needs.

**Unreached dependency**:
A dependency that the adopter's code references only from methods never hit or classes never loaded.
_Avoid_: dead dependency (a verdict, not an observation)

**Resources-only dependency**:
A dependency with no classes in it, such as native libraries or web assets. Nothing can be said about its use, and it is never unloaded.
_Avoid_: empty jar (it holds files, just no classes)

**Dependencies listed**:
The state of an instance whose whole startup listing of dependencies has been delivered. Before it, an empty list means "not listed yet", never "none".
_Avoid_: listing complete (the agent's own state, before anything is sent)

**SBOM**:
The software bill of materials that an application's build writes, in CycloneDX JSON. It names each component the build resolved and what depends on what.
_Avoid_: BOM (a Maven import of managed versions), dependency tree (Maven's printed output, not a file the application carries)

**SBOM match**:
How a dependency relates to its run's SBOM: *matched* to one component, *not listed*, or *ambiguous* when the agent can't single one out.

**SBOM coordinates**:
The group, name and version that the SBOM gives a matched component. They are shown beside a dependency's identity and never become part of it.
_Avoid_: identity (the agent's own reading of the jar)

**Direct dependency**:
A component that the application's build declares itself, which the SBOM shows as a dependency of its root component.
_Avoid_: declared dependency (a build-file term the agent never reads), top-level dependency

**Dependency path**:
The chain of SBOM components from a direct dependency down to a dependency. One dependency can have several.
_Avoid_: dependency chain, brought in by (the label the web app shows, not the term)

### Testkit

**Settled**:
The state in which every hit made before a given moment has reached the test collector.
_Avoid_: flushed, synced

### Static baseline

**Static baseline**:
An inventory of the in-scope classes on the classpath and their methods, read from class files without loading any class. It is sent once per process, when the setting is on.
_Avoid_: inventory, classpath scan (the scan is the act; the baseline is the payload)

**Class listing**:
A list of the names of the in-scope classes on the classpath, sent once per process. It says which classes a build holds; a static baseline also says what is in them.
_Avoid_: class index, inventory, manifest (the probe manifest is a different payload)

**Declared class**:
A class that the static baseline found and read, with at least one method to probe.

**Unreadable class**:
A class file that the static baseline could not read or resolve.

**Unprobed class**:
An in-scope class with no method to probe, such as an interface with only abstract methods.

**Never hit**:
A probe that a run reported and whose hit total has stayed at zero. The class loaded; the code did not run.

**Final flush**:
The empty delta batch, marked as final, that ends a graceful shutdown. It tells an instance that ended cleanly from one that went silent.
_Avoid_: last batch, shutdown batch

**Final report**:
Everything the Go agent sends as its process exits, of which the final flush is the last part.
_Avoid_: final flush (only the closing batch), exit flush

**Never loaded**:
A class that a complete static baseline declares and that never loaded.
_Avoid_: dead (a verdict, not an observation)

**Class finding**:
A finding about a whole class: never loaded, never initialised or never instantiated. A class holds only the first of these that applies.
_Avoid_: unused class, dead class

**Never initialised**:
A class that loaded and has a static initialiser that never ran. Nothing used its statics or created an instance.
_Avoid_: uninitialised class, dead class, never used

**Never instantiated**:
A class that loaded and none of whose constructors or instance methods ever ran, although it declares some of each.
_Avoid_: unused class, never constructed, never created

**Unused overload**:
A never-hit constructor of a class that was created through another of its constructors. It is the only constructor that is a finding of its own.
_Avoid_: dead constructor, unused constructor (a lone constructor that never ran says the class was never instantiated, not that the constructor is unused)

**Unreported class**:
A class that the JVM loaded and that reached no manifest, neither as a probed class nor as a skipped one.
_Avoid_: deflected class (names one cause of several), missed class, unknown class

**Sweep**:
One pass over every class the JVM holds, to find the unreported ones.
_Avoid_: scan (the static baseline's own act), audit

### Go

**Go class**:
What the Go agent reports as a class, since Go has none. A method's is its receiver type, such as `example.com/shop/orders.Service`. A function's is its source file, such as `example.com/shop/orders/place.go`.
_Avoid_: package (a package holds several Go classes), type (a file is a Go class too)

**Build tool**:
The part of the Go agent that runs during `go build` and weaves probes into the application's packages. It sends nothing; the binary it helps build does.
_Avoid_: compiler plugin (Go has none), Go agent (names the whole: the build tool and the runtime it links in)
