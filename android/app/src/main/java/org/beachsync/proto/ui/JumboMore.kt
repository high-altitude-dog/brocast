package org.beachsync.proto.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.location.LocationManager
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.Listening
import org.beachsync.proto.ui.look.LookNav
import org.beachsync.proto.ui.look.PencilFace
import org.beachsync.proto.ui.look.Pencils
import org.beachsync.proto.ui.look.rememberTurning
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/*
 * More Jumbo tiles (user, 27 Dec 2026): the sun, the moon, the tide, where this phone is, who sent the set that's on, and how late the sound is. The frame is in JumboTiles.kt; what they say and
 * where things stand is in SkyDay.kt (SkyPlan) and JumboPlan.kt. None of them moves: they are drawn again when a figure changes, the sky once a minute.
 */

/** True in Arrange's small pictures: they show no place, not even by a name. */
internal val LocalSmall = compositionLocalOf { false }

/** The sky here and now, once for all four tiles. In memory only: the position in it is never logged, stored or sent. */
internal object DayHere {
    var now by mutableStateOf<SkyNow?>(null); private set
    private val one = Mutex()
    private var on = false

    /** Works it out again when it's a minute old, or 10 s while a position is awaited. [satellites] false: as if there were no position. */
    suspend fun look(ctx: Context, satellites: Boolean) = one.withLock {
        val ms = FlowTime.fit()?.utcAt(Session.nowBoot())?.div(1_000_000L) ?: System.currentTimeMillis(); val was = now
        CityPick.look(ctx); val city = CityPick.id ?: ZoneId.systemDefault().id
        if (was != null && was.here.city == city && (was.here.exact || was.here.picked == CityPick.picked) && on == satellites && ms / 60_000 == was.ms / 60_000 && (!satellites || was.spot != null || ms - was.ms in 0 until 10_000)) return@withLock
        val made = withContext(Dispatchers.Default) {
            val zone = ZoneId.systemDefault(); val spot = if (satellites) lastSpot(ctx, ms) else null; val h = was?.here
            // An old position from another continent would give another day than the one outside.
            val use = spot?.takeIf { ms - it.atMs < 6 * 3_600_000L || SkyPlan.fits(java.util.TimeZone.getTimeZone(zone).getOffset(ms), it.lon) }
            val same = h != null && ms in h.madeMs until h.until && h.zone == zone && h.city == city && h.exact == (use != null) && h.picked == (use == null && CityPick.picked) && (use == null || JumboPlan.km(h.lat, h.lon, use.lat, use.lon) < 1.0)
            SkyNow.at(ms, if (same) h!! else SkyHere.at(ms, zone, use, if (use == null && !CityPick.picked) null else runCatching { ctx.assets.open("tides.bin").use { it.readBytes() } }.getOrNull(), city, use == null && CityPick.picked), spot)
        }
        now = made; on = satellites
    }
}

/** Android's last position, with how good and how old it is. Read, not asked for. */
private fun lastSpot(ctx: Context, nowMs: Long): Spot? {
    if (listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION).none { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) return null
    val lm = ctx.getSystemService(LocationManager::class.java)
    return try {
        lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.elapsedRealtimeNanos }?.let { l ->
            // Android 14 and later say how high above the sea. Before that it's only above a smooth Earth, which can be 100 m off, so it isn't shown.
            val sea = if (Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude()) l.mslAltitudeMeters else null
            Spot(l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy else null, sea, nowMs - (Session.nowBoot() - l.elapsedRealtimeNanos).coerceAtLeast(0) / 1_000_000L)
        }
    } catch (_: SecurityException) { null }
}

@Composable
private fun rememberDay(state: BenchState): Pair<SkyNow?, Boolean> {
    val ctx = LocalContext.current.applicationContext; val on = state.satellitesOn(ctx); val seen by rememberUpdatedState(inView.current); val flight by rememberUpdatedState(inFlight.current)
    LaunchedEffect(on, CityPick.id) { DayHere.look(ctx, on); while (true) { delay(1000); if (seen() && !flight()) DayHere.look(ctx, on) } }
    return DayHere.now to on
}

private val HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT); private val DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
private fun clockOf(z: ZoneId): (Long) -> String = { HM.format(Instant.ofEpochMilli(it).atZone(z)) }
private fun dateOf(z: ZoneId): (Long) -> String = { DATE.format(Instant.ofEpochMilli(it).atZone(z)) }
private fun rgb(c: Int) = Color(0xFF000000L or c.toLong())
private fun talk(name: String, a: Pair<String, String>, vararg more: String) = JumboPlan.aloud("${a.first}, ${a.second}. $name. ${more.filter { it.isNotEmpty() }.joinToString(". ")}")

/** Where the phone's own place isn't known: whose sky this is, and the way to say otherwise. */
private fun whose(n: SkyNow): Pair<String, String>? = if (n.here.exact) null else CityPlan.whose(n.here.city, CityPick.picked && n.here.city != n.here.zone.id)

/** The line that opens the city picker ([CityPickSheet]). */
@Composable
private fun PickCity(words: String) = Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "choose the city for the sun and moon") { CityPick.open = true }, Alignment.CenterStart) { FootText("$words ›", Ink.text, 2) }

/** Words beside the picture at a large text size: there's room for one or two lines. */
@Composable
private fun tight() = LocalBeside.current && LocalDensity.current.fontScale >= 1.3f

