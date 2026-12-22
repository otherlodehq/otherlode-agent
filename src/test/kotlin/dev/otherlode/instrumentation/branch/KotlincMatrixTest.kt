package dev.otherlode.instrumentation.branch

import dev.otherlode.export.BranchRole
import dev.otherlode.export.CallEdge
import dev.otherlode.export.ConditionPart
import dev.otherlode.export.ConditionPartKind
import dev.otherlode.export.GeneratedBy
import dev.otherlode.export.RoutineKind
import dev.otherlode.instrumentation.CompilerFixtures
import net.bytebuddy.jar.asm.ClassReader
import net.bytebuddy.jar.asm.ClassVisitor
import net.bytebuddy.jar.asm.ClassWriter
import net.bytebuddy.jar.asm.Opcodes
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KotlincMatrixTest {
    companion object {
        @JvmStatic
        fun versions(): List<String> = CompilerFixtures.kotlincVersions

        private const val POINT = "Lcom/example/target/kotlinc/Point;"
        private const val GREETER = "Lcom/example/target/kotlinc/Greeter;"
        private const val DESCRIBER = "Lcom/example/target/kotlinc/Describer;"
        private const val DESCRIBER_IMPL = "com/example/target/kotlinc/DescriberImpl"
        private const val STRING = "Ljava/lang/String;"
        private const val PLAIN_DESCRIBER = "com/example/target/kotlinc/PlainDescriber"
        private val OBJECT_METHOD_NAMES = setOf("equals", "hashCode", "toString")

        private fun stubBody(version: String): CallEdge =
            if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) {
                CallEdge("com.example.target.kotlinc.Describer", "plain", "()$STRING", virtual = false)
            } else {
                CallEdge("com.example.target.kotlinc.Describer\$DefaultImpls", "plain", "($DESCRIBER)$STRING", virtual = false)
            }

        private val suspendsSource = CompilerFixtures.kotlincSuspendsSource

        private fun lineOf(marker: String): Int {
            val index = suspendsSource.readLines().indexOfFirst { it.contains("marker: $marker") }
            check(index >= 0) { "no line in $suspendsSource carries the marker $marker" }
            return index + 1
        }
    }

    private fun code(text: String) = ConditionPart(ConditionPartKind.CODE, text)

    private fun literal(text: String) = ConditionPart(ConditionPartKind.STRING_LITERAL, text)

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a data class's componentN, copy, equals, hashCode and toString are DATA_CLASS, its constructor and getters are not`(
        version: String,
    ) {
        val marks = CompilerFixtures.kotlinc(version).marks("Point")

        (1..7).forEach { assertEquals(GeneratedBy.DATA_CLASS, marks.only("component$it"), "component$it") }
        assertEquals(GeneratedBy.DATA_CLASS, marks.of("copy", "(ILjava/lang/String;Ljava/lang/String;JDZF)$POINT"))
        assertEquals(GeneratedBy.DATA_CLASS, marks.only("equals"))
        assertEquals(GeneratedBy.DATA_CLASS, marks.only("hashCode"))
        assertEquals(GeneratedBy.DATA_CLASS, marks.only("toString"))
        assertEquals(GeneratedBy.NONE, marks.only("<init>"))
        assertEquals(GeneratedBy.NONE, marks.only("getI"))
        assertEquals(GeneratedBy.NONE, marks.only("getS"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a generic data class's members are DATA_CLASS`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("Box")

        listOf("component1", "component2", "component3", "copy", "equals", "hashCode", "toString").forEach {
            assertEquals(GeneratedBy.DATA_CLASS, marks.only(it), it)
        }
        assertEquals(GeneratedBy.NONE, marks.only("getT"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a data class with a hand-written equals, hashCode and toString keeps them unmarked and still marks componentN and copy`(
        version: String,
    ) {
        val marks = CompilerFixtures.kotlinc(version).marks("Named")

        assertEquals(GeneratedBy.NONE, marks.only("equals"))
        assertEquals(GeneratedBy.NONE, marks.only("hashCode"))
        assertEquals(GeneratedBy.NONE, marks.only("toString"))
        assertEquals(GeneratedBy.DATA_CLASS, marks.only("component1"))
        assertEquals(GeneratedBy.DATA_CLASS, marks.only("component2"))
        assertEquals(GeneratedBy.DATA_CLASS, marks.only("copy"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a data object's toString, hashCode and equals are DATA_CLASS, its constructor is not`(version: String) {
        listOf("Idle", "Phase\$Start").forEach { name ->
            val marks = CompilerFixtures.kotlinc(version).marks(name)

            OBJECT_METHOD_NAMES.forEach { assertEquals(GeneratedBy.DATA_CLASS, marks.only(it), "$name.$it") }
            assertEquals(GeneratedBy.NONE, marks.only("<init>"), name)
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a plain object has no generated members`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("PlainSingleton")

        assertEquals(emptyList(), OBJECT_METHOD_NAMES.flatMap { marks.all(it) }.filter { it != GeneratedBy.NONE })
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a data object with a hand-written toString marks none of its three members`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("NamedSingleton")

        OBJECT_METHOD_NAMES.forEach { assertEquals(GeneratedBy.NONE, marks.only(it), it) }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a class with a static INSTANCE and hand-written toString, hashCode and equals marks none of them`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("WrittenSingleton")

        OBJECT_METHOD_NAMES.forEach { assertEquals(GeneratedBy.NONE, marks.only(it), it) }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an enum's values, valueOf and getEntries are ENUM, its constructor is not`(version: String) {
        listOf("Color", "Coded").forEach { enum ->
            val marks = CompilerFixtures.kotlinc(version).marks(enum)

            assertEquals(GeneratedBy.ENUM, marks.only("values"), "$enum.values")
            assertEquals(GeneratedBy.ENUM, marks.only("valueOf"), "$enum.valueOf")
            assertEquals(GeneratedBy.ENUM, marks.only("getEntries"), "$enum.getEntries")
            assertEquals(GeneratedBy.NONE, marks.only("<init>"), "$enum.<init>")
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `JvmOverloads forwarders are JVM_OVERLOADS as a top-level function, a member and a constructor, the full signature is not`(
        version: String,
    ) {
        val build = CompilerFixtures.kotlinc(version)
        val topLevel = build.marks("DefaultsKt")
        val overloaded = build.marks("Overloaded")

        assertEquals(GeneratedBy.JVM_OVERLOADS, topLevel.of("overloads", "(I)Ljava/lang/String;"))
        assertEquals(GeneratedBy.JVM_OVERLOADS, topLevel.of("overloads", "(ILjava/lang/String;)Ljava/lang/String;"))
        assertEquals(GeneratedBy.NONE, topLevel.of("overloads", "(ILjava/lang/String;I)Ljava/lang/String;"))
        assertEquals(GeneratedBy.JVM_OVERLOADS, overloaded.of("mem", "(I)Ljava/lang/String;"))
        assertEquals(GeneratedBy.NONE, overloaded.of("mem", "(ILjava/lang/String;)Ljava/lang/String;"))
        assertEquals(GeneratedBy.JVM_OVERLOADS, overloaded.of("<init>", "(I)V"))
        assertEquals(GeneratedBy.JVM_OVERLOADS, overloaded.of("<init>", "(ILjava/lang/String;)V"))
        assertEquals(GeneratedBy.NONE, overloaded.of("<init>", "(ILjava/lang/String;J)V"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a multi-file facade's forwarders are MULTIFILE_FACADE and the parts' functions are unmarked`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val facade = build.marks("Utils")

        assertEquals(GeneratedBy.MULTIFILE_FACADE, facade.of("util1", "(I)I"))
        assertEquals(GeneratedBy.MULTIFILE_FACADE, facade.of("util1d", "(II)I"))
        assertEquals(GeneratedBy.MULTIFILE_FACADE, facade.of("util2", "(Ljava/lang/String;)Ljava/lang/String;"))
        assertEquals(GeneratedBy.MULTIFILE_FACADE, facade.of("getUtilProp", "()I"))
        assertEquals(GeneratedBy.NONE, facade.of("util1d\$default", "(IIILjava/lang/Object;)I"))
        listOf("Utils__Utils1Kt", "Utils__Utils2Kt").forEach { part ->
            val marks = build.marks(part)
            val functions = marks.all("util1") + marks.all("util1d") + marks.all("util2") + marks.all("getUtilProp")
            assertTrue(functions.isNotEmpty(), "$part holds some of the facade's functions")
            functions.forEach { assertEquals(GeneratedBy.NONE, it, part) }
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a DefaultImpls method is DEFAULT_IMPLS when it forwards under jvm-default enable, and unmarked when it holds the body (disable)`(
        version: String,
    ) {
        val marks = CompilerFixtures.kotlinc(version).marks("Greeter\$DefaultImpls")
        val expected =
            if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) GeneratedBy.DEFAULT_IMPLS else GeneratedBy.NONE

        assertEquals(expected, marks.of("greet", "($GREETER)Ljava/lang/String;"), "greet")
        assertEquals(expected, marks.of("tag", "(${GREETER}Ljava/lang/String;)Ljava/lang/String;"), "tag")
        assertEquals(expected, marks.of("getLabel", "($GREETER)Ljava/lang/String;"), "getLabel")
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a DefaultImpls forwarder is DEFAULT_IMPLS under jvm-default enable whatever its parameters, the null-checked one included`(
        version: String,
    ) {
        val marks = CompilerFixtures.kotlinc(version).marks("Describer\$DefaultImpls")
        val expected =
            if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) GeneratedBy.DEFAULT_IMPLS else GeneratedBy.NONE

        assertEquals(expected, marks.of("describe", "($DESCRIBER$STRING)$STRING"), "describe takes a non-null String")
        assertEquals(expected, marks.of("maybe", "($DESCRIBER$STRING)$STRING"), "maybe takes a nullable String")
        assertEquals(expected, marks.of("plain", "($DESCRIBER)$STRING"), "plain takes nothing")
        assertEquals(expected, marks.of("getTitle", "($DESCRIBER)$STRING"), "getTitle is a property getter")
    }

    private fun accessOf(
        version: String,
        simpleName: String,
        name: String,
    ): Int {
        var access = -1
        ClassReader(CompilerFixtures.kotlinc(version).classBytes(simpleName)).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitMethod(
                    access0: Int,
                    name0: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ) = null.also { if (name0 == name) access = access0 }
            },
            ClassReader.SKIP_CODE,
        )
        return access
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an implementing class's stub is DEFAULT_IMPLS under jvm-default disable and an unmarked bridge from 2_2`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("DescriberImpl")
        val stubs = listOf("describe", "maybe", "plain", "getTitle")

        assertEquals(GeneratedBy.NONE, marks.only("id"), "id is the class's own")
        assertEquals(GeneratedBy.NONE, marks.only("<init>"))
        if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) {
            stubs.forEach {
                assertEquals(GeneratedBy.NONE, marks.only(it), it)
                assertTrue(accessOf(version, "DescriberImpl", it) and Opcodes.ACC_BRIDGE != 0, "$it is a bridge")
            }
        } else {
            stubs.forEach {
                assertEquals(GeneratedBy.DEFAULT_IMPLS, marks.only(it), it)
                assertEquals(
                    0,
                    accessOf(version, "DescriberImpl", it) and (Opcodes.ACC_BRIDGE or Opcodes.ACC_SYNTHETIC),
                    "$it is a plain method",
                )
            }
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a stub for a generic interface's default is DEFAULT_IMPLS though its parameter and return types are the type argument`(
        version: String,
    ) {
        val marks = CompilerFixtures.kotlinc(version).marks("StringStore")
        val expected =
            if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) GeneratedBy.NONE else GeneratedBy.DEFAULT_IMPLS

        assertEquals(expected, marks.of("load", "()Ljava/lang/String;"), "load returns the type argument through a checkcast")
        assertEquals(expected, marks.of("save", "(Ljava/lang/String;)Ljava/lang/String;"), "save takes the type argument")
        assertEquals(expected, marks.of("count", "(I)J"), "count's types are not the type parameter")
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a stub in a class that reaches the default only through a sub-interface forwards to that interface's DefaultImpls and is marked`(
        version: String,
    ) {
        val marks = CompilerFixtures.kotlinc(version).marks("SubDescriberImpl")
        val expected =
            if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) GeneratedBy.NONE else GeneratedBy.DEFAULT_IMPLS

        listOf("describe", "maybe", "plain", "getTitle").forEach { assertEquals(expected, marks.only(it), it) }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an ordinary method that only forwards to a hand-written function is unmarked`(version: String) {
        assertEquals(GeneratedBy.NONE, CompilerFixtures.kotlinc(version).marks("HandForwarder").only("forwardOnly"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a call to a disable-mode stub reaches the DefaultImpls method, and under enable the bridge passes through to the interface`(
        version: String,
    ) {
        val calls = CompilerFixtures.kotlinc(version).analyze("DescriberCaller").callsOf("call", "(L$DESCRIBER_IMPL;)$STRING")
        val defaultImpls = "com.example.target.kotlinc.Describer\$DefaultImpls"

        if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) {
            assertTrue(CallEdge("com.example.target.kotlinc.Describer", "plain", "()$STRING", virtual = false) in calls, "calls: $calls")
            assertTrue(
                calls.none { it.className.endsWith("DescriberImpl") && it.methodName != "<clinit>" },
                "the bridge is passed through: $calls",
            )
        } else {
            assertTrue(CallEdge(defaultImpls, "plain", "($DESCRIBER)$STRING", virtual = false) in calls, "calls: $calls")
            assertTrue(CallEdge(defaultImpls, "describe", "($DESCRIBER$STRING)$STRING", virtual = false) in calls, "calls: $calls")
            assertTrue(
                calls.none { it.className.endsWith("DescriberImpl") && it.methodName != "<clinit>" },
                "the stub is passed through: $calls",
            )
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a stub that boxes a primitive type argument before calling DefaultImpls is DEFAULT_IMPLS`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("IntTally")
        val expected =
            if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) GeneratedBy.NONE else GeneratedBy.DEFAULT_IMPLS

        assertEquals(expected, marks.of("add", "(I)$STRING"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a virtual call to an open class's stub passes through and keeps its edge to the stub, so a subclass override stays reachable`(
        version: String,
    ) {
        val calls =
            CompilerFixtures
                .kotlinc(version)
                .analyze("OpenDescriberCaller")
                .callsOf("call", "(Lcom/example/target/kotlinc/OpenDescriber;)$STRING")

        if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) {
            assertTrue(CallEdge("com.example.target.kotlinc.OpenDescriber", "plain", "()$STRING", virtual = true) in calls, "calls: $calls")
        } else {
            assertTrue(
                CallEdge("com.example.target.kotlinc.Describer\$DefaultImpls", "plain", "($DESCRIBER)$STRING", virtual = false) in calls,
                "the stub is passed through: $calls",
            )
            assertTrue(
                CallEdge("com.example.target.kotlinc.OpenDescriber", "plain", "()$STRING", virtual = true) in calls,
                "the virtual edge to the stub is kept for the override: $calls",
            )
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a call to a stub through a class that only inherits it passes through the stub and keeps its edge to the class called`(
        version: String,
    ) {
        val build = CompilerFixtures.kotlinc(version)
        val fromCaller = build.analyzeAsMethodTier("PlainDescriberCaller").callsOf("call", "(L$PLAIN_DESCRIBER;)$STRING")
        val fromItself = build.analyzeAsMethodTier("PlainDescriber").callsOf("inherited", "()$STRING")

        listOf(fromCaller, fromItself).forEach { calls ->
            assertTrue(stubBody(version) in calls, "the inherited stub is passed through: $calls")
            assertTrue(
                CallEdge("com.example.target.kotlinc.PlainDescriber", "plain", "()$STRING", virtual = true) in calls,
                "the edge to the class called is kept: $calls",
            )
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an open class's call to its own stub passes through and keeps the virtual edge, so an override stays reachable`(version: String) {
        val calls = CompilerFixtures.kotlinc(version).analyzeAsMethodTier("OpenDescriber").callsOf("own", "()$STRING")

        assertTrue(stubBody(version) in calls, "the stub is passed through: $calls")
        assertTrue(
            CallEdge("com.example.target.kotlinc.OpenDescriber", "plain", "()$STRING", virtual = true) in calls,
            "the virtual edge to the stub is kept: $calls",
        )
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a call through the interface type reaches the DefaultImpls body under jvm-default disable, the interface method from 2_2`(
        version: String,
    ) {
        val calls = CompilerFixtures.kotlinc(version).analyzeAsMethodTier("InterfaceCaller").callsOf("call", "($DESCRIBER)$STRING")
        val viaInterface = CallEdge("com.example.target.kotlinc.Describer", "plain", "()$STRING", virtual = true)
        val defaultImplsBody =
            CallEdge("com.example.target.kotlinc.Describer\$DefaultImpls", "plain", "($DESCRIBER)$STRING", virtual = false)

        assertTrue(viaInterface in calls, "calls: $calls")
        if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) {
            assertTrue(defaultImplsBody !in calls, "the interface method holds the body: $calls")
        } else {
            assertTrue(defaultImplsBody in calls, "the abstract interface method's code is reached: $calls")
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a stub inherited from two levels up is passed through, and an inherited method that is no stub adds nothing`(version: String) {
        val analysis = CompilerFixtures.kotlinc(version).analyzeAsMethodTier("DeepDescriberCaller")
        val deep = "Lcom/example/target/kotlinc/DeepDescriber;"
        val stubCalls = analysis.callsOf("call", "($deep)$STRING")
        val ordinaryCalls = analysis.callsOf("callOrdinary", "($deep)$STRING")

        assertTrue(stubBody(version) in stubCalls, "calls: $stubCalls")
        assertTrue(CallEdge("com.example.target.kotlinc.DeepDescriber", "plain", "()$STRING", virtual = true) in stubCalls)
        assertEquals(
            listOf(CallEdge("com.example.target.kotlinc.DeepDescriber", "id", "()$STRING", virtual = true)),
            ordinaryCalls,
            "an inherited ordinary method keeps only its verbatim edge",
        )
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `the walk up stops at a superclass outside the include rules`(version: String) {
        val calls =
            CompilerFixtures
                .kotlinc(version)
                .analyzeAsMethodTier("InsideDescriberCaller")
                .callsOf("call", "(Lcom/example/target/kotlinc/InsideDescriber;)$STRING")

        assertEquals(listOf(CallEdge("com.example.target.kotlinc.InsideDescriber", "plain", "()$STRING", virtual = true)), calls)
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a super call to an inherited stub passes through with no virtual edge`(version: String) {
        val calls = CompilerFixtures.kotlinc(version).analyzeAsMethodTier("SuperCallingDescriber").callsOf("viaSuper", "()$STRING")

        assertTrue(stubBody(version) in calls, "calls: $calls")
        assertTrue(calls.none { it.virtual && it.methodName == "plain" }, "invokespecial runs exactly the stub: $calls")
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a sub-interface's DefaultImpls methods for inherited defaults are DEFAULT_IMPLS, erased and boxed ones included`(
        version: String,
    ) {
        val build = CompilerFixtures.kotlinc(version)
        val sub = build.marks("SubDescriber\$DefaultImpls")
        val strings = build.marks("StringStoreApi\$DefaultImpls")
        val ints = build.marks("IntTallyApi\$DefaultImpls")
        val subDescriber = "Lcom/example/target/kotlinc/SubDescriber;"

        listOf("describe", "maybe").forEach {
            assertEquals(GeneratedBy.DEFAULT_IMPLS, sub.of(it, "($subDescriber$STRING)$STRING"), it)
        }
        assertEquals(GeneratedBy.DEFAULT_IMPLS, sub.of("plain", "($subDescriber)$STRING"))
        assertEquals(GeneratedBy.DEFAULT_IMPLS, sub.of("getTitle", "($subDescriber)$STRING"))
        assertEquals(GeneratedBy.DEFAULT_IMPLS, strings.of("load", "(Lcom/example/target/kotlinc/StringStoreApi;)$STRING"))
        assertEquals(GeneratedBy.DEFAULT_IMPLS, strings.of("save", "(Lcom/example/target/kotlinc/StringStoreApi;$STRING)$STRING"))
        assertEquals(GeneratedBy.DEFAULT_IMPLS, strings.of("count", "(Lcom/example/target/kotlinc/StringStoreApi;I)J"))
        assertEquals(GeneratedBy.DEFAULT_IMPLS, ints.of("add", "(Lcom/example/target/kotlinc/IntTallyApi;I)$STRING"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `forwarders that box a primitive result or a suspend argument are DEFAULT_IMPLS`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val forwarders = build.marks("IntEcho\$DefaultImpls")
        val stubs = build.marks("IntEchoImpl")
        val intEcho = "Lcom/example/target/kotlinc/IntEcho;"
        val continuation = "Lkotlin/coroutines/Continuation;"
        val stubExpected =
            if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) GeneratedBy.NONE else GeneratedBy.DEFAULT_IMPLS

        assertEquals(GeneratedBy.DEFAULT_IMPLS, forwarders.of("echo", "(${intEcho}I)Ljava/lang/Integer;"))
        assertEquals(GeneratedBy.DEFAULT_IMPLS, forwarders.of("later", "(${intEcho}I$continuation)Ljava/lang/Object;"))
        assertEquals(stubExpected, stubs.of("echo", "(I)Ljava/lang/Integer;"))
        assertEquals(stubExpected, stubs.of("later", "(I$continuation)Ljava/lang/Object;"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an override that only calls super sits below the class header and is unmarked`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("SuperDescriber")

        assertEquals(GeneratedBy.NONE, marks.of("plain", "()$STRING"))
        assertEquals(GeneratedBy.NONE, marks.of("id", "()$STRING"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an open overload beside a stub is unmarked and the stubs stay DEFAULT_IMPLS`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("OverloadShelf")
        val stub = stubExpected(version)

        assertEquals(GeneratedBy.NONE, marks.of("put", "(I)Ljava/lang/Object;"), "the overload the adopter wrote: $marks")
        assertEquals(stub, marks.of("size", "()I"))
        assertEquals(stub, marks.of("put", "(Ljava/lang/Integer;)Ljava/lang/Object;"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an open overload with no boxing stub beside it is unmarked by its line`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("LoneOverload")

        assertEquals(GeneratedBy.NONE, marks.of("put", "(I)Ljava/lang/Object;"), "the overload the adopter wrote: $marks")
        assertEquals(stubExpected(version), marks.of("size", "()I"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an override of another interface's member that only calls super is unmarked`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("BothShelf")

        assertEquals(setOf(GeneratedBy.NONE), marks.all("put").toSet())
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a class whose header spans lines and carries an annotation keeps its stubs DEFAULT_IMPLS`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("HeaderShelf")
        val stub = stubExpected(version)

        assertEquals(stub, marks.of("size", "()I"))
        assertEquals(stub, marks.of("put", "(Ljava/lang/String;)Ljava/lang/Object;"))
        assertEquals(GeneratedBy.NONE, marks.of("extra", "()I"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an exact override in a class written on one line stays DEFAULT_IMPLS, the documented limit`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("OneLineShelf")

        assertEquals(stubExpected(version), marks.of("put", "(I)Ljava/lang/Object;"))
    }

    private fun stubExpected(version: String) =
        if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) GeneratedBy.NONE else GeneratedBy.DEFAULT_IMPLS

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a function's optional parameters each get an omission bit, named from the local variable table`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val topLevel = BranchSiteAnalyzer.analyze(build.classBytes("DefaultsKt")) { _, _ -> false }
        val member = BranchSiteAnalyzer.analyze(build.classBytes("Member")) { _, _ -> false }

        val defaults = topLevel.defaultSites.single { it.defaultName == "defaults\$default" }
        assertEquals("defaults", defaults.targetName)
        assertEquals(0b1110, defaults.optionalBits, "b, c and d are optional, a is required")
        assertEquals(mapOf(1 to "b", 2 to "c", 3 to "d"), defaults.parameterNames)
        assertEquals(false, defaults.overridable)

        val memberDefaults = member.defaultSites.single { it.defaultName == "memberDefaults\$default" }
        assertEquals("memberDefaults", memberDefaults.targetName)
        assertEquals(0b10, memberDefaults.optionalBits)
        assertEquals(mapOf(1 to "b"), memberDefaults.parameterNames)
        assertEquals(false, memberDefaults.overridable, "a final class's method")
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a JvmOverloads constructor and function resolve their default-filling twins`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val overloaded = BranchSiteAnalyzer.analyze(build.classBytes("Overloaded")) { _, _ -> false }
        val topLevel = BranchSiteAnalyzer.analyze(build.classBytes("DefaultsKt")) { _, _ -> false }

        assertEquals(0b110, overloaded.defaultSites.single { it.defaultName == "<init>" }.optionalBits)
        assertEquals(0b10, overloaded.defaultSites.single { it.defaultName == "mem\$default" }.optionalBits)
        assertEquals(0b110, topLevel.defaultSites.single { it.defaultName == "overloads\$default" }.optionalBits)
    }

    private fun suspendKept(
        version: String,
        owner: String,
        method: String,
    ): Pair<List<BranchSite>, List<BranchSite>> {
        val sites =
            CompilerFixtures
                .kotlinc(version)
                .analyzeBranches(owner)
                .sites
                .filter { it.methodName == method }
        return sites.filter { it.dropReason == null } to sites.filter { it.dropReason != null }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a top-level suspend function keeps only its own conditional`(version: String) {
        val (kept, dropped) = suspendKept(version, "SuspendsKt", "topLevel")

        assertEquals(listOf(lineOf("topLevel-if")), kept.map { it.line }, "sites: ${kept + dropped}")
        assertTrue(dropped.any { it.dropReason == BranchDropReason.COROUTINE_MACHINERY })
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a member suspend function keeps only its own conditional`(version: String) {
        val (kept, dropped) = suspendKept(version, "Holder", "member")

        assertEquals(listOf(lineOf("member-if")), kept.map { it.line }, "sites: ${kept + dropped}")
        assertTrue(dropped.any { it.dropReason == BranchDropReason.COROUTINE_MACHINERY })
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a suspend lambda's invokeSuspend keeps only its own conditional`(version: String) {
        val (kept, dropped) = suspendKept(version, "SuspendsKt\$lam\$1", "invokeSuspend")

        assertEquals(listOf(lineOf("lambda-if")), kept.map { it.line }, "sites: ${kept + dropped}")
        assertTrue(dropped.any { it.dropReason == BranchDropReason.COROUTINE_MACHINERY })
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a function suspending through suspendCoroutine drops the stack-form suspended compare as machinery and keeps no site`(
        version: String,
    ) {
        val (kept, dropped) = suspendKept(version, "SuspendsKt", "leaf")

        assertEquals(emptyList(), kept.map { it.line }, "sites: ${kept + dropped}")
        assertEquals(listOf(BranchDropReason.COROUTINE_MACHINERY), dropped.map { it.dropReason })
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a when over an enum is rebuilt with constant labels, else last and the subject as condition`(version: String) {
        val analysis = CompilerFixtures.kotlinc(version).analyzeBranches("Switches")

        val withElse = kept(analysis, "enumWithElse").single()
        assertEquals(listOf("RED", "BLUE", "default"), outcomes(withElse))
        assertEquals(listOf(code("color")), withElse.site.condition)

        val exhaustive = kept(analysis, "enumExhaustive").single()
        assertEquals(
            listOf("RED", "BLUE", "GREEN"),
            outcomes(exhaustive),
            "labels follow the map class, and the throwing default is not listed",
        )
        assertTrue(exhaustive.site.throwingDefault)
        assertEquals(listOf(code("color")), exhaustive.site.condition)
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a when over an enum keeps its labels and subject however kotlinc holds the subject`(version: String) {
        val analysis = CompilerFixtures.kotlinc(version).analyzeBranches("Switches")

        fun read(method: String) = kept(analysis, method).single().let { Triple(outcomes(it), it.site.condition, it.site.throwingDefault) }

        val all = listOf("RED", "BLUE", "GREEN")
        assertEquals(Triple(all, listOf(code("holder.color")), true), read("enumProperty"))
        assertEquals(Triple(all, listOf(code("holder.color")), true), read("enumSubjectVal"))
        assertEquals(
            Triple(listOf("RED", "BLUE", "default"), listOf(code("holder.color")), false),
            read("enumSubjectValWithElse"),
        )
        assertEquals(Triple(listOf("null") + all, listOf(code("color")), true), read("enumNullable"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `the side of an exhaustive when that only throws is THROW_ONLY`(version: String) {
        val analysis = CompilerFixtures.kotlinc(version).analyzeBranches("Switches")

        val methods =
            listOf("sealedWhen", "sealedSubjectVal", "booleanWhen", "suspendBooleanWhen", "nullableBooleanWhen", "sealedInInlinedDefault")
        for (method in methods) {
            val routines = kept(analysis, method).map { site -> site.outcomes.map { it.routine } }
            assertEquals(1, routines.last().count { it == RoutineKind.THROW_ONLY }, "$method: $routines")
            assertEquals(1, routines.flatten().count { it == RoutineKind.THROW_ONLY }, "$method: $routines")
        }
        assertEquals(2, kept(analysis, "suspendBooleanWhen").size)
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an exhaustive when over an enum in an inlined default argument lists no default`(version: String) {
        val analysis = CompilerFixtures.kotlinc(version).analyzeBranches("Switches")

        for (method in listOf("enumInInlinedDefault", "enumNameInInlinedDefault")) {
            val site = kept(analysis, method).single()
            assertEquals(listOf("RED", "GREEN", "BLUE"), outcomes(site), method)
            assertTrue(site.site.throwingDefault, method)
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a when over a string drops the hash switch and reads each equals check, the Aa and BB collision included`(version: String) {
        val analysis = CompilerFixtures.kotlinc(version).analyzeBranches("Switches")
        val sites = kept(analysis, "stringWhen")

        assertEquals(
            listOf(
                listOf(code("status != "), literal("Aa")),
                listOf(code("status != "), literal("BB")),
                listOf(code("status != "), literal("closed")),
                listOf(code("status != "), literal("done")),
                listOf(code("status == "), literal("open")),
            ),
            sites.map { it.site.condition },
        )
        assertEquals(listOf(BranchDropReason.SWITCH_LOWERING), dropped(analysis, "stringWhen").map { it.dropReason })
        assertEquals(
            listOf(
                listOf(BranchRole.TAKEN, BranchRole.FALL_THROUGH),
                listOf(BranchRole.TAKEN),
                listOf(BranchRole.TAKEN),
                listOf(BranchRole.TAKEN),
                listOf(BranchRole.FALL_THROUGH),
            ),
            sites.map { site -> site.outcomes.map { it.role } },
        )
    }

    private fun CompilerFixtures.Build.entries(simpleName: String) = markEntries(simpleName)

    private fun List<Triple<String, String, GeneratedBy>>.marksOf(
        predicate: (name: String, descriptor: String) -> Boolean,
    ): List<GeneratedBy> = filter { predicate(it.first, it.second) }.map { it.third }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a value class's -impl statics and boxed forwarders are VALUE_CLASS whatever the underlying type`(version: String) {
        val build = CompilerFixtures.kotlinc(version)

        listOf("Id" to "I", "Label" to STRING, "Wide" to "J").forEach { (name, underlying) ->
            val marks = build.marks(name)
            val self = "Lcom/example/target/kotlinc/$name;"
            assertEquals(GeneratedBy.VALUE_CLASS, marks.of("equals-impl", "(${underlying}Ljava/lang/Object;)Z"), "$name.equals-impl")
            assertEquals(GeneratedBy.VALUE_CLASS, marks.of("equals-impl0", "($underlying$underlying)Z"), "$name.equals-impl0")
            assertEquals(GeneratedBy.VALUE_CLASS, marks.of("hashCode-impl", "($underlying)I"), "$name.hashCode-impl")
            assertEquals(GeneratedBy.VALUE_CLASS, marks.of("toString-impl", "($underlying)$STRING"), "$name.toString-impl")
            assertEquals(GeneratedBy.VALUE_CLASS, marks.only("equals"), "$name.equals")
            assertEquals(GeneratedBy.VALUE_CLASS, marks.only("hashCode"), "$name.hashCode")
            assertEquals(GeneratedBy.VALUE_CLASS, marks.only("toString"), "$name.toString")
            assertEquals(GeneratedBy.NONE, marks.of("constructor-impl", "($underlying)$underlying"), "$name.constructor-impl")
            assertEquals(GeneratedBy.NONE, marks.of("box-impl", "($underlying)$self"), "$name.box-impl")
            assertEquals(GeneratedBy.NONE, marks.of("unbox-impl", "()$underlying"), "$name.unbox-impl")
            assertEquals(GeneratedBy.NONE, marks.only("<init>"), "$name.<init>")
            assertTrue(build.entries(name).marksOf { n, _ -> n.startsWith("get") }.all { it == GeneratedBy.NONE }, "$name getter")
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a value class's hand-written toString and its own members stay unmarked, the generated ones are marked`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("Shout")

        assertEquals(GeneratedBy.NONE, marks.of("toString-impl", "($STRING)$STRING"), "toString-impl holds the adopter's body")
        assertEquals(GeneratedBy.NONE, marks.only("toString"), "toString forwards to the adopter's body")
        assertEquals(GeneratedBy.NONE, marks.of("twice-impl", "($STRING)$STRING"), "twice-impl is the adopter's member")
        assertEquals(GeneratedBy.VALUE_CLASS, marks.only("hashCode"))
        assertEquals(GeneratedBy.VALUE_CLASS, marks.only("equals"))
        assertEquals(GeneratedBy.VALUE_CLASS, marks.of("hashCode-impl", "($STRING)I"))
        assertEquals(GeneratedBy.VALUE_CLASS, marks.of("equals-impl", "(${STRING}Ljava/lang/Object;)Z"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a value class's init block keeps constructor-impl unmarked`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("Checked")

        assertEquals(GeneratedBy.NONE, marks.of("constructor-impl", "(I)I"))
        assertEquals(GeneratedBy.VALUE_CLASS, marks.only("toString"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a value class's interface override forwards to its static and is VALUE_CLASS, the static holding the adopter's body is not`(
        version: String,
    ) {
        val marks = CompilerFixtures.kotlinc(version).marks("Rank")

        assertEquals(GeneratedBy.VALUE_CLASS, marks.of("compareTo-yZqmlhs", "(I)I"), "the boxed forwarder")
        assertEquals(GeneratedBy.NONE, marks.of("compareTo-yZqmlhs", "(II)I"), "the static holds the adopter's body")
        assertEquals(GeneratedBy.NONE, marks.of("compareTo", "(Ljava/lang/Object;)I"), "the bridge")
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a call to a value class's boxed forwarder passes through to its static`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val caller = "com/example/target/kotlinc/RankCaller"
        val writer = ClassWriter(0)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER, caller, null, "java/lang/Object", null)
        writer.visitMethod(Opcodes.ACC_PUBLIC, "call", "(Lcom/example/target/kotlinc/Rank;)$STRING", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 1)
            visitMethodInsn(Opcodes.INVOKEVIRTUAL, "com/example/target/kotlinc/Rank", "toString", "()$STRING", false)
            visitInsn(Opcodes.ARETURN)
            visitMaxs(1, 2)
            visitEnd()
        }
        writer.visitEnd()
        val calls =
            BranchSiteAnalyzer
                .analyze(writer.toByteArray(), build.lookup, includePackages = listOf("com.example.target")) { _, _ -> true }
                .callsOf("call", "(Lcom/example/target/kotlinc/Rank;)$STRING")

        assertTrue(CallEdge("com.example.target.kotlinc.Rank", "toString-impl", "(I)$STRING", virtual = false) in calls, "calls: $calls")
        assertTrue(calls.none { it.methodName == "toString" }, "the forwarder is passed through: $calls")
    }

    private fun dataMembers(
        version: String,
        simpleName: String,
    ): List<Pair<String, GeneratedBy>> =
        CompilerFixtures
            .kotlinc(version)
            .markEntries(simpleName)
            .filter { (name, _, _) ->
                (name.startsWith("component") || name == "copy" || name.startsWith("copy-") || name in OBJECT_METHOD_NAMES) &&
                    !name.contains('$')
            }.map { it.first to it.third }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a data class with value-class properties has every mangled componentN and copy, and equals, hashCode and toString, DATA_CLASS`(
        version: String,
    ) {
        listOf("IdAndCount" to 2, "IdLabelCount" to 3, "MaybeId" to 2).forEach { (name, components) ->
            val members = dataMembers(version, name)
            assertEquals(components + 1 + 3, members.size, "$name members: $members")
            members.forEach { (member, mark) -> assertEquals(GeneratedBy.DATA_CLASS, mark, "$name.$member") }
        }
        val named = CompilerFixtures.kotlinc(version).markEntries("IdAndCount").map { it.first }
        assertTrue(named.any { it.startsWith("component1-") }, "component1 is mangled: $named")
        assertTrue(named.any { it.startsWith("copy-") }, "copy is mangled: $named")
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a plain class that writes the data-class names itself is unmarked, mangled or not`(version: String) {
        listOf("PlainParts", "PlainMangledParts").forEach { name ->
            val members = dataMembers(version, name)
            assertTrue(members.size >= 6, "$name members: $members")
            members.forEach { (member, mark) -> assertEquals(GeneratedBy.NONE, mark, "$name.$member") }
        }
    }

    private fun stubExpectation(version: String): GeneratedBy =
        if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) GeneratedBy.NONE else GeneratedBy.DEFAULT_IMPLS

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a stub that boxes a value-class argument and unboxes its result, or returns the value class, is DEFAULT_IMPLS`(version: String) {
        listOf("ValueStoreOfId", "IdStoreApiImpl").forEach { name ->
            val entries = CompilerFixtures.kotlinc(version).markEntries(name)
            val put = entries.single { it.first.startsWith("put-") }
            val get = entries.single { it.first.startsWith("get-") }

            assertEquals(stubExpectation(version), put.third, "$name.${put.first}")
            assertEquals(stubExpectation(version), get.third, "$name.${get.first}")
            assertEquals(GeneratedBy.NONE, entries.single { it.first == "put" }.third, "$name.put is a bridge")
            assertEquals(GeneratedBy.NONE, entries.single { it.first == "get" }.third, "$name.get is a bridge")
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a stub that drops a Unit result is DEFAULT_IMPLS, and an override that calls super is not`(version: String) {
        val build = CompilerFixtures.kotlinc(version)

        listOf("ValueStoreOfUnit", "UnitStoreApiImpl").forEach { name ->
            assertEquals(stubExpectation(version), build.marks(name).of("put", "(Lkotlin/Unit;)V"), "$name.put")
            assertEquals(stubExpectation(version), build.marks(name).of("get", "()Lkotlin/Unit;"), "$name.get")
        }
        assertEquals(GeneratedBy.NONE, build.marks("UnitStoreOverride").of("put", "(Lkotlin/Unit;)V"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an overload the adopter wrote that boxes, drops or unboxes like a stub is unmarked`(version: String) {
        val build = CompilerFixtures.kotlinc(version)

        assertEquals(GeneratedBy.NONE, build.markEntries("OverloadById").single { it.first.startsWith("put-") }.third)
        assertEquals(GeneratedBy.NONE, build.marks("OverloadDropsResult").of("put", "(I)V"))
        assertEquals(GeneratedBy.NONE, build.marks("OverloadBoxesInt").of("put", "(I)Ljava/lang/Object;"))
        if (!CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) {
            assertEquals(GeneratedBy.NONE, build.markEntries("OverloadByIdApi\$DefaultImpls").single { it.first.startsWith("put-") }.third)
            assertEquals(
                GeneratedBy.NONE,
                build.marks("OverloadDropsResultApi\$DefaultImpls").of("put", "(Lcom/example/target/kotlinc/OverloadDropsResultApi;I)V"),
            )
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a stub whose type argument is a variable an enclosing class or function declares is DEFAULT_IMPLS`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val expected = stubExpectation(version)
        val charSequence = "Ljava/lang/CharSequence;"

        listOf("EnclosingStore\$Inner", "EnclosingMidStore\$Inner").forEach { name ->
            assertEquals(expected, build.marks(name).of("put", "($charSequence)$charSequence"), "$name.put")
            assertEquals(expected, build.marks(name).of("get", "()$charSequence"), "$name.get")
        }
        assertEquals(expected, build.marks("ValueClassesKt\$anonymousStore\$1").of("put", "($charSequence)$charSequence"), "anonymous put")
        val number = "Ljava/lang/Number;"
        assertEquals(expected, build.marks("ValueClassesKt\$localStore\$LocalStore").of("put", "($number)$number"), "local put")
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an overload that boxes beside the real stub at a nullable type argument is unmarked`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val integer = "Ljava/lang/Integer;"
        val id = "Lcom/example/target/kotlinc/Id;"

        assertEquals(GeneratedBy.NONE, build.marks("NullableIntOverload").of("put", "(I)$integer"))
        assertEquals(stubExpectation(version), build.marks("NullableIntOverload").of("put", "($integer)$integer"))
        assertEquals(
            GeneratedBy.NONE,
            build
                .markEntries("NullableIdOverload")
                .single {
                    it.first.startsWith("put-") && it.second == "(I)$id"
                }.third,
        )
        assertEquals(
            stubExpectation(version),
            build.markEntries("NullableIdOverload").single { it.first.startsWith("put-") && it.second == "($id)$id" }.third,
        )
        if (!CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) {
            val api = "Lcom/example/target/kotlinc/NullableIntOverloadApi;"
            assertEquals(GeneratedBy.NONE, build.marks("NullableIntOverloadApi\$DefaultImpls").of("put", "(${api}I)$integer"))
            assertEquals(GeneratedBy.DEFAULT_IMPLS, build.marks("NullableIntOverloadApi\$DefaultImpls").of("put", "($api$integer)$integer"))
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an overload that boxes for super with no stub beside it is unmarked`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val integer = "Ljava/lang/Integer;"
        val id = "Lcom/example/target/kotlinc/Id;"

        assertEquals(GeneratedBy.NONE, build.marks("OverrideAndOverload").of("put", "(I)$integer"))
        assertEquals(GeneratedBy.NONE, build.markEntries("AbstractOverrideAndOverload").single { it.second == "(I)$id" }.third)
        assertEquals(GeneratedBy.NONE, build.markEntries("GenericBoundOverload").single { it.second == "(I)$id" }.third)
        if (!CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) {
            val api = "Lcom/example/target/kotlinc/OverrideAndOverloadApi;"
            assertEquals(GeneratedBy.NONE, build.marks("OverrideAndOverloadApi\$DefaultImpls").of("put", "(${api}I)$integer"))
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a stub kotlinc regenerates from a reified inline function is DEFAULT_IMPLS`(version: String) {
        val charSequence = "Ljava/lang/CharSequence;"
        val marks = CompilerFixtures.kotlinc(version).marks("ValueClassesKt\$callsInlinedStore\$\$inlined\$inlinedStore\$1")

        assertEquals(stubExpectation(version), marks.of("put", "($charSequence)$charSequence"))
        assertEquals(stubExpectation(version), marks.of("get", "()$charSequence"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an overload whose type matches some type argument but not the called parameter is unmarked`(version: String) {
        val build = CompilerFixtures.kotlinc(version)

        assertEquals(GeneratedBy.NONE, build.markEntries("LogOverloadById").single { it.first.startsWith("log-") }.third)
        assertEquals(GeneratedBy.NONE, build.marks("LogOverloadByInt").of("log", "(I)Ljava/lang/Object;"))
        assertEquals(GeneratedBy.NONE, build.marks("LogOverloadByString").of("log", "(Ljava/lang/String;)Ljava/lang/Object;"))
        assertEquals(GeneratedBy.NONE, build.marks("OverloadByString").of("put", "(Ljava/lang/String;)Ljava/lang/Object;"))
        if (!CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) {
            assertEquals(GeneratedBy.NONE, build.markEntries("LogOverloadApi\$DefaultImpls").single { it.first.startsWith("log-") }.third)
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a value class's static for an inherited default is VALUE_CLASS, and its stub is DEFAULT_IMPLS`(version: String) {
        val marks = CompilerFixtures.kotlinc(version).marks("GreetingId")

        assertEquals(GeneratedBy.VALUE_CLASS, marks.of("greet-impl", "(I)$STRING"))
        if (!CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(
                version,
            )
        ) {
            assertEquals(GeneratedBy.DEFAULT_IMPLS, marks.of("greet", "()$STRING"))
        }
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a sub-interface's DefaultImpls forwarders that box, unbox or drop a Unit result are DEFAULT_IMPLS`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val ids = build.markEntries("IdStoreApi\$DefaultImpls")

        assertEquals(GeneratedBy.DEFAULT_IMPLS, ids.single { it.first.startsWith("put-") }.third)
        assertEquals(GeneratedBy.DEFAULT_IMPLS, ids.single { it.first.startsWith("get-") }.third)
        assertEquals(
            GeneratedBy.DEFAULT_IMPLS,
            build.marks("UnitStoreApi\$DefaultImpls").of("put", "(Lcom/example/target/kotlinc/UnitStoreApi;Lkotlin/Unit;)V"),
        )
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a suspend forwarder that returns Unit after the suspended check is DEFAULT_IMPLS only with its receiver cast, or under enable`(
        version: String,
    ) {
        val build = CompilerFixtures.kotlinc(version)
        val descriptor = "(Lcom/example/target/kotlinc/SuspendDefaultSub;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;"
        val overrideDescriptor = "(Lcom/example/target/kotlinc/SuspendDefaultOverride;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;"

        assertEquals(GeneratedBy.DEFAULT_IMPLS, build.marks("SuspendDefaultSub\$DefaultImpls").of("run", descriptor))
        assertEquals(
            if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) GeneratedBy.DEFAULT_IMPLS else GeneratedBy.NONE,
            build.marks("SuspendDefaultOverride\$DefaultImpls").of("run", overrideDescriptor),
            "under disable an override that calls super compiles to the same tail without the cast",
        )
    }

    private fun CompilerFixtures.Build.markOf(
        simpleName: String,
        namePrefix: String,
        descriptor: String,
    ): GeneratedBy = markEntries(simpleName).single { it.first.startsWith(namePrefix) && it.second == descriptor }.third

    private fun CompilerFixtures.Build.markNamed(
        simpleName: String,
        name: String,
        descriptor: String,
    ): GeneratedBy = markEntries(simpleName).single { it.first == name && it.second == descriptor }.third

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a value class's static for an inherited default that null-checks a parameter is VALUE_CLASS`(version: String) {
        val build = CompilerFixtures.kotlinc(version)

        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("GreetingByInt", "greet-impl", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("GreetingByString", "greet-impl", "($STRING$STRING)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("StringEchoing", "echo-impl", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("ItemOwner", "put-impl", "(I$STRING)$STRING"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a value class's static for an inherited default whose name carries the hash is VALUE_CLASS`(version: String) {
        val build = CompilerFixtures.kotlinc(version)

        assertEquals(GeneratedBy.VALUE_CLASS, build.markOf("TaggedId", "tag-", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markOf("MakerId", "make-", "(I)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markOf("IdTakerLabel", "take-", "(${STRING}I)I"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markOf("IdEchoing", "echo-", "(II)I"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a value class's static for an inherited default that casts a generic result or an argument is VALUE_CLASS`(version: String) {
        val build = CompilerFixtures.kotlinc(version)

        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("StringSource", "get-impl", "(I)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("ItemOwner", "get-impl", "(I)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("ItemOwner", "getItem-impl", "(I)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("IntEchoing", "echo-impl", "(II)Ljava/lang/Integer;"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markOf("SpreadValue", "m-", "(J$STRING${STRING}J$STRING$STRING)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markOf("MidValue", "f-impl", "(I$STRING)I"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a value class's static for an inherited default that unboxes null-safely or boxes null-safely is VALUE_CLASS`(version: String) {
        val build = CompilerFixtures.kotlinc(version)

        assertEquals(GeneratedBy.VALUE_CLASS, build.markOf("LabelSource", "get-", "(I)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markOf("LabelTakesValue", "take-", "(I$STRING)I"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a static an adopter writes beside an inherited default stays unmarked, and so do the members that call it`(version: String) {
        val build = CompilerFixtures.kotlinc(version)

        assertEquals(GeneratedBy.NONE, build.markNamed("BacktickGreeting", "greet-impl-impl", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("BacktickGreeting", "greet-impl", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.NONE, build.markNamed("MemberCalls", "greetAgain-impl", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.NONE, build.markNamed("MemberCalls", "greetPrivately-impl", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.NONE, build.markNamed("MemberCalls", "echoAgain-impl", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.NONE, build.markOf("MemberCalls", "tagAgain-", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.NONE, build.markNamed("OverrideGreeting", "greet-impl", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.NONE, build.markNamed("OverrideEchoing", "echo-impl", "(I$STRING)$STRING"))
        assertEquals(GeneratedBy.NONE, build.markOf("OverrideTags", "tag-", "(I$STRING)$STRING"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a stub that casts an argument or a boxed primitive to the bound of its type variable is DEFAULT_IMPLS`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val expected = stubExpectation(version)

        assertEquals(expected, build.marks("MidOfString").of("f", "($STRING)I"))
        assertEquals(expected, build.marks("MidNullableOfString").of("f", "($STRING)I"))
        assertEquals(expected, build.marks("MidReturnsString").of("pick", "($STRING)$STRING"))
        assertEquals(expected, build.marks("IntMid").of("f", "(I)I"))
        assertEquals(expected, build.marks("MidValue").of("f", "($STRING)I"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a stub that boxes or unboxes null-safely at a value class over a reference is DEFAULT_IMPLS`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val expected = stubExpectation(version)

        assertEquals(expected, build.markOf("LabelHolds", "get-", "()$STRING"))
        assertEquals(expected, build.markOf("LabelHolds", "getItem-", "()$STRING"))
        assertEquals(expected, build.markOf("LabelHolds", "put-", "($STRING)$STRING"))
        assertEquals(expected, build.markOf("LabelTakes", "take-", "($STRING)I"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an override that calls super and compiles to a stub's bytes is unmarked`(version: String) {
        val build = CompilerFixtures.kotlinc(version)

        assertEquals(GeneratedBy.NONE, build.marks("OverrideMidNullable").of("f", "($STRING)I"))
        assertEquals(GeneratedBy.NONE, build.marks("OverloadMidNullable").of("f", "($STRING)I"))
        assertEquals(GeneratedBy.NONE, build.markOf("LabelHoldsOverride", "get-", "()$STRING"))
        assertEquals(GeneratedBy.NONE, build.markOf("LabelHoldsOverride", "getItem-", "()$STRING"))
        assertEquals(GeneratedBy.NONE, build.markOf("LabelTakesOverride", "take-", "($STRING)I"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `a sub-interface's DefaultImpls forwarder that casts, or boxes or unboxes null-safely, is DEFAULT_IMPLS`(version: String) {
        if (CompilerFixtures.kotlincDefaultsToJvmDefaultEnable(version)) return
        val build = CompilerFixtures.kotlinc(version)
        val midApi = "Lcom/example/target/kotlinc/MidApi;"
        val holds = "Lcom/example/target/kotlinc/LabelHoldsApi;"
        val takes = "Lcom/example/target/kotlinc/LabelTakesApi;"

        assertEquals(GeneratedBy.DEFAULT_IMPLS, build.marks("MidApi\$DefaultImpls").of("f", "($midApi$STRING)I"))
        assertEquals(GeneratedBy.DEFAULT_IMPLS, build.markOf("LabelHoldsApi\$DefaultImpls", "get-", "($holds)$STRING"))
        assertEquals(GeneratedBy.DEFAULT_IMPLS, build.markOf("LabelHoldsApi\$DefaultImpls", "getItem-", "($holds)$STRING"))
        assertEquals(GeneratedBy.DEFAULT_IMPLS, build.markOf("LabelHoldsApi\$DefaultImpls", "put-", "($holds$STRING)$STRING"))
        assertEquals(GeneratedBy.DEFAULT_IMPLS, build.markOf("LabelTakesApi\$DefaultImpls", "take-", "($takes$STRING)I"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an override that reaches the default through the interface has a static with a default's body and stays unmarked`(
        version: String,
    ) {
        val build = CompilerFixtures.kotlinc(version)
        val pair = "(I$STRING$STRING)$STRING"

        assertEquals(GeneratedBy.NONE, build.markNamed("Adapter", "m-OocRtvI", pair), "the override")
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("Adapter", "m-H71NLlU", pair), "kotlinc's inherited static")
        assertEquals(GeneratedBy.NONE, build.markNamed("TakeAdapter", "take-fQMbgJc", "(I$STRING$STRING)I"), "the override")
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("TakeAdapter", "take-NWzkCTk", "(I$STRING$STRING)I"))
        assertEquals(GeneratedBy.NONE, build.markNamed("OverrideSelf", "put-impl", "(I$STRING)$STRING"), "the recursive override")
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("OverrideSelf", "get-impl", "(I)$STRING"))
    }

    @ParameterizedTest(name = "kotlinc {0}")
    @MethodSource("versions")
    fun `an overload whose static is final or private and has a default's body stays unmarked`(version: String) {
        val build = CompilerFixtures.kotlinc(version)
        val pair = "(I$STRING$STRING)$STRING"

        assertEquals(GeneratedBy.NONE, build.markNamed("OverloadPair", "m-H71NLlU", pair), "the final static")
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("OverloadPair", "m-51z027c", pair), "kotlinc's inherited static")
        assertEquals(GeneratedBy.NONE, build.markNamed("PrivateOverloadPair", "m-H71NLlU", pair), "the private static")
        assertEquals(GeneratedBy.VALUE_CLASS, build.markNamed("PrivateOverloadPair", "m-51z027c", pair))
    }
}
