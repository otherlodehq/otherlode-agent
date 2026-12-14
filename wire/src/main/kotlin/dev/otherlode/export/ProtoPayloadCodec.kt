package dev.otherlode.export

import com.google.protobuf.CodedOutputStream
import com.google.protobuf.Descriptors
import com.google.protobuf.Descriptors.FieldDescriptor
import com.google.protobuf.Message
import dev.otherlode.proto.BodyKind as ProtoBodyKind
import dev.otherlode.proto.BranchOutcome as ProtoBranchOutcome
import dev.otherlode.proto.BranchRole as ProtoBranchRole
import dev.otherlode.proto.BranchSite as ProtoBranchSite
import dev.otherlode.proto.CallEdge as ProtoCallEdge
import dev.otherlode.proto.CallEdgeKind as ProtoCallEdgeKind
import dev.otherlode.proto.ClassFailedToInitialize as ProtoClassFailedToInitialize
import dev.otherlode.proto.ClassListing as ProtoClassListing
import dev.otherlode.proto.ClassLocation as ProtoClassLocation
import dev.otherlode.proto.ClassReferences as ProtoClassReferences
import dev.otherlode.proto.ConditionPart as ProtoConditionPart
import dev.otherlode.proto.ConditionPartKind as ProtoConditionPartKind
import dev.otherlode.proto.DeclaredClass as ProtoDeclaredClass
import dev.otherlode.proto.DeclaredMethod as ProtoDeclaredMethod
import dev.otherlode.proto.DeltaBatch as ProtoDeltaBatch
import dev.otherlode.proto.DependencyDelta as ProtoDependencyDelta
import dev.otherlode.proto.DependencyDiscoverySource as ProtoDependencyDiscoverySource
import dev.otherlode.proto.DependencyIdentity as ProtoDependencyIdentity
import dev.otherlode.proto.DependencyIdentitySource as ProtoDependencyIdentitySource
import dev.otherlode.proto.DependencyLocation as ProtoDependencyLocation
import dev.otherlode.proto.DisabledEndpointModule as ProtoDisabledEndpointModule
import dev.otherlode.proto.DisabledEndpointModuleKind as ProtoDisabledEndpointModuleKind
import dev.otherlode.proto.EndpointDelta as ProtoEndpointDelta
import dev.otherlode.proto.EndpointDiscoverySource as ProtoEndpointDiscoverySource
import dev.otherlode.proto.EndpointLocation as ProtoEndpointLocation
import dev.otherlode.proto.EndpointTemplateKind as ProtoEndpointTemplateKind
import dev.otherlode.proto.ExternalClass as ProtoExternalClass
import dev.otherlode.proto.FailedClass as ProtoFailedClass
import dev.otherlode.proto.FrameworkMarker as ProtoFrameworkMarker
import dev.otherlode.proto.GeneratedBy as ProtoGeneratedBy
import dev.otherlode.proto.IncludeRules as ProtoIncludeRules
import dev.otherlode.proto.InitializationFailure as ProtoInitializationFailure
import dev.otherlode.proto.KotlinKind as ProtoKotlinKind
import dev.otherlode.proto.LineRange as ProtoLineRange
import dev.otherlode.proto.NothingToProbeClass as ProtoNothingToProbeClass
import dev.otherlode.proto.OutsideCaller as ProtoOutsideCaller
import dev.otherlode.proto.OutsideCallerKind as ProtoOutsideCallerKind
import dev.otherlode.proto.ProbeDelta as ProtoProbeDelta
import dev.otherlode.proto.ProbeKind as ProtoProbeKind
import dev.otherlode.proto.ProbeLocation as ProtoProbeLocation
import dev.otherlode.proto.ProbeManifest as ProtoProbeManifest
import dev.otherlode.proto.ResourceAttributes as ProtoResourceAttributes
import dev.otherlode.proto.RoutineKind as ProtoRoutineKind
import dev.otherlode.proto.SbomComponent as ProtoSbomComponent
import dev.otherlode.proto.SbomDependency as ProtoSbomDependency
import dev.otherlode.proto.SbomMatch as ProtoSbomMatch
import dev.otherlode.proto.SbomReport as ProtoSbomReport
import dev.otherlode.proto.SbomScope as ProtoSbomScope
import dev.otherlode.proto.SbomState as ProtoSbomState
import dev.otherlode.proto.SkippedClass as ProtoSkippedClass
import dev.otherlode.proto.StaticBaseline as ProtoStaticBaseline
import dev.otherlode.proto.UnprobedClass as ProtoUnprobedClass
import dev.otherlode.proto.UnreadShape as ProtoUnreadShape
import dev.otherlode.proto.UnreadableClass as ProtoUnreadableClass
import dev.otherlode.proto.UnreportedClass as ProtoUnreportedClass

/**
 * Encodes and decodes [DeltaBatch], [ProbeManifest], [StaticBaseline] and [ClassListing] to and from the wire
 * schema defined in `otherlode.proto`, without exposing the generated protobuf classes.
 */
object ProtoPayloadCodec {
    fun encode(batch: DeltaBatch): ByteArray = toProto(batch).toByteArray()

    fun encode(manifest: ProbeManifest): ByteArray = toProto(manifest).toByteArray()

    fun encode(baseline: StaticBaseline): ByteArray = toProto(baseline).toByteArray()

    fun decodeDeltaBatch(bytes: ByteArray): DeltaBatch = fromProto(ProtoDeltaBatch.parseFrom(bytes))

    fun decodeProbeManifest(bytes: ByteArray): ProbeManifest = fromProto(ProtoProbeManifest.parseFrom(bytes))

    fun decodeStaticBaseline(bytes: ByteArray): StaticBaseline = fromProto(ProtoStaticBaseline.parseFrom(bytes))

    fun encode(listing: ClassListing): ByteArray = toProto(listing).toByteArray()

    fun decodeClassListing(bytes: ByteArray): ClassListing = fromProto(ProtoClassListing.parseFrom(bytes))

    /**
     * The encoded size and element count of [batch], with its send-time fields, such as
     * [DeltaBatch.payloadSequence], set to their widest values.
     */
    fun weightOf(batch: DeltaBatch): PayloadWeight =
        weightOf(
            toProto(
                batch.copy(
                    resource = batch.resource.copy(manifestConfirmed = true),
                    finalFlush = true,
                    flushComplete = true,
                    payloadSequence = Long.MAX_VALUE,
                    countsPendingSince = Long.MAX_VALUE,
                    starting = true,
                ),
            ),
        )

    /**
     * The encoded size and element count of [manifest], with its send-time fields, such as
     * [ProbeManifest.payloadSequence], set to their widest values.
     */
    fun weightOf(manifest: ProbeManifest): PayloadWeight =
        weightOf(
            toProto(
                manifest.copy(
                    resource = manifest.resource.copy(manifestConfirmed = true),
                    referencesRecorded = true,
                    dependenciesListed = true,
                    payloadSequence = Long.MAX_VALUE,
                    countsPendingSince = Long.MAX_VALUE,
                    unplacedVerificationFailures = Long.MAX_VALUE,
                    verifierRejectionsWatched = true,
                    classListingBlind = true,
                    starting = true,
                ),
            ),
        )

    /** The encoded size and element count of [baseline], with its chunk position set to its widest. */
    fun weightOf(baseline: StaticBaseline): PayloadWeight =
        weightOf(
            toProto(
                baseline.copy(
                    resource = baseline.resource.copy(manifestConfirmed = true),
                    chunkIndex = Int.MAX_VALUE,
                    chunkCount = Int.MAX_VALUE,
                ),
            ),
        )

    /** The encoded size and element count of [listing], with its chunk position set to its widest. */
    fun weightOf(listing: ClassListing): PayloadWeight =
        weightOf(
            toProto(
                listing.copy(
                    resource = listing.resource.copy(manifestConfirmed = true),
                    chunkIndex = Int.MAX_VALUE,
                    chunkCount = Int.MAX_VALUE,
                ),
            ),
        )

    /**
     * An upper bound on what one entry adds to a payload that holds it in a repeated field: its tag, its
     * length prefix, its encoding and its elements. A delta overload ignores [delta] and returns the
     * widest weight any delta of its type has.
     */
    fun entryWeight(
        @Suppress("UNUSED_PARAMETER") delta: ProbeDelta,
    ): PayloadWeight = widestProbeDelta

    fun entryWeight(
        @Suppress("UNUSED_PARAMETER") delta: EndpointDelta,
    ): PayloadWeight = widestEndpointDelta

    fun entryWeight(
        @Suppress("UNUSED_PARAMETER") delta: DependencyDelta,
    ): PayloadWeight = widestDependencyDelta

    private val widestProbeDelta: PayloadWeight by lazy {
        ProbeKind.entries
            .maxOf { kind ->
                entry(ProtoDeltaBatch.DELTAS_FIELD_NUMBER, toProto(ProbeDelta(-1, -1, kind, Long.MIN_VALUE, Long.MIN_VALUE))).bytes
            }.let { PayloadWeight(it, 1) }
    }

    private val widestEndpointDelta: PayloadWeight by lazy {
        entry(ProtoDeltaBatch.ENDPOINT_DELTAS_FIELD_NUMBER, toProto(EndpointDelta(-1, Long.MIN_VALUE, Long.MIN_VALUE)))
    }

    private val widestDependencyDelta: PayloadWeight by lazy {
        entry(ProtoDeltaBatch.DEPENDENCY_DELTAS_FIELD_NUMBER, toProto(DependencyDelta(-1, Long.MIN_VALUE, Long.MIN_VALUE)))
    }

    fun entryWeight(location: ProbeLocation): PayloadWeight = entry(ProtoProbeManifest.PROBES_FIELD_NUMBER, toProto(location))

