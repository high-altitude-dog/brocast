package org.beachsync.proto

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One message of the station's Keet room, as the station passed it on (pears/engine/talk.js, which cleans and limits it). [by] is empty for somebody without a name. */
data class Spoken(val s: Long, val atS: Long, val by: String, val text: String, val edited: Boolean = false)

/** The station's conversation, oldest first. */
class Talk(val changedMs: Long, val messages: List<Spoken>)

/** A line of the chat page: a day, or a message. [head]: with its name and time over it, which a run of messages by one person has once. */
sealed interface TalkRow { val key: String }
class TalkDay(val text: String, override val key: String) : TalkRow
class TalkLine(val said: Spoken, val head: Boolean) : TalkRow { override val key get() = "s${said.s}" }

/** The station's Keet conversation, read in Brocast (user, 1 Jan 2027). Plain Kotlin, tested in simtest; ui/TalkPage.kt draws it. */
object TalkPlan {
    const val JOIN = "Join in Keet"
    const val GET = "Get Keet to join in"
    const val NOTE = "From the station’s room in Keet. What you write there shows here, for everyone listening."
    const val NO_ROOM = "From the station’s room in Keet. The station gave no link to join it."
    const val QUIET = "Nobody has said anything yet"
    private const val RUN_S = 300

    fun by(name: String) = name.ifEmpty { "Someone" }
    fun join(installed: Boolean) = if (installed) JOIN else GET
    /** Brocast shows the conversation itself once the station has passed any of it on. */
    fun readable(t: Talk?) = !t?.messages.isNullOrEmpty()

    fun rows(all: List<Spoken>, nowMs: Long, zone: ZoneId): List<TalkRow> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate(); val out = ArrayList<TalkRow>(); var day: LocalDate? = null; var last: Spoken? = null
        for (m in all) {
            val d = Instant.ofEpochSecond(m.atS).atZone(zone).toLocalDate()
            if (d != day) { out += TalkDay(day(d, today), "d${m.s}"); day = d; last = null }
            out += TalkLine(m, last.let { it == null || it.by != m.by || m.by.isEmpty() || m.atS - it.atS !in 0..RUN_S })
            last = m
        }
        return out
    }

    fun day(d: LocalDate, today: LocalDate): String = when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> DateTimeFormatter.ofPattern(if (d.year == today.year) "EEE d MMM" else "d MMM yyyy", Locale.ENGLISH).format(d)
    }
    fun time(atS: Long, zone: ZoneId): String = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).format(Instant.ofEpochSecond(atS).atZone(zone))
}
