package org.beachsync.proto.ui

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.beachsync.proto.CablePlan
import org.beachsync.proto.PlaceFate
import org.beachsync.proto.PlaceRow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Internet time as a globe with the cables its answers come through (user, 31 Dec 2026; the prototype is in backlog/mockups-2026-12-31/cables). Until it's touched, light runs out from you along the
 * cables with the music, one bar from you to the furthest clock. A finger turns it, two make it larger, a touch picks a clock or a cable. What's a guess is said to be one. CablePlan.kt is the rules.
 */

/** Which of the two pictures Internet time shows. */
internal object GlobePrefs {
    var map by mutableStateOf(false); private set
    private var loaded = false
    private fun p(ctx: Context) = ctx.getSharedPreferences("globe", Context.MODE_PRIVATE)
    fun load(ctx: Context) { if (!loaded) { loaded = true; map = p(ctx).getBoolean("map", false) } }
    fun show(ctx: Context, map: Boolean) { this.map = map; p(ctx).edit().putBoolean("map", map).apply() }
}

/** The cables and the facts, read once, off the main thread. */
private object CableData {
    class All(val world: CablePlan.World, val facts: List<CablePlan.Fact>, /** x, y and z in turn. */ val land: FloatArray)
    private var all: All? = null
    @Synchronized fun get(ctx: Context): All = all ?: run {
        fun text(n: String) = ctx.assets.open("cables/$n").use { it.readBytes().decodeToString() }
        val raw = LandDots.get(ctx); val land = FloatArray(raw.size / 2 * 3); for (i in 0 until raw.size / 2) CablePlan.point(raw[2 * i] / 100.0, raw[2 * i + 1] / 100.0).copyInto(land, 3 * i)
        All(CablePlan.read(text("route-graph.txt"), text("cables-lines.txt"), text("cables-named.tsv")), CablePlan.facts(text("facts.tsv")), land)
    }.also { all = it }
}

/** The ways worked out for one place of the phone and one set of clocks. [legs]: each stretch once, with how many clocks it serves. */
private class Ways(val data: CableData.All, val to: Map<String, CablePlan.Route?>, val legs: List<Pair<CablePlan.Leg, Int>>, val furthest: Double)

/** The ball as it's seen: turned so that [lat], [lon] is in the middle, [r] px large. */
private class Ball(lat: Double, lon: Double, val mid: Offset, val r: Float) {
    private val la = lat * PI / 180; private val lo = lon * PI / 180
    private val ex = -sin(lo).toFloat(); private val ey = cos(lo).toFloat()
    private val nx = (-sin(la) * cos(lo)).toFloat(); private val ny = (-sin(la) * sin(lo)).toFloat(); private val nz = cos(la).toFloat()
    private val fx = (cos(la) * cos(lo)).toFloat(); private val fy = (cos(la) * sin(lo)).toFloat(); private val fz = sin(la).toFloat()
    fun x(v: FloatArray, i: Int) = mid.x + r * (v[i] * ex + v[i + 1] * ey)
    fun y(v: FloatArray, i: Int) = mid.y - r * (v[i] * nx + v[i + 1] * ny + v[i + 2] * nz)
    /** Above 0: on this side. */
    fun z(v: FloatArray, i: Int) = v[i] * fx + v[i + 1] * fy + v[i + 2] * fz
    fun at(lat: Double, lon: Double): Offset? = CablePlan.point(lat, lon).let { if (z(it, 0) > 0.02f) Offset(x(it, 0), y(it, 0)) else null }
    fun add(p: Path, v: FloatArray) { var pen = false; var i = 0; while (i < v.size) { if (z(v, i) <= 0) pen = false else { if (pen) p.lineTo(x(v, i), y(v, i)) else p.moveTo(x(v, i), y(v, i)); pen = true }; i += 3 } }
}

