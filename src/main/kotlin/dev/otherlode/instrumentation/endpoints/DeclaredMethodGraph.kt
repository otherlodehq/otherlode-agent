package dev.otherlode.instrumentation.endpoints

import net.bytebuddy.description.method.MethodDescription
import net.bytebuddy.description.type.TypeDefinition
import net.bytebuddy.description.type.TypeDescription
import net.bytebuddy.dynamic.scaffold.MethodGraph
import net.bytebuddy.matcher.ElementMatchers.isVirtual

// Resolves no supertype: another agent can add an interface that has no class file.
// Keeps bridges: kotlinc flags the copy of an inherited interface method as a bridge and not as synthetic.
internal object DeclaredMethodGraph : MethodGraph.Compiler.AbstractBase() {
    override fun compile(
        typeDefinition: TypeDefinition,
        viewPoint: TypeDescription,
    ): MethodGraph.Linked {
        val nodes = LinkedHashMap<MethodDescription.SignatureToken, MethodGraph.Node>()
        for (method in typeDefinition.declaredMethods.filter(isVirtual())) {
            nodes[method.asSignatureToken()] = MethodGraph.Node.Simple(method)
        }
        return MethodGraph.Linked.Delegation(MethodGraph.Simple(nodes), MethodGraph.Empty.INSTANCE, emptyMap())
    }
}
