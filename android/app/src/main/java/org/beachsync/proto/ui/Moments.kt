package org.beachsync.proto.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.beachsync.proto.NameTag
import org.beachsync.proto.AppFile
import org.beachsync.proto.GooseRow
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.VizMap
import org.beachsync.proto.momentWords
import org.beachsync.proto.setClock
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Your moments (hand-off 94 §5, BL-209): the goosebumps taps, each with its picture drawn again from the set, the time and the settings of its row, by the
 * visualiser's own page. Tap one and it plays from 8 bars before to 8 bars after, round again. Nothing here touches flowtime or the station's music.
 */

private const val TAG = "Moments"
/** 8 bars of 4. */
private const val AROUND_BEATS = 32

private fun big(size: Float) = Tokens.Text.screenTitle.style().copy(fontSize = size.sp, lineHeight = (size * 1.12f).sp, letterSpacing = (-0.04).em)

/** The visualiser's page, drawing only the moments it's told to: its own clock and settings, no controls. Main thread. */
@SuppressLint("SetJavaScriptEnabled")
private class MomentPage(private val ctx: Context, private val lib: LibraryStore) {
    private val main = Handler(Looper.getMainLooper())
    private var loaded = CompletableDeferred<Unit>()
    private var shows = ""
    private var asks = 0
    private var answer: CompletableDeferred<String>? = null

    private inner class Reply { @JavascriptInterface fun done(n: Int, s: String) { main.post { if (n == asks) answer?.complete(s) } } }

    val web = WebView(ctx).apply {
        setBackgroundColor(android.graphics.Color.BLACK)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        addJavascriptInterface(Reply(), "Moments")
        webViewClient = object : VisualiserFiles(ctx, lib) { override fun onPageFinished(v: WebView, url: String) { if (url.startsWith(MOMENTS_ORIGIN)) loaded.complete(Unit) } }
        importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun cfg(r: GooseRow) = runCatching { JSONObject(r.cfg) }.getOrNull() ?: JSONObject()

    /** Loads [r]'s set, unless it's the one already there. */
    suspend fun open(r: GooseRow) {
        val stems = cfg(r).optJSONObject("hud")?.optString("stems") ?: ""
        val ext = if (stems != "htdemucs" && lib.visFile(r.setId, "ft.nodes").length() > 0) "ft.nodes" else "nodes"
        val key = "${r.setId}.$ext"
        if (key != shows) {
            shows = key; loaded = CompletableDeferred()
            web.loadUrl("$MOMENTS_ORIGIN/vis/looks/index.html?set=${Uri.encode(r.setId)}&title=${Uri.encode(titleOf(lib, r.setId))}&viz=${Uri.encode("/lib/${r.setId}.viz")}&nodes=${Uri.encode("/lib/$key")}&ftnodes=${Uri.encode("/lib/$key")}" +
                "&pause=1&hud=0&t=0&tier=standard")
        }
        loaded.await()
    }

    /** Runs [body] once the page is ready; its value as a string, or null if it threw. */
    suspend fun run(body: String): String? {
        val n = ++asks
        val wait = CompletableDeferred<String>(); answer = wait
        web.evaluateJavascript("""(async function () {
            try {
              while (!window.ready) { if (window.initError) throw 0; await new Promise(function (r) { setTimeout(r, 50); }); }
              var out = await (async function () { $body })(); Moments.done($n, 'ok ' + (out || ''));
            } catch (e) { Moments.done($n, 'no'); } })()""", null)
        return wait.await().takeIf { it.startsWith("ok ") }?.substring(3)
    }

    /** Draws [r]'s picture at [ms], stopped there. [bare]: the picture without the names, numbers and bars round it. */
    suspend fun draw(r: GooseRow, ms: Long, bare: Boolean): String? {
        val c = cfg(r)
        val motion = c.optJSONObject("motion")
        // What this phone is set to now counts too: a moment saved before No flashing was switched on doesn't flash.
        val noFlash = motion?.optBoolean("noflash") == true || ScreenPrefs.noFlashing
        val reduced = motion?.optString("reduced") == "on" || (motion?.optString("reduced") != "off" && reducedMotion(ctx))
        val fx = c.optJSONObject("fx") ?: JSONObject()
        if (bare) c.put("hud", (c.optJSONObject("hud") ?: JSONObject()).apply { for (k in listOf("legend", "key", "mfcc", "grid", "caption")) put(k, false) })
        return run("await renderAt(${ms / 1000.0}, { cfg: $c, fx: $fx, noflash: $noFlash, reduced: $reduced });" + if (bare) " return document.getElementById('c').toDataURL('image/jpeg', 0.85);" else "")
    }

    /** The picture runs on from [ms]. */
    fun roll(ms: Long) = web.evaluateJavascript("window.setFlowtime&&setFlowtime(${ms / 1000.0})", null)
}

@Composable
fun MomentsScreen(state: BenchState, back: () -> Unit) {
    Named(NameTag.MOMENTS)
    val ctx = LocalContext.current
    val lib = state.library
    var rows by remember { mutableStateOf<List<GooseRow>?>(null) }
    var undo by remember { mutableStateOf<GooseRow?>(null) }
    var asking by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<GooseRow?>(null) }
    val scroll = rememberLazyListState()
    val drawn = remember { mutableStateMapOf<Long, Boolean>() }   // true: there's a picture; false: there can't be one
    LaunchedEffect(Unit) {
        Goosebumps.taps(ctx) { l -> for (r in l) if (Goosebumps.picture(ctx, r).length() > 0) drawn[r.wallMs] = true; rows = l }
    }
    val drop = { undo?.let { Goosebumps.remove(ctx.applicationContext, it) }; undo = null }
    LaunchedEffect(undo) { if (undo != null) { delay(5000); drop() } }
    val dropNow by rememberUpdatedState(drop)
    DisposableEffect(Unit) { onDispose { dropNow() } }
    val list = rows ?: emptyList()
    val put = { r: GooseRow -> drop(); undo = r; rows = list - r }

