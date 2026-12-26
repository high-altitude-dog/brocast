package org.beachsync.proto

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * High and low tide near the phone, worked out on it with no network (BL-157, docs/tides-research.md). `assets/tides.bin` (tools/tides) holds each place's
 * tide as a sum of up to 56 regular waves; the moon's 18.6-year cycle is allowed for as in Schureman's manual, the way NOAA does it. It's the tide the moon
 * and sun make: wind and air pressure can move the water by tens of centimetres, so times are "about", and never for finding a way by boat. Plain Kotlin,
 * tested in simtest against NOAA's tables. Read the file and ask on a background thread.
 */
object Tides {
    /** [km] away. [credit] has to be shown wherever its tide is. */
    class Place internal constructor(val name: String, val country: String, val lat: Double, val lon: Double, val km: Double, val credit: String, internal val waves: Waves, private val shift: Shift?) {
        /** The highs and lows from [fromMs] to [toMs]. A pair that differs by under [smallest] metres is left out: its time means nothing, nobody would see it. */
        fun turns(fromMs: Long, toMs: Long, smallest: Double = 0.1): List<Turn> {
            // Wider than asked for, so that what's left out doesn't depend on where the window ends.
            val all = waves.turns(fromMs - DAY, toMs + DAY).map { shift?.of(it) ?: it }.toMutableList()
            while (all.size > 2) {
                val i = (1 until all.size).minBy { abs(all[it].metres - all[it - 1].metres) }
                if (abs(all[i].metres - all[i - 1].metres) >= smallest) break
                all.removeAt(i); all.removeAt(i - 1)
            }
            return all.filter { it.ms in fromMs until toMs }
        }
        /** The water's height in metres at each of [times], in order, for a curve. */
        fun heights(times: LongArray): DoubleArray {
            if (times.isEmpty()) return DoubleArray(0)
            if (shift == null) return waves.heights(times)
            val t = turns(times.first() - DAY, times.last() + DAY, 0.0); var i = 0
            return DoubleArray(times.size) { k ->
                while (i < t.size - 2 && t[i + 1].ms <= times[k]) i++
                val a = t[i]; val b = t[i + 1]; a.metres + (b.metres - a.metres) * (1 - cos(PI * ((times[k] - a.ms).toDouble() / (b.ms - a.ms)).coerceIn(0.0, 1.0))) / 2
            }
        }
    }

    /**
     * [within]: how many minutes it may be out, 19 times in 20, against official tables. Where the water hardly turns, a centimetre or two moves the time by
     * half an hour, in their tables too. Set on five Canadian ports; five others and ten of NOAA's then kept to it (docs/tides-research.md).
     */
    class Turn(val ms: Long, val metres: Double, val high: Boolean, val within: Int)

    /** [place] is null inland, where there's hardly any tide, and where the places around disagree ([mixed]). */
    class Near(val place: Place?, val mixed: Boolean = false)

    /**
     * The place whose tide to show at [lat], [lon]. Up a river or behind an island the tide can be another one altogether: at Saint John it's 4 m in the
     * harbour and 30 cm 3 km upstream. So where another place [within] km has a different tide, the nearest counts only when it's right here.
     */
    fun near(data: ByteArray, lat: Double, lon: Double, within: Double = 25.0): Near {
        val f = File(data)
        val close = (0 until f.count).map { it to f.km(it, lat, lon) }.filter { it.second <= within }.sortedBy { it.second }
        val (first, km) = close.firstOrNull() ?: return Near(null)
        val place = f.place(first, km)
        val other = close.drop(1).firstOrNull { (i, _) -> differ(place.waves, f.place(i, 0.0).waves) }
        return if (other != null && !(km <= 3 && other.second >= 3 * km)) Near(null, mixed = true) else Near(place)
    }

    /** Whether two tides are unlike: over a third of the larger one, and 15 cm, lies between them. */
    private fun differ(a: Waves, b: Waves): Boolean {
        var gap = 0.0
        for (n in MAIN) { val (x, y) = a.vector(n); val (u, v) = b.vector(n); gap += (x - u).pow(2) + (y - v).pow(2) }
        return sqrt(gap) > maxOf(0.15, maxOf(a.size, b.size) / 3)
    }
    private val MAIN = listOf("M2", "S2", "N2", "K1", "O1")

