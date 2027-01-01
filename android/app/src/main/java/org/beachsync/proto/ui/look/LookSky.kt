@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.beachsync.proto.ui.look

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/* Satellites in the new look (hand-off 101 §3): your sky, one satellite, and the sky in 3D on the whole screen. The figures and sentences are the tuned screen's own (SkyFacts, SatFacts). */

private val SPACE = Color(0xFF05070A)

/** The systems' colours, always with their shape: circle, diamond, triangle, square. */
@Composable
private fun systemTint(letter: Char) = when (letter) { 'G' -> Color(Tokens.Colors.laneNet); 'E' -> Color(LookTokens.Colors.sourceInternet); 'R' -> Color(LookTokens.Colors.sourceNearby); 'C' -> Ink.accent; else -> Ink.text }

private fun Sat.fullName() = "$systemName $label"
private fun side(az: Float) = listOf("north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west")[Math.floorMod((az / 45f).roundToInt(), 8)]

@Composable
internal fun LookSatellites(state: BenchState, actions: BenchActions, back: () -> Unit, signals: () -> Unit) {
    Named(NameTag.SATELLITES_V3)
    val boot = rememberTick(1000L).value; val ctx = LocalContext.current
    val gps = (state.session?.gps ?: state.idleGps)?.takeIf { it.active }; val on = state.satellitesOn(ctx)
    var ringed by rememberSaveable { mutableStateOf<String?>(null) }; var one by rememberSaveable { mutableStateOf<String?>(null) }; var space by rememberSaveable { mutableStateOf(false) }
    val sats = gps?.sats.orEmpty(); val tracks = remember { HashMap<String, RangeTrack>() }
    remember(boot) { sats.forEach { s -> tracks.getOrPut(s.label) { RangeTrack() }.add(boot / 1e9, rangeOf(s)) } }
    // The one just left behind the horizon keeps its page, with its last figures.
    val seen = remember { HashMap<String, Sat>() }; for (s in sats) seen[s.label] = s
    if (space && gps != null) { BackHandler { space = false }; Space(state, gps, ringed, { ringed = it }) { space = false }; return }
    one?.let { l -> seen[l]?.let { s -> BackHandler { one = null }; OneSatellite(s, sats, gps != null && !SkyFacts(gps, boot).unheard, tracks[l]?.rateKmS(), { one = it; ringed = it }) { one = null }; return } }
    val turn = @Composable { LookSwitch("Use satellites", "Where you are stays on this phone", on) { actions.setSatellites(it) } }
    LookPage("Satellites", back) {
        if (gps == null || !on) {
            BasicText(if (on) "Not started yet" else "Off for now", Modifier.padding(top = 4.dp, bottom = 6.dp), large(L.head))
            LookText(if (on) "They start with Brocast, once it may see where the phone is." else "Brocast keeps time over the internet instead. Satellites are closer, and work where there is no signal.", Modifier.padding(bottom = 10.dp))
            turn(); return@LookPage
        }
        val f = SkyFacts(gps, boot); val used = sats.count { it.used }
        val shown = sats.firstOrNull { it.label == ringed } ?: sats.maxWithOrNull(compareBy({ it.used }, { it.cn0DbHz }))
        if (sats.isNotEmpty()) Box(Modifier.fillMaxWidth(), Alignment.Center) { SkyPlot(sats, shown?.label, Modifier.widthIn(max = 304.dp)) { l -> if (l != null && l == ringed) one = l else ringed = l ?: ringed } }
        FlowRow(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(2.dp)) {
            for (l in sats.map { it.letter }.distinct().sortedBy { "GERC".indexOf(it).let { i -> if (i < 0) 9 else i } }) {
                val s = sats.first { it.letter == l }; val tint = systemTint(l)
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) { Canvas(Modifier.size(10.dp)) { mark(s, center, tint, true, 4f) }; BasicText(s.systemName, style = whatStyle.copy(color = Ink.textSecondary)) }
            }
        }
        if (sats.isNotEmpty()) BasicText(if (sats.any { !it.used }) "Hollow: in view, not used. Tap one to know it." else "Tap one to know it.", Modifier.padding(top = 2.dp), whatStyle)
        // Nothing heard: the sentence leads, and there is no empty sky and no empty bars (h104 §4).
        if (sats.isEmpty()) BasicText(if (f.heldMin == null) "No satellite time yet" else "Holding the last one", Modifier.padding(top = 4.dp, bottom = 6.dp), large(L.head))
        else if (f.unheard) LookCount("${sats.size}", "in view, too faint for the time", top = 14.dp)   // Android may call them used; Brocast isn't using them
        else LookCount("$used", "of ${sats.size} in use", top = 14.dp)
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp)) { if (sats.isNotEmpty() || f.heldMin != null) LookText(f.title, tint = if (f.good || f.unheard) Ink.text else Ink.warn); LookText(f.reason) }
        Gap(8.dp)
        if (shown != null) LookRow(shown.fullName(), if (shown.label == ringed) "The one with the ring" else "The strongest, with the ring", figure = "%.0f dB".format(Locale.ROOT, shown.cn0DbHz)) { one = shown.label }
        LookRow("See it in 3D", "Your sky, the orbits, the whole Earth") { space = true }
        turn()
        if (!f.noRaw && !f.unheard) {
            LookGroup("What limits it")
            val top = max(f.stamp, max(f.signal, f.link)).coerceAtLeast(1e-6); val limit = !f.accurate
            Bar("The chip’s own stamp", f.stamp, top, limit && f.largest == Limit.CHIP, "What the chip says it could be off by")
            Bar("The satellite signal", f.signal, top, limit && f.largest == Limit.SIGNAL, "How well the satellites agree")
            Bar("The link to Brocast’s clock", f.link, top, limit && f.largest == Limit.LINK, if (f.gold == false) "It’s silver: stamped when the report arrives" else "It’s gold: stamped with the boot clock")
            LookRow("Together", "19 times in 20", figure = "±${fmtMillis(f.total)}")
        }
        var detail by remember { mutableStateOf(false) }
        LookFold("Technical detail", open = detail, set = { detail = it }) {
            LookRow("Link", if (f.gold == null) "Known once the chip reports" else null, word = when (f.gold) { true -> "gold"; false -> "silver"; null -> "none yet" }, wordTint = if (f.gold == null) Ink.muted else null)
            LookText("Gold: the chip stamps each report with the phone’s boot clock, so GPS time and the Brocast clock line up within microseconds. Silver: it doesn’t, so Brocast estimates the link, which adds about a millisecond or more.", Modifier.padding(bottom = 6.dp))
            if (!f.noRaw && !f.unheard) LookText("Together is a 95% range; the chip’s own ±${fmtMillis(f.stamp)} is one standard deviation.", Modifier.padding(bottom = 6.dp))
            LookRow("Chip", gps.chip)
            LookRow("Raw clock reports", word = if (gps.reportsRaw) "yes" else "no")
            LookRow("Leap seconds", word = when (gps.leapFromChip) { true -> "from the chip"; false -> "assumed"; null -> "not known yet" })
            if (gps.diagLine.isNotEmpty()) LookText(gps.diagLine, Modifier.padding(vertical = 4.dp), Ink.muted)
            WarmJob.lastLine(ctx)?.let { LookText(it, Modifier.padding(vertical = 4.dp), Ink.muted) }
        }
        LookRow("Compare with internet time", "In Time signals", onClick = signals)
    }
}

