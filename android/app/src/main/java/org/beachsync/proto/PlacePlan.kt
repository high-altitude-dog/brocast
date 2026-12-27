package org.beachsync.proto

import kotlin.math.*

/*
 * Internet time by place (hand-off 93, BL-207): the last round's servers grouped into places, where each sits on the dial, and the page's
 * words. For the screens only: nothing here feeds the clock. Plain Kotlin, tested in simtest.
 */

/** One place: an operator in a city, with all its servers. [lat] and [lon] are NaN for one the listener added. */
class Place(val key: String, val city: String, val operator: String, val region: String, val lat: Double, val lon: Double, val hosts: List<String>) {
    val added get() = region.isEmpty()
}

fun placesOf(hosts: List<NtpHost>, added: List<String>): List<Place> {
    val site = siteKeys(hosts)
    return hosts.groupBy { site.getValue(it.host) }.map { (k, l) -> Place(k, l[0].city, l[0].operator, l[0].region, l[0].lat, l[0].lon, l.map { it.host }) } +
        added.filter { a -> hosts.none { it.host == a } }.map { Place(it, it, "Added by you", "", Double.NaN, Double.NaN, listOf(it)) }
}

/** What happened to a place in the last round, in the page's order. */
enum class PlaceFate(val words: String, val group: String) {
    USED("used", "used"),
    OFF("a little off the rest", "a little off the rest"),
    THIN("answered, too few to compare", "too few to compare"),
    DISAGREED("disagreed, left out", "disagreed"),
    NOT_PRIMARY("not a primary clock, left out", "not primary clocks"),
    TOO_SLOW("too slow, left out", "too slow"),
    SILENT("no answer", "no answer"),
}

/** A place and its last result. [rttNs] is -1 without an answer; [servers] are quickest first, silent ones last. */
class PlaceRow(val place: Place, val fate: PlaceFate, val rttNs: Long, val servers: List<NtpAsked>)

private fun fateOf(a: NtpAsked): PlaceFate? = when (a.outcome) {
    NtpOutcome.COUNTED -> PlaceFate.USED
    NtpOutcome.OUTVOTED -> when (a.fate) { NtpFate.REJECTED_BY_INTERSECTION -> PlaceFate.DISAGREED; NtpFate.REJECTED_THIN_ROUND -> PlaceFate.THIN; else -> PlaceFate.OFF }
    NtpOutcome.TOO_SLOW -> PlaceFate.TOO_SLOW
    NtpOutcome.NOT_STRATUM_1 -> PlaceFate.NOT_PRIMARY
    NtpOutcome.SILENT -> PlaceFate.SILENT
    NtpOutcome.SPARE -> null   // the server that counted speaks for the place
}

/** Quickest first, silent ones last. */
val byAnswer: Comparator<PlaceRow> = compareBy({ if (it.rttNs < 0) Long.MAX_VALUE else it.rttNs }, { it.place.key })

/** One row for every place that was asked: groups in [PlaceFate]'s order, quickest first in each. */
fun placeRows(places: List<Place>, asked: List<NtpAsked>): List<PlaceRow> {
    val by = asked.associateBy { it.host }
    return places.mapNotNull { p ->
        val s = p.hosts.mapNotNull { by[it] }
        val told = s.mapNotNull { a -> fateOf(a)?.let { it to a } }
        val (fate, a) = told.minWithOrNull(compareBy({ it.first }, { if (it.second.rttNs < 0) Long.MAX_VALUE else it.second.rttNs })) ?: return@mapNotNull null
        PlaceRow(p, fate, a.rttNs, s.sortedBy { if (it.rttNs < 0) Long.MAX_VALUE else it.rttNs })
    }.sortedWith(compareBy({ it.fate }, { if (it.rttNs < 0) Long.MAX_VALUE else it.rttNs }, { it.place.city }))
}

/** A round's outcomes with those of the servers that sat it out kept as they were ([resting]: NIST and NICT, asked at most every 256 s). */
fun carryOver(before: List<NtpAsked>, now: List<NtpAsked>, resting: Set<String>): List<NtpAsked> {
    val asked = now.mapTo(HashSet()) { it.host }
    return now + before.filter { it.host in resting && it.host !in asked }
}

