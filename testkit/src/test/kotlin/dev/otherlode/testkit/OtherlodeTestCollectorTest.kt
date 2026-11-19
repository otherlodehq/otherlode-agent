package dev.otherlode.testkit

import dev.otherlode.export.BranchOutcome
import dev.otherlode.export.BranchRole
import dev.otherlode.export.BranchSite
import dev.otherlode.export.CallEdge
import dev.otherlode.export.CallEdgeKind
import dev.otherlode.export.ClassFailedToInitialize
import dev.otherlode.export.ClassListing
import dev.otherlode.export.ClassLocation
import dev.otherlode.export.ConditionPart
import dev.otherlode.export.ConditionPartKind
import dev.otherlode.export.DeclaredClass
import dev.otherlode.export.DeclaredMethod
import dev.otherlode.export.DeltaBatch
import dev.otherlode.export.DisabledEndpointModule
import dev.otherlode.export.DisabledEndpointModuleKind
import dev.otherlode.export.EndpointDelta
import dev.otherlode.export.EndpointDiscoverySource
import dev.otherlode.export.EndpointLocation
import dev.otherlode.export.EndpointTemplateKind
import dev.otherlode.export.FailedClass
import dev.otherlode.export.GeneratedBy
import dev.otherlode.export.HttpExporter
import dev.otherlode.export.IncludeRules
import dev.otherlode.export.InitializationFailure
import dev.otherlode.export.KotlinKind
import dev.otherlode.export.LineRange
import dev.otherlode.export.OutsideCaller
import dev.otherlode.export.OutsideCallerKind
import dev.otherlode.export.ProbeDelta
import dev.otherlode.export.ProbeKind
import dev.otherlode.export.ProbeLocation
import dev.otherlode.export.ProtoPayloadCodec
import dev.otherlode.export.ResourceAttributes
import dev.otherlode.export.RoutineKind
import dev.otherlode.export.SkippedClass
import dev.otherlode.export.StaticBaseline
import dev.otherlode.export.UnprobedClass
import dev.otherlode.export.UnreadShape
import dev.otherlode.export.UnreadableClass
import dev.otherlode.export.UnreportedClass
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.otherlode.testkit.OutsideCaller as RefOutsideCaller
import dev.otherlode.testkit.OutsideCallerKind as RefOutsideCallerKind
import dev.otherlode.testkit.ProbeKind as RefProbeKind
import dev.otherlode.testkit.RoutineKind as RefRoutineKind
import dev.otherlode.testkit.UnreadShape as RefUnreadShape

class OtherlodeTestCollectorTest {
    private var collector: OtherlodeTestCollector? = null

    @AfterTest
    fun tearDown() {
        collector?.close()
    }

    private fun startCollector(): OtherlodeTestCollector {
        val started = OtherlodeTestCollector.start()
        collector = started
        return started
    }

    private fun exporterFor(target: OtherlodeTestCollector) = HttpExporter(target.exportUrl)

    private fun methodProbe(
        classId: Int,
        probeIndex: Int,
        className: String,
        methodName: String,
        methodDescriptor: String,
        line: Int,
        calls: List<CallEdge> = emptyList(),
        branchSites: List<BranchSite> = emptyList(),
        static: Boolean = false,
        generatedBy: GeneratedBy = GeneratedBy.NONE,
        lambdaBody: Boolean = false,
        outsideCaller: OutsideCaller? = null,
    ) = ProbeLocation(
        classId,
        probeIndex,
        ProbeKind.METHOD,
        className,
        methodName,
        methodDescriptor,
        line,
        null,
        calls = calls,
        branchSites = branchSites,
        static = static,
        generatedBy = generatedBy,
        lambdaBody = lambdaBody,
        outsideCaller = outsideCaller,
    )

    private fun branchProbe(
        classId: Int,
        probeIndex: Int,
        className: String,
        methodName: String,
        methodDescriptor: String,
        line: Int,
        branchIndex: Int,
        siteIndex: Int,
    ) = ProbeLocation(
        classId,
        probeIndex,
        ProbeKind.BRANCH,
        className,
        methodName,
        methodDescriptor,
        line,
        branchIndex,
        siteIndex = siteIndex,
    )

    private fun ifSite(
        siteIndex: Int,
        line: Int,
        takenIndex: Int,
        fallThroughIndex: Int,
        guard: Int? = null,
        condition: String = "c",
    ) = BranchSite(
        siteIndex = siteIndex,
        siteKey = null,
        line = line,
        outcomes =
            listOf(
                BranchOutcome(takenIndex, BranchRole.TAKEN),
                BranchOutcome(fallThroughIndex, BranchRole.FALL_THROUGH, guardedLines = listOf(LineRange("App.kt", line + 1, line + 1))),
            ),
        guard = guard,
        condition = listOf(ConditionPart(ConditionPartKind.CODE, condition)),
    )

    private fun omissionProbe(
        classId: Int,
        probeIndex: Int,
        className: String,
        methodName: String,
        methodDescriptor: String,
        line: Int,
        parameterIndex: Int,
        parameterName: String,
        overridable: Boolean = false,
        targetClassName: String? = null,
    ) = ProbeLocation(
        classId = classId,
        probeIndex = probeIndex,
        kind = ProbeKind.OPTIONAL_ARGUMENT,
        className = className,
        methodName = methodName,
        methodDescriptor = methodDescriptor,
        line = line,
        branchIndex = null,
        parameterIndex = parameterIndex,
        parameterName = parameterName,
        overridable = overridable,
        targetClassName = targetClassName,
    )

    private fun endpoint(
        endpointId: Int,
        verb: String,
        routeTemplate: String,
        handlerClass: String? = null,
        handlerMethod: String? = null,
        templateKind: EndpointTemplateKind = EndpointTemplateKind.PATH,
        framework: String = "jdk-httpserver",
        source: EndpointDiscoverySource = EndpointDiscoverySource.REGISTRATION,
    ) = EndpointLocation(
        endpointId = endpointId,
        verb = verb,
        routeTemplate = routeTemplate,
        verbatimTemplate = routeTemplate,
        framework = framework,
        discoverySource = source,
        handlerClass = handlerClass,
        handlerMethod = handlerMethod,
        handlerDescriptor = if (handlerMethod != null) "()V" else null,
        templateKind = templateKind,
    )

    @Test
    fun `wasHit is true once a manifest and a hit-bearing delta both arrive, false with the manifest alone`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val manifest =
            watchedManifest(
                resource = ResourceAttributes("svc", "1.0", "i-1", null, "run-1"),
                probes = listOf(methodProbe(1, 0, "com.acme.Foo", "bar", "()V", 10)),
            )

