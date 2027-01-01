package org.beachsync.proto.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.FitPlan
import org.beachsync.proto.FitTile
import org.beachsync.proto.FitWindow
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/*
 * Home as a stack of whole tiles (user, 26 Dec 2026). A short swipe moves it on by as many tiles as the finger passed, a long one by the whole screen, and wherever it stops the gaps and the
 * tiles stretch, tighten or fold so that nothing hangs over the edge. FitPlan.kt decides all that, from how high the tiles turn out to be on this phone at this text size. Once the player
 * has left, it is a line at the foot, so Play and Stop are never a swipe away.
 */

/** Settings › Screen: by screens, or one long list as before. */
object SnapPrefs {
    var on by mutableStateOf(true); private set
    private var loaded = false
    fun load(ctx: Context) { if (loaded) return; loaded = true; on = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).getBoolean("homeScreens", true) }
    fun set(ctx: Context, to: Boolean) { on = to; ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putBoolean("homeScreens", to).apply() }
}

/** How high each tile turned out in each style, in dp, for one width and text size. Kept while the app runs, so Home stands right at once when it's opened again. */
object FitHeights {
    private val seen = mutableStateMapOf<String, Int>()
    internal fun of(key: String, guess: Int): Int = seen[key] ?: guess
    /** Taller counts at once, or something would be cut off. Lower only when it's clearly another tile now: a text that loses its second line for a moment mustn't move Home. */
    internal fun tell(key: String, dp: Int, natural: Boolean) {
        val was = seen[key]
        if (was == null || dp > was + 1 || (natural && dp < was - 20)) seen[key] = dp
    }
}

/** One thing on Home: its [styles] by name, the wanted one first, what each loses, about how high it is until that's known, and [draw]. [top]: a swipe may stop with it at the top. [main]: the player; past it, it becomes a line at the foot. [full]: a screen of its own, from edge to edge; what it draws finds the room between the phone's bars and the player's line in [LocalRoom]. */
internal class HomeUnit(val id: String, val styles: List<String>, val cost: List<Float>, val guess: List<Int>, val grows: Int = 0, val top: Boolean = true, val main: Boolean = false, val holds: (Any) -> Boolean = { false }, val full: Boolean = false, val draw: @Composable (Int) -> Unit)

internal fun heightKey(u: HomeUnit, style: Int, wide: Dp, scale: Float) = "${u.id}|${u.styles[style]}|${(wide.value / 4).roundToInt()}|${(scale * 20).roundToInt()}"

/** Whether everything may be drawn a little smaller or larger to fill the screen: not for someone who picked large text. */
internal fun zoomAt(fontScale: Float) = fontScale <= 1.1f

/** For a tile that fills the screen: what to keep clear of at its edges. Null for any other. */
internal val LocalRoom = compositionLocalOf<PaddingValues?> { null }

/** How much room the player as a line takes at the foot, with a gap above it. */
private fun footKey(scale: Float) = "FOOT|${(scale * 20).roundToInt()}"
internal fun footDp(scale: Float) = FitHeights.of(footKey(scale), (78 * scale).roundToInt()) + 6

/** Every place a swipe on Home can stop, on this phone at this text size. */
internal fun homeWindows(units: List<HomeUnit>, wide: Dp, room: Dp, gap: Dp, scale: Float, foot: Boolean): List<FitWindow> = StopsAsk(units, wide, room, gap, scale, foot).answer()

/** [units] in the order they stand in: a tile that fills the screen waits until the one before it is full. */
internal fun homeOrder(units: List<HomeUnit>, wide: Dp, room: Dp, gap: Dp, scale: Float, foot: Boolean): List<Int> = if (units.none { it.full }) units.indices.toList() else
    FitPlan.order(units.map { u -> FitTile(u.styles.indices.map { z -> FitHeights.of(heightKey(u, z, wide, scale), u.guess[z]) }, u.cost, u.grows, u.top, u.full) }, room.value.toInt(), room.value.toInt() - if (foot) footDp(scale) else 0, gap.value.toInt())

