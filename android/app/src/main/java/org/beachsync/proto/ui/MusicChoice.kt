package org.beachsync.proto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.NameTag
import org.beachsync.proto.SharedLibrary

/** Settings › Music folder (hand-off 69): the path and size, then three radios: a folder you choose (default), All files access, This app only. */
@Composable
internal fun MusicChoiceScreen(current: String, error: String, folderText: String, choose: (String) -> Unit, back: () -> Unit) {
    Named(NameTag.MUSIC_PLACE)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val group = { c: String -> if (c == SharedLibrary.DOCS || c == SharedLibrary.FOLDER || c.isEmpty()) SharedLibrary.DOCS else c }
    var picked by remember { mutableStateOf(group(current)) }
    val size by androidx.compose.runtime.produceState("", current) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val files = SharedLibrary.dir(ctx).listFiles().orEmpty()
            val sets = files.map { it.name.substringBefore('.') }.filter { it.length == 32 }.distinct().size
            " · $sets sets · ${fmtBytes(files.sumOf { it.length() })}"
        }
    }
    val following = SharedLibrary.following(ctx)
    Screen {
        ScreenHeader("Music folder", back)
        if (error.isNotEmpty()) NoticeCard(true, "That folder can't be used", error)
        else if (!following && SharedLibrary.chosen(ctx)) NoticeCard(false, "Music folder not found",
            "Documents/Brocast was moved or deleted. Pick it again, or keep going and the app fetches sets as they're needed.")
        Card(NameTag.IN_MUSIC_FOLDER_CHOOSE) {
            BasicText("Music folder", style = Tokens.Text.screenTitle.style())
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(folderText.removePrefix("Music folder: ").substringBefore(" ("), Modifier.weight(1f), Tokens.Text.value.style())
                BasicText(size.removePrefix(" · "), style = Tokens.Text.valueSmall.style(Ink.muted))
            }
            MusicOption(picked == SharedLibrary.DOCS, "A folder you choose (default)",
                "Stays when the app is removed; after a reinstall, pick it once and the music comes back. Brocast sees only this folder.") { picked = SharedLibrary.DOCS }
            if (picked == SharedLibrary.DOCS) {
                Box(Modifier.width(160.dp)) { PillButton("Change folder", false) { choose(SharedLibrary.FOLDER) } }
                BasicText("Whatever you pick, the music goes in a Brocast folder inside it (Documents → Documents/Brocast).", style = Tokens.Text.small.style(Ink.muted))
            }
            if (!org.beachsync.proto.BuildConfig.PLAY) MusicOption(picked == SharedLibrary.ALL, "All files access",
                "Stays when the app is removed and nothing to pick after a reinstall, but Brocast can see all your shared files.") { picked = SharedLibrary.ALL }
            MusicOption(picked == SharedLibrary.APP, "This app only",
                "No permission needed. Removed with the app; a reinstall downloads everything again.") { picked = SharedLibrary.APP }
            if (picked != group(current)) PillButton(if (picked == SharedLibrary.ALL) "Open Android settings" else "Use this", true) { choose(picked) }
            BasicText("Changes apply after a restart. Music already here is moved, not downloaded again.", style = Tokens.Text.small.style(Ink.muted))
        }
    }
}

/** A red (error) or amber (notice) card: a bold title and one plain sentence. */
@Composable
internal fun NoticeCard(error: Boolean, title: String, body: String) {
    val c = if (error) Ink.danger else Ink.warn
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    Column(Modifier.fillMaxWidth().background(c.copy(alpha = 0.08f), shape).border(Tokens.Stroke.card.dp, c.copy(alpha = 0.5f), shape).padding(vertical = 10.dp, horizontal = Tokens.Space.cardPaddingHorizontal.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(title, style = Tokens.Text.bodyStrong.style(c))
        BasicText(body, style = Tokens.Text.body.style())
    }
}

/** Two buttons side by side: a ghost one and a primary one that is a little wider. */
@Composable
internal fun ButtonPair(ghost: String, primary: String, onGhost: () -> Unit, onPrimary: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { PillButton(ghost, false, onGhost) }
        Box(Modifier.weight(1.4f)) { PillButton(primary, true, onPrimary) }
    }
}

/** A fresh install that finds Documents/Brocast from an earlier one: the library waits for the answer. */
@Composable
internal fun FoundMusicScreen(error: String, answer: (Boolean) -> Unit) {
    Named(NameTag.FOUND_MUSIC)
    val summary by androidx.compose.runtime.produceState<Triple<Int, Long, Long>?>(null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SharedLibrary.earlierInstallSummary() }
    }
    Screen {
        Card(NameTag.IN_MUSIC_FOUND_WHAT_WAS_FOUND) {
            BasicText("Found music from an earlier install", style = Tokens.Text.screenTitle.style())
            // The sets, size and date only show when Android lets this install see the files (it often hides an earlier install's).
            val line = summary?.let { (n, b, t) -> "Documents/Brocast · $n sets · ${fmtBytes(b)} · last used " + java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(t)) } ?: "Documents/Brocast"
            BasicText(line, style = Tokens.Text.valueSmall.style(Ink.textSecondary))
            BasicText("Use it and the app checks every file against the station's signed list; anything that doesn't match is fetched again.", style = Tokens.Text.body.style())
            if (error.isNotEmpty()) NoticeCard(true, "That folder can't be used", error)
            ButtonPair("Start fresh", "Use it", { answer(false) }, { answer(true) })
            BasicText("Start fresh leaves those files where they are; nothing is deleted.", style = Tokens.Text.small.style(Ink.muted))
        }
    }
}

/** Progress while the earlier install's files are copied back in. Counts are files, the only figures the take-back reports. */
@Composable
internal fun TakingBackCard(done: Int, all: Int) {
    Card(NameTag.IN_MUSIC_FOUND_TAKING_IT_BACK) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText("Taking back your music", Modifier.weight(1f), Tokens.Text.screenTitle.style())
            BasicText("$done of $all files", style = Tokens.Text.valueSmall.style(Ink.textSecondary))
        }
        Box(Modifier.fillMaxWidth().height(6.dp).background(Ink.track, CircleShape)) {
            Box(Modifier.fillMaxWidth(if (all > 0) (done.toFloat() / all).coerceIn(0f, 1f) else 0f).height(6.dp).background(Ink.accent, CircleShape))
        }
        BasicText("Playing doesn't wait: sets already matched can play now, and are offered to other listeners again.", style = Tokens.Text.small.style(Ink.muted))
    }
}

private fun fmtBytes(b: Long) = if (b >= 1_000_000_000L) "%.1f GB".format(b / 1e9) else "${b / 1_000_000L} MB"

@Composable
private fun MusicOption(on: Boolean, title: String, detail: String, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = select).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.padding(top = 2.dp).size(20.dp).border(Tokens.Stroke.emphasis.dp, if (on) Ink.accent else Ink.faint, CircleShape).padding(4.dp).then(if (on) Modifier.background(Ink.accent, CircleShape) else Modifier))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(title, style = Tokens.Text.bodyStrong.style().copy(fontSize = 17.sp))
            BasicText(detail, style = Tokens.Text.body.style(Ink.textSecondary))
        }
    }
}
