@file:OptIn(ExperimentalLayoutApi::class)

package org.beachsync.proto.ui.look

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.*
import org.beachsync.proto.ui.*

/*
 * The things on Home that show something, not only a figure: the swarm, the reactions, the party, the sync, what's arriving, where today's artists are from and the news. Each is a name with
 * what's true of it now, and under it the picture, without a box round it. They read what the old tiles read, through the same code.
 */

/** A piece of Home: its name and, at the end, what it is now; the whole line opens its page. Under it the thing itself. */
@Composable
private fun Block(name: String, word: String? = null, figure: String? = null, tint: Color = Ink.muted, end: (@Composable () -> Unit)? = null, open: () -> Unit, gap: Int = 8, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap.dp)) { LookRow(name, word = word, figure = figure, wordTint = tint, min = 44.dp, end = end, onClick = open); content() }

/** Who the music comes from, as a picture: this phone, the others by their flags, and what passes between them. */
@Composable
internal fun SwarmBlock(l: Listening, nav: LookNav) {
    val v = l.mesh ?: return
    val n = rememberMeshNow(v, l.lib, l.playing.takeIf { l.silentS == 0L }, l.s, l.boot, orderEndMs(l.lib))
    Block("Swarm", word = when { v.stations.isNotEmpty() -> "from the station"; n.peers.isNotEmpty() -> "from listeners"; else -> "looking" }, tint = n.tint, open = nav.swarm) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "open Swarm", onClick = nav.swarm).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            PeerMap(n.shown, n.peers.size - n.shown.size, n.serving, "you")
            Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                for ((value, label) in n.figures) Column {
                    BasicText(value, style = if (value.startsWith("↓")) monoStyle.copy(fontSize = 15.sp) else nameStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(LookPlan.plain(label), style = whatStyle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val news = n.news
        if (news != null) Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button) { if (news.kind == MeshNews.Kind.REALIGN) nav.nudge() else nav.swarm() }, Alignment.CenterStart) {
            LookText(LookPlan.plain(news.text), tint = if (news.amber) Ink.warn else if (news.kind == MeshNews.Kind.REALIGN) Ink.accent else null)
        } else meshFoot(v.upBytes, 0).first?.let { BasicText(LookPlan.plain(it), style = whatStyle) }
    }
}

/** The five signs, one tap from the music, and what everyone sends rising over them. */
@Composable
internal fun ReactBlock(v: MeshView, lib: LibraryStore?, open: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { ReactPrefs.load(ctx) }
    if (!ReactPrefs.send && !ReactPrefs.show) return
    val n = reacts(v)
    Block("React", word = if (!ReactPrefs.show) null else if (n == 0) "quiet, last minute" else "$n in the last minute", open = open, gap = 0) { Box { Emoji(v); ReactFloats(v, lib, Modifier.matchParentSize()) } }
}

