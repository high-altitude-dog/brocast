package org.beachsync.proto.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.NameTag
import org.beachsync.proto.AppFile
import org.beachsync.proto.StationEvent
import org.beachsync.proto.Design
import org.beachsync.proto.DesignKind
import org.beachsync.proto.DesignStore
import org.beachsync.proto.ShareStore
import org.beachsync.proto.Studio
import org.beachsync.proto.EventPlan
import org.beachsync.proto.EventStore
import org.beachsync.proto.OwnStation
import org.beachsync.proto.OwnStationPlan
import org.beachsync.proto.PostForm
import org.beachsync.proto.PostPlan
import org.beachsync.proto.PostTarget
import org.beachsync.proto.Poster
import org.beachsync.proto.PosterLook
import org.beachsync.proto.PosterPlan
import org.beachsync.proto.PosterShape
import org.beachsync.proto.StationEntry
import org.beachsync.proto.StationHistory
import org.beachsync.proto.StationList
import org.beachsync.proto.ui.look.Btn
import org.beachsync.proto.ui.look.LookButton
import org.beachsync.proto.ui.look.LookGroup
import org.beachsync.proto.ui.look.LookPage
import org.beachsync.proto.ui.look.LookRow
import org.beachsync.proto.ui.look.LookSwitch
import org.beachsync.proto.ui.look.LookTyped
import org.beachsync.proto.ui.look.NewLook

/*
 * Events: Your events, one event, and Post it, in both looks. EventPlan and PostPlan are the rules, EventStore keeps them, Poster.kt draws the picture.
 */

/** The event that's being typed, while Brocast runs: leaving the page half-way loses nothing. */
internal object EventDraft {
    /** 0: not saved yet. */
    var id by mutableLongStateOf(0L)
    var key by mutableStateOf("")
    var name by mutableStateOf("")
    var place by mutableStateOf("")
    var startMs by mutableLongStateOf(0L)
    /** Minutes from midnight, or null for no end. */
    var endMin by mutableStateOf<Int?>(null)
    var zone by mutableStateOf("")
    var headphones by mutableStateOf(true)
    var speaker by mutableStateOf(true)
    /** As in [StationEvent]. [picked]: the photo itself, until the event is saved with it: before that there is no file of it. */
    var photo by mutableLongStateOf(0L)
        private set
    var picked by mutableStateOf<ByteArray?>(null)
        private set
    var shape by mutableStateOf(PosterShape.POST)
    /** Which of the looks the picture has. */
    var look by mutableIntStateOf(0)

    fun event() = StationEvent(id, key, name.trim(), place.trim(), startMs, endMin?.let { EventPlan.endAt(startMs, it, zone) }, zone, headphones, speaker, photo)

    /** Another photo, or none. It comes first among the looks, so that's where the pictures begin again. */
    fun setPhoto(jpeg: ByteArray?) { photo = if (jpeg == null) 0L else EventPlan.newPhoto(photo, System.currentTimeMillis()); picked = jpeg; look = 0 }
    /** The sharing tile has saved [e] with another photo: a draft of it left open mustn't bring the old one back. */
    fun photoKept(e: StationEvent) { if (id == e.id) { photo = e.photo; picked = null; look = 0 } }
    fun saved(e: StationEvent) { id = e.id; if (photo == e.photo) picked = null }

    fun open(e: StationEvent) {
        if (id == e.id) return
        look = 0; id = e.id; key = e.key; name = e.name; place = e.place; startMs = e.startMs; endMin = e.endMs?.let { EventPlan.minuteOfDay(it, e.zone) }; zone = e.zone; headphones = e.headphones; speaker = e.speaker; photo = e.photo; picked = null
    }

    /** A new one for [station]. One left half-way is gone on with. */
    fun fresh(station: String, onAirMs: Long) {
        val now = System.currentTimeMillis(); val half = id == 0L && key == station && (name.isNotBlank() || place.isNotBlank() || picked != null)
        if (!half) { look = 0; id = 0L; key = station; name = ""; place = ""; endMin = null; headphones = true; speaker = true; photo = 0L; picked = null }
        if (!half || startMs < now) { zone = java.util.TimeZone.getDefault().id; startMs = PosterPlan.firstTime(now, onAirMs).let { it - it % 60_000 } }
    }

