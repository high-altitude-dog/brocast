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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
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
 * white; the colour is put on as it's shown, so it can follow the station or say who's clicking without drawing again. They stand still: turning them is for the New headphones card (BL-220).
 */
internal object Pencils {
    private var art: Map<String, List<List<PencilStroke>>>? = null
    private var rules: List<PencilPlan.Rule>? = null
    private val done = LruCache<String, Bitmap>(12)

    @Synchronized private fun art(ctx: Context) = art ?: PencilPlan.read(ctx.assets.open("pencils.bin").use { it.readBytes() }).also { art = it }
    @Synchronized private fun rules(ctx: Context) = rules ?: PencilPlan.rules(ctx.assets.open("pencil-rules.txt").use { it.readBytes().decodeToString() }).also { rules = it }

    /** What's connected, as a drawing; null for the phone's own speaker. */
    fun of(ctx: Context, o: AudioOutput): String? = PencilPlan.drawing(rules(ctx), o.name, o.kind, o.icon)

    fun drawn(name: String, view: Int, px: Int): Bitmap? = done.get("$name/$view/$px")
    fun draw(ctx: Context, name: String, view: Int, px: Int): Bitmap? = drawn(name, view, px) ?: (if (name == PHONE) art(ctx)["hold-cup"]?.get(0)?.let(::alone) else art(ctx)[name]?.getOrNull(view))?.let { sketch(it, px) }?.also { done.put("$name/$view/$px", it) }

    /** The phone out of the picture of how to hold one, by itself in the middle. */
    const val PHONE = "phone"
    private fun alone(s: List<PencilStroke>): List<PencilStroke> {
        val x = s.flatMap { k -> k.xy.filterIndexed { i, _ -> i % 2 == 0 } }; val y = s.flatMap { k -> k.xy.filterIndexed { i, _ -> i % 2 == 1 } }
        val big = 0.92f / max(x.max() - x.min(), y.max() - y.min()); val cx = (x.max() + x.min()) / 2; val cy = (y.max() + y.min()) / 2
        return s.map { k -> PencilStroke(k.kind, k.press, FloatArray(k.xy.size) { i -> 0.5f + (k.xy[i] - if (i % 2 == 0) cx else cy) * big }) }
    }

    private val WIDTH = floatArrayOf(2.1f, 1.62f, 1.26f, 1.26f)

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
                    p.strokeWidth = WIDTH[s.kind] * u * (0.55f + 0.45f * e) * b * bold
                    c.drawLine(q[2 * i] + ox, q[2 * i + 1] + oy, q[2 * i + 2] + ox, q[2 * i + 3] + oy, p)
                }
            }
        }
        c.drawRect(0f, 0f, px.toFloat(), px.toFloat(), Paint().apply { shader = BitmapShader(paper, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT); xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        return out
    }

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
