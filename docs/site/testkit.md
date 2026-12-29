---
title: Test your app against the agent
description: Run the agent in your test JVM, start the testkit's collector, and assert which methods, endpoints and classes your tests exercised.
order: 80
---

The testkit lets a test ask the agent what ran. It is a small collector that runs inside your test JVM and receives the same payloads that the agent sends in production. You start it, point the agent at it, exercise your app, and then ask it questions such as "was `checkout` called?".

This page gets you to a working assertion. [The testkit API](testkit-api) lists every query, wait and exception.

## Put the testkit and the agent on the build

You need two jars from Maven Central, both at the same version:

- `dev.otherlode:otherlode-testkit` goes on the test classpath.
- `dev.otherlode:otherlode-agent` is attached to the test JVM with `-javaagent`, and stays off the classpath.

The testkit runs on JDK 17 and later, and Kotlin test code needs Kotlin 1.9 or later. Its only dependency is `kotlin-stdlib`. The JUnit extension also needs `junit-jupiter-api` on your test classpath.

In Gradle, give the agent a configuration of its own and attach it to the test task:

```kotlin
val otherlodeAgent by configurations.creating { isTransitive = false }

dependencies {
	testImplementation("dev.otherlode:otherlode-testkit:0.1.3")
	otherlodeAgent("dev.otherlode:otherlode-agent:0.1.3")
}

tasks.test {
	useJUnitPlatform()
	jvmArgumentProviders.add(CommandLineArgumentProvider {
		listOf(
			"-javaagent:${otherlodeAgent.singleFile}=" +
				"includePackages=com.acme," +
				"flushIntervalSeconds=1," +
				"exportUrl=http://localhost:4319",
		)
	})
}
```

In Maven, add the testkit as a test dependency, let the dependency plugin copy the agent jar, and attach it through Surefire:

```xml
<dependencies>
	<dependency>
		<groupId>dev.otherlode</groupId>
		<artifactId>otherlode-testkit</artifactId>
		<version>0.1.3</version>
		<scope>test</scope>
	</dependency>
</dependencies>

<build>
	<plugins>
		<plugin>
			<artifactId>maven-dependency-plugin</artifactId>
			<executions>
				<execution>
					<phase>generate-test-resources</phase>
					<goals><goal>copy</goal></goals>
					<configuration>
						<artifactItems>
							<artifactItem>
								<groupId>dev.otherlode</groupId>
								<artifactId>otherlode-agent</artifactId>
								<version>0.1.3</version>
								<destFileName>otherlode-agent.jar</destFileName>
							</artifactItem>
						</artifactItems>
						<outputDirectory>${project.build.directory}/otherlode</outputDirectory>
					</configuration>
				</execution>
			</executions>
		</plugin>
		<plugin>
			<artifactId>maven-surefire-plugin</artifactId>
			<configuration>
				<argLine>-javaagent:${project.build.directory}/otherlode/otherlode-agent.jar=includePackages=com.acme,flushIntervalSeconds=1,exportUrl=http://localhost:4319</argLine>
			</configuration>
		</plugin>
	</plugins>
</build>
```

If another plugin also sets `argLine`, as JaCoCo's `prepare-agent` does, put `@{argLine}` at the start of the value so that both survive.

- `includePackages` selects your code, and the agent sends nothing without it. See [configuration options](configuration).
- `flushIntervalSeconds=1` makes the agent report every second. The default is 60 seconds, which is longer than the extension waits for its first report.
- `exportUrl` is where the collector listens. The extension's collector uses port 4319.

The extension can't attach the agent for you, because the agent only instruments classes that load after it, and JUnit loads your classes before any extension runs.

## Use the JUnit 5 extension

Register `OtherlodeExtension` on a test class and ask for the collector as a parameter:

```kotlin
import dev.otherlode.testkit.OtherlodeTestCollector
import dev.otherlode.testkit.junit5.OtherlodeExtension
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(OtherlodeExtension::class)
class CheckoutTest {
	@Test
	fun `checkout runs and the legacy promo does not`(collector: OtherlodeTestCollector) {
		OrderService().checkout(order)

		collector.awaitProbe("com.acme.OrderService", "checkout", Duration.ofSeconds(10))
		collector.awaitSettled(Duration.ofSeconds(30))

		assertTrue(collector.wasHit("com.acme.OrderService", "checkout"))
		assertFalse(collector.wasHit("com.acme.OrderService", "applyLegacyPromo"))
	}
}
```

