package dev.otherlode.instrumentation.endpoints.servlet

import com.example.servlet.fixture.AllVerbsServlet
import com.example.servlet.fixture.AsyncDispatchingServlet
import com.example.servlet.fixture.BareServlet
import com.example.servlet.fixture.BaseGetServlet
import com.example.servlet.fixture.DefaultService
import com.example.servlet.fixture.DelegatingServlet
import com.example.servlet.fixture.ErrorPageMethods
import com.example.servlet.fixture.ErrorPageServlet
import com.example.servlet.fixture.FailingPostServlet
import com.example.servlet.fixture.FailingServlet
import com.example.servlet.fixture.ForwardingServlet
import com.example.servlet.fixture.GenericOnlyServlet
import com.example.servlet.fixture.GetAndHeadServlet
import com.example.servlet.fixture.GetOnlyErrorPageServlet
import com.example.servlet.fixture.GetPostErrorPageServlet
import com.example.servlet.fixture.GetPostServlet
import com.example.servlet.fixture.GreetingServlet
import com.example.servlet.fixture.HiddenGenericServlet
import com.example.servlet.fixture.HiddenServiceServlet
import com.example.servlet.fixture.IncludingServlet
import com.example.servlet.fixture.InheritingServlet
import com.example.servlet.fixture.NamedDispatchingServlet
import com.example.servlet.fixture.OuterServiceServlet
import com.example.servlet.fixture.PatchServlet
import com.example.servlet.fixture.ProtectedServiceServlet
import com.example.servlet.fixture.ProtectedServiceSuperServlet
import com.example.servlet.fixture.PublicServiceSuperServlet
import com.example.servlet.fixture.SelfDispatchingServlet
import com.example.servlet.fixture.SubOfOwnedServlet
import dev.otherlode.export.EndpointDiscoverySource
import dev.otherlode.export.EndpointTemplateKind
import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.AfterEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HTTP = "(Ljakarta/servlet/http/HttpServletRequest;Ljakarta/servlet/http/HttpServletResponse;)V"
private const val FIXTURE = "com.example.servlet.fixture"

// The registry is one per JVM and these tests share it, so every test uses templates of its own.
class ServletModuleTest : ServletTestSupport() {
    @AfterEach
    fun moduleStillOn() {
        assertTrue(registry.disabledModules().isEmpty(), "no module switched itself off: ${registry.disabledModules()}")
        assertEquals(
            emptyList(),
            servletEndpoints().filter { it.routeTemplate != "/defaults/mine/*" && !it.handlerClass.orEmpty().startsWith("$FIXTURE.") },
            "no container servlet is declared",
        )
    }

    @Test
    fun `a doPatch is declared and counted only where the container's HttpServlet calls it`() {
        container
            .start("") {
                servlet("patch", PatchServlet(), "/patch/x")
            }.use { app ->
                assertEquals(200, app.send("/patch/x"))
                if (container.servesPatch) {
                    assertEquals(setOf("GET /patch/x", "PATCH /patch/x"), declared("/patch"))
                    assertEquals(200, app.send("/patch/x", "PATCH"))
                    assertEquals(1, hits("PATCH", "/patch/x"))
                    val patch = assertNotNull(endpoint("PATCH", "/patch/x"))
                    assertEquals("doPatch", patch.handlerMethod)
                } else {
                    assertEquals(setOf("GET /patch/x"), declared("/patch"))
                    val before = totalHits()
                    assertEquals(501, app.send("/patch/x", "PATCH"))
                    assertEquals(before, totalHits())
                }
                assertEquals(1, hits("GET", "/patch/x"))
            }
    }

    @Test
    fun `a context is declared at its first request, with a mapping never called`() {
        container
            .start("") {
                servlet("a", GetPostServlet(), "/declared/a")
                servlet("b", GetPostServlet(), "/declared/b", "/declared/b2/*")
            }.use { app ->
                assertEquals(emptySet(), declared("/declared"), "nothing is declared before a request")

                assertEquals(200, app.send("/declared/a"))

                assertEquals(
                    setOf(
                        "GET /declared/a",
                        "POST /declared/a",
                        "GET /declared/b",
                        "POST /declared/b",
                        "GET /declared/b2/*",
                        "POST /declared/b2/*",
                    ),
                    declared("/declared"),
                )
                assertEquals(1, hits("GET", "/declared/a"))
                assertEquals(0, hits("GET", "/declared/b"))
                assertEquals(0, hits("POST", "/declared/a"))
                for (endpoint in servletEndpoints().filter { it.routeTemplate.startsWith("/declared") }) {
                    assertEquals(EndpointDiscoverySource.REGISTRATION, endpoint.discoverySource)
                    assertEquals(EndpointTemplateKind.PATH, endpoint.templateKind)
                }
            }
    }

