package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.NewLook
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

/*
 * The two Jumbo tiles about holding time (31 Dec 2026): "Hold time" and "Temperature". What they say and where things stand is in HoldTilePlan.kt. They have a frame
 * of their own, as each needs an opening sentence before its answer. HoldLearn.facts is a snapshot: it is read every few seconds, only while the tile is in view,
 * and the tile is drawn again only when what it says has changed.
 */

private const val LOOK_MS = 3000L

@Composable
private fun <T> looked(make: () -> T): T {
    var now by remember { mutableStateOf(make()) }
    val seen by rememberUpdatedState(inView.current); val flight by rememberUpdatedState(inFlight.current)
    // The state only changes when what was made differs, so a look that finds nothing new draws nothing.
    LaunchedEffect(Unit) { while (true) { if (seen() && !flight()) now = make(); delay(LOOK_MS) } }
    return now
}

/** Since the last real time check, to the minute; null unless flowtime is keeping time by itself. A held time that was corrected still counts from that check. */
private fun heldFor(boot: Long): Long? {
    if (FlowTime.shown(boot) != ClockMode.HOLD) return null
    val src = FlowTime.chosen ?: return null
    val heard = when (src) { Source.GPS -> FlowTime.gpsSampleBoot; Source.NTP -> FlowTime.ntpGoodBoot; Source.PEER -> FlowTime.peerGoodBoot }
    val last = heard.takeIf { it > 0 } ?: when (src) { Source.GPS -> FlowTime.gps; Source.NTP -> FlowTime.ntp; Source.PEER -> FlowTime.peer }?.let { HoldLearn.rawOf(it).boot0 } ?: return null
    return (boot - last).coerceAtLeast(0) / 60_000_000_000L * 60_000L
}

@Composable
internal fun JumboHold() {
    val s = looked { HoldTilePlan.hold(HoldLearn.facts, heldFor(Session.nowBoot()), ZoneId.systemDefault()) }
    val bars = s.kind == HoldScreen.Kind.LEARNING
    HoldFrame(
        HoldTilePlan.NAME, HoldTilePlan.OPENING, HoldTilePlan.OPENING_SHORT, s.headline, s.sentence, null, s.talk, Color(0xFF17485A),
        extra = listOf(s.rates).filter { it.isNotEmpty() }, small = HoldTilePlan.PRIVATE,
        chart = s.chart?.let { c -> { m -> HoldBars(c, m) } },
        advice = s.advice, body = if (!bars) null else ({ full ->
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(if (full) 18.dp else 12.dp)) {
                if (full) BasicText(s.paragraph, style = words(17f, Ink.textSecondary, 25f))
                for (p in s.progress) Progress(p)
            }
        }),
    )
}

@Composable
internal fun JumboTemp() {
    val s = looked { val now = System.currentTimeMillis() / 60_000 * 60_000; HoldLearn.facts.let { HoldTilePlan.temp(it.temps, it.currentC, now, ZoneId.systemDefault()) } }
    val cold = s.headline.substringBefore(' ').toIntOrNull()?.let { it < 15 } == true
    HoldFrame(
        HoldTilePlan.TEMP_NAME, HoldTilePlan.TEMP_OPENING, HoldTilePlan.TEMP_OPENING_SHORT, s.headline, s.sentence, HoldTilePlan.AIR, s.talk,
        if (cold) Color(0xFF17485A) else Color(0xFF5A3416), extra = emptyList(), small = null, chart = s.chart?.let { c -> { m -> TempLine(c, m) } }, body = null,
    )
}

private fun words(sp: Float, tint: Color, high: Float) = Tokens.Text.small.style(tint).copy(fontSize = sp.sp, lineHeight = high.sp, shadow = LIFT)

/**
 * The words, the chart and the foot, one under another; side by side where the tile is low and wide. The words are measured first: when they would leave the chart too
 * little, the extra lines go, then the opening sentence is shortened. [under] and [extra] and [small] are the extra lines; [body] is drawn in the chart's place.
 */
