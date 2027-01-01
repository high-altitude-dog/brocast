package org.beachsync.proto.ui

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp

/*
 * "Time floods in": the drawing ([FloodPlan.kt] has the rules, assets/flood.agsl the ten looks). The graphics chip draws it, in bursts of about three
 * seconds after a reading; between them the level drifts to a stop and nothing is drawn. It reads what the clock code publishes and never touches the
 * sound. It keeps still with No flashing or reduced motion, in Battery Saver, and for a minute after any gap in the sound. Needs Android 13; before
 * that, or if a phone can't compile it, the tiles look as they did.
 */

/** The choices, on this phone. */
object FloodPrefs {
    var look by mutableStateOf(FloodLook.LIQUID); private set
    var speed by mutableStateOf(FloodSpeed.NORMAL); private set
    var onLock by mutableStateOf(true); private set
    private var loaded = false
    /** How often the look's name has shown by itself on a clock tile. */
    var hinted = 0; private set
    /** When a clock tile last asked for a burst, to show what was picked. */
    var asked = 0L; private set
    private var last: FloodLook? = null
    fun show() { asked = SystemClock.elapsedRealtime() }
    fun hint(ctx: Context) { hinted++; p(ctx).edit().putInt("hints", hinted).apply() }
    fun turnOn(ctx: Context) = set(ctx, look = ClockSwipe.back(last))
    val possible get() = Build.VERSION.SDK_INT >= 33 && !FloodShaders.failed
    /** Whether the tiles take the sources' colours at all. */
    val on get() = look != FloodLook.OFF && possible

    private fun p(ctx: Context) = ctx.getSharedPreferences("flood", Context.MODE_PRIVATE)
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        look = FloodLook.entries.firstOrNull { it.name == p(ctx).getString("look", null) } ?: FloodLook.LIQUID
        speed = FloodSpeed.entries.firstOrNull { it.name == p(ctx).getString("speed", null) } ?: FloodSpeed.NORMAL
        onLock = p(ctx).getBoolean("lock", true)
        hinted = p(ctx).getInt("hints", 0)
        last = FloodLook.entries.firstOrNull { it.name == p(ctx).getString("last", null) }
    }
    fun set(ctx: Context, look: FloodLook = this.look, speed: FloodSpeed = this.speed, onLock: Boolean = this.onLock) {
        if (this.look != FloodLook.OFF) { last = this.look; p(ctx).edit().putString("last", this.look.name).apply() }
        this.look = look; this.speed = speed; this.onLock = onLock
        p(ctx).edit().putString("look", look.name).putString("speed", speed.name).putBoolean("lock", onLock).apply()
    }
}

/** Each source's own colour, wherever the flood is on. */
internal fun sourceColour(k: SourceKind) = if (org.beachsync.proto.ui.look.NewLook.on) org.beachsync.proto.ui.look.lookColour(k) else when (k) {
    SourceKind.INTERNET -> Color(Tokens.Colors.gnssGalileo); SourceKind.NEARBY -> Color(Tokens.Colors.gnssBeidou); SourceKind.HOLD -> Ink.warn; SourceKind.SATELLITES -> Color(Tokens.Colors.accent)
}

private val pace = FloodPace()

/** The compiled looks. One that won't compile switches the flood off for good rather than stopping the app. */
object FloodShaders {
    @Volatile var failed = false; private set
    private var source: String? = null

    /** Off the main thread: compiling takes a few ms. */
    @RequiresApi(33)
    fun make(ctx: Context, look: FloodLook): RuntimeShader? = try {
        val s = source ?: ctx.assets.open("flood.agsl").bufferedReader().use { it.readText() }.also { source = it }
        RuntimeShader(s.replace("const int LOOK = 0;", "const int LOOK = ${look.ordinal};"))
    } catch (e: Exception) {
        failed = true
        android.util.Log.w("Brocast", "the clock flood can't be drawn here: ${e.message?.take(300)}")
        null
    }
}

/** Where the clock and the sources are on the page, so that colour comes in from the right side however the tiles are arranged. */
class FloodMap {
    var clock: Flood.Box? = null
    var seen = true
    val sources = arrayOfNulls<Flood.Box>(SourceKind.entries.size)
    private fun box(c: LayoutCoordinates) = c.positionInRoot().let { p -> Flood.Box(p.x, p.y, p.x + c.size.width, p.y + c.size.height) }
    fun clockAt(c: LayoutCoordinates) { clock = box(c); seen = c.boundsInWindow().height > 1f }
    fun sourceAt(k: SourceKind, c: LayoutCoordinates) { sources[k.ordinal] = box(c) }
    companion object { val home = FloodMap() }
}

