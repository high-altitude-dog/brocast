package org.beachsync.proto.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.beachsync.proto.NameTag
import org.beachsync.proto.OwnStation
import org.beachsync.proto.OwnStation.OwnSet
import org.beachsync.proto.OwnStation.Step
import org.beachsync.proto.OwnStationPlan
import org.beachsync.proto.Pic
import org.beachsync.proto.ui.look.Btn
import org.beachsync.proto.ui.look.LookButton
import org.beachsync.proto.ui.look.LookPage
import org.beachsync.proto.ui.look.LookSwitch
import org.beachsync.proto.ui.look.NewLook

/*
 * The pictures of your own station, and a set's own page (27 Dec 2026; the user: "uploading some music files and photos and adding text to fields"). Both looks
 * use these pages; each keeps its own frame, fields and buttons. A picture goes to listeners in three crops (engine/photos.js): what's drawn here is cut by the
 * same rule as what is sent, so it is what they'll see.
 */

/** Set [no]'s whole picture, or the station's (0), read off the main thread; null until then, or without one. */
@Composable
internal fun ownPicture(no: Int, pic: Pic?): ImageBitmap? {
    val ctx = LocalContext.current
    val b by produceState<ImageBitmap?>(null, no, pic?.rev) {
        value = if (pic == null) null else withContext(Dispatchers.IO) { runCatching { android.graphics.BitmapFactory.decodeFile(OwnStation.pictureFile(ctx, no).path)?.asImageBitmap() }.getOrNull() } ?: value
    }
    return if (pic == null) null else b
}

/** [b] as listeners see it in a frame of this shape, with the point [x], [y] kept. */
@Composable
internal fun Cropped(b: ImageBitmap, x: Float, y: Float, modifier: Modifier) = Canvas(modifier) {
    val r = OwnStationPlan.crop(b.width, b.height, size.width / size.height, x, y)
    drawImage(b, IntOffset(r[0], r[1]), IntSize(r[2], r[3]), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium)
}

/** The picker of the phone's photos: the app sees only the one that's picked, and needs no permission. */
@Composable
internal fun rememberPhotoPicker(no: Int, picked: (Boolean) -> Unit): () -> Unit {
    val ctx = LocalContext.current; val then by rememberUpdatedState(picked)
    val l = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u: Uri? -> if (u != null) OwnStation.setPicture(ctx, no, u) { then(it) } }
    return { l.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

@Composable
private fun WordButton(text: String, tint: Color = Ink.accent, go: () -> Unit) = Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = go).padding(end = 18.dp), Alignment.CenterStart) { BasicText(text, style = Tokens.Text.bodyStrong.style(tint)) }

