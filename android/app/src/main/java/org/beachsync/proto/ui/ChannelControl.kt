package org.beachsync.proto.ui

import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.beachsync.proto.NameTag
import org.beachsync.proto.AudioOutput
import org.beachsync.proto.OutputKind
import org.beachsync.proto.Renderer
import org.beachsync.proto.WooferParams
import kotlin.math.log10
import kotlin.math.pow

/**
 * Hand-off 18's pocket guard: the chip ignores touches while the proximity sensor is covered and for 1 s after the app
 * comes back on screen. A screen that's off or locked gets no touches anyway. MainActivity keeps these up to date.
 */
object PocketGuard {
    @Volatile var resumedAt = 0L
    @Volatile var covered = false
    fun blocked() = covered || SystemClock.uptimeMillis() - resumedAt < 1000
}

/** The Undo toast: its line, the channel Undo goes back to (null: no Undo), and whether it offers "Bass settings ›". */
class ChannelToast(val text: String, val prev: Int?, val bassLink: Boolean = false)

/** What the channel control is showing: the tap hint, the picker sheet, the bass settings sheet and the Undo toast. */
class ChannelUi {
    var hint by mutableStateOf(false)
    var hintKey by mutableIntStateOf(0)
    var picker by mutableStateOf(false)
    var bass by mutableStateOf(false)
    var toast by mutableStateOf<ChannelToast?>(null)
    var toastKey by mutableIntStateOf(0)
}

@Composable
fun rememberChannelUi() = remember { ChannelUi() }

private fun channelName(c: Int) = when (c) { Renderer.LEFT -> "Left"; Renderer.RIGHT -> "Right"; Renderer.WOOFER -> "Woofer"; else -> "Stereo" }

/** Hand-off 78: Left and Right are locked on headphones (a wired output counts); Woofer needs a wired or Bluetooth output. */
private fun lrLocked(o: AudioOutput) = o.kind == OutputKind.HEADPHONES
private fun wooferOffered(o: AudioOutput) = o.external

/** The channel actually playing on this output, as the chip and tiles show it. */
private fun shownChannel(c: Int, o: AudioOutput) = when {
    c == Renderer.WOOFER -> if (wooferOffered(o)) c else Renderer.BOTH
    (c == Renderer.LEFT || c == Renderer.RIGHT) && lrLocked(o) -> Renderer.BOTH
    else -> c
}

private const val HOLD_MS = 2000
private const val TICK_MS = 1000L

/**
 * The chip right of the track title (hand-off 78): a plain tap only hints; press and hold for 2 s, from touch-down, opens the picker.
 * A ring fills round it, with a light tick at 1 s and a firmer one when the picker opens. Moving more than 12 dp cancels.
 * [headphones]: Left and Right are locked to Stereo on this output (Woofer may still be picked, so the chip stays live).
 */
