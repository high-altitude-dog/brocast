package org.beachsync.proto

// Whether the station is on air, and how many listen, as far as this phone can tell (hand-off 73 §6). Plain Kotlin, tested in simtest.

/** LINKED: connected to it. HEARD: its heartbeat came lately, whoever passed it on. QUIET, AWAY: not for a while. OFF: it said it was stopping. UNKNOWN: it has no heartbeat. */
enum class OnAir { LINKED, HEARD, QUIET, AWAY, OFF, UNKNOWN }

/** [agoS]: since the newest heartbeat was due, null if that can't be known. [direct]: it came from the station itself. [backAtMs]: when it said it would be back. */
class StationAir(val state: OnAir, val agoS: Long? = null, val direct: Boolean = false, val backAtMs: Long? = null) {
    /** It counts as there: the music may come from listeners all the same. */
    val there get() = state == OnAir.LINKED || state == OnAir.HEARD || state == OnAir.QUIET
}

private const val HEARD_S = 180L   // a heartbeat is due every 121 s
private const val QUIET_S = 360L

/** [beatAgoS] is null for a station without a heartbeat, or while this phone can't tell an old one from a new one. */
fun stationAir(linked: Boolean, beatAgoS: Long?, direct: Boolean = false, off: Boolean = false, backAtMs: Long? = null) = when {
    off -> StationAir(OnAir.OFF, beatAgoS, direct, backAtMs)
    linked -> StationAir(OnAir.LINKED, beatAgoS, direct)
    beatAgoS == null -> StationAir(OnAir.UNKNOWN)
    beatAgoS <= HEARD_S -> StationAir(OnAir.HEARD, beatAgoS, direct)
    beatAgoS <= QUIET_S -> StationAir(OnAir.QUIET, beatAgoS, direct)
    else -> StationAir(OnAir.AWAY, beatAgoS, direct)
}

private fun ago(s: Long) = if (s < 90) "$s s" else if (s < 5400) "${(s + 30) / 60} min" else "${(s + 1800) / 3600} h"

/** One line for the station, or null when there's nothing to say. [clock] writes a time of day. */
fun airWords(a: StationAir, clock: (Long) -> String): String? = when (a.state) {
    OnAir.LINKED -> "on air · connected"
    OnAir.HEARD -> "on air · heard ${ago(a.agoS ?: 0)} ago" + if (a.direct) "" else ", through a listener"
    OnAir.QUIET -> "quiet · not heard for ${ago(a.agoS ?: 0)} · may be away"
    OnAir.AWAY -> "away · last heard ${ago(a.agoS ?: 0)} ago"
    OnAir.OFF -> "off for now" + (a.backAtMs?.let { " · back about ${clock(it)}" } ?: "")
    OnAir.UNKNOWN -> null
}

/** The count in words: [n] listeners with this phone among them. Exact below 10, where every one of them was seen. */
fun countWords(n: Int, approx: (Int) -> String): String = when {
    n <= 1 -> "Just you, seen from here"
    n < 10 -> "$n listening, seen from here"
    else -> "${approx(n)} listening · seen from here"
}

/** Where the true number most likely is, given the sketch's error (3.25%, twice that either way), and never fewer than those this phone knows of. Null: it's exact. */
fun countRange(n: Int, known: Int): IntRange? {
    if (n < 10) return null
    val lo = maxOf((n * 0.935).toInt(), known)
    return lo..maxOf(Math.ceil(n * 1.065).toInt(), lo)
}
