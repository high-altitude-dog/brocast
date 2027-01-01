package org.beachsync.proto.ui.look

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import org.beachsync.proto.ui.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* Share, Find a station, and Data and sharing in the new look (hand-off 102 §5 and §6). Share is the station's link and Bring someone in as one page. */

// -- Share --

private val STATION_KEY = Regex("^[0-9a-f]{64}$")

/** Over whichever page asked for it. The web link opens for anyone; the station's own code is for a phone that has Brocast, and carries the station's relay. */
@Composable
internal fun LookShare(state: BenchState, actions: BenchActions, close: () -> Unit) {
    Named(NameTag.SHARE_V3)
    val ctx = LocalContext.current; val clip = LocalClipboardManager.current
    BackHandler(onBack = close)
    val l = rememberListening(state, actions)
    val key = state.stationKey.trim().lowercase(); val joined = STATION_KEY.matches(key)
    val relay = remember { ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).getString("relay", "")?.takeIf { STATION_KEY.matches(it) } }
    val web = remember(key, PearsEngine.view != null) { webPlayerLink(ctx, key) }
    val own = StationEntry(key, relay, null, "", "").link
    LaunchedEffect(Unit) { EventStore.load(ctx) }
    var events by remember { mutableStateOf(false) }; if (events) { EventPages(key, l.lib?.colour?.hex) { events = false }; return }
    var forApp by remember { mutableStateOf(false) }; var full by remember { mutableStateOf(false) }
    val link = if (web != null && !forApp) web else own; val open = web != null && !forApp
    val station = org.beachsync.proto.ui.stationNamed(key, l.mesh?.stations?.size)
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
        if (full) { FullCode(link, station) { full = false }; return@Box }
        LookPage("Share", close, lead = when { !joined -> "Join a station first, and its code shows here."; open -> "Anyone who opens this hears what you hear, at the same moment. No app needed."; else -> "Anyone with Brocast who scans this hears what you hear, at the same moment." }, foot = if (!joined) null else ({
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                LookButton("Copy the link", small = true) { clip.setText(AnnotatedString(link)); Toast.makeText(ctx, "Link copied", Toast.LENGTH_SHORT).show() }
                LookButton("Send it", Btn.TEXT, small = true) { send(ctx, if (open) shareText(station, link) else link) }
                LookButton("Full screen", Btn.TEXT, small = true) { full = true }
            }
        })) {
            if (joined) {
                if (web != null) LookWords(listOf("Any phone", "Has Brocast"), if (forApp) 1 else 0) { forApp = it == 1 }
                Code(link, "Code for $station. Tap for full screen", Modifier.size(228.dp).align(Alignment.CenterHorizontally).clickable(role = Role.Button) { full = true })
                Gap(16.dp)
                FitTitle(station, 26f, small = 22f)
                l.playing?.first?.takeIf { l.silentS <= 0 }?.let { now ->
                    val who = l.lib?.artistOf(now.id); val flag = who?.second?.firstOrNull()
                    Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { BasicText("On now: " + setName(now.title, now.artist.ifEmpty { who?.first.orEmpty() }), Modifier.weight(1f, false), textStyle); if (flag != null) FlagRect(flag, 18.dp, 13.5.dp) }
                }
                Gap(10.dp)
                if (open) { LookRow("With Brocast", "Opens on this station straight away"); LookRow("Without it", "Plays in the browser, in step") }
                else LookRow("On any Wi-Fi", if (relay != null) "The code also says how to reach the station where phones can't see each other" else "Their phone finds the station by itself")
                LookRow(EventPlan.entry(EventStore.all.isNotEmpty(), false), EventPlan.WHAT) { events = true }
            }
            LookRow("Send the app itself", "Phone to phone, no internet needed") { if (!AppFile.send(ctx)) Toast.makeText(ctx, "This install of Brocast can't be sent", Toast.LENGTH_SHORT).show() }
        }
    }
}

private fun send(ctx: Context, text: String) = ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Send it").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

