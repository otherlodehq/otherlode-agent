package dev.otherlode.instrumentation.endpoints.springwebflux

import dev.otherlode.export.EndpointDiscoverySource
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.springframework.context.ApplicationContext
import org.springframework.core.annotation.AnnotationAwareOrderComparator
import org.springframework.core.io.FileUrlResource
import org.springframework.core.io.Resource
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.http.server.reactive.ContextPathCompositeHandler
import org.springframework.mock.web.reactive.function.server.MockServerRequest
import org.springframework.test.web.reactive.server.HttpHandlerConnector
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.web.reactive.DispatcherHandler
import org.springframework.web.reactive.HandlerMapping
import org.springframework.web.reactive.function.server.HandlerFunction
import org.springframework.web.reactive.function.server.RequestPredicate
import org.springframework.web.reactive.function.server.RequestPredicates
import org.springframework.web.reactive.function.server.RequestPredicates.GET
import org.springframework.web.reactive.function.server.RequestPredicates.OPTIONS
import org.springframework.web.reactive.function.server.RequestPredicates.accept
import org.springframework.web.reactive.function.server.RequestPredicates.method
import org.springframework.web.reactive.function.server.RequestPredicates.path
import org.springframework.web.reactive.function.server.RouterFunction
import org.springframework.web.reactive.function.server.RouterFunctions
import org.springframework.web.reactive.function.server.RouterFunctions.resources
import org.springframework.web.reactive.function.server.RouterFunctions.route
import org.springframework.web.reactive.function.server.ServerRequest
import org.springframework.web.reactive.function.server.ServerResponse
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.adapter.WebHttpHandlerBuilder
import org.springframework.web.util.pattern.PathPatternParser
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.function.Function
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val RESOURCE_ENDPOINTS = { prefix: String -> setOf("GET $prefix/*", "HEAD $prefix/*", "OPTIONS $prefix/*") }

class SpringWebFluxRequestCountTest {
    private fun clientFor(
        controllers: List<Class<*>> = emptyList(),
        routerFunctions: List<RouterFunction<*>> = emptyList(),
        urlMap: Map<String, Any> = emptyMap(),
    ): WebTestClient = WebTestClient.bindToApplicationContext(buildWebFluxContext(controllers, routerFunctions, urlMap)).build()

    private fun clientBehind(
        filter: WebFilter,
        context: ApplicationContext,
    ): WebTestClient {
        val httpHandler = WebHttpHandlerBuilder.applicationContext(context).filter(filter).build()
        return WebTestClient.bindToServer(HttpHandlerConnector(httpHandler)).baseUrl("http://localhost").build()
    }

    @Test
    fun `a non-standard method on an undeclared functional route counts under any verb`() {
        val propfind = runCatching { HttpMethod.valueOf("PROPFIND") }.getOrNull()
        assumeTrue(propfind != null, "Spring 5.3 reads an unknown method as null, which already counts under any verb")
        withModule { registry ->
            val client = clientFor(routerFunctions = listOf(route(path("/discovered").and(RequestPredicate { true }), handler)))

            client.send(propfind!!, "/discovered")
            client.send(HttpMethod.valueOf("X-ONE"), "/discovered")

            assertEquals(mapOf("* /discovered" to 2L), hits(registry))
            assertEquals(setOf("* /discovered"), identities(registry))
        }
    }

    @Test
    fun `a declared functional route with a non-standard method counts under its declared method`() {
        val propfind = runCatching { HttpMethod.valueOf("PROPFIND") }.getOrNull()
        assumeTrue(propfind != null, "Spring 5.3 cannot declare a method outside its enum")
        withModule { registry ->
            val client = clientFor(routerFunctions = listOf(route(method(propfind!!).and(path("/dav")), handler)))

            client.send(propfind, "/dav")

            assertEquals(mapOf("PROPFIND /dav" to 1L), hits(registry))
        }
    }

    @Test
    fun `a standard method on an undeclared functional route keeps its verb`() {
        withModule { registry ->
            val client = clientFor(routerFunctions = listOf(route(path("/discovered").and(RequestPredicate { true }), handler)))

            client.send(HttpMethod.POST, "/discovered")
            client.send(HttpMethod.GET, "/discovered")

            assertEquals(mapOf("POST /discovered" to 1L, "GET /discovered" to 1L), hits(registry))
        }
    }