@Composable
private fun HoldFrame(
    name: String, opening: String, short: String, headline: String, sentence: String, under: String?, talk: String, glow: Color,
    extra: List<String>, small: String?, chart: (@Composable (Modifier) -> Unit)?, body: (@Composable (Boolean) -> Unit)?, advice: String = "",
) {
    val room = LocalRoom.current ?: return JumboCard { HoldFrame(name, opening, short, headline, sentence, under, talk, glow, extra, small, chart, body, advice) }
    val plain = NewLook.on; val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    BoxWithConstraints(
        Modifier.fillMaxSize().background(GROUND).clipToBounds().drawBehind {
            val r = size.width * 0.95f; val at = Offset(size.width * 0.1f, size.height * 0.24f)
            drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.32f), Color.Transparent), at, r), r, at)
            val o = Offset(size.width, size.height * 0.75f); drawCircle(Brush.radialGradient(listOf(Color(0xFF2F3A16).copy(alpha = 0.28f), Color.Transparent), o, r), r, o)
        }.clearAndSetSemantics { contentDescription = talk },
    ) {
        val start = room.calculateLeftPadding(LayoutDirection.Ltr); val end = room.calculateRightPadding(LayoutDirection.Ltr)
        val top = room.calculateTopPadding() + 8.dp; val foot = room.calculateBottomPadding() + 8.dp
        val beside = maxHeight < 440.dp && maxWidth > maxHeight
        val wide = if (beside) (maxWidth - start - end) * (if (scale >= 1.3f) 0.5f else 0.46f) else maxWidth - start - end
        val head: @Composable (Int) -> Unit = { level ->
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
                BasicText(if (plain) name else name.uppercase(), style = (if (plain) Tokens.Text.body.style(Ink.textSecondary) else Tokens.Text.cardLabel.style(Ink.textSecondary)).copy(shadow = LIFT), maxLines = 1)
                BasicText(if (level >= 2) short else opening, Modifier.padding(top = 4.dp), words(16f, Ink.text, 22f))
                val gap = Modifier.padding(top = if (beside) 4.dp else 10.dp)
                // A long headline takes two lines rather than shrink to nothing.
                if (headline.length <= 24) Big(headline, if (beside) 32f else 42f, wide, Ink.text, gap)
                else BasicText(headline, gap, Tokens.Text.screenTitle.style().copy(fontSize = (if (beside) 24f else 29f).sp, lineHeight = (if (beside) 28f else 34f).sp, shadow = LIFT), maxLines = 3)
                BasicText(sentence, style = words(15f, Ink.textSecondary, 21f))
                if (under != null && level == 0) BasicText(under, style = words(15f, Ink.muted, 21f))
                // Beside, what to do stands under the words: the two bars need the other side's whole height.
                if (beside && advice.isNotEmpty()) BasicText(advice, gap, words(15f, Ink.text, 21f))
            }
        }
        val middle: @Composable (Int) -> Unit = { level ->
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(if (level == 0) 18.dp else 12.dp)) {
                body?.invoke(level == 0)
                if (!beside && advice.isNotEmpty()) BasicText(advice, style = words(if (level == 0) 17f else 15f, Ink.text, if (level == 0) 25f else 21f))
            }
        }
        val low: @Composable (Int) -> Unit = { level ->
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                if (level == 0) { for (line in extra) BasicText(line, style = words(15f, Ink.textSecondary, 21f)); if (small != null) BasicText(small, style = words(15f, Ink.muted, 21f)) }
            }
        }
        SubcomposeLayout(Modifier.fillMaxSize().padding(start = start, end = end, top = top, bottom = foot)) { c ->
            val w = c.maxWidth; val h = c.maxHeight; val gap = 10.dp.roundToPx()
            val wordsWide = if (beside) wide.roundToPx() else w
            val free = Constraints(wordsWide, wordsWide, 0, Constraints.Infinity)
            // Beside, the chart has the whole height; above and below, the words leave it at least this.
            val least = if (chart == null || beside) 0 else (230.dp * min(scale, 1.3f)).roundToPx()
            val heads = ArrayList<androidx.compose.ui.layout.Placeable>(); val lows = ArrayList<androidx.compose.ui.layout.Placeable>(); val bodies = ArrayList<androidx.compose.ui.layout.Placeable?>(); val high = ArrayList<Int>()
            for (level in 0..2) {
                val a = subcompose("head$level") { head(level) }.first().measure(free)
                val z = subcompose("low$level") { low(level) }.first().measure(free)
                val b = body?.let { subcompose("body$level") { middle(level) }.first().measure(if (beside) Constraints(w - wordsWide - 2 * gap, w - wordsWide - 2 * gap, 0, Constraints.Infinity) else free) }
                heads.add(a); lows.add(z); bodies.add(b)
                high.add(if (beside) max(a.height + z.height + gap, b?.height ?: 0) else a.height + z.height + (b?.let { it.height + 2 * gap } ?: 0) + 2 * gap)
                if (high.last() <= h - least) break
            }
            val level = HoldTilePlan.level(high, h - least)
            val a = heads[level]; val z = lows[level]; val b = bodies[level]
            val cw = if (beside) w - wordsWide - 2 * gap else w
            val ch = if (beside) h else (h - a.height - z.height - 2 * gap).coerceAtLeast(120.dp.roundToPx())
            val drawn = chart?.let { draw -> subcompose("chart") { draw(Modifier.fillMaxSize()) }.first().measure(Constraints.fixed(cw, ch)) }
            layout(w, h) {
                a.place(0, 0); z.place(0, h - z.height)
                if (beside) { drawn?.place(wordsWide + 2 * gap, 0); b?.place(wordsWide + 2 * gap, ((h - b.height) / 2).coerceAtLeast(0)) }
                else { drawn?.place(0, a.height + gap); b?.place(0, a.height + 2 * gap) }
            }
        }
    }
}

