package org.beachsync.proto

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.tan

/** The Sun tile's rules (BL-285): a day to drag the sun through. What the light is called, how long a shadow is, and the year's two outermost days. Plain Kotlin, tested in simtest. */
object SunPlan {
    /** What the light is called with the sun's upper edge [up] degrees above the horizon. */
    fun light(up: Double, rising: Boolean): String = when { up > 6 -> "daylight"; up > 0 -> "golden hour"; up > -6 -> if (rising) "dawn" else "dusk"; up > -18 -> if (rising) "first light" else "last light"; else -> "night" }
    private val POINTS = listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")
    fun point(azimuth: Double) = POINTS[Math.floorMod((azimuth / 45).roundToInt(), 8)]

    /** The title and the line under it for the moment [ms]. */
    fun says(ms: Long, lat: Double, lon: Double, clock: (Long) -> String): Pair<String, String> {
        val up = Sun.above(ms, lat, lon); val high = (up - Sun.EDGE).roundToInt(); val where = point(Sun.azimuth(ms, lat, lon))
        return "${clock(ms)}, ${light(up, rising(ms, lat, lon))}" to if (up <= 0) "the sun is ${maxOf(1, -high)}° below the horizon" else "the sun is ${maxOf(0, high)}° up, in the $where"
    }
    fun rising(ms: Long, lat: Double, lon: Double) = Sun.above(ms + 60_000, lat, lon) >= Sun.above(ms - 60_000, lat, lon)

    /** What that light does, in a sentence. */
    fun does(ms: Long, lat: Double, lon: Double): String {
        val up = Sun.above(ms, lat, lon) - Sun.EDGE
        return when {
            up > 3 -> { val k = 1 / tan(Math.toRadians(up)); "Your shadow is ${if (k < 0.1) "right under you" else if (k < 0.95) "${(k * 100 / 5).roundToInt() * 5} % of your height" else if (k < 1.05) "as long as you are tall" else "%.1f times your height".format(java.util.Locale.ROOT, k)}." }
            up > -Sun.EDGE -> "The light comes through so much air that only the warm colours are left."
            up > -6 -> "The sun is gone, but it still lights the air high above you."
            up > -18 -> "The brightest stars are out. The sky isn't fully dark yet."
            else -> "As dark as it gets. The sun is on the other side of the Earth."
        }
    }

    /** The city, of those the app knows, where the sun stands highest at [ms], and how high. */
    fun overhead(ms: Long): Pair<String, Int>? = Sun.ZONES.entries.maxByOrNull { Sun.above(ms, it.value.first, it.value.second) }?.let { e -> CityPlan.name(e.key)?.let { it to (Sun.above(ms, e.value.first, e.value.second) - Sun.EDGE).roundToInt() } }

    /** One of the year's two outermost days: the sun's height every [SkyHere.STEP] from midnight to midnight there. */
    class Day(val date: LocalDate, val up: FloatArray) { val highest = up.max() - Sun.EDGE.toFloat() }
    fun outermost(nowMs: Long, zone: ZoneId, lat: Double, lon: Double): List<Day> = Instant.ofEpochMilli(nowMs).atZone(zone).year.let { y -> listOf(LocalDate.of(y, 6, 21), LocalDate.of(y, 12, 21)) }
        .map { d -> val from = d.atStartOfDay(zone).toInstant().toEpochMilli(); Day(d, FloatArray((86_400_000L / SkyHere.STEP).toInt() + 1) { Sun.above(from + it * SkyHere.STEP, lat, lon).toFloat() }) }
}