    playing?.let { r -> if (lib != null) { MomentPlayer(state, lib, r) { playing = null }; return } }

    Box(Modifier.fillMaxSize()) {
        // Under the page, and really there: a hidden WebView doesn't draw.
        if (lib != null && list.any { it.wallMs !in drawn }) MomentPainter(lib, list.filter { it.wallMs !in drawn }) { r, ok -> drawn[r.wallMs] = ok }
        Column(Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            val side = Tokens.Space.screenPaddingSide.dp
            LazyColumn(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth(), scroll, contentPadding = PaddingValues(start = side, end = side, top = Tokens.Space.screenPaddingTop.dp, bottom = 24.dp)) {
                item {
                    ScreenHeader("", back)
                    BasicText("Your moments", Modifier.semantics { heading() }, big(44f))
                    if (org.beachsync.proto.ui.look.NewLook.on && list.isNotEmpty()) org.beachsync.proto.ui.look.LookCount("${list.size}", "${if (list.size == 1) "moment" else "moments"}, only on this phone", 14.dp)   // the count first (hand-off 100)
                    else BasicText("Only on this phone.", Modifier.padding(top = 4.dp), Tokens.Text.body.style(Ink.textSecondary))
                    if (rows != null && list.isEmpty()) BasicText("Nothing yet. Tap the circle when a moment gets you.", Modifier.padding(top = 28.dp), Tokens.Text.body.style())
                }
                // The set with the latest tap first; inside a set, in the order of the music.
                for ((set, taps) in list.groupBy { it.setId }.entries.sortedByDescending { e -> e.value.maxOf { it.wallMs } }) {
                    item(key = set) { BasicText(titleOf(lib, set), Modifier.padding(top = 26.dp, bottom = 10.dp).semantics { heading() }, Tokens.Text.body.style().copy(fontSize = 17.sp)) }
                    items(taps.sortedWith(compareBy({ it.setMs }, { it.wallMs })), key = { it.wallMs }) { r -> Moment(r, drawn[r.wallMs], { playing = r }) { put(r) } }
                }
            }
            undo?.let { r -> Toast("${setClock(r.setMs)} deleted", "Undo", { undo = null; rows = (list + r).sortedBy { it.wallMs } }) }
            if (list.isNotEmpty()) Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = side), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                if (asking) {
                    BasicText(if (list.size == 1) "Delete it?" else "Delete all ${list.size}?", style = Tokens.Text.bodyStrong.style())
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Word("Keep", Ink.text) { asking = false }
                        Word("Delete", Ink.warn) { asking = false; undo = null; rows = emptyList(); Goosebumps.removeAll(ctx.applicationContext) }
                    }
                } else {
                    Word("Save a copy", Ink.accent) { drop(); Goosebumps.copy(ctx.applicationContext) { zip -> if (zip == null || !AppFile.sendMoments(ctx)) android.widget.Toast.makeText(ctx, "The copy couldn't be made", android.widget.Toast.LENGTH_SHORT).show() } }
                    Word("Delete all", Ink.text) { asking = true }
                }
            }
        }
    }
}

