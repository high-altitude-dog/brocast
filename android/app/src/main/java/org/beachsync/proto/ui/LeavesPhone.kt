package org.beachsync.proto.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.beachsync.proto.*

object LeavesPhone { var open by mutableStateOf(false) }

/** The phone's settings as they are now, for [PrivacyPlan]. */
@Composable
internal fun rememberLeaving(state: BenchState): Leaving {
    val ctx = LocalContext.current
    rememberTick(2000L).value
    val view = PearsEngine.view
    return Leaving(
        view?.peers?.size ?: 0, state.counted, state.showCountry, BlossomHttp.useServers(ctx), if (News.on) News.feed(state.library)?.first else null, NtpSettings.intervalMin,
        NtpServers.pool().size, ReactPrefs.send, if (OwnStation.published && OwnStation.paused == null) OwnStation.name.ifBlank { "On air" } else null, Party.joined, state.satellitesOn(ctx), Identity.nym?.let(::nymCase), Waiting.car, org.beachsync.proto.BtcMap.run { load(ctx); on },
    )
}

/** Settings › What leaves this phone (R15): who sees what, from the settings as they are now. */
@Composable
internal fun LeavesPhonePage(state: BenchState, back: () -> Unit) {
    Named(NameTag.LEAVES)
    BackHandler(onBack = back)
    val f = rememberLeaving(state)
    Screen {
        ScreenHeader("What leaves this phone", back)
        BasicText(PrivacyPlan.INTRO, style = Tokens.Text.body.style(Ink.textSecondary))
        Rows("WHO SEES YOUR INTERNET ADDRESS", PrivacyPlan.seen(f))
        Rows("WHAT YOU SHARE", PrivacyPlan.sent(f))
        Rows("WHAT STAYS HERE", PrivacyPlan.kept(f))
    }
}

@Composable
private fun Rows(title: String, rows: List<LeaveRow>) {
    BasicText(title, Modifier.padding(top = 6.dp).semantics { heading() }, Tokens.Text.cardLabel.style())
    Card(NameTag.IN_WHAT_LEAVES_THIS_PHONE_LIST) {
        for (r in rows) Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) { }, Arrangement.spacedBy(3.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                BasicText(r.who, Modifier.weight(1f), Tokens.Text.bodyStrong.style())
                BasicText(r.now, Modifier.widthIn(max = 170.dp), Tokens.Text.body.style(if (r.on) Ink.text else Ink.muted).copy(textAlign = TextAlign.End))
            }
            BasicText(r.what, style = Tokens.Text.small.style(Ink.textSecondary))
        }
    }
}
