package org.beachsync.proto

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Where the GPS and Galileo satellites are, from the station's record (pears/engine/orbits.js; docs/orbits.md; BL-170), and what time it is when only a few
 * of them are heard. Plain Kotlin, tested in simtest/ against the precise orbits of the IGS and ESA.
 *
 * Times are GPS time in ns since 6 January 1980 (a Long: a Double is only good to 256 ns there). A satellite's key is its constellation, as Android numbers
 * them, times 1000, plus its number. The record is good for weeks: measured over 34 days, a satellite's signal is timed to within [DRIFT_NS_PER_DAY] a day.
 */
class Orbits private constructor(val made: Long, val leap: Int, private val sats: Map<Int, Sat>) {
    val size get() = sats.size
    fun has(key: Int) = key in sats
    /** The instant satellite [key]'s own words are for: they're at their best near it. */
    fun setFor(key: Int): Long? = sats[key]?.let { it.toe * SEC }

    /** A place on the Earth, in metres from its centre. */
    class Place(val lat: Double, val lon: Double, heightM: Double) {
        private val a = 6_378_137.0; private val e2 = 6.69437999014e-3
        private val n = a / sqrt(1 - e2 * sin(lat * RAD) * sin(lat * RAD))
        val x = (n + heightM) * cos(lat * RAD) * cos(lon * RAD)
        val y = (n + heightM) * cos(lat * RAD) * sin(lon * RAD)
        val z = (n * (1 - e2) + heightM) * sin(lat * RAD)
    }

    /** A signal arriving somewhere: what the satellite's own clock said as it left, and where in the sky it comes from (degrees; azimuth from north by east). */
    class Signal(val key: Int, val clockNs: Long, val elevation: Double, val azimuth: Double)

    /** How far out the record can be [atNs], as time: a satellite that was moved since is not covered, so satellites must agree with each other. */
    fun driftNs(atNs: Long): Double = abs(atNs - made * SEC) / 86_400e9 * DRIFT_NS_PER_DAY

    /** The signal of satellite [key] that arrives at [p] at [atNs]. Null if the record hasn't that satellite. */
    fun signal(key: Int, atNs: Long, p: Place): Signal? {
        val s = sats[key] ?: return null
        val at = DoubleArray(4); var tau = 0.075; var dx = 0.0; var dy = 0.0; var dz = 0.0
        repeat(4) {
            s.at(atNs - Math.round(tau * 1e9), at)
            val turn = EARTH * tau   // the Earth turns while the signal is on its way
            dx = at[0] * cos(turn) + at[1] * sin(turn) - p.x; dy = at[1] * cos(turn) - at[0] * sin(turn) - p.y; dz = at[2] - p.z
            tau = sqrt(dx * dx + dy * dy + dz * dz) / LIGHT
        }
        val la = p.lat * RAD; val lo = p.lon * RAD
        val east = -sin(lo) * dx + cos(lo) * dy
        val north = -sin(la) * cos(lo) * dx - sin(la) * sin(lo) * dy + cos(la) * dz
        val up = cos(la) * cos(lo) * dx + cos(la) * sin(lo) * dy + sin(la) * dz
        return Signal(key, atNs - Math.round((tau - at[3]) * 1e9), asin(up / (tau * LIGHT)) / RAD, (atan2(east, north) / RAD + 360) % 360)
    }

    /** The satellites that should be above [least] degrees at [p], highest first. */
    fun overhead(atNs: Long, p: Place, least: Double = 5.0): List<Signal> = sats.keys.mapNotNull { signal(it, atNs, p) }.filter { it.elevation >= least }.sortedByDescending { it.elevation }

    /** One satellite's words, and the sums of IS-GPS-200 (table 20-IV) that turn them into a place; Galileo's are the same but for the Earth's pull. */
    private class Sat(val toe: Long, val toc: Long, val v: DoubleArray, galileo: Boolean) {
        private val pull = if (galileo) 3.986004418e14 else 3.986005e14
        private val a = v[SQRT_A] * v[SQRT_A]
        private val n = sqrt(pull / (a * a * a)) + v[DN]
        private val round = sqrt(1 - v[E] * v[E])
        private val node = v[OM0] - EARTH * (toe % 604_800L)

