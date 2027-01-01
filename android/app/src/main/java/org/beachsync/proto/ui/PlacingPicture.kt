package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.NameTag
import org.beachsync.proto.AudioOutput
import org.beachsync.proto.OutputIcon
import org.beachsync.proto.OutputKind
import org.beachsync.proto.PhoneRing
import org.beachsync.proto.Placing
import org.beachsync.proto.placingFor

/*
 * The pictures of where to put things before a test (PlacingPlan.kt has the words and places), in the line style of hand-off 9's earcup sketch. They
 * show who clicks and who listens, in turn; with reduced motion, No flashing or music playing they stand still.
 */

internal fun placingOf(o: AudioOutput) = placingFor(o.external, o.kind == OutputKind.PORTABLE_SPEAKER, o.kind == OutputKind.CAR, o.icon == OutputIcon.BT_EARBUDS, o.icon == OutputIcon.WIRED || o.icon == OutputIcon.USB)

/** The picture, what to do in a sentence, and what to check. */
@Composable
internal fun PlacingGuide(p: Placing, phones: Int = 2, still: Boolean = false, tips: Boolean = true, names: List<String> = emptyList()) {
    PlacingPicture(p, phones, still, names = names)
    BasicText(p.howFor(phones), style = Tokens.Text.body.style())
    if (tips) BasicText(p.tips.joinToString("  ·  "), style = Tokens.Text.small.style(Ink.textSecondary))
}

private const val TURN_S = 1.1f
private const val NAME_DP = 18   // the room for a name above and below a star

@Composable
/** [names]: the phones that are here, to label them; without, they're numbered. */
internal fun PlacingPicture(p: Placing, phones: Int = 2, still: Boolean = false, modifier: Modifier = Modifier, names: List<String> = emptyList()) {
    val ctx = LocalContext.current
    val calm = still || remember { reducedMotion(ctx) } || ScreenPrefs.noFlashing
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(calm) { if (calm) t = -1f else { val from = withFrameNanos { it }; while (true) withFrameNanos { t = (it - from) / 1e9f } } }
    val text = rememberTextMeasurer()
    val label = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 11.sp)
    Canvas(modifier.fillMaxWidth().height(if (p == Placing.PHONES && phones > 2) (200 + 2 * NAME_DP).dp else 188.dp).semantics { contentDescription = "Picture: " + p.howFor(phones) }) {
        val turn = if (t < 0) -1 else (t / TURN_S).toInt(); val wave = if (t < 0) 0.75f else t / TURN_S % 1f
        when (p) {
            Placing.PHONES -> phones(phones, names, turn, wave, text, label)
            Placing.CUP, Placing.WIRED -> cup(p == Placing.WIRED, turn, wave, text, label)
            Placing.BUD -> bud(turn, wave, text, label)
            Placing.SPEAKER -> speaker(turn, wave, text, label)
            Placing.CAR -> car(turn, wave, text, label)
        }
    }
}

private val DrawScope.line get() = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round)
private val BODY = Color(0xFF171D24)

private fun DrawScope.words(m: TextMeasurer, s: String, x: Float, y: Float, st: TextStyle) { val r = m.measure(s, st); drawText(r, topLeft = Offset((x - r.size.width / 2).coerceIn(0f, (size.width - r.size.width).coerceAtLeast(0f)), y)) }

/** A phone from above, its bottom edge down before turning: a speaker's slots, the socket and the mic. [on]: it's the one clicking. Not [here] yet: only an outline. */
private fun DrawScope.phone(x: Float, y: Float, w: Float, h: Float, deg: Float, on: Boolean, hears: Boolean, here: Boolean = true) = rotate(deg, Offset(x, y)) {
    val at = Offset(x - w / 2, y - h / 2); val c = CornerRadius(w * 0.17f)
    if (!here) { val d = 4.dp.toPx(); drawRoundRect(Ink.muted, at, Size(w, h), c, style = Stroke(1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(d, d)))); return@rotate }
    drawRoundRect(BODY, at, Size(w, h), c)
    drawRoundRect(if (on) Ink.accent else Ink.textSecondary, at, Size(w, h), c, style = line)
    drawRoundRect(Ink.grid, at + Offset(w * 0.09f, w * 0.1f), Size(w * 0.82f, h - w * 0.32f), CornerRadius(w * 0.1f), style = Stroke(1.dp.toPx()))
    val e = y + h / 2 - w * 0.11f; val s = w * 0.05f
    for (i in 0..2) drawCircle(if (on) Ink.accent else Ink.muted, s * 0.8f, Offset(x - w * (0.34f - 0.1f * i), e))
    mic(x + w * 0.27f, e, s, hears)
}

