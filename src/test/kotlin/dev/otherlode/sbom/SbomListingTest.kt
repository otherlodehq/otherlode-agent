package dev.otherlode.sbom

import dev.otherlode.Agent
import dev.otherlode.config.AgentConfig
import dev.otherlode.dependencies.DependencyResolver
import dev.otherlode.dependencies.JarClassifier
import dev.otherlode.dependencies.StartupClasspathLister
import dev.otherlode.dependencies.TestJars
import dev.otherlode.dependencies.TestJars.classEntry
import dev.otherlode.dependencies.TestJars.pom
import dev.otherlode.export.ProbeManifest
import dev.otherlode.export.ProtoPayloadCodec
import dev.otherlode.export.ResourceAttributes
import dev.otherlode.export.SbomMatch
import dev.otherlode.export.SbomState
import dev.otherlode.registry.DependencyRegistry
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.util.logging.Handler
import java.util.logging.LogRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.util.logging.Level as JulLevel
import java.util.logging.Logger as JulLogger

class SbomListingTest {
    @TempDir
    lateinit var tempDir: Path

    private val dir: Path get() = tempDir.toRealPath()

    private fun sha1(bytes: ByteArray): String = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

    private val withPom = TestJars.bytes(listOf(pom("org.acme", "with-pom", "1.0"), classEntry("org.acme.A")))
    private val unlisted = TestJars.bytes(listOf(classEntry("org.unlisted.U")))
    private val gradleBuilt = TestJars.bytes(listOf(classEntry("org.gradle.built.G")))

    private fun sbom(): ByteArray =
        """
        {"bomFormat":"CycloneDX","metadata":{"component":{"bom-ref":"root"}},"components":[
          {"bom-ref":"pkg:with-pom","group":"org.acme","name":"with-pom","version":"1.0","hashes":[{"alg":"SHA-1","content":"${sha1(
            withPom,
        )}"}]},
          {"bom-ref":"pkg:gradle","group":"org.gradle","name":"built","version":"2.0-SNAPSHOT","hashes":[{"alg":"SHA-1","content":"${sha1(
            gradleBuilt,
        ).uppercase()}"}]}
        ],"dependencies":[{"ref":"root","dependsOn":["pkg:with-pom","pkg:gradle"]}]}
        """.trimIndent().toByteArray()

    private fun fatJar(withSbom: Boolean): Path =
        TestJars.write(
            dir.resolve("app.jar"),
            listOfNotNull(
                "BOOT-INF/lib/with-pom-1.0.jar" to withPom,
                "BOOT-INF/lib/unlisted-1.0.jar" to unlisted,
                "BOOT-INF/lib/built-2.0-20261118.235019-2.jar" to gradleBuilt,
                if (withSbom) "META-INF/sbom/application.cdx.json" to sbom() else null,
            ),
            mapOf("Spring-Boot-Lib" to "BOOT-INF/lib/"),
        )

    private val config = AgentConfig.parse(null, env = { null }, systemProperties = { null }, detectServiceName = { null })

    private fun matches(registry: DependencyRegistry) =
        registry.entries().filter { it.location.startsWith("BOOT-INF") }.associate {
            it.location.substringAfterLast('/') to
                (it.sbomMatch to it.sbomRef)
        }

    private fun warnings(block: () -> Unit): List<String> {
        val records = mutableListOf<LogRecord>()
        val handler =
            object : Handler() {
                override fun publish(record: LogRecord) {
                    records += record
                }

                override fun flush() {}

                override fun close() {}
            }
        val logger = JulLogger.getLogger(Agent::class.java.name)
        val original = logger.level
        logger.addHandler(handler)
        logger.level = JulLevel.ALL
        try {
            block()
        } finally {
            logger.removeHandler(handler)
            logger.level = original
        }
        return records.filter { it.level == JulLevel.WARNING }.mapNotNull { it.message }
    }

    @Test
    fun `the listing run registers each jar's internal match and keeps the report on the registry`() {
        val fat = fatJar(withSbom = true)
        val registry = DependencyRegistry()

        Agent.dependencyListingRun(config, registry, fat.toString()).runOnce()

        assertEquals(
            mapOf(
                "with-pom-1.0.jar" to (SbomMatch.MATCHED to "pkg:with-pom"),
                "unlisted-1.0.jar" to (SbomMatch.NOT_LISTED to null),
                "built-2.0-20261118.235019-2.jar" to (SbomMatch.MATCHED to "pkg:gradle"),
            ),
            matches(registry),
        )
        val report = assertNotNull(registry.sbomReport)
        assertEquals(SbomState.FOUND, report.state)
        assertEquals("META-INF/sbom/application.cdx.json", report.location)
        assertEquals("root", report.rootRef)
        assertEquals(2, report.components.size)
    }

