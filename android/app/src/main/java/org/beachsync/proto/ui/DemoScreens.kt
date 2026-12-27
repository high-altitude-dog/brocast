package org.beachsync.proto.ui

import android.graphics.Paint
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.FlowTime
import org.beachsync.proto.Session
import org.beachsync.proto.upNextAt
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@Composable
internal fun DemoBanner(text: String = "Made up until the Pears spike links the real swarm.") {
    Row(Modifier.fillMaxWidth().background(Ink.surface, RoundedCornerShape(Tokens.Radius.tile.dp)).border(Tokens.Stroke.card.dp, Ink.warn, RoundedCornerShape(Tokens.Radius.tile.dp)).padding(10.dp)) {
        BasicText("DEMO DATA  ", style = Tokens.Text.cardLabel.style(Ink.warn))
        BasicText(text, style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

@Composable
private fun StatTile(label: String, value: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxHeight().background(Ink.surface, RoundedCornerShape(Tokens.Radius.tile.dp)).border(Tokens.Stroke.card.dp, Ink.border, RoundedCornerShape(Tokens.Radius.tile.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        BasicText(label, style = Tokens.Text.cardLabel.style().copy(fontSize = 9.5.sp), maxLines = 1)
        BasicText(value, style = Tokens.Text.value.style(), maxLines = 1)
        BasicText(detail, style = Tokens.Text.small.style(), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private fun DrawScope.label(text: String, x: Float, y: Float, size: Float, color: Color, align: Paint.Align = Paint.Align.CENTER) {
    drawIntoCanvas { c ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size.sp.toPx(); this.color = color.toArgb(); textAlign = align; typeface = android.graphics.Typeface.MONOSPACE }
        c.nativeCanvas.drawText(text, x, y, p)
    }
}

/**
 * A node's label (hand-off 69): 9.5 px, centred, at most 2 lines of 80 dp, broken between words, never cut inside a word (if a line still
 * doesn't fit, the last word ends with …). A key not yet checked shows its first four hex in mono and grey.
 */
private fun DrawScope.nodeLabel(text: String, x: Float, y: Float, color: Color, mono: Boolean) {
    drawIntoCanvas { c ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9.5f.sp.toPx(); this.color = color.toArgb(); textAlign = Paint.Align.CENTER
            typeface = if (mono) android.graphics.Typeface.MONOSPACE else android.graphics.Typeface.SANS_SERIF
        }
        val max = 80.dp.toPx()
        val lines = ArrayList<String>()
        var cur = ""
        for (w in text.split(' ').filter { it.isNotEmpty() }) {
            val t = if (cur.isEmpty()) w else "$cur $w"
            if (cur.isNotEmpty() && p.measureText(t) > max) { lines.add(cur); cur = w } else cur = t
        }
        if (cur.isNotEmpty()) lines.add(cur)
        var shown = lines.take(2).toMutableList()
        if (lines.size > 2) shown[1] = shown[1] + " " + lines.drop(2).joinToString(" ")
        if (shown.isNotEmpty() && p.measureText(shown.last()) > max) {
            var l = shown.last().dropLast(1)
            while (l.isNotEmpty() && p.measureText("$l…") > max) l = l.dropLast(1)
            shown[shown.lastIndex] = "$l…"
        }
        // Hand-off 71: a 3 dp background-colour halo so link lines can pass behind the nym (paint-order: stroke).
        val halo = Paint(p).apply { style = Paint.Style.STROKE; strokeWidth = 6.dp.toPx(); strokeJoin = Paint.Join.ROUND; this.color = Ink.bg.toArgb() }
        shown.forEachIndexed { i, l -> c.nativeCanvas.drawText(l, x, y + i * 11.5f.sp.toPx(), halo); c.nativeCanvas.drawText(l, x, y + i * 11.5f.sp.toPx(), p) }
    }
}

/** A made-up but steady loudness curve, so the waveform looks like music and never changes between frames. */
private fun loudness(i: Int): Float {
    val a = (sin(i * 0.37) * 0.5 + 0.5).toFloat()
    val b = (sin(i * 1.91 + 1.3) * 0.5 + 0.5).toFloat()
    return (0.25f + 0.5f * a + 0.25f * b).coerceIn(0.1f, 1f)
}

private val CLOCK_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC)

/** One listener on Swarm: [path] is lan, direct, punched or relayed (null while it's still being worked out). */
private class SwarmPeer(val key: String, val path: String?, val toYouKbps: Int, val fromYouKbps: Int, val country: String? = null, val full: org.beachsync.proto.MeshPeer? = null) {
    /** What the swarm calls this listener (user, 24 Nov: every node carries its nym): the checked nym, else the key's first four. */
    val name: String get() = full?.nym?.let { nymCase(it) } ?: key.take(4)
    val relayed get() = path == "relayed"
    /** A live listener whose nym hasn't checked out yet. */
    val unchecked get() = full != null && full.nym == null
    val lan get() = path == "lan"
}

private fun pathWords(path: String?) = when (path) { "lan" -> "same Wi-Fi"; "punched" -> "hole-punched"; "relayed" -> "relayed"; "direct" -> "direct"; else -> "connecting" }

/** Engine rates are kilobits a second; the design shows kilobytes. */
private fun kBs(kbps: Int) = if (kbps < 8 && kbps > 0) "%.1f kB/s".format(kbps / 8.0) else "${(kbps + 4) / 8} kB/s"

private val SINCE_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** How many listen and whether the station is on air, as far as this phone can tell (hand-off 73 §6). The count opens what it's made of. */
@Composable
private fun SeenFromHere(v: org.beachsync.proto.MeshView) {
    var open by remember { mutableStateOf(false) }
    val n = v.others + 1
    BasicText(org.beachsync.proto.countWords(n, ::approxCount), Modifier.clickable(role = Role.Button) { open = true }.padding(vertical = 4.dp), Tokens.Text.body.style())
    v.air?.let { a ->
        org.beachsync.proto.airWords(a) { SINCE_CLOCK.format(Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault())) }?.let { w ->
            BasicText("Station $w", style = Tokens.Text.small.style(if (a.state == org.beachsync.proto.OnAir.QUIET) Ink.warn else if (a.there) Ink.accent else Ink.textSecondary))
        }
    }
    if (open) Sheet({ open = false }) {
        BasicText("Listening, seen from here", style = Tokens.Text.screenTitle.style())
        val linked = v.listenerPeers.size
        val range = org.beachsync.proto.countRange(n, linked + 1)
        for ((what, value) in listOf("Connected to this phone" to "$linked", "Heard about in the last 40 min" to "${v.heardOf}", "Likely range, with you" to (range?.let { "${it.first} to ${it.last}" } ?: "$n"))) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { BasicText(what, Modifier.weight(1f), Tokens.Text.body.style(Ink.textSecondary)); BasicText(value, style = Tokens.Text.valueSmall.style()) }
        }
        BasicText("Another phone may show a different number. The station doesn't publish a count, so no figure here is official.", style = Tokens.Text.small.style(Ink.textSecondary))
        PillButton("Done", true) { open = false }
    }
}

/**
 * Swarm: you in the middle, station seeds on top, listeners round the edge, blocks riding each lane. Live from the Pears engine when it's running
 * (a station key is set). With only the station, or one or two listeners, it's drawn as the sparse states of
 * hand-off 36: larger nodes close together, a line in words, and no empty orbit.
 */
@Composable
fun SwarmScreen(back: () -> Unit) {
    if (org.beachsync.proto.PearsEngine.view != null) { LiveSwarm(back); return }
    Column(Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().padding(horizontal = Tokens.Space.screenPaddingSide.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreenHeader("Swarm", back)
        Card {
            BasicText("Not connected yet", style = Tokens.Text.bodyStrong.style())
            BasicText("The phones your music comes from show here once you're on a station.", style = Tokens.Text.small.style(Ink.textSecondary))
        }
    }
}

@Composable
private fun LiveSwarm(back: () -> Unit) {
    val phase by rememberInfiniteTransition(label = "swarm").animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "t")
    val live = org.beachsync.proto.PearsEngine.view
    androidx.compose.runtime.LaunchedEffect(Unit) { org.beachsync.proto.PearsEngine.lookNow() }
    Flags.init(androidx.compose.ui.platform.LocalContext.current)
    val moments = live?.moments
    val receiveOnly = live != null && !live.sharing
    // Same-Wi-Fi listeners first, so they sit nearest you.
    val peers = (live?.listenerPeers?.map { SwarmPeer(it.key.take(8), it.path, it.toYouKbps, if (receiveOnly) 0 else it.fromYouKbps, it.country, it) }
        ?: emptyList()).sortedByDescending { it.lan }
    val stationOffline = moments?.stationOfflineSinceMs
    val airOnly = live != null && live.stations.isEmpty() && stationOffline == null && live.air?.there == true   // on air, by its heartbeat, and not connected
    val stationCount = live?.stations?.size?.let { if (it == 0 && (stationOffline != null || airOnly)) 1 else it } ?: 0
    val stationKbps = live?.stations?.sumOf { it.toYouKbps } ?: 0
    val foundCount = if (peers.isEmpty()) 0 else live?.foundNotConnected ?: 0
    val sparse = live != null && peers.size <= 2
    val connected = peers.size
    val relayed = peers.count { it.relayed } + (live?.stations?.count { it.path == "relayed" } ?: 0)
    val toYou = peers.sumOf { it.toYouKbps }
    val fromYou = peers.sumOf { it.fromYouKbps }
    val lonely = live != null && peers.isEmpty() && live.stations.isEmpty() && stationOffline == null   // nothing connected yet
    var capSheet by remember { mutableStateOf(false) }
    // Listener details (hand-off 46): the open peer, and the last we saw of each one, so the sheet can say when someone left.
    var openKey by remember { mutableStateOf<String?>(null) }
    val lastSeen = remember { HashMap<String, Pair<org.beachsync.proto.MeshPeer, Long>>() }
    live?.peers?.forEach { lastSeen[it.key] = it to System.currentTimeMillis() }
    val nodeHits = remember { ArrayList<Pair<String, Offset>>() }
    // Busy swarm (hand-off 51): with 8 or more, the 6 busiest are drawn (same-Wi-Fi and an open sheet always), the rest as one +N node.
    // A listener swaps in only after being busier for 10 s; rates are smoothed over about 10 s.
    val smooth = remember { HashMap<String, Float>() }
    val busierSince = remember { HashMap<String, Long>() }
    val shown = remember { mutableListOf<String>() }
    val nowMs = System.currentTimeMillis()
    peers.forEach { p -> val r = (p.toYouKbps + p.fromYouKbps).toFloat(); smooth[p.key] = (smooth[p.key] ?: r) * 0.9f + r * 0.1f }
    val rateOf = { k: String -> smooth[k] ?: 0f }
    val drawn = if (peers.size < 8) peers else {
        val keep = peers.filter { it.lan || (it.full != null && it.full.key == openKey) }.map { it.key }
        shown.retainAll(peers.map { it.key }.toSet())
        for (k in keep) if (k !in shown) shown.add(0, k)
        for (k in peers.map { it.key }.filter { it !in shown }.sortedByDescending(rateOf)) {
            if (shown.size < 6) { shown.add(k); continue }
            val weakest = shown.filter { it !in keep }.minByOrNull(rateOf) ?: break
            if (rateOf(k) > rateOf(weakest)) { if (nowMs - busierSince.getOrPut(k) { nowMs } >= 10_000) { shown.remove(weakest); shown.add(k); busierSince.remove(k) } }
            else busierSince.remove(k)
        }
        peers.filter { it.key in shown }
    }
    val rest = peers.filter { it !in drawn }
    val reacting = pulses(live)
    val reactPainters = (0 until EMOJI.size).map { reactPainter(it) }
    val top3 = drawn.sortedByDescending { rateOf(it.key) }.take(3).map { it.key }.toSet()
    val maxRate = drawn.maxOfOrNull { rateOf(it.key) }?.coerceAtLeast(1f) ?: 1f
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(top = Tokens.Space.screenPaddingTop.dp, start = Tokens.Space.screenPaddingSide.dp, end = Tokens.Space.screenPaddingSide.dp, bottom = Tokens.Space.screenPaddingBottom.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ScreenHeader("Swarm", back)
        // Receive-only is grey, not amber: it's the listener's own rule working, not a fault.
        val (chip, chipColor) = when {
            live == null -> "● Sharing · ${peers.count { it.fromYouKbps > 0 }} listeners" to Ink.accent
            receiveOnly -> "● RECEIVE-ONLY" to Ink.textSecondary
            lonely -> "○ LOOKING" to Ink.textSecondary
            peers.isEmpty() -> "● RECEIVING" to Ink.accent
            else -> "● SHARING" to Ink.accent
        }
        BasicText(chip, style = Tokens.Text.bodyStrong.style(chipColor))
        if (live != null && TestFeatures.on) { SeenFromHere(live); CameFromCard(live) }
        Canvas(Modifier.fillMaxWidth().height(if (sparse) 250.dp else 330.dp).pointerInput(live != null) {
            if (live != null) detectTapGestures { tap ->
                val hit = nodeHits.minByOrNull { (it.second - tap).getDistance() }
                if (hit != null && (hit.second - tap).getDistance() <= 22.dp.toPx()) openKey = hit.first
            }
        }.semantics { contentDescription = "The swarm: you in the centre, $connected listeners round you and $stationCount station servers above." + drawn.joinToString("") { p -> " " + listOfNotNull(p.name, p.country?.takeIf { !p.relayed && it.length == 2 }?.let(::countryName), if (p.relayed) "relayed" else null, if (p.toYouKbps > 0) "sending to you" else null).joinToString(", ") + "." } + (if (stationOffline != null) " The station is offline." else "") + if (live == null) " Demo data." else "" }) {
            val me = Offset(size.width / 2f, (if (sparse) 170 else 190).dp.toPx())
            nodeHits.clear()
            val rx = size.width * (if (sparse) 0.30f else 0.40f); val ry = (if (sparse) 60 else 100).dp.toPx()
            val node = (if (sparse) 14 else if (peers.size >= 8) 11 else 14).dp.toPx()   // hand-off 71: flag nodes 28 dp, 22 dp at 8+
            fun lane(from: Offset, to: Offset, perp: Float, active: Boolean, relayed: Boolean, filled: Boolean, k: Int, startGap: Float = 24.dp.toPx(), weight: Float = 1f, moving: Boolean = true) {
                val dx = to.x - from.x; val dy = to.y - from.y; val len = hypot(dx, dy)
                val ux = dx / len; val uy = dy / len
                val ox = -uy * perp; val oy = ux * perp
                val a = Offset(from.x + ux * startGap + ox, from.y + uy * startGap + oy)
                val b = Offset(to.x - ux * (node + 3.dp.toPx()) + ox, to.y - uy * (node + 3.dp.toPx()) + oy)
                val col = if (active) Ink.accent.copy(alpha = 0.45f + 0.55f * weight) else Ink.faint
                drawLine(col, a, b, (1f + 1.5f * weight).dp.toPx(), pathEffect = if (relayed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null)
                val head = 5.dp.toPx()
                drawLine(col, b, Offset(b.x - ux * head - uy * head * 0.6f, b.y - uy * head + ux * head * 0.6f), 1.5.dp.toPx(), StrokeCap.Round)
                drawLine(col, b, Offset(b.x - ux * head + uy * head * 0.6f, b.y - uy * head - ux * head * 0.6f), 1.5.dp.toPx(), StrokeCap.Round)
                if (active && moving) {
                    val t = (phase + k * 0.17f) % 1f
                    val p = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
                    val alpha = if (t < 0.15f) t / 0.15f else if (t > 0.85f) (1f - t) / 0.15f else 1f
                    val s = 5.dp.toPx()
                    if (filled) drawRect(Ink.accent.copy(alpha = alpha), Offset(p.x - s / 2, p.y - s / 2), Size(s, s))
                    else drawRect(Ink.accent.copy(alpha = alpha), Offset(p.x - s / 2, p.y - s / 2), Size(s, s), style = Stroke(1.dp.toPx()))
                }
            }
            // Station seed servers on top: only a lane to you, because phones never upload to the station. Offline: a dashed outline, no lane.
            val sq = (if (sparse) 24 else 18).dp.toPx()
            for (i in 0 until stationCount) {
                val s = Offset(size.width * (if (stationCount == 1) 0.5f else 0.35f + 0.30f * i / (stationCount - 1)), (if (sparse) 40 else 28).dp.toPx())
                val st = live?.stations?.getOrNull(i)
                if (stationOffline != null && st == null) {
                    drawRect(Ink.textSecondary, Offset(s.x - sq / 2, s.y - sq / 2), Size(sq, sq), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
                    val min = (System.currentTimeMillis() - stationOffline) / 60_000L
                    label("STATION", s.x, s.y - sq / 2 - 5.dp.toPx(), 9f, Ink.textSecondary)
                    label("offline · $min min", s.x + sq / 2 + 6.dp.toPx(), s.y + 3.dp.toPx(), 9f, Ink.textSecondary, Paint.Align.LEFT)
                    continue
                }
                if (airOnly) {
                    drawRect(Ink.text, Offset(s.x - sq / 2, s.y - sq / 2), Size(sq, sq), style = Stroke(1.5.dp.toPx()))
                    label("STATION", s.x, s.y - sq / 2 - 5.dp.toPx(), 9f, Ink.textSecondary)
                    label("on air", s.x + sq / 2 + 6.dp.toPx(), s.y + 3.dp.toPx(), 9f, Ink.textSecondary, Paint.Align.LEFT)
                    continue
                }
                lane(s, me, 0f, st == null || st.toYouKbps > 0, st?.path == "relayed", true, i, sq / 2 + 4.dp.toPx())
                st?.let { nodeHits.add(it.key to s); if (it.key == openKey) drawCircle(Ink.text, sq * 0.9f, s, style = Stroke(2.dp.toPx())) }
                drawRect(Ink.text, Offset(s.x - sq / 2, s.y - sq / 2), Size(sq, sq))
                // The station's nym from its hello (user, 25 Nov), like any listener's; "STATION" until it has checked out.
                label(st?.nym?.let { "STATION · ${nymCase(it)}" } ?: "STATION", s.x, s.y - sq / 2 - 5.dp.toPx(), 9f, Ink.textSecondary)
            }
            // Found but not connected: grey dots on an outer ring, only once someone is connected.
            // Countries heard of and not connected to (h73 §6): a small flag in a dashed ring, no line, with how many.
            val far = if (live != null && TestFeatures.on) live.heardCountries.take(5) else emptyList()
            far.forEachIndexed { i, (c, n) ->
                val a = Math.toRadians(200.0 + i * 28.0)
                val r = 8.dp.toPx()
                val p = Offset((me.x + (rx + 26.dp.toPx()) * cos(a).toFloat()).coerceIn(r * 1.5f, size.width - r * 1.5f), me.y + (ry + 26.dp.toPx()) * sin(a).toFloat() * 0.95f)
                if (drawFlagRound(c, p, r)) {
                    drawCircle(Ink.muted, r + 3.dp.toPx(), p, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))))
                    if (n > 1) label("+$n", p.x, p.y + r + 13.dp.toPx(), 9f, Ink.muted)
                }
            }
            for (i in far.size until minOf(foundCount, 12)) {
                val a = Math.toRadians(200.0 + i * 28.0)
                drawCircle(Ink.faint, 3.dp.toPx(), Offset(me.x + (rx + 26.dp.toPx()) * cos(a).toFloat(), me.y + (ry + 26.dp.toPx()) * sin(a).toFloat() * 0.95f))
            }
            val slots = drawn.size + if (rest.isEmpty()) 0 else 1
            drawn.forEachIndexed { i, p ->
                val a = if (sparse) Math.toRadians(if (connected == 1) 20.0 else if (i == 0) 20.0 else 160.0) else Math.toRadians(-90.0 + 32.0 + i * (296.0 / slots))
                val w = if (rest.isEmpty()) 1f else 0.3f + 0.7f * rateOf(p.key) / maxRate
                val moving = rest.isEmpty() || p.key in top3
                val near = if (p.lan && !sparse) 0.72f else 1f
                val pos = Offset(me.x + rx * near * cos(a).toFloat(), me.y + ry * near * sin(a).toFloat())
                lane(pos, me, 3.dp.toPx(), p.toYouKbps > 0, p.relayed, true, i, node + 3.dp.toPx(), w, moving)           // inner lane: to you
                if (!receiveOnly) lane(me, pos, -3.dp.toPx(), p.fromYouKbps > 0, p.relayed, false, i + 5, 24.dp.toPx(), w, moving) // outer lane: from you
                // Node = the listener's round flag (hand-off 71) when they share their country; else a grey disc with two letters of the nym,
                // or `··` when relayed (country never guessed). A background ring keeps the lines off it.
                drawCircle(Ink.bg, node + 2.5.dp.toPx(), pos)
                val flagged = !p.relayed && p.country?.length == 2 && drawFlagRound(p.country, pos, node)
                if (!flagged) {
                    drawCircle(Ink.track, node, pos)
                    drawCircle(Ink.faint, node, pos, style = Stroke(1.2.dp.toPx()))
                    val letters = if (p.relayed || p.unchecked) "··" else p.name.split(' ').let { w -> if (w.size > 1) "${w.first().take(1)}${w.last().take(1)}" else w[0].take(2) }.uppercase()
                    label(letters, pos.x, pos.y + 3.dp.toPx(), 9f, Ink.muted)
                }
                if (p.toYouKbps > 0) drawCircle(Ink.accent, node + 4.5.dp.toPx(), pos, style = Stroke(1.6.dp.toPx()))   // music is coming to you
                if (p.unchecked) nodeLabel(p.key.take(4) + "…", pos.x, pos.y + node + 13.dp.toPx(), Ink.muted, true)
                else nodeLabel(p.name, pos.x, pos.y + node + 13.dp.toPx(), Ink.textSecondary, false)
                p.full?.let { f -> nodeHits.add(f.key to pos); if (f.key == openKey) { drawCircle(Ink.text, node + 6.dp.toPx(), pos, style = Stroke(2.dp.toPx())); drawCircle(Ink.text.copy(alpha = 0.3f), node + 11.dp.toPx(), pos, style = Stroke(1.dp.toPx())) } }
                if (p.lan) label("same Wi-Fi", pos.x, pos.y - node - 6.dp.toPx(), 9f, Ink.accent)   // above the peer, clear of your halo
                // A reaction from them (hand-off 53): a ring and a small emoji floating up for about a second.
                reacting[p.key.take(8)]?.let { (e, t) ->
                    drawCircle(Ink.accent.copy(alpha = 1f - t), node + (4 + 14 * t).dp.toPx(), pos, style = Stroke(1.5.dp.toPx()))
                    val rp = reactPainters[e]
                    if (rp != null) { val sz = 14.dp.toPx() * (if (e == 5) 1.15f else 1f); translate(pos.x - sz / 2, pos.y - node - (10 + 24 * t).dp.toPx() - sz * 0.8f) { with(rp) { draw(Size(sz, sz)) } } }
                    else label(EMOJI[e], pos.x, pos.y - node - (10 + 24 * t).dp.toPx(), 13f, Ink.text)
                }
            }
            if (rest.isNotEmpty()) {
                // +N: everyone not drawn, as one dashed node with their total rate.
                val a = Math.toRadians(-90.0 + 32.0 + drawn.size * (296.0 / slots))
                val pos = Offset(me.x + rx * cos(a).toFloat(), me.y + ry * sin(a).toFloat())
                drawLine(Ink.faint, pos, me, 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
                drawCircle(Ink.bg, node + 4.dp.toPx(), pos)
                drawCircle(Ink.textSecondary, node + 4.dp.toPx(), pos, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
                label("+${rest.size}", pos.x, pos.y + 4.dp.toPx(), 11f, Ink.text)
                label(kBs(rest.sumOf { it.toYouKbps + it.fromYouKbps }), pos.x, pos.y + node + 17.dp.toPx(), 9f, Ink.textSecondary)
            }
            drawCircle(Ink.accent.copy(alpha = 0.18f), (if (sparse) 30 else 24).dp.toPx(), me)
            drawCircle(Ink.accent, (if (sparse) 15 else 12).dp.toPx(), me)
            // Your own flag, a 16 dp badge bottom-right of the phone, only when Show my country is on and a country is known (hand-off 71).
            live?.ownCountry?.let { c -> val b = Offset(me.x + (if (sparse) 11 else 9).dp.toPx(), me.y + (if (sparse) 11 else 9).dp.toPx()); drawCircle(Ink.bg, 10.5.dp.toPx(), b); drawFlagRound(c, b, 8.dp.toPx()) }
            label("YOU", me.x, me.y + (if (sparse) 36 else 30).dp.toPx(), 9f, Ink.text)
        }
        // Together line (hand-off 71): only listeners who show their country count; hidden when nobody does.
        live?.let { lv ->
            val tc = topCountries(lv.listenerPeers)
            if (tc.isNotEmpty()) Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for ((c, _) in tc.take(10)) FlagRect(c, 23.dp, 17.dp) }
                BasicText(if (tc.size == 1) "Listening together in ${countryName(tc[0].first)}" else "Listening together from ${tc.size} countries", style = Tokens.Text.bodyStrong.style())
                val shown = tc.sumOf { it.second.size }; val n = lv.listenerPeers.size
                BasicText("of $n listener${if (n == 1) "" else "s"} you're connected to · ${n - shown} not shown", style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
        live?.let { KeptHeadline(it) }
        // One line in words for the sparse states and the all-relayed one (hand-offs 35 and 36).
        if (live != null) {
            val sentence = when {
                peers.isEmpty() && stationOffline == null -> null
                peers.size == 1 -> peers[0].let { p -> if (p.lan) "${p.name} is on your Wi-Fi: music between you never leaves the building." else "${p.name} is also listening, ${if (p.relayed) "connected through a relay" else "directly connected"}." }
                peers.size == 2 -> "${peers[0].name} and ${peers[1].name} are also listening."
                else -> null
            }
            if (peers.isEmpty()) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(if (stationOffline != null) "The station is offline, and no other listeners are connected." else if (lonely) "Not connected yet." else "You're the first listener here.", style = Tokens.Text.bodyStrong.style())
                if (lonely) BasicText("Looking for the station and other listeners. What's already on this phone plays on.", style = Tokens.Text.small.style(Ink.textSecondary).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
                else BasicText("As others join, music starts coming from them too and the station has less to send. The picture fills in by itself.", style = Tokens.Text.small.style(Ink.textSecondary).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
            }
            sentence?.let { BasicText(it, style = Tokens.Text.body.style()) }
            if (moments?.allRelayed == true) BasicText("All links go through relays on this network. Music and sync are fine; starting can be slower.", style = Tokens.Text.small.style(Ink.textSecondary))
            if (peers.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (t in listOf("◉ same Wi-Fi", "— direct or hole-punched", "- - relayed")) BasicText(t, style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
        if (receiveOnly) Card {
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { capSheet = true }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText("Receive-only on mobile data", style = Tokens.Text.bodyStrong.style())
                BasicText("The next 2 hours of music come now, the rest on Wi-Fi. Nothing goes out. Share on mobile data…", style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
        Row(Modifier.fillMaxWidth().height(88.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val stationsUp = live?.stations?.size ?: stationCount
            val connectedAll = connected + (if (live != null) stationsUp else 0)
            val connectedLine = when {
                live == null -> "$relayed relayed"
                stationsUp == 0 -> if (connected == 0) "no one yet" else "listeners only"
                connected == 0 -> "the station"
                else -> "station + $connected"
            }
            StatTile("CONNECTED", "$connectedAll", connectedLine, Modifier.weight(1f))
            val all = toYou + stationKbps
            val toYouLine = when {
                all == 0 -> "nothing arriving"
                toYou == 0 -> "all from the station"
                peers.size == 1 -> "${100 * toYou / all}% from ${peers[0].key.take(4)}"
                else -> "${100 * toYou / all}% from listeners"
            }
            StatTile("TO YOU", if (live != null) kBs(all) else "$all kb/s", toYouLine, Modifier.weight(1f))
            when {
                receiveOnly -> StatTile("FROM YOU", "—", "receive-only", Modifier.weight(1f))
                live != null && peers.isEmpty() -> StatTile("FROM YOU", "—", "no one to pass to", Modifier.weight(1f))
                live != null -> StatTile("FROM YOU", kBs(fromYou), if (peers.size == 1) "to ${peers[0].key.take(4)}" else "to ${peers.count { it.fromYouKbps > 0 }} listeners", Modifier.weight(1f))
                else -> StatTile("FROM YOU", "$fromYou kb/s", "to ${peers.count { it.fromYouKbps > 0 }} listeners", Modifier.weight(1f))
            }
        }
        live?.let { CountriesCard(it.listenerPeers, it.countrySource, if (TestFeatures.on) it.heardCountries else emptyList()) }
        Card {
            // Until the engine keeps a daily ledger, the figure runs from the engine's start, so the label says when that was.
            val since = moments?.let { SINCE_CLOCK.format(Instant.ofEpochMilli(it.startedMs).atZone(java.time.ZoneId.systemDefault())) }
            BasicText(if (since != null) "PASSED ON SINCE $since" else "PASSED ON TODAY", style = Tokens.Text.cardLabel.style())
            val mb = live?.let { (it.upBytes / 1_000_000L).toInt() } ?: 0
            val hours = mb / 72.0   // 160 kb/s Opus is about 72 MB an hour
            if (since != null) {
                BasicText("$mb MB", style = Tokens.Text.value.style())
                if (mb == 0) BasicText("Nothing passed on yet since Brocast started at $since.", style = Tokens.Text.small.style(Ink.textSecondary))
                else BasicText("About ${musicTimeText(mb.toDouble())} of listening for other people since Brocast started at $since.", style = Tokens.Text.small.style(Ink.textSecondary))
            } else BasicText("$mb MB · about ${"%.1f".format(hours)} h of listening for others", style = Tokens.Text.body.style())
        }
        if (peers.isNotEmpty()) Card {
            BasicText(if (sparse) "LISTENERS" else "BUSIEST LISTENERS", style = Tokens.Text.cardLabel.style())
            for (p in peers.sortedByDescending { it.toYouKbps + it.fromYouKbps }.take(4)) {
                Row(Modifier.fillMaxWidth().clickable(enabled = p.full != null, role = Role.Button) { openKey = p.full?.key }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    p.full?.let { NymAvatar(it.nym, 32.dp); Spacer(Modifier.width(10.dp)) }
                    Column(Modifier.weight(1f)) {
                        BasicText(p.full?.nym?.let { nymCase(it) } ?: p.key, style = if (p.full?.nym != null) Tokens.Text.bodyStrong.style() else Tokens.Text.valueSmall.style(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BasicText((if (p.full?.nym != null) "${p.key.take(4)} · " else "") + pathWords(p.path), style = Tokens.Text.small.style(if (p.lan) Ink.accent else Ink.textSecondary))
                    }
                    if (live != null) CountryCell(p.country, Modifier.width(112.dp))
                    BasicText(if (live != null) "↓${kBs(p.toYouKbps)}  ↑${if (receiveOnly) "—" else kBs(p.fromYouKbps)}" else "↓${p.toYouKbps}  ↑${p.fromYouKbps} kb/s", style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
        }
        BasicText("Listeners are found by key, from anywhere, never by location, and can see your network address.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
    if (capSheet) MobileCapSheet { capSheet = false }
    openKey?.let { k ->
        val ctx = androidx.compose.ui.platform.LocalContext.current
        lastSeen[k]?.let { (peer, seenAt) ->
            val here = live?.peers?.any { it.key == k } == true
            PeerSheet(peer, if (here) null else seenAt, receiveOnly, { openKey = null }) {
                org.beachsync.proto.PearsEngine.setBlocked(ctx, org.beachsync.proto.PearsEngine.blocked + k); openKey = null
            }
        } ?: run { openKey = null }
    }
    }
}

/** Where the music came from since Brocast started (hand-off 97, BL-045): one sentence, then the figures behind it. */
@Composable
private fun CameFromCard(live: org.beachsync.proto.MeshView) {
    val list = org.beachsync.proto.cameFrom(live.from, org.beachsync.proto.PearsEngine.blossom?.bytes ?: 0L)
    val words = org.beachsync.proto.cameWords(list) ?: return
    val most = list.maxOf { it.second }.coerceAtLeast(1L)
    Card {
        BasicText(words, style = Tokens.Text.bodyStrong.style())
        for ((c, n) in list) Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            BasicText(c.word, Modifier.width(112.dp), Tokens.Text.small.style(if (n > 0) Ink.text else Ink.muted))
            Box(Modifier.weight(1f).height(4.dp)) { if (n > 0) Box(Modifier.fillMaxWidth((n.toFloat() / most).coerceAtLeast(0.01f)).fillMaxHeight().background(Ink.text, RoundedCornerShape(2.dp))) }
            BasicText(if (n == 0L) "none" else gb(n), style = Tokens.Text.small.style(Ink.textSecondary))
        }
        live.moments?.let { m -> BasicText("Since ${SINCE_CLOCK.format(Instant.ofEpochMilli(m.startedMs).atZone(java.time.ZoneId.systemDefault()))}, music and visuals.", style = Tokens.Text.small.style(Ink.muted)) }
    }
}

/** "GREY RASPBERRY LAPWING" as "Grey Raspberry Lapwing". */
internal fun nymCase(nym: String) = nym.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

/** Every colour word a nym can have (pears/engine/nym-words.json), light enough for dark letters on a dark page. */
private val NAMED = mapOf(
    "amber" to 0xFFE3B341, "aqua" to 0xFF4FD8D8, "ash" to 0xFFA9ADB0, "azure" to 0xFF4A9DF5, "beige" to 0xFFD9C9A3, "blush" to 0xFFF2A7B0, "brass" to 0xFFC2A14A,
    "bronze" to 0xFFB87B45, "buff" to 0xFFE0C08A, "cerise" to 0xFFE0457B, "charcoal" to 0xFF6B737C, "chrome" to 0xFFC3CCD4, "cobalt" to 0xFF3F6BD8, "copper" to 0xFFC9743F,
    "coral" to 0xFFFF7F66, "cream" to 0xFFF3E6BF, "crimson" to 0xFFD93A52, "cyan" to 0xFF56D4DD, "denim" to 0xFF5B7FB5, "ebony" to 0xFF6E655E, "emerald" to 0xFF3FBF7F,
    "fawn" to 0xFFCFA878, "flax" to 0xFFE8D58A, "frost" to 0xFFCFE8F2, "gold" to 0xFFD4A72C, "green" to 0xFF57AB5A, "grey" to 0xFF8B949E, "hazel" to 0xFFA98252,
    "indigo" to 0xFF6E7BF2, "ivory" to 0xFFF2EEDC, "jade" to 0xFF3DB38A, "khaki" to 0xFFB8AE72, "lilac" to 0xFFC3A3E8, "magenta" to 0xFFE052C9, "maroon" to 0xFFA8434F,
    "mauve" to 0xFFB58AB5, "mint" to 0xFF9BE8C0, "moss" to 0xFF82985A, "navy" to 0xFF4A69AD, "ochre" to 0xFFCC8E35, "onyx" to 0xFF737880, "opal" to 0xFFCFE3DE,
    "pewter" to 0xFF979EA6, "pink" to 0xFFF778BA, "rose" to 0xFFF47067, "ruby" to 0xFFD6335C, "russet" to 0xFFA85A3A, "rust" to 0xFFC0592F, "saffron" to 0xFFF2B632,
    "sage" to 0xFFA3B899, "sand" to 0xFFDEC592, "scarlet" to 0xFFEE4B3A, "sepia" to 0xFFA1805A, "silver" to 0xFFB1BAC4, "sky" to 0xFF86C9F5, "slate" to 0xFF7A8A9C,
    "smoke" to 0xFFAAB2B8, "snow" to 0xFFEEF3F7, "steel" to 0xFF8BA3B8, "taupe" to 0xFFA8998A, "teal" to 0xFF39C5BB, "topaz" to 0xFFF0B45A, "umber" to 0xFF94694A,
    "violet" to 0xFF9A6EF5,
)

/** The nym's colour word as a colour; grey without a nym. */
internal fun nymColour(nym: String?): Color =
    nym?.lowercase()?.substringBefore(' ')?.takeIf { it.isNotEmpty() }?.let { w -> NAMED[w]?.let { Color(it) } ?: Color.hsv((w.hashCode() and 0x7fffffff) % 360f, 0.55f, 0.9f) } ?: Ink.muted

/** A round avatar in the nym's colour word, with the animal's initial; grey with "?" when there's no nym. */
@Composable
internal fun NymAvatar(nym: String?, size: androidx.compose.ui.unit.Dp) {
    val words = nym?.lowercase()?.split(' ').orEmpty()
    val colour = nymColour(nym)
    Box(Modifier.size(size).background(colour, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
        BasicText(words.lastOrNull()?.firstOrNull()?.uppercase() ?: "?", style = Tokens.Text.bodyStrong.style(Color(0xFF101418)).copy(fontSize = (size.value * 0.42f).sp))
    }
}

/**
 * Swarm · listener details (hand-off 46): a bottom sheet for one peer, live each second. [leftAtMs] is set once they've gone. Station nodes get the
 * station form (no nym, country or Block). The internet address is never shown.
 */
@Composable
private fun PeerSheet(p: org.beachsync.proto.MeshPeer, leftAtMs: Long?, receiveOnly: Boolean, close: () -> Unit, block: () -> Unit) {
    val gone = leftAtMs != null
    val dim = if (gone) Ink.textSecondary else Ink.text
    Sheet(close) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (p.station) Box(Modifier.size(52.dp).background(Ink.text, RoundedCornerShape(10.dp))) else NymAvatar(if (gone) null else p.nym, 52.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                BasicText(if (p.station) "Station" else p.nym?.let { nymCase(it) } ?: "key ${p.key.take(4)}·${p.key.substring(4, 8)}…", style = Tokens.Text.screenTitle.style(dim).copy(fontSize = 19.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        p.station -> BasicText("✓ station key", style = Tokens.Text.small.style(Ink.accent))
                        p.nym != null && p.verified -> BasicText("✓ verified", style = Tokens.Text.small.style(Ink.accent))
                        p.app == null -> BasicText("checking name…", style = Tokens.Text.small.style(Ink.textSecondary))
                        else -> BasicText("no name · older app", style = Tokens.Text.small.style(Ink.textSecondary))
                    }
                    if (p.nym != null || p.station) BasicText("key ${p.key.take(4)}·${p.key.substring(4, 8)}…", style = Tokens.Text.small.style(Ink.textSecondary).copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
                }
            }
            BasicText("×", Modifier.clickable(onClick = close).padding(10.dp), Tokens.Text.bodyStrong.style().copy(fontSize = 20.sp))
        }
        if (gone) BasicText("Left ${(System.currentTimeMillis() - leftAtMs!!) / 1000} s ago", style = Tokens.Text.small.style(Ink.textSecondary))
        Row(Modifier.fillMaxWidth().height(88.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("TO YOU", if (gone) "—" else "${(p.toYouKbps + 4) / 8}", "kB/s now", Modifier.weight(1f))
            StatTile("FROM YOU", if (gone || receiveOnly || p.station || p.fromYouKbps == 0) "—" else "${(p.fromYouKbps + 4) / 8}", "kB/s now", Modifier.weight(1f))
            StatTile("ROUND TRIP", if (gone) "—" else p.rttMs?.toString() ?: "—", "ms", Modifier.weight(1f))
        }
        if (!p.station) PeerRow("COUNTRY") {
            when {
                p.country == "hidden" -> { BasicText("Not shown", style = Tokens.Text.body.style()); BasicText("They keep Show my country off.", style = Tokens.Text.small.style(Ink.textSecondary)) }
                p.countryCode == null -> { BasicText("Unknown", style = Tokens.Text.body.style()); BasicText(if (p.path == "relayed") "Relayed: the address is the relay's, so it's never guessed." else "Not in the country table.", style = Tokens.Text.small.style(Ink.textSecondary)) }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { FlagRect(p.countryCode, 19.dp, 14.dp); BasicText(java.util.Locale("", p.countryCode!!).getDisplayCountry(java.util.Locale.UK), style = Tokens.Text.body.style()) }
                    BasicText(if (p.path == "lan") "Same Wi-Fi as you, so your country." else "From their internet address, looked up on this phone. They allow it.", style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
        }
        PeerRow("CONNECTION") {
            BasicText(when (p.path) { "lan" -> "Same Wi-Fi"; "punched" -> "Hole-punched"; "relayed" -> "Relayed"; "direct" -> "Direct"; else -> "Connecting" }, style = Tokens.Text.body.style())
            val since = p.connectedAtMs?.let { at -> SINCE_CLOCK.format(Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())) + " (${(System.currentTimeMillis() - at) / 60_000} min)" }
            BasicText(listOfNotNull(when (p.path) { "lan" -> "Over your own network"; "relayed" -> "Through a relay; the relay sees only scrambled blocks"; "punched" -> "Straight between you, through both routers"; else -> "Straight between your phones" }, since?.let { "since $it" }).joinToString(" · "), style = Tokens.Text.small.style(Ink.textSecondary))
        }
        PeerRow("SHARED") {
            BasicText("${p.rxBytes / 1_000_000} MB to you · ${p.txBytes / 1_000_000} from you", style = Tokens.Text.valueSmall.style())
            BasicText("Since you connected.", style = Tokens.Text.small.style(Ink.textSecondary))
        }
        if (!p.station) PeerRow("HOLDING") {
            BasicText(p.heldPct?.let { "$it% of the library" } ?: "—", style = Tokens.Text.body.style())
            BasicText(if (p.heldPct != null) "What they can pass on, from their last hello." else "Not said yet.", style = Tokens.Text.small.style(Ink.textSecondary))
        }
        if (!p.station) PeerRow("APP") { BasicText(listOfNotNull(p.app, p.engineVersion?.let { "engine $it" }).joinToString(" · ").ifEmpty { "—" }, style = Tokens.Text.body.style()) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(if (p.station) "The station's internet address is never shown." else "Their internet address is never shown. Only the country, and only if they allow it.", Modifier.weight(1f), Tokens.Text.small.style(Ink.textSecondary))
            if (!p.station) BasicText("Block", Modifier.padding(start = 12.dp).border(1.dp, Ink.danger, RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = block).padding(horizontal = 20.dp, vertical = 12.dp), Tokens.Text.bodyStrong.style(Ink.danger))
        }
        if (!p.station) BasicText("Blocked: they can't connect to you and you take nothing from them. You still hear the station. Undo in Settings. No report is sent.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

@Composable
private fun PeerRow(label: String, body: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        BasicText(label, Modifier.width(110.dp).padding(top = 2.dp), Tokens.Text.cardLabel.style())
        Column(Modifier.weight(1f)) { body() }
    }
}

/** A small Wi-Fi mark: a dot and two arcs, for a listener on the same Wi-Fi. */
private fun DrawScope.wifiMark(c: Offset, r: Float) {
    val w = 1.3.dp.toPx()
    drawCircle(Ink.accent, w, Offset(c.x, c.y + r * 0.55f))
    for (k in 1..2) {
        val rr = r * 0.5f * k
        drawArc(Ink.accent, 225f, 90f, false, Offset(c.x - rr, c.y + r * 0.55f - rr), Size(rr * 2, rr * 2), style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** Buffer (demo data for the download state): the music around the playhead on one time axis, with the frontier and blocks arriving. */
@Composable
fun BufferScreen(state: BenchState, back: () -> Unit, openSwarm: () -> Unit) {
    val phase by rememberInfiniteTransition(label = "buffer").animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "t")
    val boot = Session.nowBoot()
    val lib = state.library
    val item = nowPlayingItem(lib, boot)
    val utc = FlowTime.fit()?.utcAt(boot) ?: (System.currentTimeMillis() * 1_000_000L)
    var picked by remember { mutableStateOf<Int?>(null) }
    // Across a queued change of running order (hand-off 41), with what the old order had there.
    val upNext = lib?.let { upNextAt(it.editions, it.dMs, utc, 3) }.orEmpty()
    // Real figures: AHEAD from the files on the phone (as Now playing), FILLING from the engine's bytes down per second against the set's
    // own bytes per second, FROM STATION from each connected peer's bytes this session. The timeline drawing is still made up.
    val mv = org.beachsync.proto.PearsEngine.view
    val played = lib?.let { org.beachsync.proto.shownAt(it.editions, it.dMs, utc) }
    val edNow = lib?.let { org.beachsync.proto.editionAt(it.editions, utc - it.dMs * 1_000_000L) }
    val allHere = lib != null && edNow != null && edNow.items.all { lib.file(it.id).exists() }
    val aheadS = if (lib != null && edNow != null && played != null) musicAhead(lib, edNow, played.first, played.second) else null
    val ahead = aheadText(lib != null && played != null, allHere, aheadS)
    var meter by remember { mutableStateOf(Triple(-1L, 0L, 0.0)) }   // last bytes down, its boot time, smoothed bytes/s
    androidx.compose.runtime.LaunchedEffect(mv) {
        val b = mv?.downBytes ?: return@LaunchedEffect
        val t = Session.nowBoot()
        val (lb, lt, bps) = meter
        meter = if (lb < 0 || b < lb || t - lt < 500_000_000L) (if (lb < 0 || b < lb) Triple(b, t, 0.0) else meter)
            else Triple(b, t, 0.6 * bps + 0.4 * (b - lb) * 1e9 / (t - lt))
    }
    val audioBps = item?.takeIf { it.seconds > 0 }?.let { it.bytes.toDouble() / it.seconds }
    val filling = when {
        allHere -> "—" to "all here"
        mv == null -> "—" to "from the server"
        audioBps == null || meter.third < 1.0 -> "0×" to "waiting"
        else -> "%.0f×".format(meter.third / audioBps).let { if (it == "0×") "<1×" else it } to "real time"
    }
    val rxAll = mv?.peers?.sumOf { it.rxBytes } ?: 0L
    val fromStation = when {
        mv == null -> "—" to "server, not the mesh"
        rxAll <= 0L -> "—" to "nothing yet this session"
        else -> "${(100 * mv.stations.sumOf { it.rxBytes } / rxAll)}%" to "the rest from listeners"
    }
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(top = Tokens.Space.screenPaddingTop.dp, start = Tokens.Space.screenPaddingSide.dp, end = Tokens.Space.screenPaddingSide.dp, bottom = Tokens.Space.screenPaddingBottom.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ScreenHeader("Buffer", back)
        // First listen's fourth stage carries on here once the music plays (hand-off 36): live, from the engine.
        org.beachsync.proto.PearsEngine.view?.moments?.takeIf { it.firstMusicDone && it.stageS[3] == null }?.let { m ->
            Card {
                BasicText("REST OF THE SETS", style = Tokens.Text.cardLabel.style())
                BasicText("${m.heldPct}% held · ${m.elapsedS.toInt()} s so far", style = Tokens.Text.value.style())
                BasicText("Carries on in the background while you listen; usually 30 to 70 s on home Wi-Fi.", style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
        BasicText(item?.title ?: "Brocast Radio", style = Tokens.Text.bodyStrong.style(), maxLines = 2, overflow = TextOverflow.Ellipsis)
        item?.artist?.ifEmpty { null }?.let { BasicText(it, style = Tokens.Text.small.style(Ink.textSecondary)) }
        BasicText(if (allHere) "● All here · nothing left to fetch" else "● Filling · $ahead ahead", style = Tokens.Text.bodyStrong.style(Ink.accent))
        if (!TestFeatures.on) {   // no made-up drawing (hand-off 91 §3): the real figures below stay
        DemoBanner("The timeline drawing is made up. AHEAD, FILLING and FROM STATION below are real.")
        BasicText("Tap any block near the playhead to see where it came from and why it can be trusted.", style = Tokens.Text.small.style(Ink.textSecondary))
        Canvas(Modifier.fillMaxWidth().height(150.dp).pointerInput(Unit) {
            detectTapGestures { p -> val v = p.x / (size.width / 390f); if (v >= 60f && v < 204f) picked = ((v - 60f) / 12f).toInt() }
        }.semantics { contentDescription = "Buffer timeline: five seconds played, the next twelve seconds block by block, then everything downloaded to the frontier six hours ahead, then not yet. Demo data." }) {
            val f = size.width / 390f
            val mid = 74.dp.toPx(); val h = 44.dp.toPx()
            fun x(v: Float) = v * f
            // Played: four thin bars a second, in muted grey.
            for (i in 0 until 20) drawRect(Ink.muted, Offset(x(i * 3f), mid - h * 0.5f * loudness(i)), Size(2f * f, h * loudness(i)))
            // Near: one tile per second block, four accent bars each.
            for (s in 0 until 12) {
                drawRect(Ink.accent.copy(alpha = 0.10f), Offset(x(60f + s * 12f) + 0.5f, mid - h / 2f), Size(11f * f, h))
                for (b in 0 until 4) { val l = loudness(100 + s * 4 + b); drawRect(Ink.accent, Offset(x(60f + s * 12f + b * 3f), mid - h * 0.5f * l), Size(2f * f, h * l)) }
            }
            picked?.let { s -> drawRect(Ink.text, Offset(x(60f + s * 12f) - 1.dp.toPx(), mid - h / 2f - 3.dp.toPx()), Size(11f * f + 2.dp.toPx(), h + 6.dp.toPx()), style = Stroke(1.5.dp.toPx())) }
            // Downloaded, far: a loudness band at 55%, on a log axis.
            var px = x(204f)
            while (px < x(330f)) { val l = loudness((px / 3f).toInt() + 300); drawRect(Ink.accent.copy(alpha = 0.55f), Offset(px, mid - h * 0.5f * l), Size(2.2f * f, h * l)); px += 3f * f }
            // Not yet: a dashed rail.
            drawLine(Ink.faint, Offset(x(330f), mid), Offset(x(390f), mid), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
            // Frontier and playhead.
            drawLine(Ink.accent, Offset(x(330f), mid - h / 2 - 8.dp.toPx()), Offset(x(330f), mid + h / 2 + 8.dp.toPx()), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
            drawLine(Ink.text, Offset(x(60f), mid - h / 2 - 10.dp.toPx()), Offset(x(60f), mid + h / 2 + 8.dp.toPx()), 2.dp.toPx())
            label(CLOCK_FMT.format(Instant.ofEpochSecond(0, utc)), x(60f), mid - h / 2 - 16.dp.toPx(), 9f, Ink.text)
            // On a dark backing, so lines never cross it (hand-off 51).
            run {
                val tp = Paint().apply { textSize = 9.sp.toPx(); isAntiAlias = true }
                val wText = tp.measureText("FRONTIER +$ahead")
                drawRoundRect(Ink.bg, Offset(size.width - wText - 8.dp.toPx(), mid - h / 2 - 27.dp.toPx()), Size(wText + 8.dp.toPx(), 15.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            }
            label("FRONTIER +$ahead", size.width - 4.dp.toPx(), mid - h / 2 - 16.dp.toPx(), 9f, Ink.accent, Paint.Align.RIGHT)
            // Blocks in flight: from the station (solid) and from listeners (outline), easing onto the frontier.
            for (k in 0 until 3) {
                val t = (phase + k / 3f) % 1f
                val ease = 1f - (1f - t) * (1f - t)
                val cx = x(390f) - (x(390f) - x(330f)) * ease
                val s = 9.dp.toPx() * (1f - 0.4f * ease); val y = mid + h / 2 + 22.dp.toPx() + (k % 2) * 2.dp.toPx()
                if (k != 1) drawRect(Ink.accent.copy(alpha = 1f - 0.5f * ease), Offset(cx - s / 2, y - s / 2), Size(s, s))
                else drawRect(Ink.accent, Offset(cx - s / 2, y - s / 2), Size(s, s), style = Stroke(1.dp.toPx()))
            }
            // Axis labels: seconds in the near zone, then log.
            // Labels only where there's room (hand-off 51): 10 m keeps its tick unlabelled; 6 h only 40 px clear of 24 h; none within 24 px of the frontier.
            val axisY = size.height - 6.dp.toPx()
            val frontierX = x(330f)
            val wide = Paint().apply { textSize = 8.5f.sp.toPx() }.measureText("24 h")
            val axis = listOf(0f to "−5 s", 120f to "+5 s", 180f to "+10 s", 225f to "1 m", 262f to "", 300f to "1 h", 322f to "6 h")
            for ((v, text) in axis) {
                drawLine(Ink.faint, Offset(x(v), axisY - 14.dp.toPx()), Offset(x(v), axisY - 10.dp.toPx()), 1.dp.toPx())
                if (text.isEmpty() || (v > 0f && kotlin.math.abs(x(v) - frontierX) < 24.dp.toPx())) continue
                if (text == "6 h" && size.width - wide - x(v) < 40.dp.toPx()) continue
                label(text, x(v), axisY, 8.5f, Ink.textSecondary, if (v == 0f) Paint.Align.LEFT else Paint.Align.CENTER)
            }
            label("24 h", size.width, axisY, 8.5f, Ink.textSecondary, Paint.Align.RIGHT)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText("▮ played", style = Tokens.Text.small.style(Ink.muted)); BasicText("▮ downloaded", style = Tokens.Text.small.style(Ink.accent))
            BasicText("▯ not yet", style = Tokens.Text.small.style(Ink.faint)); BasicText("■ station  □ listeners", style = Tokens.Text.small.style(Ink.textSecondary))
        }
        }
        Row(Modifier.fillMaxWidth().height(88.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("AHEAD", ahead, if (allHere) "all downloaded" else "downloaded", Modifier.weight(1f))
            StatTile("FILLING", filling.first, filling.second, Modifier.weight(1f))
            StatTile("FROM STATION", fromStation.first, fromStation.second, Modifier.weight(1f).clickable(role = Role.Button, onClick = openSwarm))
        }
        Card {
            BasicText("UP NEXT", style = Tokens.Text.cardLabel.style())
            if (upNext.isEmpty()) BasicText("Nothing after this set yet.", style = Tokens.Text.small.style(Ink.textSecondary))
            for (u in upNext) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(hhmm(u.heardNs), Modifier.width(56.dp), Tokens.Text.valueSmall.style())
                    Column(Modifier.weight(1f)) {
                        BasicText(u.item.title, style = Tokens.Text.body.style(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (u.newOrder) BasicText("new order" + (u.was?.let { " · was ${it.title}" } ?: ""), style = Tokens.Text.small.style(org.beachsync.proto.Lane.NET.color()))
                    }
                    if (lib!!.file(u.item.id).exists()) BasicText("✓ ready", style = Tokens.Text.small.style(Ink.accent))
                    else BasicText("downloading", style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
        }
    }
    picked?.let { BlockProvenanceSheet(it, utc, item?.id ?: "set") { picked = null } }
    }
}
