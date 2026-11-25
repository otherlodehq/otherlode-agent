package dev.otherlode.instrumentation.branch

import dev.otherlode.export.RoutineKind
import dev.otherlode.export.RoutineKind.FINALLY_COPY
import dev.otherlode.export.RoutineKind.NONE
import dev.otherlode.export.RoutineKind.NULL_DEFAULT
import dev.otherlode.export.RoutineKind.THROW_ONLY
import net.bytebuddy.jar.asm.ClassReader
import net.bytebuddy.jar.asm.ClassVisitor
import net.bytebuddy.jar.asm.ClassWriter
import net.bytebuddy.jar.asm.Label
import net.bytebuddy.jar.asm.MethodVisitor
import net.bytebuddy.jar.asm.Opcodes
import org.eclipse.jdt.core.compiler.batch.BatchCompiler
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoutineOutcomeTest {
    private val fixtureLookup: (String) -> ByteArray? = { internalName ->
        listOf("kotlin", "java")
            .map { File("build/classes/$it/test/$internalName.class") }
            .firstOrNull { it.isFile }
            ?.readBytes()
    }

    private fun analysis(bytes: ByteArray) =
        BranchSiteAnalyzer.analyze(bytes, fixtureLookup, includePackages = listOf("com.example")) { name, _ -> name != "<init>" }

    private val kotlin by lazy {
        analysis(File("build/classes/kotlin/test/com/example/target/RoutineTarget.class").readBytes())
    }

    private val java by lazy {
        analysis(File("build/classes/java/test/com/example/target/RoutineJavaTarget.class").readBytes())
    }

    private fun kinds(
        analysis: BranchSiteAnalyzer.Analysis,
        method: String,
    ): List<List<RoutineKind>> = analysis.keptSites.filter { it.site.methodName == method }.map { site -> site.outcomes.map { it.routine } }

    @Test
    fun `the null side of a safe call is a null default`() {
        assertEquals(listOf(listOf(NULL_DEFAULT, NONE)), kinds(kotlin, "safeCall"))
    }

    @Test
    fun `the null side of an elvis with a constant or a return is a null default`() {
        // kotlinc tests `ifnonnull`, so the fall-through is the null side.
        assertEquals(listOf(listOf(NONE, NULL_DEFAULT)), kinds(kotlin, "elvisConstant"))
        assertEquals(listOf(listOf(NONE, NULL_DEFAULT)), kinds(kotlin, "elvisReturn"))
    }

    @Test
    fun `a null side that increments a counter is not a null default`() {
        assertEquals(listOf(listOf(NONE, NONE), listOf(NONE, NONE)), kinds(kotlin, "countMissing"))
    }

    @Test
    fun `an elvis whose null side calls a function is not routine on either side`() {
        assertEquals(listOf(listOf(NONE, NONE)), kinds(kotlin, "elvisCall"))
    }

    @Test
    fun `an elvis whose null side only throws is throw only`() {
        assertEquals(listOf(listOf(NONE, THROW_ONLY)), kinds(kotlin, "elvisThrow"))
    }

    @Test
    fun `an elvis with error and a lateinit read in its message is throw only, and so is the lateinit check`() {
        assertEquals(listOf(listOf(NONE, THROW_ONLY), listOf(NONE, THROW_ONLY)), kinds(kotlin, "elvisError"))
    }

    @Test
    fun `a lateinit check's throwing side is throw only`() {
        assertEquals(listOf(listOf(NONE, THROW_ONLY)), kinds(kotlin, "lateinitName"))
    }

    @Test
    fun `the throwing else of an exhaustive when is throw only`() {
        assertEquals(listOf(listOf(NONE, NONE), listOf(THROW_ONLY, NONE)), kinds(kotlin, "sealedWhen"))
        assertEquals(listOf(listOf(NONE, NONE), listOf(THROW_ONLY, NONE)), kinds(kotlin, "instanceWhen"))
    }

    @Test
    fun `a hand-written guard that only throws is throw only, and one that logs first is not`() {
        assertEquals(listOf(listOf(NONE, THROW_ONLY)), kinds(kotlin, "guardThrow"))
        assertEquals(listOf(listOf(NONE, THROW_ONLY)), kinds(java, "guardThrow"))
        assertEquals(listOf(listOf(NONE, NONE)), kinds(kotlin, "guardLogThenThrow"))
    }

    @Test
    fun `a check that calls nothing is not routine when it is not a null check`() {
        assertEquals(listOf(listOf(NONE, NONE)), kinds(kotlin, "capTotal"))
    }

    @Test
    fun `the null side of a Java early return is a null default`() {
        assertEquals(listOf(listOf(NONE, NULL_DEFAULT)), kinds(java, "earlyReturn"))
    }

    @Test
    fun `a finally body's exception-path copy is a finally copy and its normal copy is not`() {
        assertEquals(listOf(listOf(NONE, NONE), listOf(FINALLY_COPY, FINALLY_COPY)), kinds(kotlin, "tryFinally"))
        assertEquals(listOf(listOf(NONE, NONE), listOf(FINALLY_COPY, FINALLY_COPY)), kinds(java, "tryFinally"))
    }

    @Test
    fun `a guard whose throw the method catches itself is not throw only`() {
        assertEquals(listOf(listOf(NONE, NONE)), kinds(java, "caughtGuard"))
    }

    @Test
    fun `a guard whose throw a catch that may recover takes is not throw only`() {
        assertEquals(listOf(NONE, NONE), kinds(java, "caughtGuardThatMayRecover").first())
    }

    @Test
    fun `a finally body's exception-path copy is a finally copy even where it uses locals of its own`() {
        val local = kinds(kotlin, "finallyWithLocal")
        assertEquals(2, local.size, "$local")
        assertTrue(FINALLY_COPY !in local[0], "$local")
        assertEquals(listOf(FINALLY_COPY, FINALLY_COPY), local[1])
        for ((language, analysis) in listOf("kotlin" to kotlin, "java" to java)) {
            val loop = kinds(analysis, "finallyWithLoop")
            assertEquals(4, loop.size, "$language: $loop")
            assertTrue(loop.take(2).none { FINALLY_COPY in it }, "$language: $loop")
            assertEquals(List(2) { listOf(FINALLY_COPY, FINALLY_COPY) }, loop.drop(2), "$language: $loop")
        }
    }

    @Test
    fun `without a local variable table, a slot both copies share never pairs with another, so no false twin`() {
        val withoutLocals = ClassWriter(0)
        ClassReader(File("build/classes/java/test/com/example/target/RoutineJavaTarget.class").readBytes()).accept(
            object : ClassVisitor(Opcodes.ASM9, withoutLocals) {
                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): MethodVisitor =
                    object : MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, descriptor, signature, exceptions)) {
                        override fun visitLocalVariable(
                            name: String,
                            descriptor: String,
                            signature: String?,
                            start: Label,
                            end: Label,
                            index: Int,
                        ) {}
                    }
            },
            0,
        )
        val stripped = analysis(withoutLocals.toByteArray())

        assertEquals(listOf(listOf(NONE, NONE), listOf(NONE, NONE)), kinds(stripped, "oneLineFinally"))
        assertEquals(listOf(listOf(NONE, NONE), listOf(NONE, NONE)), kinds(stripped, "oneLineFinallyLocals"))
        assertEquals(listOf(FINALLY_COPY, FINALLY_COPY), kinds(stripped, "finallyWithLoop")[2], "an unnamed body local still pairs")
    }

    @Test
    fun `a guard whose throw a nested handler inside the catch recovers from is not throw only`() {
        assertEquals(listOf(NONE, NONE), kinds(java, "caughtGuardNestedRecovery").single())
    }

    @Test
    fun `a guard whose throw a catch recovers from without a return is not throw only`() {
        assertEquals(listOf(NONE, NONE), kinds(java, "caughtGuardFallsThrough").first())
        assertEquals(listOf(NONE, NONE), kinds(java, "caughtGuardContinues")[1])
        assertEquals(listOf(NONE, NONE), kinds(kotlin, "caughtGuardExpression").first())
    }

    @Test
    fun `a guard whose throw a catch only wraps and throws again is throw only`() {
        assertEquals(listOf(NONE, THROW_ONLY), kinds(java, "caughtGuardWrapped").single())
    }

    @Test
    fun `a finally body with no normal-path copy is the adopter's only copy and is not routine`() {
        assertEquals(listOf(listOf(NONE, NONE)), kinds(java, "loopForeverFinally"))
        assertEquals(listOf(listOf(NONE, NONE)), kinds(kotlin, "loopForeverFinally"))
    }

    @Test
    fun `another condition on the same line is no normal-path twin of a finally body's condition`() {
        assertEquals(listOf(listOf(NONE, NONE), listOf(NONE, NONE)), kinds(java, "oneLineFinally"))
        assertEquals(listOf(listOf(NONE, NONE), listOf(NONE, NONE)), kinds(java, "oneLineFinallyFields"))
    }

    @Test
    fun `a condition inside a use block is not routine`() {
        assertEquals(listOf(listOf(NONE, NONE)), kinds(kotlin, "useBlock"))
    }

    @Test
    fun `every javac cleanup handler null check is a finally copy and the normal path keeps its null default`() {
        val cleanup = listOf(FINALLY_COPY, FINALLY_COPY)
        val normal = listOf(NULL_DEFAULT, NONE)
        val own = listOf(NONE, NONE)
        assertEquals(listOf(normal, normal, cleanup, cleanup), kinds(java, "twoResources"))
        assertEquals(listOf(own, normal, cleanup), kinds(java, "existingVariable"))
        assertEquals(listOf(own, normal, cleanup), kinds(java, "resourceWithCatch"))
        assertEquals(listOf(own, normal, cleanup), kinds(java, "resourceWithFinally"))
        assertEquals(listOf(listOf(NONE, THROW_ONLY), cleanup), kinds(java, "resourceInLoop"))
        assertEquals(listOf(own, normal, cleanup, cleanup, cleanup, cleanup), kinds(java, "resourceInFinally"))
        assertEquals(listOf(own, normal, cleanup), kinds(java, "interfaceResource"))
        assertEquals(listOf(own, normal, normal, cleanup), kinds(java, "resourceWithReturns"))
        assertEquals(listOf(own, normal, cleanup), kinds(java, "resourceInCatch"))
    }

    private fun ecjAnalysis(debugFlag: String): BranchSiteAnalyzer.Analysis {
        val directory = Files.createTempDirectory("ecj-fixture").toFile()
        try {
            val source = File(directory, "EcjResourceTarget.java")
            source.writeText(ECJ_SOURCE)
            val output = File(directory, "out")
            val log = StringWriter()
            val ok =
                BatchCompiler.compile(
                    arrayOf("-17", debugFlag, "-nowarn", "-d", output.path, source.path),
                    PrintWriter(log),
                    PrintWriter(log),
                    null,
                )
            assertTrue(ok, log.toString())
            return analysis(File(output, "com/example/target/EcjResourceTarget.class").readBytes())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun `an ECJ cleanup copy no exception-table entry reaches gets no probe and the other sites keep their kinds and numbers`() {
        val cleanup = listOf(FINALLY_COPY, FINALLY_COPY)
        val normal = listOf(NULL_DEFAULT, NONE)
        for (debugFlag in listOf("-g", "-g:none")) {
            val ecj = ecjAnalysis(debugFlag)
            for (
            (method, keptKinds) in
            listOf(
                "emptyBody" to listOf(normal, cleanup, cleanup),
                "emptyTwo" to listOf(normal, normal, cleanup, cleanup, cleanup, cleanup, cleanup),
            )
            ) {
                val sites = ecj.sites.filter { it.methodName == method }
                val dead = sites.filter { it.dropReason == BranchDropReason.UNREACHABLE }
                assertEquals(1, dead.size, "$debugFlag $method")
                assertEquals(sites.first().siteIndex + 1, dead.single().siteIndex, "$debugFlag $method")
                assertEquals(sites.size - 1, ecj.keptSites.count { it.site.methodName == method }, "$debugFlag $method")
                assertTrue(sites.filter { it !== dead.single() }.all { it.dropReason == null }, "$debugFlag $method")
                assertEquals(keptKinds, kinds(ecj, method), "$debugFlag $method")
                assertEquals(
                    sites.map { it.siteIndex }.filter { it != dead.single().siteIndex },
                    ecj.keptSites.filter { it.site.methodName == method }.map { it.site.siteIndex },
                    "$debugFlag $method",
                )
                assertEquals(setOf(1), ecj.droppedOrdinalsOf(method, sites.first().methodDescriptor), "$debugFlag $method")
            }
        }
    }

    private fun recordedInstructions(classBytes: ByteArray): MethodInstructions {
        var recorded: (() -> MethodInstructions)? = null
        ClassReader(classBytes).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): MethodVisitor? =
                    if (name != "m") {
                        null
                    } else {
                        InstructionRecorder({ object : MethodVisitor(Opcodes.ASM9) {} }) { recorded = it }
                    }
            },
            0,
        )
        return recorded!!.invoke()
    }

    private fun methodM(body: (MethodVisitor) -> Unit): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "com/example/target/ReachabilityTarget", null, "java/lang/Object", null)
        val method = writer.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "m", "(I)I", null, null)
        method.visitCode()
        body(method)
        method.visitMaxs(0, 0)
        method.visitEnd()
        writer.visitEnd()
        return writer.toByteArray()
    }

    @Test
    fun `a site in a coroutine resume state is reachable although the guard analysis follows only the first state`() {
        val bytes =
            methodM { m ->
                val first = Label()
                val resume = Label()
                val default = Label()
                val taken = Label()
                m.visitVarInsn(Opcodes.ILOAD, 0)
                m.visitTableSwitchInsn(0, 1, default, first, resume)
                m.visitLabel(first)
                m.visitInsn(Opcodes.ICONST_0)
                m.visitInsn(Opcodes.IRETURN)
                m.visitLabel(resume)
                m.visitVarInsn(Opcodes.ILOAD, 0)
                m.visitJumpInsn(Opcodes.IFEQ, taken)
                m.visitInsn(Opcodes.ICONST_1)
                m.visitInsn(Opcodes.IRETURN)
                m.visitLabel(taken)
                m.visitInsn(Opcodes.ICONST_2)
                m.visitInsn(Opcodes.IRETURN)
                m.visitLabel(default)
                m.visitInsn(Opcodes.ICONST_3)
                m.visitInsn(Opcodes.IRETURN)
            }
        val sites =
            listOf(
                BranchSite("m", "(I)I", -1, 0, outcomeCount = 3, dropReason = BranchDropReason.COROUTINE_MACHINERY, isSwitch = true),
                BranchSite("m", "(I)I", -1, 1),
            )
        val unreachable =
            GuardAnalysis.unreachableSitePositions(
                recordedInstructions(bytes),
                sites,
                KeptBranchSite.firstBranchIndexes(sites),
            )
        assertEquals(emptyList(), unreachable)
    }

    @Test
    fun `a site in a handler whose protected code is dead keeps its probe`() {
        val bytes =
            methodM { m ->
                val start = Label()
                val end = Label()
                val handler = Label()
                val taken = Label()
                m.visitTryCatchBlock(start, end, handler, null)
                m.visitInsn(Opcodes.ICONST_0)
                m.visitInsn(Opcodes.IRETURN)
                m.visitLabel(start)
                m.visitInsn(Opcodes.ICONST_1)
                m.visitLabel(end)
                m.visitInsn(Opcodes.IRETURN)
                m.visitLabel(handler)
                m.visitVarInsn(Opcodes.ASTORE, 1)
                m.visitVarInsn(Opcodes.ILOAD, 0)
                m.visitJumpInsn(Opcodes.IFEQ, taken)
                m.visitInsn(Opcodes.ICONST_2)
                m.visitInsn(Opcodes.IRETURN)
                m.visitLabel(taken)
                m.visitInsn(Opcodes.ICONST_3)
                m.visitInsn(Opcodes.IRETURN)
            }
        val sites = listOf(BranchSite("m", "(I)I", -1, 0))
        val unreachable =
            GuardAnalysis.unreachableSitePositions(
                recordedInstructions(bytes),
                sites,
                KeptBranchSite.firstBranchIndexes(sites),
            )
        assertEquals(emptyList(), unreachable)
    }

    @Test
    fun `sites a compiler leaves reachable keep their probes`() {
        for ((language, analysis) in listOf("kotlin" to kotlin, "java" to java)) {
            assertTrue(analysis.sites.none { it.dropReason == BranchDropReason.UNREACHABLE }, language)
            assertTrue(analysis.sites.isNotEmpty(), language)
        }
        for (debugFlag in listOf("-g", "-g:none")) {
            val ecj = ecjAnalysis(debugFlag)
            val reachable = ecj.sites.filter { !it.methodName.startsWith("empty") }
            assertTrue(reachable.none { it.dropReason == BranchDropReason.UNREACHABLE }, debugFlag)
            assertEquals(5, reachable.count { it.methodName == "basic" }, debugFlag)
        }
    }

    @Test
    fun `a method with a subroutine keeps its sites, reachable or not`() {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V1_5, Opcodes.ACC_PUBLIC, "com/example/target/RoutineSubroutineTarget", null, "java/lang/Object", null)
        val method = writer.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "withSubroutine", "(I)I", null, null)
        val subroutine = Label()
        val reachableTaken = Label()
        val deadTaken = Label()
        method.visitCode()
        method.visitVarInsn(Opcodes.ILOAD, 0)
        method.visitJumpInsn(Opcodes.IFEQ, reachableTaken)
        method.visitJumpInsn(Opcodes.JSR, subroutine)
        method.visitLabel(reachableTaken)
        method.visitInsn(Opcodes.ICONST_0)
        method.visitInsn(Opcodes.IRETURN)
        method.visitLabel(subroutine)
        method.visitVarInsn(Opcodes.ASTORE, 1)
        method.visitVarInsn(Opcodes.RET, 1)
        method.visitVarInsn(Opcodes.ILOAD, 0)
        method.visitJumpInsn(Opcodes.IFEQ, deadTaken)
        method.visitInsn(Opcodes.ICONST_1)
        method.visitInsn(Opcodes.IRETURN)
        method.visitLabel(deadTaken)
        method.visitInsn(Opcodes.ICONST_2)
        method.visitInsn(Opcodes.IRETURN)
        method.visitMaxs(0, 0)
        method.visitEnd()
        writer.visitEnd()

        val result = analysis(writer.toByteArray())

        assertEquals(2, result.sites.size)
        assertTrue(result.sites.all { it.dropReason == null }, "${result.sites}")
        assertEquals(2, result.keptSites.size)
    }

    @Test
    fun `every ECJ merge and cleanup site is a finally copy and the normal path keeps its null default`() {
        val cleanup = listOf(FINALLY_COPY, FINALLY_COPY)
        val normal = listOf(NULL_DEFAULT, NONE)
        val own = listOf(NONE, NONE)
        for (debugFlag in listOf("-g", "-g:none")) {
            val ecj = ecjAnalysis(debugFlag)
            assertEquals(listOf(own, normal, cleanup, cleanup, cleanup), kinds(ecj, "basic"), debugFlag)
            assertEquals(
                listOf(normal, normal, cleanup, cleanup, cleanup, cleanup, cleanup, cleanup),
                kinds(ecj, "twoResources"),
                debugFlag,
            )
            assertEquals(listOf(listOf(NONE, THROW_ONLY), cleanup, cleanup, cleanup), kinds(ecj, "loop"), debugFlag)
            assertEquals(listOf(listOf(NONE, THROW_ONLY), normal), kinds(ecj, "handWrittenFinally"), debugFlag)
            assertEquals(
                listOf(listOf(NONE, THROW_ONLY), normal, cleanup, cleanup, cleanup),
                kinds(ecj, "handWrittenFinallyInResource"),
                debugFlag,
            )
            assertEquals(
                listOf(normal, cleanup, cleanup, cleanup, listOf(NONE, THROW_ONLY), normal),
                kinds(ecj, "handWrittenFinallyAfterResource"),
                debugFlag,
            )
        }
    }

    @Test
    fun `a hand-written catch Throwable that rethrows is not a finally copy`() {
        assertEquals(listOf(listOf(NULL_DEFAULT, NONE)), kinds(java, "catchThrowableFlush"))
        assertEquals(listOf(listOf(NULL_DEFAULT, NONE)), kinds(java, "catchThrowableClose"))
        assertEquals(listOf(listOf(NULL_DEFAULT, NONE)), kinds(java, "catchThrowableCloseQuietly"))
        assertEquals(listOf(listOf(NULL_DEFAULT, NONE)), kinds(java, "catchThrowableCloseAndNote"))
    }

    @Test
    fun `try-with-resources keeps the normal-path null check and folds the cleanup handler`() {
        assertEquals(
            listOf(listOf(NONE, NONE), listOf(NULL_DEFAULT, NONE), listOf(FINALLY_COPY, FINALLY_COPY)),
            kinds(java, "tryWithResources"),
        )
        assertEquals(listOf(listOf(NONE, NONE)), kinds(java, "tryWithResourcesNew"))
    }

    @Test
    fun `a condition in a typed catch is not routine`() {
        assertEquals(listOf(listOf(NONE, NONE)), kinds(kotlin, "typedCatch"))
        assertEquals(listOf(listOf(NONE, NONE)), kinds(java, "typedCatch"))
    }

    @Test
    fun `a reference compare against the null constant is a null check on either operand order`() {
        val analysis =
            analysis(
                referenceCompareClass(
                    CompareMethod("nullSecond", Opcodes.IF_ACMPNE) {
                        it.visitVarInsn(Opcodes.ALOAD, 0)
                        it.visitInsn(Opcodes.ACONST_NULL)
                    },
                    CompareMethod("nullFirst", Opcodes.IF_ACMPEQ) {
                        it.visitInsn(Opcodes.ACONST_NULL)
                        it.visitVarInsn(Opcodes.ALOAD, 0)
                    },
                    CompareMethod("sameLocal", Opcodes.IF_ACMPEQ) {
                        it.visitVarInsn(Opcodes.ALOAD, 0)
                        it.visitVarInsn(Opcodes.ALOAD, 0)
                    },
                ),
            )

        assertEquals(listOf(listOf(NONE, NULL_DEFAULT)), kinds(analysis, "nullSecond"))
        assertEquals(listOf(listOf(NULL_DEFAULT, NONE)), kinds(analysis, "nullFirst"))
        assertEquals(listOf(listOf(NONE, NONE)), kinds(analysis, "sameLocal"))
    }

    private class CompareMethod(
        val name: String,
        val compare: Int,
        val operands: (MethodVisitor) -> Unit,
    )

    private fun referenceCompareClass(vararg methods: CompareMethod): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_FRAMES or ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/target/RoutineCompareTarget", null, "java/lang/Object", null)
        for (compareMethod in methods) {
            val method =
                writer.visitMethod(
                    Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC,
                    compareMethod.name,
                    "(Ljava/lang/Object;)I",
                    null,
                    null,
                )
            method.visitCode()
            compareMethod.operands(method)
            val taken = Label()
            method.visitJumpInsn(compareMethod.compare, taken)
            method.visitInsn(Opcodes.ICONST_0)
            method.visitInsn(Opcodes.IRETURN)
            method.visitLabel(taken)
            method.visitInsn(Opcodes.ICONST_1)
            method.visitInsn(Opcodes.IRETURN)
            method.visitMaxs(0, 0)
            method.visitEnd()
        }
        writer.visitEnd()
        return writer.toByteArray()
    }

    private companion object {
        val ECJ_SOURCE =
            """
            package com.example.target;

            import java.io.StringReader;

            public class EcjResourceTarget {
                public int basic(StringReader reader, boolean flag) throws Exception {
                    try (StringReader resource = reader) {
                        return flag ? resource.read() : 2;
                    }
                }

                public int twoResources(StringReader first, StringReader second) throws Exception {
                    try (StringReader a = first; StringReader b = second) {
                        return a.read() + b.read();
                    }
                }

                public void emptyBody(StringReader reader) throws Exception {
                    try (StringReader resource = reader) {
                    }
                }

                public void emptyTwo(StringReader first, StringReader second) throws Exception {
                    try (StringReader a = first; StringReader b = second) {
                    }
                }

                public void loop(StringReader reader) throws Exception {
                    try (StringReader resource = reader) {
                        while (true) {
                            if (resource.read() < 0) throw new IllegalStateException();
                        }
                    }
                }

                public void handWrittenFinally(StringReader reader) throws Exception {
                    try {
                        while (true) {
                            if (reader.read() < 0) throw new IllegalStateException();
                        }
                    } finally {
                        if (reader != null) reader.close();
                    }
                }

                public void handWrittenFinallyAfterResource(StringReader outer, StringReader reader) throws Exception {
                    try (StringReader resource = outer) {
                        resource.read();
                    }
                    try {
                        while (true) {
                            if (reader.read() < 0) throw new IllegalStateException();
                        }
                    } finally {
                        if (reader != null) reader.close();
                    }
                }

                public void handWrittenFinallyInResource(StringReader outer, StringReader reader) throws Exception {
                    try (StringReader resource = outer) {
                        try {
                            while (true) {
                                if (reader.read() < 0) throw new IllegalStateException();
                            }
                        } finally {
                            if (reader != null) reader.close();
                        }
                    }
                }
            }
            """.trimIndent()
    }
}