private fun DrawScope.mic(x: Float, y: Float, r: Float, hears: Boolean) {
    if (hears) drawCircle(Ink.accent.copy(alpha = 0.28f), r * 2.6f, Offset(x, y))
    drawCircle(if (hears) Ink.accent else Ink.text, r, Offset(x, y))
}

/** Sound leaving a point, towards [deg] clockwise from the right. */
private fun DrawScope.sound(x: Float, y: Float, deg: Float, wave: Float, tint: Color, reach: Float = 30f) {
    for (i in 0..2) {
        val k = (wave * 1.5f - i * 0.22f).coerceIn(0f, 1f); if (k <= 0f) continue
        val r = (9f + (reach - 9f) * (i + 1) / 3f).dp.toPx()
        drawArc(tint.copy(alpha = (1f - 0.24f * i) * k * (1f - ((wave - 0.8f) / 0.2f).coerceIn(0f, 1f))), deg - 38f, 76f, false, Offset(x - r, y - r), Size(2 * r, 2 * r), style = line)
    }
}

/** An open hand, fingers up, [w] wide: the measure for how far apart. */
private fun DrawScope.hand(x: Float, y: Float, w: Float) {
    val tint = Ink.muted; val f = w * 0.18f
    val lengths = floatArrayOf(0.62f, 0.78f, 0.72f, 0.54f)
    for (i in 0..3) drawRoundRect(tint, Offset(x - w * 0.36f + i * w * 0.215f, y - w * lengths[i]), Size(f, w * lengths[i] + w * 0.12f), CornerRadius(f / 2), style = Stroke(1.2.dp.toPx()))
    drawRoundRect(BODY, Offset(x - w * 0.38f, y), Size(w * 0.86f, w * 0.66f), CornerRadius(w * 0.2f)); drawRoundRect(tint, Offset(x - w * 0.38f, y), Size(w * 0.86f, w * 0.66f), CornerRadius(w * 0.2f), style = Stroke(1.2.dp.toPx()))
    rotate(-38f, Offset(x - w * 0.34f, y + w * 0.34f)) { drawRoundRect(tint, Offset(x - w * 0.43f, y - w * 0.12f), Size(f, w * 0.5f), CornerRadius(f / 2), style = Stroke(1.2.dp.toPx())) }
}

private fun DrawScope.span(x0: Float, x1: Float, y: Float, m: TextMeasurer, s: String, st: TextStyle) {
    val c = Ink.textSecondary; val a = 4.dp.toPx(); val th = 1.2.dp.toPx()
    drawLine(c, Offset(x0, y), Offset(x1, y), th)
    for ((x, d) in listOf(x0 to 1f, x1 to -1f)) { drawLine(c, Offset(x, y), Offset(x + d * a, y - a), th); drawLine(c, Offset(x, y), Offset(x + d * a, y + a), th) }
    words(m, s, (x0 + x1) / 2, y + 4.dp.toPx(), st)
}

