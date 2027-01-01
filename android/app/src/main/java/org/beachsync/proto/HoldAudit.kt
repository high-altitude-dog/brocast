package org.beachsync.proto

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Hold audit (26 Dec): learns why the holdover clock drifts, across app restarts and phone restarts. An append-only CSV in
 * getExternalFilesDir("holdaudit") (adb-pullable on release builds) logs the events likely to make a held clock diverge, and a CHECK row
 * each time GPS publishes a "best" fit, comparing every predictor of UTC with it just before it replaces the old fit.
 * Measurement only: nothing here changes flowtime or playback. Everything runs on its own low-priority thread; never the audio thread.
 *
 * Row: wall_ms,boot_ns,boot_count,type,detail  (detail is k=v;k=v)
 */
object HoldAudit {
    /** A GPS fit is a reference only if its error bound is at most this (Gold link, leap from the chip, fit settled). */
    const val REF_MAX_ERR_NS = 2_000_000.0
    /** ...and its line has at least this many samples (about 10 s of reports). */
    const val REF_MIN_SAMPLES = 10
    /** One CHECK per GPS session, then at most one every 10 minutes; never two within a minute. */
    const val CHECK_EVERY_NS = 600_000_000_000L
    const val CHECK_MIN_GAP_NS = 60_000_000_000L
    /** Claimed bound of the cross-reboot wall-clock predictor: the reference's own error, plus this, plus [WALL_BOUND_PPM] of its age. */
    const val WALL_BOUND_BASE_NS = 2_000_000.0
    const val WALL_BOUND_PPM = 20e-6
    private const val POLL_MS = 5_000L
    private const val SLOW_EVERY = 12            // polls: 60 s
    private const val RATE_EVERY_NS = 295_000_000_000L   // 5 minutes, less a poll
    private const val WALL_STEP_NS = 10_000_000L  // wall minus boot moving by more than this is a step (wall ms quantise to 1 ms)
    private const val SLEEP_LOG_NS = 30_000_000_000L
    private const val TEMP_STEP_TENTHS = 10       // 1 °C
    private const val MAX_FILE_BYTES = 1_000_000L
    const val FILE = "holdaudit.csv"
    const val OLD_FILE = "holdaudit.1.csv"
    private const val HEADER = "wall_ms,boot_ns,boot_count,type,detail"
    private const val PREFS = "holdaudit"

    @Volatile private var started = false
    private lateinit var app: Context
    private lateinit var handler: Handler
    @Volatile var dir: File? = null
        private set
    @Volatile var bootCount = -1
        private set
    private var out: BufferedWriter? = null     // audit thread only
    private var outBytes = 0L
    @Volatile private var lastCheckBoot = 0L

    // Poll state, audit thread only.
    private var polls = 0
    private var lastWallMinusBoot = Long.MIN_VALUE
    private var lastSleepNs = Long.MIN_VALUE
    private var lastTemp = Int.MIN_VALUE
    private var lastChosen: Source? = null
    private var lastMode: ClockMode? = null
    private var pendingMode: ClockMode? = null
    private var lastVeto = false
    private var lastFew = false
    private var lastSuspect = false
    private var lastHasGps = false
    private var startedActivities = 0           // main thread only

    fun init(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        bootCount = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)
        dir = app.getExternalFilesDir("holdaudit") ?: File(app.filesDir, "holdaudit")
        val t = HandlerThread("holdaudit", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        handler = Handler(t.looper)
        val wall = System.currentTimeMillis(); val boot = Session.nowBoot()
        handler.post { open(); startup(wall, boot) }
        registerDynamic()
        (app as? Application)?.registerActivityLifecycleCallbacks(lifecycle)
        handler.postDelayed(poll, POLL_MS)
    }

    /** Logs one event row. Any thread but the audio thread; the write happens on the audit thread. */
    fun log(type: String, vararg kv: Pair<String, Any?>) {
        if (!started) return
        val wall = System.currentTimeMillis(); val boot = Session.nowBoot()
        handler.post { write(wall, boot, type, fields(*kv)) }
    }

    /** Runs [work] on the audit thread ([HoldLearn] shares it). Any thread but the audio thread. */
    internal fun post(work: (Context) -> Unit) {
        if (!started) return
        handler.post { try { work(app) } catch (_: Exception) { } }
    }

