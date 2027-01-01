package org.beachsync.proto.ui

import android.content.Context
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.asImageBitmap
import org.beachsync.proto.NameTag
import org.beachsync.proto.Handover
import org.beachsync.proto.HiddenStations
import org.beachsync.proto.HidePlan
import org.beachsync.proto.StationEntry
import org.beachsync.proto.StationHistory
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.sp

/**
 * One switch on the Test bench, off by default, remembered (user, 17 Nov). Since 27 Dec 2026 it is for people who build Brocast: longer logs, test runs, and what [Waiting] lists.
 * A new feature doesn't ask it: listeners would get an app nobody here has opened (question 38, docs/test-features.md).
 */
object TestFeatures {
    var on by mutableStateOf(false)
        private set
    fun load(ctx: Context) { on = ctx.getSharedPreferences("test_features", 0).getBoolean("on", false); parts(ctx); ScreenPrefs.load(ctx); ScreenPrefs.applyBars() }
    /** The parts of Brocast that other apps see, each there only while its piece is: the Share list for music files (hand-off 72), and a car's list of players. */
    private fun parts(ctx: Context) {
        part(ctx, "org.beachsync.proto.ShareToStation", Waiting.OWN_STATION.on)
        part(ctx, "org.beachsync.proto.CarService", Waiting.car)
    }
    private fun part(ctx: Context, name: String, wanted: Boolean) {
        val c = android.content.ComponentName(ctx, name)
        val want = if (wanted) android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED else android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        runCatching { if (ctx.packageManager.getComponentEnabledSetting(c) != want) ctx.packageManager.setComponentEnabledSetting(c, want, android.content.pm.PackageManager.DONT_KILL_APP) }
    }
    fun set(ctx: Context, v: Boolean) { on = v; parts(ctx); ScreenPrefs.applyBars(); org.beachsync.proto.NtpSettings.verbose = v; ctx.getSharedPreferences("test_features", 0).edit().putBoolean("on", v).apply() }
}

/**
 * A station code: `brocast://station/<64 hex key>`, optionally `?relay=<64 hex key>` (the station's blind relay; critical path gap 5). Other
 * parameters are allowed and ignored, so a later code can carry more (the next key, docs/station-keys.md) and still work here.
 */
internal fun parseStationCode(raw: String?): String? =
    Regex("^brocast://station/([0-9a-fA-F]{64})/?(\\?[A-Za-z0-9=&._-]*)?$").find(raw?.trim() ?: "")?.groupValues?.get(1)?.lowercase()
        ?: Regex("^https://[^#\\s]+#s=([0-9a-fA-F]{64})(?:&[A-Za-z0-9=&._-]*)?$").find(raw?.trim() ?: "")?.groupValues?.get(1)?.lowercase()   // the web player's link, as Share's code has it

/** The relay key a station code carries, or null. */
internal fun parseStationRelay(raw: String?): String? =
    Regex("^brocast://station/[0-9a-fA-F]{64}/?\\?(?:[A-Za-z0-9=._-]*&)*relay=([0-9a-fA-F]{64})(?:&[A-Za-z0-9=&._-]*)?$").find(raw?.trim() ?: "")?.groupValues?.get(1)?.lowercase()

/** Until the mesh directory gives stations their four key words, a key is shown as its first 16 hex digits in fours. */
internal fun keyShort(key: String) = key.take(16).chunked(4).joinToString(" ")

private fun findSeen(ctx: Context) = ctx.getSharedPreferences("test_features", 0).getBoolean("find_seen", false)
internal fun markFindSeen(ctx: Context) = ctx.getSharedPreferences("test_features", 0).edit().putBoolean("find_seen", true).apply()

internal fun reducedMotion(ctx: Context) =
    android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Hand-off 62: the Find button, top right of the home header. On first start it's filled, pulses and shows a tip until first used. */
