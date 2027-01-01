package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.Listening
import org.beachsync.proto.ui.look.NewLook
import org.beachsync.proto.ui.look.ReactFloats
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The Jumbo tiles (user, 27 Dec 2026; BL-248): each designed for the whole screen, or half of it when the phone is on its side. One idea a tile: a picture from edge to edge that is made of the
 * tile's own real figures, the answer large at the top left, and what else is worth knowing at the foot, above the player's line. JumboPlan.kt is where things stand; both Homes use these.
 * Pictures that move ask for a frame only while their screen is the one in view, nothing is being swiped and the sound has had no gap ([frames]); the others change once a second.
 */

internal val GROUND = Color(0xFF05070A)
internal val LIFT = Shadow(Color(0xD0000000), Offset.Zero, 16f)

/** The tile [wide] by [high], and what the words and the phone's bars take of it at each edge: the picture goes everywhere, what matters in it stays clear of those. */
internal class Clear(val wide: Dp, val high: Dp, val start: Dp, val top: Dp, val end: Dp, val bottom: Dp) {
    val roomWide get() = (wide - start - end).coerceAtLeast(40.dp)
    val roomHigh get() = (high - top - bottom).coerceAtLeast(40.dp)
    /** The middle of what's clear, and the largest circle round it that is still all in view. */
    fun DrawScope.middle() = Offset(size.width / 2, top.toPx() + roomHigh.toPx() / 2)
    fun DrawScope.round(margin: Dp = 14.dp) = (min(wide.toPx() / 2, roomHigh.toPx() / 2) - margin.toPx()).coerceAtLeast(20f)
}

/** True in a Jumbo's foot when it stands beside the picture, in a narrow column. */
internal val LocalBeside = androidx.compose.runtime.compositionLocalOf { false }

/** The boot clock for a picture that moves, about 30 times a second; four times when it must keep [calm]; and not at all while nobody can see it. */
@Composable
internal fun frames(state: BenchState?, calm: Boolean): LongState {
    val t = remember { mutableLongStateOf(Session.nowBoot()) }
    val seen by rememberUpdatedState(inView.current); val flight by rememberUpdatedState(inFlight.current); val gaps by rememberUpdatedState(state?.session?.gaps)
    LaunchedEffect(calm) {
        var odd = false
        while (true) {
            if (!seen() || flight()) delay(120)
            else if (calm || gaps?.still == true) { t.longValue = Session.nowBoot(); delay(250) }
            else withFrameNanos { odd = !odd; if (odd) t.longValue = Session.nowBoot() }
        }
    }
    return t
}

/** One line as large as [sp], or as much smaller as it takes to fit [wide]. Figures all count as equally wide, so a clock doesn't breathe. */
@Composable
internal fun Big(text: String, sp: Float, wide: Dp, tint: Color = Ink.text, modifier: Modifier = Modifier, base: TextStyle = Tokens.Text.screenTitle.style()) {
    val m = rememberTextMeasurer(); val d = LocalDensity.current; val shape = text.map { if (it.isDigit()) '0' else it }.joinToString("")
    fun at(z: Float) = base.copy(color = tint, fontSize = z.sp, lineHeight = (z * 1.08f).sp, letterSpacing = (-0.035).em, shadow = LIFT)
    val z = remember(shape, sp, wide, d.fontScale) { val w = m.measure(shape, at(sp), maxLines = 1, softWrap = false).size.width; val most = with(d) { wide.toPx() }; if (w <= most) sp else (sp * most / w * 0.985f) }
    BasicText(text, modifier, at(z), maxLines = 1, softWrap = false)
}

/** A tile that isn't given a screen, as in a column of a large screen: a high card with the same picture. */
@Composable
internal fun JumboCard(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Box(Modifier.fillMaxWidth().height(460.dp).clip(shape).border(Tokens.Stroke.card.dp, Ink.cardBorder, shape)) { CompositionLocalProvider(LocalRoom provides PaddingValues(14.dp)) { content() } }
}

/** A tile's whole screen made small, for Arrange: as it will be, but still and not to be touched. */
@Composable
internal fun JumboSmall(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(Modifier.fillMaxWidth().height(268.dp), Alignment.Center) {
        Box(Modifier.width(134.dp).fillMaxHeight().clip(shape).background(GROUND).border(1.dp, Ink.border, shape).clearAndSetSemantics {}.layout { m, c ->
            val s = c.maxWidth / 372.dp.toPx(); val p = m.measure(Constraints.fixed((c.maxWidth / s).roundToInt(), (c.maxHeight / s).roundToInt()))
            layout(c.maxWidth, c.maxHeight) { p.placeWithLayer(0, 0) { scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0f, 0f) } }
        }) { CompositionLocalProvider(LocalRoom provides PaddingValues(start = 18.dp, end = 18.dp, top = 26.dp, bottom = 26.dp), inView provides { false }, LocalSmall provides true) { content() } }
    }
}

/**
 * The frame every Jumbo tile stands in. [name] with [answer] large under it and [under] below; the three together open the tile's page. [foot] is what's at the bottom. [picture] is drawn
 * first, from edge to edge, and knows what to keep clear of. Where there's more width than height, as in half a phone on its side, the words stand beside the picture and not above and below it.
 */
@Composable
internal fun Jumbo(
    name: String, answer: String, under: String, open: (() -> Unit)?, opens: String, tint: Color = Ink.text, talk: String? = null,
    foot: (@Composable ColumnScope.() -> Unit)? = null, picture: @Composable BoxScope.(Clear) -> Unit,
) {
    val room = LocalRoom.current ?: return JumboCard { Jumbo(name, answer, under, open, opens, tint, talk, foot, picture) }
    val d = LocalDensity.current; val plain = NewLook.on
    var head by remember { mutableIntStateOf(0) }; var low by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize().background(GROUND).clipToBounds()) {
        val start = room.calculateLeftPadding(LayoutDirection.Ltr); val end = room.calculateRightPadding(LayoutDirection.Ltr); val short = maxHeight < 500.dp
        val guess = room.calculateTopPadding() + ((if (short) 84 else 104) * d.fontScale).dp
        val beside = maxHeight < 440.dp && maxWidth > maxHeight; val words = if (beside) (maxWidth - start - end) * (if (d.fontScale >= 1.3f) 0.5f else 0.45f) else maxWidth - start - end
        if (beside) {
            val wide = maxWidth - start - words
            Box(Modifier.align(Alignment.TopEnd).width(wide).fillMaxHeight()) { picture(Clear(wide, this@BoxWithConstraints.maxHeight, 14.dp, room.calculateTopPadding() + 6.dp, end + 6.dp, room.calculateBottomPadding() + 6.dp)) }
            // What reaches further than its side fades out behind the words.
            Box(Modifier.width(start + words + 14.dp).fillMaxHeight().background(Brush.horizontalGradient(0f to GROUND, 0.72f to GROUND.copy(alpha = 0.86f), 1f to Color.Transparent)))
        } else picture(Clear(maxWidth, maxHeight, start, if (head > 0) with(d) { head.toDp() } else guess, end, if (foot != null && low > 0) with(d) { low.toDp() } else room.calculateBottomPadding()))
        Column(
            Modifier.then(if (beside) Modifier.width(start + words) else Modifier.fillMaxWidth()).onSizeChanged { head = it.height }.padding(start = start, end = if (beside) 0.dp else end, top = room.calculateTopPadding())
                .then(if (open != null) Modifier.clickable(role = Role.Button, onClickLabel = opens, onClick = open) else Modifier).padding(top = 10.dp, bottom = 6.dp)
                .then(if (talk != null) Modifier.clearAndSetSemantics { contentDescription = talk; if (open != null) { role = Role.Button; onClick(opens) { open(); true } } } else Modifier.semantics(mergeDescendants = true) {}),
            Arrangement.spacedBy(2.dp),
        ) {
            BasicText(if (plain) name else name.uppercase() + if (open != null) " ›" else "", style = (if (plain) Tokens.Text.body.style(Ink.textSecondary) else Tokens.Text.cardLabel.style(Ink.textSecondary)).copy(shadow = LIFT), maxLines = 1)
            Big(answer, if (short) 36f else 46f, words, tint)
            if (under.isNotEmpty()) BasicText(under, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 14.sp, lineHeight = 19.sp, shadow = LIFT), maxLines = if (beside) 4 else 2, overflow = TextOverflow.Ellipsis)
        }
        if (foot != null) Column(
            Modifier.align(Alignment.BottomStart).then(if (beside) Modifier.width(start + words) else Modifier.fillMaxWidth()).onSizeChanged { low = it.height }.padding(start = start, end = if (beside) 0.dp else end, bottom = room.calculateBottomPadding()).padding(top = 8.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp)) { CompositionLocalProvider(LocalBeside provides beside) { foot() } }
    }
}

/** The words at a Jumbo's foot. */
@Composable
internal fun FootText(text: String, tint: Color = Ink.textSecondary, lines: Int = 3) = BasicText(text, style = Tokens.Text.small.style(tint).copy(fontSize = 14.sp, lineHeight = 19.sp, shadow = LIFT), maxLines = lines, overflow = TextOverflow.Ellipsis)

internal fun figure(sp: Float, tint: Color = Ink.text) = Tokens.Text.value.style(tint).copy(fontSize = sp.sp, shadow = LIFT)

// -- Now playing: whoever is on, filling the screen --

