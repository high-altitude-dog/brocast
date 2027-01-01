package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.Listening

/**
 * Kept's tempo map with a screen of its own (user, 1 Jan 2027): every set that is on this phone, slowest first, as a bar over the tempos it plays at. Each bar has its name and its figures, and the
 * scale has its unit. As many as fit; Faster and Slower turn the page, because a swipe up or down goes to the next tile. A tap opens Kept.
 */
@Composable
internal fun JumboTempo(l: Listening, open: () -> Unit) {
    val lib = l.lib; val name = JumboPlan.TEMPO_NAME
    val kept = rememberKept(l)
    val infos = rememberKeptInfos(lib, kept)
    val sets = remember(kept, infos) { kept.filter { infos[it.id].let { i -> i?.bpmLow != null && i.bpmHigh != null && i.bpmMain != null } }.sortedBy { infos[it.id]!!.bpmMain } }
    if (lib == null || sets.isEmpty()) {
        val (say, why) = if (kept.isEmpty()) "No sets yet" to "a set shows here once it's on this phone" else if (kept.any { infos[it.id] == null }) "Counting" to "the tempo is being worked out from the music" else "No tempo yet" to "no set on this phone has a steady beat counted"
        Jumbo(name, say, why, open, "open Kept") { c -> JumboNobody(c) }; return
    }
    val (lo, hi) = JumboPlan.tempoRange(sets.minOf { infos[it.id]!!.bpmLow!! }, sets.maxOf { infos[it.id]!!.bpmHigh!! })
    var page by remember { mutableIntStateOf(0) }; var per by remember { mutableIntStateOf(sets.size) }; val pages = JumboPlan.pages(sets.size, per); val at = page.coerceIn(0, pages - 1)
    val slow = infos[sets.first().id]!!.bpmMain!!; val fast = infos[sets.last().id]!!.bpmMain!!; val without = kept.size - sets.size
    Jumbo(name, if (slow == fast) "$slow BPM" else "$slow to $fast BPM", "how fast the ${sets.size} ${if (sets.size == 1) "set" else "sets"} on this phone ${if (sets.size == 1) "is" else "are"}, slowest first" + if (without > 0) "; $without without a tempo yet" else "", open, "open Kept", foot = {
        FootText("Each bar runs over the tempos a set plays at most. The ring is its main tempo, and a thicker bar is a longer set.")
        if (pages > 1) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            WordButton("Slower", Ink.accent, at > 0) { page = at - 1 }
            BasicText("${at + 1} of $pages", style = figure(14f, Ink.textSecondary), maxLines = 1)
            WordButton("Faster", Ink.accent, at < pages - 1) { page = at + 1 }
        }
    }) { c ->
        val fs = LocalDensity.current.fontScale.coerceAtLeast(1f); val scale = (44 * fs).dp; val room = c.roomHigh.value - scale.value - 12f
        val fit = JumboPlan.rowsIn(room, 46f * fs); val row = (room / minOf(fit, sets.size)).coerceIn(46f * fs, 76f * fs).dp
        SideEffect { per = fit }
        val step = JumboPlan.tempoStep(lo, hi, c.roomWide.value / (38f * fs)); val ticks = (lo..hi step step).toList(); val longest = sets.maxOf { it.seconds }.coerceAtLeast(1)
        fun part(b: Int) = (b - lo).toFloat() / (hi - lo)
        Column(Modifier.padding(start = c.start, end = c.end, top = c.top + 6.dp).fillMaxWidth().clickable(role = Role.Button, onClickLabel = "open Kept", onClick = open)) {
            Column(Modifier.fillMaxWidth().drawBehind { for (t in ticks) drawLine(Color.White.copy(alpha = 0.09f), Offset(size.width * part(t), 0f), Offset(size.width * part(t), size.height), 1.dp.toPx()) }) {
                for (i in sets.drop(at * fit).take(fit)) key(i.id) {
                    val f = infos[i.id]!!; val a = f.bpmLow!!; val b = f.bpmHigh!!; val m = f.bpmMain!!; val on = i.id == l.playing?.first?.id
                    val artist = i.artist.ifEmpty { lib.artistOf(i.id)?.first.orEmpty() }; val title = setName(i.title, artist)
                    Column(Modifier.fillMaxWidth().height(row).clearAndSetSemantics {
                        contentDescription = listOfNotNull(if (on) "On now" else null, title, artist.ifEmpty { null }, "mostly $m beats a minute", if (a < b) "from $a to $b" else null).joinToString(", "); role = Role.Button; onClick("open Kept") { open(); true }
                    }, Arrangement.Center) {
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            BasicText((if (on) "On now: " else "") + listOf(title, artist).filter { it.isNotEmpty() }.joinToString(", "), Modifier.weight(1f), Tokens.Text.small.style(if (on) Ink.accent else Ink.text).copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicText(if (a < b) "$m ($a–$b)" else "$m", style = figure(13f, if (on) Ink.accent else Ink.textSecondary), maxLines = 1, softWrap = false)
                        }
                        Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                            val th = (4 + 8 * i.seconds.toFloat() / longest).dp.toPx(); val y = size.height / 2; val edge = th * 0.75f + 1.dp.toPx()
                            fun x(v: Int) = (size.width * part(v)).coerceIn(edge, size.width - edge)
                            drawLine(Ink.accent.copy(alpha = if (on) 1f else 0.7f), Offset(x(a), y), Offset(maxOf(x(b), x(a) + 0.5f), y), th, StrokeCap.Round)
                            drawCircle(GROUND, th * 0.75f, Offset(x(m), y)); drawCircle(Color.White, th * 0.75f, Offset(x(m), y), style = Stroke(1.5.dp.toPx()))
                        }
                    }
                }
            }
            Canvas(Modifier.fillMaxWidth().height((20 * fs).dp).clearAndSetSemantics {}) {
                drawLine(Color.White.copy(alpha = 0.3f), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx())
                for (t in ticks) monoText("$t", size.width * part(t), size.height - 4.dp.toPx(), 12f, Ink.textSecondary, when (t) { lo -> android.graphics.Paint.Align.LEFT; hi -> android.graphics.Paint.Align.RIGHT; else -> android.graphics.Paint.Align.CENTER })
            }
            BasicText("Tempo, in beats a minute (BPM)", Modifier.align(Alignment.CenterHorizontally), Tokens.Text.small.style(Ink.textSecondary), maxLines = 1)
        }
    }
}
