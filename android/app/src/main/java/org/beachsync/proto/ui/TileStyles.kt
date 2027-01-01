package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.ReactFloats
import org.beachsync.proto.ui.look.SetPhoto
import org.beachsync.proto.ui.look.cardOut
import kotlin.math.roundToInt

/*
 * Each tile of Home in the style its listener picked in Arrange Home (user, 26 Dec 2026): Line, Small, Standard, Clean. Standard is the tile as it was tuned over the autumn and stays in its
 * own file; Clean is Desktop's design (ui/look/) in a card; here are the lines and small ones, for as much as possible on one screen.
 */

private val TILE = RoundedCornerShape(Tokens.Radius.tile.dp)
private fun Modifier.tile(open: (() -> Unit)?) = fillMaxWidth().background(Ink.surface, TILE).border(Tokens.Stroke.card.dp, Ink.cardBorder, TILE).then(if (open != null) Modifier.clickable(role = Role.Button, onClick = open) else Modifier)

/** One line: its name, what is true now, and what else is known at the end. */
@Composable
internal fun LineTile(label: String, value: String, more: String = "", tint: Color = Ink.text, open: () -> Unit) =
    Row(Modifier.tile(open).heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 8.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        BasicText(label, style = Tokens.Text.cardLabel.style(), maxLines = 1)
        BasicText(value, Modifier.weight(1f), Tokens.Text.bodyStrong.style(tint).copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (more.isNotEmpty()) BasicText(more, style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 11.5.sp), maxLines = 1)
        BasicText("›", style = Tokens.Text.small.style(Ink.muted))
    }

/** Desktop's drawing of a tile, in a card of this Home. Its own cards don't reach past the column here. */
@Composable
internal fun CleanTile(card: Boolean = true, content: @Composable () -> Unit) = CompositionLocalProvider(cardOut provides 0.dp) {
    if (!card) content() else Box(Modifier.fillMaxWidth().background(Ink.surface, RoundedCornerShape(22.dp)).padding(horizontal = 18.dp, vertical = 12.dp)) { content() }
}

/** Something with no picture of its own, large: the figure, and under it what it means. */
@Composable
internal fun CleanFigure(name: String, value: String, more: String, open: () -> Unit) = CleanTile {
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
        BasicText(name, style = org.beachsync.proto.ui.look.nameStyle); BasicText(value, style = org.beachsync.proto.ui.look.large(LookTokens.Text.count, 36f), maxLines = 2, overflow = TextOverflow.Ellipsis); BasicText(more, style = org.beachsync.proto.ui.look.whatStyle)
    }
}

/** The bar, beat and tempo at the ear, new only when the beat is: a line or a small tile needn't be drawn 60 times a second. */
internal data class BeatLight(val bar: Long, val beat: Int, val beats: Int, val bpm: Int, val grid: Boolean)
@Composable
internal fun rememberBeat(state: BenchState): BeatLight? {
    var now by remember { mutableStateOf<BeatLight?>(null) }
    LaunchedEffect(state.session, state.library) {
        if (state.session == null) { now = null; return@LaunchedEffect }
        while (true) {
            val boot = Session.nowBoot(); val s = state.session
            val heard = s != null && boot >= s.play.heardFromBoot && boot - s.play.lastHeardBoot <= Playout.HEARD_GAP_NS
            val h = if (heard) FlowTime.fit()?.let { beatHere(state, it.utcAt(boot)) } else null
            now = h?.let { b -> b.pos?.takeIf { it.bar >= 0 }.let { BeatLight(it?.bar?.toLong() ?: -1, it?.beatInBar ?: -1, it?.beats ?: 4, it?.bpm?.roundToInt() ?: 0, b.hasGrid) } }
            withFrameNanos { }
        }
    }
    return now
}

/** The beat counter as one line: its beats as lights, the bar, the tempo. */
@Composable
internal fun BeatLine(state: BenchState, open: () -> Unit) {
    if (state.session == null) return
    val b = rememberBeat(state); val on = b != null && b.beat >= 0
    Row(Modifier.tile(open).heightIn(min = 44.dp).padding(horizontal = 12.dp).clearAndSetSemantics { contentDescription = if (on) "Beat counter, ${b!!.bpm} beats per minute. Opens the beat page" else "Beat counter. Opens the beat page" }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        BasicText("BAR", style = Tokens.Text.cardLabel.style()); BasicText(if (on) "${b!!.bar + 1}" else "—", Modifier.widthIn(min = 36.dp), Tokens.Text.value.style(if (on) Ink.text else Ink.muted).copy(fontSize = 15.sp), maxLines = 1)
        val n = b?.beats ?: 4; val accent = Ink.accent; val dim = Ink.track
        Canvas(Modifier.weight(1f).height(14.dp)) {
            val gap = 5.dp.toPx(); val w = (size.width - gap * (n - 1)) / n; val r = CornerRadius(4.dp.toPx())
            for (i in 0 until n) drawRoundRect(if (on && i == b!!.beat) accent else if (on && i < b!!.beat) accent.copy(alpha = 0.3f) else dim, Offset(i * (w + gap), 0f), Size(w, size.height), r)
        }
        BasicText(if (on) "${b!!.bpm} BPM" else "—", style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 12.sp), maxLines = 1)
    }
}