    private fun staticDirectory(): Path {
        val directory = Files.createTempDirectory("otherlode-static")
        Files.writeString(directory.resolve("app.js"), "console.log(1)")
        directory.toFile().deleteOnExit()
        directory.resolve("app.js").toFile().deleteOnExit()
        return directory
    }

    private fun directoryResource(directory: Path) = FileUrlResource(directory.toUri().toURL())

    private val handler = HandlerFunction<ServerResponse> { ServerResponse.ok().build() }

    @Test
    fun `an annotated GET counts exactly once`() {
        withModule { registry ->
            val client = clientFor(controllers = listOf(TestController::class.java))

            client.send(HttpMethod.GET, "/checkout/42")

            assertEquals(mapOf("GET /checkout/{id}" to 1L), hits(registry))
        }
    }

    @Test
    fun `a preflight counts nothing on annotated, URL-mapped and functional routes`() {
        withModule { registry ->
            val client =
                clientFor(
                    controllers = listOf(TestController::class.java),
                    routerFunctions = listOf(route(GET("/fn/{id}"), handler)),
                    urlMap = mapOf("/static/**" to urlMappedWebHandler(), "/legacy/old" to urlMappedWebHandler()),
                )

            client.send(HttpMethod.OPTIONS, "/checkout/42", PREFLIGHT_HEADERS)
            client.send(HttpMethod.OPTIONS, "/static/app.js", PREFLIGHT_HEADERS)
            client.send(HttpMethod.OPTIONS, "/legacy/old", PREFLIGHT_HEADERS)
            client.send(HttpMethod.OPTIONS, "/fn/1", PREFLIGHT_HEADERS)

            assertEquals(emptyMap(), hits(registry))
        }
    }

    @Test
    fun `an OPTIONS request without the CORS headers to an OPTIONS-mapped route still counts`() {
        withModule { registry ->
            val client = clientFor(controllers = listOf(OptionsController::class.java))

            client.send(HttpMethod.OPTIONS, "/opt")
            client.send(HttpMethod.OPTIONS, "/opt", mapOf("Origin" to "http://example.com"))

            assertEquals(mapOf("OPTIONS /opt" to 2L), hits(registry))
        }
    }

    @Test
    fun `an OPTIONS request without the CORS headers to a functional OPTIONS route counts`() {
        withModule { registry ->
            val client = clientFor(routerFunctions = listOf(route(OPTIONS("/fnopt"), handler)))

            client.send(HttpMethod.OPTIONS, "/fnopt")

            assertEquals(mapOf("OPTIONS /fnopt" to 1L), hits(registry))
        }
    }

    @Test
    fun `a top-level resources route is declared with its verbs and counted once per served request`() {
        withModule { registry ->
            val location = directoryResource(staticDirectory())
            val routes = route(GET("/other"), handler).andOther(resources("/static/**", location))
            val client = clientFor(routerFunctions = listOf(routes))

            assertEquals(setOf("GET /other") + RESOURCE_ENDPOINTS("/static"), identities(registry))
            assertTrue(registry.endpoints().all { it.discoverySource == EndpointDiscoverySource.REGISTRATION })

            client.send(HttpMethod.GET, "/static/app.js")
            client.send(HttpMethod.GET, "/static/app.js")
            client.send(HttpMethod.HEAD, "/static/app.js")
            client.send(HttpMethod.GET, "/static/missing.js")
            client.send(HttpMethod.POST, "/static/app.js")

            assertEquals(mapOf("GET /static/*" to 2L, "HEAD /static/*" to 1L), hits(registry))
            assertEquals(
                setOf("GET /other") + RESOURCE_ENDPOINTS("/static"),
                identities(registry),
                "a miss and a refused verb add no endpoint",
            )
        }
    }

    @Test
    fun `a nested resources route keeps its prefix`() {
        withModule { registry ->
            val location = directoryResource(staticDirectory())
            val routes = route(GET("/other"), handler).andNest(path("/assets"), resources("/**", location))
            val client = clientFor(routerFunctions = listOf(routes))

            assertEquals(setOf("GET /other") + RESOURCE_ENDPOINTS("/assets"), identities(registry))

            client.send(HttpMethod.GET, "/assets/app.js")

            assertEquals(mapOf("GET /assets/*" to 1L), hits(registry))
            assertEquals(setOf("GET /other") + RESOURCE_ENDPOINTS("/assets"), identities(registry))
        }
    }

