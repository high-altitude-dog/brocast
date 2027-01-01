package org.beachsync.proto.ui

import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/*
 * Home's Local time and Time sources tiles (hand-off 90, BL-184), in place of Time and sky while Test features are on. They read what the clock code
 * already publishes, on the UI thread: once a second, and five times a second only while one source is about to take over from another.
 */

private val HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val SS = DateTimeFormatter.ofPattern(":ss", Locale.ROOT)
private val GMT = DateTimeFormatter.ofPattern("HH:mm:ss 'GMT · 'EEE d MMM", Locale.UK).withZone(ZoneId.of("UTC"))
private val SUBTILE = Color(0xFF0E1217)

@Composable
internal fun calm(): Boolean { val ctx = LocalContext.current; return remember { reducedMotion(ctx) } || ScreenPrefs.noFlashing }

/** One glow for each second of flowtime, 300 ms, shared by the seconds digits and the dot of the source in charge. Read it only while drawing, so a glow never recomposes a tile. */
@Composable
internal fun secondPulse(boot: Long, on: Boolean): () -> Float {
    val glow = remember { Animatable(0f) }
    val still = calm()
    LaunchedEffect(boot, on) { if (on && !still) { glow.snapTo(1f); glow.animateTo(0f, tween(300, easing = LinearOutSlowInEasing)) } else glow.snapTo(0f) }
    return remember { { glow.value } }
}

private fun stateColour(mode: ClockMode?) = when (mode) { null -> Ink.muted; ClockMode.HOLD -> Ink.warn; else -> Ink.accent }
internal fun fedBy(mode: ClockMode) = when (mode) { ClockMode.GPS -> "satellites"; ClockMode.NTP -> "internet"; ClockMode.PEER -> "nearby"; ClockMode.HOLD -> "hold" }

/** 0 to 1 every [ms], some 20 times a second and only in view: enough for a slow sweep, a third of the drawing, and none for a tile nobody sees. */
@Composable
internal fun rememberTurn(ms: Int): State<Float> {
    val at = remember { mutableFloatStateOf(0f) }; val seen by rememberUpdatedState(inView.current); val busy by rememberUpdatedState(inFlight.current)
    LaunchedEffect(ms) { while (true) { if (seen() && !busy()) { withFrameNanos { at.floatValue = (it / 1_000_000L % ms) / ms.toFloat() }; delay(38) } else delay(120) } }
    return at
}

/** The flood on Home's clock now, for the source boxes that flash with it, wherever they are. */
internal object HomeFlood { var run by mutableStateOf<FloodRun?>(null) }

/** A clock tile as a whole screen: Local time's digits, or one of the other faces. Where Home gives no screen it is a high card, like any tile made for one. */
@Composable
internal fun ClockTile(l: org.beachsync.proto.ui.look.Listening, face: ClockFace, open: () -> Unit) {
    @Composable fun tile() = LocalTimeTile(l.boot, l.hearNs, line = false, l.s?.gaps, lib = l.lib, from = l.playing?.first?.id?.let { l.lib?.artistOf(it)?.second?.firstOrNull() }, face = face, open = open)
    if (LocalRoom.current == null) JumboCard { CompositionLocalProvider(LocalClockCard provides true) { tile() } } else tile()
}

/** Local time: flowtime, what feeds it and how closely it would be heard. [line]: the one-row size. */
/** The phone's time zone by its city, as Android names it ("Vancouver"), or null for one without (user, 7 Dec: the city, not the offset). */
internal fun zoneCity(z: ZoneId): String? = z.id.takeIf { '/' in it && !it.startsWith("Etc/") }?.substringAfterLast('/')?.replace('_', ' ')?.ifBlank { null }