/** The artist from edge to edge, the set's name as large as it fits, Play in reach of a thumb (the bar that leads into the set is on "Enter the set"; user, 1 Jan 2027). [top]: the buttons, the station and its messages, which stand on the picture; [chips]: Keet, stereo, kept. The set list has a tile of its own (SetTile.kt). */
@Composable
internal fun JumboPlay(l: Listening, seam: SeamState, v: DockView, listen: () -> Unit, openArtist: () -> Unit, openVisual: () -> Unit, measure: () -> Unit, chips: @Composable () -> Unit, top: @Composable () -> Unit) {
    val room = LocalRoom.current ?: return JumboCard { JumboPlay(l, seam, v, listen, openArtist, openVisual, measure, chips, top) }
    val item = l.playing?.first; val lib = l.lib; val start = room.calculateLeftPadding(LayoutDirection.Ltr); val end = room.calculateRightPadding(LayoutDirection.Ltr)
    val reg = item?.let { lib?.artistOf(it.id) }; val artist = item?.artist?.ifEmpty { null } ?: reg?.first.orEmpty()
    val title = item?.let { setName(it.title, artist) }?.ifEmpty { null } ?: PearsEngine.STATION_NAME
    BoxWithConstraints(Modifier.fillMaxSize().background(GROUND).clipToBounds()) {
        JumboPhoto(lib, item, artist.ifEmpty { title }, maxWidth / maxHeight, "open the photo", openArtist)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xB805070A), 0.2f to Color(0x3305070A), 0.42f to Color.Transparent, 0.72f to Color(0xC405070A), 1f to GROUND)))
        Column(Modifier.fillMaxWidth().padding(start = start, end = end, top = room.calculateTopPadding()), Arrangement.spacedBy(8.dp)) { top() }
        // On its side there's height for one thing less: the set's place in the beat, which the Beat tile has.
        val low = maxHeight < 440.dp
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = start, end = end, bottom = room.calculateBottomPadding() + (if (low) 4 else 10).dp), Arrangement.spacedBy((if (low) 7 else 10).dp)) {
            if (v.head.isNotEmpty() && !(low && l.measured && !l.locked && l.missing.not())) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                BasicText(v.head, Modifier.weight(1f, false), Tokens.Text.valueSmall.style(Color.White.copy(alpha = 0.8f)).copy(shadow = LIFT), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sound = l.sound; val block = dockBlock(if (l.hearNs.isNaN()) Double.NaN else clockMs(), l.cal.plusMinusMs, l.measured, sound)
                if (l.locked || (l.s != null && l.missing)) BasicText("GETTING IT, ${(lib?.partPct ?: 0).coerceAtLeast(0)} %", style = Tokens.Text.valueSmall.style(Ink.warn).copy(shadow = LIFT), maxLines = 1)
                else if (block != null) BasicText(block, Modifier.clickable(enabled = !l.measured, role = Role.Button, onClickLabel = "measure the $sound", onClick = measure).padding(start = 10.dp), Tokens.Text.valueSmall.style(Ink.warn).copy(shadow = LIFT), maxLines = 1)
            }
            org.beachsync.proto.ui.look.FitTitle(title, if (low) 30f else 44f, small = if (low) 22f else 30f, weight = 500)
            Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                reg?.second?.firstOrNull()?.let { FlagRect(it, 26.dp, 19.5.dp) }
                BasicText(if (l.silentS > 0) "Starts in ${l.silentS / 60}:${"%02d".format(java.util.Locale.ROOT, l.silentS % 60)}" else artist, Modifier.weight(1f, false), Tokens.Text.bodyStrong.style(if (l.silentS > 0) Ink.accent else Color.White).copy(fontSize = 18.sp, shadow = LIFT), maxLines = 1, overflow = TextOverflow.Ellipsis)
                reg?.second?.firstOrNull()?.let { BasicText(countryName(it), style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 14.sp, shadow = LIFT), maxLines = 1) }
            }
            chips()
            val enter = rememberEnter(seam, lib, openVisual)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                DockButton(l.s != null, v.state, l.locked, v, seam.still) { pressPlay(seam, l.s, v, listen) }
                Column(Modifier.weight(1f).clickable(enabled = seam.nodes != null, role = Role.Button, onClickLabel = "open the visuals", onClick = enter).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
                    BasicText(v.title, style = Tokens.Text.bodyStrong.style().copy(fontSize = 19.sp, shadow = LIFT), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(v.detail, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 13.5.sp, shadow = LIFT), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (v.time.isNotEmpty()) Column(horizontalAlignment = Alignment.End) { BasicText(v.time, style = figure(20f), maxLines = 1); if (v.under.isNotEmpty()) BasicText(v.under, style = figure(12f, Ink.textSecondary), maxLines = 1) }
            }
        }
    }
}

/** The artist from edge to edge, cut for a tile [shape] times as wide as it is high; the initials of [name] on the set's colour where there's no photo. */
@Composable
internal fun JumboPhoto(lib: LibraryStore?, item: LibraryItem?, name: String, shape: Float, opens: String = "", open: (() -> Unit)? = null) {
    val crop = if (shape < 0.8f) "9x16" else if (shape > 1.35f) "16x9" else "1x1"
    val photo = rememberPhoto(item?.let { lib?.photo(it.id, crop) }, 1080); val tint = item?.let { jumboColour(it, Ink.accent) } ?: Ink.accent
    if (photo != null) Image(photo, null, Modifier.fillMaxSize().then(if (open != null) Modifier.clickable(role = Role.Button, onClickLabel = opens, onClick = open) else Modifier), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
    else Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(tint.copy(alpha = 0.55f), GROUND)))) {
        BasicText(initialsOf(name), Modifier.align(Alignment.Center), Tokens.Text.clock.style(Color.White.copy(alpha = 0.22f)).copy(fontSize = 150.sp))
    }
}

/** The colour a set goes by in a picture of many: its own, or else its artist's, always the same one. */
private fun setTint(lib: LibraryStore, item: LibraryItem): Color {
    val who = item.artist.ifEmpty { lib.artistOf(item.id)?.first }?.ifEmpty { null } ?: item.id
    return jumboColour(item, Color.hsv(((who.lowercase().hashCode() * 0x9E3779B1.toInt() ushr 8) % 360).toFloat(), 0.52f, 0.92f))
}

/** A set's own colour, or [other] where it has none. */
internal fun jumboColour(item: LibraryItem, other: Color): Color = runCatching { Color(android.graphics.Color.parseColor(item.color.trim().let { if (it.startsWith("#")) it else "#$it" })) }.getOrNull() ?: other

// -- Beat: eight bars as a wall of lights --

/** The sounds of eight bars: which cell of the wall each is in, how far through its beat, which row of the cell, how loud (0 to 1), and whose colour. */
private class Score(val page: Long, val cell: IntArray, val across: FloatArray, val row: IntArray, val loud: FloatArray, val inst: ByteArray, val rows: Int)

/** Works the page out from what is known of every sound in the set: once for eight bars, away from the main thread. */
private fun scoreOf(n: SeamNodes, beats: SetBeats, page: Long, near: Double): Score {
    val row = JumboPlan.rows(n.names); val cell = ArrayList<Int>(); val across = ArrayList<Float>(); val r = ArrayList<Int>(); val loud = ArrayList<Float>(); val who = ArrayList<Byte>()
    var lo = 0; var hi = n.t.size; val from = (near - 40).toFloat(); while (lo < hi) { val m = (lo + hi) ushr 1; if (n.t[m] < from) lo = m + 1 else hi = m }
    var i = lo
    while (i < n.t.size && n.t[i] < near + 40 && cell.size < 900) {
        val k = n.inst[i].toInt(); val lv = if (k !in row.indices) 0f else (1f + (20f * log10(maxOf(1e-6f, n.amp[i])) - n.ref[k]) / 24f).coerceIn(0f, 1f).let { it * sqrt(it) }
        if (lv > 0.12f) beats.at(n.t[i] * 48000.0)?.let { p -> if (Math.floorDiv(p.bar, 8L) == page) { cell.add((Math.floorMod(p.bar, 8L) * 16 + p.beatInBar).toInt()); across.add(p.beatFrac.toFloat()); r.add(row[k]); loud.add(lv); who.add(n.inst[i]) } }
        i++
    }
    return Score(page, cell.toIntArray(), across.toFloatArray(), r.toIntArray(), loud.toFloatArray(), who.toByteArray(), n.names.size)
}

/**
 * Eight bars as a score that plays itself: a row for a bar, a cell for a beat, and in it every sound there is, low ones low, in the colours of the visuals. What has been heard is lit, what is to come
 * waits in the dark, and the number of the beat fills the screen. It runs for everyone, so also while this phone is silent.
 */
