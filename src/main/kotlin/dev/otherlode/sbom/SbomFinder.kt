package dev.otherlode.sbom

import dev.otherlode.dependencies.ClasspathVisitor
import dev.otherlode.dependencies.ClasspathWalker
import dev.otherlode.dependencies.JarClassifier
import dev.otherlode.registry.realPathOf
import dev.otherlode.registry.withAnyHomeAsTilde
import java.io.File
import java.nio.file.Files
import java.util.jar.JarFile
import java.util.jar.Manifest

internal class SbomFinder(
    private val classifier: JarClassifier,
    private val classPath: String = System.getProperty("java.class.path").orEmpty(),
    private val sbomPath: String? = null,
    private val homeDirectory: String? = System.getProperty("user.home"),
) {
    fun find(): SbomIndex =
        try {
            if (!sbomPath.isNullOrEmpty()) readFile(File(sbomPath)) else findInApplication()
        } catch (e: Exception) {
            SbomIndex.unreadable(describe(e), null)
        }

    private fun findInApplication(): SbomIndex {
        var found: SbomIndex? = null
        val visitor = Finding { if (found == null) found = it }
        ClasspathWalker(classifier).walk(classPath.split(File.pathSeparator).filter { it.isNotEmpty() }, visitor)
        return found ?: SbomIndex.notFound()
    }

    private fun readFile(file: File): SbomIndex =
        try {
            Files.newInputStream(file.toPath()).use { CycloneDxReader.read(it, shown(file)) }
        } catch (e: Exception) {
            SbomIndex.unreadable(describe(e), shown(file))
        }

    private val homes = listOfNotNull(homeDirectory, realPathOf(homeDirectory)).distinctBy { it.trimEnd('/', '\\') }

    private fun shown(file: File): String = withAnyHomeAsTilde(file.path, homes)

    private fun describe(e: Exception): String =
        e.message?.let { "${e.javaClass.simpleName}: ${homeHiddenIn(it)}" } ?: e.javaClass.simpleName

    private fun homeHiddenIn(text: String): String {
        val options = if (File.separatorChar == '\\') setOf(RegexOption.IGNORE_CASE) else emptySet()
        return homes
            .map { it.trimEnd('/', '\\') }
            .filter { it.isNotEmpty() }
            .sortedByDescending { it.length }
            .fold(text) { shown, home ->
                Regex(
                    "(^|[\\s:=(\"'])" + Regex.escape(home) + "(?=[/\\\\]|[\\s)\"']|$)",
                    options,
                ).replace(shown) { it.groupValues[1] + "~" }
            }
    }

    private inner class Finding(
        private val offer: (SbomIndex) -> Unit,
    ) : ClasspathVisitor {
        override fun jar(
            jar: File,
            jarFile: JarFile,
        ) {
            val manifest = jarFile.manifest
            if (classifier.kindOf(manifest) != JarClassifier.Kind.BOOT_APPLICATION) return
            val name = entryNameIn(manifest) { jarFile.getEntry(it) != null } ?: return
            val entry = jarFile.getEntry(name)
            if (entry == null) {
                offer(SbomIndex.unreadable("the jar has no entry $name", name))
                return
            }
            offer(
                try {
                    jarFile.getInputStream(entry).use { CycloneDxReader.read(it, name) }
                } catch (e: Exception) {
                    SbomIndex.unreadable(describe(e), name)
                },
            )
        }

        override fun directory(directory: File) = Unit

        override fun explodedApplication(
            root: File,
            manifest: Manifest,
        ) {
            val name = entryNameIn(manifest) { File(root, it).isFile } ?: return
            val file = File(root, name)
            val inside = runCatching { file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()) }.getOrDefault(false)
            offer(if (inside) readFile(file) else SbomIndex.unreadable("$name is outside the application", shown(file)))
        }

        override fun libraryJar(
            application: File,
            jar: File,
            jarFile: JarFile,
        ) = Unit

        override fun unreadable(
            location: String,
            cause: Exception,
        ) {
            val root = File(location)
            val manifest = runCatching { File(root, "META-INF/MANIFEST.MF").inputStream().use { Manifest(it) } }.getOrNull() ?: return
            if (root.isDirectory && classifier.isBootApplication(manifest)) explodedApplication(root, manifest)
        }

        private fun entryNameIn(
            manifest: Manifest?,
            exists: (String) -> Boolean,
        ): String? {
            val attributes = manifest?.mainAttributes
            val declared = attributes?.getValue(SBOM_LOCATION)?.trim()?.ifEmpty { null }
            val format = attributes?.getValue(SBOM_FORMAT)?.trim()
            if (declared != null && format.equals(CYCLONEDX, ignoreCase = true)) return declared
            return DEFAULT_ENTRY.takeIf(exists)
        }
    }

    private companion object {
        const val SBOM_LOCATION = "Sbom-Location"
        const val SBOM_FORMAT = "Sbom-Format"
        const val CYCLONEDX = "CycloneDX"
        const val DEFAULT_ENTRY = "META-INF/sbom/application.cdx.json"
    }
}
