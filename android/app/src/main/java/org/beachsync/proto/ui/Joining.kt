package org.beachsync.proto.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** What a station code or link says: the station, and the relay that helps reach it (or null). */
class StationCode(val key: String, val relay: String?) {
    companion object { fun parse(raw: String?): StationCode? = parseStationCode(raw)?.let { StationCode(it, parseStationRelay(raw)) } }
}

/**
 * Joining a station (hand-off 91 §4, BL-189): from a code to the first sound. A code can come from any app or web page, so opening one only shows whose it
 * is: nothing is saved, and nobody is contacted, until Listen is tapped. Behind Test features; without them a code opens the older sheet in Find a station.
 */
object JoinFlow {
    var code by mutableStateOf<StationCode?>(null)
        private set
    /** Listen was tapped: the music starts by itself as soon as it can. */
    var wanting by mutableStateOf(false)
    var keepTrying by mutableStateOf(false)
    /** When the station was asked for, in ms since boot; 0 before that. */
    var askedAt by mutableLongStateOf(0L)
        private set
    /** The run that was playing when the station changed: its sound isn't the new station's. */
    var old: Session? = null
        private set
    /** The station this code's has become, if it changed its name (hand-off 95 §4). */
    var movedTo by mutableStateOf<String?>(null)
    /** The station and relay before Listen, for Cancel. */
    var before: Pair<String, String>? = null
    private var readAt = 0L
    private var taps = 0
    private var questions = 0
    private val said = HashSet<String>()

    fun open(c: StationCode, onIt: Boolean) {
        code = c; wanting = false; keepTrying = false
        readAt = SystemClock.elapsedRealtime(); askedAt = if (onIt) readAt else 0L; old = null; movedTo = null; before = null
        taps = 1; questions = 0; said.clear()
        say("code", "Station code read")
    }
    fun asked(playing: Session?) { if (askedAt == 0L) { askedAt = SystemClock.elapsedRealtime(); old = playing } }
    /** Cancelled, and back on the station before. */
    fun unasked() { askedAt = 0L; old = null }
    fun close() { code = null; wanting = false; old = null; movedTo = null; before = null }
    /** An old code, and Join tapped: this is the station from here on. */
    fun follow() { val to = movedTo ?: return; code = StationCode(to, code?.relay); movedTo = null; askedAt = 0L; wanting = false }
    fun tap() { taps++ }
    /** Android put a question on the screen; counted only while joining. */
    fun question() { if (code != null) questions++ }

    /** One line in the event log, on this phone only, the first time [what] happens (§8). */
    fun say(what: String, text: String) {
        if (code == null || !said.add(what)) return
        val s = (SystemClock.elapsedRealtime() - readAt) / 1000.0
        val after = "%.1f s after the code".format(java.util.Locale.ROOT, s)
        PearsEngine.note(if (what == "code") text else if (what == "sound") text.replaceFirst(" · ", " $after · ") else "$text · $after", "Joining (hand-off 91): $taps taps, $questions Android questions so far")
    }
    fun firstSound() = say("sound", "FIRST SOUND · $taps ${if (taps == 1) "tap" else "taps"} · $questions ${if (questions == 1) "question" else "questions"}")
}

private fun seenInStep(ctx: Context) = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).getBoolean("inStepSeen", false)
/** Android's own Wi-Fi panel, over Brocast. */
internal fun openWifi(ctx: Context) = openSettings(ctx, Settings.Panel.ACTION_WIFI, Settings.ACTION_WIFI_SETTINGS)

private fun openSettings(ctx: Context, vararg actions: String) {
    for (a in actions) {
        val i = Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (a == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) i.data = Uri.fromParts("package", ctx.packageName, null)
        if (runCatching { ctx.startActivity(i) }.isSuccess) return
    }
}
internal fun openAppSettings(ctx: Context) = openSettings(ctx, Settings.ACTION_APPLICATION_DETAILS_SETTINGS)

