package org.beachsync.proto

import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The rules of the Jumbo tiles (user, 27 Dec 2026): tiles designed for the whole screen, or for half of it when the phone is on its side. Each is one picture made of its own real figures;
 * here is where things stand in those pictures and what they say. Plain Kotlin, tested in simtest; the drawing is ui/JumboTiles.kt.
 */
object JumboPlan {
    /** A saved Full screen arrangement gets "Enter the set" straight after the player, by the stored names; one that has it stays as it is. Done once (ui/HomeLayout.kt). */
    fun withEnter(list: List<String>): List<String> {
        if ("ENTER" in list) return list
        val at = list.indexOf("PLAY") + 1
        return list.take(at) + "ENTER" + list.drop(at)
    }

    /** And "Set list" right after On air today, or at the end without it; done once as well. */
    fun withSetList(list: List<String>): List<String> {
        if ("SETLIST" in list) return list
        val at = list.indexOf("ONAIR").let { if (it < 0) list.size else it + 1 }
        return list.take(at) + "SETLIST" + list.drop(at)
    }
    const val RECT_NAME = "Set list rectangles"
    const val RECT_WHAT = "A card for each set, in the order they play. Swipe sideways"
    /** And the cards after the set list, or at the end without it; done once as well. */
    fun withRectangles(list: List<String>): List<String> {
        if ("RECTANGLES" in list) return list
        val at = list.indexOf("SETLIST").let { if (it < 0) list.size else it + 1 }
        return list.take(at) + "RECTANGLES" + list.drop(at)
    }
    /** The cards: the [kept] sets in the [order] they play, each once, and after them the kept ones that aren't in it. */
    fun rectangles(order: List<String>, kept: List<String>): List<String> { val here = kept.toSet(); return (order.filter { it in here } + kept).distinct() }
    const val TEMPO_NAME = "Kept, Tempo map"
    const val TEMPO_WHAT = "How fast each set on this phone is, slowest first"
    /** And the tempo map after the set list, or at the end without it; done once as well. */
    fun withTempo(list: List<String>): List<String> {
        if ("TEMPO" in list) return list
        val at = list.indexOf("SETLIST").let { if (it < 0) list.size else it + 1 }
        return list.take(at) + "TEMPO" + list.drop(at)
    }
    /** The scale for sets from [low] to [high] BPM: whole fives with a little room at both ends; and how far apart its figures stand when [most] of them fit. */
    fun tempoRange(low: Int, high: Int) = Math.floorDiv(low - 2, 5) * 5 to -Math.floorDiv(-(high + 2), 5) * 5
    fun tempoStep(lo: Int, hi: Int, most: Float) = listOf(5, 10, 20, 25, 50).firstOrNull { (hi - lo) / it + 1 <= most } ?: 100
    /** Rows [each] high that fit in [high], never none; and the pages [n] rows take with [per] on each. */
    fun rowsIn(high: Float, each: Float) = (high / each).toInt().coerceAtLeast(1)
    fun pages(n: Int, per: Int) = ((n + per - 1) / per.coerceAtLeast(1)).coerceAtLeast(1)

    // -- Time sources: four arms reaching for the exact instant --

    /** How far from the middle an error of [errNs] stands, 0 to 1: 10 µs and better at the middle, a second and worse at the edge, every ten times as far again. */
    fun reach(errNs: Double): Float = if (errNs.isNaN()) 1f else ((log10(errNs.coerceAtLeast(1.0)) - 4.0) / 5.0).coerceIn(0.0, 1.0).toFloat()

    // -- Sync: as far as sound walks --

    /** Metres sound goes in [ns] at 20 °C. */
    fun metres(ns: Double): Double = ns / 1e9 * 343.0

    /** "31 cm", "1.4 m", "12 m": a distance as somebody would say it. */
    fun far(m: Double): String = when {
        m < 0.01 -> "less than 1 cm"
        m < 0.995 -> "${(m * 100).roundToInt()} cm"
        m < 9.95 -> "%.1f m".format(Locale.ROOT, m)
        else -> "${m.roundToInt()} m"
    }

    /** The step between two rings, in metres (1, 2 or 5 of a power of ten), so that about [want] of them fit in [across] metres. */
    fun step(across: Double, want: Int = 6): Double {
        val raw = (across / want).coerceAtLeast(1e-4); val ten = 10.0.pow(floor(log10(raw)))
        return ten * when { raw / ten < 1.5 -> 1.0; raw / ten < 3.5 -> 2.0; raw / ten < 7.5 -> 5.0; else -> 10.0 }
    }

    // -- On air today: the line-up, as on a festival's poster --

