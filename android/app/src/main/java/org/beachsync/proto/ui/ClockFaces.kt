package org.beachsync.proto.ui

import kotlin.math.roundToInt
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.semantics
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.DisposableEffect
import org.beachsync.proto.OneHint
import org.beachsync.proto.SoundGaps
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.beachsync.proto.ClockFace
import org.beachsync.proto.ClockSwipe
import org.beachsync.proto.FloodLook
import org.beachsync.proto.FloodSpeed
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import org.beachsync.proto.FlowTime
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.Moon
import org.beachsync.proto.Session
import org.beachsync.proto.Sun
import org.beachsync.proto.fmtDuration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sin

/*
 * The faces of the clock tile (user, 26 Dec 2026): swipe it left or right. The colour that floods it stays where it is and the faces glide over it. Up and down is Home's own swipe
 * (SnapHome.kt). A face draws every frame only while it's the one in view, and once a second where nothing may move.
 */

object ClockFaces {
    var chosen by mutableStateOf(ClockFace.DIGITS); private set
    private var loaded = false
    fun load(ctx: Context) { if (loaded) return; loaded = true; val n = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).getString("clockFace", null); chosen = ClockFace.entries.firstOrNull { it.name == n } ?: ClockFace.DIGITS }
    fun set(ctx: Context, f: ClockFace) { if (f == chosen) return; chosen = f; ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putString("clockFace", f.name).apply() }
    fun next(ctx: Context, by: Int) = set(ctx, ClockFace.entries[Math.floorMod(chosen.ordinal + by, ClockFace.entries.size)])
}

/** Whether the screen of Home this is on is the one in view. */
internal val inView = staticCompositionLocalOf<() -> Boolean> { { true } }

/** What a face knows: flowtime at a moment, the zone, how exact, and what feeds it in words and colour. */
internal class ClockFacts(val synced: Boolean, val zone: ZoneId, val errNs: Double, val fed: String, val note: String, val tint: Color, val lib: LibraryStore?, val nowFrom: String?) {
    fun now(): Instant = (if (synced) FlowTime.fit()?.let { Instant.ofEpochSecond(0, it.utcAt(Session.nowBoot())) } else null) ?: Instant.now()
}

private val SHADE = Shadow(Ink.surface, Offset.Zero, 13f)   // over the flood
private fun mono(sp: Float, tint: Color = Ink.text) = Tokens.Text.value.style(tint).copy(fontSize = sp.sp, shadow = SHADE)
private fun small(tint: Color = Ink.textSecondary) = Tokens.Text.small.style(tint).copy(fontSize = 12.sp, shadow = SHADE)
private val HMS = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT); private val HMIN = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** Whether anything on Home is in the middle of a swipe. */
internal val inFlight = staticCompositionLocalOf<() -> Boolean> { { false } }

/**
 * The pager inside the tile. [digits]: the clock as it always was. The tile's own height, or more where Home gives it more. [under]: the flood; it holds the digits, whose letters it
 * colours as it passes, and the other faces glide above it, so a moving hand doesn't have it drawn again.
 * As a whole screen there's no pager: each face is a tile of its own ([ClockScreen]).
 */
