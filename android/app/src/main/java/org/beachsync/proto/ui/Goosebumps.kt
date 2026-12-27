package org.beachsync.proto.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.webkit.WebView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import org.beachsync.proto.BuildConfig
import org.beachsync.proto.FlowTime
import org.beachsync.proto.GOOSE_CAP
import org.beachsync.proto.GooseRow
import org.beachsync.proto.LibraryStore
import org.beachsync.proto.SeenRun
import org.beachsync.proto.Session
import org.beachsync.proto.VizMap
import org.beachsync.proto.gooseTrim
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Goosebumps (hand-off 94, BL-168): one small circle over the visualiser, tapped when a moment gets you. Off until it's switched on, behind Test features.
 * The button is the app's own, over the page, so the visualiser's files are as they were; what was on screen is asked of the page at the tap. It never
 * prompts, blinks or counts. The rows go to goosebumps.csv in the app's files and nowhere else. UI thread and one background thread; never the audio thread.
 */

/** The switch, and the file. All file work is on one background thread, in the order it was asked for. */
object Goosebumps {
    private const val TAG = "Goosebumps"
    var on by mutableStateOf(false)
        private set
    private val io = Executors.newSingleThreadExecutor { r -> Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "goosebumps").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private var map: Pair<String, VizMap?>? = null   // the last set's, on the io thread

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("visualiser", Context.MODE_PRIVATE)
    fun load(ctx: Context) { on = prefs(ctx).getBoolean("goosebumps", false) }
    fun turn(ctx: Context, to: Boolean) { on = to; prefs(ctx).edit().putBoolean("goosebumps", to).apply() }
    /** True once, the first time it's asked: "Noted. Only on this phone." is said once. */
    internal fun firstTime(ctx: Context) = !prefs(ctx).getBoolean("goosebumpsTold", false) && true.also { prefs(ctx).edit().putBoolean("goosebumpsTold", true).apply() }

    fun file(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "goosebumps.csv")
    /** The pictures for Your moments, drawn from the rows, and the copy to share. Android may clear it at any time. */
    fun pictures(ctx: Context) = File(ctx.cacheDir, "goosebumps")
    internal fun picture(ctx: Context, r: GooseRow) = File(pictures(ctx), "${r.wallMs}.jpg")

    private fun later(what: String, work: () -> Unit) = io.execute { try { work() } catch (e: Exception) { Log.w(TAG, "$what: $e") } }
    private fun save(f: File, lines: List<String>) {
        val temp = File(f.path + ".tmp")
        temp.writeText(lines.joinToString("\n", postfix = "\n"))
        if (!temp.renameTo(f)) temp.delete()
    }

    fun write(ctx: Context, lib: LibraryStore, row: GooseRow) = later("write") {
        if (map?.first != row.setId) map = row.setId to lib.visFile(row.setId, "viz").takeIf { it.exists() }?.readBytes()?.let { VizMap.parse(it) ?: run { android.util.Log.w("Brocast", "this set's .viz can't be read"); null } }
        row.place = map?.second?.at(row.setMs)
        val f = file(ctx)
        if (f.length() == 0L) f.writeText(GooseRow.HEADER + "\n")
        f.appendText(row.csv() + "\n")
        if (f.length() > GOOSE_CAP) save(f, gooseTrim(f.readLines()))
    }

    /** Every tap, oldest first, given on the main thread. */
    fun taps(ctx: Context, then: (List<GooseRow>) -> Unit) = io.execute {
        val rows = runCatching { file(ctx).takeIf { it.exists() }?.useLines { l -> l.mapNotNull { GooseRow.parse(it) }.filter { it.kind == "tap" }.toList() } }.getOrNull() ?: emptyList()
        main.post { then(rows) }
    }

    fun remove(ctx: Context, r: GooseRow) = later("remove") {
        save(file(ctx), file(ctx).readLines().filterNot { l -> GooseRow.parse(l)?.let { it.kind == "tap" && it.wallMs == r.wallMs } == true })
        picture(ctx, r).delete()
    }

    /** The whole log goes, the stretches of watching with it, and every picture. */
    fun removeAll(ctx: Context) = later("remove all") { file(ctx).delete(); pictures(ctx).deleteRecursively() }