private fun titleOf(lib: LibraryStore?, id: String) =
    lib?.editions?.asSequence()?.flatMap { it.items.asSequence() }?.firstOrNull { it.id == id }?.title?.ifEmpty { null } ?: "A set that isn't on now"

@Composable
private fun Word(text: String, colour: Color, tap: () -> Unit) =
    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = tap), Alignment.CenterStart) { BasicText(text, style = Tokens.Text.bodyStrong.style(colour)) }

/** One moment: its picture, its time in the set, and where in the music it was. Swipe it left to delete it. */
@Composable
private fun Moment(r: GooseRow, has: Boolean?, open: () -> Unit, delete: () -> Unit) {
    val ctx = LocalContext.current
    val picture by produceState<ImageBitmap?>(null, r.wallMs, has) {
        if (has == true) value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(Goosebumps.picture(ctx, r).path)?.asImageBitmap() }.getOrNull() }
    }
    val words = momentWords(r.place)
    var x by remember { mutableFloatStateOf(0f) }
    val gone by rememberUpdatedState(delete)
    Column(
        Modifier.fillMaxWidth().offset { IntOffset(x.roundToInt(), 0) }
            .pointerInput(r.wallMs) {
                detectHorizontalDragGestures(onDragEnd = { if (x < -size.width * 0.35f) gone() else x = 0f }, onDragCancel = { x = 0f }) { change, dx -> change.consume(); x = (x + dx).coerceAtMost(0f) }
            }
            .clickable(role = Role.Button, onClickLabel = "Play it from 8 bars before", onClick = open)
            .semantics(mergeDescendants = true) { customActions = listOf(CustomAccessibilityAction("Delete") { gone(); true }) }
            .padding(bottom = 18.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(320f / 172f).clip(RoundedCornerShape(14.dp)).background(Ink.surface), Alignment.Center) {
            picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                ?: if (has == false) BasicText("The picture needs this set on the phone", style = Tokens.Text.small.style(Ink.muted)) else Unit
        }
        Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(12.dp)) {
            BasicText(setClock(r.setMs), Modifier.alignByBaseline(), big(30f))
            BasicText(words, Modifier.alignByBaseline(), Tokens.Text.body.style(Ink.textSecondary))
        }
    }
}

/** Draws the pictures that are missing, one at a time, and keeps each as a small JPEG in the cache. */
@Composable
private fun MomentPainter(lib: LibraryStore, todo: List<GooseRow>, done: (GooseRow, Boolean) -> Unit) {
    val ctx = LocalContext.current
    val page = remember { MomentPage(ctx, lib) }
    val next by rememberUpdatedState(todo.firstOrNull())
    val tell by rememberUpdatedState(done)
    AndroidView(modifier = Modifier.size(320.dp, 172.dp), factory = { page.web }, onRelease = { it.destroy() })
    LaunchedEffect(Unit) {
        while (true) {
            val r = next
            if (r == null) { delay(200); continue }
            val url = if (!lib.hasVisual(r.setId)) null else withTimeoutOrNull(20_000) { page.open(r); page.draw(r, r.setMs, bare = true) }
            val ok = url != null && withContext(Dispatchers.IO) {
                runCatching {
                    val jpg = Base64.decode(url.substringAfter("base64,", ""), Base64.DEFAULT)
                    require(jpg.size > 500) { "no picture" }
                    val out = Goosebumps.picture(ctx, r)
                    out.parentFile?.mkdirs(); out.writeBytes(jpg)
                }.onFailure { Log.w(TAG, "picture: $it") }.isSuccess
            }
            tell(r, ok)
            delay(50)   // let the list hear of it before the next one is picked
        }
    }
}