/** The code as large as the phone, on white, with the screen at its brightest until it's closed. */
@Composable
private fun FullCode(link: String, station: String, close: () -> Unit) {
    Named(NameTag.SHARE_CODE_V3)
    val ctx = LocalContext.current
    BackHandler(onBack = close)
    DisposableEffect(Unit) {
        val w = (ctx as? android.app.Activity)?.window; val before = w?.attributes?.screenBrightness ?: -1f
        w?.attributes = w?.attributes?.also { it.screenBrightness = 1f }
        onDispose { w?.attributes = w?.attributes?.also { it.screenBrightness = before } }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.White).clickable(role = Role.Button, onClickLabel = "close", onClick = close).safeDrawingPadding(), Alignment.Center) {
        val side = minOf(maxWidth, maxHeight - 120.dp)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Code(link, "Code for $station", Modifier.size(side))
            BasicText(station, style = large(L.title, 24f, Color.Black).copy(textAlign = TextAlign.Center))
            BasicText("Tap to close", Modifier.padding(top = 6.dp), whatStyle.copy(color = Color.Black.copy(alpha = 0.6f)))
        }
    }
}

// -- Find a station --

@Composable
internal fun LookFind(state: BenchState, actions: BenchActions, join: (String) -> Unit, openPass: (PassLink) -> Unit, ownStation: () -> Unit, incoming: StationCode?, scanned: (StationCode) -> Unit, back: () -> Unit) {
    Named(NameTag.FIND_V3)
    val ctx = LocalContext.current; val l = rememberListening(state, actions); val key = state.stationKey.trim().lowercase()
    LaunchedEffect(Unit) { markFindSeen(ctx) }
    LaunchedEffect(incoming) { incoming?.let(scanned) }
    var waited by remember { mutableStateOf(false) }; LaunchedEffect(Unit) { delay(12_000); waited = true }
    DisposableEffect(Unit) { PearsEngine.find(ctx, true); onDispose { PearsEngine.find(ctx, false) } }
    val mesh = StationList.view; val sent = mesh?.stations.orEmpty(); val listed = sent.filter { !HiddenStations.has(it.key) }; val total = (mesh?.total ?: 0) - (sent.size - listed.size)
    var gone by remember { mutableStateOf<HidePlan.Hidden?>(null) }; LaunchedEffect(gone) { if (gone != null) { delay(6000); gone = null } }
    var past by remember { mutableStateOf<List<StationEntry>>(emptyList()) }
    LaunchedEffect(key) { delay(400); past = withContext(Dispatchers.IO) { StationHistory.load(ctx) } }
    var search by remember { mutableStateOf("") }; var open by remember { mutableStateOf<String?>(null) }; var showing by remember { mutableStateOf<StationEntry?>(null) }
    val keet = rememberKeetChat(!state.counted)
    fun scan() = QrScan.start(::ours) { raw -> takeCode(ctx, raw, scanned, openPass) }
    fun hide(k: String, name: String) { HiddenStations.hide(ctx, k, name); gone = HidePlan.Hidden(k, name); open = null }
    // Its relay (if its link had one) goes back to the engine's setting, as a scan would do.
    fun again(e: StationEntry) { ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).edit().putString("relay", e.relay ?: "").apply(); join(e.key) }
    val before = past.filter { it.key != key && !HiddenStations.has(it.key) }; val others = listed.filter { o -> !o.key.equals(key, true) && before.none { it.key == o.key } }
    val q = search.trim().lowercase()
    val beforeHits = before.filter { e -> q.isEmpty() || (e.nym ?: "").lowercase().contains(q) || listed.any { it.key == e.key && it.matches(q) } }; val otherHits = others.filter { it.matches(search) }
    LookPage("Find a station", back, foot = { LookButton("Scan a friend's code") { scan() } }, over = {
        showing?.let { e -> ShareQrSheet(e) { showing = null } }; KeetChatSheets(keet)
        gone?.let { g -> Box(Modifier.align(Alignment.BottomCenter)) { org.beachsync.proto.ui.Toast("${g.name} is hidden", "Undo", { HiddenStations.show(ctx, g.key); gone = null }) } }
    }) {
        if (before.size + others.size > 5) SearchLine(search) { search = it }
        if (STATION_KEY.matches(key) && q.isEmpty()) {
            val here = listed.firstOrNull { it.key.equals(key, true) }; val nym = l.mesh?.stations?.firstOrNull { it.key.equals(key, true) }?.nym ?: past.firstOrNull { it.key == key }?.nym ?: here?.nym
            val now = l.playing?.first?.takeIf { l.silentS <= 0 }; val n = l.mesh?.others?.plus(1) ?: 0
            LookRow(org.beachsync.proto.StationNames.of(key) ?: here?.name ?: nym?.let(::nymCase) ?: PearsEngine.STATION_NAME, listOfNotNull(now?.let { setName(it.title, it.artist) }, if (n > 1) "$n listening" else null).joinToString(" · ").ifEmpty { here?.line }, word = "you're here", wordTint = Ink.accent,
                lead = { Box(Modifier.size(44.dp).border(2.dp, Ink.accent, CircleShape), Alignment.Center) { NymAvatar(nym, 36.dp) } }) { open = if (open == key) null else key }
            if (open == key) About(key, null, keet, state)
        }
        if (beforeHits.isNotEmpty()) LookGroup("You've listened before")
        for (e in beforeHits) key(e.key) {
            val on = listed.firstOrNull { it.key == e.key }
            StationRow(e.nym, org.beachsync.proto.ui.stationNamed(e.key), if (on != null) airSaid(on) else "Last heard ${StationHistory.lastWords(e.last).removePrefix("last ")}", on?.onAir != false, open == e.key, { open = if (open == e.key) null else e.key }) { again(e) }
            if (open == e.key) {
                e.was.firstOrNull()?.let { w -> remember(w.first) { StationHistory.nym(ctx, w.first) }?.let { BasicText("It was called ${nymCase(it)} before.", Modifier.padding(start = 56.dp), whatStyle) } }
                Row(Modifier.padding(start = 48.dp), Arrangement.spacedBy(6.dp)) {
                    LookButton("Its code", Btn.TEXT, small = true) { showing = e }
                    LookButton("Forget it", Btn.TEXT, small = true) { past = past.filter { it.key != e.key }; open = null; Thread { StationHistory.remove(ctx, e.key) }.start() }
                    LookButton("Hide it", Btn.TEXT, small = true) { hide(e.key, org.beachsync.proto.ui.stationName(ctx, e.key)) }
                }
            }
        }
        if (otherHits.isNotEmpty()) LookCount("${if (q.isEmpty()) maxOf(others.size, total - (listed.size - others.size)) else otherHits.size}", if (q.isEmpty()) "more on the air now" else "found")
        for (s in otherHits) key(s.key) {
            StationRow(s.nym, s.name, listOfNotNull(airSaid(s), s.line ?: s.tags.joinToString(", ").ifEmpty { null }).joinToString(" · "), s.onAir, open == s.key, { open = if (open == s.key) null else s.key }) { join(s.key) }
            if (open == s.key) { About(s.key, s, keet, state); Row(Modifier.padding(start = 48.dp)) { LookButton("Hide it", Btn.TEXT, small = true) { hide(s.key, s.name) } } }
        }
        if (q.isNotEmpty() && beforeHits.isEmpty() && otherHits.isEmpty()) { LookText("No station matches “${search.trim()}”."); LookButton("Clear", Btn.TEXT, small = true) { search = "" } }
        Gap(14.dp)
        val none = q.isEmpty() && listed.isEmpty() && before.isEmpty() && waited
        if (none) { BasicText("Nobody yet", style = large(L.head, 27f)); Gap(4.dp) }
        if (q.isEmpty()) BasicText(when {
            listed.isNotEmpty() -> if (mesh?.looking == true) "Still looking. New ones appear by themselves." else "New ones appear by themselves."
            mesh?.looking != false && !waited -> "Looking for stations. The ones you follow show at once."
            else -> "No other station found. It can take a minute on a new network; a friend's code is quicker."
        }, style = if (none) textStyle else whatStyle)
        Gap(10.dp)
        if (Waiting.ownStation) OwnRow(ownStation)
        if (HiddenStations.all.isNotEmpty()) {
            var see by remember { mutableStateOf(false) }
            LookFold(HidePlan.count(HiddenStations.all.size), open = see, set = { see = it }) {
                for (h in HiddenStations.all) key(h.key) { LookRow(h.name.ifBlank { "Station ${keyShort(h.key)}" }, word = "show again", wordTint = Ink.accent, onClick = { HiddenStations.show(ctx, h.key) }) }
            }
        }
        var who by remember { mutableStateOf(false) }
        LookFold("How do I know who runs one?", open = who, set = { who = it }) { LookText("Every station signs its own entry with a key nobody else has, and its name comes from that key. Anyone can start a station, so two can choose the same title: the name under it tells them apart. To be sure, scan the code from someone you trust.") }
    }
}

