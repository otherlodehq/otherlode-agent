package dev.otherlode.instrumentation.endpoints

import dev.otherlode.bootstrap.OtherlodeEndpoints
import dev.otherlode.export.EndpointTemplateKind
import dev.otherlode.instrumentation.BootstrapHolder
import dev.otherlode.registry.EndpointRegistry
import dev.otherlode.registry.HandlerRef
import net.bytebuddy.agent.ByteBuddyAgent
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.TestMethodOrder
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// install() has no uninstall, so this class must run before any other that installs a resolver; the class-level
// @Order and junit-platform.properties guarantee it. Resolvers here are Proxy instances, never compiled
// implementers, since Gradle loads every test-classpath class before BeforeEach installs the bootstrap holder.
@Order(Int.MIN_VALUE)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class OtherlodeEndpointsSeamTest {
    @Test
    fun `standardVerb keeps the eight standard methods and maps anything else to any verb`() {
        for (verb in listOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE")) {
            assertEquals(verb, OtherlodeEndpoints.standardVerb(verb))
        }
        for (other in listOf("get", "PROPFIND", "X-ONE", "", null)) {
            assertEquals("*", OtherlodeEndpoints.standardVerb(other), "$other")
        }
    }

    @BeforeEach
    fun installBootstrapHolder() {
        BootstrapHolder.install(ByteBuddyAgent.install())
    }

    @Test
    @Order(1)
    fun `lookup, hit, and attachHandler no-op when no resolver is installed`() {
        val module = uniqueModule("no-resolver")

        assertNull(OtherlodeEndpoints.lookup(module, "some-key"))
        OtherlodeEndpoints.hit(null)
        OtherlodeEndpoints.hit("an-entry-that-was-never-really-resolved")
        OtherlodeEndpoints.attachHandler(module, null, "com.example.Handler", "handle", "()V")
        OtherlodeEndpoints.attachHandler(module, "an-entry-that-was-never-really-resolved", "com.example.Handler", "handle", "()V")
        assertFalse(OtherlodeEndpoints.isDisabled(module))
    }

    @Test
    @Order(2)
    fun `register, recordDispatch, recordDispatchIfUnowned, declare buffer before install and replay in order, dropping past the cap`() {
        val registerModule = uniqueModule("cap-register")
        val dispatchModule = uniqueModule("cap-dispatch")
        val dispatchIfUnownedModule = uniqueModule("cap-dispatch-if-unowned")
        val declareModule = uniqueModule("cap-declare")
        val failureModule = uniqueModule("cap-failure")

        val declareObject = Any()
        OtherlodeEndpoints.declare(declareModule, declareObject)

        val firstRegisterReturn =
            OtherlodeEndpoints.register(registerModule, "key-0", "GET", "/cap-test/register/0", null, null, null, null)
        assertNull(firstRegisterReturn, "register must return null before a resolver is installed")
        for (i in 1 until 4088) {
            assertNull(
                OtherlodeEndpoints.register(
                    registerModule,
                    "key-$i",
                    "GET",
                    "/cap-test/register/$i",
                    null,
                    null,
                    null,
                    null,
                    kindOf(i == 4087),
                ),
            )
        }

        val firstDispatchReturn =
            OtherlodeEndpoints.recordDispatch(
                dispatchModule,
                "dispatch-key-0",
                "GET",
                "/cap-test/dispatch/0",
                null,
                null,
            )
        assertNull(firstDispatchReturn, "recordDispatch must return null before a resolver is installed")
        for (i in 1 until 5) {
            assertNull(
                OtherlodeEndpoints.recordDispatch(
                    dispatchModule,
                    "dispatch-key-$i",
                    "GET",
                    "/cap-test/dispatch/$i",
                    null,
                    null,
                    kindOf(i == 4),
                ),
            )
        }

        val firstDispatchIfUnownedReturn =
            OtherlodeEndpoints.recordDispatchIfUnowned(
                dispatchIfUnownedModule,
                "unowned-key-0",
                "GET",
                "/cap-test/unowned/0",
                null,
                null,
                OtherlodeEndpoints.TEMPLATE_SERVLET_PATTERN,
            )
        assertNull(firstDispatchIfUnownedReturn, "recordDispatchIfUnowned must return null before a resolver is installed")

        OtherlodeEndpoints.moduleFailed(failureModule, OtherlodeEndpoints.KIND_TRANSFORM_FAILED, RuntimeException("linkage boom"))

        // 1 declare + 4088 register + 5 dispatch + 1 dispatchIfUnowned + 1 failure records exactly fill
        // the 4096-record cap.
        for (i in 4088 until 4108) {
            assertNull(
                OtherlodeEndpoints.register(registerModule, "overflow-key-$i", "GET", "/cap-test/register/$i", null, null, null, null),
            )
        }
        val declareOverflowModule = uniqueModule("cap-declare-overflow")
        OtherlodeEndpoints.declare(declareOverflowModule, Any())
        val lateFailureModule = uniqueModule("cap-failure-late")
        OtherlodeEndpoints.moduleDisabled(lateFailureModule, OtherlodeEndpoints.KIND_HOOK_UNMATCHED, "late reason")

        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)

        assertEquals(4088, resolver.registerCalls.size, "only the first 4088 register records should have survived the cap")
        assertEquals("/cap-test/register/0", resolver.registerCalls.first().verbatimTemplate)
        assertEquals("/cap-test/register/4087", resolver.registerCalls.last().verbatimTemplate)
        assertTrue(resolver.registerCalls.none { it.verbatimTemplate == "/cap-test/register/4088" }, "overflow records must not replay")

        assertEquals(
            listOf("/cap-test/register/4087"),
            resolver.registerCalls
                .filter {
                    it.templateKind == OtherlodeEndpoints.TEMPLATE_REGEX
                }.map { it.verbatimTemplate },
        )
        assertEquals(5, resolver.dispatchCalls.size)
        assertEquals(
            listOf("/cap-test/dispatch/4"),
            resolver.dispatchCalls
                .filter {
                    it.templateKind == OtherlodeEndpoints.TEMPLATE_REGEX
                }.map { it.verbatimTemplate },
        )
        assertEquals(
            OtherlodeEndpoints.TEMPLATE_SERVLET_PATTERN,
            resolver.dispatchIfUnownedCalls.single().templateKind,
            "a template kind buffered before install survives replay",
        )
        assertEquals(1, resolver.dispatchIfUnownedCalls.size)
        assertEquals("/cap-test/unowned/0", resolver.dispatchIfUnownedCalls.single().verbatimTemplate)
        assertEquals(6, resolver.hitCalls.size, "each replayed dispatch and dispatchIfUnowned must be followed by exactly one hit")

        assertEquals(1, resolver.declareCalls.size, "only the declare record buffered before the cap filled should survive")
        val declareCall = resolver.declareCalls.single()
        assertEquals(declareModule, declareCall.module)
        assertSame(declareObject, declareCall.frameworkObject)

        assertEquals(
            4,
            resolver.disableCalls.size,
            "a disable recorded with the buffer full still replays, and each module that lost a record is disabled",
        )
        assertEquals(
            setOf(registerModule, declareOverflowModule),
            resolver.disableCalls
                .filter { it.reason.contains("replay buffer overflow") }
                .map { it.module }
                .toSet(),
        )
        val lateDisableCall = resolver.disableCalls.last()
        assertEquals(lateFailureModule, lateDisableCall.module)
        assertEquals(OtherlodeEndpoints.KIND_HOOK_UNMATCHED, lateDisableCall.kind)
        assertEquals("late reason", lateDisableCall.reason)
        assertTrue(OtherlodeEndpoints.isDisabled(lateFailureModule))
        val disableCall = resolver.disableCalls.first()
        assertEquals(failureModule, disableCall.module)
        assertEquals("java.lang.RuntimeException", disableCall.reason)
        assertEquals(
            OtherlodeEndpoints.KIND_TRANSFORM_FAILED,
            disableCall.kind,
            "a disable buffered before install keeps its kind through replay",
        )
        assertTrue(OtherlodeEndpoints.isDisabled(failureModule))
    }

    @Test
    @Order(7)
    fun `a module that loses a record to a full replay buffer is reported disabled with the overflow reason`() {
        resetSeam()
        val module = uniqueModule("overflow")
        for (i in 0..4096) {
            OtherlodeEndpoints.register(module, "key-$i", "GET", "/overflow/$i", null, null, null, null)
        }
        assertTrue(OtherlodeEndpoints.isDisabled(module))

        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)

        assertEquals(4096, resolver.registerCalls.size)
        val disable = resolver.disableCalls.single()
        assertEquals(module, disable.module)
        assertTrue(disable.reason.contains("replay buffer overflow"), disable.reason)
    }

    private fun resetSeam() {
        val seam = Class.forName("dev.otherlode.bootstrap.OtherlodeEndpoints", false, null)

        fun field(name: String) = seam.getDeclaredField(name).also { it.isAccessible = true }
        (field("BUFFER").get(null) as MutableCollection<*>).clear()
        (field("DISABLED_MODULES").get(null) as MutableCollection<*>).clear()
        (field("FAILURE_LOGGED").get(null) as MutableCollection<*>).clear()
        field("anyDisabled").setBoolean(null, false)
        field("bufferOverflowLogged").setBoolean(null, false)
        field("resolver").set(null, null)
        field("ready").set(null, null)
    }

    @Test
    @Order(3)
    fun `moduleFailed disables one module while another keeps working`() {
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)
        val brokenModule = uniqueModule("broken")
        val healthyModule = uniqueModule("healthy")

        OtherlodeEndpoints.moduleFailed(brokenModule, RuntimeException("unexpected framework version"))

        assertTrue(OtherlodeEndpoints.isDisabled(brokenModule))
        assertFalse(OtherlodeEndpoints.isDisabled(healthyModule))

        assertNull(OtherlodeEndpoints.lookup(brokenModule, "key"))
        assertNull(OtherlodeEndpoints.register(brokenModule, "key", "GET", "/dead", null, null, null, null))
        assertNull(OtherlodeEndpoints.recordDispatch(brokenModule, "key2", "GET", "/dead2", null, null))
        OtherlodeEndpoints.attachHandler(brokenModule, "some-entry", "com.example.Handler", "handle", "()V")
        OtherlodeEndpoints.declare(brokenModule, Any())
        assertTrue(resolver.registerCalls.none { it.framework == brokenModule })
        assertTrue(resolver.attachCalls.isEmpty())
        assertTrue(resolver.declareCalls.none { it.module == brokenModule })

        val entry = OtherlodeEndpoints.register(healthyModule, "key3", "GET", "/alive", null, null, null, null)
        assertNotNull(entry)
        OtherlodeEndpoints.hit(entry)
        assertTrue(resolver.hitCalls.contains(entry))

        val declareObject = Any()
        OtherlodeEndpoints.declare(healthyModule, declareObject)
        val declareCall = resolver.declareCalls.single { it.module == healthyModule }
        assertSame(declareObject, declareCall.frameworkObject)
    }

    @Test
    @Order(4)
    fun `a resolver that throws from lookup or hit does not propagate`() {
        val module = uniqueModule("throwing")
        OtherlodeEndpoints.install(alwaysThrowingResolver() as OtherlodeEndpoints.Resolver)

        assertNull(OtherlodeEndpoints.lookup(module, "key"))
        assertNull(OtherlodeEndpoints.lookup(module, "key"))

        OtherlodeEndpoints.hit("some-entry")
        OtherlodeEndpoints.hit("some-entry")

        OtherlodeEndpoints.declare(module, Any())
        OtherlodeEndpoints.declare(module, Any())

        assertFalse(OtherlodeEndpoints.isDisabled(module))
    }

    @Test
    @Order(5)
    fun `install twice with different resolvers uses the latest`() {
        val module = uniqueModule("swap")
        val first = RecordingResolver()
        val second = RecordingResolver()

        OtherlodeEndpoints.install(first.asResolver() as OtherlodeEndpoints.Resolver)
        OtherlodeEndpoints.install(second.asResolver() as OtherlodeEndpoints.Resolver)
        val entry = OtherlodeEndpoints.register(module, "key", "GET", "/swap", null, null, null, null)

        assertTrue(first.registerCalls.isEmpty())
        assertEquals(1, second.registerCalls.size)
        assertNotNull(entry)
    }

    @Test
    @Order(6)
    fun `wired to a real EndpointRegistry, register, lookup and hit show up in computeDeltas`() {
        val module = uniqueModule("real-registry")
        val registry = EndpointRegistry()
        OtherlodeEndpoints.install(endpointRegistryResolver(registry) as OtherlodeEndpoints.Resolver)
        val key = Any()

        val entry = OtherlodeEndpoints.register(module, key, "GET", "/checkout", null, "com.example.Checkout", "handle", "()V")
        assertNotNull(entry)
        assertSame(entry, OtherlodeEndpoints.lookup(module, key))

        OtherlodeEndpoints.hit(entry)

        val delta =
            registry
                .computeDeltas(maxPerBatch = 10)
                .single()
                .deltas
                .single()
        assertEquals(1L, delta.hitsTotal)
    }

    @Test
    @Order(6)
    fun `a regex register through the seam is kept apart from a path endpoint of the same text`() {
        val module = uniqueModule("regex-registry")
        val registry = EndpointRegistry()
        OtherlodeEndpoints.install(endpointRegistryResolver(registry) as OtherlodeEndpoints.Resolver)

        OtherlodeEndpoints.register(module, "path-key", "GET", "/users/{2,3}", null, null, null, null)
        val regexEntry =
            OtherlodeEndpoints.register(
                module,
                "regex-key",
                "GET",
                "/users//{2,3}/",
                null,
                null,
                null,
                null,
                OtherlodeEndpoints.TEMPLATE_REGEX,
            )
        val dispatched =
            OtherlodeEndpoints.recordDispatch(
                module,
                "regex-dispatch-key",
                "GET",
                "/users//{2,3}/",
                null,
                null,
                OtherlodeEndpoints.TEMPLATE_REGEX,
            )

        assertSame(regexEntry, dispatched)
        assertEquals(2, registry.endpoints().size)
        val regex = registry.endpoints().single { it.templateKind == EndpointTemplateKind.REGEX }
        assertEquals("/users//{2,3}/", regex.routeTemplate)
        assertEquals("/users//{2,3}/", regex.verbatimTemplate)
    }

    @Test
    @Order(6)
    fun `a servlet pattern through the seam is kept apart from a path and a regex endpoint of the same text`() {
        val module = uniqueModule("servlet-pattern-registry")
        val registry = EndpointRegistry()
        OtherlodeEndpoints.install(endpointRegistryResolver(registry) as OtherlodeEndpoints.Resolver)
        val servlet = OtherlodeEndpoints.TEMPLATE_SERVLET_PATTERN

        OtherlodeEndpoints.register(module, "path-key", "GET", "/", null, null, null, null)
        OtherlodeEndpoints.register(module, "regex-key", "GET", "/", null, null, null, null, OtherlodeEndpoints.TEMPLATE_REGEX)
        val registered = OtherlodeEndpoints.register(module, "servlet-key", "GET", "*.do", "/ctx", null, null, null, servlet)
        val dispatched = OtherlodeEndpoints.recordDispatch(module, "servlet-dispatch-key", "GET", "*.do", "/ctx", null, servlet)
        val unowned = OtherlodeEndpoints.recordDispatchIfUnowned(module, "servlet-unowned-key", "GET", "/", null, null, servlet)

        assertSame(registered, dispatched)
        assertEquals(4, registry.endpoints().size)
        assertEquals("*.do", registry.endpoints().single { it.verbatimTemplate == "*.do" }.routeTemplate)
        assertEquals(
            EndpointTemplateKind.SERVLET_PATTERN,
            (unowned as EndpointRegistry.EndpointEntry).templateKind,
        )
    }

    @Test
    @Order(7)
    fun `declare delegates straight to the resolver once one is installed, with no buffering`() {
        val module = uniqueModule("declare-delegate")
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)
        val frameworkObject = Any()

        OtherlodeEndpoints.declare(module, frameworkObject)

        val declareCall = resolver.declareCalls.single()
        assertEquals(module, declareCall.module)
        assertSame(frameworkObject, declareCall.frameworkObject)
    }

    @Test
    @Order(8)
    fun `recordDispatchIfUnowned delegates directly once installed, and short-circuits for a disabled module`() {
        val module = uniqueModule("dispatch-if-unowned-delegate")
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)

        val entry = OtherlodeEndpoints.recordDispatchIfUnowned(module, "key", "GET", "/bridge/test", null, null)

        assertNotNull(entry)
        assertEquals(1, resolver.dispatchIfUnownedCalls.size)

        OtherlodeEndpoints.moduleFailed(module, RuntimeException("linkage boom"))
        val afterDisabled = OtherlodeEndpoints.recordDispatchIfUnowned(module, "key2", "GET", "/bridge/test2", null, null)

        assertNull(afterDisabled)
        assertEquals(1, resolver.dispatchIfUnownedCalls.size, "a disabled module must never reach the resolver")
    }

    @Test
    @Order(9)
    fun `wired to a real EndpointRegistry, recordDispatchIfUnowned refuses an identity another framework already owns`() {
        val registry = EndpointRegistry()
        OtherlodeEndpoints.install(endpointRegistryResolver(registry) as OtherlodeEndpoints.Resolver)
        val ownerModule = uniqueModule("owner")
        val bridgeModule = uniqueModule("bridge")

        val ownedEntry = OtherlodeEndpoints.register(ownerModule, Any(), "GET", "/bridge-owned", null, null, null, null)
        assertNotNull(ownedEntry)

        val bridgeResult = OtherlodeEndpoints.recordDispatchIfUnowned(bridgeModule, Any(), "GET", "/bridge-owned", null, null)

        assertNull(bridgeResult)
        val endpoint = registry.endpoints().single()
        assertEquals(ownerModule, endpoint.framework)
    }

    @Test
    @Order(10)
    fun `a throw from advice disables the module as ADVICE_FAILED`() {
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)
        val module = uniqueModule("advice-failed")

        OtherlodeEndpoints.moduleFailed(module, IllegalStateException("advice threw"))

        assertEquals(OtherlodeEndpoints.KIND_ADVICE_FAILED, resolver.disableCalls.single().kind)
    }

    @Test
    @Order(11)
    fun `a LinkageError disables the module as LINKAGE_ERROR whichever site caught it`() {
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)
        val fromAdvice = uniqueModule("linkage-advice")
        val fromTransform = uniqueModule("linkage-transform")
        val fromWalk = uniqueModule("linkage-walk")

        OtherlodeEndpoints.moduleFailed(fromAdvice, NoSuchMethodError("framework renamed it"))
        OtherlodeEndpoints.moduleFailed(fromTransform, OtherlodeEndpoints.KIND_TRANSFORM_FAILED, NoClassDefFoundError("gone"))
        OtherlodeEndpoints.moduleFailed(fromWalk, OtherlodeEndpoints.KIND_ROUTE_WALK_FAILED, NoSuchFieldError("gone"))

        assertEquals(
            listOf(OtherlodeEndpoints.KIND_LINKAGE_ERROR, OtherlodeEndpoints.KIND_LINKAGE_ERROR, OtherlodeEndpoints.KIND_LINKAGE_ERROR),
            resolver.disableCalls.map { it.kind },
        )
    }

    @Test
    @Order(12)
    fun `a site names the kind of any other throw, and a disable with no throwable carries its own reason`() {
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)
        val transform = uniqueModule("site-transform")
        val walk = uniqueModule("site-walk")
        val unmatched = uniqueModule("site-unmatched")

        OtherlodeEndpoints.moduleFailed(transform, OtherlodeEndpoints.KIND_TRANSFORM_FAILED, IllegalStateException("t"))
        OtherlodeEndpoints.moduleFailed(walk, OtherlodeEndpoints.KIND_ROUTE_WALK_FAILED, IllegalStateException("w"))
        OtherlodeEndpoints.moduleDisabled(unmatched, OtherlodeEndpoints.KIND_HOOK_UNMATCHED, "invoke(String) on com.example.Router")

        assertEquals(
            listOf(
                OtherlodeEndpoints.KIND_TRANSFORM_FAILED,
                OtherlodeEndpoints.KIND_ROUTE_WALK_FAILED,
                OtherlodeEndpoints.KIND_HOOK_UNMATCHED,
            ),
            resolver.disableCalls.map { it.kind },
        )
        assertEquals("invoke(String) on com.example.Router", resolver.disableCalls.last().reason)
        assertTrue(OtherlodeEndpoints.isDisabled(unmatched))
    }

    @Test
    @Order(13)
    fun `only the first disable of a module counts, kind included`() {
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)
        val module = uniqueModule("first-wins")

        OtherlodeEndpoints.moduleFailed(module, OtherlodeEndpoints.KIND_ROUTE_WALK_FAILED, IllegalStateException("first"))
        OtherlodeEndpoints.moduleFailed(module, NoSuchMethodError("second"))
        OtherlodeEndpoints.moduleDisabled(module, OtherlodeEndpoints.KIND_HOOK_UNMATCHED, "third")

        val call = resolver.disableCalls.single()
        assertEquals(OtherlodeEndpoints.KIND_ROUTE_WALK_FAILED, call.kind)
        assertEquals("java.lang.IllegalStateException", call.reason)
    }

    @Test
    @Order(13)
    fun `a module failure names the exception class in its reason and its log line, and a linkage error keeps its message`() {
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)
        val generalModule = uniqueModule("reason-general")
        val linkageModule = uniqueModule("reason-linkage")
        val logged = mutableListOf<String>()
        val handler =
            object : java.util.logging.Handler() {
                override fun publish(record: java.util.logging.LogRecord) {
                    logged += record.message.orEmpty()
                }

                override fun flush() {}

                override fun close() {}
            }
        val logger =
            java.util.logging.Logger
                .getLogger(OtherlodeEndpoints::class.java.name)
        logger.addHandler(handler)
        try {
            OtherlodeEndpoints.moduleFailed(generalModule, IllegalStateException("marker-7f3a header value"))
            OtherlodeEndpoints.moduleFailed(linkageModule, NoClassDefFoundError("marker-7f3a"))
        } finally {
            logger.removeHandler(handler)
        }

        assertEquals("java.lang.IllegalStateException", resolver.disableCalls.single { it.module == generalModule }.reason)
        assertEquals("java.lang.NoClassDefFoundError: marker-7f3a", resolver.disableCalls.single { it.module == linkageModule }.reason)
        assertTrue(logged.any { generalModule in it && it.endsWith("java.lang.IllegalStateException") }, "logged: $logged")
        assertTrue(logged.any { linkageModule in it && it.endsWith("java.lang.NoClassDefFoundError: marker-7f3a") }, "logged: $logged")
        assertTrue(logged.none { generalModule in it && "marker-7f3a" in it }, "logged: $logged")
    }

    @Test
    @Order(14)
    fun `the consumer a resource route gets marks the exchange and records a dispatch only when a resource arrives`() {
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)
        val module = uniqueModule("resource-emitted")
        val exchange = Any()
        val consumer = OtherlodeEndpoints.resourceEmitted(module, exchange, null, null, "resource-key", "GET", "/assets/*")

        assertTrue(resolver.dispatchCalls.isEmpty(), "building the consumer records nothing")
        assertFalse(OtherlodeEndpoints.takeResourceServed(exchange))

        consumer.accept(Any())

        val dispatch = resolver.dispatchCalls.single()
        assertEquals("resource-key", dispatch.key)
        assertEquals("/assets/*", dispatch.verbatimTemplate)
        assertEquals(1, resolver.hitCalls.size)
        assertTrue(OtherlodeEndpoints.takeResourceServed(exchange))
        assertFalse(OtherlodeEndpoints.takeResourceServed(exchange), "the mark is cleared once taken")
    }

    @Test
    @Order(15)
    fun `the consumer hits the endpoint it was given and a null key only marks`() {
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)
        val module = uniqueModule("resource-emitted-entry")
        val counted = Any()
        val refused = Any()
        val entry = "an-entry"

        OtherlodeEndpoints.resourceEmitted(module, counted, null, entry, "resource-key", "GET", null).accept(Any())
        assertTrue(OtherlodeEndpoints.takeResourceServed(counted))
        OtherlodeEndpoints.resourceEmitted(module, refused, null, null, null, null, null).accept(Any())
        assertTrue(OtherlodeEndpoints.takeResourceServed(refused), "a request that is no call is still marked")

        assertTrue(resolver.dispatchCalls.isEmpty(), "a given entry is never recorded again")
        assertEquals(listOf<Any>(entry), resolver.hitCalls, "a request that is no call is never hit")
    }

    @Test
    @Order(16)
    fun `the consumer never throws when the resolver does`() {
        val module = uniqueModule("resource-emitted-throws")
        val exchange = Any()
        OtherlodeEndpoints.install(
            resolverProxy { _, _ -> throw IllegalStateException("resolver boom") } as OtherlodeEndpoints.Resolver,
        )

        OtherlodeEndpoints.resourceEmitted(module, exchange, null, null, "resource-key", "GET", "/x").accept(Any())

        assertTrue(OtherlodeEndpoints.takeResourceServed(exchange))
    }

    @Test
    @Order(17)
    fun `a registration scope is visible on its own thread until it is exited and nests`() {
        val outer = Any()
        val inner = Any()

        assertNull(OtherlodeEndpoints.registrationScope())
        OtherlodeEndpoints.enterRegistrationScope(outer, "/items/{id}", "/items/")
        OtherlodeEndpoints.enterRegistrationScope(inner, "/inner/{id}", "/inner/")

        val innermost = OtherlodeEndpoints.registrationScope()!!
        assertSame(inner, innermost.owner)
        assertEquals("/inner/{id}", innermost.itemPath)
        assertEquals("/inner/", innermost.collectionPath)
        var seenElsewhere: OtherlodeEndpoints.RegistrationScope? = innermost
        Thread { seenElsewhere = OtherlodeEndpoints.registrationScope() }.also { it.start() }.join()
        assertNull(seenElsewhere, "a scope belongs to the thread that entered it")

        OtherlodeEndpoints.exitRegistrationScope()
        assertSame(outer, OtherlodeEndpoints.registrationScope()!!.owner)
        OtherlodeEndpoints.exitRegistrationScope()
        assertNull(OtherlodeEndpoints.registrationScope())
    }

    @Test
    @Order(18)
    fun `exiting a registration scope with none open does nothing`() {
        OtherlodeEndpoints.exitRegistrationScope()

        assertNull(OtherlodeEndpoints.registrationScope())
    }

    @Test
    @Order(19)
    fun `a dispatch counts the last match of the look that found its handler, and nothing else`() {
        val hits = recordedHits()
        val dispatch = OtherlodeEndpoints.enterDispatch(null, false)
        OtherlodeEndpoints.routeMatched("before the look")
        OtherlodeEndpoints.choosingHandler()
        OtherlodeEndpoints.handlerChosen(true)
        OtherlodeEndpoints.exitDispatch(dispatch, false)
        assertEquals(emptyList<Any>(), hits, "a match from before the look")

        val second = OtherlodeEndpoints.enterDispatch(null, false)
        OtherlodeEndpoints.choosingHandler()
        OtherlodeEndpoints.routeMatched("of a look that found nothing")
        OtherlodeEndpoints.handlerChosen(false)
        OtherlodeEndpoints.choosingHandler()
        OtherlodeEndpoints.routeMatched("first")
        OtherlodeEndpoints.routeMatched("last")
        OtherlodeEndpoints.handlerChosen(true)
        OtherlodeEndpoints.routeMatched("while the handler runs")
        OtherlodeEndpoints.exitDispatch(second, false)
        assertEquals(listOf<Any>("last"), hits)
    }

    @Test
    @Order(20)
    fun `a dispatch whose look found nothing or threw counts nothing`() {
        val hits = recordedHits()
        for (threw in listOf(false, true)) {
            val dispatch = OtherlodeEndpoints.enterDispatch(null, false)
            OtherlodeEndpoints.choosingHandler()
            OtherlodeEndpoints.routeMatched("matched")
            if (!threw) OtherlodeEndpoints.handlerChosen(false)
            OtherlodeEndpoints.exitDispatch(dispatch, false)
        }
        assertEquals(emptyList<Any>(), hits)
    }

    @Test
    @Order(21)
    fun `a resumed dispatch leaves out only what a suspended one counted`() {
        val hits = recordedHits()

        fun dispatch(
            request: Any,
            resumed: Boolean,
            suspended: Boolean,
        ) {
            val dispatch = OtherlodeEndpoints.enterDispatch(request, resumed)
            OtherlodeEndpoints.hitInDispatch("route")
            OtherlodeEndpoints.exitDispatch(dispatch, suspended)
        }
        val finished = Any()
        dispatch(finished, resumed = false, suspended = false)
        dispatch(finished, resumed = true, suspended = false)
        assertEquals(2, hits.size, "the first dispatch was not suspended")

        val suspended = Any()
        dispatch(suspended, resumed = false, suspended = true)
        dispatch(suspended, resumed = true, suspended = false)
        assertEquals(3, hits.size)
    }

    @Test
    @Order(22)
    fun `an exchange counts once per dispatch, and a new dispatch forgets the earlier match`() {
        val hits = recordedHits()
        val exchange = HashMap<String, Any>()
        OtherlodeEndpoints.exchangeDispatched(exchange, false)
        OtherlodeEndpoints.exchangeMatched(exchange, "first")
        OtherlodeEndpoints.exchangeDispatched(exchange, false)
        OtherlodeEndpoints.exchangeHandled(exchange)
        assertEquals(emptyList<Any>(), hits, "a match of the earlier dispatch")

        OtherlodeEndpoints.exchangeDispatched(exchange, false)
        OtherlodeEndpoints.exchangeMatched(exchange, "second")
        repeat(2) { OtherlodeEndpoints.exchangeHandled(exchange) }
        assertEquals(listOf<Any>("second"), hits)
    }

    @Test
    @Order(22)
    fun `an exchange whose attributes can't be written still counts`() {
        val hits = recordedHits()
        val exchange = Collections.unmodifiableMap(HashMap<String, Any>())
        OtherlodeEndpoints.exchangeDispatched(exchange, false)
        OtherlodeEndpoints.exchangeMatched(exchange, "only")
        OtherlodeEndpoints.exchangeHandled(exchange)
        assertEquals(listOf<Any>("only"), hits)
    }

    @Test
    @Order(23)
    fun `a collected exchange leaves the table`() {
        val table = OtherlodeEndpoints::class.java.getDeclaredField("EXCHANGES").also { it.isAccessible = true }.get(null)
        val values = table.javaClass.getDeclaredField("values").also { it.isAccessible = true }.get(table) as Map<*, *>
        repeat(1000) { OtherlodeEndpoints.exchangeDispatched(HashMap(), false) }
        val deadline = System.nanoTime() + 10_000_000_000
        while (values.size > 10 && System.nanoTime() < deadline) {
            System.gc()
            Thread.sleep(10)
            OtherlodeEndpoints.exchangeDispatched(HashMap(), false)
        }
        assertTrue(values.size <= 10, "${values.size} entries left")
    }

    private fun recordedHits(): List<Any> {
        val resolver = RecordingResolver()
        OtherlodeEndpoints.install(resolver.asResolver() as OtherlodeEndpoints.Resolver)
        return resolver.hitCalls
    }

    private companion object {
        val MODULE_SEQUENCE = AtomicLong()

        fun uniqueModule(prefix: String): String = "$prefix-${MODULE_SEQUENCE.incrementAndGet()}"
    }
}

