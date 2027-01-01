package org.beachsync.proto.ui.look

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 * Sound in the new look (hand-off 103 §1 and §2): one page for what comes out of this phone and when, Calibration, and how to place things. The tests are in LookTests.kt, the channel, the
 * bass speaker and its equaliser in LookBass.kt. Everything here is worked out by the tuned pages' own code (Calibration.kt, EarcupTest.kt); what it says is in SoundPlan.kt.
 */

private val DAY = DateTimeFormatter.ofPattern("d MMM", java.util.Locale.UK)

/** Counts the changes made to what's saved, so a page shows one at once and not at its next second. */
object CalNews { var count by mutableIntStateOf(0) }

/** The value in use on this output, and where it stands. Read again every second, and at once after a change made here. */
internal class InUse(val out: AudioOutput, val saved: Calibration?, val aside: Calibration?, val table: Calibration) { val now get() = saved ?: table; val known get() = now.source != CalSource.NONE }
@Composable
internal fun rememberInUse(actions: BenchActions): InUse { rememberTick(1000L).value; CalNews.count; val o = actions.output(); return InUse(o, actions.savedCalibration(o), actions.asideCalibration(o), actions.tableCalibration(o)) }

/** What plays now, as a name: the device's own, or what kind of thing it is. */
@Composable
internal fun soundName(o: AudioOutput): String = if (!o.external) "This phone’s speaker" else if (o.icon.bluetooth && !o.named) PencilPlan.plainName(Pencils.of(LocalContext.current, o)) else o.name

/** The thing itself, in pencil and in the station's colour, turning slowly; the phone's own speaker is the phone. */
@Composable
internal fun SoundArt(o: AudioOutput, size: Dp, modifier: Modifier = Modifier) = PencilFace(rememberTurning(Pencils.of(LocalContext.current, o) ?: Pencils.PHONE, size), size, Ink.accent, modifier)

/** A measured figure as the page's headline: 64, and 52 from 100,000 µs, where it has a digit more. */
@Composable
internal fun Headline(ms: Double) = FitTitle(fmtMicros(kotlin.math.abs(ms)), if (kotlin.math.abs(ms) >= 100.0) 52f else L.figure.size, weight = 400)

@Composable
internal fun LookSound(state: BenchState, actions: BenchActions, nav: LookNav, bass: () -> Unit, placing: () -> Unit, back: () -> Unit) {
    Named(NameTag.SOUND_PAGE)
    val u = rememberInUse(actions); val o = u.out; val c = u.now
    LookPage("Sound", back) {
        SoundArt(o, 190.dp, Modifier.align(Alignment.CenterHorizontally))
        FitTitle(soundName(o), 30f, Modifier.padding(top = 10.dp), small = 26f)
        LookText(if (!u.known) "Nobody has measured how late it plays, so it may be a little out of step." else if (c.lagMs >= 0) "Brocast sends the sound a little early, so it reaches your ears in step." else "Brocast sends the sound a little late, so it reaches your ears in step.", Modifier.padding(top = 6.dp, bottom = 10.dp))
        LookRow(if (c.lagMs >= 0 || !u.known) "Sent early by" else "Sent late by", if (u.known) "±${fmtMicros(c.plusMinusMs)}, ${cameFrom(c.source)}" else "Measure it once, and you’re in step", figure = if (u.known) fmtMicros(kotlin.math.abs(c.lagMs)) else null, word = if (u.known) null else "not measured", wordTint = Ink.warn, onClick = nav.calibration)
        LookRow("Format", if (o.external) o.route.replace(" · ", ", ") else "Straight to the speaker", figure = "48 kHz")
        LookRow("This phone plays", "Left, Right or Woofer with more phones", word = channelWord(state.channel), onClick = nav.stereo)
        LookRow("Bass speaker", "Crossover, level, equaliser", word = if (state.channel == Renderer.WOOFER) "on" else null, onClick = bass)
        LookRow("News on the button", "One press on your headphones reads it out", word = if (News.on) "on" else "off", wordTint = if (News.on) null else Ink.muted, onClick = nav.news)
        LookRow("How to place things", "Pictures for every test", onClick = placing)
        if (o.icon.bluetooth) {
            if (o.named) LookRow("Your headphones’ name", "Only the ones connected are read", word = "shown", wordTint = Ink.muted)
            else LookRow("Show my headphones’ name", "Android calls this Nearby devices. Without it, all Bluetooth shares one figure", word = "ask", wordTint = Ink.accent, onClick = actions::askHeadphonesName)
        }
    }
}

