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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.key
import androidx.compose.ui.unit.LayoutDirection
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.runtime.LaunchedEffect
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
import org.beachsync.proto.ClockFace
import org.beachsync.proto.ClockMode
import org.beachsync.proto.FitPlan
import org.beachsync.proto.ui.look.ArrivingBlock
import org.beachsync.proto.ui.look.ClockCard
import org.beachsync.proto.ui.look.Listening
import org.beachsync.proto.ui.look.LookNav
import org.beachsync.proto.ui.look.NewsBlock
import org.beachsync.proto.ui.look.OnAirBlock
import org.beachsync.proto.ui.look.PartyBlock
import org.beachsync.proto.ui.look.Player
import org.beachsync.proto.ui.look.ReactBlock
import org.beachsync.proto.ui.look.SoundSheet
import org.beachsync.proto.ui.look.SourcesCard
import org.beachsync.proto.ui.look.SwarmBlock
import org.beachsync.proto.ui.look.SyncBlock
import org.beachsync.proto.FlowTime
import org.beachsync.proto.GpsTime
import org.beachsync.proto.LibraryItem
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.MeshView
import org.beachsync.proto.NamePlan
import org.beachsync.proto.NameTag
import org.beachsync.proto.Sat
import org.beachsync.proto.Session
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
 * Home, redesigned (design/handoff-84.md, 6 Dec). Home in Compact, V2.0 and Full screen; the look V1.0 is NowPlaying.kt,
 * which stays untouched. Like NowPlaying it only reads state the timing code already publishes, on the UI thread, once a second.
 */

