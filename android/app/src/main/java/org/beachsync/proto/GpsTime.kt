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
class GpsTime(ctx: Context, private val log: CsvLog?, private val diagLog: CsvLog? = null, private val guardLog: CsvLog? = null) {
    private val appCtx = ctx.applicationContext
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val thread = HandlerThread("gnss").apply { start() }
    private val handler = Handler(thread.looper)
    private val exec = Executor { handler.post(it) }
    private var fitter = GpsFitter()   // used only on the gnss thread

    /** Event-log hook for every guard trigger (BL-001 stamp step, start gate, BL-006 leap): (text, detail). Session sets it; IdleClock doesn't. */
    @Volatile var onNote: ((String, String) -> Unit)? = null
    // BL-001 / BL-006 state, gnss thread only (reset by start()).
    private var guard = StampGuard()
    private var link = StampLink()       // per engine registration: the chip re-latches its stamp when the engine restarts
    private var fitStarted = false        // this session's fitter has made a fit: the start gate no longer applies
    private var gateLogged = false
    private var lastRestartBoot = 0L
    private var engineRestarts = 0
    private var leapMissingLogged: Boolean? = null
    private var published: ClockFit? = null   // the last fit this session put in FlowTime.gps
    @Volatile private var gen = 0             // start/stop generation, so a delayed re-registration can't outlive a stop
    /** Times the chip's boot-clock link was found to step this session (BL-001), for the screens and status. */
    @Volatile var stampSteps = 0
        private set
    /** Arrival minus stamp of the last Gold report, ns (Long.MIN_VALUE before one); the session's band centre, ns (null before one). */
    @Volatile var lastArrivalMinusStamp = Long.MIN_VALUE
        private set
    @Volatile var stampBand: Long? = null
        private set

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
            val tow = towCount(event)
            towSats = tow
            val verdict = onClock(event.clock, arrival, tow)
            diagnose(event, arrival, verdict)
        }
    }

    /** Satellites (not signals) with time of week, or GLONASS time of day, decoded or known, in this report. */
    private fun towCount(event: GnssMeasurementsEvent): Int {
        var k = 0
        for (m in event.measurements) {
            val st = m.state
            val ok = st and (GnssMeasurement.STATE_TOW_DECODED or GnssMeasurement.STATE_TOW_KNOWN) != 0 ||
                (m.constellationType == GnssStatus.CONSTELLATION_GLONASS && st and (GnssMeasurement.STATE_GLO_TOD_DECODED or GnssMeasurement.STATE_GLO_TOD_KNOWN) != 0)
            if (!ok) continue
            val key = m.constellationType * 1000 + m.svid
            var dup = false
            for (i in 0 until k) if (towGate[i] == key) { dup = true; break }
            if (!dup && k < towGate.size) towGate[k++] = key
        }
        clockKeys = towGate.copyOf(k)   // 1 Hz, off the audio thread
        return k
    }
    private val towGate = IntArray(128)
    /** Satellites (constellation*1000+svid) whose time of week the clock is using right now: in use for time even when the chip reports no position fix. */
    @Volatile private var clockKeys = IntArray(0)

    private fun guardRow(arrival: Long, kind: String, d: Long, detail: String) {
        guardLog?.row(arrival, kind, if (d == Long.MIN_VALUE) null else d, guard.band, used, towSats, leapFromChip, engineRestarts, quoteCsv(detail))
        android.util.Log.w(TAG, "$kind: $detail")
    }

    private fun quoteCsv(s: String) = "\"" + s.replace("\"", "\"\"") + "\""

    /**
     * BL-001 recovery: stop the receiver and ask again 2 s later (a warm start: never delete_aiding_data), at most [MAX_RESTARTS] times a
     * session and once a minute. The satellite-status callback stays on, so the screens keep their sky.
     */
    @SuppressLint("MissingPermission")
    private fun restartEngine(arrival: Long): Boolean {
        if (!active || engineRestarts >= MAX_RESTARTS || (lastRestartBoot != 0L && arrival - lastRestartBoot < 60_000_000_000L)) return false
        engineRestarts++; lastRestartBoot = arrival
        val g = gen
        try { lm.unregisterGnssMeasurementsCallback(measurements); lm.removeUpdates(fixes) } catch (_: Exception) { }
        handler.postDelayed({
            if (!active || gen != g) return@postDelayed
            link = StampLink()
            try {
                lm.registerGnssMeasurementsCallback(GnssMeasurementRequest.Builder().setFullTracking(true).build(), exec, measurements)
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, fixes, thread.looper)
            } catch (e: Exception) { status = "satellites could not restart: ${e.message}" }
        }, 2000L)
        return true
    }

    /** A step or impossible stamp: hold samples, keep the fit as this run's holdover but mark it suspect, restart the receiver. */
    private fun stampTrigger(arrival: Long, d: Long, why: String) {
        stampSteps++
        val f = FlowTime.gps
        val suspect = f != null && f === published
        if (suspect) FlowTime.gpsSuspect = f
        HoldStore.dropGps(appCtx)   // a fit saved earlier this session may be from the bad link: never restore it
        fitter = GpsFitter(); fitStarted = false; gateLogged = false
        val restarted = restartEngine(arrival)
        val text = "GPS boot-clock link stepped: samples held, " + (if (restarted) "satellites restarted" else "restart limit reached")
        val detail = "$why; arrival-stamp ${fmtMs(d)} ms, band ${guard.band?.let { fmtMs(it) } ?: "none"} ms; " +
            (if (suspect) "this run's GPS fit kept as holdover for this run only" else "no fit from this session") +
            "; restarts $engineRestarts of $MAX_RESTARTS"
        guardRow(arrival, if (why.startsWith("stamp before")) "negative" else "step", d, detail)
        onNote?.invoke(text, detail)
    }

    /**
     * The chip's stamp was found synthetic (StampLink): from now on this engine session pairs reports with their arrival. A fit already
     * published from the synthetic stamps carries the latch error: it is kept for this run only as suspect holdover and never saved.
     */
    private fun onSyntheticStamp(arrival: Long) {
        val f = FlowTime.gps
        val suspect = f != null && f === published
        if (suspect) { FlowTime.gpsSuspect = f; HoldStore.dropGps(appCtx) }
        if (fitStarted) { fitter = GpsFitter(); fitStarted = false; gateLogged = false }
        val detail = "UTC minus the chip's elapsedRealtimeNanos is flat to ${StampLink.FLAT_NS} ns over ${StampLink.WINDOW} reports: the chip computes " +
            "its stamp from its own GPS time, so its start-up time error stays in it. Reports are paired with their arrival minus the delivery " +
            "delay measured on this session's first reports, ${link.dRef?.let { fmtMs(it) } ?: "-"} ms" + (if (suspect) "; the fit made before is kept for this run only" else "")
        guardRow(arrival, "synthetic_stamp", lastArrivalMinusStamp, detail)
        onNote?.invoke("GPS chip's clock stamp is synthetic: using arrival time", detail)
    }

    private fun fmtMs(ns: Long) = String.format(java.util.Locale.US, "%.1f", ns / 1e6)
    private fun fmtUs(ns: Long) = String.format(java.util.Locale.US, "%.0f", ns / 1e3)

    private val satellites = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(s: GnssStatus) {
            var u = 0
            for (i in 0 until s.satelliteCount) if (s.usedInFix(i)) u++
            used = u; seen = s.satelliteCount
            // Chips list a satellite once per signal (GPS L1 and L5, for example): one mark per satellite, the strongest signal, in use if any is.
            sats = (0 until s.satelliteCount).groupBy { s.getConstellationType(it) * 1000 + s.getSvid(it) }.values.map { idx ->
                val best = idx.maxByOrNull { s.getCn0DbHz(it) }!!
                Sat(s.getSvid(best), s.getConstellationType(best), s.getAzimuthDegrees(best), s.getElevationDegrees(best), s.getCn0DbHz(best), idx.any { s.usedInFix(it) } || clockKeys.contains(s.getConstellationType(best) * 1000 + s.getSvid(best)))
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
        handler.post {
            fitter = GpsFitter(); guard = StampGuard(); link = StampLink(); fitStarted = false; gateLogged = false
            engineRestarts = 0; lastRestartBoot = 0L; leapMissingLogged = null; published = null
        }
        lastBoot = 0L
        gen++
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
        gen++
        lm.unregisterGnssMeasurementsCallback(measurements)
        lm.unregisterGnssStatusCallback(satellites)
        lm.removeUpdates(fixes)
        used = 0; seen = 0
        status = "off"
        // BL-001 fix 4: a fit made before a stamp step never carries past its GPS session (it caused the 715 ms alarm and 727 ms jump in the next run).
        val s = FlowTime.gpsSuspect
        if (s != null && FlowTime.gps === s) {
            FlowTime.gps = null
            FlowTime.gpsSuspect = null
            val detail = "GPS session ended with the fit made before the boot-clock link stepped; it is not kept as holdover"
            guardLog?.row(SystemClock.elapsedRealtimeNanos(), "suspect_dropped", null, null, 0, towSats, leapFromChip, engineRestarts, quoteCsv(detail))
            android.util.Log.w(TAG, "suspect_dropped: $detail")
            onNote?.invoke("Suspect GPS holdover dropped", detail)
        }
    }

    fun close() {
        stop()
        thread.quitSafely()
    }

    private fun onClock(c: GnssClock, arrival: Long, tow: Int): String {
        if (!active) return "inactive"   // a report already queued when the switch went off
        epochs++
        if (!c.hasFullBiasNanos()) { status = "waiting for GPS time"; return "no_full_bias" }
        val biasUnc = if (c.hasBiasUncertaintyNanos()) c.biasUncertaintyNanos else 0.0
        val chipStamped = c.hasElapsedRealtimeNanos()
        // Root cause of the moto g32's 189-720 ms errors (StampLink in Flow.kt): check the chip's stamp on every report, rough ones included,
        // so the delivery delay is measured while the chip's latch is fresh (rough reports come before its time correction). Until 8 reports
        // and the first fine one have been seen, nothing reaches the fitter.
        if (chipStamped) {
            val hasLeap0 = c.hasLeapSecond()
            val utc0 = c.timeNanos - c.fullBiasNanos - Math.round(if (c.hasBiasNanos()) c.biasNanos else 0.0) + GPS_EPOCH_UNIX_NS - (if (hasLeap0) c.leapSecond else 18) * 1_000_000_000L
            lastArrivalMinusStamp = arrival - c.elapsedRealtimeNanos
            val was = link.kind
            val k = link.add(utc0 - c.elapsedRealtimeNanos, arrival - c.elapsedRealtimeNanos, rough = biasUnc <= 0.0 || biasUnc > 1e6)
            if (k == StampLink.Kind.SYNTHETIC && was != StampLink.Kind.SYNTHETIC) onSyntheticStamp(arrival)
            if (k == StampLink.Kind.PROBING) { status = "checking the chip's clock stamps"; return "link_probe" }
        }
        // A chip with no satellites in use and no uncertainty to report has no time solution, and its clock can be a whole second out
        // (seen on a Pixel 10 Pro on 2 Nov 2026: 1.03 s behind for three minutes). Ignore those reports and carry on from the last fit.
        if (used == 0 && biasUnc <= 0.0) { rejectedNoFix++; status = "no satellites in use: ignoring the chip's clock"; return "no_sats_in_use_no_bias_unc" }
        if (biasUnc > 1e6) { status = "GPS time still rough (±%.1f ms)".format(biasUnc / 1e6); return "bias_unc_over_1ms" }
        val hasLeap = c.hasLeapSecond()
        val leap = if (hasLeap) c.leapSecond else 18
        val bias = if (c.hasBiasNanos()) c.biasNanos else 0.0
        val utc = c.timeNanos - c.fullBiasNanos - Math.round(bias) + GPS_EPOCH_UNIX_NS - leap * 1_000_000_000L
        if (!gpsDateValid(utc)) { status = "waiting for GPS date"; return "gps_date_invalid" }
        // A synthetic stamp is not used: the report is paired with its arrival minus the measured delivery delay, like a Silver phone's.
        val synthetic = chipStamped && link.kind == StampLink.Kind.SYNTHETIC
        val isGold = chipStamped && !synthetic
        gold = isGold
        leapFromChip = hasLeap
        val boot = if (isGold) c.elapsedRealtimeNanos else if (synthetic) link.bootOf(arrival) else arrival
        val d = if (chipStamped) arrival - c.elapsedRealtimeNanos else 0L
        // BL-001 fixes 1-2: the chip's boot-clock link (Gold only; a Silver stamp is the arrival itself).
        if (isGold) {
            lastArrivalMinusStamp = d
            // A step must be confirmed by the fit (5 Dec): how far this report's UTC-boot is from the trusted GPS fit, null with none.
            val tf = FlowTime.gps
            val fitMoved = if (tf != null && tf !== FlowTime.gpsSuspect) kotlin.math.abs(utc - boot - (tf.utcAt(boot) - boot)) else null
            when (guard.check(d, fitMoved)) {
                StampGuard.Verdict.NEGATIVE -> { stampTrigger(arrival, d, "stamp before arrival (impossible)"); status = "GPS clock link wrong: restarting satellites"; return "stamp_negative" }
                StampGuard.Verdict.STEP -> { stampTrigger(arrival, d, "arrival-stamp left its band on 3 reports in a row"); status = "GPS clock link stepped: restarting satellites"; return "stamp_step" }
                StampGuard.Verdict.OUT -> { guardRow(arrival, "out_of_band", d, "report skipped (one-off or start of a step)"); return "stamp_out_of_band" }
                StampGuard.Verdict.HOLDING -> {
                    if (restartEngine(arrival)) { guardRow(arrival, "restart_again", d, "still out of band a minute after the last restart"); onNote?.invoke("Satellites restarted again: GPS clock link still out of band", "arrival-stamp ${fmtMs(d)} ms, band ${guard.band?.let { fmtMs(it) } ?: "none"} ms; restarts $engineRestarts of $MAX_RESTARTS") }
                    status = "GPS clock link out of band: waiting"; return "stamp_holding"
                }
                StampGuard.Verdict.RECOVERED -> {
                    val detail = "arrival-stamp ${fmtMs(d)} ms, band ${guard.band?.let { fmtMs(it) } ?: "none"} ms; a fresh fit starts (needs 4 satellites in use with time decoded)"
                    guardRow(arrival, "recovered", d, detail); onNote?.invoke("GPS clock link back in band", detail)
                }
                StampGuard.Verdict.JITTER -> guardRow(arrival, "jitter", d,
                    "arrival-stamp out of band on 3+ reports but UTC-boot within ${fmtUs(fitMoved ?: 0L)} us of the fit: report used, no restart (jitter ${guard.jitters})")
                StampGuard.Verdict.OK -> { }
            }
        }
        // BL-001 fix 3: a fit only starts from a real time solution: at least 4 satellites in use and 4 with time of week decoded.
        // (The bad fit on 3 Dec began from rough time with none in use.) Once this session's fit has started, the gate no longer applies.
        // BL-096: some chips (Moto g32) never report satellites "in use" without a position fix. Time-only receivers pass when 4 have time decoded
        // and the chip's own bias uncertainty is tight (200 us); the 1 ms check above still applies.
        val usedOk = used >= START_SATS || (c.hasBiasUncertaintyNanos() && biasUnc > 0.0 && biasUnc <= 200_000.0)
        if (!fitStarted && (!usedOk || tow < START_SATS)) {
            if (!gateLogged) { gateLogged = true; guardRow(arrival, "start_gate", if (isGold) d else Long.MIN_VALUE, "fit waits: $used in use, $tow with time decoded (needs $START_SATS each)") }
            status = "waiting for $START_SATS satellites with time decoded ($used in use, $tow decoded)"
            return "start_gate"
        }
        // BL-006: no leap second from the chip means the 18 s default: trusted less (more error), and every change is logged.
        if (leapMissingLogged != !hasLeap) {
            if (leapMissingLogged != null || !hasLeap) {
                val detail = if (!hasLeap) "chip gave no leap second: 18 s assumed, GPS error +${(GpsFitter.LEAP_UNKNOWN_NS / 1e6).toInt()} ms" else "chip leap second ${c.leapSecond} s: full trust again"
                guardRow(arrival, if (!hasLeap) "leap_missing" else "leap_back", if (isGold) d else Long.MIN_VALUE, detail)
                onNote?.invoke(if (!hasLeap) "GPS leap second missing: lower trust" else "GPS leap second back from the chip", detail)
            }
            leapMissingLogged = !hasLeap
        }
        val off = utc - boot
        val erUnc = if (chipStamped && c.hasElapsedRealtimeUncertaintyNanos()) c.elapsedRealtimeUncertaintyNanos else 0.0
        val before = FlowTime.gps
        val resid = if (before != null) (off - (before.utcAt(boot) - boot)).toDouble() else Double.NaN
        val linkNs = (if (isGold) 0.0 else GpsFitter.SILVER_LINK_NS) + (if (hasLeap) 0.0 else GpsFitter.LEAP_UNKNOWN_NS)
        erUncNs = erUnc; biasUncNs = biasUnc
        val fit = fitter.add(boot, off, sqrt(biasUnc * biasUnc + erUnc * erUnc), before, linkNs)
        if (fit != null) {
            if (!fitStarted) {
                fitStarted = true
                guardRow(arrival, "fit_started", if (isGold) d else Long.MIN_VALUE, "$used in use, $tow with time decoded, leap ${if (hasLeap) "from chip" else "assumed 18 s"}")
            }
            FlowTime.gps = fit; published = fit
            if (FlowTime.gpsSuspect != null) FlowTime.gpsSuspect = null   // the suspect fit is replaced by one from good stamps
        }
        if (isGold) { guard.accepted(d); stampBand = guard.band }
        val line = fitter.last
        rmsNs = line?.rms ?: Double.NaN
        fitN = line?.n ?: 0
        rejected = fitter.rejected; resets = fitter.resets
        lastBoot = boot
        FlowTime.gpsSampleBoot = boot
        deliveryMs = d / 1e6
        accepted++
        status = if (FlowTime.gps == null) "collecting samples" else "tracking"
        log?.row(boot, off, isGold, biasUnc, erUnc, leap, hasLeap, resid,
            c.hardwareClockDiscontinuityCount, if (chipStamped) d else null, used, tow, fit != null, FlowTime.gps?.errAt(boot))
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
            perSys[1], perSys[2], perSys[3], perSys[4], perSys[5], perSys[6], perSys[7], verdict,
            // BL-015/BL-001 evidence: the raw clock fields, the stamp link, and what flowtime did with them this second
            c.hasBiasUncertaintyNanos(), if (c.hasElapsedRealtimeNanos()) arrival - c.elapsedRealtimeNanos else null, stampBand,
            accepted, fitN, FlowTime.gps?.errAt(arrival), FlowTime.gpsLive(arrival), FlowTime.mode(arrival), stampSteps, rejectedNoFix,
            impliedVsFit(c, arrival, verdict))
        diagLine = "TOW $tow · best ${if (best.isNaN()) "-" else best.toInt()} dB-Hz · 4th ${if (fourth.isNaN()) "-" else fourth.toInt()}" +
            if (!fullBias) " · clock: no full bias" else " · clock ok"
    }


    /**
     * BL-005, logging only: for a report the fit did not take, its own UTC-boot minus the trusted GPS fit's at the same boot instant, ns.
     * Null when the report was accepted, has no full bias (no GPS time to compare), or there is no trusted fit.
     */
    private fun impliedVsFit(c: GnssClock, arrival: Long, verdict: String): Long? {
        if (verdict == "accepted" || verdict == "inactive" || !c.hasFullBiasNanos()) return null
        val f = FlowTime.gps ?: return null
        if (f === FlowTime.gpsSuspect) return null
        val bias = if (c.hasBiasNanos()) c.biasNanos else 0.0
        val leap = if (c.hasLeapSecond()) c.leapSecond else 18
        val utc = c.timeNanos - c.fullBiasNanos - Math.round(bias) + GPS_EPOCH_UNIX_NS - leap * 1_000_000_000L
        val boot = if (!c.hasElapsedRealtimeNanos()) arrival else if (link.kind == StampLink.Kind.SYNTHETIC) link.bootOf(arrival) else c.elapsedRealtimeNanos
        return (utc - boot) - (f.utcAt(boot) - boot)
    }

    companion object {
        const val GPS_EPOCH_UNIX_NS = 315_964_800_000_000_000L   // 6 Jan 1980, in Unix-epoch ns
        const val TAG = "BrocastGPS"
        /** BL-001 fix 3: satellites in use, and with time of week decoded, before a session's first fit. */
        const val START_SATS = 4
        const val MAX_RESTARTS = 3
    }
}

/** One satellite in view, as the chip reports it. [system] is a GnssStatus.CONSTELLATION_* value. */
class Sat(val svid: Int, val system: Int, val azimuthDeg: Float, val elevationDeg: Float, val cn0DbHz: Float, val used: Boolean) {
    val letter get() = when (system) { 1 -> 'G'; 2 -> 'S'; 3 -> 'R'; 4 -> 'J'; 5 -> 'C'; 6 -> 'E'; 7 -> 'I'; else -> '?' }
    // QZSS reports PRN 193 and up; its own numbering (J01...) is that minus 192, as the satellite table has it.
    val label get() = "$letter%02d".format(if (system == 4 && svid > 192) svid - 192 else svid)
    val systemName get() = when (system) { 1 -> "GPS"; 2 -> "SBAS"; 3 -> "GLONASS"; 4 -> "QZSS"; 5 -> "BeiDou"; 6 -> "Galileo"; 7 -> "NavIC"; else -> "Other" }
}
