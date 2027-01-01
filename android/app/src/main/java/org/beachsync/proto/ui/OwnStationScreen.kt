package org.beachsync.proto.ui

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.NameTag
import org.beachsync.proto.CoHostPlan
import org.beachsync.proto.EventPlan
import org.beachsync.proto.EventStore
import org.beachsync.proto.Handover
import org.beachsync.proto.OwnStation
import org.beachsync.proto.OwnStation.Going
import org.beachsync.proto.OwnStation.OwnSet
import org.beachsync.proto.OwnStation.Step
import org.beachsync.proto.OwnStationPlan
import org.beachsync.proto.PearsEngine
import org.beachsync.proto.Rpc
import org.beachsync.proto.StationEntry
import org.beachsync.proto.ui.look.LookAir
import org.beachsync.proto.ui.look.LookCheckWords
import org.beachsync.proto.ui.look.LookOffAir
import org.beachsync.proto.ui.look.LookStation
import org.beachsync.proto.ui.look.LookStationHome
import org.beachsync.proto.ui.look.LookWords24
import org.beachsync.proto.ui.look.NewLook
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Start a station, music first (hand-off 72), and Your station (hand-off 59) with what exists so far: pick files, the sets, name and colour, review, the 24
 * words, going on air. All state is in [OwnStation], so leaving half-way loses nothing. [tune] makes a station the one this phone listens to.
 */
internal enum class OwnAt { PICK, SETS, NAME, REVIEW, WORDS, CHECK, TERMS, AIR, HOME, RESTORE, EVENTS, GIVE }

private val CUT = TextOverflow.Ellipsis
internal fun setLasts(s: Long) = if (s >= 3600) "${s / 3600} h ${s % 3600 / 60} m" else if (s >= 60) "${s / 60} m" else "$s s"
internal fun setRoom(b: Long) = if (b >= 1_000_000_000L) "%.1f GB".format(Locale.UK, b / 1e9) else "${(b + 500_000) / 1_000_000} MB"
internal fun hourOf(ms: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
internal fun stationTint(hex: String?) = StationColour.parse(hex) ?: StationColour.PALETTE.getValue("Sky").let { Color(it) }

@Composable
fun OwnStationScreen(tuned: Boolean, tune: (String) -> Unit, openSettings: () -> Unit, back: () -> Unit) {
    val ctx = LocalContext.current
    var loaded by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf(OwnAt.PICK) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { OwnStation.load(ctx) }
        EventStore.load(ctx)
        at = when {
            OwnStation.going != Going.NO && OwnStation.going != Going.DONE -> OwnAt.AIR
            OwnStation.published -> OwnAt.HOME
            OwnStation.sets.isNotEmpty() -> OwnAt.SETS
            else -> OwnAt.PICK
        }
        loaded = true
    }
    // The start time, if one was picked (Unix ms); null: as soon as it's ready.
    var startMs by remember { mutableStateOf<Long?>(null) }
    // Another app's files arrive while the first page is open.
    LaunchedEffect(OwnStation.sets.isEmpty()) { if (loaded && at == OwnAt.PICK && OwnStation.sets.isNotEmpty()) at = OwnAt.SETS }
    val out = { at = if (OwnStation.published) OwnAt.HOME else OwnAt.SETS }
    val goBack = {
        when (at) {
            OwnAt.PICK, OwnAt.HOME -> back()
            OwnAt.SETS -> if (OwnStation.published) at = OwnAt.HOME else back()
            OwnAt.NAME -> at = OwnAt.SETS
            OwnAt.REVIEW -> at = OwnAt.NAME
            OwnAt.WORDS -> at = if (OwnStation.published) OwnAt.HOME else OwnAt.REVIEW
            OwnAt.CHECK -> at = OwnAt.WORDS
            OwnAt.TERMS -> at = OwnAt.REVIEW
            OwnAt.AIR -> if (OwnStation.going == Going.DONE) at = OwnAt.HOME else back()
            OwnAt.RESTORE -> at = if (OwnStation.published) OwnAt.HOME else OwnAt.PICK
            OwnAt.EVENTS, OwnAt.GIVE -> at = OwnAt.HOME
        }
    }
    BackHandler { goBack() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> -> if (uris.isNotEmpty()) { OwnStation.add(ctx, uris); at = OwnAt.SETS } }
    val choose = { pick.launch(arrayOf("audio/*", "application/ogg")) }
    if (!loaded) { Box(Modifier.fillMaxSize().background(Ink.bg)); return }
    // A co-host's code, scanned or opened: first that, whatever was going on here.
    Handover.take?.let { t -> TakePage(t, tuned, tune, { at = OwnAt.HOME }, back); return }
    val said = remember { ctx.getSharedPreferences("proto", android.content.Context.MODE_PRIVATE) }
    fun publish() { if (said.getInt("stationTerms", 0) < OwnStationPlan.TERMS) at = OwnAt.TERMS else { OwnStation.publish(startMs, tune); at = OwnAt.AIR } }
    if (at == OwnAt.TERMS) Named(NameTag.OWN_TERMS)   // the others name themselves
    if (NewLook.on && LookStation(at, { at = it }, goBack, choose, startMs, { startMs = it }, ::publish)) return
    when (at) {
        OwnAt.PICK -> PickPage(goBack, choose) { at = OwnAt.RESTORE }
        OwnAt.SETS -> SetsPage(goBack, choose) { at = OwnAt.NAME }
        OwnAt.NAME -> NamePage(goBack, startMs, { startMs = it }) { at = OwnAt.REVIEW }
        OwnAt.REVIEW -> ReviewPage(goBack, startMs) { if (OwnStation.backedUp) publish() else at = OwnAt.WORDS }
        OwnAt.WORDS, OwnAt.CHECK -> WordsPages(goBack, at == OwnAt.CHECK, { at = OwnAt.CHECK }) { if (OwnStation.published) at = OwnAt.HOME else { OwnStation.wordsChecked(); publish() } }
        OwnAt.TERMS -> MessagePage(null, OwnStationPlan.TERMS_ASK, OwnStationPlan.TERMS_WHY, goBack, size = 40f, title = "Before it goes out", middle = {
            Column(Modifier.widthIn(max = 340.dp), Arrangement.spacedBy(12.dp)) { for (t in OwnStationPlan.TERMS_LINES) BasicText(t, style = Tokens.Text.body.style().copy(fontSize = 17.sp, lineHeight = 24.sp)) }
        }, first = Act("Yes, publish it") { said.edit().putInt("stationTerms", OwnStationPlan.TERMS).apply(); publish() }, second = Act("Not yet", Look.WORD, go = goBack))
        OwnAt.AIR -> AirPage(goBack, { publish() }, { at = OwnAt.SETS }, { OwnStation.cancel(); out() }, openSettings, { at = OwnAt.EVENTS }) { at = OwnAt.HOME }
        OwnAt.HOME -> HomePage(goBack, tune, { at = OwnAt.SETS }, { at = OwnAt.NAME }, { at = OwnAt.WORDS }, { at = OwnAt.RESTORE }, { OwnStation.startOver { at = OwnAt.PICK } }, openSettings, { at = OwnAt.REVIEW }, { at = OwnAt.PICK }, { at = OwnAt.EVENTS }, { at = OwnAt.GIVE }) { at = OwnAt.AIR }
        OwnAt.RESTORE -> RestorePage(goBack) { at = OwnAt.HOME }
        OwnAt.EVENTS -> EventPages(OwnStation.key.orEmpty(), OwnStation.colour, goBack)
        OwnAt.GIVE -> GivePage(goBack) { at = OwnAt.WORDS }
    }
}

