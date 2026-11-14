package com.firechannel.qoe

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import kotlin.io.path.exists
import kotlin.io.path.forEachLine

/** The analysis view of a QoE event (fc-contracts/schemas/qoe-event.schema.json). */
@Serializable data class Event(
    val type: String, val sessionId: String, val titleId: String, val platform: String, val tsMs: Long,
    val startupMs: Long? = null, val positionSec: Double? = null, val engagement: String? = null, val endReason: String? = null,
)

/**
 * Append-only JSON Lines (complete record) + running Prometheus counters (cover every event ever ingested) + a bounded
 * in-memory window of the newest events for reports.
 *
 * Stand-in for Kafka + stream aggregation + a columnar store. The k6 smoke (2026-11-11) put 16.7 M events/min through
 * one instance: an unbounded window reached 6.5 GB, hence the cap. Migration trigger: reports that must cover more than
 * the window, or more than one ingest replica -> Kafka topic partitioned by sessionId, per-session aggregation in the
 * consumer, aggregates in a columnar store.
 */
class EventStore(val path: Path, private val maxInMemory: Int = 1_000_000) {
    private val json = Json { ignoreUnknownKeys = true }
    private val window = ArrayDeque<Event>()
    private val counts = sortedMapOf<Pair<String, String>, Long>(compareBy({ it.first }, { it.second }))
    private val ttff = sortedMapOf<String, LongArray>()   // per platform: one count per bucket + count + sum

    init { if (path.exists()) path.forEachLine { if (it.isNotBlank()) index(json.decodeFromString(Event.serializer(), it)) } }

    private fun index(e: Event) {
        counts.merge(e.type to e.platform, 1L, Long::plus)
        if (e.type == "first_frame" && e.startupMs != null) {
            val h = ttff.getOrPut(e.platform) { LongArray(TTFF_BUCKETS.size + 2) }
            TTFF_BUCKETS.forEachIndexed { i, le -> if (e.startupMs <= le) h[i]++ }
            h[TTFF_BUCKETS.size]++; h[TTFF_BUCKETS.size + 1] += e.startupMs
        }
        window.addLast(e)
        while (window.size > maxInMemory) window.removeFirst()
    }

    @Synchronized fun add(raw: List<String>) {
        if (raw.isEmpty()) return
        Files.writeString(path, raw.joinToString("\n", postfix = "\n"), CREATE, APPEND)
        raw.forEach { index(json.decodeFromString(Event.serializer(), it)) }
    }

    @Synchronized fun all(): List<Event> = window.toList()

    /** Prometheus text exposition, O(series) regardless of history. */
    @Synchronized fun metrics(): String = buildString {
        appendLine("# HELP fc_qoe_events_total QoE events ingested, by type and platform.")
        appendLine("# TYPE fc_qoe_events_total counter")
        counts.forEach { (k, n) -> appendLine("""fc_qoe_events_total{type="${k.first}",platform="${k.second}"} $n""") }
        appendLine("# HELP fc_qoe_ttff_ms Time to first frame.")
        appendLine("# TYPE fc_qoe_ttff_ms histogram")
        ttff.forEach { (platform, h) ->
            TTFF_BUCKETS.forEachIndexed { i, le -> appendLine("""fc_qoe_ttff_ms_bucket{platform="$platform",le="$le"} ${h[i]}""") }
            appendLine("""fc_qoe_ttff_ms_bucket{platform="$platform",le="+Inf"} ${h[TTFF_BUCKETS.size]}""")
            appendLine("""fc_qoe_ttff_ms_sum{platform="$platform"} ${h[TTFF_BUCKETS.size + 1]}""")
            appendLine("""fc_qoe_ttff_ms_count{platform="$platform"} ${h[TTFF_BUCKETS.size]}""")
        }
    }

    companion object { val TTFF_BUCKETS = listOf(250L, 500, 1000, 1500, 2000, 3000, 5000) }
}
