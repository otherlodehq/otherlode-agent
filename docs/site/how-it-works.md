---
title: How the agent works
description: What the agent does to your classes, how it counts and sends, what happens when something goes wrong, and what it costs, so you can judge whether to run it in production.
order: 140
---

Otherlode finds code that your running application never uses. The agent is the part that runs inside your JVM. It adds counters to your classes as they load, and sends the totals to Otherlode every minute. This page explains how it does that, for anyone deciding whether to run it in production.

## What the agent records

For the packages you choose, the agent counts how often each [method](methods-and-branches) runs, which way each condition goes, and how often each [endpoint](endpoints) is called. It also reports which [libraries](dependencies) your code uses.

It reports counts and never decides that code is dead. A count of zero means that the code didn't run in this process, while the agent was watching. Otherlode puts every run of every instance together and works out what none of them reached. See [how findings are judged](/docs/server/how-it-works).

When the agent can't count something, it says so, and nothing is concluded from the missing hits. That applies to a class it couldn't instrument, one that failed to load and an endpoint module that switched itself off.

## It adds counters as classes load

You add the agent with the `-javaagent` flag when the JVM starts. It can't attach to a JVM that is already running. See [attach the agent](attach).

The JVM hands the agent each class just before it defines it. If the class matches your `includePackages`, the agent adds counters, called **probes**: one where each method starts, and one on each outcome of each condition. This is called **weaving**. The JVM then defines the changed class, and your code runs as usual.

Every class has one array of 64-bit counts, with a slot for each probe. A hit adds one to its slot, with no lock, lookup or allocation. [What a probe costs per call](overhead#what-a-probe-costs-per-call) has the measurements.

### Counts are approximate

The increment isn't atomic, so when two threads hit the same probe at once, one hit can be lost, and a count can even step back a little between two sends. On 64-bit HotSpot this can never turn a count back to zero, so code that ran never looks as if it didn't. Use a count to ask whether code ran, and don't rely on the exact number.

## It sends totals every minute

The agent posts its data to `exportUrl`, which is Otherlode or your own collector, every `flushIntervalSeconds`. The default is 60. It opens no port of its own. It sends even when no count changed, so that Otherlode can tell an idle instance from one that has stopped.

Each send carries totals since the process started. If one fails, the next carries the newer totals, so nothing is queued and an unreachable receiver doesn't make the agent's memory grow. Memory follows the size of your code and not your traffic. A process that dies during an outage loses the counts since its last successful send.

On a graceful exit, the agent waits for your application's own shutdown hooks and sends one last time, within 28 seconds. `kill -9` and a crash send nothing. [What the agent sends](data-sent) has every payload, the retries and the shutdown steps.

Each process is a **run** with an ID of its own, and its counts start at zero. If you restart with the same `serviceInstanceId`, Otherlode still sees a new run.

## Your classes behave as they did

Apart from the counting, a class that the agent wove loads, runs and fails as it would without the agent.

- **Reflection.** A class compiled for Java 11 or later (class-file version 55) gets no new field or method, so reflection sees what it always did. Older class files get one static field and small accessor methods.
- **Other agents.** The agent runs after agents such as JaCoCo and AspectJ, whatever the order of the `-javaagent` flags, and keeps their changes. If another agent rewrote a method's conditions, the method keeps only its entry count. See [other agents in the same JVM](compatibility#other-agents-in-the-same-jvm).
- **Compiler output.** The agent reads the class file that the compiler wrote to tell your conditions from ones that the compiler added. See [methods and branches](methods-and-branches).
- **HotSwap.** You can't edit the code of a woven class while it runs. The JVM rejects the change, and the old code keeps running. See [HotSwap and IDE redefinition](compatibility#hotswap-and-ide-redefinition).

## When something goes wrong

When something fails, the agent reports the gap or leaves the instance out, so that missing data doesn't read as unused code:

| What fails | What happens |
|---|---|
| The agent can't start safely, for example because `includePackages` isn't set or `exportUrl` isn't usable | It logs an ERROR, turns itself off and sends nothing. The instance is missing from Otherlode, so it can't be mistaken for one where nothing ran. See [the agent is disabled](troubleshooting#the-agent-is-disabled). |
| A class can't be instrumented, for example because its class loader can't find its superclass | The class runs without counters and is reported as [skipped](classes#skipped-classes). |
| The JVM refuses to define a class that the agent wove | The class is reported as [failed to load](classes#failed-to-load), and never as code that didn't run. |
| The receiver is down | The agent [keeps counting](data-sent#when-the-receiver-is-down-or-refuses-a-payload) and sends the totals once it is back. |

If the agent can't find the array for a class, that class's hits aren't counted. Report it if you see this warning:

```text
otherlode: no registered probe array for com.acme.OrderService; its hits will not be counted (resolver installed: true)
```

## What this costs you

- One restart, to add the flag.
- A little CPU time on each call and on each class load, and some memory for the counts.
- Memory outside the Java heap, because the JVM keeps a copy of the original bytes of each class that the agent wove.

[Overhead](overhead) has the measured costs.
