package org.beachsync.proto

import java.util.Locale
import kotlin.math.roundToInt

/*
 * The new look's rules (hand-offs 99 and 100): what is on Home and in which order, how large a title may be, and the words of its lines. Plain Kotlin, tested in simtest;
 * the drawing is in ui/look/.
 */

/** The faces of Home's clock, in the order they come. In the sizes below a whole screen they stand sideways in one tile; as a whole screen each is a tile of its own. */
enum class ClockFace(val label: String) { DIGITS("Digits"), DIAL("Dial"), SKY("Sun and moon"), EXACT("To the hundredth"), WORLD("Where the artists are") }

/**
 * The five whole-screen clock tiles (user, 31 Dec 2026): the digits are Local time's, the other four have their own. The names are stored, in both Homes.
 * The two changes made once to an arrangement saved before, so that nobody loses a face, are here.
 */
object ClockTiles {
    val OTHERS = ClockFace.entries.drop(1)
    /** The tile's stored name, after Local time's own. */
    fun name(f: ClockFace) = "CLOCK_" + f.name
    /** [list] with the other four right after its Local time, in their order; one that's there already stays where it is. Without a Local time, as it was. */
    fun <T> withOthers(list: List<T>, isLocal: (T) -> Boolean, has: (T, ClockFace) -> Boolean, make: (ClockFace) -> T): List<T> {
        val at = list.indexOfFirst(isLocal); if (at < 0) return list
        return list.take(at + 1) + OTHERS.filter { f -> list.none { has(it, f) } }.map(make) + list.drop(at + 1)
    }
    /** A whole-screen Local time that showed another [face] than the digits becomes that face's tile, where it stood. */
    fun <T> asFace(list: List<T>, face: ClockFace, isScreenLocal: (T) -> Boolean, has: (T, ClockFace) -> Boolean, make: (ClockFace) -> T): List<T> =
        if (face == ClockFace.DIGITS || list.any { has(it, face) }) list else list.map { if (isScreenLocal(it)) make(face) else it }
}

/** How a piece of Home is shown: the card or block, the same but higher, a line with its figure, one of up to three figures in a row, or a screen of its own. */
enum class LookSize(val label: String) { FULL("Full"), TALL("Tall"), LINE("Line"), SMALL("Figure"), JUMBO("Full screen") }

/** Where a piece stands in the list of what can be added. */
enum class LookKind(val label: String) { MUSIC("The music"), TIME("The time"), PEOPLE("The people") }