@Composable
private fun Progress(p: HoldProgress) {
    val accent = Ink.accent
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF17485A).copy(alpha = 0.22f)).padding(horizontal = 16.dp, vertical = 14.dp)) {
        BasicText(p.label, style = words(16f, Ink.text, 22f))
        Canvas(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(14.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Ink.grid, cornerRadius = r)
            if (p.done > 0f) { val w = max(size.height, size.width * p.done); drawRoundRect(accent.copy(alpha = 0.18f), Offset(-3.dp.toPx(), -3.dp.toPx()), Size(w + 6.dp.toPx(), size.height + 6.dp.toPx()), CornerRadius(size.height)); drawRoundRect(accent, size = Size(w, size.height), cornerRadius = r) }
        }
        BasicText(p.note, style = words(15f, Ink.muted, 21f))
    }
}

/** Words in a chart: what is taken, and whether there's room. */
private class Room {
    private val taken = ArrayList<Rect>()
    fun free(r: Rect) = taken.none { it.overlaps(r) }
    fun keep(r: Rect) { taken.add(r) }
}

private fun TextMeasurer.words(s: String, style: TextStyle, wide: Float = Float.NaN, middle: Boolean = false) = measure(
    s, if (middle) style.copy(textAlign = TextAlign.Center) else style,
    constraints = if (wide.isNaN()) Constraints() else Constraints(maxWidth = wide.toInt().coerceAtLeast(1)),
)
private fun DrawScope.at(m: TextLayoutResult, x: Float, y: Float) = drawText(m, topLeft = Offset(x, y))
private fun boxOf(m: TextLayoutResult, x: Float, y: Float) = Rect(x, y, x + m.size.width, y + m.size.height)

private class Name(val text: TextLayoutResult, val box: Rect, val x: Float, val to: Float, val tint: Color)

