package dev.otherlode.testkit

import dev.otherlode.export.DependencyDiscoverySource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DependencyRulesTest {
    private val jackson =
        DependencyView(
            dependencyId = 1,
            identities = listOf(DependencyIdentityView("tools.jackson.core", "jackson-databind", "3.0.2")),
            discoverySource = DependencyDiscoverySource.STARTUP_CLASSPATH,
            classCount = 880,
            location = "BOOT-INF/lib/jackson-databind-3.0.2.jar",
        )
    private val jsonMapper = listOf("tools.jackson.databind.json.JsonMapper")

    private fun instance(
        references: List<HeldReferences> = emptyList(),
        referencesRecorded: Boolean = true,
        baselineComplete: Boolean = true,
        loaded: Long = 378,
        loadedClassNames: Set<String> = emptySet(),
        instanceId: String = "instance-1",
        dependency: DependencyView = jackson,
    ) = InstanceDependencyView(
        instanceId = instanceId,
        referencesRecorded = referencesRecorded,
        baselineComplete = baselineComplete,
        dependencies = listOf(dependency),
        loadedClassesTotal = mapOf(dependency.dependencyId to loaded),
        externalClasses = mapOf("tools.jackson.databind.json.JsonMapper" to ExternalClassView(dependency.dependencyId, absent = false)),
        references = references,
        loadedClassNames = loadedClassNames,
    )

    private fun method(
        className: String,
        methodName: String,
        hits: Long,
        inline: Boolean = false,
        referenced: List<String> = jsonMapper,
    ) = HeldReferences(className, methodName, "()V", ReferenceOrigin.MANIFEST_METHOD, referenced, inline = inline, hits = hits)

    private fun statusOf(vararg instances: InstanceDependencyView): DependencyUsage =
        computeDependencyReport(instances.toList()).findings.single().status

    @Test
    fun `an unhit manifest method of a class any instance skipped has no evidence`() {
        val report =
            computeDependencyReport(
                listOf(instance(references = listOf(method("demo.S", "run", hits = 0)))),
                skippedClassNames = setOf("demo.S"),
            )

        assertEquals(DependencyUsage.WITHOUT_EVIDENCE, report.findings.single().status)
    }

    @Test
    fun `a method of a class one instance skipped is used when another instance hit it`() {
        val report =
            computeDependencyReport(
                listOf(instance(references = listOf(method("demo.S", "run", hits = 3)))),
                skippedClassNames = setOf("demo.S"),
            )

        assertEquals(DependencyUsage.USED, report.findings.single().status)
    }

    @Test
    fun `a startup dependency no instance loaded a class from is unloaded`() {
        assertEquals(DependencyUsage.UNLOADED, statusOf(instance(loaded = 0)))
    }

    @Test
    fun `a jar with no classes, such as native libraries or web assets, is resources only and never unloaded`() {
        val natives =
            jackson.copy(
                identities = listOf(DependencyIdentityView("io.netty", "netty-transport-native-epoll", "4.1")),
                classCount = 0,
            )

        assertEquals(DependencyUsage.RESOURCES_ONLY, statusOf(instance(loaded = 0, dependency = natives)))
    }

    @Test
    fun `a jar counted with no classes that still loaded one, such as a multi-release jar, is judged as usual`() {
        assertEquals(DependencyUsage.UNREFERENCED, statusOf(instance(loaded = 3, dependency = jackson.copy(classCount = 0))))
    }

    @Test
    fun `a jar whose class count no listing knew is judged as usual`() {
        assertEquals(DependencyUsage.UNLOADED, statusOf(instance(loaded = 0, dependency = jackson.copy(classCount = null))))
    }

    @Test
    fun `a startup dependency is not unloaded once any instance loaded a class from it`() {
        val status = statusOf(instance(loaded = 0), instance(loaded = 4, instanceId = "instance-2"))

        assertEquals(DependencyUsage.UNREFERENCED, status)
    }

    @Test
    fun `a loaded dependency nothing references is unreferenced when every recording instance has a complete baseline`() {
        assertEquals(DependencyUsage.UNREFERENCED, statusOf(instance()))
    }

    @Test
    fun `a dependency referenced only from a never-hit method is unreached, and the method is listed`() {
        val report =
            computeDependencyReport(
                listOf(
                    instance(
                        references = listOf(method("demo.OrderController", "legacy", hits = 0)),
                        loadedClassNames = setOf("demo.OrderController"),
                    ),
                ),
            )

        val finding = report.findings.single()
        assertEquals(DependencyUsage.UNREACHED, finding.status)
        assertEquals(listOf(DependencyReferenceSite("demo.OrderController", "legacy", neverLoaded = false)), finding.sites)
    }

    @Test
    fun `a dependency referenced only from a never-loaded class's baseline declaration is unreached`() {
        val baselineReference =
            HeldReferences("demo.LegacyPricing", "apply", "(D)D", ReferenceOrigin.BASELINE, jsonMapper)
        val report = computeDependencyReport(listOf(instance(references = listOf(baselineReference))))

        val finding = report.findings.single()
        assertEquals(DependencyUsage.UNREACHED, finding.status)
        assertEquals(listOf(DependencyReferenceSite("demo.LegacyPricing", "apply", neverLoaded = true)), finding.sites)
    }

    @Test
    fun `an inline method's own references never count, however often it ran`() {
        val references =
            listOf(
                method("demo.Json", "encode", hits = 50, inline = true),
                method("demo.OrderController", "legacy", hits = 0),
            )

        assertEquals(DependencyUsage.UNREACHED, statusOf(instance(references = references)))
        assertEquals(
            DependencyUsage.UNREFERENCED,
            statusOf(instance(references = listOf(method("demo.Json", "encode", hits = 50, inline = true)))),
        )
    }

    @Test
    fun `a dependency referenced from a hit method is used`() {
        assertEquals(DependencyUsage.USED, statusOf(instance(references = listOf(method("demo.OrderController", "get", hits = 3)))))
    }

    @Test
    fun `a dependency referenced at class level by a loaded class is used`() {
        val classLevel = HeldReferences("demo.Config", null, null, ReferenceOrigin.MANIFEST_CLASS, jsonMapper)

        assertEquals(DependencyUsage.USED, statusOf(instance(references = listOf(classLevel), loadedClassNames = setOf("demo.Config"))))
    }

    @Test
    fun `without a complete baseline from every recording instance, no reference and a dead reference both read as no live reference`() {
        val dead = listOf(method("demo.OrderController", "legacy", hits = 0))

        assertEquals(DependencyUsage.NO_LIVE_REFERENCE, statusOf(instance(baselineComplete = false)))
        assertEquals(DependencyUsage.NO_LIVE_REFERENCE, statusOf(instance(references = dead, baselineComplete = false)))
        assertEquals(
            DependencyUsage.NO_LIVE_REFERENCE,
            statusOf(instance(references = dead), instance(baselineComplete = false, instanceId = "instance-2")),
        )
        assertEquals(
            DependencyUsage.USED,
            statusOf(instance(references = listOf(method("demo.OrderController", "get", hits = 1)), baselineComplete = false)),
        )
    }

    @Test
    fun `with no instance recording references a loaded dependency reads as loaded and levels 2 and 3 are unavailable`() {
        val report = computeDependencyReport(listOf(instance(referencesRecorded = false)))

        assertTrue(report.referencesUnavailable)
        assertEquals(DependencyUsage.LOADED, report.findings.single().status)
        assertEquals(DependencyUsage.UNLOADED, statusOf(instance(referencesRecorded = false, loaded = 0)))
    }

    @Test
    fun `an instance that records nothing does not decide the baseline split`() {
        val status = statusOf(instance(), instance(referencesRecorded = false, baselineComplete = false, instanceId = "instance-2"))

        assertEquals(DependencyUsage.UNREFERENCED, status)
    }

    @Test
    fun `a reference sent by an instance that records nothing never counts, even from a hit method`() {
        val notRecording =
            instance(
                references = listOf(method("org.thirdparty.Codec", "encode", hits = 9)),
                referencesRecorded = false,
                instanceId = "instance-2",
            )

        assertEquals(DependencyUsage.UNREFERENCED, statusOf(instance(), notRecording))
    }

    @Test
    fun `a recording instance that does not list the dependency does not decide its baseline split`() {
        val noDependencies = InstanceDependencyView("instance-2", referencesRecorded = true, baselineComplete = false)

        assertEquals(DependencyUsage.UNREFERENCED, statusOf(instance(), noDependencies))
    }

    @Test
    fun `a dependency only non-recording instances list reads as loaded, even beside an instance that records`() {
        val recordsButListsNothing = InstanceDependencyView("instance-2", referencesRecorded = true, baselineComplete = true)
        val report = computeDependencyReport(listOf(instance(referencesRecorded = false), recordsButListsNothing))

        assertFalse(report.referencesUnavailable)
        assertEquals(DependencyUsage.LOADED, report.findings.single().status)
    }

    @Test
    fun `a dependency discovered by load is never unloaded, even before its first loaded-class total arrives`() {
        val discoveredByLoad = jackson.copy(discoverySource = DependencyDiscoverySource.LOAD)

        assertEquals(DependencyUsage.UNREFERENCED, statusOf(instance(loaded = 0, dependency = discoveredByLoad)))
    }

    @Test
    fun `a dependency one instance listed at startup and another discovered by load is unloaded while no class from it loaded`() {
        val discoveredByLoad = jackson.copy(dependencyId = 7, discoverySource = DependencyDiscoverySource.LOAD)

        assertEquals(
            DependencyUsage.UNLOADED,
            statusOf(instance(loaded = 0), instance(loaded = 0, instanceId = "instance-2", dependency = discoveredByLoad)),
        )
    }

    @Test
    fun `a shaded jar merges across instances whatever order each listed its identities in`() {
        val guava = DependencyIdentityView("com.google.guava", "guava", "33.0")
        val fat = DependencyIdentityView("com.acme", "fat", "1.0")
        val report =
            computeDependencyReport(
                listOf(
                    instance(dependency = jackson.copy(identities = listOf(guava, fat))),
                    instance(instanceId = "instance-2", dependency = jackson.copy(identities = listOf(fat, guava))),
                ),
            )

        assertEquals(listOf("com.acme:fat,com.google.guava:guava"), report.findings.map { it.identityKey })
    }

    @Test
    fun `a class-level reference held by a class that never loaded is not live`() {
        val classLevel = HeldReferences("demo.Config", null, null, ReferenceOrigin.MANIFEST_CLASS, jsonMapper)

        assertEquals(DependencyUsage.UNREACHED, statusOf(instance(references = listOf(classLevel))))
    }

    @Test
    fun `a referenced class with no mapping on its instance counts for no dependency`() {
        val view =
            instance(references = listOf(method("demo.OrderController", "get", hits = 3)))
                .copy(externalClasses = emptyMap())

        assertEquals(DependencyUsage.UNREFERENCED, statusOf(view))
    }

    @Test
    fun `two instances merge by identity, a hit on either makes the reference live, and both versions are shown`() {
        val other =
            jackson.copy(dependencyId = 9, identities = listOf(DependencyIdentityView("tools.jackson.core", "jackson-databind", "3.0.3")))
        val report =
            computeDependencyReport(
                listOf(
                    instance(references = listOf(method("demo.OrderController", "get", hits = 0)), loaded = 300),
                    instance(
                        references = listOf(method("demo.OrderController", "get", hits = 2)),
                        loaded = 378,
                        instanceId = "instance-2",
                        dependency = other,
                    ),
                ),
            )

        val finding = report.findings.single()
        assertEquals(DependencyUsage.USED, finding.status)
        assertEquals(mapOf(("tools.jackson.core" to "jackson-databind") to setOf("3.0.2", "3.0.3")), finding.versionsByIdentity)
        assertEquals(listOf("tools.jackson.core" to "jackson-databind"), finding.identities)
        assertEquals(378L, finding.loadedClassesTotal)
    }

    @Test
    fun `a hit on another instance makes a never-hit method's reference live even when that instance sent no reference`() {
        val status =
            statusOf(
                instance(references = listOf(method("demo.OrderController", "get", hits = 0))),
                instance(
                    references = listOf(method("demo.OrderController", "get", hits = 5, referenced = emptyList())),
                    instanceId = "instance-2",
                ),
            )

        assertEquals(DependencyUsage.USED, status)
    }

    @Test
    fun `a hit on an instance that records nothing still makes a recording instance's reference live`() {
        val status =
            statusOf(
                instance(references = listOf(method("demo.OrderController", "get", hits = 0))),
                instance(
                    references = listOf(method("demo.OrderController", "get", hits = 5, referenced = emptyList())),
                    referencesRecorded = false,
                    instanceId = "instance-2",
                ),
            )

        assertEquals(DependencyUsage.USED, status)
    }

    @Test
    fun `a reference to a class mapped to another dependency does not count for this one`() {
        val view =
            instance(references = listOf(method("demo.OrderController", "get", hits = 3, referenced = listOf("org.example.Other"))))
                .let { it.copy(externalClasses = it.externalClasses + ("org.example.Other" to ExternalClassView(2, absent = false))) }

        assertEquals(DependencyUsage.UNREFERENCED, statusOf(view))
    }

    @Test
    fun `an absent referenced class is listed with the sites that reference it`() {
        val view =
            instance(references = listOf(method("demo.OrderController", "optional", hits = 0, referenced = listOf("org.example.Missing"))))
                .let { it.copy(externalClasses = it.externalClasses + ("org.example.Missing" to ExternalClassView(null, absent = true))) }
        val report = computeDependencyReport(listOf(view))

        assertEquals(
            listOf(
                AbsentReference(
                    "org.example.Missing",
                    listOf(DependencyReferenceSite("demo.OrderController", "optional", neverLoaded = false)),
                ),
            ),
            report.absentReferences,
        )
        assertEquals(DependencyUsage.UNREFERENCED, report.findings.single().status)
    }

    @Test
    fun `findings sort by status, then by identity, and an unreached finding lists its site`() {
        fun dependency(
            id: Int,
            artifact: String,
        ) = DependencyView(
            id,
            listOf(DependencyIdentityView("org.example", artifact, "1.0")),
            DependencyDiscoverySource.STARTUP_CLASSPATH,
            10,
            "$artifact.jar",
        )

        val view =
            InstanceDependencyView(
                instanceId = "instance-1",
                referencesRecorded = true,
                baselineComplete = true,
                dependencies = listOf(dependency(1, "zeta"), dependency(2, "alpha"), dependency(3, "beta"), dependency(4, "gamma")),
                loadedClassesTotal = mapOf(1 to 3L, 2 to 0L, 3 to 1L, 4 to 2L),
                externalClasses = mapOf("org.example.Z" to ExternalClassView(1, false), "org.example.G" to ExternalClassView(4, false)),
                references =
                    listOf(
                        method("demo.A", "a", hits = 1, referenced = listOf("org.example.Z")),
                        method("demo.B", "b", hits = 0, referenced = listOf("org.example.G")),
                    ),
                loadedClassNames = setOf("demo.A", "demo.B"),
            )
        val report = computeDependencyReport(listOf(view))

        assertEquals(
            listOf("org.example:alpha", "org.example:beta", "org.example:gamma", "org.example:zeta"),
            report.findings.map { it.identityKey },
        )
        assertEquals(
            listOf(DependencyUsage.UNLOADED, DependencyUsage.UNREFERENCED, DependencyUsage.UNREACHED, DependencyUsage.USED),
            report.findings.map { it.status },
        )
        assertEquals(
            listOf(DependencyReferenceSite("demo.B", "b", neverLoaded = false)),
            report.findings.single { it.identityKey == "org.example:gamma" }.sites,
        )
        assertFalse(report.referencesUnavailable)
    }

    private fun statusOf(
        instances: List<InstanceDependencyView>,
        failedClassNames: Set<String>,
    ): DependencyUsage = computeDependencyReport(instances, failedClassNames).findings.single().status

    private val failedLegacy = setOf("demo.Legacy")

    private fun baselineSite(
        className: String,
        methodName: String? = null,
    ) = HeldReferences(className, methodName, methodName?.let { "()V" }, ReferenceOrigin.BASELINE, jsonMapper)

    @Test
    fun `a dependency referenced only from a baseline site in a failed class is failed to load, and the site is marked`() {
        val report =
            computeDependencyReport(
                listOf(instance(references = listOf(baselineSite("demo.Legacy", "apply")))),
                failedClassNames = failedLegacy,
            )

        val finding = report.findings.single()
        assertEquals(DependencyUsage.FAILED_TO_LOAD, finding.status)
        assertEquals(listOf(DependencyReferenceSite("demo.Legacy", "apply", neverLoaded = false, failedToLoad = true)), finding.sites)
        assertEquals("demo.Legacy#apply (failed to load)", finding.sites.single().toString())
    }

    @Test
    fun `a failed class's class-level baseline reference also makes a dependency failed to load`() {
        val status = statusOf(listOf(instance(references = listOf(baselineSite("demo.Legacy")))), failedLegacy)

        assertEquals(DependencyUsage.FAILED_TO_LOAD, status)
    }

    @Test
    fun `a dependency with a failed site and a never-hit method site is failed to load, not unreached`() {
        val references = listOf(baselineSite("demo.Legacy", "apply"), method("demo.OrderController", "legacy", hits = 0))
        val report =
            computeDependencyReport(
                listOf(instance(references = references, loadedClassNames = setOf("demo.OrderController"))),
                failedClassNames = failedLegacy,
            )

        val finding = report.findings.single()
        assertEquals(DependencyUsage.FAILED_TO_LOAD, finding.status)
        assertEquals(2, finding.sites.size)
    }

    @Test
    fun `a live reference elsewhere still gives used beside a failed site`() {
        val references = listOf(baselineSite("demo.Legacy", "apply"), method("demo.OrderController", "get", hits = 3))

        assertEquals(DependencyUsage.USED, statusOf(listOf(instance(references = references)), failedLegacy))
    }

    @Test
    fun `a class one instance names as failed and another loaded is not failed, and its site is not never loaded`() {
        val references = listOf(baselineSite("demo.Legacy", "apply"))
        val report =
            computeDependencyReport(
                listOf(
                    instance(references = references),
                    instance(instanceId = "instance-2", loadedClassNames = setOf("demo.Legacy")),
                ),
                failedClassNames = failedLegacy,
            )

        val finding = report.findings.single()
        assertEquals(DependencyUsage.UNREACHED, finding.status)
        assertEquals(listOf(DependencyReferenceSite("demo.Legacy", "apply", neverLoaded = false)), finding.sites)
    }

    @Test
    fun `an unloaded dependency stays unloaded and a resources-only one stays resources only beside a failed site`() {
        val references = listOf(baselineSite("demo.Legacy", "apply"))
        val natives = jackson.copy(classCount = 0)

        assertEquals(DependencyUsage.UNLOADED, statusOf(listOf(instance(references = references, loaded = 0)), failedLegacy))
        assertEquals(
            DependencyUsage.RESOURCES_ONLY,
            statusOf(listOf(instance(references = references, loaded = 0, dependency = natives)), failedLegacy),
        )
    }

    @Test
    fun `with no instance recording references a failed class changes nothing`() {
        val status =
            statusOf(listOf(instance(references = listOf(baselineSite("demo.Legacy", "apply")), referencesRecorded = false)), failedLegacy)

        assertEquals(DependencyUsage.LOADED, status)
    }

    private fun twoInstancesKnowingAnUnhitMethod() =
        listOf(
            instance(references = listOf(method("demo.Init", "run", hits = 0))),
            instance(instanceId = "instance-2", references = listOf(method("demo.Init", "run", hits = 0))),
        )

    @Test
    fun `an unhit method has no evidence only when every instance that knows it has a gap in its class`() {
        val instances = twoInstancesKnowingAnUnhitMethod()

        fun status(gaps: Map<String, Set<String>>) = computeDependencyReport(instances, initializerGaps = gaps).findings.single().status

        assertEquals(DependencyUsage.UNREACHED, status(emptyMap()))
        assertEquals(DependencyUsage.UNREACHED, status(mapOf("instance-1" to setOf("demo.Init"))))
        assertEquals(
            DependencyUsage.WITHOUT_EVIDENCE,
            status(mapOf("instance-1" to setOf("demo.Init"), "instance-2" to setOf("demo.Init"))),
        )
    }

    @Test
    fun `a baseline method of a class with a gap in every instance that knows the method has no evidence`() {
        val gaps = mapOf("instance-1" to setOf("demo.Init"))
        val known = method("demo.Init", "run", hits = 0)

        fun statusWith(declaredMethod: String) =
            computeDependencyReport(
                listOf(
                    instance(
                        references =
                            listOf(
                                known,
                                HeldReferences("demo.Init", declaredMethod, "()V", ReferenceOrigin.BASELINE, jsonMapper),
                            ),
                    ),
                ),
                initializerGaps = gaps,
            ).findings.single().status

        assertEquals(DependencyUsage.WITHOUT_EVIDENCE, statusWith("run"))
    }

    @Test
    fun `a baseline method no instance has a probe for is unreached whatever the gaps say`() {
        val declared = HeldReferences("demo.Init", "run", "()V", ReferenceOrigin.BASELINE, jsonMapper)

        val report =
            computeDependencyReport(
                listOf(instance(references = listOf(declared))),
                initializerGaps = mapOf("instance-1" to setOf("demo.Init")),
            )

        assertEquals(DependencyUsage.UNREACHED, report.findings.single().status)
    }
}