    fun entryWeight(skipped: SkippedClass): PayloadWeight = entry(ProtoProbeManifest.SKIPPED_CLASSES_FIELD_NUMBER, toProto(skipped))

    fun entryWeight(location: EndpointLocation): PayloadWeight = entry(ProtoProbeManifest.ENDPOINTS_FIELD_NUMBER, toProto(location))

    fun entryWeight(module: DisabledEndpointModule): PayloadWeight =
        entry(ProtoProbeManifest.DISABLED_ENDPOINT_MODULES_FIELD_NUMBER, toProto(module))

    fun entryWeight(location: ClassLocation): PayloadWeight = entry(ProtoProbeManifest.CLASS_LOCATIONS_FIELD_NUMBER, toProto(location))

    fun entryWeight(unreported: UnreportedClass): PayloadWeight =
        entry(ProtoProbeManifest.UNREPORTED_CLASSES_FIELD_NUMBER, toProto(unreported))

    fun entryWeight(location: DependencyLocation): PayloadWeight = entry(ProtoProbeManifest.DEPENDENCIES_FIELD_NUMBER, toProto(location))

    fun entryWeight(references: ClassReferences): PayloadWeight =
        entry(ProtoProbeManifest.CLASS_REFERENCES_FIELD_NUMBER, toProto(references))

    fun entryWeight(externalClass: ExternalClass): PayloadWeight =
        entry(ProtoProbeManifest.EXTERNAL_CLASSES_FIELD_NUMBER, toProto(externalClass))

    fun baselineEntryWeight(externalClass: ExternalClass): PayloadWeight =
        entry(ProtoStaticBaseline.EXTERNAL_CLASSES_FIELD_NUMBER, toProto(externalClass))

    fun entryWeight(failed: FailedClass): PayloadWeight = entry(ProtoProbeManifest.FAILED_CLASSES_FIELD_NUMBER, toProto(failed))

    fun entryWeight(failed: ClassFailedToInitialize): PayloadWeight =
        entry(ProtoProbeManifest.CLASSES_FAILED_TO_INITIALIZE_FIELD_NUMBER, toProto(failed))

    fun entryWeight(marker: FrameworkMarker): PayloadWeight = entry(ProtoProbeManifest.FRAMEWORK_MARKERS_FIELD_NUMBER, toProto(marker))

    fun entryWeight(report: SbomReport): PayloadWeight = entry(ProtoProbeManifest.SBOM_FIELD_NUMBER, toProto(report))

    fun entryWeight(nothingToProbe: NothingToProbeClass): PayloadWeight =
        entry(ProtoProbeManifest.NOTHING_TO_PROBE_CLASSES_FIELD_NUMBER, toProto(nothingToProbe))

    fun entryWeight(declared: DeclaredClass): PayloadWeight = entry(ProtoStaticBaseline.DECLARED_CLASSES_FIELD_NUMBER, toProto(declared))

    fun entryWeight(unreadable: UnreadableClass): PayloadWeight =
        entry(ProtoStaticBaseline.UNREADABLE_CLASSES_FIELD_NUMBER, toProto(unreadable))

    fun entryWeight(unprobed: UnprobedClass): PayloadWeight = entry(ProtoStaticBaseline.UNPROBED_CLASSES_FIELD_NUMBER, toProto(unprobed))

    fun classNameWeight(className: String): PayloadWeight =
        PayloadWeight(CodedOutputStream.computeStringSize(ProtoClassListing.CLASS_NAMES_FIELD_NUMBER, className).toLong(), 1)

    private fun weightOf(message: Message): PayloadWeight = PayloadWeight(message.serializedSize.toLong(), elementsIn(message))

    private fun entry(
        fieldNumber: Int,
        message: Message,
    ): PayloadWeight = PayloadWeight(CodedOutputStream.computeMessageSize(fieldNumber, message).toLong(), 1 + elementsIn(message))

    private val countedFields = java.util.concurrent.ConcurrentHashMap<Descriptors.Descriptor, List<FieldDescriptor>>()

    private fun elementsIn(message: Message): Long {
        val fields =
            countedFields.computeIfAbsent(message.descriptorForType) { descriptor ->
                descriptor.fields.filter { it.isRepeated || it.javaType == FieldDescriptor.JavaType.MESSAGE }
            }
        var count = 0L
        for (field in fields) {
            val isMessage = field.javaType == FieldDescriptor.JavaType.MESSAGE
            if (field.isRepeated) {
                val size = message.getRepeatedFieldCount(field)
                count += size
                if (isMessage) for (i in 0 until size) count += elementsIn(message.getRepeatedField(field, i) as Message)
            } else if (message.hasField(field)) {
                count += 1 + elementsIn(message.getField(field) as Message)
            }
        }
        return count
    }

    private fun toProto(batch: DeltaBatch): ProtoDeltaBatch =
        ProtoDeltaBatch
            .newBuilder()
            .setResource(toProto(batch.resource))
            .addAllDeltas(batch.deltas.map { toProto(it) })
            .addAllEndpointDeltas(batch.endpointDeltas.map { toProto(it) })
            .setFinalFlush(batch.finalFlush)
            .addAllDependencyDeltas(batch.dependencyDeltas.map { toProto(it) })
            .setPayloadSequence(batch.payloadSequence)
            .setCountsPendingSince(batch.countsPendingSince)
            .setFlushComplete(batch.flushComplete)
            .setStarting(batch.starting)
            .build()

    private fun fromProto(batch: ProtoDeltaBatch): DeltaBatch =
        DeltaBatch(
            resource = fromProto(batch.resource),
            deltas = batch.deltasList.map { fromProto(it) },
            endpointDeltas = batch.endpointDeltasList.map { fromProto(it) },
            finalFlush = batch.finalFlush,
            dependencyDeltas = batch.dependencyDeltasList.map { fromProto(it) },
            payloadSequence = batch.payloadSequence,
            countsPendingSince = batch.countsPendingSince,
            flushComplete = batch.flushComplete,
            starting = batch.starting,
        )

    private fun toProto(resource: ResourceAttributes): ProtoResourceAttributes {
        val builder =
            ProtoResourceAttributes
                .newBuilder()
                .setServiceName(resource.serviceName)
                .setServiceInstanceId(resource.serviceInstanceId)
                .setRunId(resource.runId)
                .setTestRun(resource.testRun)
                .setAgentVersion(resource.agentVersion)
                .setFieldsStripped(resource.fieldsStripped)
                .setFlushIntervalSeconds(resource.flushIntervalSeconds)
                .setManifestConfirmed(resource.manifestConfirmed)
        resource.serviceVersion?.let { builder.serviceVersion = it }
        resource.environment?.let { builder.environment = it }
        resource.serviceNamespace?.let { builder.serviceNamespace = it }
        return builder.build()
    }

    private fun fromProto(resource: ProtoResourceAttributes): ResourceAttributes =
        ResourceAttributes(
            serviceName = resource.serviceName,
            serviceVersion = if (resource.hasServiceVersion()) resource.serviceVersion else null,
            serviceInstanceId = resource.serviceInstanceId,
            environment = if (resource.hasEnvironment()) resource.environment else null,
            runId = resource.runId,
            serviceNamespace = if (resource.hasServiceNamespace()) resource.serviceNamespace else null,
            testRun = resource.testRun,
            agentVersion = resource.agentVersion,
            fieldsStripped = resource.fieldsStripped,
            flushIntervalSeconds = resource.flushIntervalSeconds,
            manifestConfirmed = resource.manifestConfirmed,
        )

    private fun toProto(delta: ProbeDelta): ProtoProbeDelta =
        ProtoProbeDelta
            .newBuilder()
            .setClassId(delta.classId)
            .setProbeIndex(delta.probeIndex)
            .setKind(toProto(delta.kind))
            .setFirstSeenAt(delta.firstSeenAt)
            .setHitsTotal(delta.hitsTotal)
            .build()

    private fun fromProto(delta: ProtoProbeDelta): ProbeDelta =
        ProbeDelta(
            classId = delta.classId,
            probeIndex = delta.probeIndex,
            kind = fromProto(delta.kind),
            firstSeenAt = delta.firstSeenAt,
            hitsTotal = delta.hitsTotal,
        )

    private fun toProto(manifest: ProbeManifest): ProtoProbeManifest {
        val builder =
            ProtoProbeManifest
                .newBuilder()
                .setResource(toProto(manifest.resource))
                .addAllProbes(manifest.probes.map { toProto(it) })
                .addAllSkippedClasses(manifest.skippedClasses.map { toProto(it) })
                .addAllEndpoints(manifest.endpoints.map { toProto(it) })
                .addAllDisabledEndpointModules(manifest.disabledEndpointModules.map { toProto(it) })
                .addAllClassLocations(manifest.classLocations.map { toProto(it) })
                .addAllUnreportedClasses(manifest.unreportedClasses.map { toProto(it) })
                .addAllDependencies(manifest.dependencies.map { toProto(it) })
                .addAllClassReferences(manifest.classReferences.map { toProto(it) })
                .addAllExternalClasses(manifest.externalClasses.map { toProto(it) })
                .setReferencesRecorded(manifest.referencesRecorded)
                .setDependenciesListed(manifest.dependenciesListed)
                .addAllFailedClasses(manifest.failedClasses.map { toProto(it) })
                .setPayloadSequence(manifest.payloadSequence)
                .setCountsPendingSince(manifest.countsPendingSince)
                .addAllClassesFailedToInitialize(manifest.classesFailedToInitialize.map { toProto(it) })
                .setUnplacedVerificationFailures(manifest.unplacedVerificationFailures)
                .setVerifierRejectionsWatched(manifest.verifierRejectionsWatched)
                .addAllFrameworkMarkers(manifest.frameworkMarkers.map { toProto(it) })
                .setClassListingBlind(manifest.classListingBlind)
                .setStarting(manifest.starting)
        manifest.sbom?.let { builder.sbom = toProto(it) }
        builder.addAllNothingToProbeClasses(manifest.nothingToProbeClasses.map { toProto(it) })
        return builder.build()
    }

