package org.beachsync.proto.ui.look

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

/* Where it came from and Pass it on, in the new look (hand-off 102 §4). The record of who sent each piece is the engine's (BlockSources); nothing on these pages is made up. */

private const val ACROSS = 26
private val NOT_HERE = Color(0xFF161A20)
private val BEFORE_MESH = Color(0xFF2B323B)
private val HMS: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

/** Listeners in their own colours, the station white, stand-in servers dotted. By country or by route the three largest have a colour each. */
private fun coloured(src: BlockSources, view: Int): List<SourceGroup> = sourceGroups(src, view).onEach { g -> if (g.station) g.colour = Ink.text else if (view == 0 && !g.blossom && g.id != "more") g.colour = nymColour(src.sources.firstOrNull { it.key == g.id }?.nym) }

private fun DrawScope.tile(g: SourceGroup?, at: Offset, s: Float, none: Color, alpha: Float = 1f) {
    if (g == null) drawRoundRect(none, at, Size(s, s), CornerRadius(1.5.dp.toPx()))
    else if (g.blossom) dots(Rect(at, Size(s, s)), BLOSSOM.copy(alpha = alpha), s / 3) else drawRoundRect(g.colour.copy(alpha = alpha), at, Size(s, s), CornerRadius(1.5.dp.toPx()))
}

@Composable
internal fun LookWhere(lib: LibraryStore?, setId: String, swarm: () -> Unit, another: () -> Unit, back: () -> Unit) {
    Named(NameTag.WHERE_V3)
    val item = lib?.editions?.flatMap { it.items }?.firstOrNull { it.id == setId }
    var src by remember(setId) { mutableStateOf<BlockSources?>(null) }; var loaded by remember(setId) { mutableStateOf(false) }
    LaunchedEffect(setId) { while (true) { src = withContext(Dispatchers.IO) { lib?.let { BlockSources.read(it.sourcesFile(setId)) } }; loaded = true; if (lib == null || lib.file(setId).exists()) break; delay(2000) } }
    var view by remember { mutableIntStateOf(0) }; var lit by remember(view) { mutableStateOf<String?>(null) }; var at by remember(setId) { mutableStateOf<Int?>(null) }; var all by remember(view) { mutableStateOf(false) }
    val s = src; val whole = lib?.file(setId)?.exists() == true
    LookPage("Where it came from", back) {
        if (item == null || lib == null || s == null) {
            LookText(when { item == null -> "This set isn't in the station's list any more."; !loaded -> "Reading…"; whole -> "${item.title} came straight from the station's server, before listeners passed music on, so there's no record of who sent it."; else -> "Nothing of ${item.title} has arrived yet." })
            Gap(12.dp); LookRow("Another set", onClick = another)
            return@LookPage
        }
        val seconds = maxOf(1, minOf(item.seconds.toInt(), s.blocks * s.blockSeconds)); val step = squareSeconds(seconds)
        val counts = s.counts(); val sent = s.blocks - counts[0]
        val gs = remember(s, view) { coloured(s, view) }
        val listeners = gs.filter { !it.station && !it.blossom }.sumOf { it.blocks }
        LookCount(if (sent == 0) "0 %" else "${percent(listeners.toLong(), sent.toLong())} %", "from listeners", top = 0.dp)
        LookText("${item.title}, ${LookPlan.megabytes(item.bytes)}." + (if (whole) "" else " Still arriving: ${percent(sent.toLong(), s.blocks.toLong())} % is here.") + " One square is ${stepSaid(step)} of music.")
        if (whole && counts[0] > 0) LookText("${percent(counts[0].toLong(), s.blocks.toLong())} % was on this phone already.")
        LookWords(listOf("Who", "Country", "How"), view) { view = it; at = null }
        // The map: which of the groups sent most of each square.
        val cells = remember(s, seconds, step) { squares(s.from, s.blockSeconds, seconds, step) }
        val groupOf = remember(gs) { IntArray(256).also { a -> gs.forEachIndexed { i, g -> g.idx.forEach { a[it] = i + 1 } } } }
        val rows = ceil(cells.size / ACROSS.toDouble()).toInt()
        val pick = { o: Offset, w: Float -> val c = w / ACROSS; val i = (o.y / c).toInt() * ACROSS + (o.x / c).toInt().coerceIn(0, ACROSS - 1); if (i in cells.indices) at = i }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Canvas(Modifier.fillMaxWidth().height(maxWidth / ACROSS * rows).semantics { contentDescription = "Map of the set. " + gs.joinToString { "${it.name}, ${percent(it.blocks.toLong(), sent.toLong())} per cent" } }
                .pointerInput(cells) { detectTapGestures { pick(it, size.width.toFloat()) } }
                .pointerInput(cells) { detectDragGesturesAfterLongPress(onDragStart = { pick(it, size.width.toFloat()) }) { c, _ -> pick(c.position, size.width.toFloat()) } }) {
                val c = size.width / ACROSS; val q = c * 0.86f
                cells.forEachIndexed { i, from ->
                    val g = groupOf[from].takeIf { it > 0 }?.let { gs[it - 1] }; val o = Offset(i % ACROSS * c, i / ACROSS * c)
                    tile(g, o, q, if (whole) BEFORE_MESH else NOT_HERE, if (lit == null || lit == g?.id) 1f else 0.2f)
                    if (i == at) drawRoundRect(Color.White, o - Offset(1.5.dp.toPx(), 1.5.dp.toPx()), Size(q + 3.dp.toPx(), q + 3.dp.toPx()), CornerRadius(2.5.dp.toPx()), Stroke(1.8.dp.toPx()))
                }
            }
        }
        val utc = FlowTime.fit()?.utcAt(Session.nowBoot()) ?: (System.currentTimeMillis() * 1_000_000L)
        val start = remember(setId, lib) { nextStartNs(lib, setId, utc) }
        OneSquare(s, at?.let { it * step }, seconds, step, whole, start)
        for (g in if (all || gs.size <= 7) gs else gs.take(6)) {
            LookRow(g.name, g.sub.replace(" · ", ", ").replaceFirstChar { it.uppercase() }, figure = "${percent(g.blocks.toLong(), sent.toLong())} %", dim = lit != null && lit != g.id, nameLines = 3,
                lead = { Canvas(Modifier.size(18.dp)) { tile(g, Offset.Zero, size.width, NOT_HERE) } }, end = g.flag?.let { f -> { FlagRect(f, 20.dp, 15.dp) } }) { lit = if (lit == g.id) null else g.id }
        }
        if (!all && gs.size > 7) LookRow("${gs.size - 6} more", dim = true) { all = true }
        Gap(12.dp)
        LookRow("Another set", "Every set on this phone has its record", onClick = another)
        LookRow("Swarm", "Who is connected now", onClick = swarm)
        Gap(14.dp)
        BasicText("Whoever sent it, every piece was checked against the station's signature before it was kept. A listener can pass music on, but can't change any of it.", style = whatStyle)
    }
}

