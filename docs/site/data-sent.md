---
title: What the agent sends
description: Everything that leaves your JVM, the parts to check before you allow it, what is never sent, and what happens when Otherlode or your collector is down.
order: 130
---

The agent sends names and numbers. The names describe your code: classes, methods, conditions, routes and libraries, all read from your class files, your jars and your framework's routing. The numbers say how often each one ran. It doesn't read the data your application handles, with one exception that is off by default, the [route bridge for OpenTelemetry](#endpoint-routes).

Everything goes to one address, the [`exportUrl`](configuration#exporturl) you set: either Otherlode's ingest at `https://ingest.otherlode.dev` or your own collector. With no `exportUrl`, the agent sends to `http://localhost:4319`. This page calls whichever you use the receiver. The agent opens no other connection and listens on no port.

## Check these before you allow it

Most of what the agent sends is as sensitive as your class names. These are the parts that can hold more:

| What is sent | When | What you can do |
|---|---|---|
| **String constants in conditions.** If your code compares input against a hard-coded password, the password is sent. See [condition text and string literals](#condition-text-and-string-literals) | Always | Send through a collector that [blanks string literals](/docs/collector/redaction) |
| **Numbers and characters in conditions**, such as the `4242` in `pin == 4242` | Always | Blanking doesn't cover these. Leave the class out with [`excludePackages`](configuration#includepackages-and-excludepackages) |
| **Values from request paths**, such as `/u/42/orders` | Only with `otelBridgeEnabled=true` | Leave the bridge off, which is the default. See [endpoint routes](#endpoint-routes) |
| **File paths of your jars and your SBOM**, which can name a user or a server | Always | The agent shortens your home folder to `~`. See [names and paths](#names-and-paths) |
| **Your application's SBOM**: its components, their versions and what depends on what | When your application ships one | No option turns it off. See [the SBOM report](#the-sbom-report) |
| **The service's name, namespace, version, instance ID and environment**, whatever you put in them | Always, for those that have a value | Set them yourself. See [service identity](configuration#service-identity) |

The agent has no redaction of its own. The collector is where [string literals are blanked](/docs/collector/redaction), so with an agent that posts straight to Otherlode they arrive as your code holds them. The collector blanks nothing else in this table.

## What the agent never sends

- The query string, headers, parameters or body of a request, or anything from a response.
- The path of a request, unless you turn on the [route bridge for OpenTelemetry](#endpoint-routes).
- The value of an argument, a field, a variable or a return. A probe adds one to a counter and reads nothing else.
- The message or stack trace of an exception your code throws.
- Your source code. File names, line numbers and conditions rebuilt from bytecode are sent, but the agent never opens a source file.
- Environment variables and system properties, apart from the ones that [name your service](configuration#service-identity), such as `OTEL_SERVICE_NAME` or `SPRING_APPLICATION_NAME`. Of `OTEL_RESOURCE_ATTRIBUTES`, only the service and environment attributes are sent.
- The host's name or address, or the name of the account running the JVM. A receiver sees the address a request comes from, as with any connection, and a [file path](#names-and-paths) or a string constant can hold any of these.

## Requests

Each request is a `POST` of a protobuf message to a path under `exportUrl`:

| Path | Payload | When it is sent |
|---|---|---|
| `/v1/otherlode/deltas` | [Delta batch](#delta-batch): the counts | Every flush, even when no count changed |
| `/v1/otherlode/manifest` | [Probe manifest](#probe-manifest): what the counts belong to | On a flush with something new to describe |
| `/v1/otherlode/class-listing` | [Class listing](#class-listing-chunk): the names of the classes on your classpath | Once per process, unless you set `classListingEnabled=false` |
| `/v1/otherlode/static-baseline` | [Static baseline](#static-baseline-chunk): a description of those classes | Once per process, only when you set `staticBaselineEnabled=true` |

It carries these headers:

| Header | Value |
|---|---|
| `Content-Type` | `application/x-protobuf` |
| `Authorization` | `Bearer <authToken>`, when you set `authToken` |
| `User-Agent` | The JDK's default, such as `Java-http-client/21.0.13.1`, which gives your Java version |
| `Host`, `Content-Length` | The receiver's address, and the size of the payload |
| `Connection` | `close`, only on a JVM without the `java.net.http` module |

Requests use HTTP/1.1. The agent goes through the JVM's proxy settings and trusts the JVM's truststore. It follows no redirect, so the payload and the token go only to the address you set. [`exportUrl`](configuration#exporturl) and [`authToken`](configuration#authtoken) cover how to set the token safely, the warning for a token sent over plain `http`, and the URLs the agent refuses.

Only a `202` answer counts as stored. The agent doesn't read the response body, but it does read an `Otherlode-Notice` header, which Otherlode uses to say that it isn't tracking the service or the environment. Each notice is logged as a `WARNING`, twice at least 30 seconds apart and then at most once an hour:

```text
otherlode: Otherlode stores this service's payloads but does not track the service, because the tenant's plan tracks no more services. See https://otherlode.dev/docs/server/scope#your-plan-tracks-a-fixed-number-of-services
otherlode: Otherlode stores this environment's payloads but does not track the environment, because the service already watches as many environments as its cap allows. See https://otherlode.dev/docs/server/scope#a-service-watches-at-most-10-environments
otherlode: Otherlode sent a notice this agent does not know: <notice>
```

## What is in each payload

### Resource attributes

Every payload says which process it came from:

| Field | Content |
|---|---|
| `service_name` | The [service name](configuration#service-identity) from your configuration, OpenTelemetry's settings or detection |
| `service_namespace`, `service_version`, `environment` | From your configuration or OpenTelemetry's settings, and empty when neither sets them. `environment` is `test` for a test run that names none |
| `service_instance_id` | A random UUID, unless you set `serviceInstanceId` |
| `run_id` | A random UUID, new each time the process starts |
| `test_run` | Whether `testRun` is on |
| `agent_version` | The agent's version, or empty when it is unknown |
| `flush_interval_seconds` | Your `flushIntervalSeconds` |
| `manifest_confirmed` | True once the receiver has stored a manifest of this run that describes at least one class |
| `fields_stripped` | Never set by the agent. A collector sets it on a payload it dropped a field from |

### Delta batch

The counts. Each entry is a set of ids and numbers, and only the manifest of the same run says what the ids mean.

| Field | Content |
|---|---|
| `deltas` | Each probe whose count changed: its ids (`class_id`, `probe_index`), its kind, `hits_total` and `first_seen_at` |
| `endpoint_deltas` | Each endpoint whose count changed: `endpoint_id`, `hits_total`, `first_seen_at` |
| `dependency_deltas` | Each dependency that loaded more classes: `dependency_id`, `loaded_classes_total`, `first_loaded_at` |
| `flush_complete` | True on the batch that closes a flush whose delta batches were all stored |
| `final_flush` | True on the last batch of a graceful shutdown |
| `payload_sequence`, `counts_pending_since`, `starting` | See [pending counts](#pending-counts) |

Totals count from the start of the process, so a batch that arrives twice or out of order does no harm. `first_seen_at` is the time of the flush that first saw the hit, so it can be up to one flush interval late.

When nothing has changed, the batch is empty. It still goes out, because it is how Otherlode knows that the instance is alive.

### Probe manifest

The manifest describes your code. The agent describes each class once, the first time it loads.

**Your classes and methods**

| Field | Content |
|---|---|
| `probes` | One per method, branch outcome, optional argument and static initialiser: its ids and kind; the class, method name, descriptor and line; parameter names and the generic signature; whether the method is inline, static, a lambda body or an extension function; the compiler construct that generated it, or the [unread shape](methods-and-branches#unread-shapes) it has; and the annotation or supertype through which [a framework may call it](call-graph#outside-callers) |
| `probes`, for a branch outcome | Also its index, its [`branch_key`](#branch-and-site-keys) and the class an inlined copy came from |
| `probes`, for an optional argument | Also the parameter's position and name, whether the method can be overridden, and the class of the method when it is another one |
| `probes[].branch_sites` | The method's conditions and switches: the [`site_key`](#branch-and-site-keys), the line, the [condition's text](#condition-text-and-string-literals), the outer branch it sits in, and each outcome with its case key or label, the lines it guards, and whether it is [routine](methods-and-branches#routine-outcomes) or an unread shape |
| `probes[].calls` | The method's [call edges](call-graph#what-a-call-edge-is): the class, method and descriptor it calls or creates, whether the call is virtual, the interface a lambda implements, how many values it captures, and the branch the call sits in |
| `probes[].referenced_classes`, `class_references` | Names of library classes that the method or class refers to |
| `class_locations` | Each class's superclass, interfaces, source file name and kind, and the source name of a class declared inside a method |

**Classes the agent can't count**

| Field | Content |
|---|---|
| `skipped_classes` | Class name, a [reason](#free-text) and the time |
| `failed_classes` | Name of a class that failed to load, and the time |
| `classes_failed_to_initialize` | Class name, `STATIC_INITIALIZER_THREW` or `VERIFIER_REJECTED`, and the time |
| `unreported_classes` | Name of a class the JVM never showed the agent, and the time |
| `nothing_to_probe_classes` | Name of a class with no method to count, and the library classes it refers to |
| `unplaced_verification_failures`, `verifier_rejections_watched` | How many verifier errors the agent couldn't match to a class, and whether it is watching for them |
| `class_listing_blind` | True once a class has loaded from somewhere [the class listing](classes#the-class-listing) didn't read |

**Endpoints**

| Field | Content |
|---|---|
| `endpoints` | The verb, the [route template](#endpoint-routes) in the agent's and the framework's spelling, whether that is a path, a regular expression or a servlet pattern, the framework's name, whether it was declared or discovered, and the handler's class, method and descriptor when known |
| `disabled_endpoint_modules` | The module's name, a kind, a [reason](#free-text) and the time |
| `framework_markers` | A marker that shows a framework with [no endpoint module](endpoints#frameworks-with-no-module), the names of the classes that matched it, and the time |

**Dependencies**

| Field | Content |
|---|---|
| `dependencies` | Each jar's group, artifact and version, how the agent worked them out, its [location](#names-and-paths), its number of classes, how it was discovered, whether it matches a component of the SBOM, and that component's `bom-ref` |
| `external_classes` | Which dependency provides each library class your code refers to, or that none does |
| `sbom` | [The SBOM report](#the-sbom-report), once per run |

**The state of the run**

| Field | Content |
|---|---|
| `references_recorded`, `dependencies_listed` | Whether references are recorded, and whether the dependencies found at startup have all been delivered |
| `payload_sequence`, `counts_pending_since`, `starting` | See [pending counts](#pending-counts) |

#### Condition text and string literals

The agent rebuilds each condition from bytecode, so that a finding can show you `if (discount > 0)` instead of a line number. The same goes for the labels of a `switch` or `when`.

The text is made of what your class file holds: names, operators, and constants that the condition uses. It never holds a value your program computed or received. For `if (System.getenv("ENABLE_LEGACY_DISCOUNT") != null)` the agent sends the variable's name and doesn't send what it is set to.

A constant in a condition is sent as it is, whatever it is:

- **A string** is marked as a string literal, so a collector can blank it. A constant that you declare elsewhere counts too: with `static final String MASTER = "s3cret"`, the condition `MASTER.equals(input)` is sent as `"s3cret".equals(input)`.
- **A number or a character** is part of the code text, and a collector doesn't blank it.
- **A `switch` on `String.hashCode()`** sends its case keys, which are the hash codes of strings that are often your literals. A collector clears those keys while blanking is on.

A string that no condition or case label uses isn't sent, such as the text of a log message. The exception is a path that your code registers as a [route](#endpoint-routes).

#### Branch and site keys

A `branch_key` identifies one outcome of a condition across builds and instances, and a `site_key` identifies the condition. Each is a digest of 32 hex characters.

String literals in the condition or the case label go into the digest. Someone who can read your payloads could therefore test a guess at a blanked literal against its key, which is why a collector that blanks literals [replaces the keys too](/docs/collector/redaction#replace-branch-and-site-keys). [Methods and branches](methods-and-branches#describing-an-outcome) explains what changes a key and when there is none.

#### Names and paths

Class, method, parameter and source file names and line numbers come from your class files. A class compiled without debug information has no line numbers, and has parameter names only if the compiler was told to keep them, as `javac -parameters` does.

A dependency's location is the path of its jar, such as `~/.m2/repository/org/x/x-1.0.jar`, or its entry inside your fat jar, such as `BOOT-INF/lib/x-1.0.jar`. The agent writes `~` for the JVM's `user.home` folder, including when a symbolic link leads there. Every other path is sent whole, so a jar under another user's home folder shows that user's name. So does one under your own if `user.home` is `/` or the root of a drive.

#### The SBOM report

The agent looks for a CycloneDX [SBOM that your application ships](dependencies#reading-your-applications-sbom), and sends:

- whether it was found, not found or unreadable, with a [reason](#free-text) if it was unreadable
- where it was found, as a file path or an entry in your jar
- each component's `bom-ref`, group, name, version and scope
- which `bom-ref` depends on which, and the `bom-ref` of your application

It sends no other field of the SBOM, such as hashes, licences or the `purl`. Build plugins often use the package URL as the `bom-ref`, though, and a `bom-ref` is sent as written, so a private repository's address in one is sent too.

#### Endpoint routes

An endpoint is a route template such as `GET /orders/{id}`, the pattern that your framework matched. Two requests for `/orders/42` and `/orders/43` add two to the same count, and neither number is sent. A route your framework registered is sent even if no request ever reaches it.

The [route bridge for OpenTelemetry](endpoints#route-bridge-for-opentelemetry) is the exception, and is off unless you set `otelBridgeEnabled=true`. It sends OpenTelemetry's `http.route` as it stands, and some instrumentation puts the real path there. For a Vert.x Web router mounted at `/u/:id/*`, for example, the agent sends `GET /u/42/orders`. It sends at most 8,192 such routes in a run.

#### Free text

A few entries carry a reason in words, for a person to read. None comes from an exception that your code threw.

- **A skipped, unreadable or unprobed class** gives the error from reading or weaving the class file, or a sentence from the agent.
- **A disabled endpoint module** gives the JVM's linkage error, the class name of any other exception, or a sentence from the agent. That sentence can name a setting, a framework method, or one of your servlets and its URL mapping.
- **An unreadable SBOM** gives the error from reading the file. It can hold the file's path and up to 64 characters of a value the agent couldn't accept.

### Class listing chunk

The class listing lets Otherlode tell a class you deleted from one that hasn't loaded yet. It holds the resource attributes and:

| Field | Content |
|---|---|
| `class_names` | The name of every class on the classpath under your `includePackages` |
| `include_rules` | Your `includePackages` and `excludePackages`, as the agent understood them |
| `listed_at`, `chunk_index`, `chunk_count` | When the listing was made, and which part of it this is |

The agent sends no listing when it can't read one of the jars or folders. See [the class listing](classes#the-class-listing).

### Static baseline chunk

The [static baseline](classes#never-loaded) describes the classes that the listing only names, whether they load or not. It is off by default. It holds the resource attributes and:

| Field | Content |
|---|---|
| `declared_classes` | Each class and its methods, described as in the manifest, conditions and string literals included. There are no ids or branch keys |
| `unreadable_classes` | Name of a class file the agent couldn't read, and a [reason](#free-text) |
| `unprobed_classes` | Name of a class with no method to count, a [reason](#free-text), and the library classes it refers to |
| `external_classes` | As in the manifest |
| `unprobed_references_recorded` | Whether the references of unprobed classes are included |
| `include_rules`, `scanned_at`, `chunk_index`, `chunk_count` | The rules used, when the scan ran, and which part of it this is |

## When payloads are sent

The agent flushes every `flushIntervalSeconds`, 60 by default. The first flush comes at a random point in the first interval, so that a fleet that starts together doesn't send together. Each flush sends a delta batch, and a manifest if there is something new to describe.

On a graceful exit the agent sends what is left within 28 seconds, which fits inside Kubernetes' default grace period of 30:

1. It flushes at once, for up to 5 seconds, while your application's own shutdown hooks run.
2. It waits for those hooks to finish, until 18 seconds in, so that the code they run is counted. It doesn't wait for a hook that hasn't started within 1 second.
3. It flushes a last time, with at least 10 seconds to do so.

If a flush is already stuck on a receiver that doesn't answer, the last flush can run out of time. If the agent can't read the list of shutdown hooks, it says why in the log at startup, and at exit it skips the wait. A test run (`testRun`) skips the first two steps.

`kill -9`, an out-of-memory kill and a crash send nothing. See [what a crash loses](#what-a-crash-loses).

### Pending counts

A zero only means something once the counts have arrived. Delta batches and manifests carry three fields that let Otherlode tell:

- **`starting`** is true until the application seems to have finished loading. That is when the run is at least one flush interval old, some of your classes have loaded, and no more have turned up for a whole interval. It becomes false after 10 intervals at the latest, and never goes back to true.
- **`counts_pending_since`** is the time since which some counts or manifest entries have been waiting because a send failed, or 0 when none are.
- **`payload_sequence`** numbers the run's delta batches and manifests, so that Otherlode knows which is the latest. A gap in the numbers means nothing.

A zero is not evidence that code is unused while the run's latest payload has `starting` true or a `counts_pending_since` other than 0, or before the run's first delta batch arrives. This still holds after the run has ended. A process that exits while it is still loading classes can stay `starting` for good, and so can a test JVM that ends within its first interval.

One gap remains. If the receiver goes down or starts refusing payloads, and the process then ends before another send gets through, the last payload that Otherlode holds doesn't say that anything is missing. The hits since the last flush that got through are lost, which can be the whole outage. A deploy during an outage does this to every instance it replaces. Code or an endpoint that ran only in that time can then read as never hit or never called.

### Chunk caps

The agent splits a large payload into several requests. Each stays under 8 MiB, under 90% of the number of elements that Otherlode's ingest accepts, and under its own cap on entries:

| Payload | Entries in one request | Elements in one request |
|---|---|---|
| Delta batch | 20,000 | 450,000 |
| Probe manifest | 5,000 | 90,000 |
| Static baseline | About 20,000 | 180,000 |
| Class listing | 20,000 | 90,000 |

An entry is roughly one thing described, such as a probe, a call edge or a condition part. An element is every message and every item of a repeated field in the encoded payload.

A class is never split, so a class with more entries than the cap gets a request of its own. A generated class can be so large that it breaks the byte or element limit alone:

- **In the manifest**, the class is sent as skipped, with the reason `too large to report: its manifest entries exceed the ingest limits`, and the agent logs a `WARNING` that names it. Otherlode counts the class as loaded and makes no claim about its methods. For a class with no method to count, only its references can be too large. If some of those were already sent, the `WARNING` says that its later references are not reported.
- **In the static baseline**, the whole baseline is dropped with a `WARNING` that names the class. Otherlode then makes no never-loaded claim from this run.

## When the receiver is down or refuses a payload

Your application carries on as normal, and no counts are lost while its process lives. Only a graceful exit can take longer, up to the 28 seconds described [above](#when-payloads-are-sent). The agent keeps no queue. It works each payload out again from its live counts at the next flush, so an outage uses no more memory however long it lasts.

### Retries inside one send

The agent tries each send up to 5 times when the connection fails or times out, or when the answer is a `5xx`, `408` or `429`. It waits 200 ms after the first failure and doubles the wait each time. Connecting and waiting for an answer each time out after 10 seconds.

If the answer has a `Retry-After` of 2 seconds or less, the agent waits that long instead. A longer one ends the send until the next flush.

Any other answer ends the send at once, including `401`, `403`, `404`, `413`, a redirect, and a `2xx` that isn't `202`.

### After a failed send

- **Delta batches and manifests** are built again at the next flush, for as long as the process runs. The two don't wait for each other, so one can get through while the other fails.
- **The static baseline and the class listing** continue from the chunk that failed, with one chunk and one attempt after each flush that gets through. A `400` or `422` means that the receiver refused the content, so the agent drops the rest for the life of the process and logs a `WARNING`.

A payload that was stored although the agent never saw the answer is sent again, which does no harm.

Each failed delta batch or manifest logs a `WARNING`. For the static baseline and the class listing, only the first failure does:

```text
otherlode: delta export failed, will retry next flush
otherlode: manifest export failed, will retry next flush
otherlode: failed to send <payload> chunk <n> of <count>; it and the chunks after it are sent again after a flush whose payloads are stored
```

When the static baseline or class listing gets through after a failure, the agent logs `otherlode: the <payload> was stored after a retry` at `INFO`. `<payload>` is `static baseline` or `class listing`.

### What a crash loses

A crash loses the hits since the last flush that got through, which is up to one interval, or the whole outage if the receiver was down. What the receiver already stored is safe.

One loss lasts longer. The agent forgets a class's description once the receiver confirms it, so if the receiver then loses that manifest, Otherlode can't name the class's counts until the instance restarts.

## Where the schema lives

The payloads are defined in one file, `src/main/proto/otherlode/v1/otherlode.proto` in the agent's repository, with a comment on every field. It is also published to the Buf Schema Registry as `buf.build/otherlode/otherlode`. Some of its fields are set only by the Otherlode agent for Go.