/** How far out each hold was. Both axes are named; every bar has its figure, and a figure is moved up rather than left out. */
@Composable
private fun HoldBars(c: HoldChart, modifier: Modifier) {
    val text = rememberTextMeasurer(); val accent = Ink.accent; val grey = Ink.muted
    Canvas(modifier) {
        fun style(sp: Float, tint: Color, bold: Boolean = false) = words(sp, tint, sp * 1.2f).let { if (bold) it.copy(fontWeight = FontWeight.SemiBold) else it }
        val w = size.width; val gap = 4.dp.toPx()
        val title = text.words(c.title, style(14f, Ink.textSecondary), w)
        val ticks = (0..4).map { text.words(c.tick(it * c.step), style(13f, grey)) }
        val x0 = ticks.maxOf { it.size.width } + 9.dp.toPx(); val x1 = w
        val n = c.bars.size; val plot = x1 - x0
        val nowWide = if (c.nowHours == null) 0f else if (n == 0) min(plot, 140.dp.toPx()) else max(plot / (n + 1), min(68.dp.toPx() * fontScale, plot * 0.34f))
        val slot = if (n == 0) 0f else (plot - nowWide) / n
        fun middle(i: Int) = x0 + slot * (i + 0.5f)
        // Dates and hours under the bars are as large as their slot allows.
        val widest = c.bars.maxOfOrNull { max(text.words(it.date.ifEmpty { "0" }, style(13f, grey)).size.width, text.words(it.hours, style(13f, grey)).size.width) } ?: 0
        val k = if (widest == 0) 1f else min(1f, slot * 0.94f / widest)
        val below = text.words("0\n0", style(13f, grey)).size.height.toFloat()
        val axis = text.words(HoldTilePlan.BARS_AXIS, style(14f, Ink.textSecondary), plot, true)
        val y1 = size.height - axis.size.height - below - 2 * gap
        val bw = min(20.dp.toPx(), slot * 0.36f); val apart = 1.5.dp.toPx()
        fun centre(i: Int, learnt: Boolean) = if (c.bars[i].learnt == null) middle(i) else middle(i) + (if (learnt) 1 else -1) * (bw / 2 + apart)

        fun set(legend: TextLayoutResult?): Boolean {
            val y0 = title.size.height + (legend?.let { it.size.height + gap } ?: 0f) + text.words("0", style(13f, grey)).size.height / 2 + 6.dp.toPx()
            fun y(v: Double) = y1 - (v / c.top).toFloat() * (y1 - y0)
            val room = Room()
            // The bars first, then their figures, the lines over those left alone, and the names last: whatever comes later keeps out of the way.
            val bars = ArrayList<Pair<Rect, Pair<Color, Float>>>()
            val figures = ArrayList<Pair<TextLayoutResult, Offset>>()
            c.bars.forEachIndexed { i, b ->
                val lit = c.lit == null || c.lit == i
                for (learnt in listOf(false, true)) {
                    val v = (if (learnt) b.learnt else b.plain) ?: continue
                    val x = centre(i, learnt); val r = Rect(x - bw / 2, min(y(v), y1 - 1.5.dp.toPx()), x + bw / 2, y1)
                    bars.add(r to ((if (learnt) accent else grey) to (if (lit) 1f else 0.42f))); room.keep(r)
                }
            }
            c.bars.forEachIndexed { i, b ->
                val lit = c.lit == null || c.lit == i
                for (learnt in listOf(false, true)) {
                    val v = (if (learnt) b.learnt else b.plain) ?: continue
                    val m = text.words(if (learnt) b.learntText else b.plainText, style(if (c.lit == i) 14f else 13f, if (learnt) (if (lit) accent else grey) else (if (lit) Ink.text else grey), c.lit == i))
                    // Two figures side by side stand a little apart.
                    val lean = if (b.learnt == null) 0f else (if (learnt) 1 else -1) * 2.dp.toPx()
                    val x = (centre(i, learnt) + lean - m.size.width / 2f).coerceIn(x0, max(x0, x1 - m.size.width))
                    var yy = min(y(v), y1 - 1.5.dp.toPx()) - m.size.height
                    while (yy > title.size.height && !room.free(boxOf(m, x, yy))) yy -= 3.dp.toPx()
                    room.keep(boxOf(m, x, yy)); figures.add(m to Offset(x, yy))
                }
            }
            val lines = ArrayList<Pair<Path, Pair<TextLayoutResult, Offset>>>()
            for (br in c.brackets) {
                val a = x0 + slot * br.from + gap; val z = x0 + slot * (br.to + 1) - gap
                val m = text.words(br.label, style(13f, Ink.text), max(z - a, min(plot, 130.dp.toPx())), true)
                val x = ((a + z) / 2 - m.size.width / 2).coerceIn(x0, max(x0, x1 - m.size.width))
                var by = max(y(c.top * 0.92), y0 + m.size.height - 6.dp.toPx())
                while (by - m.size.height - 2.dp.toPx() > title.size.height && !room.free(boxOf(m, x, by - m.size.height - 2.dp.toPx()))) by -= 3.dp.toPx()
                val p = Path().apply { moveTo(a, by + 7.dp.toPx()); lineTo(a, by); lineTo(z, by); lineTo(z, by + 7.dp.toPx()) }
                room.keep(boxOf(m, x, by - m.size.height - 2.dp.toPx())); room.keep(Rect(a, by - gap, z, by + 7.dp.toPx()))
                lines.add(p to (m to Offset(x, by - m.size.height - 2.dp.toPx())))
            }
            val names = ArrayList<Name>()
            var fits = true
            if (legend == null && n > 0) {
                val i = c.named
                // [from] is the bar the name belongs to; the line comes down from the name to just above its figure.
                fun name(s: String, tint: Color, bar: Int, learnt: Boolean, left: Boolean?): Boolean {
                    val m = text.words(s, style(14f, tint), middle = true); val x = centre(bar, learnt)
                    val v = (if (learnt) c.bars[bar].learnt else c.bars[bar].plain) ?: return true
                    val tip = y(v) - text.words("0", style(14f, tint)).size.height - gap
                    val lx = (when (left) { true -> x - m.size.width + 14.dp.toPx(); false -> x - 14.dp.toPx(); null -> x - m.size.width / 2 }).coerceIn(x0, max(x0, x1 - m.size.width))
                    for (part in listOf(0.66, 0.56, 0.74, 0.46, 0.36, 0.26, 0.16)) {
                        val box = boxOf(m, lx, y(c.top * part) - m.size.height / 2)
                        if (box.top < y0 || box.bottom > tip - 6.dp.toPx() || x < box.left || x > box.right) continue
                        val leader = Rect(x - 1.dp.toPx(), box.bottom, x + 1.dp.toPx(), tip)
                        if (!room.free(box.inflate(2.dp.toPx())) || !room.free(leader)) continue
                        room.keep(box); room.keep(leader); names.add(Name(m, box, x, tip, tint)); return true
                    }
                    return false
                }
                fits = if (i != null) name("With learning", accent, i, true, false) && name("Without learning", Ink.textSecondary, i, false, true)
                else name(if (text.words("Without learning", style(14f, grey)).size.width < slot * 1.6f) "Without learning" else "Without\nlearning", Ink.textSecondary, 0, false, null)
            }
            if (!fits) return false

            at(title, 0f, 0f)
            legend?.let { at(it, 0f, title.size.height + gap / 2) }
            for (i in 0..4) { val yy = y((i * c.step).toDouble()); drawLine(Ink.grid, Offset(x0, yy), Offset(x1, yy), 1.dp.toPx()); at(ticks[i], x0 - 7.dp.toPx() - ticks[i].size.width, yy - ticks[i].size.height / 2f) }
            for ((r, look) in bars) {
                val (tint, a) = look; val round = CornerRadius(min(3.dp.toPx(), r.height / 2))
                if (a == 1f && c.lit != null) drawRoundRect(tint.copy(alpha = 0.16f), r.topLeft - Offset(3.dp.toPx(), 3.dp.toPx()), Size(r.width + 6.dp.toPx(), r.height + 3.dp.toPx()), CornerRadius(6.dp.toPx()))
                drawRoundRect(tint.copy(alpha = a), r.topLeft, r.size, round)
            }
            for (name in names) { drawLine(name.tint.copy(alpha = 0.8f), Offset(name.x, name.box.bottom), Offset(name.x, name.to), 1.dp.toPx()); at(name.text, name.box.left, name.box.top) }
            for ((p, label) in lines) { drawPath(p, Ink.textSecondary, style = Stroke(1.5.dp.toPx())); at(label.first, label.second.x, label.second.y) }
            for ((m, o) in figures) at(m, o.x, o.y)
            c.bars.forEachIndexed { i, b ->
                val tint = if (c.lit == null || c.lit == i) Ink.text else grey
                val d = text.words(b.date, style(13f * k, tint)); val h = text.words(b.hours, style(13f * k, tint))
                at(d, middle(i) - d.size.width / 2f, y1 + gap); at(h, middle(i) - h.size.width / 2f, y1 + gap + d.size.height)
            }
            c.nowHours?.let { hours ->
                val cx = x1 - nowWide / 2 - (if (n == 0) (plot - nowWide) / 2 else 0f); val wide = min(96.dp.toPx(), nowWide - 6.dp.toPx()); val top = y(c.top * 0.75)
                drawRoundRect(accent, Offset(cx - wide / 2, top), Size(wide, y1 - top), CornerRadius(6.dp.toPx()), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx()))))
                val say = "now:\nshows at\nthe next\ntime check"
                val full = text.words(say, style(13f, accent), middle = true); val f = min(1f, min((wide - gap) / full.size.width, (y1 - top - gap) / full.size.height))
                val m = text.words(say, style(13f * f, accent), middle = true)
                at(m, cx - m.size.width / 2f, (y(c.top * 0.4) - m.size.height / 2f).coerceIn(top + gap, max(top + gap, y1 - m.size.height)))
                val a = text.words("now", style(13f, accent)); val b = text.words(hours, style(13f, accent))
                at(a, cx - a.size.width / 2f, y1 + gap); at(b, cx - b.size.width / 2f, y1 + gap + a.size.height)
            }
            at(axis, x0 + (plot - axis.size.width) / 2, size.height - axis.size.height)
            return true
        }
        // Where the names find no place by their bars, they stand in a line under the axis's name.
        if (!set(null)) set(text.words(if (c.named != null) "Grey: without learning. Colour: with learning." else "Grey: without learning.", style(13f, Ink.textSecondary), w))
    }
}

