package org.beachsync.proto.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.Session
import org.beachsync.proto.SetBeats
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The Live Seam (Test features only): a strip in the Now Playing card, shown while music plays and the set at the ear has its whole visual
 * on this phone. It draws that set's own nodes as they sound, on flowtime. Tap or swipe up to open the visualiser, landing on a bar line;
 * the visualiser folds back into the strip on the way out. Nothing here touches the audio.
 */
private const val SPAN_S = 3.2
private const val STILL_NODES = 420
// Instrument lane colours: not in design/tokens.json, so mirrored from the visualiser page (visualiser/looks/look-nodes.js `insts`, and the dock in design/handoff-70.md).
private val COLOURS = mapOf(
    "kick" to Color(0xFFFF5A36), "snare" to Color(0xFFFFB62E), "hats" to Color(0xFF49D8FF), "bass" to Color(0xFF7C8CFF),
    "vocals" to Color(0xFFFF6FB5), "melodic" to Color(0xFF3FE0A0), "noise" to Color(0xFFB8E04A),
    "chords" to Color(0xFF3FE0A0), "lead" to Color(0xFFFFF07A), "pad" to Color(0xFFC77DFF),   // Visuals 2.0 split of melodic
)

internal class SeamNodes(val id: String, val t: FloatArray, val inst: ByteArray, val y: FloatArray, val amp: FloatArray, val seconds: Float, val colours: List<Color>, val ref: FloatArray, val names: List<String>, val plain: Boolean = false)

/** The nodes the strip needs, or null unless the file is complete: a file still being copied has arrays that run past its end. */
private fun loadSeamNodes(id: String, f: File): SeamNodes? = runCatching {
    val raw = f.readBytes()
    val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
    if (raw.size < 12 || String(raw, 0, 4, Charsets.US_ASCII) != "BNOD") return null
    val headerSize = b.getInt(8)
    val header = JSONObject(String(raw, 12, headerSize, Charsets.UTF_8))
    val base = 12 + headerSize
    val fields = header.getJSONArray("fields")
    val offsets = HashMap<String, Int>()
    for (i in 0 until fields.length()) {
        val field = fields.getJSONObject(i)
        if (base.toLong() + field.getLong("offset") + field.getLong("bytes") > raw.size) return null
        offsets[field.getString("name")] = base + field.getInt("offset")
    }
    val n = header.getInt("nodes")
    val xyzScale = header.getDouble("xyzScale").toFloat()
    val ampScale = header.getDouble("ampScale").toFloat()
    val names = header.getJSONArray("instruments")
    val colours = List(names.length()) { COLOURS[names.getJSONObject(it).getString("name")] ?: Color.White }
    val (ot, oi, oxyz, oa) = listOf("t", "inst", "xyz", "amp").map { offsets.getValue(it) }
    val inst = ByteArray(n) { raw[oi + it] }
    val amp = FloatArray(n) { (b.getShort(oa + it * 2).toInt() and 0xFFFF) / ampScale }
    // Each instrument's loud level in this set (90th percentile, dBFS), as the page's roll uses, so quiet passages fade out.
    val ref = FloatArray(colours.size) { ii ->
        val d = ArrayList<Float>()
        for (j in 0 until n) if (inst[j].toInt() == ii) d.add(20f * kotlin.math.log10(max(1e-6f, amp[j])))
        d.sort()
        if (d.isEmpty()) 0f else d[((d.size - 1) * 0.9).toInt()]
    }
    SeamNodes(
        id,
        FloatArray(n) { b.getFloat(ot + it * 4) },
        inst,
        FloatArray(n) { (b.getShort(oxyz + it * 6 + 2) / xyzScale).coerceIn(-1f, 1f) },
        amp,
        header.getDouble("seconds").toFloat(),
        colours,
        ref,
        List(names.length()) { names.getJSONObject(it).getString("name") },
    )
}.getOrNull()

/**
 * For a set without a picture (new look): three lanes, low, middle and high, from the band energies the beat analysis keeps beside every set. A cell is a
 * sound starting: how far a band rises above what was there just before. Null until the set has been analysed.
 */
