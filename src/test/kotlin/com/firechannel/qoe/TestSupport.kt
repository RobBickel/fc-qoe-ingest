package com.firechannel.qoe

import java.nio.file.Files

fun ev(type: String, ts: Long, sid: String = "sess-0001", title: String = "sintel", platform: String = "webos", vararg extra: Pair<String, Any>): String {
    val fields = mutableListOf("\"type\":\"$type\"", "\"sessionId\":\"$sid\"", "\"titleId\":\"$title\"", "\"platform\":\"$platform\"", "\"tsMs\":$ts")
    for ((k, v) in extra) fields += "\"$k\":" + (if (v is String) "\"$v\"" else v.toString())
    return "{" + fields.joinToString(",") + "}"
}
fun batch(vararg events: String) = "[" + events.joinToString(",") + "]"
fun testStore() = EventStore(Files.createTempFile("qoe", ".events.jsonl"))