@Composable
internal fun ClockPager(f: ClockFacts, dots: Dp = 18.dp, under: Modifier = Modifier, away: (@Composable () -> Unit)? = null, digits: @Composable () -> Unit) {
    val ctx = LocalContext.current; val calm = calm(); val haptic = LocalHapticFeedback.current
    remember { ClockFaces.load(ctx) }
    // The faces go round: after the last comes the first, either way.
    val count = ClockFace.entries.size; fun face(page: Int) = Math.floorMod(page, count)
    val pager = rememberPagerState(ROUNDS * count + ClockFaces.chosen.ordinal) { 2 * ROUNDS * count }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.drop(1).collect { ClockFaces.set(ctx, ClockFace.entries[face(it)]); haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
    LaunchedEffect(ClockFaces.chosen) {
        val by = face(ClockFaces.chosen.ordinal - face(pager.settledPage)).let { if (it > count / 2) it - count else it }
        if (by != 0 && !pager.isScrollInProgress) pager.animateScrollToPage(pager.settledPage + by)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // As high as the digits need at this text size, so the tile stays the same whichever face is on.
        val d = LocalDensity.current; var needs by remember(d.fontScale) { mutableStateOf(164.dp * d.fontScale.coerceIn(1f, 1.5f)) }
        val high = maxOf(minHeight, needs)
        fun turned(n: Int, scope: GraphicsLayerScope) = with(scope) {
            // Each face turns away like the side of a drum.
            val o = pager.currentPage - n + pager.currentPageOffsetFraction; rotationY = (o * 38f).coerceIn(-60f, 60f); cameraDistance = 14f * density; alpha = (1f - abs(o)).coerceIn(0f, 1f); translationX = o * size.width * 0.28f
        }
        // [under] colours the digits as it goes, so it's worked out for every pixel: 80 ms a picture on a Moto g32, which held up the player's lanes (31 Dec 2026). With the digits out of sight, [away] does for a sixth of that.
        val gone by remember(pager) { derivedStateOf { val at = pager.currentPage + pager.currentPageOffsetFraction; abs(at - (at / count).roundToInt() * count) >= 0.99f } }
        val light = away != null && gone
        Box(Modifier.fillMaxWidth().height(high).then(if (light) Modifier.clipToBounds() else under)) {
            if (light) away?.invoke()
            // Beside the pager, so it has to go the pager's way by itself.
            fun home() = ((pager.currentPage + pager.currentPageOffsetFraction) / count).roundToInt() * count   // the nearest page that is the digits
            Box(Modifier.fillMaxWidth().graphicsLayer { val n = home(); if (!calm) turned(n, this); translationX -= (pager.currentPage - n + pager.currentPageOffsetFraction) * size.width }
                .wrapContentHeight(unbounded = true).onSizeChanged { with(d) { val h = it.height.toDp(); if (h > needs || h < needs - 6.dp) needs = h } }) { digits() }
        }
        HorizontalPager(
            pager, Modifier.fillMaxWidth().height(high).semantics { collectionInfo = CollectionInfo(1, count) }, beyondViewportPageCount = 1,
            flingBehavior = PagerDefaults.flingBehavior(pager, PagerSnapDistance.atMost(1), snapAnimationSpec = if (calm) tween(160) else spring(0.72f, 300f), snapPositionalThreshold = 0.25f),
        ) { n ->
            val live = { pager.currentPage == n }
            Box(Modifier.fillMaxSize().then(if (calm) Modifier else Modifier.graphicsLayer { turned(n, this) }), Alignment.CenterStart) { Face(ClockFace.entries[face(n)], f, live, false) }   // the digits are in the flood, below
        }
        Row(Modifier.align(Alignment.TopEnd).padding(top = dots, end = 16.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            for (i in ClockFace.entries.indices) { val on = face(pager.currentPage) == i; val w by animateDpAsState(if (on) 14.dp else 4.dp, if (calm) tween(0) else spring(0.6f, 500f), label = "face"); Box(Modifier.size(w, 4.dp).background(if (on) Ink.text else Ink.text.copy(alpha = 0.3f), RoundedCornerShape(2.dp))) }
        }
    }
}

/** Any face but the digits. */
@Composable
private fun Face(face: ClockFace, f: ClockFacts, live: () -> Boolean, big: Boolean) = when (face) {
    ClockFace.DIGITS -> Unit
    ClockFace.DIAL -> DialFace(f, live, big)
    ClockFace.SKY -> SkyFace(f, big)
    ClockFace.EXACT -> ExactFace(f, live, big)
    ClockFace.WORLD -> WorldFace(f, big)
}

/**
 * One face over the whole screen, as a tile of its own (user, 31 Dec 2026). Only Local time has colour behind it ([ClockSwipe.fills]), and only there do a swipe sideways and a tap do anything. Sideways is the next colour look or the one before, and the clock stays still while the look's name goes with the finger.
 * A tap brings the other Clock colours settings up at the foot; the clock draws itself smaller to stand clear of them. Up and down stays Home's. [ClockSwipe] in FloodPlan.kt decides.
 * [flood]: what fills the screen, under everything. [digits] is given what a screen reader needs, to put on the one node it reads.
 */
@Composable
internal fun ClockScreen(face: ClockFace, f: ClockFacts, room: PaddingValues, flood: FloodRun?, gaps: SoundGaps?, digits: @Composable (SemanticsPropertyReceiver.() -> Unit) -> Unit) {
    val ctx = LocalContext.current; val calm = calm(); val haptic = LocalHapticFeedback.current; val scope = rememberCoroutineScope()
    remember { FloodPrefs.load(ctx) }
    if (!ClockSwipe.fills(face)) {
        Box(Modifier.fillMaxSize().background(Ink.bg).padding(room).padding(horizontal = 6.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}, Alignment.CenterStart) { Face(face, f, { true }, true) }
        return
    }
    val small = LocalSmall.current   // Arrange's small picture: still, and nothing to touch
    val power = remember { ctx.getSystemService(android.os.PowerManager::class.java) }
    val reader = remember { ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java) }
    val possible = FloodPrefs.possible
    // The same test as the flood's own wait after a gap in the sound.
    val gap = gaps != null && (gaps.still || (gaps.count > 0 && SystemClock.elapsedRealtime() - gaps.sinceMs < 60_000))
    val why = ClockSwipe.why(possible, ScreenPrefs.noFlashing, remember { reducedMotion(ctx) }, power.isPowerSaveMode, !f.synced, gap)
    val still by rememberUpdatedState(calm || power.isPowerSaveMode)
    val seen by rememberUpdatedState(inView.current); val flight by rememberUpdatedState(inFlight.current); val under by rememberUpdatedState(flood)
    var wide by remember { mutableIntStateOf(0) }
    var dx by remember { mutableFloatStateOf(0f) }; var gone by remember { mutableFloatStateOf(0f) }; var held by remember { mutableStateOf(false) }
    var said by remember { mutableIntStateOf(0) }; var naming by remember { mutableStateOf(false) }; var hint by remember { mutableStateOf(false) }
    var strip by remember { mutableStateOf(false) }; var touched by remember { mutableIntStateOf(0) }; var stripHigh by remember { mutableIntStateOf(0) }
    var settling by remember { mutableStateOf<Job?>(null) }
    fun turn(by: Int) {
        FloodPrefs.set(ctx, look = ClockSwipe.turned(FloodPrefs.look, by)); FloodPrefs.show(); said++
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    LaunchedEffect(said) { if (said > 0) { naming = true; delay(1_200); naming = false } }
    LaunchedEffect(strip, touched) { if (strip) ClockSwipe.stripMs(reader?.isTouchExplorationEnabled == true)?.let { delay(it); strip = false } }
    // Moving Home takes the strip with it; coming to rest shows the look's name, the first few times.
    val card = LocalClockCard.current; val me = remember { Any() }
    DisposableEffect(Unit) { onDispose { cardHint.free(me) } }
    if (!small) LaunchedEffect(Unit) {
        if (card && !cardHint.claim(me)) return@LaunchedEffect
        snapshotFlow { seen() && !flight() }.collectLatest { rest ->
            hint = false
            if (!rest) { strip = false; naming = false; return@collectLatest }
            delay(300)
            if (FloodPrefs.possible && ClockSwipe.hints(FloodPrefs.hinted)) { FloodPrefs.hint(ctx); hint = true; delay(ClockSwipe.HINT_MS); hint = false }
        }
    }
    val fling = with(LocalDensity.current) { ClockSwipe.FLING_DP_S.dp.toPx() }
    val drag = rememberDraggableState { if (FloodPrefs.possible) { dx += it; gone = if (still) 0f else ClockSwipe.faded(dx, wide.toFloat()) } }
    val touch = if (small) Modifier else Modifier
        .pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.changes.any { it.pressed != it.previousPressed }) touched++ } } }
        .pointerInput(Unit) { detectTapGestures(onLongPress = {}, onTap = { if (!flight()) strip = !strip }) }   // a hold is not a tap: holding the top still arranges Home
        .draggable(drag, Orientation.Horizontal, onDragStarted = { settling?.cancel(); held = true; dx = 0f }, onDragStopped = { v ->
            val by = if (FloodPrefs.possible) ClockSwipe.go(dx, wide.toFloat(), v, fling) else 0
            if (by != 0) turn(by)
            held = false
            settling = scope.launch {
                if (still) { dx = 0f; gone = 0f; return@launch }
                launch { animate(dx, 0f, animationSpec = spring(0.8f, 300f)) { x, _ -> dx = x } }
                // The new colour comes in once it is made.
                if (by != 0) withTimeoutOrNull(600) { snapshotFlow { under?.shaderLook == FloodPrefs.look }.first { it } }
                animate(gone, 0f, animationSpec = tween(260)) { x, _ -> gone = x }
            }
        })
    // Read here, so that a change makes a new block and a screen reader hears of it.
    val now = FloodPrefs.look; val open = strip
    val state: SemanticsPropertyReceiver.() -> Unit = {
        if (!small) {
            stateDescription = "Colour look: ${now.label}"
            customActions = listOfNotNull(
                if (possible) CustomAccessibilityAction("Next look") { turn(1); true } else null, if (possible) CustomAccessibilityAction("Previous look") { turn(-1); true } else null,
                CustomAccessibilityAction(if (open) "Close clock colours" else "Clock colours") { strip = !open; true },
            )
        }
    }
    val up by animateFloatAsState(if (strip) 1f else 0f, if (calm) snap() else tween(200), label = "strip")
    Box(Modifier.fillMaxSize().background(Ink.bg).onSizeChanged { wide = it.width }.then(touch)) {
        if (flood != null) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - gone }) { WideFlood(flood, Ink.bg) }
        // Smaller while the strip is up, so that it never lies over the figures.
        Box(Modifier.fillMaxSize().padding(room).graphicsLayer { val s = (1f - up * stripHigh / size.height.coerceAtLeast(1f)).coerceIn(0.3f, 1f); scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0.5f, 0f) }
            .padding(horizontal = 6.dp, vertical = 12.dp), Alignment.CenterStart) {
            digits(state)
        }
        val dragged = held && dx != 0f && possible
        if (!strip && !small && (dragged || naming || hint)) {
            val look = if (dragged) ClockSwipe.turned(FloodPrefs.look, if (dx < 0) 1 else -1) else FloodPrefs.look
            val large = Tokens.Text.screenTitle.style(Ink.text).copy(shadow = SHADE)
            Row(Modifier.align(Alignment.BottomCenter).padding(room).padding(bottom = 16.dp).graphicsLayer { translationX = if (still) 0f else dx }, Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                if (hint && !dragged && !naming) BasicText("‹", Modifier.clearAndSetSemantics {}, large.copy(color = Ink.textSecondary))
                BasicText(look.label, style = large, maxLines = 1)
                if (hint && !dragged && !naming) BasicText("›", Modifier.clearAndSetSemantics {}, large.copy(color = Ink.textSecondary))
            }
        }
        if (strip && !small) ClockStrip(why, Modifier.align(Alignment.BottomCenter).padding(room).padding(horizontal = 6.dp).onSizeChanged { stripHigh = it.height })
    }
}

