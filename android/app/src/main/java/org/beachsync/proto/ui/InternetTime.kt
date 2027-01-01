package org.beachsync.proto.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val REGIONS = mapOf("EU" to "Europe", "NA" to "North America", "ASIA" to "Asia", "SA" to "South America", "AFR" to "Africa", "" to "Added by you")

/** The places of the list and the listener's own. A server known only from a phone nearby (BL-008) is a place of its own while it's asked. */
internal fun allPlaces(asked: List<NtpAsked> = emptyList()): List<Place> {
    val own = placesOf(NtpServers.hosts, NtpServers.added)
    val known = own.flatMapTo(HashSet()) { it.hosts }
    return own + asked.filter { it.host !in known }.map { Place(it.host, it.host, "Not on the list", "", Double.NaN, Double.NaN, listOf(it.host)) }
}
internal fun rowsOf(b: RoundBoard?): List<PlaceRow> = if (b == null) emptyList() else placeRows(allPlaces(b.hosts), b.hosts)

/** Opens the page of every place, over whichever page asked, so no page of the app's own is needed. */
object NtpServersNav { var open by mutableStateOf(false) }

/** Settings' grey line for the page. */
internal fun placesSummary(): String { val pool = NtpServers.pool().toHashSet(); val n = allPlaces().count { p -> p.hosts.any { it in pool } }; return if (NtpServers.mode == NtpMode.AUTO) "Every place · $n" else "Your choice · $n ${if (n == 1) "place" else "places"}" }
/** "36 places", for the last round; null before one. */
internal fun placesUsed(): String? = NtpClient.board?.takeIf { it.method != "none" }?.let { if (it.used == 1) "1 place" else "${it.used} places" }

private fun head(size: Float) = Tokens.Text.screenTitle.style().copy(fontSize = size.sp, lineHeight = (size * 1.12f).sp, letterSpacing = (-0.04).em)
internal fun msWords(ns: Long) = if (ns < 0) "—" else "${(ns / 1e6).roundToLong()} ms"

