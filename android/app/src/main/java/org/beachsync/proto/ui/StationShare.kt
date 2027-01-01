package org.beachsync.proto.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.NameTag
import org.beachsync.proto.BuildConfig
import org.beachsync.proto.EventPlan
import org.beachsync.proto.EventStore
import org.beachsync.proto.FlowTime
import org.beachsync.proto.LibraryItem
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.PearsEngine
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter

/*
 * Hand-off 74 §5: Share the station as a web link. A Share button right of Archive opens one sheet: the preview a chat will show, the link
 * with Copy, a note, then Share… (Android's sheet) and QR code (the h69 white sheet, carrying the web link). The link is the web session's
 * `https://<host>/#s=<station>&c=<catalog>`: the keys sit after the # so they never reach a server log. The host comes from
 * local.properties (`web.player.url`), never git; the catalog key from the engine's cached, station-signed record.
 */

/** The web player link for [stationKey], or null when the build has no web address, the key isn't one, or the catalog isn't known yet. */
internal fun webPlayerLink(ctx: Context, stationKey: String): String? {
    val base = BuildConfig.WEB_PLAYER_URL.trim()
    val s = stationKey.trim().lowercase()
    if (base.isEmpty() || !Regex("^[0-9a-f]{64}$").matches(s)) return null
    val c = catalogKey(ctx, s) ?: return null
    return base.substringBefore('#').substringBefore('?').let { if (it.endsWith("/")) it else "$it/" } + "#s=$s&c=$c"
}

/**
 * The catalog key the station's record names, from the engine's cache (`mesh-store.station.json`: {key, seq, value: hex of the
 * record's JSON, sig}). The engine checked the signature when it saved it; the web player checks the catalog again itself.
 */
private fun catalogKey(ctx: Context, stationKey: String): String? = runCatching {
    val p = JSONObject(File(ctx.filesDir, "mesh-store.station.json").readText())
    if (p.optString("key").lowercase() != stationKey) return null
    val hex = p.getString("value")
    val bytes = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    JSONObject(String(bytes, Charsets.UTF_8)).optString("catalog").lowercase().takeIf { Regex("^[0-9a-f]{64}$").matches(it) }
}.getOrNull()

/** Shown in the field: host and keys cut to four and three characters (`host/#s=a71c…&c=e14`), as the web shows it. */
internal fun shortWebLink(link: String): String {
    val head = link.substringBefore('#').removePrefix("https://").removePrefix("http://").trimEnd('/')
    val q = link.substringAfter('#', "").split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
    return "$head/#s=${q["s"].orEmpty().take(4)}…&c=${q["c"].orEmpty().take(3)}"
}

/** One line, the link last so a chat builds its preview from it. */
internal fun shareText(station: String, link: String) = "Listening to $station, in sync: $link"