// ---- Shared pieces ----

@Composable
private fun Page(backTo: String, step: Int, back: () -> Unit, bottom: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().padding(horizontal = Tokens.Space.screenPaddingSide.dp)) {
        BasicText("‹ $backTo", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = back).padding(vertical = 12.dp), Tokens.Text.body.style())
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (step > 0) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Music", "Station", "On air").forEachIndexed { i, t ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.fillMaxWidth().height(3.dp).background(if (i < step) Ink.accent else Ink.track, CircleShape))
                        BasicText("${i + 1} · $t", style = Tokens.Text.small.style(if (i == step - 1) Ink.text else Ink.muted))
                    }
                }
            }
            content()
        }
        if (bottom != null) Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { bottom() }
    }
}

@Composable
private fun Heading(title: String, lead: String? = null) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    BasicText("YOUR OWN STATION", style = Tokens.Text.eyebrow.style())
    BasicText(title, style = Tokens.Text.screenTitle.style().copy(fontSize = 26.sp))
    if (lead != null) BasicText(lead, style = Tokens.Text.body.style(Ink.textSecondary))
}

/** The filled button, greyed while it can't be used: its words then say why. */
@Composable
private fun Go(text: String, on: Boolean = true, click: () -> Unit) =
    if (on) PillButton(text, true, click)
    else Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).background(Ink.track, RoundedCornerShape(Tokens.Radius.pill.dp)), Alignment.Center) { BasicText(text, style = Tokens.Text.bodyStrong.style(Ink.textSecondary)) }

@Composable
private fun Hint(title: String, text: String, colour: Color) = Column(
    Modifier.fillMaxWidth().background(colour.copy(alpha = 0.08f), RoundedCornerShape(Tokens.Radius.card.dp)).border(Tokens.Stroke.card.dp, colour.copy(alpha = 0.5f), RoundedCornerShape(Tokens.Radius.card.dp)).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    BasicText(title, style = Tokens.Text.bodyStrong.style(colour))
    BasicText(text, style = Tokens.Text.body.style(Ink.textSecondary))
}

@Composable
private fun Tile(name: String, colour: String?, size: Int = 48) {
    val c = stationTint(colour)
    val shape = RoundedCornerShape(Tokens.Radius.tile.dp)
    Box(Modifier.size(size.dp).background(c.copy(alpha = 0.3f), shape).border(Tokens.Stroke.card.dp, c.copy(alpha = 0.6f), shape), Alignment.Center) { BasicText(OwnStationPlan.initials(name), style = Tokens.Text.badge.style(c)) }
}

@Composable
private fun StationCard(under: String) = Card(NameTag.IN_YOUR_STATION_CARD) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Tile(OwnStation.name, OwnStation.colour, 56)
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(OwnStation.name.ifBlank { "Your station" }, style = Tokens.Text.bodyStrong.style(), maxLines = 1, overflow = CUT)
            val artists = OwnStation.sets.filter { it.step != Step.FAILED }.map { it.artist }.filter { it.isNotEmpty() }.distinct()
            BasicText(listOfNotNull(setCount(OwnStation.sets.count { it.step != Step.FAILED }), artists.take(2).joinToString(", ").ifEmpty { null }?.let { if (artists.size > 2) "$it and ${artists.size - 2} more" else it }).joinToString(" · "), style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = CUT)
            BasicText(under, style = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 12.sp))
        }
    }
}

// The same pieces for ui/OwnPictures.kt.
@Composable
internal fun OwnPage(backTo: String, back: () -> Unit, bottom: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) = Page(backTo, 0, back, bottom, content)
@Composable
internal fun OwnGo(text: String, on: Boolean = true, click: () -> Unit) = Go(text, on, click)
@Composable
internal fun OwnField(value: String, hint: String, label: String, change: (String) -> Unit) = Field(value, hint, label, change)

internal fun setCount(n: Int) = if (n == 1) "1 set" else "$n sets"

@Composable
private fun Field(value: String, hint: String, label: String, change: (String) -> Unit, lines: Int = 1) = BasicTextField(
    value, change,
    Modifier.fillMaxWidth().heightIn(min = 52.dp).background(Ink.surface, RoundedCornerShape(Tokens.Radius.control.dp)).border(Tokens.Stroke.control.dp, if (value.isEmpty()) Ink.border else Ink.accent, RoundedCornerShape(Tokens.Radius.control.dp))
        .padding(horizontal = 14.dp, vertical = 15.dp).semantics { contentDescription = label },
    singleLine = lines == 1, minLines = lines, textStyle = Tokens.Text.body.style(), cursorBrush = SolidColor(Ink.accent),
    decorationBox = { field -> Box { if (value.isEmpty()) BasicText(hint, style = Tokens.Text.body.style(Ink.muted)); field() } },
)

/** What a file's code means to the listener. The first is short, for the row's right side. */
internal fun setTrouble(s: OwnSet): String = when (s.why) {
    "FORMAT" -> "This phone can’t read this kind of file. Save it as MP3 and add it again."
    "DUPLICATE" -> "Already added. Left out."
    "CUT_SHORT" -> "This file is cut short. Try copying it again."
    "LONG" -> "Too long for one set."
    "SPACE" -> "Not enough free space on this phone."
    "NO_ENCODER" -> "This phone can't make Opus files."
    "NOT_AUDIO" -> "There’s no sound in this file that this phone can play. MP3 always works."
    "MANY" -> "The station has as many sets as it can hold."
    else -> "Couldn't read this file. It may be cut short; try copying it again."
}

// ---- 1 Pick files ----

@Composable
private fun PickPage(back: () -> Unit, choose: () -> Unit, restore: () -> Unit) = Page("Find a station", 1, back, {
    BasicText("I already run a station: restore it from its words", Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClick = restore).wrapContentSize(), Tokens.Text.body.style(Ink.textSecondary))
}) {
    Named(NameTag.OWN_START)
    Heading("Start with your music", "Pick your music files. Each one becomes a set, and Brocast does the rest.")
    if (OwnStation.lost) Hint("This phone can't open your station's key any more", "Restore the station from its 24 words, below.", Ink.warn)
    Column(
        Modifier.fillMaxWidth().background(Ink.accent.copy(alpha = 0.08f), RoundedCornerShape(Tokens.Radius.card.dp)).dashed(Ink.accent).clickable(role = Role.Button, onClick = choose).padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Note(Ink.accent, 32)
        BasicText("Choose files", style = Tokens.Text.screenTitle.style())
        BasicText("MP3, M4A, FLAC, WAV or Opus · as many as you like", style = Tokens.Text.body.style(Ink.textSecondary))
    }
    Card(NameTag.IN_MAKE_A_STATION_PICK_SETS) { BasicText("Or from another app: Share › Brocast", style = Tokens.Text.body.style()) }
    Card(NameTag.IN_MAKE_A_STATION_WHAT_HAPPENS_NEXT) {
        BasicText("WHAT HAPPENS NEXT", style = Tokens.Text.cardLabel.style())
        listOf("We read titles, artists and artwork, and get each file ready to share.", "You add photos, and name your station. We suggest a name and a colour.", "Publish. You're on air about 10 minutes later, in sync for everyone.").forEachIndexed { i, t ->
            Row { BasicText("${i + 1}", Modifier.width(24.dp), Tokens.Text.valueSmall.style(Ink.accent)); BasicText(t, style = Tokens.Text.body.style(Ink.textSecondary)) }
        }
    }
}