/** What the stops depend on, so that they are worked out again only when one of these changes. */
private data class StopsAsk(val ids: List<String>, val high: List<List<Int>>, val cost: List<List<Float>>, val grows: List<Int>, val tops: List<Boolean>, val full: List<Boolean>, val room: Int, val rest: Int, val main: Int, val gap: Int, val zoom: Boolean) {
    constructor(units: List<HomeUnit>, wide: Dp, room: Dp, gap: Dp, scale: Float, foot: Boolean) : this(units.map { it.id + it.styles }, units.map { u -> u.styles.indices.map { z -> FitHeights.of(heightKey(u, z, wide, scale), u.guess[z]) } },
        units.map { it.cost }, units.map { it.grows }, units.map { it.top }, units.map { it.full }, room.value.toInt(), room.value.toInt() - if (foot) footDp(scale) else 0, units.indexOfFirst { it.main }, gap.value.toInt(), zoomAt(scale))
    fun answer() = FitPlan.windows(high.indices.map { FitTile(high[it], cost[it], grows[it], tops[it], full[it]) }, room, rest, main, gap, zoom)
}

/** Where everything stands at each stop, in px: worked out once per layout, read for every frame. */
internal class Geometry(val y: Array<FloatArray>, val zoom: FloatArray, val foot: FloatArray, val path: FloatArray, val shown: Array<IntArray>, val rows: IntArray,
    /** Where Home goes round: the places at the last stop with the first tiles waiting below, those at the first with the last ones gone above, and how far a finger goes from one to the other. */
    val low: FloatArray = FloatArray(0), val high: FloatArray = FloatArray(0), val round: Float = 0f)

/**
 * The stack of tiles. While a finger moves it, it is between two stops ([at], a stop's number and how far to the next) and every tile is part of the way between its two places, so gaps and
 * sizes breathe with the finger. When it lets go, [at] jumps to where the swipe will end and [off], what each tile is away from there, springs to nothing: everything arrives together.
 */
@Stable
internal class SnapState {
    var windows: List<FitWindow> = emptyList(); var units: List<HomeUnit> = emptyList()
    // A state, so that whatever read it before there was a layout looks again.
    private var geo by mutableStateOf<Geometry?>(null, neverEqualPolicy())
    val at = mutableFloatStateOf(0f)
    /** How much of [off] is left: 1 at the moment of letting go, 0 at rest, below 0 where it swings past. */
    val left = mutableFloatStateOf(0f)
    val pull = mutableFloatStateOf(0f)
    private var off = FloatArray(0); private var offZoom = 0f; private var offFoot = 0f
    private var turned = BooleanArray(0)
    /** How far the finger has it from the top, px; [lost]: the tiles changed under it, so that has to be worked out anew. */
    private var raw = 0f; private var lost = false; private var start = 0; private var job: Job? = null; var held by mutableStateOf(false); private set
    var height = 1f; var calm = false; var tick: () -> Unit = {}
    /** After the last stop comes the first, and before the first the last. On the way there [at] is beyond the last or below 0, and once there it's that stop's own number again. */
    var ring = false

    val near get() = at.floatValue.roundToInt().let { if (ring && windows.isNotEmpty()) Math.floorMod(it, windows.size) else it.coerceIn(0, windows.lastIndex.coerceAtLeast(0)) }
    val moving get() = held || left.floatValue != 0f

    private fun seam(s: Float, last: Int) = if (ring) FitPlan.seam(s, last) else -1f
    /** The two stops [at] is between, and how far it is from the one to the other. */
    private fun lower(s: Float, last: Int) = if (seam(s, last) >= 0f) last else s.toInt().coerceIn(0, last)
    private fun upper(s: Float, last: Int) = if (seam(s, last) >= 0f) 0 else (s.toInt() + 1).coerceIn(0, last)
    private fun part(s: Float, last: Int): Float { val r = seam(s, last); return if (r >= 0f) r else s - s.toInt().coerceIn(0, last) }

