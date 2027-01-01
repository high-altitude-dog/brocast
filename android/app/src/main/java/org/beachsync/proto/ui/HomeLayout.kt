package org.beachsync.proto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.content.Context
import org.beachsync.proto.ClockFace
import org.beachsync.proto.ClockTiles
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Home as one ordered list of tiles (h87, BL-176), drawn by the h86 grid. Never edited: the default list and its per-shape column table.
 * Edited: the stored list flows into the columns in order.
 */

/** A tile's style (user, 26 Dec 2026): Line and Small for as much as possible on one screen, Standard as it was tuned, Clean as Desktop drew it, Full screen as a stop of its own in Home's swipe. The names are stored: don't rename them. */
enum class TileSize(val label: String) { FULL("V2.0"), SMALL("Small"), LINE("Line"), SHORT("Short"), TALL("Tall"), LARGE("V3.0"), JUMBO("Full screen") }

/** Every tile at once. */
enum class HomePreset(val label: String, val what: String) { COMPACT("Compact", "As much as fits on one screen"), BEFORE("V1.0", "The first home screen: one long page, always in the same order"), STANDARD("V2.0", "The tuned design: every tile with its picture and figures"), CLEAN("V3.0", "The new design: larger and calmer, one thing at a time"), JUMBO("Full screen", "One tile at a time, each on a screen of its own") }

private val ALL = listOf(TileSize.LINE, TileSize.SMALL, TileSize.FULL, TileSize.LARGE, TileSize.JUMBO)
private val WIDE = listOf(TileSize.LINE, TileSize.FULL, TileSize.LARGE, TileSize.JUMBO)