@Composable
internal fun JumboBeat(state: BenchState, l: Listening, nodes: SeamNodes?, open: () -> Unit) {
    val lib = l.lib; val calm = calm(); val t = frames(state, calm); val text = rememberTextMeasurer()
    fun at(boot: Long): SetBeats.Pos? { val utc = FlowTime.fit()?.utcAt(boot) ?: return null; return lib?.let { libraryBeat(it, utc, (utc - STREAM_EPOCH_NS - it.dMs * 1_000_000L).toDouble() * 48000.0 / 1e9) }?.takeIf { it.bar >= 0 } }
    val now = if (l.silentS > 0) null else at(l.boot); val accent = Ink.accent
    val page = now?.let { Math.floorDiv(it.bar, 8L) }; val id = l.playing?.first?.id; var score by remember { mutableStateOf<Score?>(null) }; var ahead by remember { mutableStateOf<Score?>(null) }; val sec by rememberUpdatedState(l.playing?.second)
    LaunchedEffect(nodes, id, page) {
        val n = nodes?.takeIf { it.id == id }; val b = id?.let { lib?.beats(it) }; if (n == null || b == null || page == null) { score = null; return@LaunchedEffect }
        // The next eight bars are ready before they begin.
        for (p in listOf(page, page + 1)) { val s = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { scoreOf(n, b, p, (sec ?: 0L).toDouble()) }; if (p == page) score = s else ahead = s }
    }
    Jumbo("Beat", if (now == null) "No beat yet" else "Bar ${now.bar + 1}", when { now != null -> "${now.bpm.roundToInt()} beats a minute, ${now.beats} in a bar"; l.playing == null -> "it comes with the music"; else -> "this set's beats aren't worked out yet" }, open, "open the beat page",
        talk = if (now == null) "Beat. Not known yet" else "Beat. ${now.bpm.roundToInt()} beats a minute, ${now.beats} in a bar",
        foot = if (now != null && l.s == null) ({ FootText("Where everyone is right now. Play, and you're on the same beat.") }) else null) { c ->
        val huge = remember(accent) { Tokens.Text.clock.style(Color.White).copy(shadow = Shadow(Color(0x99000000), Offset.Zero, 30f)) }
        Canvas(Modifier.fillMaxSize()) {
            val p = at(t.longValue).takeIf { l.silentS <= 0 }; val beats = p?.beats?.coerceIn(1, 12) ?: 4; val rows = 8
            val left = c.start.toPx(); val top = c.top.toPx() + 8.dp.toPx(); val gap = 6.dp.toPx(); val w = (size.width - left - c.end.toPx() - gap * (beats - 1)) / beats; val h = (size.height - top - c.bottom.toPx() - 8.dp.toPx() - gap * (rows - 1)) / rows
            val r = CornerRadius(min(w, h) * 0.18f); val row = p?.let { Math.floorMod(it.bar, 8L).toInt() } ?: -1
            for (y in 0 until rows) for (x in 0 until beats) {
                val o = Offset(left + x * (w + gap), top + y * (h + gap)); val z = Size(w, h); val here = p != null && y == row && x == p.beatInBar; val past = p != null && (y < row || y == row && x < p.beatInBar)
                drawRoundRect(if (past) accent.copy(alpha = if (y == row) 0.26f else 0.10f) else Color.White.copy(alpha = 0.045f), o, z, r)
                if (here) { val f = if (calm) 0f else p!!.beatFrac.toFloat(); drawRoundRect(accent.copy(alpha = 0.95f - 0.5f * f), o, z, r); if (!calm) drawRoundRect(accent.copy(alpha = 0.3f * (1 - f)), Offset(o.x - 5.dp.toPx() * f, o.y - 5.dp.toPx() * f), Size(w + 10.dp.toPx() * f, h + 10.dp.toPx() * f), r, style = Stroke(2.dp.toPx())) }
            }
            // Every sound in its place. The page may have turned a moment before the once-a-second look at it.
            val pg = p?.let { Math.floorDiv(it.bar, 8L) }; val sc = listOf(score, ahead).firstOrNull { it != null && it.page == pg }
            if (sc != null && nodes != null && p != null) {
                val at = row * 16 + p.beatInBar; val rh = (h - 10.dp.toPx()) / sc.rows; val tick = Size((w * 0.17f), (rh * 0.62f).coerceAtLeast(1.5f)); val soft = CornerRadius(tick.height / 2)
                for (i in sc.cell.indices) {
                    val cx = sc.cell[i] % 16; if (cx >= beats) continue; val cy = sc.cell[i] / 16; val heard = sc.cell[i] < at || sc.cell[i] == at && sc.across[i] <= p.beatFrac
                    val since = if (heard && !calm) ((cy * beats + cx).let { (row * beats + p.beatInBar) - it } + p.beatFrac - sc.across[i]).toFloat() else 9f; val hit = (1f - since * 1.6f).coerceIn(0f, 1f)
                    val k = nodes.colours.getOrElse(sc.inst[i].toInt()) { accent }; val x = left + cx * (w + gap) + 5.dp.toPx() + sc.across[i] * (w - 10.dp.toPx() - tick.width); val yy = top + cy * (h + gap) + h - 5.dp.toPx() - (sc.row[i] + 0.5f) * rh - tick.height / 2
                    drawRoundRect(k.copy(alpha = ((if (heard) 0.30f + 0.55f * sc.loud[i] else 0.07f + 0.16f * sc.loud[i]) + 0.4f * hit).coerceAtMost(1f)), Offset(x - tick.width * 0.2f * hit, yy - tick.height * 0.35f * hit), Size(tick.width * (1 + 0.4f * hit), tick.height * (1 + 0.7f * hit)), soft)
                }
            }
            if (p != null) {
                val sp = (min(c.roomWide.toPx(), c.roomHigh.toPx()) * 0.62f).toSp(); val m = text.measure("${p.beatInBar + 1}", huge.copy(fontSize = sp)); val mid = with(c) { middle() }
                drawText(m, topLeft = Offset(mid.x - m.size.width / 2, mid.y - m.size.height / 2), alpha = if (calm) 0.92f else (1f - 0.35f * p.beatFrac.toFloat()))
            }
        }
    }
}

// -- Time sources: four arms reaching for the exact instant --

/** The exact time is the point in the middle. Each source is an arm that reaches as close to it as its error lets it, on a scale where every ring is ten times closer; the one in charge is lit. */
@Composable
internal fun JumboSources(state: BenchState, boot: Long, signals: () -> Unit, satellites: () -> Unit) {
    val src = rememberSources(state, boot); val lead = src.tiles.firstOrNull { it.word == SourceWord.IN_CHARGE }; val text = rememberTextMeasurer(); val calm = calm(); val t = frames(state, calm)
    fun err(x: SourceTile) = x.errNs?.let { "±" + fmtDuration(it) }
    Jumbo("Time sources", lead?.kind?.label ?: "Looking for the time", if (lead == null) "the phone's own clock until then" else "in charge" + (err(lead)?.let { ", $it" } ?: ""), signals, "open Time signals", talk = "Time sources. " + src.tiles.joinToString(". ") { sourceTalk(it) }, foot = {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (x in src.tiles) {
                val on = x.word == SourceWord.IN_CHARGE
                Row(Modifier.fillMaxWidth().heightIn(min = 34.dp).clickable(role = Role.Button, onClick = if (x.kind == SourceKind.SATELLITES) satellites else signals), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Canvas(Modifier.size(9.dp)) { val k = sourceColour(x.kind); if (x.errNs != null) drawCircle(k) else drawCircle(k.copy(alpha = 0.7f), size.minDimension / 2 - 1f, style = Stroke(1.4.dp.toPx())) }
                    BasicText(x.kind.label, Modifier.weight(1f), Tokens.Text.bodyStrong.style(if (on) Ink.text else Ink.textSecondary).copy(fontSize = 15.sp), maxLines = 1)
                    BasicText(err(x) ?: x.word.text.lowercase(), style = figure(14f, if (on) sourceColour(x.kind) else Ink.textSecondary), maxLines = 1)
                }
            }
        }
    }) { c ->
        val small = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 10.5.sp); val names = Tokens.Text.small.style().copy(fontSize = 12.sp, fontWeight = FontWeight(600))
        Canvas(Modifier.fillMaxSize()) {
            val mid = with(c) { middle() }; val far = with(c) { round(10.dp) }; val near = far * 0.07f; fun out(x: Float) = near + (far - near) * x
            val pulse = if (calm) 0.5f else ((t.longValue / 1_000_000L % 2000L) / 2000f)
            // A ring for every tenfold; the one at 5 ms is where a crowd stops hearing one beat.
            for ((ns, say) in listOf(1e5 to "0.1 ms", 1e6 to "1 ms", 1e7 to "10 ms", 1e8 to "100 ms")) { val r = out(JumboPlan.reach(ns)); drawCircle(Color.White.copy(alpha = 0.10f), r, mid, style = Stroke(1.dp.toPx())); val m = text.measure(say, small); drawText(m, topLeft = Offset(mid.x + r * 0.7071f + 3.dp.toPx(), mid.y - r * 0.7071f - m.size.height)) }
            drawCircle(Color.White.copy(alpha = 0.10f), far, mid, style = Stroke(1.dp.toPx()))
            for (x in src.tiles) {
                val at = when (x.kind) { SourceKind.SATELLITES -> -90f; SourceKind.INTERNET -> 0f; SourceKind.HOLD -> 90f; SourceKind.NEARBY -> 180f }; val k = sourceColour(x.kind); val on = x.word == SourceWord.IN_CHARGE; val half = 27f
                val e = x.errNs; val r = if (e == null) far * 0.93f else out(JumboPlan.reach(e))
                val arm = Path().apply { arcTo(Rect(mid, far), at - half, 2 * half, true); arcTo(Rect(mid, r), at + half, -2 * half, false); close() }
                if (e == null) drawPath(arm, k.copy(alpha = 0.35f), style = Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))))
                else drawPath(arm, if (on) Brush.radialGradient(0f to k, 1f to k.copy(alpha = 0.55f), center = mid, radius = far) else Brush.radialGradient(0f to k.copy(alpha = 0.42f), 1f to k.copy(alpha = 0.14f), center = mid, radius = far))
                val a = Math.toRadians(at.toDouble())
                // What it sends in: a light that runs from the arm to the middle.
                if (on && e != null) { val f = r - (r - near) * pulse; drawCircle(k.copy(alpha = 0.9f * (1 - pulse * 0.4f)), 3.dp.toPx(), Offset(mid.x + (f * cos(a)).toFloat(), mid.y + (f * sin(a)).toFloat())) }
                // The name stands on its arm; where the lit arm is too short for it, inside, next to it.
                val side = at == 0f || at == 180f; val usual = far * (if (side) 0.76f else 0.87f); val wide = text.measure(x.kind.label, names).size.let { if (side) it.width else it.height } / 2f; val fits = usual - wide >= r
                val m = text.measure(x.kind.label, names.copy(color = if (on && fits) GROUND else if (e == null) Ink.muted else Ink.text)); val d = if (!on || fits) usual else r - wide - 6.dp.toPx()
                drawText(m, topLeft = Offset(mid.x + (d * cos(a)).toFloat() - m.size.width / 2, mid.y + (d * sin(a)).toFloat() - m.size.height / 2))
            }
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.7f), Color.Transparent), mid, near * 2.4f), near * 2.4f, mid); drawCircle(Color.White, 3.5.dp.toPx(), mid)
        }
    }
}

// -- Sync: as far as sound walks --