private fun airSaid(s: ListedStation) = if (s.onAir) "On air" else "Off air" + (s.backAtS?.let { ", back " + SimpleDateFormat("EEEE HH:mm", Locale.getDefault()).format(Date(it * 1000)) } ?: "")

/** The line opens what's known of it; the word at its end is a button of its own. */
@Composable
private fun StationRow(nym: String?, name: String, what: String, onAir: Boolean, opened: Boolean, open: () -> Unit, listen: () -> Unit) = LookRow(name, what, lead = { Face(nym, size = 44.dp) }, whatLines = if (opened) 6 else 2, end = {
    if (onAir) Box(Modifier.clickable(role = Role.Button, onClick = listen).heightIn(min = 48.dp).padding(horizontal = 6.dp).semantics { contentDescription = "Listen to $name" }, Alignment.Center) { BasicText("listen", style = endStyle.copy(color = Ink.accent)) }
    else BasicText("off", Modifier.padding(horizontal = 6.dp), endStyle.copy(color = Ink.muted))
}, onClick = open)

/** What's known of a station: its code, its chat and, for the one you're on, its backup servers and licence. */
@Composable
private fun About(key: String, s: ListedStation?, keet: KeetChat, state: BenchState) = Column(Modifier.padding(start = 56.dp)) {
    val ctx = LocalContext.current; val privacy = !state.counted
    if (s != null) { if (!s.nym.equals(s.name, true)) LookRow(nymCase(s.nym), "The name its key gives it"); if (s.tags.isNotEmpty() && s.line != null) LookRow("Tags", s.tags.joinToString(", ")) }
    LookRow("Its code starts", figure = keyShort(key))
    if (s != null) return@Column
    if (readable) LookRow("Its chat", "Read it here", onClick = { openChat(ctx, keet, privacy) })
    else LookRow("Its chat", if (PearsEngine.chat == null) "No chat room yet" else if (privacy) "Off in Privacy mode" else "Opens in Keet, a separate app", dim = privacy, onClick = if (privacy) null else ({ openChat(ctx, keet, false) }))
    PearsEngine.stationBlossom?.let { b ->
        if (b.free && b.servers.isNotEmpty()) LookRow("Backup servers", b.servers.joinToString(", ") + listOfNotNull(licenceName(b.licence), b.attribution).joinToString(", ").let { if (it.isEmpty()) "" else ". The music is free to share: $it" }, word = "${b.servers.size}")
        else LookRow("Backup servers", if (!b.free) "Not used: the station hasn't marked its music as free to share" else "It names none", word = "none", wordTint = Ink.muted)
    }
}

