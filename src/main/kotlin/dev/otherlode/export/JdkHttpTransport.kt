package dev.otherlode.export

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal class JdkHttpTransport(
    connectTimeout: Duration,
) : HttpTransport {
    private val client =
        HttpClient
            .newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(connectTimeout)
            .build()

    override fun post(
        uri: URI,
        headers: List<Pair<String, String>>,
        body: ByteArray,
        timeout: Duration,
    ): HttpReply {
        val request = HttpRequest.newBuilder(uri).timeout(timeout).POST(HttpRequest.BodyPublishers.ofByteArray(body))
        for ((name, value) in headers) {
            try {
                request.header(name, value)
            } catch (e: IllegalArgumentException) {
                throw HeaderRefusedException(name)
            }
        }
        val response = sendWithin(request.build(), timeout)
        val replyHeaders = response.headers().map().flatMap { (name, values) -> values.map { name to it } }
        return HttpReply(response.statusCode(), replyHeaders, response.body())
    }

    private fun sendWithin(
        request: HttpRequest,
        timeout: Duration,
    ): HttpResponse<ByteArray> {
        val future = client.sendAsync(request, { StartOfBody() })
        try {
            return future.get(timeout.toNanos(), TimeUnit.NANOSECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            throw HttpTimeoutException("otherlode: the exchange took longer than $timeout")
        } catch (e: ExecutionException) {
            throw e.cause as? Exception ?: e
        } catch (e: InterruptedException) {
            future.cancel(true)
            throw e
        }
    }
}

private class StartOfBody : HttpResponse.BodySubscriber<ByteArray> {
    private val result = CompletableFuture<ByteArray>()
    private val start = CappedOutput(MAX_REPLY_BODY_BYTES)

    override fun getBody(): CompletionStage<ByteArray> = result

    override fun onSubscribe(subscription: Flow.Subscription) = subscription.request(Long.MAX_VALUE)

    override fun onNext(buffers: List<ByteBuffer>) {
        for (buffer in buffers) {
            val bytes = ByteArray(minOf(buffer.remaining(), MAX_REPLY_BODY_BYTES))
            buffer.get(bytes)
            start.write(bytes)
        }
    }

    override fun onError(throwable: Throwable) {
        result.completeExceptionally(throwable)
    }

    override fun onComplete() {
        result.complete(start.toByteArray())
    }
}
