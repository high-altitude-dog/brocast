package org.beachsync.proto.ui.look

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * What this phone plays, the bass speaker and its equaliser in the new look (hand-off 103 §3). Every setting of the tuned pages is here (StereoScreen.kt, ChannelControl.kt, BassEqScreen.kt),
 * and they change the same WooferParams, so both looks always show the same sound.
 */

private fun db(v: Int) = if (v > 0) "+$v dB" else if (v < 0) "−${-v} dB" else "0 dB"
private fun nearest(list: List<Int>, v: Int) = list.indices.minBy { abs(list[it] - v) }

// -- This phone plays --

@Composable
internal fun LookPlays(state: BenchState, actions: BenchActions, bass: () -> Unit, back: () -> Unit) {
    Named(NameTag.PLAYS_V3)
    rememberTick(1000L).value
    val o = actions.output(); val sides = o.kind != OutputKind.HEADPHONES; val woofer = o.external
    // What it plays on this output: a side only from a speaker, the bass only into one.
    val shown = when (state.channel) { Renderer.WOOFER -> if (woofer) Renderer.WOOFER else Renderer.BOTH; Renderer.LEFT, Renderer.RIGHT -> if (sides) state.channel else Renderer.BOTH; else -> Renderer.BOTH }
    fun pick(c: Int, name: String) { if (c != state.channel) { actions.setChannel(c); state.session?.logChannel("Channel changed to $name" + if (c == Renderer.BOTH) "" else ": until the app restarts") } }
    LookPage("This phone plays", back) {
        Column(Modifier.selectableGroup()) {
            Side("Left", if (sides) "The left speaker of a pair" else "Not on headphones: you’d hear one side", shown == Renderer.LEFT, sides) { pick(Renderer.LEFT, "Left") }
            Side("Right", if (sides) "The right speaker of a pair" else "Not on headphones: you’d hear one side", shown == Renderer.RIGHT, sides) { pick(Renderer.RIGHT, "Right") }
            Side("Woofer", if (woofer) "Only the bass, for a bass speaker" else "Needs a speaker plugged in or on Bluetooth", shown == Renderer.WOOFER, woofer) { pick(Renderer.WOOFER, "Woofer") }
            Side("Both", "Everything, on its own", shown == Renderer.BOTH, true) { pick(Renderer.BOTH, "Stereo") }
        }
        LookText((if (state.session != null) "It changes at once, while the music plays" else "It counts from the next play") + ", and goes back to Both when you restart the app. No pairing: every phone keeps to the same clock.", Modifier.padding(top = 14.dp))
        LookGroup("Setting up a pair")
        LookRow("Apart", "Same height, facing you", figure = "1 to 2 m")
        LookRow("The same model matches best", "Otherwise measure each phone’s speaker first", whatLines = 2)
        LookRow("Bass speaker", "${state.woofer.crossoverHz} Hz and below, ${db(state.woofer.levelDb)}", onClick = bass)
    }
}

