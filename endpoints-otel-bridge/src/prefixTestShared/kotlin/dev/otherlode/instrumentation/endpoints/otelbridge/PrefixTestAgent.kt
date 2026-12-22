package dev.otherlode.instrumentation.endpoints.otelbridge

import dev.otherlode.config.AgentConfig
import dev.otherlode.instrumentation.OtherlodeInstrumentation
import dev.otherlode.instrumentation.endpoints.EndpointInstrumentation
import dev.otherlode.instrumentation.endpoints.EndpointModules
import dev.otherlode.registry.EndpointRegistry
import dev.otherlode.registry.ProbeRegistry
import java.lang.instrument.Instrumentation
import java.util.concurrent.CopyOnWriteArrayList

object PrefixTestAgent {
    lateinit var registry: EndpointRegistry
        private set

    val probeRegistry = ProbeRegistry()

    val warnings = CopyOnWriteArrayList<String>()

    @JvmStatic
    fun premain(
        agentArgs: String?,
        inst: Instrumentation,
    ) {
        OtherlodeInstrumentation(AgentConfig.parse("includePackages=com.example.otelbridge"), probeRegistry).install(inst)
        registry = EndpointRegistry()
        EndpointInstrumentation(registry, EndpointModules.discover()).install(inst)
    }
}
