package org.beachsync.proto.ui.look

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import org.beachsync.proto.ui.*

/*
 * Settings in the new look (hand-off 104 §1): ten lines with how each stands now, each opening a short page. Everything on SettingsPage.kt is in one of them; a new setting goes in both.
 */

/** The short pages. SETTINGS is the list itself. */
enum class SettingsPart { SETTINGS, LISTENING, YOU, SCREEN, TIME, HELP, TOOLS }

/** Which one is open. Kept outside the screen, so Back from a page further on comes back to the same line. */
object LookSettingsAt {
    var at by mutableStateOf(SettingsPart.SETTINGS); private set
    /** Opened from somewhere else: Back leaves Settings instead of showing the list. */
    private var straight = false
    fun go(p: SettingsPart) { at = p; straight = false }
    fun straightTo(p: SettingsPart) { at = p; straight = true }
    fun close() { at = SettingsPart.SETTINGS; straight = false }
    /** True if there was nothing left to go back to here. */
    fun back(): Boolean { val out = straight || at == SettingsPart.SETTINGS; close(); return out }
}

/** What Settings opens that Home doesn't ([LookNav] has the rest). */
internal class SettingsDoors(
    val home: () -> Unit, val data: () -> Unit, val identity: (IdentityAt) -> Unit, val card: () -> Unit, val tests: () -> Unit, val saved: () -> Unit, val colours: () -> Unit, val equaliser: () -> Unit, val bench: () -> Unit,
)

@Composable
internal fun LookSettings(state: BenchState, actions: BenchActions, nav: LookNav, doors: SettingsDoors, leave: () -> Unit) {
    if (NtpServersNav.open) { LookInternetTime(state) { NtpServersNav.open = false }; return }
    if (DefinitionsNav.open) { LookWordsExplained { DefinitionsNav.open = false }; return }
    if (LeavesPhone.open) { LookLeaves(state) { LeavesPhone.open = false }; return }
    val back = { if (LookSettingsAt.back()) leave() }
    BackHandler(onBack = back)
    val boot = rememberTick(1000L).value
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { ReactPrefs.load(ctx); ScreenPrefs.load(ctx); Goosebumps.load(ctx); News.load(ctx) }
    key(LookSettingsAt.at) {
        when (LookSettingsAt.at) {
            SettingsPart.SETTINGS -> All(state, nav, doors, boot, back)
            SettingsPart.LISTENING -> Listen(state, actions, nav, back)
            SettingsPart.YOU -> You(state, actions, nav, doors, back)
            SettingsPart.SCREEN -> OnScreen(doors, back)
            SettingsPart.TIME -> Clock(state, actions, nav, boot, back)
            SettingsPart.HELP -> Help(nav, back)
            SettingsPart.TOOLS -> Tools(state, nav, doors, back)
        }
    }
}

/** A line that opens something, with how it stands now at its end, in grey: it says, it doesn't ask. In large text it stands under the grey line, so it's white there. */
@Composable
private fun Door(name: String, what: String?, now: String? = null, tint: androidx.compose.ui.graphics.Color = Ink.muted, go: () -> Unit) = LookRow(name, what, word = now, wordTint = if (bigText() && tint == Ink.muted) null else tint, onClick = go)

