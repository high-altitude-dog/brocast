@file:OptIn(ExperimentalLayoutApi::class)

package org.beachsync.proto.ui.look

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.Gatherer.Is
import org.beachsync.proto.ui.*
import java.util.Locale
import kotlin.math.ln

/*
 * You in V3.0 (hand-off 103 §4): your name, making one, and its 24 words. Only how it looks is here: gathering, mixing, keeping and the words are the wizard's own (IdentityWizard.kt), which
 * hands each step its page. The words' pages serve a station's words too (LookStation.kt).
 */

private fun bytes(b: Int) = if (b < 1000) "$b B" else "%.1f KB".format(Locale.UK, b / 1000.0)
/** The first and last four of a key, to compare with. */
internal fun shortKey(k: String) = "${k.take(4)}·${k.takeLast(4)}"

/** A name on three lines, as large as they go. */
@Composable
private fun Three(nym: String) = Column(Modifier.offset(x = (-3).dp).semantics(mergeDescendants = true) { heading(); contentDescription = nymCase(nym) }, Arrangement.spacedBy((-9).dp)) {
    for (w in nymCase(nym).split(' ')) FitTitle(w, 64f, small = 38f)
}

@Composable
internal fun LookName(state: BenchState?, actions: BenchActions?, write: () -> Unit, restore: () -> Unit, make: () -> Unit, close: () -> Unit) {
    val nym = PearsEngine.view?.nym?.ifEmpty { null } ?: Identity.nym
    if (nym == null) {
        LookPage(null, close, foot = { LookButton("Make it now", onClick = make); LookButton("I have 24 words", Btn.TEXT, onClick = restore) }) {
            Gap(70.dp); LookText("Your name"); BasicText("No name yet", Modifier.padding(vertical = 8.dp), large(L.title)); LookText("You get one when you first listen to a station.")
        }
        return
    }
    LookPage(null, close, foot = { LookButton("Make a new name", Btn.TEXT, onClick = make) }) {
        LookText("Your name"); Gap(6.dp); Three(nym)
        nymBefore(Identity.was)?.let { BasicText(it, Modifier.padding(top = 8.dp), whatStyle) }
        Row(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Face(nym, null, 46.dp); LookText("Made from this phone’s own key. Nobody else can be you.", Modifier.weight(1f)) }
        LookRow("The 24 words", "They bring this name back on another phone", word = if (Identity.backedUp) "on paper" else "not yet", wordTint = if (Identity.backedUp) Ink.muted else Ink.warn, onClick = write)
        if (state != null && actions != null) {
            LookSwitch("Show my country", "Others may see it from your internet address", state.showCountry, actions::setShowCountry)
            LookSwitch("Be counted", "In the number of listeners. You listen and share either way", state.counted, actions::setCounted)
        }
        Identity.key?.let { LookRow("Your key", "Other phones know yours by it", figure = shortKey(it)) }
        LookRow("I have 24 words", "Bring an older name back to this phone", onClick = restore)
    }
}

// -- Making one --