private fun Modifier.dashed(c: Color) = drawBehind {
    drawRoundRect(c.copy(alpha = 0.7f), cornerRadius = CornerRadius(Tokens.Radius.card.dp.toPx()), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))))
}

/** Two joined quavers. */
@Composable
private fun Note(c: Color, dp: Int) = Canvas(Modifier.size(dp.dp)) {
    val u = size.width / 24f; val st = Stroke(1.8f * u, cap = StrokeCap.Round)
    drawCircle(c, 3f * u, Offset(6 * u, 18 * u), style = st)
    drawCircle(c, 3f * u, Offset(18 * u, 16 * u), style = st)
    drawLine(c, Offset(9 * u, 18 * u), Offset(9 * u, 5 * u), st.width, StrokeCap.Round)
    drawLine(c, Offset(21 * u, 16 * u), Offset(21 * u, 3 * u), st.width, StrokeCap.Round)
    drawLine(c, Offset(9 * u, 5 * u), Offset(21 * u, 3 * u), st.width, StrokeCap.Round)
}

// ---- 2 Your sets ----

@Composable
private fun SetsPage(back: () -> Unit, choose: () -> Unit, next: () -> Unit) {
    Named(NameTag.OWN_SETS)
    val sets = OwnStation.sets
    val good = sets.filter { it.step != Step.FAILED }
    val ready = sets.count { it.step == Step.READY }
    var open by remember { mutableStateOf<Int?>(null) }
    // Without a station playing, the mesh part waits until publishing: a file that's been made is as good as ready here.
    val usable = sets.any { it.step == Step.READY || it.made }
    OwnSetOpen(open) { open = it }?.let { return }
    Box {
        Page(if (OwnStation.published) "Your station" else "Start", 1, back, {
            if (sets.isEmpty()) Go("Choose files", true, choose)
            else Go(if (usable) (if (OwnStation.published) "Next: name and colour" else "Next: name your station") else "Next, when one set is ready", usable, next)
        }) {
            Heading("Your sets", "Tap one for its photo and names. Drag to change the order.")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText("${good.size} ${if (good.size == 1) "file" else "files"} · ${setLasts(good.sumOf { it.seconds })}", Modifier.weight(1f), Tokens.Text.body.style(Ink.textSecondary))
                BasicText("+ Add more", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = choose).wrapContentHeight(), Tokens.Text.bodyStrong.style(Ink.accent))
            }
            SetRows(sets, { open = it })
            if (good.isNotEmpty() && ready < good.size) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row {
                        BasicText("Getting ready · $ready of ${good.size}", Modifier.weight(1f), Tokens.Text.body.style())
                        if (OwnStation.spaceFree > 0) BasicText("~${setRoom(OwnStation.spaceNeed)} of ${setRoom(OwnStation.spaceFree)} free", style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 12.sp))
                    }
                    Line(good.sumOf { if (it.step == Step.READY) 100 else if (it.made) 80 + it.pct / 5 else (it.pct * 4) / 5 } / (100f * good.size))
                    BasicText(if (PearsEngine.running) (if (org.beachsync.proto.SessionService.alive) "Slow while music plays, so that it doesn’t stutter: stop it and this goes much faster. " else "Keep Brocast open. Go on meanwhile: photos, names. ") + "Pauses below 20% battery unless plugged in." else "The last part is done when you publish. Pauses below 20% battery unless plugged in.", style = Tokens.Text.small.style(Ink.muted))
                }
            }
            when (OwnStation.paused) {
                "BATTERY" -> Hint("Getting ready is paused", "Battery under 20%. Plug in and it carries on; sets already ready stay ready.", Ink.warn)
                "SPACE" -> Hint("Needs about ${setRoom(OwnStation.spaceNeed)}, ${setRoom(OwnStation.spaceFree)} free", "Free some space or remove a set; nothing is lost while you do.", Ink.danger)
            }
        }
    }
}

/** The page of set [no], if one is open: then it has the screen to itself. */
@Composable
internal fun OwnSetOpen(no: Int?, open: (Int?) -> Unit): Unit? {
    if (no == null) return null
    val sets = OwnStation.sets; val s = sets.firstOrNull { it.no == no }
    if (s == null) { LaunchedEffect(no) { open(null) }; return null }
    val after = sets.drop(sets.indexOf(s) + 1).firstOrNull { it.step != Step.FAILED }
    key(no) { OwnSetPage(s, after?.let { { open(it.no) } }) { open(null) } }
    return Unit
}

/** The rows, dragged by their grips: a row changes places as soon as it's half over its neighbour. */
@Composable
internal fun SetRows(sets: List<OwnSet>, open: (Int) -> Unit, rule: Boolean = true, line: @Composable (OwnSet, Modifier) -> Unit = { s, m -> SetLine(s, m) }) {
    var held by remember { mutableStateOf<Int?>(null) }
    var dy by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Int, Int>() }
    val now by rememberUpdatedState(sets)
    Column {
        for (s in sets) key(s.no) {
            val up = held == s.no
            Row(
                Modifier.fillMaxWidth().onSizeChanged { heights[s.no] = it.height }.then(if (up) Modifier.offset { androidx.compose.ui.unit.IntOffset(0, dy.toInt()) } else Modifier)
                    .background(if (up) Ink.surface else Color.Transparent)
                    .semantics {
                        customActions = listOf(CustomAccessibilityAction("Move up") { OwnStation.move(s.no, now.indexOfFirst { it.no == s.no } - 1, true); true }, CustomAccessibilityAction("Move down") { OwnStation.move(s.no, now.indexOfFirst { it.no == s.no } + 1, true); true })
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(width = 28.dp, height = 56.dp).pointerInput(s.no) {
                        detectDragGestures(
                            onDragStart = { held = s.no; dy = 0f },
                            onDragEnd = { held = null; dy = 0f; OwnStation.move(s.no, now.indexOfFirst { it.no == s.no }, true) },
                            onDragCancel = { held = null; dy = 0f },
                        ) { change, d ->
                            change.consume()
                            dy += d.y
                            val i = now.indexOfFirst { it.no == s.no }
                            val above = now.getOrNull(i - 1)?.let { heights[it.no] } ?: 0
                            val below = now.getOrNull(i + 1)?.let { heights[it.no] } ?: 0
                            if (below > 0 && dy > below / 2f) { OwnStation.move(s.no, i + 1, false); dy -= below }
                            else if (above > 0 && dy < -above / 2f) { OwnStation.move(s.no, i - 1, false); dy += above }
                        }
                    }, Alignment.Center,
                ) { Canvas(Modifier.size(8.dp, 14.dp)) { for (x in 0..1) for (y in 0..2) drawCircle(Ink.muted, 1.5.dp.toPx(), Offset(size.width * (0.2f + 0.6f * x), size.height * (0.15f + 0.35f * y))) } }
                line(s, Modifier.weight(1f).clickable(role = Role.Button) { open(s.no) })
            }
            if (rule) Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.border))
        }
    }
}