@Composable
private fun All(state: BenchState, nav: LookNav, doors: SettingsDoors, boot: Long, back: () -> Unit) {
    Named(NameTag.SETTINGS_V3)
    val ctx = LocalContext.current; val lib = state.library; val mesh = PearsEngine.view
    LookPage("Settings", back) {
        Door("Listening", "Lock screen, reactions, news") { LookSettingsAt.go(SettingsPart.LISTENING) }
        Door("Sound", "Headphones, stereo, calibration", channelWord(state.channel), go = nav.sound)
        Door("You", "Name, words, your station", Identity.nym?.let(::nymCase)) { LookSettingsAt.go(SettingsPart.YOU) }
        Door("Screen", "Home, clock colours, flashing") { LookSettingsAt.go(SettingsPart.SCREEN) }
        Door("Time", "Sources, internet time, realigning", FlowTime.fit()?.let { "±" + fmtDuration(it.errAt(boot)) } ?: "no time yet") { LookSettingsAt.go(SettingsPart.TIME) }
        Door("Data and sharing", "What it may use, what it passes on", if (mesh == null) "not connected" else if (mesh.sharing) "passing on" else "receiving", go = doors.data)
        Door("What leaves this phone", "Who sees what, as it is now") { LeavesPhone.open = true }
        Door("Kept", "Sets on this phone", rememberKept(lib)?.let { LookPlan.megabytes(it.bytes) }, go = nav.kept)
        Door("Help", "An echo, words explained, hints") { LookSettingsAt.go(SettingsPart.HELP) }
        Door("Tests and tools", "For trying things out") { LookSettingsAt.go(SettingsPart.TOOLS) }
        Box(Modifier.padding(top = 18.dp).outset(14.dp)) { LookChoice(NewLook.chosen) { pickLook(ctx, it) } }
        Gap(10.dp)
        LaunchedEffect(Unit) { ReleaseNews.load(ctx) }
        LookRow("Brocast ${BuildConfig.VERSION_NAME}", versionWords() + ". Open source, no account, no adverts", onClick = { ReleaseNews.openPage(ctx) })
    }
}

internal class KeptNow(val sets: Int, val seconds: Long, val bytes: Long)

/** How much is on this phone, looked up off the screen's thread and again when a set arrives. */
@Composable
internal fun rememberKept(lib: LibraryStore?): KeptNow? = produceState<KeptNow?>(null, lib, lib?.haveSets, lib?.totalSets) {
    value = lib?.let { l -> withContext(Dispatchers.IO) { val here = l.editions.flatMap { it.items }.distinctBy { it.id }.map { it to l.file(it.id) }.filter { it.second.exists() }; KeptNow(here.size, here.sumOf { it.first.seconds }, here.sumOf { it.second.length() }) } }
}.value

@Composable
internal fun rememberTaps(): Int? { val ctx = LocalContext.current; return produceState<Int?>(null) { Goosebumps.taps(ctx.applicationContext) { value = it.size } }.value }

@Composable
private fun Listen(state: BenchState, actions: BenchActions, nav: LookNav, back: () -> Unit) {
    Named(NameTag.SETTINGS_LISTENING_V3)
    val ctx = LocalContext.current; val taps = rememberTaps()
    LookPage("Listening", back) {
        if (Waiting.LOCK.on) LookSwitch("Brocast on the lock screen", "There when you wake the phone, or tap the player", ScreenPrefs.lockPage) { ScreenPrefs.setLockPage(ctx, it) }
        LookSwitch("Show reactions", "Counts and floating emoji from other listeners", ReactPrefs.show) { ReactPrefs.set(ctx, show = it) }
        LookSwitch("Send reactions", "Off hides them on Now playing", ReactPrefs.send) { ReactPrefs.set(ctx, send = it) }
        LookSwitch("Be counted as a listener", "Off: you still listen and share", state.counted, actions::setCounted)
        Gap(10.dp)
        LookRow("News on the button", "One press on your headphones reads it out", word = if (News.on) News.feed(state.library)?.first ?: "on" else "off", wordTint = if (News.on) null else Ink.muted, onClick = nav.news)
        LookRow("Your moments", "When the music gave you goosebumps", figure = taps?.takeIf { it > 0 }?.toString(), word = if (taps == 0) "none yet" else null, wordTint = Ink.muted, onClick = nav.moments)
    }
}