/** The square that was tapped: who sent it, when it plays, how long it took. Before a tap, what a tap does; the height stays the same. */
@Composable
private fun OneSquare(s: BlockSources, sec: Int?, seconds: Int, step: Int, whole: Boolean, startNs: Long?) = Column(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(vertical = 6.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
    if (sec == null) { BasicText("Tap a square to see who sent it.", style = whatStyle); return@Column }
    val blocks = (sec / s.blockSeconds..((minOf(seconds, sec + step) - 1) / s.blockSeconds)).map { it.coerceAtMost(s.blocks - 1) }.distinct()
    val names = blocks.map { b -> s.sourceOf(b).let { o -> if (o == null) (if (s.from[b].toInt() and 255 == 255) "one of many listeners" else null) else if (o.station) "the station" else o.blossom ?: o.nym?.let(::nymCase) ?: "a listener" } }
    val who = names.filterNotNull().groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
    val ms = blocks.mapNotNull { s.msOf(it) }.sorted()
    BasicText(when { who.isEmpty() -> if (whole) "On this phone already" else "Not here yet"; who.size == 1 -> "From ${who[0]}"; who.size == 2 -> "From ${who[0]} and ${who[1]}"; else -> "From ${who[0]} and ${who.size - 1} others" }, style = nameStyle)
    val when_ = startNs?.let { "Plays at " + HMS.format(Instant.ofEpochMilli(it / 1_000_000L + sec * 1000L).atZone(ZoneId.systemDefault())) } ?: "%d:%02d:%02d into the set".format(sec / 3600, sec / 60 % 60, sec % 60)
    BasicText(when_ + (if (ms.isEmpty()) "" else if (ms[ms.size / 2] >= 1020) ". Took a second or more" else ". Took ${ms[ms.size / 2]} ms") + if (who.isEmpty()) "." else ". Checked.", style = whatStyle)
}

/** Settings › Where it came from, and "Another set": each set with how much of it came from listeners. */
@Composable
internal fun LookWherePick(lib: LibraryStore?, back: () -> Unit, open: (String) -> Unit) {
    Named(NameTag.WHERE_PICK_V3)
    val all = lib?.editions?.flatMap { it.items }?.distinctBy { it.id }.orEmpty()
    var part by remember { mutableStateOf<Map<String, Int>?>(null) }
    LaunchedEffect(all.size) {
        part = withContext(Dispatchers.IO) {
            all.mapNotNull { i -> lib?.let { BlockSources.read(it.sourcesFile(i.id)) }?.let { s -> val c = s.counts(); val sent = s.blocks - c[0]; if (sent == 0) null else i.id to percent(sourceGroups(s, 0).filter { !it.station && !it.blossom }.sumOf { it.blocks }.toLong(), sent.toLong()) } }.toMap()
        }
    }
    LookPage("Where it came from", back, lead = if (all.isEmpty()) "No sets on this phone yet. Once one arrives, who sent each piece of it shows here." else "Pick a set. The figure is how much of it came from other listeners.") {
        val p = part ?: return@LookPage
        for (i in all.sortedBy { it.id !in p }) LookRow(i.title, i.artist.ifEmpty { null }, figure = p[i.id]?.let { "$it %" }, word = if (i.id in p) null else "no record", wordTint = Ink.muted) { open(i.id) }
    }
}

// -- Pass it on --

/** A code on white, with the quiet border a camera needs. */
@Composable
internal fun Code(link: String, say: String, modifier: Modifier) {
    val m = remember(link) { runCatching { com.google.zxing.qrcode.QRCodeWriter().encode(link, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.MARGIN to 3)) }.getOrNull() }
    Canvas(modifier.semantics { contentDescription = say }) {
        drawRoundRect(Color.White, cornerRadius = CornerRadius(16.dp.toPx()))
        if (m != null) { val c = size.width / m.width; for (y in 0 until m.height) for (x in 0 until m.width) if (m.get(x, y)) drawRect(Color.Black, Offset(x * c, y * c), Size(c + 0.5f, c + 0.5f)) }
    }
}

