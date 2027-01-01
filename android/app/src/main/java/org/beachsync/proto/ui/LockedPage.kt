package org.beachsync.proto.ui

import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * The page over the lock screen (docs/locked.md): one dial with four faces, a headline for each, and buttons a thumb can find. Black, for the battery and the
 * night. It draws only when a figure changes: the seconds once a second, the four beat dots once a beat, the ring once in 12 to 75 s. Nothing runs every frame,
 * except for the moment after a touch, and not even that once the sound has had a gap ([LockLook.still]).
 */

private enum class Face(val label: String) { MUSIC("left"), TIME("time"), PEOPLE("with you"), NEXT("next") }
private const val HOLD_MS = 900L
private const val REACT_MS = 3000L   // the engine takes one reaction in 3 s

private fun words(size: Float, colour: Color = Ink.textSecondary, weight: Int = 400) = Tokens.Text.body.style(colour).copy(fontSize = size.sp, lineHeight = (size * 1.35f).sp, fontWeight = FontWeight(weight))
private fun big(size: Float, colour: Color = Ink.text) = Tokens.Text.screenTitle.style(colour).copy(fontSize = size.sp, lineHeight = (size * 1.08f).sp, letterSpacing = (-0.035).em)
private fun round(c: Offset, r: Float, turns: Double) = Offset(c.x + r * sin(2 * PI * turns).toFloat(), c.y - r * cos(2 * PI * turns).toFloat())

@Composable
internal fun LockedPage(l: LockLook, set: LockSet?, quiet: () -> Unit, stop: () -> Unit, satellites: () -> Unit, open: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Flags.init(ctx) }
    val calm = l.still || ScreenPrefs.noFlashing || remember { runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
    var face by rememberSaveable { mutableStateOf(Face.MUSIC) }
    Named(when (face) { Face.MUSIC -> NameTag.LOCK_MUSIC; Face.TIME -> NameTag.LOCK_TIME; Face.PEOPLE -> NameTag.LOCK_PEOPLE; Face.NEXT -> NameTag.LOCK_NEXT })
    val turn = { by: Int -> face = Face.entries[Math.floorMod(face.ordinal + by, Face.entries.size)] }
    val ripple = remember { Animatable(1f) }

    val dial: @Composable (Modifier) -> Unit = { m ->
        BoxWithConstraints(m.pointerInput(Unit) {
            var pulled = 0f
            detectHorizontalDragGestures(onDragStart = { pulled = 0f }, onDragEnd = { if (!PocketGuard.blocked()) { if (pulled < -40.dp.toPx()) turn(1) else if (pulled > 40.dp.toPx()) turn(-1) } }) { c, dx -> c.consume(); pulled += dx }
        }, Alignment.Center) {
            val side = minOf(maxWidth, maxHeight, 420.dp)
            Box(Modifier.size(side).drawBehind { ripple.value.let { x -> if (x < 1f) drawCircle(l.tint.copy(alpha = 0.7f * (1 - x)), size.minDimension / 2 * (0.72f + 0.28f * x), style = Stroke(2.dp.toPx())) } }) {
                Crossfade(face, Modifier.fillMaxSize(), if (calm) snap() else tween(160), label = "face") { f ->
                    when (f) { Face.MUSIC -> MusicDial(l, set, side, calm); Face.TIME -> TimeDial(l, side, calm); Face.PEOPLE -> PeopleDial(l, side); Face.NEXT -> NextDial(l, side) }
                }
            }
        }
    }
    val rest: @Composable (Modifier) -> Unit = { m ->
        Column(m, Arrangement.spacedBy(16.dp)) {
            Headline(l, face, satellites)
            Facts(l, face) { face = it }
            if (l.reactions != null && ReactPrefs.send) Reactions(l) { if (!calm) { ripple.snapTo(0f); ripple.animateTo(1f, tween(500)) } }
            Row(Modifier.fillMaxWidth().height(58.dp), Arrangement.spacedBy(12.dp)) {
                QuietButton(l, calm, Modifier.weight(1f).fillMaxHeight(), quiet, stop)
                Box(Modifier.fillMaxHeight().border(1.dp, Ink.muted, CircleShape).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Unlock and open Brocast") { if (!PocketGuard.blocked()) open() }.padding(horizontal = 26.dp), Alignment.Center) {
                    BasicText("Unlock", style = words(17f, Ink.text, 500))
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(horizontal = 24.dp, vertical = 14.dp)) {
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(32.dp)) {
            dial(Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.SpaceBetween) { Top(l); rest(Modifier.fillMaxWidth()) }
        } else Column(Modifier.fillMaxSize().widthIn(max = 560.dp).align(Alignment.TopCenter)) {
            Top(l)
            dial(Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp))
            rest(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Top(l: LockLook) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        BasicText(l.clock, style = big(46f))
        Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(1.dp), Alignment.End) {
            Row(Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Mark(l.sync.mark, tint(l))
                BasicText(l.sync.words, style = words(15f, Ink.text, 500))
            }
            if (l.battery >= 0) BasicText("${l.battery} % battery", style = words(13f, Ink.muted))
        }
    }
}

private fun tint(l: LockLook) = when (l.syncLook) { SyncLook.STATION -> l.tint; SyncLook.NEUTRAL -> Ink.textSecondary; SyncLook.WARN -> Ink.warn; SyncLook.DANGER -> Ink.danger }

/** The state's own shape, so that colour never carries it alone. */
@Composable
private fun Mark(m: SyncMark, c: Color) = Canvas(Modifier.size(10.dp)) {
    val w = 1.8.dp.toPx(); val r = size.minDimension / 2
    when (m) {
        SyncMark.DOT -> drawCircle(c)
        SyncMark.RING, SyncMark.LOCK -> drawCircle(c, r - w / 2, style = Stroke(w))
        SyncMark.TRIANGLE -> drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(r, 0f); lineTo(2 * r, 1.8f * r); lineTo(0f, 1.8f * r); close() }, c)
        SyncMark.CROSS -> { drawLine(c, Offset.Zero, Offset(2 * r, 2 * r), w, StrokeCap.Round); drawLine(c, Offset(2 * r, 0f), Offset(0f, 2 * r), w, StrokeCap.Round) }
    }
}

