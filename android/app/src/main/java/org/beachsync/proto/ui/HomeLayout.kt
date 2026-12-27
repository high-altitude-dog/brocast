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

enum class TileSize(val label: String) { FULL("Full"), SMALL("Small"), LINE("Line"), SHORT("Short"), TALL("Tall") }

/** h87 §4: id, drawer name, one-line description, drawer group, and the two sizes the tile has (short form first), if any. */
enum class HomeTile(val label: String, val blurb: String, val group: String, val sizes: List<TileSize> = emptyList()) {
    STATION("Station", "", ""),   // station line and the notices that come and go: not a tile (h87 §6), always above the tiles
    PLAY("Now playing · Enter the set", "", "", ),   // always on Home, always first
    LIVE("Live picture", "The visualiser, live, in a tile. Tap for full screen.", "PLAY", listOf(TileSize.SHORT, TileSize.TALL)),
    BEAT("Beat counter", "Bar, beat and BPM.", "PLAY"),
    TIME("Time and sky", "Local time, source, the sky.", "TIME"),
    // Hand-off 90 (BL-184): these two take its place while Test features are on ([HomeArrangement.timeTiles]).
    LOCAL("Local time", "The time the music runs on, and what feeds it.", "TIME", listOf(TileSize.LINE, TileSize.FULL)),
    SOURCES("Time sources", "Who sets the time, who is next, and the sky.", "TIME"),   // can move, can't be removed: the satellites stay on Home
    SYNC("Sync", "How close you are to the others.", "TIME", listOf(TileSize.LINE, TileSize.FULL)),
    REACT("React", "Reactions and Chat.", "PEOPLE", listOf(TileSize.SMALL, TileSize.FULL)),
    MESH("Mesh", "Who you get the music from.", "PEOPLE", listOf(TileSize.SMALL, TileSize.FULL)),
    PARTY("Party here", "The people with Brocast in the same place as you.", "PEOPLE", listOf(TileSize.SMALL, TileSize.FULL)),   // Test features (user, 26 Dec)
    AHEAD("Ahead", "How much music is downloaded ahead.", "LISTENING", listOf(TileSize.SMALL, TileSize.FULL)),
    ONAIR("On air today", "Today's running order.", "PEOPLE"),
    RECEIVING("Receiving", "What is arriving, and how fast.", "LISTENING"),
    NEWS("News on the button", "Headphone-button news.", "LISTENING"),
    EVENT("Last event", "The latest thing the app noticed.", "LISTENING");

    val removable get() = this != PLAY && this != STATION && this != SOURCES
    /** On offer now: Time and sky, or the two tiles that replace it. */
    val offered get() = if (TestFeatures.on) this != TIME else this != LOCAL && this != SOURCES && this != PARTY
    /** The size a tile gets when it is added or has none stored: the full form (Live picture: Short). */
    val defaultSize: TileSize get() = if (this == LIVE) TileSize.SHORT else TileSize.FULL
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
            HomeShape.THREE -> when (this) { STATION, PLAY, LIVE, BEAT -> 0; TIME, LOCAL, SOURCES, SYNC, EVENT, ONAIR, NEWS -> 1; else -> 2 }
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
    fun default(): List<HomeItem> = if (TestFeatures.on) SPLIT_TIME else DEFAULT
    /**
     * [list] with Time and sky ([split] false), or with Local time and Time sources in its place ([split], hand-off 90). Time sources is always there: a
     * layout without it gets it at the end.
     */
    fun timeTiles(list: List<HomeItem>, split: Boolean): List<HomeItem> {
        val out = ArrayList<HomeItem>()
        val both = list.any { it.tile == HomeTile.LOCAL || it.tile == HomeTile.SOURCES }
        for (i in list) when {
            split && i.tile == HomeTile.TIME -> if (!both) { out.add(HomeItem(HomeTile.LOCAL)); out.add(HomeItem(HomeTile.SOURCES)) }
            !split && (i.tile == HomeTile.LOCAL || i.tile == HomeTile.SOURCES) -> if (out.none { it.tile == HomeTile.TIME }) out.add(HomeItem(HomeTile.TIME))
            else -> out.add(i)
        }
        if (split && out.none { it.tile == HomeTile.SOURCES }) out.add(HomeItem(HomeTile.SOURCES))
        return out
    }
    private val DEFAULT: List<HomeItem> = listOf(
        HomeItem(HomeTile.PLAY), HomeItem(HomeTile.LIVE, TileSize.SHORT), HomeItem(HomeTile.BEAT), HomeItem(HomeTile.TIME),
        HomeItem(HomeTile.MESH, TileSize.SMALL), HomeItem(HomeTile.AHEAD, TileSize.SMALL), HomeItem(HomeTile.REACT, TileSize.SMALL),
        HomeItem(HomeTile.EVENT), HomeItem(HomeTile.REACT), HomeItem(HomeTile.MESH), HomeItem(HomeTile.SYNC),
        HomeItem(HomeTile.RECEIVING), HomeItem(HomeTile.ONAIR), HomeItem(HomeTile.NEWS),
    )
    private val SPLIT_TIME = timeTiles(DEFAULT, true).flatMap { if (it.tile == HomeTile.MESH && !it.small) listOf(HomeItem(HomeTile.PARTY), it) else listOf(it) }