/** How close you are, as a distance: sound goes 34 cm in a millisecond, so an error is like standing that much nearer to the speaker, or further. */
@Composable
internal fun JumboSync(state: BenchState, l: Listening, open: () -> Unit, measure: () -> Unit) {
    val calm = calm(); val t = frames(state, calm || l.s == null); val text = rememberTextMeasurer(); val known = !l.hearNs.isNaN(); val m = if (known) JumboPlan.metres(l.hearNs) else 1.0
    val clock = FlowTime.fit()?.errAt(l.boot) ?: Double.NaN; val accent = Ink.accent; val warn = Ink.warn
    Jumbo("Sync", if (known) "±" + fmtDuration(l.hearNs) else "Getting the time", if (known) "as if you stood ${JumboPlan.far(m)} nearer to the sound, or further" else "satellites or the internet will say how close you are", open, "open Time signals", foot = if (!known || clock.isNaN()) null else ({
        val fig = if (LocalBeside.current) 13f else 17f   // side by side in half a screen the two would touch
        val half = clock * clock + l.lagUncNs * l.lagUncNs; val part = if (half > 0) (l.lagUncNs * l.lagUncNs / half).toFloat().coerceIn(0.02f, 0.98f) else 0.5f
        Row(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))) { Box(Modifier.weight(1f - part).fillMaxHeight().background(accent)); Spacer(Modifier.width(2.dp)); Box(Modifier.weight(part).fillMaxHeight().background(warn)) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Column { BasicText("±" + fmtDuration(clock), style = figure(fig)); BasicText("the clock", style = Tokens.Text.small.style(accent).copy(fontSize = 13.sp)) }
            Column(Modifier.clickable(enabled = !l.measured, role = Role.Button, onClickLabel = "measure the ${l.sound}", onClick = measure), horizontalAlignment = Alignment.End) { BasicText("±" + fmtDuration(l.lagUncNs), style = figure(fig)); BasicText("the ${l.sound}" + if (l.measured) "" else ", measure it ›", style = Tokens.Text.small.style(warn).copy(fontSize = 13.sp)) }
        }
    })) { c ->
        val small = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 11.sp); val word = Tokens.Text.bodyStrong.style(Color.White).copy(fontSize = 14.sp, shadow = LIFT)
        Canvas(Modifier.fillMaxSize()) {
            // The sound comes from the foot of the picture. You're on the bright line; the band is where your ears may be.
            val from = Offset(size.width / 2, size.height - c.bottom.toPx() - 30.dp.toPx()); val high = c.roomHigh.toPx() - 30.dp.toPx(); val you = high * 0.62f
            val across = (m * 5.2).coerceAtLeast(0.02); val scale = (high / across).toFloat(); val step = JumboPlan.step(across, 6); val band = (m * scale).toFloat()
            var k = 1
            while (k * step * scale < size.height * 1.3f && k < 60) {
                val r = (k * step * scale).toFloat(); drawCircle(Color.White.copy(alpha = 0.09f), r, from, style = Stroke(1.dp.toPx()))
                if (r < high * 0.98f) { val w = text.measure(JumboPlan.far(k * step), small); val x = from.x + r * 0.5f; if (x + w.size.width < size.width) drawText(w, topLeft = Offset(x + 4.dp.toPx(), from.y - r * 0.866f - w.size.height)) }
                k++
            }
            drawCircle(accent.copy(alpha = if (known) 0.22f else 0.08f), you, from, style = Stroke((2 * band).coerceAtLeast(2f)))
            // One wave after another, while music plays.
            if (l.s != null && !calm) for (n in 0..2) { val f = ((t.longValue / 1_000_000L % 3600L) / 3600f + n / 3f) % 1f; drawCircle(accent.copy(alpha = 0.5f * (1 - f)), high * 1.15f * f, from, style = Stroke(2.dp.toPx())) }
            drawCircle(accent, you, from, style = Stroke(2.5.dp.toPx()))
            // The others stand on the line; you, among them.
            for (n in -4..4) { val a = Math.toRadians(-90.0 + n * 13.0); val p = Offset(from.x + (you * cos(a)).toFloat(), from.y + (you * sin(a)).toFloat()); if (n == 0) { drawCircle(GROUND, 13.dp.toPx(), p); drawCircle(Color.White, 10.dp.toPx(), p) } else drawCircle(accent, 5.dp.toPx(), p) }
            val w = text.measure("you", word); drawText(w, topLeft = Offset(from.x - w.size.width / 2, from.y - you - 18.dp.toPx() - w.size.height))
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent), from, 34.dp.toPx()), 34.dp.toPx(), from); drawCircle(Color.White, 5.dp.toPx(), from)
        }
    }
}

// -- Internet time: the world from where you stand --

private const val SLOWER = 20
private const val NEAR = 0.66

/** The last round of questions, for both pictures of it. [here]: where the phone is, as well as it's known. [landed]: the servers that have answered the round now running. [can]: it may be asked again now. */
internal class PlacesNow(val title: String, val line: String, val rows: List<PlaceRow>, val here: Pair<Double, Double>?, val landed: Set<String>?, val waiting: Boolean, val can: Boolean, val ask: () -> Unit)

@Composable
internal fun rememberPlaces(state: BenchState): PlacesNow {
    val ctx = LocalContext.current; val client by rememberUpdatedState(state.session?.ntp ?: ClockRounds.idleNtp)
    var board by remember { mutableStateOf(NtpClient.board) }; var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }; var asked by remember { mutableLongStateOf(0L) }
    val places = remember(NtpServers.added, NtpServers.hosts) { allPlaces() }; var landed by remember { mutableStateOf<Set<String>?>(null) }; var count by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            now = android.os.SystemClock.elapsedRealtime(); val live = client?.live; val b = NtpClient.board
            if (asked > 0 && (b?.seq != board?.seq || now - asked > 60_000)) asked = 0L
            landed = if (live != null && (asked > 0 || b == null)) live.answered.toSet() else null
            count = if (landed != null && live != null) places.count { p -> p.hosts.any { it in live.answered } } to places.count { p -> p.hosts.any { it in live.asked } } else null
            board = b; delay(if (asked > 0 || b == null) 150 else 1000)
        }
    }
    val boot = android.os.SystemClock.elapsedRealtimeNanos(); val waiting = asked > 0 || board == null
    val pool = remember(board, NtpServers.chosen, NtpServers.mode) { NtpServers.pool().toHashSet().let { p -> places.count { x -> x.hosts.any { it in p } } } }
    val leftMs = (client?.nextRoundMs ?: 0L) - now; val next = if (leftMs > 24L * 3_600_000) null else kotlin.math.ceil(leftMs / 60_000.0).toInt().coerceAtLeast(0)
    val (title, line) = boardWords(board, if (waiting) count ?: (0 to pool) else null, pool, FlowTime.netUp, FlowTime.ntp?.errAt(boot)?.div(1e6), FlowTime.fit()?.errAt(boot)?.div(1e6), now - (board?.bootMs ?: now), next)
    val rows = remember(board) { rowsOf(board).filter { !it.place.lat.isNaN() }.sortedWith(byAnswer) }
    val here = remember(rows) { (if (state.satellitesOn(ctx)) lastPosition(ctx) else null) ?: roughlyHere(rows) }
    val can = !waiting && now - (board?.bootMs ?: 0L) > 10_000 && client != null && client?.live == null
    return PlacesNow(title, line, rows, here, landed, waiting, can) { asked = android.os.SystemClock.elapsedRealtime(); client?.roundNow() }
}

/** Internet time: the globe with its cables (CableGlobe.kt), or the map it had before. A word at the foot of each leads to the other. */
@Composable
internal fun JumboPlaces(state: BenchState, all: () -> Unit) {
    val ctx = LocalContext.current; remember { GlobePrefs.load(ctx) }; val p = rememberPlaces(state)
    if (GlobePrefs.map) PlacesMap(state, p, all) else CableGlobe(state, p, all)
}

/**
 * The world with this phone in the middle: every city that was asked in its true direction, what's near with more room than what's far, and each answer as a light that runs there and back in the time it really took, [SLOWER] times
 * slower. The map is on this phone; where it is comes from its last satellite fix or from the quickest answers, and goes nowhere.
 */
