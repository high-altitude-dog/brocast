package org.beachsync.proto.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.beachsync.proto.AppFile
import org.beachsync.proto.EventPlan
import org.beachsync.proto.OwnStation
import org.beachsync.proto.OwnStationPlan
import org.beachsync.proto.Pic
import org.beachsync.proto.Poster
import org.beachsync.proto.PosterLook
import org.beachsync.proto.PosterPlan
import org.beachsync.proto.PosterShape
import org.beachsync.proto.R
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin


private const val DARK = 0xFF0A0C10.toInt()
private const val M = 72f   // the poster's margins, in its own pixels: 1080 across

/** One poster, [width] pixels across. Any thread but the audio's. [photo] without a [pic] is the event's own: its middle, under a shade that follows the words. */
internal fun drawPoster(ctx: Context, p: Poster, look: PosterLook, shape: PosterShape, tint: Int, photo: Bitmap?, pic: Pic?, width: Int): Bitmap {
    val out = Bitmap.createBitmap(width, width * shape.h / shape.w, Bitmap.Config.ARGB_8888)
    val c = Canvas(out); val s = width / shape.w.toFloat(); c.scale(s, s)
    val w = shape.w.toFloat(); val h = shape.h.toFloat(); val top = shape.top.toFloat(); val bottom = h - shape.foot
    val onColour = look == PosterLook.COLOUR
    val ink = if (onColour) DARK else 0xFFFFFFFF.toInt(); val dim = (ink and 0xFFFFFF) or ((if (onColour) 0xC8 else 0xCC) shl 24); val mark = if (onColour) DARK else tint
    val fill = Paint(Paint.ANTI_ALIAS_FLAG); val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    fun soft(colour: Int, a: Float) = (colour and 0xFFFFFF) or ((a * 255).toInt().coerceIn(0, 255) shl 24)

    // What's behind it.
    val event = look == PosterLook.PHOTO && photo != null && pic == null
    if (!event) c.drawColor(if (onColour) tint else DARK)
    if (event) Unit   // put under the words at the end, when it's known where they are
    else if (look == PosterLook.PHOTO && photo != null) {
        val r = OwnStationPlan.crop(photo.width, photo.height, w / h, pic?.x ?: 0.5f, pic?.y ?: 0.5f)
        c.drawBitmap(photo, Rect(r[0], r[1], r[0] + r[2], r[1] + r[3]), RectF(0f, 0f, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        fill.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(soft(DARK, .62f), soft(DARK, .12f), soft(DARK, .30f), soft(DARK, .86f), soft(DARK, .96f)), floatArrayOf(0f, .16f, .34f, .62f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, fill); fill.shader = null
    } else {
        // One sound going out over everyone: rings, and the phones that stand on them.
        val cx = w * .74f; val cy = top + 250f
        if (!onColour) { fill.shader = RadialGradient(cx, cy, 760f, intArrayOf(soft(tint, .42f), soft(tint, .10f), soft(tint, 0f)), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, h, fill); fill.shader = null }
        val far = hypot(w, h)
        var r = 74f; var n = 0
        while (r < far) {
            val a = (1f - r / (h * .82f)).coerceAtLeast(0f); if (a <= 0f) break
            line.color = soft(if (onColour) DARK else tint, a * a * (if (onColour) .34f else .75f)); line.strokeWidth = 3f + 5f * a
            c.drawCircle(cx, cy, r, line)
            if (n > 0) for (k in 0 until n + 2) {
                val t = (k * 2.399963f + n * .9f).toDouble(); val x = cx + r * cos(t).toFloat(); val y = cy + r * sin(t).toFloat()
                if (y > h * .5f) continue   // the words are there
                fill.color = soft(if (onColour) DARK else 0xFFFFFFFF.toInt(), a * (if (onColour) .8f else .9f)); c.drawCircle(x, y, 5f + 4f * a, fill)
            }
            r += 62f + 9f * n; n++
        }
        fill.color = if (onColour) DARK else 0xFFFFFFFF.toInt(); c.drawCircle(cx, cy, 20f, fill)
    }

    val sans = ctx.resources.getFont(R.font.space_grotesk); val mono = ctx.resources.getFont(R.font.jetbrains_mono)
    // One paint for each weight: a paint that's given a typeface again drops its weight, and won't take the same one twice.
    val paints = HashMap<Int, Paint>()
    fun set(size: Float, weight: Int, colour: Int, fixed: Boolean = false, spread: Float = 0f): Paint =
        paints.getOrPut(if (fixed) -weight else weight) { Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = if (fixed) mono else sans; fontVariationSettings = "'wght' $weight" } }
            .apply { textSize = size; color = colour; letterSpacing = spread }

    // Whose it is.
    line.color = mark; line.strokeWidth = 5f; c.drawCircle(M + 19f, top + 19f, 17f, line); fill.color = mark; c.drawCircle(M + 19f, top + 19f, 6.5f, fill)
    c.drawText("BROCAST", M + 56f, top + 30f, set(31f, 700, ink, spread = .2f))

    // The way in, at the foot: the code, and three steps beside it.
    val code = runCatching { QRCodeWriter().encode(p.link, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)) }.getOrNull()
    val cell = 6f; val card = (code?.width ?: 37) * cell + 8 * cell
    val foot = bottom - card
    if (code != null) {
        fill.color = 0xFFFFFFFF.toInt(); c.drawRoundRect(w - M - card, foot, w - M, bottom, 22f, 22f, fill)
        fill.color = 0xFF000000.toInt(); fill.isAntiAlias = false
        for (y in 0 until code.height) for (x in 0 until code.width) if (code.get(x, y)) { val l = w - M - card + 4 * cell + x * cell; val t = foot + 4 * cell + y * cell; c.drawRect(l, t, l + cell, t + cell, fill) }
        fill.isAntiAlias = true
    }
    val wide = w - 2 * M - card - 52f
    val size = 30f; val lead = 37f
    fun lines(t: String) = PosterPlan.wrap(t, wide - 46f, 2) { set(size, 500, ink).measureText(it) }
    val two = lines(PosterPlan.steps(p)[1]); val steps = PosterPlan.steps(p, two.second && two.first.none { it.endsWith("…") }).map { lines(it).first }
    var y = foot + (card - (steps.sumOf { it.size } * lead + 30f + 2 * 13f)) / 2 + 27f
    steps.forEachIndexed { i, ls ->
        c.drawText("${i + 1}", M, y, set(size, 700, mark, fixed = true))
        for (l in ls) { c.drawText(l, M + 46f, y, set(size, 500, ink)); y += lead }
        if (i == 0) { c.drawText(PosterPlan.APP, M + 46f, y - 4f, set(21.5f, 500, dim, fixed = true)); y += 30f }
        y += 13f
    }

    // What to bring.
    val rule = foot - 40f
    fill.color = soft(ink, .22f); c.drawRect(M, rule - 1f, w - M, rule + 1f, fill)
    val things = PosterPlan.things(p); val icon = 54f
    var ts = 32f
    fun widthOf() = things.sumOf { (icon + 16f + set(ts, 500, ink).measureText(it)).toDouble() }.toFloat() + 38f * (things.size - 1)
    while (widthOf() > w - 2 * M && ts > 20f) ts -= 1f
    val mid = rule - 40f - icon / 2; var x = M
    line.color = mark; line.strokeWidth = 4.5f
    for (t in things) {
        c.save(); c.translate(x, mid - icon / 2); thing(c, if ("phone" == t.takeLast(5)) 0 else if (t == "headphones") 1 else 2, icon, line, fill, mark); c.restore()
        x += icon + 16f; val say = set(ts, 500, ink); c.drawText(t, x, mid + ts * .35f, say); x += say.measureText(t) + 38f
    }

    // When and where, the name over them, as large as it goes.
    var base = mid - icon / 2 - 46f
    if (p.place.isNotBlank()) {
        val place = PosterPlan.fit(p.place, w - 2 * M, 130f, 1.16f, 2, listOf(50f, 44f, 38f)) { t, z -> set(z, 500, ink).measureText(t) }
        for (l in place.lines.reversed()) { c.drawText(l, M, base, set(place.size, 500, ink)); base -= place.size * 1.16f }
        base -= 8f
    }
    val say = "${p.day}  ${p.hour}"
    val at = set(PosterPlan.shrink(60f, 30f, w - 2 * M) { z -> set(z, 700, mark).measureText(say) }, 700, mark); c.drawText(say, M, base, at)
    val time = base - 50f
    base -= 60f + 36f
    val under = PosterPlan.under(p)
    if (under.isNotBlank()) {
        val said = PosterPlan.wrap(under, w - 2 * M, 2) { set(36f, 400, dim).measureText(it) }.first
        for (l in said.reversed()) { c.drawText(l, M, base, set(36f, 400, dim)); base -= 45f }
        base -= 16f
    }
    val room = base - (top + 90f)
    val name = PosterPlan.fit(PosterPlan.big(p), w - 2 * M, room, .96f, 3, (232 downTo 64 step 6).map { it.toFloat() }) { t, z -> set(z, 700, ink, spread = -.045f).measureText(t) }
    var b = base - name.size * .06f
    for (l in name.lines.reversed()) { c.drawText(l, M - name.size * .025f, b, set(name.size, 700, ink, spread = -.045f)); b -= name.size * .96f }
    if (event && photo != null) {
        val under = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.DST_OVER }
        val shade = PosterPlan.shade((top + 40f) / h, (b + name.size * .2f) / h, time / h, rule / h)
        under.shader = LinearGradient(0f, 0f, 0f, h, shade.map { soft(DARK, it.second) }.toIntArray(), shade.map { it.first }.toFloatArray(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, under); under.shader = null
        val r = OwnStationPlan.crop(photo.width, photo.height, w / h, 0.5f, 0.5f)
        c.drawBitmap(photo, Rect(r[0], r[1], r[0] + r[2], r[1] + r[3]), RectF(0f, 0f, w, h), under)
    }
    return out
}