    fun forget() { id = 0L; key = ""; name = ""; place = ""; photo = 0L; picked = null }
}

/** What reading a photo came to. */
private class Photo(val b: Bitmap?)

private enum class EventAt { LIST, EDIT, DELETE, POST, AS_LIST, FORM, DESIGNS, DESIGN, PRINT }

private fun isOwn(key: String) = OwnStation.published && key == OwnStation.key
internal fun nameOf(ctx: Context, key: String) = if (isOwn(key)) OwnStation.name.ifBlank { "Our station" } else stationName(ctx, key)
internal fun say(ctx: Context, t: String) = android.widget.Toast.makeText(ctx, t, android.widget.Toast.LENGTH_SHORT).show()

/** All of it, over whichever page asked. [station]: the one a new event is for. [colour]: that station's, if it's known. */
@Composable
internal fun EventPages(station: String, colour: String?, close: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val key = station.trim().lowercase()
    var ready by remember { mutableStateOf(false) }; var at by remember { mutableStateOf(EventAt.LIST) }; var form by remember { mutableStateOf(PostForm.MEETUP) }; var busy by remember { mutableStateOf(false) }
    fun make() { EventDraft.fresh(key, if (isOwn(key)) OwnStation.onAirMs else 0L); at = EventAt.EDIT }
    // Asked for from the tile on Home: that page, and back to Home from it. An event being typed is left as it is.
    var straight by remember { mutableStateOf<Long?>(null) }; var kind by remember { mutableStateOf(DesignKind.POST) }; var design by remember { mutableStateOf<Design?>(null) }; var printFrom by remember { mutableStateOf(EventAt.POST) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { OwnStation.load(ctx) }; EventStore.load(ctx); DesignStore.load(ctx)
        val want = ShareStore.wanted?.takeIf { w -> EventStore.all.any { it.id == w.first } }; ShareStore.wanted = null
        if (want != null) { straight = want.first; at = if (want.second == Studio.PRINT) { kind = DesignKind.POSTER; EventAt.PRINT } else EventAt.DESIGNS }
        else if (EventStore.all.isEmpty()) make()
        ready = true
    }
    val back: () -> Unit = {
        when (at) {
            EventAt.LIST -> close()
            EventAt.EDIT -> if (EventStore.all.isEmpty()) close() else at = EventAt.LIST
            EventAt.DELETE, EventAt.POST -> at = EventAt.EDIT
            EventAt.AS_LIST -> at = EventAt.POST
            EventAt.FORM -> at = EventAt.AS_LIST
            EventAt.DESIGNS -> if (straight != null) close() else at = EventAt.POST
            EventAt.DESIGN -> at = EventAt.DESIGNS
            EventAt.PRINT -> if (printFrom == EventAt.DESIGNS) { printFrom = EventAt.POST; at = EventAt.DESIGNS } else if (straight != null) close() else at = EventAt.POST
        }
    }
    BackHandler(onBack = back)
    Box(Modifier.fillMaxSize().background(Ink.bg).pointerInput(Unit) { detectTapGestures { } }) {
        if (!ready) return@Box
        val kept = EventStore.all.firstOrNull { it.id == (straight ?: EventDraft.id) }
        if (at == EventAt.DELETE) Named(NameTag.EVENT_DELETE)   // the others name themselves
        when (at) {
            EventAt.LIST -> ListPage(back, ::make) { EventDraft.open(it); at = EventAt.EDIT }
            EventAt.EDIT -> EditPage(kept, busy, back, { at = EventAt.DELETE }) {
                if (kept != null && kept == EventDraft.event()) at = EventAt.POST
                else if (!busy) {
                    busy = true
                    val e = EventDraft.event().let { if (it.id == 0L) it.copy(id = EventPlan.newId(EventStore.all, System.currentTimeMillis())) else it }
                    scope.launch { val ok = EventStore.save(ctx, e, EventDraft.picked); busy = false; if (ok) { EventDraft.saved(e); at = EventAt.POST } else say(ctx, "It couldn’t be saved. Is the phone full?") }
                }
            }
            EventAt.DELETE -> MessagePage(EventDraft.name.ifBlank { nameOf(ctx, EventDraft.key) }, "Delete this event?", "It goes from this phone. What you’ve posted stays where you posted it.", back,
                first = Act("Delete it", on = !busy) {
                    busy = true
                    scope.launch { val ok = EventStore.delete(ctx, EventDraft.id); busy = false; if (ok) { EventDraft.forget(); if (EventStore.all.isEmpty()) close() else at = EventAt.LIST } else say(ctx, "It couldn’t be deleted. Is the phone full?") }
                }, second = Act("Keep it", Look.WORD, go = back))
            EventAt.POST -> if (kept != null) SharePage(kept, key, colour, back, { s -> if (s == Studio.PRINT) { if (kind != DesignKind.STICKER) kind = DesignKind.POSTER; printFrom = EventAt.POST; at = EventAt.PRINT } else { kind = DesignKind.POST; at = EventAt.DESIGNS } }) { at = EventAt.AS_LIST }
            EventAt.DESIGNS, EventAt.DESIGN, EventAt.PRINT -> if (kept != null) {
                val p = remember(kept, OwnStation.name, OwnStation.line, OwnStation.published) { posterOf(ctx, kept) }; val tint = tintOf(kept.key, key, colour); val one = design
                if (at == EventAt.PRINT) PrintPage(kept, p, kind == DesignKind.STICKER, tint, back, { kind = if (it) DesignKind.STICKER else DesignKind.POSTER }) { at = EventAt.DESIGNS }
                else if (at == EventAt.DESIGN && one != null) DesignEditor(kept, p, kind, one, tint) { at = EventAt.DESIGNS }
                else DesignsPage(kept, p, kind, tint, back, { kind = it }, { design = it; at = EventAt.DESIGN }) { printFrom = EventAt.DESIGNS; at = EventAt.PRINT }
            }
            EventAt.AS_LIST, EventAt.FORM -> if (kept != null) {
                val p = remember(kept, OwnStation.name, OwnStation.line, OwnStation.published) { posterOf(ctx, kept) }
                // The photo first: it's the first of the looks, and one that can't be read is none.
                val photo by produceState(if (kept.photo == 0L) Photo(null) else null, kept.id, kept.photo) { if (kept.photo != 0L) value = Photo(EventStore.photo(ctx, kept)) }
                if (at == EventAt.FORM) FormPage(form, p, back) else photo?.b.let { b -> if (photo == null) EventPage("Post it", back) {} else PostPage(kept, p, b, tintOf(kept.key, key, colour), back) { form = it; at = EventAt.FORM } }
            }
        }
    }
}

