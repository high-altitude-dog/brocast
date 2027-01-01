@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.beachsync.proto.ui.look

import android.content.Intent
import android.os.StatFs
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * The pages behind Settings in the new look (hand-off 104 §1 to §4): clock colours, what is kept and where, words explained, what leaves this phone, a computer as keeper, a stop report, the
 * camera card. Each says what its tuned page says, from the same source.
 */

// -- Clock colours --

private val HMS = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
private val FED = listOf(SourceKind.SATELLITES, SourceKind.INTERNET, SourceKind.NEARBY, SourceKind.HOLD)

@Composable
internal fun LookColours(back: () -> Unit) {
    Named(NameTag.COLOURS_V3)
    val ctx = LocalContext.current
    remember { FloodPrefs.load(ctx) }
    val tick = rememberTick(1000L).value
    val map = remember { FloodMap() }; val waiting = remember { ArrayDeque<Fed>() }
    var lead by remember { mutableStateOf(SourceKind.SATELLITES) }
    // A trial: as high as each source really stands on a good day.
    val errMs = when (lead) { SourceKind.INTERNET -> 26.1; SourceKind.NEARBY -> 28.4; SourceKind.HOLD -> 240.0; SourceKind.SATELLITES -> 0.2 }
    val calm = calm()
    val run = rememberFlood(map, false, 60, 60L, { false }, { lead }, { Flood.level(errMs * 1e6) }) { val l = waiting.toList(); waiting.clear(); l }
    fun give(k: SourceKind) { waiting.addLast(Fed(k, true, k != lead)); lead = k }
    LookPage("Clock colours", back) {
        val shape = RoundedCornerShape(LS.cardRadius.dp)
        Column(Modifier.fillMaxWidth().outset(LS.cardOut.dp).then(if (run != null) Modifier.flood(run, LS.cardRadius.toFloat(), Ink.surface, Ink.surface) else Modifier.background(Ink.surface, shape)).heightIn(min = 190.dp)
            .padding(horizontal = LS.cardPaddingH.dp, vertical = LS.cardPaddingV.dp), Arrangement.spacedBy(2.dp, Alignment.Bottom)) {   // low, so the colour's edge doesn't run through the words
            BasicText("A trial. Tap a source to feed it", style = whatStyle.copy(color = Ink.text))
            BasicText(remember(tick) { HMS.format(LocalTime.now()) }, style = large(L.figure, 56f), maxLines = 1, softWrap = false)
        }
        Gap(8.dp)
        LookWords(FED.map { it.label }, FED.indexOf(lead)) { give(FED[it]) }
        LookText(when {
            !FloodPrefs.possible -> "This phone can't draw these: they need Android 13."
            calm -> "The colour keeps still while No flashing or reduced motion is on."
            else -> "The clock fills with the colour of whichever source sets the time. Higher means more exact."
        })
        LookGroup("Look")
        Column(Modifier.selectableGroup()) {
            for (two in FloodLook.entries.chunked(2)) Row(Modifier.fillMaxWidth()) {
                for (l in two) Row(Modifier.weight(1f).heightIn(min = 46.dp).selectable(l == FloodPrefs.look, role = Role.RadioButton) { FloodPrefs.set(ctx, look = l); if (l != FloodLook.OFF) give(lead) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Dot(l == FloodPrefs.look, 10.dp); BasicText(l.label, style = nameStyle.copy(color = if (l == FloodPrefs.look) Ink.text else Ink.muted))
                }
                if (two.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        LookGroup("Speed")
        LookWords(FloodSpeed.entries.map { it.label }, FloodPrefs.speed.ordinal) { FloodPrefs.set(ctx, speed = FloodSpeed.entries[it]); give(lead) }
        Gap(8.dp)
        LookSwitch("On the lock screen too", "The Time dial fills in the same way", FloodPrefs.onLock) { FloodPrefs.set(ctx, onLock = it) }
        BasicText("On Home, internet time arrives about once a minute. Satellites answer every second, and the clock fills for one in ten. It keeps still in Battery Saver, and after any gap in the sound.", Modifier.padding(top = 8.dp), whatStyle)
    }
}

// -- Kept --

private val ORDER = listOf("Newest", "Tempo", "Longest", "Artist")

@Composable
internal fun LookKept(state: BenchState, nav: LookNav, scan: () -> Unit, back: () -> Unit) {
    Named(NameTag.KEPT_V3)
    val ctx = LocalContext.current; val lib = state.library
    val items = lib?.editions?.flatMap { it.items }?.distinctBy { it.id }.orEmpty()
    val now = rememberKept(lib)   // looked up again when a set arrives
    val kept = remember(items, now) { items.filter { lib!!.file(it.id).exists() } }; val coming = items.size - kept.size
    val infos = rememberKeptInfos(lib, kept)
    var order by remember { mutableIntStateOf(0) }; var tempos by remember { mutableStateOf(false) }
    val free by produceState(0L, now) { value = withContext(Dispatchers.IO) { runCatching { StatFs(SharedLibrary.dir(ctx).path).availableBytes }.getOrDefault(0L) } }
    /** Above the sets, or thirty of them would hide it. */
    @Composable fun Around() {
        if (coming > 0) LookRow("$coming on the way", "Here once whole and checked", figure = lib?.partPct?.takeIf { it in 0..99 }?.let { "$it %" }, onClick = nav.ahead)
        val stays = if (SharedLibrary.following(ctx)) "stays if you remove the app" else "goes when you remove the app"
        LookRow("Where they're kept", listOfNotNull(state.musicFolderText.removePrefix("Music folder: ").substringBefore(" ("), stays, free.takeIf { it > 0 }?.let { "${LookPlan.megabytes(it)} free" }).joinToString(", "), figure = now?.let { LookPlan.megabytes(it.bytes) }, onClick = { state.musicChoiceOpen = true })
        LookRow("Scan a set's code", "When somebody passes one on to you", onClick = scan)
    }
    LookPage("Kept", back) {
        if (lib == null || kept.isEmpty()) {
            BasicText("Nothing here yet", style = large(L.head, 27f)); Gap(6.dp)
            LookText("A set comes here once it's whole and checked. The first usually lands within minutes of pressing Play. What plays now plays without it."); Gap(14.dp)
            Around()
        } else {
            LookCount("${kept.size}", (if (kept.size == 1) "set, " else "sets, ") + LookPlan.length(kept.sumOf { it.seconds }) + " of music", 0.dp)
            LookText("They play with no network at all. In the beta, every set stays."); Gap(8.dp)
            Around()
            LookGroup("The sets")
            if (kept.size > 2) LookWords(ORDER, order) { order = it }
            val sorted = when (order) {
                1 -> kept.sortedBy { infos[it.id]?.bpmMain ?: 999 }; 2 -> kept.sortedByDescending { it.seconds }; 3 -> kept.sortedBy { it.artist.lowercase() }
                else -> remember(kept) { kept.sortedByDescending { lib.file(it.id).lastModified() } }
            }
            for (i in sorted) key(i.id) { SetLine(lib, i, infos[i.id]?.bpmMain, also = remember(i.id, now) { LookPlan.megabytes(lib.file(i.id).length()) }) { nav.aSet(i.id) } }
            if (infos.values.count { it.bpmMain != null } > 2) LookFold("Their tempos", "Each bar is a set, from its slowest to its fastest", tempos, { tempos = it }) { KeptTempos(kept, infos) }
        }
    }
}

/** Where sets are kept: three ways, each with what it costs. */
@Composable
internal fun LookMusicPlace(state: BenchState, choose: (String) -> Unit, back: () -> Unit) {
    Named(NameTag.MUSIC_PLACE_V3)
    val ctx = LocalContext.current; val current = state.musicChoice; val fault = state.musicChoiceError; val folderText = state.musicFolderText
    val was = if (current == SharedLibrary.DOCS || current == SharedLibrary.FOLDER || current.isEmpty()) SharedLibrary.DOCS else current
    var picked by remember { mutableStateOf(was) }
    LookPage("Where music\nis kept", back, foot = if (picked == was) null else ({ LookButton(if (picked == SharedLibrary.ALL) "Open Android's settings" else "Use this") { choose(picked) } })) {
        if (fault.isNotEmpty()) { BasicText("That folder can't be used", style = nameStyle.copy(color = Ink.warn)); LookText(fault, Modifier.padding(bottom = 10.dp)) }
        else if (!SharedLibrary.following(ctx) && SharedLibrary.chosen(ctx)) { BasicText("The folder isn't there any more", style = nameStyle.copy(color = Ink.warn)); LookText("Documents/Brocast was moved or deleted. Pick it again, or go on: Brocast fetches sets as they're needed.", Modifier.padding(bottom = 10.dp)) }
        LookRow("Now", folderText.removePrefix("Music folder: ").substringBefore(" ("), figure = rememberKept(state.library)?.let { LookPlan.megabytes(it.bytes) })
        Gap(10.dp)
        Column(Modifier.selectableGroup()) {
            LookChoice("A folder you choose", "Stays when the app is removed. After installing again, pick it once and the music is back. Brocast sees only this folder", picked == SharedLibrary.DOCS) { picked = SharedLibrary.DOCS }
            if (!BuildConfig.PLAY) LookChoice("All files access", "Stays too, with nothing to pick, but Brocast can then see all your shared files", picked == SharedLibrary.ALL) { picked = SharedLibrary.ALL }
            LookChoice("This app only", "Asks for nothing. Goes with the app, and comes down again after installing", picked == SharedLibrary.APP) { picked = SharedLibrary.APP }
        }
        if (picked == SharedLibrary.DOCS) { Gap(6.dp); LookRow("Change the folder", "The music goes in a Brocast folder inside the one you pick", onClick = { choose(SharedLibrary.FOLDER) }) }
        BasicText("Music that's already here is moved, not fetched again. It takes effect when Brocast starts again.", Modifier.padding(top = 12.dp), whatStyle)
    }
}

// -- Words explained --

@Composable
internal fun LookWordsExplained(back: () -> Unit) {
    Named(NameTag.DEFINITIONS_V3)
    BackHandler(onBack = back)
    var ask by remember { mutableStateOf("") }; val q = ask.trim()
    val shown = remember(q) { DEFINITIONS.sortedBy { it.term.lowercase() }.filter { q.isEmpty() || it.term.contains(q, true) || it.meaning.contains(q, true) } }
    LookPage("Words\nexplained", back) {
        BasicTextField(ask, { ask = it.take(40) }, Modifier.fillMaxWidth().drawBehind { drawLine(Ink.faint, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }.padding(vertical = 12.dp).semantics { contentDescription = "Search the words" },
            singleLine = true, textStyle = nameStyle, cursorBrush = SolidColor(Ink.accent), decorationBox = { field -> Box { if (ask.isEmpty()) BasicText("Search", style = nameStyle.copy(color = Ink.muted)); field() } })
        if (shown.isEmpty()) LookText("No word with “$q” in it.", Modifier.padding(top = 18.dp))
        for (d in shown) key(d.term) {
            BasicText(d.term, Modifier.padding(top = 22.dp, bottom = 3.dp).semantics { heading() }, large(L.head, 27f))
            LookText(d.meaning)
        }
    }
}

// -- What leaves this phone --

@Composable
internal fun LookLeaves(state: BenchState, back: () -> Unit) {
    Named(NameTag.LEAVES_V3)
    BackHandler(onBack = back)
    val f = rememberLeaving(state); var tab by remember { mutableIntStateOf(0) }
    LookPage("What leaves\nthis phone", back, lead = PrivacyPlan.INTRO) {
        LookWords(listOf("Your address", "You share", "Stays here"), tab) { tab = it }
        Gap(6.dp)
        for (r in when (tab) { 0 -> PrivacyPlan.seen(f); 1 -> PrivacyPlan.sent(f); else -> PrivacyPlan.kept(f) }) Column(Modifier.fillMaxWidth().padding(vertical = 9.dp).semantics(mergeDescendants = true) { }, Arrangement.spacedBy(4.dp)) {
            if (bigText()) { BasicText(r.who, style = nameStyle); BasicText(r.now, style = endStyle.copy(color = if (r.on) Ink.text else Ink.muted)) }
            else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                BasicText(r.who, Modifier.weight(1f), nameStyle)
                BasicText(r.now, Modifier.widthIn(max = 180.dp), endStyle.copy(color = if (r.on) Ink.text else Ink.muted, textAlign = TextAlign.End))
            }
            BasicText(r.what, style = whatStyle)
        }
    }
}

// -- A computer that keeps a station on air --

@Composable
internal fun LookKeeper(state: BenchState?, back: () -> Unit) {
    Named(NameTag.KEEPER_V3)
    val ctx = LocalContext.current; val k = rememberKeeperLink(state)
    LookPage("Keep a station\non air", back, lead = KEEPER_LEAD, foot = if (k == null) null else ({ LookButton("Send the steps to my computer") { sendKeeper(ctx, k) } })) {
        if (k == null) { LookText("Find a station first, or make your own. Then its steps are here."); return@LookPage }
        LookRow(k.name, if (k.own) "Your own station" else "The station you're tuned to")
        LookGroup("On the computer")
        LookText("1. Open the guide and put the keeper on. It needs about 300 MB, and space for the music."); Gap(8.dp)
        LookText("2. Start it with this line:")
        SelectionContainer(Modifier.padding(top = 10.dp)) {
            Row(Modifier.height(IntrinsicSize.Min)) { Box(Modifier.width(LS.line.dp).fillMaxHeight().background(Ink.accent)); BasicText(k.line, Modifier.padding(start = 14.dp, top = 2.dp, bottom = 2.dp), L.mono.style(Ink.textSecondary).copy(fontSize = 12.5.sp, lineHeight = 18.sp)) }
        }
        Gap(12.dp)
        LookText("3. Leave this phone open, on Wi-Fi, until the computer says that all sets are there. From then on the station goes on without it.")
        LookRow("The guide", "docs/keeper.md, on GitHub", onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(KEEPER_GUIDE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } })
        BasicText("Listeners can see the computer's network address, as with any phone that shares. It never gets the station's 24 words.", Modifier.padding(top = 10.dp), whatStyle)
    }
}

// -- Brocast stopped --

/** The report before anything is sent: the first lines, and all of it on a tap. */
@Composable
internal fun LookStopped(s: Stop, back: () -> Unit) {
    Named(NameTag.STOPPED_V3)
    val ctx = LocalContext.current
    val text = remember(s) { StopNews.text(ctx, s) }; val lines = remember(text) { text.trim().lines().map { it.replace("\tat ", "at\u00a0") } }   // "at" stays with its line
    var whole by remember(s) { mutableStateOf(false) }
    LaunchedEffect(s) { StopNews.answered(ctx) }
    val station = PearsEngine.stationKeyNow?.let { stationNamed(it) }
    val sent = remember(s, StopNews.moved) { StopNews.sent(ctx, s) }
    BackHandler(onBack = back)
    LookPage(null, back, foot = {
        if (station == null || sent == StopSent.REFUSED) LookButton("Share the report") { StopNews.send(ctx, s) }
        else if (sent == StopSent.NO) LookButton("Send it to the station") { StopNews.toStation(ctx, s) }
        if (sent == StopSent.WAITING) LookButton("Don’t send it", Btn.TEXT) { StopNews.notAfterAll(ctx, s) } else LookButton("Delete it", Btn.TEXT) { StopNews.delete(ctx, s); back() }
    }) {
        BasicText(stopWhen(s), style = whatStyle); Gap(4.dp)
        BasicText(stopWords(s), Modifier.offset(x = (-2).dp).semantics { heading() }, large(L.title, 38f))
        LookText(StopPlan.where(sent, station), Modifier.padding(top = 10.dp))
        SelectionContainer(Modifier.padding(vertical = 16.dp)) {
            Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(LS.line.dp).fillMaxHeight().background(Ink.grid))
                BasicText((if (whole) lines else lines.take(FIRST)).joinToString("\n") + if (!whole && lines.size > FIRST) "\n… ${lines.size - FIRST} more lines" else "", Modifier.padding(start = 14.dp), L.mono.style(Ink.textSecondary).copy(fontSize = 12.5.sp, lineHeight = 18.sp))
            }
        }
        if (lines.size > FIRST) LookRow(if (whole) "Only the first lines" else "The whole report", if (whole) null else "Read it before you send it", figure = "${lines.size} lines", onClick = { whole = !whole })
        BasicText("Links, network addresses, keys and places are taken out." + if (station != null && sent == StopSent.NO) " It goes to $station and nobody else, and is kept there without your name." else "", Modifier.padding(vertical = 6.dp), whatStyle)
        if (station != null && sent != StopSent.REFUSED) LookRow("Share it another way", onClick = { StopNews.send(ctx, s) })
        for (o in StopNews.all.orEmpty()) if (o.atMs != s.atMs) key(o.atMs) { LookRow(stopWhen(o), if (o.atMs < s.atMs) "An older one" else "A newer one", onClick = { StopNews.open = o }) }
    }
}
private const val FIRST = 9

// -- The camera card --

@Composable
internal fun LookCameraCard(state: BenchState, back: () -> Unit, start: (TestCardSetup) -> Unit) {
    Named(NameTag.CARD_SETUP_V3)
    val ctx = LocalContext.current
    val names = listOf("L", "R", "A", "B", "My name"); val sides = listOf(Renderer.LEFT, Renderer.BOTH, Renderer.RIGHT)
    var name by remember { mutableIntStateOf(0) }; var side by remember { mutableIntStateOf(sides.indexOf(state.channel).coerceAtLeast(0)) }
    var flash by remember { mutableIntStateOf(2) }; var click by remember { mutableStateOf(true) }; var ticks by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { ScreenPrefs.load(ctx) }
    LookPage("Camera card", back, lead = "A card over the whole screen for a third phone to film, beside another phone's, to time each one's picture and sound.", foot = {
        LookButton("Start the card") { start(TestCardSetup(if (name == 4) Identity.shown else names[name], sides[side], if (ticks) 1 else flash, click && flash == 2 && !ticks, ticks)) }
    }) {
        Gap(8.dp)
        if (!ticks) {
            BasicText("Bright flashes", style = nameStyle.copy(color = Ink.warn))
            LookText("The whole screen flashes white, up to 3 times a second. Don't use it if flashing light affects you." + if (ScreenPrefs.noFlashing) " No flashing is on: starting turns it off for the test, and it comes back on when the card closes." else "")
        }
        LookGroup("Written on it"); LookWords(names, name) { name = it }
        LookGroup("This phone plays"); LookWords(listOf("Left", "Stereo", "Right"), side) { side = it }
        if (!ticks) { LookGroup("It flashes"); LookWords(listOf("Every beat", "On beat 1", "Every second"), flash) { flash = it } }
        Gap(8.dp)
        LookSwitch("Ticks instead of flashes", "On each beat 1 of the set on air, through the speaker. The web player's Measure listens for them", ticks) { ticks = it }
        if (!ticks) { if (flash == 2) LookSwitch("Click with each flash", "10 ms long. Left at 2 kHz, right at 3 kHz", click) { click = it } else LookRow("Click with each flash", "With music, the kick drum is the sound to time", dim = true, word = "off", wordTint = Ink.muted) }
        LookGroup("Filming")
        LookText("Both phones side by side, flat, as far from the camera as each other. Use the highest frame rate, slow motion if the camera has it, with sound. Hold still for 60 seconds. Wait first until both phones have the time from satellites.")
    }
}

/** A row's dot at its front: done, in hand, or to do. */
@Composable
internal fun FrontDot(on: Boolean, tint: androidx.compose.ui.graphics.Color = Ink.accent) = Canvas(Modifier.size(9.dp)) { if (on) drawCircle(tint) else drawCircle(tint, size.minDimension / 2 - 0.75.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx())) }
