package org.beachsync.proto

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import org.beachsync.proto.ui.Ink
import org.beachsync.proto.ui.LockedPage
import org.beachsync.proto.ui.PocketGuard
import org.beachsync.proto.ui.ReactPrefs
import org.beachsync.proto.ui.ScreenPrefs
import org.beachsync.proto.ui.StationColour
import org.beachsync.proto.ui.earAt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A set as the dial draws it: [heights] round the ring (null: not known) and its [parts]. */
class LockSet(val id: String, val heights: FloatArray?, val parts: List<SetPart>)
class LockPeer(val near: Boolean, val station: Boolean, val country: String?, val sends: Boolean, val gets: Boolean)

/** Everything on the page at one moment. Made on the look thread and never changed. */
class LockLook(
    val clock: String, val zoneSeconds: Int, val tint: Color, val battery: Int, val sync: SyncState, val syncLook: SyncLook, val figure: String,
    val title: String, val artist: String, val country: String?, val setMs: Long, val totalMs: Long, val quiet: Boolean,
    val source: String, val satellites: Boolean?, val sats: List<Sat>, val leads: Boolean, val gaps: String, val output: String,
    val phones: Int, val station: Boolean, val peers: List<LockPeer>, val rates: String, val cameFrom: String, val reactions: IntArray?,
    val nextAt: String, val nextTitle: String, val nextLine: String, val keptLine: String, val arcs: List<DayArc>, val still: Boolean,
)

/**
 * Brocast while the phone is locked (user, 26 Dec 2026; docs/locked.md): a page over the lock screen, without unlocking. Android's player there opens it, and
 * it's ready by itself when the phone locks with Brocast on screen. It can make the phone quiet, stop, react and turn satellites on or off; nothing on it is
 * private or changes a setting.
 *
 * The sound comes first. The figures are gathered once a second on a background thread at the lowest priority, the set's file is read a little after the first
 * picture and kept, nothing is drawn every frame (but for the Time dial's short bursts of colour, `ui/ClockFlood.kt`), and it all stops when the screen goes off. If the sound has a gap while the page is up, it moves no more
 * ([SoundGaps.still]), and each visit is noted in the event log with what it did to the sound. The audio thread is only ever read from.
 */
