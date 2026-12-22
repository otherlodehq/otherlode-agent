package dev.otherlode.instrumentation.endpoints.otelbridge

import com.example.otelbridge.ReportsServlet
import kotlin.test.Test
import kotlin.test.assertEquals

class OwnServiceMethodTest {
    @Test
    fun `a servlet that declares its own service method is counted`() {
        TomcatApp("") { context ->
            context.servlet("reports", ReportsServlet(), "/reports")
        }.use { app ->
            assertEquals(200, app.get("/reports"))
        }

        val observed = observedEndpoints()

        assertEquals(1L, observed.singleOrNull { it.framework == "servlet" && it.template == "/reports" }?.hits, "$observed")
    }
}
