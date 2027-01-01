@file:OptIn(ExperimentalLayoutApi::class)

package org.beachsync.proto.ui.look

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.OwnStation.Going
import org.beachsync.proto.OwnStation.OwnSet
import org.beachsync.proto.OwnStation.Step
import org.beachsync.proto.ui.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Your station in V3.0 (hand-off 103 §5). Only how it looks: the sets, the words, publishing and going off the air are OwnStation's and OwnStationScreen.kt's, for both looks.
 */

private fun day(ms: Long) = SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(ms))

/** The page for [at], or false when it's one that serves both looks (the words, publishing, the station itself). */
@Composable
internal fun LookStation(at: OwnAt, go: (OwnAt) -> Unit, back: () -> Unit, choose: () -> Unit, startMs: Long?, setStart: (Long?) -> Unit, publish: () -> Unit): Boolean {
    when (at) {
        OwnAt.PICK -> Start(back, choose) { go(OwnAt.RESTORE) }
        OwnAt.SETS -> Sets(back, choose) { go(OwnAt.NAME) }
        OwnAt.NAME -> NameIt(back, startMs, setStart) { go(OwnAt.REVIEW) }
        OwnAt.REVIEW -> LookOver(back, startMs, { go(OwnAt.SETS) }, { go(OwnAt.WORDS) }) { if (OwnStation.backedUp) publish() else go(OwnAt.WORDS) }
        else -> return false
    }
    return true
}

@Composable
private fun Start(back: () -> Unit, choose: () -> Unit, restore: () -> Unit) = LookPage(null, back, foot = { LookButton("Choose files", onClick = choose); LookButton("I have a station: bring it back", Btn.TEXT, onClick = restore) }) {
    Named(NameTag.OWN_START_V3)
    Gap(70.dp); LookText("Start a station")
    BasicText("Begin with your music", Modifier.padding(vertical = 10.dp).semantics { heading() }, large(L.title))
    LookText("Pick your music files: MP3, M4A, FLAC, WAV or Opus. Each one becomes a set. Brocast does the rest, on this phone, with no account."); Gap(24.dp)
    if (OwnStation.lost) LookText("This phone can’t open your station’s key any more. Its 24 words bring it back.", Modifier.padding(bottom = 12.dp), Ink.warn)
    LookRow("Then photos and a name", "Brocast suggests a name, and a colour from your artwork", whatLines = 2)
    LookRow("Then you’re on air", "In step for everyone who listens", figure = "10 min")
    LookRow("From another app", "Share the files there, and pick Brocast", whatLines = 2)
}

