package org.beachsync.proto

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The moon as a ball to look around on (BL-284): its places, which way it's turned, and the net its photographs are stretched over. Places on it are in degrees, north and east positive, with 0, 0 in the
 * middle of the side that faces the Earth. Plain Kotlin, tested in simtest. The data is made by tools/moon.py.
 */
object MoonPlan {
    enum class Kind { SEA, CRATER, MOUNTAIN, LANDING }
    enum class Sights(val word: String) { SEAS("Seas"), CRATERS("Craters"), LANDINGS("Landings"); fun has(k: Kind) = when (this) { SEAS -> k == Kind.SEA; CRATERS -> k == Kind.CRATER || k == Kind.MOUNTAIN; LANDINGS -> k == Kind.LANDING } }
    /** [english]: what a sea's Latin name means. [km]: how far across, 0 for a landing. [who]: as the official list has it. */
    class Place(val kind: Kind, val name: String, val english: String, val lat: Double, val lon: Double, val km: Int, val fact: String, val who: String) {
        val label get() = english.ifEmpty { name }; val at = point(lat, lon)
    }

    fun read(tsv: String): List<Place> = tsv.lineSequence().mapNotNull { l ->
        val f = l.split('\t'); if (f.size < 8) return@mapNotNull null
        Place(when (f[0]) { "S" -> Kind.SEA; "C" -> Kind.CRATER; "M" -> Kind.MOUNTAIN; else -> Kind.LANDING }, f[1], f[2], f[3].toDouble(), f[4].toDouble(), f[5].toInt(), f[6], f[7])
    }.toList()

    /** What's said about a place under its name. */
    fun about(p: Place): String {
        val what = when (p.kind) {
            Kind.SEA -> "${p.name}, ${p.km} km across."
            Kind.CRATER -> "A crater ${p.km} km across."
            Kind.MOUNTAIN -> when (p.name.substringBefore(' ')) { "Mons" -> "A mountain, ${p.km} km across."; "Montes" -> "Mountains, ${p.km} km from end to end."; "Vallis" -> "A valley, ${p.km} km long."; else -> "A slope, ${p.km} km long." }
            Kind.LANDING -> ""
        }
        val side = if (cos(rad(p.lat)) * cos(rad(p.lon)) < -0.15 && "far side" !in p.fact) "It's on the far side, never seen from Earth." else ""
        return listOf(what, p.fact.ifEmpty { named(p.who) }, side).filter { it.isNotEmpty() }.joinToString(" ")
    }
    /** "Magini, Giovanni Antonio; Italian astronomer (1555-1617)" the way it's said. */
    private fun named(who: String): String {
        if (who.isEmpty()) return ""
        val name = who.substringBefore(';'); val rest = who.substringAfter(';', "").trim(); val turned = if (rest.isNotEmpty() && name.count { it == ',' } == 1) name.substringAfter(',').trim() + " " + name.substringBefore(',') else name
        return if (rest.isEmpty()) "Its name: $turned." else "Named after $turned, $rest."
    }

    fun point(lat: Double, lon: Double): FloatArray { val a = rad(lat); val o = rad(lon); return floatArrayOf((cos(a) * cos(o)).toFloat(), (cos(a) * sin(o)).toFloat(), sin(a).toFloat()) }

    /** The ball with [lat], [lon] in the middle and its north [north] degrees clockwise from straight up, [r] px large round [x0], [y0]. */
    class View(lat: Double, lon: Double, north: Double, val x0: Float, val y0: Float, val r: Float) {
        private val a = rad(lat); private val o = rad(lon); private val c = cos(rad(north)); private val s = sin(rad(north))
        private val ex = -sin(o); private val ey = cos(o); private val nx = -sin(a) * cos(o); private val ny = -sin(a) * sin(o); private val nz = cos(a)
        private val rx = (ex * c + nx * s).toFloat(); private val ry = (ey * c + ny * s).toFloat(); private val rz = (nz * s).toFloat()
        private val ux = (nx * c - ex * s).toFloat(); private val uy = (ny * c - ey * s).toFloat(); private val uz = (nz * c).toFloat()
        private val fx = (cos(a) * cos(o)).toFloat(); private val fy = (cos(a) * sin(o)).toFloat(); private val fz = sin(a).toFloat()
        fun right(v: FloatArray, i: Int = 0) = v[i] * rx + v[i + 1] * ry + v[i + 2] * rz
        fun up(v: FloatArray, i: Int = 0) = v[i] * ux + v[i + 1] * uy + v[i + 2] * uz
        fun x(v: FloatArray) = x0 + r * right(v)
        fun y(v: FloatArray) = y0 - r * up(v)
        /** Above 0: on this side. */
        fun z(v: FloatArray, i: Int = 0) = v[i] * fx + v[i + 1] * fy + v[i + 2] * fz
    }

    const val LARGEST = 5f
    /** A finger moved [dx], [dy] px (down is positive) over a ball [r] px large whose north leans [north]: what's in the middle then. The ground stays under the finger. */
    fun dragged(lat: Double, lon: Double, north: Double, dx: Float, dy: Float, r: Float): Pair<Double, Double> {
        val c = cos(rad(north)); val s = sin(rad(north)); val k = 180 / PI / r; val east = dx * c + dy * s; val up = dx * s - dy * c
        return (lat - up * k).coerceIn(-88.0, 88.0) to half(lon - east * k / cos(rad(lat)).coerceAtLeast(0.3))
    }
    fun half(d: Double) = d - 360 * kotlin.math.floor((d + 180) / 360)
    fun far(lat: Double, lon: Double) = cos(rad(lat)) * cos(rad(lon)) < 0