/** A limit: its name, how large it is and a bar against the largest. The one that limits this phone has the station's colour. */
@Composable
private fun Bar(name: String, ms: Double, top: Double, limit: Boolean, what: String) = Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(7.dp)) {
    val under = bigText(); val figure = if (ms > 0) "±${fmtMillis(ms)}" else "not yet"
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { BasicText(name, Modifier.weight(1f), nameStyle); if (!under) BasicText(figure, style = if (ms > 0) monoStyle else endStyle.copy(color = Ink.muted)) }
    if (under) BasicText(figure, style = monoStyle)
    LookBar(if (ms > 0) (ms / top).coerceIn(0.02, 1.0).toFloat() else 0f, if (limit) Ink.accent else Ink.textSecondary)
    BasicText(if (limit) "The limit on this phone. $what" else what, style = whatStyle)
}

/** The sky from above: the horizon outside, straight up in the middle, the satellites in use joined up. A tap finds the nearest; [pick] gets null for a tap on empty sky. */
@Composable
private fun SkyPlot(sats: List<Sat>, ringed: String?, modifier: Modifier = Modifier, words: Boolean = true, pick: (String?) -> Unit) {
    val measure = rememberTextMeasurer(); val now by rememberUpdatedState(sats); val tell by rememberUpdatedState(pick); val used = sats.count { it.used }
    val tints = sats.map { it.letter }.distinct().associateWith { systemTint(it) }; val small = whatStyle.copy(fontSize = 11.sp); val edge = if (words) 18.dp else 8.dp
    Canvas(modifier.fillMaxWidth().aspectRatio(1f).semantics { contentDescription = "Your sky: ${sats.size} satellites in view, $used in use" }.pointerInput(Unit) {
        detectTapGestures { tap ->
            val c = Offset(size.width / 2f, size.height / 2f); val r = size.width / 2f - edge.toPx()
            val hit = now.minByOrNull { (skyAt(it, c, r) - tap).getDistance() }
            tell(hit?.takeIf { (skyAt(it, c, r) - tap).getDistance() <= 26.dp.toPx() }?.label)
        }
    }) {
        val r = size.width / 2f - edge.toPx(); val c = center; val thin = Stroke(1.dp.toPx())
        drawCircle(Ink.grid, r, c, style = thin); drawCircle(Ink.track, r * 2 / 3, c, style = thin); drawCircle(Ink.track, r / 3, c, style = thin)
        if (words) for ((t, x, y) in listOf(Triple("N", 0f, -1f), Triple("E", 1f, 0f), Triple("S", 0f, 1f), Triple("W", -1f, 0f))) {
            val m = measure.measure(t, small); drawText(m, topLeft = Offset(c.x + x * (r + 10.dp.toPx()) - m.size.width / 2f, c.y + y * (r + 10.dp.toPx()) - m.size.height / 2f))
        }
        val at = sats.filter { it.used }.map { skyAt(it, c, r) }
        for ((i, j) in mstEdges(at)) drawLine(Ink.accent.copy(alpha = 0.28f), at[i], at[j], 1.dp.toPx())
        for (s in sats) mark(s, skyAt(s, c, r), if (s.used) tints[s.letter] ?: Ink.text else Ink.muted, s.used, if (words) 5f else 3.5f)
        sats.firstOrNull { it.label == ringed }?.let { drawCircle(Ink.text, (if (words) 11 else 9).dp.toPx(), skyAt(it, c, r), style = Stroke(1.5.dp.toPx())) }
    }
}

