package org.beachsync.proto.ui.look

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import org.beachsync.proto.NameTag
import org.beachsync.proto.LookItem
import org.beachsync.proto.LookKind
import org.beachsync.proto.LookPiece
import org.beachsync.proto.LookPlan
import org.beachsync.proto.LookSize
import org.beachsync.proto.ui.*

/*
 * Arrange Home in the new look: Home itself, live, with a grip, its sizes and a cross on every piece, or its names only, for a quick reorder. The music, and everything above this page,
 * carries on. What the old Arrange Home could do (ArrangeHome.kt) is all here: hold a piece to lift it, a list that scrolls along under a drag, undo, and a question before anything is lost.
 */

private class Placed(val id: Int, val item: LookItem)

/** [player]: Now playing in a style, always first. [preview]: one piece as Home draws it. */
@Composable
internal fun LookArrange(player: @Composable (LookSize) -> Unit, preview: @Composable (LookItem) -> Unit, close: () -> Unit) {
    Named(NameTag.ARRANGE_V3)
    val ctx = LocalContext.current; val haptic = LocalHapticFeedback.current; val density = LocalDensity.current
    val ids = remember { intArrayOf(0) }
    fun placed(l: List<LookItem>) = l.map { Placed(ids[0]++, it) }
    val began = remember { LookLayout.items }
    val draft = remember { mutableStateListOf<Placed>().also { it.addAll(placed(began)) } }
    val played = remember { LookLayout.player }; var play by remember { mutableStateOf(played) }
    val now = draft.map { it.item }; val changed = now != began || play != played
    var names by rememberSaveable { mutableIntStateOf(0) }
    var ask by remember { mutableStateOf<Boolean?>(null) }   // true: leave without saving; false: back to how it comes
    var said by remember { mutableStateOf<Triple<Int, String, (() -> Unit)?>?>(null) }
    fun say(text: String, undo: (() -> Unit)?) { said = Triple(ids[0]++, text, undo) }
    LaunchedEffect(said?.first) { val k = said?.first ?: return@LaunchedEffect; delay(6000); if (said?.first == k) said = null }
    val leave = { if (changed) ask = true else close() }
    androidx.activity.compose.BackHandler { if (ask != null) ask = null else leave() }

    val scroll = rememberScrollState()
    val tops = remember { HashMap<Int, Float>() }; val highs = remember { HashMap<Int, Float>() }
    var lifted by remember { mutableStateOf<Int?>(null) }; var by by remember { mutableFloatStateOf(0f) }; var view by remember { mutableIntStateOf(0) }
    val gap = with(density) { GAP.toPx() }; val edge = with(density) { 72.dp.toPx() }; val calm = calm()
    // The lifted piece changes places with a neighbour once its middle passes the neighbour's middle.
    fun settle(id: Int) {
        while (true) {
            val i = draft.indexOfFirst { it.id == id }; if (i < 0) return
            val h = highs[id] ?: return; val top = tops[id] ?: return; val mid = top + by + h / 2
            val next = draft.getOrNull(i + 1); val prev = draft.getOrNull(i - 1)
            val nt = next?.let { tops[it.id] }; val pt = prev?.let { tops[it.id] }
            if (next != null && nt != null && mid > nt + (highs[next.id] ?: 0f) / 2) {
                val step = (highs[next.id] ?: 0f) + gap
                draft.add(i + 1, draft.removeAt(i)); tops[id] = top + step; tops[next.id] = nt - h - gap; by -= step
            } else if (prev != null && pt != null && mid < pt + (highs[prev.id] ?: 0f) / 2) {
                val step = (highs[prev.id] ?: 0f) + gap
                draft.add(i - 1, draft.removeAt(i)); tops[id] = top - step; tops[prev.id] = pt + h + gap; by += step
            } else return
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    fun lift(id: Int) { lifted = id; by = 0f; haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    fun drag(dy: Float) { val id = lifted ?: return; by += dy; settle(id) }
    fun drop() { lifted = null; by = 0f }
    // Held near the top or the bottom, the page moves along.
    LaunchedEffect(lifted) {
        val id = lifted ?: return@LaunchedEffect
        while (lifted == id) {
            withFrameNanos { }
            val top = (tops[id] ?: continue) + by - scroll.value; val end = top + (highs[id] ?: 0f)
            val v = if (top < edge && by < 0) -14f else if (end > view - edge && by > 0) 14f else 0f
            if (v != 0f) { val got = scroll.scrollBy(v); if (got != 0f) { by += got; settle(id) } }
        }
    }
    fun remove(p: Placed) { val i = draft.indexOf(p); if (i < 0) return; draft.removeAt(i); say("${p.item.name.substringBefore(",")} is off Home") { draft.add(i.coerceAtMost(draft.size), p) } }
    fun move(p: Placed, to: Int) { val i = draft.indexOf(p); if (i >= 0 && to in draft.indices && to != i) draft.add(to, draft.removeAt(i)) }
    fun resize(p: Placed, s: LookSize) { val i = draft.indexOf(p); if (i >= 0) draft[i] = Placed(p.id, p.item.copy(size = s)) }

    LookPage("Arrange Home", leave, scroll = scroll, onView = { view = it }, foot = {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            LookButton("Done", small = true) { if (changed) LookLayout.save(ctx, now, play); close() }
            if (now != LookPlan.HOME || play != LookPlan.PLAYER.first()) LookButton("Reset", Btn.TEXT, small = true) { ask = false }
            Spacer(Modifier.weight(1f))
            if (changed) LookButton("Cancel", Btn.TEXT, small = true) { leave() }
        }
    }, over = {
        said?.let { (_, text, undo) -> Toast(text, if (undo != null) "Undo" else null, { undo?.invoke(); said = null }, Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp)) }
        ask?.let { out ->
            if (out) LookAsk("Leave without saving?", "Home stays as it was.", "Leave", "Keep arranging", { ask = null; close() }) { ask = null }
            else LookAsk("Put Home back as it comes?", "Your own order goes. You can undo it right after.", "Put it back", "Keep mine", { ask = null; val was = draft.toList(); val style = play; draft.clear(); draft.addAll(placed(LookPlan.HOME)); play = LookPlan.PLAYER.first(); say("Home is as it comes") { draft.clear(); draft.addAll(was); play = style } }) { ask = null }
        }
    }) {
        LookText("Hold a piece, or pull its grip, to move it. The music carries on.")
        LookWords(listOf("As it looks", "Names only"), names, Modifier.padding(top = 4.dp, bottom = 10.dp)) { names = it; tops.clear(); highs.clear() }
        LookRow("Now playing", "Always first", min = 48.dp, lead = { Icon(Glyph.LOCK, 20.dp, Ink.muted) }, end = { Row { Styles(LookPlan.PLAYER, play, { it.label.lowercase() }) { play = it } } })
        if (names == 0) Still(null, { player(play) })
        Gap(GAP)
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(GAP)) {
            draft.toList().forEachIndexed { n, p -> key(p.id) {
                val up = lifted == p.id; val here by rememberUpdatedState(p); val others = now.filterIndexed { i, _ -> i != n }; val sizes = LookPlan.sizes(p.item, others)
                Column(
                    Modifier.fillMaxWidth().onGloballyPositioned { tops[p.id] = it.positionInParent().y; highs[p.id] = it.size.height.toFloat() }.zIndex(if (up) 1f else 0f)
                        .graphicsLayer { if (up) { translationY = by; if (!calm) { scaleX = 1.02f; scaleY = 1.02f }; shadowElevation = 24.dp.toPx(); shape = LIFT; clip = false } }
                        .then(if (up) Modifier.background(Ink.surface, LIFT).border(1.5.dp, Ink.accent, LIFT) else Modifier)
                        .semantics {
                            contentDescription = "${p.item.name}, place ${n + 1} of ${draft.size}, ${p.item.size.label}"
                            customActions = listOfNotNull(
                                if (n > 0) CustomAccessibilityAction("Move up") { move(here, n - 1); true } else null, if (n < draft.lastIndex) CustomAccessibilityAction("Move down") { move(here, n + 1); true } else null,
                                if (n > 0) CustomAccessibilityAction("Move to the top") { move(here, 0); true } else null, if (p.item.piece.removable) CustomAccessibilityAction("Take off Home") { remove(here); true } else null,
                                *sizes.filter { it != p.item.size }.map { s -> CustomAccessibilityAction("Make it ${word(p.item.piece, s)}") { resize(here, s); true } }.toTypedArray(),
                            )
                        },
                ) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).pointerInput(p.id) { detectDragGesturesAfterLongPress({ lift(p.id) }, { drop() }, { drop() }) { c, d -> c.consume(); drag(d.y) } }, verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(width = 36.dp, height = 48.dp).pointerInput(p.id) { detectDragGestures({ lift(p.id) }, { drop() }, { drop() }) { c, d -> c.consume(); drag(d.y) } }.clearAndSetSemantics {}, Alignment.CenterStart) { Icon(Glyph.GRIP, 20.dp, if (up) Ink.accent else Ink.muted) }
                        BasicText(p.item.name, Modifier.weight(1f), nameStyle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        // Every size it can have stands there; the one it has is bright.
                        if (sizes.size > 1) Styles(sizes, p.item.size, { word(p.item.piece, it) }) { resize(here, it) }
                        if (p.item.piece.removable) IconButton(Glyph.CROSS, "Take ${p.item.name} off Home", 18.dp, Ink.muted) { remove(here) }
                        else Box(Modifier.size(48.dp), Alignment.Center) { Icon(Glyph.LOCK, 18.dp, Ink.muted) }
                    }
                    if (names == 0) Still(p.item.piece.what, { preview(p.item) }, { lift(p.id) }, { drag(it) }, { drop() })
                }
            } }
        }
        val missing = LookPlan.missing(now)
        if (missing.isNotEmpty()) BasicText("Not on Home", Modifier.padding(top = 36.dp), large(L.head, 24f))
        for (k in LookKind.entries) {
            val of = missing.filter { it.piece.kind == k }; if (of.isEmpty()) continue
            LookGroup(k.label)
            for (i in of) LookRow(i.name, if (i.small) "The number alone, beside the other figures" else i.piece.what, word = "add", wordTint = Ink.accent) {
                // A figure joins the row of figures; anything else goes to the foot.
                val at = if (i.small) draft.indexOfLast { it.item.small }.let { if (it < 0) draft.size else it + 1 } else draft.size
                val p = Placed(ids[0]++, i); draft.add(at, p); say("${i.name.substringBefore(",")} is on Home, place ${at + 1}") { draft.removeAll { it.id == p.id } }
            }
        }
    }
}

