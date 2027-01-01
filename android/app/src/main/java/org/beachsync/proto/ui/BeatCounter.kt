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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.NameTag
import org.beachsync.proto.FlowTime
import org.beachsync.proto.SetBeatAnalyser
import org.beachsync.proto.Session
import org.beachsync.proto.segmentAt
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Hand-off 25: bar, beat and tempo under the clock, from the set's own grid ([org.beachsync.proto.SetBeats]). The stream sample at flowtime is, by
 * definition, the one reaching the listener's ears (the output lag is already allowed for), so every phone lights beat 1 together.
 * It redraws every display frame, on the UI thread, reading only what the timing code already publishes. Shown only while the library is playing.
 */
@Composable
fun BeatCounter(state: BenchState, open: () -> Unit, plain: Boolean = false, name: NameTag? = null) {   // [plain]: the new look, without the box and the capitals
    @Composable fun Lab(t: String, tint: Color = Ink.textSecondary) = BasicText(if (plain) t.lowercase().replace("bpm", "BPM") else t, style = if (plain) Tokens.Text.small.style(if (tint == Ink.accent) tint else Ink.muted).copy(fontSize = 13.sp) else Tokens.Text.cardLabel.style(tint).copy(fontSize = 9.5.sp))
    val s = state.session ?: return
    val lib = state.library ?: return
    if (!s.s.library) return
    var frame by remember { mutableLongStateOf(Session.nowBoot()) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { frame = Session.nowBoot() } }
    val m = s.stream?.manifest ?: return
    val fit = FlowTime.fit() ?: return
    val utc = fit.utcAt(frame)
    val pos = (utc - m.startNs - m.dMs * 1_000_000L).toDouble() * 48000.0 / 1e9
    val n = Math.floorDiv(Math.floor(pos).toLong(), 48000L)
    val (item, block) = segmentAt(lib.editions, n) ?: return
    val grid = lib.beats(item.id)
    val sample = block * 48000.0 + (pos - n * 48000.0)
    val raw = grid?.at(sample)
    // Idle until the music is heard (user, 29 Nov): the audio thread publishes the ear time of the first audible frame of this stretch of
    // sound ([org.beachsync.proto.Playout.heardFromBoot]); read the end first, then the start (the order the audio thread writes them).
    // Also idle before the grid's first beat (a silent or beatless intro, bar < 0).
    val lastHeard = s.play.lastHeardBoot
    val heardFrom = s.play.heardFromBoot
    val heard = frame >= heardFrom && frame - lastHeard <= org.beachsync.proto.Playout.HEARD_GAP_NS
    val idle = !heard || (raw != null && raw.bar < 0)
    val p = if (idle) null else raw
    // Mark bar 1 (user, 15 Nov): press and hold the card, then tap 8 times, once on each bar's first beat. Each tap snaps to the nearest
    // beat; if at least 6 land on the same beat of the grid's bar, one bar apart, that beat becomes bar 1 from the last change in the music
    // to the next. 8 taps that agree can't come from a pocket.
    val mark = remember { object { var on by mutableStateOf(false); var taps by mutableStateOf(listOf<Triple<Int, Long, Int>>()); var menu by mutableStateOf(false); var lastAt = 0L; var beats = 4; var note by mutableStateOf<Pair<String, Long>?>(null) } }
    val nowMs = android.os.SystemClock.uptimeMillis()
    if (mark.on && mark.taps.isNotEmpty() && nowMs - mark.lastAt > 6000) { mark.on = false; mark.taps = emptyList(); mark.note = "Marking stopped: no tap for 6 s" to nowMs }
    fun tap() {
        val g = lib.beats(item.id) ?: return
        val f = Session.nowBoot().let { fit.utcAt(it) }
        val ps = (f - m.startNs - m.dMs * 1_000_000L).toDouble() * 48000.0 / 1e9
        val nn = Math.floorDiv(Math.floor(ps).toLong(), 48000L)
        val (it2, bl) = segmentAt(lib.editions, nn) ?: return
        if (it2.id != item.id) return
        val smp = bl * 48000.0 + (ps - nn * 48000.0)
        // In a stretch in 3, 5, 6 or 7 the taps mark its own bars; everywhere else, an odd bar included, the grid's bars of 4.
        val raw = g.at(smp, false)?.takeIf { it.beats != 4 && !it.odd } ?: g.at(smp, false, false) ?: return
        val up = raw.beatFrac >= 0.5
        val beat = if (up) (raw.beatInBar + 1) % raw.beats else raw.beatInBar
        val bar = raw.bar + if (up && raw.beatInBar == raw.beats - 1) 1 else 0
        if (raw.beats != mark.beats) { mark.taps = emptyList(); mark.beats = raw.beats }   // the bars changed length between taps: start again
        mark.taps = mark.taps + Triple(beat, bar, g.windowOf(smp)); mark.lastAt = android.os.SystemClock.uptimeMillis()
        if (mark.taps.size < MARK_TAPS) return
        val taps = mark.taps; mark.on = false; mark.taps = emptyList()
        val (b, hits) = taps.groupingBy { it.first }.eachCount().maxBy { it.value }
        val on = taps.filter { it.first == b }
        val steady = on.zipWithNext().all { (x, y) -> y.second - x.second in 1..2 }
        mark.note = (if (hits < MARK_TAPS - 1 || !steady) "The taps didn't line up with one beat. Try again: one tap on each bar's first beat, a bar apart"
        else { lib.addBarFix(item.id, taps.last().third, b, mark.beats); if (b == 0) "Bar 1 was already right here. Thank you" else "Bar 1 is ${b} beat${if (b == 1) "" else "s"} later than shown, from here until the music next changes. Kept on this phone; nothing was sent" }) to android.os.SystemClock.uptimeMillis()
    }
    // A new tempo shows in accent for one bar.
    val seen = remember { object { var bpm = 0; var accentBar = Long.MIN_VALUE; var beats = 0; var beatsBar = Long.MIN_VALUE } }
    val bpm = p?.bpm?.roundToInt() ?: 0
    if (p != null) {
        if (seen.bpm != 0 && abs(bpm - seen.bpm) >= 2) seen.accentBar = p.bar
        seen.bpm = bpm
        // So does a new bar length (hand-off 73 §1); an odd bar isn't one.
        if (!p.odd) { if (seen.beats != 0 && p.beats != seen.beats) seen.beatsBar = p.bar; seen.beats = p.beats }
    }
    val tag = p?.let { metreTag(it, it.bar == seen.beatsBar, if (Waiting.METRE.on && ScreenPrefs.countInFour) grid?.at(sample, true, true) else null) }
    val flash = ScreenPrefs.flashBar && p != null && p.beatInBar == 0 && p.sinceBeatSamples < 0.12 * 48000   // a setting, off by default (hand-offs 27, 29)
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    val working = SetBeatAnalyser.current()?.working?.takeIf { it.first == item.title }?.second ?: 0
    // Full width (hand-off 43): the four cells across the whole card. Bar, beat and BPM sit on one compact line above the card
    // (user, 29 Nov), so the card is shorter. Idle shows dimmed dashes.
    val dim = if (idle && grid != null) Ink.muted else Ink.text
    Column(Modifier.fillMaxWidth().nameTag(name), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    RealignBar(s, frame)
    Row(Modifier.fillMaxWidth().padding(horizontal = if (plain) 0.dp else 4.dp).clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
        // For two bars after the bar start moved (a DJ mixed the next record in off the bar), the label says so, in accent.
        Lab(if (grid == null) "BEATS" else if (p?.realigned == true) "BAR ↻" else "BAR", if (p?.realigned == true) Ink.accent else Ink.textSecondary)
        Spacer(Modifier.width(6.dp))
        BasicText(if (grid == null) "$working%" else p?.let { "${it.bar + 1}" } ?: "—", style = Tokens.Text.value.style(dim).copy(fontSize = 14.sp))
        if (grid != null) {
            Spacer(Modifier.width(14.dp))
            Lab("BEAT")
            Spacer(Modifier.width(6.dp))
            BasicText(p?.let { "${it.beatInBar + 1}" } ?: "—", style = Tokens.Text.value.style(dim).copy(fontSize = 14.sp))
        }
        tag?.let { (words, colour) ->
            Spacer(Modifier.width(10.dp))
            BasicText(words, Modifier.border(1.dp, Ink.border, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp), Tokens.Text.valueSmall.style(colour).copy(fontSize = 11.sp), maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        if (p == null) BasicText(if (grid == null) "working them out" else if (idle) "starts when you hear the music" else "no steady beat", style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 11.sp))
        else {
            if (plain) BasicText("$bpm", style = Tokens.Text.value.style(if (p.bar == seen.accentBar) Ink.accent else Ink.text).copy(fontSize = 14.sp)) else Lab("BPM", Tokens.Text.cardLabel.style().color)
            Spacer(Modifier.width(6.dp))
            if (plain) Lab("BPM") else BasicText("$bpm", style = Tokens.Text.value.style(if (p.bar == seen.accentBar) Ink.accent else Ink.text).copy(fontSize = 14.sp))
        }
    }
    Column(
        Modifier.fillMaxWidth().then(if (plain) Modifier else Modifier.background(Ink.surface, shape))
            .border(if (flash || p?.realigned == true) 2.dp else Tokens.Stroke.card.dp, if (flash || p?.realigned == true) Ink.accent else if (plain) Color.Transparent else Ink.border, shape)
            .pointerInput(item.id) { detectTapGestures(onLongPress = { if (lib.beats(item.id) != null) { mark.menu = true; mark.on = false; mark.taps = emptyList(); mark.note = null } }, onTap = { if (mark.on) tap() else mark.note = "Press and hold to report a wrong beat. Buffer is on the AHEAD tile" to android.os.SystemClock.uptimeMillis() }) }
            .padding(horizontal = if (plain) 0.dp else 12.dp, vertical = 8.dp)
            .semantics { contentDescription = if (idle && grid != null) "Beat counter waiting for the music to be heard" else if (p != null) "Bar ${p.bar + 1}, beat ${p.beatInBar + 1}, $bpm beats per minute. Press and hold to report a wrong beat." else if (grid == null) "Working out the beats, $working percent" else "No steady beat" },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // One cell for each beat of the bar. The number changes only on a bar's first beat, with a short fade.
        androidx.compose.animation.Crossfade(p?.beats ?: 4, animationSpec = androidx.compose.animation.core.tween(150), label = "bar") { n ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for (i in 0 until n) BeatCell(i, p, Modifier.weight(if (i == 0) 1.35f else 1f), plain)
            }
        }
        // Screen readers hear a new bar length once, when it changes.
        if (Waiting.METRE.on && p != null && !p.odd) Box(Modifier.size(1.dp).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite; contentDescription = "${p.beats} beats in a bar" })
        if (mark.menu) {
            // "What's off?" (hand-off 69): the hold opens the reasons. Only the bar-1 one can be acted on today.
            BasicText("What's off?", style = Tokens.Text.bodyStrong.style())
            for ((i, o) in listOf("Bar 1 is on the wrong beat" to "Tap along to show where it really is", "The tempo drifts" to "Beats slide away from the music over time", *(if (Waiting.METRE.on) arrayOf("The bar has a different number of beats" to "3, 5, 6 or 7 where it counts 4, or the other way round") else emptyArray()), "There's no beat here" to "Talk, ambient or a break: stop counting").withIndex()) {
                val r = RoundedCornerShape(Tokens.Radius.control.dp)
                Column(Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).border(Tokens.Stroke.card.dp, if (i == 0) Ink.accent else Ink.border, r)
                    .clickable(role = Role.Button) { mark.menu = false; if (i == 0) { mark.on = true; mark.taps = emptyList() } else mark.note = "Thanks. Only bar 1 reports work so far, so nothing was recorded" to android.os.SystemClock.uptimeMillis() }
                    .padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BasicText(o.first, style = Tokens.Text.bodyStrong.style())
                    BasicText(o.second, style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
            BasicText("Cancel", Modifier.heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button) { mark.menu = false }.padding(vertical = 12.dp), Tokens.Text.body.style(Ink.textSecondary))
        } else if (mark.on) {
            BasicText("Tap with the kick on the real bar 1", style = Tokens.Text.bodyStrong.style())
            Box(Modifier.fillMaxWidth(), Alignment.Center) {
                Box(Modifier.size(140.dp).border(Tokens.Stroke.emphasis.dp, Ink.accent, androidx.compose.foundation.shape.CircleShape).clickable(role = Role.Button) { tap() }, Alignment.Center) {
                    BasicText("TAP", style = Tokens.Text.badge.style())
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                for (i in 0 until MARK_TAPS) Box(Modifier.padding(3.dp).size(10.dp).background(if (i < mark.taps.size) Ink.accent else Ink.faint, androidx.compose.foundation.shape.CircleShape))
            }
            BasicText("$MARK_TAPS taps on bar 1, a bar apart", style = Tokens.Text.small.style(Ink.textSecondary))
            BasicText("Cancel", Modifier.heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button) { mark.on = false; mark.taps = emptyList() }.padding(vertical = 12.dp), Tokens.Text.body.style(Ink.textSecondary))
        } else mark.note?.takeIf { nowMs - it.second < 8000 }?.let { BasicText(it.first, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 12.sp)) }
            ?: BasicText("Beat wrong? Press and hold here", style = Tokens.Text.small.style(Ink.muted).copy(fontSize = 11.sp))
    }
    }
}

