package org.beachsync.proto.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.NameTag
import org.beachsync.proto.PearsEngine
import org.beachsync.proto.Talk
import org.beachsync.proto.TalkPlan
import org.beachsync.proto.chatLink

/*
 * Station chat in Keet (handoff-75 §2, design/screens/keet-chat.png). The playing station's signed catalog may carry `chat`, a
 * keet://chat/ invite (PearsEngine.chat, checked on both sides). Brocast runs no Keet code: Chat hands the link to the Keet app with
 * ACTION_VIEW + CATEGORY_BROWSABLE, on the UI thread only. When the station passes its room on (docs/keet-relay.md), the tap shows it here first. States: no link (nothing shown), Keet missing (Get Keet, keet.io in the
 * browser: no app store), Privacy mode (grey chip with an amber ▲, a warning before opening), normal. The explainer shows once.
 */

private const val KEET_SITE = "https://keet.io"
private const val PREF_EXPLAINED = "keetChatExplained"

/** Which sheet is up: the first-time explainer, Keet missing, the Privacy-mode warning, or the Settings explanation. */
internal enum class KeetSheet { EXPLAIN, MISSING, PRIVACY, ABOUT, NONE, ROOM }

internal class KeetChat {
    var sheet by mutableStateOf<KeetSheet?>(null)
    var installed by mutableStateOf(true)
    var privacy by mutableStateOf(false)
}

/** One for the whole app, so that the parakeet can stand in any tile and the sheet still opens at the root. */
internal object KeetNow { val chat = KeetChat() }

@Composable
internal fun rememberKeetChat(privacy: Boolean? = null): KeetChat {
    val k = KeetNow.chat; if (privacy != null) SideEffect { k.privacy = privacy }
    val ctx = LocalContext.current
    val link = PearsEngine.chat
    // Checked when the link arrives and each time the screen comes back (after installing Keet, say).
    LaunchedEffect(link) { if (link != null) k.installed = keetInstalled(ctx, link) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, link) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && link != null) k.installed = keetInstalled(ctx, link) }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return k
}

/** Whether anything handles the link; the manifest's <queries> makes Keet visible to this check. */
private fun keetInstalled(ctx: Context, link: String): Boolean =
    runCatching { ctx.packageManager.resolveActivity(viewIntent(link), 0) != null }.getOrDefault(false)

private fun viewIntent(link: String) = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE)

private fun explained(ctx: Context) = ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).getBoolean(PREF_EXPLAINED, false)

/** Whether the tap opens the conversation in Brocast itself: the station passes its room on (TalkPage.kt). That tells nobody anything, so Privacy mode is no reason to warn. */
internal val readable get() = TalkPlan.readable(PearsEngine.talk)

/** The tap: the conversation here, if the station passes it on; else Keet. */
internal fun openChat(ctx: Context, k: KeetChat, privacy: Boolean) {
    if (!readable) return joinChat(ctx, k, privacy)
    PearsEngine.chat?.let { k.installed = keetInstalled(ctx, it) }
    k.privacy = privacy; k.sheet = KeetSheet.ROOM
}

/** Into the room: Keet missing → Get Keet; Privacy mode → the warning; the first time → the explainer; else straight into Keet. */
private fun joinChat(ctx: Context, k: KeetChat, privacy: Boolean) {
    val link = PearsEngine.chat ?: run { k.sheet = KeetSheet.NONE; return }
    k.installed = keetInstalled(ctx, link)
    k.sheet = when {
        !k.installed -> KeetSheet.MISSING
        privacy -> KeetSheet.PRIVACY
        !explained(ctx) -> KeetSheet.EXPLAIN
        else -> { openKeet(ctx, k); null }
    }
}