@Composable
private fun SetLine(s: OwnSet, modifier: Modifier) = Row(modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    SetArt(s)
    val thin = s.kbps in 1 until 128
    Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        BasicText(s.title, style = Tokens.Text.bodyStrong.style(), maxLines = 1, overflow = CUT)
        BasicText(s.artist.ifEmpty { "+ Add artist" }, style = Tokens.Text.small.style(if (s.artist.isEmpty()) Ink.accent else Ink.textSecondary), maxLines = 1, overflow = CUT)
        if (s.format.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(if (s.kbps > 0) "${s.format} ${s.kbps}" else s.format, Modifier.border(1.dp, if (thin) Ink.warn else Ink.grid, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp), Tokens.Text.valueSmall.style(if (thin) Ink.warn else Ink.textSecondary).copy(fontSize = 11.sp))
            BasicText("  " + setLasts(s.seconds) + (if (s.bytes > 0) " · " + setRoom(s.bytes) else ""), style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 12.sp), maxLines = 1)
        }
        when {
            s.step == Step.FAILED -> BasicText(setTrouble(s), style = Tokens.Text.small.style(Ink.danger))
            thin -> BasicText("${s.kbps} kbps may sound thin next to the others. Keep it or remove it.", style = Tokens.Text.small.style(Ink.warn))
            s.seconds in 1..59 -> BasicText("Under a minute. Fine as a jingle between sets; it plays in the order like any set.", style = Tokens.Text.small.style(Ink.warn))
            s.kept && s.step != Step.WAITING -> BasicText("Kept as Opus: already in the station format", style = Tokens.Text.small.style(Ink.muted))
        }
        if (s.step == Step.CONVERTING || s.step == Step.STORING) Line(if (s.step == Step.STORING) 0.8f + s.pct / 500f else s.pct / 125f)
    }
    BasicText(when (s.step) {
        Step.WAITING -> "waiting"
        Step.READING -> "reading…"
        Step.CONVERTING, Step.STORING -> if (s.made && !PearsEngine.running) "made" else "${if (s.step == Step.STORING) 80 + s.pct / 5 else s.pct * 4 / 5}%"
        Step.READY -> if (thin) "✓ check" else "✓ ready"
        Step.FAILED -> "not added"
    }, style = Tokens.Text.small.style(when (s.step) { Step.FAILED -> Ink.danger; Step.READY -> if (thin) Ink.warn else Ink.accent; else -> Ink.textSecondary }))
}

@Composable
internal fun SetArt(s: OwnSet) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(Tokens.Radius.tile.dp)
    val pic by produceState<ImageBitmap?>(null, s.no, s.colour, s.pic?.rev) { value = withContext(Dispatchers.IO) { runCatching { android.graphics.BitmapFactory.decodeFile(OwnStation.cover(ctx, s.no).path)?.asImageBitmap() }.getOrNull() } }
    val add = pic == null && s.step != Step.FAILED   // a frame in the accent asks for a photo; the row opens the set's page
    Box(Modifier.size(52.dp).clip(shape).background(Ink.surface).border(Tokens.Stroke.card.dp, if (add) Ink.accent.copy(alpha = 0.5f) else Ink.border, shape), Alignment.Center) {
        pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: if (add) PhotoMark(Ink.accent, 24) else Note(Ink.textSecondary, 20)
    }
}

@Composable
private fun Line(f: Float) = Box(Modifier.fillMaxWidth().height(4.dp).background(Ink.track, CircleShape)) { Box(Modifier.fillMaxWidth(f.coerceIn(0f, 1f)).height(4.dp).background(Ink.accent, CircleShape)) }

// ---- 3 Name and colour ----

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun NamePage(back: () -> Unit, startMs: Long?, setStart: (Long?) -> Unit, next: () -> Unit) {
    Named(NameTag.OWN_NAME)
    val ctx = LocalContext.current
    val sets = OwnStation.sets.filter { it.step != Step.FAILED }
    val total = sets.sumOf { it.seconds }
    val ideas = remember(sets.map { it.artist to it.title }) { OwnStationPlan.names(sets.map { it.artist }, PearsEngine.view?.nym?.let { nymCase(it) }, sets.firstOrNull()?.title) }
    var all by remember { mutableStateOf(false) }
    var tagText by remember { mutableStateOf(OwnStation.tags.joinToString(", ")) }
    var picture by remember { mutableStateOf(false) }
    if (picture) { StationPicturePage { picture = false }; return }
    Page("Your sets", 2, back, { Go("Review", OwnStation.name.isNotBlank(), next) }) {
        Heading("Name your station")
        StationCard("on air about 10 min after you publish")
        BasicText("NAME", style = Tokens.Text.cardLabel.style())
        Field(OwnStation.name, "Your station's name", "Station name", { OwnStation.about(name = it) })
        val others = ideas.filter { !it.equals(OwnStation.name, true) }
        if (others.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for (i in others) BasicText(i, Modifier.border(Tokens.Stroke.control.dp, Ink.grid, CircleShape).clickable(role = Role.Button) { OwnStation.about(name = i) }.heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 11.dp), Tokens.Text.body.style()) }
        BasicText("A LINE ABOUT IT", style = Tokens.Text.cardLabel.style()); Field(OwnStation.line, "What it’s like, in one line", "A line about it", { OwnStation.about(line = it) })
        BasicText("PICTURE", style = Tokens.Text.cardLabel.style())
        StationPictureRow { picture = true }
        // What was chosen stays among them, whatever a new picture suggests.
        val art = OwnStation.suggested.let { a -> val c = OwnStation.colour; if (a.isEmpty() || c == null || a.any { it.equals(c, true) }) a else listOf(c) + a }
        BasicText(if (art.isEmpty() || all) "COLOUR" else "COLOUR · FROM YOUR ARTWORK", style = Tokens.Text.cardLabel.style())
        val shown = if (all || art.isEmpty()) StationColour.PALETTE.values.map { "#%06X".format(it and 0xFFFFFF) } else art
        for (row in shown.chunked(6)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (h in row) {
                val c = stationTint(h); val on = stationTint(OwnStation.colour) == c
                Box(Modifier.size(46.dp).border(2.dp, if (on) Ink.text else Color.Transparent, CircleShape).padding(4.dp).background(c, CircleShape).clickable(role = Role.RadioButton) { OwnStation.about(colour = h) }.semantics { contentDescription = StationColour.name(c) + if (on) ", chosen" else "" }, Alignment.Center) {
                    if (on) BasicText("✓", style = Tokens.Text.bodyStrong.style(Ink.onAccent))
                }
            }
        }
        if (!all && art.isNotEmpty()) BasicText("More colours", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { all = true }.wrapContentHeight(), Tokens.Text.body.style(Ink.accent))
        BasicText("FIREFLY COLOURS · ONE FOR EACH BEAT", style = Tokens.Text.cardLabel.style())
        FireflyColours(Tokens.Text.body.style(Ink.accent), tick = true)
        Card(NameTag.IN_NAME_YOUR_STATION_PREVIEW) {
            BasicText("Plays all day", style = Tokens.Text.bodyStrong.style())
            if (total > 0) BasicText(if (total < 86400) "${setLasts(total)} comes round ${OwnStationPlan.timesADay(total.toLong())}" else "${setLasts(total)}, then from the start again", style = Tokens.Text.small.style(Ink.textSecondary))
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button) {
                pickStart(ctx, startMs) { setStart(it) }
            }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { BasicText("Start", style = Tokens.Text.bodyStrong.style()); BasicText("as soon as it's ready, or pick a time", style = Tokens.Text.small.style(Ink.textSecondary)) }
                BasicText(startMs?.let { SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(it)) } ?: "As soon as ready", style = Tokens.Text.valueSmall.style())
            }
            if (startMs != null) BasicText("As soon as ready instead", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { setStart(null) }.wrapContentHeight(), Tokens.Text.body.style(Ink.accent))
        }
        BasicText("TAGS", style = Tokens.Text.cardLabel.style()); Field(tagText, "house, sunset (up to 5)", "Tags", { v -> tagText = v.take(100); OwnStation.about(tags = v.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { it.take(16) }.distinct()) })
        BasicText("All of this is public, with your photos and the names of your sets: anyone looking for stations can see it.", style = Tokens.Text.small.style(Ink.muted))
    }
}

