package org.beachsync.proto.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.pdf.PdfDocument
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import kotlin.math.roundToInt

/* A design, drawn: DesignPlan.kt says what stands where, this puts it on a picture for another app, a preview, or a page for a printer. All away from the main thread. */

/** One picture, worked out and ready to draw as often as it takes. [foot]: how far down its photo goes, in the sheet's own units. */
internal class Drawing(private val ctx: Context, p: Poster, e: StationEvent, private val d: Design, val on: DesignSheet, tint: Int, private val photo: Bitmap?) {
    private val sans = ctx.resources.getFont(R.font.space_grotesk); private val pens = HashMap<Int, Paint>()
    /** One paint for each weight: a paint that's given a typeface again drops its weight. */
    private fun pen(size: Float, weight: Int) = pens.getOrPut(weight) { Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = sans; fontVariationSettings = "'wght' $weight" } }.apply { textSize = size; letterSpacing = if (size > 90f) -.03f else 0f }
    private val pieces = DesignPlan.lay(p, EventPlan.parts(e.startMs, e.zone), d, on, tint, photo != null) { t, z, w -> pen(z, w).measureText(t) }
    private val code: BitMatrix? = if (pieces.none { it is DesignPiece.Code }) null else QRCodeWriter().encode(p.link, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
    val foot = pieces.firstNotNullOf { it as? DesignPiece.Picture }.foot

    /** [c] is in the sheet's units already: 1080 across. */
    fun draw(c: Canvas) {
        val w = on.w; val h = on.h; val fill = Paint(Paint.ANTI_ALIAS_FLAG); val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        c.save(); c.clipRect(0f, 0f, w, h)
        for (o in pieces) when (o) {
            is DesignPiece.Picture -> {
                c.save(); c.clipRect(0f, 0f, w, o.foot); c.drawColor(o.under)
                if (o.photo && photo != null) { val r = DesignPlan.crop(photo.width, photo.height, w / o.foot, d)
                    c.drawBitmap(photo, Rect(r[0].toInt(), r[1].toInt(), (r[0] + r[2]).roundToInt().coerceAtMost(photo.width), (r[1] + r[3]).roundToInt().coerceAtMost(photo.height)), RectF(0f, 0f, w, o.foot), Paint(Paint.FILTER_BITMAP_FLAG)) }
                o.rings?.let { val k = w / 390f; drawRings(c, k, o.foot - (if (on.kind == DesignKind.STORY) 693f else 647f) * k, it) }
                c.restore()
            }
            is DesignPiece.Shade -> c.drawRect(0f, 0f, w, h, Paint().apply { shader = LinearGradient(0f, 0f, 0f, h, o.stops.map { (DesignPlan.DARK and 0xFFFFFF) or ((it.second * 255).toInt() shl 24) }.toIntArray(), o.stops.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP) })
            is DesignPiece.Fill -> { fill.color = o.colour; c.drawRect(o.l, o.t, o.r, o.b, fill) }
            is DesignPiece.Spot -> { fill.color = o.colour; c.drawCircle(o.x, o.y, o.r, fill) }
            is DesignPiece.Dashes -> { line.color = o.colour; line.strokeWidth = 4f; line.pathEffect = DashPathEffect(floatArrayOf(16f, 14f), 0f); c.drawLine(o.l, o.y, o.r, o.y, line); line.pathEffect = null }
            is DesignPiece.Border -> { line.color = o.colour; line.strokeWidth = 6f; if (on.round) c.drawCircle(w / 2, h / 2, w / 2 - o.inset, line) else c.drawRect(o.inset, o.top, w - o.inset, h - o.foot, line) }
            is DesignPiece.Words -> c.drawText(o.text, o.x, o.y, pen(o.size, o.weight).apply { color = o.colour })
            is DesignPiece.Code -> code?.let { m ->
                fill.color = DesignPlan.WHITE; c.drawRoundRect(o.x, o.y, o.x + o.side, o.y + o.side, 22f, 22f, fill)
                val cell = o.side / (m.width + 8); val black = Paint().apply { color = 0xFF000000.toInt() }
                for (y in 0 until m.height) { var x = 0; while (x < m.width) { if (!m.get(x, y)) { x++; continue }; val from = x; while (x < m.width && m.get(x, y)) x++; c.drawRect(o.x + (4 + from) * cell, o.y + (4 + y) * cell, o.x + (4 + x) * cell, o.y + (5 + y) * cell, black) } }
            }
        }
        c.restore()
    }

    /** [width] pixels across. A round one has nothing in its corners. */
    fun bitmap(width: Int): Bitmap {
        val b = Bitmap.createBitmap(width, (width * on.h / on.w).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); val c = Canvas(b); val k = width / on.w; c.scale(k, k)
        if (on.round) c.clipPath(Path().apply { addCircle(on.w / 2, on.h / 2, on.w / 2, Path.Direction.CW) })
        draw(c); return b
    }
}