    private fun fields(vararg kv: Pair<String, Any?>) = kv.joinToString(";") { (k, v) -> k + "=" + clean(v) }

    private fun clean(v: Any?): String = when (v) {
        null -> ""
        is Double -> if (v.isNaN()) "" else String.format(Locale.US, "%.3f", v)
        else -> v.toString().replace(Regex("[,;=\\n\\r]"), "_")
    }

    // ---- File ----

    private fun open() {
        val d = dir ?: return
        try {
            d.mkdirs()
            val f = File(d, FILE)
            val fresh = !f.exists() || f.length() == 0L
            out = BufferedWriter(FileWriter(f, true))
            outBytes = f.length()
            if (fresh) { out?.write(HEADER); out?.newLine(); out?.flush(); outBytes += HEADER.length + 1 }
        } catch (_: Exception) { out = null }
    }

    private fun write(wall: Long, boot: Long, type: String, detail: String) {
        val w = out ?: return
        val line = "$wall,$boot,$bootCount,$type,$detail"
        try {
            w.write(line); w.newLine(); w.flush()
            outBytes += line.length + 1
            if (outBytes > MAX_FILE_BYTES) rotate()
        } catch (_: Exception) { }
    }

    private fun rotate() {
        val d = dir ?: return
        try { out?.close() } catch (_: Exception) { }
        out = null
        val old = File(d, OLD_FILE)
        old.delete()
        File(d, FILE).renameTo(old)
        open()
    }

    /** Deletes both files (the cross-reboot anchor is kept). Blocks the caller until done: call off the main thread. */
    fun clearBlocking() {
        if (!started) return
        val done = CountDownLatch(1)
        handler.post {
            try { out?.close() } catch (_: Exception) { }
            out = null
            dir?.let { File(it, FILE).delete(); File(it, OLD_FILE).delete() }
            open()
            write(System.currentTimeMillis(), Session.nowBoot(), "CLEARED", "")
            done.countDown()
        }
        done.await(2, TimeUnit.SECONDS)
    }

    // ---- Start-up: process start, reboot ----

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun startup(wall: Long, boot: Long) {
        val p = prefs()
        val lastBc = p.getInt("alive.bc", Int.MIN_VALUE)
        val lastWall = p.getLong("alive.wall", 0L)
        val lastDelta = p.getLong("alive.delta", Long.MIN_VALUE)
        val delta = wall * 1_000_000L - boot
        val autoTime = Settings.Global.getInt(app.contentResolver, Settings.Global.AUTO_TIME, -1)
        val autoZone = Settings.Global.getInt(app.contentResolver, Settings.Global.AUTO_TIME_ZONE, -1)
        if (lastBc != Int.MIN_VALUE && lastBc != bootCount) {
            // Wall gap since the last sign of life, and how much of it the phone was off (boot clock restarted at 0 at power-on).
            val gapS = if (lastWall > 0) (wall - lastWall) / 1000.0 else Double.NaN
            write(wall, boot, "REBOOT", fields("from" to lastBc, "to" to bootCount, "gap_s" to gapS, "up_s" to boot / 1e9,
                "off_s" to (if (gapS.isNaN()) Double.NaN else gapS - boot / 1e9)))
        }
        val sameBoot = lastBc == bootCount
        write(wall, boot, "PROCESS_START", fields("same_boot" to sameBoot,
            "since_alive_s" to (if (lastWall > 0) (wall - lastWall) / 1000.0 else Double.NaN),
            // Same boot: wall minus boot moved while the app wasn't running (a step it couldn't see).
            "wall_moved_ms" to (if (sameBoot && lastDelta != Long.MIN_VALUE) (delta - lastDelta) / 1e6 else Double.NaN),
            "auto_time" to autoTime, "auto_zone" to autoZone, "tz" to java.util.TimeZone.getDefault().id,
            "sdk" to Build.VERSION.SDK_INT, "model" to Build.MODEL))
        lastWallMinusBoot = delta
        lastSleepNs = sleepNs()
        saveAlive(wall, delta)
    }

