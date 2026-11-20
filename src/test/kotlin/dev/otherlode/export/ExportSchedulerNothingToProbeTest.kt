package dev.otherlode.export

import dev.otherlode.config.AgentConfig
import dev.otherlode.registry.EndpointRegistry
import dev.otherlode.registry.ExternalClassRegistry
import dev.otherlode.registry.ProbeRegistry
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExportSchedulerNothingToProbeTest {
    private val config =
        AgentConfig.parse("serviceName=checkout,serviceVersion=1.0.0,serviceInstanceId=instance-1,environment=test,flushIntervalSeconds=60")
    private val resource = TestResources.forConfig(config)

    private class Recorder : Exporter {
        val manifests: MutableList<ProbeManifest> = Collections.synchronizedList(mutableListOf())

        @Volatile var failManifests = false

        override fun exportDeltaBatch(batch: DeltaBatch) {}

        override fun exportManifest(manifest: ProbeManifest) {
            manifests += manifest
            if (failManifests) throw ExportFailedException("down", 503, refused = false)
        }

        override fun exportStaticBaseline(baseline: StaticBaseline) {}

        override fun exportClassListing(listing: ClassListing) {}
    }

    private val registry = ProbeRegistry()
    private val externalClasses = ExternalClassRegistry(isListingComplete = { true })
    private val exporter = Recorder()

    private fun scheduler(maxManifestEntriesPerChunk: Int) =
        ExportScheduler(
            config,
            resource,
            registry,
            EndpointRegistry(),
            exporter,
            maxManifestEntriesPerChunk = maxManifestEntriesPerChunk,
            externalClassRegistry = externalClasses,
        )

    @Test
    fun `a class with nothing to probe counts its references, so a mapping rider does not overfill its manifest`() {
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.A", "org.lib.B", "org.lib.C"))
        externalClasses.record("org.lib.A", null)

        scheduler(maxManifestEntriesPerChunk = 4).flush()

        val carrying = exporter.manifests.single { it.nothingToProbeClasses.isNotEmpty() }
        assertEquals(listOf("com.example.Repo"), carrying.nothingToProbeClasses.map { it.className })
        assertTrue(carrying.externalClasses.isEmpty(), "four entries fill the manifest of four: ${carrying.externalClasses}")
        assertEquals(
            listOf("org.lib.A"),
            exporter.manifests.flatMap { it.externalClasses }.map { it.className },
            "the mapping goes out on a manifest of its own",
        )
    }

    @Test
    fun `a class with nothing to probe rides one manifest, goes out once, and goes out again after a failed send`() {
        registry.recordNothingToProbe("com.example.Repo", null, listOf("org.lib.A"))
        val scheduler = scheduler(maxManifestEntriesPerChunk = 100)

        exporter.failManifests = true
        scheduler.flush()
        exporter.failManifests = false
        scheduler.flush()
        scheduler.flush()

        val sends = exporter.manifests.filter { it.nothingToProbeClasses.isNotEmpty() }
        assertEquals(2, sends.size, "one failed send and one confirmed send, then nothing more")
        assertEquals(listOf("com.example.Repo"), sends.last().nothingToProbeClasses.map { it.className })
        assertEquals(listOf(listOf("org.lib.A")), sends.last().nothingToProbeClasses.map { it.referencedClasses })
    }
}
