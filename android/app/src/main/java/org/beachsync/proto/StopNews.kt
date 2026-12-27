package org.beachsync.proto

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Reports of Brocast stopping without being asked (R6; rules in StopPlan.kt), kept in the app's own files. The listener reads one and may send it to the
 * station, over the phone's own connection to it, or share it; nothing goes by itself. No service of Google's or anybody's. The app writes down its own faults as they happen; the native parts' and "not answering" come from
 * Android's record of how the last runs ended, read once at each start on a thread of the lowest priority.
 */
object StopNews {
    /** All reports, newest first. Null until they've been looked for. */
    var all by mutableStateOf<List<Stop>?>(null)
        private set
    /** The one that Home's card is about. */
    var news by mutableStateOf<Stop?>(null)
        private set
    /** The report on the screen, if one is. */
    var open by mutableStateOf<Stop?>(null)

    private const val PREFS = "stops"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun dir(ctx: Context) = File(ctx.filesDir, "stops")
    private fun list(ctx: Context) = dir(ctx).list().orEmpty().mapNotNull(Stop::of).sortedByDescending { it.atMs }

    /** With the process, before anything else can go wrong. The handler that was there still ends the app as Android wants. */
    fun watch(ctx: Context) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val s = Stop(System.currentTimeMillis(), StopKind.FAULT, (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()) / 1000)
                keep(ctx, s, listOf("Music" to if (MainActivity.session != null) "playing" else "not playing", "Thread" to t.name), e.stackTraceToString())
            } catch (_: Throwable) { }
            before?.uncaughtException(t, e)
        }
    }

    private fun keep(ctx: Context, s: Stop, more: List<Pair<String, String>>, trace: String) {
        val head = listOf(
            "Brocast" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            "Stopped" to DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss 'UTC'", Locale.ENGLISH).withZone(ZoneOffset.UTC).format(Instant.ofEpochMilli(s.atMs)) + if (s.upS >= 0) ", ${s.upS} s after it started" else "",
            "Phone" to "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
        ) + more
        val d = dir(ctx); d.mkdirs()
        File(d, s.name).writeText(StopPlan.report(head, trace))
    }

    /** Before the first screen, on the main thread: only the names of a few files. Opens the report first if Home may be what stops the app. */
    fun atStart(ctx: Context) {
        val l = list(ctx)
        if (StopPlan.beforeHome(l, prefs(ctx).getLong("answered", 0L), System.currentTimeMillis())) open = l.firstOrNull()
    }

    private var looked = false
    /** Once in each process, when Home is up. */
    fun look(ctx: Context) {
        if (looked) return
        looked = true
        thread(name = "stops", priority = Thread.MIN_PRIORITY) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
            runCatching { fromAndroid(ctx) }.onFailure { Log.w("BeachSync", "Stops: Android's record can't be read: ${it.javaClass.simpleName}") }
            StopPlan.tooMany(list(ctx)).forEach { File(dir(ctx), it.name).delete() }
            android.os.Handler(ctx.mainLooper).post { tell(ctx) }
        }
    }

    private fun fromAndroid(ctx: Context) {
        val p = prefs(ctx)
        // The first time, only the last day: not everything that ever happened to it.
        val seen = p.getLong("seen", System.currentTimeMillis() - 24L * 3600 * 1000)
        var last = seen
        for (x in ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 20)) {
            if (x.timestamp <= seen) continue
            last = maxOf(last, x.timestamp)
            val kind = when (x.reason) { ApplicationExitInfo.REASON_CRASH -> StopKind.FAULT; ApplicationExitInfo.REASON_CRASH_NATIVE -> StopKind.ENGINE; ApplicationExitInfo.REASON_ANR -> StopKind.STUCK; else -> continue }
            if (StopPlan.known(list(ctx), x.timestamp)) continue
            val raw = runCatching { x.traceInputStream?.use { it.readNBytes(4_000_000) } }.getOrNull()
            val trace = when { raw == null -> null; kind == StopKind.ENGINE -> StopPlan.nativeTrace(raw); else -> StopPlan.stuckTrace(String(raw)) }
            keep(ctx, Stop(x.timestamp, kind, -1), listOf("Android says" to (x.description ?: "nothing"), "Memory" to "${x.rss / 1024} MB"), trace ?: "Android kept no more than this.")
        }
        p.edit().putLong("seen", last).apply()
    }

    private fun tell(ctx: Context) { val l = list(ctx); all = l; news = StopPlan.news(l, prefs(ctx).getLong("answered", 0L), System.currentTimeMillis()) }

    fun text(ctx: Context, s: Stop): String = runCatching { File(dir(ctx), s.name).readText() }.getOrDefault("This report isn’t on the phone any more.")

    /** Read, put away or shared: not asked about again. */
    fun answered(ctx: Context) { prefs(ctx).edit().putLong("answered", System.currentTimeMillis()).apply(); news = null }

    fun delete(ctx: Context, s: Stop) { File(dir(ctx), s.name).delete(); answered(ctx); tell(ctx) }

    /** Goes up when a report's way to the station changes, for the page. */
    var moved by mutableStateOf(0)
        private set
    private fun names(ctx: Context, k: String) = prefs(ctx).getStringSet(k, null).orEmpty()

    fun sent(ctx: Context, s: Stop): StopSent = StopSent.entries.firstOrNull { it != StopSent.NO && s.name in names(ctx, it.name) } ?: StopSent.NO

    private fun mark(ctx: Context, s: Stop, to: StopSent) {
        val e = prefs(ctx).edit(); val here = dir(ctx).list().orEmpty().toSet()
        for (k in StopSent.entries) if (k != StopSent.NO) e.putStringSet(k.name, (names(ctx, k.name) - s.name + if (k == to) setOf(s.name) else emptySet()).filterTo(HashSet()) { it in here })
        e.apply()
        waiting = null
        android.os.Handler(ctx.mainLooper).post { moved++ }
    }

    /** The listener has read it and wants the station to have it: now, or as soon as the phone reaches it. */
    fun toStation(ctx: Context, s: Stop) { answered(ctx); nextAt = 0L; mark(ctx, s, StopSent.WAITING) }
    fun notAfterAll(ctx: Context, s: Stop) = mark(ctx, s, StopSent.NO)

    @Volatile private var waiting: List<Stop>? = null
    @Volatile private var nextAt = 0L
    @Volatile private var busy = false

    /** With each of the engine's status messages: hands the station the next report that waits for it. Almost always there's none, and this ends at once. */
    fun carry(ctx: Context) {
        val s = (waiting ?: names(ctx, StopSent.WAITING.name).mapNotNull(Stop::of).also { waiting = it }).firstOrNull() ?: return
        if (busy || SystemClock.elapsedRealtime() < nextAt) return
        val text = runCatching { File(dir(ctx), s.name).readText() }.getOrNull() ?: return mark(ctx, s, StopSent.NO)
        busy = true
        nextAt = SystemClock.elapsedRealtime() + 60_000L   // should the engine stop before it answers
        PearsEngine.stopReport(text) { r ->
            busy = false
            nextAt = SystemClock.elapsedRealtime() + StopPlan.againMs(r)
            // Taken back in the meantime: it may have arrived all the same, and then the page says so.
            if (sent(ctx, s) == StopSent.WAITING || r == "kept") StopPlan.after(r).let { if (it != StopSent.WAITING) { mark(ctx, s, it); nextAt = 0L } }
        }
    }

    /** Android's share sheet with the report's text. */
    fun send(ctx: Context, s: Stop) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Brocast stopped by itself").putExtra(Intent.EXTRA_TEXT, text(ctx, s))
        runCatching { ctx.startActivity(Intent.createChooser(i, "Send the report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