private fun joinFacts(ctx: Context, state: BenchState, out: AudioOutput, onIt: Boolean, shownAtMs: Long): JoinFacts {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val caps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
    val now = SystemClock.elapsedRealtime(); val boot = SystemClock.elapsedRealtimeNanos()
    val asked = JoinFlow.askedAt > 0
    // Before Listen the engine is still on the station before, so nothing it says is about this one.
    val v = if (asked) PearsEngine.view else null
    val m = v?.moments
    val setList = asked && PearsEngine.listFor == JoinFlow.code?.key
    val am = ctx.getSystemService(AudioManager::class.java)
    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    return JoinFacts(
        asked, if (asked) (now - JoinFlow.askedAt) / 1000.0 else 0.0,
        online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true, wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
        found = m?.stageS?.get(0) != null || v?.peers?.isNotEmpty() == true, setList = setList, aheadS = v?.buffer?.aheadS ?: 0L,
        // Sets left from the station before are on this phone too: they only count once this station's own list is here.
        music = m != null && ((m.stageS[2] != null && setList) || (m.musicOnPhone && (setList || onIt))),
        keepTrying = JoinFlow.keepTrying,
        clock = if (FlowTime.fit() == null) null else FlowTime.shown(boot), clockMs = (FlowTime.fit()?.errAt(boot) ?: 0.0) / 1e6, clockWaitS = (now - shownAtMs) / 1000.0,
        satellites = state.satellites && state.locationAllowed(ctx), approximate = state.approximate && !state.locationAllowed(ctx),
        sound = when (out.kind) { OutputKind.HEADPHONES -> "Headphones"; OutputKind.PHONE_SPEAKER -> "This phone's speaker"; OutputKind.PORTABLE_SPEAKER -> "Speaker"; OutputKind.CAR -> "Car audio" },
        volume = if (am.isStreamMute(AudioManager.STREAM_MUSIC)) 0 else ceilPercent(am.getStreamVolume(AudioManager.STREAM_MUSIC), max),
    )
}

private fun ceilPercent(v: Int, max: Int) = if (v <= 0) 0 else (100.0 * v / max).roundToInt().coerceAtLeast(1)

/** What the switches show: with Test features on Play doesn't ask for Location, so satellites can be wanted and not allowed yet. */
internal fun BenchState.satellitesOn(ctx: Context) = satellites && locationAllowed(ctx)

/** Fine location, which satellites need, is allowed. */
internal fun BenchState.locationAllowed(ctx: Context) =
    ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