/** One satellite: how far away it is now, then everything known of it. A swipe sideways goes to the next one round the sky. */
@Composable
private fun OneSatellite(s: Sat, sats: List<Sat>, heard: Boolean, rate: Double?, go: (String) -> Unit, back: () -> Unit) {
    Named(NameTag.ONE_SATELLITE_V3)
    val ctx = LocalContext.current; val here = sats.any { it.label == s.label }
    val round by rememberUpdatedState(sats.sortedBy { it.azimuthDeg }); val at by rememberUpdatedState(s); val open by rememberUpdatedState(go)
    fun step(by: Int) { val i = round.indexOfFirst { it.label == at.label }; if (round.isNotEmpty()) open(round[Math.floorMod((if (i < 0) round.indexOfFirst { it.azimuthDeg >= at.azimuthDeg }.coerceAtLeast(0) else i + by), round.size)].label) }
    val slide = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); val still = calm()
    val orbit = SatFacts.orbit(s.system, s.svid); val fleet = SatFacts.fleet(s.system); val km = rangeOf(s)
    val craft = GnssTable.get(ctx)[s.label]; val today = GnssTable.fleet(ctx, s.letter)
    LookPage(s.fullName(), back) {
        Column(Modifier.fillMaxWidth().graphicsLayer { translationX = slide.value; alpha = 1f - (kotlin.math.abs(slide.value) / size.width).coerceAtMost(0.7f) }.pointerInput(Unit) {
            var gone = 0f
            // What's there moves with the finger, a third as far, and the next one comes from the other side.
            detectHorizontalDragGestures(onDragStart = { gone = 0f }, onDragCancel = { scope.launch { slide.animateTo(0f) } }, onDragEnd = {
                val by = if (gone < -56.dp.toPx()) 1 else if (gone > 56.dp.toPx()) -1 else 0
                scope.launch { if (by != 0) { step(by); slide.snapTo(if (still) 0f else by * 72.dp.toPx()) }; slide.animateTo(0f) }
            }) { c, dx -> c.consume(); gone += dx; if (!still) scope.launch { slide.snapTo(gone / 3) } }
        }.semantics { customActions = listOf(CustomAccessibilityAction("Next satellite") { step(1); true }, CustomAccessibilityAction("Satellite before") { step(-1); true }) }) {
            Box(Modifier.fillMaxWidth().padding(bottom = 12.dp), Alignment.Center) { SkyPlot(if (here) sats else sats + s, s.label, Modifier.widthIn(max = 176.dp), words = false) { if (it != null) go(it) } }
            FitTitle("%,d km".format(Locale.ROOT, km.toInt()), L.figure.size, weight = 400)
            LookText((if (here) "away from you" + (rate?.let { r -> if (kotlin.math.abs(r) < 0.05) ", and keeping its distance" else ", and %.1f km %s every second".format(Locale.ROOT, kotlin.math.abs(r), if (r < 0) "closer" else "farther") } ?: "")
                else "away when it was last heard") + ". Its signal left it ${"%.0f".format(Locale.ROOT, km / SatFacts.C_KM_S * 1000)} thousandths of a second ago; Brocast allows for that.", Modifier.padding(bottom = 6.dp), Ink.text)
            LookRow("In your sky", "To the ${side(s.azimuthDeg)}, %.0f° round from north".format(Locale.ROOT, s.azimuthDeg), figure = "%.0f° up".format(Locale.ROOT, s.elevationDeg))
            LookRow("Signal", (if (s.cn0DbHz >= 35) "Strong" else if (s.cn0DbHz >= 25) "Fair" else "Weak") + if (!heard) ", too faint for the time just now" else if (s.used) ", used for the time" else ", in view but not used", figure = "%.0f dB-Hz".format(Locale.ROOT, s.cn0DbHz))
            LookRow("Orbit", orbit.name + ". " + orbit.words, figure = "%,d km".format(Locale.ROOT, orbit.heightKm))
            LookRow("Speed", "%.1f km a second".format(Locale.ROOT, orbit.speedKmS), figure = "%,d km/h".format(Locale.ROOT, (orbit.speedKmS * 3600 / 10).toInt() * 10))
            fleet?.let { f -> LookRow("Built in", f.operator, end = { for ((code, _) in f.countries) FlagRect(code, 19.dp, 14.dp) }, word = if (bigText()) null else f.countries.joinToString(", ") { it.second }) }
            craft?.let { c ->
                val launched = runCatching { java.time.LocalDate.parse(c.launched).let { d -> d.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale.UK) + " " + d.year } }.getOrNull()
                if (c.block.isNotEmpty() || c.name.isNotEmpty()) LookRow("Craft", c.name.ifEmpty { null }, word = c.block.replaceFirst('-', ' ').ifEmpty { null })
                launched?.let { LookRow("Launched", figure = it) }
                c.massKg?.let { LookRow("Weight", "In orbit today", figure = "%,d kg".format(Locale.ROOT, it.toInt())) }
            }
            if (today > 0) LookRow("Fleet", "${s.systemName} satellites with a signal number today", figure = "one of $today") else fleet?.let { LookRow("Fleet", "${s.systemName} satellites", word = "one of ${it.size}") }
            LookText("Swipe sideways for the next one round your sky. Its distance is worked out on this phone every second, from where it is in your sky and the height of its orbit. Craft, weight and fleet come from the IGS satellite table (International GNSS Service).", Modifier.padding(top = 10.dp), Ink.muted)
        }
    }
}

