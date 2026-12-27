package org.beachsync.proto.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*

/*
 * Flowtime adjudication, "Who sets the time" (hand-off 96, BL-214): the first tile on Time signals while Test features are on. Each source is a line as
 * long as it could be wrong, and the shortest sets the time. It reads what FlowTime publishes; the look ahead works on a copy. The rules are in
 * Adjudication.kt.
 */

/** What every source is doing now. UI thread; reads only. */
internal fun benchNow(state: BenchState, satellitesOn: Boolean): Bench {
    val now = Session.nowBoot(); val mesh = PearsEngine.view
    fun w(s: Source, f: ClockFit?) = Witness(f, FlowTime.live(s, now), FlowTime.lastInputBoot(s))
    return Bench(
        now, FlowTime.policy, FlowTime.chosen, FlowTime.shown(now), w(Source.GPS, FlowTime.gps), w(Source.NTP, FlowTime.ntp), w(Source.PEER, FlowTime.peer),
        FlowTime.gpsVetoed, FlowTime.challenger, FlowTime.challengerSince, satellitesOn, FlowTime.netUp, mesh != null,
        FlowTime.peerNym?.let(::nymCase), mesh?.peers?.filter { !it.station && it.path == "lan" }.orEmpty().map { it.nym?.let(::nymCase) ?: "a phone nearby" },
        NtpClient.board?.takeIf { it.method != "none" }?.used,
    )
}

@Composable
internal fun AdjudicationTile(state: BenchState, title: String = "Flowtime adjudication") {
    val ctx = LocalContext.current
    val still = remember { reducedMotion(ctx) } || ScreenPrefs.noFlashing
    val sats by rememberUpdatedState(state.satellitesOn(ctx))
    var live by remember { mutableStateOf(benchNow(state, sats)) }
    // Once a second; five times while one source is taking over from another.
    LaunchedEffect(Unit) { while (true) { live = benchNow(state, sats); delay(if (live.challenger != null) 200 else 1000) } }
    // Looking ahead: the moment it began, so the picture holds still under the finger, which sources are silenced, and where the knob is.
    var held by remember { mutableStateOf<Bench?>(null) }
    var quiet by remember { mutableStateOf(emptySet<Source>()) }
    var knob by remember { mutableFloatStateOf(0f) }
    fun back() { held = null; quiet = emptySet(); knob = 0f }
    fun ahead(q: Set<Source>, k: Float) { if (q.isEmpty() && aheadAt(k) == 0L) back() else { if (held == null) held = live; quiet = q; knob = k } }
    val b = held ?: live
    val c = court(b, quiet, aheadAt(knob))
    Card(Modifier.onGloballyPositioned { if (held != null && it.boundsInWindow().isEmpty) back() }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            BasicText(if (c.whatIf) "What if" else title, style = Tokens.Text.body.style(if (c.whatIf) Ink.text else Ink.muted).copy(fontSize = 14.5.sp))
            if (c.whatIf) Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { back() }.padding(start = 16.dp), Alignment.CenterEnd) {
                BasicText("Back to now", style = Tokens.Text.bodyStrong.style(Ink.accent).copy(fontSize = 14.5.sp))
            }
        }
        Crossfade(c.title, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, if (still) snap() else tween(200), label = "leader") { t ->
            val sp = if (t.length > 15) 40f * 15 / t.length else 40f   // the longest derived nyms, still on one line
            BasicText(t, Modifier.fillMaxWidth(), Tokens.Text.screenTitle.style().copy(fontSize = sp.sp, lineHeight = 46.sp, letterSpacing = (-0.045).em), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        BasicText(c.under, style = Tokens.Text.body.style(Ink.textSecondary).copy(fontSize = 14.5.sp))
        Column(Modifier.fillMaxWidth().padding(top = 12.dp).drawBehind { drawLine(Ink.faint, Offset(center.x, -6.dp.toPx()), Offset(center.x, size.height), 1.dp.toPx()) }) {
            for (r in c.rows) key(r.source) {
                val can = c.ahead && if (r.source == Source.PEER) b.nearby.isNotEmpty() else b.of(r.source).let { it.live && it.fit != null } && b.asked(r.source)
                SourceLine(r, c, still, if (can) ({ ahead(if (r.source in quiet) quiet - r.source else quiet + r.source, knob) }) else null, r.source in quiet)
            }
        }
        // Three lines are kept, so nothing below moves while the sentence changes under a finger.
        if (c.why.isNotEmpty()) BasicText(c.why, Modifier.padding(top = 4.dp), Tokens.Text.body.style(Ink.textSecondary).copy(fontSize = 14.sp, lineHeight = 21.sp), minLines = if (c.ahead) 3 else 1)
        if (c.ahead) {
            AheadKnob(knob) { ahead(quiet, it) }
            BasicText(if (c.whatIf) "Nothing has changed on your phone." else "Tap a source to silence it. Drag to look ahead.", style = Tokens.Text.small.style(Ink.muted).copy(fontSize = 12.5.sp))
        }
        Spacer(Modifier.height(2.dp))
    }
}