@Composable
internal fun LocalTimeTile(boot: Long, hearNs: Double, line: Boolean, gaps: SoundGaps? = null, small: Modifier? = null, lib: LibraryStore? = null, from: String? = null, face: ClockFace = ClockFace.DIGITS, open: () -> Unit) {
    val fit = FlowTime.fit(); val mode = FlowTime.shown(boot)
    val synced = fit != null && mode != null
    val now = if (synced) Instant.ofEpochSecond(0, fit!!.utcAt(boot)) else Instant.now()   // before any source, the phone's own clock, said as such
    val zone = ZoneId.systemDefault()
    val off = zone.rules.getOffset(now).totalSeconds; val m = abs(off) / 60
    val gmt = "GMT" + if (off == 0) "" else (if (off < 0) "−" else "+") + m / 60 + if (m % 60 != 0) ":%02d".format(Locale.ROOT, m % 60) else ""
    val tint by animateColorAsState(stateColour(mode), tween(300), label = "edge")
    val pulse = secondPulse(boot, synced)
    val err = fit?.let { "±" + fmtDuration(it.errAt(boot)) } ?: ""
    val note = when {
        !synced -> "music waits for a time source"
        mode == ClockMode.HOLD -> "running on the last ${FlowTime.chosen?.let { if (it == Source.GPS) "satellite" else if (it == Source.NTP) "internet" else "borrowed" }} fit"
        mode == ClockMode.PEER -> "borrowed from ${FlowTime.peerNym?.let(::nymCase) ?: "a phone nearby"}"
        hearNs.isNaN() -> "getting time"
        else -> "you'd hear it within ±" + fmtDuration(hearNs)
    }
    val town = cityByClock(zone)
    val talk = "Local time ${DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(zone).format(now)}, ${town ?: gmt}. " + (if (synced) "Fed by ${fedBy(mode!!)}, $err. " else "The phone's own clock, not synced. ") + note + ". Opens Time signals."
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    // The clock floods with the colour of whatever feeds it, once there is a source at all ("Time floods in"). A whole screen has no place among the other tiles: each source's colour comes from its own side.
    val room = LocalRoom.current
    val fills = room == null || org.beachsync.proto.ClockSwipe.fills(face)
    val flood = if (fills) rememberClockFlood(if (room == null) FloodMap.home else null, false, 60, 200L, Flood.GAP_NS, gaps).takeIf { synced } else null
    // Several clock tiles can stand on Home: the sources flash with the one in view.
    val sight = inView.current
    SideEffect { if (fills && (room == null || sight())) HomeFlood.run = flood }
    DisposableEffect(Unit) { onDispose { if (fills && HomeFlood.run === flood) HomeFlood.run = null; if (room == null) FloodMap.home.clock = null } }
    val base = (if (flood != null) Modifier.fillMaxWidth().flood(flood, Tokens.Radius.card, Ink.surface, Ink.border) else Modifier.fillMaxWidth().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape))
        .drawBehind { if (synced && flood == null) drawRoundRect(tint, Offset(0f, 14.dp.toPx()), Size(3.dp.toPx(), size.height - 28.dp.toPx()), CornerRadius(1.5.dp.toPx())) }
        .clickable(role = Role.Button, onClick = open).clearAndSetSemantics { contentDescription = talk }
    val density = LocalDensity.current
    // The wave runs behind the words: a dark edge round each letter keeps them readable where it crosses.
    val lift = if (flood != null) Shadow(Ink.surface, Offset.Zero, density.density * 5) else null
    fun digits() = buildAnnotatedString {
        append(HM.withZone(zone).format(now))
        withStyle(SpanStyle(color = if (!synced) Ink.faint else if (line) Ink.text else tint.copy(alpha = 0.8f))) { append(SS.withZone(zone).format(now)) }
    }
    // The glow is a second copy of the seconds, laid over them and faded.
    @Composable
    fun Clock(sp: Float) = Box {
        val style = Tokens.Text.clock.style(if (synced) Ink.text else Ink.muted).copy(fontSize = sp.sp, shadow = lift)
        BasicText(digits(), style = style, maxLines = 1, softWrap = false)
        if (synced && !line && flood == null) BasicText(buildAnnotatedString {
            withStyle(SpanStyle(color = Color.Transparent)) { append(HM.withZone(zone).format(now)) }
            withStyle(SpanStyle(color = tint, shadow = Shadow(tint, Offset.Zero, sp * density.density * 0.35f))) { append(SS.withZone(zone).format(now)) }
        }, Modifier.graphicsLayer { alpha = pulse() }, style, maxLines = 1, softWrap = false)
    }
    if (small != null) {
        Column(small.then(base).fillMaxHeight().padding(horizontal = 10.dp, vertical = 7.dp), Arrangement.spacedBy(1.dp)) {
            BasicText("TIME", style = Tokens.Text.cardLabel.style().copy(fontSize = 9.5.sp), maxLines = 1)
            BasicText(digits(), style = Tokens.Text.value.style(if (synced) Ink.text else Ink.muted).copy(fontSize = 16.sp), maxLines = 1, softWrap = false)
            BasicText(if (synced) err else "not synced", style = Tokens.Text.small.style(if (flood != null) Ink.text else Ink.muted).copy(fontSize = 10.5.sp), maxLines = 1)
        }
        return
    }
    if (line) {
        Row(base.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Clock(20f)
            // Over a flood the words are white, as in the full tile: the source's own colour can't be read on itself.
            BasicText(gmt, Modifier.weight(1f), Tokens.Text.valueSmall.style(if (flood != null) Ink.text else Ink.muted).copy(fontSize = 11.sp, shadow = lift), maxLines = 1)
            if (synced) { Dot(tint, pulse); BasicText("${fedBy(mode!!)} $err", style = Tokens.Text.valueSmall.style(if (flood != null) Ink.text else tint).copy(fontSize = 11.sp, shadow = lift), maxLines = 1) }
            else BasicText("not synced", style = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 11.sp), maxLines = 1)
        }
        return
    }
    var wide by remember { mutableIntStateOf(0) }
    val sp = if (wide == 0) 44f else minOf(44f, wide / density.density / (8 * 0.62f) / density.fontScale)   // shrinks rather than wraps on a narrow column or a large font
    val ctx = LocalContext.current
    @Composable fun Digits(m: Modifier) = Column(m.padding(horizontal = 16.dp, vertical = 12.dp).onSizeChanged { wide = it.width }, Arrangement.spacedBy(6.dp)) {
        BasicText("LOCAL TIME · ${town ?: gmt}", style = Tokens.Text.cardLabel.style(), maxLines = 1)
        Clock(sp)
        BasicText(if (synced) GMT.format(now) else "phone clock · may be off by seconds", style = Tokens.Text.valueSmall.style(if (flood != null) Ink.textSecondary else Ink.muted).copy(fontSize = 11.5.sp, shadow = lift), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
        if (flood != null) BasicText("fed by ${fedBy(mode!!)} $err", style = Tokens.Text.valueSmall.style(Ink.text).copy(fontSize = 12.sp, shadow = lift), maxLines = 1)
        else if (synced) Row(Modifier.heightIn(min = 26.dp).background(tint.copy(alpha = 0.08f), pill).border(1.dp, tint.copy(alpha = 0.7f), pill).padding(start = 8.dp, end = 11.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Dot(tint, pulse); BasicText("fed by ${fedBy(mode!!)} $err", style = Tokens.Text.valueSmall.style(tint).copy(fontSize = 10.5.sp), maxLines = 1)
        } else Box(Modifier.heightIn(min = 26.dp).dashedEdge(Ink.faint, 13f).padding(horizontal = 11.dp), Alignment.CenterStart) { BasicText("phone clock · not synced", style = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 10.5.sp), maxLines = 1) }
        BasicText(note, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 11.sp, shadow = lift), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (room != null) {
        // The whole screen: hours and minutes as wide as it is, the seconds in the source's colour, and the flood from edge to edge. The other four faces have neither the flood nor its touches.
        val city = town ?: gmt; val plain = org.beachsync.proto.ui.look.NewLook.on
        ClockScreen(face, ClockFacts(synced, zone, fit?.errAt(boot) ?: Double.NaN, if (synced) "fed by ${fedBy(mode!!)} $err" else "phone clock, not synced", note, tint, lib, from), room, flood, gaps) { reader ->
            BoxWithConstraints(Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = talk; onClick("open Time signals") { open(); true }; reader() }, Alignment.CenterStart) {
                val huge = minOf(maxWidth.value / (5 * 0.61f), maxHeight.value / 3.4f) / density.fontScale
                fun face(tint: Color) = Tokens.Text.clock.style(tint).copy(fontSize = huge.sp, lineHeight = (huge * 0.96f).sp, shadow = lift)
                // The font keeps room above and below its figures; at this size that's a hole between the lines.
                val snug = Modifier.layout { m, c -> val p = m.measure(c); val cut = (huge * 0.16f).sp.roundToPx(); layout(p.width, (p.height - 2 * cut).coerceAtLeast(0)) { p.place(0, -cut) } }
                Column {
                    BasicText(if (plain) "$city, ${DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK).withZone(zone).format(now)}" else "LOCAL TIME · $city ›", Modifier.clickable(role = Role.Button, onClick = open).padding(vertical = 10.dp), if (plain) Tokens.Text.body.style(Ink.textSecondary) else Tokens.Text.cardLabel.style(Ink.textSecondary), maxLines = 1)
                    BasicText(HM.withZone(zone).format(now), snug, style = face(if (synced) Ink.text else Ink.muted), maxLines = 1, softWrap = false)
                    BasicText(SS.withZone(zone).format(now).drop(1), snug, style = face(if (synced) tint else Ink.faint), maxLines = 1, softWrap = false)
                    Column(Modifier.padding(top = 18.dp), Arrangement.spacedBy(6.dp)) {
                        BasicText(if (synced) GMT.format(now) else "phone clock · may be off by seconds", style = Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 15.sp, shadow = lift), maxLines = 1)
                        if (synced) BasicText("fed by ${fedBy(mode!!)} $err", style = Tokens.Text.valueSmall.style(Ink.text).copy(fontSize = 15.sp, shadow = lift), maxLines = 1)
                        BasicText(note, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 14.sp, shadow = lift), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        return
    }
    Box((if (flood != null) Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).clearAndSetSemantics { contentDescription = talk } else base).semantics { customActions = listOf(CustomAccessibilityAction("Next clock face") { ClockFaces.next(ctx, 1); true }, CustomAccessibilityAction("Previous clock face") { ClockFaces.next(ctx, -1); true }) }, propagateMinConstraints = true) {
        ClockPager(ClockFacts(synced, zone, fit?.errAt(boot) ?: Double.NaN, if (synced) "fed by ${fedBy(mode!!)} $err" else "phone clock, not synced", note, tint, lib, from), under = if (flood != null) Modifier.flood(flood, Tokens.Radius.card, Ink.surface, Ink.border) else Modifier, away = flood?.let { { WideFlood(it, Ink.surface, Tokens.Radius.card, Ink.border) } }) { Digits(Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun Dot(tint: Color, pulse: () -> Float) = Canvas(Modifier.size(14.dp)) {
    val glow = pulse()
    if (glow > 0f) drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.7f * glow), Color.Transparent), center, 9.dp.toPx()), 9.dp.toPx())
    drawCircle(tint, 4.dp.toPx())
}

private fun Modifier.dashedEdge(c: Color, radiusDp: Float) = drawBehind {
    drawRoundRect(c, cornerRadius = CornerRadius(radiusDp.dp.toPx()), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
}

/** The four sources as the tiles say them, with what's behind them. [news]: spoken at a take-over's start and at the switch. */
internal class SourcesNow(val now: Long, val mode: ClockMode?, val chosen: Source?, val tiles: List<SourceTile>, val sats: List<Sat>, val places: Int, val since: Long, val news: String)

/** Once a second with [boot], five times a second while one source is taking over. Both Homes read it. */
@Composable
internal fun rememberSources(state: BenchState, boot: Long): SourcesNow {
    val ctx = LocalContext.current
    val s = state.session
    val gps = s?.gps ?: state.idleGps
    val ntp = s?.ntp ?: ClockRounds.idleNtp
    val mesh = PearsEngine.view
    // While one source is taking over, five looks a second; otherwise the tile's own second is enough.
    var at by remember { mutableLongStateOf(boot) }
    var lost by remember { mutableStateOf<Source?>(null) }
    var news by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        var rival: Source? = null; var inCharge = FlowTime.chosen; var lostAt = 0L
        while (true) {
            val now = Session.nowBoot(); val r = FlowTime.challenger; val c = FlowTime.chosen
            if (r != null && r != rival) news = "${sourceName(r).replaceFirstChar { it.uppercase() }} taking over in 10 seconds."
            if (c != null && inCharge != null && c != inCharge) news = "${sourceName(c).replaceFirstChar { it.uppercase() }} in charge."
            if (rival != null && r == null && c == inCharge) { lost = rival; lostAt = now }
            if (lost != null && (now - lostAt > 3_000_000_000L || r != null)) lost = null
            if (r != null || rival != null || lost != null) at = now
            rival = r; inCharge = c
            delay(if (r != null || lost != null) 200 else 500)
        }
    }
    val now = maxOf(boot, at)
    val g = FlowTime.gps; val n = FlowTime.ntp; val p = FlowTime.peer; val mode = FlowTime.shown(now); val chosen = FlowTime.chosen
    val sats = if (gps != null && gps.active) gps.sats else emptyList()
    val since = FlowTime.challengerSince
    val places = remember(NtpServers.mode, NtpServers.chosen, NtpServers.added) { val pool = NtpServers.pool().toHashSet(); placesOf(NtpServers.hosts, NtpServers.added).count { x -> x.hosts.any { it in pool } } }
    val lan = mesh?.peers?.filter { !it.station && it.path == "lan" }.orEmpty()
    val tiles = sourceTiles(SourceFacts(
        mode, chosen, g?.errAt(now), n?.errAt(now), p?.errAt(now), FlowTime.challenger, if (since > 0) (now - since) / 1e9 else 0.0, lost,
        state.satellitesOn(ctx), FlowTime.gpsVetoed && n != null, FlowTime.gpsSeen(now), sats.count { it.used }, sats.size, if (g != null) ((now - FlowTime.lastInputBoot(Source.GPS)) / 1e9).coerceAtLeast(0.0) else null,
        FlowTime.netUp, FlowTime.ntpLive(now), places, NtpClient.board?.takeIf { it.method != "none" }?.used, ntp?.rttMs?.takeIf { !it.isNaN() }, if (g != null && n != null) abs(g.utcAt(now) - n.utcAt(now)).toDouble() else null,
        mesh != null, FlowTime.peerNym?.let(::nymCase), lan.map { it.nym?.let(::nymCase) ?: "a phone nearby" }, if (chosen != null) (now - FlowTime.lastInputBoot(chosen)) / 1e9 else 0.0,
    ))
    return SourcesNow(now, mode, chosen, tiles, sats, places, since, news)
}

/** The four sources: who sets the time, who is about to, and the live sky. */
@Composable
internal fun TimeSourcesTile(state: BenchState, boot: Long, openSignals: () -> Unit, openSatellites: () -> Unit) {
    val src = rememberSources(state, boot)
    val now = src.now; val mode = src.mode; val chosen = src.chosen; val tiles = src.tiles; val sats = src.sats; val since = src.since; val news = src.news
    val pulse = secondPulse(boot, mode != null)
    val ring = FlowTime.challenger?.let { ((now - since) / 1e10).toFloat().coerceIn(0f, 1f) } ?: 0f
    var wide by remember { mutableIntStateOf(0) }
    val big = wide / LocalDensity.current.density >= 400
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Column(Modifier.fillMaxWidth().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape).onSizeChanged { wide = it.width }.padding(start = 12.dp, end = 12.dp, bottom = 10.dp), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // The countdown is told at its start and at the switch, not every second.
            BasicText("TIME SOURCES", Modifier.weight(1f).clearAndSetSemantics { contentDescription = "Time sources. $news"; liveRegion = LiveRegionMode.Polite }, Tokens.Text.cardLabel.style())
            val err = FlowTime.fit()?.let { "±" + fmtDuration(it.errAt(now)) } ?: "—"
            Row(Modifier.heightIn(min = 40.dp).clickable(role = Role.Button, onClick = openSignals).clearAndSetSemantics { contentDescription = "Flowtime, $err. Opens Time signals." }, verticalAlignment = Alignment.CenterVertically) {
                BasicText(buildAnnotatedString { append("flowtime "); withStyle(SpanStyle(color = Ink.text)) { append("$err ›") } }, style = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 11.5.sp), maxLines = 1)
            }
        }
        // Internet, Nearby and Hold side by side, the sky beneath them (user, 26 Dec 2026).
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
            for (t in tiles.drop(1)) {   // each opens Flowtime adjudication, first on Time signals (hand-off 96)
                val holding = t.kind == SourceKind.HOLD && t.word == SourceWord.IN_CHARGE
                Subtile(t, pulse, ring, Modifier.weight(1f).fillMaxHeight(), openSignals, narrow = true) {
                    BasicText(t.detail, style = Tokens.Text.small.style(if (t.word == SourceWord.TAKING_OVER) Ink.cyan else if (holding) Ink.warn else Ink.muted).copy(fontSize = 10.5.sp, lineHeight = 13.5.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (holding && chosen != null) FlowTime.fit()?.let { HoldLine(it, FlowTime.lastInputBoot(chosen), now) }
                }
            }
        }
        val sat = tiles[0]
        Row(Modifier.fillMaxWidth()) {
            val dp by animateDpAsState((if (big) 112 else if (sat.word == SourceWord.IN_CHARGE) 96 else 84).dp, tween(300), label = "sky")
            Subtile(sat, pulse, ring, Modifier.fillMaxWidth(), openSatellites, beside = { SourceSky(sats, sat.word, now, Modifier.size(dp)) }) {
                BasicText(sat.detail, style = Tokens.Text.small.style(Ink.text).copy(fontSize = 10.5.sp), maxLines = 2)
                sat.second?.let { BasicText(it, style = Tokens.Text.small.style(when (sat.secondTone) { SourceTone.STATE -> Ink.cyan; SourceTone.HINT -> Ink.warn; SourceTone.QUIET -> Ink.muted }).copy(fontSize = 10.5.sp), maxLines = 2) }
            }
        }
    }
}

