package org.beachsync.proto

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

private const val TAG = "TestRun"

/**
 * Runs one test (hand-off 79): a [Session] of its own whose CSVs go to the test's folder, watched four times a second from a background thread that only
 * reads what the run already publishes. Clock trust has no audio thread at all, so it can't make a sound; First listen is an ordinary run.
 */
object TestRun {
    enum class Phase { IDLE, COUNTDOWN, RUNNING, ASK }
    class View(val kind: TestKind, val s: Double, val headline: String = "", val detail: String = "", val steps: List<TestStep> = emptyList(), val early: String? = null, val volumePct: Int = 0)

    var phase by mutableStateOf(Phase.IDLE)
        private set
    var view by mutableStateOf<View?>(null)
        private set
    /** The test that ended last, for its questions and its result. */
    var last by mutableStateOf<TestRecord?>(null)
        private set
    /** The event log of the last test's run. */
    @Volatile var events: EventLog? = null
        private set
    /** Clock trust has emptied flowtime, to watch it fill: the saved fits must be neither brought back nor written over (MainActivity). */
    @Volatile var clockCleared = false
        private set
    /** Set by the activity: whether Brocast is on screen. */
    @Volatile var visible = false

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var runner: Runner? = null
    val running get() = phase == Phase.COUNTDOWN || phase == Phase.RUNNING
    /** The folder of the test that is running now. */
    val current get() = runner?.folder?.name

    /** Main thread. [begin] starts the run in a folder and gives null when it can't. */
    fun start(ctx: Context, kind: TestKind, rows: List<CheckRow>, begin: (File) -> Session?) {
        if (runner != null || !kind.built) return
        view = View(kind, 0.0)
        phase = if (kind.sound) Phase.COUNTDOWN else Phase.RUNNING
        runner = Runner(ctx.applicationContext, kind, rows, begin).also { it.start() }
    }

    /** Stop, or another page: the test ends as void, and the sound with it. A countdown just goes away. */
    fun stop(why: String = "you stopped it") { runner?.let { it.why = why; it.interrupt() } }
    fun leave() { if (running) stop("you left the page") else if (phase == Phase.ASK) phase = Phase.IDLE }
    fun asked() { if (phase == Phase.ASK) phase = Phase.IDLE }

    // ---- The clock, emptied and given back ----
    private class Kept(val gps: ClockFit?, val restored: Boolean, val fewSat: Boolean, val ntp: ClockFit?, val rate: Rate?)
    private var kept: Kept? = null

    /** For Clock trust only, from the activity, with nothing playing and the idle clock stopped. */
    fun clearClock(ctx: Context) {
        HoldStore.save(ctx)   // if the app dies during the test, the next start finds it as usual
        val g = FlowTime.gps
        kept = Kept(g, g != null && g === FlowTime.gpsRestored, g != null && g === FlowTime.gpsFewSat, FlowTime.ntp, FlowTime.ntpRate)
        clockCleared = true
        FlowTime.reset(FlowTime.policy)
        HoldAudit.log("TEST", "what" to "clock_cleared")
    }

    /** What the test didn't find again comes back as it was: its error bound has grown with its age all along. */
    private fun giveBackClock(ctx: Context) {
        val k = kept ?: return
        kept = null
        val gps = FlowTime.gps == null && k.gps != null
        val ntp = FlowTime.ntp == null && k.ntp != null
        if (gps) { if (k.restored) FlowTime.gpsRestored = k.gps; if (k.fewSat) FlowTime.gpsFewSat = k.gps; FlowTime.gps = k.gps }
        if (ntp) { FlowTime.ntp = k.ntp; FlowTime.ntpRate = k.rate }
        FlowTime.reselect(Session.nowBoot())
        clockCleared = false
        HoldStore.save(ctx)
        HoldAudit.log("TEST", "what" to "clock_back", "gps" to gps, "ntp" to ntp)
    }

