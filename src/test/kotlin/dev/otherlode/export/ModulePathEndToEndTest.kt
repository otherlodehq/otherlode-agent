package dev.otherlode.export

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.spi.ToolProvider
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

private const val PASSWORD = "changeit"
private const val PROCESS_TIMEOUT_SECONDS = 120L

private const val MODULE_INFO = "module app.shop { }"

private val MAIN =
    """
    package shop;

    public class Main {
        static int priced(int amount) {
            return amount + 1;
        }

        public static void main(String[] args) throws Exception {
            System.out.println("java.net.http " + ModuleLayer.boot().findModule("java.net.http").isPresent());
            System.out.println("priced " + priced(41));
            Thread.sleep(2500);
        }
    }
    """.trimIndent()

class ModulePathEndToEndTest {
    @TempDir
    lateinit var directory: File

    private val javaHome = System.getProperty("java.home")
    private val deltas = CopyOnWriteArrayList<DeltaBatch>()
    private val manifests = CopyOnWriteArrayList<ProbeManifest>()
    private val tokens = CopyOnWriteArrayList<String?>()

    private fun tool(
        name: String,
        vararg args: String,
    ) {
        val output = StringWriter()
        val writer = PrintWriter(output)
        check(ToolProvider.findFirst(name).get().run(writer, writer, *args) == 0) { "$name failed: $output" }
    }

    private fun compiledModule(): File {
        val source = File(directory, "src").apply { mkdirs() }
        val classes = File(directory, "app.shop")
        val moduleInfo = File(source, "module-info.java").apply { writeText(MODULE_INFO) }
        val main = File(source, "Main.java").apply { writeText(MAIN) }
        tool("javac", "-d", classes.path, moduleInfo.path, main.path)
        return classes
    }

    private fun answer(exchange: com.sun.net.httpserver.HttpExchange) {
        val body = exchange.requestBody.readBytes()
        tokens += exchange.requestHeaders.getFirst("Authorization")
        when (exchange.requestURI.path) {
            "/v1/otherlode/deltas" -> deltas += ProtoPayloadCodec.decodeDeltaBatch(body)
            "/v1/otherlode/manifest" -> manifests += ProtoPayloadCodec.decodeProbeManifest(body)
        }
        exchange.sendResponseHeaders(202, -1)
        exchange.close()
    }