/** A colour to tap, 48 dp across, with a ring when it's the one. */
@Composable
internal fun Swatch(hex: String, ring: Boolean, mark: String?, said: String, tap: Modifier) =
    Box(Modifier.size(48.dp).then(tap).semantics { contentDescription = said }.border(2.dp, if (ring) Ink.text else Color.Transparent, CircleShape).padding(5.dp).background(stationTint(hex), CircleShape), Alignment.Center) {
        if (mark != null) BasicText(mark, Modifier.clearAndSetSemantics {}, Tokens.Text.bodyStrong.style(Ink.onAccent))
    }

/** The station's colour for each beat of the bar (Firefly), for both looks: tap a beat, then its colour. [tick]: the chosen colour has a tick, as V2.0's have. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FireflyColours(words: TextStyle, tick: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    var beat by rememberSaveable { mutableIntStateOf(-1) }   // whose colour is being picked
    val four = OwnStation.fireflyNow()
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        four.forEachIndexed { k, h ->
            Swatch(h, beat == k, "${k + 1}", "Beat ${k + 1}, ${StationColour.name(stationTint(h))}", Modifier.clickable(role = Role.Button, onClickLabel = "Change its colour") { beat = if (beat == k) -1 else k })
        }
    }
    if (beat in four.indices) FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(7.dp), Arrangement.spacedBy(8.dp)) {
        for ((name, c) in StationColour.PALETTE) {
            val h = "#%06X".format(c and 0xFFFFFF); val on = four[beat] == h
            Swatch(h, on, if (on && tick) "✓" else null, name, Modifier.selectable(on, role = Role.RadioButton) { OwnStation.firefly(beat, h); beat = -1 })
        }
    }
    if (OwnStation.fireflyOwn != null) BasicText("Use my station’s colour", Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { beat = -1; OwnStation.fireflyFromColour() }.wrapContentHeight(), words)
}

internal fun pickStart(ctx: Context, startMs: Long?, setStart: (Long) -> Unit) {
    val now = Calendar.getInstance().apply { timeInMillis = startMs ?: (System.currentTimeMillis() + 3_600_000L) }
    TimePickerDialog(ctx, { _, h, m ->
        val t = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        if (t.timeInMillis < System.currentTimeMillis() + SOONEST_MS) t.add(Calendar.DAY_OF_YEAR, 1)
        setStart(t.timeInMillis)
    }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(ctx)).show()
}

internal const val SOONEST_MS = 12 * 60_000L   // the engine needs 10 minutes' notice; two more for the words and the last checks

// ---- 4 Review ----

@Composable
private fun ReviewPage(back: () -> Unit, startMs: Long?, publish: () -> Unit) {
    Named(NameTag.OWN_REVIEW)
    val sets = OwnStation.sets.filter { it.step != Step.FAILED }
    val waiting = sets.count { it.pending && !(it.made && !PearsEngine.running) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(10_000); nowMs = System.currentTimeMillis() } }
    val start = startMs ?: (nowMs + 11 * 60_000L)
    Page("Name", 3, back, {
        Go(when { sets.isEmpty() -> "Add a set first"; waiting > 0 -> "Publish when $waiting more ${if (waiting == 1) "is" else "are"} ready"; OwnStation.backedUp -> "Publish"; else -> "Back up 24 words, then publish" }, sets.isNotEmpty() && waiting == 0, publish)
    }) {
        Heading("Ready to go on air")
        StationCard("on air ${hourOf(start)} · repeats all day")
        DayStrip(sets, start)
        Card(NameTag.IN_LOOK_OVER_YOUR_STATION_SUMMARY) {
            val kept = sets.count { it.kept }
            Fact("Sets", "${sets.size} · ${setLasts(sets.sumOf { it.seconds })}", listOfNotNull(if (kept > 0) "$kept kept as Opus" else null, if (sets.size > kept) "${sets.size - kept} converted on this phone" else null).joinToString(", "))
            val bare = sets.count { it.pic == null }
            Fact("Photos", if (bare == 0) "every set has one" else "${sets.size - bare} of ${sets.size}", if (bare == 0) "" else if (OwnStation.picture != null) "the station’s picture stands in for the rest" else "the rest show their initials; add one from Your sets")
            Fact("On air", if (startMs != null) SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(start)) else "about ${hourOf(start)}", if (OwnStation.published) "at a change of set, 10 min or more after you publish" else "10 min after you publish, so listeners can fetch the first set")
            Fact("Station words", OwnStation.nym.lowercase().split(' ').joinToString(" · "), "made on this phone; listeners see them on your station page", stationTint(OwnStation.colour))
            Fact("Station", "this phone", "keep Brocast open, on Wi-Fi and tuned to your station while on air")
            if (!OwnStation.backedUp) Fact("Backup", "24 words · required", "write them down and check 3 of them; about 2 minutes. Without them a lost phone means a lost station.", Ink.warn)
        }
        if (OwnStation.key == null) Hint("The station's key isn't made yet", "It's made in the background and takes a few seconds.", Ink.warn)
        BasicText("Publishing signs the sets and the running order with your station's key and announces it on the mesh. This phone tunes in to your station. You can change anything later; listeners get it with the next edition.", style = Tokens.Text.small.style(Ink.muted))
    }
}

@Composable
private fun Fact(label: String, value: String, under: String, colour: Color = Ink.text) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
    BasicText(label, Modifier.width(112.dp), Tokens.Text.body.style(Ink.textSecondary))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText(value, style = Tokens.Text.body.style(colour))
        if (under.isNotEmpty()) BasicText(under, style = Tokens.Text.small.style(Ink.muted))
    }
}

/** The next 24 hours: the first pass in the sets' colours, the repeats dimmed. */
@Composable
private fun DayStrip(sets: List<OwnSet>, start: Long) {
    val total = sets.sumOf { it.seconds }
    if (total <= 0) return
    val palette = StationColour.PALETTE.values.map { Color(it) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(18.dp).semantics { contentDescription = "The running order over 24 hours" }) {
            var t = 0L; var n = 0
            while (t < 86400 && n < 400) {
                val i = n % sets.size; val s = sets[i]
                val w = minOf(s.seconds, 86400 - t)
                val c = StationColour.parse(s.colour) ?: palette[(i * 5) % palette.size]
                val px = size.width * w / 86400f
                if (px > 0.5f) drawRoundRect(c.copy(alpha = if (n < sets.size) 1f else 0.4f), Offset(size.width * t / 86400f, 0f), Size(maxOf(1f, px - 1.5.dp.toPx()), size.height), CornerRadius(2.dp.toPx()))
                t += s.seconds; n++
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { for (h in 0..4) BasicText(hourOf(start + h * 6 * 3_600_000L), style = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 11.sp)) }
    }
}

