package org.beachsync.proto.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.beachsync.proto.EventPlan
import org.beachsync.proto.EventStore
import org.beachsync.proto.OwnStationPlan
import org.beachsync.proto.Poster
import org.beachsync.proto.PosterPlan
import org.beachsync.proto.PosterShape
import org.beachsync.proto.R
import org.beachsync.proto.ShareLook
import org.beachsync.proto.SharePlan
import org.beachsync.proto.StationEvent

/* The sharing tile's pictures: the one it hands to another app, and the two its strips are cut from. All made away from the main thread. drawPoster in Poster.kt is the list page's, another design. */

private const val DARK = 0xFF0A0C0F.toInt()

/** Rings of sound over the sea, as the design drew them on 390 by 844: the middle at 262, 430. */
private fun rings() = Path().apply {
    fillType = Path.FillType.EVEN_ODD
    addCircle(262f, 430f, 15f, Path.Direction.CW)
    for (i in 0 until 11) { val r = 32f + i * 25 + i * i * 1.3f; val t = maxOf(1.4f, 13f - i * 1.2f); addCircle(262f, 430f, r + t / 2, Path.Direction.CW); addCircle(262f, 430f, r - t / 2, Path.Direction.CW) }
}
private fun sea() = Path().apply { for (j in 0 until 15) { val y = 612f + j * 16.5f; val w = 268f - j * 11 + (j % 3) * 46; val x = 262f - w / 2 + (j * 37) % 50 - 25; addRect(x, y, x + w, y + 8.5f - j * .38f, Path.Direction.CW) } }

/** [colour] on what's there already; [scale] and [down] put the drawing's 390 across where it belongs. The rings end where the sea begins. */
private fun drawRings(c: Canvas, scale: Float, down: Float, colour: Int) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
    c.save(); c.translate(0f, down); c.scale(scale, scale)
    c.save(); c.clipRect(-2000f, -2000f, 2390f, 600f); c.drawPath(rings(), p); c.restore()
    c.drawPath(sea(), p); c.restore()
}

/** What the strips are windows onto: [lit] where a post is out, [dark] where it isn't. [photo]: the event's own, else the rings. */
internal class ShareArt(val lit: ImageBitmap, val dark: ImageBitmap, val photo: Boolean)

/** Both, once, as large as the tile. Null if there's no memory for them. */
internal suspend fun shareArt(ctx: Context, e: StationEvent?, w: Int, h: Int, tint: Int): ShareArt? {
    val photo = e?.let { EventStore.photo(ctx, it, part = if (maxOf(w, h) * 2 <= EventPlan.PHOTO_SIDE) 2 else 1) }
    return withContext(Dispatchers.Default) { runCatching {
        fun make(draw: (Canvas) -> Unit) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)); it.prepareToDraw() }.asImageBitmap()
        if (photo != null) {
            val r = OwnStationPlan.crop(photo.width, photo.height, w / h.toFloat(), .5f, .5f); val from = Rect(r[0], r[1], r[0] + r[2], r[1] + r[3]); val to = RectF(0f, 0f, w.toFloat(), h.toFloat())
            val dim = ColorMatrix().apply { setSaturation(.3f); postConcat(ColorMatrix().apply { setScale(.36f, .36f, .36f, 1f) }) }
            ShareArt(make { it.drawColor(DARK); it.drawBitmap(photo, from, to, Paint(Paint.FILTER_BITMAP_FLAG)) }, make { it.drawColor(DARK); it.drawBitmap(photo, from, to, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(dim) }) }, true).also { photo.recycle() }
        } else {
            // The middle of the rings stays in view, also where the tile is low and wide.
            val s = w / 390f; val down = h * (if (h < w * 1.6f) .35f else .51f) - 430f * s
            ShareArt(make { it.drawColor(tint); drawRings(it, s, down, DARK) }, make { it.drawColor(DARK); drawRings(it, s, down, 0xFF20272F.toInt()) }, false)
        }
    }.getOrNull() }
}

/** The picture for another app, [width] pixels across, or null if it can't be made: with the event's photo in its own colours, dark only behind the words, or with rings on the station's colour or in it. */
internal suspend fun sharePicture(ctx: Context, e: StationEvent, p: Poster, shape: PosterShape, look: ShareLook, tint: Int, width: Int): Bitmap? {
    val photo = if (look == ShareLook.PHOTO) EventStore.photo(ctx, e, part = if (width * shape.h / shape.w * 2 <= EventPlan.PHOTO_SIDE) 2 else 1) ?: return null else null
    return withContext(Dispatchers.Default) { runCatching { drawShare(ctx, p, shape, look, tint, photo, width) }.getOrNull() }
}