/** The last round for the Internet time tile, shared by the idle clock's client and a run's. [method] is "none" when nothing answered; [kept]: servers that sat this round out. */
class RoundBoard(val seq: Int, val bootMs: Long, val method: String, val used: Int, val of: Int, val hosts: List<NtpAsked>, val kept: Set<String> = emptySet())
/** The round being asked now: [answered] fills as answers arrive (thread-safe). */
class RoundLive(val asked: List<String>, val answered: Set<String>)

/** The tile's two lines (§2, §5). [errMs]: internet time's own ± now; [clockMs]: that of the clock in charge; [nextMin]: minutes to the next round, null if only when needed. */
fun boardWords(b: RoundBoard?, asking: Pair<Int, Int>?, allPlaces: Int, netUp: Boolean, errMs: Double?, clockMs: Double?, ageMs: Long, nextMin: Int?): Pair<String, String> {
    fun pm(ms: Double) = "±${if (ms < 10) ceil(ms * 10) / 10 else ceil(ms)}".removeSuffix(".0") + " ms"
    if (asking != null || b == null) {
        val (n, of) = asking ?: (0 to allPlaces)
        return (if (n == 0) "Asking" else if (n == 1) "1 answer" else "$n answers") to if (of >= allPlaces) "asking all $allPlaces places" else "asking $of places"
    }
    return when {
        b.method == "none" -> "No answer" to when {
            netUp -> "This network may be blocking time servers."
            clockMs != null -> "No internet. Your clock runs on by itself, ${pm(clockMs)} by now."
            else -> "No internet, and no time from it yet."
        }
        b.of < MIN_REPLIES -> (if (b.of == 1) "Only 1 answer" else "Only ${b.of} answers") to "Too few to be sure. " + when (nextMin) { null -> "It asks again when the clock needs it."; 0, 1 -> "It asks again in a minute."; else -> "It asks again in $nextMin minutes." }
        else -> {
            val age = ageMs / 60_000
            val ago = when { age < 1 -> "just now"; age < 60 -> "$age min ago"; else -> "${age / 60} h ago" }
            (if (b.method == "mean") "They don't agree" else if (b.used == 1) "1 place agrees" else "${b.used} places agree") to (if (b.method == "mean") "The middle ones are used, " else "to within ") + (errMs?.let { pm(it) + ", " } ?: "") + ago
        }
    }
}

// The dial

/** Compass bearing from one point to another, degrees clockwise from north. */
fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val a = Math.toRadians(lat1); val b = Math.toRadians(lat2); val d = Math.toRadians(lon2 - lon1)
    return (Math.toDegrees(atan2(sin(d) * cos(b), cos(a) * sin(b) - sin(a) * cos(b) * cos(d))) + 360) % 360
}

/** Roughly where this phone is, without asking it: the middle of the three quickest places, weighted by 1/ms². Null with no answers. Never stored or logged. */
fun roughlyHere(rows: List<PlaceRow>): Pair<Double, Double>? {
    val near = rows.filter { it.rttNs > 0 && !it.place.lat.isNaN() }.sortedBy { it.rttNs }.take(3)
    if (near.isEmpty()) return null
    var x = 0.0; var y = 0.0; var z = 0.0
    for (r in near) {
        val ms = r.rttNs / 1e6; val w = 1 / (ms * ms); val la = Math.toRadians(r.place.lat); val lo = Math.toRadians(r.place.lon)
        x += w * cos(la) * cos(lo); y += w * cos(la) * sin(lo); z += w * sin(la)
    }
    return Math.toDegrees(atan2(z, hypot(x, y))) to Math.toDegrees(atan2(y, x))
}

const val DIAL_MS = 250.0
fun dialRadius(ms: Double) = sqrt((ms / DIAL_MS).coerceIn(0.0, 1.0))

/** Where a place is drawn: [x] right and [y] down from the middle, in the dial's units; [r] the dot's radius. On the rim: too slow. [deg] is the true bearing. */
class DialSpot(val row: PlaceRow, var x: Double, var y: Double, val r: Double, val deg: Double)

/**
 * The dial's dots, nearest first, silent ones last (their ticks sit outside the rim, at [DialSpot.deg]). Distance is the round trip, direction the bearing. [rim]: the 250 ms
 * ring's radius; touching dots are nudged apart to [gap], and kept off the phone in the middle ([core]). Places without coordinates aren't on it.
 */
