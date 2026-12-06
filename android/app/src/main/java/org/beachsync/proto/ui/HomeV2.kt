package org.beachsync.proto.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.beachsync.proto.ClockMode
import org.beachsync.proto.FlowTime
import org.beachsync.proto.GpsTime
import org.beachsync.proto.LibraryItem
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.MeshView
import org.beachsync.proto.Sat
import org.beachsync.proto.Session
import org.beachsync.proto.aheadSeconds
import org.beachsync.proto.editionAt
import org.beachsync.proto.fmtDuration
import org.beachsync.proto.playingAt
import org.beachsync.proto.shownAt
import org.beachsync.proto.silentForSeconds
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Home, redesigned (design/handoff-84.md, 6 Dec). The default Home; Settings › Screen › New home screen off brings back NowPlaying.kt,
 * which stays untouched. Like NowPlaying it only reads state the timing code already publishes, on the UI thread, once a second.
 */

private val LOCAL_HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val LOCAL_SS = DateTimeFormatter.ofPattern(":ss", Locale.ROOT)
private val GMT_LINE = DateTimeFormatter.ofPattern("HH:mm:ss 'GMT · 'd MMM", Locale.UK).withZone(ZoneId.of("UTC"))

@Composable
fun HomeV2(state: BenchState, actions: BenchActions, openLog: () -> Unit, openNudge: () -> Unit, openBench: () -> Unit, openSettings: () -> Unit, openSignals: () -> Unit, openCalibration: () -> Unit, openSatellites: () -> Unit, openStereo: () -> Unit, openArtist: () -> Unit, openSwarm: () -> Unit, openBuffer: () -> Unit, openKept: () -> Unit = {}, openWhere: (String) -> Unit = {}, openFind: () -> Unit = {}, openVisual: () -> Unit = {}, openSetList: () -> Unit = {}) {
    val boot by rememberSecondTick()
    val s = state.session
    val listen = { if (s == null) { state.stream = true; actions.listen() } else actions.startOrStop() }
    val lockedByDownload = s == null && !org.beachsync.proto.PearsEngine.running && (state.library?.let { l -> playingAt(l.editions, l.dMs, System.currentTimeMillis() * 1_000_000L)?.let { !l.file(it.first.id).exists() } } ?: false)
    val out = actions.output()
    val cal = actions.savedCalibration(out) ?: actions.tableCalibration(out)
    val lagUncNs = cal.plusMinusMs * 1e6
    val lib = state.library
    val utcNow = FlowTime.fit()?.utcAt(boot) ?: (System.currentTimeMillis() * 1_000_000L)
    val silentS = lib?.let { silentForSeconds(it.editions, it.dMs, utcNow) } ?: 0L
    val playing = lib?.let { shownAt(it.editions, it.dMs, utcNow) }
    val dueMissing = playing != null && !lib.file(playing.first.id).exists()
    val ahead = lib?.let { l -> editionAt(l.editions, utcNow - l.dMs * 1_000_000L)?.let { ed -> playing?.let { aheadSeconds(ed, it.first, it.second) { item -> l.file(item.id).exists() } } } }
    val everythingHere = lib != null && playing != null && !dueMissing && ahead == null
    val chUi = rememberChannelUi()
    val seam = rememberSeam(lib, s != null)
    var shareOpen by remember { mutableStateOf(false) }
    var qrLink by remember { mutableStateOf<String?>(null) }
    val keet = rememberKeetChat()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var meshY by remember { mutableFloatStateOf(-1f) }
    var reactY by remember { mutableFloatStateOf(-1f) }
    val mesh = org.beachsync.proto.PearsEngine.view
    // The sync error as the old Sync card's headline gave it: this run's, or what playing now would give.
    val fit = FlowTime.fit()
    val hearNs = s?.syncErrorNs(boot, lagUncNs) ?: fit?.errAt(boot)?.let { sqrt(it * it + lagUncNs * lagUncNs) } ?: Double.NaN
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().verticalScroll(scroll)
                .padding(top = 8.dp, start = 14.dp, end = 14.dp, bottom = Tokens.Space.screenPaddingBottom.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 1. Top bar, unchanged.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // No Archive box here: it opened nothing; Kept is reached from the Kept chip and Settings › Archive.
                    for (icon in listOf(HeaderIcon.SETTINGS, HeaderIcon.TIME, HeaderIcon.CALIBRATION))
                        IconBox(icon, when (icon) { HeaderIcon.SETTINGS -> openSettings; HeaderIcon.TIME -> openSignals; HeaderIcon.CALIBRATION -> openCalibration; else -> null })
                    ShareIconButton { shareOpen = true }
                }
                Spacer(Modifier.weight(1f))
                FindButton(openFind)
            }
            // 2. Station line.
            StationLineV2(mesh, openSwarm, openBench)
            // Notices that come and go, as on the previous Home.
            mesh?.moments?.takeIf { !it.firstMusicDone }?.let { FirstListenCard(it, openSwarm) }
            Regex("Taking back your music: (\\d+) of (\\d+) files").find(lib?.status.orEmpty())?.let { TakingBackCard(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
            if (state.musicNotice) MusicNoticeCard({ actions.dismissMusicNotice(); state.musicChoiceOpen = true }, actions::dismissMusicNotice)
            if (state.headphonesNameOffer && out.icon.bluetooth && !out.named) HeadphonesNameCard(actions::askHeadphonesName, actions::notNowHeadphonesName)
            // First run: nothing to play yet, so point at Find (user, 6 Dec). Hidden once there's a station or a library, or once dismissed.
            if (!ScreenPrefs.findHelpDismissed && state.stationKey.isEmpty() && (lib == null || lib.totalSets == 0)) FindHelpCard(openFind)
            // The dock first (user, 6 Dec: a new user taps the top first), then the beat counter the previous Home had.
            EnterDock(seam, lib, playing, s != null, lockedByDownload, dueMissing, hearNs, listen, openVisual)
            BeatCounter(state, openBuffer)
            // 3. Now playing, compact.
            NowPlayingCompact(state, lib, playing?.first, silentS, chUi, out.kind == org.beachsync.proto.OutputKind.HEADPHONES, openArtist, openKept, openSetList, s)
            // 4. Time and sky.
            TimeSkyCard(s?.gps ?: state.idleGps, state.satellites, boot, hearNs, openSignals, openSatellites)
            // 6. Glance row.
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val m = meshGlance(mesh)
                GlanceTile("MESH", m.first, m.second, Modifier.weight(1f), mono = true, valueTint = Ink.cyan) {
                    if (meshY >= 0f) scope.launch { scroll.animateScrollTo(meshY.toInt()) } else openSwarm()
                }
                val keptS = lib?.editions?.flatMap { it.items }?.distinctBy { it.id }?.filter { lib.file(it.id).exists() }?.sumOf { it.seconds } ?: 0L
                GlanceTile("AHEAD", aheadGlance(lib != null && playing != null, everythingHere, ahead), if (everythingHere) "${keptS / 3600} h kept" else if (dueMissing) "arriving" else "downloading", Modifier.weight(1f), mono = true, onClick = openBuffer)
                val reacts = mesh?.reactCounts
                val top = reacts?.indices?.filter { EMOJI[it].isNotEmpty() }?.maxByOrNull { reacts[it] } ?: 0
                GlanceTile("REACT", if (reacts == null) "—" else "${EMOJI[top]} ${reacts.sum()}", if (reacts == null) "no mesh" else "last min", Modifier.weight(1f)) {
                    if (reactY >= 0f) scope.launch { scroll.animateScrollTo(reactY.toInt()) }
                }
            }
            // 7. Last event (or the running-order news that replaces it).
            val news = OrderNews.upcoming
            val off = OrderNews.calledOff
            when {
                news != null && lib != null -> OrderChangeCard(lib, news, utcNow, openLog)
                off != null && lib != null -> CalledOffCard(off.first, lib.dMs)
                else -> EventRow(state.eventLog, 1000L, openLog)
            }
            // Below the fold: React with Chat (h77), Mesh card, Sync detail, Ahead.
            mesh?.let {
                Box(Modifier.onGloballyPositioned { c -> reactY = c.positionInParent().y }) { ReactionTray(it, lib, chat = { KeetChatChip(keet, privacy = !state.counted) }, hideZeroCounts = true) }
                Box(Modifier.onGloballyPositioned { c -> meshY = c.positionInParent().y }) { MeshCard(it, openSwarm, lib?.editions?.lastOrNull()?.let { e -> (e.startNs / 1_000_000L) + e.totalSeconds * 1000L }) }
            }
            SyncCard(s, boot, lagUncNs, out.kind.label.lowercase(), out.external, openSignals)
            ReceivingBox(lib, openSwarm, openWhere)
            if (ScreenPrefs.showOnAirToday) OnAirToday(lib, playing?.first, openSetList)
            NewsCard()
            PlayNewsBox()
        }
        ChannelOverlays(chUi, state, actions)
        OrderNews.toast?.let { Toast(it.first, null, {}, Modifier.align(Alignment.BottomCenter)) }
        NewsToast()
        ThankYouNote()
        StationColour.toast?.let { (text, _) ->
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().safeDrawingPadding().padding(16.dp).background(Ink.surface, RoundedCornerShape(14.dp)).border(1.dp, Ink.accent, RoundedCornerShape(14.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(Ink.accent, CircleShape))
                Spacer(Modifier.width(10.dp))
                Column {
                    BasicText(text, style = Tokens.Text.bodyStrong.style())
                    BasicText("Set by the station · fades in over 2 s", style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
        }
        if (state.countryOffer && mesh?.moments?.firstMusicDone == true) CountryAskSheet(actions::answerCountry)
        SeamPortalLayer(seam)
        if (shareOpen) StationShareSheet(state.stationKey, lib, playing?.first, silentS, { shareOpen = false }) { link -> shareOpen = false; qrLink = link }
        qrLink?.let { WebQrSheet(it) { qrLink = null } }
        KeetChatSheets(keet)
    }
}

/** The station line: nym and listeners left, ellipsised; the source chip right. Tap for the swarm, hold for the test bench (as before). */
@Composable
private fun StationLineV2(mesh: MeshView?, openSwarm: () -> Unit, openBench: () -> Unit) {
    val nym = mesh?.nym?.ifEmpty { null } ?: DemoMesh.NYM
    val listening = mesh?.let { listenerWords(it) } ?: "${DemoMesh.LISTENING} listening · demo"
    // FROM STATION while a station seed is connected, FROM LISTENERS on listeners alone, LOOKING with neither (h81's chip).
    val (chip, tint) = when {
        mesh == null -> "LOOKING" to Ink.muted
        mesh.stations.isNotEmpty() -> "FROM STATION" to Ink.accent
        mesh.listenerPeers.isNotEmpty() -> "FROM LISTENERS" to Ink.cyan
        else -> "LOOKING" to Ink.muted
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).pointerInput(Unit) { detectTapGestures(onLongPress = { openBench() }, onTap = { openSwarm() }) }
                .semantics(mergeDescendants = true) { contentDescription = "$nym, $listening. Tap for the swarm; hold to open the test bench." },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The nym is measured first and keeps its width; the listener count is the part cut short.
            BasicText(nym.uppercase(), style = Tokens.Text.eyebrow.style(Ink.textSecondary).copy(fontSize = 12.sp, letterSpacing = 0.08.em), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(" · $listening", Modifier.weight(1f, fill = false), Tokens.Text.small.style(Ink.muted).copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
        BasicText("● $chip", Modifier.background(tint.copy(alpha = 0.08f), pill).border(Tokens.Stroke.control.dp, tint, pill).padding(horizontal = 8.dp, vertical = 3.dp), Tokens.Text.valueSmall.style(tint).copy(fontSize = 10.sp, letterSpacing = 0.04.em), maxLines = 1)
    }
}

/** Now playing, compact (h84 §3): 84 dp photo with no flag, title 17 bold, one 22 dp flag beside the artist, caps country and length, one chip row. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun NowPlayingCompact(state: BenchState, lib: LibraryStore?, item: LibraryItem?, silentS: Long, chUi: ChannelUi, headphones: Boolean, openArtist: () -> Unit, openKept: () -> Unit, openSetList: () -> Unit, s: Session?) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape).padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 2.dp)) {   // the chips' touch targets already leave ~9 dp below
        Row(Modifier.fillMaxWidth()) {
            ArtistThumb(lib, item, 84.dp, emptyList(), openArtist)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // Wraps to two lines rather than scrolling or cutting (user, 6 Dec); ellipsis only past two.
                BasicText(item?.title?.ifEmpty { null } ?: s?.stream?.manifest?.source?.ifEmpty { null } ?: "Brocast Radio", Modifier.semantics { heading() }, Tokens.Text.screenTitle.style().copy(fontSize = 17.sp, fontWeight = FontWeight.Bold, lineHeight = 20.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (silentS > 0) BasicText("Starts in ${silentS / 60}:${"%02d".format(silentS % 60)}", style = Tokens.Text.small.style(Ink.accent).copy(fontSize = 13.sp), maxLines = 1)
                else if (item != null && lib != null) {
                    val reg = lib.artistOf(item.id)
                    val artist = item.artist.ifEmpty { reg?.first ?: "" }
                    val codes = reg?.second.orEmpty()
                    val from = codes.joinToString(" and ") { Locale("", it).getDisplayCountry(Locale.UK) }
                    if (artist.isNotEmpty()) Row(Modifier.semantics(mergeDescendants = true) { contentDescription = artist + if (from.isNotEmpty()) ", from $from" else "" }, verticalAlignment = Alignment.CenterVertically) {
                        // One flag only, even for two artists (h84: not two identical flags).
                        codes.firstOrNull()?.let { FlagRect(it, 22.dp, 16.5.dp); Spacer(Modifier.width(7.dp)) }
                        BasicText(artist, style = Tokens.Text.body.style(Ink.text).copy(fontSize = 13.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val caps = listOfNotNull(from.uppercase().takeIf { it.isNotEmpty() }, item.seconds.takeIf { it > 0 }?.let { lengthText(it).uppercase() + " SET" }).joinToString(" · ")
                    if (caps.isNotEmpty()) BasicText(caps, Modifier.clearAndSetSemantics {}, Tokens.Text.small.style(Ink.muted).copy(fontSize = 10.5.sp, letterSpacing = 0.12.em), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChannelChip(chUi, state.channel, headphones, compact = true)
                    KeptBadge(openKept)
                    SetListChip(lib, openSetList)
                }
            }
        }
        ChannelHint(chUi)
    }
}

/** First-run helper: one line and a button to Find; ✕ hides it for good. */
@Composable
private fun FindHelpCard(openFind: () -> Unit) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Row(
        Modifier.fillMaxWidth().background(Ink.accent.copy(alpha = 0.07f), shape).border(Tokens.Stroke.emphasis.dp, Ink.accent, shape).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            BasicText("Find a station to start", style = Tokens.Text.bodyStrong.style(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText("on the mesh or from a code", style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
        BasicText("Find", Modifier.heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = openFind).padding(vertical = 6.dp).background(Ink.accent, pill).padding(horizontal = 18.dp, vertical = 6.dp), Tokens.Text.bodyStrong.style(Ink.onAccent), maxLines = 1)
        BasicText("✕", Modifier.size(Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClickLabel = "Dismiss") { ScreenPrefs.dismissFindHelp(ctx) }.padding(top = 12.dp), Tokens.Text.bodyStrong.style(Ink.textSecondary).copy(textAlign = TextAlign.Center))
    }
}

/** `☰ 25 of 25 ›`: the Set list as a chip in the Now playing row (h84: the separate Set list row goes). */
@Composable
private fun SetListChip(lib: LibraryStore?, open: () -> Unit) {
    val have = lib?.haveSets ?: 0
    val total = lib?.totalSets ?: 0
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    BasicText(
        if (total > 0) "☰ $have of $total ›" else "☰ Set list ›",
        Modifier.height(Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = open).padding(vertical = 9.dp).border(Tokens.Stroke.card.dp, Ink.border, shape).padding(horizontal = 9.dp, vertical = 4.dp)
            .semantics { contentDescription = if (total > 0) "Set list: $have of $total sets on this phone. Opens the set list" else "Set list. Opens the set list" },
        Tokens.Text.badge.style(Ink.text).copy(fontSize = 10.5.sp, letterSpacing = 0.04.em), maxLines = 1,
    )
}

private enum class SkyState(val word: String) { STANDBY("STANDBY"), IN_CHARGE("IN CHARGE"), SEARCHING("SEARCHING"), TAKING_OVER("TAKING OVER"), OFF("OFF") }

/** h84 Time and sky card: local time left, the live sky right. The left opens Time signals from its chip; the whole right half opens Satellites. */
@Composable
private fun TimeSkyCard(gps: GpsTime?, satellitesOn: Boolean, boot: Long, hearNs: Double, openSignals: () -> Unit, openSatellites: () -> Unit) {
    val fit = FlowTime.fit()
    val now = fit?.let { Instant.ofEpochSecond(0, it.utcAt(boot)) }
    val zone = ZoneId.systemDefault()
    val zoneLabel = zone.id.takeIf { '/' in it && !it.startsWith("Etc/") }?.substringAfterLast('/')?.replace('_', ' ')?.uppercase()
        ?: shortZone(DateTimeFormatter.ofPattern("'GMT'xxx", Locale.ROOT).withZone(zone).format(now ?: Instant.now())).replace("-", "−")
    val mode = FlowTime.mode(boot)
    val (srcWord, srcTint) = when (mode) {
        ClockMode.GPS -> "GPS" to Ink.accent
        ClockMode.HOLD -> "HOLD" to Ink.warn
        ClockMode.PEER -> "PEER" to Ink.cyan
        ClockMode.NTP -> "NTP" to Ink.textSecondary
        null -> "NTP" to Ink.muted
    }
    val pm = fit?.let { "±" + fmtDuration(it.errAt(boot)) } ?: "getting time"
    val sats = if (gps != null && gps.active) gps.sats else emptyList()
    val used = sats.count { it.used }
    val sky = when {
        !satellitesOn -> SkyState.OFF
        mode == ClockMode.GPS -> SkyState.IN_CHARGE
        mode == ClockMode.HOLD && used > 0 -> SkyState.TAKING_OVER
        used >= 4 -> SkyState.STANDBY
        else -> SkyState.SEARCHING
    }
    val fix = when { used >= 4 -> "3D fix"; used == 3 -> "2D fix"; else -> "no fix" }
    val (line1, line2, line2Tint) = when (sky) {
        SkyState.OFF -> Triple("Off: Privacy mode", "Turn on ›", Ink.accent)
        SkyState.SEARCHING -> Triple(if (used == 0) "${sats.size} seen, too weak" else "${sats.size} seen, $used used", "try a window", Ink.warn)
        SkyState.TAKING_OVER -> Triple("$used of ${sats.size} · $fix", "taking over soon", Ink.cyan)
        SkyState.IN_CHARGE -> {
            val g = FlowTime.gps; val n = FlowTime.ntp
            val l2 = if (g != null && n != null) {
                val apart = abs(g.utcAt(boot) - n.utcAt(boot)).toDouble()
                if (apart <= n.errAt(boot)) "NTP agrees (${fmtDuration(apart)})" else "NTP ${fmtDuration(apart)} off"
            } else "no NTP to compare"
            Triple("$used of ${sats.size} · $fix", l2, Ink.textSecondary)
        }
        SkyState.STANDBY -> Triple("$used of ${sats.size} · $fix", FlowTime.gps?.let { "would give ±" + fmtDuration(it.errAt(boot)) } ?: "fitting the clock", Ink.textSecondary)
    }
    val localText = now?.let { LOCAL_HM.withZone(zone).format(it) } ?: "--:--"
    val localSecs = now?.let { LOCAL_SS.withZone(zone).format(it) } ?: ":--"
    val talk = "Local time ${now?.let { DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withZone(zone).format(it) } ?: "not known yet"}. " +
        (when (mode) { ClockMode.GPS -> "Satellite time"; ClockMode.HOLD -> "Holdover"; ClockMode.PEER -> "Borrowed time"; else -> "Internet time" }) + " in charge, plus or minus ${fit?.let { fmtDuration(it.errAt(boot)) } ?: "unknown"}. " +
        "Satellites ${sky.word.lowercase()}" + (if (sky != SkyState.OFF && sats.isNotEmpty()) ", $used of ${sats.size} in use" else "") + "."
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape).semantics { contentDescription = talk }) {
        // The clock is mono 34 where it fits; on a narrow phone or a large font it shrinks to fit its column rather than wrap or cut.
        // Width from onSizeChanged, not BoxWithConstraints: this Row uses IntrinsicSize.Min, which a SubcomposeLayout can't answer (crash, 6 Dec).
        var colPx by remember { mutableStateOf(0) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val clockSp = if (colPx == 0) 34f else minOf(34f, (colPx / density.density - 24f) / (8 * 0.62f) / density.fontScale)
        Box(Modifier.weight(1f).onSizeChanged { colPx = it.width }) {
        Column(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            BasicText("LOCAL TIME · $zoneLabel", style = Tokens.Text.cardLabel.style(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(
                buildAnnotatedString { append(localText); withStyle(SpanStyle(color = Ink.textSecondary)) { append(localSecs) } },
                style = Tokens.Text.clock.style().copy(fontSize = clockSp.sp), maxLines = 1, softWrap = false,
            )
            BasicText(now?.let { GMT_LINE.format(it) } ?: "--:--:-- GMT", style = Tokens.Text.valueSmall.style(Ink.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
            Row(
                Modifier.heightIn(min = 30.dp).background(srcTint.copy(alpha = 0.08f), pill).border(Tokens.Stroke.control.dp, srcTint, pill).clickable(role = Role.Button, onClickLabel = "Time signals", onClick = openSignals).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).background(srcTint, CircleShape))
                Spacer(Modifier.width(8.dp))
                BasicText("$srcWord $pm", style = Tokens.Text.valueSmall.style(if (srcTint == Ink.textSecondary || srcTint == Ink.muted) Ink.text else srcTint), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val holdNoNet = mode == ClockMode.HOLD && !FlowTime.netUp
            BasicText(
                when { holdNoNet -> "no internet · holding"; hearNs.isNaN() -> "getting time"; else -> "heard within ±" + fmtDuration(hearNs) },
                style = Tokens.Text.body.style(Ink.textSecondary).copy(fontSize = 11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().padding(vertical = 10.dp).background(Ink.border))
        Column(
            Modifier.width(132.dp).fillMaxHeight().clickable(role = Role.Button, onClickLabel = "Satellites", onClick = openSatellites).padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val wordTint = when (sky) { SkyState.IN_CHARGE -> Ink.accent; SkyState.OFF -> Ink.muted; else -> Ink.cyan }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(sky.word, Modifier.weight(1f), Tokens.Text.cardLabel.style(wordTint).copy(fontSize = 9.5.sp), maxLines = 1)
                BasicText("›", style = Tokens.Text.bodyStrong.style(Ink.textSecondary))
            }
            PolarSky(sats, sky, 104.dp)
            // One line each, with short copy, so nothing leaves a single word on a line of its own.
            BasicText(line1, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 10.5.sp, textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(line2, style = Tokens.Text.small.style(line2Tint).copy(fontSize = 10.5.sp, textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** h84 constellation colours: GPS cyan, Galileo violet, GLONASS coral, BeiDou yellow; others grey. */
private fun satColour(s: Sat): Color = when (s.system) {
    1 -> Color(Tokens.Colors.laneNet)
    6 -> Color(Tokens.Colors.laneOutput)
    3 -> Color(Tokens.Colors.laneScreen)
    5 -> Color(Tokens.Colors.laneAudio)
    else -> Ink.muted
}

/** The 112 dp polar sky: horizon and 45° rings, crosshair, N/E/S/W, each satellite at its azimuth and elevation, sized by C/N0. */
@Composable
private fun PolarSky(sats: List<Sat>, sky: SkyState, size: Dp) {
    val measurer = rememberTextMeasurer()
    val ctx = LocalContext.current
    val noAnim = remember { runCatching { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
    val scanning = sky == SkyState.SEARCHING && !ScreenPrefs.noFlashing && !noAnim
    val turn = if (scanning) scanTurn() else 0f
    val label = TextStyleCache.of(Ink.faint)
    Canvas(Modifier.size(size).alpha(if (sky == SkyState.OFF) 0.45f else 1f)) {
        val c = center
        val r = this.size.minDimension / 2f - 9.dp.toPx()
        val thin = 1.dp.toPx()
        drawCircle(Ink.grid, r, c, style = Stroke(thin))
        drawCircle(Ink.grid, r / 2f, c, style = Stroke(thin))
        drawLine(Ink.grid, Offset(c.x - r, c.y), Offset(c.x + r, c.y), thin)
        drawLine(Ink.grid, Offset(c.x, c.y - r), Offset(c.x, c.y + r), thin)
        for ((t, at) in listOf("N" to Offset(c.x, c.y - r - 5.dp.toPx()), "S" to Offset(c.x, c.y + r + 5.dp.toPx()), "W" to Offset(c.x - r - 5.dp.toPx(), c.y), "E" to Offset(c.x + r + 5.dp.toPx(), c.y))) {
            val m = measurer.measure(t, label)
            drawText(m, topLeft = Offset(at.x - m.size.width / 2f, at.y - m.size.height / 2f))
        }
        if (sky == SkyState.SEARCHING) rotate(turn, c) {
            drawCircle(Ink.cyan.copy(alpha = 0.5f), r * 0.82f, c, style = Stroke(thin, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))))
        }
        if (sky == SkyState.OFF) {
            val m = measurer.measure("off", TextStyleCache.of(Ink.muted))
            drawText(m, topLeft = Offset(c.x - m.size.width / 2f, c.y - m.size.height / 2f))
            return@Canvas
        }
        for (s in sats) {
            val d = r * (90f - s.elevationDeg.coerceIn(0f, 90f)) / 90f
            val a = Math.toRadians(s.azimuthDeg.toDouble())
            val p = Offset(c.x + d * sin(a).toFloat(), c.y - d * cos(a).toFloat())
            val rad = (2.2f + 3.3f * ((s.cn0DbHz - 15f) / 30f).coerceIn(0f, 1f)).dp.toPx()
            val col = satColour(s)
            if (s.used) {
                drawCircle(col, rad, p)
                drawCircle(col.copy(alpha = 0.6f), rad + 2.dp.toPx(), p, style = Stroke(thin))
            } else drawCircle(col.copy(alpha = 0.8f), rad, p, style = Stroke(1.2f * thin))
        }
    }
}

/** The searching ring's slow turn, one revolution in 12 s; only composed while searching, so it costs nothing otherwise. */
@Composable
private fun scanTurn(): Float = rememberInfiniteTransition(label = "scan").animateFloat(0f, 360f, infiniteRepeatable(tween(12_000, easing = LinearEasing), RepeatMode.Restart), label = "scan").value

/** Small text styles for the sky's labels, made once per colour rather than every frame. */
private object TextStyleCache {
    private val cache = HashMap<Color, androidx.compose.ui.text.TextStyle>()
    fun of(c: Color) = cache.getOrPut(c) { androidx.compose.ui.text.TextStyle(color = c, fontSize = 8.sp) }
}

/**
 * Enter the set dock (h80, in part): the visualiser-style panel with a header line and sync chip, the existing roll strip (LiveSeam), and a caption
 * row with Play/Stop, what happens next and the time in the set. The 4-lane 32-bar roll and the entry mark are not built yet (design/feedback.md).
 */
@Composable
private fun EnterDock(seam: SeamState, lib: LibraryStore?, playing: Pair<LibraryItem, Long>?, running: Boolean, lockedByDownload: Boolean, dueMissing: Boolean, hearNs: Double, listen: () -> Unit, openVisual: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val fit = FlowTime.fit()
    Column(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xFF161B22), Color(0xFF0E1217))), shape).border(Tokens.Stroke.card.dp, Ink.border, shape)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val bpm = seam.bpm
            val head = buildList {
                add(if (running) "NOW" else "LIVE")
                if (bpm > 0.0) { add(if (running) "BARS ${seam.bar}–${seam.bar + 1}" else "BAR ${seam.bar}"); add("4/4"); add("${bpm.toInt()} BPM") }
            }.joinToString(" · ")
            BasicText(head, Modifier.weight(1f), Tokens.Text.valueSmall.style(if (running) Ink.accent else Ink.textSecondary).copy(fontSize = 10.5.sp, letterSpacing = 0.12.em), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val blocked = when {
                lockedByDownload || (running && dueMissing) -> "DOWNLOADING ${(lib?.partPct ?: 0).coerceAtLeast(0)} %"
                hearNs.isNaN() -> "no clock"
                hearNs > 5e6 && !running -> "clock ±" + fmtDuration(hearNs)
                else -> null
            }
            val chipTint = if (blocked != null) Ink.warn else Ink.textSecondary
            BasicText(blocked ?: ("±" + fmtDuration(hearNs)), Modifier.border(Tokens.Stroke.control.dp, chipTint.copy(alpha = 0.6f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp), Tokens.Text.valueSmall.style(chipTint).copy(fontSize = 10.5.sp), maxLines = 1)
        }
        LiveSeam(seam, lib, openVisual)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PlayStopButton(running, lockedByDownload, listen)
            Spacer(Modifier.width(12.dp))
            val (title, detail) = when {
                running -> (playing?.first?.title?.ifEmpty { null } ?: "Playing") to (if (seam.bpm > 0.0) "bar ${seam.bar}" else "in step with everyone")
                fit == null -> "Waiting for the clock" to "getting time"
                lockedByDownload -> "Getting the next minute" to "set due now downloading"
                seam.bpm > 0.0 -> "Enter the set" to "comes in on bar ${seam.bar + 1} · in ${"%.1f".format(Locale.ROOT, seam.toBar)} s"
                else -> "Enter the set" to "within ±${if (hearNs.isNaN()) "—" else fmtDuration(hearNs)} of everyone"
            }
            Column(Modifier.weight(1f).clickable(enabled = seam.nodes != null, role = Role.Button, onClickLabel = "Visualiser", onClick = openVisual), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(title, style = Tokens.Text.bodyStrong.style().copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(detail, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            playing?.let { (item, offS) ->
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BasicText(hms(offS), style = Tokens.Text.value.style().copy(fontSize = 15.sp), maxLines = 1)
                    if (item.seconds > 0) BasicText("of ${hms(item.seconds)}", style = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 10.5.sp), maxLines = 1)
                }
            }
        }
    }
}

private fun hms(s: Long) = if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)

/** MESH tile: peers, and the receive rate with where the music comes from. Demo figures, marked, while the engine isn't running. */
private fun meshGlance(v: MeshView?): Pair<String, String> {
    if (v == null) return "${DemoMesh.peers.size} peers" to "demo · ↓ ${"%.1f".format(Locale.ROOT, DemoMesh.peers.sumOf { it.toYouKbps } / 8000.0)} MB/s"
    val inKbps = v.peers.sumOf { it.toYouKbps }
    return "${v.peers.size} ${if (v.peers.size == 1) "peer" else "peers"}" to "↓ ${"%.1f".format(Locale.ROOT, inKbps / 8000.0)} MB/s"
}

/** AHEAD tile: what's on the phone past the playhead, as h:mm, or All. */
private fun aheadGlance(known: Boolean, all: Boolean, seconds: Long?): String = when {
    !known -> "—"
    all -> "All"
    seconds == null -> "—"
    else -> "%d:%02d".format(Locale.ROOT, seconds / 3600, seconds % 3600 / 60)
}

@Composable
private fun GlanceTile(label: String, value: String, detail: String, modifier: Modifier, mono: Boolean = false, valueTint: Color = Ink.text, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.tile.dp)
    Column(
        modifier.fillMaxHeight().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp)
            .semantics(mergeDescendants = true) { contentDescription = "$label: $value, $detail" },
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(label, Modifier.weight(1f), Tokens.Text.cardLabel.style().copy(fontSize = 9.5.sp), maxLines = 1)
            BasicText("›", style = Tokens.Text.small.style(Ink.muted))
        }
        BasicText(value, style = (if (mono) Tokens.Text.value.style(valueTint) else Tokens.Text.bodyStrong.style(valueTint)).copy(fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText(detail, style = Tokens.Text.small.style(Ink.muted).copy(fontSize = 10.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