@Composable
private fun Sets(back: () -> Unit, choose: () -> Unit, next: () -> Unit) {
    Named(NameTag.OWN_SETS_V3)
    val sets = OwnStation.sets; val good = sets.filter { it.step != Step.FAILED }; val ready = good.count { it.step == Step.READY || it.made }
    var open by remember { mutableStateOf<Int?>(null) }; var sure by remember { mutableStateOf(false) }; val usable = ready > 0; val accent = Ink.accent; val track = Ink.track
    OwnSetOpen(open) { open = it }?.let { return }
    LookPage("Your sets", back, foot = { if (sets.isEmpty()) LookButton("Choose files", onClick = choose) else LookButton(if (!usable) "When one set is ready" else if (OwnStation.published) "Name and colour" else "Name the station", enabled = usable, onClick = next) }) {
        if (good.isNotEmpty()) {
            LookCount(if (ready < good.size) "$ready of ${good.size}" else "${good.size}", if (ready < good.size) "ready" else "${if (good.size == 1) "set" else "sets"}, all ready", 6.dp)
            val f = good.sumOf { if (it.step == Step.READY || it.made) 100 else it.pct * 4 / 5 } / (100f * good.size)
            if (ready < good.size) Canvas(Modifier.fillMaxWidth().height(3.dp).semantics { contentDescription = "${(f * 100).toInt()} % ready" }) {
                drawLine(track, Offset(0f, center.y), Offset(size.width, center.y), size.height, StrokeCap.Round); if (f > 0) drawLine(accent, Offset(0f, center.y), Offset(size.width * f, center.y), size.height, StrokeCap.Round)
            }
            LookText("Tap a set for its photo and names. Drag them into the order they play in." + if (ready == good.size) "" else if (org.beachsync.proto.SessionService.alive) " Getting them ready is slow while music plays, so that it doesn’t stutter. Stop it and this goes much faster." else " Keep Brocast open until they’re ready.", Modifier.padding(top = 10.dp, bottom = 6.dp))
        } else if (sets.isEmpty()) LookText("Nothing here yet. Pick some music files.")
        when (OwnStation.paused) {
            "BATTERY" -> LookText("Paused: the battery is under 20 %. Plug in and it carries on. Sets that are ready stay ready.", Modifier.padding(vertical = 8.dp), Ink.warn)
            "SPACE" -> LookText("Paused: this needs about ${setRoom(OwnStation.spaceNeed)}, and ${setRoom(OwnStation.spaceFree)} is free. Free some, or remove a set.", Modifier.padding(vertical = 8.dp), Ink.warn)
        }
        SetRows(sets, { open = it }, rule = false) { s, m -> SetLine(s, m) }
        if (sets.isNotEmpty()) Box(Modifier.heightIn(min = LS.row.dp).clickable(role = Role.Button, onClick = choose), Alignment.CenterStart) { BasicText("Add more", style = nameStyle.copy(color = Ink.accent)) }
        if (good.isNotEmpty()) {
            LookRow("Playing time", figure = setLasts(good.sumOf { it.seconds }))
            if (ready < good.size && OwnStation.spaceFree > 0) LookRow("Space", "It waits below 20 % battery, unless it’s charging", figure = "${setRoom(OwnStation.spaceNeed)} of ${setRoom(OwnStation.spaceFree)}")
        }
        // Only a draft: a published station goes off the air, and its sets out one by one.
        if (sets.isNotEmpty() && !OwnStation.published) LookRow("Discard this draft", if (sure) "The sets, the name and its key go. Your own files stay" else null, word = if (sure) "tap again" else null, wordTint = Ink.warn, onClick = { if (sure) { OwnStation.discard(); back() } else sure = true })
    }
}