In Java, use `@ExtendWith(OtherlodeExtension.class)`.

The extension starts one collector for the whole test JVM and shares it between test classes. Code that can't take a parameter gets the same collector from `OtherlodeExtension.collector()`.

Before the first test class runs, the extension waits up to 15 seconds for a report from the agent. If none arrives, the test fails with a message that gives the `-javaagent` flag to add. You can change two things with `systemProperty` on Gradle's test task, or `<systemPropertyVariables>` in Surefire's `<configuration>`:

| Property | Default | Effect |
|---|---|---|
| `otherlode.testkit.port` | `4319` | The port the collector binds. Change the agent's `exportUrl` with it. |
| `otherlode.testkit.startup.timeout.seconds` | `15` | How many seconds to wait for the first report. |

If the port is taken, the test fails with a message that names the first property. Test JVMs that run at the same time on one machine each need a port of their own. That happens with Gradle's `maxParallelForks` or Surefire's `forkCount` above 1, when Gradle runs several modules' tests in parallel, or with a collector already on 4319. In Surefire, `${surefire.forkNumber}` numbers the forks, so a port and an `exportUrl` that end in `1431${surefire.forkNumber}` differ for each.

## Write assertions: wait, then ask

The agent reports on a timer, so a call that just happened hasn't reached the collector yet. Wait first, then ask:

- `awaitSettled(timeout)` waits until every hit made before the call has arrived. Use it before you ask about counts. It takes at least two flushes, and longer while your application is still starting, so the examples here flush every second and allow 30 seconds.
- `awaitProbe(className, methodName, timeout)` waits until the collector knows the method at all. Use it before you ask about a class that loads late.
- `awaitEndpoint(verb, route, timeout)` does the same for an endpoint.

Each throws `TimeoutException` if the time runs out. A JVM that you kill with `kill -9` sends no last report, so `awaitSettled` never succeeds for it.

