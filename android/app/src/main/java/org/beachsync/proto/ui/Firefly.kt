package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.Listening

private fun rgb(hex: String?): Int? = hex?.removePrefix("#")?.toIntOrNull(16)

private val PALETTE = StationColour.PALETTE.values.map { (it and 0xFFFFFF).toInt() }
private fun paint(number: Int) = Color(0xFF000000L or PALETTE[number].toLong())

/** The station's colour for each beat, as numbers in the palette. */
private fun stationFirefly(lib: LibraryStore?): List<Int> = FireflyPlan.colours(lib?.firefly?.mapNotNull(::rgb), rgb(lib?.colour?.hex) ?: PALETTE[0], PALETTE).map { PALETTE.indexOf(it) }

/** The beat heard at [boot], or null when there's none. */
private fun beatHeard(lib: LibraryStore?, boot: Long): SetBeats.Pos? {
    val utc = FlowTime.fit()?.utcAt(boot) ?: return null
    return lib?.let { libraryBeat(it, utc, (utc - STREAM_EPOCH_NS - it.dMs * 1_000_000L).toDouble() * 48000.0 / 1e9) }?.takeIf { it.bar >= 0 }
}
private fun lagNs() = (ScreenPrefs.screenLagMs * 1e6).toLong()

/** One for the whole app, so that leaving the tile and coming back can't start the count again. */
private val guard = FlashGuard()

/** The beat whose colour is being chosen, or -1. Home shows the sheet ([FireflyColourSheet]). */
internal object FireflyPick {
    var beat by mutableStateOf(-1)
}