    /** How large a name stands for a set of [seconds] among sets of [mean] on average: longer sets larger, never less than 0.8 or more than 1.3 of the usual. */
    fun weight(seconds: Long, mean: Double): Float = if (mean <= 0) 1f else sqrt(seconds / mean).coerceIn(0.8, 1.3).toFloat()

    /** Names of these [wide]s, one after another with [gap] between, in lines no wider than [across]: the first and the one after the last of each line. */
    fun lines(wide: List<Float>, gap: Float, across: Float): List<IntRange> {
        val out = ArrayList<IntRange>(); var from = 0; var x = 0f
        for (i in wide.indices) {
            val more = if (i == from) wide[i] else gap + wide[i]
            if (i > from && x + more > across) { out.add(from until i); from = i; x = wide[i] } else x += more
        }
        if (wide.isNotEmpty()) out.add(from until wide.size)
        return out
    }

    /** The largest scale, up to [most], at which the names fit [across] by [high]; [tall] is the height of a line at scale 1. */
    fun fit(wide: List<Float>, gap: Float, tall: Float, across: Float, high: Float, most: Float = 1.6f): Float {
        if (wide.isEmpty() || across <= 0 || high <= 0) return 0f
        fun ok(s: Float) = wide.all { it * s <= across } && lines(wide.map { it * s }, gap * s, across).size * tall * s <= high
        var lo = 0.02f; var hi = most
        if (ok(hi)) return hi
        repeat(18) { val m = (lo + hi) / 2; if (ok(m)) lo = m else hi = m }
        return lo
    }

    // -- Ahead: the running order as a ring, with now at the top --

    /** One set on the ring: where it begins and how far it goes, in turns from the top, clockwise. */
    class Arc(val from: Double, val sweep: Double)

    /** The sets of [seconds] as arcs of one turn, when [now] seconds of set [playing] have been heard: that one passes the top. */
    fun ring(seconds: List<Long>, playing: Int, now: Long): List<Arc> {
        val all = seconds.sum().toDouble(); if (all <= 0 || playing !in seconds.indices) return emptyList()
        var at = -now / all
        val turn = arrayOfNulls<Arc>(seconds.size)
        for (k in seconds.indices) { val i = (playing + k) % seconds.size; turn[i] = Arc(at, seconds[i] / all); at += seconds[i] / all }
        return turn.map { it!! }
    }

    // -- A wall of pictures, or a picture in pieces --

    /** Columns and rows for [n] cells that fill [wide] by [high] with cells as near to [shape] (width over height) as can be. */
    fun wall(n: Int, wide: Float, high: Float, shape: Float = 1f): Pair<Int, Int> {
        if (n <= 0 || wide <= 0 || high <= 0) return 1 to 1
        var best = 1 to n; var worst = Float.MAX_VALUE
        for (c in 1..n) {
            val r = (n + c - 1) / c; val cell = (wide / c) / (high / r)
            val off = maxOf(cell / shape, shape / cell) + (c * r - n) * 0.5f / n   // empty places cost a little
            if (off < worst) { worst = off; best = c to r }
        }
        return best
    }

    // -- Beat: eight bars as a score --

    /** From the bottom of a cell to its top: what is heard lowest stands lowest. */
    private val LOW_TO_HIGH = listOf("low", "kick", "bass", "middle", "snare", "chords", "melodic", "pad", "vocals", "lead", "noise", "high", "hats")
    /** The row of each of the instruments [names], 0 the lowest, with no row left empty. */
    fun rows(names: List<String>): List<Int> { val order = names.indices.sortedBy { i -> LOW_TO_HIGH.indexOf(names[i]).let { if (it < 0) LOW_TO_HIGH.size else it } }; return names.indices.map { order.indexOf(it) } }

    // -- Swarm: who is near, who is far --

    /** The circle a listener stands on: the same Wi-Fi, straight over the internet, and by way of another or not known yet. */
    fun orbit(path: String?): Int = when (path) { "lan" -> 0; "direct", "punched" -> 1; else -> 2 }

    /**
     * Places for the listeners on [orbits], each a number from 0 to 2, as x and y from -1 to 1. Those on one circle stand evenly on it, each circle turned a little against the last,
     * so that nobody hides behind another. Empty circles leave no gap: the ones in use share the room.
     */
    fun places(orbits: List<Int>): List<Pair<Float, Float>> {
        val used = orbits.distinct().sorted(); val count = used.associateWith { o -> orbits.count { it == o } }; val seen = HashMap<Int, Int>()
        return orbits.map { o ->
            val r = radius(used, o); val k = seen.getOrDefault(o, 0); seen[o] = k + 1
            val a = 2 * PI * k / count.getValue(o) - PI / 2 + used.indexOf(o) * 0.7 + 0.35
            (r * cos(a)).toFloat() to (r * sin(a)).toFloat()
        }
    }