/** The four sources on one line, each with its state; the one in charge in its colour. They flash as the large ones do. */
@Composable
internal fun SourcesLine(state: BenchState, boot: Long, signals: () -> Unit, satellites: () -> Unit) {
    val src = rememberSources(state, boot); val pulse = secondPulse(boot, src.mode != null)
    Row(Modifier.tile(null).heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        for (t in src.tiles.drop(1) + src.tiles.first()) {
            val lead = t.word == SourceWord.IN_CHARGE; val c = if (lead) sourceColour(t.kind) else if (t.word == SourceWord.TAKING_OVER) Ink.cyan else Ink.muted
            Column(Modifier.weight(if (t.kind == SourceKind.SATELLITES) 1.15f else 1f).floodSource(HomeFlood.run, FloodMap.home, t.kind, 8f).clickable(role = Role.Button, onClick = if (t.kind == SourceKind.SATELLITES) satellites else signals)
                .padding(horizontal = 6.dp, vertical = 7.dp).clearAndSetSemantics { contentDescription = sourceTalk(t) }, Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(7.dp)) { if (lead) { drawCircle(c.copy(alpha = 0.35f * pulse()), 7.dp.toPx()); drawCircle(c) } else drawCircle(c, size.minDimension / 2 - 0.6.dp.toPx(), style = Stroke(1.2.dp.toPx())) }
                    BasicText(t.kind.label, style = Tokens.Text.small.style(if (lead) Ink.text else Ink.textSecondary).copy(fontSize = 11.5.sp), maxLines = 1, softWrap = false)
                }
                BasicText(t.errNs?.let { "±" + fmtDuration(it) } ?: if (t.word == SourceWord.SEARCHING) "looking" else t.word.text.lowercase(), style = Tokens.Text.valueSmall.style(if (lead) c else Ink.muted).copy(fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The five signs on one line, with their counts; what others send rises over them. */
@Composable
internal fun ReactLine(v: MeshView, lib: LibraryStore?) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { ReactPrefs.load(ctx) }
    var sent by remember { mutableIntStateOf(-1) }
    LaunchedEffect(sent) { if (sent >= 0) { delay(3000); sent = -1 } }
    Box {
        Row(Modifier.tile(null).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in EMOJI.indices) if (i != FACE && (ReactPrefs.send || ReactPrefs.show)) Row(
                Modifier.weight(1f).height(48.dp).alpha(if (sent >= 0 && sent != i) 0.35f else 1f).clickable(enabled = sent < 0 && ReactPrefs.send, role = Role.Button) { sent = i; PearsEngine.react(i) }
                    .clearAndSetSemantics { contentDescription = "React ${REACT_NAMES[i]}, ${v.reactCounts[i]} in the last minute"; onClick { if (sent < 0 && ReactPrefs.send) { sent = i; PearsEngine.react(i) }; true } },
                Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
            ) { ReactGlyph(i, 24.dp); if (ReactPrefs.show && v.reactCounts[i] > 0) BasicText(reactCount(v.reactCounts[i]), style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 11.sp), maxLines = 1) }
            KeetBird(30.dp)
        }
        ReactFloats(v, lib, Modifier.matchParentSize())
    }
}

/** Both newsrooms on one line, held for two seconds as ever. */
@Composable
internal fun NewsLine() {
    val ctx = androidx.compose.ui.platform.LocalContext.current; rememberTick(500).value
    val busy = News.phase != News.Phase.IDLE
    Row(Modifier.tile(null).padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { BasicText("PLAY NEWS", style = Tokens.Text.cardLabel.style()); BasicText(if (busy) "hold to stop" else "hold for 2 s", style = Tokens.Text.small.style(if (busy) Ink.accent else Ink.muted).copy(fontSize = 11.sp), maxLines = 1) }
        for (s in listOf(News.Source.BBC, News.Source.NPR)) HoldButton(Modifier.width(106.dp).semantics { contentDescription = if (busy) "Stop the news" else "Play the latest news from ${s.name}"; onClick { News.playFrom(ctx, s); true } }, { News.playFrom(ctx, s) }, 44.dp) { if (s == News.Source.BBC) BbcMark() else NprMark() }
    }
}

/** Where today's artists come from, on one line. */
@Composable
internal fun OnAirLine(lib: LibraryStore?, utc: Long, playing: LibraryItem?, open: () -> Unit) {
    val (flags, sets) = onAirFlags(lib, utc) ?: return; val now = playing?.let { lib?.artistOf(it.id)?.second?.firstOrNull() }
    Row(Modifier.tile(open).heightIn(min = 44.dp).padding(horizontal = 12.dp).clearAndSetSemantics { contentDescription = "On air today: $sets sets, artists from ${flags.joinToString(", ") { countryName(it) }}. Opens the set list" }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        BasicText("ON AIR", Modifier.padding(end = 4.dp), Tokens.Text.cardLabel.style(), maxLines = 1)
        for (c in flags.take(7)) Box(Modifier.border(1.5.dp, if (c == now) Ink.accent else Color.Transparent, RoundedCornerShape(5.dp)).padding(2.5.dp)) { FlagRect(c, 20.dp, 15.dp) }
        Spacer(Modifier.weight(1f)); BasicText("$sets sets ›", style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 11.5.sp), maxLines = 1)
    }
}