@Composable
fun JoiningScreen(state: BenchState, actions: BenchActions, openFind: () -> Unit, leave: () -> Unit) {
    Named(NameTag.JOINING)
    val code = JoinFlow.code ?: return
    val ctx = LocalContext.current
    val shownAt = remember(code) { SystemClock.elapsedRealtime() }
    val onIt = remember(code) { state.stationKey.trim().lowercase() == code.key }
    val playedBefore = remember(code) { state.session != null }
    val nym = remember(code) { StationHistory.nym(ctx, code.key)?.let(::nymCase) }
    var inStep by remember(code) { mutableStateOf(false) }
    val tick by rememberTick(500)
    val out = remember(tick / 2_000_000_000L) { actions.output() }
    val f = remember(tick, JoinFlow.askedAt, JoinFlow.keepTrying) { joinFacts(ctx, state, out, onIt, shownAt) }
    val plan = joinPlan(f)
    val close = { JoinFlow.close(); leave() }
    val refuse = { if (JoinFlow.askedAt > 0) actions.unjoinStation(evenToNone = true); close() }   // Not this one, to an old code's new station
    BackHandler { if (JoinFlow.movedTo != null) refuse() else close() }
    LaunchedEffect(code) { JoinFlow.say("name", "Joining ${nym ?: "a station"}") }
    LaunchedEffect(plan.music.state, plan.time.state, plan.sound.state) {
        if (plan.music.state == JoinState.DONE) JoinFlow.say("music", "Music ready")
        if (plan.time.state == JoinState.DONE) JoinFlow.say("time", "Time ready: ${plan.time.text.lowercase()}, ${plan.time.figure}")
        if (plan.sound.state == JoinState.DONE) JoinFlow.say("out", "Sound ready: ${plan.sound.text}")
    }
    val go = JoinFlow.wanting && plan.ready
    LaunchedEffect(go) { if (go && (state.session == null || state.session === JoinFlow.old)) actions.listenNow() }
    // The first sound: the audio thread publishes when the listener's ears get it.
    val s = state.session?.takeIf { it !== JoinFlow.old }
    val starting = go && s != null
    val heard = go && s != null && s.play.lastHeardBoot.let { last -> last != Long.MIN_VALUE && tick >= s.play.heardFromBoot && tick - last <= Playout.HEARD_GAP_NS }
    LaunchedEffect(heard) {
        if (!heard) return@LaunchedEffect
        JoinFlow.firstSound()
        if (seenInStep(ctx)) { close(); return@LaunchedEffect }
        ctx.getSharedPreferences("screen", Context.MODE_PRIVATE).edit().putBoolean("inStepSeen", true).apply()
        inStep = true
        delay(6000)
        close()
    }
    JoinFlow.movedTo?.let { to ->
        OldCodeScreen(code.key, to, state.stationKey.trim().lowercase() == to, {
            val found = JoinFlow.askedAt > 0   // the station said so just now; otherwise this phone had it in its history
            JoinFlow.tap(); JoinFlow.follow()
            JoinFlow.code?.let { c -> val playing = state.session; actions.joinStation(c); JoinFlow.asked(playing); JoinFlow.wanting = true
                if (found) StationHistory.renamed(ctx, code.key, c.key, c.relay) }
        }, refuse)
        return
    }
    if (inStep) { InStep(state, actions, tick, close); return }

    Box(Modifier.fillMaxSize().background(Ink.bg)) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            // Large text: the ring gives way first, then the page scrolls. Listen stays at the bottom.
            val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            val ring = if (plan.fixing) 0.dp else minOf(230.dp, maxHeight - (430 * scale).dp)
            Column(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.screenPaddingSide.dp)) {
                ScreenHeader("", close)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    if (ring >= 110.dp) PhoneRing(ring, filled = false)
                    BasicText(if (starting) "Starting" else if (plan.ready) "Ready when you are" else if (nym == null) "Joining a station" else "Joining $nym",
                        Modifier.semantics { heading() }, Tokens.Text.screenTitle.style().copy(fontSize = 26.sp, textAlign = TextAlign.Center))
                    if (plan.ready && nym != null) BasicText(nym, style = Tokens.Text.small.style(Ink.accent))
                    if (f.setList || (onIt && f.music)) OnNow(state)
                    Card(NameTag.IN_JOINING_STEPS) {
                        JoinRowView("Music", plan.music) { fix(it, ctx, openFind, close) { actions.setSatellites(true) } }
                        JoinRowView("Time", plan.time) { fix(it, ctx, openFind, close) { actions.setSatellites(true) } }
                        JoinRowView("Sound", plan.sound) { fix(it, ctx, openFind, close) { actions.setSatellites(true) } }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
                    val want = JoinFlow.wanting
                    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 58.dp).background(if (want) Ink.accent.copy(alpha = 0.12f) else Ink.accent, shape).border(Tokens.Stroke.control.dp, Ink.accent, shape)
                            .clickable(enabled = !starting, role = Role.Button) {
                                JoinFlow.tap()
                                if (want) { JoinFlow.wanting = false; if (!onIt && actions.unjoinStation()) JoinFlow.unasked() }
                                else { JoinFlow.say("listen", "Listen tapped"); val playing = if (onIt) null else state.session; actions.joinStation(code); JoinFlow.asked(playing); JoinFlow.wanting = true }
                            }.padding(horizontal = 16.dp, vertical = 10.dp),
                        Alignment.Center,
                    ) { BasicText(if (starting) "Starting" else if (want) "Starts by itself when it's ready" else "Listen", style = Tokens.Text.bodyStrong.style(if (want) Ink.accent else Ink.onAccent).copy(textAlign = TextAlign.Center)) }
                    BasicText(when {
                        starting -> "A few seconds more."
                        want -> if (playedBefore) "What's playing carries on until then. Tap to cancel." else "Tap to cancel."
                        plan.ready -> "Starts in a few seconds."
                        else -> "Usually 7 to 8 seconds from when you tap."
                    }, style = Tokens.Text.small.style(Ink.textSecondary).copy(textAlign = TextAlign.Center))
                }
            }
        }
    }
}

