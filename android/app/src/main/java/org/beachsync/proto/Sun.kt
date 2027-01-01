package org.beachsync.proto

import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Sunrise and sunset for a place and day (hand-off 52), from NOAA's solar calculator (Meeus' low-precision sun, Julian centuries),
 * evaluated at the moment of each event rather than once per day: well within a minute between ±60° latitude, worked out on the phone
 * with no network. Plain Kotlin.
 * BL-154 (8 Dec 2026): the old fractional-year formulas, taken once at 00:00 UTC, were up to ~3 min out, and the no-position fallback
 * put every zone not in [ZONES] (Vancouver among them) at 40° N on the zone's raw offset: up to ~1¾ h out.
 */
object Sun {
    sealed class Day {
        /** Sunrise and sunset as UTC ms. */
        class Times(val riseMs: Long, val setMs: Long) : Day()
        object AlwaysUp : Day()
        object NeverUp : Day()
    }

    /**
     * [dayStartUtcMs]: 00:00 UTC on the local calendar date wanted (LocalDate.atStartOfDay(UTC)), not local midnight as an instant;
     * [lat], [lon] in degrees (north and east positive, so the Americas are negative). Times may fall on the UTC day before or after.
     */
    fun day(dayStartUtcMs: Long, lat: Double, lon: Double): Day {
        val rise = event(dayStartUtcMs, lat, lon, +1) ?: return polar(dayStartUtcMs, lat, lon)
        val set = event(dayStartUtcMs, lat, lon, -1) ?: return polar(dayStartUtcMs, lat, lon)
        return Day.Times(dayStartUtcMs + (rise * 60_000).toLong(), dayStartUtcMs + (set * 60_000).toLong())
    }

    private fun polar(dayStartUtcMs: Long, lat: Double, lon: Double): Day {
        val (decl, _) = position(julian(dayStartUtcMs, 720 - 4 * lon))
        return if (hourAngleCos(lat, decl) > 1) Day.NeverUp else Day.AlwaysUp
    }

    /** Minutes after [dayStartUtcMs] of sunrise ([sign] +1) or sunset (-1), refined at the event time; null if the sun doesn't cross. */
    private fun event(dayStartUtcMs: Long, lat: Double, lon: Double, sign: Int): Double? {
        var t = 720 - 4 * lon
        repeat(4) {
            val (decl, eqTime) = position(julian(dayStartUtcMs, t))
            val x = hourAngleCos(lat, decl)
            if (x > 1 || x < -1) return null
            t = 720 - 4 * (lon + sign * Math.toDegrees(acos(x))) - eqTime
        }
        return t
    }

    /** Degrees of the sun's upper edge above the horizon at [lat], [lon], with the air's usual bending: nothing at the very moment [day] gives for its rise and set. Its middle stands [EDGE] lower. */
    fun above(utcMs: Long, lat: Double, lon: Double): Double {
        val (decl, eqTime) = position(utcMs / 86_400_000.0 + 2_440_587.5)
        val hour = Math.toRadians(Math.floorMod(utcMs, 86_400_000L) / 240_000.0 + eqTime / 4 + lon - 180); val phi = Math.toRadians(lat); val d = Math.toRadians(decl)
        return Math.toDegrees(asin((sin(phi) * sin(d) + cos(phi) * cos(d) * cos(hour)).coerceIn(-1.0, 1.0))) + EDGE
    }
    const val EDGE = 0.833

    /** Which way the sun is from [lat], [lon]: degrees clockwise from north. */
    fun azimuth(utcMs: Long, lat: Double, lon: Double): Double {
        val (decl, eqTime) = position(utcMs / 86_400_000.0 + 2_440_587.5)
        val hour = Math.toRadians(Math.floorMod(utcMs, 86_400_000L) / 240_000.0 + eqTime / 4 + lon - 180); val phi = Math.toRadians(lat); val d = Math.toRadians(decl)
        return (Math.toDegrees(kotlin.math.atan2(-sin(hour) * cos(d), sin(d) * cos(phi) - cos(d) * sin(phi) * cos(hour))) + 360) % 360
    }

