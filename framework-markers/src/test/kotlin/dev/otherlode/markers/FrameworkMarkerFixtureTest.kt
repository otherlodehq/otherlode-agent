package dev.otherlode.markers

import dev.otherlode.registry.FrameworkMarkers
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrameworkMarkerFixtureTest {
    private enum class Claim { CONFIGURED, STARTED }

    private class Fixture(
        val markerId: String,
        val framework: String,
        val mainClass: String,
        val baselineMode: String,
        val claim: Claim,
        val alsoAbsent: List<String> = emptyList(),
        val notComplete: List<String> = emptyList(),
        val alsoComplete: Map<String, Set<String>> = emptyMap(),
    )

    private val fixtures =
        listOf(
            Fixture("grpc-server", "grpc", "markers.GrpcMain", "client", Claim.STARTED),
            Fixture("armeria-server", "armeria", "markers.ArmeriaMain", "client", Claim.STARTED),
            Fixture("undertow-routing-handler", "undertow", "markers.UndertowMain", "baseline", Claim.CONFIGURED),
            Fixture("javalin-5", "javalin", "markers.JavalinMain", "baseline", Claim.STARTED),
            Fixture("play-server", "play-pekko", "markers.PlayMain", "baseline", Claim.STARTED),
            Fixture("play-server", "play-akka", "markers.PlayMain", "baseline", Claim.STARTED),
            Fixture("play-server", "play-netty", "markers.PlayMain", "baseline", Claim.STARTED),
            Fixture("helidon-webserver", "helidon", "markers.HelidonMain", "client", Claim.STARTED),
            Fixture(
                "grails-url-mappings",
                "grails",
                "markers.GrailsMain",
                "baseline",
                Claim.CONFIGURED,
                notComplete = listOf("batch"),
                alsoComplete = mapOf("war" to setOf("7.0.0", "7.2.4", "8.0.0")),
            ),
            Fixture("struts2-dispatcher", "struts", "markers.StrutsMain", "baseline", Claim.STARTED),
            Fixture(
                "webflux-router-without-dispatcher",
                "webflux",
                "markers.WebFluxMain",
                "client",
                Claim.CONFIGURED,
                alsoAbsent = listOf("dispatcher"),
            ),
        )

    private val releases: List<String> = ForkedJvm.property("markers.releases").split(",")

    private fun setsOf(markerId: String): List<List<String>> = FrameworkMarkers.ALL.single { it.id == markerId }.classSets

    private fun classesOf(markerId: String): List<String> = setsOf(markerId).first()

    @Test
    fun `every marker the agent lists has a fixture, and every fixture a marker`() {
        assertEquals(FrameworkMarkers.ALL.map { it.id }.sorted(), fixtures.map { it.markerId }.distinct().sorted())
        for (fixture in fixtures) {
            assertTrue(releases.any { it.startsWith("${fixture.framework}:") }, "${fixture.markerId} has pinned releases")
        }
    }

    private val forks =
        Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors()) {
            Thread(it).apply { isDaemon = true }
        }

    private val completedSets = java.util.concurrent.ConcurrentHashMap<String, MutableSet<List<String>>>()

    @TestFactory
    fun `each marker is absent from the baseline and present when serving, on every pinned release`(): List<DynamicTest> =
        fixtures.flatMap { fixture ->
            releases.filter { it.startsWith("${fixture.framework}:") }.map { release ->
                val version = release.substringAfter(':')
                DynamicTest.dynamicTest("${fixture.markerId} on ${fixture.framework} $version") { prove(fixture, version) }
            }
        } +
            fixtures.map { it.markerId }.distinct().map { markerId ->
                DynamicTest.dynamicTest("every class set of $markerId is completed on some pinned release") {
                    assertEquals(setsOf(markerId).toSet(), completedSets[markerId].orEmpty().toSet())
                }
            }

    private fun prove(
        fixture: Fixture,
        version: String,
    ) {
        val classpath = ForkedJvm.classpath(fixture.framework, version)
        val sets = setsOf(fixture.markerId)
        val all = sets.flatten()

        fun present(run: ForkedRun) = all.filter { it in run.loadedClasses }

        fun matched(run: ForkedRun) = sets.firstOrNull { run.loadedClasses.containsAll(it) }

        fun start(mode: String) = CompletableFuture.supplyAsync({ ForkedJvm.run(classpath, fixture.mainClass, mode) }, forks)

        val baselineRun = start(fixture.baselineMode)
        val configuredRun = start("configured")
        val servingRun = start("serving")
        val extraRuns = fixture.alsoAbsent.associateWith { start(it) }
        val incompleteRuns = fixture.notComplete.associateWith { start(it) }
        val completeRuns =
            fixture.alsoComplete
                .filterValues { version in it }
                .keys
                .associateWith { start(it) }
        val started = listOf(baselineRun, configuredRun, servingRun) + extraRuns.values + incompleteRuns.values + completeRuns.values
        CompletableFuture.allOf(*started.toTypedArray()).exceptionally { null }.join()
        val baseline = baselineRun.join()
        val configured = configuredRun.join()
        val serving = servingRun.join()
        val extra = extraRuns.mapValues { it.value.join() }
        val incomplete = incompleteRuns.mapValues { it.value.join() }
        val complete = completeRuns.mapValues { it.value.join() }

        record(
            "${fixture.markerId} ${fixture.framework} $version: baseline=${present(baseline).size}/${all.size} " +
                "configured=${matched(configured)?.joinToString("+") ?: "none (${present(configured).size}/${all.size})"} " +
                "serving=${matched(serving)?.joinToString("+") ?: "none (${present(serving).size}/${all.size})"}" +
                extra.entries.joinToString("") { (mode, run) -> " $mode=${present(run).size}/${all.size}" } +
                incomplete.entries.joinToString("") { (mode, run) -> " $mode=${present(run).size}/${all.size} (no set complete)" } +
                complete.entries.joinToString("") { (mode, run) -> " $mode=${matched(run)?.joinToString("+")}" },
        )

        assertTrue(serving.output.contains("response: ok"), "a request was answered. Output:\n${serving.output}")
        assertEquals(emptyList(), present(baseline), "absent from the ${fixture.baselineMode} run. Output:\n${baseline.output}")
        val servedSet = matched(serving)
        assertTrue(servedSet != null, "a class set of ${fixture.markerId} loaded when serving")
        completedSets.computeIfAbsent(fixture.markerId) {
            java.util.concurrent.ConcurrentHashMap
                .newKeySet()
        } += servedSet
        when (fixture.claim) {
            Claim.CONFIGURED -> assertTrue(matched(configured) != null, "a configured claim: loaded without starting")
            Claim.STARTED -> assertEquals(null, matched(configured), "a started claim: no set is complete until the server starts")
        }
        for ((mode, run) in complete) {
            assertTrue(run.output.contains("response: ok"), "$mode answered a request. Output:\n${run.output}")
            val set = matched(run)
            assertTrue(set != null, "a class set of ${fixture.markerId} loaded in the $mode run")
            completedSets.getValue(fixture.markerId) += set
        }
        for ((mode, run) in incomplete) {
            assertEquals(null, matched(run), "no set is complete in the $mode run. Output:\n${run.output}")
        }
        for ((mode, run) in extra) {
            assertTrue(run.output.contains("response: ok"), "$mode answered a request. Output:\n${run.output}")
            assertEquals(emptyList(), present(run), "absent from the $mode run")
        }
    }

    @Test
    fun `the Javalin 5 marker class is in no Javalin release a module covers`() {
        val marker = classesOf("javalin-5").first().replace('.', '/') + ".class"
        val covered = ForkedJvm.property("markers.javalinCovered").split(",")
        assertTrue(covered.isNotEmpty())
        for (version in covered) {
            val jar =
                ForkedJvm
                    .property("markers.javalinCovered.$version")
                    .split(File.pathSeparator)
                    .single { File(it).name.startsWith("javalin-$version") }
            ZipFile(jar).use { zip ->
                assertTrue(zip.getEntry(marker) == null, "Javalin $version carries $marker")
                assertTrue(zip.getEntry("io/javalin/Javalin.class") != null, "Javalin $version is the jar read")
            }
        }
    }

    @TestFactory
    fun `a Javalin 4 server never completes the Javalin 5 marker`(): List<DynamicTest> =
        ForkedJvm.property("markers.javalinOlder").split(",").map { version ->
            DynamicTest.dynamicTest("javalin-5 on javalin $version") {
                val marker = classesOf("javalin-5")
                val serving = ForkedJvm.run(ForkedJvm.classpath("javalin-older", version), "markers.JavalinMain", "serving-empty")
                record(
                    "javalin-5 javalin $version (must not match): serving=${marker.count { it in serving.loadedClasses }}/${marker.size}",
                )
                assertTrue(serving.output.contains("response: "), "a request was answered. Output:\n${serving.output}")
                assertTrue(!serving.loadedClasses.containsAll(marker), "Javalin $version completes ${marker.joinToString()}")
            }
        }

    private fun record(line: String) {
        println(line)
        val report = File("build/reports/framework-markers.txt")
        report.parentFile.mkdirs()
        synchronized(FrameworkMarkerFixtureTest::class.java) { report.appendText(line + "\n") }
    }
}
