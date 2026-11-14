package com.firechannel.qoe

import java.nio.file.Files
import kotlin.io.path.readLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Found under k6 smoke: an unbounded in-memory index reached 6.5 GB in one minute. */
class EventStoreTest {
    @Test fun `memory holds a bounded window of the newest events, the file keeps everything`() {
        val store = EventStore(Files.createTempFile("q", ".jsonl"), maxInMemory = 100)
        store.add((1..150).map { ev("session_start", it.toLong(), sid = "sess-%04d".format(it)) })
        assertEquals(100, store.all().size)
        assertEquals(51L, store.all().first().tsMs)
        assertEquals(150, store.path.readLines().size)
    }

    @Test fun `metrics count every event ever ingested, not just the window`() {
        val store = EventStore(Files.createTempFile("q", ".jsonl"), maxInMemory = 10)
        store.add((1..50).map { ev("first_frame", it.toLong(), sid = "sess-%04d".format(it), extra = arrayOf("startupMs" to 900)) })
        val m = store.metrics()
        assertTrue("""fc_qoe_events_total{type="first_frame",platform="webos"} 50""" in m, m)
        assertTrue("""fc_qoe_ttff_ms_count{platform="webos"} 50""" in m, m)
    }

    @Test fun `a restart rebuilds counters from the full file and the window from its tail`() {
        val path = Files.createTempFile("q", ".jsonl")
        EventStore(path, maxInMemory = 10).add((1..30).map { ev("session_start", it.toLong(), sid = "sess-%04d".format(it)) })
        val reloaded = EventStore(path, maxInMemory = 10)
        assertEquals(10, reloaded.all().size)
        assertTrue("""fc_qoe_events_total{type="session_start",platform="webos"} 30""" in reloaded.metrics())
    }
}
