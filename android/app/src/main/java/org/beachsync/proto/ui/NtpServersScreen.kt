package org.beachsync.proto.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.NtpMode
import org.beachsync.proto.NtpServers
import org.beachsync.proto.NtpSurvey
import org.beachsync.proto.addHostVerdict
import org.beachsync.proto.checkHost
import org.beachsync.proto.cleanHostName

/** Opens [NtpServersScreen] over Settings, so no app page or MainActivity wiring is needed. */
object NtpServersNav {
    var open by mutableStateOf(false)
}

private val REGION_NAMES = mapOf("EU" to "Europe", "NA" to "North America", "ASIA" to "Asia", "SA" to "South America", "AFR" to "Africa")

/** The Settings row's grey line. */
fun ntpServersSummary(): String =
    if (NtpServers.mode == NtpMode.AUTO) "Auto · nearest of ${NtpServers.hosts.size + NtpServers.added.size}"
    else "Your choice · ${NtpServers.pool().size} servers"

/**
 * Settings > Internet time servers (BL-103). Auto (default): Brocast picks the nearest, fastest servers from the whole list.
 * Choose: only ticked servers. Add: a typed server is checked once and added only if it answers as a primary time server
 * (stratum 1). Either way each round asks about 12, compares them and drops the odd ones out. Kept in prefs "ntp_servers".
 */
