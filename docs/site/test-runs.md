---
title: Name the tests that call your code
description: Run the agent in your test JVM with testRun so Otherlode can name the tests that call a method production never does.
order: 100
---

When a method is never called in production, it helps to know whether a test calls it. Production doesn't ship your test classes, so Otherlode can only learn that from your tests. Run the agent in the test JVM as well, mark the run as a **test run**, and Otherlode names the tests. [Test callers](/docs/server/unreached-clusters#test-callers) shows what you see.

A test run never makes code count as used. Otherlode reads only which method calls which from it, and leaves it out of every finding about production.

## Set up the test JVM

Attach the agent to your test task with these options. [Configuration options](configuration) has each one's system property and environment variable.

1. `testRun=true` marks the run.
2. `exportUrl`, `serviceName` and `serviceNamespace` have to match production, and so does the tenant of your ingest key. With another name or namespace, the test run becomes a different service.
3. `includePackages` has to cover your test classes as well as your production code. If they share packages, production's value works.
4. `staticBaselineEnabled=true` makes the agent read the calls in every test class on the classpath, including tests that didn't run. Set it in production too. Without a complete scan from production, Otherlode still names the tests that call a method, but won't say that it is "called only by tests".
5. `serviceInstanceId` should be one fixed value for each test task, such as `my-service-unit-tests`. Otherwise every test JVM becomes an instance of its own. With a fixed ID, a newer run [replaces the older ones](/docs/server/data-kept#the-retention-period).

Leave the environment unset, and the run reports `test`. An environment that you do set wins, so check that your CI doesn't pass `OTHERLODE_ENVIRONMENT` or `OTEL_RESOURCE_ATTRIBUTES` down to the test JVM.

### Gradle

```kotlin
// build.gradle.kts
tasks.test {
	jvmArgs(
		"-javaagent:/path/to/otherlode-agent.jar=serviceName=my-service,testRun=true," +
			"staticBaselineEnabled=true,serviceInstanceId=my-service-unit-tests," +
			"includePackages=com.acme.myservice,exportUrl=http://localhost:4319",
	)
}
```

With `maxParallelForks` above 1, each fork is a run of its own under the same instance ID. Otherlode reads the calls that the agent saw as classes loaded from the newest of those runs only. The static baseline still covers every test class, whichever fork sends it.

JaCoCo can stay on the same task, with the two agents in either order.

### Maven

Pass the same argument to the test JVM through Surefire's `argLine`:

```xml
<plugin>
	<artifactId>maven-surefire-plugin</artifactId>
	<configuration>
		<argLine>-javaagent:/path/to/otherlode-agent.jar=serviceName=my-service,testRun=true,staticBaselineEnabled=true,serviceInstanceId=my-service-unit-tests,includePackages=com.acme.myservice,exportUrl=http://localhost:4319</argLine>
	</configuration>
</plugin>
```

In a project with several modules, put this in the parent POM and write `serviceInstanceId=${project.artifactId}-unit-tests`, so that each module's tests keep an instance of their own.

If another plugin also sets `argLine`, as JaCoCo's `prepare-agent` does, put `@{argLine}` at the start of the value so that both survive.

## Expect a longer shutdown

A test run can add up to 25 seconds to the end of a test task: up to 10 to send its last data, then up to 15 for the static baseline scan to finish. It doesn't wait for your application's shutdown hooks, as the agent does [outside a test run](data-sent#when-payloads-are-sent).

If the scan hasn't finished by then, the agent stops waiting and logs this warning:

```text
otherlode: the static baseline scan did not end within 15s of shutdown, so this test run may send no complete scan
```

Otherlode then uses what the run did send, together with the latest complete scan from the same instance ID, if there is one. That scan can name test classes that you have since deleted.

## Send test runs through a collector

A collector that sets an environment of its own counts every payload of a test run as an environment mismatch. The run still stays out of production's findings. See [handle test runs](/docs/collector/environment-and-namespace#handle-test-runs).

To assert on what a test reached, without sending anything to Otherlode, use [the testkit](testkit) instead.