@Composable
private fun PlacesMap(state: BenchState, p: PlacesNow, all: () -> Unit) {
    val ctx = LocalContext.current; val calm = calm(); val t = frames(state, calm); val title = p.title; val line = p.line; val rows = p.rows; val here = p.here; val landed = p.landed; val waiting = p.waiting; val can = p.can
    var picked by remember { mutableStateOf<String?>(null) }; val row = rows.firstOrNull { it.place.key == picked } ?: rows.firstOrNull()
    val spots = remember(rows, here) { if (here == null) emptyList() else rows.map { JumboPlan.world(here.first, here.second, it.place.lat, it.place.lon, NEAR) } }
    var land by remember { mutableStateOf(emptyList<Offset>()) }
    LaunchedEffect(here) {
        if (here != null) land = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { LandDots.get(ctx).let { r -> List(r.size / 2) { i -> JumboPlan.world(here.first, here.second, r[2 * i] / 100.0, r[2 * i + 1] / 100.0, NEAR).let { (x, y) -> Offset(x, y) } } } }
    }
    val text = rememberTextMeasurer(); val accent = Ink.accent; val warn = Ink.warn; val muted = Ink.muted
    Jumbo("Internet time", title, line, all, "open all places", foot = {
        if (row != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
            Column(Modifier.weight(1f)) { BasicText(row.place.city, style = Tokens.Text.bodyStrong.style().copy(fontSize = 20.sp, shadow = LIFT), maxLines = 1, overflow = TextOverflow.Ellipsis); FootText("${row.place.operator}, ${row.fate.words}", lines = 2) }
            BasicText(msWords(row.rttNs), style = figure(20f), maxLines = 1)
        }
        if (LocalBeside.current) WordButton(if (waiting) "Asking" else "Ask again", if (can) accent else Ink.muted, can) { p.ask() }
        else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BasicText(if (calm || rows.isEmpty()) "Touch a city to see its answer." else "Each white light is a question going out and its answer coming back, $SLOWER times slower than real.", Modifier.weight(1f), Tokens.Text.small.style(Ink.muted).copy(fontSize = 13.sp, shadow = LIFT), maxLines = 2)
            WordButton(if (waiting) "Asking" else "Ask again", if (can) accent else Ink.muted, can) { p.ask() }
        }
        if (!LocalBeside.current) WordButton("Show the cables", Ink.text, true) { GlobePrefs.show(ctx, false) }
    }) { c ->
        if (here == null) { JumboNobody(c); return@Jumbo }
        val far = remember(spots) { spots.maxOfOrNull { (x, y) -> sqrt(x * x + y * y) }?.coerceIn(0.2f, 1f) ?: 1f }
        // The furthest city is just inside the edge; the rest of the world runs on behind the words.
        fun DrawScope.scale() = (min(c.roomWide.toPx(), c.roomHigh.toPx()) / 2 - 22.dp.toPx()) / far
        val shown by rememberUpdatedState(spots); val keys by rememberUpdatedState(rows)
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.pointerInput(far, c.top, c.bottom) {
            detectTapGestures { p ->
                val s = (min(c.roomWide.toPx(), c.roomHigh.toPx()) / 2 - 22.dp.toPx()) / far; val mx = size.width / 2f + (c.start - c.end).toPx() / 2; val my = c.top.toPx() + c.roomHigh.toPx() / 2
                val i = shown.indices.minByOrNull { (Offset(mx + shown[it].first * s, my + shown[it].second * s) - p).getDistance() } ?: return@detectTapGestures
                if ((Offset(mx + shown[i].first * s, my + shown[i].second * s) - p).getDistance() < 44.dp.toPx()) picked = keys.getOrNull(i)?.place?.key
            }
        }.semantics { contentDescription = "A map of the places your time comes from. Nearest: " + rows.take(3).joinToString(", ") { it.place.city } }) {
            val s = scale(); val mid = Offset(size.width / 2 + (c.start - c.end).toPx() / 2, c.top.toPx() + c.roomHigh.toPx() / 2)
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.16f), Color.Transparent), mid, s * 0.5f), s * 0.5f, mid)
            val km = listOf(2_000, 5_000, 10_000, 20_015).map { it to s * JumboPlan.away(it.toDouble(), NEAR) }; for ((_, q) in km) drawCircle(Color.White.copy(alpha = 0.10f), q, mid, style = Stroke(1.dp.toPx()))
            if (land.isNotEmpty()) drawPoints(land.map { Offset(mid.x + it.x * s, mid.y + it.y * s) }.filter { it.x > -4 && it.y > -4 && it.x < size.width + 4 && it.y < size.height + 4 }, androidx.compose.ui.graphics.PointMode.Points, Color(0xFF7FA3B8).copy(alpha = 0.42f), 1.9.dp.toPx(), StrokeCap.Round)
            rows.forEachIndexed { i, r ->
                val o = Offset(mid.x + spots[i].first * s, mid.y + spots[i].second * s); val on = r === row; val heard = landed?.let { l -> r.servers.any { it.host in l } } ?: true
                if (r.fate == PlaceFate.USED || on) drawLine(accent.copy(alpha = if (!heard) 0.05f else if (on) 0.9f else 0.22f), mid, o, (if (on) 1.8f else 1f).dp.toPx())
                when (r.fate) {
                    PlaceFate.USED -> drawCircle(accent.copy(alpha = if (heard) 1f else 0.25f), 4.dp.toPx(), o)
                    PlaceFate.DISAGREED, PlaceFate.NOT_PRIMARY -> { val k = 3.5.dp.toPx(); drawLine(warn, o - Offset(k, k), o + Offset(k, k), 1.6.dp.toPx()); drawLine(warn, o + Offset(k, -k), o + Offset(-k, k), 1.6.dp.toPx()) }
                    PlaceFate.SILENT -> drawCircle(muted.copy(alpha = 0.5f), 2.dp.toPx(), o)
                    else -> { drawCircle(GROUND, 3.5.dp.toPx(), o); drawCircle(muted, 3.5.dp.toPx(), o, style = Stroke(1.2.dp.toPx())) }
                }
                if (on) drawCircle(Color.White, 9.dp.toPx(), o, style = Stroke(1.8.dp.toPx()))
            }
            // Names where there's room: the chosen one first, then the quickest.
            val taken = ArrayList<Rect>(); taken.add(Rect(mid, 14.dp.toPx())); rows.indices.forEach { taken.add(Rect(Offset(mid.x + spots[it].first * s, mid.y + spots[it].second * s), 3.dp.toPx())) }
            for ((d, q) in km.take(3)) { val m = text.measure("%,d km".format(java.util.Locale.ROOT, d), Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 9.5.sp)); val o = Offset(mid.x - q * 0.5f - m.size.width / 2, mid.y + q * 0.866f - m.size.height / 2); val b = Rect(o, Size(m.size.width.toFloat(), m.size.height.toFloat())); if (taken.none { it.overlaps(b) } && b.bottom < size.height - c.bottom.toPx()) { taken.add(b); drawRect(GROUND, b.topLeft, b.size); drawText(m, topLeft = o) } }
            for (r in listOfNotNull(row) + rows.filter { it !== row && it.fate != PlaceFate.SILENT }) {
                val i = rows.indexOf(r); val o = Offset(mid.x + spots[i].first * s, mid.y + spots[i].second * s); val on = r === row
                val m = text.measure(r.place.city, (if (on) Tokens.Text.bodyStrong.style().copy(fontSize = 14.sp, shadow = LIFT) else Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 11.5.sp, shadow = LIFT)), maxLines = 1); val w = m.size.width.toFloat(); val h = m.size.height.toFloat(); val g = (if (on) 12 else 7).dp.toPx()
                val at = listOf(Offset(o.x + g, o.y - h / 2), Offset(o.x - g - w, o.y - h / 2), Offset(o.x - w / 2, o.y - g - h), Offset(o.x - w / 2, o.y + g)).firstOrNull { q -> val b = Rect(q, Size(w, h)); b.left > c.start.toPx() - 6 && b.right < size.width - c.end.toPx() + 6 && b.top > c.top.toPx() && b.bottom < size.height - c.bottom.toPx() && taken.none { it.overlaps(b) } } ?: continue
                taken.add(Rect(at, Size(w, h))); drawText(m, topLeft = at)
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val s = scale(); val mid = Offset(size.width / 2 + (c.start - c.end).toPx() / 2, c.top.toPx() + c.roomHigh.toPx() / 2); val at = t.longValue
            if (!calm && landed == null) rows.forEachIndexed { i, r ->
                if (r.rttNs > 0 && r.fate != PlaceFate.SILENT) { val f = JumboPlan.way(at + i * 137_000_000L, r.rttNs, SLOWER); if (f >= 0) { val o = Offset(mid.x + spots[i].first * s * f, mid.y + spots[i].second * s * f); drawCircle(accent.copy(alpha = 0.35f), 5.dp.toPx(), o); drawCircle(Color.White, 2.3.dp.toPx(), o) } }
            }
            drawCircle(GROUND, 9.dp.toPx(), mid); drawCircle(Color.White, 5.dp.toPx(), mid); drawCircle(accent, 9.dp.toPx(), mid, style = Stroke(2.dp.toPx()))
        }
    }
}

// -- React: five lanes to send in --