internal fun posterOf(ctx: Context, e: StationEvent): Poster {
    val own = isOwn(e.key); val nym = if (own) OwnStation.nym else StationHistory.nym(ctx, e.key).orEmpty()
    // No relay in the code: the picture is for anyone, and the app has its own way to one.
    return EventPlan.poster(e, nameOf(ctx, e.key), if (own) OwnStation.line else "", nym.lowercase().split(' ').filter { it.isNotEmpty() }.joinToString(" · "), StationEntry(e.key, null, null, "", "").link)
}

/** The station's colour if this phone knows it, else the one every station begins with. */
internal fun tintOf(key: String, here: String, colour: String?): Int {
    if (isOwn(key)) return stationTint(OwnStation.colour).toArgb()
    val known = StationColour.parse(colour).takeIf { key == here } ?: StationList.view?.stations?.firstOrNull { it.key.equals(key, true) }?.rgb?.let { Color(it or 0xFF000000.toInt()) }
    return (known ?: Color(StationColour.PALETTE.getValue("Lime"))).toArgb()
}

// ---- The same pieces in both looks ----

/** A page with one button at its foot, or none. */
@Composable
internal fun EventPage(title: String, back: () -> Unit, button: String? = null, on: Boolean = true, press: () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    if (NewLook.on) LookPage(title, back, foot = if (button == null) null else ({ LookButton(button, Btn.FILLED, enabled = on, onClick = press) }), content = content)
    else OwnPage("Back", back, { if (button != null) OwnGo(button, on, press) }) {
        BasicText(title, Modifier.semantics { heading() }, Tokens.Text.screenTitle.style().copy(fontSize = 26.sp))
        content()
    }
}

