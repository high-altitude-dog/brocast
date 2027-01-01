package org.beachsync.proto.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas as Paper
import android.graphics.Paint
import android.graphics.Shader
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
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
import org.beachsync.proto.Moon
import org.beachsync.proto.MoonPlan
import org.beachsync.proto.SkyPlan
import kotlin.math.abs
import kotlin.math.hypot

/*
 * The moon as it stands in the sky here and now, and a ball to look around on (user, 31 Dec 2026: "show the details of the moon, and allow the user to navigate them"). Its tilt, its light and the
 * few degrees it rocks are the real ones. While it's in view it turns by itself, from how it stands now, until the screen is touched (user, 1 Jan 2027). A finger turns it, two make it larger, a touch says what a place is. The rules are in MoonPlan.kt, the photographs are made by tools/moon.py.
 */

/** A photograph ready to be stretched over its net. */
private class Skin(val picture: Bitmap, whole: Boolean) {
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
    val corners = if (whole) Array(MoonPlan.PATCHES) { MoonPlan.inPicture(it, true, picture.width, picture.height) } else arrayOf(MoonPlan.inPicture(0, false, picture.width, picture.height))
}

/** Read once, off the main thread, and kept while the app is: the whole moon is 18 MB in memory. The sharp ones, 16 MB each, are only held while they're looked at. */
private object MoonData {
    private var all: Skin? = null; private var named: List<MoonPlan.Place>? = null
    private fun picture(ctx: Context, n: String) = ctx.assets.open("moon/$n.webp").use { BitmapFactory.decodeStream(it) }
    @Synchronized fun whole(ctx: Context): Skin = all ?: Skin(picture(ctx, "all"), true).also { all = it }
    @Synchronized fun places(ctx: Context): List<MoonPlan.Place> = named ?: MoonPlan.read(ctx.assets.open("moon/places.tsv").use { it.readBytes().decodeToString() }).also { named = it }
    fun sharp(ctx: Context, p: Int) = Skin(picture(ctx, "$p"), false)
}

