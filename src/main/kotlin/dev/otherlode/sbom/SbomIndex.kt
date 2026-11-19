package dev.otherlode.sbom

import dev.otherlode.export.DependencyIdentity
import dev.otherlode.export.SbomMatch
import dev.otherlode.export.SbomReport
import dev.otherlode.export.SbomScope
import dev.otherlode.export.SbomState

internal class MatchComponent(
    val ref: String,
    val group: String?,
    val name: String,
    val version: String,
    val classifier: String?,
    val sha1: String?,
    val scope: SbomScope = SbomScope.UNSPECIFIED,
) {
    val fileNames: Set<String> by lazy {
        val base = if (version.isEmpty()) name else "$name-$version"
        val stem = classifier?.let { "$base-$it" } ?: base
        listOfNotNull("$stem.jar", group?.let { "$it-$stem.jar" }).toSet()
    }
}

internal data class SbomMatchResult(
    val match: SbomMatch,
    val ref: String?,
) {
    companion object {
        val UNSPECIFIED = SbomMatchResult(SbomMatch.UNSPECIFIED, null)
    }
}

internal class SbomIndex(
    val report: SbomReport,
    components: List<MatchComponent> = emptyList(),
) {
    private val byHash: Map<String, List<MatchComponent>> =
        components.filter { it.sha1 != null }.groupBy { it.sha1!! }
    private val unhashed: List<MatchComponent> = components.filter { it.sha1 == null }

    val isFound: Boolean
        get() = report.state == SbomState.FOUND

    fun match(
        sha1: String?,
        fileName: String,
        pom: List<DependencyIdentity>,
    ): SbomMatchResult {
        if (!isFound) return SbomMatchResult.UNSPECIFIED
        if (sha1 == null && byHash.isNotEmpty()) return SbomMatchResult(SbomMatch.AMBIGUOUS, null)
        val hashed = sha1?.let { byHash[it.lowercase()] }.orEmpty()
        if (hashed.isNotEmpty()) return result(hashed)
        val named =
            unhashed.filter { component ->
                fileName in component.fileNames &&
                    (pom.isEmpty() || pom.any { it.groupId.orEmpty() == component.group.orEmpty() && it.artifactId == component.name })
            }
        return result(named)
    }

    private fun result(candidates: List<MatchComponent>): SbomMatchResult =
        when (candidates.size) {
            0 -> SbomMatchResult(SbomMatch.NOT_LISTED, null)
            1 -> SbomMatchResult(SbomMatch.MATCHED, candidates.single().ref)
            else -> SbomMatchResult(SbomMatch.AMBIGUOUS, null)
        }

    companion object {
        fun notFound(): SbomIndex = SbomIndex(SbomReport(SbomState.NOT_FOUND))

        fun unreadable(
            reason: String,
            location: String?,
        ): SbomIndex = SbomIndex(SbomReport(SbomState.UNREADABLE, reason = reason, location = location))
    }
}
