package dev.otherlode.export

import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.security.KeyStore
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val PASSWORD = "changeit"

class SocketHttpTransportTest {
    private val closeables = CopyOnWriteArrayList<AutoCloseable>()

    @AfterTest
    fun tearDown() {
        closeables.forEach { runCatching { it.close() } }
    }

    private class Received(
        val head: List<String>,
        val body: ByteArray,
    )

    private val received = CopyOnWriteArrayList<Received>()

    private fun readHead(input: InputStream): List<String> {
        val seen = StringBuilder()
        while (!seen.endsWith("\r\n\r\n")) {
            val next = input.read()
            if (next < 0) break
            seen.append(next.toChar())
        }
        return seen.split("\r\n").filter { it.isNotEmpty() }
    }

    private fun readRequest(connection: Socket): Received {
        val input = connection.getInputStream()
        val head = readHead(input)
        val length = head.firstOrNull { it.startsWith("Content-Length: ") }?.substringAfter(": ")?.toInt() ?: 0
        return Received(head, input.readNBytes(length)).also { received += it }
    }

    private fun serve(answer: (Socket) -> Unit): Int {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        closeables += server
        thread(isDaemon = true) {
            try {
                while (true) {
                    val connection = server.accept()
                    closeables += connection
                    thread(isDaemon = true) { runCatching { answer(connection) } }
                }
            } catch (_: IOException) {
            }
        }
        return server.localPort
    }

    private fun answering(response: String): Int =
        serve { connection ->
            readRequest(connection)
            connection.getOutputStream().write(response.toByteArray(Charsets.ISO_8859_1))
            connection.close()
        }

    private fun transport(
        proxy: Proxy = Proxy.NO_PROXY,
        ssl: () -> SSLContext = SSLContext::getDefault,
    ) = SocketHttpTransport(
        Duration.ofSeconds(5),
        {
            object : ProxySelector() {
                override fun select(uri: URI) = listOf(proxy)

                override fun connectFailed(
                    uri: URI,
                    address: SocketAddress,
                    failure: IOException,
                ) = Unit
            }
        },
        ssl,
    )

    private fun SocketHttpTransport.send(
        url: String,
        headers: List<Pair<String, String>> = emptyList(),
        body: ByteArray = "hello".toByteArray(),
        timeout: Duration = Duration.ofSeconds(20),
    ): HttpReply = post(URI.create(url), headers, body, timeout)

    @Test
    fun `writes one HTTP 1_1 request with its headers and its whole body`() {
        val port = answering("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n")
        val body = ByteArray(200_000) { it.toByte() }

        val reply = transport().send("http://127.0.0.1:$port/v1/x?y=1", listOf("Authorization" to "Bearer t"), body)

        assertEquals(202, reply.status)
        val request = received.single()
        assertEquals(
            listOf(
                "POST /v1/x?y=1 HTTP/1.1",
                "Host: 127.0.0.1:$port",
                "Connection: close",
                "Content-Length: 200000",
                "User-Agent: Java-http-client/${System.getProperty("java.version")}",
                "Authorization: Bearer t",
            ),
            request.head,
        )
        assertTrue(body.contentEquals(request.body))
    }

    @Test
    fun `reads each way a response can end`() {
        val responses =
            listOf(
                "HTTP/1.1 202 Accepted\r\nContent-Length: 3\r\n\r\nabc",
                "HTTP/1.1 202 Accepted\r\nTransfer-Encoding: chunked\r\n\r\n3;ext=1\r\nabc\r\n0\r\nTrailer: 1\r\n\r\n",
                "HTTP/1.1 202 Accepted\r\n\r\nuntil the end",
                "HTTP/1.0 202\r\n\r\n",
                "HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 103 Early Hints\r\nLink: a\r\n\r\nHTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n",
                "HTTP/1.1 202 Accepted\nContent-Length: 0\n\n",
            )
        for (response in responses) {
            assertEquals(202, transport().send("http://127.0.0.1:${answering(response)}/").status, response)
        }
    }

    @Test
    fun `a 204 ends at its headers on a connection the server keeps open`() {
        val port =
            serve { connection ->
                readRequest(connection)
                connection.getOutputStream().write("HTTP/1.1 204 No Content\r\n\r\n".toByteArray())
            }

        assertEquals(204, transport().send("http://127.0.0.1:$port/", timeout = Duration.ofSeconds(5)).status)
    }

