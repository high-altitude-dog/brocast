package org.beachsync.proto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Settings, Look, in either look. */
internal fun pickLook(ctx: android.content.Context, p: HomePreset) {
    org.beachsync.proto.ui.look.NewLook.set(ctx, p)
    // An arranged Home keeps its order and becomes compact, or stops being so. Otherwise the styles somebody picked tile by tile stay as they were; V3.0 and Full screen have arrangements of their own.
    if (p == HomePreset.COMPACT || p == HomePreset.STANDARD) HomeLayoutPrefs.stored?.let { was -> if (p == HomePreset.COMPACT || was.all { it.size == it.tile.sizeIn(HomePreset.COMPACT) }) HomeLayoutPrefs.save(ctx, HomeArrangement.all(was, p)) }
}

/** Only the LISTENING section for now: the design's other sections have nothing behind them yet. */
@Composable
fun SettingsPage(state: BenchState, actions: BenchActions, back: () -> Unit, openCalibration: () -> Unit, openSatellites: () -> Unit, openSync: () -> Unit, openBeat: () -> Unit, openStereo: () -> Unit, openData: () -> Unit, openIdentity: (IdentityAt) -> Unit, openKept: () -> Unit, openWhereFrom: () -> Unit, openTestCard: () -> Unit = {}, openRealign: () -> Unit = {}, openDeveloper: () -> Unit = {}, openBassEq: () -> Unit = {}, openMoments: () -> Unit = {}, openTests: () -> Unit = {}, openFlood: () -> Unit = {}, openOwn: () -> Unit = {}, openNews: () -> Unit = {}) {
    if (DefinitionsNav.open) { DefinitionsScreen { DefinitionsNav.open = false }; return }
    if (NtpServersNav.open) { if (org.beachsync.proto.ui.look.NewLook.on) org.beachsync.proto.ui.look.LookInternetTime(state) { NtpServersNav.open = false } else if (TestFeatures.on) InternetTimePage { NtpServersNav.open = false } else NtpServersScreen { NtpServersNav.open = false }; return }   // BL-103: Internet time servers
    if (LeavesPhone.open) { LeavesPhonePage(state) { LeavesPhone.open = false }; return }
    rememberTick(SETTINGS_TICK_MS).value    // the output's name can change during a run
    val s = state.session
    val wc = rememberWindowClass()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { ReactPrefs.load(ctx) }
    // The eight groups, in the h86 index order. Compact shows them as one list; wider windows put an index beside them (h86 §8).
    val groups: List<Pair<String, @Composable () -> Unit>> = buildList {
        val g = this
        g.add("Listening" to { 
            BasicText("LISTENING", Modifier.padding(top = 6.dp), Tokens.Text.cardLabel.style())
            Card {
                SatellitesRow(state.satellitesOn(androidx.compose.ui.platform.LocalContext.current), actions::setSatellites, "GPS time only · your position stays on this phone")
                SwitchRow("Be counted as a listener", "Adds you to the listener estimate · off: you still listen and share", state.counted, actions::setCounted)
                SwitchRow("Show reactions", "Counts and floating emoji from other listeners", ReactPrefs.show) { ReactPrefs.set(ctx, show = it) }
                SwitchRow("Send reactions", "Off hides the tray on Now playing", ReactPrefs.send) { ReactPrefs.set(ctx, send = it) }
                if (TestFeatures.on) SwitchRow("Brocast on the lock screen", "There when you wake the phone · or tap the player", ScreenPrefs.lockPage) { ScreenPrefs.setLockPage(ctx, it) }
                SwitchRow("Show my country", "Others may see it from your internet address · off by default", state.showCountry, actions::setShowCountry)
                if (TestFeatures.on) NavRow("What leaves this phone", "Who sees your internet address, and what stays here") { LeavesPhone.open = true }
                Column(Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = openNews), Arrangement.Center) {
                    BasicText("News on the headphone button", style = Tokens.Text.bodyStrong.style())
                    BasicText(newsSummary(state.library), style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = openSatellites), Arrangement.Center) {
                    BasicText("Satellites", style = Tokens.Text.bodyStrong.style())
                    BasicText("Your chip, your sky and what limits timing", style = Tokens.Text.small.style(Ink.textSecondary))
                }
                Column(Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = openStereo), Arrangement.Center) {
                    BasicText("Stereo pair", style = Tokens.Text.bodyStrong.style())
                    BasicText(when (state.channel) { org.beachsync.proto.Renderer.LEFT -> "This phone plays Left"; org.beachsync.proto.Renderer.RIGHT -> "This phone plays Right"; org.beachsync.proto.Renderer.WOOFER -> "This phone plays Woofer"; else -> "Stereo · back to Stereo each start" }.let { if (it.startsWith("This phone plays ")) it.removePrefix("This phone plays ") + " · until the app restarts" else it }, style = Tokens.Text.small.style(Ink.textSecondary))
                }
                Column(Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = openCalibration), Arrangement.Center) {
                    BasicText("Calibration", style = Tokens.Text.bodyStrong.style())
                    val out = actions.output()
                    val cal = actions.savedCalibration(out) ?: actions.tableCalibration(out)
                    val value = if (cal.source == org.beachsync.proto.CalSource.NONE) "Not measured" else "${org.beachsync.proto.fmtMillis(cal.lagMs)} · ${cal.source.name.lowercase().replaceFirstChar { it.uppercase() }}"
                    BasicText("${out.name} · $value", style = Tokens.Text.small.style(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).toggleable(state.localTime, role = Role.Switch, onValueChange = actions::setLocalTime),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText("Local time under the clock", style = Tokens.Text.bodyStrong.style())
                        BasicText("Teddington · Greenwich stays on top", style = Tokens.Text.small.style())
                    }
                    Spacer(Modifier.width(10.dp))
                    SatellitesSwitch(state.localTime)
                }
            }
            // You (hand-off 64): identity was only reachable at first start. Each row opens the identity flow at its own step.
        })
        g.add("You" to { 
            BasicText("YOU", Modifier.padding(top = 6.dp), Tokens.Text.cardLabel.style())
            Card {
                val made = org.beachsync.proto.PearsEngine.view?.nym?.ifEmpty { null } ?: org.beachsync.proto.Identity.nym
                NavRow("Your name", made?.let { n -> n.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } + " · made from your key" } ?: "You get one when you first listen to a station") { openIdentity(IdentityAt.NAME) }
                if (TestFeatures.on && made != null) NavRow("Back up your name", if (org.beachsync.proto.Identity.backedUp) "24 words · you wrote them down" else "24 words on paper bring it back on another phone") { openIdentity(IdentityAt.BACKUP) }
                if (TestFeatures.on && !org.beachsync.proto.ReleaseNews.off(org.beachsync.proto.ReleaseNews.OWN_STATION)) {
                    androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { org.beachsync.proto.OwnStation.load(ctx) } }
                    val own = org.beachsync.proto.OwnStation
                    NavRow("Your station", if (own.published) own.name.ifBlank { "Restored from its words" } else if (own.sets.isNotEmpty()) "A draft, not published yet" else "Make one from your own music and photos", openOwn)
                }
                NavRow("Brocast on a computer", "Keeps a station on air while phones are off") { openIdentity(IdentityAt.COMPUTER) }
            }
            Card {
                var tipsReset by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                NavRow(if (tipsReset) "Tips will show again" else "Tips", if (tipsReset) "You will see each first-time hint once more" else "Show the first-time hints again") { HelperFlags.resetAll(ctx); HomeCards.reset(ctx); tipsReset = true }
                if (TestFeatures.on) {
                    NavRow("I hear an echo", "Two phones side by side: what's out, and how to fix it") { HomeCards.sheet = HomeSheet.ECHO }
                    NavRow("Bring someone in", "Your station's code, a link, or the app itself") { HomeCards.sheet = HomeSheet.BRING }
                }
                val stops = org.beachsync.proto.StopNews.all.orEmpty()
                if (TestFeatures.on && stops.isNotEmpty()) NavRow("When Brocast stopped", if (stops.size == 1) "One report, on this phone only" else "${stops.size} reports, on this phone only") { org.beachsync.proto.StopNews.open = stops.first() }
                NavRow("Definitions", "Plain-English meanings of the terms used here") { DefinitionsNav.open = true }
            }
        })
        g.add("Screen" to { 
            androidx.compose.runtime.LaunchedEffect(Unit) { ScreenPrefs.load(ctx); Goosebumps.load(ctx) }
            BasicText("SCREEN", Modifier.padding(top = 6.dp), Tokens.Text.cardLabel.style())
            Card {
                if (TestFeatures.on) LookChoice(org.beachsync.proto.ui.look.NewLook.chosen) { pickLook(ctx, it) }
                if (TestFeatures.on) { SnapPrefs.load(ctx); SwitchRow("Swipe screen by screen", "Home shows whole tiles, never a piece of one. Off: one long list", SnapPrefs.on) { SnapPrefs.set(ctx, it) } }
                if (!org.beachsync.proto.ui.look.NewLook.on) SwitchRow("New home screen", "Off shows the previous home screen", ScreenPrefs.newHome) { ScreenPrefs.setNewHome(ctx, it) }
                if (ScreenPrefs.newHome) NavRow("Arrange Home", if (TestFeatures.on) "Move, add and take off tiles, and pick a style for each" else "Place, remove, move and resize the tiles") { HomeEditRequest.pending = true; back() }
                if (TestFeatures.on) { FloodPrefs.load(ctx); NavRow("Clock colours", if (FloodPrefs.look == org.beachsync.proto.FloodLook.OFF) "Off" else "${FloodPrefs.look.label} · ${FloodPrefs.speed.label.lowercase()}", openFlood) }
                SwitchRow("No flashing", "Nothing on screen ever flashes, whatever else is set", ScreenPrefs.noFlashing) { ScreenPrefs.set(ctx, noFlashing = it) }
                SwitchRow("On air today card", "Countries on air today, on Now playing", ScreenPrefs.showOnAirToday) { ScreenPrefs.setShowOnAirToday(ctx, it) }
                SwitchRow("Show beat reports", "When other listeners report the beats where you are", ScreenPrefs.showBeatReports) { ScreenPrefs.setShowBeatReports(ctx, it) }
                if (TestFeatures.on) SwitchRow("Always count in 4", "Even where the music has 3, 5, 6 or 7 beats in a bar", ScreenPrefs.countInFour) { ScreenPrefs.setCountInFour(ctx, it) }
                if (TestFeatures.on) {
                    SwitchRow("Goosebumps", "A circle on the visuals to tap when a moment gets you · only on this phone", Goosebumps.on) { Goosebumps.turn(ctx, it) }
                    NavRow("Your moments", "What was on when you tapped it", openMoments)
                }
                Column(Modifier.alpha(if (ScreenPrefs.noFlashing) 0.4f else 1f)) {
                    SwitchRow("Flash on each new bar", if (ScreenPrefs.noFlashing) "Off while No flashing is on" else "The beat counter's border flashes on beat 1", ScreenPrefs.flashBar) { if (!ScreenPrefs.noFlashing) ScreenPrefs.set(ctx, barFlash = it) }
                }
            }
        })
        g.add("Time" to { 
            BasicText("TIME", Modifier.padding(top = 6.dp), Tokens.Text.cardLabel.style())
            InternetTimeCard(state.session?.ntp ?: org.beachsync.proto.ClockRounds.idleNtp, actions)
            // Flowtime realignment (user, 29 Nov): was the Stream gap card on Now playing. Auto or Manual, and the period a gap closes over.
            Card { NavRow("Flowtime realignment", realignSummary(state), openRealign) }
            // Archive (hand-off 64): only Open Kept for now. In the beta every set is kept, so Keep and Size limit have nothing to set, and there's no Archive screen yet.
        })
        g.add("Archive" to { 
            BasicText("ARCHIVE", Modifier.padding(top = 6.dp), Tokens.Text.cardLabel.style())
            Card { NavRow("Open Kept", "Every set on this phone · all kept in the beta", openKept) }
            // Where the sets are kept: Music/Brocast stays after an uninstall, and needs All files access.
            Card { NavRow(state.musicFolderText, "Tap to choose where sets are kept · a change takes effect when Brocast restarts") { state.musicChoiceOpen = true } }
        })
        g.add("Delivery" to { 
            BasicText("DELIVERY", Modifier.padding(top = 6.dp), Tokens.Text.cardLabel.style())
            // Swarm › Block (hand-off 46): the one place to undo it.
            // Once shown, the card stays while this page is open, so unblocking never shifts the page under the finger (a second tap opened Your identity).
            val blocked = org.beachsync.proto.PearsEngine.blocked
            var undo by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Set<String>>(emptySet()) }
            if (blocked.isNotEmpty() || undo.isNotEmpty()) Card {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                Row(Modifier.heightIn(min = Tokens.Space.touchTarget.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        BasicText("Blocked listeners", style = Tokens.Text.bodyStrong.style())
                        BasicText(if (blocked.isNotEmpty()) "${blocked.size} blocked · they can't connect to you" else "${undo.size} unblocked · they can connect again", style = Tokens.Text.small.style(Ink.textSecondary))
                    }
                    if (blocked.isNotEmpty()) BasicText("Unblock all", Modifier.clickable(role = Role.Button) { undo = blocked; org.beachsync.proto.PearsEngine.setBlocked(ctx, emptySet()) }.padding(10.dp), Tokens.Text.body.style(Ink.accent))
                    else BasicText("Undo", Modifier.clickable(role = Role.Button) { org.beachsync.proto.PearsEngine.setBlocked(ctx, undo); undo = emptySet() }.padding(10.dp), Tokens.Text.body.style(Ink.accent))
                }
            }
            Card { NavRow("Where it came from", "Which listener sent each block of a set", openWhereFrom) }
            Card { SwitchRow("Thank-you notes", "Once a day, after you've kept someone listening an hour", ReactPrefs.thanks) { ReactPrefs.set(ctx, thanks = it) } }
            // No made-up figures or switches that do nothing (hand-off 91 §3); without Test features they stay, marked.
            if (TestFeatures.on) Card { NavRow("Data and sharing", "Blossom, and how a station's chat works", openData) }
            else Card {
                BasicText("DEMO: nothing here reaches a mesh yet", style = Tokens.Text.cardLabel.style(Ink.warn))
                SwitchRow("Share with other listeners", "On Wi-Fi as your profile allows · never on mobile data unless you choose", DemoSharing.shareOn) { DemoSharing.shareOn = it }
                Column(Modifier.fillMaxWidth().heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = openData), Arrangement.Center) {
                    BasicText("Data and sharing", style = Tokens.Text.bodyStrong.style())
                    BasicText("${DemoSharing.profileLine} · shared 1.2 GB today on Wi-Fi", style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
            // Advanced (hand-off 64): the Sync view row the spec promised, with the other sync checks beside it.
        })
        g.add("Advanced" to { 
            BasicText("ADVANCED", Modifier.padding(top = 6.dp), Tokens.Text.cardLabel.style())
            Card {
                NavRow("Sync view", "Check two phones side by side, by eye and ear", openSync)
                NavRow("Beat sync view", "The same, flashing on a snare in the music", openBeat)
                NavRow("Camera test card", "Film phones side by side to time screen and sound", openTestCard)
            }
        })
        g.add("Developer" to { 
            BasicText("DEVELOPER", Modifier.padding(top = 6.dp), Tokens.Text.cardLabel.style())
            Card {
                NavRow("Bass equaliser", "Woofer presets, filters and speaker protection · ${state.woofer.preset}") { openBassEq() }
                if (TestFeatures.on) NavRow("Run a test", "A short test you start when you like · saved on this phone", openTests)
                NavRow("Developer options", "Test bench · resets after a reboot") { openDeveloper() }
            }
        })
    }
    if (wc == WindowClass.COMPACT) {
        Box(Modifier.fillMaxSize().background(Ink.bg)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding(wc, gutter = 16.dp)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ScreenHeader("Settings", back)
                for ((_, g) in groups) g()
                Card { VersionRow() }   // last, for everyone (hand-off 97)
            }
            TopScrim(Modifier.align(Alignment.TopCenter))
        }
    } else SettingsTwoPane(wc, groups, back)
}

