package com.firechannel.qoe

import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SpecVersion
import com.fasterxml.jackson.databind.ObjectMapper
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.cors.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable

@Serializable data class IngestResult(val accepted: Int, val rejected: Int)

private val schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
    .getSchema(Event::class.java.getResourceAsStream("/qoe-event.schema.json"))
private val mapper = ObjectMapper()
const val MAX_BATCH = 500

fun Application.module(store: EventStore, corsOrigins: List<String> = emptyList()) {
    install(ContentNegotiation) { json() }
    if (corsOrigins.isNotEmpty()) install(CORS) {
        corsOrigins.forEach { o -> val u = java.net.URI(o); allowHost(u.authority, schemes = listOf(u.scheme)) }
        allowMethod(HttpMethod.Post); allowHeader(HttpHeaders.ContentType)
    }
    routing {
        get("/health") { call.respondText("""{"status":"ok"}""", ContentType.Application.Json) }

        post("/v1/events") {
            val node = runCatching { mapper.readTree(call.receiveText()) }.getOrNull()
            if (node == null || !node.isArray || node.size() > MAX_BATCH)
                return@post call.respondText("""{"error":"body must be a JSON array of at most $MAX_BATCH events"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
            val (valid, invalid) = node.partition { schema.validate(it).isEmpty() }
            store.add(valid.map { mapper.writeValueAsString(it) })
            call.respond(HttpStatusCode.Accepted, IngestResult(valid.size, invalid.size))
        }

        get("/v1/reports/titles/{titleId}/dropoff") {
            val bucket = call.request.queryParameters["bucketSec"]?.toIntOrNull()?.coerceAtLeast(1) ?: 10
            call.respond(Analytics.dropoff(store.all(), call.parameters["titleId"]!!, bucket))
        }
        get("/v1/reports/qoe") { call.respond(Analytics.qoeByPlatform(store.all())) }
        get("/metrics") { call.respondText(store.metrics(), ContentType.parse("text/plain; version=0.0.4")) }
    }
}
