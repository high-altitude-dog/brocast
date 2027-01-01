@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.beachsync.proto.ui.look

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import kotlin.math.ceil
import kotlin.math.roundToInt

/* Run a test in the new look (hand-off 104 §1). What it does is RunATest.kt's; this is how it looks: one answer on a page, and the rest as lines. */

@Composable
internal fun LookRunATest(state: BenchState, actions: BenchActions, log: () -> Unit, back: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { SavedTests.refresh(ctx.applicationContext) }
    when (TestRun.phase) {
        TestRun.Phase.COUNTDOWN, TestRun.Phase.RUNNING -> Going(TestRun.phase == TestRun.Phase.COUNTDOWN)
        TestRun.Phase.ASK -> { BackHandler { TestRun.asked() }; TestRun.last?.let { r -> Where(r, { TestRun.asked() }) { TestPages.shown = it; TestRun.asked() } } }
        TestRun.Phase.IDLE -> {
            BackHandler { TestPages.leave(back) }
            val leave = { TestPages.leave(back) }
            when (TestPages.at) {
                TestPages.At.CHOOSE -> Choose(leave)
                TestPages.At.CHECK -> Before(state, actions, leave)
                TestPages.At.RESULT -> TestPages.shown?.let { Answer(state, it, log, leave) }
                TestPages.At.SAVED -> Saved(leave)
            }
        }
    }
}

@Composable
private fun Choose(back: () -> Unit) = LookPage("Run a test", back, lead = "It records what the phone did, asks where you were, and saves both here. Nothing leaves the phone unless you share it.") {
    Named(NameTag.TEST_CHOOSE_V3)
    for (k in TestKind.entries) {
        val last = SavedTests.list?.firstOrNull { it.kind == k.id }
        LookRow(k.title, k.about + (last?.let { " Last time, ${testAgo(it.startMs)}: ${it.verdict.said()}." } ?: ""), whatLines = 5, dim = !k.built, figure = if (k.built) "${k.maxS / 60} min" else null, word = if (k.built) null else "not yet", wordTint = Ink.muted,
            onClick = if (k.built) ({ TestPages.kind = k; TestPages.at = TestPages.At.CHECK }) else null)
    }
    Gap(12.dp)
    LookRow("Saved tests", figure = "${SavedTests.list?.size ?: 0}", onClick = { TestPages.at = TestPages.At.SAVED })
}

/** A dot for each thing it needs; an amber ring for what isn't so yet, with the way to put it right on the same line. */
@Composable
private fun Before(state: BenchState, actions: BenchActions, back: () -> Unit) {
    Named(NameTag.TEST_BEFORE_V3)
    val ctx = LocalContext.current; val k = TestPages.kind
    rememberTick(1000L).value   // looks again every second, so coming back from Android's settings is enough
    val rows = checksFor(k, TestRun.facts(ctx, state.satellites, state.session != null || state.earcup != null, state.library?.haveSets ?: 0, TestFeatures.on)).filterNot { BuildConfig.PLAY && it.fix == TestFix.BACKGROUND }
    val open = rows.count { it.light == Light.STOP }; val hard = rows.any { it.hard }
    fun start() = TestRun.start(ctx, k, rows) { dir -> actions.startTest(k, dir) }
    LookPage(null, back, foot = {
        LookButton(if (hard) "Stop the music first" else if (k.sound) "Go: music in ${TestRun.COUNT_S} s" else "Start, up to ${k.maxS / 60} minutes", enabled = open == 0) { start() }
        if (open > 0 && !hard) LookButton("Start anyway; it may not count", Btn.TEXT) { start() }
    }) {
        BasicText("Before you start", style = whatStyle); Gap(4.dp)
        BasicText(k.title, Modifier.offset(x = (-2).dp).semantics { heading() }, large(L.title, 38f))
        LookText(if (k.sound) "Keep Brocast open. The music stops when the test ends." else "Keep Brocast open. You can lock the screen.", Modifier.padding(top = 6.dp, bottom = 12.dp))
        for (r in rows) key(r.label) {
            val ok = r.light == Light.OK; val f = r.fix
            LookRow(r.label, plain(r.detail), lead = { FrontDot(ok, if (ok) Ink.accent else Ink.warn) }, word = f?.word?.lowercase(), wordTint = if (r.light == Light.STOP) Ink.warn else Ink.textSecondary, onClick = if (f != null) ({ mend(ctx, f, actions) }) else null)
        }
    }
}