/** The sky in 3D with the screen to itself: the tuned picture, its own gestures and buttons, and the way back. */
@Composable
private fun Space(state: BenchState, gps: GpsTime, ringed: String?, ring: (String?) -> Unit, back: () -> Unit) {
    Named(NameTag.SPACE_V3)
    val ctx = LocalContext.current; val i = WindowInsets.safeDrawing.asPaddingValues(); val gaps = state.session?.gaps
    val here = gps.position ?: remember { if (state.satellitesOn(ctx)) lastPosition(ctx) else null }
    // Opens on its tour; a satellite tapped here stays the ringed one on the page.
    var picked by remember { mutableStateOf<String?>(null) }
    fun side(l: Dp) = maxOf(12.dp, l)
    Box(Modifier.fillMaxSize().background(SPACE)) {
        Sky3D(gps.sats, here, picked, { picked = it; if (it != null) ring(it) }, barClock(state), flat = null, side = 0.dp, fill = true, still = { gaps?.still == true },
            room = PaddingValues(start = side(i.calculateLeftPadding(LayoutDirection.Ltr)), top = i.calculateTopPadding(), end = side(i.calculateRightPadding(LayoutDirection.Ltr)), bottom = i.calculateBottomPadding() + 6.dp))
        Row(Modifier.padding(top = i.calculateTopPadding(), start = i.calculateLeftPadding(LayoutDirection.Ltr) + 7.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) { IconButton(Glyph.BACK, "Back", onClick = back) }
    }
}