/** One clock's flood. The driver moves it; drawing reads [frame] and nothing else changes, so a burst never recomposes a tile. */
class FloodRun(val map: FloodMap?, private val round: Boolean) {
    var frame by mutableIntStateOf(0); private set
    /** When each source's box last flashed, ns, and which way its colour left. */
    val flashed = LongArray(SourceKind.entries.size) { -1L }
    var shader by mutableStateOf<Any?>(null)
    /** The look [shader] is, and the last burst asked for that this one has seen to. */
    var shaderLook by mutableStateOf<FloodLook?>(null)
    var answered = 0L
    private var kind = SourceKind.INTERNET
    private var before: SourceKind? = null
    private var began = -1L
    private var fresh = false
    private var inlet = Flood.Inlet(0f, 0f, 0f, -1f)
    private var level = -1f
    private var drift = 0.0
    var rate = 1f
    private var now = System.nanoTime()

    private fun age(from: Long) = if (from < 0) 99f else (now - from) / 1e9f * rate
    val bursting get() = age(began) < Flood.BURST_S + Flood.HEAD_S || flashed.any { age(it) < 0.7f }
    val drifting get() = began >= 0 && age(began) < Flood.DRIFT_S

    fun feed(f: Fed, t: Long) {
        now = t
        flashed[f.kind.ordinal] = t
        if (!f.floods) return
        if (f.fresh) before = kind.takeIf { level >= 0 }
        kind = f.kind; fresh = f.fresh; began = t
        aim()
    }
    private fun aim() { map?.clock.let { c -> inlet = if (c != null) Flood.inlet(c, map!!.sources[kind.ordinal], kind, round) else inlet } }

    /** One step: [dt] s of movement towards [target]. */
    fun step(t: Long, dt: Float, target: Float, lead: SourceKind?) {
        now = t
        if (lead != null && began < 0) kind = lead
        level = if (level < 0) target else level + (target - level) * (1 - exp(-3f * dt))
        if (abs(level - target) < 0.004f) level = target
        val a = age(began)
        drift += dt * rate * (1f - ((a - Flood.BURST_S) / (Flood.DRIFT_S - Flood.BURST_S)).coerceIn(0f, 1f))
        frame++
    }
    /** With nothing moving: straight to where it belongs, and drawn once if that's anywhere new. */
    fun rest(target: Float, lead: SourceKind?) {
        if (lead != null && lead != kind) { kind = lead; began = -1; fresh = false } else if (abs(level - target) < 0.004f) return
        level = target; frame++
    }
    /** Colour leaving a source's box, 0 to 1 along the way out: from, to, and how strong. */
    fun flash(k: SourceKind): Triple<Float, Float, Float>? {
        val e = age(flashed[k.ordinal]); if (e >= 0.62f) return null
        val floods = k == kind && flashed[k.ordinal] == began
        val to = (e / 0.13f).coerceIn(0f, 1f); val from = if (floods) ((e - 0.16f) / 0.4f).coerceIn(0f, 1f) else 0f
        return Triple(from, to, if (floods) 0.85f else 0.4f * (1 - e / 0.62f))
    }
    val way get() = inlet

    @RequiresApi(33)
    fun effect(w: Float, h: Float, dens: Float, cornerDp: Float, ground: Color, rim: Color, mapDens: Float = dens): RenderEffect? {
        val s = shader as? RuntimeShader ?: return null
        if (w < 1 || h < 1) return null
        if (map == null) inlet = Flood.inlet(Flood.Box(0f, 0f, w, h), null, kind, round) else if (began < 0) aim()
        val unit = if (map == null) dens else mapDens   // without a map the way in is worked out in the picture's own pixels
        fun c(name: String, x: Color) = s.setFloatUniform(name, x.red, x.green, x.blue)
        s.setFloatUniform("size", w, h); s.setFloatUniform("dens", dens); s.setFloatUniform("corner", cornerDp)
        s.setFloatUniform("t", (drift % 3600).toFloat()); s.setFloatUniform("age", (age(began) - Flood.HEAD_S).coerceAtMost(60f)); s.setFloatUniform("power", 1f)
        s.setFloatUniform("fresh", if (fresh) 1f else 0f); s.setFloatUniform("level", level.coerceAtLeast(0f)); s.setFloatUniform("hold", if (kind == SourceKind.HOLD) 1f else 0f)
        s.setFloatUniform("inlet", inlet.x / unit, inlet.y / unit); s.setFloatUniform("dir", inlet.dx, inlet.dy)
        c("cur", sourceColour(kind)); c("prv", before?.let(::sourceColour) ?: ground); c("acc", Ink.accent); c("ground", ground); c("rim", rim)
        return RenderEffect.createRuntimeShaderEffect(s, "content")
    }
}