/** A set: its name, then who and how long, or what's wrong with it, in amber. */
@Composable
private fun SetLine(s: OwnSet, m: Modifier) {
    val thin = s.kbps in 1 until 128; val failed = s.step == Step.FAILED
    val note = when { failed -> setTrouble(s); thin -> "${s.kbps} kbps may sound thin next to the others. Keep it or remove it."; s.seconds in 1..59 -> "Under a minute. Fine as a jingle: it plays in the order like any set."; else -> null }
    Row(m.heightIn(min = LS.row.dp).padding(start = 8.dp, top = 6.dp, bottom = 6.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        SetArt(s)
        Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
            BasicText(s.title, style = nameStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(listOf(s.artist.ifEmpty { "Add the artist" }, if (s.seconds > 0) setLasts(s.seconds) else "", if (s.kbps > 0) "${s.format} ${s.kbps}" else s.format).filter { it.isNotEmpty() }.joinToString(", "), style = whatStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) BasicText(note, style = whatStyle.copy(color = Ink.warn))
        }
        val pct = if (s.step == Step.STORING) 80 + s.pct / 5 else s.pct * 4 / 5; val busy = (s.step == Step.CONVERTING || s.step == Step.STORING) && !(s.made && !PearsEngine.running)
        BasicText(when { failed -> "left out"; s.step == Step.WAITING -> "waiting"; s.step == Step.READING -> "reading"; busy -> "$pct %"; thin -> "check"; else -> "ready" }, style = if (busy) monoStyle.copy(color = Ink.accent) else whatStyle.copy(color = if (failed || thin) Ink.warn else Ink.muted))
    }
}

/** What's typed, on a line. */
@Composable
internal fun LookTyped(now: String, hint: String, label: String, title: Boolean = false, set: (String) -> Unit) {
    val style = if (title) large(L.title, 40f) else nameStyle; val line = Ink.faint
    BasicTextField(now, set, Modifier.fillMaxWidth().drawBehind { drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }.heightIn(min = 48.dp).padding(vertical = 10.dp).semantics { contentDescription = label },
        singleLine = !title, maxLines = if (title) 2 else 1, textStyle = style, cursorBrush = SolidColor(Ink.accent), decorationBox = { field -> Box(contentAlignment = Alignment.CenterStart) { if (now.isEmpty()) BasicText(hint, style = style.copy(color = Ink.muted)); field() } })
}

@Composable
private fun NameIt(back: () -> Unit, startMs: Long?, setStart: (Long?) -> Unit, next: () -> Unit) {
    Named(NameTag.OWN_NAME_V3)
    val ctx = LocalContext.current; val sets = OwnStation.sets.filter { it.step != Step.FAILED }; val total = sets.sumOf { it.seconds }
    val ideas = remember(sets.map { it.artist to it.title }) { OwnStationPlan.names(sets.map { it.artist }, PearsEngine.view?.nym?.let { nymCase(it) }, sets.firstOrNull()?.title) }
    var all by rememberSaveable { mutableStateOf(false) }; var line by rememberSaveable { mutableStateOf(false) }; var tags by rememberSaveable { mutableStateOf(false) }; var tagText by rememberSaveable { mutableStateOf(OwnStation.tags.joinToString(", ")) }
    var picture by remember { mutableStateOf(false) }
    if (picture) { StationPicturePage { picture = false }; return }
    LookPage(null, back, foot = { LookButton(if (OwnStation.name.isBlank()) "Give it a name first" else "Look it over", enabled = OwnStation.name.isNotBlank(), onClick = next) }) {
        LookText("Your station’s name"); LookTyped(OwnStation.name, "Name it", "Your station’s name", title = true) { OwnStation.about(name = it.replace("\n", " ")) }
        BasicText("Anyone looking for stations sees it.", Modifier.padding(top = 8.dp), whatStyle)
        val others = ideas.filter { !it.equals(OwnStation.name, true) }
        if (others.isNotEmpty()) FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp)) {
            for (i in others) Box(Modifier.heightIn(min = 44.dp).border(1.dp, Color(LookTokens.Colors.sliderLine), RoundedCornerShape(50)).clickable(role = Role.Button, onClickLabel = "Use this name") { OwnStation.about(name = i) }.padding(horizontal = 16.dp), Alignment.Center) { BasicText(i, style = nameStyle) }
        }
        LookGroup("Its picture"); StationPictureRow { picture = true }
        val art = OwnStation.suggested; val every = all || art.isEmpty()
        LookGroup(if (every) "Its colour" else "Its colour, from your artwork")
        val shown = if (every) StationColour.PALETTE.values.map { "#%06X".format(it and 0xFFFFFF) } else art
        FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(10.dp)) {
            for (h in shown) { val c = stationTint(h); val on = stationTint(OwnStation.colour) == c
                Box(Modifier.size(46.dp).selectable(on, role = Role.RadioButton) { OwnStation.about(colour = h) }.border(2.dp, if (on) Ink.text else Color.Transparent, CircleShape).padding(5.dp).background(c, CircleShape).semantics { contentDescription = StationColour.name(c) }) }
            if (!every) Box(Modifier.height(46.dp).clickable(role = Role.Button) { all = true }.padding(horizontal = 6.dp), Alignment.Center) { BasicText("More", style = nameStyle.copy(color = Ink.accent)) }
        }
        LookGroup("Firefly colours, one for each beat"); FireflyColours(nameStyle.copy(color = Ink.accent), tick = false)
        Gap(14.dp)
        LookRow("When", "Then all day long" + if (total in 1 until 86400) ", ${OwnStationPlan.timesADay(total)}" else "", word = startMs?.let(::day) ?: "as soon as it’s ready", onClick = { pickStart(ctx, startMs) { setStart(it) } })
        if (startMs != null) Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { setStart(null) }, Alignment.CenterStart) { BasicText("As soon as it’s ready instead", style = nameStyle.copy(color = Ink.accent)) }
        LookRow("A line about it", OwnStation.line.ifEmpty { null }, word = if (line) null else if (OwnStation.line.isEmpty()) "add" else "change", wordTint = Ink.accent, onClick = { line = !line })
        if (line) LookTyped(OwnStation.line, "What it’s like", "A line about it") { OwnStation.about(line = it) }
        LookRow("Tags", if (OwnStation.tags.isEmpty()) "People find it by them: house, sunset" else OwnStation.tags.joinToString(", "), word = if (tags) null else if (OwnStation.tags.isEmpty()) "add" else "change", wordTint = Ink.accent, onClick = { tags = !tags })
        if (tags) LookTyped(tagText, "Up to 5, with commas", "Tags") { v -> tagText = v.take(100); OwnStation.about(tags = v.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { it.take(16) }.distinct()) }
    }
}

