package org.beachsync.proto

import java.util.Calendar

/*
 * The picture for an event (BL-253, the user's idea of 27 Dec 2026): what it says and how its lines fall. Plain Kotlin, tested in simtest; ui/Poster.kt
 * draws it, ui/EventPages.kt is its pages.
 */

/** How a poster looks: over one of the station's pictures, with rings of sound, or in the station's colour. */
enum class PosterLook(val label: String) { PHOTO("Picture"), RINGS("Rings"), COLOUR("Colour") }

/** [top] and [foot] stay clear: a story's edges are under the other app's own buttons. */
enum class PosterShape(val label: String, val what: String, val w: Int, val h: Int, val top: Int, val foot: Int) {
    POST("Post", "for a feed, or paper", 1080, 1350, 72, 72),
    STORY("Story", "a whole phone screen", 1080, 1920, 210, 230),
}

/** [day] and [hour] as they're to be read, "Sat 2 Jan" and "20:00". [words]: the station's three, to tell it from another of the same name. [title]: the event's own name, or empty. */
data class Poster(val station: String, val line: String, val place: String, val day: String, val hour: String, val headphones: Boolean, val speaker: Boolean, val words: String, val link: String, val title: String = "")

object PosterPlan {
    /** In place of a set's number: the photo of the event itself. */
    const val EVENT = -1
    /** The looks in their order: the event's own photo, whoever's station it is; the pictures of the listener's own station ([own], by number, four at most); then the two there always are. */
    fun looks(photo: Boolean, own: List<Int>): List<Pair<PosterLook, Int>> =
        (if (photo) listOf(PosterLook.PHOTO to EVENT) else emptyList()) + own.take(4).map { PosterLook.PHOTO to it } + listOf(PosterLook.RINGS to 0, PosterLook.COLOUR to 0)

    /** How dark the shade over an event's photo is, from the top (0) to the foot (1), as places and strengths: enough for the words on a white sky. [logo]: the foot of the name Brocast; [name], [time]: the tops of the largest words and of the time; [rule]: the line under them. */
    fun shade(logo: Float, name: Float, time: Float, rule: Float): List<Pair<Float, Float>> {
        val open = name - logo > .14f   // some of the photo is left as it is, where no words are
        val l = listOfNotNull(0f to .6f, logo to .6f, if (open) logo + .05f to .15f else null, if (open) name - .05f to .15f else null, name to .6f, time to .74f, rule to .9f, 1f to .96f)
        var at = 0f; return l.map { (y, a) -> at = maxOf(at, y).coerceAtMost(1f); at to a }
    }

    const val APP = "github.com/high-altitude-dog/brocast"
    const val PROMISE = "Everyone hears the same beat at the same moment."

    /** The largest words: the event's name, or without one the station's. And what stands under them: whose it is, or without a name the station's own line. */
    fun big(p: Poster) = p.title.ifBlank { p.station }
    fun under(p: Poster) = if (p.title.isBlank()) p.line.trim() else p.station

    /** What to bring, in a sentence. */
    fun bring(p: Poster) = "Bring your phone" + when {
        p.headphones && p.speaker -> ", and headphones or a small speaker."
        p.headphones -> " and headphones."
        p.speaker -> " and a small speaker."
        else -> "."
    }

    /** The same as what stands beside each drawing. */
    fun things(p: Poster) = listOfNotNull("your phone", if (p.headphones) "headphones" else null, if (p.speaker) (if (p.headphones) "or a small speaker" else "a small speaker") else null)

    /** Three steps from nothing to music. The address under the first is typed by hand from paper, so it's short and whole. */
    fun steps(p: Poster, long: Boolean = true) = listOf("Get Brocast, free, for Android", if (long) "Tap Find and pick “${p.station}”, or scan this code" else "Tap Find and scan this code", "Press Play. $PROMISE")

    /** To post with the picture: most people see a poster on the very phone they'd have to scan it with. */
    fun caption(p: Poster) = buildString {
        append(big(p)); if (under(p).isNotBlank()) append("\n").append(under(p))
        append("\n\n"); if (p.place.isNotBlank()) append(p.place.trim()).append("\n")
        append(p.day).append(", ").append(p.hour)
        append("\n\n").append(how(p))
    }

    /** For a form that has the name, the time and the place in boxes of their own. */
    fun about(p: Poster) = (if (under(p).isBlank()) "" else under(p) + "\n\n") + how(p)

    /** What to bring, and the steps with their links. */
    private fun how(p: Poster) = buildString {
        append(bring(p)).append(" ").append(PROMISE)
        append("\n\n1. Get Brocast, free, for Android: https://").append(APP).append("/releases/latest")
        append("\n2. Tap Find and pick “").append(p.station).append("”"); if (p.words.isNotBlank()) append(" (").append(p.words).append(")")
        append(", or open ").append(p.link)
    }

    /** When people meet, to begin with: when the station starts if that's still to come, else the next 20:00 that's an hour or more away. */
    fun firstTime(nowMs: Long, onAirMs: Long, cal: Calendar = Calendar.getInstance()): Long {
        if (onAirMs > nowMs) return onAirMs
        cal.timeInMillis = nowMs; cal.set(Calendar.HOUR_OF_DAY, 20); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis < nowMs + 3_600_000L) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    /** The largest size, from [from] down to [least], at which a line [width] says it has fits [room]. */
    fun shrink(from: Float, least: Float, room: Float, width: (Float) -> Float): Float { var z = from; while (z > least && width(z) > room) z -= 1f; return z }

    class Lines(val size: Float, val lines: List<String>, val whole: Boolean)

    /** [text] in lines no wider than [width], [max] of them: broken between words, inside one only if it doesn't fit a line by itself. What's left over ends in "…". */
    fun wrap(text: String, width: Float, max: Int, measure: (String) -> Float): Pair<List<String>, Boolean> {
        val out = ArrayList<String>(); var line = ""; var whole = true
        for (word in text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val more = if (line.isEmpty()) word else "$line $word"
            if (measure(more) <= width) { line = more; continue }
            if (line.isNotEmpty()) out.add(line)
            line = word
            while (measure(line) > width && line.codePointCount(0, line.length) > 1) {
                whole = false; var n = line.length
                while (n > line.offsetByCodePoints(0, 1) && measure(line.substring(0, n)) > width) n = line.offsetByCodePoints(n, -1)
                out.add(line.substring(0, n)); line = line.substring(n)
            }
        }
        if (line.isNotEmpty()) out.add(line)
        if (out.size <= max) return out to whole
        var last = out[max - 1]
        while (last.isNotEmpty() && measure("$last…") > width) last = last.substring(0, last.offsetByCodePoints(last.length, -1)).trimEnd()
        return out.take(max - 1) + "$last…" to false
    }

    /** The largest of [sizes] (largest first) at which [text] fits [width] and [height] with every word whole; the smallest, cut, if none does. */
    fun fit(text: String, width: Float, height: Float, lead: Float, max: Int, sizes: List<Float>, measure: (String, Float) -> Float): Lines {
        for (s in sizes) {
            val (l, whole) = wrap(text, width, max) { measure(it, s) }
            if (whole && l.size * s * lead <= height) return Lines(s, l, true)
        }
        val s = sizes.last(); val room = (height / (s * lead)).toInt().coerceIn(1, max)
        return Lines(s, wrap(text, width, room) { measure(it, s) }.first, false)
    }
}