/** The tile on Time signals (hand-off 93 §2, §3, §5): how many places agree and how closely, and a dial of where they are. */
@Composable
internal fun InternetTimeTile(state: BenchState, openAll: (() -> Unit)?) {   // null: on its own page already
    val ctx = LocalContext.current
    val client = state.session?.ntp ?: ClockRounds.idleNtp
    val latest by rememberUpdatedState(client)   // a run brings its own
    var shown by remember { mutableStateOf(NtpClient.board) }
    var askedAt by remember { mutableLongStateOf(0L) }          // Ask again was tapped then; 0 when not waiting
    var replay by remember { mutableStateOf<RoundBoard?>(null) }
    var replayS by remember { mutableDoubleStateOf(0.0) }
    var landed by remember { mutableStateOf(emptySet<String>()) }     // servers whose answer is in, in the round being asked
    var count by remember { mutableStateOf<Pair<Int, Int>?>(null) }   // places that answered, of how many asked
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val places = remember(NtpServers.added, NtpServers.hosts) { allPlaces() }
    val waiting = askedAt > 0 || shown == null
    LaunchedEffect(waiting) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            val live = latest?.live
            landed = if (waiting && live != null) live.answered.toSet() else emptySet()
            if (waiting && live != null) count = places.count { p -> p.hosts.any { it in live.answered } } to places.count { p -> p.hosts.any { it in live.asked } }
            val b = NtpClient.board
            if (b != null && b.seq != shown?.seq && replay == null) {
                if (waiting && b.method != "none" && !reducedMotion(ctx)) replay = b else { shown = b; askedAt = 0L; count = null }
            } else if (askedAt > 0 && now - askedAt > 60_000) { askedAt = 0L; count = null }   // the client was replaced, or stopped
            delay(if (waiting) 100 else 1000)
        }
    }
    LaunchedEffect(replay) {
        val b = replay ?: return@LaunchedEffect
        val t0 = withFrameNanos { it }
        replayS = 0.0
        while (replayS < REPLAY_S + 0.25) replayS = withFrameNanos { (it - t0) / 1e9 }
        shown = b; replay = null; askedAt = 0L; count = null
    }
    val board = replay ?: shown
    val boot = SystemClock.elapsedRealtimeNanos()
    val pool = remember(shown, NtpServers.chosen, NtpServers.mode) { NtpServers.pool().toHashSet().let { p -> places.count { x -> x.hosts.any { it in p } } } }
    val leftMs = (client?.nextRoundMs ?: 0L) - now
    val next = if (leftMs > 24L * 3_600_000) null else ceil(leftMs / 60_000.0).toInt().coerceAtLeast(0)   // null: only when needed
    val (title, line) = boardWords(shown, if (waiting) count ?: (0 to pool) else null, pool, FlowTime.netUp, FlowTime.ntp?.errAt(boot)?.div(1e6), FlowTime.fit()?.errAt(boot)?.div(1e6), now - (shown?.bootMs ?: now), next)
    val rows = remember(board) { rowsOf(board) }
    // Where the phone is: the last fix it already has, if satellites are on; else worked out from the quickest answers. Not asked for, stored or logged.
    val here = remember(rows) { (if (state.satellitesOn(ctx)) lastPosition(ctx) else null) ?: roughlyHere(rows) }
    var picked by remember { mutableStateOf<String?>(null) }
    Card(null) {
        if (openAll != null) BasicText("Internet time", style = Tokens.Text.body.style(Ink.muted).copy(fontSize = 14.5.sp))
        Column(Modifier.semantics(mergeDescendants = true) { if (!waiting) liveRegion = LiveRegionMode.Polite }) {
            BasicText(title, style = head(34f))
            BasicText(line, style = Tokens.Text.body.style(Ink.textSecondary).copy(fontSize = 14.5.sp))
        }
        // At rest: the quickest, as on the dial.
        val onDial = rows.filter { !it.place.lat.isNaN() }
        val row = onDial.firstOrNull { it.place.key == picked } ?: onDial.minWithOrNull(byAnswer)
        if (row != null) PlaceDial(onDial, here ?: (0.0 to 0.0), board!!.kept, landed, waiting && replay == null, if (replay != null) replayS else null, row) { picked = it } else Spacer(Modifier.height(120.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clearAndSetSemantics { }, verticalAlignment = Alignment.Bottom) {
            if (row != null && !waiting) {
                Column(Modifier.weight(1f)) {
                    BasicText(row.place.city, style = Tokens.Text.body.style().copy(fontSize = 20.sp))
                    BasicText("${row.place.operator} · ${row.fate.words}", style = Tokens.Text.body.style(Ink.textSecondary).copy(fontSize = 13.5.sp))
                }
                BasicText(msWords(row.rttNs), style = Tokens.Text.valueSmall.style().copy(fontSize = 17.sp))
            }
        }
        val rested = now - (shown?.bootMs ?: 0L) > 10_000
        val can = client != null && !waiting && client.live == null && rested
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            WordButton(if (waiting) "Asking" else "Ask again", if (can) Ink.accent else Ink.muted, can) { askedAt = SystemClock.elapsedRealtime(); count = null; client?.roundNow() }
            if (openAll != null) WordButton("All places", Ink.text, true, openAll)
        }
        ClockSheetLink()   // the round worked out, from Time signals in Compact, V2.0 and Full screen (user, 31 Dec 2026: no way in could be found)
    }
}

@Composable
internal fun WordButton(text: String, colour: Color, on: Boolean, tap: () -> Unit) =
    Box(Modifier.heightIn(min = 48.dp).clickable(enabled = on, role = Role.Button, onClick = tap).padding(vertical = 10.dp), Alignment.CenterStart) { BasicText(text, style = Tokens.Text.bodyStrong.style(colour).copy(fontSize = 16.sp)) }