        /** x, y, z in metres, turning with the Earth, and how far ahead the satellite's clock is, in seconds, when its signal leaves at [ns]. */
        fun at(ns: Long, out: DoubleArray) {
            val t = (ns - toe * SEC) / 1e9
            val m = v[M0] + n * t
            var ec = m; repeat(10) { ec -= (ec - v[E] * sin(ec) - m) / (1 - v[E] * cos(ec)) }
            val phi = atan2(round * sin(ec), cos(ec) - v[E]) + v[W]
            val s2 = sin(2 * phi); val c2 = cos(2 * phi)
            val u = phi + v[CUS] * s2 + v[CUC] * c2
            val r = a * (1 - v[E] * cos(ec)) + v[CRS] * s2 + v[CRC] * c2
            val i = v[I0] + v[IDOT] * t + v[CIS] * s2 + v[CIC] * c2
            val om = node + (v[OMD] - EARTH) * t
            val x = r * cos(u); val y = r * sin(u)
            out[0] = x * cos(om) - y * cos(i) * sin(om); out[1] = x * sin(om) + y * cos(i) * cos(om); out[2] = y * sin(i)
            out[3] = v[AF0] + v[AF1] * ((ns - toc * SEC) / 1e9) - 4.442807633e-10 * v[E] * v[SQRT_A] * sin(ec)
        }
    }

    companion object {
        const val SEC = 1_000_000_000L
        const val DRIFT_NS_PER_DAY = 4_500.0
        private const val RAD = PI / 180
        private const val LIGHT = 299_792_458.0
        private const val EARTH = 7.2921151467e-5
        private const val HEAD = 12
        private const val EACH = 78

        // In the order they are packed, and what one step of each is worth (engine/orbits.js FIELDS).
        private const val AF0 = 0; private const val AF1 = 1; private const val M0 = 2; private const val DN = 3; private const val E = 4; private const val SQRT_A = 5
        private const val OM0 = 6; private const val I0 = 7; private const val W = 8; private const val OMD = 9; private const val IDOT = 10; private const val CUC = 11
        private const val CUS = 12; private const val CIC = 13; private const val CIS = 14; private const val CRC = 15; private const val CRS = 16
        private fun two(p: Int) = Math.scalb(1.0, p)
        private val STEP = doubleArrayOf(two(-34), two(-46), PI * two(-31), PI * two(-43), two(-33), two(-19), PI * two(-31), PI * two(-31), PI * two(-31),
            PI * two(-43), PI * two(-43), two(-31), two(-31), two(-31), two(-31), two(-5), two(-5))

        /** The record, or null if it isn't one, or puts a satellite where none can be. */
        fun read(b: ByteArray): Orbits? {
            if (b.size < HEAD + EACH * 4 || b[0] != 'B'.code.toByte() || b[1] != 'O'.code.toByte() || b[2] != 'R'.code.toByte() || b[3] != 'B'.code.toByte() || b[4].toInt() != 1) return null
            val n = b[6].toInt() and 255; val leap = b[5].toInt()
            if (b.size != HEAD + EACH * n || leap !in 10..30) return null
            val d = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            val made = d.getInt(8).toLong() and 0xffffffffL
            val sats = HashMap<Int, Sat>()
            for (k in 0 until n) {
                val at = HEAD + EACH * k
                val sys = b[at].toInt(); val sv = b[at + 1].toInt()
                val toe = d.getInt(at + 2).toLong() and 0xffffffffL
                val toc = toe + d.getInt(at + 6)
                val v = DoubleArray(STEP.size) { j -> val raw = d.getInt(at + 10 + 4 * j); (if (j == E || j == SQRT_A) (raw.toLong() and 0xffffffffL).toDouble() else raw.toDouble()) * STEP[j] }
                val km = v[SQRT_A] * v[SQRT_A] / 1000
                val right = if (sys == 1) sv in 1..32 && abs(km - 26_560) < 100 else sys == 6 && sv in 1..36 && abs(km - 29_600) < 100
                if (!right || v[E] >= 0.04 || v[I0] / RAD !in 50.0..60.0 || abs(v[AF0]) >= 0.002 || abs(v[AF1]) >= 1e-9 || abs(toc - toe) > 86_400 || toe > made + 7200 || toe < made - 2 * 86_400) return null
                if (sats.put(sys * 1000 + sv, Sat(toe, toc, v, sys == 6)) != null) return null
            }
            return Orbits(made, leap, sats)
        }
    }
}

/**
 * GPS time from a few satellites (one is enough for a figure, two to trust it), with their orbits known and the phone's place known: each says when its signal left,
 * the distance says how long it took. Where a satellite's time is known only within a cycle (a weak signal, or not listened to for long yet), the time known
 * so far picks the cycle: first the satellites that give the whole time, then 6 s, 20 ms and 1 ms in turn, each step making the next one possible.
 */
object FewSats {
    /** [ref]: the chip's own clock as the signal arrived. [svNs]: the satellite's time as received, whole or within [cycleNs]. [uncNs]: the chip's own error for it. */
    class Heard(val key: Int, val ref: Long, val svNs: Long, val cycleNs: Long, val uncNs: Double)

    /** GPS time is the chip's clock plus [offsetNs], within [boundNs]. [whole]: how many gave the whole time; [left]: those left out, as they disagreed or can't be up. */
    class Answer(val offsetNs: Long, val boundNs: Double, val used: List<Int>, val whole: Int, val spreadNs: Double, val left: List<Int>)

