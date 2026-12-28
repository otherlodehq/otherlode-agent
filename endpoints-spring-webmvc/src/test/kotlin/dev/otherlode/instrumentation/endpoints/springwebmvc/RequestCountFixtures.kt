package dev.otherlode.instrumentation.endpoints.springwebmvc

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.springframework.context.ApplicationContext
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.context.WebApplicationContext
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.function.RouterFunction
import org.springframework.web.util.ServletRequestPathUtils
import java.util.concurrent.Callable

@RestController
class AsyncController {
    @GetMapping("/async")
    fun async(): Callable<String> = Callable { "async" }
}

@RestController
class OptionsController {
    @RequestMapping(path = ["/opt"], method = [RequestMethod.OPTIONS])
    fun options(): String = "options"
}

fun introspectorLookup(
    context: WebApplicationContext,
    uri: String,
) {
    val introspectorClass =
        runCatching { Class.forName("org.springframework.web.servlet.handler.HandlerMappingIntrospector") }.getOrNull()
    assumeTrue(introspectorClass != null, "Spring 7.1 removed HandlerMappingIntrospector")
    val introspector = introspectorClass!!.getConstructor().newInstance()
    introspectorClass.getMethod("setApplicationContext", ApplicationContext::class.java).invoke(introspector, context)
    introspectorClass.getMethod("afterPropertiesSet").invoke(introspector)
    introspectorClass.methods.single { it.name == "getCorsConfiguration" }.invoke(introspector, MockHttpServletRequest("GET", uri))
}

fun lookupOutsideDispatcher(
    context: WebApplicationContext,
    uri: String,
) {
    for (mapping in context.getBeansOfType(HandlerMapping::class.java).values) {
        val request = MockHttpServletRequest("GET", uri)
        ServletRequestPathUtils.parseAndCache(request)
        runCatching { mapping.getHandler(request) }
    }
}

fun initialisedRouterFunctionMapping(routerFunction: RouterFunction<*>): Any {
    // This code reaches RouterFunctionMapping by name, so no class file here loads it before install runs.
    val mappingClass = Class.forName("org.springframework.web.servlet.function.support.RouterFunctionMapping")
    val mapping = mappingClass.getConstructor(RouterFunction::class.java).newInstance(routerFunction)
    mappingClass.getMethod("afterPropertiesSet").invoke(mapping)
    return mapping
}