private fun resolverProxy(dispatch: (methodName: String, args: Array<out Any?>) -> Any?): Any {
    val resolverInterface = Class.forName("dev.otherlode.bootstrap.OtherlodeEndpoints\$Resolver", false, null)
    val loader = Thread.currentThread().contextClassLoader
    val proxy =
        Proxy.newProxyInstance(loader, arrayOf(resolverInterface)) { _, method, args ->
            dispatch(method.name, args ?: emptyArray())
        }
    return proxy
}

private class RecordingResolver {
    data class RegisterCall(
        val key: Any,
        val framework: String,
        val verbatimTemplate: String,
        val templateKind: Int,
    )

    data class DispatchCall(
        val key: Any,
        val framework: String,
        val verbatimTemplate: String,
        val templateKind: Int,
    )

    data class DispatchIfUnownedCall(
        val key: Any,
        val framework: String,
        val verbatimTemplate: String,
        val templateKind: Int,
    )

    data class DisableCall(
        val module: String,
        val kind: Int,
        val reason: String,
    )

    data class DeclareCall(
        val module: String,
        val frameworkObject: Any,
    )

    val registerCalls = mutableListOf<RegisterCall>()
    val dispatchCalls = mutableListOf<DispatchCall>()
    val dispatchIfUnownedCalls = mutableListOf<DispatchIfUnownedCall>()
    val hitCalls = mutableListOf<Any>()
    val attachCalls = mutableListOf<Any>()
    val disableCalls = mutableListOf<DisableCall>()
    val declareCalls = mutableListOf<DeclareCall>()