private fun DrawScope.phones(n: Int, names: List<String>, turn: Int, wave: Float, m: TextMeasurer, st: TextStyle) {
    val room = if (n > 2) NAME_DP.dp.toPx() else 0f
    val ring = PhoneRing(n, size.width, size.height - 2 * room); val come = if (names.isEmpty()) ring.spots.size else minOf(names.size, ring.spots.size)
    val now = if (turn < 0) 0 else turn % come
    if (ring.spots.size == 2) {
        val (a, b) = ring.spots; val y = a.y + ring.phoneH / 2
        hand((a.x + b.x) / 2, a.y + ring.phoneH * 0.06f, ring.phoneW * 0.86f)
        drawLine(Ink.muted, Offset(a.x - ring.phoneW, y), Offset(b.x + ring.phoneW, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())))
        span(a.x + ring.phoneW / 2, b.x - ring.phoneW / 2, y + 17.dp.toPx(), m, "a hand", st)
    }
    translate(top = room) { ring.spots.forEachIndexed { i, s ->
        phone(s.x, s.y, ring.phoneW, ring.phoneH, s.deg, i == now, i != now && come > 1, i < come)
        if (i == now) { val (ex, ey) = ring.edge(s); sound(ex, ey, s.deg + 90f, wave, Ink.accent, if (n > 2) 22f else 26f) }
    } }
    // Each name just beyond its phone's top edge.
    ring.spots.forEachIndexed { i, s ->
        val r = m.measure(names.getOrNull(i) ?: if (names.isNotEmpty()) "to join" else if (i == 0) "This phone" else "Phone ${i + 1}", if (i == now) st.copy(color = Ink.accent) else st, TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = (if (n > 6) 66.dp else if (n > 2) 84.dp else 116.dp).roundToPx()))
        val (tx, ty) = ring.top(s); val (ox, oy) = ring.out(s); val w = r.size.width; val h = r.size.height
        val off = w / 2 * kotlin.math.abs(ox) + h / 2 * kotlin.math.abs(oy) + 4.dp.toPx()   // the whole name clear of the edge, whichever way that faces
        drawText(r, topLeft = Offset((tx + ox * off - w / 2).coerceIn(0f, (size.width - w).coerceAtLeast(0f)), (room + ty + oy * off - h / 2).coerceIn(0f, (size.height - h).coerceAtLeast(0f))))
    }
}

private fun DrawScope.cup(wired: Boolean, turn: Int, wave: Float, m: TextMeasurer, st: TextStyle) {
    val u = 1.dp.toPx(); val x = size.width / 2 - 62 * u; val phoneNow = turn < 0 || turn % 2 == 0
    val cx = if (wired) x + 20 * u else x + 4 * u; val cy = 128 * u
    phone(x, 68 * u, 62 * u, 122 * u, 0f, phoneNow, false)
    // The band, the far cup, then the near one over the phone's edge, see-through so the mic shows.
    val band = Path().apply { moveTo(cx + 34 * u, cy - 18 * u); cubicTo(cx + 44 * u, 14 * u, cx + 124 * u, 14 * u, cx + 134 * u, cy - 26 * u) }
    drawPath(band, Ink.textSecondary, style = Stroke(5 * u, cap = StrokeCap.Round)); drawPath(band, BODY, style = Stroke(2.4f * u, cap = StrokeCap.Round))
    drawRoundRect(BODY, Offset(cx + 120 * u, cy - 28 * u), Size(28 * u, 58 * u), CornerRadius(13 * u)); drawRoundRect(Ink.textSecondary, Offset(cx + 120 * u, cy - 28 * u), Size(28 * u, 58 * u), CornerRadius(13 * u), style = line)
    if (wired) {
        val plug = x - 14 * u
        drawPath(Path().apply { moveTo(plug, 139 * u); cubicTo(plug, 182 * u, cx + 90 * u, 186 * u, cx + 134 * u, cy + 30 * u) }, Ink.textSecondary, style = line)
        drawRoundRect(Ink.textSecondary, Offset(plug - 4 * u, 129 * u), Size(8 * u, 13 * u), CornerRadius(2 * u))
    }
    val at = Offset(cx - (if (wired) 30 else 42) * u, cy - 27 * u); val s = Size((if (wired) 62 else 84) * u, 54 * u)
    drawOval(BODY.copy(alpha = 0.82f), at, s); drawOval(if (phoneNow) Ink.textSecondary else Ink.accent, at, s, style = line)
    drawOval(Ink.muted, at + Offset(8 * u, 7 * u), Size(s.width - 16 * u, s.height - 14 * u), style = Stroke(1 * u))
    mic(x + 62 * u * 0.27f, 129 * u - 62 * u * 0.11f, 3.4f * u, true)
    if (phoneNow) sound(x - 31 * u, 108 * u, 180f, wave, Ink.accent) else sound(cx + s.width / 2 - 8 * u, cy + 6 * u, 20f, wave, Ink.accent)
    words(m, "mic under the cup", (if (wired) size.width / 2 - 128 * u else cx), 162 * u, st)
    words(m, if (phoneNow) "the phone clicks" else "then the headphones", size.width / 2 + 74 * u, 162 * u, st.copy(color = Ink.accent))
}