    @Test
    fun `the verbs are those of the do methods, and each request counts against its verb`() {
        container
            .start("") {
                servlet("all", AllVerbsServlet(), "/verbs/all")
            }.use { app ->
                assertEquals(200, app.send("/verbs/all"))
                assertEquals(
                    setOf(
                        "GET /verbs/all",
                        "POST /verbs/all",
                        "PUT /verbs/all",
                        "DELETE /verbs/all",
                        "OPTIONS /verbs/all",
                        "TRACE /verbs/all",
                    ),
                    declared("/verbs"),
                    "HEAD is no verb of its own",
                )
                app.send("/verbs/all", "POST")
                app.send("/verbs/all", "POST")
                app.send("/verbs/all", "PUT")
                app.send("/verbs/all", "DELETE")
                app.send("/verbs/all", "OPTIONS")
                assertEquals(1, hits("GET", "/verbs/all"))
                assertEquals(2, hits("POST", "/verbs/all"))
                assertEquals(1, hits("PUT", "/verbs/all"))
                assertEquals(1, hits("DELETE", "/verbs/all"))
                assertEquals(1, hits("OPTIONS", "/verbs/all"))
                assertEquals(0, hits("TRACE", "/verbs/all"))
            }
    }

    @Test
    fun `a HEAD request counts against GET`() {
        container
            .start("") {
                servlet("plain", GetPostServlet(), "/head/plain")
            }.use { app ->
                assertEquals(200, app.send("/head/plain", "HEAD"))
                assertNull(endpoint("HEAD", "/head/plain"))
                assertEquals(1, hits("GET", "/head/plain"))
            }
    }

    @Test
    fun `HEAD is a verb of its own when the class declares doHead`() {
        container
            .start("") {
                servlet("own", GetAndHeadServlet(), "/head/own")
            }.use { app ->
                assertEquals(200, app.send("/head/own", "HEAD"))
                assertEquals(setOf("GET /head/own", "HEAD /head/own"), declared("/head/own"))
                assertEquals(1, hits("HEAD", "/head/own"))
                assertEquals(0, hits("GET", "/head/own"))
                assertEquals(200, app.send("/head/own"))
                assertEquals(1, hits("GET", "/head/own"))
            }
    }

    @Test
    fun `a verb the servlet does not declare counts nothing`() {
        container
            .start("") {
                servlet("getonly", BaseGetServlet(), "/m405/get")
            }.use { app ->
                assertEquals(200, app.send("/m405/get"))
                val before = totalHits()
                assertEquals(405, app.send("/m405/get", "DELETE"))
                assertEquals(405, app.send("/m405/get", "POST"))
                assertEquals(before, totalHits())
                assertEquals(1, hits("GET", "/m405/get"))
            }
    }

    @Test
    fun `a servlet that overrides service, or is no HttpServlet, serves every verb`() {
        container
            .start("") {
                servlet("protected", ProtectedServiceServlet(), "/star/protected")
                servlet("generic", GenericOnlyServlet(), "/star/generic")
                servlet("bare", BareServlet(), "/star/bare")
            }.use { app ->
                assertEquals(200, app.send("/star/protected"))
                assertEquals(200, app.send("/star/protected", "PURGE"))
                assertEquals(200, app.send("/star/generic"))
                assertEquals(200, app.send("/star/generic", "POST"))
                assertEquals(200, app.send("/star/bare"))
                assertEquals(setOf("* /star/protected", "* /star/generic", "* /star/bare"), declared("/star"))
                assertEquals(2, hits("*", "/star/protected"))
                assertEquals(2, hits("*", "/star/generic"))
                assertEquals(1, hits("*", "/star/bare"))
            }
    }

