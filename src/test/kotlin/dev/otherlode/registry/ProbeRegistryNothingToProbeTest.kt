package dev.otherlode.registry

import dev.otherlode.export.NothingToProbeClass
import dev.otherlode.export.PayloadWeight
import dev.otherlode.export.ProtoPayloadCodec
import dev.otherlode.export.ResourceAttributes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProbeRegistryNothingToProbeTest {
    private val resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "test", "run-1")

    private fun nothingToProbe(registry: ProbeRegistry): List<NothingToProbeClass> =
        registry.computeManifestDeltas(resource, Int.MAX_VALUE).flatMap { it.manifest.nothingToProbeClasses }.toList()

    @Test
    fun `a class with nothing to probe is sent with its references in the manifest`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.Base", "org.lib.Tag"))

        assertEquals(
            listOf(NothingToProbeClass("com.example.Repo", listOf("org.lib.Base", "org.lib.Tag"))),
            nothingToProbe(registry),
        )
        assertEquals(
            listOf(NothingToProbeClass("com.example.Repo", listOf("org.lib.Base", "org.lib.Tag"))),
            registry.manifest(resource).nothingToProbeClasses,
        )
    }

    @Test
    fun `a class with nothing to probe and no references is still sent`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Marker", null, emptyList())

        assertEquals(listOf(NothingToProbeClass("com.example.Marker", emptyList())), nothingToProbe(registry))
    }

    @Test
    fun `a class recorded with no references stays local and is never sent`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Repo")

        assertTrue(nothingToProbe(registry).isEmpty())
        assertEquals(emptyList(), registry.unaccountedFrom(listOf("com.example.Repo")))
    }

    @Test
    fun `a delivered class is not offered again, and an undelivered one is offered on the next compute`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.Base"))

        val failed = registry.computeManifestDeltas(resource, Int.MAX_VALUE).toList()
        assertEquals(1, failed.sumOf { it.manifest.nothingToProbeClasses.size })
        assertEquals(1, nothingToProbe(registry).size, "no advance after a failed send, so it is offered again")

        registry.computeManifestDeltas(resource, Int.MAX_VALUE).forEach(registry::advanceManifestBaseline)

        assertTrue(nothingToProbe(registry).isEmpty(), "advanced after a confirmed send, so it is not offered again")
    }

    @Test
    fun `recording the same class again offers it once`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.Base"))
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.Base"))

        assertEquals(1, nothingToProbe(registry).size)
        assertEquals(1L, registry.inScopeClassCount())
    }

    @Test
    fun `a class waits for confirmation and is sent once its name is loaded`() {
        val registry = ProbeRegistry(confirmsDefinitions = true)
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.Base"))

        assertTrue(nothingToProbe(registry).isEmpty())
        assertTrue(registry.manifest(resource).nothingToProbeClasses.isEmpty())
        assertEquals(1, registry.unconfirmedClassCount())

        registry.confirmFrom(setOf("com.example.Repo"))

        assertEquals(0, registry.unconfirmedClassCount())
        assertEquals(listOf("com.example.Repo"), nothingToProbe(registry).map { it.className })
    }

    @Test
    fun `a class missing from the loaded set twice is withheld for good and never sent`() {
        val registry = ProbeRegistry(confirmsDefinitions = true)
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.Base"))

        registry.confirmFrom(emptySet())
        assertTrue(registry.confirmFrom(emptySet()).isEmpty(), "the withheld name is logged by the registry, not returned")
        registry.confirmFrom(setOf("com.example.Repo"))

        assertEquals(1, registry.withheldNothingToProbeClassCount())
        assertEquals(0, registry.unconfirmedClassCount())
        assertTrue(nothingToProbe(registry).isEmpty())
        assertTrue(registry.manifest(resource).failedClasses.isEmpty(), "nothing was woven, so it is not a failed class")
    }

    @Test
    fun `a class whose loader was collected is sent`() {
        val registry =
            object : ProbeRegistry(confirmsDefinitions = true) {
                override fun weakClassLoaderRef(classLoader: ClassLoader?) =
                    classLoader?.let {
                        java.lang.ref
                            .WeakReference(it)
                            .apply { clear() }
                    }
            }
        registry.recordNothingToProbe("com.example.Repo", ClassLoader.getPlatformClassLoader(), listOf("org.lib.Base"))

        registry.confirmFrom(emptySet())

        assertEquals(listOf("com.example.Repo"), nothingToProbe(registry).map { it.className })
    }

    @Test
    fun `a class with nothing to probe stays accounted for while it waits and after it is withheld`() {
        val registry = ProbeRegistry(confirmsDefinitions = true)
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.Base"))

        assertEquals(emptyList(), registry.unaccountedFrom(listOf("com.example.Repo")))
        registry.confirmFrom(emptySet())
        registry.confirmFrom(emptySet())
        assertEquals(emptyList(), registry.unaccountedFrom(listOf("com.example.Repo")))
    }

    @Test
    fun `each class counts its references toward the chunk size and is never split`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.A", null, listOf("org.lib.A1", "org.lib.A2", "org.lib.A3"))
        registry.recordNothingToProbe("com.example.B", null, listOf("org.lib.B1", "org.lib.B2", "org.lib.B3"))
        registry.recordNothingToProbe("com.example.C", null, emptyList())

        val chunks = registry.computeManifestDeltas(resource, maxEntriesPerChunk = 6).toList()

        assertTrue(chunks.size >= 2, "two classes of four entries each cannot share a chunk of six: ${chunks.size}")
        val perChunk =
            chunks.map { chunk ->
                chunk.manifest.nothingToProbeClasses
                    .map { it.className }
                    .toSet()
            }
        assertEquals(setOf("com.example.A", "com.example.B", "com.example.C"), perChunk.flatten().toSet())
        assertEquals(3, perChunk.sumOf { it.size }, "each class goes out in exactly one chunk")
        for (chunk in chunks) {
            val size = chunk.manifest.nothingToProbeClasses.sumOf { 1 + it.referencedClasses.size }
            assertTrue(size <= 6 || chunk.manifest.nothingToProbeClasses.size == 1, "chunk of $size entries: ${chunk.manifest}")
        }
    }

    @Test
    fun `a chunk's weight includes the class it carries`() {
        val registry = ProbeRegistry()
        val referenced = listOf("org.lib.Base", "org.lib.Tag")
        registry.recordNothingToProbe("com.example.Repo", null, referenced)

        val chunk = registry.computeManifestDeltas(resource, Int.MAX_VALUE).single()

        val frame = ProtoPayloadCodec.weightOf(chunk.manifest.copy(nothingToProbeClasses = emptyList()))
        val entry = ProtoPayloadCodec.entryWeight(NothingToProbeClass("com.example.Repo", referenced))
        assertEquals(frame + entry, chunk.weight)
        assertTrue(chunk.weight != PayloadWeight.ZERO)
    }

    @Test
    fun `two loaders giving one name different references before delivery send the union in one entry`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.A", "org.lib.B"))
        registry.recordNothingToProbe("com.example.Repo", ClassLoader.getPlatformClassLoader(), listOf("org.lib.B", "org.lib.C"))

        assertEquals(
            listOf(NothingToProbeClass("com.example.Repo", listOf("org.lib.A", "org.lib.B", "org.lib.C"))),
            nothingToProbe(registry),
        )
    }

    @Test
    fun `references that arrive after delivery go out later in another entry for the same name, and no name is resent`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.A", "org.lib.B"))
        registry.computeManifestDeltas(resource, Int.MAX_VALUE).forEach(registry::advanceManifestBaseline)

        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.B", "org.lib.C"))
        assertEquals(listOf(NothingToProbeClass("com.example.Repo", listOf("org.lib.C"))), nothingToProbe(registry))
        registry.computeManifestDeltas(resource, Int.MAX_VALUE).forEach(registry::advanceManifestBaseline)

        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.A", "org.lib.C"))
        assertTrue(nothingToProbe(registry).isEmpty())
    }

    @Test
    fun `a name merged in after a chunk was staged stays pending when that chunk is advanced`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.A"))
        val staged = registry.computeManifestDeltas(resource, Int.MAX_VALUE).toList()

        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.B"))
        staged.forEach(registry::advanceManifestBaseline)

        assertEquals(listOf(NothingToProbeClass("com.example.Repo", listOf("org.lib.B"))), nothingToProbe(registry))
    }

    @Test
    fun `a class whose references alone break the manifest bound is reported as skipped once and never stalls the manifest`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Huge", null, (1..100_000).map { "org.lib.R$it" })
        registry.recordNothingToProbe("com.example.Small", null, listOf("org.lib.A"))

        val chunks = registry.computeManifestDeltas(resource, Int.MAX_VALUE).toList()
        chunks.forEach(registry::advanceManifestBaseline)

        assertEquals(listOf("com.example.Small"), chunks.flatMap { it.manifest.nothingToProbeClasses }.map { it.className })
        val skipped = (chunks + registry.computeManifestDeltas(resource, Int.MAX_VALUE)).flatMap { it.manifest.skippedClasses }
        assertEquals(listOf("com.example.Huge"), skipped.map { it.className })
        assertEquals(ProbeRegistry.OVERSIZE_REASON, skipped.single().reason)
        assertTrue(nothingToProbe(registry).isEmpty())
    }

    @Test
    fun `a withheld class with nothing to probe has its own count`() {
        val registry = ProbeRegistry(confirmsDefinitions = true)
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.A"))
        registry.confirmFrom(emptySet())
        registry.confirmFrom(emptySet())

        assertEquals(1, registry.withheldNothingToProbeClassCount())
        assertEquals(0, registry.withheldForGoodClassCount())
    }

    private fun warnings(block: () -> Unit): List<String> {
        val records = mutableListOf<String>()
        val handler =
            object : java.util.logging.Handler() {
                override fun publish(record: java.util.logging.LogRecord) {
                    if (record.level == java.util.logging.Level.WARNING) records += record.message
                }

                override fun flush() {}

                override fun close() {}
            }
        val logger =
            java.util.logging.Logger
                .getLogger(ProbeRegistry::class.java.name)
        val level = logger.level
        logger.addHandler(handler)
        logger.level = java.util.logging.Level.ALL
        try {
            block()
        } finally {
            logger.removeHandler(handler)
            logger.level = level
        }
        return records
    }

    @Test
    fun `a confirmed manifest holding only a class with nothing to probe sets manifestConfirmed`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.A"))
        assertTrue(!registry.manifestConfirmed)

        registry.computeManifestDeltas(resource, Int.MAX_VALUE).forEach(registry::advanceManifestBaseline)

        assertTrue(registry.manifestConfirmed)
    }

    @Test
    fun `a class with nothing to probe that went out as an oversize skipped record sets manifestConfirmed`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Huge", null, (1..100_000).map { "org.lib.R$it" })

        registry.computeManifestDeltas(resource, Int.MAX_VALUE).forEach(registry::advanceManifestBaseline)

        assertTrue(registry.manifestConfirmed)
    }

    @Test
    fun `the oversize warning for a class with nothing to probe is logged once`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Huge", null, (1..100_000).map { "org.lib.R$it" })

        val logged =
            warnings {
                registry.computeManifestDeltas(resource, Int.MAX_VALUE).toList()
                registry.computeManifestDeltas(resource, Int.MAX_VALUE).toList()
            }

        assertEquals(1, logged.count { it.contains("com.example.Huge") })
    }

    @Test
    fun `later references of a delivered class that exceed the bound alone are not sent, with one warning and no skipped record`() {
        val registry = ProbeRegistry()
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.A"))
        registry.computeManifestDeltas(resource, Int.MAX_VALUE).forEach(registry::advanceManifestBaseline)
        registry.recordNothingToProbe("com.example.Repo", null, (1..100_000).map { "org.lib.R$it" })

        val logged =
            warnings {
                val chunks =
                    registry.computeManifestDeltas(resource, Int.MAX_VALUE).toList() +
                        registry.computeManifestDeltas(resource, Int.MAX_VALUE).toList()
                assertTrue(chunks.all { it.manifest.nothingToProbeClasses.isEmpty() && it.manifest.skippedClasses.isEmpty() })
            }

        assertEquals(1, logged.count { it.contains("com.example.Repo") })
        assertTrue(logged.single { it.contains("com.example.Repo") }.contains("later references"))
    }

    @Test
    fun `the shutdown and per-class lines name a class with nothing to probe that was never defined`() {
        val registry = ProbeRegistry(confirmsDefinitions = true)
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.A"))

        val logged =
            warnings {
                registry.confirmFrom(emptySet())
                registry.confirmFrom(emptySet())
                registry.confirmFrom(emptySet())
            }

        assertEquals(1, logged.count { it.contains("com.example.Repo had nothing to probe and the JVM never defined it") })
    }
}
