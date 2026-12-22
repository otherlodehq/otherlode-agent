package dev.otherlode.instrumentation.endpoints.jaxrs

import com.example.jaxrs.fixture.ApiOrdersResource
import dev.otherlode.export.DisabledEndpointModuleKind
import dev.otherlode.instrumentation.endpoints.api.AdviceBinder
import dev.otherlode.registry.EndpointRegistry
import dev.otherlode.registry.HandlerRef
import jakarta.ws.rs.Encoded
import jakarta.ws.rs.GET
import jakarta.ws.rs.HttpMethod
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import net.bytebuddy.ByteBuddy
import net.bytebuddy.description.annotation.AnnotationDescription
import net.bytebuddy.description.modifier.MethodManifestation
import net.bytebuddy.description.modifier.Visibility
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.dynamic.ClassFileLocator
import net.bytebuddy.implementation.FixedValue
import net.bytebuddy.pool.TypePool
import java.lang.reflect.Proxy
import java.net.URLClassLoader
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class JaxRsModuleAnnotationInheritanceTest {
    private val advice = AdviceBinder(JaxRsModule::class.java.classLoader, ApiOrdersResource::class.java.classLoader)

    @Test
    fun `jerseyPresent true carries the interface's class-level Path onto both inherited methods`() {
        withRecordingResolver { calls ->
            val module = JaxRsModule(jerseyPresent = { true })

            module.transform(
                ByteBuddy().decorate(ApiOrdersResource::class.java),
                TypeDescription.ForLoadedType.of(ApiOrdersResource::class.java),
                advice,
                ApiOrdersResource::class.java.classLoader,
            )

            val templates = calls.map { it.verb to it.template }.toSet()
            assertEquals(setOf("GET" to "/api/orders/{id}", "POST" to "/api/orders"), templates)
        }
    }

    @Test
    fun `an annotated native method is neither declared nor hooked`() {
        withRecordingResolver { calls ->
            // The test describes the generated class from bytes and never loads it, so the test JVM's own agent never sees it.
            val loader = JaxRsModule::class.java.classLoader
            val name = "com.example.jaxrs.generated.NativeMethodResource"

            fun annotated(
                type: Class<out Annotation>,
                value: String? = null,
            ) = AnnotationDescription.Builder
                .ofType(type)
                .let { if (value == null) it else it.define("value", value) }
                .build()
            val unloaded =
                ByteBuddy()
                    .subclass(Any::class.java)
                    .name(name)
                    .annotateType(annotated(Path::class.java, "/native-method"))
                    .defineMethod("woven", String::class.java, Visibility.PUBLIC)
                    .intercept(FixedValue.value("woven"))
                    .annotateMethod(annotated(GET::class.java), annotated(Path::class.java, "/woven"))
                    .defineMethod("spin", String::class.java, Visibility.PUBLIC, MethodManifestation.NATIVE)
                    .withoutCode()
                    .annotateMethod(annotated(GET::class.java), annotated(Path::class.java, "/native"))
                    .make()
            val locator = ClassFileLocator.Compound(ClassFileLocator.Simple.of(unloaded), ClassFileLocator.ForClassLoader.of(loader))
            val type =
                TypePool.Default
                    .of(locator)
                    .describe(name)
                    .resolve()
            val binder = AdviceBinder(JaxRsModule::class.java.classLoader, loader).forCall()

            JaxRsModule(jerseyPresent = { true }).transform(ByteBuddy().redefine<Any>(type, locator), type, binder, loader)

            assertEquals(setOf("GET" to "/native-method/woven"), calls.map { it.verb to it.template }.toSet())
            val hook = binder.recordedHooks().single()
            assertEquals(listOf("woven"), type.declaredMethods.filter { hook.methodMatcher.matches(it) }.map { it.internalName })
        }
    }

    @Test
    fun `jerseyPresent false leaves a class whose only class-level Path is an interface's undeclared`() {
        withRecordingResolver { calls ->
            val module = JaxRsModule(jerseyPresent = { false })

            module.transform(
                ByteBuddy().decorate(ApiOrdersResource::class.java),
                TypeDescription.ForLoadedType.of(ApiOrdersResource::class.java),
                advice,
                ApiOrdersResource::class.java.classLoader,
            )

            assertEquals(emptyList(), calls, "without Jersey the class has no @Path of its own, so it is no resource")
        }
        // This test does not assert the INFO line, because System.Logger reaches java.util.logging only once the JUL
        // LogManager is initialised, which this test does not control.
    }

    @Test
    fun `a path inherited from two interfaces at once resolves to the first declared`() {
        withRecordingResolver { calls ->
            val module = JaxRsModule(jerseyPresent = { false })

            module.transform(
                ByteBuddy().decorate(PingResource::class.java),
                TypeDescription.ForLoadedType.of(PingResource::class.java),
                advice,
                PingResource::class.java.classLoader,
            )

            assertEquals(listOf("GET" to "/ping-a"), calls.map { it.verb to it.template })
        }
    }

    @Test
    fun `a superclass's class-level Path is inherited when Jersey is present`() {
        assertEquals(setOf("GET" to "/legacy/{id}"), declaredBy(LegacyResource::class.java, jerseyPresent = true))
    }

    @Test
    fun `a class whose only class-level Path is a superclass's declares nothing when Jersey is absent`() {
        assertEquals(emptySet(), declaredBy(LegacyResource::class.java, jerseyPresent = false))
    }

    @Test
    fun `a class with no class-level Path anywhere, such as a sub-resource, declares nothing`() {
        assertEquals(emptySet(), declaredBy(LocatedSubResource::class.java, jerseyPresent = true))
    }

    @Test
    fun `a class-level Path two superclasses up is inherited`() {
        assertEquals(setOf("GET" to "/deep/leaf"), declaredBy(DeepLeafResource::class.java, jerseyPresent = true))
    }

    @Test
    fun `a superclass's class-level Path wins over an interface's, as Jersey resolves it`() {
        assertEquals(setOf("GET" to "/from-class/both"), declaredBy(BothSourcesResource::class.java, jerseyPresent = true))
    }

    @Test
    fun `a class-level Path on a superclass's own interface is inherited`() {
        assertEquals(setOf("GET" to "/from-iface/mid"), declaredBy(MidInterfaceResource::class.java, jerseyPresent = true))
    }

    @Test
    fun `a method with no annotation anywhere is not an endpoint`() {
        assertEquals(emptySet(), declaredBy(UnannotatedResource::class.java, jerseyPresent = true))
    }

    @Test
    fun `a method inherits its verb and path from the superclass method it overrides`() {
        assertEquals(setOf("GET" to "/inherited"), declaredBy(OverridingResource::class.java, jerseyPresent = false))
    }

    @Test
    fun `a method inherits its annotations through a superinterface of an implemented interface`() {
        assertEquals(setOf("GET" to "/grandparent"), declaredBy(GrandInterfaceResource::class.java, jerseyPresent = false))
    }

    @Test
    fun `a method inherits annotations through type arguments, arrays and a method's own type variable`() {
        assertEquals(
            setOf("GET" to "/array", "GET" to "/own-variable", "GET" to "/bound"),
            declaredBy(GenericShapesResource::class.java, jerseyPresent = false),
        )
    }

    @Test
    fun `an overload of an annotated generic method inherits nothing`() {
        assertEquals(setOf("GET" to "/found"), declaredBy(OverloadingResource::class.java, jerseyPresent = false))
    }

    @Test
    fun `a primitive parameter overrides a type variable except beside Jersey, which serves no such route`() {
        assertEquals(setOf("GET" to "/found"), declaredBy(PrimitiveResource::class.java, jerseyPresent = false))
        assertEquals(emptySet(), declaredBy(PrimitiveResource::class.java, jerseyPresent = true))
    }

    @Test
    fun `an interface of a superclass comes before the class's own`() {
        assertEquals(setOf("GET" to "/from-superclass"), declaredBy(SuperclassInterfaceResource::class.java, jerseyPresent = false))
    }

    @Test
    fun `a method with the same parameter types comes before one whose type parameter is filled in`() {
        assertEquals(setOf("GET" to "/exact"), declaredBy(ExactResource::class.java, jerseyPresent = true))
    }

    @Test
    fun `an interface that annotates its parent's method again is no conflict, and two unrelated interfaces are`() {
        val records = mutableListOf<LogRecord>()
        val handler =
            object : Handler() {
                override fun publish(record: LogRecord) {
                    records += record
                }

                override fun flush() = Unit

                override fun close() = Unit
            }
        val logger = Logger.getLogger(JaxRsModule::class.java.name)
        logger.addHandler(handler)
        try {
            assertEquals(setOf("GET" to "/narrowed"), declaredBy(NarrowedResource::class.java, jerseyPresent = true))
            assertEquals(emptyList(), records.map { it.message })

            assertEquals(setOf("GET" to "/from-interface"), declaredBy(ConflictingResource::class.java, jerseyPresent = true))
            assertEquals(1, records.size)
        } finally {
            logger.removeHandler(handler)
        }
    }

    @Test
    fun `an object in a default argument, whose type variable the class file does not declare, keeps its route`() {
        val type = AnonymousFinders().finder<String>().javaClass
        assertEquals(setOf("GET" to "/anonymous/found"), declaredBy(type, jerseyPresent = true))
    }

    @Test
    fun `a generic supertype the type pool cannot resolve leaves the class's other routes declared`() {
        val hidden = Finder::class.java.name
        val loader = OverloadingResource::class.java.classLoader
        val locator =
            object : ClassFileLocator {
                private val delegate = ClassFileLocator.ForClassLoader.of(loader)

                override fun locate(name: String): ClassFileLocator.Resolution =
                    if (name == hidden) ClassFileLocator.Resolution.Illegal(name) else delegate.locate(name)

                override fun close() = delegate.close()
            }
        val described =
            TypePool.Default
                .of(locator)
                .describe(HiddenFinderResource::class.java.name)
                .resolve()
        withRecordingResolver { calls ->
            JaxRsModule(jerseyPresent = { true }).transform(
                ByteBuddy().decorate(HiddenFinderResource::class.java),
                described,
                advice,
                loader,
            )

            assertEquals(setOf("GET" to "/own"), calls.map { it.verb to it.template }.toSet())
        }
    }

    @Test
    fun `Produces on an override stops inheritance beside Jersey and not beside RESTEasy Reactive`() {
        assertEquals(emptySet(), declaredBy(ProducingResource::class.java, jerseyPresent = true))
        assertEquals(
            setOf("GET" to "/parent"),
            declaredBy(ProducingResource::class.java, jerseyPresent = false, loader = restEasyReactiveLoader()),
        )
    }

    @Test
    fun `Encoded on an override does not stop inheritance beside Jersey`() {
        assertEquals(setOf("GET" to "/parent"), declaredBy(EncodedResource::class.java, jerseyPresent = true))
    }

    @Test
    fun `a custom annotation meta-annotated with HttpMethod is read as that verb, uppercased`() {
        assertEquals(setOf("PURGE" to "/cache"), declaredBy(CustomVerbResource::class.java, jerseyPresent = false))
    }

    @Test
    fun `a supertype the type pool cannot resolve but the loader can load is read from the loaded class`() {
        val hidden = LegacyBase::class.java.name
        val loader = LegacyResource::class.java.classLoader
        val locator =
            object : ClassFileLocator {
                private val delegate = ClassFileLocator.ForClassLoader.of(loader)

                override fun locate(name: String): ClassFileLocator.Resolution =
                    if (name == hidden) ClassFileLocator.Resolution.Illegal(name) else delegate.locate(name)

                override fun close() = delegate.close()
            }
        val described =
            TypePool.Default
                .of(locator)
                .describe(LegacyResource::class.java.name)
                .resolve()

        lateinit var declared: Set<Pair<String, String>>
        withRecordingResolver { calls ->
            JaxRsModule(jerseyPresent = { true }).transform(
                ByteBuddy().decorate(LegacyResource::class.java),
                described,
                advice,
                loader,
            )
            declared = calls.map { it.verb to it.template }.toSet()
        }

        assertEquals(setOf("GET" to "/legacy/{id}"), declared)
    }

    @Test
    fun `the default module reads Jersey's presence from the loader it is given`() {
        val withJersey = declaredByDefaultModule(LegacyResource::class.java.classLoader)
        val withoutJersey = declaredByDefaultModule(URLClassLoader(arrayOf(), null))

        assertEquals(setOf("GET" to "/legacy/{id}"), withJersey)
        assertEquals(emptySet(), withoutJersey)
    }

    private fun declaredByDefaultModule(classLoader: ClassLoader?): Set<Pair<String, String>> {
        lateinit var declared: Set<Pair<String, String>>
        withRecordingResolver { calls ->
            JaxRsModule().transform(
                ByteBuddy().decorate(LegacyResource::class.java),
                TypeDescription.ForLoadedType.of(LegacyResource::class.java),
                advice,
                classLoader,
            )
            declared = calls.map { it.verb to it.template }.toSet()
        }
        return declared
    }

    @Test
    fun `an interface's class-level Path is carried when RESTEasy Reactive's server classes are on the loader`() {
        assertEquals(
            setOf("GET" to "/api/orders/{id}", "POST" to "/api/orders", "GET" to "/api/orders/{id}/audit"),
            declaredBy(ApiOrdersResource::class.java, jerseyPresent = false, loader = restEasyReactiveLoader()),
        )
    }

    @Test
    fun `a concrete subclass of an abstract Path class is declared when RESTEasy Reactive's server classes are on the loader`() {
        assertEquals(
            setOf("GET" to "/legacy/{id}"),
            declaredBy(LegacyResource::class.java, jerseyPresent = false, loader = restEasyReactiveLoader()),
        )
    }

    @Test
    fun `neither inherited class-level Path is declared without Jersey or RESTEasy Reactive`() {
        val bare = URLClassLoader(arrayOf(), null)

        assertEquals(emptySet(), declaredBy(ApiOrdersResource::class.java, jerseyPresent = false, loader = bare))
        assertEquals(emptySet(), declaredBy(LegacyResource::class.java, jerseyPresent = false, loader = bare))
    }

    @Test
    fun `RESTEasy Reactive's common classes alone do not open the gate`() {
        val commonOnly = URLClassLoader(arrayOf(requiredJar(RESTEASY_REACTIVE_COMMON_JAR)), null)

        assertEquals(emptySet(), declaredBy(ApiOrdersResource::class.java, jerseyPresent = false, loader = commonOnly))
    }

    @Test
    fun `Jersey alone still opens the gate with RESTEasy Reactive absent`() {
        assertEquals(
            setOf("GET" to "/api/orders/{id}", "POST" to "/api/orders"),
            declaredBy(ApiOrdersResource::class.java, jerseyPresent = true, loader = URLClassLoader(arrayOf(), null)),
        )
    }

    @Test
    fun `under RESTEasy Reactive alone a concrete superclass's Path is not inherited and an interface's is`() {
        assertEquals(
            setOf("GET" to "/from-iface/child"),
            declaredBy(ConcreteBaseChildResource::class.java, jerseyPresent = false, loader = restEasyReactiveLoader()),
        )
        assertEquals(
            setOf("GET" to "/concrete-base/child"),
            declaredBy(ConcreteBaseChildResource::class.java, jerseyPresent = true, loader = restEasyReactiveLoader()),
        )
    }

    @Test
    fun `under RESTEasy Reactive alone an interface on a superclass is inherited and an abstract Path two levels up is not`() {
        val loader = restEasyReactiveLoader()

        assertEquals(
            setOf("GET" to "/from-iface/mid"),
            declaredBy(MidInterfaceResource::class.java, jerseyPresent = false, loader = loader),
        )
        assertEquals(emptySet(), declaredBy(DeepLeafResource::class.java, jerseyPresent = false, loader = loader))
    }

    @Test
    fun `under RESTEasy Reactive alone only the direct subclass of an abstract Path class is declared`() {
        val loader = restEasyReactiveLoader()

        assertEquals(setOf("GET" to "/between/mid"), declaredBy(BetweenMidResource::class.java, jerseyPresent = false, loader = loader))
        assertEquals(emptySet(), declaredBy(BetweenLeafResource::class.java, jerseyPresent = false, loader = loader))
    }

    @Test
    fun `a synthetic subclass of a resource, as Quarkus ArC generates, is not matched`() {
        val generated =
            ByteBuddy()
                .subclass(OwnPathResource::class.java)
                .name(OwnPathResource::class.java.name + "_Subclass")
                .modifiers(
                    net.bytebuddy.description.modifier.Visibility.PUBLIC,
                    net.bytebuddy.description.modifier.SyntheticState.SYNTHETIC,
                ).make()
                .typeDescription

        val matcher = JaxRsModule(jerseyPresent = { false }, restEasyReactivePresent = { true }).typeMatcher(restEasyReactiveLoader())
        assertEquals(true, matcher.matches(TypeDescription.ForLoadedType.of(OwnPathResource::class.java)))
        assertEquals(false, matcher.matches(generated))
    }

    @Test
    fun `the detection class is in the RESTEasy Reactive server jar`() {
        assertNotNull(restEasyReactiveLoader().getResource("org/jboss/resteasy/reactive/server/core/ResteasyReactiveRequestContext.class"))
    }

    @Test
    fun `the RESTEasy Reactive check is one lookup per loader`() {
        val lookups = mutableListOf<String>()
        val loader =
            object : ClassLoader(null) {
                override fun getResource(name: String): java.net.URL? {
                    lookups += name
                    return java.net.URI("file:/$name").toURL()
                }
            }

        repeat(3) { declaredBy(ApiOrdersResource::class.java, jerseyPresent = false, loader = loader) }

        assertEquals(listOf("org/jboss/resteasy/reactive/server/core/ResteasyReactiveRequestContext.class"), lookups)
    }

    private fun requiredJar(property: String): java.net.URL =
        java.io
            .File(requireNotNull(System.getProperty(property)) { "$property is not set" })
            .toURI()
            .toURL()

    private fun restEasyReactiveLoader(): ClassLoader = URLClassLoader(arrayOf(requiredJar(RESTEASY_REACTIVE_SERVER_JAR)), null)

    private fun declaredBy(
        type: Class<*>,
        jerseyPresent: Boolean,
        loader: ClassLoader? = type.classLoader,
    ): Set<Pair<String, String>> {
        lateinit var declared: Set<Pair<String, String>>
        withRecordingResolver { calls ->
            JaxRsModule(jerseyPresent = { jerseyPresent }).transform(
                ByteBuddy().decorate(type),
                TypeDescription.ForLoadedType.of(type),
                advice,
                loader,
            )
            declared = calls.map { it.verb to it.template }.toSet()
        }
        return declared
    }

    private fun withRecordingResolver(block: (List<RegisterCall>) -> Unit) {
        val calls = mutableListOf<RegisterCall>()
        installResolver(recordingResolver(calls))
        try {
            block(calls)
        } finally {
            installResolver(endpointRegistryResolver(JaxRsTestAgent.endpointRegistry))
        }
    }
}

