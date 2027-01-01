package org.beachsync.proto.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.NewLook

/*
 * The pages behind "Post an event" (user, 1 Jan 2027: post more than once, in designs that are kept, used again and changed, and on paper): all designs, one being changed, and posters and stickers.
 * DesignPlan.kt is the rules, DesignStore.kt keeps them, DesignDraw.kt draws them.
 */

/** The event's photo, small, for previews; null while it's read and without one. */
@Composable
internal fun rememberSmallPhoto(e: StationEvent, part: Int = 4): Bitmap? { val ctx = LocalContext.current; val now by rememberUpdatedState(e); return produceState<Bitmap?>(null, e.id, e.photo, part) { value = if (e.photo > 0) EventStore.photo(ctx, now, part = part) else null }.value }

/** A design on this very event, [wide] across. */
@Composable
internal fun DesignView(e: StationEvent, p: Poster, d: Design, on: DesignSheet, tint: Int, photo: Bitmap?, wide: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current; val px = with(LocalDensity.current) { wide.roundToPx() }.coerceIn(8, 1080)
    val b by produceState<ImageBitmap?>(null, e, p, d, on.kind, on.h, on.round, tint, photo, px) { value = withContext(Dispatchers.Default) { runCatching { Drawing(ctx, p, e, d, on, tint, photo).bitmap(px).asImageBitmap() }.getOrNull() } ?: value }
    val m = modifier.size(wide, wide * on.h / on.w)
    Box(if (on.round) m else m.background(Ink.surface)) { b?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } }
}

/** Designs side by side, a swipe apart: a tap uses one. The listener's own come first. */
@Composable
internal fun DesignRail(e: StationEvent, p: Poster, kind: DesignKind, tint: Int, high: Dp, pick: (Design) -> Unit, all: () -> Unit) {
    val used = DesignStore.inUse(e, kind); val list = DesignStore.own + DesignPlan.ready(e.photo > 0); val photo = rememberSmallPhoto(e, 8); val on = DesignPlan.sheet(kind)
    val at = rememberLazyListState(list.indexOfFirst { it.id == used.id }.coerceAtLeast(0))
    LazyRow(Modifier.fillMaxWidth().height(high), at, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        items(list, key = { it.id }) { d -> val mine = d.id == used.id
            Box(Modifier.fillMaxHeight().selectable(mine, role = Role.RadioButton) { pick(d) }.border(if (mine) 3.dp else 1.dp, if (mine) Color(tint) else Ink.grid).padding(3.dp).semantics { contentDescription = "Design: ${d.name}" }, Alignment.Center) { DesignView(e, p, d, on, tint, photo, (high - 6.dp) * on.w / on.h) }
        }
        item { Box(Modifier.fillMaxHeight().widthIn(min = 72.dp).clickable(role = Role.Button, onClick = all).border(1.dp, Ink.grid).padding(horizontal = 12.dp), Alignment.Center) { BasicText("All, edit", style = Tokens.Text.body.style(Color(tint))) } }
    }
}

private fun full(ctx: Context): Boolean { if (DesignStore.own.size < DesignPlan.OWN_MAX) return false; say(ctx, "You have ${DesignPlan.OWN_MAX} designs. Delete one first."); return true }

// ---- All designs ----

