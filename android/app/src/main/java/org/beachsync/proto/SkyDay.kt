package org.beachsync.proto

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * What Home's Sun, Moon and Tide tiles show (BL-156, BL-158): the sun, the moon and, near a coast, the tide, for one moment and place. Everything is worked out on the phone.
 * Make one on a background thread, on the hour or as [until] passes, never every frame. Plain Kotlin, tested in simtest.
 */
class SkyDay(
    val sun: Sun.Day,
    val moon: Moon.Phase, val lit: Double, /** Degrees clockwise from straight up that the lit side faces, as seen from here. */ val litSide: Double,
    val moonUp: Boolean, val moonRiseMs: Long?, val moonSetMs: Long?, val nextPhase: Moon.Phase, val nextPhaseMs: Long,
    /** Null inland, with no position, or where [tideMixed]: the places around have different tides. */ val tide: Tide?, val tideMixed: Boolean,
    /** When something here is over: the next rise, set or turn, or the hour. */ val until: Long,
) {
    /** [turns]: the next highs and lows, at most [TURNS]. [curve]: the height every half hour of the local day, with where now falls on it, 0 to 1. */
    class Tide(val place: Tides.Place, val rising: Boolean, val turns: List<Tides.Turn>, val curve: DoubleArray, val now: Float)

    companion object {
        const val TURNS = 4

        /** [exact]: [lat] and [lon] are the phone's own, or the city the listener picked. A time zone's main city, which nobody chose, is near enough for the sun and moon, but not for a tide. */
        fun at(nowMs: Long, zone: ZoneId, lat: Double, lon: Double, exact: Boolean, tides: ByteArray?): SkyDay {
            val date = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val from = date.atStartOfDay(zone).toInstant().toEpochMilli(); val to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()   // 23 or 25 hours when the clocks change
            val sun = Sun.day(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), lat, lon)
            val ahead = Moon.riseSet(nowMs, nowMs + 25 * HOUR, lat, lon); val moon = Moon.at(nowMs); val (next, nextMs) = Moon.next(nowMs)
            val near = if (exact && tides != null) Tides.near(tides, lat, lon) else null
            val tide = near?.place?.let { p ->
                val turns = p.turns(nowMs, nowMs + 36 * HOUR).take(TURNS)
                if (turns.isEmpty()) null else Tide(p, turns[0].high, turns, p.heights(LongArray(((to - from) / HALF).toInt() + 1) { from + it * HALF }), ((nowMs - from).toFloat() / (to - from)))
            }
            val ends = listOfNotNull(ahead.riseMs, ahead.setMs, tide?.turns?.first()?.ms, (sun as? Sun.Day.Times)?.riseMs, (sun as? Sun.Day.Times)?.setMs, to, nowMs + HOUR)
            return SkyDay(sun, Moon.phase(from, to), moon.lit, Moon.litSide(nowMs, lat, lon), ahead.up, ahead.riseMs, ahead.setMs, next, nextMs, tide, near?.mixed == true, ends.filter { it > nowMs }.min())
        }
        private const val HOUR = 3_600_000L
        private const val HALF = HOUR / 2
    }
}

/** A tide's time as shown: rounded to 5 min, with "about" once it's surer than that only by luck. [clock] writes a time. */
fun tideTime(t: Tides.Turn, clock: (Long) -> String): String {
    val five = (t.ms + 150_000) / 300_000 * 300_000
    return if (t.within <= 15) clock(five) else "about ${clock(five)}"
}

/** The phone's own position, as Android last had it. In memory only: never logged, stored or sent. [accM]: how far out it may be. [seaM]: metres above the sea. [atMs]: when. */
class Spot(val lat: Double, val lon: Double, val accM: Float?, val seaM: Double?, val atMs: Long)

/** A sunrise or a sunset. */
class SunTurn(val ms: Long, val rise: Boolean)

/**
 * One day here, for the Sun, Moon and Tide tiles together: a [SkyDay] and the curves they draw. Made on a background thread, again as [until] passes. [exact]: made with the phone's own position,
 * else for a city: with a tide only where [picked], when the listener chose it (user, 31 Dec 2026).
 */