/** Up to four figures, each over what it is, on as many rows as they need; as [short] beside the picture, and only [least] there in large text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Figures(short: String, least: String, vararg of: Pair<String, String>) {
    if (LocalBeside.current) FootText(if (tight()) least else short, lines = 4)
    else FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(26.dp), Arrangement.spacedBy(6.dp)) { for ((v, what) in of) Column { BasicText(v, style = figure(19f), maxLines = 1); BasicText(what, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 13.sp, shadow = LIFT), maxLines = 1) } }
}

/** Words in a picture, each where it is on nobody's toes. */
private class Notes(private val d: DrawScope, private val start: Float, private val end: Float) {
    private val taken = ArrayList<Rect>()
    fun keep(r: Rect) { taken.add(r) }
    /** In the middle of [x], its top at the first of [y] that's free; not at all if none is. */
    fun put(m: TextLayoutResult, x: Float, vararg y: Float) {
        val w = m.size.width.toFloat(); val l = (x - w / 2).coerceIn(start, (end - w).coerceAtLeast(start))
        val r = y.map { Rect(Offset(l, it), Size(w, m.size.height.toFloat())) }.firstOrNull { b -> taken.none { it.overlaps(b.inflate(3f)) } } ?: return
        taken.add(r); with(d) { drawText(m, topLeft = r.topLeft) }
    }
}

/** The sky from the top edge down to [y0], in the colours of the sun's height; behind the words, down to [words], it keeps its darkest. */
private fun DrawScope.sky(up: Float, words: Float, y0: Float) {
    val (a, b, c) = SkyPlan.sky(up).map(::rgb); val t = (words / y0).coerceIn(0f, 0.8f)
    drawRect(Brush.verticalGradient(0f to a, t to a, t + (1 - t) * 0.55f to b, 1f to c, startY = 0f, endY = y0), size = Size(size.width, y0))
}

// -- Sun: the day as one arc --

private val DISC = Color(0xFFFFE9B0); private val LOW_DISC = Color(0xFFFFA64D)

/** One horizon and the sun's own way over it today, midnight at both edges; the sun at its real height, and the sky the colour that height gives it. */
@Composable
internal fun JumboSun(state: BenchState) {
    val (n, _) = rememberDay(state); if (n == null) { Jumbo("Sun", "One moment", "", null, "") { }; return }
    val h = n.here; val clock = clockOf(h.zone); val says = SkyPlan.sun(n, clock, dateOf(h.zone)); val long = SkyPlan.daylight(h.day.sun); val top = "${Math.round(h.highest)}°"; val small = LocalSmall.current; val sky = if (small) null else whose(n); val city = sky?.first.orEmpty()
    val highest = if (h.highest > 0) "highest, at ${clock(h.highestMs)}" else "at best, at ${clock(h.highestMs)}"
    Jumbo("Sun", says.first, says.second, null, "", talk = talk("Sun", says, "Daylight today: $long", "$top $highest", city), foot = {
        Figures("Daylight $long, $top $highest", "Daylight $long", long to "daylight today", top to highest)
        if (sky != null && !tight()) { FootText(city, lines = 2); PickCity(sky.second) }
    }) { c ->
        val text = rememberTextMeasurer(); val note = figure(12.5f, Color.White.copy(alpha = 0.9f))
        Canvas(Modifier.fillMaxSize()) {
            val r = 19.dp.toPx(); val roof = c.top.toPx() + r + 12.dp.toPx(); val floor = size.height - c.bottom.toPx(); val y0 = c.top.toPx() + c.roomHigh.toPx() * 0.74f; val left = c.start.toPx(); val right = size.width - c.end.toPx()
            fun x(ms: Long) = left + (right - left) * ((ms - h.fromMs).toDouble() / (h.toMs - h.fromMs)).toFloat()
            // Above the horizon every degree counts the same, and today's highest reaches the top; below it as much as there's room for.
            val up = (y0 - roof) / maxOf(h.sun.max(), 12f); val down = (floor - y0).coerceAtLeast(20f) * 0.85f / maxOf(-h.sun.min(), 12f); fun y(deg: Float) = y0 - deg * if (deg > 0) up else down
            sky(n.sun, c.top.toPx(), y0)
            val way = Path(); h.sun.forEachIndexed { i, a -> val p = Offset(x(h.fromMs + (i - SkyHere.PAD) * SkyHere.STEP), y(a)); if (i == 0) way.moveTo(p.x, p.y) else way.lineTo(p.x, p.y) }
            val at = Offset(x(n.ms), y(n.sun)); val warm = lerp(LOW_DISC, DISC, (n.sun / 14f).coerceIn(0f, 1f))
            clipRect(bottom = y0) {
                drawPath(way, Color.White.copy(alpha = 0.34f), style = Stroke(1.6.dp.toPx()))
                clipRect(right = at.x) { drawPath(way, warm.copy(alpha = 0.9f), style = Stroke(3.dp.toPx())) }
                if (n.sun > -6) { drawCircle(Brush.radialGradient(listOf(warm.copy(alpha = 0.55f), Color.Transparent), at, r * 6), r * 6, at); drawCircle(warm, r, at) }
            }
            drawRect(Brush.verticalGradient(listOf(Color(0xFF151C22), GROUND), y0, maxOf(floor, y0 + 1)), Offset(0f, y0), Size(size.width, size.height - y0))
            clipRect(top = y0) { drawPath(way, Color.White.copy(alpha = 0.2f), style = Stroke(1.3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())))) }
            drawLine(Color.White.copy(alpha = 0.45f), Offset(0f, y0), Offset(size.width, y0), 1.dp.toPx())
            val notes = Notes(this, left, right)
            if (n.sun <= 0) { drawCircle(Color(0xFF151C22), r * 0.6f, at); drawCircle(warm.copy(alpha = 0.8f), r * 0.6f, at, style = Stroke(1.6.dp.toPx())); notes.keep(Rect(at, r * 0.7f)) }
            else text.measure("${Math.round(n.sun)}°", note).let { m -> val side = if (at.x > size.width / 2) at.x - r - 6.dp.toPx() - m.size.width / 2 else at.x + r + 6.dp.toPx() + m.size.width / 2; notes.put(m, side, at.y - m.size.height / 2) }
            (h.day.sun as? Sun.Day.Times)?.let { d -> for (t in listOf(d.riseMs, d.setMs)) if (t in h.fromMs..h.toMs) { drawCircle(Color.White, 3.dp.toPx(), Offset(x(t), y0)); notes.put(text.measure(clock(t), note), x(t), y0 + 7.dp.toPx()) } }
        }
    }
}