@Composable
fun ChannelChip(ui: ChannelUi, channel: Int, headphones: Boolean, compact: Boolean = false) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val shown = if (headphones && (channel == Renderer.LEFT || channel == Renderer.RIGHT)) Renderer.BOTH else channel
    val stereo = shown == Renderer.BOTH
    val col = if (stereo) Ink.text else Ink.accent
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    Row(
        // Compact (hand-off 54): a 26 px pill inside a 44 px touch area.
        Modifier.padding(start = if (compact) 0.dp else 6.dp).height(Tokens.Space.touchTarget.dp)
            .then(if (compact) Modifier.padding(vertical = 9.dp) else Modifier)
            .then(if (shown == Renderer.WOOFER) Modifier.background(Ink.accent.copy(alpha = 0.12f), shape) else Modifier)
            .border(Tokens.Stroke.card.dp, if (stereo) Ink.grid else Ink.accent, shape)
            .semantics {
                contentDescription = "Channel: ${channelName(shown)}. Hold 2 seconds to change."
                customActions = listOf(CustomAccessibilityAction("Change channel") { ui.picker = true; true })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (PocketGuard.blocked()) return@awaitEachGesture
                    val slop = 12.dp.toPx()
                    val fill = scope.launch {
                        progress.snapTo(0f)
                        launch { delay(TICK_MS); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                        // By the clock, not an animation: with the phone's animations off an animation ends at once, and any touch opened the picker.
                        val t0 = withFrameMillis { it }
                        while (progress.value < 1f) progress.snapTo(withFrameMillis { ((it - t0) / HOLD_MS.toFloat()).coerceAtMost(1f) })
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        ui.picker = true
                    }
                    var released = false
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) { released = true; break }
                        if ((c.position - down.position).getDistance() > slop) break
                    }
                    val short = fill.isActive && progress.value < 0.3f
                    fill.cancel()
                    scope.launch { progress.snapTo(0f) }
                    if (released && short) { ui.hint = true; ui.hintKey++ }
                }
            }
            .padding(start = if (compact) 6.dp else 8.dp, end = if (compact) 9.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(if (compact) 20.dp else 26.dp)) {
            val c = center; val w = 1.5.dp.toPx()
            when {
                stereo -> {
                    drawCircle(col, 6.dp.toPx(), Offset(c.x - 3.dp.toPx(), c.y), style = Stroke(w))
                    drawCircle(col, 6.dp.toPx(), Offset(c.x + 3.dp.toPx(), c.y), style = Stroke(w))
                }
                shown == Renderer.WOOFER -> {
                    // A small cone in a box.
                    val h = 7.dp.toPx()
                    drawRoundRect(col, Offset(c.x - h, c.y - h), Size(2 * h, 2 * h), CornerRadius(2.dp.toPx()), style = Stroke(w))
                    drawCircle(col, 4.5.dp.toPx(), c, style = Stroke(w))
                    drawCircle(col, 1.6.dp.toPx(), c)
                }
                else -> drawCircle(col, 7.dp.toPx(), c, style = Stroke(w))
            }
            val p = progress.value
            if (p > 0f) drawArc(Ink.accent, -90f, 360f * p, false, Offset(c.x - 12.dp.toPx(), c.y - 12.dp.toPx()), Size(24.dp.toPx(), 24.dp.toPx()), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        }
        Spacer(Modifier.width(4.dp))
        BasicText(
            when (shown) { Renderer.BOTH -> "STEREO"; Renderer.LEFT -> "L LEFT"; Renderer.RIGHT -> "R RIGHT"; else -> "WOOFER" },
            style = Tokens.Text.badge.style(col).let { if (compact) it.copy(fontSize = 10.5.sp) else it },
        )
    }
}

/** The tap hint, for 2 s, under the title row. */
@Composable
fun ChannelHint(ui: ChannelUi) {
    if (!ui.hint) return
    LaunchedEffect(ui.hintKey) { delay(2000); ui.hint = false }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        BasicText("Hold 2 s to change channel", Modifier.background(Ink.text, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 6.dp), Tokens.Text.small.style(Ink.bg))
    }
}

/**
 * Applies a channel at once (the Renderer crossfades over 150 ms), with the Undo toast. Changes last until the app restarts.
 * Shared by the picker on Now playing and the tiles on Stereo pair.
 */
private fun pickChannel(c: Int, ui: ChannelUi, state: BenchState, actions: BenchActions) {
    ui.picker = false
    val prev = state.channel
    if (c == prev) return
    actions.setChannel(c)
    ui.toast = when (c) {
        Renderer.BOTH -> ChannelToast("Playing in stereo", prev)
        Renderer.WOOFER -> ChannelToast("Playing bass only · below ${state.woofer.crossoverHz} Hz", prev, bassLink = true)
        else -> ChannelToast("Playing ${channelName(c)} only", prev)
    }
    ui.toastKey++
    state.session?.logChannel("Channel changed to ${channelName(c)}" + if (c == Renderer.BOTH) "" else ": until the app restarts")
}