    private fun julian(dayStartUtcMs: Long, minutes: Double) = (dayStartUtcMs + minutes * 60_000) / 86_400_000.0 + 2_440_587.5

    /** Cosine of the hour angle at which the sun's centre is 90.833° from the zenith (refraction + half the disc). */
    private fun hourAngleCos(lat: Double, declDeg: Double): Double {
        val phi = Math.toRadians(lat); val d = Math.toRadians(declDeg)
        return (cos(Math.toRadians(90.833)) - sin(phi) * sin(d)) / (cos(phi) * cos(d))
    }

    /** Solar declination (degrees) and equation of time (minutes) at Julian day [jd]. */
    private fun position(jd: Double): Pair<Double, Double> {
        val t = (jd - 2_451_545.0) / 36_525.0
        val l0 = (280.46646 + t * (36_000.76983 + t * 0.0003032)) % 360.0
        val m = anomaly(t)
        val e = eccentricity(t)
        val omega = Math.toRadians(125.04 - 1934.136 * t)
        val lambda = Math.toRadians(longitude(t))
        val eps0 = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
        val eps = Math.toRadians(eps0 + 0.00256 * cos(omega))
        val decl = Math.toDegrees(asin(sin(eps) * sin(lambda)))
        val y = tan(eps / 2) * tan(eps / 2)
        val l = Math.toRadians(l0)
        val eqTime = 4 * Math.toDegrees(y * sin(2 * l) - 2 * e * sin(m) + 4 * e * y * sin(m) * cos(2 * l) - 0.5 * y * y * sin(4 * l) - 1.25 * e * e * sin(2 * m))
        return decl to eqTime
    }

    /** Where the sun appears along its yearly path, in degrees (not folded into 0 to 360), [t] Julian centuries from 2000. Within 0.01°. */
    fun longitude(t: Double): Double =
        280.46646 + t * (36_000.76983 + t * 0.0003032) + centre(t) - 0.00569 - 0.00478 * sin(Math.toRadians(125.04 - 1934.136 * t))
    fun distanceKm(t: Double): Double {
        val e = eccentricity(t)
        return 149_597_870.7 * 1.000001018 * (1 - e * e) / (1 + e * cos(anomaly(t) + Math.toRadians(centre(t))))
    }
    private fun anomaly(t: Double) = Math.toRadians(357.52911 + t * (35_999.05029 - 0.0001537 * t))
    private fun eccentricity(t: Double) = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
    private fun centre(t: Double): Double {
        val m = anomaly(t)
        return sin(m) * (1.914602 - t * (0.004817 + 0.000014 * t)) + sin(2 * m) * (0.019993 - 0.000101 * t) + sin(3 * m) * 0.000289
    }

    /** A rough place for a time zone when the phone has no position: its main city if known, else the zone's offset as longitude. */
    fun zonePlace(zone: java.util.TimeZone): Pair<Double, Double> = ZONES[zone.id] ?: (40.0 to zone.rawOffset / 3_600_000.0 * 15.0)

    /** [zonePlace] by the zone's id. */
    fun place(id: String): Pair<Double, Double> = ZONES[id] ?: zonePlace(java.util.TimeZone.getTimeZone(id))

    /** Whether [zonePlace] is that zone's own city, and not a guess from its offset. */
    fun knows(zone: String) = zone in ZONES

