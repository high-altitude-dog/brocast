package org.beachsync.proto

import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssClock
import android.location.GnssMeasurement
import android.location.GnssMeasurementRequest
import android.location.GnssMeasurementsEvent
import android.location.GnssStatus
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.util.concurrent.Executor
import kotlin.math.sqrt

/**
 * GPS time from the chip's raw clock reports (GnssClock), once per second:
 *   GPS time = TimeNanos - (FullBiasNanos + BiasNanos);  UTC = GPS time + 315,964,800 s - leap seconds.
 * "Gold" phones also say which boot-clock instant that reading belongs to (elapsedRealtimeNanos).
 * "Silver" phones don't, so the sample is stamped when it arrives, which adds the delivery delay.
 */
class GpsTime(ctx: Context, private val log: CsvLog?, private val diagLog: CsvLog? = null) {
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val thread = HandlerThread("gnss").apply { start() }
    private val handler = Handler(thread.looper)
    private val exec = Executor { handler.post(it) }
    private var fitter = GpsFitter()   // used only on the gnss thread

    /** True while the GPS engine is asked to run. "Use satellites" can turn it on and off at any point. */
    @Volatile var active = false
        private set

    val chip: String = lm.gnssHardwareModelName ?: "unknown"
    val reportsRaw: Boolean = lm.gnssCapabilities.hasMeasurements()

    @Volatile var status = "starting"
    @Volatile var gold: Boolean? = null
    @Volatile var epochs = 0
    @Volatile var used = 0
    @Volatile var seen = 0
    @Volatile var lastBoot = 0L
    @Volatile var rmsNs = Double.NaN
    @Volatile var fitN = 0
    @Volatile var rejected = 0
    @Volatile var rejectedNoFix = 0   // clock reports ignored because the chip had no satellites in use and gave no uncertainty
    @Volatile var resets = 0
    @Volatile var deliveryMs = Double.NaN
    /** What the chip says about itself, for the Satellites screen. Written on the gnss thread, read by the UI. */
    @Volatile var erUncNs = Double.NaN        // the chip's declared uncertainty of its boot-clock stamp, 1 sigma
    @Volatile var biasUncNs = Double.NaN      // how well the satellites agree on the clock bias
    @Volatile var leapFromChip: Boolean? = null
    @Volatile var sats: List<Sat> = emptyList()
    /** Samples the fitter has been given, ever. The warm-up watches it to see "one sample accepted". */
    @Volatile var accepted = 0
        private set
    /** From the latest raw-measurement report (updated about once a second): satellites with time-of-week decoded, and the strongest C/N0. */
    @Volatile var towSats = 0
        private set
    @Volatile var bestCn0 = Float.NaN
        private set


    private fun extra(command: String): Boolean =
        try { lm.sendExtraCommand(LocationManager.GPS_PROVIDER, command, null) } catch (e: Exception) { false }

    /**
     * Asks the phone to refresh the receiver's assistance data (docs/gnss-indoor-research.md, recommendation 3): the time, then the
     * orbits (PSDS; older HALs call it XTRA, tried only if PSDS says no). Framework calls, no Play Services. Never delete_aiding_data.
     * Blocking and small: call it off the UI and audio threads. Returns the results for the event log.
     */
    fun requestAssistance(): String {
        val time = extra("force_time_injection")
        val psds = extra("force_psds_injection")
        val xtra = if (psds) "not needed" else extra("force_xtra_injection").toString()
        return "time $time, PSDS $psds, XTRA $xtra"
    }

    private val measurements = object : GnssMeasurementsEvent.Callback() {
        override fun onGnssMeasurementsReceived(event: GnssMeasurementsEvent) {
            val arrival = SystemClock.elapsedRealtimeNanos()
            val verdict = onClock(event.clock, arrival)
            diagnose(event, arrival, verdict)
        }
    }