/** h87 §4: id, drawer name, one-line description, drawer group, and the styles the tile has, smallest first, if any. */
enum class HomeTile(val label: String, val blurb: String, val group: String, private val styles: List<TileSize> = emptyList()) {
    STATION("Station", "", ""),   // station line and the notices that come and go: not a tile (h87 §6), always above the tiles
    PLAY("Now playing · Enter the set", "", "", WIDE),   // always on Home, always first
    ENTER("Enter the set", "The music in a bar. Tap it to go into the visualiser.", "PLAY", listOf(TileSize.JUMBO)),
    LIVE("Live picture", "The visualiser, live, in a tile. Tap for full screen.", "PLAY", listOf(TileSize.SHORT, TileSize.TALL, TileSize.JUMBO)),
    BEAT("Beat counter", "Bar, beat and BPM.", "PLAY", ALL),
    TIME("Time and sky", "Local time, source, the sky.", "TIME"),
    // Hand-off 90 (BL-184): these two take its place ([HomeArrangement.timeTiles]).
    LOCAL("Local time", "The time the music runs on, and what feeds it.", "TIME", ALL),
    CLOCK_DIAL(ClockFace.DIAL.label, "A clock with hands, and round it how exact it is.", "TIME", listOf(TileSize.JUMBO)),
    SOURCES("Time sources", "Who sets the time, who is next, and the sky.", "TIME", WIDE),   // can move, can't be removed: the satellites stay on Home
    // From the pages (user, 26 Dec 2026): each also has its page.
    SKY("Satellites in 3D", "The Earth and what flies over you. Turn it, pinch it.", "TIME", listOf(TileSize.FULL, TileSize.JUMBO)),
    PLACES("Internet time", "The places in the world your time comes from.", "TIME", listOf(TileSize.FULL, TileSize.JUMBO)),
    ROUND(org.beachsync.proto.RoundPlan.NAME, org.beachsync.proto.RoundPlan.WHAT + ".", "TIME", listOf(TileSize.JUMBO)),
    COURT("Who sets the time", "Which source is in charge, and a look ahead.", "TIME", listOf(TileSize.FULL, TileSize.JUMBO)),
    HOLD(org.beachsync.proto.HoldTilePlan.NAME, "How well this phone keeps time by itself.", "TIME", listOf(TileSize.JUMBO)),
    TEMP(org.beachsync.proto.HoldTilePlan.TEMP_NAME, "The battery's temperature over the last day.", "TIME", listOf(TileSize.JUMBO)),
    SUN("Sun", "The sun where it is now, and when it sets or rises.", "TIME", listOf(TileSize.JUMBO)),
    MOON("Moon", "The moon as it looks from here, now.", "TIME", listOf(TileSize.JUMBO)),
    TIDE("Tide", "The sea near you: how high it is, and when it turns.", "TIME", listOf(TileSize.JUMBO)),
    HERE("Location", "Where this phone is. It stays on this phone.", "TIME", listOf(TileSize.JUMBO)),
    BTC(org.beachsync.proto.BtcPlan.NAME, org.beachsync.proto.BtcPlan.WHAT + ".", "TIME", listOf(TileSize.JUMBO)),
    SYNC("Sync", "How close you are to the others.", "TIME", ALL),
    REACT("React", "Reactions and Chat.", "PEOPLE", ALL),
    MESH("Mesh", "Who you get the music from.", "PEOPLE", ALL),
    PARTY("Party here", "The people with Brocast in the same place as you.", "PEOPLE", ALL),   // user, 26 Dec
    SHARE("Share an event", "Your next event, to one app after another.", "PEOPLE", listOf(TileSize.JUMBO)),
    AHEAD("Ahead", "How much music is downloaded ahead.", "LISTENING", ALL),
    ONAIR("On air today", "Today's running order.", "PEOPLE", ALL),
    SETLIST("Set list", "What is on, what comes next, and when.", "LISTENING", listOf(TileSize.JUMBO)),
    RECTANGLES(org.beachsync.proto.JumboPlan.RECT_NAME, org.beachsync.proto.JumboPlan.RECT_WHAT + ".", "LISTENING", listOf(TileSize.JUMBO)),
    TEMPO(org.beachsync.proto.JumboPlan.TEMPO_NAME, org.beachsync.proto.JumboPlan.TEMPO_WHAT + ".", "LISTENING", listOf(TileSize.JUMBO)),
    RECEIVING("Receiving", "What is arriving, and how fast.", "LISTENING", ALL),
    WHERE("Where it came from", "Who sent each part of the set that's on.", "LISTENING", listOf(TileSize.JUMBO)),
    FIREFLY("Firefly", "The whole screen lights up on your beats.", "PLAY", listOf(TileSize.JUMBO)),
    SOUND("Your sound", "What you listen with, and how late it is.", "LISTENING", listOf(TileSize.JUMBO)),
    NEWS("News on the button", "Headphone-button news.", "LISTENING", WIDE),
    EVENT("Last event", "The latest thing the app noticed.", "LISTENING", listOf(TileSize.SMALL, TileSize.FULL, TileSize.LARGE, TileSize.JUMBO));

    /** The styles on offer. */
    val sizes: List<TileSize> get() = styles
    val removable get() = this != PLAY && this != STATION && this != SOURCES
    /** All but Time and sky, which only a layout stored before 26 Dec 2026 can hold: Local time and Time sources take its place. */
    val offered get() = this != TIME
    /** The size a tile gets when it is added or has none stored: the full form (Live picture: Short; those as high as a screen: one of their own). */
    val defaultSize: TileSize get() = if (this == LIVE) TileSize.SHORT else if (this == SKY || this == PLACES || this == COURT || sizes == listOf(TileSize.JUMBO)) TileSize.JUMBO else TileSize.FULL
    /** Its style in [p]: the smallest that still says enough, the one it always had, or Desktop's. */
    fun sizeIn(p: HomePreset): TileSize = when (p) {
        HomePreset.JUMBO -> if (TileSize.JUMBO in sizes) TileSize.JUMBO else sizes.lastOrNull() ?: TileSize.FULL
        HomePreset.STANDARD, HomePreset.BEFORE -> if (this == AHEAD) TileSize.SMALL else defaultSize   // as Home always had it
        HomePreset.CLEAN -> if (this == LIVE) TileSize.TALL else if (TileSize.LARGE in sizes) TileSize.LARGE else sizes.lastOrNull() ?: TileSize.FULL
        HomePreset.COMPACT -> when (this) { PLAY, BEAT, LOCAL, SOURCES, REACT, NEWS -> TileSize.LINE; MESH, AHEAD, SYNC, PARTY, ONAIR, RECEIVING -> TileSize.SMALL; else -> defaultSize }.let(::sizeOrDefault)
    }
    fun sizeOrDefault(s: TileSize) = if (sizes.isEmpty()) TileSize.FULL else if (s in sizes) s else defaultSize

