package dev.otherlode.instrumentation.endpoints.servlet

import net.bytebuddy.jar.asm.ClassReader
import net.bytebuddy.jar.asm.ClassVisitor
import net.bytebuddy.jar.asm.MethodVisitor
import net.bytebuddy.jar.asm.Opcodes
import java.util.Collections
import java.util.WeakHashMap

private const val JAVALIN_COVERED = "io/javalin/router/ParsedEndpoint.class"
private const val KTOR_COVERED = "io/ktor/server/routing/Route.class"

// A value is a class file found only in the releases the owning module covers; a loader without it does not own
// the servlet. Null means its module covers, or visibly switches off, every release that has the class.
internal val OWNED_SERVLETS: Map<String, String?> =
    mapOf(
        "org.springframework.web.servlet.DispatcherServlet" to null,
        "org.glassfish.jersey.servlet.ServletContainer" to null,
        "org.jboss.resteasy.plugins.server.servlet.HttpServletDispatcher" to null,
        "org.jboss.resteasy.plugins.server.servlet.HttpServlet30Dispatcher" to null,
        "org.apache.cxf.transport.servlet.CXFServlet" to null,
        "org.apache.cxf.jaxrs.servlet.CXFNonSpringJaxrsServlet" to null,
        "io.micronaut.servlet.engine.DefaultMicronautServlet" to null,
        "io.ktor.server.servlet.ServletApplicationEngine" to KTOR_COVERED,
        "io.ktor.server.servlet.jakarta.ServletApplicationEngine" to KTOR_COVERED,
        "io.javalin.http.servlet.JavalinServlet" to JAVALIN_COVERED,
        "io.javalin.jetty.JavalinJettyServlet" to JAVALIN_COVERED,
    )

private val JETTY_EE = listOf("ee8", "ee9", "ee10", "ee11")

internal val CONTAINER_SERVLETS: Set<String> =
    buildSet {
        add("org.apache.catalina.servlets.DefaultServlet")
        add("org.apache.jasper.servlet.JspServlet")
        add("org.eclipse.jetty.servlet.DefaultServlet")
        add("org.eclipse.jetty.servlet.NoJspServlet")
        add("org.eclipse.jetty.jsp.JettyJspServlet")
        add("org.eclipse.jetty.servlet.ServletHandler\$Default404Servlet")
        for (ee in JETTY_EE) {
            add("org.eclipse.jetty.$ee.servlet.DefaultServlet")
            add("org.eclipse.jetty.$ee.servlet.NoJspServlet")
            add("org.eclipse.jetty.$ee.jsp.JettyJspServlet")
            add("org.eclipse.jetty.$ee.servlet.ServletHandler\$Default404Servlet")
        }
        add("io.undertow.servlet.handlers.DefaultServlet")
        add("io.quarkus.undertow.runtime.QuarkusErrorServlet")
    }

internal class Handler(
    val className: String,
    val methodName: String,
    val descriptor: String,
)

internal class ServedVerb(
    val verb: String,
    val requests: List<String>,
    val handler: Handler,
)

internal sealed interface ServletShape {
    data object Left : ServletShape

    data object NoService : ServletShape

    class Counted(
        val entryClass: String,
        val verbs: List<ServedVerb>,
    ) : ServletShape
}

internal class UnreadableServlet(
    message: String,
) : RuntimeException(message)

private class MethodInfo(
    val name: String,
    val descriptor: String,
    val access: Int,
) {
    val concrete: Boolean get() = access and Opcodes.ACC_ABSTRACT == 0
}

private class ClassInfo(
    val name: String,
    val superName: String?,
    val interfaces: List<String>,
    val hidesService: Boolean,
    val methods: List<MethodInfo>,
)

