package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.beachsync.proto.NameTag
import org.beachsync.proto.EqBand
import org.beachsync.proto.Woofer
import org.beachsync.proto.WooferParams
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Bass equaliser (6 Dec 2026): the Woofer channel's presets, filters, equaliser, loudness, protection and limiter, with an A/B switch
 * to the classic chain and the speaker guard. Saved with the Woofer settings, kept through the reboot reset. Not from a design hand-off
 * yet: plain layout from the existing parts, for Claude Desktop to restyle.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BassEqScreen(state: BenchState, actions: BenchActions, back: () -> Unit) {
    Named(NameTag.EQUALISER)
    val p = state.woofer
    fun set(n: WooferParams) = actions.setWoofer(n)
    fun edit(n: WooferParams) = set(n.copy(preset = WooferParams.CUSTOM))
    Column(
        Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(top = Tokens.Space.screenPaddingTop.dp, start = Tokens.Space.screenPaddingSide.dp, end = Tokens.Space.screenPaddingSide.dp, bottom = Tokens.Space.screenPaddingBottom.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ScreenHeader("Bass equaliser", back)
        BasicText("For a phone playing Woofer into a speaker. Pick the preset closest to the speaker, then adjust. Changes play at once.", style = Tokens.Text.body.style(Ink.textSecondary))
        ClipLight(state)
        Card(NameTag.IN_EQUALISER_PRESET) {
            BasicText("PRESET", style = Tokens.Text.cardLabel.style())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (pr in WooferParams.PRESETS) Chip(pr.preset, p.preset == pr.preset, "${pr.preset} preset. ${WooferParams.describe(pr.preset)}") { set(pr.copy(flip = p.flip, guard = p.guard)) }
                if (p.preset == WooferParams.CUSTOM) Chip(WooferParams.CUSTOM, true) {}
            }
            BasicText(p.preset, style = Tokens.Text.bodyStrong.style())
            BasicText(WooferParams.describe(p.preset), style = Tokens.Text.small.style(Ink.textSecondary))
            Switch("A/B: classic chain", "On plays the original filter and limiter, to compare", p.bypass) { set(p.copy(bypass = !p.bypass)) }
        }
        QuickCompare(p, ::set)
        Card(NameTag.IN_EQUALISER_CURVE) { Curve(p) }
        Card(NameTag.IN_EQUALISER_FILTERS) {
            BasicText("FILTERS", style = Tokens.Text.cardLabel.style())
            Stepper("High-pass (protects the speaker)", HP, p.hpHz, { if (it == 0) "Off" else "$it Hz" }) { edit(p.copy(hpHz = it)) }
            Chips("High-pass slope", listOf(12, 24), p.hpSlope, { "$it dB/oct" }) { edit(p.copy(hpSlope = it)) }
            BasicText("Cuts what the speaker can't play, so it doesn't strain. Small portable speakers: 60–70 Hz.", style = Tokens.Text.small.style(Ink.textSecondary))
            Stepper("Crossover (low-pass)", XO, p.crossoverHz, { "$it Hz" }) { edit(p.copy(crossoverHz = it)) }
            Chips("Low-pass slope", WooferParams.SLOPES_LP.toList(), p.lpSlope, { "$it dB/oct" }) { edit(p.copy(lpSlope = it)) }
        }
        LowMidCard(p, ::set, ::edit)
        Card(NameTag.IN_EQUALISER_BANDS) {
            BasicText("EQUALISER", style = Tokens.Text.cardLabel.style())
            for (b in 0 until 4) Band(b, p.bands[b]) { nb -> edit(p.copy(bands = p.bands.toMutableList().also { it[b] = nb })) }
        }
        Card(NameTag.IN_EQUALISER_VOLUME_AND_LOUDNESS) {
            BasicText("VOLUME AND LOUDNESS", style = Tokens.Text.cardLabel.style())
            Stepper("Bass level", (WooferParams.MIN_DB..WooferParams.MAX_DB).toList(), p.levelDb, ::db) { edit(p.copy(levelDb = it)) }
            Stepper("Loudness at low volume", (0..12).toList(), p.loudnessDb, { if (it == 0) "Off" else "up to +$it dB" }) { edit(p.copy(loudnessDb = it)) }
            BasicText("Ears hear less bass when it's quiet, so this adds low end as the volume goes down.", style = Tokens.Text.small.style(Ink.textSecondary))
            Stepper("Protection at high volume", (0..12).toList(), p.protectDb, { if (it == 0) "Off" else "up to -$it dB" }) { edit(p.copy(protectDb = it)) }
            BasicText("Turns the bass down above half volume, where a speaker starts to distort.", style = Tokens.Text.small.style(Ink.textSecondary))
            Stepper("Harmonic bass", (0..100 step 10).toList(), p.harmonics, { if (it == 0) "Off" else "$it%" }) { edit(p.copy(harmonics = it)) }
            BasicText("Adds overtones of the deepest notes, so a small speaker sounds deeper than it can play.", style = Tokens.Text.small.style(Ink.textSecondary))
        }
        Card(NameTag.IN_EQUALISER_LIMITER) {
            BasicText("LIMITER", style = Tokens.Text.cardLabel.style())
            Stepper("Ceiling", listOf(-1, -2, -3, -4, -5, -6), p.ceilingDb.roundToInt(), { "$it dBFS" }) { edit(p.copy(ceilingDb = it.toDouble())) }
            Stepper("Soft knee", (0..12 step 2).toList(), p.kneeDb.roundToInt(), { if (it == 0) "Hard" else "$it dB" }) { edit(p.copy(kneeDb = it.toDouble())) }
            BasicText("Headroom below full scale leaves room for Bluetooth coding; the knee makes the limiter ease in.", style = Tokens.Text.small.style(Ink.textSecondary))
        }
        Card(NameTag.IN_EQUALISER_SPEAKER_GUARD) {
            Switch("Speaker guard", "If the speaker disconnects in Woofer mode, mute, then set the volume to 20%", p.guard) { set(p.copy(guard = !p.guard)) }
            Switch("Flip polarity", "Try it if the bass gets thinner next to the other speakers", p.flip) { set(p.copy(flip = !p.flip)) }
            BasicText("Delay through this chain: ${"%.1f".format(java.util.Locale.ROOT, remember(p) { Woofer.delayMs(p) })} ms, made up for automatically.", style = Tokens.Text.small.style(Ink.textSecondary))
        }
    }
}

