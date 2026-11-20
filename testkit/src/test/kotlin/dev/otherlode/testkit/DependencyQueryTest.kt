package dev.otherlode.testkit

import dev.otherlode.export.ClassReferences
import dev.otherlode.export.DeclaredClass
import dev.otherlode.export.DeclaredMethod
import dev.otherlode.export.DeltaBatch
import dev.otherlode.export.DependencyDelta
import dev.otherlode.export.DependencyDiscoverySource
import dev.otherlode.export.DependencyIdentity
import dev.otherlode.export.DependencyIdentitySource
import dev.otherlode.export.DependencyLocation
import dev.otherlode.export.ExternalClass
import dev.otherlode.export.FailedClass
import dev.otherlode.export.HttpExporter
import dev.otherlode.export.ProbeDelta
import dev.otherlode.export.ProbeKind
import dev.otherlode.export.ProbeLocation
import dev.otherlode.export.ResourceAttributes
import dev.otherlode.export.SkippedClass
import dev.otherlode.export.StaticBaseline
import dev.otherlode.export.UnreportedClass
import java.time.Duration
import java.util.concurrent.TimeoutException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import dev.otherlode.testkit.DependencyDiscoverySource as RefDiscoverySource

class DependencyQueryTest {
    private val collector = OtherlodeTestCollector.start()
    private val exporter = HttpExporter(collector.exportUrl)

    @AfterTest
    fun tearDown() {
        collector.close()
    }

    private fun dependency(
        id: Int,
        groupId: String?,
        artifactId: String,
        version: String? = "1.0",
        discoverySource: DependencyDiscoverySource = DependencyDiscoverySource.STARTUP_CLASSPATH,
        extraIdentities: List<DependencyIdentity> = emptyList(),
    ) = DependencyLocation(
        dependencyId = id,
        identities = listOf(DependencyIdentity(groupId, artifactId, version)) + extraIdentities,
        identitySource = if (groupId == null) DependencyIdentitySource.FILENAME else DependencyIdentitySource.POM_PROPERTIES,
        location = "/libs/$artifactId.jar",
        discoverySource = discoverySource,
        classCount = 10,
    )

    private fun methodProbe(
        classId: Int,
        probeIndex: Int,
        className: String,
        methodName: String,
        referenced: List<String> = emptyList(),
    ) = ProbeLocation(
        classId,
        probeIndex,
        ProbeKind.METHOD,
        className,
        methodName,
        "()V",
        1,
        null,
        referencedClasses = referenced,
    )