private fun fix(x: JoinFix, ctx: Context, openFind: () -> Unit, close: () -> Unit, askLocation: () -> Unit) {
    JoinFlow.tap()
    when (x) {
        JoinFix.OPEN_WIFI -> openWifi(ctx)
        // Android lets no app switch Wi-Fi off: its own panel does, over Brocast.
        JoinFix.USE_MOBILE -> openSettings(ctx, Settings.Panel.ACTION_INTERNET_CONNECTIVITY, Settings.ACTION_WIRELESS_SETTINGS)
        JoinFix.KEEP_TRYING -> JoinFlow.keepTrying = true
        JoinFix.OTHER_STATIONS -> { close(); openFind() }
        JoinFix.USE_SATELLITES -> askLocation()
        JoinFix.PRECISE -> openAppSettings(ctx)
        JoinFix.VOLUME_UP -> ctx.getSystemService(AudioManager::class.java).let { am -> runCatching {
            if (am.isStreamMute(AudioManager.STREAM_MUSIC)) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (0.4 * am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt().coerceAtLeast(1), 0)
        } }
    }
}

private fun fixWords(x: JoinFix) = when (x) {
    JoinFix.OPEN_WIFI -> "Open Wi-Fi"; JoinFix.USE_MOBILE -> "Turn Wi-Fi off"; JoinFix.KEEP_TRYING -> "Keep trying"; JoinFix.OTHER_STATIONS -> "Other stations"
    JoinFix.USE_SATELLITES -> "Use satellites"; JoinFix.PRECISE -> "Open settings"; JoinFix.VOLUME_UP -> "Turn it up to 40 %"
}

/** One of the three: busy, done, or missing with its fix open under it. */
@Composable
private fun JoinRowView(name: String, r: JoinRow, fix: (JoinFix) -> Unit) {
    val spin = if (r.state == JoinState.BUSY) rememberInfiniteTransition(label = name).animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "spin").value else 0f
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Box(Modifier.padding(top = 4.dp).size(26.dp), Alignment.Center) {
            when (r.state) {
                JoinState.DONE -> Box(Modifier.size(24.dp).background(Ink.accent, CircleShape), Alignment.Center) { BasicText("✓", style = Tokens.Text.small.style(Ink.onAccent)) }
                JoinState.MISSING -> Box(Modifier.size(24.dp).border(1.5.dp, Ink.warn, CircleShape), Alignment.Center) { BasicText("!", style = Tokens.Text.bodyStrong.style(Ink.warn)) }
                JoinState.BUSY -> Canvas(Modifier.size(22.dp)) { drawArc(Ink.accent, spin, 270f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round)) }
                JoinState.WAITING -> Box(Modifier.size(22.dp).border(1.5.dp, Ink.faint, CircleShape))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            // Heard once when it's done and at once when something's missing; the percentages aren't read out one by one.
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {
                contentDescription = "$name, ${r.text}" + (if (r.figure.isEmpty()) "" else ", ${r.figure.replace("±", "within ").replace(" %", " percent")}") + if (r.more.isEmpty()) "" else ". ${r.more}"
                if (r.state == JoinState.DONE || r.state == JoinState.MISSING) liveRegion = LiveRegionMode.Polite
            }) {
                Column(Modifier.weight(1f)) {
                    BasicText(name.uppercase(), style = Tokens.Text.cardLabel.style(Ink.textSecondary))
                    BasicText(r.text, style = Tokens.Text.body.style(if (r.state == JoinState.WAITING) Ink.textSecondary else Ink.text))
                    if (r.more.isNotEmpty()) BasicText(r.more, Modifier.padding(top = 4.dp), Tokens.Text.small.style(Ink.textSecondary))
                }
                if (r.figure.isNotEmpty()) BasicText(r.figure, Modifier.padding(start = 8.dp, top = 14.dp), Tokens.Text.valueSmall.style(if (r.state == JoinState.MISSING) Ink.warn else Ink.textSecondary))
            }
            if (r.fixes.isNotEmpty()) Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp)) { r.fixes.forEachIndexed { i, x -> SmallPill(fixWords(x), i == 0) { fix(x) } } }
        }
    }
}

@Composable
internal fun SmallPill(text: String, first: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    Box(Modifier.heightIn(min = 44.dp).then(if (first) Modifier.background(Ink.accent.copy(alpha = 0.12f), shape) else Modifier).border(1.dp, if (first) Ink.accent else Ink.border, shape)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp), Alignment.Center) { BasicText(text, style = Tokens.Text.bodyStrong.style(if (first) Ink.accent else Ink.text)) }
}

