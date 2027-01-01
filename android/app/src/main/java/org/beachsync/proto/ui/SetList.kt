package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.beachsync.proto.NameTag
import org.beachsync.proto.Edition
import org.beachsync.proto.FlowTime
import org.beachsync.proto.LibraryItem
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.PearsEngine
import org.beachsync.proto.Session
import org.beachsync.proto.editionAt
import org.beachsync.proto.upcomingEdition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * Hand-off 63: the SET LIST button on Now playing and the Set list screen. Running order comes from the edition at the ear, with start
 * times worked out from flowtime (the same for everyone); All sets is every set in any edition the station has published. Track lists and
 * the per-block source log don't exist yet, so the sheet leaves out Tracks and Where it came from (h58 adds the log).
 * Reads only what the library already publishes; never touches the audio thread.
 */

/** One set's place in the running order: when it's first heard, in UTC ns. */
internal class Slot(val item: LibraryItem, val startNs: Long)

/** Today's played sets (oldest first), the set at the ear, and the rest of one loop after it. Null when nothing is published. */
internal class Order(val earlier: List<Slot>, val now: Slot?, val next: List<Slot>, val edition: Edition, val againNs: Long)

private const val S = 1_000_000_000L

internal fun runningOrder(editions: List<Edition>, dMs: Long, utcNow: Long): Order? {
    val d = dMs * 1_000_000L
    val t = utcNow - d   // the stream time heard now
    val ed = editionAt(editions, t) ?: return null
    val n = ed.items.size
    if (n == 0 || ed.totalSeconds <= 0) return null
    val started = t >= ed.startNs
    val secs = if (started) Math.floorDiv(t - ed.startNs, S) else 0L
    var left = Math.floorMod(secs + ed.fromS, ed.totalSeconds)
    var i = 0
    while (left >= ed.items[i].seconds) { left -= ed.items[i].seconds; i++ }
    val nowStart = ed.startNs + (secs - left) * S + d
    val next = ArrayList<Slot>()
    var at = nowStart
    for (k in 0 until n) {
        val item = ed.items[(i + k) % n]
        next.add(Slot(item, at)); at += item.seconds * S
    }
    // Earlier today: back from Now, no further than the edition's start or local midnight.
    val earlier = ArrayList<Slot>()
    if (started) {
        val day = Calendar.getInstance().apply { timeInMillis = utcNow / 1_000_000L; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis * 1_000_000L
        val floor = maxOf(ed.startNs + d, day)
        var start = nowStart
        var k = 1
        while (k <= 200) {
            val item = ed.items[Math.floorMod(i - k, n)]
            start -= item.seconds * S
            if (start < floor) break
            earlier.add(0, Slot(item, start)); k++
        }
    }
    return Order(earlier, if (started) next.first() else null, if (started) next.drop(1) else next, ed, nowStart + ed.totalSeconds * S)
}

/** When set [id] next starts at the ear (the one playing now counts), in UTC ns; null if it isn't in today's order. */
internal fun nextStartNs(lib: LibraryStore, id: String, utcNow: Long): Long? =
    runningOrder(lib.editions, lib.dMs, utcNow)?.let { o -> (listOfNotNull(o.now) + o.next).firstOrNull { it.item.id == id }?.startNs }

private val HM = SimpleDateFormat("HH:mm", Locale.UK)
internal fun hmOf(utcNs: Long) = HM.format(Date(utcNs / 1_000_000L))
internal fun lengthText(s: Long) = if (s >= 3600) "${s / 3600} h ${"%02d".format(s % 3600 / 60)} m" else if (s >= 60) "${s / 60} min" else "$s s"
internal fun gb(b: Long) = if (b >= 1_000_000_000) "%.1f GB".format(b / 1e9) else "${b / 1_000_000} MB"

private fun setColour(item: LibraryItem): Color =
    runCatching { Color(android.graphics.Color.parseColor(item.color.trim().let { if (it.startsWith("#")) it else "#$it" })) }.getOrNull() ?: Ink.track

/** The artist, from the artist registry when the station has one. The flag is drawn separately (hand-off 71). */
private fun artistLine(lib: LibraryStore, item: LibraryItem): String = item.artist.ifEmpty { lib.artistOf(item.id)?.first ?: "" }

/** The 36 dp flag column of a Set list row: one 23x17 flag, or a duo as two 16x12 flags. Empty when no country is set, so names line up. */
@Composable
private fun FlagColumn(lib: LibraryStore, item: LibraryItem) {
    val codes = lib.artistOf(item.id)?.second.orEmpty()
    Box(Modifier.width(36.dp), Alignment.Center) {
        when {
            codes.size == 1 -> FlagRect(codes[0], 23.dp, 17.dp)
            codes.size >= 2 -> Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { FlagRect(codes[0], 16.dp, 12.dp); FlagRect(codes[1], 16.dp, 12.dp) }
        }
    }
}

internal enum class Have { HERE, ARRIVING, NOT_YET }

internal fun have(lib: LibraryStore, item: LibraryItem): Have = when {
    lib.file(item.id).exists() -> Have.HERE
    lib.partPct in 0..99 && lib.partTitle == item.title -> Have.ARRIVING
    else -> Have.NOT_YET
}

/** Whether set [id]'s visual is on this phone (hand-off 73 §3: shown to everyone). Looked at again every 5 s, so a visual that arrives shows up. */
@Composable
internal fun rememberHasVisual(lib: LibraryStore, id: String): Boolean {
    val here by produceState(false, lib, id) {
        while (true) { value = withContext(Dispatchers.IO) { lib.hasVisual(id) }; delay(5000) }
    }
    return here
}

/** Whether set [id] has a Visuals 2.0 render (<id>.ft.nodes, htdemucs_ft stems). Disk read off the UI thread; looked at again every 5 s, so one that arrives shows up. */
@Composable
internal fun rememberHasV2(lib: LibraryStore, id: String): Boolean {
    val here by produceState(false, lib, id) {
        while (true) { value = withContext(Dispatchers.IO) { lib.visFile(id, "ft.nodes").length() > 0 }; delay(5000) }
    }
    return here
}

/** Small "2.0" marker beside the VISUALS chip: this set has the Visuals 2.0 render. */
@Composable
private fun V2Chip() {
    BasicText(
        "2.0",
        Modifier.clip(RoundedCornerShape(4.dp)).border(1.dp, Ink.accent, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        Tokens.Text.cardLabel.style(Ink.accent).copy(fontSize = 10.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
    )
}

/** Marks a set whose visual is Ready (hand-off 73 §3): accent text on a 16 % accent fill. Arriving n % and At the station need visual progress the engine doesn't expose yet. */
@Composable
private fun VisualChip(onClick: (() -> Unit)? = null) {
    BasicText(
        "VISUALS",
        Modifier.clip(RoundedCornerShape(4.dp)).background(Ink.accent.copy(alpha = 0.16f))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 5.dp, vertical = 1.dp),
        Tokens.Text.cardLabel.style(Ink.accent).copy(fontSize = 10.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
        maxLines = 1,
    )
}

/** The 44 px button that replaces the Library bar at the foot of the Now playing box. */
@Composable
internal fun SetListButton(lib: LibraryStore?, open: () -> Unit) {
    val have = lib?.haveSets ?: 0
    val total = lib?.totalSets ?: 0
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val shape = RoundedCornerShape(10.dp)
    val count = when { total == 0 -> lib?.status ?: "Not downloaded yet"; else -> "$have of $total" }
    Row(
        Modifier.fillMaxWidth().height(44.dp).background(if (pressed) Ink.track else Ink.bg, shape).border(Tokens.Stroke.card.dp, Ink.grid, shape)
            .clickable(press, null, role = Role.Button, onClick = open).padding(horizontal = 12.dp)
            .semantics { contentDescription = if (total > 0) "Set list: $have of $total sets on this phone. Open the set list" else "Set list. Open the set list" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(Modifier.size(14.dp)) {
            val w = 1.6.dp.toPx()
            for (r in 0..2) {
                val y = size.height * (0.2f + r * 0.3f)
                drawCircle(Ink.accent, w * 0.8f, Offset(w, y))
                drawLine(Ink.accent, Offset(w * 3.2f, y), Offset(size.width, y), w, StrokeCap.Round)
            }
        }
        BasicText("SET LIST", style = Tokens.Text.cardLabel.style(Ink.text).copy(fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = 0.12.sp * 12))
        Box(Modifier.weight(1f).height(3.dp).background(Ink.track, CircleShape)) {
            if (total > 0) Box(Modifier.fillMaxWidth((have.toFloat() / total).coerceIn(0f, 1f)).fillMaxHeight().background(Ink.accent, CircleShape))
        }
        BasicText(count, style = Tokens.Text.valueSmall.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText("›", style = Tokens.Text.bodyStrong.style(Ink.textSecondary))
    }
}

@Composable
fun SetListScreen(state: BenchState, back: () -> Unit, openKept: () -> Unit, whereFrom: (String) -> Unit, passOn: (String) -> Unit, openVisual: () -> Unit = {}) {
    Named(NameTag.SET_LIST)
    rememberTick(1000L).value
    val lib = state.library
    val utcNow = FlowTime.fit()?.utcAt(Session.nowBoot()) ?: (System.currentTimeMillis() * 1_000_000L)
    val all = lib?.editions?.flatMap { it.items }?.distinctBy { it.id }.orEmpty()
    val order = lib?.let { runningOrder(it.editions, it.dMs, utcNow) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var earlierOpen by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var bpm by remember { mutableStateOf(emptyMap<String, Int>()) }
    LaunchedEffect(all.map { it.id }) {
        if (lib == null) return@LaunchedEffect
        withContext(Dispatchers.IO) { for (it in all) if (lib.file(it.id).exists()) loadSetBpm(lib, it) }
        bpm = all.mapNotNull { i -> setBpm(i.id)?.let { i.id to it } }.toMap()
    }
    Box(Modifier.fillMaxSize()) {
        Screen {
            ScreenHeader("Now playing", back)
            BasicText("SET LIST", Modifier.padding(top = 6.dp), Tokens.Text.cardLabel.style())
            BasicText(PearsEngine.STATION_NAME, style = Tokens.Text.screenTitle.style().copy(fontSize = 28.sp))
            // Hand-off 71: the day's first five artist flags, in play order, each country once (BL-023).
            val dayFlags = order?.let { o -> (o.earlier.map { it.item } + listOfNotNull(o.now?.item) + o.next.map { it.item }) }.orEmpty()
                .mapNotNull { lib?.artistOf(it.id)?.second?.firstOrNull() }.distinct().take(5)
            if (dayFlags.isNotEmpty()) FlagRow(dayFlags, 23.dp, 17.dp, gap = 5.dp, max = 5)
            if (lib == null || all.isEmpty()) {
                BasicText(lib?.status ?: "No set list yet: the station hasn't sent one.", style = Tokens.Text.body.style(Ink.textSecondary))
                return@Screen
            }
            val here = all.filter { lib.file(it.id).exists() }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                BasicText("${here.size} of ${all.size} sets on this phone", Modifier.weight(1f), Tokens.Text.body.style())
                BasicText(gb(here.sumOf { lib.file(it.id).length() }), style = Tokens.Text.valueSmall.style(Ink.textSecondary))
            }
            Box(Modifier.fillMaxWidth().height(4.dp).background(Ink.track, CircleShape)) {
                Box(Modifier.fillMaxWidth(here.size.toFloat() / all.size).fillMaxHeight().background(Ink.accent, CircleShape))
            }
            BasicText(
                if (here.size == all.size) "Every set is on this phone. It plays with no network at all." else "Each set arrives before it plays. The rest are fetched as the order reaches them.",
                style = Tokens.Text.small.style(Ink.textSecondary),
            )
            Choice(listOf("Running order", "All ${all.size} sets"), tab, { tab = it })
            if (tab == 0) {
                if (order == null) BasicText("Nothing is on air yet.", style = Tokens.Text.body.style(Ink.textSecondary))
                else {
                    if (order.earlier.isNotEmpty()) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { earlierOpen = !earlierOpen }
                                .drawBehindDashed().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicText(if (earlierOpen) "⌃" else "⌄", Modifier.width(24.dp), Tokens.Text.body.style(Ink.textSecondary))
                            BasicText("Earlier today · ${order.earlier.size} played since ${hmOf(order.earlier.first().startNs)}", style = Tokens.Text.body.style(Ink.textSecondary))
                        }
                        if (earlierOpen) for (slot in order.earlier) SetRow(lib, slot.item, hmOf(slot.startNs), bpm[slot.item.id], null, null, dim = true) { sheet = slot.item.id }
                    }
                    order.now?.let { now ->
                        SetRow(lib, now.item, hmOf(now.startNs), bpm[now.item.id], "NOW · ENDS ${hmOf(now.startNs + now.item.seconds * S)}", null) { sheet = now.item.id }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        BasicText(if (order.now != null) "UP NEXT" else "STARTS", Modifier.weight(1f), Tokens.Text.cardLabel.style())
                        BasicText("same times for everyone", style = Tokens.Text.small.style(Ink.textSecondary))
                    }
                    var prev = order.now?.startNs ?: utcNow
                    for (slot in order.next) {
                        SetRow(lib, slot.item, hmOf(slot.startNs), bpm[slot.item.id], null, hmOf(prev)) { sheet = slot.item.id }
                        prev = slot.startNs
                    }
                    val ed = order.edition
                    val loop = ed.totalSeconds
                    val upcoming = upcomingEdition(lib.editions, lib.dMs, utcNow)
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.grid))
                    BasicText(
                        (if (ed.number > 0) "Edition ${ed.number} · " else "") + "loops every ${lengthText(loop)} · starts again at ${hmOf(order.againNs)}" +
                            (upcoming?.let { " · a new order takes over at ${hmOf(it.startNs + lib.dMs * 1_000_000L)}" } ?: ""),
                        style = Tokens.Text.small.style(Ink.textSecondary),
                    )
                }
            } else {
                val today = order?.edition?.items?.map { it.id }?.toSet().orEmpty()
                val notYet = all.size - here.size
                Choice(listOf("All", "On this phone · ${here.size}", "Not yet · $notYet"), filter, { filter = it })
                val shown = all.filter { when (filter) { 1 -> lib.file(it.id).exists(); 2 -> !lib.file(it.id).exists(); else -> true } }.sortedBy { it.title.lowercase() }
                Card(NameTag.IN_SET_LIST_EMPTY) {
                    for (item in shown) SetRow(lib, item, null, null, null, null, compact = true, outOfOrder = item.id !in today) { sheet = item.id }
                    if (shown.isEmpty()) BasicText("Nothing here.", style = Tokens.Text.body.style(Ink.textSecondary))
                }
                if (notYet > 0) BasicText("Sets not in today's order are fetched when an edition puts them in.", style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
        sheet?.let { id -> all.firstOrNull { it.id == id } }?.let { item ->
            val slot = order?.let { o -> (listOfNotNull(o.now) + o.next).firstOrNull { it.item.id == item.id } }
            SetSheet(lib!!, item, slot?.startNs?.let(::hmOf), bpm[item.id], { sheet = null }, { sheet = null; openKept() }, { sheet = null; whereFrom(item.id) }, { sheet = null; openVisual() }) { sheet = null; passOn(item.id) }
        }
    }
}

/** A dashed 1 px outline, for Earlier today. */
private fun Modifier.drawBehindDashed(): Modifier = this.then(Modifier.drawBehind {
    val w = 1.dp.toPx()
    drawRoundRect(Ink.grid, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), androidx.compose.ui.geometry.CornerRadius(Tokens.Radius.card.dp.toPx()),
        style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
})

/**
 * One set: start time, set-colour bar, photo, name, flag and artist, length and BPM, and its status on this phone.
 * [nowLabel] marks the set at the ear; [byTime] is when a missing set should have arrived by (the start of the set before it).
 */
@Composable
private fun SetRow(lib: LibraryStore, item: LibraryItem, time: String?, bpm: Int?, nowLabel: String?, byTime: String?, dim: Boolean = false, compact: Boolean = false, outOfOrder: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    val now = nowLabel != null
    val box = when {
        compact -> Modifier
        now -> Modifier.background(Ink.accent.copy(alpha = 0.07f), shape).border(1.5.dp, Ink.accent, shape)
        else -> Modifier.nameTag(NameTag.IN_SET_LIST_ONE_SET).background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape)
    }
    val status = have(lib, item)
    val visual = rememberHasVisual(lib, item.id)
    val v2 = rememberHasV2(lib, item.id)
    val detail = lengthText(item.seconds) + (bpm?.let { " · $it BPM" } ?: "")
    Row(
        Modifier.fillMaxWidth().then(box).clickable(role = Role.Button, onClick = onClick).padding(horizontal = if (compact) 0.dp else 12.dp, vertical = if (compact) 8.dp else 12.dp)
            .semantics { contentDescription = listOfNotNull(time?.let { "Plays $it" }, nowLabel, item.title, item.artist.ifEmpty { null }, detail, when (status) { Have.HERE -> "on this phone"; Have.ARRIVING -> "arriving, ${lib.partPct}%"; Have.NOT_YET -> "not on this phone yet" }, if (v2) "Visuals 2.0" else if (visual) "visuals available" else null).joinToString(", ") },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fade = if (dim) Ink.textSecondary else Ink.text
        if (time != null) {
            BasicText(time, Modifier.width(52.dp), Tokens.Text.valueSmall.style(fade).copy(fontSize = 14.sp))
            Box(Modifier.padding(end = 10.dp).width(4.dp).height(40.dp).background(setColour(item), RoundedCornerShape(2.dp)))
        }
        ArtistThumb(lib, item, 44.dp, open = onClick)
        Spacer(Modifier.width(8.dp))
        Box(if (dim) Modifier.alpha(0.55f) else Modifier) { FlagColumn(lib, item) }   // hand-off 71: only a played row dims its flag
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            if (now) BasicText(nowLabel!!, style = Tokens.Text.cardLabel.style(Ink.accent).copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
            BasicText(org.beachsync.proto.setName(item.title, item.artist), style = Tokens.Text.bodyStrong.style(fade), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val artist = artistLine(lib, item)
            if (compact) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BasicText(listOf(artist, lengthText(item.seconds)).filter { it.isNotEmpty() }.joinToString(" · ") + if (outOfOrder) " · not in today's order" else "",
                    Modifier.weight(1f, fill = false), Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (visual) { VisualChip(); if (v2) V2Chip() }
            }
            else {
                // Hand-off 71: the artist line carries the country, `Artist · Country`.
                val country = lib.artistOf(item.id)?.second.orEmpty().take(2).joinToString(" and ") { countryName(it) }
                val sub = listOf(artist, country).filter { it.isNotEmpty() }.joinToString(" · ")
                if (sub.isNotEmpty()) BasicText(sub, style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(detail, Modifier.weight(1f, fill = false), Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (visual) { VisualChip(); if (v2) V2Chip() }
                }
            }
        }
        if (!dim) StatusMark(status, lib.partPct, if (compact) null else byTime)
    }
}

/** On this phone: a check in the station colour. Arriving: a ring filling with the percentage. Not yet: a dashed ring, with when it's due by. */
@Composable
internal fun StatusMark(status: Have, pct: Int, byTime: String?) {
    Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (status) {
            Have.ARRIVING -> BasicText("$pct%", style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 12.sp))
            Have.NOT_YET -> byTime?.let { BasicText("by $it", style = Tokens.Text.small.style(Ink.textSecondary)) }
            Have.HERE -> {}
        }
        Canvas(Modifier.size(22.dp)) {
            val w = 1.8.dp.toPx()
            val r = size.minDimension / 2 - w
            val c = Offset(size.width / 2, size.height / 2)
            when (status) {
                Have.HERE -> {
                    drawCircle(Ink.accent, r, c, style = Stroke(w))
                    val p = androidx.compose.ui.graphics.Path().apply { moveTo(c.x - r * 0.45f, c.y); lineTo(c.x - r * 0.1f, c.y + r * 0.35f); lineTo(c.x + r * 0.5f, c.y - r * 0.35f) }
                    drawPath(p, Ink.accent, style = Stroke(w, cap = StrokeCap.Round))
                }
                Have.ARRIVING -> {
                    drawCircle(Ink.track, r, c, style = Stroke(w))
                    drawArc(Ink.accent, -90f, 360f * pct / 100f, false, Offset(c.x - r, c.y - r), Size(r * 2, r * 2), style = Stroke(w * 1.4f, cap = StrokeCap.Round))
                }
                Have.NOT_YET -> drawCircle(Ink.muted, r, c, style = Stroke(w * 0.8f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx()))))
            }
        }
    }
}

/** Tap a set: what it is, when it plays and whether it's here. Nothing in it jumps the radio ahead. */
@Composable
private fun SetSheet(lib: LibraryStore, item: LibraryItem, playsAt: String?, bpm: Int?, close: () -> Unit, openKept: () -> Unit, whereFrom: () -> Unit, openVisual: () -> Unit, passOn: () -> Unit) {
    Named(NameTag.SHEET_SET)
    Sheet(close) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ArtistThumb(lib, item, 88.dp) {}
                Spacer(Modifier.width(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BasicText(item.title, style = Tokens.Text.screenTitle.style(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    artistLine(lib, item).takeIf { it.isNotEmpty() }?.let { BasicText(it, style = Tokens.Text.body.style(Ink.textSecondary)) }
                    BasicText(listOfNotNull(playsAt?.let { "plays $it" }, lengthText(item.seconds), bpm?.let { "$it BPM" }).joinToString(" · "), style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 12.sp))
                }
            }
            val here = lib.file(item.id)
            val status = have(lib, item)
            BasicText(
                when (status) {
                    Have.HERE -> "✓ On this phone · ${gb(here.length())} · checked"
                    Have.ARRIVING -> "Arriving · ${lib.partPct}%"
                    Have.NOT_YET -> "Not on this phone yet · fetched before it plays"
                },
                style = Tokens.Text.small.style(if (status == Have.HERE) Ink.accent else Ink.textSecondary),
            )
            if (rememberHasVisual(lib, item.id)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText("Visuals", style = Tokens.Text.cardLabel.style())
                VisualChip(openVisual)
                if (rememberHasV2(lib, item.id)) V2Chip()
                BasicText("Ready on this phone", style = Tokens.Text.small.style(Ink.textSecondary))
            }
            NavRow("Keep", "Kept already: every set stays on this phone in the beta", openKept)
            if (status != Have.NOT_YET) NavRow("Where it came from", "Which listener sent each block", whereFrom)
            if (status == Have.HERE) NavRow("Pass it on", "Show a code for the person next to you", passOn)
        }
    }
}