    @Test
    fun `a servlet that inherits service from a Kotlin interface is counted`() {
        container
            .start("") {
                servlet("greeting", GreetingServlet(), "/inherited/greeting")
            }.use { app ->
                assertEquals(200, app.send("/inherited/greeting"))

                assertEquals(1, hits("*", "/inherited/greeting"))
            }
    }

    @Test
    fun `a servlet that inherits service from an interface's default method is counted once`() {
        container
            .start("") {
                servlet("inheriting", DefaultService.Inheriting(), "/default/inheriting")
                servlet("narrowed", DefaultService.InheritingNarrowed(), "/default/narrowed")
                servlet("plain", GetPostServlet(), "/default/plain")
            }.use { app ->
                for (path in listOf("/default/inheriting", "/default/narrowed", "/default/plain")) {
                    assertEquals(200, app.send(path))
                }

                assertEquals(1, hits("*", "/default/inheriting"))
                assertEquals(1, hits("*", "/default/narrowed"))
                assertEquals(1, hits("GET", "/default/plain"))
            }
    }

    @Test
    fun `a servlet whose service method is synthetic leaves the module on`() {
        container
            .start("") {
                servlet("hidden", HiddenServiceServlet(), "/synthetic/hidden")
                servlet("hidden-generic", HiddenGenericServlet(), "/synthetic/generic")
                servlet("plain", GetPostServlet(), "/synthetic/plain")
            }.use { app ->
                assertEquals(200, app.send("/synthetic/hidden"))
                assertEquals(200, app.send("/synthetic/generic"))
                assertEquals(200, app.send("/synthetic/plain"))

                assertEquals(1, hits("GET", "/synthetic/plain"))
                assertEquals(setOf("GET /synthetic/plain", "POST /synthetic/plain"), declared("/synthetic"))
            }
    }

    @Test
    fun `a request counts once when a service override calls super`() {
        container
            .start("") {
                servlet("public", PublicServiceSuperServlet(), "/once/public")
                servlet("protected", ProtectedServiceSuperServlet(), "/once/protected")
                servlet("outer", OuterServiceServlet(), "/once/outer")
                servlet("plain", GetPostServlet(), "/once/plain")
            }.use { app ->
                for (path in listOf("/once/public", "/once/protected", "/once/outer", "/once/plain")) {
                    assertEquals(200, app.send(path))
                    assertEquals(200, app.send(path))
                }
                assertEquals(2, hits("*", "/once/public"))
                assertEquals(2, hits("*", "/once/protected"))
                assertEquals(2, hits("*", "/once/outer"))
                assertEquals(2, hits("GET", "/once/plain"))
            }
    }

    @Test
    fun `a servlet that calls another servlet's service directly counts the matched servlet only`() {
        val inner = GetPostServlet()
        container
            .start("") {
                servlet("inner", inner, "/delegate/inner")
                servlet("outer", DelegatingServlet(inner), "/delegate/outer")
            }.use { app ->
                assertEquals(200, app.send("/delegate/inner"), "the container initialises the inner servlet with its own name")
                assertEquals(200, app.send("/delegate/outer"))
                assertEquals(1, hits("GET", "/delegate/outer"))
                assertEquals(1, hits("GET", "/delegate/inner"), "only the request that went to it")
            }
    }

    @Test
    fun `an asynchronous dispatch to another servlet counts it at the target`() {
        container
            .start("") {
                servlet("start", AsyncDispatchingServlet("/async/target"), "/async/start")
                servlet("target", GetPostServlet(), "/async/target")
            }.use { app ->
                assertEquals(200, app.send("/async/start"))
                assertEquals(1, hits("GET", "/async/start"))
                assertEquals(1, hits("GET", "/async/target"))
            }
    }

    @Test
    fun `an asynchronous dispatch back to the same servlet counts it again`() {
        container
            .start("") {
                servlet("self", SelfDispatchingServlet(), "/async/self")
            }.use { app ->
                assertEquals(200, app.send("/async/self"))
                assertEquals(2, hits("GET", "/async/self"))
            }
    }

