package org.beachsync.proto.ui

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.Alignment
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.beachsync.proto.ui.look.NewLook

/*
 * Tiles of Home that can fill the screen (user, 26 Dec 2026): each is a stop of its own in Home's swipe (SnapHome.kt), from edge to edge, with the player's line on it at the foot. The clock's is
 * in TimeSources.kt, with the tile it grows out of. One finger up or down is always Home's swipe; sideways, and two fingers, are the tile's own.
 */

/** The satellites in 3D: a card, or the whole screen. Turns by itself until it's touched, and only while it's the one in view. */
@Composable
internal fun SkyTile(state: BenchState, open: () -> Unit) {
    val room = LocalRoom.current; val ctx = LocalContext.current
    rememberTick(1000L).value
    val on = state.satellitesOn(ctx); val gps = (state.session?.gps ?: state.idleGps)?.takeIf { it.active }
    val sats = gps?.sats.orEmpty(); val used = sats.count { it.used }
    // The Earth turns to where the phone last knew it was, until there's a fix. Not asked for, stored or sent.
    val here = gps?.position ?: remember(on) { if (on) lastPosition(ctx) else null }
    var picked by remember { mutableStateOf<String?>(null) }
    val gaps = state.session?.gaps; val plain = NewLook.on
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Box((if (room != null) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(300.dp).clip(shape).border(Tokens.Stroke.card.dp, Ink.cardBorder, shape)).background(Color(0xFF05070A))) {
        // After a gap in the sound nothing moves by itself for a while: the music comes first.
        Sky3D(sats, here, picked, { picked = it }, barClock(state), flat = null, side = 0.dp, fill = true, room = room ?: PaddingValues(horizontal = 12.dp), words = room != null, still = { gaps?.still == true })
        Column(Modifier.padding(room ?: PaddingValues(horizontal = 14.dp)).padding(top = 10.dp).clickable(role = Role.Button, onClickLabel = "open Satellites", onClick = open).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
            BasicText(if (plain) "Satellites" else "SATELLITES ›", style = if (plain) Tokens.Text.body.style(Ink.textSecondary) else Tokens.Text.cardLabel.style(Ink.textSecondary))
            val size = if (room != null) 44f else 26f
            BasicText(if (!on) "Off" else if (sats.isEmpty()) "Looking" else if (used > 0) "$used in use" else "${sats.size} in view", style = Tokens.Text.screenTitle.style().copy(fontSize = size.sp, lineHeight = (size * 1.1f).sp, letterSpacing = (-0.04).em), maxLines = 1)
            BasicText(if (!on) "Turn them on in Satellites" else if (sats.isEmpty()) "none in view yet, a window helps" else if (used > 0) "of ${sats.size} in view" else "none strong enough yet", style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1)
        }
    }
}

/** True where a tile has the screen to itself: then its card has no edge and no ground of its own. */
internal val LocalBare = compositionLocalOf { false }

/** As high as it likes, but drawn smaller where that is more than there is room for. */
internal fun Modifier.noHigher() = layout { m, c ->
    val p = m.measure(c.copy(minHeight = 0, maxHeight = Constraints.Infinity)); val s = minOf(1f, c.maxHeight / p.height.coerceAtLeast(1).toFloat())
    layout(p.width, (p.height * s).toInt()) { p.placeWithLayer(0, 0) { scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0.5f, 0f) } }
}

/** A tile from a page, with a screen of its own: in the middle, from edge to edge, and at large text sizes no higher than there is room. Anywhere else it is the tile as it was. */
@Composable
internal fun FullPage(content: @Composable () -> Unit) {
    val room = LocalRoom.current
    if (room == null) { content(); return }
    Box(Modifier.fillMaxSize().background(Ink.bg).padding(room).padding(vertical = 10.dp), Alignment.Center) {
        Box(Modifier.noHigher()) { CompositionLocalProvider(LocalBare provides true) { content() } }
    }
}
