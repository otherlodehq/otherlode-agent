package dev.otherlode.export

import java.io.ByteArrayOutputStream
import java.net.URI
import java.time.Duration

/** Sends one HTTP/1.1 POST. It never retries and never follows a redirect. */
interface HttpTransport {
    /**
     * Posts [body] to [uri] with [headers] and returns once the whole response has arrived. It throws
     * when that takes longer than [timeout], and a [java.net.ProtocolException] for a malformed response.
     */
    fun post(
        uri: URI,
        headers: List<Pair<String, String>>,
        body: ByteArray,
        timeout: Duration,
    ): HttpReply
}

/** The status, headers and start of the [body] of a response. A header name matches in any letter case. */
class HttpReply(
    val status: Int,
    private val headers: List<Pair<String, String>>,
    val body: ByteArray = ByteArray(0),
) {
    /** The first value of [name], or null when the response has none. */
    fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    internal fun withBody(body: ByteArray): HttpReply = HttpReply(status, headers, body)

    /** Every value of [name], in the order they arrived. */
    fun headers(name: String): List<String> = headers.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }
}

internal const val MAX_REPLY_BODY_BYTES = 4 * 1024

internal class CappedOutput(
    private val limit: Int,
) : ByteArrayOutputStream() {
    override fun write(byte: Int) {
        if (size() < limit) super.write(byte)
    }

    override fun write(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ) {
        super.write(bytes, offset, minOf(length, limit - size()))
    }
}

internal fun HttpReply.refusalReason(secret: String?): String? {
    val text = body.toString(Charsets.UTF_8)
    val reason =
        when (header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()) {
            "application/json" -> jsonError(text)
            "text/plain" -> text.trim().lineSequence().first()
            else -> null
        }
    return reason
        ?.trim()
        ?.let { if (secret.isNullOrEmpty()) it else it.replace(secret, "<token>") }
        ?.take(MAX_REASON_CHARS)
        ?.map { if (it in ' '..'~') it else '?' }
        ?.joinToString("")
        ?.ifEmpty { null }
}

private const val MAX_REASON_CHARS = 200
private val JSON_ERROR_START = Regex("\"error\"\\s*:\\s*\"")

private fun jsonError(json: String): String? {
    var at = (JSON_ERROR_START.find(json) ?: return null).range.last + 1
    val value = StringBuilder()
    while (at < json.length && json[at] != '"') {
        if (json[at] != '\\') {
            value.append(json[at++])
            continue
        }
        val code = if (json.startsWith("\\u", at)) json.drop(at + 2).take(4).toIntOrNull(16) else null
        value.append(code?.toChar() ?: json.getOrElse(at + 1) { ' ' })
        at += if (code == null) 2 else 6
    }
    return value.toString()
}

internal class HeaderRefusedException(
    header: String,
) : RuntimeException("otherlode: the $header header value is not valid, so nothing can be sent", null, false, false)