private val DO_METHODS = linkedMapOf("doGet" to "GET", "doPost" to "POST", "doPut" to "PUT", "doDelete" to "DELETE")
private val OWN_VERB_METHODS = linkedMapOf("doHead" to "HEAD", "doOptions" to "OPTIONS", "doTrace" to "TRACE")
private val NAMESPACES = listOf("javax", "jakarta")
private val SERVICE_DESCRIPTOR = Regex("\\(L(javax|jakarta)/servlet/ServletRequest;L(javax|jakarta)/servlet/ServletResponse;\\)V")

internal class ServletShapes {
    private val byLoader = Collections.synchronizedMap(WeakHashMap<ClassLoader, MutableMap<String, ServletShape>>())

    fun of(
        className: String,
        loader: ClassLoader,
    ): ServletShape {
        val cache = byLoader.getOrPut(loader) { Collections.synchronizedMap(HashMap()) }
        cache[className]?.let { return it }
        return read(className, loader).also { cache[className] = it }
    }

    private fun read(
        className: String,
        loader: ClassLoader,
    ): ServletShape {
        if (className in CONTAINER_SERVLETS) return ServletShape.Left
        val chain = ArrayList<ClassInfo>()
        var current: String? = className
        while (current != null && !isServletApi(current) && current != "java.lang.Object") {
            if (OWNED_SERVLETS.containsKey(current) && ownerCovers(OWNED_SERVLETS[current], loader)) return ServletShape.Left
            val info =
                readClass(loader, current) ?: throw UnreadableServlet("the class file of $current (servlet $className) cannot be read")
            chain += info
            current = info.superName
        }
        val root = current.orEmpty()
        val namespace = NAMESPACES.firstOrNull { root.startsWith("$it.servlet.") }
        return if (namespace != null && root == "$namespace.servlet.http.HttpServlet") {
            httpServletShape(namespace, chain, loader)
        } else {
            genericShape(chain, loader)
        }
    }

    private fun ownerCovers(
        coveredRelease: String?,
        loader: ClassLoader,
    ): Boolean = coveredRelease == null || loader.getResource(coveredRelease) != null

    private fun httpServletShape(
        namespace: String,
        chain: List<ClassInfo>,
        loader: ClassLoader,
    ): ServletShape {
        val httpArguments = "(L$namespace/servlet/http/HttpServletRequest;L$namespace/servlet/http/HttpServletResponse;)V"
        val serviceArguments = "(L$namespace/servlet/ServletRequest;L$namespace/servlet/ServletResponse;)V"
        val entryClass =
            chain.firstOrNull { it.declares("service", serviceArguments, publicOnly = true) }?.dotted
                ?: "$namespace.servlet.http.HttpServlet"

        val overridingService = chain.firstOrNull { it.declares("service", httpArguments) || it.declares("service", serviceArguments) }
        if (overridingService != null) {
            val descriptor = if (overridingService.declares("service", httpArguments)) httpArguments else serviceArguments
            val handler = Handler(overridingService.dotted, "service", descriptor)
            return ServletShape.Counted(entryClass, listOf(ServedVerb("*", listOf("*"), handler)))
        }

        fun handlerFor(method: String): Handler? =
            chain.firstOrNull { it.declares(method, httpArguments) }?.let { Handler(it.dotted, method, httpArguments) }

        val verbs = ArrayList<ServedVerb>()
        val head = handlerFor("doHead")
        for ((method, verb) in DO_METHODS) {
            val handler = handlerFor(method) ?: continue
            verbs += ServedVerb(verb, if (verb == "GET" && head == null) listOf("GET", "HEAD") else listOf(verb), handler)
        }
        for ((method, verb) in OWN_VERB_METHODS) {
            val handler = handlerFor(method) ?: continue
            verbs += ServedVerb(verb, listOf(verb), handler)
        }
        val patch = handlerFor("doPatch")
        if (patch != null && apiDeclaresDoPatch(loader, namespace)) verbs += ServedVerb("PATCH", listOf("PATCH"), patch)
        if (verbs.isEmpty() && chain.any { it.hidesService }) return ServletShape.NoService
        return ServletShape.Counted(entryClass, verbs)
    }