@Composable
internal fun HomeV2(state: BenchState, actions: BenchActions, openLog: () -> Unit, openNudge: () -> Unit, openBench: () -> Unit, openSettings: () -> Unit, openSignals: () -> Unit, openCalibration: () -> Unit, openSatellites: () -> Unit, openStereo: () -> Unit, openArtist: () -> Unit, openSwarm: () -> Unit, openBuffer: () -> Unit, openKept: () -> Unit = {}, openWhere: (String) -> Unit = {}, openParty: () -> Unit = {}, openFind: () -> Unit = {}, openVisual: () -> Unit = {}, look: LookNav, openSetList: () -> Unit = {}) {
    Named(if (AppLook.compact) NameTag.HOME_COMPACT else if (AppLook.jumbo) NameTag.HOME_FULL else NameTag.HOME_V2)
    val boot by rememberSecondTick()
    val s = state.session
    val listen = { if (s == null) { state.stream = true; actions.listen() } else actions.startOrStop() }
    val lockedByDownload = s == null && !org.beachsync.proto.PearsEngine.running && (state.library?.let { l -> playingAt(l.editions, l.dMs, System.currentTimeMillis() * 1_000_000L)?.let { !l.file(it.first.id).exists() } } ?: false)
    val out = actions.output()
    val cal = actions.savedCalibration(out) ?: actions.tableCalibration(out)
    // With the way to the speaker off its usual length, the sound may be out by as much (PathWatch, 26 Dec 2026).
    val lagUncNs = (cal.plusMinusMs + if (out.kind == org.beachsync.proto.OutputKind.PHONE_SPEAKER) kotlin.math.abs(s?.pathOffMs ?: 0.0) else 0.0) * 1e6
    val lib = state.library
    val utcNow = FlowTime.fit()?.utcAt(boot) ?: (System.currentTimeMillis() * 1_000_000L)
    val silentS = lib?.let { silentForSeconds(it.editions, it.dMs, utcNow) } ?: 0L
    val playing = lib?.let { shownAt(it.editions, it.dMs, utcNow) }
    val dueMissing = playing != null && !lib.file(playing.first.id).exists()
    val ahead = lib?.let { l -> editionAt(l.editions, utcNow - l.dMs * 1_000_000L)?.let { ed -> playing?.let { musicAhead(l, ed, it.first, it.second) } } }
    val everythingHere = lib != null && playing != null && !dueMissing && ahead == null
    val ctx0 = LocalContext.current
    val chUi = rememberChannelUi()
    remember { HomeLayoutPrefs.load(ctx0) }
    val styles = HomeLayoutPrefs.items()
    val cleanPlay = styles.any { it.tile == HomeTile.PLAY && it.size == TileSize.LARGE }   // Desktop's player shows the lanes for everyone, also while this phone is silent
    val score = styles.any { it.tile == HomeTile.BEAT && it.size == TileSize.JUMBO }   // the full-screen Beat draws every sound, also while this phone is silent
    val bar = styles.any { it.tile == HomeTile.ENTER }   // its bar too
    val seam = rememberSeam(lib, s != null || cleanPlay || score || bar, plain = cleanPlay || score || bar)
    var soundOpen by remember { mutableStateOf(false) }
    var shareOpen by remember { mutableStateOf(false) }
    var qrLink by remember { mutableStateOf<String?>(null) }
    val keet = rememberKeetChat(!state.counted)
    val snapOn = SnapPrefs.on; val snap = rememberSnapState()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var meshY by remember { mutableFloatStateOf(-1f) }
    var reactY by remember { mutableFloatStateOf(-1f) }
    val mesh = org.beachsync.proto.PearsEngine.view
    // The sync error as the old Sync card's headline gave it: this run's, or what playing now would give.
    val fit = FlowTime.fit()
    val hearNs = s?.syncErrorNs(boot, lagUncNs) ?: fit?.errAt(boot)?.let { sqrt(it * it + lagUncNs * lagUncNs) } ?: Double.NaN
    val wc = rememberWindowClass()
    val hasVisuals = playing != null && lib != null && lib.visFile(playing.first.id, "nodes").exists() && lib.visFile(playing.first.id, "viz").exists()
    val scrollL = scroll
    val scrollR = rememberScrollState()
    val ctx = LocalContext.current
    remember { HomeLayoutPrefs.load(ctx) }
    var editing by remember { mutableStateOf(false) }
    val scaleNow = androidx.compose.ui.platform.LocalDensity.current.fontScale
    remember { SnapPrefs.load(ctx) }
    LaunchedEffect(HomeEditRequest.pending) { if (HomeEditRequest.pending) { HomeEditRequest.pending = false; editing = true } }
    val haptic = LocalHapticFeedback.current
    val edited = HomeLayoutPrefs.edited || AppLook.compact || AppLook.jumbo
    // On its side Home is two stacks of whole tiles when any of them is made for the screen: the right one has a place of its own.
    val snapRight = rememberSnapState()
    // The same facts for the tiles in Desktop's style.
    val l = Listening(boot, utcNow, lib, s, playing, silentS, dueMissing, lockedByDownload, ahead, everythingHere, hearNs, lagUncNs, cal, out, mesh)
    val aheadMore = if (everythingHere) "${(lib?.editions?.flatMap { it.items }?.distinctBy { it.id }?.filter { lib.file(it.id).exists() }?.sumOf { it.seconds } ?: 0L) / 3600} h kept" else if (dueMissing) "arriving" else "downloading"
    // One glance tile (Mesh, Ahead or React), as one of up to three in a row, or alone at Full for Ahead.
    val glance: @Composable (HomeTile, Modifier, Boolean) -> Unit = { t, mod, oneColumn ->
        when (t) {
            HomeTile.MESH -> { val m = meshGlance(mesh); GlanceTile("MESH", m.first, m.second, mod, mono = true, valueTint = Ink.accent) { if (oneColumn && snapOn) { if (!snap.goTo(HomeTile.MESH, scope)) openSwarm() } else if (oneColumn && meshY >= 0f) scope.launch { scroll.animateScrollTo(meshY.toInt()) } else openSwarm() } }
            HomeTile.PARTY -> { val g = partyGlance(); GlanceTile("HERE", g.first, g.second, mod, mono = true, valueTint = Ink.accent, onClick = openParty) }
            HomeTile.AHEAD -> {
                GlanceTile("AHEAD", aheadGlance(lib != null && playing != null, everythingHere, ahead), aheadMore, mod, mono = true, onClick = openBuffer)
            }
            HomeTile.REACT -> {
                val reacts = mesh?.reactCounts
                val top = reacts?.indices?.filter { EMOJI[it].isNotEmpty() && it != FACE }?.maxByOrNull { reacts[it] } ?: 0
                GlanceTile("REACT", if (reacts == null) "—" else "${EMOJI[top]} ${reacts.sum()}", if (reacts == null) "no mesh" else "last min", mod) { if (oneColumn && snapOn) { if (!snap.goTo(HomeTile.REACT, scope)) look.react() } else if (oneColumn && reactY >= 0f) scope.launch { scroll.animateScrollTo(reactY.toInt()) } else look.react() }
            }
            HomeTile.BEAT -> { val b = rememberBeat(state); GlanceTile("BEAT", if (b == null || b.beat < 0) "—" else "${b.bar + 1}.${b.beat + 1}", if (b == null || b.beat < 0) "when it plays" else "${b.bpm} BPM", mod, mono = true, onClick = look.beat) }
            HomeTile.LOCAL -> LocalTimeTile(boot, hearNs, line = false, s?.gaps, small = mod) { openSignals() }
            HomeTile.SYNC -> GlanceTile("SYNC", if (hearNs.isNaN()) "—" else "±" + fmtDuration(hearNs), if (hearNs.isNaN()) "getting time" else if (s != null) "you hear it" else "if you play now", mod, mono = true, valueTint = Ink.accent, onClick = openSignals)
            HomeTile.ONAIR -> { val f = onAirFlags(lib, utcNow); GlanceTile("ON AIR", f?.let { "${it.second} ${if (it.second == 1) "set" else "sets"}" } ?: "—", f?.let { "${it.first.size} ${if (it.first.size == 1) "country" else "countries"}" } ?: "no order yet", mod, onClick = openSetList) }
            HomeTile.RECEIVING -> { val r = lib?.let { rememberReceiving(it) }; GlanceTile("ARRIVING", if (r == null) (if (everythingHere) "Done" else "—") else if (r.ready) "Ready" else "${(r.frac * 100).toInt()} %", if (r == null) "nothing now" else if (r.metered) "waits for Wi-Fi" else if (r.ready) "checked" else mbps(r.rate), mod, mono = r != null, onClick = openBuffer) }
            HomeTile.EVENT -> { val e = state.eventLog?.told(); GlanceTile("EVENT", e?.let { eventTime(it).take(5) } ?: "None", e?.text ?: "nothing yet", mod, mono = e != null, onClick = openLog) }
            else -> {}
        }
    }
    // One tile at its own size. useSize: the stored sizes count (an edited layout, or edit mode); the default keeps h86's picture rule.
    val renderOne: @Composable (HomeItem, Boolean, Boolean) -> Unit = { item, oneColumn, useSize ->
        if (item.size == TileSize.JUMBO && item.tile != HomeTile.LOCAL && item.tile != HomeTile.SKY) when (item.tile) {
            HomeTile.PLAY -> JumboPlay(l, seam, rememberDock(seam, lib, playing, s, lockedByDownload, dueMissing, hearNs, cal, out.kind.label.lowercase(), mesh), listen, openArtist, openVisual, openCalibration, {
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { KeetBird(32.dp); ChannelChip(chUi, state.channel, out.kind == org.beachsync.proto.OutputKind.HEADPHONES, compact = true); KeptBadge(openKept) }
                ChannelHint(chUi)
            }, LocalJumboTop.current)
            HomeTile.BEAT -> JumboBeat(state, l, seam.nodes, look.beat)
            HomeTile.CLOCK_DIAL -> ClockTile(l, ClockFace.DIAL, openSignals)
            HomeTile.SOURCES -> JumboSources(state, boot, openSignals, openSatellites)
            HomeTile.SYNC -> JumboSync(state, l, openSignals, openCalibration)
            HomeTile.REACT -> JumboReact(l, look.react)
            HomeTile.MESH -> JumboSwarm(state, l, openSwarm)
            HomeTile.PARTY -> JumboParty(state, openParty)
            HomeTile.AHEAD -> JumboAhead(l, openBuffer)
            HomeTile.ONAIR -> JumboLineUp(l, openSetList)
            HomeTile.SETLIST -> JumboSetList(l, openSetList)
            HomeTile.RECTANGLES -> JumboRectangles(l, openSetList, look.artist, look.passOn)
            HomeTile.TEMPO -> JumboTempo(l, openKept)
            HomeTile.RECEIVING -> JumboArriving(l, openBuffer)
            HomeTile.NEWS -> JumboNews(look.news)
            HomeTile.PLACES -> JumboPlaces(state) { NtpServersNav.open = true }
            HomeTile.ROUND -> JumboRound(state) { ClockSheet.open = true }
            HomeTile.COURT -> JumboCourt(state, openSignals)
            HomeTile.EVENT -> JumboEvents(state, l, openLog)
            HomeTile.SHARE -> ShareTile(state.stationKey, lib?.colour?.hex)
            HomeTile.HOLD -> JumboHold()
            HomeTile.TEMP -> JumboTemp()
            HomeTile.SUN -> JumboSun(state)
            HomeTile.MOON -> JumboMoon(state)
            HomeTile.TIDE -> JumboTide(state)
            HomeTile.HERE -> JumboHere(state, openSatellites)
            HomeTile.BTC -> JumboBtc(state)
            HomeTile.WHERE -> JumboWhere(l, look)
            HomeTile.SOUND -> JumboSound(l, openCalibration)
            HomeTile.FIREFLY -> JumboFirefly(state, l)
            HomeTile.ENTER -> JumboEnter(l, seam, openVisual)
            HomeTile.LIVE -> JumboLive(state, l, openVisual)
            else -> {}
        } else when (item.tile) {
            HomeTile.STATION -> Column(verticalArrangement = Arrangement.spacedBy(wc.gap)) {   // a column: the card goes below the name, not over it
                StationLineV2(state.stationKey.trim().lowercase(), mesh, openSwarm, openBench)
                HomeCards.recent(state.stationKey.trim().lowercase())?.let { WasLine(it) }
                // Notices that come and go, as on the previous Home.
                Regex("Taking back your music: (\\d+) of (\\d+) files").find(lib?.status.orEmpty())?.let { TakingBackCard(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
                // One card at a time: a notice first (hand-off 97), then the slot's own (hand-off 91 §5), which replaces the ones below.
                val notice = Notices.card
                val quiet = state.session?.takeIf { it.quiet }
                if (quiet != null) QuietCard(quiet) else if (notice != null) NoticeCard(notice, state.stationKey.trim().lowercase(), openKept)
                else CardSlot(state, actions, openFind)
            }
            // Now playing and Enter the set are one tile (h87), the one that is always on Home.
            HomeTile.PLAY -> if (item.size == TileSize.LINE || item.size == TileSize.LARGE) {
                val v = rememberDock(seam, lib, playing, s, lockedByDownload, dueMissing, hearNs, cal, out.kind.label.lowercase(), mesh)
                if (item.size == TileSize.LINE) PlayLine(seam, lib, playing?.first, silentS, s, v, lockedByDownload, listen, openArtist, openVisual, openSetList)
                else CleanTile { Player(state, l, seam, v, keet, look, listen, s != null && styles.any { it.tile == HomeTile.BEAT }, styles.any { it.tile == HomeTile.REACT && !it.small }) { soundOpen = true } }
            } else Column(verticalArrangement = Arrangement.spacedBy(wc.gap)) {
                Box(Modifier.nameTag(NameTag.NOW_CARD), propagateMinConstraints = true) { NowPlayingCompact(state, lib, playing?.first, silentS, chUi, out.kind == org.beachsync.proto.OutputKind.HEADPHONES, openArtist, openKept, openSetList, s) }
                Box(Modifier.nameTag(NameTag.ENTER_CARD), propagateMinConstraints = true) { EnterTheSet(seam, lib, playing, s, lockedByDownload, dueMissing, hearNs, cal, out.kind.label.lowercase(), mesh, listen, openVisual, openCalibration) }
            }
            HomeTile.LIVE -> LivePictureTile(square = if (useSize) item.size == TileSize.TALL else wc == WindowClass.MEDIUM, openVisual)
            HomeTile.BEAT -> when (item.size) { TileSize.LINE -> BeatLine(state, look.beat); TileSize.LARGE -> if (s != null) CleanTile { BeatCounter(state, openBuffer, plain = true) }; else -> BeatCounter(state, openBuffer) }
            HomeTile.CLOCK_DIAL -> {}   // only as a screen of its own, above
            HomeTile.LOCAL -> if (item.size == TileSize.JUMBO) ClockTile(l, ClockFace.DIGITS, openSignals) else if (item.size == TileSize.LARGE) CleanTile(card = false) { ClockCard(l, openSignals) } else LocalTimeTile(boot, hearNs, line = useSize && item.size == TileSize.LINE, s?.gaps, lib = lib, from = playing?.first?.id?.let { lib?.artistOf(it)?.second?.firstOrNull() }) { openSignals() }
            HomeTile.SOURCES -> when (item.size) { TileSize.LINE -> SourcesLine(state, boot, openSignals, openSatellites); TileSize.LARGE -> CleanTile(card = false) { SourcesCard(state, boot, look) }; else -> TimeSourcesTile(state, boot, openSignals, openSatellites) }
            HomeTile.SKY -> SkyTile(state, openSatellites)
            HomeTile.PLACES -> FullPage { InternetTimeTile(state) { NtpServersNav.open = true } }
            HomeTile.COURT -> FullPage { AdjudicationTile(state, "Who sets the time") }
            HomeTile.SETLIST, HomeTile.RECTANGLES, HomeTile.TEMPO, HomeTile.SHARE, HomeTile.SUN, HomeTile.MOON, HomeTile.TIDE, HomeTile.HERE, HomeTile.BTC, HomeTile.WHERE, HomeTile.SOUND, HomeTile.FIREFLY, HomeTile.ENTER, HomeTile.HOLD, HomeTile.TEMP, HomeTile.ROUND -> {}   // only as a screen of its own, above
            HomeTile.TIME -> {}   // Local time and Time sources take its place ([HomeArrangement.timeTiles])
            HomeTile.AHEAD -> if (item.size == TileSize.LINE) LineTile("AHEAD", if (everythingHere) "All of it is here" else aheadGlance(lib != null && playing != null, everythingHere, ahead), aheadMore, open = openBuffer)
            else if (item.size == TileSize.LARGE) CleanFigure("Ahead", if (everythingHere) "All here" else l.ahead.joinToString(" "), if (everythingHere) "$aheadMore, it plays with no network" else "of music already on this phone, $aheadMore", openBuffer)
            else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) { glance(HomeTile.AHEAD, Modifier.weight(1f), oneColumn) }
            // Last event (or the running-order news that replaces it).
            HomeTile.EVENT -> {
                val news = OrderNews.upcoming
                val off = OrderNews.calledOff
                when {
                    news != null && lib != null -> OrderChangeCard(lib, news, utcNow, openLog)
                    off != null && lib != null -> CalledOffCard(off.first, lib.dMs)
                    item.size == TileSize.LARGE -> { val e = state.eventLog?.told(); CleanFigure("Last event", e?.let { eventTime(it).take(5) } ?: "None yet", e?.text ?: "What the app notices shows here", openLog) }
                    else -> EventRow(state.eventLog, 1000L, true, openLog)
                }
            }
            HomeTile.REACT -> if (mesh == null) KeetLine() else if (item.size == TileSize.LINE) mesh?.let { ReactLine(it, lib) } else if (item.size == TileSize.LARGE) mesh?.let { CleanTile { ReactBlock(it, lib, look.react) } } else mesh?.let { Box(Modifier.onGloballyPositioned { c -> reactY = c.positionInParent().y }) { ReactionTray(it, lib, hideZeroCounts = true, hideFace = true, chatInline = { KeetChatSaysChat(keet, privacy = !state.counted) }) } }
            HomeTile.MESH -> if (item.size == TileSize.LINE) { val m = meshGlance(mesh); LineTile("MESH", m.first + if (mesh == null) "" else if (mesh.stations.isNotEmpty()) ", from the station" else if (mesh.peers.isNotEmpty()) ", from listeners" else "", m.second, Ink.accent, openSwarm) }
            else if (item.size == TileSize.LARGE) CleanTile { SwarmBlock(l, look) }
            else mesh?.let { Box(Modifier.onGloballyPositioned { c -> meshY = c.positionInParent().y }) {
                MeshCardCompact(it, lib, playing.takeIf { silentS == 0L }, s, boot, orderEndMs(lib), openSwarm, openNudge)
            } }
            HomeTile.SYNC -> if (item.size == TileSize.LARGE) CleanTile { SyncBlock(l, look) } else if (useSize && item.size == TileSize.LINE) SyncOneLine(hearNs, s != null, openSignals) else SyncCard(s, boot, lagUncNs, out.kind.label.lowercase(), out.external, openSignals)
            HomeTile.PARTY -> when (item.size) { TileSize.LINE -> { val g = partyGlance(); LineTile("PARTY HERE", if (g.first == "—") g.second else "${g.first} here", if (g.first == "—") "" else g.second, open = openParty) }; TileSize.LARGE -> CleanTile { PartyBlock(openParty) }; else -> PartyTile(openParty) }
            HomeTile.RECEIVING -> when (item.size) {
                TileSize.LINE -> lib?.let { rememberReceiving(it) }?.let { r -> LineTile(if (r.ready) "READY" else if (r.metered) "PAUSED" else "ARRIVING", r.title, if (r.ready) "" else "${(r.frac * 100).toInt()} % · ${mbps(r.rate)}", open = openBuffer) }
                TileSize.LARGE -> if (lib != null && rememberReceiving(lib) != null) CleanTile { ArrivingBlock(lib, look) }
                else -> ReceivingBox(lib, openSwarm, openWhere)
            }
            HomeTile.ONAIR -> when (item.size) { TileSize.LINE -> OnAirLine(lib, utcNow, playing?.first, openSetList); TileSize.LARGE -> if (onAirFlags(lib, utcNow) != null) CleanTile { OnAirBlock(l, openSetList) }; else -> if (ScreenPrefs.showOnAirToday || editing) OnAirToday(lib, playing?.first, openSetList) }
            HomeTile.NEWS -> if (item.size == TileSize.LINE) NewsLine() else if (item.size == TileSize.LARGE) CleanTile { NewsBlock(look.news) } else Column(verticalArrangement = Arrangement.spacedBy(wc.gap)) { NewsCard(); PlayNewsBox() }
        }
    }
    // The name over its corner (NamePlan.kt). Where the running order's news takes the place of Last event, that card has its own.
    fun tagOf(i: HomeItem) = if (i.tile == HomeTile.EVENT && i.size != TileSize.JUMBO && !i.small && lib != null && (OrderNews.upcoming != null || OrderNews.calledOff != null)) null else NamePlan.ofTile(i.tile.name, i.size.name)
    // A glance run in a row, or one tile; null content is skipped before the wrapper so it adds no gap.
    val renderGroup: @Composable (List<HomeItem>, Boolean) -> Unit = { g, oneColumn ->
        val first = g.first()
        val empty = (first.tile == HomeTile.ONAIR && first.size == TileSize.FULL && !ScreenPrefs.showOnAirToday) || (!first.small && (first.tile == HomeTile.REACT || (first.tile == HomeTile.MESH && first.size != TileSize.LINE)) && first.size != TileSize.JUMBO && mesh == null)
        if (!empty) {
            val hold = if (first.tile == HomeTile.STATION || first.tile == HomeTile.PLAY) Modifier else Modifier.holdLabelToEdit { haptic.performHapticFeedback(HapticFeedbackType.LongPress); editing = true }
            Box(hold.nameTag(if (first.small) null else tagOf(first)), propagateMinConstraints = true) {
                if (first.small) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (i in g) glance(i.tile, Modifier.weight(1f).nameTag(tagOf(i)), oneColumn) }
                else renderOne(first, oneColumn, edited || first.size == TileSize.LINE)
            }
        }
    }
    // Home as things with styles, for whole screens (SnapHome.kt): each as it was picked, and as a line where that lets another one in.
    val unitsOf: (List<HomeItem>, Boolean, @Composable () -> Unit, @Composable () -> Unit) -> List<HomeUnit> = { items, station, bar, foot ->
        val out = ArrayList<HomeUnit>(); val whole = items.firstOrNull { it.tile == HomeTile.PLAY }?.size == TileSize.JUMBO
        val compact = AppLook.compact && items.all { it.size == it.tile.sizeIn(HomePreset.COMPACT) }
        // With the player on the whole screen these two stand on its picture.
        if (station && !whole) out.add(HomeUnit("BAR", listOf(""), listOf(0f), listOf(46)) { bar() })
        if (station && !whole) out.add(HomeUnit("STATION", listOf(""), listOf(0f), listOf(24), top = false) { renderGroup(listOf(HomeItem(HomeTile.STATION)), true) })
        for (g in groupSmalls(items.filter { it.tile != HomeTile.STATION && !(it.tile == HomeTile.ONAIR && it.size == TileSize.FULL && !ScreenPrefs.showOnAirToday) })) {
            // A small tile with nobody beside it would have a row to itself: a line says the same in less.
            val i = g.first().let { if (g.size == 1 && it.small && TileSize.LINE in it.tile.sizes) it.copy(size = TileSize.LINE) else it }; val t = i.tile
            if (i.small) { out.add(HomeUnit(g.joinToString("+") { it.tile.name }, listOf("SMALL"), listOf(0f), listOf(66)) { renderGroup(g, true) }); continue }
            if (i.size == TileSize.JUMBO) { out.add(HomeUnit(t.name, listOf("JUMBO"), listOf(0f), listOf(700), main = t == HomeTile.PLAY, holds = { it == t }, full = true) {
                if (t == HomeTile.PLAY) androidx.compose.runtime.CompositionLocalProvider(LocalJumboTop provides { bar(); renderGroup(listOf(HomeItem(HomeTile.STATION)), true) }) { renderGroup(g, true) } else renderGroup(g, true)
            }); continue }
            val loses = shrinkCost(t)?.takeIf { i.size != TileSize.LINE && TileSize.LINE in t.sizes }
            // Compact with room to spare: the clock opens up first, then the sources. Never for a screen more, and not once a tile has been given a style by hand.
            val gains = if (!compact || i.size != TileSize.LINE) null else when (t) { HomeTile.LOCAL -> 2f; HomeTile.SOURCES -> 1.5f; else -> null }
            val other = if (loses != null) TileSize.LINE else if (gains != null) TileSize.FULL else null
            out.add(HomeUnit(t.name + if (t == HomeTile.PLAY && s != null) "+" else "", listOfNotNull(i.size.name, other?.name), listOfNotNull(0f, loses ?: gains?.let { -it }), listOfNotNull(guessHigh(t, i.size, s != null), other?.let { guessHigh(t, it, s != null) }),
                grows = if (t == HomeTile.LOCAL && (i.size != TileSize.LINE || gains != null)) 120 else 0, main = t == HomeTile.PLAY, holds = { it == t }) { z -> renderGroup(listOf(if (z == 0) i else i.copy(size = other!!)), true) })
        }
        out.add(HomeUnit("FOOT", listOf(""), listOf(0f), listOf(48), top = false) { foot() })
        out
    }
    val withLiveGrid = hasVisuals
    val toTile = {
        snapOn && HomeLayoutPrefs.items().any { it.tile == HomeTile.ENTER && it.size == TileSize.JUMBO } && (snap.goTo(HomeTile.ENTER, scope) || snapRight.goTo(HomeTile.ENTER, scope))
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalEnterTile provides toTile) { Box(Modifier.fillMaxSize().background(Ink.bg)) {
        val ins = rememberSafeInsets()
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // User 11 Dec: in landscape the five buttons (rail / top bar) are hidden to use the whole screen; rotate to portrait to reach them.
            val landscape = maxWidth > maxHeight
            val rail = if (landscape) null else wc.rail
            val railTotal = if (rail != null) rail + ins.left else 0.dp
            val startPad = if (rail != null) wc.gutter else maxOf(wc.gutter, ins.left)
            val endPad = maxOf(wc.gutter, ins.right)
            val shape = homeShape(wc, maxWidth - railTotal - startPad - endPad, wc.gap)
            val oneColumn = shape == HomeShape.ONE
            val pad = pagePadding(wc, startIsRail = rail != null)
            val openers = HomeNav(openSettings, openSignals, openCalibration, { shareOpen = true }, openFind)
            if (editing) {
                val withLive = hasVisuals && (shape == HomeShape.TWO || shape == HomeShape.THREE)
                val initial = if (edited) HomeLayoutPrefs.items() else HomeArrangement.editable(withLive)
                ArrangeHome(
                    initial = initial, defaultList = HomeArrangement.editable(withLive), wc = wc, pad = pad,
                    // A small tile at the size it will have: a third of the row.
                    preview = { item -> if (item.small) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        glance(item.tile, Modifier.weight(1f).nameTag(tagOf(item)), false)
                        BasicText("Small tiles next to each other share a row, up to three", Modifier.weight(2f).padding(horizontal = 8.dp), Tokens.Text.small.style(Ink.muted).copy(fontSize = 11.5.sp))
                    } else Box(Modifier.nameTag(tagOf(item)), propagateMinConstraints = true) { if (item.size == TileSize.JUMBO) JumboSmall { renderOne(item, false, true) } else renderOne(item, false, true) } },
                    onDone = { list, changed ->
                        if (changed && list.any { it.tile == HomeTile.ONAIR }) ScreenPrefs.setShowOnAirToday(ctx, true)   // put on Home by hand: then it shows
                        if (changed) HomeLayoutPrefs.save(ctx, if (list.map { it.tile to it.size } == HomeArrangement.editable(withLive).map { it.tile to it.size }) null else list)
                        editing = false
                    },
                    onCancel = { editing = false },
                    // Where each tile will stand on Home: which screen, and whether it is a line there.
                    screens = if (!oneColumn || !snapOn) null else { list ->
                        val all = unitsOf(list, true, {}, {}); val room = this@BoxWithConstraints.maxHeight - pad.calculateTopPadding() - pad.calculateBottomPadding(); val wide = this@BoxWithConstraints.maxWidth - startPad - endPad
                        val u = homeOrder(all, wide, room, wc.gap, scaleNow, true).map { all[it] }
                        val w = homeWindows(u, wide, room, wc.gap, scaleNow, true); val stops = FitPlan.screens(w); val out = HashMap<HomeTile, Pair<Int, Boolean>>()
                        // The first of the screens a long swipe makes that has it.
                        for ((n, k) in stops.withIndex()) for (i in w[k].from until w[k].to) for (t in HomeTile.entries) if (t !in out && t.name in u[i].id.removeSuffix("+").split('+')) out[t] = n + 1 to (u[i].styles[w[k].styleOf(i)] == "LINE" && u[i].styles[0] != "LINE")
                        stops.size to out
                    },
                )
            } else {
            val cols = HomeArrangement.columns(HomeLayoutPrefs.items(), shape, edited, withLiveGrid)
            val two = landscape && snapOn && HomeLayoutPrefs.items().any { it.size == TileSize.JUMBO }
            val arrangeLink: @Composable () -> Unit = { ArrangeLink { haptic.performHapticFeedback(HapticFeedbackType.LongPress); editing = true } }
            Row(Modifier.fillMaxSize()) {
                if (rail != null) HomeRail(rail, ins.left, ins.top + wc.top, ins.bottom + wc.bottom, openers)
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (two) Row(Modifier.fillMaxSize()) {
                        // Half the screen each (user, 27 Dec 2026): two stacks beside each other, each swiped by itself, so any two tiles can stand together. The player is in the left one.
                        val (left, right) = org.beachsync.proto.JumboPlan.halves(HomeLayoutPrefs.items().filter { it.tile != HomeTile.LIVE || withLiveGrid || it.size == TileSize.JUMBO })
                        val from = pad.calculateLeftPadding(LayoutDirection.Ltr); val to = pad.calculateRightPadding(LayoutDirection.Ltr); val up = pad.calculateTopPadding(); val down = pad.calculateBottomPadding()
                        SnapHome(snap, unitsOf(left, true, {}, {}), androidx.compose.foundation.layout.PaddingValues(start = from, end = 14.dp, top = up, bottom = down), wc.gap,
                            { PlayLine(seam, lib, playing?.first, silentS, s, rememberDock(seam, lib, playing, s, lockedByDownload, dueMissing, hearNs, cal, out.kind.label.lowercase(), mesh), lockedByDownload, listen, openArtist, openVisual, openSetList) }, Modifier.weight(1f), loop = AppLook.jumbo)
                        Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.cardBorder))
                        SnapHome(snapRight, unitsOf(right, false, {}, arrangeLink), androidx.compose.foundation.layout.PaddingValues(start = 14.dp, end = to, top = up, bottom = down), wc.gap, null, Modifier.weight(1f), loop = AppLook.jumbo)
                    } else when (shape) {
                        // Compact height: the play column (372 dp) and the rest, each scrolling on its own, a 1 dp divider between.
                        HomeShape.SPLIT -> Row(Modifier.fillMaxSize()) {
                            Box(Modifier.width(372.dp + pad.calculateLeftPadding(LayoutDirection.Ltr) + 6.dp).fillMaxHeight()) {
                                TileColumn(cols[0], wc.gap, Modifier.fillMaxSize().verticalScroll(scrollL).padding(start = pad.calculateLeftPadding(LayoutDirection.Ltr), end = 6.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding())) { renderGroup(it, false) }
                                TopScrim(Modifier.align(Alignment.TopCenter))
                            }
                            Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.cardBorder))
                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                Column(Modifier.fillMaxSize().verticalScroll(scrollR).padding(start = 12.dp, end = pad.calculateRightPadding(LayoutDirection.Ltr), top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding()), verticalArrangement = Arrangement.spacedBy(wc.gap)) {
                                    for (g in groupSmalls(cols[1])) key(g.first().uid) { renderGroup(g, false) }
                                    arrangeLink()
                                }
                                TopScrim(Modifier.align(Alignment.TopCenter))
                            }
                        }
                        else -> if (oneColumn && snapOn) SnapHome(
                            snap, unitsOf(cols[0], true, { if (rail == null && !landscape) HomeTopBar(openers) }, arrangeLink), pad, wc.gap,
                            { PlayLine(seam, lib, playing?.first, silentS, s, rememberDock(seam, lib, playing, s, lockedByDownload, dueMissing, hearNs, cal, out.kind.label.lowercase(), mesh), lockedByDownload, listen, openArtist, openVisual, openSetList) }, loop = AppLook.jumbo,
                        ) else Box(Modifier.fillMaxSize()) {
                            Column(Modifier.fillMaxSize().verticalScroll(scrollL).padding(pad), verticalArrangement = Arrangement.spacedBy(wc.gap)) {
                                if (rail == null && !landscape) HomeTopBar(openers)
                                // Medium: the station line runs across both columns.
                                if (shape == HomeShape.TWO) key(HomeTile.STATION) { renderGroup(listOf(HomeItem(HomeTile.STATION)), false) }
                                if (shape == HomeShape.ONE) for (g in groupSmalls(cols[0])) key(g.first().uid) { renderGroup(g, true) }
                                else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(wc.gap, Alignment.CenterHorizontally)) {
                                    val colMax = if (shape == HomeShape.TWO) 560.dp else 440.dp
                                    for (c in 0 until shape.columns) TileColumn(cols[c], wc.gap, Modifier.weight(1f).widthIn(max = colMax).align(Alignment.Top)) { renderGroup(it, false) }
                                }
                                arrangeLink()
                            }
                            TopScrim(Modifier.align(Alignment.TopCenter))
                        }
                    }
                }
            }
            }
        }
        ChannelOverlays(chUi, state, actions)
        if (soundOpen) SoundSheet(state, actions, l, chUi, look) { soundOpen = false }
        BottomScrim(Modifier.align(Alignment.BottomCenter))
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
        SeamPortalLayer(seam)
        if (shareOpen) StationShareSheet(state.stationKey, lib, playing?.first, silentS, { shareOpen = false }) { link -> shareOpen = false; qrLink = link }
        qrLink?.let { WebQrSheet(it) { qrLink = null } }
        KeetChatSheets(keet)
        if (CityPick.open) CityPickSheet()
        FireflyColourSheet(lib)
    } }
}