/** One source: its name, its state in a word, its own ±, and [more]. The whole of it is the button. */
@Composable
private fun Subtile(t: SourceTile, pulse: () -> Float, ring: Float, modifier: Modifier, open: () -> Unit, narrow: Boolean = false, beside: (@Composable () -> Unit)? = null, more: @Composable ColumnScope.() -> Unit) {
    val flood = HomeFlood.run
    val lead = if (flood != null) sourceColour(t.kind) else if (t.kind == SourceKind.HOLD) Ink.warn else Ink.accent
    val tint by animateColorAsState(when (t.word) { SourceWord.IN_CHARGE -> lead; SourceWord.TAKING_OVER -> Ink.cyan; SourceWord.READY -> Ink.textSecondary; SourceWord.SEARCHING -> Ink.muted; SourceWord.OFF -> Ink.faint }, tween(300), label = "state")
    val fill by animateFloatAsState(when (t.word) { SourceWord.IN_CHARGE, SourceWord.TAKING_OVER -> 0.07f; else -> 0f }, tween(300), label = "fill")
    val shape = RoundedCornerShape(12.dp)
    val edge = when (t.word) { SourceWord.IN_CHARGE -> Modifier.border(1.5.dp, tint, shape); SourceWord.TAKING_OVER -> Modifier.border(1.dp, tint.copy(alpha = 0.55f), shape); SourceWord.OFF -> Modifier.dashedEdge(Ink.faint, 12f); else -> Modifier.border(1.dp, Ink.border, shape) }
    Row(modifier.heightIn(min = 64.dp).background(SUBTILE, shape).floodSource(flood, FloodMap.home, t.kind, 12f).background(tint.copy(alpha = fill), shape).then(edge).clickable(role = Role.Button, onClick = open).clearAndSetSemantics { contentDescription = sourceTalk(t) }.padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f).align(if (beside == null) Alignment.Top else Alignment.CenterVertically), Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText(t.kind.label.uppercase(), Modifier.weight(1f), Tokens.Text.cardLabel.style(if (t.word == SourceWord.OFF) Ink.faint else Ink.muted).copy(fontSize = 10.sp), maxLines = 1)
            if (narrow) Unit else if (t.word == SourceWord.IN_CHARGE) BasicText("↑ TIME", style = Tokens.Text.valueSmall.style(tint).copy(fontSize = 9.sp)) else BasicText("›", style = Tokens.Text.small.style(Ink.muted))
        }
        Row(Modifier.heightIn(min = 20.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            StateMark(t.word, tint, if (t.word == SourceWord.IN_CHARGE) pulse else null, if (t.word == SourceWord.TAKING_OVER) ring else 0f)
            BasicText(t.word.text, style = Tokens.Text.bodyStrong.style(tint).copy(fontSize = if (narrow) (if (t.word == SourceWord.TAKING_OVER) 10.sp else 12.sp) else 13.5.sp), maxLines = 1, softWrap = false)
        }
        t.errNs?.let { BasicText("±" + fmtDuration(it), style = Tokens.Text.valueSmall.style().copy(fontSize = 12.sp), maxLines = 1) }
        more()
        }
        beside?.invoke()
    }
}