    private val satellites = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) {
            var u = 0
            for (i in 0 until s.satelliteCount) if (s.usedInFix(i)) u++
            used = u; seen = s.satelliteCount
            // Chips list a satellite once per signal (GPS L1 and L5, for example): one mark per satellite, the strongest signal, in use if any is.
            sats = (0 until s.satelliteCount).groupBy { s.getConstellationType(it) * 1000 + s.getSvid(it) }.values.map { idx ->
                val best = idx.maxByOrNull { s.getCn0DbHz(it) }!!
                Sat(s.getSvid(best), s.getConstellationType(best), s.getAzimuthDegrees(best), s.getElevationDegrees(best), s.getCn0DbHz(best), idx.any { s.usedInFix(it) })
            }
        }
    }

    // The GNSS engine only runs while someone asks for position fixes. The fix is kept in memory only, for the Satellites screen's map
    // (hand-off 42): never logged, saved or sent.
    private val fixes = LocationListener { l -> position = l.latitude to l.longitude; accuracyM = if (l.hasAccuracy()) l.accuracy else Float.NaN }

    /** The last fix's horizontal accuracy in metres (68 %), for the event log. NaN before a fix. The position itself is never logged. */
    @Volatile var accuracyM = Float.NaN
        private set

    /** This phone's latitude and longitude in degrees from the last fix, null before one. In memory only. */
    @Volatile var position: Pair<Double, Double>? = null
        private set

    /** The caller must already hold location permission. A restart begins a fresh fit; the last one carries on as holdover. */
    @SuppressLint("MissingPermission")
    fun start() {
        if (active) return
        handler.post { fitter = GpsFitter() }
        lastBoot = 0L
        active = true
        val req = GnssMeasurementRequest.Builder().setFullTracking(true).build()
        lm.registerGnssMeasurementsCallback(req, exec, measurements)
        lm.registerGnssStatusCallback(exec, satellites)
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, fixes, thread.looper)
        status = when {
            !reportsRaw -> "this phone does not report raw GNSS clocks"
            !lm.isLocationEnabled -> "Location is off in the phone's settings"
            else -> "waiting for satellites"
        }
    }

    /** Stops the GPS engine straight away. FlowTime keeps the last fit, which carries on as the holdover clock. */
    fun stop() {
        if (!active) return
        active = false
        lm.unregisterGnssMeasurementsCallback(measurements)
        lm.unregisterGnssStatusCallback(satellites)
        lm.removeUpdates(fixes)
        used = 0; seen = 0
        status = "off"
    }

    fun close() {
        stop()
        thread.quitSafely()
    }

    private fun onClock(c: GnssClock, arrival: Long): String {
        if (!active) return "inactive"   // a report already queued when the switch went off
        epochs++
        if (!c.hasFullBiasNanos()) { status = "waiting for GPS time"; return "no_full_bias" }
        val biasUnc = if (c.hasBiasUncertaintyNanos()) c.biasUncertaintyNanos else 0.0
        // A chip with no satellites in use and no uncertainty to report has no time solution, and its clock can be a whole second out
        // (seen on a Pixel 10 Pro on 2 Nov 2026: 1.03 s behind for three minutes). Ignore those reports and carry on from the last fit.
        if (used == 0 && biasUnc <= 0.0) { rejectedNoFix++; status = "no satellites in use: ignoring the chip's clock"; return "no_sats_in_use_no_bias_unc" }
        if (biasUnc > 1e6) { status = "GPS time still rough (±%.1f ms)".format(biasUnc / 1e6); return "bias_unc_over_1ms" }
        val leap = if (c.hasLeapSecond()) c.leapSecond else 18
        val bias = if (c.hasBiasNanos()) c.biasNanos else 0.0
        val utc = c.timeNanos - c.fullBiasNanos - Math.round(bias) + GPS_EPOCH_UNIX_NS - leap * 1_000_000_000L
        if (!gpsDateValid(utc)) { status = "waiting for GPS date"; return "gps_date_invalid" }
        val isGold = c.hasElapsedRealtimeNanos()
        gold = isGold
        leapFromChip = c.hasLeapSecond()
        val boot = if (isGold) c.elapsedRealtimeNanos else arrival
        val off = utc - boot
        val erUnc = if (isGold && c.hasElapsedRealtimeUncertaintyNanos()) c.elapsedRealtimeUncertaintyNanos else 0.0
        val before = FlowTime.gps
        val resid = if (before != null) (off - (before.utcAt(boot) - boot)).toDouble() else Double.NaN
        val link = if (isGold) 0.0 else GpsFitter.SILVER_LINK_NS
        erUncNs = erUnc; biasUncNs = biasUnc
        val fit = fitter.add(boot, off, sqrt(biasUnc * biasUnc + erUnc * erUnc), before, link)
        if (fit != null) FlowTime.gps = fit
        val line = fitter.last
        rmsNs = line?.rms ?: Double.NaN
        fitN = line?.n ?: 0
        rejected = fitter.rejected; resets = fitter.resets
        lastBoot = boot
        FlowTime.gpsSampleBoot = boot
        deliveryMs = (arrival - boot) / 1e6
        accepted++
        status = if (FlowTime.gps == null) "collecting samples" else "tracking"
        log?.row(boot, off, isGold, biasUnc, erUnc, leap, c.hasLeapSecond(), resid,
            c.hardwareClockDiscontinuityCount, arrival - boot)
        return "accepted"
    }

    // Diagnostics only (docs/gnss-indoor-research.md, recommendation 1): reads the event, never feeds the fitter. gnss thread only.
    private val cn0 = FloatArray(128)
    private val svKeys = IntArray(128)
    private val towKeys = IntArray(128)
    private val perSys = IntArray(8)
    private var lastDiagBoot = 0L

    /** One-line summary for the Satellites screen (shown only with Test features on). */
    @Volatile var diagLine = ""

    private fun diagnose(event: GnssMeasurementsEvent, arrival: Long, verdict: String) {
        if (lastDiagBoot != 0L && arrival - lastDiagBoot < 1_000_000_000L) return
        lastDiagBoot = arrival
        java.util.Arrays.fill(perSys, 0)
        var n = 0; var nSv = 0; var tow = 0; var nTow = 0; var gal = 0; var bds = 0; var glo = 0
        for (m in event.measurements) {
            val sys = m.constellationType.coerceIn(0, 7)
            val key = sys * 1000 + m.svid
            var dup = false
            for (i in 0 until nSv) if (svKeys[i] == key) { dup = true; break }
            if (!dup && nSv < svKeys.size) { svKeys[nSv++] = key; perSys[sys]++ }
            if (n < cn0.size) cn0[n++] = m.cn0DbHz.toFloat()
            val st = m.state
            if (st and (GnssMeasurement.STATE_TOW_DECODED or GnssMeasurement.STATE_TOW_KNOWN) != 0) {
                tow++
                var seenTow = false   // warm-up counts satellites, not signals
                for (i in 0 until nTow) if (towKeys[i] == key) { seenTow = true; break }
                if (!seenTow && nTow < towKeys.size) towKeys[nTow++] = key
            }
            if (sys == GnssStatus.CONSTELLATION_GALILEO && st and (GnssMeasurement.STATE_GAL_E1C_2ND_CODE_LOCK or GnssMeasurement.STATE_GAL_E1B_PAGE_SYNC) != 0) gal++
            if (sys == GnssStatus.CONSTELLATION_BEIDOU && st and (GnssMeasurement.STATE_BDS_D2_BIT_SYNC or GnssMeasurement.STATE_BDS_D2_SUBFRAME_SYNC) != 0) bds++
            if (sys == GnssStatus.CONSTELLATION_GLONASS && st and (GnssMeasurement.STATE_GLO_TOD_DECODED or GnssMeasurement.STATE_GLO_TOD_KNOWN) != 0) glo++
        }
        java.util.Arrays.sort(cn0, 0, n)
        val best = if (n >= 1) cn0[n - 1] else Float.NaN
        val fourth = if (n >= 4) cn0[n - 4] else Float.NaN
        val median = if (n >= 1) cn0[n / 2] else Float.NaN
        towSats = nTow; bestCn0 = best
        if (diagLog == null) return
        val c = event.clock
        val fullBias = c.hasFullBiasNanos()
        val unc = if (c.hasBiasUncertaintyNanos()) c.biasUncertaintyNanos else Double.NaN
        diagLog.row(arrival, fullBias, unc, c.hasLeapSecond(), nSv, used, n, tow, gal, bds, glo, best, fourth, median,
            perSys[1], perSys[2], perSys[3], perSys[4], perSys[5], perSys[6], perSys[7], verdict)
        diagLine = "TOW $tow · best ${if (best.isNaN()) "-" else best.toInt()} dB-Hz · 4th ${if (fourth.isNaN()) "-" else fourth.toInt()}" +
            if (!fullBias) " · clock: no full bias" else " · clock ok"
    }


    companion object {
        const val GPS_EPOCH_UNIX_NS = 315_964_800_000_000_000L   // 6 Jan 1980, in Unix-epoch ns
    }
}

/** One satellite in view, as the chip reports it. [system] is a GnssStatus.CONSTELLATION_* value. */
class Sat(val svid: Int, val system: Int, val azimuthDeg: Float, val elevationDeg: Float, val cn0DbHz: Float, val used: Boolean) {
    val letter get() = when (system) { 1 -> 'G'; 2 -> 'S'; 3 -> 'R'; 4 -> 'J'; 5 -> 'C'; 6 -> 'E'; 7 -> 'I'; else -> '?' }
    // QZSS reports PRN 193 and up; its own numbering (J01...) is that minus 192, as the satellite table has it.
    val label get() = "$letter%02d".format(if (system == 4 && svid > 192) svid - 192 else svid)
    val systemName get() = when (system) { 1 -> "GPS"; 2 -> "SBAS"; 3 -> "GLONASS"; 4 -> "QZSS"; 5 -> "BeiDou"; 6 -> "Galileo"; 7 -> "NavIC"; else -> "Other" }
}
