package dev.otherlode.export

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

/** The status and headers of a response. A header name matches in any letter case. */
class HttpReply(
    val status: Int,
    private val headers: List<Pair<String, String>>,
) {
    /** The first value of [name], or null when the response has none. */
    fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    /** Every value of [name], in the order they arrived. */
    fun headers(name: String): List<String> = headers.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }
}

internal class HeaderRefusedException(
    header: String,
) : RuntimeException("otherlode: the $header header value is not valid, so nothing can be sent", null, false, false)