    @Test
    fun `a resources route reached through two nest paths counts under the one the request came through`() {
        withModule { registry ->
            val location = directoryResource(staticDirectory())
            val routes = route(GET("/other"), handler).andNest(path("/a").or(path("/b")), resources("/**", location))
            val client = clientFor(routerFunctions = listOf(routes))

            client.send(HttpMethod.GET, "/b/app.js")
            client.send(HttpMethod.GET, "/b/app.js")
            client.send(HttpMethod.GET, "/a/app.js")

            assertEquals(mapOf("GET /b/*" to 2L, "GET /a/*" to 1L), hits(registry))
        }
    }

    @Test
    fun `a filtered resources route inside a nest counts once and adds no endpoint`() {
        withModule { registry ->
            val location = directoryResource(staticDirectory())
            val routes =
                RouterFunctions
                    .route()
                    .path("/assets") { builder -> builder.resources("/**", location) }
                    .filter { request, next -> next.handle(request) }
                    .build()
            val client = clientFor(routerFunctions = listOf(routes))
            val declared = identities(registry)

            client.send(HttpMethod.GET, "/assets/app.js")

            assertEquals(mapOf("GET /assets/*" to 1L), hits(registry))
            assertEquals(declared, identities(registry))
        }
    }

    @Test
    fun `a resources route over a lookup function of another class is not declared`() {
        withModule { registry ->
            val lookup = Function<ServerRequest, Mono<Resource>> { Mono.empty() }
            val routes = route(GET("/other"), handler).andOther(resources(lookup))
            clientFor(routerFunctions = listOf(routes))

            assertEquals(setOf("GET /other"), identities(registry))
        }
    }

    @Test
    fun `a resource a composed lookup serves inside a nest is not counted as the nest's own route`() {
        withModule { registry ->
            val location = directoryResource(staticDirectory())
            val index = FileUrlResource(staticDirectory().resolve("app.js").toUri().toURL())
            val lookup = RouterFunctions.resourceLookupFunction("/**", location).andThen { found -> found.switchIfEmpty(Mono.just(index)) }
            val routes =
                RouterFunctions
                    .route()
                    .path("/docs") { builder -> builder.resources(lookup).GET(handler) }
                    .build()
            val client = clientFor(routerFunctions = listOf(routes))

            client.send(HttpMethod.GET, "/docs/missing.js")

            assertEquals(emptyMap(), hits(registry))
        }
    }

    @Test
    fun `a resources route over a predicate is declared from it and counted`() {
        val resource = RouterFunctions::class.java.methods.firstOrNull { it.name == "resource" && it.parameterCount == 2 }
        assumeTrue(resource != null, "resources(predicate, resource) arrived in Spring 6.1.4")
        withModule { registry ->
            val file = staticDirectory().resolve("app.js")
            val index = resource!!.invoke(null, GET("/index.html") as RequestPredicate, FileUrlResource(file.toUri().toURL()))

            @Suppress("UNCHECKED_CAST")
            val routes = route(GET("/other"), handler).andOther(index as RouterFunction<ServerResponse>)
            val client = clientFor(routerFunctions = listOf(routes))

            assertEquals(setOf("GET /other", "GET /index.html"), identities(registry))

            client.send(HttpMethod.GET, "/index.html")

            assertEquals(mapOf("GET /index.html" to 1L), hits(registry))
        }
    }

    @Test
    fun `a preflight on a resources route is no call`() {
        withModule { registry ->
            val location = directoryResource(staticDirectory())
            val client = clientFor(routerFunctions = listOf(resources("/static/**", location)))

            client.send(HttpMethod.OPTIONS, "/static/app.js", PREFLIGHT_HEADERS)

            assertEquals(emptyMap(), hits(registry))
        }
    }

    @Test
    fun `a preflight on a nested resources route is no call`() {
        withModule { registry ->
            val location = directoryResource(staticDirectory())
            val client =
                clientFor(routerFunctions = listOf(route(GET("/other"), handler).andNest(path("/assets"), resources("/**", location))))

            client.send(HttpMethod.OPTIONS, "/assets/app.js", PREFLIGHT_HEADERS)

            assertEquals(emptyMap(), hits(registry))
        }
    }

