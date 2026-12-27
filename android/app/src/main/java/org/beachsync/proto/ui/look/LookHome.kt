@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.beachsync.proto.ui.look

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Home in the new look (hand-off 100 §1): the set, then the clock, then three figures; everything else is one line and one tap. It reads what the timing code already publishes, once a
 * second, like the Home as it was (HomeV2.kt), and shares that one's logic: the dock's state, the sources' facts, the card slot.
 */

/** Where Home's lines and words lead. */
internal class LookNav(
    val log: () -> Unit, val nudge: () -> Unit, val bench: () -> Unit, val settings: () -> Unit, val signals: () -> Unit, val calibration: () -> Unit, val satellites: () -> Unit, val stereo: () -> Unit,
    val aSet: (String) -> Unit, val swarm: () -> Unit, val ahead: () -> Unit, val kept: () -> Unit, val whereFrom: (String) -> Unit, val wherePick: () -> Unit, val party: () -> Unit, val find: () -> Unit, val visuals: () -> Unit, val visualsFromHome: () -> Unit,
    val setList: () -> Unit, val react: () -> Unit, val everything: () -> Unit, val news: () -> Unit, val beat: () -> Unit, val sync: () -> Unit, val ownStation: () -> Unit, val moments: () -> Unit,
)

/** The layout arranged in the new look. Its own, so turning New look off brings the old Home back as it was; until something is moved here, it follows the one arranged there. */
object LookLayout {
    private var stored by mutableStateOf<List<LookItem>?>(null)
    val items: List<LookItem> get() = stored ?: HomeLayoutPrefs.stored?.let { old -> LookPlan.fromOld(old.map { it.tile.name to it.size.name }) } ?: LookPlan.HOME
    fun load(ctx: Context) { HomeLayoutPrefs.load(ctx); stored = LookPlan.read(NewLook.prefs(ctx).getString("lookLayout", null)) }
    /** Null: back to how it's designed. */
    fun save(ctx: Context, list: List<LookItem>?) {
        stored = if (list == null) LookPlan.HOME else LookPlan.tidy(list)
        NewLook.prefs(ctx).edit().putString("lookLayout", LookPlan.store(stored!!)).apply()
    }
}

/** What is playing for everyone and how this phone is doing, worked out once a second as on the Home as it was. */
internal class Listening(
    val boot: Long, val utc: Long, val lib: LibraryStore?, val s: Session?, val playing: Pair<LibraryItem, Long>?, val silentS: Long, val missing: Boolean, val locked: Boolean, val aheadS: Long?, val allHere: Boolean,
    val hearNs: Double, val cal: Calibration, val out: AudioOutput, val mesh: MeshView?,
) {
    val ahead get() = LookPlan.ahead(lib != null && playing != null, allHere, aheadS)
    val sound get() = if (out.kind == OutputKind.PHONE_SPEAKER) "speaker" else out.kind.said
    val measured get() = cal.source != CalSource.NONE
}

@Composable
internal fun rememberListening(state: BenchState, actions: BenchActions): Listening {
    val boot by rememberSecondTick()
    val s = state.session; val lib = state.library
    val out = actions.output()
    val cal = actions.savedCalibration(out) ?: actions.tableCalibration(out)
    // With the way to the speaker off its usual length, the sound may be out by as much (PathWatch, 26 Dec 2026).
    val lagUncNs = (cal.plusMinusMs + if (out.kind == OutputKind.PHONE_SPEAKER) kotlin.math.abs(s?.pathOffMs ?: 0.0) else 0.0) * 1e6
    val fit = FlowTime.fit()
    val utc = fit?.utcAt(boot) ?: (System.currentTimeMillis() * 1_000_000L)
    val playing = lib?.let { shownAt(it.editions, it.dMs, utc) }
    val missing = playing != null && !lib.file(playing.first.id).exists()
    val ahead = lib?.let { l -> editionAt(l.editions, utc - l.dMs * 1_000_000L)?.let { ed -> playing?.let { musicAhead(l, ed, it.first, it.second) } } }
    val locked = s == null && !PearsEngine.running && (lib?.let { l -> playingAt(l.editions, l.dMs, System.currentTimeMillis() * 1_000_000L)?.let { !l.file(it.first.id).exists() } } ?: false)
    val hear = s?.syncErrorNs(boot, lagUncNs) ?: fit?.errAt(boot)?.let { sqrt(it * it + lagUncNs * lagUncNs) } ?: Double.NaN
    return Listening(boot, utc, lib, s, playing, lib?.let { silentForSeconds(it.editions, it.dMs, utc) } ?: 0L, missing, locked, ahead, lib != null && playing != null && !missing && ahead == null, hear, cal, out, PearsEngine.view)
}