@Composable
private fun Headline(l: LockLook, face: Face, satellites: () -> Unit) {
    val (title, one, two) = when (face) {
        Face.MUSIC -> Triple(l.title, l.artist, if (l.totalMs > 0) "${countText(l.setMs)} in, ${leftText(l.totalMs - l.setMs)} left" else "")
        Face.TIME -> Triple(if (l.figure == "—") "Getting the time" else "Within ${l.figure}", l.source, listOf(l.gaps, l.output).filter { it.isNotEmpty() }.joinToString(" · "))
        Face.PEOPLE -> Triple(withYou(l.phones, l.station), l.cameFrom, l.rates)
        Face.NEXT -> Triple(if (l.nextTitle.isEmpty()) "Nothing after this yet" else "Then ${l.nextTitle}", l.nextLine, l.keptLine)
    }
    // The same height on every face, so the buttons never move under a thumb.
    Row(Modifier.fillMaxWidth().heightIn(min = 96.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(3.dp)) {
            BasicText(title, Modifier.semantics { heading() }, big(if (title.length > 30) 20f else if (title.length > 20) 23f else 29f), maxLines = if (title.length > 30) 2 else 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (face == Face.MUSIC && l.country != null) { FlagRect(l.country, 22.dp, 16.dp); Spacer(Modifier.width(8.dp)) }
                BasicText(one, style = words(16f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicText(two, style = words(16f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (face == Face.TIME && l.satellites != null) Box(
            Modifier.size(56.dp, 48.dp).toggleable(l.satellites, role = Role.Switch) { if (!PocketGuard.blocked()) satellites() }.semantics { contentDescription = "Satellites" }, Alignment.CenterEnd,
        ) { SatellitesSwitch(l.satellites) }
    }
}

/** The four headlines side by side: each is always there, and a tap turns the dial to it. */
@Composable
private fun Facts(l: LockLook, face: Face, pick: (Face) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        for (f in Face.entries) {
            val on = f == face
            val value = when (f) { Face.MUSIC -> if (l.totalMs > 0) leftText(l.totalMs - l.setMs) else "—"; Face.TIME -> l.figure; Face.PEOPLE -> "${l.phones}"; Face.NEXT -> l.nextAt }
            Column(Modifier.weight(if (f == Face.PEOPLE) 0.85f else 1f).heightIn(min = 52.dp).selectable(on, role = Role.Tab) { if (!PocketGuard.blocked()) pick(f) }, Arrangement.spacedBy(1.dp)) {
                Box(Modifier.fillMaxWidth().height(2.5.dp).background(if (on) Ink.text else Ink.faint, RoundedCornerShape(2.dp)))
                BasicText(value, Modifier.padding(top = 8.dp), words(17f, if (on) Ink.text else Ink.textSecondary, if (on) 700 else 500).copy(lineHeight = 21.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(f.label, style = words(13f, if (on) Ink.textSecondary else Ink.muted).copy(lineHeight = 16.sp), maxLines = 1)
            }
        }
    }
}

@Composable
private fun Reactions(l: LockLook, sent: suspend () -> Unit) {
    val scope = rememberCoroutineScope(); val haptic = LocalHapticFeedback.current
    var resting by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(62.dp).alpha(if (resting) 0.45f else 1f), Arrangement.SpaceBetween) {
        for (i in EMOJI.indices) if (i != FACE) {
            val n = l.reactions?.getOrNull(i) ?: 0
            Box(Modifier.size(62.dp).clip(CircleShape).background(Ink.surface).clickable(!resting, role = Role.Button) {
                if (PocketGuard.blocked()) return@clickable
                PearsEngine.react(i); haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                resting = true
                scope.launch { launch { sent() }; delay(REACT_MS); resting = false }
            }.semantics(mergeDescendants = true) { contentDescription = "Send ${REACT_NAMES[i]}" + if (n > 0) ", $n in the last minute" else "" }, Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    ReactGlyph(i, 26.dp)
                    if (n > 0) BasicText("$n", Modifier.clearAndSetSemantics {}, words(12f).copy(lineHeight = 14.sp))
                }
            }
        }
    }
}

/** A tap makes this phone quiet, or brings the sound back; held for 0.9 s it stops the music. */
@Composable
private fun QuietButton(l: LockLook, calm: Boolean, modifier: Modifier, quiet: () -> Unit, stop: () -> Unit) {
    val scope = rememberCoroutineScope(); val haptic = LocalHapticFeedback.current
    val held = remember { Animatable(0f) }
    val tapped by rememberUpdatedState(quiet); val stopped by rememberUpdatedState(stop); val slow by rememberUpdatedState(calm)
    val fill = if (l.quiet) l.tint else Ink.surface
    val ink = if (l.quiet) Ink.onAccent else Ink.text
    Column(
        modifier.clip(CircleShape).background(fill).border(1.dp, if (l.quiet) Color.Transparent else l.tint.copy(alpha = 0.7f), CircleShape)
            .drawBehind { if (held.value > 0f) drawRect(Ink.danger.copy(alpha = 0.55f), size = Size(size.width * held.value, size.height)) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    if (PocketGuard.blocked()) { waitForUpOrCancellation(); return@awaitEachGesture }
                    val job = scope.launch { if (slow) { delay(150); held.snapTo(0.5f) } else { delay(150); held.animateTo(1f, tween((HOLD_MS - 150).toInt(), easing = LinearEasing)) } }
                    val up = withTimeoutOrNull(HOLD_MS) { waitForUpOrCancellation() != null }
                    job.cancel(); scope.launch { held.snapTo(0f) }
                    if (up == null) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); stopped(); waitForUpOrCancellation() } else if (up) tapped()
                }
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(if (l.quiet) "Bring the sound back" else "Make this phone quiet") { tapped(); true }
                customActions = listOf(CustomAccessibilityAction("Stop the music") { stopped(); true })
            },
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        BasicText(if (l.quiet) "Hear it" else "Make it quiet", style = words(17f, ink, 700).copy(lineHeight = 21.sp))
        BasicText("hold to stop", style = words(12.5f, if (l.quiet) ink else Ink.muted).copy(lineHeight = 15.sp))
    }
}

// ---- The four faces ----

/** The set as a ring: what's played in the station's colour, the next drop in white. In the middle, the time to it, and the beat. */
@Composable
private fun MusicDial(l: LockLook, set: LockSet?, side: Dp, calm: Boolean) {
    val next = if (l.totalMs > 0) countdownAt(set?.parts.orEmpty(), l.setMs, l.totalMs) else null
    val played = if (l.totalMs > 0) (l.setMs * RING / l.totalMs).toInt() else 0
    val lit = if (next == null || next.from < 0) IntRange.EMPTY else (next.from * RING / l.totalMs).toInt()..((next.to - 1) * RING / l.totalMs).toInt()
    Box(Modifier.fillMaxSize().alpha(if (l.quiet) 0.4f else 1f)) { Ring(set?.heights, played, lit, l.tint) }
    Column(Modifier.fillMaxSize().semantics(mergeDescendants = true) {}, Arrangement.Center, Alignment.CenterHorizontally) {
        val large = with(LocalDensity.current) { (side * 0.225f).toSp() }   // by the dial, not the phone's text size: it has to fit inside
        if (l.quiet) { BasicText("Quiet", style = big(40f)); BasicText("still in step", style = words(16f)); return@Column }
        if (next == null) { BasicText("Live", style = big(40f)); return@Column }
        val ms = next.atMs - l.setMs
        BasicText(next.label, style = words(16f))
        BasicText(countText(ms), style = big(40f).copy(fontSize = if (ms >= 3_600_000) large * 0.68f else large, lineHeight = large * 1.05f, fontFeatureSettings = "tnum"), maxLines = 1)
        Spacer(Modifier.height(10.dp))
        BeatDots(l.tint, calm)
    }
}

@Composable
private fun Ring(heights: FloatArray?, played: Int, lit: IntRange, tint: Color) = Canvas(Modifier.fillMaxSize()) {
    val r1 = size.minDimension / 2 - 3.dp.toPx(); val r0 = r1 * 0.78f; val w = (2 * PI * r0 / RING * 0.68).toFloat()
    for (i in 0 until RING) {
        val at = (i + 0.5) / RING
        val c = if (i < played) tint else if (i in lit) Ink.text else Ink.muted.copy(alpha = 0.62f)
        drawLine(c, round(center, r0, at), round(center, r0 + (r1 - r0) * (0.1f + 0.9f * (heights?.get(i) ?: FLAT)), at), w, StrokeCap.Round)
    }
    drawCircle(Ink.text, 3.5.dp.toPx(), round(center, r0 - 9.dp.toPx(), played.toDouble() / RING))
}

/** The beat, once a beat: worked out off the main thread, and only the dots are drawn again. Gone when the page has to keep still. */
@Composable
private fun BeatDots(tint: Color, calm: Boolean) {
    var beat by remember { mutableIntStateOf(-1) }
    var beats by remember { mutableIntStateOf(4) }
    if (!calm) LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            while (true) {
                val lib = LibraryStore.existing()
                val p = lib?.let { earAt(it, Session.nowBoot()) }?.let { (item, s) -> lib.beats(item.id)?.at(s * 48000.0) }
                beat = p?.beatInBar ?: -1
                if (p == null) { delay(1000); continue }
                beats = p.beats
                delay(((1 - p.beatFrac) * 60_000 / p.bpm).toLong().coerceIn(40, 2000) + 3)
            }
        }
    }
    Canvas(Modifier.size(120.dp, 12.dp)) {
        if (calm || beat < 0) return@Canvas
        val gap = 20.dp.toPx(); val x0 = center.x - gap * (beats - 1) / 2
        for (i in 0 until beats) drawCircle(if (i == beat) tint else Ink.faint, if (i == beat) 5.5.dp.toPx() else 3.5.dp.toPx(), Offset(x0 + i * gap, center.y))
    }
}

