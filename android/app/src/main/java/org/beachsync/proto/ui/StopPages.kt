package org.beachsync.proto.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.NameTag
import org.beachsync.proto.Stop
import org.beachsync.proto.StopKind
import org.beachsync.proto.StopNews
import org.beachsync.proto.StopPlan
import org.beachsync.proto.StopSent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "Today at 16:09", in the phone's own time. */
internal fun stopWhen(s: Stop): String {
    val t = Instant.ofEpochMilli(s.atMs).atZone(ZoneId.systemDefault()); val today = LocalDate.now()
    val day = when (t.toLocalDate()) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH).format(t) }
    return "$day at ${DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).format(t)}"
}

internal fun stopWords(s: Stop) = if (s.kind == StopKind.STUCK) "Brocast stopped answering" else "Brocast stopped by itself"

@Composable
internal fun StopCard(s: Stop, no: Act) {
    val n = StopPlan.today(StopNews.all.orEmpty(), System.currentTimeMillis())
    MessageCard(stopWhen(s), stopWords(s), (if (n > 1) "$n times in a day. " else "") + "This phone wrote down what happened. Nobody else has it unless you send it.", Tone.QUIET, Act("See the report") { StopNews.open = s }, no)
}

/** The report, whole, before anything is sent: what's on this page is what goes. */
@Composable
internal fun StopPage(s: Stop, back: () -> Unit) {
    Named(NameTag.STOPPED)
    val ctx = LocalContext.current
    val text = remember(s) { StopNews.text(ctx, s) }
    LaunchedEffect(s) { StopNews.answered(ctx) }
    val station = org.beachsync.proto.PearsEngine.stationKeyNow?.let { stationNamed(it) }
    val sent = remember(s, StopNews.moved) { StopNews.sent(ctx, s) }
    BackHandler(onBack = back)
    MessagePage(
        stopWhen(s), stopWords(s), StopPlan.where(sent, station), back, size = 34f, title = "Report",
        first = when {
            station == null || sent == StopSent.REFUSED -> Act("Share the report") { StopNews.send(ctx, s) }
            sent == StopSent.NO -> Act("Send it to the station") { StopNews.toStation(ctx, s) }
            else -> null
        },
        second = if (sent == StopSent.WAITING) Act("Don’t send it", Look.WORD) { StopNews.notAfterAll(ctx, s) } else Act("Delete it", Look.WORD) { StopNews.delete(ctx, s); back() },
        middle = {
            BasicText("This is all of it. Links, network addresses, keys and places are taken out." + if (station != null && sent == StopSent.NO) " It goes to $station and nobody else, and is kept there without your name." else "",
                style = Tokens.Text.body.style(Ink.textSecondary))
            val shape = RoundedCornerShape(12.dp)
            SelectionContainer(Modifier.fillMaxWidth().background(Ink.surface, shape).border(Tokens.Stroke.card.dp, Ink.border, shape).padding(12.dp)) {
                BasicText(text, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 12.sp, lineHeight = 17.sp))
            }
            if (station != null && sent != StopSent.REFUSED) PlainRow("Share it another way") { StopNews.send(ctx, s) }
            for (o in StopNews.all.orEmpty()) if (o.atMs != s.atMs) PlainRow(stopWhen(o)) { StopNews.open = o }
        },
    )
}
