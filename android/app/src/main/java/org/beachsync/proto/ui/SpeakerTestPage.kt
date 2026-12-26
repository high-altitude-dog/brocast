package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.beachsync.proto.CalSource
import org.beachsync.proto.Calibration
import org.beachsync.proto.GroupResult
import org.beachsync.proto.OutputKind
import org.beachsync.proto.SpeakerTest
import org.beachsync.proto.SpeakerWire
import org.beachsync.proto.Speakers
import org.beachsync.proto.fmtMillis
import kotlin.math.abs
import kotlin.math.ceil

/**
 * The speaker test for 2 to 8 phones (hand-off 9's two-phone test, made for any number; user, 26 Dec 2026). The phones find each other on the
 * Wi-Fi, so there is no code to type, and every phone gets its own answer to save. No signs: later or earlier, always in words.
 */
@Composable
fun SpeakerTestPage(state: BenchState, actions: BenchActions, back: () -> Unit) {
    rememberTick(250L).value
    val t = state.speakers
    CalPage {
        ScreenHeader("Speaker test", back)
        val r = t?.result
        val stopped = t?.problem
        when {
            t == null -> Choose(state, actions)
            t.stage == SpeakerTest.Stage.CLICKING || t.stage == SpeakerTest.Stage.WORKING -> Turns(t, actions)
            stopped != null -> Card {
                BasicText("▲ ${stopped.first}", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Tokens.Text.bodyStrong.style(Ink.warn))
                BasicText(stopped.second, style = Tokens.Text.body.style())
                BasicText("Nothing was saved.", style = Tokens.Text.small.style())
                CalPill("Try again", true) { actions.endSpeakers(); actions.startSpeakers(t.lead) }
            }
            r != null -> Result(t, r, actions)
            t.lead -> Gather(t)
            else -> Card {
                BasicText("2 · JOINED", style = Tokens.Text.cardLabel.style())
                val who = t.leader
                BasicText(if (who == null) "Looking for the phone that starts the test…" else "Joined $who. Start the test on that phone.", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Tokens.Text.bodyStrong.style())
                OwnState(t)
                if (who == null) BasicText("On the other phone: Calibration, Speaker test, Start here. Both on the same Wi-Fi.", style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
        BasicText("The mic is on only during a test. No sound leaves the phone: only timings and phone models pass between the phones, over your Wi-Fi.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

@Composable
private fun Choose(state: BenchState, actions: BenchActions) {
    val stop = when {
        state.session != null -> "Stop playback first: the test needs the speaker to itself."
        actions.output().external -> "Disconnect your headphones first: this test is for the phone's own speaker."
        else -> null
    }
    Card {
        BasicText("1 · CHOOSE", style = Tokens.Text.cardLabel.style())
        BasicText("Put 2 to 8 phones together, about a hand apart, all on the same Wi-Fi. Turn their volume up.", style = Tokens.Text.body.style())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Role("Start here", "On one phone", stop == null, Modifier.weight(1f)) { actions.startSpeakers(true) }
            Role("Join", "On all the others", stop == null, Modifier.weight(1f)) { actions.startSpeakers(false) }
        }
        if (stop != null) BasicText(stop, style = Tokens.Text.small.style(Ink.warn))
        BasicText("The phones click in turn and all of them listen, three times over: about ${seconds(2)} s for two phones, ${seconds(3)} s for three.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

/** The whole test, with a second or so after each run to work it out. */
private fun seconds(phones: Int) = ceil(Speakers.RUNS * (Speakers.runMs(phones) + 1500) / 1000).toInt()

@Composable
private fun Role(title: String, detail: String, enabled: Boolean, modifier: Modifier, go: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.tile.dp)
    Column(modifier.heightIn(min = 72.dp).border(Tokens.Stroke.emphasis.dp, if (enabled) Ink.accent else Ink.grid, shape).clickable(enabled, role = Role.Button, onClick = go).padding(14.dp)) {
        BasicText(title, style = Tokens.Text.bodyStrong.style(if (enabled) Ink.text else Ink.muted))
        BasicText(detail, style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

private fun why(r: SpeakerWire.Ready) = when (r) {
    SpeakerWire.Ready.YES -> null
    SpeakerWire.Ready.PLAYING -> "stop its music"
    SpeakerWire.Ready.HEADPHONES -> "disconnect its headphones"
    SpeakerWire.Ready.SILENT -> "its volume is at zero"
    SpeakerWire.Ready.BUSY -> "finishing the last test"
}

@Composable
private fun PhoneLine(name: String, detail: String, good: Boolean) {
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(name, Modifier.weight(1f), Tokens.Text.body.style(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText(detail, style = Tokens.Text.small.style(if (good) Ink.textSecondary else Ink.warn))
    }
}

private fun loudness(v: Int) = if (v < 50) "volume $v%, turn it up" else "ready, volume $v%"

@Composable
private fun OwnState(t: SpeakerTest) {
    val w = why(t.ready()); val v = t.volume()
    PhoneLine("This phone", w ?: loudness(v), w == null && v >= 50)
}

@Composable
private fun Gather(t: SpeakerTest) {
    val here = t.found
    val set = here.count { it.ready == SpeakerWire.Ready.YES && it.timed }.coerceAtMost(Speakers.MAX_PHONES - 1)
    Card {
        BasicText("2 · PHONES HERE", style = Tokens.Text.cardLabel.style())
        OwnState(t)
        here.forEach { p ->
            val w = why(p.ready)
            PhoneLine(p.name, w ?: if (!p.timed) "comparing clocks…" else loudness(p.volume), w == null && (!p.timed || p.volume >= 50))
        }
        if (here.isEmpty()) BasicText("Looking for the others… On each one: Calibration, Speaker test, Join.", style = Tokens.Text.small.style(Ink.textSecondary))
        CalPill(if (set == 0) "Waiting for another phone" else "Start with ${set + 1} phones", set > 0, set > 0 && t.ready() == SpeakerWire.Ready.YES) { t.go() }
        if (set > 0) BasicText("They'll click for about ${seconds(set + 1)} s. Keep them still.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

@Composable
private fun Turns(t: SpeakerTest, actions: BenchActions) {
    val n = t.names.size
    val since = (System.nanoTime() - t.firstClick) / 1e6
    val turn = if (since < 0) -1 else (since / Speakers.SLOT_MS).toInt()
    Card {
        BasicText("3 · TAKING TURNS", style = Tokens.Text.cardLabel.style())
        BasicText("Round ${t.runIndex + 1} of ${Speakers.RUNS}", style = Tokens.Text.bodyStrong.style())
        t.names.forEachIndexed { i, name ->
            Row(Modifier.fillMaxWidth().heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(if (i == t.slot) "This phone" else name, Modifier.weight(1f), Tokens.Text.body.style(if (i == t.slot) Ink.accent else Ink.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val done = (0 until Speakers.ROUNDS).count { it * n + i <= turn }
                Canvas(Modifier.width(150.dp).height(16.dp).semantics { contentDescription = "$done of ${Speakers.ROUNDS} clicks" }) {
                    val step = size.width / Speakers.ROUNDS
                    for (k in 0 until Speakers.ROUNDS) {
                        val at = Offset(step * (k + 0.5f), size.height / 2)
                        val now = k * n + i == turn
                        if (k < done) drawCircle(if (i == t.slot) Ink.accent else Ink.text, if (now) 7.dp.toPx() else 4.5.dp.toPx(), at)
                        else drawCircle(Ink.grid, 4.5.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
                    }
                }
            }
        }
        val left = (Speakers.RUNS - 1 - t.runIndex) * (Speakers.runMs(n) + 1500) + (Speakers.runMs(n) - Speakers.LEAD_MS - since).coerceAtLeast(0.0) + 1500
        BasicText(if (since < 0) "Get ready: keep the phones still" else "Keep still · about ${ceil(left / 1000).toInt()} s left", style = Tokens.Text.small.style())
        CalPill("Cancel", false) { actions.endSpeakers() }
    }
}

@Composable
private fun Result(t: SpeakerTest, r: GroupResult, actions: BenchActions) {
    val me = r.rows[t.slot]
    val anchor = r.rows[r.anchor].name
    var saved by remember(r) { mutableStateOf(false) }
    val out = actions.output()
    val reference = t.slot == r.anchor
    val steady = me.measuredMs < 15.0
    Card {
        BasicText("4 · RESULT", style = Tokens.Text.cardLabel.style())
        BasicText(
            when {
                !me.ok -> "This phone couldn't be measured. Move it closer to the others with its volume up."
                reference -> "The others were measured against this phone."
                else -> "This phone's speaker plays ${amount(me.laterMs)} than the $anchor's."
            },
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Tokens.Text.bodyStrong.style(),
        )
        if (me.ok && !reference) {
            val (word, tint) = when { me.measuredMs < 5.0 -> "● GOOD" to Ink.accent; steady -> "▲ UNSTEADY" to Ink.warn; else -> "▲ TRY AGAIN" to Ink.warn }
            BasicText("$word  ±" + fmtMillis(me.measuredMs), style = Tokens.Text.bodyStrong.style(tint))
        }
        Spread(r, t.slot)
        r.rows.forEachIndexed { i, x ->
            val who = if (i == t.slot) "This phone" else x.name
            PhoneLine(who, when { !x.ok -> "not heard"; i == r.anchor -> "the one measured against"; else -> amount(x.laterMs) + " ±" + fmtMillis(x.measuredMs) }, x.ok)
        }
        if (!r.anchorKnown) BasicText("None of these phones has a known delay, so this puts them in step with each other, not yet with everyone. Test again with a phone that's been measured, or a Pixel 10 Pro.", style = Tokens.Text.small.style(Ink.warn))
        if (me.ok && !reference && steady && out.kind == OutputKind.PHONE_SPEAKER && !out.external) {
            if (saved) BasicText("✓ Saved. It applies when playback next starts.", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Tokens.Text.bodyStrong.style(Ink.accent))
            else {
                BasicText("Brocast will send this phone's sound ${if (me.lagMs >= 0) "${fmtMillis(me.lagMs)} early" else "${fmtMillis(-me.lagMs)} late"}, so the phones play together.", style = Tokens.Text.body.style())
                CalPill("Save on this phone", true) { actions.saveCalibration(out, Calibration(me.lagMs, me.plusMinusMs, CalSource.HANDSHAKE, System.currentTimeMillis())); saved = true }
            }
        }
        if (t.lead) CalPill("Try again", false) { t.go() } else BasicText("To repeat it, tap Try again on ${t.leader ?: "the phone that started it"}.", style = Tokens.Text.small.style(Ink.textSecondary))
        if (r.rows.count { it.ok } > 2 || !reference) BasicText("Save on each phone: its own value shows on its own screen.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

private fun amount(ms: Double) = "${fmtMillis(abs(ms))} ${if (ms >= 0) "later" else "earlier"}"

/** The phones on one line of time: earlier to the left, later to the right, each with its ±. The one measured against is hollow. */
@Composable
private fun Spread(r: GroupResult, me: Int) {
    val shown = r.rows.withIndex().filter { it.value.ok }
    val lo = shown.minOf { it.value.laterMs - it.value.measuredMs }; val hi = shown.maxOf { it.value.laterMs + it.value.measuredMs }
    val pad = maxOf(2.0, (hi - lo) * 0.08)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Canvas(Modifier.fillMaxWidth().height(36.dp).semantics { contentDescription = "How far apart the speakers play" }) {
            fun x(v: Double) = ((v - lo + pad) / (hi - lo + 2 * pad) * size.width).toFloat()
            val y = size.height / 2
            drawLine(Ink.grid, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx())
            for ((i, p) in shown.sortedBy { it.index == me }) {
                val tint = if (i == me) Ink.accent else Ink.textSecondary
                drawLine(tint.copy(alpha = 0.35f), Offset(x(p.laterMs - p.measuredMs), y), Offset(x(p.laterMs + p.measuredMs), y), 10.dp.toPx())
                if (i == r.anchor) { drawCircle(Ink.surface, 6.dp.toPx(), Offset(x(p.laterMs), y)); drawCircle(tint, 6.dp.toPx(), Offset(x(p.laterMs), y), style = Stroke(2.dp.toPx())) }
                else drawCircle(tint, 6.dp.toPx(), Offset(x(p.laterMs), y))
            }
        }
        Row { BasicText("earlier", Modifier.weight(1f), Tokens.Text.small.style(Ink.textSecondary)); BasicText("later", style = Tokens.Text.small.style(Ink.textSecondary)) }
    }
}
