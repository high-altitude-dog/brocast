package org.beachsync.proto.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.NtpServers
import org.beachsync.proto.NtpFate
import org.beachsync.proto.NtpRoundSnapshot
import org.beachsync.proto.ClockRounds
import org.beachsync.proto.FlowTime
import org.beachsync.proto.NtpClient
import org.beachsync.proto.NtpRoundInfo
import org.beachsync.proto.NtpSettings
import org.beachsync.proto.SheetView
import org.beachsync.proto.fmtSecMs
import org.beachsync.proto.sheetView
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/*
 * Hand-off 75 §1: "How the clock is set", the app's version of the web player's sheet. One NTP round on one axis: each answer's
 * range, the overlap Brocast uses, the average it beats. Opens from the ± on the Now playing badge, Time signals' NTP servers
 * section (inline, same picture) and Settings › Time › Internet time. Reads only what NtpClient and FlowTime already publish.
 */

/** Open from anywhere; MainActivity hosts it over whichever page asked. */
object ClockSheet {
    var open by mutableStateOf(false)
}

private val ROW = 22.dp
private val TOP = 18.dp       // room for the OVERLAP label
private val FOOT = 50.dp      // the AVERAGE bracket, the axis figures and its note
private const val LESSON_MS = 900f

private fun reduced(ctx: android.content.Context) =
    runCatching { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)

/** What the sheet reads, gathered once per tick. */
internal class RoundSeen(val ntp: NtpClient?, val info: NtpRoundInfo?, val round: NtpRoundSnapshot?, val view: SheetView?, val ageMs: Long, val boot: Long)

internal fun roundSeen(state: BenchState, boot: Long, maxRows: Int = Int.MAX_VALUE): RoundSeen {
    val ntp = state.session?.ntp ?: ClockRounds.idleNtp
    val info = ntp?.lastRound
    val round = ntp?.lastSnapshot?.takeIf { info != null && it.servers.isNotEmpty() }
    val g = FlowTime.gps
    val minus = ntp?.minusGpsUs ?: Double.NaN
    val view = round?.let {
        if (g != null && !minus.isNaN()) sheetView(it, -minus * 1e-6, g.errAt(boot) / 1e9, maxRows) else sheetView(it, null, null, maxRows)
    }
    val age = if (ntp != null && ntp.lastRoundBootMs > 0) android.os.SystemClock.elapsedRealtime() - ntp.lastRoundBootMs else 0L
    return RoundSeen(ntp, info, round, view, age, boot)
}

internal fun roundAge(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s < 2) "just now" else if (s < 90) "$s s ago" else "${(s + 30) / 60} min ago"
}

internal fun nextRound(ntp: NtpClient, ageMs: Long): String {
    val every = NtpSettings.intervalMin
    return when {
        ntp.samples < 4 -> "Next round in under a minute."
        every == NtpSettings.ONLY_WHEN_NEEDED -> "Next round only when needed."
        else -> {
            val left = every * 60_000L - ageMs
            if (left <= 30_000L) "Next round any moment." else "Next round in ${ceil(left / 60_000.0).toInt()} min."
        }
    }
}

private fun nextShort(ntp: NtpClient, ageMs: Long): String {
    val every = NtpSettings.intervalMin
    return when {
        ntp.samples < 4 -> "next in under a minute"
        every == NtpSettings.ONLY_WHEN_NEEDED -> "next when needed"
        else -> "next in ${ceil(max(0L, every * 60_000L - ageMs) / 60_000.0).toInt()} min"
    }
}

private fun subLine(info: NtpRoundInfo): String = when (info.method) {
    "intersection" -> "where ${info.agreeing} of ${info.of} answers overlap"
    "single" -> "the narrowest of ${info.of} answers: too few answered to overlap"
    else -> "the average of ${info.used} of ${info.of} answers: too few agreed to overlap this round"
}

@Composable
fun ClockSheetHost(state: BenchState) {
    if (ClockSheet.open) ClockSheetContent(state) { ClockSheet.open = false }
}