    @Test
    fun `finds a header in any letter case and every value of a repeated one`() {
        val reply =
            transport().send(
                "http://127.0.0.1:${answering(
                    "HTTP/1.1 202 Accepted\r\nretry-AFTER:  1 \r\notherlode-notice: a\r\nOtherlode-Notice: b\r\nContent-Length: 0\r\n\r\n",
                )}/",
            )

        assertEquals("1", reply.header("Retry-After"))
        assertEquals(listOf("a", "b"), reply.headers("Otherlode-Notice"))
        assertEquals(null, reply.header("Missing"))
    }

    @Test
    fun `a response cut short is a failure`() {
        val responses =
            listOf(
                "",
                "HTTP/1.1 202 Acc",
                "HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n",
                "HTTP/1.1 202 Accepted\r\nContent-Length: 10\r\n\r\nabc",
                "HTTP/1.1 202 Accepted\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nab",
                "HTTP/1.1 202 Accepted\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n",
            )
        for (response in responses) {
            assertFailsWith<IOException>(response) { transport().send("http://127.0.0.1:${answering(response)}/") }
        }
    }

    @Test
    fun `a malformed or endless response head is a protocol failure`() {
        val responses =
            listOf(
                "SSH-2.0-OpenSSH_9.6\r\n",
                "HTTP/1.1 20 Accepted\r\n\r\n",
                "HTTP/1.1 202 Accepted\r\nno colon\r\n\r\n",
                "HTTP/1.1 202 Accepted\r\nContent-Length: -4\r\n\r\n",
                "HTTP/1.1 202 Accepted\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n",
                "HTTP/1.1 202 Accepted\r\nX: " + "x".repeat(300_000) + "\r\n\r\n",
                "HTTP/1.1 100 Continue\r\n\r\n".repeat(50),
            )
        for (response in responses) {
            assertFailsWith<ProtocolException>(response.take(60)) { transport().send("http://127.0.0.1:${answering(response)}/") }
        }
    }

    @Test
    fun `an answer sent before the body was read is the answer`() {
        val port =
            serve { connection ->
                readHead(connection.getInputStream())
                connection.getOutputStream().write("HTTP/1.1 413 Too Large\r\nContent-Length: 0\r\n\r\n".toByteArray())
                connection.close()
            }

        repeat(5) {
            assertEquals(413, transport().send("http://127.0.0.1:$port/", body = ByteArray(20_000_000)).status)
        }
    }

    @Test
    fun `a success sent before the body was read is a failure`() {
        val port =
            serve { connection ->
                readHead(connection.getInputStream())
                connection.getOutputStream().write("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n".toByteArray())
                connection.close()
            }

        repeat(5) {
            assertFailsWith<IOException> { transport().send("http://127.0.0.1:$port/", body = ByteArray(20_000_000)) }
        }
    }

    @Test
    fun `a header value that could end its line is refused`() {
        for (char in listOf('\r', '\n', '\u0000', '\u007f', '\u0100')) {
            assertFailsWith<HeaderRefusedException>("U+%04X".format(char.code)) {
                transport().send("http://127.0.0.1:1/", listOf("Authorization" to "Bearer a${char}X-Other: b"))
            }
        }
    }

    @Test
    fun `a request in flight does not keep the JVM running`() {
        val port = serve { readRequest(it) }
        val sender = thread(isDaemon = true) { runCatching { transport().send("http://127.0.0.1:$port/") } }
        while (received.isEmpty()) Thread.sleep(5)

        val workers = Thread.getAllStackTraces().keys.filter { it.name == "otherlode-http" }

        assertTrue(workers.isNotEmpty() && workers.all { it.isDaemon }, "$workers")
        sender.interrupt()
    }

    @Test
    fun `reads the default proxy and TLS settings once`() {
        val keys = keyStore("localhost")
        val port = httpsServer(keys).address.port
        val reads = CopyOnWriteArrayList<String>()
        val transport =
            SocketHttpTransport(
                Duration.ofSeconds(5),
                {
                    reads += "proxy"
                    null
                },
                {
                    reads += "tls"
                    sslContext(null, keys)
                },
            )

        repeat(3) { assertEquals(202, transport.send("https://localhost:$port/").status) }

        assertEquals(listOf("proxy", "tls"), reads)
    }

    @Test
    fun `a SOCKS proxy is passed over`() {
        val port = answering("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n")

        assertEquals(202, transport(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 1))).send("http://127.0.0.1:$port/").status)
    }

    @Test
    fun `a JVM with the HTTP client module sends with it`() {
        assertTrue(HttpExporter.lazyTransport().value is JdkHttpTransport)
    }

    @Test
    fun `an exchange over its time fails and closes its connection`() {
        val closed = CopyOnWriteArrayList<Int>()
        val port =
            serve { connection ->
                readRequest(connection)
                closed += connection.getInputStream().read()
            }

        assertFailsWith<SocketTimeoutException> { transport().send("http://127.0.0.1:$port/", timeout = Duration.ofMillis(300)) }

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (closed.isEmpty() && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(listOf(-1), closed)
    }

    @Test
    fun `an interrupt ends the exchange and reaches the caller`() {
        val port = serve { readRequest(it) }
        val failures = CopyOnWriteArrayList<Throwable>()
        val sender =
            thread {
                try {
                    transport().send("http://127.0.0.1:$port/")
                } catch (e: Throwable) {
                    failures += e
                }
            }
        while (received.isEmpty()) Thread.sleep(5)

        sender.interrupt()
        sender.join(10_000)

        assertTrue(failures.single() is InterruptedException, "$failures")
    }

    @Test
    fun `a URL that is not http or https is refused`() {
        assertFailsWith<IllegalArgumentException> { transport().send("ftp://127.0.0.1/") }
        assertFailsWith<IllegalArgumentException> { transport().send("http:///path") }
    }

    @Test
    fun `an http URL goes to the proxy with its whole address`() {
        val port = answering("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n")
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", port))

        assertEquals(202, transport(proxy).send("http://collector.invalid/v1/x").status)

        assertEquals(listOf("POST http://collector.invalid/v1/x HTTP/1.1", "Host: collector.invalid"), received.single().head.take(2))
    }

    @Test
    fun `an http URL with an IPv6 address keeps its brackets`() {
        val port = answering("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\n\r\n")
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))

        transport(proxy).send("http://[::1]:4318/v1/x")

        assertEquals(listOf("POST http://[::1]:4318/v1/x HTTP/1.1", "Host: [::1]:4318"), received.single().head.take(2))
    }

    @TempDir
    lateinit var directory: File

    private fun keyStore(host: String): KeyStore {
        val file = File(directory, "$host.p12")
        val command =
            listOf(File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-alias", "a", "-keyalg", "RSA") +
                listOf("-dname", "CN=$host", "-ext", "SAN=dns:$host", "-storetype", "PKCS12", "-keystore", file.path) +
                listOf("-storepass", PASSWORD, "-validity", "2")
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { output }
        return KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, PASSWORD.toCharArray()) } }
    }

    private fun sslContext(
        keys: KeyStore?,
        trusted: KeyStore?,
    ): SSLContext {
        val keyManagers = keys?.let { store -> KeyManagerFactory.getInstance("PKIX").apply { init(store, PASSWORD.toCharArray()) }.keyManagers }
        val trustManagers =
            trusted?.let { store ->
                val anchors = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
                anchors.setCertificateEntry("a", store.getCertificate("a"))
                TrustManagerFactory.getInstance("PKIX").apply { init(anchors) }.trustManagers
            }
        return SSLContext.getInstance("TLS").apply { init(keyManagers, trustManagers, null) }
    }

    private val tokensSeen = CopyOnWriteArrayList<String?>()

    private fun httpsServer(keys: KeyStore): HttpServer {
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(sslContext(keys, null))
        server.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            tokensSeen += exchange.requestHeaders.getFirst("Authorization")
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        server.start()
        closeables += AutoCloseable { server.stop(0) }
        return server
    }

    private val token = listOf("Authorization" to "Bearer secret-token")

    @Test
    fun `https sends to a trusted certificate for the host and to no other`() {
        val localhost = keyStore("localhost")
        val elsewhere = keyStore("elsewhere.invalid")
        val port = httpsServer(localhost).address.port
        val wrongHostPort = httpsServer(elsewhere).address.port

        assertEquals(202, transport(ssl = { sslContext(null, localhost) }).send("https://localhost:$port/", token).status)
        assertEquals(listOf<String?>("Bearer secret-token"), tokensSeen)

        assertFailsWith<SSLException>("a certificate nothing trusts") {
            transport(ssl = { sslContext(null, elsewhere) }).send("https://localhost:$port/", token)
        }
        assertFailsWith<SSLException>("a trusted certificate for another host") {
            transport(ssl = { sslContext(null, elsewhere) }).send("https://localhost:$wrongHostPort/", token)
        }
        assertEquals(1, tokensSeen.size)
    }

    private fun tunnelTo(
        target: Int,
        answer: String,
    ): Proxy {
        val port =
            serve { connection ->
                received += Received(readHead(connection.getInputStream()), ByteArray(0))
                connection.getOutputStream().write(answer.toByteArray())
                if (" 200 " !in answer) return@serve connection.close()
                val upstream = Socket("127.0.0.1", target)
                closeables += upstream
                thread(isDaemon = true) { runCatching { upstream.getInputStream().transferTo(connection.getOutputStream()) } }
                connection.getInputStream().transferTo(upstream.getOutputStream())
            }
        return Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
    }

    @Test
    fun `an https URL goes through a tunnel, and the proxy never sees the token`() {
        val keys = keyStore("localhost")
        val port = httpsServer(keys).address.port
        val proxy = tunnelTo(port, "HTTP/1.1 200 Connection established\r\n\r\n")

        val reply = transport(proxy) { sslContext(null, keys) }.send("https://localhost:$port/", token)

        assertEquals(202, reply.status)
        assertEquals("CONNECT localhost:$port HTTP/1.1", received.single().head.first())
        assertFalse(received.single().head.any { "secret-token" in it }, "${received.single().head}")
        assertEquals(listOf<String?>("Bearer secret-token"), tokensSeen)
    }

    @Test
    fun `a proxy that refuses the tunnel is a failure, and one that wants a login answers 407`() {
        val refusing = tunnelTo(0, "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n")
        val failure = assertFailsWith<IOException> { transport(refusing).send("https://localhost:1/", token) }
        assertTrue("502" in failure.message.orEmpty(), "$failure")

        val asking = tunnelTo(0, "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic\r\n\r\n")
        assertEquals(407, transport(asking).send("https://localhost:1/", token).status)
    }
}