@Composable
private fun Going(counting: Boolean) {
    Named(NameTag.TEST_RUNNING_V3)
    val v = TestRun.view ?: return
    var sure by remember { mutableStateOf(false) }
    LaunchedEffect(sure) { if (sure) { delay(3000); sure = false } }
    val stop = { if (sure || counting) TestRun.stop() else sure = true }
    BackHandler { stop() }
    LookPage(null, { stop() }, foot = {
        if (sure) BasicText("Go back again to stop the test", Modifier.align(Alignment.CenterHorizontally), whatStyle)
        LookButton("Stop", Btn.LINE) { TestRun.stop() }
    }) {
        BasicText(v.kind.title, style = whatStyle)
        if (counting) {
            BasicText("${ceil(TestRun.COUNT_S - v.s).toInt().coerceIn(0, TestRun.COUNT_S)}", Modifier.offset(x = (-3).dp), large(L.figure))
            LookText("Music starts at 0, with the volume at ${v.volumePct} %. Stop cancels it."); Gap(14.dp)
            LookBar((v.s / TestRun.COUNT_S).toFloat())
        } else {
            BasicText(minSec(v.s), Modifier.offset(x = (-3).dp), large(L.figure))
            LookText("of ${minSec(v.kind.maxS.toDouble())} at most"); Gap(14.dp)
            LookBar((v.s / v.kind.maxS).toFloat()); Gap(18.dp)
            BasicText(v.headline, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, large(L.head, 24f)); LookText(plain(v.detail))
            v.early?.let { LookText(it, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Assertive }, Ink.warn) }
            Gap(12.dp)
            for (s in v.steps) key(s.label) { val todo = s.state == TestStep.State.TO_DO; LookRow(s.label, min = 44.dp, dim = todo, lead = { FrontDot(s.state == TestStep.State.DONE, if (todo) Ink.muted else Ink.accent) }, figure = s.value.ifEmpty { null }) }
        }
    }
}

/** The test's own words, as this look says them. */
private fun plain(s: String) = s.replace(" · ", ", ").replace("NTP", "internet time").replace("GPS", "satellites")

/** Several of a few: words with a dot before each one that's on. */
@Composable
private fun Several(all: List<String>, on: List<String>, set: (String) -> Unit) = FlowRow(Modifier.offset(x = (-15).dp), Arrangement.spacedBy(LS.wordGap.dp)) {
    for (t in all) Row(Modifier.heightIn(min = 46.dp).toggleable(t in on, role = Role.Checkbox) { set(t) }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.size(LS.wordDot.dp)) { if (t in on) FrontDot(true) }
        BasicText(t, style = nameStyle.copy(color = if (t in on) Ink.text else Ink.muted))
    }
}

/** Where were you? Each one can be left out. */
@Composable
private fun Where(r: TestRecord, skip: () -> Unit, saved: (TestRecord) -> Unit) = key(r.id) {
    Named(NameTag.TEST_ASK_V3)
    val ctx = LocalContext.current
    // What the phone knows is about now, so it's filled in only for the test that has just ended.
    var answers by remember { mutableStateOf(if (TestRun.phase == TestRun.Phase.ASK) TestRun.guesses(ctx) else emptyMap()) }
    var rating by remember { mutableStateOf<Int?>(null) }; var tags by remember { mutableStateOf(emptyList<String>()) }; var note by remember { mutableStateOf("") }
    LookPage("Where were you?", skip, lead = "Leave out what you like. It's saved with the test.", foot = {
        LookButton("Save it") { val x = r.copy(answers = answers, rating = rating, tags = tags, note = note.trim()); SavedTests.answer(ctx.applicationContext, x); saved(x) }
        LookButton("Skip", Btn.TEXT, onClick = skip)
    }) {
        for (q in TEST_QUESTIONS) key(q.id) { LookGroup(q.title); LookWords(q.options, q.options.indexOf(answers[q.id])) { i -> val o = q.options[i]; answers = if (answers[q.id] == o) answers - q.id else answers + (q.id to o) } }
        LookGroup("How did it feel, from 1 to 5?"); LookWords((1..5).map { "$it" }, (rating ?: 0) - 1) { rating = if (rating == it + 1) null else it + 1 }
        Several(TEST_TAGS, tags) { t -> tags = if (t in tags) tags - t else TEST_TAGS.filter { it in tags || it == t } }
        LookGroup("Anything unusual?"); LookTyped(note, "A line, if you like", "Anything unusual?") { note = it.take(200) }
    }
}

/** A verdict in a word. */
private fun TestVerdict?.said() = when (this) { TestVerdict.PASS -> "good"; TestVerdict.FAIL -> "not good"; TestVerdict.VOID -> "doesn't count"; null -> "not finished" }

