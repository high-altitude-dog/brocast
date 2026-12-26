package org.beachsync.proto

import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssMeasurementsEvent
import android.location.GnssStatus
import android.location.LocationManager
import android.util.Log
import java.io.File
import kotlin.math.abs

/** The newest satellite orbits this phone has had from the station it follows (PearsEngine event 114), kept over a restart. */
object OrbitStore {
    /** BL-170 is not finished: off, the engine neither asks for orbits nor passes any on, and nothing is worked out or logged. */
    const val ON = false
    @Volatile var now: Orbits? = null
        private set
    private var loaded = false
    private fun file(ctx: Context) = File(ctx.filesDir, "orbits.bin")

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        runCatching { val f = file(ctx); if (f.length() in 1..10_000) now = Orbits.read(f.readBytes()) }
    }

    /** The engine has checked that the station signed it; what it says is checked again here. */
    @Synchronized
    fun take(ctx: Context, body: ByteArray) {
        loaded = true
        val o = Orbits.read(body) ?: return Log.w("BeachSync", "Satellite orbits not understood (${body.size} bytes)").let { }
        now = o
        runCatching { val f = file(ctx); val t = File(f.path + ".tmp"); t.writeBytes(body); t.renameTo(f) }
        Log.i("BeachSync", "Satellite orbits: ${o.size} satellites")
    }
}

/**
 * BL-170: what time it is by the few satellites heard, their orbits and the phone's last place (FewSats). ONLY LOGGED, every 10 s, next to the chip's own
 * GPS time and flowtime's, to show what it's worth on a real phone. It gives nothing to flowtime: that would be a timing change, and the user's to decide.
 * On the gnss thread, never the audio thread. The place is used here and forgotten: never logged, saved or sent, nor each satellite's own gap, from which
 * the place could be worked out.
 */
class OrbitTime(private val lm: LocationManager, private val log: CsvLog) {
    private var last = 0L
    private var first = 0L
    private var said = false

    fun restart() { last = 0L; first = 0L; said = false }

    /** [boot]: the boot-clock instant of the chip's clock reading, null while not known. [started]: the chip's own time is already setting GPS time. */
    @SuppressLint("MissingPermission")
    fun look(orbits: Orbits, event: GnssMeasurementsEvent, arrival: Long, boot: Long?, started: Boolean, note: ((String, String) -> Unit)?) {
        if (first == 0L) first = arrival
        if (boot == null || (last != 0L && arrival - last < EVERY_NS)) return
        val c = event.clock
        val heard = event.measurements.mapNotNull { m ->
            val sys = m.constellationType
            if (sys != GnssStatus.CONSTELLATION_GPS && sys != GnssStatus.CONSTELLATION_GALILEO) return@mapNotNull null
            if (m.hasCarrierFrequencyHz() && abs(m.carrierFrequencyHz - 1_575.42e6) > 2e6) return@mapNotNull null   // L1 and E1 only: one signal, one meaning of each state
            val cycle = FewSats.cycle(sys, m.state)
            if (cycle == 0L) null else FewSats.Heard(sys * 1000 + m.svid, c.timeNanos + Math.round(m.timeOffsetNanos), m.receivedSvTimeNanos, cycle, m.receivedSvTimeUncertaintyNanos.toDouble())
        }
        if (heard.isEmpty()) return
        last = arrival
        val l = try { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) } catch (_: Exception) { null } ?: return
        val ageS = maxOf(0L, arrival - l.elapsedRealtimeNanos) / 1e9
        val placeErrM = (if (l.hasAccuracy()) l.accuracy.toDouble() else 100.0) + ageS * GpsTime.FEW_MOVE_M_PER_S
        // The time known so far, for the cycles: flowtime's best source, else the phone's own clock, which is taken to be right to a day.
        val fit = listOfNotNull(FlowTime.gps, FlowTime.ntp, FlowTime.peer).minByOrNull { it.errAt(boot) }
        val utc = fit?.utcAt(boot) ?: (System.currentTimeMillis() * 1_000_000L)
        val guess = utc - GpsTime.GPS_EPOCH_UNIX_NS + orbits.leap * Orbits.SEC - c.timeNanos
        val a = FewSats.time(orbits, heard, guess, fit?.errAt(boot) ?: 1e14, Orbits.Place(l.latitude, l.longitude, if (l.hasAltitude()) l.altitude else 0.0), placeErrM)
        val chip = if (a != null && c.hasFullBiasNanos()) (a.offsetNs + c.fullBiasNanos + (if (c.hasBiasNanos()) c.biasNanos else 0.0)) / 1e3 else null
        val gps = FlowTime.gps
        val flow = if (a != null && gps != null) (c.timeNanos + a.offsetNs + GpsTime.GPS_EPOCH_UNIX_NS - orbits.leap * Orbits.SEC - gps.utcAt(boot)) / 1e3 else null
        val orbitsH = (utc - GpsTime.GPS_EPOCH_UNIX_NS - orbits.made * Orbits.SEC) / 3.6e12
        log.row(arrival, (arrival - first) / 1e9, heard.distinctBy { it.key }.size, a?.used?.size ?: 0, a?.whole ?: 0, a?.spreadNs?.div(1e3), a?.boundNs?.div(1e3), a?.left?.size ?: 0,
            orbitsH, ageS, if (l.hasAccuracy()) l.accuracy else null, chip, if (c.hasBiasUncertaintyNanos()) c.biasUncertaintyNanos else null, flow, gps?.let { it.errAt(boot) / 1e3 }, started, fit != null)
        if (a != null && a.used.size >= 2 && !said) {
            said = true
            note?.invoke("Satellite orbits: time from ${a.used.size} satellites, logged only", "±%.1f µs after %.0f s; they agree to %.1f µs; orbits %.0f h old; %s".format(java.util.Locale.US, a.boundNs / 1e3, (arrival - first) / 1e9,
                a.spreadNs / 1e3, orbitsH, if (started) "GPS time was already set" else "GPS time not set yet"))
        }
    }

    companion object {
        const val EVERY_NS = 10_000_000_000L
        const val HEADER = "arrival_boot_ns,listening_s,heard,used,whole_time,spread_us,bound_us,left_out,orbits_age_h,place_age_s,place_acc_m,minus_chip_us,chip_bias_unc_ns,minus_flow_gps_us,flow_gps_err_us,gps_time_set,clock_known"
    }
}
