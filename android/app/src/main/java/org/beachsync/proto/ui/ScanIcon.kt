package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * Scan a code: a camera viewfinder (four corner brackets) round a small QR code, drawn in the header icons' line style
 * (1.6 dp round strokes, as IconBox). Decorative: the button beside it carries the words.
 */
@Composable
internal fun ScanIcon(tint: Color, modifier: Modifier) {
    Canvas(modifier.clearAndSetSemantics {}) {
        val w = size.minDimension
        val line = 1.6f * density
        val arm = w * 0.28f
        // Viewfinder corners.
        for ((cx, cy, dx, dy) in listOf(listOf(0f, 0f, 1f, 1f), listOf(w, 0f, -1f, 1f), listOf(0f, w, 1f, -1f), listOf(w, w, -1f, -1f))) {
            val x = cx + dx * line / 2; val y = cy + dy * line / 2
            drawLine(tint, Offset(x, y), Offset(x + dx * arm, y), line, StrokeCap.Round)
            drawLine(tint, Offset(x, y), Offset(x, y + dy * arm), line, StrokeCap.Round)
        }
        // A tiny QR: three finder squares and one data dot.
        val q = w * 0.2f
        val inset = w * 0.27f
        for ((x, y) in listOf(inset to inset, w - inset - q to inset, inset to w - inset - q))
            drawRect(tint, Offset(x, y), Size(q, q), style = Stroke(line * 0.8f))
        drawRect(tint, Offset(w - inset - q * 0.6f, w - inset - q * 0.6f), Size(q * 0.6f, q * 0.6f))
    }
}