    /** A place that follows another: its highs and lows come minutes later or earlier, and are higher or lower, by a factor or by metres. */
    internal class Shift(private val ratio: Boolean, private val highMs: Long, private val lowMs: Long, private val high: Double, private val low: Double) {
        fun of(t: Turn): Turn { val by = if (t.high) high else low; return Turn(t.ms + if (t.high) highMs else lowMs, if (ratio) t.metres * by else t.metres + by, t.high, t.within) }
    }

    /** One place's waves: [n] names, [a] metres, [g] degrees behind Greenwich. [level]: mean water above the level tide tables count from. */
    internal class Waves(private val n: List<String>, private val a: DoubleArray, private val g: DoubleArray, private val level: Double) {
        fun vector(name: String): Pair<Double, Double> { val i = n.indexOf(name); return if (i < 0) 0.0 to 0.0 else a[i] * cos(rad(g[i])) to a[i] * sin(rad(g[i])) }
        val size = MAIN.sumOf { val (x, y) = vector(it); sqrt(x * x + y * y) }

        /** The sum, set up for the weeks around one moment: the slow cycle hardly moves in that time. */
        private inner class Sum(private val mid: Long) {
            private val sky = Sky(mid); private val on = n.indices.filter { WAVES.containsKey(n[it]) }
            private val amp = DoubleArray(on.size); private val start = DoubleArray(on.size); private val perMs = DoubleArray(on.size)
            init { for ((k, i) in on.withIndex()) { val w = sky.wave(n[i]); amp[k] = a[i] * w.factor; start[k] = rad(w.degrees - g[i]); perMs[k] = rad(speed(n[i])) / 3_600_000 } }
            fun at(ms: Long): Double { var h = level; val dt = (ms - mid).toDouble(); for (k in amp.indices) h += amp[k] * cos(start[k] + perMs[k] * dt); return h }
        }
        fun heights(times: LongArray): DoubleArray { val s = Sum((times.first() + times.last()) / 2); return DoubleArray(times.size) { s.at(times[it]) } }
        fun turns(fromMs: Long, toMs: Long): List<Turn> {
            val s = Sum((fromMs + toMs) / 2); val out = ArrayList<Turn>()
            var t = fromMs; var before = s.at(t - STEP); var now = s.at(t)
            while (t < toMs) {
                val after = s.at(t + STEP)
                if ((now - before) * (now - after) > 0) { val x = t + (STEP * 0.5 * (before - after) / (before - 2 * now + after)).toLong(); out += Turn(x, s.at(x), now > before, (0.73 * (1 + size) * STEP_H * STEP_H / abs(before - 2 * now + after)).coerceIn(10.0, 120.0).roundToInt()) }
                before = now; now = after; t += STEP
            }
            return out
        }
    }

    // ---- The waves. T, s, h, p, p1: turns a day of the hour angle, the moon, the sun, and the moon's and the sun's nearest points. ----

