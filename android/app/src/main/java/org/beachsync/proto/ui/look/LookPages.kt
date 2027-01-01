@file:OptIn(ExperimentalLayoutApi::class)

package org.beachsync.proto.ui.look

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import kotlin.math.abs

/* The pages behind Home in the new look (hand-off 100 §2): Everything, Set list, A set, React, Ahead, News on the button and Arrange Home. */

// -- Everything --

/** All the places in the app as one plain list, each with its present figure. */
@Composable
internal fun LookEverything(state: BenchState, actions: BenchActions, nav: LookNav, back: () -> Unit) {
    Named(NameTag.EVERYTHING)
    val ctx = LocalContext.current
    val l = rememberListening(state, actions); val lib = l.lib
    var moments by remember { mutableIntStateOf(-1) }
    LaunchedEffect(Unit) { Goosebumps.taps(ctx) { moments = it.size } }
    val party = rememberParty(); val here = party.guests.size + if (party.joined) 1 else 0
    val gps = l.s?.gps ?: state.idleGps; val sats = if (gps != null && gps.active) gps.sats else emptyList()
    val bpm = l.playing?.first?.id?.let { setBpm(it) }
    LaunchedEffect(l.playing?.first?.id) { val i = l.playing?.first; if (lib != null && i != null && lib.file(i.id).exists()) withContext(Dispatchers.IO) { loadSetBpm(lib, i) } }
    @Composable fun Place(name: String, now: String? = null, go: () -> Unit) = LookRow(name, word = now, wordTint = Ink.muted, min = 50.dp, onClick = go)
    LookPage("Everything", back) {
        Place("Settings") { LookSettingsAt.close(); nav.settings() }
        Place("You", Identity.shown.let(::nymCase)) { LookSettingsAt.straightTo(SettingsPart.YOU); nav.settings() }
        Gap(16.dp)
        Place("Set list", lib?.totalSets?.takeIf { it > 0 }?.let { "$it ${if (it == 1) "set" else "sets"}" }, nav.setList)
        Place("Ahead", l.ahead.joinToString(" "), nav.ahead)
        Place("Visuals", go = nav.visuals)
        Place("Your moments", when { moments < 0 -> null; moments == 0 -> "none yet"; else -> "$moments" }, nav.moments)
        Place("Beat", bpm?.let { "$it BPM" }, nav.beat)
        Gap(16.dp)
        Place("Time signals", FlowTime.fit()?.let { "±" + fmtDuration(it.errAt(l.boot)) } ?: "no time yet", nav.signals)
        Place("Satellites", if (!state.satellitesOn(ctx)) "off" else if (sats.isEmpty()) "none in sight" else "${sats.count { it.used }} of ${sats.size}", nav.satellites)
        Place("Sync", if (l.hearNs.isNaN()) null else "±" + fmtDuration(l.hearNs), nav.sync)
        Gap(16.dp)
        Place("Party here", if (here > 0) "$here here" else if (party.near > 0) "${party.near} nearby" else null, nav.party)
        Place("Swarm", l.mesh?.let { "${it.peers.size} connected" } ?: "not connected", nav.swarm)
        Place("Where it came from", go = nav.wherePick)
        Gap(16.dp)
        Place("Find a station", go = nav.find)
        Place("Share this station") { HomeCards.sheet = HomeSheet.BRING }
        Place("Your station", when { !OwnStation.published -> null; OwnStation.engine?.off == true -> "off"; else -> "on air" }, nav.ownStation)
        Gap(16.dp)
        Place("Sound", when (state.channel) { Renderer.LEFT -> "left"; Renderer.RIGHT -> "right"; Renderer.WOOFER -> "bass"; else -> "stereo" }, nav.sound)
        Place("Calibration", if (l.measured) "${fmtMillis(l.cal.lagMs)}" else "not measured", nav.calibration)
        Place("Kept", remember(lib?.haveSets) { lib?.let { x -> LookPlan.megabytes(x.editions.flatMap { it.items }.distinctBy { it.id }.map { x.file(it.id) }.filter { it.exists() }.sumOf { it.length() }) } }, nav.kept)
        Place("News on the button", if (News.on) "on" else "off", nav.news)
        Place("Event log", go = nav.log)
    }
}

// -- React --

