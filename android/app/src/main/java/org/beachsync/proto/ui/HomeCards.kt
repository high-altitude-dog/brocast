package org.beachsync.proto.ui

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.beachsync.proto.*
import java.util.TimeZone
import kotlin.math.ceil

/** A station's change of name (hand-off 95): [foretold] if this phone had known the new one well before it took over. */
class NameChange(val from: String, val to: String, val foretold: Boolean, val atMs: Long = System.currentTimeMillis(), val seen: Boolean = false) {
    override fun toString() = "$from|$to|$foretold|$atMs|$seen"
    companion object {
        fun parse(t: String?): NameChange? = t?.split('|')?.takeIf { it.size == 5 }?.let { NameChange(it[0], it[1], it[2] == "true", it[3].toLongOrNull() ?: return null, it[4] == "true") }
    }
}

enum class HomeSheet { ECHO, BRING, NEW_CODE, EVENTS }

/** The card slot's state (hand-off 91 §5, BL-190; CardPlan.kt decides), kept on this phone. Used only while Test features are on. */
object HomeCards {
    private const val WEEK_MS = 7L * 24 * 3600 * 1000
    var card by mutableStateOf<HomeCard?>(null)
        private set
    var sheet by mutableStateOf<HomeSheet?>(null)
    /** They match: said for a moment in the card's place. */
    var nice by mutableStateOf(false)
        private set
    /** A change waiting for the music to stop, and the last one that was made. */
    var waiting by mutableStateOf<NameChange?>(null)
    var changed by mutableStateOf<NameChange?>(null)
        private set
    /** Change over now was tapped: the music comes back in a moment. */
    var changing by mutableStateOf(false)
    /** Back in the app after leaving it playing; and whether Android lets Brocast show notifications. MainActivity sets both. */
    @Volatile var returned = false
    @Volatile var notices = true
    private var satellitesGiven = false
    private var satellitesWanted = false

