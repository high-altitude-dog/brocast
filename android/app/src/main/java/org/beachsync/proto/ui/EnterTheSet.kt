package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.beachsync.proto.DockBars
import org.beachsync.proto.DockState
import org.beachsync.proto.EntryFade
import org.beachsync.proto.FlowTime
import org.beachsync.proto.LibraryItem
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.MainActivity
import org.beachsync.proto.MeshView
import org.beachsync.proto.Playout
import org.beachsync.proto.Session
import org.beachsync.proto.SetBeats
import org.beachsync.proto.VizMap
import org.beachsync.proto.dockBars
import org.beachsync.proto.dockBlock
import org.beachsync.proto.dockHead
import org.beachsync.proto.dockState
import org.beachsync.proto.dockWait
import org.beachsync.proto.fmtDuration
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max

/*
 * Enter the set (hand-off 80, BL-090; Test features only): Home's dock in the visualiser's style. A header, the live strip (LiveSeam.kt),
 * and Play with what happens next. It shows the set as it plays for everyone, also while this phone is silent. It reads what the timing code already publishes.
 */

private val WAIT = Color(0xFF8B95A1)

/** What the dock knows of one set: its bars, and with its visual here the names of its sections. */
private class DockSet(val id: String, val bars: DockBars, val map: VizMap?) {
    companion object { var last: DockSet? = null }
}

@Stable
internal class DockView {
    var state by mutableStateOf(DockState.READY)
    var head by mutableStateOf("LIVE")
    var title by mutableStateOf("Enter the set")
    var detail by mutableStateOf("")
    var time by mutableStateOf("")
    var under by mutableStateOf("")
    var place by mutableDoubleStateOf(-1.0)   // the playhead, in bars; -1 for none
    var beats = 4
    var mark by mutableDoubleStateOf(-1.0)    // the bar line this phone comes in on
    var ring by mutableFloatStateOf(0f)       // how much of the wait for it is left
    // The same place in parts, for the new Home: "Drop, bar 166, beat 3" and the tempo; 0 and "" for none.
    var bar by mutableLongStateOf(0L)
    var beat by mutableIntStateOf(0)
    var bpm by mutableDoubleStateOf(0.0)
    var section by mutableStateOf("")
    var joinBar by mutableLongStateOf(0L)
    var hasBars = false
}

private fun dockSet(lib: LibraryStore, item: LibraryItem, beats: SetBeats?, nodes: SeamNodes?): DockSet {
    val seconds = max(item.seconds.toDouble(), nodes?.seconds?.toDouble() ?: 0.0)
    val bars = beats?.let { dockBars(it, seconds) } ?: DockBars(DoubleArray(0), DoubleArray(0), LongArray(0), IntArray(0))
    val map = if (nodes == null) null else runCatching { VizMap.parse(lib.visFile(item.id, "viz").readBytes()) }.getOrNull()
    return DockSet(item.id, bars, map)
}

/** The dock's state, kept up to date while the caller is on screen: the old Home's dock and the new Home's player both read it. */
@Composable
internal fun rememberDock(seam: SeamState, lib: LibraryStore?, playing: Pair<LibraryItem, Long>?, s: Session?, locked: Boolean, dueMissing: Boolean, hearNs: Double, cal: org.beachsync.proto.Calibration, sound: String, mesh: MeshView?): DockView {
    val v = remember { DockView() }
    var set by remember { mutableStateOf(DockSet.last) }   // there at once for the way back from the visualiser
    val item = playing?.first
    // The set's bars and layers, worked out again when its visual arrives, or its beats or a listener's correction change.
    LaunchedEffect(lib, item?.id) {
        if (lib == null || item == null) { set = null; return@LaunchedEffect }
        if (set?.id != item.id) set = null
        var made: List<Any?>? = null
        while (true) {
            val beats = lib.beats(item.id)
            val nodes = seam.nodes?.takeIf { it.id == item.id }
            val key = listOf(nodes, beats, beats?.fixes, beats?.bars, SetBeats.countBars)
            if (key != made) { set = withContext(Dispatchers.IO) { dockSet(lib, item, beats, nodes) }.also { DockSet.last = it }; made = key }
            delay(2000)
        }
    }
    val input = rememberUpdatedState(listOf(s, set, locked, dueMissing, hearNs, mesh, item, cal.source != org.beachsync.proto.CalSource.NONE, sound))
    // About 20 times a second, and only while the screen is on: the playhead moves some 5 dp a second.
    LaunchedEffect(lib) { while (true) { withFrameNanos { }; val i = input.value; look(v, lib, i[0] as Session?, i[1] as DockSet?, i[2] as Boolean, i[3] as Boolean, i[4] as Double, i[5] as MeshView?, i[6] as LibraryItem?, i[7] as Boolean, i[8] as String); delay(45) } }
    v.hasBars = (set?.bars?.size ?: 0) > 0
    return v
}

