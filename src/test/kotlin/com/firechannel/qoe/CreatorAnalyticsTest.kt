package com.firechannel.qoe

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** docs/architecture.md §7.3–7.5: creator analytics v1, from events every client already sends. */
class CreatorAnalyticsTest {
    private val events = mutableListOf<Event>()
    private fun add(vararg json: String) { json.forEach { events += Json.decodeFromString(Event.serializer(), it) } }
    private fun pos(type: String, ts: Long, sid: String, p: Double, vararg extra: Pair<String, Any>) =
        ev(type, ts, sid = sid, extra = arrayOf("positionSec" to p, *extra))

    /** One viewer: first frame at t=0, heartbeats every 10 s of playback from 0 to `to`, then leaves. */
    private fun watch(sid: String, to: Double, endReason: String = "back") {
        add(ev("session_start", -500, sid = sid), ev("first_frame", 0, sid = sid))
        var p = 10.0
        while (p < to) { add(pos("heartbeat", (p * 1000).toLong(), sid, p, "engagement" to "active")); p += 10 }
        add(pos("session_end", (to * 1000).toLong(), sid, to, "endReason" to endReason))
    }

    private fun report(min: Int = 10) = CreatorAnalytics.report(events, "sintel", runtimeSec = 100, minSessions = min)

    @Test fun `retention, hook, average view duration and completion`() {
        repeat(5) { watch("full-$it", 100.0, "completed") }
        repeat(5) { watch("left-$it", 40.0) }
        val r = report()
        assertEquals(10, r.sessions)
        assertEquals(1, r.bucketSec)
        assertEquals(1.0, r.retention!![20])
        assertEquals(0.5, r.retention!![50])
        assertEquals(1.0, r.hook30); assertEquals(0.5, r.hook60)
        assertEquals(70.0, r.avgViewDurationSec)
        assertEquals(0.7, r.avgPercentViewed)
        assertEquals(0.5, r.completionRate)
    }

    @Test fun `drop-off moments are where viewers left, the credits excluded`() {
        repeat(6) { watch("a-$it", 40.0) }
        repeat(3) { watch("b-$it", 70.0) }
        repeat(1) { watch("c-$it", 98.0) }   // inside the last 5 %: credits, not a drop-off
        val m = report().dropoffMoments
        assertEquals(listOf(40 to 6, 70 to 3), m.map { it.atSec to it.exits })
        assertEquals(0.6, m[0].share)
    }

    @Test fun `a seek back shows up as replays over the rewatched span only`() {
        repeat(9) { watch("n-$it", 100.0, "completed") }
        add(ev("session_start", -500, sid = "r"), ev("first_frame", 0, sid = "r"),
            pos("heartbeat", 50_000, "r", 50.0, "engagement" to "active"),
            pos("seek_start", 50_500, "r", 50.0), pos("seek_end", 51_000, "r", 20.0),
            pos("heartbeat", 81_000, "r", 50.0, "engagement" to "active"), pos("session_end", 131_000, "r", 100.0, "endReason" to "completed"))
        val r = report()
        assertEquals(0.0, r.replays!![10])
        assertEquals(0.1, r.replays!![30])   // 1 extra view across 10 sessions
        assertEquals(0.0, r.replays!![60])
    }

    @Test fun `a seek forward shows up as skips over the jumped span`() {
        repeat(9) { watch("n-$it", 100.0, "completed") }
        add(ev("session_start", -500, sid = "s"), ev("first_frame", 0, sid = "s"), pos("heartbeat", 10_000, "s", 10.0, "engagement" to "active"),
            pos("seek_start", 10_500, "s", 10.0), pos("seek_end", 11_000, "s", 70.0), pos("session_end", 41_000, "s", 100.0, "endReason" to "completed"))
        val r = report()
        assertEquals(0.0, r.skips!![5])
        assertEquals(0.1, r.skips!![40])
        assertEquals(0.0, r.skips!![80])
        assertEquals(0.9, r.retention!![40])   // the skipping viewer isn't watching at 40 s
    }

    @Test fun `leaving within 10 s of a stall or error is a quality exit, not a content drop-off`() {
        repeat(9) { watch("n-$it", 100.0, "completed") }
        add(ev("session_start", -500, sid = "q"), ev("first_frame", 0, sid = "q"), pos("heartbeat", 30_000, "q", 30.0, "engagement" to "active"),
            ev("rebuffer_start", 35_000, sid = "q"), pos("session_end", 38_000, "q", 35.0, "endReason" to "back"))
        val r = report()
        assertEquals(1, r.exits.quality)
        assertEquals(0, r.exits.content)
        assertEquals(9, r.exits.completed)
        assertTrue(r.dropoffMoments.isEmpty())
    }

    @Test fun `pauses are counted where they happen`() {
        repeat(10) { watch("n-$it", 100.0, "completed") }
        add(pos("pause", 45_000, "n-0", 45.0), pos("resume", 50_000, "n-0", 45.0))
        assertEquals(1, report().pauses!![45])
    }

    @Test fun `under the privacy threshold only totals are returned, never per-second data`() {
        repeat(9) { watch("n-$it", 100.0, "completed") }
        val r = report()
        assertTrue(r.insufficientData)
        assertEquals(9, r.sessions)
        assertNull(r.retention); assertNull(r.replays); assertNull(r.skips); assertNull(r.pauses)
        assertTrue(r.dropoffMoments.isEmpty())
    }

    @Test fun `long titles use 5 s buckets`() {
        assertEquals(5, CreatorAnalytics.bucketFor(3600))
        assertEquals(1, CreatorAnalytics.bucketFor(600))
    }
}
