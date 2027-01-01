package org.beachsync.proto.ui.look

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.AudioOutput
import org.beachsync.proto.PencilPlan
import org.beachsync.proto.PencilStroke
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * The pencil drawings (hand-off 98 §3): a line whose weight breathes and lightens at both ends, a second looser line on outlines, and the grain of paper. Drawn once, off the main thread, in
 * white; the colour is put on as it's shown, so it can follow the station or say who's clicking without drawing again. What the sound comes out of turns slowly ([rememberTurning]; user, 31 Dec 2026); the pictures of how to hold things stand still.
 */
/** How wide a line is, by its kind, in a drawing 300 wide. */
private val PENCIL_WIDTH = floatArrayOf(2.1f, 1.62f, 1.26f, 1.26f)

internal object Pencils {
    private var art: Map<String, List<List<PencilStroke>>>? = null
    private var rules: List<PencilPlan.Rule>? = null
    private val done = LruCache<String, Bitmap>(12)

    @Synchronized private fun art(ctx: Context) = art ?: PencilPlan.read(ctx.assets.open("pencils.bin").use { it.readBytes() }).also { art = it }
    @Synchronized private fun rules(ctx: Context) = rules ?: PencilPlan.rules(ctx.assets.open("pencil-rules.txt").use { it.readBytes().decodeToString() }).also { rules = it }

    /** What's connected, as a drawing; null for the phone's own speaker. */
    fun of(ctx: Context, o: AudioOutput): String? = PencilPlan.drawing(rules(ctx), o.name, o.kind, o.icon)

    fun drawn(name: String, view: Int, px: Int): Bitmap? = done.get("$name/$view/$px")
    fun draw(ctx: Context, name: String, view: Int, px: Int): Bitmap? = drawn(name, view, px) ?: (if (name == PHONE) art(ctx)["hold-cup"]?.get(0)?.let(::alone) else art(ctx)[name]?.let { v -> v.getOrNull(if (v.size > 2) PencilPlan.REST else view) })?.let { sketch(it, px) }?.also { done.put("$name/$view/$px", it) }

    /** How many views it takes to come round to the first again, and one of them. */
    fun views(ctx: Context, name: String): Int = if (name == PHONE) 96 else art(ctx)[name]?.size ?: 0
    fun view(ctx: Context, name: String, view: Int): List<PencilStroke> = (if (name == PHONE) PencilPlan.phone(view) else art(ctx)[name]?.getOrNull(view)).orEmpty()

    /** The phone out of the picture of how to hold one, by itself in the middle. */
    const val PHONE = "phone"
    private fun alone(s: List<PencilStroke>): List<PencilStroke> {
        val x = s.flatMap { k -> k.xy.filterIndexed { i, _ -> i % 2 == 0 } }; val y = s.flatMap { k -> k.xy.filterIndexed { i, _ -> i % 2 == 1 } }
        val big = 0.92f / max(x.max() - x.min(), y.max() - y.min()); val cx = (x.max() + x.min()) / 2; val cy = (y.max() + y.min()) / 2
        return s.map { k -> PencilStroke(k.kind, k.press, FloatArray(k.xy.size) { i -> 0.5f + (k.xy[i] - if (i % 2 == 0) cx else cy) * big }) }
    }