/** The station line: nym and listeners left, ellipsised; the source chip right. Tap for the swarm, hold for the test bench (as before). */
@Composable
private fun StationLineV2(key: String, mesh: MeshView?, openSwarm: () -> Unit, openBench: () -> Unit) {
    // The station's name, as the count after it is of its listeners; this phone's own is in Settings, You (user, 27 Dec 2026).
    val nym = if (key.isEmpty()) "Brocast" else stationNamed(key, mesh != null)
    val listening = if (key.isEmpty()) "no station yet" else mesh?.let { listenerWords(it) } ?: "not connected yet"
    val quiet = StationQuiet.quiet   // a count from a day ago says nothing (hand-off 95 §5)
    // FROM STATION while a station seed is connected, FROM LISTENERS on listeners alone, LOOKING with neither (h81's chip).
    val (chip, tint) = when {
        mesh == null -> "LOOKING" to Ink.muted
        mesh.stations.isNotEmpty() -> "FROM STATION" to Ink.accent
        mesh.listenerPeers.isNotEmpty() -> "FROM LISTENERS" to Ink.accent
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
            if (!quiet) BasicText(" · $listening", Modifier.weight(1f, fill = false), Tokens.Text.small.style(Ink.muted).copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
        BasicText("● $chip", Modifier.background(tint.copy(alpha = 0.08f), pill).border(Tokens.Stroke.control.dp, tint, pill).padding(horizontal = 8.dp, vertical = 3.dp), Tokens.Text.valueSmall.style(tint).copy(fontSize = 10.sp, letterSpacing = 0.04.em), maxLines = 1)
    }
}

/** For seven days after a station's change of name: the new one, and what it was (hand-off 95 §3). */
@Composable
internal fun WasLine(c: NameChange) {
    val ctx = LocalContext.current
    val (old, new) = remember(c.to) { org.beachsync.proto.StationHistory.nym(ctx, c.from)?.let(::nymCase) to org.beachsync.proto.StationHistory.nym(ctx, c.to)?.let(::nymCase) }
    if (old != null && new != null) BasicText("$new · was $old", style = Tokens.Text.small.style(Ink.muted).copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Now playing, compact (h84 §3): 84 dp photo with no flag, title 17 bold, one 22 dp flag beside the artist, caps country and length, one chip row. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun NowPlayingCompact(state: BenchState, lib: LibraryStore?, item: LibraryItem?, silentS: Long, chUi: ChannelUi, headphones: Boolean, openArtist: () -> Unit, openKept: () -> Unit, openSetList: () -> Unit, s: Session?) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.cardBorder, shape).padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 2.dp)) {   // the chips' touch targets already leave ~9 dp below
        Row(Modifier.fillMaxWidth()) {
            ArtistThumb(lib, item, 84.dp, emptyList(), openArtist)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // Wraps to two lines rather than scrolling or cutting (user, 6 Dec); ellipsis only past two.
                BasicText(item?.let { org.beachsync.proto.setName(it.title, it.artist.ifEmpty { lib?.artistOf(it.id)?.first.orEmpty() }) }?.ifEmpty { null } ?: s?.stream?.manifest?.source?.ifEmpty { null } ?: org.beachsync.proto.PearsEngine.STATION_NAME, Modifier.semantics { heading() }, Tokens.Text.screenTitle.style().copy(fontSize = 17.sp, fontWeight = FontWeight.Bold, lineHeight = 20.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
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

/** What stands at the top of the player when it has the whole screen: the buttons, the station and its messages. */
internal val LocalJumboTop = androidx.compose.runtime.compositionLocalOf<@Composable () -> Unit> { {} }

/** `☰ 25 of 25 ›`: the Set list as a chip in the Now playing row (h84: the separate Set list row goes). */
@Composable
private fun SetListChip(lib: LibraryStore?, open: () -> Unit) {
    val have = lib?.haveSets ?: 0
    val total = lib?.totalSets ?: 0
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    BasicText(
        if (total > 0) "☰ $have of $total ›" else "☰ Set list ›",
        Modifier.height(Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = open).padding(vertical = 9.dp).border(Tokens.Stroke.card.dp, Ink.cardBorder, shape).padding(horizontal = 9.dp, vertical = 4.dp)
            .semantics { contentDescription = if (total > 0) "Set list: $have of $total sets on this phone. Opens the set list" else "Set list. Opens the set list" },
        Tokens.Text.badge.style(Ink.text).copy(fontSize = 10.5.sp, letterSpacing = 0.04.em), maxLines = 1,
    )
}

/** h84 constellation colours: GPS cyan, Galileo violet, GLONASS coral, BeiDou yellow; others grey. */
internal fun satColour(s: Sat): Color = when (s.system) {
    1 -> Color(Tokens.Colors.laneNet)
    6 -> Color(Tokens.Colors.laneOutput)
    3 -> Color(Tokens.Colors.laneScreen)
    5 -> Color(Tokens.Colors.laneAudio)
    else -> Ink.muted
}

internal fun setTime(s: Long) = if (s >= 3600) "%d:%02d:%02d".format(Locale.ROOT, s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(Locale.ROOT, s / 60, s % 60)

/** MESH tile: peers, and the receive rate with where the music comes from. */
private fun meshGlance(v: MeshView?): Pair<String, String> {
    if (v == null) return "—" to "not connected"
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
        modifier.fillMaxHeight().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.cardBorder, shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp)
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

/** BL-162's one line for Sync (h87 §4): the headline only. */
@Composable
internal fun SyncOneLine(hearNs: Double, plays: Boolean, open: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.tile.dp)
    Row(Modifier.fillMaxWidth().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.cardBorder, shape).clickable(role = Role.Button, onClick = open).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText("SYNC", style = Tokens.Text.cardLabel.style())
        Spacer(Modifier.width(10.dp))
        BasicText(if (hearNs.isNaN()) "Getting time…" else (if (plays) "You hear it within ±" else "You’d hear it within ±") + fmtDuration(hearNs), Modifier.weight(1f), Tokens.Text.bodyStrong.style(Ink.accent), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText("›", style = Tokens.Text.small.style(Ink.muted))
    }
}

/** h87 §1: the text button at the very bottom of Home. */
@Composable
internal fun ArrangeLink(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick), Alignment.Center) {
        BasicText("Arrange this screen", style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 13.sp))
    }
}

/**
 * h87 §1: holding a tile's label for 0.5 s starts edit mode. Watches the first 34 dp of the tile without consuming anything, so taps and the
 * other holds (beat strip, Stereo chip) keep working; when it fires the tile is replaced by edit mode, so the release does not click.
 */
internal fun Modifier.holdLabelToEdit(onHold: () -> Unit): Modifier = pointerInput(Unit) {
    val limit = 34.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.position.y > limit) return@awaitEachGesture
        val held = withTimeoutOrNull(500L) {
            var ok = true
            while (ok) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.changes.none { it.pressed } || e.changes.any { (it.position - down.position).getDistance() > viewConfiguration.touchSlop }) ok = false
            }
        }
        if (held == null) onHold()
    }
}