    @Test
    fun `the dependencies a manifest carries encode with their real match and ref`() {
        val registry = DependencyRegistry()
        Agent.dependencyListingRun(config, registry, fatJar(withSbom = true).toString()).runOnce()
        val locations = registry.entries().filter { it.location.startsWith("BOOT-INF") }.map { it.toLocation() }
        assertEquals(3, locations.size)

        val manifest = ProbeManifest(ResourceAttributes("s", null, "i", null, "r"), emptyList(), dependencies = locations)
        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(
            mapOf(
                "with-pom-1.0.jar" to (SbomMatch.MATCHED to "pkg:with-pom"),
                "unlisted-1.0.jar" to (SbomMatch.NOT_LISTED to null),
                "built-2.0-20261118.235019-2.jar" to (SbomMatch.MATCHED to "pkg:gradle"),
            ),
            decoded.dependencies.associate { it.location.substringAfterLast('/') to (it.sbomMatch to it.sbomRef) },
        )
        assertNull(decoded.sbom)
    }

    @Test
    fun `a config whose sbomPath names a file gives that file's report`() {
        val outside = dir.resolve("outside.cdx.json")
        java.nio.file.Files
            .write(outside, sbom())
        val named = AgentConfig.parse("sbomPath=$outside", env = { null }, systemProperties = { null }, detectServiceName = { null })
        val registry = DependencyRegistry()

        Agent.dependencyListingRun(named, registry, fatJar(withSbom = false).toString()).runOnce()

        val report = assertNotNull(registry.sbomReport)
        assertEquals(SbomState.FOUND, report.state)
        assertEquals(2, report.components.size)
        assertEquals(SbomMatch.MATCHED to "pkg:with-pom", matches(registry)["with-pom-1.0.jar"])
    }

    @Test
    fun `a config whose sbomPath names an unreadable file reports it unreadable and warns, with no fallback`() {
        val missing = dir.resolve("missing.cdx.json")
        val named = AgentConfig.parse("sbomPath=$missing", env = { null }, systemProperties = { null }, detectServiceName = { null })
        val registry = DependencyRegistry()

        val noisy = warnings { Agent.dependencyListingRun(named, registry, fatJar(withSbom = true).toString()).runOnce() }

        val report = assertNotNull(registry.sbomReport)
        assertEquals(SbomState.UNREADABLE, report.state)
        assertTrue(report.reason.orEmpty().isNotEmpty())
        assertTrue(noisy.any { "SBOM" in it && "unreadable" in it }, noisy.toString())
        assertTrue(matches(registry).values.all { it == (SbomMatch.UNSPECIFIED to null) })
    }

    @Test
    fun `with no SBOM the report is not found, every dependency is unspecified and no jar is hashed`() {
        val fat = fatJar(withSbom = false)
        val registry = DependencyRegistry()

        val noisy = warnings { Agent.dependencyListingRun(config, registry, fat.toString()).runOnce() }

        assertEquals(SbomState.NOT_FOUND, registry.sbomReport?.state)
        assertEquals(3, matches(registry).size)
        assertTrue(matches(registry).values.all { it == (SbomMatch.UNSPECIFIED to null) })
        assertTrue(noisy.none { "SBOM" in it }, noisy.toString())

        var hashed = 0
        val listed =
            StartupClasspathLister(
                emptyList(),
                emptyList(),
                fat.toString(),
                sbom = SbomIndex.notFound(),
                sha1 = {
                    hashed++
                    "x"
                },
            ).list()
        assertEquals(3, listed.size)
        assertEquals(0, hashed)
    }

    @Test
    fun `with a FOUND SBOM every listed jar is hashed once`() {
        var hashed = 0
        val index = CycloneDxReader.read(sbom(), "x")

        StartupClasspathLister(
            emptyList(),
            emptyList(),
            fatJar(withSbom = true).toString(),
            sbom = index,
            sha1 = {
                hashed++
                JarDigest.sha1(it)
            },
        ).list()

        assertEquals(3, hashed)
    }

    @Test
    fun `a jar that cannot be hashed is ambiguous against a hashed SBOM and the listing carries on`() {
        val index = CycloneDxReader.read(sbom(), "x")

        val listed =
            StartupClasspathLister(
                emptyList(),
                emptyList(),
                fatJar(withSbom = true).toString(),
                sbom = index,
                sha1 = { error("unreadable") },
            ).list()

        assertEquals(3, listed.size)
        assertEquals(setOf(SbomMatch.AMBIGUOUS), listed.map { it.sbomMatch }.toSet())
    }

    @Test
    fun `an unreadable SBOM is reported with one WARNING naming the location and the reason, and the listing still runs`() {
        val given =
            tempDir.resolve("bad.json").also {
                java.nio.file.Files
                    .write(it, "nope".toByteArray())
            }
        val registry = DependencyRegistry()

        val messages =
            warnings {
                Agent.recordSbom(registry) { SbomFinder(JarClassifier(emptyList(), emptyList()), "", given.toString()).find() }
                Agent.runDependencyListing({ emptyList() }, registry)
            }

        val report = assertNotNull(registry.sbomReport)
        assertEquals(SbomState.UNREADABLE, report.state)
        assertEquals(given.toString(), report.location)
        val sbomWarnings = messages.filter { "SBOM" in it }
        assertEquals(1, sbomWarnings.size, messages.toString())
        assertTrue(sbomWarnings.single().startsWith("otherlode: "))
        assertTrue(given.toString() in sbomWarnings.single() && report.reason.orEmpty() in sbomWarnings.single())
        assertTrue(registry.isListingComplete)
    }