    @Test
    fun `a resource lookup applied to a request with no exchange leaves the module on`() {
        withModule { registry ->
            val location = directoryResource(staticDirectory())
            RouterFunctions
                .resourceLookupFunction("/static/**", location)
                .apply(MockServerRequest.builder().uri(URI.create("http://localhost/static/app.js")).build())
                .block()

            assertTrue(registry.disabledModules().isEmpty(), "disabled: ${registry.disabledModules()}")
        }
    }

    private class Route(
        val name: String,
        val path: String,
        val endpoint: String,
    )

    private val routes =
        listOf(
            Route("annotated", "/checkout/42", "GET /checkout/{id}"),
            Route("URL-mapped", "/legacy/old", "* /legacy/old"),
            Route("functional", "/fn/plain", "GET /fn/plain"),
            Route("resources", "/files/app.js", "GET /files/*"),
            Route("nested", "/nest/plain", "GET /nest/plain"),
            Route("nested resources", "/nest/files/app.js", "GET /nest/files/*"),
        )

    private fun contextWithEveryKind(location: Resource = directoryResource(staticDirectory())) =
        buildWebFluxContext(
            controllers = listOf(TestController::class.java),
            routerFunctions =
                listOf(
                    route(GET("/fn/plain"), handler)
                        .and(resources("/files/**", location))
                        .andNest(path("/nest"), route(GET("/plain"), handler).and(resources("/files/**", location))),
                ),
            urlMap = mapOf("/legacy/old" to urlMappedWebHandler()),
        )

    @Test
    fun `a request counts once when a filter looks its route up first, and a lookup alone is no call`() {
        for (route in routes) {
            withModule { registry ->
                val context = contextWithEveryKind()
                var goOn = false
                val filter =
                    WebFilter { exchange, chain ->
                        val lookups = lookup(context, exchange).then(lookup(context, exchange))
                        if (goOn) lookups.then(chain.filter(exchange)) else lookups
                    }
                val client = clientBehind(filter, context)

                client.send(HttpMethod.GET, route.path)
                assertEquals(emptyMap(), hits(registry), "${route.name}: the lookups alone")
                goOn = true
                assertEquals(200, client.send(HttpMethod.GET, route.path))

                assertEquals(mapOf(route.endpoint to 1L), hits(registry), route.name)
            }
        }
    }

    private fun lookup(
        context: ApplicationContext,
        exchange: ServerWebExchange,
    ): Mono<Void> =
        Flux
            .fromIterable(context.getBeansOfType(HandlerMapping::class.java).values.sortedWith(AnnotationAwareOrderComparator.INSTANCE))
            .concatMap { it.getHandler(exchange) }
            .next()
            .then()

    // Spring 5.3 throws when it merges some patterns with themselves, so a second lookup of their routes fails.
    private val mergesWildcards = runCatching { PathPatternParser().parse("/*").let { it.combine(it) } }.isSuccess

    @Test
    fun `a functional route counts at its own pattern after a lookup, whatever that pattern ends in`() {
        val location = directoryResource(staticDirectory())
        val cases =
            listOf(
                Triple(route(GET("/"), handler), "/", "GET /"),
                Triple(route(GET("/*"), handler), "/one", "GET /*"),
                Triple(route(GET("/wild/*"), handler), "/wild/one", "GET /wild/*"),
                Triple(route(GET("/deep/**"), handler), "/deep/one/two", "GET /deep/*"),
                Triple(route(GET("/trail/"), handler), "/trail/", "GET /trail"),
                Triple(RouterFunctions.nest(path("/nest"), route(GET("/*"), handler)), "/nest/one", "GET /nest/*"),
                Triple(
                    RouterFunctions.nest(path("/nest"), route(GET("/**"), handler)).andRoute(GET("/**"), handler),
                    "/nest/one",
                    "GET /nest/*",
                ),
                Triple(route(GET("/files/**"), handler), "/files/files/one", "GET /files/*"),
                Triple(RouterFunctions.nest(path("/static"), resources("/**", location)), "/static/app.js", "GET /static/*"),
            )
        for ((routes, path, endpoint) in cases) {
            if (!mergesWildcards && endpoint in listOf("GET /*", "GET /deep/*", "GET /files/*")) continue
            withModule { registry ->
                val context = buildWebFluxContext(routerFunctions = listOf(routes))
                val declared = identities(registry)
                val client = clientBehind({ exchange, chain -> lookup(context, exchange).then(chain.filter(exchange)) }, context)

                assertEquals(200, client.send(HttpMethod.GET, path), endpoint)

                assertEquals(setOf(endpoint to 1L), hits(registry).map { it.key to it.value }.toSet())
                assertEquals(declared, identities(registry), endpoint)
            }
        }
    }