@Composable
internal fun Head(t: String) = if (NewLook.on) LookGroup(t) else BasicText(t.uppercase(), Modifier.padding(top = 6.dp).semantics { heading() }, Tokens.Text.cardLabel.style())

@Composable
internal fun Small(t: String, tint: Color = Ink.textSecondary) = BasicText(t, Modifier.padding(vertical = 4.dp), Tokens.Text.small.style(tint))

@Composable
internal fun Typed(now: String, hint: String, label: String, set: (String) -> Unit) = if (NewLook.on) LookTyped(now, hint, label, set = set) else OwnField(now, hint, label, set)

/** A line that opens or does something, with what it means under it; [go] null: it does nothing now. */
@Composable
internal fun EventLine(name: String, what: String?, go: (() -> Unit)?) {
    if (NewLook.on) { LookRow(name, what, dim = go == null, onClick = go); return }
    Column(Modifier.fillMaxWidth().then(if (go != null) Modifier.clickable(role = Role.Button, onClick = go) else Modifier).semantics(mergeDescendants = true) {}) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.border))
        Column(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 8.dp), Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
            BasicText(name, style = Tokens.Text.body.style(if (go != null) Ink.text else Ink.muted).copy(fontSize = 17.sp))
            if (what != null) BasicText(what, style = Tokens.Text.small.style(Ink.textSecondary))
        }
    }
}

// ---- Your events ----

@Composable
private fun ListPage(back: () -> Unit, make: () -> Unit, open: (StationEvent) -> Unit) {
    Named(NameTag.EVENT_LIST)
    val ctx = LocalContext.current; val (next, past) = EventPlan.sorted(EventStore.all, System.currentTimeMillis())
    EventPage(EventPlan.LIST, back, "Make an event", press = make) {
        @Composable fun line(e: StationEvent) = key(e.id) {
            val station = remember(e.key) { nameOf(ctx, e.key) }
            EventLine(e.name.ifBlank { station }, listOfNotNull("${EventPlan.day(e.startMs, e.zone)}, ${EventPlan.hours(e)}", e.place, station.takeIf { e.name.isNotBlank() }).joinToString(" · ")) { open(e) }
        }
        Head("To come"); if (next.isEmpty()) Small("None now."); for (e in next) line(e)
        if (past.isNotEmpty()) { Head("Past"); for (e in past) line(e) }
    }
}

// ---- One event ----