    private fun runApp(
        java: File,
        exportUrl: String,
        jvmOptions: List<String>,
        agentOptions: String = "",
    ): String {
        val agentJar = checkNotNull(System.getProperty("otherlode.agent.shadedJar")) { "otherlode.agent.shadedJar is not set" }
        val agent = "-javaagent:$agentJar=serviceName=module-path,includePackages=shop,flushIntervalSeconds=1,exportUrl=$exportUrl$agentOptions"
        val output = File(directory, "output.log")
        val builder = ProcessBuilder(listOf(java.path) + jvmOptions + listOf(agent, "-m", "app.shop/shop.Main"))
        builder.environment().keys.removeIf { it.startsWith("OTHERLODE_") || it.startsWith("OTEL_") || it.contains("JAVA_") }
        val process = builder.redirectErrorStream(true).redirectOutput(output).start()
        if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            fail("did not exit within $PROCESS_TIMEOUT_SECONDS seconds. Output:\n${output.readText()}")
        }
        val text = output.readText()
        assertEquals(0, process.exitValue(), text)
        assertTrue("java.net.http false" in text, "the module must be absent for this test to mean anything. Output:\n$text")
        assertTrue("priced 42" in text, text)
        return text
    }

    private fun assertCounted(output: String) {
        val probes = manifests.flatMap { it.probes }.associateBy { it.classId to it.probeIndex }
        val hits = deltas.flatMap { it.deltas }.filter { it.hitsTotal > 0 }.mapNotNull { probes[it.classId to it.probeIndex]?.methodName }
        assertTrue("priced" in hits, "hit methods: $hits. Output:\n$output")
    }

    private fun <T> withCollector(block: (String) -> T): T {
        val server =
            com.sun.net.httpserver.HttpServer
                .create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/", ::answer)
        server.start()
        try {
            return block("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    private val javaCommand = File(javaHome, "bin/java")

    @Test
    fun `an application on the module path that does not need the JDK's HTTP client is counted`() {
        val module = compiledModule()
        withCollector { endpoint -> assertCounted(runApp(javaCommand, endpoint, listOf("-p", module.path))) }
    }

    @Test
    fun `a linked image without the JDK's HTTP client is counted`() {
        assumeTrue(File(javaHome, "jmods").isDirectory, "this JDK ships no jmods to link")
        val module = compiledModule()
        val image = File(directory, "image")
        tool(
            "jlink",
            "--module-path",
            "${File(javaHome, "jmods").path}${File.pathSeparator}${module.path}",
            "--add-modules",
            "app.shop,java.instrument",
            "--output",
            image.path,
        )
        withCollector { endpoint -> assertCounted(runApp(File(image, "bin/java"), endpoint, emptyList())) }
    }

    private fun keyStore(): File {
        val file = File(directory, "localhost.p12")
        val command =
            listOf(File(javaHome, "bin/keytool").path, "-genkeypair", "-alias", "a", "-keyalg", "RSA", "-dname", "CN=localhost") +
                listOf("-ext", "SAN=dns:localhost", "-storetype", "PKCS12", "-keystore", file.path, "-storepass", PASSWORD)
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { output }
        return file
    }

    @Test
    fun `on the module path the agent uses the JVM's truststore and proxy settings, and the proxy sees no token`() {
        val module = compiledModule()
        val keys = keyStore()
        val store = KeyStore.getInstance("PKCS12").apply { keys.inputStream().use { load(it, PASSWORD.toCharArray()) } }
        val keyManagers = KeyManagerFactory.getInstance("PKIX").apply { init(store, PASSWORD.toCharArray()) }.keyManagers
        val collector = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        collector.httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(keyManagers, null, null) })
        collector.createContext("/", ::answer)
        collector.start()
        val tunnels = CopyOnWriteArrayList<String>()
        val proxy = ServerSocket(0)
        thread(isDaemon = true) {
            while (!proxy.isClosed) {
                val connection = runCatching { proxy.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { tunnel(connection, collector.address.port, tunnels) } }
            }
        }
        try {
            val output =
                runApp(
                    javaCommand,
                    "https://localhost:${collector.address.port}",
                    listOf(
                        "-p",
                        module.path,
                        "-Djavax.net.ssl.trustStore=${keys.path}",
                        "-Djavax.net.ssl.trustStorePassword=$PASSWORD",
                        "-Dhttps.proxyHost=127.0.0.1",
                        "-Dhttps.proxyPort=${proxy.localPort}",
                        "-Dhttp.nonProxyHosts=",
                    ),
                    ",authToken=secret-token",
                )

            assertCounted(output)
            assertEquals(setOf<String?>("Bearer secret-token"), tokens.toSet())
            assertTrue(tunnels.isNotEmpty(), output)
            assertTrue(tunnels.all { it.startsWith("CONNECT localhost:${collector.address.port} HTTP/1.1\r\n") }, "$tunnels")
            assertFalse(tunnels.any { "secret-token" in it }, "$tunnels")
        } finally {
            proxy.close()
            collector.stop(0)
        }
    }

    private fun tunnel(
        connection: Socket,
        target: Int,
        heads: MutableList<String>,
    ) {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) head.append(connection.getInputStream().read().also { check(it >= 0) }.toChar())
        heads += head.toString()
        connection.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".toByteArray())
        val upstream = Socket("127.0.0.1", target)
        thread(isDaemon = true) {
            runCatching { upstream.getInputStream().transferTo(connection.getOutputStream()) }
            connection.close()
        }
        connection.getInputStream().transferTo(upstream.getOutputStream())
        upstream.close()
    }
}