private const val RESTEASY_REACTIVE_SERVER_JAR = "otherlode.test.resteasyReactiveServerJar"
private const val RESTEASY_REACTIVE_COMMON_JAR = "otherlode.test.resteasyReactiveCommonJar"

private data class RegisterCall(
    val verb: String,
    val template: String,
)

private fun installResolver(resolver: Any) {
    val endpointsClass = Class.forName("dev.otherlode.bootstrap.OtherlodeEndpoints", false, null)
    val resolverInterface = Class.forName("dev.otherlode.bootstrap.OtherlodeEndpoints\$Resolver", false, null)
    endpointsClass.getMethod("install", resolverInterface).invoke(null, resolver)
}

// The JVM verifies a compiled implementer of OtherlodeEndpoints.Resolver against the interface when its class file
// loads, during Gradle's scan for test classes, which can run before the bootstrap loader carries the interface.
private fun resolverProxy(dispatch: (methodName: String, args: Array<out Any?>) -> Any?): Any {
    val resolverInterface = Class.forName("dev.otherlode.bootstrap.OtherlodeEndpoints\$Resolver", false, null)
    val loader = Thread.currentThread().contextClassLoader
    return Proxy.newProxyInstance(loader, arrayOf(resolverInterface)) { _, method, args -> dispatch(method.name, args ?: emptyArray()) }
}

