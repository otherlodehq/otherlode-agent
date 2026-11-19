package dev.otherlode.export

import dev.otherlode.Agent
import dev.otherlode.config.AgentConfig
import dev.otherlode.registry.DependencyRegistry
import dev.otherlode.registry.EndpointRegistry
import dev.otherlode.registry.ExternalClassRegistry
import dev.otherlode.registry.ProbeMeta
import dev.otherlode.registry.ProbeRegistry
import dev.otherlode.sbom.CycloneDxReader
import dev.otherlode.sbom.SbomIndex
import java.time.Duration
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SbomReportDeliveryTest {
    private val config = AgentConfig.parse("serviceName=checkout,serviceVersion=1.0.0,serviceInstanceId=instance-1,environment=test")
    private val resource = TestResources.forConfig(config)

    private class Attempts : Exporter {
        val attempted: MutableList<ProbeManifest> = Collections.synchronizedList(mutableListOf())
        val confirmed: MutableList<ProbeManifest> = Collections.synchronizedList(mutableListOf())
        val log: MutableList<Pair<ProbeManifest, Boolean>> = Collections.synchronizedList(mutableListOf())

        @Volatile var failManifest: (ProbeManifest) -> Boolean = { false }

        override fun exportDeltaBatch(batch: DeltaBatch) {}

        override fun exportManifest(manifest: ProbeManifest) {
            attempted += manifest
            if (failManifest(manifest)) {
                log += manifest to false
                throw RuntimeException("collector unreachable")
            }
            log += manifest to true
            confirmed += manifest
        }

        override fun exportStaticBaseline(baseline: StaticBaseline) {}

        override fun exportClassListing(listing: ClassListing) {}
    }

    private fun sbomJson(components: Int): ByteArray =
        buildString {
            append("""{"bomFormat":"CycloneDX","metadata":{"component":{"bom-ref":"root"}},"components":[""")
            append((1..components).joinToString(",") { """{"bom-ref":"pkg:c$it","group":"g","name":"c$it","version":"1"}""" })
            append("""],"dependencies":[{"ref":"root","dependsOn":[${(1..components).joinToString(",") { "\"pkg:c$it\"" }}]}]}""")
        }.toByteArray()

    private fun foundReport(components: Int = 2): SbomIndex = CycloneDxReader.read(sbomJson(components).inputStream(), "x")

    private fun DependencyRegistry.registerStartup(vararg artifacts: String) {
        for (artifact in artifacts) {
            register(
                listOf(DependencyIdentity("g", artifact, "1")),
                DependencyIdentitySource.POM_PROPERTIES,
                "/libs/$artifact.jar",
                DependencyDiscoverySource.STARTUP_CLASSPATH,
                classCount = 1,
            )
        }
    }

    private fun DependencyRegistry.countAndDeliver() {
        markCounted()
        markCountsDelivered(countGeneration)
    }

    private fun scheduler(
        exporter: Exporter,
        dependencyRegistry: DependencyRegistry,
        probeRegistry: ProbeRegistry = ProbeRegistry(),
        maxManifestEntriesPerChunk: Int = ExportScheduler.DEFAULT_MAX_MANIFEST_ENTRIES_PER_CHUNK,
        externalClassRegistry: ExternalClassRegistry =
            ExternalClassRegistry(dependencyRegistry::isListingComplete, { null }, dependencyRegistry::isSendable),
    ) = ExportScheduler(
        config,
        resource,
        probeRegistry,
        EndpointRegistry(),
        exporter,
        maxManifestEntriesPerChunk = maxManifestEntriesPerChunk,
        dependencyRegistry = dependencyRegistry,
        externalClassRegistry = externalClassRegistry,
    )

    private fun probes(count: Int): ProbeRegistry =
        ProbeRegistry().also { registry ->
            for (i in 1..count) {
                registry.register("com.example.C$i", i.toLong(), listOf(ProbeMeta(ProbeKind.METHOD, "m", "()V", 1)))
            }
        }

    private fun assertReportsLead(manifests: List<ProbeManifest>) {
        val firstReport = manifests.indexOfFirst { it.sbom != null }
        val firstDependency = manifests.indexOfFirst { it.dependencies.isNotEmpty() }
        if (firstDependency >= 0) {
            assertTrue(
                firstReport in 0 until firstDependency,
                "a dependency went out before the report: report at $firstReport, dependency at $firstDependency",
            )
        }
    }

    @Test
    fun `the report goes out on the first manifest after the listing runs, and the dependencies on a later one`() {
        val dependencies = DependencyRegistry()
        dependencies.recordSbom(foundReport())
        dependencies.registerStartup("a", "b")
        dependencies.markListingComplete()
        dependencies.countAndDeliver()
        val exporter = Attempts()
        val scheduler = scheduler(exporter, dependencies, probes(1))

        scheduler.flush()

        val first = exporter.confirmed.first()
        assertEquals(dependencies.sbomReport, first.sbom)
        assertTrue(first.dependencies.isEmpty(), "the dependencies wait for a confirmed report")
        assertEquals(listOf("a", "b"), exporter.confirmed.flatMap { it.dependencies }.map { it.identities.single().artifactId })
        assertReportsLead(exporter.confirmed)
    }

    @Test
    fun `dependency chunks packed apart from the report still follow it`() {
        val dependencies = DependencyRegistry()
        dependencies.recordSbom(foundReport(components = 1))
        dependencies.registerStartup("a", "b", "c", "d", "e", "f")
        dependencies.markListingComplete()
        dependencies.countAndDeliver()
        val exporter = Attempts()
        val scheduler = scheduler(exporter, dependencies, probes(3), maxManifestEntriesPerChunk = 3)

        repeat(4) { scheduler.flush() }

        assertEquals(6, exporter.confirmed.sumOf { it.dependencies.size })
        assertReportsLead(exporter.attempted)
        assertEquals(1, exporter.confirmed.count { it.sbom != null })
    }

    @Test
    fun `a report too big for the entry cap goes out alone, ahead of the dependencies`() {
        val dependencies = DependencyRegistry()
        dependencies.recordSbom(foundReport(components = 10))
        dependencies.registerStartup("a")
        dependencies.markListingComplete()
        dependencies.countAndDeliver()
        val exporter = Attempts()

        repeat(3) { scheduler(exporter, dependencies, probes(1), maxManifestEntriesPerChunk = 5).flush() }

        val withReport = exporter.confirmed.single { it.sbom != null }
        assertTrue(withReport.probes.isEmpty() && withReport.dependencies.isEmpty())
        assertReportsLead(exporter.attempted)
        assertEquals(1, exporter.confirmed.sumOf { it.dependencies.size })
    }

    @Test
    fun `a failed send of the report sends no dependency, and the next flush sends the report again`() {
        val dependencies = DependencyRegistry()
        dependencies.recordSbom(foundReport())
        dependencies.registerStartup("a")
        dependencies.markListingComplete()
        dependencies.countAndDeliver()
        val exporter = Attempts()
        exporter.failManifest = { true }
        val scheduler = scheduler(exporter, dependencies)

        scheduler.flush()
        scheduler.flush()

        assertTrue(exporter.confirmed.isEmpty())
        assertTrue(exporter.attempted.all { it.dependencies.isEmpty() }, "a dependency was offered with the report unconfirmed")
        assertTrue(exporter.attempted.count { it.sbom != null } >= 2, "the report must be offered again")

        exporter.failManifest = { false }
        scheduler.flush()

        assertEquals(1, exporter.confirmed.count { it.sbom != null })
        assertEquals(1, exporter.confirmed.sumOf { it.dependencies.size })
        assertReportsLead(exporter.confirmed)
    }

    @Test
    fun `a listing with no dependencies still sends its report, alone on an empty manifest`() {
        val dependencies = DependencyRegistry()
        dependencies.recordSbom(SbomIndex.notFound())
        dependencies.markListingComplete()
        val exporter = Attempts()

        scheduler(exporter, dependencies).flush()

        val manifest = exporter.confirmed.first()
        assertEquals(SbomState.NOT_FOUND, manifest.sbom?.state)
        assertTrue(manifest.probes.isEmpty() && manifest.dependencies.isEmpty() && manifest.endpoints.isEmpty())
    }

    @Test
    fun `a failed listing still sends its report and never sends dependencies`() {
        val dependencies = DependencyRegistry()
        Agent.recordSbom(dependencies) { SbomIndex.unreadable("bad json", "sbom.json") }
        Agent.runDependencyListing({ throw IllegalStateException("simulated") }, dependencies)
        val exporter = Attempts()
        val scheduler = scheduler(exporter, dependencies, probes(1))

        repeat(3) { scheduler.flush() }

        assertEquals(1, exporter.confirmed.count { it.sbom?.state == SbomState.UNREADABLE })
        assertEquals(
            "bad json",
            exporter.confirmed
                .first { it.sbom != null }
                .sbom
                ?.reason,
        )
        assertTrue(exporter.confirmed.none { it.dependencies.isNotEmpty() })
        assertTrue(exporter.confirmed.none { it.dependenciesListed })
    }

    @Test
    fun `the report is sent once after it is confirmed and never again`() {
        val dependencies = DependencyRegistry()
        dependencies.recordSbom(foundReport())
        dependencies.registerStartup("a")
        dependencies.markListingComplete()
        dependencies.countAndDeliver()
        val exporter = Attempts()
        val scheduler = scheduler(exporter, dependencies, probes(1))

        repeat(5) { scheduler.flush() }
        scheduler.flushOnShutdown(Duration.ofSeconds(5))

        assertEquals(1, exporter.attempted.count { it.sbom != null })
    }

    @Test
    fun `a run whose listing has not run sends no report and no dependency`() {
        val dependencies = DependencyRegistry()
        dependencies.registerStartup("a")
        dependencies.countAndDeliver()
        val exporter = Attempts()
        val scheduler = scheduler(exporter, dependencies, probes(1))

        repeat(3) { scheduler.flush() }

        assertTrue(exporter.attempted.none { it.sbom != null || it.dependencies.isNotEmpty() })
        assertNull(dependencies.sbomReport)
    }

    @Test
    fun `dependenciesListed stays false until the report is confirmed`() {
        val dependencies = DependencyRegistry()
        dependencies.recordSbom(SbomIndex.notFound())
        dependencies.markListingComplete()
        assertFalse(dependencies.isStartupListingDelivered, "a listing with no dependencies is not delivered before its report")
        val exporter = Attempts()
        exporter.failManifest = { it.sbom != null }
        val scheduler = scheduler(exporter, dependencies, probes(1))

        scheduler.flush()
        scheduler.flush()

        assertTrue(exporter.attempted.none { it.dependenciesListed }, "dependenciesListed went out with the report unconfirmed")
        assertFalse(dependencies.isStartupListingDelivered)

        exporter.failManifest = { false }
        scheduler.flush()

        assertTrue(dependencies.isStartupListingDelivered)
        val reportAt = exporter.confirmed.indexOfFirst { it.sbom != null }
        val listedAt = exporter.confirmed.indexOfFirst { it.dependenciesListed }
        assertTrue(reportAt >= 0 && listedAt > reportAt, "report at $reportAt, flag at $listedAt")
    }

    @Test
    fun `dependencies go out with their real match and ref`() {
        val dependencies = DependencyRegistry()
        dependencies.recordSbom(foundReport())
        dependencies.register(
            listOf(DependencyIdentity("g", "a", "1")),
            DependencyIdentitySource.POM_PROPERTIES,
            "/libs/a.jar",
            DependencyDiscoverySource.STARTUP_CLASSPATH,
            classCount = 1,
            sbomMatch = SbomMatch.MATCHED,
            sbomRef = "pkg:c1",
        )
        dependencies.register(
            listOf(DependencyIdentity("g", "b", "1")),
            DependencyIdentitySource.POM_PROPERTIES,
            "/libs/b.jar",
            DependencyDiscoverySource.STARTUP_CLASSPATH,
            classCount = 1,
            sbomMatch = SbomMatch.NOT_LISTED,
        )
        dependencies.markListingComplete()
        dependencies.countAndDeliver()
        val exporter = Attempts()
        val scheduler = scheduler(exporter, dependencies)

        scheduler.flush()
        scheduler.flush()

        val sent = exporter.confirmed.flatMap { it.dependencies }.associateBy { it.identities.single().artifactId }
        assertEquals(SbomMatch.MATCHED to "pkg:c1", sent.getValue("a").let { it.sbomMatch to it.sbomRef })
        assertEquals(SbomMatch.NOT_LISTED to null, sent.getValue("b").let { it.sbomMatch to it.sbomRef })
        val decoded =
            ProtoPayloadCodec.decodeProbeManifest(
                ProtoPayloadCodec.encode(exporter.confirmed.first { it.dependencies.isNotEmpty() }),
            )
        assertEquals(
            SbomMatch.MATCHED,
            decoded.dependencies
                .first { it.identities.single().artifactId == "a" }
                .sbomMatch,
        )
    }

    @Test
    fun `a report's entry weight covers what it adds to a manifest`() {
        val index = foundReport(components = 3)
        val report = assertNotNull(index.report)
        val bare = ProbeManifest(resource, emptyList())

        val withReport = ProtoPayloadCodec.weightOf(bare.copy(sbom = report))

        assertTrue(withReport.bytes > ProtoPayloadCodec.weightOf(bare).bytes)
        val entry = ProtoPayloadCodec.entryWeight(report)
        assertTrue(entry.bytes >= withReport.bytes - ProtoPayloadCodec.weightOf(bare).bytes)
        assertTrue(entry.elements >= 1 + report.components.size)
    }

    @Test
    fun `under random failures and riders no dependency is offered before a confirmed report`() {
        for (seed in 1..40) {
            val random = Random(seed)
            val dependencies = DependencyRegistry()
            val probeRegistry = ProbeRegistry()
            val exporter = Attempts()
            val failing = AtomicBoolean(false)
            val externals = ExternalClassRegistry(dependencies::isListingComplete, { null }, dependencies::isSendable)
            val scheduler2 = scheduler(exporter, dependencies, probeRegistry, 2 + random.nextInt(6), externals)
            var registered = 0
            var classes = 0
            val recordAt = random.nextInt(8)
            val onlyTheReportFails = seed % 2 == 0

            repeat(25) { step ->
                failing.set(random.nextInt(3) == 0)
                exporter.failManifest = { failing.get() && (!onlyTheReportFails || it.sbom != null) }
                if (step == recordAt) {
                    dependencies.recordSbom(if (random.nextBoolean()) foundReport(1 + random.nextInt(8)) else SbomIndex.notFound())
                }
                if (dependencies.sbomReport != null && random.nextInt(3) == 0) {
                    val more = 1 + random.nextInt(4)
                    dependencies.registerStartup(*Array(more) { "d${registered++}" })
                    externals.recordResolved("com.lib.C$registered", registered - 1)
                }
                if (dependencies.sbomReport != null && random.nextInt(6) == 0) dependencies.markListingComplete()
                if (random.nextBoolean()) {
                    val count = 1 + random.nextInt(3)
                    repeat(count) {
                        classes++
                        probeRegistry.register(
                            "com.example.K$classes",
                            classes.toLong(),
                            listOf(ProbeMeta(ProbeKind.METHOD, "m", "()V", 1)),
                        )
                    }
                }
                dependencies.countAndDeliver()

                scheduler2.flush()

                var reportConfirmed = false
                for ((manifest, wasConfirmed) in exporter.log.toList()) {
                    if (manifest.dependencies.isNotEmpty()) {
                        assertTrue(reportConfirmed, "seed $seed step $step: a dependency was offered before a confirmed report")
                    }
                    if (manifest.externalClasses.any { it.dependencyId != null }) {
                        assertTrue(
                            reportConfirmed,
                            "seed $seed step $step: an external class mapping was offered before a confirmed report",
                        )
                    }
                    if (manifest.dependenciesListed) {
                        assertTrue(
                            reportConfirmed,
                            "seed $seed step $step: dependenciesListed before the report",
                        )
                    }
                    if (manifest.sbom != null && wasConfirmed) reportConfirmed = true
                }
            }
        }
    }

    @Test
    fun `an external class mapping to a dependency waits for the report`() {
        val dependencies = DependencyRegistry()
        dependencies.recordSbom(foundReport())
        dependencies.registerStartup("lib")
        dependencies.markListingComplete()
        dependencies.countAndDeliver()
        val externals = ExternalClassRegistry(dependencies::isListingComplete, { null }, dependencies::isSendable)
        externals.recordResolved("com.lib.C", 0)
        val exporter = Attempts()
        exporter.failManifest = { it.sbom != null }

        scheduler(exporter, dependencies, externalClassRegistry = externals).flush()

        assertTrue(exporter.attempted.none { m -> m.externalClasses.any { it.dependencyId != null } })
        exporter.failManifest = { false }
        scheduler(exporter, dependencies, externalClassRegistry = externals).flush()
        val firstReport = exporter.confirmed.indexOfFirst { it.sbom != null }
        val firstMapping = exporter.confirmed.indexOfFirst { m -> m.externalClasses.any { it.dependencyId != null } }
        assertTrue(firstReport >= 0 && firstMapping > firstReport, "report at $firstReport, mapping at $firstMapping")
    }
}
