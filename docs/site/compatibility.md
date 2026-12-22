---
title: Compatibility
description: The JDKs, compilers, frameworks, class loaders and other agents that the Otherlode agent works with, and what to set or avoid for each.
order: 110
---

## JDKs

The agent and the testkit run on JDK 17 and later. Each release is tested on JDK 17, 21 and 25 (Temurin), and on no other version.

Use at least update 17.0.13 or 21.0.5. Any update of JDK 25 works. Earlier updates of 17 and 21 put no limit on the size of the response headers they accept, so a faulty or hostile [receiver](data-sent) could make the JVM read headers for up to 10 seconds per request.

The agent has to be there [when the JVM starts](attach). It can't attach to one that is already running.

## Module path and linked images

Most applications run from the classpath, and this section doesn't apply to them. If yours runs from the module path (`java -p … -m …`) or in an image that you built with `jlink`, check these:

- **A linked image needs the `java.instrument` module.** The JVM can't load any Java agent without it.
- **On JDK 17 and 21, add `jdk.crypto.ec` to a linked image that sends over `https`.** Without it, the JVM can't connect to a server that offers only elliptic-curve key exchange. The agent then logs an `SSLHandshakeException` for each send.
- **Some findings aren't available.** The agent sends no [class listing](classes#when-no-listing-is-sent) for an application that runs from the module path, so Otherlode can't report its classes as removed. The [static baseline](classes#what-the-scan-covers) doesn't cover modules either, so their classes are never reported as never loaded. Methods, branches and endpoints are counted as usual.

## Compilers

Compilers add methods and conditions that you didn't write, such as a data class's `copy` or a suspend function's state machine. The agent recognises them by the exact code each compiler release writes, so that they don't show up as dead code. It has been checked against these releases:

| Language | Compiler releases checked |
|---|---|
| Java | javac 17, 21 and 25 |
| Kotlin | kotlinc 1.9.25, 2.1.21, 2.2.21, 2.4.21 and 2.5.0, chosen to stand for 1.9 to 2.5, each with its kotlinx.serialization plugin, and 2.1.21 and 2.2.21 also with `-language-version 1.9` |
| Scala 2 | scalac 2.12.18 to 2.12.21 and 2.13.14 to 2.13.18, with the full tests on 2.12.20, 2.13.15, 2.13.16 and 2.13.18 |
| Scala 3 | Every release from 3.3.3 to 3.10.1 |

Code from any other compiler or release is still counted. If some of it looks like compiler output that the agent doesn't recognise, the agent reports it as an [unread shape](methods-and-branches#unread-shapes), which is never called dead code, and logs a warning.

The agent can weave any class file that your JDK can load, from Java 1.1 onwards.

## Frameworks

The agent counts HTTP endpoints for Spring MVC, Spring WebFlux, Javalin 6 and 7, Micronaut 3 to 5, Ktor 2 and 3, Vert.x Web 4.5 to 5, JAX-RS, servlets from Servlet 4.0, and the JDK's `HttpServer`. [Supported frameworks](endpoints#supported-frameworks) has the exact versions, and [frameworks with no module](endpoints#frameworks-with-no-module) lists others that it only detects. Methods and branches are counted whatever the framework.

## Class loaders that do not delegate to the boot loader

On WildFly, on anything else that uses JBoss Modules, and on Apache Felix, the agent instruments none of your classes until you change one setting. Their class loaders hide the agent's helper package, `dev.otherlode.bootstrap`, from your code. Tell them to pass it through:

- **JBoss Modules and WildFly.** Add `-Djboss.modules.system.pkgs=dev.otherlode.bootstrap` to the JVM options.
- **Apache Felix and other OSGi frameworks.** Set `org.osgi.framework.bootdelegation=dev.otherlode.bootstrap`.

If the property already has a value, add the package to its comma-separated list.

Without the setting, the agent logs one `WARNING` for each such class loader, reports the loader's classes as [skipped](classes#skipped-classes), and switches off any endpoint module whose framework it loads. Nothing in that loader is reported as dead code.

## JPA enhancers

Entities enhanced by Hibernate, Ebean, EclipseLink or OpenJPA are counted by the methods and branches you wrote. The agent [leaves out](methods-and-branches#methods-a-jpa-enhancer-adds) what the enhancer added. It has been checked against entities that Ebean 19.7, EclipseLink 4.0 and OpenJPA 4.1 enhanced at build time.

With OpenJPA, enhance your entities at build time:

- If OpenJPA enhances an entity with property access as it loads, the getters and setters that it wraps lose their branch counts. So does a `writeObject` you wrote in a `Serializable` entity. Their hits are still counted.
- `openjpa.RuntimeUnenhancedClasses=supported` isn't supported.

## Other agents in the same JVM

The agent always runs after JaCoCo, AspectJ's weaver and Spring's load-time weaver, whatever the order of the `-javaagent` flags, and it keeps their changes.

| Other agent | What to expect |
|---|---|
| JaCoCo | Neither tool's results change. Gradle's `jacoco` plugin can stay on a test task that also has the agent |
| OpenTelemetry's agent | Both work, in either order, and a request counts once. If OpenTelemetry's agent is listed first, the methods it instruments, such as `run` on a `Runnable`, are counted but get no branch counts, and the agent logs an `INFO` line for each class. A class that your application generates at run time, with no class file, is skipped and reported if it implements an interface that OpenTelemetry's agent instruments. List this agent first to avoid both. The agent can also [count the routes that OpenTelemetry finds](endpoints#route-bridge-for-opentelemetry) |
| AspectJ's weaver, Spring's load-time weaver | Your methods are counted, but one whose conditions the weaver added to, removed or reordered gets no branch counts, and the agent logs an `INFO` line for its class. Methods that the weaver itself adds aren't counted. This combination isn't tested |
| An agent that changes classes after they load, such as some APM agents | Its changes go in, and counting continues. If it changes a method's conditions, that method's branch counts stop where they were, and the agent logs an `INFO` line for the class |

## HotSwap and IDE redefinition

You can't edit a class that the agent has instrumented and swap it into the running JVM. If you change a method while debugging with the agent attached, your IDE reports that HotSwap failed, and the old code keeps running and counting. The agent logs a `WARNING`:

```text
otherlode: the class file of com.example.Orders differs from the one it was woven from, as after a recompile or a HotSwap; it cannot be woven again, so the JVM refuses the redefinition or retransformation, and the class keeps running with its probes
```

Restart to run the new code. To use HotSwap, debug without the agent.

A remote debug session, or an application that runs from a jar, is different. There the new code never reaches the class file, so the change can succeed, but the report still describes the old code until you restart.

If your debugger stops on uncaught exceptions, note that an exception from a static initialiser now looks caught, and then thrown a second time. The class fails just as it would without the agent.

## The CDS warning

When the agent starts, the JVM prints this warning once:

```text
OpenJDK 64-Bit Server VM warning: Sharing is only supported for boot loader classes because bootstrap classpath has been appended
```

It is harmless. The JVM prints it because the agent adds a small helper jar to the JVM's boot class path.

The jar is a file called `otherlode-bootstrap-<random>.jar` in `java.io.tmpdir`, with a `.lock` file beside it. The JVM deletes both when it exits normally. They stay behind when a JVM is killed, and always on Windows, until another JVM with the agent and the same `java.io.tmpdir` clears away any that are over 10 minutes old and no longer in use. If the agent can't write the jar, it [turns itself off](troubleshooting#the-agent-could-not-install-its-helper-jar).

## Reflection and serialisation

Most applications see no difference in a class that the agent has instrumented. Two things can show:

- **Extra members in old class files.** In a class compiled for Java 10 or earlier, the agent adds a synthetic `long[]` field and up to two private synthetic methods, which reflection can see. An interface can also gain a static initialiser. Newer class files get no extra members.
- **A changed `serialVersionUID`, in one rare case.** Serialised data can be read with and without the agent, since a class keeps its default `serialVersionUID`. The exception is an interface compiled for Java 10 or earlier that extends `Serializable` and has a default method, a static method or a static initialiser. That matters only if you serialise the interface's own `Class` object.

## Dependencies inside the agent jar

The agent jar holds its own copies of Byte Buddy, ASM, protobuf-java, the Kotlin standard library and the JetBrains annotations under `dev.otherlode.shaded`, so your application can use any version of them.
