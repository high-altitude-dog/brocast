package org.beachsync.proto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/*
 * Responsive layout (design/handoff-86.md, BL-160). The window class comes from the app's own window, not the device, so split screen and
 * freeform windows work: LocalConfiguration.screenWidthDp/screenHeightDp are the window's size (MainActivity handles screenSize/orientation
 * changes itself, so a rotation recomposes with the same session, scroll state and sheets). No androidx window or adaptive dependency.
 */

/** h86 §1. Compact height is checked first: a 915 x 412 phone is wide but laid out as compact height. */
enum class WindowClass(
    /** h86 §2: side space, gap between tiles, extra top (over the status inset) and bottom (over the nav inset), and the rail width if the class has one. */
    val gutter: Dp, val gap: Dp, val top: Dp, val bottom: Dp, val rail: Dp?,
) {
    COMPACT(12.dp, 8.dp, 4.dp, 12.dp, null),
    COMPACT_HEIGHT(12.dp, 8.dp, 4.dp, 12.dp, 72.dp),
    MEDIUM(24.dp, 12.dp, 8.dp, 16.dp, null),
    EXPANDED(24.dp, 12.dp, 8.dp, 16.dp, 80.dp);

    val twoPane get() = this != COMPACT
}

fun windowClassOf(widthDp: Int, heightDp: Int): WindowClass = when {
    heightDp < 480 -> WindowClass.COMPACT_HEIGHT
    widthDp < 600 -> WindowClass.COMPACT
    widthDp < 840 -> WindowClass.MEDIUM
    else -> WindowClass.EXPANDED
}

@Composable
fun rememberWindowClass(): WindowClass {
    val c = LocalConfiguration.current
    return windowClassOf(c.screenWidthDp, c.screenHeightDp)
}

/** The four safe-drawing insets (status bar, nav bar, cutout, ...), in dp. */
internal class SafeInsets(val left: Dp, val top: Dp, val right: Dp, val bottom: Dp)

@Composable
internal fun rememberSafeInsets(): SafeInsets {
    val p = WindowInsets.safeDrawing.asPaddingValues()
    val ld = LocalLayoutDirection.current
    // Physical left and right, whatever the layout direction.
    val l = p.calculateLeftPadding(LayoutDirection.Ltr); val r = p.calculateRightPadding(LayoutDirection.Ltr)
    return SafeInsets(if (ld == LayoutDirection.Ltr) l else r, p.calculateTopPadding(), if (ld == LayoutDirection.Ltr) r else l, p.calculateBottomPadding())
}

/** h86 §3: a scrolling page's content padding. Side space is max(gutter, inset), never gutter + inset; the picture behind it is drawn to the edge. */
@Composable
internal fun pagePadding(wc: WindowClass, gutter: Dp = wc.gutter, startIsRail: Boolean = false): PaddingValues {
    val i = rememberSafeInsets()
    return PaddingValues(
        start = if (startIsRail) gutter else maxOf(gutter, i.left), end = maxOf(gutter, i.right),
        top = i.top + wc.top, bottom = i.bottom + wc.bottom,
    )
}

/** h86 §3.2: tiles scroll under the status bar behind a 24 dp gradient from bg at 95 % to 0. Place at the top of the page's Box. */
/** Behind the phone's own three buttons, so a tile scrolling under them doesn't mix with them. Nothing with gestures. */
@Composable
internal fun BottomScrim(modifier: Modifier = Modifier) {
    val bottom = rememberSafeInsets().bottom
    if (bottom >= 32.dp) Box(modifier.fillMaxWidth().height(bottom + 20.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Ink.bg.copy(alpha = 0.92f), Ink.bg.copy(alpha = 0.96f)))))
}

@Composable
internal fun TopScrim(modifier: Modifier = Modifier) {
    val top = rememberSafeInsets().top
    Box(modifier.fillMaxWidth().height(top + 24.dp).background(Brush.verticalGradient(listOf(Ink.bg.copy(alpha = 0.95f), Color.Transparent))))
}