/** Low-mid / rumble (6 Dec 2026): a second band, about 120-400 Hz, mixed into this phone's bass. Plain layout, for Claude Desktop to restyle. */
@Composable
private fun LowMidCard(p: WooferParams, set: (WooferParams) -> Unit, edit: (WooferParams) -> Unit) {
    Card(NameTag.IN_EQUALISER_LOW_MID) {
        BasicText("LOW-MID / RUMBLE", style = Tokens.Text.cardLabel.style())
        Switch("Low-mid / rumble", "Also plays the kick body, rumble and bass-line notes above the crossover, for a fuller surround feel", p.lmOn) { edit(p.copy(lmOn = !p.lmOn)) }
        if (p.lmOn) {
            Switch("A/B: low-mid muted", "On mutes only this band, to compare. The settings are kept.", p.lmAb) { set(p.copy(lmAb = !p.lmAb)) }
            Stepper("Low-mid level", (WooferParams.MIN_DB..WooferParams.MAX_DB).toList(), p.lmDb, ::db) { edit(p.copy(lmDb = it)) }
            Stepper("Low edge", LM_LO, p.lmLoHz, { "$it Hz" }) { edit(p.copy(lmLoHz = it, lmHiHz = maxOf(p.lmHiHz, it + 50))) }
            Stepper("High edge", LM_HI, p.lmHiHz, { "$it Hz" }) { edit(p.copy(lmHiHz = it, lmLoHz = minOf(p.lmLoHz, it - 50))) }
            BasicText("Set the low edge to the crossover (${p.crossoverHz} Hz) for the smoothest join. The high edge stays at least 50 Hz above it.", style = Tokens.Text.small.style(Ink.textSecondary))
            Chips("Edge slope", listOf(12, 24), p.lmSlope, { "$it dB/oct" }) { edit(p.copy(lmSlope = it)) }
            Stepper("Punch", (0..100 step 10).toList(), p.lmPunch, { if (it == 0) "Off" else "$it%" }) { edit(p.copy(lmPunch = it)) }
            BasicText("Lifts the start of each kick in this band by up to 6 dB. Steady rumble is left alone.", style = Tokens.Text.small.style(Ink.textSecondary))
            Switch("Auto-protect", "Turns this band down when the limiter is working, and by up to 6 dB above half volume", p.lmAuto) { edit(p.copy(lmAuto = !p.lmAuto)) }
            BasicText("The band stays mono, like the rest of the bass, and is timed to match the other phones.", style = Tokens.Text.small.style(Ink.textSecondary))
        }
    }
}

private val LM_LO = (WooferParams.LM_LO_MIN..WooferParams.LM_LO_MAX step 10).toList()
private val LM_HI = (WooferParams.LM_HI_MIN..WooferParams.LM_HI_MAX step 25).toList()