/** The Share button: the same icon button as its neighbours, a share-up arrow in the accent and an outline at 55 % accent. */
@Composable
internal fun ShareIconButton(onClick: () -> Unit) {
    Canvas(
        Modifier.size(Tokens.Space.touchTarget.dp).border(Tokens.Stroke.card.dp, Ink.accent.copy(alpha = 0.55f), RoundedCornerShape(Tokens.Radius.control.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(12.dp).semantics { contentDescription = "Share this station" },
    ) {
        val w = size.width
        val line = 1.6.dp.toPx()
        // The tray, open at the top, then the arrow up out of it.
        drawLine(Ink.accent, Offset(w * 0.1f, w * 0.55f), Offset(w * 0.1f, w * 0.92f), line, StrokeCap.Round)
        drawLine(Ink.accent, Offset(w * 0.1f, w * 0.92f), Offset(w * 0.9f, w * 0.92f), line, StrokeCap.Round)
        drawLine(Ink.accent, Offset(w * 0.9f, w * 0.92f), Offset(w * 0.9f, w * 0.55f), line, StrokeCap.Round)
        drawLine(Ink.accent, Offset(w * 0.5f, w * 0.68f), Offset(w * 0.5f, w * 0.06f), line, StrokeCap.Round)
        drawLine(Ink.accent, Offset(w * 0.5f, w * 0.06f), Offset(w * 0.28f, w * 0.28f), line, StrokeCap.Round)
        drawLine(Ink.accent, Offset(w * 0.5f, w * 0.06f), Offset(w * 0.72f, w * 0.28f), line, StrokeCap.Round)
    }
}

private val STATION_HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(UK)

/**
 * The Share sheet. [playing] is what's on air at the ear (null off air); [nextAt] the next set's start when nothing is on air yet.
 * The QR button hands the link to [openQr], which shows the h69 white sheet with it.
 */
@Composable
internal fun StationShareSheet(stationKey: String, lib: LibraryStore?, playing: LibraryItem?, startsInS: Long, close: () -> Unit, openQr: (String) -> Unit) {
    Named(NameTag.SHEET_SHARE)
    val ctx = LocalContext.current
    val joined = Regex("^[0-9a-fA-F]{64}$").matches(stationKey.trim())
    LaunchedEffect(Unit) { EventStore.load(ctx) }
    var events by remember { mutableStateOf(false) }; if (events) { EventPages(stationKey, lib?.colour?.hex) { events = false }; return }
    val station = PearsEngine.STATION_NAME
    val link = remember(stationKey, PearsEngine.view != null) { webPlayerLink(ctx, stationKey) }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    rememberTick(1000L).value
    val boot = android.os.SystemClock.elapsedRealtimeNanos()
    Sheet(close) {
        BasicText("Share $station", style = Tokens.Text.screenTitle.style().copy(fontSize = 20.sp))
        PreviewCard(station, lib, playing, startsInS, FlowTime.fit()?.utcAt(boot) ?: (System.currentTimeMillis() * 1_000_000L))
        val shape = RoundedCornerShape(Tokens.Radius.control.dp)
        Row(Modifier.fillMaxWidth().border(Tokens.Stroke.card.dp, Ink.border, shape).background(Ink.bg, shape).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(link?.let { shortWebLink(it) } ?: whyNoLink(stationKey), Modifier.weight(1f), Tokens.Text.valueSmall.style(if (link != null) Ink.text else Ink.textSecondary).copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (link != null) BasicText("Copy", Modifier.padding(start = 10.dp).clickable(role = Role.Button) {
                clip.setText(androidx.compose.ui.text.AnnotatedString(link)); android.widget.Toast.makeText(ctx, "Link copied", android.widget.Toast.LENGTH_SHORT).show()
            }.semantics { contentDescription = "Copy link" }, style = Tokens.Text.bodyStrong.style(Ink.accent))
        }
        BasicText("Opens the web player on this station, in sync, in any browser. People with the app are offered to open it there.", style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 12.5.sp))
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
            val on = link != null
            Box(Modifier.weight(1f).heightIn(min = 52.dp).background(if (on) Ink.accent else Ink.track, pill).then(if (on) Modifier.clickable(role = Role.Button) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText(station, link!!))
                ctx.startActivity(Intent.createChooser(send, "Share $station").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else Modifier), Alignment.Center) { BasicText("Share…", style = Tokens.Text.bodyStrong.style(if (on) Ink.onAccent else Ink.muted)) }
            Box(Modifier.weight(1f).heightIn(min = 52.dp).border(Tokens.Stroke.control.dp, if (on) Ink.border else Ink.track, pill).then(if (on) Modifier.clickable(role = Role.Button) { openQr(link!!) } else Modifier), Alignment.Center) {
                BasicText("QR code", style = Tokens.Text.bodyStrong.style(if (on) Ink.text else Ink.muted))
            }
        }
        if (joined) EventLine(EventPlan.entry(EventStore.all.isNotEmpty(), false), EventPlan.WHAT) { events = true }
    }
}

private fun whyNoLink(stationKey: String) = when {
    BuildConfig.WEB_PLAYER_URL.isBlank() -> "No web player address in this build"
    !Regex("^[0-9a-fA-F]{64}$").matches(stationKey.trim()) -> "Join a station first"
    else -> "Waiting for the station's catalog…"
}

/** What WhatsApp or email will show: BROCAST and the station chip, ON AIR NOW, the set, the artist with a 4:3 flag, the station time. */
@Composable
private fun PreviewCard(station: String, lib: LibraryStore?, playing: LibraryItem?, startsInS: Long, utc: Long) {
    val shape = RoundedCornerShape(14.dp)
    val reg = playing?.let { lib?.artistOf(it.id) }
    val artist = playing?.artist?.ifEmpty { null } ?: reg?.first.orEmpty()
    val flag = reg?.second?.firstOrNull()
    val onAir = playing != null && startsInS <= 0
    Column(
        Modifier.fillMaxWidth().height(200.dp).background(Brush.linearGradient(listOf(Ink.accent.copy(alpha = 0.22f), Ink.surface, Ink.bg)), shape).border(Tokens.Stroke.card.dp, Ink.border, shape).padding(18.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Link preview: ${if (onAir) "on air now, ${playing!!.title}" else "off air"}${if (artist.isNotEmpty()) " by $artist" else ""} on $station" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp).border(1.6.dp, Ink.accent, CircleShape), Alignment.Center) { Box(Modifier.size(6.dp).background(Ink.accent, CircleShape)) }
            BasicText("BROCAST", Modifier.padding(start = 10.dp), Tokens.Text.badge.style().copy(fontSize = 12.sp, letterSpacing = 3.sp))
            Row(Modifier.padding(start = 12.dp).background(Ink.bg.copy(alpha = 0.6f), RoundedCornerShape(Tokens.Radius.pill.dp)).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.background(Ink.accent, RoundedCornerShape(3.dp)).padding(horizontal = 3.dp, vertical = 1.dp)) { BasicText("BR", style = Tokens.Text.badge.style(Ink.onAccent).copy(fontSize = 7.sp)) }
                BasicText(station, Modifier.padding(start = 6.dp), Tokens.Text.small.style(Ink.textSecondary), maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        BasicText(if (onAir) "● ON AIR NOW" else "○ OFF AIR", style = Tokens.Text.cardLabel.style(if (onAir) Ink.accent else Ink.textSecondary).copy(fontWeight = FontWeight.SemiBold))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                val title = when {
                    onAir -> playing!!.title.ifEmpty { station }
                    playing != null -> "Next: ${playing.title.ifEmpty { "the first set" }} at " + STATION_HM.format(Instant.ofEpochSecond(0, utc).plusSeconds(startsInS))
                    else -> station
                }
                BasicText(title, style = Tokens.Text.screenTitle.style().copy(fontSize = if (onAir) 28.sp else 18.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (flag != null) { FlagRect(flag, 16.dp, 12.dp); Spacer(Modifier.width(6.dp)) }
                    BasicText((if (artist.isNotEmpty()) "$artist · " else "") + "listen in sync", style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            BasicText(STATION_HM.format(Instant.ofEpochSecond(0, utc)), Modifier.padding(start = 10.dp), Tokens.Text.clock.style())
        }
    }
}

/** The h69 white QR sheet, carrying the web link when opened from Share, so any phone camera opens it. Brightness goes to full while open. */
@Composable
internal fun WebQrSheet(link: String, close: () -> Unit) {
    Named(NameTag.SHEET_WEB_CODE)
    val ctx = LocalContext.current
    val ink = Color.Black
    val dim = ink.copy(alpha = 0.6f)
    DisposableEffect(Unit) {
        val w = (ctx as? android.app.Activity)?.window
        val before = w?.attributes?.screenBrightness ?: -1f
        w?.attributes = w?.attributes?.also { it.screenBrightness = 1f }
        onDispose { w?.attributes = w?.attributes?.also { it.screenBrightness = before } }
    }
    Sheet(close, container = Color.White) {
        BasicText("Share ${PearsEngine.STATION_NAME}", style = Tokens.Text.screenTitle.style(ink))
        val qr = remember(link) { qrBitmap(link) }
        if (qr != null) Box(Modifier.fillMaxWidth(), Alignment.Center) { androidx.compose.foundation.Image(qr.asImageBitmap(), "QR code for the web player link", Modifier.size(250.dp), filterQuality = androidx.compose.ui.graphics.FilterQuality.None) }
        BasicText(shortWebLink(link), Modifier.fillMaxWidth(), Tokens.Text.valueSmall.style(dim).copy(textAlign = TextAlign.Center))
        BasicText("Opens the web player in any phone camera or browser", Modifier.fillMaxWidth(), Tokens.Text.body.style(dim).copy(textAlign = TextAlign.Center))
        BasicText("Screen brightness goes to full while this is open", Modifier.fillMaxWidth(), Tokens.Text.small.style(dim).copy(textAlign = TextAlign.Center))
    }
}