    private val notes = HashMap<String, CardNote>()
    private var listenedS = 0.0
    private var firstRun = ""
    private var firstDay = 0L
    private var loaded = false
    private var run: Session? = null
    private var heardFrom = 0L
    private var countedTo = 0L
    private var savedS = 0.0
    private var cardAt = 0L
    private var station = ""
    private val shown = HashSet<HomeCard>()
    private val passedOver = HashSet<HomeCard>()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("cards", Context.MODE_PRIVATE)
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        p.getString("notes", "")!!.split(';').forEach { e -> val i = e.indexOf('='); if (i > 0) CardNote.parse(e.substring(i + 1))?.let { notes[e.substring(0, i)] = it } }
        listenedS = p.getFloat("listenedS", 0f).toDouble(); savedS = listenedS
        firstRun = p.getString("firstRun", "")!!; firstDay = p.getLong("firstDay", 0L)
        changed = NameChange.parse(p.getString("changed", null))
    }
    private fun save(ctx: Context) = prefs(ctx).edit().putString("notes", notes.entries.joinToString(";") { "${it.key}=${it.value}" }).putFloat("listenedS", listenedS.toFloat())
        .putString("firstRun", firstRun).putLong("firstDay", firstDay).putString("changed", changed?.toString()).apply()

    // Gone quiet is said once for each station, the others once for all.
    private fun name(c: HomeCard) = if (c == HomeCard.QUIET) "QUIET ${station.take(16)}" else c.name
    private fun say(text: String) = PearsEngine.note(text, "Home's card slot (hand-off 91 §5)")

    fun done(ctx: Context, c: HomeCard) { notes[name(c)] = (notes[name(c)] ?: CardNote()).ended(); answered(ctx, c, "done") }
    fun notNow(ctx: Context, c: HomeCard) { notes[name(c)] = (notes[name(c)] ?: CardNote()).notNow(System.currentTimeMillis()); answered(ctx, c, "not now") }
    private fun answered(ctx: Context, c: HomeCard, how: String) { say("Card ${c.name.lowercase().replace('_', ' ')}: $how"); if (card == c) card = null; save(ctx) }
    fun match(ctx: Context) { satellitesGiven = false; done(ctx, HomeCard.TOGETHER); nice = true }
    fun echo(ctx: Context) { satellitesGiven = false; done(ctx, HomeCard.TOGETHER); sheet = HomeSheet.ECHO }
    fun niceSeen() { nice = false }
    /** Use satellites was tapped here, to close a gap: once they're in, it's worth listening to both again. */
    fun useSatellites(actions: BenchActions) { satellitesWanted = true; actions.setSatellites(true) }
    fun satellitesGiven() { if (satellitesWanted) satellitesGiven = true; satellitesWanted = false }
    /** Settings › Tips: every card may come again. */
    fun reset(ctx: Context) { load(ctx); notes.clear(); passedOver.clear(); save(ctx) }

    fun follow(ctx: Context, c: NameChange) { load(ctx); waiting = null; changed = c; save(ctx) }
    fun gotIt(ctx: Context) { changed = changed?.let { NameChange(it.from, it.to, it.foretold, it.atMs, true) }; card = null; save(ctx) }
    /** The change of the last seven days, for the "was …" line under the station line. */
    fun recent(key: String): NameChange? = changed?.takeIf { Waiting.NEW_NAME.on && it.to == key && System.currentTimeMillis() - it.atMs in 0..WEEK_MS }

    /** Once a second. [visible]: Home is on the screen, so a card can be seen; time spent listening counts either way. */
    fun tick(ctx: Context, state: BenchState, visible: Boolean) {
        load(ctx)
        val boot = SystemClock.elapsedRealtimeNanos(); val now = System.currentTimeMillis()
        val s = state.session
        station = state.stationKey.trim().lowercase()
        if (run !== s) { run = s; heardFrom = 0L; shown.clear(); passedOver.clear(); if (s == null) returned = false }
        if (s != null) {
            val last = s.play.lastHeardBoot
            if (last != Long.MIN_VALUE && boot >= s.play.heardFromBoot) {
                if (heardFrom == 0L) {
                    heardFrom = s.play.heardFromBoot; countedTo = heardFrom; changing = false
                    if (firstDay == 0L) { firstDay = day(now); firstRun = s.name; save(ctx) }
                }
                val to = minOf(boot, last)
                if (to > countedTo) { listenedS += (to - countedTo) / 1e9; countedTo = to }
                if (listenedS - savedS >= 60) { savedS = listenedS; save(ctx) }
            }
        }
        if (!visible) return
        val before = card
        val next = pickCard(CardFacts(
            now, if (s != null && heardFrom > 0) (boot - heardFrom) / 1e9 else 0.0, listenedS, s != null && s.name == firstRun, shown, passedOver, before, (boot - cardAt) / 1e9,
            FlowTime.fit()?.errAt(boot)?.div(1e6), state.satellites && state.locationAllowed(ctx), satellitesGiven, station.isNotEmpty(), returned, notices, state.countryOffer,
            if (firstDay == 0L) 0 else (day(now) - firstDay).coerceIn(0, 100_000).toInt(),
            waiting?.from == station && s != null && !changing, recent(station)?.seen == false, StationQuiet.quiet,
        ) { notes[name(it)] ?: CardNote() })
        if (next == before) return
        // One that was left for another isn't brought back in this run.
        if (before != null && next != null && next > HomeCard.AGAIN && (boot - cardAt) / 1e9 >= 300) passedOver += before
        card = next; cardAt = boot
        if (next != null && shown.add(next)) say("Card shown: ${next.name.lowercase().replace('_', ' ')}")
    }
    private fun day(ms: Long) = Math.floorDiv(ms + TimeZone.getDefault().getOffset(ms), 86_400_000L)
}