/** One round of the order: a stretch for each set, from the top, as long as it plays. The first is lit. */
@Composable
private fun OrderRing(sets: List<OwnSet>, start: Long, soon: Boolean) {
    val total = sets.sumOf { it.seconds }; val arcs = remember(sets.map { it.seconds }) { OwnStationPlan.ring(sets.map { it.seconds }) }; val c = stationTint(OwnStation.colour); val track = Ink.track
    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), Alignment.Center) {
        Box(Modifier.widthIn(max = 300.dp).fillMaxWidth(0.84f).aspectRatio(1f).semantics(mergeDescendants = true) { contentDescription = "The running order, ${setCount(sets.size)} in ${setLasts(total)}" }, Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 13.dp.toPx(); val at = Offset(w / 2, w / 2); val box = Size(size.width - w, size.height - w)
                if (arcs.isEmpty()) drawArc(track, 0f, 360f, false, at, box, style = Stroke(w))
                arcs.forEachIndexed { i, (from, sweep) -> drawArc(c.copy(alpha = if (i == 0) 1f else 0.42f), from - 90f, sweep, false, at, box, style = Stroke(w)) }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(if (soon) "On air about" else "On air at", style = textStyle); BasicText(hourOf(start), style = large(L.count, 58f)); if (total > 0) BasicText("round every ${setLasts(total)}", style = whatStyle)
            }
        }
    }
}

@Composable
private fun LookOver(back: () -> Unit, startMs: Long?, toSets: () -> Unit, toWords: () -> Unit, publish: () -> Unit) {
    Named(NameTag.OWN_REVIEW_V3)
    val sets = OwnStation.sets.filter { it.step != Step.FAILED }; val waiting = sets.count { it.pending && !(it.made && !PearsEngine.running) }; val kept = sets.count { it.kept }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(10_000); now = System.currentTimeMillis() } }
    val start = startMs ?: (now + 11 * 60_000L); val can = sets.isNotEmpty() && waiting == 0
    LookPage(OwnStation.name, back, foot = {
        LookButton(when { sets.isEmpty() -> "Add a set first"; waiting > 0 -> "When $waiting more ${if (waiting == 1) "is" else "are"} ready"; OwnStation.backedUp -> "Publish"; else -> "Write down the words" }, enabled = can || sets.isEmpty(), onClick = if (sets.isEmpty()) toSets else publish)
    }) {
        OrderRing(sets, start, startMs == null)
        if (OwnStation.published) LookText("A change goes out at a change of set, 10 minutes or more after you publish.", Modifier.padding(bottom = 8.dp))
        LookRow("Sets", listOfNotNull(if (kept > 0) "$kept kept as Opus" else null, if (sets.size > kept) "${sets.size - kept} converted here" else null).joinToString(", ").ifEmpty { null }, figure = "${sets.size}", onClick = toSets)
        val bare = sets.count { it.pic == null }
        LookRow("Photos", if (bare == 0) null else if (OwnStation.picture != null) "The station’s picture stands in for the rest" else "The rest show their initials", figure = "${sets.size - bare} of ${sets.size}", onClick = toSets)
        LookRow("The station is", "Keep it on Wi-Fi, charging, with Brocast open and tuned to it", word = "this phone", whatLines = 3)
        LookRow("Its own name", "From its key. Listeners see it on the station’s page", word = nymCase(OwnStation.nym))
        LookRow("The 24 words", if (OwnStation.backedUp) null else "About 2 minutes, on paper. Without them a lost phone is a lost station", word = if (OwnStation.backedUp) "on paper" else "do this first", wordTint = if (OwnStation.backedUp) Ink.muted else Ink.warn, onClick = toWords, whatLines = 3)
        if (OwnStation.key == null) LookText("The station’s key is being made. It takes a few seconds.", Modifier.padding(top = 8.dp), Ink.warn)
        LookText("Publishing signs the sets and their order with the station’s key, and this phone tunes in to it. You can change anything later.", Modifier.padding(top = 12.dp), Ink.textSecondary)
    }
}

// -- Going on air --

/** Each step as a line with a dot: lit when it's done, a ring while it's going on. */
@Composable
private fun StepLine(done: Boolean, now: Boolean, text: String, under: String? = null, figure: String? = null) = LookRow(text, under, figure, word = if (figure == null && now) "now" else null, wordTint = Ink.accent, dim = !done && !now, lead = { Box(Modifier.width(12.dp)) { Dot(done, 8.dp) } }, whatLines = 3, talk = listOfNotNull(text, figure, if (done) "done" else if (now) "going on now" else "still to come", under).joinToString(", "))

