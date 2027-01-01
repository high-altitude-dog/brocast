package org.beachsync.proto.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.beachsync.proto.EventPlan
import org.beachsync.proto.EventStore
import org.beachsync.proto.OwnStationPlan
import org.beachsync.proto.StationEvent

/* The two pictures the sharing tile's strips are cut from, made away from the main thread. What it hands to another app is in DesignDraw.kt. */

private const val DARK = 0xFF0A0C0F.toInt()

/** Rings of sound over the sea, as the design drew them on 390 by 844: the middle at 262, 430. */
private fun rings() = Path().apply {
    fillType = Path.FillType.EVEN_ODD
    addCircle(262f, 430f, 15f, Path.Direction.CW)
    for (i in 0 until 11) { val r = 32f + i * 25 + i * i * 1.3f; val t = maxOf(1.4f, 13f - i * 1.2f); addCircle(262f, 430f, r + t / 2, Path.Direction.CW); addCircle(262f, 430f, r - t / 2, Path.Direction.CW) }
}
private fun sea() = Path().apply { for (j in 0 until 15) { val y = 612f + j * 16.5f; val w = 268f - j * 11 + (j % 3) * 46; val x = 262f - w / 2 + (j * 37) % 50 - 25; addRect(x, y, x + w, y + 8.5f - j * .38f, Path.Direction.CW) } }

/** [colour] on what's there already; [scale] and [down] put the drawing's 390 across where it belongs. The rings end where the sea begins. */
internal fun drawRings(c: Canvas, scale: Float, down: Float, colour: Int) {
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
