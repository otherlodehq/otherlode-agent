package com.example.jaxrs.fixture

import javax.ws.rs.GET
import javax.ws.rs.Path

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
