package com.firechannel.qoe

import kotlinx.serialization.Serializable

@Serializable data class Exits(val beforeStart: Int, val completed: Int, val content: Int, val quality: Int)
@Serializable data class DropoffMoment(val atSec: Int, val exits: Int, val share: Double)

/**
 * Creator analytics v1 (docs/architecture.md §7.3–7.5). Series are per bucket (1 s up to 10 min, 5 s above):
 * - retention: share of sessions watching at that moment;
 * - replays: extra views per session there (seek-backs, rewatches);
 * - skips: share of sessions that seeked past it;
 * - pauses: pause count there.
 * Below `minSessions` (privacy threshold, §7.5) only totals are returned.
 */
@Serializable data class CreatorReport(
    val titleId: String, val runtimeSec: Int, val minSessions: Int, val insufficientData: Boolean,
    val plays: Int, val starts: Int, val sessions: Int, val exits: Exits,
    val bucketSec: Int,
    val hook30: Double? = null, val hook60: Double? = null,
    val avgViewDurationSec: Double? = null, val avgPercentViewed: Double? = null, val completionRate: Double? = null,
    val retention: List<Double>? = null, val replays: List<Double>? = null, val skips: List<Double>? = null, val pauses: List<Int>? = null,
    val dropoffMoments: List<DropoffMoment> = emptyList(),
)

object CreatorAnalytics {
    const val QUALITY_WINDOW_MS = 10_000L     // leaving this soon after a stall or error is a quality exit (§7.4)
    const val CREDITS_SHARE = 0.95            // the last 5 %: reaching it counts as completed, leaving there isn't a drop-off

    fun bucketFor(runtimeSec: Int) = if (runtimeSec <= 600) 1 else 5

    private fun round(x: Double, places: Int = 4) = Math.round(x * Math.pow(10.0, places.toDouble())) / Math.pow(10.0, places.toDouble())

    fun report(all: List<Event>, titleId: String, runtimeSec: Int, minSessions: Int = 10): CreatorReport {
        val bySession = all.filter { it.titleId == titleId }.groupBy { it.sessionId }.mapValues { (_, ev) -> ev.sortedBy { it.tsMs } }
        val plays = bySession.values.count { s -> s.any { it.type == "session_start" } }
        val starts = bySession.values.count { s -> s.any { it.type == "first_frame" } }
        val beforeStart = bySession.values.count { s -> s.any { it.type == "session_start" } && s.none { it.type == "first_frame" } }
        val bucket = bucketFor(runtimeSec)
        val n = (runtimeSec + bucket - 1) / bucket

        class S(val raw: List<Pair<Double, Double>>, val merged: List<Pair<Double, Double>>, val events: List<Event>) {
            val watched = merged.sumOf { it.second - it.first }
            val last = merged.maxOfOrNull { it.second } ?: 0.0
            val end = events.lastOrNull { it.type == "session_end" }
            val completed = end?.endReason == "completed" || last >= runtimeSec * CREDITS_SHARE
            val quality = !completed && end != null &&
                events.any { (it.type == "rebuffer_start" || it.type == "error") && end.tsMs - it.tsMs in 0..QUALITY_WINDOW_MS }
        }
        val sessions = bySession.values.map { ev -> Analytics.rawIntervals(ev).let { S(it, Analytics.merge(it), ev) } }.filter { it.watched >= 1.0 }
        val completed = sessions.count { it.completed }
        val quality = sessions.count { it.quality }
        val exits = Exits(beforeStart, completed, sessions.size - completed - quality, quality)
        val base = CreatorReport(titleId, runtimeSec, minSessions, sessions.size < minSessions, plays, starts, sessions.size, exits, bucket)
        if (sessions.size < minSessions) return base

        val k = sessions.size.toDouble()
        fun covered(ivs: List<Pair<Double, Double>>, t: Double) = ivs.count { it.first <= t && t < it.second }
        val retention = List(n) { i -> round(sessions.count { covered(it.merged, i * bucket.toDouble()) > 0 } / k) }
        val replays = List(n) { i -> round(sessions.sumOf { s -> (covered(s.raw, i * bucket.toDouble()) - 1).coerceAtLeast(0) } / k) }
        val skips = List(n) { i ->
            val t = i * bucket.toDouble()
            round(sessions.count { s ->
                var from: Double? = null
                s.events.any { e ->
                    when (e.type) { "seek_start" -> { from = e.positionSec; false }
                        "seek_end" -> { val f = from; from = null; f != null && e.positionSec != null && e.positionSec > f && f < t && t < e.positionSec }
                        else -> false }
                }
            } / k)
        }
        val pauses = List(n) { i -> sessions.sumOf { s -> s.events.count { it.type == "pause" && it.positionSec != null && (it.positionSec / bucket).toInt() == i } } }
        val moments = sessions.filter { !it.completed && !it.quality && it.last < runtimeSec * CREDITS_SHARE }
            .groupingBy { ((it.last / bucket).toInt() * bucket) }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).take(5)
            .map { DropoffMoment(it.key, it.value, round(it.value / k)) }
        return base.copy(
            hook30 = retention.getOrNull(30 / bucket), hook60 = retention.getOrNull(60 / bucket),
            avgViewDurationSec = round(sessions.sumOf { it.watched } / k, 2),
            avgPercentViewed = round(sessions.sumOf { it.watched } / k / runtimeSec),
            completionRate = round(completed / k),
            retention = retention, replays = replays, skips = skips, pauses = pauses, dropoffMoments = moments,
        )
    }
}
