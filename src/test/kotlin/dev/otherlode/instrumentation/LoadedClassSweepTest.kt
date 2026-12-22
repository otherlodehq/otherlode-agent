package dev.otherlode.instrumentation

import dev.otherlode.config.AgentConfig
import dev.otherlode.dependencies.DependencyResolver
import dev.otherlode.dependencies.JarClassifier
import dev.otherlode.dependencies.LoadedDependencyCounter
import dev.otherlode.export.FrameworkMarker
import dev.otherlode.export.ProbeKind
import dev.otherlode.export.ResourceAttributes
import dev.otherlode.registry.DependencyRegistry
import dev.otherlode.registry.EndpointRegistry
import dev.otherlode.registry.FrameworkMarkerDefinition
import dev.otherlode.registry.FrameworkMarkerRegistry
import dev.otherlode.registry.ProbeMeta
import dev.otherlode.registry.ProbeRegistry
import dev.otherlode.sbom.SbomIndex
import net.bytebuddy.ByteBuddy
import net.bytebuddy.agent.ByteBuddyAgent
import net.bytebuddy.description.annotation.AnnotationDescription
import net.bytebuddy.description.modifier.Visibility
import net.bytebuddy.dynamic.loading.ClassLoadingStrategy
import net.bytebuddy.implementation.StubMethod
import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy
import java.lang.instrument.Instrumentation
import java.util.logging.Handler
import java.util.logging.LogRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import java.util.logging.Level as JulLevel
import java.util.logging.Logger as JulLogger

class LoadedClassSweepTest {
    private val instrumentation: Instrumentation = ByteBuddyAgent.install()
    private val scopedConfig = AgentConfig.parse("includePackages=com.example")

    private fun oneMethodProbe(): List<ProbeMeta> = listOf(ProbeMeta(ProbeKind.METHOD, "m", "()V", line = 1))

    private fun captureLogRecords(
        loggerName: String,
        block: () -> Unit,
    ): List<LogRecord> {
        val records = mutableListOf<LogRecord>()
        val handler =
            object : Handler() {
                override fun publish(record: LogRecord) {
                    records += record
                }

                override fun flush() {}

                override fun close() {}
            }
        val julLogger = JulLogger.getLogger(loggerName)
        val originalLevel = julLogger.level
        julLogger.addHandler(handler)
        julLogger.level = JulLevel.ALL
        try {
            block()
        } finally {
            julLogger.removeHandler(handler)
            julLogger.level = originalLevel
        }
        return records
    }

    @Test
    fun `confirmFrom sees every loaded class's name, not the forward direction's filtered candidates`() {
        val registry = ProbeRegistry(confirmsDefinitions = true)
        registry.register("java.lang.String", layoutHash = 1L, probes = oneMethodProbe())
        val sweep =
            LoadedClassSweep(instrumentation, registry, EndpointRegistry(), AgentConfig.parse("includePackages=java.lang;com.example"))

        sweep.run(runForwardPass = true)

        assertEquals(
            0,
            registry.unconfirmedClassCount(),
            "a class isCandidate would reject must still be confirmed from the JVM's raw loaded-class names",
        )
        assertEquals(0, registry.withheldForGoodClassCount())
    }

    @Test
    fun `a registered class the JVM has loaded is confirmed by a sweep`() {
        val registry = ProbeRegistry(confirmsDefinitions = true)
        registry.register(LoadedClassSweepTest::class.java.name, layoutHash = 1L, probes = oneMethodProbe())
        val sweep = LoadedClassSweep(instrumentation, registry, EndpointRegistry(), scopedConfig)

        sweep.run(runForwardPass = false)

        assertEquals(0, registry.unconfirmedClassCount())
    }

    @Test
    fun `one WARNING is logged per class newly withheld for good, and none again for the same class`() {
        val registry = ProbeRegistry(confirmsDefinitions = true)
        registry.register("com.example.never.Loaded", layoutHash = 1L, probes = oneMethodProbe())
        val sweep = LoadedClassSweep(instrumentation, registry, EndpointRegistry(), scopedConfig)

        val records =
            captureLogRecords(LoadedClassSweep::class.java.name) {
                sweep.run(runForwardPass = false)
                sweep.run(runForwardPass = false)
                sweep.run(runForwardPass = false)
            }

        val warnings = records.filter { it.level == JulLevel.WARNING && it.message.contains("com.example.never.Loaded") }
        assertEquals(1, warnings.size, "confirmFrom returns a withheld class's name once and never again")
        assertEquals(1, registry.withheldForGoodClassCount())
    }

