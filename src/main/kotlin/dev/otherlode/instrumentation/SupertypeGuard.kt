package dev.otherlode.instrumentation

import net.bytebuddy.agent.builder.AgentBuilder
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.dynamic.ClassFileLocator
import net.bytebuddy.jar.asm.ClassReader
import net.bytebuddy.pool.TypePool

internal class SupertypeGuard(
    private val classFileCache: ClassFileByteCache,
) {
    fun missingSupertype(
        type: TypeDescription,
        classLoader: ClassLoader?,
        ownClassFile: () -> ByteArray?,
    ): String? {
        val locator = classFileCache.locatorFor(classLoader)
        val namedByClassFile by lazy(LazyThreadSafetyMode.NONE) { ownClassFile()?.let(::supertypesOf) }
        for (supertype in listOfNotNull(type.superClass) + type.interfaces) {
            val name = supertype.asErasure().name
            val missing = firstMissing(listOf(name), locator, hashSetOf(type.name)) ?: continue
            if (namedByClassFile?.contains(name) != false) return missing
        }
        return null
    }

    private fun firstMissing(
        names: List<String>,
        locator: ClassFileLocator,
        seen: MutableSet<String>,
    ): String? {
        for (name in names) {
            if (name.startsWith(JAVA_PREFIX)) continue
            if (!seen.add(name)) continue
            val header = headerOf(name, locator) ?: return name
            firstMissing(header, locator, seen)?.let { return it }
        }
        return null
    }

    private fun headerOf(
        name: String,
        locator: ClassFileLocator,
    ): List<String>? {
        val resolution = locator.locate(name)
        return if (resolution.isResolved) supertypesOf(resolution.resolve()) else null
    }

    private fun supertypesOf(classFile: ByteArray): List<String>? =
        try {
            val reader = ClassReader(classFile)
            (listOfNotNull(reader.superName) + reader.interfaces).map { it.replace('/', '.') }
        } catch (_: RuntimeException) {
            null
        }

    private companion object {
        const val JAVA_PREFIX = "java."
    }
}

internal class SupertypeRefusal private constructor(
    message: String,
    val logged: Boolean = false,
) : IllegalStateException(message) {
    internal companion object {
        fun undefinable(supertype: String) =
            SupertypeRefusal(
                "cannot be defined: its supertype $supertype could not be read from its loader, so it is not instrumented",
            )

        fun blindLoader(reason: String) = SupertypeRefusal(reason, logged = true)
    }
}
