package org.beachsync.proto.ui.look

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.roundToInt

/* The time pages in the new look (hand-off 101): Time signals, Realign and the Event log. They read what the timing code publishes and change nothing in how time is chosen. */

@Composable
internal fun LookTimeSignals(state: BenchState, actions: BenchActions, satellites: () -> Unit, back: () -> Unit) {
    if (NtpServersNav.open) { LookInternetTime(state) { NtpServersNav.open = false }; return }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Named(when (tab) { 0 -> NameTag.SIGNALS_NOW_V3; 1 -> NameTag.SIGNALS_COMPARE_V3; else -> NameTag.SIGNALS_CHECK_V3 })
    var fact by remember { mutableStateOf<Int?>(null) }
    LookPage("Time signals", back, over = { fact?.let { SourceSheet(it, state.session, rememberTick(1000L).value, satellites) { fact = null } } }) {
        LookWords(listOf("Now", "Compare", "Check"), tab) { tab = it }
        when (tab) { 0 -> TimeNow(state, actions, satellites, fact) { fact = it }; 1 -> Compare(); else -> Check(state) }
    }
}

/** How far off each source could be, as lines out from the middle; the shortest is in charge. Dragging sideways looks ahead (h96). */
@Composable
private fun TimeNow(state: BenchState, actions: BenchActions, satellites: () -> Unit, fact: Int?, pick: (Int) -> Unit) {
    val ctx = LocalContext.current; val sats by rememberUpdatedState(state.satellitesOn(ctx))
    var live by remember { mutableStateOf(benchNow(state, sats)) }
    LaunchedEffect(Unit) { while (true) { live = benchNow(state, sats); delay(if (live.challenger != null) 200 else 1000) } }
    var held by remember { mutableStateOf<Bench?>(null) }; var quiet by remember { mutableStateOf(emptySet<Source>()) }; var knob by remember { mutableFloatStateOf(0f) }
    fun now() { held = null; quiet = emptySet(); knob = 0f }
    fun ahead(q: Set<Source>, k: Float) { if (q.isEmpty() && aheadAt(k) == 0L) now() else { if (held == null) held = live; quiet = q; knob = k } }
    val b = held ?: live; val c = court(b, quiet, aheadAt(knob)); val lead = c.rows.firstOrNull { it.lead }
    var takes by remember { mutableStateOf(false) }; var detail by remember { mutableStateOf(false) }
    val boot = rememberTick(1000L).value; val src = rememberSources(state, boot)
    Column(Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        if (lead?.errNs != null) BasicText(pmWords(lead.errNs), Modifier.offset(x = (-3).dp), large(L.figure))
        LookText(if (lead == null) c.title + " " + c.under else c.title + " " + c.under.substringBefore(", to within").substringBefore(", ±") + ".", tint = Ink.text)
    }
    Sources(c, Modifier.padding(top = 14.dp).then(if (!c.ahead) Modifier else Modifier.pointerInput(Unit) { detectHorizontalDragGestures { ch, dx -> ch.consume(); ahead(quiet, (knob + dx / size.width).coerceIn(0f, 1f)) } }))
    if (c.whatIf) {
        LookText("${if (aheadAt(knob) > 0) "After ${spanWords(aheadAt(knob))}. " else ""}Nothing has changed on your phone.", tint = Ink.text)
        LookButton("Back to now", Btn.TEXT, small = true) { now() }
    } else LookText("How far off each source could be, in ms. The shortest line is in charge." + if (c.ahead) " Drag it to look ahead." else "", tint = Ink.muted)
    if (c.why.isNotEmpty()) LookText(c.why, Modifier.padding(top = 8.dp))
    Gap(8.dp)
    for (t in src.tiles) LookRow(
        t.kind.label, listOfNotNull(LookPlan.plain(t.detail).ifEmpty { null }, t.second?.let { LookPlan.plain(it) }).joinToString(", ").ifEmpty { when (t.kind) { SourceKind.HOLD -> "This phone’s own clock, since the last good time"; SourceKind.NEARBY -> "A Brocast phone close by could lend its time"; else -> null } },
        figure = t.errNs?.let { "±" + fmtDuration(it) }, word = if (t.errNs != null) null else when (t.word) { SourceWord.READY -> "ready"; else -> LookPlan.plain(t.word.name.lowercase().replace('_', ' ')) }, wordTint = Ink.muted,
        lead = { Canvas(Modifier.size(9.dp)) { if (t.word == SourceWord.IN_CHARGE) drawCircle(lookColour(t.kind)) else drawCircle(if (t.errNs != null) lookColour(t.kind) else Ink.muted, size.minDimension / 2 - 0.75.dp.toPx(), style = Stroke(1.5.dp.toPx())) } },
        onClick = when (t.kind) { SourceKind.SATELLITES -> satellites; SourceKind.INTERNET -> ({ NtpServersNav.open = true }); else -> null },
    )
    LookRow(RoundPlan.NAME, RoundPlan.WHAT, onClick = { org.beachsync.proto.ui.ClockSheet.open = true })
    LookSwitch("Use satellites", "Where you are stays on this phone", sats) { actions.setSatellites(it) }
    // The picture: satellites, the mast, this phone and its hourglass, under today's sun.
    Box(Modifier.padding(top = 14.dp)) { SourcesField(state.session, boot, fact, state) { it?.let(pick) } }
    LookText("Tap the satellites, the mast or the hourglass to see what each is. The clock that keeps everyone in time also keeps the bars.", tint = Ink.muted)
    LookFold("Who takes over, and when", open = takes, set = { takes = it; if (!it) now() }) {
        if (!c.ahead) LookText("As soon as two sources answer, you can look ahead here.")
        if (c.ahead) {
            AheadKnob(knob) { ahead(quiet, it) }
            for (r in c.rows) {
                val can = if (r.source == Source.PEER) b.nearby.isNotEmpty() else b.of(r.source).let { it.live && it.fit != null } && b.asked(r.source)
                if (can) LookSwitch("If ${when (r.source) { Source.GPS -> "satellites keep"; Source.NTP -> "the internet keeps"; Source.PEER -> "phones nearby keep" }} answering", "Off shows what happens without them", r.source !in quiet) { on -> ahead(if (on) quiet - r.source else quiet + r.source, knob) }
            }
        }
        LookRow("Changed hands", "Since the music started", figure = "${FlowTime.switches}")
        val city = org.beachsync.proto.ui.rememberCity()
        val sun = remember(boot / 60_000_000_000L, city) {
            val (lat, lon) = (if (sats) lastPosition(ctx) else null) ?: org.beachsync.proto.ui.cityPlace(city)
            val z = java.time.ZoneId.systemDefault(); val day = Sun.day(java.time.LocalDate.now(z).toEpochDay() * 86_400_000L, lat, lon)
            when (day) { is Sun.Day.Times -> "${hmOf(day.riseMs * 1_000_000L)} to ${hmOf(day.setMs * 1_000_000L)}"; Sun.Day.AlwaysUp -> "up all day"; Sun.Day.NeverUp -> "not today" }
        }
        LookRow("Sunrise to sunset", "Where you are, worked out on this phone", figure = sun)
    }
    LookFold("Technical detail", open = detail, set = { detail = it }) {
        for (i in 0..3) { val f = sourceFactSheet(i, state.session, boot); LookGroup(f.name); LookText(f.definition); for ((k, v) in f.rows) LookRow(k, word = if (v == "—") "none yet" else null, figure = if (v == "—") null else v, wordTint = Ink.muted) }
        LookRow("Clock on this phone", "Which chip stamps, and how", figure = when ((state.session?.gps ?: state.idleGps)?.gold) { true -> "gold"; false -> "silver"; null -> "none yet" })
    }
}

