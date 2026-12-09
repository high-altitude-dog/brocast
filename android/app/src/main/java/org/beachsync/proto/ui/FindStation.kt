package org.beachsync.proto.ui

import android.content.Context
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.asImageBitmap
import org.beachsync.proto.StationEntry
import org.beachsync.proto.StationHistory
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.sp

/**
 * Features under test (user, 17 Nov): one switch on the Test bench, off by default, remembered. Release builds too (19 Nov).
 * New work shows only while it's on.
 */
object TestFeatures {
    var on by mutableStateOf(false)
        private set
    fun load(ctx: Context) { on = ctx.getSharedPreferences("test_features", 0).getBoolean("on", false) }
    fun set(ctx: Context, v: Boolean) { on = v; org.beachsync.proto.NtpSettings.verbose = v; ctx.getSharedPreferences("test_features", 0).edit().putBoolean("on", v).apply() }
}

/** A station code: `brocast://station/<64 hex key>`, optionally `?relay=<64 hex key>` (the station's blind relay; critical path gap 5). */
internal fun parseStationCode(raw: String?): String? =
    Regex("^brocast://station/([0-9a-fA-F]{64})/?(\\?relay=[0-9a-fA-F]{64})?$").find(raw?.trim() ?: "")?.groupValues?.get(1)?.lowercase()

/** The relay key a station code carries, or null. */
internal fun parseStationRelay(raw: String?): String? =
    Regex("^brocast://station/[0-9a-fA-F]{64}/?\\?relay=([0-9a-fA-F]{64})$").find(raw?.trim() ?: "")?.groupValues?.get(1)?.lowercase()

/** Until the mesh directory gives stations their four key words, a key is shown as its first 16 hex digits in fours. */
internal fun keyShort(key: String) = key.take(16).chunked(4).joinToString(" ")

private fun findSeen(ctx: Context) = ctx.getSharedPreferences("test_features", 0).getBoolean("find_seen", false)
internal fun markFindSeen(ctx: Context) = ctx.getSharedPreferences("test_features", 0).edit().putBoolean("find_seen", true).apply()

private fun reducedMotion(ctx: Context) =
    android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Hand-off 62: the Find button, top right of the home header. On first start it's filled, pulses and shows a tip until first used. */
@Composable
internal fun FindButton(open: () -> Unit) {
    val ctx = LocalContext.current
    var first by remember { mutableStateOf(!findSeen(ctx)) }
    val still = remember { reducedMotion(ctx) }
    val tap = { if (first) { markFindSeen(ctx); first = false }; open() }
    Column(horizontalAlignment = Alignment.End) {
        Box(contentAlignment = Alignment.Center) {
            if (first && !still) {
                val t = rememberInfiniteTransition(label = "find")
                for (k in 0..1) {
                    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), initialStartOffset = StartOffset(k * 800)), label = "ring$k")
                    Box(Modifier.matchParentSize().scale(1f + 0.45f * p, 1f + 0.9f * p)
                        .border(1.5.dp, Ink.accent.copy(alpha = (1f - p) * 0.8f), RoundedCornerShape(Tokens.Radius.control.dp)))
                }
            }
            Row(
                Modifier.heightIn(min = Tokens.Space.touchTarget.dp)
                    .background(if (first) Ink.accent else Ink.accent.copy(alpha = 0.08f), RoundedCornerShape(Tokens.Radius.control.dp))
                    .border(1.5.dp, Ink.accent, RoundedCornerShape(Tokens.Radius.control.dp))
                    .clickable(role = Role.Button, onClick = tap).padding(horizontal = 12.dp)
                    .semantics { contentDescription = "Find a station" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadarIcon(if (first) Ink.bg else Ink.accent, sweep = first && !still)
                Spacer(Modifier.width(8.dp))
                BasicText("Find", style = Tokens.Text.bodyStrong.style(if (first) Ink.bg else Ink.accent))
            }
        }
        if (first) BasicText("New: find more stations, or scan one from a friend's phone", Modifier.padding(top = 8.dp).widthIn(max = 200.dp), Tokens.Text.small.style(Ink.text))
    }
}

@Composable
private fun RadarIcon(color: androidx.compose.ui.graphics.Color, sweep: Boolean) {
    val a = if (sweep) rememberInfiniteTransition(label = "sweep").animateFloat(0f, 360f, infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "a").value else -1f
    Canvas(Modifier.size(18.dp)) {
        val w = size.width; val s = Stroke(1.5.dp.toPx())
        drawCircle(color, w * 0.48f, style = s)
        drawCircle(color, w * 0.26f, style = s)
        drawCircle(color, w * 0.08f)
        if (a >= 0f) drawArc(color.copy(alpha = 0.4f), a - 60f, 60f, true, Offset(w * 0.02f, w * 0.02f), androidx.compose.ui.geometry.Size(w * 0.96f, w * 0.96f))
    }
}