/**
 * The flood for one clock, or null where it can't or mustn't run. [feeds] is asked five times a second (twice on the lock screen) what has happened since;
 * [level] and [lead]: where the colour settles and whose it is. [still]: draw the level, move nothing.
 */
@Composable
internal fun rememberFlood(map: FloodMap?, round: Boolean, fps: Int, lookMs: Long, still: () -> Boolean, lead: () -> SourceKind?, level: () -> Float, feeds: (Long) -> List<Fed>): FloodRun? {
    val ctx = LocalContext.current
    remember { FloodPrefs.load(ctx) }
    if (!FloodPrefs.on) return null
    val look = FloodPrefs.look; val speed = FloodPrefs.speed
    val run = remember(map) { FloodRun(map, round) }
    val calm = remember { reducedMotion(ctx) } || ScreenPrefs.noFlashing
    val stillNow by rememberUpdatedState(still); val leadNow by rememberUpdatedState(lead); val levelNow by rememberUpdatedState(level); val feedsNow by rememberUpdatedState(feeds); val busy by rememberUpdatedState(inFlight.current)
    val seen by rememberUpdatedState(inView.current)
    LaunchedEffect(look) { if (Build.VERSION.SDK_INT >= 33) { run.shader = withContext(Dispatchers.Default) { FloodShaders.make(ctx, look) }; run.shaderLook = look } }
    LaunchedEffect(look, speed, calm) {
        run.rate = speed.rate
        var last = System.nanoTime(); var drawn = last
        while (true) {
            if (busy()) { delay(50); last = System.nanoTime(); continue }   // Home is moving under a finger: the flood waits
            val quiet = calm || stillNow()
            for (f in feedsNow(Session.nowBoot())) if (!quiet) run.feed(f, System.nanoTime())
            // A clock tile asked to show what was picked: one burst, from the one in view, once its look is ready.
            val asked = FloodPrefs.asked
            if (asked != run.answered && run.shaderLook == look) { run.answered = asked; if (!quiet && seen() && SystemClock.elapsedRealtime() - asked < 2_000) run.feed(Fed(leadNow() ?: SourceKind.INTERNET, floods = true, fresh = false), System.nanoTime()) }
            val now = System.nanoTime()
            val shown = map?.seen != false && seen()
            if (quiet || !shown || !(run.bursting || run.drifting)) { pace.rest(); run.rest(levelNow(), leadNow()); delay(lookMs); withFrameNanos { } ; last = System.nanoTime(); continue }
            if (run.bursting) { pace.frame(withFrameNanos { it }); if (System.nanoTime() - drawn < 1_000_000_000L / (if (pace.slow) minOf(fps, 30) else fps) - 3_000_000L) continue } else { pace.rest(); delay(66); withFrameNanos { } }
            drawn = System.nanoTime()
            run.step(drawn, ((drawn - last) / 1e9f).coerceIn(0f, 0.1f), levelNow(), leadNow()); last = drawn
        }
    }
    return if (run.shader == null) null else run
}

/** What the clock code publishes, as feeds, for Home and the lock screen. [gaps]: the run's sound gaps, if one is going. */
@Composable
internal fun rememberClockFlood(map: FloodMap?, round: Boolean, fps: Int, lookMs: Long, gapNs: Long, gaps: SoundGaps?): FloodRun? {
    val ctx = LocalContext.current
    val watch = remember { FloodWatch(gapNs) }
    val at = remember { LongArray(Source.entries.size) }
    val power = remember { ctx.getSystemService(android.os.PowerManager::class.java) }
    return rememberFlood(map, round, fps, lookMs,
        still = { power.isPowerSaveMode || (gaps != null && (gaps.still || (gaps.count > 0 && SystemClock.elapsedRealtime() - gaps.sinceMs < 60_000))) },
        lead = { FlowTime.shown(Session.nowBoot())?.let { Flood.kindOf(it) } },
        level = { Flood.level(FlowTime.fit()?.errAt(Session.nowBoot()) ?: Double.NaN) },
    ) { boot -> for (s in Source.entries) at[s.ordinal] = FlowTime.lastInputBoot(s); watch.look(boot, FlowTime.shown(boot), at) }
}

/**
 * Fills this with the flood, under whatever it holds. [cornerDp] null: a circle. Kept as a picture of its own (the first layer): otherwise the graphics chip works it all out again for every
 * frame in which anything on the screen moves, 25 ms each on a Moto g32 (measured 26 Dec 2026), also while the flood stands still.
 */
