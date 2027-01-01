package org.beachsync.proto.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.beachsync.proto.*
import java.text.DateFormat
import java.util.Date

/*
 * Adding a co-host, and becoming one (question 20; hand-offs 60 and 97), one thing at a time, the same pages in every look. What they say is in CoHostPlan.kt,
 * what happens in Handover.kt. The digits are on the giver's screen only once a phone has scanned the code, with that phone's three words beside them.
 */

@Composable
private fun StayAwake() { val view = LocalView.current; DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } } }

/** Four boxes for four digits, as large as the page allows. */
@Composable
private fun Digits(text: String, modifier: Modifier = Modifier, next: Int = -1) = BoxWithConstraints(modifier) {
    val scale = LocalDensity.current.fontScale
    val wide = minOf((58 * scale.coerceIn(1f, 1.4f)).dp, (maxWidth - 30.dp) / 4)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (i in 0 until 4) Box(Modifier.size(wide, wide * 1.24f).background(Ink.surface, RoundedCornerShape(12.dp)).border(if (i == next) 2.dp else 1.dp, if (i == next) Ink.accent else Ink.border, RoundedCornerShape(12.dp)), Alignment.Center) {
            BasicText(text.getOrNull(i)?.toString() ?: "", style = Tokens.Text.hero.style().copy(fontSize = (wide.value * 0.66f / scale).sp, textAlign = TextAlign.Center))
        }
    }
}

/** On the phone that has the station. */
@Composable
internal fun GivePage(back: () -> Unit, toWords: () -> Unit) {
    Named(NameTag.CO_HOST_GIVE)
    val ctx = LocalContext.current; val g = Handover.give
    val leave = { Handover.stopGiving(ctx); back() }
    DisposableEffect(Unit) { onDispose { Handover.stopGiving(ctx) } }
    val said = CoHostPlan.giving(g.at, OwnStation.name, g.who, g.left, g.why)
    val before = OwnStation.given.takeIf { it.isNotEmpty() }?.joinToString("\n") { (who, at) -> "$who, ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))}" }
    val code = Act("Show the code") { Handover.showCode(ctx) }
    val notNow = Act("Not now", Look.WORD, go = leave)
    when (g.at) {
        Giving.ASK -> MessagePage(said.about, said.happened, said.means, leave, 44f, first = code, second = Act("Not together? Use the 24 words", Look.WORD, go = toWords),
            note = before?.let { "Given from this phone so far:\n$it" })
        Giving.WAITING, Giving.DIGITS -> {
            NoScreenshots(); StayAwake()
            var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
            LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); Handover.ranOut(); delay(500) } }
            val rest = CoHostPlan.clock(g.untilMs - now)
            if (g.at == Giving.WAITING) MessagePage(said.about, said.happened, said.means, leave, 32f, note = "Works once, for $rest", second = Act("Stop", Look.WORD, go = leave), middle = {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val side = minOf(maxWidth, 300.dp)
                    Box(Modifier.size(side).clearAndSetSemantics { contentDescription = "The code for your co-host’s phone" }) { g.link?.let { QrCode(it, Modifier.fillMaxSize()) } }
                }
            })
            else MessagePage(said.about, said.happened, said.means, leave, 44f, note = "$rest left", second = Act("Stop", Look.WORD, go = leave), middle = {
                Digits(g.digits, Modifier.padding(vertical = 6.dp).clearAndSetSemantics { contentDescription = CoHostPlan.apart(g.digits); liveRegion = LiveRegionMode.Polite })
            })
        }
        Giving.DONE -> MessagePage(said.about, said.happened, said.means, leave, first = Act("Done", go = leave))
        Giving.ENDED -> MessagePage(said.about, said.happened, said.means, leave, first = Act("Show a new code") { Handover.showCode(ctx) }, second = notNow)
        Giving.OFFLINE -> MessagePage(said.about, said.happened, said.means, leave, first = Act("Try again") { Handover.showCode(ctx) }, second = notNow)
    }
}

/** On the co-host's phone. [listen]: tune in to a station; [tuned]: whether this phone has one already. */
@Composable
internal fun TakePage(t: Handover.Take, tuned: Boolean, listen: (String) -> Unit, done: () -> Unit, back: () -> Unit) {
    Named(NameTag.CO_HOST_TAKE)
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val leave = { Handover.close(ctx); back() }
    val said = CoHostPlan.taking(t.at, t.name, t.me, t.left, t.why)
    // With no station there's no engine: this phone listens to the one it's becoming a co-host of.
    LaunchedEffect(t.at) { if (t.at == Taking.REACHING && !tuned) listen(t.code.station) }
    when (t.at) {
        Taking.LINK -> MessagePage(said.about, said.happened, said.means, leave, 44f, first = Act("Go on") { Handover.goOn(ctx) }, second = Act("Not now", Look.WORD, go = leave))
        Taking.REACHING -> { StayAwake(); MessagePage(said.about, said.happened, said.means, leave, 44f, second = Act("Stop", Look.WORD, go = leave)) }
        Taking.ASK -> {
            NoScreenshots(); StayAwake()
            var field by remember { mutableStateOf(TextFieldValue("")) }
            var away by remember { mutableStateOf(false) }
            var sent by remember { mutableStateOf(false) }
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { delay(300); runCatching { focus.requestFocus() } }
            // Wrong ones: the boxes are empty again.
            LaunchedEffect(t.left) { field = TextFieldValue(""); sent = false }
            // No answer, as when the connection broke just then: they can be sent again.
            LaunchedEffect(sent) { if (sent) { delay(8000); sent = false } }
            fun send() { if (field.text.length != 4 || sent) return; sent = true; scope.launch { away = !Handover.digits(ctx, field.text); if (away) sent = false } }
            MessagePage(said.about, said.happened, if (away) "The other phone isn’t there just now. Wait a moment and try again." else said.means, leave, 40f,
                first = Act("Become a co-host", on = field.text.length == 4 && !sent) { send() }, second = Act("Stop", Look.WORD, go = leave), middle = {
                    BasicTextField(field, { v -> val d = v.text.filter { it in '0'..'9' }.take(4); away = false; field = TextFieldValue(d, TextRange(d.length)) },
                        Modifier.padding(vertical = 6.dp).focusRequester(focus).semantics { contentDescription = "Four digits" }, singleLine = true, textStyle = Tokens.Text.body.style(Color.Transparent),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { send() }),
                        decorationBox = { inner -> Box { Box(Modifier.matchParentSize()) { inner() }; Digits(field.text, next = field.text.length) } })
                })
        }
        Taking.DONE -> MessagePage(said.about, said.happened, said.means, null, first = Act("Open the station") { Handover.close(ctx); done() })
        Taking.ENDED -> MessagePage(said.about, said.happened, said.means, leave, 44f,
            first = if (t.why == "HAVE_ONE" || t.why == "SAME") Act("Your station") { Handover.close(ctx); done() } else Act("Scan a new code") { QrScan.start({ CoHostCode.parse(it) != null }) { raw -> Handover.open(ctx, raw, true) } },
            second = Act("Not now", Look.WORD, go = leave))
    }
}