    private fun fromProto(manifest: ProtoProbeManifest): ProbeManifest =
        ProbeManifest(
            resource = fromProto(manifest.resource),
            probes = manifest.probesList.map { fromProto(it) },
            skippedClasses = manifest.skippedClassesList.map { fromProto(it) },
            endpoints = manifest.endpointsList.map { fromProto(it) },
            disabledEndpointModules = manifest.disabledEndpointModulesList.map { fromProto(it) },
            classLocations = manifest.classLocationsList.map { fromProto(it) },
            unreportedClasses = manifest.unreportedClassesList.map { fromProto(it) },
            dependencies = manifest.dependenciesList.map { fromProto(it) },
            classReferences = manifest.classReferencesList.map { fromProto(it) },
            externalClasses = manifest.externalClassesList.map { fromProto(it) },
            referencesRecorded = manifest.referencesRecorded,
            dependenciesListed = manifest.dependenciesListed,
            failedClasses = manifest.failedClassesList.map { fromProto(it) },
            payloadSequence = manifest.payloadSequence,
            countsPendingSince = manifest.countsPendingSince,
            classesFailedToInitialize = manifest.classesFailedToInitializeList.map { fromProto(it) },
            unplacedVerificationFailures = manifest.unplacedVerificationFailures,
            verifierRejectionsWatched = manifest.verifierRejectionsWatched,
            frameworkMarkers = manifest.frameworkMarkersList.map { fromProto(it) },
            classListingBlind = manifest.classListingBlind,
            starting = manifest.starting,
            sbom = if (manifest.hasSbom()) fromProto(manifest.sbom) else null,
            nothingToProbeClasses = manifest.nothingToProbeClassesList.map { fromProto(it) },
        )

    private fun toProto(unreportedClass: UnreportedClass): ProtoUnreportedClass =
        ProtoUnreportedClass
            .newBuilder()
            .setClassName(unreportedClass.className)
            .setFirstSeenUnreportedAt(unreportedClass.firstSeenUnreportedAt)
            .build()

    private fun fromProto(unreportedClass: ProtoUnreportedClass): UnreportedClass =
        UnreportedClass(
            className = unreportedClass.className,
            firstSeenUnreportedAt = unreportedClass.firstSeenUnreportedAt,
        )

    private fun toProto(failedClass: FailedClass): ProtoFailedClass =
        ProtoFailedClass
            .newBuilder()
            .setClassName(failedClass.className)
            .setWithheldAt(failedClass.withheldAt)
            .build()

    private fun fromProto(failedClass: ProtoFailedClass): FailedClass =
        FailedClass(
            className = failedClass.className,
            withheldAt = failedClass.withheldAt,
        )

    private fun toProto(failed: ClassFailedToInitialize): ProtoClassFailedToInitialize =
        ProtoClassFailedToInitialize
            .newBuilder()
            .setClassName(failed.className)
            .setReason(toProto(failed.reason))
            .setObservedAt(failed.observedAt)
            .build()

    private fun fromProto(failed: ProtoClassFailedToInitialize): ClassFailedToInitialize =
        ClassFailedToInitialize(
            className = failed.className,
            reason = fromProto(failed.reason),
            observedAt = failed.observedAt,
        )

    private fun toProto(reason: InitializationFailure): ProtoInitializationFailure =
        when (reason) {
            InitializationFailure.STATIC_INITIALIZER_THREW -> ProtoInitializationFailure.STATIC_INITIALIZER_THREW
            InitializationFailure.VERIFIER_REJECTED -> ProtoInitializationFailure.VERIFIER_REJECTED
        }

    private fun fromProto(reason: ProtoInitializationFailure): InitializationFailure =
        when (reason) {
            ProtoInitializationFailure.STATIC_INITIALIZER_THREW -> {
                InitializationFailure.STATIC_INITIALIZER_THREW
            }

            ProtoInitializationFailure.VERIFIER_REJECTED -> {
                InitializationFailure.VERIFIER_REJECTED
            }

            ProtoInitializationFailure.INITIALIZATION_FAILURE_UNSPECIFIED, ProtoInitializationFailure.UNRECOGNIZED -> {
                throw IllegalArgumentException("unrecognized initialization failure on the wire: $reason")
            }
        }

    private fun toProto(skippedClass: SkippedClass): ProtoSkippedClass =
        ProtoSkippedClass
            .newBuilder()
            .setClassName(skippedClass.className)
            .setReason(skippedClass.reason)
            .setSkippedAt(skippedClass.skippedAt)
            .build()

    private fun fromProto(skippedClass: ProtoSkippedClass): SkippedClass =
        SkippedClass(
            className = skippedClass.className,
            reason = skippedClass.reason,
            skippedAt = skippedClass.skippedAt,
        )

    private fun toProto(location: ProbeLocation): ProtoProbeLocation {
        val builder =
            ProtoProbeLocation
                .newBuilder()
                .setClassId(location.classId)
                .setProbeIndex(location.probeIndex)
                .setKind(toProto(location.kind))
                .setClassName(location.className)
                .setMethodName(location.methodName)
                .setMethodDescriptor(location.methodDescriptor)
                .setLine(location.line)
                .setInline(location.inline)
                .setParameterName(location.parameterName ?: "")
                .setOverridable(location.overridable)
                .setTargetClassName(location.targetClassName ?: "")
                .addAllCalls(location.calls.map { toProto(it) })
                .setInlinedFromClassName(location.inlinedFromClassName ?: "")
                .addAllReferencedClasses(location.referencedClasses)
                .setLambdaBody(location.lambdaBody)
                .addAllBranchSites(location.branchSites.map { toProto(it) })
                .setStatic(location.static)
                .addAllParameterNames(location.parameterNames)
                .setGenericSignature(location.genericSignature)
                .setExtensionReceiver(location.extensionReceiver)
        setOrigin(location.generatedBy, location.unreadShape, { builder.generatedBy = it }, { builder.unreadShape = it })
        location.branchIndex?.let { builder.branchIndex = it }
        location.parameterIndex?.let { builder.parameterIndex = it }
        location.branchKey?.let { builder.branchKey = it }
        location.siteIndex?.let { builder.siteIndex = it }
        location.outsideCaller?.let { builder.outsideCaller = toProto(it) }
        return builder.build()
    }

    private fun fromProto(location: ProtoProbeLocation): ProbeLocation {
        val kind = fromProto(location.kind)
        return ProbeLocation(
            classId = location.classId,
            probeIndex = location.probeIndex,
            kind = kind,
            className = location.className,
            methodName = location.methodName,
            methodDescriptor = location.methodDescriptor,
            line = location.line,
            branchIndex = if (location.hasBranchIndex()) location.branchIndex else null,
            inline = location.inline,
            parameterIndex = if (location.hasParameterIndex()) location.parameterIndex else null,
            // parameter_name has no presence bit, so only an optional-argument probe reads it.
            parameterName = if (kind == ProbeKind.OPTIONAL_ARGUMENT) location.parameterName else null,
            overridable = location.overridable,
            targetClassName = location.targetClassName.ifEmpty { null },
            calls = location.callsList.map { fromProto(it) },
            inlinedFromClassName = location.inlinedFromClassName.ifEmpty { null },
            generatedBy = if (location.hasGeneratedBy()) fromProto(location.generatedBy) else GeneratedBy.NONE,
            unreadShape = if (location.hasUnreadShape()) fromProto(location.unreadShape) else UnreadShape.NONE,
            referencedClasses = location.referencedClassesList,
            branchKey = if (location.hasBranchKey()) location.branchKey else null,
            lambdaBody = location.lambdaBody,
            branchSites = location.branchSitesList.map { fromProto(it) },
            siteIndex = if (location.hasSiteIndex()) location.siteIndex else null,
            static = location.static,
            parameterNames = location.parameterNamesList,
            genericSignature = location.genericSignature,
            extensionReceiver = location.extensionReceiver,
            outsideCaller = if (location.hasOutsideCaller()) fromProto(location.outsideCaller) else null,
        )
    }

    private fun toProto(outsideCaller: OutsideCaller): ProtoOutsideCaller =
        ProtoOutsideCaller
            .newBuilder()
            .setKind(toProto(outsideCaller.kind))
            .setTypeName(outsideCaller.typeName)
            .build()

    private fun fromProto(outsideCaller: ProtoOutsideCaller): OutsideCaller? {
        val kind = fromProto(outsideCaller.kind) ?: return null
        return OutsideCaller(kind, outsideCaller.typeName)
    }

    private fun toProto(kind: OutsideCallerKind): ProtoOutsideCallerKind =
        when (kind) {
            OutsideCallerKind.OVERRIDES_METHOD -> ProtoOutsideCallerKind.OVERRIDES_METHOD
            OutsideCallerKind.CALLBACK_ANNOTATION -> ProtoOutsideCallerKind.CALLBACK_ANNOTATION
        }

