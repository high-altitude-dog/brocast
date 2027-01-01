package org.beachsync.proto.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.SkyHere
import org.beachsync.proto.SkyPlan
import org.beachsync.proto.Sun
import org.beachsync.proto.SunPlan
import kotlin.math.abs
import kotlin.math.sin

/*
 * The sun over the sea, with today's sky in the colours the sun's height gives it (user, 31 Dec 2026: the one before was boring). While it's in view the day runs by, round and round from now, until the screen is touched (user,
 * 1 Jan 2027); then it stands still there. A finger takes the sun through the day, and the sky, the stars and the water go with it. SunPlan.kt is the rules. Only the stars and the light on the water move by themselves, slowly.
 */
private val DISC = Color(0xFFFFE9B0); private val LOW_DISC = Color(0xFFFF9A45)
private const val DAY_S = 20f   // a day runs by in this many seconds

/** Where the picture's parts are, the same for what stands still and what moves. */
private class Scene(d: DrawScope, c: Clear, val h: SkyHere, most: Float, least: Float) {
    val r = with(d) { 24.dp.toPx() }; private val roof = with(d) { c.top.toPx() } + r + with(d) { 14.dp.toPx() }
    val y0 = with(d) { c.top.toPx() + c.roomHigh.toPx() * 0.70f }; val floor = d.size.height - with(d) { c.bottom.toPx() }; private val wide = d.size.width
    // Above the horizon every degree counts the same, and the highest day reaches the top; below it as much as there's room for.
    private val up = (y0 - roof) / maxOf(most, 20f); private val down = (floor - y0).coerceAtLeast(20f) * 0.8f / maxOf(-least, 12f)
    fun x(ms: Long) = wide * ((ms - h.fromMs).toDouble() / (h.toMs - h.fromMs)).toFloat()
    fun y(deg: Float) = y0 - deg * if (deg > 0) up else down
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JumboSun(state: BenchState) {
    val (n, _) = rememberDay(state); if (n == null) { Jumbo("Sun", "One moment", "", null, "") { }; return }
    val h = n.here; val clock = clockOf(h.zone); val usual = SkyPlan.sun(n, clock, dateOf(h.zone)); val long = SkyPlan.daylight(h.day.sun); val top = "${Math.round(h.highest)}°"; val small = LocalSmall.current; val sky = if (small) null else whose(n); val city = sky?.first.orEmpty()
    val highest = if (h.highest > 0) "highest, at ${clock(h.highestMs)}" else "at best, at ${clock(h.highestMs)}"; val calm = calm(); val scope = rememberCoroutineScope(); val accent = Ink.accent
    // [off]: how many ms from now the sun is shown.
    val off = remember { Animatable(0f) }; var touched by remember { mutableLongStateOf(0L) }; var plays by remember { mutableStateOf(false) }; var run by remember { mutableStateOf<Job?>(null) }
    val day by rememberUpdatedState(h.fromMs - n.ms to h.toMs - n.ms); fun within(ms: Float) = ms.coerceIn(day.first.toFloat(), (day.second - 1000).toFloat())
    val outer by produceState(emptyList<SunPlan.Day>(), h) { if (!small) value = withContext(Dispatchers.Default) { SunPlan.outermost(n.ms, h.zone, h.lat, h.lon) } }
    fun go(ms: Float, for_: Int = 900) { run?.cancel(); plays = false; run = scope.launch { if (calm) off.snapTo(within(ms)) else off.animateTo(within(ms), tween(for_, easing = FastOutSlowInEasing)) } }
    fun rest() { touched = 0L; go(0f) }
    fun play() { touched = System.nanoTime(); run?.cancel(); run = scope.launch { plays = true; try { off.snapTo(within(-9e9f)); off.animateTo(within(9e9f), tween(if (calm) 40_000 else 14_000, easing = LinearEasing)) } finally { plays = false } } }
    LaunchedEffect(touched) { if (touched != 0L) { delay(90_000); rest() } }
    // Each time it comes into view the day runs by from now, and after midnight from the midnight before, until a touch. Meanwhile the words stay those of now, and the sun carries its time.
    val show = rememberShow(state, { run?.cancel(); plays = false; touched = 0L; off.snapTo(0f) }) { s -> val to = off.value + s / DAY_S * (day.second - day.first); off.snapTo(if (to >= day.second) day.first.toFloat() else within(to)) }

    // The words go by five minutes, a quarter of an hour while it runs, so that they aren't made anew for every frame.
    val step by remember { derivedStateOf { if (show.on) 0 else Math.round(off.value / if (off.isRunning) 900_000f else 300_000f) * if (off.isRunning) 3 else 1 } }; val away = touched != 0L
    val at = n.ms + if (off.isRunning) step * 300_000L else off.value.toLong(); val says = if (away) SunPlan.says(at, h.lat, h.lon, clock) else usual
    Box(Modifier.watching(show) { touched = System.nanoTime() }, propagateMinConstraints = true) { Jumbo("Sun", says.first, says.second, null, "", talk = talk("Sun", says, "Daylight today: $long", "$top $highest", city), foot = {
        val beside = LocalBeside.current; val fine = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 13.sp, lineHeight = 17.sp, shadow = LIFT)
        if (!away) {
            Figures("Daylight $long, $top $highest", "Daylight $long", long to "daylight today", top to highest)
            if (sky != null && !tight()) { FootText(city, lines = 2); PickCity(sky.second) }
            if (!beside && !small) { if (n.sun <= 0) SunPlan.overhead(n.ms)?.let { (where, deg) -> FootText("Right now the sun is $deg° up over $where.", Ink.text, 2) }; BasicText(if (show.on) "Today is running by, from midnight to midnight. Touch the screen to stop it." else "Today from midnight to midnight, left to right. Drag the sun through it.", style = fine) }
        } else if (!tight()) FootText(SunPlan.does(at, h.lat, h.lon), Ink.text, 3)
        if (!small) FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            fun to(ms: Long) { touched = System.nanoTime(); go((ms - n.ms).toFloat()) }
            (h.day.sun as? Sun.Day.Times)?.let { t -> if (t.riseMs in h.fromMs..h.toMs) WordButton("Sunrise", Ink.text, true) { to(t.riseMs) } }
            WordButton("Highest", Ink.text, true) { to(h.highestMs) }
            (h.day.sun as? Sun.Day.Times)?.let { t -> if (t.setMs in h.fromMs..h.toMs) WordButton("Sunset", Ink.text, true) { to(t.setMs) } }
            WordButton("Whole day", if (plays) accent else Ink.text, true) { play() }
            if (away) WordButton("Now", accent, true) { rest() }
        }
    }) { c ->
        val text = rememberTextMeasurer(24); val note = figure(12.5f, Color.White.copy(alpha = 0.92f)); val faint = figure(11.5f, Color.White.copy(alpha = 0.6f)); val slop = LocalViewConfiguration.current.touchSlop; val clear by rememberUpdatedState(c)
        val most = maxOf(h.highest.toFloat(), outer.maxOfOrNull { it.highest } ?: 0f); val least = h.sun.min()
        fun shown() = n.ms + off.value.toLong()
        fun high(ms: Long): Float { val x = ((ms - h.fromMs).toDouble() / SkyHere.STEP + SkyHere.PAD).coerceIn(0.0, h.sun.size - 1.001); val i = x.toInt(); return (h.sun[i] + (h.sun[i + 1] - h.sun[i]) * (x - i)).toFloat() }
        Canvas(Modifier.fillMaxSize().then(if (small) Modifier else Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false); if (down.position.y < clear.top.toPx() || down.position.y > size.height - clear.bottom.toPx()) return@awaitEachGesture
                var gone = Offset.Zero; var turns = false; var lost = false; var to = off.value; val per = (day.second - day.first).toFloat() / size.width
                do {
                    val ev = awaitPointerEvent(); val pan = ev.calculatePan(); if (!turns && ev.changes.any { it.isConsumed }) lost = true
                    gone += pan; if (!turns && !lost && gone.getDistance() > slop) { if (abs(gone.x) > abs(gone.y)) { turns = true; run?.cancel(); to = off.value } else lost = true }   // up and down is Home's
                    if (turns) { touched = System.nanoTime(); to = within(to + pan.x * per); val t = to; scope.launch { off.snapTo(t) }; ev.changes.forEach { it.consume() } }
                } while (ev.changes.any { it.pressed })
                if (!turns && !lost && gone.getDistance() <= slop && down.uptimeMillis != show.stoppedBy) { touched = System.nanoTime(); go(day.first + down.position.x * per) }
            }
        })) {
            val s = Scene(this, c, h, most, least); val ms = shown(); val up = high(ms); val y0 = s.y0; val at0 = Offset(s.x(ms), s.y(up)); val low = 1 - (up / 14f).coerceIn(0f, 1f); val warm = lerp(DISC, LOW_DISC, low); val r = s.r * (1 + 0.22f * low)
            sky(up, c.top.toPx(), y0); val (_, mid, edge) = SkyPlan.sky(up).map(::rgb)
            // The glow of the sky round the sun, and along the horizon when it's low or just gone.
            val glow = ((up + 7) / 9f).coerceIn(0f, 1f)
            clipRect(bottom = y0) {
                if (glow > 0) { val o = Offset(at0.x, minOf(at0.y, y0)); val g = size.width * (0.45f + 0.4f * low); drawCircle(Brush.radialGradient(0f to warm.copy(alpha = 0.55f * glow), 0.35f to warm.copy(alpha = 0.2f * glow), 1f to Color.Transparent, center = o, radius = g), g, o) }
                for (d in outer) if (abs(d.highest - h.highest) > 4) {
                    val p = Path(); d.up.forEachIndexed { i, a -> val o = Offset(size.width * i / (d.up.size - 1), s.y(a)); if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
                    drawPath(p, Color.White.copy(alpha = 0.3f), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 5.dp.toPx()))))
                }
            }
            val way = Path(); h.sun.forEachIndexed { i, a -> val p = Offset(s.x(h.fromMs + (i - SkyHere.PAD) * SkyHere.STEP), s.y(a)); if (i == 0) way.moveTo(p.x, p.y) else way.lineTo(p.x, p.y) }
            clipRect(bottom = y0) {
                drawPath(way, Color.White.copy(alpha = 0.4f), style = Stroke(1.6.dp.toPx())); clipRect(right = at0.x) { drawPath(way, warm.copy(alpha = 0.9f), style = Stroke(2.6.dp.toPx())) }
                if (up > -7) { drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.5f), warm.copy(alpha = 0.35f), Color.Transparent), at0, r * 2.6f), r * 2.6f, at0); drawCircle(Brush.radialGradient(0f to Color.White, 0.55f to lerp(Color.White, warm, 0.5f + 0.5f * low), 1f to warm, center = at0, radius = r), r, at0) }
            }
            // The sea has the sky's colours, darker, and ends as dark as the words need it.
            drawRect(Brush.verticalGradient(0f to lerp(edge, Color(0xFF06222F), 0.5f), 0.4f to lerp(mid, Color(0xFF041722), 0.72f), 1f to GROUND, startY = y0, endY = maxOf(s.floor, y0 + 1)), Offset(0f, y0), Size(size.width, size.height - y0))
            clipRect(top = y0) { drawPath(way, Color.White.copy(alpha = 0.2f), style = Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())))) }
            drawLine(lerp(edge, Color.White, 0.35f).copy(alpha = 0.7f), Offset(0f, y0), Offset(size.width, y0), 1.dp.toPx())
            val notes = Notes(this, c.start.toPx(), size.width - c.end.toPx())
            if (up <= 0) { drawCircle(Color(0xFF0B1A24), r * 0.5f, at0); drawCircle(warm.copy(alpha = 0.75f), r * 0.5f, at0, style = Stroke(1.6.dp.toPx())); notes.keep(Rect(at0, r * 0.6f)) } else notes.keep(Rect(at0, r))
            text.measure((if (show.on) "${clock(ms / 600_000 * 600_000)}, " else "") + "${Math.round(up - Sun.EDGE)}°", note).let { m -> val side = r + 7.dp.toPx() + m.size.width / 2; if (up > 0) notes.put(m, if (at0.x > size.width / 2) at0.x - side else at0.x + side, at0.y - m.size.height / 2) }
            val t = (h.day.sun as? Sun.Day.Times); for (e in listOfNotNull(t?.riseMs, t?.setMs)) if (e in h.fromMs..h.toMs) { drawCircle(Color.White, 3.dp.toPx(), Offset(s.x(e), y0)); notes.put(text.measure(clock(e), note), s.x(e), y0 + 7.dp.toPx()) }
            for (d in outer) if (abs(d.highest - h.highest) > 4) { val m = text.measure("${if (d.date.monthValue == 6) "21 June" else "21 December"}, ${Math.round(d.highest)}°", faint); notes.put(m, s.x(h.highestMs), s.y(d.highest) + 5.dp.toPx(), s.y(d.highest) - m.size.height - 4.dp.toPx()) }
        }
        // What moves: the stars glimmer and the light lies on the water.
        if (!small) { val t = frames(state, calm); val stars = remember { val x = java.util.Random(7); FloatArray(150 * 3) { x.nextFloat() } }; Canvas(Modifier.fillMaxSize()) {
            val s = Scene(this, c, h, most, least); val up = high(shown()); val sec = if (calm) 0.0 else t.longValue / 1e9 % 3600; val x = s.x(shown()); val night = ((-up - 3) / 11f).coerceIn(0f, 1f)
            if (night > 0) for (i in stars.indices step 3) { val g = 0.72f + 0.28f * sin(sec * (0.8 + stars[i + 2]) + i).toFloat(); drawCircle(Color.White.copy(alpha = night * g * (0.25f + 0.65f * stars[i + 2])), (0.6f + 1.1f * stars[i + 2] * stars[i + 2]).dp.toPx(), Offset(stars[i] * size.width, stars[i + 1] * (s.y0 - 6.dp.toPx()))) }
            val shine = ((up + 0.5f) / 3f).coerceIn(0f, 1f); val low = 1 - (up / 14f).coerceIn(0f, 1f); val warm = lerp(DISC, LOW_DISC, low)
            if (shine > 0) for (i in 0 until 24) {
                val f = (i + 0.5f) / 24; val y = s.y0 + (s.floor - s.y0) * f * f.let { 0.35f + 0.65f * it }; val half = (7 + 46 * f).dp.toPx() * (0.55f + 0.45f * sin(sec * 1.1 + i * 2.3).toFloat()); val o = x + 7.dp.toPx() * f * sin(sec * 0.7 + i * 1.3).toFloat()
                drawLine(warm.copy(alpha = shine * (0.62f - 0.5f * f)), Offset(o - half, y), Offset(o + half, y), (1.2f + 1.8f * f).dp.toPx(), StrokeCap.Round)
            }
        } }
    } }
}
