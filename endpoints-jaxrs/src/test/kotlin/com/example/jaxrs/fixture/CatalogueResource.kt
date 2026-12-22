package com.example.jaxrs.fixture

import jakarta.ws.rs.GET
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.QueryParam

interface CountsItems {
    @GET
    @Path("/count")
    fun count(): String
}

interface FindsItem<T> {
    @GET
    @Path("/item/{id}")
    fun item(
        @PathParam("id") id: T,
    ): String

    @GET
    @Path("/related/{id}")
    fun related(
        @PathParam("id") id: T,
        @QueryParam("tag") tags: List<String>,
    ): String
}

interface PagesItems<T> {
    @GET
    @Path("/page/{number}")
    fun page(
        @PathParam("number") number: T,
    ): String
}

abstract class GenericCatalogue<K : CharSequence, V : Any> : CountsItems {
    @GET
    @Path("/named/{name}")
    abstract fun named(
        @PathParam("name") name: K,
    ): V

    @GET
    @Path("/latest")
    abstract fun latest(): Any
}

abstract class TextCatalogue<N : CharSequence> : GenericCatalogue<N, String>()

@Path("/catalogue")
class CatalogueResource :
    TextCatalogue<String>(),
    FindsItem<String>,
    PagesItems<Long> {
    override fun count(): String = "1"

    override fun item(id: String): String = id

    override fun related(
        id: String,
        tags: List<String>,
    ): String = id

    override fun page(number: Long): String = "page $number"

    override fun named(name: String): String = name

    override fun latest(): String = "latest"
}