@Composable
internal fun EnterTheSet(seam: SeamState, lib: LibraryStore?, playing: Pair<LibraryItem, Long>?, s: Session?, locked: Boolean, dueMissing: Boolean, hearNs: Double, cal: org.beachsync.proto.Calibration, sound: String, mesh: MeshView?, listen: () -> Unit, openVisual: () -> Unit, openCalibration: () -> Unit) {
    val v = rememberDock(seam, lib, playing, s, locked, dueMissing, hearNs, cal, sound, mesh)
    val still = seam.still
    val enter = rememberEnter(seam, lib, openVisual)
    val shape = RoundedCornerShape(18.dp)
    val state = v.state
    Column(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xFF161B22), Color(0xFF0E1217))), shape).border(Tokens.Stroke.card.dp, Ink.cardBorder, shape).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(if (dockBlock(if (hearNs.isNaN()) Double.NaN else clockMs(), cal.plusMinusMs, cal.source != org.beachsync.proto.CalSource.NONE, sound) != null) v.head.replace(" · 4/4", "").let { if (s != null) it.substringBefore(" · ", it) + " · " + it.split(" · ").drop(1).filter { x -> !x.endsWith("BPM") }.joinToString(" · ") else it } else v.head, Modifier.weight(1f), Tokens.Text.valueSmall.style(if (state == DockState.PLAYING) Ink.accent else Ink.textSecondary).copy(fontSize = 10.5.sp, letterSpacing = 0.12.em), maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Only when something is in the way (user, 8 Dec): the ± itself is on the time card.
            val blocked = when {
                locked || (s != null && dueMissing) -> "DOWNLOADING ${(lib?.partPct ?: 0).coerceAtLeast(0)} %"
                else -> dockBlock(if (hearNs.isNaN()) Double.NaN else clockMs(), cal.plusMinusMs, cal.source != org.beachsync.proto.CalSource.NONE, sound)
            }
            val fixable = cal.source == org.beachsync.proto.CalSource.NONE && blocked?.endsWith("not measured") == true
            if (blocked != null && !(fixable && state == DockState.PLAYING)) BasicText(blocked, Modifier.padding(start = 8.dp).clickable(enabled = fixable, role = Role.Button, onClickLabel = "Measure the $sound", onClick = openCalibration).border(Tokens.Stroke.control.dp, Ink.warn.copy(alpha = 0.6f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp), Tokens.Text.valueSmall.style(Ink.warn).copy(fontSize = 10.5.sp), maxLines = 1)
        }
        // Each sound where it is, scrolling with the music. The 32-bar roll of hand-off 80 lit a whole bar for one sound in it: worse and inaccurate (user, 26 Dec).
        LiveSeam(seam, lib, openVisual)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DockButton(s != null, state, locked, v, still) {
                pressPlay(seam, s, v, listen)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).clickable(enabled = seam.nodes != null, role = Role.Button, onClickLabel = "Open the visualiser", onClick = enter), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(v.title, style = Tokens.Text.bodyStrong.style().copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(v.detail, if (v.detail.endsWith("not set")) Modifier.clickable(role = Role.Button, onClickLabel = "Measure the $sound", onClick = openCalibration) else Modifier, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (v.time.isNotEmpty()) Column(Modifier.padding(start = 8.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(v.time, style = Tokens.Text.value.style().copy(fontSize = 15.sp), maxLines = 1)
                if (v.under.isNotEmpty()) BasicText(v.under, style = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 10.5.sp), maxLines = 1)
            }
        }
    }
}

