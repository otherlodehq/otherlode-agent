package dev.otherlode.export

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

private const val MAX_HEAD_BYTES = 256 * 1024
private const val MAX_INTERIM_RESPONSES = 10
private const val PROXY_AUTHENTICATION_REQUIRED = 407
private val STATUS_LINE = Regex("HTTP/1\\.[01] (\\d{3})(?: .*)?")

/**
 * An [HttpTransport] that needs only `java.base`. Each request gets a connection of its own. It reads the
 * proxy selector and the TLS context once, on first use.
 */
internal class SocketHttpTransport(
    private val connectTimeout: Duration,
    proxySelector: () -> ProxySelector? = ProxySelector::getDefault,
    sslContext: () -> SSLContext = SSLContext::getDefault,
) : HttpTransport {
    private val proxySelector by lazy(proxySelector)
    private val sslContext by lazy(sslContext)

    override fun post(
        uri: URI,
        headers: List<Pair<String, String>>,
        body: ByteArray,
        timeout: Duration,
    ): HttpReply {
        val target = Target(uri)
        headers.firstOrNull { (_, value) -> !value.all(::isHeaderChar) }?.let { throw HeaderRefusedException(it.first) }
        val exchange = Exchange(target, headers, body)
        val reply = CompletableFuture<HttpReply>()
        val worker =
            Thread(null, {
                try {
                    reply.complete(exchange.run())
                } catch (e: Throwable) {
                    reply.completeExceptionally(e)
                }
            }, "otherlode-http", 0, false)
        worker.isDaemon = true
        worker.start()
        try {
            return reply.get(timeout.toNanos(), TimeUnit.NANOSECONDS)
        } catch (e: TimeoutException) {
            throw SocketTimeoutException("otherlode: the exchange took longer than $timeout")
        } catch (e: ExecutionException) {
            throw e.cause as? Exception ?: e
        } finally {
            exchange.close()
        }
    }

    private fun isHeaderChar(char: Char): Boolean = char == '\t' || (char in ' '..'\u00ff' && char != '\u007f')

    private class Target(
        val uri: URI,
    ) {
        val secure =
            when (uri.scheme?.lowercase()) {
                "https" -> true
                "http" -> false
                else -> throw IllegalArgumentException("otherlode: $uri is not an http or https URL")
            }
        private val bracketedHost = requireNotNull(uri.host) { "otherlode: $uri names no host" }
        val host = bracketedHost.removeSurrounding("[", "]")
        val port = if (uri.port != -1) uri.port else if (secure) 443 else 80
        val authority = "$bracketedHost:$port"
        val hostHeader = if (uri.port == -1) bracketedHost else authority
        val path = uri.rawPath.orEmpty().ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
    }

    private inner class Exchange(
        private val target: Target,
        private val headers: List<Pair<String, String>>,
        private val body: ByteArray,
    ) : Closeable {
        private var socket: Socket? = null
        private var closed = false

        fun run(): HttpReply {
            val proxy = httpProxy()
            val connection = open(proxy ?: InetSocketAddress(target.host, target.port))
            if (!target.secure) return send(connection, if (proxy != null) "http://${target.hostHeader}${target.path}" else target.path)
            if (proxy != null) {
                val answer = openTunnel(connection)
                if (answer.status == PROXY_AUTHENTICATION_REQUIRED) return answer
                if (answer.status !in 200..299) throw IOException("otherlode: the proxy refused the tunnel with status ${answer.status}")
            }
            return send(encrypt(connection), target.path)
        }

        private fun httpProxy(): InetSocketAddress? {
            val proxy = proxySelector?.select(target.uri)?.firstOrNull() ?: return null
            if (proxy.type() != Proxy.Type.HTTP) return null
            val address = proxy.address() as InetSocketAddress
            return if (address.isUnresolved) InetSocketAddress(address.hostString, address.port) else address
        }

        private fun open(address: InetSocketAddress): Socket {
            val opened = Socket(Proxy.NO_PROXY)
            synchronized(this) {
                if (closed) throw SocketException("otherlode: the exchange has ended")
                socket = opened
            }
            opened.tcpNoDelay = true
            opened.connect(address, connectTimeout.toMillis().toInt())
            return opened
        }

        private fun openTunnel(connection: Socket): HttpReply {
            val head = "CONNECT ${target.authority} HTTP/1.1\r\nHost: ${target.authority}\r\nUser-Agent: $USER_AGENT\r\n\r\n"
            connection.getOutputStream().write(head.toByteArray(Charsets.ISO_8859_1))
            return ResponseReader(connection.getInputStream()).readHead()
        }

        private fun encrypt(connection: Socket): Socket {
            val encrypted = sslContext.socketFactory.createSocket(connection, target.host, target.port, true) as SSLSocket
            encrypted.sslParameters = encrypted.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            encrypted.startHandshake()
            return encrypted
        }

        private fun send(
            connection: Socket,
            requestTarget: String,
        ): HttpReply {
            val head =
                buildString {
                    append("POST $requestTarget HTTP/1.1\r\n")
                    append("Host: ${target.hostHeader}\r\n")
                    append("Connection: close\r\n")
                    append("Content-Length: ${body.size}\r\n")
                    append("User-Agent: $USER_AGENT\r\n")
                    for ((name, value) in headers) append("$name: $value\r\n")
                    append("\r\n")
                }.toByteArray(Charsets.ISO_8859_1)
            val reader = ResponseReader(connection.getInputStream().buffered())
            try {
                connection.getOutputStream().write(head + body)
                connection.getOutputStream().flush()
            } catch (e: IOException) {
                // A receiver can refuse, with a 413 for one, and close before it has read the whole body.
                val answer =
                    try {
                        reader.read()
                    } catch (unanswered: IOException) {
                        throw e
                    }
                return if (answer.status in 200..299) throw e else answer
            }
            return reader.read()
        }

        override fun close() {
            val open =
                synchronized(this) {
                    closed = true
                    socket
                }
            try {
                open?.close()
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        val USER_AGENT = "Java-http-client/${System.getProperty("java.version")}"
    }
}

private class ResponseReader(
    private val input: InputStream,
) {
    private var headBytes = 0

    fun read(): HttpReply {
        repeat(MAX_INTERIM_RESPONSES) {
            val reply = readHead()
            if (reply.status >= 200) {
                val start = CappedOutput(MAX_REPLY_BODY_BYTES)
                readBody(reply, start)
                return reply.withBody(start.toByteArray())
            }
        }
        throw ProtocolException("More than $MAX_INTERIM_RESPONSES interim responses")
    }

    fun readHead(): HttpReply {
        val statusLine = readLine() ?: throw EOFException("otherlode: the connection closed before a response arrived")
        val status = STATUS_LINE.matchEntire(statusLine) ?: throw ProtocolException("Invalid status line: \"$statusLine\"")
        val headers = mutableListOf<Pair<String, String>>()
        while (true) {
            val line = readLine() ?: throw EOFException("otherlode: the connection closed inside the response headers")
            if (line.isEmpty()) return HttpReply(status.groupValues[1].toInt(), headers)
            val colon = line.indexOf(':')
            if (colon <= 0) throw ProtocolException("Invalid header line: \"$line\"")
            headers += line.substring(0, colon).trim() to line.substring(colon + 1).trim()
        }
    }

    private fun readBody(
        reply: HttpReply,
        into: OutputStream,
    ) {
        if (reply.status == 204 || reply.status == 304) return
        val length = reply.header("Content-Length")
        when {
            reply.headers("Transfer-Encoding").any { it.endsWith("chunked", ignoreCase = true) } -> readChunks(into)
            length != null -> copy(length.toLongOrNull()?.takeIf { it >= 0 } ?: throw ProtocolException("Invalid Content-Length: \"$length\""), into)
            else -> input.transferTo(into)
        }
    }

    private fun readChunks(into: OutputStream) {
        while (true) {
            val line = readLine() ?: throw EOFException("otherlode: the connection closed inside the response body")
            val size = line.substringBefore(';').trim().toLongOrNull(16)?.takeIf { it >= 0 } ?: throw ProtocolException("Invalid chunk size: \"$line\"")
            headBytes = 0
            if (size == 0L) break
            copy(size, into)
            if (readLine() != "") throw ProtocolException("A chunk does not end where its size says")
        }
        while (!readLine().isNullOrEmpty()) Unit
    }

    private fun copy(
        count: Long,
        into: OutputStream,
    ) {
        val buffer = ByteArray(8 * 1024)
        var left = count
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (read < 0) throw EOFException("otherlode: the connection closed inside the response body")
            into.write(buffer, 0, read)
            left -= read
        }
    }

    private fun readLine(): String? {
        val line = ByteArrayOutputStream()
        while (true) {
            val next = input.read()
            if (next < 0) return if (line.size() == 0) null else throw EOFException("otherlode: the connection closed inside a line")
            if (next == '\n'.code) return line.toString(Charsets.ISO_8859_1).removeSuffix("\r")
            if (++headBytes > MAX_HEAD_BYTES) throw ProtocolException("The response headers are over $MAX_HEAD_BYTES bytes")
            line.write(next)
        }
    }
}
