package com.example.jaxrs.fixture

import jakarta.ws.rs.GET
import jakarta.ws.rs.Path

abstract class BaseReports {
    @GET
    @Path("/summary")
    abstract fun summary(): String
}

interface ArchivedReports {
    @GET
    @Path("/archive")
    fun archive(): String = "archive"
}

@Path("/reports")
class ReportsResource :
    BaseReports(),
    ArchivedReports {
    override fun summary(): String = "summary"

    @GET
    @Path("/broken")
    fun broken(): String = throw IllegalStateException("broken")
}
