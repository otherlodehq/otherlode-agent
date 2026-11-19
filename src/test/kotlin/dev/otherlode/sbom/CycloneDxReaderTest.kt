package dev.otherlode.sbom

import dev.otherlode.export.SbomDependency
import dev.otherlode.export.SbomScope
import dev.otherlode.export.SbomState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CycloneDxReaderTest {
    private fun read(text: String): SbomIndex = CycloneDxReader.read(text.toByteArray(), "sbom.json")

    private fun resource(name: String): ByteArray = checkNotNull(javaClass.getResourceAsStream("/sbom/$name")).use { it.readAllBytes() }

    private fun bom(
        components: String = "[]",
        dependencies: String = "[]",
        rootRef: String = "root",
    ) =
        """{"bomFormat":"CycloneDX","metadata":{"component":{"bom-ref":"$rootRef"}},"components":$components,"dependencies":$dependencies}"""

    @Test
    fun `the PetClinic SBOM gives 106 components, its root and the hibernate-core to jaxb-runtime edge`() {
        val index = CycloneDxReader.read(resource("petclinic.cdx.json"), "META-INF/sbom/application.cdx.json")

        val report = index.report
        assertEquals(SbomState.FOUND, report.state)
        assertEquals("META-INF/sbom/application.cdx.json", report.location)
        assertEquals(106, report.components.size)
        assertEquals("pkg:maven/org.springframework.samples/spring-petclinic@4.0.0-SNAPSHOT?type=jar", report.rootRef)
        val edge = report.dependencies.single { it.ref == "pkg:maven/org.hibernate.orm/hibernate-core@7.4.1.Final?type=jar" }
        assertTrue("pkg:maven/org.glassfish.jaxb/jaxb-runtime@4.0.9?type=jar" in edge.dependsOn)
    }

    @Test
    fun `a component keeps its ref, group, name and version, an empty group is null and a missing version is empty`() {
        val index =
            read(
                bom(
                    """[{"bom-ref":"a","group":"g","name":"n","version":"1"},{"bom-ref":"b","group":"","name":"m"}]""",
                ),
            )

        val (first, second) = index.report.components
        assertEquals(listOf("a", "g", "n", "1"), listOf(first.ref, first.group, first.name, first.version))
        assertEquals(listOf("b", null, "m", ""), listOf(second.ref, second.group, second.name, second.version))
    }

    @Test
    fun `a component keeps its scope as written, and a component with no scope is unspecified`() {
        val index =
            read(
                bom(
                    """[{"bom-ref":"r","name":"r","scope":"required"},{"bom-ref":"o","name":"o","scope":"optional"},""" +
                        """{"bom-ref":"e","name":"e","scope":"excluded"},{"bom-ref":"n","name":"n"}]""",
                ),
            )

        assertEquals(
            listOf(SbomScope.REQUIRED, SbomScope.OPTIONAL, SbomScope.EXCLUDED, SbomScope.UNSPECIFIED),
            index.report.components.map { it.scope },
        )
    }

    @Test
    fun `a nested component keeps its own scope`() {
        val index = read(bom("""[{"bom-ref":"a","name":"a","components":[{"bom-ref":"b","name":"b","scope":"optional"}]}]"""))

        assertEquals(listOf(SbomScope.UNSPECIFIED, SbomScope.OPTIONAL), index.report.components.map { it.scope })
    }

    @Test
    fun `a reason quotes at most 64 characters of a value from the file`() {
        val long = "x".repeat(10_000)
        val reasons =
            listOf(
                """{"bomFormat":"$long"}""",
                bom("""[{"bom-ref":"$long","name":"a"},{"bom-ref":"$long","name":"b"}]"""),
                bom("""[{"bom-ref":"a","name":"a","scope":"$long"}]"""),
            ).map { read(it).report.reason.orEmpty() }

        for (reason in reasons) {
            assertTrue(reason.length < 300, reason)
            assertTrue("x".repeat(64) + "...\" (10000 characters)" in reason, reason)
        }
    }

    @Test
    fun `a scope outside the three CycloneDX values makes the report unreadable and names it`() {
        for (scope in listOf("\"Optional\"", "\"provided\"", "\"\"")) {
            val report = read(bom("""[{"bom-ref":"a","name":"a","scope":$scope}]""")).report

            assertEquals(SbomState.UNREADABLE, report.state, scope)
            assertTrue(report.reason.orEmpty().contains("scope"), report.reason)
        }
    }

    @Test
    fun `the PetClinic SBOM marks only spring-boot-devtools optional, and the Gradle one gives no scope`() {
        val petclinic = CycloneDxReader.read(resource("petclinic.cdx.json"), "sbom.json").report
        val gradle = CycloneDxReader.read(resource("gradle-app.cdx.json"), "sbom.json").report

        assertEquals(listOf("spring-boot-devtools"), petclinic.components.filter { it.scope == SbomScope.OPTIONAL }.map { it.name })
        assertEquals(105, petclinic.components.count { it.scope == SbomScope.REQUIRED })
        assertTrue(gradle.components.isNotEmpty())
        assertTrue(gradle.components.all { it.scope == SbomScope.UNSPECIFIED })
    }

    @Test
    fun `nested components are flattened depth first`() {
        val index =
            read(
                bom(
                    """[{"bom-ref":"a","name":"a","components":[{"bom-ref":"a1","name":"a1",""" +
                        """"components":[{"bom-ref":"a1x","name":"a1x"}]}]},""" +
                        """{"bom-ref":"b","name":"b"}]""",
                ),
            )

        assertEquals(listOf("a", "a1", "a1x", "b"), index.report.components.map { it.ref })
    }

    @Test
    fun `a component with no bom-ref gets otherlode component and its position in the flattened list`() {
        val index =
            read(
                bom(
                    """[{"bom-ref":"a","name":"a"},{"name":"b","components":[{"name":"c"}]},{"bom-ref":"","name":"d"}]""",
                ),
            )

        assertEquals(
            listOf("a", "otherlode:component:1", "otherlode:component:2", "otherlode:component:3"),
            index.report.components.map { it.ref },
        )
    }

    @Test
    fun `dependencies keep their refs and dependsOn strings as written`() {
        val index = read(bom(dependencies = """[{"ref":"x","dependsOn":["y","z"]},{"ref":"y"}]"""))

        assertEquals(listOf(SbomDependency("x", listOf("y", "z")), SbomDependency("y", emptyList())), index.report.dependencies)
    }

    @Test
    fun `a missing root component gives a null rootRef`() {
        val index = read("""{"bomFormat":"CycloneDX","components":[]}""")

        assertEquals(SbomState.FOUND, index.report.state)
        assertNull(index.report.rootRef)
    }

    @Test
    fun `a wrong bomFormat is unreadable and says so`() {
        val report = read("""{"bomFormat":"SPDX","components":[]}""").report

        assertEquals(SbomState.UNREADABLE, report.state)
        assertEquals("sbom.json", report.location)
        assertTrue("bomFormat" in report.reason.orEmpty(), report.reason)
    }

    @Test
    fun `a missing bomFormat is unreadable`() {
        assertEquals(SbomState.UNREADABLE, read("""{"components":[]}""").report.state)
    }

    @Test
    fun `a field of the wrong JSON type makes the whole report unreadable`() {
        val cases =
            listOf(
                """{"bomFormat":"CycloneDX","components":{}}""",
                """{"bomFormat":"CycloneDX","components":[1]}""",
                """{"bomFormat":"CycloneDX","components":[{"name":3}]}""",
                """{"bomFormat":"CycloneDX","components":[{"name":"a","version":1}]}""",
                """{"bomFormat":"CycloneDX","components":[{"name":"a","scope":1}]}""",
                """{"bomFormat":"CycloneDX","components":[{"name":"a","scope":null}]}""",
                """{"bomFormat":"CycloneDX","components":[{"name":"a","scope":[]}]}""",
                """{"bomFormat":"CycloneDX","components":[{"name":"a","hashes":[{"alg":1}]}]}""",
                """{"bomFormat":"CycloneDX","components":[{"version":"1"}]}""",
                """{"bomFormat":"CycloneDX","metadata":{"component":{"bom-ref":1}}}""",
                """{"bomFormat":"CycloneDX","metadata":[]}""",
                """{"bomFormat":"CycloneDX","dependencies":[{"ref":"a","dependsOn":[1]}]}""",
                """{"bomFormat":"CycloneDX","dependencies":[{"dependsOn":[]}]}""",
                """[]""",
            )
        for (text in cases) {
            val report = read(text).report
            assertEquals(SbomState.UNREADABLE, report.state, text)
            assertTrue(!report.reason.isNullOrEmpty(), text)
        }
    }

    @Test
    fun `text that is not JSON is unreadable with the parse failure`() {
        val report = read("{").report

        assertEquals(SbomState.UNREADABLE, report.state)
        assertTrue("byte" in report.reason.orEmpty(), report.reason)
    }

    @Test
    fun `a report of more than 50000 elements is unreadable and names the bound`() {
        val components = (0 until 50_000).joinToString(",", "[", "]") { """{"bom-ref":"c$it","name":"n"}""" }

        val report = read(bom(components)).report

        assertEquals(SbomState.UNREADABLE, report.state)
        assertTrue("more than 50000 elements" in report.reason.orEmpty(), report.reason)
    }

    @Test
    fun `a report of exactly 50000 elements with a small encoding is found`() {
        val components = (0 until 49_999).joinToString(",", "[", "]") { """{"bom-ref":"c$it","name":"n"}""" }

        assertEquals(SbomState.FOUND, read(bom(components)).report.state)
    }

    @Test
    fun `a report that encodes to more than 4 MiB is unreadable and names the count`() {
        val long = "x".repeat(60_000)
        val components = (0 until 80).joinToString(",", "[", "]") { """{"bom-ref":"c$it-$long","name":"n$long"}""" }

        val report = read(bom(components)).report

        assertEquals(SbomState.UNREADABLE, report.state)
        assertTrue("81 elements" in report.reason.orEmpty(), report.reason)
    }

    @Test
    fun `two components with one bom-ref make the report unreadable`() {
        val index = read(bom("""[{"bom-ref":"r","name":"a"},{"bom-ref":"r","name":"b"}]"""))

        assertEquals(SbomState.UNREADABLE, index.report.state)
        assertTrue(
            index.report.reason
                .orEmpty()
                .contains("bom-ref"),
            index.report.reason,
        )
    }

    @Test
    fun `a bom-ref equal to a generated ref makes the report unreadable`() {
        val index = read(bom("""[{"name":"c"},{"bom-ref":"otherlode:component:0","name":"d"}]"""))

        assertEquals(SbomState.UNREADABLE, index.report.state)
    }

    @Test
    fun `fields the reader does not use are not kept or counted`() {
        val properties = (1..200_000).joinToString(",") { """{"name":"p$it","value":"v"}""" }
        val index = read(bom("""[{"bom-ref":"r","name":"a","properties":[$properties],"licenses":[{"license":{"id":"MIT"}}]}]"""))

        assertEquals(SbomState.FOUND, index.report.state)
        assertEquals(listOf("r"), index.report.components.map { it.ref })
    }

    @Test
    fun `a document past the kept-value budget is unreadable before the whole tree is built`() {
        val hashes = (1..150_000).joinToString(",") { """{"alg":"MD5","content":"x"}""" }

        val index = read(bom("""[{"bom-ref":"r","name":"a","hashes":[$hashes]}]"""))

        assertEquals(SbomState.UNREADABLE, index.report.state)
        assertTrue(
            index.report.reason
                .orEmpty()
                .contains("values"),
            index.report.reason,
        )
    }

    @Test
    fun `a document whose root is an array is unreadable`() {
        assertEquals(SbomState.UNREADABLE, read("[1,2]").report.state)
    }
}