@Composable
internal fun PartyBlock(open: () -> Unit) {
    val p = rememberParty(); val n = p.guests.size + if (p.joined) 1 else 0
    Block("Party here", word = if (n > 0) "$n here" else if (p.near > 0) "${p.near} nearby" else "nobody yet", tint = if (n > 0) Ink.accent else Ink.muted, open = open) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "open Party here", onClick = open).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Circle(p, null, 104.dp, Modifier.width(132.dp), names = false)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { BasicText(p.face.headline, style = nameStyle, maxLines = 3); BasicText(LookPlan.plain(p.face.detail), style = whatStyle, maxLines = 4, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** How close this phone is to everyone's clock, where that comes from, and what would make it closer. */
@Composable
internal fun SyncBlock(l: Listening, nav: LookNav) {
    val clock = FlowTime.fit()?.errAt(l.boot) ?: Double.NaN
    Block("Sync", word = if (l.hearNs.isNaN()) "getting the time" else null, figure = if (l.hearNs.isNaN()) null else "±" + fmtDuration(l.hearNs), open = nav.signals) {
        if (l.hearNs.isNaN() || clock.isNaN()) { LookText("This shows how close you are to the others, as soon as satellites or the internet answer."); return@Block }
        val half = kotlin.math.sqrt(clock * clock + l.lagUncNs * l.lagUncNs)
        SyncWindow(l.s?.nudge?.gapAt(l.boot)?.toDouble() ?: 0.0, half, listOf("everyone", "earlier", "later"))
        // One bar, split by what each part adds: the clock in the station's colour, the sound's way out in amber.
        val sound = (l.lagUncNs * l.lagUncNs / (half * half)).toFloat().coerceIn(0f, 1f)
        Row(Modifier.fillMaxWidth().height(5.dp).background(Ink.accent, CircleShape)) { if (sound > 0f) Box(Modifier.weight(sound).fillMaxHeight().background(Ink.warn, CircleShape)); if (sound < 1f) Spacer(Modifier.weight(1f - sound)) }
        val s = "±" + fmtDuration(l.lagUncNs); val c = "±" + fmtDuration(clock)
        val it = when (l.out.kind) { OutputKind.HEADPHONES -> "how late your headphones play"; else -> "how late your ${l.sound} plays" }
        LookText((if (l.s == null) "Playing now, you’d hear it within ±${fmtDuration(l.hearNs)} of everyone. " else "") + if (l.lagUncNs >= clock) "Most of it is $it, $s. The clock adds $c." else "Most of it is the clock, $c. $it, $s, adds the rest.".replace(". how", ". How"))
        if (l.lagUncNs >= clock && !l.measured) LookButton("Measure it, and get closer", Btn.TEXT, small = true, onClick = nav.calibration)
        else if (l.lagUncNs < clock) BasicText("More satellites make it closer: a window helps.", style = whatStyle)
    }
}

/** The set coming in now, piece by piece; nothing at all while nothing comes. */
@Composable
internal fun ArrivingBlock(lib: LibraryStore?, nav: LookNav) {
    val r = rememberReceiving(lib) ?: return
    Block("Arriving", word = if (r.ready) "ready" else if (r.metered) "waits for Wi-Fi" else null, figure = if (r.ready || r.metered) null else LookPlan.rate(r.rate), tint = if (r.metered) Ink.warn else Ink.accent, end = if (r.ready || r.metered) null else ({ RateLine(r.rates) }), open = nav.ahead) {
        LookText(r.title, tint = Ink.text)
        BlockMap(r, Modifier.fillMaxWidth().height(70.dp).clickable(role = Role.Button, onClickLabel = "see where it came from") { if (r.id.isEmpty()) nav.swarm() else nav.whereFrom(r.id) }.semantics { contentDescription = "${(r.frac * 100).toInt()} percent of ${r.title} is here" })
        PearsEngine.blossom?.takeIf { !r.ready && it.activeHost != null }?.let { b -> LookRow("From a backup server", b.activeHost, figure = if (b.lastRate > 0) LookPlan.rate(b.lastRate) else null, min = 40.dp) }
        BasicText(when {
            r.ready -> "Every piece checked."
            else -> "${r.blocks} of 160 pieces here and checked, from ${if (r.mesh) "listeners" else "the station"}" + (if (r.eta < 0) "." else ", ready in ${if (r.eta >= 60) "${r.eta / 60} min" else "${r.eta} s"}.")
        }, style = whatStyle)
    }
}

/** Where today's artists come from, a flag each; the one on now has a ring. */
@Composable
internal fun OnAirBlock(l: Listening, open: () -> Unit) {
    val lib = l.lib ?: return; val ed = editionAt(lib.editions, l.utc - lib.dMs * 1_000_000L) ?: return
    val from = remember(ed, l.boot / 30_000_000_000L) { ed.items.mapNotNull { i -> lib.artistOf(i.id)?.second?.firstOrNull() }.distinct() }
    val now = l.playing?.first?.id?.let { lib.artistOf(it)?.second?.firstOrNull() }
    Block("On air today", word = "${ed.items.size} ${if (ed.items.size == 1) "set" else "sets"}", open = open) {
        if (from.isNotEmpty()) FlowRow(Modifier.fillMaxWidth().offset(x = (-4).dp).clickable(role = Role.Button, onClickLabel = "open the set list", onClick = open).semantics(mergeDescendants = true) { contentDescription = "Artists from " + from.joinToString(", ") { countryName(it) } }, Arrangement.spacedBy(5.dp), Arrangement.spacedBy(4.dp)) {
            for (c in from) Box(Modifier.border(1.5.dp, if (c == now) Ink.accent else Color.Transparent, RoundedCornerShape(6.dp)).padding(4.dp)) { FlagRect(c, 28.dp, 21.dp) }
        }
        LookText((if (from.size > 1) "Artists from ${from.size} countries. " else "") + "One running order, everyone at the same second.")
    }
}

/** The latest bulletin, over the music, for headphones without a button. Held for two seconds, so a pocket can't start it. */
@Composable
internal fun NewsBlock(open: () -> Unit) {
    val ctx = LocalContext.current
    rememberTick(250).value
    val busy = News.phase != News.Phase.IDLE
    Block("News", word = if (busy) (if (News.phase == News.Phase.GETTING) "coming" else "playing") else if (News.on) "on the button too" else null, tint = if (busy) Ink.accent else Ink.muted, open = open) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            for (s in listOf(News.Source.BBC, News.Source.NPR)) HoldButton(Modifier.weight(1f).semantics { contentDescription = "${if (busy) "Stop the news" else "Play the latest news from ${s.name}"}"; onClick { News.playFrom(ctx, s); true } }, { News.playFrom(ctx, s) }) { if (s == News.Source.BBC) BbcMark() else NprMark() }
        }
        BasicText(when (News.phase) {
            News.Phase.GETTING -> "Getting the latest ${News.sourceName}" + (if (News.totalBytes > 0) ", ${(100 * News.gotBytes / News.totalBytes).coerceIn(0, 100)} %" else "") + ". Hold to cancel."
            News.Phase.PLAYING, News.Phase.ENDING -> "Playing ${News.sourceName}. Hold either to stop."
            else -> "Hold for two seconds. The music dips, the latest bulletin plays, and you stay in step."
        }, style = whatStyle.copy(color = if (busy) Ink.accent else whatStyle.color))
    }
}