/** The battery over the last day. Both axes are named; the highest and lowest carry their time. */
@Composable
private fun TempLine(c: TempChart, modifier: Modifier) {
    val text = rememberTextMeasurer(); val accent = Ink.accent
    Canvas(modifier) {
        fun style(sp: Float, tint: Color) = words(sp, tint, sp * 1.2f)
        fun tint(v: Double, a: Float = 1f) = Color(0xFF000000.toInt() or HoldTilePlan.tint(v)).copy(alpha = a)
        val w = size.width; val gap = 4.dp.toPx(); val grey = Ink.muted
        val title = text.words(HoldTilePlan.TEMP_AXIS_TOP, style(14f, Ink.textSecondary), w)
        val line = text.words("0", style(13f, grey)).size.height.toFloat()
        val values = (c.low..c.high step c.step).map { it to text.words("$it", style(13f, grey)) }
        val x0 = values.maxOf { it.second.size.width } + 9.dp.toPx(); val x1 = w - 10.dp.toPx()
        val axis = text.words(HoldTilePlan.TEMP_AXIS, style(14f, Ink.textSecondary), x1 - x0, true)
        // Above the plot a line for "now" and one for the highest; below it the lowest, the hours, the two days and the axis's name.
        val nowAt = title.size.height + gap; val highAt = nowAt + line
        val y0 = highAt + line + 6.dp.toPx()
        val axisAt = size.height - axis.size.height; val daysAt = axisAt - line - gap / 2; val hoursAt = daysAt - line; val lowAt = hoursAt - line - gap / 2
        val y1 = max(y0 + 20.dp.toPx(), lowAt - gap)
        fun x(at: Float) = x0 + (x1 - x0) * at
        fun y(v: Double) = y1 - ((v - c.low) / (c.high - c.low)).toFloat() * (y1 - y0)
        at(title, 0f, 0f)
        for ((v, m) in values) { val yy = y(v.toDouble()); drawLine(Ink.grid, Offset(x0, yy), Offset(x1, yy), 1.dp.toPx()); at(m, x0 - 7.dp.toPx() - m.size.width, yy - m.size.height / 2f) }
        var past = -1f
        for (t in c.ticks) {
            val px = x(t.at); drawLine(if (t.midnight) Color(0xFF56616D) else Ink.grid.copy(alpha = 0.6f), Offset(px, y0), Offset(px, y1 + 5.dp.toPx()), 1.dp.toPx())
            val m = text.words(t.label, style(13f, grey)); val l = (px - m.size.width / 2f).coerceIn(0f, max(0f, w - m.size.width))
            if (l > past) { at(m, l, hoursAt); past = l + m.size.width + gap }
            if (t.midnight) {
                val a = text.words("yesterday", style(13f, Ink.textSecondary)); val b = text.words("today", style(13f, Ink.textSecondary)); val half = 8.dp.toPx()
                val left = (px - half - a.size.width).coerceIn(0f, max(0f, w - a.size.width - b.size.width - 2 * half))
                at(a, left, daysAt); val mark = text.words("|", style(13f, grey)); at(mark, left + a.size.width + half - mark.size.width / 2f, daysAt); at(b, left + a.size.width + 2 * half, daysAt)
            }
        }
        at(axis, x0 + (x1 - x0 - axis.size.width) / 2, axisAt)
        val colours = (0..8).map { c.high - (c.high - c.low) * it / 8.0 }
        val stroke = Brush.verticalGradient(colours.map { tint(it) }, y0, y1)
        val soft = Brush.verticalGradient(colours.mapIndexed { i, v -> tint(v, 0.22f * (1f - i / 8f)) }, y0, y1)
        for (run in c.runs) {
            if (run.size < 2) { drawCircle(tint(run[0].c), 2.dp.toPx(), Offset(x(run[0].at), y(run[0].c))); continue }
            val p = Path(); run.forEachIndexed { i, d -> if (i == 0) p.moveTo(x(d.at), y(d.c)) else p.lineTo(x(d.at), y(d.c)) }
            val under = Path().apply { addPath(p); lineTo(x(run.last().at), y1); lineTo(x(run.first().at), y1); close() }
            drawPath(under, soft)
            drawPath(p, stroke, 0.14f, Stroke(10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)); drawPath(p, stroke, 0.22f, Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(p, stroke, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        for ((from, to) in c.empty) {
            val word = text.words("reading", style(13f, grey)).size.width
            val wide = x(to) - x(from) + (if (from == 0f) x0 / 2 else 0f)
            if (wide < word) continue
            val m = text.words(HoldTilePlan.NO_READING, style(13f, grey), wide, true)
            val l = ((x(from) + x(to)) / 2 - m.size.width / 2f).coerceIn(x0 + 2.dp.toPx(), max(x0 + 2.dp.toPx(), x1 - m.size.width))
            if (m.size.height < y1 - y0) at(m, l, y1 - m.size.height - gap)
        }
        val dashes = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx()))
        fun mark(d: TempDot, label: String, over: Boolean) {
            val p = Offset(x(d.at), y(d.c)); val m = text.words(label, style(13f, Ink.text), w)
            val ly = if (over) highAt else lowAt
            drawLine(Ink.text.copy(alpha = 0.35f), p, Offset(p.x, if (over) ly + m.size.height else ly), 1.dp.toPx(), pathEffect = dashes)
            drawCircle(GROUND, 6.dp.toPx(), p); drawCircle(Ink.text, 4.5.dp.toPx(), p)
            at(m, (p.x - m.size.width / 2f).coerceIn(0f, max(0f, w - m.size.width)), ly)
        }
        mark(c.highest, c.highestText, true)
        c.lowest?.let { mark(it, c.lowestText, false) }
        c.now?.let { d ->
            val p = Offset(x(d.at), y(d.c)); val m = text.words("now", style(13f, accent))
            drawLine(accent.copy(alpha = 0.45f), Offset(p.x, p.y - 9.dp.toPx()), Offset(p.x, nowAt + m.size.height), 1.dp.toPx(), pathEffect = dashes)
            drawCircle(accent, 9.dp.toPx(), p, style = Stroke(2.5.dp.toPx())); drawCircle(accent, 3.5.dp.toPx(), p)
            at(m, w - m.size.width, nowAt)
        }
    }
}
