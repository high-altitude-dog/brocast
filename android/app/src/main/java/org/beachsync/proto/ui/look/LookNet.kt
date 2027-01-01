package org.beachsync.proto.ui.look

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import kotlin.math.max
import kotlin.math.roundToInt

/* Internet time in the new look (hand-off 101 §2): the last round as one picture, its figures under it. Places, Choose and Add are hand-off 93's own. No change to how a round is asked or judged. */

private val EVERY = listOf("1 min", "5 min", "10 min", "30 min", "When needed")

@Composable
internal fun LookInternetTime(state: BenchState, back: () -> Unit) {
    Named(NameTag.NET_V3)
    BackHandler(onBack = back)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var board by remember { mutableStateOf(NtpClient.board) }
    LaunchedEffect(Unit) { while (true) { board = NtpClient.board; delay(1000) } }
    LookPage("Internet time", back) {
        LookWords(listOf("Now", "Places", "Choose", "Add"), tab) { tab = it }
        Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(if (tab == 0) 0.dp else 10.dp)) {
            when (tab) {
                0 -> Round(state, board) { tab = 1 }
                1 -> { Box(Modifier.outset(6.dp)) { CompositionLocalProvider(LocalBare provides true) { InternetTimeTile(state, null) } }; PlacesPart(board) }
                2 -> ChoosePlaces()
                else -> AddPlace()
            }
        }
    }
}