/** Whether the listener's station has gone quiet (hand-off 95 §5). Fed by the engine's status, once a second, and kept across restarts. */
object StationQuiet {
    private var gone by mutableStateOf(false)
    val quiet get() = gone && Waiting.NEW_NAME.on
    @Volatile var heardMs = 0L
        private set
    private var key = ""
    private var watch = QuietWatch()
    private var savedAt = 0L

    @Synchronized
    fun tick(ctx: Context, station: String, v: MeshView) {
        if (station.isEmpty()) return
        val p = ctx.getSharedPreferences("cards", Context.MODE_PRIVATE)
        if (station != key) {
            key = station; savedAt = 0L
            val kept = p.getString("quiet", "")!!.split('|').takeIf { it.size == 3 && it[0] == station }
            watch = QuietWatch(kept?.get(1)?.toLongOrNull() ?: 0L, kept?.get(2)?.toDoubleOrNull() ?: 0.0)
        }
        val now = System.currentTimeMillis()
        watch.tick(now, v.peers.isNotEmpty() || v.air?.there == true, FlowTime.netUp)
        heardMs = watch.heardMs
        gone = watch.quiet(now) && !v.nextNamed && station != OwnStation.key
        if (now - savedAt >= 60_000 || now < savedAt) { savedAt = now; p.edit().putString("quiet", "$key|${watch.heardMs}|${watch.onlineS}").apply() }
    }
}

/** Runs the slot; call once, over every page. */
@Composable
fun HomeCardsDriver(state: BenchState, visible: Boolean) {
    val ctx = LocalContext.current
    val onHome by rememberUpdatedState(visible)
    LaunchedEffect(Unit) { while (true) { Notices.tick(ctx, state.stationKey.trim().lowercase()); HomeCards.tick(ctx, state, onHome && Notices.card == null); delay(1000) } }
}

internal fun stationName(ctx: Context, key: String) = org.beachsync.proto.StationNames.of(key) ?: StationHistory.nym(ctx, key)?.let(::nymCase) ?: "Station ${keyShort(key)}"

/** The same for a screen: it follows when the station's name comes or changes. */
@Composable
internal fun stationNamed(key: String, again: Any? = null): String { val ctx = LocalContext.current; return org.beachsync.proto.StationNames.of(key) ?: remember(key, again) { stationName(ctx, key) } }