/** A frame with a sun and hills, drawn thin: where a picture goes. */
@Composable
internal fun PhotoMark(c: Color, dp: Int) = Canvas(Modifier.size(dp.dp)) {
    val u = size.width / 24f; val st = Stroke(1.6f * u, cap = StrokeCap.Round)
    drawRoundRect(c, Offset(2.5f * u, 4.5f * u), androidx.compose.ui.geometry.Size(19 * u, 15 * u), androidx.compose.ui.geometry.CornerRadius(3 * u), style = st)
    drawCircle(c, 1.7f * u, Offset(8 * u, 9.5f * u), style = st)
    val p = androidx.compose.ui.graphics.Path().apply { moveTo(3 * u, 17.5f * u); lineTo(9 * u, 13 * u); lineTo(12.5f * u, 16 * u); lineTo(16.5f * u, 11.5f * u); lineTo(21 * u, 16 * u) }
    drawPath(p, c, style = Stroke(1.6f * u, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
}

/** The wide picture at the top of a set's page, with the names on it as listeners see them; without one, the way to add it. */
@Composable
private fun PictureFrame(no: Int, title: String, artist: String, add: () -> Unit, place: () -> Unit) {
    val own = OwnStation.picOf(no); val station = OwnStation.picture; val shape = RoundedCornerShape(18.dp)
    val mine = ownPicture(no, own); val theirs = if (own == null && no != 0) ownPicture(0, station) else null
    val shown = mine ?: theirs; val pic = if (mine != null) own else station
    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(Ink.surface).then(if (shown == null) Modifier.border(1.5.dp, Ink.accent.copy(alpha = 0.5f), shape) else Modifier)
            .clickable(role = Role.Button, onClickLabel = if (own == null) "add a photo" else "choose what stays in view", onClick = if (own == null) add else place)
            .semantics(mergeDescendants = true) { contentDescription = if (own != null) (if (no == 0) "The station’s picture" else "This set’s photo") else if (theirs != null) "The station’s picture, until this set has a photo" else "No photo yet" },
    ) {
        if (shown != null && pic != null) {
            Cropped(shown, pic.x, pic.y, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.78f))))
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 16.dp, vertical = 13.dp)) {
                BasicText(title, style = Tokens.Text.screenTitle.style(Color.White).copy(fontSize = 21.sp, lineHeight = 25.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (artist.isNotEmpty()) BasicText(artist, style = Tokens.Text.body.style(Color.White.copy(alpha = 0.82f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else Column(Modifier.align(Alignment.Center).padding(16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            PhotoMark(Ink.accent, 34)
            BasicText("Add a photo", style = Tokens.Text.bodyStrong.style(Ink.accent).copy(fontSize = 18.sp))
            BasicText(if (no == 0) "Listeners see it when a set has none" else "Listeners see it while this set plays", style = Tokens.Text.small.style(Ink.textSecondary))
        }
    }
}

/** The page's frame, fields and buttons, each look's own. */
@Composable
private fun Frame(title: String?, back: () -> Unit, foot: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) =
    if (NewLook.on) LookPage(title, back, foot = foot) { content() } else OwnPage(title ?: "Your sets", back, foot, content)

@Composable
private fun Main(text: String, on: Boolean = true, go: () -> Unit) = if (NewLook.on) LookButton(text, enabled = on, onClick = go) else OwnGo(text, on, go)

@Composable
private fun Other(text: String, go: () -> Unit) = if (NewLook.on) LookButton(text, Btn.TEXT, onClick = go)
    else Box(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClick = go), Alignment.Center) { BasicText(text, style = Tokens.Text.body.style(Ink.textSecondary)) }

@Composable
private fun Label(text: String) = if (NewLook.on) BasicText(text, Modifier.padding(top = 14.dp), Tokens.Text.small.style(Ink.textSecondary)) else BasicText(text.uppercase(), style = Tokens.Text.cardLabel.style())

@Composable
private fun Words(value: String, hint: String, label: String, change: (String) -> Unit) = if (NewLook.on) org.beachsync.proto.ui.look.LookTyped(value, hint, label, set = change) else OwnField(value, hint, label, change)

/**
 * A set's own page: its photo with its names on it, as listeners see it, the names to change, and what the file is. [next]: goes on to the next set, if there is one.
 * What's typed is kept when the page is left, whichever way.
 */
@Composable
internal fun OwnSetPage(s: OwnSet, next: (() -> Unit)?, close: () -> Unit) {
    Named(NameTag.OWN_SET)
    var title by remember(s.no) { mutableStateOf(s.title) }
    var artist by remember(s.no) { mutableStateOf(s.artist) }
    var placing by remember(s.no) { mutableStateOf(false) }
    var unread by remember(s.no) { mutableStateOf(false) }
    var sure by remember(s.no) { mutableStateOf(false) }
    val keep = { if (title.trim() != s.title || artist.trim() != s.artist) OwnStation.edit(s.no, title, artist) }
    val pick = rememberPhotoPicker(s.no) { ok -> unread = !ok; if (ok) placing = true }
    BackHandler { keep(); close() }
    if (placing && s.pic != null) { PlacePage(s.no, pick) { placing = false }; return }
    val failed = s.step == Step.FAILED
    Frame(if (NewLook.on) null else "Your sets", { keep(); close() }, {
        Main("Done") { keep(); close() }
        if (next != null && !failed) Other("Next set") { keep(); next() }
    }) {
        if (failed) {
            BasicText(s.title, style = Tokens.Text.screenTitle.style().copy(fontSize = 26.sp))
            BasicText(setTrouble(s), style = Tokens.Text.body.style(Ink.warn))
        } else {
            PictureFrame(s.no, title.ifBlank { s.title }, artist, pick) { placing = true }
            if (s.pic != null) Row { WordButton("Another photo", go = pick); WordButton("What stays in view") { placing = true }; WordButton("Take it off", Ink.textSecondary) { OwnStation.noPicture(s.no) } }
            else if (OwnStation.picture != null) WordButton("Add a photo of its own", go = pick)
            if (unread) BasicText("That picture can’t be read. Try another one.", style = Tokens.Text.body.style(Ink.warn))
            Label("Title"); Words(title, "Title", "Title") { title = it.take(200) }
            Label("Artist"); Words(artist, "Who made it", "Artist") { artist = it.take(200) }
            val kind = listOf(if (s.kbps > 0) "${s.format} ${s.kbps}" else s.format, if (s.seconds > 0) setLasts(s.seconds) else "", if (s.pic?.fromFile == true) "photo from the file" else "").filter { it.isNotEmpty() }.joinToString(" · ")
            BasicText(kind, Modifier.padding(top = 6.dp), Tokens.Text.small.style(Ink.muted))
            if (s.out) BasicText("Listeners get a change when you publish again.", style = Tokens.Text.small.style(Ink.muted))
        }
        WordButton(if (sure) "Tap again to leave it out" else "Leave this set out", if (sure) Ink.warn else Ink.textSecondary) { if (sure) { OwnStation.remove(s.no); close() } else sure = true }
    }
}

/** What stays in view: the whole picture with a ring to put on what matters, and the three ways that listeners see it, changing as it moves. */
@Composable
internal fun PlacePage(no: Int, another: () -> Unit, done: () -> Unit) {
    Named(NameTag.OWN_PLACE)
    val pic = OwnStation.picOf(no) ?: return done()
    val b = ownPicture(no, pic)
    var x by remember(pic.rev) { mutableFloatStateOf(pic.x) }; var y by remember(pic.rev) { mutableFloatStateOf(pic.y) }
    val me = OwnStation.sets.firstOrNull { it.no == no }
    // The rest of the same artist's sets, as far as they have none.
    val alike = if (me == null || me.artist.isBlank()) emptyList() else OwnStation.sets.filter { it.no != no && it.artist.equals(me.artist, true) && it.step != Step.FAILED && it.pic == null }
    var also by remember(no) { mutableStateOf(true) }
    BackHandler(onBack = done)
    Frame(if (NewLook.on) "What stays in view" else "Back", done, {
        Main("Use it", b != null) { OwnStation.place(no, x, y, if (also) alike.map { it.no } else emptyList()); done() }
        Other("Another photo", another)
    }) {
        if (!NewLook.on) BasicText("What stays in view", style = Tokens.Text.screenTitle.style().copy(fontSize = 26.sp))
        BasicText("Put the ring on what matters. Phones cut the photo to fit their screen, around that point.", style = Tokens.Text.body.style(Ink.textSecondary))
        if (NewLook.on) Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().heightIn(max = 320.dp), Alignment.Center) {
            val ratio = pic.w / pic.h.toFloat()
            Canvas(
                Modifier.heightIn(max = 320.dp).aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 0.95f).clip(RoundedCornerShape(14.dp)).background(Ink.surface).pointerInput(pic.rev) {
                    fun at(p: Offset) { x = (p.x / size.width).coerceIn(0f, 1f); y = (p.y / size.height).coerceIn(0f, 1f) }
                    awaitEachGesture { val d = awaitFirstDown(); d.consume(); at(d.position); drag(d.id) { it.consume(); at(it.position) } }
                }.semantics {
                    contentDescription = "The whole photo. The ring is ${(x * 100).toInt()} percent across and ${(y * 100).toInt()} percent down."
                    customActions = listOf(
                        CustomAccessibilityAction("Move up") { y = (y - 0.1f).coerceAtLeast(0f); true }, CustomAccessibilityAction("Move down") { y = (y + 0.1f).coerceAtMost(1f); true },
                        CustomAccessibilityAction("Move left") { x = (x - 0.1f).coerceAtLeast(0f); true }, CustomAccessibilityAction("Move right") { x = (x + 0.1f).coerceAtMost(1f); true },
                    )
                },
            ) {
                if (b != null) {
                    drawImage(b, IntOffset.Zero, IntSize(b.width, b.height), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium)
                    val c = Offset(x * size.width, y * size.height)
                    drawCircle(Color.Black.copy(alpha = 0.45f), 25.dp.toPx(), c, style = Stroke(5.dp.toPx())); drawCircle(Color.White, 25.dp.toPx(), c, style = Stroke(2.dp.toPx())); drawCircle(Color.White, 3.dp.toPx(), c)
                }
            }
        }
        BasicText("How listeners see it", Modifier.padding(top = 10.dp, bottom = 2.dp), Tokens.Text.small.style(Ink.textSecondary))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.Top) {
            for ((ratio, w, name) in listOf(Triple(1f, 3f, "Lists"), Triple(9f / 16f, 1.7f, "Full"), Triple(16f / 9f, 5.3f, "Wide"))) Column(Modifier.weight(w), Arrangement.spacedBy(5.dp)) {
                val m = Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(9.dp)).background(Ink.surface)
                if (b != null) Cropped(b, x, y, m) else Box(m)
                BasicText(name, style = Tokens.Text.small.style(Ink.muted).copy(fontSize = 12.sp), maxLines = 1)
            }
        }
        if (alike.isNotEmpty() && me != null) {
            val text = if (alike.size == 1) "Also for the other set by ${me.artist}" else "Also for the ${alike.size} other sets by ${me.artist}"
            if (NewLook.on) LookSwitch(text, null, also) { also = it } else SwitchRow(text, "", also) { also = it }
        }
        BasicText("Only the picture goes out: not where, when or with what it was taken.", Modifier.padding(top = 8.dp), Tokens.Text.small.style(Ink.muted))
    }
}

