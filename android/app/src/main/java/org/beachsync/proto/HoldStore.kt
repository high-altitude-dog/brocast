package org.beachsync.proto

import android.content.Context
import android.provider.Settings

/**
 * Keeps the last GPS fit across app restarts, so a reopened app can hold over from it (user, 7 Nov): when satellite time isn't back yet, the holdover
 * clock is used if its error is smaller than NTP's. The boot clock runs on while the app is closed, so the fit stays valid until the phone restarts;
 * its error bound keeps growing with time since the fix, and [FlowTime.reselect] hands over to NTP once that's better. Never touches the audio thread.
 */
object HoldStore {
    private const val PREFS = "hold"

    private fun bootCount(ctx: Context) = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)

    /**
     * Saves the current GPS and NTP fits, if there are any. Called when the app leaves the screen. NTP is kept too (2 Dec): a phone that only
     * ever had internet time, reopened with no internet and no GPS, otherwise had no fit at all, so flowtime was missing and nothing played.
     */
    @Synchronized
    fun save(ctx: Context) {
        val cur = FlowTime.gps
        // 7 Dec: a fit that was only restored is never saved again: the stored one stays as it was and ages out (FlowTime.restoredGpsUsable).
        val restoredOnly = cur != null && cur === FlowTime.gpsRestored
        val g = cur?.takeIf { !restoredOnly && it !== FlowTime.gpsSuspect && it !== FlowTime.gpsFewSat && !FlowTime.gpsVetoed }   // BL-001: a fit made before a stamp step is never kept; nor one failing the clock check; BL-169: nor a few-sat fit
        val n = FlowTime.ntp
        if (g == null && n == null) return
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val boot = bootCount(ctx)
        // The time asleep that belongs to each fit, for HoldLearn: a fit that is saved again keeps the one it had.
        val slept = HoldLearn.sleptNs(); val sameBoot = p.getInt("boot", -2) == boot
        fun sleptFor(k: String, f: ClockFit) = if (sameBoot && p.getLong(k + "boot0", 0L) == f.boot0) p.getLong(k + "slept", -1L) else slept
        val raw = n?.let { HoldLearn.rawOf(it) }   // a corrected fit is kept as it was measured, so it is never corrected twice
        val gSlept = g?.let { sleptFor("", it) }; val nSlept = raw?.let { sleptFor("ntp.", it) }
        val e = p.edit()
        if (restoredOnly && p.getInt("boot", -2) == boot) {
            for (k in KEYS) e.remove("ntp.$k")
        } else {
            // Cleared first, so a fit from an earlier boot can never be saved again under this boot's count.
            e.clear().putInt("boot", boot)
            if (g != null) put(e, "", g, gSlept!!)
        }
        if (raw != null) put(e, "ntp.", raw, nSlept!!)
        e.apply()
        val now = Session.nowBoot()
        HoldAudit.log("FIT_SAVE", "gps" to (g != null), "gps_err_ms" to (g?.errAt(now)?.div(1e6) ?: Double.NaN),
            "ntp" to (n != null), "ntp_err_ms" to (n?.errAt(now)?.div(1e6) ?: Double.NaN), "restored_only" to restoredOnly)
    }

    /** After a round of internet time. Not while a clock test has the clock cleared: the fits kept before it are the good ones. */
    fun saveRound(ctx: Context) { if (!TestRun.clockCleared) save(ctx) }

    private val KEYS = listOf("boot0", "off0", "slope", "err0", "growth", "slept")

    /** BL-001: forgets the saved GPS fit (a stamp step was seen, so it may be from the bad link). The saved NTP fit stays. */
    fun dropGps(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getLong("boot0", 0L) == 0L) return
        p.edit().remove("boot0").remove("off0").remove("slope").remove("err0").remove("growth").remove("slept").apply()
        HoldAudit.log("FIT_DROP", "what" to "gps")
    }

    /** Hold audit only: the saved GPS fit, if it was saved this boot. Read-only. */
    fun savedGps(ctx: Context): ClockFit? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getInt("boot", -2) != bootCount(ctx)) return null
        return get(p, "")
    }

    private fun put(e: android.content.SharedPreferences.Editor, k: String, f: ClockFit, slept: Long) {
        e.putLong(k + "slept", slept).putLong(k + "boot0", f.boot0).putLong(k + "off0", f.off0)
            .putLong(k + "slope", f.slope.toRawBits()).putLong(k + "err0", f.err0.toRawBits()).putLong(k + "growth", f.growth.toRawBits())
    }

    private fun slept(p: android.content.SharedPreferences, k: String) = p.getLong(k + "slept", -1L).takeIf { it >= 0 }

    private fun get(p: android.content.SharedPreferences, k: String): ClockFit? {
        val boot0 = p.getLong(k + "boot0", 0L)
        if (boot0 <= 0L || boot0 > Session.nowBoot()) return null
        return ClockFit(boot0, p.getLong(k + "off0", 0L), Double.fromBits(p.getLong(k + "slope", 0L)), Double.fromBits(p.getLong(k + "err0", 0L)), Double.fromBits(p.getLong(k + "growth", 0L)))
    }

    /** At app start: brings back the saved fits as holdover clocks, if the phone hasn't restarted since and that source has no fit yet. */
    fun restore(ctx: Context) {
        if (FlowTime.gps != null && FlowTime.ntp != null) return
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val boot = bootCount(ctx)
        if (boot < 0 || p.getInt("boot", -2) != boot) { HoldAudit.log("FIT_RESTORE", "result" to "other_boot", "saved_boot" to p.getInt("boot", -2)); return }
        val gpsBefore = FlowTime.gps; val ntpBefore = FlowTime.ntp
        // 7 Dec: a GPS fit over an hour old is not restored (its rate came from a minute of noisy samples on the moto: -562 ms after 4 h).
        if (FlowTime.gps == null) get(p, "")?.takeIf { FlowTime.restoredGpsUsable(it, Session.nowBoot()) }?.let {
            val f = HoldLearn.restored(ctx, Source.GPS, it, Session.nowBoot(), slept(p, ""))   // corrected once by what was learnt on this phone, before anything plays
            FlowTime.gpsRestored = f; FlowTime.gps = f
        }
        if (FlowTime.ntp == null) get(p, "ntp.")?.let { FlowTime.ntp = HoldLearn.restored(ctx, Source.NTP, it, Session.nowBoot(), slept(p, "ntp.")) }
        FlowTime.reselect(Session.nowBoot())
        HoldLearn.restoreDone(ctx)
        val now = Session.nowBoot()
        val sg = get(p, "")
        HoldAudit.log("FIT_RESTORE", "result" to "same_boot",
            "gps" to (gpsBefore == null && FlowTime.gps != null), "gps_age_s" to (sg?.let { (now - it.boot0) / 1e9 } ?: Double.NaN),
            "gps_err_ms" to (if (gpsBefore == null) FlowTime.gps?.errAt(now)?.div(1e6) ?: Double.NaN else Double.NaN),
            "gps_too_old" to (gpsBefore == null && sg != null && FlowTime.gps == null),
            "ntp" to (ntpBefore == null && FlowTime.ntp != null))
    }
}
