package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.Listening

private fun rgb(hex: String?): Int? = hex?.removePrefix("#")?.toIntOrNull(16)

/** The beat heard at [boot], or null when there's none. */
private fun beatHeard(lib: LibraryStore?, boot: Long): SetBeats.Pos? {
    val utc = FlowTime.fit()?.utcAt(boot) ?: return null
    return lib?.let { libraryBeat(it, utc, (utc - STREAM_EPOCH_NS - it.dMs * 1_000_000L).toDouble() * 48000.0 / 1e9) }?.takeIf { it.bar >= 0 }
}

/**
 * Firefly: once a bar the whole screen is one colour, on the beat picked here. A station has a colour for each beat, so phones on different beats light up one after another and phones on the same one
 * together, all by flowtime, also those that are silent. The light lies over everything in the tile, words too. It's dark while the tile moves or can't be seen, and still with No flashing.
 */
@Composable
internal fun JumboFirefly(state: BenchState, l: Listening) {
    val ctx = LocalContext.current; val small = LocalSmall.current; val calm = calm(); val lib = l.lib; val mine = ScreenPrefs.fireflyBeat; val text = rememberTextMeasurer()
    val given = lib?.firefly; val own = lib?.colour?.hex
    val four = remember(given, own) {
        val palette = StationColour.PALETTE.values.map { (it and 0xFFFFFF).toInt() }
        FireflyPlan.colours(given?.mapNotNull(::rgb), rgb(own) ?: palette[0], palette).map { Color(0xFF000000L or it.toLong()) }
    }
    val tint = four[mine]; val now = if (l.silentS > 0) null else beatHeard(lib, l.boot)
    val why = FireflyPlan.still(mine, now?.bpm, now?.beats ?: FireflyPlan.BEATS, calm, l.playing != null) ?: if (state.session?.gaps?.still == true) "Still for a moment, because the sound had a gap" else null
    val t = frames(state, calm); val lit = remember { mutableFloatStateOf(0f) }
    val seen by rememberUpdatedState(inView.current); val flight by rememberUpdatedState(inFlight.current); val from by rememberUpdatedState(lib); val silent by rememberUpdatedState(l.silentS > 0)
    LaunchedEffect(mine, why == null, small) {
        lit.floatValue = 0f; if (why != null || small) return@LaunchedEffect
        // Every frame while there's light and just before it; asleep for the rest of the bar.
        fun step(): Long {
            val p = if (!seen() || flight() || silent) null else beatHeard(from, Session.nowBoot() + (ScreenPrefs.screenLagMs * 1e6).toLong())
            val a = if (p == null) 0f else FireflyPlan.light(mine, p.beatInBar, p.beatFrac.toFloat()); lit.floatValue = a
            if (p == null) return 100
            if (a > 0f || p.bpm <= 0) return 0
            val left = Math.floorMod(mine - p.beatInBar, p.beats) - p.beatFrac; return (((if (left < 0) left + p.beats else left) * 60_000 / p.bpm).toLong() - 50).coerceIn(0, 150)
        }
        var rest = 0L
        while (true) { if (rest > 0) delay(rest); withFrameNanos { rest = step() } }
    }
    Box(Modifier.fillMaxSize()) {
        Jumbo("Firefly", "Beat ${mine + 1}", why ?: "${StationColour.name(tint)}, once a bar", null, "", talk = "Firefly. Beat ${mine + 1}, ${StationColour.name(tint)}. ${why ?: "The whole screen lights up once a bar"}",
            foot = {
                Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp)) {
                    for (k in four.indices) {
                        val on = k == mine; val shape = RoundedCornerShape(18.dp)
                        Box(Modifier.weight(1f).heightIn(min = 64.dp).clip(shape).background(if (on) four[k] else four[k].copy(alpha = 0.14f)).border(1.5.dp, four[k].copy(alpha = if (on) 1f else 0.6f), shape)
                            .selectable(on, role = Role.RadioButton) { ScreenPrefs.setFireflyBeat(ctx, k) }.semantics { contentDescription = "Beat ${k + 1}, ${StationColour.name(four[k])}" }, Alignment.Center) {
                            BasicText("${k + 1}", style = Tokens.Text.value.style(if (on) GROUND else four[k]).copy(fontSize = 24.sp))
                        }
                    }
                }
            }) { c ->
            // Between two lights: a ring that closes in the time that's left.
            Canvas(Modifier.fillMaxSize()) {
                val mid = with(c) { middle() }; val r = with(c) { round(30.dp) }; val full = calm && now != null; val line = 5.dp.toPx()
                drawCircle(tint.copy(alpha = if (full) 1f else 0.07f), r, mid); drawCircle(tint.copy(alpha = 0.18f), r, mid, style = Stroke(line))
                val p = if (why != null || small) null else beatHeard(lib, t.longValue)
                if (p != null) drawArc(tint, -90f, ((Math.floorMod(p.beatInBar - mine, p.beats) + p.beatFrac) / p.beats * 360).toFloat(), false, Offset(mid.x - r, mid.y - r), Size(r * 2, r * 2), style = Stroke(line, cap = StrokeCap.Round))
                val m = text.measure("${mine + 1}", Tokens.Text.clock.style(if (full) GROUND else tint).copy(fontSize = (r * 1.05f).toSp())); drawText(m, topLeft = Offset(mid.x - m.size.width / 2, mid.y - m.size.height / 2))
            }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = lit.floatValue }.background(tint))
    }
}
