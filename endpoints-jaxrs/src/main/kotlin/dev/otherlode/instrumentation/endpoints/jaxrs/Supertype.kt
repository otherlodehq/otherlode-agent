package dev.otherlode.instrumentation.endpoints.jaxrs

import dev.otherlode.instrumentation.endpoints.api.SupertypeResolver
import net.bytebuddy.description.method.MethodDescription
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.pool.TypePool

private val WRAPPERS =
    mapOf(
        "Z" to "Ljava/lang/Boolean;",
        "B" to "Ljava/lang/Byte;",
        "C" to "Ljava/lang/Character;",
        "S" to "Ljava/lang/Short;",
        "I" to "Ljava/lang/Integer;",
        "J" to "Ljava/lang/Long;",
        "F" to "Ljava/lang/Float;",
        "D" to "Ljava/lang/Double;",
    )

internal class Supertype(
    private val type: TypeDescription,
    private val resolver: SupertypeResolver,
    private val rules: InheritanceRules,
    private val typeArguments: Map<String, String> = emptyMap(),
) {
    val name: String get() = type.name

    val superclass: Supertype? by lazy(LazyThreadSafetyMode.NONE) { resolver.superErasure(type)?.let(::above) }

    val interfaces: List<Supertype> by lazy(LazyThreadSafetyMode.NONE) { resolver.interfaceErasures(type).map(::above) }

    private val inheritable: Map<String, List<MethodDescription.InDefinedShape>> by lazy(LazyThreadSafetyMode.NONE) {
        type.declaredMethods.filter { it.isPublic && rules.stopsAt(it) }.groupBy { it.internalName }
    }

    fun overriddenBy(method: MethodDescription.InDefinedShape): MethodDescription.InDefinedShape? =
        runCatching {
            val candidates = inheritable[method.internalName].orEmpty()
            candidates.firstOrNull { parameters(it) == parameters(method) } ?: candidates.firstOrNull { isOverridden(it, method) }
        }.getOrNull()

    private fun above(supertype: TypeDescription): Supertype =
        Supertype(
            supertype,
            resolver,
            rules,
            try {
                argumentsOf(supertype)
            } catch (_: Exception) {
                emptyMap()
            } catch (_: LinkageError) {
                emptyMap()
            },
        )

    private fun argumentsOf(supertype: TypeDescription): Map<String, String> {
        val written =
            parameterized(supertype.name) { type.superClass }
                ?: type.interfaces.let { all -> all.indices.firstNotNullOfOrNull { parameterized(supertype.name) { all[it] } } }
                ?: return emptyMap()
        val arguments = written.typeArguments.map { erased(it, typeArguments) }
        return supertype.typeVariables
            .map { it.symbol }
            .zip(arguments)
            .toMap()
    }

    private fun isOverridden(
        candidate: MethodDescription.InDefinedShape,
        overrider: MethodDescription.InDefinedShape,
    ): Boolean {
        if (candidate.parameters.size != overrider.parameters.size) return false
        val inScope = typeArguments - candidate.typeVariables.map { it.symbol }.toSet()
        return candidate.parameters.zip(overrider.parameters).all { (inherited, own) ->
            val expected = erased(inherited.type, inScope)
            val actual = own.type.asErasure().descriptor
            val filledIn = inherited.type.sort.isTypeVariable
            when (rules) {
                InheritanceRules.JERSEY ->
                    expected == actual &&
                        (filledIn || inherited.type == own.type || (inherited.type.sort.isNonGeneric && own.type.sort.isNonGeneric))
                else -> expected == actual || (filledIn && expected == WRAPPERS[actual])
            }
        }
    }

    private fun parameters(method: MethodDescription): String = method.descriptor.substringBefore(')')

    private fun parameterized(
        name: String,
        read: () -> TypeDescription.Generic?,
    ): TypeDescription.Generic? =
        try {
            read()?.takeIf { it.sort.isParameterized && nameOf(it) == name }
        } catch (_: TypePool.Resolution.NoSuchTypeException) {
            null
        }

    private fun nameOf(supertype: TypeDescription.Generic): String =
        try {
            supertype.asErasure().name
        } catch (e: TypePool.Resolution.NoSuchTypeException) {
            e.name
        }

    private fun erased(
        written: TypeDescription.Generic,
        arguments: Map<String, String>,
    ): String {
        val component = if (written.sort.isGenericArray) written.componentType else null
        return when {
            component != null -> "[" + erased(component, arguments)
            written.sort.isTypeVariable -> arguments[written.symbol] ?: erased(written.upperBounds.first(), arguments)
            else -> written.asErasure().descriptor
        }
    }
}