    private fun genericShape(
        chain: List<ClassInfo>,
        loader: ClassLoader,
    ): ServletShape {
        val entry =
            chain.firstOrNull { it.service() != null }
                ?: inheritedDefaults(chain, loader).firstOrNull()
                ?: return ServletShape.NoService
        val handler = Handler(entry.dotted, "service", checkNotNull(entry.service()).descriptor)
        return ServletShape.Counted(entry.dotted, listOf(ServedVerb("*", listOf("*"), handler)))
    }

    private fun ClassInfo.service(): MethodInfo? =
        methods.firstOrNull {
            it.name == "service" && it.concrete && it.access and Opcodes.ACC_PUBLIC != 0 && SERVICE_DESCRIPTOR.matches(it.descriptor)
        }

    private fun inheritedDefaults(
        chain: List<ClassInfo>,
        loader: ClassLoader,
    ): List<ClassInfo> {
        val found = LinkedHashMap<String, ClassInfo>()
        val overridden = HashSet<String>()
        val seen = HashSet<Pair<String, Boolean>>()

        fun walk(
            info: ClassInfo,
            belowDefault: Boolean,
        ) {
            for (name in info.interfaces) {
                if (isServletApi(name) || name.startsWith("java.") || !seen.add(name to belowDefault)) continue
                val iface = readClass(loader, name) ?: throw UnreadableServlet("the class file of $name cannot be read")
                val declares = iface.service() != null
                if (declares) found[name] = iface
                if (declares && belowDefault) overridden += name
                walk(iface, belowDefault || declares)
            }
        }
        chain.forEach { walk(it, belowDefault = false) }
        return found.filterKeys { it !in overridden }.values.toList()
    }

    private val patchByLoader = Collections.synchronizedMap(WeakHashMap<ClassLoader, MutableMap<String, Boolean>>())

    private fun apiDeclaresDoPatch(
        loader: ClassLoader,
        namespace: String,
    ): Boolean =
        patchByLoader
            .getOrPut(loader) { Collections.synchronizedMap(HashMap()) }
            .getOrPut(namespace) {
                readClass(loader, "$namespace.servlet.http.HttpServlet")?.methods?.any { it.name == "doPatch" } ?: false
            }

    private fun isServletApi(name: String): Boolean = NAMESPACES.any { name.startsWith("$it.servlet.") }

    private val ClassInfo.dotted: String get() = name.replace('/', '.')

    private fun ClassInfo.declares(
        name: String,
        descriptor: String,
        publicOnly: Boolean = false,
    ): Boolean =
        methods.any {
            it.name == name && it.descriptor == descriptor && it.concrete && (!publicOnly || it.access and Opcodes.ACC_PUBLIC != 0)
        }

    private fun readClass(
        loader: ClassLoader,
        className: String,
    ): ClassInfo? {
        val stream = loader.getResourceAsStream(className.replace('.', '/') + ".class") ?: return null
        return stream.use { input ->
            val methods = ArrayList<MethodInfo>()
            var hidesService = false
            val reader = ClassReader(input)
            reader.accept(
                object : ClassVisitor(Opcodes.ASM9) {
                    override fun visitMethod(
                        access: Int,
                        name: String,
                        descriptor: String,
                        signature: String?,
                        exceptions: Array<out String>?,
                    ): MethodVisitor? {
                        if (access and Opcodes.ACC_SYNTHETIC == 0) {
                            methods += MethodInfo(name, descriptor, access)
                        } else if (name == "service") {
                            hidesService = true
                        }
                        return null
                    }
                },
                ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES,
            )
            ClassInfo(
                reader.className.replace('/', '.'),
                reader.superName?.replace('/', '.'),
                reader.interfaces.map { it.replace('/', '.') },
                hidesService,
                methods,
            )
        }
    }
}