/**
 * The dial: this phone in the middle, each place in its true direction, as far out as its answer took. Touch a dot or slide across; [at] is the one chosen.
 * [asking]: the old round, faint, except the places that are resting ([kept]); each lights as its answer lands ([landed], by server). [replayS]: seconds into the new round's replay, or null.
 */
@Composable
private fun PlaceDial(rows: List<PlaceRow>, here: Pair<Double, Double>, kept: Set<String>, landed: Set<String>, asking: Boolean, replayS: Double?, at: PlaceRow, pick: (String) -> Unit) {
    val wide = rememberWindowClass().let { it != WindowClass.COMPACT && it != WindowClass.COMPACT_HEIGHT }
    BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.Center) {
        val side = minOf(maxWidth, if (wide) 380.dp else 300.dp)
        val rim = side.value * 0.443
        val spots = remember(rows, here, side) { dialSpots(rows, here, rim) }
        val i = spots.indexOfFirst { it.row === at }.coerceAtLeast(0)
        val measure = rememberTextMeasurer()
        val small = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 10.sp)
        val now by rememberUpdatedState(spots); val tell by rememberUpdatedState(pick); val still = asking || replayS != null
        fun words(s: DialSpot) = "${s.row.place.city}, ${s.row.place.operator}, ${s.row.fate.words}" + if (s.row.rttNs >= 0) ", ${(s.row.rttNs / 1e6).roundToLong()} milliseconds" else ""
        Canvas(Modifier.size(side).then(if (still) Modifier else Modifier.pointerInput(rim) {
            fun touch(p: Offset) { val j = spotAt(now, (p.x - size.width / 2.0) / density, (p.y - size.height / 2.0) / density, rim + 8); if (j >= 0) tell(now[j].row.place.key) }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                touch(down.position)
                // Sideways is ours from then on, in any direction; up or down first scrolls the page.
                val slid = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
                touch(slid.position)
                drag(slid.id) { it.consume(); touch(it.position) }
            }
        }).semantics {
            contentDescription = "Places asked for the time, from nearest to farthest"
            if (spots.isNotEmpty() && !still) {
                stateDescription = words(spots[i])
                progressBarRangeInfo = ProgressBarRangeInfo(i.toFloat(), 0f..(spots.size - 1).coerceAtLeast(1).toFloat(), (spots.size - 2).coerceAtLeast(0))
                setProgress { v -> tell(spots[v.roundToInt().coerceIn(spots.indices)].row.place.key); true }
            }
        }) {
            val u = density; val c = center; val r = rim.toFloat() * u
            for (ms in listOf(25.0, 100.0, 250.0)) {
                val rr = r * dialRadius(ms).toFloat()
                drawCircle(if (ms == 250.0) Ink.muted.copy(alpha = 0.7f) else Ink.grid, rr, c, style = Stroke(1f * u))
                val t = measure.measure(if (ms == 250.0) "250 ms" else "${ms.toInt()}", small)
                drawText(t, topLeft = Offset(c.x - t.size.width / 2f, c.y + rr + 4 * u))
            }
            measure.measure("N", small).let { drawText(it, topLeft = Offset(c.x - it.size.width / 2f, c.y - r - 15 * u - it.size.height / 2f)) }
            val ring = replayS?.let(::replayMs)
            if (ring != null && ring < DIAL_MS) drawCircle(Ink.accent, r * dialRadius(ring).toFloat(), c, style = Stroke(1.5f * u))
            if (!still) spots.getOrNull(i)?.let { s ->
                val p = if (s.row.fate == PlaceFate.SILENT) rimPoint(s.deg, rim + 8).let { Offset(c.x + it.first.toFloat() * u, c.y + it.second.toFloat() * u) } else Offset(c.x + s.x.toFloat() * u, c.y + s.y.toFloat() * u)
                val way = p - c; val len = way.getDistance(); val reach = (s.r.toFloat() + 5) * u
                if (len > reach) drawLine(Ink.accent, c, c + way * ((len - reach) / len), 1.3f * u)
                drawCircle(Ink.text, reach, p, style = Stroke(1.5f * u))
            }
            for (s in spots) {
                val p = Offset(c.x + s.x.toFloat() * u, c.y + s.y.toFloat() * u); val rad = s.r.toFloat() * u
                if (still && s.row.servers.none { it.host in kept }) {
                    val home = if (ring != null) s.row.rttNs >= 0 && s.row.rttNs / 1e6 <= ring else s.row.rttNs >= 0 && s.row.servers.any { it.host in landed }
                    if (home) drawCircle(Ink.text, rad, p) else if (s.row.rttNs >= 0 && ring == null) drawCircle(Ink.muted.copy(alpha = 0.3f), rad, p)
                    continue
                }
                when (s.row.fate) {
                    PlaceFate.USED -> drawCircle(Ink.accent, rad, p)
                    PlaceFate.OFF, PlaceFate.THIN, PlaceFate.TOO_SLOW -> drawCircle(Ink.muted, rad, p, style = Stroke(1.2f * u))
                    PlaceFate.DISAGREED, PlaceFate.NOT_PRIMARY -> { val k = rad.coerceAtLeast(3f * u); drawLine(Ink.warn, p - Offset(k, k), p + Offset(k, k), 1.6f * u); drawLine(Ink.warn, p + Offset(k, -k), p + Offset(-k, k), 1.6f * u) }
                    PlaceFate.SILENT -> { val a = rimPoint(s.deg, rim + 5); val b = rimPoint(s.deg, rim + 12); drawLine(Ink.muted, c + Offset(a.first.toFloat(), a.second.toFloat()) * u, c + Offset(b.first.toFloat(), b.second.toFloat()) * u, 1.3f * u) }
                }
            }
            drawRoundRect(Ink.text, c - Offset(3f * u, 5f * u), Size(6f * u, 10f * u), CornerRadius(1.5f * u))
        }
    }
}