/** The dot before the word: filled, three dots while searching, dashed when off, and a ring that fills over the ten seconds before a take-over. */
@Composable
private fun StateMark(word: SourceWord, tint: Color, pulse: (() -> Float)?, ring: Float) {
    val still = calm()
    // It follows the clock while filling, and drains in 300 ms when the lead is lost.
    val shown by animateFloatAsState(if (still) floor(ring * 10) / 10 else ring, if (still) snap() else tween(if (word == SourceWord.TAKING_OVER) 200 else 300, easing = LinearEasing), label = "ring")
    Canvas(Modifier.size(if (word == SourceWord.TAKING_OVER || shown > 0.01f) 20.dp else 14.dp)) {
        val u = density
        when (word) {
            SourceWord.SEARCHING -> for (i in 0..2) drawCircle(tint.copy(alpha = 1f - 0.3f * i), 1.4f * u, Offset(center.x + (i - 1) * 4.5f * u, center.y))
            SourceWord.OFF -> drawCircle(tint, 4 * u, style = Stroke(1 * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2 * u, 2 * u))))
            else -> {
                val glow = pulse?.invoke() ?: 0f
                if (glow > 0f) drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.7f * glow), Color.Transparent), center, 9 * u), 9 * u)
                drawCircle(tint, 4 * u)
            }
        }
        if (shown > 0.01f) {
            val r = 8.5f * u
            drawCircle(Ink.cyan.copy(alpha = 0.25f), r, style = Stroke(2 * u))
            drawArc(Ink.cyan, -90f, 360f * shown, false, Offset(center.x - r, center.y - r), Size(2 * r, 2 * r), style = Stroke(2 * u))
        }
    }
}