// -- Moon: itself --

/** The moon as large as there's room for, lit as much and on the side as it is from here, at this moment. */
@Composable
internal fun JumboMoon(state: BenchState) {
    val (n, _) = rememberDay(state); if (n == null) { Jumbo("Moon", "One moment", "", null, "") { }; return }
    val h = n.here; val clock = clockOf(h.zone); val d = h.day; val says = SkyPlan.moon(n, clock); val rise = d.moonRiseMs?.let(clock) ?: "not today"; val set = d.moonSetMs?.let(clock) ?: "not today"; val next = dateOf(h.zone)(d.nextPhaseMs)
    val step = (n.lit * 400).toInt(); val face by produceState<ImageBitmap?>(null, step) { value = withContext(Dispatchers.Default) { Bitmap.createBitmap(JumboPlan.moon(MOON_PX, step / 400.0), MOON_PX, MOON_PX, Bitmap.Config.ARGB_8888).asImageBitmap() } }
    val after = "${d.nextPhase.words.lowercase()}, $next"; val sky = if (LocalSmall.current) null else whose(n); val city = sky?.first.orEmpty()
    Jumbo("Moon", says.first, says.second, null, "", talk = talk("Moon", says, "Rises $rise", "Sets $set", "Next: $after", city), foot = {
        Figures("Rises $rise, sets $set. Next: $after", "Next: $after", rise to "rises", set to "sets", next to d.nextPhase.words.lowercase())
        if (sky != null && !tight()) { FootText(city, lines = 2); PickCity(sky.second) }
    }) { c ->
        Canvas(Modifier.fillMaxSize()) {
            val mid = with(c) { middle() }; val r = with(c) { round(8.dp) }; val glow = r * 2.1f
            drawCircle(Brush.radialGradient(0f to Color(0xFFB9C7DA).copy(alpha = 0.05f + 0.20f * n.lit.toFloat()), 1f to Color.Transparent, center = mid, radius = glow), glow, mid)
            // The ball is lit from the right, a quarter turn clockwise from straight up.
            face?.let { f -> rotate((n.litSide - 90).toFloat(), mid) { drawImage(f, IntOffset.Zero, IntSize(f.width, f.height), IntOffset((mid.x - r).toInt(), (mid.y - r).toInt()), IntSize((2 * r).toInt(), (2 * r).toInt()), filterQuality = FilterQuality.Medium) } }
        }
    }
}
private const val MOON_PX = 720

// -- Tide: the screen filled as high as the sea --