/** The other Clock colours settings, on the tile: the same choices as Settings, Screen, Clock colours. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClockStrip(why: String?, modifier: Modifier) {
    val ctx = LocalContext.current; val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Column(modifier.widthIn(max = 480.dp).fillMaxWidth().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape).pointerInput(Unit) { detectTapGestures { } }.padding(12.dp), Arrangement.spacedBy(8.dp)) {
        if (!FloodPrefs.possible) { BasicText(why.orEmpty(), style = Tokens.Text.body.style(Ink.textSecondary)); return@Column }
        val look = FloodPrefs.look
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp)) {
                BasicText(look.label, style = Tokens.Text.bodyStrong.style(), maxLines = 1)
                Row(Modifier.clearAndSetSemantics {}, Arrangement.spacedBy(5.dp)) { for (l in ClockSwipe.ROUND) Box(Modifier.size(6.dp).background(if (l == look) Ink.accent else Ink.grid, CircleShape)) }
            }
            Pick("Off", look == FloodLook.OFF) { FloodPrefs.set(ctx, look = FloodLook.OFF) }
            Pick("On", look != FloodLook.OFF) { if (look == FloodLook.OFF) { FloodPrefs.turnOn(ctx); FloodPrefs.show() } }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in FloodSpeed.entries) Pick(v.label, v == FloodPrefs.speed) { if (v != FloodPrefs.speed) { FloodPrefs.set(ctx, speed = v); FloodPrefs.show() } }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).toggleable(FloodPrefs.onLock, role = androidx.compose.ui.semantics.Role.Switch) { FloodPrefs.set(ctx, onLock = it) }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            BasicText("On the lock screen too", Modifier.weight(1f), Tokens.Text.bodyStrong.style())
            SatellitesSwitch(FloodPrefs.onLock)
        }
        if (why != null) BasicText(why, style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

/** Whether a clock tile is a card among others, where Home gives no whole screens. */
internal val LocalClockCard = staticCompositionLocalOf { false }
private val cardHint = OneHint()