    private fun fromProto(kind: ProtoOutsideCallerKind): OutsideCallerKind? =
        when (kind) {
            ProtoOutsideCallerKind.OUTSIDE_CALLER_KIND_UNSPECIFIED -> null
            ProtoOutsideCallerKind.OVERRIDES_METHOD -> OutsideCallerKind.OVERRIDES_METHOD
            ProtoOutsideCallerKind.CALLBACK_ANNOTATION -> OutsideCallerKind.CALLBACK_ANNOTATION
            ProtoOutsideCallerKind.PACKAGE_VARIABLE,
            ProtoOutsideCallerKind.LINKNAME,
            ProtoOutsideCallerKind.CGO_EXPORT,
            ProtoOutsideCallerKind.ASSEMBLY,
            ProtoOutsideCallerKind.UNRECOGNIZED,
            -> throw IllegalArgumentException("unrecognized outside caller kind on the wire: $kind")
        }

    private fun toProto(site: BranchSite): ProtoBranchSite {
        val builder =
            ProtoBranchSite
                .newBuilder()
                .setSiteIndex(site.siteIndex)
                .setLine(site.line)
                .addAllOutcomes(site.outcomes.map { toProto(it) })
                .addAllCondition(site.condition.map { toProto(it) })
                .setStringHashCodeSwitch(site.stringHashCodeSwitch)
        site.siteKey?.let { builder.siteKey = it }
        site.guard?.let { builder.guard = it }
        return builder.build()
    }

    private fun fromProto(site: ProtoBranchSite): BranchSite =
        BranchSite(
            siteIndex = site.siteIndex,
            siteKey = if (site.hasSiteKey()) site.siteKey else null,
            line = site.line,
            outcomes = site.outcomesList.map { fromProto(it) },
            guard = if (site.hasGuard()) site.guard else null,
            condition = site.conditionList.map { fromProto(it) },
            stringHashCodeSwitch = site.stringHashCodeSwitch,
        )

    private fun toProto(part: ConditionPart): ProtoConditionPart =
        ProtoConditionPart
            .newBuilder()
            .setKind(
                when (part.kind) {
                    ConditionPartKind.CODE -> ProtoConditionPartKind.CODE
                    ConditionPartKind.STRING_LITERAL -> ProtoConditionPartKind.STRING_LITERAL
                    ConditionPartKind.PLACEHOLDER -> ProtoConditionPartKind.PLACEHOLDER
                },
            ).setText(part.text)
            .build()

    private fun fromProto(part: ProtoConditionPart): ConditionPart {
        val kind =
            when (part.kind) {
                ProtoConditionPartKind.CODE -> {
                    ConditionPartKind.CODE
                }

                ProtoConditionPartKind.STRING_LITERAL -> {
                    ConditionPartKind.STRING_LITERAL
                }

                ProtoConditionPartKind.PLACEHOLDER -> {
                    ConditionPartKind.PLACEHOLDER
                }

                ProtoConditionPartKind.CONDITION_PART_KIND_UNSPECIFIED, ProtoConditionPartKind.UNRECOGNIZED -> {
                    throw IllegalArgumentException("unrecognized condition part kind on the wire: ${part.kind}")
                }
            }
        return ConditionPart(kind, part.text)
    }

    private fun toProto(outcome: BranchOutcome): ProtoBranchOutcome {
        val builder =
            ProtoBranchOutcome
                .newBuilder()
                .setBranchIndex(outcome.branchIndex)
                .setRole(toProto(outcome.role))
                .addAllGuardedLines(outcome.guardedLines.map { toProto(it) })
                .addAllPartlyGuardedLines(outcome.partlyGuardedLines.map { toProto(it) })
                .addAllCaseLabel(outcome.caseLabel.map { toProto(it) })
        require(outcome.routine == RoutineKind.NONE || outcome.unreadShape == UnreadShape.NONE)
        if (outcome.routine != RoutineKind.NONE) builder.routine = toProto(outcome.routine)
        if (outcome.unreadShape != UnreadShape.NONE) builder.unreadShape = toProto(outcome.unreadShape)
        outcome.caseKey?.let { builder.caseKey = it }
        return builder.build()
    }

    private fun fromProto(outcome: ProtoBranchOutcome): BranchOutcome =
        BranchOutcome(
            branchIndex = outcome.branchIndex,
            role = fromProto(outcome.role),
            caseKey = if (outcome.hasCaseKey()) outcome.caseKey else null,
            guardedLines = outcome.guardedLinesList.map { fromProto(it) },
            partlyGuardedLines = outcome.partlyGuardedLinesList.map { fromProto(it) },
            caseLabel = outcome.caseLabelList.map { fromProto(it) },
            routine = if (outcome.hasRoutine()) fromProto(outcome.routine) else RoutineKind.NONE,
            unreadShape = if (outcome.hasUnreadShape()) fromProto(outcome.unreadShape) else UnreadShape.NONE,
        )

    private fun toProto(routine: RoutineKind): ProtoRoutineKind =
        when (routine) {
            RoutineKind.NONE -> ProtoRoutineKind.ROUTINE_KIND_UNSPECIFIED
            RoutineKind.NULL_DEFAULT -> ProtoRoutineKind.NULL_DEFAULT
            RoutineKind.THROW_ONLY -> ProtoRoutineKind.THROW_ONLY
            RoutineKind.FINALLY_COPY -> ProtoRoutineKind.FINALLY_COPY
        }

    private fun fromProto(routine: ProtoRoutineKind): RoutineKind =
        when (routine) {
            ProtoRoutineKind.ROUTINE_KIND_UNSPECIFIED -> RoutineKind.NONE
            ProtoRoutineKind.NULL_DEFAULT -> RoutineKind.NULL_DEFAULT
            ProtoRoutineKind.THROW_ONLY -> RoutineKind.THROW_ONLY
            ProtoRoutineKind.FINALLY_COPY -> RoutineKind.FINALLY_COPY
            ProtoRoutineKind.ERROR_RETURN, ProtoRoutineKind.UNRECOGNIZED -> throw IllegalArgumentException("unrecognized routine kind on the wire: $routine")
        }

    private fun toProto(range: LineRange): ProtoLineRange =
        ProtoLineRange
            .newBuilder()
            .setSourceFile(range.sourceFile)
            .setFirstLine(range.firstLine)
            .setLastLine(range.lastLine)
            .build()

    private fun fromProto(range: ProtoLineRange): LineRange = LineRange(range.sourceFile, range.firstLine, range.lastLine)

    private fun toProto(role: BranchRole): ProtoBranchRole =
        when (role) {
            BranchRole.TAKEN -> ProtoBranchRole.TAKEN
            BranchRole.FALL_THROUGH -> ProtoBranchRole.FALL_THROUGH
            BranchRole.CASE -> ProtoBranchRole.CASE
            BranchRole.DEFAULT -> ProtoBranchRole.DEFAULT
        }

    private fun fromProto(role: ProtoBranchRole): BranchRole =
        when (role) {
            ProtoBranchRole.TAKEN -> {
                BranchRole.TAKEN
            }

            ProtoBranchRole.FALL_THROUGH -> {
                BranchRole.FALL_THROUGH
            }

            ProtoBranchRole.CASE -> {
                BranchRole.CASE
            }

            ProtoBranchRole.DEFAULT -> {
                BranchRole.DEFAULT
            }

            ProtoBranchRole.BRANCH_ROLE_UNSPECIFIED, ProtoBranchRole.LOOP_BODY, ProtoBranchRole.UNRECOGNIZED -> {
                throw IllegalArgumentException("unrecognized branch role on the wire: $role")
            }
        }

    private fun toProto(edge: CallEdge): ProtoCallEdge {
        val builder =
            ProtoCallEdge
                .newBuilder()
                .setClassName(edge.className)
                .setMethodName(edge.methodName)
                .setMethodDescriptor(edge.methodDescriptor)
                .setVirtual(edge.virtual)
                .setKind(toProto(edge.kind))
                .setCapturedCount(edge.capturedCount)
                .setImplementedInterface(edge.implementedInterface.orEmpty())
        edge.guard?.let { builder.guard = it }
        return builder.build()
    }

    private fun fromProto(edge: ProtoCallEdge): CallEdge =
        CallEdge(
            className = edge.className,
            methodName = edge.methodName,
            methodDescriptor = edge.methodDescriptor,
            virtual = edge.virtual,
            kind = fromProto(edge.kind),
            capturedCount = edge.capturedCount,
            guard = if (edge.hasGuard()) edge.guard else null,
            implementedInterface = edge.implementedInterface.ifEmpty { null },
        )

    private fun toProto(kind: CallEdgeKind): ProtoCallEdgeKind =
        when (kind) {
            CallEdgeKind.CALL -> ProtoCallEdgeKind.CALL
            CallEdgeKind.CREATES -> ProtoCallEdgeKind.CREATES
        }

    private fun fromProto(kind: ProtoCallEdgeKind): CallEdgeKind =
        when (kind) {
            ProtoCallEdgeKind.CALL -> CallEdgeKind.CALL
            ProtoCallEdgeKind.CREATES -> CallEdgeKind.CREATES
            ProtoCallEdgeKind.UNRECOGNIZED -> throw IllegalArgumentException("unrecognized call edge kind on the wire: $kind")
        }

    private fun toProto(location: ClassLocation): ProtoClassLocation =
        ProtoClassLocation
            .newBuilder()
            .setClassId(location.classId)
            .setSuperClassName(location.superClassName ?: "")
            .addAllInterfaceNames(location.interfaceNames)
            .setSourceFile(location.sourceFile ?: "")
            .setBodyKind(toProto(location.bodyKind))
            .setSourceName(location.sourceName ?: "")
            .setKotlinKind(toProto(location.kotlinKind))
            .build()

    private fun fromProto(location: ProtoClassLocation): ClassLocation =
        ClassLocation(
            classId = location.classId,
            superClassName = location.superClassName.ifEmpty { null },
            interfaceNames = location.interfaceNamesList,
            sourceFile = location.sourceFile.ifEmpty { null },
            bodyKind = fromProto(location.bodyKind),
            sourceName = location.sourceName.ifEmpty { null },
            kotlinKind = fromProto(location.kotlinKind),
        )