/** h86 §8: an index of the groups beside the detail, which lists every group in order; a tap scrolls the detail, and the index follows the scroll. */
@Composable
private fun SettingsTwoPane(wc: WindowClass, groups: List<Pair<String, @Composable () -> Unit>>, back: () -> Unit) {
    val ins = rememberSafeInsets()
    val scroll = rememberScrollState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val ys = remember { FloatArray(groups.size) }
    var viewportY by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var picked by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val topPx = with(density) { (ins.top + wc.top).toPx() }
    // Selected: the last group whose top has reached the top of the detail (a little slack), while scrolling or after a tap.
    val following by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf {
        var best = 0; var bestY = -1f
        for (i in ys.indices) if (ys[i] - viewportY - topPx <= scroll.value + 24f && ys[i] >= bestY) { best = i; bestY = ys[i] }
        best
    } }
    androidx.compose.runtime.LaunchedEffect(scroll.isScrollInProgress) { if (scroll.isScrollInProgress) picked = -1 }
    val selected = if (picked >= 0) picked else following
    val indexW = if (wc == WindowClass.COMPACT_HEIGHT) 200.dp else 230.dp
    Row(Modifier.fillMaxSize().background(Ink.bg)) {
        Column(Modifier.width(indexW + ins.left).fillMaxHeight().background(Color(0xFF0D1014)).verticalScroll(rememberScrollState()).padding(start = ins.left, top = ins.top + wc.top, bottom = ins.bottom + wc.bottom, end = 8.dp)) {
            ScreenHeader("Settings", back)
            groups.forEachIndexed { i, (name, _) ->
                val on = i == selected
                Box(
                    Modifier.fillMaxWidth().height(44.dp).background(if (on) Ink.accent.copy(alpha = 0.12f) else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable(role = Role.Tab, onClickLabel = "Show $name") { picked = i; scope.launch { scroll.animateScrollTo((ys[i] - viewportY - topPx).toInt().coerceAtLeast(0)) } },
                    Alignment.CenterStart,
                ) {
                    if (on) Box(Modifier.width(3.dp).fillMaxHeight().background(Ink.accent))
                    BasicText(name, Modifier.padding(start = 14.dp), Tokens.Text.bodyStrong.style(if (on) Ink.accent else Ink.text), maxLines = 1)
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(Ink.cardBorder))
        Box(Modifier.weight(1f).fillMaxHeight().onGloballyPositioned { viewportY = it.positionInRoot().y }) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val twoCols = maxWidth >= 1100.dp
                // Left: Listening, You, Archive, Advanced. Right: Screen, Time, Delivery, Developer (a switch is never far from its label).
                val left = if (twoCols) listOf(0, 1, 4, 6) else groups.indices.toList()
                val right = if (twoCols) listOf(2, 3, 5, 7) else emptyList()
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(pagePadding(wc, gutter = 24.dp, startIsRail = true)), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        for (col in listOf(left, right).filter { it.isNotEmpty() }) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (i in col) androidx.compose.runtime.key(i) {
                                Column(Modifier.onGloballyPositioned { ys[i] = it.positionInRoot().y + scroll.value }, verticalArrangement = Arrangement.spacedBy(8.dp)) { groups[i].second() }
                            }
                        }
                    }
                }
                TopScrim(Modifier.align(Alignment.TopCenter))
            }
        }
    }
}

