package org.beachsync.proto

import android.content.Context
import android.content.SharedPreferences
import android.os.Build

/** What the screens keep between starts and a run needs: read by MainActivity, and by [Listening] when there's no screen. */
internal object Saved {
    const val KEY_BOOT_COUNT = "bootCountSeen"
    const val KEY_URL = "url"
    const val KEY_STATION = "station"
    const val KEY_RELAY = "relay"
    const val KEY_POLICY = "policy"
    const val KEY_PITCH = "pitch"
    const val KEY_LAG = "lag"
    const val KEY_WOOFER_FLIP = "wooferFlip"
    const val KEY_WOOFER_EQ = "wooferEq"
    const val KEY_SATELLITES = "satellites"
    const val KEY_COUNTED = "counted"
    const val KEY_SHOW_COUNTRY = "showCountry"
    const val KEY_CAL = "cal."
    const val KEY_CAL_ASIDE = "calAside."
    const val KEY_NUDGE_MANUAL = "nudgeManual"
    const val KEY_NUDGE_PERIOD = "nudgePeriod"

    fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("proto", Context.MODE_PRIVATE)

    /** The key of the station in use, or "" for none. */
    fun station(ctx: Context): String = prefs(ctx).getString(KEY_STATION, "").orEmpty().trim().lowercase()

    fun policy(p: SharedPreferences) = when (p.getString(KEY_POLICY, "AUTO")) { "GPS" -> Policy.GPS_ONLY; "NTP" -> Policy.NTP_ONLY; "PEER" -> Policy.PEER_ONLY; else -> Policy.AUTO }
    fun nudgeMode(p: SharedPreferences) = if (p.getBoolean(KEY_NUDGE_MANUAL, false)) NudgeMode.MANUAL else NudgeMode.AUTO
    fun nudgePeriod(p: SharedPreferences): Double? = p.getFloat(KEY_NUDGE_PERIOD, -1f).let { if (it > 0f) it.toDouble() else null }
    /** The Woofer's settings (hand-off 78), with the bass equaliser (6 Dec 2026). Before it only the flip was kept from the old keys: the new default is the small-speaker preset. */
    fun woofer(p: SharedPreferences) = WooferParams.decode(p.getString(KEY_WOOFER_EQ, null)) ?: WooferParams.DEFAULT.copy(flip = p.getBoolean(KEY_WOOFER_FLIP, false))

    /** An output's delay as measured or set by ear on this phone, or null. */
    fun calibration(p: SharedPreferences, key: String): Calibration? {
        val v = p.getString(key, null)?.split("|") ?: return null
        val lag = v.getOrNull(0)?.toDoubleOrNull() ?: return null
        val source = v.getOrNull(3)?.let { n -> CalSource.entries.firstOrNull { it.name == n } } ?: CalSource.EARCUP
        return Calibration(lag, v.getOrNull(1)?.toDoubleOrNull() ?: 0.0, source, v.getOrNull(2)?.toLongOrNull() ?: 0L)
    }
    /** What the app's own table knows of this phone and output. */
    fun table(o: AudioOutput) = LatencyTable.lookup(RouteKey(Build.MODEL, if (o.external) o.key else "speaker"))

    /** Where a run's delay came from, for the event log. */
    fun lagSource(c: Calibration) = when (c.source) { CalSource.NONE -> "not measured"; CalSource.BY_EAR -> "adjusted by ear"; else -> c.source.name.lowercase() }

    /** After a device reboot (Settings.Global.BOOT_COUNT changed) the test-bench keys go back to their defaults; nothing else is touched. */
    fun resetBenchAfterReboot(ctx: Context) {
        val boot = try { android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) } catch (_: Exception) { -1 }
        if (boot < 0) return
        val p = prefs(ctx)
        val last = p.getInt(KEY_BOOT_COUNT, -1)
        val e = p.edit().putInt(KEY_BOOT_COUNT, boot)
        if (BenchReset.shouldReset(boot, last)) BenchReset.KEYS.forEach { e.remove(it) }
        e.apply()
    }
}