// ---- The 24 words ----

@Composable
internal fun WordsPages(back: () -> Unit, checking: Boolean, check: () -> Unit, done: () -> Unit) {
    Named(NameTag.OWN_WORDS)
    val activity = LocalContext.current as? Activity
    // Not in a screenshot, a recording or the list of recent apps.
    DisposableEffect(Unit) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    var words by remember { mutableStateOf<List<String>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(again) { failed = false; words = runCatching { withContext(Dispatchers.IO) { OwnStation.words() } }.getOrNull(); failed = words == null }
    val list = words
    if (NewLook.on) {
        val why = if (OwnStation.lost) "This phone can’t open the station’s key any more." else "The station’s key isn’t ready. Try again in a moment."
        if (checking && list != null) { val quiz = remember { OwnStationPlan.quiz(list, java.util.Random()) }; LookCheckWords(quiz, list, back, done) }
        else LookWords24("On paper, in this order, down one column and then the other. With them any phone can take over the station; without them, a lost phone is a lost station.", list, if (failed) why else null, { again++ }, check, back)
        return
    }
    if (checking && list != null) { CheckPage(back, list, done); return }
    Page(if (OwnStation.published) "Your station" else "Review", if (OwnStation.published) 0 else 3, back, {
        if (failed) Go("Try again") { again++ } else Go("I wrote them down", list != null, check)
    }) {
        Heading("Your station's 24 words", "Write them on paper, in this order. With them, any phone can take over the station. Lose this phone without them and the station is gone.")
        BasicText("BROCAST RECOVERY WORDS · NOT A CRYPTO WALLET", style = Tokens.Text.cardLabel.style(Ink.warn))
        if (failed) Hint("The words can't be shown", if (OwnStation.lost) "This phone can't open the station's key any more." else "The station's key isn't ready. Try again in a moment.", Ink.danger)
        else if (list == null) BasicText("Getting them ready…", style = Tokens.Text.body.style(Ink.textSecondary))
        else for (r in 0 until 12) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in listOf(r, r + 12)) Row(Modifier.weight(1f).border(1.dp, Ink.grid, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText("${i + 1}", Modifier.width(26.dp), Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 11.sp))
                BasicText(list[i], style = Tokens.Text.valueSmall.style().copy(fontSize = 16.sp))
            }
        }
        BasicText("Anyone who has the words can run your station. Keep them on paper, not in a photo or a chat. Brocast only ever asks for them on a new phone.", style = Tokens.Text.small.style(Ink.muted))
    }
}

@Composable
private fun CheckPage(back: () -> Unit, words: List<String>, done: () -> Unit) {
    var round by remember { mutableIntStateOf(0) }
    val quiz = remember(round) { OwnStationPlan.quiz(words, java.util.Random()) }
    val picked = remember(round) { mutableStateMapOf<Int, String>() }
    val wrong = picked.any { (i, w) -> words[i] != w }
    Page("The words", if (OwnStation.published) 0 else 3, back, {
        if (wrong) Go("Look at the words again") { round++; back() }
        else Go(if (OwnStation.published) "Done" else "Publish", quiz.all { (i, _) -> picked[i] == words[i] }, done)
    }) {
        Heading("Check three of them", "From your paper, pick the right word for each number.")
        for ((i, options) in quiz) {
            BasicText("WORD ${i + 1}", style = Tokens.Text.cardLabel.style())
            for (row in options.chunked(3)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (w in row) {
                    val on = picked[i] == w
                    val c = if (!on) Ink.grid else if (words[i] == w) Ink.accent else Ink.danger
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).border(Tokens.Stroke.control.dp, c, RoundedCornerShape(Tokens.Radius.control.dp)).clickable(role = Role.RadioButton) { picked[i] = w }, Alignment.Center) { BasicText(w, style = Tokens.Text.valueSmall.style(if (on) c else Ink.text)) }
                }
            }
        }
        if (wrong) BasicText("That isn't the word on this phone. Look at the words again and check your paper.", style = Tokens.Text.body.style(Ink.danger))
    }
}

@Composable
internal fun RestorePage(back: () -> Unit, done: () -> Unit) {
    Named(NameTag.OWN_RESTORE)
    val ctx = LocalContext.current
    TypeWordsPage("Type its 24 words", null, "Your sets aren’t in the words. What’s on air now comes from your listeners.", "Restore the station", back) { text ->
        tryWords({ OwnStation.restore(ctx, text); done() }) { WordsNo("These are the words of a listener’s name. Use them in Settings, Your name.") }
    }
}

/** This phone can't open the station's key any more. */
@Composable
internal fun KeyGone(back: () -> Unit, toRestore: () -> Unit, startOver: () -> Unit) {
    var without by remember { mutableStateOf(false) }
    val name = OwnStation.name.ifBlank { "Your station" }
    if (!without) MessagePage(name, "Your station’s key is gone", "This phone can’t open it any more. Your 24 words bring the station back. Without them it can’t be changed any more, but listeners keep what they have.", back,
        first = Act("Type the 24 words", go = toRestore), second = Act("I don’t have them", Look.WORD) { without = true })
    else MessagePage(name, "Start again with a new station", "People have to scan its new code.", { without = false }, first = Act("Start a new station", go = startOver), second = Act("Back", Look.WORD) { without = false })
}

/** Whose order is on the station now: "At 14:20, with 9 sets". */
internal fun othersOrder(e: OwnStation.Engine?): String {
    val at = e?.behindAtMs?.let { "At ${hourOf(it)}" }; val n = e?.behindSets?.let { "with ${setCount(it)}" }
    return listOfNotNull(at, n).joinToString(", ").replaceFirstChar { it.uppercase() }.ifEmpty { "While you were making yours" }
}

/** Nobody can fetch from this phone: the one cause, and its way out. Nothing when they can. */
@Composable
internal fun OutOfReach(e: OwnStation.Engine, openSettings: () -> Unit) {
    val ctx = LocalContext.current
    val net = org.beachsync.proto.FlowTime.netUp
    if (e.reachable && net) return
    val about = "Nobody can reach this phone"
    val wifi = Act("Open Wi-Fi", Look.OUTLINE) { openWifi(ctx) }
    if (net && PearsEngine.privacy) MessageCard(about, "You aren’t counted as a listener", "Your sets stay here while that’s off, because other phones can’t find this one.", Tone.FIX, Act("Open Settings", Look.OUTLINE, go = openSettings))
    else MessageCard(about, if (net) "It’s on mobile data" else "It isn’t on any network", "Your sets stay here until it’s on Wi-Fi. Listeners who have them play on.", Tone.FIX, wifi)
}

// ---- 5 Going on air ----

internal fun airTrouble(code: String?): String = when (code) {
    "ENGINE", "TIMEOUT" -> "The mesh part of the app didn't answer."
    "FETCHING" -> "The station's newest set list hasn't arrived yet. It comes from its listeners."
    "LOCKED" -> "The order that's waiting starts within 10 minutes. Try again once it has started."
    "LOST" -> "This phone can't open the station's key. Restore the station from its 24 words."
    "NAME" -> "The station needs a name."
    "EMPTY", "NOT_READY" -> "No set is ready to go out."
    else -> "Something went wrong" + (code?.let { " ($it)" } ?: "") + "."
}