    private fun mix(a: FloatArray, s: Float): Float { val r = seam(s, a.lastIndex); if (r >= 0f) return a.last() + (a[0] - a.last()) * r; val i = s.toInt().coerceIn(0, a.lastIndex); val f = s - i; return if (f <= 0f || i == a.lastIndex) a[i] else a[i] + (a[i + 1] - a[i]) * f }

    private fun base(g: Geometry, i: Int, s: Float): Float { val r = seam(s, g.y.lastIndex); if (r >= 0f && i < g.low.size) return g.low[i] + (g.high[i] - g.low[i]) * r; val k = s.toInt().coerceIn(0, g.y.lastIndex); val f = s - k; val a = g.y[k][i]; return if (f <= 0f || k == g.y.lastIndex) a else a + (g.y[k + 1][i] - a) * f }

    /** Where tile [i] is now. Read for each frame, by the layer alone: nothing is measured or composed for it. */
    fun y(i: Int): Float {
        val g = geo ?: return 0f; if (g.y.isEmpty() || i >= g.y[0].size) return 0f
        val s = at.floatValue; val l = left.floatValue; val p = pull.floatValue
        var y = base(g, i, s) + if (i < off.size) off[i] * l else 0f
        if (p != 0f) {
            // Pulled past the end, the gaps open like an accordion: the tile furthest from the end goes furthest.
            val n = near; val r = g.shown[n][i]; val rows = g.rows[n].coerceAtLeast(1)
            y += if (p > 0) p * (if (r < 0) 1f else (r + 1f) / rows) else p * (if (r < 0) 0f else (rows - r).toFloat() / rows)
        }
        return y
    }
    fun zoom(): Float { val g = geo ?: return 1f; return mix(g.zoom, at.floatValue) + offZoom * left.floatValue }
    fun foot(): Float { val g = geo ?: return 0f; return (mix(g.foot, at.floatValue) + offFoot * left.floatValue).coerceIn(0f, 1f) }
    /** A tile that is a line at one stop and whole at the next fades through the change. */
    fun fade(i: Int): Float {
        val w = windows; if (w.isEmpty()) return 1f
        val s = at.floatValue; val k = lower(s, w.lastIndex); val f = part(s, w.lastIndex); val u = upper(s, w.lastIndex)
        if (f > 0f && k != u) { val a = w[k].styleOf(i); val b = w[u].styleOf(i); if (a >= 0 && b >= 0 && a != b) return abs(2 * f - 1).coerceIn(0.15f, 1f) }
        return if (i < turned.size && turned[i]) (1f - abs(left.floatValue)).coerceIn(0.15f, 1f) else 1f
    }
    /** How much of tile [i] counts as in view, for the dots. */
    fun lit(i: Int): Float {
        val w = windows; if (w.isEmpty()) return 0f
        val s = at.floatValue; val k = lower(s, w.lastIndex); val f = part(s, w.lastIndex); val b = w[upper(s, w.lastIndex)]
        return (if (i in w[k].from until w[k].to) 1f - f else 0f) + if (i in b.from until b.to) f else 0f
    }
    /** How much higher tile [i] stands than it need, in dp, by twos. */
    fun more(i: Int): Int { val w = windows; if (w.isEmpty()) return 0; val s = at.floatValue; val f = part(s, w.lastIndex); val a = w[lower(s, w.lastIndex)].moreOf(i); val b = w[upper(s, w.lastIndex)].moreOf(i); return ((a + (b - a) * f) / 2).roundToInt() * 2 }

    /** New places, from the layout. What is on the screen glides there. */
    fun settle(g: Geometry) { geo = g }