    /** Where the tile sits in each shape in the DEFAULT layout; -1 = not shown there. An edited layout flows in order instead ([layoutColumns]). */
    fun column(shape: HomeShape, small: Boolean = false): Int {
        if (small) return when (shape) { HomeShape.ONE -> 0; HomeShape.SPLIT, HomeShape.TWO -> 1; HomeShape.THREE -> -1 }   // the glance row
        return when (shape) {
            HomeShape.ONE -> if (this == LIVE) -1 else 0
            HomeShape.SPLIT -> when (this) { LIVE -> -1; STATION, PLAY, BEAT -> 0; else -> 1 }
            // Medium: the station line spans both columns (HomeV2 draws it above the grid); Play and People-ish on the left, Time on the right.
            HomeShape.TWO -> when (this) { STATION, PLAY, LIVE, BEAT, EVENT, REACT, PARTY -> 0; else -> 1 }
            // Expanded: Play, Time, People.
            HomeShape.THREE -> when (this) { STATION, PLAY, LIVE, BEAT -> 0; TIME, LOCAL, CLOCK_DIAL, SOURCES, SYNC, EVENT, ONAIR, NEWS -> 1; else -> 2 }
        }
    }
}

/** One entry of the one ordered list (h87 §6). [uid] only tells entries apart on screen (the default has two React); it is never stored. */
data class HomeItem(val tile: HomeTile, val size: TileSize = tile.defaultSize, val uid: Long = nextUid++) {
    val small get() = size == TileSize.SMALL
    companion object { private var nextUid = 1L }
}

/** How many columns the Home grid has right now. */
enum class HomeShape(val columns: Int) { ONE(1), SPLIT(2), TWO(2), THREE(3) }

object HomeArrangement {
    private val STATION = HomeItem(HomeTile.STATION)
    /** The default layout, h84/h86 exactly (h87 §7): the glance row and the full cards are the same tiles twice. Never stored. */
    // Built once: fresh HomeItems on every call gave new uids each recomposition, so keyed tiles were recreated and the artist photo flickered (11 Dec).
    fun default(): List<HomeItem> = if (AppLook.compact) COMPACT else if (AppLook.jumbo) JUMBO else SPLIT_TIME
    /** Compact, never arranged: lines for what is used, three small ones in a row for what is glanced at. */
    private val COMPACT: List<HomeItem> by lazy {
        listOf(HomeTile.PLAY, HomeTile.BEAT, HomeTile.LOCAL, HomeTile.SOURCES, HomeTile.REACT, HomeTile.MESH, HomeTile.AHEAD, HomeTile.SYNC, HomeTile.PARTY, HomeTile.ONAIR, HomeTile.RECEIVING, HomeTile.NEWS, HomeTile.EVENT).map { HomeItem(it, it.sizeIn(HomePreset.COMPACT)) }
    }
    /** Full screen, never arranged: a screen each for what's good to look at from across the room, or on a phone standing by the speaker. The others can be added in Arrange. */
    private val JUMBO: List<HomeItem> by lazy {
        listOf(HomeTile.PLAY, HomeTile.ENTER, HomeTile.LOCAL, HomeTile.CLOCK_DIAL, HomeTile.BEAT, HomeTile.FIREFLY, HomeTile.REACT, HomeTile.MESH, HomeTile.ONAIR, HomeTile.SETLIST, HomeTile.RECTANGLES, HomeTile.TEMPO, HomeTile.SYNC, HomeTile.SOURCES, HomeTile.SKY, HomeTile.PLACES, HomeTile.ROUND, HomeTile.HOLD, HomeTile.TEMP, HomeTile.PARTY, HomeTile.AHEAD, HomeTile.SUN, HomeTile.MOON, HomeTile.TIDE, HomeTile.HERE, HomeTile.BTC, HomeTile.WHERE, HomeTile.SOUND, HomeTile.SHARE).map { HomeItem(it, it.sizeIn(HomePreset.JUMBO)) }
    }
    /** [list] with every tile in the style of [p]. */
    fun all(list: List<HomeItem>, p: HomePreset) = list.map { it.copy(size = it.tile.sizeIn(p)) }
    /**
     * [list] with Local time and Time sources in place of Time and sky (hand-off 90). Time sources is always there: a layout without it gets it at the end.
     */
    fun timeTiles(list: List<HomeItem>): List<HomeItem> {
        val out = ArrayList<HomeItem>()
        val both = list.any { it.tile == HomeTile.LOCAL || it.tile == HomeTile.SOURCES }
        for (i in list) when {
            i.tile == HomeTile.TIME -> if (!both) { out.add(HomeItem(HomeTile.LOCAL)); out.add(HomeItem(HomeTile.SOURCES)) }
            else -> out.add(i)
        }
        if (out.none { it.tile == HomeTile.SOURCES }) out.add(HomeItem(HomeTile.SOURCES))
        return out
    }
    private val DEFAULT: List<HomeItem> = listOf(
        HomeItem(HomeTile.PLAY), HomeItem(HomeTile.LIVE, TileSize.SHORT), HomeItem(HomeTile.BEAT), HomeItem(HomeTile.TIME),
        HomeItem(HomeTile.MESH, TileSize.SMALL), HomeItem(HomeTile.AHEAD, TileSize.SMALL), HomeItem(HomeTile.REACT, TileSize.SMALL),
        HomeItem(HomeTile.EVENT), HomeItem(HomeTile.REACT), HomeItem(HomeTile.MESH), HomeItem(HomeTile.SYNC),
        HomeItem(HomeTile.RECEIVING), HomeItem(HomeTile.ONAIR), HomeItem(HomeTile.NEWS),
    )
    private val SPLIT_TIME = timeTiles(DEFAULT).flatMap { if (it.tile == HomeTile.MESH && !it.small) listOf(HomeItem(HomeTile.PARTY), it) else listOf(it) }