/** While a set goes from phone to phone: how much of it, large; the bar, the speed and the time left. */
@Composable
private fun ColumnScope.Going(who: String, pct: Int, what: String, kbps: Int, leftS: Long?) {
    Gap(28.dp)
    LookText(who)
    BasicText("$pct %", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, large(L.count, 84f))
    Gap(10.dp); LookBar(pct / 100f, Ink.accent, 5.dp); Gap(12.dp)
    LookText(what)
    Gap(16.dp)
    LookRow("Speed", figure = if (kbps > 0) LookPlan.rate(kbps * 125.0) else null, word = if (kbps > 0) null else "waiting", wordTint = Ink.muted)
    if (leftS != null) LookRow("Left", figure = if (leftS < 90) "$leftS s" else "${(leftS + 30) / 60} min")
}

private const val CARRIES_ON = "If you walk apart it stops, and carries on from where it was."

@Composable
internal fun LookPassGive(lib: LibraryStore?, setId: String, stationKey: String, back: () -> Unit) {
    Named(NameTag.PASS_GIVE_V3)
    rememberTick(1000).value
    val item = lib?.editions?.flatMap { it.items }?.firstOrNull { it.id == setId }; val name = item?.title ?: "This set"; val me = PearsEngine.myKey
    val start = remember { HashMap<String, Long>() }
    PearsEngine.view?.listenerPeers?.forEach { start.putIfAbsent(it.key, it.txBytes) }
    // Who it's going to: the listener taking the most from this phone since the code went up.
    val taker = PearsEngine.view?.listenerPeers?.filter { it.fromYouKbps > 0 }?.maxByOrNull { it.txBytes - (start[it.key] ?: it.txBytes) }
    val ready = stationKey.isNotEmpty() && me != null
    LookPage("Pass it on", back, lead = if (!ready) null else "$name, for the person next to you. They scan this with Brocast.") {
        if (!ready) { LookText("$name can go to the person next to you once Brocast is connected to its station. Press Play, and the code shows here."); return@LookPage }
        if (taker != null && item != null) {
            val sent = taker.txBytes - (start[taker.key] ?: taker.txBytes)
            Going("$name, to ${peerName(taker.key)}", (100 * sent / item.bytes.coerceAtLeast(1)).toInt().coerceIn(0, 100), (if (taker.path == "lan") "Straight between you, on this Wi-Fi. " else "Straight between your phones. ") + CARRIES_ON, taker.fromYouKbps, (item.bytes - sent).coerceAtLeast(0) * 8 / 1000 / taker.fromYouKbps)
            return@LookPage
        }
        Code(PassLink(stationKey, setId, me).uri(), "Code for $name", Modifier.size(236.dp).align(androidx.compose.ui.Alignment.CenterHorizontally))
        Gap(16.dp)
        BasicText("Goes phone to phone", style = large(L.title, 24f)); Gap(4.dp)
        LookText("On the same Wi-Fi or hotspot it needs no internet. Theirs is checked against the station's signature too.")
        Gap(8.dp)
        if (item != null) LookRow("The set", listOf(item.artist, LookPlan.length(item.seconds)).filter { it.isNotEmpty() }.joinToString(", "), figure = LookPlan.megabytes(item.bytes))
        LookRow("Signed by", word = PearsEngine.view?.stations?.firstOrNull()?.nym?.let(::nymCase) ?: PearsEngine.STATION_NAME)
    }
}

