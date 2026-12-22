package com.example.jaxrs.fixture

import jakarta.ws.rs.GET
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam

abstract class GenericShelf<T : Any> {
    @GET
    @Path("/guarded/{id}")
    protected abstract fun guarded(
        @PathParam("id") id: T,
    ): String
}

interface ShelfOperations<T> {
    @GET
    @Path("/array")
    fun array(ids: Array<T>): String

    @GET
    @Path("/list")
    fun list(
        first: T,
        rest: List<T>,
    ): String

    @GET
    @Path("/annotated/{id}")
    fun annotated(
        @PathParam("id") id: T,
    ): String
}

@Path("/shelf")
class ShelfResource :
    GenericShelf<String>(),
    ShelfOperations<String> {
    @GET
    @Path("/open")
    fun open(): String = "open"

    public override fun guarded(id: String): String = id

    override fun array(ids: Array<String>): String = "array"

    override fun list(
        first: String,
        rest: List<String>,
    ): String = "list"

    override fun annotated(
        @PathParam("id") id: String,
    ): String = id
}