    /** goosebumps.zip: the log and the pictures, in the cache, for the share sheet. */
    fun copy(ctx: Context, then: (File?) -> Unit) = io.execute {
        val zip = runCatching {
            val out = File(pictures(ctx).apply { mkdirs() }, "goosebumps.zip")
            java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { z ->
                (listOf(file(ctx)) + (pictures(ctx).listFiles { f -> f.extension == "jpg" }?.sorted() ?: emptyList())).filter { it.exists() }.forEach { f ->
                    z.putNextEntry(java.util.zip.ZipEntry(f.name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
                }
            }
            out
        }.onFailure { Log.w(TAG, "copy: $it") }.getOrNull()
        main.post { then(zip) }
    }
}

/**
 * Put into the visualiser's page by the app once the page is ready, called with whether the button is on. It watches from outside: the saved settings as they
 * change, the scene's name, hand moves of the camera and the settings sheet, and adds the switch and "Your moments" to that sheet's Display group.
 * `__goose()` gives what a row needs. A page that has `momentState()` (docs/engine-api.md §10) says what Auto is doing, over what's read here.
 */
internal val GOOSE_PROBE = """
(function (on) {
  if (window.__goose) return;
  var K = 'brocast.vis.settings', moves = -1, log = [], app = window.Brocast;
  var el = function (id) { return document.getElementById(id); }, now = function () { return performance.now(); };
  var read = function () { try { return JSON.parse(localStorage.getItem(K)) || {}; } catch (e) { return {}; } };
  var flat = function (o) { var r = {}; for (var g in o) for (var k in o[g]) r[g + '.' + k] = o[g][k]; return r; };
  var was = flat(read());
  var note = function (k, v) {
    var t = now(), last = log[log.length - 1];
    if (last && last[1] === k) { last[0] = t; last[2] = v; } else log.push([t, k, v]);
    while (log.length > 60 || (log.length && t - log[0][0] > 10000)) log.shift();
  };
  var put = Storage.prototype.setItem;
  Storage.prototype.setItem = function (k, v) {
    put.call(this, k, v);
    if (k !== K) return;
    var n = flat(read());
    for (var i in n) if (n[i] !== was[i]) note(i, n[i]);
    was = n;
  };
  var scene = function () { var e = el('look'); return e ? e.textContent : ''; };
  if (el('look')) new MutationObserver(function () { note('scene', scene()); }).observe(el('look'), { childList: true, characterData: true, subtree: true });
  var c = el('c'), far = 0;
  if (c) {
    c.addEventListener('pointerdown', function () { far = 0; });
    c.addEventListener('pointermove', function (e) { if (!e.buttons) return; far += Math.abs(e.movementX) + Math.abs(e.movementY); if (far > 12) moves = now(); });
    c.addEventListener('wheel', function () { moves = now(); }, { passive: true });
  }
  var panel = el('setPanel');
  if (panel) {
    var tell = function () { app.sheet(!panel.hidden); };
    new MutationObserver(tell).observe(panel, { attributes: true, attributeFilter: ['hidden'] });
    tell();
    var body = panel.querySelector('.sBody'), at = null;
    if (body) {
      var heads = body.querySelectorAll('.sGroup');
      for (var i = 0; i < heads.length - 1; i++) if (/^\s*Display/.test(heads[i].textContent)) at = heads[i + 1];
      var row = function (text, role) {
        var d = document.createElement('div'), b = document.createElement('button'), s = document.createElement('span');
        d.className = 'sRow s-on'; b.type = 'button'; s.textContent = text; b.append(s, document.createElement(role ? 'i' : 'b')); d.append(b); body.insertBefore(d, at);
        if (role) b.setAttribute('role', role); else b.lastChild.textContent = '\u203a';
        return b;
      };
      var sw = row('Goosebumps: a circle to tap when a moment gets you. Only on this phone.', 'switch');
      sw.setAttribute('aria-checked', String(on));
      sw.addEventListener('click', function () { on = !on; sw.setAttribute('aria-checked', String(on)); app.goosebumps(on); });
      row('Your moments').addEventListener('click', function () { app.moments(); });
    }
  }
  window.__goose = function () {
    var t = now(), cfg = read(), m = cfg.motion || {}, q = {}, more = {};
    try { q = window.visQuality ? visQuality() : {}; } catch (e) { }
    try { more = window.momentState ? momentState() : {}; } catch (e) { }
    return Object.assign({
      scene: scene(), auto: false, cfg: cfg, tier: q.tier || '', size: innerWidth + 'x' + innerHeight,
      changes: log.filter(function (x) { return t - x[0] <= 10000; }).map(function (x) { return [Math.round((x[0] - t) / 100) / 10, x[1], x[2]]; }),
      touched: moves < 0 ? '' : String(Math.round((t - moves) / 100) / 10),
      still: !!m.noflash || m.reduced === 'on' || (m.reduced !== 'off' && matchMedia('(prefers-reduced-motion: reduce)').matches)
    }, more);
  };
})"""

/** One visit to the visualiser: the tap that is still in its 3 s, and the stretch of watching. Main thread only. */
internal class GooseTaps(private val ctx: Context, private val lib: LibraryStore, private val page: () -> WebView?, private val output: () -> String) {
    var lit by mutableStateOf(false)
        private set
    /** Counts the taps, so the hairs stand once for each. */
    var stood by mutableIntStateOf(0)
        private set
    var said by mutableStateOf("")
        private set
    var hint by mutableStateOf(false)
        private set
    /** The page's own Reduce motion or No flashing. */
    var still by mutableStateOf(false)
        private set
    var front = true
    private val main = Handler(Looper.getMainLooper())
    private val settle = Runnable { finish() }
    private var tap: GooseRow? = null
    private val run = SeenRun()
    private var opened = 0
    private var seen: GooseRow? = null

    private fun row(kind: String, setId: String, ms: Long, boot: Long): GooseRow {
        val fit = FlowTime.fit()
        // The kind of output only: a Bluetooth name is often its owner's.
        val r = GooseRow(kind, System.currentTimeMillis(), fit?.utcAt(boot) ?: 0L, setId, ms, output = output().substringBefore(" \""),
            pmMs = fit?.let { "%.1f".format(java.util.Locale.ROOT, it.errAt(boot) / 1e6) } ?: "", app = BuildConfig.VERSION_NAME)
        page()?.evaluateJavascript("window.__goose?__goose():null") { s ->
            val o = runCatching { JSONObject(s) }.getOrNull() ?: return@evaluateJavascript
            r.scene = o.optString("scene"); r.auto = o.optBoolean("auto"); r.cfg = o.optJSONObject("cfg")?.toString() ?: ""; r.tier = o.optString("tier"); r.size = o.optString("size")
            if (kind == "tap") { r.cfg10s = o.optJSONArray("changes")?.toString() ?: ""; r.touched = o.optString("touched") }
            still = o.optBoolean("still")
        }
        return r
    }

    /** On touch down. A second one within 3 s takes it back. True if it was noted or taken back. */
    fun press(): Boolean {
        if (lit) { main.removeCallbacks(settle); tap = null; lit = false; hint = false; said = "Taken back."; return true }
        val boot = Session.nowBoot()
        val (item, s) = earAt(lib, boot) ?: return false
        tap = row("tap", item.id, (s * 1000).toLong(), boot)
        lit = true; stood++; hint = Goosebumps.firstTime(ctx); said = "Noted. Tap again to take it back."
        main.postDelayed(settle, 3000)
        return true
    }

    private fun finish() {
        main.removeCallbacks(settle)
        tap?.let { Goosebumps.write(ctx, lib, it) }
        tap = null; lit = false; hint = false; said = ""
    }

    /** Once a second and at each change: is the button on screen with music? */
    fun step(shown: Boolean) {
        val boot = Session.nowBoot()
        val at = earAt(lib, boot)
        val ms = ((at?.second ?: 0.0) * 1000).toLong()
        run.step(shown && front, at?.first?.id, ms, boot)?.let { s -> seen?.let { it.toMs = s.toMs; Goosebumps.write(ctx, lib, it) } }
        if (run.opened != opened) { opened = run.opened; seen = at?.let { row("seen", it.first.id, ms, boot) } }
    }

    /** The visualiser went, or the app did: keep what there is. */
    fun close() { finish(); step(false) }
}

private val GLASS = Color(0xFF04060B)
private val PALE = Color(0xFFECEFF2)
private val INK = Color(0xFF0A0C0F)
private const val HAIRS = 38

/** The circle, over the whole window (hand-off 94 §1, §2). [controls]: the page's controls are showing. */
@Composable
internal fun GooseLayer(taps: GooseTaps, shown: Boolean, controls: Boolean, safe: SafeArea) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(shown) { taps.step(shown); while (shown) { delay(1000); taps.step(true) } }
    DisposableEffect(taps, lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START) taps.front = true
            else if (e == Lifecycle.Event.ON_STOP) { taps.front = false; taps.close() }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); taps.close() }
    }
    if (!shown) return
    val still = taps.still || ScreenPrefs.noFlashing || remember { reducedMotion(ctx) }
    // Read only while drawing, so a frame of the hairs redraws the circle and nothing else.
    val age = remember { mutableFloatStateOf(GONE_MS) }
    LaunchedEffect(taps.stood) {
        if (taps.stood == 0) return@LaunchedEffect
        val from = withFrameMillis { it }
        do { withFrameMillis { age.floatValue = (it - from).toFloat() } } while (age.floatValue < GONE_MS)
    }
    val tick = { if (taps.press()) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK) }
    val a = chromeAlpha(controls)
    val lit = taps.lit
    val station = StationColour.accent
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val up = if (maxHeight >= maxWidth) minOf(264.dp, maxHeight - 60.dp) else maxHeight * 0.45f
        Box(
            Modifier.align(AbsoluteAlignment.BottomRight).absolutePadding(right = (safe.right + 10).dp, bottom = (up - 28.dp).coerceAtLeast(0.dp)).size(56.dp)
                .pointerInput(taps) { awaitEachGesture { awaitFirstDown().consume(); tick(); waitForUpOrCancellation()?.consume() } }
                .semantics { role = Role.Button; contentDescription = "Goosebumps"; onClick { tick(); true } },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val r = 22.dp.toPx()
                fun between(hidden: Float, showing: Float) = hidden + (showing - hidden) * a
                drawCircle(if (lit) station else GLASS.copy(alpha = between(0.25f, 0.55f)), r)
                drawCircle(if (lit) station else PALE.copy(alpha = between(0.34f, 0.80f)), r - 0.6.dp.toPx(), style = Stroke(1.2.dp.toPx()))
                val dot = if (lit) INK else PALE.copy(alpha = between(0.5f, 1f))
                val gap = (if (lit) 5.4f else 6f).dp.toPx(); val size = (if (lit) 2.2f else 1.6f).dp.toPx()
                for ((dx, dy) in SKIN) drawCircle(dot, size, center + Offset(dx * gap, dy * gap * 0.87f))
                if (lit && !still) hairs(age.floatValue, station)
            }
        }
        if (taps.hint) BasicText(
            "Noted. Only on this phone.",
            Modifier.align(AbsoluteAlignment.BottomRight).absolutePadding(right = (safe.right + 72).dp, bottom = (up - 18.dp).coerceAtLeast(0.dp))
                .background(GLASS.copy(alpha = 0.55f), RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
            Tokens.Text.small.style(PALE),
        )
        if (taps.said.isNotEmpty()) Box(Modifier.align(Alignment.BottomStart).size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = taps.said })
    }
}

