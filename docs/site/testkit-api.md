---
title: Testkit API
description: Every public type, query, wait and exception of the testkit, what each query leaves out, and when it throws instead of answering.
order: 90
---

This page is the reference for the testkit's public API. To set the testkit up and write a first assertion, see [test your app against the agent](testkit).

Everything is in the package `dev.otherlode.testkit`, except the JUnit 5 extension, which is in `dev.otherlode.testkit.junit5`. The examples use Kotlin property syntax. From Java, a property is a getter: `collector.exportUrl` is `collector.getExportUrl()`. Java callers can leave out trailing arguments that have a default.

## Class and method names

Class names are dotted binary names, as the agent reports them.

| Source | Name to use |
|---|---|
| A class | `com.acme.OrderService` |
| A nested class | `com.acme.Outer$Inner` |
| Top-level Kotlin functions in `Orders.kt` | `com.acme.OrdersKt` |
| Top-level Kotlin functions in a file with `@file:JvmName("Billing")` | `com.acme.Billing` |
| A function in a `@file:JvmMultifileClass` file | The part class, `com.acme.Billing__OrderTotalsKt` |

In the last case, `com.acme.Billing` holds only forwarders to the part classes, so query the part class to count calls.

A method name is the name in the source. A constructor is `<init>` and a static initialiser is `<clinit>`. A method descriptor is the JVM's, such as `(Ljava/lang/String;I)V`. Where a query takes one, `null` matches every overload.

## OtherlodeTestCollector

An HTTP server that accepts the agent's payloads and answers questions about them. It is `AutoCloseable`, so use it in a `use` block or a try-with-resources statement. The agent must run with `exportUrl` pointing at the collector and with `includePackages` set, since without it the agent disables itself and sends nothing.

A collector can hear from several agent instances. Every query merges them by name: a class, method or endpoint is the same one whichever instance reported it, and no result names an instance.

### Start and stop

| Member | Description |
|---|---|
| `OtherlodeTestCollector.start(port: Int = 0)` | Starts a collector on `localhost`. Port `0` picks a free port. Its threads are daemon threads, so it never keeps the JVM alive. Throws an `IOException` if it can't bind the port. The exception isn't declared, so Java code has to catch `Exception` instead. |
| `exportUrl: String` | The URL to give the agent's `exportUrl` option, such as `http://localhost:54321`. |
| `close()` | Stops the server. A wait that is running or starts later throws `IllegalStateException`, unless its condition already holds. |

### Waits

