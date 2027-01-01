package org.beachsync.proto.ui.look

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/* The people in the new look (hand-off 102 §1 to §3): Party here, Swarm and one listener. What they say is worked out in PeoplePlan.kt; the engine and the party are read as they were. */

private val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
internal fun clockAt(ms: Long): String = HM.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
private val ON_FACE = Color(0xFF101418)

/** A listener's face with their flag at its edge, when they show their country. */
@Composable
internal fun Face(nym: String?, country: String? = null, size: Dp = 40.dp) {
    Flags.init(LocalContext.current)
    Box(Modifier.size(size)) {
        NymAvatar(nym, size)
        if (country?.length == 2) Canvas(Modifier.size(size)) { val r = this.size.width * 0.19f; val c = Offset(this.size.width - r * 0.8f, this.size.height - r * 0.8f); drawCircle(Ink.bg, r + 2.dp.toPx(), c); drawFlagRound(country, c, r) }
    }
}

// -- Party here --

@Composable
internal fun LookParty(state: BenchState, back: () -> Unit, measure: (Int) -> Unit, bring: () -> Unit) {
    Named(NameTag.PARTY_PAGE_V3)
    val p = rememberParty(); val still = calm(); val v = PearsEngine.view
    val moving = !still && p.joined && p.guests.isNotEmpty()
    val said = partySaid(p.joined, p.mine, p.guests, p.near); val n = p.guests.size + 1
    LookPage("Party here", back) {
        Circle(p, if (moving) state else null, 300.dp, Modifier.fillMaxWidth(), names = true)
        Gap(10.dp)
        Row(Modifier.semantics(mergeDescendants = true) { heading(); liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (said.amber) Dot(true, tint = Ink.warn)
            BasicText(said.head, style = large(L.title, 30f))
        }
        Gap(4.dp)
        LookText(said.what + if (moving) " The circles jump at the same instant on every phone." else "")
        if (p.joined) oddClock(p.guests)?.let { Odd(it, p.guests) }
        if (!p.joined) { Gap(18.dp); LookButton(if (p.guests.isEmpty()) "Start a party here" else "Join them") { Party.join() } }
        if (p.joined || p.guests.isNotEmpty()) {
            LookGroup(if (p.joined && n > 1) "Who's here, and their clocks beside yours" else "Who's here")
            if (p.joined) LookRow(v?.nym?.takeIf { it.isNotEmpty() }?.let(::nymCase) ?: "This phone", p.mine?.let(::phoneSaid), word = "you", wordTint = Ink.accent, nameLines = 3, lead = { Face(v?.nym, v?.ownCountry) })
            p.guests.forEach { g ->
                val gap = g.gap; val name = g.nym?.let(::nymCase) ?: "Someone"
                val by = gap?.let { if (abs(it.ms) < 0.0005) "level" else fmtMicros(abs(it.ms)) + if (it.ms > 0) " ahead" else " behind" }
                LookRow(name, phoneSaid(g.card) + (gap?.let { ". Known to ±${fmtMicros(it.pmMs)}" } ?: ""), figure = by, word = if (by == null) "comparing" else null, wordTint = Ink.muted, nameLines = 3, lead = { Face(g.nym) })
            }
        }
        if (p.joined) {
            Gap(16.dp)
            if (n > 1) {
                val left = (listOfNotNull(p.mine) + p.guests.map { it.card }).count { !it.measured }; val busy = state.session != null
                LookRow("Measure the speakers together", if (busy) "Stop the music first: the test needs the speakers" else if (left > 0) "${numberWord(left)} ${if (left == 1) "isn't" else "aren't"} measured yet. About a minute" else "All are measured. Do it again if someone new comes",
                    dim = busy, onClick = if (busy) null else ({ measure(minOf(n, Speakers.MAX_PHONES)) }))
            }
            LookRow("Bring someone in", "Your station's code, a link, or the app itself", onClick = bring)
            LookRow("Leave the party", dim = true) { Party.leave() }
        }
        Gap(20.dp)
        BasicText("Phones here see this phone's name and model, whether it's playing and how exact its time is. That stays on this Wi-Fi. Brocast never sends where you are.", style = whatStyle)
    }
}

private fun phoneSaid(c: PartyCard) = "${c.model}, ${c.out.words}${if (c.playing) "" else ", not playing"}. " + (if (c.clockMs.isNaN()) "Getting the time" else "Clock ±${fmtMicros(c.clockMs)}") + if (c.measured) "" else ". Speaker not measured"

/** A clock here that can't be right: whose, by how much, and what to do about it. */
@Composable
private fun Odd(o: OddClock, guests: List<PartyGuest>) {
    val by = fmtMicros(abs(o.offMs)); val name = o.who?.let { if (it < 0) "This phone" else guests.getOrNull(it)?.nym?.let(::nymCase) ?: "One phone" }
    Gap(6.dp)
    LookText(if (name == null) "The clocks here are $by apart, more than they say they could be. With one more phone here, Brocast could tell which one is out." else "$name is $by ${if (o.offMs > 0) "ahead of" else "behind"} everyone else, more than it says it could be. Restarting that phone usually puts it right.", tint = Ink.text)
}

// -- Swarm --

/** Who you hear it with and who sends it to you. [whereFrom]: where the sets on this phone came from. */
@Composable
internal fun LookSwarm(whereFrom: () -> Unit, back: () -> Unit) {
    Named(NameTag.SWARM_PAGE_V3)
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { PearsEngine.lookNow() }
    rememberTick(1000L).value
    val v = PearsEngine.view
    var open by remember { mutableStateOf<String?>(null) }
    val seen = remember { HashMap<String, Pair<MeshPeer, Long>>() }
    v?.peers?.forEach { seen[it.key] = it to System.currentTimeMillis() }
    val shown = open?.let { seen[it] }
    if (shown != null) {
        val here = v?.peers?.any { it.key == shown.first.key } == true
        BackHandler { open = null }
        OneListener(shown.first, if (here) null else shown.second, v?.sharing == false, { open = null }) { PearsEngine.setBlocked(ctx, PearsEngine.blocked + shown.first.key); open = null }
        return
    }
    LookPage("Swarm", back) {
        if (v == null) {
            BasicText("Just you so far", style = large(L.head, 27f)); Gap(4.dp)
            LookText("The people your music comes from show here once you're on a station. What's on this phone plays without them.")
            return@LookPage
        }
        val peers = v.listenerPeers; val only = !v.sharing; val offline = v.moments?.stationOfflineSinceMs
        val station = v.stations.isNotEmpty() || (offline == null && v.air?.there == true)
        SwarmPicture(v, only) { open = it }
        val n = peers.size + v.stations.size
        val names = peers.map { it.nym?.let(::nymCase) ?: "A listener" }
        if (n > 0) LookCount("$n", "connected", top = 8.dp) else BasicText("Just you so far", Modifier.padding(top = 14.dp, bottom = 4.dp), large(L.head, 27f))
        LookText(swarmSaid(names, peers.firstOrNull()?.path, peers.count { it.toYouKbps > 0 }, station, offline != null && !station, only, v.moments?.allRelayed == true && n > 0, v.near), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (n > 0) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(28.dp)) {
                Rate(v.peers.sumOf { it.toYouKbps }, "to you")
                if (!only) Rate(peers.sumOf { it.fromYouKbps }, "from you")
            }
        }
        CameFromBar(v)
        if (n == 0) LookRow("Bring someone in", "A code, a link, or the app itself", onClick = { HomeCards.sheet = HomeSheet.BRING })
        if (peers.isNotEmpty()) {
            LookGroup(if (peers.size > 1) "Listeners, busiest first" else "Listeners")
            var all by remember { mutableStateOf(false) }
            val list = peers.sortedWith(compareByDescending<MeshPeer> { it.toYouKbps + it.fromYouKbps }.thenBy { it.key })
            for (p in if (all) list else list.take(8)) key(p.key) {
                val rate = p.toYouKbps + p.fromYouKbps; val name = p.nym?.let(::nymCase) ?: "Checking their name"
                LookRow(name, linkSaid(p.path, p.rttMs) + (p.countryCode?.let { " · ${countryName(it)}" } ?: ""), figure = if (rate > 0) speed(rate) else null, word = if (rate > 0) null else "resting", wordTint = Ink.muted, nameLines = 3, lead = { Face(p.nym, p.countryCode) }) { open = p.key }
            }
            if (!all && list.size > 8) LookRow("${list.size - 8} more", dim = true) { all = true }
        }
        Gap(16.dp)
        val st = v.stations.firstOrNull()
        val air = v.air?.let { a -> airWords(a, ::clockAt) }
        LookRow("The station", when { offline != null && !station -> "Can't be reached since ${clockAt(offline)}"; st != null -> "Sends only what no listener has"; air != null -> LookPlan.plain(air).replaceFirstChar { it.uppercase() }; else -> "Not found yet" },
            word = if (station) "on air" else if (offline != null) "offline" else "looking", wordTint = if (station) Ink.accent else Ink.muted, onClick = st?.let { { open = it.key } })
        PearsEngine.stationBlossom?.takeIf { it.free && it.servers.isNotEmpty() }?.let { b ->
            val on = PearsEngine.blossom?.activeHost != null; val k = b.servers.size
            LookRow("Backup servers", "$k Blossom server${if (k == 1) "" else "s"} this station names", word = if (PearsEngine.privacy) "off" else if (on) "sending" else "not needed", wordTint = if (on) Ink.accent else Ink.muted)
        }
        LookRow("Passed on" + (v.moments?.let { " since ${clockAt(it.startedMs)}" } ?: ""), if (v.upBytes >= 1_000_000) "About ${musicTimeText(v.upBytes / 1e6)} of listening for other people" else "Nobody has needed music from this phone yet", figure = if (v.upBytes >= 1_000_000) LookPlan.megabytes(v.upBytes) else null, word = if (v.upBytes >= 1_000_000) null else "none yet", wordTint = Ink.muted)
        Kept(v)
        LookRow("Where it came from", "Every piece of every set", onClick = whereFrom)
        var count by remember { mutableStateOf(false) }; var lands by remember { mutableStateOf(false) }
        Gap(8.dp)
        if (peers.any { it.country != null } || v.heardCountries.isNotEmpty()) LookFold("Where they are", together(peers), open = lands, set = { lands = it }) { CompositionLocalProvider(LocalBare provides true) { CountriesCard(peers, v.countrySource, v.heardCountries) } }
        val all = v.others + 1
        LookFold("How many are listening", if (all <= 1) "Just you, seen from here" else LookPlan.plain(countWords(all, ::approxCount)), open = count, set = { count = it }) {
            LookRow("Connected to this phone", figure = "${peers.size}")
            LookRow("Heard about", "In the last 40 minutes", figure = "${v.heardOf}")
            LookRow("Likely, with you", figure = countRange(all, peers.size + 1)?.let { "${it.first} to ${it.last}" } ?: "$all")
            BasicText("Another phone may show a different number. The station doesn't publish a count, so no figure here is official.", Modifier.padding(top = 4.dp), whatStyle)
        }
        Gap(16.dp)
        BasicText("Listeners are found by key, never by place. They can see your network address.", style = whatStyle)
    }
}

