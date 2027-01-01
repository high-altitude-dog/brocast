package org.beachsync.proto.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.NameTag
import org.beachsync.proto.AppFile
import org.beachsync.proto.CheckRow
import org.beachsync.proto.Light
import org.beachsync.proto.SavedTests
import org.beachsync.proto.TEST_QUESTIONS
import org.beachsync.proto.TEST_TAGS
import org.beachsync.proto.TESTS_MB
import org.beachsync.proto.TestFix
import org.beachsync.proto.TestKind
import org.beachsync.proto.TestRecord
import org.beachsync.proto.TestRun
import org.beachsync.proto.TestStep
import org.beachsync.proto.TestVerdict
import org.beachsync.proto.checksFor
import org.beachsync.proto.conditions
import org.beachsync.proto.minSec
import kotlin.math.roundToInt

/*
 * Run a test (hand-off 79, BL-089): choose one, check the phone, watch it, say where you were, read the result, and the tests that are saved.
 * It shows what TestRun publishes and never calls into a run.
 */

/** Which page of it is open. Kept outside the screen, so the event log comes back to the same result. */
object TestPages {
    enum class At { CHOOSE, CHECK, RESULT, SAVED }
    var at by mutableStateOf(At.CHOOSE)
        internal set
    internal var kind by mutableStateOf(TestKind.CLOCK_TRUST)
    internal var shown by mutableStateOf<TestRecord?>(null)
    internal var fromSaved by mutableStateOf(false)
    fun open() { at = At.CHOOSE }
    fun openSaved() { at = At.SAVED }
    /** One page back; [out] from the first. */
    internal fun leave(out: () -> Unit) { when (at) { At.CHOOSE -> out(); At.RESULT -> at = if (fromSaved) At.SAVED else At.CHOOSE; else -> at = At.CHOOSE } }
    /** A test ended: its result is next, after the questions. */
    fun ended(r: TestRecord) { shown = r; fromSaved = false; at = At.RESULT }
}

@Composable
fun RunATestScreen(state: BenchState, actions: BenchActions, openLog: () -> Unit, back: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { SavedTests.refresh(ctx.applicationContext) }
    val nav = TestPages
    val leave = { nav.leave(back) }
    when (TestRun.phase) {
        TestRun.Phase.COUNTDOWN, TestRun.Phase.RUNNING -> Running(TestRun.phase == TestRun.Phase.COUNTDOWN)
        TestRun.Phase.ASK -> {
            BackHandler { TestRun.asked() }
            TestRun.last?.let { r -> Screen { ScreenHeader(r.title, { TestRun.asked() }); Questions(r, { TestRun.asked() }) { nav.shown = it; TestRun.asked() } } }
        }
        TestRun.Phase.IDLE -> {
            BackHandler { leave() }
            when (nav.at) {
                TestPages.At.CHOOSE -> Choose(back)
                TestPages.At.CHECK -> Check(state, actions) { leave() }
                TestPages.At.RESULT -> nav.shown?.let { Result(state, it, openLog) { leave() } }
                TestPages.At.SAVED -> Saved { leave() }
            }
        }
    }
}

// ---- Choose (§1) ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choose(back: () -> Unit) {
    Named(NameTag.TEST_CHOOSE)
    val saved = SavedTests.list
    Screen {
        ScreenHeader("Run a test", back) {
            Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { TestPages.at = TestPages.At.SAVED }.padding(horizontal = 6.dp), Alignment.Center) {
                BasicText("Saved (${saved?.size ?: 0})", style = Tokens.Text.body.style(Ink.textSecondary))
            }
        }
        BasicText("A short test you start when you like. It records what the phone did, asks a few questions about where you were, and saves both so the results can be read later. " +
            "Nothing leaves the phone unless you share it.", style = Tokens.Text.body.style(Ink.textSecondary))
        for (k in TestKind.entries) {
            val shape = RoundedCornerShape(Tokens.Radius.card.dp)
            val chosen = k == TestPages.kind && k.built
            val open = if (k.built) Modifier.clickable(role = Role.Button, onClickLabel = "Check the phone for it") { TestPages.kind = k; TestPages.at = TestPages.At.CHECK } else Modifier.semantics { disabled() }
            Column(
                Modifier.fillMaxWidth().alpha(if (k.built) 1f else 0.4f).background(if (chosen) Ink.cardTint else Ink.surface, shape).border(if (chosen) Tokens.Stroke.emphasis.dp else Tokens.Stroke.card.dp, if (chosen) Ink.accent else Ink.border, shape)
                    .then(open).padding(14.dp), Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    BasicText(k.title, style = Tokens.Text.bodyStrong.style().copy(fontSize = 16.sp))
                    BasicText(if (k.built) "up to ${k.maxS / 60} min" else "coming", style = Tokens.Text.valueSmall.style(if (chosen) Ink.accent else Ink.muted))
                }
                BasicText(k.about, style = Tokens.Text.body.style(Ink.textSecondary))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (n in k.needs) BasicText(n, Modifier.border(1.dp, Ink.border, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp), Tokens.Text.small.style(Ink.textSecondary))
                }
                saved?.firstOrNull { it.kind == k.id }?.let { r -> BasicText("Last run ${testAgo(r.startMs)} · ${r.verdict} " + (r.rating?.let { "· $it/5" } ?: ""), style = Tokens.Text.small.style(Ink.textSecondary)) }
            }
        }
    }
}