/** The five signs, each a lane as high as the screen: touch anywhere in it to send. How high a lane is lit is how much of the last minute was that sign; what others send rises through it. */
@Composable
internal fun JumboReact(l: Listening, open: () -> Unit) {
    val ctx = LocalContext.current; LaunchedEffect(Unit) { ReactPrefs.load(ctx) }
    val v = l.mesh; val signs = EMOJI.indices.filter { it != FACE }; val counts = signs.map { v?.reactCounts?.getOrNull(it) ?: 0 }; val n = if (ReactPrefs.show) counts.sum() else 0
    var sent by remember { mutableIntStateOf(-1) }; LaunchedEffect(sent) { if (sent >= 0) { delay(3000); sent = -1 } }
    val send = v != null && ReactPrefs.send
    Jumbo("React", if (v == null) "Not connected" else if (sent >= 0) "Sent" else if (!ReactPrefs.show) "Send one" else if (n == 0) "Quiet" else reactCount(n), when { v == null -> "reactions work as soon as you are"; sent >= 0 -> "it lands on the next bar, for everyone at once"; !ReactPrefs.send -> "sending is off in Settings"; !ReactPrefs.show -> "touch a lane, what others send is off in Settings"; n == 0 -> "touch a lane, and it lands on the next bar for everyone"; else -> "in the last minute, touch a lane to add yours" }, open, "open React", foot = { if (!LocalSmall.current) KeetLine() }) { c ->
        val foot = c.bottom; val most = counts.max().coerceAtLeast(1)
        val sign = ((c.roomWide + 12.dp) / signs.size * 0.62f).coerceIn(22.dp, 44.dp)
        Row(Modifier.fillMaxSize().padding(start = c.start - 6.dp, end = c.end - 6.dp)) {
            signs.forEachIndexed { k, i ->
                val mine = sent == i; val part = if (counts[k] == 0) 0f else 0.25f + 0.75f * counts[k] / most; val lit by androidx.compose.animation.core.animateFloatAsState(part, label = "lane")
                Box(Modifier.weight(1f).fillMaxHeight().alpha(if (sent >= 0 && !mine) 0.4f else 1f).clickable(enabled = send && sent < 0, role = Role.Button) { sent = i; PearsEngine.react(i) }
                    .clearAndSetSemantics { contentDescription = "Send ${REACT_NAMES[i]}, ${counts[k]} in the last minute"; role = Role.Button; onClick { if (send && sent < 0) { sent = i; PearsEngine.react(i) }; true } }) {
                    val accent = Ink.accent
                    Canvas(Modifier.fillMaxSize().padding(horizontal = 5.dp)) {
                        val low = size.height - foot.toPx() - 6.dp.toPx(); val top = c.top.toPx() + 14.dp.toPx(); val r = CornerRadius(size.width / 2)
                        drawRoundRect(Color.White.copy(alpha = 0.04f), Offset(0f, top), Size(size.width, low - top), r)
                        val h = ((low - top - size.width) * lit + size.width); drawRoundRect(Brush.verticalGradient(listOf(accent.copy(alpha = if (mine) 0.95f else 0.7f), accent.copy(alpha = 0.10f)), low - h, low), Offset(0f, low - h), Size(size.width, h), r, alpha = if (lit > 0.01f || mine) 1f else 0.35f)
                    }
                    // The way up, for the ones on their way.
                    for (q in 1..4) ReactGlyph(i, sign * (1f - q * 0.11f), Modifier.align(Alignment.BottomCenter).padding(bottom = foot + 14.dp).offset(y = -(c.roomHigh - 70.dp) * (q / 4.4f) * (0.86f + 0.05f * ((k * 3) % 5))).alpha((if (mine) 0.55f else 0.17f) * (1f - q * 0.19f)))
                    Column(Modifier.align(Alignment.BottomCenter).padding(bottom = foot + 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                        if (ReactPrefs.show && counts[k] > 0) BasicText(reactCount(counts[k]), style = figure(16f), maxLines = 1)
                        ReactGlyph(i, sign)
                    }
                }
            }
        }
        if (v != null) ReactFloats(v, l.lib, Modifier.align(Alignment.BottomCenter).padding(start = c.start, end = c.end, bottom = foot + 70.dp).fillMaxWidth().height(1.dp), size = sign + 2.dp, rise = (c.roomHigh - 60.dp).coerceAtLeast(60.dp), life = 2600)
    }
}

// -- Swarm: who the music comes from, and who gets it from you --

/** You in the middle; near circles are near phones. A line for everyone you're connected to, as thick as what passes along it, with lights that run the way the music goes. */
@Composable
internal fun JumboSwarm(state: BenchState, l: Listening, open: () -> Unit) {
    val v = l.mesh
    if (v == null) { Jumbo(if (NewLook.on) "Swarm" else "Mesh", "Not connected", "looking for the station and its listeners", open, "open Swarm") { c -> JumboNobody(c) }; return }
    val n = rememberMeshNow(v, l.lib, l.playing.takeIf { l.silentS == 0L }, l.s, l.boot, orderEndMs(l.lib)); val calm = calm(); val busy = n.peers.any { it.inKbps > 8 || it.outKbps > 8 }; val t = frames(state, calm || !busy)
    val text = rememberTextMeasurer(); val most = 14
    // The one that serves the block at the ear and the busiest first, then by key, so that nobody changes places from one second to the next.
    val shown = remember(n.peers.map { it.key }.toSet(), n.serving) { n.peers.sortedWith(compareByDescending<MapPeer> { it.key == n.serving }.thenByDescending { it.station }.thenBy { it.key }).take(most).map { it.key }.sorted() }
    val peers = shown.mapNotNull { k -> n.peers.firstOrNull { it.key == k } }; val orbits = peers.map { JumboPlan.orbit(it.path) }; val spots = remember(orbits) { JumboPlan.places(orbits) }; val used = orbits.distinct().sorted()
    val figures = n.figures
    Jumbo(if (NewLook.on) "Swarm" else "Mesh", if (peers.isEmpty()) "No one yet" else if (n.peers.size == 1) "1 connected" else "${n.peers.size} connected", if (peers.isEmpty()) figures.firstOrNull()?.second.orEmpty() else listenerWords(v).replace("≈ ", "about ") + " listening".takeIf { v.others > 0 }.orEmpty(), open, "open Swarm", foot = {
        if (peers.isNotEmpty() && LocalBeside.current) Column { BasicText(n.who.first, style = Tokens.Text.bodyStrong.style().copy(fontSize = 16.sp, shadow = LIFT), maxLines = 2, overflow = TextOverflow.Ellipsis); FootText(LookPlan.plain(n.who.second), lines = 1); BasicText(figures.first().first, style = figure(14f, Ink.textSecondary), maxLines = 1) }
        else if (peers.isNotEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.Bottom) {
            Column(Modifier.weight(1f)) { BasicText(n.who.first, style = Tokens.Text.bodyStrong.style().copy(fontSize = 17.sp, shadow = LIFT), maxLines = 2, overflow = TextOverflow.Ellipsis); FootText(LookPlan.plain(n.who.second), lines = 2) }
            Column(horizontalAlignment = Alignment.End) { BasicText(figures.first().first, style = figure(17f), maxLines = 1); FootText(LookPlan.plain(figures.first().second), lines = 1) }
        }
        n.news?.let { FootText(LookPlan.plain(it.text), if (it.amber) Ink.warn else Ink.accent) }
    }) { c ->
        if (peers.isEmpty()) { JumboNobody(c); return@Jumbo }
        val accent = Ink.accent; val small = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 13.sp, shadow = LIFT); val letter = Tokens.Text.bodyStrong.style(Color(0xFF101418)); val rings = listOf("same Wi-Fi", "internet", "by way of another")
        Canvas(Modifier.fillMaxSize()) {
            val mid = with(c) { middle() }; val u = (min(c.roomHigh.toPx(), c.roomWide.toPx() * 1.2f) / 400.dp.toPx()).coerceIn(0.45f, 1f); val ry = c.roomHigh.toPx() / 2 - 26.dp.toPx() - 32.dp.toPx() * u; val rx = min(c.roomWide.toPx() / 2 - 34.dp.toPx() * u, ry * 1.15f); val clockMs = t.longValue / 1_000_000L
            for (o in used) { val f = JumboPlan.radius(used, o); drawOval(Color.White.copy(alpha = 0.10f), Offset(mid.x - rx * f, mid.y - ry * f), Size(2 * rx * f, 2 * ry * f), style = Stroke(1.dp.toPx())) }
            val at = spots.map { (x, y) -> Offset(mid.x + x * rx, mid.y + y * ry) }; val dot = (if (peers.size > 8) 16 else if (peers.size > 4) 22 else 32).dp.toPx() * u
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.20f), Color.Transparent), mid, rx), rx, mid)
            // A ring's name stands on the ring, where nobody is near.
            for (o in used) {
                val f = JumboPlan.radius(used, o); val m = text.measure(rings[o], small.copy(color = Ink.muted)); val (x, y) = JumboPlan.gap(spots + spots.map { it.first to it.second + 0.4f }, f)   // everyone, and their names below them
                val q = Offset((mid.x + x * rx - m.size.width / 2).coerceIn(4f, (size.width - m.size.width - 4f).coerceAtLeast(4f)), mid.y + y * ry - m.size.height / 2)
                drawRoundRect(GROUND, Offset(q.x - 6.dp.toPx(), q.y), Size(m.size.width + 12.dp.toPx(), m.size.height.toFloat()), CornerRadius(6.dp.toPx())); drawText(m, topLeft = q)
            }
            peers.forEachIndexed { i, p ->
                val o = at.getOrNull(i) ?: return@forEachIndexed; val rate = maxOf(p.inKbps, p.outKbps); val serves = p.key == n.serving; val k = if (serves) accent else nymColour(p.name)
                drawLine(k.copy(alpha = if (rate > 8) 0.6f else 0.22f), mid, o, (1.2f + if (rate > 8) (log10(rate.toFloat()) * 1.1f) else 0f).dp.toPx(), StrokeCap.Round)
                if (rate > 8 && !calm) for (q in 0..2) {
                    fun run(way: Boolean) { val f = ((clockMs % 1800L) / 1800f + q / 3f + i * 0.13f) % 1f; val g = if (way) 1 - f else f; drawCircle(Color.White.copy(alpha = 0.9f), 2.4.dp.toPx(), Offset(mid.x + (o.x - mid.x) * g, mid.y + (o.y - mid.y) * g)) }
                    if (p.inKbps > 8) run(true); if (p.outKbps > 8 && p.outKbps > p.inKbps) run(false)
                }
            }
            peers.forEachIndexed { i, p ->
                val o = at.getOrNull(i) ?: return@forEachIndexed; val serves = p.key == n.serving
                if (serves) drawCircle(accent.copy(alpha = 0.3f), dot * 1.5f, o)
                if (p.station) drawRoundRect(accent, Offset(o.x - dot, o.y - dot), Size(dot * 2, dot * 2), CornerRadius(dot * 0.5f)) else drawCircle(nymColour(p.name), dot, o)
                val animal = p.name?.substringAfterLast(' '); val m = text.measure(if (p.station) "((·))" else animal?.take(1)?.uppercase() ?: "?", letter.copy(fontSize = (dot * if (p.station) 0.6f else 0.95f).toSp())); drawText(m, topLeft = Offset(o.x - m.size.width / 2, o.y - m.size.height / 2))
                val w = text.measure((if (p.station) "the station" else animal?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "a listener") + (p.country?.let { ", " + countryName(it) } ?: ""), small, TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = 130.dp.roundToPx()))
                drawText(w, topLeft = Offset((o.x - w.size.width / 2).coerceIn(4f, (size.width - w.size.width - 4f).coerceAtLeast(4f)), o.y + dot + 4.dp.toPx()))
            }
            drawCircle(GROUND, 42.dp.toPx() * u, mid); drawCircle(accent, 38.dp.toPx() * u, mid, style = Stroke(3.dp.toPx())); val m = text.measure("you", letter.copy(color = Color.White, fontSize = (18 * maxOf(u, 0.7f)).sp)); drawText(m, topLeft = Offset(mid.x - m.size.width / 2, mid.y - m.size.height / 2))
        }
    }
}

/** Nobody there yet: you, and circles that are still empty. */
@Composable
internal fun JumboNobody(c: Clear) { val accent = Ink.accent; Canvas(Modifier.fillMaxSize()) { val mid = with(c) { middle() }; val r = with(c) { round(30.dp) }; for (k in 1..3) drawCircle(Color.White.copy(alpha = 0.12f - 0.02f * k), r * k / 3, mid, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 6.dp.toPx())))); drawCircle(accent, 9.dp.toPx(), mid) } }

// -- Party here --

/** The people in this place, in a circle that jumps on the beat at the same instant on every phone here. */
@Composable
internal fun JumboParty(state: BenchState, open: () -> Unit) {
    val p = rememberParty(); val n = p.guests.size + if (p.joined) 1 else 0; val calm = calm(); val moving = !calm && p.joined && p.guests.isNotEmpty()
    Jumbo("Party here", if (n > 0) "$n here" else if (p.near > 0) "${p.near} nearby" else "Nobody yet", p.face.headline, open, "open Party here", foot = {
        FootText(LookPlan.plain(p.face.detail))
        if (!p.joined) JumboPill(if (p.guests.isEmpty()) "Start a party here" else "Join them") { Party.join() } else if (moving) FootText("Hold two phones side by side: the circles jump at the same instant.", Ink.accent, 2)
    }) { c -> Circle(p, if (moving) state else null, c.roomHigh, Modifier.fillMaxWidth().padding(top = c.top), names = true) }
}

/** The one button a Jumbo tile may have. */
@Composable
private fun JumboPill(text: String, go: () -> Unit) = Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(50)).background(Ink.accent).clickable(role = Role.Button, onClick = go).padding(horizontal = 18.dp), Alignment.Center) { BasicText(text, style = Tokens.Text.bodyStrong.style(Ink.onAccent).copy(fontSize = 17.sp), maxLines = 1) }

// -- Ahead: the day as a ring --