private fun speed(kbps: Int) = LookPlan.rate(kbps * 125.0)

@Composable
private fun Rate(kbps: Int, words: String) = Column(Modifier.semantics(mergeDescendants = true) {}) { BasicText(if (kbps > 0) speed(kbps) else "0", style = large(L.count, 30f)); BasicText(words, style = whatStyle) }

private fun together(peers: List<MeshPeer>): String {
    val t = topCountries(peers)
    return if (t.isEmpty()) "Nobody connected shows their country" else if (t.size == 1) "Listening together in ${countryName(t[0].first)}" else "Listening together from ${t.size} countries"
}

/** Everything received since Brocast started, as one bar: listeners, then the station. */
@Composable
private fun CameFromBar(v: MeshView) {
    val from = cameFrom(v.from, PearsEngine.blossom?.bytes ?: 0L); val all = from.sumOf { it.second }
    if (all < 100_000) return
    fun of(vararg c: CameFrom) = from.filter { it.first in c }.sumOf { it.second }
    val near = of(CameFrom.WIFI, CameFrom.LISTENERS); val station = of(CameFrom.STATION); val web = of(CameFrom.WEB)
    Gap(12.dp)
    LookBar(near.toFloat() / all, Ink.accent, 5.dp)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).semantics(mergeDescendants = true) {}, Arrangement.SpaceBetween) {
        BasicText("${percent(near, all)} % from listeners", style = whatStyle)
        BasicText(if (web > 0) "${percent(web, all)} % from a stand-in server" else "${percent(station, all)} % from the station", style = whatStyle)
    }
    BasicText("${LookPlan.megabytes(all)} in all" + (v.moments?.let { ", since ${clockAt(it.startedMs)}" } ?: "") + if (web > 0 && station > 0) ". ${percent(station, all)} % from the station." else "", Modifier.padding(top = 2.dp), whatStyle)
}

