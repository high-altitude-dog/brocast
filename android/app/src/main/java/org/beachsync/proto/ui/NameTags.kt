package org.beachsync.proto.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.NameTag

/*
 * Every tile and screen says its name at its bottom right, small, with the looks it comes in (user, 31 Dec 2026), so that it can be pointed at in words. The names are in NamePlan.kt.
 * They are only drawn: nothing moves for them, nothing can be touched, and TalkBack doesn't read them. Settings, Screen, "Names on tiles and screens" turns them off.
 * A new tile gets [nameTag]; a new page or sheet calls [Named] first.
 */

private const val TILE_SP = 8.5f
private const val SCREEN_SP = 9.5f
/** How far its letters reach above and below their line, as parts of their size. */
private const val TALL = 0.72f
private const val DEEP = 0.22f
private val PLATE = Color(0xB3000000)
private val WORDS = Color(0xE6FFFFFF)

/** Measured once for a size: the code always whole, the name cut short where there's no room. */
private class TagLines(val name: TextLayoutResult?, val code: TextLayoutResult)

private fun CacheDrawScope.tagLines(text: TextMeasurer, tag: NameTag, sp: Float, room: Float): TagLines {
    val fixed = Density(density, 1f)   // small stays small, also with large text set on the phone
    val style = Tokens.Text.small.style().copy(fontSize = sp.sp, lineHeight = (sp * 1.2f).sp)
    val code = text.measure(tag.code, style, maxLines = 1, softWrap = false, density = fixed)
    val left = (room - code.size.width - 4.dp.toPx()).toInt()
    return TagLines(if (left < 16.dp.toPx()) null else text.measure(tag.text, style, TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = left), density = fixed), code)
}

private fun Density.wideOf(t: TagLines) = (t.name?.let { it.size.width + 4.dp.toPx() } ?: 0f) + t.code.size.width + 2 * 4.dp.toPx()

/**
 * With its right end at [right] and its foot at [foot]. Only as high as the letters are, not the whole line: a tile leaves 7 dp or more free below its last line, and with this and the line's own
 * room under its letters the name covers none of it.
 */
private fun DrawScope.drawTag(t: TagLines, right: Float, foot: Float, sp: Float) {
    val side = 4.dp.toPx(); val edge = 0.3.dp.toPx(); val em = sp.dp.toPx()
    val wide = wideOf(t); val high = em * (TALL + DEEP) + 2 * edge
    val x = right - wide; val line = foot - edge - em * DEEP
    drawRoundRect(PLATE, Offset(x, foot - high), Size(wide, high), CornerRadius(2.5.dp.toPx()))
    t.name?.let { drawText(it, WORDS, Offset(x + side, line - it.firstBaseline)) }
    drawText(t.code, Ink.accent, Offset(right - side - t.code.size.width, line - t.code.firstBaseline))
}

/** The name of a tile over its bottom right corner; nothing without one, while it has no height, and in Arrange's small pictures. */
@Composable
internal fun Modifier.nameTag(tag: NameTag?): Modifier {
    if (tag == null || !ScreenPrefs.nameTags || LocalSmall.current) return this
    val text = rememberTextMeasurer(2)
    // A tile with a screen of its own reaches under the phone's bars and the player's line: its name stays clear of them.
    val room = LocalRoom.current; val way = LocalLayoutDirection.current
    return drawWithCache {
        val right = size.width - (room?.calculateEndPadding(way) ?: 7.dp).toPx()
        val foot = size.height - (room?.let { it.calculateBottomPadding() - 3.dp } ?: 0.dp).toPx()
        val t = if (size.height < 14.dp.toPx() || size.width < 40.dp.toPx()) null else tagLines(text, tag, TILE_SP, right - 12.dp.toPx())
        onDrawWithContent { drawContent(); if (t != null) drawTag(t, right, foot, TILE_SP) }
    }
}

/** The names of what is open, the one on top last: a page, then a page or a sheet over it. One for each activity. */
internal class ScreenNames {
    private val open = mutableStateListOf<MutableState<NameTag>>()
    val top: NameTag? get() = open.lastOrNull()?.value
    fun add(n: MutableState<NameTag>) { open.add(n) }
    fun remove(n: MutableState<NameTag>) { open.remove(n) }
}

private val LocalScreenNames = staticCompositionLocalOf<ScreenNames?> { null }

/** Says which screen this is, for as long as it's there. First in a page or a sheet, before what it holds, so that whatever opens over it comes after. */
@Composable
internal fun Named(tag: NameTag) {
    val names = LocalScreenNames.current ?: return
    val mine = remember { mutableStateOf(tag) }
    SideEffect { mine.value = tag }
    DisposableEffect(names) { names.add(mine); onDispose { names.remove(mine) } }
}

/** Round everything an activity shows: the name of the screen on top, over all of it. */
@Composable
internal fun NameTagHost(content: @Composable () -> Unit) {
    val names = remember { ScreenNames() }; val ctx = LocalContext.current
    remember { ScreenPrefs.load(ctx) }
    CompositionLocalProvider(LocalScreenNames provides names) {
        Box(Modifier.fillMaxSize()) { content(); ScreenName(names) }
    }
}

/** By itself, so that only it is drawn again as the name changes. */
@Composable
private fun ScreenName(names: ScreenNames) {
    val tag = names.top
    if (tag == null || !ScreenPrefs.nameTags) return
    val text = rememberTextMeasurer(2); val way = LocalLayoutDirection.current
    val bar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(); val side = WindowInsets.safeDrawing.asPaddingValues().calculateEndPadding(way)
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val right = size.width - maxOf(26.dp, side + 10.dp).toPx(); val t = tagLines(text, tag, SCREEN_SP, right - 26.dp.toPx())
        // In the strip below the page, clear of the screen's round corner and of the names of the tiles: under the phone's three buttons, or beside the line to swipe, and above it with a name as long as that.
        val atLine = bar > 0.dp && right - wideOf(t) < size.width / 2 + 76.dp.toPx()
        val foot = size.height - (if (bar > 36.dp) 3.dp else if (atLine) 16.dp else 5.dp).toPx()
        onDrawBehind { drawTag(t, right, foot, SCREEN_SP) }
    })
}