/** A phone, headphones or a small speaker, in thin lines, [z] on a side. */
private fun thing(c: Canvas, which: Int, z: Float, line: Paint, fill: Paint, colour: Int) {
    val u = z / 24f; fill.color = colour
    when (which) {
        0 -> { c.drawRoundRect(6.5f * u, 1.5f * u, 17.5f * u, 22.5f * u, 2.6f * u, 2.6f * u, line); c.drawLine(10.6f * u, 19.3f * u, 13.4f * u, 19.3f * u, line) }
        1 -> {
            c.drawPath(Path().apply { moveTo(3 * u, 16 * u); lineTo(3 * u, 12.5f * u); cubicTo(3 * u, 0f, 21 * u, 0f, 21 * u, 12.5f * u); lineTo(21 * u, 16 * u) }, line)
            c.drawRoundRect(2.2f * u, 14 * u, 7 * u, 22 * u, 2 * u, 2 * u, fill); c.drawRoundRect(17 * u, 14 * u, 21.8f * u, 22 * u, 2 * u, 2 * u, fill)
        }
        else -> { c.drawRoundRect(4.5f * u, 1.5f * u, 19.5f * u, 22.5f * u, 3 * u, 3 * u, line); c.drawCircle(12 * u, 7 * u, 1.9f * u, fill); c.drawCircle(12 * u, 15 * u, 4.2f * u, line) }
    }
}

