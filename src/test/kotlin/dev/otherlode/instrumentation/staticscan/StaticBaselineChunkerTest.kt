package dev.otherlode.instrumentation.staticscan

import dev.otherlode.export.BranchOutcome
import dev.otherlode.export.BranchRole
import dev.otherlode.export.BranchSite
import dev.otherlode.export.CallEdge
import dev.otherlode.export.ChunkBound
import dev.otherlode.export.ChunkLimits
import dev.otherlode.export.ConditionPart
import dev.otherlode.export.ConditionPartKind
import dev.otherlode.export.DeclaredClass
import dev.otherlode.export.DeclaredMethod
import dev.otherlode.export.ExternalClass
import dev.otherlode.export.IncludeRules
import dev.otherlode.export.LineRange
import dev.otherlode.export.PayloadKind
import dev.otherlode.export.ProtoPayloadCodec
import dev.otherlode.export.ResourceAttributes
import dev.otherlode.export.UnprobedClass
import dev.otherlode.export.UnreadableClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StaticBaselineChunkerTest {
    private val resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "test", "run-1")

    private fun declared(
        name: String,
        methods: Int,
    ) = DeclaredClass(name, (1..methods).map { DeclaredMethod("m$it", "()V") })

    private fun declaredWithEdges(
        name: String,
        edgesPerMethod: Int,
    ) = DeclaredClass(
        name,
        listOf(
            DeclaredMethod(
                "m",
                "()V",
                calls = (1..edgesPerMethod).map { CallEdge("com.example.Callee", "c$it", "()V", virtual = false) },
            ),
        ),
    )

    @Test
    fun `packs whole classes by method count and numbers the chunks`() {
        val result =
            StaticScanResult(
                declaredClasses = listOf(declared("A", 3), declared("B", 3), declared("C", 1)),
                unreadableClasses = emptyList(),
            )

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 42L, maxEntriesPerChunk = 7)

        assertEquals(listOf(listOf("A"), listOf("B", "C")), chunks.map { c -> c.declaredClasses.map { it.className } })
        assertEquals(listOf(0, 1), chunks.map { it.chunkIndex })
        assertTrue(chunks.all { it.chunkCount == 2 && it.scannedAt == 42L && it.resource == resource })
    }

    @Test
    fun `every chunk carries the include rules the scan applied`() {
        val result =
            StaticScanResult(
                declaredClasses = listOf(declared("A", 3), declared("B", 3), declared("C", 1)),
                unreadableClasses = emptyList(),
            )
        val rules = IncludeRules(listOf("com.example"), listOf("com.example.internal"))

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 7, includeRules = rules)

        assertEquals(2, chunks.size)
        assertEquals(setOf<IncludeRules?>(rules), chunks.map { it.includeRules }.toSet())
    }

    @Test
    fun `a class with more methods than the cap gets its own oversized chunk`() {
        val result = StaticScanResult(listOf(declared("Big", 10)), emptyList())

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 4)

        assertEquals(1, chunks.size)
        assertEquals(
            10,
            chunks
                .single()
                .declaredClasses
                .single()
                .methods.size,
        )
    }

    @Test
    fun `unreadable and unprobed classes count one entry each and share chunks with declared ones`() {
        val result =
            StaticScanResult(
                declaredClasses = listOf(declared("A", 2)),
                unreadableClasses = listOf(UnreadableClass("R", "r")),
                unprobedClasses = listOf(UnprobedClass("P", "r")),
            )

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 4)

        assertEquals(2, chunks.size)
        assertEquals(listOf("A"), chunks[0].declaredClasses.map { it.className })
        assertEquals(listOf("R"), chunks[0].unreadableClasses.map { it.className })
        assertEquals(listOf("P"), chunks[1].unprobedClasses.map { it.className })
    }

    @Test
    fun `a class with many call edges seals a chunk earlier than one with none, and every chunk holds whole classes`() {
        val result =
            StaticScanResult(
                declaredClasses = listOf(declaredWithEdges("Heavy", edgesPerMethod = 3), declaredWithEdges("Light", edgesPerMethod = 0)),
                unreadableClasses = emptyList(),
            )

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 4)

        assertEquals(listOf(listOf("Heavy"), listOf("Light")), chunks.map { c -> c.declaredClasses.map { it.className } })
        chunks.forEach { chunk ->
            chunk.declaredClasses.forEach { assertEquals(1, it.methods.size, "a class is never split across chunks") }
        }
    }

    @Test
    fun `an empty scan still produces one chunk`() {
        val chunks = StaticBaselineChunker.chunk(StaticScanResult(emptyList(), emptyList()), resource, 1L, 4)

        assertEquals(1, chunks.size)
        assertEquals(0, chunks.single().chunkIndex)
        assertEquals(1, chunks.single().chunkCount)
    }

    @Test
    fun `method and class references add to a class's weight, so references alone can seal a chunk`() {
        val first =
            DeclaredClass(
                "First",
                listOf(DeclaredMethod("m", "()V", referencedClasses = listOf("org.lib.A", "org.lib.B"))),
                referencedClasses = listOf("org.lib.C"),
            )
        val second = DeclaredClass("Second", listOf(DeclaredMethod("m", "()V")))
        val result = StaticScanResult(listOf(first, second), emptyList())

        val withReferences = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 6)
        val withoutReferences =
            StaticBaselineChunker.chunk(
                StaticScanResult(listOf(DeclaredClass("First", listOf(DeclaredMethod("m", "()V"))), second), emptyList()),
                resource,
                scannedAt = 1L,
                maxEntriesPerChunk = 6,
            )

        assertEquals(listOf(listOf("First"), listOf("Second")), withReferences.map { c -> c.declaredClasses.map { it.className } })
        assertEquals(listOf(listOf("First", "Second")), withoutReferences.map { c -> c.declaredClasses.map { it.className } })
    }

    @Test
    fun `branch sites add one for the site, one per outcome, one per line range and one per condition part to a class's weight`() {
        val site =
            BranchSite(
                siteIndex = 0,
                siteKey = null,
                line = 1,
                condition = listOf(ConditionPart(ConditionPartKind.CODE, "name == "), ConditionPart(ConditionPartKind.STRING_LITERAL, "x")),
                outcomes =
                    listOf(
                        BranchOutcome(
                            0,
                            BranchRole.TAKEN,
                            guardedLines = listOf(LineRange("A.kt", 2, 3), LineRange("B.kt", 7, 7)),
                            partlyGuardedLines = listOf(LineRange("A.kt", 1, 1)),
                        ),
                        BranchOutcome(1, BranchRole.FALL_THROUGH),
                    ),
            )
        val first = DeclaredClass("First", listOf(DeclaredMethod("m", "()V", branchSites = listOf(site))))
        val second = DeclaredClass("Second", listOf(DeclaredMethod("m", "()V")))

        val chunks =
            StaticBaselineChunker.chunk(
                StaticScanResult(listOf(first, second), emptyList()),
                resource,
                scannedAt = 1L,
                maxEntriesPerChunk = 11,
            )

        assertEquals(listOf(listOf("First"), listOf("Second")), chunks.map { c -> c.declaredClasses.map { it.className } })
    }

    private fun classWithLiterals(
        name: String,
        literals: Int,
    ): DeclaredClass {
        val literal = "x".repeat(65_535)
        val site =
            BranchSite(
                siteIndex = 0,
                siteKey = null,
                line = 1,
                condition = List(literals) { ConditionPart(ConditionPartKind.STRING_LITERAL, literal) },
                outcomes = listOf(BranchOutcome(0, BranchRole.TAKEN), BranchOutcome(1, BranchRole.FALL_THROUGH)),
            )
        return DeclaredClass(name, listOf(DeclaredMethod("m", "()V", branchSites = listOf(site))))
    }

    @Test
    fun `long string constants split a chunk by encoded bytes before the entry cap`() {
        val result = StaticScanResult((1..4).map { classWithLiterals("C$it", literals = 76) }, emptyList())

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 1_000_000)

        assertEquals(
            listOf(listOf("C1"), listOf("C2"), listOf("C3"), listOf("C4")),
            chunks.map { c -> c.declaredClasses.map { it.className } },
        )
        chunks.forEach { assertTrue(ProtoPayloadCodec.encode(it).size <= ChunkLimits.MAX_ENCODED_BYTES) }
    }

    @Test
    fun `many small nested entries split a chunk by element count before the byte cap`() {
        val edge = CallEdge("com.example.Callee", "c", "()V", virtual = false)
        val heavy = (1..5).map { DeclaredClass("H$it", listOf(DeclaredMethod("m", "()V", calls = List(40_000) { edge }))) }

        val chunks = StaticBaselineChunker.chunk(StaticScanResult(heavy, emptyList()), resource, 1L, maxEntriesPerChunk = 10_000_000)

        assertEquals(listOf(4, 1), chunks.map { it.declaredClasses.size })
        chunks.forEach {
            val weight = ProtoPayloadCodec.weightOf(it)
            assertTrue(weight.elements <= PayloadKind.STATIC_BASELINE.maxElements, "a chunk holds ${weight.elements} elements")
            assertTrue(ProtoPayloadCodec.encode(it).size <= ChunkLimits.MAX_ENCODED_BYTES)
        }
    }

    @Test
    fun `a class whose entry alone exceeds the byte bound fails the whole scan, naming the class and the bound`() {
        val result =
            StaticScanResult(
                listOf(declared("Small", 2), classWithLiterals("com.acme.Huge", literals = 140), declared("Other", 1)),
                emptyList(),
            )

        val failure =
            assertFailsWith<ClassTooLargeException> {
                StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 1_000_000)
            }

        assertEquals("com.acme.Huge", failure.className)
        assertEquals(ChunkBound.ENCODED_BYTES, failure.bound)
        assertFalse(failure.message.orEmpty().contains("xxxxxxxx"), "the message never carries a string constant")
    }

    @Test
    fun `a class whose entry alone exceeds the element bound fails the whole scan`() {
        val edge = CallEdge("com.example.Callee", "c", "()V", virtual = false)
        val result =
            StaticScanResult(listOf(DeclaredClass("Wide", listOf(DeclaredMethod("m", "()V", calls = List(190_000) { edge })))), emptyList())

        val failure =
            assertFailsWith<ClassTooLargeException> { StaticBaselineChunker.chunk(result, resource, 1L, maxEntriesPerChunk = 10_000_000) }

        assertEquals("Wide", failure.className)
        assertEquals(ChunkBound.ELEMENTS, failure.bound)
    }

    private fun referencing(
        name: String,
        vararg references: String,
    ) = DeclaredClass(name, listOf(DeclaredMethod("m", "()V", referencedClasses = references.toList())))

    @Test
    fun `a mapping goes in the chunk of the first class that references its name, and in no other`() {
        val result =
            StaticScanResult(
                declaredClasses =
                    listOf(
                        referencing("A", "org.lib.One"),
                        referencing("B", "org.lib.Two", "org.lib.One"),
                        referencing("C", "org.lib.Two", "org.lib.Three"),
                    ),
                unreadableClasses = emptyList(),
                externalClasses =
                    listOf(
                        ExternalClass("org.lib.One", 1),
                        ExternalClass("org.lib.Two", 2),
                        ExternalClass("org.lib.Three", 3),
                    ),
            )

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 5)

        assertEquals(listOf(listOf("A"), listOf("B"), listOf("C")), chunks.map { c -> c.declaredClasses.map { it.className } })
        assertEquals(
            listOf(
                listOf(ExternalClass("org.lib.One", 1)),
                listOf(ExternalClass("org.lib.Two", 2)),
                listOf(ExternalClass("org.lib.Three", 3)),
            ),
            chunks.map { it.externalClasses },
        )
    }

    @Test
    fun `a name without a mapping adds nothing, and an absent mapping travels like any other`() {
        val result =
            StaticScanResult(
                declaredClasses = listOf(referencing("A", "org.lib.Unmapped", "org.gone.Missing")),
                unreadableClasses = emptyList(),
                externalClasses = listOf(ExternalClass("org.gone.Missing", null, absent = true)),
            )

        val chunk = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 100).single()

        assertEquals(listOf(ExternalClass("org.gone.Missing", null, absent = true)), chunk.externalClasses)
    }

    @Test
    fun `a mapping counts one entry toward its chunk's weight, so it can seal the chunk`() {
        val result =
            StaticScanResult(
                declaredClasses = listOf(referencing("A", "org.lib.One"), declared("B", 1)),
                unreadableClasses = emptyList(),
                externalClasses = listOf(ExternalClass("org.lib.One", 1)),
            )

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 5)

        assertEquals(listOf(listOf("A"), listOf("B")), chunks.map { c -> c.declaredClasses.map { it.className } })
    }

    @Test
    fun `every chunk stays within the entry cap and the wire bounds with mappings counted`() {
        val classes = (1..300).map { i -> referencing("C$i", "org.lib.N$i", "org.lib.N${i + 1}") }
        val result =
            StaticScanResult(
                declaredClasses = classes,
                unreadableClasses = emptyList(),
                externalClasses = (1..301).map { ExternalClass("org.lib.N$it", it) },
            )
        val cap = 40

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = cap)

        assertTrue(chunks.size > 1)
        assertEquals(301, chunks.sumOf { it.externalClasses.size })
        assertEquals(301, chunks.flatMap { c -> c.externalClasses.map { it.className } }.toSet().size)
        chunks.forEach { chunk ->
            val weight =
                chunk.declaredClasses.sumOf { c ->
                    c.methods.size + c.methods.sumOf { it.referencedClasses.size } + c.referencedClasses.size + 1
                } + chunk.externalClasses.size
            assertTrue(weight <= cap, "chunk ${chunk.chunkIndex} weighs $weight")
            assertTrue(PayloadKind.STATIC_BASELINE.admits(ProtoPayloadCodec.weightOf(chunk)))
            chunk.externalClasses.forEach { mapping ->
                assertTrue(
                    chunk.declaredClasses.any { c -> c.methods.any { mapping.className in it.referencedClasses } },
                    "${mapping.className} sits beside a class that references it",
                )
            }
        }
    }

    @Test
    fun `a class whose references and mappings together break the element bound fails the scan`() {
        val names = List(150_000) { "org.lib.N$it" }
        val result =
            StaticScanResult(
                declaredClasses = listOf(DeclaredClass("Wide", listOf(DeclaredMethod("m", "()V")), referencedClasses = names)),
                unreadableClasses = emptyList(),
                externalClasses = names.map { ExternalClass(it, 1) },
            )

        val failure =
            assertFailsWith<ClassTooLargeException> {
                StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 10_000_000)
            }

        assertEquals("Wide", failure.className)
        assertEquals(ChunkBound.ELEMENTS, failure.bound)
    }

    @Test
    fun `an unprobed class weighs its references and carries the mappings of the names it references first`() {
        val mappingA = ExternalClass("org.lib.A", 1)
        val mappingB = ExternalClass("org.lib.B", 2)
        val result =
            StaticScanResult(
                declaredClasses = listOf(DeclaredClass("D", listOf(DeclaredMethod("m", "()V", referencedClasses = listOf("org.lib.A"))))),
                unreadableClasses = emptyList(),
                unprobedClasses =
                    listOf(
                        UnprobedClass("U1", "r", listOf("org.lib.A", "org.lib.B")),
                        UnprobedClass("U2", "r", listOf("org.lib.B")),
                    ),
                externalClasses = listOf(mappingA, mappingB),
                unprobedReferencesRecorded = true,
            )

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 100)

        val chunk = chunks.single()
        assertEquals(listOf("org.lib.A", "org.lib.B"), chunk.unprobedClasses.first().referencedClasses)
        assertEquals(listOf(mappingA, mappingB), chunk.externalClasses, "each mapping travels once")
        assertTrue(chunk.unprobedReferencesRecorded)
    }

    @Test
    fun `an unprobed class's mapping is placed in the chunk of the first class that references it`() {
        val mapping = ExternalClass("org.lib.A", 1)
        val result =
            StaticScanResult(
                declaredClasses = emptyList(),
                unreadableClasses = emptyList(),
                unprobedClasses =
                    listOf(
                        UnprobedClass("U1", "r", listOf("org.lib.A")),
                        UnprobedClass("U2", "r", listOf("org.lib.A")),
                    ),
                externalClasses = listOf(mapping),
                unprobedReferencesRecorded = true,
            )

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 3)

        assertEquals(listOf(listOf("U1"), listOf("U2")), chunks.map { c -> c.unprobedClasses.map { it.className } })
        assertEquals(listOf(listOf(mapping), emptyList()), chunks.map { it.externalClasses })
        assertTrue(chunks.all { it.unprobedReferencesRecorded }, "every chunk carries the flag")
    }

    @Test
    fun `the flag is false on every chunk when the scan does not say its unprobed references were recorded`() {
        val result =
            StaticScanResult(
                declaredClasses = listOf(declared("A", 3), declared("B", 3)),
                unreadableClasses = emptyList(),
                unprobedClasses = listOf(UnprobedClass("U", "r")),
            )

        val chunks = StaticBaselineChunker.chunk(result, resource, scannedAt = 1L, maxEntriesPerChunk = 4)

        assertTrue(chunks.size > 1)
        assertTrue(chunks.none { it.unprobedReferencesRecorded })
    }
}