/** One choice, large, with a dot before it. */
@Composable
private fun Side(name: String, what: String, on: Boolean, can: Boolean, pick: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(on, can, Role.RadioButton, pick).heightIn(min = 66.dp).padding(vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (can) Dot(on, 12.dp) else Spacer(Modifier.size(12.dp))
        Column { BasicText(name, style = large(L.head, 34f, if (on) Ink.text else Ink.muted)); BasicText(what, style = whatStyle.copy(color = if (can) whatStyle.color else Ink.muted)) }
    }

// -- Bass speaker --

private val CROSS = listOf(60, 70, 80, 90, 100, 110, 120, 135, 150, 175, 200)
private val LEVELS = (WooferParams.MIN_DB..WooferParams.MAX_DB).toList()

@Composable
internal fun LookBassSpeaker(state: BenchState, actions: BenchActions, equaliser: () -> Unit, back: () -> Unit) {
    Named(NameTag.BASS_V3)
    rememberTick(1000L).value
    val p = state.woofer; val o = actions.output(); fun set(n: WooferParams) = actions.setWoofer(n)
    LookPage("Bass speaker", back) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) { BasicText("${p.crossoverHz} Hz", Modifier.alignByBaseline().offset(x = (-3).dp), large(L.figure)); BasicText("and below", Modifier.alignByBaseline(), nameStyle) }
        LookText(if (state.channel == Renderer.WOOFER && o.external) "This phone plays only the bass, both sides together." else "What this phone would play as Woofer: only the bass, both sides together.", Modifier.padding(top = 4.dp, bottom = 10.dp))
        LookCurve(p)
        LookSlider("Crossover", "${p.crossoverHz} Hz", nearest(CROSS, p.crossoverHz), CROSS.size, "60 Hz", "200 Hz", "A small portable speaker 150, a real subwoofer 80 to 100") { set(p.with(crossoverHz = CROSS[it])) }
        LookSlider("Level", db(p.levelDb), p.levelDb - WooferParams.MIN_DB, LEVELS.size, db(WooferParams.MIN_DB), db(WooferParams.MAX_DB), "At 0 it’s the music’s own bass. A limiter stops it clipping") { set(p.with(levelDb = LEVELS[it])) }
        LookSwitch("Flip it over", "Try it if the bass gets thinner beside the others", p.flip) { set(p.copy(flip = it)) }
        LookSwitch("Guard the speaker", "If it disconnects: silence, then 20 % volume", p.guard) { set(p.copy(guard = it)) }
        LookRow("Equaliser", "Presets, bands, limiter", word = if (p.bypass) "off" else p.preset, onClick = equaliser)
        LookRow("Delay", "Made up for by itself", figure = "%.1f ms".format(Locale.ROOT, remember(p) { Woofer.delayMs(p) }))
        if (o.route.startsWith("Bluetooth") && actions.savedCalibration(o) == null) LookText("Bluetooth adds about a fifth of a second. Measure this speaker in Calibration.", Modifier.padding(top = 8.dp), Ink.warn)
    }
}

/** The filter's own curve, 20 to 1,000 Hz: solid at half the volume, dashed when it's quiet; the low middle on its own is dotted. */
@Composable
private fun LookCurve(p: WooferParams) {
    val top = 1000.0; fun hz(i: Int) = 20.0 * 10.0.pow(i / 80.0 * log10(top / 20.0))
    val half = remember(p) { (0..80).map { Woofer.responseDb(p, hz(it), 0.5f) } }; val quiet = remember(p) { (0..80).map { Woofer.responseDb(p, hz(it), 0.15f) } }
    val band = remember(p) { if (!p.lmOn || p.bypass || p.lmAb) emptyList() else (0..80).map { Woofer.lowMidDb(p, hz(it), 0.5f) } }
    Canvas(Modifier.fillMaxWidth().height(116.dp).semantics { contentDescription = "What gets through: all of it below ${p.crossoverHz} Hz, less and less above" }) {
        fun y(d: Double) = 4.dp.toPx() + ((12.0 - d.coerceIn(-30.0, 12.0)) / 42.0 * (size.height - 8.dp.toPx())).toFloat()
        fun path(v: List<Double>) = Path().apply { v.forEachIndexed { i, d -> val x = size.width * i / 80f; if (i == 0) moveTo(x, y(d)) else lineTo(x, y(d)) } }
        drawLine(Color(LookTokens.Colors.sliderLine), Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1.dp.toPx())
        if (quiet != half) drawPath(path(quiet), Ink.muted, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
        if (band.isNotEmpty()) drawPath(path(band), Ink.textSecondary, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 6f))))
        drawPath(path(half), Ink.accent, style = Stroke(2.dp.toPx()))
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) { BasicText("20 Hz", Modifier.weight(1f), whatStyle); BasicText("140", Modifier.weight(1f), whatStyle.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center)); BasicText("1 kHz", Modifier.weight(1f), whatStyle.copy(textAlign = androidx.compose.ui.text.style.TextAlign.End)) }
}

// -- Equaliser --

private val HP = listOf(0, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 80, 90, 100, 120)
private val BAND_HZ = listOf(30, 35, 40, 45, 50, 55, 60, 70, 80, 90, 100, 120, 150, 180, 220)
private val BAND_Q = listOf(0.5, 0.7, 1.0, 1.4, 2.0, 3.0, 4.0)
private val LM_LO = (WooferParams.LM_LO_MIN..WooferParams.LM_LO_MAX step 10).toList()
private val LM_HI = (WooferParams.LM_HI_MIN..WooferParams.LM_HI_MAX step 25).toList()
private const val GAIN = 9   // a band goes this far up and down, dB