    /** The place a finger means at [x], [y]: the nearest for its size, those of [sights] first; null if none is within [reach] px or inside it. */
    fun touched(all: List<Place>, v: View, x: Float, y: Float, reach: Float, sights: Sights?): Place? =
        all.filter { (it.kind != Kind.LANDING || sights == Sights.LANDINGS) && v.z(it.at) > 0.1f }
            .map { p -> p to hypot(v.x(p.at) - x, v.y(p.at) - y) / maxOf(reach, size(p, v.r) * 0.8f) }.filter { it.second < 1 }
            .minByOrNull { (p, d) -> d * if (sights == null || sights.has(p.kind)) 0.4f else 1f }?.first
    /** From its middle to its rim, in px. */
    fun size(p: Place, r: Float) = p.km / 2f / 1737.4f * r

    // -- The photographs: eight of them, four round and two high, each stretched over its own net --

    const val SIDE = 36   // steps along each side of a net, 2.5 degrees each
    private const val ROW = SIDE + 1
    const val PATCHES = 8
    private val NETS = Array(PATCHES) { p -> FloatArray(ROW * ROW * 3).also { n -> for (j in 0..SIDE) for (i in 0..SIDE) point(90.0 - p / 4 * 90 - j * 2.5, -180.0 + p % 4 * 90 + i * 2.5).copyInto(n, (j * ROW + i) * 3) } }

    /** Room for one net as it's drawn, used again for each. [xy]: corners in px. [shade]: black over each, 0xAA000000. [index]: three corners for each piece. */
    class Net {
        val corners = ROW * ROW; val xy = FloatArray(corners * 2); val shade = IntArray(corners); val index = ShortArray(SIDE * SIDE * 6); private val z = FloatArray(corners)
        /** Lays out net [p]; gives how many of [index] are used, 0 when all of it is round the back. [sun]: where the sun stands overhead. [dark]: how light the night side is, 0 to 1. */
        fun lay(p: Int, v: View, sun: FloatArray, dark: Float): Int {
            val n = NETS[p]
            for (i in 0 until corners) {
                val k = i * 3; var a = v.right(n, k); var b = v.up(n, k); z[i] = v.z(n, k)
                if (z[i] < 0) { val h = hypot(a, b).coerceAtLeast(1e-4f); a /= h; b /= h }   // round the edge: kept on it, so that the edge is round
                xy[2 * i] = v.x0 + v.r * a; xy[2 * i + 1] = v.y0 - v.r * b
                val s = n[k] * sun[0] + n[k + 1] * sun[1] + n[k + 2] * sun[2]; val lit = dark + (1 - dark) * if (s <= 0) 0f else sqrt(s)
                shade[i] = ((1 - lit) * 255).toInt().coerceIn(0, 255) shl 24
            }
            var m = 0
            for (j in 0 until SIDE) for (i in 0 until SIDE) {
                val a = j * ROW + i; val b = a + 1; val c = a + ROW; val d = c + 1
                if (z[a] <= 0 && z[b] <= 0 && z[c] <= 0 && z[d] <= 0) continue
                index[m++] = a.toShort(); index[m++] = b.toShort(); index[m++] = c.toShort(); index[m++] = b.toShort(); index[m++] = d.toShort(); index[m++] = c.toShort()
            }
            return m
        }
    }
    /** Where each corner of net [p] is in a picture: of that patch alone, or of the [whole] moon. [w], [h]: the picture's px. */
    fun inPicture(p: Int, whole: Boolean, w: Int, h: Int) = FloatArray(ROW * ROW * 2).also { t ->
        for (j in 0..SIDE) for (i in 0..SIDE) { val u = i.toFloat() / SIDE; val v = j.toFloat() / SIDE; val k = (j * ROW + i) * 2; t[k] = if (whole) (p % 4 + u) / 4 * w else u * w; t[k + 1] = if (whole) (p / 4 + v) / 2 * h else v * h }
    }
    /** The patches within [reach] degrees of the middle, nearest first, at most four: the sharp photographs worth having in memory. */
    fun near(lat: Double, lon: Double, reach: Double): List<Int> {
        val m = point(lat, lon)
        return (0 until PATCHES).map { p -> val n = NETS[p]; var best = -1f; for (i in n.indices step 3) best = maxOf(best, n[i] * m[0] + n[i + 1] * m[1] + n[i + 2] * m[2]); p to best }
            .filter { it.second >= cos(rad(reach)) }.sortedByDescending { it.second }.take(4).map { it.first }
    }
    /** How far from the middle can be seen, in degrees, when the ball is [r] px large and [half] px fit from the middle to a corner. */
    fun reach(r: Float, half: Float) = if (half >= r) 90.0 else asin(half / r.toDouble()) * 180 / PI

    fun turn(from: Double, to: Double) = half(to - from)
    fun same(a: Double, b: Double) = abs(a - b) < 1e-6
    private fun rad(d: Double) = d * PI / 180
}