class LockedActivity : ComponentActivity() {
    private val main = Handler(Looper.getMainLooper())
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private var look by mutableStateOf<LockLook?>(null)
    private var set by mutableStateOf<LockSet?>(last)
    private var awake by mutableStateOf(false)
    private var looker: Looker? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        ScreenPrefs.load(this); ReactPrefs.load(this)
        registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_PRESENT), RECEIVER_NOT_EXPORTED)
        // Empty while the screen is off: the picture is made when somebody looks.
        org.beachsync.proto.ui.SharedStates.ready()
        setContent { org.beachsync.proto.ui.NameTagHost { if (awake) look?.let { LockedPage(it, set?.takeIf { s -> s.id == playing }, ::quiet, ::stop, { SessionService.satellites(this) }, ::openBrocast) } } }
    }

    /** Unlocked while the page is up: whatever was on screen before is under it. */
    private val unlocked = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { finish() } }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }

    override fun onStart() { super.onStart(); wake() }

    /** Somebody looks at it. Called again on resume, for a phone that woke without a new start. */
    private fun wake() {
        if (looker != null || isFinishing) return
        val s = MainActivity.session
        if (s == null || s.s.silent) { finish(); return }
        if (!getSystemService(PowerManager::class.java).isInteractive) return   // got ready as the phone locked: the rest when it's woken
        if (!keyguard.isKeyguardLocked) { if (!intent.getBooleanExtra(BY_ITSELF, false)) brocast(); finish(); return }
        s.gaps.pageOpens()
        looker = Looker(s).also { it.begin() }
        awake = true
    }

    override fun onStop() {
        super.onStop()
        awake = false
        looker?.end(); looker = null
    }

    override fun onResume() {
        super.onResume()
        wake()
        PocketGuard.resumedAt = SystemClock.uptimeMillis()
        getSystemService(SensorManager::class.java).let { m -> m.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { m.registerListener(pocket, it, SensorManager.SENSOR_DELAY_NORMAL) } }
    }

    override fun onPause() {
        getSystemService(SensorManager::class.java).unregisterListener(pocket)
        PocketGuard.covered = false
        super.onPause()
    }

    override fun onDestroy() { runCatching { unregisterReceiver(unlocked) }; super.onDestroy() }

    private val pocket = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) { PocketGuard.covered = e.values[0] < e.sensor.maximumRange.coerceAtMost(5f) }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    private fun quiet() { MainActivity.session?.let { it.makeQuiet(!it.quiet); looker?.now() } }
    private fun stop() { SessionService.stop(this); finish() }
    private fun openBrocast() = keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() { override fun onDismissSucceeded() { brocast(); finish() } })
    private fun brocast() = startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))

    private var playing by mutableStateOf("")   // the set the look is about

    /** Gathers the page's figures once a second, for as long as somebody can see them. */
    private inner class Looker(private val s: Session) {
        private val thread = HandlerThread("locked", Process.THREAD_PRIORITY_LOWEST).apply { start() }
        private val h = Handler(thread.looper)
        private val opened = SystemClock.elapsedRealtime()
        @Volatile private var over = false
        @Volatile private var firstMs = -1L
        private var jitter = Double.NaN
        private var tick = 0
        private var battery = -1
        private var output = ""
        private var here = emptySet<String>()
        private var next = emptyList<UpNext>()
        private var nextFor: String? = null
        private var sets = emptyList<LibraryItem>()
        private val zone = ZoneId.systemDefault()
        private val hhmm = DateTimeFormatter.ofPattern("HH:mm")

        fun begin() { h.post(::run) }
        fun now() { h.post { if (!over) runCatching { show() } } }
        fun end() {
            over = true; h.removeCallbacksAndMessages(null); thread.quitSafely()
            val during = s.gaps.pageCloses()
            if (firstMs >= 0 && MainActivity.session === s) s.logLockPage((SystemClock.elapsedRealtime() - opened) / 1000, during, jitter, firstMs)
        }

        private fun run() {
            if (over) return
            if (MainActivity.session !== s) { main.post { finish() }; return }
            try { show() } catch (e: Exception) { Log.w("LockedActivity", "look: $e") }
            tick++
            if (!over) h.postDelayed(::run, 1000L - System.currentTimeMillis() % 1000L + 5)   // with the clock's minute and the countdown's second
        }

        private fun show() {
            val boot = Session.nowBoot()
            s.play.stampDevUs.let { if (!it.isNaN() && !(it <= jitter)) jitter = it }
            if (tick % 30 == 0) battery = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (tick % 10 == 0) output = s.outputName()
            val l = make(boot)
            val id = item?.id ?: ""
            main.post { if (!over) { playing = id; look = l; if (firstMs < 0) firstMs = SystemClock.elapsedRealtime() - opened } }
            // The set's file is half a megabyte: read once the page is up, and kept for the next visit.
            if (id.isNotEmpty() && last?.id != id && tick >= 1) read(id, l.totalMs)?.let { r -> last = r; main.post { set = r } }
        }
        private var item: LibraryItem? = null

        private fun read(id: String, totalMs: Long): LockSet? {
            val f = LibraryStore.existing()?.visFile(id, "viz") ?: return null
            if (f.length() == 0L) return null   // no visual here yet: an even ring
            val map = runCatching { VizMap.parse(f.readBytes()) }.getOrNull() ?: return LockSet(id, null, emptyList())
            return LockSet(id, map.ring(totalMs / 1000.0), map.parts())
        }

        private fun make(boot: Long): LockLook {
            val lib = LibraryStore.existing()
            val fit = FlowTime.fit()
            val utc = fit?.utcAt(boot) ?: (System.currentTimeMillis() * 1_000_000L)
            val wall = utc / 1_000_000L
            fun clock(ms: Long) = hhmm.format(Instant.ofEpochMilli(ms).atZone(zone))
            val shown = lib?.let { shownAt(it.editions, it.dMs, utc) }
            val ear = lib?.let { earAt(it, boot) }?.takeIf { it.first.id == shown?.first?.id }
            val i = shown?.first; item = i
            val setMs = ((ear?.second ?: shown?.second?.toDouble() ?: 0.0) * 1000).toLong()
            val totalMs = (i?.seconds ?: 0L) * 1000
            val by = i?.let { lib.artistOf(it.id) }

            val errMs = s.syncErrorNs(boot, if (s.s.lagPlusMinusMs.isNaN()) 0.0 else s.s.lagPlusMinusMs * 1e6) / 1e6
            val mode = FlowTime.shown(boot)
            val state = syncState(fit != null, s.clockCheckFailed, s.stream == null || s.stream.manifest != null, s.gps.active, mode, FlowTime.chosen)
            val sats = if (s.gps.active) s.gps.sats else emptyList()
            val located = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

            val v = PearsEngine.view
            val listeners = v?.listenerPeers.orEmpty()
            // The running order, every 10 s and as a set begins.
            if (lib != null && (tick % 10 == 0 || i?.id != nextFor)) {
                nextFor = i?.id
                next = upNextAt(lib.editions, lib.dMs, utc, 12)
                sets = editionAt(lib.editions, utc - lib.dMs * 1_000_000L)?.items?.distinctBy { it.id }.orEmpty()
                here = sets.filter { lib.file(it.id).exists() }.mapTo(HashSet()) { it.id }
            }
            val n = next.firstOrNull()
            val nextBy = n?.item?.let { it.artist.ifEmpty { lib?.artistOf(it.id)?.first ?: "" } }.orEmpty()
            val elapsed = SystemClock.elapsedRealtime()
            return LockLook(
                clock = clock(wall), zoneSeconds = Instant.ofEpochMilli(wall).atZone(zone).toLocalTime().toSecondOfDay(),
                tint = if (lib == null) Ink.accent else StationColour.at(lib, utc), battery = battery, sync = state, syncLook = lookOf(state, errMs),
                figure = if (errMs.isNaN()) "—" else "±" + fmtMillis(errMs),
                title = i?.title?.ifEmpty { null } ?: org.beachsync.proto.PearsEngine.STATION_NAME, artist = i?.artist?.ifEmpty { null } ?: by?.first ?: "", country = by?.second?.firstOrNull(),
                setMs = setMs, totalMs = totalMs, quiet = s.quiet,
                source = sourceLine(FlowTime.chosen.takeIf { fit != null }, mode, s.gps.active, sats.count { it.used }, sats.size),
                satellites = s.gps.active.takeIf { located }, sats = sats, leads = FlowTime.chosen == Source.GPS && mode != ClockMode.HOLD,
                gaps = gapLine(s.gaps.count, s.gaps.sinceMs, elapsed) { clock(wall - (elapsed - it)) }, output = output,
                phones = listeners.size, station = v?.stations?.isNotEmpty() == true,
                peers = v?.peers.orEmpty().sortedBy { it.key }.sortedByDescending { it.station }.map { LockPeer(it.path == "lan", it.station, it.countryCode, it.toYouKbps > 0, it.fromYouKbps > 0) },
                rates = rateWords(v?.peers?.sumOf { it.toYouKbps } ?: 0, v?.peers?.sumOf { it.fromYouKbps } ?: 0),
                cameFrom = v?.let { cameWords(cameFrom(it.from, PearsEngine.blossom?.bytes ?: 0L))?.trimEnd('.') } ?: "The music plays from this phone",
                reactions = v?.reactCounts,
                nextAt = n?.let { clock(it.heardNs / 1_000_000L) } ?: "—", nextTitle = n?.item?.title.orEmpty(),
                nextLine = n?.let { (if (nextBy.isEmpty()) "At " else "$nextBy, at ") + clock(it.heardNs / 1_000_000L) + " for " + leftText(it.item.seconds * 1000) }.orEmpty(),
                keptLine = if (sets.isEmpty()) "" else if (here.size >= sets.size) (if (sets.size == 1) "The set is on this phone" else "All ${sets.size} sets are on this phone") else "${here.size} of ${sets.size} sets are on this phone",
                arcs = if (i == null || n == null) emptyList() else dayArcs(wall - setMs, next.map { it.heardNs / 1_000_000L to (it.item.id in here) }, i.id in here),
                still = s.gaps.still || getSystemService(PowerManager::class.java).isPowerSaveMode,
            )
        }
    }

    companion object {
        private const val BY_ITSELF = "byItself"
        /** The set read last, so the next look at the same set costs nothing. */
        @Volatile private var last: LockSet? = null
        fun intent(ctx: Context, byItself: Boolean = false): Intent =
            Intent(ctx, LockedActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION).putExtra(BY_ITSELF, byItself)
    }
}
