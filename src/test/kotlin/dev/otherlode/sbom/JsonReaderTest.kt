package dev.otherlode.sbom

import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class JsonReaderTest {
    private fun parse(text: String): JsonValue = JsonReader.parse(text.toByteArray())

    private fun corpus(prefix: String): List<Path> {
        val root = Path.of(checkNotNull(javaClass.getResource("/jsontestsuite/test_parsing")).toURI())
        return Files.list(root).use { files -> files.filter { it.fileName.toString().startsWith(prefix) }.sorted().toList() }
    }

    @Test
    fun `every JSONTestSuite file that must parse parses`() {
        val files = corpus("y_")
        assertTrue(files.size > 90, "found only ${files.size} y_ files")
        val failures =
            files.mapNotNull { file ->
                try {
                    JsonReader.parse(Files.readAllBytes(file))
                    null
                } catch (e: Throwable) {
                    "${file.fileName}: $e"
                }
            }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun `every JSONTestSuite file that must fail fails with the reader's own failure`() {
        val files = corpus("n_")
        assertTrue(files.size > 180, "found only ${files.size} n_ files")
        val failures =
            files.mapNotNull { file ->
                try {
                    JsonReader.parse(Files.readAllBytes(file))
                    "${file.fileName}: parsed"
                } catch (e: JsonParseException) {
                    null
                } catch (e: Throwable) {
                    "${file.fileName}: threw $e"
                }
            }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun `a JSONTestSuite file that may parse or fail never throws another failure or hangs`() {
        val files = corpus("i_")
        assertTrue(files.size > 30, "found only ${files.size} i_ files")
        for (file in files) {
            assertTimeoutPreemptively(Duration.ofSeconds(10), {
                try {
                    JsonReader.parse(Files.readAllBytes(file))
                } catch (_: JsonParseException) {
                }
            }, file.fileName.toString())
        }
    }

    @Test
    fun `an object keeps its members in order, a number keeps its text, and a repeated key keeps the last value`() {
        val value = parse("""{"b":1.50e+2,"a":[true,false,null,"x"],"b":"last"}""")

        val object1 = assertIs<JsonObject>(value)
        assertEquals(listOf("b", "a"), object1.members.keys.toList())
        assertEquals("last", assertIs<JsonString>(object1.members["b"]).value)
        val array = assertIs<JsonArray>(object1.members["a"])
        assertEquals(true, assertIs<JsonBoolean>(array.items[0]).value)
        assertEquals(false, assertIs<JsonBoolean>(array.items[1]).value)
        assertIs<JsonNull>(array.items[2])
        assertEquals("1.50e+2", assertIs<JsonNumber>(parse("1.50e+2")).text)
    }

    @Test
    fun `a string decodes escapes and UTF-8`() {
        assertEquals("a\"\\/\b\u000C\n\r\tzé😀", assertIs<JsonString>(parse("\"a\\\"\\\\\\/\\b\\f\\n\\r\\t\\u007aé\\ud83d\\ude00\"")).value)
    }

    @Test
    fun `nesting of 64 levels parses and 65 fails`() {
        val ok = "[".repeat(64) + "]".repeat(64)
        val tooDeep = "[".repeat(65) + "]".repeat(65)

        assertIs<JsonArray>(parse(ok))
        val failure = assertFailsWith<JsonParseException> { parse(tooDeep) }
        assertTrue("64" in failure.message.orEmpty(), failure.message)
        assertFailsWith<JsonParseException> { parse("{\"a\":".repeat(65) + "1" + "}".repeat(65)) }
        assertFailsWith<JsonParseException> { parse("[".repeat(1_000_000)) }
    }

    @Test
    fun `input of 16 MiB parses and one byte more fails without being read into a tree`() {
        val padding = " ".repeat(JsonReader.MAX_BYTES - 2)
        assertIs<JsonArray>(JsonReader.parse(("[$padding]").toByteArray()))

        val failure = assertFailsWith<JsonParseException> { JsonReader.parse(ByteArray(JsonReader.MAX_BYTES + 1) { '['.code.toByte() }) }
        assertTrue("larger than" in failure.message.orEmpty(), failure.message)

        var consumed = 0L
        val endless =
            object : InputStream() {
                override fun read(): Int {
                    consumed++
                    return ' '.code
                }

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int {
                    java.util.Arrays.fill(b, off, off + len, ' '.code.toByte())
                    consumed += len
                    return len
                }
            }
        assertFailsWith<JsonParseException> { JsonReader.parse(endless) }
        assertTrue(consumed <= JsonReader.MAX_BYTES + 1L, "read $consumed bytes")
    }

    @Test
    fun `a failure names the byte and what was expected`() {
        val failure = assertFailsWith<JsonParseException> { parse("""{"a" 1}""") }

        assertEquals("at byte 5: expected ':', found byte 0x31", failure.message)
    }

    @Test
    fun `values the keep filter rejects are parsed and dropped`() {
        val value = JsonReader.parse("""{"a":1,"b":[1,{"c":2}]}""".toByteArray(), keep = { it[0] == "a" })

        assertEquals(listOf("a"), (value as JsonObject).members.keys.toList())
    }

    @Test
    fun `a dropped value is still checked`() {
        assertFailsWith<JsonParseException> { JsonReader.parse("""{"a":1,"b":[1,}""".toByteArray(), keep = { it[0] == "a" }) }
    }

    @Test
    fun `more kept values than the budget fail`() {
        assertEquals(4, (JsonReader.parse("[1,2,3]".toByteArray(), maxKept = 4) as JsonArray).items.size + 1)
        assertFailsWith<JsonLimitException> { JsonReader.parse("[1,2,3]".toByteArray(), maxKept = 3) }
    }
}