private fun DrawScope.bud(turn: Int, wave: Float, m: TextMeasurer, st: TextStyle) {
    val u = 1.dp.toPx(); val x = size.width / 2 - 26 * u; val edge = 92 * u; val phoneNow = turn < 0 || turn % 2 == 0; val mx = x + 46 * u
    // Only the bottom of the phone, close up.
    clipRect(0f, 0f, size.width, size.height) {
        drawRoundRect(BODY, Offset(x - 84 * u, -80 * u), Size(168 * u, 80 * u + edge), CornerRadius(26 * u)); drawRoundRect(if (phoneNow) Ink.accent else Ink.textSecondary, Offset(x - 84 * u, -80 * u), Size(168 * u, 80 * u + edge), CornerRadius(26 * u), style = line)
        drawRoundRect(Ink.grid, Offset(x - 74 * u, -80 * u), Size(148 * u, 80 * u + edge - 26 * u), CornerRadius(17 * u), style = Stroke(1 * u))
    }
    for (i in 0..4) drawCircle(if (phoneNow) Ink.accent else Ink.muted, 2.6f * u, Offset(x - 62 * u + i * 9 * u, edge - 11 * u))
    drawRoundRect(Ink.muted, Offset(x - 11 * u, edge - 15 * u), Size(22 * u, 8 * u), CornerRadius(4 * u), style = Stroke(1.2f * u))
    mic(mx, edge - 11 * u, 3.2f * u, true)
    // The bud, tip up against the edge under the mic.
    val tint = if (phoneNow) Ink.textSecondary else Ink.accent
    rotate(-14f, Offset(mx, edge + 6 * u)) {
        drawRoundRect(BODY, Offset(mx - 6 * u, edge + 34 * u), Size(12 * u, 52 * u), CornerRadius(6 * u)); drawRoundRect(tint, Offset(mx - 6 * u, edge + 34 * u), Size(12 * u, 52 * u), CornerRadius(6 * u), style = line)
        drawCircle(BODY, 17 * u, Offset(mx, edge + 29 * u)); drawCircle(tint, 17 * u, Offset(mx, edge + 29 * u), style = line)
        drawRoundRect(BODY, Offset(mx - 9 * u, edge + 2 * u), Size(18 * u, 13 * u), CornerRadius(6 * u)); drawRoundRect(tint, Offset(mx - 9 * u, edge + 2 * u), Size(18 * u, 13 * u), CornerRadius(6 * u), style = line)
    }
    if (phoneNow) sound(x - 44 * u, edge, 90f, wave, Ink.accent) else sound(mx + 14 * u, edge + 18 * u, 10f, wave, Ink.accent, 26f)
    drawLine(Ink.textSecondary, Offset(mx + 5 * u, edge - 11 * u), Offset(x + 92 * u, edge - 11 * u), 1 * u); words(m, "mic", x + 106 * u, edge - 18 * u, st)
    words(m, if (phoneNow) "the phone clicks" else "then the bud", x - 44 * u, 158 * u, st.copy(color = Ink.accent))
}

private fun DrawScope.speaker(turn: Int, wave: Float, m: TextMeasurer, st: TextStyle) {
    val u = 1.dp.toPx(); val c = size.width / 2; val y = 78 * u; val phoneNow = turn < 0 || turn % 2 == 0
    phone(c - 84 * u, y, 50 * u, 100 * u, -90f, phoneNow, !phoneNow)
    val at = Offset(c + 46 * u, y - 60 * u); val s = Size(74 * u, 120 * u); val tint = if (phoneNow) Ink.textSecondary else Ink.accent
    drawRoundRect(BODY, at, s, CornerRadius(20 * u)); drawRoundRect(tint, at, s, CornerRadius(20 * u), style = line)
    for (r in 0..8) for (k in 0..4) drawCircle(Ink.muted, 1.5f * u, Offset(at.x + 13 * u + k * 12 * u, at.y + 14 * u + r * 11.5f * u))
    if (phoneNow) sound(c - 34 * u, y, 0f, wave, Ink.accent) else sound(at.x, y, 180f, wave, Ink.accent)
    span(c - 34 * u, at.x, y + 72 * u, m, "a hand", st)
    words(m, if (phoneNow) "the phone clicks" else "then the speaker", c - 84 * u, y + 76 * u, st.copy(color = Ink.accent))
}