private fun recordingResolver(calls: MutableList<RegisterCall>): Any =
    resolverProxy { name, args ->
        when (name) {
            "register" -> {
                calls += RegisterCall(args[2] as String, args[3] as String)
                null
            }

            "toString" -> {
                "RecordingResolver"
            }

            "hashCode" -> {
                System.identityHashCode(calls)
            }

            "equals" -> {
                args.getOrNull(0) === calls
            }

            else -> {
                null
            }
        }
    }

// Registers straight through, without RegistryResolver's per-transform staging. Test classes that run later in this
// JVM keep it, so no test in this suite may assert on when a declaration lands.
private fun endpointRegistryResolver(registry: EndpointRegistry): Any =
    resolverProxy { name, args ->
        when (name) {
            "lookup" -> {
                registry.lookup(args[0]!!)
            }

            "register" -> {
                registry.register(
                    key = args[0]!!,
                    framework = args[1] as String,
                    verb = args[2] as String?,
                    verbatimTemplate = args[3] as String,
                    contextPath = args[4] as String?,
                    handler = (args[5] as String?)?.let { HandlerRef(it, args[6] as String?, args[7] as String?) },
                )
            }

            "recordDispatch" -> {
                registry.recordDispatch(
                    key = args[0]!!,
                    framework = args[1] as String,
                    verb = args[2] as String?,
                    verbatimTemplate = args[3] as String,
                    contextPath = args[4] as String?,
                    handlerClass = args[5] as String?,
                )
            }

            "hit" -> {
                (args[0] as EndpointRegistry.EndpointEntry).hit()
                null
            }

            "attachHandler" -> {
                val handlerClass = args[1] as String?
                if (handlerClass != null) {
                    registry.attachHandler(
                        args[0] as EndpointRegistry.EndpointEntry,
                        HandlerRef(handlerClass, args[2] as String?, args[3] as String?),
                    )
                }
                null
            }

            "disableModule" -> {
                registry.recordDisabledModule(args[0] as String, args[2] as String, DisabledEndpointModuleKind.UNSPECIFIED)
                null
            }

            "toString" -> {
                "EndpointRegistryResolver"
            }

            "hashCode" -> {
                System.identityHashCode(registry)
            }

            "equals" -> {
                false
            }

            else -> {
                null
            }
        }
    }