@Composable
private fun EditPage(kept: StationEvent?, busy: Boolean, back: () -> Unit, delete: () -> Unit, go: () -> Unit) {
    Named(NameTag.EVENT_EDIT)
    val ctx = LocalContext.current; val d = EventDraft; val same = kept != null && kept == d.event()
    val scope = rememberCoroutineScope(); var reading by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u: Uri? ->
        if (u != null) { reading = true; scope.launch { val b = EventStore.readPhoto(ctx, u); reading = false; if (b != null) d.setPhoto(b) else say(ctx, "That photo can’t be read. Try another.") } }
    }
    val choose = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val photo by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, d.id, d.photo) { value = if (d.photo == 0L) null else EventStore.photo(ctx, d.event(), d.picked, 4)?.asImageBitmap() }
    EventPage(if (kept == null) "Make an event" else "Your event", back, if (reading) "Getting the photo…" else if (d.place.isBlank()) "Say where first" else if (same) "Post it" else "Save", d.place.isNotBlank() && !busy && !reading, go) {
        Head("Its name, if it has one")
        Typed(d.name, nameOf(ctx, d.key), "The event’s name") { d.name = EventPlan.typed(it, EventPlan.NAME_MAX) }
        Head("Where people meet")
        Typed(d.place, "A beach, a park, a square", "Where people meet") { d.place = EventPlan.typed(it, EventPlan.PLACE_MAX) }
        Small("It’s kept on this phone, and goes only where you post it.")
        Head("When it starts")
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            PickChip(EventPlan.day(d.startMs, d.zone), null, false, Modifier.weight(1.4f)) { pickDay(ctx, d.startMs, d.zone) { d.startMs = it } }
            PickChip(EventPlan.clock(d.startMs, d.zone), null, false, Modifier.weight(1f)) {
                pickHour(ctx, EventPlan.minuteOfDay(d.startMs, d.zone)) { m -> d.startMs = EventPlan.calendar(d.startMs, d.zone).apply { set(java.util.Calendar.HOUR_OF_DAY, m / 60); set(java.util.Calendar.MINUTE, m % 60); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis }
            }
        }
        Head("When it ends")
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            val end = d.endMin
            PickChip(if (end == null) "Pick a time" else "%02d:%02d".format(end / 60, end % 60), null, end != null, Modifier.weight(1.4f), choice = true) { pickHour(ctx, end ?: ((EventPlan.minuteOfDay(d.startMs, d.zone) + 180) % 1440)) { d.endMin = it } }
            PickChip("No end", null, end == null, Modifier.weight(1f), choice = true) { d.endMin = null }
        }
        d.event().let { e -> if (e.endMs != null && EventPlan.day(e.endMs, e.zone) != EventPlan.day(e.startMs, e.zone)) Small("It ends the next day.") }
        Head("What to bring, with a phone")
        if (NewLook.on) { LookSwitch("Headphones", null, d.headphones) { d.headphones = it }; LookSwitch("A small speaker", null, d.speaker) { d.speaker = it } }
        else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { TickChip("Headphones", d.headphones, Modifier.weight(1f)) { d.headphones = it }; TickChip("A small speaker", d.speaker, Modifier.weight(1f)) { d.speaker = it } }
        Head("A photo")
        val shown = photo.takeIf { d.photo != 0L }
        if (shown == null) EventLine("Add a photo", null, if (reading) null else choose)
        else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Image(shown, "The event’s photo", Modifier.size(88.dp, 110.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
            Column(Modifier.weight(1f)) { EventLine("Change it", null, if (reading) null else choose); EventLine("Take it off", null, if (reading) null else ({ d.setPhoto(null) })) }
        }
        if (kept != null) { Spacer(Modifier.height(14.dp)); EventLine("Delete this event", null, delete) }
    }
}

// ---- Post it ----

/** Which of the apps are here, and which of their screens take a picture. */
internal class Here(val apps: Set<String>, val taking: List<PostPlan.Screen>)

internal fun here(ctx: Context): Here {
    val pm = ctx.packageManager; val names = PostTarget.entries.flatMap { it.packages }.toSet()
    // Samsung puts an app that hasn't been opened for a while to sleep, as "disabled until used". It's here all the same, and opening it wakes it.
    val apps = names.filter { runCatching { pm.getApplicationInfo(it, 0).enabled || pm.getApplicationEnabledSetting(it) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED }.getOrDefault(false) }.toSet()
    val taking = apps.flatMap { a -> runCatching { pm.queryIntentActivities(Intent(Intent.ACTION_SEND).setType("image/jpeg").setPackage(a), PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS) }.getOrDefault(emptyList()) }
    return Here(apps, taking.mapNotNull { it.activityInfo }.filter { it.exported }.map { PostPlan.Screen(it.packageName, it.name) })
}