@Composable
private fun ColumnScope.Round(state: BenchState, board: RoundBoard?, places: () -> Unit) {
    val ctx = LocalContext.current; val boot = rememberTick(1000L).value; val l = roundSeen(state, boot); val info = l.info; val ntp = l.ntp
    var every by remember { mutableIntStateOf(NtpSettings.intervalMin) }; var choosing by remember { mutableStateOf(false) }
    // Asked by hand: waits for the next round, a minute at most.
    var askedAt by remember { mutableLongStateOf(0L) }; var before by remember { mutableIntStateOf(-1) }
    val now = SystemClock.elapsedRealtime(); val pool = remember(info?.seq) { NtpServers.pool().size }
    val waiting = askedAt > 0 && now - askedAt < 60_000 && board?.seq == before
    val grow = remember { Animatable(1f) }; val still = calm()
    LaunchedEffect(board?.seq) { if (askedAt > 0 && board?.seq != before) { askedAt = 0L; if (!still) { grow.snapTo(0f); grow.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) } } }
    val err = FlowTime.ntp?.errAt(boot)?.takeIf { it.isFinite() }
    if (info == null || ntp == null || err == null) {
        BasicText(if (FlowTime.netUp) "Asking" else "No internet", style = large(L.head))
        LookText(if (FlowTime.netUp) "Brocast has asked $pool servers what time it is. The first answers are on their way." else "Brocast asks again as soon as there is a connection. Satellites and this phone’s own clock need none.", Modifier.padding(top = 4.dp, bottom = 10.dp))
    } else {
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            FitTitle(pmWords(err), L.figure.size, weight = 400)
            LookText(when (info.method) {
                "intersection" -> "Brocast asked ${info.asked} servers. Each answer is a range, and the true time is where they overlap."
                "single" -> "Brocast asked ${info.asked} servers and only ${info.of} answered, too few to compare. It takes the narrowest answer and asks again soon."
                else -> "Brocast asked ${info.asked} servers. Too few answers agreed on one overlap this time, so it uses the middle ones."
            }, tint = Ink.text)
        }
        if (board?.method == "none") LookText(if (FlowTime.netUp) "The last round had no answer: this network may be blocking time servers." else "No internet now, so this phone’s clock carries on by itself.", Modifier.padding(top = 6.dp), Ink.warn)
        l.view?.let { v ->
            // This phone's satellites first, then the answers that agree, narrowest first, then those left out.
            val rows = remember(v) { v.rows.sortedBy { if (it.gps) 0 else if (it.agree) 1 else 2 } }
            var at by remember(info.seq) { mutableStateOf<String?>(null) }; val i = rows.indexOfFirst { it.label == at }
            Funnel(v, rows, i, { grow.value }) { at = rows[it].label }
            LookText(rows.getOrNull(i)?.says ?: ((if (v.cut) "Where ${info.agreeing} of ${info.of} answers overlap." else "${info.used} of ${info.of} answers used.") + " Tap a line to see whose it is."), Modifier.heightIn(min = 44.dp), if (i >= 0) Ink.text else Ink.muted)
            if (v.gpsDisagrees) LookText("Satellites and internet time disagree, so Brocast uses internet time.", Modifier.padding(top = 4.dp), Ink.warn)
        }
        Gap(6.dp)
        LookRow("Answered", if (info.of < info.answered) "The quickest from each place counts, ${info.of} in all" else null, figure = "${info.answered} of ${info.asked}")
        val odd = info.agreeing - info.used; val missed = info.of - info.agreeing
        LookRow("Averaged", if (info.method == "intersection") listOfNotNull(if (odd > 0) "$odd ${if (odd == 1) "outlier" else "outliers"} set aside" else null, if (missed > 0) "$missed missed the overlap" else null).joinToString(", ").ifEmpty { "All of them agree" } else "Of ${info.of} answers", figure = "${info.used}")
        LookRow("Last round", nextRound(ntp, l.ageMs).removeSuffix(".").replace("Next round", "The next"), figure = roundAge(l.ageMs))
    }
    LookRow("Ask every", if (choosing) null else if (every == NtpSettings.ONLY_WHEN_NEEDED) "When satellites aren’t in charge and the ± passes 5 ms, or the phone’s clock jumps" else "A round is about ${(pool * 152 + 1023) / 1024} KB", word = if (choosing) null else EVERY.getOrElse(NtpSettings.CHOICES_MIN.indexOf(every)) { "$every min" }.lowercase()) { choosing = !choosing }
    if (choosing) LookWords(EVERY, NtpSettings.CHOICES_MIN.indexOf(every)) { every = NtpSettings.CHOICES_MIN[it]; NtpSettings.setInterval(ctx, every); choosing = false }
    Gap(8.dp)
    val rested = now - (board?.bootMs ?: 0L) > 10_000; val can = ntp != null && !waiting && ntp.live == null && rested
    LookButton(if (waiting || ntp?.live != null) "Asking $pool servers" else "Ask now", Btn.LINE, enabled = can) { askedAt = SystemClock.elapsedRealtime(); before = board?.seq ?: -1; ntp?.roundNow() }
    Gap(8.dp)
    if (info != null) {
        var how by remember { mutableStateOf(false) }; var detail by remember { mutableStateOf(false) }
        LookFold("How the clock is set", "In five steps, with this round’s figures", how, { how = it }) {
            LookText(roundPlainly(info), tint = Ink.text)
            roundSteps(info.asked).forEachIndexed { i, (name, what) ->
                Row(Modifier.fillMaxWidth().padding(top = 14.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(14.dp)) { BasicText("${i + 1}", Modifier.width(14.dp), nameStyle.copy(color = Ink.accent)); Column(Modifier.weight(1f)) { BasicText(name, style = nameStyle); LookText(what) } }
            }
            Gap(10.dp)
        }
        LookFold("Technical detail", open = detail, set = { detail = it }) {
            val fit = FlowTime.ntp; val round = info.boundNs
            LookRow("This round", if (info.method == "intersection") "To the far edge of the overlap" else null, figure = "±" + fmtSecMs(round / 1e9) + " ms")
            if (fit != null && ntp != null) {
                LookRow("Added since", "How far this phone’s clock may have drifted", figure = "+" + fmtSecMs(fit.growth * l.ageMs / 1e3) + " ms")
                Box(Modifier.padding(vertical = 8.dp)) { Sawtooth(ntp, fit.growth, l.ageMs) }
            }
            for (s in roundSums(info)) LookText(s, Modifier.padding(vertical = 5.dp))
            LookText(roundFoot(), Modifier.padding(vertical = 5.dp), Ink.muted)
        }
    }
    LookRow("Every server", "Where each is, and what it answered", figure = board?.hosts?.size?.takeIf { it > 0 }?.toString(), onClick = places)
}