    @Test
    fun `a route counts the same with and without an earlier lookup when another repeats its pattern`() {
        val cases =
            listOf<Pair<() -> RouterFunction<ServerResponse>, List<String>>>(
                { RouterFunctions.nest(path("/a"), route(method(HttpMethod.GET), handler)) } to listOf("/a/a", "/a/b", "/a/x"),
                { RouterFunctions.nest(path("/a"), route(RequestPredicates.all(), handler)) } to listOf("/a/a", "/a/b", "/a/x"),
                {
                    route(GET("/a/a"), handler).andNest(path("/a"), route(method(HttpMethod.GET), handler))
                } to listOf("/a/b", "/a/a/b", "/a/a"),
                { route(GET("/a"), handler).andRoute(GET("/a/a"), handler) } to listOf("/a", "/a/a"),
                {
                    route(GET("/a/{x}"), handler).andRoute(GET("/a/**"), handler).andRoute(GET("/a/a/**"), handler)
                } to listOf("/a/a/x", "/a/b/c"),
                { RouterFunctions.nest(path("/a/*"), RouterFunctions.nest(path("/*"), route(GET("/c"), handler))) } to listOf("/a/b/c/c"),
                { route(path("/**").and(GET("/a/b")), handler) } to listOf("/a/b"),
                { RouterFunctions.nest(path("/*"), route(GET("/**"), handler)) } to listOf("/x/y"),
                { RouterFunctions.nest(path("/v?"), route(GET("/api/v1"), handler)) } to listOf("/v1/api/v1"),
                { RouterFunctions.nest(path("/a"), route(GET(""), handler)) } to listOf("/a"),
                { route(GET("/a").and(accept(MediaType.ALL)), handler) } to listOf("/a"),
                { route(GET("/a/*").and(accept(MediaType.ALL)), handler) } to listOf("/a/b"),
                { route(GET("/a").and(path("")).and(accept(MediaType.ALL)), handler) } to listOf("/a"),
                {
                    val shared = path("/a/b")
                    route(path("/a/**").and(shared).and(method(HttpMethod.POST)), handler).andRoute(shared, handler)
                } to listOf("/a/b"),
                {
                    route(GET("/a").and(method(HttpMethod.POST)), handler)
                        .andNest(path("/a"), route(method(HttpMethod.POST), handler).andRoute(GET("").and(accept(MediaType.ALL)), handler))
                } to listOf("/a"),
            )
        for ((index, case) in cases.withIndex()) {
            val (routes, paths) = case

            fun count(lookups: Int): Pair<List<Int>, Map<String, Long>> =
                withModule { registry ->
                    val context = buildWebFluxContext(routerFunctions = listOf(routes()))
                    val filter =
                        WebFilter { exchange, chain ->
                            Flux
                                .range(0, lookups)
                                .concatMap { lookup(context, exchange) }
                                .then(chain.filter(exchange))
                        }
                    val client = clientBehind(filter, context)
                    paths.map { client.send(HttpMethod.GET, it) } to hits(registry)
                }
            val expected = count(lookups = 0)
            for (lookups in 1..2) {
                val actual = count(lookups)
                if (500 !in actual.first) assertEquals(expected, actual, "case $index, $lookups lookups")
            }
        }
    }

    @Test
    fun `a route matched without regard to case counts after a lookup`() {
        withModule { registry ->
            val wildcard = if (mergesWildcards) "/wild/**" else "/wild/*"
            val routes = route(GET(wildcard), handler).andNest(path("/nest"), route(GET("/one"), handler))
            val context = buildWebFluxContext(routerFunctions = listOf(routes))
            RouterFunctions.changeParser(routes, PathPatternParser().apply { isCaseSensitive = false })
            val client = clientBehind({ exchange, chain -> lookup(context, exchange).then(chain.filter(exchange)) }, context)

            assertEquals(200, client.send(HttpMethod.GET, "/WILD/one"))
            assertEquals(200, client.send(HttpMethod.GET, "/NEST/one"))

            assertEquals(mapOf("GET /wild/*" to 1L, "GET /nest/one" to 1L), hits(registry))
        }
    }

