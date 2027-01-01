package org.beachsync.proto.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.beachsync.proto.NameTag
import org.beachsync.proto.OwnStation
import org.beachsync.proto.StationEntry
import org.beachsync.proto.StationHistory

/*
 * Settings, You: a computer that keeps a station on air while phones are off (BL-256, docs/keeper.md). The phone can't set the computer up, so it gives the one line to type, with the
 * station's own link in it, and a way to get that line to the computer. The link is public; nothing secret is on this page.
 */

internal const val KEEPER_LEAD = "Any computer that stays on can keep a station's music going while phones are off. It needs only the station's link, never its secret words."
internal const val KEEPER_GUIDE = "https://github.com/high-altitude-dog/brocast/blob/HEAD/docs/keeper.md"

internal class KeeperLink(val name: String, val own: Boolean, link: String) { val line = "node keeper/keep.js \"$link\"" }

/** The listener's own station if it has one on air, else the one it's tuned to; null with neither. */
@Composable
internal fun rememberKeeperLink(state: BenchState?): KeeperLink? {
    val ctx = LocalContext.current
    val mine = OwnStation.key?.takeIf { OwnStation.published }
    if (mine != null) return KeeperLink(OwnStation.name.ifBlank { stationNamed(mine) }, true, "brocast://station/$mine")
    val key = state?.stationKey?.trim()?.lowercase()?.takeIf { it.length == 64 } ?: return null
    val known by produceState<StationEntry?>(null, key) { value = withContext(Dispatchers.IO) { StationHistory.load(ctx).firstOrNull { it.key == key } } }
    return KeeperLink(stationNamed(key), false, known?.link ?: "brocast://station/$key")
}

internal fun sendKeeper(ctx: Context, k: KeeperLink) {
    val text = "To keep ${k.name} on air from a computer that stays on:\n\n1. The guide: $KEEPER_GUIDE\n2. Then start it with this line:\n\n${k.line}\n"
    runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Keep ${k.name} on air").putExtra(Intent.EXTRA_TEXT, text), null)) }
}

/** The tuned look's page. */
@Composable
internal fun KeeperPage(state: BenchState?, close: () -> Unit) {
    Named(NameTag.KEEPER)
    val ctx = LocalContext.current; val k = rememberKeeperLink(state)
    Screen {
        ScreenHeader("Brocast on a computer", close)
        BasicText(KEEPER_LEAD, style = Tokens.Text.body.style(Ink.textSecondary))
        if (k == null) { Card(NameTag.IN_ON_A_COMPUTER_NO_STATION) { BasicText("Find a station first, or make your own. Then its steps are here.", style = Tokens.Text.body.style()) }; return@Screen }
        Card(NameTag.IN_ON_A_COMPUTER_STEPS) {
            BasicText(if (k.own) "YOUR OWN STATION" else "THE STATION YOU'RE TUNED TO", style = Tokens.Text.cardLabel.style())
            BasicText(k.name, style = Tokens.Text.bodyStrong.style())
            BasicText("1. Open the guide on the computer and put the keeper on. It needs about 300 MB, and space for the music.", style = Tokens.Text.body.style())
            BasicText("2. Start it with this line:", style = Tokens.Text.body.style())
            SelectionContainer { BasicText(k.line, Modifier.fillMaxWidth().background(Ink.track, RoundedCornerShape(Tokens.Radius.control.dp)).padding(12.dp), Tokens.Text.valueSmall.style(Ink.textSecondary).copy(fontSize = 12.sp, lineHeight = 17.sp)) }
            BasicText("3. Leave this phone open, on Wi-Fi, until the computer says that all sets are there. From then on the station goes on without it.", style = Tokens.Text.body.style())
        }
        PillButton("Send the steps to my computer", true) { sendKeeper(ctx, k) }
        BasicText("Listeners can see the computer's network address, as with any phone that shares. It never gets the station's 24 words.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}
