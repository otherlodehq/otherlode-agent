package dev.otherlode.instrumentation.endpoints

import dev.otherlode.agentLogger
import dev.otherlode.instrumentation.endpoints.api.EndpointModule
import java.lang.System.Logger.Level
import java.util.ServiceConfigurationError
import java.util.ServiceLoader

/**
 * Finds every [EndpointModule] with [ServiceLoader]. It logs and skips a provider that fails to
 * load, so one broken module does not hide the others.
 */
object EndpointModules {
    private val log by agentLogger(EndpointModules::class.java.name)

    /** The names of the modules in the agent jar, sorted. */
    internal val SHIPPED: List<String> =
        listOf(
            "javalin-6",
            "javalin-7",
            "jaxrs",
            "jdk-httpserver",
            "ktor-2",
            "ktor-3",
            "micronaut",
            "micronaut-3",
            "otel",
            "servlet",
            "spring-webflux",
            "spring-webmvc",
            "vertx-web",
        )

    internal class Found(
        val modules: List<EndpointModule>,
        val failure: Throwable? = null,
    ) {
        val lost: List<String> = if (failure == null) emptyList() else SHIPPED - modules.map { it.name }.toSet()
    }

    /** The modules found on [classLoader], sorted by name. */
    fun discover(classLoader: ClassLoader = EndpointModules::class.java.classLoader): List<EndpointModule> = search(classLoader).modules

    internal fun search(classLoader: ClassLoader = EndpointModules::class.java.classLoader): Found {
        val modules = mutableListOf<EndpointModule>()
        var failure: Throwable? = null
        try {
            val providers = ServiceLoader.load(EndpointModule::class.java, classLoader).iterator()
            while (providers.hasNext()) {
                try {
                    modules += providers.next()
                } catch (e: ServiceConfigurationError) {
                    log.log(Level.WARNING, "otherlode: an endpoint module provider failed to load and will be skipped", e)
                    failure = e
                }
            }
        } catch (e: Throwable) {
            log.log(Level.WARNING, "otherlode: endpoint module discovery stopped early", e)
            failure = e
        }
        return Found(modules.sortedBy { it.name }, failure)
    }
}