    // JUnit reflects over every method here before a test installs the module, so no lambda may capture a DispatcherHandler.
    private fun hitsOfForward(
        from: String,
        path: String,
        target: String,
        contextPath: String = "",
        others: (RouterFunction<ServerResponse>) -> RouterFunction<ServerResponse>,
    ): Map<String, Long> =
        withModule { registry ->
            var forward: (ServerRequest) -> Mono<ServerResponse> = { Mono.error(IllegalStateException()) }
            val context = buildWebFluxContext(routerFunctions = listOf(others(route(GET(from), HandlerFunction { forward(it) }))))
            forward = { request ->
                val exchange =
                    request
                        .exchange()
                        .mutate()
                        .request { it.path(target).contextPath(contextPath) }
                        .build()
                context.getBean(DispatcherHandler::class.java).handle(exchange).then(ServerResponse.ok().build())
            }
            val client =
                clientBehind(
                    { exchange, chain -> chain.filter(exchange.mutate().request { it.contextPath(contextPath) }.build()) },
                    context,
                )

            assertEquals(200, client.send(HttpMethod.GET, path), target)
            hits(registry)
        }

    @Test
    fun `a functional route forwarded to counts at its own pattern`() {
        val cases =
            listOf(
                Triple("/old/*", "/new", "GET /new"),
                Triple("/old/*", "/other/one", "GET /*"),
                Triple("/old/*.html", "/old/page", "GET /old/{page}"),
            )
        for ((from, target, endpoint) in cases) {
            val hits =
                hitsOfForward(from, "/old/one.html", target) {
                    it
                        .andRoute(GET("/new"), handler)
                        .andRoute(GET("/old/{page}"), handler)
                        .andRoute(GET("/**"), handler)
                }

            assertEquals(mapOf("GET $from" to 1L, endpoint to 1L), hits, target)
        }
    }

    @Test
    fun `a forwarded route whose pattern Spring merges into the first one's counts at its own`() {
        for (from in listOf("/old", "/old/**")) {
            assertEquals(
                mapOf("GET ${from.replace("**", "*")}" to 1L, "GET /" to 1L),
                hitsOfForward(from, "/ctx/old", "/ctx", contextPath = "/ctx") { it.andRoute(GET(""), handler) },
                from,
            )
        }
        assertEquals(
            mapOf("GET /api/*" to 1L, "GET /v?/api/v1" to 1L),
            hitsOfForward("/api/*", "/api/old", "/v1/api/v1") { it.andNest(path("/v?"), route(GET("/api/v1"), handler)) },
        )
    }

    @Test
    fun `a route narrowed by a second predicate counts at its own pattern when its handler forwards to it`() {
        var forwarded = false
        withModule { registry ->
            var forward: (ServerRequest) -> Mono<ServerResponse> = { Mono.error(IllegalStateException()) }
            val routes = route(GET("/a").and(accept(MediaType.ALL)), HandlerFunction { forward(it) })
            val context = buildWebFluxContext(routerFunctions = listOf(routes))
            forward = { request ->
                if (forwarded) {
                    ServerResponse.ok().build()
                } else {
                    forwarded = true
                    context.getBean(DispatcherHandler::class.java).handle(request.exchange()).then(ServerResponse.ok().build())
                }
            }

            assertEquals(200, clientBehind({ exchange, chain -> chain.filter(exchange) }, context).send(HttpMethod.GET, "/a"))

            assertEquals(mapOf("GET /a" to 2L), hits(registry))
        }
    }

    @Test
    fun `a nest that matched and led nowhere leaves nothing in a later match`() {
        val hits =
            hitsOfForward("/old", "/old", "/q") {
                it.andNest(path(""), route(GET("/x"), handler)).andRoute(RequestPredicates.all(), handler)
            }

        assertEquals(mapOf("GET /old" to 1L), hits)
    }

    @Test
    fun `joined text that is no pattern leaves the module on`() {
        withModule { registry ->
            val routes = route(GET("/new"), handler).andRoute(GET("/old/{x}"), handler).andRoute(path("/**").and(GET("/**")), handler)
            val context = buildWebFluxContext(routerFunctions = listOf(routes))
            val client =
                clientBehind(
                    { exchange, chain ->
                        val old = exchange.mutate().request { it.path("/old/1") }.build()
                        lookup(context, old).then(chain.filter(exchange))
                    },
                    context,
                )

            client.send(HttpMethod.GET, "/q")

            assertEquals(200, client.send(HttpMethod.GET, "/new"))
            assertEquals(1L, hits(registry)["GET /new"])
        }
    }