    /** The default as edit mode starts from it: each tile once (the Full card wins over its glance tile), and Live picture only where it was shown. */
    fun editable(withLive: Boolean): List<HomeItem> {
        val d = default()
        if (AppLook.compact || AppLook.jumbo) return d.filter { it.tile.offered }
        return d.filter { it.tile != HomeTile.LIVE || withLive }.filter { i -> !(i.small && i.tile != HomeTile.AHEAD) && (i.tile != HomeTile.ONAIR || ScreenPrefs.showOnAirToday) }
    }

    /** Rough heights (dp) for flowing an edited list into columns. */
    private fun weight(i: HomeItem): Int = when (i.tile) {
        HomeTile.STATION -> 60; HomeTile.ENTER -> 460; HomeTile.PLAY -> if (i.size == TileSize.LINE) 72 else 340; HomeTile.LIVE -> if (i.size == TileSize.TALL) 340 else 196; HomeTile.BEAT -> if (i.small) 24 else if (i.size == TileSize.LINE) 44 else 150
        HomeTile.LOCAL -> if (i.small) 24 else if (i.size == TileSize.LINE) 48 else 170; HomeTile.SOURCES -> if (i.size == TileSize.LINE) 48 else 300
        HomeTile.SKY -> 300; HomeTile.CLOCK_DIAL -> 460; HomeTile.PLACES -> 560; HomeTile.COURT -> 430; HomeTile.SHARE, HomeTile.SUN, HomeTile.MOON, HomeTile.TIDE, HomeTile.HERE, HomeTile.SETLIST, HomeTile.RECTANGLES, HomeTile.TEMPO, HomeTile.BTC, HomeTile.WHERE, HomeTile.SOUND, HomeTile.FIREFLY, HomeTile.HOLD, HomeTile.TEMP, HomeTile.ROUND -> 460
        HomeTile.TIME -> 260; HomeTile.SYNC -> if (i.small) 24 else if (i.size == TileSize.LINE) 44 else 260; HomeTile.REACT -> if (i.small) 24 else if (i.size == TileSize.LINE) 48 else 120
        HomeTile.PARTY -> if (i.small) 24 else if (i.size == TileSize.LINE) 44 else 160; HomeTile.MESH -> if (i.small) 24 else if (i.size == TileSize.LINE) 44 else 200; HomeTile.AHEAD -> if (i.small) 24 else 70
        HomeTile.ONAIR -> if (i.small) 24 else if (i.size == TileSize.LINE) 44 else 180; HomeTile.RECEIVING -> if (i.small) 24 else if (i.size == TileSize.LINE) 44 else 150
        HomeTile.NEWS -> if (i.size == TileSize.LINE) 56 else 160; HomeTile.EVENT -> if (i.small) 24 else 60
    }