/** The picker sheet, the bass settings sheet and the Undo toast. */
@Composable
fun BoxScope.ChannelOverlays(ui: ChannelUi, state: BenchState, actions: BenchActions) {
    ui.toast?.let { t ->
        LaunchedEffect(ui.toastKey) { delay(6000); ui.toast = null }
        ChannelToastView(t, Modifier.align(Alignment.BottomCenter), bass = { ui.toast = null; ui.bass = true }) {
            ui.toast = null
            val prev = t.prev ?: return@ChannelToastView
            actions.setChannel(prev)
            state.session?.logChannel("Channel back to ${channelName(prev)}")
        }
    }
    if (ui.picker) Sheet({ ui.picker = false }) {
        Named(NameTag.SHEET_PLAYS)
        BasicText("This phone plays", style = Tokens.Text.screenTitle.style())
        ChannelTiles(ui, state, actions)
        BasicText("Left and Right for two phones side by side. Woofer for a phone driving a bass speaker. Back to Stereo when the app restarts.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
    if (ui.bass) Sheet({ ui.bass = false }) { Named(NameTag.SHEET_BASS); BassSettings(state, actions) }
}

/** The four tiles (hand-off 78): Left · Right on top, Stereo · Woofer below. Long-press Woofer for its bass settings. */
@Composable
fun ChannelTiles(ui: ChannelUi, state: BenchState, actions: BenchActions) {
    val out = actions.output()
    val shown = shownChannel(state.channel, out)
    @Composable
    fun RowScope.tile(c: Int) {
        val locked = when (c) {
            Renderer.LEFT, Renderer.RIGHT -> if (lrLocked(out)) "Locked: may be headphones" else null
            Renderer.WOOFER -> if (!wooferOffered(out)) "Needs a speaker plugged in or on Bluetooth" else null
            else -> null
        }
        ChannelTile(
            c, c == shown, locked, Modifier.weight(1f),
            onClick = {
                if (locked != null) { ui.picker = false; ui.toast = ChannelToast(locked, null); ui.toastKey++ }
                else pickChannel(c, ui, state, actions)
            },
            onLongClick = if (c == Renderer.WOOFER && locked == null) ({ ui.picker = false; ui.bass = true }) else null,
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) { tile(Renderer.LEFT); tile(Renderer.RIGHT) }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) { tile(Renderer.BOTH); tile(Renderer.WOOFER) }
    }
}

private fun tileLine(c: Int) = when (c) { Renderer.LEFT -> "left speaker"; Renderer.RIGHT -> "right speaker"; Renderer.WOOFER -> "bass only, for a bass speaker"; else -> "both channels" }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChannelTile(c: Int, on: Boolean, locked: String?, modifier: Modifier, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    val ink = if (on) Ink.accent else Ink.textSecondary
    Column(
        modifier.fillMaxHeight()
            .background(if (on) Ink.accent.copy(alpha = 0.12f) else Ink.bg, shape)
            .border(if (on) 1.5.dp else Tokens.Stroke.card.dp, if (on) Ink.accent else Ink.grid, shape)
            .combinedClickable(role = Role.Button, onLongClickLabel = if (onLongClick != null) "Bass settings" else null, onLongClick = onLongClick, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = "${channelName(c)}, ${tileLine(c)}" + (locked?.let { ", $it" } ?: "") + if (on) ", selected" else ""
                selected = on
                role = Role.Button
                if (onLongClick != null) customActions = listOf(CustomAccessibilityAction("Bass settings") { onLongClick(); true })
            }
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val dim = if (locked != null) Modifier.alpha(0.45f) else Modifier
        Pictogram(c, ink, dim.fillMaxWidth().widthIn(max = 120.dp).aspectRatio(120f / 72f))
        BasicText(channelName(c), dim, Tokens.Text.bodyStrong.style(if (on) Ink.text else Ink.text))
        BasicText(tileLine(c), dim, Tokens.Text.small.style(Ink.textSecondary).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
        if (locked != null) BasicText(locked, style = Tokens.Text.small.style(Ink.warn).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
    }
}

/** The 120×72 dp line drawings (hand-off 78): stroke only, 1.8 dp, no fill except the cone centre. */
@Composable
fun Pictogram(c: Int, ink: Color, modifier: Modifier) {
    Canvas(modifier) {
        val u = size.width / 120f   // drawn on a 120×72 grid
        val sw = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round)
        val dashed = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
        when (c) {
            Renderer.WOOFER -> woofer(ink, u, sw)
            else -> {
                val leftOn = c != Renderer.RIGHT
                val rightOn = c != Renderer.LEFT
                speaker(36f, u, ink, if (leftOn) sw else dashed, filled = leftOn)
                speaker(84f, u, ink, if (rightOn) sw else dashed, filled = rightOn)
                if (leftOn) waves(36f, u, ink, sw, toRight = true)
                if (rightOn) waves(84f, u, ink, sw, toRight = false)
                monoText("L", 36f * u, 69f * u, 8f, ink, Paint.Align.CENTER)
                monoText("R", 84f * u, 69f * u, 8f, ink, Paint.Align.CENTER)
            }
        }
    }
}

private fun DrawScope.speaker(cx: Float, u: Float, ink: Color, st: Stroke, filled: Boolean) {
    drawRoundRect(ink, Offset((cx - 12f) * u, 8f * u), Size(24f * u, 52f * u), CornerRadius(3f * u), style = st)
    drawCircle(ink, 4f * u, Offset(cx * u, 19f * u), style = st)
    drawCircle(ink, 8.5f * u, Offset(cx * u, 40f * u), style = st)
    if (filled) drawCircle(ink, 2.6f * u, Offset(cx * u, 40f * u)) else drawCircle(ink, 2.6f * u, Offset(cx * u, 40f * u), style = st)
}

private fun DrawScope.waves(cx: Float, u: Float, ink: Color, st: Stroke, toRight: Boolean) {
    for (r in floatArrayOf(16f, 21f)) {
        val start = if (toRight) -35f else 145f
        drawArc(ink, start, 70f, false, Offset((cx - r) * u, (40f - r) * u), Size(2 * r * u, 2 * r * u), style = st)
    }
}

private fun DrawScope.woofer(ink: Color, u: Float, st: Stroke) {
    val cx = 60f; val cy = 35f
    drawRoundRect(ink, Offset((cx - 25f) * u, (cy - 25f) * u), Size(50f * u, 50f * u), CornerRadius(5f * u), style = st)
    drawCircle(ink, 19f * u, Offset(cx * u, cy * u), style = st)        // surround
    drawCircle(ink, 13f * u, Offset(cx * u, cy * u), style = st)        // cone
    drawCircle(ink, 5f * u, Offset(cx * u, cy * u))                     // dust cap
    drawCircle(ink, 1.6f * u, Offset((cx - 20f) * u, (cy + 20f) * u))   // ports
    drawCircle(ink, 1.6f * u, Offset((cx + 20f) * u, (cy + 20f) * u))
    for (r in floatArrayOf(31f, 36f)) {
        drawArc(ink, -25f, 50f, false, Offset((cx - r) * u, (cy - r) * u), Size(2 * r * u, 2 * r * u), style = st)
        drawArc(ink, 155f, 50f, false, Offset((cx - r) * u, (cy - r) * u), Size(2 * r * u, 2 * r * u), style = st)
    }
}

@Composable
private fun ChannelToastView(t: ChannelToast, modifier: Modifier, bass: () -> Unit, undo: () -> Unit) {
    Row(
        modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).background(Ink.text, RoundedCornerShape(14.dp)).heightIn(min = 52.dp).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(t.text, style = Tokens.Text.bodyStrong.style(Ink.bg))
            if (t.bassLink) BasicText("Bass settings ›", Modifier.heightIn(min = 32.dp).clickable(role = Role.Button, onClick = bass).wrapContentHeight(), Tokens.Text.small.style(Ink.bg.copy(alpha = 0.75f)))
        }
        if (t.prev != null) BasicText("Undo", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = undo).padding(horizontal = 12.dp).wrapContentHeight(), Tokens.Text.bodyStrong.style(Ink.bg).copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline))
    }
}