private const val SETTINGS_TICK_MS = 1000L

/** One grey line for the Flowtime realignment row: the mode, then the held gap and what is happening to it. */
private fun realignSummary(state: BenchState): String {
    val mode = if (state.nudgeMode == org.beachsync.proto.NudgeMode.MANUAL) "Manual" else "Auto"
    val n = state.session?.nudge ?: return "$mode · closes any gap when flowtime moves"
    val boot = org.beachsync.proto.Session.nowBoot()
    val gap = n.gapAt(boot)
    return when {
        gap == 0L -> "$mode · in step"
        n.state.closing -> "$mode · realigning ${org.beachsync.proto.fmtSigned(gap.toDouble())}, ${org.beachsync.proto.fmtDuration(n.secondsLeft(boot) * 1e9)} left"
        else -> "$mode · ${org.beachsync.proto.gapWord(gap).lowercase()} ${org.beachsync.proto.fmtDuration(gap.toDouble())} · waiting for Go"
    }
}

/** A 60 px row that opens another screen: title, one grey line and a chevron. */
@Composable
internal fun NavRow(title: String, detail: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(title, style = Tokens.Text.bodyStrong.style())
            BasicText(detail, style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        BasicText("›", Modifier.padding(start = 10.dp), Tokens.Text.screenTitle.style(Ink.textSecondary))
    }
}

