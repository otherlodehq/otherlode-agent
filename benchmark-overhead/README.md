# Runtime overhead benchmark

This benchmark measures what the agent costs a real service. It runs `spring-petclinic-rest` on
Postgres under load from k6, with and without the agent, and compares latency, throughput, CPU,
memory and startup time. It can run the OpenTelemetry Java agent beside it.

It is a standalone Gradle build, outside the root build and its `check`, and it needs Docker.

- [Latest numbers](#latest-numbers)
- [Run it locally](#run-it-locally)
- [Run it in CI](#run-it-in-ci)
- [Results](#results)
- [What makes a run invalid](#what-makes-a-run-invalid)
- [How a run works](#how-a-run-works)
- [What it measures](#what-it-measures)
- [Startup only](#startup-only)
- [Open-loop load](#open-loop-load)
- [Against the OpenTelemetry Java agent](#against-the-opentelemetry-java-agent)
- [Profiling startup and heap by hand](#profiling-startup-and-heap-by-hand)

## Latest numbers

These are from workflow run 43093569832 on 2026-11-11, with the agent at `ab8be2c8`, on GitHub's
`ubuntu-latest` (4 vCPU). PetClinic ran on one pinned core with four k6 users. Each variant ran six
times, every run was valid, all 36 warmups were judged steady, and no class was skipped.

The table gives medians, the agent against no agent. "noise" marks a change that lies inside the
spread of the runs without the agent. The headline ran on an AMD EPYC 7763 and the ceiling on an
AMD EPYC 9V74, so don't compare one column with the other.

| | headline (`org.springframework.samples.petclinic`) | ceiling (`org.springframework`) |
|---|---|---|
| probes | 1,491 | 101,459 |
| throughput | -0.1% (noise) | -3.9% |
| CPU per request | +0.2% (noise) | +4.3% |
| p95 / p99 latency | 0.0% / +0.1% (noise) | +4.1% / +5.8% |
| GC pause per 1000 requests | +5.2% | +27.1% |
| RSS | +83 MiB (+8.1%) | +300 MiB (+29.3%) |
| minimum heap used | +10 MiB | +90 MiB |
| metaspace | +22 MiB | +27 MiB |
| startup | 19.7 s to 24.5 s (+24.4%) | 18.2 s to 48.6 s (+168%) |

The headline's startup row comes from the startup-only job of the same workflow run, on an AMD EPYC
7763 with PetClinic on one pinned core. Each variant ran 21 times, and steal was 0. These are medians
with the interquartile range:

| | `none` | `agent` | `agent-baseline` |
|---|---|---|---|
| time to first 200 | 19.7 s (19.5 to 20.1) | 24.5 s (24.2 to 25.2), +24.4% | 25.4 s (25.1 to 26.0), +29.0% |
| startup CPU | 19.3 s (19.1 to 19.8) | 24.1 s (23.8 to 24.8), +24.9% | 25.0 s (24.7 to 25.6), +29.4% |

The target is a headline time to first 200 within 25% of `none` on this runner. Nothing fails when it
is missed, and the ceiling has no target. Startup on one core is where the agent's work shows most,
since class loading, the JIT and the agent share the core.

## Run it locally

Build the agent, clone the collector, and pass both to the benchmark. Fill in the version that
`shadowJar` built:

```bash
./gradlew shadowJar
git clone https://github.com/otherlodehq/otherlode-collector /path/to/otherlode-collector
./gradlew -p benchmark-overhead test \
  -PagentJar=$PWD/build/libs/otherlode-agent-<version>.jar \
  -PcollectorDir=/path/to/otherlode-collector \
  -Pconfig=headline
```

Give both paths absolute, as above, or relative to `benchmark-overhead/`. A path relative to the
repository root doesn't work, because `-p` changes the directory that Gradle starts from.

The first run builds the PetClinic image, which takes a clone and a Maven build. Later runs use
Docker's layer cache. PetClinic is pinned to commit `afc8fc1d3b8ec8de69414482b3bd70a1da78cb95`.

Without `-PagentJar` and `-PcollectorDir`, `test` runs only the harness's own unit tests. With just
one of them, the build stops with a message.

| Property | Default | Meaning |
|---|---|---|
| `-PagentJar` | required | The shaded agent jar from the root `shadowJar`. |
| `-PcollectorDir` | required | A local clone of `otherlode-collector`. The harness builds its `Dockerfile` with `docker build` and BuildKit. |
| `-Pconfig` | `headline` | `headline` or `ceiling`. |
| `-Prepeats` | `6` | Runs per variant. A multiple of three gives each variant each position equally often. |
| `-PwarmupSeconds` | `600` | The cap on the warmup load before the measured window. |
| `-PwarmupSliceSeconds` | `30` | Length of each warmup slice. |
| `-PwarmupMinSeconds` | `90` | The least warmup before steadiness may end it. |
| `-PwarmupSteadyDrift` | `0.03` | How far a slice's throughput may differ from the slice before it, as a fraction, and still count as steady. |
| `-PwindowSeconds` | `180` | Length of the measured window. |
| `-PstartupOnly` | `false` | `true` measures startup alone. See "Startup only". |
| `-Pvariants` | `none,agent,agent-baseline` | Comma-separated variants to run, in rotation order. Ids are `none`, `agent`, `agent-baseline` and `otel`. The harness refuses unknown or repeated ids, and `none` must be in the list. |
| `-PotelAgentJar` | none | The OpenTelemetry Java agent jar. Required when `-Pvariants` lists `otel`. When set, every variant's container gets it. |
| `-Pload` | `closed` | `closed` or `open`. See "Open-loop load". |
| `-PiterationRate` | calibrated | With `-Pload=open`, the arrival rate in iterations per second. Refused with `-Pload=closed`. |
| `-PopenRateFraction` | `0.25` | With a calibrated open-loop rate, the share of `none`'s steady closed-loop iteration rate to run at. Above 0 and at most 1. |

### Configs and variants

A config sets how much code the agent watches. One invocation runs one config:

| Config | `includePackages` | What it stands for |
|---|---|---|
| `headline` | `org.springframework.samples.petclinic` | Your own code only, as the docs advise |
| `ceiling` | `org.springframework` | All of Spring too, to show what including a framework costs |

A variant is one way to start PetClinic:

| Variant | What runs |
|---|---|
| `none` | No agent |
| `agent` | The Otherlode agent with its default options |
| `agent-baseline` | The Otherlode agent with `staticBaselineEnabled=true` |
| `otel` | The OpenTelemetry Java agent. It runs only when `-Pvariants` lists it |

The harness runs every variant once per repeat. The order rotates from one repeat to the next, so that
no variant always goes first.

## Run it in CI

The `benchmark-overhead` workflow runs on `master` on Sundays at 03:17 UTC with the defaults. It runs
both configs and the startup-only job in parallel on `ubuntu-latest`. You can also start it by hand
(`workflow_dispatch`) with these inputs:

| Input | Default | Meaning |
|---|---|---|
| `collector_ref` | `master` | The collector branch, tag or commit to build |
| `repeats` | `6` | Runs per variant of the two configs |
| `startup_repeats` | `21` | Runs per variant of the startup-only job |
| `startup_only` | `false` | `true` skips both configs |

The `benchmark-otel-comparison` workflow runs only by hand. It takes `collector_ref`, `repeats` and
`startup_repeats` with the same defaults, and `window_seconds` (`300`), `open_rate_fraction` (`0.25`)
and `jobs` (`all`, `closed`, `open` or `startup`, default `all`). Each job has a runner of its own and
runs `-Pvariants=none,otel,agent` on the headline config, so every comparison is within one machine:

| Job | Runs | Artifact |
|---|---|---|
| `closed` | `-Pload=closed`, `repeats` of 300 s windows | `otel-comparison-closed` |
| `open` | `-Pload=open`, the calibrated rate, `repeats` of 300 s windows | `otel-comparison-open` |
| `startup` | `-PstartupOnly=true`, `startup_repeats` | `otel-comparison-startup` |

Both workflows upload `benchmark-overhead/build/results` as an artifact, kept 90 days, even when a run
fails, and add each `summary.md` to the job summary. They commit nothing. A workflow waits for a run of
itself that is still in progress. GitHub turns off a public repository's schedule after 60 days without
activity, and the Actions tab turns it on again.

## Results

Results are under `benchmark-overhead/build/results/<config>/`. A startup-only run writes to
`<config>-startup/` and an open-loop run to `<config>-open/`. A new run deletes the last results in its
directory.

- **`summary.md`** has each metric's median per variant with its minimum and maximum, and the median's
  change against `none`. A `*` marks a change that lies inside `none`'s own minimum to maximum. After the
  table come the warmup used, the repeats that ran again, the classes the agent skipped and the cost of
  the class listing.
- **`runs.csv`** has one row per run with every metric.
- **`metadata.properties`** describes the machine and the inputs:
  - the runner's OS, CPU model and CPU count (`runner.cpu.model`, `runner.cpu.count`), and the pinned
    cores (`cpuset.petclinic`, `cpuset.k6`, `cpuset.postgresAndCollector`). The CPU model and count are
    `unknown` where `/proc/cpuinfo` has no `model name` line, as on arm64 Linux, or doesn't exist, as on
    macOS.
  - the agent jar's SHA-256 and modification time, the agent repository's commit, and whether its tree
    was dirty. A local jar can be older than the commit.
  - the OpenTelemetry jar's name and SHA-256 (`otel.jar`, `otel.jar.sha256`), when one was given.
  - the PetClinic and collector commits, the image digests and PetClinic's `java -version`.
  - the settings used: `variants`, `load`, `startupOnly`, and the repeats, window and warmup.
  - the class listing's `classListingColdCpuMs`, `classListingColdWallMs`, `classListingWarmCpuMs` and
    `classListingClasses`, and the [open-loop rate](#open-loop-load).
- **`runs/<variant>-r<N>/`** has the raw k6 JSON and log, the JFR file, PetClinic's log, the collector's
  log lines from the run, and `warmup-slice-<n>.json` for each warmup slice. A discarded attempt's files
  are in `runs/<variant>-r<N>-attempt1/`.

## What makes a run invalid

An invalid run fails the build and stops the matrix. The results written so far stay in the results
directory with the failed run's log, and `summary.md` lists the causes under "Why the run is invalid".

**In every variant:**

- PetClinic exits early, never logs its "Started PetClinicApplication" line, or logs `VerifyError`.
- The k6 checks pass rate is below 1.0. The script checks every response's status.
- PetClinic was not saturated: it averaged under 90% of its pinned cores over the window
  (`cpuCoresAvg`). k6 or Postgres then held the load back, so the throughput doesn't describe PetClinic.
- A variant's windows were not steady. See [steadiness](#steadiness).

**For `agent` and `agent-baseline`:**

- The agent logged an error: `SEVERE: otherlode:`, or a line at `ERROR` that names `otherlode:`.
- The collector's `/metrics` didn't show `otherlode_collector_ingest_accepted_total` rising for deltas
  and the manifest, and for the static baseline with `agent-baseline`.
- `otherlode_collector_ingest_rejected_total` rose.
- The run's manifests carried no probe, no endpoint, or a disabled endpoint module. Delta batches go out
  even when empty, so accepted deltas alone don't show that anything was instrumented.

A class that the agent skipped does not fail a run. The summary counts them and names each class that the
agent logged `instrumentation failed for <class>` for.

**For `otel`:**

- The sink received no traces (`sinkTraceExports` is 0).
- PetClinic's log has no `opentelemetry-javaagent - version:` line, so the agent didn't start.
- A line that starts with `[otel.javaagent` is at ` ERROR `, or any line contains `Failed to export`.

**In an open loop**, the saturation rule doesn't apply, and these two do:

- k6 dropped an iteration (`k6DroppedIterations` is above 0).
- PetClinic averaged 80% or more of its pinned cores, so its requests queued.

**In a startup-only run** there is no window, so only the rules on PetClinic's log and the agent's own
rules apply.

If the class listing returns null or its program fails, the matrix never starts.

### Steadiness

The harness judges steadiness per variant, once the whole matrix has run. For each run it divides the
last third's request count by the first third's (`warmupDrift`). The variant fails when the median over
its repeats is outside 0.90 to 1.10, or when a run recorded no drift.

- **Above 1.10** the JIT was still compiling when the window began. Raise `-PwarmupSeconds` if the
  warmups hit their cap. If they were judged steady, lower `-PwarmupSteadyDrift` or lengthen
  `-PwarmupSliceSeconds`.
- **Below 0.90** something got slower through the window.

With three or more repeats, one run past 10% doesn't fail its variant, since a single run drifts with the
runner's noise. The summary names each run that did.

### Repeats that run again

A repeat whose only problem is saturation runs once more, because a noisy runner can push one repeat
under the 90% floor. Only one repeat per invocation may do so. The discarded attempt stays out of
`runs.csv` and the medians, and the summary lists it under "Repeats that ran again". If the second
attempt fails, or another repeat isn't saturated either, the run fails. Any other problem fails the
repeat at once.

## How a run works

For each run the harness:

1. Starts a fresh Postgres.
2. Starts PetClinic in a container limited to 2 GiB, with `-Xms1g -Xmx1g -XX:+UseG1GC`.
3. Warms it up until its throughput is steady.
4. Drives it with k6 for the measured window, 180 s by default.
5. Stops PetClinic gracefully, so the agent sends its last flush.

The agent sends to a real `otherlode-collector` container that only logs
(`exportUrl=http://collector:4319`), so the cost of encoding and sending is in the numbers. The flush
interval stays at its default of 60 s, so three flushes fall in the default window.

Every variant's container gets the same files copied in, `none` included, so the copy costs them all
alike.

### What the window leaves out

The window measures the agent in steady state. The first full manifest and the static baseline go out
during the warmup, so their cost shows in startup and warmup. The check for classes that loaded without
passing through the agent runs on every tenth flush, about ten minutes in, so no window holds one. It
runs in the shutdown flush, after the window.

### Warmup

The warmup runs the window's k6 script and users in slices of `warmupSliceSeconds`. It ends when two
slices in a row each differ from the one before by at most `warmupSteadyDrift`, once `warmupMinSeconds`
have passed, or at `warmupSeconds`. The minimum keeps an early flat patch in a slowly rising curve from
ending it. How long it takes varies by config and by run, because on one core the JIT compiler competes
with the application.

Reaching the cap doesn't fail the run, since the steadiness rule still judges the window. Each run
records `warmupSecondsUsed`, `warmupSteady` (1 when it was steady, 0 at the cap) and
`warmupLastSliceThroughputPerSec`.

### Core pinning

PetClinic gets cores of its own, and no other container may use them. A CPU quota would let k6,
Postgres, dockerd and Gradle compete for the same cores, and a closed loop would then measure the
client. The split follows Docker's CPU count `n`, which under Docker Desktop is the VM's:

- PetClinic: `max(1, n / 4)` cores, at most 2, from core 0.
- Postgres and the collector, sharing one set: `max(1, n / 4)` cores, the highest-numbered.
- k6: every core left over, in between.

| `n` | PetClinic | k6 | Postgres and collector |
|---|---|---|---|
| 4 | `0` | `1-2` | `3` |
| 8 | `0-1` | `2-5` | `6-7` |
| 12 | `0-1` | `2-8` | `9-11` |
| 16 | `0-1` | `2-11` | `12-15` |

With 2 CPUs, PetClinic keeps core 0 and the others share core 1. With 1 CPU the harness stops. The cap
of 2 cores keeps a run on a large host comparable with one on a 4-CPU runner. The Gradle JVM and dockerd
are not pinned, so on a 4-CPU runner they share the other containers' cores.

k6 runs 4 virtual users per PetClinic core in a closed loop, so those cores stay busy.

## What it measures

Compare variants by the figures per request. In a closed loop, a variant that serves more requests also
allocates and collects more in total.

- **Startup:** milliseconds from just before the container is created to the first 200 from
  `/petclinic/actuator/health`, polled every 100 ms from the host. Also Spring Boot's own "process
  running for" seconds, and the container's CPU and its cores' steal time over that interval.
- **k6:** throughput, request and iteration counts, `http_req_duration` p50, average, p95 and p99,
  `iteration_duration` average and p95, dropped iterations (0 in a closed loop) and the checks pass rate.
- **Per request:** CPU milliseconds, KiB allocated, and GC pause per 1000 requests. The totals are kept
  beside them.
- **JFR:** JVM user CPU average and maximum, machine CPU average, GC pause total, G1 collection time,
  bytes allocated, heap used minimum and maximum, peak thread count, maximum resident set size, metaspace
  used, and network read and write rates. The recording covers the window only. The settings are
  OpenTelemetry's `overhead.jfc` without `jdk.ThreadDump`, plus `jdk.ResidentSetSize` and
  `jdk.MetaspaceSummary`.
- **CPU:** the container's CPU seconds across the window, from its cgroup's `cpu.stat`, as average cores
  and per request. Read this rather than JFR's `jdk.CPULoad` shares, which are of the host's CPU count
  and not PetClinic's pinned cores.
- **Manifests:** probes, endpoints and skipped classes, summed from the collector's log.
- **End of window:** `VmRSS` and `VmHWM` from `/proc/1/status`, and class space committed and used from
  `jcmd VM.metaspace`. Native Memory Tracking is off, since it would slow every variant.

Three limits apply to every variant alike:

- **Allocation is a lower bound.** Threads that ended before the recording closed are not in it.
- **CPU and JFR readings also cover k6's container starting and stopping**, about a second either side of
  the load.
- **The throttling fields read zero**, because there is no CPU quota.

### The class listing

Before the matrix, the harness measures once what the agent's
[class listing](../docs/site/classes.md#the-class-listing) costs. A cold JVM in the PetClinic container,
on PetClinic's cores, calls `ClassLister.list()` five times against `/app/petclinic.jar` with the
config's `includePackages`. The harness records the first call's CPU and wall milliseconds, which is what
a starting application pays, the median CPU milliseconds of the other four, and the number of classes
listed. The program is `src/main/resources/ListingCost.java`. It doesn't time the agent's later work of
checking which classes the listing missed.

## Startup only

`-PstartupOnly=true` measures startup alone, so many more repeats cost little. Use it to look for a small
change. The time to first 200 moves more from night to night than any other number, because GitHub's
`ubuntu-latest` is mixed hardware: across 28 nightly runs, PetClinic without an agent took from 9 s to
19 s to start. The ratio of `agent` to `none` holds across nights, but the agent's own start varies more
within a run, so six repeats don't separate a small change from the noise.

A repeat starts Postgres and PetClinic as a full run does, records the startup figures and stops
PetClinic. It has no warmup, no window and no class listing. The harness first starts `none` once
without recording it, since the first start of a job is the coldest.

The summary shows each variant's median with its interquartile range, and each agent variant's median
against `none`'s as a change and a ratio, for four metrics:

- `startupMs` and `bootProcessSeconds`, as in a full run.
- `startupCpuMs`: the CPU the container used from its start to its first 200.
- `startupStealMs`: the CPU time the hypervisor took from PetClinic's pinned cores over the same interval.
  It is missing when the reading fails. Some hypervisors report no steal to their guests, so a 0 may mean
  that nothing was reported.

In CI the `startup` job runs this on the headline config with 21 repeats, and uploads
`overhead-headline-startup`.

## Open-loop load

In a closed loop at PetClinic's CPU limit, latency is mostly queueing, so it moves with throughput. Use
`-Pload=open` to measure the time an agent adds to one request. After the same closed-loop warmup, k6
starts iterations at a fixed rate for `windowSeconds`, with its `constant-arrival-rate` executor.

**The rate** is `-PiterationRate`, in iterations per second, when you give it. Otherwise the harness
measures it once before the matrix: it warms up a `none` PetClinic, takes the iterations per second of
the last slice, and multiplies them by `-PopenRateFraction` (default 0.25), so that PetClinic has
headroom. If that warmup reaches its cap, the run goes on and records
`openIterationRateCalibrationSteady=false`. k6 runs a whole number of iterations a minute.

**The virtual users** are allocated in advance, because k6 drops an iteration when none is free. The
harness allocates the larger of 16 per PetClinic core and the iterations that start in one second, so an
iteration can take about a second before they run out. k6 may add more, up to 200 or twice that number,
whichever is higher, but it does so only after it has dropped an iteration, which fails the run.

**Steadiness** is judged on latency, since a fixed rate starts the same number of iterations in every
third. `warmupDrift` is the first third's median latency over the last third's, with the same bounds.
Above 1 the service sped up, and below 1 it slowed.

`summary.md` gives the rate and how it was obtained under "Open loop rate", and `calibration/` holds the
calibration's slices. `metadata.properties` records:

| Key | Meaning |
|---|---|
| `openIterationRate` | The rate in iterations per second |
| `openIterationsPerMinute` | The rate that k6 ran |
| `openIterationRateSource` | `given` or `calibrated` |
| `openIterationRateMeasured`, `openRateFraction` | For a calibrated rate, the closed-loop rate and the fraction applied to it |

The harness refuses `-Pload=open` together with `-PstartupOnly=true`.

## Against the OpenTelemetry Java agent

`-Pvariants=none,otel,agent` adds the OpenTelemetry Java agent, so you can see Otherlode's cost next to
that of an agent many teams already run. [`OTEL-COMPARISON.md`](OTEL-COMPARISON.md) has the results and
the reasons for the method.

```bash
benchmark-overhead/scripts/fetch-otel-agent.sh /path/to/empty-dir
./gradlew -p benchmark-overhead test \
  -PagentJar=$PWD/build/libs/otherlode-agent-<version>.jar \
  -PcollectorDir=/path/to/otherlode-collector \
  -PotelAgentJar=/path/to/empty-dir/opentelemetry-javaagent-2.32.0.jar \
  -Pconfig=headline -Pvariants=none,otel,agent
```

`fetch-otel-agent.sh` downloads agent 2.32.0 from Maven Central and prints the jar's path. It checks the
size, the SHA-1, the SHA-256 and the signature against values pinned in the script, and exits non-zero on
any mismatch. It refuses a directory that isn't empty. It fetches the signing key from
`keyserver.ubuntu.com`.

The OpenTelemetry agent runs with its defaults, as someone first installs it: every instrumentation on,
every request traced, and traces, metrics and logs sent over OTLP `http/protobuf`. That is a different
job from counting, and sampling would lower its cost. The harness sets only
`-Dotel.exporter.otlp.endpoint=http://otlp-sink:4318` and `-Dotel.service.name=petclinic`.

The telemetry goes to a small sink, `src/main/resources/NoopOtlpSink.java`, on the cores that Postgres
and the collector share. It reads each request, throws it away and answers 200, so the agent pays for
building and sending its telemetry and for nothing after that. The sink counts requests and bytes, which
each `otel` run records as `sinkTraceExports`, `sinkMetricExports`, `sinkLogExports` and `sinkBytes`.
They cover the warmup and the shutdown flush as well as the window.

With both `agent` and `otel` in a run, `summary.md` has a last column, `agent vs otel`: the change of
`agent`'s median against `otel`'s. A `~` marks a metric where their minimum-to-maximum ranges overlap, so
the two are comparable on it. The startup-only summary marks overlap by the same rule, although its cells
show interquartile ranges.

## Profiling startup and heap by hand

When a number moves, the scripts in `profiling/` help you find out why. They run on the host against the
PetClinic fat jar and a Postgres container, without the harness:

- `profiling/startup/time-startup.sh <label> [JVM options...]` starts PetClinic once and prints Spring's
  "Started ... in" and "process running for" seconds. Repeat each configuration five to seven times,
  interleaved, and take medians. `profile-buckets.py` and `profile-under.py` sort a collapsed
  async-profiler wall or allocation profile by agent frame.
- `profiling/heap/measure.sh <label> <includePackages|none> <port>` measures live heap, a class histogram
  and native memory (NMT) before and after the first delivery to a live `otherlode-collector`.
  `histogram-diff.py` and `nmt-diff.py` compare two runs. `DUMP=1` adds a heap dump for Eclipse MAT.

Each script's header lists the environment it needs. Use a JDK with a CDS archive, where
`java -Xshare:on -version` works, so that the run without the agent is the one adopters see.

## Attribution

The harness is modelled on OpenTelemetry Java instrumentation's
[`benchmark-overhead`](https://github.com/open-telemetry/opentelemetry-java-instrumentation/tree/main/benchmark-overhead)
(Copyright The OpenTelemetry Authors, Apache-2.0): the container layout, the closed-loop k6 run,
the warmup with a throwaway JFR recording, and `src/main/resources/overhead.jfc`, which is their
file with `jdk.ThreadDump` removed and `jdk.ResidentSetSize` and `jdk.MetaspaceSummary` enabled.
Those files carry their copyright and licence notice and say they were modified. The k6 script is
written for the current PetClinic API and does not use their data.
