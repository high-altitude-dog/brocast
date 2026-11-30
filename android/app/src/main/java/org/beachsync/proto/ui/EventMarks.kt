package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.beachsync.proto.Event
import org.beachsync.proto.Kind
import kotlin.math.cos
import kotlin.math.sin

/*
 * Event marks: one shape per kind of event, drawn rather than typed, so no font has to carry the glyph.
 * The shape carries the type (colour-blind safe); colour only repeats the lane, and errors are always red.
 */

/** The colour an event's mark is drawn in: its lane's, except errors. */
fun Event.markColor(): Color = if (kind == Kind.ERROR) Ink.danger else lane.color()

/** [kind]'s shape, centred on [at], about 2[r] across. */
fun DrawScope.kindShape(kind: Kind, at: Offset, r: Float, c: Color) {
    val line = r * 0.55f
    when (kind) {
        Kind.SYNC -> {
            drawLine(c, Offset(at.x - r, at.y), Offset(at.x + r, at.y), line, StrokeCap.Butt)
            drawLine(c, Offset(at.x, at.y - r), Offset(at.x, at.y + r), line, StrokeCap.Butt)
        }
        Kind.NTP -> drawPath(Path().apply { moveTo(at.x, at.y - r); lineTo(at.x + r, at.y + r * 0.8f); lineTo(at.x - r, at.y + r * 0.8f); close() }, c)
        Kind.STATION -> drawPath(Path().apply { moveTo(at.x, at.y + r); lineTo(at.x + r, at.y - r * 0.8f); lineTo(at.x - r, at.y - r * 0.8f); close() }, c)
        Kind.SATELLITE -> drawPath(Path().apply { moveTo(at.x, at.y - r); lineTo(at.x + r, at.y); lineTo(at.x, at.y + r); lineTo(at.x - r, at.y); close() }, c)
        Kind.AUDIO -> drawCircle(c, r * 0.9f, at)
        Kind.OUTPUT -> drawRect(c, Offset(at.x - r * 0.8f, at.y - r * 0.8f), Size(r * 1.6f, r * 1.6f))
        Kind.MESH -> drawPath(Path().apply {
            for (i in 0 until 5) {
                val a = -Math.PI / 2 + i * 2 * Math.PI / 5
                val x = at.x + r * cos(a).toFloat(); val y = at.y + r * sin(a).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }, c)
        Kind.ERROR -> {
            val d = r * 0.8f
            drawLine(c, Offset(at.x - d, at.y - d), Offset(at.x + d, at.y + d), line, StrokeCap.Round)
            drawLine(c, Offset(at.x - d, at.y + d), Offset(at.x + d, at.y - d), line, StrokeCap.Round)
        }
        Kind.YOU -> drawCircle(c, r * 0.8f, at, style = Stroke(r * 0.35f))
    }
}

/** A kind's mark as a small inline picture, for rows, chips and the legend. */
@Composable
fun KindMark(kind: Kind, color: Color, size: Dp = 12.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { kindShape(kind, Offset(this.size.width / 2, this.size.height / 2), this.size.minDimension * 0.45f, color) }
}