/** Whom you kept listening, today and this week. */
@Composable
private fun Kept(v: MeshView) {
    if (!v.sharing) return
    val ctx = LocalContext.current
    rememberTick(10_000).value
    val week = KeptLedger.week(ctx); val today = week.last()
    if (week.all { it.people == 0 }) return
    LookRow(if (today.people > 0) "You kept ${today.people} ${if (today.people == 1) "person" else "people"} listening" else "Nobody has needed you yet today", (if (today.people > 0) "For ${keptTime(today.seconds)} today. " else "") + "Counted on this phone only", end = {
        val most = week.maxOf { it.seconds }.coerceAtLeast(1)
        Canvas(Modifier.size(64.dp, 28.dp).semantics { contentDescription = "This week, day by day: " + week.joinToString { "${it.people}" } }) {
            val w = size.width / 7
            week.forEachIndexed { i, d -> val h = maxOf(2.dp.toPx(), size.height * d.seconds / most); drawRect(if (i == 6) Ink.accent else Ink.faint, Offset(i * w + w * 0.2f, size.height - h), Size(w * 0.6f, h)) }
        }
    })
}

private const val DRAWN = 10

/**
 * You in the middle; those on your Wi-Fi on the inner ring, the rest on the outer; the station at the top. A bright line is sending you music, with a dot running along it for each way.
 * It draws every other frame while something moves, and stands still otherwise, or with Reduce motion or No flashing.
 */
