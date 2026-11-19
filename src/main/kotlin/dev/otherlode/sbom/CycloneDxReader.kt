package dev.otherlode.sbom

import dev.otherlode.export.ProbeManifest
import dev.otherlode.export.ProtoPayloadCodec
import dev.otherlode.export.ResourceAttributes
import dev.otherlode.export.SbomComponent
import dev.otherlode.export.SbomDependency
import dev.otherlode.export.SbomReport
import dev.otherlode.export.SbomScope
import dev.otherlode.export.SbomState
import java.io.InputStream
import java.net.URLDecoder

internal object CycloneDxReader {
    const val MAX_ELEMENTS: Long = 50_000
    const val MAX_ENCODED_BYTES: Long = 4L * 1024 * 1024
    const val MAX_KEPT_VALUES: Long = 300_000
    private const val MAX_QUOTED_CHARS = 64
    private val COMPONENT_FIELDS = setOf("bom-ref", "group", "name", "version", "purl", "scope")

    fun read(
        stream: InputStream,
        location: String,
    ): SbomIndex =
        try {
            build(JsonReader.parse(stream, ::needed, MAX_KEPT_VALUES, ::counted, MAX_ELEMENTS - 1), location)
        } catch (e: JsonLimitException) {
            val reason =
                if (e.itemLimit) {
                    "the report would hold more than $MAX_ELEMENTS elements, the most the agent sends"
                } else {
                    "the report is too large: ${e.message}"
                }
            SbomIndex.unreadable(reason, location)
        } catch (e: JsonParseException) {
            SbomIndex.unreadable("it is not valid JSON, ${e.message}", location)
        } catch (e: ShapeException) {
            SbomIndex.unreadable(e.message.orEmpty(), location)
        }

    fun read(
        bytes: ByteArray,
        location: String,
    ): SbomIndex = read(bytes.inputStream(), location)

    private fun needed(path: List<String>): Boolean =
        when (path[0]) {
            "bomFormat" -> path.size == 1
            "metadata" -> path.size == 1 || (path[1] == "component" && (path.size == 2 || (path.size == 3 && path[2] == "bom-ref")))
            "dependencies" -> neededDependency(path)
            "components" -> neededComponents(path, 0)
            else -> false
        }

    private fun counted(path: List<String>): Boolean =
        path.lastOrNull() == "components" || path == listOf("dependencies") || path.lastOrNull() == "dependsOn"

    private fun neededDependency(path: List<String>): Boolean =
        path.size == 1 ||
            (
                path[1] == JsonReader.ITEM &&
                    (
                        path.size == 2 ||
                            (path.size == 3 && (path[2] == "ref" || path[2] == "dependsOn")) ||
                            (path.size == 4 && path[2] == "dependsOn" && path[3] == JsonReader.ITEM)
                    )
            )

    private fun neededComponents(
        path: List<String>,
        start: Int,
    ): Boolean {
        if (path.size == start + 1) return true
        if (path[start + 1] != JsonReader.ITEM) return false
        if (path.size == start + 2) return true
        val field = path[start + 2]
        return when {
            field == "components" -> {
                neededComponents(path, start + 2)
            }

            field in COMPONENT_FIELDS -> {
                path.size == start + 3
            }

            field == "hashes" -> {
                path.size == start + 3 ||
                    (
                        path[start + 3] == JsonReader.ITEM &&
                            (path.size == start + 4 || (path.size == start + 5 && path[start + 4] in setOf("alg", "content")))
                    )
            }

            else -> {
                false
            }
        }
    }

    private class ShapeException(
        message: String,
    ) : Exception(message)

    private fun shape(message: String): Nothing = throw ShapeException(message)

    private fun quoted(value: String): String =
        if (value.length <= MAX_QUOTED_CHARS) "\"$value\"" else "\"${value.take(MAX_QUOTED_CHARS)}...\" (${value.length} characters)"

