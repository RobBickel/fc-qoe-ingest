package com.firechannel.qoe

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Per-title rollups for the catalog's metrics read model (architecture §6.1a): views in a window, the rest as rates. */
class TitleMetricsTest {
    private val day = 86_400_000L
    private val now = 100 * day
    private val events = mutableListOf<Event>()
    private fun add(vararg json: String) { json.forEach { events += Json.decodeFromString(Event.serializer(), it) } }
    private fun watch(sid: String, title: String, start: Long, to: Double, end: String = "back", stall: Boolean = false) {
        add(ev("session_start", start, sid = sid, title = title), ev("first_frame", start + 500, sid = sid, title = title))
        var p = 10.0
        while (p < to) { add(ev("heartbeat", start + 500 + (p * 1000).toLong(), sid = sid, title = title, extra = arrayOf("positionSec" to p, "engagement" to "active"))); p += 10 }
        if (stall) add(ev("rebuffer_start", start + 500 + (to * 1000).toLong() - 2000, sid = sid, title = title))
        add(ev("session_end", start + 500 + (to * 1000).toLong(), sid = sid, title = title, extra = arrayOf("endReason" to end, "positionSec" to to)))
    }

    @Test fun `views count sessions that started in the window, not all time`() {
        repeat(3) { watch("old-$it", "a", now - 40 * day, 60.0) }
        repeat(2) { watch("new-$it", "a", now - 5 * day, 60.0) }
        val m = TitleMetrics.rollup(events, nowMs = now, days = 30, minSessions = 1).single()
        assertEquals("a", m.titleId)
        assertEquals(2, m.views)
    }

    @Test fun `rates - hook at 30 s, completion, average watched seconds, playback-problem exits`() {
        repeat(2) { watch("full-$it", "a", now - day, 120.0, "completed") }
        watch("short", "a", now - day, 20.0)
        watch("stall", "a", now - day, 50.0, stall = true)
        val m = TitleMetrics.rollup(events, nowMs = now, days = 30, minSessions = 1).single()
        assertEquals(4, m.sessions)
        assertEquals(0.75, m.hook)
        assertEquals(0.5, m.completion)
        assertEquals(77.5, m.avgWatchedSec)
        assertEquals(0.25, m.problemRate)
    }

    @Test fun `below the privacy threshold only the view count is given`() {
        repeat(3) { watch("s-$it", "a", now - day, 60.0) }
        val m = TitleMetrics.rollup(events, nowMs = now, days = 30, minSessions = 10).single()
        assertEquals(3, m.views)
        assertNull(m.hook); assertNull(m.completion); assertNull(m.avgWatchedSec); assertNull(m.problemRate)
    }

    @Test fun `one row per title, most viewed first`() {
        watch("a1", "a", now - day, 30.0)
        repeat(2) { watch("b-$it", "b", now - day, 30.0) }
        assertEquals(listOf("b", "a"), TitleMetrics.rollup(events, nowMs = now, days = 30, minSessions = 1).map { it.titleId })
    }
}