    private fun toProto(kind: KotlinKind): ProtoKotlinKind =
        when (kind) {
            KotlinKind.NONE -> ProtoKotlinKind.KOTLIN_KIND_NONE
            KotlinKind.KOTLIN_CLASS -> ProtoKotlinKind.KOTLIN_CLASS
            KotlinKind.FILE_FACADE -> ProtoKotlinKind.FILE_FACADE
            KotlinKind.SYNTHETIC_CLASS -> ProtoKotlinKind.SYNTHETIC_CLASS
            KotlinKind.MULTIFILE_CLASS_FACADE -> ProtoKotlinKind.MULTIFILE_CLASS_FACADE
            KotlinKind.MULTIFILE_CLASS_PART -> ProtoKotlinKind.MULTIFILE_CLASS_PART
        }

    private fun fromProto(kind: ProtoKotlinKind): KotlinKind =
        when (kind) {
            ProtoKotlinKind.KOTLIN_KIND_NONE -> KotlinKind.NONE
            ProtoKotlinKind.KOTLIN_CLASS -> KotlinKind.KOTLIN_CLASS
            ProtoKotlinKind.FILE_FACADE -> KotlinKind.FILE_FACADE
            ProtoKotlinKind.SYNTHETIC_CLASS -> KotlinKind.SYNTHETIC_CLASS
            ProtoKotlinKind.MULTIFILE_CLASS_FACADE -> KotlinKind.MULTIFILE_CLASS_FACADE
            ProtoKotlinKind.MULTIFILE_CLASS_PART -> KotlinKind.MULTIFILE_CLASS_PART
            ProtoKotlinKind.UNRECOGNIZED -> throw IllegalArgumentException("unrecognized Kotlin kind on the wire: $kind")
        }

    private fun toProto(kind: BodyKind): ProtoBodyKind =
        when (kind) {
            BodyKind.NONE -> ProtoBodyKind.NONE
            BodyKind.ANONYMOUS_CLASS -> ProtoBodyKind.ANONYMOUS_CLASS
            BodyKind.OBJECT_EXPRESSION -> ProtoBodyKind.OBJECT_EXPRESSION
            BodyKind.LOCAL_CLASS -> ProtoBodyKind.LOCAL_CLASS
            BodyKind.LAMBDA_CLASS -> ProtoBodyKind.LAMBDA_CLASS
        }

    private fun fromProto(kind: ProtoBodyKind): BodyKind =
        when (kind) {
            ProtoBodyKind.NONE -> BodyKind.NONE
            ProtoBodyKind.ANONYMOUS_CLASS -> BodyKind.ANONYMOUS_CLASS
            ProtoBodyKind.OBJECT_EXPRESSION -> BodyKind.OBJECT_EXPRESSION
            ProtoBodyKind.LOCAL_CLASS -> BodyKind.LOCAL_CLASS
            ProtoBodyKind.LAMBDA_CLASS -> BodyKind.LAMBDA_CLASS
            ProtoBodyKind.UNRECOGNIZED -> throw IllegalArgumentException("unrecognized body kind on the wire: $kind")
        }

    private fun toProto(kind: ProbeKind): ProtoProbeKind =
        when (kind) {
            ProbeKind.METHOD -> ProtoProbeKind.METHOD
            ProbeKind.BRANCH -> ProtoProbeKind.BRANCH
            ProbeKind.OPTIONAL_ARGUMENT -> ProtoProbeKind.OPTIONAL_ARGUMENT
            ProbeKind.INITIALIZER_RETURNED -> ProtoProbeKind.INITIALIZER_RETURNED
            ProbeKind.INITIALIZER_THREW -> ProtoProbeKind.INITIALIZER_THREW
        }

    private fun fromProto(kind: ProtoProbeKind): ProbeKind =
        when (kind) {
            ProtoProbeKind.METHOD -> {
                ProbeKind.METHOD
            }

            ProtoProbeKind.BRANCH -> {
                ProbeKind.BRANCH
            }

            ProtoProbeKind.OPTIONAL_ARGUMENT -> {
                ProbeKind.OPTIONAL_ARGUMENT
            }

            ProtoProbeKind.INITIALIZER_RETURNED -> {
                ProbeKind.INITIALIZER_RETURNED
            }

            ProtoProbeKind.INITIALIZER_THREW -> {
                ProbeKind.INITIALIZER_THREW
            }

            ProtoProbeKind.PROBE_KIND_UNSPECIFIED, ProtoProbeKind.UNRECOGNIZED -> {
                throw IllegalArgumentException("unrecognized probe kind on the wire: $kind")
            }
        }

    private fun setOrigin(
        generatedBy: GeneratedBy,
        unreadShape: UnreadShape,
        setGenerated: (ProtoGeneratedBy) -> Unit,
        setUnread: (ProtoUnreadShape) -> Unit,
    ) {
        require(generatedBy == GeneratedBy.NONE || unreadShape == UnreadShape.NONE) {
            "generated and unread shape are one wire field: $generatedBy and $unreadShape"
        }
        if (generatedBy != GeneratedBy.NONE) setGenerated(toProto(generatedBy))
        if (unreadShape != UnreadShape.NONE) setUnread(toProto(unreadShape))
    }

    private fun toProto(unreadShape: UnreadShape): ProtoUnreadShape =
        when (unreadShape) {
            UnreadShape.NONE -> ProtoUnreadShape.UNREAD_SHAPE_UNSPECIFIED
            UnreadShape.CASE_CLASS -> ProtoUnreadShape.UNREAD_SHAPE_CASE_CLASS
            UnreadShape.STATIC_FORWARDER -> ProtoUnreadShape.UNREAD_SHAPE_STATIC_FORWARDER
            UnreadShape.SCALA_OBJECT -> ProtoUnreadShape.UNREAD_SHAPE_SCALA_OBJECT
            UnreadShape.SCALA_ENUM -> ProtoUnreadShape.UNREAD_SHAPE_SCALA_ENUM
            UnreadShape.MULTIFILE_FACADE -> ProtoUnreadShape.UNREAD_SHAPE_MULTIFILE_FACADE
            UnreadShape.COROUTINE_MACHINERY -> ProtoUnreadShape.UNREAD_SHAPE_COROUTINE_MACHINERY
            UnreadShape.STRING_SWITCH -> ProtoUnreadShape.UNREAD_SHAPE_STRING_SWITCH
            UnreadShape.KOTLINX_SERIALIZER_OBJECT -> ProtoUnreadShape.UNREAD_SHAPE_KOTLINX_SERIALIZER_OBJECT
            UnreadShape.VALUE_CLASS -> ProtoUnreadShape.UNREAD_SHAPE_VALUE_CLASS
            UnreadShape.TRAIT_FORWARDER -> ProtoUnreadShape.UNREAD_SHAPE_TRAIT_FORWARDER
        }

    private fun fromProto(unreadShape: ProtoUnreadShape): UnreadShape =
        when (unreadShape) {
            ProtoUnreadShape.UNREAD_SHAPE_UNSPECIFIED -> UnreadShape.NONE
            ProtoUnreadShape.UNREAD_SHAPE_CASE_CLASS -> UnreadShape.CASE_CLASS
            ProtoUnreadShape.UNREAD_SHAPE_STATIC_FORWARDER -> UnreadShape.STATIC_FORWARDER
            ProtoUnreadShape.UNREAD_SHAPE_SCALA_OBJECT -> UnreadShape.SCALA_OBJECT
            ProtoUnreadShape.UNREAD_SHAPE_SCALA_ENUM -> UnreadShape.SCALA_ENUM
            ProtoUnreadShape.UNREAD_SHAPE_MULTIFILE_FACADE -> UnreadShape.MULTIFILE_FACADE
            ProtoUnreadShape.UNREAD_SHAPE_COROUTINE_MACHINERY -> UnreadShape.COROUTINE_MACHINERY
            ProtoUnreadShape.UNREAD_SHAPE_STRING_SWITCH -> UnreadShape.STRING_SWITCH
            ProtoUnreadShape.UNREAD_SHAPE_KOTLINX_SERIALIZER_OBJECT -> UnreadShape.KOTLINX_SERIALIZER_OBJECT
            ProtoUnreadShape.UNREAD_SHAPE_VALUE_CLASS -> UnreadShape.VALUE_CLASS
            ProtoUnreadShape.UNREAD_SHAPE_TRAIT_FORWARDER -> UnreadShape.TRAIT_FORWARDER
            ProtoUnreadShape.UNRECOGNIZED -> throw IllegalArgumentException("unrecognized unread shape on the wire: $unreadShape")
        }

    private fun toProto(generatedBy: GeneratedBy): ProtoGeneratedBy =
        when (generatedBy) {
            GeneratedBy.NONE -> ProtoGeneratedBy.GENERATED_BY_UNSPECIFIED
            GeneratedBy.ENUM -> ProtoGeneratedBy.ENUM
            GeneratedBy.DATA_CLASS -> ProtoGeneratedBy.DATA_CLASS
            GeneratedBy.DEFAULT_IMPLS -> ProtoGeneratedBy.DEFAULT_IMPLS
            GeneratedBy.RECORD -> ProtoGeneratedBy.RECORD
            GeneratedBy.JVM_OVERLOADS -> ProtoGeneratedBy.JVM_OVERLOADS
            GeneratedBy.MULTIFILE_FACADE -> ProtoGeneratedBy.MULTIFILE_FACADE
            GeneratedBy.CASE_CLASS -> ProtoGeneratedBy.CASE_CLASS
            GeneratedBy.STATIC_FORWARDER -> ProtoGeneratedBy.STATIC_FORWARDER
            GeneratedBy.SCALA_OBJECT -> ProtoGeneratedBy.SCALA_OBJECT
            GeneratedBy.VALUE_CLASS -> ProtoGeneratedBy.VALUE_CLASS
            GeneratedBy.KOTLINX_SERIALIZATION -> ProtoGeneratedBy.KOTLINX_SERIALIZATION
            GeneratedBy.TRAIT_FORWARDER -> ProtoGeneratedBy.TRAIT_FORWARDER
            GeneratedBy.CLASS_DELEGATION -> ProtoGeneratedBy.CLASS_DELEGATION
        }