    private fun manifest(
        dependencies: List<DependencyLocation> = emptyList(),
        probes: List<ProbeLocation> = emptyList(),
        externalClasses: List<ExternalClass> = emptyList(),
        classReferences: List<ClassReferences> = emptyList(),
        unreportedClasses: List<UnreportedClass> = emptyList(),
        skippedClasses: List<SkippedClass> = emptyList(),
        failedClasses: List<FailedClass> = emptyList(),
        referencesRecorded: Boolean = true,
        dependenciesListed: Boolean = true,
        instanceId: String = "i-1",
    ) {
        exporter.exportManifest(
            watchedManifest(
                resource = ResourceAttributes("svc", null, instanceId, null, "run-1"),
                probes = probes,
                dependencies = dependencies,
                classReferences = classReferences,
                externalClasses = externalClasses,
                unreportedClasses = unreportedClasses,
                skippedClasses = skippedClasses,
                failedClasses = failedClasses,
                referencesRecorded = referencesRecorded,
                dependenciesListed = dependenciesListed,
            ),
        )
        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, instanceId, null, "run-1"), emptyList()))
    }

    private fun deltas(
        dependencyDeltas: List<DependencyDelta> = emptyList(),
        probeDeltas: List<ProbeDelta> = emptyList(),
        instanceId: String = "i-1",
    ) {
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, instanceId, null, "run-1"), probeDeltas, dependencyDeltas = dependencyDeltas),
        )
    }

    private fun baseline(
        declaredClasses: List<DeclaredClass> = emptyList(),
        externalClasses: List<ExternalClass> = emptyList(),
        chunkCount: Int = 1,
        instanceId: String = "i-1",
    ) {
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, instanceId, null, "run-1"),
                declaredClasses = declaredClasses,
                scannedAt = 1000L,
                unprobedReferencesRecorded = true,
                chunkIndex = 0,
                chunkCount = chunkCount,
                externalClasses = externalClasses,
            ),
        )
    }

    @Test
    fun `an identity whose id holds a colon, a backslash or a comma still lists its version`() {
        manifest(
            dependencies =
                listOf(
                    dependency(0, "org.example", "odd:artifact", "1.2"),
                    dependency(1, "org.example", "back\\slash", "2.0"),
                    dependency(2, "org,example", "comma,artifact", "3.0"),
                ),
        )

        assertEquals(
            setOf("1.2"),
            collector
                .dependency("org.example", "odd:artifact")
                .identities
                .single()
                .versions,
        )
        assertEquals(
            setOf("2.0"),
            collector
                .dependency("org.example", "back\\slash")
                .identities
                .single()
                .versions,
        )
        assertEquals(
            setOf("3.0"),
            collector
                .dependency("org,example", "comma,artifact")
                .identities
                .single()
                .versions,
        )
    }

    @Test
    fun `dependency matches by group and artifact, and a null or empty group matches a filename identity`() {
        manifest(
            dependencies =
                listOf(
                    dependency(0, "com.fasterxml.jackson.core", "jackson-databind", "2.15.1"),
                    dependency(1, null, "commons-lang3", "3.14.0"),
                ),
        )
        deltas(listOf(DependencyDelta(0, 1L, 12L)))

        val jackson = collector.dependency("com.fasterxml.jackson.core", "jackson-databind")
        assertEquals("com.fasterxml.jackson.core:jackson-databind", jackson.identityKey)
        assertEquals(listOf(DependencyIdentityRef("com.fasterxml.jackson.core", "jackson-databind", setOf("2.15.1"))), jackson.identities)
        assertEquals(12L, jackson.loadedClassesTotal)
        assertEquals(10, jackson.classCount)
        assertEquals(setOf(RefDiscoverySource.STARTUP_CLASSPATH), jackson.discoverySources)
        assertEquals(DependencyUsage.NO_LIVE_REFERENCE, jackson.status)

        assertEquals(":commons-lang3", collector.dependency(null, "commons-lang3").identityKey)
        assertEquals(DependencyUsage.UNLOADED, collector.dependency("", "commons-lang3").status)
        assertFailsWith<UnknownDependencyException> { collector.dependency("org.apache.commons", "commons-lang3") }
    }

    @Test
    fun `dependency matches any one identity a shaded jar carries`() {
        manifest(
            dependencies =
                listOf(dependency(0, "com.acme", "fat", extraIdentities = listOf(DependencyIdentity("com.google.guava", "guava", "33.0")))),
        )

        assertEquals("com.acme:fat,com.google.guava:guava", collector.dependency("com.google.guava", "guava").identityKey)
        assertEquals("com.acme:fat,com.google.guava:guava", collector.dependency("com.acme", "fat").identityKey)
    }

    @Test
    fun `a plain jar is matched before a shaded jar that also carries its identity`() {
        manifest(
            dependencies =
                listOf(
                    dependency(0, "com.google.guava", "guava", "33.0"),
                    dependency(1, "com.acme", "fat", extraIdentities = listOf(DependencyIdentity("com.google.guava", "guava", "33.0"))),
                ),
        )
        deltas(listOf(DependencyDelta(0, 1L, 5L)))

        val guava = collector.dependency("com.google.guava", "guava")

        assertEquals("com.google.guava:guava", guava.identityKey)
        assertEquals(DependencyUsage.NO_LIVE_REFERENCE, guava.status)
    }

    @Test
    fun `an identity two shaded jars carry and no plain jar has is ambiguous, and says which jars`() {
        val guava = DependencyIdentity("com.google.guava", "guava", "33.0")
        manifest(
            dependencies =
                listOf(
                    dependency(0, "com.acme", "fat-one", extraIdentities = listOf(guava)),
                    dependency(1, "com.acme", "fat-two", extraIdentities = listOf(guava)),
                ),
        )

        val failure = assertFailsWith<IllegalStateException> { collector.dependency("com.google.guava", "guava") }
        assertTrue(failure.message!!.contains("com.acme:fat-one,com.google.guava:guava"), failure.message)
        assertTrue(failure.message!!.contains("com.acme:fat-two,com.google.guava:guava"), failure.message)
    }

    @Test
    fun `an unknown dependency throws, naming what the collector knows`() {
        val nothingYet = assertFailsWith<UnknownDependencyException> { collector.dependency("com.acme", "missing") }
        assertTrue(nothingYet.message!!.contains("no manifest has listed any dependency"), nothingYet.message)

        manifest(dependencies = listOf(dependency(0, "com.acme", "known"), dependency(1, null, "plain")))

        val failure = assertFailsWith<UnknownDependencyException> { collector.dependency("com.acme", "missing") }
        assertTrue(failure.message!!.contains("com.acme:missing"), failure.message)
        assertTrue(failure.message!!.contains(":plain, com.acme:known"), failure.message)
    }

    @Test
    fun `a dependency is judged as soon as its entry arrives`() {
        deltas(listOf(DependencyDelta(0, 1L, 3L)))
        manifest(dependencies = listOf(dependency(0, "com.acme", "lib")), dependenciesListed = false)

        assertEquals(3L, collector.dependency("com.acme", "lib").loadedClassesTotal)
        assertEquals(DependencyUsage.NO_LIVE_REFERENCE, collector.dependency("com.acme", "lib").status)
    }

    @Test
    fun `awaitDependency returns once the entry arrives, and times out otherwise`() {
        assertFailsWith<TimeoutException> { collector.awaitDependency("com.acme", "lib", Duration.ofMillis(200)) }

        manifest(dependencies = listOf(dependency(0, "com.acme", "other")), dependenciesListed = false)
        assertFailsWith<TimeoutException> { collector.awaitDependency("com.acme", "lib", Duration.ofMillis(200)) }

        manifest(dependencies = listOf(dependency(1, "com.acme", "lib")), dependenciesListed = false)
        collector.awaitDependency("com.acme", "lib", Duration.ofSeconds(5))
    }

    @Test
    fun `the list queries and absentReferences throw until the instance sends dependencies_listed, naming it`() {
        deltas(listOf(DependencyDelta(0, 1L, 3L)))
        manifest(dependencies = listOf(dependency(0, "com.acme", "lib")), dependenciesListed = false)
        baseline()

        val queries =
            listOf(
                collector::unloadedDependencies,
                collector::unreferencedDependencies,
                collector::unreachedDependencies,
                collector::absentReferences,
            )
        for (query in queries) {
            val failure = assertFailsWith<IllegalStateException> { query() }
            assertTrue(failure.message!!.contains("i-1"), failure.message)
            assertTrue(failure.message!!.contains("awaitDependenciesListed"), failure.message)
        }

        manifest()
        assertEquals(emptyList(), collector.unloadedDependencies())
        assertEquals(listOf("com.acme:lib"), collector.unreferencedDependencies().map { it.identityKey })
        assertEquals(emptyList(), collector.unreachedDependencies())
        assertEquals(emptyList(), collector.absentReferences())
    }

    @Test
    fun `with one instance flagged and one not, the list queries throw naming only the unflagged one`() {
        manifest(dependencies = listOf(dependency(0, "com.acme", "lib")), instanceId = "i-flagged")
        manifest(dependencies = listOf(dependency(0, "com.acme", "lib")), dependenciesListed = false, instanceId = "i-waiting")

        for (query in listOf(collector::unloadedDependencies, collector::absentReferences)) {
            val failure = assertFailsWith<IllegalStateException> { query() }
            assertTrue(failure.message!!.contains("i-waiting"), failure.message)
            assertTrue(!failure.message!!.contains("i-flagged"), failure.message)
        }

        manifest(instanceId = "i-waiting")
        assertEquals(listOf("com.acme:lib"), collector.unloadedDependencies().map { it.identityKey })
    }

    @Test
    fun `an instance that sent dependencies_listed with no dependencies has none unloaded`() {
        manifest()

        assertEquals(emptyList(), collector.unloadedDependencies())
    }

    @Test
    fun `the list queries throw while no instance has been heard from`() {
        for (query in listOf(collector::unloadedDependencies, collector::absentReferences)) {
            val failure = assertFailsWith<IllegalStateException> { query() }
            assertTrue(failure.message!!.contains("no instance has been heard from"), failure.message)
        }
    }

    @Test
    fun `an instance heard only by a delta batch holds the list queries back until its flag arrives`() {
        manifest(instanceId = "i-flagged")
        deltas(instanceId = "i-deltas-only")

        val failure = assertFailsWith<IllegalStateException> { collector.unloadedDependencies() }
        assertTrue(failure.message!!.contains("i-deltas-only"), failure.message)
        assertFailsWith<TimeoutException> { collector.awaitDependenciesListed(Duration.ofMillis(200)) }

        manifest(instanceId = "i-deltas-only")
        collector.awaitDependenciesListed(Duration.ofSeconds(5))
        assertEquals(emptyList(), collector.unloadedDependencies())
    }

    @Test
    fun `absentReferences names the missing flag before the missing references_recorded`() {
        manifest(referencesRecorded = false, dependenciesListed = false)

        val unlisted = assertFailsWith<IllegalStateException> { collector.absentReferences() }
        assertTrue(unlisted.message!!.contains("dependencies_listed"), unlisted.message)

        manifest(referencesRecorded = false)
        val unrecorded = assertFailsWith<IllegalStateException> { collector.absentReferences() }
        assertTrue(unrecorded.message!!.contains("references_recorded"), unrecorded.message)
    }

    @Test
    fun `awaitDependenciesListed returns once every instance has sent it, and times out otherwise`() {
        val nobody = assertFailsWith<TimeoutException> { collector.awaitDependenciesListed(Duration.ofMillis(200)) }
        assertTrue(nobody.message!!.contains("no instance"), nobody.message)

        manifest(dependenciesListed = false, instanceId = "i-1")
        manifest(instanceId = "i-2")
        val waiting = assertFailsWith<TimeoutException> { collector.awaitDependenciesListed(Duration.ofMillis(200)) }
        assertTrue(waiting.message!!.contains("i-1"), waiting.message)
        assertTrue(!waiting.message!!.contains("i-2"), waiting.message)

        manifest(instanceId = "i-1")
        collector.awaitDependenciesListed(Duration.ofSeconds(5))
    }

    @Test
    fun `the split queries throw without references_recorded`() {
        manifest(dependencies = listOf(dependency(0, "com.acme", "lib")), referencesRecorded = false)
        deltas(listOf(DependencyDelta(0, 1L, 3L)))
        baseline()

        for (query in listOf(collector::unreferencedDependencies, collector::unreachedDependencies)) {
            val failure = assertFailsWith<IllegalStateException> { query() }
            assertTrue(failure.message!!.contains("includePackages"), failure.message)
            assertTrue(failure.message!!.contains("staticBaselineEnabled=true"), failure.message)
        }
        assertFailsWith<IllegalStateException> { collector.absentReferences() }
        assertEquals(DependencyUsage.LOADED, collector.dependency("com.acme", "lib").status)
    }

    @Test
    fun `the split queries throw without references_recorded even when every listed dependency is unloaded`() {
        manifest(dependencies = listOf(dependency(0, "com.acme", "lib")), referencesRecorded = false)
        baseline()

        assertFailsWith<IllegalStateException> { collector.unreferencedDependencies() }
        assertFailsWith<IllegalStateException> { collector.unreachedDependencies() }
        assertEquals(listOf("com.acme:lib"), collector.unloadedDependencies().map { it.identityKey })
    }

    @Test
    fun `a loaded-class total that arrives lower than one already seen does not lower it`() {
        manifest(dependencies = listOf(dependency(0, "com.acme", "lib")))
        deltas(listOf(DependencyDelta(0, 1L, 12L)))
        deltas(listOf(DependencyDelta(0, 1L, 5L)))

        assertEquals(12L, collector.dependency("com.acme", "lib").loadedClassesTotal)
    }

    @Test
    fun `the split queries throw without a complete static baseline, and answer once it arrives`() {
        manifest(dependencies = listOf(dependency(0, "com.acme", "lib")))
        deltas(listOf(DependencyDelta(0, 1L, 3L)))

        val noBaseline = assertFailsWith<IllegalStateException> { collector.unreferencedDependencies() }
        assertTrue(noBaseline.message!!.contains("staticBaselineEnabled=true"), noBaseline.message)
        assertTrue(noBaseline.message!!.contains("com.acme:lib"), noBaseline.message)

        baseline(chunkCount = 2)
        assertFailsWith<IllegalStateException> { collector.unreachedDependencies() }

        exporter.exportStaticBaseline(
            StaticBaseline(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                scannedAt = 1000L,
                unprobedReferencesRecorded = true,
                chunkIndex = 1,
                chunkCount = 2,
            ),
        )
        assertEquals(listOf("com.acme:lib"), collector.unreferencedDependencies().map { it.identityKey })
        assertEquals(emptyList(), collector.unreachedDependencies())
    }

    @Test
    fun `a name mapped by the manifest keeps that mapping when a later baseline maps it elsewhere`() {
        manifest(dependencies = listOf(dependency(0, "org.example", "first"), dependency(1, "org.example", "second")))
        deltas(listOf(DependencyDelta(0, 1L, 1L), DependencyDelta(1, 1L, 1L)))
        manifest(externalClasses = listOf(ExternalClass("org.example.Old", 0)))
        baseline(
            declaredClasses =
                listOf(
                    DeclaredClass("demo.Legacy", listOf(DeclaredMethod("apply", "()V", referencedClasses = listOf("org.example.Old")))),
                ),
            externalClasses = listOf(ExternalClass("org.example.Old", 1)),
        )

        assertEquals(listOf("org.example:first"), collector.unreachedDependencies().map { it.identityKey })
        assertEquals(listOf("org.example:second"), collector.unreferencedDependencies().map { it.identityKey })
    }

    @Test
    fun `a name mapped by the baseline keeps that mapping when a later manifest maps it elsewhere`() {
        manifest(dependencies = listOf(dependency(0, "org.example", "first"), dependency(1, "org.example", "second")))
        deltas(listOf(DependencyDelta(0, 1L, 1L), DependencyDelta(1, 1L, 1L)))
        baseline(
            declaredClasses =
                listOf(
                    DeclaredClass("demo.Legacy", listOf(DeclaredMethod("apply", "()V", referencedClasses = listOf("org.example.Old")))),
                ),
            externalClasses = listOf(ExternalClass("org.example.Old", 1)),
        )
        manifest(externalClasses = listOf(ExternalClass("org.example.Old", 0)))

        assertEquals(listOf("org.example:second"), collector.unreachedDependencies().map { it.identityKey })
        assertEquals(listOf("org.example:first"), collector.unreferencedDependencies().map { it.identityKey })
    }

    @Test
    fun `unloadedDependencies needs neither references nor a baseline`() {
        manifest(dependencies = listOf(dependency(0, "com.acme", "lib"), dependency(1, "com.acme", "loaded")), referencesRecorded = false)
        deltas(listOf(DependencyDelta(1, 1L, 2L)))

        assertEquals(listOf("com.acme:lib"), collector.unloadedDependencies().map { it.identityKey })
    }

    @Test
    fun `the lists are filtered by status and sorted by identity, across method, class-level and baseline references`() {
        manifest(
            dependencies =
                listOf(
                    dependency(0, "org.zeta", "unloaded-z"),
                    dependency(1, "org.alpha", "unloaded-a"),
                    dependency(2, "org.example", "unreferenced"),
                    dependency(3, "org.example", "from-dead-method"),
                    dependency(4, "org.example", "from-baseline"),
                    dependency(5, "org.example", "from-hit-method"),
                    dependency(6, "org.example", "from-loaded-class"),
                ),
            probes =
                listOf(
                    methodProbe(1, 0, "demo.Controller", "get", listOf("org.example.Hit")),
                    methodProbe(1, 1, "demo.Controller", "legacy", listOf("org.example.Dead")),
                    methodProbe(2, 0, "demo.Config", "<init>"),
                ),
            classReferences = listOf(ClassReferences(2, listOf("org.example.Annotation"))),
            externalClasses =
                listOf(
                    ExternalClass("org.example.Hit", 5),
                    ExternalClass("org.example.Dead", 3),
                    ExternalClass("org.example.Annotation", 6),
                ),
        )
        deltas(
            dependencyDeltas = (2..6).map { DependencyDelta(it, 1L, 1L) },
            probeDeltas = listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L)),
        )
        baseline(
            declaredClasses =
                listOf(DeclaredClass("demo.Legacy", listOf(DeclaredMethod("apply", "()V", referencedClasses = listOf("org.example.Old"))))),
            externalClasses = listOf(ExternalClass("org.example.Old", 4)),
        )

        assertEquals(listOf("org.alpha:unloaded-a", "org.zeta:unloaded-z"), collector.unloadedDependencies().map { it.identityKey })
        assertEquals(listOf("org.example:unreferenced"), collector.unreferencedDependencies().map { it.identityKey })
        val unreached = collector.unreachedDependencies()
        assertEquals(listOf("org.example:from-baseline", "org.example:from-dead-method"), unreached.map { it.identityKey })
        assertEquals(listOf(DependencyReferenceSite("demo.Legacy", "apply", neverLoaded = true)), unreached[0].sites)
        assertEquals(listOf(DependencyReferenceSite("demo.Controller", "legacy", neverLoaded = false)), unreached[1].sites)
        assertEquals(DependencyUsage.USED, collector.dependency("org.example", "from-hit-method").status)
        assertEquals(DependencyUsage.USED, collector.dependency("org.example", "from-loaded-class").status)
    }

    @Test
    fun `an unreported class counts as loaded, so a baseline site in it is not marked never loaded`() {
        manifest(
            dependencies = listOf(dependency(0, "org.example", "lib")),
            unreportedClasses = listOf(UnreportedClass("demo.Deflected", 1L)),
        )
        deltas(listOf(DependencyDelta(0, 1L, 1L)))
        baseline(
            declaredClasses =
                listOf(
                    DeclaredClass("demo.Deflected", listOf(DeclaredMethod("run", "()V", referencedClasses = listOf("org.example.Lib")))),
                ),
            externalClasses = listOf(ExternalClass("org.example.Lib", 0)),
        )

        assertEquals(
            listOf(DependencyReferenceSite("demo.Deflected", "run", neverLoaded = false)),
            collector.dependency("org.example", "lib").sites,
        )
    }

    @Test
    fun `a skipped class counts as loaded, so a baseline site in it is not marked never loaded`() {
        manifest(
            dependencies = listOf(dependency(0, "org.example", "lib")),
            skippedClasses = listOf(SkippedClass("demo.Skipped", "unsafe annotation", 1L)),
        )
        deltas(listOf(DependencyDelta(0, 1L, 1L)))
        baseline(
            declaredClasses =
                listOf(DeclaredClass("demo.Skipped", listOf(DeclaredMethod("run", "()V", referencedClasses = listOf("org.example.Lib"))))),
            externalClasses = listOf(ExternalClass("org.example.Lib", 0)),
        )

        assertEquals(
            listOf(DependencyReferenceSite("demo.Skipped", "run", neverLoaded = false)),
            collector.dependency("org.example", "lib").sites,
        )
    }

    @Test
    fun `absentReferences lists each missing class with the sites that reference it`() {
        manifest(
            probes = listOf(methodProbe(1, 0, "demo.Optional", "probe", listOf("org.example.Missing"))),
            externalClasses = listOf(ExternalClass("org.example.Missing", null, absent = true)),
        )

        assertEquals(
            listOf(AbsentReference("org.example.Missing", listOf(DependencyReferenceSite("demo.Optional", "probe", neverLoaded = false)))),
            collector.absentReferences(),
        )
    }

    @Test
    fun `failedToLoadDependencies lists a dependency only a failed class references, with its failed site`() {
        manifest(
            dependencies = listOf(dependency(0, "org.example", "only-failed"), dependency(1, "org.example", "also-hit")),
            probes = listOf(methodProbe(1, 0, "demo.Controller", "get", listOf("org.example.Hit"))),
            externalClasses = listOf(ExternalClass("org.example.Hit", 1)),
            failedClasses = listOf(FailedClass("demo.Legacy", 1L)),
        )
        deltas(
            dependencyDeltas = listOf(DependencyDelta(0, 1L, 1L), DependencyDelta(1, 1L, 1L)),
            probeDeltas = listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L)),
        )
        baseline(
            declaredClasses =
                listOf(
                    DeclaredClass(
                        "demo.Legacy",
                        listOf(DeclaredMethod("apply", "()V", referencedClasses = listOf("org.example.Old", "org.example.Hit"))),
                    ),
                ),
            externalClasses = listOf(ExternalClass("org.example.Old", 0), ExternalClass("org.example.Hit", 1)),
        )

        val failed = collector.failedToLoadDependencies()

        assertEquals(listOf("org.example:only-failed"), failed.map { it.identityKey })
        assertEquals(DependencyUsage.FAILED_TO_LOAD, failed.single().status)
        assertEquals(
            listOf(DependencyReferenceSite("demo.Legacy", "apply", neverLoaded = false, failedToLoad = true)),
            failed.single().sites,
        )
        assertEquals(DependencyUsage.USED, collector.dependency("org.example", "also-hit").status)
        assertEquals(emptyList(), collector.unreachedDependencies())
    }

    @Test
    fun `failedToLoadDependencies throws as its siblings do without references_recorded or before dependencies_listed`() {
        manifest(dependencies = listOf(dependency(0, "com.acme", "lib")), referencesRecorded = false, dependenciesListed = false)

        val unlisted = assertFailsWith<IllegalStateException> { collector.failedToLoadDependencies() }
        assertTrue(unlisted.message!!.contains("dependencies_listed"), unlisted.message)

        manifest(dependencies = listOf(dependency(0, "com.acme", "lib")), referencesRecorded = false)
        val noReferences = assertFailsWith<IllegalStateException> { collector.failedToLoadDependencies() }
        assertTrue(noReferences.message!!.contains("includePackages"), noReferences.message)
    }

    @Test
    fun `a class one instance names as failed and another loaded does not make a dependency failed to load`() {
        manifest(
            dependencies = listOf(dependency(0, "org.example", "lib")),
            externalClasses = listOf(ExternalClass("org.example.Old", 0)),
            failedClasses = listOf(FailedClass("demo.Legacy", 1L)),
        )
        manifest(
            probes = listOf(methodProbe(1, 0, "demo.Legacy", "apply")),
            instanceId = "i-2",
        )
        deltas(listOf(DependencyDelta(0, 1L, 1L)))
        baseline(
            declaredClasses =
                listOf(DeclaredClass("demo.Legacy", listOf(DeclaredMethod("apply", "()V", referencedClasses = listOf("org.example.Old"))))),
            externalClasses = listOf(ExternalClass("org.example.Old", 0)),
        )

        assertEquals(emptyList(), collector.failedToLoadDependencies())
        assertEquals(DependencyUsage.UNREACHED, collector.dependency("org.example", "lib").status)
    }

    @Test
    fun `a site reads never loaded only once no live instance is starting`() {
        manifest(
            dependencies = listOf(dependency(0, "org.example", "lib")),
            probes = listOf(methodProbe(1, 0, "demo.A", "get", listOf("org.example.Hit"))),
            externalClasses = listOf(ExternalClass("org.example.Hit", 0)),
        )
        deltas(
            dependencyDeltas = listOf(DependencyDelta(0, 1L, 1L)),
            probeDeltas = listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L)),
        )
        baseline(
            declaredClasses =
                listOf(DeclaredClass("demo.Legacy", listOf(DeclaredMethod("apply", "()V", referencedClasses = listOf("org.example.Hit"))))),
            externalClasses = listOf(ExternalClass("org.example.Hit", 0)),
        )
        val starting = ResourceAttributes("svc", null, "i-2", null, "run-2")
        exporter.exportManifest(watchedManifest(starting, emptyList(), payloadSequence = 1, starting = true))
        exporter.exportDeltaBatch(DeltaBatch(starting, emptyList(), payloadSequence = 2, starting = true))

        val message = assertFailsWith<IllegalStateException> { collector.dependency("org.example", "lib") }.message.orEmpty()
        assertTrue("i-2" in message && "still starting" in message, message)

        exporter.exportDeltaBatch(DeltaBatch(starting, emptyList(), payloadSequence = 3))
        val status = collector.dependency("org.example", "lib")
        assertEquals(DependencyUsage.USED, status.status)
        assertEquals(
            listOf(
                DependencyReferenceSite("demo.A", "get", neverLoaded = false),
                DependencyReferenceSite("demo.Legacy", "apply", neverLoaded = true),
            ),
            status.sites,
        )
    }

    private fun startingInstance(): ResourceAttributes {
        val starting = ResourceAttributes("svc", null, "i-2", null, "run-2")
        exporter.exportManifest(watchedManifest(starting, emptyList(), dependenciesListed = true, payloadSequence = 1, starting = true))
        exporter.exportDeltaBatch(DeltaBatch(starting, emptyList(), payloadSequence = 2, starting = true))
        return starting
    }

    @Test
    fun `an unloaded dependency with a never-loaded site refuses while a live instance is starting`() {
        manifest(dependencies = listOf(dependency(0, "org.example", "lib")))
        baseline(
            declaredClasses =
                listOf(DeclaredClass("demo.Legacy", listOf(DeclaredMethod("apply", "()V", referencedClasses = listOf("org.example.Old"))))),
            externalClasses = listOf(ExternalClass("org.example.Old", 0)),
        )
        val starting = startingInstance()

        val message = assertFailsWith<IllegalStateException> { collector.unloadedDependencies() }.message.orEmpty()
        assertTrue("i-2" in message && "still starting" in message, message)

        exporter.exportDeltaBatch(DeltaBatch(starting, emptyList(), payloadSequence = 3))
        val unloaded = collector.unloadedDependencies()
        assertEquals(listOf("org.example:lib"), unloaded.map { it.identityKey })
        assertEquals(listOf(DependencyReferenceSite("demo.Legacy", "apply", neverLoaded = true)), unloaded.single().sites)
    }

    @Test
    fun `an absent reference with a never-loaded site refuses while a live instance is starting`() {
        manifest()
        baseline(
            declaredClasses =
                listOf(
                    DeclaredClass(
                        "demo.Optional",
                        listOf(DeclaredMethod("probe", "()V", referencedClasses = listOf("org.example.Missing"))),
                    ),
                ),
            externalClasses = listOf(ExternalClass("org.example.Missing", null, absent = true)),
        )
        val starting = startingInstance()

        val message = assertFailsWith<IllegalStateException> { collector.absentReferences() }.message.orEmpty()
        assertTrue("i-2" in message && "still starting" in message, message)

        exporter.exportDeltaBatch(DeltaBatch(starting, emptyList(), payloadSequence = 3))
        assertEquals(
            listOf(AbsentReference("org.example.Missing", listOf(DependencyReferenceSite("demo.Optional", "probe", neverLoaded = true)))),
            collector.absentReferences(),
        )
    }
}