@Composable
internal fun LookEqualiser(state: BenchState, actions: BenchActions, back: () -> Unit) {
    Named(NameTag.EQUALISER_V3)
    val p = state.woofer; fun set(n: WooferParams) = actions.setWoofer(n)
    fun edit(n: WooferParams) = set(n.copy(preset = WooferParams.CUSTOM))
    fun play(n: WooferParams) = set(n.copy(flip = p.flip, guard = p.guard))
    var fold by rememberSaveable { mutableIntStateOf(-1) }; var band by rememberSaveable { mutableIntStateOf(0) }
    var from by rememberSaveable { mutableStateOf(p.preset.takeIf { it != WooferParams.CUSTOM }) }   // the preset these settings started as, to go back to
    val names = WooferParams.PRESETS.map { it.preset } + if (p.preset == WooferParams.CUSTOM) listOf("Yours") else emptyList()
    LookPage("Equaliser", back, foot = if (p.preset != WooferParams.CUSTOM || from == null) null else ({ LookButton("Back to $from", Btn.TEXT) { WooferParams.PRESETS.firstOrNull { it.preset == from }?.let(::play) } })) {
        LookWords(names, if (p.preset == WooferParams.CUSTOM) names.lastIndex else names.indexOf(p.preset)) { i -> WooferParams.PRESETS.getOrNull(i)?.let { from = it.preset; play(it) } }
        LookText(WooferParams.describe(p.preset), Modifier.padding(top = 2.dp, bottom = 8.dp)); Limiting(state)
        LookCurve(p)
        Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.SpaceBetween) {
            for (i in 0 until 4) Upright(if (i == 0) "Low shelf" else "Band $i", p.bands[i], i == band, { band = i }) { d -> band = i; edit(p.copy(bands = p.bands.toMutableList().also { it[i] = EqBand(it[i].hz, d.toDouble(), it[i].q) })) }
        }
        val b = p.bands[band]; fun change(n: EqBand) = edit(p.copy(bands = p.bands.toMutableList().also { it[band] = n }))
        LookSlider(if (band == 0) "Low shelf, from" else "Band $band, at", "${b.hz} Hz", nearest(BAND_HZ, b.hz), BAND_HZ.size, "30 Hz", "220 Hz") { change(EqBand(BAND_HZ[it], b.db, b.q)) }
        if (band > 0) LookSlider("How wide", "Q ${b.q}", BAND_Q.indices.minBy { abs(BAND_Q[it] - b.q) }, BAND_Q.size, "wide", "narrow") { change(EqBand(b.hz, b.db, BAND_Q[it])) }
        LookSwitch("Compare with it off", "Plays the plain filter while it’s on", p.bypass) { set(p.copy(bypass = it)) }
        fun opens(i: Int): (Boolean) -> Unit = { fold = if (it) i else -1 }
        LookFold("Two to compare", "Flip between them while you listen", fold == 0, opens(0)) { Two(p, ::play) }
        LookFold("Filters", (if (p.hpHz == 0) "Up to ${p.crossoverHz} Hz" else "${p.hpHz} to ${p.crossoverHz} Hz") + ", ${p.lpSlope} dB an octave", fold == 1, opens(1)) {
            LookSlider("From", if (p.hpHz == 0) "off" else "${p.hpHz} Hz", nearest(HP, p.hpHz), HP.size, "off", "120 Hz", "Cuts what the speaker can’t play. A small one 60 to 70") { edit(p.copy(hpHz = HP[it])) }
            Steep("How steeply below", listOf(12, 24), p.hpSlope) { edit(p.copy(hpSlope = it)) }
            LookSlider("Up to", "${p.crossoverHz} Hz", nearest(CROSS, p.crossoverHz), CROSS.size, "60 Hz", "200 Hz", "The crossover") { edit(p.copy(crossoverHz = CROSS[it])) }
            Steep("How steeply above", WooferParams.SLOPES_LP.toList(), p.lpSlope) { edit(p.copy(lpSlope = it)) }
        }
        LookFold("Fuller low middle", if (p.lmOn) "${p.lmLoHz} to ${p.lmHiHz} Hz, ${db(p.lmDb)}" else "Kick body and rumble above the crossover", fold == 2, opens(2)) {
            LookSwitch("Play it", "Adds the notes above the crossover, for a fuller feel", p.lmOn) { edit(p.copy(lmOn = it)) }
            if (p.lmOn) {
                LookSwitch("Compare without it", "Mutes only this band; the settings stay", p.lmAb) { set(p.copy(lmAb = it)) }
                LookSlider("Its level", db(p.lmDb), p.lmDb - WooferParams.MIN_DB, LEVELS.size, db(WooferParams.MIN_DB), db(WooferParams.MAX_DB)) { edit(p.copy(lmDb = LEVELS[it])) }
                LookSlider("From", "${p.lmLoHz} Hz", nearest(LM_LO, p.lmLoHz), LM_LO.size, "${LM_LO.first()} Hz", "${LM_LO.last()} Hz", "Smoothest at the crossover, ${p.crossoverHz} Hz") { edit(p.copy(lmLoHz = LM_LO[it], lmHiHz = maxOf(p.lmHiHz, LM_LO[it] + 50))) }
                LookSlider("Up to", "${p.lmHiHz} Hz", nearest(LM_HI, p.lmHiHz), LM_HI.size, "${LM_HI.first()} Hz", "${LM_HI.last()} Hz", "At least 50 Hz more") { edit(p.copy(lmHiHz = LM_HI[it], lmLoHz = minOf(p.lmLoHz, LM_HI[it] - 50))) }
                Steep("How steeply", listOf(12, 24), p.lmSlope) { edit(p.copy(lmSlope = it)) }
                LookSlider("Punch", if (p.lmPunch == 0) "off" else "${p.lmPunch} %", p.lmPunch / 10, 11, "off", "100 %", "Lifts the start of each kick by up to 6 dB") { edit(p.copy(lmPunch = it * 10)) }
                LookSwitch("Turn it down when it’s too much", "When the limiter works, and above half the volume", p.lmAuto) { edit(p.copy(lmAuto = it)) }
            }
        }
        LookFold("Loudness", "Quiet, loud, and deep notes", fold == 3, opens(3)) {
            LookSlider("Bass level", db(p.levelDb), p.levelDb - WooferParams.MIN_DB, LEVELS.size, db(WooferParams.MIN_DB), db(WooferParams.MAX_DB)) { edit(p.copy(levelDb = LEVELS[it])) }
            LookSlider("When it’s quiet", if (p.loudnessDb == 0) "off" else "up to ${db(p.loudnessDb)}", p.loudnessDb.coerceAtMost(12), 13, "off", "+12 dB", "Ears hear less bass at a low volume") { edit(p.copy(loudnessDb = it)) }
            LookSlider("When it’s loud", if (p.protectDb == 0) "off" else "down to ${db(-p.protectDb)}", p.protectDb.coerceAtMost(12), 13, "off", "−12 dB", "Less bass above half the volume, where a speaker starts to distort") { edit(p.copy(protectDb = it)) }
            LookSlider("Deeper than it can play", if (p.harmonics == 0) "off" else "${p.harmonics} %", p.harmonics / 10, 11, "off", "100 %", "Overtones of the deepest notes") { edit(p.copy(harmonics = it * 10)) }
        }
        LookFold("Limiter", "${p.ceilingDb.roundToInt()} dBFS, ".replace("-", "−") + if (p.kneeDb == 0.0) "hard knee" else "soft knee", fold == 4, opens(4)) {
            LookSlider("Ceiling", "${p.ceilingDb.roundToInt()} dBFS".replace("-", "−"), (-1 - p.ceilingDb.roundToInt()).coerceIn(0, 5), 6, "−1", "−6", "Room for Bluetooth’s own coding") { edit(p.copy(ceilingDb = (-1 - it).toDouble())) }
            LookSlider("Knee", if (p.kneeDb == 0.0) "hard" else "${p.kneeDb.roundToInt()} dB", (p.kneeDb / 2).roundToInt().coerceIn(0, 6), 7, "hard", "12 dB", "How softly it sets in") { edit(p.copy(kneeDb = it * 2.0)) }
        }
    }
}