    private fun saveAlive(wall: Long, delta: Long) {
        prefs().edit().putInt("alive.bc", bootCount).putLong("alive.wall", wall).putLong("alive.delta", delta).apply()
    }

    private fun sleepNs() = (SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()) * 1_000_000L

    // ---- Poll: wall steps, deep sleep, FlowTime state, temperature ----

    private val poll = object : Runnable {
        override fun run() {
            try { pollOnce() } catch (_: Exception) { }
            handler.postDelayed(this, POLL_MS)
        }
    }

    private fun pollOnce() {
        val wall = System.currentTimeMillis(); val boot = Session.nowBoot()
        val delta = wall * 1_000_000L - boot
        if (lastWallMinusBoot != Long.MIN_VALUE && abs(delta - lastWallMinusBoot) > WALL_STEP_NS)
            write(wall, boot, "TIME_STEP", fields("step_ms" to (delta - lastWallMinusBoot) / 1e6, "how" to "poll"))
        lastWallMinusBoot = delta
        val s = sleepNs()
        if (lastSleepNs != Long.MIN_VALUE && s - lastSleepNs >= SLEEP_LOG_NS) write(wall, boot, "SLEEP", fields("s" to (s - lastSleepNs) / 1e9))
        lastSleepNs = s

        val chosen = FlowTime.chosen
        if (chosen != lastChosen) { write(wall, boot, "SOURCE", fields("from" to lastChosen, "to" to chosen)); lastChosen = chosen }
        // Mode changes must hold for two polls, so a flickering indoor fix (GPS <-> HOLD) doesn't flood the log.
        val mode = FlowTime.mode(boot)
        if (mode != lastMode) {
            if (mode == pendingMode) {
                write(wall, boot, "MODE", fields("from" to lastMode, "to" to mode, "err_ms" to (FlowTime.fit()?.errAt(boot)?.div(1e6) ?: Double.NaN)))
                lastMode = mode; pendingMode = null
            } else pendingMode = mode
        } else pendingMode = null
        val veto = FlowTime.gpsVetoed
        if (veto != lastVeto) { write(wall, boot, "VETO", fields("on" to veto)); lastVeto = veto }
        val g = FlowTime.gps
        val few = g != null && g === FlowTime.gpsFewSat
        if (few != lastFew) { write(wall, boot, "FEWSAT", fields("on" to few, "err_ms" to (g?.errAt(boot)?.div(1e6) ?: Double.NaN))); lastFew = few }
        val sus = g != null && g === FlowTime.gpsSuspect
        if (sus != lastSuspect) { write(wall, boot, "SUSPECT", fields("on" to sus)); lastSuspect = sus }
        if ((g != null) != lastHasGps) { write(wall, boot, if (g != null) "GPS_FIT" else "GPS_FIT_GONE", ""); lastHasGps = g != null }

        HoldLearn.poll(app, boot)

        if (++polls % SLOW_EVERY == 0) {
            val b = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
            val t = b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            if (t != Int.MIN_VALUE && (lastTemp == Int.MIN_VALUE || abs(t - lastTemp) >= TEMP_STEP_TENTHS)) {
                write(wall, boot, "TEMP", fields("c" to t / 10.0, "from" to (if (lastTemp == Int.MIN_VALUE) Double.NaN else lastTemp / 10.0),
                    "plugged" to (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1)))
                lastTemp = t
            }
            HoldLearn.temp(app, boot, t)
            HoldLearn.osTime(app)
            rate(wall, boot, if (few || sus || veto) null else g, t, b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1)
            saveAlive(wall, delta)
        }
    }

    private var rateBoot = 0L
    private var rateOff = 0L
    private var rateSleep = 0L

