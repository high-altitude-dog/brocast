package org.beachsync.proto.ui

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import org.beachsync.proto.NameTag

/*
 * Arrange Home (hand-off 87, BL-176): edit mode for the Home tiles. It replaces Home's body only; the session, the audio and everything
 * above this composable carry on untouched. The draft is a list of HomeItem; Done hands it back, HomeV2 stores it (HomeLayoutPrefs).
 * Edit mode is one column on every window size (a drag only ever moves up or down); Home itself flows the saved list into columns.
 */

private enum class Ask { DISCARD, RESET }

@Composable
internal fun ArrangeHome(
    initial: List<HomeItem>, defaultList: List<HomeItem>, wc: WindowClass, pad: PaddingValues,
    preview: @Composable (HomeItem) -> Unit, onDone: (List<HomeItem>, Boolean) -> Unit, onCancel: () -> Unit,
    screens: ((List<HomeItem>) -> Pair<Int, Map<HomeTile, Pair<Int, Boolean>>>)? = null,
) {
    Named(NameTag.ARRANGE)

    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val draft = remember { mutableStateListOf<HomeItem>().also { it.addAll(initial) } }
    val places = screens?.invoke(draft.toList())
    fun sig(l: List<HomeItem>) = l.map { it.tile to it.size }
    val changed = sig(draft) != sig(initial)
    var drawer by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var snack by remember { mutableStateOf<Triple<Long, String, (() -> Unit)?>?>(null) }   // id, text, undo
    var snackId by remember { mutableStateOf(0L) }
    fun say(text: String, undo: (() -> Unit)?) { snackId++; snack = Triple(snackId, text, undo) }
    LaunchedEffect(snack?.first) { val k = snack?.first ?: return@LaunchedEffect; kotlinx.coroutines.delay(6000); if (snack?.first == k) snack = null }

    val reduceMotion = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val scroll = rememberScrollState()
    val tops = remember { HashMap<Long, Float>() }
    val heights = remember { HashMap<Long, Float>() }
    var lifted by remember { mutableStateOf<Long?>(null) }
    var delta by remember { mutableFloatStateOf(0f) }
    var viewportPx by remember { mutableFloatStateOf(0f) }
    val gapPx = with(density) { 8.dp.toPx() }
    val edgePx = with(density) { 56.dp.toPx() }

    // Swap the lifted tile with a neighbour once its middle crosses the neighbour's middle. Play stays at place 1.
    fun settle(uid: Long) {
        var again = true
        while (again) {
            again = false
            val i = draft.indexOfFirst { it.uid == uid }
            if (i < 0) return
            val h = heights[uid] ?: return
            val center = (tops[uid] ?: return) + delta + h / 2
            val next = draft.getOrNull(i + 1)
            val prev = if (i >= 2) draft[i - 1] else null
            if (next != null && center > (tops[next.uid] ?: continue) + (heights[next.uid] ?: 0f) / 2) {
                draft.add(i + 1, draft.removeAt(i))
                val shift = (heights[next.uid] ?: 0f) + gapPx
                tops[uid] = tops[uid]!! + shift; tops[next.uid] = tops[next.uid]!! - h - gapPx; delta -= shift
                again = true
            } else if (prev != null && center < (tops[prev.uid] ?: continue) + (heights[prev.uid] ?: 0f) / 2) {
                draft.add(i - 1, draft.removeAt(i))
                val shift = (heights[prev.uid] ?: 0f) + gapPx
                tops[uid] = tops[uid]!! - shift; tops[prev.uid] = tops[prev.uid]!! + h + gapPx; delta += shift
                again = true
            }
        }
    }
    // Back goes one step back, and never out of Brocast with the changes lost.
    androidx.activity.compose.BackHandler { if (ask != null) ask = null else if (drawer) drawer = false else if (changed) ask = Ask.DISCARD else onCancel() }
    fun lift(uid: Long) { if (draft.firstOrNull { it.uid == uid }?.tile == HomeTile.PLAY) return; lifted = uid; delta = 0f; haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    fun dragBy(dy: Float) { val u = lifted ?: return; delta += dy; settle(u) }
    fun drop() { if (lifted != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); lifted = null; delta = 0f }
    LaunchedEffect(lifted) {
        val u = lifted ?: return@LaunchedEffect
        while (lifted == u) {
            androidx.compose.runtime.withFrameNanos { }
            val top = (tops[u] ?: continue) + delta - scroll.value
            val bottom = top + (heights[u] ?: 0f)
            val v = if (top < edgePx) -14f else if (bottom > viewportPx - edgePx) 14f else 0f
            if (v != 0f) { val got = scroll.scrollBy(v); if (got != 0f) { delta += got; settle(u) } }
        }
    }

    fun removeAt(i: Int) {
        val it = draft[i]
        if (!it.tile.removable) return
        draft.removeAt(i)
        say("Removed ${it.tile.label}") { draft.add(i.coerceAtMost(draft.size), it) }
    }
    fun moveTo(i: Int, j: Int) { if (draft[i].tile == HomeTile.PLAY || j < 1 || j >= draft.size || i == j) return; draft.add(j, draft.removeAt(i)) }
    // Every tile in one style, with a way back. Which one it is now, if any.
    val preset = HomePreset.entries.firstOrNull { p -> draft.all { it.size == it.tile.sizeIn(p) } }
    fun all(p: HomePreset) {
        val before = draft.toList(); val now = HomeArrangement.all(before, p)
        draft.clear(); draft.addAll(now)
        say("Every tile is ${p.label}") { draft.clear(); draft.addAll(before) }
    }
    val drawn = remember { androidx.compose.runtime.mutableStateMapOf<Long, Int>() }
    fun add(t: HomeTile) {
        if (draft.any { it.tile == t }) return
        draft.add(HomeItem(t, if (AppLook.jumbo) t.sizeIn(HomePreset.JUMBO) else t.defaultSize))
        say("Added ${t.label} at place ${draft.size} of ${draft.size}", null)
    }
    fun resetNow() {
        val before = draft.toList()
        draft.clear(); draft.addAll(defaultList.map { it.copy() })
        say("Home is back the way it came") { draft.clear(); draft.addAll(before) }
    }

    val expanded = wc == WindowClass.EXPANDED
    Box(Modifier.fillMaxSize().background(Ink.bg)) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight().padding(start = pad.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr), end = pad.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr), top = pad.calculateTopPadding()), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().weight(1f)) {
                    // The edit bar (h87 §2): Cancel, title, Reset, Done.
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        BasicText("Cancel", Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { if (changed) ask = Ask.DISCARD else onCancel() }.padding(end = 12.dp).wrapMid(), Tokens.Text.body.style(Ink.textSecondary))
                        BasicText("Arrange Home", Modifier.weight(1f).semantics { heading(); contentDescription = "Arrange Home. Editing. Done button." }, Tokens.Text.bodyStrong.style().copy(textAlign = TextAlign.Center), maxLines = 1)
                        BasicText("Reset", Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { ask = Ask.RESET }.padding(horizontal = 12.dp).wrapMid(), Tokens.Text.body.style(Ink.textSecondary))
                        val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
                        BasicText("Done", Modifier.heightIn(min = 40.dp).background(Ink.accent, pill).clickable(role = Role.Button) { onDone(draft.toList(), changed) }.padding(horizontal = 18.dp).wrapMid(), Tokens.Text.bodyStrong.style(Ink.onAccent))
                    }
                    BasicText("Drag ⠿ to move · − to remove · the signs change a tile's style. Playback carries on.", Modifier.padding(vertical = 6.dp), Tokens.Text.small.style(Ink.muted).copy(fontSize = 11.5.sp))
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
                        for (p in HomePreset.entries) BasicText(p.label, Modifier.heightIn(min = 36.dp).background(if (p == preset) Ink.accent.copy(alpha = 0.14f) else Color.Transparent, pill).border(1.dp, if (p == preset) Ink.accent else Ink.border, pill)
                            .clickable(role = Role.RadioButton, onClickLabel = "every tile ${p.label}") { all(p) }.padding(horizontal = 12.dp).wrapMid(), Tokens.Text.bodyStrong.style(if (p == preset) Ink.accent else Ink.textSecondary).copy(fontSize = 13.sp), maxLines = 1)
                        // How much of it one screen shows: the tiles as they are now, under the buttons and the station's name.
                        if (places != null) BasicText(if (places.first <= 1) "fits one screen" else "${places.first} screens", Modifier.weight(1f), Tokens.Text.valueSmall.style(if (places.first <= 1) Ink.accent else Ink.muted).copy(fontSize = 11.5.sp, textAlign = TextAlign.End), maxLines = 1)
                        else if (wc == WindowClass.COMPACT) {
                            val high = with(density) { groupSmalls(draft).sumOf { g -> g.maxOf { drawn[it.uid] ?: 0 }.let { h -> if (h > 0) h + wc.gap.toPx().toInt() else 0 } }.toDp() } + 104.dp + pad.calculateTopPadding()
                            val screens = high / (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp - 8.dp)
                            BasicText(if (screens <= 1f) "fits one screen" else "%.1f screens".format(java.util.Locale.ROOT, screens), Modifier.weight(1f), Tokens.Text.valueSmall.style(if (screens <= 1f) Ink.accent else Ink.muted).copy(fontSize = 11.5.sp, textAlign = TextAlign.End), maxLines = 1)
                        }
                    }
                    Column(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { viewportPx = it.size.height.toFloat() }.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((index, item) in draft.toList().withIndex()) key(item.uid) {
                            EditTile(
                                index, draft.size, item, lifted == item.uid, if (lifted == item.uid) delta else 0f, reduceMotion, preview,
                                onBox = { top, h -> tops[item.uid] = top; heights[item.uid] = h },
                                onLift = { lift(item.uid) }, onDrag = { dragBy(it) }, onDrop = { drop() },
                                onRemove = { removeAt(draft.indexOfFirst { it.uid == item.uid }) },
                                onSize = { s -> val i = draft.indexOfFirst { it.uid == item.uid }; if (i >= 0) draft[i] = draft[i].copy(size = s) },
                                onMove = { off -> val i = draft.indexOfFirst { it.uid == item.uid }; if (i >= 0) moveTo(i, if (off == Int.MIN_VALUE) 1 else i + off) },
                                onDrawn = { drawn[item.uid] = it }, place = places?.takeIf { it.first > 1 }?.second?.get(item.tile),
                            )
                        }
                        // "+ Add a tile": 52 dp, dashed.
                        Box(Modifier.fillMaxWidth().height(52.dp).dashed(Ink.accent.copy(alpha = 0.45f)).clickable(role = Role.Button, onClickLabel = "Add a tile") { drawer = true }, Alignment.Center) {
                            BasicText("+ Add a tile", style = Tokens.Text.bodyStrong.style())
                        }
                        Spacer(Modifier.height(pad.calculateBottomPadding() + 80.dp))
                    }
                }
            }
            if (drawer && expanded) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.cardBorder))
                Box(Modifier.width(380.dp).fillMaxHeight().background(Ink.surface).padding(top = pad.calculateTopPadding(), end = pad.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr))) {
                    AddDrawer(draft.map { it.tile }.toSet(), { drawer = false }, ::add)
                }
            }
        }
        if (drawer && !expanded) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).pointerInput(Unit) { detectTapGestures { drawer = false } })
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.72f).background(Ink.surface, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).pointerInput(Unit) { detectTapGestures { } }.padding(bottom = pad.calculateBottomPadding())) {
                AddDrawer(draft.map { it.tile }.toSet(), { drawer = false }, ::add)
            }
        }
        snack?.let { (_, text, undo) -> Toast(text, if (undo != null) "Undo" else null, { undo?.invoke(); snack = null }, Modifier.align(Alignment.BottomCenter)) }
        ask?.let { a ->
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).pointerInput(Unit) { detectTapGestures { ask = null } }, Alignment.Center) {
                Named(NameTag.ARRANGE_ASK)
                Column(Modifier.widthIn(max = 340.dp).padding(24.dp).background(Ink.surface, RoundedCornerShape(16.dp)).border(1.dp, Ink.cardBorder, RoundedCornerShape(16.dp)).pointerInput(Unit) { detectTapGestures { } }.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    BasicText(if (a == Ask.DISCARD) "Discard changes?" else "Put Home back the way it came?", style = Tokens.Text.bodyStrong.style())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        BasicText(if (a == Ask.DISCARD) "Keep editing" else "Cancel", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { ask = null }.padding(horizontal = 14.dp).wrapMid(), Tokens.Text.body.style(Ink.textSecondary))
                        BasicText(if (a == Ask.DISCARD) "Discard" else "Reset", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { ask = null; if (a == Ask.DISCARD) onCancel() else resetNow() }.padding(horizontal = 14.dp).wrapMid(), Tokens.Text.bodyStrong.style(Ink.danger))
                    }
                }
            }
        }
    }
}