private val HP = listOf(0, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 80, 90, 100, 120)
private val XO = listOf(60, 70, 80, 90, 100, 110, 120, 135, 150, 175, 200)
private val BAND_HZ = listOf(30, 35, 40, 45, 50, 55, 60, 70, 80, 90, 100, 120, 150, 180, 220)
private val BAND_DB = (-9..9).toList()
private val BAND_Q = listOf(0.5, 0.7, 1.0, 1.4, 2.0, 3.0, 4.0)

private const val F_TOP = 1000.0

private fun db(v: Int) = if (v > 0) "+$v dB" else "$v dB"

/**
 * Quick compare (6 Dec 2026), for flipping while listening: Previous / Next steps through the presets, and two slots, A and B, hold
 * whole settings (a preset or Custom). "Set A" / "Set B" store what plays now; one tap on "Play A ⇄ B" swaps to the other slot.
 * The slots live for the screen's lifetime (saved across rotation as encoded settings), not in the prefs. Plain layout, for Claude
 * Desktop to restyle.
 */
@Composable
private fun QuickCompare(p: WooferParams, set: (WooferParams) -> Unit) {
    var a by rememberSaveable { mutableStateOf(WooferParams.SMALL.encode()) }
    var b by rememberSaveable { mutableStateOf(WooferParams.TIGHT.encode()) }
    var playingB by rememberSaveable { mutableStateOf(false) }
    val pa = WooferParams.decode(a) ?: WooferParams.SMALL
    val pb = WooferParams.decode(b) ?: WooferParams.TIGHT
    fun play(n: WooferParams) = set(n.copy(flip = p.flip, guard = p.guard))
    Card(NameTag.IN_EQUALISER_QUICK_COMPARE) {
        BasicText("QUICK COMPARE", style = Tokens.Text.cardLabel.style())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "Previous preset: ${WooferParams.stepPreset(p.preset, -1).preset}" }) {
                PillButton("‹ Previous", false) { play(WooferParams.stepPreset(p.preset, -1)) }
            }
            Box(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "Next preset: ${WooferParams.stepPreset(p.preset, 1).preset}" }) {
                PillButton("Next ›", false) { play(WooferParams.stepPreset(p.preset, 1)) }
            }
        }
        val now = if (playingB) "B" else "A"
        Box(Modifier.semantics(mergeDescendants = true) { contentDescription = "Swap A and B. Now: $now, ${if (playingB) pb.preset else pa.preset}. Tap to play ${if (playingB) "A, ${pa.preset}" else "B, ${pb.preset}"}" }) {
            PillButton("Play ${if (playingB) "A" else "B"}  ⇄  (now $now)", true) { playingB = !playingB; play(if (playingB) pb else pa) }
        }
        BasicText("A: ${pa.preset}   ·   B: ${pb.preset}", style = Tokens.Text.bodyStrong.style())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "Set A to what plays now, ${p.preset}" }) { PillButton("Set A = this", false) { a = p.copy(bypass = false).encode(); playingB = false } }
            Box(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "Set B to what plays now, ${p.preset}" }) { PillButton("Set B = this", false) { b = p.copy(bypass = false).encode(); playingB = true } }
        }
        BasicText("Pick a preset (or adjust one), tap Set A; pick another, tap Set B; then one tap on the swap button flips between them.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

/** The limiter's work, from the Renderer's last chunk: a clip light without touching the audio thread. */
@Composable
private fun ClipLight(state: BenchState) {
    var cut by remember { mutableStateOf(0.0) }
    var peak by remember { mutableStateOf(0.0) }
    LaunchedEffect(Unit) {
        while (true) {
            val g = state.session?.renderer?.wooferGain ?: 1.0
            val c = -20 * log10(g.coerceAtLeast(1e-6))
            cut = c
            peak = if (c > peak) c else peak * 0.9
            delay(200)
        }
    }
    val running = state.session != null
    val (text, colour) = when {
        !running -> "Limiter idle (not playing)" to Ink.muted
        peak < 0.5 -> "Limiter: not working" to Ink.textSecondary
        peak < 3 -> "Limiter: light, -${"%.1f".format(java.util.Locale.ROOT, peak)} dB" to Ink.accent
        else -> "Limiter: busy, -${"%.1f".format(java.util.Locale.ROOT, peak)} dB: turn the bass or volume down" to Ink.warn
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.padding(4.dp).height(12.dp).fillMaxWidth(0.04f)) { drawCircle(colour) }
        BasicText(text, style = Tokens.Text.small.style(colour))
    }
}