/**
 * Hand-off 62: Find a station. The mesh directory (signed listings) isn't built in the engine yet, so On the mesh shows the
 * searching state, then nothing found, with the station you're on under NOW. Scan a code works now: a station code switches
 * station through the existing flow (the current one keeps playing until the new one is ready); a set code goes to Pass it on.
 * The scanner is the in-app camera (QrScan.kt), plain without the designed brackets.
 */
@Composable
fun FindStationScreen(state: BenchState, currentKey: String, join: (String) -> Unit, openPass: (PassLink) -> Unit, back: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { markFindSeen(ctx) }
    var tab by remember { mutableIntStateOf(0) }
    var looking by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(12_000); looking = false }
    var found by remember { mutableStateOf<String?>(null) }
    var setCode by remember { mutableStateOf<PassLink?>(null) }
    var bad by remember { mutableStateOf(false) }
    // Stations listened to before (stations.txt in the music folder). Read in the background; read again once a switch has been written.
    var history by remember { mutableStateOf<List<StationEntry>>(emptyList()) }
    var sharing by remember { mutableStateOf<StationEntry?>(null) }
    val keet = rememberKeetChat()   // the station's Keet room (handoff-75 §2)
    LaunchedEffect(currentKey) {
        delay(400)
        history = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { StationHistory.load(ctx) }
    }
    fun scan() = QrScan.start { raw ->
        if (raw != null) {
            val key = parseStationCode(raw)
            when {
                key != null -> {
                    // The code's relay key goes to the engine's setting, so a fresh GitHub install can reach peers behind client isolation.
                    parseStationRelay(raw)?.let { ctx.getSharedPreferences("proto", android.content.Context.MODE_PRIVATE).edit().putString("relay", it).apply() }
                    found = key
                }
                PassLink.parse(raw) != null -> setCode = PassLink.parse(raw)
                else -> bad = true
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Ink.bg)) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(start = Tokens.Space.screenPaddingSide.dp, end = Tokens.Space.screenPaddingSide.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText("‹ Find a station", Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = back).padding(vertical = 10.dp), Tokens.Text.screenTitle.style())
            Choice(listOf("On the mesh", "Scan a code"), tab, { tab = it; if (it == 1) scan() })
            if (tab == 0) {
                Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Radar(Modifier.size(84.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (looking) {
                                BasicText("Looking on the mesh…", style = Tokens.Text.bodyStrong.style())
                                BasicText("Stations you follow show at once", style = Tokens.Text.small.style(Ink.textSecondary))
                            } else {
                                BasicText("No stations found yet", style = Tokens.Text.bodyStrong.style())
                                BasicText("It can take a minute on a new network. Or scan a station code from a friend's phone.", style = Tokens.Text.small.style(Ink.textSecondary))
                            }
                        }
                    }
                }
                BasicText("NOW", style = Tokens.Text.eyebrow.style())
                Row(
                    Modifier.fillMaxWidth().border(1.5.dp, Ink.accent, RoundedCornerShape(Tokens.Radius.card.dp)).background(Ink.accent.copy(alpha = 0.07f), RoundedCornerShape(Tokens.Radius.card.dp)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        BasicText("Brocast Radio", style = Tokens.Text.bodyStrong.style())
                        // The station's nym once its hello has checked out (user, 25 Nov: every device shows it).
                        val stationNym = org.beachsync.proto.PearsEngine.view?.stations?.firstOrNull { it.key.equals(currentKey, true) }?.nym
                        BasicText(if (currentKey.isEmpty()) "From the server" else (stationNym?.let { "${nymCase(it)} · " } ?: "") + "Station code ${keyShort(currentKey)}", style = Tokens.Text.small.style(Ink.textSecondary))
                    }
                    BasicText("ON NOW", style = Tokens.Text.small.style(Ink.accent))
                }
                KeetStationRow(keet, privacy = !state.counted)
                if (history.isNotEmpty()) {
                    // Newest first; the current station shows as "now" (hand-off 69). Listening time isn't recorded, so rows show the date only.
                    BasicText("LISTENED BEFORE · ${history.size}", style = Tokens.Text.eyebrow.style())
                    for (e in history) key(e.key) {
                        val here = e.key == currentKey
                        HistoryRow(e, here, openStation = {
                            if (!here) {
                                // Its relay (if its link had one) goes back to the engine's setting, as a scan would do.
                                ctx.getSharedPreferences("proto", android.content.Context.MODE_PRIVATE).edit().putString("relay", e.relay ?: "").apply()
                                join(e.key)
                            }
                        }, share = { sharing = e }, remove = {
                            history = history.filter { it.key != e.key }
                            Thread { StationHistory.remove(ctx, e.key) }.start()
                        })
                    }
                }
                BasicText("Every listing is signed by its station's key. Anyone can list a station; stations with the same name show different key words.", style = Tokens.Text.small.style(Ink.muted))
                BasicText("Test feature: the list of stations on the mesh needs the station directory, which isn't built yet.", style = Tokens.Text.small.style(Ink.muted))
            } else {
                Card {
                    BasicText("Point the camera at a station code on a friend's phone.", style = Tokens.Text.body.style())
                    IconPillButton("Scan a code", true, { ScanIcon(Ink.onAccent, Modifier.size(20.dp)) }) { scan() }
                    if (bad) BasicText("That isn't a Brocast code", style = Tokens.Text.small.style(Ink.warn))
                }
            }
        }
        found?.let { key ->
            Sheet({ found = null }) {
                BasicText(if (key == currentKey) "You're on this station" else "A station", style = Tokens.Text.screenTitle.style())
                BasicText("Station code", style = Tokens.Text.eyebrow.style())
                BasicText(keyShort(key), style = Tokens.Text.valueSmall.style(Ink.accent))
                BasicText("Not listed on the mesh yet: check these characters match the code on the other phone.", style = Tokens.Text.small.style(Ink.textSecondary))
                if (key != currentKey) PillButton("Listen now", true) { found = null; join(key) }
            }
        }
        sharing?.let { e -> ShareQrSheet(e) { sharing = null } }
        setCode?.let { link ->
            Sheet({ setCode = null }) {
                BasicText("That's a code for one set, not a station.", style = Tokens.Text.bodyStrong.style())
                PillButton("Open it in Pass it on", true) { setCode = null; openPass(link) }
            }
        }
        KeetChatSheets(keet)
    }
}