/** 0.1 to 100 ms on a log scale, both ways from the middle. */
@Composable
private fun Sources(c: Court, modifier: Modifier) {
    val m = rememberTextMeasurer(); val tiny = L.mono.style(Ink.muted).copy(fontSize = 10.sp)
    val say = c.rows.filter { it.errNs != null }.joinToString(". ") { courtTalk(it, c) }
    Canvas(modifier.fillMaxWidth().height(112.dp).semantics { contentDescription = "How far off each source could be. $say" }) {
        val foot = size.height - 18.dp.toPx(); val half = size.width / 2 - 4.dp.toPx(); val unit = half / 3
        fun x(ms: Double) = (half * (log10((ms / 0.1).coerceAtLeast(1.2)) / 3).coerceIn(0.02, 1.0)).toFloat()
        for (k in -3..3) drawLine(if (k == 0) Ink.muted else Ink.track, Offset(center.x + unit * k, 0f), Offset(center.x + unit * k, foot), 1.dp.toPx())
        for ((k, t) in listOf(1 to "1", 2 to "10", 3 to "100")) { val r = m.measure(t, tiny); drawText(r, topLeft = Offset((center.x + unit * k - r.size.width / 2).coerceAtMost(size.width - r.size.width), foot + 3.dp.toPx())) }
        val rows = c.rows.filter { it.errNs != null }; val step = foot / (rows.size + 1).coerceAtLeast(2)
        rows.forEachIndexed { i, r ->
            val y = step * (i + 1); val w = x(r.errNs!! / 1e6); val t = (if (r.lead) 3f else 1.6f).dp.toPx(); val tick = 5.dp.toPx()
            val tint = if (r.lead) Ink.accent else if (r.offNs != 0.0) Ink.warn else lookColour(when (r.source) { Source.GPS -> SourceKind.SATELLITES; Source.NTP -> SourceKind.INTERNET; Source.PEER -> SourceKind.NEARBY })
            drawLine(tint, Offset(center.x - w, y), Offset(center.x + w, y), t)
            for (s in intArrayOf(-1, 1)) drawLine(tint, Offset(center.x + s * w, y - tick), Offset(center.x + s * w, y + tick), t)
        }
    }
}