/** Woofer · bass settings (hand-off 78 §5): crossover, bass level and polarity. Saved; a run glides to them at once. */
@Composable
fun ColumnScope.BassSettings(state: BenchState, actions: BenchActions) {
    val p = state.woofer
    val out = actions.output()
    BasicText("Woofer · bass settings", style = Tokens.Text.screenTitle.style())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Pictogram(Renderer.WOOFER, Ink.accent, Modifier.width(80.dp).aspectRatio(120f / 72f))
        BasicText("This phone plays only the low end, both channels mixed to one, for a bass speaker on its cable or Bluetooth.", Modifier.weight(1f), Tokens.Text.body.style(Ink.textSecondary))
    }
    ResponseCurve(p.crossoverHz, p.levelDb)
    BasicText("CROSSOVER", style = Tokens.Text.cardLabel.style())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (hz in WooferParams.CROSSOVERS) {
            val on = hz == p.crossoverHz
            val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
            BasicText(
                "$hz Hz",
                Modifier.heightIn(min = Tokens.Space.touchTarget.dp).background(if (on) Ink.accent else Color.Transparent, shape).border(Tokens.Stroke.card.dp, if (on) Ink.accent else Ink.grid, shape)
                    .clickable(role = Role.RadioButton) { if (!on) actions.setWoofer(p.with(crossoverHz = hz)) }
                    .semantics { selected = on }
                    .padding(horizontal = 12.dp).wrapContentHeight(),
                Tokens.Text.valueSmall.style(if (on) Ink.onAccent else Ink.text),
            )
        }
    }
    BasicText("Match the bass speaker: small portable 150 Hz, a real subwoofer 80–100 Hz.", style = Tokens.Text.small.style(Ink.textSecondary))
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicText("BASS LEVEL", Modifier.weight(1f), Tokens.Text.cardLabel.style())
        BasicText(dbText(p.levelDb), style = Tokens.Text.valueSmall.style())
    }
    StepSlider(
        "Bass level", WooferParams.MAX_DB - WooferParams.MIN_DB + 1, p.levelDb - WooferParams.MIN_DB,
        { actions.setWoofer(p.with(levelDb = it + WooferParams.MIN_DB)) },
        listOf(0 to "-12 dB", WooferParams.MAX_DB - WooferParams.MIN_DB to "+6 dB"),
        { dbText(it + WooferParams.MIN_DB) },
    )
    BasicText("0 dB = the music's own bass. A limiter stops it clipping.", style = Tokens.Text.small.style(Ink.textSecondary))
    Row(
        Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Switch) { actions.setWoofer(p.with(flip = !p.flip)) }
            .semantics { toggleableState = ToggleableState(p.flip) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            BasicText("Flip polarity", style = Tokens.Text.bodyStrong.style())
            BasicText("Try it if the bass gets thinner next to the other speakers", style = Tokens.Text.small.style(Ink.textSecondary))
        }
        SatellitesSwitch(p.flip)
    }
    // A Bluetooth speaker's delay isn't known until Headphone lag is measured for it.
    if (out.route.startsWith("Bluetooth") && actions.savedCalibration(out) == null)
        BasicText("Bluetooth adds ~180 ms; set it in Headphone lag", style = Tokens.Text.small.style(Ink.warn))
}