    @Test
    fun `the shutdown summary is logged only on the final flush and only when a class was withheld`() {
        val registry = ProbeRegistry(confirmsDefinitions = true)
        registry.register("com.example.never.Loaded", layoutHash = 1L, probes = oneMethodProbe())
        val sweep = LoadedClassSweep(instrumentation, registry, EndpointRegistry(), scopedConfig)

        val beforeFinal =
            captureLogRecords(LoadedClassSweep::class.java.name) {
                sweep.run(runForwardPass = false)
                sweep.run(runForwardPass = false, final = false)
            }
        assertTrue(
            beforeFinal.none { it.message.contains("withheld") && it.message.contains("were") },
            "no summary line before the final flush, even once a class is withheld",
        )
        assertEquals(1, registry.withheldForGoodClassCount())

        val onFinal =
            captureLogRecords(LoadedClassSweep::class.java.name) {
                sweep.run(runForwardPass = false, final = true)
            }
        val summary = onFinal.filter { it.level == JulLevel.WARNING && it.message.contains("1") && it.message.contains("never confirmed") }
        assertEquals(1, summary.size)
    }

    @Test
    fun `the shutdown summary is not logged when no class was withheld`() {
        val registry = ProbeRegistry(confirmsDefinitions = true)
        val sweep = LoadedClassSweep(instrumentation, registry, EndpointRegistry(), scopedConfig)

        val records = captureLogRecords(LoadedClassSweep::class.java.name) { sweep.run(runForwardPass = false, final = true) }

        assertTrue(records.none { it.message.contains("never confirmed") })
    }

    @Test
    fun `a runtime-generated proxy class the JVM has loaded is not reported as a blind spot`() {
        val name = "com.example.target.Config\$\$SpringCGLIB\$\$0"
        val generated =
            ByteBuddy()
                .subclass(Any::class.java)
                .name(name)
                .make()
                .load(javaClass.classLoader, ClassLoadingStrategy.Default.WRAPPER)
                .loaded
        val registry = ProbeRegistry()
        val config = AgentConfig.parse("includePackages=com.example.target")

        LoadedClassSweep(instrumentation, registry, EndpointRegistry(), config).run(runForwardPass = true)

        val unreported =
            registry
                .manifest(
                    ResourceAttributes("test", null, "instance-1", null, "run-1"),
                ).unreportedClasses
                .map { it.className }
        assertTrue(generated.name !in unreported, "a proxy the agent leaves alone on purpose is not a blind spot: $unreported")
    }

    @Test
    fun `the dependency count runs and marks a generation even when the confirmation pass throws`() {
        val registry =
            object : ProbeRegistry(confirmsDefinitions = true) {
                override fun confirmFrom(
                    loadedClassNames: Set<String>,
                    registeredUpTo: Long,
                ): List<String> = throw IllegalStateException("simulated confirm failure")
            }
        registry.register("com.example.Unconfirmed", layoutHash = 1L, probes = oneMethodProbe())
        val dependencies =
            DependencyRegistry().apply {
                recordSbom(SbomIndex.notFound())
                markListingComplete()
            }
        val sweep =
            LoadedClassSweep(instrumentation, registry, EndpointRegistry(), scopedConfig, LoadedDependencyCounter(dependencies) { null })

        assertFailsWith<IllegalStateException> { sweep.run(runForwardPass = true) }

        assertEquals(1, dependencies.countGeneration, "a confirmation failure must not stop the dependency count")
    }

    private val sweptClass = LoadedClassSweepTest::class.java.name

    private fun markers(vararg names: String) =
        FrameworkMarkerRegistry(names.map { FrameworkMarkerDefinition(it.substringAfterLast('.'), listOf(listOf(it))) })

    @Test
    fun `the forward pass records a marker whose class the JVM has defined`() {
        val markers = markers(sweptClass, "com.example.markers.NotLoaded")
        val sweep =
            LoadedClassSweep(
                instrumentation,
                ProbeRegistry(),
                EndpointRegistry(),
                scopedConfig,
                frameworkMarkers = markers,
                clock = { 42L },
            )

        sweep.run(runForwardPass = true)

        assertEquals(listOf(FrameworkMarker("LoadedClassSweepTest", listOf(sweptClass), 42L)), markers.seenMarkers())
    }

