package com.firechannel.qoe

import kotlinx.serialization.Serializable
import kotlin.math.ceil

@Serializable data class DropoffPoint(val atSec: Int, val share: Double)
@Serializable data class Dropoff(val titleId: String, val sessions: Int, val points: List<DropoffPoint>)
@Serializable data class PlatformQoe(
    val platform: String, val sessions: Int, val ttffP50Ms: Double?, val ttffP95Ms: Double?,
    val exitBeforeStartRate: Double?, val rebufferRatio: Double?,
)

/**
 * Content-ROI and QoE aggregates (docs/architecture.md §2). Never used for recommendations.
 * Definitions match §2.3: rebuffer ratio = stall time / post-first-frame session time (seek and pause buffering are
 * already excluded by the clients' shared state machine).
 */
object Analytics {
    private val POSITIONED = setOf("heartbeat", "pause", "resume", "seek_start", "session_end")

    /**
     * Watched intervals for ONE session, merged. Playback between two position samples counts only if the playhead moved
     * forward no faster than the wall clock allows (1.5x + 2 s slack); a jump without a seek event is not credited.
     */
    fun watchedIntervals(sessionEvents: List<Event>): List<Pair<Double, Double>> = merge(rawIntervals(sessionEvents))

    /** The same playback spans before merging: a rewatched span appears once per viewing (creator replays, §7.3). */
    fun rawIntervals(sessionEvents: List<Event>): List<Pair<Double, Double>> {
        val raw = mutableListOf<Pair<Double, Double>>()
        var cursor: Double? = null
        var cursorTs = 0L
        for (e in sessionEvents.sortedBy { it.tsMs }) {
            when {
                e.type == "first_frame" -> { cursor = 0.0; cursorTs = e.tsMs }
                e.type == "seek_end" && e.positionSec != null -> { cursor = e.positionSec; cursorTs = e.tsMs }
                e.type in POSITIONED && e.positionSec != null -> {
                    val c = cursor
                    val p = e.positionSec
                    val wallSec = (e.tsMs - cursorTs) / 1000.0
                    if (c != null && p > c && p - c <= wallSec * 1.5 + 2) raw += c to p
                    cursor = p; cursorTs = e.tsMs
                }
            }
        }
        return raw
    }

    fun merge(raw: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        val merged = mutableListOf<Pair<Double, Double>>()
        for (iv in raw.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && iv.first <= last.second) merged[merged.size - 1] = last.first to maxOf(last.second, iv.second) else merged += iv
        }
        return merged
    }

    /** Survival curve: share of the title's sessions whose watched intervals cover each bucket start. */
    fun dropoff(events: List<Event>, titleId: String, bucketSec: Int = 10): Dropoff {
        val sessions = events.filter { it.titleId == titleId }.groupBy { it.sessionId }
            .mapValues { (_, ev) -> watchedIntervals(ev) }.filterValues { it.isNotEmpty() }
        if (sessions.isEmpty()) return Dropoff(titleId, 0, emptyList())
        val end = sessions.values.maxOf { ivs -> ivs.maxOf { it.second } }
        val points = generateSequence(0) { it + bucketSec }.takeWhile { it < end }.map { t ->
            DropoffPoint(t, sessions.values.count { ivs -> ivs.any { it.first <= t && t < it.second } }.toDouble() / sessions.size)
        }.toList()
        return Dropoff(titleId, sessions.size, points)
    }

    private fun percentile(sorted: List<Long>, p: Double) = sorted.getOrNull(ceil(p * sorted.size).toInt() - 1)?.toDouble()

    fun qoeByPlatform(events: List<Event>): List<PlatformQoe> = events.groupBy { it.platform }.map { (platform, ev) ->
        val sessions = ev.groupBy { it.sessionId }
        val ttff = ev.mapNotNull { if (it.type == "first_frame") it.startupMs else null }.sorted()
        val started = sessions.values.count { s -> s.any { it.type == "session_start" } }
        val ebvs = sessions.values.count { s -> s.any { it.type == "exit_before_start" } }
        var stallMs = 0L; var watchMs = 0L
        for (s in sessions.values) {
            val ff = s.firstOrNull { it.type == "first_frame" } ?: continue
            val endTs = s.lastOrNull { it.type == "session_end" }?.tsMs ?: s.maxOf { it.tsMs }
            watchMs += endTs - ff.tsMs
            var open: Long? = null
            for (e in s.sortedBy { it.tsMs }) when (e.type) {
                "rebuffer_start" -> open = e.tsMs
                "rebuffer_end" -> { open?.let { stallMs += e.tsMs - it }; open = null }
            }
        }
        PlatformQoe(platform, sessions.size, percentile(ttff, 0.5), percentile(ttff, 0.95),
            if (started > 0) ebvs.toDouble() / started else null, if (watchMs > 0) stallMs.toDouble() / watchMs else null)
    }.sortedBy { it.platform }
}
