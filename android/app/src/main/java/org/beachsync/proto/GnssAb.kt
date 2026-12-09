package org.beachsync.proto

import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Test-bench A/B switches for faster GPS time on weak receivers (balcony test 8 Dec 2026, moto g32 vs Galaxy A16). All off by default and
 * remembered. Each run's event log names the arms ("GNSS A/B: ...") so runs can be told apart.
 *  - assistEveryStart: ask for assistance (time + PSDS) at every run start while online, not at most every 6 h.
 *  - netAid: ask the network location provider for fixes while the GPS has none; Android's GnssLocationProvider injects every network
 *    fix into the GNSS chip as position aiding (AOSP 13: "permanently passively listen to all network locations").
 *  - fewSat: GPS time from few satellites using the chip's elevation per satellite (range from elevation) against the chip's own clock, logged
 *    every 10 s; BL-169: with 2+ such satellites and a known position it also feeds a weaker GPS fit until the chip's own fit starts.
 */
object GnssAb {
    private const val PREFS = "gnss_ab"
    var assistEveryStart by mutableStateOf(false)
        private set
    var netAid by mutableStateOf(false)
        private set
    var fewSat by mutableStateOf(false)
        private set

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        assistEveryStart = p.getBoolean("assistEveryStart", false)
        netAid = p.getBoolean("netAid", false)
        fewSat = p.getBoolean("fewSat", false)
    }

    fun set(ctx: Context, key: String, v: Boolean) {
        when (key) { "assistEveryStart" -> assistEveryStart = v; "netAid" -> netAid = v; "fewSat" -> fewSat = v; else -> return }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(key, v).apply()
    }

    private fun onOff(b: Boolean) = if (b) "ON" else "off"

    /** One line for the run-start event: the arms, and Bluetooth on/off (8 Dec: turning Bluetooth off seemed to help the moto's fix). */
    fun line(ctx: Context) = "GNSS A/B: assist-every-start ${onOff(assistEveryStart)}, net-position-aid ${onOff(netAid)}, few-sat-time ${onOff(fewSat)}; Bluetooth ${bluetooth(ctx)}"

    fun bluetooth(ctx: Context): String = try {
        val a = ctx.getSystemService(BluetoothManager::class.java)?.adapter
        when { a == null -> "none"; a.isEnabled -> "on"; else -> "off" }
    } catch (e: SecurityException) { "unknown" }
}