private interface PingA {
    @GET
    @Path("/ping-a")
    fun ping(): String
}

private interface PingB {
    @GET
    @Path("/ping-b")
    fun ping(): String
}

@Path("/")
private class PingResource :
    PingA,
    PingB {
    override fun ping(): String = "pong"
}

@Path("/legacy")
private abstract class LegacyBase

private class LegacyResource : LegacyBase() {
    @GET
    @Path("/{id}")
    fun find(): String = "one"
}

@Path("/deep")
private abstract class DeepRoot

private abstract class DeepMiddle : DeepRoot()

private class DeepLeafResource : DeepMiddle() {
    @GET
    @Path("/leaf")
    fun leaf(): String = "leaf"
}

@Path("/from-iface")
private interface PathBearingInterface

@Path("/from-class")
private abstract class PathBearingBase

private class BothSourcesResource :
    PathBearingBase(),
    PathBearingInterface {
    @GET
    @Path("/both")
    fun both(): String = "both"
}

private abstract class MidWithInterface : PathBearingInterface

private class MidInterfaceResource : MidWithInterface() {
    @GET
    @Path("/mid")
    fun mid(): String = "mid"
}

@Path("/concrete-base")
private open class ConcretePathBase

private class ConcreteBaseChildResource :
    ConcretePathBase(),
    PathBearingInterface {
    @GET
    @Path("/child")
    fun child(): String = "child"
}

