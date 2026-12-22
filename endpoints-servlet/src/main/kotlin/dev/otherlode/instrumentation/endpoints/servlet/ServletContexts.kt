package dev.otherlode.instrumentation.endpoints.servlet

import dev.otherlode.bootstrap.OtherlodeEndpoints
import dev.otherlode.bootstrap.OtherlodeLoggers
import java.lang.ref.WeakReference
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

internal const val MODULE_NAME = "servlet"

private val CONTEXT_TYPES = setOf("javax.servlet.ServletContext", "jakarta.servlet.ServletContext")

private class Registration(
    val name: String,
    val className: String?,
    val mappings: List<String>,
)

private class ServletApi(
    contextType: Class<*>,
) {
    private val registrations: Method
    private val classLoader: Method
    private val name: Method
    private val className: Method
    private val mappings: Method

    init {
        val context = findContextInterface(contextType) ?: throw IllegalArgumentException("${contextType.name} is no servlet context")
        val namespace = context.name.removeSuffix(".ServletContext")
        val loader = context.classLoader
        val registration = Class.forName("$namespace.ServletRegistration", false, loader)
        val base = Class.forName("$namespace.Registration", false, loader)
        registrations = context.getMethod("getServletRegistrations")
        classLoader = context.getMethod("getClassLoader")
        name = base.getMethod("getName")
        className = base.getMethod("getClassName")
        mappings = registration.getMethod("getMappings")
    }

    fun registrationsOf(context: Any): List<Registration> {
        val all = invoke(registrations, context) as Map<*, *>
        return all.values.filterNotNull().map {
            Registration(
                invoke(name, it) as String,
                invoke(className, it) as String?,
                (invoke(mappings, it) as Collection<*>).filterIsInstance<String>(),
            )
        }
    }

    fun loaderOf(context: Any): ClassLoader = (invoke(classLoader, context) as ClassLoader?) ?: context.javaClass.classLoader

    private fun invoke(
        method: Method,
        target: Any,
    ): Any? =
        try {
            method.invoke(target)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }

    private fun findContextInterface(type: Class<*>): Class<*>? {
        var current: Class<*>? = type
        while (current != null) {
            for (candidate in current.interfaces) {
                if (candidate.name in CONTEXT_TYPES) return candidate
                findContextInterface(candidate)?.let { return it }
            }
            current = current.superclass
        }
        return null
    }

    companion object {
        private val byContextClass =
            object : ClassValue<ServletApi>() {
                override fun computeValue(type: Class<*>): ServletApi = ServletApi(type)
            }

        fun of(context: Any): ServletApi = byContextClass.get(context.javaClass)
    }
}

private const val NO_SERVICE_LOG_LIMIT = 16

private class UnsupportedMapping(
    message: String,
) : RuntimeException(message)

private class Held(
    context: Any,
) : WeakReference<Any>(context) {
    val declared = HashSet<String>()
}

internal class ServletContexts(
    private val shapes: ServletShapes,
) {
    private val lock = Any()
    private val log by lazy { OtherlodeLoggers.get(ServletModule::class.java.name) }
    private val noServiceLogged = HashSet<String>()

    @Volatile
    private var held: Array<Held> = emptyArray()

    fun declare(context: Any) {
        if (isHeld(context)) return
        synchronized(lock) {
            if (isHeld(context)) return
            val entry = Held(context)
            refresh(entry, context, dropDestroyed = false)
            held = (held.filter { it.get() != null } + entry).toTypedArray()
        }
    }

    fun refreshAll() {
        synchronized(lock) {
            held = held.filter { it.get() != null }.toTypedArray()
            val destroyed = HashSet<Held>()
            for (entry in held) {
                val context = entry.get() ?: continue
                if (!refresh(entry, context, dropDestroyed = true)) destroyed += entry
            }
            if (destroyed.isNotEmpty()) held = held.filter { it !in destroyed }.toTypedArray()
        }
    }

    private fun isHeld(context: Any): Boolean {
        val snapshot = held
        for (i in snapshot.indices) {
            if (snapshot[i].get() === context) return true
        }
        return false
    }

    private fun refresh(
        entry: Held,
        context: Any,
        dropDestroyed: Boolean,
    ): Boolean {
        if (OtherlodeEndpoints.isDisabled(MODULE_NAME)) return true
        try {
            val api = ServletApi.of(context)
            val loader: ClassLoader
            val registrations: List<Registration>
            try {
                loader = api.loaderOf(context)
                registrations = api.registrationsOf(context)
            } catch (e: IllegalStateException) {
                if (dropDestroyed) return false
                throw e
            }
            val pending = mutableListOf<Triple<Registration, String, ServletShape.Counted>>()
            val skipped = mutableListOf<String>()
            for (registration in registrations) {
                for (mapping in registration.mappings) {
                    val id = declaredId(registration, mapping)
                    if (id in entry.declared) continue
                    val className =
                        registration.className ?: throw UnreadableServlet("servlet ${registration.name} has no class name")
                    when (val shape = shapes.of(className, loader)) {
                        is ServletShape.Left -> skipped += id
                        is ServletShape.NoService -> {
                            skipped += id
                            logNoService(className)
                        }
                        is ServletShape.Counted -> pending += Triple(registration, mapping, shape)
                    }
                }
            }
            for ((registration, mapping, _) in pending) {
                readMapping(mapping)
                    ?: throw UnsupportedMapping(
                        "servlet ${registration.name} is mapped by \"$mapping\", which is none of the five forms the servlet specification defines",
                    )
            }
            for ((registration, mapping, shape) in pending) {
                register(context, registration, mapping, shape)
                entry.declared += declaredId(registration, mapping)
            }
            entry.declared += skipped
        } catch (t: Throwable) {
            val reason = if (t is UnsupportedMapping || t is UnreadableServlet) t.message ?: t.javaClass.name else t.javaClass.name
            OtherlodeEndpoints.moduleDisabled(MODULE_NAME, OtherlodeEndpoints.KIND_ROUTE_WALK_FAILED, reason)
        }
        return true
    }

    private fun logNoService(className: String) {
        if (noServiceLogged.size >= NO_SERVICE_LOG_LIMIT || !noServiceLogged.add(className)) return
        log.log(
            System.Logger.Level.WARNING,
            "otherlode: servlet: $className has no service method the agent can count, so it declares no endpoint",
        )
    }

    private fun register(
        context: Any,
        registration: Registration,
        mapping: String,
        shape: ServletShape.Counted,
    ) {
        val form = checkNotNull(readMapping(mapping))
        for (served in shape.verbs) {
            for (request in served.requests) {
                OtherlodeEndpoints.register(
                    MODULE_NAME,
                    listOf(context, registration.name, mapping, request, shape.entryClass),
                    served.verb,
                    form.template,
                    null,
                    served.handler.className,
                    served.handler.methodName,
                    served.handler.descriptor,
                    form.kind,
                )
            }
        }
    }

    private fun declaredId(
        registration: Registration,
        mapping: String,
    ): String = registration.name + "\u0000" + mapping
}