@Composable
private fun SwarmPicture(v: MeshView, only: Boolean, pick: (String) -> Unit) {
    val ctx = LocalContext.current; Flags.init(ctx)
    val text = rememberTextMeasurer(); val still = calm(); val seen by rememberUpdatedState(inView.current)
    // Those drawn stay drawn while they're connected, so nobody jumps from place to place.
    val order = remember { mutableListOf<String>() }
    val byKey = v.listenerPeers.associateBy { it.key }
    order.retainAll(byKey.keys)
    for (p in v.listenerPeers.sortedWith(compareByDescending<MeshPeer> { it.path == "lan" }.thenByDescending { it.toYouKbps }.thenBy { it.key })) if (p.key !in order && order.size < DRAWN) order.add(p.key)
    val drawn = order.mapNotNull { byKey[it] }; val rest = v.listenerPeers.size - drawn.size
    val stations = v.stations; val offline = v.moments?.stationOfflineSinceMs
    val ghost = stations.isEmpty() && (offline != null || v.air?.there == true)
    val live = v.peers.any { it.toYouKbps > 0 || it.fromYouKbps > 0 } || pulses(v).isNotEmpty()
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(live, still) { if (live && !still) { var odd = false; while (true) if (!seen()) delay(150) else withFrameNanos { t -> odd = !odd; if (odd) phase = (t % 1_800_000_000L) / 1.8e9f } } }
    val emoji = (0 until EMOJI.size).map { reactPainter(it) }
    val hits = remember { ArrayList<Pair<String, Offset>>() }
    val small = whatStyle.copy(fontSize = 11.sp); val letter = nameStyle.copy(color = ON_FACE)
    val far = v.heardCountries.take(5); val accent = Ink.accent
    val said = "Picture: you in the middle, ${drawn.size + rest} listener${if (drawn.size + rest == 1) "" else "s"} round you" + if (stations.isNotEmpty()) ", the station at the top" else ""
    Canvas(Modifier.fillMaxWidth().height(if (drawn.isEmpty() && stations.isEmpty()) 200.dp else 290.dp).semantics { contentDescription = said }.pointerInput(Unit) {
        detectTapGestures { at -> hits.minByOrNull { (it.second - at).getDistance() }?.takeIf { (it.second - at).getDistance() <= 28.dp.toPx() }?.let { pick(it.first) } }
    }) {
        hits.clear()
        val me = center; val node = (if (drawn.size > 6) 14 else 18).dp.toPx(); val named = drawn.size <= 6
        val out = minOf(size.width, size.height) / 2 - node - (if (named) 15.dp.toPx() else 4.dp.toPx()); val inn = out * 0.56f
        for (r in listOf(inn, out)) drawCircle(Ink.grid, r, me, style = Stroke(1.dp.toPx()))
        val slots = drawn.size + 1 + if (rest > 0) 1 else 0
        fun place(i: Int, r: Float): Offset { val a = Math.toRadians(-90.0 + 360.0 * i / slots); return Offset(me.x + r * cos(a).toFloat(), me.y + r * sin(a).toFloat()) }
        val hub = 23.dp.toPx()
        fun line(to: Offset, edge: Float, toYou: Boolean, fromYou: Boolean, relayed: Boolean, k: Int) {
            val dx = to.x - me.x; val dy = to.y - me.y; val len = hypot(dx, dy); val ux = dx / len; val uy = dy / len
            val a = Offset(me.x + ux * hub, me.y + uy * hub); val b = Offset(to.x - ux * edge, to.y - uy * edge)
            drawLine(if (toYou) accent else if (fromYou) Ink.textSecondary else Ink.faint, a, b, (if (toYou) 2.2f else 1.2f).dp.toPx(), StrokeCap.Round, if (relayed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())) else null)
            if (still) return
            fun dot(t: Float, c: Color) { drawCircle(Ink.bg, 4.5.dp.toPx(), a + (b - a) * t); drawCircle(c, 3.dp.toPx(), a + (b - a) * t) }
            if (toYou) dot(1f - (phase + k * 0.17f) % 1f, accent)
            if (fromYou) dot((phase + k * 0.17f + 0.5f) % 1f, Ink.text)
        }
        // Listeners heard of and not connected to, by the countries they show: small and outside, with no line.
        far.forEachIndexed { i, (c, n) ->
            val r = 7.dp.toPx(); val at = Offset(r * 1.6f, size.height - r * 1.8f - i * 25.dp.toPx())
            if (drawFlagRound(c, at, r)) text.measure("+$n", small).let { drawText(it, topLeft = Offset(at.x + r * 1.6f, at.y - it.size.height / 2)) }
        }
        val top = place(0, out); val sq = 24.dp.toPx(); val round = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx())
        if (stations.isNotEmpty() || ghost) {
            val st = stations.firstOrNull()
            if (st != null) { line(top, sq * 0.62f, st.toYouKbps > 0, false, st.path == "relayed", 0); hits.add(st.key to top); drawRoundRect(Ink.text, top - Offset(sq / 2, sq / 2), Size(sq, sq), round) }
            else { drawRoundRect(Ink.bg, top - Offset(sq / 2, sq / 2), Size(sq, sq), round); drawRoundRect(Ink.muted, top - Offset(sq / 2, sq / 2), Size(sq, sq), round, Stroke(1.5.dp.toPx(), pathEffect = if (offline != null) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null)) }
            text.measure(if (stations.size > 1) "station, and ${stations.size - 1} more" else "station", small).let { drawText(it, topLeft = Offset(top.x + sq * 0.75f, top.y - it.size.height / 2)) }
        }
        val react = pulses(PearsEngine.view)
        drawn.forEachIndexed { i, p ->
            val at = place(i + 1, if (p.path == "lan") inn else out)
            line(at, node + 3.dp.toPx(), p.toYouKbps > 0, !only && p.fromYouKbps > 0, p.path == "relayed", i + 1)
            hits.add(p.key to at)
            drawCircle(Ink.bg, node + 2.dp.toPx(), at); drawCircle(nymColour(p.nym), node, at)
            text.measure(p.nym?.substringAfterLast(' ')?.take(1)?.uppercase() ?: "?", letter.copy(fontSize = (node * 0.85f).toSp())).let { drawText(it, topLeft = Offset(at.x - it.size.width / 2, at.y - it.size.height / 2)) }
            p.countryCode?.let { c -> val r = node * 0.42f; val f = Offset(at.x + node * 0.74f, at.y + node * 0.74f); drawCircle(Ink.bg, r + 1.5.dp.toPx(), f); drawFlagRound(c, f, r) }
            if (named) text.measure(p.nym?.substringAfterLast(' ')?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "checking", small).let { drawText(it, topLeft = Offset((at.x - it.size.width / 2).coerceIn(0f, size.width - it.size.width), at.y + node + 1.dp.toPx())) }
            react[p.key.take(8)]?.let { (e, t) ->
                drawCircle(accent.copy(alpha = 1f - t), node + (4 + 14 * t).dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
                val icon = emoji[e]; val z = 18.dp.toPx(); val y = at.y - node - (8 + 24 * t).dp.toPx()
                if (icon != null) translate(at.x - z / 2, y - z) { with(icon) { draw(Size(z, z)) } } else text.measure(EMOJI[e], letter.copy(fontSize = 15.sp)).let { drawText(it, topLeft = Offset(at.x - it.size.width / 2, y - it.size.height)) }
            }
        }
        if (rest > 0) { val at = place(slots - 1, out); drawCircle(Ink.bg, node, at); drawCircle(Ink.muted, node, at, style = Stroke(1.2.dp.toPx())); text.measure("+$rest", nameStyle.copy(fontSize = 12.sp)).let { drawText(it, topLeft = Offset(at.x - it.size.width / 2, at.y - it.size.height / 2)) } }
        drawCircle(accent, 20.dp.toPx(), me)
        text.measure("you", letter.copy(fontSize = 13.sp, color = Ink.onAccent)).let { drawText(it, topLeft = Offset(me.x - it.size.width / 2, me.y - it.size.height / 2)) }
        v.ownCountry?.let { c -> val r = 7.5.dp.toPx(); val f = Offset(me.x + 15.dp.toPx(), me.y + 15.dp.toPx()); drawCircle(Ink.bg, r + 2.dp.toPx(), f); drawFlagRound(c, f, r) }
    }
}

