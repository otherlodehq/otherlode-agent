package com.example.otelbridge

import jakarta.servlet.GenericServlet
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse

class ReportsServlet : GenericServlet() {
    override fun service(
        request: ServletRequest,
        response: ServletResponse,
    ) {
        response.writer.write("reports")
    }
}