    // A peer can set an origin oneof to its zero value, which reads as unset.
    private fun fromProto(generatedBy: ProtoGeneratedBy): GeneratedBy =
        when (generatedBy) {
            ProtoGeneratedBy.GENERATED_BY_UNSPECIFIED -> GeneratedBy.NONE
            ProtoGeneratedBy.ENUM -> GeneratedBy.ENUM
            ProtoGeneratedBy.DATA_CLASS -> GeneratedBy.DATA_CLASS
            ProtoGeneratedBy.DEFAULT_IMPLS -> GeneratedBy.DEFAULT_IMPLS
            ProtoGeneratedBy.RECORD -> GeneratedBy.RECORD
            ProtoGeneratedBy.JVM_OVERLOADS -> GeneratedBy.JVM_OVERLOADS
            ProtoGeneratedBy.MULTIFILE_FACADE -> GeneratedBy.MULTIFILE_FACADE
            ProtoGeneratedBy.CASE_CLASS -> GeneratedBy.CASE_CLASS
            ProtoGeneratedBy.STATIC_FORWARDER -> GeneratedBy.STATIC_FORWARDER
            ProtoGeneratedBy.SCALA_OBJECT -> GeneratedBy.SCALA_OBJECT
            ProtoGeneratedBy.VALUE_CLASS -> GeneratedBy.VALUE_CLASS
            ProtoGeneratedBy.KOTLINX_SERIALIZATION -> GeneratedBy.KOTLINX_SERIALIZATION
            ProtoGeneratedBy.TRAIT_FORWARDER -> GeneratedBy.TRAIT_FORWARDER
            ProtoGeneratedBy.CLASS_DELEGATION -> GeneratedBy.CLASS_DELEGATION
            ProtoGeneratedBy.GO_GENERATED_FILE, ProtoGeneratedBy.UNRECOGNIZED ->
                throw IllegalArgumentException("unrecognized generated-by reason on the wire: $generatedBy")
        }

    private fun toProto(baseline: StaticBaseline): ProtoStaticBaseline =
        ProtoStaticBaseline
            .newBuilder()
            .setResource(toProto(baseline.resource))
            .addAllDeclaredClasses(baseline.declaredClasses.map { toProto(it) })
            .addAllUnreadableClasses(baseline.unreadableClasses.map { toProto(it) })
            .addAllUnprobedClasses(baseline.unprobedClasses.map { toProto(it) })
            .setScannedAt(baseline.scannedAt)
            .setChunkIndex(baseline.chunkIndex)
            .setChunkCount(baseline.chunkCount)
            .addAllExternalClasses(baseline.externalClasses.map { toProto(it) })
            .apply { baseline.includeRules?.let { includeRules = toProto(it) } }
            .setUnprobedReferencesRecorded(baseline.unprobedReferencesRecorded)
            .build()

    private fun fromProto(baseline: ProtoStaticBaseline): StaticBaseline =
        StaticBaseline(
            resource = fromProto(baseline.resource),
            declaredClasses = baseline.declaredClassesList.map { fromProto(it) },
            unreadableClasses = baseline.unreadableClassesList.map { fromProto(it) },
            unprobedClasses = baseline.unprobedClassesList.map { fromProto(it) },
            scannedAt = baseline.scannedAt,
            chunkIndex = baseline.chunkIndex,
            chunkCount = baseline.chunkCount,
            externalClasses = baseline.externalClassesList.map { fromProto(it) },
            includeRules = if (baseline.hasIncludeRules()) fromProto(baseline.includeRules) else null,
            unprobedReferencesRecorded = baseline.unprobedReferencesRecorded,
        )

    private fun toProto(rules: IncludeRules): ProtoIncludeRules =
        ProtoIncludeRules
            .newBuilder()
            .addAllIncludePackages(rules.includePackages)
            .addAllExcludePackages(rules.excludePackages)
            .build()

    private fun fromProto(rules: ProtoIncludeRules): IncludeRules =
        IncludeRules(
            includePackages = rules.includePackagesList,
            excludePackages = rules.excludePackagesList,
        )

    private fun toProto(listing: ClassListing): ProtoClassListing =
        ProtoClassListing
            .newBuilder()
            .setResource(toProto(listing.resource))
            .addAllClassNames(listing.classNames)
            .setIncludeRules(toProto(listing.includeRules))
            .setListedAt(listing.listedAt)
            .setChunkIndex(listing.chunkIndex)
            .setChunkCount(listing.chunkCount)
            .build()

    private fun fromProto(listing: ProtoClassListing): ClassListing =
        ClassListing(
            resource = fromProto(listing.resource),
            classNames = listing.classNamesList,
            includeRules = fromProto(listing.includeRules),
            listedAt = listing.listedAt,
            chunkIndex = listing.chunkIndex,
            chunkCount = listing.chunkCount,
        )

    private fun toProto(unprobedClass: UnprobedClass): ProtoUnprobedClass =
        ProtoUnprobedClass
            .newBuilder()
            .setClassName(unprobedClass.className)
            .setReason(unprobedClass.reason)
            .addAllReferencedClasses(unprobedClass.referencedClasses)
            .build()

    private fun fromProto(unprobedClass: ProtoUnprobedClass): UnprobedClass =
        UnprobedClass(
            className = unprobedClass.className,
            reason = unprobedClass.reason,
            referencedClasses = unprobedClass.referencedClassesList,
        )

    private fun toProto(unprobed: NothingToProbeClass): ProtoNothingToProbeClass =
        ProtoNothingToProbeClass
            .newBuilder()
            .setClassName(unprobed.className)
            .addAllReferencedClasses(unprobed.referencedClasses)
            .build()

    private fun fromProto(unprobed: ProtoNothingToProbeClass): NothingToProbeClass =
        NothingToProbeClass(className = unprobed.className, referencedClasses = unprobed.referencedClassesList)

    private fun toProto(declaredClass: DeclaredClass): ProtoDeclaredClass =
        ProtoDeclaredClass
            .newBuilder()
            .setClassName(declaredClass.className)
            .addAllMethods(declaredClass.methods.map { toProto(it) })
            .setSuperClassName(declaredClass.superClassName ?: "")
            .addAllInterfaceNames(declaredClass.interfaceNames)
            .addAllReferencedClasses(declaredClass.referencedClasses)
            .setSourceFile(declaredClass.sourceFile ?: "")
            .setBodyKind(toProto(declaredClass.bodyKind))
            .setSourceName(declaredClass.sourceName ?: "")
            .setKotlinKind(toProto(declaredClass.kotlinKind))
            .build()

    private fun fromProto(declaredClass: ProtoDeclaredClass): DeclaredClass =
        DeclaredClass(
            className = declaredClass.className,
            methods = declaredClass.methodsList.map { fromProto(it) },
            superClassName = declaredClass.superClassName.ifEmpty { null },
            interfaceNames = declaredClass.interfaceNamesList,
            referencedClasses = declaredClass.referencedClassesList,
            sourceFile = declaredClass.sourceFile.ifEmpty { null },
            bodyKind = fromProto(declaredClass.bodyKind),
            sourceName = declaredClass.sourceName.ifEmpty { null },
            kotlinKind = fromProto(declaredClass.kotlinKind),
        )

    private fun toProto(method: DeclaredMethod): ProtoDeclaredMethod {
        val builder =
            ProtoDeclaredMethod
                .newBuilder()
                .setMethodName(method.methodName)
                .setMethodDescriptor(method.methodDescriptor)
                .setInline(method.inline)
                .addAllCalls(method.calls.map { toProto(it) })
                .addAllReferencedClasses(method.referencedClasses)
                .setLambdaBody(method.lambdaBody)
                .addAllBranchSites(method.branchSites.map { toProto(it) })
                .setStatic(method.static)
                .addAllParameterNames(method.parameterNames)
                .setGenericSignature(method.genericSignature)
                .setExtensionReceiver(method.extensionReceiver)
        setOrigin(method.generatedBy, method.unreadShape, { builder.generatedBy = it }, { builder.unreadShape = it })
        return builder.build()
    }

    private fun fromProto(method: ProtoDeclaredMethod): DeclaredMethod =
        DeclaredMethod(
            methodName = method.methodName,
            methodDescriptor = method.methodDescriptor,
            inline = method.inline,
            calls = method.callsList.map { fromProto(it) },
            generatedBy = if (method.hasGeneratedBy()) fromProto(method.generatedBy) else GeneratedBy.NONE,
            unreadShape = if (method.hasUnreadShape()) fromProto(method.unreadShape) else UnreadShape.NONE,
            referencedClasses = method.referencedClassesList,
            lambdaBody = method.lambdaBody,
            branchSites = method.branchSitesList.map { fromProto(it) },
            static = method.static,
            parameterNames = method.parameterNamesList,
            genericSignature = method.genericSignature,
            extensionReceiver = method.extensionReceiver,
        )

    private fun toProto(unreadableClass: UnreadableClass): ProtoUnreadableClass =
        ProtoUnreadableClass
            .newBuilder()
            .setClassName(unreadableClass.className)
            .setReason(unreadableClass.reason)
            .build()