class SkyHere(
    val day: SkyDay, val zone: ZoneId, val lat: Double, val lon: Double, val exact: Boolean, val madeMs: Long, /** The local day. */ val fromMs: Long, val toMs: Long,
    /** The sun's degrees above the horizon every [STEP], from [PAD] steps before the day to [PAD] after it. */ val sun: FloatArray,
    /** The highest its middle stands today, in degrees, and when. */ val highest: Double, val highestMs: Long, /** The next two, however far off. */ val suns: List<SunTurn>, val water: Water?,
    /** The city by its zone id ([CityPlan]): whose sky it is where there is no position. The times stay [zone]'s. */ val city: String = zone.id, val picked: Boolean = false,
) {
    /** The water's height in metres every [STEP] from [fromMs]. */
    class Water(val fromMs: Long, val metres: DoubleArray) {
        fun at(ms: Long): Double { val x = ((ms - fromMs).toDouble() / STEP).coerceIn(0.0, metres.size - 1.0); val i = x.toInt().coerceAtMost(metres.size - 2); return metres[i] + (metres[i + 1] - metres[i]) * (x - i) }
    }
    val until: Long get() = minOf(day.until, suns.firstOrNull()?.ms ?: Long.MAX_VALUE)

    companion object {
        const val STEP = 900_000L
        const val PAD = 12
        private const val HOUR = 3_600_000L

        fun at(nowMs: Long, zone: ZoneId, spot: Spot?, tides: ByteArray?, city: String = zone.id, picked: Boolean = false): SkyHere {
            val (lat, lon) = if (spot != null) spot.lat to spot.lon else Sun.place(city)
            val day = SkyDay.at(nowMs, zone, lat, lon, spot != null || picked, tides); val date = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val from = date.atStartOfDay(zone).toInstant().toEpochMilli(); val to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val sun = FloatArray(((to - from) / STEP).toInt() + 1 + 2 * PAD) { Sun.above(from + (it - PAD) * STEP, lat, lon).toFloat() }
            val near = from + ((PAD until sun.size - PAD).maxBy { sun[it] } - PAD) * STEP; val top = (near - STEP..near + STEP step 60_000L).filter { it in from..to }.maxBy { Sun.above(it, lat, lon) }
            // Yesterday's sunset can come after midnight; near the poles the next one can be months away, and the first day with both can begin with the wrong one.
            val suns = ArrayList<SunTurn>(); var k = -1L; val up = Sun.above(nowMs, lat, lon) > 0
            while (k <= 1 || suns.size < 4 && k < 400) {
                (Sun.day(date.plusDays(k).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), lat, lon) as? Sun.Day.Times)?.let { d -> for (t in listOf(SunTurn(d.riseMs, true), SunTurn(d.setMs, false))) if (t.ms > nowMs) suns.add(t) }
                k++
            }
            val water = day.tide?.let { t -> val a = nowMs - 7 * HOUR; Water(a, t.place.heights(LongArray((27 * HOUR / STEP).toInt() + 1) { a + it * STEP })) }
            return SkyHere(day, zone, lat, lon, spot != null, nowMs, from, to, sun, Sun.above(top, lat, lon) - Sun.EDGE, top, suns.sortedBy { it.ms }.dropWhile { it.rise == up }.take(2), water, city, spot == null && picked)
        }
    }
}

/** One minute of it. [spot]: where the phone is, null when it isn't known or satellites are off. [sun], [moon]: degrees above the horizon. */
class SkyNow(val ms: Long, val here: SkyHere, val spot: Spot?, val sun: Float, val moon: Float, val lit: Double, /** As [SkyDay.litSide]. */ val litSide: Double) {
    companion object {
        fun at(ms: Long, h: SkyHere, spot: Spot?) = SkyNow(ms, h, spot, Sun.above(ms, h.lat, h.lon).toFloat(), Moon.above(ms, h.lat, h.lon).toFloat(), Moon.at(ms).lit, Moon.litSide(ms, h.lat, h.lon))
    }
}

/** What the Sun, Moon, Tide and Location tiles say, and the colours of the sky. An answer comes with the line under it. */
object SkyPlan {
    private const val DAY = 86_400_000L

    private val SKY = listOf(   // the sun's height, then the sky's colour behind the words, half way down and at the horizon
        -18f to intArrayOf(0x05080F, 0x070C18, 0x0A1322), -8f to intArrayOf(0x070C1C, 0x101B38, 0x23304F), -3f to intArrayOf(0x0B1430, 0x2A2F5C, 0x8A4A4E),
        1f to intArrayOf(0x10203F, 0x4A4A78, 0xE08A4E), 8f to intArrayOf(0x11325A, 0x3A6EA0, 0xE9B98A), 25f to intArrayOf(0x103A63, 0x2F7DB8, 0x9CCBE6),
    )
    /** The sky with the sun [up] degrees above the horizon: three colours, 0xRRGGBB. The first is always dark enough to read light words on. */
    fun sky(up: Float): IntArray {
        val i = SKY.indexOfLast { it.first <= up }; if (i < 0) return SKY.first().second; if (i == SKY.lastIndex) return SKY.last().second
        val (a, x) = SKY[i]; val (b, y) = SKY[i + 1]; val f = (up - a) / (b - a)
        return IntArray(3) { k -> var c = 0; for (s in intArrayOf(16, 8, 0)) { val p = x[k] shr s and 255; val q = y[k] shr s and 255; c = c or ((p + (q - p) * f).toInt() shl s) }; c }
    }

