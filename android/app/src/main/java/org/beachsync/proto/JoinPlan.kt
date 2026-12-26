package org.beachsync.proto

import kotlin.math.ceil
import kotlin.math.roundToInt

// Joining a station (hand-off 91 §4 and §6, BL-189): what the Music, Time and Sound rows say, and when the music can start. Plain Kotlin, tested in simtest.

/** WAITING: nothing is done about it until Listen is tapped. */
enum class JoinState { WAITING, BUSY, DONE, MISSING }
enum class JoinFix { OPEN_WIFI, USE_MOBILE, KEEP_TRYING, OTHER_STATIONS, USE_SATELLITES, PRECISE, VOLUME_UP }

/** [text] is the row, [figure] its number on the right, [more] and [fixes] what opens under it when something is missing. [holds]: Listen has to wait for it. */
class JoinRow(val state: JoinState, val text: String, val figure: String = "", val more: String = "", val fixes: List<JoinFix> = emptyList(), val holds: Boolean = true)

/** What the phone knows, looked at twice a second. */
class JoinFacts(
    val asked: Boolean,            // Listen was tapped, or it's the station this phone is on already
    val sinceS: Double,            // since then
    val online: Boolean, val wifi: Boolean,
    val found: Boolean,            // a phone or the station was reached
    val setList: Boolean, val aheadS: Long, val music: Boolean,   // music: enough to start is here
    val keepTrying: Boolean,
    val clock: ClockMode?, val clockMs: Double, val clockWaitS: Double,
    val satellites: Boolean,       // on, and allowed
    val approximate: Boolean,      // Android gave only an approximate location
    val sound: String, val volume: Int,                           // per cent
)

class JoinPlan(val music: JoinRow, val time: JoinRow, val sound: JoinRow) {
    /** Only missing music, or no time at all, keeps the music from starting: not a loose clock, nor the volume. */
    val ready get() = !music.holds && !time.holds && !sound.holds
    /** Something has a fix to offer, so the ring makes room for it. */
    val fixing get() = listOf(music, time, sound).any { it.state == JoinState.MISSING }
}

const val JOIN_START_S = 5L        // seconds of music that are enough to start (PearsEngine's first music)
private const val BLOCKED_S = 20.0
private const val NOBODY_S = 60.0
private const val LOOSE_MS = 40.0

fun joinPlan(f: JoinFacts) = JoinPlan(musicRow(f), timeRow(f), soundRow(f))

private fun musicRow(f: JoinFacts): JoinRow = when {
    f.music -> JoinRow(JoinState.DONE, "The music is here", holds = false)
    !f.online && !f.found -> JoinRow(JoinState.MISSING, "No internet here", more = "Join the Wi-Fi or hotspot of anyone already listening. The music comes from their phone.", fixes = listOf(JoinFix.OPEN_WIFI))
    !f.asked -> JoinRow(JoinState.WAITING, "Comes when you tap Listen")
    f.sinceS >= NOBODY_S && f.aheadS <= 0 -> JoinRow(JoinState.MISSING, "Nobody has this station's music right now", more = "It may be switched off. Brocast keeps looking.", fixes = listOf(JoinFix.OTHER_STATIONS))
    !f.found && f.sinceS >= BLOCKED_S && f.wifi && !f.keepTrying -> JoinRow(JoinState.MISSING, "This Wi-Fi may be keeping phones apart",
        more = "Guest and café Wi-Fi often does. Mobile data gets round it: about 1.2 MB a minute.", fixes = listOf(JoinFix.USE_MOBILE, JoinFix.KEEP_TRYING))
    !f.found -> JoinRow(JoinState.BUSY, "Finding the station")
    !f.setList -> JoinRow(JoinState.BUSY, "Getting the set list")
    else -> JoinRow(JoinState.BUSY, "Getting the music", "${(100 * f.aheadS / JOIN_START_S).coerceIn(0, 99)} %")
}

private fun timeRow(f: JoinFacts): JoinRow {
    val sat = if (f.approximate) listOf(JoinFix.PRECISE) else if (f.satellites) emptyList() else listOf(JoinFix.USE_SATELLITES)
    val approx = "Approximate isn't enough for satellite time. Change it to Precise in Android settings."
    if (f.clock == null) return when {
        f.approximate -> JoinRow(JoinState.MISSING, "No time yet", more = approx, fixes = sat)
        f.satellites -> JoinRow(JoinState.BUSY, "Looking for satellites", more = "Works best outdoors.")
        !f.online -> JoinRow(JoinState.MISSING, "No internet to take the time from", more = "Satellites can give it instead. Works best outdoors.", fixes = sat)
        f.clockWaitS >= BLOCKED_S -> JoinRow(JoinState.MISSING, "This network doesn't give the time", more = "Satellites can give it instead. Works best outdoors.", fixes = sat)
        else -> JoinRow(JoinState.BUSY, "Setting the clock")
    }
    val figure = "±${ceil(f.clockMs).toLong()} ms"
    if (f.clockMs > LOOSE_MS) return JoinRow(JoinState.MISSING, "Loose: you may hear an echo next to a friend", figure,
        if (f.approximate) approx else if (f.satellites) "It gets tighter as satellites come in. Works best outdoors." else "The connection is slow. Satellites fix it outdoors.", sat, holds = false)
    val from = when (f.clock) { ClockMode.GPS -> "From satellites"; ClockMode.NTP -> "From the internet"; ClockMode.PEER -> "From a phone nearby"; ClockMode.HOLD -> "Kept from a moment ago" }
    return JoinRow(JoinState.DONE, from, figure, holds = false)
}

private fun soundRow(f: JoinFacts): JoinRow =
    if (f.volume <= 0) JoinRow(JoinState.MISSING, "Volume is off", more = "You'd be in step, in silence.", fixes = listOf(JoinFix.VOLUME_UP), holds = false)
    else JoinRow(JoinState.DONE, "${f.sound}, volume ${f.volume} %", holds = false)

/** Under "You're in step": with how many, to within what, and how far sound goes in that time. [others] null: not known. Milliseconds are rounded up. */
fun inStepWords(others: Int?, ms: Double, count: (Int) -> String): Pair<String, String> {
    val within = if (ms.isNaN()) null else ceil(ms).toLong().coerceAtLeast(1)
    val who = when { others == null -> null; others <= 0 -> "You're the first one here."; others == 1 -> "with 1 phone"; else -> "with ${count(others)} phones" }
    val line = when {
        within == null -> who ?: ""
        who == null -> "to within $within ms"
        others!! <= 0 -> who
        else -> "$who, to within $within ms"
    }
    if (within == null) return line to ""
    val metres = within * 0.343
    return line to "In $within ms, sound travels about " + if (metres < 3) "${(metres * 100).roundToInt()} cm." else "${metres.roundToInt()} metres."
}
