---
title: Methods and branches
description: What the agent counts in your methods and conditions, which code it leaves out and why, and what labels such as routine, generated and unread shape mean.
order: 30
---

In each class that `includePackages` selects, the agent counts how often each method is entered and how often each outcome of each condition is taken. Both are totals since the process started.

A count of zero doesn't always point to dead code. The compiler writes methods and conditions that you never see, and some outcomes, such as the null side of `?.`, aren't worth your time even when they never run. The agent leaves out what isn't yours, and marks the rest so that Otherlode can keep it apart:

| Mark | What it means | When its count is zero |
|---|---|---|
| None | Code that you wrote | It can be a finding. |
| [Routine](#routine-outcomes) | An outcome that only falls back to a default, throws or cleans up | It is listed apart from findings. |
| [Optional argument](#optional-arguments) | How often callers left out a parameter | No call left the parameter out. |
| [Inline](#inline-functions) | A Kotlin inline function | It says nothing, because callers run a copy of the body. |
| [Generated](#generated-methods) | A method the compiler wrote | It is never a finding. |
| [Unread shape](#unread-shapes) | Code that looks like compiler output the agent can't read | It is listed apart from findings. |

[Findings](/docs/server/findings) has the rules Otherlode applies to these counts, and [the testkit API](testkit-api#findings) says which query lists each mark. For whole classes, see [classes](classes). For calls between methods, see the [call graph](call-graph).

## Methods

### Methods that get an entry probe

A probe is a counter that the agent adds to your code. Each of these gets an entry probe, which counts one each time the method is entered:

- Instance and static methods with a body, including the default methods of an interface.
- Constructors.
- The accessors of Kotlin properties.
- The bodies of lambdas in Java, Kotlin and Scala. A method that you gave a similar name, such as `lambda$main$0`, counts as an ordinary method.
- A suspend lambda's body, which is its `invokeSuspend` method.
- The static initialiser of a class that has one. It says whether the [class was initialised](classes#never-initialised-and-never-instantiated) and is never listed as a method.

### Methods left out

| Method | Why it has no probe |
|---|---|
| Abstract and native methods | They have no body. |
| Bridge methods | A call with the exact signature never enters the bridge. |
| Other synthetic methods, such as `access$` accessors, an enum's `$values` and Kotlin's `$default` | They hold no code of yours. For `$default`, the agent counts [optional arguments](#optional-arguments) instead. |
| A suspend lambda's `create` and `invoke` | `invokeSuspend` carries the count. |
| Methods that a JPA enhancer added | See [below](#methods-a-jpa-enhancer-adds). |
| Every method of a proxy or another class a tool generated | See [classes the agent leaves out](classes#classes-the-agent-leaves-out). |

A call into one of these counts towards the method it forwards to in the [call graph](call-graph).

### Methods a JPA enhancer adds

Hibernate, Ebean, EclipseLink and OpenJPA can rewrite your entity classes, at build time or as they load. The agent leaves out the methods that they add:

| Library | How the agent recognises the entity | What it leaves out |
|---|---|---|
| Hibernate | By method name | Methods named `$$_hibernate_...`. |
| Ebean | It implements `io.ebean.bean.EntityBean` | Methods named `_ebean_...`, the constructor that takes an `EntityBean`, `toString(ToStringBuilder)`, and the `toString()`, `equals()` and `hashCode()` that Ebean adds. |
| EclipseLink | It implements `org.eclipse.persistence.internal.weaving.PersistenceWeaved` | Methods named `_persistence_...` without line numbers, and the constructor that takes a `PersistenceObject`. |
| OpenJPA | It implements `org.apache.openjpa.enhance.PersistenceCapable` | The methods that OpenJPA 4.1 adds without line numbers, such as `pcReplaceField` and `pcProvideField`, a `pcGet<field>` or `pcSet<field>` for each field, and `writeObject` and `readObject` on a `Serializable` entity. |

A method that you wrote keeps its probe, even if its name looks like one of these, such as your own `pcRate()`.

Enhancers also change methods that you wrote. If yours runs at build time, the check it adds to a getter, a setter or `writeObject` gets no probe, and every branch of yours keeps its own. An OpenJPA getter that was moved to `pcgetId` is still reported as `getId`.

If the enhancer runs as the class loads, a method that it changed can lose its branch probes and keep only its entry probe. That happens to getters and setters under EclipseLink and OpenJPA with property access, and to a `writeObject` in a `Serializable` OpenJPA entity. [Compatibility](compatibility#jpa-enhancers) says when to enhance at build time.

## Branches

### Which conditions get probes

A **branch site** is one conditional jump or switch in a method's bytecode, and each way it can go is a **branch outcome** with its own count:

- A condition has two outcomes. `if`, `while`, `for`, `&&`, `||`, `?:` and `?.` all compile to conditions, so `if (a && b)` is two sites.
- A `switch`, `when` or `match` that compiles to a switch has one outcome per case, plus the default. Two labels that share a body are still two outcomes.

### Sites that get no probe

The agent leaves out a site when you didn't write it, when nothing can reach it, or when its method is too large:

| Site | What it is |
|---|---|
| Inlined from code outside your include rules | The Kotlin compiler copies the body of an `inline` function, such as `map` or `firstOrNull`, into each caller. |
| Coroutine machinery | The state machine that the Kotlin compiler adds to a suspend function. Your own `if` in the same function keeps its probes. |
| Switch lowering | The hash code and `equals` checks behind a [switch on strings or enums](#switches), and the null check on its subject. |
| A default that the compiler added | It only throws, because the switch already covers every case. |
| The last check in a hash bucket of a Kotlin or Scala string match | Its "not equal" side only runs for a string with the same hash code. |
| Unreachable code | No path in the method leads there. |
| A method that is [too large](#large-methods) | The branch probes would push it over a size limit. |
| A check that a [JPA enhancer](#methods-a-jpa-enhancer-adds) added | You didn't write it. |

If an inline function is in your include rules, the copies of its branches do get probes. They carry the line in the inline function's own file, and `ProbeRef.inlinedFromClassName` in the testkit names the class they were copied from.

The first flush that finds sites like these logs one INFO line:

```text
otherlode: left 41 branch sites in 12 classes without a probe: 30 inlined from out-of-scope code, 6 coroutine machinery, 4 switch lowering, 1 in methods whose branch probes would cross a code-size limit, 0 added by a JPA enhancer, 0 unreachable
```

The agent needs debug information to recognise an inlined copy. Without it, a branch copied from a library reads as your own. If a Kotlin class has no line numbers, the agent logs a WARNING for it:

```text
otherlode: com.example.Orders is a Kotlin class with no line-number table; its probes carry no line numbers, and its inlined copies cannot be traced
```

### Large methods

HotSpot never compiles a method with more than 8000 bytes of bytecode, and the class file format allows at most 65535 per method. If branch probes could take a method past either limit, the agent leaves them out and keeps the entry probe, so you still see whether the method ran. A method that was over 8000 bytes to begin with keeps its branch probes, as long as they fit in 65535.

The agent logs a WARNING for each such method, and also for a method that the entry probe alone could take past 8000 bytes, which keeps all its probes. [A method has no branch probes](troubleshooting#a-method-has-no-branch-probes) has the messages.

### Describing an outcome

The agent sends these facts with each outcome, so that Otherlode can show you the code:

- **The condition**, written in the class's own language, such as `discount > 0`. A string constant in it is sent as it is. See [condition text and string literals](data-sent#condition-text-and-string-literals). A part that the agent can't write as source becomes a placeholder. That includes each local variable of a Java class compiled without `-g`. If nothing would be left but a placeholder, there is no condition text.
- **The lines it guards**: those that run only through this outcome. An outcome can guard no lines, like the skip side of an `if` with no `else`.
- **The outcome it sits behind**, if any. When that outer outcome never ran either, only the outer one is listed.
- **Its branch key**, an opaque token that names the same outcome in every build and instance, so its history survives a release.

A branch key changes, and the outcome's history starts again, when you:

- edit the condition
- rename a local variable that the condition reads
- rename or move the class or method, or change its signature
- move to a compiler release that writes different bytecode for the condition

Code that you add elsewhere in the method doesn't change it. Nor does adding, removing or reordering the other cases of a string or enum switch.

An outcome has no branch key when the method holds two sites with the same condition, or when the agent can't tell the condition apart reliably. The second is most common in classes compiled without local variable names. Such an outcome still has its count, but only its position in the class identifies it, and that can change with every build.

### Switches

A `switch` or `when` on strings or enums doesn't reach the bytecode as you wrote it. The agent puts it back together, so that each case is one outcome with its own label:

| Source | What you see |
|---|---|
| Java `switch` on a string | One site, with each case named by its string. |
| Java or Kotlin `switch` or `when` on an enum | One site, with each case named by its constant, or `null`. |
| Java pattern `switch` | One site, with each case named by its type or constant. |
| Kotlin `when` or Scala `match` on a string | One site per string, with a condition such as `subject == "literal"`. |
| Scala `match` on an enum, an `Enumeration` or sealed objects | One site per value, as an equality check. |

If the agent doesn't recognise what the compiler wrote, the cases keep the plain numbers from the bytecode. In a Kotlin or Scala string match, the last check of each hash bucket is then an [unread shape](#unread-shapes).

### Routine outcomes

A routine outcome is real code that isn't worth your attention when it never runs. The agent counts it and marks it with one of these kinds:

| Kind | What it is | Example |
|---|---|---|
| `NULL_DEFAULT` | The null side of a null check, when it calls nothing and only yields null, a constant or a local variable, or returns early. | `value?.length`, `?: 0.0` |
| `THROW_ONLY` | A path that only builds an exception and throws it out of the method. | `?: error("...")`, a `lateinit` check, `if (amount < 0) throw BadRequest()` |
| `FINALLY_COPY` | A condition in the copy of a `finally` body that runs after an exception, or in the cleanup that javac 11 and later or ECJ 3.46 writes for try-with-resources. | |

These look similar and stay ordinary findings:

- A null side that calls something, as in `cache[key] ?: loadFromDb(key)`.
- A path that logs before it throws, or whose exception the same method catches and carries on from.
- A condition in the `finally` of a `try` that can only end in an exception, since there is no other copy of it to judge.
- A condition in an ordinary `catch` block. The exception is a block that closes a resource, adds a failed close with `addSuppressed` and rethrows, because that is exactly what javac writes for try-with-resources.

Kotlin's `!!` compiles to a call and has no outcomes at all.

## Optional arguments

For a function with default values, the agent counts how often callers left out each optional parameter. If every call left one out, you may be able to remove the parameter. If none did, its default value is never used. Java has no default arguments, so the agent counts none there. [Never supplied](/docs/server/findings#never-supplied) has Otherlode's rules, and the testkit has `neverSupplied()`, `alwaysSupplied()` and `omissionCount()`.

The count belongs to the function that you wrote, and names the parameter by its zero-based index. In Kotlin the index leaves out receivers. In Scala an extension receiver counts as a parameter. The parameter's name is there only when the class was compiled with debug information. Calls through a `@JvmOverloads` overload count too.

The agent sometimes can't count a function's optional parameters, and logs an INFO line when it does so:

- **The Kotlin function can't be matched to its `$default` method.** Nothing is counted for its parameters.

  ```text
  otherlode: com.example.Orders#place$default(Lcom/example/Orders;IIILjava/lang/Object;)V looks like a Kotlin default-argument method but its target could not be uniquely resolved, or no mask test was found; no omission probes woven
  ```

- **The Kotlin function has more than 32 optional parameters.** Only the first 32 are counted.

  ```text
  otherlode: com.example.Orders#place$default tests a mask int past the first; only the first 32 optional parameters are counted
  ```

- **The Scala default can't be matched to its method.** It is reported as an ordinary method with a name like `place$default$2`.

  ```text
  otherlode: com.example.Orders#place$default$2()I looks like a Scala default getter but its target could not be uniquely resolved; reported as an ordinary method probe
  ```

## Inline functions

The Kotlin compiler copies the body of an `inline` function into each Kotlin caller. The function's own count then covers only calls from Java and through a function reference, so a zero there says nothing, and neither Otherlode nor `neverHit()` lists the function or the branches inside it. In the testkit, `wasHit` and `hitCount` still give the raw count.

The copies in your callers are [branch sites of their own](#sites-that-get-no-probe).

In a class compiled without debug information, the agent can't tell that a function is inline, and treats it as an ordinary method.

## Generated methods

A generated method is one that the compiler wrote for you, such as a data class's `copy`. The agent counts it and marks it with what generated it. It is never listed as never hit, and it isn't part of the [call graph](call-graph): a call to a method that only forwards counts towards the method it forwards to.

| Mark | Language | Methods |
|---|---|---|
| `ENUM` | Kotlin, Java, Scala 3 | An enum's `values`, `valueOf` and Kotlin's static `getEntries`, and the methods Scala 3 adds to an enum. |
| `DATA_CLASS` | Kotlin | A data class's `componentN` and `copy`, and whichever of `equals`, `hashCode` and `toString` you didn't write. For a data object, all three, if you wrote none of them. |
| `VALUE_CLASS` | Kotlin, Scala | A value class's `equals-impl`, `hashCode-impl` and `toString-impl` in Kotlin, or `equals$extension` and `hashCode$extension` in Scala, and the methods that only forward between its boxed and unboxed forms. |
| `KOTLINX_SERIALIZATION` | Kotlin | What the kotlinx.serialization plugin writes: a `$serializer` class, `serializer()`, `generatedSerializer()` and the cached serializer. |
| `RECORD` | Java | A record's `equals`, `hashCode` and `toString`, when you didn't write them. Its accessors aren't marked. |
| `DEFAULT_IMPLS` | Kotlin | A `$DefaultImpls` method that only forwards to the interface's default method, and a class's method that only forwards to `$DefaultImpls`. |
| `JVM_OVERLOADS` | Kotlin | An overload that `@JvmOverloads` adds. |
| `MULTIFILE_FACADE` | Kotlin | A function of a `@file:JvmMultifileClass` facade that only forwards to the class that holds the code. |
| `CASE_CLASS` | Scala | A case class's `canEqual`, `copy`, `equals`, `hashCode`, `toString` and `product...` methods, and its companion's `apply`, `unapply`, `toString` and `fromProduct`. |
| `STATIC_FORWARDER` | Scala, Kotlin | A static method that only calls the same method on a Scala object, or on a Kotlin companion object for `@JvmStatic`. |
| `SCALA_OBJECT` | Scala | An object's `writeReplace`, or `readResolve` in an older Scala 2 object. |
| `CLASS_DELEGATION` | Kotlin | A method that forwards to the delegate in `class C(d: I) : I by d`. |
| `TRAIT_FORWARDER` | Scala | A method that only calls a trait's or a Java interface's default method, and a specialised method that only calls its own variant, such as `apply(int)`. |

The agent recognises these from the bytecode, and the rules aim never to mark a method that you wrote. A few cases still read differently from what you might expect:

- **Classes compiled without line numbers.** Line numbers are how the agent tells a `toString` that you wrote in a data class from the compiler's own. Without them, it marks all of a data class's members.
- **A method that compiles to what the compiler would write.** The agent marks it. Examples are a Scala override that only calls `super`, or a Kotlin secondary constructor that matches a `@JvmOverloads` overload. In a class written on one line, a Kotlin override that only calls `super` can be marked too.
- **Delegation to an interface with a type argument**, such as `Source<String>`. The agent doesn't mark these methods, so one that never ran is listed as your code.
- **A `serializer()` that you wrote** in the companion of a `@Serializable` class, if you build without the plugin. The agent marks it.

## Unread shapes

Some code has the outline of compiler output, but the agent hasn't seen that exact form from that compiler, so it can't tell who wrote it. It calls this an **unread shape**. Such code is counted like any other, and never reported as dead code. Otherlode and `neverHitUnreadShapes()` list it apart, by family:

| Family | In the WARNING | What it covers |
|---|---|---|
| `CASE_CLASS` | Scala case-class plumbing | The methods scalac adds to a case class or its companion |
| `STATIC_FORWARDER` | Scala static forwarders | A static method with a twin on a Scala object |
| `SCALA_OBJECT` | Scala object serialization | An object's `writeReplace` or `readResolve` |
| `SCALA_ENUM` | Scala enum plumbing | The methods Scala 3 adds to an enum |
| `MULTIFILE_FACADE` | Kotlin multi-file facade methods | A method of a multi-file facade that isn't a plain forwarder |
| `COROUTINE_MACHINERY` | coroutine machinery | A condition or switch in a suspend function's state machine |
| `STRING_SWITCH` | string switch lowering | The last check in a hash bucket of a string match |
| `VALUE_CLASS` | Scala value class forwarders | The methods scalac adds to a value class or its companion |
| `TRAIT_FORWARDER` | Scala trait forwarders | A method that looks like a forwarder to a trait or interface method |
| `KOTLINX_SERIALIZER_OBJECT` | kotlinx.serialization serializer objects | `serialize`, `deserialize` and `getDescriptor` of an object with `@Serializer(forClass = ...)`, since the bytecode doesn't say which of them you wrote |

When a method is an unread shape, so are its branches and its optional arguments. An outcome in one can be marked routine as well, and is still listed only as an unread shape.

You are most likely to meet one in Scala:

- **Scala 3 on a release that the agent hasn't read.** A newer agent may read it. [Compatibility](compatibility#compilers) lists the releases that it has read.
- **Scala 2, when you override a method that scalac would have written**, such as `toString` in a case class. A Scala 2 class doesn't name its compiler release, so the agent can't tell your override from a form it hasn't read. The same goes for a Scala 3 class whose `.tasty` file the class loader doesn't serve.
- **A forwarder that needs a class the agent can't find**, such as `Function1` when the class loader doesn't serve scala-library.

The first flush that finds an unread shape logs one WARNING, with a count per family:

```text
otherlode: 12 methods in 3 classes look like compiler output this agent has not read, and are reported as unread shapes rather than dead code (9 Scala case-class plumbing, 3 Scala object serialization). Scala 3 releases this agent has not read: 3.11.0. A newer agent may read them.
```

Each Scala 3 class from a release that the agent hasn't read also gets a WARNING of its own:

```text
otherlode: com.example.Order was compiled by Scala 3.11.0, which this agent has not read; 9 methods that look like compiler output are reported as unread shapes
```
