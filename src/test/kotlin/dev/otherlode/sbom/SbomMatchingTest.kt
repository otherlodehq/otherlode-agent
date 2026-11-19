package dev.otherlode.sbom

import dev.otherlode.export.DependencyIdentity
import dev.otherlode.export.SbomMatch
import dev.otherlode.export.SbomReport
import dev.otherlode.export.SbomState
import kotlin.test.Test
import kotlin.test.assertEquals

class SbomMatchingTest {
    private fun component(
        ref: String,
        name: String,
        version: String,
        group: String? = null,
        sha1: String? = null,
        classifier: String? = null,
    ) = MatchComponent(ref, group, name, version, classifier, sha1)

    private fun index(vararg components: MatchComponent) = SbomIndex(SbomReport(SbomState.FOUND), components.toList())

    private fun pom(
        group: String,
        artifact: String,
    ) = listOf(DependencyIdentity(group, artifact, "1"))

    private val a = "a".repeat(40)
    private val b = "b".repeat(40)

    @Test
    fun `a jar matches the one component with its SHA-1 whatever its file name`() {
        val index = index(component("r1", "snaplib", "1.0-SNAPSHOT", sha1 = a), component("r2", "other", "1", sha1 = b))

        val result = index.match(a, "snaplib-1.0-20261118.235019-2.jar", emptyList())

        assertEquals(SbomMatch.MATCHED, result.match)
        assertEquals("r1", result.ref)
    }

    @Test
    fun `the SHA-1 compares case-insensitively`() {
        val index = index(component("r1", "x", "1", sha1 = a))

        assertEquals("r1", index.match(a.uppercase(), "y.jar", emptyList()).ref)
    }

    @Test
    fun `two components with the jar's SHA-1 are ambiguous`() {
        val index = index(component("r1", "x", "1", sha1 = a), component("r2", "y", "1", sha1 = a))

        val result = index.match(a, "x-1.jar", emptyList())

        assertEquals(SbomMatch.AMBIGUOUS, result.match)
        assertEquals(null, result.ref)
    }

    @Test
    fun `a component without a hash matches by file name`() {
        val index = index(component("r1", "lib", "2.0"))

        assertEquals("r1", index.match(a, "lib-2.0.jar", emptyList()).ref)
    }

    @Test
    fun `a component with a classifier matches only its classifier file name`() {
        val index = index(component("r1", "lib", "2.0", classifier = "linux"))

        assertEquals("r1", index.match(a, "lib-2.0-linux.jar", emptyList()).ref)
        assertEquals(SbomMatch.NOT_LISTED, index.match(a, "lib-2.0.jar", emptyList()).match)
    }

    @Test
    fun `a component matches its group-prefixed file name`() {
        val index = index(component("r1", "lib", "2.0", group = "org.acme"))

        assertEquals(SbomMatch.MATCHED, index.match(a, "org.acme-lib-2.0.jar", emptyList()).match)
    }

    @Test
    fun `two components with the same candidate name are ambiguous`() {
        val index = index(component("r1", "lib", "2.0", group = "g1"), component("r2", "lib", "2.0", group = "g2"))

        assertEquals(SbomMatch.AMBIGUOUS, index.match(a, "lib-2.0.jar", emptyList()).match)
    }

    @Test
    fun `a pom properties that agrees with the name candidate matches and one that disagrees is not listed`() {
        val index = index(component("r1", "lib", "2.0", group = "org.acme"))

        assertEquals("r1", index.match(a, "lib-2.0.jar", pom("org.acme", "lib")).ref)
        assertEquals(SbomMatch.NOT_LISTED, index.match(a, "lib-2.0.jar", pom("org.other", "lib")).match)
        assertEquals(SbomMatch.NOT_LISTED, index.match(a, "lib-2.0.jar", pom("org.acme", "other")).match)
    }

    @Test
    fun `a component with a different SHA-1 and the same file name does not match`() {
        val index = index(component("r1", "lib", "2.0", sha1 = b))

        assertEquals(SbomMatch.NOT_LISTED, index.match(a, "lib-2.0.jar", emptyList()).match)
    }

    @Test
    fun `a jar with no readable SHA-1 is ambiguous when the SBOM gives hashes`() {
        val index = index(component("r1", "lib", "2.0", sha1 = b), component("r2", "lib", "2.0", group = "other"))

        assertEquals(SbomMatchResult(SbomMatch.AMBIGUOUS, null), index.match(null, "lib-2.0.jar", emptyList()))
    }

    @Test
    fun `a jar with no readable SHA-1 matches by file name when the SBOM gives no hashes`() {
        val index = index(component("r1", "lib", "2.0"))

        assertEquals("r1", index.match(null, "lib-2.0.jar", emptyList()).ref)
    }

    @Test
    fun `a jar the SBOM does not list is not listed`() {
        val index = index(component("r1", "lib", "2.0", sha1 = b))

        val result = index.match(a, "unknown-1.jar", emptyList())

        assertEquals(SbomMatch.NOT_LISTED, result.match)
        assertEquals(null, result.ref)
    }

    @Test
    fun `an index that is not FOUND leaves every jar unspecified`() {
        assertEquals(SbomMatch.UNSPECIFIED, SbomIndex.notFound().match(a, "lib-2.0.jar", emptyList()).match)
        assertEquals(SbomMatch.UNSPECIFIED, SbomIndex.unreadable("r", "l").match(a, "lib-2.0.jar", emptyList()).match)
    }

    @Test
    fun `the purl classifier qualifier is read and decoded`() {
        val index =
            CycloneDxReader.read(
                """{"bomFormat":"CycloneDX","components":[{"bom-ref":"r","group":"g","name":"lib","version":"1","purl":"pkg:maven/g/lib@1?classifier=linux-x86_64&type=jar"}]}"""
                    .toByteArray(),
                "x",
            )

        assertEquals("r", index.match(a, "lib-1-linux-x86_64.jar", emptyList()).ref)
    }
}
