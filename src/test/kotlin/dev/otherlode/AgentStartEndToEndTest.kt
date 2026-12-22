package dev.otherlode

import dev.otherlode.instrumentation.AgentReceiver
import dev.otherlode.shutdown.ForkedShutdownApp
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PACKAGE = "agentstart"

private val APP_SOURCE =
    """
    package agentstart;

    import java.io.InputStream;

    public class App {
        static class BaselessLoader extends ClassLoader {
            BaselessLoader() {
                super(App.class.getClassLoader());
            }

            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.equals("agentstart.Base")) throw new ClassNotFoundException(name);
                if (!name.equals("agentstart.Orphan")) return super.loadClass(name, resolve);
                try (InputStream in = getResourceAsStream("agentstart/Orphan.class")) {
                    byte[] bytes = in.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (java.io.IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        }

        public static void main(String[] args) throws Exception {
            try {
                new BaselessLoader().loadClass("agentstart.Orphan");
            } catch (NoClassDefFoundError e) {
                System.out.println("Orphan was not defined");
            }
            Thread.sleep(Long.parseLong(args[0]));
        }
    }
    """.trimIndent()

class AgentStartEndToEndTest {
    private val app = ForkedShutdownApp()

    @AfterTest
    fun cleanUp() = app.close()

    private fun run(
        receiver: AgentReceiver,
        sleepMillis: Long,
    ) {
        app.compile(
            "agentstart/App.java" to APP_SOURCE,
            "agentstart/Base.java" to "package agentstart; class Base { }",
            "agentstart/Orphan.java" to "package agentstart; class Orphan extends Base { void neverRuns() { } }",
        )
        val options = "serviceName=agent-start,includePackages=$PACKAGE,flushIntervalSeconds=1,exportUrl=${receiver.endpoint}"
        val run = app.run("$PACKAGE.App", options, "$sleepMillis")
        assertEquals(0, run.exitCode, run.output)
        assertTrue("Orphan was not defined" in run.output, run.output)
        assertEquals(emptyList(), receiver.failures.toList())
    }

    @Test
    fun `a class the JVM never defines has no probes and is named as failed`() {
        AgentReceiver().use { receiver ->
            run(receiver, sleepMillis = 3_000)

            val probed = receiver.manifests.flatMap { it.probes }.map { it.className }.toSet()
            assertTrue("$PACKAGE.App" in probed, "$probed")
            assertTrue("$PACKAGE.Orphan" !in probed, "$probed")
            assertEquals(listOf("$PACKAGE.Orphan"), receiver.manifests.flatMap { it.failedClasses }.map { it.className })
        }
    }

    @Test
    fun `a run says it is starting at first and stops saying it once class loading has settled`() {
        AgentReceiver().use { receiver ->
            run(receiver, sleepMillis = 12_000)

            assertTrue(receiver.manifests.first().starting)
            assertTrue(receiver.batches.first().starting)
            assertTrue(receiver.batches.any { !it.starting }, "every one of ${receiver.batches.size} batches said starting")
        }
    }
}
