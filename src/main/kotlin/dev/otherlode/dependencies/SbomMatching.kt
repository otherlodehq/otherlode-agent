package dev.otherlode.dependencies

import dev.otherlode.export.DependencyIdentitySource
import dev.otherlode.sbom.SbomIndex

internal fun ListedDependency.matchedWith(
    index: SbomIndex?,
    fileName: String,
    sha1: () -> String?,
): ListedDependency {
    if (index == null || !index.isFound) return this
    val pom = if (identitySource == DependencyIdentitySource.POM_PROPERTIES) identities else emptyList()
    val result = index.match(runCatching(sha1).getOrNull(), fileName, pom)
    return copy(sbomMatch = result.match, sbomRef = result.ref)
}