/** Water from edge to edge with a day of tide as its surface: a quarter of the way across is now, and it stands there as high as the sea does. Without a tide, still and empty, with the reason. */
@Composable
internal fun JumboTide(state: BenchState) {
    val (n, on) = rememberDay(state); if (n == null) { Jumbo("Tide", "One moment", "", null, "") { }; return }
    val small = LocalSmall.current; val h = n.here; val clock = clockOf(h.zone); val usual = SkyPlan.tide(n, on, clock); val water = h.water; val t = h.day.tide; val turns = t?.turns.orEmpty().filter { it.ms > n.ms }; val shown = water != null && turns.isNotEmpty()
    fun metres(m: Double) = TidePlan.metres(m)
    // A finger goes through the week: [off] ms from now is marked, [span] ms fit from side to side. TidePlan.kt is the rules.
    val calm = calm(); val scope = rememberCoroutineScope(); val off = remember { androidx.compose.animation.core.Animatable(0f) }; val span = remember { androidx.compose.animation.core.Animatable(TidePlan.SPAN.toFloat()) }; var touched by remember { mutableLongStateOf(0L) }
    val spot = t?.place; val week by produceState<TidePlan.Week?>(null, spot?.name, h.fromMs) { value = if (spot == null || small) null else withContext(Dispatchers.Default) { TidePlan.week(spot, n.ms) } }
    val nowMs by rememberUpdatedState(n.ms); val all by rememberUpdatedState(week)
    fun go(ms: Float) { touched = System.nanoTime(); scope.launch { val to = TidePlan.off(ms.toDouble()).toFloat(); if (calm) off.snapTo(to) else off.animateTo(to, androidx.compose.animation.core.tween(450)) } }
    fun home() { go(0f); scope.launch { if (calm) span.snapTo(TidePlan.SPAN.toFloat()) else span.animateTo(TidePlan.SPAN.toFloat(), androidx.compose.animation.core.tween(450)) } }
    // Left alone for a minute and a half, it's now again.
    LaunchedEffect(touched) { if (touched != 0L) { kotlinx.coroutines.delay(90_000); home(); touched = 0L } }
    // To the nearest 5 minutes, so that the words aren't made anew for every step of a finger.
    val step by remember { derivedStateOf { Math.round(off.value / 300_000f) } }; val away = week?.takeIf { shown && step != 0 }
    val says = away?.let { TidePlan.says(if (off.isRunning) n.ms + step * 300_000L else n.ms + off.targetValue.toLong(), n.ms, it, h.zone, clock) } ?: usual
    val then = turns.drop(1).take(2).joinToString(", then ") { "${if (it.high) "high" else "low"} ${tideTime(it, clock)}" }; val place = if (small || t == null) "" else t.place.name
    var whole by remember { mutableStateOf(false) }
    Jumbo("Tide", says.first, says.second, null, "", talk = if (shown) talk("Tide", says, if (place.isEmpty()) "" else "At $place", if (then.isEmpty()) "" else "After that $then", SkyPlan.TIDE_LIMITS) else talk("Tide", says), foot = {
        val fs = LocalDensity.current.fontScale; val fine = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = (if (tight()) 11f * 1.3f / fs else 11f).sp, lineHeight = (if (tight()) 14f * 1.3f / fs else 14f).sp, shadow = LIFT)
        val whose = if (h.exact || small) null else CityPlan.tide(h.city, h.picked)
        if (whose != null && !whole && !tight()) { FootText(whose.first, lines = 4); PickCity(whose.second) }
        if (!shown) Unit
        else if (whole) BasicText(t!!.place.credit, Modifier.clickable(role = Role.Button, onClickLabel = "show the tide again") { whole = false }, fine)
        else {
            if (week != null && !tight()) {
                if (away == null) { if (!LocalBeside.current) FootText(TidePlan.HINT, lines = 2) }
                else Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    fun hop(later: Boolean) { val w = week ?: return; TidePlan.beside(n.ms + off.targetValue.toLong(), w.turns, later)?.let { go((it - n.ms).toFloat()) } }
                    WordButton("Before", Ink.text, true) { hop(false) }; WordButton("Now", Ink.accent, true) { home() }; WordButton("After", Ink.text, true) { hop(true) }
                }
            }
            if (!LocalBeside.current) FootText(listOf(place, then).filter { it.isNotEmpty() }.joinToString(": "), Ink.text, 2)
            if (!tight()) FootText(if (LocalBeside.current) "$place. Wind can move it too. Not for boats." else SkyPlan.TIDE_LIMITS, lines = 4)
            Box(Modifier.heightIn(min = if (LocalBeside.current) 24.dp else 40.dp).clickable(role = Role.Button, onClickLabel = "show the whole credit") { whole = true }, Alignment.CenterStart) { BasicText((if (tight()) "Not for boats. " else "") + SkyPlan.credit(t!!.place.credit) + " ›", style = fine) }
        }
    }) { c ->
        val text = rememberTextMeasurer(); val note = figure(12.5f); val bold = figure(15f)
        val slop = androidx.compose.ui.platform.LocalViewConfiguration.current.touchSlop
        Canvas(Modifier.fillMaxSize().then(if (week == null || !shown) Modifier else Modifier.pointerInput(c.top, c.bottom) {
            var tapAt = 0L; var tapX = 0f
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false); if (down.position.y < c.top.toPx() || down.position.y > size.height - c.bottom.toPx()) return@awaitEachGesture
                var far = Offset.Zero; var turns = false; var two = false; var lost = false; val speed = androidx.compose.ui.input.pointer.util.VelocityTracker(); scope.launch { off.stop() }
                do {
                    val ev = awaitPointerEvent(); val many = ev.changes.count { it.pressed }; val pan = ev.calculatePan(); val per = span.value / size.width
                    if (many >= 2) {
                        two = true; touched = System.nanoTime(); val wide = TidePlan.span((span.value / ev.calculateZoom()).toDouble()).toFloat(); val to = TidePlan.off((off.value - pan.x * per).toDouble()).toFloat()
                        scope.launch { span.snapTo(wide); off.snapTo(to) }; ev.changes.forEach { it.consume() }
                    } else if (many == 1 && !two) {
                        if (ev.changes.any { it.isConsumed }) lost = true
                        far += pan; if (!turns && !lost && far.getDistance() > slop) { if (kotlin.math.abs(far.x) > kotlin.math.abs(far.y)) turns = true else lost = true }   // up and down is Home's
                        if (turns) { touched = System.nanoTime(); ev.changes.forEach { speed.addPosition(it.uptimeMillis, it.position); it.consume() }; val to = TidePlan.off((off.value - pan.x * per).toDouble()).toFloat(); scope.launch { off.snapTo(to) } }
                    }
                } while (ev.changes.any { it.pressed })
                val per = span.value / size.width
                if (turns && !two && !calm) { val v = speed.calculateVelocity().x; if (kotlin.math.abs(v) > 300) go(off.value - v * per * 0.22f) }
                else if (!turns && !two && !lost && far.getDistance() <= slop) {
                    val at = System.nanoTime(); val twice = at - tapAt < 300_000_000L && kotlin.math.abs(down.position.x - tapX) < 40.dp.toPx(); tapAt = at; tapX = down.position.x
                    if (twice) home() else all?.let { w -> val ms = nowMs + (off.value + (down.position.x / size.width - TidePlan.MARK) * span.value).toLong(); go((TidePlan.tapped(ms, w.turns, (28.dp.toPx() * per).toLong()) - nowMs).toFloat()) }
                }
            }
        })) {
            val top = c.top.toPx(); val floor = size.height - c.bottom.toPx(); val room = floor - top; val day = ((n.sun + 8) / 16f).coerceIn(0f, 1f)
            if (!shown) {
                val y0 = top + room * 0.55f; sky(n.sun, top, y0); drawRect(Brush.verticalGradient(listOf(lerp(Color(0xFF10171E), Color(0xFF26323B), day), GROUND), y0, floor.coerceAtLeast(y0 + 1)), Offset(0f, y0), Size(size.width, size.height - y0))
                drawLine(Color.White.copy(alpha = 0.3f), Offset(0f, y0), Offset(size.width, y0), 1.dp.toPx()); return@Canvas
            }
            val w = week; val wide = if (w == null) TidePlan.SPAN.toDouble() else span.value.toDouble(); val at = n.ms + (if (w == null) 0L else off.value.toLong()); val from = at - (TidePlan.MARK * wide).toLong(); fun x(ms: Long) = (size.width * ((ms - from) / wide)).toFloat()
            fun level(ms: Long) = w?.water?.at(ms) ?: water!!.at(ms)
            val many = if (wide > 2.5 * TidePlan.SPAN) 260 else 96
            val hours = (0..many).map { from + (it * wide / many).toLong() }; val high = hours.map { level(it) }; val lo = w?.lo ?: high.min(); val hi = w?.hi ?: high.max()
            val a = text.measure("0", note).size.height * 2 + 14.dp.toPx(); val band = (room - 2 * a).coerceAtLeast(room * 0.2f) * ((hi - lo) / 2.5).coerceIn(0.3, 1.0).toFloat(); val foot = top + (room + band) / 2; fun y(m: Double) = foot - band * ((m - lo) / (hi - lo).coerceAtLeast(0.01)).toFloat()
            val up = if (at == n.ms) n.sun else Sun.above(at, h.lat, h.lon).toFloat(); val light = ((up + 8) / 16f).coerceIn(0f, 1f); sky(up, top, foot)
            val line = Path(); hours.forEachIndexed { i, ms -> if (i == 0) line.moveTo(x(ms), y(high[i])) else line.lineTo(x(ms), y(high[i])) }
            val sea = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
            drawPath(sea, Brush.verticalGradient(0f to lerp(Color(0xFF17495F), Color(0xFF2C86A3), light), 0.55f to lerp(Color(0xFF0B2A3A), Color(0xFF14506A), light), 1f to Color(0xFF06141D), startY = foot - band, endY = floor))
            drawPath(line, Color.White.copy(alpha = 0.75f), style = Stroke(2.dp.toPx()))
            val now = Offset(x(at), y(level(at))); drawLine(Color.White.copy(alpha = 0.5f), now, Offset(now.x, floor), 1.2.dp.toPx())
            val notes = Notes(this, c.start.toPx(), size.width - c.end.toPx()); notes.keep(Rect(now, 8.dp.toPx()))
            text.measure("${if (kotlin.math.abs(at - n.ms) < 60_000) "now" else clock(at)} ${metres(level(at))}", bold).let { m -> notes.put(m, now.x, now.y - m.size.height - 12.dp.toPx(), now.y + 14.dp.toPx()) }
            // Where each day begins, by name, so that it's clear which day is which.
            for (d in TidePlan.midnights(from, from + wide.toLong(), h.zone)) { val o = x(d); drawLine(Color.White.copy(alpha = 0.16f), Offset(o, top), Offset(o, floor), 1.dp.toPx()); val m = text.measure(TidePlan.day(d, h.zone), note); if (o + m.size.width + 6.dp.toPx() < size.width && size.width * TidePlan.SPAN / wide > m.size.width + 10.dp.toPx()) { val p = Offset(o + 5.dp.toPx(), floor - m.size.height - 4.dp.toPx()); drawText(m, topLeft = p); notes.keep(Rect(p, Size(m.size.width.toFloat(), m.size.height.toFloat()))) } }
            if (at != n.ms && x(n.ms) in 0f..size.width) { val o = Offset(x(n.ms), y(level(n.ms))); drawCircle(Color.White, 5.dp.toPx(), o, style = Stroke(1.6.dp.toPx())); val m = text.measure("now", note); notes.put(m, o.x, o.y - m.size.height - 9.dp.toPx(), o.y + 9.dp.toPx()) }
            for (q in w?.turns ?: turns) if (q.ms != at && x(q.ms) in 8.dp.toPx()..size.width - 8.dp.toPx()) {
                val o = Offset(x(q.ms), y(q.metres)); drawCircle(Color.White, 3.5.dp.toPx(), o); if (wide > 2.6 * TidePlan.SPAN) continue; val m = text.measure("${tideTime(q, clock)}\n${metres(q.metres)}", note.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center)); val over = o.y - m.size.height - 7.dp.toPx(); val below = o.y + 7.dp.toPx()
                if (q.high) notes.put(m, o.x, over, below) else notes.put(m, o.x, below, over)
            }
            drawCircle(GROUND, 7.dp.toPx(), now); drawCircle(Color.White, 5.dp.toPx(), now)
        }
    }
}