    @Test
    fun `a filter that starts asynchronous processing and dispatches counts the servlet behind it once`() {
        val defers =
            object : Filter {
                override fun doFilter(
                    request: ServletRequest,
                    response: ServletResponse,
                    chain: FilterChain,
                ) {
                    if (request.dispatcherType == jakarta.servlet.DispatcherType.REQUEST) {
                        request.startAsync().dispatch()
                    } else {
                        chain.doFilter(request, response)
                    }
                }
            }
        container
            .start("") {
                servlet("deferred", GetPostServlet(), "/async/deferred")
                filter("defers", defers, "/async/deferred")
            }.use { app ->
                assertEquals(200, app.send("/async/deferred"))
                assertEquals(1, hits("GET", "/async/deferred"))
            }
    }

    @Test
    fun `a failed POST counts an error page that declares doPost at the method the container reached it with`() {
        ErrorPageMethods.seen.clear()
        container
            .start("") {
                servlet("boom", FailingPostServlet(), "/errpost/boom")
                servlet("page", GetPostErrorPageServlet(), "/errpost/page")
                errorPage(500, "/errpost/page")
            }.use { app ->
                assertEquals(500, app.send("/errpost/boom", "POST"))
                assertEquals(1, hits("POST", "/errpost/boom"))
                val reached = ErrorPageMethods.seen.single()
                assertEquals(1, hits(reached, "/errpost/page"), "the container reached the error page with $reached")
            }
    }

    @Test
    fun `a failed POST counts nothing at an error page that declares only doGet`() {
        ErrorPageMethods.seen.clear()
        container
            .start("") {
                servlet("boom", FailingPostServlet(), "/errget/boom")
                servlet("page", GetOnlyErrorPageServlet(), "/errget/page")
                errorPage(500, "/errget/page")
            }.use { app ->
                app.send("/errget/boom", "POST")
                assertEquals(1, hits("POST", "/errget/boom"))
                assertEquals(null, endpoint("POST", "/errget/page"))
                assertEquals(ErrorPageMethods.seen.size.toLong(), hits("GET", "/errget/page"), "the page ran with ${ErrorPageMethods.seen}")
            }
    }

    @Test
    fun `a request to a servlet that is left out still declares the context`() {
        container
            .start("") {
                servlet(
                    "own",
                    io.javalin.http.servlet
                        .JavalinServlet(),
                    "/leftout/direct",
                )
                servlet("plain", GetPostServlet(), "/leftout/plain")
            }.use { app ->
                assertEquals(setOf(), declared("/leftout"))
                assertEquals(200, app.send("/leftout/direct"))
                assertEquals(setOf("GET /leftout/plain", "POST /leftout/plain"), declared("/leftout"))
                assertEquals(0, hits("GET", "/leftout/plain"))
            }
    }

    @Test
    fun `exact mappings that differ by a trailing slash or hold a star are kept as written`() {
        container
            .start("") {
                servlet("plain", GetPostServlet(), "/exact/a")
                servlet("slash", BaseGetServlet(), "/exact/a/")
                servlet("glob", BaseGetServlet(), "/exact/b*")
            }.use { app ->
                assertEquals(200, app.send("/exact/a"))
                assertEquals(200, app.send("/exact/a/"))
                assertEquals(200, app.send("/exact/b*"))
                assertEquals(1, hits("GET", "/exact/a"))
                assertEquals(1, hits("GET", "/exact/a/", EndpointTemplateKind.SERVLET_PATTERN))
                assertEquals(1, hits("GET", "/exact/b*", EndpointTemplateKind.SERVLET_PATTERN))
                assertNull(endpoint("GET", "/exact/b*"), "an exact mapping holding a star is no path template")
            }
    }

    @Test
    fun `a forward counts the first servlet and its target`() {
        container
            .start("") {
                servlet("start", ForwardingServlet("/fwd/target"), "/fwd/start")
                servlet("target", GetPostServlet(), "/fwd/target")
            }.use { app ->
                assertEquals(200, app.send("/fwd/start"))
                assertEquals(1, hits("GET", "/fwd/start"))
                assertEquals(1, hits("GET", "/fwd/target"))
            }
    }

    @Test
    fun `a filter that forwards counts the target once`() {
        val forwards =
            object : Filter {
                override fun doFilter(
                    request: ServletRequest,
                    response: ServletResponse,
                    chain: FilterChain,
                ) {
                    request.getRequestDispatcher("/ffwd/b").forward(request, response)
                }
            }
        container
            .start("") {
                servlet("a", GetPostServlet(), "/ffwd/a")
                servlet("b", GetPostServlet(), "/ffwd/b")
                filter("forwarder", forwards, "/ffwd/a")
            }.use { app ->
                assertEquals(200, app.send("/ffwd/a"))
                assertEquals(0, hits("GET", "/ffwd/a"))
                assertEquals(1, hits("GET", "/ffwd/b"))
            }
    }

