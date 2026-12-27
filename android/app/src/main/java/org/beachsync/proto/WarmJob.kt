package org.beachsync.proto

import android.Manifest
import android.annotation.SuppressLint
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssMeasurement
import android.location.GnssMeasurementRequest
import android.location.GnssMeasurementsEvent
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import java.util.Locale
import java.util.concurrent.Executor

/**
 * "Keep satellites warm" between sessions (docs/gnss-indoor-research.md rec. 5): a periodic framework job wakes the GNSS chip for a few
 * seconds while Brocast is closed, so time is ready fast at the next start. It feeds nothing into FlowTime or the fitters.
 */
object WarmJob {
    private const val ID = 7101
    private const val PREFS = "gnss_warm"
    private const val ASSIST_EVERY_MS = 6L * 3600 * 1000
    /** measure/sat_session.py reads these lines (logcat -s BrocastWarm) to tell whether a forced run used GNSS. */
    const val TAG = "BrocastWarm"

    fun hasBackground(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasFine(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * Schedules or cancels the job to match the setting. Called when the setting changes, at app start and on every resume (a grant may come meanwhile). A chosen interval
     * without background location goes back to Off, so the screen never shows a warm-up that cannot run.
     */
    fun sync(ctx: Context) {
        if (BuildConfig.PLAY) { NtpSettings.suspendWarm(); return }   // that edition has neither the permission nor the job
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        var min = NtpSettings.storedWarm(ctx)   // not warmMin: an earlier suspension in this process must not outlast the grant
        if (min != 0 && !(hasFine(ctx) && hasBackground(ctx))) { NtpSettings.suspendWarm(); min = 0 }   // in memory only: the stored choice (or the default) comes back once the permission is granted
        else NtpSettings.restoreWarm(min)
        Log.i(TAG, "sync: every $min min (fine ${hasFine(ctx)}, background ${hasBackground(ctx)})")
        if (min == 0) { js.cancel(ID); return }
        val period = min * 60_000L
        if (js.getPendingJob(ID)?.intervalMillis == period) return   // already there: don't restart its clock
        js.schedule(
            JobInfo.Builder(ID, ComponentName(ctx, WarmJobService::class.java))
                .setPeriodic(period)
                .setPersisted(true)
                .setRequiresBatteryNotLow(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                .build(),
        )
    }

    fun assistDue(ctx: Context) = System.currentTimeMillis() - ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("assistMs", 0L) >= ASSIST_EVERY_MS
    fun markAssist(ctx: Context) { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("assistMs", System.currentTimeMillis()).apply() }

    /** The last between-sessions wake, for the Satellites screen (Test features only): null before the first. */
    fun lastLine(ctx: Context): String? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val t = p.getLong("lastMs", 0L)
        if (t == 0L) return null
        return "last warm-up " + java.text.SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(java.util.Date(t)) + ": " + p.getString("lastText", "")
    }

    fun record(ctx: Context, secs: Double, tow: Int, best: Float, fixS: Double, events: Int) {
        val text = "%.0f s, TOW %d, best %s dB-Hz, %s, %s".format(Locale.ROOT, secs, tow, if (best.isNaN()) "-" else "%.0f".format(Locale.ROOT, best),
            if (fixS >= 0) "fix after %.0f s".format(Locale.ROOT, fixS) else "no fix",
            if (events > 0) "$events measurement events" else "measurements hidden (background)")
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("lastMs", System.currentTimeMillis()).putString("lastText", text).apply()
        Log.i(TAG, "end: $text")
    }
}

class WarmJobService : JobService() {
    @Volatile private var cancelled = false

    override fun onStartJob(params: JobParameters): Boolean {
        cancelled = false
        val ctx = applicationContext
        val satellitesOn = ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).getBoolean("satellites", true)
        val bm = ctx.getSystemService(android.os.BatteryManager::class.java)
        val lowBattery = bm != null && bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) in 1..19 && bm.isCharging.not()
        val skip = when {
            Moved.shut(ctx) || MoveIn.due(ctx) -> "moving"
            lowBattery -> "low battery"
            SessionService.alive -> "a run is on"
            !satellitesOn -> "satellites off"
            !WarmJob.hasFine(ctx) || !WarmJob.hasBackground(ctx) -> "no background location"
            NtpSettings.storedWarm(ctx) == 0 -> "setting off"   // stored, not warmMin: this may be a fresh process that never loaded it
            else -> null
        }
        val imp = android.app.ActivityManager.RunningAppProcessInfo().also { android.app.ActivityManager.getMyMemoryState(it) }.importance
        Log.i(WarmJob.TAG, "start: importance $imp" + (skip?.let { ", skipped: $it" } ?: ""))
        if (skip != null) return false
        Thread({
            try { warm(ctx) } catch (e: Exception) { Log.w(WarmJob.TAG, "end: failed", e) }
            jobFinished(params, false)
        }, "warmjob").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { cancelled = true; return false }

    @SuppressLint("MissingPermission")
    private fun warm(ctx: Context) {
        val lm = ctx.getSystemService(LocationManager::class.java)
        if (WarmJob.assistDue(ctx) && online(ctx)) {
            WarmJob.markAssist(ctx)
            fun extra(c: String) = try { lm.sendExtraCommand(LocationManager.GPS_PROVIDER, c, null) } catch (_: Exception) { false }
            extra("force_time_injection")
            if (!extra("force_psds_injection")) extra("force_xtra_injection")
        }
        if (!lm.isLocationEnabled) { Log.i(WarmJob.TAG, "end: location off"); return }
        val thread = HandlerThread("warm-gnss").apply { start() }
        val handler = Handler(thread.looper)
        val st = java.util.concurrent.atomic.AtomicReference(Triple(0, Float.NaN, false))   // TOW satellites, best C/N0, full bias
        val events = java.util.concurrent.atomic.AtomicInteger(0)
        val fixAt = java.util.concurrent.atomic.AtomicLong(0L)   // elapsedRealtime of the first fix, 0 = none yet
        val keys = IntArray(128)
        val cb = object : GnssMeasurementsEvent.Callback() {
            override fun onGnssMeasurementsReceived(event: GnssMeasurementsEvent) {
                events.incrementAndGet()
                var n = 0; var b = Float.NaN
                for (m in event.measurements) {
                    if (b.isNaN() || m.cn0DbHz.toFloat() > b) b = m.cn0DbHz.toFloat()
                    if (m.state and (GnssMeasurement.STATE_TOW_DECODED or GnssMeasurement.STATE_TOW_KNOWN) != 0) {
                        val key = m.constellationType * 1000 + m.svid
                        var dup = false
                        for (i in 0 until n) if (keys[i] == key) { dup = true; break }
                        if (!dup && n < keys.size) keys[n++] = key
                    }
                }
                st.set(Triple(n, b, event.clock.hasFullBiasNanos()))
            }
        }
        // The engine only runs while someone asks for fixes; the position is not read or kept. In the background Android hides GNSS
        // measurements from the app (they go to foreground apps only) and throttles fixes, but the request still starts the engine, so
        // a fix is the sign that the chip is warm.
        val fixes = LocationListener { fixAt.compareAndSet(0L, SystemClock.elapsedRealtime()) }
        val t0 = SystemClock.elapsedRealtime()
        try {
            if (lm.gnssCapabilities.hasMeasurements())
                lm.registerGnssMeasurementsCallback(GnssMeasurementRequest.Builder().setFullTracking(true).build(), Executor { handler.post(it) }, cb)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, fixes, thread.looper)
            var capS = 30
            var extended = false
            while (!cancelled && !SessionService.alive) {
                try { Thread.sleep(500) } catch (_: InterruptedException) { break }
                val s = (SystemClock.elapsedRealtime() - t0) / 1000.0
                val (tow, best, fullBias) = st.get()
                if (tow >= 4 && fullBias) break
                if (fixAt.get() != 0L) break   // a fix: time, orbits and the chip's clock are all fresh
                val seen = events.get() > 0
                // Measurements hidden (background): only a fix can end it early, so allow the engine's own one-minute search.
                if (!seen) { if (s >= 60) break else continue }
                if (s >= 10 && s < 12 && (best.isNaN() || best < 15f)) break   // hopeless, e.g. a pocket
                if (s >= capS) {
                    if (!extended && tow < 4 && !best.isNaN() && best >= 22f) { extended = true; capS = 60 } else break
                }
            }
        } finally {
            try { lm.unregisterGnssMeasurementsCallback(cb) } catch (_: Exception) { }
            try { lm.removeUpdates(fixes) } catch (_: Exception) { }
            thread.quitSafely()
        }
        val (tow, best, _) = st.get()
        val f = fixAt.get()
        WarmJob.record(ctx, (SystemClock.elapsedRealtime() - t0) / 1000.0, tow, best, if (f != 0L) (f - t0) / 1000.0 else -1.0, events.get())
    }

    private fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