/** Hands the room to Keet. The link is checked once more; a link that no longer resolves shows Get Keet. */
private fun openKeet(ctx: Context, k: KeetChat) {
    val link = chatLink(PearsEngine.chat) ?: return
    ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).edit().putBoolean(PREF_EXPLAINED, true).apply()
    try {
        val view = viewIntent(link)
        // BL-098: Keet app installed -> open it directly; else two handlers -> Android's chooser; else the plain link.
        val direct = runCatching { ctx.packageManager.queryIntentActivities(Intent(view).setPackage("io.keet.app"), 0).isNotEmpty() }.getOrDefault(false)
        val many = !direct && runCatching { ctx.packageManager.queryIntentActivities(view, 0).size > 1 }.getOrDefault(false)
        val go = if (direct) Intent(view).setPackage("io.keet.app") else if (many) Intent.createChooser(view, "Open chat with") else view
        ctx.startActivity(go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); k.sheet = null
    }
    catch (_: ActivityNotFoundException) { k.installed = false; k.sheet = KeetSheet.MISSING }
    catch (_: SecurityException) { k.installed = false; k.sheet = KeetSheet.MISSING }
}

private fun openSite(ctx: Context) {
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(KEET_SITE)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: ActivityNotFoundException) { android.widget.Toast.makeText(ctx, "No browser on this phone: keet.io", android.widget.Toast.LENGTH_LONG).show() }
}

/** The Chat chip in the React tile's header, right-aligned (hand-off 77): 32 dp high, a 44 dp touch target. */
@Composable
internal fun KeetChatChip(k: KeetChat, privacy: Boolean) {
    val ctx = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!k.installed && !readable) BasicText("Chat app missing", Modifier.widthIn(max = 120.dp), Tokens.Text.small.style(Ink.textSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Chip(if (k.installed || readable) "Chat" else "Get chat app", k.installed || readable, privacy && !readable) { openChat(ctx, k, privacy) }
    }
}

/** BL-097 follow-up: the real Keet parakeet with a speech bubble above it saying "chat", for the React card's gesture row. Same tap and accessibility as the Chat chip. */
@Composable
internal fun KeetChatSaysChat(k: KeetChat, privacy: Boolean) {
    val ctx = LocalContext.current
    val colour = if (privacy && k.installed && !readable) Ink.muted else Ink.text
    val station = PearsEngine.STATION_NAME
    Column(
        Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true).padding(horizontal = 2.dp).clickable(role = Role.Button) { openChat(ctx, k, privacy) }
            .semantics(mergeDescendants = true) { contentDescription = if (readable) "Chat. Shows what was said in $station's room" else if (k.installed) "Chat" + (if (privacy) ". Privacy mode is on" else "") + ". Opens $station's room in the Keet app" else "Chat. Get the chat app: chat runs in Keet, which isn't on this phone" },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        // The bubble sits above the parakeet; its tail points down at the beak (the bird faces right). the parakeet is a 48 dp ring like the other reactions (the bird fills ~60% of it = same weight as their 24 dp glyphs); the bubble and tail rise above the row into its top padding.
        Box(Modifier.background(colour, RoundedCornerShape(7.dp)).padding(horizontal = 7.dp, vertical = 1.dp)) {
            BasicText("chat", style = Tokens.Text.small.style(Ink.bg).copy(fontSize = 11.sp), maxLines = 1)
        }
        Canvas(Modifier.size(width = 10.dp, height = 4.dp).offset(x = 8.dp)) {   // the tail, pointing down
            val w = size.width; val h = size.height
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(w, 0f); lineTo(w * 0.5f, h); close() }, colour)
        }
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(org.beachsync.proto.R.drawable.keet_parakeet), null, Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).border(1.dp, Ink.border, androidx.compose.foundation.shape.CircleShape))
    }
}

/**
 * Keet's parakeet by itself, for every look of React (user, 31 Dec 2026: "I want Keet in all looks"). It's always there: with no room, the tap says so. A look of React without it, or with [KeetLine], fails testKeet in simtest.
 */
@Composable
internal fun KeetBird(size: androidx.compose.ui.unit.Dp) {
    val k = rememberKeetChat(); val ctx = LocalContext.current
    Box(Modifier.size(maxOf(size, 44.dp)).clickable(role = Role.Button) { openChat(ctx, k, k.privacy) }.semantics { contentDescription = keetSays(k) }, Alignment.Center) {
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(org.beachsync.proto.R.drawable.keet_parakeet), null, Modifier.size(size).clip(androidx.compose.foundation.shape.CircleShape).border(1.dp, Ink.border, androidx.compose.foundation.shape.CircleShape))
    }
}