@Composable
private fun AirPage(back: () -> Unit, retry: () -> Unit, toSets: () -> Unit, giveUp: () -> Unit, openSettings: () -> Unit, events: () -> Unit, home: () -> Unit) {
    Named(NameTag.OWN_AIR)
    val going = OwnStation.going
    val e = OwnStation.engine
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { nowMs = System.currentTimeMillis() + (PearsEngine.clockOffsetMs() ?: 0L); delay(500) } }
    var share by remember { mutableStateOf(false) }
    val done = going == Going.DONE
    val left = OwnStation.onAirMs - nowMs
    val again = OwnStation.editionNo > 1
    val sets = OwnStation.sets.filter { it.step == Step.READY }
    // What has to be settled, or waited for, has the page to itself (hand-off 97).
    val stop = Act("Stop publishing", Look.WORD, go = giveUp)
    when (going) {
        Going.CLOCK -> { MessagePage("Your station is ready", "Waiting for the exact time", "It starts at an exact second, so this phone has to know the time first. Go near a window, or join Wi-Fi.", back, note = "It goes out by itself.", first = stop); return }
        Going.NO_MESH -> { MessagePage("Your station is ready", "Waiting to be online", "It starts 10 minutes after this phone is online, or later if you picked a time.", back, note = "It goes out by itself.", first = stop); return }
        Going.BEHIND -> {
            val mine = sets.count { !it.out }
            MessagePage(othersOrder(e), "Another phone published first", "So nothing of theirs is lost, yours didn’t go out over it. " + (if (mine > 0) "Add your ${setCount(mine)} to that order" else "Start from that order") + ", look it through, and publish.", back,
                first = Act(if (mine > 0) "Add my ${setCount(mine)}" else "Start from that order") { OwnStation.rebase { n -> if (n != null) toSets() } }, second = Act("Not now", Look.WORD, go = giveUp))
            return
        }
        Going.FAILED -> { MessagePage(OwnStation.name.ifBlank { "Your station" }, "Nothing went out", airTrouble(OwnStation.goingCode), back, first = Act("Try again", go = retry), second = Act("Back to your sets", Look.WORD, go = giveUp)); return }
        else -> {}
    }
    if (NewLook.on) { LookAir(done, left, sets, { share = true }, events, giveUp, openSettings, home, back) { if (share) ShareOwn { share = false } }; return }
    Box {
        Page(if (done) "Your station" else "Leave it working", 3, back, {
            when (going) {
                Going.DONE -> { PillButton("Share your station", true) { share = true }; PillButton(EventPlan.entry(EventStore.all.isNotEmpty(), true), false, events); PillButton("Go to my station", false, home) }
                Going.NO -> PillButton("Go to my station", false, home)
                else -> PillButton("Stop publishing", false, giveUp)
            }
        }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (done) {
                    val c = stationTint(OwnStation.colour)
                    Box(Modifier.size(92.dp), Alignment.Center) {
                        Canvas(Modifier.fillMaxSize().padding(3.dp)) {
                            drawArc(Ink.track, 0f, 360f, false, style = Stroke(4.dp.toPx()))
                            drawArc(c, -90f, 360f * (1f - (left / 600_000f).coerceIn(0f, 1f)), false, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            BasicText(if (left > 0 && again) "CHANGES IN" else if (left > 0) "ON AIR IN" else "ON AIR", style = Tokens.Text.cardLabel.style(Ink.textSecondary).copy(fontSize = 9.sp))
                            if (left > 0) BasicText(if (left >= 3_600_000) hourOf(OwnStation.onAirMs) else "%d:%02d".format(left / 60_000, left / 1000 % 60), style = Tokens.Text.valueSmall.style().copy(fontSize = 20.sp))
                        }
                    }
                    Spacer(Modifier.width(16.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText(if (done && again) "Your changes are out" else if (done) "${OwnStation.name} is published" else "Publishing ${OwnStation.name}", style = Tokens.Text.screenTitle.style())
                    if (done) BasicText(if (left > 0 && again) "Listeners hear them from ${hourOf(OwnStation.onAirMs)}. Until then your station plays on as it was." else if (left > 0) "Starts at ${hourOf(OwnStation.onAirMs)}. Share it now so people are listening when it starts." else "Your station is on air.", style = Tokens.Text.body.style(Ink.textSecondary))
                }
            }
            Card(NameTag.IN_GOING_ON_AIR_STEPS) {
                val signed = done
                Mark(OwnStation.backedUp, false, "Backed up the 24 words", "")
                Mark(going > Going.TUNING, going == Going.TUNING, "Tuned in to your station", "")
                Mark(going > Going.SETS, going == Going.SETS, "Every set is ready", if (going == Going.SETS) "${sets.size} of ${OwnStation.sets.count { it.step != Step.FAILED }}" else "")
                Mark(signed, going == Going.SIGNING, "Signed ${setCount(sets.size)} and the running order", if (signed) "edition ${OwnStation.editionNo}" else "")
                Mark(signed && e?.onDht == true, signed && e?.onDht != true, "Announced on the mesh", if (signed && e?.onDht != true) "it's tried again until it works" else "")
                val holders = sets.maxOfOrNull { it.holders ?: 0 } ?: 0
                Mark(signed && holders > 0, signed && holders == 0, if (holders > 0) "$holders ${if (holders == 1) "listener has" else "listeners have"} a whole set" else "Waiting for listeners", if (holders > 0) "" else "they fetch the first set from this phone, then from each other")
                Mark(signed && left <= 0, false, "On air", if (signed) hourOf(OwnStation.onAirMs) + (sets.firstOrNull()?.let { " · ${it.title}" } ?: "") else "")
            }
            if (e != null && done) OutOfReach(e, openSettings)
            BasicText("This phone is the station: keep Brocast open, on Wi-Fi and on power while on air. If it goes away, listeners keep playing your order from each other.", style = Tokens.Text.small.style(Ink.muted))
        }
        if (share) ShareOwn { share = false }
    }
}

@Composable
private fun Mark(done: Boolean, now: Boolean, text: String, under: String) = Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).alpha(if (done || now) 1f else 0.6f)) {
    Box(Modifier.size(22.dp).then(if (done) Modifier.background(Ink.accent, CircleShape) else Modifier.border(2.dp, if (now) Ink.accent else Ink.grid, CircleShape)), Alignment.Center) {
        if (done) BasicText("✓", style = Tokens.Text.small.style(Ink.onAccent)) else if (now) Box(Modifier.size(8.dp).background(Ink.accent, CircleShape))
    }
    Column(Modifier.padding(start = 12.dp)) { BasicText(text, style = Tokens.Text.body.style()); if (under.isNotEmpty()) BasicText(under, style = Tokens.Text.small.style(Ink.muted)) }
}

@Composable
internal fun ShareOwn(close: () -> Unit) {
    val ctx = LocalContext.current
    val k = OwnStation.key ?: return
    val relay = remember { ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).getString("relay", "")?.takeIf { it.length == 64 } }
    ShareQrSheet(StationEntry(k, relay, OwnStation.nym.ifEmpty { null }, "", ""), close)
}

// ---- Your station ----