private fun loadPlainNodes(id: String, f: File): SeamNodes? = runCatching {
    val bands = org.beachsync.proto.BeatFeatures.BANDS; val perS = org.beachsync.proto.BeatFeatures.PER_S
    if (f.length() < 4L * bands * perS) return null
    val v = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.BIG_ENDIAN).asFloatBuffer()
    val frames = v.remaining() / bands
    val lanes = listOf(0 until 5, 5 until 11, 11 until bands)   // 40 to 210 Hz, to 1.5 kHz, to 8 kHz
    val group = perS / 8; val cells = frames / group; val n = cells * lanes.size
    val t = FloatArray(n); val inst = ByteArray(n); val amp = FloatArray(n)
    val loud = Array(lanes.size) { FloatArray(group + 1) }   // the last frames, as amplitudes, oldest overwritten first
    for (c in 0 until cells) {
        for ((l, r) in lanes.withIndex()) { t[c * lanes.size + l] = c.toFloat() * group / perS; inst[c * lanes.size + l] = l.toByte() }
        for (fr in c * group until (c + 1) * group) for ((l, r) in lanes.withIndex()) {
            var e = 0f; for (k in r) e += kotlin.math.exp(v.get(fr * bands + k)) - 1f
            val a = sqrt(max(0f, e)); val rise = a - loud[l].min(); val at = c * lanes.size + l
            if (rise > amp[at]) { amp[at] = rise; t[at] = fr.toFloat() / perS }
            loud[l][fr % loud[l].size] = a
        }
    }
    val ref = FloatArray(lanes.size) { l -> FloatArray(cells) { amp[it * lanes.size + l] }.also { it.sort() }.let { if (it.isEmpty()) 0f else 20f * kotlin.math.log10(max(1e-6f, it[((it.size - 1) * 0.9).toInt()])) } }
    SeamNodes(id, t, inst, FloatArray(n), amp, frames.toFloat() / perS, listOf(COLOURS.getValue("kick"), COLOURS.getValue("bass"), COLOURS.getValue("hats")), ref, listOf("low", "middle", "high"), true)
}.getOrNull()

/** Kept across the trip into the visualiser, so the strip is there at once for the fold back. */
internal object SeamPortal {
    var returning by mutableStateOf(false)
    var cache: SeamNodes? = null
    var cacheKey = ""   // which file the cache holds: the id, plus .ft when drawn from the htdemucs_ft render
}

@Stable
internal class SeamState(val still: Boolean) {
    /** Play makes room for the lanes, so they land where the finger was: until this (elapsedRealtime, ms) a tap on them does nothing, since a quick second one means Stop (26 Dec 2026). */
    var deafUntil = 0L
    var nodes by mutableStateOf(SeamPortal.cache)
    var flow by mutableDoubleStateOf(0.0)
    var bpm by mutableDoubleStateOf(0.0)      // from the set's beat grid at flow; 0 with no grid
    var toBar by mutableDoubleStateOf(0.0)    // seconds to the next bar line
    var bar by mutableLongStateOf(0L)         // number of the bar now playing
    var perBar by mutableIntStateOf(4)        // and its beats
    var bounds by mutableStateOf<Rect?>(null)
    val reveal = Animatable(if (SeamPortal.returning || still) 1f else 0f)
    val portal = Animatable(if (SeamPortal.returning) 1f else 0f)
    var opening = false
    var cued: String? = if (SeamPortal.returning) SeamPortal.cache?.id else null
}

/** Seconds to the next bar line at [s] seconds into the set, or null with no beat grid there. */
private fun toBarLine(lib: LibraryStore, id: String, s: Double): Pair<Double, Double>? {
    val pos = lib.beats(id)?.at(s * SetBeats.RATE) ?: return null
    if (pos.bpm <= 0.0) return null
    val beat = 60.0 / pos.bpm
    return ((pos.beats - pos.beatInBar) - pos.beatFrac) * beat to beat * pos.beats
}

