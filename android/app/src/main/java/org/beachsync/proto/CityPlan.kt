package org.beachsync.proto

/*
 * Which city the app names by the clock and draws the sun and moon for. British Columbia stayed on UTC−7, and a phone with older
 * zone data takes America/Vancouver for UTC−8, so people there set it to America/Edmonton: the zone's city isn't always the one here.
 * A city is one of [Sun.ZONES], by its zone id. It changes a name, the sun and the moon, and the tide while there is no position (user, 31 Dec 2026): never the clock's time.
 * Plain Kotlin, tested in simtest; ui/CityPick.kt reads the phone.
 */
object CityPlan {
    /** A city the listener chose, and the phone's zone id at the time. */
    class Pick(val city: String, val zone: String)

    /** "Buenos Aires" for America/Argentina/Buenos_Aires; null for a zone without a city. */
    fun name(id: String): String? = id.takeIf { '/' in it && !it.startsWith("Etc/") }?.substringAfterLast('/')?.replace('_', ' ')?.ifBlank { null }

    /** The picked city, while the phone's zone is still the one it was picked under. */
    fun held(phone: String, pick: Pick?): String? = pick?.takeIf { it.zone == phone }?.city

    private const val HOUR = 3_600_000
    /** A zone the app has no city for gives way only to a city this close. */
    private const val NEAR_KM = 100.0

    private fun km(a: Pair<Double, Double>, id: String) = Sun.place(id).let { JumboPlan.km(a.first, a.second, it.first, it.second) }
    private fun country(r: String?) = r?.takeIf { it.length == 2 && it.all(Char::isLetter) }

    /** Known cities no more than an hour from the phone's time now. [offset]: ms from UTC now, null when not known. */
    private fun sameTime(phone: String, offset: (String) -> Int?): List<String> {
        val mine = offset(phone) ?: return emptyList()
        return Sun.ZONES.keys.filter { id -> offset(id)?.let { Math.abs(it - mine) <= HOUR } == true }
    }

    /**
     * The city, as a zone id. [at]: the position, or null without one (or with satellites off). A position beats a pick; one that's
     * too far round the world for the phone's time is left alone.
     */
    fun city(phone: String, at: Pair<Double, Double>?, pick: Pick?, offset: (String) -> Int?, region: (String) -> String?): String {
        if (at == null) return held(phone, pick) ?: phone
        val mine = offset(phone) ?: return phone; val land = country(region(phone)) ?: return phone
        if (!SkyPlan.fits(mine, at.second)) return phone
        val near = sameTime(phone, offset).filter { region(it) == land }.minByOrNull { km(at, it) } ?: return phone
        return if (if (Sun.knows(phone)) km(at, near) < km(at, phone) else km(at, near) <= NEAR_KM) near else phone
    }

    /** The picker's cities, the phone's own zone apart: the same country first, then the rest, each by distance from the zone's city. */
    fun list(phone: String, offset: (String) -> Int?, region: (String) -> String?): List<String> {
        val from = Sun.place(phone); val land = country(region(phone))
        return sameTime(phone, offset).filter { it != phone }.sortedWith(compareBy({ land == null || region(it) != land }, { km(from, it) }))
    }

    /** Under the tide where the phone's own place isn't known: whose it is or what would give one, and the way to choose. */
    fun tide(city: String, picked: Boolean): Pair<String, String> =
        if (picked) "For ${name(city)}, the city you picked, until this phone knows its own place." to "Change" else "Pick a city and see its tide, or wait for a position: satellites give it, best near a window or outside. It stays on this phone." to "Pick your city"

    /** Under the sun and the moon where the phone's own place isn't known: whose sky it is, and what the way to choose says. */
    fun whose(city: String, picked: Boolean): Pair<String, String> {
        val name = name(city)?.takeIf { Sun.knows(city) }
        return when {
            name == null -> "Roughly, for your time zone." to "Pick your city"
            picked -> "For $name, the city you picked." to "Change"
            else -> "For $name, your time zone’s city." to "Not in $name? Pick your city"
        }
    }
}
