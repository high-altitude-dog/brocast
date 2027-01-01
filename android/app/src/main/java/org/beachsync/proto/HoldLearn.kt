package org.beachsync.proto

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import java.io.File

/**
 * Learns on this phone how its boot clock drifts with temperature, and corrects a held time once, when [HoldStore.restore] brings it back. The rules
 * and the maths are in HoldLearnPlan.kt. Everything but the restore runs on the hold audit's thread; never the audio thread, and nothing leaves the phone.
 */
object HoldLearn {
    private const val FILE = "holdlearn.txt"
    private const val SAVE_EVERY_NS = 600_000_000_000L
    private const val LIVE_ENDS_HOLD_NS = 600_000_000_000L

    /** For the screens: read it whenever, never blocks. */
    @Volatile var facts = HoldLearnFacts()
        private set

    private class Held(val raw: ClockFit, val used: ClockFit)

    private val lock = Any()
    private var learner: HoldLearner? = null     // under lock
    private var app: Context? = null             // under lock
    @Volatile private var held: Held? = null
    private var liveSince = 0L                   // audit thread only
    private val swaps = HoldSwaps()
    private var osLogged = false                 // audit thread only
    private var savedBoot = 0L                   // audit thread only

    /** Reads what was learnt, the first time. False when nothing may run here (the app moved to another id), or the boot isn't known. */
    private fun ready(ctx: Context): Boolean {
        if (Moved.shut(ctx)) return false
        synchronized(lock) {
            if (learner != null) return true
            if (MoveIn.due(ctx)) return false
            val count = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
            if (count < 0) return false
            val l = try { HoldLearner.decode(File(ctx.noBackupFilesDir, FILE).readText()) } catch (_: Exception) { HoldLearner() }
            l.startBoot(count)
            app = ctx.applicationContext; learner = l
        }
        publish()
        return true
    }

    private fun publish() { synchronized(lock) { learner?.let { facts = it.facts(swaps.movedMs(FlowTime.fit()), swaps.whyLeft(FlowTime.fit())) } } }

    private fun save(boot: Long) {
        val (text, dir) = synchronized(lock) { (learner ?: return).encode() to (app ?: return).noBackupFilesDir }
        savedBoot = boot
        try {
            val tmp = File(dir, "$FILE.new")
            tmp.writeText(text)
            tmp.renameTo(File(dir, FILE))
        } catch (_: Exception) { }
    }

    private fun batteryC(ctx: Context): Double {
        val t = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        return if (t == Int.MIN_VALUE) Double.NaN else t / 10.0
    }

    // ---- The hold audit's thread ----

    /** Every poll: which time is being held, for the score when a fresh one ends it. */
    internal fun poll(ctx: Context, boot: Long) {
        if (!ready(ctx)) return
        val f = FlowTime.fit()
        if (f != null && FlowTime.chosen != Source.PEER && FlowTime.mode(boot) == ClockMode.HOLD && f !== held?.used &&
            f !== FlowTime.gpsSuspect && f !== FlowTime.gpsFewSat && !(FlowTime.chosen == Source.GPS && FlowTime.gpsVetoed)) held = Held(swaps.rawOf(f), f)
        // Ten minutes of a live source with no fix good enough to learn from: the hold is over and can't be scored.
        if (f == null || FlowTime.mode(boot) == ClockMode.HOLD) liveSince = 0L
        else if (liveSince == 0L) liveSince = boot
        else if (boot - liveSince > LIVE_ENDS_HOLD_NS) held = null
        if ((swaps.movedMs(f) != null) != facts.heldCorrected || swaps.whyLeft(f) != facts.heldLeft) publish()
    }

    /** Every minute: the battery's temperature, in tenths of a °C. */
    internal fun temp(ctx: Context, boot: Long, tenths: Int) {
        if (tenths == Int.MIN_VALUE || !ready(ctx)) return
        if (synchronized(lock) { learner!!.temp(boot, tenths / 10.0, wallMs = System.currentTimeMillis()) }) {
            publish()
            if (boot - savedBoot >= SAVE_EVERY_NS) save(boot)
        }
    }