    /**
     * The tiles of each column, top to bottom. The default layout keeps its per-shape table. An edited list flows in order (h87 §6):
     * each tile goes into the shortest column so far, so Play heads column 1 and the first tiles read down it.
     */
    fun columns(items: List<HomeItem>, shape: HomeShape, edited: Boolean, withLive: Boolean): List<List<HomeItem>> {
        val station = STATION
        val n = shape.columns
        if (!edited) {
            val all = (listOf(station) + items).filter { (it.tile != HomeTile.LIVE || withLive) && it.tile.column(shape, it.small) >= 0 }
            val g = all.groupBy { it.tile.column(shape, it.small) }
            return List(n) { g[it].orEmpty() }
        }
        val cols = List(n) { ArrayList<HomeItem>() }
        val h = IntArray(n)
        if (shape != HomeShape.TWO) { cols[0].add(station); h[0] += weight(station) }
        for (i in items) {
            val c = if (n == 1) 0 else (0 until n).minByOrNull { h[it] }!!
            cols[c].add(i); h[c] += weight(i)
        }
        return cols
    }
}

/** Consecutive Small tiles in a column share a row, up to three (h87 §2). A group is one Small run or one other tile. */
fun groupSmalls(items: List<HomeItem>): List<List<HomeItem>> {
    val out = ArrayList<List<HomeItem>>()
    var run = ArrayList<HomeItem>()
    fun flush() { if (run.isNotEmpty()) { out.add(run); run = ArrayList() } }
    for (i in items) {
        if (i.small) { run.add(i); if (run.size == 3) flush() } else { flush(); out.add(listOf(i)) }
    }
    flush()
    return out
}

/** Compact: chosen in Settings, for the tiles nobody arranged. */
object AppLook {
    val compact get() = org.beachsync.proto.ui.look.NewLook.chosen == HomePreset.COMPACT
    /** V1.0, the first home screen ([NowPlaying]), back as a look (user, 31 Dec 2026). Its pages are V2.0's. */
    val before get() = org.beachsync.proto.ui.look.NewLook.chosen == HomePreset.BEFORE
    /** A tile a screen (user, 27 Dec 2026). It has an arrangement of its own, so that trying it changes nothing on the Home one had. */
    val jumbo get() = org.beachsync.proto.ui.look.NewLook.chosen == HomePreset.JUMBO
}

/** The looks that are also styles for tiles: V1.0 has no tiles to arrange. */
internal val TILE_LOOKS = HomePreset.entries - HomePreset.BEFORE

/** Edit mode is asked for from outside Home (Settings › Screen › Arrange Home). */
object HomeEditRequest { var pending by mutableStateOf(false) }

/**
 * The stored layout (h87 §6). SharedPreferences "screen", key "homeLayout": "TILE:size,TILE:size,..." in order, sizes full/small/line/short/tall.
 * Absent = the default layout, so tiles added by an update join Home by themselves; present = the user's own list, and a tile added later waits
 * in the drawer with a NEW tag. "homeKnown" is the tile ids the app knew when the list was saved.
 */