@Composable
internal fun FindButton(open: () -> Unit) {
    val ctx = LocalContext.current
    var first by remember { mutableStateOf(!findSeen(ctx)) }
    val still = remember { reducedMotion(ctx) }
    val tap = { if (first) { markFindSeen(ctx); first = false }; open() }
    Column(horizontalAlignment = Alignment.End) {
        Box(contentAlignment = Alignment.Center) {
            if (first && !still) {
                val t = rememberInfiniteTransition(label = "find")
                for (k in 0..1) {
                    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), initialStartOffset = StartOffset(k * 800)), label = "ring$k")
                    Box(Modifier.matchParentSize().scale(1f + 0.45f * p, 1f + 0.9f * p)
                        .border(1.5.dp, Ink.accent.copy(alpha = (1f - p) * 0.8f), RoundedCornerShape(Tokens.Radius.control.dp)))
                }
            }
            Row(
                Modifier.heightIn(min = Tokens.Space.touchTarget.dp)
                    .background(if (first) Ink.accent else Ink.accent.copy(alpha = 0.08f), RoundedCornerShape(Tokens.Radius.control.dp))
                    .border(1.5.dp, Ink.accent, RoundedCornerShape(Tokens.Radius.control.dp))
                    .clickable(role = Role.Button, onClick = tap).padding(horizontal = 12.dp)
                    .semantics { contentDescription = "Find a station" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadarIcon(if (first) Ink.bg else Ink.accent, sweep = first && !still)
                Spacer(Modifier.width(8.dp))
                BasicText("Find", style = Tokens.Text.bodyStrong.style(if (first) Ink.bg else Ink.accent))
            }
        }
        if (first) BasicText("New: find more stations, or scan one from a friend's phone", Modifier.padding(top = 8.dp).widthIn(max = 200.dp), Tokens.Text.small.style(Ink.text))
    }
}

@Composable
private fun RadarIcon(color: androidx.compose.ui.graphics.Color, sweep: Boolean) {
    val a = if (sweep) rememberInfiniteTransition(label = "sweep").animateFloat(0f, 360f, infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "a").value else -1f
    Canvas(Modifier.size(18.dp)) {
        val w = size.width; val s = Stroke(1.5.dp.toPx())
        drawCircle(color, w * 0.48f, style = s)
        drawCircle(color, w * 0.26f, style = s)
        drawCircle(color, w * 0.08f)
        if (a >= 0f) drawArc(color.copy(alpha = 0.4f), a - 60f, 60f, true, Offset(w * 0.02f, w * 0.02f), androidx.compose.ui.geometry.Size(w * 0.96f, w * 0.96f))
    }
}

/**
 * Hand-off 62: Find a station. On the mesh lists the stations the engine finds while this is open (StationList; docs/station-directory.md), with the
 * station you're on under NOW. The design's most-listened-first order isn't used: a listener count would be the station's own word. Scan a code works now: a station code switches
 * station through the existing flow (the current one keeps playing until the new one is ready); a set code goes to Pass it on.
 * The scanner is the in-app camera (QrScan.kt), plain without the designed brackets.
 */