/** Play or Stop. A second tap on Play mustn't land on the strip and open Visuals; with bars, the music comes in on one. */
internal fun pressPlay(seam: SeamState, s: Session?, v: DockView, listen: () -> Unit) {
    if (s == null) seam.deafUntil = android.os.SystemClock.elapsedRealtime() + 800
    listen()
    if (s == null && v.hasBars) MainActivity.session?.let { EntryFade.begin(it) }
}

/** Everything the dock says at this moment. UI thread; reads only. */
private fun look(v: DockView, lib: LibraryStore?, s: Session?, set: DockSet?, locked: Boolean, dueMissing: Boolean, hearNs: Double, mesh: MeshView?, item: LibraryItem?, measured: Boolean, sound: String) {
    val boot = Session.nowBoot()
    val ear = lib?.let { earAt(it, boot) }?.takeIf { it.first.id == item?.id }
    val at = ear?.second
    val bars = set?.bars?.takeIf { it.size > 0 && set.id == ear?.first?.id }
    val entry = EntryFade.now?.takeIf { it.run === s }
    val from = entry?.from ?: 0L
    val entering = entry != null && (from == 0L || boot < from)
    val last = s?.play?.lastHeardBoot ?: Long.MIN_VALUE
    val heard = last != Long.MIN_VALUE && boot - last <= Playout.HEARD_GAP_NS
    val clock = clockMs()
    val state = dockState(s != null, entering, FlowTime.fit() != null, clock, locked || (s != null && dueMissing && !heard))
    v.state = state

    val i = if (at != null && bars != null) bars.index(at).takeIf { it >= 0 } else null
    v.beats = i?.let { bars!!.beats[it] } ?: 4
    v.place = if (at != null && bars != null) bars.place(at) else -1.0
    // The line to come in on: the one chosen, or the one Play would get now, by how long the last start took.
    val line = when {
        at == null || bars == null -> null
        state == DockState.ENTERING && from != 0L -> bars.index(at + (from - boot) / 1e9 + 0.05).takeIf { it >= 0 }
        state == DockState.READY -> bars.after(at + EntryFade.soonestS)
        else -> null
    }
    v.mark = line?.toDouble() ?: -1.0
    v.ring = if (state != DockState.ENTERING) 0f else if (from == 0L) 1f else ((from - boot).toDouble() / (from - entry!!.asked)).coerceIn(0.0, 1.0).toFloat()
    val number = (if (state == DockState.ENTERING) line else i)?.let { bars!!.number[it] }
    val bpm = i?.let { v.beats * 60.0 / (bars!!.to[it] - bars.from[it]) } ?: 0.0
    val starts = startsAt(lib)
    v.head = if (starts != null) "ON AIR AT $starts" else dockHead(state, number, v.beats, bpm)
    v.bar = i?.let { bars!!.number[it] + 1 } ?: 0L
    v.beat = i?.let { floor((v.place - it) * v.beats).toInt().coerceIn(0, v.beats - 1) + 1 } ?: 0
    v.bpm = bpm
    v.section = at?.let { set?.map?.at((it * 1000).toLong())?.section } ?: ""
    v.joinBar = line?.let { bars!!.number[it] + 1 } ?: 0L

    val changing = HomeCards.changing
    v.title = when {
        changing -> "Changing over"
        state == DockState.PLAYING -> item?.let { org.beachsync.proto.setName(it.title, it.artist.ifEmpty { lib?.artistOf(it.id)?.first.orEmpty() }) }?.ifEmpty { null } ?: "Playing"
        state == DockState.ENTERING -> "Coming in on the bar…"
        state == DockState.WAITING -> "Waiting for the clock"
        state == DockState.DOWNLOADING -> "Getting the next minute"
        else -> "Enter the set"
    }
    v.detail = when {
        changing -> "back in a moment"
        state == DockState.PLAYING -> if (StationQuiet.quiet) "from what you have" else (if (!measured && clock <= org.beachsync.proto.DOCK_WAIT_MS) null else at)?.let { set?.map?.at((it * 1000).toLong())?.section?.ifEmpty { null } }?.uppercase() ?: org.beachsync.proto.dockStep(clock, hearNs / 1e6, measured, sound, "±" + fmtDuration(hearNs))
        state == DockState.ENTERING -> if (from == 0L) "getting the music ready" else "${tenths((from - boot) / 1e9)} s · fading in over 1 bar"
        state == DockState.WAITING -> if (clock.isNaN()) "getting time" else "you'd be ±${fmtDuration(clock * 1e6)} out"
        state == DockState.DOWNLOADING -> if (mesh == null) "the set due now is downloading" else dockWait(mesh.listenerPeers.count { it.toYouKbps > 0 }, mesh.stations.any { it.toYouKbps > 0 },
            item?.let { if (it.seconds > 0) it.bytes * 60 / it.seconds else 0L } ?: 0L, mesh.peers.sumOf { it.toYouKbps })
        line != null && at != null -> "comes in on bar ${bars!!.number[line] + 1} · in\u00A0${tenths(bars.from[line] - at)}\u00A0s"
        starts != null -> "it starts by itself at $starts"
        else -> "within ±${if (hearNs.isNaN()) "—" else fmtDuration(hearNs)} of everyone"
    }
    v.time = at?.let { setTime(it.toLong()) } ?: ""
    v.under = when {
        state == DockState.PLAYING && i != null -> "BAR ${bars!!.number[i] + 1}.${floor((v.place - i) * v.beats).toInt().coerceIn(0, v.beats - 1) + 1}"
        (item?.seconds ?: 0) > 0 -> "of ${setTime(item!!.seconds)}"
        else -> ""
    }
}