/** "today 23:46", "yesterday 23:46", "Sat 5 Dec 23:46". */
internal fun testAgo(ms: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val at = java.time.Instant.ofEpochMilli(ms).atZone(zone)
    val clock = "%02d:%02d".format(java.util.Locale.ROOT, at.hour, at.minute)
    return when (java.time.temporal.ChronoUnit.DAYS.between(at.toLocalDate(), java.time.LocalDate.now(zone))) { 0L -> "today $clock"; 1L -> "yesterday $clock"; else -> SavedTests.whenWords(ms) }
}

// ---- Before you start (§2) ----

@Composable
private fun Check(state: BenchState, actions: BenchActions, back: () -> Unit) {
    Named(NameTag.TEST_BEFORE)
    val ctx = LocalContext.current
    val k = TestPages.kind
    rememberTick(1000L).value   // looks again every second, so coming back from Android's settings is enough
    val rows = checksFor(k, TestRun.facts(ctx, state.satellites, state.session != null || state.earcup != null, state.library?.haveSets ?: 0, TestFeatures.on))
        .filterNot { org.beachsync.proto.BuildConfig.PLAY && it.fix == TestFix.BACKGROUND }   // that edition can't have it
    val red = rows.count { it.light == Light.STOP }
    val start = { TestRun.start(ctx, k, rows) { dir -> actions.startTest(k, dir) } }
    Screen {
        ScreenHeader(k.title, back)
        Card(NameTag.IN_RUN_A_TEST_CHECKS) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                BasicText("BEFORE YOU START", style = Tokens.Text.cardLabel.style(Ink.textSecondary))
                BasicText(if (red > 0) "$red to fix" else "Ready", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Tokens.Text.valueSmall.style(if (red > 0) Ink.danger else Ink.accent))
            }
            for (r in rows) {
                val tint = when (r.light) { Light.OK -> Ink.accent; Light.NOTE -> Ink.warn; Light.STOP -> Ink.danger }
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Canvas(Modifier.size(10.dp)) { drawCircle(tint) }
                    Column(Modifier.weight(1f)) {
                        BasicText(r.label, style = Tokens.Text.bodyStrong.style())
                        BasicText(r.detail, style = Tokens.Text.small.style(if (r.light == Light.STOP) Ink.danger else Ink.textSecondary))
                    }
                    val f = r.fix
                    if (f != null) FixPill(f.word, r.light == Light.STOP) { mend(ctx, f, actions) }
                    else BasicText(if (r.light == Light.OK) "OK" else "NOTE", style = Tokens.Text.valueSmall.style(Ink.muted))
                }
            }
        }
        if (red == 0) {
            PillButton(if (k.sound) "Go · music in ${TestRun.COUNT_S} s" else "Start test · up to ${k.maxS / 60} min", true) { start() }
            Under(if (k.sound) "Keep the app open. The music stops when the test ends." else "Keep the app open. You can lock the screen.")
        } else {
            Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).background(Ink.track, RoundedCornerShape(Tokens.Radius.pill.dp)).semantics { disabled() }, Alignment.Center) { BasicText("Start test", style = Tokens.Text.bodyStrong.style(Ink.faint)) }
            if (rows.any { it.hard }) Under("Stop the music first")
            else Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
                BasicText("Fix the red rows first · ", style = Tokens.Text.small.style(Ink.textSecondary))
                Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { start() }, Alignment.Center) { BasicText("Start anyway", style = Tokens.Text.small.style(Ink.text).copy(textDecoration = TextDecoration.Underline)) }
                BasicText(" (marked “may be void”)", style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
    }
}