internal fun channelWord(c: Int) = when (c) { Renderer.LEFT -> "left"; Renderer.RIGHT -> "right"; Renderer.WOOFER -> "woofer"; else -> "stereo" }

/** Calibration: how early, how sure, and where the number comes from. Any figure that's there can be chosen; the one set aside is kept, so nothing measured is lost by trying the other. */
@Composable
internal fun LookCalibration(state: BenchState, actions: BenchActions, back: () -> Unit, earcup: () -> Unit, speakers: () -> Unit, placing: () -> Unit, byEar: () -> Unit) {
    Named(NameTag.CALIBRATION_V3)
    val u = rememberInUse(actions); val o = u.out; val c = u.now; val running = state.session != null
    val bluetooth = o.route.startsWith("Bluetooth"); val others = !o.external
    LookPage("Calibration", back, foot = {
        if (running) LookText("Stop the music first: a test needs the sound to itself.", tint = Ink.warn)
        else if (!o.external && !others) LookText("The earcup test is for headphones and speakers: connect them first.")
        LookButton(if (others) "Measure with other phones" else if (u.saved != null) "Measure these again" else "Measure these", enabled = !running && (o.external || others)) { if (others) speakers() else earcup() }
    }) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            SoundArt(o, 88.dp)
            Column(Modifier.weight(1f)) { BasicText(soundName(o), style = nameStyle); BasicText(o.route.replace(" · ", ", "), style = whatStyle) }
        }
        Gap(8.dp)
        if (u.known) {
            val (way, why) = sentSaid(c.lagMs)
            Headline(c.lagMs)
            Row(Modifier.padding(top = 2.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) { BasicText(way, Modifier.alignByBaseline(), nameStyle); BasicText("±" + fmtMicros(c.plusMinusMs), Modifier.alignByBaseline(), monoStyle.copy(color = Ink.muted)) }
            LookText(why)
        } else {
            BasicText("Not measured", Modifier.padding(bottom = 6.dp), large(L.head))
            LookText("Until it is, Brocast goes by when Android says the sound leaves the phone.")
        }
        LookGroup("Where the number comes from")
        Column(Modifier.selectableGroup()) {
            // What was measured here: the one in use, or the one set aside.
            val mine = u.saved ?: u.aside
            fun row(vararg s: CalSource) = mine?.takeIf { it.source in s }
            @Composable fun Measured(name: String, none: String, v: Calibration?, go: (() -> Unit)?) {
                val used = v != null && u.saved != null
                Source(name, if (v == null) none else listOfNotNull(v.measuredUtcMs.takeIf { it > 0 }?.let { DAY.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) }, "±" + fmtMicros(v.plusMinusMs)).joinToString(", "), v, used) {
                    if (v != null && !used) { actions.useMeasured(o, true); CalNews.count++ } else if (v == null) go?.invoke()
                }
            }
            if (o.external) Measured("Earcup test", if (running) "Stop the music to run it" else "About a minute, with this phone’s own mic", row(CalSource.EARCUP), if (running) null else earcup)
            if (!o.external) Measured("Speaker test", if (running) "Stop the music to run it" else "With one to seven more phones", row(CalSource.HANDSHAKE), if (running) null else speakers)
            Measured("By ear", "In Sync, beside a phone you trust", row(CalSource.BY_EAR), byEar)
            row(CalSource.TYPED)?.let { Measured("Typed in", "", it, null) }
            val t = u.table.source == CalSource.TABLE
            Source(if (t) "Shared table" else NOTHING, if (t) "What others measured on this model" else "Brocast goes by what Android says", u.table.takeIf { t }, u.saved == null) { if (u.saved != null) { actions.useMeasured(o, false); CalNews.count++ } }
        }
        if (running) LookText("A change here counts from the next time you press play.", Modifier.padding(top = 6.dp), Ink.muted)
        if (bluetooth) LookText("Bluetooth can change its delay each time you connect. If it sounds off, test again.", Modifier.padding(top = 10.dp), Ink.textSecondary)
        Gap(12.dp)
        if (o.icon.bluetooth && !o.named) LookRow("Show my headphones’ name", "Without it, all Bluetooth shares one figure", word = "ask", wordTint = Ink.accent, onClick = actions::askHeadphonesName)
        LookRow("How to place things", "Pictures for every test", onClick = placing)
        LookText("The mic is on only during a test. No sound leaves the phone.", Modifier.padding(top = 10.dp), Ink.muted)
    }
}