Class names are binary names, such as `com.acme.Outer$Inner` for a nested class and `com.acme.OrdersKt` for the top-level functions in `Orders.kt`. See [class and method names](testkit-api#class-and-method-names).

This Kotlin test checks a method, an endpoint and the list of never-hit methods:

```kotlin
@ExtendWith(OtherlodeExtension::class)
class OrderFlowTest {
	@Test
	fun `the order flow reaches checkout and no more`(collector: OtherlodeTestCollector) {
		val timeout = Duration.ofSeconds(30)

		client.post("/checkout", order)

		collector.awaitEndpoint("POST", "/checkout", timeout)
		collector.awaitSettled(timeout)

		assertTrue(collector.wasCalled("POST", "/checkout"))
		assertTrue(collector.callCount("POST", "/checkout") >= 1)
		assertTrue(collector.hitCount("com.acme.OrderService", "checkout") >= 1)

		val untouched = collector.neverHit().map { "${it.className}.${it.methodName}" }
		assertTrue("com.acme.OrderService.applyLegacyPromo" in untouched)
	}
}
```

The same kind of check in Java, with a collector that you start yourself:

```java
import dev.otherlode.testkit.OtherlodeTestCollector;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderFlowTest {
	@Test
	void checkoutRuns() throws Exception {
		try (OtherlodeTestCollector collector = OtherlodeTestCollector.start()) {
			// Launch the app with
			// -javaagent:...=includePackages=com.acme,flushIntervalSeconds=1,exportUrl=<collector.getExportUrl()>
			Duration timeout = Duration.ofSeconds(30);

			collector.awaitProbe("com.acme.OrderService", "checkout", timeout);
			collector.awaitSettled(timeout);

			assertTrue(collector.wasHit("com.acme.OrderService", "checkout"));
			assertFalse(collector.wasHit("com.acme.OrderService", "applyLegacyPromo"));
			assertTrue(collector.neverHit().stream()
					.anyMatch(p -> p.getMethodName().equals("applyLegacyPromo")));
		}
	}
}
```

### When a query throws

A query throws when it can't give an answer that you could trust:

- **`UnknownProbeException` or `UnknownEndpointException`**: the collector has never heard of the method or endpoint. The message says why. A misspelled name therefore fails the test, and never passes as "it didn't run".
- **`IllegalStateException`** from a query that rests on something not having run, such as `neverHit()` or `neverCalled()`: an instance is still starting, or some of its counts haven't arrived. Call `awaitSettled` first. The message names the instance and the reason, and [queries that refuse](testkit-api#queries-that-refuse) explains each one.

### Assert an exact count

One collector serves every test class in the JVM, so counts add up across all of them. Compare with a reading that you took before the action:

```kotlin
val before = collector.hitCount("com.acme.OrderService", "checkout")
OrderService().checkout(order)
collector.awaitSettled(timeout)
assertEquals(before + 1, collector.hitCount("com.acme.OrderService", "checkout"))
```

Two threads that hit the same code at once can lose a count, so use `>=` for code that runs concurrently.

## Start a collector by hand for a child JVM

The extension's collector accepts only one agent. If your test launches a second JVM with the agent, start a collector for it on a free port and pass its URL to the child:

```kotlin
OtherlodeTestCollector.start().use { collector ->
	val child = ProcessBuilder(
		"java",
		"-javaagent:/path/to/otherlode-agent-0.1.3.jar=" +
			"includePackages=com.acme,flushIntervalSeconds=1,exportUrl=${collector.exportUrl}",
		"-jar", "app.jar",
	).inheritIO().start()

	collector.awaitProbe("com.acme.OrderService", "checkout", Duration.ofSeconds(30))
	// Drive the child, then:
	collector.awaitSettled(Duration.ofSeconds(30))
	assertTrue(collector.wasHit("com.acme.OrderService", "checkout"))
	child.destroy()
}
```

A collector that you start this way accepts any number of agents and adds up their hits. If you restart a child against the same collector, leave `serviceInstanceId` unset. The collector rejects a second run under one instance ID.

## When the collector rejects a payload

If the collector gets a payload that it can't use, every query and wait after that throws `IllegalStateException` with a message that starts `this collector rejected`. The most common cause is an agent of a different version than the testkit. [Rejected payloads](testkit-api#rejected-payloads) lists the others.

The collector listens on `localhost` and checks no token, so any process on the machine can post to it. Run it only where you trust the other processes, as you would for the build itself.

## Run forks in parallel

With `maxParallelForks` above 1, every fork's agent posts to the same port. One fork's collector gets that port and rejects the other forks' agents, and the other forks can't start a collector, so tests fail in all of them.

Run the tests that use the testkit with `maxParallelForks = 1`. To keep your other tests parallel, tag these with `@Tag("otherlode")` and give them a task of their own:

```kotlin
tasks.test {
	useJUnitPlatform { excludeTags("otherlode") }
}

val agentTest by tasks.registering(Test::class) {
	testClassesDirs = sourceSets.test.get().output.classesDirs
	classpath = sourceSets.test.get().runtimeClasspath
	useJUnitPlatform { includeTags("otherlode") }
	maxParallelForks = 1
	jvmArgumentProviders.add(CommandLineArgumentProvider {
		listOf("-javaagent:${otherlodeAgent.singleFile}=includePackages=com.acme,flushIntervalSeconds=1,exportUrl=http://localhost:4319")
	})
}

tasks.check { dependsOn(agentTest) }
```

Take the `-javaagent` argument off `tasks.test`, so the agent runs only in `agentTest`.

## Run alongside JaCoCo

JaCoCo and the testkit can share a test task, with the two `-javaagent` flags in either order, and neither changes the other's results. For AspectJ and other agents that rewrite code, see [other agents in the same JVM](compatibility#other-agents-in-the-same-jvm).

## Debug a test with the agent attached

HotSwap doesn't work on a class that the agent instruments. If you edit a method while you debug, the IDE reports that HotSwap failed and the old code keeps running. Restart the test, or debug with a task that leaves the agent off. See [HotSwap and IDE redefinition](compatibility#hotswap-and-ide-redefinition).

## Upgrade the testkit

Upgrade the testkit and the agent together. Kotlin code that has a `when` over one of the testkit's enums needs an `else` branch, since a minor release can add values. See [compatibility](testkit-api#compatibility).

## Name the tests that call your code

To have Otherlode name the tests that call a method in production, run the agent with `testRun=true` and send to Otherlode instead of the testkit. See [name the tests that call your code](test-runs).