    private fun onMain(work: () -> Unit) {
        val done = CountDownLatch(1)
        main.post { try { work() } catch (e: Exception) { Log.w(TAG, "main: $e") } finally { done.countDown() } }
        // Stop interrupts this thread; the work still has to be waited for.
        var cut = false
        while (true) try { done.await(); break } catch (_: InterruptedException) { cut = true }
        if (cut) Thread.currentThread().interrupt()
    }

    private class Runner(private val app: Context, private val kind: TestKind, private val rows: List<CheckRow>, private var begin: ((File) -> Session?)?) : Thread("test") {
        @Volatile var why: String? = null
        @Volatile var folder: File? = null
        private fun nap(ms: Long) = try { sleep(ms) } catch (_: InterruptedException) { }

        override fun run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            var record: TestRecord? = null
            try { record = work() } catch (e: Exception) { Log.w(TAG, "test", e) }
            val r = record
            main.post {
                runner = null
                last = r ?: last
                // Someone who stopped it gets the result at once; the questions are still under it.
                phase = if (r != null && why == null) Phase.ASK else Phase.IDLE
                if (r != null) org.beachsync.proto.ui.TestPages.ended(r)
            }
        }

        private fun work(): TestRecord? {
            if (kind.sound) {
                val from = Session.nowBoot()
                while (true) {
                    val s = (Session.nowBoot() - from) / 1e9
                    if (why != null) return null
                    if (s >= COUNT_S) break
                    view = View(kind, s, volumePct = volumePct(app))
                    nap(100)
                }
            }
            val dir = SavedTests.newFolder(app, kind).also { folder = it }
            var rec = TestRecord(dir.name, kind.id, System.currentTimeMillis(), phone = phone(), settings = settings(app),
                checks = rows.map { Triple(it.label, it.light.name.lowercase(), it.detail) }, override = startedAnyway(rows) != null)
            SavedTests.write(app, rec)
            var got: Session? = null
            onMain { if (why == null) got = begin?.invoke(dir) }
            begin = null
            val run = got
            if (run == null) {
                if (!kind.sound) onMain { giveBackClock(app) }
                rec = rec.copy(verdict = TestVerdict.VOID, line = "It didn't start", reason = why ?: if (visible) "the run couldn't start" else "Brocast wasn't on screen when it was due to start")
                return rec.also { SavedTests.write(app, it) }
            }
            events = run.events
            main.post { if (runner === this) phase = Phase.RUNNING }
            val judge = TestJudge.of(kind)
            val ux = CsvLog(File(dir, "ux.csv"), "boot_ns,wall_ms,flow_utc_ns,event,k1,v1,k2,v2,k3,v3,k4,v4")
            fun event(what: String, vararg kv: Pair<String, Any?>) {
                val boot = Session.nowBoot()
                ux.row(boot, System.currentTimeMillis(), FlowTime.fit()?.utcAt(boot), what, *kv.flatMap { (k, v) -> listOf(k, v?.toString()?.replace(Regex("[,\\n\"]"), " ")) }.toTypedArray())
            }
            val bytes0 = traffic()
            var steps = ""; var place = ""; var slow = 0L; var stray = 0; var warned = false
            event("test_start", "type" to kind.id, "override" to rec.override)
            battery(app)?.let { event("battery", "pct" to it.first, "temp_c" to it.second, "charging" to it.third) }
            var cut: String? = null
            try {
                while (true) {
                    val now = Session.nowBoot()
                    // The notice's Stop, a call for the sound by another player, headphones pulled out: the run is gone.
                    if (MainActivity.session !== run) { cut = why ?: "it was stopped before the end"; break }
                    if (why != null) { cut = why; break }
                    // A last answer to the clock that was running before the test isn't this test's.
                    if (clockCleared && FlowTime.ntp != null && run.ntp.samples == 0) { if (++stray >= 2) { FlowTime.ntp = null; FlowTime.ntpRate = null; stray = 0 } } else stray = 0
                    judge.update(reading(run, now, bytes0))
                    val s = (now - run.startBoot) / 1e9
                    view = View(kind, s, judge.headline, judge.detail, judge.steps, judge.early)
                    judge.steps.joinToString("|") { it.state.name }.let { if (it != steps) { steps = it; for (st in judge.steps) if (st.state == TestStep.State.DONE) event("step", "name" to st.label, "value" to st.value) } }
                    judge.early?.let { if (!warned) { warned = true; event("early_warning", "text" to it); Log.w(TAG, "EARLY-WARN: ${kind.id}: $it") } }
                    if (now - slow > 1_000_000_000L) {
                        slow = now
                        val on = app.getSystemService(PowerManager::class.java).isInteractive
                        "$visible|$on|${network(app)}".let { if (it != place) { place = it; event("phone", "on_screen" to visible, "screen" to on, "network" to network(app)) } }
                    }
                    if (judge.verdict != null) break
                    nap(250)
                }
            } finally {
                // The sound first; everything else can take its time.
                if (kind.sound) run.mute(true)
                onMain {
                    if (!kind.sound) giveBackClock(app)
                    if (MainActivity.session === run) { MainActivity.stopRun(); SessionService.end(app) }
                }
            }
            val length = (Session.nowBoot() - run.startBoot) / 1e9
            val anyway = startedAnyway(rows)
            rec = rec.copy(
                lengthS = length, verdict = if (cut != null || anyway != null) TestVerdict.VOID else judge.verdict,
                line = judge.line.ifEmpty { "Stopped after ${minSec(length)}" }, reason = cut ?: anyway, early = judge.early,
                figures = judge.figures.map { it.value to it.label }, steps = judge.steps.map { it.label to if (it.state == TestStep.State.DONE) it.value.ifEmpty { "done" } else "" },
            )
            event("net_usage", "bytes" to traffic() - bytes0, "network" to network(app))
            battery(app)?.let { event("battery", "pct" to it.first, "temp_c" to it.second, "charging" to it.third) }
            event("test_end", "verdict" to rec.verdict, "reason" to rec.reason, "length_s" to "%.1f".format(Locale.ROOT, length))
            ux.close()
            SavedTests.write(app, rec)
            nap(300)   // the run's own files are still being closed
            SavedTests.trim(app)
            return rec
        }