/** The five signs, each with its count. One goes out every 3 s; it lands on the next bar for everyone. */
@Composable
internal fun Emoji(v: MeshView, top: Boolean = false) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { ReactPrefs.load(ctx) }
    var sent by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    LaunchedEffect(sent) { if (sent != null) { delay(3000); sent = null } }
    Column(Modifier.fillMaxWidth()) {
        if (ReactPrefs.send) Row(Modifier.fillMaxWidth().outset(8.dp)) {
            for (i in EMOJI.indices) {
                if (i == FACE) continue
                Column(Modifier.weight(1f).heightIn(min = if (top) 112.dp else 84.dp).alpha(if (sent != null && sent!!.first != i) 0.35f else 1f).clickable(enabled = sent == null, role = Role.Button) { sent = i to android.os.SystemClock.elapsedRealtime(); PearsEngine.react(i) }
                    .semantics(mergeDescendants = true) { contentDescription = "${REACT_NAMES[i].replaceFirstChar { it.uppercase() }}, ${v.reactCounts[i]} in the last minute" }, Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    Box(Modifier.height(48.dp), Alignment.Center) { ReactGlyph(i, 41.dp) }
                    if (ReactPrefs.show) BasicText("${v.reactCounts[i]}", style = monoStyle.copy(fontSize = 15.sp, color = Ink.textSecondary), maxLines = 1)
                }
            }
            // Keet's parakeet after the signs, as high as they are.
            Column(Modifier.weight(1f).heightIn(min = if (top) 112.dp else 84.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { Box(Modifier.height(48.dp), Alignment.Center) { org.beachsync.proto.ui.KeetBird(41.dp) }; if (ReactPrefs.show) BasicText("chat", style = monoStyle.copy(fontSize = 15.sp, color = Ink.textSecondary), maxLines = 1) }
        } else org.beachsync.proto.ui.KeetLine()
        if (top || sent != null) LookText(if (!ReactPrefs.send) "Sending reactions is off in Settings." else if (sent != null) "Sent. It lands on the next bar." else "It lands on the next bar, for everyone at once.", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
internal fun LookReact(state: BenchState, back: () -> Unit) {
    Named(NameTag.REACTIONS)
    val ctx = LocalContext.current
    rememberTick(1000L).value
    val v = PearsEngine.view
    val keet = org.beachsync.proto.ui.rememberKeetChat(!state.counted)
    LookPage("React", back, over = { org.beachsync.proto.ui.KeetChatSheets(keet) }) {
        if (v == null) { org.beachsync.proto.ui.KeetLine(); LookText("You’re not connected to the others yet. Reactions work as soon as you are."); return@LookPage }
        Box { Emoji(v, top = true); ReactFloats(v, state.library, Modifier.matchParentSize()) }
        if (ReactPrefs.show) LookCount("${reacts(v)}", (if (reacts(v) == 1) "reaction" else "reactions") + " in the last minute")
        if (!v.sharing) { LookText("This phone isn’t passing music on, so there’s nobody it keeps listening.", Modifier.padding(top = LS.group.dp)); return@LookPage }
        val today = remember(v) { KeptLedger.week(ctx).last() }; val week = remember(today.people) { KeptLedger.peopleThisWeek(ctx) }
        LookCount("${today.people}", (if (today.people == 1) "person" else "people") + " you kept listening today")
        LookText(if (today.people == 0) "When somebody needs music from your phone, it shows here. Counted here only: never named, never sent." else "For ${keptTime(today.seconds)}, with music your phone passed on. Counted here only: never named, never sent.")
        LookRow("This week", word = when (week) { 0 -> "nobody yet"; 1 -> "1 person"; else -> "$week people" })
    }
}

/** What others send, rising where the caller is, from the next bar on: everyone's land together. Nothing with No flashing or Show reactions off. */
@Composable
internal fun ReactFloats(v: MeshView, lib: LibraryStore?, modifier: Modifier, size: Dp = 24.dp, rise: Dp = 44.dp, life: Int = 1200) {
    if (!ReactPrefs.show || calm()) return
    val floats = remember { mutableStateListOf<Triple<Int, Long, Float>>() }   // which, when it shows (uptime ms), and where across, 0 to 1
    val seen = remember { HashSet<String>() }
    LaunchedEffect(v) {
        val now = android.os.SystemClock.uptimeMillis()
        for (r in v.reactRecent) {
            // The same reaction is told several times over: it's known by who, what and when, to half a second (the slot beside it counts as the same).
            val slot = (System.currentTimeMillis() - r.agoMs) / 500; val id = "${r.key8}${r.emoji}"
            if (r.mine || r.emoji == FACE || "$id$slot" in seen || "$id${slot - 1}" in seen || "$id${slot + 1}" in seen) continue
            if (seen.size > 500) seen.clear()
            seen.add("$id$slot")
            val utc = FlowTime.fit()?.utcAt(Session.nowBoot()) ?: (System.currentTimeMillis() * 1_000_000L)
            floats.add(Triple(r.emoji, now + (lib?.let { msToNextBar(it, utc) } ?: 0L), ((r.key8.hashCode() and 0xFFFF) % 100) / 100f))
        }
    }
    if (floats.isEmpty()) return
    var now by remember { mutableLongStateOf(android.os.SystemClock.uptimeMillis()) }
    LaunchedEffect(Unit) { while (true) { withFrameNanos { }; now = android.os.SystemClock.uptimeMillis(); floats.removeAll { now - it.second > life }; delay(30) } }
    BoxWithConstraints(modifier) {
        for ((e, at, x) in floats) { val t = (now - at) / life.toFloat(); if (t >= 0f) ReactGlyph(e, size, Modifier.offset(x = (maxWidth - size - 4.dp) * x, y = -rise * t).alpha((1f - t).coerceIn(0f, 1f))) }
    }
}

// -- Ahead --

/** How much music is on this phone, and until when the network could go away unheard (was Buffer). */
@Composable
internal fun LookAhead(state: BenchState, actions: BenchActions, nav: LookNav, back: () -> Unit) {
    Named(NameTag.AHEAD_PAGE_V3)
    val l = rememberListening(state, actions); val lib = l.lib; val v = l.mesh
    var detail by remember { mutableStateOf(false) }
    LookPage("Ahead", back) {
        if (lib == null || l.playing == null) { LookText("There’s no set list here yet, so nothing to get ready. It comes with the station."); return@LookPage }
        val sets = lib.editions.flatMap { it.items }.distinctBy { it.id }; val kept = sets.filter { lib.file(it.id).exists() }
        val keptS = kept.sumOf { it.seconds }; val keptB = remember(kept.size) { kept.sumOf { lib.file(it.id).length() } }
        val s = l.aheadS
        if (l.allHere) {
            BasicText("All here", Modifier.padding(top = 6.dp, bottom = 2.dp).offset(x = (-3).dp), large(L.figure))
            LookText("Every set in the running order is on this phone. It plays with no network at all.")
        } else {
            BasicText(l.ahead.joinToString(" ") + if (l.ahead.size == 3) " min" else "", Modifier.padding(top = 6.dp, bottom = 2.dp).offset(x = (-3).dp), large(L.figure, L.figureLong))
            val until = hhmm(l.utc + (s ?: 0L) * 1_000_000_000L)
            LookText(if (l.missing) "The set due now is still arriving." else "of music is already on this phone. You could lose the network until $until and not hear it.")
            Column(Modifier.padding(top = 18.dp, bottom = 6.dp).semantics(mergeDescendants = true) { contentDescription = "Filled until $until, of the next six hours" }) {
                LookBar((s ?: 0L) / (6 * 3600f))
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) { BasicText("now", Modifier.weight(1f), whatStyle); BasicText("the next 6 h", style = whatStyle) }
            }
        }
        // First listen's last stage carries on here once the music plays.
        v?.moments?.takeIf { it.firstMusicDone && it.stageS[3] == null }?.let { m -> LookRow("The rest of the sets", "${m.elapsedS.toInt()} s so far. It carries on while you listen, usually 30 to 70 s on home Wi-Fi", figure = "${m.heldPct} %") }
        if (lib.partPct >= 0 && lib.partTotal > 0) {
            LookRow("Next to arrive", listOf(lib.partTitle, sets.firstOrNull { it.title == lib.partTitle }?.artist.orEmpty()).filter { it.isNotEmpty() }.joinToString(", "), figure = "${lib.partPct} %")
            val rate = rememberArriving(lib); val plays = l.playing.first.let { if (it.seconds > 0) it.bytes.toDouble() / it.seconds else 0.0 }
            LookRow("Coming in", "From ${if (lib.partMesh) "listeners" else "the station"}" + if (plays > 0 && rate >= plays) ", ${(rate / plays).toInt()} times as fast as it plays" else "", figure = LookPlan.rate(rate))
        }
        Gap(10.dp)
        LookRow("Kept on this phone", "${kept.size} of ${sets.size} sets, ${LookPlan.megabytes(keptB)}", figure = LookPlan.length(keptS), onClick = nav.kept)
        LookRow("Where it came from", "Who sent each piece", onClick = { l.playing.first.id.let(nav.whereFrom) })
        LookGroup("Next")
        // Across a queued change of running order, with what the old order had there.
        val next = upNextAt(lib.editions, lib.dMs, l.utc, 3)
        if (next.isEmpty()) LookText("Nothing after this set yet.")
        for (u in next) LookRow(u.item.title, listOfNotNull(u.item.artist.ifEmpty { null }, if (u.newOrder) "new order" + (u.was?.let { ", was ${it.title}" } ?: "") else null).joinToString(", ").ifEmpty { null },
            word = if (lib.file(u.item.id).exists()) "ready" else if (lib.partTitle == u.item.title && lib.partPct >= 0) "${lib.partPct} %" else "not yet", wordTint = Ink.muted, lead = { BasicText(hhmm(u.heardNs), Modifier.widthIn(min = 50.dp), L.mono.style(Ink.muted), maxLines = 1, softWrap = false) }, onClick = { nav.aSet(u.item.id) })
        LookFold("Technical detail", open = detail, set = { detail = it }) {
            val rx = v?.peers?.sumOf { it.rxBytes } ?: 0L
            LookRow("From the station", "The rest came from listeners", figure = when { v == null -> "not connected"; rx <= 0 -> "none yet"; else -> "${100 * v.stations.sumOf { it.rxBytes } / rx} %" }, onClick = nav.swarm)
            v?.buffer?.let { b -> LookRow("Checked past the music now", "Minutes the engine holds, in the set playing", figure = "${b.aheadS / 60} min") }
            v?.moments?.let { m -> LookRow("First listen", "The rest of the sets, as they came in", figure = "${m.heldPct} % held") }
            LookRow("Everything taken in", "Since Brocast started", figure = v?.let { LookPlan.megabytes(it.downBytes) } ?: "none yet")
        }
    }
}

// -- Set list and a set --

@Composable
private fun rememberBpm(lib: LibraryStore?, all: List<LibraryItem>): Map<String, Int> {
    var bpm by remember { mutableStateOf(emptyMap<String, Int>()) }
    LaunchedEffect(all.map { it.id }) {
        if (lib == null) return@LaunchedEffect
        withContext(Dispatchers.IO) { for (i in all) if (lib.file(i.id).exists()) loadSetBpm(lib, i) }
        bpm = all.mapNotNull { i -> setBpm(i.id)?.let { i.id to it } }.toMap()
    }
    return bpm
}

/** A set in a list: when, its photo, who and where from, tempo and picture, and whether it's here. [by]: when it has to be. The figures go under the name in large text. */
@Composable
internal fun SetLine(lib: LibraryStore, i: LibraryItem, bpm: Int?, at: Long? = null, by: Long? = null, gone: Boolean = false, also: String? = null, open: () -> Unit) {
    val here = have(lib, i); val pic = rememberHasVisual(lib, i.id); val new = rememberHasV2(lib, i.id); val reg = lib.artistOf(i.id); val codes = reg?.second.orEmpty()
    val big = bigText(); val dim = gone || here != Have.HERE
    val artist = i.artist.ifEmpty { reg?.first.orEmpty() }; val from = codes.take(2).joinToString(" and ") { countryName(it) }
    val more = listOfNotNull(bpm?.let { "$it BPM" }, if (pic) (if (new) "visuals 2.0" else "visuals") else null, also).joinToString(", ")
    val state = when (here) { Have.HERE -> "on this phone"; Have.ARRIVING -> "arriving, ${lib.partPct} percent"; Have.NOT_YET -> "not here yet" + (by?.let { ", here by ${hmOf(it)}" } ?: "") }
    @Composable fun Time() { if (at != null) BasicText(hmOf(at), Modifier.widthIn(min = 46.dp), L.mono.style(if (gone) Ink.muted else Ink.textSecondary), maxLines = 1, softWrap = false) }
    @Composable fun State() = when (here) {
        Have.HERE -> if (!gone) Icon(Glyph.TICK, 16.dp, Ink.accent) else Unit
        Have.ARRIVING -> BasicText("${lib.partPct} %", style = L.mono.style(Ink.accent).copy(fontSize = 13.sp), maxLines = 1)
        Have.NOT_YET -> BasicText(by?.let { "by ${hmOf(it)}" } ?: "not yet", style = whatStyle, maxLines = 1)
    }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(vertical = 8.dp).clearAndSetSemantics {
        contentDescription = listOfNotNull(at?.let { hmOf(it) }, i.title, artist.ifEmpty { null }, from.ifEmpty { null }?.let { "from $it" }, LookPlan.length(i.seconds), more.ifEmpty { null }, state).joinToString(", ")
    }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (!big) Time()
        Box(Modifier.alpha(if (gone) 0.5f else 1f)) { SetPhoto(lib, i, 46.dp, 10.dp, null) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            if (big) Time()
            BasicText(setName(i.title, artist), style = nameStyle.copy(color = if (dim) Ink.textSecondary else Ink.text), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for (c in codes.take(2)) FlagRect(c, 16.dp, 12.dp)
                BasicText(listOf(artist, from).filter { it.isNotEmpty() }.joinToString(", "), style = whatStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (more.isNotEmpty()) BasicText(more, style = whatStyle, maxLines = 2)
            if (big) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { BasicText(LookPlan.length(i.seconds), style = monoStyle); State() }
        }
        if (!big) Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) { BasicText(LookPlan.length(i.seconds), style = monoStyle.copy(color = if (dim) Ink.textSecondary else Ink.text), maxLines = 1); State() }
    }
}

@Composable
internal fun LookSetList(state: BenchState, actions: BenchActions, nav: LookNav, back: () -> Unit) {
    Named(NameTag.SET_LIST_V3)
    val l = rememberListening(state, actions); val lib = l.lib
    val all = lib?.editions?.flatMap { it.items }?.distinctBy { it.id }.orEmpty()
    val order = lib?.let { runningOrder(it.editions, it.dMs, l.utc) }
    var tab by rememberSaveable { mutableIntStateOf(0) }; var filter by rememberSaveable { mutableIntStateOf(0) }; var earlier by remember { mutableStateOf(false) }
    val bpm = rememberBpm(lib, all)
    if (lib == null || all.isEmpty()) { LookPage("Set list", back) { LookText("The station hasn’t sent a set list yet."); lib?.status?.let { LookText(it, tint = Ink.muted) } }; return }
    val here = all.filter { lib.file(it.id).exists() }
    val gb = LookPlan.megabytes(remember(here.size) { here.sumOf { lib.file(it.id).length() } })
    LookPage("Set list", back, lead = if (here.size == all.size) "Every set is on this phone, $gb. It plays with no network at all." else "${here.size} of ${all.size} sets are on this phone, $gb. ${if (all.size - here.size == 1) "The last arrives" else "The rest arrive"} before ${if (all.size - here.size == 1) "it plays" else "they play"}.") {
        if (here.size < all.size) LookBar(here.size / all.size.toFloat(), Ink.accent, modifier = Modifier.padding(bottom = 10.dp))
        LookWords(listOf("Running order", "All ${all.size} sets"), tab) { tab = it }
        if (tab == 0) {
            if (order == null) { LookText("Nothing is on air yet."); return@LookPage }
            upcomingEdition(lib.editions, lib.dMs, l.utc)?.let { up -> LookText("A new running order takes over at ${hmOf(up.startNs + lib.dMs * 1_000_000L)}.", Modifier.padding(bottom = 12.dp), Ink.text) }
            // The day's artists by their flags, each once, in the order they play.
            val flags = remember(order.edition, l.boot / 30_000_000_000L) { order.edition.items.mapNotNull { lib.artistOf(it.id)?.second?.firstOrNull() }.distinct() }
            if (flags.size > 1) FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp).semantics(mergeDescendants = true) { contentDescription = "Artists from " + flags.joinToString(", ") { countryName(it) } }, Arrangement.spacedBy(7.dp), Arrangement.spacedBy(7.dp)) { for (c in flags) FlagRect(c, 24.dp, 18.dp) }
            order.now?.let { now ->
                val at = l.playing?.takeIf { it.first.id == now.item.id }?.second ?: ((l.utc - now.startNs) / 1_000_000_000L)
                LookCard(Modifier.clickable(role = Role.Button) { nav.aSet(now.item.id) }, gap = 12.dp) {
                    BasicText("On now, until ${hmOf(now.startNs + now.item.seconds * 1_000_000_000L)}", style = L.text.style(Ink.muted))
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) { FitTitle(setName(now.item.title, now.item.artist), 34f, small = 26f); Artist(lib, now.item, 15f, Ink.textSecondary, country = true); val m = listOfNotNull(bpm[now.item.id]?.let { "$it BPM" }, if (rememberHasVisual(lib, now.item.id)) "visuals" else null); if (m.isNotEmpty()) BasicText(m.joinToString(", "), style = whatStyle) }
                        SetPhoto(lib, now.item, 72.dp, 12.dp, null)
                    }
                    LookBar(at.toFloat() / now.item.seconds.coerceAtLeast(1))
                    Row(Modifier.fillMaxWidth()) { BasicText(setTime(at), Modifier.weight(1f), monoStyle.copy(fontSize = L.monoTable.sp, color = Ink.textSecondary)); BasicText(setTime(now.item.seconds), style = monoStyle.copy(fontSize = L.monoTable.sp, color = Ink.muted)) }
                }
            }
            LookGroup(if (order.now != null) "Next, the same second for everyone" else "Starts, the same second for everyone")
            // A set not here yet has to be by the time the one before it starts.
            order.next.forEachIndexed { n, s -> SetLine(lib, s.item, bpm[s.item.id], s.startNs, by = if (n == 0) order.now?.startNs?.coerceAtLeast(l.utc) ?: s.startNs else order.next[n - 1].startNs) { nav.aSet(s.item.id) } }
            if (order.earlier.isNotEmpty()) LookFold("Earlier today", "${order.earlier.size} played since ${hmOf(order.earlier.first().startNs)}", earlier, { earlier = it }) {
                for (s in order.earlier) SetLine(lib, s.item, bpm[s.item.id], s.startNs, gone = true) { nav.aSet(s.item.id) }
            }
            LookText((if (order.edition.number > 0) "Order ${order.edition.number}. " else "") + "It goes round every ${LookPlan.length(order.edition.totalSeconds)}, and starts again at ${hmOf(order.againNs)}.", Modifier.padding(top = 16.dp), Ink.muted)
        } else {
            LookCount("${here.size}", "on this phone, $gb", top = 12.dp)
            if (here.size < all.size) LookWords(listOf("All", "Here", "Not yet, ${all.size - here.size}"), filter) { filter = it }
            val today = order?.edition?.items?.map { it.id }?.toSet().orEmpty()
            for (i in all.filter { here.size == all.size || when (filter) { 1 -> it in here; 2 -> it !in here; else -> true } }.sortedBy { it.title.lowercase() })
                key(i.id) { SetLine(lib, i, bpm[i.id], also = if (i.id !in today) "not in today’s order" else null) { nav.aSet(i.id) } }
            if (here.size < all.size) LookText("Sets that aren’t in today’s order are fetched when an order puts them in.", Modifier.padding(top = 16.dp), Ink.muted)
        }
    }
}