@Composable
internal fun DesignsPage(e: StationEvent, p: Poster, kind: DesignKind, tint: Int, back: () -> Unit, turn: (DesignKind) -> Unit, edit: (Design) -> Unit, print: () -> Unit) {
    Named(NameTag.EVENT_DESIGNS)
    val ctx = LocalContext.current; val used = DesignStore.inUse(e, kind); val on = DesignPlan.sheet(kind); val photo = rememberSmallPhoto(e); val paper = kind == DesignKind.POSTER || kind == DesignKind.STICKER
    EventPage("Designs", back, if (paper) "Print ${kind.many}" else "Use it for ${kind.many}", press = if (paper) print else back) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) { for (k in DesignKind.entries) Chip(k.label, k == kind, Color(tint)) { turn(k) } }
        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics { contentDescription = "${used.name}, in use for ${kind.many}" }, Alignment.Center) { DesignView(e, p, used, on, tint, photo, minOf(330.dp * on.w / on.h, 270.dp)) }
        BasicText(used.name, style = Tokens.Text.bodyStrong.style().copy(fontSize = 19.sp))
        val n = DesignStore.log.count { it.event == e.id && it.design == used.id && it.kind == kind }
        if (n > 0) Small(DesignPlan.timesWord(n) + " for this event")
        if (used.own) {
            EventLine("Edit it", "Layout, colours, words, and where the photo sits") { edit(used) }
            EventLine("Make a copy", "To change, and keep this one as it is") { if (!full(ctx)) { val d = DesignPlan.copy(used, DesignStore.own, System.currentTimeMillis()); DesignStore.put(ctx, d); DesignStore.use(ctx, e.id, kind, d.id); edit(d) } }
        } else EventLine("Make it yours", "Change it, and keep it for other events") { if (!full(ctx)) edit(used) }
        @Composable fun grid(l: List<Design>) = BoxWithConstraints(Modifier.fillMaxWidth()) {
            val n3 = if (maxWidth > 520.dp) 5 else 3; val wide = (maxWidth - 12.dp * (n3 - 1)) / n3
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { for (row in l.chunked(n3)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { for (d in row) key(d.id) { val mine = d.id == used.id
                Column(Modifier.width(wide).selectable(mine, role = Role.RadioButton) { DesignStore.use(ctx, e.id, kind, d.id) }, Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.border(if (mine) 3.dp else 1.dp, if (mine) Ink.accent else Ink.border).padding(3.dp)) { DesignView(e, p, d, on, tint, photo, wide - 6.dp) }
                    BasicText(d.name, style = Tokens.Text.small.style(if (mine) Ink.text else Ink.textSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                } } } }
        }
        Head("Yours"); if (DesignStore.own.isEmpty()) Small("None yet. Change one below, and it’s kept here for every event.") else grid(DesignStore.own)
        Head("Ready made"); grid(DesignPlan.ready(e.photo > 0)); Spacer(Modifier.height(12.dp))
    }
}

// ---- One design ----