/** Internet time (hand-off 93 §4): every place and what happened to it, choosing some, and adding one. */
@Composable
internal fun InternetTimePage(back: () -> Unit) {
    Named(NameTag.NET)
    BackHandler(onBack = back)
    var tab by remember { mutableIntStateOf(0) }
    var board by remember { mutableStateOf(NtpClient.board) }
    LaunchedEffect(Unit) { while (true) { board = NtpClient.board; delay(1000) } }
    Column(Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().verticalScroll(rememberScrollState())
        .padding(start = Tokens.Space.screenPaddingSide.dp, end = Tokens.Space.screenPaddingSide.dp, top = Tokens.Space.screenPaddingTop.dp, bottom = 40.dp), Arrangement.spacedBy(10.dp)) {
        ScreenHeader("", back)
        BasicText("Internet time", Modifier.semantics { heading() }, head(44f))
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            listOf("Places", "Choose", "Add").forEachIndexed { i, w ->
                Row(Modifier.heightIn(min = 48.dp).selectable(tab == i, role = Role.Tab) { tab = i }, Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                    if (tab == i) Box(Modifier.size(7.dp).background(Ink.accent, CircleShape))
                    BasicText(w, style = Tokens.Text.body.style(if (tab == i) Ink.text else Ink.muted).copy(fontSize = 17.sp))
                }
            }
        }
        when (tab) { 0 -> PlacesPart(board); 1 -> ChoosePlaces(); else -> AddPlace() }
    }
}

