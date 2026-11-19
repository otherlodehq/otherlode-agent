package dev.otherlode.sbom

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

internal sealed interface JsonValue

internal class JsonObject(
    val members: Map<String, JsonValue>,
) : JsonValue

internal class JsonArray(
    val items: List<JsonValue>,
) : JsonValue

internal class JsonString(
    val value: String,
) : JsonValue

internal class JsonNumber(
    val text: String,
) : JsonValue

internal class JsonBoolean(
    val value: Boolean,
) : JsonValue

internal object JsonNull : JsonValue

internal open class JsonParseException(
    message: String,
) : Exception(message)

internal class JsonLimitException(
    message: String,
    val itemLimit: Boolean,
) : JsonParseException(message)

internal object JsonReader {
    const val MAX_BYTES: Int = 16 * 1024 * 1024
    const val MAX_DEPTH: Int = 64
    const val ITEM: String = "[]"

    fun parse(
        bytes: ByteArray,
        keep: (List<String>) -> Boolean = { true },
        maxKept: Long = Long.MAX_VALUE,
        counted: (List<String>) -> Boolean = { false },
        maxCounted: Long = Long.MAX_VALUE,
    ): JsonValue {
        if (bytes.size > MAX_BYTES) throw JsonParseException("the input is larger than $MAX_BYTES bytes")
        return Parser(bytes, keep, maxKept, counted, maxCounted).parseDocument()
    }

    fun parse(
        stream: InputStream,
        keep: (List<String>) -> Boolean = { true },
        maxKept: Long = Long.MAX_VALUE,
        counted: (List<String>) -> Boolean = { false },
        maxCounted: Long = Long.MAX_VALUE,
    ): JsonValue = parse(stream.readNBytes(MAX_BYTES + 1), keep, maxKept, counted, maxCounted)