@Composable
private fun Under(text: String) = BasicText(text, Modifier.fillMaxWidth(), Tokens.Text.small.style(Ink.textSecondary).copy(textAlign = TextAlign.Center))

@Composable
private fun FixPill(text: String, main: Boolean, tap: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    Box(Modifier.heightIn(min = 44.dp).then(if (main) Modifier.background(Ink.accent, shape) else Modifier.border(1.dp, Ink.border, shape)).clickable(role = Role.Button, onClick = tap).padding(horizontal = 16.dp), Alignment.Center) {
        BasicText(text, style = Tokens.Text.bodyStrong.style(if (main) Ink.onAccent else Ink.text))
    }
}

internal fun mend(ctx: Context, f: TestFix, actions: BenchActions) {
    fun open(action: String) { runCatching { ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { openAppSettings(ctx) } }
    when (f) {
        TestFix.LOCATION_ON -> open(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        TestFix.ALLOW_LOCATION -> actions.allowSatellites()
        TestFix.SATELLITES -> actions.setSatellites(true)
        TestFix.BACKGROUND -> actions.askBackgroundLocation { }
        TestFix.BATTERY -> open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        TestFix.VOLUME -> ctx.getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
        TestFix.STOP_MUSIC -> if (org.beachsync.proto.MainActivity.session != null) actions.startOrStop() else actions.cancelEarcup()
    }
}

// ---- Running (§3) ----

@Composable
private fun Running(counting: Boolean) {
    Named(NameTag.TEST_RUNNING)
    val v = TestRun.view ?: return
    var sure by remember { mutableStateOf(false) }
    LaunchedEffect(sure) { if (sure) { delay(3000); sure = false } }
    BackHandler { if (sure || counting) TestRun.stop() else sure = true }
    Screen {
        ScreenHeader(v.kind.title, { if (sure || counting) TestRun.stop() else sure = true })
        Card(NameTag.IN_RUN_A_TEST_TIME_LEFT) {
            if (counting) {
                val left = kotlin.math.ceil(TestRun.COUNT_S - v.s).toInt().coerceIn(0, TestRun.COUNT_S)
                BasicText("${v.kind.title.uppercase()} · NEEDS SOUND", style = Tokens.Text.cardLabel.style(Ink.textSecondary))
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                    Ring((1 - v.s / TestRun.COUNT_S).toFloat(), "$left", "seconds")
                    BasicText("Music starts at 0. Volume is at ${v.volumePct} %. Tap Stop to cancel; sound also stops the moment the test ends.", Modifier.weight(1f), Tokens.Text.body.style(Ink.textSecondary))
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
                    Ring((v.s / v.kind.maxS).toFloat(), minSec(v.s), "of ${minSec(v.kind.maxS.toDouble())}")
                    Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                        BasicText("${v.kind.title.uppercase()} · RUNNING", style = Tokens.Text.cardLabel.style(Ink.textSecondary))
                        BasicText(v.headline, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Tokens.Text.screenTitle.style().copy(fontSize = 17.sp))
                        BasicText(v.detail, style = Tokens.Text.small.style(Ink.textSecondary))
                    }
                }
                v.early?.let { BasicText(it, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, Tokens.Text.body.style(Ink.warn)) }
                for (s in v.steps) StepRow(s)
            }
            PillButton("Stop", false) { TestRun.stop() }
        }
        if (sure) Under("Go back again to stop the test")
    }
}

@Composable
private fun Ring(part: Float, big: String, small: String) {
    Box(Modifier.size(132.dp).semantics(mergeDescendants = true) { }, Alignment.Center) {
        Canvas(Modifier.size(124.dp)) {
            val line = Stroke(6.dp.toPx(), cap = StrokeCap.Round)
            drawArc(Ink.track, 0f, 360f, false, Offset.Zero, Size(size.width, size.height), style = line)
            if (part > 0f) drawArc(Ink.accent, -90f, 360f * part.coerceIn(0f, 1f), false, Offset.Zero, Size(size.width, size.height), style = line)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BasicText(big, style = Tokens.Text.clock.style().copy(fontSize = 26.sp))
            BasicText(small, style = Tokens.Text.valueSmall.style(Ink.muted))
        }
    }
}