private fun Modifier.wrapMid(): Modifier = this.then(Modifier.padding(vertical = 0.dp)).wrapContentCentre()
private fun Modifier.wrapContentCentre(): Modifier = this.then(Modifier.wrapContentHeight(Alignment.CenterVertically))

private fun Modifier.dashed(color: Color, radius: Float = 14f, width: Float = 1.5f): Modifier = drawBehind {
    drawRoundRect(color, cornerRadius = CornerRadius(radius.dp.toPx()), style = Stroke(width.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
}

@Composable
private fun EditTile(
    index: Int, count: Int, item: HomeItem, lifted: Boolean, delta: Float, reduceMotion: Boolean, preview: @Composable (HomeItem) -> Unit,
    onBox: (Float, Float) -> Unit, onLift: () -> Unit, onDrag: (Float) -> Unit, onDrop: () -> Unit,
    onRemove: () -> Unit, onSize: (TileSize) -> Unit, onMove: (Int) -> Unit, onDrawn: (Int) -> Unit, place: Pair<Int, Boolean>? = null,
) {
    val t = item.tile
    val actions = buildList {
        if (t != HomeTile.PLAY) {
            if (index > 1) add(CustomAccessibilityAction("Move up") { onMove(-1); true })
            if (index < count - 1) add(CustomAccessibilityAction("Move down") { onMove(1); true })
            if (index > 1) add(CustomAccessibilityAction("Move to top") { onMove(Int.MIN_VALUE); true })
        }
        if (t.removable) add(CustomAccessibilityAction("Remove") { onRemove(); true })
        for (z in t.sizes) if (z != item.size) add(CustomAccessibilityAction("Style ${z.label}") { onSize(z); true })
    }
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth()
            .onGloballyPositioned { onBox(it.positionInParent().y, it.size.height.toFloat()) }
            .zIndex(if (lifted) 1f else 0f)
            .graphicsLayer { if (lifted) { translationY = delta; rotationZ = if (reduceMotion) 0f else 1f; shadowElevation = 24.dp.toPx(); this.shape = shape; clip = false } }
            .then(if (lifted) Modifier.background(Ink.bg, shape).border(1.5.dp, Ink.accent, shape) else Modifier.dashed(Ink.accent.copy(alpha = 0.45f)))
            .padding(6.dp)
            .semantics(mergeDescendants = false) { customActions = actions; contentDescription = "Place ${index + 1} of $count, ${t.label}" + if (t.sizes.isEmpty()) "" else ", ${item.size.label}" },
    ) {
        // The 30 dp strip: place, handle, name, size control, remove.
        Row(Modifier.fillMaxWidth().heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText("${index + 1}", Modifier.width(18.dp), Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 10.sp))
            Box(
                Modifier.size(34.dp).pointerInput(item.uid) { detectDragGestures(onDragStart = { onLift() }, onDragEnd = onDrop, onDragCancel = onDrop) { c, d -> c.consume(); onDrag(d.y) } }
                    .semantics { contentDescription = "Drag handle" },
                Alignment.Center,
            ) { BasicText("⠿", style = Tokens.Text.body.style(Ink.textSecondary).copy(fontSize = 16.sp)) }
            Column(Modifier.weight(1f)) {
                BasicText(t.label.uppercase(), style = Tokens.Text.cardLabel.style().copy(fontSize = 10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t.sizes.size > 2) BasicText(androidx.compose.ui.text.buildAnnotatedString { append(item.size.label); if (place != null) { pushStyle(androidx.compose.ui.text.SpanStyle(color = Ink.muted)); append(if (place.second) ", a line on screen ${place.first}" else ", screen ${place.first}"); pop() } }, style = Tokens.Text.small.style(Ink.accent).copy(fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                else if (place != null) BasicText("screen ${place.first}", style = Tokens.Text.small.style(Ink.muted).copy(fontSize = 11.sp), maxLines = 1)
            }
            if (t.sizes.size > 2) Row {
                for (z in t.sizes) Box(Modifier.size(if (t.sizes.size > 4) 32.dp else 38.dp, 40.dp).clickable(role = Role.RadioButton, onClickLabel = z.label) { onSize(z) }.semantics { contentDescription = z.label + if (z == item.size) ", chosen" else "" }, Alignment.Center) { StyleSign(z, z == item.size) }
            }
            else if (t.sizes.size == 2) {
                val sh = RoundedCornerShape(6.dp)
                Row(Modifier.padding(end = 8.dp).height(22.dp).border(1.dp, Ink.cardBorder, sh)) {
                    for (s in t.sizes) {
                        val on = item.size == s
                        BasicText(s.label, Modifier.fillMaxHeight().background(if (on) Ink.accent else Color.Transparent, sh).clickable(role = Role.RadioButton) { onSize(s) }.padding(horizontal = 8.dp).wrapContentCentre(), Tokens.Text.small.style(if (on) Ink.onAccent else Ink.textSecondary).copy(fontSize = 11.sp))
                    }
                }
            }
            if (t.removable) Box(Modifier.size(34.dp).clickable(role = Role.Button, onClickLabel = "Remove ${t.label}", onClick = onRemove), Alignment.Center) {
                Box(Modifier.size(26.dp).border(1.dp, Ink.danger, CircleShape), Alignment.Center) { BasicText("−", style = Tokens.Text.bodyStrong.style(Ink.danger)) }
            } else BasicText(if (t.sizes.size > 2) "🔒" else "🔒 always on Home", Modifier.widthIn(min = 34.dp).semantics { contentDescription = "Always on Home" }, Tokens.Text.small.style(Ink.muted).copy(fontSize = 10.sp, textAlign = TextAlign.Center), maxLines = 1)
        }
        // The tile itself, still live; taps on it do nothing, and holding it lifts it.
        Box(Modifier.fillMaxWidth().heightIn(min = 24.dp)) {
            // A tile with nothing to draw now (the beat counter while nothing plays) says what it is, not an empty frame (26 Dec 2026).
            var drawn by remember(item.uid) { mutableStateOf(-1) }
            Box(Modifier.fillMaxWidth().onSizeChanged { drawn = it.height; onDrawn(it.height) }) { preview(item) }
            if (drawn == 0 && t.blurb.isNotEmpty()) BasicText("${t.blurb} Nothing to show right now.", Modifier.padding(horizontal = 8.dp, vertical = 6.dp), Tokens.Text.small.style(Ink.textSecondary))
            Box(
                Modifier.matchParentSize()
                    .pointerInput(item.uid) { detectDragGesturesAfterLongPress(onDragStart = { onLift() }, onDragEnd = onDrop, onDragCancel = onDrop) { c, d -> c.consume(); onDrag(d.y) } }
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { contentDescription = "" },
            )
        }
    }
}

/** The "Add a tile" drawer (h87 §4): four groups; a tile already on Home shows "On Home" at 60 %. */
@Composable
private fun AddDrawer(onHome: Set<HomeTile>, close: () -> Unit, add: (HomeTile) -> Unit) {
    Named(NameTag.ARRANGE_ADD)
    val all = HomeTile.entries.filter { it.removable && it.offered }
    val missing = all.count { it !in onHome }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText("Add a tile", Modifier.weight(1f).semantics { heading() }, Tokens.Text.bodyStrong.style().copy(fontSize = 17.sp))
            BasicText("$missing not on Home", Modifier.padding(end = 12.dp), Tokens.Text.small.style(Ink.muted))
            BasicText("Close", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = close).padding(horizontal = 4.dp).wrapContentCentre(), Tokens.Text.bodyStrong.style(Ink.accent))
        }
        for (g in listOf("PLAY", "TIME", "PEOPLE", "LISTENING")) {
            BasicText(g, Modifier.padding(top = 14.dp, bottom = 4.dp), Tokens.Text.cardLabel.style())
            for (t in all.filter { it.group == g }) {
                val here = t in onHome
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 4.dp).then(if (here) Modifier.graphicsLayer { alpha = 0.6f } else Modifier), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 52.dp, height = 40.dp).background(Ink.bg, RoundedCornerShape(8.dp)).border(1.dp, Ink.border, RoundedCornerShape(8.dp)), Alignment.Center) { StyleSign(t.defaultSize, false) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BasicText(t.label, style = Tokens.Text.bodyStrong.style(), maxLines = 1)
                            if (HomeLayoutPrefs.isNew(t) && !here) BasicText("NEW", Modifier.padding(start = 6.dp).background(Ink.cyan.copy(alpha = 0.15f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp), Tokens.Text.valueSmall.style(Ink.cyan).copy(fontSize = 9.sp))
                        }
                        BasicText(t.blurb, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 11.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    if (here) BasicText("On Home", style = Tokens.Text.small.style(Ink.muted))
                    else {
                        val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
                        BasicText("+ Add", Modifier.heightIn(min = 36.dp).border(1.dp, Ink.accent, pill).clickable(role = Role.Button, onClickLabel = "Add ${t.label}") { add(t) }.padding(horizontal = 14.dp).wrapContentCentre(), Tokens.Text.bodyStrong.style(Ink.accent).copy(fontSize = 13.sp))
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
