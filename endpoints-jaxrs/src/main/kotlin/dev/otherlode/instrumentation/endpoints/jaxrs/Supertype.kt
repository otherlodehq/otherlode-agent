package dev.otherlode.instrumentation.endpoints.jaxrs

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
    val type: TypeDescription,
    private val typeArguments: Map<String, String> = emptyMap(),
) {
    fun above(supertype: TypeDescription): Supertype {
        val written =
            parameterized(supertype.name) { type.superClass }
                ?: type.interfaces.let { all -> all.indices.firstNotNullOfOrNull { parameterized(supertype.name) { all[it] } } }
                ?: return Supertype(supertype)
        val arguments = written.typeArguments.map { erased(it, typeArguments) }
        return Supertype(
            supertype,
            supertype.typeVariables
                .map { it.symbol }
                .zip(arguments)
                .toMap(),
        )
    }

    fun isOverridden(
        candidate: MethodDescription.InDefinedShape,
        overrider: MethodDescription.InDefinedShape,
        primitiveForTypeArgument: Boolean,
    ): Boolean {
        if (candidate.internalName != overrider.internalName) return false
        if (parameters(candidate) == parameters(overrider)) return true
        if (candidate.parameters.size != overrider.parameters.size) return false
        val inScope = typeArguments - candidate.typeVariables.map { it.symbol }.toSet()
        return candidate.parameters.zip(overrider.parameters).all { (inherited, own) ->
            val expected = erased(inherited.type, inScope)
            val actual = own.type.asErasure().descriptor
            expected == actual || (primitiveForTypeArgument && inherited.type.sort.isTypeVariable && expected == WRAPPERS[actual])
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