object HomeLayoutPrefs {
    private var usual by mutableStateOf<List<HomeItem>?>(null)
    private var full by mutableStateOf<List<HomeItem>?>(null)   // of the look with a screen for each tile: keys "homeLayoutFull" and "homeKnownFull"
    val stored: List<HomeItem>? get() = if (AppLook.jumbo) full else usual
    private var knownUsual: Set<String> = emptySet(); private var knownFull: Set<String> = emptySet()
    private val known get() = if (AppLook.jumbo) knownFull else knownUsual
    private var loaded = false
    val edited get() = stored != null
    fun items(): List<HomeItem> = stored?.let { l ->
        // Made once for each list, so the tiles keep their uids.
        if (shownFor !== l) { shown = HomeArrangement.timeTiles(l); shownFor = l }
        shown
    } ?: HomeArrangement.default()
    private var shown: List<HomeItem> = emptyList()
    private var shownFor: List<HomeItem>? = null
    /** In the drawer for tiles an update added since the list was saved. */
    fun isNew(t: HomeTile) = stored != null && t.name !in known

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE)
        fun names(key: String) = p.getString(key, "").orEmpty().split(',').filter { it.isNotEmpty() }.toSet()
        knownUsual = names("homeKnown"); knownFull = names("homeKnownFull")
        usual = parse(p.getString("homeLayout", null)); full = parse(p.getString("homeLayoutFull", null))
        if (!p.getBoolean("clockTiles", false)) toClockTiles(ctx, p)
        if (!p.getBoolean("holdTiles", false)) toHoldTiles(p)
        if (!p.getBoolean("enterTile", false)) toEnterTile(p)
        if (!p.getBoolean("roundTile", false)) toRoundTile(p)
        addOnce(p, "setListTile", HomeTile.SETLIST, org.beachsync.proto.JumboPlan::withSetList)
        addOnce(p, "tempoTile", HomeTile.TEMPO, org.beachsync.proto.JumboPlan::withTempo)
        addOnce(p, "rectanglesTile", HomeTile.RECTANGLES, org.beachsync.proto.JumboPlan::withRectangles)   // last, so that it comes straight after the set list
    }

    /** Once, when the clock's faces became tiles (31 Dec 2026), so that nobody loses one: [ClockTiles]. Remembered, so one that's taken off stays off. */
    private fun toClockTiles(ctx: Context, p: android.content.SharedPreferences) {
        ClockFaces.load(ctx)
        fun tile(f: ClockFace) = HomeItem(HomeTile.valueOf(ClockTiles.name(f)), TileSize.JUMBO)
        fun has(i: HomeItem, f: ClockFace) = i.tile.name == ClockTiles.name(f)
        val e = p.edit().putBoolean("clockTiles", true)
        fun write(key: String, list: List<HomeItem>) = e.putString(key, list.joinToString(",") { "${it.tile.name}:${it.size.name.lowercase()}" })
        usual?.let { was -> val now = ClockTiles.asFace(was, ClockFaces.chosen, { it.tile == HomeTile.LOCAL && it.size == TileSize.JUMBO }, ::has, ::tile); if (now !== was) { usual = now; write("homeLayout", now) } }
        full?.let { was ->
            val now = ClockTiles.withOthers(was, { it.tile == HomeTile.LOCAL }, ::has, ::tile)
            if (now !== was) { full = now; knownFull = knownFull + ClockTiles.OTHERS.map { ClockTiles.name(it) }; write("homeLayoutFull", now); e.putString("homeKnownFull", knownFull.joinToString(",")) }
        }
        e.apply()
    }

    /** Once, as "Hold time" and "Temperature" came (31 Dec 2026): a saved Full screen arrangement gets them after the internet and satellite time tiles. */
    private fun toHoldTiles(p: android.content.SharedPreferences) {
        val e = p.edit().putBoolean("holdTiles", true)
        full?.let { was ->
            val now = org.beachsync.proto.HoldTilePlan.withTiles(was.map { it.tile.name }).map { n -> was.firstOrNull { it.tile.name == n } ?: HomeItem(HomeTile.valueOf(n), TileSize.JUMBO) }
            if (now != was) {
                full = now; knownFull = knownFull + listOf(HomeTile.HOLD.name, HomeTile.TEMP.name)
                e.putString("homeLayoutFull", now.joinToString(",") { "${it.tile.name}:${it.size.name.lowercase()}" }).putString("homeKnownFull", knownFull.joinToString(","))
            }
        }
        e.apply()
    }

    /** Once, as "How the clock is set" came (31 Dec 2026): a saved Full screen arrangement gets it right after Internet time. */
    private fun toRoundTile(p: android.content.SharedPreferences) {
        val e = p.edit().putBoolean("roundTile", true)
        full?.let { was ->
            val now = org.beachsync.proto.RoundPlan.withTile(was.map { it.tile.name }).map { n -> was.firstOrNull { it.tile.name == n } ?: HomeItem(HomeTile.valueOf(n), TileSize.JUMBO) }
            if (now != was) {
                full = now; knownFull = knownFull + HomeTile.ROUND.name
                e.putString("homeLayoutFull", now.joinToString(",") { "${it.tile.name}:${it.size.name.lowercase()}" }).putString("homeKnownFull", knownFull.joinToString(","))
            }
        }
        e.apply()
    }

    /** Once for each tile that came later (from 1 Jan 2027: Set list, Tempo map, Set list rectangles): a saved Full screen arrangement gets [tile] where [with] puts it. Remembered under [key], so one that's taken off stays off. */
    private fun addOnce(p: android.content.SharedPreferences, key: String, tile: HomeTile, with: (List<String>) -> List<String>) {
        if (p.getBoolean(key, false)) return
        val e = p.edit().putBoolean(key, true)
        full?.let { was ->
            val now = with(was.map { it.tile.name }).map { n -> was.firstOrNull { it.tile.name == n } ?: HomeItem(HomeTile.valueOf(n), TileSize.JUMBO) }
            if (now != was) {
                full = now; knownFull = knownFull + tile.name
                e.putString("homeLayoutFull", now.joinToString(",") { "${it.tile.name}:${it.size.name.lowercase()}" }).putString("homeKnownFull", knownFull.joinToString(","))
            }
        }
        e.apply()
    }

    /** Once, as "Enter the set" came (31 Dec 2026): a saved Full screen arrangement gets it straight after the player. */
    private fun toEnterTile(p: android.content.SharedPreferences) {
        val e = p.edit().putBoolean("enterTile", true)
        full?.let { was ->
            val now = org.beachsync.proto.JumboPlan.withEnter(was.map { it.tile.name }).map { n -> was.firstOrNull { it.tile.name == n } ?: HomeItem(HomeTile.valueOf(n), TileSize.JUMBO) }
            if (now != was) {
                full = now; knownFull = knownFull + HomeTile.ENTER.name
                e.putString("homeLayoutFull", now.joinToString(",") { "${it.tile.name}:${it.size.name.lowercase()}" }).putString("homeKnownFull", knownFull.joinToString(","))
            }
        }
        e.apply()
    }

    internal fun parse(s: String?): List<HomeItem>? {
        if (s == null) return null
        val seen = HashSet<HomeTile>()
        val out = ArrayList<HomeItem>()
        for (tok in s.split(',')) {
            val (id, sz) = tok.split(':').let { it[0] to it.getOrNull(1).orEmpty() }
            val t = HomeTile.entries.firstOrNull { it.name == id } ?: continue
            if (t == HomeTile.STATION || !seen.add(t)) continue
            out.add(HomeItem(t, t.sizeOrDefault(TileSize.entries.firstOrNull { it.name.equals(sz, true) } ?: t.defaultSize)))
        }
        if (HomeTile.PLAY !in seen) out.add(0, HomeItem(HomeTile.PLAY))
        else out.sortBy { it.tile != HomeTile.PLAY }   // stable: Play first
        return out
    }

    /** Save [list] as the user's own layout, or forget it if it is the default. */
    fun save(ctx: Context, list: List<HomeItem>?) {
        val all = HomeTile.entries.map { it.name }.toSet(); val own = if (AppLook.jumbo) "Full" else ""
        if (AppLook.jumbo) { full = list; knownFull = all } else { usual = list; knownUsual = all }
        val e = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit()
        if (list == null) e.remove("homeLayout$own").remove("homeKnown$own")
        else e.putString("homeLayout$own", list.joinToString(",") { "${it.tile.name}:${it.size.name.lowercase()}" }).putString("homeKnown$own", all.joinToString(","))
        e.apply()
    }
}