@Composable
internal fun LookHome(state: BenchState, actions: BenchActions, nav: LookNav) {
    val ctx = LocalContext.current
    val l = rememberListening(state, actions)
    // The lanes run for everyone, also while this phone is silent (h100 §1.4).
    val seam = rememberSeam(l.lib, true, plain = true)
    val keet = rememberKeetChat()
    var shareOpen by remember { mutableStateOf(false) }
    var qrLink by remember { mutableStateOf<String?>(null) }
    var arranging by remember { mutableStateOf(false) }
    LaunchedEffect(HomeEditRequest.pending) { if (HomeEditRequest.pending) { HomeEditRequest.pending = false; arranging = true } }
    if (arranging) { LookArrange { arranging = false }; return }
    val listen = { if (l.s == null) { state.stream = true; actions.listen() } else actions.startOrStop() }
    val dock = rememberDock(seam, l.lib, l.playing, l.s, l.locked, l.missing, l.hearNs, l.cal, l.sound, l.mesh)
    val rest = remember(LookLayout.items) { LookPlan.groups(LookLayout.items) }
    val pad = sidePadding(); val i = WindowInsets.safeDrawing.asPaddingValues()

    @Composable fun station(buttons: Boolean) = StationLine(state.stationKey.trim().lowercase(), l.mesh, nav, buttons) { shareOpen = true }
    @Composable fun player() = Player(state, l, seam, dock, keet, nav, listen)
    @Composable fun below(groups: List<List<LookItem>>) { for (g in groups) key(g.first().piece) { Pieces(g, state, l, dock, nav) } }
    @Composable fun slot() = MessageSlot(state, actions, l, nav)
    @Composable fun arrange() = Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { arranging = true }, Alignment.CenterStart) { BasicText("Arrange this screen", style = L.name.style(Ink.muted).copy(fontSize = 15.sp)) }

    Box(Modifier.fillMaxSize().background(Ink.bg)) {
        BoxWithConstraints(Modifier.fillMaxSize().pageFade()) {
            // On its side the three buttons go, to use the whole screen (user, 11 Dec): upright brings them back.
            val side = maxWidth > maxHeight
            val wc = rememberWindowClass()
            val shape = homeShape(wc, maxWidth - pad.calculateLeftPadding(LayoutDirection.Ltr) - pad.calculateRightPadding(LayoutDirection.Ltr), 24.dp)
            val top = i.calculateTopPadding(); val bottom = 30.dp + i.calculateBottomPadding()
            if (shape == HomeShape.ONE) Column(Modifier.widthIn(max = 600.dp).fillMaxSize().align(Alignment.TopCenter).padding(top = top)) {
                Box(Modifier.padding(pad)) { station(!side) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(pad).padding(top = 10.dp, bottom = bottom), Arrangement.spacedBy(20.dp)) { player(); slot(); below(rest); arrange() }
            }
            // Wider: the set on the left, the clock and the rest beside it; with room for three, the lines and people have their own column (h104 §5).
            else Column(Modifier.fillMaxSize().padding(top = top)) {
                if (!side || shape == HomeShape.THREE) Box(Modifier.padding(pad)) { station(true) }
                val cut = if (shape == HomeShape.THREE) rest.indexOfFirst { it.first().size == LookSize.SMALL || it.first().size == LookSize.LINE }.let { if (it < 0) rest.size else it } else rest.size
                Row(Modifier.weight(1f).padding(pad), Arrangement.spacedBy(36.dp)) {
                    Column(Modifier.weight(if (shape == HomeShape.THREE) 1.3f else 1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = bottom), Arrangement.spacedBy(20.dp)) { if (side && shape != HomeShape.THREE) station(false); player(); slot() }
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = bottom), Arrangement.spacedBy(20.dp)) { below(rest.take(cut)); if (cut == rest.size) arrange() }
                    if (cut < rest.size) Column(Modifier.weight(0.9f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = bottom), Arrangement.spacedBy(20.dp)) { below(rest.drop(cut)); arrange() }
                }
            }
        }
        OrderNews.toast?.let { Toast(it.first, null, {}, Modifier.align(Alignment.BottomCenter)) }
        NewsToast()
        ThankYouNote()
        StationColour.toast?.let { (text, _) -> LookNote(text, "Set by the station, fades in over 2 s", Modifier.align(Alignment.TopCenter)) }
        SeamPortalLayer(seam)
        if (shareOpen) StationShareSheet(state.stationKey, l.lib, l.playing?.first, l.silentS, { shareOpen = false }) { link -> shareOpen = false; qrLink = link }
        qrLink?.let { WebQrSheet(it) { qrLink = null } }
        KeetChatSheets(keet)
    }
}

/** A word from the station over the top of the page, for a moment. */
@Composable
private fun LookNote(text: String, what: String, modifier: Modifier) = Row(modifier.fillMaxWidth().safeDrawingPadding().padding(12.dp).background(Ink.surface, RoundedCornerShape(LS.cardRadius.dp)).padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Dot(true); Column { BasicText(text, style = nameStyle); BasicText(what, style = whatStyle) }
}

