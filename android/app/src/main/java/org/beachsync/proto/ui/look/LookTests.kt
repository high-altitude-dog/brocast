package org.beachsync.proto.ui.look

import android.content.Context
import android.media.AudioManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import kotlin.math.abs
import kotlin.math.ceil

/*
 * The two tests in the new look (hand-off 103 §2): the earcup test for whatever is connected, the speaker test for 2 to 8 phones. One picture, one sentence, one button; then the figure
 * first. The tests themselves are EarcupTest.kt and SpeakerTest.kt, the verdicts SoundPlan.kt.
 */

private val HEADPHONES = listOf(Placing.CUP, Placing.BUD, Placing.WIRED)
private fun volumeOf(ctx: Context) = ctx.getSystemService(AudioManager::class.java).let { it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

/** The word a result gets, with its own mark, so it doesn't rest on colour alone. */
@Composable
private fun Verdict(w: Worth, pm: Double?) = Row(Modifier.padding(vertical = 8.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    if (w.good) Icon(Glyph.TICK, 18.dp, Ink.accent) else BasicText("▲", style = whatStyle.copy(color = Ink.warn))
    BasicText(w.word, style = nameStyle.copy(color = if (w.good) Ink.text else Ink.warn)); if (pm != null) BasicText("±" + fmtMicros(pm), style = monoStyle.copy(color = Ink.muted))
}

// -- Earcup test --

@Composable
internal fun LookEarcup(state: BenchState, actions: BenchActions, back: () -> Unit) {
    rememberTick(250L).value
    val run = state.earcup; val o = actions.output(); val outcome = run?.outcome
    when {
        run == null -> Place(state, actions, o, back)
        outcome == null -> Listen(run, o, actions)
        outcome is EarcupOutcome.Pass -> Heard(outcome, o, actions, back)
        outcome is EarcupOutcome.Fail -> {
            val (head, fix) = when (outcome.fault) {
                EarcupFault.TOO_QUIET -> "Couldn’t hear the clicks" to "${placingOf(o).better()}, and turn the sound up."
                EarcupFault.TOO_NOISY -> "Too noisy here" to "Find a quieter spot, then try again."
                EarcupFault.DISAGREE -> "Something moved" to "The clicks came between ${fmtMicros(outcome.lowMs)} and ${fmtMicros(outcome.highMs)}. Hold still and try again."
            }
            Missed(head, fix, placingOf(o), actions, back)
        }
        outcome is EarcupOutcome.Problem -> Missed("The test couldn’t run", outcome.text, null, actions, back)
    }
}

@Composable
private fun Place(state: BenchState, actions: BenchActions, o: AudioOutput, back: () -> Unit) {
    Named(NameTag.EARCUP_PLACE_V3)
    val ctx = LocalContext.current; val best = placingOf(o); var pick by remember(o.key) { mutableStateOf(best) }; var more by rememberSaveable { mutableStateOf(false) }
    val running = state.session != null; val ready = o.external && !running; val volume = volumeOf(ctx); val (loud, enough) = volumeSaid(volume)
    LookPage(null, back, foot = {
        if (!ready) LookText(if (running) "Stop the music first: the test needs the sound to itself." else "Nothing is connected. Connect your headphones or speaker first.", tint = Ink.warn)
        LookButton("Start", enabled = ready) { actions.startEarcup(o) }
        LookButton("One quick run instead", Btn.TEXT, enabled = ready) { actions.startEarcup(o, 1) }
    }) {
        Scene(pick, 236.dp, running, Modifier.align(Alignment.CenterHorizontally))
        BasicText(pick.headline(), Modifier.padding(top = 14.dp, bottom = 8.dp), large(L.head))
        LookText(pick.how)
        // Bluetooth can't say which kind of headphones these are.
        if (best in HEADPHONES) LookWords(listOf("Headphones", "Earbuds", "Wired"), HEADPHONES.indexOf(pick)) { pick = HEADPHONES[it] } else Gap(8.dp)
        LookRow("Testing", o.route.replace(" · ", ", "), word = soundName(o))
        LookRow("Three runs", "The phone clicks, then your ${if (o.kind == OutputKind.HEADPHONES) "headphones do" else "${o.kind.said} does"}", word = "about 50 s")
        LookRow("Volume", loud, figure = "$volume %", whatTint = if (enough) null else Ink.warn)
        if (o.kind == OutputKind.CAR) LookText("This phone’s own mic listens. The car’s isn’t used.", Modifier.padding(top = 6.dp), Ink.textSecondary)
        LookFold("Show me where the mic is", open = more, set = { more = it }) { PlacingPicture(pick, still = running); BasicText(pick.tips.joinToString(". ") + ".", Modifier.padding(vertical = 8.dp), whatStyle) }
        LookText("Needs the mic. Nothing is recorded or sent.", Modifier.padding(top = 8.dp), Ink.muted)
    }
}

@Composable
private fun Listen(run: EarcupRun, o: AudioOutput, actions: BenchActions) {
    Named(NameTag.EARCUP_LISTEN_V3)
    val phase = run.phase; val done = run.results.filterNotNull(); val missed = run.results.any { it == null }
    val left = (2 * EarcupRun.legSeconds() - (System.currentTimeMillis() - run.startedMs) / 1000.0).coerceAtLeast(0.0)
    LookPage(null, { actions.cancelEarcup() }, foot = { LookButton("Stop", Btn.LINE) { actions.cancelEarcup() } }) {
        Gap(90.dp)
        if (run.count > 1) LookText("Run ${done.size + 1} of ${run.count}")
        BasicText(when (phase) { EarcupRun.Phase.SPEAKER -> "Listening to this phone"; EarcupRun.Phase.HEADPHONES -> "Listening to your ${o.kind.said}"; else -> "Working it out" }, Modifier.padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, large(L.head))
        if (run.count > 1) Box(Modifier.fillMaxWidth().height(100.dp), Alignment.CenterStart) {
            if (done.isEmpty()) LookBar(0f, height = 1.dp) else MarkLine(done.map { Mark(it, 0.0, null, fmtMicros(it)) }, "So far: " + done.joinToString(", ") { later(it) })
        } else Gap(24.dp)
        LookText(if (phase == EarcupRun.Phase.ANALYSING) "One moment." else "Keep still. ${ceil(left).toInt()} ${if (ceil(left).toInt() == 1) "second" else "seconds"} left" + if (run.count > 1) " in this run." else ".")
        if (missed) LookText("One run didn’t hear the clicks, so it’s going again.", Modifier.padding(top = 8.dp), Ink.warn)
    }
}

private fun later(ms: Double) = "${fmtMicros(abs(ms))} ${if (ms >= 0) "later" else "earlier"}"

@Composable
private fun Heard(p: EarcupOutcome.Pass, o: AudioOutput, actions: BenchActions, back: () -> Unit) {
    Named(NameTag.EARCUP_HEARD_V3)
    val value = actions.earcupValue(p); var sum by rememberSaveable { mutableStateOf(false) }
    // How sure the test itself is. The phone's own speaker comes on top: where nobody has measured that, there's nothing to add this to, however good the test was.
    val pm = p.scatterMs + 1.0; val alone = value.plusMinusMs - pm > 15.0
    val place = placingOf(o); val w = earcupWorth(p.laterMs, p.spreadMs, pm, o.route.startsWith("Bluetooth"), place.better())
    val one = o.kind != OutputKind.HEADPHONES   // a speaker or a car is one thing, headphones are two
    val use = { actions.saveCalibration(o, value); CalNews.count++; actions.resetEarcup(); back() }
    LookPage(null, { actions.resetEarcup(); back() }, foot = {
        if (alone) { LookButton("Back to Calibration") { actions.resetEarcup(); back() }; LookButton("Try again", Btn.TEXT) { actions.resetEarcup() } }
        else if (w.advised) { LookButton("Use it", onClick = use); LookButton("Try again", Btn.TEXT) { actions.resetEarcup() } }
        else { LookButton("Try again") { actions.resetEarcup() }; if (w.usable) LookButton("Use it anyway", Btn.TEXT, onClick = use) else LookText("Nothing was saved.", tint = Ink.muted) }
    }) {
        LookText("Your ${o.kind.said} ${if (one) "plays" else "play"}"); Headline(p.laterMs)
        BasicText("${if (p.laterMs >= 0) "later" else "earlier"} than this phone’s ${if (one) "own " else ""}speaker", style = nameStyle)
        Verdict(w, pm)
        if (alone) LookText("It can’t be used yet: nobody has measured this phone’s own speaker, and this is counted from there. Do the speaker test with another phone first, with nothing connected.", Modifier.padding(bottom = 6.dp), Ink.warn)
        if (p.runs.size > 1) {
            val lo = p.runs.min(); val hi = p.runs.max()
            MarkLine(p.runs.map { Mark(it, 0.0, null, fmtMicros(abs(it)).removeSuffix(" µs")) }, "The runs: " + p.runs.joinToString(", ") { later(it) }, p.laterMs - pm..p.laterMs + pm, p.laterMs)
            LookText("The ${numberWord(p.runs.size).lowercase()} runs agree to within ${fmtMicros(hi - lo)}. The band is how sure Brocast is.", Modifier.padding(top = 4.dp))
        }
        if (w.todo != null) LookText(w.todo, Modifier.padding(top = 8.dp), if (w.advised) null else Ink.warn)
        LookGroup("What the mic heard")
        val several = severalPeaks(p.headphones.profile, p.headphones.peakMs)
        MatchPeak(p.headphones.profile, p.headphones.peakMs)
        BasicText(if (several) "Several peaks: it heard more than the click. Better to try again." else "One clear peak, as it should be. Several, or a flat line, would mean try again.", Modifier.padding(top = 4.dp, bottom = 8.dp), whatStyle.copy(color = if (several) Ink.warn else whatStyle.color))
        if (!alone) LookFold("What will be saved", "${fmtMicros(abs(value.lagMs))} ${sentSaid(value.lagMs).first}", sum, { sum = it }) {
            val table = LatencyTable.lookup(RouteKey(android.os.Build.MODEL, "speaker")).source == CalSource.TABLE
            LookRow("This phone’s own speaker", if (table) "From the shared table, for this model" else "Not in the shared table", figure = fmtMicros(value.lagMs - p.laterMs))
            LookRow("Your ${o.kind.said}, after it", "Measured just now by the mic", figure = fmtMicros(p.laterMs))
            LookRow("Together", sentSaid(value.lagMs).second, figure = fmtMicros(value.lagMs), whatLines = 4)
        }
        if (o.icon.bluetooth) LookText("Bluetooth agrees a new delay each time it connects. Test again if it ever sounds off.", Modifier.padding(top = 10.dp), Ink.textSecondary)
        if (!alone) LookText("It counts from the next time you press play.", Modifier.padding(top = 6.dp), Ink.muted)
    }
}

@Composable
private fun Missed(head: String, fix: String, p: Placing?, actions: BenchActions, back: () -> Unit) = LookPage(null, { actions.resetEarcup(); back() }, foot = {
    LookButton("Try again") { actions.resetEarcup() }; LookButton("Not now", Btn.TEXT) { actions.resetEarcup(); back() }
}) {
    Named(NameTag.EARCUP_MISSED_V3)
    if (p != null) Scene(p, 236.dp, false, Modifier.align(Alignment.CenterHorizontally)) else Gap(90.dp)
    BasicText(head, Modifier.padding(top = 14.dp, bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, large(L.head)); LookText(fix); LookText("Nothing was saved.", Modifier.padding(top = 8.dp), Ink.muted)
}

// -- Speaker test --

@Composable
internal fun LookSpeakers(state: BenchState, actions: BenchActions, start: Int, openParty: () -> Unit, back: () -> Unit) {
    Named(NameTag.SPEAKERS_STOPPED_V3)
    rememberTick(250L).value
    val t = state.speakers; val r = t?.result; val stopped = t?.problem
    when {
        t == null -> Choose(state, actions, start, back)
        t.stage == SpeakerTest.Stage.CLICKING || t.stage == SpeakerTest.Stage.WORKING -> Turns(t, actions)
        stopped != null -> LookPage(null, back, foot = { LookButton("Try again") { actions.endSpeakers(); actions.startSpeakers(t.lead, t.want) }; LookButton("Not now", Btn.TEXT, onClick = back) }) {
            Gap(90.dp); BasicText(stopped.first, Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, large(L.head)); LookText(stopped.second); LookText("Nothing was saved.", Modifier.padding(top = 8.dp), Ink.muted)
        }
        r != null -> Together(t, r, actions, openParty, back)
        else -> Gather(t, back)
    }
}

/** The whole test, with a second or so after each round to work it out. */
private fun seconds(phones: Int) = ceil((Speakers.RUNS - 1) * (Speakers.runMs(phones) + 1000) / 1000).toInt()

@Composable
private fun Choose(state: BenchState, actions: BenchActions, start: Int, back: () -> Unit) {
    Named(NameTag.SPEAKERS_CHOOSE_V3)
    var phones by rememberSaveable { mutableIntStateOf(start) }
    val stop = if (state.session != null) "Stop the music first: the test needs the speaker to itself." else if (actions.output().external) "Disconnect your headphones first: this is for the phone’s own speaker." else null
    LookPage("Speaker test", back, "Phones click in turn and all of them listen. Then they play as one.", foot = {
        if (stop != null) LookText(stop, tint = Ink.warn)
        LookButton("Start one here", enabled = stop == null) { actions.startSpeakers(true, phones) }
        LookButton("Join another phone’s test", Btn.TEXT, enabled = stop == null) { actions.startSpeakers(false) }
    }) {
        LookGroup("How many phones?")
        LookWords((2..Speakers.MAX_PHONES).map { "$it" }, phones - 2) { phones = it + 2 }
        PlacingPicture(Placing.PHONES, phones, state.session != null)
        LookText(Placing.PHONES.howFor(phones), Modifier.padding(top = 10.dp, bottom = 6.dp))
        LookRow("Two rounds", "High and low clicks, a third if the two don’t agree", word = "about ${seconds(phones)} s")
        LookRow("Same Wi-Fi", "Choose the number on one phone, and join on the others")
        LookText("The mic is on only during a test. Only timings and phone models pass between the phones, over your Wi-Fi.", Modifier.padding(top = 10.dp), Ink.muted)
    }
}

/** Why a phone can't take part, or how loud it is: the word at the end, whether that's fine, and the line under its name. */
private fun readySaid(r: SpeakerWire.Ready, volume: Int, timed: Boolean): Triple<String, Boolean, String> = when (r) {
    SpeakerWire.Ready.PLAYING -> Triple("playing", false, "Stop its music"); SpeakerWire.Ready.HEADPHONES -> Triple("headphones", false, "Disconnect them")
    SpeakerWire.Ready.SILENT -> Triple("silent", false, "Its volume is at zero"); SpeakerWire.Ready.BUSY -> Triple("busy", false, "Finishing the last test")
    SpeakerWire.Ready.YES -> if (!timed) Triple("a moment", true, "Comparing its clock with yours") else if (volume < 50) Triple("turn it up", false, "Volume $volume %") else Triple("ready", true, "Volume $volume %")
}

@Composable
private fun Gather(t: SpeakerTest, back: () -> Unit) {
    Named(NameTag.SPEAKERS_GATHER_V3)
    val here = t.found; val set = here.count { it.ready == SpeakerWire.Ready.YES && it.timed }.coerceAtMost(Speakers.MAX_PHONES - 1); val missing = t.want - 1 - set; val able = t.ready() == SpeakerWire.Ready.YES
    LookPage("Speaker test", back, foot = if (!t.lead) null else ({
        LookButton(if (missing > 0) "Waiting for ${numberWord(missing).lowercase()} more" else "Start", enabled = missing <= 0 && able) { t.go() }
        if (missing > 0 && set > 0) LookButton("Start with these ${numberWord(set + 1).lowercase()}", Btn.TEXT, enabled = able) { t.go() }
    })) {
        val names = if (t.lead) listOf("This phone") + here.map { it.name } else t.lobby.mapIndexed { i, x -> if (i == t.place) "This phone" else x }
        PlacingPicture(Placing.PHONES, maxOf(t.want, if (t.lead) here.size + 1 else 2), names = names)
        val who = t.leader
        if (t.lead) LookCount("${here.size + 1}", "here, on this Wi-Fi", 14.dp)
        else BasicText(if (who == null) "Looking for the phone that starts it" else "Joined. Start it on $who", Modifier.padding(top = 14.dp, bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, large(L.head, 30f))
        readySaid(t.ready(), t.volume(), true).let { (word, fine, line) -> LookRow("This phone", line, word = word, wordTint = if (fine) null else Ink.warn) }
        here.forEach { p -> readySaid(p.ready, p.volume, p.timed).let { (word, fine, line) -> LookRow(p.name, line, word = word, wordTint = if (fine) null else Ink.warn) } }
        if (t.lead && here.size < t.want - 1) LookRow(if (here.isEmpty()) "The other ${if (t.want == 2) "phone" else "phones"}" else "The rest", "On each: Calibration, Speaker test, Join another phone’s test", word = "waiting", wordTint = Ink.muted)
        if (!t.lead && who == null) LookText("On that phone: Calibration, Speaker test, Start one here. Both on the same Wi-Fi.", Modifier.padding(top = 8.dp), Ink.textSecondary)
        if (set > 0) LookText("They click for about ${seconds(set + 1)} seconds. Keep them still.", Modifier.padding(top = 8.dp), Ink.textSecondary)
    }
}

/** Each phone's clicks as dots that fill as they sound: the same picture as in the tuned page, since it shows at a glance whose turn it is. */
@Composable
private fun Turns(t: SpeakerTest, actions: BenchActions) {
    Named(NameTag.SPEAKERS_TURNS_V3)
    val n = t.names.size; val since = (System.nanoTime() - t.firstClick) / 1e6; val warming = since < Speakers.dueMs(0, Speakers.PRACTICE, n)
    val left = (Speakers.RUNS - 2 - t.runIndex).coerceAtLeast(0) * (Speakers.runMs(n) + 1000) + (Speakers.runMs(n) - Speakers.LEAD_MS - since).coerceAtLeast(0.0) + 1000
    LookPage(null, { actions.endSpeakers() }, foot = { LookButton("Stop", Btn.LINE) { actions.endSpeakers() } }) {
        Gap(60.dp)
        LookText(if (warming) "First a few to warm up" else if (t.runIndex < Speakers.RUNS - 1) "Round ${t.runIndex + 1} of ${Speakers.RUNS - 1}" else "One more round, as the two didn’t agree")
        BasicText(if (since < 0) "Get ready" else if (t.stage == SpeakerTest.Stage.WORKING) "Working it out" else "Taking turns", Modifier.padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, large(L.head))
        LookText(if (since < 0) "Keep the phones still." else "Keep still. About ${ceil(left / 1000).toInt()} seconds left."); Gap(20.dp)
        t.names.forEachIndexed { i, name ->
            val mine = i == t.slot; val done = (0 until Speakers.ROUNDS).count { Speakers.dueMs(i, it, n) <= since }
            LookRow(if (mine) "This phone" else name, min = 46.dp, talk = "${if (mine) "This phone" else name}, $done of ${Speakers.ROUNDS} clicks", end = {
                Canvas(Modifier.width(150.dp).height(16.dp)) {
                    val step = size.width / Speakers.ROUNDS
                    for (k in 0 until Speakers.ROUNDS) {
                        val at = Offset(step * (k + 0.5f), center.y); val now = k == done - 1 && since - Speakers.dueMs(i, k, n) < 250.0; val r = minOf(4.5.dp.toPx(), step * 0.36f)
                        if (k < done) drawCircle(if (mine) Ink.accent else Ink.text, if (now) r * 1.5f else r, at) else drawCircle(Ink.grid, r, at, style = Stroke(1.5.dp.toPx()))
                    }
                }
            })
        }
    }
}

/** The result: how far apart they play, all on one line of time, then each phone. A phone saves its own value, on its own screen. */
@Composable
private fun Together(t: SpeakerTest, r: GroupResult, actions: BenchActions, openParty: () -> Unit, back: () -> Unit) {
    Named(NameTag.SPEAKERS_RESULT_V3)
    val me = r.rows[t.slot]; val o = actions.output(); var saved by remember(r) { mutableStateOf(false) }; val anchor = t.slot == r.anchor
    val heard = r.rows.withIndex().filter { it.value.ok }; val mine = speakerWorth(me.ok, me.measuredMs); val first = heard.minOfOrNull { it.value.laterMs } ?: 0.0
    val can = me.ok && !anchor && mine.usable && o.kind == OutputKind.PHONE_SPEAKER && !o.external
    LookPage(null, back, foot = {
        if (can && !saved) LookButton("Use it on this phone") { actions.saveCalibration(o, Calibration(me.lagMs, me.plusMinusMs, CalSource.HANDSHAKE, System.currentTimeMillis())); CalNews.count++; saved = true }
        if (t.lead) LookButton("Do another round", if (can && !saved) Btn.TEXT else Btn.LINE) { t.go() } else LookText("For another round, tap it on ${t.leader ?: "the phone that started it"}.", tint = Ink.muted)
    }) {
        if (heard.size < 2) BasicText("Not enough phones were heard", Modifier.padding(bottom = 8.dp), large(L.head))
        else {
            LookText("The furthest apart"); Headline(furthest(heard.map { it.value.laterMs }))
            BasicText(if (saved) "until now. This phone is set." else if (anchor) "The others were measured against this phone." else if (can) "Use it, and this phone plays with the ${r.rows[r.anchor].name}." else "between the first speaker and the last", Modifier.padding(bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }, nameStyle)
            MarkLine(heard.map { (i, x) -> Mark(x.laterMs - first, x.measuredMs, if (i == t.slot) "This phone" else x.name, fmtMicros(x.laterMs - first).removeSuffix(" µs"), i == t.slot, i == r.anchor) }, "How far apart the speakers play: " + heard.joinToString(", ") { (i, x) -> "${if (i == t.slot) "this phone" else x.name}, ${fmtMicros(x.laterMs - first)}" })
            BasicText("Microseconds after the first one. Sound travels a third of a metre in 1,000 µs.", Modifier.padding(bottom = 10.dp), whatStyle)
        }
        r.rows.forEachIndexed { i, x ->
            val w = speakerWorth(x.ok, x.measuredMs)
            LookRow(if (i == t.slot) "This phone" else x.name, if (!x.ok) w.todo else if (i == r.anchor) "The one measured against" else listOfNotNull("±${fmtMicros(x.measuredMs)}, ${w.word}", w.todo).joinToString(". "), figure = if (x.ok) fmtMicros(x.laterMs - first) else null, word = if (x.ok) null else "not heard", wordTint = Ink.warn, whatTint = if (w.usable || i == r.anchor) null else Ink.warn)
        }
        if (!r.anchorKnown) LookText("None of these phones has a known delay, so they’re in step with each other, not yet with everyone. Test again with one that’s been measured, or a Pixel 10 Pro.", Modifier.padding(top = 10.dp), Ink.warn)
        if (can || heard.size > 2) LookText("Each phone keeps its own value: tap Use it on each. It counts from the next play.", Modifier.padding(top = 10.dp), Ink.textSecondary)
        if (heard.size > 1) LookRow("They’re a party now", "See who’s here and how close they are", onClick = openParty)
    }
}
