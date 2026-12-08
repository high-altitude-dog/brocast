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
    fun save(ctx: Context) {
        val g = FlowTime.gps?.takeIf { it !== FlowTime.gpsSuspect && !FlowTime.gpsVetoed }   // BL-001: a fit made before a stamp step is never kept; nor one failing the clock check
        val n = FlowTime.ntp
        if (g == null && n == null) return
        // Cleared first, so a fit from an earlier boot can never be saved again under this boot's count.
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().putInt("boot", bootCount(ctx))
        if (g != null) put(e, "", g)
        if (n != null) put(e, "ntp.", n)
        e.apply()
    }

    /** BL-001: forgets the saved GPS fit (a stamp step was seen, so it may be from the bad link). The saved NTP fit stays. */
    fun dropGps(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getLong("boot0", 0L) == 0L) return
        p.edit().remove("boot0").remove("off0").remove("slope").remove("err0").remove("growth").apply()
    }

    private fun put(e: android.content.SharedPreferences.Editor, k: String, f: ClockFit) {
        e.putLong(k + "boot0", f.boot0).putLong(k + "off0", f.off0)
            .putLong(k + "slope", f.slope.toRawBits()).putLong(k + "err0", f.err0.toRawBits()).putLong(k + "growth", f.growth.toRawBits())
    }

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
        if (boot < 0 || p.getInt("boot", -2) != boot) return
        if (FlowTime.gps == null) get(p, "")?.let { FlowTime.gps = it }
        if (FlowTime.ntp == null) get(p, "ntp.")?.let { FlowTime.ntp = it }
        FlowTime.reselect(Session.nowBoot())
    }
}