/**
 * Firefly: on the beats picked here the whole screen is one colour, for each beat its own. Phones with the same beats light up together, all by flowtime, also those that are silent. The light lies
 * over everything in the tile, words too. It's dark while the tile moves or can't be seen, and still with No flashing. FireflyPlan.kt decides which beats may flash, and [guard] has the last word.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun JumboFirefly(state: BenchState, l: Listening) {
    val ctx = LocalContext.current; val small = LocalSmall.current; val calm = calm(); val lib = l.lib; val text = rememberTextMeasurer()
    val station = stationFirefly(lib); val pattern = FireflyPlan.numbers(ScreenPrefs.firefly, station); val colours = FireflyPlan.numbers(ScreenPrefs.fireflyColours, station)
    val picked = FireflyPlan.picked(pattern); val now = if (l.silentS > 0) null else beatHeard(lib, l.boot); val beats = now?.beats ?: FireflyPlan.BEATS
    val gap = state.session?.gaps?.still == true
    val why = FireflyPlan.word(pattern, now?.bpm, beats, calm, l.playing != null) ?: if (gap && picked.isNotEmpty()) "Still for a moment, because the sound had a gap" else null
    val on = if (now == null) emptyList() else FireflyPlan.flashing(pattern, now.bpm, beats)
    val stopped = calm || gap || FireflyPick.beat >= 0
    val t = frames(state, calm); val lit = remember { mutableFloatStateOf(0f) }; val tint = remember { mutableIntStateOf(0) }
    val seen by rememberUpdatedState(inView.current); val flight by rememberUpdatedState(inFlight.current); val from by rememberUpdatedState(lib); val silent by rememberUpdatedState(l.silentS > 0); val beat by rememberUpdatedState(pattern)
    LaunchedEffect(stopped, small) {
        lit.floatValue = 0f; if (stopped || small) { guard.give(0f, 0, Session.nowBoot()); return@LaunchedEffect }
        var flashes = emptyList<Int>(); var what: List<Int>? = null; var bpm = 0.0; var bar = 0
        // Every frame while there's light and just before it; asleep for the rest of the bar.
        fun step(): Long {
            val at = Session.nowBoot()
            val p = if (!seen() || flight() || silent) null else beatHeard(from, at + lagNs())
            if (p == null) { guard.give(0f, 0, at); lit.floatValue = 0f; return 100 }
            if (what != beat || p.bpm != bpm || p.beats != bar) { what = beat; bpm = p.bpm; bar = p.beats; flashes = FireflyPlan.flashing(beat, bpm, bar) }
            val colour = if (p.beatInBar in flashes) beat[p.beatInBar] else 0
            val a = guard.give(if (p.beatInBar in flashes) FireflyPlan.light(p.beatFrac.toFloat()) else 0f, colour, at)
            tint.intValue = colour; lit.floatValue = a
            if (a > 0f) return 0
            return ((FireflyPlan.nextMs(flashes, p.beatInBar, p.beatFrac, p.beats, p.bpm) ?: 1000.0).toLong() - 50).coerceIn(0, 150)
        }
        var rest = 0L
        while (true) { if (rest > 0) delay(rest); withFrameNanos { rest = step() } }
    }
    // While nothing moves: the first picked beat that flashes, else the first picked one.
    val first = on.firstOrNull() ?: picked.firstOrNull()
    val names = (on.ifEmpty { picked }).map { StationColour.name(paint(pattern[it])) }.distinct()
    val line = why ?: if (names.isEmpty()) "" else "${if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()}, once a bar"
    val title = FireflyPlan.headline(pattern)
    Box(Modifier.fillMaxSize()) {
        Jumbo("Firefly", title, line, null, "", talk = "Firefly. $title. $line",
            foot = {
                FootText(FireflyPlan.HINT)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    for (k in pattern.indices) {
                        val has = pattern[k] >= 0; val c = paint(colours[k]); val shape = RoundedCornerShape(18.dp)
                        Box(Modifier.weight(1f).heightIn(min = 64.dp).clip(shape).background(if (has) c else c.copy(alpha = 0.14f)).border(1.5.dp, c.copy(alpha = if (has) 1f else 0.6f), shape)
                            .combinedClickable(role = Role.Checkbox, onClickLabel = if (has) "turn off" else "turn on", onLongClickLabel = "change colour", onLongClick = { FireflyPick.beat = k }) { ScreenPrefs.tapFirefly(ctx, k) }
                            .semantics { contentDescription = "Beat ${k + 1}, ${StationColour.name(c)}"; toggleableState = ToggleableState(has) }, Alignment.Center) {
                            BasicText("${k + 1}", style = Tokens.Text.value.style(if (has) GROUND else c).copy(fontSize = 24.sp))
                        }
                    }
                }
            }) { c ->
            // A hand that goes round once a bar, a mark where each picked beat is, and the next one's number.
            Canvas(Modifier.fillMaxSize()) {
                val mid = with(c) { middle() }; val r = with(c) { round(30.dp) }; val full = calm && now != null && first != null; val width = 5.dp.toPx()
                val p = if (stopped || small) null else beatHeard(lib, t.longValue + lagNs())
                val to = p?.let { FireflyPlan.toNext(on, it.beatInBar, it.beatFrac, it.beats) }
                val k = to?.first ?: first; val ink = if (k == null) Ink.muted else paint(pattern[k])
                drawCircle(ink.copy(alpha = if (full) 1f else 0.07f), r, mid); drawCircle(ink.copy(alpha = 0.18f), r, mid, style = Stroke(width))
                fun rim(part: Float, out: Float) = Math.toRadians(part * 360.0 - 90).let { Offset(mid.x + (out * kotlin.math.cos(it)).toFloat(), mid.y + (out * kotlin.math.sin(it)).toFloat()) }
                val round = p?.let { FireflyPlan.round(it.beatInBar, it.beatFrac, it.beats) }
                if (round != null) drawArc(ink.copy(alpha = 0.55f), -90f, round * 360, false, Offset(mid.x - r, mid.y - r), Size(r * 2, r * 2), style = Stroke(width, cap = StrokeCap.Round))
                for (b in 0 until beats) { val at = rim(b / beats.toFloat(), r); val has = b in on; drawCircle(if (has) paint(pattern[b]) else Ink.muted, (if (has) 8 else 3).dp.toPx(), at) }
                if (round != null) { drawLine(Color.White, rim(round, r * 0.72f), rim(round, r + 8.dp.toPx()), 3.5.dp.toPx(), StrokeCap.Round) }
                if (k != null) { val m = text.measure("${k + 1}", Tokens.Text.clock.style(if (full) GROUND else ink).copy(fontSize = (r * 1.05f).toSp())); drawText(m, topLeft = Offset(mid.x - m.size.width / 2, mid.y - m.size.height / 2)) }
            }
        }
        Box(Modifier.fillMaxSize().drawBehind { val a = lit.floatValue; val k = tint.intValue; if (a > 0f && k in PALETTE.indices) drawRect(paint(k), alpha = a) })
    }
}

/** The colour of one beat: the station's own first, then the palette's. Picking one closes it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FireflyColourSheet(lib: LibraryStore?) {
    val k = FireflyPick.beat; if (k !in 0 until FireflyPlan.BEATS) return
    Named(NameTag.SHEET_FIREFLY)
    val ctx = LocalContext.current.applicationContext; val has = ScreenPrefs.fireflyColours[k]; val station = stationFirefly(lib)[k]
    fun set(v: Int) { ScreenPrefs.colourFirefly(ctx, k, v); FireflyPick.beat = -1 }
    Sheet({ FireflyPick.beat = -1 }) {
        BasicText("Colour for beat ${k + 1}", Modifier.semantics { heading() }, Tokens.Text.bodyStrong.style())
        val own = has == FireflyPlan.STATION
        Row(Modifier.heightIn(min = 48.dp).clip(CircleShape).border(if (own) 2.dp else 1.dp, if (own) Ink.text else Ink.border, CircleShape).selectable(own, role = Role.RadioButton) { set(FireflyPlan.STATION) }.padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Box(Modifier.size(18.dp).background(paint(station), CircleShape)); BasicText("Station’s colour", style = Tokens.Text.body.style())
        }
        FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(4.dp), Arrangement.spacedBy(4.dp)) {
            StationColour.PALETTE.entries.forEachIndexed { i, (name, c) -> Swatch("#%06X".format(c and 0xFFFFFF), has == i, if (has == i) "✓" else null, name, Modifier.selectable(has == i, role = Role.RadioButton) { set(i) }) }
        }
    }
}
