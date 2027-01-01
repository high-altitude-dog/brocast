package org.beachsync.proto.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*

/** The last round as the tile needs it: read once a second while the tile is in view, and nothing of it is asked for. */
private class RoundNow(val info: NtpRoundInfo?, val round: NtpRoundSnapshot?, val age: String, val gps: Pair<Double, Double>?)

private fun roundNow(state: BenchState): RoundNow {
    val ntp = state.session?.ntp ?: ClockRounds.idleNtp; val info = ntp?.lastRound
    val round = ntp?.lastSnapshot?.takeIf { info != null && it.servers.isNotEmpty() }
    val g = FlowTime.gps; val minus = ntp?.minusGpsUs ?: Double.NaN
    val age = if (ntp != null && ntp.lastRoundBootMs > 0) android.os.SystemClock.elapsedRealtime() - ntp.lastRoundBootMs else 0L
    return RoundNow(info, round, roundAge(age), if (g != null && !minus.isNaN()) -minus / 1e3 to g.errAt(Session.nowBoot()) / 1e6 else null)
}

/**
 * How the clock is set, on a whole screen: every server's answer as the stretch of time it allows, and under them how many agree at each moment (Marzullo's rule). The highest step is where the time is.
 * A finger drawn across counts the answers at any moment. [open]: the sheet with the five steps and the sums. The rules and the words are in RoundPlan.kt.
 */
