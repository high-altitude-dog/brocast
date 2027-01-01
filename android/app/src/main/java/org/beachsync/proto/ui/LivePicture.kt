package org.beachsync.proto.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.beachsync.proto.FlowTime
import org.beachsync.proto.JumboPlan
import org.beachsync.proto.LibraryItem
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.Session
import org.beachsync.proto.setName
import org.beachsync.proto.ui.look.Listening
import java.io.File

/*
 * Live picture on a screen of its own: the visualiser's own page (VisualiserScreen.kt) behind the tile's words. It only looks: no touches, no controls, and none of what the whole visualiser asks of
 * the phone. JumboPlan.LiveGate says when there is a page at all.
 */

/** One page at most in the whole app: whoever has it, until it lets go. Main thread. */
private var having: LivePage? = null

/** Plain, not a state: Home is drawn again every second anyway. Main thread. */
private val gapWatch = JumboPlan.GapWatch()

/** Fixed small and slow. The page of 27 Dec 2026 knows only dpr; [tier] is for the one with quality tiers, which then draws at most 30 times a second. */
private const val LIGHT = "hud=0&dpr=1&tier=saver"

/** The page's own way to draw with other settings than the remembered ones (Your moments uses it too): without its names, figures, bar and Settings button, and nothing is saved. The next flowtime sets it going again. */
private fun bare(s: Double) = "window.renderAt&&renderAt(${"%.3f".format(java.util.Locale.ROOT, s)},{cfg:{hud:{legend:false,key:false,mfcc:false,grid:false,caption:false},lead:{cue:false}}})"

private class LivePage(ctx: Context, private val lib: LibraryStore) {
    /** The place for it. Nothing in it can be touched, focused or read out. */
    val host = object : FrameLayout(ctx) {
        @SuppressLint("ClickableViewAccessibility") override fun dispatchTouchEvent(e: MotionEvent) = false
    }.apply { descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
    private val bridge = Bridge(File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "vis-log.jsonl"), ctx.applicationContext)
    private val sender = FlowSender()
    private var web: WebView? = null; private var paused = false; private var shown: String? = null; private var bareMs = 0L
    /** It has drawn this set, without its controls. */
    var drawn by mutableStateOf(false); private set

    /** Each frame while it runs: [item] is at the ear, [s] seconds in, at [boot]. */
    fun run(item: LibraryItem, s: Double, boot: Long) {
        val w = web ?: run {
            if (having != null) return
            having = this
            visualiserView(host.context, lib, bridge).also { web = it; host.addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)) }
        }
        if (paused) { paused = false; w.onResume() }
        if (item.id != shown) {
            shown = item.id; sender.forget(); bridge.ready = false; bareMs = 0; drawn = false
            w.loadUrl(visualiserUrl(item.id, item.title.ifEmpty { item.id }, s, LIGHT)); return
        }
        if (!bridge.ready) return
        val now = SystemClock.elapsedRealtime()
        if (bareMs == 0L) { bareMs = now; w.evaluateJavascript(bare(s), null) }
        sender.send(w, item.id, s, boot)
        if (!drawn && now - bareMs > 300) drawn = true
    }

    fun pause() { val w = web ?: return; if (!paused) { paused = true; w.onPause() } }

    fun drop() {
        val w = web ?: return
        web = null; paused = false; shown = null; drawn = false; sender.forget()
        host.removeView(w); w.destroy()
        if (having === this) having = null
    }
}

/** What a tile needs to show the visualiser: the set that's on, why it keeps still, and the page itself. */
private class Live(val item: LibraryItem?, val artist: String, val why: String?, val page: LivePage?, val listed: Boolean, val card: Card)

/** Where a tile's picture stands, for a Home that is one long list. Plain fields, as only the loop in [rememberLive] reads them. */
private class Card { var shows = false; var top = 0f; var movedMs = 0L }

