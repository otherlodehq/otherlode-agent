package dev.otherlode.instrumentation.endpoints.jaxrs

import net.bytebuddy.description.annotation.AnnotationSource
import net.bytebuddy.description.method.MethodDescription

private val JERSEY_METHOD_ANNOTATIONS = inBothNamespaces("Path", "Produces", "Consumes")
private val JERSEY_PARAMETER_ANNOTATIONS =
    inBothNamespaces("PathParam", "QueryParam", "MatrixParam", "HeaderParam", "CookieParam", "FormParam", "DefaultValue", "Encoded") +
        inBothNamespaces("core.Context")

internal enum class InheritanceRules {
    JERSEY {
        override fun stopsAt(method: MethodDescription.InDefinedShape): Boolean =
            method.carries { it in JERSEY_METHOD_ANNOTATIONS } ||
                verbOf(method) != null ||
                method.parameters.any { parameter -> parameter.carries { it in JERSEY_PARAMETER_ANNOTATIONS } }
    },
    QUARKUS_REST {
        override fun stopsAt(method: MethodDescription.InDefinedShape): Boolean =
            method.carries { it in PATH_NAMES } || verbOf(method) != null
    },
    SPECIFICATION {
        override fun stopsAt(method: MethodDescription.InDefinedShape): Boolean =
            method.carries { name -> NAMESPACES.any { name.startsWith("$it.") } } || verbOf(method) != null
    }, ;

    abstract fun stopsAt(method: MethodDescription.InDefinedShape): Boolean
}

private fun inBothNamespaces(vararg names: String): Set<String> =
    NAMESPACES.flatMap { namespace -> names.map { "$namespace.$it" } }.toSet()

private fun AnnotationSource.carries(matches: (String) -> Boolean): Boolean = declaredAnnotations.any { matches(it.annotationType.name) }