    @Test
    fun `an include counts the including servlet and its target`() {
        container
            .start("") {
                servlet("start", IncludingServlet("/inc/target"), "/inc/start")
                servlet("target", GetPostServlet(), "/inc/target")
            }.use { app ->
                assertEquals(200, app.send("/inc/start"))
                assertEquals(1, hits("GET", "/inc/start"))
                assertEquals(1, hits("GET", "/inc/target"))
            }
    }

    @Test
    fun `an include counts the mapping of an included servlet that has two`() {
        container
            .start("") {
                servlet("start", IncludingServlet("/inc2/t1"), "/inc2/start")
                servlet("target", GetPostServlet(), "/inc2/t1", "/inc2/t2")
            }.use { app ->
                assertEquals(200, app.send("/inc2/start"))
                assertEquals(1, hits("GET", "/inc2/start"))
                assertEquals(1, hits("GET", "/inc2/t1"))
                assertEquals(0, hits("GET", "/inc2/t2"))
            }
    }

    @Test
    fun `a servlet called directly during an include counts nothing`() {
        val inner = GetPostServlet()
        container
            .start("") {
                servlet("start", IncludingServlet("/dinc/outer"), "/dinc/start")
                servlet("outer", DelegatingServlet(inner), "/dinc/outer")
                servlet("inner", inner, "/dinc/inner")
            }.use { app ->
                assertEquals(200, app.send("/dinc/inner"), "the container initialises the inner servlet with its own name")
                assertEquals(200, app.send("/dinc/start"))
                assertEquals(1, hits("GET", "/dinc/start"))
                assertEquals(1, hits("GET", "/dinc/outer"))
                assertEquals(1, hits("GET", "/dinc/inner"), "only the request that went to it")
            }
    }

    @Test
    fun `an include counts the exact mapping or the path mapping of a servlet that has both`() {
        for ((prefix, mappings) in listOf("/ma" to arrayOf("/ma", "/ma/*"), "/mb" to arrayOf("/mb/*", "/mb"))) {
            container
                .start("") {
                    servlet("start1", IncludingServlet(prefix), "$prefix/s1")
                    servlet("start2", IncludingServlet("$prefix/x"), "$prefix/s2")
                    servlet("multi", GetPostServlet(), *mappings)
                }.use { app ->
                    assertEquals(200, app.send("$prefix/s1"))
                    assertEquals(1, hits("GET", prefix), "an include of $prefix")
                    assertEquals(0, hits("GET", "$prefix/*"))
                    assertEquals(200, app.send("$prefix/s2"))
                    assertEquals(1, hits("GET", prefix))
                    assertEquals(1, hits("GET", "$prefix/*"), "an include of $prefix/x")
                }
        }
    }

    @Test
    fun `an include counts a path servlet at its bare prefix`() {
        container
            .start("") {
                servlet("start1", IncludingServlet("/menu"), "/bp/s1")
                servlet("menu", GetPostServlet(), "/menu/*")
            }.use { app ->
                assertEquals(200, app.send("/bp/s1"))
                assertEquals(1, hits("GET", "/menu/*"), "an include of /menu")
            }
    }

    @Test
    fun `a named dispatch counts nothing`() {
        container
            .start("") {
                servlet("start", NamedDispatchingServlet("namedtarget"), "/named/start")
                servlet("namedtarget", GetPostServlet(), "/named/target")
            }.use { app ->
                assertEquals(200, app.send("/named/start"))
                assertEquals(1, hits("GET", "/named/start"))
                assertEquals(0, hits("GET", "/named/target"))
            }
    }

    @Test
    fun `an error page dispatch counts the error page servlet`() {
        container
            .start("") {
                servlet("boom", FailingServlet(), "/err/boom")
                servlet("page", ErrorPageServlet(), "/err/page")
                errorPage(500, "/err/page")
            }.use { app ->
                assertEquals(500, app.send("/err/boom"))
                assertEquals(
                    1,
                    ErrorPageServlet.dispatches.size,
                    "the container dispatched to the error page: ${ErrorPageServlet.dispatches}",
                )
                assertEquals(1, hits("GET", "/err/boom"))
                assertEquals(1, hits("GET", "/err/page"))
            }
    }