// -- Location: two lines that cross where you are --

/** The Earth from straight above this phone, with the two lines that name the place. Only on this screen: not in Arrange's small picture, not on the lock page, never logged or sent. */
@Composable
internal fun JumboHere(state: BenchState, open: () -> Unit) {
    val ctx = LocalContext.current; val small = LocalSmall.current; val (n, on) = rememberDay(state); val s = n?.spot.takeIf { !small }
    val gps = (state.session?.gps ?: state.idleGps)?.takeIf { it.active }; val zone = n?.here?.zone ?: ZoneId.systemDefault()
    val says = when {
        small -> "Where you are" to "on the Earth, in two lines"
        s != null -> remember(s, zone, CityPick.id) {
            val id = CityPick.id ?: zone.id; val city = CityPlan.name(id); val z = java.util.TimeZone.getTimeZone(zone); val (a, b) = Sun.place(id)
            val country = runCatching { android.icu.util.TimeZone.getRegion(zone.id) }.getOrNull()?.takeIf { r -> r.length == 2 && r.all { it.isLetter() } }?.let(::countryName)
            SkyPlan.place(city, if (Sun.knows(id)) JumboPlan.km(s.lat, s.lon, a, b) else null, country, SkyPlan.fits(z.getOffset(n!!.ms), s.lon))
        }
        !on -> "Satellites are off" to "they are what says where you are"
        else -> "No position yet" to "satellites give it, best outside"
    }
    val names = s?.let(SkyPlan::coordinates); val sure = s?.let { SkyPlan.sure(it.accM) }; val old = s?.let { ((n!!.ms - it.atMs) / 1000).coerceAtLeast(0) }; val used = gps?.sats?.count { it.used } ?: 0; val live = used > 0 && old != null && old < 90
    val high = s?.seaM?.let { "${Math.round(it)} m" }; val ago = old?.let(JumboPlan::ago)
    val facts = if (s == null) emptyList() else listOfNotNull(sure?.let { it to "how sure" }, if (live) "$used" to "satellites" else null, ago?.let { it to "last fix" }, high?.let { it to "above the sea" })
    Jumbo("Location", says.first, says.second, open, "open Satellites", talk = talk("Location", says, names?.let { "${it.first}, ${it.second}" } ?: "", facts.joinToString(", ") { "${it.second} ${it.first}" }), foot = {
        if (facts.isNotEmpty()) Figures(listOfNotNull(sure, if (live) "$used satellites" else null, ago, high?.let { "$it above the sea" }).joinToString(", "), listOfNotNull(sure, ago).joinToString(", "), *facts.toTypedArray())
        if (!tight()) FootText(if (s == null) "Where you are would stay on this phone." else "Only on this phone: never sent, never written down.", lines = 3)
    }) { c ->
        // Without a position the Earth is seen from over the sea, and nothing is marked.
        val lat = s?.lat ?: 0.0; val lon = s?.lon ?: -30.0; val key = Math.round(lat * 20) to Math.round(lon * 20)
        val land by produceState(emptyList<Offset>(), key) { value = withContext(Dispatchers.Default) { LandDots.get(ctx).let { d -> (0 until d.size / 2).mapNotNull { i -> JumboPlan.globe(lat, lon, d[2 * i] / 100.0, d[2 * i + 1] / 100.0)?.let { (x, y) -> Offset(x, y) } } } } }
        val text = rememberTextMeasurer(); val accent = Ink.accent; val note = figure(14f)
        Canvas(Modifier.fillMaxSize()) {
            val mid = with(c) { middle() }; val r = maxOf(c.roomWide.toPx(), c.roomHigh.toPx()) * 0.62f
            drawCircle(Brush.radialGradient(0f to Color(0xFF12324A), 0.8f to Color(0xFF0B1E2E), 1f to Color(0xFF07111A), center = mid, radius = r), r, mid); drawCircle(Color(0xFF7FB4D6).copy(alpha = 0.35f), r, mid, style = Stroke(1.4.dp.toPx()))
            if (land.isNotEmpty()) drawPoints(land.map { Offset(mid.x + it.x * r, mid.y + it.y * r) }, PointMode.Points, Color(0xFF9CC7B4).copy(alpha = if (s == null) 0.4f else 0.75f), 3.dp.toPx(), StrokeCap.Round)
            // The words at the top stay readable over the land.
            (c.top + 10.dp).toPx().let { h -> drawRect(Brush.verticalGradient(0f to GROUND.copy(alpha = 0.9f), 0.75f to GROUND.copy(alpha = 0.7f), 1f to Color.Transparent, startY = 0f, endY = h), size = Size(size.width, h)) }
            if (s == null || names == null) return@Canvas
            val ring = Path(); var k = -90; while (k <= 90) { JumboPlan.globe(lat, lon, lat, lon + k * 0.999)?.let { (x, y) -> val o = Offset(mid.x + x * r, mid.y + y * r); if (ring.isEmpty) ring.moveTo(o.x, o.y) else ring.lineTo(o.x, o.y) }; k += 3 }
            drawPath(ring, accent.copy(alpha = 0.75f), style = Stroke(1.6.dp.toPx())); drawLine(accent.copy(alpha = 0.75f), Offset(mid.x, mid.y - r), Offset(mid.x, mid.y + r), 1.6.dp.toPx())
            // Each line has its own figure on it.
            val a = text.measure(names.first, note); val b = text.measure(names.second, note); val pad = 5.dp.toPx()
            fun tag(m: TextLayoutResult, o: Offset) { drawRoundRect(GROUND.copy(alpha = 0.85f), Offset(o.x - pad, o.y - pad / 2), Size(m.size.width + 2 * pad, m.size.height + pad), CornerRadius(pad)); drawText(m, topLeft = o) }
            val ax = c.start.toPx() + pad; val off = ((ax + a.size.width / 2 - mid.x) / r).coerceIn(-0.95f, 0f); val turn = Math.toDegrees(kotlin.math.asin((off / kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(0.05)).coerceIn(-1.0, 1.0))); val ay = mid.y + (JumboPlan.globe(lat, lon, lat, lon + turn)?.second ?: 0f) * r
            tag(b, Offset((mid.x - b.size.width / 2).coerceAtMost(size.width - b.size.width - pad), c.top.toPx() + 12.dp.toPx())); if (ax + a.size.width + pad < mid.x - 16.dp.toPx()) tag(a, Offset(ax, ay - a.size.height / 2)) else tag(a, Offset((mid.x - a.size.width / 2).coerceAtLeast(ax), mid.y + 22.dp.toPx()))
            drawCircle(accent.copy(alpha = 0.28f), 20.dp.toPx(), mid); drawCircle(GROUND, 9.dp.toPx(), mid); drawCircle(Color.White, 6.5.dp.toPx(), mid)
        }
    }
}

