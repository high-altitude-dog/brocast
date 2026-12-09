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

    fun hasBackground(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasFine(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * Schedules or cancels the job to match the setting. Called when the setting changes and when the app starts. A chosen interval
     * without background location goes back to Off, so the screen never shows a warm-up that cannot run.
     */
    fun sync(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        var min = NtpSettings.warmMin
        if (min != 0 && !(hasFine(ctx) && hasBackground(ctx))) { NtpSettings.suspendWarm(); min = 0 }   // in memory only: the stored choice (or the default) comes back once the permission is granted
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

    fun record(ctx: Context, secs: Double, tow: Int, best: Float) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("lastMs", System.currentTimeMillis())
            .putString("lastText", "%.0f s, TOW %d, best %s dB-Hz".format(Locale.ROOT, secs, tow, if (best.isNaN()) "-" else "%.0f".format(Locale.ROOT, best))).apply()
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
        if (lowBattery || SessionService.alive || !satellitesOn || !WarmJob.hasFine(ctx) || !WarmJob.hasBackground(ctx) || NtpSettings.warmMin == 0) return false
        Thread({
            try { warm(ctx) } catch (_: Exception) { }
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
        if (!lm.isLocationEnabled || !lm.gnssCapabilities.hasMeasurements()) return
        val thread = HandlerThread("warm-gnss").apply { start() }
        val handler = Handler(thread.looper)
        val st = java.util.concurrent.atomic.AtomicReference(Triple(0, Float.NaN, false))   // TOW satellites, best C/N0, full bias
        val keys = IntArray(128)
        val cb = object : GnssMeasurementsEvent.Callback() {
            override fun onGnssMeasurementsReceived(event: GnssMeasurementsEvent) {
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
        val fixes = LocationListener { }   // the engine only runs while someone asks for fixes; the position is not read or kept
        val t0 = SystemClock.elapsedRealtime()
        try {
            lm.registerGnssMeasurementsCallback(GnssMeasurementRequest.Builder().setFullTracking(true).build(), Executor { handler.post(it) }, cb)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, fixes, thread.looper)
            var capS = 30
            var extended = false
            while (!cancelled && !SessionService.alive) {
                try { Thread.sleep(500) } catch (_: InterruptedException) { break }
                val s = (SystemClock.elapsedRealtime() - t0) / 1000.0
                val (tow, best, fullBias) = st.get()
                if (tow >= 4 && fullBias) break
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
        WarmJob.record(ctx, (SystemClock.elapsedRealtime() - t0) / 1000.0, tow, best)
    }

    private fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
