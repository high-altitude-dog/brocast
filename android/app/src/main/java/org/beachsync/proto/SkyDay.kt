package org.beachsync.proto

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * What Home's Sky tile shows (BL-156, BL-158): the sun, the moon and, near a coast, the tide, for one moment and place. Everything is worked out on the phone.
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

        /** [exact]: [lat] and [lon] are the phone's own. A time zone's main city is near enough for the sun and moon, but not for a tide. */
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
