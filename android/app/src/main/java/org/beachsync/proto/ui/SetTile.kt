package org.beachsync.proto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.Listening

/**
 * The set list with a screen of its own (user, 1 Jan 2027; it was a button on the player): what is on, what comes after it and when, and what is here of it. As many as fit; Later and Earlier
 * turn the page, because a swipe up or down goes to the next tile. A tap on a set, or on the words above, opens the whole Set list page.
 */
@Composable
internal fun JumboSetList(l: Listening, open: () -> Unit) {
    val lib = l.lib; val order = remember(lib?.editions, lib?.dMs, l.boot / 2_000_000_000L) { lib?.let { runningOrder(it.editions, it.dMs, l.utc) } }
    val slots = order?.let { listOfNotNull(it.now) + it.next }.orEmpty()
    if (lib == null || slots.isEmpty()) { Jumbo("Set list", "No order yet", "it comes with the station", open, "open the set list") { c -> JumboNobody(c) }; return }
    val here = lib.haveSets; val total = lib.totalSets; val now = order?.now
    var page by remember { mutableIntStateOf(0) }; var per by remember { mutableIntStateOf(slots.size) }; val pages = JumboPlan.pages(slots.size, per)
    LaunchedEffect(now?.startNs) { page = 0 }   // another set is on: back to it
    val at = page.coerceIn(0, pages - 1)
    Jumbo("Set list", "$total ${if (total == 1) "set" else "sets"}", if (here >= total) "All on this phone" else "$here of $total on this phone", open, "open the set list", foot = if (pages < 2) null else ({
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            WordButton("Earlier", Ink.accent, at > 0) { page = at - 1 }
            BasicText("${at + 1} of $pages", style = figure(14f, Ink.textSecondary), maxLines = 1)
            WordButton("Later", Ink.accent, at < pages - 1) { page = at + 1 }
        }
    })) { c ->
        val row = (64 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp; val fit = JumboPlan.rowsIn(c.roomHigh.value - 12f, row.value)
        SideEffect { per = fit }
        Column(Modifier.padding(start = c.start, end = c.end, top = c.top + 6.dp).fillMaxWidth()) {
            for (s in slots.drop(at * fit).take(fit)) key(s.startNs) { SetTileRow(lib, s, s === now, Modifier.height(row), open) }
        }
    }
}

@Composable
private fun SetTileRow(lib: LibraryStore, s: Slot, on: Boolean, mod: Modifier, open: () -> Unit) {
    val i = s.item; val reg = lib.artistOf(i.id); val artist = i.artist.ifEmpty { reg?.first.orEmpty() }; val name = setName(i.title, artist); val state = have(lib, i); val from = reg?.second?.firstOrNull()
    Row(
        mod.fillMaxWidth().padding(vertical = 2.dp).then(if (on) Modifier.background(Ink.accent.copy(alpha = 0.12f), RoundedCornerShape(12.dp)) else Modifier).clickable(role = Role.Button, onClick = open).padding(horizontal = 8.dp)
            .clearAndSetSemantics {
                contentDescription = listOfNotNull(if (on) "On now" else "Plays ${hmOf(s.startNs)}", name, artist.ifEmpty { null }, from?.let { "from ${countryName(it)}" }, when (state) { Have.HERE -> "on this phone"; Have.ARRIVING -> "arriving, ${lib.partPct} percent"; Have.NOT_YET -> "not here yet" }).joinToString(", ")
                role = Role.Button; onClick("open the set list") { open(); true }
            },
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        BasicText(if (on) "NOW" else hmOf(s.startNs), Modifier.widthIn(min = 46.dp), figure(15f, if (on) Ink.accent else Ink.textSecondary), maxLines = 1, softWrap = false)
        org.beachsync.proto.ui.look.SetPhoto(lib, i, 44.dp, 10.dp, null)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            BasicText(name, style = Tokens.Text.bodyStrong.style(if (state == Have.HERE || on) Ink.text else Ink.textSecondary).copy(fontSize = 17.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                from?.let { FlagRect(it, 16.dp, 12.dp) }
                BasicText(if (on) listOf(artist, "until ${hmOf(s.startNs + i.seconds * 1_000_000_000L)}").filter { it.isNotEmpty() }.joinToString(", ") else artist, style = Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        StatusMark(state, lib.partPct, null)
    }
}