    private fun toPx(s: Float): Float { val g = geo ?: return 0f; val last = g.path.lastIndex; return if (seam(s, last) < 0f) mix(g.path, s) else if (s < 0f) s * g.round else g.path[last] + (s - last) * g.round }
    private fun toStop(px: Float): Float { val g = geo ?: return 0f; val p = g.path
        if (ring && g.round > 0f && p.size > 1) { if (px < 0f) return (px / g.round).coerceAtLeast(-1f); if (px > p.last()) return p.lastIndex + ((px - p.last()) / g.round).coerceAtMost(1f) }
        if (px <= 0f || p.size < 2) return 0f; for (i in 0 until p.lastIndex) if (px < (p[i + 1])) return i + (px - p[i]) / (p[i + 1] - p[i]).coerceAtLeast(1f); return p.lastIndex.toFloat() }

    /** From here on [to] is where it stands, and every tile keeps its place on the screen for now. */
    private fun jump(to: Float) {
        val g = geo ?: return; val n = g.y.firstOrNull()?.size ?: return
        val y = FloatArray(n) { y(it) }; val z = zoom(); val f = foot(); val was = near; val w = windows
        at.floatValue = to; pull.floatValue = 0f; left.floatValue = 1f
        off = FloatArray(n) { y[it] - base(g, it, to) }; offZoom = z - mix(g.zoom, to); offFoot = f - mix(g.foot, to)
        turned = BooleanArray(n) { i -> val a = w.getOrNull(was)?.styleOf(i) ?: -1; val b = w.getOrNull(near)?.styleOf(i) ?: -1; a >= 0 && b >= 0 && a != b }
    }

    /** The stop's own number again, after going round: every tile that can be seen stands in the same place by either. */
    private fun arrived() { if (!ring) return; val n = windows.size; val s = at.floatValue; if (s >= n) at.floatValue = s - n else if (s <= -1f) at.floatValue = s + n }

    fun letGo() { held = false }

    fun grab(scope: CoroutineScope) {
        job?.cancel(); held = true
        if (left.floatValue != 0f) {
            // Caught in flight: the finger takes the tile at the top, the others close up in a moment.
            val top = windows.getOrNull(near)?.from ?: 0; val g = geo
            if (g != null && g.y.isNotEmpty()) { val d = y(top) - base(g, top, at.floatValue); jump(toStop(toPx(at.floatValue) - d)) }
            job = scope.launch { animate(1f, 0f, animationSpec = tween(120)) { v, _ -> left.floatValue = v } }
        }
        // Between the ends it counts from the one it is nearer to.
        if (ring) { val n = windows.size; val s = at.floatValue; if (s >= n - 0.5f) at.floatValue = s - n else if (s < -0.5f) at.floatValue = s + n }
        raw = toPx(at.floatValue); lost = false; start = near
    }

    fun drag(d: Float, scope: CoroutineScope) {
        // On a busy phone the first of the movement comes before word that it has begun, and would count from where the last swipe ended (26 Dec 2026).
        if (!held) grab(scope)
        val g = geo ?: return; val more = if (ring) g.round else 0f; val max = (g.path.lastOrNull() ?: return) + more; val min = -more
        if (lost) { lost = false; raw = toPx(at.floatValue) }
        raw -= d; val was = near
        at.floatValue = toStop(raw.coerceIn(min, max)); pull.floatValue = if (raw < min) FitPlan.rubber(min - raw, height * 0.3f) else if (raw > max) -FitPlan.rubber(raw - max, height * 0.3f) else 0f
        if (near != was) tick()
    }

    fun release(v: Float, scope: CoroutineScope) {
        held = false; val g = geo ?: return
        go(if (windows.isEmpty()) 0 else FitPlan.land(windows, g.path, start, raw, -v * 0.16f, height, ring), v, scope)
    }

    /** Springs to stop [to], with the finger's speed [v] in px a second. */
    fun go(to: Int, v: Float, scope: CoroutineScope) {
        job?.cancel(); val was = near; jump(to.toFloat()); if (near != was) tick()
        val top = windows.getOrNull(near)?.from ?: 0; val d = off.getOrElse(top) { 0f }
        val speed = if (abs(d) < 1f) 0f else (v / d).coerceIn(-14f, 14f)
        job = scope.launch { animate(1f, 0f, speed, if (calm) tween(160) else spring(0.78f, 280f, 0.0015f)) { x, _ -> left.floatValue = x }; left.floatValue = 0f; turned = BooleanArray(0); arrived() }
    }