private const val NOTHING = "None of these"

/** One source of the number: a dot before it, filled for the one in use, and its figure. */
@Composable
private fun Source(name: String, what: String, v: Calibration?, used: Boolean, pick: () -> Unit) =
    LookRow(name, what, figure = v?.let { fmtMicros(it.lagMs) }, word = if (v == null && !used && name != NOTHING) "none" else null, wordTint = Ink.muted, dim = !used, lead = { Dot(used, 9.dp) },
        talk = "$name, ${v?.let { fmtMicros(it.lagMs) } ?: if (used) "" else "none"}, ${if (used) "in use" else "not in use"}. $what", onClick = pick)

// -- How to place things --

/** Which pencil scene shows how to hold it; the phones together have their own picture, with names (PlacingPicture.kt). */
internal fun Placing.scene(): String? = when (this) { Placing.CUP, Placing.WIRED -> "hold-cup"; Placing.BUD -> "hold-bud"; Placing.SPEAKER -> "hold-speaker"; Placing.CAR -> "car"; Placing.PHONES -> null }

/**
 * Where to hold it, in pencil: the one that clicks is in the station's colour, the one that listens is grey, and they change places as in the test. Still with Reduce motion, with No
 * flashing and while music plays, the thing itself lit then.
 */
@Composable
internal fun Scene(p: Placing, size: Dp, still: Boolean, modifier: Modifier = Modifier) {
    val name = p.scene() ?: return; val quiet = still || calm(); var phone by remember { mutableStateOf(false) }
    LaunchedEffect(quiet) { phone = false; if (!quiet) while (true) { delay(1600); phone = !phone } }
    val ms = if (quiet) 0 else 400
    val a by animateColorAsState(if (phone) Ink.accent else Ink.textSecondary, tween(ms), label = "phone"); val b by animateColorAsState(if (phone) Ink.textSecondary else Ink.accent, tween(ms), label = "thing")
    if (p == Placing.CAR) Pencil(name, size, Ink.accent, modifier) else Box(modifier.size(size)) { Pencil(name, size, a, view = 0); Pencil(name, size, b, view = 1) }
}

/** Every way to place things, a drawing and a line each; a tap opens the moving picture, with what to watch for. */
@Composable
internal fun LookPlacing(state: BenchState, actions: BenchActions, back: () -> Unit) {
    Named(NameTag.PLACING_V3)
    val now = placingOf(actions.output()); var open by rememberSaveable { mutableStateOf<Placing?>(null) }; var phones by rememberSaveable { mutableIntStateOf(3) }
    LookPage("How to place things", back) {
        for (p in listOf(now) + (Placing.entries - now)) {
            val mine = p == now
            LookRow(p.title, p.brief(), word = if (mine) "yours" else null, wordTint = Ink.accent, min = 104.dp, lead = {
                if (p == Placing.PHONES) Box(Modifier.size(92.dp), Alignment.Center) { ThreePhones() } else Scene(p, 92.dp, still = true)
            }) { open = if (open == p) null else p }
            if (open == p) Column(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(10.dp)) {
                PlacingPicture(p, if (p == Placing.PHONES) phones else 2, state.session != null)
                if (p == Placing.PHONES) LookWords((2..Speakers.MAX_PHONES).map { "$it" }, phones - 2) { phones = it + 2 }
                LookText(p.howFor(phones)); BasicText(p.tips.joinToString(". ") + ".", style = whatStyle)
            }
        }
        LookText("The mic is on only during a test. Nothing is recorded or sent.", Modifier.padding(top = 10.dp), Ink.muted)
    }
}