/** On the station's name page: one picture for the sets that have none. */
@Composable
internal fun StationPictureRow(open: () -> Unit) {
    val pic = OwnStation.picture; val b = ownPicture(0, pic); val sets = OwnStation.sets.filter { it.step != Step.FAILED }; val bare = sets.count { it.pic == null }
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(vertical = 6.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(72.dp).clip(shape).background(Ink.surface).then(if (b == null) Modifier.border(1.5.dp, Ink.accent.copy(alpha = 0.5f), shape) else Modifier), Alignment.Center) {
            if (b != null && pic != null) Cropped(b, pic.x, pic.y, Modifier.fillMaxSize()) else PhotoMark(Ink.accent, 28)
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            BasicText(if (pic == null) "Add a picture" else "The station’s picture", style = Tokens.Text.bodyStrong.style(if (pic == null) Ink.accent else Ink.text))
            BasicText(
                when { sets.isEmpty() -> "For sets without a photo of their own"; bare == 0 -> "Every set has a photo, so it isn’t needed now"; bare == sets.size -> "It shows while your sets play, unless one has a photo of its own"; else -> "For the ${setCount(bare)} without a photo of ${if (bare == 1) "its" else "their"} own" },
                style = Tokens.Text.small.style(Ink.textSecondary),
            )
        }
        if (pic != null) BasicText("change", style = Tokens.Text.small.style(Ink.accent))
    }
}