/** Changes are kept as they're made: nothing to save, and a way back to how it was. [start]: one of their own, or one that came with Brocast, which becomes their own with the first change. */
@Composable
internal fun DesignEditor(e: StationEvent, p: Poster, kind: DesignKind, start: Design, tint: Int, done: () -> Unit) {
    Named(NameTag.EVENT_DESIGN)
    val ctx = LocalContext.current; val from = remember { if (start.own) start else DesignPlan.copy(start, DesignStore.own, System.currentTimeMillis()) }
    var d by remember { mutableStateOf(from) }; var kept by remember { mutableStateOf<Design?>(if (start.own) start else null) }; var shown by remember { mutableStateOf(kind) }; var sure by remember { mutableStateOf(false) }
    fun keep() { if (d == (kept ?: from)) return; val x = d.copy(name = d.name.trim().ifEmpty { from.name }, line = d.line.trim()); DesignStore.put(ctx, x); if (kept == null) DesignStore.use(ctx, e.id, kind, x.id); kept = d }
    LaunchedEffect(d) { delay(600); keep() }
    val leave = { keep(); done() }; BackHandler(onBack = leave)
    val photo = rememberSmallPhoto(e, 2); val tints = Color(tint); val i = WindowInsets.safeDrawing.asPaddingValues()
    Column(Modifier.fillMaxSize().background(Ink.bg).padding(i).imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { TextKey(if (NewLook.on) "Back" else "‹ Back", Ink.text, leave); TextKey("Done", Ink.accent, leave) }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val side = maxWidth > maxHeight
            @Composable fun look(m: Modifier) = Column(m, horizontalAlignment = Alignment.CenterHorizontally) {
                Row { for (k in DesignKind.entries) Chip(k.label, k == shown, tints) { shown = k } }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), Alignment.Center) {
                    val on = DesignPlan.sheet(shown); val wide = minOf(maxWidth, maxHeight * on.w / on.h); val moves = d.ground == DesignGround.PHOTO && photo != null
                    val foot = remember(d.layout, d.parts, d.size, d.line, d.ground, photo, shown) { runCatching { Drawing(ctx, p, e, d, on, tint, photo).foot }.getOrDefault(on.h) }
                    DesignView(e, p, d, on, tint, photo, wide, Modifier.semantics { contentDescription = "The design, as a ${shown.label.lowercase()}" }.then(if (!moves) Modifier else Modifier.pointerInput(photo, shown, foot) {
                        detectTransformGestures { _, pan, zoom, _ -> val b = photo ?: return@detectTransformGestures; d = DesignPlan.moved(d, pan.x / size.width, pan.y / (size.width * foot / on.w), zoom, b.width, b.height, on.w / foot) }
                    }))
                }
            }
            @Composable fun tools(m: Modifier) = Column(m.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
                @OptIn(ExperimentalLayoutApi::class) @Composable fun <T> pick(all: List<T>, now: T, label: (T) -> String, set: (T) -> Unit) = FlowRow(Modifier.fillMaxWidth()) { for (x in all) Chip(label(x), x == now, tints) { set(x) } }
                Head("Layout"); pick(DesignLayout.entries, d.layout, { it.label }) { d = d.copy(layout = it) }
                Head("Background"); pick(DesignGround.entries.filter { it != DesignGround.PHOTO || e.photo > 0 || d.ground == it }, d.ground, { it.label }) { d = d.copy(ground = it) }
                if (e.photo == 0L) Small("This event has no photo. Add one on the page before, and it can go behind the words.")
                if (d.ground == DesignGround.PHOTO && photo != null) {
                    Small("Drag the photo in the picture to move it, or pinch to bring it closer.")
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                        PickChip("Closer", null, false, Modifier.weight(1f)) { d = d.copy(zoom = (d.zoom * 1.2f).coerceAtMost(4f)) }; PickChip("Further", null, false, Modifier.weight(1f)) { d = d.copy(zoom = (d.zoom / 1.2f).coerceAtLeast(1f)) }
                        PickChip("Middle", null, false, Modifier.weight(1f)) { d = d.copy(x = .5f, y = .5f, zoom = 1f) }
                    }
                }
                if (DesignPlan.coloured(d)) { Head("Colour"); Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Chip("The station’s", d.colour == null, tints) { d = d.copy(colour = null) }
                    for ((name, v) in StationColour.PALETTE) { val rgb = (v and 0xFFFFFF).toInt(); val mine = d.colour == rgb
                        Box(Modifier.size(48.dp).selectable(mine, role = Role.RadioButton) { d = d.copy(colour = rgb) }.semantics { contentDescription = name }.padding(6.dp).border(if (mine) 3.dp else 0.dp, if (mine) Ink.text else Color.Transparent, CircleShape).padding(if (mine) 5.dp else 2.dp).background(Color(v), CircleShape)) }
                } }
                Head("The name"); pick(listOf(0, 1, 2), d.size, { listOf("Small", "Medium", "Large")[it] }) { d = d.copy(size = it) }
                Head("What it says"); for (row in DesignPart.entries.chunked(2)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { for (x in row) TickChip(x.label, x in d.parts, Modifier.weight(1f)) { on -> d = d.copy(parts = if (on) d.parts + x else d.parts - x) } }
                if (DesignPart.WHEN !in d.parts) Small("Without the date it fits any event, for stickers that stay up.")
                if (DesignPart.CODE in d.parts) Small("The code is for a phone that has Brocast: it opens this station.")
                Head("A line of your own"); Typed(d.line, "Bring a blanket", "A line of your own") { d = d.copy(line = EventPlan.typed(it, DesignPlan.LINE_MAX)) }
                Head("The design’s name"); Typed(d.name, from.name, "The design’s name") { d = d.copy(name = EventPlan.typed(it, DesignPlan.NAME_MAX)) }
                Small("Kept as you go, for all your events.")
                if (d != from) EventLine("Undo all changes", "Back to how it was when you opened it") { d = from }
                if (start.own || kept != null) { if (!sure) EventLine("Delete this design", null) { sure = true } else { EventLine("Yes, delete it", "What you’ve posted stays where you posted it") { kept = d; DesignStore.delete(ctx, d.id); done() }; EventLine("Keep it", null) { sure = false } } }
                Spacer(Modifier.height(24.dp))
            }
            if (side) Row(Modifier.fillMaxSize()) { look(Modifier.weight(.45f).fillMaxHeight()); tools(Modifier.weight(.55f).fillMaxHeight()) } else Column(Modifier.fillMaxSize()) { look(Modifier.fillMaxWidth().weight(.46f)); tools(Modifier.fillMaxWidth().weight(.54f)) }
        }
    }
}

