package org.beachsync.proto.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.*
import kotlin.math.exp

/*
 * "Party here" (user, 26 Dec 2026; Test features): the people with Brocast in the same place, as a tile on Home and a page. Its rules are PartyPlan.kt, and
 * Party.kt runs it. The tile stands still and looks once a second. On the page the circles jump on the beat, worked out from flowtime on every phone, so
 * they jump together on phones held side by side; with reduced motion or No flashing they stand still too.
 */

private const val SHOWN = 12

/** The party as the screens see it, once a second, and listened for while the caller is on screen. */
internal class PartyNow(val joined: Boolean, val mine: PartyCard?, val guests: List<PartyGuest>, val near: Int) { val face = partyFace(joined, mine, guests, near) }

@Composable
internal fun rememberParty(): PartyNow {
    DisposableEffect(Unit) { Party.watch(true); onDispose { Party.watch(false) } }
    rememberTick(1000L).value
    val joined = Party.joined
    return PartyNow(joined, runCatching { Party.mine?.invoke() }.getOrNull(), Party.guests(), PearsEngine.view?.peers?.count { it.path == "lan" && !it.station } ?: 0)
}

@Composable
internal fun PartyTile(open: () -> Unit) {
    val p = rememberParty()
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Column(
        Modifier.fillMaxWidth().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.cardBorder, shape).clickable(role = Role.Button, onClickLabel = "open Party here", onClick = open)
            .padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) { contentDescription = "Party here: ${p.face.headline}. ${p.face.detail}" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText("PARTY HERE", Modifier.weight(1f), Tokens.Text.cardLabel.style())
            BasicText("● ${p.face.chip}", style = Tokens.Text.valueSmall.style(if (p.joined || p.guests.isNotEmpty()) Ink.accent else Ink.muted).copy(fontSize = 11.sp), maxLines = 1)
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Circle(p, null, 104.dp, Modifier.width(120.dp), names = false)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                BasicText(p.face.headline, style = Tokens.Text.bodyStrong.style(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                BasicText(p.face.detail, style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** For a glance tile: the number here, and the best that's known of how close they are. */
@Composable
internal fun partyGlance(): Pair<String, String> {
    val p = rememberParty()
    val n = p.guests.size + if (p.joined) 1 else 0
    return (if (n > 0) "$n" else "—") to if (n > 0 || p.near == 0) p.face.headline else "${p.near} nearby"
}

@Composable
internal fun PartyPage(state: BenchState, actions: BenchActions, back: () -> Unit, measure: (Int) -> Unit) {
    Named(NameTag.PARTY)
    val p = rememberParty()
    val ctx = LocalContext.current
    val calm = remember { reducedMotion(ctx) } || ScreenPrefs.noFlashing
    val moving = !calm && p.joined && p.guests.isNotEmpty()
    CalPage {
        ScreenHeader("Party here", back)
        Card(NameTag.IN_PARTY_HERE_TOGETHER) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText(p.face.headline, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, Tokens.Text.bodyStrong.style().copy(fontSize = 18.sp))
                BasicText("● ${p.face.chip}", style = Tokens.Text.valueSmall.style(if (p.joined || p.guests.isNotEmpty()) Ink.accent else Ink.muted).copy(fontSize = 11.sp), maxLines = 1)
            }
            BasicText(p.face.detail, style = Tokens.Text.small.style(Ink.textSecondary))
            Circle(p, if (moving) state else null, 260.dp, Modifier.fillMaxWidth(), names = true)
            if (moving) BasicText("The circles jump at the same instant on every phone here. Hold two side by side to see it.", style = Tokens.Text.small.style(Ink.textSecondary))
            if (!p.joined) CalPill(if (p.guests.isEmpty()) "Start a party here" else "Join them", true) { Party.join() }
        }
        if (p.joined || p.guests.isNotEmpty()) Card(NameTag.IN_PARTY_HERE_WHOS_HERE) {
            BasicText("WHO'S HERE", style = Tokens.Text.cardLabel.style())
            if (p.joined) Who("You · " + nymCase(PearsEngine.view?.nym.orEmpty().ifEmpty { "this phone" }), PearsEngine.view?.nym, p.mine, null, null)
            p.guests.forEach { g -> Who(g.nym?.let(::nymCase) ?: "Someone", g.nym, g.card, g.gap, heardHere(Party.test, g.card)) }
        }
        if (p.joined) {
            oddClock(p.guests)?.let { Odd(it, p.guests) }
            val n = p.guests.size + 1
            val unknown = p.guests.any { !it.card.measured } || p.mine?.measured == false
            if (n > 1) Card(NameTag.IN_PARTY_HERE_SOUND_AS_ONE) {
                BasicText("SOUND AS ONE", style = Tokens.Text.cardLabel.style())
                BasicText(if (unknown) "Some speakers here aren't measured yet, so they may sound a little early or late." else "Every speaker here is measured. Do it again if someone new comes.", style = Tokens.Text.body.style())
                CalPill("Measure the speakers together", unknown, state.session == null) { measure(minOf(n, Speakers.MAX_PHONES)) }
                if (state.session != null) BasicText("Stop the music first: the test needs the speakers.", style = Tokens.Text.small.style(Ink.textSecondary))
            }
            CalPill("Bring someone in", false) { HomeCards.sheet = HomeSheet.BRING }
            CalPill("Leave the party", false) { Party.leave() }
        }
        BasicText(
            "Phones here see this phone's name and model, whether it's playing, and how exact its time is. That goes no further than this Wi-Fi, and Brocast never sends where you are.",
            style = Tokens.Text.small.style(Ink.textSecondary),
        )
    }
}

/** A clock here that can't be right: whose, by how much, and what to do. It only says so. */
@Composable
private fun Odd(o: OddClock, guests: List<PartyGuest>) {
    val by = fmtMicros(kotlin.math.abs(o.offMs)); val side = if (o.offMs > 0) "ahead of" else "behind"
    val name = o.who?.let { if (it < 0) null else guests.getOrNull(it)?.nym?.let(::nymCase) ?: "One phone" }
    Card(NameTag.IN_PARTY_HERE_A_CLOCK_IS_OFF, borderColor = Ink.warn) {
        BasicText(if (o.who == null) "▲ The clocks here don't agree" else if (name == null) "▲ This phone's time looks wrong" else "▲ $name's time looks wrong", style = Tokens.Text.bodyStrong.style(Ink.warn))
        BasicText(
            if (o.who == null) "They're $by apart, more than they say they could be. With one more phone here, Brocast could tell which one is out."
            else "It's $by $side everyone else here, more than it says it could be. Restarting that phone usually puts it right.",
            style = Tokens.Text.body.style(),
        )
    }
}

@Composable
private fun Who(name: String, nym: String?, c: PartyCard?, gap: PartyGap?, heard: Boolean?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        NymAvatar(nym, 34.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            BasicText(name, style = Tokens.Text.bodyStrong.style(if (heard == null) Ink.accent else Ink.text), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (c != null) BasicText(listOfNotNull(c.model, c.out.words, if (c.playing) "playing" else null, if (heard == true) "heard here" else null).joinToString(" · "), style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (c != null) BasicText(guestWords(c, gap, heard == null), style = Tokens.Text.small.style(if (c.measured) Ink.textSecondary else Ink.warn), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 1 on the beat, or on the second with no music, falling away at once: the same on every phone, as it comes from flowtime alone. */
private fun jump(state: BenchState): Float {
    val utc = FlowTime.fit()?.utcAt(Session.nowBoot()) ?: return 0f
    val since = beatHere(state, utc)?.pos?.takeIf { it.bar >= 0 }?.beatFrac ?: (Math.floorMod(utc, 1_000_000_000L) / 1e9)
    return exp(-5.0 * since).toFloat()
}

/** Everyone in a circle seen from above, you nearest. Phones that heard each other in a speaker test are joined by a line. [beat] null: it stands still. */
@Composable
internal fun Circle(p: PartyNow, beat: BenchState?, height: Dp, modifier: Modifier, names: Boolean) {
    val text = rememberTextMeasurer()
    var at by remember { mutableFloatStateOf(0f) }
    val seen by androidx.compose.runtime.rememberUpdatedState(inView.current)
    LaunchedEffect(beat) {
        if (beat == null) at = 0f
        else { var odd = false; while (true) if (!seen()) kotlinx.coroutines.delay(150) else withFrameNanos { odd = !odd; if (odd) at = jump(beat) } }   // every other frame is plenty
    }
    val my = PearsEngine.view?.nym
    val shown = p.guests.take(SHOWN - 1)
    val nyms = listOf(my) + shown.map { it.nym }
    val heard = listOf(true) + shown.map { heardHere(Party.test, it.card) }
    val small = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 11.sp)
    val letter = Tokens.Text.bodyStrong.style(Color(0xFF101418))
    val empty = if (p.joined || p.guests.isNotEmpty()) 0 else p.near.coerceIn(2, 5)   // nobody yet: places for those who could come
    val accent = Ink.accent
    Canvas(modifier.height(height).semantics { contentDescription = if (empty > 0) "Picture: an empty circle" else "Picture: ${nyms.size} people in a circle" }) {
        val n = if (empty > 0) empty + 1 else nyms.size
        val dot = minOf(size.height * (if (names) 0.085f else 0.12f), size.height * 1.1f / maxOf(n, 6))
        val ry = size.height / 2 - dot * 1.5f - (if (names) 16.dp.toPx() else 0f); val rx = minOf(ry * 1.25f, size.width / 2 - dot * 1.5f)
        val mid = Offset(size.width / 2, size.height / 2 - (if (names) 6.dp.toPx() else 0f))
        val spots = partyPlaces(n).map { (x, y) -> Offset(mid.x + x * rx, mid.y + y * ry) }
        for (k in 1..3) drawOval(Ink.grid.copy(alpha = 0.55f - 0.13f * k), Offset(mid.x - rx * k / 3, mid.y - ry * k / 3), androidx.compose.ui.geometry.Size(2 * rx * k / 3, 2 * ry * k / 3), style = Stroke(1.dp.toPx()))
        val wave = 1f - at
        if (at > 0.02f) drawOval(accent.copy(alpha = 0.55f * at), Offset(mid.x - rx * wave, mid.y - ry * wave), androidx.compose.ui.geometry.Size(2 * rx * wave, 2 * ry * wave), style = Stroke(2.dp.toPx()))
        if (empty > 0) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            spots.forEachIndexed { i, s -> drawCircle(if (i == 0) accent else Ink.muted, dot, s, style = Stroke(1.5.dp.toPx(), pathEffect = if (i == 0) null else dash)) }
            return@Canvas
        }
        for (a in spots.indices) for (b in a + 1 until spots.size) if (heard[a] && heard[b]) drawLine(accent.copy(alpha = 0.28f + 0.3f * at), spots[a], spots[b], 1.2.dp.toPx())
        spots.forEachIndexed { i, s ->
            val here = i != 0 || p.joined
            val r = dot * (1f + 0.28f * at)
            if (here) drawCircle(nymColour(nyms[i]), r, s) else drawCircle(Ink.muted, dot, s, style = Stroke(1.5.dp.toPx()))
            if (i == 0) drawCircle(accent, r + 3.dp.toPx(), s, style = Stroke(1.6.dp.toPx()))
            val animal = nyms[i]?.substringAfterLast(' ')
            if (here) text.measure(animal?.take(1)?.uppercase() ?: "?", letter.copy(fontSize = (dot * 0.95f).toSp())).let { drawText(it, topLeft = Offset(s.x - it.size.width / 2, s.y - it.size.height / 2)) }
            if (names) text.measure(if (i == 0) "You" else animal?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Someone", small, TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = 80.dp.roundToPx()))
                .let { drawText(it, topLeft = Offset((s.x - it.size.width / 2).coerceIn(0f, size.width - it.size.width), s.y + dot * 1.28f + 4.dp.toPx())) }
        }
        val more = p.guests.size - shown.size
        if (more > 0) text.measure("+$more", small).let { drawText(it, topLeft = Offset(mid.x - it.size.width / 2, mid.y - it.size.height / 2)) }
    }
}