@Composable
internal fun JumboRound(state: BenchState, open: () -> Unit) {
    var now by remember { mutableStateOf(roundNow(state)) }
    val seen by rememberUpdatedState(inView.current); val flight by rememberUpdatedState(inFlight.current); val latest by rememberUpdatedState(state)
    LaunchedEffect(Unit) { while (true) { if (seen() && !flight()) now = roundNow(latest); delay(1000) } }
    val info = now.info; val round = now.round; val calm = calm()
    // The lines open from their readings once for each round, the first time somebody looks.
    val grow = remember { Animatable(1f) }; var played by remember { mutableIntStateOf(-1) }
    LaunchedEffect(round?.seq, calm) {
        val seq = round?.seq ?: return@LaunchedEffect
        if (calm) { grow.snapTo(1f); return@LaunchedEffect }
        if (seq == played) return@LaunchedEffect
        while (!seen() || flight()) delay(120)
        played = seq; grow.snapTo(0f); grow.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
    }
    var at by remember { mutableStateOf<Float?>(null) }
    // A new round is another picture: what was under the finger is gone.
    LaunchedEffect(round?.seq) { at = null }
    var drawn by remember { mutableStateOf<RoundPicture?>(null) }
    val answer = if (info == null) (if (FlowTime.netUp) "Asking" else "No internet") else "±" + fmtSecMs(info.boundNs / 1e9) + " ms"
    val under = if (info != null) RoundPlan.under(info.method, info.agreeing, info.used, info.of, now.age) else if (FlowTime.netUp) "the time servers’ first answers are on their way" else "it asks the time servers once there is a connection"
    Jumbo(RoundPlan.NAME, answer, under, open, "see it step by step", talk = RoundPlan.talk(answer, under), foot = {
        // As many lines are kept whatever it says, so the picture doesn't move under a finger.
        val p = drawn
        if (p != null) BasicText(RoundPlan.foot(p, at?.let(p::ms)), style = Tokens.Text.small.style(if (at != null) Ink.text else Ink.textSecondary).copy(fontSize = 14.sp, lineHeight = 19.sp, shadow = LIFT), minLines = 4, maxLines = 4, overflow = TextOverflow.Ellipsis)
        Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = open), Alignment.CenterStart) { BasicText(RoundPlan.STEPS + " ›", style = Tokens.Text.bodyStrong.style(Ink.accent).copy(fontSize = 15.sp, shadow = LIFT), maxLines = 1) }
    }) { c ->
        if (round == null) { JumboNobody(c); return@Jumbo }
        val d = LocalDensity.current; val scale = d.fontScale.coerceAtMost(1.5f); val text = rememberTextMeasurer()
        val curve = if (c.roomHigh < 330.dp) 44.dp else 74.dp
        // Over the lines two or three lines of words, under them the count, its words, the figures and what they mean.
        val headHigh = (34 * scale).dp; val feet = curve + (56 * scale).dp; val rowHigh = (25 * scale).dp
        val rows = ((c.roomHigh - headHigh - feet) / rowHigh).toInt().coerceIn(3, 14)
        val p = remember(round, rows, now.gps) { RoundPlan.picture(round, rows, now.gps) }
        SideEffect { drawn = p }
        val tint = sourceColour(SourceKind.INTERNET); val sky = sourceColour(SourceKind.SATELLITES); val muted = Ink.muted
        val pic by rememberUpdatedState(p)
        Canvas(Modifier.fillMaxSize().semantics {
            contentDescription = "Count the answers at a moment"; stateDescription = RoundPlan.foot(p, p.ms(at ?: 0.5f)).substringBefore(" Tap"); progressBarRangeInfo = ProgressBarRangeInfo(at ?: 0.5f, 0f..1f); setProgress { at = it.coerceIn(0f, 1f); true }
        }.pointerInput(c.start, c.end, c.top, c.bottom) {
            fun put(x: Float) { at = ((x - c.start.toPx()) / (size.width - c.start.toPx() - c.end.toPx())).coerceIn(0f, 1f) }
            awaitEachGesture {
                // Sideways is the finger's; up and down stays Home's.
                val down = awaitFirstDown(requireUnconsumed = false); val slid = awaitHorizontalTouchSlopOrCancellation(down.id) { ch, _ -> ch.consume() }
                if (slid == null) {
                    val up = currentEvent.changes.firstOrNull { it.id == down.id }
                    if (up != null && !up.pressed && !up.isConsumed && up.position.y > c.top.toPx() && up.position.y < size.height - c.bottom.toPx()) { if (at != null) at = null else put(up.position.x) }
                    return@awaitEachGesture
                }
                put(slid.position.x); drag(slid.id) { it.consume(); put(it.position.x) }
            }
        }) {
            val left = c.start.toPx(); val right = size.width - c.end.toPx(); val wide = right - left; val u = density
            fun x(ms: Double) = left + wide * pic.x(ms)
            val small = Tokens.Text.small.style(muted).copy(fontSize = 11.5.sp, lineHeight = 15.sp, shadow = LIFT); val fig = Tokens.Text.valueSmall.style(muted).copy(fontSize = 10.5.sp, shadow = LIFT)
            fun say(s: String, st: androidx.compose.ui.text.TextStyle, lines: Int = 1) = text.measure(s, st, overflow = TextOverflow.Ellipsis, maxLines = lines, constraints = Constraints(maxWidth = wide.toInt().coerceAtLeast(1)))
            var y = c.top.toPx() + 4 * u
            say(RoundPlan.over(p), small, 2).let { drawText(it, topLeft = Offset(left, y)) }
            y += headHigh.toPx()
            val rowsTop = y; val row = rowHigh.toPx(); val rowsFoot = rowsTop + row * p.lines.size
            val here = at?.let(p::ms); val hx = at?.let { left + wide * it }
            val sayAgree = say(RoundPlan.AGREE, small); val curveTop = rowsFoot + sayAgree.size.height + 8 * u; val curveFoot = curveTop + curve.toPx()
            // The stretch most of them share, through the lines and the count under them.
            p.band?.let { (a, b) ->
                val x0 = x(a).coerceIn(left, right); val w = (x(b).coerceIn(left, right) - x0).coerceAtLeast(2 * u)
                drawRect(Brush.verticalGradient(listOf(tint.copy(alpha = 0.16f), tint.copy(alpha = 0.42f)), rowsTop, curveFoot), Offset(x0, rowsTop), Size(w, curveFoot - rowsTop))
                for (e in listOf(x0, x0 + w)) drawLine(tint.copy(alpha = 0.7f), Offset(e, rowsTop), Offset(e, curveFoot), 1 * u)
            }
            // The answers: a name, and under it the time it allows, with its own reading as a dot.
            val g = grow.value; val dots = PathEffect.dashPathEffect(floatArrayOf(4 * u, 4 * u))
            p.lines.forEachIndexed { i, l ->
                val cy = rowsTop + row * (i + 1) - 5 * u; val lit = here == null || l.holds(here)
                val colour = (if (l.gps) sky else if (l.kept) tint else muted).let { if (lit) it else it.copy(alpha = 0.3f) }
                val k = if (g >= 1f) 1f else (g * 1.6f - 0.6f * i / p.lines.size).coerceIn(0f, 1f)
                val dot = x(l.at); val a = dot + (x(l.from) - dot) * k; val b = dot + (x(l.to) - dot) * k
                val gone = a > right || b < left
                val name = say(l.name + if (gone) ", at ${RoundPlan.signed(l.at)} ms" else "", small.copy(color = (if (l.kept) Ink.text else muted).let { if (lit) it else it.copy(alpha = 0.45f) }))
                drawText(name, topLeft = Offset(left, cy - 4 * u - name.size.height))
                // One that lies past the edge is an arrow towards it.
                if (gone) { val e = if (a > right) right else left; val s = if (a > right) -1 else 1; for (t in intArrayOf(-1, 1)) drawLine(colour, Offset(e, cy), Offset(e + s * 6 * u, cy + t * 4 * u), 1.8f * u, StrokeCap.Round) }
                else clipRect(left - 4 * u, 0f, right + 4 * u, size.height) {
                    drawLine(colour, Offset(a, cy), Offset(maxOf(b, a + 2 * u), cy), (if (l.gps) 4f else 3f) * u, StrokeCap.Round, if (l.kept) null else dots)
                    drawCircle(GROUND, 4.5f * u, Offset(dot, cy)); drawCircle(if (l.kept) Color.White.copy(alpha = if (lit) 1f else 0.45f) else colour, 3 * u, Offset(dot, cy))
                }
            }
            // How many agree, as steps: up where a line begins, down where one ends.
            drawText(sayAgree, topLeft = Offset(left, rowsFoot + 5 * u))
            val most = p.most.coerceAtLeast(1); fun cy(n: Int) = curveFoot - (curveFoot - curveTop) * 0.86f * n / most
            val line = Path(); var n = p.agree(-p.axis); line.moveTo(left, cy(n))
            for ((ms, k) in p.steps) { if (ms <= -p.axis) continue; if (ms >= p.axis) break; val px = x(ms); line.lineTo(px, cy(n)); n = k; line.lineTo(px, cy(n)) }
            line.lineTo(right, cy(n))
            val ground = Path().apply { addPath(line); lineTo(right, curveFoot); lineTo(left, curveFoot); close() }
            drawPath(ground, Brush.verticalGradient(listOf(tint.copy(alpha = 0.45f), tint.copy(alpha = 0.06f)), curveTop, curveFoot)); drawPath(line, tint, style = Stroke(2 * u))
            drawLine(Color.White.copy(alpha = 0.25f), Offset(left, curveFoot), Offset(right, curveFoot), 1 * u)
            say("${p.most} of ${p.answers}" + if (p.band != null) " " + RoundPlan.OVERLAP else " at most", fig.copy(color = Color.White)).let { m ->
                // Beside the highest step, on the side with room, so it never stands on the line.
                val from = p.steps.firstOrNull { it.second == p.most }?.first ?: 0.0; val to = p.steps.firstOrNull { it.first > from && it.second < p.most }?.first ?: from
                val px = x(to) + 6 * u; drawText(m, topLeft = Offset(if (px + m.size.width <= right) px else (x(from) - 6 * u - m.size.width).coerceAtLeast(left), curveTop - 2 * u))
            }
            // The figures, and what they are.
            for (k in listOf(-1.0, -0.5, 0.0, 0.5, 1.0)) {
                val m = say(RoundPlan.signed(k * p.axis), fig); val px = x(k * p.axis)
                drawLine(Color.White.copy(alpha = 0.35f), Offset(px, curveFoot), Offset(px, curveFoot + 4 * u), 1 * u)
                drawText(m, topLeft = Offset((px - m.size.width / 2).coerceIn(left, (right - m.size.width).coerceAtLeast(left)), curveFoot + 5 * u))
            }
            say(RoundPlan.AXIS, small).let { drawText(it, topLeft = Offset(left + (wide - it.size.width) / 2, curveFoot + 6 * u + it.size.height)) }
            // Where the finger is.
            if (hx != null && here != null) { drawLine(Color.White, Offset(hx, rowsTop), Offset(hx, curveFoot), 1.6f * u); val py = cy(p.agree(here)); drawCircle(GROUND, 7 * u, Offset(hx, py)); drawCircle(Color.White, 5 * u, Offset(hx, py)) }
        }
    }
}