/** The slot itself, under Home's station line. */
@Composable
internal fun CardSlot(state: BenchState, actions: BenchActions, openFind: () -> Unit) {
    val ctx = LocalContext.current
    if (HomeCards.nice) {
        LaunchedEffect(Unit) { delay(4000); HomeCards.niceSeen() }
        SlotCard { BasicText("Nice. That's the whole trick.", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Tokens.Text.bodyStrong.style()) }
        return
    }
    val c = HomeCards.card ?: return
    val no = { HomeCards.notNow(ctx, c) }
    when (c) {
        HomeCard.NEW_NAME -> HomeCards.waiting?.let { w ->
            val (old, new) = remember(w.to) { stationName(ctx, w.from) to stationName(ctx, w.to) }
            SlotCard {
                Column(Modifier.clearAndSetSemantics { contentDescription = "$old has a new name: $new. It changes over when the music next stops."; liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(6.dp)) {
                    BasicText("Your station has a new name", style = Tokens.Text.body.style())
                    BasicText(new, style = Tokens.Text.screenTitle.style().copy(fontSize = 27.sp))
                    BasicText("It changes over when the music next stops. Nothing to do.", style = Tokens.Text.body.style(Ink.textSecondary))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SmallPill("Change over now", false) { actions.changeOver() }
                    BasicText("with a short silence", style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
        }
        HomeCard.RENAMED -> HomeCards.changed?.let { NameChangedCard(it, { HomeCards.gotIt(ctx) }) { HomeCards.sheet = HomeSheet.NEW_CODE } }
        HomeCard.QUIET -> {
            val old = remember(state.stationKey) { stationName(ctx, state.stationKey.trim().lowercase()) }
            val hours = state.library?.let { l -> l.editions.flatMap { it.items }.distinctBy { it.id }.filter { l.file(it.id).exists() }.sumOf { it.seconds } / 3600 } ?: 0L
            SlotCard(accent = false) {
                BasicText(old, style = Tokens.Text.body.style())
                BasicText("has gone quiet", Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, Tokens.Text.screenTitle.style().copy(fontSize = 27.sp))
                BasicText("Nothing from it since ${sinceWords(StationQuiet.heardMs)}. " + (if (hours > 0) "You still have $hours ${if (hours == 1L) "hour" else "hours"} of its music. " else "") + "If it has a new name, its new code brings you back.", style = Tokens.Text.body.style(Ink.textSecondary))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { SmallPill("Scan a code", false, openFind); TextPill("Not now", no) }
            }
        }
        HomeCard.TOGETHER, HomeCard.AGAIN -> {
            val phones = actions.output().kind == OutputKind.PHONE_SPEAKER
            val ms = FlowTime.fit()?.errAt(SystemClock.elapsedRealtimeNanos())?.let { ceil(it / 1e6).toInt().coerceAtLeast(1) } ?: 1
            TipCard(
                if (c == HomeCard.AGAIN) "Now within $ms ms" else if (phones) "With a friend? Hold your phones together" else "With a friend? Listen to both",
                if (phones) "They should sound like one phone." else if (c == HomeCard.AGAIN) "Listen to both again: it should sound like one pair." else "One of your headphones on one ear, one of theirs on the other. It should sound like one pair.",
                "They match" to { HomeCards.match(ctx) }, "I hear an echo" to { HomeCards.echo(ctx) }, if (c == HomeCard.AGAIN) ({ HomeCards.match(ctx); HomeCards.niceSeen() }) else no)
        }
        HomeCard.SATELLITES -> {
            val ms = FlowTime.fit()?.errAt(SystemClock.elapsedRealtimeNanos())?.let { ceil(it / 1e6).toInt() }
            TipCard("Tighter time, from satellites", (if (ms != null) "This phone is within $ms ms of everyone. " else "") + "Satellites bring it to about 1 ms, best outdoors.", "Use satellites" to { HomeCards.useSatellites(actions) }, "Not now" to no)
        }
        HomeCard.SHOW_CODE -> TipCard("Someone asking what you're hearing?", "Show them your code. Any phone's camera can read it.", "Show my code" to { HomeCards.done(ctx, c); HomeCards.sheet = HomeSheet.BRING }, "Not now" to no)
        HomeCard.KEPT_PLAYING -> TipCard("It kept playing", "Want the controls in your notifications?", "Show it in notifications" to { actions.askNotices() }, "Not now" to no)
        HomeCard.COUNTRY -> TipCard("Show your country to others?", "Phones that connect to yours may then show which country your internet address is in. Nothing more precise.",
            "Show it" to { actions.answerCountry(true); HomeCards.done(ctx, c) }, "Keep it private" to { actions.answerCountry(false); HomeCards.done(ctx, c) })
    }
}

private fun sinceWords(ms: Long): String {
    val t = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
    val days = java.time.temporal.ChronoUnit.DAYS.between(t.toLocalDate(), java.time.LocalDate.now())
    val hm = "%02d:%02d".format(t.hour, t.minute)
    return when { days <= 0 -> hm; days == 1L -> "yesterday, $hm"; else -> "${t.dayOfMonth} ${t.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.UK)}, $hm" }
}

@Composable
private fun SlotCard(accent: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().nameTag(NameTag.TIP_CARD).background(Ink.surface, shape).background(if (accent) Ink.accent.copy(alpha = 0.07f) else Color.Transparent, shape)
        .border(if (accent) Tokens.Stroke.emphasis.dp else Tokens.Stroke.card.dp, if (accent) Ink.accent else Ink.border, shape).padding(16.dp), Arrangement.spacedBy(10.dp), content = content)
}

@Composable
private fun TextPill(text: String, tap: () -> Unit) =
    Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = tap).padding(horizontal = 14.dp), Alignment.Center) { BasicText(text, style = Tokens.Text.bodyStrong.style(Ink.accent)) }

/** One tip: a title, a line, two buttons, and ✕ where neither button says no. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TipCard(title: String, text: String, first: Pair<String, () -> Unit>, second: Pair<String, () -> Unit>, x: (() -> Unit)? = null) = SlotCard {
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(6.dp)) {
            BasicText(title, style = Tokens.Text.bodyStrong.style().copy(fontSize = 17.sp))
            BasicText(text, style = Tokens.Text.body.style(Ink.textSecondary))
        }
        if (x != null) Box(Modifier.size(44.dp).clickable(role = Role.Button, onClick = x).semantics { contentDescription = "Not now" }, Alignment.TopEnd) { BasicText("✕", Modifier.clearAndSetSemantics { }, Tokens.Text.bodyStrong.style(Ink.textSecondary)) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { SmallPill(first.first, true, first.second); SmallPill(second.first, false, second.second) }
}

/** Old word, new word, three times: the new ones rise into place one after the other (h95 §2). */
@Composable
private fun NameChangedCard(c: NameChange, gotIt: () -> Unit, code: () -> Unit) {
    val ctx = LocalContext.current
    val (old, new) = remember(c.to) { stationName(ctx, c.from) to stationName(ctx, c.to) }
    val still = remember { reducedMotion(ctx) }
    SlotCard {
        Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$old is now $new."; liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(6.dp)) {
            BasicText("Same station, new name", style = Tokens.Text.body.style())
            val a = old.split(' '); val b = new.split(' ')
            for (i in 0 until maxOf(a.size, b.size)) {
                val rise = remember(c.to) { Animatable(if (still) 1f else 0f) }
                LaunchedEffect(c.to) { if (!still) { delay(260L * i); rise.animateTo(1f, tween(550, easing = FastOutSlowInEasing)) } }
                Row {
                    BasicText(a.getOrElse(i) { "" }, Modifier.width(128.dp), Tokens.Text.screenTitle.style(Color(0xFF7D8894)).copy(fontSize = 25.sp), maxLines = 1)
                    BasicText(b.getOrElse(i) { "" }, Modifier.graphicsLayer { alpha = rise.value; translationY = (1f - rise.value) * 18.dp.toPx() }, Tokens.Text.screenTitle.style().copy(fontSize = 25.sp), maxLines = 1)
                }
            }
        }
        // Only a phone that had been told beforehand can know this.
        BasicText((if (c.foretold) "The old one named it in advance, so you know it's the real one. " else "") + "The music and the time are the same.", style = Tokens.Text.body.style(Ink.textSecondary))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { SmallPill("Got it", true, gotIt); SmallPill("Its new code", false, code) }
    }
}