@Composable
fun FindStationScreen(state: BenchState, currentKey: String, join: (String) -> Unit, openPass: (PassLink) -> Unit, ownStation: () -> Unit, incoming: StationCode? = null, scanned: ((StationCode) -> Unit)? = null, back: () -> Unit) {
    Named(NameTag.FIND)
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { markFindSeen(ctx) }
    var tab by remember { mutableIntStateOf(0) }
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(12_000); waited = true }
    DisposableEffect(Unit) {
        org.beachsync.proto.PearsEngine.find(ctx, true)
        onDispose { org.beachsync.proto.PearsEngine.find(ctx, false) }
    }
    val onMesh = org.beachsync.proto.StationList.view
    val sent = onMesh?.stations.orEmpty(); val listed = sent.filter { !HiddenStations.has(it.key) }; val total = (onMesh?.total ?: 0) - (sent.size - listed.size)
    var held by remember { mutableStateOf<HeldStation?>(null) }   // held down: what can be done with it (question 18)
    var gone by remember { mutableStateOf<HidePlan.Hidden?>(null) }
    LaunchedEffect(gone) { if (gone != null) { delay(6000); gone = null } }
    var search by remember { mutableStateOf("") }
    var found by remember(incoming) { mutableStateOf(incoming) }   // a station code: from a link that opened the app, or scanned here
    var setCode by remember { mutableStateOf<PassLink?>(null) }
    var bad by remember { mutableStateOf(false) }
    // Stations listened to before (stations.txt in the music folder). Read in the background; read again once a switch has been written.
    var history by remember { mutableStateOf<List<StationEntry>>(emptyList()) }
    var sharing by remember { mutableStateOf<StationEntry?>(null) }
    val keet = rememberKeetChat(!state.counted)   // the station's Keet room (handoff-75 §2)
    LaunchedEffect(currentKey) {
        delay(400)
        history = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { StationHistory.load(ctx) }
    }
    // With the new scanner a wrong code is said there, and the camera stays on.
    fun scan() = QrScan.start({ scanned == null || ours(it) }) { raw ->
        if (raw != null && !Handover.open(ctx, raw, true)) {
            val code = StationCode.parse(raw)
            when {
                // Nothing is saved until the person says Listen (hand-off 91 §1).
                code != null -> if (scanned != null) scanned(code) else found = code
                PassLink.parse(raw) != null -> setCode = PassLink.parse(raw)
                else -> bad = true
            }
        }
    }
    // Find a station opens on the camera (hand-off 91 §3); closing it shows the stations listened to before.
    LaunchedEffect(Unit) { if (scanned != null && incoming == null) scan() }
    Box(Modifier.fillMaxSize().background(Ink.bg)) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(start = Tokens.Space.screenPaddingSide.dp, end = Tokens.Space.screenPaddingSide.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText("‹ Find a station", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = back).padding(vertical = 10.dp), Tokens.Text.screenTitle.style())
            Choice(listOf("On the mesh", "Scan a code"), tab, { tab = it; if (it == 1) scan() })
            if (tab == 0) {
                Card(NameTag.IN_FIND_A_STATION_ON_THE_MESH) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Radar(Modifier.size(84.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (listed.isNotEmpty()) {
                                BasicText(if (total == 1) "1 station on the mesh" else "$total stations on the mesh", style = Tokens.Text.bodyStrong.style())
                                BasicText(if (onMesh?.looking == true) "Still looking · new ones appear as they're found" else "New ones appear as they're found", style = Tokens.Text.small.style(Ink.textSecondary))
                            } else if (onMesh?.looking != false && !waited) {
                                BasicText("Looking on the mesh…", style = Tokens.Text.bodyStrong.style())
                                BasicText("Stations you follow show at once", style = Tokens.Text.small.style(Ink.textSecondary))
                            } else {
                                BasicText("No stations found yet", style = Tokens.Text.bodyStrong.style())
                                BasicText("It can take a minute on a new network. Or scan a station code from a friend's phone.", style = Tokens.Text.small.style(Ink.textSecondary))
                            }
                        }
                    }
                }
                BasicText("NOW", style = Tokens.Text.eyebrow.style())
                Row(
                    Modifier.fillMaxWidth().border(1.5.dp, Ink.accent, RoundedCornerShape(Tokens.Radius.card.dp)).background(Ink.accent.copy(alpha = 0.07f), RoundedCornerShape(Tokens.Radius.card.dp)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText(org.beachsync.proto.StationNames.of(currentKey) ?: listed.firstOrNull { it.key.equals(currentKey, true) }?.name ?: "Brocast Radio", style = Tokens.Text.bodyStrong.style(), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        // The station's nym once its hello has checked out (user, 25 Nov: every device shows it).
                        val stationNym = org.beachsync.proto.PearsEngine.view?.stations?.firstOrNull { it.key.equals(currentKey, true) }?.nym
                        BasicText(if (currentKey.isEmpty()) "From the server" else (stationNym?.let { "${nymCase(it)} · " } ?: "") + "Station code ${keyShort(currentKey)}", style = Tokens.Text.small.style(Ink.textSecondary))
                    }
                    BasicText("ON NOW", style = Tokens.Text.small.style(Ink.accent))
                }
                if (Waiting.ownStation) OwnStationRow(ownStation)
                KeetStationRow(keet, privacy = !state.counted)
                StationBlossomRow()
                val before = history.filter { !HiddenStations.has(it.key) }
                if (before.isNotEmpty()) {
                    // Newest first; the current station shows as "now" (hand-off 69). Listening time isn't recorded, so rows show the date only.
                    BasicText("LISTENED BEFORE · ${before.size}", style = Tokens.Text.eyebrow.style())
                    for (e in before) key(e.key) {
                        val here = e.key == currentKey
                        HistoryRow(e, here, openStation = {
                            if (!here) {
                                // Its relay (if its link had one) goes back to the engine's setting, as a scan would do.
                                ctx.getSharedPreferences("proto", android.content.Context.MODE_PRIVATE).edit().putString("relay", e.relay ?: "").apply()
                                join(e.key)
                            }
                        }, share = { sharing = e }, hold = if (here) null else ({ held = HeldStation(e.key, stationName(ctx, e.key), e.nym, null) }), remove = {
                            history = history.filter { it.key != e.key }
                            Thread { StationHistory.remove(ctx, e.key) }.start()
                        })
                    }
                }
                val others = listed.filter { !it.key.equals(currentKey, true) }
                if (others.isNotEmpty()) {
                    BasicText("ON THE MESH · ${others.size}", style = Tokens.Text.eyebrow.style())
                    if (others.size > SEARCH_FROM) androidx.compose.foundation.text.BasicTextField(
                        search, { search = it.take(40) },
                        Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).background(Ink.surface, RoundedCornerShape(Tokens.Radius.control.dp))
                            .border(Tokens.Stroke.control.dp, Ink.border, RoundedCornerShape(Tokens.Radius.control.dp)).padding(horizontal = 12.dp, vertical = 13.dp).semantics { contentDescription = "Search stations" },
                        singleLine = true, textStyle = Tokens.Text.body.style(), cursorBrush = androidx.compose.ui.graphics.SolidColor(Ink.accent),
                        decorationBox = { field -> Box { if (search.isEmpty()) BasicText("Search stations and tags", style = Tokens.Text.body.style(Ink.muted)); field() } },
                    )
                    val hits = others.filter { it.matches(search) }
                    if (hits.isEmpty()) {
                        BasicText("No station matches \"${search.trim()}\"", style = Tokens.Text.body.style(Ink.textSecondary))
                        PillButton("Clear search", false) { search = "" }
                    }
                    for (s in hits) key(s.key) { ListedRow(s, { held = HeldStation(s.key, s.name, s.nym, s.line) }) { join(s.key) } }
                }
                HiddenRows()
                BasicText("Hold a station to hide it. Every listing is signed by its station's key. Anyone can list a station; stations with the same name show different key words.", style = Tokens.Text.small.style(Ink.muted))
            } else {
                Card(NameTag.IN_FIND_A_STATION_SCAN_A_CODE) {
                    BasicText("Point the camera at a station code on a friend's phone.", style = Tokens.Text.body.style())
                    IconPillButton("Scan a code", true, { ScanIcon(Ink.onAccent, Modifier.size(20.dp)) }) { scan() }
                    if (bad) BasicText("That isn't a Brocast code", style = Tokens.Text.small.style(Ink.warn))
                }
            }
        }
        found?.let { code ->
            val key = code.key
            Sheet({ found = null }) {
                Named(NameTag.SHEET_FOUND)
                BasicText(if (key == currentKey) "You're on this station" else "A station", style = Tokens.Text.screenTitle.style())
                val known = listed.firstOrNull { it.key == key }
                if (known != null) {
                    BasicText(known.name, style = Tokens.Text.bodyStrong.style())
                    BasicText(nymCase(known.nym), style = Tokens.Text.valueSmall.style(Ink.accent))
                }
                BasicText("Station code", style = Tokens.Text.eyebrow.style())
                BasicText(keyShort(key), style = Tokens.Text.valueSmall.style(Ink.accent))
                BasicText(if (known != null) "Check these characters match the code on the other phone." else "Not found on the mesh's list: check these characters match the code on the other phone.", style = Tokens.Text.small.style(Ink.textSecondary))
                if (key != currentKey) PillButton("Listen now", true) {
                    // The code's relay goes to the engine's setting, so a fresh install can reach peers behind client isolation. A code without one doesn't
                    // keep the last station's: that would tell its relay about this station, and pass it on in this station's own code.
                    if (code.relay != null || !key.equals(currentKey, true)) ctx.getSharedPreferences("proto", android.content.Context.MODE_PRIVATE).edit().putString("relay", code.relay ?: "").apply()
                    found = null; join(key)
                }
            }
        }
        sharing?.let { e -> ShareQrSheet(e) { sharing = null } }
        held?.let { h ->
            Sheet({ held = null }) {
                Named(NameTag.SHEET_HIDE)
                BasicText(h.name, style = Tokens.Text.screenTitle.style())
                h.nym?.let { BasicText(nymCase(it), style = Tokens.Text.valueSmall.style(Ink.accent)) }
                if (h.line != null) BasicText(h.line, style = Tokens.Text.body.style())
                BasicText(HidePlan.WHAT, style = Tokens.Text.small.style(Ink.textSecondary))
                PillButton("Hide this station", true) { HiddenStations.hide(ctx, h.key, h.name); gone = HidePlan.Hidden(h.key, h.name); held = null }
                PillButton("Leave it", false) { held = null }
            }
        }
        gone?.let { g -> Box(Modifier.align(Alignment.BottomCenter)) { Toast("${g.name} is hidden", "Undo", { HiddenStations.show(ctx, g.key); gone = null }) } }
        setCode?.let { link ->
            Sheet({ setCode = null }) {
                Named(NameTag.SHEET_SET_CODE)
                BasicText("That's a code for one set, not a station.", style = Tokens.Text.bodyStrong.style())
                PillButton("Open it in Pass it on", true) { setCode = null; openPass(link) }
            }
        }
        KeetChatSheets(keet)
    }
}