private fun clockName(n: String) = when (n) { "NTP" -> "Internet"; "GPS" -> "Satellites"; "HOLD" -> "Hold"; else -> "Android’s clock" }

/** How far each clock is from the one in charge (was Clock diagnosis). */
@Composable
private fun Compare() {
    val d = rememberDiag(); var flash by rememberSaveable { mutableStateOf(false) }; var grid by remember { mutableStateOf(false) }
    if (d.ref == null) { LookText(if (d.peer) "This phone borrows its time from ${peerSourceName()}, so there’s nothing here to compare it with." else "Nothing to compare with until satellites or the internet answer.", Modifier.padding(top = 12.dp)); return }
    LookText("How far each clock is from the one in charge. Left is behind, right is ahead.", Modifier.padding(top = 12.dp, bottom = 8.dp))
    for (c in listOf(d.ref) + d.others) {
        val g = if (c === d.ref) 0L else d.gapNs(c); val lead = c === d.ref; val v = d.verdicts[c.name]
        val why = if (c.name == "TEL") "What the status bar shows, ${if (c.why.startsWith("set by hand")) "set by hand" else "set by Android"}. Brocast doesn’t use it" else if (c.name == "HOLD") "This phone’s own clock, carrying on by itself" else (v?.takeIf { it != DiagVerdict.NONE && !lead }?.label?.plus(", ") ?: "") + c.why
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = if (lead) "${clockName(c.name)}, in charge" else d.said(c) }) {
            LookRow(clockName(c.name), word = if (lead) "in charge" else if (g == null) "no reading" else null, wordTint = if (lead) Ink.accent else Ink.muted, figure = if (lead || g == null) null else "${fmtDuration(abs(g).toDouble())} ${if (g < 0) "behind" else "ahead"}", min = 40.dp)
            val tint = if (lead) Ink.accent else lookColour(when (c.name) { "NTP" -> SourceKind.INTERNET; "GPS" -> SourceKind.SATELLITES; else -> SourceKind.HOLD }).let { if (c.name == "TEL") Ink.textSecondary else it }
            Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                drawLine(Ink.track, Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx()); drawLine(Ink.muted, Offset(center.x, center.y - 5.dp.toPx()), Offset(center.x, center.y + 5.dp.toPx()), 1.dp.toPx())
                if (g != null) { val r = 4.5.dp.toPx(); val x = center.x + (center.x - r) * lineX(g.toDouble()) / 6f; drawLine(tint, Offset(center.x, center.y), Offset(x, center.y), 2.5.dp.toPx()); drawCircle(tint, r, Offset(x, center.y)) }
            }
            BasicText(c.noFix?.replaceFirstChar { it.uppercase() } ?: why.replaceFirstChar { it.uppercase() }, Modifier.padding(bottom = 10.dp), whatStyle)
        }
    }
    LookSwitch("Flash each clock on its second", "Side by side, so you can see the gap", flash) { flash = it }
    if (flash) Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(12.dp)) {
        for (c in d.clocks) if (c.src != null && c.utc != null) Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            SmoothSecondsClock(c.src, true, Modifier.size(52.dp), 0.5f, c.noFix != null); BasicText(clockName(c.name), style = whatStyle, maxLines = 2)
        }
    }
    LookFold("Every clock against every other", open = grid, set = { grid = it }) { AllPairsGrid(d.clocks, d.hi) { grid = false } }
}