/** One set: when it plays, what is here of it, and what can be done with it. */
@Composable
internal fun LookSet(state: BenchState, actions: BenchActions, id: String, nav: LookNav, passOn: (String) -> Unit, photo: (String) -> Unit, back: () -> Unit) {
    Named(NameTag.A_SET)
    val l = rememberListening(state, actions); val lib = l.lib
    val item = lib?.editions?.flatMap { it.items }?.firstOrNull { it.id == id }
    LookPage(null, back) {
        if (lib == null || item == null) { LookText("This set isn’t in the station’s list any more."); return@LookPage }
        val bpm = rememberBpm(lib, listOf(item))[id]; val order = runningOrder(lib.editions, lib.dMs, l.utc)
        val slot = order?.let { o -> (listOfNotNull(o.now) + o.next + o.earlier.reversed()).firstOrNull { it.item.id == id } }
        Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), Arrangement.spacedBy(16.dp), Alignment.Bottom) {
            SetPhoto(lib, item, 120.dp, 16.dp) { photo(id) }
            Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) { FitTitle(item.title, 40f, small = 26f); Artist(lib, item, country = true) }
        }
        val where = have(lib, item); val file = lib.file(id)
        LookRow("Plays", when (slot) { null -> null; order.now -> "On now"; else -> null }, figure = slot?.let { "${hmOf(it.startNs)} to ${hmOf(it.startNs + item.seconds * 1_000_000_000L)}" } ?: "not in today’s order")
        LookRow("Length", figure = setTime(item.seconds))
        LookRow("Tempo", if (bpm != null) "Counted from the music itself" else "Counted once the set is here", figure = bpm?.let { "$it BPM" } ?: "not yet")
        LookRow("On this phone", when (where) { Have.HERE -> "Every piece checked"; Have.ARRIVING -> "Arriving now"; Have.NOT_YET -> "Fetched before it plays" }, figure = when (where) { Have.HERE -> LookPlan.megabytes(file.length()); Have.ARRIVING -> "${lib.partPct} %"; Have.NOT_YET -> "not yet" })
        val pic = rememberHasVisual(lib, id)
        val onNow = slot != null && slot === order.now
        LookRow("Visuals", if (!pic) "No picture of this set here" else if (onNow) "Opens the picture of the music on now" else "Ready for when it plays. Opens the one on now", word = if (!pic) "not yet" else if (rememberHasV2(lib, id)) "ready, 2.0" else "ready", onClick = if (pic) nav.visuals else null)
        LookRow("Keep", "In the beta every set stays", word = if (where == Have.HERE) "kept" else "not yet", onClick = nav.kept)
        Gap(10.dp)
        if (where != Have.NOT_YET) LookRow("Where it came from", "Who sent each piece") { nav.whereFrom(id) }
        if (where == Have.HERE) LookRow("Pass it on", "A code for the person next to you") { passOn(id) }
    }
}