@Composable
internal fun rememberSeam(lib: LibraryStore?, playing: Boolean, plain: Boolean = false): SeamState {
    val ctx = LocalContext.current
    val still = remember(ScreenPrefs.noFlashing) {
        ScreenPrefs.noFlashing || runCatching { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
    val seam = remember(still) { SeamState(still) }
    // Which set is at the ear, and whether its whole visual is here. Looked at again every 2 s, so a visual that arrives mid-set shows up.
    LaunchedEffect(lib, playing) {
        if (lib == null || !playing) { seam.nodes = null; return@LaunchedEffect }
        while (true) {
            val id = earAt(lib, Session.nowBoot())?.first?.id
            val ready = id != null && lib.hasVisual(id)
            // Visuals 2.0 (ft.nodes) is the default whenever the set has it; only an explicit "htdemucs" in Settings > Stems (reported through the bridge) keeps the older render.
            val ft = ready && ctx.getSharedPreferences("visualiser", 0).getString("stems", null) != "htdemucs" && lib.visFile(id!!, "ft.nodes").let { it.exists() && it.length() > 0 }
            val key = if (ft) "$id.ft" else id
            when {
                !ready && plain && id != null -> if (seam.nodes?.id != id || SeamPortal.cacheKey != "$id.plain") {
                    val loaded = withContext(Dispatchers.IO) { loadPlainNodes(id, lib.featuresFile(id)) }
                    if (loaded != null) { SeamPortal.cacheKey = "$id.plain"; SeamPortal.cache = loaded }
                    seam.nodes = loaded
                }
                !ready -> seam.nodes = null
                seam.nodes?.id != id || SeamPortal.cacheKey != key -> {
                    val loaded = SeamPortal.cache?.takeIf { it.id == id && SeamPortal.cacheKey == key } ?: withContext(Dispatchers.IO) { loadSeamNodes(id!!, lib.visFile(id, if (ft) "ft.nodes" else "nodes")) }
                    SeamPortal.cacheKey = key!!
                    SeamPortal.cache = loaded
                    seam.nodes = loaded
                }
            }
            delay(2000)
        }
    }
    // The cue: once per set, the nodes spill across the strip from the next bar line, over one bar.
    val shownId = seam.nodes?.id
    LaunchedEffect(shownId) {
        if (shownId == null || lib == null || seam.still || seam.cued == shownId) return@LaunchedEffect
        seam.cued = shownId
        seam.reveal.snapTo(0f)
        val at = earAt(lib, Session.nowBoot())
        val bar = at?.let { toBarLine(lib, shownId, it.second) }
        delay(((bar?.first ?: 0.0) * 1000).toLong())
        seam.reveal.animateTo(1f, tween(((bar?.second ?: 1.9) * 1000).toInt(), easing = LinearEasing))
    }
    LaunchedEffect(lib, shownId) {
        if (lib == null || shownId == null) return@LaunchedEffect
        while (true) {
            withFrameNanos {
                earAt(lib, Session.nowBoot())?.let {
                    seam.flow = it.second
                    val pos = lib.beats(shownId)?.at(it.second * SetBeats.RATE)
                    if (pos != null && pos.bpm > 0.0) {
                        seam.bpm = pos.bpm
                        seam.toBar = ((pos.beats - pos.beatInBar) - pos.beatFrac) * 60.0 / pos.bpm
                        seam.perBar = pos.beats
                        seam.bar = pos.bar
                    } else { seam.bpm = 0.0; seam.toBar = 0.0 }
                }
            }
        }
    }
    // Coming back from the visualiser: fold into the strip, or simply fade if the strip has gone.
    LaunchedEffect(Unit) {
        if (!SeamPortal.returning) return@LaunchedEffect
        withTimeoutOrNull(500) { snapshotFlow { seam.bounds }.first { it != null } }
        seam.portal.animateTo(0f, tween(if (seam.still) 200 else 450, easing = FastOutSlowInEasing))
        SeamPortal.returning = false
    }
    return seam
}

private fun DrawScope.drawNodes(n: SeamNodes, flow: Double, reveal: Float, still: Boolean, area: Rect) {
    val grow = sqrt(area.height / 44.dp.toPx())
    if (still) {
        val step = max(1, n.t.size / STILL_NODES)
        for (i in n.t.indices step step) {
            val x = area.left + area.width * (n.t[i] / n.seconds)
            drawCircle(n.colours[n.inst[i].toInt()].copy(alpha = 0.7f), (1.dp.toPx() + 1.5.dp.toPx() * sqrt(n.amp[i])) * grow, Offset(x, area.center.y - area.height * 0.38f * n.y[i]))
        }
        return
    }
    var lo = 0
    var hi = n.t.size
    val from = (flow - SPAN_S).toFloat()
    while (lo < hi) { val m = (lo + hi) ushr 1; if (n.t[m] < from) lo = m + 1 else hi = m }
    var i = lo
    while (i < n.t.size && n.t[i] <= flow) {
        val age = (flow - n.t[i]).toFloat()
        val across = 1f - age / SPAN_S.toFloat()
        if (across <= reveal) {
            val at = Offset(area.left + area.width * across, area.center.y - area.height * 0.38f * n.y[i])
            val r = (1.2.dp.toPx() + 3.4.dp.toPx() * sqrt(n.amp[i])) * grow
            drawCircle(n.colours[n.inst[i].toInt()].copy(alpha = across.pow(0.6f)), r, at)
            if (age < 0.12f) drawCircle(Color.White.copy(alpha = 1f - age / 0.12f), r * 0.55f, at)
        }
        i++
    }
}

/**
 * The dock's roll in small (design/handoff-70.md): one lane per instrument in its colour, bar lines (stronger every 4), a white playhead,
 * scrolling with flowtime. A cell is one node: brightness is how loud it is against its instrument's loud level in this set; played cells 35%,
 * coming ones 65-100%. The node file has no note length or hit/held flag, so every cell is a short tick of a sixteenth of a beat or more.
 * Still mode scrolls the same way; it only skips the flashing and reveal effects.
 */
internal fun DrawScope.drawRoll(n: SeamNodes, flowNow: Double, bpm: Double, toBar: Double, bar: Long, perBar: Int, reveal: Float, still: Boolean, area: Rect) {
    val ni = n.colours.size
    if (ni == 0) return
    val flow = flowNow
    val beat = if (bpm > 0.0) 60.0 / bpm else 0.5
    val span = 8 * beat                                   // two bars across
    val head = 0.3                                        // the playhead sits 30% in
    val t0 = flow - head * span
    val laneH = area.height / ni
    val dp = 1.dp.toPx()
    val grid = Ink.grid
    clipRect(area.left, area.top, area.left + area.width * reveal, area.bottom) {
        for (ii in 0 until ni step 2) drawRect(grid.copy(alpha = 0.18f), Offset(area.left, area.top + ii * laneH), Size(area.width, laneH))
        // Cells.
        var lo = 0
        var hi = n.t.size
        val from = (t0 - beat).toFloat()
        while (lo < hi) { val m = (lo + hi) ushr 1; if (n.t[m] < from) lo = m + 1 else hi = m }
        val cellS = beat / 4
        var i = lo
        while (i < n.t.size && n.t[i] <= t0 + span) {
            val ii = n.inst[i].toInt()
            if (ii in 0 until ni) {
                val db = 20f * kotlin.math.log10(max(1e-6f, n.amp[i]))
                val lv = (1f + (db - n.ref[ii]) / 24f).coerceIn(0f, 1f).pow(1.4f)
                if (lv >= 0.03f) {
                    val x = area.left + area.width * ((n.t[i] - t0) / span).toFloat()
                    val w = max(1.5f * dp, area.width * (cellS / span).toFloat() - dp)
                    val near = if (n.t[i] < flow) 0.35f else 0.65f + 0.35f * kotlin.math.exp(-((n.t[i] - flow) / span).toFloat() * 2f)
                    val h = laneH * (0.4f + 0.45f * lv)
                    drawRect(n.colours[ii].copy(alpha = (0.1f + 0.9f * lv) * near), Offset(x, area.top + ii * laneH + (laneH - h) / 2), Size(w, h))
                }
            }
            i++
        }
        // Bar lines: every bar, stronger every 4th. Without a beat grid there are none.
        if (bpm > 0.0) {
            var k = 0
            var t = flow + toBar
            while (t > t0 && k < 12) { t -= perBar * beat; k++ }   // back to the first bar line on screen
            var b = bar + 1 - (k - 1)
            t = flow + toBar - (k - 1) * perBar * beat
            while (t <= t0 + span) {
                val x = area.left + area.width * ((t - t0) / span).toFloat()
                drawLine(grid, Offset(x, area.top), Offset(x, area.bottom), dp, alpha = if ((b - 1) % 4 == 0L) 0.9f else 0.35f)
                t += perBar * beat; b++
            }
        }
        val px = area.left + area.width * head.toFloat()
        drawLine(Color.White.copy(alpha = 0.9f), Offset(px, area.top - 1 * dp), Offset(px, area.bottom + 1 * dp), 1.3f * dp)
    }
    drawLine(grid, Offset(area.left, area.bottom), Offset(area.right, area.bottom), dp, alpha = 0.5f)
}

/** Goes to the "Enter the set" screen, where Home has it: true if it did. Null where there's no Home round it. */
internal val LocalEnterTile = androidx.compose.runtime.compositionLocalOf<(() -> Boolean)?> { null }

/** The way into the visualiser: the strip opens over the whole screen, landing on a bar line. Nothing without the set's visual. */
@Composable
internal fun rememberEnter(seam: SeamState, lib: LibraryStore?, open: () -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val toTile = LocalEnterTile.current
    return enter@{
        if (android.os.SystemClock.elapsedRealtime() < seam.deafUntil) return@enter
        // Where Home has the screen for it, every tap leads there, and the way in is the bar on it.
        if (toTile?.invoke() == true) return@enter
        val n = seam.nodes ?: return@enter
        if (seam.opening) return@enter
        seam.opening = true
        // The opening lasts until the next bar line that leaves it time to be seen.
        val bar = lib?.let { toBarLine(it, n.id, seam.flow) }
        val seconds = when {
            seam.still -> 0.2
            bar == null -> 0.45
            bar.first < 0.35 -> bar.first + bar.second
            else -> bar.first
        }
        scope.launch {
            seam.portal.animateTo(1f, tween((min(seconds, 2.4) * 1000).toInt(), easing = FastOutSlowInEasing))
            open()
        }
    }
}

/** The strip itself; it takes no room until the set at the ear has its whole visual. */
@Composable
internal fun LiveSeam(seam: SeamState, lib: LibraryStore?, open: () -> Unit) {
    val enter = rememberEnter(seam, lib, open)
    AnimatedVisibility(seam.nodes != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val shape = RoundedCornerShape(10.dp); val own = remember { arrayOfNulls<Rect>(1) }   // Home can have two of these: it opens from the one that was tapped
        Box(
            Modifier.fillMaxWidth().height(76.dp).onGloballyPositioned { own[0] = it.boundsInRoot(); seam.bounds = own[0] }
                .clip(shape).background(Color.Black, shape).border(Tokens.Stroke.card.dp, Ink.grid, shape)
                // A tap only: a swipe that starts here is Home's (user, 31 Dec 2026: pulling up on it opened the visualiser by accident).
                .clickable(role = Role.Button) { seam.bounds = own[0]; enter() }
                .semantics { contentDescription = "Enter the set. Opens the visualiser for the music playing now" },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                seam.nodes?.let {
                    val top = 22.dp.toPx()   // header row above the roll
                    val pad = 10.dp.toPx()
                    drawRoll(it, seam.flow, seam.bpm, seam.toBar, seam.bar, seam.perBar, seam.reveal.value, seam.still, Rect(pad, top, size.width - pad, size.height - 8.dp.toPx()))
                }
            }
            BasicText(
                "ENTER THE SET ›",
                Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 5.dp),
                style = Tokens.Text.cardLabel.style().copy(color = Ink.text, fontSize = 10.sp),
            )
            if (seam.bpm > 0.0) BasicText(
                "${seam.bpm.roundToInt()} BPM",
                Modifier.align(Alignment.TopEnd).padding(end = 10.dp, top = 5.dp),
                style = Tokens.Text.cardLabel.style().copy(color = Ink.textSecondary, fontSize = 10.sp),
            )
        }
    }
}

/** Over the whole screen while the strip opens into the visualiser or folds back; swallows touches meanwhile. */
@Composable
internal fun SeamPortalLayer(seam: SeamState) {
    val p = seam.portal.value
    if (p <= 0f) return
    Canvas(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
        },
    ) {
        val full = Rect(Offset.Zero, size)
        val from = seam.bounds
        if (seam.still || from == null) { drawRect(Color.Black.copy(alpha = p)); return@Canvas }
        val area = Rect(
            from.left + (full.left - from.left) * p, from.top + (full.top - from.top) * p,
            from.right + (full.right - from.right) * p, from.bottom + (full.bottom - from.bottom) * p,
        )
        val corner = 10.dp.toPx() * (1f - p)
        drawRoundRect(Color.Black, area.topLeft, Size(area.width, area.height), CornerRadius(corner))
        clipRect(area.left, area.top, area.right, area.bottom) { seam.nodes?.let { drawNodes(it, seam.flow, 1f, false, area) } }
    }
}