    val ZONES: Map<String, Pair<Double, Double>> = mapOf(
        "Europe/London" to (51.5 to -0.13), "Europe/Paris" to (48.86 to 2.35), "Europe/Berlin" to (52.52 to 13.4), "Europe/Madrid" to (40.42 to -3.7),
        "Europe/Rome" to (41.9 to 12.5), "Europe/Amsterdam" to (52.37 to 4.9), "Europe/Lisbon" to (38.72 to -9.14), "Europe/Athens" to (37.98 to 23.73),
        "America/New_York" to (40.71 to -74.0), "America/Chicago" to (41.88 to -87.63), "America/Denver" to (39.74 to -104.99),
        "America/Los_Angeles" to (34.05 to -118.24), "America/Lima" to (-12.05 to -77.04), "America/Bogota" to (4.71 to -74.07),
        "America/Mexico_City" to (19.43 to -99.13), "America/Sao_Paulo" to (-23.55 to -46.63), "America/Argentina/Buenos_Aires" to (-34.6 to -58.38),
        "Asia/Tokyo" to (35.68 to 139.69), "Asia/Kolkata" to (28.61 to 77.21), "Asia/Bangkok" to (13.76 to 100.5), "Asia/Dubai" to (25.2 to 55.27),
        "Asia/Singapore" to (1.35 to 103.82), "Australia/Sydney" to (-33.87 to 151.21), "Africa/Johannesburg" to (-26.2 to 28.05),
        "Africa/Lagos" to (6.52 to 3.38), "Africa/Cairo" to (30.04 to 31.24),
        // BL-154: zones missing here fell back to 40° N on the raw offset (Vancouver: up to ~1¾ h out once BC stayed on UTC-7).
        "America/Vancouver" to (49.28 to -123.12), "America/Toronto" to (43.65 to -79.38), "America/Montreal" to (45.5 to -73.57),
        "America/Edmonton" to (53.55 to -113.49), "America/Winnipeg" to (49.9 to -97.14), "America/Halifax" to (44.65 to -63.57),
        "America/St_Johns" to (47.56 to -52.71), "America/Phoenix" to (33.45 to -112.07), "America/Anchorage" to (61.22 to -149.9),
        "Pacific/Honolulu" to (21.31 to -157.86), "America/La_Paz" to (-16.49 to -68.12), "America/Santiago" to (-33.45 to -70.67),
        "America/Caracas" to (10.48 to -66.9), "America/Guayaquil" to (-2.19 to -79.89), "America/Havana" to (23.11 to -82.37),
        "America/Panama" to (8.98 to -79.52), "America/Montevideo" to (-34.9 to -56.16), "America/Asuncion" to (-25.26 to -57.58),
        "Europe/Dublin" to (53.35 to -6.26), "Europe/Brussels" to (50.85 to 4.35), "Europe/Vienna" to (48.21 to 16.37),
        "Europe/Zurich" to (47.37 to 8.54), "Europe/Prague" to (50.08 to 14.44), "Europe/Warsaw" to (52.23 to 21.01),
        "Europe/Stockholm" to (59.33 to 18.07), "Europe/Oslo" to (59.91 to 10.75), "Europe/Copenhagen" to (55.68 to 12.57),
        "Europe/Helsinki" to (60.17 to 24.94), "Europe/Istanbul" to (41.01 to 28.98), "Europe/Moscow" to (55.76 to 37.62),
        "Europe/Kyiv" to (50.45 to 30.52), "Europe/Bucharest" to (44.43 to 26.1), "Atlantic/Reykjavik" to (64.15 to -21.94),
        "Asia/Shanghai" to (31.23 to 121.47), "Asia/Hong_Kong" to (22.32 to 114.17), "Asia/Seoul" to (37.57 to 126.98),
        "Asia/Manila" to (14.6 to 120.98), "Asia/Jakarta" to (-6.21 to 106.85), "Asia/Kuala_Lumpur" to (3.14 to 101.69),
        "Asia/Ho_Chi_Minh" to (10.82 to 106.63), "Asia/Karachi" to (24.86 to 67.0), "Asia/Dhaka" to (23.81 to 90.41),
        "Asia/Jerusalem" to (31.77 to 35.21), "Asia/Riyadh" to (24.71 to 46.68), "Asia/Tehran" to (35.69 to 51.39),
        "Australia/Melbourne" to (-37.81 to 144.96), "Australia/Brisbane" to (-27.47 to 153.03), "Australia/Perth" to (-31.95 to 115.86),
        "Australia/Adelaide" to (-34.93 to 138.6), "Pacific/Auckland" to (-36.85 to 174.76), "Africa/Nairobi" to (-1.29 to 36.82),
        "Africa/Casablanca" to (33.57 to -7.59), "Africa/Accra" to (5.6 to -0.19),
    )
}
