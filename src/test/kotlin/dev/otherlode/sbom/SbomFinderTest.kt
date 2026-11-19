package dev.otherlode.sbom

import dev.otherlode.dependencies.JarClassifier
import dev.otherlode.dependencies.TestJars
import dev.otherlode.export.SbomState
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SbomFinderTest {
    @TempDir
    lateinit var tempDir: Path

    private val dir: Path get() = tempDir.toRealPath()

    private val default = "META-INF/sbom/application.cdx.json"

    private fun bom(vararg names: String): ByteArray =
        """{"bomFormat":"CycloneDX","components":[${names.joinToString(",") { """{"bom-ref":"$it","name":"$it"}""" }}]}""".toByteArray()

    private fun bootManifest(vararg extra: Pair<String, String>) = mapOf("Spring-Boot-Lib" to "BOOT-INF/lib/") + extra

    private fun find(
        classPath: String,
        sbomPath: String? = null,
        home: String? = null,
    ) = SbomFinder(JarClassifier(emptyList(), emptyList()), classPath, sbomPath, home).find()

    private fun refs(index: SbomIndex) = index.report.components.map { it.ref }

    @Test
    fun `a fat jar's manifest Sbom-Location names the SBOM`() {
        val fat =
            TestJars.write(
                dir.resolve("app.jar"),
                listOf("BOOT-INF/sbom/custom.json" to bom("custom"), default to bom("default")),
                bootManifest("Sbom-Location" to "BOOT-INF/sbom/custom.json", "Sbom-Format" to "cyclonedx"),
            )

        val index = find(fat.toString())

        assertEquals(SbomState.FOUND, index.report.state)
        assertEquals("BOOT-INF/sbom/custom.json", index.report.location)
        assertEquals(listOf("custom"), refs(index))
    }

    @Test
    fun `a fat jar with only the default path is read from it`() {
        val fat = TestJars.write(dir.resolve("app.jar"), listOf(default to bom("default")), bootManifest())

        val index = find(fat.toString())

        assertEquals(default, index.report.location)
        assertEquals(listOf("default"), refs(index))
    }

    @Test
    fun `a Sbom-Format that is not CycloneDX is ignored and the default path is used`() {
        val fat =
            TestJars.write(
                dir.resolve("app.jar"),
                listOf("other.json" to bom("other"), default to bom("default")),
                bootManifest("Sbom-Location" to "other.json", "Sbom-Format" to "SPDX"),
            )

        assertEquals(listOf("default"), refs(find(fat.toString())))
    }

    @Test
    fun `a Sbom-Location that names a missing entry is unreadable with no fallback to the default path`() {
        val fat =
            TestJars.write(
                dir.resolve("app.jar"),
                listOf(default to bom("default")),
                bootManifest("Sbom-Location" to "gone.json", "Sbom-Format" to "CycloneDX"),
            )

        val report = find(fat.toString()).report

        assertEquals(SbomState.UNREADABLE, report.state)
        assertEquals("gone.json", report.location)
    }

    @Test
    fun `an exploded Boot application is read from its manifest or default path`() {
        val root = dir.resolve("exploded")
        Files.createDirectories(root.resolve("META-INF/sbom"))
        Files.createDirectories(root.resolve("BOOT-INF/lib"))
        Files.write(root.resolve("META-INF/MANIFEST.MF"), "Manifest-Version: 1.0\nSpring-Boot-Lib: BOOT-INF/lib/\n".toByteArray())
        Files.write(root.resolve(default), bom("exploded"))

        val index = find(root.toString())

        assertEquals(SbomState.FOUND, index.report.state)
        assertEquals(listOf("exploded"), refs(index))
        assertTrue(
            index.report.location
                .orEmpty()
                .endsWith("application.cdx.json"),
            index.report.location,
        )
    }

    @Test
    fun `an exploded Boot application's Sbom-Location is followed when its format is CycloneDX`() {
        val root = dir.resolve("exploded")
        Files.createDirectories(root.resolve("BOOT-INF/lib"))
        Files.createDirectories(root.resolve("META-INF"))
        Files.write(
            root.resolve("META-INF/MANIFEST.MF"),
            "Manifest-Version: 1.0\nSpring-Boot-Lib: BOOT-INF/lib/\nSbom-Location: custom.json\nSbom-Format: CycloneDX\n".toByteArray(),
        )
        Files.write(root.resolve("custom.json"), bom("custom"))

        assertEquals(listOf("custom"), refs(find(root.toString())))
    }

    @Test
    fun `sbomPath wins over the application's own SBOM`() {
        val fat = TestJars.write(dir.resolve("app.jar"), listOf(default to bom("jar")), bootManifest())
        val file = Files.write(dir.resolve("given.json"), bom("given"))

        val index = find(fat.toString(), file.toString())

        assertEquals(listOf("given"), refs(index))
        assertEquals(file.toString(), index.report.location)
    }

    @Test
    fun `an sbomPath that does not exist is unreadable with its path and no fallback to the jar`() {
        val fat = TestJars.write(dir.resolve("app.jar"), listOf(default to bom("jar")), bootManifest())
        val missing = dir.resolve("missing.json").toString()

        val report = find(fat.toString(), missing).report

        assertEquals(SbomState.UNREADABLE, report.state)
        assertEquals(missing, report.location)
        assertTrue(!report.reason.isNullOrEmpty())
    }

    @Test
    fun `an sbomPath that holds invalid JSON is unreadable with its path`() {
        val file = Files.write(dir.resolve("bad.json"), "nope".toByteArray())

        val report = find("", file.toString()).report

        assertEquals(SbomState.UNREADABLE, report.state)
        assertEquals(file.toString(), report.location)
    }

    @Test
    fun `no SBOM anywhere is not found`() {
        val fat = TestJars.write(dir.resolve("app.jar"), listOf("a.txt" to ByteArray(1)), bootManifest())
        val plain = TestJars.write(dir.resolve("plain.jar"), listOf(default to bom("plain")))

        val report = find(listOf(fat, plain).joinToString(File.pathSeparator)).report

        assertEquals(SbomState.NOT_FOUND, report.state)
        assertEquals(null, report.location)
    }

    @Test
    fun `an exploded Boot application whose classpath index is malformed is still read`() {
        val root = dir.resolve("exploded")
        Files.createDirectories(root.resolve("META-INF/sbom"))
        Files.createDirectories(root.resolve("BOOT-INF/lib"))
        Files.write(root.resolve("META-INF/MANIFEST.MF"), "Manifest-Version: 1.0\nSpring-Boot-Lib: BOOT-INF/lib/\n".toByteArray())
        Files.write(root.resolve("BOOT-INF/classpath.idx"), "not an index line\n".toByteArray())
        Files.write(root.resolve(default), bom("exploded"))

        val index = find(root.toString())

        assertEquals(SbomState.FOUND, index.report.state)
        assertEquals(listOf("exploded"), refs(index))
    }

    @Test
    fun `a location under the home folder is shown from tilde`() {
        val index = find("", sbomPath = dir.resolve("missing.json").toString(), home = dir.toString())

        assertEquals("~/missing.json", index.report.location)
    }

    @Test
    fun `an application under a home folder reached through a symlink is shown from tilde`() {
        val real = Files.createDirectories(dir.resolve("real-home"))
        val home = Files.createSymbolicLink(dir.resolve("home-link"), real)
        val root = real.resolve("exploded")
        Files.createDirectories(root.resolve("META-INF/sbom"))
        Files.createDirectories(root.resolve("BOOT-INF/lib"))
        Files.write(root.resolve("META-INF/MANIFEST.MF"), "Manifest-Version: 1.0\nSpring-Boot-Lib: BOOT-INF/lib/\n".toByteArray())
        Files.write(root.resolve(default), bom("exploded"))

        val index = find(root.toString(), home = home.toString())

        assertEquals("~/exploded/META-INF/sbom/application.cdx.json", index.report.location)
    }

    @Test
    fun `an unreadable sbomPath's reason shows the home folder as tilde`() {
        val index = find("", sbomPath = dir.resolve("missing.json").toString(), home = dir.toString())

        assertTrue(
            index.report.reason
                .orEmpty()
                .contains("~/missing.json"),
            index.report.reason,
        )
        assertTrue(
            !index.report.reason
                .orEmpty()
                .contains(dir.toString()),
            index.report.reason,
        )
    }

    @Test
    fun `a reason hides the home folder only where a path starts with it`() {
        val home = dir.resolve("u").toString()
        val index = find("", sbomPath = "$home/missing.json", home = home)
        val other = find("", sbomPath = "${dir.resolve("u2")}/missing.json", home = home)

        assertTrue(
            index.report.reason
                .orEmpty()
                .contains("~/missing.json"),
            index.report.reason,
        )
        assertTrue(
            other.report.reason
                .orEmpty()
                .contains("u2/missing.json"),
            other.report.reason,
        )
    }
}