/** The words for the styles, side by side in a row; the one it has is bright. */
@Composable
private fun Styles(all: List<LookSize>, on: LookSize, word: (LookSize) -> String, pick: (LookSize) -> Unit) {
    for (s in all) Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.RadioButton) { pick(s) }.padding(horizontal = 7.dp), Alignment.Center) {
        BasicText(word(s), style = whatStyle.copy(color = if (s == on) Ink.accent else Ink.muted), maxLines = 1)
    }
}

private val GAP = 10.dp
private val LIFT = RoundedCornerShape(18.dp)

private fun word(p: LookPiece, s: LookSize) = if (p == LookPiece.LIVE && s == LookSize.FULL) "wide" else if (p == LookPiece.CLOCK && s == LookSize.FULL) "card" else s.label.lowercase()

/** A piece as Home draws it, live, but nothing in it answers a tap: holding it lifts it. A piece with nothing to show just now says [what] it is. */
@Composable
private fun Still(what: String?, content: @Composable () -> Unit, lift: (() -> Unit)? = null, drag: (Float) -> Unit = {}, drop: () -> Unit = {}) {
    var high by remember { mutableIntStateOf(-1) }
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().onSizeChanged { high = it.height }.clearAndSetSemantics {}) { content() }
        if (high == 0 && what != null) LookText("$what. Nothing to show right now.", tint = Ink.muted)
        val l by rememberUpdatedState(lift); val g by rememberUpdatedState(drag); val d by rememberUpdatedState(drop)
        Box(Modifier.matchParentSize().then(if (lift == null) Modifier else Modifier.pointerInput(Unit) { detectDragGesturesAfterLongPress({ l?.invoke() }, { d() }, { d() }) { c, m -> c.consume(); g(m.y) } }).pointerInput(Unit) { detectTapGestures { } })
    }
}

/** A question over the page. The way that loses something is plain text; staying is the filled button. */
@Composable
internal fun LookAsk(title: String, what: String, yes: String, no: String, go: () -> Unit, stay: () -> Unit) = Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).pointerInput(Unit) { detectTapGestures { stay() } }, Alignment.Center) {
    Named(NameTag.QUESTION_V3)
    LookCard(Modifier.widthIn(max = 380.dp).padding(horizontal = 32.dp).pointerInput(Unit) { detectTapGestures { } }) {
        BasicText(title, style = large(L.head, 27f)); LookText(what)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) { LookButton(no, small = true, onClick = stay); LookButton(yes, Btn.TEXT, small = true, onClick = go) }
    }
}