// ---- Paper ----

/** Hands the PDF that's there to Android's own printing, which can also keep it as a file. */
private class PaperOut(private val ctx: Context, private val name: String) : PrintDocumentAdapter() {
    override fun onLayout(old: PrintAttributes?, new: PrintAttributes?, cancel: CancellationSignal?, done: LayoutResultCallback, extras: Bundle?) {
        if (cancel?.isCanceled == true) done.onLayoutCancelled() else done.onLayoutFinished(PrintDocumentInfo.Builder(name).setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO).setPageCount(1).build(), old != new)
    }
    override fun onWrite(pages: Array<out PageRange>?, to: ParcelFileDescriptor, cancel: CancellationSignal?, done: WriteResultCallback) {
        runCatching { AppFile.print(ctx).inputStream().use { a -> ParcelFileDescriptor.AutoCloseOutputStream(to).use { a.copyTo(it) } } }.fold({ done.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) }, { done.onWriteFailed(null) })
    }
}

@Composable
internal fun PrintPage(e: StationEvent, p: Poster, stickers: Boolean, tint: Int, back: () -> Unit, turn: (Boolean) -> Unit, designs: () -> Unit) {
    Named(NameTag.EVENT_PRINT)
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); var paper by remember { mutableStateOf(DesignPlan.paperIn(java.util.Locale.getDefault().country)) }; var size by remember { mutableFloatStateOf(DesignPlan.STICKERS[1]) }; var round by remember { mutableStateOf(false) }
    val kind = if (stickers) DesignKind.STICKER else DesignKind.POSTER; val d = DesignStore.inUse(e, kind); val job = PrintJob(stickers, paper, size, round); var busy by remember { mutableStateOf(false) }; val tints = Color(tint)
    fun make(then: suspend () -> Unit) { if (busy) return; busy = true; scope.launch { try { if (writePaper(ctx, e, p, d, job, tint)) then() else say(ctx, "It couldn’t be made. Is the phone full?") } finally { busy = false } } }
    val count = DesignPlan.grid(paper, size).count
    EventPage("Posters and stickers", back, if (busy) "Getting it ready…" else "Print, or save as PDF", !busy, {
        make {
            val media = when (paper) { Paper.A4 -> PrintAttributes.MediaSize.ISO_A4; Paper.LETTER -> PrintAttributes.MediaSize.NA_LETTER; Paper.A3 -> PrintAttributes.MediaSize.ISO_A3 }
            if (runCatching { ctx.getSystemService(PrintManager::class.java).print("Brocast ${kind.many}", PaperOut(ctx.applicationContext, "Brocast ${kind.many}.pdf"), PrintAttributes.Builder().setMediaSize(media).setColorMode(PrintAttributes.COLOR_MODE_COLOR).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build()) }.isFailure) say(ctx, "This phone can’t print. Share the PDF instead.")
        }
    }) {
        Row { Chip("Poster", !stickers, tints) { turn(false) }; Chip("Stickers", stickers, tints) { turn(true) } }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 10.dp), Alignment.Center) {
            val wide = minOf(maxWidth, 340.dp * paper.w / paper.h); val px = with(LocalDensity.current) { wide.roundToPx() }.coerceIn(8, 1080)
            val b by produceState<ImageBitmap?>(null, e, p, d, job, tint, px) { value = paperPicture(ctx, e, p, d, job, tint, px)?.asImageBitmap() ?: value }
            Box(Modifier.size(wide, wide * paper.h / paper.w).background(Color.White).border(1.dp, Ink.border).semantics { contentDescription = if (stickers) "A sheet of $count stickers, ${d.name}" else "The poster, ${d.name}" }) { b?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) } }
        }
        EventLine("Design: ${d.name}", "Pick another, or edit it", designs)
        Head("Paper"); Row { for (x in Paper.entries) Chip(x.label, x == paper, tints) { paper = x } }
        if (stickers) {
            Head("Size"); Row { for (z in DesignPlan.STICKERS) Chip("${(z / 10).let { if (it % 1f == 0f) "${it.toInt()}" else "$it" }} cm", z == size, tints) { size = z } }
            Head("Shape"); Row { Chip("Square", !round, tints) { round = false }; Chip("Round", round, tints) { round = true } }
            Small("$count on a sheet, with a thin line to cut along. Print on sticker paper, at 100 %.")
        } else Small("Most printers leave a thin white edge.")
        Column {
            EventLine("Share the PDF", "To a print shop, or to yourself", if (busy) null else ({ make { if (!AppFile.sendPrint(ctx)) say(ctx, "It couldn’t be shared. Try again.") } }))
            EventLine(if (stickers) "Save one sticker as a picture" else "Save the poster as a picture", if (stickers && round) "Clear corners, for a sticker shop or a chat" else "In your photos, large enough to print", if (busy) null else ({
                busy = true; scope.launch { try { val b = designPicture(ctx, e, p, d, job.sheet, tint, if (stickers) 1500 else 2480); say(ctx, if (b != null && withContext(Dispatchers.IO) { keepPicture(ctx, b, p.station + if (stickers) " sticker" else "", png = stickers) }) "In your photos, under Brocast" else "It couldn’t be saved. Is the phone full?") } finally { busy = false } }
            }))
        }
    }
}