@Composable
private fun You(state: BenchState, actions: BenchActions, nav: LookNav, doors: SettingsDoors, back: () -> Unit) {
    Named(NameTag.SETTINGS_YOU_V3)
    val ctx = LocalContext.current
    val made = PearsEngine.view?.nym?.ifEmpty { null } ?: Identity.nym
    LookPage("You", back) {
        LookRow("Your name", if (made != null) "Made from your key" else "You get one when you first listen to a station", word = made?.let(::nymCase), onClick = { doors.identity(IdentityAt.NAME) })
        if (made != null) LookRow("The 24 words", "They bring you back on another phone", word = if (Identity.backedUp) "on paper" else "not yet", wordTint = if (Identity.backedUp) Ink.muted else Ink.accent, onClick = { doors.identity(IdentityAt.BACKUP) })
        LookSwitch("Show my country", "Others may see it from your internet address", state.showCountry, actions::setShowCountry)
        Gap(10.dp)
        if (Waiting.ownStation) {
            LaunchedEffect(Unit) { withContext(Dispatchers.IO) { OwnStation.load(ctx) } }
            LookRow("Your station", if (OwnStation.published) OwnStation.name.ifBlank { "Restored from its words" } else if (OwnStation.sets.isNotEmpty()) "Not published yet" else "Make one from your own music and photos",
                word = if (!OwnStation.published) (if (OwnStation.sets.isNotEmpty()) "a draft" else null) else if (OwnStation.engine?.off == true) "off" else "on air", wordTint = if (OwnStation.published && OwnStation.engine?.off != true) Ink.accent else Ink.muted, onClick = nav.ownStation)
        }
        LookRow("Keep a station on air", "With a computer that stays on, while phones are off", onClick = { doors.identity(IdentityAt.COMPUTER) })
        Gap(10.dp)
        Blocked()
        LookSwitch("Thank-you notes", "Once a day, for an hour you kept someone listening", ReactPrefs.thanks) { ReactPrefs.set(ctx, thanks = it) }
    }
}

/** Who can't connect to this phone. Undone at once, and the line stays while the page is open, so nothing jumps under a finger. */
@Composable
private fun Blocked() {
    val ctx = LocalContext.current; val now = PearsEngine.blocked; var undo by remember { mutableStateOf<Set<String>>(emptySet()) }
    if (now.isNotEmpty()) LookRow("Blocked", "${now.size} ${if (now.size == 1) "listener" else "listeners"} can't connect to you", word = "unblock", wordTint = Ink.accent, onClick = { undo = now; PearsEngine.setBlocked(ctx, emptySet()) })
    else if (undo.isNotEmpty()) LookRow("Blocked", "Nobody now. They can connect again", word = "undo", wordTint = Ink.accent, onClick = { PearsEngine.setBlocked(ctx, undo); undo = emptySet() })
    else LookRow("Blocked", "Block somebody from their line in Swarm", word = "nobody", wordTint = Ink.muted)
}

@Composable
private fun OnScreen(doors: SettingsDoors, back: () -> Unit) {
    Named(NameTag.SETTINGS_SCREEN_V3)
    val ctx = LocalContext.current; val calm = ScreenPrefs.noFlashing
    remember { FloodPrefs.load(ctx); SnapPrefs.load(ctx) }
    LookPage("Screen", back) {
        LookSwitch(NamePlan.SETTING, NamePlan.WHAT, ScreenPrefs.nameTags) { ScreenPrefs.setNameTags(ctx, it) }
        LookSwitch("No flashing", "Nothing on screen ever flashes, whatever else is set", calm) { ScreenPrefs.set(ctx, noFlashing = it) }
        LookRow("Clock colours", "The clock fills with its source's colour", word = if (FloodPrefs.look == FloodLook.OFF) "off" else FloodPrefs.look.label, wordTint = if (FloodPrefs.look == FloodLook.OFF) Ink.muted else null, onClick = doors.colours)
        LookRow("Arrange Home", "Move, add and take off tiles, and pick a style for each", onClick = { HomeEditRequest.pending = true; LookSettingsAt.close(); doors.home() })
        LookSwitch("Swipe screen by screen", "Home shows whole tiles only. Off: one long list", SnapPrefs.on) { SnapPrefs.set(ctx, it) }
        LookSwitch("On air today", "Countries on air today, on Home", ScreenPrefs.showOnAirToday) { ScreenPrefs.setShowOnAirToday(ctx, it) }
        LookSwitch("Goosebumps", "A circle on the visuals, to tap at a moment", Goosebumps.on) { Goosebumps.turn(ctx, it) }
        LookGroup("Beat")
        if (calm) LookRow("Flash on each new bar", "Off while No flashing is on", dim = true, word = "off", wordTint = Ink.muted)
        else LookSwitch("Flash on each new bar", "The beat counter's edge, on beat 1", ScreenPrefs.barFlash) { ScreenPrefs.set(ctx, barFlash = it) }
        if (Waiting.METRE.on) LookSwitch("Always count in 4", "Even where the music has 3, 5, 6 or 7 beats in a bar", ScreenPrefs.countInFour) { ScreenPrefs.setCountInFour(ctx, it) }
        LookSwitch("Show what others say about the beat", "When listeners report it where you are", ScreenPrefs.showBeatReports) { ScreenPrefs.setShowBeatReports(ctx, it) }
    }
}

