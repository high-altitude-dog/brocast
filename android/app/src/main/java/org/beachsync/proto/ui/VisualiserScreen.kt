package org.beachsync.proto.ui

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.beachsync.proto.NameTag
import org.beachsync.proto.FlowTime
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.STREAM_EPOCH_NS
import org.beachsync.proto.Session
import org.beachsync.proto.segmentAt
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

/**
 * Debug only (visualiser repo, Phase 5 spike): the visualiser's node look in a WebView, driven by flowtime.
 *
 * The page comes from the APK's assets (`visualiser/`, copied by the debug build from ../../visualiser/looks) and the set's `.viz` and
 * `.nodes` from the library folder, both on a fake https origin through [WebViewClient.shouldInterceptRequest]: nothing goes over a network.
 * No run is needed and nothing is played: the set at the ear and its position come from the library plan and [FlowTime.fit], as Now playing
 * does with no run. Every display frame, on the UI thread, the file seconds at this frame's boot time are compared with the line last sent;
 * `setFlowtimeBoot(s, bootNs, rate)` is called only when they differ by more than 0.5 ms (a new fit) or the page asks. Never the audio thread.
 */
private const val HOST = "appassets.androidplatform.net"
private const val ORIGIN = "https://$HOST"
/** Your moments draws from the same files on its own origin, so the settings remembered for the visualiser aren't read or changed there. */
private const val MOMENTS_HOST = "moments.$HOST"
internal const val MOMENTS_ORIGIN = "https://$MOMENTS_HOST"
private val LIB_FILE = Regex("[0-9a-f]{32}\\.(viz|nodes|ft\\.nodes)")

private class FlowLine(val id: String, val s: Double, val boot: Long, val rate: Double)

/** Tells a page where the ear is, and again only when that has moved by more than 0.5 ms from what it was told (a new fit). UI thread. */
internal class FlowSender {
    private var line: FlowLine? = null
    fun forget() { line = null }
    fun send(w: WebView, id: String, s: Double, boot: Long) {
        val rate = 1.0 + (FlowTime.fit()?.slope ?: 0.0)
        val l = line
        if (l == null || l.id != id || abs(l.s + (boot - l.boot) / 1e9 * l.rate - s) > 0.0005 || abs(l.rate - rate) > 1e-7) {
            line = FlowLine(id, s, boot, rate)
            w.evaluateJavascript("window.setFlowtimeBoot&&setFlowtimeBoot(${"%.6f".format(s)},$boot,${"%.9f".format(rate)})", null)
        }
    }
}

/** The page's address for set [id], [s] seconds in. */
internal fun visualiserUrl(id: String, title: String, s: Double, query: String): String {
    val t = java.net.URLEncoder.encode(title, "UTF-8")
    return "$ORIGIN/vis/looks/index.html?clock=app&set=$id&title=$t&viz=/lib/$id.viz&nodes=/lib/$id.nodes&t=${"%.3f".format(s)}" + if (query.isEmpty()) "" else "&$query"
}

/** A WebView set up for the page, with nothing loaded yet. */
@SuppressLint("SetJavaScriptEnabled")
internal fun visualiserView(c: android.content.Context, lib: LibraryStore?, bridge: Bridge): WebView {
    WebView.setWebContentsDebuggingEnabled(true)
    return WebView(c).apply {
        setBackgroundColor(android.graphics.Color.BLACK)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true // the page remembers which Effects are switched on
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        addJavascriptInterface(bridge, "Brocast")
        webViewClient = VisualiserFiles(c, lib)
    }
}

/** The page from the app's assets and the sets' data from the library folder; anything else is "not found", so nothing goes over a network. */
internal open class VisualiserFiles(private val c: android.content.Context, private val lib: LibraryStore?) : WebViewClient() {
    private fun none() = WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream())

    override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
        val u = r.url
        if (u.host != HOST && u.host != MOMENTS_HOST) return none()
        val p = u.path ?: return null
        val body = when {
            p.startsWith("/vis/") && !p.contains("..") -> runCatching { c.assets.open("visualiser/" + p.removePrefix("/vis/")) }.getOrNull()
            p.startsWith("/lib/") && LIB_FILE.matches(p.removePrefix("/lib/")) -> lib?.visFile(p.removePrefix("/lib/").substringBefore('.'), p.removePrefix("/lib/").substringAfter('.'))?.takeIf { it.exists() }?.inputStream()
            else -> null
        } ?: return none()
        val mime = when (p.substringAfterLast('.')) { "html" -> "text/html"; "js", "mjs" -> "text/javascript"; "css" -> "text/css"; "json" -> "application/json"; "png" -> "image/png"; else -> "application/octet-stream" }
        return WebResourceResponse(mime, "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), body)
    }
}