@Path("/between")
private abstract class BetweenTop

private open class BetweenMidResource : BetweenTop() {
    @GET
    @Path("/mid")
    open fun mid(): String = "mid"
}

private class BetweenLeafResource : BetweenMidResource() {
    @GET
    @Path("/leaf")
    fun leaf(): String = "leaf"
}

@Path("/own")
open class OwnPathResource {
    @GET
    open fun get(): String = "own"
}

private class UnannotatedResource {
    fun plain(): String = "plain"
}

private abstract class AnnotatedMethodBase {
    @GET
    @Path("/inherited")
    open fun read(): String = "base"
}

@Path("/")
private class OverridingResource : AnnotatedMethodBase() {
    override fun read(): String = "child"
}

private interface GenericShapes<T : Any, B : Number> {
    @GET
    @Path("/array")
    fun array(ids: Array<T>): String

    @GET
    @Path("/own-variable")
    fun <T : CharSequence> ownVariable(value: T): String

    @GET
    @Path("/bound")
    fun <V : B> bound(value: V): String
}

@Path("/")
private class GenericShapesResource : GenericShapes<String, Number> {
    override fun array(ids: Array<String>): String = "array"

    override fun <T : CharSequence> ownVariable(value: T): String = "own variable"

    override fun <V : Number> bound(value: V): String = "bound"
}

