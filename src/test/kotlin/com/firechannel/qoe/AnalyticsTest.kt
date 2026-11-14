package com.firechannel.qoe

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class AnalyticsTest {
    private fun events(vararg json: String) = json.map { Json.decodeFromString(Event.serializer(), it) }
    private fun hb(ts: Long, pos: Double, sid: String = "sess-0001") = ev("heartbeat", ts, sid = sid, extra = arrayOf("positionSec" to pos, "engagement" to "active"))

    @Test fun `continuous viewing is one watched interval`() {
        val e = events(ev("first_frame", 0), hb(30_000, 30.0), hb(60_000, 60.0), ev("session_end", 75_000, extra = arrayOf("endReason" to "back", "positionSec" to 75.0)))
        assertEquals(listOf(0.0 to 75.0), Analytics.watchedIntervals(e))
    }

    @Test fun `a seek splits the intervals and the skipped part is not watched`() {
        val e = events(ev("first_frame", 0), hb(30_000, 30.0), ev("seek_start", 31_000, extra = arrayOf("positionSec" to 31.0)),
            ev("seek_end", 32_000, extra = arrayOf("positionSec" to 150.0)), hb(62_000, 180.0), ev("session_end", 82_000, extra = arrayOf("endReason" to "back", "positionSec" to 200.0)))
        assertEquals(listOf(0.0 to 31.0, 150.0 to 200.0), Analytics.watchedIntervals(e))
    }

    @Test fun `rewatching merges overlapping intervals`() {
        val e = events(ev("first_frame", 0), hb(60_000, 60.0), ev("seek_start", 60_500, extra = arrayOf("positionSec" to 60.0)),
            ev("seek_end", 61_000, extra = arrayOf("positionSec" to 20.0)), hb(91_000, 50.0), hb(131_000, 90.0))
        assertEquals(listOf(0.0 to 90.0), Analytics.watchedIntervals(e))
    }

    @Test fun `a position jump without a seek event is not credited as watched`() {
        val e = events(ev("first_frame", 0), hb(30_000, 30.0), hb(60_000, 600.0), hb(90_000, 630.0))
        assertEquals(listOf(0.0 to 30.0, 600.0 to 630.0), Analytics.watchedIntervals(e))
    }

    @Test fun `drop-off is the share of sessions still watching at each point`() {
        val e = events(ev("first_frame", 0, sid = "sess-A"), hb(100_000, 100.0, "sess-A"), ev("first_frame", 0, sid = "sess-B"), hb(40_000, 40.0, "sess-B"))
        val curve = Analytics.dropoff(e, "sintel", bucketSec = 20)
        assertEquals(2, curve.sessions)
        assertEquals(listOf(0 to 1.0, 20 to 1.0, 40 to 0.5, 60 to 0.5, 80 to 0.5), curve.points.map { it.atSec to it.share })
    }

    @Test fun `QoE by platform - TTFF percentiles, exits before start, rebuffer ratio`() {
        val e = events(
            ev("session_start", 0, sid = "s-00000001"), ev("first_frame", 800, sid = "s-00000001", extra = arrayOf("startupMs" to 800)),
            ev("rebuffer_start", 10_800, sid = "s-00000001"), ev("rebuffer_end", 11_800, sid = "s-00000001"),
            ev("session_end", 20_800, sid = "s-00000001", extra = arrayOf("endReason" to "back")),
            ev("session_start", 0, sid = "s-00000002"), ev("first_frame", 1_200, sid = "s-00000002", extra = arrayOf("startupMs" to 1200)),
            ev("session_end", 21_200, sid = "s-00000002", extra = arrayOf("endReason" to "back")),
            ev("session_start", 0, sid = "s-00000003"), ev("exit_before_start", 3_000, sid = "s-00000003"), ev("session_end", 3_000, sid = "s-00000003", extra = arrayOf("endReason" to "back")),
        )
        val webos = Analytics.qoeByPlatform(e).single()
        assertEquals(3, webos.sessions)
        assertEquals(800.0, webos.ttffP50Ms); assertEquals(1_200.0, webos.ttffP95Ms)
        assertEquals(1.0 / 3, webos.exitBeforeStartRate!!, 1e-9)
        assertEquals(1_000.0 / 40_000, webos.rebufferRatio!!, 1e-9)   // 1 s stalled over 40 s of post-first-frame session time
    }
}
