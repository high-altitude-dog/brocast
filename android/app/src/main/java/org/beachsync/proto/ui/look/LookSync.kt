package org.beachsync.proto.ui.look

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Sync in the new look (hand-off 101 §4): the Sync view and the Beat sync view on one page. Two phones side by side, one hand on each. It opens still and silent: the flash and the click are
 * for whoever turns them on. The clock, the clicks, the beat and what happens to a moved sound on leaving are the tuned view's own (SyncScope.kt).
 */

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss")
private const val REACH = 100   // ms either way on a slider; the steps beside it go on

@Composable
internal fun LookSync(state: BenchState, actions: BenchActions, start: Int, back: () -> Unit, line: () -> Unit, card: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    var tab by rememberSaveable { mutableIntStateOf(start) }; Named(when (tab) { 0 -> NameTag.SYNC_SECONDS_V3; 1 -> NameTag.SYNC_BEATS_V3; else -> NameTag.SYNC_BOTH_V3 })
    var flash by remember { mutableStateOf(false) }; var beatFlash by remember { mutableStateOf(false) }
    var bar by remember { mutableStateOf(false) }; var picture by remember { mutableDoubleStateOf(0.0) }; var why by remember { mutableStateOf(false) }
    val f = rememberSyncFrame({ flash && tab != 1 }) { picture }
    SyncClicks(state, actions, flash && tab != 1)
    SyncNudgeEnds(state)   // after the clicks, so it's undone first
    val s = state.session; val beats = rememberBeats(state, s, tab != 0); // The sound's shift lives in the run, which no screen watches: read four times a second, and at once after a change made here.
    rememberTick(250L).value; var touched by remember { mutableIntStateOf(0) }; val moved = touched.let { s?.diagnosticOffsetMs ?: 0.0 }
    fun move(ms: Double) { s?.setDiagnosticOffsetMs(ms); touched++ }
    Box(Modifier.fillMaxSize()) {
        LookPage("Sync", back) {
            LookWords(listOf("Seconds", "Beats", "Both", "Line"), tab) { if (it == 3) line() else tab = it }
            val none = tab == 1 && s?.stream == null   // no music: the sentence, and no empty dial (h104 §4)
            if (none) BasicText("No beat here", Modifier.padding(top = 14.dp, bottom = 6.dp), large(L.head)) else Hand(f, tab, bar, s?.stream != null, { picture }, beats)
            LookText(when {
                none -> "Play something first. The ring then goes round with the music, on this phone and on the one beside it."
                tab == 1 -> "Put two phones side by side: both rings should go round together, once ${if (bar) "a bar" else "a beat"}. The beat comes from the music itself, so every phone draws the same one."
                else -> "Put two phones side by side. The one whose hand gets to the top later is behind. One small mark is 10 ms." + if (tab == 2 && s?.stream != null) " The ring inside goes round once a beat." else ""
            }, Modifier.padding(bottom = 6.dp))
            if (tab == 1 && !none) LookWords(listOf("Once a beat", "Once a bar"), if (bar) 1 else 0) { bar = it == 1 }
            if (tab != 0 && s?.stream != null) BeatLine(state, f, beats)
            Shift("Picture", picture, "Moves only the picture, for a slow screen", true) { picture = it }
            Shift("Sound", moved, if (s == null) "Needs something playing" else if (moved == 0.0) "Changes what you hear. Goes back when you leave" else "Moved, on this page only. Goes back when you leave", s != null, moved != 0.0) { move(it) }
            // Always here, so nothing moves under the finger on the slider.
            LookRow("This phone, by your ears", if (moved == 0.0) "Move Sound until both phones are one sound" else null, word = if (moved == 0.0) "not tried" else "%.0f ms %s".format(Locale.ROOT, abs(moved), if (moved > 0) "behind" else "ahead"), wordTint = if (moved == 0.0) Ink.muted else null)
            Row(Modifier.offset(x = (-8).dp).fillMaxWidth().heightIn(min = 48.dp).alpha(if (moved == 0.0) 0.4f else 1f), Arrangement.spacedBy(20.dp)) {
                LookButton("Keep it", Btn.TEXT, small = true, enabled = moved != 0.0) { SyncNudge.sheet = moved }
                LookButton("Put it back", Btn.TEXT, small = true, enabled = moved != 0.0) { move(0.0) }
            }
            if (tab == 1) LookSwitch("Flash on the beat", if (ScreenPrefs.noFlashing) "Not while No flashing is on" else if (bar) "The screen turns white on each bar’s first beat" else "The screen turns white on each beat", beatFlash && !ScreenPrefs.noFlashing) { if (!ScreenPrefs.noFlashing) beatFlash = it }
            else LookSwitch("Flash and click at the top", when {
                ScreenPrefs.noFlashing -> if (s?.stream != null) "No flashing is on, and the music is the sound to listen to" else "No flashing is on, so only the click, once a second"
                s?.stream != null -> "Two frames of white, once a second. The music is the sound to listen to"
                else -> "Two frames of white and a click, once a second"
            }, flash) { flash = it }
            LookRow("Full-screen line", "The clearest way with two phones", onClick = line)
            LookRow("I hear an echo", "What’s out, and how to fix it") { HomeCards.sheet = HomeSheet.ECHO }
            SharedClock(f, state) { picture }
            LookFold("Is it the screen or the sound?", open = why, set = { why = it }) {
                val hz = view.display?.refreshRate ?: 60f
                LookRow("This screen", "The other phone shows its own here", figure = "%.0f Hz, %.1f ms".format(Locale.ROOT, hz, 1000f / hz))
                LookRow("This phone plays", word = when (state.channel) { Renderer.LEFT -> "the left"; Renderer.RIGHT -> "the right"; else -> "both sides" })
                LookText("Screens draw in steps, and each adds its own delay. A gap smaller than one step of the slower screen may be the screens, not the sound. Trust your ears: the clicks are what you hear. For exact numbers, use the camera test card.", Modifier.padding(vertical = 6.dp))
                LookRow("Camera test card", "Films two screens and counts the gap", onClick = card)
            }
        }
        White(f, beats, { tab == 1 && beatFlash }, { bar }) { picture }
    }
}

