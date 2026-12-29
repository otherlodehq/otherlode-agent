package dev.otherlode.export

import dev.otherlode.bootstrap.OtherlodeLoggers
import dev.otherlode.instrumentation.BootstrapHolder
import java.net.ProtocolException
import java.net.URI
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Sends every payload shape to a receiver at [endpoint] over plain HTTP/1.1, with up to
 * [maxAttempts] attempts and capped exponential backoff.
 *
 * It retries an attempt that throws, unless [authToken] is not a valid header value, which fails at
 * once. It retries a 5xx, a 408 or a 429 too. Any other 4xx fails at once with an
 * [ExportFailedException] whose [ExportFailedException.refused] is true. Only a 202 counts as stored.
 * Any other 2xx fails at once without a retry and without being a refusal. A 202 may carry
 * `Otherlode-Notice` headers, which [notices] logs. A `Retry-After` of at most [maxRetryAfter]
 * replaces the backoff for that wait. A longer one ends the send with the failure an exhausted
 * retry gives. If every attempt fails, the last failure propagates.
 *
 * Exporters given the same [lazyTransport] share one client. [requestTimeout] bounds each attempt's
 * whole exchange, response body included.
 */
class HttpExporter(
    private val endpoint: String,
    private val authToken: String? = null,
    transport: Lazy<HttpTransport> = lazyTransport(),
    private val maxAttempts: Int = 5,
    private val initialBackoff: Duration = Duration.ofMillis(200),
    private val maxBackoff: Duration = Duration.ofSeconds(30),
    private val requestTimeout: Duration = DEFAULT_TIMEOUT,
    private val maxRetryAfter: Duration = Duration.ofSeconds(2),
    private val notices: IngestNotices = IngestNotices(),
) : Exporter {
    private val transport: HttpTransport by transport

    override fun exportDeltaBatch(batch: DeltaBatch) {
        post("$endpoint/v1/otherlode/deltas", ProtoPayloadCodec.encode(batch))
    }

    override fun exportManifest(manifest: ProbeManifest) {
        post("$endpoint/v1/otherlode/manifest", ProtoPayloadCodec.encode(manifest))
    }

    override fun exportStaticBaseline(baseline: StaticBaseline) {
        post("$endpoint/v1/otherlode/static-baseline", ProtoPayloadCodec.encode(baseline))
    }

    override fun exportClassListing(listing: ClassListing) {
        post("$endpoint/v1/otherlode/class-listing", ProtoPayloadCodec.encode(listing))
    }

    private fun post(
        uri: String,
        body: ByteArray,
    ) {
        val headers =
            listOfNotNull(
                "Content-Type" to "application/x-protobuf",
                authToken?.let { "Authorization" to "Bearer $it" },
            )
        var backoff = initialBackoff
        var lastError: Exception? = null
        for (attempt in 1..maxAttempts) {
            var retryAfter: Duration? = null
            var noticeValues: List<String> = emptyList()
            var reason = ""
            val status =
                try {
                    val reply = transport.post(URI.create(uri), headers, body, requestTimeout)
                    retryAfter = parseRetryAfter(reply.header("Retry-After"))
                    noticeValues = reply.headers("Otherlode-Notice")
                    if (reply.status !in 200..299) reason = reply.refusalReason(authToken)?.let { ": $it" }.orEmpty()
                    reply.status
                } catch (e: HeaderRefusedException) {
                    throw ExportFailedException(e.message.orEmpty())
                } catch (e: Exception) {
                    lastError =
                        when (e) {
                            is ProtocolException -> printableFailure(uri, e)
                            is InterruptedException -> e
                            else -> ExportFailedException("otherlode: sending to $uri failed, ${e.javaClass.name}", cause = e)
                        }
                    null
                }
            if (status != null) {
                if (status == 202) {
                    notices.report(noticeValues)
                    return
                }
                if (status in 200..299) {
                    throw ExportFailedException("otherlode: $uri answered $status, not 202, so the payload counts as not stored", status)
                }
                if (!isRetryable(status)) {
                    throw ExportFailedException(
                        "otherlode: unexpected status $status from $uri$reason",
                        status,
                        refused =
                            status in 400..499,
                    )
                }
                lastError = ExportFailedException("otherlode: unexpected status $status from $uri$reason", status)
                if (retryAfter != null && retryAfter > maxRetryAfter) break
            }
            if (attempt < maxAttempts) {
                val wait = retryAfter?.takeIf { status != null && it <= maxRetryAfter }
                if (wait != null) {
                    Thread.sleep(wait.toMillis())
                } else {
                    Thread.sleep(backoff.toMillis())
                }
                backoff = minOf(backoff.multipliedBy(2), maxBackoff)
            }
        }
        throw lastError ?: ExportFailedException("otherlode: export to $uri failed")
    }

    private fun printableFailure(
        uri: String,
        e: ProtocolException,
    ): ExportFailedException {
        val printable =
            e.message
                .orEmpty()
                .take(MAX_MESSAGE_CHARS)
                .map { if (it in ' '..'~') it else '?' }
                .joinToString("")
        return ExportFailedException("otherlode: malformed response from $uri, ${e.javaClass.name}: $printable")
    }

    private fun isRetryable(status: Int): Boolean = isRetryableStatus(status)

    companion object {
        /**
         * A transport built on first use, with a 10-second connect timeout. It uses the JDK's HTTP client
         * when `java.net.http` is in the boot layer, and a [SocketHttpTransport] otherwise.
         */
        fun lazyTransport(): Lazy<HttpTransport> =
            lazy {
                if (BootstrapHolder.isInstalled()) OtherlodeLoggers.awaitGate()
                if (ModuleLayer.boot().findModule("java.net.http").isPresent) {
                    JdkHttpTransport(DEFAULT_TIMEOUT)
                } else {
                    SocketHttpTransport(DEFAULT_TIMEOUT)
                }
            }

        private val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(10)
        private const val MAX_MESSAGE_CHARS = 200

        internal fun parseRetryAfter(value: String?): Duration? {
            val text = value?.trim()
            if (text.isNullOrEmpty()) return null
            if (text.all { it in '0'..'9' }) {
                val seconds = text.toLongOrNull() ?: return Duration.ofSeconds(Long.MAX_VALUE / 1000)
                return Duration.ofSeconds(minOf(seconds, Long.MAX_VALUE / 1000))
            }
            val date =
                try {
                    ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME)
                } catch (e: DateTimeParseException) {
                    return null
                }
            val wait = Duration.between(ZonedDateTime.now(), date)
            return wait.takeIf { !it.isNegative && !it.isZero }
        }

        private fun isRetryableStatus(status: Int): Boolean = status >= 500 || status == 408 || status == 429
    }
}

/**
 * A failed send. [statusCode] is null when the failure was not an HTTP response. [refused] is true
 * when the receiver answered with a 4xx that is not retried, and false for every other failure.
 * [cause] is the transport's own failure when no answer came.
 */
class ExportFailedException(
    message: String,
    val statusCode: Int? = null,
    val refused: Boolean = false,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