// -- News on the button --

/** The music dips, the bulletin plays, the music comes back. The curve is drawn from the three settings below it. */
@Composable
internal fun LookNews(lib: LibraryStore?, back: () -> Unit) {
    Named(NameTag.NEWS_PAGE_V3)
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { News.load(ctx) }
    var rev by remember { mutableIntStateOf(0) }; rev.let { }
    val save = { News.save(ctx); rev++; Unit }
    rememberTick(250).value
    var sees by remember { mutableStateOf(false) }
    val busy = News.phase != News.Phase.IDLE
    fun secs(s: Float) = (if (s % 1f == 0f) "${s.toInt()}" else "$s") + " s"
    LookPage("News on\nthe button", back, lead = "Press play/pause on your headphones. The music dips, the latest bulletin plays, and the music comes back. Only the volume changes: the set plays on underneath, so you stay in step.",
        foot = { LookButton(if (busy) "Stop" else "Try it for 10 seconds", Btn.LINE) { News.playPreview(ctx) } }, over = { NewsToast() }) {
        val down = News.DOWN_S[News.fadeDown]; val up = News.UP_S[News.fadeUp]; val low = News.underPct / 100f
        val accent = Ink.accent
        Box(Modifier.fillMaxWidth().height(76.dp).semantics { contentDescription = "The music goes down to ${News.underPct} percent over ${secs(down)}, stays there for the news, and comes back over ${secs(up)}" }) {
            Canvas(Modifier.fillMaxSize()) {
                val sx = size.width / (1.2f + down + 6f + up); val top = 6.dp.toPx(); val foot = size.height - 6.dp.toPx(); fun y(v: Float) = foot - (foot - top) * v
                val x0 = 1.2f * 0.5f * sx; val x1 = x0 + down * sx; val x2 = x1 + 6f * sx; val x3 = x2 + up * sx
                val p = Path().apply {
                    moveTo(0f, y(1f)); lineTo(x0, y(1f))
                    for (i in 1..24) { val t = i / 24f; lineTo(x0 + (x1 - x0) * t, y(low + (1 - low) * kotlin.math.cos(t * Math.PI / 2).toFloat())) }
                    lineTo(x2, y(low))
                    for (i in 1..24) { val t = i / 24f; lineTo(x2 + (x3 - x2) * t, y(low + (1 - low) * kotlin.math.sin(t * Math.PI / 2).toFloat())) }
                    lineTo(size.width, y(1f))
                }
                drawPath(p, accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                val n = y(1f) + 13.dp.toPx(); drawLine(Ink.text, Offset(x1, n), Offset(x2, n), 1.5.dp.toPx(), StrokeCap.Round)
            }
            BasicText("the news", Modifier.align(Alignment.Center).offset(y = (-8).dp), whatStyle)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp).clearAndSetSemantics {}, Arrangement.SpaceBetween) {
            BasicText("down in ${secs(down)}", style = whatStyle); BasicText(if (News.underPct == 0) "music silent" else "music at ${News.underPct} %", style = whatStyle); BasicText("back in ${secs(up)}", style = whatStyle)
        }
        Gap(10.dp)
        LookSwitch("Use the headphone button for this", if (News.on) "On: play/pause gets the news" else "Off: the button stops the music", News.on) { News.on = it; save() }
        LookGroup("From")
        val station = News.stationSource(lib); val picked = News.picked(lib)
        if (station == News.Source.AUTO && picked == News.Source.AUTO) LookText("This station has no news of its own. Pick one.")
        fun of(s: News.Source, t: String) = t + if (s == station) ", the station’s choice" else ""
        Column(Modifier.selectableGroup()) {
            LookChoice("BBC World Service", of(News.Source.BBC, "Every hour, about 5 min"), picked == News.Source.BBC) { News.source = News.Source.BBC; save() }
            LookChoice("NPR News Now", of(News.Source.NPR, "Every hour, about 5 min"), picked == News.Source.NPR) { News.source = News.Source.NPR; save() }
            LookChoice("Your own feed", "Any podcast address", picked == News.Source.OWN) { News.source = News.Source.OWN; save() }
        }
        if (picked == News.Source.OWN) {
            var text by remember { mutableStateOf(News.ownUrl) }
            BasicTextField(text, { text = it; News.ownUrl = it.trim(); save() }, Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 12.dp), textStyle = nameStyle, singleLine = true, cursorBrush = SolidColor(Ink.accent), decorationBox = { inner -> if (text.isEmpty()) BasicText("https://…/feed.xml", style = nameStyle.copy(color = Ink.muted)); inner() })
        }
        if (News.latestPublishedMs > 0 && News.latestFeed == News.feed(lib)?.first) LookRow("The latest one", "Found at ${hmOf(News.latestFoundMs * 1_000_000L)}" + if (News.latestReady) ", ready on this phone" else "", figure = hmOf(News.latestPublishedMs * 1_000_000L))
        LookRow("Play it now", when (News.phase) { News.Phase.GETTING -> "Getting the latest ${News.sourceName}" + if (News.totalBytes > 0) ", ${(100 * News.gotBytes / News.totalBytes).coerceIn(0, 100)} %" else ""; News.Phase.IDLE -> "The whole bulletin, over the music"; else -> "Playing ${News.sourceName}" }, word = if (busy) "stop" else "play", wordTint = Ink.accent,
            onClick = if (picked == News.Source.AUTO) null else ({ News.playFrom(ctx, picked) }))
        Gap(16.dp)
        LookSlider("Music underneath", "${News.underPct} %", News.underPct, 51, "silent", "half") { News.underPct = it; save() }
        LookSlider("Goes down over", secs(down), News.fadeDown, News.DOWN_S.size, "quick", "slow") { News.fadeDown = it; save() }
        LookSlider("Comes back over", secs(up), News.fadeUp, News.UP_S.size, "quick", "slow") { News.fadeUp = it; save() }
        LookSwitch("Fetch the next one on Wi-Fi", "Then it starts the moment you press. 3 MB an hour", News.prefetch) { News.prefetch = it; save() }
        LookFold("What the news service sees", open = sees, set = { sees = it }) { LookText("Your phone fetches the bulletin straight from the news service, which sees your internet address. Nothing goes through the station or the other listeners. It needs an internet connection.") }
    }
}