/** Today's countries, each once, in the order they play, and how many sets; null before there is an order. */
internal fun onAirFlags(lib: LibraryStore?, utc: Long): Pair<List<String>, Int>? =
    lib?.let { l -> editionAt(l.editions, utc - l.dMs * 1_000_000L)?.let { ed -> ed.items.mapNotNull { l.artistOf(it.id)?.second?.firstOrNull() }.distinct() to ed.items.size } }

/** Now playing and Play on one line: the photo, the set, how this phone is doing, and Play. The photo opens the artist, the words the visuals, or the set list without any. */
@Composable
internal fun PlayLine(seam: SeamState, lib: LibraryStore?, item: LibraryItem?, silentS: Long, s: Session?, v: DockView, locked: Boolean, listen: () -> Unit, openArtist: () -> Unit, openVisual: () -> Unit, openSetList: () -> Unit) {
    val enter = rememberEnter(seam, lib, openVisual); val pictures = seam.nodes != null
    val reg = item?.let { lib?.artistOf(it.id) }; val artist = item?.artist?.ifEmpty { null } ?: reg?.first.orEmpty()
    Row(Modifier.tile(null).padding(8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        SetPhoto(lib, item, 56.dp, 10.dp, openArtist)
        Column(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = if (pictures) "open the visuals" else "open the set list", onClick = if (pictures) enter else openSetList).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
            BasicText(item?.let { setName(it.title, artist) } ?: org.beachsync.proto.PearsEngine.STATION_NAME, style = Tokens.Text.bodyStrong.style().copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                reg?.second?.firstOrNull()?.let { FlagRect(it, 16.dp, 12.dp) }
                BasicText(if (silentS > 0) "Starts in ${silentS / 60}:${"%02d".format(java.util.Locale.ROOT, silentS % 60)}" else artist, Modifier.weight(1f, false), Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (v.time.isNotEmpty()) BasicText(v.time, style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 12.sp), maxLines = 1)
            }
            BasicText(v.detail, style = Tokens.Text.small.style(if (v.state == DockState.PLAYING) Ink.accent else Ink.muted).copy(fontSize = 11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DockButton(s != null, v.state, locked, v, seam.still) { pressPlay(seam, s, v, listen) }
    }
}

/** What a style looks like, as a sign: a line, a small one, a card, a big one with a big figure in it. */
@Composable
internal fun StyleSign(s: TileSize, on: Boolean) = Canvas(Modifier.size(22.dp, 20.dp)) {
    val c = if (on) Ink.accent else Ink.muted; val w = 1.4.dp.toPx(); val r = CornerRadius(2.5.dp.toPx())
    fun box(wide: Dp, high: Dp) { val z = Size(wide.toPx() - w, high.toPx() - w); val at = Offset((size.width - z.width) / 2, (size.height - z.height) / 2); if (on) drawRoundRect(c.copy(alpha = 0.35f), at, z, r); drawRoundRect(c, at, z, r, style = Stroke(w)) }
    when (s) {
        TileSize.LINE -> box(22.dp, 6.dp); TileSize.SMALL -> box(9.dp, 10.dp); TileSize.FULL, TileSize.SHORT -> box(22.dp, 12.dp)
        // The phone itself, full.
        TileSize.JUMBO -> { box(12.dp, 20.dp); drawLine(c, Offset(center.x - 2.dp.toPx(), 17.dp.toPx()), Offset(center.x + 2.dp.toPx(), 17.dp.toPx()), 1.2.dp.toPx()) }
        TileSize.LARGE, TileSize.TALL -> { box(22.dp, 20.dp); drawLine(c, Offset(6.dp.toPx(), 7.dp.toPx()), Offset(12.dp.toPx(), 7.dp.toPx()), 3.dp.toPx()); drawLine(c, Offset(6.dp.toPx(), 13.dp.toPx()), Offset(16.dp.toPx(), 13.dp.toPx()), 1.4.dp.toPx()) }
    }
}

/** Settings › Screen: the look of the whole app, each with a drawing of what fits on one screen. */
@Composable
internal fun LookChoice(now: HomePreset, pick: (HomePreset) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
    BasicText("Look", style = Tokens.Text.bodyStrong.style())
    // Three to a row: five beside each other break their names on a small phone.
    for (three in HomePreset.entries.chunked(3)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        for (p in three) {
            val on = p == now; val shape = RoundedCornerShape(12.dp); val c = if (on) Ink.accent else Ink.muted
            Column(Modifier.weight(1f).clickable(role = Role.RadioButton) { pick(p) }.clearAndSetSemantics { contentDescription = "${p.label}. ${p.what}" + if (on) ". Chosen" else ""; onClick { pick(p); true } }, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                Canvas(Modifier.fillMaxWidth().height(112.dp).background(Ink.bg, shape).border(if (on) 2.dp else 1.dp, if (on) Ink.accent else Ink.border, shape).padding(8.dp)) {
                    val g = 3.dp.toPx(); val r = CornerRadius(2.5.dp.toPx())
                    fun rows(vararg h: Pair<Float, Int>) { var y = 0f; for ((f, n) in h) { val high = f * size.height - g; val w = (size.width - g * (n - 1)) / n; for (i in 0 until n) drawRoundRect(c.copy(alpha = if (y == 0f) 0.8f else 0.32f), Offset(i * (w + g), y), Size(w, high), r); y += high + g } }
                    when (p) {
                        // One picture from edge to edge, with its answer at the top.
                        HomePreset.JUMBO -> { drawRoundRect(c.copy(alpha = 0.32f), Offset.Zero, size, CornerRadius(6.dp.toPx())); drawRoundRect(c.copy(alpha = 0.9f), Offset(6.dp.toPx(), 8.dp.toPx()), Size(size.width * 0.5f, 7.dp.toPx()), r); for (k in 1..3) drawCircle(c.copy(alpha = 0.8f), k * size.width * 0.13f, Offset(size.width / 2, size.height * 0.62f), style = Stroke(1.5.dp.toPx())) }
                        HomePreset.COMPACT -> rows(0.14f to 1, 0.09f to 1, 0.09f to 1, 0.09f to 1, 0.12f to 3, 0.12f to 3, 0.1f to 1, 0.12f to 1, 0.12f to 3)
                        // The player's box, the round dial, and the rest under it.
                        HomePreset.BEFORE -> { drawRoundRect(c.copy(alpha = 0.8f), Offset.Zero, Size(size.width, size.height * 0.2f), r); drawCircle(c.copy(alpha = 0.6f), size.height * 0.17f, Offset(size.width / 2, size.height * 0.42f), style = Stroke(2.dp.toPx())); for (k in 0..3) drawRoundRect(c.copy(alpha = 0.32f), Offset(0f, size.height * (0.64f + 0.095f * k)), Size(size.width, size.height * 0.07f), r) }
                        HomePreset.STANDARD -> rows(0.2f to 1, 0.16f to 1, 0.2f to 1, 0.28f to 1, 0.16f to 3)
                        HomePreset.CLEAN -> { drawRoundRect(c.copy(alpha = 0.8f), Offset.Zero, Size(size.width * 0.7f, 10.dp.toPx()), r); drawCircle(c.copy(alpha = 0.8f), 8.dp.toPx(), Offset(8.dp.toPx(), 28.dp.toPx()), style = Stroke(2.dp.toPx())); drawRoundRect(c.copy(alpha = 0.32f), Offset(0f, 46.dp.toPx()), Size(size.width, size.height - 46.dp.toPx()), CornerRadius(5.dp.toPx())) }
                    }
                }
                BasicText(p.label, style = Tokens.Text.bodyStrong.style(if (on) Ink.accent else Ink.text).copy(fontSize = 13.5.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 2)
            }
        }
        repeat(3 - three.size) { Spacer(Modifier.weight(1f)) }
    }
    BasicText(now.what + if (now == HomePreset.BEFORE) ". Its other pages are V2.0’s." else ". Each tile can still have its own style in Arrange Home.", style = Tokens.Text.small.style(Ink.textSecondary))
}