@Composable
private fun ClockSheetContent(state: BenchState, close: () -> Unit) {
    val boot = rememberTick(1000L).value
    val l = roundSeen(state, boot)
    val ctx = LocalContext.current
    val still = remember { reduced(ctx) }
    var replay by remember { mutableIntStateOf(0) }
    var picked by remember { mutableIntStateOf(-1) }
    Sheet(close) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText("How the clock is set", Modifier.weight(1f), Tokens.Text.screenTitle.style().copy(fontSize = 20.sp))
            BasicText("Close", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = close).padding(12.dp), Tokens.Text.bodyStrong.style(Ink.textSecondary))
        }
        val info = l.info
        val ntp = l.ntp
        // Lead
        BasicText("THIS ROUND", style = Tokens.Text.eyebrow.style())
        if (info == null || ntp == null) {
            BasicText("±…", style = Tokens.Text.value.style(Ink.muted).copy(fontSize = 34.sp))
            BasicText("Asking ${NtpServers.pool().size} servers for the time…", style = Tokens.Text.body.style(Ink.textSecondary))
            return@Sheet
        }
        val cut = info.method == "intersection"
        BasicText("±" + fmtSecMs(info.boundNs / 1e9) + " ms", style = Tokens.Text.value.style(Ink.accent).copy(fontSize = 34.sp))
        BasicText("${subLine(info)} · round ${roundAge(l.ageMs)}", style = Tokens.Text.body.style(Ink.textSecondary))

        BetweenRounds(ntp, info, l.ageMs, boot)

        val v = l.view
        if (v != null) {
            RoundChart(v, still, replay, picked, interactive = true) { picked = it }
            val cap = v.rows.getOrNull(picked)?.says ?: "Tap or drag across the bars to see each answer."
            BasicText(cap, style = Tokens.Text.body.style(if (picked >= 0) Ink.text else Ink.textSecondary))
            if (v.gpsDisagrees) BasicText("GPS and internet time disagree: using internet time.", style = Tokens.Text.body.style(Ink.warn))
            if (cut) {
                BasicText("Averaging the same answers would say ±${fmtSecMs(v.averageBound)} ms.", style = Tokens.Text.body.style())
                if (!still) BasicText("Show me again", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { replay++ }.padding(vertical = 12.dp), Tokens.Text.body.style(Ink.accent))
            }
        } else {
            // A round without its server-by-server snapshot: show the totals only.
            BasicText("${info.answered} of ${info.asked} servers answered; ${info.used} of ${info.of} were used.", style = Tokens.Text.small.style(Ink.muted))
        }

        BasicText(roundPlainly(info), style = Tokens.Text.body.style())
        Steps(info.asked)
        TechnicalDetail(info)
        Foot()
    }
}

/** Card 3: the ± now, between rounds, and a sawtooth of the last 30 min (rounds as dots, the line climbs between them). */
@Composable
private fun BetweenRounds(ntp: NtpClient, info: NtpRoundInfo, ageMs: Long, boot: Long) {
    val fit = FlowTime.ntp ?: return
    val roundMs = info.boundNs / 1e6
    val drift = fit.growth * ageMs   // ns per ns × ms = ms
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Column(
        Modifier.fillMaxWidth().background(Ink.bg, shape).border(Tokens.Stroke.card.dp, Ink.border, shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText("NOW, BETWEEN ROUNDS", Modifier.weight(1f), Tokens.Text.cardLabel.style())
            BasicText("±" + fmtSecMs((roundMs + drift) / 1e3) + " ms", style = Tokens.Text.value.style())
        }
        val mins = (ageMs / 60_000L).toInt()
        BasicText(
            "This round's ±${fmtSecMs(roundMs / 1e3)} ms, plus up to ${fmtSecMs(drift / 1e3)} ms the phone's clock may have drifted in the " +
                (if (mins < 1) "${(ageMs / 1000).coerceAtLeast(0)} s" else "$mins min") + " since. " + nextRound(ntp, ageMs),
            style = Tokens.Text.body.style(Ink.textSecondary),
        )
        Sawtooth(ntp, fit.growth, ageMs)
    }
}