private const val MARK_TAPS = 4

@Composable
private fun BeatCell(i: Int, p: org.beachsync.proto.SetBeats.Pos?, modifier: Modifier, large: Boolean) {
    val lit = p != null && p.beatInBar == i
    val played = p != null && i < p.beatInBar
    val r = 7.dp
    Box(
        modifier.height(if (large) 56.dp else 34.dp).drawBehind {
            val cr = CornerRadius(r.toPx())
            when {
                p == null -> drawRoundRect(Ink.faint, cornerRadius = cr, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
                lit -> {
                    drawRoundRect(Ink.accent, cornerRadius = cr)
                    // The beat's phase: how far to the next beat.
                    val y = size.height - 6.dp.toPx(); val x0 = 6.dp.toPx()
                    drawLine(Ink.bg, Offset(x0, y), Offset(x0 + (size.width - 2 * x0) * p.beatFrac.toFloat(), y), 2.dp.toPx(), StrokeCap.Round)
                }
                played -> { drawRoundRect(Ink.accent.copy(alpha = 0.22f), cornerRadius = cr); drawRoundRect(Ink.accent.copy(alpha = 0.45f), cornerRadius = cr, style = Stroke(1.dp.toPx())) }
                else -> drawRoundRect(if (i == 0) Ink.accent else Ink.grid, cornerRadius = cr, style = Stroke(1.dp.toPx()))
            }
        },
        Alignment.Center,
    ) { BasicText("${i + 1}", style = Tokens.Text.valueSmall.style(if (lit) Ink.bg else if (p == null) Ink.muted else Ink.textSecondary).copy(fontSize = if (large) 22.sp else 13.sp)) }
}

/**
 * What the tag beside BAR says, and its colour, or null for none (hand-off 73 §1): the bar's length when it isn't 4, an odd bar, or `4/4?` where that's not
 * sure. [changed]: the length is new in this bar. [real]: the bar's own length, while Always count in 4 hides it.
 */
private fun metreTag(p: org.beachsync.proto.SetBeats.Pos, changed: Boolean, real: org.beachsync.proto.SetBeats.Pos?): Pair<String, androidx.compose.ui.graphics.Color>? = when {
    real != null -> if (real.beats != 4) "count in 4" to Ink.textSecondary else null
    p.odd -> "ODD BAR · ${p.beats}" to Ink.warn
    p.beats != 4 || changed -> (if (p.beats >= 6) "${p.beats}/8" else "${p.beats}/4") to if (changed) Ink.accent else Ink.textSecondary
    p.unsure -> "4/4?" to Ink.muted
    else -> null
}

/** The playing set's beat at flowtime [utc] (the beat counter's numbers), for other screens. Null when nothing plays from the library. */
internal class BeatHere(val pos: org.beachsync.proto.SetBeats.Pos?, val hasGrid: Boolean)

internal fun beatHere(state: BenchState, utc: Long): BeatHere? {
    val s = state.session ?: return null
    val lib = state.library ?: return null
    if (!s.s.library) return null
    val m = s.stream?.manifest ?: return null
    val pos = (utc - m.startNs - m.dMs * 1_000_000L).toDouble() * 48000.0 / 1e9
    val n = Math.floorDiv(Math.floor(pos).toLong(), 48000L)
    val (item, block) = segmentAt(lib.editions, n) ?: return null
    val grid = lib.beats(item.id)
    return BeatHere(grid?.at(block * 48000.0 + (pos - n * 48000.0)), grid != null)
}

/**
 * Flowtime realignment in progress (user, 29 Nov): a slim bar above BAR · BEAT · BPM while a held gap closes, i.e. while
 * [org.beachsync.proto.NudgeControl] slews the stream back onto flowtime by resampling. It reads the one volatile, immutable
 * [org.beachsync.proto.NudgeState] the audio thread also reads; its methods don't allocate. The bar empties as the gap closes.
 * The row's height is always reserved, so nothing below moves when it appears; a paused or zero gap leaves it blank.
 */
@Composable
private fun RealignBar(s: Session, frame: Long) {
    val st = s.nudge.state
    val held = st.heldAt(frame)
    val active = st.closing && held != 0L && st.held0 != 0L
    val left = if (active) (abs(held).toDouble() / abs(st.held0).toDouble()).toFloat().coerceIn(0f, 1f) else 0f
    val caption = if (active) "Realigning " + org.beachsync.proto.fmtSigned(held.toDouble()) else ""
    Row(
        Modifier.fillMaxWidth().height(REALIGN_ROW_DP.dp).padding(horizontal = 4.dp)
            .then(if (active) Modifier.semantics { contentDescription = "Flowtime realignment in progress, ${org.beachsync.proto.fmtDuration(abs(held).toDouble())} left to correct" } else Modifier.clearAndSetSemantics {}),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!active) return@Row
        BasicText(caption, style = Tokens.Text.small.style(Ink.accent).copy(fontSize = 10.sp), maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Canvas(Modifier.weight(1f).height(3.dp)) {
            val y = size.height / 2
            drawLine(Ink.track, Offset(0f, y), Offset(size.width, y), size.height, StrokeCap.Round)
            if (left > 0f) drawLine(Ink.accent, Offset(0f, y), Offset(size.width * left, y), size.height, StrokeCap.Round)
        }
    }
}

private const val REALIGN_ROW_DP = 14