@Composable
private fun PostPage(e: StationEvent, p: Poster, photo: Bitmap?, tint: Int, back: () -> Unit, openForm: (PostForm) -> Unit) {
    Named(NameTag.EVENT_POST_LIST)
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val d = EventDraft; val own = isOwn(e.key)
    val all = remember(own, photo, OwnStation.sets.map { it.pic?.rev }, OwnStation.picture?.rev) { pictureLooks(ctx, own, photo != null) }
    val pager = rememberPagerState(d.look.coerceIn(all.indices)) { all.size }
    LaunchedEffect(pager.currentPage) { d.look = pager.currentPage }
    val here by produceState<Here?>(null) { value = withContext(Dispatchers.IO) { here(ctx) } }
    var busy by remember { mutableStateOf(false) }
    /** The picture in [shape], in the look that's in the middle. */
    fun make(shape: PosterShape, then: suspend (Bitmap) -> Unit) {
        if (busy) return
        busy = true; val (look, no) = all[pager.currentPage.coerceIn(all.indices)]
        scope.launch {
            try {
                val b = withContext(Dispatchers.Default) { runCatching { drawPoster(ctx, p, look, shape, tint, if (no == PosterPlan.EVENT) photo else if (look == PosterLook.PHOTO) android.graphics.BitmapFactory.decodeFile(OwnStation.pictureFile(ctx, no).path) else null, OwnStation.picOf(no), shape.w) }.getOrNull() }
                if (b == null) say(ctx, "It couldn’t be made. Try again.") else then(b)
            } finally { busy = false }
        }
    }
    fun post(t: PostTarget, app: String, screen: String?) = make(t.shape) { b ->
        if (!withContext(Dispatchers.IO) { writePicture(ctx, b, t.shape) }) { say(ctx, "It couldn’t be made. Is the phone full?"); return@make }
        if (t.copies) { copyWords(ctx, PosterPlan.caption(p)); say(ctx, PostPlan.COPIED) }
        if (!AppFile.post(ctx, t.shape, app, screen)) say(ctx, "${t.app} didn’t open. Try Another app.")
    }
    EventPage("Post it", back) {
        PicturePreview(pager, all, p, tint, d.shape, remember(photo) { photo?.asImageBitmap() })
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(10.dp)) { for (s in PosterShape.entries) PickChip(s.label, s.what, d.shape == s, Modifier.weight(1f)) { d.shape = s } }
        if (own) { val (held, warn) = OwnStationPlan.beforeInviting(OwnStation.sets.filter { it.out }.map { it.holders ?: 0 }); BasicText(held, Modifier.padding(top = 10.dp), Tokens.Text.body.style(if (warn) Ink.warn else Ink.textSecondary)) }
        Head("Where to post it")
        Small(PostPlan.PRESS)
        Column {
            for (t in PostTarget.entries) {
                val to = here?.let { PostPlan.choose(t, it.taking, it.apps) }
                EventLine(t.label, if (here != null && to == null) PostPlan.ABSENT else t.what, if (to == null) null else ({ post(t, to.first, to.second) }))
                if (t == PostTarget.REDDIT && to != null) EventLine("Copy a title", "Reddit asks for one") { copyWords(ctx, PostPlan.title(p)); say(ctx, "Copied. Paste it as the title.") }
            }
            for (f in PostForm.entries) EventLine(f.label, "Copy each part into its form") { openForm(f) }
            EventLine("Another app", "The picture above, and the words") { val shape = d.shape; make(shape) { b -> if (!(withContext(Dispatchers.IO) { writePicture(ctx, b, shape) } && AppFile.sendPoster(ctx, shape, PosterPlan.caption(p)))) say(ctx, "It couldn’t be shared. Try again.") } }
        }
        Head("Or keep it")
        Column {
            EventLine("Save to photos", "The picture above") { make(d.shape) { b -> say(ctx, if (withContext(Dispatchers.IO) { keepPicture(ctx, b, p.station) }) "In your photos, under Brocast" else "It couldn’t be saved. Is the phone full?") } }
            EventLine("Copy the words", "Links and steps, to post with it") { copyWords(ctx, PosterPlan.caption(p)); say(ctx, "Copied. Paste them under the picture.") }
        }
    }
}

/** A site's own form: each part to copy, and the way there. */
@Composable
private fun FormPage(f: PostForm, p: Poster, back: () -> Unit) {
    Named(NameTag.EVENT_FORM)
    val ctx = LocalContext.current
    EventPage(f.label, back, "Open ${f.site}", press = { if (runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(f.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) say(ctx, "No browser on this phone can open it.") }) {
        Small(f.how); Small(PostPlan.PRESS)
        for ((name, text) in PostPlan.fields(p)) Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Head(name) }
                Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { copyWords(ctx, text); say(ctx, "Copied") }.padding(horizontal = 12.dp).semantics { contentDescription = "Copy: $name" }, Alignment.Center) { BasicText("Copy", style = Tokens.Text.bodyStrong.style(Ink.accent)) }
            }
            BasicText(text, style = Tokens.Text.body.style())
        }
    }
}