private const val SEARCH_FROM = 8   // with more stations than this there's a search field

private class HeldStation(val key: String, val name: String, val nym: String?, val line: String?)

/** What was hidden, at the foot of the lists, each with a way back. */
@Composable
private fun HiddenRows() {
    val ctx = LocalContext.current; val all = HiddenStations.all
    var open by remember { mutableStateOf(false) }
    if (all.isEmpty()) return
    Card(NameTag.IN_FIND_A_STATION_HIDDEN_STATIONS) {
        NavRow(HidePlan.count(all.size), if (open) "Tap to close" else "Tap to see them, or bring one back") { open = !open }
        if (open) for (h in all) key(h.key) {
            Row(Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(h.name.ifBlank { "Station ${keyShort(h.key)}" }, Modifier.weight(1f), Tokens.Text.body.style(), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                BasicText("Show again", Modifier.clickable(role = Role.Button) { HiddenStations.show(ctx, h.key) }.padding(10.dp).semantics { contentDescription = "Show ${h.name} again" }, Tokens.Text.body.style(Ink.accent))
            }
        }
    }
}

/** One station on the mesh: tile in its colour, name, the key's words, its line and tags, and Listen. Tapped or held anywhere else, [more]. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ListedRow(s: org.beachsync.proto.ListedStation, more: () -> Unit, listen: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    val tint = s.rgb?.let { androidx.compose.ui.graphics.Color(0xFF000000.toInt() or it) } ?: Ink.textSecondary
    val words = s.nym.lowercase().split(' ').filter { it.isNotEmpty() }
    val cut = androidx.compose.ui.text.style.TextOverflow.Ellipsis
    Row(
        Modifier.fillMaxWidth().nameTag(NameTag.IN_FIND_A_STATION_ONE_LISTED).background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape).combinedClickable(onClickLabel = "More about it", onLongClickLabel = "Hide this station", onLongClick = more, onClick = more).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).background(tint.copy(alpha = 0.3f), RoundedCornerShape(Tokens.Radius.tile.dp)).border(Tokens.Stroke.card.dp, tint.copy(alpha = 0.7f), RoundedCornerShape(Tokens.Radius.tile.dp)), Alignment.Center) {
            BasicText(org.beachsync.proto.OwnStationPlan.initials(s.name), style = Tokens.Text.badge.style(Ink.text))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(s.name, style = Tokens.Text.bodyStrong.style(), maxLines = 1, overflow = cut)
            BasicText(words.joinToString(" · "), style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 11.sp), maxLines = 1, overflow = cut)
            if (s.line != null) BasicText(s.line, style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 2, overflow = cut)
            val last = if (!s.onAir) "off air" + (s.backAtS?.let { ", back " + java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it * 1000)) } ?: "") else s.tags.joinToString(" · ")
            if (last.isNotEmpty()) BasicText(last, style = Tokens.Text.small.style(Ink.muted), maxLines = 1, overflow = cut)
        }
        Box(
            Modifier.heightIn(min = Tokens.Space.touchTarget.dp).border(Tokens.Stroke.control.dp, Ink.accent, RoundedCornerShape(Tokens.Radius.control.dp))
                .clickable(role = Role.Button, onClick = listen).padding(horizontal = 14.dp).semantics { contentDescription = "Listen to ${s.name}" },
            Alignment.Center,
        ) { BasicText("Listen", style = Tokens.Text.bodyStrong.style(Ink.accent)) }
    }
}

/** One Listened-before row: tile, name, the four nym words, last listened, a 44 px QR button. Swipe left to remove, hold to hide it. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(e: StationEntry, here: Boolean, openStation: () -> Unit, share: () -> Unit, hold: (() -> Unit)?, remove: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    val tint = if (here) Ink.accent else Ink.textSecondary
    var dx by remember { mutableFloatStateOf(0f) }
    val limit = with(androidx.compose.ui.platform.LocalDensity.current) { 96.dp.toPx() }
    Row(
        Modifier.fillMaxWidth().offset { androidx.compose.ui.unit.IntOffset(dx.toInt(), 0) }
            .pointerInput(Unit) { detectHorizontalDragGestures(onDragEnd = { if (dx < -limit) remove() else dx = 0f }, onDragCancel = { dx = 0f }) { _, d -> dx = (dx + d).coerceAtMost(0f) } }
            .nameTag(NameTag.IN_FIND_A_STATION_ONE_BEFORE).background(Ink.surface, shape).border(if (here) Tokens.Stroke.emphasis.dp else Tokens.Stroke.card.dp, if (here) Ink.accent else Ink.border, shape)
            .combinedClickable(role = Role.Button, onLongClickLabel = "Hide this station", onLongClick = hold, onClick = openStation).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val name = stationNamed(e.key)
        val words = (e.nym ?: "").lowercase().split(' ').filter { it.isNotEmpty() }
        Box(Modifier.size(48.dp).background(tint.copy(alpha = 0.15f), RoundedCornerShape(Tokens.Radius.tile.dp)).border(Tokens.Stroke.card.dp, tint.copy(alpha = 0.4f), RoundedCornerShape(Tokens.Radius.tile.dp)), Alignment.Center) {
            BasicText(org.beachsync.proto.OwnStationPlan.initials(name), style = Tokens.Text.badge.style(tint))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(name, style = Tokens.Text.bodyStrong.style(), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (words.isNotEmpty()) BasicText(words.joinToString(" · "), style = Tokens.Text.valueSmall.style(tint).copy(fontSize = 11.sp), maxLines = 1)
            e.was.firstOrNull()?.let { w -> val ctx = LocalContext.current; remember(w.first) { StationHistory.nym(ctx, w.first) }?.let { BasicText("was ${nymCase(it)}", style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1) } }
            BasicText(if (here) "now" else "last " + StationHistory.lastWords(e.last).removePrefix("last "), style = Tokens.Text.small.style(Ink.muted))
        }
        Box(
            Modifier.size(Tokens.Space.touchTarget.dp).border(Tokens.Stroke.control.dp, Ink.border, RoundedCornerShape(Tokens.Radius.control.dp))
                .clickable(role = Role.Button, onClick = share).semantics { contentDescription = "Show QR code" },
            Alignment.Center,
        ) { QrGlyph(Ink.text) }
    }
}

/** A small QR-like mark: three finder squares and a few dots. */
@Composable
private fun QrGlyph(color: androidx.compose.ui.graphics.Color) {
    Canvas(Modifier.size(20.dp)) {
        val u = size.width / 5f; val st = Stroke(1.5.dp.toPx())
        for ((x, y) in listOf(0f to 0f, 3f to 0f, 0f to 3f)) drawRect(color, Offset(x * u + st.width / 2, y * u + st.width / 2), androidx.compose.ui.geometry.Size(2 * u - st.width, 2 * u - st.width), style = st)
        for ((x, y) in listOf(3f to 3f, 4f to 4f, 3f to 4f)) drawRect(color, Offset(x * u, y * u), androidx.compose.ui.geometry.Size(u, u))
    }
}

/** The share sheet (hand-off 69): a white sheet with a black code, 250 dp, 4-module quiet zone, error correction Q. Screen brightness goes to full while it is open. */
@Composable
internal fun ShareQrSheet(e: StationEntry, close: () -> Unit) {
    Named(NameTag.SHEET_STATION_CODE)
    val ctx = LocalContext.current
    val ink = androidx.compose.ui.graphics.Color.Black
    val dim = ink.copy(alpha = 0.6f)
    androidx.compose.runtime.DisposableEffect(Unit) {
        val w = (ctx as? android.app.Activity)?.window
        val before = w?.attributes?.screenBrightness ?: -1f
        w?.attributes = w?.attributes?.also { it.screenBrightness = 1f }
        onDispose { w?.attributes = w?.attributes?.also { it.screenBrightness = before } }
    }
    Sheet(close, container = androidx.compose.ui.graphics.Color.White) {
        val name = stationNamed(e.key)
        val words = (e.nym ?: "").lowercase().split(' ').filter { it.isNotEmpty() }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Ink.accent.copy(alpha = 0.25f), RoundedCornerShape(Tokens.Radius.tile.dp)), Alignment.Center) {
                BasicText(org.beachsync.proto.OwnStationPlan.initials(name), style = Tokens.Text.badge.style(ink))
            }
            Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(name, style = Tokens.Text.screenTitle.style(ink))
                if (words.isNotEmpty()) BasicText(words.joinToString(" · "), style = Tokens.Text.valueSmall.style(dim))
            }
        }
        val qr = remember(e.link) { qrBitmap(e.link) }
        if (qr != null) Box(Modifier.fillMaxWidth(), Alignment.Center) { androidx.compose.foundation.Image(qr.asImageBitmap(), "QR code for this station", Modifier.size(250.dp), filterQuality = androidx.compose.ui.graphics.FilterQuality.None) }
        BasicText("Includes the station's relay · works on any Wi-Fi", Modifier.fillMaxWidth(), Tokens.Text.body.style(dim).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
            Box(Modifier.weight(1f).heightIn(min = 52.dp).border(Tokens.Stroke.control.dp, dim, pill).clickable(role = Role.Button) {
                clip.setText(androidx.compose.ui.text.AnnotatedString(e.link)); android.widget.Toast.makeText(ctx, "Link copied", android.widget.Toast.LENGTH_SHORT).show()
            }, Alignment.Center) { BasicText("Copy link", style = Tokens.Text.bodyStrong.style(ink)) }
            Box(Modifier.weight(1.4f).heightIn(min = 52.dp).background(ink, pill).clickable(role = Role.Button) {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, e.link)
                ctx.startActivity(android.content.Intent.createChooser(send, "Share station").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }, Alignment.Center) { BasicText("Share", style = Tokens.Text.bodyStrong.style(androidx.compose.ui.graphics.Color.White)) }
        }
        BasicText("Screen brightness goes to full while this is open", Modifier.fillMaxWidth(), Tokens.Text.small.style(dim).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
    }
}