private val ASK = listOf("1", "5", "10", "30 min", "When needed")

@Composable
private fun Clock(state: BenchState, actions: BenchActions, nav: LookNav, boot: Long, back: () -> Unit) {
    Named(NameTag.SETTINGS_TIME_V3)
    val ctx = LocalContext.current; val ntp = state.session?.ntp ?: ClockRounds.idleNtp
    var every by remember { mutableIntStateOf(NtpSettings.intervalMin) }
    var warm by remember { mutableIntStateOf(NtpSettings.warmMin) }
    var asking by remember { mutableStateOf<Int?>(null) }
    val satellites = state.satellitesOn(ctx)
    fun keepWarm(m: Int) { if (m == 0 || actions.hasBackgroundLocation()) { NtpSettings.setWarm(ctx, m); warm = m } else asking = m }
    LookPage("Time", back, over = {
        asking?.let { m ->
            LookAsk("Wake the satellites while Brocast is closed?", "Android then needs location “Allow all the time”. Brocast uses it only to time the satellite receiver; where you are never leaves the phone.", "Continue", "Not now",
                { asking = null; actions.askBackgroundLocation { ok -> val v = if (ok) m else 0; NtpSettings.setWarm(ctx, v); warm = v } }) { asking = null }
        }
    }) {
        LookRow("Now", when (FlowTime.shown(boot)?.let { Flood.kindOf(it) }) {
            SourceKind.SATELLITES -> "Satellites set the time"; SourceKind.INTERNET -> "Internet time sets it"; SourceKind.NEARBY -> "A phone nearby sets it"; SourceKind.HOLD -> "Running on the last good time"; null -> "No source has answered yet"
        }, figure = FlowTime.fit()?.let { "±" + fmtDuration(it.errAt(boot)) } ?: "none yet", onClick = nav.signals)
        LookRow("How the clock is set", "The figures behind it, one by one", onClick = { ClockSheet.open = true })
        LookSwitch("Use satellites", "For the time only. Your position stays on this phone", satellites, actions::setSatellites)
        LookRow("Satellites", "Your chip, your sky and what limits it", onClick = nav.satellites)
        if (!BuildConfig.PLAY) {
            LookGroup("Keep satellites warm while closed")
            Column(Modifier.selectableGroup()) {
                for (m in (NtpSettings.WARM_CHOICES_MIN + warm).distinct().sortedBy { if (it == 0) 0 else 100000 - it }) LookChoice(when { m == 0 -> "Off"; m == 60 -> "Every hour"; m % 60 == 0 -> "Every ${m / 60} hours"; else -> "Every $m min" }, when (m) {
                    0 -> "The first time from them takes about 2½ minutes"
                    NtpSettings.WARM_DEFAULT_MIN -> "About 30 seconds. A little battery"
                    else -> "As quick, for more battery"
                }, m == warm) { keepWarm(m) }
            }
            if (warm != 0) BasicText("Skipped when the battery is under 20 % and not charging.", Modifier.padding(top = 4.dp), whatStyle)
        }
        LookGroup("Ask the time servers every")
        LookWords(ASK, NtpSettings.CHOICES_MIN.indexOf(every).coerceAtLeast(0)) { i -> val m = NtpSettings.CHOICES_MIN[i]; NtpSettings.setInterval(ctx, m); every = m }
        val pool = NtpServers.pool().size
        LookText(if (every == NtpSettings.ONLY_WHEN_NEEDED) "Only when satellites aren't in charge and the ± passes 5 ms, or the phone's clock jumps." else "Each time, $pool servers are asked. That's about ${(pool * 152 + 1023) / 1024} KB.")
        val last = ntp?.lastRoundWallMs ?: 0L
        LookRow("Places", if (last == 0L) "Not asked yet" else "Asked at ${clockAt(last)}" + (placesUsed()?.let { ", $it used" } ?: ""), figure = if (last == 0L) null else "±" + fmtMillis(ntp?.boundMs ?: 0.0), onClick = { NtpServersNav.open = true })
        LookRow("Ask them now", onClick = if (ntp == null) null else ({ ntp.roundNow() }), dim = ntp == null)
        LookGroup("When the clock moves")
        LookRow("Realign", "The music catches up without you hearing it", word = if (state.nudgeMode == NudgeMode.MANUAL) "by hand" else "by itself", onClick = nav.nudge)
        LookSwitch("Local time under the clock", "Greenwich stays on top", state.localTime, actions::setLocalTime)
    }
}

