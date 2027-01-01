package org.beachsync.proto

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The moon for a place and time, worked out on the phone with no network (BL-156): how much of it is lit, its phases, when it rises and sets, and how its lit
 * side leans as seen from there. The position is the main lunar series in Meeus, Astronomical Algorithms, ch. 47 (about 10" in longitude). Checked in simtest
 * against the US Naval Observatory. Plain Kotlin. A day's rise and set take about 150 positions, so work them out once a day, not every frame.
 */
object Moon {
    enum class Phase(val words: String) {
        NEW("New moon"), WAXING_CRESCENT("Waxing crescent"), FIRST_QUARTER("First quarter"), WAXING_GIBBOUS("Waxing gibbous"),
        FULL("Full moon"), WANING_GIBBOUS("Waning gibbous"), LAST_QUARTER("Last quarter"), WANING_CRESCENT("Waning crescent"),
    }

    /** Seen from the centre of the Earth. Degrees, except [km]. [elongation]: how far it is ahead of the sun, 0 new, 90 first quarter, 180 full. */
    class Place(val longitude: Double, val latitude: Double, val km: Double, val ra: Double, val decl: Double, val elongation: Double, val lit: Double, val sunRa: Double, val sunDecl: Double)

    /** [riseMs], [setMs]: null if it doesn't in this window. [up]: at the window's start, so with neither it's up, or down, throughout. */
    class RiseSet(val riseMs: Long?, val setMs: Long?, val up: Boolean)

    fun at(utcMs: Long): Place {
        val t = (utcMs / 86_400_000.0 + 2_440_587.5 + TT_AHEAD_S / 86_400 - 2_451_545.0) / 36_525
        val lm = 218.3164477 + t * (481_267.88123421 + t * (-0.0015786 + t * (1 / 538_841.0 - t / 65_194_000)))
        val d = 297.8501921 + t * (445_267.1114034 + t * (-0.0018819 + t * (1 / 545_868.0 - t / 113_065_000)))
        val m = 357.5291092 + t * (35_999.0502909 + t * (-0.0001536 + t / 24_490_000))
        val mm = 134.9633964 + t * (477_198.8675055 + t * (0.0087414 + t * (1 / 69_699.0 - t / 14_712_000)))
        val f = 93.2720950 + t * (483_202.0175233 + t * (-0.0036539 + t * (-1 / 3_526_000.0 + t / 863_310_000)))
        val e = 1 - t * (0.002516 + 0.0000074 * t)
        var l = 0.0; var r = 0.0; var b = 0.0
        fun arg(a: IntArray, i: Int) = rad(a[i] * d + a[i + 1] * m + a[i + 2] * mm + a[i + 3] * f)
        fun by(n: Int) = when (n) { 0 -> 1.0; 1, -1 -> e; else -> e * e }   // the sun's own orbit gets rounder
        for (i in LR.indices step 6) { val x = arg(LR, i); val k = by(LR[i + 1]); l += LR[i + 4] * k * sin(x); r += LR[i + 5] * k * cos(x) }
        for (i in B.indices step 5) b += B[i + 4] * by(B[i + 1]) * sin(arg(B, i))
        val a1 = 119.75 + 131.849 * t; val a2 = 53.09 + 479_264.290 * t; val a3 = 313.45 + 481_266.484 * t
        l += 3958 * sin(rad(a1)) + 1962 * sin(rad(lm - f)) + 318 * sin(rad(a2))
        b += -2235 * sin(rad(lm)) + 382 * sin(rad(a3)) + 175 * (sin(rad(a1 - f)) + sin(rad(a1 + f))) + 127 * sin(rad(lm - mm)) - 115 * sin(rad(lm + mm))
        val omega = rad(125.04 - 1934.136 * t)
        val lon = turn(lm + l / 1e6 - 0.00478 * sin(omega)); val lat = b / 1e6; val km = 385_000.56 + r / 1000
        val sun = Sun.longitude(t); val sunKm = Sun.distanceKm(t)
        val eps = rad(23.439291 - 0.0130042 * t + 0.00256 * cos(omega))
        val (ra, decl) = equator(rad(lon), rad(lat), eps); val (sRa, sDecl) = equator(rad(sun), 0.0, eps)
        val apart = cos(rad(lat)) * cos(rad(lon - sun))
        val i = atan2(sunKm * sqrt(1 - apart * apart), km - sunKm * apart)
        return Place(lon, lat, km, ra, decl, turn(lon - sun), (1 + cos(i)) / 2, sRa, sDecl)
    }

    /** The next new moon, quarter or full moon after [utcMs], to within about two minutes. */
    fun next(utcMs: Long): Pair<Phase, Long> {
        val e = at(utcMs).elongation; val quarter = floor(e / 90).toInt() + 1
        var ms = utcMs + ((quarter * 90 - e) * MS_PER_DEGREE).toLong()
        repeat(12) { ms += (half(quarter * 90 - at(ms).elongation) * MS_PER_DEGREE).toLong() }
        // Asked at the very moment of one, rounding can find the same one again: then it's the one after.
        return if (ms <= utcMs) next(utcMs + 3_600_000) else Phase.entries[quarter % 4 * 2] to ms
    }

    /** The phase's name on a local date, as calendars give it: a new, half or full moon only on the date it falls. The date runs from [fromMs] to [toMs]. */
    fun phase(fromMs: Long, toMs: Long): Phase {
        val (p, ms) = next(fromMs - 1)
        return if (ms < toMs) p else Phase.entries[floor(at(fromMs).elongation / 90).toInt() * 2 + 1]
    }

    /** From [fromMs] to [toMs], usually local midnight to midnight, at [lat], [lon] (north and east positive): the first rise and the first set, over a flat horizon. */
    fun riseSet(fromMs: Long, toMs: Long, lat: Double, lon: Double): RiseSet {
        var rise: Long? = null; var set: Long? = null
        fun found(a: Long, b: Long, upAtB: Boolean) {
            if ((if (upAtB) rise else set) != null) return
            var lo = a; var hi = b
            while (hi - lo > 1000) { val mid = (lo + hi) / 2; if ((above(mid, lat, lon) > 0) == upAtB) hi = mid else lo = mid }
            if (upAtB) rise = hi else set = hi
        }
        var t0 = fromMs - STEP; var y0 = above(t0, lat, lon); var t1 = fromMs; var y1 = above(t1, lat, lon); val up = y1 > 0
        while (t1 < toMs) {
            val t2 = minOf(t1 + STEP, toMs); val y2 = above(t2, lat, lon)
            // Near the poles it can come up and go again between two looks: then look at the turn itself.
            val turned = if (t2 - t1 == STEP && y1 != 0.0 && (y1 - y0) * (y1 - y2) > 0) (t1 + STEP * 0.5 * (y0 - y2) / (y0 - 2 * y1 + y2)).toLong() else 0L
            if (turned in t1 + 1 until t2 && (y1 > 0) == (y2 > 0) && (above(turned, lat, lon) > 0) != (y1 > 0)) { found(t1, turned, y1 <= 0); found(turned, t2, y1 > 0) }
            else if ((y1 > 0) != (y2 > 0)) found(t1, t2, y2 > 0)
            t0 = t1; y0 = y1; t1 = t2; y1 = y2
        }
        return RiseSet(rise, set, up)
    }

    /** Degrees of the moon's upper edge above the horizon, with the air's usual bending. */
    fun above(utcMs: Long, lat: Double, lon: Double): Double {
        val p = at(utcMs)
        val h = rad(sidereal(utcMs) + lon - p.ra); val phi = rad(lat); val dec = rad(p.decl)
        val altitude = deg(asin(sin(phi) * sin(dec) + cos(phi) * cos(dec) * cos(h)))
        return altitude - (0.7275 * deg(asin(6378.14 / p.km)) - 0.5667)
    }

    /**
     * Which way the lit side faces, as you see it looking up from [lat], [lon]: degrees clockwise from straight up, so 90 is to the right. The same moon is lit
     * on the right in Vancouver and on the left in Sydney, and lies on its back near the equator.
     */
    fun litSide(utcMs: Long, lat: Double, lon: Double): Double {
        val p = at(utcMs)
        val a = rad(p.sunRa - p.ra); val d0 = rad(p.sunDecl); val d = rad(p.decl)
        val fromNorth = atan2(cos(d0) * sin(a), sin(d0) * cos(d) - cos(d0) * sin(d) * cos(a))   // towards the east, which is left with north up
        return turn(-deg(fromNorth - zenith(utcMs, p, lat, lon)))
    }
    private fun zenith(utcMs: Long, p: Place, lat: Double, lon: Double): Double {
        val h = rad(sidereal(utcMs) + lon - p.ra); val phi = rad(lat); val d = rad(p.decl)
        return atan2(sin(h) * cos(phi), sin(phi) * cos(d) - cos(phi) * sin(d) * cos(h))
    }

    /**
     * How the ball itself is turned (Meeus, ch. 53; the small physical rocking, 0.04 degrees, is left out). [lat], [lon]: the spot on the moon that faces the Earth, never more than about 8 degrees
     * from 0, 0. [sunLat], [sunLon]: where the sun is overhead. [axis]: its north from the sky's north, towards the east. [north]: its north as seen from here, clockwise from straight up.
     */
    class Facing(val lat: Double, val lon: Double, val sunLat: Double, val sunLon: Double, val axis: Double, val north: Double)
    fun facing(utcMs: Long, lat: Double, lon: Double): Facing {
        val p = at(utcMs); val t = (utcMs / 86_400_000.0 + 2_440_587.5 + TT_AHEAD_S / 86_400 - 2_451_545.0) / 36_525
        val node = 125.0445479 - 1934.1362891 * t; val f = 93.2720950 + t * (483_202.0175233 - 0.0036539 * t); val tilt = rad(1.54242)
        fun spot(lo: Double, la: Double): Pair<Double, Double> {
            val w = rad(lo - node); val b = rad(la)
            return deg(asin(-sin(w) * cos(b) * sin(tilt) - sin(b) * cos(tilt))) to half(deg(atan2(sin(w) * cos(b) * cos(tilt) - sin(b) * sin(tilt), cos(w) * cos(b))) - f)
        }
        val (b, l) = spot(p.longitude, p.latitude); val sun = Sun.longitude(t); val k = p.km / Sun.distanceKm(t)
        val (sb, sl) = spot(sun + 180 + k * deg(1.0) * cos(rad(p.latitude)) * sin(rad(sun - p.longitude)), k * p.latitude)
        val eps = rad(23.439291 - 0.0130042 * t); val x = sin(tilt) * sin(rad(node)); val y = sin(tilt) * cos(rad(node)) * cos(eps) - cos(tilt) * sin(eps)
        val axis = deg(asin((sqrt(x * x + y * y) * cos(rad(p.ra) - atan2(x, y)) / cos(rad(b))).coerceIn(-1.0, 1.0)))
        return Facing(b, l, sb, sl, axis, turn(-(axis - deg(zenith(utcMs, p, lat, lon)))))
    }

    private fun sidereal(utcMs: Long): Double { val d = utcMs / 86_400_000.0 + 2_440_587.5 - 2_451_545.0; return turn(280.46061837 + 360.98564736629 * d) }
    private fun equator(lon: Double, lat: Double, eps: Double): Pair<Double, Double> =
        turn(deg(atan2(sin(lon) * cos(eps) - sin(lat) / cos(lat) * sin(eps), cos(lon)))) to deg(asin(sin(lat) * cos(eps) + cos(lat) * sin(eps) * sin(lon)))
    private fun rad(d: Double) = d * PI / 180
    private fun deg(r: Double) = r * 180 / PI
    private fun turn(d: Double) = d - 360 * floor(d / 360)
    private fun half(d: Double) = turn(d + 180) - 180

    private const val TT_AHEAD_S = 69.184           // the planets' time minus UTC, while there's no new leap second
    private const val STEP = 600_000L
    private const val MS_PER_DEGREE = 29.530588861 * 86_400_000 / 360

    /** D, M, M', F, then longitude (sin) in millionths of a degree and distance (cos) in metres. Table 47.A. */
    private val LR = intArrayOf(
        0, 0, 1, 0, 6288774, -20905355, 2, 0, -1, 0, 1274027, -3699111, 2, 0, 0, 0, 658314, -2955968, 0, 0, 2, 0, 213618, -569925,
        0, 1, 0, 0, -185116, 48888, 0, 0, 0, 2, -114332, -3149, 2, 0, -2, 0, 58793, 246158, 2, -1, -1, 0, 57066, -152138,
        2, 0, 1, 0, 53322, -170733, 2, -1, 0, 0, 45758, -204586, 0, 1, -1, 0, -40923, -129620, 1, 0, 0, 0, -34720, 108743,
        0, 1, 1, 0, -30383, 104755, 2, 0, 0, -2, 15327, 10321, 0, 0, 1, 2, -12528, 0, 0, 0, 1, -2, 10980, 79661,
        4, 0, -1, 0, 10675, -34782, 0, 0, 3, 0, 10034, -23210, 4, 0, -2, 0, 8548, -21636, 2, 1, -1, 0, -7888, 24208,
        2, 1, 0, 0, -6766, 30824, 1, 0, -1, 0, -5163, -8379, 1, 1, 0, 0, 4987, -16675, 2, -1, 1, 0, 4036, -12831,
        2, 0, 2, 0, 3994, -10445, 4, 0, 0, 0, 3861, -11650, 2, 0, -3, 0, 3665, 14403, 0, 1, -2, 0, -2689, -7003,
        2, 0, -1, 2, -2602, 0, 2, -1, -2, 0, 2390, 10056, 1, 0, 1, 0, -2348, 6322, 2, -2, 0, 0, 2236, -9884,
        0, 1, 2, 0, -2120, 5751, 0, 2, 0, 0, -2069, 0, 2, -2, -1, 0, 2048, -4950, 2, 0, 1, -2, -1773, 4130,
        2, 0, 0, 2, -1595, 0, 4, -1, -1, 0, 1215, -3958, 0, 0, 2, 2, -1110, 0, 3, 0, -1, 0, -892, 3258,
        2, 1, 1, 0, -810, 2616, 4, -1, -2, 0, 759, -1897, 0, 2, -1, 0, -713, -2117, 2, 2, -1, 0, -700, 2354,
        2, 1, -2, 0, 691, 0, 2, -1, 0, -2, 596, 0, 4, 0, 1, 0, 549, -1423, 0, 0, 4, 0, 537, -1117,
        4, -1, 0, 0, 520, -1571, 1, 0, -2, 0, -487, -1739, 2, 1, 0, -2, -399, 0, 0, 0, 2, -2, -381, -4421,
        1, 1, 1, 0, 351, 0, 3, 0, -2, 0, -340, 0, 4, 0, -3, 0, 330, 0, 2, -1, 2, 0, 327, 0,
        0, 2, 1, 0, -323, 1165, 1, 1, -1, 0, 299, 0, 2, 0, 3, 0, 294, 0, 2, 0, -1, -2, 0, 8752,
    )

    /** D, M, M', F, then latitude (sin) in millionths of a degree. Table 47.B. */
    private val B = intArrayOf(
        0, 0, 0, 1, 5128122, 0, 0, 1, 1, 280602, 0, 0, 1, -1, 277693, 2, 0, 0, -1, 173237, 2, 0, -1, 1, 55413, 2, 0, -1, -1, 46271,
        2, 0, 0, 1, 32573, 0, 0, 2, 1, 17198, 2, 0, 1, -1, 9266, 0, 0, 2, -1, 8822, 2, -1, 0, -1, 8216, 2, 0, -2, -1, 4324,
        2, 0, 1, 1, 4200, 2, 1, 0, -1, -3359, 2, -1, -1, 1, 2463, 2, -1, 0, 1, 2211, 2, -1, -1, -1, 2065, 0, 1, -1, -1, -1870,
        4, 0, -1, -1, 1828, 0, 1, 0, 1, -1794, 0, 0, 0, 3, -1749, 0, 1, -1, 1, -1565, 1, 0, 0, 1, -1491, 0, 1, 1, 1, -1475,
        0, 1, 1, -1, -1410, 0, 1, 0, -1, -1344, 1, 0, 0, -1, -1335, 0, 0, 3, 1, 1107, 4, 0, 0, -1, 1021, 4, 0, -1, 1, 833,
        0, 0, 1, -3, 777, 4, 0, -2, 1, 671, 2, 0, 0, -3, 607, 2, 0, 2, -1, 596, 2, -1, 1, -1, 491, 2, 0, -2, 1, -451,
        0, 0, 3, -1, 439, 2, 0, 2, 1, 422, 2, 0, -3, -1, 421, 2, 1, -1, 1, -366, 2, 1, 0, 1, -351, 4, 0, 0, 1, 331,
        2, -1, 1, 1, 315, 2, -2, 0, -1, 302, 0, 0, 1, 3, -283, 2, 1, 1, -1, -229, 1, 1, 0, -1, 223, 1, 1, 0, 1, 223,
        0, 1, -2, -1, -220, 2, 1, -1, -1, -220, 1, 0, 1, 1, -185, 2, -1, -2, -1, 181, 0, 1, 2, 1, -177, 4, 0, -2, -1, 176,
        4, -1, -1, -1, 166, 1, 0, 1, -1, -164, 4, 0, 1, -1, 132, 1, 0, -1, -1, -119, 4, -1, 0, -1, 115, 2, -2, 0, 1, 107,
    )
}