@Composable
private fun Curve(p: WooferParams) {
    fun freq(i: Int) = 20.0 * 10.0.pow(i / 80.0 * log10(F_TOP / 20.0))
    val pts = remember(p) { (0..80).map { i -> freq(i) to Woofer.responseDb(p, freq(i), 0.5f) } }
    val low = remember(p) { (0..80).map { i -> freq(i) to Woofer.responseDb(p, freq(i), 0.15f) } }
    val band = remember(p) { if (!p.lmOn || p.bypass || p.lmAb) emptyList() else (0..80).map { i -> freq(i) to Woofer.lowMidDb(p, freq(i), 0.5f) } }
    val accent = Ink.accent; val faint = Ink.muted; val grid = Ink.grid; val cyan = Ink.cyan
    BasicText("RESPONSE 20–1000 Hz", style = Tokens.Text.cardLabel.style())
    Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "Bass response, solid at half volume, dashed at low volume" + if (band.isEmpty()) "" else ", low-mid band alone dotted" }) {
        val top = 4.dp.toPx(); val bottom = size.height - 4.dp.toPx()
        fun x(f: Double) = (size.width * log10(f / 20.0) / log10(F_TOP / 20.0)).toFloat()
        fun y(d: Double) = top + ((12.0 - d.coerceIn(-30.0, 12.0)) / 42.0 * (bottom - top)).toFloat()
        for (g in listOf(50.0, 100.0, 200.0, 500.0)) drawLine(grid, Offset(x(g), top), Offset(x(g), bottom), 1.dp.toPx())
        drawLine(grid, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1.dp.toPx())
        fun path(list: List<Pair<Double, Double>>) = Path().apply { list.forEachIndexed { i, (f, d) -> if (i == 0) moveTo(x(f), y(d)) else lineTo(x(f), y(d)) } }
        drawPath(path(low), faint, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))))
        if (band.isNotEmpty()) drawPath(path(band), cyan, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 4f))))
        drawPath(path(pts), accent, style = Stroke(2.dp.toPx()))
    }
    BasicText("Grid at 50, 100, 200, 500 Hz and 0 dB. Solid: half volume. Dashed: low volume, with loudness." + if (band.isEmpty()) "" else " Dotted: the low-mid band alone.", style = Tokens.Text.small.style(Ink.textSecondary))
}

@Composable
private fun Band(i: Int, b: EqBand, change: (EqBand) -> Unit) {
    BasicText(if (i == 0) "Low shelf" else "Band $i", style = Tokens.Text.bodyStrong.style())
    Stepper("Frequency", BAND_HZ, BAND_HZ.minBy { kotlin.math.abs(it - b.hz) }, { "$it Hz" }) { change(EqBand(it, b.db, b.q)) }
    Stepper("Gain", BAND_DB, b.db.roundToInt(), { if (it == 0) "Off" else db(it) }) { change(EqBand(b.hz, it.toDouble(), b.q)) }
    if (i > 0) Stepper("Width (Q)", BAND_Q.indices.toList(), BAND_Q.indices.minBy { kotlin.math.abs(BAND_Q[it] - b.q) }, { "Q ${BAND_Q[it]}" }) { change(EqBand(b.hz, b.db, BAND_Q[it])) }
}

/** A labelled slider over a list of values. */
@Composable
private fun Stepper(name: String, values: List<Int>, value: Int, text: (Int) -> String, change: (Int) -> Unit) {
    val idx = values.indexOf(value).let { if (it >= 0) it else values.indices.minBy { kotlin.math.abs(values[it] - value) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicText(name, Modifier.weight(1f), Tokens.Text.small.style(Ink.text))
        BasicText(text(values[idx]), style = Tokens.Text.valueSmall.style())
    }
    StepSlider(name, values.size, idx, { change(values[it]) }, listOf(0 to text(values.first()), values.size - 1 to text(values.last())), { text(values[it]) })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(name: String, values: List<Int>, value: Int, text: (Int) -> String, change: (Int) -> Unit) {
    BasicText(name, style = Tokens.Text.small.style(Ink.text))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (v in values) Chip(text(v), v == value) { change(v) } }
}

@Composable
private fun Chip(text: String, on: Boolean, spoken: String? = null, click: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    BasicText(
        if (on) "✓ $text" else text,
        Modifier.heightIn(min = Tokens.Space.touchTarget.dp).background(if (on) Ink.accent else Color.Transparent, shape).border(Tokens.Stroke.card.dp, if (on) Ink.accent else Ink.grid, shape)
            .clickable(role = Role.RadioButton, onClick = click).semantics { selected = on; if (spoken != null) contentDescription = spoken }.padding(horizontal = 12.dp).wrapContentHeight(),
        Tokens.Text.valueSmall.style(if (on) Ink.onAccent else Ink.text),
    )
}

@Composable
private fun Switch(title: String, detail: String, on: Boolean, toggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Switch, onClick = toggle).semantics { toggleableState = ToggleableState(on) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            BasicText(title, style = Tokens.Text.bodyStrong.style())
            BasicText(detail, style = Tokens.Text.small.style(Ink.textSecondary))
        }
        SatellitesSwitch(on)
    }
}
