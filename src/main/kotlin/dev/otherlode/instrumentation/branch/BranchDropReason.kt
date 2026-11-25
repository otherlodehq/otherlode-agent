package dev.otherlode.instrumentation.branch

/**
 * Why a tracked branch site got no probe. A dropped site still consumes its
 * [BranchSite.siteIndex] and its outcome positions in [dev.otherlode.registry.ProbeMeta.branchIndex]
 * numbering; only its probe slot is left out.
 */
enum class BranchDropReason {
    /**
     * The site is a copy of a Kotlin inline function's body whose origin class the include rules leave
     * out of scope.
     */
    INLINED_OUT_OF_SCOPE,

    /** The site is part of the state machine kotlinc weaves into a suspend function or suspend lambda. */
    COROUTINE_MACHINERY,

    /**
     * The site is a jump a compiler adds when it lowers a `switch`, `when` or `match` over a string or an
     * enum: a switch on `hashCode()`, an `equals` check that only picks a case index, or a null check on the subject.
     */
    SWITCH_LOWERING,

    /**
     * The site is in a method whose woven length, bounded by [SizeGuard], would cross HotSpot's
     * limit for compiling it or the class file's limit on code. The method keeps its entry probe
     * and loses every branch probe.
     */
    SIZE_GUARD,

    /**
     * The site is a check a JPA enhancer (EclipseLink or OpenJPA) added to the adopter's own method. The
     * method keeps its other probes.
     */
    JPA_WEAVING,

    /**
     * No path from the method's entry or from an exception handler reaches the site, taking every target of
     * every jump and switch.
     */
    UNREACHABLE,
}