/** One Listened-before row: tile, name, the four nym words, last listened, a 44 px QR button. Swipe left to remove. */
@Composable
private fun HistoryRow(e: StationEntry, here: Boolean, openStation: () -> Unit, share: () -> Unit, remove: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.card.dp)
    val tint = if (here) Ink.accent else Ink.textSecondary
    var dx by remember { mutableFloatStateOf(0f) }
    val limit = with(androidx.compose.ui.platform.LocalDensity.current) { 96.dp.toPx() }
    Row(
        Modifier.fillMaxWidth().offset { androidx.compose.ui.unit.IntOffset(dx.toInt(), 0) }
            .pointerInput(Unit) { detectHorizontalDragGestures(onDragEnd = { if (dx < -limit) remove() else dx = 0f }, onDragCancel = { dx = 0f }) { _, d -> dx = (dx + d).coerceAtMost(0f) } }
            .background(Ink.surface, shape).border(if (here) Tokens.Stroke.emphasis.dp else Tokens.Stroke.card.dp, if (here) Ink.accent else Ink.border, shape)
            .clickable(role = Role.Button, onClick = openStation).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val words = (e.nym ?: "").lowercase().split(' ').filter { it.isNotEmpty() }
        Box(Modifier.size(48.dp).background(tint.copy(alpha = 0.15f), RoundedCornerShape(Tokens.Radius.tile.dp)).border(Tokens.Stroke.card.dp, tint.copy(alpha = 0.4f), RoundedCornerShape(Tokens.Radius.tile.dp)), Alignment.Center) {
            BasicText(words.take(2).joinToString("") { it.take(1) }.uppercase().ifEmpty { "··" }, style = Tokens.Text.badge.style(tint))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(if (e.nym != null) nymCase(e.nym) else "Station ${keyShort(e.key)}", style = Tokens.Text.bodyStrong.style(), maxLines = 1)
            if (words.isNotEmpty()) BasicText(words.joinToString(" · "), style = Tokens.Text.valueSmall.style(tint).copy(fontSize = 11.sp), maxLines = 1)
            BasicText(if (here) "now" else "last " + StationHistory.lastWords(e.last).removePrefix("last "), style = Tokens.Text.small.style(Ink.muted))
        }
        Box(
            Modifier.size(Tokens.Space.touchTarget.dp).border(Tokens.Stroke.control.dp, Ink.border, RoundedCornerShape(Tokens.Radius.control.dp))
                .clickable(role = Role.Button, onClick = share).semantics { contentDescription = "Show QR code" },
            Alignment.Center,
        ) { QrGlyph(Ink.text) }
    }
}

