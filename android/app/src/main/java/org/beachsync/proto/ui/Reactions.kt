package org.beachsync.proto.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import org.beachsync.proto.NameTag
import org.beachsync.proto.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.FlowTime
import org.beachsync.proto.KeptLedger
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.MeshView
import org.beachsync.proto.PearsEngine
import org.beachsync.proto.STREAM_EPOCH_NS
import org.beachsync.proto.Session
import org.beachsync.proto.keptTime
import org.beachsync.proto.playingAt

/** Silent reactions (hand-off 53, 77): fire, Bolt, love, wow, party, Arooo. Slots 1 and 5 are drawn (REACT_ICON), never an emoji font. */
val EMOJI = listOf("🔥", "", "❤️", "😮", "🎉", "")
/** The "wow" slot. Home hides it from the gesture row and counts; it is still sent and received as before, so old phones count together. */
const val FACE = 3
val REACT_NAMES = listOf("fire", "Bolt", "love", "wow", "party", "Arooo")
/** Hand-off 77: Bolt replaces 🙌 and Arooo replaces 👋. A received 🙌 or 👋 index is the same slot, so old and new phones count together. */
private val REACT_ICON = mapOf(1 to R.drawable.emoji_bolt, 5 to R.drawable.emoji_arooo)

/** One reaction at [size] dp: the drawn icon for Bolt and Arooo (Arooo at 1.15x, Bolt without blur or highlight under 20 dp), else the font emoji. */
@Composable
fun ReactGlyph(i: Int, size: Dp, modifier: Modifier = Modifier) {
    val res = if (i == 1 && size < 20.dp) R.drawable.emoji_bolt_small else REACT_ICON[i]
    if (res != null) Image(painterResource(res), null, modifier.size(if (i == 5) size * 1.15f else size))
    else BasicText(EMOJI[i], modifier, Tokens.Text.body.style().copy(fontSize = (size.value * 0.92f).sp))
}

/** The painter for slot [i] in a Canvas (Swarm), or null for a font-emoji slot. */
@Composable
fun reactPainter(i: Int): Painter? = REACT_ICON[i]?.let { painterResource(if (i == 1) R.drawable.emoji_bolt_small else it) }

/** Settings › Listening: Show reactions, Send reactions (both on). Settings › Delivery: Thank-you notes (on). Kept on the phone. */
object ReactPrefs {
    var show by mutableStateOf(true); private set
    var send by mutableStateOf(true); private set
    var thanks by mutableStateOf(true); private set
    private var loaded = false
    fun load(ctx: Context) {
        if (loaded) return
        val p = ctx.getSharedPreferences("react", Context.MODE_PRIVATE)
        show = p.getBoolean("show", true); send = p.getBoolean("send", true); thanks = p.getBoolean("thanks", true); loaded = true
    }
    fun set(ctx: Context, show: Boolean = this.show, send: Boolean = this.send, thanks: Boolean = this.thanks) {
        this.show = show; this.send = send; this.thanks = thanks
        ctx.getSharedPreferences("react", Context.MODE_PRIVATE).edit().putBoolean("show", show).putBoolean("send", send).putBoolean("thanks", thanks).apply()
    }
}

/** `1.4 k` above 100, else the number. */
internal fun reactCount(n: Int) = when { n >= 100_000 -> "${n / 1000} k"; n >= 1000 -> "%.1f k".format(n / 1000.0); n > 100 -> "${(n + 5) / 10 * 10}"; else -> "$n" }

/** Milliseconds from flowtime [utc] to the next beat 1 at the ear, from the set's beat grid; null without one. */
fun msToNextBar(lib: LibraryStore, utc: Long): Long? {
    val (item, offS) = playingAt(lib.editions, lib.dMs, utc) ?: return null
    val frac = Math.floorMod(utc - lib.dMs * 1_000_000L - STREAM_EPOCH_NS, 1_000_000_000L) / 1e9
    val p = lib.beats(item.id)?.at((offS + frac) * 48000.0) ?: return null
    return (((p.beats - p.beatInBar) - p.beatFrac) * 60_000.0 / p.bpm).toLong()
}