@Composable
private fun StepRow(s: TestStep) {
    val todo = s.state == TestStep.State.TO_DO
    Row(Modifier.fillMaxWidth().heightIn(min = 28.dp).semantics(mergeDescendants = true) { stateDescription = when (s.state) { TestStep.State.DONE -> "done"; TestStep.State.NOW -> "now"; else -> "to do" } }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Canvas(Modifier.size(12.dp)) {
            when (s.state) {
                TestStep.State.DONE -> { val w = size.width; drawLine(Ink.accent, Offset(w * 0.1f, w * 0.55f), Offset(w * 0.4f, w * 0.85f), 2.dp.toPx(), StrokeCap.Round); drawLine(Ink.accent, Offset(w * 0.4f, w * 0.85f), Offset(w * 0.95f, w * 0.2f), 2.dp.toPx(), StrokeCap.Round) }
                TestStep.State.NOW -> drawCircle(Ink.accent)
                TestStep.State.TO_DO -> drawCircle(Ink.muted, size.width / 2 - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            }
        }
        BasicText(s.label, Modifier.weight(1f), Tokens.Text.body.style(if (todo) Ink.muted else Ink.text))
        BasicText(s.value, style = Tokens.Text.valueSmall.style(if (todo) Ink.muted else Ink.text))
    }
}

// ---- Where were you? (§4) ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Questions(r: TestRecord, skip: () -> Unit, saved: (TestRecord) -> Unit) = key(r.id) {
    Named(NameTag.TEST_ASK)
    val ctx = LocalContext.current
    // What the phone knows is about now, so it's filled in only for the test that has just ended.
    var answers by remember { mutableStateOf(if (TestRun.phase == TestRun.Phase.ASK) TestRun.guesses(ctx) else emptyMap()) }
    var rating by remember { mutableStateOf<Int?>(null) }
    var tags by remember { mutableStateOf(emptyList<String>()) }
    var note by remember { mutableStateOf("") }
    Card(NameTag.IN_RUN_A_TEST_WHERE_YOU_WERE) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            BasicText("WHERE WERE YOU?", style = Tokens.Text.cardLabel.style(Ink.textSecondary))
            Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = skip), Alignment.Center) { BasicText("Skip all", style = Tokens.Text.body.style()) }
        }
        BasicText("Each one is optional. One tap each; they're saved with the test.", style = Tokens.Text.small.style(Ink.textSecondary))
        for (q in TEST_QUESTIONS) {
            BasicText(q.title, Modifier.padding(top = 8.dp), Tokens.Text.bodyStrong.style())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (o in q.options) { val on = answers[q.id] == o; Choice(o, on) { answers = if (on) answers - q.id else answers + (q.id to o) } }
            }
        }
        BasicText("How did that feel?", Modifier.padding(top = 8.dp), Tokens.Text.bodyStrong.style())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in 1..5) {
                val on = rating == n
                val shape = RoundedCornerShape(Tokens.Radius.control.dp)
                Box(Modifier.size(44.dp).background(if (on) Ink.accent else Color.Transparent, shape).border(1.dp, if (on) Ink.accent else Ink.border, shape).selectable(on, role = Role.RadioButton) { rating = if (on) null else n }.semantics { contentDescription = "$n of 5" }, Alignment.Center) {
                    BasicText("$n", style = Tokens.Text.value.style(if (on) Ink.onAccent else Ink.text))
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in TEST_TAGS) Tag(t, t in tags) { tags = if (t in tags) tags - t else TEST_TAGS.filter { it in tags || it == t } }
        }
        BasicText("Anything unusual?", Modifier.padding(top = 8.dp), Tokens.Text.bodyStrong.style())
        BasicTextField(
            note, { note = it.take(200) }, Modifier.fillMaxWidth().heightIn(min = 48.dp).border(1.dp, Ink.border, RoundedCornerShape(Tokens.Radius.control.dp)).padding(horizontal = 14.dp, vertical = 14.dp).semantics { contentDescription = "Anything unusual?" },
            singleLine = true, textStyle = Tokens.Text.body.style(), cursorBrush = SolidColor(Ink.accent),
        )
        PillButton("Save test", true) { val x = r.copy(answers = answers, rating = rating, tags = tags, note = note.trim()); SavedTests.answer(ctx.applicationContext, x); saved(x) }
    }
}