/** Every look on offer. [photo]: the event has one. Another station's photos aren't the listener's to post. */
internal fun pictureLooks(ctx: Context, own: Boolean, photo: Boolean): List<Pair<PosterLook, Int>> {
    if (!own) return PosterPlan.looks(photo, emptyList())
    // The same photo on two sets is one look.
    val pics = (listOf(0) + OwnStation.sets.map { it.no }).filter { OwnStation.picOf(it) != null }.distinctBy { OwnStation.pictureFile(ctx, it).length() }
    return PosterPlan.looks(photo, pics)
}

/** The poster as it will be, in the middle, with the next ones at the sides. [mine]: the event's photo. */
@Composable
internal fun PicturePreview(pager: androidx.compose.foundation.pager.PagerState, all: List<Pair<PosterLook, Int>>, p: Poster, tint: Int, shape: PosterShape, mine: androidx.compose.ui.graphics.ImageBitmap?) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val ctx = LocalContext.current
    val high = if (shape == PosterShape.STORY) 480.dp else 400.dp; val wide = high * shape.w / shape.h; val side = ((maxWidth - wide) / 2).coerceAtLeast(0.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HorizontalPager(pager, Modifier.fillMaxWidth().height(high), contentPadding = PaddingValues(horizontal = side), pageSpacing = 14.dp, key = { all[it].toString() }) { n ->
            val (look, no) = all[n]; val pic = if (look == PosterLook.PHOTO) OwnStation.picOf(no) else null; val photo = ownPicture(no, pic) ?: mine.takeIf { no == PosterPlan.EVENT }
            val b by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, p, tint, shape, photo) {
                if (look == PosterLook.PHOTO && photo == null) return@produceState
                value = withContext(Dispatchers.Default) { runCatching { drawPoster(ctx, p, look, shape, tint, photo?.asAndroidBitmap(), pic, 540).asImageBitmap() }.getOrNull() } ?: value
            }
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(Ink.surface).border(1.dp, Ink.border, RoundedCornerShape(14.dp))
                .semantics { contentDescription = "Picture, ${look.label.lowercase()}: ${PosterPlan.big(p)}. ${p.day}, ${p.hour}. ${p.place}. ${PosterPlan.bring(p)}" }) { b?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in all.indices) Box(Modifier.size(if (i == pager.currentPage) 8.dp else 5.dp).background(if (i == pager.currentPage) Ink.accent else Ink.faint, CircleShape))
            BasicText(all[pager.currentPage.coerceIn(all.indices)].first.label, Modifier.padding(start = 6.dp), Tokens.Text.small.style(Ink.textSecondary))
        }
    }
}