private const val ROUND_S = 30.0   // once round in this many seconds
private const val SHARP = 1.5f   // larger than this, the sharp photographs are worth it

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JumboMoon(state: BenchState) {
    val (n, _) = rememberDay(state); if (n == null) { Jumbo("Moon", "One moment", "", null, "") { }; return }
    val ctx = LocalContext.current.applicationContext; val calm = calm(); val small = LocalSmall.current; val accent = Ink.accent
    val h = n.here; val clock = clockOf(h.zone); val d = h.day; val says = SkyPlan.moon(n, clock); val rise = d.moonRiseMs?.let(clock) ?: "not today"; val set = d.moonSetMs?.let(clock) ?: "not today"; val next = dateOf(h.zone)(d.nextPhaseMs)
    val after = "${d.nextPhase.words.lowercase()}, $next"; val sky = if (small) null else whose(n); val city = sky?.first.orEmpty()
    val face = remember(n) { Moon.facing(n.ms, h.lat, h.lon) }
    val whole by produceState<Skin?>(null) { value = withContext(Dispatchers.IO) { MoonData.whole(ctx) } }
    val places by produceState(emptyList<MoonPlan.Place>()) { if (!small) value = withContext(Dispatchers.IO) { MoonData.places(ctx) } }

    var lat by remember { mutableDoubleStateOf(face.lat) }; var lon by remember { mutableDoubleStateOf(face.lon) }; var zoom by remember { mutableFloatStateOf(1f) }
    var goal by remember { mutableStateOf<Triple<Double, Double, Float>?>(null) }; var touched by remember { mutableLongStateOf(0L) }
    var sights by remember { mutableStateOf<MoonPlan.Sights?>(null) }; var picked by remember { mutableStateOf<MoonPlan.Place?>(null) }
    val show = rememberShow(state, { goal = null; picked = null; sights = null; touched = 0L; zoom = 1f; lat = face.lat; lon = face.lon }) { s -> lon = MoonPlan.half(lon + 360.0 * s / ROUND_S) }
    LaunchedEffect(face) { if (touched == 0L && !show.on) { lat = face.lat; lon = face.lon } }
    LaunchedEffect(goal) {
        val to = goal ?: return@LaunchedEffect; val la = lat; val lo = lon; val zo = zoom; val by = MoonPlan.turn(lo, to.second)
        if (!calm) { val from = withFrameNanos { it }; while (true) { val f = ((withFrameNanos { it } - from) / 7e8).coerceAtMost(1.0); val e = f * f * (3 - 2 * f); lat = la + (to.first - la) * e; lon = MoonPlan.half(lo + by * e); zoom = (zo + (to.third - zo) * e).toFloat(); if (f >= 1) break } }
        lat = to.first; lon = MoonPlan.half(to.second); zoom = to.third; goal = null
    }
    fun touch() { touched = System.nanoTime() }
    fun rest() { picked = null; sights = null; goal = Triple(face.lat, face.lon, 1f) }
    // Left alone for a minute and a half, it's the moon in the sky again.
    LaunchedEffect(touched) { if (touched != 0L) { delay(90_000); rest(); touched = 0L } }
    fun pick(p: MoonPlan.Place) { touch(); picked = p; if (sights?.has(p.kind) != true) sights = MoonPlan.Sights.entries.first { it.has(p.kind) }; goal = Triple(p.lat.coerceIn(-80.0, 80.0), p.lon, maxOf(zoom, if (p.km > 900) 1.3f else if (p.km > 250) 2f else 2.8f)) }
    /** The next one with something to tell, from west to east. */
    fun step(by: Int) { val s = sights ?: return; val told = places.filter { s.has(it.kind) && it.fact.isNotEmpty() }.sortedBy { it.lon }; if (told.isNotEmpty()) pick(told[Math.floorMod(told.indexOfFirst { it === picked }.let { i -> if (i >= 0) i + by else told.indexOfFirst { it.lon > (picked?.lon ?: lon) } + minOf(by, 0) }, told.size)]) }

    // Looking for places, the night side is light enough to see what's there.
    val dark by animateFloatAsState(if (touched == 0L || (sights == null && picked == null)) 0.07f else 0.5f, if (calm) tween(0) else tween(700), label = "dark")
    val far by remember { derivedStateOf { MoonPlan.far(lat, lon) } }
    val sharp = remember { mutableStateMapOf<Int, Skin>() }; var reach by remember { mutableDoubleStateOf(90.0) }
    val wanted by remember { derivedStateOf { if (zoom < SHARP) emptyList() else MoonPlan.near(lat, lon, reach / zoom * 1.3) } }
    LaunchedEffect(wanted) {
        if (wanted.isEmpty()) delay(3000)
        sharp.keys.toList().filter { it !in wanted }.forEach { sharp.remove(it) }
        for (p in wanted) if (p !in sharp) sharp[p] = withContext(Dispatchers.IO) { MoonData.sharp(ctx, p) }
    }

    Box(Modifier.watching(show) { touch() }, propagateMinConstraints = true) { Jumbo("Moon", says.first, says.second, null, "", talk = talk("Moon", says, "Rises $rise", "Sets $set", "Next: $after", city), foot = {
        val beside = LocalBeside.current; val fine = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 13.sp, lineHeight = 17.sp, shadow = LIFT); val p = picked
        if (touched == 0L) {
            Figures("Rises $rise, sets $set. Next: $after", "Next: $after", rise to "rises", set to "sets", next to d.nextPhase.words.lowercase())
            if (sky != null && !tight()) { FootText(city, lines = 2); PickCity(sky.second) }
            if (!beside && !small) BasicText(if (show.on) "Turning to show every side, in the light of its phase now. Touch the screen to stop it." else "As it stands in the sky now. Drag sideways to turn it, pinch to zoom, touch a place.", style = fine)
        } else if (p != null) {
            BasicText(p.label, style = Tokens.Text.bodyStrong.style(accent).copy(fontSize = 17.sp, shadow = LIFT), maxLines = 1, overflow = TextOverflow.Ellipsis); FootText(MoonPlan.about(p), Ink.text, if (tight()) 3 else 6)
        } else if (!tight()) {
            FootText(if (sights == null) "Lit as it is now: ${says.first.lowercase()}." else if (far) "This is the far side. It's never seen from Earth." else "The side that faces the Earth. The night side is drawn lighter while you look around.", Ink.text, 3)
            if (!beside) BasicText("Drag to turn, pinch to zoom, touch a place to hear about it.", style = fine)
        }
        if (!small) FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            for (s in MoonPlan.Sights.entries) WordButton(s.word, if (s == sights && touched != 0L) accent else Ink.text, places.isNotEmpty()) { touch(); picked = null; sights = s; if (s == MoonPlan.Sights.LANDINGS) goal = Triple(8.0, 0.0, 1f) }
            if (p != null) WordButton("Next", Ink.text, true) { step(1) }
            if (touched != 0L) WordButton("Moon now", Ink.text, true) { rest(); touched = 0L }
        }
        if (touched != 0L && !beside) BasicText("Photographs and heights: NASA's Scientific Visualization Studio, LRO. Names: IAU, USGS", style = fine.copy(color = Ink.muted, fontSize = 11.sp, lineHeight = 14.sp), maxLines = 2)
    }) { c ->
        val text = rememberTextMeasurer(80); val net = remember { MoonPlan.Net() }; val plain = remember { Paint() }
        val slop = LocalViewConfiguration.current.touchSlop; val clear by rememberUpdatedState(c); val north by rememberUpdatedState(face.north); val all by rememberUpdatedState(places)
        fun ground(w: Float, top: Float, high: Float, edge: Float) = (minOf(w / 2, high / 2) - edge).coerceAtLeast(20f)
        Canvas(Modifier.fillMaxSize().then(if (small) Modifier else Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false); if (down.position.y < clear.top.toPx() || down.position.y > size.height - clear.bottom.toPx()) return@awaitEachGesture
                var gone = Offset.Zero; var turns = false; var two = false; var lost = false
                fun r() = ground(clear.wide.toPx(), 0f, clear.roomHigh.toPx(), 8.dp.toPx()) * zoom
                fun move(by: Offset) { val (a, o) = MoonPlan.dragged(lat, lon, north, by.x, by.y, r()); lat = a; lon = o }
                do {
                    val ev = awaitPointerEvent(); val many = ev.changes.count { it.pressed }; val pan = ev.calculatePan()
                    if (many >= 2) { two = true; goal = null; touch(); zoom = (zoom * ev.calculateZoom()).coerceIn(1f, MoonPlan.LARGEST); move(pan); ev.changes.forEach { it.consume() } }
                    else if (many == 1 && !two) {
                        if (ev.changes.any { it.isConsumed }) lost = true
                        gone += pan; if (!turns && !lost && gone.getDistance() > slop) { if (abs(gone.x) > abs(gone.y) || zoom > 1.2f) turns = true else lost = true }   // up and down is Home's, unless it has been made larger
                        if (turns) { goal = null; touch(); move(pan); ev.changes.forEach { it.consume() } }
                    }
                } while (ev.changes.any { it.pressed })
                if (turns || two) { if (sights == null) sights = MoonPlan.Sights.SEAS }
                else if (!lost && gone.getDistance() <= slop && down.uptimeMillis != show.stoppedBy) {
                    val v = MoonPlan.View(lat, lon, north, size.width / 2f, clear.top.toPx() + clear.roomHigh.toPx() / 2, r()); touch()
                    val p = MoonPlan.touched(all, v, down.position.x, down.position.y, 22.dp.toPx(), sights); if (p != null) pick(p) else { picked = null; if (sights == null) sights = MoonPlan.Sights.SEAS }
                }
            }
        }).semantics { contentDescription = "The moon as a ball. It can be turned and made larger, and its places have names." }) {
            val mid = with(c) { middle() }; val one = ground(c.wide.toPx(), 0f, c.roomHigh.toPx(), 8.dp.toPx()); val r = one * zoom; val glow = one * 2.1f
            // How far round the ball the corners of the room are, when it's its usual size.
            reach = MoonPlan.reach(one * zoom, hypot(size.width, c.roomHigh.toPx()) / 2) * zoom
            drawCircle(Brush.radialGradient(0f to Color(0xFFB9C7DA).copy(alpha = 0.05f + 0.20f * n.lit.toFloat()), 1f to Color.Transparent, center = mid, radius = glow), glow, mid)
            val v = MoonPlan.View(lat, lon, face.north, mid.x, mid.y, r)
            // The light stays where it is for whoever looks up now, and the ball turns under it: so it always shows the phase the moon has (user, 1 Jan 2027).
            val sun = MoonPlan.point(face.sunLat, face.sunLon + MoonPlan.turn(face.lon, lon))
            clipRect(0f, if (zoom > 1f) c.top.toPx() else 0f, size.width, if (zoom > 1f) size.height - c.bottom.toPx() else size.height) {
                drawCircle(Color(0xFF6E6C68), r - 1f, mid)
                drawIntoCanvas { k ->
                    val on = k.nativeCanvas
                    for (p in 0 until MoonPlan.PATCHES) {
                        val m = net.lay(p, v, sun, dark); if (m == 0) continue
                        val near = if (zoom < SHARP) null else sharp[p]; val skin = near ?: whole
                        if (skin != null) on.drawVertices(Paper.VertexMode.TRIANGLES, net.corners * 2, net.xy, 0, if (near != null) skin.corners[0] else skin.corners[p], 0, null, 0, net.index, 0, m, skin.paint)
                        on.drawVertices(Paper.VertexMode.TRIANGLES, net.corners * 2, net.xy, 0, null, 0, net.shade, 0, net.index, 0, m, plain)
                    }
                }
                drawCircle(Color.Black.copy(alpha = 0.55f), r, mid, style = Stroke(1.5.dp.toPx()))
                if (touched != 0L) names(c, v, places, sights, picked, accent) { s, tint, sp -> text.measure(s, Tokens.Text.small.style(tint).copy(fontSize = sp.sp, shadow = LIFT), maxLines = 1) }
            }
        }
    } }
}