@Composable
internal fun PlacesPart(board: RoundBoard?) {
    val rows = remember(board) { rowsOf(board) }
    var open by remember { mutableStateOf<String?>(null) }
    BasicText((if (NtpServers.mode == NtpMode.AUTO) "All of them are asked, every time." else "Only the ones you chose are asked.") + " The ones that agree set the clock.", style = Tokens.Text.body.style(Ink.textSecondary))
    if (board == null) BasicText("The first answers are on their way.", style = Tokens.Text.body.style())
    for ((fate, group) in rows.groupBy { it.fate }) {
        Row(Modifier.padding(top = 14.dp).semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(9.dp)) {
            BasicText("${group.size}", Modifier.alignByBaseline(), head(44f).copy(color = when (fate) { PlaceFate.USED -> Ink.accent; PlaceFate.DISAGREED, PlaceFate.NOT_PRIMARY -> Ink.warn; else -> Ink.text }))
            BasicText(fate.group, Modifier.alignByBaseline(), Tokens.Text.body.style().copy(fontSize = 17.sp))
        }
        for (r in group) {
            val on = open == r.place.key
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClickLabel = if (on) "Close" else "Show its servers", role = Role.Button) { open = if (on) null else r.place.key }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    BasicText(r.place.city, style = Tokens.Text.body.style().copy(fontSize = 17.sp))
                    BasicText(r.place.operator + if (r.servers.size > 1) " · ${r.servers.size} servers" else "", style = Tokens.Text.small.style(Ink.muted).copy(fontSize = 13.sp))
                }
                BasicText(msWords(r.rttNs), style = Tokens.Text.valueSmall.style().copy(fontSize = 14.5.sp))
            }
            if (on) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(bottom = 6.dp)) {
                Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.grid))
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    for (s in r.servers) Row(Modifier.fillMaxWidth().heightIn(min = 30.dp).semantics(mergeDescendants = true) { }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        BasicText(s.host, Modifier.weight(1f), Tokens.Text.body.style(Ink.textSecondary).copy(fontSize = 14.sp))
                        BasicText(when (s.outcome) { NtpOutcome.COUNTED -> "counted"; NtpOutcome.SPARE -> "spare"; NtpOutcome.SILENT -> "no answer"; NtpOutcome.TOO_SLOW -> "too slow"; NtpOutcome.NOT_STRATUM_1 -> "not primary"; NtpOutcome.OUTVOTED -> "left out" }, style = Tokens.Text.small.style(Ink.muted))
                        BasicText(msWords(s.rttNs), style = Tokens.Text.valueSmall.style().copy(fontSize = 14.sp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChoosePlaces() {
    var mode by remember { mutableStateOf(NtpServers.mode) }
    var chosen by remember { mutableStateOf(NtpServers.chosen) }
    var open by remember { mutableStateOf<String?>(null) }
    val places = remember { allPlaces() }
    fun use(m: NtpMode, s: Set<String>) { NtpServers.setChosen(s); NtpServers.setMode(m); chosen = s; mode = m }
    val on = { p: Place -> p.hosts.any { it in chosen } }
    val n = places.count(on)
    val some = mode == NtpMode.CHOOSE && n > 0
    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        BasicText(if (!some) "Every place" else if (n == 1) "1 place" else "$n places", style = head(44f))
        BasicText(if (some) "Only these are asked." else "All ${places.size} are asked, every time.", style = Tokens.Text.body.style(Ink.textSecondary))
        if (some && n < MIN_REPLIES) BasicText("Four or more is safer: one wrong clock can't win.", Modifier.padding(top = 6.dp), Tokens.Text.body.style(Ink.warn))
    }
    val spread = remember { pickSpread(NtpSurvey.times().let { t -> places.mapNotNull { p -> p.hosts.mapNotNull { t[it] }.minOrNull()?.takeIf { it <= NtpSettings.MAX_RTT_MS * 1_000_000 }?.let { p to it } } }) }
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        val can = spread.size >= MIN_REPLIES   // from the answers of the last day
        WordButton("Pick 12 for me", if (can) Ink.accent else Ink.muted, can) { use(NtpMode.CHOOSE, spread.flatMapTo(HashSet()) { it.hosts }) }
        WordButton("Use every place", if (some) Ink.text else Ink.muted, some) { use(NtpMode.AUTO, chosen) }
    }
    for ((region, l) in places.groupBy { it.region }) {
        val isOpen = open == region
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClickLabel = if (isOpen) "Close" else "Open", role = Role.Button) { open = if (isOpen) null else region }, verticalAlignment = Alignment.CenterVertically) {
            BasicText(REGIONS[region] ?: region, Modifier.weight(1f), Tokens.Text.body.style().copy(fontSize = 22.sp))
            BasicText(if (some) "${l.count(on)} of ${l.size}" else "${l.size}", style = Tokens.Text.body.style(if (some && l.any(on)) Ink.accent else Ink.muted))
        }
        if (isOpen) for (p in l.sortedBy { it.city }) {
            val ticked = on(p)
            // With every place in use the ticks are only kept for later: a tap starts a choice, with this one in it.
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(some && ticked, role = Role.Checkbox) {
                if (!some) use(NtpMode.CHOOSE, chosen + p.hosts)
                else { val s = if (ticked) chosen - p.hosts.toSet() else chosen + p.hosts; use(if (places.any { q -> q.hosts.any { it in s } }) NtpMode.CHOOSE else NtpMode.AUTO, s) }
            }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box(Modifier.size(14.dp).then(if (ticked) Modifier.background(if (some) Ink.accent else Ink.muted, CircleShape) else Modifier.border(1.3.dp, Ink.muted, CircleShape)))
                BasicText(p.city, style = Tokens.Text.body.style().copy(fontSize = 17.sp))
                BasicText(p.operator, style = Tokens.Text.small.style(Ink.muted).copy(fontSize = 13.sp))
            }
        }
    }
}