@Composable
internal fun PickChip(text: String, what: String?, on: Boolean, m: Modifier, choice: Boolean = what != null, go: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.control.dp)
    Column(m.heightIn(min = 52.dp).clip(shape).background(if (on) Ink.accent.copy(alpha = 0.14f) else Ink.surface).border(Tokens.Stroke.control.dp, if (on) Ink.accent else Ink.border, shape)
        .then(if (choice) Modifier.selectable(on, role = Role.RadioButton, onClick = go) else Modifier.clickable(role = Role.Button, onClick = go)).padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.Center) {
        BasicText(text, style = Tokens.Text.bodyStrong.style(if (on) Ink.accent else Ink.text)); if (what != null) BasicText(what, style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

@Composable
internal fun TickChip(text: String, on: Boolean, m: Modifier, set: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.control.dp)
    Row(m.heightIn(min = 52.dp).clip(shape).background(if (on) Ink.accent.copy(alpha = 0.14f) else Ink.surface).border(Tokens.Stroke.control.dp, if (on) Ink.accent else Ink.border, shape).toggleable(on, role = Role.Switch, onValueChange = set).padding(horizontal = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        BasicText(text, Modifier.weight(1f), Tokens.Text.body.style(if (on) Ink.text else Ink.textSecondary)); BasicText(if (on) "✓" else "", style = Tokens.Text.bodyStrong.style(Ink.accent))
    }
}

/** A day from today on, there. */
internal fun pickDay(ctx: Context, from: Long, zone: String, set: (Long) -> Unit) {
    val t = EventPlan.calendar(from, zone); val today = EventPlan.calendar(System.currentTimeMillis(), zone)
    // The picker counts its days in the phone's own zone.
    val first = Calendar.getInstance().apply { set(today.get(Calendar.YEAR), today.get(Calendar.MONTH), today.get(Calendar.DAY_OF_MONTH), 0, 0, 0) }
    DatePickerDialog(ctx, { _, y, m, d -> t.set(y, m, d); set(t.timeInMillis) }, t.get(Calendar.YEAR), t.get(Calendar.MONTH), t.get(Calendar.DAY_OF_MONTH)).apply { datePicker.minDate = first.timeInMillis }.show()
}

/** [from] and what's picked: minutes from midnight. */
internal fun pickHour(ctx: Context, from: Int, set: (Int) -> Unit) = TimePickerDialog(ctx, { _, h, m -> set(h * 60 + m) }, from / 60, from % 60, android.text.format.DateFormat.is24HourFormat(ctx)).show()

internal fun copyWords(ctx: Context, text: String) = ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("Brocast", text))

/** Beside the old one and then in its place, so an app that's still reading that one gets it whole. A JPEG made from a bitmap holds nothing but the picture. */
internal fun writePicture(ctx: Context, b: Bitmap, s: PosterShape, tile: Boolean = false) = runCatching {
    val to = AppFile.poster(ctx, s, tile); val new = java.io.File(to.path + ".new")
    new.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 93, it) } && new.renameTo(to)
}.getOrDefault(false)

/** Into the phone's own photos, in an album called Brocast. Android asks nothing for a picture an app made itself. */
internal fun keepPicture(ctx: Context, b: Bitmap, name: String, png: Boolean = false): Boolean = runCatching {
    val r = ctx.contentResolver
    val v = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, if (png) "$name.png" else "$name poster.jpg"); put(MediaStore.Images.Media.MIME_TYPE, if (png) "image/png" else "image/jpeg"); put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Brocast"); put(MediaStore.Images.Media.IS_PENDING, 1) }
    val u = r.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v)!!
    val ok = runCatching { r.openOutputStream(u)!!.use { b.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 93, it) } }.getOrDefault(false)
    if (ok) r.update(u, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) else r.delete(u, null, null)
    ok
}.getOrDefault(false)