private fun drawShare(ctx: Context, p: Poster, shape: PosterShape, look: ShareLook, tint: Int, photo: Bitmap?, width: Int): Bitmap {
    val out = Bitmap.createBitmap(width, width * shape.h / shape.w, Bitmap.Config.ARGB_8888); val c = Canvas(out)
    val s = width / shape.w.toFloat(); c.scale(s, s)
    val w = shape.w.toFloat(); val h = shape.h.toFloat(); val story = shape == PosterShape.STORY
    val ground = if (look == ShareLook.COLOUR) tint else DARK; val ink = when (look) { ShareLook.PHOTO -> 0xFFFFFFFF.toInt(); ShareLook.COLOUR -> DARK; ShareLook.RINGS -> 0xFFECEFF2.toInt() }
    val m = if (story) 66f else 50f; val top = if (story) shape.top.toFloat() else 57f; val bottom = h - if (story) shape.foot.toFloat() else 50f; val room = w - 2 * m
    val sans = ctx.resources.getFont(R.font.space_grotesk)
    fun pen(weight: Int) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = sans; fontVariationSettings = "'wght' $weight"; color = ink }
    val large = pen(500).apply { letterSpacing = -.03f }; val plain = pen(500)

    // The words first, so that it's known where they are.
    class Line(val text: String, val size: Float, val at: Float, val pen: Paint)
    val lines = ArrayList<Line>()
    val name = PosterPlan.fit(PosterPlan.big(p), room, if (story) 580f else 440f, 1f, 3, ((if (story) 188 else 142) downTo 56 step 6).map { it.toFloat() }) { t, z -> large.textSize = z; large.measureText(t) }
    var y = top
    for (l in name.lines) { lines.add(Line(l, name.size, y + name.size * .8f, large)); y += name.size }
    y += name.size * .1f
    val z = if (story) 66f else 50f
    fun wide(t: String, size: Float): Float { plain.textSize = size; return plain.measureText(t) }
    val time = "${p.day}, ${p.hour}"; val tz = PosterPlan.shrink(z, 30f, room) { wide(time, it) }
    lines.add(Line(time, tz, y + tz, plain)); y += tz * 1.35f
    if (p.place.isNotBlank()) for (l in PosterPlan.wrap(p.place, room, 3) { wide(it, z) }.first) { lines.add(Line(l, z, y + z, plain)); y += z * 1.35f }
    val fz = if (story) 58f else 46f; var b = bottom
    for (t in listOf(SharePlan.find(p), SharePlan.bring(p))) for (l in PosterPlan.wrap(t, room, 2) { wide(it, fz) }.first.reversed()) { lines.add(Line(l, fz, b - fz * .25f, plain)); b -= fz * 1.35f }

    c.drawColor(ground)
    if (photo != null) {
        val r = OwnStationPlan.crop(photo.width, photo.height, w / h, .5f, .5f)
        c.drawBitmap(photo, Rect(r[0], r[1], r[0] + r[2], r[1] + r[3]), RectF(0f, 0f, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        val shade = SharePlan.shade(y / h, b / h)
        c.drawRect(0f, 0f, w, h, Paint().apply { shader = LinearGradient(0f, 0f, 0f, h, shade.map { (DARK and 0xFFFFFF) or ((it.second * 255).toInt() shl 24) }.toIntArray(), shade.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP) })
    } else {
        val k = w / 390f; drawRings(c, k, h - (if (story) 693f else 647f) * k, if (look == ShareLook.COLOUR) DARK else tint)
        // Each line on a piece of the ground, so that no ring runs through it.
        val under = Paint().apply { color = ground }
        for (l in lines) { l.pen.textSize = l.size; c.drawRect(m, l.at - l.size, m + l.pen.measureText(l.text) + 21f, l.at + l.size * .35f, under) }
    }
    for (l in lines) { l.pen.textSize = l.size; c.drawText(l.text, if (l.pen === large) m - l.size * .03f else m, l.at, l.pen) }
    return out
}
