package dev.otherlode.instrumentation.endpoints.otelbridge

import com.example.otelbridge.CleanupJob
import com.example.otelbridge.JobsResource
import dev.otherlode.export.ResourceAttributes
import org.glassfish.jersey.server.ResourceConfig
import org.glassfish.jersey.servlet.ServletContainer
import kotlin.test.Test
import kotlin.test.assertEquals

class RunnableClassTest {
    @Test
    fun `classes that implement Runnable have their methods and their JAX-RS endpoint counted`() {
        CleanupJob().run()
        TomcatApp("") { context ->
            context.servlet("jersey", ServletContainer(ResourceConfig(JobsResource::class.java)), "/*")
        }.use { app ->
            assertEquals(200, app.get("/jobs"))
        }

        val observed = observedEndpoints()
        val methodHits = methodHits()

        assertEquals(1L, methodHits["${CleanupJob::class.java.name}.run"], "$methodHits")
        assertEquals(1L, methodHits["${JobsResource::class.java.name}.jobs"], "$methodHits")
        assertEquals(1L, observed.singleOrNull { it.framework == "jaxrs" && it.template == "/jobs" }?.hits, "$observed")
        assertEquals(emptyList(), PrefixTestAgent.registry.disabledModules().toList())
    }

    private fun methodHits(): Map<String, Long> {
        val resource = ResourceAttributes("otel-order-test", null, "instance-1", null, "run-1")
        val deltas = PrefixTestAgent.probeRegistry.computeDeltaBatch(resource).batch.deltas
        val hits = deltas.associate { (it.classId to it.probeIndex) to it.hitsTotal }
        return PrefixTestAgent.probeRegistry
            .manifest(resource)
            .probes
            .associate { "${it.className}.${it.methodName}" to (hits[it.classId to it.probeIndex] ?: 0L) }
    }
}