@Composable
internal fun LookAir(done: Boolean, leftMs: Long, sets: List<OwnSet>, share: () -> Unit, events: () -> Unit, giveUp: () -> Unit, openSettings: () -> Unit, home: () -> Unit, back: () -> Unit, over: @Composable BoxScope.() -> Unit) {
    Named(NameTag.OWN_AIR_V3)
    val going = OwnStation.going; val e = OwnStation.engine; val holders = sets.maxOfOrNull { it.holders ?: 0 } ?: 0
    LookPage(null, back, over = over, foot = {
        if (done) { LookButton("Share it", onClick = share); LookButton(EventPlan.entry(EventStore.all.isNotEmpty(), true), Btn.LINE, onClick = events); LookButton("Go to my station", Btn.TEXT, onClick = home) } else if (going == Going.NO) LookButton("Go to my station", Btn.LINE, onClick = home) else LookButton("Stop publishing", Btn.LINE, onClick = giveUp)
    }) {
        val again = OwnStation.editionNo > 1
        LookText(if (!done) "Leave it working" else if (leftMs > 0 && again) "Your changes, in" else if (leftMs > 0) "On air in" else "On air")
        if (done && leftMs in 1 until 3_600_000) BasicText("%d:%02d".format(leftMs / 60_000, leftMs / 1000 % 60), style = large(L.figure, 92f, stationTint(OwnStation.colour))) else if (done && leftMs > 0) BasicText(hourOf(OwnStation.onAirMs), style = large(L.figure, 92f, stationTint(OwnStation.colour)))
        FitTitle(OwnStation.name.ifBlank { "Your station" }, 44f, Modifier.semantics { heading() })
        LookText(if (!done) "A minute or two. This phone does it all." else if (leftMs > 0 && again) "Listeners hear them from ${hourOf(OwnStation.onAirMs)}. Until then your station plays on as it was." else if (leftMs > 0) "It starts at ${hourOf(OwnStation.onAirMs)}. Share it now, so people are there when it does." else "Everyone who listens hears it in step.", Modifier.padding(top = 6.dp, bottom = 12.dp))
        StepLine(OwnStation.backedUp, false, "The 24 words are on paper")
        StepLine(going > Going.TUNING, going == Going.TUNING, "Tuned in to your station")
        StepLine(going > Going.SETS, going == Going.SETS, "Every set is ready", figure = if (going == Going.SETS) "${sets.size} of ${OwnStation.sets.count { it.step != Step.FAILED }}" else null)
        StepLine(done, going == Going.SIGNING, "Signed ${setCount(sets.size)} and their order")
        StepLine(done && e?.onDht == true, done && e?.onDht != true, "Others can find it", if (done && e?.onDht != true) "It’s tried again until it works" else null)
        StepLine(done && holders > 0, done && holders == 0, if (holders > 0) "$holders ${if (holders == 1) "listener has" else "listeners have"} a whole set" else "The first listener", if (holders > 0) null else "They fetch a set from this phone, then from each other")
        StepLine(done && leftMs <= 0, false, "On air", if (done) sets.firstOrNull()?.title else null, figure = if (done) hourOf(OwnStation.onAirMs) else null)
        if (e != null && done) { Gap(10.dp); OutOfReach(e, openSettings) }
        LookText("This phone is the station: keep Brocast open, on Wi-Fi and charging. If it goes away, listeners play your order on from each other.", Modifier.padding(top = 12.dp), Ink.textSecondary)
    }
}

// -- The station itself --

