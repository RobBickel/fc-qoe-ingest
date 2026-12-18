package com.firechannel.qoe

import kotlinx.serialization.Serializable

/** One title's rollup over a window (qoe-ingest.yaml GET /v1/metrics/titles). Rates are null below the privacy threshold. */
@Serializable data class TitleMetricRow(
    val titleId: String, val views: Int, val sessions: Int,
    val hook: Double? = null, val completion: Double? = null, val avgWatchedSec: Double? = null, val problemRate: Double? = null,
)

/**
 * Per-title rollups for the catalog's metrics read model (architecture §6.1a). Views are sessions that reached first frame
 * in the window; rates use the same sessions (at least 1 s watched). Runtime isn't known here, so "completed" means
 * endReason completed, and watched time is returned in seconds for the catalog to divide by the runtime it holds.
 */
object TitleMetrics {
    private fun round(x: Double) = Math.round(x * 10_000) / 10_000.0

    fun rollup(all: List<Event>, nowMs: Long, days: Int, minSessions: Int): List<TitleMetricRow> {
        val since = nowMs - days * 86_400_000L
        return all.groupBy { it.titleId }.mapNotNull { (titleId, ev) ->
            val sessions = ev.groupBy { it.sessionId }.values.map { s -> s.sortedBy { it.tsMs } }
                .filter { s -> s.any { it.type == "first_frame" && it.tsMs >= since } }
            if (sessions.isEmpty()) return@mapNotNull null
            val watched = sessions.map { s -> s to Analytics.watchedIntervals(s) }.filter { (_, iv) -> iv.sumOf { it.second - it.first } >= 1.0 }
            val k = watched.size
            if (k < minSessions || k == 0) return@mapNotNull TitleMetricRow(titleId, sessions.size, k)
            val completed = watched.count { (s, _) -> s.lastOrNull { it.type == "session_end" }?.endReason == "completed" }
            val quality = watched.count { (s, _) ->
                val end = s.lastOrNull { it.type == "session_end" }
                end != null && end.endReason != "completed" &&
                    s.any { (it.type == "rebuffer_start" || it.type == "error") && end.tsMs - it.tsMs in 0..CreatorAnalytics.QUALITY_WINDOW_MS }
            }
            TitleMetricRow(titleId, sessions.size, k,
                hook = round(watched.count { (_, iv) -> iv.any { it.first <= 30.0 && 30.0 < it.second } } / k.toDouble()),
                completion = round(completed / k.toDouble()),
                avgWatchedSec = round(watched.sumOf { (_, iv) -> iv.sumOf { it.second - it.first } } / k),
                problemRate = round(quality / k.toDouble()))
        }.sortedByDescending { it.views }
    }
}