@Composable
internal fun Sawtooth(ntp: NtpClient, growth: Double, ageMs: Long) {
    val accent = Ink.accent
    val muted = Ink.muted
    val nowWall = System.currentTimeMillis()
    val rounds = ntp.rounds.filter { nowWall - it[0] < 35 * 60_000.0 }
    val every = NtpSettings.intervalMin
    val nextIn = if (ntp.samples < 4) 45_000.0 else if (every > 0) max(0.0, every * 60_000.0 - ageMs) else Double.NaN
    Canvas(Modifier.fillMaxWidth().height(96.dp)) {
        val left = 0f; val right = size.width; val top = 14.dp.toPx(); val bottom = size.height - 18.dp.toPx()
        val span = 30 * 60_000.0
        val ahead = if (nextIn.isNaN()) 4 * 60_000.0 else min(max(nextIn, 2 * 60_000.0), 10 * 60_000.0)
        val nowX = (right - 44.dp.toPx())
        fun x(msAgo: Double) = (nowX - (msAgo / span) * (nowX - left - 20.dp.toPx())).toFloat()
        val aheadX = { ms: Double -> (nowX + (ms / ahead) * (right - nowX - 8.dp.toPx())).toFloat() }
        if (rounds.isEmpty()) return@Canvas
        val tops = rounds.mapIndexed { i, r ->
            val until = if (i + 1 < rounds.size) rounds[i + 1][0] else nowWall.toDouble()
            r[3] + growth * (until - r[0])
        }
        val hi = max(tops.max(), rounds.maxOf { it[3] }) * 1.1
        fun y(ms: Double) = (bottom - (ms / hi) * (bottom - top)).toFloat()
        val stroke = 2.dp.toPx()
        rounds.forEachIndexed { i, r ->
            val a = nowWall - r[0]
            val endAgo = if (i + 1 < rounds.size) nowWall - rounds[i + 1][0] else 0.0
            val x0 = max(x(a), left + 20.dp.toPx())
            drawLine(accent, Offset(x0, y(r[3] + growth * max(0.0, a - span))), Offset(x(endAgo), y(tops[i])), stroke)
            if (i + 1 < rounds.size) drawLine(accent, Offset(x(endAgo), y(tops[i])), Offset(x(endAgo), y(rounds[i + 1][3])), stroke)
            if (a <= span) drawCircle(accent, 3.5.dp.toPx(), Offset(x(a), y(r[3])))
        }
        drawLine(muted, Offset(nowX, top - 8.dp.toPx()), Offset(nowX, bottom), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
        if (!nextIn.isNaN()) {
            val nx = aheadX(nextIn)
            val last = rounds.last()[3]
            val atNext = tops.last() + growth * nextIn
            drawLine(accent.copy(alpha = 0.5f), Offset(nowX, y(tops.last())), Offset(nx, y(atNext)), stroke)
            drawCircle(accent, 3.5.dp.toPx(), Offset(nx, y(last)), style = Stroke(1.5.dp.toPx()))
        }
        val p = Paint().apply { color = muted.toArgb(); textSize = 10.sp.toPx(); typeface = Typeface.MONOSPACE; isAntiAlias = true }
        nativeText("−30 min", left + 20.dp.toPx(), size.height - 2.dp.toPx(), p)
        nativeText("now", nowX - 10.dp.toPx(), size.height - 2.dp.toPx(), p)
        if (!nextIn.isNaN()) nativeText("next", right - 30.dp.toPx(), size.height - 2.dp.toPx(), p)
        nativeText("±", right - 12.dp.toPx(), top, p)
    }
}

private fun DrawScope.nativeText(s: String, x: Float, y: Float, p: Paint) = drawContext.canvas.nativeCanvas.drawText(s, x, y, p)

/**
 * The round chart: CLOCK · bars · ROUND TRIP, one 22 dp row per answer, narrowest first, the overlap as a lit band and the
 * average as a dashed bracket. The lesson plays on open and on Show me again: bars grow from their readings, 35 ms apart and
 * 350 ms each, then the band closes from the average's width to the overlap by 0.9 s. A new round just moves the band.
 */
@Composable
private fun RoundChart(v: SheetView, still: Boolean, replay: Int, picked: Int, interactive: Boolean, onPick: (Int) -> Unit) {
    val lesson = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(replay, still) {
        if (still) lesson.snapTo(1f) else { lesson.snapTo(0f); lesson.animateTo(1f, tween(LESSON_MS.toInt(), easing = LinearEasing)) }
    }
    val spec = if (still) snap<Float>() else tween(300)
    val bandL by animateFloatAsState(v.band.left, spec, label = "bandL")
    val bandW by animateFloatAsState(v.band.width, spec, label = "bandW")
    val accent = Ink.accent; val warn = Ink.warn; val muted = Ink.muted; val text = Ink.text; val faint = Ink.faint
    val n = v.rows.size
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            BasicText("CLOCK", Modifier.weight(1f), Tokens.Text.cardLabel.style(Ink.muted))
            BasicText("ROUND TRIP", style = Tokens.Text.cardLabel.style(Ink.muted))
        }
        Box(
            Modifier.fillMaxWidth().height(TOP + ROW * n + FOOT).then(
                if (interactive) Modifier.pointerInput(n) {
                    fun at(y: Float) = ((y - TOP.toPx()) / ROW.toPx()).toInt().coerceIn(0, n - 1)
                    detectTapGestures { onPick(at(it.y)) }
                }.pointerInput(n) {
                    fun at(y: Float) = ((y - TOP.toPx()) / ROW.toPx()).toInt().coerceIn(0, n - 1)
                    detectDragGestures(onDragStart = { onPick(at(it.y)) }) { c, _ -> onPick(at(c.position.y)) }
                } else Modifier,
            ),
        ) {
            if (picked in 0 until n) Box(Modifier.offset(y = TOP + ROW * picked).fillMaxWidth().height(ROW).background(Color.White.copy(alpha = 0.06f)))
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.width(168.dp)) {
                    Spacer(Modifier.height(TOP))
                    for (r in v.rows) Box(Modifier.height(ROW).fillMaxWidth(), Alignment.CenterStart) {
                        BasicText(r.label, style = Tokens.Text.small.style(if (r.agree) Ink.text else Ink.muted).copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Canvas(Modifier.weight(1f).fillMaxSize()) {
                    val t = lesson.value * LESSON_MS
                    val w = size.width
                    val top = TOP.toPx(); val rowH = ROW.toPx(); val rowsBottom = top + rowH * n
                    fun ease(x: Float) = FastOutSlowInEasing.transform(x.coerceIn(0f, 1f))
                    // The band: from the average's width to the overlap.
                    val k = ease((t - 550f) / 350f)
                    val bl = v.mean.left + (bandL - v.mean.left) * k
                    val bw = v.mean.width + (bandW - v.mean.width) * k
                    val bandColour = if (v.cut) accent else muted
                    drawRect(bandColour.copy(alpha = 0.16f), Offset(bl * w, top - 4.dp.toPx()), Size(max(bw * w, 1.5f), rowsBottom - top + 4.dp.toPx()))
                    if (v.cut) {
                        drawLine(accent.copy(alpha = 0.7f), Offset(bl * w, top - 4.dp.toPx()), Offset(bl * w, rowsBottom), 1.dp.toPx())
                        drawLine(accent.copy(alpha = 0.7f), Offset((bl + bw) * w, top - 4.dp.toPx()), Offset((bl + bw) * w, rowsBottom), 1.dp.toPx())
                        val p = Paint().apply { color = accent.toArgb(); textSize = 10.sp.toPx(); typeface = Typeface.MONOSPACE; isFakeBoldText = true; textAlign = Paint.Align.CENTER; isAntiAlias = true; letterSpacing = 0.12f }
                        nativeText("OVERLAP", (w * 0.5f).coerceIn(28.dp.toPx(), w - 28.dp.toPx()), top - 7.dp.toPx(), p)
                    }
                    drawLine(bandColour.copy(alpha = 0.6f), Offset(w / 2, top - 4.dp.toPx()), Offset(w / 2, rowsBottom), 1.dp.toPx())
                    // The bars.
                    val barH = 6.dp.toPx()
                    v.rows.forEachIndexed { i, r ->
                        val cy = top + rowH * i + rowH / 2
                        val g = ease((t - i * 35f) / 350f)
                        val dot = r.dot * w
                        val l0 = dot - (dot - r.left * w) * g
                        val l1 = dot + (r.left * w + r.width * w - dot) * g
                        when {
                            r.outside.isNotEmpty() -> {
                                val p = Paint().apply { color = muted.toArgb(); textSize = 10.5.sp.toPx(); typeface = Typeface.MONOSPACE; isAntiAlias = true; textAlign = if (r.offRight) Paint.Align.RIGHT else Paint.Align.LEFT }
                                nativeText(r.outside, if (r.offRight) w else 0f, cy + 4.dp.toPx(), p)
                            }
                            !r.agree -> drawLine(muted.copy(alpha = 0.6f), Offset(l0, cy), Offset(max(l1, l0 + 1f), cy), barH, StrokeCap.Butt, PathEffect.dashPathEffect(floatArrayOf(6f, 4f)))
                            r.gps -> drawLine(accent, Offset(l0, cy), Offset(max(l1, l0 + 2f), cy), barH, StrokeCap.Round)
                            else -> drawLine(muted.copy(alpha = 0.85f), Offset(l0, cy), Offset(max(l1, l0 + 1f), cy), barH, StrokeCap.Round)
                        }
                        if (r.outside.isEmpty()) {
                            if (r.gps) drawCircle(if (r.agree) accent else warn, 4.dp.toPx(), Offset(dot, cy))
                            else drawLine(if (r.agree) text else muted, Offset(dot, cy - 6.dp.toPx()), Offset(dot, cy + 6.dp.toPx()), 2.dp.toPx())
                        }
                    }
                    // The average's bracket, then the axis.
                    val by = rowsBottom + 8.dp.toPx()
                    val ml = v.mean.left * w; val mr = (v.mean.left + v.mean.width) * w
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 3f))
                    drawLine(faint, Offset(ml, by), Offset(mr, by), 1.dp.toPx(), pathEffect = dash)
                    drawLine(faint, Offset(ml, by - 4.dp.toPx()), Offset(ml, by), 1.dp.toPx())
                    drawLine(faint, Offset(mr, by - 4.dp.toPx()), Offset(mr, by), 1.dp.toPx())
                    val small = Paint().apply { color = muted.toArgb(); textSize = 9.5.sp.toPx(); typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER; isAntiAlias = true; letterSpacing = 0.1f }
                    nativeText("AVERAGE", ((ml + mr) / 2).coerceIn(24.dp.toPx(), w - 24.dp.toPx()), by + 11.dp.toPx(), small)
                    val tick = Paint().apply { color = muted.toArgb(); textSize = 10.sp.toPx(); typeface = Typeface.MONOSPACE; textAlign = Paint.Align.CENTER; isAntiAlias = true }
                    for ((at, label) in v.ticks) {
                        tick.textAlign = when { at <= 0f -> Paint.Align.LEFT; at >= 1f -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
                        nativeText(label, at * w, by + 26.dp.toPx(), tick)
                    }
                    small.letterSpacing = 0f
                    nativeText("ms from the time Brocast uses", w / 2, by + 39.dp.toPx(), small)
                }
                Column(Modifier.width(54.dp), horizontalAlignment = Alignment.End) {
                    Spacer(Modifier.height(TOP))
                    for (r in v.rows) Box(Modifier.height(ROW), Alignment.CenterEnd) {
                        BasicText(r.rtt, style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 11.sp), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The plain explanation, in the round's own numbers (user, 29 Nov: "explain to users, plainly, how the clock is set"). */
internal fun roundPlainly(info: NtpRoundInfo): String {
    val missed = info.of - info.agreeing
    val odd = info.agreeing - info.used
    val pm = "±" + fmtSecMs(info.boundNs / 1e9) + " ms"
    return when (info.method) {
        "intersection" ->
            "Your phone asked ${info.asked} time servers what time it is. Each answer is a range, not a point, because nobody can tell how its trip there and back split. " +
                "${info.agreeing} of ${info.of} ranges overlap; " + (if (missed > 0) "${if (missed == 1) "the one" else "the $missed"} that missed ${if (missed == 1) "is" else "are"} left out (grey, labelled \"outside the overlap\"). " else "none missed. ") +
                "Of those that overlap, Brocast sets aside readings outside the middle half" + (if (odd > 0) " ($odd this round, grey, labelled \"outlier\")" else "") +
                " and averages the other ${info.used}, so the time it uses is good to $pm."
        "single" ->
            "Your phone asked ${info.asked} time servers, but only ${info.of} answered, too few to compare. Brocast takes the narrowest answer for now ($pm) and asks again soon."
        else ->
            "Your phone asked ${info.asked} time servers what time it is. Each answer is a range, because nobody can tell how its trip there and back split. " +
                "This round too few ranges agreed on one overlap, so Brocast dropped the answers outside the middle half and averaged the other ${info.used}: $pm. " +
                "The next round tries the overlap again."
    }
}

/** How a round is worked out, in five steps. */
internal fun roundSteps(asked: Int) = listOf(
        "Ask" to "Every round Brocast asks all $asked servers for the time. Each is set straight from an atomic clock or satellites. It keeps each server's quickest answer of its last 4.",
        "Each answer is a range" to "An answer takes time to travel there and back, and nobody can tell how that time splits between the two ways. So each answer only says the true time is somewhere in a range: the longer the trip, the wider the range.",
        "Keep the overlap" to "The true time is inside every honest range, so it must be where they all overlap. Brocast uses the middle of the answers that hold that overlap. A far server's wide range can only make the overlap narrower, never wider.",
        "Drop the odd ones (IQR)" to "Among the answers that hold the overlap, Brocast lines the readings up and sets aside any outside the middle half (Q1 to Q3). Those rows turn grey and say outlier.",
        "Average the rest" to "What is left is averaged into the one time Brocast uses. An answer whose range misses the overlap is left out earlier (grey, outside the overlap). Most answers must agree, or Brocast falls back to the average for that round.",
    )

@Composable
private fun Steps(asked: Int) {
    val steps = roundSteps(asked)
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.border))
    steps.forEachIndexed { i, (title, body) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(26.dp).border(1.5.dp, Ink.accent, CircleShape), Alignment.Center) {
                BasicText("${i + 1}", style = Tokens.Text.valueSmall.style(Ink.accent))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(title, style = Tokens.Text.bodyStrong.style())
                BasicText(body, style = Tokens.Text.body.style(Ink.textSecondary))
            }
        }
    }
}

/** The arithmetic behind the picture, as NtpClient and NtpRound.kt do it today. */
internal fun roundSums(info: NtpRoundInfo) = listOf(
        "Interval: each reply gives offset θ = ((t2 − t1) + (t3 − t4)) / 2 and a bound λ = round trip / 2 + root delay / 2 + root dispersion, so the true offset lies in [θ − λ, θ + λ].",
        "Clock filter: for each server, the reply with the lowest round trip of its last 4, no older than 20 min. Only stratum 1 replies count.",
        "Intersection (Marzullo, RFC 5905 §11.2.1): each interval is widened by 50 ppm × its time from the round's mean. The region where the most intervals overlap wins if at least 4 agree and they are a majority. Servers whose intervals miss it are falsetickers and are left out.",
        "Interquartile filter: among the answers that touch the overlap, readings outside [Q1, Q3] are dropped. The round's offset is the mean of the rest; its bound is that mean's distance to the overlap's far edge (at least 1 ms).",
        "Fallback: with no majority, the same filter and mean run on every answer, and the bound is the mean of their bounds. The AVERAGE bracket is that fallback for the same answers, which is why it is wider.",
        "Fitter: the sample joins a line fit through the last 2 hours of rounds, which gives the offset and the phone clock's drift. Between rounds the bound grows with the time since the last round.",
        "This round: ${info.asked} asked, ${info.answered} answered, ${info.agreeing} of ${info.of} overlap, ${info.used} averaged, method ${info.method}, ±${fmtSecMs(info.boundNs / 1e9)} ms, ${info.fitPoints} rounds in the fit.",
    )

/** Tap to expand: the arithmetic behind the picture, as NtpClient and NtpRound.kt do it today. */
@Composable
private fun TechnicalDetail(info: NtpRoundInfo) {
    var open by remember { mutableStateOf(false) }
    BasicText(
        if (open) "Technical detail ⌃" else "Technical detail ›",
        Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { open = !open }.padding(vertical = 12.dp),
        Tokens.Text.body.style(Ink.accent),
    )
    if (!open) return
    for (s in roundSums(info)) BasicText(s, style = Tokens.Text.small.style(Ink.textSecondary))
}

/** Where the rule comes from and how often a round is asked. */
internal fun roundFoot(): String {
    val every = NtpSettings.intervalMin
    val then = if (every == NtpSettings.ONLY_WHEN_NEEDED) "then only when needed: when satellites aren't in charge and the ± passes 5 ms, or the phone's clock jumps"
               else "then every $every min"
    return "This is how NTP itself picks its servers (Marzullo's algorithm). After the app starts, the first 4 rounds come 45 s apart; $then (Settings › Time › Internet time). " +
            "The clock follows a line fitted through the rounds, so the ± on Now playing grows a little between rounds, by how far this phone's clock may have drifted."
}

@Composable
private fun Foot() = BasicText(roundFoot(), style = Tokens.Text.small.style(Ink.muted))

/**
 * Time signals' NTP servers section (hand-off 75): the same picture inline, the 5 narrowest answers plus any left out, with no
 * caption or lesson. Tapping anywhere opens the sheet.
 */
@Composable
fun ClockInline(state: BenchState, boot: Long) {
    val l = roundSeen(state, boot, maxRows = 5)
    Card(Modifier.clickable(role = Role.Button) { ClockSheet.open = true }) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            BasicText("NTP SERVERS", style = Tokens.Text.cardLabel.style())
            BasicText("How it works ›", style = Tokens.Text.small.style(Ink.accent))
        }
        val info = l.info
        val ntp = l.ntp
        if (info == null || ntp == null) {
            BasicText("±…  asking", style = Tokens.Text.valueSmall.style(Ink.muted))
            return@Card
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText("±" + fmtSecMs(info.boundNs / 1e9) + " ms", style = Tokens.Text.value.style(if (info.method == "intersection") Ink.accent else Ink.text).copy(fontSize = 20.sp))
            Spacer(Modifier.width(10.dp))
            val what = if (info.method == "intersection") "${info.agreeing} of ${info.of} overlap" else "average of ${info.used}"
            BasicText("$what · ${roundAge(l.ageMs)} · ${nextShort(ntp, l.ageMs)}", style = Tokens.Text.small.style(Ink.textSecondary))
        }
        val v = l.view
        if (v != null) RoundChart(v, still = true, replay = 0, picked = -1, interactive = false) { }
        else BasicText("${ntp.host} · S${ntp.stratum} · ${ntp.refId} · round trip ${fmtSecMs(ntp.rttMs / 1e3)} ms", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

/** Settings › Time › Internet time: the link under the round interval. */
@Composable
fun ClockSheetLink() {
    BasicText("How the clock is set ›", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { ClockSheet.open = true }.padding(vertical = 12.dp), Tokens.Text.body.style(Ink.accent))
}

