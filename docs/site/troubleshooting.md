---
title: Troubleshooting
description: Find the cause and the fix for a line in the Otherlode agent's log, a service that doesn't appear, or a result that is missing or looks wrong.
order: 150
---

Every line that the agent logs starts with `otherlode:`, so search your application's output for that first, then search this page for the text you find. If there is no line at all:

- **Your service isn't in Otherlode.** The JVM never loaded the agent. See [no line from the agent](#no-line-from-the-agent).
- **Your service has no endpoints.** See [an endpoint module is disabled](#an-endpoint-module-is-disabled).
- **A method that a framework calls reads as uncalled.** See [a method a framework calls reads as uncalled](#a-method-a-framework-calls-reads-as-uncalled).

## No line from the agent

An agent that starts logs `otherlode: installing endpoint modules: ...`, a line that says it is off, or, when you turned endpoints off, a line that says so. If you see no line from the agent at all, the JVM most likely never loaded it, and it prints no error about that. Check these:

- **`-javaagent` comes before `-jar` or the main class.** The JVM passes anything after those to your application as an argument.
- **The flag reaches the JVM.** A start script, Gradle or a container can drop it. If you set `JAVA_TOOL_OPTIONS`, the JVM prints `Picked up JAVA_TOOL_OPTIONS: ...` when it reads it.
- **You are reading the right output.** Spring Boot sends the agent's later lines to its own log.

## Read the agent's log

The agent logs through the JVM's `System.Logger`. Unless your application changes that, the lines go to stderr in this form:

```text
Oct 07, 2026 6:09:02 PM dev.otherlode.config.AgentConfig$Companion parse
WARNING: otherlode: ignoring unknown agent option 'foo' (known options: [authToken, callbackAnnotations, classListingEnabled, ...])
```

An error that turns the agent off shows as `SEVERE`, or as `ERROR` in a JVM without the `java.logging` module. Problems that the agent can work around are `WARNING`, and a few events are `INFO`. A healthy agent logs a few `INFO` lines, starting with `otherlode: installing endpoint modules: ...`, and the JVM adds its own [CDS warning](#the-jvm-prints-a-cds-warning-at-startup).

If your application uses a bridge such as `log4j-jpl` or `slf4j-jdk-platform-logging` to send `System.Logger` to Logback, Log4j or another backend, the agent's lines go there too, with two exceptions:

- **In the first 10 seconds** they go to stderr, so that your application has time to configure its logging. The agent sends nothing in that time.
- **While the JVM exits** most of them go to stderr.

### See more detail

The agent has no option for its log level. Set the level of `dev.otherlode` in your logging system. The `DEBUG` lines, called `FINE` in `java.util.logging`, add detail about single classes. Real problems are at `WARNING` and above.

With `java.util.logging`, put this in a file and start the JVM with `-Djava.util.logging.config.file=<file>`:

```properties
handlers=java.util.logging.ConsoleHandler
java.util.logging.ConsoleHandler.level=ALL
dev.otherlode.level=ALL
```

On WildFly or anything else that uses JBoss Modules, set the level in the server's own logging configuration. The system property stops JBoss Modules from installing its log manager.

## The agent is disabled

A disabled agent instruments nothing and sends nothing. Your application runs as if the flag weren't there, and Otherlode lists no instance for it. After you fix the cause, restart the JVM.

### includePackages is missing

```text
otherlode: includePackages is not set, so the agent is disabled for this JVM and nothing will be instrumented or exported; set includePackages to your application's own package prefixes, ';'-separated
```

Set `includePackages` to the package your code starts with, such as `com.acme.shop`. When the agent can find your main class, the line goes on to suggest a prefix. See [Choose includePackages](attach#choose-includepackages).

If you did set it, check that it isn't blank, as with `includePackages=${APP_PACKAGES}` when `APP_PACKAGES` is unset, and that the agent didn't drop every entry, as described next. Setting only `excludePackages` isn't enough.

### A prefix matches nothing

```text
otherlode: 'com.acme.*' matches no class and is ignored: write a dotted package prefix with no wildcard, such as 'com.acme'
```

There are no wildcards, and a `/` doesn't work either. Write `com.acme`. The agent carries on with your other prefixes, or refuses to start if there are none.

### The export URL is refused

```text
otherlode: exportUrl must be an absolute http or https URL; exportUrl from the environment variable OTHERLODE_EXPORT_URL is refused, so the agent is off for this JVM
```

The line says where the value came from, and starts with what is wrong with it:

| Reason | Fix |
|---|---|
| `exportUrl must be an absolute http or https URL` | Write the whole URL. `collector:4319` without `http://` gives this reason |
| `exportUrl must not have a query string`, `exportUrl must not have a fragment` | Remove it |
| `exportUrl must not hold an @ after the scheme, ...` | Remove the user name and password, and use [`authToken`](configuration#authtoken). Write an `@` in a path as `%40` |
| `exportUrl must use https for an otherlode.dev host while authToken is set, ...` | Use `https://ingest.otherlode.dev` |
| `exportUrl's host 'otherlode_collector' has an underscore, ...` | Java can't reach a host with an underscore, which a Docker Compose service name can have. Give it a network alias without one, or use its IP address |

### The auth token is refused

```text
otherlode: authToken from the environment variable OTHERLODE_AUTH_TOKEN holds a character outside visible ASCII (! to ~), so the agent is off for this JVM; set a token of visible ASCII characters only
```

The token has a space inside it, or an invisible or non-ASCII character, which often comes from copying it out of a web page or a document. Copy it again as plain text.

### The agent could not install its helper jar

```text
otherlode: could not install the bootstrap holder; the agent is disabled for this JVM
```

The exception under the line gives the cause:

- `could not write the bootstrap holder jar to a temp file`: the folder in `java.io.tmpdir` is full, read-only, or not writable for the user that runs the JVM. Free some space, or point the JVM at another folder with `-Djava.io.tmpdir=/path/to/dir`.
- `bootstrap holder jar not found on the agent classpath at META-INF/otherlode/bootstrap-jar.bin`: the agent jar is damaged or isn't the published one. [Download it again](attach#get-the-agent-jar).
- `appended the bootstrap holder jar but dev.otherlode.bootstrap.OtherlodeProbeArrays is still not loadable`: this is a bug. [Report it](#lines-that-point-to-a-bug-in-the-agent).

### Another startup failure

```text
otherlode: agent failed to start and is disabled for this JVM
```

A stack trace follows. This is a bug in the agent, so [report it](#lines-that-point-to-a-bug-in-the-agent).

### The agent is switched off

```text
otherlode: disabled by configuration, nothing will be instrumented or exported
```

The `enabled` option is `false`, often through `OTHERLODE_ENABLED=false` in the environment. Remove it, or set it to `true`. See [Turn the agent off](attach#turn-the-agent-off).

### A second copy is ignored

```text
otherlode: the agent is already running in this JVM; this second -javaagent is ignored
```

The JVM got the flag twice, usually once from `JAVA_TOOL_OPTIONS` and once from the command line. The first copy runs, and the options of the second have no effect. Remove one of them.

## An option is ignored

After one of these warnings the agent keeps running without the value you gave. [Configuration options](configuration) lists the names and the values that each option takes.

### Names

| Line | Cause and fix |
|---|---|
| `otherlode: ignoring unknown agent option 'foo' (known options: [...])` | The name is misspelled. Names are case-sensitive, and the line lists them all |
| `otherlode: ignoring unknown environment variable 'OTHERLODE_SBOM_PTH' (no agent option has that name)` | The same for an environment variable. [Names](configuration#names) lists the right ones |
| `otherlode: ignoring unknown system property 'otherlode.typo' (no agent option has that name)` | The same for a system property |
| `otherlode: ignoring malformed agent option 2 (no '=' after a key; expected key=value; a value cannot contain a comma, set such a value through a system property or environment variable instead)` | A comma split a value in the `-javaagent` flag in two. The number says which piece this is, counting from 1. Separate packages with `;`, and set a value that needs a comma as a system property or an environment variable |
| `otherlode: ignoring 2 system properties that start with 'otherlode.' and have no value; a -D flag may be missing its '=' (their names are not shown, since one may hold a value)` | A `-D` flag has no `=`, as in `-Dotherlode.auth.tokenabc123`. Check each `-Dotherlode.` flag on the command line and in `JAVA_TOOL_OPTIONS` |
| `otherlode: ignoring 1 system property that starts with an option's name and has more after it (its name is not shown, since it may hold a value)` | There is something between the option's name and the `=`, as in `-Dotherlode.auth.token:abc123=x`. The line for an environment variable says `ignoring 1 environment variable` |
| `otherlode: cannot list system properties, so unknown otherlode. properties are not checked` | A security manager hides the list from the agent. Your options still work, and only the check for misspelled names is skipped. The line for variables starts `cannot list environment variables` |

None of these lines shows a value, since it could be a token.

### Values

| Line | Cause and fix |
|---|---|
| `otherlode: flushIntervalSeconds must be a whole number from 1 to 86400, ignoring '30s' and using the default of 60s` | Write the number without a unit |
| `otherlode: trimNativeHeapIntervalMinutes must be a whole number from 0 to 1440, ignoring '60m' and using the default of 60 minutes` | Write the number without a unit |
| `otherlode: enabled must be 'true' or 'false', ignoring 'yes' and using the default of true` | Write `true` or `false`. Every option that takes a boolean has the same line, with its own default |
| `otherlode: ignoring '..' from <source>, since no URL path can name a service or namespace '..'` | A service name or namespace can't be `.` or `..`. The agent takes the name from the [next source](configuration#service-identity) |
| `otherlode: ignoring the value from <source>, since it is longer than 1024 bytes in UTF-8` | A service name, namespace, version, environment or instance ID is too long. The agent takes it from the next source |
| `otherlode: ignoring the value from <source>, since it holds a NUL character` | The same, for a value with a NUL character in it |
| `otherlode: ignoring all of OTEL_RESOURCE_ATTRIBUTES, since its entry 'x' is not key=value; no service name, namespace, version or environment is read from it` | One bad entry discards the whole list. Fix the entry |
| `otherlode: callbackAnnotations entry '@com.acme.Handles' is not a fully qualified annotation type name and is ignored: write the dotted name with its package and no wildcard, such as 'com.acme.Handles'` | Write the annotation's name as you would import it, with no `@`, `/`, `*` or `.class` |
| `otherlode: disabledEndpointModules entry 'ktor-9' names no endpoint module and is ignored: the modules are ...` | The module you meant is still on. The line lists the names |
| `otherlode: the SBOM at <path> is unreadable: <reason>` | The agent couldn't read your SBOM, whether you named it with [`sbomPath`](configuration#sbompath) or the agent found it. The run's SBOM report says so too |

### Values that are kept

These lines warn about a value that the agent still uses:

| Line | Cause and fix |
|---|---|
| `otherlode: exportUrl uses plain http, so the auth token is sent unencrypted` | Use an `https://` URL, or a loopback address if the collector is on the same host |
| `otherlode: authToken is set but exportUrl is not, so the token goes to the default http://localhost:4319` | Set `exportUrl`. If the default is what you want, set it to that and the warning stops |
| `otherlode: the authToken value in the agent arguments appears to contain a comma, which the argument string cannot carry, so the token may be cut short. Set the token through the system property otherlode.auth.token or the environment variable OTHERLODE_AUTH_TOKEN instead` | The agent uses the part of the token before the comma. Set the token as the line says |
| `otherlode: otelBridgeEnabled is true but endpointsEnabled is false, so the OpenTelemetry route bridge stays off` | The bridge needs `endpointsEnabled`. To use the bridge alone, turn `endpointsEnabled` on and the other modules off with [`disabledEndpointModules`](configuration#disabledendpointmodules) |

## No loaded class matches includePackages

```text
otherlode: no loaded class matches includePackages=com.acme.shpo, so no method or branch is counted; the main class is com.acme.shop.ShopApplication; includePackages=com.acme.shop covers its package
```

The agent is running, but it has seen none of your code. Correct the package, or `excludePackages` when the line says it leaves your main class out, and restart. Until then Otherlode shows no findings for your methods and branches. The agent still counts [endpoints](endpoints), which don't depend on `includePackages`.

The agent checks once, at the first send that is at least a minute after the start, or when the application ends if that comes first. You can ignore the line in two cases:

- **Your code loads later than that**, as in an application server that is slow to deploy. The agent still counts it.
- **The JVM isn't your application**, such as a health check that reads the same `JAVA_TOOL_OPTIONS`.

## Nothing reaches Otherlode or the collector

The agent sends something on every flush, even when no count has changed, so a silent service has a cause. Work through these in order:

1. **Look for a line that says the agent started or is off.** With `installing endpoint modules`, it started. If it is off, see [the agent is disabled](#the-agent-is-disabled). With no line from the agent at all, see [no line from the agent](#no-line-from-the-agent).
2. **Wait for the first flush.** It comes at a random point in the first `flushIntervalSeconds`, 60 by default. To speed this up while you test, set the option to `1`.
3. **Look for a failed send.** Each flush that fails logs one or more of these, and the cause is in the exception under the line:

   ```text
   otherlode: delta export failed, will retry next flush
   otherlode: manifest export failed, will retry next flush
   otherlode: heartbeat export failed, will retry next flush
   ```

4. **If the agent started and there is no such line, the sends succeed.** Check that `exportUrl` points where you think it does, then look at the receiving end: [Otherlode](/docs/server/troubleshooting) or [your collector](/docs/collector/troubleshooting).

The agent tries again on every flush and loses no counts while the process lives. See [when the receiver is down](data-sent#when-the-receiver-is-down-or-refuses-a-payload).

A service that has only just started appears in Otherlode before its counts are [used as evidence](data-sent#pending-counts), which takes at least one interval more.

### The connection fails

The exception's message is `otherlode: sending to <exportUrl>/v1/otherlode/<deltas|manifest|static-baseline|class-listing> failed`, and then the kind of failure, such as `java.net.ConnectException`, `java.net.UnknownHostException` or a timeout. It can take several seconds to appear, because the agent tries up to 5 times first.

- **You set no `exportUrl`.** The agent then sends to `http://localhost:4319`, which reaches nothing in a container with no collector in it.
- **The address isn't reachable.** Run `curl` against the same URL from the same host or pod.
- **The host needs a proxy to reach the internet.** Set the JVM's `-Dhttps.proxyHost` and `-Dhttps.proxyPort`, or [add a collector](/docs/collector/add).
- **The JVM doesn't trust the certificate.** The message has `javax.net.ssl.SSLHandshakeException` and `PKIX path building failed`. A proxy that opens TLS connections, or a collector behind a certificate authority of your own, is the usual cause. Import that authority's certificate into a truststore, and set it with `-Djavax.net.ssl.trustStore`. The agent uses the JVM's own truststore.
- **The receiver accepts the connection and never answers.** The agent gives up on a request after 10 seconds.

### Otherlode or the collector answers with a status

The exception's message is `otherlode: unexpected status <code> from <exportUrl>/v1/otherlode/<deltas|manifest|static-baseline|class-listing>`, and then the receiver's reason if it gives one. For the answers that Otherlode itself gives, with their reasons, see [read what ingest answers](/docs/server/connect#read-what-ingest-answers).

| Status | Cause and fix |
|---|---|
| `401` with `unauthorized` | The token is missing or wrong. Set `OTHERLODE_AUTH_TOKEN` to an ingest key, or to the collector's token if you send through one, and restart the JVM |
| `403` with `this route needs an ingest key` | The token is a read key. Create an [ingest key](/docs/server/connect#create-an-ingest-key) |
| `403` with `this route needs a read key` | `exportUrl` has a path that leads to Otherlode's API, such as `/api`. Set it to `https://ingest.otherlode.dev` with no path |
| `403` with `redaction_required` | Your organisation accepts only redacted payloads. Send through a [collector that redacts](/docs/server/require-redaction) |
| `401` or `403` with no reason | If you send through a collector, Otherlode refused the collector and your token is right. Look for `sink refused` in the [collector's log](/docs/collector/troubleshooting). If that isn't there, a proxy in between answered |
| `404` | The URL reaches something else. For Otherlode, set `exportUrl` to `https://ingest.otherlode.dev` with no path. For a collector, drop any path that it doesn't expect. A proxy in between has to forward everything under `/v1/otherlode/` |
| `301`, `302`, `307`, `308` | The agent follows no redirects. A proxy that redirects `http` to `https` is the usual cause. Put the final URL in `exportUrl` |
| `200` or any `2xx` but `202` | Something that isn't Otherlode or a collector answered, such as a proxy with a default page. The message is `otherlode: <url> answered <code>, not 202, so the payload counts as not stored`. Fix `exportUrl` |
| `400`, `422` | The receiver rejected the content. Its log says why. In a test, see [a version mismatch](#a-test-fails-with-a-version-mismatch) |
| `413` | A proxy or gateway limits the size of a request. The agent's payloads are [under 8 MiB](data-sent#chunk-caps), so raise the limit to that. The agent then sends what it kept, with no restart |
| `408`, `429`, `5xx` | Otherlode or the collector is overloaded or down, or the collector can't reach Otherlode. The agent keeps trying, so act only if it goes on |

While a run has counts that the receiver hasn't stored, Otherlode [doesn't treat its zeros as evidence](data-sent#pending-counts).

### A static baseline or class listing send fails

```text
otherlode: failed to send static baseline chunk 1 of 4; it and the chunks after it are sent again after a flush whose payloads are stored
otherlode: failed to send class listing chunk 1 of 2; it and the chunks after it are sent again after a flush whose payloads are stored
```

Each is logged once. If the other sends fail too, fix those first. The rest then follows, one chunk per flush, and the agent logs `was stored after a retry` when it is done. If only the class listing gets a `404`, the collector is too old to accept it, so update the collector.

A `400` or `422` is final. The agent doesn't send the rest again in this process:

```text
otherlode: static baseline chunk 3 of 7 was refused with status 400, which resending the same bytes cannot change; the scan is not sent again
```

For the class listing, the line starts with `class listing chunk` and ends `the listing is not sent again`. Without a baseline, this run gives no never-loaded findings. Without a listing, Otherlode reports no class as removed in the environment while the run is live.

### A class is too large to send

```text
otherlode: com.acme.Huge is reported as skipped: its manifest entries alone exceed the ingest limits on encoded bytes or elements, so its methods are not reported
otherlode: the static baseline is not sent: com.acme.Huge alone exceeds the limit of 8 MiB on encoded bytes for one chunk, and a scan without it would read as complete
```

A class this large usually has tens of thousands of methods or calls, or very long strings in its conditions. It is often generated. With the first line, Otherlode counts the class as loaded and says nothing about its methods. With the second, the run has no static baseline at all, so it gives no never-loaded findings for any class.

Leave the class out with [`excludePackages`](configuration#includepackages-and-excludepackages), or split it.

### No class listing is sent

```text
otherlode: could not read /opt/app/lib/broken.jar for the class listing, so no class listing is sent: zip END header not found
```

Without [the class listing](classes#the-class-listing), Otherlode reports no class as removed in the environment while this run is live. Everything else works. Here a folder or a jar on the classpath couldn't be read. Fix or remove it, then restart.

These lines have other causes:

| Line | Cause and fix |
|---|---|
| `otherlode: java.class.path is empty or has an empty element, which the JVM reads as the working directory, so no class listing is sent` | Give the JVM a classpath, or remove a `:` at the start or end of it, or two in a row |
| `otherlode: this JVM runs from a module path or a linked image, which the class listing does not read, so no class listing is sent` | An application that starts from a module gets no listing |
| `otherlode: this JVM upgrades or patches modules, which the class listing does not read, so no class listing is sent` | The same, for a JVM with `--upgrade-module-path` or `--patch-module` |
| `otherlode: this JVM has no java.management module, so the agent cannot tell whether it patches modules, so no class listing is sent` | Add `java.management` to your linked image |
| `otherlode: could not walk the classpath for the class listing, so no class listing is sent: <cause>`, `otherlode: the class listing failed, so no class listing is sent` | An unexpected error. If the cause isn't in your files, [report it](#lines-that-point-to-a-bug-in-the-agent) |

### The class listing missed a root

```text
otherlode: com.acme.plugin.Exporter loaded from file:/opt/app/plugins/exporter.jar, which the class listing did not read, so Otherlode removes no class from this environment while this run is live
```

One of your classes came from somewhere other than the classpath, such as a plugin folder, a WAR on an application server, an OSGi bundle or a `loader.path` folder. The listing can't be complete, so Otherlode reports no class as removed in this environment until the run ends. To get those findings, put the code on the classpath.

The agent logs this once per run, at `INFO`. The line can start in other ways, with the same effect:

| Start of the line | Cause |
|---|---|
| `<class> loaded with no code source, and the class listing does not name it` | The class loader doesn't say where the class came from, as with many plugin loaders and code generators |
| `more classes loaded before the class listing finished than the agent keeps` | Your classes came from more than 4096 places, or more than 4096 of them gave no place, before the listing was ready |
| `a class loaded whose name the agent could not read`, `the agent could not read where <class> loaded from` | The agent couldn't check a class |

### A test run ended before the scan did

```text
otherlode: the static baseline scan did not end within 15s of shutdown, so this test run may send no complete scan
```

This happens only with both `testRun` and `staticBaselineEnabled` on. The test JVM waited 15 seconds for the scan and then exited. If the scan didn't get through, this run gives no never-loaded findings. Leave the static baseline off in tests, or run the scan over a smaller classpath.

## Otherlode stores a payload but does not track it

```text
otherlode: Otherlode stores this service's payloads but does not track the service, because the tenant's plan tracks no more services. See https://otherlode.dev/docs/server/scope#your-plan-tracks-a-fixed-number-of-services
otherlode: Otherlode stores this environment's payloads but does not track the environment, because the service already watches as many environments as its cap allows. See https://otherlode.dev/docs/server/scope#a-service-watches-at-most-10-environments
```

The data arrives, but no finding uses it. [Scope and environments](/docs/server/scope) says how to free a place. The agent logs each line twice, at least 30 seconds apart, and then at most once an hour. If you send through a collector, the collector logs them instead.

`otherlode: Otherlode sent a notice this agent does not know: <name>` is a message meant for a newer agent.

## The flush at shutdown is late, missing or not waiting

When the JVM exits, the agent has 28 seconds to send what is left. It sends once at once, waits for your application's own shutdown hooks, and then sends for the last time. [When payloads are sent](data-sent#when-payloads-are-sent) has the timing of each step. These lines mean that something went differently.

**Your application took too long to stop:**

```text
otherlode: the application's shutdown hooks were still running 18s into shutdown, so the final flush runs now and code they run later will not be counted
```

Code that your hooks ran after this can read as never hit. Shorten the hook, which is often a graceful drain.

**The receiver was slow or down:**

| Line | What was lost |
|---|---|
| `otherlode: an in-flight flush used up the early shutdown flush's budget; skipping it`, `otherlode: a send of the early shutdown flush ran out of time` | Nothing yet. The last flush is still to come |
| `otherlode: a send of the shutdown flush ran out of time; closing with the run marked pending` | Some counts may be missing. Otherlode knows, and doesn't treat this run's zeros as evidence |
| `otherlode: an in-flight flush used up the shutdown budget; skipping the final flush`, `otherlode: no shutdown budget left for the final flush; skipping it` | Hits since the last flush that got through. The run looks as if it went silent |
| `otherlode: closing export failed, the run will read as one that went silent` | The message that the run ended. The run looks as if it went silent |

**The agent can't see your shutdown hooks:**

```text
otherlode: cannot watch the application's shutdown hooks, so the final flush will not wait for them and code they run after it will not be counted: java.lang.IllegalStateException: transforming java.lang.ApplicationShutdownHooks failed: ...
```

This appears at startup, and the end of the line gives the cause. It can be another Java agent that changes `java.lang.ApplicationShutdownHooks`. Everything else is counted as usual. Remove the other agent, or [report the line](#lines-that-point-to-a-bug-in-the-agent).

## A test fails with a version mismatch

```text
delta batch from instance 3f1c... comes from agent version 0.1.0, but this testkit is version 0.2.0. The agent and the testkit are released as one version: use the testkit of the agent's version, 0.1.0
```

Your query or wait throws an `IllegalStateException` with this text, and the agent logs `unexpected status 400` on every flush. Use the same version for the testkit dependency and the `-javaagent` jar. [Rejected payloads](testkit-api#rejected-payloads) lists the other reasons that the testkit refuses a payload.

Two other messages point at how the tests are run:

- `otherlode-testkit: no delta batch arrived from the agent within <n>s`: the test JVM has no `-javaagent` flag, the agent [is disabled](#the-agent-is-disabled), or the flush interval is longer than the timeout. Add `flushIntervalSeconds=1` to the agent's options.
- `... but this collector serves one test JVM and already heard from instance ...`, or `otherlode-testkit: could not bind the collector to port 4319`: more than one test JVM is running. [Run the tests that use the testkit with `maxParallelForks = 1`](testkit#run-forks-in-parallel).

## A class is skipped

The agent has no counts for a skipped class. Otherlode counts the class as loaded and never as dead code. See [skipped classes](classes#skipped-classes). In a test, `collector.skippedClasses()` lists them.

**A supertype is missing:**

```text
otherlode: com.acme.shop.Report cannot be defined: its supertype com.acme.shop.Base could not be read from its loader, so it is not instrumented
```

The agent can't find the class file of a superclass or an interface, at any depth. The class usually fails with `NoClassDefFoundError` without the agent too. Add the missing library to the classpath, or remove the class if nothing needs it.

**The class loader hides the agent's package:**

```text
otherlode: the class loader org.jboss.modules.ModuleClassLoader cannot see dev.otherlode.bootstrap, so the agent does not instrument the classes it defines; delegate dev.otherlode.bootstrap to the boot loader, for example with -Djboss.modules.system.pkgs=dev.otherlode.bootstrap or org.osgi.framework.bootdelegation=dev.otherlode.bootstrap
```

This happens on WildFly and Apache Felix, and affects every class of that loader. [One setting fixes it](compatibility#class-loaders-that-do-not-delegate-to-the-boot-loader).

**The agent couldn't add its probes:**

```text
otherlode: instrumentation failed for com.acme.shop.Report, class will run uninstrumented
```

The stack trace says why. If the cause isn't in your build, [report it](#lines-that-point-to-a-bug-in-the-agent) with the compiler that wrote the class.

**The class is too large.** See [a class is too large to send](#a-class-is-too-large-to-send).

## A class was woven but never defined

```text
otherlode: com.acme.shop.Plugin was woven and registered but the JVM never defined it; its probes are withheld for good
```

The agent added its probes to the class, and then the JVM refused to load it. Look for a `LinkageError` that names the class in your application's log. A common cause is a mismatch between versions of a library: if a superclass has become `final`, for example, the JVM throws `IncompatibleClassChangeError`.

Otherlode reports the class as [failed to load](classes#failed-to-load), and never as dead code. Run the application without the agent to compare. If the class loads there, [report it](#lines-that-point-to-a-bug-in-the-agent) with the name of its class loader.

These lines are related:

| Line | Meaning |
|---|---|
| `otherlode: 3 classes were woven and registered but never confirmed defined` | The number of such classes, logged at shutdown |
| `otherlode: com.acme.shop.PluginResource declared 2 endpoints while being woven but the JVM never defined it; its endpoints are withheld for good` | The class is a JAX-RS resource, and its routes aren't reported. At shutdown, `1 classes declared endpoints while being woven but were never confirmed defined` gives the total |
| `otherlode: com.acme.shop.Marker had nothing to probe and the JVM never defined it; its references are withheld for good` | The same for a class with no code to count. At shutdown, `<n> classes had nothing to probe and were never confirmed defined` gives the total |

## A method has no branch probes

The agent still counts the method's calls in each of these cases, and reports none of its conditions.

**The method is too large:**

```text
otherlode: com.acme.shop.Parser#parse(Ljava/lang/String;)V would not fit a class file with branch probes: it is 65000 bytes of code and could grow to 70100 bytes, over the 65535 byte limit; its branch probes are left out and its entry probe is kept
```

A second form says `would not be JIT-compiled with branch probes` and names a limit of 8000 bytes, above which HotSpot never compiles a method. Split the method to have its conditions reported. See [large methods](methods-and-branches#large-methods).

A third form keeps the branch probes and warns that the method may get slower: `its entry probe can take it to <n>, over the 8000 byte limit; HotSpot may not compile it, and its branch probes are kept`. Splitting the method fixes that too.

**Another agent changed the method:**

```text
otherlode: com.acme.shop.Cart reached this agent rewritten by an earlier transformer; the branches of ... do not line up with its class file, so those methods keep their entry probe and get no branch probes
```

An aspect weaver can do this. The line can also end `are missing from the bytes it received, so those methods get no probes at all`, for methods that the other agent removed.

If the other agent changes a class that is already running, the line says `was transformed again with bytes whose branches no longer line up`, or `was transformed again with bytes whose branch probes would not fit`. The named methods' branch counts stop where they were. See [other agents in the same JVM](compatibility#other-agents-in-the-same-jvm).

**The class file couldn't be read:**

```text
otherlode: could not read com.acme.shop.Cart's bytecode; any method of it that is probed at all gets an entry probe with no line number, and the class gets no branch probes, no call edges, no supertypes, and no inline or generated mark
```

If you see this for an ordinary class, [report it](#lines-that-point-to-a-bug-in-the-agent) with the name of its class loader.

**The compiler wrote the condition.** After the first flush, one `INFO` line counts the conditions that get no probe, with the reasons: `otherlode: left <n> branch sites in <n> classes without a probe: ...`. This is normal. [Sites that get no probe](methods-and-branches#sites-that-get-no-probe) explains each reason.

## A method a framework calls reads as uncalled

The agent can't see a framework calling your code by reflection. It knows the annotations of many frameworks and labels such methods `CALLED_FROM_OUTSIDE_SCOPE`. A method that never ran and has an annotation it doesn't know, such as one from an in-house dispatcher, reads `UNCALLED`. Add the annotation to [`callbackAnnotations`](configuration#callbackannotations) and restart.

If you did that and see this line, the agent hasn't found the annotation on any method yet:

```text
otherlode: callbackAnnotations names 1 annotation not yet seen on any method: com.acme.bus.Handels. A name is matched exactly; check the spelling if its classes have loaded.
```

Check the spelling, and that you named the annotation and not the class it is declared in. The line also names a correct annotation if no class that uses it has loaded yet.

## A Kotlin class has no line numbers

```text
otherlode: com.acme.shop.Totals is a Kotlin class with no line-number table; its probes carry no line numbers, and its inlined copies cannot be traced
```

An obfuscator or a build setting removed the debug information. The class is still counted. But without line numbers, its inline functions read as ordinary methods, and conditions copied in from another inline function read as the class's own, so either can show up wrongly as never hit. Keep the debug information in the build you run with the agent.

## The agent reports compiler output it has not read

```text
otherlode: 12 methods in 3 classes look like compiler output this agent has not read, and are reported as unread shapes rather than dead code (...). Scala 3 releases this agent has not read: 3.11.0. A newer agent may read them.
```

Your compiler is probably newer than the agent. The code is counted, but Otherlode makes no finding from the methods that the agent isn't sure about. Nothing in your code needs fixing. If the line ends as above, try a newer agent. Otherwise, ignore the [unread shapes](methods-and-branches#unread-shapes).

`otherlode: <class> was compiled by Scala <version>, which this agent has not read; ...` says the same about one class. [Compatibility](compatibility#compilers) lists the releases that the agent has read.

## The static baseline warns about a blind spot

```text
otherlode: com.acme.shop.web.OrderController registered dynamically but was not in the static baseline computed at startup for this process; the static scan cannot see classes a server or plugin loader finds at run time, such as a deployed WAR, so this deployment may have such a blind spot
```

The class loaded from somewhere that the scan can't read, such as a WAR that Tomcat deployed or a plugin folder. The class itself is counted as usual. But other classes in the same place will never be reported as never loaded, so don't take their absence from that list to mean that they are used. [What the scan covers](classes#what-the-scan-covers) lists the gaps.

A line that says `registered dynamically before the static baseline scan finished` means the same.

`otherlode: left <file> out of the static baseline: it could not be read` and `otherlode: could not scan classpath entry <entry> for the static baseline` mean that the scan missed a file. The [classes page](classes#lines-about-the-static-baseline) lists the rest of the scan's lines.

## Dependencies are missing

| Line | Meaning |
|---|---|
| `otherlode: could not read <path> for the dependency listing, skipping it` | That jar isn't reported, or its nested libraries aren't. Check that the file is a valid jar and can be read |
| `otherlode: the startup dependency listing failed; no dependencies will be reported` | The stack trace gives the cause. [Report it](#lines-that-point-to-a-bug-in-the-agent) if it isn't in your files |

Either way, this instance's [dependency](dependencies) findings are incomplete.

## HotSwap is refused

```text
otherlode: the class file of com.acme.shop.Cart differs from the one it was woven from, as after a recompile or a HotSwap; it cannot be woven again, so the JVM refuses the redefinition or retransformation, and the class keeps running with its probes
```

You edited a method while debugging, and your IDE says that the change failed. Restart the JVM to run the new code, or debug without the agent. See [HotSwap and IDE redefinition](compatibility#hotswap-and-ide-redefinition).

The line can give another reason, such as `the bytes for com.acme.shop.Cart arrive at class-file version 61, where it was woven at 52, and its probes' form cannot follow`, with the same result.

`otherlode: could not weave com.acme.shop.Cart again for a redefinition or retransformation; ...` means that the agent failed while another tool was changing the class. The end of the line says what happened: either the class `keeps running with its probes`, or it `stops counting`, and then its counts stay where they were until you restart.

## The JVM prints a CDS warning at startup

```text
OpenJDK 64-Bit Server VM warning: Sharing is only supported for boot loader classes because bootstrap classpath has been appended
```

The JVM prints this because of the agent, and it is harmless. See [the CDS warning](compatibility#the-cds-warning).

## An endpoint module is disabled

```text
otherlode: endpoint module spring-webmvc disabled itself: java.lang.NoSuchMethodError: ...
```

The module for one framework met something it couldn't handle and switched itself off until the JVM restarts. Your application, the other modules, and the counting of methods and branches carry on. **Treat that framework's endpoints as unknown.** Their counts have stopped, so Otherlode doesn't report them as never called. [Modules that switch themselves off](endpoints#modules-that-switch-themselves-off) has the details and the kinds of failure that the agent reports.

The text after `disabled itself:` is the reason:

1. **It names a missing class or method, or a hook that matches no method.** Your version of the framework is probably one that the agent doesn't support. Check it against the [supported versions](endpoints#supported-frameworks).
2. **It names a class loader that can't see `dev.otherlode.bootstrap`.** See [a class is skipped](#a-class-is-skipped).
3. **It says that requests can't be counted.** For Micronaut, the application runs on a [runtime that the agent doesn't cover](endpoints#micronaut). For servlets, the container may not support Servlet 4.0, or [a mapping isn't a standard one](endpoints#when-the-servlet-module-switches-off).
4. **It is `endpoint replay buffer overflow`.** Your application registered more than 4,096 endpoints before the agent was ready for them.
5. **Anything else**, such as the name of an exception, points to a bug. [Report it](#lines-that-point-to-a-bug-in-the-agent) with the framework's version.

To stop the warning, turn the module off with [`disabledEndpointModules`](configuration#disabledendpointmodules).

If a service has no endpoints and there is no such line, look for `otherlode: endpointsEnabled=false, no framework's endpoints will be instrumented` or `otherlode: disabledEndpointModules keeps these endpoint modules off:`, which mean that you turned them off. If neither is there, the framework may be [one with no module](endpoints#frameworks-with-no-module).

### Related lines

These say which class or step made a module switch off, before or after the `disabled itself` line. Read that line for the reason:

- `otherlode: endpoint module <name> failed to transform <class>`
- `otherlode: endpoint module <name> could not decide whether to match <class>, so it is switched off`
- `otherlode: endpoint module <name> could not weave its advice into <class> again for a redefinition or retransformation, so it is switched off`
- `otherlode: endpoint module <name> failed while declaring its routes`
- `otherlode: endpoint module <name> failed before a manifest was built`
- `otherlode: endpoint replay buffer is full (4096); dropping new endpoint records until a resolver is installed`

These have a meaning of their own:

| Line | Meaning |
|---|---|
| `otherlode: endpoint instrumentation failed for <class>, class will run without endpoint tracking` | The agent couldn't add endpoint counting to one class. The modules that needed the class switch off. If it is one of your JAX-RS resource classes, only that class's endpoints are missing |
| `otherlode: endpoint module <name> found 8192 endpoints at dispatch, its limit; it records no new ones, and the endpoints it holds keep counting` | The module found 8,192 endpoints from requests alone, and new ones are missing from now on. See [declared and discovered](endpoints#declared-and-discovered) |
| `otherlode: endpoint module <name> bound 8192 request keys at dispatch, its limit; a request with a new key still counts, and the agent resolves its endpoint again each time` | Nothing is lost, and there is nothing to fix |
| `otherlode: handler lambdas and method references will not be named on this JVM: <reason>` | Endpoints are counted, but one that is handled by a lambda doesn't show which method that is |
| `otherlode: jaxrs: <class>#<method> inherits conflicting JAX-RS annotations from more than one interface, using <interface>` | The agent picked one of two interfaces that disagree about the route. Remove the conflict |
| `otherlode: endpoint module discovery stopped early` | The agent couldn't load some modules, and reports each one as [disabled](endpoints#modules-that-switch-themselves-off). [Report it](#lines-that-point-to-a-bug-in-the-agent) |

### The agent runs but reports no endpoints

```text
otherlode: endpoint instrumentation failed to install, continuing without endpoint tracking
```

No endpoint is counted in this process, and methods and branches still are. The agent reports every endpoint module as disabled, so Otherlode claims no endpoint of the service as never called. [Report the line](#lines-that-point-to-a-bug-in-the-agent) with its stack trace.

## A count went backward

```text
otherlode: probe count went backward for com.acme.Foo#12 (was 40, now 3); reporting it as-is
```

On busy code this is expected. The agent [counts without a lock](overhead#what-a-probe-costs-per-call), so a paused thread can overwrite the additions of others. It never makes code that ran look as if it hadn't. The agent logs the line once per probe, and a similar one for an endpoint, which starts `endpoint hit count went backward`.

If the method hardly ever runs, [report the line](#lines-that-point-to-a-bug-in-the-agent).

## Lines that point to a bug in the agent

Your application isn't affected by these, but the agent's results may be. Report them to [support@otherlode.dev](mailto:support@otherlode.dev) with the full line, any stack trace, and your agent and JDK versions.

| Line | Meaning |
|---|---|
| `otherlode: flush failed outside its own send guards, will retry next flush` | A flush hit an unexpected error |
| `otherlode: no registered probe array for com.acme.Foo; its hits will not be counted (resolver installed: true)` | The class runs, and its hits aren't counted, so don't trust its zeros |
| `otherlode: endpoint resolver threw from <operation>: <exception>` | Recording an endpoint failed, so some requests may not be counted |
| `otherlode: the loaded-class sweep failed, will retry on a later flush` | The check for classes that loaded without passing through the agent failed |