/** Every answer as the range it allows, and the stretch they share. A tap, or a slide after holding, picks one. The more there are, the closer they stand: the picture keeps its height. */
@Composable
private fun Funnel(v: SheetView, rows: List<SheetRow>, at: Int, grow: () -> Float, pick: (Int) -> Unit) {
    val n = rows.size; val step = (250f / n.coerceAtLeast(1)).coerceIn(2.6f, 15f); val tint = Color(LookTokens.Colors.sourceInternet); val tell by rememberUpdatedState(pick)
    val dots = remember { PathEffect.dashPathEffect(floatArrayOf(4f, 7f)) }; val ends = v.ticks.first().second to v.ticks.last().second
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Canvas(Modifier.fillMaxWidth().height((step * n).dp + 12.dp).semantics {
            contentDescription = "$n answers, each a range of time, and the stretch they share"
            if (n > 0) { stateDescription = rows.getOrNull(at)?.says ?: "none chosen"; progressBarRangeInfo = ProgressBarRangeInfo(at.coerceAtLeast(0).toFloat(), 0f..max(1, n - 1).toFloat(), max(0, n - 2)); setProgress { tell(it.roundToInt().coerceIn(0, n - 1)); true } }
        }.pointerInput(n) { detectTapGestures { if (n > 0) tell(((it.y / density - 6) / step).toInt().coerceIn(0, n - 1)) } }
            .pointerInput(n) { detectDragGesturesAfterLongPress(onDragStart = { if (n > 0) tell(((it.y / density - 6) / step).toInt().coerceIn(0, n - 1)) }) { c, _ -> c.consume(); if (n > 0) tell(((c.position.y / density - 6) / step).toInt().coerceIn(0, n - 1)) } }) {
            val w = size.width; val u = density; val thin = (if (step < 5f) 1.2f else 1.8f) * u; val dot = (step * 0.28f).coerceIn(1.1f, 3f) * u
            drawRect(tint.copy(alpha = 0.2f), Offset(v.band.left * w, 0f), Size(max(v.band.width * w, 2 * u), size.height))
            drawLine(Ink.muted, Offset(w / 2, 0f), Offset(w / 2, size.height), 1f * u)
            // Each opens from its own reading, a little after the one above it.
            val g = grow()
            rows.forEachIndexed { i, r ->
                val y = (6 + step * (i + 0.5f)) * u; val k = if (g >= 1f) 1f else ((g * 1.6f - 0.6f * i / n)).coerceIn(0f, 1f); val x = r.dot * w; val me = i == at
                if (r.outside.isNotEmpty()) { drawLine(Ink.muted, Offset(if (r.offRight) w - 7 * u else 0f, y), Offset(if (r.offRight) w else 7 * u, y), if (me) 3 * u else thin); return@forEachIndexed }
                val a = Offset(x - (x - r.left * w) * k, y); val b = Offset(x + (r.left * w + r.width * w - x) * k, y); val colour = if (me) Ink.text else if (r.gps) Ink.accent else if (r.agree) tint else Ink.muted
                drawLine(colour, a, b, if (me || r.gps) 3 * u else thin, StrokeCap.Round, if (!r.agree && !me) dots else null)
                drawCircle(if (r.agree) Ink.text else Ink.muted, if (me) dot + 1.5f * u else dot, Offset(x, y))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 8.dp)) { BasicText(ends.first + " ms", Modifier.weight(1f), whatStyle); BasicText(ends.second + " ms", style = whatStyle) }
    }
}
