---
title: Configuration options
description: Every agent option with its default, the values it takes and its system property and environment variable, and how the agent names your service.
order: 20
---

The agent has 20 options, and [`includePackages`](#includepackages-and-excludepackages) is the only one you must set. It reads them once, when the JVM starts, so a change needs a restart.

## Options at a glance

| Option | Default | Accepted values | What it does |
|---|---|---|---|
| [`includePackages`](#includepackages-and-excludepackages) | None, required | Package or class prefixes, separated by `;` | The code to watch |
| [`excludePackages`](#includepackages-and-excludepackages) | None | Package or class prefixes, separated by `;` | Code to leave out of `includePackages` |
| [`exportUrl`](#exporturl) | `http://localhost:4319` | An `http` or `https` URL | Where to send: Otherlode or your collector |
| [`authToken`](#authtoken) | None | Visible ASCII characters, `!` to `~` | The ingest key, or the collector's token |
| [`serviceName`](#service-identity) | Taken from OpenTelemetry's settings, then [detected](#service-name-detection), then `unknown_service:java` | Text up to 1024 bytes, except `.` and `..` | The service's name |
| [`serviceNamespace`](#service-identity) | Taken from OpenTelemetry's settings, else none | Text up to 1024 bytes, except `.` and `..` | The group the service belongs to |
| [`serviceVersion`](#service-identity) | Taken from OpenTelemetry's settings, else none | Text up to 1024 bytes | The version that is running |
| [`environment`](#service-identity) | Taken from OpenTelemetry's settings, else `test` when `testRun` is on, else none | Text up to 1024 bytes | The environment, such as `production` |
| [`serviceInstanceId`](#service-identity) | A random UUID for each process | Text up to 1024 bytes | The ID of this process |
| [`flushIntervalSeconds`](#flushintervalseconds) | `60` | A whole number from `1` to `86400` | How often to send |
| `enabled` | `true` | `true` or `false` | `false` [turns the agent off](attach#turn-the-agent-off) |
| `endpointsEnabled` | `true` | `true` or `false` | `false` turns off all [endpoint](endpoints) counting. Every endpoint module is then reported as `CONFIGURED_OFF` |
| [`disabledEndpointModules`](#disabledendpointmodules) | None | Module names, separated by `;` | Turns off single endpoint modules |
| `otelBridgeEnabled` | `false` | `true` or `false` | Also counts the routes that OpenTelemetry's agent finds. It needs `endpointsEnabled`. See [route bridge for OpenTelemetry](endpoints#route-bridge-for-opentelemetry) |
| [`callbackAnnotations`](#callbackannotations) | None | Annotation type names, separated by `;` | Marks methods that a framework calls |
| `classListingEnabled` | `true` | `true` or `false` | Sends the names of the classes in your build. Without it, Otherlode can't tell a class you removed from one that hasn't loaded yet. See [the class listing](classes#the-class-listing) |
| `staticBaselineEnabled` | `false` | `true` or `false` | Scans the classpath once to find [classes that never load](classes#never-loaded). It costs [CPU at startup](overhead#opt-in-costs) |
| [`sbomPath`](#sbompath) | None | The path of a CycloneDX JSON file | Where your application's SBOM is, when it isn't in the jar |
| [`trimNativeHeapIntervalMinutes`](#trimnativeheapintervalminutes) | `60` | A whole number from `0` to `1440` | How often to return unused native memory. `0` turns it off |
| `testRun` | `false` | `true` or `false` | Marks this process as a [test run](test-runs), which Otherlode keeps out of its findings about production |

### When a value is invalid

No invalid value stops your application, but three stop the agent. It logs an error, instruments nothing and sends nothing until you restart the JVM with the value fixed:

- [no usable `includePackages`](#an-empty-includepackages-disables-the-agent)
- an [`exportUrl`](#exporturl) that the agent can't use
- an [`authToken`](#authtoken) with a character that isn't allowed

For any other option, the agent logs a warning and carries on without the value. A number or a boolean falls back to its default. Only `true` and `false` count as booleans, in any letter case, so `yes` or `1` gives you the default, whatever that is:

```text
otherlode: staticBaselineEnabled must be 'true' or 'false', ignoring 'yes' and using the default of false
```

[An option is ignored](troubleshooting#an-option-is-ignored) lists every warning.

## Where a value comes from

You can set each option in three places. The agent takes the first that has a value:

1. The argument string, which is the text after `=` in the `-javaagent` flag.
2. The system property, set with `-D` on the `java` command line or in `JAVA_TOOL_OPTIONS`.
3. The environment variable.

So an environment variable can't override an option that the command line already sets. A blank value counts as unset: `authToken=` in the argument string doesn't hide the environment variable. The agent trims the spaces around a value.

If none of the three has a value, the agent uses the default. `serviceName`, `serviceNamespace`, `serviceVersion` and `environment` try [OpenTelemetry's settings](#opentelemetrys-settings) first.

A property that your application sets with `System.setProperty` comes too late to have an effect.

### The argument string

The argument string is a list of `key=value` pairs separated by commas:

```text
-javaagent:/path/to/otherlode-agent-<version>.jar=serviceName=my-service,includePackages=com.acme.shop
```

- **A value can't contain a comma**, and quoting doesn't help. Set such a value with the system property or the environment variable.
- **Option names are case-sensitive.** The agent ignores a name it doesn't know, with a warning.
- **If an option appears twice, the last one wins.**

### Names

The system property and environment variable follow from the option's name:

| Option | System property | Environment variable |
|---|---|---|
| `includePackages` | `otherlode.include.packages` | `OTHERLODE_INCLUDE_PACKAGES` |
| `excludePackages` | `otherlode.exclude.packages` | `OTHERLODE_EXCLUDE_PACKAGES` |
| `exportUrl` | `otherlode.export.url` | `OTHERLODE_EXPORT_URL` |
| `authToken` | `otherlode.auth.token` | `OTHERLODE_AUTH_TOKEN` |
| `serviceName` | `otherlode.service.name` | `OTHERLODE_SERVICE_NAME` |
| `serviceNamespace` | `otherlode.service.namespace` | `OTHERLODE_SERVICE_NAMESPACE` |
| `serviceVersion` | `otherlode.service.version` | `OTHERLODE_SERVICE_VERSION` |
| `environment` | `otherlode.environment` | `OTHERLODE_ENVIRONMENT` |
| `serviceInstanceId` | `otherlode.service.instance.id` | `OTHERLODE_SERVICE_INSTANCE_ID` |
| `flushIntervalSeconds` | `otherlode.flush.interval.seconds` | `OTHERLODE_FLUSH_INTERVAL_SECONDS` |
| `enabled` | `otherlode.enabled` | `OTHERLODE_ENABLED` |
| `endpointsEnabled` | `otherlode.endpoints.enabled` | `OTHERLODE_ENDPOINTS_ENABLED` |
| `disabledEndpointModules` | `otherlode.disabled.endpoint.modules` | `OTHERLODE_DISABLED_ENDPOINT_MODULES` |
| `otelBridgeEnabled` | `otherlode.otel.bridge.enabled` | `OTHERLODE_OTEL_BRIDGE_ENABLED` |
| `callbackAnnotations` | `otherlode.callback.annotations` | `OTHERLODE_CALLBACK_ANNOTATIONS` |
| `classListingEnabled` | `otherlode.class.listing.enabled` | `OTHERLODE_CLASS_LISTING_ENABLED` |
| `staticBaselineEnabled` | `otherlode.static.baseline.enabled` | `OTHERLODE_STATIC_BASELINE_ENABLED` |
| `sbomPath` | `otherlode.sbom.path` | `OTHERLODE_SBOM_PATH` |
| `trimNativeHeapIntervalMinutes` | `otherlode.trim.native.heap.interval.minutes` | `OTHERLODE_TRIM_NATIVE_HEAP_INTERVAL_MINUTES` |
| `testRun` | `otherlode.test.run` | `OTHERLODE_TEST_RUN` |

The agent warns about a property that starts with `otherlode.` or a variable that starts with `OTHERLODE_` when it names no option, so a typo shows up in the log. It leaves alone the names that belong to Otherlode's other tools: `OTHERLODE_READ_KEY`, `OTHERLODE_COLLECTOR_…`, `OTHERLODE_SERVER_…`, `OTHERLODE_TESTKIT_…` and `otherlode.testkit.…`.

## includePackages and excludePackages

`includePackages` lists the code to watch, and `excludePackages` takes parts of it out again. If both match a class, the exclusion wins. [Choose includePackages](attach#choose-includepackages) helps you decide what to list.

```text
includePackages=com.acme.shop;com.acme.billing,excludePackages=com.acme.shop.generated
```

Each entry is the start of a class name, up to a whole package or class. `com.acme` matches `com.acme.Order`, `com.acme.shop.Order` and `com.acme.Order$Line`, and doesn't match `com.acmeinternal.Order`. Case matters. A trailing dot makes no difference.

There are no wildcards. The agent drops an entry that contains `*` or `/`, and logs a warning that suggests a spelling, which it doesn't apply:

```text
otherlode: 'com.acme.*' matches no class and is ignored: write a dotted package prefix with no wildcard, such as 'com.acme'
```

[Endpoint modules](endpoints) ignore both options, so requests are counted whichever packages you list. The agent never watches its own package, `dev.otherlode`.

### An empty includePackages disables the agent

The agent refuses to start when it has no prefix to use. That is the case when the option isn't set, when it is blank or only `;` (as with an unset variable in `includePackages=${APP_PACKAGES}`), when you set only `excludePackages`, and when every entry was dropped as a wildcard or a path.

The error starts with `otherlode: includePackages is not set, so the agent is disabled for this JVM`. It goes on to name your main class and suggest a prefix, unless the main class is in the default package, belongs to a launcher (`org.springframework.boot.loader`, `io.ktor.server` or `org.apache.catalina`), or can't be found from the launch command.

## exportUrl

Set `exportUrl` to `https://ingest.otherlode.dev` to send straight to Otherlode, or to your collector's base URL. The agent adds [its own paths](data-sent#requests) to it, so `https://gateway.example.com/otherlode` receives requests at `https://gateway.example.com/otherlode/v1/otherlode/deltas`, for example. A trailing `/` makes no difference.

The agent [turns itself off](#when-a-value-is-invalid) when `exportUrl` is one of these. It doesn't fall back to the default:

- not an absolute `http` or `https` URL with a host, such as `collector:4319` or `/v1/otherlode`
- a URL with a query string or a fragment
- a URL with a user name or password, or any other `@` after the scheme. Use [`authToken`](#authtoken) for the token
- a URL whose host has an underscore, such as `http://my_collector:4319`. Use a network alias or an IP address
- an `http://` URL to `otherlode.dev` or a host under it, when `authToken` is set. Use `https://`

[The export URL is refused](troubleshooting#the-export-url-is-refused) has the error for each.

The agent connects through the JVM's proxy settings, such as `-Dhttps.proxyHost` and `-Dhttps.proxyPort`, and trusts the certificates in the JVM's truststore. For JVMs with no route to the internet, [add a collector](/docs/collector/add).

## authToken

With `authToken` set, every request carries `Authorization: Bearer <token>`. Use an ingest key when you send straight to Otherlode, and the token that your collector checks when you send through one.

Set it through `OTHERLODE_AUTH_TOKEN`. The argument string and a `-D` flag both show up on the process's command line, which any user on the host can read with `ps`.

The token can hold only the visible ASCII characters `!` to `~`. A space inside it, or an invisible character that came along when you copied it from a web page or a document, [turns the agent off](#when-a-value-is-invalid). The error says where the token came from and never shows it:

```text
otherlode: authToken from the environment variable OTHERLODE_AUTH_TOKEN holds a character outside visible ASCII (! to ~), so the agent is off for this JVM; set a token of visible ASCII characters only
```

The agent also logs a warning at startup when the token might go somewhere you didn't intend:

- **Unencrypted.** `exportUrl` is an `http://` URL, and its host isn't `localhost`, `[::1]` or an address from `127.0.0.0` to `127.255.255.255`. The agent still sends the token. It judges the host as you wrote it, so a name that resolves to `127.0.0.1` gets the warning too.

  ```text
  otherlode: exportUrl uses plain http, so the auth token is sent unencrypted
  ```

- **To the default address.** You set a token and no `exportUrl`.

  ```text
  otherlode: authToken is set but exportUrl is not, so the token goes to the default http://localhost:4319
  ```

## Service identity

These values say what is running. Otherlode identifies a service by its namespace and name together. [Scope and environments](/docs/server/scope) explains how it uses the environment.

| Value | Where it comes from, first match wins |
|---|---|
| Name | `serviceName`, [OpenTelemetry's settings](#opentelemetrys-settings), [detection](#service-name-detection), `unknown_service:java` |
| Namespace | `serviceNamespace`, OpenTelemetry's settings, none |
| Version | `serviceVersion`, OpenTelemetry's settings, none |
| Environment | `environment`, OpenTelemetry's settings, `test` when `testRun` is on, none |
| Instance ID | `serviceInstanceId`, a random UUID |

A value can be up to 1024 bytes long in UTF-8, and can't contain a NUL character. A name or namespace can't be `.` or `..`. The agent skips a value that breaks one of these rules, logs a warning that names its source, and tries the next source.

You rarely need `serviceInstanceId`. If you do set it, use a value that no two running processes share, such as a pod name, because Otherlode counts instances by it. The agent doesn't read OpenTelemetry's `service.instance.id`. A restart under the same ID still counts as a new run.

### OpenTelemetry's settings

If the service is already named for OpenTelemetry, the agent uses the same names. To use a different one in Otherlode, set the Otherlode option.

| Value | Read from |
|---|---|
| Name | `OTEL_SERVICE_NAME`, then the `service.name` resource attribute |
| Namespace | The `service.namespace` resource attribute |
| Version | The `service.version` resource attribute |
| Environment | The `deployment.environment.name` resource attribute, then `deployment.environment` |

Resource attributes come from `OTEL_RESOURCE_ATTRIBUTES`, a list of `key=value` pairs:

```text
OTEL_RESOURCE_ATTRIBUTES=service.namespace=shop,service.version=2.4.1,deployment.environment.name=staging
```

- **The system properties win.** `otel.service.name` and `otel.resource.attributes` each replace the whole of the matching variable, so attributes from the two places don't mix.
- **One bad pair discards the list.** If any pair has no `=` or no key, the agent ignores all the attributes and logs a warning. A pair with an empty value is only skipped.
- **Values are percent-decoded**, so write `%2C` for a comma. The agent doesn't decode `OTEL_SERVICE_NAME`.
- **If a key appears twice, the last one wins.**

On Kubernetes, the OpenTelemetry Operator can set `OTEL_RESOURCE_ATTRIBUTES` in your pods, and the agent then takes `service.namespace` from it. Set `OTHERLODE_SERVICE_NAMESPACE` to override it. The agent never works out a namespace from the pod itself.

### Service-name detection

If neither `serviceName` nor OpenTelemetry's settings name the service, the agent looks for a name in this order:

1. **The Spring Boot application name**, `spring.application.name`:
   1. a `--spring.application.name=` argument
   2. the system property
   3. the `SPRING_APPLICATION_NAME` environment variable
   4. `application.properties`, `application.yml` or `application.yaml` in the working directory
   5. `application.properties`, `application.yml`, `application.yaml`, `bootstrap.properties`, `bootstrap.yml` or `bootstrap.yaml` on the classpath
2. **The `Implementation-Title`** in the manifest of the jar you started with `-jar`.
3. **That jar's file name**, without its extension.

If nothing matches, as when you start with `java -cp` or `java -m` an application that isn't Spring Boot, the name is `unknown_service:java`.

The agent doesn't look for a Spring name inside nested jars or jars that a manifest's `Class-Path` names. It reads only simple YAML, with `spring:`, `application:` and `name:` nested on lines of their own. A dotted key such as `spring.application.name:`, a flow mapping, a block scalar, an anchor or an alias isn't recognised. If your name is written that way, set `serviceName`.

## flushIntervalSeconds

The time between sends. The first comes at a random point within the first interval.

Otherlode doesn't use a new process's zero counts as evidence until at least one interval has passed and its classes have stopped loading, so a longer interval also delays findings. After 10 intervals it stops waiting. See [pending counts](data-sent#pending-counts).

A value such as `30s` or `0.5` isn't a whole number, so it gives a warning and the default.

## trimNativeHeapIntervalMinutes

The time between native heap trims, which hand memory that glibc holds unused back to the operating system. [Memory over days](overhead#memory-over-days) says why the agent does this. The first trim comes one interval after startup.

The agent trims only on Linux with glibc, and leaves it to the JVM if you already set `-XX:TrimNativeHeapInterval` above `0`. If a trim fails, the agent doesn't try again in that process. On Linux, when it can't trim or leaves it to the JVM, it logs a line that starts `otherlode: native heap trim is off for this JVM, because` and gives the reason.

## disabledEndpointModules

Turns off the [endpoint modules](endpoints#supported-frameworks) you name and leaves the others on:

```text
disabledEndpointModules=jaxrs;ktor-2
```

The names are `javalin-6`, `javalin-7`, `jaxrs`, `jdk-httpserver`, `ktor-2`, `ktor-3`, `micronaut`, `micronaut-3`, `servlet`, `spring-webflux`, `spring-webmvc`, `vertx-web` and `otel`, which is the route bridge.

The agent logs one line at `INFO` that starts `otherlode: disabledEndpointModules keeps these endpoint modules off:`. It reports each of them to Otherlode as `CONFIGURED_OFF`, so that missing endpoints aren't mistaken for unused ones. `otel` is reported only when `otelBridgeEnabled` is on.

## callbackAnnotations

When a framework finds your methods by their annotations and calls them, the agent sees no caller. For the frameworks it knows, it labels such a method `CALLED_FROM_OUTSIDE_SCOPE` instead of `UNCALLED`. If yours isn't on [the built-in list](call-graph#which-annotations-count), such as an in-house event bus, name its annotations here:

```text
callbackAnnotations=com.acme.bus.Handles;com.acme.jobs.OnJob
```

The label changes no count, and applies only to a method that never ran and has no caller in your code. [Outside callers](call-graph#outside-callers) explains it.

- **Give the full name of each annotation**, with its package and no wildcard. For a nested annotation, write `com.acme.Bus.Handler`. The `$` form works too, but a shell or a Dockerfile can read `$Handler` as a variable.
- **The annotation counts on a method**, on a method it overrides, or on another annotation that the method carries. On a parameter or a class it does nothing.
- **It must be in the class file**, so an annotation with `SOURCE` retention can't work. Java's default retention does.
- **For a repeatable annotation**, name the annotation itself and not its container.

To mark methods that your own code calls by reflection, declare an annotation for the purpose and name it here.

The agent warns about an entry that can't be an annotation's name. It can't tell at startup whether a well-formed name exists, so it checks once, five minutes or more after startup, or at shutdown if that comes first:

```text
otherlode: callbackAnnotations names 1 annotation not yet seen on any method: com.acme.bus.Handels. A name is matched exactly; check the spelling if its classes have loaded.
```

A correct name appears there too if no class that uses it has loaded yet.

## sbomPath

Names your application's CycloneDX JSON file, for an application that ships its SBOM outside its jar. With the option set, the agent looks nowhere else. Without it, the agent [looks in your application's jar](dependencies#reading-your-applications-sbom).

```text
sbomPath=/opt/shop/bom.cdx.json
```

A relative path starts at the JVM's working directory. If the agent can't read the file, it still starts. It reports the SBOM as unreadable and logs `otherlode: the SBOM at <path> is unreadable: <reason>`.

## Other settings the agent reads

If your JVM sets the system property `net.bytebuddy.naming` to `fixed` or `caller`, the agent treats a class whose name ends in `$ByteBuddy` as one that ByteBuddy generated, and leaves it alone. See [classes the agent leaves out](classes#classes-the-agent-leaves-out).

The [testkit](testkit-api#system-properties) has settings of its own.
