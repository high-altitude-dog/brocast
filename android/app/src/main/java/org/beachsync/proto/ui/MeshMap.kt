package org.beachsync.proto.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/*
 * The compact Mesh card (hand-off 81, BL-091; Test features): a small live map of who this phone is connected to, three figures, and at most one line
 * of news. Its rules are MeshFace.kt. UI thread only: it reads the status the engine publishes once a second and, on Dispatchers.IO, the log of who
 * sent each block. The moving blocks redraw the map alone, and only while blocks do move.
 */

private const val YOU_X = 34f
private const val YOU_Y = 56f
private const val RING = 12f
private const val FLAG = 10.5f
private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.UK)

/** A time of day; with the day when it's more than 20 hours off. */
private fun clockWords(ms: Long): String = (if (abs(ms - System.currentTimeMillis()) > 20 * 3_600_000L) DAY_CLOCK else CLOCK).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
private fun placeName(code: String): String? = Locale("", code).getDisplayCountry(Locale.UK).takeIf { it.isNotEmpty() && it != code }

/** Who sent the block at the ear, from the engine's log beside the set. Read again every 2 s until the set is whole. */
@Composable
private fun rememberServer(lib: LibraryStore?, playing: Pair<LibraryItem, Long>?): Server {
    val id = playing?.first?.id
    var src by remember(id) { mutableStateOf<BlockSources?>(null) }
    LaunchedEffect(id, lib) {
        if (id == null || lib == null) return@LaunchedEffect
        while (true) {
            val whole = withContext(Dispatchers.IO) { val w = lib.file(id).exists(); src = BlockSources.read(lib.sourcesFile(id)); w }
            if (whole) break
            delay(2000)
        }
    }
    if (playing == null) return Server(Server.Kind.NOTHING)
    val s = src ?: return Server(Server.Kind.LIBRARY)
    val i = (playing.second / maxOf(1, s.blockSeconds)).toInt()
    val from = (if (i in 0 until s.blocks) s.sourceOf(i) else null) ?: return Server(Server.Kind.LIBRARY)
    return when {
        from.blossom != null -> Server(Server.Kind.WEB, name = from.blossom)
        from.station -> Server(Server.Kind.STATION, from.key, path = from.route)
        else -> Server(Server.Kind.LISTENER, from.key, from.nym?.let(::nymCase), from.country.takeIf { it.length == 2 }, from.route)
    }
}

/** What the picture of the swarm shows and says now: both Homes read it. */
internal class MeshNow(
    val peers: List<MapPeer>, val shown: List<MapPeer>, val serving: String?, val news: MeshNews?, val chip: String, val tint: androidx.compose.ui.graphics.Color, val who: Pair<String, String>, val figures: List<Pair<String, String>>,
)

@Composable
internal fun rememberMeshNow(v: MeshView, lib: LibraryStore?, playing: Pair<LibraryItem, Long>?, s: Session?, boot: Long, orderEndMs: Long?): MeshNow {
    val ctx = LocalContext.current
    Flags.init(ctx)
    val peers = v.peers.map { MapPeer(it.key, it.station, it.path, it.toYouKbps, it.fromYouKbps, it.countryCode, it.rttMs, it.nym) }
    val alone = peers.isEmpty()
    val server = rememberServer(lib, playing)
    val serving = server.key?.takeIf { k -> peers.any { it.key == k } }
    val order = remember { MapOrder() }
    val shown = order.shown(peers, serving)
    val aloneSince = remember(alone) { boot }
    val held = s?.nudge?.state?.let { st -> if (st.closing && st.held0 != 0L) st.heldAt(boot) else 0L } ?: 0L
    val news = meshNews(peers, v.air, v.moments?.stationOfflineSinceMs, orderEndMs, if (held != 0L) fmtDuration(abs(held).toDouble()) else null, System.currentTimeMillis(), ::clockWords)
    // The same words and rule as the chip at the top of Home.
    val (chip, tint) = if (v.stations.isNotEmpty()) "FROM STATION" to Ink.accent else if (!alone) "FROM LISTENERS" to Ink.cyan else "LOOKING" to Ink.muted
    val who = serverWords(server, ::placeName)
    val count = peerWords(peers)
    val figures = if (alone) aloneWords(v.announcing, (boot - aloneSince) / 60_000_000_000L, server.kind != Server.Kind.NOTHING)
        else listOf(rateWords(peers.sumOf { it.inKbps }, peers.sumOf { it.outKbps }) to if (v.sharing) "in · out" else "in · out (this phone only receives)", count, who)
    return MeshNow(peers, shown, serving, news, chip, tint, who, figures)
}

