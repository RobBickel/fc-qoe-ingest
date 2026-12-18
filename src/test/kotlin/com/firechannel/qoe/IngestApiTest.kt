package com.firechannel.qoe

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.json.jsonObject
import kotlin.io.path.readLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IngestApiTest {
    private suspend fun ApplicationTestBuilder.post(body: String) = client.post("/v1/events") { contentType(ContentType.Application.Json); setBody(body) }

    @Test fun `accepts contract-valid events, drops and counts invalid ones`() = testApplication {
        val store = testStore(); application { module(store) }
        val res = post(batch(ev("session_start", 1), ev("first_frame", 2, extra = arrayOf("startupMs" to 840)), ev("teleport", 3), """{"type":"heartbeat"}"""))
        assertEquals(HttpStatusCode.Accepted, res.status)
        assertEquals("""{"accepted":2,"rejected":2}""", res.bodyAsText())
        assertEquals(2, store.path.readLines().size)
    }

    @Test fun `heartbeat without position is rejected by the shared schema`() = testApplication {
        val store = testStore(); application { module(store) }
        assertEquals("""{"accepted":0,"rejected":1}""", post(batch(ev("heartbeat", 1, extra = arrayOf("engagement" to "active")))).bodyAsText())
    }

    @Test fun `400 for a non-array body or more than 500 events`() = testApplication {
        application { module(testStore()) }
        assertEquals(HttpStatusCode.BadRequest, post("""{"type":"x"}""").status)
        assertEquals(HttpStatusCode.BadRequest, post(batch(*Array(501) { ev("session_start", it.toLong()) })).status)
    }

    @Test fun `events survive a restart`() = testApplication {
        val store = testStore(); application { module(store) }
        post(batch(ev("session_start", 1)))
        assertEquals(1, EventStore(store.path).all().size)
    }

    @Test fun `metrics expose event counts and a TTFF histogram for Grafana`() = testApplication {
        application { module(testStore()) }
        post(batch(ev("first_frame", 2, extra = arrayOf("startupMs" to 840)), ev("first_frame", 3, sid = "sess-0002", platform = "firetv", extra = arrayOf("startupMs" to 1428))))
        val m = client.get("/metrics").bodyAsText()
        assertTrue("""fc_qoe_events_total{type="first_frame",platform="webos"} 1""" in m, m)
        assertTrue("""fc_qoe_ttff_ms_bucket{platform="firetv",le="1500"} 1""" in m, m)
        assertTrue("""fc_qoe_ttff_ms_bucket{platform="firetv",le="1000"} 0""" in m, m)
    }
}

class CreatorApiTest {
    @Test fun `creator analytics needs the title runtime`() = io.ktor.server.testing.testApplication {
        val store = testStore(); application { module(store) }
        kotlin.test.assertEquals(io.ktor.http.HttpStatusCode.BadRequest, client.get("/v1/creator/titles/sintel/analytics").status)
    }

    @Test fun `creator analytics returns totals only under the privacy threshold`() = io.ktor.server.testing.testApplication {
        val store = testStore(); application { module(store, minSessions = 10) }
        store.add(listOf(ev("session_start", 0), ev("first_frame", 500), ev("session_end", 30_500, extra = arrayOf("endReason" to "back", "positionSec" to 30.0))))
        val body = kotlinx.serialization.json.Json.parseToJsonElement(client.get("/v1/creator/titles/sintel/analytics?runtimeSec=888").bodyAsText()).jsonObject
        kotlin.test.assertEquals("true", body["insufficientData"].toString())
        kotlin.test.assertTrue(body["retention"] == null || body["retention"] is kotlinx.serialization.json.JsonNull)
    }
}