    /** How far out circle [o] is when [used] are in use: the outermost at 1. */
    fun radius(used: List<Int>, o: Int): Float = when (used.size) { 0, 1 -> 0.8f; else -> 0.46f + 0.54f * used.indexOf(o) / (used.size - 1) }

    /** Where on the circle [f] out a word can stand furthest from everyone at [spots]: of sixteen places, preferring the top. */
    fun gap(spots: List<Pair<Float, Float>>, f: Float): Pair<Float, Float> {
        val all = (0 until 16).map { k -> val a = -PI / 2 + 2 * PI * (if (k % 2 == 0) -(k / 2) else (k + 1) / 2) / 16; (f * cos(a)).toFloat() to (f * sin(a)).toFloat() }
        return all.maxByOrNull { (x, y) -> (spots.minOfOrNull { (u, v) -> (u - x) * (u - x) + (v - y) * (v - y) } ?: 9f).coerceAtMost(1.1f) }!!
    }

    // -- Internet time: the world from where you stand --

    /**
     * Where [lat], [lon] is on a map with [lat0], [lon0] in the middle, x right and y down, the far side of the Earth on the circle of 1: true direction and true distance from the middle, so the
     * shortest way there is a straight line. [near] under 1 gives what's close more room; see [away].
     */
    fun world(lat0: Double, lon0: Double, lat: Double, lon: Double, near: Double = 1.0): Pair<Float, Float> {
        val a = Math.toRadians(lat0); val b = Math.toRadians(lat); val d = Math.toRadians(lon - lon0)
        val x = sin(d) * cos(b); val y = cos(a) * sin(b) - sin(a) * cos(b) * cos(d); val z = sin(a) * sin(b) + cos(a) * cos(b) * cos(d)
        val out = kotlin.math.hypot(x, y); if (out < 1e-9) return 0f to if (z > 0) 0f else -1f
        val far = (kotlin.math.atan2(out, z) / PI).pow(near)
        return (far * x / out).toFloat() to (-far * y / out).toFloat()
    }

    /** How far out on that map [km] is. */
    fun away(km: Double, near: Double): Float = (km / 20015.0).pow(near).toFloat()

    /** An answer on its way, 0 here and 1 at its city: there and back in [rttNs], [slower] times slower, then a short rest. -1 while it rests. [at] in ns. */
    fun way(at: Long, rttNs: Long, slower: Int): Float {
        val run = rttNs * slower; if (run <= 0) return -1f
        val t = Math.floorMod(at, run + 900_000_000L); if (t >= run) return -1f
        val f = 2f * t / run; return if (f <= 1f) f else 2f - f
    }

    // -- On its side: two halves --

    /** What stands in the left half and in the right one: the player first on the left, then by turns, so that the first two tiles are side by side. */
    fun <T> halves(items: List<T>): Pair<List<T>, List<T>> = items.filterIndexed { i, _ -> i % 2 == 0 } to items.filterIndexed { i, _ -> i % 2 == 1 }

    // -- Live picture: when the real one runs --

    /** Whether there is a page: none, there but paused, or drawing. */
    enum class Page { NONE, PAUSED, RUNNING }

    /** Makes the page only for somebody who has stopped at it, has it wait during a swipe, and lets it go soon after it is out of view. Times in ms, always rising. */
    class LiveGate {
        private var page = Page.NONE; private var restMs = -1L; private var goneMs = -1L
        /** [may]: there's a picture to run and no reason to keep still. */
        fun step(ms: Long, seen: Boolean, moving: Boolean, may: Boolean): Page {
            val rest = seen && !moving && may
            if (!rest) restMs = -1 else if (restMs < 0) restMs = ms
            if (seen) goneMs = -1 else if (goneMs < 0) goneMs = ms
            page = when {
                !may || (goneMs >= 0 && ms - goneMs >= GONE_MS) -> Page.NONE
                page == Page.NONE -> if (rest && ms - restMs >= REST_MS) Page.RUNNING else Page.NONE
                else -> if (rest) Page.RUNNING else Page.PAUSED
            }
            return page
        }
    }
    const val REST_MS = 700L
    const val GONE_MS = 600L

    /** Whether the sound had a gap while the picture ran: then it keeps still for the rest of that run of music. One thread. */
    class GapWatch {
        private var of: Any? = null; private var from = 0; private var hit: Any? = null
        /** The picture is there while [run] plays, whose gaps so far are [count]. */
        fun beside(run: Any, count: Int) { if (of !== run) { of = run; from = count } else if (count > from) hit = run }
        fun away() { of = null }
        fun still(run: Any?) = run != null && hit === run
    }