private fun DrawScope.car(turn: Int, wave: Float, m: TextMeasurer, st: TextStyle) {
    val u = 1.dp.toPx(); val c = size.width / 2; val y = 82 * u; val phoneNow = turn < 0 || turn % 2 == 0
    drawRoundRect(BODY, Offset(c - 140 * u, y - 74 * u), Size(280 * u, 148 * u), CornerRadius(50 * u)); drawRoundRect(Ink.textSecondary, Offset(c - 140 * u, y - 74 * u), Size(280 * u, 148 * u), CornerRadius(50 * u), style = line)
    // The front is on the left: windscreen, rear window, two front seats and the bench.
    drawPath(Path().apply { moveTo(c - 52 * u, y - 60 * u); quadraticTo(c - 82 * u, y, c - 52 * u, y + 60 * u) }, Ink.muted, style = line)
    drawPath(Path().apply { moveTo(c + 104 * u, y - 52 * u); quadraticTo(c + 116 * u, y, c + 104 * u, y + 52 * u) }, Ink.muted, style = line)
    for (k in listOf(-1, 1)) drawRoundRect(Ink.grid, Offset(c - 22 * u, y + k * 32 * u - 23 * u), Size(46 * u, 46 * u), CornerRadius(12 * u), style = line)
    drawRoundRect(Ink.grid, Offset(c + 48 * u, y - 55 * u), Size(40 * u, 110 * u), CornerRadius(12 * u), style = line)
    for ((k, dir) in listOf(-1 to 90f, 1 to -90f)) for (x in floatArrayOf(-30f, 62f)) {
        val sy = y + k * 66 * u; drawCircle(if (phoneNow) Ink.muted else Ink.accent, 4 * u, Offset(c + x * u, sy)); if (!phoneNow) sound(c + x * u, sy, dir, wave, Ink.accent, 20f)
    }
    phone(c + 2 * u, y + 32 * u, 21 * u, 42 * u, 90f, phoneNow, !phoneNow)
    if (phoneNow) sound(c - 19 * u, y + 32 * u, 180f, wave, Ink.accent, 20f)
    words(m, "front", c - 108 * u, y - 8 * u, st)
    words(m, if (phoneNow) "the phone clicks, where your head is" else "then the car's speakers", c, 164 * u, st.copy(color = Ink.accent))
}

/** Every picture on one page, to look at before starting (Calibration, How to place things). */
@Composable
fun PlacingPage(state: BenchState, actions: BenchActions, back: () -> Unit) {
    Named(NameTag.PLACING)
    var pick by remember { mutableStateOf(placingOf(actions.output())) }
    var phones by remember { mutableIntStateOf(2) }
    CalPage {
        ScreenHeader("How to place things", back)
        Card(NameTag.IN_PLACING_WHAT_YOURE_TESTING) {
            BasicText("WHAT ARE YOU TESTING?", style = Tokens.Text.cardLabel.style())
            Choices(Placing.entries, pick, { if (it == Placing.PHONES) "The phone's own speaker" else it.title }) { pick = it }
        }
        Card(NameTag.IN_PLACING_HOW_MANY_PHONES) {
            BasicText(pick.title.uppercase(), style = Tokens.Text.cardLabel.style())
            PlacingGuide(pick, phones, state.session != null)
            if (pick == Placing.PHONES) Choices((2..8).toList(), phones, { if (it == 2) "2 phones" else "$it" }) { phones = it }
        }
    }
}

/** Chips to pick one of a few. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Choices(all: List<T>, now: T, name: (T) -> String, pick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for (v in all) Pick(name(v), v == now) { pick(v) } }
}