/** What's on air, once the station's own list is here. */
@Composable
private fun OnNow(state: BenchState) {
    val lib = state.library ?: return
    val set = shownAt(lib.editions, lib.dMs, FlowTime.fit()?.utcAt(Session.nowBoot()) ?: (System.currentTimeMillis() * 1_000_000L))?.first ?: return
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText("ON NOW", style = Tokens.Text.cardLabel.style(Ink.textSecondary))
        BasicText(set.title, style = Tokens.Text.bodyStrong.style(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (set.artist.isNotEmpty()) BasicText(set.artist, style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Always before Android's own question about Location: what it's for, and which answers work (§5). [ms]: how loose the time is now, or null without any. */
@Composable
internal fun LocationSheet(ms: Double?, close: () -> Unit, use: () -> Unit) = Sheet(close) {
    Named(NameTag.SHEET_LOCATION)
    BasicText("Tighter time, from satellites", Modifier.semantics { heading() }, Tokens.Text.screenTitle.style())
    BasicText("Satellites carry very exact time, and they work with no internet at all.", style = Tokens.Text.body.style())
    BasicText(if (ms != null && ms > 2) "From ±${kotlin.math.ceil(ms).toLong()} ms to about ±1 ms with a clear view of the sky." else "Within about ±1 ms with a clear view of the sky.", style = Tokens.Text.body.style())
    BasicText("Android calls this permission Location. Brocast only reads the time. Where you are stays on this phone.", style = Tokens.Text.body.style(Ink.textSecondary))
    BasicText("On Android's question, keep Precise and tap While using the app.", style = Tokens.Text.bodyStrong.style())
    PillButton("Continue", true, use)
    PillButton("Not now", false, close)
}

/** The first sound, once per phone: the empty place in the ring fills (§4). Both figures are this phone's own. */
@Composable
private fun InStep(state: BenchState, actions: BenchActions, boot: Long, carryOn: () -> Unit) {
    Named(NameTag.JOINED)
    val out = actions.output()
    val lag = (actions.savedCalibration(out) ?: actions.tableCalibration(out)).plusMinusMs * 1e6
    val (line, far) = inStepWords(PearsEngine.view?.others, (state.session?.syncErrorNs(boot, lag) ?: Double.NaN) / 1e6) { n -> if (n < 1000) "$n" else approxCount(n).removePrefix("≈ ") }
    Box(Modifier.fillMaxSize().background(Ink.bg)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = Tokens.Space.screenPaddingSide.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                PhoneRing(280.dp, filled = true)
                BasicText("You're in step", Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, Tokens.Text.screenTitle.style().copy(fontSize = 32.sp, textAlign = TextAlign.Center))
                if (line.isNotEmpty()) BasicText(line, style = Tokens.Text.body.style().copy(textAlign = TextAlign.Center))
                if (far.isNotEmpty()) BasicText(far, style = Tokens.Text.small.style(Ink.textSecondary).copy(textAlign = TextAlign.Center))
            }
            PillButton("Carry on", false, carryOn)
        }
    }
}

/**
 * Phones round the Brocast mark, lit together, with one place at the bottom for this one: dashed and empty, or [filled]. They dim and light 124 times a
 * minute; still with Reduce motion or No flashing.
 */
@Composable
internal fun PhoneRing(size: Dp, filled: Boolean) {
    val ctx = LocalContext.current
    val still = remember { reducedMotion(ctx) } || ScreenPrefs.noFlashing
    val glow = if (still) 1f else rememberInfiniteTransition(label = "ring").animateFloat(1f, 0.62f, infiniteRepeatable(tween(60_000 / 124, easing = LinearOutSlowInEasing)), label = "glow").value
    val fill by animateFloatAsState(if (filled) 1f else 0f, tween(if (still) 0 else 600, easing = FastOutSlowInEasing), label = "you")
    Column(Modifier.clearAndSetSemantics { contentDescription = if (filled) "A ring of phones lit together, yours among them" else "A ring of phones lit together, with one empty place" }, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(size)) {
            val c = Offset(this.size.width / 2, this.size.height / 2); val r = min(c.x, c.y)
            val w = r * 0.075f; val h = r * 0.14f; val round = CornerRadius(w * 0.3f)
            fun phone(deg: Float, at: Float, draw: androidx.compose.ui.graphics.drawscope.DrawScope.(Offset, Size) -> Unit) {
                val a = Math.toRadians(deg.toDouble())
                val p = Offset(c.x + at * sin(a).toFloat(), c.y - at * cos(a).toFloat())
                rotate(deg, p) { draw(Offset(p.x - w / 2, p.y - h / 2), Size(w, h)) }
            }
            for (i in 0 until 13) phone(i * 360f / 13, r * 0.58f) { o, s -> drawRoundRect(Ink.accent.copy(alpha = glow), o, s, round) }
            for (i in 1..21) phone(180f + i * 360f / 22, r * 0.9f) { o, s -> drawRoundRect(Ink.accent.copy(alpha = glow), o, s, round) }
            phone(180f, r * 0.9f) { o, s ->
                if (fill > 0f) drawRoundRect(Ink.accent.copy(alpha = glow * fill), o, s, round)
                drawRoundRect(Ink.text, o - Offset(w * 0.2f, w * 0.2f), Size(s.width + w * 0.4f, s.height + w * 0.4f), round,
                    style = Stroke(1.2.dp.toPx(), pathEffect = if (fill > 0f) null else PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx()))))
            }
            // The mark: a dot with two waves either side.
            drawCircle(Ink.accent, r * 0.06f, c)
            for ((k, d) in listOf(0.17f, 0.28f).withIndex()) for (side in listOf(-45f, 135f)) drawArc(Ink.accent.copy(alpha = if (k == 0) 1f else 0.55f), side, 90f, false,
                Offset(c.x - r * d, c.y - r * d), Size(2 * r * d, 2 * r * d), style = Stroke(r * 0.045f, cap = StrokeCap.Round))
        }
        BasicText("you", style = Tokens.Text.small.style(Ink.text))
    }
}