@Composable
internal fun AddPlace() {
    var typed by remember { mutableStateOf("") }
    var added by remember { mutableStateOf(NtpServers.added) }
    var verdict by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BasicText("Know a good one? It's asked once, and added only if it answers and keeps good time.", style = Tokens.Text.body.style(Ink.textSecondary))
    BasicTextField(typed, { typed = it; verdict = null }, Modifier.fillMaxWidth().padding(top = 18.dp).semantics { contentDescription = "Server name" }, singleLine = true, textStyle = Tokens.Text.body.style().copy(fontSize = 26.sp),
        cursorBrush = SolidColor(Ink.accent), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
        decorationBox = { inner -> Column { Box { if (typed.isEmpty()) BasicText("time.example.org", style = Tokens.Text.body.style(Ink.faint).copy(fontSize = 26.sp)); inner() }; Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(1.dp).background(Ink.textSecondary)) } })
    WordButton(if (checking) "Checking" else "Check and add", if (checking) Ink.muted else Ink.accent, !checking) {
        val h = cleanHostName(typed)
        if (h == null) verdict = "That isn't a server name. Try one like time.example.org." to false
        else if (h in added || NtpServers.hosts.any { it.host == h }) verdict = "It's on the list already." to false
        else {
            checking = true; verdict = null
            scope.launch {
                val p = withContext(Dispatchers.IO) { checkHost(h) }
                val fit = FlowTime.fit(); val off = p.offNs
                val apart = if (fit != null && off != null) (off - (fit.utcAt(p.midNs) - p.midNs)) / 1e6 else null
                val v = checkWords(p, apart, (p.boundNs + (fit?.errAt(p.midNs) ?: 0.0)) / 1e6 + 10)
                if (v.second) { NtpServers.addHost(h); added = NtpServers.added; typed = "" }
                verdict = v; checking = false
            }
        }
    }
    verdict?.let { (t, ok) -> BasicText(t, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Tokens.Text.body.style(if (ok) Ink.accent else Ink.warn)) }
    for (h in added) Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(h, Modifier.weight(1f), Tokens.Text.body.style().copy(fontSize = 17.sp))
        Box(Modifier.semantics { contentDescription = "Remove $h" }) { WordButton("Remove", Ink.muted, true) { NtpServers.removeHost(h); added = NtpServers.added } }
    }
}