/**
 * "Keep satellites warm": how often a periodic job briefly wakes the satellite receiver while Brocast is closed, so time is ready fast.
 * Any value but Off needs background location ("Allow all the time"); refused, it goes back to Off.
 */
@Composable
private fun KeepWarmChoice(actions: BenchActions) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var warm by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(org.beachsync.proto.NtpSettings.warmMin) }
    var asking by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    BasicText("Keep satellites warm (while closed)", style = Tokens.Text.body.style(Ink.textSecondary))
    val shape = RoundedCornerShape(Tokens.Radius.control.dp)
    Row(Modifier.fillMaxWidth().border(Tokens.Stroke.control.dp, Ink.border, shape).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        warmChoices(warm).forEach { m ->
            val on = m == warm
            Box(
                Modifier.weight(1f).heightIn(min = Tokens.Space.touchTarget.dp).background(if (on) Ink.track else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(Tokens.Radius.control.dp - 3.dp))
                    .selectable(on, role = Role.RadioButton) {
                        if (m == 0 || actions.hasBackgroundLocation()) { org.beachsync.proto.NtpSettings.setWarm(ctx, m); warm = m } else asking = m
                    },
                Alignment.Center,
            ) { BasicText(when { m == 0 -> "Off"; m == 60 -> "Hourly"; m == 180 -> "3 h (recommended)"; m % 60 == 0 -> "${m / 60} h"; else -> "$m min" }, style = Tokens.Text.small.style(if (on) Ink.text else Ink.muted).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center)) }
        }
    }
    BasicText(
        when {
            warm == 0 -> "Off: the first fix when you open Brocast takes about 2.5 minutes (cold start), and the phone's battery is untouched."
            else -> "On: while Brocast is closed, the satellite receiver wakes for a few seconds ${if (warm >= 60) (if (warm == 60) "every hour" else "every ${warm / 60} hours") else "every $warm min"}, so the first fix when you open Brocast takes about 30 seconds instead of 2.5 minutes. Small battery cost; skipped when the battery is under 20% and not charging."
        } + (if (warm == org.beachsync.proto.NtpSettings.WARM_DEFAULT_MIN) " (Recommended: every 3 hours keeps the satellite data fresh, which lasts about 4 hours.)" else "") + " Needs location 'Allow all the time'.",
        style = Tokens.Text.small.style(Ink.textSecondary),
    )
    asking?.let { m ->
        Sheet({ asking = null }) {
            BasicText("Keep satellites warm while Brocast is closed?", style = Tokens.Text.screenTitle.style())
            BasicText(
                "To warm satellites while Brocast is closed, Android needs location 'Allow all the time'. Brocast uses it only to time the satellite receiver; your position never leaves the phone.",
                style = Tokens.Text.body.style(Ink.textSecondary),
            )
            PillButton("Continue", true) {
                asking = null
                actions.askBackgroundLocation { granted ->
                    val v = if (granted) m else 0
                    org.beachsync.proto.NtpSettings.setWarm(ctx, v); warm = v
                }
            }
            PillButton("Not now", false) { asking = null }
        }
    }
}