        private fun reading(run: Session, now: Long, bytes0: Long): TestReading {
            val fit = FlowTime.fit()
            val g = FlowTime.gps; val n = FlowTime.ntp
            val st = run.stream
            val heard = run.play.lastHeardBoot != Long.MIN_VALUE && run.play.heardFromBoot != Long.MAX_VALUE
            return TestReading(
                (now - run.startBoot) / 1e9, fit != null, fit?.errAt(now)?.div(1e6) ?: Double.NaN, FlowTime.chosen,
                n != null, n?.errAt(now)?.div(1e6) ?: Double.NaN, g != null, run.gps.seen, run.gps.used, if (g != null && n != null) (n.utcAt(now) - g.utcAt(now)) / 1e6 else Double.NaN,
                st?.manifest != null && st.buffered > 0, st?.buffered ?: 0, if (heard) (run.play.heardFromBoot - run.startBoot) / 1e9 else Double.NaN,
                run.play.underruns + run.renderer.jumps + run.renderer.missingFrames, run.play.error ?: st?.lastError, traffic() - bytes0,
            )
        }
    }

    const val COUNT_S = 10

    // ---- What the phone says of itself ----

    private fun traffic(): Long = TrafficStats.getUidRxBytes(Process.myUid()).coerceAtLeast(0) + TrafficStats.getUidTxBytes(Process.myUid()).coerceAtLeast(0)
    fun volumePct(ctx: Context): Int = ctx.getSystemService(AudioManager::class.java).let { it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    /** "Wi-Fi", "Mobile data" or another word for it; null without one. */
    fun network(ctx: Context): String? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return null
        return when { c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"; c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"; else -> "A cable or other link" }
    }

    /** Per cent, degrees, and whether it's plugged in. */
    fun battery(ctx: Context): Triple<Int, Double, Boolean>? {
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED) ?: return null
        return Triple(b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1), b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0, b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }

    fun facts(ctx: Context, satellites: Boolean, playing: Boolean, sets: Int, testFeatures: Boolean): PhoneFacts {
        fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        val out = currentOutput(ctx)
        return PhoneFacts(
            ctx.getSystemService(LocationManager::class.java).isLocationEnabled, has(Manifest.permission.ACCESS_FINE_LOCATION), has(Manifest.permission.ACCESS_COARSE_LOCATION),
            satellites, WarmJob.hasFine(ctx) && WarmJob.hasBackground(ctx), ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName), testFeatures,
            volumePct(ctx), SavedTests.bytes / 1e6, SavedTests.dir(ctx).let { (if (it.exists()) it else it.parentFile ?: it).usableSpace / 1_000_000 }, network(ctx), playing, sets, if (out.external) out.name else "the phone's speaker",
        )
    }

    /** The questions the phone can answer itself; the person only confirms them. */
    fun guesses(ctx: Context): Map<String, String> = buildMap {
        when (network(ctx)) { null -> put("network", "None"); "Wi-Fi" -> put("network", "Wi-Fi"); "Mobile data" -> put("network", "Mobile data") }
        battery(ctx)?.let { put("power", if (it.third) "Plugged in" else "On battery") }
        val o = currentOutput(ctx)
        put("output", when { !o.external -> "Phone speaker"; o.kind == OutputKind.HEADPHONES -> "Headphones"; else -> "External speaker" })
    }

    private fun phone() = linkedMapOf("model" to "${Build.MANUFACTURER} ${Build.MODEL}", "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", "app" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    /** The settings in force. Neither the station's code nor the phone's name is among them. */
    private fun settings(ctx: Context) = linkedMapOf(
        "time_source" to FlowTime.policy.name, "ntp_every_min" to NtpSettings.intervalMin.toString(), "keep_warm_min" to NtpSettings.warmMin.toString(), "gnss_ab" to GnssAb.line(ctx),
        "volume_pct" to volumePct(ctx).toString(), "output" to currentOutput(ctx).kind.label.lowercase(), "satellites_were_on" to (FlowTime.gpsSampleBoot > 0 && FlowTime.gpsLive(Session.nowBoot())).toString(),
    )
}