/** Seven dots, 2-3-2, like skin: across and down, in gaps. */
private val SKIN = listOf(-0.5f to -1f, 0.5f to -1f, -1f to 0f, 0f to 0f, 1f to 0f, -0.5f to 1f, 0.5f to 1f)
private const val GONE_MS = 900f

/** Short hairs all leaning the same way: up in 270 ms, held, gone by 900 ms, and no more than 17 dp past the circle. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.hairs(ms: Float, colour: Color) {
    if (ms >= GONE_MS) return
    val rise = (ms / 270f).coerceAtMost(1f).let { 1f - (1f - it) * (1f - it) }
    val fall = ((ms - 620f) / 280f).coerceIn(0f, 1f)
    val g = rise * (1f - fall)
    val path = Path()
    for (i in 0 until HAIRS) {
        val at = (i * 2 * PI / HAIRS).toFloat()
        val long = 0.8f + 0.2f * ((i * 7) % 5) / 4f                      // not all one length, and the same each time
        val root = 24.5.dp.toPx(); val tip = root + 14.5.dp.toPx() * long * g
        val lean = 0.36f + 0.5f * (1f - g)                               // lying down, then up
        fun p(radius: Float, angle: Float) = Offset(center.x + radius * cos(angle), center.y + radius * sin(angle))
        val a = p(root, at); val b = p(root + (tip - root) * 0.62f, at + lean * 0.3f); val c = p(tip, at + lean)
        path.moveTo(a.x, a.y); path.quadraticTo(b.x, b.y, c.x, c.y)
    }
    drawPath(path, colour.copy(alpha = 1f - fall * fall), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
}
