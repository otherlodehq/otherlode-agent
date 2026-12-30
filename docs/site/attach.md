---
title: Attach the agent
description: Get the agent jar, choose the packages it watches, add it to a java command, Gradle, Maven, a Spring Boot jar or a container, and confirm that it runs.
order: 10
---

The agent is one jar that you add to your service's launch command with the JVM's `-javaagent` flag. You change no code, and you restart the service once. The agent can't attach to a JVM that is already running.

You need JDK 17 or later. [Compatibility](compatibility#jdks) has the exact versions.

## Get the agent jar

Download `otherlode-agent-<version>.jar` from any of these places. The jar is the same file in each:

- **Maven Central**, as `dev.otherlode:otherlode-agent`. The direct link is `https://repo1.maven.org/maven2/dev/otherlode/otherlode-agent/<version>/otherlode-agent-<version>.jar`.
- **The GitLab release**, at `https://gitlab.com/otherlodehq/otherlode-agent/-/releases`, with its `.asc` signature and a `SHA256SUMS` file.
- **The GitHub release**, at `https://github.com/otherlodehq/otherlode-agent/releases`, with the same three files. It can appear later than the other two.

Put the jar where the JVM can read it, such as `/opt/otherlode/`. Pass it only to `-javaagent`, and keep it off your application's classpath. It carries its own copies of the libraries it uses, so they can't clash with yours.

### Check a download

This step is optional. Put the jar, its `.asc` file and `SHA256SUMS` from the GitLab release in one folder. Check the checksums, import the Otherlode release key, then check the signature:

```bash
shasum -a 256 -c SHA256SUMS
curl -fsS https://keys.openpgp.org/vks/v1/by-fingerprint/6ADEE1CAE6B2E45E563BB72A7ECB167DB0FA59B3 | gpg --import
gpg --verify otherlode-agent-0.1.4.jar.asc otherlode-agent-0.1.4.jar
```

On Linux, `sha256sum -c SHA256SUMS` does the same as the first command. Each file should read `OK`.

A good signature prints `Good signature from "Otherlode Releases <releases@otherlode.dev>"` and the key's fingerprint, `6ADE E1CA E6B2 E45E 563B  B72A 7ECB 167D B0FA 59B3`. gpg also warns that the key is not certified with a trusted signature, which means only that you haven't marked the key as trusted in your own keyring.

## Choose includePackages

`includePackages` tells the agent which code to watch. It is the only option you must set, and the agent refuses to start without it. Give the package that your own code starts with, or several separated by a semicolon:

```text
includePackages=com.acme.shop;com.acme.billing
```

Include all the code that you could delete, which means your internal libraries too, even when they arrive as jars. If you own `com.acme.common`, add it. Leave out frameworks and other libraries: you can't act on what the agent finds in them, and they make it [cost more](overhead).

A prefix matches whole package names, so `com.acme` covers `com.acme.shop` but not `com.acmeinternal`. There are no wildcards: write `com.acme`, since `com.acme.*` and `com/acme` match nothing. To leave part of a package out, use [`excludePackages`](configuration#includepackages-and-excludepackages).

If you aren't sure what to write, start the agent without the option. It logs an error that names your main class and suggests a prefix, and your application runs as usual:

```text
otherlode: includePackages is not set, so the agent is disabled for this JVM and nothing will be instrumented or exported; set includePackages to your application's own package prefixes, ';'-separated; the main class is com.acme.shop.ShopApplication; includePackages=com.acme.shop covers its package, or name a broader prefix that also covers your shared libraries
```

The agent never applies the suggestion itself. It [makes none](configuration#an-empty-includepackages-disables-the-agent) when it can't find a main class of yours.

## Point the agent at Otherlode or a collector

Two options say where the counts go:

| Option | To send straight to Otherlode | To send through your collector |
|---|---|---|
| `exportUrl` | `https://ingest.otherlode.dev` | The collector's base URL |
| `authToken` | An [ingest key](/docs/server/connect#create-an-ingest-key) | The token that the collector checks, if you set one |

[Add a collector](/docs/collector/add) says when you need one. Without `exportUrl`, the agent sends to `http://localhost:4319`.

Set the token through the `OTHERLODE_AUTH_TOKEN` environment variable. In the `-javaagent` flag, any user on the host could read it with `ps`.

If the agent can't use the URL or the token, it logs an error and turns itself off. That happens with a URL that has a query string, for example, or a token that picked up an invisible character when you copied it from a web page. It also refuses to send a token to an `otherlode.dev` host over plain `http://`. [exportUrl](configuration#exporturl) and [authToken](configuration#authtoken) list every rule.

## Add the flag

After the jar's path, write `=` and then the options as `key=value` pairs separated by commas:

```bash
export OTHERLODE_AUTH_TOKEN=<your ingest key>
java \
	-javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev \
	-jar shop.jar
```

`-javaagent` must come before `-jar` or the main class, because the JVM passes everything after those to your application.

Set `serviceName` yourself. Without it the agent [looks for a name](configuration#service-name-detection), such as the jar's, and sends `unknown_service:java` when it finds none. Each new name, a misspelled one included, takes one of the services that [your plan tracks](/docs/server/scope#your-plan-tracks-a-fixed-number-of-services).

You can also set each option as a system property or an environment variable, such as `OTHERLODE_INCLUDE_PACKAGES`. If an option is set in more than one place, the flag wins, then the system property, then the environment variable. An option's value can't contain a comma in the flag, so set a value that needs one in either of the other ways. [Configuration options](configuration) lists every option with its names.

If your application runs from the module path (`java -p … -m …`) or in an image built with `jlink`, see [module path and linked images](compatibility#module-path-and-linked-images).

### Gradle

These examples are for a `build.gradle.kts` file. For a `build.gradle` file, see [Groovy](#groovy).

For a project that uses the `application` plugin, add the flag to `run`:

```kotlin
tasks.named<JavaExec>("run") {
	jvmArgs("-javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev")
}
```

To put the flag in the start scripts that `installDist` writes, set `applicationDefaultJvmArgs`:

```kotlin
application {
	applicationDefaultJvmArgs = listOf("-javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev")
}
```

This covers `run` as well, so you need only one of the two.

A Spring Boot project uses `bootRun` in place of `run`:

```kotlin
tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
	jvmArgs("-javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev")
}
```

#### Groovy

In a `build.gradle` file, the same three are:

```groovy
// The application plugin's run task
tasks.named('run') {
	jvmArgs '-javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev'
}

// The start scripts and run
application {
	applicationDefaultJvmArgs = ['-javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev']
}

// Spring Boot
tasks.named('bootRun') {
	jvmArgs '-javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev'
}
```

To attach the agent to your tests, see [the testkit](testkit).

### Maven

A Spring Boot project takes the flag on the command line:

```bash
mvn spring-boot:run -Dspring-boot.run.jvmArguments="-javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev"
```

In any other project, start your main class with the Exec plugin's `exec` goal:

```bash
mvn compile org.codehaus.mojo:exec-maven-plugin:3.8.0:exec -Dexec.executable=java \
	-Dexec.args="-javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev -cp %classpath com.acme.shop.ShopApplication"
```

In a project with several modules, install them once, then start the one that holds your main class with `-pl`. Without it, Maven runs the goal in the parent and in every library too:

```bash
mvn install -DskipTests
mvn -pl shop-api spring-boot:run -Dspring-boot.run.jvmArguments="-javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev"
```

Run `mvn install` again after you change another module. With the Exec plugin, leave `%classpath` as it is, since the plugin replaces it with your project's classpath. The plugin's `java` goal can't take the flag, because it runs your class inside Maven's own JVM.

### Spring Boot fat jar

Run the fat jar with the flag before `-jar`. The jar itself needs no change:

```bash
java -javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=serviceName=shop,includePackages=com.acme.shop,exportUrl=https://ingest.otherlode.dev -jar shop.jar
```

Take `includePackages` from your own code's package, and ignore the Spring Boot launcher that the jar's manifest names as its main class.

### Docker and Kubernetes

If you would rather not edit the image's start script, put the flag in `JAVA_TOOL_OPTIONS`, which every JVM reads when it starts:

```dockerfile
COPY otherlode-agent-0.1.4.jar /opt/otherlode/otherlode-agent.jar
ENV JAVA_TOOL_OPTIONS="-javaagent:/opt/otherlode/otherlode-agent.jar"
```

Then set the options as environment variables, which a deployment can change without rebuilding the image:

```yaml
env:
  - name: OTHERLODE_SERVICE_NAME
    value: shop
  - name: OTHERLODE_INCLUDE_PACKAGES
    value: com.acme.shop
  - name: OTHERLODE_EXPORT_URL
    value: https://ingest.otherlode.dev
  - name: OTHERLODE_AUTH_TOKEN
    valueFrom:
      secretKeyRef:
        name: otherlode
        key: token
```

The JVM prints `Picked up JAVA_TOOL_OPTIONS: ...` to stderr when it reads the variable.

Every JVM in the container reads it, so a health check that runs `java` starts the agent too. If that is a problem, put the flag on the entrypoint's command line instead. Don't do both. The copy in `JAVA_TOOL_OPTIONS` starts first, and the one on the command line is ignored along with its options, with this warning:

```text
otherlode: the agent is already running in this JVM; this second -javaagent is ignored
```

## Confirm the agent is running

Check the log first, then Otherlode.

**In the log**, every message from the agent starts with `otherlode:`. They go to stderr unless your application sends the JVM's `System.Logger` to its own logging, and an error shows as `SEVERE`. At startup, look for this line:

```text
INFO: otherlode: installing endpoint modules: javalin-6, javalin-7, jaxrs, jdk-httpserver, ktor-2, ktor-3, micronaut, micronaut-3, servlet, spring-webflux, spring-webmvc, vertx-web
```

It lists the web frameworks that the agent supports, whether or not you use them. If no line from the agent is there at all, the JVM never loaded it, most often because [`-javaagent` came after `-jar`](troubleshooting#no-line-from-the-agent). If one of these lines is there too, or in its place, the agent is off:

| Line | What it means |
|---|---|
| `otherlode: includePackages is not set, so the agent is disabled for this JVM ...` | There is no prefix the agent can use. See [Choose includePackages](#choose-includepackages) |
| `otherlode: ... exportUrl from ... is refused, so the agent is off for this JVM` | The agent can't use the URL, and the line starts with the reason. See [the export URL is refused](troubleshooting#the-export-url-is-refused) |
| `otherlode: authToken from ... holds a character outside visible ASCII (! to ~), so the agent is off for this JVM; ...` | The token holds a space or another character that isn't allowed. See [the auth token is refused](troubleshooting#the-auth-token-is-refused) |
| `otherlode: could not install the bootstrap holder; the agent is disabled for this JVM` | The agent couldn't write a small file to `java.io.tmpdir`, for example on a read-only or full filesystem. See [the agent could not install its helper jar](troubleshooting#the-agent-could-not-install-its-helper-jar) |
| `otherlode: agent failed to start and is disabled for this JVM` | Something else went wrong, and a stack trace follows. It can come after the `installing endpoint modules` line. See [another startup failure](troubleshooting#another-startup-failure) |
| `otherlode: disabled by configuration, nothing will be instrumented or exported` | `enabled` is `false`. See [Turn the agent off](#turn-the-agent-off) |

A minute or two later the agent may log `otherlode: no loaded class matches includePackages=...`. It is running, but the packages you gave aren't your application's. See [no loaded class matches](troubleshooting#no-loaded-class-matches-includepackages).

A line that starts `otherlode: ignoring unknown agent option` means that you misspelled an option's name. The agent runs without that option, and the line lists the names that exist.

The JVM also prints a [warning about class sharing](compatibility#the-cds-warning), which is harmless.

**In Otherlode**, the service appears under its `serviceName` within one flush interval, which is 60 seconds by default. It appears even if nothing has called your application, because the agent sends a batch on every flush. To see it sooner while you test, add `flushIntervalSeconds=1`. [Confirm the service appears](/docs/server/connect#confirm-the-service-appears) says where to look.

If a send fails, the agent logs a warning with the cause under it, and tries again on the next flush:

```text
otherlode: delta export failed, will retry next flush
```

A cause such as `unexpected status 401 from https://ingest.otherlode.dev/v1/otherlode/deltas: unauthorized` means that the ingest key or the collector's token is missing or wrong. [Troubleshooting](troubleshooting#nothing-reaches-otherlode-or-the-collector) goes through the other causes.

## Upgrade the agent

A JVM keeps the agent it started with, so an upgrade needs a restart. Your service keeps its name and its history in Otherlode.

1. Read what changed in [the changelog](https://github.com/otherlodehq/otherlode-agent/blob/master/CHANGELOG.md).
2. If you run a collector, [upgrade it first](/docs/collector/deploy#upgrade-the-collector). One that is older than the agent can drop fields, and Otherlode then makes no claim from that agent's run.
3. [Download the new jar](#get-the-agent-jar), put it beside the old one, and point your `-javaagent` flag at it. Don't overwrite a jar that a running JVM is using, since that can crash it.
4. If you use the [testkit](testkit), give it the same version.
5. Restart the service, then [confirm the agent is running](#confirm-the-agent-is-running).

To go back to the old release, point the flag at its jar and restart.

## Turn the agent off

To switch off an agent that an image or a script already attaches, set `OTHERLODE_ENABLED` to `false` and restart:

```bash
OTHERLODE_ENABLED=false java -javaagent:/opt/otherlode/otherlode-agent-0.1.4.jar=includePackages=com.acme.shop -jar shop.jar
```

The agent then instruments nothing, sends nothing and logs one line at `INFO`:

```text
otherlode: disabled by configuration, nothing will be instrumented or exported
```

The variable has no effect if the `-javaagent` flag or the `otherlode.enabled` system property sets `enabled` too, since both win over it.

## Next steps

- [Configuration options](configuration) lists every option, such as the environment and version to report.
- [What the agent sends](data-sent) lists the data that leaves the process.
- [Runtime overhead](overhead) has the measured costs.