        exporter.exportManifest(manifest)
        assertFalse(target.wasHit("com.acme.Foo", "bar"))

        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", "1.0", "i-1", null, "run-1"),
                listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 1L)),
            ),
        )
        assertTrue(target.wasHit("com.acme.Foo", "bar"))
    }

    @Test
    fun `hitCount sums overloads by default, isolates one when a descriptor is given, and max-merges a repeated batch`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val manifest =
            watchedManifest(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(1, 0, "com.acme.Foo", "bar", "()V", 1),
                        methodProbe(1, 1, "com.acme.Foo", "bar", "(I)V", 2),
                    ),
            )
        exporter.exportManifest(manifest)
        val batch =
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 3L),
                    ProbeDelta(1, 1, ProbeKind.METHOD, 1L, 4L),
                ),
            )

        exporter.exportDeltaBatch(batch)
        assertEquals(7L, target.hitCount("com.acme.Foo", "bar"))
        assertEquals(3L, target.hitCount("com.acme.Foo", "bar", "()V"))

        exporter.exportDeltaBatch(batch)
        assertEquals(7L, target.hitCount("com.acme.Foo", "bar"))
    }

    @Test
    fun `two instances reusing the same class_id for different classes are never confused`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(methodProbe(1, 0, "com.acme.A", "m", "()V", 1))),
        )
        exporter.exportManifest(
            watchedManifest(ResourceAttributes("svc", null, "i-2", null, "run-1"), listOf(methodProbe(1, 0, "com.acme.B", "m", "()V", 1))),
        )

        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L))),
        )

        assertTrue(target.wasHit("com.acme.A", "m"))
        assertFalse(target.wasHit("com.acme.B", "m"))
    }

    @Test
    fun `endedCleanly is true only once a final-flush batch arrives, and only for that instance`() {
        val target = startCollector()
        val exporter = exporterFor(target)

        assertFalse(target.endedCleanly("i-1"))
        assertTrue(target.instancesEndedCleanly().isEmpty())

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-2", null, "run-1"), emptyList()))
        assertFalse(target.endedCleanly("i-1"), "a different instance's batch must not mark this one")

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList(), finalFlush = true))

        assertTrue(target.endedCleanly("i-1"))
        assertEquals(setOf("i-1"), target.instancesEndedCleanly())
        assertFalse(target.endedCleanly("i-2"), "i-2 never sent a final flush")
    }

    @Test
    fun `awaitNextFlush returns once a delta batch is sent after the call, and times out if none arrives`() {
        val target = startCollector()
        val exporter = exporterFor(target)

        thread(isDaemon = true) {
            Thread.sleep(50)
            exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        }
        target.awaitNextFlush(Duration.ofSeconds(2))

        assertFailsWith<TimeoutException> {
            target.awaitNextFlush(Duration.ofMillis(150))
        }
    }

    private fun sendFlushBatch(
        target: OtherlodeTestCollector,
        instanceId: String,
        payloadSequence: Long,
        flushComplete: Boolean,
        finalFlush: Boolean = false,
    ) {
        exporterFor(target).exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, instanceId, null, "run-1"),
                emptyList(),
                finalFlush = finalFlush,
                payloadSequence = payloadSequence,
                flushComplete = flushComplete,
            ),
        )
    }

    private fun sendLater(block: () -> Unit) =
        thread(isDaemon = true) {
            Thread.sleep(50)
            block()
        }

    @Test
    fun `awaitNextFlush returns on a batch it has already seen, since any accepted delta batch counts`() {
        val target = startCollector()
        sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true)

        sendLater { sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true) }

        target.awaitNextFlush(Duration.ofSeconds(2))
    }

    @Test
    fun `awaitSettled returns once an instance sends two complete flushes after the call, and times out with only one`() {
        val target = startCollector()

        sendLater {
            sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true)
            sendFlushBatch(target, "i-1", payloadSequence = 2, flushComplete = true)
        }
        target.awaitSettled(Duration.ofSeconds(2))

        sendLater { sendFlushBatch(target, "i-1", payloadSequence = 3, flushComplete = true) }
        assertFailsWith<TimeoutException> {
            target.awaitSettled(Duration.ofMillis(300))
        }
    }

    @Test
    fun `awaitSettled does not return while a flush that read its counts before the action is still sending`() {
        val target = startCollector()
        val secondFlushSent = AtomicBoolean(false)

        sendLater {
            sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = false)
            sendFlushBatch(target, "i-1", payloadSequence = 2, flushComplete = false)
            sendFlushBatch(target, "i-1", payloadSequence = 3, flushComplete = true)
            Thread.sleep(400)
            secondFlushSent.set(true)
            sendFlushBatch(target, "i-1", payloadSequence = 4, flushComplete = true)
        }
        target.awaitSettled(Duration.ofSeconds(5))

        assertTrue(secondFlushSent.get(), "the wait returned on the first flush's batches alone")
    }

    @Test
    fun `awaitSettled never settles an instance on batches without flushComplete`() {
        val target = startCollector()

        sendLater {
            for (sequence in 1L..6L) sendFlushBatch(target, "i-1", payloadSequence = sequence, flushComplete = false)
        }
        val failure = assertFailsWith<TimeoutException> { target.awaitSettled(Duration.ofSeconds(2)) }

        assertTrue("i-1" in failure.message.orEmpty(), failure.message)
        assertTrue("0 of 2" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun `awaitSettled counts a retried batch once, by instance and payload sequence`() {
        val target = startCollector()

        sendLater {
            sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true)
            sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true)
        }
        val failure = assertFailsWith<TimeoutException> { target.awaitSettled(Duration.ofSeconds(2)) }

        assertTrue("i-1" in failure.message.orEmpty(), failure.message)
        assertTrue("1 of 2" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun `awaitSettled does not count a retry after the call of a batch delivered before it`() {
        val target = startCollector()
        sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true)

        sendLater {
            sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true)
            sendFlushBatch(target, "i-1", payloadSequence = 2, flushComplete = true)
        }
        val failure = assertFailsWith<TimeoutException> { target.awaitSettled(Duration.ofSeconds(2)) }

        assertTrue("1 of 2" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun `awaitSettled counts every arrival of a batch with payload sequence 0`() {
        val target = startCollector()

        sendLater {
            sendFlushBatch(target, "i-1", payloadSequence = 0, flushComplete = true)
            sendFlushBatch(target, "i-1", payloadSequence = 0, flushComplete = true)
        }

        target.awaitSettled(Duration.ofSeconds(2))
    }

    @Test
    fun `awaitSettled waits for every instance and names the one that has not settled`() {
        val target = startCollector()

        sendLater {
            sendFlushBatch(target, "i-2", payloadSequence = 1, flushComplete = false)
            sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true)
            sendFlushBatch(target, "i-1", payloadSequence = 2, flushComplete = true)
        }
        val failure = assertFailsWith<TimeoutException> { target.awaitSettled(Duration.ofSeconds(2)) }

        val message = failure.message.orEmpty()
        assertTrue("i-2" in message && "0 of 2" in message, message)
        assertFalse("i-1" in message, message)
    }

    @Test
    fun `awaitSettled needs two complete flushes from an instance first heard from after the call began`() {
        val target = startCollector()
        val secondFlushSent = AtomicBoolean(false)

        sendLater {
            sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true)
            sendFlushBatch(target, "i-2", payloadSequence = 1, flushComplete = true)
            sendFlushBatch(target, "i-1", payloadSequence = 2, flushComplete = true)
            Thread.sleep(300)
            secondFlushSent.set(true)
            sendFlushBatch(target, "i-2", payloadSequence = 2, flushComplete = true)
        }
        target.awaitSettled(Duration.ofSeconds(5))

        assertTrue(secondFlushSent.get(), "the wait returned on one flush from an instance first heard from after the call")
    }

    @Test
    fun `awaitSettled counts an instance that ended with a complete final flush as settled`() {
        val target = startCollector()

        sendLater { sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true, finalFlush = true) }
        target.awaitSettled(Duration.ofSeconds(2))

        target.awaitSettled(Duration.ofSeconds(2))
    }

    @Test
    fun `awaitSettled times out for an instance whose final flush was not complete, and says why`() {
        val target = startCollector()
        sendFlushBatch(target, "i-1", payloadSequence = 1, flushComplete = true)
        sendFlushBatch(target, "i-1", payloadSequence = 2, flushComplete = false, finalFlush = true)

        sendLater {
            sendFlushBatch(target, "i-1", payloadSequence = 3, flushComplete = true)
            sendFlushBatch(target, "i-1", payloadSequence = 4, flushComplete = true)
        }
        val failure = assertFailsWith<TimeoutException> { target.awaitSettled(Duration.ofSeconds(2)) }

        val message = failure.message.orEmpty()
        assertTrue("i-1" in message && "final flush that was not complete" in message, message)
    }

    @Test
    fun `awaitSettled times out and says so when no instance was heard from`() {
        val target = startCollector()

        val failure = assertFailsWith<TimeoutException> { target.awaitSettled(Duration.ofMillis(150)) }

        assertTrue("no instance was heard from" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun `start runs the HTTP dispatcher as a daemon thread so it cannot pin the JVM`() {
        startCollector()

        val dispatcherThreads = Thread.getAllStackTraces().keys.filter { it.name == "HTTP-Dispatcher" }

        assertTrue(dispatcherThreads.isNotEmpty(), "expected an HTTP-Dispatcher thread to exist after start()")
        assertTrue(dispatcherThreads.all { it.isDaemon }, "every HTTP-Dispatcher thread must be a daemon thread")
    }

    @Test
    fun `awaitProbe returns once a manifest mentions the class and method, and times out if it never does`() {
        val target = startCollector()
        val exporter = exporterFor(target)

        thread(isDaemon = true) {
            Thread.sleep(50)
            exporter.exportManifest(
                watchedManifest(
                    ResourceAttributes("svc", null, "i-1", null, "run-1"),
                    listOf(methodProbe(1, 0, "com.acme.Foo", "bar", "()V", 1)),
                ),
            )
        }
        target.awaitProbe("com.acme.Foo", "bar", Duration.ofSeconds(2))

        assertFailsWith<TimeoutException> {
            target.awaitProbe("com.acme.Other", "baz", Duration.ofMillis(150))
        }
    }

    @Test
    fun `an unknown probe reports it was matched but could not be instrumented`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                skippedClasses = listOf(SkippedClass("com.acme.Skipped", "cannot add @JvmName on class", 1L)),
            ),
        )

        val failure = assertFailsWith<UnknownProbeException> { target.wasHit("com.acme.Skipped", "m") }
        assertTrue(failure.message!!.contains("could not be instrumented"), failure.message)
    }

    @Test
    fun `an unknown probe on a class the sweep found loaded says no transformer saw it`() {
        val target = startCollector()
        exporterFor(target).exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                unreportedClasses = listOf(UnreportedClass("com.acme.Unseen", 1L)),
            ),
        )

        val failure = assertFailsWith<UnknownProbeException> { target.wasHit("com.acme.Unseen", "m") }
        assertTrue(failure.message!!.contains("no transformer"), failure.message)
        val omission = assertFailsWith<UnknownProbeException> { target.omissionCount("com.acme.Unseen", "m", parameterIndex = 0) }
        assertTrue(omission.message!!.contains("no transformer"), omission.message)
    }

    @Test
    fun `an unknown probe reports it was declared by the static baseline but never loaded`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses = listOf(DeclaredClass("com.acme.Dead", listOf(DeclaredMethod("m", "()V")))),
                scannedAt = 1000L,
                chunkIndex = 0,
                chunkCount = 1,
            ),
        )

        val failure = assertFailsWith<UnknownProbeException> { target.wasHit("com.acme.Dead", "m") }
        assertTrue(failure.message!!.contains("never loaded"), failure.message)
    }

    @Test
    fun `kotlinKind reads a loaded class's kind from its manifest record and a never-loaded one's from a complete baseline`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(methodProbe(1, 0, "com.acme.TextKt", "greet", "()V", 1)),
                classLocations =
                    listOf(ClassLocation(1, "java.lang.Object", emptyList(), sourceFile = "Text.kt", kotlinKind = KotlinKind.FILE_FACADE)),
            ),
        )
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            "com.acme.Text__PartKt",
                            listOf(DeclaredMethod("f", "()V")),
                            kotlinKind = KotlinKind.MULTIFILE_CLASS_PART,
                        ),
                        DeclaredClass("com.acme.JavaThing", listOf(DeclaredMethod("g", "()V"))),
                    ),
                scannedAt = 1000L,
                chunkIndex = 0,
                chunkCount = 1,
            ),
        )

        assertEquals(KotlinKind.FILE_FACADE, target.kotlinKind("com.acme.TextKt"))
        assertEquals(KotlinKind.MULTIFILE_CLASS_PART, target.kotlinKind("com.acme.Text__PartKt"))
        assertEquals(KotlinKind.NONE, target.kotlinKind("com.acme.JavaThing"))
        assertEquals(null, target.kotlinKind("com.acme.Nowhere"))
    }

    @Test
    fun `an unknown probe reports the class is instrumented but has no probe for that method`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(methodProbe(1, 0, "com.acme.Has", "real", "()V", 1)),
            ),
        )

        val failure = assertFailsWith<UnknownProbeException> { target.wasHit("com.acme.Has", "missing") }
        assertTrue(failure.message!!.contains("no probe for method"), failure.message)
    }

    @Test
    fun `an unknown probe reports it was never mentioned anywhere as a last resort`() {
        val target = startCollector()

        val failure = assertFailsWith<UnknownProbeException> { target.wasHit("com.acme.Nowhere", "m") }
        assertTrue(failure.message!!.contains("never mentioned"), failure.message)
    }

    @Test
    fun `neverHit lists unhit method and branch probes, sorted, and omits hit ones`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(1, 0, "com.acme.Foo", "a", "()V", 1),
                    methodProbe(1, 1, "com.acme.Foo", "b", "()V", 2),
                    ProbeLocation(1, 2, ProbeKind.BRANCH, "com.acme.Foo", "b", "()V", 3, 0),
                    ProbeLocation(1, 3, ProbeKind.BRANCH, "com.acme.Foo", "b", "()V", 3, 1),
                ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    ProbeDelta(1, 1, ProbeKind.METHOD, 1L, 2L),
                    ProbeDelta(1, 2, ProbeKind.BRANCH, 1L, 1L),
                ),
            ),
        )

        val neverHit = target.neverHit()

        assertEquals(2, neverHit.size)
        assertEquals("a", neverHit[0].methodName)
        assertEquals(RefProbeKind.METHOD, neverHit[0].kind)
        assertEquals("b", neverHit[1].methodName)
        assertEquals(RefProbeKind.BRANCH, neverHit[1].kind)
        assertEquals(1, neverHit[1].branchIndex)
    }

    @Test
    fun `neverHit reads a branch probe's branch key from a collected manifest, set or unset`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    ProbeLocation(
                        1,
                        0,
                        ProbeKind.BRANCH,
                        "com.acme.Foo",
                        "b",
                        "()V",
                        3,
                        branchIndex = 0,
                        branchKey = "a1b2c3d4e5f60718293a4b5c6d7e8f90",
                    ),
                    ProbeLocation(1, 1, ProbeKind.BRANCH, "com.acme.Foo", "b", "()V", 3, branchIndex = 1, branchKey = null),
                ),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        val neverHit = target.neverHit()

        assertEquals(2, neverHit.size)
        assertEquals("a1b2c3d4e5f60718293a4b5c6d7e8f90", neverHit[0].branchKey)
        assertEquals(null, neverHit[1].branchKey)
    }

    @Test
    fun `neverHit excludes an inline probe even though it was never hit`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(1, 0, "com.acme.Foo", "a", "()V", 1),
                    ProbeLocation(1, 1, ProbeKind.METHOD, "com.acme.Foo", "inl", "()V", 2, null, inline = true),
                ),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        val neverHit = target.neverHit()

        assertEquals(listOf("a"), neverHit.map { it.methodName })
        assertFalse(neverHit.single().inline)
    }

    @Test
    fun `neverHit excludes an optional argument probe even though it was never omitted`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(1, 0, "com.acme.Foo", "f", "(I)V", 1),
                    omissionProbe(1, 1, "com.acme.Foo", "f", "(I)V", 1, parameterIndex = 0, parameterName = "count"),
                ),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        val neverHit = target.neverHit()

        assertEquals(listOf("f"), neverHit.map { it.methodName })
        assertEquals(RefProbeKind.METHOD, neverHit.single().kind)
    }

    @Test
    fun `neverHit omits a never-called generated component probe, but hitCount still answers zero for it`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(1, 0, "com.acme.Point", "getX", "()I", 1),
                    ProbeLocation(
                        1,
                        1,
                        ProbeKind.METHOD,
                        "com.acme.Point",
                        "component2",
                        "()Ljava/lang/String;",
                        2,
                        null,
                        generatedBy = GeneratedBy.DATA_CLASS,
                    ),
                ),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        val neverHit = target.neverHit()

        assertEquals(listOf("getX"), neverHit.map { it.methodName })
        assertEquals(0L, target.hitCount("com.acme.Point", "component2"))
    }

    @Test
    fun `omissionCount sums across instances and isolates by parameter index or name`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(omissionProbe(1, 0, "com.acme.Foo", "f", "(II)V", 1, parameterIndex = 0, parameterName = "count")),
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-2", null, "run-1"),
                listOf(omissionProbe(1, 0, "com.acme.Foo", "f", "(II)V", 1, parameterIndex = 0, parameterName = "count")),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(ProbeDelta(1, 0, ProbeKind.OPTIONAL_ARGUMENT, 1L, 3L)),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-2", null, "run-1"),
                listOf(ProbeDelta(1, 0, ProbeKind.OPTIONAL_ARGUMENT, 1L, 2L)),
            ),
        )

        assertEquals(5L, target.omissionCount("com.acme.Foo", "f", parameterIndex = 0))
        assertEquals(5L, target.omissionCount("com.acme.Foo", "f", parameterName = "count"))
        assertEquals(5L, target.omissionCount("com.acme.Foo", "f", parameterIndex = 0, methodDescriptor = "(II)V"))
    }

    @Test
    fun `omissionCount throws when the class is instrumented but has no omission probe for that parameter`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(omissionProbe(1, 0, "com.acme.Foo", "f", "(II)V", 1, parameterIndex = 0, parameterName = "count")),
            ),
        )

        val error = assertFailsWith<UnknownProbeException> { target.omissionCount("com.acme.Foo", "f", parameterIndex = 1) }
        assertTrue(error.message!!.contains("no omission probe"))
    }

    @Test
    fun `neverSupplied lists a non-overridable target whose omission total equals its hit total`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(1, 0, "com.acme.Foo", "f", "(I)V", 10),
                    omissionProbe(1, 1, "com.acme.Foo", "f", "(I)V", 10, parameterIndex = 0, parameterName = "count"),
                ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L),
                    ProbeDelta(1, 1, ProbeKind.OPTIONAL_ARGUMENT, 1L, 4L),
                ),
            ),
        )

        val neverSupplied = target.neverSupplied()

        assertEquals(1, neverSupplied.size)
        assertEquals("count", neverSupplied.single().parameterName)
        assertEquals(0, neverSupplied.single().parameterIndex)
        assertEquals(10, neverSupplied.single().line)
        assertTrue(target.alwaysSupplied().isEmpty())
    }

    @Test
    fun `neverSupplied abstains for an overridable target even when every call omitted the parameter`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(1, 0, "com.acme.Base", "greet", "(Ljava/lang/String;)V", 10),
                    omissionProbe(
                        1,
                        1,
                        "com.acme.Base",
                        "greet",
                        "(Ljava/lang/String;)V",
                        10,
                        parameterIndex = 0,
                        parameterName = "name",
                        overridable = true,
                    ),
                ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 3L),
                    ProbeDelta(1, 1, ProbeKind.OPTIONAL_ARGUMENT, 1L, 3L),
                ),
            ),
        )

        assertTrue(target.neverSupplied().isEmpty())
    }

    @Test
    fun `alwaysSupplied lists a parameter whose omission total stayed at zero while its target was called`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(1, 0, "com.acme.Foo", "f", "(I)V", 10),
                    omissionProbe(1, 1, "com.acme.Foo", "f", "(I)V", 10, parameterIndex = 0, parameterName = "count"),
                ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L)),
            ),
        )

        val alwaysSupplied = target.alwaysSupplied()

        assertEquals(1, alwaysSupplied.size)
        assertEquals("count", alwaysSupplied.single().parameterName)
        assertTrue(target.neverSupplied().isEmpty())
    }

    @Test
    fun `neverSupplied and alwaysSupplied abstain for a generated target such as a data class's copy`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(1, 0, "com.acme.Point", "copy", "(II)Lcom/acme/Point;", 10).copy(generatedBy = GeneratedBy.DATA_CLASS),
                    omissionProbe(1, 1, "com.acme.Point", "copy", "(II)Lcom/acme/Point;", 10, parameterIndex = 1, parameterName = "y")
                        .copy(generatedBy = GeneratedBy.DATA_CLASS),
                ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L),
                    ProbeDelta(1, 1, ProbeKind.OPTIONAL_ARGUMENT, 1L, 4L),
                ),
            ),
        )

        assertTrue(target.neverSupplied().isEmpty(), "omitting y from copy(x = ...) is how copy is used, not a dead default")
        assertTrue(target.alwaysSupplied().isEmpty())
    }

    @Test
    fun `neverSupplied and alwaysSupplied skip a target with no method probe`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    omissionProbe(
                        1,
                        0,
                        "com.acme.Greeter",
                        "greet",
                        "(Ljava/lang/String;)V",
                        10,
                        parameterIndex = 0,
                        parameterName = "name",
                        overridable = true,
                    ),
                ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(ProbeDelta(1, 0, ProbeKind.OPTIONAL_ARGUMENT, 1L, 0L)),
            ),
        )

        assertTrue(target.neverSupplied().isEmpty())
        assertTrue(target.alwaysSupplied().isEmpty())
    }

    @Test
    fun `neverSupplied and alwaysSupplied skip an inline target`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(1, 0, "com.acme.FooKt", "f", "(I)V", 10),
                    ProbeLocation(
                        classId = 1,
                        probeIndex = 1,
                        kind = ProbeKind.OPTIONAL_ARGUMENT,
                        className = "com.acme.FooKt",
                        methodName = "f",
                        methodDescriptor = "(I)V",
                        line = 10,
                        branchIndex = null,
                        inline = true,
                        parameterIndex = 0,
                        parameterName = "count",
                    ),
                ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L)),
            ),
        )

        assertTrue(target.neverSupplied().isEmpty())
        assertTrue(target.alwaysSupplied().isEmpty())
    }

    @Test
    fun `omissionCount and the finding rules join an omission probe to its target across a class boundary`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(2, 0, "com.example.scalatarget.Cc", "<init>", "(II)V", 71),
                    omissionProbe(
                        1,
                        0,
                        "com.example.scalatarget.Cc\$",
                        "<init>",
                        "(II)V",
                        71,
                        parameterIndex = 1,
                        parameterName = "b",
                        targetClassName = "com.example.scalatarget.Cc",
                    ),
                ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    ProbeDelta(2, 0, ProbeKind.METHOD, 1L, 4L),
                    ProbeDelta(1, 0, ProbeKind.OPTIONAL_ARGUMENT, 1L, 4L),
                ),
            ),
        )

        assertEquals(4L, target.omissionCount("com.example.scalatarget.Cc", "<init>", parameterIndex = 1))
        assertEquals(4L, target.omissionCount("com.example.scalatarget.Cc", "<init>", parameterName = "b"))

        val neverSupplied = target.neverSupplied()
        assertEquals(1, neverSupplied.size)
        assertEquals("com.example.scalatarget.Cc", neverSupplied.single().className)
        assertEquals("com.example.scalatarget.Cc", neverSupplied.single().targetClassName)
        assertEquals("<init>", neverSupplied.single().methodName)
        assertTrue(target.alwaysSupplied().isEmpty())
    }

    @Test
    fun `neverSupplied and alwaysSupplied sum every omission probe naming the same target parameter`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(3, 0, "com.example.scalatarget.Cc", "<init>", "(II)V", 71),
                    omissionProbe(
                        1,
                        0,
                        "com.example.scalatarget.Cc\$",
                        "<init>",
                        "(II)V",
                        71,
                        parameterIndex = 0,
                        parameterName = "a",
                        targetClassName = "com.example.scalatarget.Cc",
                    ),
                    omissionProbe(
                        3,
                        1,
                        "com.example.scalatarget.Cc",
                        "<init>",
                        "(II)V",
                        71,
                        parameterIndex = 0,
                        parameterName = "a",
                    ),
                ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    ProbeDelta(3, 0, ProbeKind.METHOD, 1L, 4L),
                    ProbeDelta(1, 0, ProbeKind.OPTIONAL_ARGUMENT, 1L, 4L),
                    ProbeDelta(3, 1, ProbeKind.OPTIONAL_ARGUMENT, 1L, 0L),
                ),
            ),
        )

        assertEquals(4L, target.omissionCount("com.example.scalatarget.Cc", "<init>", parameterIndex = 0))

        val neverSupplied = target.neverSupplied()
        assertEquals(1, neverSupplied.size)
        assertEquals("com.example.scalatarget.Cc", neverSupplied.single().className)
        assertEquals("<init>", neverSupplied.single().methodName)
        assertEquals(0, neverSupplied.single().parameterIndex)
        assertTrue(
            target.alwaysSupplied().isEmpty(),
            "the forwarder's own zero must not be judged on its own now that both probes are summed",
        )
    }

    @Test
    fun `omissionCount throws naming the target's own class when a cross-class query finds nothing`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(methodProbe(2, 0, "com.example.scalatarget.Cc", "<init>", "(II)V", 71)),
            ),
        )

        val error =
            assertFailsWith<UnknownProbeException> {
                target.omissionCount("com.example.scalatarget.Cc", "<init>", parameterIndex = 0)
            }
        assertTrue(error.message!!.contains("no omission probe"))
    }

    @Test
    fun `skippedClasses reflects the manifest's skipped list, distinct by class name`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                skippedClasses = listOf(SkippedClass("com.acme.B", "r2", 2L)),
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-2", null, "run-1"),
                emptyList(),
                skippedClasses = listOf(SkippedClass("com.acme.A", "r1", 1L), SkippedClass("com.acme.B", "r2-dup", 3L)),
            ),
        )

        assertEquals(listOf("com.acme.A", "com.acme.B"), target.skippedClasses().map { it.className })
    }

    @Test
    fun `neverLoaded throws when no complete static baseline scan has ever arrived`() {
        val target = startCollector()

        assertFailsWith<IllegalStateException> { target.neverLoaded() }
    }

    @Test
    fun `neverLoaded ignores an incomplete chunked scan`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses = listOf(DeclaredClass("com.acme.Foo", listOf(DeclaredMethod("m", "()V")))),
                scannedAt = 1000L,
                chunkIndex = 0,
                chunkCount = 2,
            ),
        )

        assertFailsWith<IllegalStateException> { target.neverLoaded() }
    }

    @Test
    fun `neverLoaded diffs a complete scan correctly, excluding unsafe, unreadable, and unprobed buckets`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass("com.acme.Loaded", listOf(DeclaredMethod("m", "()V"))),
                        DeclaredClass("com.acme.Dead", listOf(DeclaredMethod("m", "()V"))),
                    ),
                unreadableClasses = listOf(UnreadableClass("com.acme.Bad", "corrupt")),
                unprobedClasses = listOf(UnprobedClass("com.acme.Marker", "interface only")),
                scannedAt = 1000L,
                chunkIndex = 0,
                chunkCount = 1,
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(methodProbe(1, 0, "com.acme.Loaded", "m", "()V", 1)),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        assertEquals(listOf("com.acme.Dead"), target.neverLoaded())
    }

    @Test
    fun `neverLoaded excludes a declared class whose every declared method is inline`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass("com.acme.Dead", listOf(DeclaredMethod("m", "()V"))),
                        DeclaredClass("com.acme.AllInline", listOf(DeclaredMethod("m", "()V", inline = true))),
                    ),
                scannedAt = 1000L,
                chunkIndex = 0,
                chunkCount = 1,
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        assertEquals(listOf("com.acme.Dead"), target.neverLoaded())
    }

    @Test
    fun `neverLoaded treats a data class of generated methods plus its constructor as never loaded, an all-generated class as not`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            "com.acme.Point",
                            listOf(
                                DeclaredMethod("<init>", "(ILjava/lang/String;)V"),
                                DeclaredMethod(
                                    "copy",
                                    "(ILjava/lang/String;)Lcom/acme/Point;",
                                    generatedBy = GeneratedBy.DATA_CLASS,
                                ),
                                DeclaredMethod("equals", "(Ljava/lang/Object;)Z", generatedBy = GeneratedBy.DATA_CLASS),
                            ),
                        ),
                        DeclaredClass(
                            "com.acme.Greeter\$DefaultImpls",
                            listOf(DeclaredMethod("greet", "(Lcom/acme/Greeter;)V", generatedBy = GeneratedBy.DEFAULT_IMPLS)),
                        ),
                    ),
                scannedAt = 1000L,
                chunkIndex = 0,
                chunkCount = 1,
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        assertEquals(listOf("com.acme.Point"), target.neverLoaded())
    }

    @Test
    fun `a body that does not decode is answered 400, keeps nothing, and fails every later query`() {
        val target = startCollector()
        val garbage = byteArrayOf(0, 0, 0, 0)

        val statuses = listOf("deltas", "manifest", "static-baseline").map { postStatus(target, it, garbage) }

        assertEquals(listOf(400, 400, 400), statuses)
        assertEquals(3, target.rejectedPayloads().size)
        assertTrue(target.rejectedPayloads().all { "could not be decoded" in it }, "${target.rejectedPayloads()}")
        assertFailsWith<IllegalStateException> { target.neverHit() }
        assertFailsWith<IllegalStateException> { target.awaitNextFlush(Duration.ofMillis(150)) }
    }

    @Test
    fun `a class listing is answered 202 and keeps nothing, and does not fail a later query`() {
        val target = startCollector()
        val listing =
            ClassListing(
                resource = ResourceAttributes("checkout", "1.0.0", "i-1", "test", "run-1"),
                classNames = listOf("com.acme.A", "com.acme.B"),
                includeRules = IncludeRules(listOf("com.acme")),
                listedAt = 1000L,
            )

        val status = postStatus(target, "class-listing", ProtoPayloadCodec.encode(listing))
        exporterFor(target).exportClassListing(listing)

        assertEquals(202, status)
        assertEquals(emptyList(), target.rejectedPayloads())
        assertEquals(emptyList(), target.neverHit())
    }

    @Test
    fun `a class listing body that does not decode is answered 400 like any other payload`() {
        val target = startCollector()

        val status = postStatus(target, "class-listing", byteArrayOf(0, 0, 0, 0))

        assertEquals(400, status)
        assertTrue(target.rejectedPayloads().single().contains("class listing could not be decoded"), "${target.rejectedPayloads()}")
    }

    private fun postStatus(
        target: OtherlodeTestCollector,
        path: String,
        body: ByteArray,
    ): Int =
        HttpClient
            .newHttpClient()
            .send(
                HttpRequest
                    .newBuilder(URI.create("${target.exportUrl}/v1/otherlode/$path"))
                    .header("Content-Type", "application/x-protobuf")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build(),
                HttpResponse.BodyHandlers.discarding(),
            ).statusCode()

    @Test
    fun `a payload with an empty run id is answered 400 on every endpoint, recorded, and fails every later query`() {
        val target = startCollector()
        val noRun = ResourceAttributes("svc", null, "i-1", null, "")

        val statuses =
            listOf(
                postStatus(
                    target,
                    "deltas",
                    ProtoPayloadCodec.encode(DeltaBatch(noRun, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 1L)))),
                ),
                postStatus(
                    target,
                    "manifest",
                    ProtoPayloadCodec.encode(watchedManifest(noRun, listOf(methodProbe(1, 0, "com.acme.Foo", "bar", "()V", 1)))),
                ),
                postStatus(target, "static-baseline", ProtoPayloadCodec.encode(StaticBaseline(noRun, emptyList(), scannedAt = 1L))),
            )

        assertEquals(listOf(400, 400, 400), statuses)
        assertEquals(3, target.rejectedPayloads().size)
        assertTrue(target.rejectedPayloads().all { "resource.run_id is empty" in it }, "${target.rejectedPayloads()}")
        val failure = assertFailsWith<IllegalStateException> { target.wasHit("com.acme.Foo", "bar") }
        assertTrue(target.rejectedPayloads().all { it in failure.message.orEmpty() }, "${failure.message}")
        assertFailsWith<IllegalStateException> { target.awaitSettled(Duration.ofMillis(150)) }
    }

    @Test
    fun `a payload a collector stripped fields from is answered 400 on every endpoint, recorded, and fails every later query`() {
        val target = startCollector()
        val stripped = ResourceAttributes("svc", null, "i-1", null, "run-1", fieldsStripped = true)

        val statuses =
            listOf(
                postStatus(
                    target,
                    "deltas",
                    ProtoPayloadCodec.encode(DeltaBatch(stripped, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 1L)))),
                ),
                postStatus(
                    target,
                    "manifest",
                    ProtoPayloadCodec.encode(watchedManifest(stripped, listOf(methodProbe(1, 0, "com.acme.Foo", "bar", "()V", 1)))),
                ),
                postStatus(target, "static-baseline", ProtoPayloadCodec.encode(StaticBaseline(stripped, emptyList(), scannedAt = 1L))),
            )

        assertEquals(listOf(400, 400, 400), statuses)
        assertEquals(3, target.rejectedPayloads().size)
        assertTrue(
            target.rejectedPayloads().all { "stripped fields" in it && "must receive the agent's payloads directly" in it },
            "${target.rejectedPayloads()}",
        )
        assertFailsWith<IllegalStateException> { target.wasHit("com.acme.Foo", "bar") }
        assertFailsWith<IllegalStateException> { target.awaitSettled(Duration.ofMillis(150)) }
    }

    @Test
    fun `a second run id under an instance id already heard from is answered 400, recorded, and fails every later query`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(methodProbe(1, 0, "com.acme.A", "m", "()V", 1))),
        )
        val restarted = ResourceAttributes("svc", null, "i-1", null, "run-2")

        val statuses =
            listOf(
                postStatus(
                    target,
                    "deltas",
                    ProtoPayloadCodec.encode(DeltaBatch(restarted, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L)))),
                ),
                postStatus(
                    target,
                    "manifest",
                    ProtoPayloadCodec.encode(watchedManifest(restarted, listOf(methodProbe(1, 0, "com.acme.B", "m", "()V", 1)))),
                ),
                postStatus(target, "static-baseline", ProtoPayloadCodec.encode(StaticBaseline(restarted, emptyList(), scannedAt = 1L))),
            )

        assertEquals(listOf(400, 400, 400), statuses)
        assertEquals(3, target.rejectedPayloads().size)
        assertTrue(target.rejectedPayloads().all { "run id run-2" in it && "run-1" in it }, "${target.rejectedPayloads()}")
        val failure = assertFailsWith<IllegalStateException> { target.wasHit("com.acme.A", "m") }
        assertTrue(target.rejectedPayloads().all { it in failure.message.orEmpty() }, "${failure.message}")
        assertFailsWith<IllegalStateException> { target.neverHit() }
        assertFailsWith<IllegalStateException> { target.awaitSettled(Duration.ofMillis(150)) }

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-2", null, "run-2"), emptyList()))
        assertEquals(3, target.rejectedPayloads().size, "another instance's own first run is accepted")
    }

    @Test
    fun `a collector serving one test JVM rejects a second instance, naming parallel forks`() {
        val target = OtherlodeTestCollector.startForOneJvm(0)
        collector = target
        val exporter = exporterFor(target)
        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "fork-1", null, "run-1"), emptyList()))

        assertEquals(
            400,
            postStatus(
                target,
                "deltas",
                ProtoPayloadCodec.encode(DeltaBatch(ResourceAttributes("svc", null, "fork-2", null, "run-9"), emptyList())),
            ),
        )

        val reason = target.rejectedPayloads().single()
        assertTrue(reason.contains("maxParallelForks = 1"), reason)
        // Gradle gives every fork of a Test task the same -javaagent arguments, so a build cannot give each fork its own port.
        assertTrue(!reason.contains("each fork its own"), reason)
        assertFailsWith<IllegalStateException> { target.neverHit() }
    }

    @Test
    fun `a payload that fails while it is applied is answered 400 once and recorded once`() {
        val target = startCollector()
        target.beforeApply = { throw IllegalStateException("simulated apply failure") }

        val status =
            postStatus(
                target,
                "deltas",
                ProtoPayloadCodec.encode(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList())),
            )

        assertEquals(400, status)
        assertEquals(1, target.rejectedPayloads().size, "${target.rejectedPayloads()}")
        assertTrue("could not be applied" in target.rejectedPayloads().single())
    }

    @Test
    fun `a query waits while a payload is being applied, so it never sees half of one`() {
        val target = startCollector()
        val applying = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val handler =
            thread {
                target.whileApplying {
                    applying.countDown()
                    release.await()
                }
            }
        applying.await()

        val query =
            java.util.concurrent.CompletableFuture
                .supplyAsync { target.neverHit() }
        Thread.sleep(150)
        assertFalse(query.isDone, "the query ran while the payload was half applied")
        release.countDown()
        handler.join()
        assertEquals(emptyList(), query.get())
    }

    @Test
    fun `closing the collector fails a wait in progress at once`() {
        val target = startCollector()
        val started = System.nanoTime()
        thread {
            Thread.sleep(100)
            target.close()
        }

        assertFailsWith<IllegalStateException> { target.awaitNextFlush(Duration.ofSeconds(30)) }
        assertTrue(Duration.ofNanos(System.nanoTime() - started) < Duration.ofSeconds(10))
    }

    @Test
    fun `a rejection that arrives during a wait fails the wait at once, not at its timeout`() {
        val target = startCollector()
        val started = System.nanoTime()
        thread {
            Thread.sleep(100)
            postStatus(
                target,
                "deltas",
                ProtoPayloadCodec.encode(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, ""), emptyList())),
            )
        }

        assertFailsWith<IllegalStateException> { target.awaitSettled(Duration.ofSeconds(30)) }
        assertTrue(System.nanoTime() - started < Duration.ofSeconds(10).toNanos(), "the wait ran on towards its timeout")
    }

    @Test
    fun `wasCalled and callCount reflect a hit-bearing delta, neverCalled lists exactly the other endpoint`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpoints = listOf(endpoint(0, "GET", "/checkout"), endpoint(1, "GET", "/promo")),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpointDeltas = listOf(EndpointDelta(0, 1L, 3L)),
            ),
        )

        assertTrue(target.wasCalled("GET", "/checkout"))
        assertFalse(target.wasCalled("GET", "/promo"))
        assertEquals(3L, target.callCount("GET", "/checkout"))
        assertEquals(0L, target.callCount("GET", "/promo"))
        assertEquals(listOf("GET"), target.neverCalled().map { it.verb })
        assertEquals(listOf("/promo"), target.neverCalled().map { it.routeTemplate })
    }

    @Test
    fun `the template queries ignore a regex endpoint of the same text, and endpoints lists it with the mark`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpoints =
                    listOf(
                        endpoint(0, "GET", "/users/list"),
                        endpoint(1, "GET", "/users/list", templateKind = EndpointTemplateKind.REGEX),
                        endpoint(2, "GET", "/only/regex/{2,3}/", templateKind = EndpointTemplateKind.REGEX),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpointDeltas = listOf(EndpointDelta(1, 1L, 5L)),
            ),
        )

        assertFalse(target.wasCalled("GET", "/users/list"))
        assertEquals(0L, target.callCount("GET", "/users/list"))
        assertFailsWith<UnknownEndpointException> { target.callCount("GET", "/only/regex/{2,3}/") }
        assertEquals(
            listOf("/only/regex/{2,3}/" to true, "/users/list" to false, "/users/list" to true),
            target.endpoints().map { it.routeTemplate to it.isRegexTemplate },
        )
        assertEquals(
            listOf("/only/regex/{2,3}/" to true, "/users/list" to false),
            target.neverCalled().map { it.routeTemplate to it.isRegexTemplate },
        )
    }

    @Test
    fun `a servlet pattern endpoint is its own identity, apart from a path and a regex of the same text`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpoints =
                    listOf(
                        endpoint(0, "GET", "/"),
                        endpoint(1, "GET", "/", templateKind = EndpointTemplateKind.SERVLET_PATTERN),
                        endpoint(2, "GET", "/", templateKind = EndpointTemplateKind.REGEX),
                        endpoint(3, "GET", "*.do", templateKind = EndpointTemplateKind.SERVLET_PATTERN),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpointDeltas = listOf(EndpointDelta(1, 1L, 5L)),
            ),
        )

        assertFalse(target.wasCalled("GET", "/"))
        assertFailsWith<UnknownEndpointException> { target.callCount("GET", "*.do") }
        assertEquals(
            listOf(
                Triple("*.do", false, true),
                Triple("/", false, false),
                Triple("/", true, false),
                Triple("/", false, true),
            ),
            target.endpoints().map { Triple(it.routeTemplate, it.isRegexTemplate, it.isServletPatternTemplate) },
        )
        assertEquals(
            listOf(Triple("*.do", false, true), Triple("/", false, false), Triple("/", true, false)),
            target.neverCalled().map { Triple(it.routeTemplate, it.isRegexTemplate, it.isServletPatternTemplate) },
        )
    }

    @Test
    fun `two instances registering the same endpoint sum into one EndpointRef with a combined call count`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpoints = listOf(endpoint(0, "GET", "/checkout")),
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-2", null, "run-1"),
                emptyList(),
                endpoints = listOf(endpoint(0, "GET", "/checkout")),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpointDeltas = listOf(EndpointDelta(0, 1L, 2L)),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-2", null, "run-1"),
                emptyList(),
                endpointDeltas = listOf(EndpointDelta(0, 1L, 5L)),
            ),
        )

        assertEquals(7L, target.callCount("GET", "/checkout"))
        assertEquals(1, target.endpoints().count { it.verb == "GET" && it.routeTemplate == "/checkout" })
    }

    @Test
    fun `a re-delivered record carrying a handler join updates the EndpointRef`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpoints = listOf(endpoint(0, "GET", "/checkout")),
            ),
        )
        assertEquals(null, target.endpoints().single().handlerClass)

        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpoints = listOf(endpoint(0, "GET", "/checkout", handlerClass = "com.acme.Checkout", handlerMethod = "handle")),
            ),
        )

        val ref = target.endpoints().single()
        assertEquals("com.acme.Checkout", ref.handlerClass)
        assertEquals("handle", ref.handlerMethod)
    }

    @Test
    fun `a re-delivered delta carrying a lower total does not reduce callCount`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpoints = listOf(endpoint(0, "GET", "/checkout")),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpointDeltas = listOf(EndpointDelta(0, 1L, 5L)),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpointDeltas = listOf(EndpointDelta(0, 1L, 2L)),
            ),
        )

        assertEquals(5L, target.callCount("GET", "/checkout"))
    }

    @Test
    fun `wasCalled and callCount normalise their verb and route template arguments`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpoints = listOf(endpoint(0, "GET", "/checkout")),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                endpointDeltas = listOf(EndpointDelta(0, 1L, 1L)),
            ),
        )

        assertTrue(target.wasCalled("get", "/checkout/"))
        assertEquals(1L, target.callCount("get", "/checkout/"))
    }

    @Test
    fun `an unknown endpoint reports it was never mentioned anywhere as a last resort`() {
        val target = startCollector()

        val failure = assertFailsWith<UnknownEndpointException> { target.wasCalled("GET", "/nowhere") }
        assertTrue(failure.message!!.contains("never mentioned"), failure.message)
    }

    @Test
    fun `an unknown endpoint names a disabled module reported for the same framework`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                disabledEndpointModules =
                    listOf(
                        DisabledEndpointModule(
                            "spring-mvc",
                            "linkage error against Spring 7",
                            1L,
                            DisabledEndpointModuleKind.LINKAGE_ERROR,
                        ),
                    ),
            ),
        )

        val failure = assertFailsWith<UnknownEndpointException> { target.wasCalled("GET", "/checkout") }
        assertTrue(failure.message!!.contains("spring-mvc"), failure.message)
        assertTrue(failure.message!!.contains("linkage error against Spring 7"), failure.message)
    }

    @Test
    fun `awaitEndpoint returns once a manifest mentions it, and times out if it never does`() {
        val target = startCollector()
        val exporter = exporterFor(target)

        thread(isDaemon = true) {
            Thread.sleep(50)
            exporter.exportManifest(
                watchedManifest(
                    ResourceAttributes("svc", null, "i-1", null, "run-1"),
                    emptyList(),
                    endpoints = listOf(endpoint(0, "GET", "/checkout")),
                ),
            )
        }
        target.awaitEndpoint("GET", "/checkout", Duration.ofSeconds(2))

        assertFailsWith<TimeoutException> {
            target.awaitEndpoint("GET", "/never", Duration.ofMillis(150))
        }
    }

    @Test
    fun `neverCalled leaves out an endpoint whose framework module the only reporting instance disabled`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        exporter.exportManifest(
            watchedManifest(
                resource,
                emptyList(),
                endpoints = listOf(endpoint(0, "GET", "/x", framework = "spring-webmvc")),
                disabledEndpointModules =
                    listOf(DisabledEndpointModule("spring-webmvc", "advice threw", 1L, DisabledEndpointModuleKind.ADVICE_FAILED)),
            ),
        )
        exporter.exportDeltaBatch(DeltaBatch(resource, emptyList()))

        assertEquals(emptyList(), target.neverCalled().map { it.verb to it.routeTemplate })
        assertEquals(listOf("GET" to "/x"), target.endpoints().map { it.verb to it.routeTemplate })
    }

    private fun neverCalledScenario(
        instances: List<Triple<List<EndpointLocation>, List<DisabledEndpointModule>, String>>,
    ): List<Pair<String, String>> {
        val target = startCollector()
        val exporter = exporterFor(target)
        for ((endpoints, disabled, instance) in instances) {
            val resource = ResourceAttributes("svc", null, instance, null, "run-1")
            exporter.exportManifest(watchedManifest(resource, emptyList(), endpoints = endpoints, disabledEndpointModules = disabled))
            exporter.exportDeltaBatch(DeltaBatch(resource, emptyList()))
        }
        return target.neverCalled().map { it.verb to it.routeTemplate }
    }

    private fun disabled(
        module: String,
        kind: DisabledEndpointModuleKind,
    ) = listOf(DisabledEndpointModule(module, "r", 1L, kind))

    @Test
    fun `neverCalled leaves out an endpoint whose module another instance disabled`() {
        for (kind in listOf(DisabledEndpointModuleKind.LINKAGE_ERROR, DisabledEndpointModuleKind.CONFIGURED_OFF)) {
            val result =
                neverCalledScenario(
                    listOf(
                        Triple(listOf(endpoint(0, "GET", "/a", framework = "spring-webmvc")), emptyList(), "i-1"),
                        Triple(emptyList(), disabled("spring-webmvc", kind), "i-2"),
                    ),
                )
            assertEquals(emptyList(), result, "kind $kind")
        }
    }

    @Test
    fun `neverCalled returns nothing when a module failed before declaring an endpoint`() {
        val endpoints = listOf(endpoint(0, "GET", "/a", framework = "spring-webmvc"))
        val failures = listOf(DisabledEndpointModuleKind.LINKAGE_ERROR, DisabledEndpointModuleKind.UNSPECIFIED)
        for (kind in failures) {
            val result = neverCalledScenario(listOf(Triple(endpoints, disabled("jaxrs", kind), "i-1")))
            assertEquals(emptyList(), result, "kind $kind")
        }
        for (kind in listOf(DisabledEndpointModuleKind.CONFIGURED_OFF, DisabledEndpointModuleKind.ROUTES_NOT_COUNTED)) {
            val result = neverCalledScenario(listOf(Triple(endpoints, disabled("jaxrs", kind), "i-1")))
            assertEquals(listOf("GET" to "/a"), result, "kind $kind")
        }
    }

    @Test
    fun `neverCalled keeps a failed module's endpoints when that instance declared one of its endpoints`() {
        val endpoints =
            listOf(
                endpoint(0, "GET", "/a", framework = "spring-webmvc"),
                endpoint(1, "GET", "/j", framework = "jaxrs"),
            )
        val result =
            neverCalledScenario(listOf(Triple(endpoints, disabled("jaxrs", DisabledEndpointModuleKind.LINKAGE_ERROR), "i-1")))
        assertEquals(listOf("GET" to "/a"), result)
    }

    @Test
    fun `neverCalled returns nothing when the instance that failed a module declared none of it, though another instance did`() {
        val result =
            neverCalledScenario(
                listOf(
                    Triple(
                        listOf(endpoint(0, "GET", "/a", framework = "spring-webmvc"), endpoint(1, "GET", "/j", framework = "jaxrs")),
                        emptyList(),
                        "i-1",
                    ),
                    Triple(emptyList(), disabled("jaxrs", DisabledEndpointModuleKind.LINKAGE_ERROR), "i-2"),
                ),
            )
        assertEquals(emptyList(), result)
    }

    @Test
    fun `neverCalled leaves out an endpoint found only at dispatch`() {
        val dispatch = endpoint(0, "GET", "/a", source = EndpointDiscoverySource.DISPATCH)
        assertEquals(emptyList(), neverCalledScenario(listOf(Triple(listOf(dispatch), emptyList(), "i-1"))))
        val registered = endpoint(0, "GET", "/a")
        assertEquals(
            listOf("GET" to "/a"),
            neverCalledScenario(
                listOf(Triple(listOf(dispatch), emptyList(), "i-1"), Triple(listOf(registered), emptyList(), "i-2")),
            ),
        )
        assertEquals(listOf("GET" to "/a"), neverCalledScenario(listOf(Triple(listOf(registered), emptyList(), "i-1"))))
    }

    @Test
    fun `disabledEndpointModules is distinct by module name and sorted`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                disabledEndpointModules =
                    listOf(
                        DisabledEndpointModule("ktor", "r1", 1L, DisabledEndpointModuleKind.ADVICE_FAILED),
                        DisabledEndpointModule("jax-rs", "r2", 2L, DisabledEndpointModuleKind.HOOK_UNMATCHED),
                    ),
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-2", null, "run-1"),
                emptyList(),
                disabledEndpointModules = listOf(DisabledEndpointModule("ktor", "r1-dup", 3L, DisabledEndpointModuleKind.TRANSFORM_FAILED)),
            ),
        )

        assertEquals(listOf("jax-rs", "ktor"), target.disabledEndpointModules().map { it.module })
    }

    @Test
    fun `a disabled module surfaces with its kind`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                disabledEndpointModules = listOf(DisabledEndpointModule("ktor", "r1", 1L, DisabledEndpointModuleKind.ROUTE_WALK_FAILED)),
            ),
        )

        val module = target.disabledEndpointModules().single()
        assertEquals(dev.otherlode.testkit.DisabledEndpointModuleKind.ROUTE_WALK_FAILED, module.kind)
    }

    @Test
    fun `a module the configuration kept off surfaces as CONFIGURED_OFF`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                disabledEndpointModules =
                    listOf(
                        DisabledEndpointModule("ktor-3", "disabledEndpointModules names it", 1L, DisabledEndpointModuleKind.CONFIGURED_OFF),
                    ),
            ),
        )

        val module = target.disabledEndpointModules().single()
        assertEquals(dev.otherlode.testkit.DisabledEndpointModuleKind.CONFIGURED_OFF, module.kind)
        assertEquals("disabledEndpointModules names it", module.reason)
    }

    @Test
    fun `a module whose routes are not counted surfaces as ROUTES_NOT_COUNTED`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                disabledEndpointModules =
                    listOf(
                        DisabledEndpointModule(
                            "micronaut",
                            "no dispatch point was constructed",
                            1L,
                            DisabledEndpointModuleKind.ROUTES_NOT_COUNTED,
                        ),
                    ),
            ),
        )

        val module = target.disabledEndpointModules().single()
        assertEquals(dev.otherlode.testkit.DisabledEndpointModuleKind.ROUTES_NOT_COUNTED, module.kind)
        assertEquals("no dispatch point was constructed", module.reason)
    }

    @Test
    fun `a disabled module with no kind is accepted and listed with a null kind`() {
        val target = startCollector()
        val manifest =
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                disabledEndpointModules = listOf(DisabledEndpointModule("jax-rs", "r2", 2L, DisabledEndpointModuleKind.UNSPECIFIED)),
            )

        assertEquals(202, postStatus(target, "manifest", ProtoPayloadCodec.encode(manifest)))
        assertTrue(target.rejectedPayloads().isEmpty(), "${target.rejectedPayloads()}")
        val module = target.disabledEndpointModules().single()
        assertEquals("jax-rs", module.module)
        assertNull(module.kind)
    }

    @Test
    fun `callEdges returns the verbatim callees for a method and throws for an unknown method`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.Foo",
                            "run",
                            "()V",
                            1,
                            calls = listOf(CallEdge("com.acme.Bar", "step", "()V", virtual = false)),
                        ),
                    ),
            ),
        )

        assertEquals(listOf(CallEdge("com.acme.Bar", "step", "()V", false)), target.callEdges("com.acme.Foo", "run"))
        assertFailsWith<UnknownProbeException> { target.callEdges("com.acme.Foo", "missing") }
    }

    @Test
    fun `unreachedClusters attributes a never-hit chain to the never-hit method a hit method calls`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(1, 0, "com.acme.A", "run", "()V", 1, calls = listOf(CallEdge("com.acme.B", "step", "()V", false))),
                        methodProbe(1, 1, "com.acme.B", "step", "()V", 2, calls = listOf(CallEdge("com.acme.C", "leaf", "()V", false))),
                        methodProbe(1, 2, "com.acme.C", "leaf", "()V", 3),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L))),
        )

        val clusters = target.unreachedClusters()
        assertEquals(1, clusters.size)
        val cluster = clusters.single()
        assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind)
        assertEquals("com.acme.B", cluster.root.className)
        assertEquals("step", cluster.root.methodName)
        assertEquals(
            listOf("com.acme.B" to "step", "com.acme.C" to "leaf"),
            cluster.methods.map { it.className to it.methodName },
        )
        assertEquals(listOf("com.acme.B" to null, "com.acme.C" to null), cluster.wholeClasses.map { it.className to it.finding })
        assertEquals(emptyList(), cluster.members)
        assertEquals(2, cluster.membersTotal)
    }

    @Test
    fun `unreachedClusters reports an uncalled root for a never-hit method with no caller at all`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes = listOf(methodProbe(1, 0, "com.acme.D", "job", "()V", 1)),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        val clusters = target.unreachedClusters()
        assertEquals(1, clusters.size)
        val cluster = clusters.single()
        assertEquals(RootKind.UNCALLED, cluster.rootKind)
        assertEquals("com.acme.D", cluster.root.className)
        assertEquals(listOf("job"), cluster.methods.map { it.methodName })
        assertEquals(listOf("com.acme.D"), cluster.wholeClasses.map { it.className })
    }

    @Test
    fun `unreachedClusters reports no cluster for a function reference's body class or its target when the creator calls it`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.A",
                            "run",
                            "()I",
                            1,
                            calls =
                                listOf(
                                    CallEdge("com.acme.A\$run\$f\$1", "<init>", "(Ljava/lang/Object;)V", false),
                                    CallEdge("com.acme.A\$run\$f\$1", "invoke", "()Ljava/lang/Integer;", false),
                                ),
                        ),
                        methodProbe(
                            2,
                            0,
                            "com.acme.A\$run\$f\$1",
                            "invoke",
                            "()Ljava/lang/Integer;",
                            1,
                            calls = listOf(CallEdge("com.acme.A", "secret", "()I", false)),
                        ),
                        methodProbe(1, 1, "com.acme.A", "secret", "()I", 2),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L),
                    ProbeDelta(2, 0, ProbeKind.METHOD, 1L, 5L),
                    ProbeDelta(1, 1, ProbeKind.METHOD, 1L, 5L),
                ),
            ),
        )

        val clusters = target.unreachedClusters()
        assertTrue(clusters.none { it.root.className == "com.acme.A\$run\$f\$1" })
        assertTrue(clusters.none { it.root.className == "com.acme.A" && it.root.methodName == "secret" })
        assertTrue(
            clusters.none { cluster ->
                cluster.methods.any {
                    it.className == "com.acme.A\$run\$f\$1" || (it.className == "com.acme.A" && it.methodName == "secret")
                }
            },
        )
    }

    @Test
    fun `a virtual edge widens through classLocations to a never-hit override, a non-virtual edge does not`() {
        fun manifestWith(virtual: Boolean) =
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.A",
                            "run",
                            "()V",
                            1,
                            calls = listOf(CallEdge("com.acme.Svc", "charge", "()V", virtual = virtual)),
                        ),
                        methodProbe(3, 0, "com.acme.StripeSvc", "charge", "()V", 20),
                    ),
                classLocations = listOf(ClassLocation(3, "java.lang.Object", listOf("com.acme.Svc"))),
            )

        run {
            val target = startCollector()
            val exporter = exporterFor(target)
            exporter.exportManifest(manifestWith(virtual = true))
            exporter.exportDeltaBatch(
                DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L))),
            )

            val stripeCluster = target.unreachedClusters().single { it.root.className == "com.acme.StripeSvc" }
            assertEquals(RootKind.REACHED_FROM_HIT, stripeCluster.rootKind)
            assertEquals(listOf("com.acme.StripeSvc"), stripeCluster.methods.map { it.className })
        }

        run {
            val target = startCollector()
            val exporter = exporterFor(target)
            exporter.exportManifest(manifestWith(virtual = false))
            exporter.exportDeltaBatch(
                DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L))),
            )

            val stripeCluster = target.unreachedClusters().single { it.root.className == "com.acme.StripeSvc" }
            assertEquals(RootKind.UNCALLED, stripeCluster.rootKind)
        }
    }

    @Test
    fun `a call that resolves to a generated method continues along its edges, so a default reached only through a stub has its caller`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.Caller",
                            "call",
                            "(Lcom/acme/Greeter;)V",
                            1,
                            calls = listOf(CallEdge("com.acme.Greeter", "greet", "()V", virtual = true)),
                        ),
                        methodProbe(
                            2,
                            0,
                            "com.acme.GreeterImpl",
                            "greet",
                            "()V",
                            -1,
                            calls = listOf(CallEdge("com.acme.Greeter\$DefaultImpls", "greet", "(Lcom/acme/Greeter;)V", virtual = false)),
                            generatedBy = GeneratedBy.DEFAULT_IMPLS,
                        ),
                        methodProbe(
                            3,
                            0,
                            "com.acme.Greeter\$DefaultImpls",
                            "greet",
                            "(Lcom/acme/Greeter;)V",
                            5,
                            static = true,
                            calls = listOf(CallEdge("com.acme.Helper", "help", "()V", virtual = false)),
                        ),
                        methodProbe(4, 0, "com.acme.Helper", "help", "()V", 9),
                    ),
                classLocations =
                    listOf(
                        ClassLocation(2, "java.lang.Object", listOf("com.acme.Greeter")),
                        ClassLocation(3, "java.lang.Object", emptyList()),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 3L))),
        )

        val cluster = target.unreachedClusters().single()
        assertEquals("com.acme.Greeter\$DefaultImpls", cluster.root.className)
        assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind, "the default is reached through the stub, not uncalled")
        assertEquals(listOf("com.acme.Caller"), cluster.reachedFrom.map { it.className })
        assertEquals(setOf("com.acme.Greeter\$DefaultImpls", "com.acme.Helper"), cluster.methods.map { it.className }.toSet())
    }

    @Test
    fun `a hit generated method is a hit caller, so what it reaches roots its own cluster instead of joining a never-hit caller's`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.D",
                            "hashCode",
                            "()I",
                            -1,
                            calls = listOf(CallEdge("com.acme.Base", "hashCode", "()I", virtual = true)),
                            generatedBy = GeneratedBy.DATA_CLASS,
                        ),
                        methodProbe(2, 0, "com.acme.Sub", "hashCode", "()I", 4),
                        methodProbe(
                            3,
                            0,
                            "com.acme.C",
                            "audit",
                            "(Lcom/acme/D;)I",
                            7,
                            calls = listOf(CallEdge("com.acme.D", "hashCode", "()I", virtual = true)),
                        ),
                    ),
                classLocations = listOf(ClassLocation(2, "com.acme.Base", emptyList())),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 1000L))),
        )

        val clusters = target.unreachedClusters()
        val sub = clusters.single { it.root.className == "com.acme.Sub" }
        assertEquals(RootKind.REACHED_FROM_HIT, sub.rootKind)
        assertEquals(listOf("com.acme.D"), sub.reachedFrom.map { it.className })
        val audit = clusters.single { it.root.className == "com.acme.C" }
        assertEquals(listOf("com.acme.C"), audit.methods.map { it.className }, "the hit hashCode also calls Sub.hashCode")
    }

    @Test
    fun `a lookup looks through a chain of generated methods to the code at its end`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.Caller",
                            "call",
                            "(Lcom/acme/K;)V",
                            1,
                            calls = listOf(CallEdge("com.acme.K", "p", "()V", virtual = true)),
                        ),
                        methodProbe(
                            2,
                            0,
                            "com.acme.KImpl",
                            "p",
                            "()V",
                            -1,
                            calls = listOf(CallEdge("com.acme.K\$DefaultImpls", "p", "(Lcom/acme/K;)V", virtual = false)),
                            generatedBy = GeneratedBy.DEFAULT_IMPLS,
                        ),
                        methodProbe(
                            3,
                            0,
                            "com.acme.K\$DefaultImpls",
                            "p",
                            "(Lcom/acme/K;)V",
                            -1,
                            static = true,
                            calls = listOf(CallEdge("com.acme.I\$DefaultImpls", "p", "(Lcom/acme/I;)V", virtual = false)),
                            generatedBy = GeneratedBy.DEFAULT_IMPLS,
                        ),
                        methodProbe(4, 0, "com.acme.I\$DefaultImpls", "p", "(Lcom/acme/I;)V", 5, static = true),
                        methodProbe(4, 1, "com.acme.I\$DefaultImpls", "q", "(Lcom/acme/I;)V", 8, static = true),
                    ),
                classLocations = listOf(ClassLocation(2, "java.lang.Object", listOf("com.acme.K"))),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 2L), ProbeDelta(4, 1, ProbeKind.METHOD, 1L, 1L)),
            ),
        )

        val cluster = target.unreachedClusters().single()
        assertEquals("com.acme.I\$DefaultImpls", cluster.root.className)
        assertEquals("p", cluster.root.methodName)
        assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind, "reached through KImpl.p and K\$DefaultImpls.p, both generated")
        assertEquals(listOf("com.acme.Caller"), cluster.reachedFrom.map { it.className })
    }

    @Test
    fun `widening starts at the edge's owner, so a sibling subtype's override is never a target`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.A",
                            "run",
                            "()V",
                            1,
                            calls = listOf(CallEdge("com.acme.Left", "m", "()V", virtual = true)),
                        ),
                        methodProbe(2, 0, "com.acme.Base", "m", "()V", 5),
                        methodProbe(3, 0, "com.acme.Left", "m", "()V", 10),
                        methodProbe(4, 0, "com.acme.Right", "m", "()V", 15),
                        methodProbe(5, 0, "com.acme.LeftChild", "m", "()V", 30),
                    ),
                classLocations =
                    listOf(
                        ClassLocation(3, "com.acme.Base", emptyList()),
                        ClassLocation(4, "com.acme.Base", emptyList()),
                        ClassLocation(5, "com.acme.Left", emptyList()),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L))),
        )

        val byRoot = target.unreachedClusters().associateBy { it.root.className }
        assertEquals(RootKind.REACHED_FROM_HIT, byRoot.getValue("com.acme.Left").rootKind)
        assertEquals(RootKind.REACHED_FROM_HIT, byRoot.getValue("com.acme.LeftChild").rootKind)
        assertEquals(RootKind.UNCALLED, byRoot.getValue("com.acme.Right").rootKind)
        assertEquals(RootKind.UNCALLED, byRoot.getValue("com.acme.Base").rootKind)
    }

    @Test
    fun `a call into a class implies a call into its clinit, so the initialiser joins the cluster instead of rooting one`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.A",
                            "run",
                            "()V",
                            1,
                            calls = listOf(CallEdge("com.acme.B", "step", "()V", virtual = false)),
                        ),
                        methodProbe(
                            2,
                            0,
                            "com.acme.B",
                            "step",
                            "()V",
                            5,
                            calls = listOf(CallEdge("com.acme.Repo", "find", "()V", virtual = false)),
                        ),
                        methodProbe(3, 0, "com.acme.Repo", "find", "()V", 9),
                        methodProbe(
                            3,
                            1,
                            "com.acme.Repo",
                            "<clinit>",
                            "()V",
                            1,
                            calls = listOf(CallEdge("com.acme.Repo", "<init>", "()V", virtual = false)),
                        ),
                        methodProbe(3, 2, "com.acme.Repo", "<init>", "()V", 1),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L))),
        )

        val cluster = target.unreachedClusters().single()
        assertEquals("step", cluster.root.methodName)
        assertEquals(
            listOf("<init>", "find", "step"),
            cluster.methods.map { it.methodName }.sorted(),
            "Repo's constructor belongs to the cluster that first uses the class, and <clinit> is never listed",
        )
        assertEquals(
            ClassFinding.NEVER_INITIALIZED,
            cluster.wholeClasses.single { it.className == "com.acme.Repo" }.finding,
            "Repo's initialiser never ran, so the cluster holds the whole class with its finding",
        )
        assertEquals(3, cluster.membersTotal)
    }

    @Test
    fun `an edge to an inherited method resolves through the declaring supertype`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.Caller",
                            "run",
                            "()V",
                            1,
                            calls = listOf(CallEdge("com.acme.Sub", "inherited", "()V", virtual = true)),
                        ),
                        methodProbe(2, 0, "com.acme.Base", "inherited", "()V", 9),
                        methodProbe(3, 0, "com.acme.Sub", "<init>", "()V", 15),
                    ),
                classLocations = listOf(ClassLocation(3, "com.acme.Base", emptyList())),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 1L))),
        )

        val cluster = target.unreachedClusters().single { it.root.className == "com.acme.Base" }
        assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind)
        assertEquals(listOf("com.acme.Base" to "inherited"), cluster.methods.map { it.className to it.methodName })
    }

    @Test
    fun `a node whose callers sit in two clusters belongs to neither`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.H",
                            "start",
                            "()V",
                            1,
                            calls =
                                listOf(
                                    CallEdge("com.acme.R1", "step", "()V", false),
                                    CallEdge("com.acme.R2", "step", "()V", false),
                                ),
                        ),
                        methodProbe(1, 1, "com.acme.R1", "step", "()V", 2, calls = listOf(CallEdge("com.acme.S", "shared", "()V", false))),
                        methodProbe(1, 2, "com.acme.R2", "step", "()V", 3, calls = listOf(CallEdge("com.acme.S", "shared", "()V", false))),
                        methodProbe(1, 3, "com.acme.S", "shared", "()V", 4),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 1L))),
        )

        val clusters = target.unreachedClusters()
        val r1Cluster = clusters.single { it.root.className == "com.acme.R1" }
        val r2Cluster = clusters.single { it.root.className == "com.acme.R2" }
        assertEquals(listOf("com.acme.R1"), r1Cluster.methods.map { it.className })
        assertEquals(listOf("com.acme.R2"), r2Cluster.methods.map { it.className })
        assertTrue(clusters.none { it.root.className == "com.acme.S" || it.methods.any { m -> m.className == "com.acme.S" } })
    }

    @Test
    fun `a cycle of never-hit nodes with no outside caller has no root`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(1, 0, "com.acme.P", "loop", "()V", 1, calls = listOf(CallEdge("com.acme.Q", "loop", "()V", false))),
                        methodProbe(1, 1, "com.acme.Q", "loop", "()V", 2, calls = listOf(CallEdge("com.acme.P", "loop", "()V", false))),
                    ),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        assertTrue(target.unreachedClusters().isEmpty())
    }

    @Test
    fun `unreachedClusters attributes a chain into never-loaded classes from a complete static baseline`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(1, 0, "com.acme.A", "run", "()V", 1, calls = listOf(CallEdge("com.acme.B", "helper", "()V", false))),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 2L))),
        )
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            "com.acme.B",
                            listOf(DeclaredMethod("helper", "()V", calls = listOf(CallEdge("com.acme.C", "leaf", "()V", false)))),
                        ),
                        DeclaredClass("com.acme.C", listOf(DeclaredMethod("leaf", "()V"))),
                    ),
                scannedAt = 1000L,
                chunkIndex = 0,
                chunkCount = 1,
            ),
        )

        val cluster = target.unreachedClusters().single { it.root.className == "com.acme.B" }
        assertEquals(RootKind.CLASS_FINDING, cluster.rootKind)
        assertEquals(ClassFinding.NEVER_LOADED, cluster.rootFinding)
        assertEquals("" to "", cluster.root.methodName to cluster.root.methodDescriptor)
        assertTrue(cluster.root.neverLoaded)
        assertEquals(listOf("com.acme.A" to "run"), cluster.reachedFrom.map { it.className to it.methodName })
        assertEquals(
            listOf("com.acme.B" to ClassFinding.NEVER_LOADED, "com.acme.C" to ClassFinding.NEVER_LOADED),
            cluster.wholeClasses.map { it.className to it.finding },
        )
        assertEquals(
            listOf("com.acme.B" to "helper", "com.acme.C" to "leaf"),
            cluster.methods.map { it.className to it.methodName },
        )
        assertTrue(cluster.methods.all { it.neverLoaded })
        assertTrue(cluster.methods.all { it.line == -1 })
        assertEquals(2, cluster.neverLoadedClasses)
    }

    @Test
    fun `unreachedClusters ignores an incomplete static baseline scan`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(1, 0, "com.acme.A", "run", "()V", 1, calls = listOf(CallEdge("com.acme.B", "helper", "()V", false))),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 2L))),
        )
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses = listOf(DeclaredClass("com.acme.B", listOf(DeclaredMethod("helper", "()V")))),
                scannedAt = 1000L,
                chunkIndex = 0,
                chunkCount = 2,
            ),
        )

        assertTrue(target.unreachedClusters().none { it.root.className == "com.acme.B" })
    }

    @Test
    fun `an edge into an inline method resolves to nothing since inline methods are never nodes`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(1, 0, "com.acme.A", "run", "()V", 1, calls = listOf(CallEdge("com.acme.B", "helper", "()V", false))),
                        ProbeLocation(2, 0, ProbeKind.METHOD, "com.acme.B", "helper", "()V", 9, null, inline = true),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 2L))),
        )

        assertTrue(target.unreachedClusters().none { c -> c.methods.any { it.className == "com.acme.B" } })
    }

    @Test
    fun `unreachedClusters never roots a cluster at a generated method, even a data class's copy that calls its own constructor`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(1, 0, ProbeKind.METHOD, "com.acme.Point", "<init>", "(ILjava/lang/String;)V", 1, null),
                        ProbeLocation(
                            1,
                            1,
                            ProbeKind.METHOD,
                            "com.acme.Point",
                            "copy",
                            "(ILjava/lang/String;)Lcom/acme/Point;",
                            2,
                            null,
                            generatedBy = GeneratedBy.DATA_CLASS,
                            calls = listOf(CallEdge("com.acme.Point", "<init>", "(ILjava/lang/String;)V", false)),
                        ),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 1L))),
        )

        assertTrue(target.unreachedClusters().isEmpty())
    }

    @Test
    fun `a class a sweep reported as unreported counts as loaded, and is listed on its own`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass("com.acme.Deflected", listOf(DeclaredMethod("m", "()V"))),
                        DeclaredClass("com.acme.Dead", listOf(DeclaredMethod("m", "()V"))),
                    ),
                scannedAt = 1000L,
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                unreportedClasses = listOf(UnreportedClass("com.acme.Deflected", 5L)),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        assertEquals(listOf("com.acme.Deflected"), target.unreportedClasses())
        assertEquals(listOf("com.acme.Dead"), target.neverLoaded())
    }

    @Test
    fun `a payload that does not decode is answered 400 on every endpoint`() {
        val target = startCollector()
        val client = HttpClient.newHttpClient()

        for (path in listOf("deltas", "manifest", "static-baseline")) {
            val request =
                HttpRequest
                    .newBuilder(URI.create("${target.exportUrl}/v1/otherlode/$path"))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(byteArrayOf(0x7f, 0x7f, 0x7f)))
                    .build()
            val response = client.send(request, HttpResponse.BodyHandlers.discarding())
            assertEquals(400, response.statusCode(), path)
        }
    }

    @Test
    fun `a loaded class's node takes its call edges from a complete baseline declaration too`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val edge = CallEdge("com.acme.B", "n", "()V", virtual = false)
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses = listOf(DeclaredClass("com.acme.A", listOf(DeclaredMethod("m", "()V", calls = listOf(edge))))),
                scannedAt = 1000L,
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(methodProbe(1, 0, "com.acme.A", "m", "()V", 1), methodProbe(2, 0, "com.acme.B", "n", "()V", 1)),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 1L))),
        )

        assertEquals(listOf(edge), target.callEdges("com.acme.A", "m"))
        val cluster = target.unreachedClusters().single()
        assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind)
        assertEquals("n", cluster.root.methodName)
    }

    @Test
    fun `a routine outcome is listed apart from never hit and roots no cluster`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        val site =
            BranchSite(
                siteIndex = 0,
                siteKey = null,
                line = 11,
                outcomes =
                    listOf(
                        BranchOutcome(0, BranchRole.TAKEN),
                        BranchOutcome(1, BranchRole.FALL_THROUGH, routine = RoutineKind.THROW_ONLY),
                    ),
            )
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.App",
                            "handle",
                            "()V",
                            10,
                            calls = listOf(CallEdge("com.acme.Audit", "record", "()V", virtual = false, guard = 1)),
                            branchSites = listOf(site),
                        ),
                        branchProbe(1, 1, "com.acme.App", "handle", "()V", 11, branchIndex = 0, siteIndex = 0),
                        branchProbe(1, 2, "com.acme.App", "handle", "()V", 11, branchIndex = 1, siteIndex = 0),
                        methodProbe(2, 0, "com.acme.Audit", "record", "()V", 3, static = true),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(resource, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L), ProbeDelta(1, 1, ProbeKind.BRANCH, 1L, 5L))),
        )

        assertEquals(listOf("record"), target.neverHit().map { it.methodName }, "the routine outcome is not a never-hit row")
        val routine = target.neverHitRoutineOutcomes().single()
        assertEquals(listOf<Any?>("handle", 1, RefRoutineKind.THROW_ONLY), listOf(routine.methodName, routine.branchIndex, routine.routine))
        val cluster = target.unreachedClusters().single()
        assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind)
        assertEquals("record", cluster.root.methodName)
    }

    @Test
    fun `a never-hit method that is an unread shape is listed apart from neverHit with its family`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(1, 0, "com.acme.Item", "hashCode", "()I", 4).copy(unreadShape = UnreadShape.CASE_CLASS),
                        methodProbe(1, 1, "com.acme.Item", "price", "()I", 8),
                    ),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        assertEquals(listOf("price"), target.neverHit().map { it.methodName })
        val unread = target.neverHitUnreadShapes().single()
        assertEquals(listOf<Any?>("hashCode", RefUnreadShape.CASE_CLASS), listOf(unread.methodName, unread.unreadShape))
        assertTrue(target.neverHitRoutineOutcomes().isEmpty())
    }

    @Test
    fun `a never-hit branch probe in an unread method is listed apart from neverHit`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(1, 0, "com.acme.Item", "hashCode", "()I", 4).copy(unreadShape = UnreadShape.CASE_CLASS),
                        branchProbe(1, 1, "com.acme.Item", "hashCode", "()I", 5, branchIndex = 0, siteIndex = 0)
                            .copy(unreadShape = UnreadShape.CASE_CLASS),
                        branchProbe(1, 2, "com.acme.Item", "hashCode", "()I", 5, branchIndex = 1, siteIndex = 0)
                            .copy(unreadShape = UnreadShape.CASE_CLASS),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(resource, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 3L), ProbeDelta(1, 1, ProbeKind.BRANCH, 1L, 3L))),
        )

        assertTrue(target.neverHit().isEmpty())
        val unread = target.neverHitUnreadShapes().single()
        assertEquals(
            listOf<Any?>(RefProbeKind.BRANCH, 1, RefUnreadShape.CASE_CLASS),
            listOf(unread.kind, unread.branchIndex, unread.unreadShape),
        )
    }

    @Test
    fun `an unread outcome is listed apart from neverHit and roots no cluster`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        val site =
            BranchSite(
                siteIndex = 0,
                siteKey = null,
                line = 11,
                outcomes =
                    listOf(
                        BranchOutcome(0, BranchRole.TAKEN),
                        BranchOutcome(1, BranchRole.FALL_THROUGH, unreadShape = UnreadShape.COROUTINE_MACHINERY),
                    ),
            )
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.App",
                            "handle",
                            "()V",
                            10,
                            calls = listOf(CallEdge("com.acme.Audit", "record", "()V", virtual = false, guard = 1)),
                            branchSites = listOf(site),
                        ),
                        branchProbe(1, 1, "com.acme.App", "handle", "()V", 11, branchIndex = 0, siteIndex = 0),
                        branchProbe(1, 2, "com.acme.App", "handle", "()V", 11, branchIndex = 1, siteIndex = 0),
                        methodProbe(2, 0, "com.acme.Audit", "record", "()V", 3, static = true),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(resource, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L), ProbeDelta(1, 1, ProbeKind.BRANCH, 1L, 5L))),
        )

        assertEquals(listOf("record"), target.neverHit().map { it.methodName }, "the unread outcome is not a never-hit row")
        val unread = target.neverHitUnreadShapes().single()
        assertEquals(
            listOf<Any?>("handle", 1, RefUnreadShape.COROUTINE_MACHINERY),
            listOf(unread.methodName, unread.branchIndex, unread.unreadShape),
        )
        assertTrue(target.neverHitRoutineOutcomes().isEmpty())
        val cluster = target.unreachedClusters().single()
        assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind, "the call the unread outcome guards starts at handle, which ran")
        assertEquals("record", cluster.root.methodName)
    }

    @Test
    fun `neverSupplied and alwaysSupplied abstain for an unread-shape target`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    methodProbe(1, 0, "com.acme.Point", "copy", "(II)Lcom/acme/Point;", 10).copy(unreadShape = UnreadShape.CASE_CLASS),
                    omissionProbe(1, 1, "com.acme.Point", "copy", "(II)Lcom/acme/Point;", 10, parameterIndex = 1, parameterName = "y")
                        .copy(unreadShape = UnreadShape.CASE_CLASS),
                    methodProbe(2, 0, "com.acme.Real", "go", "(II)V", 10),
                    omissionProbe(2, 1, "com.acme.Real", "go", "(II)V", 10, parameterIndex = 1, parameterName = "y"),
                ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(
                    ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 4L),
                    ProbeDelta(1, 1, ProbeKind.OPTIONAL_ARGUMENT, 1L, 4L),
                    ProbeDelta(2, 0, ProbeKind.METHOD, 1L, 4L),
                    ProbeDelta(2, 1, ProbeKind.OPTIONAL_ARGUMENT, 1L, 4L),
                ),
            ),
        )

        assertEquals(listOf("com.acme.Real"), target.neverSupplied().map { it.className }, "only the read target is judged")
        assertTrue(target.alwaysSupplied().isEmpty())
    }

    @Test
    fun `an unread-shape method is neither a cluster root nor a member`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.Item",
                            "hashCode",
                            "()I",
                            4,
                            calls = listOf(CallEdge("com.acme.Item", "tally", "()I", false)),
                        ).copy(unreadShape = UnreadShape.CASE_CLASS),
                        methodProbe(1, 1, "com.acme.Item", "tally", "()I", 6),
                        methodProbe(1, 2, "com.acme.Item", "live", "()I", 9),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(ProbeDelta(1, 1, ProbeKind.METHOD, 1L, 1L), ProbeDelta(1, 2, ProbeKind.METHOD, 1L, 1L)),
            ),
        )

        assertTrue(target.unreachedClusters().isEmpty(), "an uncalled unread method roots nothing")
        assertTrue(target.neverHit().isEmpty())
    }

    @Test
    fun `a call that resolves to an unread-shape method reaches what it calls`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.Caller",
                            "call",
                            "()V",
                            1,
                            calls = listOf(CallEdge("com.acme.Item", "hashCode", "()I", virtual = false)),
                        ),
                        methodProbe(
                            2,
                            0,
                            "com.acme.Item",
                            "hashCode",
                            "()I",
                            4,
                            calls = listOf(CallEdge("com.acme.Helper", "help", "()V", false)),
                        ).copy(unreadShape = UnreadShape.CASE_CLASS),
                        methodProbe(3, 0, "com.acme.Helper", "help", "()V", 9),
                        methodProbe(3, 1, "com.acme.Helper", "other", "()V", 12),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 2L), ProbeDelta(3, 1, ProbeKind.METHOD, 1L, 1L)),
            ),
        )

        val cluster = target.unreachedClusters().single()
        assertEquals("help", cluster.root.methodName)
        assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind)
        assertEquals(listOf("com.acme.Caller"), cluster.reachedFrom.map { it.className })
    }

    @Test
    fun `a hit unread-shape method is a hit caller, so what it reaches is reached from a hit`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.D",
                            "hashCode",
                            "()I",
                            4,
                            calls = listOf(CallEdge("com.acme.Base", "hashCode", "()I", true)),
                        ).copy(unreadShape = UnreadShape.CASE_CLASS),
                        methodProbe(2, 0, "com.acme.Sub", "hashCode", "()I", 4),
                    ),
                classLocations = listOf(ClassLocation(2, "com.acme.Base", emptyList())),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 1000L))),
        )

        val cluster = target.unreachedClusters().single()
        assertEquals("com.acme.Sub", cluster.root.className)
        assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind)
        assertEquals(listOf("com.acme.D"), cluster.reachedFrom.map { it.className })
    }

    @Test
    fun `neverLoaded treats a class of unread shapes plus its constructor as an all-generated class, not as never loaded`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            "com.acme.Item",
                            listOf(
                                DeclaredMethod("<init>", "(I)V"),
                                DeclaredMethod("hashCode", "()I", unreadShape = UnreadShape.CASE_CLASS),
                                DeclaredMethod("equals", "(Ljava/lang/Object;)Z", unreadShape = UnreadShape.CASE_CLASS),
                            ),
                        ),
                        DeclaredClass(
                            "com.acme.Facade",
                            listOf(DeclaredMethod("f", "()V", unreadShape = UnreadShape.MULTIFILE_FACADE)),
                        ),
                        DeclaredClass("com.acme.Dead", listOf(DeclaredMethod("m", "()V"))),
                    ),
                scannedAt = 1000L,
                chunkIndex = 0,
                chunkCount = 1,
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        assertEquals(listOf("com.acme.Dead", "com.acme.Item"), target.neverLoaded())
    }

    @Test
    fun `an unjudged constructor is never a root, is never listed, and is still reached through`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(1, 0, "com.acme.Util", "<init>", "()V", 3),
                        methodProbe(1, 1, "com.acme.Util", "format", "()V", 4, static = true),
                        methodProbe(1, 2, "com.acme.Util", "parse", "()V", 5, static = true),
                        methodProbe(2, 0, "com.acme.Dead", "<init>", "()V", 3),
                        methodProbe(2, 1, "com.acme.Dead", "only", "()V", 4, static = true),
                        methodProbe(
                            3,
                            0,
                            "com.acme.Factory",
                            "make",
                            "()V",
                            7,
                            calls = listOf(CallEdge("com.acme.Thing", "<init>", "()V", virtual = false)),
                            static = true,
                        ),
                        methodProbe(
                            4,
                            0,
                            "com.acme.Thing",
                            "<init>",
                            "()V",
                            9,
                            calls = listOf(CallEdge("com.acme.Helper", "build", "()V", virtual = false)),
                        ),
                        methodProbe(5, 0, "com.acme.Helper", "build", "()V", 11, static = true),
                    ),
            ),
        )
        exporter.exportDeltaBatch(DeltaBatch(resource, listOf(ProbeDelta(1, 2, ProbeKind.METHOD, 1L, 5L))))

        val clusters = target.unreachedClusters()

        assertEquals(
            listOf("com.acme.Dead.only", "com.acme.Factory.make", "com.acme.Util.format"),
            clusters.map { "${it.root.className}.${it.root.methodName}" }.sorted(),
        )
        val dead = clusters.single { it.root.className == "com.acme.Dead" }
        assertEquals(listOf("com.acme.Dead"), dead.wholeClasses.map { it.className })
        assertEquals(listOf("only"), dead.methods.map { it.methodName })
        val factory = clusters.single { it.root.className == "com.acme.Factory" }
        assertEquals(
            listOf("Factory.make", "Helper.build"),
            factory.methods
                .map {
                    "${it.className.substringAfterLast('.')}.${it.methodName}"
                }.sorted(),
        )
        assertTrue(clusters.flatMap { it.methods }.none { it.methodName == "<init>" }, "no constructor is listed")
    }

    @Test
    fun `an untaken outcome reaching only an unjudged constructor gives no cluster`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        val site = ifSite(siteIndex = 0, line = 11, takenIndex = 0, fallThroughIndex = 1, condition = "broken")
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.Svc",
                            "run",
                            "()V",
                            10,
                            calls = listOf(CallEdge("com.acme.MyEx", "<init>", "()V", virtual = false, guard = 1)),
                            branchSites = listOf(site),
                        ),
                        branchProbe(1, 1, "com.acme.Svc", "run", "()V", 11, branchIndex = 0, siteIndex = 0),
                        branchProbe(1, 2, "com.acme.Svc", "run", "()V", 11, branchIndex = 1, siteIndex = 0),
                        methodProbe(2, 0, "com.acme.MyEx", "<init>", "()V", 3),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(resource, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L), ProbeDelta(1, 1, ProbeKind.BRANCH, 1L, 5L))),
        )

        assertEquals(emptyList(), target.unreachedClusters())
    }

    @Test
    fun `an untaken outcome roots the cluster of the methods only it calls`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        val site = ifSite(siteIndex = 0, line = 11, takenIndex = 0, fallThroughIndex = 1, condition = "legacy")
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.App",
                            "handle",
                            "()V",
                            10,
                            calls =
                                listOf(
                                    CallEdge("com.acme.Legacy", "<init>", "()V", virtual = false, guard = 1),
                                    CallEdge("com.acme.Legacy", "apply", "()V", virtual = true, guard = 1),
                                ),
                            branchSites = listOf(site),
                        ),
                        branchProbe(1, 1, "com.acme.App", "handle", "()V", 11, branchIndex = 0, siteIndex = 0),
                        branchProbe(1, 2, "com.acme.App", "handle", "()V", 11, branchIndex = 1, siteIndex = 0),
                        methodProbe(2, 0, "com.acme.Legacy", "<init>", "()V", 3),
                        methodProbe(2, 1, "com.acme.Legacy", "apply", "()V", 4),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(resource, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L), ProbeDelta(1, 1, ProbeKind.BRANCH, 1L, 5L))),
        )

        val cluster = target.unreachedClusters().single()
        assertEquals(RootKind.UNTAKEN_OUTCOME, cluster.rootKind)
        assertEquals(
            listOf("com.acme.App", "handle", RefProbeKind.BRANCH, 1, 11),
            with(cluster.root) { listOf(className, methodName, kind, branchIndex, line) },
        )
        assertTrue(cluster.root in target.neverHit(), "the root is the same ref neverHit lists for the outcome")
        assertEquals(site, cluster.rootSite)
        assertEquals(listOf("com.acme.Legacy" to ClassFinding.NEVER_INSTANTIATED), cluster.wholeClasses.map { it.className to it.finding })
        assertEquals(listOf("<init>", "apply"), cluster.methods.map { it.methodName })
        assertTrue(cluster.methods.all { it.kind == RefProbeKind.METHOD })
        assertEquals(emptyList(), cluster.reachedFrom)
    }

    @Test
    fun `an untaken outcome nested in another joins the outer root's cluster instead of rooting one`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.App",
                            "handle",
                            "()V",
                            10,
                            calls =
                                listOf(
                                    CallEdge("com.acme.X", "run", "()V", false, guard = 1),
                                    CallEdge("com.acme.Y", "run", "()V", false, guard = 2),
                                    CallEdge("com.acme.Z", "run", "()V", false, guard = 3),
                                ),
                            branchSites =
                                listOf(
                                    ifSite(siteIndex = 0, line = 10, takenIndex = 0, fallThroughIndex = 1),
                                    ifSite(siteIndex = 1, line = 12, takenIndex = 2, fallThroughIndex = 3, guard = 1),
                                ),
                        ),
                        branchProbe(1, 1, "com.acme.App", "handle", "()V", 10, branchIndex = 0, siteIndex = 0),
                        branchProbe(1, 2, "com.acme.App", "handle", "()V", 10, branchIndex = 1, siteIndex = 0),
                        branchProbe(1, 3, "com.acme.App", "handle", "()V", 12, branchIndex = 2, siteIndex = 1),
                        branchProbe(1, 4, "com.acme.App", "handle", "()V", 12, branchIndex = 3, siteIndex = 1),
                        methodProbe(2, 0, "com.acme.X", "run", "()V", 1),
                        methodProbe(3, 0, "com.acme.Y", "run", "()V", 1),
                        methodProbe(4, 0, "com.acme.Z", "run", "()V", 1),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(resource, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L), ProbeDelta(1, 1, ProbeKind.BRANCH, 1L, 5L))),
        )

        val cluster = target.unreachedClusters().single()
        assertEquals(RootKind.UNTAKEN_OUTCOME, cluster.rootKind)
        assertEquals(1, cluster.root.branchIndex)
        assertEquals(listOf("com.acme.X", "com.acme.Y", "com.acme.Z"), cluster.methods.map { it.className })
    }

    @Test
    fun `a method called under two untaken outcomes belongs to neither cluster`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.App",
                            "handle",
                            "()V",
                            10,
                            calls =
                                listOf(
                                    CallEdge("com.acme.A", "run", "()V", false, guard = 1),
                                    CallEdge("com.acme.S", "shared", "()V", false, guard = 1),
                                    CallEdge("com.acme.B", "run", "()V", false, guard = 3),
                                    CallEdge("com.acme.S", "shared", "()V", false, guard = 3),
                                ),
                            branchSites =
                                listOf(
                                    ifSite(siteIndex = 0, line = 10, takenIndex = 0, fallThroughIndex = 1),
                                    ifSite(siteIndex = 1, line = 20, takenIndex = 2, fallThroughIndex = 3),
                                ),
                        ),
                        branchProbe(1, 1, "com.acme.App", "handle", "()V", 10, branchIndex = 0, siteIndex = 0),
                        branchProbe(1, 2, "com.acme.App", "handle", "()V", 10, branchIndex = 1, siteIndex = 0),
                        branchProbe(1, 3, "com.acme.App", "handle", "()V", 20, branchIndex = 2, siteIndex = 1),
                        branchProbe(1, 4, "com.acme.App", "handle", "()V", 20, branchIndex = 3, siteIndex = 1),
                        methodProbe(2, 0, "com.acme.A", "run", "()V", 1),
                        methodProbe(3, 0, "com.acme.B", "run", "()V", 1),
                        methodProbe(4, 0, "com.acme.S", "shared", "()V", 1),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                resource,
                listOf(
                    ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L),
                    ProbeDelta(1, 1, ProbeKind.BRANCH, 1L, 5L),
                    ProbeDelta(1, 3, ProbeKind.BRANCH, 1L, 5L),
                ),
            ),
        )

        val clusters = target.unreachedClusters()
        assertEquals(listOf(1, 3), clusters.map { it.root.branchIndex }.sortedBy { it })
        assertEquals(listOf("com.acme.A"), clusters.single { it.root.branchIndex == 1 }.methods.map { it.className })
        assertEquals(listOf("com.acme.B"), clusters.single { it.root.branchIndex == 3 }.methods.map { it.className })
        assertTrue(clusters.none { it.root.className == "com.acme.S" || it.methods.any { m -> m.className == "com.acme.S" } })
    }

    @Test
    fun `a reached-from-hit root names the methods with hits that call it`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(1, 0, "com.acme.H2", "run", "()V", 1, calls = listOf(CallEdge("com.acme.N", "step", "()V", false))),
                        methodProbe(2, 0, "com.acme.H1", "run", "()V", 1, calls = listOf(CallEdge("com.acme.N", "step", "()V", false))),
                        methodProbe(3, 0, "com.acme.N", "step", "()V", 1),
                        methodProbe(4, 0, "com.acme.P", "orphan", "()V", 1),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(resource, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 2L), ProbeDelta(2, 0, ProbeKind.METHOD, 1L, 2L))),
        )

        val clusters = target.unreachedClusters()
        val reached = clusters.single { it.root.className == "com.acme.N" }
        assertEquals(RootKind.REACHED_FROM_HIT, reached.rootKind)
        assertEquals(listOf("com.acme.H1" to "run", "com.acme.H2" to "run"), reached.reachedFrom.map { it.className to it.methodName })
        assertEquals(null, reached.rootSite)
        val uncalled = clusters.single { it.root.className == "com.acme.P" }
        assertEquals(RootKind.UNCALLED, uncalled.rootKind)
        assertEquals(emptyList(), uncalled.reachedFrom)
    }

    @Test
    fun `an untaken outcome with no method behind it gives no cluster`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.App",
                            "handle",
                            "()V",
                            10,
                            branchSites = listOf(ifSite(siteIndex = 0, line = 10, takenIndex = 0, fallThroughIndex = 1)),
                        ),
                        branchProbe(1, 1, "com.acme.App", "handle", "()V", 10, branchIndex = 0, siteIndex = 0),
                        branchProbe(1, 2, "com.acme.App", "handle", "()V", 10, branchIndex = 1, siteIndex = 0),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(resource, listOf(ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L), ProbeDelta(1, 1, ProbeKind.BRANCH, 1L, 5L))),
        )

        assertEquals(listOf(1), target.neverHit().map { it.branchIndex })
        assertTrue(target.unreachedClusters().isEmpty())
    }

    @Test
    fun `a callee behind a hit outcome, or behind a guard that names no outcome, is reached from hit`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(
                            1,
                            0,
                            "com.acme.App",
                            "handle",
                            "()V",
                            10,
                            calls =
                                listOf(
                                    CallEdge("com.acme.N", "step", "()V", false, guard = 0),
                                    CallEdge("com.acme.M", "step", "()V", false, guard = 9),
                                ),
                            branchSites = listOf(ifSite(siteIndex = 0, line = 10, takenIndex = 0, fallThroughIndex = 1)),
                        ),
                        branchProbe(1, 1, "com.acme.App", "handle", "()V", 10, branchIndex = 0, siteIndex = 0),
                        branchProbe(1, 2, "com.acme.App", "handle", "()V", 10, branchIndex = 1, siteIndex = 0),
                        methodProbe(2, 0, "com.acme.N", "step", "()V", 1),
                        methodProbe(3, 0, "com.acme.M", "step", "()V", 1),
                    ),
            ),
        )
        exporter.exportDeltaBatch(
            DeltaBatch(
                resource,
                listOf(
                    ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 5L),
                    ProbeDelta(1, 1, ProbeKind.BRANCH, 1L, 3L),
                    ProbeDelta(1, 2, ProbeKind.BRANCH, 1L, 2L),
                ),
            ),
        )

        val clusters = target.unreachedClusters()
        assertEquals(listOf("com.acme.M", "com.acme.N"), clusters.map { it.root.className }.sorted())
        for (cluster in clusters) {
            assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind)
            assertEquals(listOf("com.acme.App" to "handle"), cluster.reachedFrom.map { it.className to it.methodName })
        }
    }

    private fun collect(
        target: OtherlodeTestCollector,
        probes: List<ProbeLocation>,
        vararg hits: Pair<Int, Int>,
    ) {
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        exporter.exportManifest(watchedManifest(resource, probes))
        val kinds = probes.associate { (it.classId to it.probeIndex) to it.kind }
        exporter.exportDeltaBatch(DeltaBatch(resource, hits.map { (c, p) -> ProbeDelta(c, p, kinds.getValue(c to p), 1L, 1L) }))
    }

    @Test
    fun `a class two loaders define in one instance is judged once, with its copies' hits summed`() {
        val target = OtherlodeTestCollector.start()
        collector = target
        val clinit = "<clinit>"
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.Twice", clinit, "()V", 1, branchSites = listOf(ifSite(0, 2, 0, 1))),
                branchProbe(1, 1, "com.acme.Twice", clinit, "()V", 2, 0, 0),
                branchProbe(1, 2, "com.acme.Twice", clinit, "()V", 2, 1, 0),
                methodProbe(2, 0, "com.acme.Twice", clinit, "()V", 1, branchSites = listOf(ifSite(0, 2, 0, 1))),
                branchProbe(2, 1, "com.acme.Twice", clinit, "()V", 2, 0, 0),
                branchProbe(2, 2, "com.acme.Twice", clinit, "()V", 2, 1, 0),
                methodProbe(1, 3, "com.acme.Twice", "run", "()V", 5),
                methodProbe(2, 3, "com.acme.Twice", "run", "()V", 5),
            ),
            1 to 0,
            1 to 1,
            1 to 3,
        )

        assertEquals(listOf("Twice#<clinit>/1"), target.neverHit().filter { it.className == "com.acme.Twice" }.map { it.id() })
    }

    @Test
    fun `an initialiser slot at zero is no probe to judge and gives no finding`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.Slotted", "<clinit>", "()V", 1),
                initializerSlot(1, 1, "com.acme.Slotted", ProbeKind.INITIALIZER_RETURNED),
                initializerSlot(1, 2, "com.acme.Slotted", ProbeKind.INITIALIZER_THREW),
                methodProbe(1, 3, "com.acme.Slotted", "run", "()V", 5),
            ),
            1 to 0,
            1 to 3,
        )

        assertEquals(emptyList(), target.neverHit())
        assertEquals(emptyList(), target.neverInitialized())
        assertEquals(emptyList(), target.neverInstantiated())
    }

    private fun initializerSlot(
        classId: Int,
        probeIndex: Int,
        className: String,
        kind: ProbeKind,
    ) = ProbeLocation(classId, probeIndex, kind, className, "<clinit>", "()V", 1, null)

    private fun ProbeRef.id() =
        "${className.removePrefix("com.acme.")}#$methodName${if (kind == RefProbeKind.BRANCH) "/$branchIndex" else ""}"

    @Test
    fun `neverInitialized lists a loaded class whose initialiser never ran, and neverHit folds every method of it`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.Audit", "<clinit>", "()V", 1),
                methodProbe(1, 1, "com.acme.Audit", "<init>", "()V", 1),
                methodProbe(1, 2, "com.acme.Audit", "record", "()V", 3),
                branchProbe(1, 3, "com.acme.Audit", "record", "()V", 4, branchIndex = 0, siteIndex = 0),
                methodProbe(2, 0, "com.acme.Used", "<clinit>", "()V", 1),
                methodProbe(2, 1, "com.acme.Used", "<init>", "()V", 1),
                methodProbe(2, 2, "com.acme.Used", "other", "()V", 5),
            ),
            2 to 0,
            2 to 1,
        )

        val audit = target.neverInitialized().single()
        assertEquals("com.acme.Audit", audit.className)
        assertEquals(ClassFinding.NEVER_INITIALIZED, audit.finding)
        assertEquals(listOf("<init>", "record"), audit.methods, "<clinit> is a class state, never listed as a method")
        assertEquals(1, audit.instancesLoading)
        assertEquals(emptyList(), target.neverInstantiated(), "a never-initialised class is not also never instantiated")
        assertEquals(listOf("Used#other"), target.neverHit().map { it.id() })
    }

    @Test
    fun `neverInstantiated needs a constructor and an instance method, and folds only those and their branches`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.Printer", "<init>", "(I)V", 1),
                methodProbe(1, 1, "com.acme.Printer", "print", "()V", 3),
                branchProbe(1, 2, "com.acme.Printer", "print", "()V", 4, branchIndex = 0, siteIndex = 0),
                methodProbe(1, 3, "com.acme.Printer", "make", "()V", 6, static = true),
                branchProbe(1, 4, "com.acme.Printer", "make", "()V", 7, branchIndex = 1, siteIndex = 1),
                methodProbe(2, 0, "com.acme.Utils", "<init>", "()V", 1),
                methodProbe(2, 1, "com.acme.Utils", "name", "()V", 2, static = true),
                methodProbe(3, 0, "com.acme.Greeter", "greet", "()V", 1),
            ),
            1 to 3,
        )

        val printer = target.neverInstantiated().single()
        assertEquals("com.acme.Printer", printer.className)
        assertEquals(ClassFinding.NEVER_INSTANTIATED, printer.finding)
        assertEquals(listOf("<init>", "make", "print"), printer.methods)
        assertEquals(emptyList(), target.neverInitialized())
        assertEquals(
            listOf("Greeter#greet", "Printer#make/1", "Utils#name"),
            target.neverHit().map { it.id() },
            "a static method's branches stay out of a never-instantiated class's finding; a lone constructor is never a row",
        )
    }

    @Test
    fun `a Kotlin object is never initialised or holds no class finding, never never instantiated`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.Idle", "<clinit>", "()V", 1, calls = listOf(CallEdge("com.acme.Idle", "<init>", "()V", false))),
                methodProbe(1, 1, "com.acme.Idle", "<init>", "()V", 1),
                methodProbe(1, 2, "com.acme.Idle", "run", "()V", 2),
                methodProbe(2, 0, "com.acme.Busy", "<clinit>", "()V", 1, calls = listOf(CallEdge("com.acme.Busy", "<init>", "()V", false))),
                methodProbe(2, 1, "com.acme.Busy", "<init>", "()V", 1),
                methodProbe(2, 2, "com.acme.Busy", "run", "()V", 2),
                methodProbe(2, 3, "com.acme.Busy", "unused", "()V", 3),
            ),
            2 to 0,
            2 to 1,
            2 to 2,
        )

        assertEquals(listOf("com.acme.Idle"), target.neverInitialized().map { it.className })
        assertEquals(emptyList(), target.neverInstantiated())
        assertEquals(listOf("Busy#unused"), target.neverHit().map { it.id() })
    }

    @Test
    fun `neverHit lists a never-hit constructor only as an unused overload, and never a JvmOverloads forwarder`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.Money", "<init>", "(J)V", 1),
                methodProbe(1, 1, "com.acme.Money", "<init>", "(II)V", 2),
                methodProbe(1, 2, "com.acme.Money", "getAmount", "()D", 3),
                methodProbe(2, 0, "com.acme.Price", "<init>", "(DI)V", 1),
                methodProbe(2, 1, "com.acme.Price", "<init>", "(D)V", 1, generatedBy = GeneratedBy.JVM_OVERLOADS),
                methodProbe(2, 2, "com.acme.Price", "getAmount", "()D", 3),
            ),
            1 to 0,
            1 to 2,
            2 to 0,
            2 to 2,
        )

        val rows = target.neverHit()
        assertEquals(listOf("Money#<init>"), rows.map { it.id() })
        assertEquals("(II)V", rows.single().methodDescriptor)
    }

    @Test
    fun `a class finding roots a cluster only when it reaches beyond its own methods, and a cluster holding a class lists it whole`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.Audit", "<clinit>", "()V", 1),
                methodProbe(1, 1, "com.acme.Audit", "record", "()V", 2, static = true),
                methodProbe(2, 0, "com.acme.Printer", "<init>", "()V", 1),
                methodProbe(
                    2,
                    1,
                    "com.acme.Printer",
                    "print",
                    "()V",
                    2,
                    calls = listOf(CallEdge("com.acme.Helper", "format", "()V", false)),
                ),
                methodProbe(3, 0, "com.acme.Helper", "<init>", "()V", 1),
                methodProbe(3, 1, "com.acme.Helper", "format", "()V", 2),
            ),
            3 to 0,
        )

        val cluster = target.unreachedClusters().single()
        assertEquals(RootKind.CLASS_FINDING, cluster.rootKind)
        assertEquals(ClassFinding.NEVER_INSTANTIATED, cluster.rootFinding)
        assertEquals(listOf("com.acme.Printer", "", "", 0), with(cluster.root) { listOf(className, methodName, methodDescriptor, line) })
        assertFalse(cluster.root.neverLoaded)
        assertEquals(emptyList(), cluster.reachedFrom)
        assertEquals(
            listOf(
                WholeClass(
                    "com.acme.Printer",
                    ClassFinding.NEVER_INSTANTIATED,
                    cluster.methods.filter { it.className == "com.acme.Printer" },
                ),
            ),
            cluster.wholeClasses,
        )
        assertEquals(
            listOf("Printer#<init>", "Printer#print"),
            cluster.wholeClasses
                .single()
                .methods
                .map { it.id() },
        )
        assertEquals(listOf("Helper#format"), cluster.members.map { it.id() }, "Helper's constructor ran, so Helper is not whole")
        assertEquals(3, cluster.membersTotal)
    }

    @Test
    fun `a class finding a method with hits calls is a class root that names those callers`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.App", "run", "()V", 1, calls = listOf(CallEdge("com.acme.Audit", "record", "()V", false))),
                methodProbe(2, 0, "com.acme.Audit", "<clinit>", "()V", 1),
                methodProbe(
                    2,
                    1,
                    "com.acme.Audit",
                    "record",
                    "()V",
                    2,
                    static = true,
                    calls = listOf(CallEdge("com.acme.Sink", "write", "()V", false)),
                ),
                methodProbe(3, 0, "com.acme.Sink", "write", "()V", 1, static = true),
            ),
            1 to 0,
        )

        val cluster = target.unreachedClusters().single()
        assertEquals(RootKind.CLASS_FINDING, cluster.rootKind)
        assertEquals("com.acme.Audit", cluster.root.className)
        assertEquals(ClassFinding.NEVER_INITIALIZED, cluster.rootFinding)
        assertEquals(listOf("App#run"), cluster.reachedFrom.map { it.id() })
        assertEquals(
            listOf("com.acme.Audit" to ClassFinding.NEVER_INITIALIZED, "com.acme.Sink" to null),
            cluster.wholeClasses.map { it.className to it.finding },
        )
        assertEquals(listOf("Audit#record", "Sink#write"), cluster.methods.map { it.id() }, "<clinit> is never listed")
        assertEquals(2, cluster.membersTotal, "<clinit> is never counted")
    }

    @Test
    fun `a static method of a never-instantiated class stays a method node, and joining the class makes it whole`() {
        fun printer(printCallsMake: Boolean) =
            listOf(
                methodProbe(1, 0, "com.acme.Printer", "<init>", "()V", 1),
                methodProbe(
                    1,
                    1,
                    "com.acme.Printer",
                    "print",
                    "()V",
                    2,
                    calls = if (printCallsMake) listOf(CallEdge("com.acme.Printer", "make", "()V", false)) else emptyList(),
                ),
                methodProbe(1, 2, "com.acme.Printer", "make", "()V", 3, static = true),
            )

        run {
            val target = startCollector()
            collect(target, printer(printCallsMake = false))
            val cluster = target.unreachedClusters().single()
            assertEquals(RootKind.UNCALLED, cluster.rootKind)
            assertEquals("make", cluster.root.methodName)
            assertEquals(listOf("Printer#make"), cluster.members.map { it.id() })
            assertEquals(emptyList(), cluster.wholeClasses)
        }

        run {
            val target = startCollector()
            collect(target, printer(printCallsMake = true))
            val cluster = target.unreachedClusters().single()
            assertEquals(RootKind.CLASS_FINDING, cluster.rootKind)
            assertEquals(
                listOf("com.acme.Printer" to ClassFinding.NEVER_INSTANTIATED),
                cluster.wholeClasses.map { it.className to it.finding },
            )
            assertEquals(emptyList(), cluster.members)
            assertEquals(3, cluster.membersTotal)
        }
    }

    private fun creates(
        className: String,
        methodName: String,
    ) = CallEdge(className, methodName, "()V", virtual = false, kind = CallEdgeKind.CREATES)

    private fun lambdaProbe(
        classId: Int,
        probeIndex: Int,
        className: String,
        methodName: String,
        calls: List<CallEdge> = emptyList(),
    ) = methodProbe(classId, probeIndex, className, methodName, "()V", 9, calls = calls, static = true, lambdaBody = true)

    @Test
    fun `a lambda body in a never-instantiated class's instance method folds into the class, whose cluster is then not listed`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.Printer", "<init>", "()V", 1),
                methodProbe(1, 1, "com.acme.Printer", "print", "()V", 2, calls = listOf(creates("com.acme.Printer", "print\$lambda\$0"))),
                lambdaProbe(1, 2, "com.acme.Printer", "print\$lambda\$0"),
                branchProbe(1, 3, "com.acme.Printer", "print\$lambda\$0", "()V", 9, branchIndex = 0, siteIndex = 0),
            ),
        )

        assertEquals(listOf("com.acme.Printer"), target.neverInstantiated().map { it.className })
        assertEquals(emptyList(), target.neverHit(), "the static lambda body and its branch fold with print")
        assertEquals(emptyList(), target.unreachedClusters(), "the class cluster holds only the methods its finding folds")
    }

    @Test
    fun `a lambda body folds into the never-hit method that creates it, and a nested one folds with it`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.App", "run", "()V", 1),
                methodProbe(1, 1, "com.acme.App", "job", "()V", 2, calls = listOf(creates("com.acme.App", "job\$lambda\$0"))),
                lambdaProbe(1, 2, "com.acme.App", "job\$lambda\$0", calls = listOf(creates("com.acme.App", "job\$lambda\$0\$lambda\$1"))),
                lambdaProbe(1, 3, "com.acme.App", "job\$lambda\$0\$lambda\$1"),
            ),
            1 to 0,
        )

        assertEquals(listOf("App#job"), target.neverHit().map { it.id() })
    }

    @Test
    fun `a lambda body stays a row when a creator ran, even beside a creator that never did, or when no creator is known`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(
                    1,
                    0,
                    "com.acme.App",
                    "run",
                    "()V",
                    1,
                    calls = listOf(creates("com.acme.App", "shared"), creates("com.acme.App", "ran")),
                ),
                methodProbe(1, 1, "com.acme.App", "job", "()V", 2, calls = listOf(creates("com.acme.App", "shared"))),
                lambdaProbe(1, 2, "com.acme.App", "ran"),
                lambdaProbe(1, 3, "com.acme.App", "shared"),
                lambdaProbe(1, 4, "com.acme.App", "orphan"),
            ),
            1 to 0,
        )

        assertEquals(listOf("App#job", "App#orphan", "App#ran", "App#shared"), target.neverHit().map { it.id() })
    }

    private val overridesRunnable = OutsideCaller(OutsideCallerKind.OVERRIDES_METHOD, "java.lang.Runnable")

    @Test
    fun `a never-hit method with no in-scope caller and an outside caller roots a called-from-outside-scope cluster`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(1, 0, "com.acme.Task", "run", "()V", 4, outsideCaller = overridesRunnable),
                methodProbe(2, 0, "com.acme.Plain", "job", "()V", 4),
            ),
        )

        val clusters = target.unreachedClusters().associateBy { it.root.className }
        val outside = clusters.getValue("com.acme.Task")
        assertEquals(RootKind.CALLED_FROM_OUTSIDE_SCOPE, outside.rootKind)
        assertEquals(RefOutsideCaller(RefOutsideCallerKind.OVERRIDES_METHOD, "java.lang.Runnable"), outside.root.outsideCaller)
        assertEquals(RootKind.UNCALLED, clusters.getValue("com.acme.Plain").rootKind)
        assertEquals(null, clusters.getValue("com.acme.Plain").root.outsideCaller)
    }

    @Test
    fun `a method with an outside caller and a hit caller stays reached from hit`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(
                    1,
                    0,
                    "com.acme.App",
                    "main",
                    "()V",
                    1,
                    calls = listOf(CallEdge("com.acme.Task", "run", "()V", virtual = false)),
                ),
                methodProbe(2, 0, "com.acme.Task", "run", "()V", 4, outsideCaller = overridesRunnable),
            ),
            1 to 0,
        )

        val cluster = target.unreachedClusters().single()
        assertEquals(RootKind.REACHED_FROM_HIT, cluster.rootKind)
        assertEquals("com.acme.Task", cluster.root.className)
    }

    @Test
    fun `a marked method called only by a never-hit root is a member of that root's cluster`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(
                    1,
                    0,
                    "com.acme.Dead",
                    "start",
                    "()V",
                    1,
                    calls = listOf(CallEdge("com.acme.Task", "run", "()V", virtual = false)),
                ),
                methodProbe(1, 1, "com.acme.Dead", "other", "()V", 2),
                methodProbe(2, 0, "com.acme.Task", "run", "()V", 4, outsideCaller = overridesRunnable),
            ),
        )

        val clusters = target.unreachedClusters()
        val byRoot = clusters.associateBy { it.root.className + "#" + it.root.methodName }
        assertEquals(setOf("com.acme.Dead#start", "com.acme.Dead#other"), byRoot.keys)
        assertEquals(RootKind.UNCALLED, byRoot.getValue("com.acme.Dead#start").rootKind)
        assertTrue("com.acme.Task" in byRoot.getValue("com.acme.Dead#start").methods.map { it.className })
    }

    @Test
    fun `ProbeRef outsideCaller is set on neverHit method rows and is null for branch rows`() {
        val target = startCollector()
        collect(
            target,
            listOf(
                methodProbe(
                    1,
                    0,
                    "com.acme.Task",
                    "run",
                    "()V",
                    4,
                    outsideCaller = OutsideCaller(OutsideCallerKind.CALLBACK_ANNOTATION, "com.acme.OnEvent"),
                ),
                methodProbe(1, 1, "com.acme.Task", "plain", "()V", 6),
                methodProbe(1, 2, "com.acme.Task", "<init>", "()V", 1),
                methodProbe(2, 0, "com.acme.Step", "go", "()V", 2, outsideCaller = overridesRunnable),
                branchProbe(2, 1, "com.acme.Step", "go", "()V", 3, branchIndex = 0, siteIndex = 0),
            ),
            1 to 2,
            2 to 0,
        )

        val rows = target.neverHit().associateBy { it.id() }
        assertEquals(
            RefOutsideCaller(RefOutsideCallerKind.CALLBACK_ANNOTATION, "com.acme.OnEvent"),
            rows.getValue("Task#run").outsideCaller,
        )
        assertEquals(null, rows.getValue("Task#plain").outsideCaller)
        assertEquals(null, rows.getValue("Step#go/0").outsideCaller)
    }

    @Test
    fun `an outside caller comes from the newest instance that has one when instances disagree`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                listOf(methodProbe(1, 0, "com.acme.Task", "run", "()V", 4, outsideCaller = overridesRunnable)),
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-2", null, "run-2"),
                listOf(methodProbe(1, 0, "com.acme.Task", "run", "()V", 4)),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-2", null, "run-2"), emptyList()))
        assertEquals(
            RefOutsideCaller(RefOutsideCallerKind.OVERRIDES_METHOD, "java.lang.Runnable"),
            target.neverHit().single().outsideCaller,
        )
    }

    @Test
    fun `failedToLoad lists a class a manifest named and no instance loaded, and neverLoaded leaves it out`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass("com.acme.Broken", listOf(DeclaredMethod("m", "()V"))),
                        DeclaredClass("com.acme.Dead", listOf(DeclaredMethod("m", "()V"))),
                    ),
                scannedAt = 1000L,
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                failedClasses = listOf(FailedClass("com.acme.Zed", 5L), FailedClass("com.acme.Broken", 5L)),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        assertEquals(listOf("com.acme.Broken", "com.acme.Zed"), target.failedToLoad())
        assertEquals(listOf("com.acme.Dead"), target.neverLoaded())
    }

    @Test
    fun `a class one instance failed to load and another loaded is in neither list`() {
        val target = startCollector()
        val exporter = exporterFor(target)
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                declaredClasses = listOf(DeclaredClass("com.acme.Mixed", listOf(DeclaredMethod("m", "()V")))),
                scannedAt = 1000L,
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-1", null, "run-1"),
                emptyList(),
                failedClasses = listOf(FailedClass("com.acme.Mixed", 5L)),
            ),
        )
        exporter.exportManifest(
            watchedManifest(
                ResourceAttributes("svc", null, "i-2", null, "run-2"),
                listOf(methodProbe(1, 0, "com.acme.Mixed", "m", "()V", 3)),
            ),
        )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-1", null, "run-1"), emptyList()))
        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("svc", null, "i-2", null, "run-2"), emptyList()))
        assertEquals(emptyList(), target.failedToLoad())
        assertEquals(emptyList(), target.neverLoaded())
    }

    private fun probeOutcomeScenario(threw: Boolean): OtherlodeTestCollector {
        val target = startCollector()
        val exporter = exporterFor(target)
        val resource = ResourceAttributes("svc", null, "i-1", null, "run-1")
        val site = ifSite(siteIndex = 0, line = 11, takenIndex = 0, fallThroughIndex = 1, condition = "legacy")
        exporter.exportManifest(
            watchedManifest(
                resource,
                probes =
                    listOf(
                        methodProbe(1, 3, "com.acme.App", "<clinit>", "()V", 9),
                        ProbeLocation(1, 4, ProbeKind.INITIALIZER_RETURNED, "com.acme.App", "<clinit>", "()V", 9, null),
                        ProbeLocation(1, 5, ProbeKind.INITIALIZER_THREW, "com.acme.App", "<clinit>", "()V", 9, null),
                        methodProbe(
                            1,
                            0,
                            "com.acme.App",
                            "handle",
                            "()V",
                            10,
                            calls = listOf(CallEdge("com.acme.Legacy", "apply", "()V", virtual = false, guard = 1)),
                            branchSites = listOf(site),
                        ),
                        branchProbe(1, 1, "com.acme.App", "handle", "()V", 11, branchIndex = 0, siteIndex = 0),
                        branchProbe(1, 2, "com.acme.App", "handle", "()V", 11, branchIndex = 1, siteIndex = 0),
                        methodProbe(2, 0, "com.acme.Legacy", "apply", "()V", 4, static = true),
                        methodProbe(2, 1, "com.acme.Legacy", "ok", "()V", 5, static = true),
                    ),
                classLocations = listOf(ClassLocation(1, null, emptyList()), ClassLocation(2, null, emptyList())),
                classesFailedToInitialize =
                    if (threw) {
                        listOf(ClassFailedToInitialize("com.acme.App", InitializationFailure.STATIC_INITIALIZER_THREW, 1L))
                    } else {
                        emptyList()
                    },
            ),
        )
        val deltas =
            listOf(
                ProbeDelta(1, 3, ProbeKind.METHOD, 1L, 1L),
                ProbeDelta(1, 0, ProbeKind.METHOD, 1L, 1L),
                ProbeDelta(1, 1, ProbeKind.BRANCH, 1L, 1L),
                ProbeDelta(2, 1, ProbeKind.METHOD, 1L, 1L),
            ) + if (threw) listOf(ProbeDelta(1, 5, ProbeKind.INITIALIZER_THREW, 1L, 1L)) else emptyList()
        exporter.exportDeltaBatch(DeltaBatch(resource, deltas))
        return target
    }

    @Test
    fun `an untaken outcome in a class whose initialiser is still running is no cluster root`() {
        val clusters = probeOutcomeScenario(threw = false).unreachedClusters()

        assertTrue(clusters.none { it.root.className == "com.acme.App" }, clusters.toString())
    }

    @Test
    fun `an untaken outcome in a class that failed to initialise is no cluster root`() {
        val clusters = probeOutcomeScenario(threw = true).unreachedClusters()

        assertTrue(clusters.none { it.root.className == "com.acme.App" }, clusters.toString())
    }
}