/** The clock's face stands still; only the hand and the ring are drawn each frame, and nothing on the page is worked out again for them. */
@Composable
private fun Hand(f: SyncFrame, tab: Int, bar: Boolean, music: Boolean, picture: () -> Double, beats: (Long) -> BeatNow?) {
    val measure = rememberTextMeasurer(); val big = large(L.head, if (tab == 2) 34f else 72f).copy(fontWeight = androidx.compose.ui.text.font.FontWeight(400)); val accent = Ink.accent
    Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp), Alignment.Center) {
        Box(Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f).semantics { contentDescription = when (tab) { 1 -> "A ring that goes round with the beat"; 2 -> "A hand that goes round once a second, and a ring for the beat"; else -> "A hand that goes round once a second" } }) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2 - 1.dp.toPx(); drawCircle(Ink.grid, r, style = Stroke(1.dp.toPx()))
                val n = if (tab == 1) 4 else 100
                for (i in 0 until n) { val long = tab == 1 || i % 10 == 0; val a = i * 2 * Math.PI / n - Math.PI / 2; val x = cos(a).toFloat(); val y = sin(a).toFloat(); val k = r - (if (long) 16 else 6).dp.toPx(); drawLine(if (long) Ink.text else Ink.muted, center + Offset(x * k, y * k), center + Offset(x * (r - 3.dp.toPx()), y * (r - 3.dp.toPx())), (if (i == 0) 2.5f else if (long) 1.5f else 1f).dp.toPx()) }
            }
            Canvas(Modifier.fillMaxSize()) {
                val u = f.utc(picture()); val r = size.minDimension / 2; val b = if (tab == 0 || u == null) null else beats(u)
                if (tab != 0 && music) {
                    val part = if (b == null) 0f else if (tab == 1 && bar) ((b.number - 1 + b.frac) / b.beats).toFloat() else b.frac.toFloat(); val k = r * if (tab == 1) 0.78f else 0.42f; val w = 5.dp.toPx()
                    drawCircle(Ink.track, k, style = Stroke(w)); if (b != null) drawArc(accent, -90f, part * 360f, false, center - Offset(k, k), Size(2 * k, 2 * k), style = Stroke(w, cap = StrokeCap.Round))
                    measure.measure(b?.number?.toString() ?: "", big).let { drawText(it, topLeft = center - Offset(it.size.width / 2f, it.size.height / 2f)) }
                }
                if (tab != 1) {
                    val turn = if (u == null) 0f else Math.floorMod(u, 1_000_000_000L) / 1e9f; val a = turn * 2 * Math.PI - Math.PI / 2; val x = cos(a).toFloat(); val y = sin(a).toFloat(); val from = if (tab == 2) r * 0.5f else -r * 0.12f
                    drawLine(if (u == null) Ink.muted else accent, center + Offset(x * from, y * from), center + Offset(x * r * 0.86f, y * r * 0.86f), 3.dp.toPx(), StrokeCap.Round)
                    if (tab == 0) drawCircle(Ink.text, 5.dp.toPx())
                }
            }
        }
    }
}

@Composable
private fun BeatLine(state: BenchState, f: SyncFrame, beats: (Long) -> BeatNow?) {
    rememberTick(250L).value
    val b = androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { f.utc(0.0) }?.let(beats)
    val working = SetBeatAnalyser.current()?.working
    LookRow("Beat", when {
        b?.bar != null -> "Bar ${b.bar}, worked out from the whole set"
        b != null -> "Heard as it plays, %.0f %% sure".format(Locale.ROOT, (b.sure ?: 0.0) * 100)
        state.session?.stream == null -> "Nothing is playing"
        working != null -> "Finding the beats in ${working.first}, ${working.second} %"
        else -> "No clear beat yet. It takes about 16 seconds of music"
    }, figure = b?.let { "%.1f a minute".format(Locale.ROOT, it.bpm) })
}