private interface Finder<T> {
    @GET
    @Path("/found")
    fun find(id: T): String
}

@Path("/")
private class OverloadingResource : Finder<String> {
    override fun find(id: String): String = id

    fun find(id: StringBuilder): String = "overload of $id"
}

@Path("/")
private class PrimitiveResource : Finder<Long> {
    override fun find(id: Long): String = "$id"
}

private interface ExactOrFilledIn<T> {
    @GET
    @Path("/filled-in")
    fun find(id: T): String

    @GET
    @Path("/exact")
    fun find(id: String): String
}

@Path("/")
private class ExactResource : ExactOrFilledIn<String> {
    override fun find(id: String): String = id
}

@Path("/anonymous")
private interface AnonymousFinder<T> {
    @GET
    @Path("/found")
    fun find(id: T): String
}

private class AnonymousFinders {
    fun <T> finder(
        finder: AnonymousFinder<T> =
            object : AnonymousFinder<T> {
                override fun find(id: T): String = "$id"
            },
    ): AnonymousFinder<T> = finder
}

@Path("/")
private class HiddenFinderResource : Finder<String> {
    @GET
    @Path("/own")
    fun own(): String = "own"

    override fun find(id: String): String = id
}

private interface ReadsFromParent {
    @GET
    @Path("/parent")
    fun read(): String
}