/** Whether satellites and the internet tell the same time (was Safety check). */
@Composable
private fun Check(state: BenchState) {
    rememberTick(1000L).value
    val ntp = state.session?.ntp ?: ClockRounds.idleNtp; val us = ntp?.minusGpsUs ?: Double.NaN; val bad = abs(us) > SAFETY_LIMIT_US
    val apart = fmtDuration(abs(us) * 1e3)
    if (us.isNaN()) {
        BasicText("Nothing to check yet", Modifier.padding(top = 14.dp, bottom = 8.dp), large(L.head))
        LookText("This compares satellites with the internet, so it needs an answer from both. " + if (FlowTime.gps == null) "Satellites haven’t answered yet." else "The internet hasn’t answered yet.")
        LookRow("Allowed", figure = "${(SAFETY_LIMIT_US / 1000).roundToInt()} ms"); return
    }
    Row(Modifier.padding(top = 14.dp, bottom = 8.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (!bad) Canvas(Modifier.size(24.dp)) { val p = Path().apply { moveTo(size.width * .08f, size.height * .55f); lineTo(size.width * .38f, size.height * .85f); lineTo(size.width * .95f, size.height * .15f) }; drawPath(p, Ink.accent, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round)) }
        BasicText(if (bad) "They don’t agree" else "Passed", style = large(L.head, tint = if (bad) Ink.warn else Ink.text))
    }
    LookText((if (bad) "Satellites and the internet are $apart apart. Brocast follows the internet until they agree again." else "Satellites and the internet agree to within $apart. If they ever differ by more than ${(SAFETY_LIMIT_US / 1000).roundToInt()} ms, Brocast follows the internet until they agree again."), Modifier.padding(bottom = 8.dp))
    LookRow("Difference now", figure = apart); LookRow("Allowed", figure = "${(SAFETY_LIMIT_US / 1000).roundToInt()} ms")
    val ago = ntp?.lastRoundBootMs?.takeIf { it > 0 }?.let { (android.os.SystemClock.elapsedRealtime() - it) * 1_000_000L }
    LookRow("Checked", figure = when { ago == null -> null; ago < 5_000_000_000L -> "just now"; else -> spanWords(ago) + " ago" })
    LookRow("Failing now", "Counted only when it lasts 10 s", word = if (FlowTime.gpsVetoed) "yes" else "no", wordTint = if (FlowTime.gpsVetoed) Ink.warn else Ink.muted)
}

// -- Realign --

/** The gap a change of time source left, and how the music closes it (was Flowtime realignment). */
@Composable
internal fun LookRealign(state: BenchState, actions: BenchActions, back: () -> Unit) {
    Named(NameTag.REALIGN_V3)
    val boot = rememberTick(250L).value
    val s = state.session; val n = s?.nudge; val gap = n?.gapAt(boot) ?: 0L; val closing = n != null && n.state.closing && gap != 0L
    val period = if (n != null && gap != 0L) n.effectivePeriodS(abs(gap)) else state.nudgePeriodS ?: NudgeControl.RECOMMENDED_S
    val rate = if (closing) n.state.rate else if (gap != 0L) gap / (period * 1e9) else 0.0
    val auto = state.nudgeMode != NudgeMode.MANUAL
    fun secs(x: Double) = if (x < 90) "%.0f s".format(Locale.ROOT, x) else "%.0f min".format(Locale.ROOT, x / 60)
    val why = if (gap == 0L) null else state.eventLog?.recent(200).orEmpty().firstOrNull { it.lane == Lane.CLOCK }
    LookPage("Realign", back, lead = if (gap == 0L) null else "The clock moved a little. The music can catch up without you hearing it.",
        foot = if (gap == 0L || auto) null else ({
            LookButton(if (closing) "Pause" else "Close the gap") { val t = Session.nowBoot(); if (n!!.state.closing) n.pause(t) else n.go(t) }
            LookButton("Jump now, with a short fade", Btn.TEXT) { n!!.jump(Session.nowBoot()) }
        })) {
        if (gap == 0L) { BasicText("In step", Modifier.offset(x = (-3).dp), large(L.figure)); LookText(if (s == null) "Nothing is playing, so there is no gap to close." else "There is no gap to close.", Modifier.padding(bottom = 12.dp)) }
        else {
            BasicText(fmtDuration(abs(gap).toDouble()), Modifier.offset(x = (-3).dp), large(L.figure))
            LookText((if (gap > 0) "behind" else "ahead") + if (closing) ", ${nudgeWord(rate).lowercase()}" else "", tint = Ink.text)
            val accent = Ink.accent
            Canvas(Modifier.fillMaxWidth().padding(vertical = 12.dp).height(64.dp).semantics { contentDescription = "The gap closes evenly, in ${secs(period)}" }) {
                val end = size.width * 0.86f; val foot = size.height - 1.dp.toPx()
                drawPath(Path().apply { moveTo(0f, 2f); lineTo(end, foot); lineTo(0f, foot); close() }, accent.copy(alpha = 0.12f))
                drawLine(accent, Offset(0f, 2f), Offset(end, foot), 2.dp.toPx(), StrokeCap.Round); drawLine(accent, Offset(end, foot), Offset(size.width, foot), 2.dp.toPx(), StrokeCap.Round)
            }
        }
        val at = (periodToProgress(period) * 40).roundToInt()
        if (!auto) {
            val fastest = if (gap != 0L) NudgeControl.fastestS(gap) else 0.0
            LookSlider("Close it over", secs(period), at.coerceIn(0, 40), 41, "1 s", "5 min", if (fastest > NudgeControl.MIN_PERIOD_S) "This gap needs at least ${secs(fastest)}: the speed never changes by more than 0.1 %" else null) { actions.setNudgePeriod(progressToPeriod(it / 40f)) }
            if (state.nudgePeriodS != null) LookRow("Use the recommended time", figure = secs(NudgeControl.RECOMMENDED_S)) { actions.setNudgePeriod(null) }
        } else if (gap != 0L) LookRow("Close it over", figure = secs(period))
        if (gap != 0L) {
            LookRow("Change in speed", "Far too small to hear", figure = "%.4f %%".format(Locale.ROOT, abs(rate) * 100))
            LookRow("Change in pitch", figure = "%.2f cents".format(Locale.ROOT, abs(1200 * log2(1 + rate))))
            LookRow("Time left", figure = secs(if (closing) n!!.secondsLeft(boot) else period))
        }
        FlowTime.fit()?.let { LookRow("The clock itself", "Separate from this gap", figure = "±" + fmtDuration(it.errAt(boot))) }
        if (why != null) LookRow("Why", why.text, figure = eventTime(why))
        LookSwitch("Always do this by itself", if (auto) "Every gap, over the recommended time" else "Off: you decide when a gap closes", auto) { actions.setNudgeMode(if (it) NudgeMode.AUTO else NudgeMode.MANUAL) }
    }
}