    private fun fromProto(unreadableClass: ProtoUnreadableClass): UnreadableClass =
        UnreadableClass(
            className = unreadableClass.className,
            reason = unreadableClass.reason,
        )

    private fun toProto(location: EndpointLocation): ProtoEndpointLocation {
        val builder =
            ProtoEndpointLocation
                .newBuilder()
                .setEndpointId(location.endpointId)
                .setVerb(location.verb)
                .setRouteTemplate(location.routeTemplate)
                .setVerbatimTemplate(location.verbatimTemplate)
                .setFramework(location.framework)
                .setDiscoverySource(toProto(location.discoverySource))
                .setTemplateKind(toProto(location.templateKind))
        location.handlerClass?.let { builder.handlerClass = it }
        location.handlerMethod?.let { builder.handlerMethod = it }
        location.handlerDescriptor?.let { builder.handlerDescriptor = it }
        return builder.build()
    }

    private fun fromProto(location: ProtoEndpointLocation): EndpointLocation =
        EndpointLocation(
            endpointId = location.endpointId,
            verb = location.verb,
            routeTemplate = location.routeTemplate,
            verbatimTemplate = location.verbatimTemplate,
            framework = location.framework,
            discoverySource = fromProto(location.discoverySource),
            handlerClass = if (location.hasHandlerClass()) location.handlerClass else null,
            handlerMethod = if (location.hasHandlerMethod()) location.handlerMethod else null,
            handlerDescriptor = if (location.hasHandlerDescriptor()) location.handlerDescriptor else null,
            templateKind = fromProto(location.templateKind),
        )

    private fun toProto(kind: EndpointTemplateKind): ProtoEndpointTemplateKind =
        when (kind) {
            EndpointTemplateKind.PATH -> ProtoEndpointTemplateKind.PATH
            EndpointTemplateKind.REGEX -> ProtoEndpointTemplateKind.REGEX
            EndpointTemplateKind.SERVLET_PATTERN -> ProtoEndpointTemplateKind.SERVLET_PATTERN
        }

    private fun fromProto(kind: ProtoEndpointTemplateKind): EndpointTemplateKind =
        when (kind) {
            ProtoEndpointTemplateKind.REGEX -> {
                EndpointTemplateKind.REGEX
            }

            ProtoEndpointTemplateKind.SERVLET_PATTERN -> {
                EndpointTemplateKind.SERVLET_PATTERN
            }

            ProtoEndpointTemplateKind.PATH, ProtoEndpointTemplateKind.ENDPOINT_TEMPLATE_KIND_UNSPECIFIED -> {
                EndpointTemplateKind.PATH
            }

            ProtoEndpointTemplateKind.UNRECOGNIZED -> {
                throw IllegalArgumentException("unrecognized endpoint template kind on the wire: $kind")
            }
        }

    private fun toProto(source: EndpointDiscoverySource): ProtoEndpointDiscoverySource =
        when (source) {
            EndpointDiscoverySource.REGISTRATION -> ProtoEndpointDiscoverySource.REGISTRATION
            EndpointDiscoverySource.DISPATCH -> ProtoEndpointDiscoverySource.DISPATCH
        }

    private fun fromProto(source: ProtoEndpointDiscoverySource): EndpointDiscoverySource =
        when (source) {
            ProtoEndpointDiscoverySource.REGISTRATION -> {
                EndpointDiscoverySource.REGISTRATION
            }

            ProtoEndpointDiscoverySource.DISPATCH -> {
                EndpointDiscoverySource.DISPATCH
            }

            ProtoEndpointDiscoverySource.ENDPOINT_DISCOVERY_SOURCE_UNSPECIFIED, ProtoEndpointDiscoverySource.UNRECOGNIZED -> {
                throw IllegalArgumentException("unrecognized endpoint discovery source on the wire: $source")
            }
        }

    private fun toProto(delta: EndpointDelta): ProtoEndpointDelta =
        ProtoEndpointDelta
            .newBuilder()
            .setEndpointId(delta.endpointId)
            .setFirstSeenAt(delta.firstSeenAt)
            .setHitsTotal(delta.hitsTotal)
            .build()

    private fun fromProto(delta: ProtoEndpointDelta): EndpointDelta =
        EndpointDelta(
            endpointId = delta.endpointId,
            firstSeenAt = delta.firstSeenAt,
            hitsTotal = delta.hitsTotal,
        )

    private fun toProto(marker: FrameworkMarker): ProtoFrameworkMarker =
        ProtoFrameworkMarker
            .newBuilder()
            .setId(marker.id)
            .addAllClasses(marker.classes)
            .setSeenAt(marker.seenAt)
            .build()

    private fun fromProto(marker: ProtoFrameworkMarker): FrameworkMarker =
        FrameworkMarker(id = marker.id, classes = marker.classesList.toList(), seenAt = marker.seenAt)

    private fun toProto(module: DisabledEndpointModule): ProtoDisabledEndpointModule =
        ProtoDisabledEndpointModule
            .newBuilder()
            .setModule(module.module)
            .setReason(module.reason)
            .setDisabledAt(module.disabledAt)
            .setKind(toProto(module.kind))
            .build()

    private fun fromProto(module: ProtoDisabledEndpointModule): DisabledEndpointModule =
        DisabledEndpointModule(
            module = module.module,
            reason = module.reason,
            disabledAt = module.disabledAt,
            kind = fromProto(module.kind),
        )

    private fun toProto(kind: DisabledEndpointModuleKind): ProtoDisabledEndpointModuleKind =
        when (kind) {
            DisabledEndpointModuleKind.UNSPECIFIED -> ProtoDisabledEndpointModuleKind.DISABLED_ENDPOINT_MODULE_KIND_UNSPECIFIED
            DisabledEndpointModuleKind.LINKAGE_ERROR -> ProtoDisabledEndpointModuleKind.LINKAGE_ERROR
            DisabledEndpointModuleKind.ADVICE_FAILED -> ProtoDisabledEndpointModuleKind.ADVICE_FAILED
            DisabledEndpointModuleKind.TRANSFORM_FAILED -> ProtoDisabledEndpointModuleKind.TRANSFORM_FAILED
            DisabledEndpointModuleKind.ROUTE_WALK_FAILED -> ProtoDisabledEndpointModuleKind.ROUTE_WALK_FAILED
            DisabledEndpointModuleKind.HOOK_UNMATCHED -> ProtoDisabledEndpointModuleKind.HOOK_UNMATCHED
            DisabledEndpointModuleKind.CONFIGURED_OFF -> ProtoDisabledEndpointModuleKind.CONFIGURED_OFF
            DisabledEndpointModuleKind.ROUTES_NOT_COUNTED -> ProtoDisabledEndpointModuleKind.ROUTES_NOT_COUNTED
        }

    private fun fromProto(kind: ProtoDisabledEndpointModuleKind): DisabledEndpointModuleKind =
        when (kind) {
            ProtoDisabledEndpointModuleKind.DISABLED_ENDPOINT_MODULE_KIND_UNSPECIFIED -> {
                DisabledEndpointModuleKind.UNSPECIFIED
            }

            ProtoDisabledEndpointModuleKind.LINKAGE_ERROR -> {
                DisabledEndpointModuleKind.LINKAGE_ERROR
            }

            ProtoDisabledEndpointModuleKind.ADVICE_FAILED -> {
                DisabledEndpointModuleKind.ADVICE_FAILED
            }

            ProtoDisabledEndpointModuleKind.TRANSFORM_FAILED -> {
                DisabledEndpointModuleKind.TRANSFORM_FAILED
            }

            ProtoDisabledEndpointModuleKind.ROUTE_WALK_FAILED -> {
                DisabledEndpointModuleKind.ROUTE_WALK_FAILED
            }

            ProtoDisabledEndpointModuleKind.HOOK_UNMATCHED -> {
                DisabledEndpointModuleKind.HOOK_UNMATCHED
            }

            ProtoDisabledEndpointModuleKind.CONFIGURED_OFF -> {
                DisabledEndpointModuleKind.CONFIGURED_OFF
            }

            ProtoDisabledEndpointModuleKind.ROUTES_NOT_COUNTED -> {
                DisabledEndpointModuleKind.ROUTES_NOT_COUNTED
            }

            ProtoDisabledEndpointModuleKind.TOO_MANY_ROUTES,
            ProtoDisabledEndpointModuleKind.UNRECOGNIZED,
            -> {
                throw IllegalArgumentException("unrecognized disabled endpoint module kind on the wire: $kind")
            }
        }

    private fun toProto(location: DependencyLocation): ProtoDependencyLocation {
        val builder =
            ProtoDependencyLocation
                .newBuilder()
                .setDependencyId(location.dependencyId)
                .addAllIdentities(location.identities.map { toProto(it) })
                .setIdentitySource(toProto(location.identitySource))
                .setLocation(location.location)
                .setDiscoverySource(toProto(location.discoverySource))
        location.classCount?.let { builder.classCount = it }
        builder.sbomMatch = toProto(location.sbomMatch)
        location.sbomRef?.let { builder.sbomRef = it }
        return builder.build()
    }

    private fun fromProto(location: ProtoDependencyLocation): DependencyLocation =
        DependencyLocation(
            dependencyId = location.dependencyId,
            identities = location.identitiesList.map { fromProto(it) },
            identitySource = fromProto(location.identitySource),
            location = location.location,
            discoverySource = fromProto(location.discoverySource),
            classCount = if (location.hasClassCount()) location.classCount else null,
            sbomMatch = fromProto(location.sbomMatch),
            sbomRef = location.sbomRef.ifEmpty { null },
        )