/** What this phone's clock says, to the thousandth, and who gives it that. */
@Composable
private fun SharedClock(f: SyncFrame, state: BenchState, picture: () -> Double) {
    val u = f.utc(picture()); val fit = FlowTime.fit(); val s = state.session
    val zone = if (state.localTime) ZoneId.systemDefault() else UK
    val who = when (FlowTime.chosen) { null -> null; Source.GPS -> "Satellites"; Source.NTP -> "Internet time"; Source.PEER -> "From ${peerSourceName()}" }
    LookRow("The shared clock", if (fit == null || who == null) "Getting the time" else "$who, ±${fmtDuration(fit.errAt(f.boot))}" + (if (s != null && s.gps.used > 0) ", ${s.gps.used} satellites in use" else ""),
        figure = u?.let { CLOCK.withZone(zone).format(Instant.ofEpochSecond(0, it)) + ".%03d".format(Locale.ROOT, Math.floorMod(it, 1_000_000_000L) / 1_000_000L) }, word = if (u == null) "none yet" else null, wordTint = Ink.muted)
}

/** A shift in ms: slide for the rough place, with a mark at zero that holds, and − and + for one at a time. [marked]: it changes something that should be seen. */
@Composable
private fun Shift(name: String, ms: Double, what: String, on: Boolean, marked: Boolean = false, set: (Double) -> Unit) {
    val at by rememberUpdatedState(ms); val tell by rememberUpdatedState(set)
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).alpha(if (on) 1f else 0.45f)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { BasicText(name, Modifier.weight(1f), nameStyle); BasicText(signedMs(ms), style = monoStyle.copy(color = if (marked) Ink.warn else Ink.text)) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Step("−", "$name 1 millisecond less", on, Alignment.CenterStart) { tell(at - 1) }
            Canvas(Modifier.weight(1f).height(48.dp).semantics {
                contentDescription = "$name, ${signedMs(ms)}"; if (!on) disabled()
                progressBarRangeInfo = ProgressBarRangeInfo(ms.toFloat(), -REACH.toFloat()..REACH.toFloat(), 2 * REACH - 1); setProgress { if (on) tell(it.roundToInt().toDouble()); on }
            }.pointerInput(on) {
                if (!on) return@pointerInput
                fun to(x: Float) { val r = LS.knob.dp.toPx() / 2; val v = ((x - r) / (size.width - 2 * r) * 2 - 1).coerceIn(-1f, 1f) * REACH; tell(if (abs(v) < 2.5f) 0.0 else v.roundToInt().toDouble()) }
                detectHorizontalDragGestures(onDragStart = { to(it.x) }) { c, _ -> c.consume(); to(c.position.x) }
            }.pointerInput(on) { if (on) detectTapGestures { val r = LS.knob.dp.toPx() / 2; val v = ((it.x - r) / (size.width - 2 * r) * 2 - 1).coerceIn(-1f, 1f) * REACH; tell(if (abs(v) < 5f) 0.0 else v.roundToInt().toDouble()) } }) {
                val r = LS.knob.dp.toPx() / 2; val y = center.y; val w = LS.line.dp.toPx(); val x = center.x + (center.x - r) * (ms / REACH).coerceIn(-1.0, 1.0).toFloat(); val tint = if (marked) Ink.warn else Ink.text
                drawLine(Color(LookTokens.Colors.sliderLine), Offset(0f, y), Offset(size.width, y), w); drawLine(Ink.muted, Offset(center.x, y - 8.dp.toPx()), Offset(center.x, y + 8.dp.toPx()), w); drawLine(tint, Offset(center.x, y), Offset(x, y), w); drawCircle(tint, r, Offset(x, y))
            }
            Step("+", "$name 1 millisecond more", on, Alignment.CenterEnd) { tell(at + 1) }
        }
        BasicText(what, style = whatStyle.copy(color = if (marked) Ink.warn else whatStyle.color))
    }
}

@Composable
private fun Step(sign: String, say: String, on: Boolean, where: Alignment, go: () -> Unit) =
    Box(Modifier.size(48.dp).clickable(on, role = Role.Button, onClick = go).clearAndSetSemantics { contentDescription = say }, where) { BasicText(sign, Modifier.padding(horizontal = 6.dp), nameStyle.copy(fontSize = nameStyle.fontSize * 1.4f)) }

/** The white: two frames at the top of each second, or a twentieth of a second on the beat. Never with No flashing. */
@Composable
private fun White(f: SyncFrame, beats: (Long) -> BeatNow?, onBeat: () -> Boolean, bar: () -> Boolean, picture: () -> Double) {
    val white by remember(beats) { derivedStateOf {
        if (ScreenPrefs.noFlashing) false else if (f.white > 0) true
        else if (!onBeat()) false else f.utc(picture())?.let(beats)?.let { b -> b.frac * 60 / b.bpm < 0.05 && (!bar() || b.number == 1) } ?: false
    } }
    if (white) Box(Modifier.fillMaxSize().background(Color.White))
}