/** The set's own sound for a moment, when no other music is on. It stops for good if anything else wants the sound. */
private class MomentSound(ctx: Context, path: String) {
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private var player: MediaPlayer? = null
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).setOnAudioFocusChangeListener { if (it < 0) end() }.build()
    private var ended = false
    private val file = path

    /** Opens the file, off the main thread. */
    fun prepare(): Boolean = runCatching { player = MediaPlayer().apply { setAudioAttributes(attrs); setDataSource(file); prepare() } }.onFailure { Log.w(TAG, "sound: $it") }.isSuccess

    suspend fun play(fromMs: Long): Boolean {
        val p = player ?: return false
        if (ended || am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        val there = CompletableDeferred<Unit>()
        return runCatching { if (p.isPlaying) p.pause(); p.setOnSeekCompleteListener { there.complete(Unit) }; p.seekTo(fromMs, MediaPlayer.SEEK_CLOSEST); withTimeoutOrNull(5000) { there.await() } ?: return false; if (!ended) p.start() }.isSuccess && !ended
    }

    /** Where the sound is, or -1 when it isn't playing. */
    fun at(): Long = runCatching {
        val p = player?.takeIf { !ended && it.isPlaying } ?: return -1
        p.timestamp?.let { (it.anchorMediaTimeUs + ((System.nanoTime() - it.anchorSystemNanoTime) / 1000 * it.mediaClockRate).toLong()) / 1000 } ?: p.currentPosition.toLong()
    }.getOrDefault(-1)

    fun end() { ended = true; runCatching { player?.release() }; player = null; am.abandonAudioFocusRequest(focus) }
}

/** The moment again, over the whole screen, from 8 bars before to 8 bars after, and round. With other music on it's silent and that music carries on. */
@Composable
private fun MomentPlayer(state: BenchState, lib: LibraryStore, r: GooseRow, back: () -> Unit) {
    BackHandler { back() }
    val ctx = LocalContext.current
    val page = remember(r) { MomentPage(ctx, lib) }
    var note by remember { mutableStateOf("") }
    Immersive(false)
    val safe = safeArea(false)
    val sound = remember(r) {
        val others = state.session != null || ctx.getSystemService(AudioManager::class.java).isMusicActive
        lib.file(r.setId).takeIf { !others && it.exists() }?.let { MomentSound(ctx, it.path) }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(r) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) sound?.end() }   // off screen, it goes quiet
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); sound?.end() }
    }
    LaunchedEffect(r) {
        if (!lib.hasVisual(r.setId)) { note = "This needs the set on the phone"; return@LaunchedEffect }
        val map = withContext(Dispatchers.IO) { runCatching { VizMap.parse(lib.visFile(r.setId, "viz").readBytes()) }.getOrNull() }
        val from = map?.shift(r.setMs, -AROUND_BEATS) ?: (r.setMs - 15_000).coerceAtLeast(0)
        val to = map?.shift(r.setMs, AROUND_BEATS) ?: (r.setMs + 15_000)
        val ok = withTimeoutOrNull(20_000) { page.open(r); page.draw(r, from, bare = false) }
        if (ok == null) { note = "The picture couldn't be drawn"; return@LaunchedEffect }
        val open = sound != null && withContext(Dispatchers.IO) { sound.prepare() }
        while (true) {
            if (open) sound?.play(from)
            var line = from - SystemClock.elapsedRealtime()              // the picture's position less the time now, both in ms
            page.roll(from)
            while (line + SystemClock.elapsedRealtime() < to) {
                delay(250)
                val heard = sound?.at() ?: -1
                // The picture follows the sound, and is moved only when they are far enough apart to see.
                if (heard >= 0 && abs(heard - (line + SystemClock.elapsedRealtime())) > 40) { line = heard - SystemClock.elapsedRealtime(); page.roll(heard) }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { page.web.apply { keepScreenOn = true } }, onRelease = { it.destroy() })
        if (note.isNotEmpty()) BasicText(note, Modifier.align(Alignment.Center).padding(24.dp), Tokens.Text.body.style(Ink.textSecondary))
        Row(Modifier.align(Alignment.BottomStart).absolutePadding(left = (safe.left + 20).dp, bottom = (safe.bottom + 16).dp)
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 6.dp).semantics(mergeDescendants = true) { }, Arrangement.spacedBy(10.dp)) {
            BasicText(setClock(r.setMs), Modifier.alignByBaseline(), big(22f))
            BasicText(momentWords(r.place), Modifier.alignByBaseline(), Tokens.Text.small.style(Ink.textSecondary))
            if (r.handMoved()) BasicText("You had turned the picture, so it looked different.", Modifier.weight(1f, false).alignByBaseline(), Tokens.Text.small.style(Ink.textSecondary))
        }
        VisualiserBack(1f, true, Modifier.align(Alignment.TopStart).absolutePadding(left = safe.left.dp, top = safe.top.dp).padding(8.dp), back)
    }
}
