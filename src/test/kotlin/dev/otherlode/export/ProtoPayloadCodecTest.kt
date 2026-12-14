package dev.otherlode.export

import com.google.protobuf.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.otherlode.proto.BodyKind as ProtoBodyKind
import dev.otherlode.proto.BranchOutcome as ProtoBranchOutcome
import dev.otherlode.proto.BranchRole as ProtoBranchRole
import dev.otherlode.proto.BranchSite as ProtoBranchSite
import dev.otherlode.proto.CallEdge as ProtoCallEdge
import dev.otherlode.proto.CallEdgeKind as ProtoCallEdgeKind
import dev.otherlode.proto.ClassFailedToInitialize as ProtoClassFailedToInitialize
import dev.otherlode.proto.ClassListing as ProtoClassListing
import dev.otherlode.proto.ClassLocation as ProtoClassLocation
import dev.otherlode.proto.ConditionPart as ProtoConditionPart
import dev.otherlode.proto.ConditionPartKind as ProtoConditionPartKind
import dev.otherlode.proto.DeclaredClass as ProtoDeclaredClass
import dev.otherlode.proto.DeclaredMethod as ProtoDeclaredMethod
import dev.otherlode.proto.DeltaBatch as ProtoDeltaBatch
import dev.otherlode.proto.DependencyDiscoverySource as ProtoDependencyDiscoverySource
import dev.otherlode.proto.DependencyIdentity as ProtoDependencyIdentity
import dev.otherlode.proto.DependencyIdentitySource as ProtoDependencyIdentitySource
import dev.otherlode.proto.DependencyLocation as ProtoDependencyLocation
import dev.otherlode.proto.DisabledEndpointModuleKind as ProtoDisabledEndpointModuleKind
import dev.otherlode.proto.EndpointDiscoverySource as ProtoEndpointDiscoverySource
import dev.otherlode.proto.EndpointLocation as ProtoEndpointLocation
import dev.otherlode.proto.EndpointTemplateKind as ProtoEndpointTemplateKind
import dev.otherlode.proto.ExternalClass as ProtoExternalClass
import dev.otherlode.proto.GeneratedBy as ProtoGeneratedBy
import dev.otherlode.proto.GoKind as ProtoGoKind
import dev.otherlode.proto.GoPackage as ProtoGoPackage
import dev.otherlode.proto.InitializationFailure as ProtoInitializationFailure
import dev.otherlode.proto.KotlinKind as ProtoKotlinKind
import dev.otherlode.proto.OutsideCaller as ProtoOutsideCaller
import dev.otherlode.proto.OutsideCallerKind as ProtoOutsideCallerKind
import dev.otherlode.proto.ProbeDelta as ProtoProbeDelta
import dev.otherlode.proto.ProbeKind as ProtoProbeKind
import dev.otherlode.proto.ProbeLocation as ProtoProbeLocation
import dev.otherlode.proto.ProbeManifest as ProtoProbeManifest
import dev.otherlode.proto.ResourceAttributes as ProtoResourceAttributes
import dev.otherlode.proto.RoutineKind as ProtoRoutineKind
import dev.otherlode.proto.SbomComponent as ProtoSbomComponent
import dev.otherlode.proto.SbomMatch as ProtoSbomMatch
import dev.otherlode.proto.SbomReport as ProtoSbomReport
import dev.otherlode.proto.SbomScope as ProtoSbomScope
import dev.otherlode.proto.SbomState as ProtoSbomState
import dev.otherlode.proto.StaticBaseline as ProtoStaticBaseline
import dev.otherlode.proto.UnprobedClass as ProtoUnprobedClass
import dev.otherlode.proto.UnreadShape as ProtoUnreadShape

class ProtoPayloadCodecTest {
    @Test
    fun `encodes a delta batch that round-trips through the generated protobuf schema`() {
        val batch =
            DeltaBatch(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                deltas =
                    listOf(
                        ProbeDelta(classId = 0, probeIndex = 1, kind = ProbeKind.METHOD, firstSeenAt = 1000L, hitsTotal = 5L),
                        ProbeDelta(classId = 0, probeIndex = 2, kind = ProbeKind.BRANCH, firstSeenAt = 1200L, hitsTotal = 1L),
                    ),
            )

        val decoded = ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(batch))

