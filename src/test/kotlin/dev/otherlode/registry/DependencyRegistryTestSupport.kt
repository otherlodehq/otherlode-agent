package dev.otherlode.registry

import dev.otherlode.sbom.SbomIndex

internal fun DependencyRegistry.withDeliveredSbomReport(): DependencyRegistry =
    apply {
        recordSbom(SbomIndex.notFound())
        advanceSbomReport(checkNotNull(sbomReport))
    }
