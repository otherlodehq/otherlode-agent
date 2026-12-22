---
title: Runtime overhead
description: What the agent costs a running service in CPU, latency, memory and startup time, what makes the cost grow, and how to keep it down.
order: 120
---

With `includePackages` set to your own code, the agent's cost per request is lost in the noise of our benchmark, apart from GC pauses that are 3.5% to 5.2% longer. What you will notice is a slower startup and a fixed amount of extra memory.

Both grow with the number of classes that `includePackages` matches, so the most useful thing you can do is to [keep it to your own code](#keep-the-cost-down).

## Measured results

These figures compare `spring-petclinic-rest` with and without the agent. "Narrow" watches the application's own packages, which is how you should run the agent. "Broad" watches the whole of `org.springframework`, to show what happens if you include a framework.

| | Narrow (`org.springframework.samples.petclinic`) | Broad (`org.springframework`) |
|---|---|---|
| Classes watched | About 70 | About 4,300 |
| Probes | 1,491 | 101,459 |
| Throughput | -0.1% (noise) | -3.9% |
| CPU per request | +0.2% (noise) | +4.3% |
| p95 / p99 latency | 0.0% / +0.1% (noise) | +4.1% / +5.8% |
| GC pause per 1000 requests | +5.2% | +27.1% |
| Resident set size | +83 MiB (+8.1%) | +300 MiB (+29.3%) |
| Minimum heap used | +10 MiB | +90 MiB |
| Metaspace | +22 MiB | +27 MiB |
| Startup, time to first 200 | 19.7 s to 24.5 s (+24.4%) | 18.2 s to 48.6 s (+168%) |

"Noise" means that the change is no larger than the differences between runs with no agent.

PetClinic ran on one core with a fixed 1 GiB heap, against Postgres, with k6 sending the requests and the agent sending to a real collector. Each figure compares the medians of 6 runs with and without the agent, except the narrow startup, which comes from a separate job with 21 runs of each. The machines were GitHub's `ubuntu-latest` runners: an AMD EPYC 7763 for the narrow column and an EPYC 9V74 for the broad one. The commit was `ab8be2c8`.

Your figures will differ, because this is one small application on one core. The benchmark also leaves some things out:

- **Memory after days of running.** Each run lasts minutes. See [memory over days](#memory-over-days).
- **The first flush**, which describes every watched class and costs more than the later ones. It happened during the warmup.
- **Contention between cores.** See [what a probe costs per call](#what-a-probe-costs-per-call).

## Against the OpenTelemetry Java agent

Many teams already run OpenTelemetry's agent, so the same benchmark measures it too. This is Otherlode with the narrow rules against OpenTelemetry Java agent 2.32.0 with its default settings, each compared with no agent:

| | Otherlode | OpenTelemetry |
|---|---|---|
| Throughput | +2.0% (noise) | -16.0% |
| CPU per request | -1.8% (noise) | +20.6% |
| p99 latency | -2.6% (noise) | +24.9% |
| p99 latency at a fixed rate | +0.5% (noise) | +37.5% |
| Allocation per request | +1.1% (noise) | +29.3% |
| GC pause per 1000 requests | +3.5% | +60.8% |
| Minimum heap used | +10 MiB | +24 MiB |
| Resident set size | +75 MiB (+7.3%) | +126 MiB (+12.3%) |
| Metaspace | +22 MiB | +28 MiB |
| Startup, time to first 200 | +2.5 s (+19.7%) | +7.1 s (+55.7%) |

The two agents do different jobs. OpenTelemetry traced every request and exported spans, metrics and logs over OTLP to a receiver that discarded them. Otherlode only counts.

In most rows PetClinic was saturated, so latency includes time spent queueing. The fixed-rate row held the load at a quarter of what PetClinic could reach with no agent, so it shows what each agent adds to a single request.

Startup is the median of 21 runs, and the other rows of 6. The commit was `9bb2c3a`, and `9955112` for the fixed-rate row. The full write-up, with the method and the spread of every figure, is on [GitHub](https://github.com/otherlodehq/otherlode-agent/blob/master/benchmark-overhead/OTEL-COMPARISON.md) and [GitLab](https://gitlab.com/otherlodehq/otherlode-agent/-/blob/master/benchmark-overhead/OTEL-COMPARISON.md).

## Startup

Startup is the cost to watch. When the JVM loads a class that you include, the agent reads its class file and adds the probes before the class can be used. That happens once per class, and never for a class that doesn't load. The agent also checks the name of every other class that loads.

On one core this competes with class loading and the JIT compiler, which is why the benchmark shows it so clearly. With more cores the cost shrinks. If your service runs on one or two CPUs, measure its startup with and without the agent before you roll it out, and allow for the difference in your startup probes.

Some work that could slow startup is done in the background instead:

- **Listing your dependencies** happens on the first flush. The agent looks inside each jar on the classpath. If your application ships an [SBOM](dependencies#reading-your-applications-sbom), it also reads each jar in full, once, to compute its SHA-1.
- **Describing your classes** also happens on the first flush, at a random point in the first interval.
- **[Listing the class names](classes#the-class-listing)** starts at once, on a thread of its own. It took about 180 ms of CPU for PetClinic's jar on the benchmark's runner, and about 160 ms on a laptop for a classpath of 773 jars with about 186,000 classes. The cost depends on the number of jars. `includePackages` makes no difference to it: PetClinic's took the same with rules that matched 122 classes and 11,791. A JVM started with no classpath uses its working directory as one, and the agent then walks every folder under it, so give the JVM a classpath or start it from the application's own folder.

## What a probe costs per call

Each time a watched method runs, or a condition goes one way or the other, a probe adds one to a number in an array. It takes no lock and allocates nothing. Since there is no lock, two threads that hit the same probe at the same moment can lose a count. A count is therefore exact about whether code ran, and approximate about how often.

Two things can make a probe cost more than that:

- **Many cores running the same hot method.** They all write to the same place in memory, and each write waits for the others. The benchmark ran on one core, so it doesn't show this cost.
- **Methods near a size limit.** A branch probe adds about 13 bytes of bytecode, and a method probe slightly less. HotSpot stops inlining a hot method above 325 bytes, so a method just below that can get slower, and the agent doesn't prevent it. HotSpot doesn't compile a method above 8000 bytes at all. If branch probes could take a method over that limit, the agent [leaves them out](methods-and-branches#large-methods) and logs a warning.

If one very hot class turns out to be a problem, leave it out with [`excludePackages`](configuration#includepackages-and-excludepackages).

## What a flush costs

Once per interval, 60 seconds by default, a background thread copies the counts and sends what changed. For 1,488 classes with 26,380 probes, preparing a flush took this long on a laptop, without the sending:

| Flush | Time | Allocated |
|---|---|---|
| A tenth of the probes changed | 0.20 ms | 890 KB |
| Nothing changed | 0.05 ms | 240 KB |
| The first, which describes every class | 32 ms | 98 MB |

Each flush also goes through the classes that the JVM has loaded, which took 0.5 ms for 4,800 classes.

The amount sent depends on how many probes have new counts. Traffic makes no difference to it. If the receiver is down, the agent keeps counting in the same arrays, so its memory doesn't grow. [What the agent sends](data-sent#when-payloads-are-sent) describes the payloads and the retries.

### Threads

The comparison above measured six or seven more threads with the agent. In a thread dump, these are the agent's:

| Thread | When it runs |
|---|---|
| `otherlode-export` and two `otherlode-export-send` | Always |
| The threads of the JDK's HTTP client | Always, on a JVM with the `java.net.http` module |
| `otherlode-http` | During each send, on a JVM without that module |
| `otherlode-trim` | Always, on Linux. It works [once an hour](#memory-over-days) |
| `otherlode-class-listing` | Briefly at startup |
| `otherlode-static-baseline-scan` | At startup, when the [static baseline](#opt-in-costs) is on |
| `otherlode-code-source-warmup` | Briefly, while classes load |
| `otherlode-shutdown-hook`, `otherlode-shutdown-early-flush`, two `otherlode-export-early-send`, `otherlode-shutdown-flush` | While the JVM exits |

None of them keeps your JVM alive.

## Memory over days

On Linux, a JVM's resident set size can creep up for days while the memory it really uses stays level. The JIT compiler frees memory when it finishes compiling, and glibc keeps that memory instead of giving it back. The agent's regular work keeps the compiler busy after your own code has settled, which adds to this.

So once an hour the agent asks the JVM to give the unused memory back, which takes a few milliseconds. With that on, resident set size held level through a 24-hour test. With it off, JVMs with the agent reached 120 to 185 MB above JVMs without it in a week-long test.

[`trimNativeHeapIntervalMinutes`](configuration#trimnativeheapintervalminutes) changes the interval or turns this off.

## Opt-in costs

Two features are off by default and cost something when you turn them on:

- **The static baseline** (`staticBaselineEnabled=true`) reads every class file under `includePackages`, once per process, to find [classes that never load](classes#never-loaded). It runs in the background, so `main` starts without waiting for it, but it competes with your application for CPU. With it on, PetClinic's startup went from 19.7 s to 25.4 s on one core (+29.0%), against +24.4% with it off. The cost grows with the size of the classpath.
- **The route bridge for OpenTelemetry** (`otelBridgeEnabled=true`) does a little work on every HTTP request that OpenTelemetry records. The benchmark above doesn't cover it. See [route bridge for OpenTelemetry](endpoints#route-bridge-for-opentelemetry).

## Keep the cost down

- **Include only your own code.** A prefix such as `org.springframework` costs what the broad column shows, and reports on code that you can't change.
- **Leave out what you don't need** with `excludePackages`, such as generated code or a hot utility package.
- **Turn the static baseline on for a few runs** when you want to find classes that never load, and leave it off otherwise.
- **Leave `flushIntervalSeconds` alone.** A flush costs so little that a longer interval saves almost nothing, and it delays what you see in Otherlode.

To measure your own service, compare time to first request, throughput, CPU per request and live heap with and without the `-javaagent` flag. If the service is saturated during the test, compare figures per request and ignore totals, because a run that serves more requests also uses more in total.