        assertEquals("checkout", decoded.resource.serviceName)
        assertEquals("1.0.0", decoded.resource.serviceVersion)
        assertEquals("instance-1", decoded.resource.serviceInstanceId)
        assertEquals("prod", decoded.resource.environment)
        assertEquals(2, decoded.deltasList.size)
        assertEquals(0, decoded.deltasList[0].classId)
        assertEquals(1, decoded.deltasList[0].probeIndex)
        assertEquals(ProtoProbeKind.METHOD, decoded.deltasList[0].kind)
        assertEquals(1000L, decoded.deltasList[0].firstSeenAt)
        assertEquals(5L, decoded.deltasList[0].hitsTotal)
        assertEquals(ProtoProbeKind.BRANCH, decoded.deltasList[1].kind)
    }

    @Test
    fun `omits optional resource fields when null`() {
        val batch =
            DeltaBatch(
                resource =
                    ResourceAttributes(
                        "checkout",
                        serviceVersion = null,
                        serviceInstanceId = "i-1",
                        environment = null,
                        runId = "run-1",
                    ),
                deltas = emptyList(),
            )

        val decoded = ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(batch))

        assertFalse(decoded.resource.hasServiceVersion())
        assertFalse(decoded.resource.hasEnvironment())
        assertTrue(decoded.deltasList.isEmpty())
    }

    @Test
    fun `a service namespace round-trips when set and stays absent when null`() {
        val named = ResourceAttributes("checkout", null, "i-1", null, "run-1", serviceNamespace = "shop")
        val unnamed = ResourceAttributes("checkout", null, "i-1", null, "run-1", serviceNamespace = null)

        val namedWire = ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(DeltaBatch(named, emptyList())))
        assertTrue(namedWire.resource.hasServiceNamespace())
        assertEquals("shop", namedWire.resource.serviceNamespace)
        assertEquals(named, ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(DeltaBatch(named, emptyList()))).resource)

        val unnamedWire = ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(DeltaBatch(unnamed, emptyList())))
        assertFalse(unnamedWire.resource.hasServiceNamespace())
        assertEquals(unnamed, ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(DeltaBatch(unnamed, emptyList()))).resource)
    }

    @Test
    fun `the test-run flag round-trips on every payload and is false by default`() {
        val testRun = ResourceAttributes("checkout", null, "i-1", "test", "run-1", testRun = true)
        val production = ResourceAttributes("checkout", null, "i-1", null, "run-1")

        assertTrue(ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(DeltaBatch(testRun, emptyList()))).resource.testRun)
        assertFalse(ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(DeltaBatch(production, emptyList()))).resource.testRun)
        assertEquals(testRun, ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(DeltaBatch(testRun, emptyList()))).resource)
        assertTrue(ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(ProbeManifest(testRun, emptyList()))).resource.testRun)
        assertEquals(testRun, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(ProbeManifest(testRun, emptyList()))).resource)
        val baseline = StaticBaseline(resource = testRun, declaredClasses = emptyList(), scannedAt = 1000L)
        assertTrue(ProtoStaticBaseline.parseFrom(ProtoPayloadCodec.encode(baseline)).resource.testRun)
        assertEquals(testRun, ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline)).resource)
    }

    @Test
    fun `the flush interval round-trips on the resource and is zero by default`() {
        val resource = ResourceAttributes("checkout", null, "i-1", null, "run-1", flushIntervalSeconds = 60)
        val batch = DeltaBatch(resource, emptyList())

        assertEquals(60, ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(batch)).resource.flushIntervalSeconds)
        assertEquals(resource, ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch)).resource)
        assertEquals(0, ResourceAttributes("checkout", null, "i-1", null, "run-1").flushIntervalSeconds)
    }

    @Test
    fun `a class listing round-trips with its include rules and chunk position`() {
        val listing =
            ClassListing(
                resource = ResourceAttributes("checkout", null, "i-1", null, "run-1", flushIntervalSeconds = 30),
                classNames = listOf("com.acme.A", "com.acme.B"),
                includeRules = IncludeRules(listOf("com.acme"), listOf("com.acme.generated")),
                listedAt = 1234L,
                chunkIndex = 1,
                chunkCount = 3,
            )

        val proto = ProtoClassListing.parseFrom(ProtoPayloadCodec.encode(listing))

        assertEquals(listOf("com.acme.A", "com.acme.B"), proto.classNamesList)
        assertEquals(listOf("com.acme"), proto.includeRules.includePackagesList)
        assertEquals(listOf("com.acme.generated"), proto.includeRules.excludePackagesList)
        assertEquals(1, proto.chunkIndex)
        assertEquals(3, proto.chunkCount)
        assertEquals(listing, ProtoPayloadCodec.decodeClassListing(ProtoPayloadCodec.encode(listing)))
    }

    @Test
    fun `a static baseline carries its include rules when set and none when null`() {
        val resource = ResourceAttributes("checkout", null, "i-1", null, "run-1")
        val withRules =
            StaticBaseline(resource, declaredClasses = emptyList(), scannedAt = 1L, includeRules = IncludeRules(listOf("com.acme")))
        val without = StaticBaseline(resource, declaredClasses = emptyList(), scannedAt = 1L)

        assertTrue(ProtoStaticBaseline.parseFrom(ProtoPayloadCodec.encode(withRules)).hasIncludeRules())
        assertEquals(withRules, ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(withRules)))
        assertFalse(ProtoStaticBaseline.parseFrom(ProtoPayloadCodec.encode(without)).hasIncludeRules())
        assertEquals(without, ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(without)))
    }

    @Test
    fun `a probe manifest carries the service namespace`() {
        val manifest = ProbeManifest(ResourceAttributes("checkout", null, "i-1", null, "run-1", serviceNamespace = "shop"), emptyList())

        val decoded = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertEquals("shop", decoded.resource.serviceNamespace)
    }

    @Test
    fun `encodes a probe manifest that round-trips through the generated protobuf schema`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "()V",
                            line = 10,
                            branchIndex = null,
                        ),
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 1,
                            kind = ProbeKind.BRANCH,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "()V",
                            line = 12,
                            branchIndex = 3,
                        ),
                    ),
            )

        val decoded = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertEquals("checkout", decoded.resource.serviceName)
        assertTrue(decoded.resource.hasServiceVersion())
        assertEquals("1.0.0", decoded.resource.serviceVersion)
        assertEquals("run-1", decoded.resource.runId)
        assertEquals(2, decoded.probesList.size)
        assertFalse(decoded.probesList[0].hasBranchIndex())
        assertTrue(decoded.probesList[1].hasBranchIndex())
        assertEquals(3, decoded.probesList[1].branchIndex)
        assertEquals(ProtoProbeKind.BRANCH, decoded.probesList[1].kind)
    }

    @Test
    fun `a delta batch and a manifest round-trip their payload sequence and pending-since time`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")
        val batch = DeltaBatch(resource, emptyList(), payloadSequence = 7L, countsPendingSince = 1_700_000_000_123L)
        val manifest = ProbeManifest(resource, emptyList(), payloadSequence = 8L, countsPendingSince = 1_700_000_000_456L)

        val protoBatch = ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(batch))
        val protoManifest = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertEquals(7L, protoBatch.payloadSequence)
        assertEquals(1_700_000_000_123L, protoBatch.countsPendingSince)
        assertEquals(8L, protoManifest.payloadSequence)
        assertEquals(1_700_000_000_456L, protoManifest.countsPendingSince)
        assertEquals(batch, ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch)))
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
    }

    @Test
    fun `a delta batch round-trips flushComplete true and false`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")

        for (value in listOf(true, false)) {
            val batch = DeltaBatch(resource, emptyList(), flushComplete = value)

            assertEquals(value, ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(batch)).flushComplete)
            assertEquals(batch, ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch)))
        }
    }

    @Test
    fun `flushComplete defaults to false and the widest weight of a batch includes it`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")
        val batch = DeltaBatch(resource, emptyList())
        val widest =
            batch.copy(
                resource = resource.copy(manifestConfirmed = true),
                finalFlush = true,
                flushComplete = true,
                payloadSequence = Long.MAX_VALUE,
                countsPendingSince = Long.MAX_VALUE,
                starting = true,
            )

        assertFalse(batch.flushComplete)
        assertEquals(ProtoPayloadCodec.encode(widest).size.toLong(), ProtoPayloadCodec.weightOf(batch).bytes)
    }

    @Test
    fun `the weight of every payload kind bounds the payload once manifestConfirmed is set`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")
        val confirmed = resource.copy(manifestConfirmed = true)
        val rules = IncludeRules(listOf("com.example"))

        fun check(
            unconfirmed: PayloadWeight,
            confirmedWeight: PayloadWeight,
            sent: Int,
            sentUnconfirmed: Int,
        ) {
            assertEquals(confirmedWeight, unconfirmed)
            assertTrue(unconfirmed.bytes >= sent)
            assertTrue(sent > sentUnconfirmed)
        }
        check(
            ProtoPayloadCodec.weightOf(DeltaBatch(resource, emptyList())),
            ProtoPayloadCodec.weightOf(DeltaBatch(confirmed, emptyList())),
            ProtoPayloadCodec.encode(DeltaBatch(confirmed, emptyList())).size,
            ProtoPayloadCodec.encode(DeltaBatch(resource, emptyList())).size,
        )
        check(
            ProtoPayloadCodec.weightOf(ProbeManifest(resource, emptyList())),
            ProtoPayloadCodec.weightOf(ProbeManifest(confirmed, emptyList())),
            ProtoPayloadCodec.encode(ProbeManifest(confirmed, emptyList())).size,
            ProtoPayloadCodec.encode(ProbeManifest(resource, emptyList())).size,
        )
        check(
            ProtoPayloadCodec.weightOf(StaticBaseline(resource, emptyList(), scannedAt = 1L)),
            ProtoPayloadCodec.weightOf(StaticBaseline(confirmed, emptyList(), scannedAt = 1L)),
            ProtoPayloadCodec.encode(StaticBaseline(confirmed, emptyList(), scannedAt = 1L)).size,
            ProtoPayloadCodec.encode(StaticBaseline(resource, emptyList(), scannedAt = 1L)).size,
        )
        check(
            ProtoPayloadCodec.weightOf(ClassListing(resource, emptyList(), rules, 1L)),
            ProtoPayloadCodec.weightOf(ClassListing(confirmed, emptyList(), rules, 1L)),
            ProtoPayloadCodec.encode(ClassListing(confirmed, emptyList(), rules, 1L)).size,
            ProtoPayloadCodec.encode(ClassListing(resource, emptyList(), rules, 1L)).size,
        )
    }

    @Test
    fun `payload sequence and pending-since time default to zero`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")

        assertEquals(0L, DeltaBatch(resource, emptyList()).payloadSequence)
        assertEquals(0L, DeltaBatch(resource, emptyList()).countsPendingSince)
        assertEquals(0L, ProbeManifest(resource, emptyList()).payloadSequence)
        assertEquals(0L, ProbeManifest(resource, emptyList()).countsPendingSince)
    }

    @Test
    fun `omits optional manifest service version and probe branch index when null`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = emptyList(),
            )

        val decoded = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertFalse(decoded.resource.hasServiceVersion())
    }

    @Test
    fun `decodes a delta batch back into the same values it was encoded from`() {
        val batch =
            DeltaBatch(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                deltas =
                    listOf(
                        ProbeDelta(classId = 0, probeIndex = 1, kind = ProbeKind.METHOD, firstSeenAt = 1000L, hitsTotal = 5L),
                        ProbeDelta(classId = 0, probeIndex = 2, kind = ProbeKind.BRANCH, firstSeenAt = 1200L, hitsTotal = 1L),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch))

        assertEquals(batch, decoded)
    }

    @Test
    fun `decodes a delta batch with null optional resource fields`() {
        val batch =
            DeltaBatch(
                resource =
                    ResourceAttributes(
                        "checkout",
                        serviceVersion = null,
                        serviceInstanceId = "i-1",
                        environment = null,
                        runId = "run-1",
                    ),
                deltas = emptyList(),
            )

        val decoded = ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch))

        assertEquals(batch, decoded)
    }

    @Test
    fun `a delta batch's final flush flag round-trips through the wire, both ways`() {
        val finalBatch =
            DeltaBatch(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                deltas = emptyList(),
                finalFlush = true,
            )
        val scheduledBatch = finalBatch.copy(finalFlush = false)

        assertTrue(ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(finalBatch)).finalFlush)
        assertFalse(ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(scheduledBatch)).finalFlush)
        assertEquals(finalBatch, ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(finalBatch)))
        assertEquals(scheduledBatch, ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(scheduledBatch)))
    }

    @Test
    fun `a delta batch with no final flush field set decodes as false, matching an old payload`() {
        val wireBytes = ProtoDeltaBatch.newBuilder().build().toByteArray()

        val decoded = ProtoPayloadCodec.decodeDeltaBatch(wireBytes)

        assertFalse(decoded.finalFlush)
    }

    @Test
    fun `decodes a probe manifest back into the same values it was encoded from, including skipped classes`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "()V",
                            line = 10,
                            branchIndex = null,
                        ),
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 1,
                            kind = ProbeKind.BRANCH,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "()V",
                            line = 12,
                            branchIndex = 3,
                        ),
                    ),
                skippedClasses =
                    listOf(
                        SkippedClass(
                            className = "com.example.Skipped",
                            reason = "annotation not supported on TYPE",
                            skippedAt = 1000L,
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
    }

    @Test
    fun `decodes a probe manifest with a null service version`() {
        val manifest = ProbeManifest(resource = ResourceAttributes("checkout", null, "", null, "run-1"), probes = emptyList())

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
    }

    @Test
    fun `a probe manifest's resource round-trips through the wire, run id included`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                probes = emptyList(),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"), decoded.resource)
        assertEquals(manifest, decoded)
    }

    @Test
    fun `a delta batch's run id round-trips through the wire`() {
        val batch = DeltaBatch(ResourceAttributes("checkout", null, "instance-1", null, "run-1"), emptyList())

        assertEquals("run-1", ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(batch)).resource.runId)
        assertEquals("run-1", ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch)).resource.runId)
    }

    @Test
    fun `initializer slot kinds round-trip through the wire`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(ProbeKind.METHOD, ProbeKind.INITIALIZER_RETURNED, ProbeKind.INITIALIZER_THREW).mapIndexed { index, kind ->
                        ProbeLocation(0, index, kind, "com.example.Foo", "<clinit>", "()V", 1, null)
                    },
            )
        val delta = DeltaBatch(manifest.resource, listOf(ProbeDelta(0, 2, ProbeKind.INITIALIZER_THREW, 5L, 1L)))

        val wire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertEquals(
            listOf(ProtoProbeKind.METHOD, ProtoProbeKind.INITIALIZER_RETURNED, ProtoProbeKind.INITIALIZER_THREW),
            wire.probesList.map { it.kind },
        )
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
        assertEquals(delta, ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(delta)))
    }

    @Test
    fun `classes failed to initialize and the unplaced verification count round-trip through the manifest`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")
        val manifest =
            ProbeManifest(
                resource,
                emptyList(),
                classesFailedToInitialize =
                    listOf(
                        ClassFailedToInitialize("com.example.Boom", InitializationFailure.STATIC_INITIALIZER_THREW, 1_700_000_000_001L),
                        ClassFailedToInitialize("com.example.Bad", InitializationFailure.VERIFIER_REJECTED, 1_700_000_000_002L),
                    ),
                unplacedVerificationFailures = 3L,
            )

        val wire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertEquals(
            listOf(ProtoInitializationFailure.STATIC_INITIALIZER_THREW, ProtoInitializationFailure.VERIFIER_REJECTED),
            wire.classesFailedToInitializeList.map { it.reason },
        )
        assertEquals(3L, wire.unplacedVerificationFailures)
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
    }

    @Test
    fun `classes failed to initialize and the unplaced verification count default to none`() {
        val manifest = ProbeManifest(ResourceAttributes("checkout", "1.0.0", "", null, "run-1"), emptyList())

        assertEquals(emptyList(), manifest.classesFailedToInitialize)
        assertEquals(0L, manifest.unplacedVerificationFailures)
    }

    @Test
    fun `the verifier rejections watched flag round-trips through the manifest`() {
        val manifest =
            ProbeManifest(
                ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                emptyList(),
                verifierRejectionsWatched = true,
            )

        val wire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertTrue(wire.verifierRejectionsWatched)
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
    }

    @Test
    fun `starting round-trips through a delta batch and a manifest and defaults to false`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")
        val manifest = ProbeManifest(resource, emptyList(), starting = true)
        val batch = DeltaBatch(resource, emptyList(), starting = true)

        assertTrue(ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest)).starting)
        assertTrue(ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(batch)).starting)
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
        assertEquals(batch, ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch)))
        assertFalse(ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(ProbeManifest(resource, emptyList()))).starting)
    }

    @Test
    fun `the class listing blind flag round-trips through the manifest and defaults to false`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")
        val blind = ProbeManifest(resource, emptyList(), classListingBlind = true)

        assertTrue(ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(blind)).classListingBlind)
        assertEquals(blind, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(blind)))
        assertFalse(ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(ProbeManifest(resource, emptyList()))).classListingBlind)
    }

    @Test
    fun `the verifier rejections watched flag defaults to false`() {
        val manifest = ProbeManifest(ResourceAttributes("checkout", "1.0.0", "", null, "run-1"), emptyList())

        assertFalse(manifest.verifierRejectionsWatched)
        assertFalse(ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)).verifierRejectionsWatched)
    }

    @Test
    fun `an unspecified initialization failure on the wire is rejected`() {
        val wire =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addClassesFailedToInitialize(
                    ProtoClassFailedToInitialize
                        .newBuilder()
                        .setClassName("com.example.Boom")
                        .setReason(ProtoInitializationFailure.INITIALIZATION_FAILURE_UNSPECIFIED),
                ).build()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(wire.toByteArray()) }
    }

    @Test
    fun `an unrecognized initialization failure on the wire is rejected`() {
        val wire =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addClassesFailedToInitialize(
                    ProtoClassFailedToInitialize.newBuilder().setClassName("com.example.Boom").setReasonValue(99),
                ).build()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(wire.toByteArray()) }
    }

    @Test
    fun `a probe location's inline flag round-trips through the wire`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "()V",
                            line = 10,
                            branchIndex = null,
                            inline = true,
                        ),
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 1,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "baz",
                            methodDescriptor = "()V",
                            line = 20,
                            branchIndex = null,
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        assertTrue(decoded.probes.single { it.methodName == "bar" }.inline)
        assertFalse(decoded.probes.single { it.methodName == "baz" }.inline)
    }

    @Test
    fun `a probe location's generatedBy round-trips through the wire, every value`() {
        fun probeNamed(
            methodName: String,
            generatedBy: GeneratedBy,
        ) = ProbeLocation(
            classId = 0,
            probeIndex = 0,
            kind = ProbeKind.METHOD,
            className = "com.example.Foo",
            methodName = methodName,
            methodDescriptor = "()V",
            line = 10,
            branchIndex = null,
            generatedBy = generatedBy,
        )

        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        probeNamed("none", GeneratedBy.NONE),
                        probeNamed("values", GeneratedBy.ENUM),
                        probeNamed("copy", GeneratedBy.DATA_CLASS),
                        probeNamed("withBody", GeneratedBy.DEFAULT_IMPLS),
                        probeNamed("toString", GeneratedBy.RECORD),
                        probeNamed("format", GeneratedBy.JVM_OVERLOADS),
                        probeNamed("greet", GeneratedBy.MULTIFILE_FACADE),
                        probeNamed("canEqual", GeneratedBy.CASE_CLASS),
                        probeNamed("run", GeneratedBy.STATIC_FORWARDER),
                        probeNamed("writeReplace", GeneratedBy.SCALA_OBJECT),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        assertEquals(GeneratedBy.NONE, decoded.probes.single { it.methodName == "none" }.generatedBy)
        assertEquals(GeneratedBy.ENUM, decoded.probes.single { it.methodName == "values" }.generatedBy)
        assertEquals(GeneratedBy.DATA_CLASS, decoded.probes.single { it.methodName == "copy" }.generatedBy)
        assertEquals(GeneratedBy.DEFAULT_IMPLS, decoded.probes.single { it.methodName == "withBody" }.generatedBy)
        assertEquals(GeneratedBy.RECORD, decoded.probes.single { it.methodName == "toString" }.generatedBy)
        assertEquals(GeneratedBy.JVM_OVERLOADS, decoded.probes.single { it.methodName == "format" }.generatedBy)
        assertEquals(GeneratedBy.MULTIFILE_FACADE, decoded.probes.single { it.methodName == "greet" }.generatedBy)
        assertEquals(GeneratedBy.CASE_CLASS, decoded.probes.single { it.methodName == "canEqual" }.generatedBy)
        assertEquals(GeneratedBy.STATIC_FORWARDER, decoded.probes.single { it.methodName == "run" }.generatedBy)
        assertEquals(GeneratedBy.SCALA_OBJECT, decoded.probes.single { it.methodName == "writeReplace" }.generatedBy)
    }

    @Test
    fun `a probe location with no generatedBy set decodes as NONE, matching an old payload`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "()V",
                            line = 10,
                            branchIndex = null,
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(GeneratedBy.NONE, decoded.probes.single().generatedBy)
    }

    @Test
    fun `an optional argument probe's parameter fields round-trip through the wire`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.OPTIONAL_ARGUMENT,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(I)V",
                            line = 10,
                            branchIndex = null,
                            parameterIndex = 0,
                            parameterName = "count",
                            overridable = true,
                        ),
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 1,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(I)V",
                            line = 10,
                            branchIndex = null,
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        val omission = decoded.probes.single { it.kind == ProbeKind.OPTIONAL_ARGUMENT }
        assertEquals(0, omission.parameterIndex)
        assertEquals("count", omission.parameterName)
        assertTrue(omission.overridable)
        val method = decoded.probes.single { it.kind == ProbeKind.METHOD }
        assertEquals(null, method.parameterIndex)
        assertEquals(null, method.parameterName)
        assertFalse(method.overridable)
    }

    @Test
    fun `an optional argument probe with no LocalVariableTable name round-trips as an empty string, not null`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.OPTIONAL_ARGUMENT,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(I)V",
                            line = 10,
                            branchIndex = null,
                            parameterIndex = 0,
                            parameterName = "",
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals("", decoded.probes.single().parameterName)
    }

    @Test
    fun `a probe location's target class name round-trips through the wire, empty as null`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.OPTIONAL_ARGUMENT,
                            className = "com.example.scalatarget.Cc\$",
                            methodName = "<init>",
                            methodDescriptor = "(II)V",
                            line = 71,
                            branchIndex = null,
                            parameterIndex = 0,
                            parameterName = "a",
                            overridable = false,
                            targetClassName = "com.example.scalatarget.Cc",
                        ),
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 1,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(I)V",
                            line = 10,
                            branchIndex = null,
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        assertEquals("com.example.scalatarget.Cc", decoded.probes[0].targetClassName)
        assertEquals(null, decoded.probes[1].targetClassName)
    }

    @Test
    fun `a probe location's inlined-from class name round-trips through the wire, empty as null`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.BRANCH,
                            className = "com.example.target.InlinedCopyTargetKt",
                            methodName = "callTakingTrueBranch",
                            methodDescriptor = "(I)I",
                            line = 16,
                            branchIndex = 4,
                            inlinedFromClassName = "com.example.target.InlinedCopyTargetKt",
                        ),
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 1,
                            kind = ProbeKind.BRANCH,
                            className = "com.example.target.InlinedCopyTargetKt",
                            methodName = "useCollections",
                            methodDescriptor = "(Ljava/util/List;)Ljava/lang/Integer;",
                            line = 11,
                            branchIndex = 0,
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        assertEquals("com.example.target.InlinedCopyTargetKt", decoded.probes[0].inlinedFromClassName)
        assertEquals(null, decoded.probes[1].inlinedFromClassName)
    }

    @Test
    fun `a probe location's branch key round-trips through the wire, set and unset`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.BRANCH,
                            className = "com.example.target.InlinedCopyTargetKt",
                            methodName = "callTakingTrueBranch",
                            methodDescriptor = "(I)I",
                            line = 16,
                            branchIndex = 0,
                            branchKey = "a1b2c3d4e5f60718293a4b5c6d7e8f90",
                        ),
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 1,
                            kind = ProbeKind.BRANCH,
                            className = "com.example.target.InlinedCopyTargetKt",
                            methodName = "callTakingTrueBranch",
                            methodDescriptor = "(I)I",
                            line = 16,
                            branchIndex = 1,
                            branchKey = null,
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        assertEquals("a1b2c3d4e5f60718293a4b5c6d7e8f90", decoded.probes[0].branchKey)
        assertEquals(null, decoded.probes[1].branchKey)
    }

    private val sampleBranchSites =
        listOf(
            BranchSite(
                siteIndex = 0,
                siteKey = "0123456789abcdef0123456789abcdef",
                line = 12,
                outcomes =
                    listOf(
                        BranchOutcome(branchIndex = 0, role = BranchRole.TAKEN),
                        BranchOutcome(branchIndex = 1, role = BranchRole.FALL_THROUGH),
                    ),
            ),
            BranchSite(
                siteIndex = 2,
                siteKey = null,
                line = 14,
                outcomes =
                    listOf(
                        BranchOutcome(branchIndex = 5, role = BranchRole.CASE, caseKey = 0),
                        BranchOutcome(branchIndex = 6, role = BranchRole.CASE, caseKey = -7),
                        BranchOutcome(branchIndex = 7, role = BranchRole.CASE, caseKey = null),
                        BranchOutcome(branchIndex = 8, role = BranchRole.DEFAULT),
                    ),
            ),
        )

    @Test
    fun `a METHOD probe's branch sites and a BRANCH probe's site index round-trip through the wire`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(I)I",
                            line = 11,
                            branchIndex = null,
                            branchSites = sampleBranchSites,
                        ),
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 1,
                            kind = ProbeKind.BRANCH,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(I)I",
                            line = 14,
                            branchIndex = 5,
                            siteIndex = 2,
                        ),
                    ),
            )

        val bytes = ProtoPayloadCodec.encode(manifest)
        val decoded = ProtoPayloadCodec.decodeProbeManifest(bytes)

        assertEquals(manifest, decoded)
        val wire = ProtoProbeManifest.parseFrom(bytes).probesList
        assertFalse(wire[0].hasSiteIndex(), "a METHOD probe carries no site index")
        assertTrue(wire[1].hasSiteIndex())
        assertEquals(0, wire[1].branchSitesCount, "a BRANCH probe lists no sites")
        val wireSites = wire[0].branchSitesList
        assertTrue(wireSites[0].hasSiteKey())
        assertFalse(wireSites[1].hasSiteKey())
        assertEquals(
            listOf(true, true, false, false),
            wireSites[1].outcomesList.map { it.hasCaseKey() },
            "a case key of zero is still set, and a case with no key and the default are unset",
        )
        assertEquals(
            listOf(ProtoBranchRole.CASE, ProtoBranchRole.CASE, ProtoBranchRole.CASE, ProtoBranchRole.DEFAULT),
            wireSites[1].outcomesList.map { it.role },
        )
    }

    @Test
    fun `a declared method's branch sites round-trip through the wire`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(methodName = "bar", methodDescriptor = "(I)I", branchSites = sampleBranchSites),
                                    DeclaredMethod(methodName = "<clinit>", methodDescriptor = "()V"),
                                ),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
    }

    private val guardedBranchSites =
        listOf(
            BranchSite(
                siteIndex = 3,
                siteKey = null,
                line = 20,
                outcomes =
                    listOf(
                        BranchOutcome(
                            branchIndex = 9,
                            role = BranchRole.TAKEN,
                            guardedLines = listOf(LineRange("Foo.kt", 21, 23), LineRange("Helpers.kt", 4, 4)),
                            partlyGuardedLines = listOf(LineRange("", 20, 20)),
                        ),
                        BranchOutcome(branchIndex = 10, role = BranchRole.FALL_THROUGH),
                    ),
                guard = 0,
            ),
            sampleBranchSites[0],
        )

    private val guardedCalls =
        listOf(
            CallEdge("com.example.Bar", "baz", "()V", virtual = false, guard = 9),
            CallEdge("com.example.Bar", "baz", "()V", virtual = false, guard = 10),
            CallEdge("com.example.Bar", "qux", "()V", virtual = true, kind = CallEdgeKind.CREATES, guard = 0),
            CallEdge("com.example.Bar", "qux", "()V", virtual = true),
        )

    @Test
    fun `guards and guarded line ranges round-trip through the manifest and the baseline, a zero guard included`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(I)I",
                            line = 19,
                            branchIndex = null,
                            calls = guardedCalls,
                            branchSites = guardedBranchSites,
                        ),
                    ),
            )
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(
                                        methodName = "bar",
                                        methodDescriptor = "(I)I",
                                        calls = guardedCalls,
                                        branchSites = guardedBranchSites,
                                    ),
                                ),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline)))
        val wire = ProtoProbeManifest.parseFrom(bytes).probesList.single()
        assertEquals(listOf(true, false), wire.branchSitesList.map { it.hasGuard() }, "a guard of zero is still set")
        assertEquals(listOf(true, true, true, false), wire.callsList.map { it.hasGuard() })
        val taken = wire.branchSitesList[0].outcomesList[0]
        assertEquals(listOf("Foo.kt", "Helpers.kt"), taken.guardedLinesList.map { it.sourceFile })
        assertEquals(listOf(21 to 23, 4 to 4), taken.guardedLinesList.map { it.firstLine to it.lastLine })
        assertEquals("", taken.partlyGuardedLinesList.single().sourceFile)
    }

    private val conditionParts =
        listOf(
            ConditionPart(ConditionPartKind.CODE, "System.getenv("),
            ConditionPart(ConditionPartKind.STRING_LITERAL, "say \"hi\"\nbye"),
            ConditionPart(ConditionPartKind.CODE, ") == "),
            ConditionPart(ConditionPartKind.PLACEHOLDER),
            ConditionPart(ConditionPartKind.CODE, " + "),
            ConditionPart(ConditionPartKind.STRING_LITERAL, ""),
        )

    @Test
    fun `a site's condition parts round-trip through the manifest and the baseline, in order and by kind`() {
        val sites = listOf(sampleBranchSites[0].copy(condition = conditionParts), sampleBranchSites[1])
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(I)I",
                            line = 11,
                            branchIndex = null,
                            branchSites = sites,
                        ),
                    ),
            )
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods = listOf(DeclaredMethod(methodName = "bar", methodDescriptor = "(I)I", branchSites = sites)),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline)))
        val wireSites =
            ProtoProbeManifest
                .parseFrom(bytes)
                .probesList
                .single()
                .branchSitesList
        assertEquals(
            listOf(
                ProtoConditionPartKind.CODE,
                ProtoConditionPartKind.STRING_LITERAL,
                ProtoConditionPartKind.CODE,
                ProtoConditionPartKind.PLACEHOLDER,
                ProtoConditionPartKind.CODE,
                ProtoConditionPartKind.STRING_LITERAL,
            ),
            wireSites[0].conditionList.map { it.kind },
        )
        assertEquals("say \"hi\"\nbye", wireSites[0].conditionList[1].text, "a literal goes out unquoted and unescaped")
        assertEquals(0, wireSites[1].conditionCount, "a site with no condition sends no parts")
    }

    @Test
    fun `a rebuilt switch's case labels round-trip through the manifest and the baseline, with no case key and no default`() {
        val site =
            BranchSite(
                siteIndex = 4,
                siteKey = "0123456789abcdef0123456789abcdef",
                line = 40,
                outcomes =
                    listOf(
                        BranchOutcome(10, BranchRole.CASE, caseLabel = listOf(ConditionPart(ConditionPartKind.STRING_LITERAL, "open"))),
                        BranchOutcome(11, BranchRole.CASE, caseLabel = listOf(ConditionPart(ConditionPartKind.CODE, "RED"))),
                        BranchOutcome(12, BranchRole.CASE, caseLabel = listOf(ConditionPart(ConditionPartKind.CODE, "null"))),
                    ),
                condition = listOf(ConditionPart(ConditionPartKind.CODE, "status")),
            )
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(Ljava/lang/String;)I",
                            line = 40,
                            branchIndex = null,
                            branchSites = listOf(site),
                        ),
                    ),
            )
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(
                                        methodName = "bar",
                                        methodDescriptor = "(Ljava/lang/String;)I",
                                        branchSites = listOf(site),
                                    ),
                                ),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline)))
        val wireOutcomes =
            ProtoProbeManifest
                .parseFrom(bytes)
                .probesList
                .single()
                .branchSitesList
                .single()
                .outcomesList
        assertTrue(wireOutcomes.none { it.hasCaseKey() }, "a labelled case sends no case key")
        assertEquals(
            listOf(ProtoConditionPartKind.STRING_LITERAL, ProtoConditionPartKind.CODE, ProtoConditionPartKind.CODE),
            wireOutcomes.map { it.caseLabelList.single().kind },
        )
        assertEquals("open", wireOutcomes[0].caseLabelList.single().text, "a string label goes out unquoted, as a literal part")
    }

    @Test
    fun `a switch on String hashCode is marked on the wire through the manifest and the baseline, and any other site is not`() {
        val hashSwitch =
            BranchSite(
                siteIndex = 5,
                siteKey = null,
                line = 50,
                outcomes =
                    listOf(
                        BranchOutcome(13, BranchRole.CASE, caseKey = "open".hashCode()),
                        BranchOutcome(14, BranchRole.DEFAULT),
                    ),
                stringHashCodeSwitch = true,
            )
        val sites = listOf(hashSwitch) + sampleBranchSites
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(Ljava/lang/String;)I",
                            line = 50,
                            branchIndex = null,
                            branchSites = sites,
                        ),
                    ),
            )
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods = listOf(DeclaredMethod("bar", "(Ljava/lang/String;)I", branchSites = sites)),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline)))
        assertEquals(
            listOf(true, false, false),
            ProtoProbeManifest
                .parseFrom(bytes)
                .probesList
                .single()
                .branchSitesList
                .map { it.stringHashCodeSwitch },
        )
    }

    @Test
    fun `each outcome's routine kind round-trips through the manifest and the baseline`() {
        val site =
            BranchSite(
                siteIndex = 2,
                siteKey = null,
                line = 12,
                outcomes =
                    listOf(
                        BranchOutcome(0, BranchRole.TAKEN, routine = RoutineKind.NULL_DEFAULT),
                        BranchOutcome(1, BranchRole.FALL_THROUGH),
                        BranchOutcome(2, BranchRole.CASE, caseKey = 1, routine = RoutineKind.THROW_ONLY),
                        BranchOutcome(3, BranchRole.DEFAULT, routine = RoutineKind.FINALLY_COPY),
                    ),
            )
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "(Ljava/lang/String;)I",
                            line = 12,
                            branchIndex = null,
                            branchSites = listOf(site),
                        ),
                    ),
            )
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods = listOf(DeclaredMethod("bar", "(Ljava/lang/String;)I", branchSites = listOf(site))),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline)))
        assertEquals(
            listOf(
                ProtoRoutineKind.NULL_DEFAULT,
                ProtoRoutineKind.ROUTINE_KIND_UNSPECIFIED,
                ProtoRoutineKind.THROW_ONLY,
                ProtoRoutineKind.FINALLY_COPY,
            ),
            ProtoProbeManifest
                .parseFrom(bytes)
                .probesList
                .single()
                .branchSitesList
                .single()
                .outcomesList
                .map { it.routine },
        )
    }

    @Test
    fun `an outcome with no routine kind on the wire decodes as not routine`() {
        val wire =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addProbes(
                    ProtoProbeLocation
                        .newBuilder()
                        .setKind(ProtoProbeKind.METHOD)
                        .addBranchSites(
                            ProtoBranchSite
                                .newBuilder()
                                .addOutcomes(ProtoBranchOutcome.newBuilder().setRole(ProtoBranchRole.TAKEN)),
                        ),
                ).build()

        val outcome =
            ProtoPayloadCodec
                .decodeProbeManifest(wire.toByteArray())
                .probes
                .single()
                .branchSites
                .single()
                .outcomes
                .single()
        assertEquals(RoutineKind.NONE, outcome.routine)
    }

    @Test
    fun `an unspecified condition part kind on the wire is rejected`() {
        val wire =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addProbes(
                    ProtoProbeLocation
                        .newBuilder()
                        .setKind(ProtoProbeKind.METHOD)
                        .addBranchSites(
                            ProtoBranchSite
                                .newBuilder()
                                .addCondition(
                                    ProtoConditionPart.newBuilder().setKind(ProtoConditionPartKind.CONDITION_PART_KIND_UNSPECIFIED),
                                ),
                        ),
                ).build()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(wire.toByteArray()) }
    }

    @Test
    fun `an unspecified branch role on the wire is rejected`() {
        val wire =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addProbes(
                    ProtoProbeLocation
                        .newBuilder()
                        .setKind(ProtoProbeKind.METHOD)
                        .addBranchSites(
                            ProtoBranchSite
                                .newBuilder()
                                .addOutcomes(ProtoBranchOutcome.newBuilder().setRole(ProtoBranchRole.BRANCH_ROLE_UNSPECIFIED)),
                        ),
                ).build()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(wire.toByteArray()) }
    }

    @Test
    fun `a Go loop body role on the wire is rejected`() {
        val wire =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addProbes(
                    ProtoProbeLocation
                        .newBuilder()
                        .setKind(ProtoProbeKind.METHOD)
                        .addBranchSites(
                            ProtoBranchSite
                                .newBuilder()
                                .addOutcomes(ProtoBranchOutcome.newBuilder().setRole(ProtoBranchRole.LOOP_BODY)),
                        ),
                ).build()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(wire.toByteArray()) }
    }

    @Test
    fun `a Go generated file mark on the wire is rejected`() {
        val wire =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addProbes(
                    ProtoProbeLocation
                        .newBuilder()
                        .setKind(ProtoProbeKind.METHOD)
                        .setGeneratedBy(ProtoGeneratedBy.GO_GENERATED_FILE),
                ).build()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(wire.toByteArray()) }
    }

    @Test
    fun `a Go module identity or build info discovery on the wire is rejected`() {
        fun manifestWith(dependency: ProtoDependencyLocation.Builder): ByteArray =
            ProtoProbeManifest
                .newBuilder()
                .addDependencies(dependency)
                .build()
                .toByteArray()

        fun goDependency(): ProtoDependencyLocation.Builder =
            ProtoDependencyLocation
                .newBuilder()
                .setDependencyId(0)
                .addIdentities(ProtoDependencyIdentity.newBuilder().setArtifactId("github.com/google/uuid").setVersion("v1.6.0"))
                .setIdentitySource(ProtoDependencyIdentitySource.GO_MODULE)
                .setLocation("github.com/google/uuid@v1.6.0")
                .setDiscoverySource(ProtoDependencyDiscoverySource.BUILD_INFO)

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(manifestWith(goDependency())) }
        assertFailsWith<IllegalArgumentException> {
            ProtoPayloadCodec.decodeProbeManifest(
                manifestWith(goDependency().setIdentitySource(ProtoDependencyIdentitySource.POM_PROPERTIES)),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            ProtoPayloadCodec.decodeProbeManifest(
                manifestWith(goDependency().setDiscoverySource(ProtoDependencyDiscoverySource.STARTUP_CLASSPATH)),
            )
        }
    }

    @Test
    fun `a Go error return routine kind on the wire is rejected`() {
        val wire =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addProbes(
                    ProtoProbeLocation
                        .newBuilder()
                        .setKind(ProtoProbeKind.METHOD)
                        .addBranchSites(
                            ProtoBranchSite
                                .newBuilder()
                                .addOutcomes(
                                    ProtoBranchOutcome
                                        .newBuilder()
                                        .setRole(ProtoBranchRole.TAKEN)
                                        .setRoutine(ProtoRoutineKind.ERROR_RETURN),
                                ),
                        ),
                ).build()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(wire.toByteArray()) }
    }

    @Test
    fun `encodes and decodes a static baseline with declared classes and methods`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(methodName = "bar", methodDescriptor = "()V"),
                                    DeclaredMethod(methodName = "baz", methodDescriptor = "(I)Z"),
                                ),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
    }

    @Test
    fun `a declared method's inline flag round-trips through the wire`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(methodName = "bar", methodDescriptor = "()V", inline = true),
                                    DeclaredMethod(methodName = "baz", methodDescriptor = "(I)Z"),
                                ),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
        val methods = decoded.declaredClasses.single().methods
        assertTrue(methods.single { it.methodName == "bar" }.inline)
        assertFalse(methods.single { it.methodName == "baz" }.inline)
    }

    @Test
    fun `a declared method's generatedBy round-trips through the wire, every value`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(methodName = "none", methodDescriptor = "()V", generatedBy = GeneratedBy.NONE),
                                    DeclaredMethod(methodName = "values", methodDescriptor = "()V", generatedBy = GeneratedBy.ENUM),
                                    DeclaredMethod(methodName = "copy", methodDescriptor = "()V", generatedBy = GeneratedBy.DATA_CLASS),
                                    DeclaredMethod(
                                        methodName = "withBody",
                                        methodDescriptor = "()V",
                                        generatedBy = GeneratedBy.DEFAULT_IMPLS,
                                    ),
                                    DeclaredMethod(methodName = "toString", methodDescriptor = "()V", generatedBy = GeneratedBy.RECORD),
                                    DeclaredMethod(
                                        methodName = "format",
                                        methodDescriptor = "()V",
                                        generatedBy = GeneratedBy.JVM_OVERLOADS,
                                    ),
                                    DeclaredMethod(
                                        methodName = "greet",
                                        methodDescriptor = "()V",
                                        generatedBy = GeneratedBy.MULTIFILE_FACADE,
                                    ),
                                    DeclaredMethod(methodName = "canEqual", methodDescriptor = "()V", generatedBy = GeneratedBy.CASE_CLASS),
                                    DeclaredMethod(
                                        methodName = "run",
                                        methodDescriptor = "()V",
                                        generatedBy = GeneratedBy.STATIC_FORWARDER,
                                    ),
                                    DeclaredMethod(
                                        methodName = "writeReplace",
                                        methodDescriptor = "()V",
                                        generatedBy = GeneratedBy.SCALA_OBJECT,
                                    ),
                                ),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
        val methods = decoded.declaredClasses.single().methods
        assertEquals(GeneratedBy.NONE, methods.single { it.methodName == "none" }.generatedBy)
        assertEquals(GeneratedBy.ENUM, methods.single { it.methodName == "values" }.generatedBy)
        assertEquals(GeneratedBy.DATA_CLASS, methods.single { it.methodName == "copy" }.generatedBy)
        assertEquals(GeneratedBy.DEFAULT_IMPLS, methods.single { it.methodName == "withBody" }.generatedBy)
        assertEquals(GeneratedBy.RECORD, methods.single { it.methodName == "toString" }.generatedBy)
        assertEquals(GeneratedBy.JVM_OVERLOADS, methods.single { it.methodName == "format" }.generatedBy)
        assertEquals(GeneratedBy.MULTIFILE_FACADE, methods.single { it.methodName == "greet" }.generatedBy)
        assertEquals(GeneratedBy.CASE_CLASS, methods.single { it.methodName == "canEqual" }.generatedBy)
        assertEquals(GeneratedBy.STATIC_FORWARDER, methods.single { it.methodName == "run" }.generatedBy)
        assertEquals(GeneratedBy.SCALA_OBJECT, methods.single { it.methodName == "writeReplace" }.generatedBy)
    }

    @Test
    fun `a declared method's call edges and a declared class's supertypes round-trip through the wire`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(
                                        methodName = "bar",
                                        methodDescriptor = "()V",
                                        calls =
                                            listOf(
                                                CallEdge("com.example.Baz", "qux", "()I", virtual = true),
                                                CallEdge("com.example.Baz", "<init>", "()V", virtual = false),
                                            ),
                                    ),
                                ),
                            superClassName = "com.example.Base",
                            interfaceNames = listOf("com.example.Marker"),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
        assertEquals(
            2,
            decoded.declaredClasses
                .single()
                .methods
                .single()
                .calls.size,
        )
        assertEquals("com.example.Base", decoded.declaredClasses.single().superClassName)
        assertEquals(listOf("com.example.Marker"), decoded.declaredClasses.single().interfaceNames)
    }

    @Test
    fun `a declared class with no superclass round-trips super class name as null, not empty string`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(DeclaredClass(className = "com.example.Foo", methods = listOf(DeclaredMethod("bar", "()V")))),
                scannedAt = 1000L,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
        assertEquals(null, decoded.declaredClasses.single().superClassName)
        assertEquals(emptyList(), decoded.declaredClasses.single().interfaceNames)
        assertEquals(
            emptyList(),
            decoded.declaredClasses
                .single()
                .methods
                .single()
                .calls,
        )
    }

    @Test
    fun `a declared method's lambda body flag and creation edges, and a declared class's source file, round-trip through the wire`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(
                                        methodName = "bar",
                                        methodDescriptor = "()I",
                                        calls =
                                            listOf(
                                                CallEdge(
                                                    "com.example.Foo",
                                                    "bar\$lambda\$0",
                                                    "(II)I",
                                                    virtual = false,
                                                    kind = CallEdgeKind.CREATES,
                                                    capturedCount = 1,
                                                ),
                                            ),
                                    ),
                                    DeclaredMethod(methodName = "bar\$lambda\$0", methodDescriptor = "(II)I", lambdaBody = true),
                                ),
                            sourceFile = "Foo.kt",
                        ),
                        DeclaredClass(className = "com.example.NoSource", methods = listOf(DeclaredMethod("baz", "()V"))),
                    ),
                scannedAt = 1000L,
            )

        val bytes = ProtoPayloadCodec.encode(baseline)
        val decoded = ProtoPayloadCodec.decodeStaticBaseline(bytes)

        assertEquals(baseline, decoded)
        assertEquals(
            listOf(false, true),
            decoded.declaredClasses
                .first()
                .methods
                .map { it.lambdaBody },
        )
        assertEquals(listOf("Foo.kt", null), decoded.declaredClasses.map { it.sourceFile })
        assertEquals(listOf("Foo.kt", ""), ProtoStaticBaseline.parseFrom(bytes).declaredClassesList.map { it.sourceFile })
    }

    @Test
    fun `encodes and decodes a static baseline's unreadable classes`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses = emptyList(),
                unreadableClasses =
                    listOf(UnreadableClass("com.example.Corrupt", "unexpected end of ZLIB input stream")),
                scannedAt = 2000L,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
    }

    @Test
    fun `encodes and decodes a static baseline's unprobed classes and chunk position`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses = emptyList(),
                unprobedClasses = listOf(UnprobedClass("com.example.Marker", "no concrete methods to probe")),
                scannedAt = 4000L,
                chunkIndex = 2,
                chunkCount = 5,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
    }

    @Test
    fun `encodes an empty static baseline`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses = emptyList(),
                scannedAt = 3000L,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
    }

    @Test
    fun `encodes skipped classes on the manifest`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = emptyList(),
                skippedClasses =
                    listOf(
                        SkippedClass(
                            className = "com.example.Foo",
                            reason = "annotation not supported on TYPE",
                            skippedAt = 1000L,
                        ),
                    ),
            )

        val decoded = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        val skipped = decoded.skippedClassesList.single()
        assertEquals("com.example.Foo", skipped.className)
        assertEquals("annotation not supported on TYPE", skipped.reason)
        assertEquals(1000L, skipped.skippedAt)
    }

    @Test
    fun `encodes a delta batch's endpoint deltas that round-trip through the generated protobuf schema`() {
        val batch =
            DeltaBatch(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                deltas = emptyList(),
                endpointDeltas =
                    listOf(
                        EndpointDelta(endpointId = 0, firstSeenAt = 1000L, hitsTotal = 7L),
                        EndpointDelta(endpointId = 1, firstSeenAt = 1500L, hitsTotal = 0L),
                    ),
            )

        val decoded = ProtoDeltaBatch.parseFrom(ProtoPayloadCodec.encode(batch))

        assertEquals(2, decoded.endpointDeltasList.size)
        assertEquals(0, decoded.endpointDeltasList[0].endpointId)
        assertEquals(1000L, decoded.endpointDeltasList[0].firstSeenAt)
        assertEquals(7L, decoded.endpointDeltasList[0].hitsTotal)
        assertEquals(1, decoded.endpointDeltasList[1].endpointId)
    }

    @Test
    fun `decodes a delta batch's endpoint deltas back into the same values it was encoded from`() {
        val batch =
            DeltaBatch(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                deltas = emptyList(),
                endpointDeltas = listOf(EndpointDelta(endpointId = 0, firstSeenAt = 1000L, hitsTotal = 7L)),
            )

        val decoded = ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch))

        assertEquals(batch, decoded)
    }

    @Test
    fun `a delta batch with no endpoint deltas decodes to an empty list, matching an old payload`() {
        val batch =
            DeltaBatch(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                deltas = emptyList(),
            )

        val decoded = ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch))

        assertTrue(decoded.endpointDeltas.isEmpty())
        assertEquals(batch, decoded)
    }

    @Test
    fun `encodes and decodes a manifest endpoint with a full handler join`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes = emptyList(),
                endpoints =
                    listOf(
                        EndpointLocation(
                            endpointId = 0,
                            verb = "GET",
                            routeTemplate = "/checkout/{id}",
                            verbatimTemplate = "/checkout/{id:[0-9]+}",
                            framework = "spring-webmvc-6",
                            discoverySource = EndpointDiscoverySource.REGISTRATION,
                            handlerClass = "com.example.CheckoutController",
                            handlerMethod = "get",
                            handlerDescriptor = "(Ljava/lang/String;)Lorg/springframework/http/ResponseEntity;",
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
    }

    @Test
    fun `encodes and decodes a manifest endpoint with only the handler class known`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes = emptyList(),
                endpoints =
                    listOf(
                        EndpointLocation(
                            endpointId = 1,
                            verb = "POST",
                            routeTemplate = "/promo",
                            verbatimTemplate = "/promo",
                            framework = "ktor-3",
                            discoverySource = EndpointDiscoverySource.DISPATCH,
                            handlerClass = "com.example.PromoHandler",
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
    }

    @Test
    fun `encodes and decodes a manifest endpoint with no handler join at all`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes = emptyList(),
                endpoints =
                    listOf(
                        EndpointLocation(
                            endpointId = 2,
                            verb = "*",
                            routeTemplate = "/status",
                            verbatimTemplate = "/status",
                            framework = "jdk-httpserver",
                            discoverySource = EndpointDiscoverySource.DISPATCH,
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
    }

    @Test
    fun `encodes and decodes a regex endpoint and a path endpoint with their template kinds`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes = emptyList(),
                endpoints =
                    listOf(
                        EndpointLocation(0, "GET", "/a//b/{2,3}/", "/a//b/{2,3}/", "vertx-web", EndpointDiscoverySource.REGISTRATION)
                            .copy(templateKind = EndpointTemplateKind.REGEX),
                        EndpointLocation(1, "GET", "/a", "/a", "vertx-web", EndpointDiscoverySource.REGISTRATION),
                    ),
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(
            listOf(ProtoEndpointTemplateKind.REGEX, ProtoEndpointTemplateKind.PATH),
            ProtoProbeManifest.parseFrom(bytes).endpointsList.map { it.templateKind },
        )
    }

    @Test
    fun `encodes and decodes a servlet pattern endpoint with its template kind`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes = emptyList(),
                endpoints =
                    listOf(
                        EndpointLocation(0, "GET", "*.do", "*.do", "servlet", EndpointDiscoverySource.REGISTRATION)
                            .copy(templateKind = EndpointTemplateKind.SERVLET_PATTERN),
                    ),
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(
            listOf(ProtoEndpointTemplateKind.SERVLET_PATTERN),
            ProtoProbeManifest.parseFrom(bytes).endpointsList.map { it.templateKind },
        )
    }

    @Test
    fun `an endpoint from an agent that predates the template kind decodes as a path`() {
        val manifest =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addEndpoints(
                    ProtoEndpointLocation
                        .newBuilder()
                        .setEndpointId(0)
                        .setVerb("GET")
                        .setRouteTemplate("/a")
                        .setVerbatimTemplate("/a")
                        .setFramework("jdk-httpserver")
                        .setDiscoverySource(ProtoEndpointDiscoverySource.REGISTRATION),
                ).build()

        val decoded = ProtoPayloadCodec.decodeProbeManifest(manifest.toByteArray())

        assertEquals(ProtoEndpointTemplateKind.ENDPOINT_TEMPLATE_KIND_UNSPECIFIED, manifest.endpointsList.single().templateKind)
        assertEquals(EndpointTemplateKind.PATH, decoded.endpoints.single().templateKind)
    }

    @Test
    fun `optional handler fields are absent on the wire when null`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = emptyList(),
                endpoints =
                    listOf(
                        EndpointLocation(
                            endpointId = 0,
                            verb = "GET",
                            routeTemplate = "/status",
                            verbatimTemplate = "/status",
                            framework = "jdk-httpserver",
                            discoverySource = EndpointDiscoverySource.DISPATCH,
                        ),
                    ),
            )

        val decoded = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        val endpoint = decoded.endpointsList.single()
        assertFalse(endpoint.hasHandlerClass())
        assertFalse(endpoint.hasHandlerMethod())
        assertFalse(endpoint.hasHandlerDescriptor())
    }

    @Test
    fun `encodes and decodes a manifest's disabled endpoint modules`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = emptyList(),
                disabledEndpointModules =
                    listOf(
                        DisabledEndpointModule(
                            module = "spring-webmvc-6",
                            reason = "linkage failure against an unexpected framework version",
                            disabledAt = 2000L,
                            kind = DisabledEndpointModuleKind.LINKAGE_ERROR,
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)

        val reparsed = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))
        val disabled = reparsed.disabledEndpointModulesList.single()
        assertEquals("spring-webmvc-6", disabled.module)
        assertEquals("linkage failure against an unexpected framework version", disabled.reason)
        assertEquals(2000L, disabled.disabledAt)
        assertEquals(ProtoDisabledEndpointModuleKind.LINKAGE_ERROR, disabled.kind)
    }

    @Test
    fun `encodes and decodes a manifest's framework markers`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = emptyList(),
                frameworkMarkers =
                    listOf(
                        FrameworkMarker(
                            id = "grpc-server",
                            classes = listOf("io.grpc.internal.ServerImpl\$ServerListenerImpl"),
                            seenAt = 3000L,
                        ),
                        FrameworkMarker(id = "two-classes", classes = listOf("a.B", "a.C"), seenAt = 4000L),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)

        val reparsed = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))
        assertEquals(22, ProtoProbeManifest.getDescriptor().findFieldByName("framework_markers").number)
        val marker = reparsed.frameworkMarkersList.first()
        assertEquals("grpc-server", marker.id)
        assertEquals(listOf("io.grpc.internal.ServerImpl\$ServerListenerImpl"), marker.classesList)
        assertEquals(3000L, marker.seenAt)
    }

    @Test
    fun `a manifest with no framework markers decodes to none`() {
        val manifest = ProbeManifest(resource = ResourceAttributes("svc", null, "i-1", null, "run-1"), probes = emptyList())

        assertEquals(emptyList(), ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)).frameworkMarkers)
    }

    @Test
    fun `a configured-off module encodes as the CONFIGURED_OFF wire kind`() {
        val bytes =
            ProtoPayloadCodec.encode(
                ProbeManifest(
                    resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                    probes = emptyList(),
                    disabledEndpointModules =
                        listOf(DisabledEndpointModule("ktor-3", "endpointsEnabled=false", 1L, DisabledEndpointModuleKind.CONFIGURED_OFF)),
                ),
            )
        val proto = ProtoProbeManifest.parseFrom(bytes)
        assertEquals(ProtoDisabledEndpointModuleKind.CONFIGURED_OFF, proto.disabledEndpointModulesList.single().kind)
    }

    @Test
    fun `a module whose routes are not counted encodes as the ROUTES_NOT_COUNTED wire kind`() {
        val bytes =
            ProtoPayloadCodec.encode(
                ProbeManifest(
                    resource = ResourceAttributes("svc", null, "i-1", null, "run-1"),
                    probes = emptyList(),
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
        val proto = ProtoProbeManifest.parseFrom(bytes)
        assertEquals(ProtoDisabledEndpointModuleKind.ROUTES_NOT_COUNTED, proto.disabledEndpointModulesList.single().kind)
        assertEquals(7, ProtoDisabledEndpointModuleKind.ROUTES_NOT_COUNTED.number)
    }

    @Test
    fun `a disabled module kind only a Go agent sends fails to decode`() {
        val bytes =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addDisabledEndpointModules(
                    dev.otherlode.proto.DisabledEndpointModule
                        .newBuilder()
                        .setModule("net-http")
                        .setReason("r")
                        .setKind(ProtoDisabledEndpointModuleKind.TOO_MANY_ROUTES),
                ).build()
                .toByteArray()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(bytes) }
    }

    @Test
    fun `every disabled endpoint module kind survives a round trip`() {
        for (kind in DisabledEndpointModuleKind.entries) {
            val manifest =
                ProbeManifest(
                    resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                    probes = emptyList(),
                    disabledEndpointModules = listOf(DisabledEndpointModule("m", "r", 1L, kind)),
                )

            val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

            assertEquals(kind, decoded.disabledEndpointModules.single().kind)
        }
    }

    @Test
    fun `a manifest with no endpoint fields decodes to empty lists, matching an old payload`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = emptyList(),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertTrue(decoded.endpoints.isEmpty())
        assertTrue(decoded.disabledEndpointModules.isEmpty())
        assertEquals(manifest, decoded)
    }

    @Test
    fun `an endpoint with an unspecified discovery source fails to decode`() {
        val wireManifest =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout"))
                .addEndpoints(
                    ProtoEndpointLocation
                        .newBuilder()
                        .setEndpointId(0)
                        .setVerb("GET")
                        .setRouteTemplate("/status")
                        .setVerbatimTemplate("/status")
                        .setFramework("jdk-httpserver")
                        .setDiscoverySource(ProtoEndpointDiscoverySource.ENDPOINT_DISCOVERY_SOURCE_UNSPECIFIED)
                        .build(),
                ).build()

        assertFailsWith<IllegalArgumentException> {
            ProtoPayloadCodec.decodeProbeManifest(wireManifest.toByteArray())
        }
    }

    @Test
    fun `a METHOD probe's call edges and a class's supertypes round-trip through the wire`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "()V",
                            line = 10,
                            branchIndex = null,
                            calls =
                                listOf(
                                    CallEdge("com.example.Baz", "qux", "()I", virtual = true),
                                    CallEdge("com.example.Baz", "<init>", "()V", virtual = false),
                                ),
                        ),
                    ),
                classLocations =
                    listOf(
                        ClassLocation(classId = 0, superClassName = "com.example.Base", interfaceNames = listOf("com.example.Marker")),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        assertEquals(
            2,
            decoded.probes
                .single()
                .calls.size,
        )
        assertEquals("com.example.Base", decoded.classLocations.single().superClassName)
    }

    @Test
    fun `a class location record with no superclass round-trips super class name as null, not empty string`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = emptyList(),
                classLocations = listOf(ClassLocation(classId = 0, superClassName = null, interfaceNames = emptyList())),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        assertEquals(null, decoded.classLocations.single().superClassName)
    }

    private fun methodProbe(
        calls: List<CallEdge> = emptyList(),
        lambdaBody: Boolean = false,
    ): ProbeLocation =
        ProbeLocation(
            classId = 0,
            probeIndex = 0,
            kind = ProbeKind.METHOD,
            className = "com.example.Foo",
            methodName = "bar",
            methodDescriptor = "()V",
            line = 10,
            branchIndex = null,
            calls = calls,
            lambdaBody = lambdaBody,
        )

    @Test
    fun `a call edge's kind and captured count round-trip through the wire`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes =
                    listOf(
                        methodProbe(
                            calls =
                                listOf(
                                    CallEdge(
                                        "com.example.Foo",
                                        "bar\$lambda\$0",
                                        "(JI)I",
                                        virtual = false,
                                        kind = CallEdgeKind.CREATES,
                                        capturedCount = 1,
                                    ),
                                    CallEdge(
                                        "com.example.Foo",
                                        "name",
                                        "()Ljava/lang/String;",
                                        virtual = true,
                                        kind = CallEdgeKind.CREATES,
                                    ),
                                    CallEdge("com.example.Baz", "qux", "()I", virtual = true),
                                ),
                        ),
                    ),
            )

        val bytes = ProtoPayloadCodec.encode(manifest)
        val wireCalls =
            ProtoProbeManifest
                .parseFrom(bytes)
                .probesList
                .single()
                .callsList

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(listOf(ProtoCallEdgeKind.CREATES, ProtoCallEdgeKind.CREATES, ProtoCallEdgeKind.CALL), wireCalls.map { it.kind })
        assertEquals(listOf(1, 0, 0), wireCalls.map { it.capturedCount })
    }

    @Test
    fun `a call edge with no kind or captured count on the wire decodes as a CALL with nothing captured`() {
        val wireManifest =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addProbes(
                    ProtoProbeLocation
                        .newBuilder()
                        .setKind(ProtoProbeKind.METHOD)
                        .setClassName("com.example.Foo")
                        .setMethodName("bar")
                        .setMethodDescriptor("()V")
                        .addCalls(
                            ProtoCallEdge
                                .newBuilder()
                                .setClassName("com.example.Baz")
                                .setMethodName("qux")
                                .setMethodDescriptor("()I"),
                        ),
                ).build()

        val edge =
            ProtoPayloadCodec
                .decodeProbeManifest(wireManifest.toByteArray())
                .probes
                .single()
                .calls
                .single()

        assertEquals(CallEdgeKind.CALL, edge.kind)
        assertEquals(0, edge.capturedCount)
        assertEquals(null, edge.implementedInterface)
    }

    @Test
    fun `a creation edge's implemented interface round-trips through manifest and baseline, and an edge with none is empty on the wire`() {
        val calls =
            listOf(
                CallEdge(
                    "com.example.Foo",
                    "bar\$lambda\$0",
                    "(Lcom/sun/net/httpserver/HttpExchange;)V",
                    virtual = false,
                    kind = CallEdgeKind.CREATES,
                    implementedInterface = "com.sun.net.httpserver.HttpHandler",
                ),
                CallEdge(
                    "com.example.Foo",
                    "bar\$lambda\$1",
                    "(I)I",
                    virtual = false,
                    kind = CallEdgeKind.CREATES,
                    implementedInterface = "kotlin.jvm.functions.Function1",
                ),
                CallEdge("com.example.Foo\$bar\$1", "run", "()V", virtual = true, kind = CallEdgeKind.CREATES),
                CallEdge("com.example.Baz", "qux", "()I", virtual = true),
            )
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = listOf(methodProbe(calls = calls)),
            )
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(DeclaredClass(className = "com.example.Foo", methods = listOf(DeclaredMethod("bar", "()V", calls = calls)))),
                scannedAt = 1000L,
            )

        val manifestBytes = ProtoPayloadCodec.encode(manifest)
        val baselineBytes = ProtoPayloadCodec.encode(baseline)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(manifestBytes))
        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(baselineBytes))
        val expectedOnWire = listOf("com.sun.net.httpserver.HttpHandler", "kotlin.jvm.functions.Function1", "", "")
        assertEquals(
            expectedOnWire,
            ProtoProbeManifest
                .parseFrom(manifestBytes)
                .probesList
                .single()
                .callsList
                .map { it.implementedInterface },
        )
        assertEquals(
            expectedOnWire,
            ProtoStaticBaseline
                .parseFrom(baselineBytes)
                .declaredClassesList
                .single()
                .methodsList
                .single()
                .callsList
                .map { it.implementedInterface },
        )
    }

    @Test
    fun `an unrecognized call edge kind on the wire is rejected`() {
        val wireManifest =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addProbes(
                    ProtoProbeLocation
                        .newBuilder()
                        .setKind(ProtoProbeKind.METHOD)
                        .setClassName("com.example.Foo")
                        .setMethodName("bar")
                        .setMethodDescriptor("()V")
                        .addCalls(
                            ProtoCallEdge
                                .newBuilder()
                                .setClassName("com.example.Baz")
                                .setMethodName("qux")
                                .setKindValue(99),
                        ),
                ).build()

        assertFailsWith<IllegalArgumentException> {
            ProtoPayloadCodec.decodeProbeManifest(wireManifest.toByteArray())
        }
    }

    @Test
    fun `a probe location's lambda body flag round-trips through the wire`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = listOf(methodProbe(lambdaBody = true), methodProbe(lambdaBody = false).copy(probeIndex = 1, methodName = "baz")),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        assertEquals(listOf(true, false), decoded.probes.map { it.lambdaBody })
    }

    @Test
    fun `a probe location's static flag round-trips through the wire, and an unset one decodes as false`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = listOf(methodProbe().copy(static = true), methodProbe().copy(probeIndex = 1, methodName = "baz")),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        assertEquals(listOf(true, false), decoded.probes.map { it.static })
        val onTheWire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))
        assertEquals(listOf(true, false), onTheWire.probesList.map { it.static })
    }

    @Test
    fun `a declared method's static flag round-trips through the wire`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(methodName = "twice", methodDescriptor = "(I)I", static = true),
                                    DeclaredMethod(methodName = "<init>", methodDescriptor = "()V"),
                                ),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
        assertEquals(
            listOf(true, false),
            decoded.declaredClasses
                .single()
                .methods
                .map { it.static },
        )
    }

    @Test
    fun `a probe location's parameter names, generic signature and receiver flag round-trip through the wire`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes =
                    listOf(
                        methodProbe().copy(
                            methodName = "shout",
                            methodDescriptor = "(Ljava/lang/String;)Ljava/lang/String;",
                            parameterNames = listOf("\$this\$shout"),
                            extensionReceiver = true,
                        ),
                        methodProbe().copy(
                            probeIndex = 1,
                            methodName = "firstOf",
                            methodDescriptor = "(Ljava/util/List;)Ljava/lang/Object;",
                            parameterNames = listOf("items"),
                            genericSignature = "<T:Ljava/lang/Object;>(Ljava/util/List<+TT;>;)TT;",
                        ),
                        methodProbe().copy(probeIndex = 2, methodName = "baz"),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        val onTheWire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))
        assertEquals(
            listOf(listOf("\$this\$shout"), listOf("items"), emptyList()),
            onTheWire.probesList.map { it.parameterNamesList.toList() },
        )
        assertEquals(listOf("", "<T:Ljava/lang/Object;>(Ljava/util/List<+TT;>;)TT;", ""), onTheWire.probesList.map { it.genericSignature })
        assertEquals(listOf(true, false, false), onTheWire.probesList.map { it.extensionReceiver })
    }

    @Test
    fun `a declared method's parameter names, generic signature and receiver flag round-trip through the wire`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(
                                        methodName = "loadName",
                                        methodDescriptor = "(ILkotlin/coroutines/Continuation;)Ljava/lang/Object;",
                                        parameterNames = listOf("id", "\$completion"),
                                        genericSignature = "(ILkotlin/coroutines/Continuation<-Ljava/lang/String;>;)Ljava/lang/Object;",
                                    ),
                                    DeclaredMethod(
                                        methodName = "shout",
                                        methodDescriptor = "(Ljava/lang/String;)Ljava/lang/String;",
                                        static = true,
                                        parameterNames = listOf("\$this\$shout"),
                                        extensionReceiver = true,
                                    ),
                                    DeclaredMethod(methodName = "<clinit>", methodDescriptor = "()V"),
                                ),
                        ),
                    ),
                scannedAt = 1000L,
            )

        val decoded = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertEquals(baseline, decoded)
        val methods = decoded.declaredClasses.single().methods
        assertEquals(listOf(listOf("id", "\$completion"), listOf("\$this\$shout"), emptyList()), methods.map { it.parameterNames })
        assertEquals(listOf(false, true, false), methods.map { it.extensionReceiver })
    }

    @Test
    fun `a class location's source file round-trips through the wire, empty as null`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = emptyList(),
                classLocations =
                    listOf(
                        ClassLocation(
                            classId = 0,
                            superClassName = "java.lang.Object",
                            interfaceNames = emptyList(),
                            sourceFile = "Foo.kt",
                        ),
                        ClassLocation(
                            classId = 1,
                            superClassName = "java.lang.Object",
                            interfaceNames = emptyList(),
                            sourceFile = "<generated>",
                        ),
                        ClassLocation(classId = 2, superClassName = "java.lang.Object", interfaceNames = emptyList(), sourceFile = null),
                    ),
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(
            listOf("Foo.kt", "<generated>", ""),
            ProtoProbeManifest.parseFrom(bytes).classLocationsList.map { it.sourceFile },
        )
    }

    @Test
    fun `a class location's body kind and source name round-trip through the wire, every kind included`() {
        val locations =
            BodyKind.entries.mapIndexed { index, kind ->
                ClassLocation(
                    classId = index,
                    superClassName = "java.lang.Object",
                    interfaceNames = emptyList(),
                    bodyKind = kind,
                    sourceName = if (kind == BodyKind.LOCAL_CLASS) "Local" else null,
                )
            }
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = emptyList(),
                classLocations = locations,
            )

        val bytes = ProtoPayloadCodec.encode(manifest)
        val wire = ProtoProbeManifest.parseFrom(bytes).classLocationsList

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(
            listOf(
                ProtoBodyKind.NONE,
                ProtoBodyKind.ANONYMOUS_CLASS,
                ProtoBodyKind.OBJECT_EXPRESSION,
                ProtoBodyKind.LOCAL_CLASS,
                ProtoBodyKind.LAMBDA_CLASS,
            ),
            wire.map { it.bodyKind },
        )
        assertEquals(listOf("", "", "", "Local", ""), wire.map { it.sourceName })
    }

    @Test
    fun `a class location's Kotlin kind round-trips through the wire, every kind included`() {
        val locations =
            KotlinKind.entries.mapIndexed { index, kind ->
                ClassLocation(classId = index, superClassName = "java.lang.Object", interfaceNames = emptyList(), kotlinKind = kind)
            }
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = emptyList(),
                classLocations = locations,
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        assertEquals(
            listOf(
                ProtoKotlinKind.KOTLIN_KIND_NONE,
                ProtoKotlinKind.KOTLIN_CLASS,
                ProtoKotlinKind.FILE_FACADE,
                ProtoKotlinKind.SYNTHETIC_CLASS,
                ProtoKotlinKind.MULTIFILE_CLASS_FACADE,
                ProtoKotlinKind.MULTIFILE_CLASS_PART,
            ),
            ProtoProbeManifest.parseFrom(bytes).classLocationsList.map { it.kotlinKind },
        )
        assertEquals((0..5).toList(), ProtoProbeManifest.parseFrom(bytes).classLocationsList.map { it.kotlinKindValue })
    }

    @Test
    fun `a declared class's Kotlin kind round-trips through the wire, every kind included`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                declaredClasses =
                    KotlinKind.entries.map { kind ->
                        DeclaredClass(className = "com.example.$kind", methods = listOf(DeclaredMethod("f", "()V")), kotlinKind = kind)
                    },
                scannedAt = 1000L,
            )

        val bytes = ProtoPayloadCodec.encode(baseline)

        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(bytes))
        assertEquals(
            KotlinKind.entries.map { it.ordinal },
            ProtoStaticBaseline.parseFrom(bytes).declaredClassesList.map { it.kotlinKindValue },
        )
    }

    @Test
    fun `a class location and a declared class with no Kotlin kind on the wire decode as NONE`() {
        val wireManifest =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addClassLocations(ProtoClassLocation.newBuilder().setClassId(0).setSuperClassName("java.lang.Object"))
                .build()

        assertEquals(
            KotlinKind.NONE,
            ProtoPayloadCodec
                .decodeProbeManifest(wireManifest.toByteArray())
                .classLocations
                .single()
                .kotlinKind,
        )
    }

    @Test
    fun `an unrecognized Kotlin kind on the wire is rejected`() {
        val wireManifest =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addClassLocations(ProtoClassLocation.newBuilder().setClassId(0).setKotlinKindValue(99))
                .build()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(wireManifest.toByteArray()) }
    }

    @Test
    fun `a class location with no body kind or source name on the wire decodes as not a body class`() {
        val wireManifest =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addClassLocations(ProtoClassLocation.newBuilder().setClassId(0).setSuperClassName("java.lang.Object"))
                .build()

        val location = ProtoPayloadCodec.decodeProbeManifest(wireManifest.toByteArray()).classLocations.single()

        assertEquals(BodyKind.NONE, location.bodyKind)
        assertEquals(null, location.sourceName)
    }

    @Test
    fun `a Go class location's packages are ignored`() {
        val plain = ProtoClassLocation.newBuilder().setClassId(0).setSuperClassName("java.lang.Object")
        val go =
            plain
                .clone()
                .setGoKind(ProtoGoKind.GO_TYPE)
                .addGoPackages(ProtoGoPackage.newBuilder().setImportPath("example.com/shop/orders").setName("orders"))
                .addGoPackages(ProtoGoPackage.newBuilder().setImportPath("gopkg.in/yaml.v3").setName("yaml"))

        fun decode(location: ProtoClassLocation.Builder) =
            ProtoPayloadCodec.decodeProbeManifest(
                ProtoProbeManifest
                    .newBuilder()
                    .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                    .addClassLocations(location)
                    .build()
                    .toByteArray(),
            )

        assertEquals(decode(plain), decode(go))
    }

    @Test
    fun `an unrecognized body kind on the wire is rejected`() {
        val wireManifest =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addClassLocations(ProtoClassLocation.newBuilder().setClassId(0).setBodyKindValue(99))
                .build()

        assertFailsWith<IllegalArgumentException> {
            ProtoPayloadCodec.decodeProbeManifest(wireManifest.toByteArray())
        }
    }

    @Test
    fun `a declared class's body kind and source name round-trip through the wire`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo\$1Local",
                            methods = listOf(DeclaredMethod("run", "()V")),
                            sourceFile = "Foo.java",
                            bodyKind = BodyKind.LOCAL_CLASS,
                            sourceName = "Local",
                        ),
                        DeclaredClass(
                            className = "com.example.Foo\$bar\$1",
                            methods = listOf(DeclaredMethod("invokeSuspend", "(Ljava/lang/Object;)Ljava/lang/Object;")),
                            bodyKind = BodyKind.LAMBDA_CLASS,
                        ),
                        DeclaredClass(className = "com.example.Foo", methods = listOf(DeclaredMethod("bar", "()V"))),
                    ),
                scannedAt = 1000L,
            )

        val bytes = ProtoPayloadCodec.encode(baseline)
        val wire = ProtoStaticBaseline.parseFrom(bytes).declaredClassesList

        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(bytes))
        assertEquals(listOf(ProtoBodyKind.LOCAL_CLASS, ProtoBodyKind.LAMBDA_CLASS, ProtoBodyKind.NONE), wire.map { it.bodyKind })
        assertEquals(listOf("Local", "", ""), wire.map { it.sourceName })
    }

    @Test
    fun `a manifest with no calls or supertypes decodes to empty lists, matching an old payload`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Foo",
                            methodName = "bar",
                            methodDescriptor = "()V",
                            line = 10,
                            branchIndex = null,
                        ),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertTrue(
            decoded.probes
                .single()
                .calls
                .isEmpty(),
        )
        assertTrue(decoded.classLocations.isEmpty())
        assertEquals(manifest, decoded)
    }

    @Test
    fun `a manifest's unreported classes survive a round trip`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                probes = emptyList(),
                unreportedClasses = listOf(UnreportedClass("com.example.Deflected", 1_700_000_000_000L)),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        val unreported = decoded.unreportedClasses.single()
        assertEquals("com.example.Deflected", unreported.className)
        assertEquals(1_700_000_000_000L, unreported.firstSeenUnreportedAt)
    }

    @Test
    fun `a method probe's outside caller round-trips for each kind`() {
        val callers =
            listOf(
                OutsideCaller(OutsideCallerKind.OVERRIDES_METHOD, "java.lang.Runnable"),
                OutsideCaller(OutsideCallerKind.CALLBACK_ANNOTATION, "org.springframework.context.event.EventListener"),
            )
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = callers.mapIndexed { i, caller -> methodProbe().copy(probeIndex = i, outsideCaller = caller) },
            )

        val bytes = ProtoPayloadCodec.encode(manifest)
        val decoded = ProtoPayloadCodec.decodeProbeManifest(bytes)

        assertEquals(manifest, decoded)
        assertEquals(callers, decoded.probes.map { it.outsideCaller })
        val wire = ProtoProbeManifest.parseFrom(bytes)
        assertEquals(ProtoOutsideCallerKind.OVERRIDES_METHOD, wire.getProbes(0).outsideCaller.kind)
        assertEquals("java.lang.Runnable", wire.getProbes(0).outsideCaller.typeName)
        assertEquals(ProtoOutsideCallerKind.CALLBACK_ANNOTATION, wire.getProbes(1).outsideCaller.kind)
    }

    @Test
    fun `a method probe with no outside caller sends no field and decodes to null`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes = listOf(methodProbe()),
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertFalse(ProtoProbeManifest.parseFrom(bytes).getProbes(0).hasOutsideCaller())
        assertEquals(
            null,
            ProtoPayloadCodec
                .decodeProbeManifest(bytes)
                .probes
                .single()
                .outsideCaller,
        )
    }

    @Test
    fun `an outside caller with the zero kind decodes to null, and an unknown kind number is an error`() {
        fun manifestWith(caller: ProtoOutsideCaller.Builder): ByteArray =
            ProtoProbeManifest
                .newBuilder()
                .addProbes(ProtoProbeLocation.newBuilder().setKind(ProtoProbeKind.METHOD).setOutsideCaller(caller))
                .build()
                .toByteArray()

        val unspecified =
            ProtoPayloadCodec.decodeProbeManifest(
                manifestWith(
                    ProtoOutsideCaller.newBuilder().setKind(ProtoOutsideCallerKind.OUTSIDE_CALLER_KIND_UNSPECIFIED).setTypeName("x.Y"),
                ),
            )
        assertEquals(null, unspecified.probes.single().outsideCaller)

        assertFailsWith<IllegalArgumentException> {
            ProtoPayloadCodec.decodeProbeManifest(manifestWith(ProtoOutsideCaller.newBuilder().setKindValue(99).setTypeName("x.Y")))
        }
    }

    @Test
    fun `an outside caller kind only a Go agent sends fails to decode`() {
        for (kind in listOf(
            ProtoOutsideCallerKind.PACKAGE_VARIABLE,
            ProtoOutsideCallerKind.LINKNAME,
            ProtoOutsideCallerKind.CGO_EXPORT,
            ProtoOutsideCallerKind.ASSEMBLY,
        )) {
            val bytes =
                ProtoProbeManifest
                    .newBuilder()
                    .addProbes(
                        ProtoProbeLocation
                            .newBuilder()
                            .setKind(ProtoProbeKind.METHOD)
                            .setOutsideCaller(ProtoOutsideCaller.newBuilder().setKind(kind)),
                    ).build()
                    .toByteArray()

            assertFailsWith<IllegalArgumentException>(kind.name) { ProtoPayloadCodec.decodeProbeManifest(bytes) }
        }
    }

    @Test
    fun `a manifest's failed classes survive a round trip`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                probes = emptyList(),
                failedClasses =
                    listOf(
                        FailedClass("com.example.Broken", 1_700_000_000_000L),
                        FailedClass("com.example.AlsoBroken", 1_700_000_000_500L),
                    ),
            )

        val decoded = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))

        assertEquals(manifest, decoded)
        assertEquals("com.example.Broken", decoded.failedClasses.first().className)
        assertEquals(1_700_000_000_000L, decoded.failedClasses.first().withheldAt)
    }

    @Test
    fun `an enum number this codec does not know is an error on decode, never silently the default`() {
        val batch =
            ProtoDeltaBatch
                .newBuilder()
                .addDeltas(
                    ProtoProbeDelta
                        .newBuilder()
                        .setClassId(1)
                        .setProbeIndex(0)
                        .setKindValue(99)
                        .setHitsTotal(1),
                ).build()
                .toByteArray()
        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeDeltaBatch(batch) }

        val generatedBy =
            ProtoProbeManifest
                .newBuilder()
                .addProbes(
                    ProtoProbeLocation
                        .newBuilder()
                        .setClassId(1)
                        .setKind(ProtoProbeKind.METHOD)
                        .setGeneratedByValue(99),
                ).build()
                .toByteArray()
        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(generatedBy) }

        val discoverySource =
            ProtoProbeManifest
                .newBuilder()
                .addEndpoints(ProtoEndpointLocation.newBuilder().setEndpointId(1).setDiscoverySourceValue(99))
                .build()
                .toByteArray()
        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(discoverySource) }
    }

    @Test
    fun `a delta batch's dependency deltas round-trip through the wire, both ways`() {
        val batch =
            DeltaBatch(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                deltas = emptyList(),
                dependencyDeltas =
                    listOf(
                        DependencyDelta(dependencyId = 0, firstLoadedAt = 1000L, loadedClassesTotal = 12L),
                        DependencyDelta(dependencyId = 3, firstLoadedAt = 2000L, loadedClassesTotal = 1L),
                    ),
            )

        val bytes = ProtoPayloadCodec.encode(batch)
        val wire = ProtoDeltaBatch.parseFrom(bytes)

        assertEquals(2, wire.dependencyDeltasList.size)
        assertEquals(0, wire.dependencyDeltasList[0].dependencyId)
        assertEquals(1000L, wire.dependencyDeltasList[0].firstLoadedAt)
        assertEquals(12L, wire.dependencyDeltasList[0].loadedClassesTotal)
        assertEquals(3, wire.dependencyDeltasList[1].dependencyId)
        assertEquals(batch, ProtoPayloadCodec.decodeDeltaBatch(bytes))
    }

    @Test
    fun `a delta batch with no dependency deltas decodes to an empty list, matching an old payload`() {
        val batch =
            DeltaBatch(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                deltas = emptyList(),
            )

        val decoded = ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch))

        assertTrue(decoded.dependencyDeltas.isEmpty())
        assertEquals(batch, decoded)
    }

    @Test
    fun `a manifest's dependencies round-trip through the wire, with empty group and version as null`() {
        val ordinary =
            DependencyLocation(
                dependencyId = 0,
                identities = listOf(DependencyIdentity("com.squareup.okhttp3", "okhttp", "4.12.0")),
                identitySource = DependencyIdentitySource.POM_PROPERTIES,
                location = "/app/lib/okhttp-4.12.0.jar",
                discoverySource = DependencyDiscoverySource.STARTUP_CLASSPATH,
                classCount = 420,
            )
        val shaded =
            DependencyLocation(
                dependencyId = 1,
                identities =
                    listOf(
                        DependencyIdentity("com.example", "bundle", "2.0"),
                        DependencyIdentity("com.google.guava", "guava", "33.0.0-jre"),
                    ),
                identitySource = DependencyIdentitySource.POM_PROPERTIES,
                location = "BOOT-INF/lib/bundle-2.0.jar",
                discoverySource = DependencyDiscoverySource.STARTUP_CLASSPATH,
                classCount = 9000,
            )
        val filenameOnly =
            DependencyLocation(
                dependencyId = 2,
                identities = listOf(DependencyIdentity(groupId = null, artifactId = "legacy-utils", version = null)),
                identitySource = DependencyIdentitySource.FILENAME,
                location = "WEB-INF/lib/legacy-utils.jar",
                discoverySource = DependencyDiscoverySource.LOAD,
            )
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", null, "run-1"),
                probes = emptyList(),
                dependencies = listOf(ordinary, shaded, filenameOnly),
            )

        val bytes = ProtoPayloadCodec.encode(manifest)
        val wire = ProtoProbeManifest.parseFrom(bytes)

        assertEquals(3, wire.dependenciesList.size)
        assertEquals(ProtoDependencyIdentitySource.POM_PROPERTIES, wire.dependenciesList[0].identitySource)
        assertEquals(ProtoDependencyDiscoverySource.STARTUP_CLASSPATH, wire.dependenciesList[0].discoverySource)
        assertTrue(wire.dependenciesList[0].hasClassCount())
        assertEquals(420, wire.dependenciesList[0].classCount)
        assertEquals(0, wire.dependenciesList[0].dependencyId)
        assertEquals("/app/lib/okhttp-4.12.0.jar", wire.dependenciesList[0].location)
        val wireOrdinaryIdentity = wire.dependenciesList[0].identitiesList.single()
        assertEquals("com.squareup.okhttp3", wireOrdinaryIdentity.groupId)
        assertEquals("okhttp", wireOrdinaryIdentity.artifactId)
        assertEquals("4.12.0", wireOrdinaryIdentity.version)
        assertEquals(2, wire.dependenciesList[1].identitiesCount)
        val wireFilenameOnly = wire.dependenciesList[2]
        assertEquals(ProtoDependencyIdentitySource.FILENAME, wireFilenameOnly.identitySource)
        assertEquals(ProtoDependencyDiscoverySource.LOAD, wireFilenameOnly.discoverySource)
        assertFalse(wireFilenameOnly.hasClassCount())
        assertEquals("", wireFilenameOnly.identitiesList.single().groupId)
        assertEquals("legacy-utils", wireFilenameOnly.identitiesList.single().artifactId)
        assertEquals("", wireFilenameOnly.identitiesList.single().version)
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
    }

    @Test
    fun `a class count of zero is present on the wire and decodes as zero, not null`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", null, "run-1"),
                probes = emptyList(),
                dependencies =
                    listOf(
                        DependencyLocation(
                            dependencyId = 0,
                            identities = listOf(DependencyIdentity("org.webjars", "bootstrap", "5.3.3")),
                            identitySource = DependencyIdentitySource.POM_PROPERTIES,
                            location = "/app/lib/bootstrap-5.3.3.jar",
                            discoverySource = DependencyDiscoverySource.STARTUP_CLASSPATH,
                            classCount = 0,
                        ),
                    ),
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertTrue(
            ProtoProbeManifest
                .parseFrom(bytes)
                .dependenciesList
                .single()
                .hasClassCount(),
        )
        assertEquals(
            0,
            ProtoPayloadCodec
                .decodeProbeManifest(bytes)
                .dependencies
                .single()
                .classCount,
        )
    }

    @Test
    fun `a manifest's class references, external classes and a METHOD probe's referenced classes round-trip`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Checkout",
                            methodName = "pay",
                            methodDescriptor = "()V",
                            line = 10,
                            branchIndex = null,
                            referencedClasses = listOf("okhttp3.OkHttpClient", "com.optional.Missing"),
                        ),
                    ),
                classReferences =
                    listOf(ClassReferences(classId = 0, referencedClasses = listOf("org.springframework.stereotype.Service"))),
                externalClasses =
                    listOf(
                        ExternalClass("okhttp3.OkHttpClient", dependencyId = 0),
                        ExternalClass("org.springframework.stereotype.Service", dependencyId = 1),
                        ExternalClass("com.optional.Missing", dependencyId = null, absent = true),
                    ),
            )

        val bytes = ProtoPayloadCodec.encode(manifest)
        val wire = ProtoProbeManifest.parseFrom(bytes)

        assertEquals(listOf("okhttp3.OkHttpClient", "com.optional.Missing"), wire.probesList.single().referencedClassesList)
        assertEquals(0, wire.classReferencesList.single().classId)
        assertEquals(listOf("org.springframework.stereotype.Service"), wire.classReferencesList.single().referencedClassesList)
        assertEquals(3, wire.externalClassesList.size)
        assertEquals("okhttp3.OkHttpClient", wire.externalClassesList[0].className)
        assertTrue(wire.externalClassesList[0].hasDependencyId())
        assertEquals(0, wire.externalClassesList[0].dependencyId)
        assertEquals(1, wire.externalClassesList[1].dependencyId)
        assertFalse(wire.externalClassesList[0].absent)
        assertFalse(wire.externalClassesList[2].hasDependencyId())
        assertTrue(wire.externalClassesList[2].absent)
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
    }

    @Test
    fun `a declared method's and class's referenced classes and a baseline's external classes round-trip`() {
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                declaredClasses =
                    listOf(
                        DeclaredClass(
                            className = "com.example.Foo",
                            methods =
                                listOf(
                                    DeclaredMethod(
                                        methodName = "bar",
                                        methodDescriptor = "()V",
                                        referencedClasses = listOf("okhttp3.Request"),
                                    ),
                                ),
                            superClassName = "java.lang.Object",
                            referencedClasses = listOf("jakarta.inject.Singleton"),
                        ),
                    ),
                scannedAt = 1000L,
                externalClasses =
                    listOf(
                        ExternalClass("okhttp3.Request", dependencyId = 0),
                        ExternalClass("jakarta.inject.Singleton", dependencyId = null, absent = true),
                    ),
            )

        val bytes = ProtoPayloadCodec.encode(baseline)
        val wire = ProtoStaticBaseline.parseFrom(bytes)
        val decoded = ProtoPayloadCodec.decodeStaticBaseline(bytes)

        val wireClass = wire.declaredClassesList.single()
        assertEquals(listOf("jakarta.inject.Singleton"), wireClass.referencedClassesList)
        assertEquals(listOf("okhttp3.Request"), wireClass.methodsList.single().referencedClassesList)
        assertEquals(listOf("okhttp3.Request", "jakarta.inject.Singleton"), wire.externalClassesList.map { it.className })
        assertEquals(0, wire.externalClassesList[0].dependencyId)
        assertTrue(wire.externalClassesList[1].absent)
        assertEquals(baseline, decoded)
        assertEquals(
            listOf("okhttp3.Request"),
            decoded.declaredClasses
                .single()
                .methods
                .single()
                .referencedClasses,
        )
        assertEquals(listOf("jakarta.inject.Singleton"), decoded.declaredClasses.single().referencedClasses)
        assertEquals(2, decoded.externalClasses.size)
    }

    @Test
    fun `a manifest and a baseline with no dependency fields decode to empty lists, matching an old payload`() {
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", null, "", null, "run-1"),
                probes =
                    listOf(
                        ProbeLocation(
                            classId = 0,
                            probeIndex = 0,
                            kind = ProbeKind.METHOD,
                            className = "com.example.Checkout",
                            methodName = "pay",
                            methodDescriptor = "()V",
                            line = 10,
                            branchIndex = null,
                        ),
                    ),
            )
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", null, "instance-1", null, "run-1"),
                declaredClasses =
                    listOf(DeclaredClass("com.example.Foo", listOf(DeclaredMethod("bar", "()V")), superClassName = "java.lang.Object")),
                scannedAt = 1000L,
            )

        val decodedManifest = ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest))
        val decodedBaseline = ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline))

        assertTrue(decodedManifest.dependencies.isEmpty())
        assertTrue(decodedManifest.classReferences.isEmpty())
        assertTrue(decodedManifest.externalClasses.isEmpty())
        assertTrue(
            decodedManifest.probes
                .single()
                .referencedClasses
                .isEmpty(),
        )
        assertEquals(manifest, decodedManifest)
        assertTrue(decodedBaseline.externalClasses.isEmpty())
        assertTrue(
            decodedBaseline.declaredClasses
                .single()
                .referencedClasses
                .isEmpty(),
        )
        assertTrue(
            decodedBaseline.declaredClasses
                .single()
                .methods
                .single()
                .referencedClasses
                .isEmpty(),
        )
        assertEquals(baseline, decodedBaseline)
    }

    @Test
    fun `a manifest's references recorded flag round-trips through the wire, both ways`() {
        val recording =
            ProbeManifest(ResourceAttributes("checkout", "1.0.0", "instance-1", null, "run-1"), emptyList(), referencesRecorded = true)
        val notRecording = recording.copy(referencesRecorded = false)

        assertTrue(ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(recording)).referencesRecorded)
        assertFalse(ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(notRecording)).referencesRecorded)
        assertEquals(recording, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(recording)))
        assertEquals(notRecording, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(notRecording)))
    }

    @Test
    fun `a manifest with no references recorded field set decodes as false, matching an old payload`() {
        val wireBytes =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout"))
                .build()
                .toByteArray()

        assertFalse(ProtoPayloadCodec.decodeProbeManifest(wireBytes).referencesRecorded)
    }

    @Test
    fun `a manifest's dependencies listed flag round-trips through the wire, both ways`() {
        val listed =
            ProbeManifest(ResourceAttributes("checkout", "1.0.0", "instance-1", null, "run-1"), emptyList(), dependenciesListed = true)
        val notListed = listed.copy(dependenciesListed = false)

        assertTrue(ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(listed)).dependenciesListed)
        assertFalse(ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(notListed)).dependenciesListed)
        assertEquals(listed, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(listed)))
        assertEquals(notListed, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(notListed)))
    }

    @Test
    fun `a manifest with no dependencies listed field set decodes as false, matching an old payload`() {
        val wireBytes =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout"))
                .build()
                .toByteArray()

        assertFalse(ProtoPayloadCodec.decodeProbeManifest(wireBytes).dependenciesListed)
    }

    @Test
    fun `a dependency with an unspecified or unknown identity or discovery source fails to decode`() {
        fun manifestWith(dependency: ProtoDependencyLocation.Builder): ByteArray =
            ProtoProbeManifest
                .newBuilder()
                .addDependencies(dependency)
                .build()
                .toByteArray()

        fun validDependency(): ProtoDependencyLocation.Builder =
            ProtoDependencyLocation
                .newBuilder()
                .setDependencyId(0)
                .addIdentities(ProtoDependencyIdentity.newBuilder().setArtifactId("okhttp"))
                .setIdentitySource(ProtoDependencyIdentitySource.POM_PROPERTIES)
                .setLocation("okhttp.jar")
                .setDiscoverySource(ProtoDependencyDiscoverySource.STARTUP_CLASSPATH)

        ProtoPayloadCodec.decodeProbeManifest(manifestWith(validDependency()))

        val invalid =
            listOf(
                validDependency().setIdentitySource(ProtoDependencyIdentitySource.DEPENDENCY_IDENTITY_SOURCE_UNSPECIFIED),
                validDependency().setIdentitySourceValue(99),
                validDependency().setDiscoverySource(ProtoDependencyDiscoverySource.DEPENDENCY_DISCOVERY_SOURCE_UNSPECIFIED),
                validDependency().setDiscoverySourceValue(99),
            )
        for (dependency in invalid) {
            assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(manifestWith(dependency)) }
        }
    }

    @Test
    fun `a dependency with no identities fails to decode`() {
        val manifest =
            ProtoProbeManifest
                .newBuilder()
                .addDependencies(
                    ProtoDependencyLocation
                        .newBuilder()
                        .setDependencyId(0)
                        .setIdentitySource(ProtoDependencyIdentitySource.FILENAME)
                        .setLocation("mystery.jar")
                        .setDiscoverySource(ProtoDependencyDiscoverySource.LOAD),
                ).build()
                .toByteArray()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(manifest) }
    }

    @Test
    fun `an external class that is both mapped and absent, or neither, fails to decode and names the class`() {
        val both =
            ProtoExternalClass
                .newBuilder()
                .setClassName("com.example.Both")
                .setDependencyId(0)
                .setAbsent(true)
        val neither = ProtoExternalClass.newBuilder().setClassName("com.example.Neither")

        for (externalClass in listOf(both, neither)) {
            val manifest =
                ProtoProbeManifest
                    .newBuilder()
                    .addExternalClasses(externalClass)
                    .build()
                    .toByteArray()
            val baseline =
                ProtoStaticBaseline
                    .newBuilder()
                    .addExternalClasses(externalClass)
                    .build()
                    .toByteArray()

            val manifestError = assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(manifest) }
            val baselineError = assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeStaticBaseline(baseline) }
            assertTrue(manifestError.message!!.contains(externalClass.className), manifestError.message)
            assertTrue(baselineError.message!!.contains(externalClass.className), baselineError.message)
        }
    }

    @Test
    fun `an external class must be exactly one of mapped to a dependency or absent`() {
        assertFailsWith<IllegalArgumentException> { ExternalClass("x", 1, absent = true) }
        assertFailsWith<IllegalArgumentException> { ExternalClass("x", null) }
    }

    @Test
    fun `a dependency location must carry at least one identity`() {
        assertFailsWith<IllegalArgumentException> {
            DependencyLocation(
                dependencyId = 0,
                identities = emptyList(),
                identitySource = DependencyIdentitySource.FILENAME,
                location = "mystery.jar",
                discoverySource = DependencyDiscoverySource.LOAD,
            )
        }
    }

    private fun origin(
        generatedBy: GeneratedBy = GeneratedBy.NONE,
        unreadShape: UnreadShape = UnreadShape.NONE,
    ) = ProbeLocation(
        classId = 0,
        probeIndex = 0,
        kind = ProbeKind.METHOD,
        className = "com.example.Foo",
        methodName = "bar",
        methodDescriptor = "()V",
        line = 10,
        branchIndex = null,
        generatedBy = generatedBy,
        unreadShape = unreadShape,
    )

    @Test
    fun `a probe location's origin round-trips as none, generated and unread, and none leaves the oneof unset`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")
        for (location in listOf(origin(), origin(generatedBy = GeneratedBy.CASE_CLASS), origin(unreadShape = UnreadShape.SCALA_ENUM))) {
            val manifest = ProbeManifest(resource = resource, probes = listOf(location))
            val bytes = ProtoPayloadCodec.encode(manifest)
            assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        }

        val none = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(ProbeManifest(resource, listOf(origin())))).probesList.single()
        assertEquals(ProtoProbeLocation.OriginCase.ORIGIN_NOT_SET, none.originCase)
        val generated =
            ProtoProbeManifest
                .parseFrom(
                    ProtoPayloadCodec.encode(ProbeManifest(resource, listOf(origin(generatedBy = GeneratedBy.ENUM)))),
                ).probesList
                .single()
        assertEquals(ProtoProbeLocation.OriginCase.GENERATED_BY, generated.originCase)
        val unread =
            ProtoProbeManifest
                .parseFrom(ProtoPayloadCodec.encode(ProbeManifest(resource, listOf(origin(unreadShape = UnreadShape.STRING_SWITCH)))))
                .probesList
                .single()
        assertEquals(ProtoProbeLocation.OriginCase.UNREAD_SHAPE, unread.originCase)
        assertEquals(ProtoUnreadShape.UNREAD_SHAPE_STRING_SWITCH, unread.unreadShape)
    }

    @Test
    fun `every generated-by value round-trips through a probe location and a declared method`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")
        val marks = GeneratedBy.entries
        val manifest = ProbeManifest(resource, marks.map { origin(generatedBy = it) })
        val baseline =
            StaticBaseline(
                resource,
                listOf(DeclaredClass("com.example.Foo", methods = marks.map { DeclaredMethod("m", "()V", generatedBy = it) })),
                scannedAt = 1L,
            )

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline)))
        assertEquals(14, marks.size)
        assertEquals(12, ProtoGeneratedBy.TRAIT_FORWARDER_VALUE)
        assertEquals(13, ProtoGeneratedBy.CLASS_DELEGATION_VALUE)
        assertEquals(14, ProtoGeneratedBy.GO_GENERATED_FILE_VALUE)
        assertEquals(4, ProtoDependencyIdentitySource.GO_MODULE_VALUE)
        assertEquals(3, ProtoDependencyDiscoverySource.BUILD_INFO_VALUE)
    }

    @Test
    fun `every unread shape round-trips through a probe location`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")
        val shapes = UnreadShape.entries.filter { it != UnreadShape.NONE }
        val manifest = ProbeManifest(resource, shapes.map { origin(unreadShape = it) })

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
        assertEquals(10, shapes.size)
    }

    @Test
    fun `a probe location or declared method refuses to be generated and unread at once`() {
        assertFailsWith<IllegalArgumentException> { origin(GeneratedBy.ENUM, UnreadShape.CASE_CLASS) }
        assertFailsWith<IllegalArgumentException> {
            DeclaredMethod("m", "()V", generatedBy = GeneratedBy.ENUM, unreadShape = UnreadShape.CASE_CLASS)
        }
        assertFailsWith<IllegalArgumentException> {
            BranchOutcome(0, BranchRole.TAKEN, routine = RoutineKind.THROW_ONLY, unreadShape = UnreadShape.CASE_CLASS)
        }
    }

    @Test
    fun `a declared method's origin round-trips as none, generated and unread`() {
        val methods =
            listOf(
                DeclaredMethod("none", "()V"),
                DeclaredMethod("generated", "()V", generatedBy = GeneratedBy.SCALA_OBJECT),
                DeclaredMethod("unread", "()V", unreadShape = UnreadShape.MULTIFILE_FACADE),
            )
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1"),
                declaredClasses = listOf(DeclaredClass(className = "com.example.Foo", methods = methods)),
                scannedAt = 1000L,
            )

        val bytes = ProtoPayloadCodec.encode(baseline)

        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(bytes))
        val wire =
            ProtoStaticBaseline
                .parseFrom(bytes)
                .declaredClassesList
                .single()
                .methodsList
        assertEquals(
            listOf(
                dev.otherlode.proto.DeclaredMethod.OriginCase.ORIGIN_NOT_SET,
                dev.otherlode.proto.DeclaredMethod.OriginCase.GENERATED_BY,
                dev.otherlode.proto.DeclaredMethod.OriginCase.UNREAD_SHAPE,
            ),
            wire.map { it.originCase },
        )
    }

    @Test
    fun `a branch outcome's origin round-trips as none, routine and unread`() {
        val site =
            BranchSite(
                siteIndex = 0,
                siteKey = null,
                line = 12,
                outcomes =
                    listOf(
                        BranchOutcome(0, BranchRole.TAKEN),
                        BranchOutcome(1, BranchRole.FALL_THROUGH, routine = RoutineKind.THROW_ONLY),
                        BranchOutcome(2, BranchRole.CASE, caseKey = 1, unreadShape = UnreadShape.COROUTINE_MACHINERY),
                    ),
            )
        val manifest =
            ProbeManifest(
                resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1"),
                probes = listOf(origin().copy(branchSites = listOf(site))),
            )

        val bytes = ProtoPayloadCodec.encode(manifest)

        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(bytes))
        val outcomes =
            ProtoProbeManifest
                .parseFrom(bytes)
                .probesList
                .single()
                .branchSitesList
                .single()
                .outcomesList
        assertEquals(
            listOf(
                ProtoBranchOutcome.OriginCase.ORIGIN_NOT_SET,
                ProtoBranchOutcome.OriginCase.ROUTINE,
                ProtoBranchOutcome.OriginCase.UNREAD_SHAPE,
            ),
            outcomes.map { it.originCase },
        )
    }

    @Test
    fun `an unrecognized unread shape number on the wire is rejected like an unrecognized generated-by`() {
        val wire =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .addProbes(ProtoProbeLocation.newBuilder().setKind(ProtoProbeKind.METHOD).setUnreadShapeValue(99))
                .build()
                .toByteArray()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(wire) }
    }

    @Test
    fun `the agent version round-trips on every payload and defaults to empty`() {
        val resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1", agentVersion = "0.9.1")

        val batch = DeltaBatch(resource, emptyList())
        val manifest = ProbeManifest(resource, emptyList())
        val baseline = StaticBaseline(resource, emptyList(), scannedAt = 1000L)

        assertEquals("0.9.1", ProtoPayloadCodec.decodeDeltaBatch(ProtoPayloadCodec.encode(batch)).resource.agentVersion)
        assertEquals("0.9.1", ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)).resource.agentVersion)
        assertEquals("0.9.1", ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline)).resource.agentVersion)
        assertEquals("", ResourceAttributes("checkout", null, "i", null, "r").agentVersion)
    }

    @Test
    fun `fields stripped round-trips on every payload and defaults to false`() {
        for (stripped in listOf(true, false)) {
            val resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1", fieldsStripped = stripped)
            val batch = ProtoPayloadCodec.encode(DeltaBatch(resource, emptyList()))
            val manifest = ProtoPayloadCodec.encode(ProbeManifest(resource, emptyList()))
            val baseline = ProtoPayloadCodec.encode(StaticBaseline(resource, emptyList(), scannedAt = 1000L))

            assertEquals(stripped, ProtoDeltaBatch.parseFrom(batch).resource.fieldsStripped)
            assertEquals(stripped, ProtoPayloadCodec.decodeDeltaBatch(batch).resource.fieldsStripped)
            assertEquals(stripped, ProtoPayloadCodec.decodeProbeManifest(manifest).resource.fieldsStripped)
            assertEquals(stripped, ProtoPayloadCodec.decodeStaticBaseline(baseline).resource.fieldsStripped)
        }
        assertFalse(ResourceAttributes("checkout", null, "i", null, "r").fieldsStripped)
    }

    @Test
    fun `manifest confirmed round-trips on every payload and defaults to false`() {
        for (confirmed in listOf(true, false)) {
            val resource = ResourceAttributes("checkout", "1.0.0", "instance-1", "prod", "run-1", manifestConfirmed = confirmed)
            val batch = ProtoPayloadCodec.encode(DeltaBatch(resource, emptyList()))
            val manifest = ProtoPayloadCodec.encode(ProbeManifest(resource, emptyList()))
            val baseline = ProtoPayloadCodec.encode(StaticBaseline(resource, emptyList(), scannedAt = 1000L))

            assertEquals(confirmed, ProtoDeltaBatch.parseFrom(batch).resource.manifestConfirmed)
            assertEquals(confirmed, ProtoPayloadCodec.decodeDeltaBatch(batch).resource.manifestConfirmed)
            assertEquals(confirmed, ProtoPayloadCodec.decodeProbeManifest(manifest).resource.manifestConfirmed)
            assertEquals(confirmed, ProtoPayloadCodec.decodeStaticBaseline(baseline).resource.manifestConfirmed)
        }
        assertFalse(ResourceAttributes("checkout", null, "i", null, "r").manifestConfirmed)
    }

    @Test
    fun `an origin oneof set to its unspecified value decodes as the model's none`() {
        val resource = ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1")

        fun method() = ProtoProbeLocation.newBuilder().setKind(ProtoProbeKind.METHOD)

        fun outcome() = ProtoBranchOutcome.newBuilder().setRole(ProtoBranchRole.TAKEN)

        fun site(outcome: ProtoBranchOutcome.Builder) = ProtoBranchSite.newBuilder().addOutcomes(outcome)
        val manifest =
            ProtoProbeManifest
                .newBuilder()
                .setResource(resource)
                .addProbes(method().setGeneratedBy(ProtoGeneratedBy.GENERATED_BY_UNSPECIFIED))
                .addProbes(method().setUnreadShape(ProtoUnreadShape.UNREAD_SHAPE_UNSPECIFIED))
                .addProbes(method().addBranchSites(site(outcome().setRoutine(ProtoRoutineKind.ROUTINE_KIND_UNSPECIFIED))))
                .addProbes(method().addBranchSites(site(outcome().setUnreadShape(ProtoUnreadShape.UNREAD_SHAPE_UNSPECIFIED))))
                .build()

        val decoded = ProtoPayloadCodec.decodeProbeManifest(manifest.toByteArray())

        assertTrue(decoded.probes.all { it.generatedBy == GeneratedBy.NONE && it.unreadShape == UnreadShape.NONE })
        val outcomes = decoded.probes.flatMap { probe -> probe.branchSites.flatMap { it.outcomes } }
        assertEquals(2, outcomes.size)
        assertTrue(outcomes.all { it.routine == RoutineKind.NONE && it.unreadShape == UnreadShape.NONE })

        fun declared(name: String) = ProtoDeclaredMethod.newBuilder().setMethodName(name).setMethodDescriptor("()V")
        val baseline =
            ProtoStaticBaseline
                .newBuilder()
                .setResource(resource)
                .setChunkCount(1)
                .addDeclaredClasses(
                    ProtoDeclaredClass
                        .newBuilder()
                        .setClassName("com.acme.Foo")
                        .addMethods(declared("a").setGeneratedBy(ProtoGeneratedBy.GENERATED_BY_UNSPECIFIED))
                        .addMethods(declared("b").setUnreadShape(ProtoUnreadShape.UNREAD_SHAPE_UNSPECIFIED)),
                ).build()
        val methods =
            ProtoPayloadCodec
                .decodeStaticBaseline(baseline.toByteArray())
                .declaredClasses
                .single()
                .methods
        assertEquals(2, methods.size)
        assertTrue(methods.all { it.generatedBy == GeneratedBy.NONE && it.unreadShape == UnreadShape.NONE })
    }

    @Test
    fun `the string switch unread shape is wire number 7 and round-trips`() {
        assertEquals(7, ProtoUnreadShape.UNREAD_SHAPE_STRING_SWITCH.number)
        val resource = ResourceAttributes("checkout", "1.0.0", "", null, "run-1")
        val manifest = ProbeManifest(resource, listOf(origin(unreadShape = UnreadShape.STRING_SWITCH)))
        val wire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest)).probesList.single()

        assertEquals(7, wire.unreadShapeValue)
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
    }

    private val sbomResource = ResourceAttributes("checkout", "1.0.0", "instance-1", null, "run-1")

    private fun sbomManifest(report: SbomReport?) = ProbeManifest(resource = sbomResource, probes = emptyList(), sbom = report)

    private fun sbomDependency(
        match: SbomMatch,
        ref: String?,
    ) = DependencyLocation(
        dependencyId = 0,
        identities = listOf(DependencyIdentity(null, "legacy-utils", "1.0")),
        identitySource = DependencyIdentitySource.FILENAME,
        location = "lib/legacy-utils-1.0.jar",
        discoverySource = DependencyDiscoverySource.STARTUP_CLASSPATH,
        sbomMatch = match,
        sbomRef = ref,
    )

    @Test
    fun `a manifest's SBOM report round-trips with its components and dependency entries`() {
        val report =
            SbomReport(
                state = SbomState.FOUND,
                location = "META-INF/sbom/application.cdx.json",
                rootRef = "app",
                components =
                    listOf(
                        SbomComponent("pkg:maven/org.springframework/spring-core@6.1.0", "org.springframework", "spring-core", "6.1.0"),
                        SbomComponent("local-lib", null, "local-lib", "1.0"),
                    ),
                dependencies =
                    listOf(
                        SbomDependency("app", listOf("pkg:maven/org.springframework/spring-core@6.1.0", "local-lib")),
                        SbomDependency("local-lib", emptyList()),
                    ),
            )
        val manifest = sbomManifest(report)

        val wire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertTrue(wire.hasSbom())
        assertEquals("", wire.sbom.componentsList[1].group)
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
    }

    @Test
    fun `each SBOM component scope round-trips`() {
        val components = SbomScope.entries.map { SbomComponent("c-$it", null, "c", "1", scope = it) }
        val manifest = sbomManifest(SbomReport(SbomState.FOUND, rootRef = "app", components = components))

        val wire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertEquals(
            listOf(
                ProtoSbomScope.SBOM_SCOPE_UNSPECIFIED,
                ProtoSbomScope.SBOM_SCOPE_REQUIRED,
                ProtoSbomScope.SBOM_SCOPE_OPTIONAL,
                ProtoSbomScope.SBOM_SCOPE_EXCLUDED,
            ),
            wire.sbom.componentsList.map { it.scope },
        )
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
    }

    @Test
    fun `an unrecognized SBOM component scope on the wire is rejected`() {
        val wire =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoResourceAttributes.newBuilder().setServiceName("checkout").setRunId("run-1"))
                .setSbom(
                    ProtoSbomReport
                        .newBuilder()
                        .setState(ProtoSbomState.SBOM_FOUND)
                        .addComponents(
                            ProtoSbomComponent
                                .newBuilder()
                                .setRef("c")
                                .setName("c")
                                .setScopeValue(99),
                        ),
                ).build()

        assertFailsWith<IllegalArgumentException> { ProtoPayloadCodec.decodeProbeManifest(wire.toByteArray()) }
    }

    @Test
    fun `an unreadable and a not-found SBOM report round-trip`() {
        val unreadable = sbomManifest(SbomReport(SbomState.UNREADABLE, reason = "unexpected end of input", location = "/app/bom.json"))
        val notFound = sbomManifest(SbomReport(SbomState.NOT_FOUND))

        assertEquals(unreadable, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(unreadable)))
        assertEquals(notFound, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(notFound)))
    }

    @Test
    fun `a dependency's SBOM match and ref round-trip`() {
        val manifest =
            ProbeManifest(
                resource = sbomResource,
                probes = emptyList(),
                dependencies =
                    listOf(
                        sbomDependency(SbomMatch.MATCHED, "local-lib"),
                        sbomDependency(SbomMatch.NOT_LISTED, null),
                        sbomDependency(SbomMatch.AMBIGUOUS, null),
                    ),
            )

        val wire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertEquals(ProtoSbomMatch.SBOM_MATCHED, wire.dependenciesList[0].sbomMatch)
        assertEquals("local-lib", wire.dependenciesList[0].sbomRef)
        assertEquals("", wire.dependenciesList[1].sbomRef)
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
    }

    @Test
    fun `a manifest without an SBOM report encodes the bytes it encoded before the SBOM fields existed`() {
        val manifest =
            ProbeManifest(
                resource = sbomResource,
                probes = emptyList(),
                dependencies = listOf(sbomDependency(SbomMatch.UNSPECIFIED, null)),
            )
        val withoutNewFields =
            ProtoProbeManifest
                .newBuilder()
                .setResource(ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest)).resource)
                .addDependencies(
                    ProtoDependencyLocation
                        .newBuilder()
                        .setDependencyId(0)
                        .addIdentities(ProtoDependencyIdentity.newBuilder().setArtifactId("legacy-utils").setVersion("1.0"))
                        .setIdentitySource(ProtoDependencyIdentitySource.FILENAME)
                        .setLocation("lib/legacy-utils-1.0.jar")
                        .setDiscoverySource(ProtoDependencyDiscoverySource.STARTUP_CLASSPATH),
                ).build()

        val encoded = ProtoPayloadCodec.encode(manifest)

        assertEquals(withoutNewFields.toByteString(), ByteString.copyFrom(encoded))
        assertFalse(ProtoProbeManifest.parseFrom(encoded).hasSbom())
        assertEquals(null, ProtoPayloadCodec.decodeProbeManifest(encoded).sbom)
    }

    @Test
    fun `a dependency's SBOM ref is set exactly when it matched`() {
        assertFailsWith<IllegalArgumentException> { sbomDependency(SbomMatch.MATCHED, null) }
        assertFailsWith<IllegalArgumentException> { sbomDependency(SbomMatch.NOT_LISTED, "x") }
        assertFailsWith<IllegalArgumentException> { sbomDependency(SbomMatch.UNSPECIFIED, "x") }
        assertFailsWith<IllegalArgumentException> { sbomDependency(SbomMatch.MATCHED, "") }
        assertFailsWith<IllegalArgumentException> { sbomDependency(SbomMatch.NOT_LISTED, "") }
    }

    @Test
    fun `an SBOM report weighs its components, dependency entries and depends-on strings`() {
        val bare = ProtoPayloadCodec.weightOf(sbomManifest(null))
        val report =
            SbomReport(
                state = SbomState.FOUND,
                components = listOf(SbomComponent("a", null, "a", "1"), SbomComponent("b", null, "b", "1")),
                dependencies = listOf(SbomDependency("a", listOf("b")), SbomDependency("b", emptyList())),
            )

        val weight = ProtoPayloadCodec.weightOf(sbomManifest(report))

        assertEquals(bare.elements + 1 + 2 + 2 + 1, weight.elements)
        assertTrue(weight.bytes > bare.bytes)
    }

    @Test
    fun `a manifest's classes with nothing to probe round-trip with their references`() {
        val manifest =
            ProbeManifest(
                resource = sbomResource,
                probes = emptyList(),
                nothingToProbeClasses =
                    listOf(
                        NothingToProbeClass("com.acme.OwnerRepository", listOf("org.springframework.data.jpa.repository.JpaRepository")),
                        NothingToProbeClass("com.acme.Marker", emptyList()),
                    ),
            )

        val wire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))

        assertEquals(listOf("com.acme.OwnerRepository", "com.acme.Marker"), wire.nothingToProbeClassesList.map { it.className })
        assertEquals(manifest, ProtoPayloadCodec.decodeProbeManifest(ProtoPayloadCodec.encode(manifest)))
    }

    @Test
    fun `a baseline's unprobed references and its recorded flag round-trip`() {
        val baseline =
            StaticBaseline(
                resource = sbomResource,
                declaredClasses = emptyList(),
                unprobedClasses =
                    listOf(
                        UnprobedClass("com.acme.OwnerRepository", "no concrete methods to probe", listOf("org.acme.lib.Base")),
                        UnprobedClass("com.acme.Marker", "no concrete methods to probe"),
                    ),
                scannedAt = 1L,
                unprobedReferencesRecorded = true,
            )

        val wire = ProtoStaticBaseline.parseFrom(ProtoPayloadCodec.encode(baseline))

        assertTrue(wire.unprobedReferencesRecorded)
        assertEquals(listOf("org.acme.lib.Base"), wire.unprobedClassesList[0].referencedClassesList)
        assertEquals(baseline, ProtoPayloadCodec.decodeStaticBaseline(ProtoPayloadCodec.encode(baseline)))
    }

    @Test
    fun `a manifest and a baseline that leave the nothing-to-probe fields unset encode as before`() {
        val manifest = ProbeManifest(resource = sbomResource, probes = emptyList())
        val baseline =
            StaticBaseline(sbomResource, emptyList(), unprobedClasses = listOf(UnprobedClass("com.acme.Marker", "r")), scannedAt = 1L)

        val manifestWire = ProtoProbeManifest.parseFrom(ProtoPayloadCodec.encode(manifest))
        val baselineWire = ProtoStaticBaseline.parseFrom(ProtoPayloadCodec.encode(baseline))

        assertEquals(
            manifestWire
                .toBuilder()
                .clearNothingToProbeClasses()
                .build()
                .toByteString(),
            ProtoPayloadCodec.encode(manifest).let { ByteString.copyFrom(it) },
        )
        assertEquals(
            baselineWire
                .toBuilder()
                .clearUnprobedReferencesRecorded()
                .build()
                .toByteString(),
            ProtoPayloadCodec.encode(baseline).let { ByteString.copyFrom(it) },
        )
        assertFalse(baselineWire.unprobedReferencesRecorded)
        assertEquals(
            ProtoUnprobedClass
                .newBuilder()
                .setClassName("com.acme.Marker")
                .setReason("r")
                .build()
                .toByteString(),
            baselineWire.unprobedClassesList.single().toByteString(),
        )
    }

    @Test
    fun `a class with nothing to probe weighs as one element per entry and one per reference`() {
        val entry = NothingToProbeClass("com.acme.OwnerRepository", listOf("a.B", "c.D"))

        val weight = ProtoPayloadCodec.entryWeight(entry)

        assertEquals(3L, weight.elements)
    }
}