internal class Bridge(private val logFile: File, private val ctx: android.content.Context) {
    @Volatile var ready = false
    /** Set by the screen; the page calls on the bridge thread, so these post to the UI thread. */
    @Volatile var onShowBars: (Boolean) -> Unit = {}
    @Volatile var onChrome: (Boolean) -> Unit = {}
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** Settings > Display > "Show the phone's bars" (h88). */
    @JavascriptInterface fun showBars(on: Boolean) { main.post { onShowBars(on) } }
    /** The page's controls showed or hid: the native back button and seam handle follow. */
    @JavascriptInterface fun chrome(visible: Boolean) { main.post { onChrome(visible) } }
    /** From [GOOSE_PROBE]: the settings sheet opened or closed, the Goosebumps switch in it, and Your moments. */
    @Volatile var onSheet: (Boolean) -> Unit = {}
    @Volatile var onGoose: (Boolean) -> Unit = {}
    @Volatile var onMoments: () -> Unit = {}
    @JavascriptInterface fun sheet(open: Boolean) { main.post { onSheet(open) } }
    @JavascriptInterface fun goosebumps(on: Boolean) { main.post { onGoose(on) } }
    @JavascriptInterface fun moments() { main.post { onMoments() } }
    /** Pages from before h88 (Settings > Display > Full screen). Ignored: the visualiser is always immersive unless [showBars]. */
    @Suppress("UNUSED_PARAMETER") @JavascriptInterface fun fullscreen(on: Boolean) {}
    /** Settings > Display > Stems: which render the page draws; the Live Seam reads the same one (LiveSeam.kt). */
    @JavascriptInterface fun stems(name: String) { if (name == "htdemucs" || name == "htdemucs_ft") ctx.getSharedPreferences("visualiser", 0).edit().putString("stems", name).apply() }
    @JavascriptInterface fun bootNs(): Double = android.os.SystemClock.elapsedRealtimeNanos().toDouble()
    @JavascriptInterface fun ready() { ready = true }
    /** `?report=1`: JSON arrays of log items, one per line. Called on the WebView's bridge thread, never the UI thread. */
    @JavascriptInterface fun log(body: String) { synchronized(this) { FileOutputStream(logFile, true).use { it.write((body + "\n").toByteArray()) } } }
}

/** Where the ear is in the library's timeline at [boot]: the set id and seconds into its file, or null between sets or before flowtime. */
internal fun earAt(lib: LibraryStore, boot: Long): Pair<org.beachsync.proto.LibraryItem, Double>? {
    val utc = FlowTime.fit()?.utcAt(boot) ?: return null
    val ear = utc - lib.dMs * 1_000_000L - STREAM_EPOCH_NS
    val n = Math.floorDiv(ear, 1_000_000_000L)
    val (item, block) = segmentAt(lib.editions, n) ?: return null
    return item to block + (ear - n * 1_000_000_000L) / 1e9
}