/** Whether a scanned code is one of Brocast's: a station's, a set's or a co-host's. */
internal fun ours(raw: String) = StationCode.parse(raw) != null || PassLink.parse(raw) != null || CoHostCode.parse(raw) != null

/** What someone pasted: a station's link opens Joining, a set's link opens Pass it on. False: it's neither. */
internal fun takeCode(ctx: Context, raw: String?, station: (StationCode) -> Unit, set: (PassLink) -> Unit): Boolean {
    if (Handover.open(ctx, raw, true)) return true   // MainActivity opens its page
    StationCode.parse(raw)?.let { station(it); return true }
    PassLink.parse(raw?.trim())?.let { set(it); return true }
    return false
}

/** The clipboard's text. Read only when Paste is tapped: Android tells the person each time. */
internal fun pasted(ctx: Context): String? = runCatching {
    ctx.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.take(2000)
}.getOrNull()

/** The app opened with no station and no music on the phone (hand-off 91 §3, BL-188): one thing to do, and nothing made up. */
@Composable
fun WelcomeScreen(station: (StationCode) -> Unit, set: (PassLink) -> Unit, openSettings: () -> Unit) {
    Named(NameTag.WELCOME)
    val ctx = LocalContext.current
    var bad by remember { mutableStateOf(false) }
    val scan = { bad = false; QrScan.start(::ours) { raw -> takeCode(ctx, raw, station, set) } }
    val paste = { bad = !takeCode(ctx, pasted(ctx), station, set) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding()) {
        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val ring = minOf(260.dp, maxHeight - (400 * scale).dp)
        Column(Modifier.fillMaxSize().padding(horizontal = Tokens.Space.screenPaddingSide.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText("BROCAST", Modifier.weight(1f), Tokens.Text.bodyStrong.style().copy(letterSpacing = 3.sp))
                BasicText("Settings", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = openSettings).padding(horizontal = 8.dp, vertical = 12.dp), Tokens.Text.body.style(Ink.textSecondary))
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                if (ring >= 120.dp) PhoneRing(ring, filled = false)
                BasicText("Same beat, same second, on every phone", Modifier.fillMaxWidth().semantics { heading() }, Tokens.Text.screenTitle.style().copy(fontSize = 26.sp))
                BasicText("Scan a station's code and yours falls in step.", Modifier.fillMaxWidth(), Tokens.Text.body.style(Ink.textSecondary))
                if (bad) Card(NameTag.IN_WELCOME_WAYS_IN, borderColor = Ink.warn) {
                    BasicText("No Brocast link in what you copied", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Tokens.Text.bodyStrong.style())
                    BasicText("A station's link starts with brocast://station", style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                IconPillButton("Scan a code", true, { ScanIcon(Ink.onAccent, Modifier.size(20.dp)) }) { scan() }
                PillButton(if (bad) "Paste again" else "Paste a link", false) { paste() }
                BasicText("No account. Nothing to set up.", style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
    }
}