    /**
     * BL-127: how fast the boot clock is running, every 5 minutes while GPS is good, with what may move it: the battery's temperature, the charger, the
     * screen, battery saver, Android's heat level and how much of the time the phone slept. Two readings of the fit, 5 minutes apart: the fit is good to
     * about a microsecond, so the rate is good to about 0.01 ppm. A phone whose GPS stamps aren't real never gets here: its bound is above [REF_MAX_ERR_NS].
     */
    private fun rate(wall: Long, boot: Long, g: ClockFit?, tenths: Int, plugged: Int) {
        if (g == null || g === FlowTime.gpsRestored || !FlowTime.gpsLive(boot) || g.errAt(boot) > REF_MAX_ERR_NS) return
        val off = g.utcAt(boot) - boot
        val over = boot - rateBoot
        val slept = sleepNs()
        if (rateBoot != 0L && over < RATE_EVERY_NS) return
        if (rateBoot != 0L && over <= 4 * RATE_EVERY_NS) {
            val ppm = (off - rateOff).toDouble() / over * 1e6
            val pm = app.getSystemService(PowerManager::class.java)
            if (abs(ppm) < 100) write(wall, boot, "RATE", fields("ppm" to ppm, "over_s" to over / 1_000_000_000L, "c" to (if (tenths == Int.MIN_VALUE) Double.NaN else tenths / 10.0),
                "plugged" to plugged, "screen" to pm?.isInteractive, "saver" to pm?.isPowerSaveMode, "heat" to pm?.currentThermalStatus, "slept_s" to (slept - rateSleep) / 1_000_000_000L))
        }
        rateBoot = boot; rateOff = off; rateSleep = slept
    }

    /** TIME_SET / TIMEZONE_CHANGED / BOOT_COMPLETED, from the manifest receiver. */
    internal fun onManifestBroadcast(action: String?) {
        if (!started) return
        val wall = System.currentTimeMillis(); val boot = Session.nowBoot()
        handler.post {
            val delta = wall * 1_000_000L - boot
            when (action) {
                Intent.ACTION_TIME_CHANGED -> {
                    val step = if (lastWallMinusBoot != Long.MIN_VALUE) (delta - lastWallMinusBoot) / 1e6 else Double.NaN
                    write(wall, boot, "TIME_STEP", fields("step_ms" to step, "how" to "time_set"))
                    lastWallMinusBoot = delta
                }
                Intent.ACTION_TIMEZONE_CHANGED -> write(wall, boot, "TIMEZONE", fields("tz" to java.util.TimeZone.getDefault().id))
                Intent.ACTION_BOOT_COMPLETED -> write(wall, boot, "BOOT_COMPLETED", fields("up_s" to boot / 1e9))
            }
        }
    }

    // ---- Dynamic receivers (actions not exempt from the implicit-broadcast limits), network, foreground ----