/** The way to the designs, on the strips page: the two that are in use, as they look for this event. */
@Composable
internal fun DesignBar(e: StationEvent, p: Poster, tint: Int, high: Dp, modifier: Modifier, go: () -> Unit) {
    val photo = rememberSmallPhoto(e, 8); val post = DesignStore.inUse(e, DesignKind.POST); val story = DesignStore.inUse(e, DesignKind.STORY); val z = high - 14.dp
    Row(modifier.fillMaxWidth().height(high).clickable(onClickLabel = "pick or edit the designs", role = Role.Button, onClick = go).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        for ((k, d) in listOf(DesignKind.POST to post, DesignKind.STORY to story)) { val on = DesignPlan.sheet(k); DesignView(e, p, d, on, tint, photo, z * on.w / on.h, Modifier.border(1.dp, Ink.grid)) }
        Column(Modifier.weight(1f).padding(start = 6.dp)) {
            BasicText("Designs", Modifier.semantics { heading() }, Tokens.Text.bodyStrong.style().copy(fontSize = 17.sp), maxLines = 1)
            BasicText(if (post.id == story.id) post.name else "Post: ${post.name}. Story: ${story.name}", style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        BasicText("Change ›", style = Tokens.Text.body.style(Color(tint)), maxLines = 1)
    }
}
