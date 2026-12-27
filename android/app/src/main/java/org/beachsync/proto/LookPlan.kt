package org.beachsync.proto

import java.util.Locale
import kotlin.math.roundToInt

/*
 * The new look's rules (hand-offs 99 and 100): what is on Home and in which order, how large a title may be, and the words of its lines. Plain Kotlin, tested in simtest;
 * the drawing is in ui/look/.
 */

/** How a piece of Home is shown: the card or block, a line with its figure, or one of up to three figures in a row. */
enum class LookSize(val label: String) { FULL("Full"), LINE("Line"), SMALL("Small") }

/** A piece of Home below the player. The player, the message and "Arrange this screen" aren't pieces: they're always there. [sizes]: the first is what it gets when added. */
enum class LookPiece(val label: String, val what: String, val sizes: List<LookSize>) {
    CLOCK("Local time", "The time the music runs on", listOf(LookSize.FULL, LookSize.LINE)),
    SOURCES("Time sources", "Who sets the time, and the sky", listOf(LookSize.FULL)),   // can move, can't go: the satellites stay on Home
    CONNECTED("Swarm", "Who you get the music from", listOf(LookSize.SMALL, LookSize.LINE, LookSize.FULL)),
    AHEAD("Ahead", "How much music is already here", listOf(LookSize.SMALL, LookSize.LINE)),
    REACTIONS("React", "What everyone sends in the last minute", listOf(LookSize.SMALL, LookSize.LINE, LookSize.FULL)),
    PARTY("Party here", "The people with Brocast in the same place as you", listOf(LookSize.LINE, LookSize.SMALL)),
    ONAIR("On air today", "How many sets, and where they're from", listOf(LookSize.LINE)),
    ARRIVING("Arriving", "What is coming in, and how fast", listOf(LookSize.LINE)),
    NEWS("News on the button", "Your headphone button can play the news", listOf(LookSize.LINE)),
    EVENT("Last event", "The latest thing the app noticed", listOf(LookSize.LINE)),
    LIVE("Live picture", "The visualiser, in a tile", listOf(LookSize.FULL)),
    BEAT("Beat", "Bar, beat and tempo", listOf(LookSize.FULL, LookSize.LINE)),
    SYNC("Sync", "How close you are to the others", listOf(LookSize.LINE, LookSize.FULL));

    val removable get() = this != SOURCES
}

data class LookItem(val piece: LookPiece, val size: LookSize = piece.sizes.first()) {
    /** The next size on a tap, round and round. */
    fun next() = copy(size = piece.sizes[(piece.sizes.indexOf(size) + 1) % piece.sizes.size])
}

object LookPlan {
    /** Home as it's designed (h100 §1), with the beat counter under the player (user, 26 Dec 2026). */
    val HOME: List<LookItem> = listOf(LookPiece.BEAT, LookPiece.CLOCK, LookPiece.SOURCES, LookPiece.CONNECTED, LookPiece.AHEAD, LookPiece.REACTIONS, LookPiece.PARTY, LookPiece.ONAIR, LookPiece.ARRIVING, LookPiece.NEWS, LookPiece.EVENT).map { LookItem(it) }

    /** Each piece once, a size it has, and Time sources always there. */
    fun tidy(list: List<LookItem>): List<LookItem> {
        val out = list.distinctBy { it.piece }.map { if (it.size in it.piece.sizes) it else LookItem(it.piece) }
        return if (out.any { it.piece == LookPiece.SOURCES }) out else out + LookItem(LookPiece.SOURCES)
    }

    fun store(list: List<LookItem>) = list.joinToString(",") { "${it.piece.name}:${it.size.name}" }

    /** A stored list, or null when there is none that can be read. A piece this version doesn't know is left out. */
    fun read(s: String?): List<LookItem>? = s?.split(',')?.mapNotNull { t ->
        val (p, z) = t.split(':').let { it[0] to it.getOrNull(1) }
        LookPiece.entries.firstOrNull { it.name == p }?.let { piece -> LookItem(piece, LookSize.entries.firstOrNull { it.name == z } ?: piece.sizes.first()) }
    }?.takeIf { it.isNotEmpty() }?.let(::tidy)