    @Test
    fun `a finder that throws becomes an unreadable report`() {
        val registry = DependencyRegistry()

        val messages = warnings { Agent.recordSbom(registry) { throw IllegalStateException("boom") } }

        assertEquals(SbomState.UNREADABLE, registry.sbomReport?.state)
        assertTrue("boom" in registry.sbomReport?.reason.orEmpty())
        assertEquals(1, messages.size)
    }

    @Test
    fun `an error before the listing starts marks the listing failed and keeps the report`() {
        val registry = DependencyRegistry()
        val config = AgentConfig.parse("serviceName=x")

        val fat = fatJar(withSbom = true).toString()

        val noisy =
            warnings { Agent.dependencyListingRun(config, registry, fat, agentLocation = { throw LinkageError("simulated") }).runOnce() }

        assertEquals(DependencyRegistry.ListingOutcome.FAILED, registry.awaitListing(Duration.ZERO))
        assertEquals(SbomState.FOUND, registry.sbomReport?.state)
        assertTrue(registry.entries().isEmpty())
        assertEquals(1, noisy.count { it.startsWith("otherlode: the startup dependency listing failed") }, noisy.toString())
    }

    @Test
    fun `an exception reading the agent's own location costs only its exclusion`() {
        val registry = DependencyRegistry()
        val config = AgentConfig.parse("serviceName=x")
        val fat = fatJar(withSbom = true).toString()

        Agent.dependencyListingRun(config, registry, fat, agentLocation = { throw SecurityException("denied") }).runOnce()

        assertEquals(DependencyRegistry.ListingOutcome.COMPLETE, registry.awaitListing(Duration.ZERO))
        assertTrue(registry.entries().isNotEmpty())
    }

    @Test
    fun `a listing that throws after the SBOM read still leaves the report on the registry`() {
        val fat = fatJar(withSbom = true)
        val registry = DependencyRegistry()

        Agent.recordSbom(registry) { SbomFinder(JarClassifier(emptyList(), emptyList()), fat.toString()).find() }
        Agent.runDependencyListing({ throw IllegalStateException("simulated listing failure") }, registry)

        assertEquals(SbomState.FOUND, registry.sbomReport?.state)
        assertTrue(!registry.isListingComplete)
    }

    @Test
    fun `a jar found only by load is matched by its hash, flat or nested`() {
        val registry = DependencyRegistry()
        registry.recordSbom(CycloneDxReader.read(sbom(), "x"))
        val flat = TestJars.write(dir.resolve("flat/renamed-9.jar"), listOf(pom("org.acme", "with-pom", "1.0"), classEntry("org.acme.A")))
        val outer =
            TestJars.write(
                dir.resolve("app.war"),
                listOf(
                    "WEB-INF/lib/other-1.jar" to gradleBuilt,
                    "WEB-INF/lib/none-1.jar" to unlisted,
                ),
            )
        val resolver = DependencyResolver(registry, JarClassifier(emptyList(), emptyList()))

        resolver.resolveLocation(flat.toUri().toString())
        resolver.resolveLocation("jar:file:$outer!/WEB-INF/lib/other-1.jar!/")
        resolver.resolveLocation("jar:file:$outer!/WEB-INF/lib/none-1.jar!/")

        val byLocation = registry.entries().associate { it.location.substringAfterLast('/') to (it.sbomMatch to it.sbomRef) }
        assertEquals(SbomMatch.MATCHED to "pkg:with-pom", byLocation["renamed-9.jar"])
        assertEquals(SbomMatch.MATCHED to "pkg:gradle", byLocation["other-1.jar"])
        assertEquals(SbomMatch.NOT_LISTED to null, byLocation["none-1.jar"])
    }

    @Test
    fun `a jar found by load with no FOUND report is unspecified and not hashed`() {
        val registry = DependencyRegistry()
        registry.recordSbom(SbomIndex.notFound())
        val flat = TestJars.write(dir.resolve("flat/late-1.jar"), listOf(pom("org.late", "late", "1"), classEntry("org.late.A")))
        var hashed = 0
        val resolver =
            DependencyResolver(
                registry,
                JarClassifier(emptyList(), emptyList()),
                sha1 = {
                    hashed++
                    "x"
                },
            )

        resolver.resolveLocation(flat.toUri().toString())

        assertEquals(SbomMatch.UNSPECIFIED, registry.entries().single().sbomMatch)
        assertEquals(0, hashed)
    }
}