// -- Where it came from: the set as a cloth --

private class Cloth(val rows: List<FloatArray>, val groups: List<SourceGroup>, val sent: Int, val kept: Int, val whole: Boolean)
private const val THREADS = 96
private val NOBODY = Color(0xFF1B2027)

/** The set that's on as a cloth, first minute at the top: a thread for each hundredth or so of it, dyed in the colours of whoever sent it. A white thread is now, and what has been heard is paler. */
@Composable
internal fun JumboWhere(l: Listening, nav: LookNav) {
    val item = l.playing?.first; val secs = item?.seconds?.coerceAtLeast(1L) ?: 1L
    WhereCloth(l.lib, item?.id, secs.toInt(), if (item == null || l.silentS > 0) -1 else (l.playing!!.second / 15 * 15).toInt(), nav)
}

@Composable
private fun WhereCloth(lib: LibraryStore?, id: String?, seconds: Int, second: Int, nav: LookNav) {
    if (lib == null || id == null) { Jumbo("Where it came from", "Nothing on", "who sends each set shows here", nav.wherePick, "pick a set", talk = "Nothing is on. Where it came from. Who sends each set shows here") { c -> JumboNobody(c) }; return }
    var cloth by remember(id) { mutableStateOf<Cloth?>(null) }; val seen by rememberUpdatedState(inView.current); val flight by rememberUpdatedState(inFlight.current); val own = Ink.accent
    LaunchedEffect(id, own) {
        var mark = -1L
        while (true) {
            if (cloth == null || seen() && !flight()) {
                val whole = withContext(Dispatchers.IO) {
                    val here = lib.file(id).exists(); val f = lib.sourcesFile(id); val m = f.lastModified() * 31 + f.length() + (if (here) 1 else 0)
                    if (m != mark) { val made = clothOf(BlockSources.read(f), seconds, here, own); mark = m; withContext(Dispatchers.Main) { cloth = made } }
                    here
                }
                if (whole) break
            }
            delay(2000)
        }
    }
    val w = cloth; if (w == null) { Jumbo("Where it came from", "One moment", "", { nav.whereFrom(id) }, "see every part") { }; return }
    val says = JumboPlan.sentBy(w.groups.map { it.name to it.blocks }, w.sent, w.whole); fun part(g: SourceGroup) = "${percent(g.blocks.toLong(), w.sent.toLong())} %"
    val from = { g: SourceGroup -> g.name + (g.flag?.let { ", " + countryName(it) } ?: "") }; val rest = w.groups.size - 3
    val kept = if (w.kept > 0 && w.whole && w.sent > 0) "${percent(w.kept.toLong(), (w.kept + w.sent).toLong())} % was here already." else ""
    Jumbo("Where it came from", says.first, says.second, { nav.whereFrom(id) }, "see every part", talk = talk("Where it came from", says, w.groups.take(3).joinToString(", ") { "${from(it)}, ${part(it)}" }, kept.removeSuffix(".")), foot = if (w.groups.isEmpty()) null else ({
        for (g in w.groups.take(if (tight()) 0 else 3)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Canvas(Modifier.size(12.dp)) { drawRoundRect(g.colour, cornerRadius = CornerRadius(3.dp.toPx())) }
            BasicText(from(g), Modifier.weight(1f), Tokens.Text.bodyStrong.style().copy(fontSize = 15.sp), maxLines = 2, overflow = TextOverflow.Ellipsis); BasicText(part(g), style = figure(14f), maxLines = 1)
        }
        val more = listOfNotNull(if (rest > 0) "And $rest more." else null, kept.ifEmpty { null }).joinToString(" "); if (more.isNotEmpty() && !tight()) FootText(more, lines = 2)
    })) { c ->
        val text = rememberTextMeasurer(); val word = figure(13f, GROUND).copy(shadow = null)
        Canvas(Modifier.fillMaxSize()) {
            val top = c.top.toPx() + 8.dp.toPx(); val high = (size.height - c.bottom.toPx() - 6.dp.toPx() - top).coerceAtLeast(20f); val rows = w.rows.ifEmpty { List(THREADS) { floatArrayOf(1f) } }; val t = high / rows.size; val thick = (t - 0.9.dp.toPx()).coerceAtLeast(t * 0.6f)
            val now = if (second < 0) -1f else (second / seconds.toFloat()).coerceIn(0f, 1f); val gap = 1.dp.toPx()
            rows.forEachIndexed { k, part ->
                var x = 0f; val y = top + k * t; val pale = if (now >= 0 && (k + 0.5f) / rows.size < now) 0.42f else 1f
                part.forEachIndexed { g, share -> if (share > 0f) { val wide = share * size.width; drawRect((w.groups.getOrNull(g)?.colour ?: NOBODY).let { it.copy(alpha = it.alpha * pale) }, Offset(x, y), Size((wide - gap).coerceAtLeast(0.5f), thick)); x += wide } }
            }
            if (now >= 0) {
                val y = top + high * now; drawRect(GROUND, Offset(0f, y - 3.5.dp.toPx()), Size(size.width, 7.dp.toPx())); drawRect(Color.White, Offset(0f, y - 1.5.dp.toPx()), Size(size.width, 3.dp.toPx()))
                val m = text.measure("now", word); val b = Size(m.size.width + 14.dp.toPx(), m.size.height + 4.dp.toPx()); val o = Offset(c.start.toPx(), (y - b.height / 2).coerceIn(top, (top + high - b.height).coerceAtLeast(top))); drawRoundRect(Color.White, o, b, CornerRadius(b.height / 2)); drawText(m, topLeft = Offset(o.x + 7.dp.toPx(), o.y + 2.dp.toPx()))
            }
        }
    }
}