    private class Wave(val degrees: Double, val factor: Double)
    private class Kind(val t: Int, val s: Int, val h: Int, val p: Int, val p1: Int, val plus: Int, val node: Char)
    private val BASE: Map<String, Kind> = mapOf(
        "SA" to Kind(0, 0, 1, 0, 0, 0, '-'), "SSA" to Kind(0, 0, 2, 0, 0, 0, '-'), "MM" to Kind(0, 1, 0, -1, 0, 0, 'm'), "MSF" to Kind(0, 2, -2, 0, 0, 0, 's'),
        "MF" to Kind(0, 2, 0, 0, 0, 0, 'f'), "MTM" to Kind(0, 3, 0, -1, 0, 0, 'f'), "MSQM" to Kind(0, 4, -2, 0, 0, 0, 'f'),
        "2Q1" to Kind(1, -4, 1, 2, 0, 90, 'O'), "SGM" to Kind(1, -4, 3, 0, 0, 90, 'O'), "Q1" to Kind(1, -3, 1, 1, 0, 90, 'O'), "RHO" to Kind(1, -3, 3, -1, 0, 90, 'O'),
        "O1" to Kind(1, -2, 1, 0, 0, 90, 'O'), "M1" to Kind(1, -1, 1, 1, 0, -90, '1'), "P1" to Kind(1, 0, -1, 0, 0, 90, '-'), "S1" to Kind(1, 0, 0, 0, 0, 0, '-'),
        "K1" to Kind(1, 0, 1, 0, 0, -90, 'K'), "J1" to Kind(1, 1, 1, -1, 0, -90, 'J'), "OO1" to Kind(1, 2, 1, 0, 0, -90, 'Q'),
        "3N2" to Kind(2, -5, 2, 3, 0, 0, 'M'), "EP2" to Kind(2, -5, 4, 1, 0, 0, 'M'), "2N2" to Kind(2, -4, 2, 2, 0, 0, 'M'), "MU2" to Kind(2, -4, 4, 0, 0, 0, 'M'),
        "N2" to Kind(2, -3, 2, 1, 0, 0, 'M'), "NU2" to Kind(2, -3, 4, -1, 0, 0, 'M'), "MA2" to Kind(2, -2, 1, 0, 1, 0, 'M'), "M2" to Kind(2, -2, 2, 0, 0, 0, 'M'),
        "MB2" to Kind(2, -2, 3, 0, -1, 0, 'M'), "LAM2" to Kind(2, -1, 0, 1, 0, 180, 'M'), "L2" to Kind(2, -1, 2, -1, 0, 180, 'L'), "T2" to Kind(2, 0, -1, 0, 1, 0, '-'),
        "S2" to Kind(2, 0, 0, 0, 0, 0, '-'), "R2" to Kind(2, 0, 1, 0, -1, 180, '-'), "K2" to Kind(2, 0, 2, 0, 0, 0, '2'), "S3" to Kind(3, 0, 0, 0, 0, 0, '-'), "M3" to Kind(3, -3, 3, 0, 0, 0, '3'),
    )
    /** What shallow water makes of them: so many of each. */
    private val MADE: Map<String, List<Pair<Int, String>>> = mapOf(
        "2SM2" to listOf(2 to "S2", -1 to "M2"), "MK3" to listOf(1 to "M2", 1 to "K1"), "2MK3" to listOf(2 to "M2", -1 to "K1"), "MN4" to listOf(1 to "M2", 1 to "N2"),
        "M4" to listOf(2 to "M2"), "MS4" to listOf(1 to "M2", 1 to "S2"), "S4" to listOf(2 to "S2"), "M6" to listOf(3 to "M2"), "S6" to listOf(3 to "S2"), "M8" to listOf(4 to "M2"),
        "N4" to listOf(2 to "N2"), "2MS6" to listOf(2 to "M2", 1 to "S2"), "2MK5" to listOf(2 to "M2", 1 to "K1"), "2MO5" to listOf(2 to "M2", 1 to "O1"),
        "MKS2" to listOf(1 to "M2", 1 to "K2", -1 to "S2"), "SO3" to listOf(1 to "S2", 1 to "O1"), "MK4" to listOf(1 to "M2", 1 to "K2"), "MO3" to listOf(1 to "M2", 1 to "O1"),
        "SK3" to listOf(1 to "S2", 1 to "K1"), "2MN6" to listOf(2 to "M2", 1 to "N2"), "2SM6" to listOf(2 to "S2", 1 to "M2"),
    )
    private val WAVES: Map<String, Any> = BASE + MADE

    /** Degrees an hour. */
    private fun speed(n: String): Double = MADE[n]?.sumOf { (k, b) -> k * speed(b) } ?: BASE.getValue(n).run { t * 15 + s * 0.5490165 + h * 0.0410686 + p * 0.0046418 + p1 * 0.000002 }