    /** A layout arranged on the Home as it was ("MESH:small,…" by tile and size), in its own order (h100 §1). */
    fun fromOld(old: List<Pair<String, String>>): List<LookItem> {
        val out = ArrayList<LookItem>()
        fun add(p: LookPiece, size: String) { val z = LookSize.entries.firstOrNull { it.name.equals(size, true) }; out.add(LookItem(p, z?.takeIf { it in p.sizes } ?: p.sizes.first())) }
        for ((tile, size) in old) when (tile) {
            "TIME" -> { add(LookPiece.CLOCK, "full"); add(LookPiece.SOURCES, "full") }
            "LOCAL" -> add(LookPiece.CLOCK, size)
            "MESH" -> add(LookPiece.CONNECTED, size)
            "AHEAD" -> add(LookPiece.AHEAD, if (size.equals("small", true)) size else "line")
            "REACT" -> add(LookPiece.REACTIONS, size)
            "PARTY" -> add(LookPiece.PARTY, if (size.equals("small", true)) size else "line")
            "RECEIVING" -> add(LookPiece.ARRIVING, "line")
            "PLAY", "STATION" -> {}
            else -> LookPiece.entries.firstOrNull { it.name == tile }?.let { add(it, size) }
        }
        return tidy(out)
    }

    /** What stands together: up to three figures in a row, a run of lines, or one card or block. */
    fun groups(list: List<LookItem>): List<List<LookItem>> {
        val out = ArrayList<ArrayList<LookItem>>()
        for (i in list) {
            val last = out.lastOrNull()
            val joins = last != null && last[0].size == i.size && (i.size == LookSize.LINE || (i.size == LookSize.SMALL && last.size < 3))
            if (joins) last!!.add(i) else out.add(arrayListOf(i))
        }
        return out
    }

    /** A row of figures as one line in Arrange Home. */
    fun figuresName(run: List<LookItem>): String = if (run.size == 3) "Three figures" else run.joinToString(" and ") { it.piece.label.lowercase() }.replaceFirstChar { it.uppercase() }

    // -- sizes and words --

    /** A set's name on Home, in sp: 50, 38 over 11 letters, 30 over 18 (h100 §1). */
    fun titleSp(title: String) = when { title.length > 18 -> 30f; title.length > 11 -> 38f; else -> 50f }

    /** Under "Playing": in step only when it is (5 ms), and never for an output nobody measured ([dockStep] has the same rules). [within]: the ± of clock and sound, "±0.9 ms". */
    fun step(clockMs: Double, hearMs: Double, measured: Boolean, sound: String, within: String): String = when {
        clockMs.isNaN() || hearMs.isNaN() -> "getting the time"
        clockMs <= DOCK_WAIT_MS && !measured -> "on time · $sound not set"
        hearMs > 5.0 -> "within $within of everyone"
        else -> "in step, within $within"
    }

    /** "Drop, bar 166, beat 3": what is known of it. [bar] and [beat] from 1; 0 for none. */
    fun place(section: String?, bar: Long, beat: Int): String = listOfNotNull(section?.ifBlank { null }?.lowercase(), if (bar > 0) "bar $bar" else null, if (bar > 0 && beat > 0) "beat $beat" else null)
        .joinToString(", ").replaceFirstChar { it.uppercase() }

    /** Music on the phone past the playhead, as its parts: "4" "h" "20", "35" "min", or "all". Null: not known. */
    fun ahead(known: Boolean, all: Boolean, seconds: Long?): List<String> = when {
        !known || (seconds == null && !all) -> listOf("none")
        all -> listOf("all")
        seconds!! >= 3600 -> listOf("${seconds / 3600}", "h", "%02d".format(Locale.ROOT, seconds % 3600 / 60))
        else -> listOf("${seconds / 60}", "min")
    }

    /** "3 h 05" or "35 min": a length at the end of a line. */
    fun length(seconds: Long): String { val m = (seconds + 30) / 60; return if (m >= 60) "${m / 60} h ${"%02d".format(Locale.ROOT, m % 60)}" else "$m min" }

    fun megabytes(b: Long): String = if (b >= 1_000_000_000L) "%.1f GB".format(Locale.ROOT, b / 1e9) else "${(b / 1e6).roundToInt()} MB"

    fun rate(bytesPerS: Double): String = if (bytesPerS >= 1e6) "%.1f MB/s".format(Locale.ROOT, bytesPerS / 1e6) else "${(bytesPerS / 1e3).toInt()} kB/s"

    /** A line under a name as one sentence would say it: the app's " · " become commas. */
    fun plain(s: String) = s.replace(" · ", ", ").removeSuffix(" ›")
}