/** What a round costs now that every server is asked: 76 bytes there and 76 back for each. */
private fun roundSize() = org.beachsync.proto.NtpServers.pool().size.let { "$it servers, about ${(it * 152 + 1023) / 1024} KB" }

/** Settings › Time › Internet time (hand-off 69): how often the phone asks the time servers, the last round, and Round now. */
@Composable
private fun InternetTimeCard(ntp: org.beachsync.proto.NtpClient?, actions: BenchActions) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var every by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(org.beachsync.proto.NtpSettings.intervalMin) }
    val tick = rememberTick(1000L).value
    Card {
        BasicText("Internet time", style = Tokens.Text.screenTitle.style())
        BasicText("Ask the time servers", style = Tokens.Text.body.style(Ink.textSecondary))
        val labels = listOf("1 min", "5 min", "10 min", "30 min", "Only when needed")
        val shape = RoundedCornerShape(Tokens.Radius.control.dp)
        Row(Modifier.fillMaxWidth().border(Tokens.Stroke.control.dp, Ink.border, shape).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            org.beachsync.proto.NtpSettings.CHOICES_MIN.forEachIndexed { i, m ->
                val on = m == every
                Box(
                    Modifier.weight(if (i == 4) 1.5f else 1f).heightIn(min = Tokens.Space.touchTarget.dp).background(if (on) Ink.track else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(Tokens.Radius.control.dp - 3.dp))
                        .selectable(on, role = Role.RadioButton) { org.beachsync.proto.NtpSettings.setInterval(ctx, m); every = m },
                    Alignment.Center,
                ) { BasicText(labels[i], style = Tokens.Text.small.style(if (on) Ink.text else Ink.muted).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center)) }
            }
        }
        BasicText(
            if (every == org.beachsync.proto.NtpSettings.ONLY_WHEN_NEEDED) "Only when needed: when satellites aren't in charge and the ± passes 5 ms, or the phone's clock jumps. A round asks ${roundSize()}."
            else "$every min${if (every == 10) " (default)" else ""}: a round asks ${roundSize()}.",
            style = Tokens.Text.small.style(Ink.textSecondary),
        )
        if (!org.beachsync.proto.BuildConfig.PLAY) KeepWarmChoice(actions)
        ClockSheetLink()   // hand-off 75: under the round interval
        if (TestFeatures.on) NavRow("Places", placesSummary()) { NtpServersNav.open = true }
        else NavRow("Internet time servers", ntpServersSummary()) { NtpServersNav.open = true }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val last = ntp?.lastRoundWallMs ?: 0L
            BasicText(
                if (last == 0L) "no round yet" else "last round " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(last)) +
                    " · ${(if (TestFeatures.on) placesUsed() else null) ?: "${ntp?.lastUsed} servers"} · ±" + org.beachsync.proto.fmtMillis(ntp?.boundMs ?: 0.0),
                Modifier.weight(1f), Tokens.Text.valueSmall.style(Ink.textSecondary),
            )
            Box(Modifier.width(112.dp)) { PillButton("Round now", false) { ntp?.roundNow() } }
        }
    }
}
private fun warmChoices(current: Int) = (org.beachsync.proto.NtpSettings.WARM_CHOICES_MIN + current).distinct().sorted()
