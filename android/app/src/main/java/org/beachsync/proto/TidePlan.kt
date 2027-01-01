package org.beachsync.proto

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Going through the tide with a finger (user, 31 Dec 2026): how far, how close, and what it says there. Plain Kotlin, tested in simtest; JumboTide draws. */
object TidePlan {
    const val HOUR = 3_600_000L
    /** From a day ago to a week ahead. */
    const val BACK = 24 * HOUR; const val AHEAD = 7 * 24 * HOUR
    /** The marked moment stands this far across. */
    const val MARK = 0.25
    /** How much time the screen holds from side to side: a day at first. */
    const val SPAN = 24 * HOUR; const val LEAST = 6 * HOUR; const val MOST = 7 * 24 * HOUR
    fun span(ms: Double): Double = ms.coerceIn(LEAST.toDouble(), MOST.toDouble())
    /** The marked moment, as so many ms from now, kept to what there is. */
    fun off(ms: Double): Double = ms.coerceIn(-BACK.toDouble(), AHEAD.toDouble())

    /** The water for every moment that can be reached at any width, and its highs and lows. Takes a moment: not on the main thread. */
    class Week(val water: SkyHere.Water, val turns: List<Tides.Turn>) { val lo = water.metres.min(); val hi = water.metres.max() }
    fun week(place: Tides.Place, nowMs: Long): Week {
        val from = nowMs - BACK - 2 * 24 * HOUR; val to = nowMs + AHEAD + 7 * 24 * HOUR; val n = ((to - from) / SkyHere.STEP).toInt() + 2
        return Week(SkyHere.Water(from, place.heights(LongArray(n) { from + it * SkyHere.STEP })), place.turns(from, to))
    }

    /** What a tap means: the high or low within [reach] ms of it, else the moment itself. */
    fun tapped(ms: Long, turns: List<Tides.Turn>, reach: Long): Long = turns.minByOrNull { abs(it.ms - ms) }?.takeIf { abs(it.ms - ms) <= reach }?.ms ?: ms
    /** The high or low after [ms], or before it. */
    fun beside(ms: Long, turns: List<Tides.Turn>, later: Boolean): Long? = if (later) turns.filter { it.ms > ms + 60_000 }.minOfOrNull { it.ms } else turns.filter { it.ms < ms - 60_000 }.maxOfOrNull { it.ms }

    fun metres(m: Double) = "%.1f m".format(Locale.ROOT, m).replace("-0.0", "0.0")
    fun day(ms: Long, zone: ZoneId): String = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH).format(Instant.ofEpochMilli(ms).atZone(zone))
    /** The first moment of each day between the two. */
    fun midnights(from: Long, to: Long, zone: ZoneId): List<Long> { var d = Instant.ofEpochMilli(from).atZone(zone).toLocalDate().plusDays(1); val out = ArrayList<Long>(); while (true) { val t = d.atStartOfDay(zone).toInstant().toEpochMilli(); if (t > to) return out; out.add(t); d = d.plusDays(1) } }

    /** The headline and the line under it for a moment that isn't now. */
    fun says(ms: Long, nowMs: Long, w: Week, zone: ZoneId, clock: (Long) -> String): Pair<String, String> {
        val turn = w.turns.firstOrNull { abs(it.ms - ms) < 4 * 60_000 }; val m = metres(w.water.at(ms))
        val what = if (turn != null) "${if (turn.high) "High" else "Low"} tide, $m" else "$m and ${if (w.water.at(ms + 300_000) >= w.water.at(ms - 300_000)) "rising" else "falling"}"
        val off = ms - nowMs; val long = LookPlan.length(abs(off) / 1000)
        return what to "${day(ms, zone)}, ${clock(ms)}, " + if (abs(off) < 60_000) "now" else if (off > 0) "in $long" else "$long ago"
    }
    const val HINT = "Drag through the week, pinch to see more days, touch a high or a low."
}