    @Test
    fun `a pass that is not the forward pass records a marker too`() {
        val markers = markers(sweptClass)
        val sweep =
            LoadedClassSweep(instrumentation, ProbeRegistry(), EndpointRegistry(), scopedConfig, frameworkMarkers = markers, clock = { 7L })

        sweep.run(runForwardPass = false)

        assertEquals(listOf(FrameworkMarker("LoadedClassSweepTest", listOf(sweptClass), 7L)), markers.seenMarkers())
    }

    @Test
    fun `a marker is recorded even when the confirmation pass throws`() {
        val registry =
            object : ProbeRegistry(confirmsDefinitions = true) {
                override fun confirmFrom(
                    loadedClassNames: Set<String>,
                    registeredUpTo: Long,
                ): List<String> = throw IllegalStateException("simulated confirm failure")
            }
        registry.register("com.example.Unconfirmed", layoutHash = 1L, probes = oneMethodProbe())
        val markers = markers(sweptClass)
        val sweep = LoadedClassSweep(instrumentation, registry, EndpointRegistry(), scopedConfig, frameworkMarkers = markers)

        assertFailsWith<IllegalStateException> { sweep.run(runForwardPass = true) }

        assertEquals(1, markers.seenMarkers().size)
    }

    private class RecordingLoader(
        private val classFiles: Map<String, ByteArray>,
    ) : ClassLoader(LoadedClassSweepTest::class.java.classLoader) {
        val served = mutableListOf<String>()

        override fun findClass(name: String): Class<*> {
            val bytes = classFiles[name] ?: throw ClassNotFoundException(name)
            served += name
            return defineClass(name, bytes, 0, bytes.size)
        }
    }

    @Test
    fun `a sweep loads no class that a loaded class names in a member or an annotation`() {
        val named = "com.example.swept"
        val annotation = ByteBuddy().makeAnnotation().name("$named.Marker").annotateType(retainedAtRunTime()).make()
        val fieldType = ByteBuddy().subclass(Any::class.java).name("$named.FieldType").make()
        val parameterType = ByteBuddy().subclass(Any::class.java).name("$named.ParameterType").make()
        val holder =
            ByteBuddy()
                .subclass(Any::class.java)
                .name("$named.Holder")
                .annotateType(AnnotationDescription.Builder.ofType(annotation.typeDescription).build())
                .defineField("field", fieldType.typeDescription, Visibility.PUBLIC)
                .defineMethod("method", Void.TYPE, Visibility.PUBLIC)
                .withParameters(parameterType.typeDescription)
                .intercept(StubMethod.INSTANCE)
                .make()
        val loader = RecordingLoader(listOf(annotation, fieldType, parameterType, holder).associate { it.typeDescription.name to it.bytes })
        val loaded = loader.loadClass("$named.Holder")
        val registry = ProbeRegistry(confirmsDefinitions = true)
        registry.register("$named.Awaited", layoutHash = 1L, probes = oneMethodProbe())
        val dependencies =
            DependencyRegistry().apply {
                recordSbom(SbomIndex.notFound())
                markListingComplete()
            }
        val resolver = DependencyResolver(dependencies, JarClassifier(scopedConfig.includePackages, scopedConfig.excludePackages))

        LoadedClassSweep(
            instrumentation,
            registry,
            EndpointRegistry(),
            scopedConfig,
            LoadedDependencyCounter(dependencies, resolver::resolve),
            markers("$named.Holder"),
        ).run(runForwardPass = true, final = true)

        val unreported = registry.manifest(ResourceAttributes("test", null, "instance-1", null, "run-1")).unreportedClasses
        assertTrue("$named.Holder" in unreported.map { it.className }, "the sweep read the class: $unreported")
        assertEquals(listOf("$named.Holder"), loader.served)
        loaded.declaredFields
        assertEquals(listOf("$named.Holder", "$named.FieldType"), loader.served, "reading the members would have loaded one")
    }

    private fun retainedAtRunTime(): AnnotationDescription =
        AnnotationDescription.Builder
            .ofType(Retention::class.java)
            .define("value", RetentionPolicy.RUNTIME)
            .build()
}