/** The parakeet with its words beside it, where there's room for a line. */
@Composable
internal fun KeetLine() {
    val k = rememberKeetChat(); val ctx = LocalContext.current
    Row(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { openChat(ctx, k, k.privacy) }.semantics(mergeDescendants = true) { contentDescription = keetSays(k) }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(org.beachsync.proto.R.drawable.keet_parakeet), null, Modifier.size(38.dp).clip(androidx.compose.foundation.shape.CircleShape).border(1.dp, Ink.border, androidx.compose.foundation.shape.CircleShape))
        BasicText("Chat in Keet", style = Tokens.Text.bodyStrong.style())
    }
}
private fun keetSays(k: KeetChat) = if (readable) "Chat. Shows what was said in ${PearsEngine.STATION_NAME}'s room" else if (PearsEngine.chat == null) "Chat in Keet. This station has no room yet" else if (!k.installed) "Chat. Get the chat app: chat runs in Keet, which isn't on this phone" else "Chat" + (if (k.privacy) ". Privacy mode is on" else "") + ". Opens ${PearsEngine.STATION_NAME}'s room in the Keet app"

/** The station page's Chat row with an Open in Keet chip. */
@Composable
internal fun KeetStationRow(k: KeetChat, privacy: Boolean) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        BasicText("Chat", Modifier.width(96.dp).padding(top = 12.dp), Tokens.Text.body.style(Ink.textSecondary))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Chip(if (readable) "Read" else if (k.installed) "Open in Keet" else "Get chat app", k.installed || readable, privacy && !readable) { openChat(ctx, k, privacy) }
            BasicText(if (PearsEngine.chat == null) "No chat room yet" else "${PearsEngine.STATION_NAME}'s room · keet:// link signed with the station's catalog", style = Tokens.Text.small.style(Ink.textSecondary))
        }
    }
}

@Composable
private fun Chip(label: String, installed: Boolean, privacy: Boolean, onClick: () -> Unit) {
    val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
    val grey = privacy && installed
    val colour = when { !installed -> Ink.accent; grey -> Ink.muted; else -> Ink.text }
    val station = PearsEngine.STATION_NAME
    Box(
        Modifier.heightIn(min = Tokens.Space.touchTarget.dp).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (installed) "Chat, opens $station's room in the Keet app" + (if (privacy) ". Privacy mode is on" else "") else "Get the chat app. Chat runs in Keet, which isn't on this phone" },
        Alignment.Center,
    ) {
        Row(
            Modifier.height(32.dp).border(Tokens.Stroke.control.dp, if (!installed) Ink.accent else Ink.border, pill).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Bubble(colour)
            BasicText(label, style = Tokens.Text.body.style(colour).copy(fontSize = 14.sp), maxLines = 1)
            if (grey) BasicText("▲", style = Tokens.Text.small.style(Ink.warn).copy(fontSize = 11.sp))
        }
    }
}

/** A speech bubble: a rounded square with a tail at the bottom left. */
@Composable
private fun Bubble(colour: Color) {
    Canvas(Modifier.size(14.dp)) {
        val w = size.width; val h = size.height; val s = 1.4.dp.toPx()
        drawRoundRect(colour, Offset(s / 2, s / 2), androidx.compose.ui.geometry.Size(w - s, h * 0.74f), CornerRadius(2.dp.toPx()), style = Stroke(s))
        drawPath(Path().apply { moveTo(w * 0.22f, h * 0.74f); lineTo(w * 0.22f, h); lineTo(w * 0.5f, h * 0.74f) }, colour, style = Stroke(s))
    }
}