/** Off the main thread. Listeners in their own colours, the station in its own; those who sent the most first. */
private fun clothOf(s: BlockSources?, seconds: Int, whole: Boolean, station: Color): Cloth {
    if (s == null) return Cloth(emptyList(), emptyList(), 0, 0, whole)
    val counts = s.counts(); val names = HashMap<String, SourceGroup>()
    for (g in sourceGroups(s, 0)) {
        val by = s.sources.firstOrNull { it.key == g.id }?.nym
        val said = when { g.station -> "The station"; g.blossom -> "A stand-in server"; g.id == "more" -> "Many more listeners"; by == null -> "A listener"; else -> g.name }
        names[g.id] = SourceGroup(g.id, said, g.flag, g.sub, g.idx, g.blocks, g.station, if (g.station) station else if (g.blossom) BLOSSOM else if (g.id == "more") Ink.muted else nymColour(by), g.blossom)
    }
    val groups = names.values.sortedWith(compareByDescending<SourceGroup> { it.blocks }.thenBy { it.id }); val of = IntArray(256); groups.forEachIndexed { i, g -> for (k in g.idx) if (k in 0..255) of[k] = i + 1 }
    val blocks = minOf(s.blocks, (seconds + s.blockSeconds - 1) / s.blockSeconds.coerceAtLeast(1))
    return Cloth(JumboPlan.weave(s.from, blocks, THREADS, groups.size, of), groups, s.blocks - counts[0], counts[0], whole)
}