    /** One screen on, or back: for a screen reader. */
    fun step(on: Boolean, scope: CoroutineScope): Boolean {
        val w = windows; if (w.isEmpty()) return false; val n = near
        go(if (ring && on && n == w.lastIndex) w.size else if (ring && !on && n == 0) -1 else if (on) FitPlan.next(w, n) else FitPlan.back(w, n), 0f, scope); return true
    }

    /** The stack was cut another way: a card came, a text grew, a tile was moved. What was at the top stays there, and nothing jumps. */
    fun change(w: List<FitWindow>, u: List<HomeUnit>, scope: CoroutineScope, goes: Boolean = false) {
        val old = units; val was = windows; val stop = near; val here = was.getOrNull(stop); val top = here?.let { old.getOrNull(it.from)?.id }; val y = if (geo == null) emptyMap() else old.indices.associate { old[it].id to y(it) }; val z = zoom(); val f = foot()
        val styles = here?.let { h -> old.indices.associate { old[it].id to h.styleOf(it) } }.orEmpty()
        windows = w; units = u; ring = goes && FitPlan.rings(w)
        if (was.isEmpty() || w.isEmpty()) { at.floatValue = 0f; return }
        val i = u.indexOfFirst { it.id == top }
        val to = if (stop == 0 && here?.from == 0) 0 else w.indexOfLast { it.from <= i && it.shift <= (here?.shift ?: 0) }.coerceAtLeast(0)
        if (held) { at.floatValue = at.floatValue.coerceIn(0f, w.lastIndex.toFloat()); lost = true; start = near; return }
        pending = { g ->
            at.floatValue = to.toFloat()
            off = FloatArray(u.size) { n -> y[u[n].id]?.let { it - g.y[to][n] } ?: 0f }; offZoom = z - g.zoom[to]; offFoot = f - g.foot[to]
            turned = BooleanArray(u.size) { n -> val a = styles[u[n].id]; a != null && a >= 0 && w[to].styleOf(n).let { it >= 0 && it != a } || u[n].id !in y }
            left.floatValue = 1f
            job?.cancel(); job = scope.launch { animate(1f, 0f, animationSpec = if (calm) tween(120) else spring(0.9f, 320f, 0.0015f)) { x, _ -> left.floatValue = x }; left.floatValue = 0f; turned = BooleanArray(0) }
        }
        at.floatValue = to.toFloat()
    }
    private var pending: ((Geometry) -> Unit)? = null
    fun placed() { val g = geo ?: return; pending?.let { pending = null; it(g) } }

    /** The screen with [what] on it. */
    fun goTo(what: Any, scope: CoroutineScope): Boolean {
        val u = units.indexOfFirst { it.holds(what) }; if (u < 0 || windows.isEmpty()) return false
        val to = windows.indexOfFirst { it.from == u }.takeIf { it >= 0 } ?: windows.indexOfFirst { u in it.from until it.to }
        if (to >= 0) go(to, 0f, scope)
        return to >= 0
    }
}

@Composable
internal fun rememberSnapState(): SnapState = remember { SnapState() }

