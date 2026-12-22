package dev.otherlode.instrumentation.endpoints.springwebmvc

import dev.otherlode.instrumentation.endpoints.EndpointInstrumentation
import dev.otherlode.registry.EndpointRegistry
import net.bytebuddy.agent.ByteBuddyAgent
import org.springframework.core.io.FileUrlResource
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.servlet.function.HandlerFunction
import org.springframework.web.servlet.function.RequestPredicates.GET
import org.springframework.web.servlet.function.RouterFunctions.resources
import org.springframework.web.servlet.function.RouterFunctions.route
import org.springframework.web.servlet.function.ServerResponse
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpringWebMvcDispatchTest {
    private fun <T> withModule(block: (EndpointRegistry) -> T): T {
        val instrumentation = ByteBuddyAgent.install()
        val registry = EndpointRegistry()
        val endpointInstrumentation = EndpointInstrumentation(registry, listOf(SpringWebMvcModule()))
        val transformer = endpointInstrumentation.install(instrumentation)
        try {
            val result = block(registry)
            assertTrue(registry.disabledModules().isEmpty(), "disabled: ${registry.disabledModules()}")
            return result
        } finally {
            endpointInstrumentation.uninstall(instrumentation, transformer)
        }
    }

    private fun hits(registry: EndpointRegistry): Map<String, Long> {
        val endpoints = registry.endpoints().associateBy { it.endpointId }
        return registry
            .computeDeltas(maxPerBatch = 100)
            .flatMap { it.deltas }
            .associate { delta -> endpoints.getValue(delta.endpointId).let { "${it.verb} ${it.routeTemplate}" } to delta.hitsTotal }
    }

    private class Route(
        val name: String,
        val path: String,
        val endpoint: String,
        val context: WebApplicationContext,
    )

    private fun routes(): List<Route> {
        val urlMapped =
            buildUrlMappedWebApplicationContext(
                urlMappedTestHandler("static"),
                urlMappedTestHandler("legacy"),
                urlMappedTestHandler("fallback"),
            )
        val directory = Files.createTempDirectory("otherlode-static")
        Files.writeString(directory.resolve("app.js"), "console.log(1)")
        val handler = HandlerFunction<ServerResponse> { ServerResponse.ok().build() }
        val functional =
            buildFunctionalWebApplicationContext(
                route(GET("/fn/{id}"), handler).andOther(resources("/files/**", FileUrlResource(directory.toUri().toURL()))),
            )
        return listOf(
            Route("annotated", "/checkout/42", "GET /checkout/{id}", urlMapped),
            Route("URL-mapped", "/static/app.js", "* /static/*", urlMapped),
            Route("functional", "/fn/1", "GET /fn/{id}", functional),
            Route("resources", "/files/app.js", "GET /files/*", functional),
        )
    }

    private fun eachRoute(check: (Route, () -> Map<String, Long>) -> Unit) {
        withModule { registry ->
            val expected = mutableMapOf<String, Long>()
            for (route in routes()) {
                check(route) { hits(registry) - expected.keys }
                expected += hits(registry)
            }
        }
    }

    @Test
    fun `a request counts once when a filter looked its route up on the same request`() {
        eachRoute { route, newHits ->
            val mockMvc = MockMvcBuilders.webAppContextSetup(route.context).build()
            val request = MockHttpServletRequest("GET", route.path)

            lookup(route.context, request)
            lookup(route.context, request)
            assertEquals(emptyMap(), newHits(), "${route.name}: the lookups alone")
            mockMvc.dispatch(request).andExpect(status().isOk)

            assertEquals(mapOf(route.endpoint to 1L), newHits(), route.name)
        }
    }

    @Test
    fun `a lookup is no call on any dispatch type, before or after the dispatcher ran`() {
        eachRoute { route, newHits ->
            val mockMvc = MockMvcBuilders.webAppContextSetup(route.context).build()
            val request = MockHttpServletRequest("GET", route.path)
            mockMvc.dispatch(request).andExpect(status().isOk)

            for (type in listOf("REQUEST", "FORWARD", "INCLUDE", "ERROR", "ASYNC")) {
                lookup(route.context, request.dispatchedTo(route.path, type))
            }

            assertEquals(mapOf(route.endpoint to 1L), newHits(), route.name)
        }
    }

    @Test
    fun `a lookup of another route while a handler runs is no call`() {
        withModule { registry ->
            val controller = DispatchController()
            val mockMvc = MockMvcBuilders.standaloneSetup(controller).build()
            val context = contextOf(mockMvc)
            controller.during = { lookup(context, MockHttpServletRequest("GET", "/second")) }

            mockMvc.perform(get("/first")).andExpect(status().isOk)

            assertEquals(mapOf("GET /first" to 1L), hits(registry))
        }
    }

    @Test
    fun `a request that first reaches its handler on an async dispatch counts once`() {
        eachRoute { route, newHits ->
            val mockMvc = MockMvcBuilders.webAppContextSetup(route.context).build()
            val request = MockHttpServletRequest("GET", route.path).dispatchedAs("ASYNC")

            lookup(route.context, request)
            mockMvc.dispatch(request).andExpect(status().isOk)

            assertEquals(mapOf(route.endpoint to 1L), newHits(), route.name)
        }
    }

    @Test
    fun `an async dispatch back to a route that counted does not count again, whatever its kind`() {
        eachRoute { route, newHits ->
            val mockMvc = MockMvcBuilders.webAppContextSetup(route.context).build()
            val request = MockHttpServletRequest("GET", route.path)
            request.isAsyncStarted = true

            mockMvc.dispatch(request)
            request.isAsyncStarted = false
            mockMvc.dispatch(request.dispatchedTo(route.path, "ASYNC"))

            assertEquals(mapOf(route.endpoint to 1L), newHits(), route.name)
        }
    }

    @Test
    fun `an async dispatch to another route counts there`() {
        withModule { registry ->
            val mockMvc = MockMvcBuilders.standaloneSetup(DispatchController()).build()
            val request = MockHttpServletRequest("GET", "/first")
            request.isAsyncStarted = true

            mockMvc.dispatch(request)
            request.isAsyncStarted = false
            mockMvc.dispatch(request.dispatchedTo("/second", "ASYNC"))

            assertEquals(mapOf("GET /first" to 1L, "* /second" to 1L), hits(registry))
        }
    }

    @Test
    fun `a forward counts at a route the request counted before it suspended`() {
        withModule { registry ->
            val controller = DispatchController()
            val mockMvc = MockMvcBuilders.standaloneSetup(controller).build()
            val request = MockHttpServletRequest("GET", "/first")
            request.isAsyncStarted = true
            mockMvc.dispatch(request)
            request.isAsyncStarted = false
            val resumed = request.dispatchedTo("/first", "ASYNC")
            controller.during = {
                controller.during = {}
                mockMvc.dispatch(resumed.dispatchedTo("/first", "FORWARD"))
            }

            mockMvc.dispatch(resumed)

            assertEquals(mapOf("GET /first" to 2L), hits(registry))
        }
    }

    @Test
    fun `a request held before the dispatcher and then answered asynchronously counts once`() {
        withModule { registry ->
            val mockMvc = MockMvcBuilders.standaloneSetup(DispatchController()).build()
            val held = MockHttpServletRequest("GET", "/waiting").dispatchedAs("ASYNC")
            held.isAsyncSupported = true

            val started = mockMvc.dispatch(held).andReturn()
            started.asyncResult
            mockMvc.perform(asyncDispatch(started)).andExpect(status().isOk)

            assertEquals(mapOf("GET /waiting" to 1L), hits(registry))
        }
    }

    @Test
    fun `a forward, an include and an error dispatch each count at the route they reach`() {
        for (type in listOf("FORWARD", "INCLUDE", "ERROR")) {
            withModule { registry ->
                val controller = DispatchController()
                val mockMvc = MockMvcBuilders.standaloneSetup(controller).build()
                val request = MockHttpServletRequest("GET", "/first")
                controller.during = { mockMvc.dispatch(request.dispatchedTo("/second", type)).andExpect(status().isOk) }

                mockMvc.dispatch(request).andExpect(status().isOk)

                assertEquals(mapOf("GET /first" to 1L, "* /second" to 1L), hits(registry), type)
            }
        }
    }

    @Test
    fun `a forward to a route that answers asynchronously counts each route once`() {
        withModule { registry ->
            val controller = DispatchController()
            val mockMvc = MockMvcBuilders.standaloneSetup(controller).build()
            val request = MockHttpServletRequest("GET", "/first")
            lateinit var forwarded: MockHttpServletRequest
            controller.during = {
                forwarded = request.dispatchedTo("/second", "FORWARD")
                forwarded.isAsyncStarted = true
                mockMvc.dispatch(forwarded)
            }

            mockMvc.dispatch(request)
            forwarded.isAsyncStarted = false
            mockMvc.dispatch(forwarded.dispatchedTo("/second", "ASYNC"))

            assertEquals(mapOf("GET /first" to 1L, "* /second" to 1L), hits(registry))
        }
    }

    @Test
    fun `a request whose handler throws counts, and the next request on the thread counts at its own route`() {
        withModule { registry ->
            val mockMvc = MockMvcBuilders.standaloneSetup(DispatchController()).build()

            runCatching { mockMvc.perform(get("/failing")) }
            mockMvc.perform(get("/nowhere")).andExpect(status().isNotFound)
            mockMvc.perform(get("/first")).andExpect(status().isOk)

            assertEquals(mapOf("GET /failing" to 1L, "GET /first" to 1L), hits(registry))
        }
    }

    @Test
    fun `a dispatcher subclass that looks handlers up itself counts each request once`() {
        eachRoute { route, newHits ->
            val dispatch = dispatcherWithItsOwnLookup(route.context)
            val request = MockHttpServletRequest(route.context.servletContext, "GET", route.path)

            lookup(route.context, request)
            assertEquals(200, dispatch(request))

            assertEquals(mapOf(route.endpoint to 1L), newHits(), route.name)
        }
    }

    @Test
    fun `a dispatcher subclass that looks again after finding nothing counts the route it then found`() {
        withModule { registry ->
            val context = contextOf(MockMvcBuilders.standaloneSetup(DispatchController()).build())
            val dispatch = dispatcherWithItsOwnLookup(context, PrefixFallback::class.java)
            for (path in listOf("/v2/first", "/v2/second", "/first")) {
                assertEquals(200, dispatch(MockHttpServletRequest(context.servletContext, "GET", path)), path)
            }
            assertEquals(404, dispatch(MockHttpServletRequest(context.servletContext, "GET", "/v2/nowhere")))

            assertEquals(mapOf("GET /first" to 2L, "* /second" to 1L), hits(registry))
        }
    }
}