/** The sky over the phone. The rim is lit while satellites set the time. */
@Composable
private fun TimeDial(l: LockLook, side: Dp, calm: Boolean) {
    val measure = rememberTextMeasurer()
    val label = words(12f, Ink.muted)
    // The round sky fills with the colour of whatever gives the time: a short burst, at most every 20 s, and never with [calm].
    val flood = if (FloodPrefs.onLock && l.figure != "—") rememberClockFlood(null, true, 30, 500L, 20_000_000_000L, MainActivity.session?.gaps) else null
    Canvas((if (flood != null && !calm) Modifier.fillMaxSize().flood(flood, null, Color.Black, Ink.faint) else Modifier.fillMaxSize()).semantics { contentDescription = "The satellites over this phone: ${l.sats.count { it.used }} in use, ${l.sats.size} seen" }) {
        val r = size.minDimension / 2 - 5.dp.toPx()
        drawCircle(if (l.leads) l.tint else Ink.faint, r, style = Stroke((if (l.leads) 2 else 1).dp.toPx()))
        drawCircle(Ink.faint, r / 2, style = Stroke(1.dp.toPx()))
        if (l.satellites != true) return@Canvas
        for ((i, w) in listOf("N", "E", "S", "W").withIndex()) { val t = measure.measure(w, label); val p = round(center, r - 14.dp.toPx(), i / 4.0); drawText(t, topLeft = p - Offset(t.size.width / 2f, t.size.height / 2f)) }
        for (s in l.sats) {
            val p = round(center, r * (90 - s.elevationDeg.coerceIn(0f, 90f)) / 90 * 0.94f, s.azimuthDeg / 360.0)
            val rad = (3.5f + 5f * ((s.cn0DbHz - 15) / 30).coerceIn(0f, 1f)).dp.toPx(); val c = satColour(s)
            if (s.used) { drawCircle(c, rad, p); drawCircle(c.copy(alpha = 0.5f), rad + 4.dp.toPx(), p, style = Stroke(1.dp.toPx())) } else drawCircle(c, rad, p, style = Stroke(1.6.dp.toPx()))
        }
    }
    val say = when { l.satellites == null -> "No satellites:\nBrocast may not use your location"; !l.satellites -> "Satellites are off"; l.sats.isEmpty() -> "No satellites seen yet"; else -> null }
    if (say != null) Box(Modifier.fillMaxSize(), Alignment.Center) { BasicText(say, Modifier.widthIn(max = side * 0.7f), words(16f).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center)) }
}