@Composable
fun NtpServersScreen(back: () -> Unit) {
    BackHandler(onBack = back)
    var mode by remember { mutableStateOf(NtpServers.mode) }
    var chosen by remember { mutableStateOf(NtpServers.chosen) }
    var added by remember { mutableStateOf(NtpServers.added) }
    var typed by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var verdict by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listed = NtpServers.hosts
    val total = listed.size + added.size

    fun tick(h: String, on: Boolean) { val s = if (on) chosen + h else chosen - h; NtpServers.setChosen(s); chosen = s }

    Column(
        Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().verticalScroll(rememberScrollState())
            .padding(top = Tokens.Space.screenPaddingTop.dp, start = Tokens.Space.screenPaddingSide.dp, end = Tokens.Space.screenPaddingSide.dp, bottom = Tokens.Space.screenPaddingBottom.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ScreenHeader("Internet time servers", back)
        Card {
            BasicText(
                "Brocast checks its clock against public time servers that are set straight from atomic clocks or satellites. " +
                    "Each round asks about 12 of them, compares the answers and leaves out any that disagree.",
                style = Tokens.Text.small.style(Ink.textSecondary),
            )
            ModeRow("Auto (recommended)", "The nearest, fastest servers from all $total. A server that doesn't answer is skipped and tried again later.", mode == NtpMode.AUTO) {
                NtpServers.setMode(NtpMode.AUTO); mode = NtpMode.AUTO
            }
            ModeRow("Choose servers", "Only the servers you tick below.", mode == NtpMode.CHOOSE) {
                if (chosen.isEmpty()) {
                    // Start from what Auto uses now, else the nearest dozen, so the clock keeps working while the listener picks.
                    val all = NtpServers.prior(null, NtpServers.pool())
                    val start = NtpSurvey.ranking(all.toHashSet()).ifEmpty { all.take(12) }.toSet()
                    NtpServers.setChosen(start); chosen = start
                }
                NtpServers.setMode(NtpMode.CHOOSE); mode = NtpMode.CHOOSE
            }
            if (mode == NtpMode.CHOOSE) {
                val n = chosen.count { c -> listed.any { it.host == c } || c in added }
                BasicText(
                    when {
                        n == 0 -> "None ticked: all servers are used until you tick some."
                        n < 4 -> "$n ticked. Tick at least 4, so a wrong answer can be spotted; 6 or more is better."
                        else -> "$n ticked."
                    },
                    style = Tokens.Text.small.style(if (n in 1..3) Ink.warn else Ink.textSecondary),
                )
            }
        }

        BasicText("ADD A SERVER", Modifier.padding(top = 6.dp), Tokens.Text.cardLabel.style())
        Card {
            BasicText("Type a time server's name. Brocast asks it once and adds it only if it answers as a primary time server.", style = Tokens.Text.small.style(Ink.textSecondary))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicTextField(
                    typed, { typed = it; verdict = null },
                    Modifier.weight(1f).heightIn(min = Tokens.Space.touchTarget.dp).background(Ink.bg, RoundedCornerShape(Tokens.Radius.control.dp))
                        .border(Tokens.Stroke.control.dp, Ink.grid, RoundedCornerShape(Tokens.Radius.control.dp)).padding(horizontal = 10.dp, vertical = 13.dp),
                    singleLine = true, textStyle = Tokens.Text.small.style(), cursorBrush = SolidColor(Ink.accent),
                    decorationBox = { inner -> if (typed.isEmpty()) BasicText("time.example.org", style = Tokens.Text.small.style(Ink.faint)); inner() },
                )
                Box(Modifier.width(112.dp)) {
                    PillButton(if (checking) "Checking…" else "Check and add", false) {
                        if (checking) return@PillButton
                        val h = cleanHostName(typed)
                        if (h == null) { verdict = "That isn't a valid server name. Use a name like time.example.org."; return@PillButton }
                        checking = true; verdict = null
                        scope.launch {
                            val probe = withContext(Dispatchers.IO) { checkHost(h) }
                            val bad = addHostVerdict(probe)
                            if (bad == null) {
                                NtpServers.addHost(h); added = NtpServers.added; chosen = NtpServers.chosen; typed = ""
                                verdict = "Added $h."
                            } else verdict = bad
                            checking = false
                        }
                    }
                }
            }
            verdict?.let { BasicText(it, style = Tokens.Text.small.style(if (it.startsWith("Added")) Ink.textSecondary else Ink.warn)) }
            for (h in added) {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (mode == NtpMode.CHOOSE) { Tick(h in chosen) { tick(h, it) }; Spacer(Modifier.width(10.dp)) }
                    BasicText(h, Modifier.weight(1f), Tokens.Text.body.style())
                    BasicText("Remove", Modifier.clickable(role = Role.Button) { NtpServers.removeHost(h); added = NtpServers.added; chosen = NtpServers.chosen }.padding(10.dp), Tokens.Text.body.style(Ink.accent))
                }
            }
        }

        if (mode == NtpMode.CHOOSE) {
            for ((region, hs) in listed.groupBy { it.region }) {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText((REGION_NAMES[region] ?: region).uppercase() + " · ${hs.size}", Modifier.weight(1f), Tokens.Text.cardLabel.style())
                    val all = hs.all { it.host in chosen }
                    BasicText(if (all) "Untick all" else "Tick all", Modifier.clickable(role = Role.Button) {
                        val s = if (all) chosen - hs.map { it.host }.toSet() else chosen + hs.map { it.host }
                        NtpServers.setChosen(s); chosen = s
                    }.padding(8.dp), Tokens.Text.small.style(Ink.accent))
                }
                Card {
                    for (h in hs) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(h.host in chosen, role = Role.Checkbox) { tick(h.host, it) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TickBox(h.host in chosen)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                BasicText(h.host, style = Tokens.Text.body.style())
                                BasicText("${h.operator} · ${h.city}", style = Tokens.Text.small.style(Ink.textSecondary))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeRow(title: String, detail: String, on: Boolean, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(on, role = Role.RadioButton, onClick = pick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(20.dp).border(2.dp, if (on) Ink.accent else Ink.muted, RoundedCornerShape(10.dp)), Alignment.Center) {
            if (on) Box(Modifier.size(10.dp).background(Ink.accent, RoundedCornerShape(5.dp)))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(title, style = Tokens.Text.bodyStrong.style())
            BasicText(detail, style = Tokens.Text.small.style(Ink.textSecondary))
        }
    }
}

@Composable
private fun TickBox(on: Boolean) {
    Box(Modifier.size(22.dp).background(if (on) Ink.accent else Ink.bg, RoundedCornerShape(5.dp)).border(2.dp, if (on) Ink.accent else Ink.muted, RoundedCornerShape(5.dp)), Alignment.Center) {
        if (on) BasicText("✓", style = Tokens.Text.small.style(Ink.onAccent))
    }
}

@Composable
private fun Tick(on: Boolean, change: (Boolean) -> Unit) {
    Box(Modifier.toggleable(on, role = Role.Checkbox, onValueChange = change).padding(4.dp)) { TickBox(on) }
}
