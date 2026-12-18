package com.firechannel.qoe

import io.ktor.server.engine.*
import io.ktor.server.netty.*
import java.nio.file.Path

fun main() {
    val env = System.getenv()
    val dev = env["QOE_ENV"] == "dev"
    val origins = (env["QOE_CORS_ORIGINS"] ?: if (dev) "http://localhost:5173,http://localhost:4173" else "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val store = EventStore(Path.of(env["QOE_EVENTS_FILE"] ?: "qoe.events.jsonl"), env["QOE_MAX_EVENTS_IN_MEMORY"]?.toInt() ?: 1_000_000)
    embeddedServer(Netty, port = env["PORT"]?.toInt() ?: 8092) { module(store, origins, env["QOE_MIN_SESSIONS"]?.toInt() ?: 10) }.start(wait = true)
}
