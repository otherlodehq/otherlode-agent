package com.example.otelbridge

import jakarta.ws.rs.GET
import jakarta.ws.rs.Path

class CleanupJob : Runnable {
    override fun run() = Unit
}

@Path("jobs")
class JobsResource : Runnable {
    @GET
    fun jobs(): String = "jobs"

    override fun run() = Unit
}