    /** Where the sky stands at one moment, and what the moon's 18.6-year cycle does to each wave then (Schureman, Special Publication 98, tables 2 and 14). */
    private class Sky(ms: Long) {
        private val d = ms / 86_400_000.0 + 2_440_587.5 - 2_451_545.0; private val c = d / 36_525
        private val hour = Math.floorMod(ms, 86_400_000L) / 240_000.0 + 180
        private val moon = 218.3164477 + 481_267.88123421 * c; private val sun = 280.4664567 + 36_000.76982779 * c
        private val near = 83.3532465 + 4_069.0137287 * c; private val sunNear = 282.93768 + 1.71946 * c
        private val node: Map<Char, Wave>
        init {
            val n = rad(half(125.04452 - 1_934.136261 * c))
            val i = acos(0.91370 - 0.03569 * cos(n)); val a = atan(1.01883 * tan(n / 2)); val b = atan(0.64412 * tan(n / 2)); val nu = a - b; val xi = n - a - b
            val si = sin(i); val ci = cos(i); val s2 = sin(2 * i); val c2 = cos(i / 2).pow(2); val t2 = tan(i / 2).pow(2); val p = rad(near) - xi
            fun w(f: Double, u: Double) = Wave(u * 180 / PI, f)
            val fm = c2 * c2 / 0.9154; val fo = si * c2 / 0.38; val um = 2 * xi - 2 * nu
            node = mapOf(
                '-' to Wave(0.0, 1.0), 'M' to w(fm, um), 's' to w(fm, -um), '3' to w(c2.pow(3) / 0.8758, 1.5 * um), 'm' to w((2 / 3.0 - si * si) / 0.5021, 0.0), 'f' to w(si * si / 0.1578, -2 * xi),
                'O' to w(fo, 2 * xi - nu), 'J' to w(s2 / 0.7214, -nu), 'Q' to w(si * (1 - c2) / 0.0164, -2 * xi - nu),
                'K' to w(sqrt(0.8965 * s2 * s2 + 0.6001 * s2 * cos(nu) + 0.1006), -atan2(s2 * sin(nu), s2 * cos(nu) + 0.3347)),
                '2' to w(sqrt(19.0444 * si.pow(4) + 2.7702 * si * si * cos(2 * nu) + 0.0981), -atan2(si * si * sin(2 * nu), si * si * cos(2 * nu) + 0.0727)),
                'L' to w(fm * sqrt(1 - 12 * t2 * cos(2 * p) + 36 * t2 * t2), um - atan2(sin(2 * p), 1 / (6 * t2) - cos(2 * p))),
                '1' to w(fo * sqrt(0.25 + 1.5 * ci * cos(2 * p) / c2 + 2.25 * ci * ci / (c2 * c2)), xi - nu + atan2((5 * ci - 1) * sin(p), (7 * ci + 1) * cos(p))),
            )
        }
        fun wave(n: String): Wave {
            MADE[n]?.let { made -> var v = 0.0; var f = 1.0; for ((k, b) in made) { val w = wave(b); v += k * w.degrees; f *= w.factor.pow(abs(k)) }; return Wave(v, f) }
            val k = BASE.getValue(n); val u = node.getValue(k.node)
            return Wave(k.t * hour + k.s * moon + k.h * sun + k.p * near + k.p1 * sunNear + k.plus + u.degrees, u.factor)
        }
    }

    /** tides.bin, as tools/tides/pack.py writes it. */
    private class File(data: ByteArray) {
        private val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        private fun text(n: Int): String { val x = ByteArray(n); b.get(x); return String(x, Charsets.UTF_8) }
        private fun u8() = b.get().toInt() and 0xff
        private fun u16() = b.short.toInt() and 0xffff
        private val terms: List<String>; private val credits: List<String>; val count: Int; private val index: Int; private val records: Int
        init {
            require(text(4) == "BTID" && u8() == 1) { "not a tide file" }
            val nt = u8(); val nc = u8(); terms = List(nt) { text(u8()) }; credits = List(nc) { text(u16()) }; count = u16(); index = b.position(); records = index + count * 12
        }
        fun km(i: Int, lat: Double, lon: Double): Double {
            val la = b.getInt(index + i * 12) / 1e5; val lo = b.getInt(index + i * 12 + 4) / 1e5
            val x = sin(rad(la - lat) / 2).pow(2) + cos(rad(lat)) * cos(rad(la)) * sin(rad(lo - lon) / 2).pow(2)
            return 12_742 * asin(sqrt(x.coerceAtMost(1.0)))
        }
        fun place(i: Int, km: Double): Place {
            b.position(records + b.getInt(index + i * 12 + 8))
            val name = text(u8()); val country = text(2); val credit = credits[u8()]; val kind = u8(); val waves: Waves; var shift: Shift? = null
            if (kind == 0) waves = waves() else {
                val of = u16(); val hi = b.short * 60_000L; val lo = b.short * 60_000L; shift = Shift(kind == 1, hi, lo, b.short / 1000.0, b.short / 1000.0)
                b.position(records + b.getInt(index + of * 12 + 8)); val skip = u8() + 4; b.position(b.position() + skip); waves = waves()   // past its name, country, credit and kind
            }
            return Place(name, country, b.getInt(index + i * 12) / 1e5, b.getInt(index + i * 12 + 4) / 1e5, km, credit, waves, shift)
        }
        private fun waves(): Waves {
            val level = b.short / 1000.0; val n = u8(); val names = ArrayList<String>(n); val a = DoubleArray(n); val g = DoubleArray(n)
            for (i in 0 until n) { names += terms[u8()]; a[i] = u16() / 1e4; g[i] = u16() / 100.0 }
            return Waves(names, a, g, level)
        }
    }

    private fun rad(d: Double) = d * PI / 180
    private fun half(d: Double) = (d + 180).mod(360.0) - 180
    private const val STEP = 360_000L
    private const val STEP_H = 0.1
    private const val DAY = 86_400_000L
}