/** The station and who is listening; Find, Share and Everything. Hold the name for the test bench, as before. */
@Composable
private fun StationLine(key: String, mesh: MeshView?, nav: LookNav, buttons: Boolean, share: () -> Unit) {
    val ctx = LocalContext.current
    // The station by name, as its listeners know it; the old line had this phone's own name there (Settings, You).
    val nym = if (key.isEmpty()) "Brocast" else remember(key, mesh != null) { stationName(ctx, key) }
    // A count from a day ago says nothing (hand-off 95 §5). Without a station seed the music comes from listeners alone, and without either nobody is reached yet.
    val who = when { key.isEmpty() -> "no station yet"; mesh == null -> "not connected yet"; TestFeatures.on && StationQuiet.quiet -> "quiet for now"; mesh.peers.isEmpty() -> "looking for the others"; else -> listenerWords(mesh).replace("≈ ", "about ") }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).heightIn(min = 48.dp).pointerInput(Unit) { detectTapGestures(onLongPress = { nav.bench() }, onTap = { nav.swarm() }) }
            .clearAndSetSemantics { contentDescription = "$nym, $who. Opens Swarm."; role = Role.Button; onClick { nav.swarm(); true } }, Arrangement.spacedBy(1.dp, Alignment.CenterVertically)) {
            BasicText(nym, style = L.name.style().copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(who, style = whatStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (buttons) Row(Modifier.offset(x = 12.dp)) { IconButton(Glyph.FIND, "Find a station", onClick = nav.find); IconButton(Glyph.SHARE, "Share this station", onClick = share); IconButton(Glyph.ALL, "Everything", onClick = nav.everything) }
    }
}

/** The set, Play, the lanes, where the music is, and four words. */
@Composable
private fun Player(state: BenchState, l: Listening, seam: SeamState, v: DockView, keet: KeetChat, nav: LookNav, listen: () -> Unit) {
    val ctx = LocalContext.current
    val item = l.playing?.first; val lib = l.lib; val s = l.s
    val enter = rememberEnter(seam, lib, nav.visualsFromHome)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        val title = item?.title?.ifEmpty { null } ?: s?.stream?.manifest?.source?.ifEmpty { null } ?: "Brocast Radio"
        // 92 high whatever the title, so nothing below moves from one set to the next.
        Row(Modifier.fillMaxWidth().heightIn(min = 92.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                FitTitle(title, LookPlan.titleSp(title))
                if (l.silentS > 0) BasicText("Starts in ${l.silentS / 60}:${"%02d".format(Locale.ROOT, l.silentS % 60)}", style = L.name.style(Ink.accent).copy(fontSize = 16.sp))
                else if (item != null && lib != null) Artist(lib, item)
            }
            SetPhoto(lib, item, 92.dp, 14.dp) { item?.let { nav.aSet(it.id) } }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            PlayButton(s != null, l.locked, v, seam.still) {
                listen()
                if (s == null && v.hasBars) MainActivity.session?.let { EntryFade.begin(it) }
            }
            val clock = clockMs(); val fix = !l.measured && clock <= DOCK_WAIT_MS
            val say = when {
                HomeCards.changing -> "Changing over"
                v.state == DockState.PLAYING -> if (s?.quiet == true) "Quiet" else "Playing"
                v.state == DockState.ENTERING -> "Coming in"
                v.state == DockState.WAITING -> "Waiting for the clock"
                v.state == DockState.DOWNLOADING -> "Getting the music"
                else -> "Stopped"
            }
            val within = "±" + fmtDuration(l.hearNs)
            val under = when {
                HomeCards.changing -> "back in a moment"
                v.state == DockState.PLAYING -> if (StationQuiet.quiet) "from what you have" else LookPlan.step(clock, l.hearNs / 1e6, l.measured, l.sound, within)
                v.state == DockState.READY -> when { fix -> "on time · ${l.sound} not set"; v.joinBar > 0 -> "tap to join on bar ${v.joinBar}"; l.hearNs.isNaN() -> "tap to join in step"; else -> "tap to join, within $within" }
                v.state == DockState.DOWNLOADING -> "the next minute, ${(lib?.partPct ?: 0).coerceAtLeast(0)} % here" + (if (l.mesh == null) "" else ", " + LookPlan.plain(v.detail))
                else -> LookPlan.plain(v.detail)
            }
            val opens = fix && (v.state == DockState.PLAYING || v.state == DockState.READY)
            Column(Modifier.weight(1f).then(if (opens) Modifier.clickable(role = Role.Button, onClickLabel = "measure the ${l.sound}", onClick = nav.calibration) else Modifier).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
                BasicText(say, style = large(L.head, 24f).copy(fontWeight = androidx.compose.ui.text.font.FontWeight(400)), maxLines = 2)
                BasicText(under, style = textStyle.copy(fontSize = 14.sp, lineHeight = 18.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (v.time.isNotEmpty()) Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                BasicText(v.time, style = monoStyle.copy(fontSize = 15.sp), maxLines = 1)
                if ((item?.seconds ?: 0) > 0) BasicText("of ${setTime(item!!.seconds)}", style = L.mono.style(Ink.muted).copy(fontSize = 12.sp), maxLines = 1)
            }
        }
        Lanes(seam, lib, item, enter)
        val counter = l.s != null && LookItem(LookPiece.BEAT, LookSize.FULL) in LookLayout.items   // it says bar, beat and tempo itself
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText(if (counter) v.section?.let { LookPlan.place(it, 0, 0) }.orEmpty() else LookPlan.place(v.section, v.bar, v.beat).ifEmpty { if (item != null) "No beat found here" else "" }, Modifier.weight(1f), whatStyle.copy(color = Ink.textSecondary), maxLines = 1)
            if (v.bpm > 0 && !counter) BasicText("${v.bpm.roundToInt()} BPM", style = whatStyle, maxLines = 1)
        }
        Box {
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(22.dp)) {
                val total = lib?.totalSets ?: 0
                Word(if (total > 0) "Set list, $total ${if (total == 1) "set" else "sets"}" else "Set list", nav.setList)
                if (ReactPrefs.send || ReactPrefs.show) Word("React", nav.react)
                if (PearsEngine.chat != null) Word("Chat") { openChat(ctx, keet, !state.counted) }
                // Which part this phone plays, when it isn't both: it was a chip on the old Home.
                val part = when { l.out.kind == OutputKind.HEADPHONES -> null; state.channel == Renderer.LEFT -> "left"; state.channel == Renderer.RIGHT -> "right"; state.channel == Renderer.WOOFER -> "bass"; else -> null }
                Word(if (part != null) "Sound, $part" else "Sound", if (part != null) nav.stereo else nav.calibration)
            }
            l.mesh?.let { ReactFloats(it, lib, Modifier.matchParentSize()) }
        }
    }
}