@Composable
internal fun LookStationHome(state: String, air: Boolean, tuned: Boolean, news: @Composable () -> Unit, share: () -> Unit, events: () -> Unit, coHost: () -> Unit, off: () -> Unit, leave: () -> Unit, toSets: () -> Unit, toName: () -> Unit, toWords: () -> Unit, toReview: () -> Unit, toAir: () -> Unit, back: () -> Unit, over: @Composable BoxScope.() -> Unit) {
    Named(NameTag.OWN_HOME_V3)
    val sets = OwnStation.sets; val out = sets.filter { it.out }; val fresh = sets.count { it.step == Step.READY && !it.out }; var who by rememberSaveable { mutableStateOf(false) }
    val busy = OwnStation.going != Going.NO && OwnStation.going != Going.DONE
    LookPage(null, back, over = over, foot = { if (busy) LookButton("See how it’s going", onClick = toAir) else if (fresh > 0) LookButton("Publish ${setCount(fresh)} more", onClick = toReview) else if (OwnStation.changed) LookButton("Publish the changes", onClick = toReview) else LookButton("Share it", onClick = share) }) {
        LookText("Your station"); FitTitle(OwnStation.name.ifBlank { "Your station" }, 48f, Modifier.padding(top = 4.dp).semantics { heading() })
        Row(Modifier.padding(top = 8.dp, bottom = 12.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) { Dot(air, 9.dp, stationTint(OwnStation.colour)); LookText(state) }
        val mesh = PearsEngine.view; val held = out.map { it.holders ?: 0 }
        if (tuned && mesh != null && out.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            for ((n, w) in listOfNotNull(mesh.others to "listening", if (held.min() > 0) held.min() to "or more hold each set" else null)) Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) { BasicText("$n", style = large(L.count)); BasicText(w, style = whatStyle) }
        }
        if (out.isNotEmpty()) LookText(OwnStationPlan.heldSaid(held), Modifier.padding(bottom = 10.dp), if (held.min() == 0) Ink.warn else null)
        news(); if (OwnStation.changed && fresh == 0) LookText("You’ve changed something since it went out. Listeners don’t have that yet.", Modifier.padding(bottom = 10.dp))
        LookRow("Sets and running order", if (out.isEmpty()) null else "${setLasts(out.sumOf { it.seconds })} a round", word = setCount(sets.count { it.step == Step.READY }), onClick = toSets)
        if (out.isNotEmpty()) LookFold("Who holds your sets", "As far as this phone can see", who, { who = it }) { for (s in out) { val n = s.holders ?: 0; LookRow(s.title, if (n == 0) "Only this phone" else "This phone, and $n connected to it", figure = "${n + 1}", whatTint = if (n == 0) Ink.warn else null) } }
        LookRow("Name, picture, colour, tags", onClick = toName)
        LookRow("The 24 words", if (OwnStation.backedUp) null else "Without them a lost phone is a lost station", word = if (OwnStation.backedUp) "on paper" else "not yet", wordTint = if (OwnStation.backedUp) Ink.muted else Ink.warn, onClick = toWords)
        val room = out.sumOf { it.bytes }; if (room > 0) LookRow("The files you published", "Kept on this phone", figure = setRoom(room))
        if (fresh > 0 || busy || OwnStation.changed) LookRow("Share it", "A code, a link, or a nearby phone", onClick = share)
        LookRow(EventPlan.entry(EventStore.all.isNotEmpty(), true), EventPlan.WHAT, onClick = events)
        LookRow("Add a co-host", if (OwnStation.given.isEmpty()) "Somebody who publishes with you, from their own phone" else null, word = CoHostPlan.given(OwnStation.given.size).ifEmpty { null }, onClick = coHost)
        if (!busy) LookRow("Publish again", "A new order, name or colour goes out then", onClick = toReview)
        if (air) LookRow("Take it off the air", "For an hour, until tomorrow, or longer", onClick = off)
        LookRow("Take it off this phone", "Its 24 words bring it back, here or on another", onClick = leave, whatLines = 2)
    }
}

/** Off the air: three choices, one button, and nothing red: it's no danger to anybody's music. */
@Composable
internal fun LookOffAir(close: () -> Unit) {
    Named(NameTag.OWN_OFF_V3)
    var pick by rememberSaveable { mutableIntStateOf(0) }; val now = remember { System.currentTimeMillis() }; val times = listOf(60, 1440, null)
    LookPage(null, close, foot = { LookButton("Take it off") { OwnStation.stop(times[pick]); close() }; LookButton("Leave it on", Btn.TEXT, onClick = close) }) {
        Gap(80.dp); LookText(OwnStation.name.ifBlank { "Your station" })
        BasicText("Take it off the air?", Modifier.padding(vertical = 10.dp).semantics { heading() }, large(L.title))
        LookText("Phones that have your music play on. Listeners see when you’re back."); Gap(12.dp)
        Column(Modifier.selectableGroup()) {
            LookChoice("For an hour", "Back at ${hourOf(now + 3_600_000)}", pick == 0) { pick = 0 }
            LookChoice("Until tomorrow", "Back at ${hourOf(now + 86_400_000)}", pick == 1) { pick = 1 }
            LookChoice("I don’t know for how long", null, pick == 2) { pick = 2 }
        }
    }
}
