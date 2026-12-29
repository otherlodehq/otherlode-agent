package dev.otherlode

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.spi.ToolProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val MAIN =
    """
    package shop;
    public class Main {
        public static void main(String[] args) throws Exception {
            Thread.sleep(2500);
            System.out.println("done");
        }
    }
    """

class UnsafeWarningTest {
    @TempDir
    lateinit var directory: File

    @Test
    fun `the agent starts and exports on JDK 25 without a warning about sun_misc_Unsafe`() {
        val source = File(directory, "Main.java").apply { writeText(MAIN) }
        val compiled =
            ToolProvider
                .findFirst("javac")
                .get()
                .run(System.out, System.err, "--release", "17", "-d", directory.path, source.path)
        assertEquals(0, compiled)
        val received = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            received.incrementAndGet()
            exchange.sendResponseHeaders(202, -1)
            exchange.close()
        }
        server.start()
        try {
            val java = File(checkNotNull(System.getProperty("otherlode.test.jdk25.home")), "bin/java")
            val agent =
                "-javaagent:${System.getProperty("otherlode.agent.shadedJar")}=includePackages=shop,flushIntervalSeconds=1," +
                    "exportUrl=http://127.0.0.1:${server.address.port}"
            val output = File(directory, "output.log")
            val builder = ProcessBuilder(java.path, agent, "-cp", directory.path, "shop.Main")
            builder.environment().keys.removeIf { it.startsWith("OTHERLODE_") || it.startsWith("OTEL_") || it.contains("JAVA_") }
            val process = builder.redirectErrorStream(true).redirectOutput(output).start()
            if (!process.waitFor(60, TimeUnit.SECONDS)) process.destroyForcibly().waitFor()
            val text = output.readText()
            assertEquals(0, process.exitValue(), text)
            assertTrue("done" in text && received.get() > 0, "${received.get()} payloads. Output:\n$text")
            assertFalse("sun.misc.Unsafe" in text, text)
        } finally {
            server.stop(0)
        }
    }
}