@Composable
private fun Choice(text: String, on: Boolean, tap: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    Box(Modifier.heightIn(min = 44.dp).background(if (on) Ink.accent else Color.Transparent, shape).border(1.dp, if (on) Ink.accent else Ink.border, shape).selectable(on, role = Role.RadioButton, onClick = tap).padding(horizontal = 14.dp), Alignment.Center) {
        BasicText(text, style = Tokens.Text.body.style(if (on) Ink.onAccent else Ink.text))
    }
}

@Composable
private fun Tag(text: String, on: Boolean, tap: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    Box(Modifier.heightIn(min = 44.dp).border(1.dp, if (on) Ink.accent else Ink.border, shape).toggleable(on, role = Role.Checkbox) { tap() }.padding(horizontal = 14.dp), Alignment.Center) {
        BasicText(text, style = Tokens.Text.body.style(if (on) Ink.accent else Ink.textSecondary))
    }
}

// ---- The result (§5) ----

// Never green or the station's colour: a station can be red, and a red PASS reads as a fault (hand-off 97).
private fun TestVerdict?.tint() = Color(when (this) { TestVerdict.PASS -> Tokens.Colors.resultPass; TestVerdict.FAIL -> Tokens.Colors.resultFail; else -> Tokens.Colors.resultWarn })
private fun TestVerdict?.marked() = if (this == null) "" else when (this) { TestVerdict.PASS -> Tokens.Marks.resultPass; TestVerdict.FAIL -> Tokens.Marks.resultFail; else -> Tokens.Marks.resultWarn } + " " + name

@Composable
private fun Result(state: BenchState, r: TestRecord, openLog: () -> Unit, back: () -> Unit) {
    Named(NameTag.TEST_RESULT)
    val ctx = LocalContext.current
    val moments = rememberMoments()
    var withMoments by remember { mutableStateOf(false) }
    var later by remember(r.id) { mutableStateOf(false) }
    Screen {
        ScreenHeader(r.title, back)
        Card(NameTag.IN_RUN_A_TEST_VERDICT) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                BasicText("${r.title} · ${SavedTests.whenWords(r.startMs)}".uppercase(), style = Tokens.Text.cardLabel.style(Ink.textSecondary))
                r.rating?.let { BasicText("$it/5", style = Tokens.Text.valueSmall.style(Ink.accent)) }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                BasicText(r.verdict.marked(), Modifier.background(r.verdict.tint(), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp), Tokens.Text.valueSmall.style(Ink.onAccent))
                BasicText(r.line, Modifier.weight(1f), Tokens.Text.body.style())
            }
            r.reason?.let { BasicText("${r.verdict}: $it.", style = Tokens.Text.small.style(Ink.warn)) }
            for (pair in r.figures.chunked(2)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                for ((value, label) in pair) Column(Modifier.weight(1f).background(Ink.track, RoundedCornerShape(Tokens.Radius.control.dp)).padding(12.dp).semantics(mergeDescendants = true) { }) {
                    BasicText(value, style = Tokens.Text.value.style().copy(fontSize = 17.sp))
                    BasicText(label, style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
            conditions(r.answers, r.tags).takeIf { it.isNotEmpty() }?.let { BasicText(it, style = Tokens.Text.small.style(Ink.textSecondary)) }
            if (r.note.isNotEmpty()) BasicText(r.note, style = Tokens.Text.small.style(Ink.textSecondary))
            if (moments > 0) MomentsTick(moments, withMoments) { withMoments = it }
            val log = TestRun.last?.id == r.id && state.eventLog != null && state.eventLog === TestRun.events
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { PillButton("Share", false) { sendTests(ctx, listOf(r), withMoments) } }
                if (log) Box(Modifier.weight(1f)) { PillButton("Event log", false, openLog) }
            }
            BasicText("Saved in this phone's Brocast folder: sessions/${r.id}/ (CSVs, session.json, summary.txt).", style = Tokens.Text.small.style(Ink.muted).copy(fontSize = 10.5.sp))
        }
        if (!r.answered && !later) Questions(r, { later = true }) { TestPages.shown = it }
    }
}

/** How many goosebumps taps there are to offer. They go along only if their line is ticked (hand-off 94 §5). */
@Composable
private fun rememberMoments(): Int {
    val ctx = LocalContext.current
    var n by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { Goosebumps.taps(ctx.applicationContext) { n = it.size } }
    return n
}