/** This phone in the middle, phones on the same Wi-Fi on the inner ring, the rest on the outer one. A line in colour brings music now. No names. */
@Composable
private fun PeopleDial(l: LockLook, side: Dp) {
    val measure = rememberTextMeasurer()
    val you = words(14f, Ink.onAccent, 700); val more = words(14f, Ink.textSecondary, 500)
    val shown = l.peers.take(12)
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "${withYou(l.phones, l.station)}, ${l.peers.count { it.near }} on this Wi-Fi" }) {
        val node = (if (shown.size > 8) 14 else 18).dp.toPx(); val out = size.minDimension / 2 - node - 2.dp.toPx(); val near = out * 0.54f
        drawCircle(Ink.faint, out, style = Stroke(1.dp.toPx())); drawCircle(Ink.faint, near, style = Stroke(1.dp.toPx()))
        val at = shown.indices.map { round(center, if (shown[it].near) near else out, it.toDouble() / shown.size + if (l.station) 0.0 else 0.07) }
        for ((p, o) in shown.zip(at)) drawLine(if (p.sends) l.tint else if (p.gets) Ink.textSecondary else Ink.faint, center, o, (if (p.sends) 3f else 1.5f).dp.toPx())
        for ((p, o) in shown.zip(at)) {
            drawCircle(Color.Black, node + 3.dp.toPx(), o)
            if (p.station) drawRoundRect(l.tint, o - Offset(node * 0.8f, node * 0.8f), Size(node * 1.6f, node * 1.6f), CornerRadius(5.dp.toPx()))
            else if (!drawFlagRound(p.country, o, node)) { drawCircle(Ink.track, node, o); drawCircle(Ink.muted, node, o, style = Stroke(1.dp.toPx())) }
        }
        drawCircle(Color.Black, 31.dp.toPx()); drawCircle(l.tint, 27.dp.toPx())
        measure.measure("you", you).let { drawText(it, topLeft = center - Offset(it.size.width / 2f, it.size.height / 2f)) }
        if (l.peers.size > shown.size) measure.measure("and ${l.peers.size - shown.size} more", more).let { drawText(it, topLeft = Offset(center.x - it.size.width / 2f, center.y + 38.dp.toPx())) }
    }
}

