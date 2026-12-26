package org.beachsync.proto

import java.util.Locale
import kotlin.math.ceil

/*
 * Brocast while the phone is locked: what the page over the lock screen says and when it keeps still (docs/locked.md). One dial with four faces: the set, the
 * time, who's with you, what's next. Plain Kotlin, tested in simtest. LockedActivity.kt gathers the figures, ui/LockedPage.kt draws them.
 */

/** Strokes round the dial. A stroke is 12 s of a half-hour set and 75 s of a three-hour one, so the ring is drawn again about that seldom. */
const val RING = 144

/** A part of a set, as the visuals name it: intro, groove, build, drop, breakdown, outro. */
class SetPart(val fromMs: Long, val kind: String)

/** How loud the set is round the ring, 0.06 to 1: [t] beats in seconds with [loud] in LUFS. The quietest twentieth is the floor, so a silent bar doesn't flatten the rest. */
fun ringHeights(t: DoubleArray, loud: FloatArray, seconds: Double, strokes: Int = RING): FloatArray {
    val sum = DoubleArray(strokes); val n = IntArray(strokes)
    if (seconds > 0) for (i in t.indices) { val k = (t[i] / seconds * strokes).toInt(); if (k in 0 until strokes && loud[i].isFinite()) { sum[k] += loud[i].toDouble(); n[k]++ } }
    val mean = DoubleArray(strokes) { if (n[it] > 0) sum[it] / n[it] else Double.NaN }
    val known = mean.filter { !it.isNaN() }.sorted()
    if (known.isEmpty()) return FloatArray(strokes) { FLAT }
    val lo = known[(known.size * 0.05).toInt()]; val hi = known[((known.size - 1) * 0.97).toInt()]
    var last = 0.0
    return FloatArray(strokes) { i -> if (!mean[i].isNaN()) last = if (hi > lo) (mean[i] - lo) / (hi - lo) else 0.5; last.coerceIn(0.06, 1.0).toFloat() }
}
const val FLAT = 0.3f

/** The figure in the middle: [label] and the moment it counts to. [from] and [to] are the drop it's about, lit on the ring; -1 for none. */
class Countdown(val label: String, val atMs: Long, val from: Long = -1, val to: Long = -1)

fun countdownAt(parts: List<SetPart>, ms: Long, totalMs: Long): Countdown {
    val here = parts.indexOfLast { it.fromMs <= ms }
    fun end(i: Int) = parts.getOrNull(i + 1)?.fromMs ?: totalMs
    if (here >= 0 && parts[here].kind == "drop") return Countdown("Drop, for another", end(here), parts[here].fromMs, end(here))
    val next = parts.withIndex().firstOrNull { it.index > here && it.value.kind == "drop" } ?: return Countdown("Set ends in", totalMs)
    return Countdown("Drop in", next.value.fromMs, next.value.fromMs, end(next.index))
}

/** "8:56", "1:02:10". */
fun countText(ms: Long): String {
    val s = ceil(ms.coerceAtLeast(0) / 1000.0).toLong()
    return if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)
}

/** "45 s", "14 min", "1 h 14". */
fun leftText(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000; val m = (s + 30) / 60
    return if (s < 60) "$s s" else if (m < 60) "$m min" else "${m / 60} h" + if (m % 60 > 0) " ${m % 60}" else ""
}

/** Who sets the time. [used] and [seen] satellites. */
fun sourceLine(source: Source?, mode: ClockMode?, satellites: Boolean, used: Int, seen: Int): String = when {
    source == null -> "Getting the time"
    mode == ClockMode.HOLD -> "Keeping time by itself since " + when (source) { Source.GPS -> "the satellites went"; Source.NTP -> "the internet went"; else -> "the phone nearby went" }
    source == Source.GPS -> "Satellites set the time, $used of $seen in use"
    else -> (if (source == Source.NTP) "The internet sets the time" else "A phone nearby sets the time") + if (!satellites) "" else if (seen == 0) ", no satellites seen" else ", $seen satellites seen"
}

/** The people: a headline. The station isn't counted among the phones. */
fun withYou(phones: Int, station: Boolean): String = when {
    phones == 1 -> "1 phone with you"
    phones > 1 -> "$phones phones with you"
    station -> "You and the station"
    else -> "Nobody with you yet"
}

/**
 * Gaps in this phone's sound, from Android's own count. A track that is starting runs dry a few times before the music is there, so the first [SETTLE_MS] don't
 * count. [still]: one came while the lock page was on screen, so for the rest of the run that page moves as little as it can.
 */
class SoundGaps {
    @Volatile var count = 0; private set
    /** When the last gap was, or since when there has been none. */
    @Volatile var sinceMs = 0L; private set
    @Volatile var still = false; private set
    private var startMs = 0L
    private var last = 0
    private var page = -1

    @Synchronized
    fun look(underruns: Int, nowMs: Long) {
        if (startMs == 0L) { startMs = nowMs; sinceMs = nowMs }
        if (nowMs - startMs > SETTLE_MS && underruns > last) { count += underruns - last; sinceMs = nowMs; if (page >= 0) still = true }
        last = underruns
    }
    @Synchronized fun pageOpens() { page = count }
    /** How many there were while it was open. */
    @Synchronized fun pageCloses(): Int { val n = if (page < 0) 0 else count - page; page = -1; return n }

    companion object { const val SETTLE_MS = 10_000L }
}

fun gapLine(count: Int, sinceMs: Long, nowMs: Long, clock: (Long) -> String): String = when {
    sinceMs == 0L -> ""
    count > 0 && nowMs - sinceMs < 60_000 -> "A gap in the sound just now"
    else -> "No gaps in the sound since ${clock(sinceMs)}"
}

/** One set on the twelve-hour dial. [now]: it's playing; [here]: it's on this phone. */
class DayArc(val fromMs: Long, val toMs: Long, val now: Boolean, val here: Boolean)

/** The sets from the one playing on, up to twelve hours from its start, so the dial never overlaps itself. [starts]: when each begins at the ear, and if it's here. */
fun dayArcs(startMs: Long, starts: List<Pair<Long, Boolean>>, hereNow: Boolean): List<DayArc> {
    val end = startMs + 12 * 3_600_000L
    val all = listOf(startMs to hereNow) + starts
    return all.mapIndexedNotNull { i, (from, here) ->
        val to = minOf(all.getOrNull(i + 1)?.first ?: return@mapIndexedNotNull null, end)
        if (from >= end || to <= from) null else DayArc(from, to, i == 0, here)
    }
}