private fun dbText(db: Int) = if (db > 0) "+$db dB" else "$db dB"

/** The LR4 low-pass's response with the bass level, on a log axis from 20 Hz to 20 kHz, with the crossover marked. */
@Composable
private fun ResponseCurve(fc: Int, levelDb: Int) {
    val accent = Ink.accent
    Canvas(Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = "Response: flat below $fc Hz, falling away above"; stateDescription = "$fc Hz" }) {
        val pad = 4.dp.toPx(); val top = 6.dp.toPx(); val bottom = size.height - 22.dp.toPx()
        val w = size.width - 2 * pad
        val lo = log10(20.0); val hi = log10(20000.0)
        fun x(f: Double) = pad + (w * (log10(f) - lo) / (hi - lo)).toFloat()
        val dbTop = 8.0; val dbBottom = -36.0
        fun y(db: Double) = top + ((dbTop - db.coerceIn(dbBottom, dbTop)) / (dbTop - dbBottom) * (bottom - top)).toFloat()
        for (g in doubleArrayOf(100.0, 1000.0, 10000.0)) drawLine(Ink.grid, Offset(x(g), top), Offset(x(g), bottom), 1.dp.toPx())
        drawLine(Ink.grid, Offset(pad, y(0.0)), Offset(pad + w, y(0.0)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
        val path = Path()
        val steps = 120
        for (i in 0..steps) {
            val f = 10.0.pow(lo + (hi - lo) * i / steps)
            val db = 20 * log10(1.0 / (1.0 + (f / fc).pow(4))) + levelDb
            if (i == 0) path.moveTo(x(f), y(db)) else path.lineTo(x(f), y(db))
        }
        drawPath(path, accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        drawLine(accent, Offset(x(fc.toDouble()), top), Offset(x(fc.toDouble()), bottom), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)))
        monoText("kick, sub, bass line", pad + 2.dp.toPx(), bottom - 4.dp.toPx(), 9f, Ink.text, Paint.Align.LEFT)
        monoText("voices, hats: other speakers", pad + w, bottom - 4.dp.toPx(), 9f, Ink.muted, Paint.Align.RIGHT)
        val ly = size.height - 6.dp.toPx()
        monoText("20", pad, ly, 9f, Ink.muted, Paint.Align.LEFT)
        monoText("$fc Hz", x(fc.toDouble()), ly, 9f, accent, Paint.Align.CENTER)
        monoText("1 k", x(1000.0), ly, 9f, Ink.muted, Paint.Align.CENTER)
        monoText("10 k", x(10000.0), ly, 9f, Ink.muted, Paint.Align.CENTER)
    }
}
