package com.example.demo.spring

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.otherlode.proto.DeltaBatch
import dev.otherlode.proto.ProbeManifest
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpringBootFatJarTest {
    private val manifests = CopyOnWriteArrayList<ProbeManifest>()
    private val batches = CopyOnWriteArrayList<DeltaBatch>()
    private val collector =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { accept(it) }
            start()
        }
    private val output = File.createTempFile("spring-boot-fat-jar", ".log")
    private var app: Process? = null

    @AfterTest
    fun stop() {
        app?.destroyForcibly()?.waitFor()
        collector.stop(0)
        output.delete()
    }

    private fun accept(exchange: HttpExchange) {
        val body = exchange.requestBody.readBytes()
        when (exchange.requestURI.path) {
            "/v1/otherlode/manifest" -> manifests += ProbeManifest.parseFrom(body)
            "/v1/otherlode/deltas" -> batches += DeltaBatch.parseFrom(body)
        }
        exchange.sendResponseHeaders(202, -1)
        exchange.close()
    }

    private fun send(
        port: Int,
        method: String,
        path: String,
    ): Int {
        val request =
            HttpRequest
                .newBuilder(URI.create("http://127.0.0.1:$port$path"))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build()
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
    }

    @Test
    fun `under the shipped agent no module switches off and each request counts once`() {
        val port = ServerSocket(0).use { it.localPort }
        val options =
            "serviceName=fat-jar,includePackages=com.example.demo.spring,flushIntervalSeconds=1," +
                "exportUrl=http://127.0.0.1:${collector.address.port}"
        val process =
            ProcessBuilder(
                File(System.getProperty("java.home"), "bin/java").path,
                "-javaagent:${System.getProperty("demo.agentJar")}=$options",
                "-jar",
                System.getProperty("demo.springBootJar"),
                "--server.port=$port",
            ).redirectErrorStream(true).redirectOutput(output).start()
        app = process
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90)
        while ("Started SpringDemoApplication" !in output.readText()) {
            assertTrue(process.isAlive && System.nanoTime() < deadline, output.readText())
            Thread.sleep(100)
        }

        assertEquals(200, send(port, "GET", "/orders/1"))
        assertEquals(200, send(port, "GET", "/orders/2"))
        assertEquals(200, send(port, "POST", "/orders"))
        assertEquals(200, send(port, "POST", "/__shutdown"))
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), output.readText())

        assertEquals(emptyList(), manifests.flatMap { it.disabledEndpointModulesList }, output.readText())
        val names = manifests.flatMap { it.endpointsList }.associate { it.endpointId to "${it.verb} ${it.routeTemplate}" }
        val hits =
            batches
                .flatMap { it.endpointDeltasList }
                .groupBy({ names.getValue(it.endpointId) }, { it.hitsTotal })
                .mapValues { (_, totals) -> totals.max() }
                .filterValues { it > 0 }
        assertEquals(mapOf("GET /orders/{id}" to 2L, "POST /orders" to 1L, "POST /__shutdown" to 1L), hits, output.readText())
    }
}
