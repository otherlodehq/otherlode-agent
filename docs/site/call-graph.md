---
title: Unreached code and the call graph
description: How never-hit methods are grouped into clusters you can delete together, what each kind of cluster root tells you, and what to check before you delete one.
order: 70
---

Dead code rarely comes one method at a time. If nothing calls `LegacyExport.run()`, the six helpers that only it calls never run either, and a plain list of never-hit methods shows you seven findings where you have one decision to make.

An **unreached cluster** is that decision: one root, and every never-hit method that would have no caller left once the root is gone. You look at the root, and if it can go, the whole cluster goes with it.

To build clusters, the agent also records which of your methods refer to which. Otherlode and the [testkit](testkit) join those references into a call graph and combine it with the hit counts.

## How a cluster forms

A never-hit method becomes a root when nothing in your code calls it, or when one of its callers has run. From there, the cluster takes in each never-hit method whose callers are all in the cluster already.

"Your code" means the classes under your [`includePackages`](configuration#includepackages-and-excludepackages). A few consequences are worth knowing when you read a cluster:

- **A method called from two clusters is in neither**, because deleting one root would leave it with a caller.
- **Never-hit methods that only call each other in a loop have no root**, so no cluster shows them. They still appear as never hit.
- **A whole unused class is listed once.** If a class never loaded, was never initialised or was never instantiated, and the cluster holds all of its methods, the cluster names the class in their place.
- **Classes that never loaded are missing unless you turn on [`staticBaselineEnabled`](classes#never-loaded).** Without it, the agent never sees what they call.

## Root kinds

The kind of root tells you how strong the case for deletion is. These are the names in the testkit's `RootKind`. Otherlode shows [the same kinds in words, and a few more](/docs/server/unreached-clusters#root-kinds).

| Root kind | What the root is | What to make of it |
|---|---|---|
| `UNCALLED` | A method that nothing in your code calls, with no sign that anything outside calls it | The strongest case for deletion. Check [before you delete](#before-you-delete) first |
| `CALLED_FROM_OUTSIDE_SCOPE` | A method that nothing in your code calls, but that a framework or library may. See [outside callers](#outside-callers) | Find out whether anything still triggers it |
| `UNTAKEN_OUTCOME` | One side of a condition that never ran, in a method that did | Delete that side of the condition. See [below](#an-untaken-outcome-roots-the-cluster-behind-it) |
| `CLASS_FINDING` | A class that never loaded, was never initialised or was never instantiated | Decide about the class. The testkit lists its cluster only when it holds more than the class's own methods |
| `REACHED_FROM_HIT` | A method that a running method refers to, where no untaken condition explains why it wasn't called | Don't treat it as dead. Read the callers that the cluster names. It is usually an override that a virtual call never landed on, or a call that an exception got in the way of |

### An untaken outcome roots the cluster behind it

Often a method runs all the time but one side of an `if` in it never does:

```java
if (order.usesLegacyDiscount()) {
    total = new LegacyDiscountCalculator().apply(total);
}
```

The agent records which branch outcome each call sits behind, so a call in there counts as coming from that side of the `if` and not from the method. The untaken outcome is the root, and `LegacyDiscountCalculator`'s constructor and `apply` are in its cluster. If the untaken side calls nothing of yours, there is no cluster, and the outcome is only listed as never hit.

[Routine outcomes](methods-and-branches#routine-outcomes), such as the null side of a simple null check, and [outcomes the agent couldn't read](methods-and-branches#unread-shapes) can't be roots. A call behind one counts as coming from the method.

### Outside callers

Plenty of code is called by something that isn't yours: a web framework calls your handlers, a scheduler calls your `@Scheduled` methods, an executor calls `run()`. The agent can't see those calls, but it can see the signs of them, and labels the method with one of two reasons:

- **`OVERRIDES_METHOD`**: the method overrides or implements one declared outside your code. The label names the type that declares it, such as `java.lang.Runnable` or `java.lang.Object`.
- **`CALLBACK_ANNOTATION`**: the method, or one of its parameters, has an annotation that a framework calls methods by, such as `@GetMapping` or `@EventListener`. The label names the annotation as you wrote it, so one that you composed yourself appears under its own name.

A method gets at most one label. Its own annotation comes first, then an inherited one, then an override.

The label changes only the root kind. The method is still never hit, and it still joins the cluster of a never-hit caller. So look before you keep it: an `Object.toString` or `Runnable.run` that hasn't run for months can often go. For an `@EventListener`, check whether anything still publishes the event. A web handler that is never called also shows up as a never-called [endpoint](endpoints).

A class that never loaded gets no label, so check by hand whether a framework calls its methods.

#### Which annotations count

The agent has a built-in list that covers Spring, Jakarta and `javax`, JAX-RS, Kafka, Rabbit and JMS listeners, Micronaut, Quarkus, Temporal, Axon, Guava's event bus and others. For anything else, such as an in-house dispatcher, name the annotations in [`callbackAnnotations`](configuration#callbackannotations). An annotation that is on neither list doesn't count, so a method that a framework calls by one reads `UNCALLED`.

A method can also inherit the annotation from a method it overrides, where the framework honours that:

| Annotations | Inherited from |
|---|---|
| Web, messaging and event handlers: Spring, GraphQL, Kafka, Rabbit, JAX-RS, Micronaut, Guava, and Axon's message handlers | A superclass or an interface. JAX-RS is the exception when the overriding method, or one of its parameters, has a JAX-RS annotation of its own: then it inherits none |
| `@Bean` | A superclass, or an interface's default method |
| Scheduling, JMS, actuator operations, startup and lifecycle, injection, interceptors, JPA and WebSocket callbacks, and Axon's `@StartHandler`, `@ShutdownHandler`, `@EntityCreator` and `@EventCriteriaBuilder` | Never |
| Annotations you name in `callbackAnnotations` | A superclass or an interface. They count on methods, never on parameters |

Temporal has rules of its own:

- `@WorkflowMethod`, `@SignalMethod`, `@QueryMethod`, `@UpdateMethod` and `@UpdateValidatorMethod` count when they are on an interface method, and label the method that implements it, or the interface method itself if it is a default method. On a class method they count for nothing.
- `@ActivityInterface` labels every method that implements one from that interface or from a parent interface without the annotation. A default method of such a parent that nothing overrides gets no label, so it reads `UNCALLED` if it never ran.
- `@TemporalOperation` counts only on the method that carries it.
- An annotation you compose from a Temporal one counts for nothing.

## Before you delete

A method that never runs can still matter by being there. Check for these first:

- **Java serialisation.** If a `Serializable` class declares no `serialVersionUID`, Java computes one from its members. Deleting a non-private method changes it, and data serialised before then fails to read with `InvalidClassException`.
- **Frameworks that read your methods without calling them.** For example, a lazy `@Bean` method that nothing asks for still stops Spring from creating a `@ConditionalOnMissingBean` of the same type. Delete the method and that other bean appears.
- **Reflection.** Code that lists a class's methods or fields sees one fewer. A method that is called only by reflection has no caller in the graph, so it reads `UNCALLED` until it runs.

## What a call edge is

A call edge says that one method's bytecode refers to another method. The agent reads edges once, when a class loads, so they add nothing to the cost of a request. An edge means that the caller can reach the callee. Whether it did is what the hit counts say.

These make an edge from the method that contains them:

| Code | Edge to |
|---|---|
| A method call | The method called |
| `new Foo()` | `Foo`'s constructor |
| Any call to a method or constructor of another class, or a read or write of its static field | That class's static initialiser, as well as the method or constructor called |
| A lambda or method reference | The lambda's body, or the method referred to |
| Creating a [body class](#body-classes) | Every method that the class declares |

Edges exist only between classes under your `includePackages`. What your code refers to outside them is recorded as [dependency references](dependencies#what-counts-as-a-reference), which clusters don't use.

A virtual call names the type in your source, such as an interface. Otherlode and the testkit treat it as a call to every override they know of.

Methods that a compiler generates only to forward a call, such as bridges, accessors and Kotlin's `$default` methods, don't appear. The caller gets an edge straight to the method they forward to.

### Body classes

A body class holds code for someone else to run: an anonymous class, a local class, a Kotlin object expression, a suspend lambda, or any other Kotlin lambda compiled to a class. The method that creates one counts as the caller of everything in it. That is how the body of a Ktor `handle { }` block is tied to the method that sets up the route.

### Calls the graph can't see

- **Calls by reflection**, or by a framework that finds your method by name.
- **A framework that calls your class through an interface.** Your method has no caller in the graph, and [outside callers](#outside-callers) label it.
- **Calls to a Kotlin inline function**, whose body the compiler copies into each caller.

## Reading a cluster in the testkit

[`unreachedClusters()`](testkit-api) applies the same rules to one test JVM. Each cluster has its `root`, its `rootKind` and the methods it holds. For a `REACHED_FROM_HIT` or `CLASS_FINDING` root, `reachedFrom` has the callers that ran.

```kotlin
val clusters = collector.unreachedClusters()
clusters
	.filter { it.rootKind == RootKind.UNCALLED }
	.forEach { println("${it.root.className}#${it.root.methodName}: ${it.membersTotal} methods") }
```

A method's outside caller is in `ProbeRef.outsideCaller`.

A cluster here means that these tests never reach the code. Whether production does is a question for Otherlode, which sees all your instances.