/** When the station's first sound is heard, on this phone's clock, while nothing is on air yet; null once it's on. Play waits for it by itself. */
internal fun startsAt(lib: LibraryStore?): String? {
    val utc = FlowTime.fit()?.utcAt(Session.nowBoot()) ?: (System.currentTimeMillis() * 1_000_000L)
    val s = lib?.let { org.beachsync.proto.silentForSeconds(it.editions, it.dMs, utc) } ?: 0L
    return if (s > 0) hhmm(utc + s * 1_000_000_000L) else null
}

/** Flowtime's own ± now, in ms; NaN with no clock. */
internal fun clockMs(): Double = FlowTime.fit()?.errAt(org.beachsync.proto.Session.nowBoot())?.div(1e6) ?: Double.NaN

private fun tenths(s: Double) = "%.1f".format(Locale.ROOT, max(0.0, s))

@Composable
internal fun DockButton(running: Boolean, state: DockState, locked: Boolean, v: DockView, still: Boolean, onClick: () -> Unit) {
    val waiting = !running && (state == DockState.WAITING || state == DockState.DOWNLOADING)
    val off = !running && locked   // nothing to play yet
    var turn by remember { mutableFloatStateOf(0f) }
    if (waiting && !still) LaunchedEffect(Unit) { while (true) { withFrameNanos { turn = (it / 1_000_000L % 1200L) * 0.3f }; delay(30) } }
    val accent = Ink.accent
    val say = when { running && state == DockState.ENTERING -> "Stop. Coming in on the next bar"; running -> "Stop"; off -> "Play, not yet: the set due now is downloading"; waiting -> "Play, though the clock isn't ready"; else -> "Play" }
    Canvas(Modifier.size(52.dp).clip(CircleShape).clickable(enabled = !off, role = Role.Button, onClick = onClick).semantics { contentDescription = say }) {
        val mid = center
        val entering = running && state == DockState.ENTERING
        drawCircle(if (waiting) WAIT else accent, if (entering) 21.dp.toPx() else 25.dp.toPx(), mid)
        if (entering) drawArc(accent, -90f, 360f * v.ring, false, Offset(1.5.dp.toPx(), 1.5.dp.toPx()), Size(size.width - 3.dp.toPx(), size.height - 3.dp.toPx()), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        when {
            running -> 15.dp.toPx().let { q -> drawRoundRect(Ink.onAccent, Offset(mid.x - q / 2, mid.y - q / 2), Size(q, q), CornerRadius(2.dp.toPx())) }
            waiting -> 9.dp.toPx().let { r -> drawArc(Ink.onAccent, turn - 60f, 280f, false, Offset(mid.x - r, mid.y - r), Size(2 * r, 2 * r), style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round)) }
            else -> 9.dp.toPx().let { r -> drawPath(Path().apply { moveTo(mid.x - r * 0.7f, mid.y - r); lineTo(mid.x + r * 1.05f, mid.y); lineTo(mid.x - r * 0.7f, mid.y + r); close() }, Ink.onAccent) }
        }
    }
}