/** The next twelve hours on a clock: the set that's playing in colour, the next in white, thin where a set isn't on this phone yet. */
@Composable
private fun NextDial(l: LockLook, side: Dp) {
    val measure = rememberTextMeasurer()
    val zone = remember { java.util.TimeZone.getDefault() }
    val strong = words(14f, Ink.textSecondary, 500); val weak = words(14f, Ink.muted)
    fun turns(ms: Long) = Math.floorMod(ms + zone.getOffset(ms), 43_200_000L) / 43_200_000.0
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "The next twelve hours: ${l.arcs.size} sets" }) {
        val w = 24.dp.toPx(); val r = size.minDimension / 2 - w / 2 - 2.dp.toPx()
        drawCircle(Ink.faint.copy(alpha = 0.6f), r, style = Stroke(2.dp.toPx()))
        l.arcs.forEachIndexed { i, a ->
            val sweep = ((a.toMs - a.fromMs) / 43_200_000f * 360f - 1.6f).coerceAtLeast(0.8f)
            drawArc(if (a.now) l.tint else if (i == 1) Ink.text else Ink.muted.copy(alpha = 0.62f), (turns(a.fromMs) * 360 - 90 + 0.8).toFloat(), sweep, false, center - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(if (a.here) w else w * 0.3f))
        }
        for (h in 0 until 12) { val t = measure.measure("${if (h == 0) 12 else h}", if (h % 3 == 0) strong else weak); val p = round(center, r - w / 2 - 17.dp.toPx(), h / 12.0); drawText(t, topLeft = p - Offset(t.size.width / 2f, t.size.height / 2f)) }
        drawLine(Ink.text, center, round(center, r - w / 2 - 34.dp.toPx(), l.zoneSeconds % 43_200 / 43_200.0), 3.dp.toPx(), StrokeCap.Round)
        drawCircle(Ink.text, 5.dp.toPx())
    }
}