/** The station's picture, on a page of its own once there is one: another, what stays in view, or none. */
@Composable
internal fun StationPicturePage(close: () -> Unit) {
    Named(NameTag.OWN_PICTURE)
    val pic = OwnStation.picture; var placing by remember { mutableStateOf(false) }; var unread by remember { mutableStateOf(false) }
    val pick = rememberPhotoPicker(0) { ok -> unread = !ok; if (ok) placing = true }
    BackHandler(onBack = close)
    if (placing && pic != null) { PlacePage(0, pick) { placing = false }; return }
    Frame(if (NewLook.on) "The station’s picture" else "Name", close, { Main(if (pic == null) "Choose a photo" else "Done", go = if (pic == null) pick else close); if (pic != null) Other("Another photo", pick) }) {
        if (!NewLook.on) BasicText("The station’s picture", style = Tokens.Text.screenTitle.style().copy(fontSize = 26.sp))
        BasicText("It shows while a set plays that has no photo of its own.", style = Tokens.Text.body.style(Ink.textSecondary))
        if (NewLook.on) Spacer(Modifier.height(14.dp))
        PictureFrame(0, OwnStation.name.ifBlank { "Your station" }, OwnStation.line, pick) { placing = true }
        if (pic != null) Row { WordButton("What stays in view") { placing = true }; WordButton("Take it off", Ink.textSecondary) { OwnStation.noPicture(0) } }
        if (unread) BasicText("That picture can’t be read. Try another one.", style = Tokens.Text.body.style(Ink.warn))
    }
}

/** Takes a published station off this phone. The words come first: without them it can't come back. */
@Composable
internal fun LeaveStationPage(toWords: () -> Unit, gone: () -> Unit, back: () -> Unit) {
    Named(NameTag.OWN_LEAVE)
    val name = OwnStation.name.ifBlank { "Your station" }; var going by remember { mutableStateOf(false) }
    if (!OwnStation.backedUp) MessagePage(name, "Write down the 24 words first", "They’re the only way back to this station. Without them nobody can run it again, you included.", back, first = Act("The 24 words", go = toWords), second = Act("Not now", Look.WORD, go = back))
    else if (going) MessagePage(name, "Taking it off this phone", "A few seconds, so that listeners hear it’s off the air.", null)
    else MessagePage(name, "Take it off this phone?", "It goes off the air from here, and its sets, photos and text leave this page. Your own files stay. The 24 words bring the station back, on this phone or another.", back,
        first = Act("Keep it", go = back), second = Act("Take it off this phone", Look.WORD) { going = true; OwnStation.leave(gone) })
}