/** The whole running order as a ring with now at the top: each set in its own colour once it's on this phone, an empty groove until then. It turns with the music, and what's next is on its way up. */
@Composable
internal fun JumboAhead(l: Listening, open: () -> Unit) {
    val lib = l.lib; val now = l.playing; val ed = remember(lib?.editions, l.boot / 30_000_000_000L) { lib?.let { editionAt(it.editions, l.utc - it.dMs * 1_000_000L) } }
    if (lib == null || now == null || ed == null) { Jumbo("Ahead", "Nothing yet", "the running order comes with the station", open, "open Ahead") { c -> JumboNobody(c) }; return }
    val here = remember(ed, lib.haveSets, l.boot / 5_000_000_000L) { ed.items.map { lib.file(it.id).exists() } }; val photo = rememberPhoto(lib.photo(now.first.id), 640); val hues = remember(ed) { ed.items.map { setTint(lib, it) } }
    val next = remember(lib.editions, l.boot / 5_000_000_000L) { upNextAt(lib.editions, lib.dMs, l.utc, 4) }
    Jumbo("Ahead", if (l.allHere) "All here" else l.ahead.joinToString(" ") + if (l.ahead.size == 3) " min" else "", if (l.allHere) "${LookPlan.length(ed.items.distinctBy { it.id }.sumOf { it.seconds })} of music, and it plays with no network" else "of music already on this phone", open, "open Ahead", foot = {
        for (u in next.take(3)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            BasicText(hmOf(u.heardNs), style = figure(14f, Ink.textSecondary), maxLines = 1); Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(setTint(lib, u.item)))
            BasicText(u.item.artist.ifEmpty { lib.artistOf(u.item.id)?.first }?.ifEmpty { null } ?: setName(u.item.title, ""), Modifier.weight(1f), Tokens.Text.bodyStrong.style().copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!lib.file(u.item.id).exists()) BasicText("not here yet", style = Tokens.Text.small.style(Ink.warn), maxLines = 1)
        }
    }) { c ->
        val accent = Ink.accent; val at = ed.items.indexOfFirst { it.id == now.first.id }; val arcs = remember(ed, at, now.second / 5) { JumboPlan.ring(ed.items.map { it.seconds }, at, now.second) }
        Canvas(Modifier.fillMaxSize()) {
            val mid = with(c) { middle() }; val r = with(c) { round(22.dp) }; val thick = (r * 0.24f); val line = Stroke(thick, cap = StrokeCap.Butt); val box = Offset(mid.x - r + thick / 2, mid.y - r + thick / 2); val z = Size(2 * r - thick, 2 * r - thick)
            if (photo != null) clipPath(Path().apply { addOval(Rect(mid, r * 0.62f)) }) { val s = minOf(photo.width, photo.height); drawImage(photo, IntOffset((photo.width - s) / 2, (photo.height - s) / 2), IntSize(s, s), IntOffset((mid.x - r * 0.62f).toInt(), (mid.y - r * 0.62f).toInt()), IntSize((r * 1.24f).toInt(), (r * 1.24f).toInt())) }
            else drawCircle(hues.getOrElse(at) { accent }.copy(alpha = 0.25f), r * 0.62f, mid)
            arcs.forEachIndexed { i, a ->
                val from = -90f + (a.from * 360).toFloat(); val hole = min(1.1f, (a.sweep * 360).toFloat() * 0.25f); val sweep = (a.sweep * 360).toFloat() - hole
                if (here.getOrElse(i) { false }) drawArc(hues[i].copy(alpha = if (i == at) 1f else 0.62f), from, sweep, false, box, z, style = line)
                else { drawArc(Color.White.copy(alpha = 0.06f), from, sweep, false, box, z, style = line); if (lib.partId == ed.items[i].id && lib.partPct > 0) drawArc(hues[i].copy(alpha = 0.62f), from, sweep * lib.partPct / 100f, false, box, z, style = line) }
            }
            // Now.
            val top = Offset(mid.x, mid.y - r); drawLine(Color.White, Offset(top.x, top.y - 7.dp.toPx()), Offset(top.x, top.y + thick + 5.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
        }
    }
}

// -- On air today: the line-up --

/** Everyone who plays today, set as a festival sets its poster: as large as they all fit, longer sets larger, whoever is on in the station's colour and those who have been in grey. */
@Composable
internal fun JumboLineUp(l: Listening, open: () -> Unit) {
    val lib = l.lib; val ed = remember(lib?.editions, l.boot / 30_000_000_000L) { lib?.let { editionAt(it.editions, l.utc - it.dMs * 1_000_000L) } }
    if (lib == null || ed == null || ed.items.isEmpty()) { Jumbo("On air today", "No order yet", "it comes with the station", open, "open the set list") { c -> JumboNobody(c) }; return }
    val names = remember(ed, l.boot / 30_000_000_000L) { ed.items.map { i -> i.artist.ifEmpty { lib.artistOf(i.id)?.first }?.ifEmpty { null } ?: setName(i.title, "") } }
    val from = remember(ed, l.boot / 30_000_000_000L) { ed.items.mapNotNull { lib.artistOf(it.id)?.second?.firstOrNull() }.distinct() }; val at = ed.items.indexOfFirst { it.id == l.playing?.first?.id }; val nowFrom = l.playing?.first?.id?.let { lib.artistOf(it)?.second?.firstOrNull() }
    Jumbo("On air today", "${ed.items.size} ${if (ed.items.size == 1) "set" else "sets"}", if (from.size > 1) "from ${from.size} countries, in one running order for everyone" else "in one running order for everyone", open, "open the set list",
        talk = "On air today: ${names.joinToString(", ")}. Now: ${names.getOrElse(at) { "nobody yet" }}", foot = if (from.isEmpty()) null else ({
            FlagsRow(from, nowFrom)
        })) { c ->
        val text = rememberTextMeasurer(); val accent = Ink.accent; val base = Tokens.Text.screenTitle.style().copy(fontSize = 20.sp, letterSpacing = (-0.02).em, fontWeight = FontWeight(600)); val fs = LocalDensity.current.fontScale
        val mean = ed.items.map { it.seconds }.average(); val w8 = remember(ed) { ed.items.map { JumboPlan.weight(it.seconds, mean) } }
        // Each name's own width at size 1, measured once.
        val wide = remember(names, fs) { names.indices.map { text.measure(names[it], base.copy(fontSize = (20 * w8[it]).sp), maxLines = 1, softWrap = false).size.width.toFloat() } }
        Canvas(Modifier.fillMaxSize().clickable(role = Role.Button, onClickLabel = "open the set list", onClick = open).clearAndSetSemantics {}) {
            val across = c.roomWide.toPx(); val high = c.roomHigh.toPx() - 20.dp.toPx(); val tall = 31.sp.toPx(); val gap = 15.sp.toPx()
            val s = JumboPlan.fit(wide, gap, tall, across, high, 2.4f); if (s <= 0f) return@Canvas
            val rows = JumboPlan.lines(wide.map { it * s }, gap * s, across); val loose = ((high - rows.size * tall * s) / rows.size).coerceIn(0f, tall * s * 0.5f); var y = c.top.toPx() + 10.dp.toPx() + (high - rows.size * (tall * s + loose)) / 2
            for (r in rows) {
                val sum = r.sumOf { (wide[it] * s).toDouble() }.toFloat() + gap * s * (r.last - r.first); var x = c.start.toPx() + (across - sum) / 2
                for (i in r) {
                    val tint = if (i == at) accent else if (at >= 0 && i < at) Color.White.copy(alpha = 0.36f) else Color.White.copy(alpha = 0.94f)
                    val m = text.measure(names[i], base.copy(fontSize = (20 * w8[i] * s).sp, color = tint, shadow = if (i == at) Shadow(accent.copy(alpha = 0.8f), Offset.Zero, 26f) else null), maxLines = 1, softWrap = false)
                    drawText(m, topLeft = Offset(x, y + (tall * s + loose - m.size.height) / 2)); x += wide[i] * s
                    if (i < r.last) drawCircle(accent.copy(alpha = 0.6f), 1.8.dp.toPx(), Offset(x + gap * s / 2, y + (tall * s + loose) / 2)); x += gap * s
                }
                y += tall * s + loose
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlagsRow(from: List<String>, now: String?) = FlowRow(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Artists from " + from.joinToString(", ") { countryName(it) } }, Arrangement.spacedBy(5.dp), Arrangement.spacedBy(5.dp)) {
    for (f in from.take(24)) Box(Modifier.border(1.5.dp, if (f == now) Ink.accent else Color.Transparent, RoundedCornerShape(6.dp)).padding(3.dp)) { FlagRect(f, 26.dp, 19.5.dp) }
}

// -- Arriving: the picture comes in with the music --

/** The artist whose set is coming in, uncovered as it does: 160 pieces of picture for 160 pieces of music. With nothing on its way, everyone who plays today, lit once their set is on this phone. */
@Composable
internal fun JumboArriving(l: Listening, open: () -> Unit) {
    val lib = l.lib; val r = rememberReceiving(lib); val ed = remember(lib?.editions, l.boot / 30_000_000_000L) { lib?.let { editionAt(it.editions, l.utc - it.dMs * 1_000_000L) } }
    if (r == null || lib == null) {
        val sets = ed?.items.orEmpty().distinctBy { it.id }; val have = remember(sets, lib?.haveSets) { sets.map { lib?.file(it.id)?.exists() == true } }; val n = have.count { it }
        Jumbo("Arriving", if (sets.isEmpty()) "Nothing yet" else if (n == sets.size) "All here" else "Nothing just now", if (sets.isEmpty()) "music comes in here as soon as there's a station" else "$n of ${sets.size} sets are on this phone", open, "open Ahead") { c ->
            if (sets.isEmpty()) { JumboNobody(c); return@Jumbo }
            val g = 5.dp; val (cols, rows) = remember(sets.size, c.roomWide, c.roomHigh) { JumboPlan.wall(sets.size, c.roomWide.value, c.roomHigh.value - 16f) }
            Column(Modifier.padding(start = c.start, end = c.end, top = c.top + 8.dp, bottom = c.bottom + 8.dp).fillMaxSize().clearAndSetSemantics {}, Arrangement.spacedBy(g)) {
                for (y in 0 until rows) Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(g)) { for (x in 0 until cols) { val i = y * cols + x; if (i < sets.size) key(sets[i].id) { Face(lib!!, sets[i], have[i], sets[i].id == l.playing?.first?.id, Modifier.weight(1f).fillMaxHeight()) } else Spacer(Modifier.weight(1f)) } }
            }
        }
        return
    }
    val mb = { b: Double -> LookPlan.rate(b) }
    Jumbo("Arriving", if (r.ready) "Ready" else if (r.metered) "Waits for Wi-Fi" else "${(r.frac * 100).toInt()} %", r.title, open, "open Ahead", foot = {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            FootText(when { r.ready -> "Every piece checked."; r.eta < 0 -> "from ${if (r.mesh) "listeners" else "the station"}"; else -> "ready in ${if (r.eta >= 60) "${r.eta / 60} min" else "${r.eta} s"}, from ${if (r.mesh) "listeners" else "the station"}" }, lines = 1)
            if (!r.ready && !r.metered) BasicText(mb(r.rate), style = figure(14f), maxLines = 1)
        }
    }) { c ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val shape = maxWidth / maxHeight; val photo = rememberPhoto(lib.photo(r.id, if (shape < 0.8f) "9x16" else if (shape > 1.35f) "16x9" else "1x1"), 1080); val accent = Ink.accent
            Canvas(Modifier.fillMaxSize()) {
                val top = c.top.toPx() + 6.dp.toPx(); val area = Rect(c.start.toPx(), top, size.width - c.end.toPx(), size.height - c.bottom.toPx() - 6.dp.toPx()); val (cols, rows) = JumboPlan.wall(160, area.width, area.height); val g = 2.dp.toPx()
                val w = area.width / cols; val h = area.height / rows; val got = r.blocks; val was = (r.recent * 160).toInt()
                val scale = photo?.let { maxOf(area.width / it.width, area.height / it.height) } ?: 1f; val ox = photo?.let { (it.width * scale - area.width) / 2 } ?: 0f; val oy = photo?.let { (it.height * scale - area.height) * 0.3f } ?: 0f
                for (i in 0 until 160) {
                    val x = area.left + i % cols * w; val y = area.top + i / cols * h
                    if (i >= got) { drawRect(Color.White.copy(alpha = 0.045f), Offset(x + g / 2, y + g / 2), Size(w - g, h - g)); continue }
                    if (photo != null) drawImage(photo, IntOffset(((x - area.left + ox) / scale).toInt(), ((y - area.top + oy) / scale).toInt()), IntSize((w / scale).toInt().coerceAtLeast(1), (h / scale).toInt().coerceAtLeast(1)), IntOffset((x + g / 2).toInt(), (y + g / 2).toInt()), IntSize((w - g).toInt().coerceAtLeast(1), (h - g).toInt().coerceAtLeast(1)))
                    else drawRect(accent.copy(alpha = 0.5f), Offset(x + g / 2, y + g / 2), Size(w - g, h - g))
                    if (i >= was && !r.ready) drawRect(accent.copy(alpha = 0.45f), Offset(x + g / 2, y + g / 2), Size(w - g, h - g))
                }
            }
        }
    }
}

/** One artist on the wall: lit when their set is [here]. */
@Composable
private fun Face(lib: LibraryStore, item: LibraryItem, here: Boolean, now: Boolean, m: Modifier) {
    val photo: ImageBitmap? = rememberPhoto(lib.photo(item.id), 200); val shape = RoundedCornerShape(6.dp)
    Box(m.clip(shape).background(jumboColour(item, Ink.track).copy(alpha = 0.35f)).then(if (now) Modifier.border(2.dp, Ink.accent, shape) else Modifier), Alignment.Center) {
        if (photo != null) Image(photo, null, Modifier.fillMaxSize().alpha(if (here) 1f else 0.18f), contentScale = ContentScale.Crop)
        else BasicText(initialsOf(item.artist.ifEmpty { lib.artistOf(item.id)?.first ?: item.title }), style = Tokens.Text.bodyStrong.style(if (here) Ink.text else Ink.muted))
    }
}

// -- News: two halves to hold --

/** Two newsrooms, half the picture each. Hold one for two seconds and it fills up; then the music dips and the bulletin plays, and the light goes across as it is read. */
@Composable
internal fun JumboNews(open: () -> Unit) {
    val ctx = LocalContext.current; rememberTick(250).value; val phase = News.phase; val busy = phase != News.Phase.IDLE; val cyan = Ink.cyan
    val dur = News.durationMs.coerceAtLeast(1); val pos = News.positionMs.coerceIn(0, dur); val left = (dur - pos) / 1000
    Jumbo("News", when (phase) { News.Phase.IDLE -> "Hold to hear"; News.Phase.GETTING -> if (News.totalBytes > 0) "${(100 * News.gotBytes / News.totalBytes).coerceIn(0, 100)} %" else "Asking"; else -> "${left / 60}:${"%02d".format(java.util.Locale.ROOT, left % 60)}" },
        when (phase) { News.Phase.IDLE -> "The music dips, the latest bulletin plays, and you stay in step."; News.Phase.GETTING -> "getting the latest ${News.sourceName}, the music stays up"; News.Phase.ENDING -> "the music is coming back up"; else -> "left of ${News.sourceName}, over the music" }, open, "open News", tint = if (busy) cyan else Ink.text) { c ->
        val tall = c.roomHigh > c.roomWide * 0.8f; val m = Modifier.padding(start = c.start, end = c.end, top = c.top + 8.dp, bottom = c.bottom + 8.dp).fillMaxSize()
        val fill = when (phase) { News.Phase.PLAYING -> pos.toFloat() / dur; News.Phase.ENDING -> 1f; else -> 0f }
        @Composable fun pane(s: News.Source, p: Modifier) = HoldPane(p, if (busy && News.sourceName.contains(s.name, true)) fill else 0f, busy, "${if (busy) "Stop the news" else "Play the latest news from ${s.name}"}", { News.playFrom(ctx, s) }) {
            Box(Modifier.layout { x, k -> val q = x.measure(k.copy(minWidth = 0, minHeight = 0)); val z = 1.9f; layout((q.width * z).toInt(), (q.height * z).toInt()) { q.placeWithLayer(0, 0) { scaleX = z; scaleY = z; transformOrigin = TransformOrigin(0f, 0f) } } }) { if (s == News.Source.BBC) BbcMark() else NprMark() }
        }
        if (tall) Column(m, Arrangement.spacedBy(10.dp)) { for (s in listOf(News.Source.BBC, News.Source.NPR)) pane(s, Modifier.weight(1f).fillMaxWidth()) }
        else Row(m, Arrangement.spacedBy(10.dp)) { for (s in listOf(News.Source.BBC, News.Source.NPR)) pane(s, Modifier.weight(1f).fillMaxHeight()) }
    }
}

/** A large thing to hold for two seconds, filling as it's held. A swipe that begins on it is Home's. */
@Composable
private fun HoldPane(m: Modifier, shown: Float, busy: Boolean, say: String, fire: () -> Unit, mark: @Composable () -> Unit) {
    var from by remember { mutableLongStateOf(0L) }; var held by remember { mutableFloatStateOf(0f) }; val shape = RoundedCornerShape(22.dp); val cyan = Ink.cyan; val go by rememberUpdatedState(fire)
    LaunchedEffect(from) { if (from == 0L) { held = 0f; return@LaunchedEffect }; while (true) { withFrameNanos { }; held = ((android.os.SystemClock.uptimeMillis() - from) / 2000f).coerceIn(0f, 1f); if (held >= 1f) { go(); from = 0L; return@LaunchedEffect } } }
    Box(m.clip(shape).background(Color.White.copy(alpha = 0.05f)).border(1.dp, if (held > 0f) cyan else Color.White.copy(alpha = 0.12f), shape).pointerInput(Unit) { detectTapGestures(onPress = { from = android.os.SystemClock.uptimeMillis(); tryAwaitRelease(); from = 0L }) }
        .clearAndSetSemantics { contentDescription = say; role = Role.Button; onClick { go(); true } }, Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            if (shown > 0f) drawRect(cyan.copy(alpha = 0.30f), size = Size(size.width * shown, size.height))
            if (held > 0f) drawRect(Brush.verticalGradient(listOf(cyan.copy(alpha = 0.75f), cyan.copy(alpha = 0.25f))), Offset(0f, size.height * (1 - held)), Size(size.width, size.height * held))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) { mark(); BasicText(if (held > 0f) "keep holding" else if (busy) "hold to stop" else "hold for 2 seconds", style = Tokens.Text.small.style(if (held > 0f) Color.White else Ink.textSecondary).copy(fontSize = 13.5.sp)) }
    }
}

// -- Last event: what happened, the newest largest --

/** What the app noticed, as a list that fades into the past: the newest as large as a headline, each one before it smaller and dimmer. */
@Composable
internal fun JumboEvents(state: BenchState, l: Listening, open: () -> Unit) {
    val log = state.eventLog; val list = remember(log?.total) { log?.recent(400).orEmpty().filter { !it.text.startsWith("Mesh: ") }.take(14) }; val last = list.firstOrNull()
    Jumbo("Last event", if (last == null) "Nothing yet" else JumboPlan.ago(((l.boot - last.boot) / 1_000_000_000L).coerceAtLeast(0)).replaceFirstChar { it.uppercase() }, if (last == null) "what the app notices shows here" else "what the app noticed, newest first", open, "open the event log") { c ->
        if (last == null) { JumboNobody(c); return@Jumbo }
        val sizes = listOf(27f, 21f, 18f, 16f, 15f, 14f)
        Column(Modifier.padding(start = c.start, end = c.end, top = c.top + 14.dp, bottom = c.bottom).fillMaxSize().clipToBounds().semantics(mergeDescendants = true) {}) {
            list.forEachIndexed { i, e -> key(e.boot, e.text) {
                val z = sizes.getOrElse(i) { 14f }; val dim = (1f - 0.075f * i).coerceAtLeast(0.25f); val k = e.lane.color()
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).alpha(dim), Arrangement.spacedBy(14.dp)) {
                    Canvas(Modifier.width(13.dp).fillMaxHeight()) { val x = size.width / 2; val y = (z * 0.72f).sp.toPx(); drawLine(Color.White.copy(alpha = 0.16f), Offset(x, if (i == 0) y else 0f), Offset(x, if (i == list.lastIndex) y else size.height), 1.5.dp.toPx()); drawCircle(k, (if (i == 0) 6 else 4).dp.toPx(), Offset(x, y)) }
                    Column(Modifier.weight(1f).padding(bottom = if (i == 0) 20.dp else 13.dp), Arrangement.spacedBy(3.dp)) {
                        BasicText(e.text, style = Tokens.Text.screenTitle.style().copy(fontSize = z.sp, lineHeight = (z * 1.18f).sp, letterSpacing = (-0.015).em, fontWeight = FontWeight(if (i == 0) 500 else 400)), maxLines = if (i == 0) 4 else 2, overflow = TextOverflow.Ellipsis)
                        BasicText(eventTime(e), style = figure(12f, Ink.muted), maxLines = 1)
                    }
                }
            } }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(c.bottom + 60.dp).background(Brush.verticalGradient(listOf(Color.Transparent, GROUND))))
    }
}
