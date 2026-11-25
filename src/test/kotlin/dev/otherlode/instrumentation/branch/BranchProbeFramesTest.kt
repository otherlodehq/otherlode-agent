package dev.otherlode.instrumentation.branch

import dev.otherlode.benchmark.HotPathWeaver
import dev.otherlode.export.ProbeKind
import dev.otherlode.export.ResourceAttributes
import dev.otherlode.registry.ProbeRegistry
import net.bytebuddy.jar.asm.ClassReader
import net.bytebuddy.jar.asm.ClassVisitor
import net.bytebuddy.jar.asm.ClassWriter
import net.bytebuddy.jar.asm.Label
import net.bytebuddy.jar.asm.MethodVisitor
import net.bytebuddy.jar.asm.Opcodes
import net.bytebuddy.jar.asm.commons.AnalyzerAdapter
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BranchProbeFramesTest {
    private class Recorder : MethodVisitor(Opcodes.ASM9) {
        val events = mutableListOf<String>()

        override fun visitFrame(
            type: Int,
            numLocal: Int,
            local: Array<out Any>?,
            numStack: Int,
            stack: Array<out Any>?,
        ) {
            events += "frame locals=${local?.take(numLocal)} stack=${stack?.take(numStack)}"
        }

        override fun visitInsn(opcode: Int) {
            events += "insn $opcode"
        }
    }

    private fun drive(ownFrameAtFallThrough: Array<Any>?): List<String> {
        val recorder = Recorder()
        val visitor =
            BranchProbeMethodVisitor(recorder, FieldProbeArrayLoad("T"), 0, location = "T#m(II)V", allocateSlots = { 0 })
        val analyzer = AnalyzerAdapter("T", Opcodes.ACC_STATIC, "m", "(II)V", visitor)
        visitor.frameTracker = analyzer
        val end = Label()
        analyzer.visitCode()
        analyzer.visitVarInsn(Opcodes.ILOAD, 0)
        analyzer.visitJumpInsn(Opcodes.IFEQ, end)
        analyzer.visitLabel(Label())
        if (ownFrameAtFallThrough != null) {
            analyzer.visitFrame(Opcodes.F_NEW, ownFrameAtFallThrough.size, ownFrameAtFallThrough, 0, emptyArray())
        }
        analyzer.visitInsn(Opcodes.NOP)
        analyzer.visitLabel(end)
        analyzer.visitFrame(Opcodes.F_NEW, 2, arrayOf<Any>(Opcodes.INTEGER, Opcodes.INTEGER), 0, emptyArray())
        analyzer.visitInsn(Opcodes.RETURN)
        analyzer.visitMaxs(2, 2)
        return recorder.events
    }

    private val ints = "frame locals=[${Opcodes.INTEGER}, ${Opcodes.INTEGER}] stack=[]"

    @Test
    fun `a frame the class file carries at the fall-through offset replaces the inserted one`() {
        val events = drive(arrayOf(Opcodes.INTEGER, Opcodes.TOP))

        val beforeNop = events.subList(0, events.indexOf("insn ${Opcodes.NOP}"))
        val framesBeforeNop = beforeNop.filter { it.startsWith("frame") }
        assertEquals(
            listOf(ints, "frame locals=[${Opcodes.INTEGER}, ${Opcodes.TOP}] stack=[]"),
            framesBeforeNop,
            "the taken edge's frame, then the class file's frame, and no inserted frame between the two edges' joins",
        )
    }

    @Test
    fun `with no frame at the fall-through offset the inserted one is written before the next instruction`() {
        val events = drive(null)

        val beforeNop = events.subList(0, events.indexOf("insn ${Opcodes.NOP}"))
        assertEquals(listOf(ints, ints), beforeNop.filter { it.startsWith("frame") })
        assertEquals(ints, beforeNop.last(), "the inserted frame sits directly before the instruction it covers")
    }

    private class ResourceLoader(
        parent: ClassLoader,
        private val resources: Map<String, ByteArray>,
    ) : ClassLoader(parent) {
        override fun getResourceAsStream(name: String): InputStream? =
            resources[name.removeSuffix(".class")]?.let { ByteArrayInputStream(it) } ?: super.getResourceAsStream(name)
    }

    private fun unreachableJump(name: String): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V11, Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER, name, null, "java/lang/Object", null)
        cw.visitSource("Dead.java", null)
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "m", "(I)I", null, null)
        mv.visitCode()
        val first = Label()
        mv.visitLabel(first)
        mv.visitLineNumber(3, first)
        mv.visitInsn(Opcodes.ICONST_0)
        mv.visitInsn(Opcodes.IRETURN)
        val dead = Label()
        mv.visitLabel(dead)
        mv.visitLineNumber(4, dead)
        val target = Label()
        mv.visitVarInsn(Opcodes.ILOAD, 0)
        mv.visitJumpInsn(Opcodes.IFEQ, target)
        mv.visitInsn(Opcodes.ICONST_1)
        mv.visitInsn(Opcodes.IRETURN)
        mv.visitLabel(target)
        mv.visitFrame(Opcodes.F_SAME, 0, null, 0, null)
        mv.visitInsn(Opcodes.ICONST_2)
        mv.visitInsn(Opcodes.IRETURN)
        mv.visitMaxs(1, 1)
        mv.visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    @Test
    fun `a jump no path reaches gets no probe, so the class is woven instead of skipped`() {
        val name = "com/example/deadcode/Dead"
        val original = unreachableJump(name)
        val registry = ProbeRegistry()
        val transformer = HotPathWeaver.offlineTransformer(listOf("com.example.deadcode"), registry)
        val loader = ResourceLoader(BranchProbeFramesTest::class.java.classLoader, mapOf(name to original))

        val woven = transformer.transform(loader, name, null, null, original)

        assertTrue(woven != null, "the class is woven")
        val manifest = registry.manifest(ResourceAttributes("test", null, "instance-1", null, "run-1"))
        assertTrue(manifest.skippedClasses.none { it.className == "com.example.deadcode.Dead" }, "the class is not skipped")
        val probes = manifest.probes.filter { it.className == "com.example.deadcode.Dead" }
        assertEquals(1, probes.count { it.kind == ProbeKind.METHOD && it.methodName == "m" && it.methodDescriptor == "(I)I" })
        assertTrue(probes.none { it.kind == ProbeKind.BRANCH }, "the unreachable jump gets no branch probe")
        val analysis = BranchSiteAnalyzer.analyze(original, { null }, includePackages = listOf("com.example.deadcode")) { _, _ -> true }
        assertEquals(listOf(BranchDropReason.UNREACHABLE), analysis.sites.map { it.dropReason })
    }

    @Test
    fun `a probed jump the class's frames do not reach fails with no frame can be derived`() {
        val name = "com/example/deadcode/Dead"
        val classVisitor =
            object : ClassVisitor(Opcodes.ASM9, ClassWriter(0)) {
                override fun visitMethod(
                    access: Int,
                    methodName: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): MethodVisitor {
                    val target = super.visitMethod(access, methodName, descriptor, signature, exceptions)
                    val probes =
                        BranchProbeMethodVisitor(
                            target,
                            FieldProbeArrayLoad(name),
                            0,
                            location = "$name#$methodName$descriptor",
                            allocateSlots = { 0 },
                        )
                    val analyzer = AnalyzerAdapter(name, access, methodName, descriptor, probes)
                    probes.frameTracker = analyzer
                    return analyzer
                }
            }

        val failure = assertFailsWith<IllegalStateException> { ClassReader(unreachableJump(name)).accept(classVisitor, 0) }

        assertTrue("no frame can be derived for a jump or switch" in failure.message.orEmpty(), failure.message)
    }
}