/** The sheets the cards open, over whichever page; Settings opens two of them too. */
@Composable
fun HomeCardSheets(state: BenchState, actions: BenchActions, openCalibration: () -> Unit) {
    val ctx = LocalContext.current
    val close = { HomeCards.sheet = null }
    val key = state.stationKey.trim().lowercase()
    val relay = remember(HomeCards.sheet) { ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).getString("relay", "")?.takeIf { it.matches(Regex("[0-9a-f]{64}")) } }
    when (HomeCards.sheet) {
        HomeSheet.ECHO -> EchoSheet(state, actions, { close(); openCalibration() }, close)
        HomeSheet.BRING -> if (org.beachsync.proto.ui.look.NewLook.on) org.beachsync.proto.ui.look.LookShare(state, actions, close) else BringSheet(StationEntry(key, relay, StationHistory.nym(ctx, key), "", ""), close)
        HomeSheet.NEW_CODE -> ShareQrSheet(StationEntry(key, relay, StationHistory.nym(ctx, key), "", ""), close)
        HomeSheet.EVENTS -> EventPages(key.ifEmpty { org.beachsync.proto.OwnStation.key.orEmpty() }, state.library?.colour?.hex, close)
        null -> {}
    }
    if (state.satelliteSheet) LocationSheet(FlowTime.fit()?.errAt(SystemClock.elapsedRealtimeNanos())?.div(1e6), { state.satelliteSheet = false; HomeCards.notNow(ctx, HomeCard.SATELLITES) }) { actions.allowSatellites() }
    if (state.approximateNotice) Sheet({ state.approximateNotice = false }) {
        Named(NameTag.SHEET_APPROXIMATE)
        BasicText("Approximate isn't enough", Modifier.semantics { heading() }, Tokens.Text.screenTitle.style())
        BasicText("Satellite time needs Precise. Change it in Android settings: Permissions, Location, Use precise location.", style = Tokens.Text.body.style())
        PillButton("Open settings", true) { state.approximateNotice = false; actions.allowSatellites() }
        PillButton("Not now", false) { state.approximateNotice = false }
    }
}