/**
 * On air today (hand-off 71): the running order's countries, one flag each in order of first appearance (BL-023), the playing one outlined
 * in the station colour.
 * Shown when three or more different countries are set. Tap opens the Set list. Reads the library and the playing set only.
 */
@Composable
internal fun OnAirToday(lib: LibraryStore?, playing: LibraryItem?, open: () -> Unit, tag: NameTag? = null) {
    lib ?: return
    val ed = editionAt(lib.editions, org.beachsync.proto.FlowTime.fit()?.utcAt(org.beachsync.proto.Session.nowBoot()) ?: (System.currentTimeMillis() * 1_000_000L)) ?: return
    val order = ed.items.mapNotNull { it to (lib.artistOf(it.id)?.second?.firstOrNull() ?: return@mapNotNull null) }
    val countries = order.map { it.second }.distinct()
    val onAir = order.firstOrNull { it.first.id == playing?.id }?.second
    val n = countries.size
    if (n < 3) return
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.fillMaxWidth().nameTag(tag).background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = open).padding(12.dp)
            .semantics(mergeDescendants = true) { contentDescription = "On air today: artists from $n countries. Open the set list" },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BasicText("ON AIR TODAY", style = Tokens.Text.cardLabel.style().copy(fontSize = 10.sp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (code in countries.take(9)) {
                val on = code == onAir
                Box(Modifier.then(if (on) Modifier.border(1.5.dp, Ink.accent, RoundedCornerShape(5.dp)).padding(2.dp) else Modifier.padding(3.5.dp))) { FlagRect(code, 27.dp, 20.dp) }
            }
        }
        BasicText("Artists from $n countries · ${ed.items.size} sets, one running order, everyone at the same second", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}