    private class Parser(
        private val bytes: ByteArray,
        private val keep: (List<String>) -> Boolean,
        private val maxKept: Long,
        private val counted: (List<String>) -> Boolean,
        private val maxCounted: Long,
    ) {
        private var position = 0
        private val path = ArrayList<String>()
        private var kept = 0L
        private var countedItems = 0L

        fun parseDocument(): JsonValue {
            skipWhitespace()
            val value = parseValue(0, true)
            skipWhitespace()
            if (position < bytes.size) fail("the end of the input")
            return value
        }

        private fun fail(expected: String): Nothing {
            val found = if (position < bytes.size) "byte 0x%02x".format(bytes[position].toInt() and 0xFF) else "the end of the input"
            throw JsonParseException("at byte $position: expected $expected, found $found")
        }

        private fun peek(): Int = if (position < bytes.size) bytes[position].toInt() and 0xFF else -1

        private fun skipWhitespace() {
            while (true) {
                when (peek()) {
                    ' '.code, '\t'.code, '\n'.code, '\r'.code -> position++
                    else -> return
                }
            }
        }

        private fun parseValue(
            depth: Int,
            retain: Boolean,
        ): JsonValue {
            if (retain && ++kept > maxKept) throw JsonLimitException("it holds more than $maxKept values to read", itemLimit = false)
            return when (peek()) {
                '{'.code -> parseObject(depth + 1, retain)
                '['.code -> parseArray(depth + 1, retain)
                '"'.code -> JsonString(parseString())
                't'.code -> literal("true", JsonBoolean(true))
                'f'.code -> literal("false", JsonBoolean(false))
                'n'.code -> literal("null", JsonNull)
                '-'.code, in '0'.code..'9'.code -> parseNumber()
                else -> fail("a value")
            }
        }

        private fun literal(
            word: String,
            value: JsonValue,
        ): JsonValue {
            for (c in word) {
                if (peek() != c.code) fail("'$word'")
                position++
            }
            return value
        }

        private fun checkDepth(depth: Int) {
            if (depth > MAX_DEPTH) throw JsonParseException("at byte $position: nesting is deeper than $MAX_DEPTH")
        }

        private fun parseObject(
            depth: Int,
            retain: Boolean,
        ): JsonValue {
            checkDepth(depth)
            position++
            val members = LinkedHashMap<String, JsonValue>()
            skipWhitespace()
            if (peek() == '}'.code) {
                position++
                return JsonObject(members)
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"'.code) fail("a string key")
                val key = parseString()
                skipWhitespace()
                if (peek() != ':'.code) fail("':'")
                position++
                skipWhitespace()
                path += key
                val child = retain && keep(path)
                val value = parseValue(depth, child)
                path.removeAt(path.lastIndex)
                if (child) members[key] = value
                skipWhitespace()
                when (peek()) {
                    ','.code -> {
                        position++
                    }

                    '}'.code -> {
                        position++
                        return JsonObject(members)
                    }

                    else -> {
                        fail("',' or '}'")
                    }
                }
            }
        }

        private fun parseArray(
            depth: Int,
            retain: Boolean,
        ): JsonValue {
            checkDepth(depth)
            position++
            val items = ArrayList<JsonValue>()
            val count = retain && counted(path)
            path += ITEM
            val child = retain && keep(path)
            path.removeAt(path.lastIndex)
            skipWhitespace()
            if (peek() == ']'.code) {
                position++
                return JsonArray(items)
            }
            while (true) {
                skipWhitespace()
                if (count &&
                    ++countedItems > maxCounted
                ) {
                    throw JsonLimitException("it holds more than $maxCounted counted items", itemLimit = true)
                }
                path += ITEM
                val value = parseValue(depth, child)
                path.removeAt(path.lastIndex)
                if (child) items += value
                skipWhitespace()
                when (peek()) {
                    ','.code -> {
                        position++
                    }

                    ']'.code -> {
                        position++
                        return JsonArray(items)
                    }

                    else -> {
                        fail("',' or ']'")
                    }
                }
            }
        }

        private fun parseNumber(): JsonValue {
            val start = position
            if (peek() == '-'.code) position++
            when (peek()) {
                '0'.code -> position++
                in '1'.code..'9'.code -> skipDigits()
                else -> fail("a digit")
            }
            if (peek() == '.'.code) {
                position++
                if (peek() !in '0'.code..'9'.code) fail("a digit after '.'")
                skipDigits()
            }
            if (peek() == 'e'.code || peek() == 'E'.code) {
                position++
                if (peek() == '+'.code || peek() == '-'.code) position++
                if (peek() !in '0'.code..'9'.code) fail("a digit in the exponent")
                skipDigits()
            }
            return JsonNumber(String(bytes, start, position - start, Charsets.US_ASCII))
        }

        private fun skipDigits() {
            while (peek() in '0'.code..'9'.code) position++
        }

        private fun parseString(): String {
            position++
            val out = StringBuilder()
            var runStart = position
            while (true) {
                val b = peek()
                when {
                    b < 0 -> {
                        fail("the closing '\"'")
                    }

                    b == '"'.code -> {
                        flush(out, runStart)
                        position++
                        return out.toString()
                    }

                    b == '\\'.code -> {
                        flush(out, runStart)
                        position++
                        parseEscape(out)
                        runStart = position
                    }

                    b < 0x20 -> {
                        fail("an escaped control character")
                    }

                    else -> {
                        position++
                    }
                }
            }
        }

        private fun flush(
            out: StringBuilder,
            runStart: Int,
        ) {
            if (position == runStart) return
            if ((runStart until position).all { bytes[it] >= 0 }) {
                out.append(String(bytes, runStart, position - runStart, Charsets.US_ASCII))
                return
            }
            val decoder =
                Charsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
            try {
                out.append(decoder.decode(ByteBuffer.wrap(bytes, runStart, position - runStart)))
            } catch (_: CharacterCodingException) {
                position = runStart
                fail("valid UTF-8")
            }
        }

        private fun parseEscape(out: StringBuilder) {
            when (peek()) {
                '"'.code -> {
                    out.append('"')
                }

                '\\'.code -> {
                    out.append('\\')
                }

                '/'.code -> {
                    out.append('/')
                }

                'b'.code -> {
                    out.append('\b')
                }

                'f'.code -> {
                    out.append('\u000C')
                }

                'n'.code -> {
                    out.append('\n')
                }

                'r'.code -> {
                    out.append('\r')
                }

                't'.code -> {
                    out.append('\t')
                }

                'u'.code -> {
                    position++
                    var code = 0
                    repeat(4) {
                        val digit = Character.digit(peek(), 16)
                        if (peek() < 0 || peek() > 0x7F || digit < 0) fail("a hexadecimal digit")
                        code = code * 16 + digit
                        position++
                    }
                    out.append(code.toChar())
                    return
                }

                else -> {
                    fail("an escape character")
                }
            }
            position++
        }
    }
}