@Composable
internal fun LookPassReceive(lib: LibraryStore?, link: PassLink, station: String, join: (String) -> Unit, back: () -> Unit) {
    Named(NameTag.PASS_TAKE_V3)
    BackHandler(onBack = back)
    rememberTick(1000).value
    var yes by remember(link) { mutableStateOf(false) }; var since by remember(link) { mutableLongStateOf(0L) }; var lastPct by remember(link) { mutableIntStateOf(-1) }; var moved by remember(link) { mutableLongStateOf(0L) }
    val item = lib?.editions?.flatMap { it.items }?.firstOrNull { it.id == link.setId }; val built = lib?.file(link.setId)?.exists() == true
    val sets = PearsEngine.status?.optJSONObject("library")?.optJSONArray("sets")
    val pct = (0 until (sets?.length() ?: 0)).map { sets!!.getJSONObject(it) }.firstOrNull { it.optString("id") == link.setId }?.optInt("pct") ?: 0
    val now = System.currentTimeMillis(); val who = peerName(link.via).let { if (it == "them") "the person next to you" else it }
    if (yes) {
        LaunchedEffect(link) { while (true) { if (PearsEngine.view != null) PearsEngine.want(link.setId, link.via); delay(5000) } }
        if (pct != lastPct) { lastPct = pct; moved = now }
    }
    val stuck = yes && !built && now - maxOf(moved, since) > 45_000; val name = item?.title ?: "A set"
    val going = yes && !built && !stuck
    LookPage(if (going) null else if (built) "It's yours" else if (stuck) "Can't reach their phone" else "Pass it on", back, foot = when {
        built -> ({ LookButton("Done", onClick = back) })
        stuck -> ({ LookButton("Try again") { since = System.currentTimeMillis(); moved = since; PearsEngine.want(link.setId, link.via) }; LookButton("Not now", Btn.TEXT, onClick = back) })
        !yes -> ({ LookButton("Get it") { if (link.station != station) join(link.station); yes = true; since = System.currentTimeMillis() }; LookButton("Not now", Btn.TEXT, onClick = back) })
        else -> null
    }) {
        val giver = PearsEngine.view?.peers?.firstOrNull { it.key == link.via }
        when {
            built -> LookText("$name is on this phone. It plays without internet, in step with the station when it's on air. Every piece was checked against the station's signature.")
            stuck -> LookText("You share no Wi-Fi, and there's no internet. Join the same Wi-Fi, or let one of you turn on a hotspot for the other. It carries on from where it stopped.")
            going -> Going("$name, from $who", pct, when { giver == null -> "Connecting to their phone."; giver.path == "lan" -> "Straight between you, on this Wi-Fi. Others nearby who hold it help too."; else -> "Straight between your phones. Others who hold it help too." }, giver?.toYouKbps ?: 0,
                item?.let { i -> giver?.toYouKbps?.takeIf { it > 0 }?.let { i.bytes * (100 - pct) / 100 * 8 / 1000 / it } })
            else -> {
                BasicText("$name, from $who", style = large(L.title, 28f)); Gap(8.dp)
                LookText(if (link.station == station) "It comes straight from their phone, and is checked against the station's signature." else "It belongs to another station. Getting it switches Brocast to that station.")
                Gap(8.dp)
                if (item != null) LookRow("The set", listOf(item.artist, LookPlan.length(item.seconds)).filter { it.isNotEmpty() }.joinToString(", "), figure = LookPlan.megabytes(item.bytes))
            }
        }
    }
}
