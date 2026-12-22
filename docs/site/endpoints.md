---
title: Endpoints
description: Which web frameworks the agent counts HTTP endpoints for, when a request counts, how an endpoint is named, and why one can be missing or read as never called.
order: 40
---

The agent lists the HTTP endpoints your service registers and counts the requests that each one receives, so you can see which routes nobody calls. There is nothing to set up. Endpoints are tracked by default, wherever your handlers live, because `includePackages` doesn't apply to them.

Before you delete an endpoint that reads as never called, check two things: that its framework is one the agent [supports](#supported-frameworks), and that the framework's section below doesn't list the kind of request it gets as one that isn't counted.

## Supported frameworks

Each framework has a module, which does nothing if the framework isn't there. The module's name is what you see in the logs, in Otherlode, and in [`disabledEndpointModules`](configuration#disabledendpointmodules).

| Framework | Module | Tested against |
|---|---|---|
| [Spring MVC](#spring-mvc) 5.3 to 7 | `spring-webmvc` | Spring Framework 5.3.39, 6.2.19, 7.0.9 |
| [Spring WebFlux](#spring-webflux) 5.3 to 7 | `spring-webflux` | Spring Framework 5.3.39, 6.2.19, 7.0.9 |
| [Ktor](#ktor) 2 | `ktor-2` | 2.3.13 |
| Ktor 3 | `ktor-3` | 3.0.3, 3.5.2 |
| [Javalin](#javalin) 6.1 and later 6.x | `javalin-6` | 6.1.0, 6.7.0 |
| Javalin 7 | `javalin-7` | 7.0.0, 7.2.3 |
| [Micronaut](#micronaut) 4 and 5 | `micronaut` | 4.0.0, 4.10.32, 5.2.16 |
| Micronaut 3 | `micronaut-3` | 3.0.0 and 3.10.15 on Netty, micronaut-servlet 3.0.0 and 3.3.8 on Jetty, micronaut-aws 3.0.0 and 3.17.0 for Lambda |
| [Vert.x Web](#vertx-web) 4.5 to 5 | `vertx-web` | 4.5.0, 4.5.35, 5.0.12, 5.2.1 |
| [JAX-RS](#jax-rs), `javax` and `jakarta` | `jaxrs` | Jersey 2.48, 3.1.12, 4.0.3 |
| [Servlets](#servlet), `javax` and `jakarta`, on Servlet 4.0 and later | `servlet` | Tomcat 9.0.123, 10.1.61 and 11.0.27, Jetty 10.0.26 and 12.0.40 (`ee10`), Undertow 2.3.26, Spring Boot 3.5.16 with its embedded Tomcat |
| [The JDK's `HttpServer`](#jdk-httpserver) | `jdk-httpserver` | JDK 21 |
| Others, through [OpenTelemetry](#route-bridge-for-opentelemetry). Off by default | `otel` | `opentelemetry-instrumentation-api` and the OpenTelemetry Java agent, both 2.31.1 |

Versions between two tested ones are expected to work. If your framework isn't here, see [frameworks with no module](#frameworks-with-no-module).

## When a request counts

A request counts once the framework has matched it to a route, normally just before your handler runs. So a request whose handler throws still counts.

A request counts nothing when no route matches it, or when something in front of the framework answers it first, such as a servlet filter that rejects a login.

The frameworks differ in the details, above all in what they do with `HEAD` requests, CORS preflights and filters. Each section below says what is particular to one.

## How an endpoint is named

An endpoint is a verb and a route template, such as `GET /orders/{id}`. Nothing else is part of its identity, which has some effects you may notice:

- **Routes that differ in anything else are one endpoint.** Two routes with the same verb and template that differ by a header, a query parameter, a content type, a host, an API version or a port share one count. So do the same route on two servers in one JVM, and the same route in two frameworks, which keeps the name of the framework that registered it first.
- **A route with several paths or verbs is several endpoints.** `@RequestMapping(path = ["/a", "/b"], method = [GET, POST])` is four.
- **A route that takes any verb has the verb `*`**, which Otherlode shows as `ANY`.
- **The context path is left out.** With `server.servlet.context-path=/shop`, Spring Boot's endpoint is still `/orders`. The same goes for `spring.webflux.base-path`, JAX-RS's `@ApplicationPath`, Javalin's context path and a web application's context path in a servlet container. [Micronaut](#micronaut) and the [JDK's `HttpServer`](#jdk-httpserver) differ.

Frameworks spell the same path in different ways, so the agent rewrites each into one form:

| Rule | Framework's spelling | Template |
|---|---|---|
| One slash at the start, none at the end, none doubled | `orders/`, `//orders//1` | `/orders`, `/orders/1` |
| An empty path is the root | | `/` |
| A parameter keeps its name and loses its pattern | `/orders/{id: \d+}`, `/users/:id`, `/users/:id::integer` | `/orders/{id}`, `/users/{id}` |
| An optional parameter is marked with `?` | `/books/{id:?}`, `/books{/id}`, `/books/{id?}` | `/books/{id?}` |
| A segment that matches anything becomes `*` | `/files/**`, `/files/{*path}`, `/files/{path...}`, `/files/{+path}`, `/files/<path>` | `/files/*` |
| Everything else stays, including case | `/Orders`, `/files/*.txt` | `/Orders`, `/files/*.txt` |

The framework's own spelling is kept beside the template, for display. The testkit calls it `verbatimTemplate`.

Two kinds of route can't be written as a path template and keep their pattern exactly as you wrote it: a route matched by a regular expression, and some [servlet mappings](#servlet) such as `*.do`. They never merge with a path endpoint, even one that reads the same.

## Declared and discovered

An endpoint is **declared** when your framework registers it, before any request arrives. A declared endpoint with no requests is never called.

An endpoint is **discovered** when a request matches a route that the agent hadn't seen registered. It has been called by definition, so it can never read as never called. If the framework registers the route later, the endpoint becomes declared.

Your framework's own endpoints are declared too, such as Spring's static resources and Actuator's operations.

A module discovers at most 8,192 endpoints. Requests for any more aren't recorded, though the endpoints it already has keep counting, and so do declared ones, which have no limit. The agent logs once:

```text
otherlode: endpoint module <name> found 8192 endpoints at dispatch, its limit; it records no new ones, and the endpoints it holds keep counting
```

A similar line, `otherlode: endpoint module <name> bound 8192 request keys at dispatch, its limit; a request with a new key still counts, and the agent resolves its endpoint again each time`, needs no action. Every request still counts.

## Spring MVC

The agent declares annotated controllers, URL-mapped handlers such as static resources, functional routes, and mappings that code adds with `registerMapping`, which is how Actuator adds its own.

Each request counts once, on the pattern and verb that Spring chose, even if it completes asynchronously or if Spring Security or OpenTelemetry looks the route up as well. A forward, an include, an error page or an asynchronous dispatch to another route counts at the route it reaches. These requests count nothing:

- A CORS preflight, which is an `OPTIONS` request with both `Origin` and `Access-Control-Request-Method`. Any other `OPTIONS` request counts if a route maps it.
- For URL-mapped handlers, a CORS request that Spring refuses, and on Spring 5.3 and 6 a `304 Not Modified` that Spring answers from the handler's last-modified time.

A URL-mapped handler always has the verb `*`. When Spring falls back to a root or `/*` handler, the request counts on `/` or `/*`.

### Functional routes

The agent reads your `RouterFunction` beans when Spring starts. It takes the verb and path from `method(...)`, `path(...)`, `and`, `or` and nested routes. A nested route has the path Spring builds for it, so `GET("/x")` nested under `/v/*` is `/v/x`. It ignores every other predicate, and negated ones, so routes that differ only by those are one endpoint.

A route whose path the agent can't work out isn't declared, so it can't read as never called. It is counted when a request arrives if a path predicate matched on the way to it, and not at all if there is none. The agent logs once, naming `spring-webmvc` or `spring-webflux`:

```text
otherlode: a spring-webmvc functional route had no path predicate this walk could resolve; it is counted only if a path predicate matched on the way to it
```

`resources(...)` routes are declared for `GET`, `HEAD` and `OPTIONS`, or for the paths and verbs of the predicate you give. A request counts only when the resource exists. Two forms aren't declared, and the agent logs one of these lines once:

```text
otherlode: a spring-webmvc resources route had a lookup function this walk could not read; it is not declared, and is counted only when it delegates to Spring's own path lookup
otherlode: a spring-webmvc resources route's predicate had no path this walk could resolve; it is not declared or counted
```

## Spring WebFlux

Annotated controllers, URL-mapped handlers and [functional routes](#functional-routes) work as in Spring MVC. A CORS preflight counts nothing. A WebSocket handler that you map by URL is declared too, and counts when a request upgrades to it.

A router that you serve through `RouterFunctions.toHttpHandler` or `toWebHandler`, without Spring's `DispatcherHandler`, isn't declared. Only requests to its `resources(pattern, location)` routes are counted. The agent reports the [marker](#frameworks-with-no-module) `webflux-router-without-dispatcher`, so you can tell.

## Ktor

Every route with a handler is declared when Ktor builds its routing tree. A request counts on the one route that Ktor chose. The template and verb come from the route and everything it is nested in. Conditions on headers, content type, query parameters or host aren't part of either.

## Javalin

The agent declares every HTTP route, including those from `ApiBuilder`, `CrudHandler` and plugins. `before` and `after` handlers and `ws` routes aren't endpoints.

A request counts when it reaches the route's handler, which is after the before-handlers. So these count nothing:

- A request that a before-handler ends, by throwing, redirecting or calling `skipRemainingHandlers()`.
- A `HEAD` request that Javalin answers from a `GET` route. A route you add with `head()` is an endpoint of its own.
- A CORS preflight, unless the path has an `OPTIONS` route, such as the ones that `HttpAllowedMethodsPlugin` adds. It then counts as `OPTIONS`.

Javalin 6.0.0 and 6.0.1 aren't supported. The module [switches itself off](#modules-that-switch-themselves-off) there with the kind `LINKAGE_ERROR`. For Javalin 5, see [what is not covered](#what-is-not-covered).

## Micronaut

The agent declares your controllers' routes, those that a `RouteBuilder` adds, and Micronaut's own, such as its management endpoints. `@Error` and status routes, filters and WebSocket routes aren't endpoints.

A request counts once Micronaut has matched it. A filter that rejects it after that, as Micronaut Security does, doesn't undo the count. These count nothing:

- A CORS preflight that Micronaut's CORS filter answers, and an `OPTIONS` request that the server answers itself.
- A request that fails to match because of its content type or `Accept` header (415 or 406), or because several routes match equally well.
- On Micronaut 4 and 5, a request that a pre-matching filter answers.

A `HEAD` request that is served by a `@Get` method counts on the `GET` endpoint. A `HEAD` route of your own is a separate endpoint.

`micronaut.server.context-path` is part of the template for controllers, so with `/shop` set, a controller at `/orders` is `/shop/orders`. It isn't added to a route from a `RouteBuilder`.

On Micronaut 3, a `@Get` on an interface's `default` method isn't declared, because Micronaut 3 doesn't serve it.

The agent can count Micronaut routes on Netty, on servlet containers and on Lambda. On a runtime where it can't, it declares nothing and reports the module as disabled with the kind `ROUTES_NOT_COUNTED`.

## Vert.x Web

Two things differ from the other frameworks.

**Routes are declared at the first request.** The agent reads a router, and everything mounted in it, when the router handed to the server gets its first request. An instance that never receives one declares nothing. Routes that you add later are declared at the next request, and a route that you remove stays in the list with the calls it had.

**A request counts on every route it passes through.** When a handler calls `next()`, the following route counts too, and so do the routes that a `reroute()` leads to. A route with no path, such as a body handler, is an endpoint `* /*` that every request reaches. Quarkus puts routes of its own in front of your REST resources, for the REST path and that path with `/*`, so each REST request counts on those as well.

A route counts nothing when it rejects a request for its verb, content type or `Accept` header, or when it runs as a failure handler after `fail()`.

A template starts with the paths that the router is mounted at. A router mounted in several places gives an endpoint for each, and a request counts on the one it came through. For a mount with a parameter, such as `/u/:id/*`, the template keeps the parameter: `/u/{id}/orders`. If a request could match both a literal mount and one with a parameter, it counts on the literal one.

A router with two mounts that both have parameters switches the module off, with the kind `ROUTE_WALK_FAILED`.

## JAX-RS

The agent reads the annotations when a resource class loads, so a resource class that never loads declares nothing. A request counts when your resource method is entered. A call from your own code counts too.

The template joins the class's `@Path` and the method's. The verb comes from `@GET` and the others, or from your own annotation that carries `@HttpMethod`. A method with `@Path` and no verb is a sub-resource locator, with the verb `*`. Calls to the sub-resource it returns count on the locator.

The tests run on Jersey. RESTEasy, Apache CXF and others are read by the same rules and aren't tested.

### What isn't declared

- A class with no `@Path` in effect.
- A method that a class inherits from a superclass and doesn't override.
- An override of an annotated method that isn't public.
- On Jersey, an override that Jersey doesn't match to the annotated method, so it doesn't serve it. Examples are Kotlin's `find(id: Long)` for `find(id: T)`, and an array or a list of a type parameter, such as `find(String[])` for `find(T[])`.

### Inherited annotations

A method with no JAX-RS annotation of its own takes those of the method it overrides, even where the override narrows the return type or fills in a type parameter. The agent looks at the superclass and everything above it first, then at interfaces. If two interfaces disagree, the first one counts and the agent logs a `WARNING`.

Some annotations on the override itself turn this off, as they do in the framework:

- **On Jersey**, a verb, `@Path`, `@Produces`, `@Consumes`, or a parameter annotation such as `@PathParam`.
- **On Quarkus REST**, a verb or `@Path`.
- **With any other runtime**, any JAX-RS annotation on the method.

A `@Path` on a superclass or interface of the class counts only where the agent finds Jersey or Quarkus REST beside it:

- **Jersey** takes it from a superclass, then from an interface.
- **Quarkus REST** takes it from a direct superclass that is abstract, or from an interface. The agent declares every direct subclass of an abstract `@Path` class, but Quarkus serves one only when it is the only subclass, and Quarkus 3.0 to 3.7 serve none. The endpoints that Quarkus doesn't serve read as never called.
- **With any other runtime**, the class declares nothing. The agent logs this for up to 16 classes:

```text
otherlode: jaxrs: class-level @Path on a supertype of <class> is ignored, so it declares no endpoints: classic RESTEasy and the JAX-RS specification do not inherit it
```

An interface's `@Path` doesn't count when it only inherits it from another interface.

## Servlet

This module counts plain servlets, the ones that no framework module covers. It needs a container with Servlet 4.0 or later.

**Servlets are declared at a web application's first request**, whichever servlet that reaches. An application that never receives one declares nothing. A mapping added after that is declared at the next flush, and requests to it before then aren't counted.

The verbs are the `do*` methods that your class overrides. A class that overrides `service`, or doesn't extend `HttpServlet`, has the verb `*`.

- A `HEAD` request counts on `GET` unless you override `doHead`.
- `doPatch` counts only on Servlet 6.1, which is Tomcat 11.
- A request with a verb that the servlet doesn't handle counts nothing.

The template is the servlet's mapping. The context path isn't part of it, so two web applications in one container with the same mapping share an endpoint. An extension mapping such as `*.do`, the default mapping `/`, and an exact mapping that the [naming rules](#how-an-endpoint-is-named) would change, such as `/orders/`, keep their pattern as written.

### Forwards, includes and other dispatches

A forward, an include, an error page and an asynchronous dispatch each count at the servlet they reach. A forwarded request therefore counts on two servlets, and one that is dispatched back to the same servlet counts there twice. An error page counts with the failed request's verb, or with `GET` on Tomcat 11.

A dispatch by name, through `getNamedDispatcher`, counts nothing. On Undertow, neither does an include of a servlet that is mapped by extension, as the default servlet or at the context root. A servlet reached only in these ways reads as never called.

### Servlets that are left out

- **The servlets that the frameworks above run behind**, even if you turn off the framework's module: Spring MVC, Jersey, RESTEasy, CXF, Micronaut, Ktor 2 and 3, and Javalin 6 and 7.
- **The container's own**: the default and JSP servlets of Tomcat and Jetty, Undertow's default servlet, and Quarkus's error servlet. A subclass that you write is counted.
- **A servlet with no `service` method that the agent can count**, such as one that Kotlin's `@Deprecated(level = HIDDEN)` hides from callers. The agent logs a `WARNING` for up to 16 of these, once a request reaches a servlet that it counts:

```text
otherlode: servlet: <class> has no service method the agent can count, so it declares no endpoint
```

Every other servlet is counted like one of yours, such as Vaadin's, JSF's `FacesServlet`, the H2 console, or another container's default servlet.

### When the servlet module switches off

The module [switches itself off](#modules-that-switch-themselves-off) in these cases:

| Cause | Kind |
|---|---|
| The container is older than Servlet 4.0, such as Tomcat 8.5 or Jetty 9.4, including Spring Boot 2.7 on Jetty 9.4 | `LINKAGE_ERROR` |
| A filter wraps the request in a way that hides which mapping matched | `ADVICE_FAILED` |
| A mapping doesn't start with `/` or `*.`, or a servlet's class file can't be read | `ROUTE_WALK_FAILED` |

## JDK HttpServer

Each `createContext` call declares an endpoint. A context takes any verb and matches by prefix, so `createContext("/static/")` is `* /static`, and every request below that path counts on it. `/api` and `/api/` are one endpoint.

The module depends on internal JDK classes. If a JDK changes a method it uses, the module switches itself off with the kind `HOOK_UNMATCHED`. If a JDK renames one of the classes, the agent can't tell, and reports no endpoints for the server.

## Route bridge for OpenTelemetry

If no module covers your framework but OpenTelemetry instruments it, set `otelBridgeEnabled=true`. The agent then counts the route that OpenTelemetry worked out for each request. It works with the OpenTelemetry Java agent, and with the `opentelemetry-instrumentation-api` library in your application. It depends on OpenTelemetry's internal classes, so the OpenTelemetry version is what matters.

Know two things before you turn it on:

- **It can't find unused endpoints.** It learns of an endpoint only when a request arrives, so nothing it reports is ever never called.
- **It can send values from request paths.** The route is whatever OpenTelemetry reports, which for some instrumentation is the real path. See [what the agent sends](data-sent#endpoint-routes).

A request counts when its span ends. A span with no route counts nothing.

The bridge leaves out a route that a module already declares, so running both normally counts each request once. A few routes still show up as two endpoints, one from each:

- A route to which OpenTelemetry adds a prefix that the bridge doesn't recognise, such as the base path that its Spring WebFlux library instrumentation adds.
- A Vert.x Web route at a path such as `/files/*`, which OpenTelemetry calls `/files`.
- A Vert.x Web route under a mount with a parameter, where each value becomes an endpoint.
- A Vert.x Web route with a colon inside a segment, such as `/:from-:to`.

If a module has switched itself off, the bridge doesn't step in for the endpoints that the module declared.

## The handler

Where it can, the agent names the class and method that serve each endpoint. Otherlode and the testkit use this to link the endpoint to the method's own count. An endpoint with no handler still counts requests.

| Framework | Handler |
|---|---|
| Spring controllers, JAX-RS, Micronaut | The method. One inherited from a base class or interface names that class or interface, except in JAX-RS, which names the resource class |
| Spring functional routes, Javalin, Vert.x Web, JDK `HttpServer` | The method that your lambda or method reference runs, or `handle` on your handler class. For a Javalin `CrudHandler`, its `getOne`, `getAll`, `create`, `update` or `delete` |
| Ktor | The handler block's class and `invokeSuspend` |
| Servlets | The `do*` method for the verb, or `service` |
| Spring URL-mapped handlers | The handler's class only |
| OpenTelemetry bridge | None |

There is also no handler for:

- a discovered endpoint, in most cases
- a route written in Spring's Kotlin DSL, `router { }` or `coRouter { }`
- a Spring bean whose type can't be resolved
- a Javalin `SseHandler` or `VueComponent`
- a Vert.x Web `respond(...)` route, one served by Vert.x Web's own handlers such as `StaticHandler`, or one registered through the RxJava or Mutiny APIs or wrapped by an OpenTelemetry Java agent that is attached after this one
- a reference to an abstract method, since which method runs depends on the object

On a Vert.x Web route with several handlers, the last one that isn't a body, authentication or similar handler of Vert.x's own is named. If two handlers register the same endpoint, the first one keeps it.

If the agent can't read lambdas on your JVM at all, it logs a `WARNING` that starts `otherlode: handler lambdas and method references will not be named on this JVM`. Counting isn't affected.

## Modules that switch themselves off

When a module meets a version of a framework that it doesn't understand, it switches itself off for the rest of the process instead of counting wrongly. Your application and the other modules carry on. The agent logs:

```text
otherlode: endpoint module <name> disabled itself: <reason>
```

**Treat that module's endpoints as unknown.** Those it had already declared stay in the list, but their counts have stopped, so a zero says nothing. Otherlode [doesn't claim them as never called](/docs/server/findings#never-called), and neither does the testkit's `neverCalled()`. If a module failed before it declared anything, neither of them claims any endpoint as never called, whatever its framework.

The agent reports the module with one of these kinds. The testkit's `disabledEndpointModules()` lists it too.

| Kind | Cause |
|---|---|
| `LINKAGE_ERROR` | A class or method that the module needs is missing or different in this version. The reason names it |
| `HOOK_UNMATCHED` | A method that the module instruments isn't there, or has changed |
| `TRANSFORM_FAILED` | A framework class couldn't be instrumented. Another agent or a debugger changing the class can cause this too, and so can a class loader that hides `dev.otherlode.bootstrap` |
| `ADVICE_FAILED` | The module failed while handling a request or a registration |
| `ROUTE_WALK_FAILED` | The module couldn't read the framework's routes |
| `ROUTES_NOT_COUNTED` | [Micronaut](#micronaut) runs on a runtime where the agent can't count requests |
| `CONFIGURED_OFF` | You turned it off, with `disabledEndpointModules` or `endpointsEnabled=false`. This isn't a fault, and logs no `WARNING` |
| `DISABLED_ENDPOINT_MODULE_KIND_UNSPECIFIED` | One of two things. The agent couldn't load or install the module, and the reason is `the agent could not load the module: <exception>` or `the endpoint modules failed to install: <exception>`. Or the application registered more endpoints than the agent could hold, 4,096 records, while it was still starting. The reason is then `endpoint replay buffer overflow: records were dropped before a resolver was installed`, and the agent also logs `otherlode: endpoint replay buffer is full (4096); dropping new endpoint records until a resolver is installed` |

The JAX-RS module instruments your own classes, so it is more forgiving. If one resource class can't be instrumented when it loads, the agent logs a `WARNING` that names it, and the module carries on with the others. That class's endpoints are missing from the list.

One case goes unnoticed. If a framework renames a class that a module looks for, the module never finds it, and the service looks as if it doesn't use the framework. [Troubleshooting](troubleshooting#an-endpoint-module-is-disabled) says what to do about each log line.

## Frameworks with no module

A service on a framework with no module reports no endpoints, which looks the same as a service that has none. So the agent watches for signs of some well-known frameworks and reports a marker when it sees one set up. Otherlode [shows the marker](/docs/server/inventory#framework-markers) with the service's endpoints.

A marker says that the framework is running. It doesn't say that nothing is counted, since a module may still cover some of its routes.

| Marker | What it means | Tested against |
|---|---|---|
| `grpc-server` | A grpc-java server started, in-process ones included. gRPC served by Armeria doesn't show | 1.30.2 to 1.85.0 |
| `armeria-server` | An Armeria server started | 1.0.0 to 1.42.0 |
| `undertow-routing-handler` | Undertow's `RoutingHandler` was set up. A server that uses another handler doesn't show. WildFly 42 always shows, because it uses one itself | 2.2.37, 2.3.26, 2.4.1 |
| `javalin-5` | Javalin 5's own server started. One deployed as a servlet doesn't show | 5.0.0, 5.3.2, 5.6.5 |
| `play-server` | A Play server started | 2.8.0 to 3.0.12, with Pekko HTTP, Akka HTTP and Netty |
| `helidon-webserver` | A Helidon 4 server started. Helidon 3 and earlier don't show. For Helidon MP, the JAX-RS module counts its resources | 4.0.0, 4.2.7, 4.5.5 |
| `struts2-dispatcher` | A Struts 2 filter or servlet started. Struts 2.3's deprecated `FilterDispatcher` doesn't show | 2.3.37 to 7.4.0 |
| `grails-url-mappings` | Grails set up its URL mappings in a web server. The Spring MVC module counts Grails' `@RequestMapping` controllers | 6.2.3, 7.0.0, 7.2.4, 8.0.0 |
| `webflux-router-without-dispatcher` | A [Spring WebFlux](#spring-webflux) router is served without `DispatcherHandler`. A test that binds `WebTestClient` to a router function shows too | Spring Framework 5.3.39, 6.2.19, 7.0.9 |

Using only a framework's client doesn't produce a marker. For some of these frameworks, the [route bridge](#route-bridge-for-opentelemetry) can count what is called.

## Settings

| Option | Default | Effect |
|---|---|---|
| `endpointsEnabled` | `true` | `false` turns off every module and the route bridge. Methods and branches are still counted. The agent logs `otherlode: endpointsEnabled=false, no framework's endpoints will be instrumented` |
| `disabledEndpointModules` | None | Turns off the [modules](#supported-frameworks) you name, separated by `;` |
| `otelBridgeEnabled` | `false` | `true` turns on the [route bridge](#route-bridge-for-opentelemetry). It needs `endpointsEnabled`. Without it the agent logs `otherlode: otelBridgeEnabled is true but endpointsEnabled is false, so the OpenTelemetry route bridge stays off` |

[Configuration](configuration#names) lists the system property and environment variable for each.

## What is not covered

- **Javalin 5 and Ktor 1.** Deployed as a servlet, the whole application is one `*` endpoint on the servlet's mapping. For Javalin 5, the [route bridge](#route-bridge-for-opentelemetry) can count its routes.
- **Vert.x Web 4.0 to 4.4.** The project's tests don't run those releases.
- **JSP pages.** They run inside the container's own servlet.
- **SOAP services on Apache CXF.** Its JAX-RS resources are counted.
- **Containers older than Servlet 4.0**, such as Tomcat 8.5 and Jetty 9.4, for plain servlets.
- **Routes that you document but don't register.** The agent doesn't read OpenAPI files or search your code for routes.