// -- Your sound: how late, as a gap --

/** What this phone plays through, drawn twice: pale where the sound is sent, bright where it's heard, as far apart as the delay is long. Never starts a test or a sound. */
@Composable
internal fun JumboSound(l: Listening, measure: () -> Unit) {
    val ctx = LocalContext.current; val o = l.out; val art = remember(o.name, o.kind, o.icon) { Pencils.of(ctx, o) }
    SoundGap(if (!o.external) "This phone’s speaker" else if (o.icon.bluetooth && !o.named) PencilPlan.plainName(art) else o.name, art ?: Pencils.PHONE, l.cal, measure)
}

@Composable
private fun SoundGap(name: String, art: String, cal: Calibration, measure: () -> Unit) {
    val says = JumboPlan.sound(cal); val known = cal.source != CalSource.NONE; val on = cal.measuredUtcMs.takeIf { it > 0 && known }?.let { "Measured ${dateOf(ZoneId.systemDefault())(it)}." } ?: ""
    val why = if (known) sentSaid(cal.lagMs).second else "Measure it once, and it plays in step with everyone."
    Jumbo("Your sound", says.first, says.second, measure, "open Calibration", if (known) Ink.text else Ink.warn, talk = talk("Your sound", says, name, why.removeSuffix("."), on.removeSuffix(".")), foot = {
        BasicText(name, style = Tokens.Text.bodyStrong.style().copy(fontSize = 17.sp, shadow = LIFT), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!tight()) FootText(if (LocalBeside.current) on.ifEmpty { why } else listOf(why, on, if (known) "From one line to the next is 50,000 µs." else "").filter { it.isNotEmpty() }.joinToString(" "), lines = 7)
    }) { c ->
        val text = rememberTextMeasurer(); val accent = Ink.accent; val fs = LocalDensity.current.fontScale; val note = figure(12.5f, Ink.textSecondary)
        val span = c.roomWide * 0.5f; val gap = if (known) span * JumboPlan.gapOf(cal.lagMs) else 0.dp; val low = 26.dp * fs
        val side = ((minOf(c.roomWide - gap, c.roomHigh - low - 10.dp).value / 12).toInt() * 12).dp.coerceAtLeast(72.dp)
        val left = c.start + (c.roomWide - side - gap) / 2; val top = c.top + (c.roomHigh - low - side).coerceAtLeast(0.dp) / 2; val late = cal.lagMs >= 0; val sent = if (late) left else left + gap; val heard = if (late) left + gap else left
        Canvas(Modifier.fillMaxSize()) {
            val x0 = (sent + side / 2).toPx(); val x1 = (heard + side / 2).toPx(); val step = span.toPx() / 6; val y = size.height - c.bottom.toPx() - low.toPx()
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = if (known) 0.16f else 0.06f), Color.Transparent), Offset(x1, (top + side / 2).toPx()), side.toPx() * 0.8f), side.toPx() * 0.8f, Offset(x1, (top + side / 2).toPx()))
            if (!known) return@Canvas
            var x = x0 - (x0 / step).toInt() * step; while (x < size.width) { drawLine(Color.White.copy(alpha = 0.07f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx()); x += step }
            val may = (cal.plusMinusMs / JumboPlan.GAP_MS).toFloat() * span.toPx(); drawRect(accent.copy(alpha = 0.13f), Offset(x1 - may, c.top.toPx()), Size(2 * may, y - c.top.toPx()))
            drawLine(Color.White.copy(alpha = 0.4f), Offset(x0, c.top.toPx() + 6.dp.toPx()), Offset(x0, y), 1.2.dp.toPx()); drawLine(accent, Offset(x1, c.top.toPx() + 6.dp.toPx()), Offset(x1, y), 1.8.dp.toPx()); drawLine(accent, Offset(x0, y), Offset(x1, y), 4.dp.toPx(), StrokeCap.Round)
            val a = text.measure("sent", note); val b = text.measure("heard", note.copy(color = accent)); val yy = y + 6.dp.toPx()
            if (abs(x1 - x0) > (a.size.width + b.size.width) / 2 + 8.dp.toPx()) { drawText(a, topLeft = Offset(x0 - a.size.width / 2, yy)); drawText(b, topLeft = Offset(x1 - b.size.width / 2, yy)) }
            else text.measure("sent, and heard", note).let { m -> drawText(m, topLeft = Offset(((x0 + x1 - m.size.width) / 2).coerceIn(0f, (size.width - m.size.width).coerceAtLeast(0f)), yy)) }
        }
        val turning = rememberTurning(art, side)   // one drawing for both, so they turn together
        if (known && gap > 1.dp) PencilFace(turning, side, Ink.text.copy(alpha = 0.36f), Modifier.offset(x = sent, y = top))
        PencilFace(turning, side, if (known) accent else Ink.muted, Modifier.offset(x = heard, y = top))
    }
}