    @Test
    fun `a filter that answers first leaves the request uncounted`() {
        val answersFirst =
            object : Filter {
                override fun doFilter(
                    request: ServletRequest,
                    response: ServletResponse,
                    chain: FilterChain,
                ) {
                    (response as HttpServletResponse).status = 202
                }
            }
        container
            .start("") {
                servlet("filtered", GetPostServlet(), "/filter/blocked")
                servlet("open", GetPostServlet(), "/filter/open")
                filter("blocker", answersFirst, "/filter/blocked")
            }.use { app ->
                assertEquals(200, app.send("/filter/open"))
                assertEquals(202, app.send("/filter/blocked"))
                assertEquals(0, hits("GET", "/filter/blocked"))
                assertEquals(1, hits("GET", "/filter/open"))
            }
    }

    @Test
    fun `the container's default and JSP servlets are left out, and a subclass of one is counted`() {
        container
            .start("") {
                containerDefaults()
                servlet("app", GetPostServlet(), "/defaults/app")
                adopterDefaultServlet("mine", "/defaults/mine/*")
            }.use { app ->
                assertEquals(200, app.send("/defaults/app"))
                val registered =
                    app.servletContext.servletRegistrations.values
                        .map { it.className }
                assertTrue(container.defaultServlets.all { it in registered }, "${container.defaultServlets} are registered: $registered")
                app.send("/defaults/missing.txt")
                app.send("/defaults/missing.jsp")
                assertNull(servletEndpoints().firstOrNull { it.routeTemplate == "*.jsp" || it.routeTemplate == "*.jspx" })
                assertEquals(
                    setOf("/defaults/mine/*"),
                    servletEndpoints().filter { !it.handlerClass.orEmpty().startsWith("$FIXTURE.") }.map { it.routeTemplate }.toSet(),
                    "only the adopter's subclass of a container servlet is declared",
                )
                app.send("/defaults/mine/x")
                val mine = servletEndpoints().filter { it.routeTemplate == "/defaults/mine/*" }
                assertTrue(mine.isNotEmpty(), "a subclass of the default servlet is adopter code")
                assertEquals(1, mine.sumOf { hits(it.verb, it.routeTemplate) })
            }
    }

    @Test
    fun `a servlet the container registers by itself is registered and left out`() {
        container
            .start("") {
                servlet("app", GetPostServlet(), "/own/app")
            }.use { app ->
                assertEquals(200, app.send("/own/app"))
                val registered =
                    app.servletContext.servletRegistrations.values
                        .map { it.className }
                assertTrue(
                    container.ownServlets.all { it in registered },
                    "the container registers ${container.ownServlets}, and its registrations are $registered",
                )
                assertEquals(setOf("GET /own/app", "POST /own/app"), declared("/own"))
            }
    }

    @Test
    fun `a servlet another module counts behind is left out, and so is a subclass of it`() {
        container
            .start("") {
                servlet(
                    "own",
                    io.javalin.http.servlet
                        .JavalinServlet(),
                    "/owned/direct",
                )
                servlet("sub", SubOfOwnedServlet(), "/owned/sub")
                servlet("plain", GetPostServlet(), "/owned/plain")
            }.use { app ->
                assertEquals(200, app.send("/owned/plain"))
                assertEquals(200, app.send("/owned/direct"))
                assertEquals(200, app.send("/owned/sub"))
                assertEquals(setOf("GET /owned/plain", "POST /owned/plain"), declared("/owned"))
            }
    }

