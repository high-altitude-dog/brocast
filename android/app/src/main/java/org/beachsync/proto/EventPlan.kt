package org.beachsync.proto

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/*
 * Events: a place and a time to hear a station together. What one is, how it's kept as text and how its times read. Plain Kotlin, tested in simtest;
 * EventStore.kt keeps them, ui/EventPages.kt shows them.
 */

/** [key]: its station. [endMs] null: no end was given. [zone]: the time zone it's in, wherever the phone is later. [photo]: when its photo was picked, or 0 without one. */
data class StationEvent(val id: Long, val key: String, val name: String, val place: String, val startMs: Long, val endMs: Long?, val zone: String, val headphones: Boolean, val speaker: Boolean, val photo: Long = 0L) {
    /** Never the name or the place: a place can be somebody's home, and this is what a log would show. */
    override fun toString() = "Event($id)"
}

object EventPlan {
    const val NAME_MAX = 60
    const val PLACE_MAX = 80
    /** An event with no end counts as past this long after it began. */
    const val OPEN_MS = 6 * 3_600_000L

    const val LIST = "Your events"
    const val WHAT = "Place and time, then pictures to post"
    /** The way in. [own]: from the phone's own station, not one it listens to. */
    fun entry(any: Boolean, own: Boolean) = if (any) LIST else if (own) "Make an event" else "Make an event with this station"

    /** What was typed or pasted, on one line and no longer than [max], never with half of a character at its end. */
    fun typed(t: String, max: Int): String {
        val line = t.replace('\n', ' ').replace('\r', ' ')
        return if (line.length <= max) line else line.substring(0, if (line[max - 1].isHighSurrogate()) max - 1 else max)
    }

    // -- Kept as text: one line each, with tabs between. A letter that could spoil a line is written as its number.

    internal fun out(t: String) = buildString { for (c in t) if (c < ' ' || c == '\\' || c.isSurrogate()) append("\\u%04x".format(Locale.ROOT, c.code)) else append(c) }
    internal fun back(t: String): String? {
        val b = StringBuilder(); var i = 0
        while (i < t.length) {
            if (t[i] != '\\') { b.append(t[i++]); continue }
            if (i + 6 > t.length || t[i + 1] != 'u') return null
            b.append((t.substring(i + 2, i + 6).toIntOrNull(16) ?: return null).toChar()); i += 6
        }
        return b.toString()
    }

    fun write(all: List<StationEvent>) = all.joinToString("") { e ->
        listOfNotNull("${e.id}", e.key, "${e.startMs}", e.endMs?.toString() ?: "-", e.zone, if (e.headphones) "1" else "0", if (e.speaker) "1" else "0", out(e.name), out(e.place), if (e.photo > 0) "${e.photo}" else null).joinToString("\t") + "\n"
    }

    fun read(text: String?): List<StationEvent> = text.orEmpty().split('\n').mapNotNull { line ->
        val p = line.split('\t'); if (p.size !in 9..10) return@mapNotNull null   // the tenth, the photo, came later and is there only with one
        val id = p[0].toLongOrNull() ?: return@mapNotNull null; val start = p[2].toLongOrNull() ?: return@mapNotNull null
        val end = if (p[3] == "-") null else p[3].toLongOrNull() ?: return@mapNotNull null
        if (id <= 0 || p[1].length != 64 || !p[1].all { it in '0'..'9' || it in 'a'..'f' } || p[4].isBlank() || (end != null && end <= start) || p[5] !in FLAGS || p[6] !in FLAGS) return@mapNotNull null
        StationEvent(id, p[1], back(p[7]) ?: return@mapNotNull null, back(p[8]) ?: return@mapNotNull null, start, end, p[4], p[5] == "1", p[6] == "1", p.getOrNull(9)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L)
    }.distinctBy { it.id }
    private val FLAGS = setOf("0", "1")

    // -- Its photo --

    /** Its longest side, in pixels. */
    const val PHOTO_SIDE = 2160
    /** A name of its own for each photo, so that a new one never takes the old one's place before the event is saved with it. */
    fun photoFile(e: StationEvent): String? = if (e.photo > 0) "${e.id}-${e.photo}.jpg" else null
    /** Always another than the last. */
    fun newPhoto(last: Long, nowMs: Long) = maxOf(nowMs, last + 1, 1L)

    // -- The list --

    fun put(all: List<StationEvent>, e: StationEvent) = all.filter { it.id != e.id } + e
    fun without(all: List<StationEvent>, id: Long) = all.filter { it.id != id }
    fun newId(all: List<StationEvent>, nowMs: Long) = maxOf(nowMs, (all.maxOfOrNull { it.id } ?: 0L) + 1, 1L)

    fun isPast(e: StationEvent, nowMs: Long) = (e.endMs ?: (e.startMs + OPEN_MS)) <= nowMs
    /** Those to come, the next one first; then those that were, the latest first. */
    fun sorted(all: List<StationEvent>, nowMs: Long): Pair<List<StationEvent>, List<StationEvent>> = all.partition { !isPast(it, nowMs) }.let { (next, past) -> next.sortedBy { it.startMs } to past.sortedByDescending { it.startMs } }

    // -- Times, in the event's own time zone --

    fun calendar(ms: Long, zone: String): Calendar = Calendar.getInstance(TimeZone.getTimeZone(zone)).apply { timeInMillis = ms }
    fun minuteOfDay(ms: Long, zone: String) = calendar(ms, zone).let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
    /** The first time after [startMs] that the clock there says [minute]: on the next day if that's no later than the start. */
    fun endAt(startMs: Long, minute: Int, zone: String): Long {
        val c = calendar(startMs, zone).apply { set(Calendar.HOUR_OF_DAY, minute / 60); set(Calendar.MINUTE, minute % 60); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        if (c.timeInMillis <= startMs) { c.add(Calendar.DAY_OF_YEAR, 1); c.set(Calendar.HOUR_OF_DAY, minute / 60); c.set(Calendar.MINUTE, minute % 60) }
        return c.timeInMillis
    }

    private fun say(pattern: String, ms: Long, zone: String, l: Locale) = SimpleDateFormat(pattern, l).apply { timeZone = TimeZone.getTimeZone(zone) }.format(Date(ms))
    fun day(ms: Long, zone: String, l: Locale = Locale.getDefault()) = say("EEE d MMM", ms, zone, l)
    fun parts(ms: Long, zone: String, l: Locale = Locale.getDefault()) = DayParts(say("EEEE", ms, zone, l), say("d", ms, zone, l), say("MMMM", ms, zone, l))
    fun clock(ms: Long, zone: String, l: Locale = Locale.getDefault()) = say("HH:mm", ms, zone, l)
    /** "20:00 to 23:00", or "20:00" with no end. */
    fun hours(e: StationEvent, l: Locale = Locale.getDefault()) = clock(e.startMs, e.zone, l) + (e.endMs?.let { " to " + clock(it, e.zone, l) } ?: "")

    /** What the picture and the words say of [e]. [station], [line], [words], [link]: its station's, as they are now. */
    fun poster(e: StationEvent, station: String, line: String, words: String, link: String, l: Locale = Locale.getDefault()) =
        Poster(station, line, e.place, day(e.startMs, e.zone, l), hours(e, l), e.headphones, e.speaker, words, link, e.name.trim())
}