/** A piece of Home below the player. The player, the message and "Arrange this screen" aren't pieces: they're always there. [sizes]: the first is what it gets when added. */
enum class LookPiece(val label: String, val what: String, val kind: LookKind, val sizes: List<LookSize>) {
    CLOCK("Local time", "The time the music runs on", LookKind.TIME, listOf(LookSize.FULL, LookSize.LINE, LookSize.JUMBO)),
    CLOCK_DIAL(ClockFace.DIAL.label, "A clock with hands, and round it how exact it is", LookKind.TIME, listOf(LookSize.JUMBO)),
    CLOCK_SKY(ClockFace.SKY.label, "The time, with today's sun and tonight's moon", LookKind.TIME, listOf(LookSize.JUMBO)),
    CLOCK_EXACT(ClockFace.EXACT.label, "The time running to a hundredth of a second", LookKind.TIME, listOf(LookSize.JUMBO)),
    CLOCK_WORLD(ClockFace.WORLD.label, "The time where today's artists come from", LookKind.TIME, listOf(LookSize.JUMBO)),
    SOURCES("Time sources", "Who sets the time, and the sky", LookKind.TIME, listOf(LookSize.FULL, LookSize.JUMBO)),   // can move, can't go: the satellites stay on Home
    CONNECTED("Swarm", "Who you get the music from", LookKind.PEOPLE, listOf(LookSize.FULL, LookSize.LINE, LookSize.SMALL, LookSize.JUMBO)),
    AHEAD("Ahead", "How much music is already here", LookKind.MUSIC, listOf(LookSize.LINE, LookSize.SMALL, LookSize.JUMBO)),
    REACTIONS("React", "Send one, and see what everyone sends", LookKind.PEOPLE, listOf(LookSize.FULL, LookSize.LINE, LookSize.SMALL, LookSize.JUMBO)),
    PARTY("Party here", "The people with Brocast in the same place as you", LookKind.PEOPLE, listOf(LookSize.FULL, LookSize.LINE, LookSize.SMALL, LookSize.JUMBO)),
    ONAIR("On air today", "How many sets, and where they're from", LookKind.PEOPLE, listOf(LookSize.FULL, LookSize.LINE, LookSize.JUMBO)),
    ARRIVING("Arriving", "What is coming in, piece by piece, and how fast", LookKind.MUSIC, listOf(LookSize.FULL, LookSize.LINE, LookSize.JUMBO)),
    NEWS("News", "Play the latest bulletin over the music", LookKind.MUSIC, listOf(LookSize.FULL, LookSize.LINE, LookSize.JUMBO)),
    EVENT("Last event", "The latest thing the app noticed", LookKind.TIME, listOf(LookSize.LINE, LookSize.JUMBO)),
    ENTER("Enter the set", "The visualiser in a small window. Tap it to go in", LookKind.MUSIC, listOf(LookSize.JUMBO)),
    LIVE("Live picture", "The visualiser, in a tile", LookKind.MUSIC, listOf(LookSize.FULL, LookSize.TALL, LookSize.JUMBO)),
    BEAT("Beat", "Bar, beat and tempo, while music plays", LookKind.MUSIC, listOf(LookSize.FULL, LookSize.LINE, LookSize.JUMBO)),
    SKY("Satellites in 3D", "The Earth and what flies over you, on a screen of its own", LookKind.TIME, listOf(LookSize.JUMBO)),
    PLACES("Internet time", "The world from where you are, and who your time comes from", LookKind.TIME, listOf(LookSize.JUMBO)),
    ROUND(RoundPlan.NAME, RoundPlan.WHAT, LookKind.TIME, listOf(LookSize.JUMBO)),
    COURT("Who sets the time", "How far each source could be out, now and in six hours", LookKind.TIME, listOf(LookSize.JUMBO)),
    HOLD(HoldTilePlan.NAME, "How well this phone keeps time by itself", LookKind.TIME, listOf(LookSize.JUMBO)),
    TEMP(HoldTilePlan.TEMP_NAME, "The battery's temperature over the last day", LookKind.TIME, listOf(LookSize.JUMBO)),
    SHARE("Share an event", "Your next event, to one app after another", LookKind.PEOPLE, listOf(LookSize.JUMBO)),
    SUN("Sun", "Where it is now, and when it sets or rises", LookKind.TIME, listOf(LookSize.JUMBO)),
    MOON("Moon", "As it looks from here, now", LookKind.TIME, listOf(LookSize.JUMBO)),
    TIDE("Tide", "How high the sea near you is, and when it turns", LookKind.TIME, listOf(LookSize.JUMBO)),
    HERE("Location", "Where this phone is. It stays on this phone", LookKind.TIME, listOf(LookSize.JUMBO)),
    BTC(BtcPlan.NAME, BtcPlan.WHAT, LookKind.TIME, listOf(LookSize.JUMBO)),
    WHERE("Where it came from", "Who sent each part of the set that's on", LookKind.MUSIC, listOf(LookSize.JUMBO)),
    FIREFLY("Firefly", "The whole screen lights up on your beats", LookKind.MUSIC, listOf(LookSize.JUMBO)),
    SOUND("Your sound", "What you listen with, and how late it is", LookKind.MUSIC, listOf(LookSize.JUMBO)),
    SYNC("Sync", "How close you are to the others, and why", LookKind.TIME, listOf(LookSize.FULL, LookSize.LINE, LookSize.JUMBO));

    val removable get() = this != SOURCES
}

data class LookItem(val piece: LookPiece, val size: LookSize = piece.sizes.first()) {
    val small get() = size == LookSize.SMALL
    val name get() = if (small) "${piece.label}, as a figure" else piece.label
}

/**
 * A set's name as a listener would say it: without what the file's name carried along ("[4K]", "[@channel]") and without the artist in front, who stands right beside it.
 * Whatever would leave nothing leaves it as it was.
 */