/** A small QR-like mark: three finder squares and a few dots. */
@Composable
private fun QrGlyph(color: androidx.compose.ui.graphics.Color) {
    Canvas(Modifier.size(20.dp)) {
        val u = size.width / 5f; val st = Stroke(1.5.dp.toPx())
        for ((x, y) in listOf(0f to 0f, 3f to 0f, 0f to 3f)) drawRect(color, Offset(x * u + st.width / 2, y * u + st.width / 2), androidx.compose.ui.geometry.Size(2 * u - st.width, 2 * u - st.width), style = st)
        for ((x, y) in listOf(3f to 3f, 4f to 4f, 3f to 4f)) drawRect(color, Offset(x * u, y * u), androidx.compose.ui.geometry.Size(u, u))
    }
}

/** The share sheet (hand-off 69): a white sheet with a black code, 250 dp, 4-module quiet zone, error correction Q. Screen brightness goes to full while it is open. */
@Composable
internal fun ShareQrSheet(e: StationEntry, close: () -> Unit) {
    val ctx = LocalContext.current
    val ink = androidx.compose.ui.graphics.Color.Black
    val dim = ink.copy(alpha = 0.6f)
    androidx.compose.runtime.DisposableEffect(Unit) {
        val w = (ctx as? android.app.Activity)?.window
        val before = w?.attributes?.screenBrightness ?: -1f
        w?.attributes = w?.attributes?.also { it.screenBrightness = 1f }
        onDispose { w?.attributes = w?.attributes?.also { it.screenBrightness = before } }
    }
    Sheet(close, container = androidx.compose.ui.graphics.Color.White) {
        val words = (e.nym ?: "").lowercase().split(' ').filter { it.isNotEmpty() }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Ink.accent.copy(alpha = 0.25f), RoundedCornerShape(Tokens.Radius.tile.dp)), Alignment.Center) {
                BasicText(words.take(2).joinToString("") { it.take(1) }.uppercase().ifEmpty { "··" }, style = Tokens.Text.badge.style(ink))
            }
            Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                BasicText(if (e.nym != null) nymCase(e.nym) else "A station", style = Tokens.Text.screenTitle.style(ink))
                if (words.isNotEmpty()) BasicText(words.joinToString(" · "), style = Tokens.Text.valueSmall.style(dim))
            }
        }
        val qr = remember(e.link) { qrBitmap(e.link) }
        if (qr != null) Box(Modifier.fillMaxWidth(), Alignment.Center) { androidx.compose.foundation.Image(qr.asImageBitmap(), "QR code for this station", Modifier.size(250.dp), filterQuality = androidx.compose.ui.graphics.FilterQuality.None) }
        BasicText("Includes the station's relay · works on any Wi-Fi", Modifier.fillMaxWidth(), Tokens.Text.body.style(dim).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val pill = RoundedCornerShape(Tokens.Radius.pill.dp)
            Box(Modifier.weight(1f).heightIn(min = 52.dp).border(Tokens.Stroke.control.dp, dim, pill).clickable(role = Role.Button) {
                clip.setText(androidx.compose.ui.text.AnnotatedString(e.link)); android.widget.Toast.makeText(ctx, "Link copied", android.widget.Toast.LENGTH_SHORT).show()
            }, Alignment.Center) { BasicText("Copy link", style = Tokens.Text.bodyStrong.style(ink)) }
            Box(Modifier.weight(1.4f).heightIn(min = 52.dp).background(ink, pill).clickable(role = Role.Button) {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, e.link)
                ctx.startActivity(android.content.Intent.createChooser(send, "Share station").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }, Alignment.Center) { BasicText("Share", style = Tokens.Text.bodyStrong.style(androidx.compose.ui.graphics.Color.White)) }
        }
        BasicText("Screen brightness goes to full while this is open", Modifier.fillMaxWidth(), Tokens.Text.small.style(dim).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
    }
}

/** A QR code of [text] as a black-on-white bitmap (ZXing core only, no Google services), with the quiet border scanners need. */
internal fun qrBitmap(text: String): android.graphics.Bitmap? = runCatching {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.MARGIN to 4, com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.Q))
    val px = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    android.graphics.Bitmap.createBitmap(px, m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888)
}.getOrNull()

@Composable
private fun Radar(modifier: Modifier) {
    val a by rememberInfiniteTransition(label = "radar").animateFloat(0f, 360f, infiniteRepeatable(tween(3000, easing = LinearEasing)), label = "a")
    val still = reducedMotion(LocalContext.current)
    Canvas(modifier) {
        val w = size.width; val s = Stroke(1.dp.toPx())
        for (r in listOf(0.48f, 0.32f, 0.16f)) drawCircle(Ink.border, w * r, style = s)
        drawCircle(Ink.accent, w * 0.03f)
        if (!still) drawArc(Ink.accent.copy(alpha = 0.25f), a - 50f, 50f, true, Offset(w * 0.02f, w * 0.02f), androidx.compose.ui.geometry.Size(w * 0.96f, w * 0.96f))
    }
}