/** The answer as a figure, then the rest as lines. */
@Composable
private fun Answer(state: BenchState, r: TestRecord, log: () -> Unit, back: () -> Unit) {
    Named(NameTag.TEST_RESULT_V3)
    val ctx = LocalContext.current; val taps = rememberTaps() ?: 0
    var with by remember { mutableStateOf(false) }; var ask by remember(r.id) { mutableStateOf(false) }
    if (ask) { BackHandler { ask = false }; Where(r, { ask = false }) { TestPages.shown = it; ask = false }; return }
    LookPage(null, back, foot = { LookButton("Share it") { sendTests(ctx, listOf(r), with) }; LookButton("Done", Btn.TEXT, onClick = back) }) {
        BasicText("${r.title}, ${testAgo(r.startMs)}", style = whatStyle)
        val first = r.figures.firstOrNull()
        if (first != null) { FitTitle(first.first, 64f); LookText(plain(first.second)) } else FitTitle(r.verdict.said().replaceFirstChar { it.uppercase() }, 46f)
        Gap(12.dp)
        BasicText(r.verdict.said().replaceFirstChar { it.uppercase() }, style = nameStyle.copy(color = if (r.verdict == TestVerdict.PASS) Ink.accent else Ink.warn))
        LookText(plain(r.line).trimEnd('.') + "." + (r.reason?.let { " ${plain(it).replaceFirstChar { c -> c.uppercase() }.trimEnd('.')}." } ?: "")); Gap(12.dp)
        for ((v, l) in r.figures.drop(1)) LookRow(plain(l).replaceFirstChar { it.uppercase() }, figure = plain(v))
        val where = conditions(r.answers, r.tags)
        LookRow("Where you were", where.replace(" · ", ", ").ifEmpty { null }, word = if (r.answered) r.rating?.let { "$it of 5" } else "say it", wordTint = if (r.answered) null else Ink.accent, onClick = if (r.answered) null else ({ ask = true }))
        if (r.note.isNotEmpty()) LookRow("You wrote", r.note, whatLines = 6)
        LookRow("Files", "sessions/${r.id}, in this phone's Brocast folder")
        if (TestRun.last?.id == r.id && state.eventLog != null && state.eventLog === TestRun.events) LookRow("Event log", "What happened during it", onClick = log)
        if (taps > 0) LookSwitch("Share your moments too", "$taps, from the visuals", with) { with = it }
    }
}

@Composable
private fun Saved(back: () -> Unit) {
    Named(NameTag.TEST_SAVED_V3)
    val ctx = LocalContext.current
    var gone by remember { mutableStateOf<TestRecord?>(null) }
    val drop = { gone?.let { SavedTests.remove(ctx.applicationContext, it) }; gone = null }; val dropNow by rememberUpdatedState(drop)
    LaunchedEffect(gone) { if (gone != null) { delay(5000); dropNow() } }
    DisposableEffect(Unit) { onDispose { dropNow() } }
    val taps = rememberTaps() ?: 0; var with by remember { mutableStateOf(false) }
    val list = SavedTests.list?.filter { it.id != gone?.id }.orEmpty()
    LookPage("Saved tests", back, foot = if (list.isEmpty()) null else ({ LookButton("Share them all", Btn.TEXT) { drop(); sendTests(ctx, list, with) } }),
        over = { gone?.let { r -> Toast("${r.title}, ${testAgo(r.startMs)}, deleted", "Undo", { gone = null }, Modifier.align(Alignment.BottomCenter)) } }) {
        if (list.isEmpty()) { BasicText("None yet", style = large(L.head, 27f)); LookText("Each test you run is saved here, on this phone only.") }
        for (r in list) key(r.id) {
            var x by remember { mutableFloatStateOf(0f) }; val away by rememberUpdatedState({ drop(); gone = r })
            Box(Modifier.offset { IntOffset(x.roundToInt(), 0) }.pointerInput(r.id) { detectHorizontalDragGestures(onDragEnd = { if (x < -size.width * 0.35f) away() else x = 0f }, onDragCancel = { x = 0f }) { change, dx -> change.consume(); x = (x + dx).coerceAtMost(0f) } }
                .semantics { customActions = listOf(CustomAccessibilityAction("Delete") { away(); true }) }) {
                LookRow(r.title, testAgo(r.startMs).replaceFirstChar { it.uppercase() } + (r.rating?.let { ", $it of 5" } ?: "") + (r.reason?.let { ". ${it.replaceFirstChar { c -> c.uppercase() }}" } ?: ""), word = r.verdict.said(), wordTint = if (r.verdict == TestVerdict.PASS) Ink.accent else Ink.textSecondary,
                    onClick = { drop(); TestPages.shown = r; TestPages.fromSaved = true; TestPages.at = TestPages.At.RESULT })
            }
        }
        if (list.isNotEmpty()) {
            Gap(14.dp); LookBar((SavedTests.bytes / 1e6 / TESTS_MB).toFloat())
            BasicText("${if (SavedTests.bytes < 1_000_000) "Under 1 MB" else LookPlan.megabytes(SavedTests.bytes)} of $TESTS_MB MB. When it's full, the oldest goes. Swipe a line to the left to delete it.", Modifier.padding(top = 8.dp), whatStyle)
            if (taps > 0) LookSwitch("Share your moments too", "$taps, from the visuals", with) { with = it }
        }
    }
}
