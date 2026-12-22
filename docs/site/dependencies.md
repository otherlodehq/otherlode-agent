---
title: Dependencies
description: How the agent works out which libraries your code uses, what each status means and what it doesn't prove, and how the agent identifies a jar.
order: 60
---

The agent can tell you which of your service's libraries look unused, without adding a probe to any of them. It reports which jars are on the classpath, how many of each jar's classes the JVM loaded, and which library classes your own code refers to. Otherlode turns that into a status for each library, and so does [the testkit](testkit) inside a test.

A status tells you where to look. None of them says that a library is safe to remove. An unreferenced library is often one that another library needs, or one found through a service lookup, such as a JDBC driver or a logging backend. The agent can't see your build file, so it doesn't know which dependencies are direct. An [SBOM](#reading-your-applications-sbom) fills that gap.

## Statuses

These are the statuses in the testkit, and the first that applies wins. Otherlode uses the same ones and adds a few that claim nothing. [Unused dependencies](/docs/server/findings#unused-dependencies) has its rules.

| Status | In the testkit | What it means |
|---|---|---|
| Resources only | `RESOURCES_ONLY` | The jar holds no classes, like a native library or a jar of web assets, so nothing can be said about its use. |
| Unloaded | `UNLOADED` | The jar was on the startup classpath, and no instance loaded a class from it. |
| Loaded | `LOADED` | A class loaded from it, and nothing more can be said, because no instance that lists it records references. |
| Used | `USED` | Your code has a [live reference](#live-references) to it. |
| Failed to load | `FAILED_TO_LOAD` | It has no live reference, and a class of yours that [failed to load](classes#failed-to-load) refers to it. The class may have failed because of this very jar, so review it. |
| Failed to initialise | `FAILED_TO_INITIALIZE` | It has no live reference, and a class of yours that [failed to initialise](classes#failed-to-initialise) refers to it. Review it. |
| Without evidence | `WITHOUT_EVIDENCE` | It has no live reference, and one comes from a method whose zero count proves nothing: its class was skipped, or in every instance that has the method its static initialiser failed or is still running. |
| No live reference | `NO_LIVE_REFERENCE` | It is either unreferenced or unreached. The agent can't tell which without a complete static baseline. |
| Unreferenced | `UNREFERENCED` | A class loaded from it, and nothing in your code refers to it. |
| Unreached | `UNREACHED` | Your code refers to it, but only from methods that never ran or classes that never loaded. |

**Unreferenced**, **unreached** and **failed to load** need the static baseline, because a class that never loaded may hold the only reference. For the first two, every instance that lists the dependency has to send a complete one, so set [`staticBaselineEnabled=true`](classes#enable-the-baseline) everywhere. A baseline that was sent while the dependency listing had failed or timed out doesn't count, and nor does one from an agent too old to record the references of classes with nothing to probe.

Every Kotlin class carries an annotation from kotlin-stdlib, so kotlin-stdlib always reads as used in a Kotlin service.

### What counts as a reference

A reference is a mention of a library class in your bytecode that the running JVM can need:

- a call, a field access or a construction
- a cast, an `instanceof` test or a catch type
- a class literal
- a type in the signature of a method or field, generic types included
- a superclass or interface
- an annotation that is visible at run time, and the types that its values name

So a library that you use only through an annotation such as `@JsonProperty`, or only as a base class, counts as referenced. So does one that only an interface with no code extends, such as a Spring Data repository.

These don't count:

- An annotation that isn't kept at run time, such as `@NotNull` from `org.jetbrains:annotations`, which the Kotlin compiler adds.
- A reference to a JDK class, or to your own code: a class in your include rules, or in a classpath directory.
- A reference in an [inline method](methods-and-branches#inline-functions), since its callers hold copies of the body.

The agent finds the jar that holds a referenced class by asking your class's own loader for the class file. That never loads the class.

### Live references

One live reference is enough for a dependency to read as used. A reference is live when either of these holds:

- It is in a method that ran, in any instance.
- It is on the class itself, as with an annotation, a superclass or a field's type, and some instance loaded the class without it failing to initialise.

If any instance [skipped](classes#skipped-classes) a class, its class-level references are still live, since the class loaded. A reference in one of its methods is live only if another instance counted a hit on that method.

### Absent references

An absent reference is one to a class that no class loader could find. The usual cause is code that checks for an optional library before it uses it. The agent reports each one with the places that refer to it, and ties it to no dependency.

## What counts as a dependency

A dependency is a jar on the classpath that isn't your own code. These jars don't count:

- **A jar that holds any class in your [include rules](configuration)**, even if it bundles libraries too. A service shipped as one shaded jar therefore reports no dependencies. If such a jar also holds other classes, the agent logs one INFO line:

  ```text
  otherlode: /opt/shop/shop-all.jar holds classes under the include rules, so it is treated as the adopter's own; its 212 classes outside the include rules are not reported as a dependency
  ```

- **A Spring Boot jar or executable WAR.** The jars nested inside it are the dependencies.
- **A Java agent**: a jar on the classpath with `Premain-Class` or `Launcher-Agent-Class` in its manifest, such as a profiler, and the Otherlode agent itself. A library that happens to have one, such as `byte-buddy-agent`, still counts when it is among your Spring Boot application's libraries.

A directory on the classpath is never a dependency either.

### Where the agent looks

The agent reads the startup classpath once, in the background:

| Source | What it lists |
|---|---|
| `java.class.path` | Every file, whatever its extension. |
| A manifest's `Class-Path` | Every jar that it names. |
| A Spring Boot jar or executable WAR | Every file under `BOOT-INF/lib/`, or `WEB-INF/lib/` and `WEB-INF/lib-provided/`, read in place. |
| An unpacked Spring Boot application | The same folders, and every jar that its classpath index names. |

If it can't read a jar, it logs a WARNING and goes on without it. That includes a jar whose `Class-Path` isn't valid.

```text
otherlode: could not read /opt/shop/lib/broken.jar for the dependency listing, skipping it
```

If the whole listing fails, that run reports no dependencies:

```text
otherlode: the startup dependency listing failed; no dependencies will be reported
```

Other jars turn up later, as when an application server opens a WAR or a plugin loader opens a jar. The agent adds a dependency for each when a class from it first loads. Such a dependency can never read as unloaded, and a jar that never loads a class is never seen.

### Counting loaded classes

On every flush the agent counts how many different classes the JVM has loaded from each dependency. The count never falls, even if a class unloads. It leaves out lambda classes and classes with no known location.

### Identity

The agent identifies a jar by `groupId:artifactId`. The version isn't part of the identity, so an upgrade doesn't look like a new dependency. The identity comes from the first of these that gives one:

1. **The `pom.properties` files** that Maven puts under `META-INF/maven/`. A shaded jar can hold several. It is still one dependency, and carries all of their identities.
2. **The file name**, split where the version starts, so `guava-33.0.0-jre.jar` is `guava` at `33.0.0-jre`. A bare number isn't read as a version, so `endpoints-ktor-2.jar` has none. An identity from a file name has no group. If the name has no version, it comes from `Implementation-Version` in the manifest.

Two jars with the same identities are one dependency, and the first on the classpath gives its location and number of classes.

### Location

Each dependency shows where its jar was found: the path on disk, with symbolic links followed for a jar on `java.class.path`, or the entry in your application's jar, such as `BOOT-INF/lib/jackson-databind-2.17.0.jar`. The agent writes your home folder as `~`. [Names and paths](data-sent#names-and-paths) has the exceptions.

## Reading your application's SBOM

If your application ships a software bill of materials (SBOM), the agent reads it once per run and sends it. Otherlode then shows [which direct dependency brings a jar in](/docs/server/inventory#where-a-dependency-comes-from). An SBOM never changes a dependency's identity or status.

### Where the agent finds the SBOM

The agent reads CycloneDX JSON only. It uses the first of these that exists, and doesn't try the next if that one can't be read:

1. The file that [`sbomPath`](configuration#sbompath) names.
2. The entry that `Sbom-Location` names in the manifest of your Spring Boot jar, executable WAR or unpacked application, if `Sbom-Format` is `CycloneDX`.
3. `META-INF/sbom/application.cdx.json` in that jar or application.

Spring Boot 3.3 and later writes the third, and names it in the manifest, when your build applies the CycloneDX plugin. Set `sbomPath` if your SBOM is somewhere else.

### What the report says

Each run reports its SBOM as found, not found or unreadable. A file that `sbomPath` names and the agent can't open is unreadable. An unreadable SBOM also logs a WARNING with the reason:

```text
otherlode: the SBOM at <location> is unreadable: <reason>
```

An SBOM is unreadable when it:

- isn't valid JSON, or its `bomFormat` isn't `CycloneDX`
- has a component with no `name`, an entry in `dependencies` with no `ref`, or two components with the same `bom-ref`
- has a `scope` other than `required`, `optional` or `excluded`
- is larger than 16 MiB, is nested deeper than 64 levels, or holds more than 300,000 values that the agent reads
- would make a report of more than 50,000 elements or 4 MiB. The components, the entries in `dependencies` and the names under each `dependsOn` all count as elements.
- isn't where `Sbom-Location` says it is, or `Sbom-Location` points outside the unpacked application

A component with no `bom-ref` gets one from the agent: `otherlode:component:` and its position in the file.

### How a jar matches a component

When an SBOM was found, the agent matches each dependency to one of its components:

1. **By SHA-1.** The component's hash equals the jar's.
2. **By file name**, if no component has the jar's hash. This considers only components that carry no SHA-1. The jar's name has to be `name-version.jar`, with the classifier if the component has one, and with or without `group-` in front. If the jar has a `pom.properties`, the group and artifact have to agree too.

| Match | Meaning |
|---|---|
| `matched` | One component fits. The dependency carries its `bom-ref`. |
| `not-listed` | No component fits. `spring-boot-jarmode-tools` always reads this way, because Spring Boot adds it after the SBOM is written. |
| `ambiguous` | More than one component fits, or the agent couldn't read the jar's hash and the SBOM has hashes. |

Without a readable SBOM, dependencies carry no match.

## When a dependency is listed

A dependency usually appears within a flush or two of startup. The agent sends it only after the SBOM report and the first count of its loaded classes have been delivered, so that a dependency never appears as unloaded just because its count is still on the way.

Once the listing has finished and everything in it has been delivered, the agent marks the instance as **dependencies listed**. Until then, an empty list means "not known yet". If the listing failed, the mark never comes. In a test, call `awaitDependenciesListed` before you ask about dependencies.

The static baseline waits up to 2 minutes for the listing. If the listing fails or takes longer, the baseline is sent without references, and the agent logs one of these:

```text
otherlode: the static baseline is sent without references because the dependency listing failed, so there are no dependencies to map them to
otherlode: the dependency listing had not finished after PT2M; the static baseline is sent without references
```

## Query dependencies in tests

The testkit answers the same questions inside one test JVM, with queries such as `unreferencedDependencies()` and `dependency(groupId, artifactId)`. [Dependency queries](testkit-api#dependency-queries) lists them, and says when they throw instead of answering.