    private fun sketch(strokes: List<PencilStroke>, px: Int): Bitmap {
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
        // A small drawing gets a bolder line, or it fades into the dark.
        val u = px / 300f; val bold = (480f / px).coerceIn(1f, 1.7f); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        strokes.forEachIndexed { n, s ->
            var r = (n * 7919L + s.kind * 104729L + 12345L) and MASK
            fun rnd(): Float { r = (r * 1664525L + 1013904223L) and MASK; return (r / 4294967296.0).toFloat() }
            val q = PencilPlan.along(s.xy, px.toFloat()); val m = q.size / 2
            val at = FloatArray(m); for (i in 1 until m) at[i] = at[i - 1] + hypot(q[2 * i] - q[2 * i - 2], q[2 * i + 1] - q[2 * i - 1])
            val long = at[m - 1]; val shut = m > 3 && hypot(q[0] - q[2 * m - 2], q[1] - q[2 * m - 1]) < 0.5f
            for (j in 0 until if (s.kind == 0) 2 else 1) {
                val ph = rnd() * 6.28f; val off = (0.8f + 0.7f * rnd()) * u * j; val a = rnd() * 6.28f; val ox = cos(a) * off; val oy = sin(a) * off
                for (i in 0 until m - 1) {
                    val l = (at[i] + at[i + 1]) / 2; val e = if (shut) 1f else min(1f, (min(l, long - l) + 2 * u) / ((if (s.kind < 2) 14 else 8) * u))
                    var b = 0.82f + 0.18f * sin(l / (23 * u) + ph) * cos(l / (9.7f * u) + ph); if (j > 0) b *= max(0f, 0.5f + 0.5f * sin(l / (31 * u) + ph * 2))
                    p.color = ((min(1f, s.press * (0.35f + 0.65f * e) * b * (if (j > 0) 0.38f else 1f) * bold) * 255).toInt() shl 24) or 0xFFFFFF
                    p.strokeWidth = PENCIL_WIDTH[s.kind] * u * (0.55f + 0.45f * e) * b * bold
                    c.drawLine(q[2 * i] + ox, q[2 * i + 1] + oy, q[2 * i + 2] + ox, q[2 * i + 3] + oy, p)
                }
            }
        }
        c.drawRect(0f, 0f, px.toFloat(), px.toFloat(), Paint().apply { shader = BitmapShader(paper, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT); xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        return out
    }

    /** The paper's grain, [big] times as coarse. */
    fun grain(big: Float): Shader = BitmapShader(paper, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { setLocalMatrix(android.graphics.Matrix().apply { setScale(big, big) }) }

    /** One tile of fine noise, from half to full strength. */
    private val paper: Bitmap by lazy {
        var r = 99L; val v = FloatArray(65536) { r = (r * 1664525L + 1013904223L) and MASK; (r / 4294967296.0).toFloat() }
        val px = IntArray(65536) { i -> val m = (v[i] * 2 + v[(i + 1) % 65536] + v[(i + 256) % 65536]) / 4; ((255 * min(1f, max(0.5f, 0.88f + 0.75f * (m - 0.5f)))).toInt() shl 24) or 0xFFFFFF }
        Bitmap.createBitmap(px, 256, 256, Bitmap.Config.ARGB_8888)
    }
    private const val MASK = 0xFFFFFFFFL
}

/** A drawing by its name in design/assets/bluetooth. [view]: for "hold-…", 0 is the phone and 1 the other thing. It says nothing to TalkBack: the name beside it does. */
@Composable
internal fun Pencil(name: String, size: Dp, tint: Color, modifier: Modifier = Modifier, view: Int = 0) {
    val ctx = LocalContext.current; val px = with(LocalDensity.current) { size.roundToPx() }
    val art by produceState(Pencils.drawn(name, view, px)?.asImageBitmap(), name, view, px) { value = withContext(Dispatchers.Default) { Pencils.draw(ctx, name, view, px)?.asImageBitmap() } }
    Canvas(modifier.size(size)) { art?.let { drawImage(it, colorFilter = ColorFilter.tint(tint)) } }
}

/** Widths, strengths and the paper's grain are as in a drawing of at most this many px, and stretched from there. */
private const val TURN_PX = 440f

/**
 * One view's lines as strips of triangles, in white, ready for the graphics chip: where each corner is, how far the turning takes it in one view, and how strong it is. Four corners across a line, the
 * outer two clear, so that its edges are soft.
 */
internal class PencilInk(val at: FloatArray, val move: FloatArray, val strong: FloatArray, val corners: ShortArray)

/** Two views next to each other. Between them the first is moved on and fades while the second comes from behind and gains, so that their lines lie on each other all the way. */
internal class PencilSpan(val from: PencilInk, val to: PencilInk)

internal fun inkOf(strokes: List<PencilStroke>, side: Float): PencilInk {
    val at = Floats(); val move = Floats(); val strong = Floats(); val corners = Shorts()
    val big = max(1f, side / TURN_PX); val u = side / 300f; val bold = (480f / min(side, TURN_PX)).coerceIn(1f, 1.7f)
    for (s in strokes) {
        val mv = Floats(); val n = s.xy.size / 2; val g = s.move
        val q = PencilPlan.along(s.xy, side) { i, t -> if (g == null) { mv.add(0f); mv.add(0f) } else { val k = min(i + 1, n - 1); for (c in 0..1) mv.add((g[2 * i + c] + (g[2 * k + c] - g[2 * i + c]) * t) * side) } }
        val m = q.size / 2; if (m < 2) continue
        val far = FloatArray(m); for (i in 1 until m) far[i] = far[i - 1] + hypot(q[2 * i] - q[2 * i - 2], q[2 * i + 1] - q[2 * i - 1])
        val long = far[m - 1]; val shut = m > 3 && hypot(q[0] - q[2 * m - 2], q[1] - q[2 * m - 1]) < 0.5f
        for (j in 0 until if (s.kind == 0) 2 else 1) {
            val first = at.size / 2; if (first + 4 * m > 65_000) return PencilInk(at.done(), move.done(), strong.done(), corners.done())
            for (i in 0 until m) {
                // The hand's unevenness belongs to the place on the paper, not to the line, so it doesn't jump from one view to the next.
                val x = q[2 * i]; val y = q[2 * i + 1]; val w = (x * 0.8f + y * 0.6f) / u; val v = (y * 0.8f - x * 0.6f) / u
                val e = if (shut) 1f else min(1f, (min(far[i], long - far[i]) + 2 * u) / ((if (s.kind < 2) 14 else 8) * u))
                var b = 0.82f + 0.18f * sin(w / 23 + s.kind) * cos(v / 17 + s.kind); if (j > 0) b *= max(0f, 0.5f + 0.5f * sin(w / 31 + v / 47))
                val off = 1.15f * u * j; val ox = cos(w / 90 + v / 130) * off; val oy = sin(w / 110 - v / 80) * off
                val p = if (i > 0) i - 1 else if (shut) m - 2 else 0; val k = if (i < m - 1) i + 1 else if (shut) 1 else m - 1
                val dx = q[2 * k] - q[2 * p]; val dy = q[2 * k + 1] - q[2 * p + 1]; val d = hypot(dx, dy).coerceAtLeast(1e-4f); val nx = -dy / d; val ny = dx / d
                val half = PENCIL_WIDTH[s.kind] * u * (0.55f + 0.45f * e) * b * bold / 2; val soft = 0.5f * big; val inner = max(0f, half - soft); val outer = half + soft
                val a = min(1f, s.press * (0.35f + 0.65f * e) * b * (if (j > 0) 0.38f else 1f) * bold) * min(1f, half / soft)
                for (c in 0..3) { val r = when (c) { 0 -> -outer; 1 -> -inner; 2 -> inner; else -> outer }; at.add(x + ox + nx * r); at.add(y + oy + ny * r); move.add(mv[2 * i]); move.add(mv[2 * i + 1]); strong.add(if (c == 1 || c == 2) a * 255 else 0f) }
                if (i > 0) for (c in 0..2) { val o = first + 4 * (i - 1) + c; corners.add(o); corners.add(o + 1); corners.add(o + 4); corners.add(o + 1); corners.add(o + 5); corners.add(o + 4) }
            }
        }
    }
    return PencilInk(at.done(), move.done(), strong.done(), corners.done())
}

private class Floats { private var a = FloatArray(4096); var size = 0; private set
    fun add(v: Float) { if (size == a.size) a = a.copyOf(2 * size); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun done(): FloatArray = a.copyOf(size) }
private class Shorts { private var a = ShortArray(8192); private var size = 0
    fun add(v: Int) { if (size == a.size) a = a.copyOf(2 * size); a[size++] = v.toShort() }
    fun done(): ShortArray = a.copyOf(size) }

/** A thing that turns ([rememberTurning]): the drawing at rest until [span] is there, then how far it is from one view to the next. */
@Stable
internal class Turning(val side: Float) {
    var still by mutableStateOf<ImageBitmap?>(null)
    var span by mutableStateOf<PencilSpan?>(null)
    var at by mutableFloatStateOf(0f)
    private var xy = FloatArray(0); private var tone = IntArray(0)
    private val ink = Paint().apply { color = android.graphics.Color.WHITE; blendMode = android.graphics.BlendMode.PLUS }
    private val grain by lazy { Paint().apply { blendMode = android.graphics.BlendMode.DST_IN; shader = Pencils.grain(max(1f, side / TURN_PX)) } }
    private val tint = Paint().apply { blendMode = android.graphics.BlendMode.SRC_IN }

    fun draw(c: android.graphics.Canvas, s: PencilSpan, color: Int) {
        // In white on a sheet of its own, where the two views add up to one; then the grain, then the colour.
        val sheet = c.saveLayer(0f, 0f, side, side, null)
        view(c, s.from, at, 1 - at); view(c, s.to, at - 1, at)
        c.drawRect(0f, 0f, side, side, grain); tint.color = color; c.drawRect(0f, 0f, side, side, tint)
        c.restoreToCount(sheet)
    }
    private fun view(c: android.graphics.Canvas, k: PencilInk, on: Float, much: Float) {
        if (much <= 0f || k.corners.isEmpty()) return
        val n = k.at.size; if (xy.size < n) { xy = FloatArray(n + n / 4); tone = IntArray(xy.size) }   // Android wants as many colours as numbers
        for (i in 0 until n) xy[i] = k.at[i] + k.move[i] * on
        for (i in 0 until n / 2) tone[i] = ((k.strong[i] * much + 0.5f).toInt() shl 24) or 0xFFFFFF
        c.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, n, xy, 0, null, 0, tone, 0, k.corners, 0, k.corners.size, ink)
    }
}

/**
 * The thing by its name, turning slowly and evenly, to show with [PencilFace]. It moves with every frame of the screen (user, 1 Jan 2027: really smooth): a view's lines are got ready off the main thread
 * eight times a second, and the graphics chip draws them where they are by now. It rests at its usual view with No flashing or reduced motion; it waits while it's out of view, while Home moves and after
 * a gap in the sound.
 */
@Composable
internal fun rememberTurning(name: String, size: Dp): Turning {
    val ctx = LocalContext.current; val px = with(LocalDensity.current) { size.roundToPx() }; val calm = org.beachsync.proto.ui.calm()
    val seen by rememberUpdatedState(org.beachsync.proto.ui.inView.current); val flight by rememberUpdatedState(org.beachsync.proto.ui.inFlight.current)
    val t = remember(name, px) { Turning(px.toFloat()).also { it.still = Pencils.drawn(name, 0, px)?.asImageBitmap() } }
    LaunchedEffect(t, calm) {
        if (t.still == null) t.still = withContext(Dispatchers.Default) { Pencils.draw(ctx, name, 0, px)?.asImageBitmap() }
        val n = withContext(Dispatchers.Default) { Pencils.views(ctx, name) }; if (calm || n < 3) { t.span = null; return@LaunchedEffect }
        suspend fun ink(v: Int) = withContext(Dispatchers.Default) { inkOf(Pencils.view(ctx, name, v % n), px.toFloat()) }
        var view = PencilPlan.REST; val first = ink(view); var next: PencilSpan? = null; var last = 0L
        t.at = 0f; t.span = PencilSpan(first, ink(view + 1))
        fun ahead() { val from = t.span!!.to; val v = view + 2; launch { next = PencilSpan(from, ink(v)) } }
        ahead()
        while (true) {
            if (!seen() || flight() || org.beachsync.proto.MainActivity.session?.gaps?.still == true) { last = 0L; delay(200); continue }
            withFrameNanos { now ->
                var at = t.at + if (last == 0L) 0f else min(now - last, 50_000_000L) / (PencilPlan.VIEW_MS * 1e6f); last = now
                if (at >= 1f) { val s = next; if (s == null) at = 1f else { next = null; at -= 1f; view = (view + 1) % n; t.span = s; ahead() } }
                t.at = at
            }
        }
    }
    return t
}

/** A drawing from [rememberTurning]. It says nothing to TalkBack: the name beside it does. */
@Composable
internal fun PencilFace(art: Turning, size: Dp, tint: Color, modifier: Modifier = Modifier) = Canvas(modifier.size(size)) {
    val s = art.span
    if (s != null) drawIntoCanvas { art.draw(it.nativeCanvas, s, tint.toArgb()) } else art.still?.let { drawImage(it, colorFilter = ColorFilter.tint(tint)) }
}