    @Test
    fun `an extension mapping and the default mapping are servlet pattern templates`() {
        container
            .start("") {
                servlet("ext", GetPostServlet(), "*.pattern")
                servlet("fallback", BaseGetServlet(), "/")
            }.use { app ->
                assertEquals(200, app.send("/anything/at/all.pattern"))
                assertEquals(200, app.send("/no/such/path"))
                val extension = assertNotNull(endpoint("GET", "*.pattern", EndpointTemplateKind.SERVLET_PATTERN))
                assertEquals("*.pattern", extension.verbatimTemplate)
                assertNotNull(endpoint("POST", "*.pattern", EndpointTemplateKind.SERVLET_PATTERN))
                assertNotNull(endpoint("GET", "/", EndpointTemplateKind.SERVLET_PATTERN))
                assertEquals(1, hits("GET", "*.pattern", EndpointTemplateKind.SERVLET_PATTERN))
                assertEquals(1, hits("GET", "/", EndpointTemplateKind.SERVLET_PATTERN))
                val fallback = servletEndpoints().filter { it.handlerClass == "$FIXTURE.BaseGetServlet" && it.routeTemplate == "/" }
                assertEquals(
                    listOf(EndpointTemplateKind.SERVLET_PATTERN),
                    fallback.map { it.templateKind },
                    "the default mapping is no path template",
                )
            }
    }

    @Test
    fun `the context root is the path slash`() {
        container
            .start("") {
                servlet("root", GetPostServlet(), "")
            }.use { app ->
                assertEquals(200, app.send(""))
                val root = assertNotNull(endpoint("GET", "/"))
                assertEquals(EndpointTemplateKind.PATH, root.templateKind)
                assertEquals(1, hits("GET", "/"))
            }
    }

    @Test
    fun `the context path is not part of the template`() {
        container
            .start("/shop") {
                servlet("items", GetPostServlet(), "/path/items", "/path/more/*")
            }.use { app ->
                assertEquals(200, app.send("/path/items"))
                assertEquals(setOf("GET /path/items", "POST /path/items", "GET /path/more/*", "POST /path/more/*"), declared("/path"))
                assertEquals(1, hits("GET", "/path/items"))
                assertEquals(0, servletEndpoints().count { it.routeTemplate.startsWith("/shop") })
            }
    }

    @Test
    fun `a mapping added after the start is declared after the next flush, read on the flush thread`() {
        container
            .start("") {
                servlet("late", GetPostServlet(), "/late/first")
            }.use { app ->
                assertEquals(200, app.send("/late/first"))
                assertEquals(setOf("GET /late/first", "POST /late/first"), declared("/late"))

                app.addMappingAfterStart("late", "/late/second")

                assertEquals(200, app.send("/late/second"), "a request between the add and the flush is served")
                assertEquals(setOf("GET /late/first", "POST /late/first"), declared("/late"), "declared at the flush, not before")

                val flushThread = ServletTestAgent.flush()
                assertNotEquals(Thread.currentThread().name, flushThread)
                assertEquals(
                    setOf("GET /late/first", "POST /late/first", "GET /late/second", "POST /late/second"),
                    declared("/late"),
                )
                assertEquals(0, hits("GET", "/late/second"), "the request before the flush counted nothing")

                assertEquals(200, app.send("/late/second"))
                assertEquals(1, hits("GET", "/late/second"))
                assertEquals(1, hits("GET", "/late/first"))
            }
    }

    @Test
    fun `the handler is the do method that serves the verb, or service`() {
        container
            .start("") {
                servlet("inheriting", InheritingServlet(), "/join/inheriting")
                servlet("service", ProtectedServiceServlet(), "/join/service")
                servlet("generic", GenericOnlyServlet(), "/join/generic")
            }.use { app ->
                app.send("/join/inheriting")
                val get = assertNotNull(endpoint("GET", "/join/inheriting"))
                assertEquals("$FIXTURE.BaseGetServlet", get.handlerClass)
                assertEquals("doGet", get.handlerMethod)
                assertEquals(HTTP, get.handlerDescriptor)
                val post = assertNotNull(endpoint("POST", "/join/inheriting"))
                assertEquals("$FIXTURE.InheritingServlet", post.handlerClass)
                assertEquals("doPost", post.handlerMethod)

                val service = assertNotNull(endpoint("*", "/join/service"))
                assertEquals("$FIXTURE.ProtectedServiceServlet", service.handlerClass)
                assertEquals("service", service.handlerMethod)
                assertEquals(HTTP, service.handlerDescriptor)

                val generic = assertNotNull(endpoint("*", "/join/generic"))
                assertEquals("$FIXTURE.GenericOnlyServlet", generic.handlerClass)
                assertEquals("service", generic.handlerMethod)
                assertEquals("(Ljakarta/servlet/ServletRequest;Ljakarta/servlet/ServletResponse;)V", generic.handlerDescriptor)
            }
    }
}