/** What Home loses with [t] as a line instead of a tile, against a screen more to swipe (8). Null: never by itself. */
internal fun shrinkCost(t: HomeTile): Float? = when (t) {
    HomeTile.LOCAL -> 5f; HomeTile.SOURCES, HomeTile.MESH -> 4f; HomeTile.BEAT -> 2.5f; HomeTile.REACT, HomeTile.SYNC -> 2f; HomeTile.PARTY, HomeTile.RECEIVING, HomeTile.NEWS -> 1.5f; HomeTile.ONAIR -> 1f; else -> null
}

/** About how high a tile is, in dp, until it has been on this phone's screen once. */
internal fun guessHigh(t: HomeTile, z: TileSize, plays: Boolean): Int = when (z) {
    TileSize.LINE -> when (t) { HomeTile.PLAY -> 72; HomeTile.BEAT -> if (plays) 44 else 0; HomeTile.LOCAL, HomeTile.SOURCES -> 50; HomeTile.REACT -> 50; HomeTile.NEWS -> 56; HomeTile.RECEIVING -> 0; else -> 44 }
    TileSize.SMALL -> 66
    TileSize.LARGE -> when (t) { HomeTile.PLAY -> 330; HomeTile.BEAT -> if (plays) 120 else 0; HomeTile.LOCAL -> 190; HomeTile.SOURCES -> 250; HomeTile.MESH -> 230; HomeTile.SYNC -> 230; HomeTile.REACT -> 150; HomeTile.PARTY -> 190; HomeTile.NEWS -> 170; HomeTile.ONAIR -> 150; HomeTile.RECEIVING -> 0; else -> 110 }
    else -> when (t) { HomeTile.PLAY -> if (plays) 330 else 244; HomeTile.LIVE -> if (z == TileSize.TALL) 380 else 196; HomeTile.BEAT -> if (plays) 84 else 0; HomeTile.LOCAL -> 164; HomeTile.SOURCES -> 298; HomeTile.TIME -> 260; HomeTile.MESH -> 198; HomeTile.SYNC -> 182; HomeTile.REACT -> 90
        HomeTile.PARTY -> 148; HomeTile.NEWS -> 122; HomeTile.AHEAD -> 66; HomeTile.SKY -> 300; HomeTile.PLACES -> 560; HomeTile.COURT -> 430; HomeTile.ONAIR -> 110; HomeTile.RECEIVING -> 0; else -> 46 }
}