/** [playing]: what's at the ear, null while nothing is. [boot]: now, once a second. */
@Composable
internal fun MeshCardCompact(
    v: MeshView, lib: LibraryStore?, playing: Pair<LibraryItem, Long>?, s: Session?, boot: Long, orderEndMs: Long?, openSwarm: () -> Unit, openNudge: () -> Unit,
) {
    val n = rememberMeshNow(v, lib, playing, s, boot, orderEndMs)
    val peers = n.peers; val shown = n.shown; val serving = n.serving; val news = n.news; val chip = n.chip; val tint = n.tint; val who = n.who; val figures = n.figures
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Column(
        Modifier.fillMaxWidth().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.cardBorder, shape).clickable(role = Role.Button, onClickLabel = "open Swarm", onClick = openSwarm)
            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = if (news != null) 2.dp else 12.dp)
            .semantics { contentDescription = meshTalk(chip, peers, who, news) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText("MESH", Modifier.weight(1f), Tokens.Text.cardLabel.style())
            BasicText("● $chip", style = Tokens.Text.valueSmall.style(tint).copy(fontSize = 11.sp), maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PeerMap(shown, peers.size - shown.size, serving)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                figures.forEach { (value, label) ->
                    Column {
                        BasicText(value, style = if (value.startsWith("↓")) Tokens.Text.valueSmall.style(Ink.text).copy(fontSize = 16.sp) else BOLD, maxLines = if (value == who.first) 2 else 1, overflow = TextOverflow.Ellipsis)
                        BasicText(label, style = LABEL, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (news != null) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.border))
            Row(
                Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button) { if (news.kind == MeshNews.Kind.REALIGN) openNudge() else openSwarm() }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(news.text, Modifier.weight(1f), Tokens.Text.small.style(if (news.amber) Ink.warn else if (news.kind == MeshNews.Kind.REALIGN) Ink.accent else Ink.muted).copy(fontSize = 13.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                BasicText("›", Modifier.padding(start = 8.dp), Tokens.Text.body.style(Ink.textSecondary))
            }
        } else {
            val (passed, reacted) = meshFoot(v.upBytes, v.reactCounts.sum())
            if (passed != null || reacted != null) Row(Modifier.padding(top = 8.dp)) {
                BasicText(passed ?: "", Modifier.weight(1f), FOOT, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (reacted != null) BasicText(reacted, style = FOOT, maxLines = 1)
            }
        }
    }
}

private val BOLD: TextStyle get() = Tokens.Text.bodyStrong.style(Ink.text).copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
private val LABEL: TextStyle get() = Tokens.Text.small.style(Ink.muted).copy(fontSize = 11.sp)
private val FOOT: TextStyle get() = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 11.sp)

/** 150 × 112 dp: YOU on the left, flags on an arc to the right. [more]: how many aren't drawn. */
@Composable
internal fun PeerMap(peers: List<MapPeer>, more: Int, serving: String?, you: String = "YOU") {
    val ctx = LocalContext.current
    val still = remember(ScreenPrefs.noFlashing) {
        ScreenPrefs.noFlashing || runCatching { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
    // A block is a second of music, so it takes a second to arrive. Read only while drawing, so nothing is laid out again for it.
    val phase: State<Float>? = if (still || peers.none { it.inKbps > 0 || it.outKbps > 0 }) null else
        rememberTurn(1000)
    val places = remember(peers.size) { mapPlaces(peers.size) }
    Box(Modifier.size(150.dp, 112.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val you = Offset(YOU_X.dp.toPx(), YOU_Y.dp.toPx())
            if (peers.isEmpty()) for ((i, r) in listOf(22f, 35f, 47f).withIndex()) drawCircle(Ink.cyan.copy(alpha = 0.6f - 0.2f * i), r.dp.toPx(), you, style = Stroke(1.dp.toPx()))
            peers.forEachIndexed { i, p ->
                val (x, y) = places[i]
                val at = Offset(you.x + x.dp.toPx(), you.y + y.dp.toPx())
                line(p, you, at, p.key == serving, phase?.value)
                val r = FLAG.dp.toPx()
                if (!drawFlagRound(p.country, at, r)) {   // no country known: a plain disc, with a square on it for the station
                    drawCircle(Ink.track, r, at); drawCircle(Ink.muted, r - 0.5.dp.toPx(), at, style = Stroke(1.dp.toPx()))
                    if (p.station) { val q = 7.dp.toPx(); drawRect(Ink.text, Offset(at.x - q / 2, at.y - q / 2), Size(q, q)) }
                }
                if (p.key == serving) drawCircle(Ink.accent, r + 1.dp.toPx(), at, style = Stroke(2.dp.toPx()))
            }
            drawCircle(Ink.bg, RING.dp.toPx(), you)
            drawCircle(Ink.text, RING.dp.toPx() - 1.dp.toPx(), you, style = Stroke(2.dp.toPx()))
            drawCircle(Ink.text, 4.dp.toPx(), you)
        }
        BasicText(you, Modifier.offset(x = (YOU_X - 20).dp, y = (YOU_Y + RING + 3).dp).width(40.dp), Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 9.sp, textAlign = TextAlign.Center), maxLines = 1)
        if (more > 0) BasicText("+$more", Modifier.align(Alignment.BottomEnd), Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 11.sp), maxLines = 1)
    }
}

/** One connection: solid is direct, dashed is hole-punched, dotted goes through a relay. Its blocks: filled ones come in, outlined ones are passed on. */
private fun DrawScope.line(p: MapPeer, you: Offset, at: Offset, serving: Boolean, phase: Float?) {
    val far = hypot(at.x - you.x, at.y - you.y)
    val ux = (at.x - you.x) / far; val uy = (at.y - you.y) / far
    val a = Offset(you.x + ux * RING.dp.toPx(), you.y + uy * RING.dp.toPx())
    val b = Offset(at.x - ux * (FLAG + 1).dp.toPx(), at.y - uy * (FLAG + 1).dp.toPx())
    val effect = if (p.relayed) PathEffect.dashPathEffect(floatArrayOf(0.5.dp.toPx(), 4.dp.toPx())) else if (p.punched) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null
    drawLine(if (serving) Ink.accent else Ink.muted, a, b, (if (serving) 2f else 1.2f).dp.toPx(), if (p.relayed) StrokeCap.Round else StrokeCap.Butt, effect)
    fun block(t: Float, comes: Boolean) {
        val k = if (comes) 1 - t else t
        val c = Offset(a.x + (b.x - a.x) * k, a.y + (b.y - a.y) * k)
        val q = 5.dp.toPx()
        drawRect(if (comes) Ink.accent else Ink.surface, Offset(c.x - q / 2, c.y - q / 2), Size(q, q))
        if (!comes) drawRect(Ink.textSecondary, Offset(c.x - q / 2, c.y - q / 2), Size(q, q), style = Stroke(1.dp.toPx()))
    }
    val n = blocksOn(p.inKbps); val m = blocksOn(p.outKbps)
    for (i in 0 until n) block(if (phase == null) 0.5f + 0.16f * i else (phase + i * 0.5f) % 1f, true)
    for (i in 0 until m) block(if (phase == null) 0.25f + 0.16f * i else (phase + 0.25f + i * 0.5f) % 1f, false)
}