fun setName(title: String, artist: String): String {
    var t = title.replace(Regex("\\s*\\[[^\\]]*(\\]|$)"), "").replace('｜', '|').replace(Regex("\\s+"), " ").trim()
    if (artist.isNotEmpty() && t.startsWith(artist, true)) t = t.substring(artist.length).trimStart().let { r -> if (r.isNotEmpty() && r[0] in "-–—|:") r.drop(1).trim() else t }
    return t.trim(' ', '|', '-', '–').ifEmpty { title }
}

object LookPlan {
    /** The look to start with, for a phone that had the switch "New home screen" off: V1.0, unless it showed V3.0, which had a Home of its own. */
    fun withFirstHome(look: String, newHome: Boolean) = if (!newHome && look != "CLEAN") "BEFORE" else look

    /** The Clean Home as it comes: short, for somebody new (user, 26 Dec 2026). The set, the clock, three figures, and a line for the rest; everything else can be added in Arrange Home. */
    val HOME: List<LookItem> = listOf(
        LookItem(LookPiece.BEAT), LookItem(LookPiece.CLOCK), LookItem(LookPiece.SOURCES),
        LookItem(LookPiece.CONNECTED, LookSize.SMALL), LookItem(LookPiece.AHEAD, LookSize.SMALL), LookItem(LookPiece.REACTIONS, LookSize.SMALL),
        LookItem(LookPiece.PARTY, LookSize.LINE), LookItem(LookPiece.SYNC, LookSize.LINE), LookItem(LookPiece.ONAIR, LookSize.LINE), LookItem(LookPiece.ARRIVING, LookSize.LINE), LookItem(LookPiece.NEWS, LookSize.LINE), LookItem(LookPiece.EVENT, LookSize.LINE),
    )
    /** How it came on 26 Dec 2026, for an hour. Saved word for word, it was never anyone's own choice. */
    private const val WAS = "CLOCK:FULL,SOURCES:FULL,CONNECTED:SMALL,AHEAD:SMALL,REACTIONS:SMALL,PARTY:LINE,ONAIR:LINE,ARRIVING:LINE,NEWS:LINE,EVENT:LINE"
    private const val AS_IT_COMES = "HOME"

    /** Each piece at most twice, once as a figure and once as itself; a size it has; and Time sources always there. */
    fun tidy(list: List<LookItem>): List<LookItem> {
        val out = list.map { if (it.size in it.piece.sizes) it else LookItem(it.piece) }.distinctBy { it.piece to it.small }
        return if (out.any { it.piece == LookPiece.SOURCES }) out else out + LookItem(LookPiece.SOURCES)
    }

    /** A whole-screen Local time saved while the clock showed [face] is that face's tile now. */
    fun asFace(list: List<LookItem>, face: ClockFace): List<LookItem> = ClockTiles.asFace(list, face, { it.piece == LookPiece.CLOCK && it.size == LookSize.JUMBO },
        { i, f -> i.piece.name == ClockTiles.name(f) }, { LookItem(LookPiece.valueOf(ClockTiles.name(it)), LookSize.JUMBO) })

    /** The sizes [i] can have among [others]: never a second one of a kind that's there already. */
    fun sizes(i: LookItem, others: List<LookItem>): List<LookSize> = i.piece.sizes.filter { s -> others.none { it.piece == i.piece && it.small == (s == LookSize.SMALL) } }

    /** What isn't on Home and could be, as itself or as a figure. */
    fun missing(list: List<LookItem>): List<LookItem> = LookPiece.entries.flatMap { p ->
        listOfNotNull(p.sizes.firstOrNull { it != LookSize.SMALL }, p.sizes.firstOrNull { it == LookSize.SMALL }).map { LookItem(p, it) }.filter { a -> list.none { it.piece == p && it.small == a.small } }
    }

    // -- the player, which isn't a piece: always there, always first, with a style of its own --