/** Enough that nobody swipes to an end. */
private const val ROUNDS = 1000

/** Redraws every frame while [live] and in view, else once a second. The value is the time since boot in ns. */
@Composable
private fun rememberMoment(live: () -> Boolean, everyMs: Long = 0): State<Long> {
    val at = remember { mutableLongStateOf(Session.nowBoot()) }; val calm = calm(); val seen by rememberUpdatedState(inView.current)
    // The hand waits while the page moves under a finger: one thing at a time, and the swipe stays smooth.
    val busy by rememberUpdatedState(inFlight.current)
    LaunchedEffect(calm, everyMs) { while (true) { if (busy()) { delay(60); continue };  if (live() && seen() && !calm) { if (everyMs > 0) delay(everyMs) else withFrameNanos { } } else delay(1000); at.longValue = Session.nowBoot() } }
    return at
}

/** A dial with a hand that glides, and round it how exact the time is: the wider the arc, the wider the ±. */
@Composable
private fun DialFace(f: ClockFacts, live: () -> Boolean, big: Boolean) {
    val at = rememberMoment(live, 50)   // twenty times a second: the hand moves half a pixel each time, and the phone stays cool
    val k = if (big) 2f else 1f
    @Composable fun Picture(m: Modifier) = Canvas(m) {
            at.value
            val z = f.now().atZone(f.zone); val r = size.minDimension / 2; val c = center; val s = z.second + z.nano / 1e9
            fun on(turn: Double, len: Float) = Offset(c.x + (len * sin(turn * 2 * PI)).toFloat(), c.y - (len * cos(turn * 2 * PI)).toFloat())
            drawCircle(Color.Black.copy(alpha = 0.28f), r)
            for (i in 0 until 60) { val hour = i % 5 == 0; drawLine(Ink.text.copy(alpha = if (hour) 0.9f else 0.3f), on(i / 60.0, r - 3.dp.toPx() * k), on(i / 60.0, r - (if (hour) 10 else 6).dp.toPx() * k), (if (hour) 2f else 1f).dp.toPx() * k, StrokeCap.Round) }
            // 1 ms is a sliver, a second the whole way round.
            if (f.synced && !f.errNs.isNaN()) { val a = ((log10((f.errNs / 1e6).coerceIn(0.05, 1000.0)) + 1.3) / 4.3 * 180).toFloat(); drawArc(f.tint.copy(alpha = 0.75f), (s / 60 * 360 - 90 - a / 2).toFloat(), a, false, Offset(c.x - r + 1.dp.toPx(), c.y - r + 1.dp.toPx()), Size(2 * r - 2.dp.toPx(), 2 * r - 2.dp.toPx()), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)) }
            val m = z.minute + s / 60; val h = z.hour % 12 + m / 60
            drawLine(Ink.text, c, on(h / 12, r * 0.48f), 4.dp.toPx() * k, StrokeCap.Round); drawLine(Ink.text, c, on(m / 60, r * 0.72f), 3.dp.toPx() * k, StrokeCap.Round)
            drawLine(f.tint, on(s / 60 + 0.5, r * 0.16f), on(s / 60, r * 0.84f), 1.6.dp.toPx() * k, StrokeCap.Round); drawCircle(f.tint, 3.5.dp.toPx() * k, c); drawCircle(Ink.bg, 1.4.dp.toPx() * k, c)
    }
    if (big) Column(Modifier.fillMaxSize(), Arrangement.spacedBy(30.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        rememberTick(1000L).value
        Picture(Modifier.weight(1f, fill = false).fillMaxWidth(0.94f).aspectRatio(1f))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(HMIN.withZone(f.zone).format(f.now()), style = mono(64f).copy(lineHeight = 68.sp), maxLines = 1)
            BasicText(f.fed, style = small(Ink.text).copy(fontSize = 15.sp), maxLines = 1); BasicText(f.note, style = small().copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else Row(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        Picture(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            rememberTick(1000L).value
            BasicText(HMIN.withZone(f.zone).format(f.now()), style = mono(30f), maxLines = 1)
            BasicText(f.fed, style = small(Ink.text), maxLines = 2); BasicText(f.note, style = small(), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Today's sun over the horizon, where it is now, and tonight's moon as it looks. Worked out on the phone. */
@Composable
private fun SkyFace(f: ClockFacts, big: Boolean) {
    val k = if (big) 1.7f else 1f; fun note(tint: Color = Ink.textSecondary) = small(tint).let { if (big) it.copy(fontSize = 15.sp) else it }
    val ctx = LocalContext.current; val minute = rememberTick(1000L).value / 60_000_000_000L
    class Sky(val rise: Double, val set: Double, val up: Boolean?, val riseText: String, val setText: String, val lit: Double, val waxing: Boolean, val moon: String)
    val city = rememberCity()
    val sky = remember(minute, f.zone, city) {
        val now = f.now(); val day = now.atZone(f.zone).toLocalDate(); val start = day.atStartOfDay(f.zone).toInstant().toEpochMilli()
        val (lat, lon) = lastPosition(ctx) ?: cityPlace(city); val m = Moon.at(now.toEpochMilli()); val e = ((m.elongation % 360) + 360) % 360
        val name = Moon.phase(start, start + 86_400_000L).words
        fun t(ms: Long) = HMIN.withZone(f.zone).format(Instant.ofEpochMilli(ms))
        when (val d = Sun.day(day.toEpochDay() * 86_400_000L, lat, lon)) {   // counts from UTC midnight of this date, not from ours
            is Sun.Day.Times -> Sky((d.riseMs - start) / 86_400_000.0, (d.setMs - start) / 86_400_000.0, null, t(d.riseMs), t(d.setMs), m.lit, e < 180, name)
            Sun.Day.AlwaysUp -> Sky(0.0, 1.0, true, "", "", m.lit, e < 180, name); Sun.Day.NeverUp -> Sky(0.5, 0.5, false, "", "", m.lit, e < 180, name)
        }
    }
    val z = f.now().atZone(f.zone); val at = (z.toLocalTime().toSecondOfDay()) / 86_400.0; val up = sky.up ?: (at in sky.rise..sky.set)
    val left = when { sky.up == true -> "the sun stays up"; sky.up == false -> "no sun today"; at < sky.rise -> "sunrise in ${span(sky.rise - at)}"; at < sky.set -> "sunset in ${span(sky.set - at)}"; else -> "sun back in ${span(1 - at + sky.rise)}" }
    Box(if (big) Modifier.fillMaxWidth().heightIn(max = 520.dp).fillMaxHeight() else Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (big) Column { BasicText(HMIN.format(z), style = mono(64f).copy(lineHeight = 68.sp)); BasicText(left, style = note(Ink.text), maxLines = 1) }
        else Column { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { BasicText(HMIN.format(z), style = mono(26f)); BasicText(left, style = small(Ink.text), maxLines = 1) } }
        Canvas(Modifier.fillMaxSize()) {
            val y0 = size.height * 0.72f; val amp = size.height * 0.34f; val noon = (sky.rise + sky.set) / 2; val half = (sky.set - sky.rise) / 2; val edge = cos(2 * PI * half)
            // Above the horizon as high as there's room; below it a shallow curve, clear of the times.
            fun y(t: Double): Float { val h = cos(2 * PI * (t - noon)) - edge; return (if (h >= 0) y0 - amp * h / (1 - edge).coerceAtLeast(0.25) else y0 - size.height * 0.1f * h / (1 + edge).coerceAtLeast(0.25)).toFloat() }
            drawLine(Ink.text.copy(alpha = 0.35f), Offset(0f, y0), Offset(size.width, y0), 1.dp.toPx())
            if (half in 0.01..0.49) {
                val path = Path(); var t = 0.0; path.moveTo(0f, y(0.0)); while (t < 1.0) { t += 0.01; path.lineTo((t * size.width).toFloat(), y(t)) }
                drawPath(path, Ink.text.copy(alpha = 0.3f), style = Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))))
                val day = Path(); var d = sky.rise; day.moveTo((d * size.width).toFloat(), y0); while (d < sky.set) { d = min(d + 0.005, sky.set); day.lineTo((d * size.width).toFloat(), y(d)) }
                drawPath(day, SUN, style = Stroke(2.dp.toPx() * k, cap = StrokeCap.Round)); day.close(); drawPath(day, Brush.verticalGradient(listOf(SUN.copy(alpha = 0.28f), Color.Transparent), y0 - amp, y0))
            }
            val p = Offset((at * size.width).toFloat(), if (half in 0.01..0.49) y(at) else if (up) y0 - amp else size.height * 0.9f)
            if (up) { drawCircle(Brush.radialGradient(listOf(SUN.copy(alpha = 0.7f), Color.Transparent), p, 22.dp.toPx() * k), 22.dp.toPx() * k, p); drawCircle(SUN, 6.dp.toPx() * k, p) } else { drawCircle(Ink.bg, 5.dp.toPx() * k, p); drawCircle(SUN, 5.dp.toPx() * k, p, style = Stroke(1.5.dp.toPx() * k)) }
            moon(if (big) Offset(size.width - 34.dp.toPx(), 40.dp.toPx()) else Offset(size.width - 22.dp.toPx(), size.height * 0.44f), if (big) 26.dp.toPx() else 13.dp.toPx(), sky.lit, sky.waxing)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().align(Alignment.BottomStart)) {
            if (sky.riseText.isNotEmpty()) { BasicText("↑ ${sky.riseText}", Modifier.offset(x = (maxWidth * sky.rise.toFloat() - 20.dp).coerceIn(0.dp, maxWidth - 130.dp)), note()); BasicText("↓ ${sky.setText}", Modifier.offset(x = (maxWidth * sky.set.toFloat() - 20.dp).coerceIn(64.dp, maxWidth - 60.dp)), note()) }
        }
        BasicText(sky.moon.lowercase(), if (big) Modifier.align(Alignment.TopEnd).offset(y = 74.dp) else Modifier.align(Alignment.CenterEnd).offset(y = 16.dp), note(), maxLines = 1)
    }
}

private val SUN = Color(0xFFFFC46B)
private fun span(days: Double): String { val m = (days * 1440).toInt(); return if (m >= 60) "${m / 60} h ${"%02d".format(Locale.ROOT, m % 60)}" else "$m min" }

/** The moon with its lit side: right while it grows, as seen from the north. */
private fun DrawScope.moon(c: Offset, r: Float, lit: Double, waxing: Boolean) {
    drawCircle(Color(0xFF2A313B), r, c)
    val p = Path(); val k = (1 - 2 * lit) * r; val side = if (waxing) 1 else -1
    for (i in 0..40) { val a = -PI / 2 + PI * i / 40; val x = c.x + (side * r * cos(a)).toFloat(); val y = c.y + (r * sin(a)).toFloat(); if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }
    for (i in 40 downTo 0) { val a = -PI / 2 + PI * i / 40; p.lineTo(c.x + (side * k * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat()) }
    p.close(); drawPath(p, Color(0xFFE9ECF2))
}

/** The hundredths running, and under them the span this phone knows "now" to be in. */
@Composable
private fun ExactFace(f: ClockFacts, live: () -> Boolean, big: Boolean) {
    val at = rememberMoment(live, 40)
    Column(if (big) Modifier.fillMaxSize() else Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), if (big) Arrangement.spacedBy(34.dp, Alignment.CenterVertically) else Arrangement.SpaceBetween) {
        BasicText("TO THE HUNDREDTH", style = Tokens.Text.cardLabel.style())
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sp = min(if (big) 72f else 40f, maxWidth.value / (11 * 0.62f) / LocalDensity.current.fontScale); at.value; val now = f.now()
            BasicText(buildAnnotatedString { append(HMS.withZone(f.zone).format(now)); withStyle(SpanStyle(color = f.tint)) { append(".%02d".format(Locale.ROOT, now.nano / 10_000_000)) } }, style = Tokens.Text.clock.style(if (f.synced) Ink.text else Ink.muted).copy(fontSize = sp.sp, shadow = SHADE), maxLines = 1, softWrap = false)
        }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Canvas(Modifier.fillMaxWidth().height(if (big) 44.dp else 20.dp)) {
                // 100 ms either way, by how many tens it is, so 0.1 ms still shows.
                val mid = size.width / 2; val y = size.height / 2; fun x(ms: Double) = (mid * (log10(ms.coerceIn(0.1, 1000.0)) + 1) / 4).toFloat()
                drawLine(Ink.text.copy(alpha = 0.3f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                for (ms in listOf(1.0, 10.0, 100.0)) for (d in listOf(-1, 1)) drawLine(Ink.text.copy(alpha = 0.5f), Offset(mid + d * x(ms), y - 4.dp.toPx()), Offset(mid + d * x(ms), y + 4.dp.toPx()), 1.dp.toPx())
                if (!f.errNs.isNaN()) { val w = x(f.errNs / 1e6).coerceAtLeast(2.dp.toPx()); drawLine(f.tint.copy(alpha = 0.65f), Offset(mid - w, y), Offset(mid + w, y), (if (big) 18 else 8).dp.toPx(), StrokeCap.Round) }
                drawLine(Ink.text, Offset(mid, 0f), Offset(mid, size.height), 2.dp.toPx())
            }
            BasicText(if (f.synced && !f.errNs.isNaN()) "now, give or take ${fmtDuration(f.errNs)}, ${f.fed.substringBefore(" ±").substringBefore(", to within")}" else "this phone’s own clock, may be seconds off", style = small(Ink.text).let { if (big) it.copy(fontSize = 15.sp) else it }, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The time where today's artists come from, the one on now first. */
@Composable
private fun WorldFace(f: ClockFacts, big: Boolean) {
    val minute = rememberTick(1000L).value / 1_000_000_000L; val now = f.now()
    val places = remember(f.nowFrom, minute / 30) { val all = onAirFlags(f.lib, now.epochSecond * 1_000_000_000L)?.first.orEmpty(); (listOfNotNull(f.nowFrom) + all).distinct().mapNotNull { c -> zoneOf(c)?.let { c to it } }.take(6) }
    if (big) Column(Modifier.fillMaxSize(), Arrangement.spacedBy(24.dp, Alignment.CenterVertically)) {
        BasicText("WHERE THE ARTISTS ARE", style = Tokens.Text.cardLabel.style())
        if (places.isEmpty()) BasicText("Shows the time at home for today’s artists, once there is a running order.", style = small(Ink.text).copy(fontSize = 15.sp))
        for ((c, z) in places) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
            val t = now.atZone(z); FlagRect(c, 40.dp, 30.dp)
            BasicText(countryName(c) + if (t.hour in 7..18) "" else ", night", Modifier.weight(1f), small(Ink.text).copy(fontSize = 17.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(HMIN.format(t), style = mono(34f, if (c == f.nowFrom) f.tint else Ink.text), maxLines = 1)
        }
    } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.SpaceBetween) {
        BasicText("WHERE THE ARTISTS ARE", style = Tokens.Text.cardLabel.style())
        if (places.isEmpty()) BasicText("Shows the time at home for today’s artists, once there is a running order.", style = small(Ink.text))
        for (row in places.chunked(2)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
            for ((c, z) in row) Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                val t = now.atZone(z); val day = t.hour in 7..18
                FlagRect(c, 20.dp, 15.dp)
                Column(Modifier.weight(1f)) { BasicText(HMIN.format(t), style = mono(17f, if (c == f.nowFrom) f.tint else Ink.text), maxLines = 1); BasicText(countryName(c) + if (day) "" else ", night", style = small().copy(fontSize = 10.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** A country's time: its largest city's where it has several zones. */
private fun zoneOf(code: String): ZoneId? = runCatching {
    ZoneId.of(mapOf("US" to "America/New_York", "CA" to "America/Toronto", "AU" to "Australia/Sydney", "RU" to "Europe/Moscow", "BR" to "America/Sao_Paulo", "MX" to "America/Mexico_City", "ES" to "Europe/Madrid", "PT" to "Europe/Lisbon", "CL" to "America/Santiago", "ID" to "Asia/Jakarta", "KZ" to "Asia/Almaty", "UA" to "Europe/Kyiv", "AR" to "America/Argentina/Buenos_Aires", "NZ" to "Pacific/Auckland", "CN" to "Asia/Shanghai", "DE" to "Europe/Berlin")[code]
        ?: android.icu.util.TimeZone.getAvailableIDs(android.icu.util.TimeZone.SystemTimeZoneType.CANONICAL_LOCATION, code, null).first())
}.getOrNull()