@Composable
private fun MomentsTick(n: Int, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(on, role = Role.Checkbox, onValueChange = set), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Box(Modifier.size(20.dp).background(if (on) Ink.accent else Color.Transparent, RoundedCornerShape(5.dp)).border(1.5.dp, if (on) Ink.accent else Ink.muted, RoundedCornerShape(5.dp)))
        BasicText("Share Your moments too ($n)", style = Tokens.Text.body.style(Ink.textSecondary))
    }
}

internal fun sendTests(ctx: Context, tests: List<TestRecord>, moments: Boolean) {
    SavedTests.zip(ctx.applicationContext, tests, moments) { ok -> if (!ok || !AppFile.sendTests(ctx)) Toast.makeText(ctx, "The zip couldn't be made", Toast.LENGTH_SHORT).show() }
}

// ---- Saved tests (§6) ----

@Composable
private fun Saved(back: () -> Unit) {
    Named(NameTag.TEST_SAVED)
    val ctx = LocalContext.current
    var gone by remember { mutableStateOf<TestRecord?>(null) }
    val drop = { gone?.let { SavedTests.remove(ctx.applicationContext, it) }; gone = null }
    val dropNow by rememberUpdatedState(drop)
    LaunchedEffect(gone) { if (gone != null) { delay(5000); dropNow() } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { dropNow() } }
    val moments = rememberMoments()
    var withMoments by remember { mutableStateOf(false) }
    val list = SavedTests.list?.filter { it.id != gone?.id }
    Box {
        Screen {
            ScreenHeader("Saved tests", back)
            Card(NameTag.IN_SAVED_TESTS_LIST) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    BasicText("SAVED TESTS · ${list?.size ?: 0}", style = Tokens.Text.cardLabel.style(Ink.textSecondary))
                    if (!list.isNullOrEmpty()) Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { drop(); sendTests(ctx, list, withMoments) }, Alignment.Center) { BasicText("Share all", style = Tokens.Text.body.style()) }
                }
                if (list != null && list.isEmpty()) BasicText("Nothing yet.", style = Tokens.Text.body.style(Ink.textSecondary))
                for (r in list.orEmpty()) key(r.id) { SavedRow(r, { drop(); TestPages.shown = r; TestPages.fromSaved = true; TestPages.at = TestPages.At.RESULT }) { drop(); gone = r } }
                if (moments > 0 && !list.isNullOrEmpty()) MomentsTick(moments, withMoments) { withMoments = it }
                BasicText("${"%.1f".format(java.util.Locale.ROOT, SavedTests.bytes / 1e6)} MB of $TESTS_MB MB. When full, the oldest test is removed. Swipe a row left to delete it. Nothing is uploaded.", style = Tokens.Text.small.style(Ink.muted))
            }
        }
        gone?.let { r -> Toast("${r.title}, ${SavedTests.whenWords(r.startMs)}, deleted", "Undo", { gone = null }, Modifier.align(Alignment.BottomCenter)) }
    }
}

@Composable
private fun SavedRow(r: TestRecord, open: () -> Unit, delete: () -> Unit) {
    var x by remember { mutableFloatStateOf(0f) }
    val away by rememberUpdatedState(delete)
    Column(
        Modifier.fillMaxWidth().offset { IntOffset(x.roundToInt(), 0) }
            .pointerInput(r.id) { detectHorizontalDragGestures(onDragEnd = { if (x < -size.width * 0.35f) away() else x = 0f }, onDragCancel = { x = 0f }) { change, dx -> change.consume(); x = (x + dx).coerceAtMost(0f) } }
            .clickable(role = Role.Button, onClick = open).semantics(mergeDescendants = true) { customActions = listOf(CustomAccessibilityAction("Delete") { away(); true }) }.padding(vertical = 8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(r.title, style = Tokens.Text.bodyStrong.style())
                BasicText(SavedTests.whenWords(r.startMs), style = Tokens.Text.valueSmall.style(Ink.textSecondary))
            }
            BasicText(r.verdict.marked(), Modifier.border(1.dp, r.verdict.tint(), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp), Tokens.Text.valueSmall.style(r.verdict.tint()))
            BasicText(r.rating?.let { "$it/5" } ?: "–", Modifier.widthIn(min = 26.dp), Tokens.Text.valueSmall.style(Ink.textSecondary))
        }
        r.reason?.let { BasicText("${r.verdict}: $it.", style = Tokens.Text.small.style(Ink.warn)) }
    }
}