    /** The styles the player has, the usual one first. */
    val PLAYER = listOf(LookSize.FULL, LookSize.JUMBO)
    private const val PLAYS = "PLAYER:JUMBO,"
    /** Stands in front of the stored list only when it isn't the usual style, so a version that doesn't know it reads the rest as ever. */
    fun store(list: List<LookItem>, player: LookSize): String = (if (player == LookSize.JUMBO) PLAYS else "") + store(list)
    fun player(s: String?): LookSize = if (s?.startsWith(PLAYS) == true) LookSize.JUMBO else LookSize.FULL
    /** The style it can have where it stands: half a low screen has no room for it with large text, and the usual one can be as high as it needs. */
    fun playerAt(chosen: LookSize, half: Boolean, fontScale: Float): LookSize = if (half && fontScale > 1.3f) LookSize.FULL else chosen
    /**
     * Which parts of the player find a place, one above another, [gap] apart, in [room]: [high] is how high each is, and [gives] the ones that may go, the first to go first.
     * Any unit. A part with no height takes no gap.
     */
    fun playerKeeps(room: Int, gap: Int, high: List<Int>, gives: List<Int>): List<Boolean> {
        val keep = high.map { it > 0 }.toMutableList()
        fun tall() = high.indices.filter { keep[it] }.let { k -> k.sumOf { high[it] } + gap * (k.size - 1).coerceAtLeast(0) }
        for (g in gives) { if (tall() <= room) break; keep[g] = false }
        return keep
    }

    fun store(list: List<LookItem>) = if (list == HOME) AS_IT_COMES else list.joinToString(",") { "${it.piece.name}:${it.size.name}" }

    /** A stored list, or null when there is none that can be read. A piece this version doesn't know is left out. */
    fun read(stored: String?): List<LookItem>? { val s = stored?.removePrefix(PLAYS); return if (s == AS_IT_COMES || s == WAS || s == "BEAT:FULL,$WAS") HOME else s?.split(',')?.mapNotNull { t ->
        val (p, z) = t.split(':').let { it[0] to it.getOrNull(1) }
        LookPiece.entries.firstOrNull { it.name == p }?.let { piece -> LookItem(piece, LookSize.entries.firstOrNull { it.name == z } ?: piece.sizes.first()) }
    }?.takeIf { it.isNotEmpty() }?.let(::tidy) }

    /** A layout arranged on the Home as it was ("MESH:small,…" by tile and size), in its own order (h100 §1). */
    fun fromOld(old: List<Pair<String, String>>): List<LookItem> {
        val out = ArrayList<LookItem>()
        fun add(p: LookPiece, size: String) { val z = LookSize.entries.firstOrNull { it.name.equals(size, true) }; out.add(LookItem(p, z?.takeIf { it in p.sizes } ?: p.sizes.first())) }
        for ((tile, size) in old) when (tile) {
            "TIME" -> { add(LookPiece.CLOCK, "full"); add(LookPiece.SOURCES, "full") }
            "LOCAL" -> add(LookPiece.CLOCK, size)
            "MESH" -> add(LookPiece.CONNECTED, size)
            "REACT" -> add(LookPiece.REACTIONS, size)
            "RECEIVING" -> add(LookPiece.ARRIVING, "full")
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

    /** "Drop, bar 166, beat 3 of 4": what is known of it. [bar] and [beat] from 1; 0 for none. */
    fun place(section: String?, bar: Long, beat: Int, of: Int = 0): String = listOfNotNull(section?.ifBlank { null }?.lowercase(), if (bar > 0) "bar $bar" else null, if (bar > 0 && beat > 0) "beat $beat" + (if (of > 0) " of $of" else "") else null)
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

    /** Under "connected": how fast the music comes in, or where from. */
    fun linked(inKbps: Int, station: Boolean, listeners: Boolean): String = when { inKbps >= 80 -> "%.1f MB/s in".format(Locale.ROOT, inKbps / 8000.0); station -> "to the station"; listeners -> "to listeners"; else -> "looking" }

    fun megabytes(b: Long): String = if (b >= 1_000_000_000L) "%.1f GB".format(Locale.ROOT, b / 1e9) else "${(b / 1e6).roundToInt()} MB"

    fun rate(bytesPerS: Double): String = if (bytesPerS >= 1e6) "%.1f MB/s".format(Locale.ROOT, bytesPerS / 1e6) else "${(bytesPerS / 1e3).toInt()} kB/s"

    /** A line under a name as one sentence would say it: the app's " · " become commas. */
    fun plain(s: String) = s.replace(" · ", ", ").removeSuffix(" ›")
}