/** The tray under the mesh card on Now playing; the Chat chip sits in its header (hand-off 77). [chat] draws it, and is null-safe when the station has no Keet room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReactionTray(v: MeshView, lib: LibraryStore?, chat: @Composable () -> Unit = {}, hideZeroCounts: Boolean = false, hideFace: Boolean = false, chatInline: (@Composable () -> Unit)? = null, name: NameTag? = null) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { ReactPrefs.load(ctx) }
    val tick = rememberTick(100).value
    var sent by remember { mutableStateOf<Pair<Int, Long>?>(null) }   // which, and when (uptime ms)
    val now = android.os.SystemClock.uptimeMillis()
    val cooling = sent?.let { now - it.second < 3000 } == true
    // Others' reactions float up on the next beat 1, so everyone's land together.
    val floats = remember { ArrayList<Triple<Int, Long, Float>>() }   // emoji, when it shows (uptime ms), x position 0–1
    val seen = remember { HashSet<String>() }
    if (ReactPrefs.show && !ScreenPrefs.noFlashing) for (r in v.reactRecent) {
        val id = r.key8 + r.emoji + ((System.currentTimeMillis() - r.agoMs) / 500)
        if (r.mine || !seen.add(id)) continue
        val utc = FlowTime.fit()?.utcAt(Session.nowBoot()) ?: (System.currentTimeMillis() * 1_000_000L)
        floats.add(Triple(r.emoji, now + (lib?.let { msToNextBar(it, utc) } ?: 0L), ((r.key8.hashCode() and 0xFFFF) % 100) / 100f))
        if (seen.size > 500) seen.clear()
    }
    floats.removeAll { now - it.second > 1200 }
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Column(Modifier.fillMaxWidth().nameTag(name).background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.Center) {
                BasicText("REACT", Modifier.align(Alignment.CenterVertically), Tokens.Text.cardLabel.style())
                if (ReactPrefs.show) {
                    val top = v.reactCounts.withIndex().filter { it.value > 0 && !(hideFace && it.index == FACE) }.sortedByDescending { it.value }.take(2)
                    if (top.isEmpty()) BasicText("quiet · last min", Modifier.align(Alignment.CenterVertically), Tokens.Text.small.style(Ink.textSecondary))
                    else Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        top.forEachIndexed { n, t ->
                            if (n > 0) BasicText("·", style = Tokens.Text.small.style(Ink.textSecondary))
                            ReactGlyph(t.index, 14.dp); BasicText(reactCount(t.value), style = Tokens.Text.small.style(Ink.textSecondary))
                        }
                        BasicText("· last min", style = Tokens.Text.small.style(Ink.textSecondary))
                    }
                }
            }
            chat()
        }
        Box {
            if (!ReactPrefs.send && chatInline != null) KeetLine()
            if (ReactPrefs.send) Row(Modifier.fillMaxWidth().padding(top = if (chatInline != null) 6.dp else 0.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                for (i in EMOJI.indices) {
                    if (hideFace && i == FACE) continue
                    val mine = sent?.first == i && cooling
                    Column(
                        Modifier.alpha(if (cooling && !mine) 0.35f else 1f).clickable(enabled = !cooling, role = Role.Button) { sent = i to android.os.SystemClock.uptimeMillis(); PearsEngine.react(i) }
                            .semantics { contentDescription = "React ${REACT_NAMES[i]}" },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.size(48.dp).border(if (mine) 2.dp else 1.dp, if (mine) Ink.accent else Ink.border, CircleShape), Alignment.Center) {
                            ReactGlyph(i, 24.dp)
                        }
                        // hideZeroCounts (new Home only): no blank count line under the emoji while nobody has reacted.
                        if (ReactPrefs.show && !(hideZeroCounts && v.reactCounts.all { it == 0 })) BasicText(if (v.reactCounts[i] > 0) reactCount(v.reactCounts[i]) else " ", style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 10.sp))
                    }
                }
                if (chatInline != null) {
                    Box(Modifier.width(1.dp).height(48.dp).background(Ink.border))
                    Box(Modifier.height(48.dp), Alignment.Center) { chatInline() }
                }
            }
            for ((e, at, x) in floats) {
                val t = (now - at) / 1200f
                if (t < 0f) continue
                Box(Modifier.fillMaxWidth(x.coerceIn(0.05f, 0.95f)).wrapContentWidth(Alignment.End).offset(y = (-40 * t).dp).alpha(1f - t)) { ReactGlyph(e, 22.dp) }
            }
        }
        if (ReactPrefs.send && cooling) BasicText("Sent · lands on the next beat 1 for everyone", style = Tokens.Text.small.style(Ink.accent))
    }
    tick.let { }
}

/** Swarm: who reacted in the last second, by short key, for a ring and a small emoji at their node. */
fun pulses(v: MeshView?): Map<String, Pair<Int, Float>> =
    if (!ReactPrefs.show || ScreenPrefs.noFlashing) emptyMap()
    else v?.reactRecent?.filter { !it.mine && it.agoMs < 1000 }?.associate { it.key8 to (it.emoji to it.agoMs / 1000f) }.orEmpty()