/** A QR code of [text] as a black-on-white bitmap (ZXing core only, no Google services), with the quiet border scanners need. */
internal fun qrBitmap(text: String): android.graphics.Bitmap? = runCatching {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.MARGIN to 4, com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.Q))
    val px = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    android.graphics.Bitmap.createBitmap(px, m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888)
}.getOrNull()

@Composable
private fun Radar(modifier: Modifier) {
    val a by rememberInfiniteTransition(label = "radar").animateFloat(0f, 360f, infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "a")
    val still = reducedMotion(LocalContext.current)
    Canvas(modifier) {
        val w = size.width; val s = Stroke(1.dp.toPx())
        for (r in listOf(0.48f, 0.32f, 0.16f)) drawCircle(Ink.border, w * r, style = s)
        drawCircle(Ink.accent, w * 0.03f)
        if (!still) drawArc(Ink.accent.copy(alpha = 0.25f), a - 50f, 50f, true, Offset(w * 0.02f, w * 0.02f), androidx.compose.ui.geometry.Size(w * 0.96f, w * 0.96f))
    }
}

/**
 * The station page's Blossom line (h73 §9), from the signed catalog: "Blossom · 2 servers · CC BY 4.0 · attribution", or "not used" when the
 * station hasn't marked its audio as freely distributable. Privacy mode adds that this phone doesn't use them.
 */
@Composable
internal fun StationBlossomRow() {
    val b = org.beachsync.proto.PearsEngine.stationBlossom ?: return
    val privacy = org.beachsync.proto.PearsEngine.privacy
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (!b.free || b.servers.isEmpty()) {
            BasicText("Blossom · not used", style = Tokens.Text.small.style(Ink.textSecondary))
            if (!b.free) BasicText("This station hasn't marked its audio as freely distributable.", style = Tokens.Text.small.style(Ink.muted))
            return@Column
        }
        val n = b.servers.size
        BasicText(listOfNotNull("Blossom", "$n server${if (n == 1) "" else "s"}", org.beachsync.proto.licenceName(b.licence), b.attribution).joinToString(" · "), style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        BasicText(b.servers.joinToString("  "), style = Tokens.Text.small.style(Ink.muted).copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (privacy) BasicText("In Privacy mode, Brocast doesn't use Blossom servers: a server is a third party that would see this phone's internet address and which set it fetched.", style = Tokens.Text.small.style(Ink.muted))
    }
}