/** Hold's own error since the last fit: it only grows. */
@Composable
internal fun HoldLine(fit: ClockFit, from: Long, now: Long) = Canvas(Modifier.padding(top = 2.dp).fillMaxWidth().height(20.dp)) {
    val a = fit.errAt(from); val b = fit.errAt(now); if (now <= from || b <= 0) return@Canvas
    val pad = 3.dp.toPx(); val path = Path()
    for (i in 0..20) {
        val e = fit.errAt(from + (now - from) / 20 * i)
        val x = pad + (size.width - 2 * pad) * i / 20; val y = size.height - pad - ((e - a) / (b - a).coerceAtLeast(b * 0.05)).toFloat().coerceIn(0f, 1f) * (size.height - 2 * pad)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        if (i == 20) drawCircle(Ink.warn, 1.8.dp.toPx(), Offset(x, y))
    }
    drawPath(path, Ink.warn, style = Stroke(1.4.dp.toPx()))
}

/** The live sky: satellites where they are, sized by strength, ringed in lime when they set the time. One that drops out fades over 30 s. */
@Composable
internal fun SourceSky(sats: List<Sat>, word: SourceWord, now: Long, modifier: Modifier) {
    val seen = remember { HashMap<Int, Pair<Sat, Long>>() }
    if (word == SourceWord.OFF) seen.clear()
    for (s in sats) seen[s.system * 1000 + s.svid] = s to now
    seen.values.removeAll { now - it.second > 30_000_000_000L }
    val drawn = seen.values.toList()
    val here = sats.mapTo(HashSet()) { it.system * 1000 + it.svid }
    val sweeping = word == SourceWord.SEARCHING && !calm()
    val turn = if (sweeping) rememberTurn(4_000) else null
    val lead = word == SourceWord.IN_CHARGE
    Canvas(modifier) {
        val c = center; val r = size.minDimension / 2 - 3.dp.toPx(); val thin = 1.dp.toPx()
        val grid = Ink.grid.copy(alpha = if (word == SourceWord.OFF) 0.45f else 1f)
        drawCircle(if (lead) Ink.accent else grid, r, c, style = Stroke(if (lead) 1.5f * thin else thin))
        drawCircle(grid, r / 2, c, style = Stroke(thin))
        drawLine(grid, Offset(c.x - r, c.y), Offset(c.x + r, c.y), thin); drawLine(grid, Offset(c.x, c.y - r), Offset(c.x, c.y + r), thin)
        turn?.let { t ->
            rotate(t.value * 360f, c) {
                drawArc(Brush.sweepGradient(0f to Color.Transparent, 0.18f to Ink.cyan.copy(alpha = 0.28f), 0.181f to Color.Transparent, center = c), 0f, 65f, true, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r))
            }
        }
        for ((s, at) in drawn) {
            val live = s.system * 1000 + s.svid in here
            val a = if (live) 1f else 1f - (now - at) / 3e10f
            val d = r * (90f - s.elevationDeg.coerceIn(0f, 90f)) / 90f; val az = Math.toRadians(s.azimuthDeg.toDouble())
            val p = Offset(c.x + d * sin(az).toFloat(), c.y - d * cos(az).toFloat())
            val rad = (2.2f + 2.6f * ((s.cn0DbHz - 15f) / 30f).coerceIn(0f, 1f)).dp.toPx(); val col = satColour(s).copy(alpha = a.coerceIn(0f, 1f))
            if (s.used && live) { drawCircle(col, rad, p); if (lead) drawCircle(Ink.accent, rad + 2.5.dp.toPx(), p, style = Stroke(thin)) }
            else drawCircle(col, rad, p, style = Stroke(1.3f * thin))
        }
    }
}
