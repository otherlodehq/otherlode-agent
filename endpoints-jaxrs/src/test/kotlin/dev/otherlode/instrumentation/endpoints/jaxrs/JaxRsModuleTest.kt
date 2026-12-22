package dev.otherlode.instrumentation.endpoints.jaxrs

import com.example.jaxrs.fixture.ApiOrdersResource
import com.example.jaxrs.fixture.CatalogueResource
import com.example.jaxrs.fixture.OrdersResource
import com.example.jaxrs.fixture.ReportsResource
import com.example.jaxrs.fixture.ShelfResource
import dev.otherlode.export.EndpointDiscoverySource
import dev.otherlode.export.ResourceAttributes
import org.glassfish.jersey.jdkhttp.JdkHttpServerFactory
import org.glassfish.jersey.server.ResourceConfig
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val CATALOGUE_REQUESTS = listOf("count", "item/7", "related/7", "named/seven", "latest", "page/3")
private val SHELF_REQUESTS_JERSEY_REFUSES = listOf("guarded/7", "array", "list", "annotated/7")

class JaxRsModuleTest {
    @Test
    fun `registration and dispatch through a real Jersey server are tracked end to end`() {
        val endpointRegistry = JaxRsTestAgent.endpointRegistry
        val probeRegistry = JaxRsTestAgent.probeRegistry

        val resourceConfig =
            ResourceConfig(
                OrdersResource::class.java,
                ApiOrdersResource::class.java,
                ReportsResource::class.java,
                CatalogueResource::class.java,
                ShelfResource::class.java,
            )
        val server = JdkHttpServerFactory.createHttpServer(URI.create("http://localhost:0/"), resourceConfig)

        try {
            val port = server.address.port
            val client = HttpClient.newHttpClient()
            get(client, port, "/orders/42")
            get(client, port, "/orders/42")
            post(client, port, "/orders")
            get(client, port, "/orders/sub/leaf")
            purge(client, port, "/orders/42/purge")
            get(client, port, "/api/orders/7")
            post(client, port, "/api/orders")
            get(client, port, "/reports/summary")
            get(client, port, "/reports/archive")
            val catalogueStatuses = CATALOGUE_REQUESTS.associateWith { status(client, port, "/catalogue/$it") }
            val unservedStatuses = SHELF_REQUESTS_JERSEY_REFUSES.associateWith { status(client, port, "/shelf/$it") }
            val brokenStatus = status(client, port, "/reports/broken")
            val auditStatus = status(client, port, "/api/orders/7/audit")

            assertEquals(404, auditStatus, "audit inherits nothing under the all-or-nothing rule, so Jersey has no route for it")

            assertEquals(500, brokenStatus)
            assertEquals(CATALOGUE_REQUESTS.associateWith { 200 } + ("page/3" to 404), catalogueStatuses)
            assertEquals(SHELF_REQUESTS_JERSEY_REFUSES.associateWith { 404 }, unservedStatuses)

            val endpoints = endpointRegistry.endpoints()
            val byIdentity = endpoints.associateBy { "${it.verb} ${it.routeTemplate}" }
            assertEquals(
                setOf(
                    "GET /orders/{id}",
                    "POST /orders",
                    "GET /orders/{id}/invoice",
                    "DELETE /orders/{id}",
                    "* /orders/sub",
                    "GET /sub/leaf",
                    "PURGE /orders/{id}/purge",
                    "GET /api/orders/{id}",
                    "POST /api/orders",
                    "GET /reports/summary",
                    "GET /reports/archive",
                    "GET /reports/broken",
                    "GET /catalogue/count",
                    "GET /catalogue/item/{id}",
                    "GET /catalogue/related/{id}",
                    "GET /catalogue/named/{name}",
                    "GET /catalogue/latest",
                    "GET /shelf/open",
                ),
                byIdentity.keys,
            )
            assertEquals(ApiOrdersResource::class.java.name, byIdentity.getValue("GET /api/orders/{id}").handlerClass)
            assertEquals(ApiOrdersResource::class.java.name, byIdentity.getValue("POST /api/orders").handlerClass)
            assertEquals(ReportsResource::class.java.name, byIdentity.getValue("GET /reports/summary").handlerClass)

            for (endpoint in endpoints) {
                assertEquals("jaxrs", endpoint.framework)
                assertEquals(EndpointDiscoverySource.REGISTRATION, endpoint.discoverySource)
                assertNotNull(endpoint.handlerClass, "handler class missing for ${endpoint.verbatimTemplate}")
                assertNotNull(endpoint.handlerMethod, "handler method missing for ${endpoint.verbatimTemplate}")
                assertNotNull(endpoint.handlerDescriptor, "handler descriptor missing for ${endpoint.verbatimTemplate}")
            }

            val deltasById = endpointRegistry.computeDeltas(maxPerBatch = 20).flatMap { it.deltas }.associateBy { it.endpointId }
            assertEquals(2L, deltasById.getValue(byIdentity.getValue("GET /orders/{id}").endpointId).hitsTotal)
            assertEquals(1L, deltasById.getValue(byIdentity.getValue("POST /orders").endpointId).hitsTotal)
            assertEquals(1L, deltasById.getValue(byIdentity.getValue("* /orders/sub").endpointId).hitsTotal)
            assertEquals(1L, deltasById.getValue(byIdentity.getValue("GET /sub/leaf").endpointId).hitsTotal)
            assertEquals(1L, deltasById.getValue(byIdentity.getValue("PURGE /orders/{id}/purge").endpointId).hitsTotal)
            assertTrue(byIdentity.getValue("GET /orders/{id}/invoice").endpointId !in deltasById)
            assertTrue(byIdentity.getValue("DELETE /orders/{id}").endpointId !in deltasById)
            assertEquals(1L, deltasById.getValue(byIdentity.getValue("GET /api/orders/{id}").endpointId).hitsTotal)
            assertEquals(1L, deltasById.getValue(byIdentity.getValue("POST /api/orders").endpointId).hitsTotal)
            assertEquals(1L, deltasById.getValue(byIdentity.getValue("GET /reports/summary").endpointId).hitsTotal)
            assertEquals(1L, deltasById.getValue(byIdentity.getValue("GET /reports/archive").endpointId).hitsTotal)
            assertEquals(
                1L,
                deltasById.getValue(byIdentity.getValue("GET /reports/broken").endpointId).hitsTotal,
                "a request whose method throws still reached it",
            )

            for (template in listOf("count", "item/{id}", "related/{id}", "named/{name}", "latest")) {
                assertEquals(1L, deltasById.getValue(byIdentity.getValue("GET /catalogue/$template").endpointId).hitsTotal, template)
            }

            assertTrue(endpointRegistry.disabledModules().isEmpty())

            val manifest = probeRegistry.manifest(ResourceAttributes("jaxrs-test", null, "instance-1", null, "run-1"))
            val getOrderProbe = manifest.probes.single { it.className.endsWith("OrdersResource") && it.methodName == "getOrder" }
            val methodDeltas =
                probeRegistry.computeDeltaBatch(ResourceAttributes("jaxrs-test", null, "instance-1", null, "run-1")).batch.deltas
            assertEquals(
                2L,
                methodDeltas.single { it.classId == getOrderProbe.classId && it.probeIndex == getOrderProbe.probeIndex }.hitsTotal,
            )

            JaxRsTestAgent.instrumentation.retransformClasses(OrdersResource::class.java)
            get(client, port, "/orders/42")

            assertEquals(endpoints.toSet(), endpointRegistry.endpoints().toSet(), "no endpoint declared again")
            val deltasAfter = endpointRegistry.computeDeltas(maxPerBatch = 20).flatMap { it.deltas }.associateBy { it.endpointId }
            assertEquals(3L, deltasAfter.getValue(byIdentity.getValue("GET /orders/{id}").endpointId).hitsTotal)
            assertTrue(endpointRegistry.disabledModules().isEmpty())
            val resource = ResourceAttributes("jaxrs-test", null, "instance-1", null, "run-1")
            assertEquals(manifest.probes, probeRegistry.manifest(resource).probes, "no probe registered again")
            assertEquals(
                3L,
                probeRegistry
                    .computeDeltaBatch(resource)
                    .batch.deltas
                    .single { it.classId == getOrderProbe.classId && it.probeIndex == getOrderProbe.probeIndex }
                    .hitsTotal,
            )
        } finally {
            server.stop(0)
            JaxRsTestAgent.uninstall()
        }
    }

    private fun get(
        client: HttpClient,
        port: Int,
        path: String,
    ) {
        val request = HttpRequest.newBuilder(URI.create("http://localhost:$port$path")).GET().build()
        client.send(request, HttpResponse.BodyHandlers.discarding())
    }

    private fun post(
        client: HttpClient,
        port: Int,
        path: String,
    ) {
        val request = HttpRequest.newBuilder(URI.create("http://localhost:$port$path")).POST(BodyPublishers.noBody()).build()
        client.send(request, HttpResponse.BodyHandlers.discarding())
    }

    private fun purge(
        client: HttpClient,
        port: Int,
        path: String,
    ) {
        val request = HttpRequest.newBuilder(URI.create("http://localhost:$port$path")).method("PURGE", BodyPublishers.noBody()).build()
        client.send(request, HttpResponse.BodyHandlers.discarding())
    }

    private fun status(
        client: HttpClient,
        port: Int,
        path: String,
    ): Int {
        val request = HttpRequest.newBuilder(URI.create("http://localhost:$port$path")).GET().build()
        return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
    }
}