/** [mini]: the player as a line. [pad]: the room the phone's own bars and the sides need. [loop]: after the last tile comes the first. */
@Composable
internal fun SnapHome(state: SnapState, tiles: List<HomeUnit>, pad: PaddingValues, gap: Dp, mini: (@Composable () -> Unit)?, modifier: Modifier = Modifier, loop: Boolean = false) = BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
    val density = LocalDensity.current; val calm = calm(); val haptic = LocalHapticFeedback.current; val scope = rememberCoroutineScope(); val ctx = LocalContext.current
    val sideL = pad.calculateLeftPadding(LayoutDirection.Ltr); val sideR = pad.calculateRightPadding(LayoutDirection.Ltr); val wide = maxWidth - sideL - sideR
    val over = pad.calculateTopPadding(); val under = pad.calculateBottomPadding(); val high = maxHeight
    // Kept for as long as these are the tiles: a text that grows a line mustn't have them change places.
    val order = remember(tiles.map { it.id + it.styles }, wide, high, density.fontScale) { androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { homeOrder(tiles, wide, high - over - under, gap, density.fontScale, mini != null) } }
    val units = order.map { tiles[it] }
    // Worked out once, away from the main thread: a swipe only goes between places already known. At once only where there are other tiles than before.
    val ask = StopsAsk(units, wide, high - over - under, gap, density.fontScale, mini != null)
    var known by remember { mutableStateOf(ask to ask.answer()) }
    if (known.first.ids != ask.ids) known = ask to ask.answer()
    LaunchedEffect(ask) { if (known.first != ask) { while (state.moving) delay(60); val w = withContext(Dispatchers.Default) { ask.answer() }; if (known.first.ids == ask.ids) known = ask to w } }
    val windows = known.second
    val same = windows.map { it.face() } to units.map { it.id }
    remember(same, loop) { state.change(windows, units, scope, loop); 0 }
    state.units = units; state.calm = calm; state.height = with(density) { high.toPx() }; state.tick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    val mainAt = units.indexOfFirst { it.main }
    BackHandler(remember(state) { derivedStateOf { state.at.floatValue > 0.5f } }.value) { state.go(0, 0f, scope) }
    // Once ever: it lifts a little and falls back, so a finger knows there is more.
    LaunchedEffect(windows.size > 1) {
        val p = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE)
        if (windows.size < 2 || calm || p.getBoolean("homeSwipeShown", false)) return@LaunchedEffect
        delay(1500)
        if (state.near == 0 && !state.moving) { p.edit().putBoolean("homeSwipeShown", true).apply(); state.grab(scope); val up = with(density) { 44.dp.toPx() }; var was = 0f; animate(0f, up, animationSpec = tween(260)) { v, _ -> state.drag(was - v, scope); was = v }; state.go(0, 0f, scope); state.letGo() }
    }

    val flight = remember(state) { { state.moving } }
    Layout(
        content = {
            for (i in units.indices) key(units[i].id) {
                val u = units[i]
                // Composed again only when its style changes, not for every step of a swipe.
                val z by remember(state, i, same) { derivedStateOf { val w = state.windows.getOrNull(state.near); val s = w?.styleOf(i) ?: -1; if (s >= 0) s else nearest(state.windows, state.near, i, state.ring) } }
                val sight = remember(state, i, same) { derivedStateOf { state.windows.getOrNull(state.near)?.let { i in it.from until it.to } ?: true } }; val seen = remember(sight) { { sight.value } }
                if (u.full) {
                    // Made when it is one stop away, while everything stands still, and gone again further off: a whole screen is a lot to keep.
                    val close by remember(state, i, same) { derivedStateOf { val n = state.near; val all = state.windows; (n - 1..n + 1).any { k -> all.getOrNull(if (state.ring) Math.floorMod(k, all.size) else k)?.let { i in it.from until it.to } == true } } }
                    val rest = units.drop(i + 1); val below = if (rest.all { !it.top }) rest.sumOf { r -> FitHeights.of(heightKey(r, 0, wide, density.fontScale), r.guess[0]) } else 0
                    val room = PaddingValues(start = sideL, end = sideR, top = over, bottom = under + (below + if (mini != null && i > mainAt) footDp(density.fontScale) else 0).dp)
                    Box(Modifier.layoutId(0), propagateMinConstraints = true) { if (close) CompositionLocalProvider(inView provides seen, inFlight provides flight, LocalRoom provides room) { u.draw(0) } }
                } else Box(Modifier.layoutId(z), propagateMinConstraints = true) { CompositionLocalProvider(inView provides seen, inFlight provides flight) { u.draw(z.coerceAtMost(u.styles.lastIndex)) } }
            }
        },
        modifier = Modifier.fillMaxSize()
            .draggable(rememberDraggableState { state.drag(it, scope) }, Orientation.Vertical, startDragImmediately = state.moving, onDragStarted = { if (!state.held) state.grab(scope) }, onDragStopped = { v -> state.release(v, scope) })
            .semantics {
                verticalScrollAxisRange = ScrollAxisRange({ state.at.floatValue.coerceAtLeast(0f) }, { (if (state.ring) state.windows.size else state.windows.lastIndex.coerceAtLeast(0)).toFloat() })
                scrollBy { _, y -> state.step(y > 0, scope) }
            },
    ) { measurables, c ->
        val wpx = wide.roundToPx(); val n = measurables.size; val w = state.windows
        val now = IntArray(n) { measurables[it].layoutId as Int }; val more = IntArray(n) { if (units[it].grows > 0) state.more(it) else 0 }
        val placed = measurables.mapIndexed { i, m ->
            val u = units[i]; if (u.full) return@mapIndexed m.measure(Constraints.fixed(c.maxWidth, c.maxHeight))
            val z = now[i].coerceAtMost(u.styles.lastIndex); val k = heightKey(u, z, wide, fontScale); val base = FitHeights.of(k, u.guess[z])
            // Never what the others left over: a tile would be squashed and count as low.
            val p = m.measure(Constraints(wpx, wpx, if (more[i] > 0) (base + more[i]).dp.roundToPx() else 0, Constraints.Infinity))
            val dp = ceil(p.height / this.density - 0.01f).toInt()
            if (more[i] == 0) FitHeights.tell(k, dp, true) else if (dp > base + more[i] + 1) FitHeights.tell(k, dp - more[i], false)
            p
        }
        // The height of tile i at stop s: as measured where it has that style now, else as last seen.
        fun h(i: Int, s: FitWindow?): Float {
            val u = units[i]; if (u.full) return c.maxHeight.toFloat(); val z = (s?.styleOf(i) ?: -1).let { if (it >= 0) it else now[i] }.coerceAtMost(u.styles.lastIndex)
            val one = if (z == now[i]) placed[i].height - (more[i].dp.toPx()) else FitHeights.of(heightKey(u, z, wide, fontScale), u.guess[z]).dp.toPx()
            return one.coerceAtLeast(0f) + (s?.moreOf(i) ?: 0).dp.toPx()
        }
        val top = over.toPx(); val full = c.maxHeight.toFloat(); val out = 10.dp.toPx(); val usual = gap.toPx()
        val ys = Array(w.size) { FloatArray(n) }; val shown = Array(w.size) { IntArray(n) { -1 } }; val rows = IntArray(w.size)
        for ((k, s) in w.withIndex()) {
            var y = top - s.shift.dp.toPx(); val g = s.gap.dp.toPx(); var r = 0
            if (s.from < n && units[s.from].full) {
                // It fills the screen, and what belongs at the foot stands on it, above the player's line.
                shown[k][s.from] = r++; var b = full - under.toPx() - if (mini != null && s.from > mainAt) footDp(fontScale).dp.toPx() else 0f
                for (i in s.to.coerceAtMost(n) - 1 downTo s.from + 1) { val t = h(i, s); b -= t; ys[k][i] = b; if (t > 0) shown[k][i] = r++ }
            } else for (i in s.from until s.to.coerceAtMost(n)) { ys[k][i] = y; val t = h(i, s); if (t > 0) { shown[k][i] = r++; y += t * s.zoom + g } }
            rows[k] = r
            // Below the edge of the screen, and above it: whole tiles, waiting.
            y = maxOf(full + out, y); for (i in s.to until n) { ys[k][i] = y; val t = h(i, s); if (t > 0) y += t + usual }
            y = -out; for (i in s.from.coerceAtMost(n) - 1 downTo 0) { val t = h(i, s); y -= t; ys[k][i] = y; if (t > 0) y -= usual }
        }
        val path = FloatArray(w.size); for (k in 1 until w.size) { val j = w[k].from.coerceAtMost(n - 1); path[k] = path[k - 1] + (ys[k - 1][j] - ys[k][j]).coerceAtLeast(24.dp.toPx()) }
        // Round from the last to the first: the first tiles come up from below while the last ones leave above. What stands at neither end stays out of sight.
        val round = full + out; val ring = state.ring && w.size > 1; val a = w.firstOrNull(); val b = w.lastOrNull()
        val low = if (!ring || a == null) FloatArray(0) else FloatArray(n) { if (it in a.from until a.to) ys[0][it] - ys[0][a.from] + round else ys[w.lastIndex][it] }
        val high = if (!ring || a == null || b == null) FloatArray(0) else FloatArray(n) { if (it in a.from until a.to) ys[0][it] else if (it in b.from until b.to) ys[w.lastIndex][it] - round else -3 * full }
        state.settle(Geometry(ys, FloatArray(w.size) { w[it].zoom }, FloatArray(w.size) { if (mini != null && w[it].from > mainAt) 1f else 0f }, path, shown, rows, low, high, if (ring) round else 0f))
        layout(c.maxWidth, c.maxHeight) {
            state.placed(); val x = sideL.roundToPx()
            for (i in 0 until n) placed[i].placeWithLayer(if (units[i].full) 0 else x, 0) {
                translationY = state.y(i); val z = state.zoom(); scaleX = z; scaleY = z; transformOrigin = TransformOrigin(0.5f, 0f); alpha = state.fade(i)
                // For as long as it moves each tile is a finished picture that is only shifted, not drawn again for every frame; at rest it's drawn as usual, sharp.
                compositingStrategy = if (state.moving) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
        }
    }

    // The player as a line, rising as its tile leaves.
    if (mini != null) {
        val shows by remember(state) { derivedStateOf { state.foot() > 0.01f } }
        if (shows) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().graphicsLayer { val o = state.foot(); translationY = (1 - o) * size.height; alpha = o }
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.12f to Ink.bg.copy(alpha = 0.97f), 1f to Ink.bg)).padding(start = sideL, end = sideR, top = 8.dp, bottom = under)) {
            Box(Modifier.fillMaxWidth().onSizeChanged { FitHeights.tell(footKey(density.fontScale), ceil(it.height / density.density - 0.01f).toInt(), true) }.nameTag(org.beachsync.proto.NameTag.PLAYER_LINE)) { mini() }
        }
    }
    // One dot a tile; those in view are lit.
    if (windows.size > 1) {
        val dots = units.indices.filter { units[it].full || units[it].top && FitHeights.of(heightKey(units[it], 0, wide, density.fontScale), units[it].guess[0]) > 0 }
        Canvas(Modifier.align(Alignment.CenterEnd).padding(end = ((sideR - 4.dp) / 2).coerceAtLeast(2.dp)).size(4.dp, (dots.size * 9 - 4).coerceAtLeast(4).dp).clearAndSetSemantics {}) {
            val r = 2.dp.toPx()
            for ((n, i) in dots.withIndex()) { val on = state.lit(i); val y = n * 9.dp.toPx() + r; drawCircle(Ink.muted.copy(alpha = 0.45f), r * 0.8f, Offset(r, y)); if (on > 0f) drawCircle(Ink.accent.copy(alpha = on), r, Offset(r, y)) }
        }
    }
}

/** The style a tile out of view waits in: the one it will come in with. */
private fun nearest(w: List<FitWindow>, at: Int, i: Int, ring: Boolean): Int { for (d in 1..w.size) { for (k in intArrayOf(at + d, at - d)) w.getOrNull(if (ring) Math.floorMod(k, w.size) else k)?.styleOf(i)?.let { if (it >= 0) return it } }; return 0 }