/** What goes on a sheet of paper. [size]: of a sticker, in mm. */
internal data class PrintJob(val stickers: Boolean, val paper: Paper, val size: Float, val round: Boolean) { val sheet get() = if (stickers) DesignPlan.sheet(DesignKind.STICKER, round = round) else DesignPlan.sheet(DesignKind.POSTER, paper) }

/** The whole sheet; [mm]: how many of the canvas's units one is. Stickers have a thin line to cut along. */
private fun drawPaper(c: Canvas, job: PrintJob, one: Drawing, mm: Float) {
    c.drawColor(DesignPlan.WHITE)
    if (!job.stickers) { c.save(); val k = job.paper.w * mm / one.on.w; c.scale(k, k); one.draw(c); c.restore(); return }
    val g = DesignPlan.grid(job.paper, job.size); val z = job.size * mm; val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFB0B4B8.toInt(); strokeWidth = .15f * mm }
    for (y in 0 until g.down) for (x in 0 until g.across) {
        c.save(); c.translate((g.x + x * g.step) * mm, (g.y + y * g.step) * mm)
        val edge = Path().apply { if (job.round) addCircle(z / 2, z / 2, z / 2, Path.Direction.CW) else addRect(0f, 0f, z, z, Path.Direction.CW) }
        c.save(); c.clipPath(edge); c.scale(z / one.on.w, z / one.on.w); one.draw(c); c.restore(); c.drawPath(edge, cut); c.restore()
    }
}

/** The event's photo if the design shows it, one pixel in [part] each way; or null. */
private suspend fun photoFor(ctx: Context, e: StationEvent, d: Design, part: Int) = if (d.ground == DesignGround.PHOTO && e.photo > 0) EventStore.photo(ctx, e, part = part) else null

/** The picture for another app, [width] pixels across, or null if it can't be made. */
internal suspend fun designPicture(ctx: Context, e: StationEvent, p: Poster, d: Design, on: DesignSheet, tint: Int, width: Int): Bitmap? {
    val photo = photoFor(ctx, e, d, 1); if (photo == null && d.ground == DesignGround.PHOTO && e.photo > 0) return null
    return withContext(Dispatchers.Default) { runCatching { Drawing(ctx, p, e, d, on, tint, photo).bitmap(width) }.getOrNull() }
}

/** The sheet as it will come out of the printer, small. */
internal suspend fun paperPicture(ctx: Context, e: StationEvent, p: Poster, d: Design, job: PrintJob, tint: Int, width: Int): Bitmap? {
    val photo = photoFor(ctx, e, d, if (job.stickers) 4 else 2)
    return withContext(Dispatchers.Default) { runCatching { val mm = width / job.paper.w; Bitmap.createBitmap(width, (job.paper.h * mm).roundToInt(), Bitmap.Config.ARGB_8888).also { drawPaper(Canvas(it), job, Drawing(ctx, p, e, d, job.sheet, tint, photo), mm) } }.getOrNull() }
}

/** The sheet as a PDF in [AppFile.print]: its words and its code stay sharp at any size. False if it can't be made. */
internal suspend fun writePaper(ctx: Context, e: StationEvent, p: Poster, d: Design, job: PrintJob, tint: Int): Boolean {
    val photo = photoFor(ctx, e, d, 1); if (photo == null && d.ground == DesignGround.PHOTO && e.photo > 0) return false
    return withContext(Dispatchers.IO) { runCatching {
        val mm = 72f / 25.4f; val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder((job.paper.w * mm).roundToInt(), (job.paper.h * mm).roundToInt(), 1).create())
            drawPaper(page.canvas, job, Drawing(ctx, p, e, d, job.sheet, tint, photo), mm); doc.finishPage(page)
            val to = AppFile.print(ctx); val new = java.io.File(to.path + ".new"); new.outputStream().use { doc.writeTo(it) }; new.renameTo(to)
        } finally { doc.close() }
    }.getOrDefault(false) }
}