/** The page of one tile, run only while the tile is in view, and dropped when it isn't. */
@Composable
private fun rememberLive(state: BenchState, l: Listening): Live {
    val ctx = LocalContext.current; val lib = l.lib; val item = l.playing?.first; val id = item?.id
    val artist = item?.artist?.ifEmpty { null } ?: item?.let { lib?.artistOf(it.id)?.first }.orEmpty()
    // The files may arrive while it's in view. Null: not looked yet.
    val here by produceState<Pair<String, Boolean>?>(null, lib, id) { while (lib != null && id != null) { value = id to withContext(Dispatchers.IO) { lib.hasVisual(id) }; delay(3000) } }
    val picture = here?.takeIf { it.first == id }?.second
    val why = JumboPlan.whyStill(calm(), state.session?.gaps.let { it?.still == true || gapWatch.still(it) }, FlowTime.fit() != null, lib != null && earAt(lib, l.boot) != null, picture)
    val page = remember(lib, ctx) { lib?.let { LivePage(ctx, it) } }

    val seen by rememberUpdatedState(inView.current); val flight by rememberUpdatedState(inFlight.current); val may by rememberUpdatedState(why == null && picture == true)
    // Where Home is one long list and not cut into screens, nobody says what is in view: the card's own place does.
    val listed = LocalRoom.current == null; val card = remember { Card() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(page, lifecycle) {
        // At once, not with the next frame: there is none once the app is out of sight.
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) page?.drop() }
        lifecycle.addObserver(o)
        onDispose { lifecycle.removeObserver(o); page?.drop() }
    }
    val sound by rememberUpdatedState(state.session?.gaps)
    if (page != null && lib != null) LaunchedEffect(page, lifecycle, listed) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val gate = JumboPlan.LiveGate()
            while (true) {
                when (gate.step(SystemClock.elapsedRealtime(), seen() && (!listed || card.shows), flight() || listed && SystemClock.elapsedRealtime() - card.movedMs < 150, may)) {
                    JumboPlan.Page.NONE -> { page.drop(); gapWatch.away(); delay(100) }
                    JumboPlan.Page.PAUSED -> { page.pause(); delay(50) }
                    JumboPlan.Page.RUNNING -> withFrameNanos { sound?.let { g -> gapWatch.beside(g, g.count) }; val boot = Session.nowBoot(); earAt(lib, boot)?.let { (at, s) -> if (at.id == here?.first) page.run(at, s, boot) } }
                }
            }
        }
    }
    return Live(item, artist, why, page, listed, card)
}

/** The page with the set's photo over it until it has drawn. [over] lies on top of both, so that the page itself gets no touch. */
@Composable
private fun LiveBox(live: Live, lib: LibraryStore?, modifier: Modifier, over: Modifier) {
    val card = live.card; val page = live.page; val item = live.item
    BoxWithConstraints(modifier.then(if (!live.listed) Modifier else Modifier.onGloballyPositioned {
        val at = it.positionInWindow().y; if (at != card.top) { card.top = at; card.movedMs = SystemClock.elapsedRealtime() }
        card.shows = it.boundsInWindow().height > it.size.height / 3f
    })) {
        val shape = maxWidth / maxHeight
        if (page != null) key(page) { AndroidView({ page.host }, Modifier.fillMaxSize()) }
        val photo by animateFloatAsState(if (page?.drawn == true) 0f else 1f, tween(400), label = "photo")
        if (photo > 0f) Box(Modifier.fillMaxSize().alpha(photo).background(GROUND)) { JumboPhoto(lib, item, live.artist.ifEmpty { item?.title ?: "" }, shape) }
        Box(Modifier.fillMaxSize().then(over))
    }
}

/** The visualiser from edge to edge while somebody looks at it, and the set's photo with the reason where it has to keep still. [open]: the whole visualiser. */
@Composable
internal fun JumboLive(state: BenchState, l: Listening, open: () -> Unit) {
    val live = rememberLive(state, l); val item = live.item; val artist = live.artist
    Jumbo("Live picture", item?.let { setName(it.title, artist) }?.ifEmpty { null } ?: "Nothing on yet", artist, open, "open the visualiser", foot = { FootText(live.why ?: "Tap for the whole visualiser") }) {
        // A tap opens the visualiser, a swipe is Home's. The words above say the same to a screen reader.
        LiveBox(live, l.lib, Modifier.fillMaxSize(), Modifier.background(Brush.verticalGradient(0f to Color(0xB805070A), 0.24f to Color(0x4D05070A), 0.42f to Color.Transparent, 0.72f to Color(0x6605070A), 1f to GROUND)).pointerInput(open) { detectTapGestures { open() } })
    }
}

/** "Enter the set": the bar with the set's sounds going by, which opens into the visualiser (user, 1 Jan 2027: it stood on the player, which was too crowded, and here was a window). */
@Composable
internal fun JumboEnter(l: Listening, seam: SeamState, open: () -> Unit) {
    val item = l.playing?.first; val artist = item?.artist?.ifEmpty { null } ?: item?.let { l.lib?.artistOf(it.id)?.first }.orEmpty()
    Jumbo("Enter the set", item?.let { setName(it.title, artist) }?.ifEmpty { null } ?: "Nothing on yet", artist, null, "",
        foot = { FootText(if (seam.nodes != null) "Tap the bar to go in" else if (item != null) "The bar comes once this set’s sounds are on the phone" else "The bar comes once a set is on") }) { c ->
        Box(Modifier.fillMaxSize().padding(start = c.start, top = c.top, end = c.end, bottom = c.bottom), Alignment.Center) {
            // Elsewhere the way in leads to this screen; from here it's the visualiser itself.
            CompositionLocalProvider(LocalEnterTile provides null) { LiveSeam(seam, l.lib, open) }
        }
    }
}
