package dev.otherlode.export

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Timeout
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.system.measureTimeMillis
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

open class HttpExporterTest {
    protected open fun transport(): Lazy<HttpTransport> = lazy { JdkHttpTransport(Duration.ofSeconds(10)) }

    private var server: HttpServer? = null
    private var rawSocket: ServerSocket? = null
    private val requestCount = AtomicInteger(0)
    private val requestedPaths = mutableListOf<String>()
    private val requestedAuthHeaders = mutableListOf<String?>()
    private val requestedUpgradeHeaders = mutableListOf<String?>()

    @AfterTest
    fun tearDown() {
        server?.stop(0)
        rawSocket?.close()
    }

    private fun startServer(handler: (requestNumber: Int) -> Int): String {
        val httpServer = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        httpServer.createContext("/") { exchange ->
            requestedPaths += exchange.requestURI.path
            requestedAuthHeaders += exchange.requestHeaders.getFirst("Authorization")
            requestedUpgradeHeaders += exchange.requestHeaders.getFirst("Upgrade")
            val status = handler(requestCount.incrementAndGet())
            exchange.sendResponseHeaders(status, -1)
            exchange.close()
        }
        httpServer.start()
        server = httpServer
        return "http://localhost:${httpServer.address.port}"
    }

    private fun exporterFor(endpoint: String) =
        HttpExporter(
            endpoint = endpoint,
            transport = transport(),
            maxAttempts = 5,
            initialBackoff = Duration.ofMillis(1),
            maxBackoff = Duration.ofMillis(10),
        )

    @Test
    fun `sends HTTP 1_1 without offering an h2c upgrade`() {
        val endpoint = startServer { 202 }
        val batch = DeltaBatch(ResourceAttributes("checkout", "1.0.0", "i-1", "test", "run-1"), emptyList())

        HttpExporter(endpoint = endpoint, transport = transport()).exportDeltaBatch(batch)

        assertEquals(listOf<String?>(null), requestedUpgradeHeaders)
    }

    @Test
    fun `posts a delta batch to the deltas endpoint`() {
        val endpoint = startServer { 202 }
        val exporter = exporterFor(endpoint)
        val batch = DeltaBatch(ResourceAttributes("checkout", "1.0.0", "i-1", "test", "run-1"), emptyList())

        exporter.exportDeltaBatch(batch)

        assertEquals(1, requestCount.get())
        assertEquals(listOf("/v1/otherlode/deltas"), requestedPaths)
    }

    @Test
    fun `posts a manifest to the manifest endpoint`() {
        val endpoint = startServer { 202 }
        val exporter = exporterFor(endpoint)
        val manifest = ProbeManifest(ResourceAttributes("checkout", "1.0.0", "", null, "run-1"), emptyList())

        exporter.exportManifest(manifest)

        assertEquals(listOf("/v1/otherlode/manifest"), requestedPaths)
    }