/** Swarm's headline (hand-off 53): today, explained, and this week's bars. Hidden when receive-only. */
@Composable
fun KeptHeadline(v: MeshView) {
    if (!v.sharing) return
    val ctx = LocalContext.current
    rememberTick(10_000).value
    val week = KeptLedger.week(ctx)
    val today = week.last()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(
            if (today.people == 0) "Nobody has needed music from you yet today. When they do, it shows here."
            else "You kept ${today.people} ${if (today.people == 1) "person" else "people"} listening for ${keptTime(today.seconds)} today",
            style = if (today.people == 0) Tokens.Text.body.style(Ink.textSecondary) else Tokens.Text.screenTitle.style().copy(fontSize = 20.sp),
        )
        BasicText("Music you passed on that they played, counted on this phone only. Never named, never sent.", style = Tokens.Text.small.style(Ink.textSecondary))
        val max = week.maxOf { it.seconds }.coerceAtLeast(1)
        Canvas(Modifier.fillMaxWidth().height(40.dp).semantics { contentDescription = "This week: " + week.joinToString { "${it.people} people" } }) {
            val bw = size.width / 7f
            week.forEachIndexed { i, d ->
                val h = (size.height - 2.dp.toPx()) * d.seconds / max
                drawRoundRect(if (i == 6) Ink.accent else Ink.track, Offset(i * bw + bw * 0.2f, size.height - h.coerceAtLeast(2.dp.toPx())), Size(bw * 0.6f, h.coerceAtLeast(2.dp.toPx())), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            }
        }
    }
}

/** The mesh card's third line (hand-off 53): `Helped 3 listeners · 2 h 10 m today`, or null when there's nothing to say. */
fun helpedLine(ctx: Context, v: MeshView): String? {
    if (!v.sharing) return null
    val d = KeptLedger.week(ctx).last()
    return if (d.people == 0) null else "${d.people} ${if (d.people == 1) "listener" else "listeners"} · ${keptTime(d.seconds)} today"
}

/** Once a day, after the first hour passed on, only while the app is open (hand-off 53). */
@Composable
fun androidx.compose.foundation.layout.BoxScope.ThankYouNote() {
    val ctx = LocalContext.current
    val v = PearsEngine.view ?: return
    rememberTick(30_000).value
    var showing by remember { mutableStateOf<Pair<String, Long>?>(null) }
    LaunchedEffect(Unit) { ReactPrefs.load(ctx) }
    if (showing == null && ReactPrefs.thanks && v.sharing) {
        val d = KeptLedger.week(ctx).last()
        val p = ctx.getSharedPreferences("react", Context.MODE_PRIVATE)
        if (d.seconds >= 3600 && p.getString("thanked", "") != d.date.toString()) {
            p.edit().putString("thanked", d.date.toString()).apply()
            showing = "You kept ${d.people} ${if (d.people == 1) "person" else "people"} listening today" to android.os.SystemClock.uptimeMillis()
        }
    }
    showing?.let { (text, at) -> if (android.os.SystemClock.uptimeMillis() - at < 6000) Toast(text, null, {}, Modifier.align(Alignment.BottomCenter)) }
}