/** One source: its dot, name, state and ±, and under them the line that is as long as it could be wrong. [tap]: silences it in the look ahead, or null. */
@Composable
private fun SourceLine(r: CourtRow, c: Court, still: Boolean, tap: (() -> Unit)?, silenced: Boolean) {
    val talk = courtTalk(r, c) + if (tap == null) "" else if (silenced) " Tap to hear from it again." else " Tap to see what happens without it."
    val ease = if (still) snap<Float>() else tween(250)
    val ground = if (LocalBare.current) Ink.bg else Ink.surface
    val long by animateFloatAsState(((r.errNs ?: 0.0) / c.scaleNs).toFloat(), ease, label = "long")
    val off by animateFloatAsState((r.offNs / c.scaleNs).toFloat(), ease, label = "off")
    val fill by animateFloatAsState(r.fill, if (still) snap() else tween(if (r.fill > 0f) 200 else 300, easing = LinearEasing), label = "fill")
    Column(Modifier.fillMaxWidth().heightIn(min = 62.dp).then(if (tap != null) Modifier.clickable(role = Role.Button, onClick = tap) else Modifier).clearAndSetSemantics { contentDescription = talk }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 26.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                val tint = if (r.lead) Ink.accent else Ink.textSecondary
                Canvas(Modifier.size(11.dp)) { if (r.answering) drawCircle(tint) else drawCircle(tint, size.minDimension / 2 - 0.75.dp.toPx(), style = Stroke(1.5.dp.toPx())) }
                // The words cover the thin middle line, so it never runs through them.
                val name = when (r.source) { Source.GPS -> "Satellites"; Source.NTP -> "Internet"; Source.PEER -> "Nearby" }
                BasicText(name, Modifier.padding(start = 4.dp).background(ground).padding(start = 5.dp, end = 9.dp), Tokens.Text.body.style(if (r.lead) Ink.text else Ink.textSecondary).copy(fontSize = 17.sp), maxLines = 1)
                BasicText(r.state, Modifier.weight(1f, fill = false).background(ground).padding(end = 5.dp), Tokens.Text.body.style(Ink.muted).copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            r.errNs?.let { BasicText(pmWords(it), style = Tokens.Text.valueSmall.style(if (r.amber) Ink.warn else if (r.lead) Ink.text else Ink.muted).copy(fontSize = 14.5.sp), maxLines = 1) }
        }
        if (r.errNs != null) {
            val tint = if (r.lead) Ink.accent else if (r.offNs != 0.0) Ink.warn else Ink.textSecondary
            Canvas(Modifier.fillMaxWidth().padding(top = 3.dp).height(14.dp)) { drawSource(long, off, tint, r.lead, fill, r.ticks) }
        }
    }
}

private fun DrawScope.drawSource(long: Float, off: Float, tint: Color, lead: Boolean, fill: Float, ticks: Boolean) {
    val w = maxOf(6.dp.toPx(), size.width * long); val mid = center.x + size.width / 2 * off
    fun bar(from: Float, len: Float, thick: Float, c: Color) = drawRoundRect(c, Offset(from, center.y - thick / 2), Size(len, thick), CornerRadius(thick / 2))
    bar(mid - w / 2, w, (if (lead) 4 else 2).dp.toPx(), tint)
    if (fill > 0f && !lead) bar(mid - w / 2, w * fill, 4.dp.toPx(), Ink.accent)
    // Another source's line has to fit between these to take over.
    if (ticks && w > 16.dp.toPx()) for (side in intArrayOf(-1, 1)) (mid + side * 0.4f * w).let { x -> drawLine(Ink.text, Offset(x, center.y - 6.dp.toPx()), Offset(x, center.y + 6.dp.toPx()), 1.dp.toPx()) }
}

private val MARKS = listOf("now" to 0f, "10 min" to knobAt(600_000_000_000L), "1 h" to knobAt(3_600_000_000_000L), "6 h" to 1f)

/** From now to 6 h. Sideways is the knob's; up or down scrolls the page. */
@Composable
internal fun AheadKnob(at: Float, move: (Float) -> Unit) {
    val go by rememberUpdatedState(move)
    val t = aheadAt(at)
    Column {
        Canvas(
            Modifier.fillMaxWidth().height(Tokens.Space.touchTarget.dp)
                .semantics {
                    contentDescription = "Look ahead"; stateDescription = aheadTalk(t)
                    progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..1f)
                    setProgress { go(it.coerceIn(0f, 1f)); true }
                }
                .pointerInput(Unit) {
                    fun put(x: Float) = go((x / size.width).coerceIn(0f, 1f).let { if (it < 0.03f) 0f else it })   // near the left end is now
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val slid = awaitHorizontalTouchSlopOrCancellation(down.id) { ch, _ -> ch.consume() }
                        if (slid == null) {
                            val up = currentEvent.changes.firstOrNull { it.id == down.id }
                            if (up != null && !up.pressed && !up.isConsumed) put(up.position.x)
                            return@awaitEachGesture
                        }
                        put(slid.position.x)
                        drag(slid.id) { it.consume(); put(it.position.x) }
                    }
                },
        ) {
            val x = size.width * at; val y = center.y
            drawLine(Ink.faint, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            if (x > 0) drawLine(Ink.textSecondary, Offset(0f, y), Offset(x, y), 1.5.dp.toPx())
            drawCircle(Ink.text, 11.dp.toPx(), Offset(x, y))
        }
        Box(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            for ((words, f) in MARKS) BasicText(words, Modifier.layout { m, cons ->
                val p = m.measure(cons.copy(minWidth = 0))
                // Centred under its place on the line, and flush with the ends.
                layout(cons.maxWidth, p.height) { p.place((cons.maxWidth * f - p.width / 2f).toInt().coerceIn(0, (cons.maxWidth - p.width).coerceAtLeast(0)), 0) }
            }, Tokens.Text.small.style(Ink.muted).copy(fontSize = 12.sp), maxLines = 1)
        }
    }
}