    private fun toProto(report: SbomReport): ProtoSbomReport =
        ProtoSbomReport
            .newBuilder()
            .setState(toProto(report.state))
            .setReason(report.reason ?: "")
            .setLocation(report.location ?: "")
            .setRootRef(report.rootRef ?: "")
            .addAllComponents(report.components.map { toProto(it) })
            .addAllDependencies(report.dependencies.map { toProto(it) })
            .build()

    private fun fromProto(report: ProtoSbomReport): SbomReport =
        SbomReport(
            state = fromProto(report.state),
            reason = report.reason.ifEmpty { null },
            location = report.location.ifEmpty { null },
            rootRef = report.rootRef.ifEmpty { null },
            components = report.componentsList.map { fromProto(it) },
            dependencies = report.dependenciesList.map { fromProto(it) },
        )

    private fun toProto(component: SbomComponent): ProtoSbomComponent =
        ProtoSbomComponent
            .newBuilder()
            .setRef(component.ref)
            .setGroup(component.group ?: "")
            .setName(component.name)
            .setVersion(component.version)
            .setScope(toProto(component.scope))
            .build()

    private fun fromProto(component: ProtoSbomComponent): SbomComponent =
        SbomComponent(
            ref = component.ref,
            group = component.group.ifEmpty { null },
            name = component.name,
            version = component.version,
            scope = fromProto(component.scope),
        )

    private fun toProto(scope: SbomScope): ProtoSbomScope =
        when (scope) {
            SbomScope.UNSPECIFIED -> ProtoSbomScope.SBOM_SCOPE_UNSPECIFIED
            SbomScope.REQUIRED -> ProtoSbomScope.SBOM_SCOPE_REQUIRED
            SbomScope.OPTIONAL -> ProtoSbomScope.SBOM_SCOPE_OPTIONAL
            SbomScope.EXCLUDED -> ProtoSbomScope.SBOM_SCOPE_EXCLUDED
        }

    private fun fromProto(scope: ProtoSbomScope): SbomScope =
        when (scope) {
            ProtoSbomScope.SBOM_SCOPE_UNSPECIFIED -> SbomScope.UNSPECIFIED
            ProtoSbomScope.SBOM_SCOPE_REQUIRED -> SbomScope.REQUIRED
            ProtoSbomScope.SBOM_SCOPE_OPTIONAL -> SbomScope.OPTIONAL
            ProtoSbomScope.SBOM_SCOPE_EXCLUDED -> SbomScope.EXCLUDED
            ProtoSbomScope.UNRECOGNIZED -> throw IllegalArgumentException("unrecognized SBOM scope on the wire: $scope")
        }

    private fun toProto(dependency: SbomDependency): ProtoSbomDependency =
        ProtoSbomDependency
            .newBuilder()
            .setRef(dependency.ref)
            .addAllDependsOn(dependency.dependsOn)
            .build()

    private fun fromProto(dependency: ProtoSbomDependency): SbomDependency =
        SbomDependency(ref = dependency.ref, dependsOn = dependency.dependsOnList.toList())

    private fun toProto(state: SbomState): ProtoSbomState =
        when (state) {
            SbomState.FOUND -> ProtoSbomState.SBOM_FOUND
            SbomState.NOT_FOUND -> ProtoSbomState.SBOM_NOT_FOUND
            SbomState.UNREADABLE -> ProtoSbomState.SBOM_UNREADABLE
        }

    private fun fromProto(state: ProtoSbomState): SbomState =
        when (state) {
            ProtoSbomState.SBOM_FOUND -> {
                SbomState.FOUND
            }

            ProtoSbomState.SBOM_NOT_FOUND -> {
                SbomState.NOT_FOUND
            }

            ProtoSbomState.SBOM_UNREADABLE -> {
                SbomState.UNREADABLE
            }

            ProtoSbomState.SBOM_STATE_UNSPECIFIED, ProtoSbomState.UNRECOGNIZED -> {
                throw IllegalArgumentException("unrecognized SBOM state on the wire: $state")
            }
        }

    private fun toProto(match: SbomMatch): ProtoSbomMatch =
        when (match) {
            SbomMatch.UNSPECIFIED -> ProtoSbomMatch.SBOM_MATCH_UNSPECIFIED
            SbomMatch.MATCHED -> ProtoSbomMatch.SBOM_MATCHED
            SbomMatch.NOT_LISTED -> ProtoSbomMatch.SBOM_NOT_LISTED
            SbomMatch.AMBIGUOUS -> ProtoSbomMatch.SBOM_AMBIGUOUS
        }

    private fun fromProto(match: ProtoSbomMatch): SbomMatch =
        when (match) {
            ProtoSbomMatch.SBOM_MATCH_UNSPECIFIED -> {
                SbomMatch.UNSPECIFIED
            }

            ProtoSbomMatch.SBOM_MATCHED -> {
                SbomMatch.MATCHED
            }

            ProtoSbomMatch.SBOM_NOT_LISTED -> {
                SbomMatch.NOT_LISTED
            }

            ProtoSbomMatch.SBOM_AMBIGUOUS -> {
                SbomMatch.AMBIGUOUS
            }

            ProtoSbomMatch.UNRECOGNIZED -> {
                throw IllegalArgumentException("unrecognized SBOM match on the wire: $match")
            }
        }

    private fun toProto(identity: DependencyIdentity): ProtoDependencyIdentity =
        ProtoDependencyIdentity
            .newBuilder()
            .setGroupId(identity.groupId ?: "")
            .setArtifactId(identity.artifactId)
            .setVersion(identity.version ?: "")
            .build()

    private fun fromProto(identity: ProtoDependencyIdentity): DependencyIdentity =
        DependencyIdentity(
            groupId = identity.groupId.ifEmpty { null },
            artifactId = identity.artifactId,
            version = identity.version.ifEmpty { null },
        )

    private fun toProto(source: DependencyIdentitySource): ProtoDependencyIdentitySource =
        when (source) {
            DependencyIdentitySource.POM_PROPERTIES -> ProtoDependencyIdentitySource.POM_PROPERTIES
            DependencyIdentitySource.JAR_MANIFEST -> ProtoDependencyIdentitySource.JAR_MANIFEST
            DependencyIdentitySource.FILENAME -> ProtoDependencyIdentitySource.FILENAME
        }

    private fun fromProto(source: ProtoDependencyIdentitySource): DependencyIdentitySource =
        when (source) {
            ProtoDependencyIdentitySource.POM_PROPERTIES -> {
                DependencyIdentitySource.POM_PROPERTIES
            }

            ProtoDependencyIdentitySource.JAR_MANIFEST -> {
                DependencyIdentitySource.JAR_MANIFEST
            }

            ProtoDependencyIdentitySource.FILENAME -> {
                DependencyIdentitySource.FILENAME
            }

            ProtoDependencyIdentitySource.DEPENDENCY_IDENTITY_SOURCE_UNSPECIFIED,
            ProtoDependencyIdentitySource.GO_MODULE,
            ProtoDependencyIdentitySource.UNRECOGNIZED,
            -> {
                throw IllegalArgumentException("unrecognized dependency identity source on the wire: $source")
            }
        }

    private fun toProto(source: DependencyDiscoverySource): ProtoDependencyDiscoverySource =
        when (source) {
            DependencyDiscoverySource.STARTUP_CLASSPATH -> ProtoDependencyDiscoverySource.STARTUP_CLASSPATH
            DependencyDiscoverySource.LOAD -> ProtoDependencyDiscoverySource.LOAD
        }

    private fun fromProto(source: ProtoDependencyDiscoverySource): DependencyDiscoverySource =
        when (source) {
            ProtoDependencyDiscoverySource.STARTUP_CLASSPATH -> {
                DependencyDiscoverySource.STARTUP_CLASSPATH
            }

            ProtoDependencyDiscoverySource.LOAD -> {
                DependencyDiscoverySource.LOAD
            }

            ProtoDependencyDiscoverySource.DEPENDENCY_DISCOVERY_SOURCE_UNSPECIFIED,
            ProtoDependencyDiscoverySource.BUILD_INFO,
            ProtoDependencyDiscoverySource.UNRECOGNIZED,
            -> {
                throw IllegalArgumentException("unrecognized dependency discovery source on the wire: $source")
            }
        }

    private fun toProto(delta: DependencyDelta): ProtoDependencyDelta =
        ProtoDependencyDelta
            .newBuilder()
            .setDependencyId(delta.dependencyId)
            .setFirstLoadedAt(delta.firstLoadedAt)
            .setLoadedClassesTotal(delta.loadedClassesTotal)
            .build()

    private fun fromProto(delta: ProtoDependencyDelta): DependencyDelta =
        DependencyDelta(
            dependencyId = delta.dependencyId,
            firstLoadedAt = delta.firstLoadedAt,
            loadedClassesTotal = delta.loadedClassesTotal,
        )

    private fun toProto(references: ClassReferences): ProtoClassReferences =
        ProtoClassReferences
            .newBuilder()
            .setClassId(references.classId)
            .addAllReferencedClasses(references.referencedClasses)
            .build()

    private fun fromProto(references: ProtoClassReferences): ClassReferences =
        ClassReferences(
            classId = references.classId,
            referencedClasses = references.referencedClassesList,
        )

    private fun toProto(externalClass: ExternalClass): ProtoExternalClass {
        val builder =
            ProtoExternalClass
                .newBuilder()
                .setClassName(externalClass.className)
                .setAbsent(externalClass.absent)
        externalClass.dependencyId?.let { builder.dependencyId = it }
        return builder.build()
    }

    private fun fromProto(externalClass: ProtoExternalClass): ExternalClass =
        ExternalClass(
            className = externalClass.className,
            dependencyId = if (externalClass.hasDependencyId()) externalClass.dependencyId else null,
            absent = externalClass.absent,
        )
}