    private fun registerDynamic() {
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SHUTDOWN); addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) addAction(PowerManager.ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED)
        }
        try { app.registerReceiver(dynamic, f, null, handler, Context.RECEIVER_EXPORTED) } catch (_: Exception) { }
        try {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            cm?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val c = cm.getNetworkCapabilities(network)
                    val tr = when {
                        c == null -> "?"
                        c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                        c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                        c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
                        else -> "other"
                    }
                    write(System.currentTimeMillis(), Session.nowBoot(), "NET_UP", fields("via" to tr))
                }
                override fun onLost(network: Network) { write(System.currentTimeMillis(), Session.nowBoot(), "NET_DOWN", "") }
            }, handler)
        } catch (_: Exception) { }
    }

    private val dynamic = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {   // runs on the audit thread (registered with its handler)
            val wall = System.currentTimeMillis(); val boot = Session.nowBoot()
            val pm = app.getSystemService(PowerManager::class.java)
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> write(wall, boot, "SCREEN", fields("on" to true))
                Intent.ACTION_SCREEN_OFF -> write(wall, boot, "SCREEN", fields("on" to false))
                Intent.ACTION_POWER_CONNECTED -> write(wall, boot, "POWER", fields("plugged" to true))
                Intent.ACTION_POWER_DISCONNECTED -> write(wall, boot, "POWER", fields("plugged" to false))
                Intent.ACTION_SHUTDOWN -> { write(wall, boot, "SHUTDOWN", ""); saveAlive(wall, wall * 1_000_000L - boot) }
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> write(wall, boot, "AIRPLANE", fields("on" to i.getBooleanExtra("state", false)))
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> write(wall, boot, "DOZE", fields("on" to (pm?.isDeviceIdleMode == true)))
                else -> if (Build.VERSION.SDK_INT >= 33 && i.action == PowerManager.ACTION_DEVICE_LIGHT_IDLE_MODE_CHANGED)
                    write(wall, boot, "DOZE_LIGHT", fields("on" to (pm?.isDeviceLightIdleMode == true)))
            }
        }
    }

    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(a: Activity) { if (startedActivities++ == 0) log("APP_FG") }
        override fun onActivityStopped(a: Activity) {
            if (startedActivities > 0 && --startedActivities == 0) {
                log("APP_BG")
                val wall = System.currentTimeMillis(); val boot = Session.nowBoot()
                handler.post { saveAlive(wall, wall * 1_000_000L - boot) }
            }
        }
        override fun onActivityCreated(a: Activity, b: Bundle?) {}
        override fun onActivityResumed(a: Activity) {}
        override fun onActivityPaused(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        override fun onActivityDestroyed(a: Activity) {}
    }

    // ---- Reference check ----

    /** True when a CHECK is due: first good fit of this GPS session, then every [CHECK_EVERY_NS]; never within [CHECK_MIN_GAP_NS]. */
    fun checkDue(sessionChecked: Boolean, boot: Long): Boolean {
        if (!started) return false
        val since = boot - lastCheckBoot
        if (lastCheckBoot != 0L && since < CHECK_MIN_GAP_NS) return false
        return !sessionChecked || lastCheckBoot == 0L || since >= CHECK_EVERY_NS
    }

    /**
     * GPS has a best fit [ref]; [inUse] is FlowTime.gps just before it is replaced. The fits are captured by the caller (gnss thread), so
     * the comparison sees them as they were; the arithmetic and the write run on the audit thread. Never changes FlowTime.
     */
    fun check(ref: ClockFit, inUse: ClockFit?, inUseKind: String, saved: ClockFit?, ntp: ClockFit?, flow: ClockFit?, chosen: Source?, samples: Int) {
        if (!started) return
        val wall = System.currentTimeMillis(); val boot = Session.nowBoot()
        lastCheckBoot = boot
        HoldLearn.fix(HoldSource.GPS, boot, ref.utcAt(boot) - boot, ref.errAt(boot))   // only a fit that passed the reference rule gets here
        handler.post {
            try { doCheck(wall, boot, ref, inUse, inUseKind, saved, ntp, flow, chosen, samples) } catch (_: Exception) { }
        }
    }

    private fun doCheck(wall: Long, boot: Long, ref: ClockFit, inUse: ClockFit?, inUseKind: String, saved: ClockFit?, ntp: ClockFit?, flow: ClockFit?, chosen: Source?, samples: Int) {
        val refUtc = ref.utcAt(boot)
        val refErr = ref.errAt(boot)
        val wallNs = wall * 1_000_000L
        val p = prefs()
        val kv = ArrayList<Pair<String, Any?>>()
        kv += "ref_err_ms" to refErr / 1e6
        kv += "n" to samples
        kv += "chosen" to chosen
        kv += "inuse_kind" to inUseKind
        fun fit(name: String, f: ClockFit?) {
            if (f == null) return
            kv += "p_$name" to pred((f.utcAt(boot) - refUtc) / 1e6, f.errAt(boot) / 1e6, (boot - f.boot0) / 1e9)
        }
        fit("inuse", inUse)
        fit("flow", flow)
        fit("saved", saved)
        fit("ntp", ntp)
        // (d) cross-reboot: wall clock plus the correction (UTC minus wall) saved at the last reference, and its rate if two exist.
        val aWall = p.getLong("a.wall", 0L)
        if (aWall > 0) {
            val corr = p.getLong("a.corr", 0L)
            val aErr = Double.fromBits(p.getLong("a.err", 0L))
            val ageNs = (wall - aWall) * 1_000_000.0
            val bound = aErr + WALL_BOUND_BASE_NS + WALL_BOUND_PPM * abs(ageNs)
            kv += "p_wall" to pred((wallNs + corr - refUtc) / 1e6, bound / 1e6, ageNs / 1e9)
            if (p.contains("a.rate")) {
                val rate = Double.fromBits(p.getLong("a.rate", 0L))
                kv += "p_wallrate" to pred((wallNs + corr + rate * ageNs - refUtc) / 1e6, bound / 1e6, ageNs / 1e9)
            }
            kv += "anchor_bc" to p.getInt("a.bc", -1)
        }
        // (e) the raw wall clock: no claimed bound.
        kv += "p_raw" to pred((wallNs - refUtc) / 1e6, Double.NaN, Double.NaN)
        write(wall, boot, "CHECK", fields(*kv.toTypedArray()))

        // New anchor for (d), with the rate from the last one if they are at least 10 minutes apart.
        val corrNew = refUtc - wallNs
        val e = p.edit()
        if (aWall > 0 && wall - aWall >= 600_000L) {
            val rate = (corrNew - p.getLong("a.corr", 0L)).toDouble() / ((wall - aWall) * 1_000_000.0)
            e.putLong("a.rate", rate.toRawBits())
        }
        e.putLong("a.wall", wall).putLong("a.corr", corrNew).putLong("a.boot", boot).putLong("a.utc", refUtc)
            .putInt("a.bc", bootCount).putLong("a.err", refErr.toRawBits()).apply()
    }

    private fun pred(errMs: Double, boundMs: Double, ageS: Double) =
        String.format(Locale.US, "%.3f|%s|%s", errMs, if (boundMs.isNaN()) "" else String.format(Locale.US, "%.3f", boundMs),
            if (ageS.isNaN()) "" else String.format(Locale.US, "%.0f", ageS))

    // ---- Reading back, for the test bench (call off the main thread) ----

    class Row(val wallMs: Long, val bootNs: Long, val bootCount: Int, val type: String, val fields: Map<String, String>, val line: String)
    class Pred(val name: String, val errMs: Double, val boundMs: Double, val ageS: Double) {
        val within get() = !boundMs.isNaN() && abs(errMs) <= boundMs
    }
    class Check(val row: Row, val events: List<Row>, val preds: List<Pred>, val chips: List<Pair<String, Boolean>>) {
        val holdAgeS get() = preds.firstOrNull { it.name == "inuse" }?.ageS ?: Double.NaN
    }

    fun readAll(): List<Row> {
        val d = dir ?: return emptyList()
        val rows = ArrayList<Row>()
        for (name in listOf(OLD_FILE, FILE)) {
            val f = File(d, name)
            if (!f.exists()) continue
            try {
                f.forEachLine { line ->
                    val parts = line.split(",", limit = 5)
                    val wall = parts.getOrNull(0)?.toLongOrNull() ?: return@forEachLine
                    val map = HashMap<String, String>()
                    parts.getOrNull(4)?.split(";")?.forEach { kv -> val i = kv.indexOf('='); if (i > 0) map[kv.substring(0, i)] = kv.substring(i + 1) }
                    rows += Row(wall, parts.getOrNull(1)?.toLongOrNull() ?: 0L, parts.getOrNull(2)?.toIntOrNull() ?: -1, parts.getOrNull(3) ?: "", map, line)
                }
            } catch (_: Exception) { }
        }
        return rows
    }

    /** Every CHECK with the events since the previous one, newest first. */
    fun checks(rows: List<Row>): List<Check> {
        val out = ArrayList<Check>()
        var window = ArrayList<Row>()
        for (r in rows) {
            if (r.type != "CHECK") { window += r; continue }
            val preds = r.fields.filterKeys { it.startsWith("p_") }.map { (k, v) ->
                val s = v.split("|")
                Pred(k.removePrefix("p_"), s.getOrNull(0)?.toDoubleOrNull() ?: Double.NaN, s.getOrNull(1)?.toDoubleOrNull() ?: Double.NaN, s.getOrNull(2)?.toDoubleOrNull() ?: Double.NaN)
            }.sortedBy { ORDER.indexOf(it.name).let { i -> if (i < 0) 99 else i } }
            out += Check(r, window, preds, chips(window))
            window = ArrayList()
        }
        out.reverse()
        return out
    }

    private val ORDER = listOf("inuse", "flow", "saved", "ntp", "wall", "wallrate", "raw")

    /** Summary chips for an event window: (text, notable). */
    fun chips(ev: List<Row>): List<Pair<String, Boolean>> {
        val c = ArrayList<Pair<String, Boolean>>()
        fun n(t: String) = ev.count { it.type == t }
        n("REBOOT").takeIf { it > 0 }?.let { c += (if (it > 1) "REBOOT ×$it" else "REBOOT") to true }
        n("SHUTDOWN").takeIf { it > 0 }?.let { c += "SHUTDOWN" to true }
        n("PROCESS_START").takeIf { it > 0 }?.let { c += (if (it > 1) "RESTART ×$it" else "RESTART") to false }
        val sleep = ev.filter { it.type == "SLEEP" }.sumOf { it.fields["s"]?.toDoubleOrNull() ?: 0.0 }
        if (sleep > 0) c += "SLEEP ${dur(sleep)}" to (sleep >= 3600)
        val temps = ev.filter { it.type == "TEMP" }.mapNotNull { it.fields["c"]?.toDoubleOrNull() }
        if (temps.isNotEmpty()) {
            val lo = temps.min(); val hi = temps.max()
            c += (if (hi - lo >= 1) String.format(Locale.US, "TEMP %.0f→%.0f °C", lo, hi) else String.format(Locale.US, "TEMP %.0f °C", hi)) to (hi - lo >= 10)
        }
        val steps = ev.filter { it.type == "TIME_STEP" }.mapNotNull { it.fields["step_ms"]?.toDoubleOrNull() }
        if (steps.isNotEmpty()) c += String.format(Locale.US, "TIME_STEP %+.0f ms", steps.sum()) + (if (steps.size > 1) " (${steps.size})" else "") to true
        n("TIMEZONE").takeIf { it > 0 }?.let { c += "TZ" to false }
        n("DOZE").takeIf { it > 0 }?.let { c += "DOZE ×${(it + 1) / 2}" to false }
        n("AIRPLANE").takeIf { it > 0 }?.let { c += "AIRPLANE" to false }
        n("NET_DOWN").takeIf { it > 0 }?.let { c += "NET DOWN ×$it" to false }
        n("POWER").takeIf { it > 0 }?.let { c += "POWER ×$it" to false }
        n("SOURCE").takeIf { it > 0 }?.let { c += "SOURCE ×$it" to false }
        n("STAMP_STEP").takeIf { it > 0 }?.let { c += "STAMP STEP ×$it" to true }
        if (ev.any { it.type == "VETO" && it.fields["on"] == "true" }) c += "VETO" to true
        if (ev.any { it.type == "FEWSAT" && it.fields["on"] == "true" }) c += "FEW-SAT" to false
        n("FIT_RESTORE").takeIf { it > 0 }?.let { c += "RESTORED" to false }
        n("FIT_DROP").takeIf { it > 0 }?.let { c += "FIT DROPPED" to true }
        return c
    }

    fun dur(s: Double): String = when {
        s.isNaN() -> "-"
        s >= 86400 -> String.format(Locale.US, "%.1fd", s / 86400)
        s >= 3600 -> String.format(Locale.US, "%.1fh", s / 3600)
        s >= 60 -> String.format(Locale.US, "%.0fm", s / 60)
        else -> String.format(Locale.US, "%.0fs", s)
    }

    /** The log as text for Share: the header and the newest rows, at most [maxChars] (an intent's extras must stay small). */
    fun exportText(rows: List<Row>, maxChars: Int = 200_000): String {
        val sb = StringBuilder()
        var total = HEADER.length + 1
        val keep = ArrayList<String>()
        for (r in rows.asReversed()) { if (total + r.line.length + 1 > maxChars) break; keep += r.line; total += r.line.length + 1 }
        sb.append(HEADER).append('\n')
        for (l in keep.asReversed()) sb.append(l).append('\n')
        return sb.toString()
    }
}

/** Starts the hold audit with the process, so restarts, boot and background runs are all seen (no activity needed). */
class BrocastApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Moved.shut(this) || MoveIn.due(this)) return   // moving to or from another app id: nothing starts here
        StopNews.watch(this)
        try { HoldAudit.init(this) } catch (_: Exception) { }
    }
}

/** Manifest receiver for the actions exempt from Android 8's implicit-broadcast limits: BOOT_COMPLETED, TIME_SET, TIMEZONE_CHANGED. */
class HoldAuditReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (Moved.shut(c) || MoveIn.due(c)) return
        HoldAudit.init(c)
        HoldAudit.onManifestBroadcast(i.action)
    }
}
