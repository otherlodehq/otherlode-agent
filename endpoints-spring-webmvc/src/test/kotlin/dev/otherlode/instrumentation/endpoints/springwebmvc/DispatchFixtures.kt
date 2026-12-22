package dev.otherlode.instrumentation.endpoints.springwebmvc

import net.bytebuddy.ByteBuddy
import net.bytebuddy.implementation.MethodDelegation
import net.bytebuddy.implementation.bind.annotation.Argument
import net.bytebuddy.implementation.bind.annotation.RuntimeType
import net.bytebuddy.implementation.bind.annotation.SuperMethod
import net.bytebuddy.implementation.bind.annotation.This
import net.bytebuddy.matcher.ElementMatchers.named
import org.springframework.core.annotation.AnnotationAwareOrderComparator
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.mock.web.MockServletConfig
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.RequestBuilder
import org.springframework.test.web.servlet.ResultActions
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.servlet.DispatcherServlet
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.util.ServletRequestPathUtils
import java.lang.reflect.Method
import java.util.concurrent.Callable

@RestController
class DispatchController {
    var during: () -> Unit = {}

    @GetMapping("/first")
    fun first(): String {
        during()
        return "first"
    }

    @RequestMapping("/second")
    fun second(): String = "second"

    @GetMapping("/waiting")
    fun waiting(): Callable<String> = Callable { "waiting" }

    @GetMapping("/failing")
    fun failing(): String = throw IllegalStateException("marker-6c1e")
}

fun contextOf(mockMvc: MockMvc): WebApplicationContext = mockMvc.dispatcherServlet.webApplicationContext!!

/** The lookup a filter makes on the request the dispatcher then receives. */
fun lookup(
    context: WebApplicationContext,
    request: MockHttpServletRequest,
) {
    ServletRequestPathUtils.parseAndCache(request)
    for (mapping in context.getBeansOfType(HandlerMapping::class.java).values.sortedWith(AnnotationAwareOrderComparator.INSTANCE)) {
        if (mapping.getHandler(request) != null) return
    }
}

fun MockHttpServletRequest.dispatchedAs(type: String): MockHttpServletRequest {
    dispatcherType = java.lang.Enum.valueOf(dispatcherType.javaClass, type)
    return this
}

/** The request a container dispatches again under [type]: the same attributes, another path. */
fun MockHttpServletRequest.dispatchedTo(
    path: String,
    type: String,
): MockHttpServletRequest {
    val target = MockHttpServletRequest(servletContext, method, path).dispatchedAs(type)
    for (name in attributeNames) {
        if (name != ServletRequestPathUtils.PATH_ATTRIBUTE) target.setAttribute(name, getAttribute(name))
    }
    return target
}

fun MockMvc.dispatch(request: MockHttpServletRequest): ResultActions = perform(RequestBuilder { request })

// JUnit reflects over every method here before a test installs the module, so none may name DispatcherServlet in its signature.
class OwnLookup {
    companion object {
        @JvmStatic
        @RuntimeType
        fun getHandler(
            @This servlet: Any,
            @Argument(0) request: Any,
        ): Any? {
            for (mapping in (servlet as DispatcherServlet).handlerMappings.orEmpty()) {
                val getHandler = HandlerMapping::class.java.methods.first { it.name == "getHandler" }
                getHandler.invoke(mapping, request)?.let { return it }
            }
            return null
        }
    }
}

/** Looks a request under `/v2` up again without that prefix when no handler takes it as it is. */
class PrefixFallback {
    companion object {
        @JvmStatic
        @RuntimeType
        fun getHandler(
            @SuperMethod superMethod: Method,
            @This servlet: Any,
            @Argument(0) request: Any,
        ): Any? {
            superMethod.invoke(servlet, request)?.let { return it }
            val original = request as MockHttpServletRequest
            val uri = original.requestURI.orEmpty()
            if (!uri.startsWith("/v2/")) return null
            val stripped = MockHttpServletRequest(original.servletContext, original.method, uri.removePrefix("/v2"))
            ServletRequestPathUtils.parseAndCache(stripped)
            return superMethod.invoke(servlet, stripped)
        }
    }
}

/** A `DispatcherServlet` subclass whose `getHandler` is the one of [lookup]. */
fun dispatcherWithItsOwnLookup(
    context: WebApplicationContext,
    lookup: Class<*> = OwnLookup::class.java,
): (MockHttpServletRequest) -> Int {
    val servletClass =
        ByteBuddy()
            .subclass(DispatcherServlet::class.java)
            .method(named("getHandler"))
            .intercept(MethodDelegation.to(lookup))
            .make()
            .load(lookup.classLoader)
            .loaded
    val servlet = servletClass.getConstructor(WebApplicationContext::class.java).newInstance(context)
    servlet.init(MockServletConfig(context.servletContext))
    val captured: Any = servlet
    return { request ->
        val response = MockHttpServletResponse()
        (captured as DispatcherServlet).service(request, response)
        response.status
    }
}