/** The sheets, drawn over the whole screen: place once at the root Box of a screen that shows the chip or the station row. */
@Composable
internal fun KeetChatSheets(k: KeetChat) {
    val which = k.sheet ?: return
    Named(when (which) { KeetSheet.PRIVACY -> NameTag.SHEET_CHAT_PRIVACY; KeetSheet.ROOM -> NameTag.PAGE_CHAT; else -> NameTag.SHEET_CHAT })
    val ctx = LocalContext.current
    val close = { k.sheet = null }
    when (which) {
        KeetSheet.EXPLAIN, KeetSheet.ABOUT -> Sheet(close) {
            BasicText("Chat opens in Keet", style = Tokens.Text.screenTitle.style().copy(fontSize = 20.sp))
            Explanation()
            if (which == KeetSheet.EXPLAIN) Buttons("Not now", close, "Open Keet") { openKeet(ctx, k) }
            else Buttons(null, close, "Done", close)
        }
        KeetSheet.ROOM -> TalkPage(PearsEngine.talk ?: Talk(0, emptyList()), PearsEngine.STATION_NAME, k.installed, close, if (PearsEngine.chat == null) null else ({ joinChat(ctx, k, k.privacy) }))
        KeetSheet.NONE -> Sheet(close) {
            BasicText("No chat room yet", style = Tokens.Text.screenTitle.style().copy(fontSize = 20.sp))
            BasicText("A station's chat is a room in Keet. This station hasn't given one, or this phone hasn't heard from it yet. As soon as it does, this button opens it.", style = Tokens.Text.body.style(Ink.textSecondary))
            Buttons(null, close, "OK", close)
        }
        KeetSheet.MISSING -> Sheet(close) {
            BasicText("Chat opens in Keet", style = Tokens.Text.screenTitle.style().copy(fontSize = 20.sp))
            BasicText("Chat runs in Keet, a free peer-to-peer chat app, and it isn't installed on this phone. Get it from keet.io, then come back and tap Chat.", style = Tokens.Text.body.style(Ink.textSecondary))
            Explanation()
            Buttons("Not now", close, "Get chat app") { openSite(ctx); k.sheet = null }
        }
        KeetSheet.PRIVACY -> Sheet(close) {
            val shape = RoundedCornerShape(Tokens.Radius.card.dp)
            Column(
                Modifier.fillMaxWidth().background(Ink.warn.copy(alpha = 0.08f), shape).border(Tokens.Stroke.card.dp, Ink.warn.copy(alpha = 0.6f), shape).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BasicText("Privacy mode is on", style = Tokens.Text.bodyStrong.style(Ink.warn))
                BasicText("Keet is peer-to-peer: people in the room would see this phone's network address, which Privacy mode otherwise keeps hidden. Open anyway?", style = Tokens.Text.body.style(Ink.text))
            }
            Buttons("Cancel", close, "Open anyway") { if (explained(ctx)) openKeet(ctx, k) else k.sheet = KeetSheet.EXPLAIN }
        }
    }
}

/** Settings › Data and sharing › Chat: the same explanation, with no link needed. */
@Composable
internal fun KeetAboutSheet(close: () -> Unit) {
    val k = remember { KeetChat().apply { sheet = KeetSheet.ABOUT } }
    LaunchedEffect(k.sheet) { if (k.sheet == null) close() }
    KeetChatSheets(k)
}

@Composable
private fun Explanation() {
    val station = PearsEngine.STATION_NAME
    val nym = PearsEngine.view?.nym?.ifEmpty { null }?.lowercase()
    val lines = listOf(
        "Keet is a separate peer-to-peer chat app. It opens and offers to join $station's room. A station can pass its room on: then you read it in Brocast, without Keet, and so does everyone listening.",
        "People in the room can see your network address, as with any peer-to-peer app.",
        "Your Keet name is separate from your Brocast name" + (nym?.let { " ($it)" } ?: "") + ". Pick what you like there.",
    )
    for ((i, l) in lines.withIndex()) Row(Modifier.padding(vertical = 4.dp)) {
        BasicText("${i + 1}", Modifier.width(28.dp), Tokens.Text.bodyStrong.style(Ink.accent))
        BasicText(l, Modifier.weight(1f), Tokens.Text.body.style(Ink.text))
    }
}

@Composable
private fun Buttons(left: String?, onLeft: () -> Unit, right: String, onRight: () -> Unit) {
    val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (left != null) Box(Modifier.weight(1f).heightIn(min = 52.dp).border(Tokens.Stroke.control.dp, Ink.border, pill).clickable(role = Role.Button, onClick = onLeft), Alignment.Center) {
            BasicText(left, style = Tokens.Text.bodyStrong.style(Ink.text))
        }
        Box(Modifier.weight(1f).heightIn(min = 52.dp).background(Ink.accent, pill).clickable(role = Role.Button, onClick = onRight), Alignment.Center) {
            BasicText(right, style = Tokens.Text.bodyStrong.style(Ink.onAccent))
        }
    }
}