/** The way in, or the draft left half-way, or the station. */
@Composable
private fun OwnRow(open: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { OwnStation.load(ctx) } }
    val sets = OwnStation.sets.filter { it.step != OwnStation.Step.FAILED }; val ready = sets.count { it.step == OwnStation.Step.READY || it.made }; val name = OwnStation.name.ifBlank { null }
    if (OwnStation.published) LookRow("Your station", name ?: "Brought back from its words", word = if (OwnStation.engine?.let { it.leading && !it.off } == true) "on air" else null, wordTint = Ink.accent, onClick = open)
    else if (sets.isNotEmpty()) LookRow("Your station", (name?.let { "$it, a" } ?: "A") + " draft: $ready of ${sets.size} ready, not published", word = "go on", wordTint = Ink.accent, onClick = open)
    else LookRow("Your own station", "Play your sets to anyone, from this phone", onClick = open)
}

@Composable
private fun SearchLine(now: String, set: (String) -> Unit) = BasicTextField(now, { set(it.take(40)) }, Modifier.fillMaxWidth().drawBehind { drawLine(Ink.faint, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }.heightIn(min = 48.dp).padding(vertical = 13.dp).semantics { contentDescription = "Search stations" },
    singleLine = true, textStyle = nameStyle, cursorBrush = SolidColor(Ink.accent), decorationBox = { field -> Box { if (now.isEmpty()) BasicText("Search names and tags", style = nameStyle.copy(color = Ink.muted), maxLines = 1, overflow = TextOverflow.Ellipsis); field() } })

// -- Data and sharing --

/** What Brocast has fetched and passed on, and what it may use. Only what is counted or does something: the profiles and sliders come back when the engine has them. */
@Composable
internal fun LookData(swarm: () -> Unit, back: () -> Unit) {
    Named(NameTag.DATA_V3)
    val ctx = LocalContext.current
    rememberTick(1000L).value
    val v = PearsEngine.view; var chat by remember { mutableStateOf(false) }; val privacy = PearsEngine.privacy
    LookPage("Data and sharing", back, over = { if (chat) KeetAboutSheet { chat = false } }) {
        BasicText(when { v == null -> "Not connected"; v.near -> "Sharing on this Wi-Fi"; v.sharing -> "Passing music on"; else -> "Only receiving" }, style = large(L.title, 30f)); Gap(6.dp)
        LookText(when {
            v == null -> "Brocast fetches and passes on music while it's connected to a station. What's on this phone plays without it."
            v.near -> "The music comes over mobile data here, so Brocast fetches the next 2 hours only. The phones on this Wi-Fi fetch it once between them and pass it on to each other. Nothing goes to anybody else."
            v.sharing -> "You're on Wi-Fi, so this phone gets its music from others and passes it on."
            else -> "You're on mobile data, or on Wi-Fi your phone counts as mobile data. Brocast keeps the next 2 hours of music here and leaves the rest for Wi-Fi. Nothing goes out."
        })
        if (v != null) {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(32.dp)) {
                for ((n, w) in listOf(v.downBytes to "came in", v.upBytes to "passed on")) Column(Modifier.semantics(mergeDescendants = true) {}) { BasicText(LookPlan.megabytes(n), style = large(L.count, 34f)); BasicText(w, style = whatStyle) }
            }
            v.moments?.let { BasicText("Since Brocast started at ${clockAt(it.startedMs)}.", Modifier.padding(top = 4.dp), whatStyle) }
            val from = cameFrom(v.from, PearsEngine.blossom?.bytes ?: 0L); val all = from.sumOf { it.second }
            if (all > 0) { LookGroup("Where it came from"); for ((c, n) in from) LookRow(c.word.replaceFirstChar { it.uppercase() }, min = 40.dp, dim = n == 0L, figure = if (n == 0L) "none" else "${LookPlan.megabytes(n)}  ${percent(n, all)} %") }
            Gap(12.dp)
            LookRow("Connections", if (v.peers.isEmpty()) "Nobody yet" else "Listeners and the station", figure = "${v.peers.size}", onClick = swarm)
        } else Gap(12.dp)
        var on by remember { mutableStateOf(BlossomHttp.useServers(ctx)) }
        if (privacy) LookRow("Use backup servers", "Off in Privacy mode: a server would see this phone's address", dim = true, word = "off", wordTint = Ink.muted)
        else LookSwitch("Use backup servers", "When neither the station nor a listener can be reached. They see this phone's address and which set it fetched. Counts as your mobile data when you're on it", on) { on = it; PearsEngine.setUseBlossom(ctx, it) }
        LookRow("Pass music on over mobile data", "Never. Brocast doesn't use your allowance for other people", word = "off", wordTint = Ink.muted, dim = true)
        LookRow("How a station's chat works", "It opens in Keet, a separate app") { chat = true }
        Gap(14.dp)
        BasicText("None of this changes the timing.", style = whatStyle)
    }
}
