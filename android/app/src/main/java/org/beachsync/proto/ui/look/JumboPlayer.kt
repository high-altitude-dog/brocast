package org.beachsync.proto.ui.look

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.beachsync.proto.LookPlan
import org.beachsync.proto.ui.*

/**
 * V3.0's player on a screen of its own: the artist from edge to edge, [top] (the station's line) on the photo, and at the foot the parts of the usual player ([Player]), over the dark.
 * They're measured first; where they need more than there is, as in half a low screen or with large text, some give way ([LookPlan.playerKeeps]). Play and its words never do.
 */
@Composable
internal fun JumboPlayer(state: BenchState, l: Listening, seam: SeamState, v: DockView, keet: KeetChat, nav: LookNav, listen: () -> Unit, counter: Boolean, emoji: Boolean, sound: () -> Unit, top: @Composable () -> Unit) {
    val room = LocalRoom.current ?: return JumboCard { JumboPlayer(state, l, seam, v, keet, nav, listen, counter, emoji, sound, top) }
    val item = l.playing?.first; val lib = l.lib; val title = playerTitle(l); val enter = rememberEnter(seam, lib, nav.visualsFromHome)
    val name = item?.artist?.ifEmpty { null } ?: item?.let { lib?.artistOf(it.id)?.first }?.ifEmpty { null } ?: title
    BoxWithConstraints(Modifier.fillMaxSize().background(GROUND).clipToBounds()) {
        val shape = maxWidth / maxHeight; val half = maxHeight < 440.dp; val gap = if (half) 6.dp else 12.dp; val foot = room.calculateBottomPadding() + (if (half) 4 else 10).dp
        Box(Modifier.fillMaxSize().then(if (item != null) Modifier.clickable(role = Role.Button, onClickLabel = "about this set") { nav.aSet(item.id) } else Modifier).semantics { contentDescription = "Photo of $name" }) { JumboPhoto(lib, item, name, shape) }
        // The dark reaches a little higher than the words, however high those are.
        var tall by remember { mutableIntStateOf(0) }
        Canvas(Modifier.fillMaxSize()) {
            val high = room.calculateTopPadding().toPx() + 96.dp.toPx()
            drawRect(Brush.verticalGradient(0f to Color(0xD905070A), 0.68f to Color(0xB805070A), 1f to Color.Transparent, endY = high), Offset.Zero, Size(size.width, high))
            val words = size.height - foot.toPx() - tall; val from = words - 72.dp.toPx()
            drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.5f to Color(0xB805070A), 1f to Color(0xF205070A), startY = from, endY = from + 144.dp.toPx()), Offset(0f, from), Size(size.width, size.height - from))
        }
        Column(Modifier.fillMaxSize().padding(start = room.calculateLeftPadding(LayoutDirection.Ltr), end = room.calculateRightPadding(LayoutDirection.Ltr), top = room.calculateTopPadding(), bottom = foot)) {
            top()
            Layout({
                Box { FitTitle(title, if (half) 30f else maxOf(44f, LookPlan.titleSp(title)), small = if (half) 22f else 30f) }
                Box { PlayerWho(l) }
                Box { PlayerPlay(l, seam, v, nav, listen) }
                Box { Lanes(seam, lib, item, enter) }
                Box { if (!half) PlayerPlace(v, item, counter) }
                Box { PlayerWords(state, l, keet, nav, emoji, sound) }
            }, Modifier.fillMaxWidth().weight(1f)) { parts, c ->
                val p = parts.map { it.measure(Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth)) }; val between = gap.roundToPx()
                val keep = LookPlan.playerKeeps(c.maxHeight, between, p.map { it.height }, GIVES); val on = p.filterIndexed { i, _ -> keep[i] }
                val all = on.sumOf { it.height } + between * (on.size - 1).coerceAtLeast(0); tall = all
                layout(c.maxWidth, c.maxHeight) { var y = c.maxHeight - all; for (x in on) { x.place(0, y); y += x.height + between } }
            }
        }
    }
}

/** Of the parts above, what gives way first: the place in the music, then the lanes, then the artist, whose photo it is. */
private val GIVES = listOf(4, 3, 1)