// -- Event log --

@Composable
internal fun LookLog(state: BenchState, lane: Lane?, back: () -> Unit) {
    Named(NameTag.LOG_V3)
    val boot = rememberTick(1000L).value; val ctx = LocalContext.current; val clip = LocalClipboardManager.current
    val all = state.eventLog?.recent(200).orEmpty()
    var tab by rememberSaveable(lane) { mutableIntStateOf(when (lane) { null -> 0; Lane.CLOCK -> 1; Lane.AUDIO -> 2; Lane.OUTPUT -> 3; Lane.NET -> 4 }) }
    val shown = all.filter { when (tab) { 1 -> it.lane == Lane.CLOCK; 2 -> it.lane == Lane.AUDIO; 3 -> it.lane == Lane.OUTPUT; 4 -> it.lane == Lane.NET; else -> true } }
    fun text() = all.joinToString("\n") { "${eventTime(it)} ${it.kind.glyph} ${it.kind.label.uppercase()} [${it.lane.name}] ${it.text}" + if (it.detail.isNotEmpty()) "\n    ${it.detail}" else "" }
    LookPage("Event log", back, foot = if (all.isEmpty()) null else ({
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            LookButton("Copy it", Btn.TEXT, small = true) { clip.setText(AnnotatedString(text())) }
            LookButton("Share it", Btn.TEXT, small = true) { ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text()), null)) }
        }
    })) {
        LookWords(listOf("All", "Time", "Music", "Speaker", "People"), tab) { tab = it }
        if (all.isNotEmpty()) Box(Modifier.padding(vertical = 10.dp)) { Timeline(all, boot) }
        if (shown.isEmpty()) LookText(if (all.isEmpty()) "Nothing yet." else "Nothing of this kind yet.", Modifier.padding(top = 12.dp))
        for (e in shown) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
            BasicText(eventTime(e), Modifier.widthIn(min = 64.dp).padding(top = 4.dp), L.mono.style(Ink.muted).copy(fontSize = 12.5.sp), maxLines = 1, softWrap = false)
            KindMark(e.kind, e.markColor(), 11.dp, Modifier.padding(top = 5.dp).semantics { contentDescription = e.kind.label })
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { BasicText(e.text, style = nameStyle.copy(fontSize = 16.sp)); if (e.detail.isNotEmpty()) BasicText(e.detail, style = whatStyle) }
        }
        if (all.isNotEmpty()) LookText("${all.size} ${if (all.size == 1) "event" else "events"} since you started, the newest first. Still here after Stop. Times are the shared clock, not the phone’s; without one yet, --:--:--.", Modifier.padding(top = 16.dp), Ink.muted)
    }
}