/** h86 §2/§3.6: a column that would fall under 300 dp drops a column (expanded -> 2, medium -> 1), so a large font never squeezes tiles. */
fun homeShape(wc: WindowClass, contentWidth: Dp, gap: Dp): HomeShape {
    if (wc == WindowClass.COMPACT_HEIGHT) return HomeShape.SPLIT
    val fits = ((contentWidth + gap) / (300.dp + gap)).toInt()
    return when (wc) {
        WindowClass.COMPACT -> HomeShape.ONE
        WindowClass.MEDIUM -> if (fits >= 2) HomeShape.TWO else HomeShape.ONE
        else -> if (fits >= 3) HomeShape.THREE else if (fits == 2) HomeShape.TWO else HomeShape.ONE
    }
}

@Composable
internal fun TileColumn(items: List<HomeItem>, gap: Dp, modifier: Modifier, render: @Composable (List<HomeItem>) -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) { for (g in groupSmalls(items)) key(g.first().uid) { render(g) } }
}

internal class HomeNav(val settings: () -> Unit, val signals: () -> Unit, val calibration: () -> Unit, val share: () -> Unit, val find: () -> Unit)

/** The top bar, as before: four icon buttons, then Find. */
@Composable
internal fun HomeTopBar(nav: HomeNav) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // No Archive box here: it opened nothing; Kept is reached from the Kept chip and Settings › Archive.
            for (icon in listOf(HeaderIcon.SETTINGS, HeaderIcon.TIME, HeaderIcon.CALIBRATION))
                IconBox(icon, when (icon) { HeaderIcon.SETTINGS -> nav.settings; HeaderIcon.TIME -> nav.signals; HeaderIcon.CALIBRATION -> nav.calibration; else -> null }, station = icon == HeaderIcon.TIME || icon == HeaderIcon.CALIBRATION)
            ShareIconButton(nav.share)
        }
        Spacer(Modifier.weight(1f))
        FindButton(nav.find)
    }
}