    private fun build(
        document: JsonValue,
        location: String,
    ): SbomIndex {
        val root = document as? JsonObject ?: shape("the document is not a JSON object")
        val format = root.string("bomFormat", "the document")
        if (format != "CycloneDX") shape("bomFormat is ${format?.let(::quoted) ?: "missing"}, not \"CycloneDX\"")
        val rootRef =
            root.obj("metadata", "the document")?.obj("component", "metadata")?.string("bom-ref", "metadata.component")
        val parsed = ArrayList<MatchComponent>()
        collect(root.array("components", "the document"), "components", parsed)
        val dependencies = readDependencies(root.array("dependencies", "the document"))
        val refs = HashSet<String>()
        parsed.firstOrNull { !refs.add(it.ref) }?.let { shape("more than one component has the bom-ref ${quoted(it.ref)}") }
        val report =
            SbomReport(
                SbomState.FOUND,
                location = location,
                rootRef = rootRef?.ifEmpty { null },
                components = parsed.map { SbomComponent(it.ref, it.group, it.name, it.version, it.scope) },
                dependencies = dependencies,
            )
        val elements = 1L + parsed.size + dependencies.size + dependencies.sumOf { it.dependsOn.size }
        if (elements > MAX_ELEMENTS) shape("the report would hold $elements elements, more than the $MAX_ELEMENTS the agent sends")
        val bytes =
            ProtoPayloadCodec
                .weightOf(
                    ProbeManifest(ResourceAttributes("s", null, "i", null, "r"), emptyList(), sbom = report),
                ).bytes
        if (bytes >
            MAX_ENCODED_BYTES
        ) {
            shape(
                "the report would hold $elements elements and encode to $bytes bytes, more than the $MAX_ENCODED_BYTES the agent sends",
            )
        }
        return SbomIndex(report, parsed)
    }

    private fun collect(
        array: JsonArray?,
        path: String,
        into: MutableList<MatchComponent>,
    ) {
        if (array == null) return
        array.items.forEachIndexed { i, item ->
            val where = "$path[$i]"
            val component = item as? JsonObject ?: shape("$where is not an object")
            val position = into.size
            val ref = component.string("bom-ref", where)?.ifEmpty { null } ?: "otherlode:component:$position"
            val name = component.string("name", where) ?: shape("$where has no name")
            val purl = component.string("purl", where)
            into +=
                MatchComponent(
                    ref,
                    component.string("group", where)?.ifEmpty { null },
                    name,
                    component.string("version", where).orEmpty(),
                    purl?.let(::classifierOf),
                    sha1Of(component.array("hashes", where), "$where.hashes"),
                    scopeOf(component.string("scope", where), where),
                )
            collect(component.array("components", where), "$where.components", into)
        }
    }

    private fun scopeOf(
        scope: String?,
        where: String,
    ): SbomScope =
        when (scope) {
            null -> SbomScope.UNSPECIFIED
            "required" -> SbomScope.REQUIRED
            "optional" -> SbomScope.OPTIONAL
            "excluded" -> SbomScope.EXCLUDED
            else -> shape("$where has the scope ${quoted(scope)}, not \"required\", \"optional\" or \"excluded\"")
        }

    private fun sha1Of(
        hashes: JsonArray?,
        path: String,
    ): String? {
        var found: String? = null
        hashes?.items?.forEachIndexed { i, item ->
            val where = "$path[$i]"
            val hash = item as? JsonObject ?: shape("$where is not an object")
            val alg = hash.string("alg", where)
            val content = hash.string("content", where)
            if (found == null && alg != null && alg.equals("SHA-1", ignoreCase = true) && !content.isNullOrEmpty()) {
                found = content.lowercase()
            }
        }
        return found
    }

    private fun readDependencies(array: JsonArray?): List<SbomDependency> {
        if (array == null) return emptyList()
        return array.items.mapIndexed { i, item ->
            val where = "dependencies[$i]"
            val entry = item as? JsonObject ?: shape("$where is not an object")
            val ref = entry.string("ref", where) ?: shape("$where has no ref")
            val dependsOn =
                entry.array("dependsOn", where)?.items?.mapIndexed { j, value ->
                    (value as? JsonString)?.value ?: shape("$where.dependsOn[$j] is not a string")
                } ?: emptyList()
            SbomDependency(ref, dependsOn)
        }
    }

    private fun classifierOf(purl: String): String? {
        val query = purl.substringBefore('#').substringAfter('?', "")
        if (query.isEmpty()) return null
        for (pair in query.split('&')) {
            if (pair.substringBefore('=') != "classifier") continue
            val value = pair.substringAfter('=', "")
            return runCatching { URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8) }.getOrDefault(value).ifEmpty { null }
        }
        return null
    }

    private fun JsonObject.string(
        key: String,
        where: String,
    ): String? =
        when (val value = members[key]) {
            null -> null
            is JsonString -> value.value
            else -> shape("$where: $key is not a string")
        }

    private fun JsonObject.obj(
        key: String,
        where: String,
    ): JsonObject? =
        when (val value = members[key]) {
            null -> null
            is JsonObject -> value
            else -> shape("$where: $key is not an object")
        }

    private fun JsonObject.array(
        key: String,
        where: String,
    ): JsonArray? =
        when (val value = members[key]) {
            null -> null
            is JsonArray -> value
            else -> shape("$where: $key is not an array")
        }
}
