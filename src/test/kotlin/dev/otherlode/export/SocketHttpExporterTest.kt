package dev.otherlode.export

import java.time.Duration

private fun socketTransport(): Lazy<HttpTransport> = lazy { SocketHttpTransport(Duration.ofSeconds(10)) }

class SocketHttpExporterTest : HttpExporterTest() {
    override fun transport() = socketTransport()
}

class SocketHttpExporterStoredTest : HttpExporterStoredTest() {
    override fun transport() = socketTransport()
}

class SocketHttpExporterRetryAfterTest : HttpExporterRetryAfterTest() {
    override fun transport() = socketTransport()
}

class SocketIngestNoticesTest : IngestNoticesTest() {
    override fun transport() = socketTransport()
}