    private var nextEntryId = 0

    fun asResolver(): Any =
        resolverProxy { name, args ->
            when (name) {
                "lookup" -> {
                    null
                }

                "register" -> {
                    registerCalls += RegisterCall(args[0]!!, args[1] as String, args[3] as String, args[8] as Int)
                    "entry-${nextEntryId++}"
                }

                "recordDispatch" -> {
                    dispatchCalls += DispatchCall(args[0]!!, args[1] as String, args[3] as String, args[6] as Int)
                    "entry-${nextEntryId++}"
                }

                "recordDispatchIfUnowned" -> {
                    dispatchIfUnownedCalls += DispatchIfUnownedCall(args[0]!!, args[1] as String, args[3] as String, args[6] as Int)
                    "entry-${nextEntryId++}"
                }

                "hit" -> {
                    hitCalls += args[0]!!
                    null
                }

                "attachHandler" -> {
                    attachCalls += args[0]!!
                    null
                }

                "disableModule" -> {
                    disableCalls += DisableCall(args[0] as String, args[1] as Int, args[2] as String)
                    null
                }

                "declare" -> {
                    declareCalls += DeclareCall(args[0] as String, args[1]!!)
                    null
                }

                "toString" -> {
                    "RecordingResolver"
                }

                "hashCode" -> {
                    System.identityHashCode(this)
                }

                "equals" -> {
                    args.getOrNull(0) === this
                }

                else -> {
                    null
                }
            }
        }
}

private fun alwaysThrowingResolver(): Any =
    resolverProxy { name, _ ->
        when (name) {
            "toString" -> "AlwaysThrowingResolver"
            "hashCode" -> System.identityHashCode(Unit)
            "equals" -> false
            else -> throw RuntimeException("boom: $name")
        }
    }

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
                    templateKind = EndpointTemplateKind.entries[args[8] as Int],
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
                    templateKind = EndpointTemplateKind.entries[args[6] as Int],
                )
            }

            "recordDispatchIfUnowned" -> {
                registry.recordDispatchIfUnowned(
                    key = args[0]!!,
                    framework = args[1] as String,
                    verb = args[2] as String?,
                    verbatimTemplate = args[3] as String,
                    contextPath = args[4] as String?,
                    handlerClass = args[5] as String?,
                    templateKind = EndpointTemplateKind.entries[args[6] as Int],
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
                registry.recordDisabledModule(args[0] as String, args[2] as String, disabledKindOf(args[1] as Int))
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

private fun kindOf(regex: Boolean): Int = if (regex) OtherlodeEndpoints.TEMPLATE_REGEX else OtherlodeEndpoints.TEMPLATE_PATH