@Path("/")
private class ProducingResource : ReadsFromParent {
    @Produces("text/plain")
    override fun read(): String = "produced"
}

@Path("/")
private class EncodedResource : ReadsFromParent {
    @Encoded
    override fun read(): String = "encoded"
}

private interface ReadsFromSuperclass {
    @GET
    @Path("/from-superclass")
    fun read(): String
}

private interface ReadsFromInterface {
    @GET
    @Path("/from-interface")
    fun read(): String
}

private interface NarrowedFinder : Finder<String> {
    @GET
    @Path("/narrowed")
    override fun find(id: String): String
}

@Path("/")
private class NarrowedResource : NarrowedFinder {
    override fun find(id: String): String = id
}

@Path("/")
private class ConflictingResource :
    ReadsFromInterface,
    ReadsFromSuperclass {
    override fun read(): String = "read"
}

private abstract class ReadingBase : ReadsFromSuperclass

@Path("/")
private class SuperclassInterfaceResource :
    ReadingBase(),
    ReadsFromInterface {
    override fun read(): String = "read"
}

private interface GrandparentInterface {
    @GET
    @Path("/grandparent")
    fun read(): String
}

private interface ParentInterface : GrandparentInterface

@Path("/")
private class GrandInterfaceResource : ParentInterface {
    override fun read(): String = "grandchild"
}

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@HttpMethod("purge")
private annotation class Purge

@Path("/")
private class CustomVerbResource {
    @Purge
    @Path("/cache")
    fun purge(): String = "purged"
}

private class LocatedSubResource {
    @GET
    @Path("/leaf")
    fun leaf(): String = "leaf"
}