/** Three phones in a star, small. */
@Composable
private fun ThreePhones() = Canvas(Modifier.size(72.dp)) {
    val w = size.width * 0.2f; val h = w * 1.9f
    for (i in 0 until 3) {
        val a = Math.toRadians(-90.0 + i * 120); val c = Offset(center.x + (Math.cos(a) * size.width * 0.3).toFloat(), center.y + (Math.sin(a) * size.width * 0.3).toFloat())
        rotate(i * 120f, c) { drawRoundRect(if (i == 0) Ink.accent else Ink.textSecondary, Offset(c.x - w / 2, c.y - h / 2), Size(w, h), CornerRadius(4.dp.toPx()), style = Stroke(1.5.dp.toPx())) }
    }
}

// -- Marks on a line of time --

/** One thing on the line: its place in ms, how sure (±), a word above it and a figure below. */
internal class Mark(val ms: Double, val pm: Double, val above: String?, val below: String, val mine: Boolean = false, val hollow: Boolean = false)

/**
 * Earlier to the left, later to the right. [band]: from and to, shaded; [middle]: a line across, the value itself. Words that would run into each other are left out, this phone's last: the
 * rows below have them all.
 */
@Composable
internal fun MarkLine(marks: List<Mark>, talk: String, band: ClosedFloatingPointRange<Double>? = null, middle: Double? = null, modifier: Modifier = Modifier) {
    if (marks.isEmpty()) return
    val m = rememberTextMeasurer(); val small = whatStyle.copy(fontSize = 12.sp, color = Ink.text); val mono = monoStyle.copy(fontSize = 12.sp, color = Ink.textSecondary)
    Canvas(modifier.fillMaxWidth().height(if (bigText()) 96.dp else 76.dp).clearAndSetSemantics { contentDescription = talk }) {
        val lo = minOf(marks.minOf { it.ms - it.pm }, band?.start ?: Double.MAX_VALUE); val hi = maxOf(marks.maxOf { it.ms + it.pm }, band?.endInclusive ?: -Double.MAX_VALUE)
        val span = maxOf(hi - lo, 1.0); val from = (lo + hi) / 2 - span * 0.62; val wide = span * 1.24
        fun x(v: Double) = ((v - from) / wide * size.width).toFloat()
        val y = center.y; val mine = marks.indexOfFirst { it.mine }
        val room = marks.maxOf { maxOf(it.above?.let { t -> m.measure(t, small, maxLines = 1).size.width } ?: 0, m.measure(it.below, mono, maxLines = 1).size.width) } + 10.dp.toPx()
        val said = marksThatFit(marks.map { x(it.ms) / size.width }, room / size.width, mine)
        if (band != null) drawRoundRect(Ink.accent.copy(alpha = 0.22f), Offset(x(band.start), y - 10.dp.toPx()), Size((x(band.endInclusive) - x(band.start)).coerceAtLeast(2f), 20.dp.toPx()), CornerRadius(4.dp.toPx()))
        drawLine(Color(LookTokens.Colors.sliderLine), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        for ((i, k) in marks.withIndex().sortedBy { it.value.mine }) {
            val tint = if (k.mine) Ink.accent else Ink.text; val at = Offset(x(k.ms), y); val r = 6.dp.toPx()
            if (k.pm > 0) drawLine(tint.copy(alpha = 0.3f), Offset(x(k.ms - k.pm), y), Offset(x(k.ms + k.pm), y), 8.dp.toPx())
            if (k.hollow) { drawCircle(Ink.bg, r, at); drawCircle(tint, r, at, style = Stroke(1.5.dp.toPx())) } else drawCircle(tint, r, at)
            if (i !in said) continue
            fun put(t: String, st: androidx.compose.ui.text.TextStyle, up: Boolean) { val l = m.measure(t, st, maxLines = 1); drawText(l, topLeft = Offset((at.x - l.size.width / 2).coerceIn(0f, (size.width - l.size.width).coerceAtLeast(0f)), if (up) y - 13.dp.toPx() - l.size.height else y + 13.dp.toPx())) }
            if (k.above != null) put(k.above, small, true)
            put(k.below, mono, false)
        }
        if (middle != null) drawLine(Ink.accent, Offset(x(middle), y - 14.dp.toPx()), Offset(x(middle), y + 14.dp.toPx()), 2.dp.toPx())
    }
}