fun dialSpots(rows: List<PlaceRow>, here: Pair<Double, Double>, rim: Double, dot: Double = 2.7, extra: Double = 0.55, gap: Double = 2.4, core: Double = 9.0): List<DialSpot> {
    val spots = rows.filter { !it.place.lat.isNaN() }.map { row ->
        val deg = bearingDeg(here.first, here.second, row.place.lat, row.place.lon); val a = Math.toRadians(deg)
        val d = if (row.fate == PlaceFate.TOO_SLOW || row.rttNs < 0) rim else rim * dialRadius(row.rttNs / 1e6)
        DialSpot(row, d * sin(a), -d * cos(a), dot + extra * (row.servers.size - 1), deg)
    }.sortedWith { a, b -> byAnswer.compare(a.row, b.row) }
    val dots = spots.filter { it.row.fate != PlaceFate.SILENT }
    for (pass in 0 until 200) {
        var moved = false
        for (i in dots.indices) for (j in i + 1 until dots.size) {
            val a = dots[i]; val b = dots[j]
            var dx = b.x - a.x; var dy = b.y - a.y; var d = hypot(dx, dy)
            val want = a.r + b.r + gap
            if (d >= want - 1e-3) continue
            if (d < 1e-6) { dx = cos(i + j * 2.4); dy = sin(i + j * 2.4); d = 1.0; } // the very same spot: any direction, always the same one
            val push = (want - hypot(b.x - a.x, b.y - a.y)) / 2
            a.x -= dx / d * push; a.y -= dy / d * push; b.x += dx / d * push; b.y += dy / d * push
            moved = true
        }
        for (s in dots) {
            val d = hypot(s.x, s.y)
            if (s.row.fate == PlaceFate.TOO_SLOW) { if (d > 1e-6 && abs(d - rim) > 1e-3) { s.x *= rim / d; s.y *= rim / d; moved = true } }
            else if (d < core + s.r) { val a = Math.toRadians(s.deg); val k = core + s.r; if (d > 1e-6) { s.x *= k / d; s.y *= k / d } else { s.x = k * sin(a); s.y = -k * cos(a) }; moved = true }
            else if (d > rim - s.r) { s.x *= (rim - s.r) / d; s.y *= (rim - s.r) / d }
        }
        if (!moved) break
    }
    return spots
}

/** Where a silent place's tick starts, just outside the rim: its true direction. */
fun rimPoint(deg: Double, r: Double): Pair<Double, Double> = Math.toRadians(deg).let { r * sin(it) to -r * cos(it) }

/** The spot nearest to a touch: a silent place counts at its tick. */
fun spotAt(spots: List<DialSpot>, x: Double, y: Double, tick: Double): Int = spots.indices.minByOrNull { i ->
    val s = spots[i]; if (s.row.fate == PlaceFate.SILENT) rimPoint(s.deg, tick).let { hypot(it.first - x, it.second - y) } else hypot(s.x - x, s.y - y)
} ?: -1

/** The replay's ring (§3): how far out it is [t] seconds in, in ms of round trip; 250 ms of answers take [REPLAY_S]. */
const val REPLAY_S = 1.7
fun replayMs(t: Double) = DIAL_MS * (t / REPLAY_S).coerceIn(0.0, 1.0).pow(1.35)

// Choose

/** Pick 12 for me (§4): evenly spread over the places that [answered] (with their round trips), so some are near and some far. */
fun pickSpread(answered: List<Pair<Place, Long>>, n: Int = 12): List<Place> {
    val ok = answered.sortedBy { it.second }.map { it.first }
    return if (ok.size <= n) ok else (0 until n).map { ok[(it * (ok.size - 1.0) / (n - 1)).roundToInt()] }
}

/** The answer to Check and add (§4), and whether it can be added. [apartMs]: its time against this phone's, null if there's nothing to compare it with; [slackMs]: how far apart they could honestly be. */
fun checkWords(p: HostProbe, apartMs: Double?, slackMs: Double): Pair<String, Boolean> = when {
    p.dnsFailed -> "Can't find that name. Check the spelling, or your connection." to false
    !p.answered -> "No answer from it." to false
    p.stratum != 1 -> "It answered, but it isn't a primary time server." to false
    apartMs != null && abs(apartMs) > slackMs -> "It answered, but its time is ${abs(apartMs).let { if (it >= 1000) "${(it / 100).roundToLong() / 10.0} s" else "${it.roundToLong()} ms" }} off." to false
    else -> "It answered in ${(p.rttNs / 1e6).roundToLong()} ms" + (if (apartMs != null) " and keeps good time." else ".") to true
}
