package org.beachsync.proto.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext

/**
 * Country flags (hand-off 71). Artwork is flag-icons (lipis, MIT; licence in assets/licenses), pre-rendered to small WebP in assets/flags:
 * 4x3 for every rectangular flag, 1x1 (drawn clipped to a circle) for Swarm graph nodes only. Nothing is fetched; an unknown code has no
 * flag at all, never a placeholder. Decoding happens on the UI thread from a tiny asset and is cached; the audio thread is never involved.
 */
internal object Flags {
    private val cache = HashMap<String, ImageBitmap?>()
    private var assets: android.content.res.AssetManager? = null

    fun init(ctx: android.content.Context) { if (assets == null) assets = ctx.applicationContext.assets }

    /** The flag for an ISO 3166 two-letter [code], or null when the code is not a known flag. */
    fun get(code: String?, round: Boolean = false): ImageBitmap? {
        val c = code?.lowercase()?.takeIf { it.length == 2 && it[0] in 'a'..'z' && it[1] in 'a'..'z' } ?: return null
        val key = (if (round) "1x1/" else "4x3/") + c
        val am = assets ?: return null   // not initialised yet: never cache a miss
        return cache.getOrPut(key) {
            runCatching { am.open("flags/$key.webp")?.use { BitmapFactory.decodeStream(it)?.asImageBitmap() } }.getOrNull()
        }
    }
}

private val EDGE = Color(1f, 1f, 1f, 0.16f)   // hand-off 71: a 1 px inner line so white flags keep an edge

/** A rectangular 4:3 flag [w] wide and [h] tall (rounded 2 dp under 20 dp high, else 3 dp). Nothing is drawn for an unknown code. */
@Composable
internal fun FlagRect(code: String?, w: Dp, h: Dp, modifier: Modifier = Modifier) {
    Flags.init(LocalContext.current)
    val bmp = Flags.get(code) ?: return
    Canvas(modifier.size(w, h).clearAndSetSemantics {}) { drawFlagRect(bmp, Offset.Zero, size, (if (h < 20.dp) 2.dp else 3.dp).toPx()) }
}

internal fun DrawScope.drawFlagRect(bmp: ImageBitmap, at: Offset, size: Size, radius: Float) {
    val p = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(at.x, at.y, at.x + size.width, at.y + size.height, CornerRadius(radius))) }
    clipPath(p) {
        drawImage(bmp, IntOffset.Zero, IntSize(bmp.width, bmp.height), IntOffset(at.x.toInt(), at.y.toInt()), IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)))
    }
    drawRoundRect(EDGE, at, size, CornerRadius(radius), style = Stroke(1.dp.toPx()))
}

/** A round flag for a Swarm graph node, centred on [c] with [radius]. Returns false (draws nothing) when the code has no flag. */
internal fun DrawScope.drawFlagRound(code: String?, c: Offset, radius: Float): Boolean {
    val bmp = Flags.get(code, round = true) ?: return false
    val p = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, radius)) }
    clipPath(p) {
        val d = (radius * 2).toInt().coerceAtLeast(1)
        drawImage(bmp, IntOffset.Zero, IntSize(bmp.width, bmp.height), IntOffset((c.x - radius).toInt(), (c.y - radius).toInt()), IntSize(d, d))
    }
    drawCircle(EDGE, radius - 0.5.dp.toPx(), c, style = Stroke(1.dp.toPx()))
    return true
}

/** A row of up to [max] flags, [gap] apart. */
@Composable
internal fun FlagRow(codes: List<String>, w: Dp, h: Dp, gap: Dp = 4.dp, max: Int = 10) {
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) { for (c in codes.take(max)) FlagRect(c, w, h) }
}