@Composable
private fun Word(text: String, go: () -> Unit) = Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = go), Alignment.CenterStart) { BasicText(text, style = L.name.style().copy(fontSize = 15.sp), maxLines = 1) }

/** The flag and the artist. One flag, also for two artists from one country. */
@Composable
internal fun Artist(lib: LibraryStore, item: LibraryItem, sp: Float = 16f, tint: Color = Ink.text) {
    val reg = lib.artistOf(item.id); val artist = item.artist.ifEmpty { reg?.first ?: "" }
    if (artist.isEmpty()) return
    val codes = reg?.second.orEmpty(); val from = codes.joinToString(" and ") { Locale("", it).getDisplayCountry(Locale.UK) }
    Row(Modifier.semantics(mergeDescendants = true) { contentDescription = artist + if (from.isNotEmpty()) ", from $from" else "" }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        codes.firstOrNull()?.let { FlagRect(it, 18.dp, 13.dp) }
        BasicText(artist, style = L.name.style(tint).copy(fontSize = sp.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SetPhoto(lib: LibraryStore?, item: LibraryItem?, size: Dp, radius: Dp, open: (() -> Unit)?) {
    val photo = rememberPhoto(item?.let { lib?.photo(it.id) }, 320); val shape = RoundedCornerShape(radius); val label = item?.artist?.ifEmpty { null } ?: item?.title ?: "Artist"
    Box(Modifier.size(size).clip(shape).background(Ink.surface).then(if (open != null && item != null) Modifier.clickable(role = Role.Button, onClickLabel = "about this set", onClick = open) else Modifier).semantics { contentDescription = "Photo of $label" }, Alignment.Center) {
        if (photo != null) Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else BasicText(initialsOf(label), style = large(L.head, tint = Ink.textSecondary))
    }
}

/** Play and Stop: a ring with its sign. While the music comes in, the ring fills up to the bar line; while there's no clock or no music yet, it's grey and turns. */
@Composable
private fun PlayButton(running: Boolean, locked: Boolean, v: DockView, still: Boolean, onClick: () -> Unit) {
    val state = v.state
    val waiting = !running && (state == DockState.WAITING || state == DockState.DOWNLOADING); val off = !running && locked
    var turn by remember { mutableFloatStateOf(0f) }
    if (waiting && !still) LaunchedEffect(Unit) { while (true) { withFrameNanos { turn = (it / 1_000_000L % 1600L) * 0.225f }; delay(30) } }
    val say = when { running && state == DockState.ENTERING -> "Stop. Coming in on the next bar"; running -> "Stop"; off -> "Play, not yet: the music due now is still arriving"; waiting -> "Play, though the clock isn't ready"; else -> "Play" }
    val c = if (waiting) Ink.muted else Ink.accent
    Canvas(Modifier.size(LS.play.dp).clip(CircleShape).clickable(enabled = !off, role = Role.Button, onClick = onClick).semantics { contentDescription = say }) {
        val w = 2.dp.toPx(); val box = Size(size.width - w, size.height - w); val at = Offset(w / 2, w / 2)
        val entering = running && state == DockState.ENTERING
        when {
            entering -> { drawArc(Ink.grid, 0f, 360f, false, at, box, style = Stroke(w)); drawArc(c, -90f, 360f * (1 - v.ring), false, at, box, style = Stroke(w, cap = StrokeCap.Round)) }
            waiting && !still -> { drawArc(Ink.grid, 0f, 360f, false, at, box, style = Stroke(w)); drawArc(c, turn, 80f, false, at, box, style = Stroke(w, cap = StrokeCap.Round)) }
            else -> drawArc(c, 0f, 360f, false, at, box, style = Stroke(w))
        }
        if (running) 17.dp.toPx().let { q -> drawRoundRect(c, Offset(center.x - q / 2, center.y - q / 2), Size(q, q), CornerRadius(3.dp.toPx())) }
        else 10.dp.toPx().let { r -> Path().apply { moveTo(center.x - r * 0.62f, center.y - r); lineTo(center.x + r * 1.05f, center.y); lineTo(center.x - r * 0.62f, center.y + r); close() }.let { p -> drawPath(p, c); drawPath(p, c, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round)) } }
    }
}

/** The live strip without a box, its lanes named small and in lower case. Its room is always there, so Play never moves. The drawing is the one of LiveSeam.kt. */
@Composable
private fun Lanes(seam: SeamState, lib: LibraryStore?, item: LibraryItem?, enter: () -> Unit) {
    val n = seam.nodes
    Row(
        Modifier.fillMaxWidth().height(LS.strip.dp).then(if (n == null || n.plain) Modifier else Modifier.onGloballyPositioned { seam.bounds = it.boundsInRoot() }
            .pointerInput(Unit) { var pulled = 0f; detectVerticalDragGestures(onDragStart = { pulled = 0f }) { change, dy -> pulled += dy; if (pulled < -24.dp.toPx()) { change.consume(); enter() } } }
            .clickable(role = Role.Button, onClickLabel = "open Visuals", onClick = enter)).semantics(mergeDescendants = true) { contentDescription = if (n != null) "The music as it plays: ${n.names.joinToString(", ")}" + (if (n.plain) ". No picture of this set yet" else "") else "No picture of this set yet" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (n == null) { if (item != null) LookText("The picture of this set isn’t on this phone" + if (lib?.file(item.id)?.exists() == true) "." else " yet.", tint = Ink.muted); return@Row }
        val fixed = (LS.wordGap * 10f / 14f / LocalDensity.current.fontScale).sp   // 10, whatever the text size: the names only have their lane's height
        Column(Modifier.width(50.dp).fillMaxHeight().clearAndSetSemantics {}) { for (name in n.names) Box(Modifier.weight(1f), Alignment.CenterStart) { BasicText(name, style = L.what.style().copy(fontSize = fixed, lineHeight = fixed), maxLines = 1) } }
        Canvas(Modifier.weight(1f).fillMaxHeight()) { drawRoll(n, seam.flow, seam.bpm, seam.toBar, seam.bar, seam.perBar, seam.reveal.value, seam.still, Rect(0f, 0f, size.width, size.height)) }
    }
}

/** One message at a time, always below the player: it can't push Stop away (h99 §6). */
@Composable
private fun MessageSlot(state: BenchState, actions: BenchActions, l: Listening, nav: LookNav) {
    val key = state.stationKey.trim().lowercase(); val lib = l.lib
    HomeCards.recent(key)?.let { WasLine(it) }
    Regex("Taking back your music: (\\d+) of (\\d+) files").find(lib?.status.orEmpty())?.let { TakingBackCard(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
    if (News.phase != News.Phase.IDLE) NewsCard()
    val quiet = l.s?.takeIf { it.quiet }; val notice = Notices.card; val news = OrderNews.upcoming; val off = OrderNews.calledOff
    when {
        quiet != null -> QuietCard(quiet)
        notice != null -> NoticeCard(notice, key, nav.kept)
        news != null && lib != null -> OrderChangeCard(lib, news, l.utc, nav.log)
        off != null && lib != null -> CalledOffCard(off.first, lib.dMs)
        else -> CardSlot(state, actions, nav.find)
    }
}

/** A run of figures, a run of lines, or one card or block. */
@Composable
private fun Pieces(g: List<LookItem>, state: BenchState, l: Listening, v: DockView, nav: LookNav) {
    val first = g.first()
    when (first.size) {
        LookSize.SMALL -> Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(8.dp)) { for (i in g) Figure(i.piece, l, nav, Modifier.weight(1f)) }
        LookSize.LINE -> {
            val lines = g.filter { shows(it.piece, l) }
            if (lines.isNotEmpty()) Column(Modifier.fillMaxWidth().drawBehind { drawLine(Ink.track, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }.padding(top = 6.dp)) { for (i in lines) Line(i.piece, state, l, v, nav) }
        }
        LookSize.FULL -> when (first.piece) {
            LookPiece.CLOCK -> ClockCard(l, nav.signals)
            LookPiece.SOURCES -> SourcesCard(state, l.boot, nav)
            LookPiece.CONNECTED -> l.mesh?.let { MeshCardCompact(it, l.lib, l.playing.takeIf { l.silentS == 0L }, l.s, l.boot, orderEndMs(l.lib), nav.swarm, nav.nudge) }
            LookPiece.REACTIONS -> l.mesh?.let { Emoji(it) }
            LookPiece.LIVE -> LivePictureTile(square = false, nav.visualsFromHome)
            LookPiece.BEAT -> BeatCounter(state, nav.beat)   // the four boxes; hold them to mark bar 1
            LookPiece.SYNC -> Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = nav.signals).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) {
                BasicText(if (l.hearNs.isNaN()) "none yet" else "±" + fmtDuration(l.hearNs), style = large(L.figure))
                LookText("This is how close you are to the others." + if (l.measured) "" else " Your ${l.sound} aren’t measured, so it’s a guess.".replace("speaker aren’t", "speaker isn’t").replace("car aren’t", "car isn’t"))
            }
            else -> {}
        }
    }
}

/** Only the lines that have something to say. */
private fun shows(p: LookPiece, l: Listening) = when (p) {
    LookPiece.ONAIR -> l.lib != null && l.lib.totalSets > 0
    LookPiece.ARRIVING -> l.lib != null && l.lib.partPct >= 0 && l.lib.partTotal > 0
    else -> true
}

@Composable
private fun Figure(p: LookPiece, l: Listening, nav: LookNav, modifier: Modifier) {
    val (parts, words, go) = when (p) {
        LookPiece.CONNECTED -> Triple(listOf(l.mesh?.let { "${it.peers.size}" } ?: "none"), "connected", nav.swarm)
        LookPiece.AHEAD -> Triple(l.ahead, if (l.missing) "arriving" else "ahead", nav.ahead)
        LookPiece.REACTIONS -> Triple(listOf(l.mesh?.let { "${reacts(it)}" } ?: "none"), "reactions", nav.react)
        LookPiece.PARTY -> { val party = rememberParty(); val n = party.guests.size + if (party.joined) 1 else 0; Triple(listOf(if (n > 0) "$n" else "none"), "here", nav.party) }
        else -> return
    }
    val say = "${parts.joinToString(" ")} $words"
    Column(modifier.clickable(role = Role.Button, onClick = go).padding(vertical = 8.dp).clearAndSetSemantics { contentDescription = say }, Arrangement.spacedBy(5.dp)) {
        BasicText(buildAnnotatedString { parts.forEachIndexed { n, t -> if (n == 1) withStyle(SpanStyle(fontSize = 0.55.em, letterSpacing = 0.em)) { append(" $t ") } else append(t) } }, style = large(L.count, 36f), maxLines = 1)
        BasicText(words, style = whatStyle)
    }
}

/** What everyone sent in the last minute, without the "wow" slot no phone here offers. */
internal fun reacts(v: MeshView) = v.reactCounts.withIndex().sumOf { (i, n) -> if (i == FACE) 0 else n }

@Composable
private fun Line(p: LookPiece, state: BenchState, l: Listening, v: DockView, nav: LookNav) {
    val lib = l.lib
    when (p) {
        LookPiece.CLOCK -> { val t = clockNow(l.boot); LookRow("Local time", t.fed, figure = CLOCK.withZone(t.zone).format(t.now), onClick = nav.signals) }
        LookPiece.CONNECTED -> LookRow("Swarm", "Who you get the music from", word = l.mesh?.let { "${it.peers.size} connected" } ?: "not connected yet", onClick = nav.swarm)
        LookPiece.AHEAD -> LookRow("Ahead", "Music already on this phone", figure = l.ahead.joinToString(" "), onClick = nav.ahead)
        LookPiece.REACTIONS -> LookRow("React", "In the last minute", figure = l.mesh?.let { "${reacts(it)}" } ?: "none", onClick = nav.react)
        LookPiece.PARTY -> { val party = rememberParty(); val n = party.guests.size + if (party.joined) 1 else 0; LookRow("Party here", LookPlan.plain(if (party.joined && party.guests.isNotEmpty()) "${party.face.headline}, ${party.face.detail.replaceFirstChar { it.lowercase() }}" else party.face.headline), word = if (n > 0) "$n here" else if (party.near > 0) "${party.near} nearby" else null, onClick = nav.party) }
        LookPiece.ONAIR -> {
            val from = remember(lib?.editions, l.playing?.first?.id) { editionAt(lib!!.editions, l.utc - lib.dMs * 1_000_000L)?.items?.mapNotNull { lib.artistOf(it.id)?.second?.firstOrNull() }?.distinct().orEmpty().map { Locale("", it).getDisplayCountry(Locale.UK) } }
            LookRow("On air today", from.take(4).joinToString(", ") + if (from.size > 4) " and ${from.size - 4} more" else "", word = "${lib!!.totalSets} ${if (lib.totalSets == 1) "set" else "sets"}", onClick = nav.setList)
        }
        LookPiece.ARRIVING -> { val a = rememberArriving(lib!!); LookRow("Arriving", "${lib.partTitle}, ${lib.partPct} %, from ${if (lib.partMesh) "listeners" else "the station"}", figure = LookPlan.rate(a), onClick = nav.ahead) }
        LookPiece.NEWS -> LookRow("News on the button", if (News.on) News.feed(lib)?.first ?: "Pick where the news comes from" else "Your headphone button can play the news", word = if (News.on) "on" else "off", onClick = nav.news)
        LookPiece.EVENT -> { val e = state.eventLog?.latest(); LookRow("Last event", e?.text ?: "Nothing yet", figure = e?.let { eventTime(it).take(5) }, onClick = nav.log) }
        LookPiece.BEAT -> LookRow("Beat", LookPlan.place(null, v.bar, v.beat).ifEmpty { "No beat found here" }, figure = if (v.bpm > 0) "${v.bpm.roundToInt()} BPM" else null, onClick = nav.beat)
        LookPiece.SYNC -> LookRow("Sync", "How close you are to the others", figure = if (l.hearNs.isNaN()) "not yet" else "±" + fmtDuration(l.hearNs), onClick = nav.signals)
        else -> {}
    }
}

/** Bytes a second of the set coming in now, over the last few seconds. */
@Composable
internal fun rememberArriving(lib: LibraryStore): Double {
    var rate by remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(lib) {
        var was = lib.partBytes; var at = SystemClock.elapsedRealtime(); var id = lib.partTitle
        while (true) {
            delay(1000)
            val b = lib.partBytes; val t = SystemClock.elapsedRealtime()
            rate = if (id != lib.partTitle || b < was) 0.0 else 0.6 * rate + 0.4 * (b - was) * 1000.0 / (t - at).coerceAtLeast(1)
            was = b; at = t; id = lib.partTitle
        }
    }
    return rate
}

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

/** The time as the music runs on it, and in words what feeds it. Before any source, the phone's own clock, said as such. */
internal class ClockNow(val now: Instant, val zone: ZoneId, val synced: Boolean, val kind: SourceKind?, val errNs: Double, val fed: String)
internal fun clockNow(boot: Long): ClockNow {
    val fit = FlowTime.fit(); val mode = FlowTime.shown(boot); val ok = fit != null && mode != null
    val err = fit?.errAt(boot) ?: Double.NaN
    val by = when (mode) {
        null -> ""; ClockMode.GPS -> "fed by satellites"; ClockMode.NTP -> "fed by the internet"; ClockMode.PEER -> "borrowed from ${FlowTime.peerNym?.let(::nymCase) ?: "a phone nearby"}"
        ClockMode.HOLD -> "held since the last " + (when (FlowTime.chosen) { Source.GPS -> "satellite time"; Source.NTP -> "internet time"; else -> "borrowed time" })
    }
    return ClockNow(if (ok) Instant.ofEpochSecond(0, fit!!.utcAt(boot)) else Instant.now(), ZoneId.systemDefault(), ok, mode?.let { Flood.kindOf(it) }, err, if (ok) "$by, to within ±${fmtDuration(err)}" else "this phone’s own clock, may be seconds off")
}

/** The clock, filled with the colour of what feeds it. Where the flood can't run (an older phone, Battery Saver, No flashing) its picture stands still: a surface as high as the clock is good. */
@Composable
private fun ClockCard(l: Listening, open: () -> Unit) {
    val t = clockNow(l.boot)
    val where = zoneCity(t.zone)
    val flood = rememberClockFlood(FloodMap.home, false, 60, 200L, Flood.GAP_NS, l.s?.gaps).takeIf { t.synced }
    SideEffect { HomeFlood.run = flood }
    DisposableEffect(Unit) { onDispose { HomeFlood.run = null; FloodMap.home.clock = null } }
    val shape = RoundedCornerShape(LS.cardRadius.dp); val tint = t.kind?.let(::lookColour); val level = Flood.level(t.errNs)
    val day = listOfNotNull(where, DAY.withZone(t.zone).format(t.now)).joinToString(", ")
    val say = "${DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(t.zone).format(t.now)}, $day. ${t.fed}. Opens Time signals."
    Box(Modifier.outset(LS.cardOut.dp).then(if (flood != null) Modifier.flood(flood, LS.cardRadius, Ink.surface, Ink.surface) else Modifier.clip(shape).background(Ink.surface).drawBehind { if (tint != null) plainFlood(tint, level) })
        .clickable(role = Role.Button, onClick = open).clearAndSetSemantics { contentDescription = say; role = Role.Button }) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 20.dp), Arrangement.spacedBy(6.dp)) {
            BasicText(day, style = L.text.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BoxWithConstraints {
                // 66, or as wide as the card: eight characters of fixed width.
                val sp = minOf(66f, maxWidth.value / LocalDensity.current.fontScale.coerceAtMost(1.3f) / 4.05f)
                BasicText(CLOCK.withZone(t.zone).format(t.now), Modifier.offset(x = (-3).dp), large(L.figure, sp, if (t.synced) Ink.text else Ink.muted).copy(letterSpacing = (-0.05).em, lineHeight = 1.em), maxLines = 1, softWrap = false)
            }
            BasicText(t.fed, style = L.text.style(Ink.text), maxLines = 2)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.plainFlood(c: Color, level: Float) {
    val y = size.height * (1 - 0.72f * level); val a = 5.dp.toPx()
    fun h(x: Float) = y + a * sin(2 * PI.toFloat() * (x / size.width * 1.4f + 0.1f))
    val line = Path().apply { moveTo(0f, h(0f)); var x = 0f; while (x < size.width) { x += 6f; lineTo(x, h(x)) } }
    drawPath(Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }, Brush.verticalGradient(listOf(c.copy(alpha = 0.34f), c.copy(alpha = 0.03f)), y - a, size.height))
    drawPath(line, c.copy(alpha = 0.75f), style = Stroke(1.5.dp.toPx()))
}

private fun wordOf(t: SourceTile) = when (t.word) {
    SourceWord.IN_CHARGE -> "sets the time"; SourceWord.TAKING_OVER -> "taking over"; SourceWord.SEARCHING -> "looking"; SourceWord.OFF -> "off"
    SourceWord.READY -> if (t.kind == SourceKind.NEARBY) "spare" else "ready"
}

/** Internet, Nearby and Hold in one row (the user's layout, 26 Dec), and the satellites below with their sky. The one in charge has the filled dot. */
@Composable
private fun SourcesCard(state: BenchState, boot: Long, nav: LookNav) {
    val src = rememberSources(state, boot)
    val ring = FlowTime.challenger?.let { ((src.now - src.since) / 1e10).toFloat().coerceIn(0f, 1f) } ?: 0f
    @Composable fun Mark(t: SourceTile) = Canvas(Modifier.size(9.dp)) {
        val w = 1.5.dp.toPx(); val c = lookColour(t.kind)
        when (t.word) {
            SourceWord.IN_CHARGE -> drawCircle(c)
            SourceWord.TAKING_OVER -> { drawCircle(Ink.grid, (size.minDimension - w) / 2, style = Stroke(w)); drawArc(c, -90f, 360f * ring, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w)) }
            else -> drawCircle(if (t.word == SourceWord.READY) c else Ink.muted, (size.minDimension - w) / 2, style = Stroke(w))
        }
    }
    @Composable fun Name(t: SourceTile) = Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) { Mark(t); BasicText(t.kind.label, style = L.text.style(Ink.text), maxLines = 1) }
    LookCard {
        val three = src.tiles.drop(1); val narrow = bigText()
        @Composable fun One(t: SourceTile, m: Modifier) = Column(m.floodSource(HomeFlood.run, FloodMap.home, t.kind, 8f).clickable(role = Role.Button, onClick = nav.signals).clearAndSetSemantics { contentDescription = sourceTalk(t) }, Arrangement.spacedBy(3.dp)) {
            Name(t)
            if (t.errNs != null) BasicText("±" + fmtDuration(t.errNs), style = monoStyle, maxLines = 1) else BasicText(wordOf(t), style = L.text.style(Ink.muted), maxLines = 1)
            if (t.word != SourceWord.READY || t.errNs != null || t.kind == SourceKind.NEARBY) BasicText(LookPlan.plain(t.detail).removeSuffix(", spare"), style = whatStyle.copy(color = if (t.word == SourceWord.TAKING_OVER) lookColour(t.kind) else whatStyle.color, lineHeight = 17.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (t.kind == SourceKind.HOLD && t.word == SourceWord.IN_CHARGE && src.chosen != null) FlowTime.fit()?.let { HoldLine(it, FlowTime.lastInputBoot(src.chosen), src.now) }
        }
        if (narrow) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) { for (t in three) One(t, Modifier.fillMaxWidth()) }
        else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { for (t in three) One(t, Modifier.weight(1f)) }
        // The countdown is told at its start and at the switch, not every second.
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.track).clearAndSetSemantics { contentDescription = src.news; liveRegion = LiveRegionMode.Polite })
        val sat = src.tiles[0]
        Row(Modifier.fillMaxWidth().floodSource(HomeFlood.run, FloodMap.home, SourceKind.SATELLITES, 8f).clickable(role = Role.Button, onClick = nav.satellites).clearAndSetSemantics { contentDescription = sourceTalk(sat) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Name(sat)
                BasicText(if (sat.errNs != null) "±" + fmtDuration(sat.errNs) else wordOf(sat), style = large(L.head, 30f).copy(fontWeight = androidx.compose.ui.text.font.FontWeight(400)), maxLines = 1)
                BasicText((if (sat.word == SourceWord.IN_CHARGE) "set the time, " else "") + LookPlan.plain(sat.detail), style = whatStyle, maxLines = 3)
                sat.second?.let { BasicText(LookPlan.plain(it), style = whatStyle.copy(color = when (sat.secondTone) { SourceTone.HINT -> Ink.warn; SourceTone.STATE -> lookColour(sat.kind); SourceTone.QUIET -> Ink.muted }), maxLines = 2) }
            }
            SourceSky(src.sats, sat.word, src.now, Modifier.size(96.dp))
        }
    }
}