// -- One listener --

/** One listener, or the station: how they're connected, what has passed between you, and Block. [leftAt]: they've gone since. */
@Composable
private fun OneListener(p: MeshPeer, leftAt: Long?, only: Boolean, back: () -> Unit, block: () -> Unit) {
    Named(NameTag.ONE_LISTENER_V3)
    val gone = leftAt != null; val now = System.currentTimeMillis()
    LookPage(null, back) {
        if (p.station) Box(Modifier.size(72.dp).background(Ink.text, RoundedCornerShape(16.dp))) else Face(if (gone) null else p.nym, p.countryCode, 84.dp)
        Gap(14.dp)
        FitTitle(p.nym?.let(::nymCase) ?: if (p.station) "The station" else "Checking their name", 42f, small = 34f)
        nymBefore(p.was)?.let { BasicText(it, Modifier.padding(top = 4.dp), whatStyle) }
        Gap(8.dp)
        LookText(when {
            gone -> "They left ${ago((now - leftAt!!) / 1000)} ago."
            p.station -> "The station itself. It sends only what no listener has."
            p.path == "lan" -> "On this Wi-Fi. Music between you never leaves the building."
            p.path == "relayed" -> "Connected through a relay, which can't read what passes through it."
            p.path == "punched" -> "Straight between you, through both your routers."
            p.path == "direct" -> "Straight between your phones."
            else -> "Connecting."
        })
        if (!gone) Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp), Arrangement.spacedBy(28.dp)) { Rate(p.toYouKbps, "to you now"); if (!p.station && !only) Rate(p.fromYouKbps, "from you now") }
        if (!gone && p.rttMs != null) LookRow("Away", "There and back", figure = "${p.rttMs} ms")
        val none = p.rxBytes < 500_000 && p.txBytes < 500_000
        LookRow("Since you met", if (none) "No music between you yet" else if (p.station) "To you" else "To you. From you, ${LookPlan.megabytes(p.txBytes)}", figure = if (none) null else LookPlan.megabytes(p.rxBytes), word = if (none) "none yet" else null, wordTint = Ink.muted)
        if (!p.station) LookRow("Holds", if (p.heldPct != null) "Of the station's music, to pass on" else "They haven't said yet", figure = p.heldPct?.let { "$it %" })
        p.connectedAtMs?.let { LookRow("Connected", "Since ${clockAt(it)}", figure = if (gone) null else span((now - it) / 60_000)) }
        if (!p.station) LookRow("Country", when {
            p.country == "hidden" -> "They keep it to themselves"
            p.countryCode == null -> if (p.path == "relayed") "Through a relay, so it isn't guessed" else "Not known"
            p.path == "lan" -> "The same Wi-Fi, so the same as yours"
            else -> "They show it. Only the country, never the address"
        }, word = p.countryCode?.let(::countryName), end = p.countryCode?.let { c -> { FlagRect(c, 20.dp, 15.dp) } })
        LookRow("Key", when { p.station -> "The station's own. Checked"; p.nym != null && p.verified -> "Checked: nobody else can use this name"; p.app == null -> "Being checked"; else -> "An older Brocast, with no name" }, figure = "${p.key.take(4)}·${p.key.substring(4, 8)}")
        if (!p.station && (p.app != null || p.engineVersion != null)) LookRow("Their app", p.engineVersion?.let { "Engine $it" }, word = p.app)
        if (!p.station) {
            Gap(12.dp)
            Box(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "block them", onClick = block).heightIn(min = 48.dp), Alignment.CenterStart) { BasicText("Block", style = nameStyle.copy(color = Ink.danger)) }
            BasicText("They couldn't connect to you, and you'd take nothing from them. You'd still hear the station. Nothing is sent to anyone. Undo it in Settings.", style = whatStyle)
        }
    }
}

private fun span(min: Long) = if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
private fun ago(s: Long) = if (s < 60) "$s s" else span(s / 60)