/** The saved tests: one folder each in `sessions/`, 20 MB in all, the oldest going first. Nothing is ever sent from here but by the share sheet. */
object SavedTests {
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "saved-tests").apply { priority = Thread.MIN_PRIORITY } }
    private val main = Handler(Looper.getMainLooper())
    /** Newest first; null until they have been read. */
    var list by mutableStateOf<List<TestRecord>?>(null)
        private set
    var bytes by mutableLongStateOf(0L)
        private set

    fun dir(ctx: Context) = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "sessions")
    /** Only folders that a test made, whatever else someone may have put there. */
    private fun folders(ctx: Context) = dir(ctx).listFiles { f -> f.isDirectory && NAME.matches(f.name) && File(f, FILE).isFile }?.sortedBy { it.name }.orEmpty()
    private fun size(f: File) = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun newFolder(ctx: Context, k: TestKind): File {
        val base = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + "-" + k.id
        return File(dir(ctx), base).also { it.mkdirs() }
    }

    fun whenWords(ms: Long): String = SimpleDateFormat("EEE d MMM HH:mm", Locale.UK).format(Date(ms))

    @Synchronized
    fun write(ctx: Context, r: TestRecord) {
        val f = File(dir(ctx), r.id)
        if (!f.isDirectory) return   // deleted meanwhile
        try {
            val temp = File(f, "$FILE.tmp")
            temp.writeText(r.json())
            if (!temp.renameTo(File(f, FILE))) temp.delete()
            if (r.verdict != null) File(f, "summary.txt").writeText(r.summary(whenWords(r.startMs)))
        } catch (e: java.io.IOException) { Log.w(TAG, "save: $e") }
    }

    /** The answers, from the screen. */
    fun answer(ctx: Context, r: TestRecord) { list = list?.map { if (it.id == r.id) r else it }; io.execute { write(ctx, r); read(ctx) } }

    fun refresh(ctx: Context) = io.execute { read(ctx) }

    private fun read(ctx: Context) {
        val all = folders(ctx)
        val found = all.mapNotNull { f -> runCatching { parse(JSONObject(File(f, FILE).readText()), f.name) }.onFailure { Log.w(TAG, "${f.name}: $it") }.getOrNull() }.map { r ->
            if (r.verdict != null || r.id == TestRun.current) r
            else r.copy(verdict = TestVerdict.VOID, line = "It never finished", reason = "Brocast was closed during the test").also { write(ctx, it) }
        }
        val total = all.sumOf(::size)
        main.post { list = found.filter { it.verdict != null }.reversed(); bytes = total }
    }

    fun trim(ctx: Context) = io.execute {
        val all = folders(ctx)
        for (name in testsToDrop(all.map { it.name to size(it) })) all.firstOrNull { it.name == name }?.deleteRecursively()
        read(ctx)
    }

    fun remove(ctx: Context, r: TestRecord) {
        list = list?.filter { it.id != r.id }
        io.execute { folders(ctx).firstOrNull { it.name == r.id && it.name != TestRun.current }?.deleteRecursively(); read(ctx) }
    }

    fun zipFile(ctx: Context) = File(File(ctx.cacheDir, "tests"), "brocast-tests.zip")

    /** The folders of [tests] in one zip in the cache, for the share sheet; with the goosebumps log if its line was ticked. */
    fun zip(ctx: Context, tests: List<TestRecord>, moments: Boolean, then: (Boolean) -> Unit) = io.execute {
        val ok = runCatching {
            val out = zipFile(ctx).also { it.parentFile?.mkdirs() }
            java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { z ->
                fun put(name: String, f: File) { z.putNextEntry(java.util.zip.ZipEntry(name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
                for (d in folders(ctx)) if (tests.any { it.id == d.name }) for (f in d.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") }?.sorted().orEmpty()) put("${d.name}/${f.name}", f)
                if (moments) org.beachsync.proto.ui.Goosebumps.file(ctx).takeIf { it.isFile }?.let { put("goosebumps.csv", it) }
            }
        }.onFailure { Log.w(TAG, "zip: $it") }.isSuccess
        main.post { then(ok) }
    }

    private fun parse(j: JSONObject, name: String): TestRecord {
        fun words(k: String) = if (j.isNull(k)) null else j.optString(k).ifEmpty { null }
        fun map(k: String): Map<String, String> = j.optJSONObject(k)?.let { o -> o.keys().asSequence().associateWith { o.optString(it) } } ?: emptyMap()
        fun <T> all(a: JSONArray?, f: (JSONObject) -> T): List<T> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(f)
        return TestRecord(
            name, j.optString("type"), j.optLong("start_ms"), j.optDouble("length_s", 0.0), words("verdict")?.let { v -> TestVerdict.entries.firstOrNull { it.name == v } }, j.optString("line"), words("reason"),
            all(j.optJSONArray("figures")) { it.optString("value") to it.optString("label") }, map("answers"), if (j.isNull("rating")) null else j.optInt("rating"),
            j.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(), j.optString("note"), words("early_warning"),
            all(j.optJSONArray("steps")) { it.optString("label") to it.optString("value") }, map("phone"), map("settings"),
            all(j.optJSONArray("preflight")) { Triple(it.optString("row"), it.optString("light"), it.optString("detail")) }, j.optBoolean("preflight_override"),
        )
    }

    private const val FILE = "session.json"
    private val NAME = Regex("\\d{8}-\\d{6}-[a-z_]+")
}