private enum class Show(val word: String) { CLOCKS("Clocks"), CABLES("Cables"), FACTS("Did you know") }
private val SEA = Color(0xFF5CE1FF); private val LAND = Color(0xFFB68CFF)
private const val SLOWER = 20
private val CONTINENTS = listOf(Triple("North America", 50.0, -103.0), Triple("South America", -14.0, -60.0), Triple("Europe", 56.0, 28.0), Triple("Asia", 48.0, 92.0), Triple("Africa", 4.0, 20.0), Triple("Australia", -25.0, 134.0))
/** Something that can be picked where a finger came down. */
private class Pickable(val words: String, val go: () -> Unit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CableGlobe(state: BenchState, p: PlacesNow, all: () -> Unit) {
    val ctx = LocalContext.current; val calm = calm(); val t = frames(state, calm); val rows = p.rows; val here = p.here; val accent = Ink.accent
    // The ways are worked out again only when the phone has gone some 50 km, or other clocks are asked.
    val spot = here?.let { Math.round(it.first * 2) / 2.0 to Math.round(it.second * 2) / 2.0 }; val asked = rows.map { it.place.key }.sorted().joinToString("|")
    val ways by produceState<Ways?>(null, spot, asked) {
        if (spot != null) value = withContext(Dispatchers.Default) {
            val d = CableData.get(ctx); val r = CablePlan.routes(d.world, spot, rows.map { it.place.lat to it.place.lon }); val n = HashMap<Long, Pair<CablePlan.Leg, Int>>()
            for (x in r) x?.legs?.forEach { n[it.id] = it to (n[it.id]?.second ?: 0) + 1 }
            Ways(d, rows.indices.associate { rows[it].place.key to r[it] }, n.values.toList(), r.maxOfOrNull { it?.km ?: 0.0 } ?: 0.0)
        }
    }
    var show by remember { mutableStateOf(Show.CLOCKS) }; var clock by remember { mutableStateOf<String?>(null) }; var cable by remember { mutableStateOf<CablePlan.Cable?>(null) }; var fact by remember { mutableIntStateOf(0) }
    var choose by remember { mutableStateOf<List<Pickable>>(emptyList()) }; var touched by remember { mutableLongStateOf(0L) }; var since by remember { mutableLongStateOf(0L) }
    // At first, you well on the near side, and turned towards most of the clocks.
    val home = remember(spot, asked) {
        if (spot == null) 30.0 to 0.0 else { var x = 0.0; var y = 0.0; for (r in rows) { val a = (r.place.lon - spot.second) * PI / 180; x += cos(a); y += sin(a) }; spot.first.coerceIn(-40.0, 40.0) to spot.second + (atan2(y, x) * 180 / PI).coerceIn(-55.0, 55.0) }
    }
    var lat by remember { mutableDoubleStateOf(home.first) }; var lon by remember { mutableDoubleStateOf(home.second) }; var zoom by remember { mutableFloatStateOf(1f) }; var turnTo by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    LaunchedEffect(home) { if (touched == 0L) { lat = home.first; lon = home.second } }
    LaunchedEffect(turnTo) {
        val to = turnTo ?: return@LaunchedEffect; val la = lat; val lo = lon; val by = ((to.second - lo + 540) % 360 + 360) % 360 - 180; val goal = to.first.coerceIn(-60.0, 60.0)
        if (!calm) { val from = withFrameNanos { it }; while (true) { val f = ((withFrameNanos { it } - from) / 6e8).coerceAtMost(1.0); val e = f * f * (3 - 2 * f); lat = la + (goal - la) * e; lon = lo + by * e; if (f >= 1) break } }
        lat = goal; lon = lo + by; turnTo = null
    }
    fun touch() { touched = System.nanoTime() }
    fun none() { clock = null; cable = null; choose = emptyList() }
    fun rest() { none(); show = Show.CLOCKS; zoom = 1f; turnTo = home }
    // Left alone for a minute and a half, it's as it was at first, and moves again.
    LaunchedEffect(touched) { if (touched != 0L) { delay(90_000); rest(); touched = 0L } }
    fun pick(r: PlaceRow) {
        none(); show = Show.CLOCKS; clock = r.place.key; since = org.beachsync.proto.Session.nowBoot(); val v = ways?.to?.get(r.place.key)?.legs
        if (v.isNullOrEmpty()) turnTo = r.place.lat to r.place.lon else { val l = v[v.size / 2].line; val i = l.size / 6 * 3; turnTo = asin(l[i + 2].toDouble().coerceIn(-1.0, 1.0)) * 180 / PI to atan2(l[i + 1], l[i]) * 180 / PI }
    }
    fun pick(c: CablePlan.Cable) { none(); show = Show.CABLES; cable = c }
    fun tell(i: Int) { val f = ways?.data?.facts ?: return; if (f.isEmpty()) return; none(); show = Show.FACTS; zoom = 1f; fact = Math.floorMod(i, f.size); turnTo = f[fact].lat to f[fact].lon }

    val bars = barClock(state); val music = bars() != null; val moves by animateFloatAsState(if (touched == 0L && !calm) 1f else 0f, tween(400), label = "moves")
    val row = rows.firstOrNull { it.place.key == clock }; val text = rememberTextMeasurer(); val small = LocalSmall.current
    val facts = ways?.data?.facts.orEmpty(); val told = if (show == Show.FACTS) facts.getOrNull(fact) else null
    val route = clock?.let { ways?.to?.get(it) }

    Jumbo("Internet time", p.title, p.line, all, "open all places", foot = {
        val beside = LocalBeside.current; val fine = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 13.sp, lineHeight = 17.sp, shadow = LIFT)
        @Composable fun Name(s: String) = BasicText(s, style = Tokens.Text.bodyStrong.style(accent).copy(fontSize = 17.sp, shadow = LIFT), maxLines = 1, overflow = TextOverflow.Ellipsis)
        when {
            choose.isNotEmpty() -> { BasicText("Which one?", style = Tokens.Text.bodyStrong.style().copy(shadow = LIFT)); for (c in choose) WordButton(c.words, accent, true) { touch(); c.go() } }
            row != null -> {
                Name("${row.place.city}, ${row.place.operator}"); FootText(CablePlan.clock(route, if (row.fate == PlaceFate.SILENT) -1 else row.rttNs), Ink.text, if (beside) 4 else 5)
                if (!beside && !calm && route != null && row.rttNs > 0) BasicText(CablePlan.LIGHT, style = fine)
            }
            cable != null -> { Name(cable!!.name); FootText(CablePlan.cable(cable!!), Ink.text, 6) }
            told != null -> {
                Name(told.place); FootText(told.text, Ink.text, 6); if (!beside) BasicText("Source: ${told.source}. The ring is where.", style = fine)
                Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) { WordButton("Back", Ink.text, true) { touch(); tell(fact - 1) }; WordButton("Next", accent, true) { touch(); tell(fact + 1) } }
            }
            else -> {
                if (!beside) FootText("Your phone asks clocks around the world for the time. The longer the cable, the longer an answer takes.", Ink.text, 3)
                // What each line is: nothing in the picture goes without a name.
                @Composable fun Key(what: String, mark: DrawScope.() -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { Canvas(Modifier.size(22.dp, 12.dp)) { mark() }; BasicText(what, style = fine, maxLines = 1) }
                if (!beside) FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    fun DrawScope.bar(c: Color, kind: Char, w: Float) = drawLine(c, Offset(1f, center.y), Offset(size.width, center.y), w.dp.toPx(), if (kind == 'l') StrokeCap.Round else StrokeCap.Butt, dash(kind, w.dp.toPx()))
                    Key("sea cable on the way") { bar(SEA, 'm', 2.4f) }; Key("over land, guessed") { bar(LAND, 'l', 2.4f) }
                    if (show == Show.CABLES) Key("every other sea cable") { bar(SEA.copy(alpha = 0.5f), 'm', 1f) } else { Key("clock") { drawCircle(Color.White, 3.dp.toPx()) }; Key("no answer") { cross(center, 3.5.dp.toPx(), Ink.textSecondary) } }
                }
                BasicText(if (show == Show.CABLES) "Touch a cable to see what it is." else if (calm || touched != 0L) "Drag sideways to turn, pinch to zoom, touch a clock." else if (music) "Moves with the music, not real traffic. Touch it to explore." else "Moves by itself, not real traffic. Touch it to explore.", style = fine)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            for (s in Show.entries) WordButton(s.word, if (s == show) accent else Ink.text, ways != null) { touch(); if (s == Show.FACTS) tell(fact) else { none(); show = s } }
            WordButton("Map", Ink.text, true) { GlobePrefs.show(ctx, true) }
        }
        if (!beside) BasicText("Routes are our guess. Cables © TeleGeography, by way of FAO, CC BY-SA 4.0, changed. Also Wikidata, Natural Earth", style = fine.copy(color = Ink.muted, fontSize = 11.sp, lineHeight = 14.sp))
    }) { c ->
        val w = ways; if (here == null) { JumboNobody(c); return@Jumbo }
        fun DrawScope.ball() = Ball(lat, lon, with(c) { middle() }, with(c) { round(10.dp) } * zoom)
        fun DrawScope.clear(draw: DrawScope.() -> Unit) = clipRect(0f, c.top.toPx(), size.width, size.height - c.bottom.toPx(), block = draw)
        val slop = LocalViewConfiguration.current.touchSlop; val clear by rememberUpdatedState(c)   // no key on it: the words below change height while a finger moves
        val tap by rememberUpdatedState { at: Offset, b: Ball, reach: Float ->
            touch()
            val near = if (show == Show.FACTS) emptyList() else rows.mapNotNull { r -> b.at(r.place.lat, r.place.lon)?.let { r to (it - at).getDistance() } }.filter { it.second < reach }.sortedBy { it.second }
            val wires = ArrayList<Pair<CablePlan.Cable, Float>>()
            if (w != null) for (x in w.data.world.cables) { var d = Float.MAX_VALUE; for (v in x.lines) { var i = 3; while (i < v.size) { if (b.z(v, i - 3) > 0 && b.z(v, i) > 0) d = minOf(d, away(at, Offset(b.x(v, i - 3), b.y(v, i - 3)), Offset(b.x(v, i), b.y(v, i)))); i += 3 } }; if (d < reach) wires.add(x to d) }
            wires.sortBy { it.second }
            val clocks = near.map { (r, _) -> Pickable("${r.place.city}, ${r.place.operator}") { pick(r) } }; val cables = wires.map { (x, _) -> Pickable("${x.name}, a cable") { pick(x) } }
            val list = if (show == Show.CABLES) cables.ifEmpty { clocks } else clocks.ifEmpty { cables }
            when {
                list.isEmpty() -> none()
                list.size == 1 -> list[0].go()
                // A crowd: closer first.
                list.size > 3 && zoom < 2.5f && near.isNotEmpty() && show == Show.CLOCKS -> { none(); zoom = (zoom * 2).coerceAtMost(5f); turnTo = near[0].first.place.let { it.lat to it.lon } }
                else -> { none(); choose = list.take(3) }
            }
        }
        val quiet = show == Show.FACTS
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.then(if (small) Modifier else Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false); var far = Offset.Zero; var turns = false; var two = false; var lost = false
                fun size() = (minOf(clear.wide.toPx() / 2, clear.roomHigh.toPx() / 2) - 10.dp.toPx()).coerceAtLeast(20f)
                do {
                    val ev = awaitPointerEvent(); val n = ev.changes.count { it.pressed }; val pan = ev.calculatePan(); val deg = 180 / PI / (size() * zoom)
                    if (n >= 2) { two = true; turnTo = null; touch(); zoom = (zoom * ev.calculateZoom()).coerceIn(1f, 5f); lon -= pan.x * deg; lat = (lat + pan.y * deg).coerceIn(-75.0, 75.0); ev.changes.forEach { it.consume() } }
                    else if (n == 1 && !two) {
                        if (ev.changes.any { it.isConsumed }) lost = true
                        far += pan; if (!turns && !lost && far.getDistance() > slop) { if (abs(far.x) > abs(far.y) || zoom > 1.2f) turns = true else lost = true }   // up and down is Home's, unless it has been made larger
                        if (turns) { turnTo = null; choose = emptyList(); touch(); lon -= pan.x * deg; if (zoom > 1.2f) lat = (lat + pan.y * deg).coerceIn(-75.0, 75.0); ev.changes.forEach { it.consume() } }
                    }
                } while (ev.changes.any { it.pressed })
                if (!turns && !two && !lost && far.getDistance() <= slop && down.position.y > clear.top.toPx() && down.position.y < this.size.height - clear.bottom.toPx())
                    tap(down.position, Ball(lat, lon, Offset(this.size.width / 2f, clear.top.toPx() + clear.roomHigh.toPx() / 2), size() * zoom), 24.dp.toPx())
            }
        }).semantics { contentDescription = "A globe with the cables between you and the clocks your phone asks. ${rows.size} clocks. All of them are listed under Internet time, above." }) {
            val b = ball(); clear {
                drawCircle(Color(0xFF0B1118), b.r, b.mid); drawCircle(Color(0xFF3A4654), b.r, b.mid, style = Stroke(1.dp.toPx()))
                w?.data?.land?.let { v ->
                    val q = FloatArray(v.size / 3 * 2); var k = 0; var i = 0; while (i < v.size) { if (b.z(v, i) > 0) { q[k++] = b.x(v, i); q[k++] = b.y(v, i) }; i += 3 }
                    drawIntoCanvas { it.nativeCanvas.drawPoints(q, 0, k, android.graphics.Paint().apply { isAntiAlias = true; strokeCap = android.graphics.Paint.Cap.ROUND; strokeWidth = 1.7.dp.toPx() * sqrt(zoom); color = Color(0xFF5E6E7A).copy(alpha = 0.75f).toArgb() }) }
                }
            }
        }
        // Every mapped cable, faint; it swells a little with each beat.
        if (w != null) Canvas(Modifier.fillMaxSize().graphicsLayer {
            val beat = bars()?.let { (it * 4) % 1.0 } ?: (t.longValue / 1e9 % 1.0); alpha = (if (show == Show.CABLES) 0.72f else 0.30f) + if (moves > 0f) 0.13f * moves * (0.5f + 0.5f * cos(2 * PI * beat).toFloat()) else 0f
            compositingStrategy = CompositingStrategy.Offscreen
        }) { val b = ball(); clear { val path = Path(); for (v in w.data.world.net) b.add(path, v); drawPath(path, SEA, style = Stroke((if (show == Show.CABLES) 1.3f else 0.7f).dp.toPx())) } }
        if (w != null) Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            val b = ball(); clear {
                fun way(leg: CablePlan.Leg, wide: Float, tint: Color) { val path = Path(); b.add(path, leg.line); val px = wide.dp.toPx(); drawPath(path, tint, style = Stroke(px, cap = if (leg.kind == 'l') StrokeCap.Round else StrokeCap.Butt, pathEffect = dash(leg.kind, px))) }
                if (!quiet) { val dim = if (show == Show.CABLES) 0.25f else if (clock != null) 0.3f else 0.85f; for ((leg, n) in w.legs) way(leg, 0.9f + 0.24f * sqrt(n.toFloat()), (if (leg.kind == 'l') LAND else SEA).copy(alpha = dim * (0.6f + 0.08f * n).coerceAtMost(1f))) }
                route?.legs?.forEach { way(it, 3f, accent) }
                cable?.let { x -> val path = Path(); for (v in x.lines) b.add(path, v); drawPath(path, accent, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round)) }
                fun say(s: String, at: Offset, tint: Color, sp: Float) { val m = text.measure(s, Tokens.Text.small.style(tint).copy(fontSize = sp.sp, shadow = LIFT), maxLines = 1); drawText(m, topLeft = Offset((at.x - m.size.width / 2).coerceIn(4f, (size.width - m.size.width - 4f).coerceAtLeast(4f)), at.y - m.size.height / 2)) }
                val dots = ArrayList<Offset>()
                if (!quiet) for (r in rows) { val o = b.at(r.place.lat, r.place.lon) ?: continue; dots.add(o); val on = r.place.key == clock; if (r.fate == PlaceFate.SILENT) cross(o, 3.5.dp.toPx(), Ink.textSecondary) else drawCircle(if (on) accent else Color.White, (if (on) 5f else 3f).dp.toPx(), o) }
                b.at(here.first, here.second)?.let { for (k in -1..1) { dots.add(it + Offset(k * 34.dp.toPx(), 0f)); dots.add(it + Offset(k * 34.dp.toPx(), 19.dp.toPx())) } }
                for ((name, la, lo) in CONTINENTS) { val o = b.at(la, lo) ?: continue; if (hypot(o.x - b.mid.x, o.y - b.mid.y) < b.r * 0.85f && dots.none { abs(it.x - o.x) < 46.dp.toPx() && abs(it.y - o.y) < 11.dp.toPx() }) say(name, o, Ink.muted, 12f) }
                b.at(here.first, here.second)?.let { o -> drawCircle(GROUND, 9.dp.toPx(), o); drawCircle(accent, 9.dp.toPx(), o, style = Stroke(2.dp.toPx())); drawCircle(Color.White, 5.dp.toPx(), o); say("you", o + Offset(0f, 19.dp.toPx()), Color.White, 14f) }
                row?.let { r -> b.at(r.place.lat, r.place.lon)?.let { say(r.place.city, it - Offset(0f, 16.dp.toPx()), accent, 14.5f) } }
                told?.let { f -> b.at(f.lat, f.lon)?.let { drawCircle(accent, 13.dp.toPx(), it, style = Stroke(2.dp.toPx())) } }
            }
        }
        // What moves: the light, and nothing else.
        if (w != null && !calm && !small) Canvas(Modifier.fillMaxSize()) {
            val now = t.longValue; val b = ball(); clear {
                if (moves > 0f && show == Show.CLOCKS && w.furthest > 0) {
                    val f = (bars()?.let { it - kotlin.math.floor(it) } ?: (now / 4e9 % 1.0)) * w.furthest; val path = Path()
                    for ((leg, _) in w.legs) CablePlan.part(leg, f - 1100, f)?.let { b.add(path, it) }
                    drawPath(path, Color.White.copy(alpha = 0.8f * moves), style = Stroke(2.3.dp.toPx(), cap = StrokeCap.Round))
                    for (r in rows) { val d = abs((w.to[r.place.key]?.km ?: continue) - f); if (d < 1400) b.at(r.place.lat, r.place.lon)?.let { drawCircle(Color.White.copy(alpha = 0.5f * moves * (1 - d / 1400).toFloat()), 6.5.dp.toPx(), it) } }
                }
                if (route != null && row != null && row.rttNs > 0) CablePlan.thereAndBack((now - since).coerceAtLeast(0) / 1e9, row.rttNs, SLOWER)?.let { g ->
                    val f = g * route.km; val path = Path(); for (leg in route.legs) CablePlan.part(leg, f - 500, f)?.let { b.add(path, it) }; drawPath(path, Color.White, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
                }
            }
        }
    }
}

/** Mapped is solid, a guess at sea is dashed, over land it's dotted. */
private fun dash(kind: Char, px: Float): PathEffect? = when (kind) { 'e' -> PathEffect.dashPathEffect(floatArrayOf(4 * px, 2.2f * px)); 'l' -> PathEffect.dashPathEffect(floatArrayOf(0.1f, 2.4f * px)); else -> null }
private fun DrawScope.cross(o: Offset, k: Float, tint: Color) { drawLine(tint, o - Offset(k, k), o + Offset(k, k), 1.6.dp.toPx()); drawLine(tint, o + Offset(k, -k), o + Offset(-k, k), 1.6.dp.toPx()) }
/** From [p] to the nearest place on the line from [a] to [b]. */
private fun away(p: Offset, a: Offset, b: Offset): Float { val d = b - a; val l = d.getDistanceSquared(); val f = if (l == 0f) 0f else (((p.x - a.x) * d.x + (p.y - a.y) * d.y) / l).coerceIn(0f, 1f); return (p - a - d * f).getDistance() }