    const val WEEK = 604_800L * Orbits.SEC
    /** The air slows a signal by up to about this much more than empty space, and a satellite's two signals differ by a few ns. */
    const val AIR_NS = 300.0
    private const val LEAST_UP = 5.0

    /** How much of a satellite's time a signal gives, from Android's tracking [state]: 0 for none. GPS (1) and Galileo (6). */
    fun cycle(sys: Int, state: Int): Long = when {
        state and (TOW_DECODED or TOW_KNOWN) != 0 -> WEEK
        state and MSEC_AMBIGUOUS != 0 -> if (sys == 1 && state and CODE_LOCK != 0) MS else 0
        sys == 1 -> if (state and SUBFRAME_SYNC != 0) 6000 * MS else if (state and BIT_SYNC != 0) 20 * MS else if (state and CODE_LOCK != 0) MS else 0
        sys == 6 -> if (state and GAL_PAGE_SYNC != 0) 2000 * MS else if (state and GAL_2ND_CODE != 0) 100 * MS else if (state and GAL_CODE_LOCK != 0) 4 * MS else 0
        else -> 0
    }

    /**
     * [guess]: GPS time minus the chip's clock, as known so far, within [guessErr] ns (flowtime's, or the phone's own clock's: a satellite that gives the whole
     * time needs it only to within three days). [placeErrM]: how far off [place] the phone can be.
     */
    fun time(orbits: Orbits, heard: List<Heard>, guess: Long, guessErr: Double, place: Orbits.Place, placeErrM: Double): Answer? {
        var offset = guess; var err = guessErr
        val best = heard.filter { orbits.has(it.key) && it.cycleNs > 0 }.groupBy { it.key }.values.map { s -> s.sortedWith(compareByDescending<Heard> { it.cycleNs }.thenBy { it.uncNs })[0] }
        val used = LinkedHashMap<Int, Heard>(); val left = ArrayList<Int>(); var answer: Answer? = null
        if (best.isEmpty()) return null
        val each = AIR_NS + orbits.driftNs(best[0].ref + guess) + placeErrM / 0.299792458
        for (cycle in best.map { it.cycleNs }.distinct().sortedDescending()) {
            if (err + each > cycle * 0.4) continue   // can't tell which cycle
            for (h in best) if (h.cycleNs == cycle) used[h.key] = h
            // As the time closes in, the satellites are asked where they were at a better time: two rounds are plenty, and a third costs nothing.
            var gaps: List<Pair<Heard, Double>> = emptyList(); val start = offset
            for (round in 0 until 4) {
                val o = offset
                gaps = used.values.mapNotNull { h ->
                    val s = orbits.signal(h.key, h.ref + o, place) ?: return@mapNotNull null
                    if (round > 0 && s.elevation < LEAST_UP) return@mapNotNull null
                    h to wrap(h.svNs - s.clockNs, h.cycleNs)
                }
                if (gaps.isEmpty()) break
                offset += Math.round(median(gaps.map { it.second }))
            }
            if (gaps.isEmpty()) { used.values.removeAll { it.cycleNs == cycle }; offset = start; continue }
            // One that was moved in its orbit, or heard by way of a wall, stands apart from the rest. With two there's no telling which, and the spread says so.
            val mid = median(gaps.map { it.second })
            val near = if (gaps.size < 3) gaps else gaps.filter { abs(it.second - mid) <= 2 * (each + 3 * it.first.uncNs) }
            if (near.size * 2 <= gaps.size) { if (answer != null) break else return null }
            for ((h, _) in gaps) if (near.none { it.first === h }) { left += h.key; used.remove(h.key) }
            for (h in used.values.toList()) if (gaps.none { it.first === h }) { left += h.key; used.remove(h.key) }
            offset += Math.round(near.sumOf { it.second } / near.size - mid)
            val spread = near.maxOf { it.second } - near.minOf { it.second }
            err = maxOf(each, spread / 2) + near.minOf { it.first.uncNs }
            answer = Answer(offset, err, near.map { it.first.key }, near.count { it.first.cycleNs == WEEK }, spread, left.toList())
        }
        return answer
    }

    private fun wrap(d: Long, cycle: Long): Double { val m = Math.floorMod(d, cycle); return (if (m > cycle / 2) m - cycle else m).toDouble() }
    private fun median(v: List<Double>): Double { val s = v.sorted(); val n = s.size; return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2 }

    private const val MS = 1_000_000L
    // android.location.GnssMeasurement's
    private const val CODE_LOCK = 1; private const val BIT_SYNC = 2; private const val SUBFRAME_SYNC = 4; private const val TOW_DECODED = 8; private const val MSEC_AMBIGUOUS = 16
    private const val GAL_CODE_LOCK = 1024; private const val GAL_2ND_CODE = 2048; private const val GAL_PAGE_SYNC = 4096; private const val TOW_KNOWN = 16384
}