    /** The default as edit mode starts from it: each tile once (the Full card wins over its glance tile), and Live picture only where it was shown. */
    fun editable(withLive: Boolean): List<HomeItem> {
        val d = default()
        return d.filter { it.tile != HomeTile.LIVE || withLive }.filter { i -> !(i.small && i.tile != HomeTile.AHEAD) }
    }

    /** Rough heights (dp) for flowing an edited list into columns. */
    private fun weight(i: HomeItem): Int = when (i.tile) {
        HomeTile.STATION -> 60; HomeTile.PLAY -> 340; HomeTile.LIVE -> if (i.size == TileSize.TALL) 340 else 196; HomeTile.BEAT -> 150
        HomeTile.LOCAL -> if (i.size == TileSize.LINE) 48 else 170; HomeTile.SOURCES -> 300
        HomeTile.TIME -> 260; HomeTile.SYNC -> if (i.size == TileSize.LINE) 60 else 260; HomeTile.REACT -> if (i.small) 24 else 120
        HomeTile.PARTY -> if (i.small) 24 else 160; HomeTile.MESH -> if (i.small) 24 else 200; HomeTile.AHEAD -> if (i.small) 24 else 70; HomeTile.ONAIR -> 180; HomeTile.RECEIVING -> 150
        HomeTile.NEWS -> 160; HomeTile.EVENT -> 60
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

/** Edit mode is asked for from outside Home (Settings › Screen › Arrange Home). */
object HomeEditRequest { var pending by mutableStateOf(false) }

/**
 * The stored layout (h87 §6). SharedPreferences "screen", key "homeLayout": "TILE:size,TILE:size,..." in order, sizes full/small/line/short/tall.
 * Absent = the default layout, so tiles added by an update join Home by themselves; present = the user's own list, and a tile added later waits
 * in the drawer with a NEW tag. "homeKnown" is the tile ids the app knew when the list was saved.
 */
object HomeLayoutPrefs {
    var stored by mutableStateOf<List<HomeItem>?>(null)
        private set
    private var known: Set<String> = emptySet()
    private var loaded = false
    val edited get() = stored != null
    fun items(): List<HomeItem> = stored?.let { l ->
        // Made once for each list and switch, so the tiles keep their uids.
        if (shownFor !== l || shownSplit != TestFeatures.on) { shown = HomeArrangement.timeTiles(l, TestFeatures.on); shownFor = l; shownSplit = TestFeatures.on }
        shown
    } ?: HomeArrangement.default()
    private var shown: List<HomeItem> = emptyList()
    private var shownFor: List<HomeItem>? = null
    private var shownSplit = false
    /** In the drawer for tiles an update added since the list was saved. */
    fun isNew(t: HomeTile) = stored != null && t.name !in known

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE)
        known = p.getString("homeKnown", "").orEmpty().split(',').filter { it.isNotEmpty() }.toSet()
        stored = parse(p.getString("homeLayout", null))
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
        stored = list
        known = HomeTile.entries.map { it.name }.toSet()
        val e = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit()
        if (list == null) e.remove("homeLayout").remove("homeKnown")
        else e.putString("homeLayout", list.joinToString(",") { "${it.tile.name}:${it.size.name.lowercase()}" }).putString("homeKnown", known.joinToString(","))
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