/** I hear an echo (BL-191): the two things that can put this phone out, each with this phone's own figure and its fix, the larger first. */
@Composable
private fun EchoSheet(state: BenchState, actions: BenchActions, measure: () -> Unit, close: () -> Unit) {
    Named(NameTag.SHEET_ECHO)
    val ctx = LocalContext.current
    val boot by rememberSecondTick()
    val timeMs = FlowTime.fit()?.errAt(boot)?.div(1e6)
    val out = actions.output()
    val cal = actions.savedCalibration(out) ?: actions.tableCalibration(out)
    val measured = cal.source == org.beachsync.proto.CalSource.EARCUP || cal.source == org.beachsync.proto.CalSource.HANDSHAKE
    val satellites = state.satellites && state.locationAllowed(ctx)
    val timeFirst = remember { timeMs == null || timeMs >= cal.plusMinusMs }   // they don't change places while they're read
    val loose = timeMs == null || timeMs > 5
    Sheet(close) {
        BasicText("Let's close the gap", Modifier.semantics { heading() }, Tokens.Text.screenTitle.style())
        BasicText(if (loose) "Two things can put this phone out of step. The bigger one is first." else "This phone's time is tight, so it's the sound.", style = Tokens.Text.body.style(Ink.textSecondary))
        val time: @Composable () -> Unit = {
            Cause("The time", timeMs?.let { "±${ceil(it).toInt()} ms" } ?: "none yet", timeFirst, when {
                satellites -> "Satellites are on. It gets tighter as they come in, best outdoors."
                FlowTime.shown(boot) == ClockMode.PEER -> "It comes from a phone nearby, which is loose. Satellites are much tighter."
                else -> "It comes from the internet, which is loose. Satellites are much tighter."
            }, if (satellites) null else "Use satellites" to { close(); HomeCards.useSatellites(actions) })
        }
        if (loose && timeFirst) time()
        Cause(when (out.kind) { OutputKind.HEADPHONES -> "Your headphones"; OutputKind.PHONE_SPEAKER -> "This phone's speaker"; OutputKind.CAR -> "Your car"; else -> "Your speaker" }, "±${ceil(cal.plusMinusMs).toInt()} ms", !loose || !timeFirst,
            if (measured) "You measured it. If something has changed since, measure it again; it takes a minute."
            else if (out.icon.bluetooth) "Bluetooth plays late. Brocast allows for a typical delay; measuring yours takes a minute." else "Brocast allows for a typical delay; measuring yours takes a minute.", (if (measured) "Measure again" else "Measure mine") to measure)
        if (loose && !timeFirst) time()
        BasicText("Still an echo after this? Try the same on the other phone: it may be the one that's out.", style = Tokens.Text.small.style(Ink.textSecondary))
        PillButton("Close", false, close)
    }
}