    /** Why Live picture is a photo and not moving, in one line; null when nothing is in its way. [picture]: null while that isn't known yet. */
    fun whyStill(calm: Boolean, gaps: Boolean, clock: Boolean, onAir: Boolean, picture: Boolean?): String? = when {
        calm -> "Still, because animations are off or No flashing is on"
        gaps -> "Still, to leave the phone to the music"
        !clock -> "Still until this phone has the time"
        !onAir -> "Still until a set is on"
        picture == false -> "This set's picture isn't on this phone"
        else -> null
    }

    // -- Moon: a ball in the sun's light --

    // -- Location: the Earth from straight above you --

    fun km(lat0: Double, lon0: Double, lat: Double, lon: Double): Double {
        val a = Math.toRadians(lat0); val b = Math.toRadians(lat); val h = sin((b - a) / 2).pow(2) + cos(a) * cos(b) * sin(Math.toRadians(lon - lon0) / 2).pow(2)
        return 2 * 6371.0 * kotlin.math.asin(sqrt(h.coerceAtMost(1.0)))
    }

    /** Where [lat], [lon] is on the ball seen from above [lat0], [lon0]: x right, y down, the ball's edge at 1. Null on the far side. */
    fun globe(lat0: Double, lon0: Double, lat: Double, lon: Double): Pair<Float, Float>? {
        val a = Math.toRadians(lat0); val b = Math.toRadians(lat); val d = Math.toRadians(lon - lon0)
        if (sin(a) * sin(b) + cos(a) * cos(b) * cos(d) <= 0) return null
        return (cos(b) * sin(d)).toFloat() to -(cos(a) * sin(b) - sin(a) * cos(b) * cos(d)).toFloat()
    }

    // -- Where it came from: the set as a cloth, a thread for each stretch of it --

    /** The set in [rows] stretches, first to last: how much of each came from each of [groups] groups, as shares that make 1 with the last, which came from nobody. [groupOf]: for each number in [from], its group from 1, or 0. */
    fun weave(from: ByteArray, blocks: Int, rows: Int, groups: Int, groupOf: IntArray): List<FloatArray> {
        val all = blocks.coerceAtMost(from.size); if (all <= 0) return emptyList(); val n = rows.coerceAtMost(all)
        return List(n) { k ->
            val a = (k.toLong() * all / n).toInt(); val b = ((k + 1L) * all / n).toInt(); val out = FloatArray(groups + 1)
            for (i in a until b) { val g = groupOf[from[i].toInt() and 255]; out[if (g in 1..groups) g - 1 else groups] += 1f / (b - a) }
            out
        }
    }

    /** Who sent most of it. [senders]: names and how much, the most first; [all]: everything that was sent; [whole]: the set is all here. */
    fun sentBy(senders: List<Pair<String, Int>>, all: Int, whole: Boolean): Pair<String, String> {
        val (name, n) = senders.firstOrNull() ?: return if (whole) "Already here" to "kept from before, with no note of who sent it" else "Not here yet" to "who sends it shows here as it comes"
        val others = senders.size - 1; val p = percent(n.toLong(), all.toLong())
        return name to if (others == 0) (if (whole) "sent all of it" else "sent all there is so far") else "sent ${if (p > 50) "most of it" else "the most"}, $p %, with $others other${if (others == 1) "" else "s"}"
    }

    // -- Your sound: the same thing twice, as far apart as it is late --

    /** The picture's full gap, in ms. */
    const val GAP_MS = 300.0
    fun gapOf(lagMs: Double): Float = (kotlin.math.abs(lagMs) / GAP_MS).coerceAtMost(1.0).toFloat()

    fun sound(c: Calibration): Pair<String, String> = if (c.source == CalSource.NONE) "Not measured yet" to "it may be a little out of step" else fmtMicros(kotlin.math.abs(c.lagMs)) to "±${fmtMicros(c.plusMinusMs)}, ${cameFrom(c.source)}"

    // -- Words --

    /** Figures as TalkBack should say them. */
    fun aloud(s: String): String = s.replace("±", "give or take ").replace("µs", "microseconds").replace(" %", " per cent").replace("°", " degrees").replace(Regex("(\\d+) h (\\d+)"), "$1 hours $2 minutes").replace(Regex("(\\d+) h\\b"), "$1 hours").replace(Regex("(\\d+) min\\b"), "$1 minutes").replace(Regex("(\\d) km\\b"), "$1 kilometres").replace(Regex("(\\d) m\\b"), "$1 metres")

    /** "just now", "4 min ago", "3 h ago", "2 days ago". */
    fun ago(seconds: Long): String = when {
        seconds < 60 -> "just now"
        seconds < 3600 -> "${seconds / 60} min ago"
        seconds < 86400 -> "${seconds / 3600} h ago"
        else -> (seconds / 86400).let { if (it == 1L) "yesterday" else "$it days ago" }
    }
}