/** What has to be known or done about the station, if anything. */
@Composable
private fun StationNews(e: OwnStation.Engine?, tune: (String) -> Unit, toSets: () -> Unit, openSettings: () -> Unit) {
    when {
        e == null || !e.tuned -> MessageCard(PearsEngine.view?.stations?.firstOrNull()?.nym?.takeIf { it.isNotEmpty() }?.let { "You’re listening to ${nymCase(it)}" } ?: "You’re listening to another station", "Yours is off from here",
            "It’s on air from this phone only while you listen to it. People who have the music play on.", first = Act("Go to my station", Look.OUTLINE) { OwnStation.key?.let(tune) })
        e.behind -> MessageCard(othersOrder(e), "Another phone published", "This phone goes on sharing the sets. To publish from here, start from that order.",
            first = Act("Start from that order", Look.OUTLINE) { OwnStation.rebase { n -> if (n != null) toSets() } })
        e.off -> MessageCard("You took it off the air", "Your station is resting", "Phones that have the music play on." + (e.backAtS?.let { " Listeners see that it’s back at ${hourOf(it * 1000)}." } ?: ""), first = Act("On air again") { OwnStation.start() })
        else -> OutOfReach(e, openSettings)
    }
}

/** Something was changed since the station went out: listeners don't have it yet. */
@Composable
internal fun NotOutYet(look: () -> Unit) { if (OwnStation.changed && (OwnStation.going == Going.NO || OwnStation.going == Going.DONE)) MessageCard("Changed on this phone", "Your changes aren’t out yet", "Listeners get them at a change of set, 10 minutes or more after you publish.", Tone.FIX, Act("Look it over", Look.OUTLINE, go = look)) }

@Composable
private fun HomePage(back: () -> Unit, tune: (String) -> Unit, toSets: () -> Unit, toName: () -> Unit, toWords: () -> Unit, toRestore: () -> Unit, startOver: () -> Unit, openSettings: () -> Unit, toReview: () -> Unit, startOverAfter: () -> Unit, toEvents: () -> Unit, toGive: () -> Unit, toAir: () -> Unit) {
    Named(NameTag.OWN_HOME)
    if (OwnStation.lost) { KeyGone(back, toRestore, startOver); return }
    val e = OwnStation.engine
    val sets = OwnStation.sets
    var share by remember { mutableStateOf(false) }
    var stopping by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    if (leaving) { LeaveStationPage(toWords, startOverAfter, { leaving = false }); return }
    val air = e?.leading == true && !e.off
    val state = when {
        e == null -> "Not running"
        e.off -> "Off the air" + (e.backAtS?.let { " · back at ${hourOf(it * 1000)}" } ?: "")
        e.leading && e.liveNo != null -> "On air" + if (e.queuedNo != null) " · a new order at ${hourOf(e.queuedAtMs)}" else ""
        e.leading -> "On air at ${hourOf(e.queuedAtMs)}"
        else -> "Not on air from this phone"
    }
    if (NewLook.on) {
        if (stopping) { BackHandler { stopping = false }; LookOffAir { stopping = false }; return }
        LookStationHome(state, air, e?.tuned == true, { StationNews(e, tune, toSets, openSettings) }, { share = true }, toEvents, toGive, { stopping = true }, { leaving = true }, toSets, toName, toWords, toReview, toAir, back) { if (share) ShareOwn { share = false } }
        return
    }
    Box {
        Page("Find a station", 0, back) {
            BasicText(OwnStation.name.ifBlank { "Your station" }, style = Tokens.Text.screenTitle.style().copy(fontSize = 40.sp, lineHeight = 43.sp, letterSpacing = (-0.045).em), maxLines = 3, overflow = CUT)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(11.dp)) { if (air) drawCircle(Ink.accent) else drawCircle(Ink.textSecondary, size.minDimension / 2 - 0.75.dp.toPx(), style = Stroke(1.5.dp.toPx())) }
                BasicText(state, Modifier.padding(start = 9.dp), Tokens.Text.body.style(Ink.textSecondary))
            }
            StationNews(e, tune, toSets, openSettings)
            NotOutYet(toReview)
            if (sets.any { it.out }) Card(NameTag.IN_YOUR_STATION_WHO_HOLDS_YOUR_SETS) {
                BasicText("WHO HOLDS YOUR SETS", style = Tokens.Text.cardLabel.style())
                for (s in sets.filter { it.out }) Column(Modifier.padding(vertical = 3.dp)) {
                    BasicText(s.title, style = Tokens.Text.bodyStrong.style(), maxLines = 1, overflow = CUT)
                    val n = s.holders ?: 0
                    BasicText(if (n == 0) "Only this phone, as far as it can see" else "This phone and $n ${if (n == 1) "listener" else "listeners"} connected to it", style = Tokens.Text.small.style(if (n == 0) Ink.warn else Ink.textSecondary))
                }
                BasicText("A set plays as long as anyone has it. Leave this phone on Wi-Fi until a few listeners do.", style = Tokens.Text.small.style(Ink.muted))
            }
            Column {
                if (OwnStation.going != Going.NO && OwnStation.going != Going.DONE) PlainRow("Publishing…", go = toAir)
                PlainRow("Sets and running order", setCount(sets.count { it.step == Step.READY }), go = toSets)
                PlainRow("Name, picture and colour", go = toName)
                PlainRow("Share your station") { share = true }
                EventLine(EventPlan.entry(EventStore.all.isNotEmpty(), true), EventPlan.WHAT, toEvents)
                PlainRow("Add a co-host", CoHostPlan.given(OwnStation.given.size).ifEmpty { "publish it together" }, go = toGive)
                PlainRow("The 24 words", if (OwnStation.backedUp) "" else "not yet", Ink.warn, toWords)
                PlainRow("Publish again", go = toReview)
                if (air) PlainRow("Take it off the air") { stopping = true }
                PlainRow("Take it off this phone") { leaving = true }
            }
        }
        if (share) ShareOwn { share = false }
        if (stopping) Sheet({ stopping = false }) {
            Named(NameTag.SHEET_OFF_AIR)
            BasicText("Take your station off the air?", style = Tokens.Text.screenTitle.style())
            BasicText("Listeners see that it's off and when it's back. Phones that already have the music play on.", style = Tokens.Text.body.style(Ink.textSecondary))
            for ((label, m) in listOf("For an hour" to 60, "Until tomorrow, same time" to 1440, "I don't know for how long" to null)) PillButton(label, false) { OwnStation.stop(m); stopping = false }
        }
    }
}

/** On Find a station: the way in, or the draft left half-way, or the station. */
@Composable
internal fun OwnStationRow(open: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { OwnStation.load(ctx) } }
    val sets = OwnStation.sets
    if (OwnStation.published || sets.isEmpty()) { LinkRow(if (OwnStation.published) "Your station · ${OwnStation.name.ifBlank { "restored" }}" else "Start a station", open); return }
    var sure by remember { mutableStateOf(false) }
    Card(NameTag.IN_SETTINGS_YOUR_STATION) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tile(OwnStation.name, OwnStation.colour)
            Column(Modifier.padding(start = 12.dp)) {
                BasicText(OwnStation.name.ifBlank { "Your station" }, style = Tokens.Text.bodyStrong.style(), maxLines = 1, overflow = CUT)
                BasicText("draft · ${sets.count { it.step == Step.READY }} of ${setCount(sets.size)} ready · not published", style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { PillButton(if (sure) "Tap again to discard" else "Discard", false) { if (sure) OwnStation.discard() else sure = true } }
            Box(Modifier.weight(1f)) { PillButton("Continue", true, open) }
        }
    }
}