    @Test
    fun `a route under a wildcard is declared at the template it counts at`() {
        val cases =
            listOf<Pair<() -> RouterFunction<ServerResponse>, String>>(
                { RouterFunctions.nest(path("/v/*"), route(GET("/x"), handler)) } to "/v/1/x",
                { RouterFunctions.nest(path("/v/*"), route(GET("/x/{id}"), handler)) } to "/v/1/x/7",
                { RouterFunctions.nest(path("/v/*"), RouterFunctions.nest(path("/w"), route(GET("/x"), handler))) } to "/v/1/w/x",
                { RouterFunctions.nest(path("/*"), route(GET("/a"), handler)) } to "/q/a",
                { RouterFunctions.nest(path("/*"), route(GET("/{id}"), handler)) } to "/q/a",
                { RouterFunctions.nest(path("/v/*"), route(method(HttpMethod.GET), handler)) } to "/v/1",
                { route(path("/**").and(GET("/a/b")), handler) } to "/a/b",
                { RouterFunctions.nest(path("/v/*"), resources("/**", directoryResource(staticDirectory()))) } to "/v/1/app.js",
            )
        for ((routes, path) in cases) {
            withModule { registry ->
                val context = buildWebFluxContext(routerFunctions = listOf(routes()))
                val declared = identities(registry)

                val status = clientBehind({ exchange, chain -> chain.filter(exchange) }, context).send(HttpMethod.GET, path)

                assertEquals(200, status, path)
                assertEquals(1, hits(registry).size, path)
                assertEquals(declared, identities(registry), path)
            }
        }
    }

    @Test
    fun `patterns Spring refuses to combine count at their joined text, and the module stays on`() {
        if (mergesWildcards) {
            val hits =
                hitsOfForward("/{x}/a", "/b/a", "/one.html/a/b") { it.andNest(path("/*.html"), route(GET("/a/**"), handler)) }

            assertEquals(mapOf("GET /{x}/a" to 1L, "GET /*.html/a/*" to 1L), hits)
        } else {
            val hits = hitsOfForward("/old/{x}", "/old/a", "/x/y") { it.andNest(path("/*"), route(GET("/*"), handler)) }

            assertEquals(mapOf("GET /old/{x}" to 1L, "GET /*/*" to 1L), hits)
        }
    }

    @Test
    fun `an exchange a filter decorates counts once`() {
        for (route in routes) {
            withModule { registry ->
                val filter = WebFilter { exchange, chain -> chain.filter(exchange.mutate().request(exchange.request).build()) }
                val client = clientBehind(filter, contextWithEveryKind())

                client.send(HttpMethod.GET, route.path)

                assertEquals(mapOf(route.endpoint to 1L), hits(registry), route.name)
            }
        }
    }

    @Test
    fun `a resources route served without the dispatcher counts once per served request`() {
        withModule { registry ->
            val routes = route(GET("/other"), handler).andOther(resources("/files/**", directoryResource(staticDirectory())))
            val client =
                WebTestClient
                    .bindToServer(HttpHandlerConnector(RouterFunctions.toHttpHandler(routes)))
                    .baseUrl("http://localhost")
                    .build()

            client.send(HttpMethod.GET, "/files/app.js")
            client.send(HttpMethod.GET, "/files/missing.js")

            assertEquals(mapOf("GET /files/*" to 1L), hits(registry))
        }
    }

    @Test
    fun `the base path is left out of the template`() {
        withModule { registry ->
            val context = buildWebFluxContext(controllers = listOf(TestController::class.java))
            val httpHandler = WebHttpHandlerBuilder.applicationContext(context).build()
            val composite = ContextPathCompositeHandler(mapOf("/shop" to httpHandler))
            val client = WebTestClient.bindToServer(HttpHandlerConnector(composite)).baseUrl("http://localhost").build()

            client.method(HttpMethod.GET).uri("/shop/checkout/42").exchange()

            assertEquals(mapOf("GET /checkout/{id}" to 1L), hits(registry))
        }
    }
}