@Composable
private fun Steep(name: String, all: List<Int>, now: Int, pick: (Int) -> Unit) { BasicText(name, Modifier.padding(top = 6.dp), nameStyle); LookWords(all.map { "$it dB an octave" }, all.indexOf(now)) { pick(all[it]) } }

/** One band as a slider on end: drag it, or tap where it should be. Its frequency is under it, and the one chosen is set further below. */
@Composable
private fun Upright(name: String, b: EqBand, on: Boolean, choose: () -> Unit, set: (Int) -> Unit) {
    val now by rememberUpdatedState(set); val here by rememberUpdatedState(b.db.roundToInt())
    Column(Modifier.width(72.dp).selectable(on, role = Role.Tab, onClick = choose).semantics(mergeDescendants = true) {
        contentDescription = "$name, ${b.hz} hertz, ${db(here)}"; progressBarRangeInfo = ProgressBarRangeInfo(here.toFloat(), -GAIN.toFloat()..GAIN.toFloat(), 2 * GAIN - 1)
        setProgress { v -> val to = v.roundToInt().coerceIn(-GAIN, GAIN); if (to != here) { now(to); true } else false }
    }, horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText(if (here == 0) "0" else db(here).removeSuffix(" dB"), style = monoStyle.copy(color = if (on) Ink.text else Ink.muted))
        Canvas(Modifier.width(44.dp).height(140.dp)
            .pointerInput(Unit) { fun to(y: Float) { val r = 11.dp.toPx(); now((GAIN - (y - r) / (size.height - 2 * r) * 2 * GAIN).roundToInt().coerceIn(-GAIN, GAIN)) }; detectTapGestures { to(it.y) } }
            .pointerInput(Unit) { fun to(y: Float) { val r = 11.dp.toPx(); val v = (GAIN - (y - r) / (size.height - 2 * r) * 2 * GAIN).roundToInt().coerceIn(-GAIN, GAIN); if (v != here) now(v) }; detectVerticalDragGestures { c, _ -> c.consume(); to(c.position.y) } }) {
            val r = 11.dp.toPx(); val y = r + (size.height - 2 * r) * (GAIN - b.db.toFloat()) / (2 * GAIN); val line = Color(LookTokens.Colors.sliderLine)
            drawLine(line, Offset(center.x, 0f), Offset(center.x, size.height), 1.5.dp.toPx()); drawLine(line, Offset(center.x - 8.dp.toPx(), center.y), Offset(center.x + 8.dp.toPx(), center.y), 1.dp.toPx())
            drawLine(Ink.text, Offset(center.x, center.y), Offset(center.x, y), 1.5.dp.toPx()); drawCircle(if (on) Ink.accent else Ink.text, 9.dp.toPx(), Offset(center.x, y))
        }
        BasicText("${b.hz}", Modifier.padding(top = 4.dp), monoStyle.copy(color = if (on) Ink.text else Ink.muted))
    }
}