    fun inTime(ms: Long) = if (ms < 60_000) "in under a minute" else "in " + LookPlan.length(ms / 1000)

    /** [date] writes a day. */
    fun sun(n: SkyNow, clock: (Long) -> String, date: (Long) -> String): Pair<String, String> {
        val t = n.here.suns.firstOrNull { it.ms > n.ms } ?: return (if (n.sun > 0) "Up all day" else "No sun today") to ""
        return when {
            t.ms - n.ms < DAY -> "${if (t.rise) "Sunrise" else "Sunset"} ${clock(t.ms)}" to inTime(t.ms - n.ms)
            t.rise -> "No sun today" to "it rises again on ${date(t.ms)}"
            else -> "Up all day" to "it next sets on ${date(t.ms)}"
        }
    }
    fun daylight(d: Sun.Day): String = when (d) { is Sun.Day.Times -> LookPlan.length((d.setMs - d.riseMs) / 1000); Sun.Day.AlwaysUp -> "24 h"; Sun.Day.NeverUp -> "none" }

    fun moon(n: SkyNow, clock: (Long) -> String): Pair<String, String> {
        val d = n.here.day; val rise = d.moonRiseMs?.takeIf { it > n.ms }; val set = d.moonSetMs?.takeIf { it > n.ms }
        return d.moon.words to "${(n.lit * 100).let { Math.round(it) }} % lit, " + if (n.moon > 0) (if (set != null) "up until ${clock(set)}" else "up all day") else if (rise != null) "rises ${clock(rise)}" else "not up today"
    }

    /** [on]: satellites are allowed. Null under a tide's name: there's none, and why. */
    fun tide(n: SkyNow, on: Boolean, clock: (Long) -> String): Pair<String, String> {
        val t = n.here.day.tide?.turns?.firstOrNull { it.ms > n.ms }
        return when {
            t != null -> "${if (t.high) "High" else "Low"} tide ${tideTime(t, clock)}" to "${if (t.high) "rising" else "falling"}, ${inTime(t.ms - n.ms)}"
            n.here.picked -> if (n.here.day.tideMixed) "Not sure there" to "places near ${CityPlan.name(n.here.city)} have different tides" else "No tide there" to "none known within 25 km of ${CityPlan.name(n.here.city)}"
            !on -> "Satellites are off" to "a tide needs to know where you are"
            !n.here.exact -> "No position yet" to "a tide needs to know where you are"
            n.here.day.tideMixed -> "Not sure here" to "places close by have different tides"
            else -> "No tide here" to "none known within 25 km"
        }
    }
    const val TIDE_LIMITS = "Worked out from the moon and the sun. Wind can move the water too. For the beach, not for boats."

    /** The credit in a line, for a tile; the whole of it is one touch away. */
    fun credit(whole: String): String = when { "TICON-4" in whole -> "TICON-4, Hart-Davis and others, CC BY 4.0, via Neaps"; "Kartverket" in whole -> "Kartverket, CC BY 4.0, via Neaps"; else -> "Neaps tide database" }

    // -- Location --

    /** Whether a time zone [offsetMs] from UTC can be the one at [lon]: an old position from another continent isn't. */
    fun fits(offsetMs: Int, lon: Double): Boolean { val h = Math.abs(offsetMs / 3_600_000.0 - lon / 15); return minOf(h, 24 - h) <= 3.5 }

    /** The best name there is without a network. [cityKm]: how far the time zone's [city] is, null when that isn't known. [country]: the time zone's. [fits]: that zone can be the one here. */
    fun place(city: String?, cityKm: Double?, country: String?, fits: Boolean): Pair<String, String> = when {
        fits && city != null && cityKm != null && cityKm <= 50 -> "Near $city" to (country ?: "by your time zone")
        fits && country != null -> country to "about, by your time zone"
        else -> "On the map" to "this phone has no name for it"
    }

    /** Four decimals from a good position, two from a rough one: as much as it is worth. */
    fun coordinates(s: Spot): Pair<String, String> {
        val p = if (s.accM != null && s.accM < 100) "%.4f° %s" else "%.2f° %s"
        return p.format(java.util.Locale.ROOT, Math.abs(s.lat), if (s.lat < 0) "S" else "N") to p.format(java.util.Locale.ROOT, Math.abs(s.lon), if (s.lon < 0) "W" else "E")
    }
    fun sure(accM: Float?): String? = accM?.let { if (it < 995) "±${Math.ceil(it.toDouble()).toInt()} m" else "±%.1f km".format(java.util.Locale.ROOT, it / 1000) }
}