@Composable
private fun Cause(name: String, figure: String, first: Boolean, text: String, fix: Pair<String, () -> Unit>?) = Card(NameTag.IN_ECHO_ONE_CAUSE, borderColor = if (first) Ink.accent else Ink.border) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }) {
        BasicText(name, Modifier.weight(1f), Tokens.Text.bodyStrong.style())
        BasicText(figure, style = Tokens.Text.valueSmall.style(if (first) Ink.warn else Ink.textSecondary))
    }
    BasicText(text, style = Tokens.Text.body.style(Ink.textSecondary))
    if (fix != null) SmallPill(fix.first, first, fix.second)
}

/** Bring someone in (BL-192): the station's code, a link, or Brocast itself from this phone to theirs, with no internet. */
@Composable
private fun BringSheet(e: StationEntry, close: () -> Unit) {
    Named(NameTag.SHEET_BRING)
    val ctx = LocalContext.current
    Sheet(close) {
        BasicText("Bring someone in", Modifier.fillMaxWidth().semantics { heading() }, Tokens.Text.screenTitle.style().copy(textAlign = TextAlign.Center))
        val qr = remember(e.link) { if (e.key.isEmpty()) null else qrBitmap(e.link) }
        if (qr != null) {
            Box(Modifier.fillMaxWidth(), Alignment.Center) { Image(qr.asImageBitmap(), "This station's code", Modifier.size(232.dp).background(Color.White, RoundedCornerShape(16.dp)).padding(6.dp), filterQuality = FilterQuality.None) }
            BasicText("Their phone's camera can read this once they have Brocast.", Modifier.fillMaxWidth(), Tokens.Text.body.style(Ink.textSecondary).copy(textAlign = TextAlign.Center))
            Card(NameTag.IN_BRING_SOMEONE_IN_SEND_A_LINK) { NavRow("Send a link", "By message or any other app") {
                val text = webPlayerLink(ctx, e.key)?.let { shareText(PearsEngine.STATION_NAME, it) } ?: e.link
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Send a link").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } }
        } else BasicText("Join a station first, and its code shows here.", Modifier.fillMaxWidth(), Tokens.Text.body.style(Ink.textSecondary).copy(textAlign = TextAlign.Center))
        Card(NameTag.IN_BRING_SOMEONE_IN_SEND_THE_APP) { NavRow("Send the app itself", "Phone to phone, no internet needed") { if (!AppFile.send(ctx)) android.widget.Toast.makeText(ctx, "This install of Brocast can't be sent", android.widget.Toast.LENGTH_SHORT).show() } }
        PillButton("Close", false, close)
    }
}

/** An old code (h95 §4): the station it belonged to has another name now. It doesn't say that the new one is safe: after a theft, an old code can lead to the thief. */
@Composable
internal fun OldCodeScreen(from: String, to: String, here: Boolean, join: () -> Unit, no: () -> Unit) {
    Named(NameTag.OLD_CODE)
    val ctx = LocalContext.current
    val (old, new) = remember(from, to) { stationName(ctx, from) to stationName(ctx, to) }
    Column(Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().padding(horizontal = Tokens.Space.screenPaddingSide.dp, vertical = 14.dp)) {
        ScreenHeader("", no)
        Column(Modifier.weight(1f).fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            BasicText("You scanned an old code", style = Tokens.Text.body.style())
            BasicText(new.replace(' ', '\n'), style = Tokens.Text.screenTitle.style().copy(fontSize = 52.sp, lineHeight = 60.sp))
            BasicText("Your code has its old name, $old." + if (here) " You're already on this station." else "", style = Tokens.Text.body.style(Ink.textSecondary))
        }
        if (here) PillButton("Carry on", true, no) else { PillButton("Join", true, join); Spacer(Modifier.height(8.dp)); Box(Modifier.fillMaxWidth(), Alignment.Center) { TextPill("Not this one", no) } }
    }
}