    /**
     * Every minute: Android's own network time (Android 13 on). It only teaches: it goes to the learner and nowhere else, never to [FlowTime]. Android asks for
     * it by itself, so nothing is sent. The clock counts on from Android's last check, so it is read between two looks at the boot clock.
     */
    internal fun osTime(ctx: Context) {
        if (Build.VERSION.SDK_INT < 33 || !ready(ctx)) return
        var lo = Long.MIN_VALUE; var hi = Long.MAX_VALUE
        try {
            val clock = SystemClock.currentNetworkTimeClock()
            for (i in 1..4) {
                val before = SystemClock.elapsedRealtime(); val utc = clock.millis(); val after = SystemClock.elapsedRealtime()
                if (after - before < hi - lo || i == 1) { lo = utc - after; hi = utc - before }
                if (lo == hi) break
            }
        } catch (e: Exception) {
            if (!osLogged) { osLogged = true; HoldAudit.log("OSTIME", "result" to "none", "why" to e.javaClass.simpleName) }
            return
        }
        if (hi - lo > 10) return      // the phone was busy: next minute
        val now = Session.nowBoot(); val slept = sleptNs()
        val f = synchronized(lock) { learner!!.osTime(lo, hi, now, slept) }
        if (!osLogged) { osLogged = true; HoldAudit.log("OSTIME", "result" to "served", "utc_minus_boot_ms" to lo, "width_ms" to hi - lo) }
        if (f == null) return
        val c = batteryC(ctx)
        synchronized(lock) { learner!!.temp(now, c, force = true, wallMs = System.currentTimeMillis()); learner!!.fix(f) }
        HoldAudit.log("OSTIME", "result" to "new", "utc_minus_boot_ms" to f.off / 1e6, "bound_ms" to f.boundNs / 1e6, "age_max_s" to (f.boundNs - HoldLearner.OS_BOUND_NS) / NtpFitter.HOLD_NS_PER_S)
        publish()
        save(now)
    }

    /** The phone's total time asleep in this boot. */
    internal fun sleptNs() = (SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()) * 1_000_000L

    // ---- Fresh time, from the clock threads ----

    /** A fix as it was measured: a round of internet time, or a satellite fit that passed the hold audit's reference rule. Returns at once. */
    fun fix(src: HoldSource, boot: Long, off: Long, boundNs: Double) {
        val slept = sleptNs()
        val wall = System.currentTimeMillis()
        val h = held
        HoldAudit.post { ctx -> if (ready(ctx)) onFix(ctx, HoldTimeFix(src, boot, off, boundNs, slept), h, wall) }
    }

    private fun onFix(ctx: Context, f: HoldTimeFix, h: Held?, wall: Long) {
        val c = batteryC(ctx)
        val s = synchronized(lock) {
            val l = learner!!
            l.temp(Session.nowBoot(), c, force = true, wallMs = System.currentTimeMillis())
            l.fix(f, h?.raw, h?.used, wall, swaps.whyLeft(h?.used))
        }
        if (held === h) held = null
        if (s != null) HoldAudit.log("LEARN", "src" to s.src, "hold_h" to s.holdHours, "miss_plain_ms" to s.missPlainMs, "miss_learnt_ms" to s.missLearntMs,
            "fix_err_ms" to s.fixErrMs, "low_c" to s.lowC, "high_c" to s.highC, "asleep" to s.asleep, "applied" to s.applied)
        publish()
        save(f.boot)
    }

    // ---- The restore ----

    /**
     * The saved fit [raw], corrected up to [now] if enough was learnt, else [raw] itself. Only for a fit that isn't in use yet. [sleptThen] is the phone's time
     * asleep when the fit was made; null (saved by an older version) leaves it uncorrected.
     */
    fun restored(ctx: Context, src: Source, raw: ClockFit, now: Long, sleptThen: Long?): ClockFit {
        if (sleptThen == null || !ready(ctx)) return raw
        val c = batteryC(ctx)
        var why: HoldLeft? = null
        val k = synchronized(lock) { learner!!.temp(now, c, force = true, wallMs = System.currentTimeMillis()); learner!!.correct(raw, now, sleptNs() - sleptThen).also { why = learner!!.left } }
        if (k == null) {
            why?.let { swaps.leave(raw, it) }
            HoldAudit.log("HOLD_FIX", "src" to src, "hold_h" to (now - raw.boot0) / 3.6e12, "left" to why, "asleep" to (sleptNs() - sleptThen).toDouble() / (now - raw.boot0))
            return raw
        }
        swaps.put(raw, k)
        val m = facts
        HoldAudit.log("HOLD_FIX", "src" to src, "hold_h" to (now - raw.boot0) / 3.6e12, "moved_ms" to k.movedMs, "err_was_ms" to raw.errAt(now) / 1e6, "err_ms" to k.fit.err0 / 1e6,
            "growth_ppm" to k.growthPpm, "mean_c" to k.span.mean, "low_c" to k.span.low, "high_c" to k.span.high, "unlogged_h" to k.span.gapNs / 3.6e12, "asleep" to k.asleep, "a" to m.a, "b" to m.b, "c" to m.c)
        return k.fit
    }

    /** After the restore has chosen: what flowtime holds from now on. */
    fun restoreDone(ctx: Context) {
        if (!ready(ctx)) return
        val f = FlowTime.fit()
        if (f != null && (f === FlowTime.gpsRestored || FlowTime.chosen == Source.NTP) && FlowTime.mode(Session.nowBoot()) == ClockMode.HOLD) held = Held(swaps.rawOf(f), f)
        publish()
    }

    /** What to save for [f]: a corrected fit is saved as it was measured, so the next restore corrects it once, from the start, and never twice. */
    fun rawOf(f: ClockFit): ClockFit = swaps.rawOf(f)
}