A wait blocks until its condition holds, and throws `TimeoutException` if the timeout, a `java.time.Duration`, runs out first. It throws `IllegalStateException` if the collector [has rejected a payload](#rejected-payloads), or was closed before the condition held.

| Wait | Returns when |
|---|---|
| `awaitSettled(timeout)` | Every hit made before the call has arrived. See [below](#when-an-instance-has-settled). |
| `awaitProbe(className, methodName, timeout)` | An instance has reported that method. |
| `awaitEndpoint(verb, routeTemplate, timeout)` | An instance has reported that [path endpoint](#endpoint-queries). |
| `awaitDependency(groupId, artifactId, timeout)` | An instance has listed that dependency. |
| `awaitDependenciesListed(timeout)` | At least one instance has been heard from, and every instance heard from has finished listing its dependencies. An agent whose listing failed never finishes, so the wait times out. |
| `awaitNextFlush(timeout)` | A delta batch has arrived since the call. The agent sends one on every flush, even when no count changed. |

#### When an instance has settled

`awaitSettled` needs at least one instance, and returns once each instance heard from has done one of these:

- Sent two complete flushes since the call. The first can have read its counts before your last action, and the second can't have.
- Ended with a complete shutdown flush.

An instance doesn't settle while its latest payload says that its counts are pending, or, for a running instance, that it is still starting. The agent says it is starting until your application has loaded its classes, for at most ten flush intervals, so allow for that in the timeout. An instance that was killed, or whose shutdown flush was not complete, never settles.

The timeout message names each instance that has not settled and why. A method can be reported after its count, so use `awaitProbe` as well before you query a class that loads late.

### Hits

| Query | Returns |
|---|---|
| `wasHit(className, methodName, methodDescriptor = null): Boolean` | Whether any matching method ran in any instance. |
| `hitCount(className, methodName, methodDescriptor = null): Long` | How many times the matching methods ran, summed over overloads and instances. |
| `omissionCount(className, methodName, parameterIndex: Int, methodDescriptor = null): Long` | How many calls left out the [optional parameter](methods-and-branches#optional-arguments) at that zero-based index. |
| `omissionCount(className, methodName, parameterName: String, methodDescriptor = null): Long` | The same, by the parameter's name, which is known only when the class was compiled with debug information. |

These throw [`UnknownProbeException`](#unknownprobeexception) for a method the collector has no probe for, so a method the agent never saw doesn't read as one that never ran. For `omissionCount`, `className` is the class that declares the function. For a Scala constructor default, that is the class itself and not its companion object.

### Findings

Each of these takes no arguments and returns a list.

| Query | Returns |
|---|---|
| `neverHit(): List<ProbeRef>` | Methods and branch outcomes that ran in no instance and are worth a look. See [what it leaves out](#what-neverhit-leaves-out). |
| `neverHitRoutineOutcomes(): List<ProbeRef>` | Never-hit branch outcomes that `neverHit` leaves out because they are [routine](methods-and-branches#routine-outcomes). |
| `neverHitUnreadShapes(): List<ProbeRef>` | Never-hit methods and outcomes that `neverHit` leaves out because they are [unread shapes](methods-and-branches#unread-shapes). |
| `neverLoaded(): List<String>` | Classes that a complete static baseline declares and no instance loaded. Leaves out a class in `failedToLoad()`, and one whose methods are all inline, generated or unread shapes. |
| `neverInitialized(): List<ClassFindingRef>` | Classes that loaded and whose static initialiser never ran. |
| `neverInstantiated(): List<ClassFindingRef>` | Classes that loaded and none of whose constructors or instance methods ran. |
| `failedToLoad(): List<String>` | Classes that the JVM refused to define and that no instance loaded. A deployment problem to fix, never dead code. |
| `failedToInitialize(): List<String>` | Classes that [failed to initialise](#classes-that-failed-to-initialise). A deployment problem to fix, never dead code. |
| `skippedClasses(): List<SkippedClass>` | Classes the agent [could not instrument](#skipped-classes), each with a reason. |
| `unreachedClusters(): List<UnreachedCluster>` | Every [unreached cluster](call-graph) in the call graph. |
| `neverSupplied(): List<OptionalParameterRef>` | Optional parameters that every call left out. Never lists one of a function that can be overridden. |
| `alwaysSupplied(): List<OptionalParameterRef>` | Optional parameters that no call left out, of functions that were called. |

[Classes](classes) has the full conditions for the class findings.

`neverLoaded()` needs `staticBaselineEnabled=true` on the agent, and throws `IllegalStateException` until every chunk of one scan has arrived. It reads each instance's latest complete scan. It ignores the scan of an instance that stopped before it had sent a delta batch or while it was still starting.

Lists are sorted by class name, then method name and descriptor. `neverHit()` and its two companions sort further by kind, line and branch index, and the optional-parameter lists by parameter index. `unreachedClusters()` puts the largest cluster first.

#### What neverHit leaves out

`neverHit()` lists a method or an outcome only when its zero says something and no other result covers it. It leaves out:

- [Inline](methods-and-branches#inline-functions) and [generated](methods-and-branches#generated-methods) methods, and the branches inside them.
- Optional parameters, which `neverSupplied()` and `alwaysSupplied()` cover.
- Static initialisers, and constructors, unless another constructor of the same class ran.
- Methods that could only run through a class in `neverInitialized()` or `neverInstantiated()`.
- A lambda body, when everything that creates it is a never-hit method that is listed or that such a class covers.
- Branches inside a method that never ran, or behind another outcome that is already listed.
- Routine outcomes and unread shapes, which have queries of their own.
- Everything in a class that was [skipped](#skipped-classes), or that [failed to initialise](#classes-that-failed-to-initialise).

#### Skipped classes

When any instance lists a class in `skippedClasses()`, a missing hit says nothing about it, even if another instance counted it. The class, its methods and its optional parameters are left out of `neverHit`, `neverHitRoutineOutcomes`, `neverHitUnreadShapes`, `neverInitialized`, `neverInstantiated`, `neverSupplied`, `alwaysSupplied` and `unreachedClusters`.

Its methods still count as callers in `unreachedClusters()`, so a method that only a skipped class calls starts no cluster. The same goes for a method that a static baseline declares in a loaded class and that has no probe, as in an [unreported class](classes#unreported-classes).

#### Classes that failed to initialise

A class failed to initialise when its static initialiser threw or the JVM's verifier rejected it. `failedToInitialize()` lists such a class when some instance loaded it and none initialised it. It also lists a loaded class that fails with it, because following its superclasses and interfaces leads to:

- a class or interface that the verifier rejected,
- a superclass whose static initialiser threw, or
- an interface whose static initialiser threw and that has a default or private instance method.

A class that failed in one instance and initialised in another is not listed.

A listed class affects the other queries like this:

- `neverHit`, `neverHitRoutineOutcomes`, `neverHitUnreadShapes`, `neverInitialized`, `neverInstantiated` and `unreachedClusters` leave it out. In `unreachedClusters()`, a method that only this class calls starts no cluster.
- `neverCalled` leaves out an endpoint when its handler class failed to initialise in every instance that reports the endpoint.
- `alwaysSupplied` leaves out a parameter when its function is in such a class.

A class whose static initialiser is still running in every instance that loaded it is left out of the same queries, but isn't listed. Until the initialiser ends, a dependency that only the class's unhit methods reference reads `WITHOUT_EVIDENCE`.

### Queries that refuse

Many queries rest on a count of zero, or on a class that didn't load. When an instance could still change the answer, they throw `IllegalStateException` instead of guessing, and the message names each instance and the reason. Call `awaitSettled` first, and `awaitDependenciesListed` before a dependency query.

**Queries that rest on zero counts** are `neverHit`, `neverHitRoutineOutcomes`, `neverHitUnreadShapes`, `neverInitialized`, `neverInstantiated`, `alwaysSupplied`, `unreachedClusters`, `neverCalled`, `unreachedDependencies`, `failedToLoadDependencies` and `failedToInitializeDependencies`. `dependency` is one too, when it would return `UNREACHED`, `NO_LIVE_REFERENCE`, `FAILED_TO_LOAD` or `FAILED_TO_INITIALIZE` and something in your code references the dependency. They throw while any instance is in one of these states:

| Reason in the message | What it means |
|---|---|
| `its payloads say it is still starting` | The application is still loading its classes. Applies only while the instance is live, as defined below. |
| `no delta batch has arrived` | The instance has reported methods but no counts, even if its JVM has exited. |
| `its counts are pending` | A send failed and some counts are still to come, even if its JVM has exited. |
| `the agent's hook on VerifyError was not installed` | The agent can't tell whether the JVM's verifier [rejected a class](classes#rejected-by-the-verifier), so any class with no hits might be one. |
| `2 VerifyError messages in no read format` | The same, for messages the agent couldn't read. |

The full message looks like this:

```text
this query rests on zero counts, and the zero counts of these instances are not evidence that code never ran (a class the verifier rejects fires no probe, and an instance that is starting, has sent no delta batch or has pending counts has not reported all its counts):
  i-1: its payloads say it is still starting
  i-2: the agent's hook on VerifyError was not installed
  i-3: 2 VerifyError messages in no read format
  i-4: no delta batch has arrived
  i-5: its counts are pending
```

**Queries that rest on a class that never loaded** are `neverLoaded`, `unreachedClusters` when the call graph holds a never-loaded class, and any dependency query whose answer would hold a site with `neverLoaded` set. They throw while a live instance is starting, has sent no delta batch or has pending counts, since it may still load the class. An instance is live until it sends a final flush or stays silent for three of its flush intervals, or for an hour if it never gave an interval.

**Queries that rest on nothing loaded from a dependency** are `unloadedDependencies`, when it would list one, and `dependency`, when it would return `UNLOADED`. They throw while an instance that listed the dependency has sent no delta batch or has pending counts, or is live and starting.

Other queries, such as `wasHit`, `hitCount`, `neverSupplied`, `wasCalled` and `endpoints`, answer from what has arrived.

### Endpoint queries

| Query | Returns |
|---|---|
| `wasCalled(verb, routeTemplate): Boolean` | Whether the endpoint was called in any instance. |
| `callCount(verb, routeTemplate): Long` | How many times it was called, summed over instances. |
| `neverCalled(): List<EndpointRef>` | Every endpoint that no instance counted a call to. |
| `endpoints(): List<EndpointRef>` | Every endpoint that any instance reported. |
| `disabledEndpointModules(): List<DisabledEndpointModule>` | The [endpoint modules](endpoints#modules-that-switch-themselves-off) that were off in any instance, with the reason and kind that the newest instance gave. |

`wasCalled`, `callCount` and `awaitEndpoint` normalise the verb and the route, so `wasCalled("get", "/checkout/")` finds `GET /checkout`. They address path endpoints only. A route that the framework matches by a regular expression or a servlet pattern is a separate endpoint, even when its text is the same, and appears only in `endpoints()` and `neverCalled()`. `wasCalled` and `callCount` throw [`UnknownEndpointException`](#unknownendpointexception) for an endpoint that no instance has reported.

`neverCalled()` leaves out an endpoint when:

- Any instance switched off the module that reports it.
- It was only ever found at dispatch, never at registration.
- Its handler class [failed to initialise](#classes-that-failed-to-initialise) in every instance that reports it.

It returns an empty list, whatever the other endpoints did, when a module failed in some instance before it reported any endpoint there, because the list of endpoints may then be incomplete. A module with the kind `CONFIGURED_OFF` or `ROUTES_NOT_COUNTED` doesn't count as failed. Check `disabledEndpointModules()` before you rely on an empty result.

`endpoints()` and `neverCalled()` sort by verb, then route, then path, regex and servlet pattern endpoints in that order. `disabledEndpointModules()` sorts by module name.

### Dependency queries

[Dependencies](dependencies#statuses) says what each status means and what it needs.

| Query | Returns |
|---|---|
| `dependency(groupId: String?, artifactId: String): DependencyStatus` | The status of one dependency. Pass a null or empty `groupId` for a dependency known only by its file name. |
| `unloadedDependencies(): List<DependencyStatus>` | Dependencies with the status `UNLOADED`. |
| `unreferencedDependencies(): List<DependencyStatus>` | Dependencies with the status `UNREFERENCED`. |
| `unreachedDependencies(): List<DependencyStatus>` | Dependencies with the status `UNREACHED`. |
| `failedToLoadDependencies(): List<DependencyStatus>` | Dependencies with the status `FAILED_TO_LOAD`. |
| `failedToInitializeDependencies(): List<DependencyStatus>` | Dependencies with the status `FAILED_TO_INITIALIZE`. |
| `absentReferences(): List<AbsentReference>` | Classes your code references that no class loader could find, such as code guarded by a check for an optional library. |

The lists sort by `DependencyStatus.identityKey`, and `absentReferences()` by class name.

`dependency` throws [`UnknownDependencyException`](#unknowndependencyexception) when no instance has listed the dependency. A shaded jar matches any of the identities it carries. When several dependencies carry the one you ask for, you get the one that has no other identity. If there is no such dependency, the query throws `IllegalStateException`, and the message names each candidate's `identityKey`.

The other six throw `IllegalStateException` in these cases, on top of those in [Queries that refuse](#queries-that-refuse):

| Query | Throws |
|---|---|
| All six | Until the collector has heard from an instance, and every instance heard from has finished listing its dependencies. Call `awaitDependenciesListed` first. |
| `unreferencedDependencies`, `unreachedDependencies`, `failedToLoadDependencies`, `failedToInitializeDependencies` | While any dependency reads `NO_LIVE_REFERENCE` or `LOADED`, since it could belong in the list. The message names each one. Run every instance with `staticBaselineEnabled=true`. |
| Those four and `absentReferences` | When no instance records references. An agent with `includePackages` set always does. |

### Rejected payloads

`rejectedPayloads(): List<String>` gives the reason for each payload the collector refused with HTTP 400, oldest first. Once there is one, the collector's data is incomplete, and every other query and wait throws `IllegalStateException` with a message that starts `this collector rejected` and lists the reasons. Only `rejectedPayloads` and `close` keep working, so a test fails even if it never checks the list.

These are the reasons you may meet:

- **A different version.** The agent's version and the testkit's differ. The reason names both.
- **A second run under one instance ID.** You restarted a JVM with a pinned `serviceInstanceId` against the same collector.
- **A second instance on the extension's collector**, which serves one test JVM. Usually `maxParallelForks` is above 1, or a child JVM also has the agent.
- **A collector in between.** The payload came through an Otherlode collector that removed fields it didn't know.
- **A payload it can't read.** The agent is newer than the testkit, or something else posted to the port.
- **An invalid value.** The run ID, service name or instance ID is empty. A service name or namespace is `.` or `..`. A resource value is over 1024 bytes or holds a NUL. A timestamp or a chunk number is out of range.

## OtherlodeExtension

`dev.otherlode.testkit.junit5.OtherlodeExtension` is a JUnit 5 extension that you register with `@ExtendWith(OtherlodeExtension::class)`. It starts one collector for the whole test JVM and injects it into any test or lifecycle method that has a parameter of the type `OtherlodeTestCollector`. It needs `junit-jupiter-api` on the test classpath.

| Member | Description |
|---|---|
| `beforeAll` | Waits for the agent's first delta batch, and throws `IllegalStateException` if none arrives in time, with a message that gives the `-javaagent` flag to add. Once the wait has succeeded, later test classes skip it. |
| `OtherlodeExtension.collector()` | Returns the collector, for code that can't take a parameter. Throws `IllegalStateException` until the extension has started one. |

The extension doesn't attach the agent. Its collector accepts one agent instance, and keeps running until the JVM exits so that the agent's shutdown flush still reaches it. The extension throws `IllegalStateException` if it can't bind its port or a system property is malformed.

## System properties

The extension reads two system properties from the test JVM. A collector that you start yourself ignores them. A blank value counts as unset.

| Property | Default | Meaning |
|---|---|---|
| `otherlode.testkit.port` | `4319` | The port the collector binds. The agent's `exportUrl` uses the same port by default, so change both together. |
| `otherlode.testkit.startup.timeout.seconds` | `15` | How long `beforeAll` waits for the agent. Must be a positive whole number. |

The agent sends every 60 seconds by default, which is longer than this timeout, so set its `flushIntervalSeconds` to `1` in a test.

## Exceptions

| Exception | Thrown by | Meaning |
|---|---|---|
| `UnknownProbeException` | `wasHit`, `hitCount`, `omissionCount` | The collector has no probe for that method. |
| `UnknownEndpointException` | `wasCalled`, `callCount` | No instance has reported that path endpoint. |
| `UnknownDependencyException` | `dependency` | No instance has listed that dependency. |
| `java.util.concurrent.TimeoutException` | Every wait | The condition did not hold within the timeout. |
| `IllegalStateException` | Every query and wait, and the extension | The collector can't give an answer you could trust. See [rejected payloads](#rejected-payloads), [queries that refuse](#queries-that-refuse), [`neverLoaded()`](#findings), [dependency queries](#dependency-queries) and [the extension](#otherlodeextension). |

The three `Unknown` exceptions extend `RuntimeException`.

### UnknownProbeException

The message gives the first of these reasons that applies:

1. The agent skipped the class. The message has the reason that `skippedClasses()` lists.
2. The class loaded without passing through the agent. See [unreported classes](classes#unreported-classes).
3. A static baseline declares the class, and no instance has loaded it.
4. The class is instrumented, and has no probe for that method, descriptor or optional parameter.
5. No instance has mentioned the class. It is outside `includePackages`, its name is misspelled, or it has not loaded yet.

Cases 3 and 5 can clear up as the application runs, so wait for the method with `awaitProbe` before you ask.

### UnknownEndpointException

The message says which of these applies:

1. An endpoint module is disabled, so the endpoint may belong to it. The message lists every disabled module and its reason.
2. A regex or servlet pattern endpoint has that template, and no path endpoint does. Read it from `endpoints()`.
3. No instance has reported the endpoint.

### UnknownDependencyException

The message names every dependency the collector knows. If there are none yet, it suggests `awaitDependency`.

## Result types

Every result type is a data class. Its constructor and `copy` are internal, since test code only reads these types. A field is null when the fact doesn't apply or isn't known.

### ProbeRef

One method or branch outcome.

| Field | Type | Meaning |
|---|---|---|
| `className` | `String` | The class it is in. |
| `methodName` | `String` | The method it is in. |
| `methodDescriptor` | `String` | The method's JVM descriptor. |
| `line` | `Int` | The source line, or `-1` when it isn't known, as for a class compiled without line numbers or one that never loaded. |
| `kind` | `ProbeKind` | `METHOD` or `BRANCH`. |
| `branchIndex` | `Int?` | The outcome's position within its class, for one build only. Null for a method. |
| `branchKey` | `String?` | An opaque token that names the outcome across builds. Null for a method, and for an outcome that [has no key](methods-and-branches#describing-an-outcome). |
| `inlinedFromClassName` | `String?` | For a branch copied from an inline function, the class that the function came from. |
| `routine` | `RoutineKind?` | Set when the outcome is [routine](methods-and-branches#routine-outcomes). |
| `unreadShape` | `UnreadShape?` | Set when the method or outcome is an [unread shape](methods-and-branches#unread-shapes). An outcome can have both this and `routine`, when its whole method is an unread shape. |
| `outsideCaller` | `OutsideCaller?` | Why code outside your include rules may call the method. Null for a branch. |
| `neverLoaded` | `Boolean` | `true` in a cluster for a method or class root that only a static baseline declares. |

Six more properties hold the same value on every `ProbeRef` a query returns. `inline: Boolean` and `overridable: Boolean` are `false`. `generatedBy: GeneratedBy?`, `parameterIndex: Int?`, `parameterName: String?` and `targetClassName: String?` are null.

Where instances disagree, `line` and `outsideCaller` come from the newest instance, the one whose first payload arrived last.

### OutsideCaller

| Field | Type | Meaning |
|---|---|---|
| `kind` | `OutsideCallerKind` | Why outside code may call the method. |
| `typeName` | `String` | The type outside your include rules that declares the overridden method, or the annotation on the method. |

### ClassFindingRef

Returned by `neverInitialized` and `neverInstantiated`.

| Field | Type | Meaning |
|---|---|---|
| `className` | `String` | The class. |
| `finding` | `ClassFinding` | Which finding applies. |
| `methods` | `List<String>` | The names of its methods, sorted and without repeats. Includes constructors as `<init>`, and inline and generated methods, but never `<clinit>`. |
| `instancesLoading` | `Int` | How many instances loaded the class. |

### UnreachedCluster

A root, and every never-hit method that can be reached only through it. See [call graph](call-graph).

| Member | Type | Meaning |
|---|---|---|
| `root` | `ProbeRef` | The method, the branch outcome or the class that the cluster hangs from. For a class, only `className` and `neverLoaded` mean anything: the method name and descriptor are empty and the line is `0`. |
| `rootKind` | `RootKind` | What kind of root it is. |
| `rootFinding` | `ClassFinding?` | The class's finding, for a `CLASS_FINDING` root. |
| `reachedFrom` | `List<ProbeRef>` | The methods with hits that call the root, for a `REACHED_FROM_HIT` or `CLASS_FINDING` root. Empty for the others. |
| `members` | `List<ProbeRef>` | The cluster's methods, except those in `wholeClasses`. |
| `wholeClasses` | `List<WholeClass>` | The classes whose never-hit methods are all in the cluster. |
| `neverLoadedClasses` | `Int` | How many of the cluster's classes never loaded. |
| `membersTotal` | `Int` | How many methods the cluster holds. |
| `methods` | `List<ProbeRef>` | All of those methods, in `members` and `wholeClasses` together. |

No list includes a `<clinit>`. The lists sort by class name, method name, then descriptor.

### WholeClass

| Field | Type | Meaning |
|---|---|---|
| `className` | `String` | The class. |
| `finding` | `ClassFinding?` | The class's finding, when it has one. |
| `methods` | `List<ProbeRef>` | Its methods in the cluster. |

### OptionalParameterRef

Returned by `neverSupplied` and `alwaysSupplied`.

| Field | Type | Meaning |
|---|---|---|
| `className` | `String` | The class of the function that declares the parameter. |
| `methodName` | `String` | The function's name. |
| `methodDescriptor` | `String` | The function's descriptor. |
| `parameterIndex` | `Int` | The parameter's zero-based index. |
| `parameterName` | `String` | The parameter's name, or empty when it isn't known. |
| `line` | `Int` | The line of the parameter's default value, or `-1` when it isn't known. |
| `targetClassName` | `String?` | Set when the compiler put the default in another class than the function's, as for a Scala constructor. |

### EndpointRef

| Field | Type | Meaning |
|---|---|---|
| `verb` | `String` | The verb in uppercase, or `*` when the endpoint isn't limited to one. |
| `routeTemplate` | `String` | The normalised route. |
| `verbatimTemplate` | `String` | The route as the framework spells it. |
| `framework` | `String` | The module that reported it. |
| `discoverySource` | `EndpointDiscoverySource` | How the agent learned of it. |
| `handlerClass` | `String?` | The handler's class. |
| `handlerMethod` | `String?` | The handler's method, where the framework exposes one. |
| `handlerDescriptor` | `String?` | The handler method's descriptor. |
| `isRegexTemplate` | `Boolean` | `true` when the framework matches the route by a regular expression. |
| `isServletPatternTemplate` | `Boolean` | `true` when the route is a [servlet mapping that no path can express](endpoints), such as `*.do`, `/` or `/orders/`. |

For a regex or servlet pattern endpoint, both templates hold the expression or pattern as written. Where instances disagree, the last report wins.

### DisabledEndpointModule and SkippedClass

| Type | Fields |
|---|---|
| `DisabledEndpointModule` | `module: String`, `reason: String`, `kind: DisabledEndpointModuleKind?` |
| `SkippedClass` | `className: String`, `reason: String` |

`kind` is null when the agent gave none, as when a module dropped endpoints because the agent wasn't ready to take them.

### DependencyStatus

| Field | Type | Meaning |
|---|---|---|
| `identityKey` | `String` | The dependency's identities joined with commas, such as `com.fasterxml.jackson.core:jackson-databind`. An identity read from a file name has no group and reads `:commons-lang3`. A backslash escapes a `\`, `:` or `,` inside an ID. |
| `status` | `DependencyUsage` | The dependency's [status](dependencies#statuses). |
| `identities` | `List<DependencyIdentityRef>` | Every `groupId:artifactId` it carries. A shaded jar can carry several. |
| `loadedClassesTotal` | `Long` | The most classes that any one instance loaded from it. |
| `classCount` | `Int?` | How many classes the jar holds, the largest where instances differ. |
| `discoverySources` | `Set<DependencyDiscoverySource>` | How instances learned of it. |
| `sites` | `List<DependencyReferenceSite>` | Every place in your code that references it, live or not. |

### DependencyIdentityRef, DependencyReferenceSite, AbsentReference

| Type | Field | Type | Meaning |
|---|---|---|---|
| `DependencyIdentityRef` | `groupId` | `String` | Empty for an identity read from a file name. |
| | `artifactId` | `String` | The artifact ID. |
| | `versions` | `Set<String>` | Every version that any instance listed, sorted. |
| `DependencyReferenceSite` | `className` | `String` | The class that holds the reference. |
| | `methodName` | `String?` | The method, or null for a reference at class level. |
| | `neverLoaded` | `Boolean` | `true` when no instance loaded the class, and `failedToLoad` is `false`. |
| | `failedToLoad` | `Boolean` | `true` when the class failed to load. |
| | `failedToInitialize` | `Boolean` | `true` when the class failed to initialise and the reference isn't live. |
| `AbsentReference` | `className` | `String` | The class that no loader could find. |
| | `sites` | `List<DependencyReferenceSite>` | Every site that references it, sorted. |

`DependencyReferenceSite.toString()` gives `Class#method` or `Class (class level)`, followed by `(failed to load)`, `(failed to initialise)` or `(never loaded)` where one applies.

## Enums

### ProbeKind

| Value | Meaning |
|---|---|
| `METHOD` | A method's entries. |
| `BRANCH` | One outcome of a conditional or a switch. |
| `OPTIONAL_ARGUMENT` | Calls that leave out one optional parameter. |
| `INITIALIZER_RETURNED` | Normal returns from a static initialiser. |
| `INITIALIZER_THREW` | Exceptions out of a static initialiser. |

Queries return only the first two.

### GeneratedBy

What generated a method. No query returns a value. [Generated methods](methods-and-branches#generated-methods) says what each one covers: `ENUM`, `DATA_CLASS`, `DEFAULT_IMPLS`, `RECORD`, `JVM_OVERLOADS`, `MULTIFILE_FACADE`, `CASE_CLASS`, `STATIC_FORWARDER`, `SCALA_OBJECT`, `VALUE_CLASS`, `KOTLINX_SERIALIZATION`, `TRAIT_FORWARDER` and `CLASS_DELEGATION`.

### RoutineKind

Why a branch outcome isn't worth your time when it never runs: `NULL_DEFAULT`, `THROW_ONLY` or `FINALLY_COPY`. See [routine outcomes](methods-and-branches#routine-outcomes).

### UnreadShape

The family of compiler output that a probe's code resembles: `CASE_CLASS`, `STATIC_FORWARDER`, `SCALA_OBJECT`, `SCALA_ENUM`, `MULTIFILE_FACADE`, `COROUTINE_MACHINERY`, `STRING_SWITCH`, `KOTLINX_SERIALIZER_OBJECT`, `VALUE_CLASS` or `TRAIT_FORWARDER`. See [unread shapes](methods-and-branches#unread-shapes).

### OutsideCallerKind

| Value | Meaning |
|---|---|
| `OVERRIDES_METHOD` | The method overrides or implements one that a type outside your include rules declares. |
| `CALLBACK_ANNOTATION` | The method, or one of its parameters, has an annotation that a framework calls through. |

### RootKind

| Value | Meaning |
|---|---|
| `REACHED_FROM_HIT` | A method that some method with hits calls. It is often an override that a virtual call never reached, or a call that an exception cut short. |
| `UNCALLED` | A method that nothing in your code calls. |
| `CALLED_FROM_OUTSIDE_SCOPE` | A method that nothing in your code calls, and that code outside may call, as `ProbeRef.outsideCaller` says. Weaker evidence for deletion than `UNCALLED`. |
| `UNTAKEN_OUTCOME` | A branch outcome that was never taken, in a method with hits. |
| `CLASS_FINDING` | A class with a class finding, named by `rootFinding`. Listed only when the cluster holds more than the methods the finding covers. |

### ClassFinding

A class holds at most one, the first of these that applies. [Classes](classes) has the conditions.

| Value | Meaning |
|---|---|
| `NEVER_LOADED` | A complete static baseline declares the class, and no instance loaded it. |
| `NEVER_INITIALIZED` | The class loaded, and its static initialiser never ran. |
| `NEVER_INSTANTIATED` | The class loaded, and none of its constructors or instance methods ran. |

### EndpointDiscoverySource

| Value | Meaning |
|---|---|
| `REGISTRATION` | The framework registered the endpoint. |
| `DISPATCH` | A request reached the endpoint before the agent saw it registered. |

### DisabledEndpointModuleKind

Why an endpoint module is off.

| Value | Meaning |
|---|---|
| `LINKAGE_ERROR` | The framework's release isn't one the module was built for, for example when its code threw a `LinkageError`. |
| `ADVICE_FAILED` | The module's code threw something else, or couldn't read a request. |
| `TRANSFORM_FAILED` | The module couldn't add its hooks to a framework class. |
| `ROUTE_WALK_FAILED` | The module couldn't read the framework's routes. |
| `HOOK_UNMATCHED` | The framework class has no method that a hook matches, because a release renamed or changed it. |
| `CONFIGURED_OFF` | `disabledEndpointModules` names the module, or `endpointsEnabled` is `false`. |
| `ROUTES_NOT_COUNTED` | The module can't count requests on this runtime, so it reports no routes. Micronaut only. |

### DependencyDiscoverySource

| Value | Meaning |
|---|---|
| `STARTUP_CLASSPATH` | The jar was on the startup classpath, or in the library folder of a Spring Boot application or WAR. |
| `LOAD` | The agent found the jar when a class from it loaded. It never reads as `UNLOADED`. |

### DependencyUsage

`UNLOADED`, `UNREFERENCED`, `UNREACHED`, `NO_LIVE_REFERENCE`, `FAILED_TO_LOAD`, `USED`, `LOADED`, `RESOURCES_ONLY`, `FAILED_TO_INITIALIZE` or `WITHOUT_EVIDENCE`. See [Statuses](dependencies#statuses).

## Compatibility

Use the testkit and the agent at the same version. The collector rejects a payload from an agent of another version.

The API only grows in a minor release:

- An enum can gain values. A Kotlin `when` over any of them needs an `else` branch, or it stops compiling when you upgrade.
- A result type can gain fields at the end, so destructuring keeps working.
- A list can hold rows it did not hold before, when the agent learns to report something new.

The testkit's jar holds its own copy of protobuf under `dev.otherlode.testkit.shaded`. No type in this API comes from there.