    @Test
    fun `posts a static baseline to the static-baseline endpoint`() {
        val endpoint = startServer { 202 }
        val exporter = exporterFor(endpoint)
        val baseline =
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "i-1", "test", "run-1"),
                declaredClasses = emptyList(),
                scannedAt = 1000L,
            )

        exporter.exportStaticBaseline(baseline)

        assertEquals(listOf("/v1/otherlode/static-baseline"), requestedPaths)
    }

    @Test
    fun `posts a class listing to the class-listing endpoint`() {
        val endpoint = startServer { 202 }
        val exporter = exporterFor(endpoint)
        val listing =
            ClassListing(
                resource = ResourceAttributes("checkout", "1.0.0", "i-1", "test", "run-1"),
                classNames = listOf("com.acme.A", "com.acme.B"),
                includeRules = IncludeRules(listOf("com.acme")),
                listedAt = 1000L,
            )

        exporter.exportClassListing(listing)

        assertEquals(listOf("/v1/otherlode/class-listing"), requestedPaths)
    }

    @Test
    fun `retries a transient server error and succeeds once the server recovers`() {
        val endpoint = startServer { requestNumber -> if (requestNumber < 3) 503 else 202 }
        val exporter = exporterFor(endpoint)

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList()))

        assertEquals(3, requestCount.get())
    }

    @Test
    fun `gives up after exhausting retries and propagates the failure`() {
        val endpoint = startServer { 503 }
        val exporter = exporterFor(endpoint)

        assertFailsWith<Exception> {
            exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList()))
        }
        assertEquals(5, requestCount.get())
    }

    @Test
    fun `a per-request timeout bounds how long a hung collector can block a flush`() {
        val socket = ServerSocket(0)
        rawSocket = socket
        thread(isDaemon = true) {
            try {
                while (!socket.isClosed) socket.accept()
            } catch (_: IOException) {
            }
        }
        val endpoint = "http://localhost:${socket.localPort}"
        val exporter =
            HttpExporter(
                endpoint = endpoint,
                transport = transport(),
                maxAttempts = 2,
                initialBackoff = Duration.ofMillis(1),
                maxBackoff = Duration.ofMillis(1),
                requestTimeout = Duration.ofMillis(200),
            )

        val elapsed =
            measureTimeMillis {
                assertFailsWith<Exception> {
                    exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList()))
                }
            }

        assertTrue(elapsed < 5_000, "expected the request timeout to bound the failure, took ${elapsed}ms")
    }

    private val stalledBodyConnections = mutableListOf<java.net.Socket>()

    private fun startStalledBodyServer(): ServerSocket {
        val socket = ServerSocket(0)
        rawSocket = socket
        thread(isDaemon = true) {
            try {
                while (!socket.isClosed) {
                    val connection = socket.accept()
                    synchronized(stalledBodyConnections) { stalledBodyConnections += connection }
                    connection.getOutputStream().write("HTTP/1.1 202 Accepted\r\nContent-Length: 10\r\n\r\n".toByteArray())
                    connection.getOutputStream().flush()
                }
            } catch (_: IOException) {
            }
        }
        return socket
    }

    private fun closeStalledBodyServer(socket: ServerSocket) {
        synchronized(stalledBodyConnections) { stalledBodyConnections.forEach { it.close() } }
        socket.close()
    }

    @Test
    @Timeout(value = 40, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `a request timeout also bounds a response whose headers arrive and whose body stalls`() {
        val socket = startStalledBodyServer()
        val exporter =
            HttpExporter(
                endpoint = "http://localhost:${socket.localPort}",
                transport = transport(),
                maxAttempts = 1,
                requestTimeout = Duration.ofSeconds(1),
            )

        try {
            val elapsed =
                measureTimeMillis {
                    assertFailsWith<Exception> {
                        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList()))
                    }
                }

            assertTrue(elapsed < 8_000, "expected the request timeout to bound the failure, took ${elapsed}ms")
        } finally {
            closeStalledBodyServer(socket)
        }
    }

    @Test
    @Timeout(value = 40, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `a stalled response body is retried and each attempt is bounded by the request timeout`() {
        val socket = startStalledBodyServer()
        val exporter =
            HttpExporter(
                endpoint = "http://localhost:${socket.localPort}",
                transport = transport(),
                maxAttempts = 3,
                initialBackoff = Duration.ofMillis(1),
                maxBackoff = Duration.ofMillis(10),
                requestTimeout = Duration.ofMillis(500),
            )

        try {
            val elapsed =
                measureTimeMillis {
                    assertFailsWith<Exception> {
                        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList()))
                    }
                }

            assertEquals(3, synchronized(stalledBodyConnections) { stalledBodyConnections.size })
            assertTrue(elapsed in 1_400..8_000, "expected three bounded attempts, took ${elapsed}ms")
        } finally {
            closeStalledBodyServer(socket)
        }
    }

    @Test
    fun `a 400 is not retried, since resending the same bytes cannot change the answer`() {
        val endpoint = startServer { 400 }
        val exporter = exporterFor(endpoint)

        val failure =
            assertFailsWith<ExportFailedException> {
                exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList()))
            }

        assertEquals(1, requestCount.get())
        assertEquals(400, failure.statusCode)
    }

    @Test
    fun `a 404 and a 413 are not retried either`() {
        for (status in listOf(404, 413)) {
            requestCount.set(0)
            val endpoint = startServer { status }
            val exporter = exporterFor(endpoint)

            assertFailsWith<ExportFailedException> {
                exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList()))
            }

            assertEquals(1, requestCount.get(), "status $status should fail fast")
            server?.stop(0)
        }
    }

    private val emptyBatch = DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList())

    @Test
    fun `a 4xx the exporter does not retry is flagged as a refusal`() {
        for (status in listOf(400, 401, 403, 404, 413, 422)) {
            requestCount.set(0)
            val endpoint = startServer { status }

            val failure = assertFailsWith<ExportFailedException> { exporterFor(endpoint).exportDeltaBatch(emptyBatch) }

            assertTrue(failure.refused, "status $status")
            assertEquals(status, failure.statusCode)
            server?.stop(0)
        }
    }

    @Test
    fun `a retryable status that failed on every attempt is not a refusal`() {
        for (status in listOf(503, 429, 408)) {
            requestCount.set(0)
            val endpoint = startServer { status }

            val failure = assertFailsWith<ExportFailedException> { exporterFor(endpoint).exportDeltaBatch(emptyBatch) }

            assertEquals(5, requestCount.get(), "status $status")
            assertEquals(status, failure.statusCode)
            assertFalse(failure.refused, "status $status")
            server?.stop(0)
        }
    }

    @Test
    fun `a redirect is not a refusal`() {
        val endpoint = startServer { 302 }

        val failure = assertFailsWith<ExportFailedException> { exporterFor(endpoint).exportDeltaBatch(emptyBatch) }

        assertEquals(302, failure.statusCode)
        assertFalse(failure.refused)
    }

    @Test
    fun `a redirect takes neither the payload nor the token to another address`() {
        val elsewhere = AtomicInteger()
        val other = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        other.createContext("/") { exchange ->
            elsewhere.incrementAndGet()
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        other.start()
        try {
            for (status in listOf(301, 302, 303, 307, 308)) {
                val first = HttpServer.create(InetSocketAddress("localhost", 0), 0)
                first.createContext("/") { exchange ->
                    exchange.responseHeaders.add("Location", "http://localhost:${other.address.port}/v1/otherlode/deltas")
                    exchange.sendResponseHeaders(status, -1)
                    exchange.close()
                }
                first.start()
                try {
                    val exporter =
                        HttpExporter(
                            endpoint = "http://localhost:${first.address.port}",
                            transport = transport(),
                            authToken = "secret-token",
                        )

                    val failure = assertFailsWith<ExportFailedException> { exporter.exportDeltaBatch(emptyBatch) }

                    assertEquals(status, failure.statusCode)
                } finally {
                    first.stop(0)
                }
            }
            assertEquals(0, elsewhere.get())
        } finally {
            other.stop(0)
        }
    }

    @Test
    fun `a connection dropped with no answer is one attempt, not a request sent twice`() {
        val socket = ServerSocket(0)
        rawSocket = socket
        val connections = AtomicInteger()
        thread(isDaemon = true) {
            try {
                while (!socket.isClosed) {
                    socket.accept().use {
                        connections.incrementAndGet()
                        it.getInputStream().read()
                    }
                }
            } catch (_: IOException) {
            }
        }
        val exporter = HttpExporter(endpoint = "http://localhost:${socket.localPort}", transport = transport(), maxAttempts = 1)

        assertIs<IOException>(assertFailsWith<ExportFailedException> { exporter.exportDeltaBatch(emptyBatch) }.cause)

        assertEquals(1, connections.get())
    }

    @Test
    fun `a connection failure names the address it sent to and is not a refusal`() {
        val closed = ServerSocket(0).use { it.localPort }
        val exporter =
            HttpExporter(
                endpoint = "http://localhost:$closed",
                transport = transport(),
                maxAttempts = 2,
                initialBackoff = Duration.ofMillis(1),
                maxBackoff = Duration.ofMillis(1),
            )

        val thrown = assertFailsWith<ExportFailedException> { exporter.exportDeltaBatch(emptyBatch) }

        assertFalse(thrown.refused)
        assertNull(thrown.statusCode)
        assertIs<ConnectException>(thrown.cause)
        assertEquals("otherlode: sending to http://localhost:$closed/v1/otherlode/deltas failed, java.net.ConnectException", thrown.message)
    }

    @Test
    fun `a 408 and a 429 are retried like a server error`() {
        for (status in listOf(408, 429)) {
            requestCount.set(0)
            val endpoint = startServer { requestNumber -> if (requestNumber < 3) status else 202 }
            val exporter = exporterFor(endpoint)

            exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList()))

            assertEquals(3, requestCount.get(), "status $status should be retried")
            server?.stop(0)
        }
    }

    @Test
    fun `a bearer token is sent on every export method when configured`() {
        val endpoint = startServer { 202 }
        val exporter =
            HttpExporter(
                endpoint = endpoint,
                transport = transport(),
                authToken = "secret-token",
                maxAttempts = 5,
                initialBackoff = Duration.ofMillis(1),
                maxBackoff = Duration.ofMillis(10),
            )

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", "1.0.0", "i-1", "test", "run-1"), emptyList()))
        exporter.exportManifest(ProbeManifest(ResourceAttributes("checkout", "1.0.0", "", null, "run-1"), emptyList()))
        exporter.exportStaticBaseline(
            StaticBaseline(
                resource = ResourceAttributes("checkout", "1.0.0", "i-1", "test", "run-1"),
                declaredClasses = emptyList(),
                scannedAt = 1000L,
            ),
        )

        assertEquals(listOf<String?>("Bearer secret-token", "Bearer secret-token", "Bearer secret-token"), requestedAuthHeaders)
    }

    @Test
    fun `a token the request builder refuses fails the send without the token in the message or the cause chain`() {
        val exporter =
            HttpExporter(
                endpoint = "http://localhost:1",
                transport = transport(),
                authToken = "tok\u0001marker\u200B",
                maxAttempts = 5,
                initialBackoff = Duration.ofSeconds(30),
                maxBackoff = Duration.ofSeconds(30),
            )

        val started = System.nanoTime()
        val failure = assertFailsWith<ExportFailedException> { exporter.exportDeltaBatch(emptyBatch) }
        assertTrue(Duration.ofNanos(System.nanoTime() - started) < Duration.ofSeconds(10), "the send retried")

        assertTrue(failure.message.orEmpty().contains("Authorization"), "${failure.message}")
        var cause: Throwable? = failure
        while (cause != null) {
            assertFalse(cause.message.orEmpty().contains("marker"), "$cause")
            cause = cause.cause
        }
        assertEquals(null, failure.cause)
    }

    @Test
    fun `a malformed status line fails the send with printable ASCII only and the exception class`() {
        val socket = ServerSocket(0)
        rawSocket = socket
        val connections = AtomicInteger()
        val statusLine = "HTTP/1.1 2\u001b[31mX\u0007\u007f\u009b OK\u0000" + "x".repeat(300) + "\r\n\r\n"
        thread(isDaemon = true) {
            try {
                while (!socket.isClosed) {
                    socket.accept().use { connection ->
                        connections.incrementAndGet()
                        val input = connection.getInputStream()
                        val seen = StringBuilder()
                        while (!seen.endsWith("\r\n\r\n")) {
                            val next = input.read()
                            if (next < 0) break
                            seen.append(next.toChar())
                        }
                        val length =
                            Regex("(?i)content-length: *(\\d+)")
                                .find(seen)
                                ?.groupValues
                                ?.get(1)
                                ?.toInt() ?: 0
                        input.readNBytes(length)
                        connection.getOutputStream().write(statusLine.toByteArray(Charsets.ISO_8859_1))
                        connection.getOutputStream().flush()
                    }
                }
            } catch (_: IOException) {
            }
        }
        val exporter =
            HttpExporter(
                endpoint = "http://localhost:${socket.localPort}",
                transport = transport(),
                maxAttempts = 2,
                initialBackoff = Duration.ofMillis(1),
                maxBackoff = Duration.ofMillis(1),
            )

        val failure = assertFailsWith<ExportFailedException> { exporter.exportDeltaBatch(emptyBatch) }

        assertTrue(failure.message.orEmpty().contains("ProtocolException"), "${failure.message}")
        assertEquals(
            200,
            failure.message
                .orEmpty()
                .substringAfter("ProtocolException: ")
                .length,
            "${failure.message}",
        )
        assertEquals(false, failure.refused)
        assertEquals(2, connections.get())
        var cause: Throwable? = failure
        while (cause != null) {
            for (text in listOf(cause.message.orEmpty(), cause.toString())) {
                assertTrue(text.all { it in ' '..'~' }, "non-printable char in $text")
            }
            cause = cause.cause
        }
        assertEquals(null, failure.cause)
    }

    @Test
    fun `no Authorization header is sent when no token is configured`() {
        val endpoint = startServer { 202 }
        val exporter = exporterFor(endpoint)

        exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList()))

        assertEquals(listOf<String?>(null), requestedAuthHeaders)
    }

    @Test
    fun `a 401 is not retried, since resending with the same token cannot change the answer`() {
        val endpoint = startServer { 401 }
        val exporter = exporterFor(endpoint)

        val failure =
            assertFailsWith<ExportFailedException> {
                exporter.exportDeltaBatch(DeltaBatch(ResourceAttributes("checkout", null, "i-1", null, "run-1"), emptyList()))
            }

        assertEquals(1, requestCount.get())
        assertEquals(401, failure.statusCode)
    }

    @Test
    fun `constructing an exporter builds no client, and the first export builds it once`() {
        val endpoint = startServer { 202 }
        val built = AtomicInteger()
        val client = lazy { built.incrementAndGet().let { transport().value } }
        val exporter = HttpExporter(endpoint = endpoint, transport = client)
        assertEquals(0, built.get())

        val batch = DeltaBatch(ResourceAttributes("checkout", "1.0.0", "i-1", "test", "run-1"), emptyList())
        exporter.exportDeltaBatch(batch)
        exporter.exportDeltaBatch(batch)

        assertEquals(1, built.get())
    }

    @Test
    fun `two exporters sharing one lazy client build one client between them`() {
        val endpoint = startServer { 202 }
        val built = AtomicInteger()
        val client = lazy { built.incrementAndGet().let { transport().value } }
        val first = HttpExporter(endpoint = endpoint, transport = client)
        val second = HttpExporter(endpoint = endpoint, transport = client, maxAttempts = 1)
        val batch = DeltaBatch(ResourceAttributes("checkout", "1.0.0", "i-1", "test", "run-1"), emptyList())

        first.exportDeltaBatch(batch)
        second.exportDeltaBatch(batch)

        assertEquals(1, built.get())
        assertEquals(2, requestCount.get())
    }
}
