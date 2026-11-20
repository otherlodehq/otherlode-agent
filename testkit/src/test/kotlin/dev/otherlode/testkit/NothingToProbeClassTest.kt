package dev.otherlode.testkit

import dev.otherlode.export.DeclaredClass
import dev.otherlode.export.DeclaredMethod
import dev.otherlode.export.DeltaBatch
import dev.otherlode.export.DependencyDelta
import dev.otherlode.export.DependencyDiscoverySource
import dev.otherlode.export.DependencyIdentity
import dev.otherlode.export.DependencyIdentitySource
import dev.otherlode.export.DependencyLocation
import dev.otherlode.export.ExternalClass
import dev.otherlode.export.HttpExporter
import dev.otherlode.export.NothingToProbeClass
import dev.otherlode.export.ResourceAttributes
import dev.otherlode.export.StaticBaseline
import dev.otherlode.export.UnprobedClass
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NothingToProbeClassTest {
    private val collector = OtherlodeTestCollector.start()
    private val exporter = HttpExporter(collector.exportUrl)
    private val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")

    @AfterTest
    fun tearDown() {
        collector.close()
    }

    private val library =
        DependencyLocation(
            dependencyId = 0,
            identities = listOf(DependencyIdentity("org.springframework.data", "spring-data-jpa", "3.0")),
            identitySource = DependencyIdentitySource.POM_PROPERTIES,
            location = "/libs/spring-data-jpa.jar",
            discoverySource = DependencyDiscoverySource.STARTUP_CLASSPATH,
            classCount = 10,
        )

    private fun manifest(nothingToProbe: List<NothingToProbeClass> = emptyList()) {
        exporter.exportManifest(
            watchedManifest(
                resource,
                emptyList(),
                dependencies = listOf(library),
                externalClasses = listOf(ExternalClass("org.springframework.data.jpa.repository.JpaRepository", 0)),
                referencesRecorded = true,
                dependenciesListed = true,
                nothingToProbeClasses = nothingToProbe,
            ),
        )
        exporter.exportDeltaBatch(DeltaBatch(resource, emptyList(), dependencyDeltas = listOf(DependencyDelta(0, 1L, 1L))))
    }

    private fun baseline(
        unprobed: List<UnprobedClass>,
        recorded: Boolean,
        declared: List<DeclaredClass> = emptyList(),
    ) {
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = resource,
                declaredClasses = declared,
                unprobedClasses = unprobed,
                scannedAt = 1000L,
                externalClasses = listOf(ExternalClass("org.springframework.data.jpa.repository.JpaRepository", 0)),
                unprobedReferencesRecorded = recorded,
            ),
        )
        exporter.exportDeltaBatch(DeltaBatch(resource, emptyList()))
    }

    private val jpa = "org.springframework.data.jpa.repository.JpaRepository"

    private fun status() = collector.dependency("org.springframework.data", "spring-data-jpa").status

    @Test
    fun `a reference from a loaded class with nothing to probe makes the dependency used`() {
        manifest(listOf(NothingToProbeClass("demo.OwnerRepository", listOf(jpa))))
        baseline(emptyList(), recorded = true)

        assertEquals(DependencyUsage.USED, status())
    }

    @Test
    fun `without that class the same dependency reads unreferenced`() {
        manifest()
        baseline(emptyList(), recorded = true)

        assertEquals(DependencyUsage.UNREFERENCED, status())
    }

    @Test
    fun `an unprobed class of a complete baseline that references the dependency and never loaded reads unreached`() {
        manifest()
        baseline(listOf(UnprobedClass("demo.OwnerRepository", "no concrete methods to probe", listOf(jpa))), recorded = true)

        assertEquals(DependencyUsage.UNREACHED, status())
    }

    @Test
    fun `an unprobed class of the baseline that loaded makes the dependency used`() {
        manifest(listOf(NothingToProbeClass("demo.OwnerRepository", emptyList())))
        baseline(listOf(UnprobedClass("demo.OwnerRepository", "no concrete methods to probe", listOf(jpa))), recorded = true)

        assertEquals(DependencyUsage.USED, status())
    }

    @Test
    fun `a baseline that does not say it recorded unprobed references backs neither unreferenced nor unreached`() {
        manifest()
        baseline(emptyList(), recorded = false)

        assertEquals(DependencyUsage.NO_LIVE_REFERENCE, status())
    }

    @Test
    fun `a class with nothing to probe counts as loaded, so a baseline site in it is not never loaded, and the payload is accepted`() {
        manifest(listOf(NothingToProbeClass("demo.Both", emptyList())))
        baseline(
            emptyList(),
            recorded = true,
            declared = listOf(DeclaredClass("demo.Both", listOf(DeclaredMethod("run", "()V", referencedClasses = listOf(jpa))))),
        )

        assertEquals(emptyList(), collector.rejectedPayloads())
        assertEquals(
            listOf(DependencyReferenceSite("demo.Both", "run", neverLoaded = false)),
            collector.dependency("org.springframework.data", "spring-data-jpa").sites,
        )
        assertEquals(emptyList(), collector.unreportedClasses())
    }

    @Test
    fun `two entries for one class name union their references`() {
        manifest(listOf(NothingToProbeClass("demo.OwnerRepository", emptyList())))
        manifest(listOf(NothingToProbeClass("demo.OwnerRepository", listOf(jpa))))
        baseline(emptyList(), recorded = true)

        assertEquals(DependencyUsage.USED, status())
    }

    @Test
    fun `the split queries name a complete baseline that lacks the unprobed-references flag`() {
        manifest()
        baseline(emptyList(), recorded = false)

        val failure = assertFailsWith<IllegalStateException> { collector.unreferencedDependencies() }

        assertTrue(failure.message!!.contains("does not say it recorded the references of classes with nothing to probe"), failure.message)
    }
}
