---
title: Classes
description: What it means when a class is never loaded, never initialised, skipped or failed to load, which of these can point to dead code, and how to turn on the scan that finds classes that never load.
order: 50
---

The agent reports a state for each class in scope, and some states say that the whole class may be unused. This page explains what puts a class in each state and what you can conclude from it. For what the agent records inside a class that loaded, see [methods and branches](methods-and-branches).

A class is in scope when its name falls under a prefix in `includePackages` and under none in `excludePackages`. If both match, the exclusion wins. Whatever the prefixes say, the agent never instruments its own `dev.otherlode` package or a class that the JVM's bootstrap or platform class loader defines. See [configuration options](configuration) for both settings.

## Class states

| State | What happened | What it tells you | Where to see it |
|---|---|---|---|
| [Never loaded](#never-loaded) | The class is on the classpath, and no instance loaded it. | May be dead code. | Otherlode's class findings, `neverLoaded()` in [the testkit](testkit-api) |
| [Never initialised](#never-initialised-and-never-instantiated) | The class loaded, and its static initialiser never ran. | May be dead code. | Otherlode's class findings, `neverInitialized()` |
| [Never instantiated](#never-initialised-and-never-instantiated) | The class loaded, and none of its constructors or instance methods ran. | May be dead code, apart from its static methods. | Otherlode's class findings, `neverInstantiated()` |
| [Failed to load](#failed-to-load) | The JVM refused to define the class. | Your deployment has a problem to fix. | Otherlode, a `WARNING` in the log, `failedToLoad()` |
| [Failed to initialise](#failed-to-initialise) | The class's static initialiser threw, or the JVM's verifier rejected the class. | Your deployment has a problem to fix. | Otherlode, `failedToInitialize()` |
| [Skipped](#skipped-classes) | The agent could not instrument the class, or could not send its data. | Counted as loaded. Nothing is known about which of its methods ran. | A `WARNING` in the log, `skippedClasses()` |
| [Unreported](#unreported-classes) | The class loaded without passing through the agent. | Counted as loaded. Nothing is known about which of its methods ran. | One `INFO` line in the log, with a count and no names |
| [Nothing to probe](#classes-with-nothing-to-probe) | The class has no code to count. | It is never reported as dead code. | Otherlode's [Unclassified classes](/docs/server/inventory#unclassified-classes) page, while it has not loaded |
| Instrumented | The class loaded and the agent counts its code. | See its [methods and branches](methods-and-branches). | Otherlode's [Classes](/docs/server/inventory#classes) page |
| [Left out](#classes-the-agent-leaves-out) | A compiler or framework generated the class. | Nothing. The agent does not report it. | Nowhere |

A class holds at most one of never loaded, never initialised and never instantiated: the first that applies, in that order. The agent sends the facts these rest on, and Otherlode makes the judgement. It holds a finding back while an instance that could change it still has counts to deliver, and when no instance's zero counts are [evidence](/docs/server/findings#without-evidence). [Findings](/docs/server/findings#never-loaded) has the full conditions.

## Never loaded

A class that never loads sends nothing, so something else has to say that it exists. That is the **static baseline**: a list of the classes under `includePackages`, which the agent reads from the class files on the classpath without loading them.

A class is **never loaded** when all of these hold:

- A complete static baseline declares it.
- No instance reported it as loaded, skipped, unreported or failed to load.
- At least one of its methods is not inline, generated or an [unread shape](methods-and-branches#unread-shapes).

### Enable the baseline

The baseline is off by default. Turn it on with `staticBaselineEnabled=true` (see [configuration options](configuration)). Without it, Otherlode reports no never-loaded classes, and `neverLoaded()` in the testkit throws until a complete scan has arrived.

The scan runs once per process, on a background thread. It does not delay the start of `main`, but it does compete with your application for CPU, and its cost grows with the size of the classpath. [Opt-in costs](overhead#opt-in-costs) has the measurements.

### What the scan covers

The scan reads what the JVM's own class loader reads from the classpath: every directory and jar in `java.class.path`, and every jar or directory that a jar's manifest names in `Class-Path`, so it finds the libraries of an application started with `java -jar app.jar`. In a Spring Boot jar or a WAR, packed or unpacked, it also reads your classes under `BOOT-INF/classes/` or `WEB-INF/classes/`, and the jars under `BOOT-INF/lib/`, `WEB-INF/lib/` and `WEB-INF/lib-provided/` that hold a class your include rules cover. The modules of your own application that are packed as nested jars are therefore in the scan. Where the classpath holds several copies of a class, or a multi-release jar holds several versions, the scan takes the copy the JVM would load.

It cannot see these classes, so Otherlode never reports them as never loaded:

- **Classes in nested jars that Spring Boot's launcher doesn't read**, such as the libraries of a WAR that Spring Boot didn't build.
- **Classes found at run time.** A WAR that Tomcat deploys is not on `java.class.path` when you start Tomcat with `java -cp bootstrap.jar:tomcat-juli.jar org.apache.catalina.startup.Bootstrap start`. Nor are the jars that a plugin loader finds in a directory of its own.
- **Classes on the module path.** The scan reads only `java.class.path`, so an application started with `--module-path` sends a scan with none of its modules in it.
- **Jars added after the scan**, since it does not run again until the JVM restarts.

The agent still instruments and counts all of these when they load. When a class that it instruments was not in the scan, it logs a `WARNING` that names the class and starts `<class> registered dynamically`, once per class, so you can tell that your deployment has such a gap.

### When a scan is incomplete

Otherlode and the testkit use a scan only when they hold all of it. The agent sends the scan in chunks as soon as it is ready. After a failed send it keeps the chunks that are left and sends one after each later flush that succeeds. Two problems leave the run with no complete scan, and so with no never-loaded findings of its own:

- The receiver answers `400` or `422`. The agent does not send the scan again.
- One class is too large for a chunk on its own, over 8 MiB or over 180,000 elements. The agent then sends none of the scan and logs a `WARNING` that names the class. See [a class is too large to send](troubleshooting#a-class-is-too-large-to-send).

A complete scan can still leave some files out:

- When a jar is damaged, or its manifest is one the JVM would reject, the scan leaves out the jar and any files its manifest names, and logs a `WARNING`.
- When the JVM would accept a jar whose manifest cannot be read, the scan declares only the jar's classes that are in no package, since the JVM loads no others from it, and logs a `WARNING`.
- When a single class file cannot be read, the scan lists the class as unreadable, with the reason. It logs nothing, and the class is never reported as never loaded.

## Never initialised and never instantiated

These findings are about classes that some instance loaded and that nothing appears to use.

A class is **never initialised** when both of these hold:

- It has a static initialiser of its own in its bytecode. A Kotlin `object` always has one, which creates its single instance. A class without one is never judged here.
- That initialiser ran in no instance.

A class is **never instantiated** when all of these hold:

- It is not never initialised.
- It has at least one constructor, and none ran in any instance.
- It has at least one instance method, and none ran in any instance.

Neither finding covers a class that [failed to initialise](#failed-to-initialise), one that any instance [skipped](#skipped-classes), or one whose static initialiser is still running in every instance that loaded it. An interface, or a class with only static methods, is never reported as never instantiated.

A subclass's constructor runs its superclass's, so creating a subclass rules out the superclass too. Java deserialisation and libraries such as Gson, Kryo and Objenesis create instances without running a constructor. Once an instance method runs on such an object, the class is no longer reported.

Inline methods, generated methods and unread shapes don't make a class eligible for either finding, but a hit on any instance method, one of those included, rules out never instantiated.

A class finding covers the methods that can run only through the class, so they are not listed again on their own. Never initialised covers every method. Never instantiated covers the constructors and instance methods, and the static methods are still listed as ordinary methods. A constructor is listed on its own only when it never ran and another constructor of its class did.

## Failed to load

The agent adds its probes just before the JVM defines a class, and the JVM can still refuse the class after that, for example because its superclass has become `final`. The JVM raises the error in your application, usually a `LinkageError`. The agent sees only that the class never appeared, so it reports the name without a reason.

The agent holds a class back from its reports until it knows that the JVM defined it. Any one of these is enough:

- One of the class's probes has counted.
- The JVM lists the class as loaded, which the agent checks on each flush.
- The class's loader has been garbage collected.

After two flushes with none of these, the agent reports the class as **failed to load** and logs a `WARNING`. A flush counts only once the JVM's attempt to define the class has ended, so a slow loader, a debugger breakpoint or a frozen process does not make a class look failed.

A class that failed to load is never reported as dead code, even when a static baseline declares it, and `neverLoaded()` leaves it out. If any instance loaded the class, it counts as loaded, whatever another instance says. Its methods never appear in an [unreached cluster](call-graph), but they still count as callers of the methods they call.

For a class with [nothing to probe](#classes-with-nothing-to-probe), the agent only logs the failure.

## Failed to initialise

The JVM defines some classes that can then never run. The agent reports a class as **failed to initialise** for either of two reasons: its static initialiser threw, or the JVM's verifier rejected it.

When a static initialiser throws, the JVM does not run it again, and every later use of the class throws `NoClassDefFoundError`. The agent reports the class the first time this happens and leaves the exception as it was.

A class that failed to initialise is never reported as dead code. If any instance ran the initialiser to the end, the class counts as initialised, whatever another instance says. An initialiser that has started and has neither returned nor thrown is still running, and the agent reports no failure for it.

A failure can also stop the classes that extend or implement the failed one. `failedToInitialize()` lists those too, and it lists only classes that some instance loaded. See [the testkit API](testkit-api#classes-that-failed-to-initialise).

### Rejected by the verifier

A class the JVM's verifier rejects throws a `VerifyError` on every use, and none of its probes ever counts. The agent learns of a rejection from the message of the `VerifyError`, and reports every class named this way, including classes outside your include rules.

In two cases the agent cannot name every rejected class. A class with no hits might then be one the verifier rejected, so the run's zero counts are not evidence that code is unused:

- **A message could not be placed.** The agent reads the message formats of JDK 17, 21 and 25, and those of the older verifier, which checks class files below version 50 and the version 50 ones that the newer verifier rejects. It counts a message in any other format as unplaced. It holds up to 8,192 messages between two flushes, and counts each one beyond that as unplaced too.
- **The agent could not watch for rejections on this JVM.** It logs a `WARNING` that starts `classes the JVM's verifier rejects will not be named on this JVM`.

[Without evidence](/docs/server/findings#without-evidence) says how Otherlode treats such a run.

## Skipped classes

A skipped class matched your include rules, but the agent has no counts to report for it. The agent reports its name and the reason. Otherlode counts it as loaded and never as dead code.

Each of these skips a class:

- **A missing supertype.** The class's loader cannot supply the class file of a superclass or interface, at any depth. The JVM usually cannot define the class either. A supertype that your application generates in memory also counts as missing, since it has no class file. A missing type that only a field or method signature names does not cause a skip.
- **A class loader that cannot see the agent's package.** The agent skips every class such a loader defines, with the reason `its class loader cannot see dev.otherlode.bootstrap, so it is not instrumented`. This happens by default under WildFly and Apache Felix, and [one setting fixes it](compatibility#class-loaders-that-do-not-delegate-to-the-boot-loader).
- **An error while adding the probes.** The reason is the error's message, and the class runs without probes.
- **Too much data to send.** The class's entries in the manifest, the payload that names the agent's probes, exceed the ingest limits on their own, so the agent sends none of its hits. The reason is `too large to report: its manifest entries exceed the ingest limits`. See [a class is too large to send](troubleshooting#a-class-is-too-large-to-send).

If any instance skipped a class, nothing is concluded from its missing hits, even where another instance counted it. That applies to its methods, its class findings and its optional parameters, in Otherlode and in [the testkit](testkit-api#skipped-classes). [A class is skipped](troubleshooting#a-class-is-skipped) says how to fix each cause.

## Unreported classes

The JVM does not offer a class to any agent if it loads that class while the same thread is transforming another one. The class runs normally but has no probes.

The agent finds these classes with a sweep of every class the JVM has loaded. Otherlode then counts them as loaded and claims nothing about their methods. A testkit query for a method of one throws `UnknownProbeException`, with a message that the class loaded but no transformer saw it.

The sweep looks for them on every flush once the agent has [listed the dependencies](dependencies#when-a-dependency-is-listed), and on the first flush and every tenth one until then. It also looks at shutdown. With the default `flushIntervalSeconds` of 60, an unreported class is found within a minute, or within 10 minutes while the listing is incomplete.

## Classes with nothing to probe

A marker interface, an annotation type or an interface with only abstract methods has no code to count. It has no method that the agent probes, no optional parameter and no static initialiser of its own.

When such a class loads, the agent reports its name and the classes it references, which count towards the status of your [dependencies](dependencies#what-counts-as-a-reference). It is never reported as never loaded, whether it loaded or not. If the static baseline found it and it has not loaded, Otherlode lists it under [Unclassified classes](/docs/server/inventory#unclassified-classes). A testkit query for one of its methods throws `UnknownProbeException`.

## The class listing

When a class you used to see is missing from a new run, either you deleted it or it has not loaded yet. The **class listing** tells the two apart. It holds the names of the classes in your build that fall under your include rules, and Otherlode uses it to say that a class was [removed](/docs/server/findings#removed-code).

The listing is on by default, and the agent sends it once per process. It holds names only, since the agent opens no class file to make it. Set `classListingEnabled=false` to turn it off. See [configuration options](configuration) and [what the agent sends](data-sent#class-listing-chunk).

It reads the same directories and jars as the baseline scan. It also reads the libraries of a Spring Boot jar, a WAR or an unpacked Spring Boot application: the jars in `BOOT-INF/lib/`, `WEB-INF/lib/` and `WEB-INF/lib-provided/`, and anything an unpacked application's classpath index names. The modules of your own application that are packed as nested jars are therefore in the listing.

### When no listing is sent

The agent never sends a partial listing. It logs a `WARNING` and sends none when:

- It cannot read a directory, a jar or a nested jar on the classpath, or an unpacked Spring Boot application's classpath index. An entry that does not exist is not an error, for the agent or the JVM.
- `java.class.path` is empty or has an empty element, which the JVM reads as the working directory.
- The JVM runs from a module path, launches a linked image's main module, or uses `--upgrade-module-path` or `--patch-module`.
- The JVM has no `java.management` module, which the agent needs to see `--patch-module`.

If a send fails, the agent resends the rest as it does for the baseline, and a `400` or `422` answer drops it. While a live run has no complete listing, Otherlode reports no class as removed in that run's environment.

### Code the listing cannot see

The listing cannot see code whose location is decided at run time: a WAR that an application server deploys, an OSGi bundle, a plugin folder, or the folders that Spring Boot's `PropertiesLauncher` reads from `loader.path`.

When a class in scope loads from a place the listing did not read, the agent marks the run with `class_listing_blind` and logs one `INFO` line that names the place. While the run is live, Otherlode reports no class as removed in its environment. A class that loads with no location at all has the same effect if the listing does not name it, as with the accessors that Jackson Afterburner generates. Proxies from Spring, Hibernate and ByteBuddy do not. See [the class listing missed a root](troubleshooting#the-class-listing-missed-a-root).

The agent notices such a place only when a class loads from it. If you move a class from the classpath to a plugin folder and nothing loads from that folder, the class can read as removed while it still exists.

## Classes the agent leaves out

The agent neither instruments nor reports these classes, and the static baseline does not declare them:

- **Spring CGLIB classes.** The name contains `$$SpringCGLIB$$` (Spring 6 and 7) or `BySpringCGLIB$$` (Spring 5.3), including the `FastClass` helpers.
- **Hibernate classes.** A `$`-separated part of the name is `HibernateProxy`, `HibernateBasicProxy`, `HibernateInstantiator` or an access optimiser (`HibernateAccessOptimizer`, with its bridge). The whole part has to match, so the agent keeps a class of yours called `Util$HibernateProxyUnwrapper`.
- **ByteBuddy and Mockito classes.** A part of the name is `ByteBuddy` or `MockitoMock`, followed by a random-looking part of eight or fifteen letters and digits. If the JVM sets `net.bytebuddy.naming` to `fixed` or `caller`, a name that ends in a `ByteBuddy` part also matches.
- **Javassist proxies.** The name contains `_$$_jvst`.
- **JDK dynamic proxies** in your packages. The simple name is `$Proxy` and a number.
- **Coroutine continuation classes.** The Kotlin compiler writes one for a suspend function, with `ContinuationImpl` or `RestrictedContinuationImpl` as its direct superclass. The class of a suspend lambda extends `SuspendLambda` and holds your code, so the agent keeps it.
- **Synthetic classes.** The class has the JVM's synthetic flag, such as the one the Kotlin compiler writes for a function reference. The agent keeps a part of a Kotlin multi-file facade, which is synthetic but holds your code.

A proxy that its generator names another way, and that has no synthetic flag, is instrumented like your own classes. When a proxy calls the method it overrides, the class it proxies carries the counts.

[The class listing](#the-class-listing) works from names alone and applies none of these rules, so it can name any of these classes that has a class file.

## Log lines

Every message starts with `otherlode:`, left out of the tables below. In the JVM's default format, the level comes first, as in `WARNING: otherlode:`, under a line with the time and the class that logged it. [Troubleshooting](troubleshooting) has the fix for most of these.

### Lines about a class

| Level | Line | Meaning |
|---|---|---|
| `WARNING` | `<class> cannot be defined: its supertype <type> could not be read from its loader, so it is not instrumented` | The class is skipped. |
| `WARNING` | `the class loader <loader> cannot see dev.otherlode.bootstrap, so the agent does not instrument the classes it defines; delegate dev.otherlode.bootstrap to the boot loader, for example with -Djboss.modules.system.pkgs=dev.otherlode.bootstrap or org.osgi.framework.bootdelegation=dev.otherlode.bootstrap` | Every class of the loader is skipped. Logged once per loader. |
| `WARNING` | `instrumentation failed for <class>, class will run uninstrumented` | The class is skipped. The stack trace follows. |
| `WARNING` | `<class> is reported as skipped: its manifest entries alone exceed the ingest limits on encoded bytes or elements, so its methods are not reported` | The class has too much data to send. For a class with nothing to probe, the line ends `so its references are not reported`. |
| `INFO` | `<n> loaded classes reached no transformer and are reported as unreported rather than instrumented; a second agent in the chain is the usual cause` | The agent found [unreported classes](#unreported-classes). Logged only the first time it finds any. |
| `WARNING` | `<class> was woven and registered but the JVM never defined it; its probes are withheld for good` | The class failed to load. |
| `WARNING` | `<class> had nothing to probe and the JVM never defined it; its references are withheld for good` | A class with nothing to probe failed to load. |
| `WARNING` | `<class> declared <n> endpoints while being woven but the JVM never defined it; its endpoints are withheld for good` | A JAX-RS resource class failed to load, so its routes are not reported. |
| `WARNING` | `<n> classes were woven and registered but never confirmed defined` | At shutdown, how many classes with probes failed to load. |
| `WARNING` | `<n> classes had nothing to probe and were never confirmed defined` | At shutdown, how many classes with nothing to probe failed to load. |
| `WARNING` | `<n> classes declared endpoints while being woven but were never confirmed defined` | At shutdown, how many of those resource classes failed to load. |
| `WARNING` | `the definition attempt of a class in scope could not be read from its thread's stack; such classes are never reported as failed to load` | The agent cannot tell when the JVM has finished with some classes, so it does not report them if they fail to load. Logged once. |
| `WARNING` | `classes the JVM's verifier rejects will not be named on this JVM, so a run's zero counts say nothing about them: <reason>` | The run's zero counts are not evidence. See [rejected by the verifier](#rejected-by-the-verifier). |
| `WARNING` | `reading the verifier's rejections failed, so this run's zero counts are no longer evidence` | The same, from this flush on. |

### Lines about the static baseline

| Level | Line | Meaning |
|---|---|---|
| `WARNING` | `<class> registered dynamically but was not in the static baseline computed at startup for this process; the static scan cannot see classes a server or plugin loader finds at run time, such as a deployed WAR, so this deployment may have such a blind spot` | The scan [cannot see](#what-the-scan-covers) some of your classes. |
| `WARNING` | `<class> registered dynamically before the static baseline scan finished and was not found by it; the static scan cannot see classes a server or plugin loader finds at run time, such as a deployed WAR, so this deployment may have such a blind spot` | The same, for a class that loaded while the scan was running. |
| `WARNING` | `left <file> out of the static baseline: it could not be read` | The scan did not read this file. The cause follows. |
| `WARNING` | `<jar> has a manifest that could not be read, so the static baseline declares only its unnamed-package classes` | The scan does not declare the jar's other classes. |
| `WARNING` | `the static baseline is not sent: <class> alone exceeds the limit of 8 MiB on encoded bytes for one chunk, and a scan without it would read as complete` | One class is too large. The line can name the limit on elements instead. |
| `WARNING` | `the static baseline failed, so no static baseline is sent` | An unexpected error stopped the scan. The stack trace follows. |
| `WARNING` | `failed to send static baseline chunk <i> of <n>; it and the chunks after it are sent again after a flush whose payloads are stored` | The agent will try again. |
| `INFO` | `the static baseline was stored after a retry` | The retry worked. |
| `WARNING` | `static baseline chunk <i> of <n> was refused with status <code>, which resending the same bytes cannot change; the scan is not sent again` | The receiver answered `400` or `422`. |

### Lines about the class listing

| Level | Line | Meaning |
|---|---|---|
| `WARNING` | `could not read <file> for the class listing, so no class listing is sent: <cause>` | Fix or remove the file and restart to get a listing. |
| `WARNING` | `java.class.path is empty or has an empty element, which the JVM reads as the working directory, so no class listing is sent` | To get a listing, name the classpath, or remove the empty element, such as a leading or trailing `:`. |
| `WARNING` | `this JVM runs from a module path or a linked image, which the class listing does not read, so no class listing is sent` | The application runs from the module path or launches a `jlink` image's main module. |
| `WARNING` | `this JVM upgrades or patches modules, which the class listing does not read, so no class listing is sent` | The JVM runs with `--upgrade-module-path` or `--patch-module`. |
| `WARNING` | `this JVM has no java.management module, so the agent cannot tell whether it patches modules, so no class listing is sent` | Add `java.management` to the linked image to get a listing. |
| `WARNING` | `the class listing failed, so no class listing is sent` | An unexpected error stopped the listing. The stack trace follows. |
| `INFO` | `<class> loaded from <location>, which the class listing did not read, so Otherlode removes no class from this environment while this run is live` | See [code the listing cannot see](#code-the-listing-cannot-see). [Troubleshooting](troubleshooting#the-class-listing-missed-a-root) lists the other forms of this line. |
| `WARNING` | `failed to send class listing chunk <i> of <n>; it and the chunks after it are sent again after a flush whose payloads are stored` | The agent will try again. |
| `INFO` | `the class listing was stored after a retry` | The retry worked. |
| `WARNING` | `class listing chunk <i> of <n> was refused with status <code>, which resending the same bytes cannot change; the listing is not sent again` | The receiver answered `400` or `422`. |