internal fun Modifier.flood(run: FloodRun, cornerDp: Float?, ground: Color, rim: Color): Modifier =
    (if (run.map != null) onGloballyPositioned { run.map.clockAt(it) } else this).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.graphicsLayer {
        run.frame
        clip = true
        if (Build.VERSION.SDK_INT >= 33) renderEffect = run.effect(size.width, size.height, density, cornerDp ?: (size.minDimension / 2 / density), ground, rim)?.asComposeRenderEffect()
    }

/**
 * The flood over a whole screen. Worked out at [WIDE]th of the size each way and stretched, which takes the chip no more than the tile does; it is all soft edges, so nobody sees it. It has no
 * words in it: they stand above. [cornerDp] and [rim]: for a card, whose edge has to stay where it is.
 */
@Composable
internal fun WideFlood(run: FloodRun, ground: Color, cornerDp: Float = 0f, rim: Color = ground) = androidx.compose.foundation.layout.BoxWithConstraints((if (run.map != null) Modifier.onGloballyPositioned { run.map.clockAt(it) } else Modifier).fillMaxSize().clip(RoundedCornerShape(cornerDp.dp))) {
    val out = if (cornerDp > 0f) WIDE else WIDE * 1.01f   // a whole screen goes a little over its edge; a card's rim would be lost there
    androidx.compose.foundation.layout.Box(
        Modifier.requiredSize(maxWidth / WIDE, maxHeight / WIDE).align(androidx.compose.ui.Alignment.Center).graphicsLayer { scaleX = out; scaleY = out }.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.graphicsLayer {
            run.frame
            clip = true
            if (Build.VERSION.SDK_INT >= 33) renderEffect = run.effect(size.width, size.height, density / WIDE, cornerDp, ground, rim, density)?.asComposeRenderEffect()
        }.drawBehind { drawRect(Color.Black.copy(alpha = 0.004f)) },   // next to nothing: with nothing at all there is no picture for the flood to work on
    )
}
private const val WIDE = 2.5f

/** A source's box: remembers where it is, and flashes when the source gives a reading, its colour leaving by the side that faces the clock. */
internal fun Modifier.floodSource(run: FloodRun?, map: FloodMap, k: SourceKind, radiusDp: Float): Modifier {
    val at = onGloballyPositioned { map.sourceAt(k, it) }
    if (run == null) return at
    return at.clip(RoundedCornerShape(radiusDp.dp)).drawBehind {
        run.frame
        val (from, to, a) = run.flash(k) ?: return@drawBehind
        val c = sourceColour(k); val w = run.way; val span = to - from; if (span <= 0f) return@drawBehind
        // Along the way the colour heads: up and left run backwards.
        val (p, s) = if (w.dy != 0f) { val y = if (w.dy < 0) 1 - to else from; Offset(0f, y * size.height) to Size(size.width, span * size.height) }
        else { val x = if (w.dx < 0) 1 - to else from; Offset(x * size.width, 0f) to Size(span * size.width, size.height) }
        drawRect(c.copy(alpha = a), p, s)
    }
}

