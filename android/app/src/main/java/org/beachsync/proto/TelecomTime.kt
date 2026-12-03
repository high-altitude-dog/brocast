package org.beachsync.proto

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/**
 * The "Telecom" clock of the Clock diagnosis tile (diagnostics only: flowtime never uses it).
 *
 * Why this is the phone's wall clock and not NITZ itself: Android has no public API that returns the mobile network's NITZ time.
 * ServiceState's NITZ fields and TelephonyManager's NITZ hooks are hidden/system-only, and SystemClock.currentNetworkTimeClock()
 * (API 33+) is the NTP-derived "network time" from NetworkTimeUpdateService (time.android.com), not NITZ. What a normal app can read
 * is the wall clock that the system's time detector sets. With automatic time on, AOSP's default source priority is "telephony"
 * (NITZ) first, then "network" (NTP), so on most phones with a SIM and signal the wall clock was last set from NITZ, to about a second
 * (NITZ carries whole seconds and the detector only resets the clock when it is out by more than a threshold). It can equally have
 * been set by NTP, GNSS (some OEMs) or by hand, and it is read at 1 ms resolution, so it is labelled "Phone clock", not NITZ.
 * No permission is needed.
 */
object TelecomTime {
    /** UTC ns at boot-clock instant [boot], from the wall clock read back-to-back with the boot clock. 1 ms resolution. */
    fun utcAt(boot: Long): Long {
        val b0 = SystemClock.elapsedRealtimeNanos()
        val wallMs = System.currentTimeMillis()
        val b1 = SystemClock.elapsedRealtimeNanos()
        val pairBoot = b0 + (b1 - b0) / 2
        return wallMs * 1_000_000L - (pairBoot - boot)
    }

    /** True when the phone sets its own clock (automatic date and time), false when set by hand, null if unreadable. */
    fun autoTime(ctx: Context): Boolean? =
        try { Settings.Global.getInt(ctx.contentResolver, Settings.Global.AUTO_TIME) != 0 } catch (_: Exception) { null }
}
