package org.beachsync.proto.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.*

/**
 * The station's Keet conversation, over the whole screen, from any Chat button in any look (KeetChatSheets). Reading needs no Keet and tells nobody anything; [join] goes to
 * Keet itself, null when the station gave no link. Words and order: TalkPlan. Messages are strangers' words: shown as text, never as a link or a picture.
 */
@Composable
internal fun TalkPage(talk: Talk, station: String, installed: Boolean, back: () -> Unit, join: (() -> Unit)?) {
    BackHandler { back() }
    val zone = remember { java.time.ZoneId.systemDefault() }
    val rows = remember(talk) { TalkPlan.rows(talk.messages, System.currentTimeMillis(), zone).asReversed() }
    val scroll = rememberLazyListState()
    // The newest is at the bottom. A new one comes into view only if the listener was there already, not while they read back.
    val newest = talk.messages.lastOrNull()?.s
    LaunchedEffect(newest) { if (scroll.firstVisibleItemIndex <= 2) scroll.scrollToItem(0) }
    Column(Modifier.fillMaxSize().background(Ink.bg).pointerInput(Unit) { detectTapGestures { } }.systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            androidx.compose.foundation.Image(painterResource(org.beachsync.proto.R.drawable.keet_parakeet), null, Modifier.size(36.dp).clip(CircleShape).border(1.dp, Ink.border, CircleShape))
            Column(Modifier.weight(1f)) {
                BasicText("Chat", Modifier.semantics { heading() }, Tokens.Text.screenTitle.style().copy(fontSize = 22.sp))
                BasicText(station, style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = back).padding(horizontal = 12.dp), Alignment.Center) { BasicText("Close", style = Tokens.Text.bodyStrong.style(Ink.accent)) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.border))
        if (rows.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), Alignment.Center) { BasicText(TalkPlan.QUIET, style = Tokens.Text.body.style(Ink.textSecondary)) }
        else LazyColumn(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth(), scroll, reverseLayout = true, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
            items(rows, key = { it.key }) { r ->
                when (r) {
                    is TalkDay -> BasicText(r.text, Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 2.dp), Tokens.Text.small.style(Ink.textSecondary).copy(textAlign = TextAlign.Center))
                    is TalkLine -> SaidLine(r, TalkPlan.time(r.said.atS, zone))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.border))
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp)) {
            BasicText(if (join != null) TalkPlan.NOTE else TalkPlan.NO_ROOM, style = Tokens.Text.small.style(Ink.textSecondary))
            if (join != null) Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).background(Ink.accent, RoundedCornerShape(Tokens.Radius.pill.dp)).clickable(role = Role.Button, onClick = join), Alignment.Center) {
                BasicText(TalkPlan.join(installed), style = Tokens.Text.bodyStrong.style(Ink.onAccent))
            }
        }
    }
}

@Composable
private fun SaidLine(r: TalkLine, time: String) {
    val m = r.said; val edited = if (m.edited) "edited" else null
    Column(
        Modifier.fillMaxWidth().padding(top = if (r.head) 14.dp else 4.dp).semantics(mergeDescendants = true) { contentDescription = listOfNotNull(TalkPlan.by(m.by), time, m.text, edited).joinToString(". ") },
        Arrangement.spacedBy(2.dp),
    ) {
        if (r.head) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            BasicText(TalkPlan.by(m.by), Modifier.weight(1f, fill = false), Tokens.Text.bodyStrong.style(if (m.by.isEmpty()) Ink.textSecondary else Ink.text), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            BasicText(time, style = Tokens.Text.small.style(Ink.textSecondary))
        }
        BasicText(m.text, style = Tokens.Text.body.style(Ink.text))
        if (edited != null) BasicText(edited, style = Tokens.Text.small.style(Ink.textSecondary))
    }
}
