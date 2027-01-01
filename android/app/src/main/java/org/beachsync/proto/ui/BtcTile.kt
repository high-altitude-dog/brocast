package org.beachsync.proto.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.beachsync.proto.BtcMap
import org.beachsync.proto.BtcMark
import org.beachsync.proto.BtcPlace
import org.beachsync.proto.BtcPlan
import org.beachsync.proto.MapSquare
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log2

/*
 * The places near you that take bitcoin, on a map from edge to edge (user, 1 Jan 2027). Data: btcmap.org; map: OpenStreetMap, made dark here. Off until the user turns it on, since asking for a map
 * says roughly where you are. BtcPlan.kt is the rules, BtcMap.kt fetches.
 */

private val COIN = Color(0xFFF7931A); private val ATM = Color(0xFFB9C2CC)
/** Light paper to a dark one, with each colour still itself: turned round, and its hue turned back. */
private val DARK = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(0.49f, -1.22f, -0.12f, 0f, 218f, -0.36f, -0.37f, -0.12f, 0f, 220f, -0.36f, -1.22f, 0.73f, 0f, 224f, 0f, 0f, 0f, 1f, 0f)))

private fun browse(ctx: Context, url: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

/** What a place accepts, each with its sign: yes, no, or nobody has said. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Accepts(marks: List<BtcMark>, atm: Boolean) {
    if (marks.isEmpty()) FootText("Nobody has said how it’s paid", lines = 2)
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FootText(if (atm) "Here you can" else "Accepts"); for (m in marks) FootText("${m.sign} ${m.what}", when (m.yes) { true -> Ink.accent; false -> Ink.textSecondary; null -> Ink.warn }, 1)
    }
}

@Composable
internal fun JumboBtc(state: BenchState) {
    val ctx = LocalContext.current.applicationContext; val scope = rememberCoroutineScope(); remember { BtcMap.load(ctx); true }
    // Arrange's small picture shows no place.
    if (LocalSmall.current) { Jumbo(BtcPlan.NAME, "Near you", "places for bitcoin, on a map", null, "") { c -> Canvas(Modifier.fillMaxSize()) { val m = with(c) { middle() }; val r = with(c) { round() }; for ((x, y) in listOf(-0.5f to -0.4f, 0.3f to -0.7f, 0.6f to 0.2f, -0.2f to 0.5f)) drawCircle(COIN, 9.dp.toPx(), Offset(m.x + x * r, m.y + y * r)); drawCircle(Color.White, 7.dp.toPx(), m) } }; return }
    if (!BtcMap.on) {
        Jumbo(BtcPlan.NAME, "Bitcoin near you", "shops, cafés and ATMs, on a map", null, "", foot = { FootText(BtcPlan.ASK, lines = 5); WordButton("Show the map", Ink.accent, true) { BtcMap.turn(ctx, true) } }) { c ->
            Canvas(Modifier.fillMaxSize()) { val m = with(c) { middle() }; drawCircle(Brush.radialGradient(listOf(COIN.copy(alpha = 0.3f), Color.Transparent), m, with(c) { round() }), with(c) { round() }, m); drawCircle(COIN, 12.dp.toPx(), m) }
        }
        return
    }
    val n = rememberDay(state).first; if (n == null) { Jumbo(BtcPlan.NAME, "One moment", "", null, "") { }; return }
    val you = n.spot?.takeIf { n.here.exact }; val lat = you?.lat ?: n.here.lat; val lon = you?.lon ?: n.here.lon
    val density = LocalDensity.current.density; val seen by rememberUpdatedState(inView.current); val flight by rememberUpdatedState(inFlight.current)
    // Where the map's middle is, as parts of the world; null: on you, and it goes along.
    var at by remember { mutableStateOf<Pair<Double, Double>?>(null) }; var zoom by remember { mutableDoubleStateOf(BtcPlan.START) }; var touched by remember { mutableLongStateOf(0L) }
    var picked by remember { mutableStateOf<BtcPlace?>(null) }
    val home by rememberUpdatedState(BtcPlan.x(lon) to BtcPlan.y(lat)); val moved = at != null || zoom != BtcPlan.START
    fun back() { at = null; zoom = BtcPlan.START; picked = null }
    // Left alone for a minute and a half, it's on you again and Home has every swipe.
    LaunchedEffect(touched) { if (touched != 0L) { delay(90_000); back(); touched = 0L } }

    val mine = BtcPlan.cell(lat, lon); val looked = (at ?: home).let { (x, y) -> BtcPlan.cell(BtcPlan.lat(y), BtcPlan.lon(x)) }
    LaunchedEffect(mine, looked) { delay(250); for (cell in listOf(mine, looked).distinct()) while (true) { if (!seen() || flight()) delay(300) else if (BtcMap.places(ctx, cell)) break else delay(30_000) } }
    val all by remember { derivedStateOf { BtcMap.cells.values.flatten().distinctBy { it.id } } }
    val near = remember(all, mine, Math.round(lat * 2000), Math.round(lon * 2000)) { if (mine in BtcMap.cells) BtcPlan.nearest(all, lat, lon) else null }
    val says = BtcPlan.says(near, BtcMap.failed, you != null); val pick = picked; val km = pick?.let { p -> org.beachsync.proto.JumboPlan.km(lat, lon, p.lat, p.lon) }
    val today = remember(n.ms / 3_600_000) { java.time.Instant.ofEpochMilli(n.ms).atZone(n.here.zone).toLocalDate() }
    val detail = pick?.let { BtcMap.details[it.id] }; var silent by remember(pick?.id) { mutableStateOf(false) }
    LaunchedEffect(pick?.id) { if (pick != null) while (!BtcMap.detail(ctx, pick)) { silent = true; delay(30_000) } }
    fun choose(p: BtcPlace, go: Boolean) { picked = p; touched = System.nanoTime(); if (go) at = BtcPlan.x(p.lon) to BtcPlan.y(p.lat) }

    Jumbo(BtcPlan.NAME, pick?.name ?: says.first, if (pick != null) BtcPlan.about(pick, km!!) else says.second, if (pick != null) ({ browse(ctx, BtcPlan.site(pick.id)) }) else null, "open it on btcmap.org",
        talk = if (pick != null) talk(BtcPlan.NAME, pick.name to BtcPlan.about(pick, km!!), (detail?.let { BtcPlan.accepts(pick, it) }.orEmpty().joinToString(". ") { it.aloud }), BtcPlan.verified(pick, detail, today), detail?.let(BtcPlan::how) ?: "", BtcPlan.more(pick), detail?.let(BtcPlan::note) ?: "") else talk(BtcPlan.NAME, says, near.orEmpty().drop(1).take(2).joinToString(", ") { "${it.first.name}, ${BtcPlan.far(it.second)}" }), foot = {
            if (pick != null) {
                if (detail == null) FootText(if (silent) "Can’t reach BTC Map for what it accepts. It tries again by itself." else "Asking what it accepts", lines = 2) else Accepts(BtcPlan.accepts(pick, detail), pick.atm)
                FootText(BtcPlan.verified(pick, detail, today), if (BtcPlan.fresh(pick.checked, today)) Ink.accent else Ink.warn, 2)
                if (!tight()) {
                    detail?.let(BtcPlan::how)?.takeIf { it.isNotEmpty() }?.let { FootText(it, Ink.text, 2) }
                    BtcPlan.more(pick).takeIf { it.isNotEmpty() }?.let { FootText(it, lines = if (LocalBeside.current) 2 else 4) }
                    if (!LocalBeside.current) detail?.let(BtcPlan::note)?.takeIf { it.isNotEmpty() }?.let { FootText(it, lines = 3) }
                }
            } else if (!tight()) FootText(BtcPlan.legend(near, today), lines = 4)
            if (pick == null && you == null && !tight()) whose(n)?.let { FootText(it.first, lines = 3); PickCity(it.second) }
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                val next = near?.let { l -> l.getOrNull(l.indexOfFirst { it.first.id == pick?.id } + 1)?.first }
                if (next != null) WordButton(if (pick == null) "Nearest" else "Next", Ink.text, true) { choose(next, true) }
                if (pick != null) WordButton("Open", Ink.accent, true) { browse(ctx, BtcPlan.site(pick.id)) }
                if (moved || pick != null) WordButton("Back to me", Ink.accent, true) { back() }
                else WordButton("Turn off", Ink.textSecondary, true) { scope.launch { BtcMap.forget(ctx) } }
            }
            BasicText(BtcPlan.CREDIT, Modifier.clickable(role = Role.Button, onClickLabel = "open OpenStreetMap's credit") { browse(ctx, "https://www.openstreetmap.org/copyright") }.padding(vertical = 4.dp), Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 11.sp, lineHeight = 14.sp, shadow = LIFT), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }) { c ->
        val text = rememberTextMeasurer(); val note = figure(12.5f); val slop = LocalViewConfiguration.current.touchSlop; val clear by rememberUpdatedState(c); val places by rememberUpdatedState(all)
        // The squares in view, asked for once the map has been still for a moment.
        val wanted by remember { derivedStateOf { val k = clear; val (x, y) = at ?: home; val w = k.wide.value * density; val h = k.high.value * density; BtcPlan.squares(x, y, BtcPlan.world(zoom, density), BtcPlan.level(zoom, density), w / 2, (k.top + k.roomHigh / 2).value * density, w, h) } }
        LaunchedEffect(Unit) { snapshotFlow { wanted }.collectLatest { list ->
            delay(150)
            while (true) {
                while (!seen() || flight()) delay(300)
                var missing = false; coroutineScope { for (s in list) launch { if (!BtcMap.fetch(ctx, s)) missing = true } }
                if (!missing) break; delay(20_000)
            }
        } }
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            // No key: the words change their height while a finger moves, and a new key would cut the drag off.
            fun mid() = Offset(size.width / 2f, (clear.top + clear.roomHigh / 2).toPx())
            fun shift(pan: Offset) { val w = BtcPlan.world(zoom, density); val (x, y) = at ?: home; at = (x - pan.x / w).let { it - floor(it) } to (y - pan.y / w).coerceIn(0.02, 0.98) }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false); if (down.position.y < clear.top.toPx() || down.position.y > size.height - clear.bottom.toPx()) return@awaitEachGesture
                var far = Offset.Zero; var drags = false; var two = false; var lost = false; val free = at != null || zoom != BtcPlan.START
                do {
                    val ev = awaitPointerEvent(); val many = ev.changes.count { it.pressed }; val pan = ev.calculatePan()
                    if (many >= 2) {
                        two = true; touched = System.nanoTime(); val from = ev.calculateCentroid() - mid(); shift(pan - from); zoom = BtcPlan.zoom(zoom + log2(ev.calculateZoom().coerceIn(0.2f, 5f))); shift(from); ev.changes.forEach { it.consume() }
                    } else if (many == 1 && !two) {
                        if (ev.changes.any { it.isConsumed }) lost = true
                        far += pan; if (!drags && !lost && far.getDistance() > slop) { if (abs(far.x) > abs(far.y) || free) drags = true else lost = true }   // up and down is Home's, until the map has been moved
                        if (drags) { touched = System.nanoTime(); shift(pan); ev.changes.forEach { it.consume() } }
                    }
                } while (ev.changes.any { it.pressed })
                if (!drags && !two && !lost && far.getDistance() <= slop) {
                    val w = BtcPlan.world(zoom, density); val (x, y) = at ?: home; val o = down.position - mid()
                    val hit = places.map { it to hypot((BtcPlan.x(it.lon) - x) * w - o.x, (BtcPlan.y(it.lat) - y) * w - o.y) }.minByOrNull { it.second }?.takeIf { it.second < 26.dp.toPx() }?.first
                    if (hit != null) choose(hit, false) else picked = null
                }
            }
        }) {
            BtcMap.drawn   // drawn again with each picture that arrives
            val (x, y) = at ?: home; val w = BtcPlan.world(zoom, density); val m = Offset(size.width / 2, (c.top + c.roomHigh / 2).toPx())
            fun on(px: Double, py: Double): Offset { var dx = px - x; if (dx > 0.5) dx -= 1 else if (dx < -0.5) dx += 1; return Offset(m.x + (dx * w).toFloat(), m.y + ((py - y) * w).toFloat()) }
            for (s in wanted) {
                val count = 1 shl s.z; val a = on((s.x + 0.0) / count, (s.y + 0.0) / count); val side = (w / count).toFloat()
                val to = IntOffset(floor(a.x).toInt(), floor(a.y).toInt()); val large = IntSize((floor(a.x + side) - floor(a.x)).toInt(), (floor(a.y + side) - floor(a.y)).toInt())
                // Until it's here, its part of a coarser one.
                for (up in 0..4) {
                    if (s.z - up < 0) break; val p = BtcMap.picture(MapSquare(s.z - up, s.x shr up, s.y shr up)) ?: continue; val part = p.width shr up; val mask = (1 shl up) - 1
                    drawImage(p, IntOffset((s.x and mask) * part, (s.y and mask) * part), IntSize(part, part), to, large, colorFilter = DARK); break
                }
            }
            // The words stay readable over the map.
            val top = (c.top + 14.dp).toPx(); drawRect(Brush.verticalGradient(0f to GROUND.copy(alpha = 0.94f), 0.75f to GROUND.copy(alpha = 0.8f), 1f to Color.Transparent, startY = 0f, endY = top), size = Size(size.width, top))
            val low = size.height - (c.bottom + 14.dp).toPx(); drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.2f to GROUND.copy(alpha = 0.85f), 1f to GROUND, startY = low, endY = size.height), Offset(0f, low), Size(size.width, size.height - low))
            val r = (if (zoom < 12.5) 4.5f else if (zoom < 15) 6f else 8f).dp.toPx(); val notes = Notes(this, c.start.toPx(), size.width - c.end.toPx())
            fun inside(o: Offset) = o.x > -r && o.x < size.width + r && o.y > c.top.toPx() && o.y < size.height - c.bottom.toPx()
            val shown = all.map { it to on(BtcPlan.x(it.lon), BtcPlan.y(it.lat)) }.filter { inside(it.second) }.sortedBy { !it.first.atm }
            for ((p, o) in shown) { drawCircle(GROUND, r + 1.5.dp.toPx(), o); drawCircle((if (p.atm) ATM else COIN).copy(alpha = if (BtcPlan.fresh(p.checked, today)) 1f else 0.5f), r, o); notes.keep(Rect(o, r)) }
            pick?.let { p -> val o = on(BtcPlan.x(p.lon), BtcPlan.y(p.lat)); if (inside(o)) { drawCircle(GROUND, r + 6.dp.toPx(), o); drawCircle(if (p.atm) ATM else COIN, r + 2.dp.toPx(), o); drawCircle(Color.White, r + 5.dp.toPx(), o, style = Stroke(2.dp.toPx())) } }
            if (you != null) on(BtcPlan.x(lon), BtcPlan.y(lat)).let { o -> if (inside(o)) { drawCircle(Color.White.copy(alpha = 0.22f), 18.dp.toPx(), o); drawCircle(GROUND, 8.dp.toPx(), o); drawCircle(Color.White, 6.dp.toPx(), o); notes.keep(Rect(o, 9.dp.toPx())); text.measure("you", note).let { t -> notes.put(t, o.x, o.y + 10.dp.toPx(), o.y - t.size.height - 10.dp.toPx()) } } }
            // Names once there's room for them, and only the first few dozen.
            if (zoom >= 14.5) for ((p, o) in shown.asReversed().take(40)) text.measure(p.name, note, TextOverflow.Ellipsis, maxLines = 1, constraints = androidx.compose.ui.unit.Constraints(maxWidth = 150.dp.roundToPx())).let { t -> notes.put(t, o.x, o.y + r + 2.dp.toPx(), o.y - r - t.size.height - 2.dp.toPx()) }
        }
    }
}