@Composable
private fun Help(nav: LookNav, back: () -> Unit) {
    Named(NameTag.SETTINGS_HELP_V3)
    val ctx = LocalContext.current; var again by remember { mutableStateOf(false) }
    val stops = StopNews.all.orEmpty()
    LookPage("Help", back) {
        LookRow("I hear an echo", "Two phones side by side: what's out, and how to fix it", onClick = { HomeCards.sheet = HomeSheet.ECHO })
        LookRow("Bring someone in", "A code, a link, or the app itself", onClick = { HomeCards.sheet = HomeSheet.BRING })
        LookRow("Words explained", "In plain English", figure = "${DEFINITIONS.size}", onClick = { DefinitionsNav.open = true })
        LookRow("Show the hints again", if (again) "You'll see each of them once more" else "The ones from the first time", word = if (again) "done" else null, wordTint = Ink.muted, onClick = { HelperFlags.resetAll(ctx); HomeCards.reset(ctx); again = true })
        Gap(10.dp)
        LookRow("Event log", "What happened, and when", onClick = nav.log)
        if (stops.isNotEmpty()) LookRow("When Brocast stopped", if (stops.size == 1) "A report, only on this phone" else "Reports, only on this phone", figure = "${stops.size}", onClick = { StopNews.open = stops.first() })
    }
}

@Composable
private fun Tools(state: BenchState, nav: LookNav, doors: SettingsDoors, back: () -> Unit) {
    Named(NameTag.SETTINGS_TOOLS_V3)
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { SavedTests.refresh(ctx.applicationContext) }
    LookPage("Tests\nand tools", back) {
        if (TestFeatures.on) {
            LookRow("Run a test", "Short, when you like, saved here", onClick = doors.tests)
            SavedTests.list?.takeIf { it.isNotEmpty() }?.let { LookRow("Saved tests", figure = "${it.size}", onClick = doors.saved) }
            Gap(10.dp)
        }
        LookRow("Sync", "Two phones, by eye and ear", onClick = nav.sync)
        LookRow("Beat sync", "The same, on a snare in the music", onClick = nav.beat)
        LookRow("Camera card", "Film phones side by side", onClick = doors.card)
        LookRow("Equaliser", "For a phone playing Woofer", word = state.woofer.preset, onClick = doors.equaliser)
        Gap(10.dp)
        LookRow("Test bench", "For people who build Brocast. Goes away after a restart", onClick = doors.bench)
    }
}