/** Two whole settings to flip between while listening, and the presets one after the other. They last as long as the page. */
@Composable
private fun Two(p: WooferParams, play: (WooferParams) -> Unit) {
    var a by rememberSaveable { mutableStateOf(WooferParams.SMALL.encode()) }; var b by rememberSaveable { mutableStateOf(WooferParams.TIGHT.encode()) }; var second by rememberSaveable { mutableStateOf(false) }
    val pa = WooferParams.decode(a) ?: WooferParams.SMALL; val pb = WooferParams.decode(b) ?: WooferParams.TIGHT
    LookWords(listOf("One: ${pa.preset}", "Two: ${pb.preset}"), if (second) 1 else 0) { second = it == 1; play(if (second) pb else pa) }
    LookRow("Keep this as one", "What plays now, ${p.preset}", onClick = { a = p.copy(bypass = false).encode(); second = false })
    LookRow("Keep this as two", "What plays now, ${p.preset}", onClick = { b = p.copy(bypass = false).encode(); second = true })
    Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(10.dp)) { LookButton("Preset before", Btn.LINE, small = true) { play(WooferParams.stepPreset(p.preset, -1)) }; LookButton("Next preset", Btn.LINE, small = true) { play(WooferParams.stepPreset(p.preset, 1)) } }
}

/** How hard the limiter works, from what the sound's thread leaves behind five times a second; it never asks that thread anything. */
@Composable
private fun Limiting(state: BenchState) {
    var peak by remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(Unit) { while (true) { val c = -20 * log10((state.session?.renderer?.wooferGain ?: 1.0).coerceAtLeast(1e-6)); peak = if (c > peak) c else peak * 0.9; delay(200) } }
    val much = "%.1f dB".format(Locale.ROOT, peak)
    BasicText(when { state.session == null -> "Nothing is playing"; peak < 0.5 -> "The limiter is at rest"; peak < 3 -> "The limiter takes off $much now and then"; else -> "The limiter takes off $much: turn the bass or the volume down" }, Modifier.padding(bottom = 8.dp), whatStyle.copy(color = if (peak >= 3) Ink.warn else whatStyle.color))
}
