package dev.otherlode

import com.sun.net.httpserver.HttpServer
import dev.otherlode.bootstrap.OtherlodeVerifierMessages
import dev.otherlode.config.AgentConfig
import dev.otherlode.dependencies.ListedDependency
import dev.otherlode.export.ClassListing
import dev.otherlode.export.DependencyDiscoverySource
import dev.otherlode.export.DependencyIdentity
import dev.otherlode.export.DependencyIdentitySource
import dev.otherlode.export.DisabledEndpointModuleKind
import dev.otherlode.export.IncludeRules
import dev.otherlode.export.ProbeManifest
import dev.otherlode.export.ProtoPayloadCodec
import dev.otherlode.export.StaticBaseline
import dev.otherlode.instrumentation.endpoints.CurrentClassFileTransformer
import dev.otherlode.instrumentation.endpoints.EndpointInstrumentation
import dev.otherlode.instrumentation.endpoints.EndpointModules
import dev.otherlode.instrumentation.endpoints.api.AdviceBinder
import dev.otherlode.instrumentation.endpoints.api.EndpointModule
import dev.otherlode.registry.DependencyOrigin
import dev.otherlode.registry.DependencyRegistry
import net.bytebuddy.agent.ByteBuddyAgent
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.dynamic.DynamicType
import net.bytebuddy.matcher.ElementMatcher
import net.bytebuddy.matcher.ElementMatchers
import org.junit.jupiter.api.io.TempDir
import java.lang.instrument.Instrumentation
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentTest {
    @Test
    fun `a test run's shutdown flushes, then waits for a scan that ends`() {
        val events = mutableListOf<String>()
        val flushed = CountDownLatch(1)
        val scan =
            Thread {
                flushed.await()
                synchronized(events) { events += "scan ended" }
            }.apply { start() }

        Agent.shutdown(testRun = true, scanWorker = scan, scanWait = Duration.ofSeconds(10)) {
            synchronized(events) { events += "flushed" }
            flushed.countDown()
        }

        assertEquals(listOf("flushed", "scan ended"), synchronized(events) { events.toList() })
    }

    @Test
    fun `a production run's shutdown flushes early, waits for the application's hooks, then flushes finally`() {
        val events = mutableListOf<String>()

        Agent.shutdown(
            testRun = false,
            scanWorker = null,
            scanWait = Duration.ofSeconds(1),
            flushEarly = { events += "early flush" },
            awaitApplicationHooks = { events += "wait" },
        ) { events += "final flush" }

        assertEquals(listOf("early flush", "wait", "final flush"), events)
    }

    @Test
    fun `the wait for application hooks ends at the cap on a hook that never finishes, and the final flush still runs`() {
        val never = CountDownLatch(1)
        val stuck =
            Thread { never.await() }.apply {
                isDaemon = true
                start()
            }
        val watch = ShutdownHookWatch { arrayOf(stuck) }
        val events = mutableListOf<String>()

        val started = System.nanoTime()
        Agent.shutdown(
            testRun = false,
            scanWorker = null,
            scanWait = Duration.ofSeconds(1),
            flushEarly = { events += "early flush" },
            awaitApplicationHooks = { Agent.awaitApplicationHooks(watch, Duration.ofMillis(300)) },
        ) { events += "final flush" }
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000
        never.countDown()

        assertEquals(listOf("early flush", "final flush"), events)
        assertTrue(elapsedMillis in 250..5_000, "the wait ended at the cap, took ${elapsedMillis}ms")
    }

    @Test
    fun `the agent's own hook is not joined by its wait`() {
        val result = CompletableFuture<Boolean>()
        lateinit var self: Thread
        self =
            Thread {
                Agent.awaitApplicationHooks(ShutdownHookWatch { arrayOf(self) }, Duration.ofSeconds(30))
                result.complete(true)
            }.apply { isDaemon = true }
        self.start()

        assertTrue(result.get(5, java.util.concurrent.TimeUnit.SECONDS))
    }

    @Test
    fun `a test run's shutdown neither flushes early nor waits for hooks`() {
        val events = mutableListOf<String>()

        Agent.shutdown(
            testRun = true,
            scanWorker = null,
            scanWait = Duration.ofSeconds(1),
            flushEarly = { events += "early flush" },
            awaitApplicationHooks = { events += "wait" },
        ) { events += "final flush" }

        assertEquals(listOf("final flush"), events)
    }

    @Test
    fun `the hook thread's interrupt flag is cleared before the final flush`() {
        var interruptedAtFlush: Boolean? = null

        Agent.shutdown(
            testRun = false,
            scanWorker = null,
            scanWait = Duration.ofSeconds(1),
            awaitApplicationHooks = { Thread.currentThread().interrupt() },
        ) { interruptedAtFlush = Thread.currentThread().isInterrupted }

        assertEquals(false, interruptedAtFlush)
    }

    @Test
    fun `the agent logs to standard error from the start of the shutdown hook, before the early flush`() {
        var onAtEarlyFlush = false

        Agent.shutdown(
            testRun = false,
            scanWorker = null,
            scanWait = Duration.ofSeconds(1),
            flushEarly = { onAtEarlyFlush = StandardErrorLogging.on },
        ) {}

        assertEquals(true, onAtEarlyFlush)
    }

    @Test
    fun `a test run logs to standard error from the start of the shutdown hook too`() {
        var onAtFlush = false

        Agent.shutdown(testRun = true, scanWorker = null, scanWait = Duration.ofSeconds(1)) { onAtFlush = StandardErrorLogging.on }

        assertEquals(true, onAtFlush)
    }

    @AfterTest
    fun leaveLoggingAsFound() {
        StandardErrorLogging.on = false
    }

    @Test
    fun `a failing early flush or hook wait never stops the final flush`() {
        val events = mutableListOf<String>()

        Agent.shutdown(
            testRun = false,
            scanWorker = null,
            scanWait = Duration.ofSeconds(1),
            flushEarly = { throw IllegalStateException("early") },
            awaitApplicationHooks = { throw IllegalStateException("wait") },
        ) { events += "final flush" }

        assertEquals(listOf("final flush"), events)
    }

    @Test
    fun `a test run's shutdown gives up on a scan that does not end, and a production run never waits`() {
        val stuck = CompletableFuture<Unit>()
        val blocked =
            Thread { stuck.join() }.apply {
                isDaemon = true
                start()
            }
        var flushes = 0
        try {
            val started = System.nanoTime()
            Agent.shutdown(testRun = true, scanWorker = blocked, scanWait = Duration.ofMillis(100)) { flushes++ }
            assertTrue(Duration.ofNanos(System.nanoTime() - started) < Duration.ofSeconds(5))

            val production = System.nanoTime()
            Agent.shutdown(testRun = false, scanWorker = blocked, scanWait = Duration.ofSeconds(30)) { flushes++ }
            assertTrue(Duration.ofNanos(System.nanoTime() - production) < Duration.ofSeconds(5))

            Agent.shutdown(testRun = true, scanWorker = null, scanWait = Duration.ofSeconds(30)) { flushes++ }
            assertEquals(3, flushes)
            assertTrue(blocked.isAlive)
        } finally {
            stuck.complete(Unit)
        }
    }

    // Other test classes in the same Gradle worker can leave otherlode-* threads running.
    private fun currentThreads(): Set<Thread> = Thread.getAllStackTraces().keys.toSet()

    private fun threadsStartedSince(before: Set<Thread>): List<String> = (currentThreads() - before).map { it.name }

    @Test
    fun `enabled=false starts no otherlode threads at all`() {
        val instrumentation = ByteBuddyAgent.install()
        val before = currentThreads()

        val running = Agent.start("enabled=false", instrumentation)

        assertNull(running)
        val newThreadNames = threadsStartedSince(before)
        assertTrue(newThreadNames.none { it.startsWith("otherlode-") }, "unexpected new otherlode- threads: $newThreadNames")
    }

    private fun recordingInstrumentation(calls: MutableList<String>): Instrumentation =
        Proxy.newProxyInstance(
            Instrumentation::class.java.classLoader,
            arrayOf(Instrumentation::class.java),
        ) { _, method, _ ->
            calls += method.name
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                else -> null
            }
        } as Instrumentation

    @Test
    fun `no include rules refuses to start, installs nothing and starts no otherlode threads`() {
        val noUsableRule = listOf("includePackages=com.acme.*", "includePackages=com/acme;org.example.**")
        for (args in listOf(null, "", "includePackages=", "includePackages=;", "includePackages= ; ", "excludePackages=com.acme") +
            noUsableRule) {
            val calls = mutableListOf<String>()
            val before = currentThreads()

            val running = Agent.start(args, recordingInstrumentation(calls))

            assertNull(running, "args '$args' must be refused")
            assertEquals(emptyList(), calls, "args '$args' must not touch Instrumentation")
            val newThreadNames = threadsStartedSince(before)
            assertTrue(newThreadNames.none { it.startsWith("otherlode-") }, "args '$args' started otherlode- threads: $newThreadNames")
        }
    }

    @Test
    fun `a refused configuration returns null, installs nothing and starts no otherlode threads`() {
        for (args in listOf("exportUrl=ftp://collector.example.com", "authToken=abc\u200Bdef")) {
            val calls = mutableListOf<String>()
            val before = currentThreads()

            val running = Agent.start("includePackages=com.acme,$args", recordingInstrumentation(calls))

            assertNull(running, "args '$args' must be refused")
            assertEquals(emptyList(), calls, "args '$args' must not touch Instrumentation")
            val newThreadNames = threadsStartedSince(before)
            assertTrue(newThreadNames.none { it.startsWith("otherlode-") }, "args '$args' started otherlode- threads: $newThreadNames")
        }
    }

    @Test
    fun `start checks the process's own system property names for unknown settings`() {
        val name = "otherlode.agentTestUnknownSetting"
        System.setProperty(name, "1")
        try {
            val warnings =
                logMessagesFrom(AgentConfig::class.java.name, java.util.logging.Level.WARNING) {
                    Agent.start("enabled=false", recordingInstrumentation(mutableListOf()))
                }
            assertTrue("otherlode: ignoring unknown system property '$name' (no agent option has that name)" in warnings, "$warnings")
        } finally {
            System.clearProperty(name)
        }
    }

    @Test
    fun `a refused configuration logs one ERROR per problem, and none when the agent is disabled`() {
        val enabledErrors =
            logMessagesFrom(Agent::class.java.name, java.util.logging.Level.SEVERE) {
                Agent.start("includePackages=com.acme,exportUrl=ftp://x,authToken=abc\u200Bdef", recordingInstrumentation(mutableListOf()))
            }
        assertEquals(2, enabledErrors.size, "$enabledErrors")

        val disabledErrors =
            logMessagesFrom(Agent::class.java.name, java.util.logging.Level.SEVERE) {
                Agent.start("enabled=false,exportUrl=ftp://x", recordingInstrumentation(mutableListOf()))
            }
        assertEquals(emptyList(), disabledErrors)
    }

    @Test
    fun `a startup step that fails after install removes every transformer it added and starts no otherlode threads`() {
        val calls = mutableListOf<String>()
        val before = currentThreads()

        assertFailsWith<IllegalStateException> {
            Agent.start(
                "includePackages=com.example.nothing,staticBaselineEnabled=true,exportUrl=http://localhost:1",
                recordingInstrumentation(calls),
                addShutdownHook = { throw IllegalStateException("Shutdown in progress") },
            )
        }

        assertTrue(calls.count { it == "addTransformer" } > 0, "$calls")
        assertEquals(calls.count { it == "addTransformer" }, calls.count { it == "removeTransformer" }, "$calls")
        val started = threadsStartedSince(before).filter { it.startsWith("otherlode-") }
        assertEquals(emptyList(), started, "no listing or scan thread starts once a step has failed")
    }

    @Test
    fun `a listing worker that fails to start leaves the scan worker that already started sending nothing`() {
        val calls = mutableListOf<String>()
        val before = currentThreads()
        val started = mutableListOf<Thread>()
        val posts = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            posts += exchange.requestURI.path
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        server.start()
        try {
            assertFailsWith<IllegalStateException> {
                Agent.start(
                    "includePackages=com.example.nothing,staticBaselineEnabled=true,classListingEnabled=true," +
                        "exportUrl=http://127.0.0.1:${server.address.port}",
                    recordingInstrumentation(calls),
                    startWorker = {
                        if (it.name == "otherlode-class-listing") throw IllegalStateException("cannot start")
                        started += it
                        it.start()
                    },
                )
            }

            assertEquals(listOf("otherlode-static-baseline-scan"), started.map { it.name })
            started.forEach { it.join(10_000) }
            assertTrue(started.none { it.isAlive }, "the scan thread ended")
            assertEquals(emptyList(), posts.toList(), "nothing was sent")
            assertEquals(calls.count { it == "addTransformer" }, calls.count { it == "removeTransformer" }, "$calls")
            assertEquals(emptyList(), threadsStartedSince(before).filter { it.startsWith("otherlode-") })
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `a successful start spawns no dependency listing thread, since the first flush runs the listing`() {
        val before = currentThreads()
        val running =
            Agent.start(
                "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600",
                ByteBuddyAgent.install(),
            )

        try {
            assertNotNull(running)
            Thread.sleep(200)
            val started = threadsStartedSince(before)
            assertTrue(
                started.none { it.contains("listing") && it != "otherlode-class-listing" },
                "unexpected dependency listing thread: $started",
            )
        } finally {
            running?.stop()
        }
    }

    @Test
    fun `premain with no include rules returns quietly`() {
        val calls = mutableListOf<String>()

        Agent.premain(null, recordingInstrumentation(calls))

        assertEquals(emptyList(), calls)
    }

    @Test
    fun `enabled=false with no include rules still returns null and installs nothing`() {
        val calls = mutableListOf<String>()
        val before = currentThreads()

        val running = Agent.start("enabled=false", recordingInstrumentation(calls))

        assertNull(running)
        assertEquals(emptyList(), calls)
        assertTrue(threadsStartedSince(before).none { it.startsWith("otherlode-") })
    }

    @Test
    fun `enabled (the default) starts the export scheduler`() {
        val instrumentation = ByteBuddyAgent.install()
        val before = currentThreads()

        val running =
            Agent.start(
                "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600",
                instrumentation,
            )

        try {
            assertNotNull(running, "enabled must start the agent")
            val newThreadNames = threadsStartedSince(before)
            assertTrue(newThreadNames.any { it.startsWith("otherlode-") }, "expected a new otherlode- thread, found: $newThreadNames")
        } finally {
            running?.stop()
        }
    }

    @Test
    fun `endpointsEnabled=false leaves Running's endpoint transformer null, and stop() still works`() {
        val instrumentation = ByteBuddyAgent.install()

        val running =
            Agent.start(
                "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600,endpointsEnabled=false",
                instrumentation,
            )

        try {
            assertNotNull(running)
            assertNull(running.endpointTransformer)
        } finally {
            running?.stop()
        }
    }

    @Test
    fun `endpointsEnabled defaults to true, leaving Running's endpoint transformer non-null, and stop() still works`() {
        val instrumentation = ByteBuddyAgent.install()

        val running =
            Agent.start(
                "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600",
                instrumentation,
            )

        try {
            assertNotNull(running)
            assertNotNull(running.endpointTransformer)
        } finally {
            running?.stop()
        }
    }

    @Test
    fun `premain never propagates a failure from start, since that would abort the target JVM`() {
        val brokenInstrumentation =
            Proxy.newProxyInstance(
                Instrumentation::class.java.classLoader,
                arrayOf(Instrumentation::class.java),
            ) { _, method, _ -> throw IllegalStateException("simulated instrumentation failure in ${method.name}") } as Instrumentation

        Agent.premain("includePackages=dev.otherlode.neverloaded.fixture", brokenInstrumentation)
    }

    @Test
    fun `staticBaselineEnabled starts the scan off premain and delivers the baseline to the collector`() {
        val received = CompletableFuture<StaticBaseline>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/v1/otherlode/static-baseline") { exchange ->
            received.complete(ProtoPayloadCodec.decodeStaticBaseline(exchange.requestBody.readBytes()))
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val instrumentation = ByteBuddyAgent.install()
        val before = currentThreads()

        val running =
            Agent.start(
                "includePackages=com.example.target,excludePackages=com.example.target.excluded," +
                    "flushIntervalSeconds=3600,endpointsEnabled=false," +
                    "staticBaselineEnabled=true,exportUrl=http://localhost:${collector.address.port}",
                instrumentation,
            )
        try {
            assertNotNull(running)
            assertTrue(threadsStartedSince(before).any { it == "otherlode-static-baseline-scan" } || received.isDone)
            val baseline = received.get(30, TimeUnit.SECONDS)
            assertTrue(baseline.declaredClasses.any { it.className == "com.example.target.SampleTarget" })
            assertEquals(1, baseline.chunkCount)
            assertEquals(IncludeRules(listOf("com.example.target"), listOf("com.example.target.excluded")), baseline.includeRules)
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    @Test
    fun `the class listing reaches the collector with the rules, the flush interval and the classes under them`() {
        val received = CompletableFuture<ClassListing>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/v1/otherlode/class-listing") { exchange ->
            received.complete(ProtoPayloadCodec.decodeClassListing(exchange.requestBody.readBytes()))
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val instrumentation = ByteBuddyAgent.install()

        val running =
            Agent.start(
                "includePackages=com.example.target,flushIntervalSeconds=3600,endpointsEnabled=false," +
                    "exportUrl=http://localhost:${collector.address.port}",
                instrumentation,
            )
        try {
            assertNotNull(running)
            val listing = received.get(30, TimeUnit.SECONDS)
            assertTrue("com.example.target.SampleTarget" in listing.classNames, listing.classNames.toString())
            assertTrue(listing.classNames.all { it.startsWith("com.example.target.") }, listing.classNames.toString())
            assertEquals(listing.classNames.sorted(), listing.classNames)
            assertEquals(IncludeRules(listOf("com.example.target"), emptyList()), listing.includeRules)
            assertEquals(1, listing.chunkCount)
            assertEquals(running.resource, listing.resource)
            assertEquals(3600, listing.resource.flushIntervalSeconds)
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    @Test
    fun `a class loaded from a root the class listing did not read reaches the collector as a blind listing`(
        @TempDir plugins: Path,
    ) {
        val listing = CompletableFuture<ClassListing>()
        val manifests = CopyOnWriteArrayList<ProbeManifest>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/v1/otherlode/class-listing") { exchange ->
            listing.complete(ProtoPayloadCodec.decodeClassListing(exchange.requestBody.readBytes()))
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.createContext("/v1/otherlode/manifest") { exchange ->
            manifests += ProtoPayloadCodec.decodeProbeManifest(exchange.requestBody.readBytes())
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val instrumentation = ByteBuddyAgent.install()
        val jar =
            dev.otherlode.dependencies.TestJars.write(
                plugins.resolve("plugin.jar"),
                listOf(
                    dev.otherlode.dependencies.TestJars
                        .loadableClassEntry("com.example.target.PluginOutsideTheListing"),
                ),
            )

        val running =
            Agent.start(
                "includePackages=com.example.target,flushIntervalSeconds=3600,endpointsEnabled=false," +
                    "exportUrl=http://localhost:${collector.address.port}",
                instrumentation,
            )
        try {
            assertNotNull(running)
            listing.get(30, TimeUnit.SECONDS)
            running.scheduler.flush()
            assertTrue(manifests.none { it.classListingBlind }, "blind before any class loaded from an unread root")

            java.net.URLClassLoader(arrayOf(jar.toUri().toURL()), null).use {
                Class.forName("com.example.target.PluginOutsideTheListing", true, it)
            }
            running.scheduler.flush()

            assertTrue(manifests.last().classListingBlind, "the manifest after the load says the listing is blind")
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    @Test
    fun `a listing and a baseline chunk sent again after a manifest with a class was confirmed say so`() {
        val listings = CopyOnWriteArrayList<ClassListing>()
        val baselines = CopyOnWriteArrayList<StaticBaseline>()
        val manifests = CopyOnWriteArrayList<ProbeManifest>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/v1/otherlode/class-listing") { exchange ->
            listings += ProtoPayloadCodec.decodeClassListing(exchange.requestBody.readBytes())
            exchange.sendResponseHeaders(if (listings.size == 1) 404 else 200, -1)
            exchange.close()
        }
        collector.createContext("/v1/otherlode/static-baseline") { exchange ->
            baselines += ProtoPayloadCodec.decodeStaticBaseline(exchange.requestBody.readBytes())
            exchange.sendResponseHeaders(if (baselines.size == 1) 404 else 202, -1)
            exchange.close()
        }
        collector.createContext("/v1/otherlode/manifest") { exchange ->
            manifests += ProtoPayloadCodec.decodeProbeManifest(exchange.requestBody.readBytes())
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val instrumentation = ByteBuddyAgent.install()
        val running =
            Agent.start(
                "includePackages=com.example.target,flushIntervalSeconds=3600,endpointsEnabled=false,staticBaselineEnabled=true," +
                    "exportUrl=http://localhost:${collector.address.port}",
                instrumentation,
            )
        try {
            assertNotNull(running)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
            while ((listings.isEmpty() || baselines.isEmpty()) && System.nanoTime() < deadline) Thread.onSpinWait()
            assertTrue(listings.isNotEmpty() && baselines.isNotEmpty())
            assertTrue(
                listings
                    .first()
                    .resource.manifestConfirmed
                    .not() &&
                    baselines
                        .first()
                        .resource.manifestConfirmed
                        .not(),
            )

            val testClasses = AgentTest::class.java.protectionDomain.codeSource.location
            java.net.URLClassLoader(arrayOf(testClasses), null).use {
                Class.forName("com.example.target.ConfirmedManifestTarget", true, it).getDeclaredConstructor().newInstance()
            }
            while ((listings.size < 2 || baselines.size < 2) && System.nanoTime() < deadline) running.scheduler.flush()

            assertTrue(manifests.any { it.probes.isNotEmpty() }, "a manifest with a class was sent")
            assertTrue(listings.size >= 2 && listings.last().resource.manifestConfirmed, "the resent listing chunk says confirmed")
            assertTrue(baselines.size >= 2 && baselines.last().resource.manifestConfirmed, "the resent baseline chunk says confirmed")
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    @Test
    fun `classListingEnabled=false sends no class listing`() {
        val paths = ConcurrentHashMap.newKeySet<String>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/") { exchange ->
            paths += exchange.requestURI.path
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val instrumentation = ByteBuddyAgent.install()

        val running =
            Agent.start(
                "includePackages=com.example.target,flushIntervalSeconds=3600,endpointsEnabled=false," +
                    "classListingEnabled=false,exportUrl=http://localhost:${collector.address.port}",
                instrumentation,
            )
        try {
            assertNotNull(running)
            assertNull(running.classListingWorker, "a class listing thread was made with the listing off")
            running.scheduler.flush()

            assertFalse("/v1/otherlode/class-listing" in paths, paths.toString())
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    @Test
    fun `every payload kind from one agent start carries the same non-empty run id`() {
        val runIds = ConcurrentHashMap<String, MutableSet<String>>()
        val baselineReceived = CompletableFuture<Unit>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        for (path in listOf("deltas", "manifest", "static-baseline")) {
            collector.createContext("/v1/otherlode/$path") { exchange ->
                val bytes = exchange.requestBody.readBytes()
                val runId =
                    when (path) {
                        "deltas" -> ProtoPayloadCodec.decodeDeltaBatch(bytes).resource.runId
                        "manifest" -> ProtoPayloadCodec.decodeProbeManifest(bytes).resource.runId
                        else -> ProtoPayloadCodec.decodeStaticBaseline(bytes).resource.runId
                    }
                runIds.computeIfAbsent(path) { ConcurrentHashMap.newKeySet() } += runId
                if (path == "static-baseline") baselineReceived.complete(Unit)
                exchange.sendResponseHeaders(202, -1)
                exchange.close()
            }
        }
        collector.start()
        val instrumentation = ByteBuddyAgent.install()

        val running =
            Agent.start(
                "includePackages=com.example.target,flushIntervalSeconds=3600,endpointsEnabled=false," +
                    "staticBaselineEnabled=true,exportUrl=http://localhost:${collector.address.port}",
                instrumentation,
            )
        try {
            assertNotNull(running)
            baselineReceived.get(30, TimeUnit.SECONDS)
            running.scheduler.flush()

            val expected = running.resource.runId
            assertTrue(expected.isNotEmpty())
            assertEquals(setOf("deltas", "manifest", "static-baseline"), runIds.keys)
            assertTrue(runIds.values.all { it == setOf(expected) }, "every payload must carry run id $expected: $runIds")
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    @Test
    fun `a started agent watches the verifier on every manifest, and stop restores VerifyError`() {
        val manifests = CopyOnWriteArrayList<ProbeManifest>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/") { exchange ->
            val bytes = exchange.requestBody.readBytes()
            if (exchange.requestURI.path == "/v1/otherlode/manifest") manifests += ProtoPayloadCodec.decodeProbeManifest(bytes)
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val running =
            Agent.start(
                "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600,endpointsEnabled=false," +
                    "exportUrl=http://localhost:${collector.address.port}",
                ByteBuddyAgent.install(),
            )
        try {
            assertNotNull(running)
            assertTrue(running.verifierHook.watch().watched)
            running.scheduler.flush()
            assertTrue(manifests.isNotEmpty())
            assertTrue(manifests.all { it.verifierRejectionsWatched }, "$manifests")
        } finally {
            running?.stop()
            collector.stop(0)
        }

        OtherlodeVerifierMessages.drain()
        VerifyError("after stop")
        assertTrue(OtherlodeVerifierMessages.drain().isEmpty(), "VerifyError keeps its weave after stop")
    }

    @Test
    fun `two agent starts get different run ids`() {
        val instrumentation = ByteBuddyAgent.install()
        val args = "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600,serviceInstanceId=pinned"

        val first = assertNotNull(Agent.start(args, instrumentation))
        first.stop()
        val second = assertNotNull(Agent.start(args, instrumentation))
        second.stop()

        assertEquals("pinned", first.resource.serviceInstanceId)
        assertEquals(first.resource.serviceInstanceId, second.resource.serviceInstanceId)
        assertNotEquals(first.resource.runId, second.resource.runId, "a pinned instance id must still get a new run id per start")
    }

    @Test
    fun `start leaves the dependency listing to the first flush, which runs it and marks it complete`() {
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val instrumentation = ByteBuddyAgent.install()

        val running =
            Agent.start(
                "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600,endpointsEnabled=false," +
                    "exportUrl=http://localhost:${collector.address.port}",
                instrumentation,
            )
        try {
            assertNotNull(running)
            assertFalse(running.dependencyRegistry.isListingComplete, "start must not list dependencies")

            running.scheduler.flush()

            assertTrue(running.dependencyRegistry.isListingComplete, "the first flush must have run the listing")
            assertTrue(running.dependencyRegistry.entries().any { entry -> entry.identities.any { it.artifactId == "kotlin-stdlib" } })
            assertEquals(0, running.dependencyRegistry.classIndexSize, "no class index without the static baseline")
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    @Test
    fun `with the static baseline enabled the baseline keeps references into listed dependencies and drops JDK names`() {
        val received = CompletableFuture<StaticBaseline>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/v1/otherlode/static-baseline") { exchange ->
            received.complete(ProtoPayloadCodec.decodeStaticBaseline(exchange.requestBody.readBytes()))
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val instrumentation = ByteBuddyAgent.install()

        val running =
            Agent.start(
                "includePackages=com.example.target,flushIntervalSeconds=3600,endpointsEnabled=false," +
                    "staticBaselineEnabled=true,exportUrl=http://localhost:${collector.address.port}",
                instrumentation,
            )
        try {
            assertNotNull(running)
            val references =
                received.get(30, TimeUnit.SECONDS).declaredClasses.flatMap { declared ->
                    declared.referencedClasses + declared.methods.flatMap { it.referencedClasses }
                }
            assertTrue(references.any { it.startsWith("kotlin.") }, "no reference into kotlin-stdlib was kept: $references")
            val platform = ClassLoader.getPlatformClassLoader()
            val jdkNames = references.filter { it.startsWith("java.") && platform.getResource(it.replace('.', '/') + ".class") != null }
            assertTrue(jdkNames.isEmpty(), "a JDK name was sent: $jdkNames")
            assertEquals(0, running.dependencyRegistry.classIndexSize, "the class index is released once the baseline is filtered")
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    @Test
    fun `a listing that throws registers nothing, leaves the listing incomplete, and does not propagate`() {
        val registry = DependencyRegistry()

        Agent.runDependencyListing({ throw IllegalStateException("simulated listing failure") }, registry)

        assertFalse(registry.isListingComplete)
        assertTrue(registry.entries().isEmpty())
        assertEquals(DependencyRegistry.ListingOutcome.FAILED, registry.awaitListing(Duration.ofMillis(1)))
    }

    @Test
    fun `the agent's own jar is recorded as not a dependency, and a classes directory records nothing`(
        @TempDir dir: Path,
    ) {
        val jar = Files.write(dir.resolve("agent.jar"), ByteArray(0))
        val registry = DependencyRegistry()

        Agent.recordAgentJar({ jar.toUri().toURL() }, registry)
        Agent.recordAgentJar({ dir.toUri().toURL() }, registry)
        Agent.recordAgentJar({ null }, registry)

        assertTrue(registry.isJudgedNotADependency(DependencyOrigin.FlatJar(jar)))
        assertFalse(registry.isJudgedNotADependency(DependencyOrigin.FlatJar(dir)))
    }

    @Test
    fun `a listing that succeeds registers each dependency as found on the startup classpath`() {
        val registry = DependencyRegistry()
        val listed =
            ListedDependency(
                listOf(DependencyIdentity("g", "a", "1")),
                DependencyIdentitySource.POM_PROPERTIES,
                "/libs/a.jar",
                classCount = 2,
                origin = DependencyOrigin.FlatJar(Path.of("/libs/a.jar")),
                classNames = setOf("org.a.A"),
            )

        Agent.runDependencyListing({ listOf(listed) }, registry)

        assertTrue(registry.isListingComplete)
        val entry = registry.entries().single()
        assertEquals(DependencyDiscoverySource.STARTUP_CLASSPATH, entry.discoverySource)
        assertEquals(DependencyOrigin.FlatJar(Path.of("/libs/a.jar")), entry.origin)
        assertEquals(2, entry.classCount)
        assertEquals(null, registry.dependencyForClass("org.a.A"), "an unindexed registry keeps no class names")
    }

    @Test
    fun `a listing into an indexing registry indexes each dependency's class names`() {
        val registry = DependencyRegistry(indexClassNames = true)
        val listed =
            ListedDependency(
                listOf(DependencyIdentity("g", "a", "1")),
                DependencyIdentitySource.POM_PROPERTIES,
                "/libs/a.jar",
                classCount = 1,
                origin = DependencyOrigin.FlatJar(Path.of("/libs/a.jar")),
                classNames = setOf("org.a.A"),
            )

        Agent.runDependencyListing({ listOf(listed) }, registry)

        assertEquals(registry.entries().single().dependencyId, registry.dependencyForClass("org.a.A"))
    }

    @Test
    fun `filterEndpointModules drops the otel module unless otelBridgeEnabled, and keeps every other module either way`() {
        val otelModule = fakeEndpointModule("otel")
        val jdkModule = fakeEndpointModule("jdk-httpserver")
        val modules = listOf(jdkModule, otelModule)

        assertEquals(listOf(jdkModule), Agent.filterEndpointModules(modules, otelBridgeEnabled = false))
        assertEquals(listOf(jdkModule, otelModule), Agent.filterEndpointModules(modules, otelBridgeEnabled = true))
    }

    @Test
    fun `filterEndpointModules is a no-op when no module is named otel`() {
        val modules = listOf(fakeEndpointModule("jdk-httpserver"), fakeEndpointModule("spring-mvc"))

        assertEquals(modules, Agent.filterEndpointModules(modules, otelBridgeEnabled = false))
    }

    @Test
    fun `a module named in disabledEndpointModules is not installed and is reported CONFIGURED_OFF, and an unnamed one installs`() {
        val ktor = fakeEndpointModule("ktor-3")
        val jdk = fakeEndpointModule("jdk-httpserver")

        val selection =
            Agent.selectEndpointModules(
                EndpointModules.Found(listOf(jdk, ktor)),
                endpointsEnabled = true,
                otelBridgeEnabled = false,
                disabledNames = listOf("ktor-3"),
            )

        assertEquals(listOf(jdk), selection.installed)
        assertEquals(listOf("ktor-3"), selection.keptOff.map { it.name })
        assertEquals("disabledEndpointModules names it", selection.keptOff.single().reason)
    }

    @Test
    fun `otel named in disabledEndpointModules with the bridge off is neither installed nor reported`() {
        val jdk = fakeEndpointModule("jdk-httpserver")
        val otel = fakeEndpointModule("otel")

        val selection =
            Agent.selectEndpointModules(
                EndpointModules.Found(listOf(jdk, otel)),
                endpointsEnabled = true,
                otelBridgeEnabled = false,
                disabledNames = listOf("otel"),
            )

        assertEquals(listOf(jdk), selection.installed)
        assertEquals(emptyList(), selection.keptOff)
    }

    @Test
    fun `otel named in disabledEndpointModules with the bridge on is not installed and is reported`() {
        val jdk = fakeEndpointModule("jdk-httpserver")
        val otel = fakeEndpointModule("otel")

        val selection =
            Agent.selectEndpointModules(
                EndpointModules.Found(listOf(jdk, otel)),
                endpointsEnabled = true,
                otelBridgeEnabled = true,
                disabledNames = listOf("otel"),
            )

        assertEquals(listOf(jdk), selection.installed)
        assertEquals(listOf("otel"), selection.keptOff.map { it.name })
    }

    @Test
    fun `an unknown disabledEndpointModules entry logs one WARNING naming it and the known modules, and changes nothing else`() {
        val jdk = fakeEndpointModule("jdk-httpserver")
        val ktor = fakeEndpointModule("ktor-3")
        lateinit var selection: Agent.EndpointModuleSelection

        val warnings =
            agentWarningsFrom {
                selection =
                    Agent.selectEndpointModules(
                        EndpointModules.Found(listOf(jdk, ktor)),
                        endpointsEnabled = true,
                        otelBridgeEnabled = false,
                        disabledNames = listOf("ktor-9", "ktor-3"),
                    )
            }

        assertEquals(listOf(jdk), selection.installed)
        assertEquals(listOf("ktor-3"), selection.keptOff.map { it.name })
        val warning = warnings.single()
        assertTrue(warning.contains("'ktor-9'"), warning)
        assertTrue(warning.contains("jdk-httpserver") && warning.contains("ktor-3"), warning)
    }

    @Test
    fun `endpointsEnabled=false installs no module and reports every module that would have installed, the bridge only when enabled`() {
        val modules = listOf(fakeEndpointModule("jdk-httpserver"), fakeEndpointModule("ktor-3"), fakeEndpointModule("otel"))

        val bridgeOff =
            Agent.selectEndpointModules(
                EndpointModules.Found(modules),
                endpointsEnabled = false,
                otelBridgeEnabled = false,
                disabledNames = emptyList(),
            )
        val bridgeOn = Agent.selectEndpointModules(EndpointModules.Found(modules), endpointsEnabled = false, otelBridgeEnabled = true, disabledNames = emptyList())

        assertEquals(emptyList(), bridgeOff.installed)
        assertEquals(listOf("jdk-httpserver", "ktor-3"), bridgeOff.keptOff.map { it.name })
        assertTrue(bridgeOff.keptOff.all { it.reason == "endpointsEnabled=false" })
        assertEquals(emptyList(), bridgeOn.installed)
        assertEquals(listOf("jdk-httpserver", "ktor-3", "otel"), bridgeOn.keptOff.map { it.name })
    }

    @Test
    fun `a module kept off contributes no handler interfaces`() {
        val kept = fakeEndpointModule("ktor-3", handlerInterfaces = setOf("io.ktor.Handler"))
        val installed = fakeEndpointModule("jdk-httpserver", handlerInterfaces = setOf("com.sun.net.httpserver.HttpHandler"))

        val selection =
            Agent.selectEndpointModules(
                EndpointModules.Found(listOf(installed, kept)),
                endpointsEnabled = true,
                otelBridgeEnabled = false,
                disabledNames = listOf("ktor-3"),
            )

        assertEquals(setOf("com.sun.net.httpserver.HttpHandler"), selection.installed.flatMapTo(sortedSetOf()) { it.handlerInterfaces })
    }

    @Test
    fun `an agent run with a module kept off sends it on the manifest as CONFIGURED_OFF`() {
        val manifests = CopyOnWriteArrayList<ProbeManifest>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/") { exchange ->
            val bytes = exchange.requestBody.readBytes()
            if (exchange.requestURI.path == "/v1/otherlode/manifest") manifests += ProtoPayloadCodec.decodeProbeManifest(bytes)
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        var running: Agent.Running? = null
        val installLines =
            logMessagesFrom(EndpointInstrumentation::class.java.name, java.util.logging.Level.INFO) {
                running =
                    Agent.start(
                        "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600," +
                            "disabledEndpointModules=jdk-httpserver,exportUrl=http://localhost:${collector.address.port}",
                        ByteBuddyAgent.install(),
                    )
            }
        try {
            assertNotNull(running)
            val installing = installLines.single { it.startsWith("otherlode: installing endpoint modules:") }
            assertFalse(installing.contains("jdk-httpserver"), installing)
            running!!.scheduler.flush()
            val disabled = manifests.flatMap { it.disabledEndpointModules }.single()
            assertEquals("jdk-httpserver", disabled.module)
            assertEquals(DisabledEndpointModuleKind.CONFIGURED_OFF, disabled.kind)
            assertEquals("disabledEndpointModules names it", disabled.reason)
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    @Test
    fun `a started agent calls every endpoint module before each manifest with the flush interval as the grace period`() {
        dev.otherlode.instrumentation.endpoints.FakeRouterModule.beforeManifestCalls
            .clear()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val running =
            Agent.start(
                "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600," +
                    "exportUrl=http://localhost:${collector.address.port}",
                ByteBuddyAgent.install(),
            )
        try {
            assertNotNull(running)
            running.scheduler.flush()

            assertTrue(
                (3_600_000L to false) in dev.otherlode.instrumentation.endpoints.FakeRouterModule.beforeManifestCalls,
                "${dev.otherlode.instrumentation.endpoints.FakeRouterModule.beforeManifestCalls}",
            )
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    @Test
    fun `endpointsEnabled=false sends every discovered module on the manifest as CONFIGURED_OFF`() {
        val manifests = CopyOnWriteArrayList<ProbeManifest>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/") { exchange ->
            val bytes = exchange.requestBody.readBytes()
            if (exchange.requestURI.path == "/v1/otherlode/manifest") manifests += ProtoPayloadCodec.decodeProbeManifest(bytes)
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val running =
            Agent.start(
                "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600,endpointsEnabled=false," +
                    "exportUrl=http://localhost:${collector.address.port}",
                ByteBuddyAgent.install(),
            )
        try {
            assertNotNull(running)
            assertNull(running.endpointTransformer)
            running.scheduler.flush()
            val disabled = manifests.flatMap { it.disabledEndpointModules }
            assertTrue(disabled.any { it.module == "jdk-httpserver" }, "$disabled")
            assertTrue(disabled.none { it.module == "otel" }, "$disabled")
            assertTrue(
                disabled.all { it.kind == DisabledEndpointModuleKind.CONFIGURED_OFF && it.reason == "endpointsEnabled=false" },
                "$disabled",
            )
        } finally {
            running?.stop()
            collector.stop(0)
        }
    }

    private fun manifestsFrom(
        options: String = "",
        instrumentation: Instrumentation = ByteBuddyAgent.install(),
        searchModules: () -> EndpointModules.Found = EndpointModules::search,
    ): List<ProbeManifest> {
        val manifests = CopyOnWriteArrayList<ProbeManifest>()
        val collector = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        collector.createContext("/") { exchange ->
            val bytes = exchange.requestBody.readBytes()
            if (exchange.requestURI.path == "/v1/otherlode/manifest") manifests += ProtoPayloadCodec.decodeProbeManifest(bytes)
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        collector.start()
        val running =
            Agent.start(
                "includePackages=dev.otherlode.neverloaded.fixture,flushIntervalSeconds=3600$options," +
                    "exportUrl=http://localhost:${collector.address.port}",
                instrumentation,
                searchModules = searchModules,
            )
        try {
            assertNotNull(running).scheduler.flush()
        } finally {
            running?.stop()
            collector.stop(0)
        }
        return manifests
    }

    private fun failingToAddTheEndpointTransformer(): Instrumentation {
        val real = ByteBuddyAgent.install()
        return Proxy.newProxyInstance(Instrumentation::class.java.classLoader, arrayOf(Instrumentation::class.java)) { _, method, args ->
            if (method.name == "addTransformer" && args[0] is CurrentClassFileTransformer) throw IllegalStateException("marker-51f0")
            try {
                method.invoke(real, *args.orEmpty())
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } as Instrumentation
    }

    @Test
    fun `an endpoint install that fails reports every module it would have installed as disabled, with no secret from the failure`() {
        val disabled =
            manifestsFrom(options = ",disabledEndpointModules=jdk-httpserver", instrumentation = failingToAddTheEndpointTransformer())
                .flatMap { it.disabledEndpointModules }

        assertEquals(
            mapOf(
                "jdk-httpserver" to DisabledEndpointModuleKind.CONFIGURED_OFF,
                "fake-router" to DisabledEndpointModuleKind.UNSPECIFIED,
            ),
            disabled.associate { it.module to it.kind }.filterKeys { it == "jdk-httpserver" || it == "fake-router" },
        )
        assertEquals(
            setOf("the endpoint modules failed to install: java.lang.IllegalStateException"),
            disabled.filter { it.kind == DisabledEndpointModuleKind.UNSPECIFIED }.map { it.reason }.toSet(),
        )
    }

    @Test
    fun `a module search that finds nothing because it failed reports every module of the agent as disabled`() {
        val disabled =
            manifestsFrom(
                options = ",disabledEndpointModules=ktor-3",
                searchModules = { EndpointModules.Found(emptyList(), NoClassDefFoundError("marker-9ab2")) },
            ).flatMap { it.disabledEndpointModules }

        assertEquals(EndpointModules.SHIPPED - "otel", disabled.map { it.module }.sorted())
        assertEquals(DisabledEndpointModuleKind.CONFIGURED_OFF, disabled.single { it.module == "ktor-3" }.kind)
        val failed = disabled.filter { it.module != "ktor-3" }
        assertTrue(failed.all { it.kind == DisabledEndpointModuleKind.UNSPECIFIED }, "$failed")
        assertEquals(setOf("the agent could not load the module: java.lang.NoClassDefFoundError"), failed.map { it.reason }.toSet())
    }

    @Test
    fun `a module search that lost some modules installs the others and reports the lost ones`() {
        val spring = fakeEndpointModule("spring-webmvc")

        val selection =
            Agent.selectEndpointModules(
                EndpointModules.Found(listOf(spring), IllegalStateException("marker-9ab2")),
                endpointsEnabled = true,
                otelBridgeEnabled = true,
                disabledNames = emptyList(),
            )

        assertEquals(listOf(spring), selection.installed)
        assertEquals(EndpointModules.SHIPPED - "spring-webmvc", selection.lost.map { it.name }.sorted())
    }

    @Test
    fun `a lost module that the configuration keeps off is reported as kept off`() {
        val found = EndpointModules.Found(emptyList(), IllegalStateException())

        val selection =
            Agent.selectEndpointModules(found, endpointsEnabled = false, otelBridgeEnabled = false, disabledNames = emptyList())

        assertEquals(emptyList(), selection.lost)
        assertEquals(EndpointModules.SHIPPED - "otel", selection.keptOff.map { it.name }.sorted())
    }

    private fun agentWarningsFrom(block: () -> Unit): List<String> =
        logMessagesFrom(Agent::class.java.name, java.util.logging.Level.WARNING, block)

    private fun logMessagesFrom(
        loggerName: String,
        level: java.util.logging.Level,
        block: () -> Unit,
    ): List<String> {
        val records = mutableListOf<java.util.logging.LogRecord>()
        val handler =
            object : java.util.logging.Handler() {
                override fun publish(record: java.util.logging.LogRecord) {
                    records.add(record)
                }

                override fun flush() {}

                override fun close() {}
            }
        val julLogger =
            java.util.logging.Logger
                .getLogger(loggerName)
        val originalLevel = julLogger.level
        julLogger.addHandler(handler)
        julLogger.level = java.util.logging.Level.ALL
        try {
            block()
        } finally {
            julLogger.removeHandler(handler)
            julLogger.level = originalLevel
        }
        return records.filter { it.level == level }.mapNotNull { it.message }
    }
}

private fun fakeEndpointModule(
    moduleName: String,
    handlerInterfaces: Set<String> = emptySet(),
): EndpointModule =
    object : EndpointModule {
        override val name: String = moduleName
        override val handlerInterfaces: Set<String> = handlerInterfaces

        override fun typeMatcher(): ElementMatcher<in TypeDescription> = ElementMatchers.any()

        override fun transform(
            builder: DynamicType.Builder<*>,
            typeDescription: TypeDescription,
            advice: AdviceBinder,
            classLoader: ClassLoader?,
        ): DynamicType.Builder<*> = builder
    }