/** h86 §4: the navigation rail. Its background runs under the cutout and the 3-button bar; its buttons start after the inset. Same buttons, same order. */
@Composable
internal fun HomeRail(width: Dp, startInset: Dp, top: Dp, bottom: Dp, nav: HomeNav) {
    Row(Modifier.fillMaxHeight()) {
        Column(
            Modifier.width(width + startInset).fillMaxHeight().background(Color(0xFF0D1014)).padding(start = startInset, top = top, bottom = bottom),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val shape = RoundedCornerShape(Tokens.Radius.control.dp)
            Box(
                Modifier.width(48.dp).height(56.dp).background(Ink.accent.copy(alpha = 0.08f), shape).border(1.5.dp, Ink.accent, shape)
                    .clickable(role = Role.Button, onClick = nav.find).semantics { contentDescription = "Find a station" },
                Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    BasicText("◎", style = Tokens.Text.bodyStrong.style(Ink.accent).copy(fontSize = 18.sp))
                    BasicText("Find", style = Tokens.Text.small.style(Ink.accent).copy(fontSize = 11.sp, textAlign = TextAlign.Center), maxLines = 1)
                }
            }
            IconBox(HeaderIcon.SETTINGS, nav.settings)
            IconBox(HeaderIcon.TIME, nav.signals, station = true)
            IconBox(HeaderIcon.CALIBRATION, nav.calibration, station = true)
            ShareIconButton(nav.share)
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.cardBorder))
    }
}

/**
 * The live picture tile (h86 §5): medium square, expanded 196 dp tall; "VISUALS" bottom left, "Full screen" chip top right; tapping opens the Visualiser.
 * NOT LIVE YET: the picture needs the visualiser page in a second view, which VisualiserScreen.kt owns (BL-179 is editing it), so this draws the dark frame only.
 */
@Composable
internal fun LivePictureTile(square: Boolean, open: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.fillMaxWidth().then(if (square) Modifier.aspectRatio(1f) else Modifier.height(196.dp))
            .background(Color(0xFF05070A), shape).border(Tokens.Stroke.card.dp, Ink.cardBorder, shape)
            .clickable(role = Role.Button, onClickLabel = "Open the visualiser", onClick = open),
    ) {
        BasicText("VISUALS", Modifier.align(Alignment.BottomStart).padding(12.dp), Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 10.sp))
        BasicText("⤢ Full screen", Modifier.align(Alignment.TopEnd).padding(10.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(Tokens.Radius.pill.dp)).padding(horizontal = 10.dp, vertical = 5.dp), Tokens.Text.small.style(Ink.text))
    }
}