/** The names of what's in view, the best known and largest first, as many as there's room for; the [picked] one always. */
private fun DrawScope.names(c: Clear, v: MoonPlan.View, all: List<MoonPlan.Place>, sights: MoonPlan.Sights?, picked: MoonPlan.Place?, accent: Color, words: (String, Color, Float) -> androidx.compose.ui.text.TextLayoutResult) {
    val taken = ArrayList<Rect>(); val top = c.top.toPx(); val foot = size.height - c.bottom.toPx(); val edge = 4.dp.toPx()
    fun say(p: MoonPlan.Place, on: Boolean): Boolean {
        val x = v.x(p.at); val y = v.y(p.at); if (v.z(p.at) < 0.22f || x < 0 || x > size.width || y < top || y > foot) return false
        val land = p.kind == MoonPlan.Kind.LANDING; val rim = MoonPlan.size(p, v.r); val m = words(p.label, if (on) accent else Color.White, if (on) 15f else 12.5f); val w = m.size.width.toFloat(); val t = m.size.height.toFloat()
        val under = if (p.kind == MoonPlan.Kind.SEA) -t / 2 else if (land) 6.dp.toPx() else minOf(rim, 40.dp.toPx()) + 2.dp.toPx()
        val box = Rect(Offset((x - w / 2).coerceIn(edge, (size.width - w - edge).coerceAtLeast(edge)), y + under), Size(w, t)); if (!on && (box.bottom > foot || taken.any { it.overlaps(box.inflate(3f)) })) return false
        taken.add(box)
        when {
            land -> { drawCircle(Color.Black.copy(alpha = 0.6f), 5.5.dp.toPx(), Offset(x, y)); drawCircle(accent, (if (on) 4.5f else 3.5f).dp.toPx(), Offset(x, y)) }
            on -> if (p.kind == MoonPlan.Kind.CRATER) drawCircle(accent, maxOf(rim, 7.dp.toPx()), Offset(x, y), style = Stroke(1.6.dp.toPx()))
            p.kind == MoonPlan.Kind.CRATER -> drawCircle(Color.White.copy(alpha = 0.35f), maxOf(rim, 3.dp.toPx()), Offset(x, y), style = Stroke(1.dp.toPx()))
        }
        drawText(m, topLeft = box.topLeft); return true
    }
    picked?.let { say(it, true) }; if (sights == null) return
    var left = 16
    for (p in all) { if (left == 0) break; if (p === picked || !sights.has(p.kind)) continue; if (p.kind != MoonPlan.Kind.LANDING && MoonPlan.size(p, v.r) < (if (p.kind == MoonPlan.Kind.SEA) 14 else if (p.fact.isNotEmpty()) 4 else 11).dp.toPx()) continue; if (say(p, false)) left-- }
}