// ---- Settings › Screen › Clock colours ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FloodPage(state: BenchState, back: () -> Unit) {
    Named(NameTag.COLOURS)
    val ctx = LocalContext.current
    remember { FloodPrefs.load(ctx) }
    val tick = rememberTick(1000L).value
    val map = remember { FloodMap() }
    var lead by remember { mutableStateOf(SourceKind.INTERNET) }
    val waiting = remember { ArrayDeque<Fed>() }
    val errMs = when (lead) { SourceKind.INTERNET -> 26.1; SourceKind.NEARBY -> 28.4; SourceKind.HOLD -> 240.0; SourceKind.SATELLITES -> 0.2 }
    val calm = remember { reducedMotion(ctx) } || ScreenPrefs.noFlashing
    val run = rememberFlood(map, false, 60, 60L, { false }, { lead }, { Flood.level(errMs * 1e6) }) { val l = waiting.toList(); waiting.clear(); l }
    fun give(k: SourceKind) { waiting.addLast(Fed(k, true, k != lead)); lead = k }
    Column(
        Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(top = Tokens.Space.screenPaddingTop.dp, start = Tokens.Space.screenPaddingSide.dp, end = Tokens.Space.screenPaddingSide.dp, bottom = Tokens.Space.screenPaddingBottom.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenHeader("Clock colours", back)
        BasicText("Home's clock fills with the colour of whichever source gives it the time. Higher means more exact.", style = Tokens.Text.body.style())
        val shape = RoundedCornerShape(Tokens.Radius.card.dp)
        val look = if (run != null) Modifier.fillMaxWidth().flood(run, Tokens.Radius.card, Ink.surface, Ink.border) else Modifier.fillMaxWidth().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape)
        Column(look.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(6.dp)) {
            val now = remember(tick) { LocalTime.now() }
            BasicText("A TRIAL · SAMPLE FIGURES", style = Tokens.Text.cardLabel.style(Ink.textSecondary))
            BasicText(buildAnnotatedString { append(HHMM.format(now)); withStyle(SpanStyle(color = Ink.accent)) { append(SECS.format(now)) } }, style = Tokens.Text.clock.style().copy(fontSize = 44.sp), maxLines = 1, softWrap = false)
            BasicText("fed by ${lead.label.lowercase()} ±" + fmtMillis(errMs), style = Tokens.Text.valueSmall.style(Ink.text).copy(fontSize = 12.sp))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for (k in listOf(SourceKind.INTERNET, SourceKind.NEARBY, SourceKind.HOLD)) TrialSource(run, map, k, k == lead, Modifier.weight(1f)) { give(k) }
        }
        TrialSource(run, map, SourceKind.SATELLITES, lead == SourceKind.SATELLITES, Modifier.fillMaxWidth()) { give(SourceKind.SATELLITES) }
        val canMove = run != null && !calm
        BasicText("Feed it again", Modifier.heightIn(min = Tokens.Space.touchTarget.dp).border(BorderStroke(Tokens.Stroke.emphasis.dp, Ink.grid), RoundedCornerShape(Tokens.Radius.pill.dp))
            .clickable(canMove, role = Role.Button) { give(lead) }.padding(horizontal = 18.dp).wrapContentHeight(), Tokens.Text.bodyStrong.style(if (canMove) Ink.text else Ink.muted))
        if (!FloodPrefs.possible) BasicText("This phone can't draw these: they need Android 13.", style = Tokens.Text.small.style(Ink.warn))
        else if (calm) BasicText("The colour keeps still while No flashing or reduced motion is on.", style = Tokens.Text.small.style(Ink.textSecondary))
        Card(NameTag.IN_CLOCK_COLOURS_LOOK) {
            BasicText("LOOK", style = Tokens.Text.cardLabel.style())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (l in FloodLook.entries) Pick(l.label, l == FloodPrefs.look) { FloodPrefs.set(ctx, look = l); if (l != FloodLook.OFF) give(lead) }
            }
        }
        Card(NameTag.IN_CLOCK_COLOURS_SPEED) {
            BasicText("SPEED", style = Tokens.Text.cardLabel.style())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (v in FloodSpeed.entries) Pick(v.label, v == FloodPrefs.speed) { FloodPrefs.set(ctx, speed = v); give(lead) }
            }
        }
        Card(NameTag.IN_CLOCK_COLOURS_WHERE) { SwitchRow("On the lock screen too", "The Time dial fills in the same way", FloodPrefs.onLock) { FloodPrefs.set(ctx, onLock = it) } }
        BasicText("On Home, internet time arrives about once a minute. Satellites give a reading every second, and the clock fills for one in ten. It keeps still in Battery Saver, and after any gap in the sound.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

private val HHMM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val SECS = DateTimeFormatter.ofPattern(":ss", Locale.ROOT)

@Composable
private fun TrialSource(run: FloodRun?, map: FloodMap, k: SourceKind, on: Boolean, modifier: Modifier, go: () -> Unit) {
    val c = sourceColour(k); val shape = RoundedCornerShape(12.dp)
    Column(modifier.heightIn(min = 60.dp).background(Ink.surface, shape).floodSource(run, map, k, 12f).border(if (on) 1.5.dp else 1.dp, if (on) c else Ink.border, shape)
        .clickable(role = Role.Button, onClickLabel = "Feed the clock from ${k.label.lowercase()}", onClick = go).padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.spacedBy(2.dp)) {
        BasicText(k.label, style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1)
        BasicText(if (on) "In charge" else "Tap to try", style = Tokens.Text.bodyStrong.style(if (on) c else Ink.text).copy(fontSize = 13.5.sp), maxLines = 1)
    }
}

@Composable
internal fun Pick(text: String, on: Boolean, go: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    BasicText(text, Modifier.heightIn(min = Tokens.Space.touchTarget.dp).background(if (on) Ink.text else Color.Transparent, shape).border(Tokens.Stroke.card.dp, if (on) Ink.text else Ink.grid, shape)
        .clickable(role = Role.RadioButton, onClick = go).semantics { selected = on; contentDescription = text }.padding(horizontal = 14.dp).wrapContentHeight(), Tokens.Text.body.style(if (on) Ink.bg else Ink.text))
}