@Composable
internal fun LookWelcome(sources: Int, next: () -> Unit, back: () -> Unit) = LookPage(null, back, foot = { LookButton("Start", onClick = next) }) {
    Named(NameTag.NAME_WELCOME_V3)
    Gap(90.dp); LookText("Your name")
    BasicText("Your phone makes its own", Modifier.padding(vertical = 10.dp).semantics { heading() }, large(L.title))
    LookText("No account, no email, no server. It gathers noise from its own parts, makes a key, and the key makes your name. Ten seconds.")
    Row(Modifier.padding(top = 16.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Dot(true, 8.dp); LookText("Already gathering, from $sources ${if (sources == 1) "source" else "sources"}") }
}

/** Each source as a few lines, taller the more it gave: how much, never what. They grow as it comes in, and stand still when it's done. */
@Composable
private fun NoiseLines(rows: List<Gatherer.Row>) {
    val used = rows.filter { it.bytes > 0 && (it.state == Is.USED || it.state == Is.GATHERING) }; val grey = Ink.muted; val lit = Ink.text
    Canvas(Modifier.fillMaxWidth().height(100.dp).clearAndSetSemantics { }) {
        val n = 72; val step = size.width / n
        for (i in 0 until n) {
            val row = used.getOrNull(i * used.size / n); val h = if (row == null) 0.03 else (ln(row.bytes + 1.0) / 11).coerceIn(0.05, 1.0) * (0.35 + 0.65 * (((i * 7919 + 13) % 97) / 97.0))
            val tall = (h * size.height / 2).toFloat(); val x = step * (i + 0.5f)
            drawLine(if (row == null || row.state == Is.GATHERING) grey else lit, Offset(x, center.y - tall), Offset(x, center.y + tall), 1.5.dp.toPx())
        }
    }
}

@Composable
internal fun LookGather(rows: List<Gatherer.Row>, playing: Boolean, camera: () -> Unit, scribble: () -> Unit, next: () -> Unit, back: () -> Unit) {
    var out by rememberSaveable { mutableStateOf(false) }
    val used = rows.filter { it.state == Is.USED || it.state == Is.GATHERING }; val waiting = rows.count { it.state == Is.GATHERING }; val left = rows.filter { it.state == Is.DROPPED || it.state == Is.OFF }
    LookPage("Gathering", back, foot = { LookButton(if (waiting == 0) "Mix them" else "Gathering", enabled = waiting == 0, onClick = next) }) {
        NoiseLines(rows)
        LookCount("${used.size}", if (waiting > 0) "sources, $waiting still coming in" else "sources, enough", 10.dp)
        LookText("You see each one’s name and how much it gave, never what it gave."); Gap(8.dp)
        for (r in used) LookRow(r.name, figure = if (r.bytes > 0) bytes(r.bytes) else null, word = if (r.bytes > 0) null else "coming", wordTint = Ink.muted, min = 44.dp, dim = r.state == Is.GATHERING)
        if (left.isNotEmpty()) LookFold("Left out", "${left.size} that gave no noise, or aren’t there", out, { out = it }) { for (r in left) LookRow(r.name, r.why?.replaceFirstChar { it.uppercase() }, min = 44.dp, dim = true) }
        if (rows.none { it.id == "camera-dark" }) LookRow("Add a dark photo", "Finger over the lens" + (if (playing) "" else ", and a second of room noise") + ". Used once, never kept", onClick = camera)
        LookRow("Add a bit of you", "Scribble, or wave the phone", onClick = scribble)
    }
}

@Composable
internal fun LookScribble(gatherer: Gatherer, next: () -> Unit, back: () -> Unit) {
    Named(NameTag.NAME_SCRIBBLE_V3)
    var mode by remember { mutableIntStateOf(0) }; val trail = remember { mutableStateListOf<Offset>() }; var count by remember { mutableIntStateOf(0) }; var moved by remember { mutableIntStateOf(0) }
    DisposableEffect(mode) { gatherer.move(mode == 1); onDispose { gatherer.move(false) } }
    LaunchedEffect(mode) { while (mode == 1) { moved = gatherer.motionBytes; delay(200) } }
    val any = count > 0 || moved > 0; val accent = Ink.accent
    LookPage("A bit of you", back, "Every wobble goes into the mix as one more source. The key is safe without it.", foot = { LookButton(if (any) "Add it and mix" else "Mix without it", if (any) Btn.FILLED else Btn.LINE, onClick = next) }) {
        LookWords(listOf("Scribble", "Move the phone"), mode) { mode = it }; Gap(6.dp)
        val box = Modifier.fillMaxWidth().height(300.dp).border(1.dp, Ink.grid, RoundedCornerShape(LS.cardRadius.dp))
        if (mode == 0) Box(box, Alignment.Center) {
            if (trail.isEmpty()) LookText("Anywhere in here", tint = Ink.muted)
            Canvas(Modifier.fillMaxSize().clipToBounds().pointerInput(gatherer) {
                detectDragGestures { c, _ -> c.consume(); val p = c.position; gatherer.touched(p.x, p.y, c.pressure, c.uptimeMillis); trail.add(p); count++; if (trail.size > 300) trail.removeAt(0) }
            }) { for (i in 1 until trail.size) drawLine(accent.copy(alpha = 0.15f + 0.6f * i / trail.size), trail[i - 1], trail[i], 2.dp.toPx(), StrokeCap.Round) }
        } else Box(box, Alignment.Center) { LookText("Wave the phone about") }
        LookRow("Added", "Not counted: nobody can measure how unpredictable a scribble is", figure = listOfNotNull(if (count > 0 || moved == 0) "$count points" else null, if (moved > 0) bytes(moved) else null).joinToString(", "))
    }
}

private val HOW = listOf(
    "The strongest source wins" to "The seed is at least as unpredictable as the best single source. A weak or broken one can’t make it worse; it can only be left out.",
    "Never from you alone" to "Brocast won’t make a key from a scribble by itself, and stops if fewer than two of the machine’s own sources work.",
    "One way only" to "Each source goes in with its name and length, through keyed BLAKE2b, into a 32-byte seed. The key is made from a hash of the seed, so the seed can’t be worked back from it.",
    "The key" to "Ed25519, as its standard asks, with about 128 bits of strength. Your name is worked out from the key.",
    "Where it’s kept" to "Once you keep the name, the seed is locked with a key in this phone’s secure hardware, in Brocast’s private files. The readings are wiped after mixing.",
)

/** [names]: each source by its name, as on the page before. [fault]: nothing was made, and why. */
@Composable
internal fun LookMix(made: Identity.Made?, names: Map<String, String>, fault: String?, again: () -> Unit, next: () -> Unit, back: () -> Unit) {
    Named(NameTag.NAME_MIX_V3)
    var how by rememberSaveable { mutableStateOf(false) }
    LookPage(null, back, foot = { if (fault != null) LookButton("Try again", onClick = again) else LookButton(if (made == null) "One moment" else "Meet your name", enabled = made != null, onClick = next) }) {
        Gap(90.dp)
        BasicText(if (fault != null) "No key was made" else if (made == null) "Mixing" else "Mixed", Modifier.padding(bottom = 8.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite }, large(L.title))
        if (fault != null) {
            LookText(if ("SOURCE" in fault) "One of the phone’s own generators gave something that can’t be right, and a key is never made from doubtful numbers." else "Nothing on this phone has changed. It may work the next time.")
            BasicText(fault.take(120), Modifier.padding(top = 10.dp), whatStyle); return@LookPage
        }
        LookText(if (made == null) "All sources go through one hash, into one seed." else "${made.used.size} sources went through one hash, into one seed. Your key comes from it, and your name from the key."); Gap(14.dp)
        LookFold("How this works", "One hash, one seed, one key", how, { how = it }) {
            for ((t, d) in HOW) LookRow(t, d, whatLines = 8)
            if (made != null) LookRow("What went in", made.used.joinToString(", ") { (id, _) -> names[id] ?: if ("touch" in id) "Your scribble" else id.replace('-', ' ') }, whatLines = 12)
        }
    }
}

@Composable
internal fun LookMeet(m: Identity.Made, busy: Boolean, fault: String?, another: () -> Unit, keep: () -> Unit, back: () -> Unit) = LookPage(null, back, foot = {
    LookButton(if (busy) "One moment" else "Keep this name", enabled = !busy, onClick = keep); LookButton("Make another", Btn.TEXT, enabled = !busy, onClick = another)
}) {
    Named(NameTag.NAME_MEET_V3)
    LookText("Meet your name"); Gap(6.dp); Three(m.nym)
    Row(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Face(m.nym, null, 46.dp); LookText("Other listeners see this. Every phone works it out from your key, so it’s yours for as long as you keep the key.", Modifier.weight(1f)) }
    LookRow("Your key", "If two listeners ever share a name, its first four tell them apart", figure = shortKey(m.key), whatLines = 3)
    Identity.nym?.let { LookText("Until you keep this one, you’re still ${nymCase(it)}.", Modifier.padding(top = 10.dp), Ink.warn) }
    if (fault != null) LookText(if (fault.startsWith("It ")) fault else "No other name could be made. Try again.", Modifier.padding(top = 10.dp), Ink.warn)
}

// -- The 24 words --

/** Before they're shown: what they're for. */
@Composable
internal fun LookBeforeWords(name: String?, later: String, show: () -> Unit, back: () -> Unit) = LookPage(null, back, foot = { LookButton("Show my words", onClick = show); LookButton(later, Btn.TEXT, onClick = back) }) {
    Gap(90.dp); if (name != null) LookText(nymCase(name))
    BasicText("Keep it on paper?", Modifier.padding(vertical = 10.dp).semantics { heading() }, large(L.title))
    LookText("24 words bring this name back on another phone. Without them you only lose the name: a new phone makes a new one, and your music isn’t touched.")
    if (Identity.backedUp) LookText("You wrote these down before.", Modifier.padding(top = 12.dp), Ink.textSecondary)
}

/** Twelve lines of two, in the order they're written: down the first column, then the second. The caller keeps them out of screenshots. */
@Composable
internal fun LookWords24(lead: String, words: List<String>?, problem: String?, again: () -> Unit, next: () -> Unit, back: () -> Unit) =
    LookPage("24 words", back, lead, foot = { if (problem != null) LookButton("Try again", onClick = again) else LookButton("I’ve written them down", enabled = words != null, onClick = next) }) {
        if (problem != null) LookText(problem, tint = Ink.warn) else if (words == null) LookText("Getting them ready.") else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
            for (c in 0..1) Column(Modifier.weight(1f)) {
                for (i in 12 * c until 12 * c + 12) Row(Modifier.heightIn(min = 38.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    BasicText("${i + 1}", Modifier.width(24.dp), monoStyle.copy(fontSize = 13.sp, color = Ink.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End)); BasicText(words[i], style = large(L.name, 19f))
                }
            }
        }
        LookText("These are Brocast’s own words, not a wallet’s. Whoever has them can be you. Never in a photo, a chat, a website or a wallet app. Screenshots are blocked here.", Modifier.padding(top = 14.dp), Ink.textSecondary)
    }

/** Three of them, one at a time, from the paper. A wrong one leads back to the words. */
@Composable
internal fun LookCheckWords(quiz: List<Pair<Int, List<String>>>, words: List<String>, look: () -> Unit, done: () -> Unit) {
    Named(NameTag.NAME_CHECK_V3)
    var at by remember(quiz) { mutableIntStateOf(0) }; var wrong by remember(quiz) { mutableStateOf<String?>(null) }
    val (i, options) = quiz[at.coerceAtMost(quiz.lastIndex)]
    LookPage(null, look, foot = { LookButton("Look at them again", if (wrong != null) Btn.FILLED else Btn.TEXT, onClick = look) }) {
        Gap(90.dp); LookText("Check ${at + 1} of ${quiz.size}")
        Row(Modifier.padding(vertical = 8.dp).semantics(mergeDescendants = true) { heading(); liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp)) { BasicText("Word", Modifier.alignByBaseline(), large(L.title)); BasicText("${i + 1}", Modifier.alignByBaseline(), large(L.figure, 84f, Ink.accent)) }
        LookText("From your paper."); Gap(16.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (w in options) Box(Modifier.heightIn(min = 48.dp).border(1.dp, if (w == wrong) Ink.warn else Color(LookTokens.Colors.sliderLine), RoundedCornerShape(50)).clickable(role = Role.Button) {
                if (words[i] != w) wrong = w else { wrong = null; if (at == quiz.lastIndex) done() else at++ }
            }.padding(horizontal = 18.dp), Alignment.Center) { BasicText(w, style = nameStyle.copy(color = if (w == wrong) Ink.warn else Ink.text)) }
        }
        if (wrong != null) LookText("That isn’t word ${i + 1} on this phone. Look at them again, and check your paper.", Modifier.padding(top = 16.dp).semantics { liveRegion = LiveRegionMode.Assertive }, Ink.warn)
    }
}