@Composable
fun VisualiserScreen(state: BenchState, query: String, fromSeam: Boolean = false, openMoments: () -> Unit = {}, back: () -> Unit) {
    Named(NameTag.VISUALS)
    val lib = state.library
    // Entered from the Live Seam: black until the page draws, a handle to pull it back down, and home again when the music has no visual.
    var pageReady by remember { mutableStateOf(false) }
    val cover by androidx.compose.animation.core.animateFloatAsState(if (fromSeam && !pageReady) 1f else 0f, androidx.compose.animation.core.tween(350), label = "cover")
    var left by remember { mutableStateOf(false) }
    val leave = { if (!left) { left = true; back() } }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(8000); pageReady = true }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val bridge = remember { Bridge(File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "vis-log.jsonl"), ctx.applicationContext) }
    var view by remember { mutableStateOf<WebView?>(null) }
    var displaySent by remember { mutableStateOf(false) }
    var shownId by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("Waiting for flowtime") }
    var missing by remember { mutableStateOf(false) }
    val sent = remember { FlowSender() }
    // h88: immersive on entry; the page's "Show the phone's bars" switch is remembered so the bars don't flash on the next visit.
    val prefs = remember { ctx.getSharedPreferences("visualiser", 0) }
    var showBars by remember { mutableStateOf(prefs.getBoolean("showBars", false)) }
    bridge.onShowBars = { showBars = it; prefs.edit().putBoolean("showBars", it).apply() }
    Immersive(showBars)
    val safe = safeArea(showBars)
    val assistive = assistiveTechOn()
    var chrome by remember { mutableStateOf(true) }
    bridge.onChrome = { chrome = it }
    // Goosebumps (h94, GooseLayer below): the page's settings sheet is up, and this set's picture is drawing.
    var sheet by remember { mutableStateOf(false) }
    var drawing by remember { mutableStateOf(false) }
    bridge.onSheet = { sheet = it }
    bridge.onGoose = { Goosebumps.turn(ctx, it) }
    bridge.onMoments = openMoments
    LaunchedEffect(Unit) { Goosebumps.load(ctx) }
    var playing by remember { mutableStateOf(false) }
    ScreenOnWhilePlaying(playing)
    val pushShell = { w: WebView ->   // a lambda, not a local fun: references to a local fun compare equal and would go stale below
        w.evaluateJavascript("window.setSafeArea&&setSafeArea(${safe.top},${safe.right},${safe.bottom},${safe.left})", null)
        w.evaluateJavascript("window.setAutoHide&&setAutoHide(${!assistive})", null)
    }
    // Sent on every page load (from the frame loop) and again whenever either changes.
    val shell by rememberUpdatedState(pushShell)
    LaunchedEffect(safe, assistive) { view?.let { pushShell(it) } }

    // BL-179: display facts to the page, and the highest refresh mode while this screen is in front (also released when the app is backgrounded).
    val displayOut = remember { VisualiserDisplay(ctx, generateSequence(ctx) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()) { view } }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) displayOut.start()
            else if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) displayOut.stop()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); displayOut.stop() }
    }

    LaunchedEffect(lib) {
        if (lib == null) { note = "No library"; return@LaunchedEffect }
        while (true) withFrameNanos {
            val boot = Session.nowBoot()
            val at = earAt(lib, boot)
            playing = at != null
            if (at == null) { if (fromSeam && FlowTime.fit() != null) leave(); note = if (FlowTime.fit() == null) "Waiting for flowtime" else "Between sets"; return@withFrameNanos }
            val (item, s) = at
            val id = item.id
            val w = view ?: return@withFrameNanos
            if (id != shownId) {
                shownId = id; sent.forget(); displaySent = false; bridge.ready = false; missing = false; chrome = true; drawing = false; sheet = false
                val title = item.title.ifEmpty { id }
                if (!lib.visFile(id, "nodes").exists() || !lib.visFile(id, "viz").exists()) { if (fromSeam) leave(); missing = true; note = "No visual for $title yet: $id.viz and .nodes go in the library folder"; w.loadUrl("about:blank"); return@withFrameNanos }
                note = ""
                w.loadUrl(visualiserUrl(id, title, s, query))
                return@withFrameNanos
            }
            if (missing) return@withFrameNanos
            note = ""
            if (!bridge.ready) return@withFrameNanos
            pageReady = true
            if (!displaySent) {
                displaySent = true; displayOut.push(); shell(w); drawing = true
                w.evaluateJavascript("$GOOSE_PROBE(${Goosebumps.on})", null)
            }
            sent.send(w, id, s, boot)
        }
    }

    // h88 §2: the picture fills the window, under the cutout and the bars; the page keeps its controls inside the safe area.
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
            visualiserView(c, lib, bridge).apply {
                view = this
                post { requestFocus() }   // so key and D-pad presses reach the page
            }
        }, onRelease = { it.destroy(); view = null })
        if (note.isNotEmpty()) BasicText(note, Modifier.align(Alignment.Center).safeDrawingPadding().padding(24.dp), Tokens.Text.body.style(Ink.textSecondary))
        // First-time helper (once per user): the page's own gestures, shown when the visual first draws; it fades by itself after 12 s.
        var tip by remember { mutableStateOf(false) }
        LaunchedEffect(pageReady) {
            if (pageReady && !HelperFlags.seen(ctx, HelperFlags.VIS)) { HelperFlags.markSeen(ctx, HelperFlags.VIS); tip = true; kotlinx.coroutines.delay(12_000); tip = false }
        }
        if (tip) GestureHelperCard("☝", listOf("Drag to orbit", "Pinch to zoom · two fingers to pan", "Double-tap to recentre", "Leave it 8 s and it glides back"), Modifier.align(Alignment.BottomCenter).absolutePadding(left = safe.left.dp, right = safe.right.dp, bottom = safe.bottom.dp)) { tip = false }
        if (lib != null) {
            val taps = remember(lib) { GooseTaps(ctx.applicationContext, lib, { view }) { state.session?.outputName() ?: "" } }
            GooseLayer(taps, Goosebumps.on && playing && drawing && !sheet && !tip && note.isEmpty() && state.session != null, chrome || assistive, safe)
        }
        if (cover > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = cover)))
        // The native controls: shown until the page hides them, and always with no picture or with TalkBack or Switch Access on.
        val chromeShown = chrome || note.isNotEmpty() || !pageReady || assistive
        val alpha = chromeAlpha(chromeShown)
        val inside = Modifier.absolutePadding(left = safe.left.dp, top = safe.top.dp, right = safe.right.dp)
        if (fromSeam && (chromeShown || alpha > 0f)) Box(
            Modifier.align(Alignment.TopCenter).then(inside).alpha(alpha).fillMaxWidth().height(56.dp)
                .pointerInput(Unit) {
                    var pulled = 0f
                    detectVerticalDragGestures(onDragStart = { pulled = 0f }) { change, dy ->
                        change.consume()
                        pulled += dy
                        if (pulled > 48.dp.toPx()) leave()
                    }
                }
                .clickable(role = Role.Button, onClickLabel = "Back to Now Playing") { leave() }
                .semantics { contentDescription = "Back to Now Playing" },
            Alignment.TopCenter,
        ) {
            Box(Modifier.padding(top = 8.dp).size(width = 44.dp, height = 4.dp).background(Color.White.copy(alpha = 0.55f), RoundedCornerShape(2.dp)))
        }
        if (chromeShown || alpha > 0f) VisualiserBack(alpha, chromeShown, Modifier.align(Alignment.TopStart).then(inside).padding(8.dp)) { leave() }
    }
}
