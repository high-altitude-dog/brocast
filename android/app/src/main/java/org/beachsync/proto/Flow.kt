package org.beachsync.proto

import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.sqrt

/*
 * Flowtime: the app's very best attempt to match UTC, kept as the boot clock plus a correction.
 * Each time source (GPS, NTP) turns its samples into a ClockFit; FlowTime picks one.
 * Everything here is plain Kotlin (no Android calls), so it can be tested on a desktop.
 * All times are nanoseconds: UTC as Unix-epoch ns, the boot clock as elapsedRealtimeNanos.
 */

/** UTC minus boot clock = off0 + slope * (boot - boot0), with a 95% error bound that grows away from boot0. */
class ClockFit(
    val boot0: Long,
    val off0: Long,
    val slope: Double,   // dimensionless: 1e-6 means the boot clock gains or loses 1 ppm
    val err0: Double,    // ns, at boot0
    val growth: Double,  // extra error per ns away from boot0
) {
    fun utcAt(boot: Long): Long = boot + off0 + ((boot - boot0) * slope).toLong()
    fun errAt(boot: Long): Double = err0 + abs((boot - boot0).toDouble()) * growth
}

/** PEER is flowtime borrowed from a nearby Brocast phone (option A, 2 Dec): used only while this phone has no GPS or NTP fit at all. */
enum class Source { GPS, NTP, PEER }
/** PEER_ONLY (test bench, BL-011): NTP and GPS are ignored, so only borrowed peer time can set the clock; "No source" until a peer answers. */
enum class Policy { AUTO, GPS_ONLY, NTP_ONLY, PEER_ONLY }
/** What is really setting flowtime now: a live source, or HOLD (the chosen source's last fit running on, its error growing). */
enum class ClockMode { GPS, NTP, HOLD, PEER }

object FlowTime {
    @Volatile var gps: ClockFit? = null
    /** A GPS fit made before the chip's boot-clock link was found to step (BL-001): used as holdover in this run only, never saved by HoldStore
     *  and dropped when its GPS session ends. Compared by identity with [gps]. */
    @Volatile var gpsSuspect: ClockFit? = null
    @Volatile var ntp: ClockFit? = null
    /** The GPS fit HoldStore brought back at app start (compared by identity with [gps]): HoldStore never saves it again (7 Dec). */
    @Volatile var gpsRestored: ClockFit? = null
    /** BL-169 (A/B few-sat-time): a GPS fit made from few-satellite samples (range by elevation, 2+ satellites), not the chip's own time
     *  solution. Its error bound is ms-level and HoldStore never saves it. Compared by identity with [gps]; GpsTime clears it when a
     *  fit from the chip's own time replaces it. */
    @Volatile var gpsFewSat: ClockFit? = null
    /** NTP's long-run rate of UTC minus boot (NtpFitter over its whole window), or null. GpsFitter uses it while NTP is live (7 Dec). */
    @Volatile var ntpRate: Rate? = null
    /** True while the clock check fails (GPS and NTP differ by more than NTP's own bound and 50 ms for 10 s; Session sets it from Events).
     *  Under AUTO the GPS fit is then not used and HoldStore doesn't save it (6 Dec: a moto g32 chip's boot-clock link was 189 ms out
     *  for a whole session, with no step for the stamp guard to see). GPS_ONLY ignores it. */
    @Volatile var gpsVetoed = false
    /** Time borrowed from peers (PeerTime), or null. Ranked below GPS and NTP: [reselect] stops using it as soon as either has a fit, and PeerTime clears it. */
    @Volatile var peer: ClockFit? = null
    /** The derived nym of the peer whose answer is best in [peer], for the screens. */
    @Volatile var peerNym: String? = null
    /** How many neighbours were heard when that one was chosen (PeerVote); 1 means nothing checked it. */
    @Volatile var peerOf = 0
    @Volatile var policy = Policy.AUTO
    @Volatile var chosen: Source? = null
        private set
    @Volatile var switches = 0
        private set
    /** Boot ns since when the source not in charge has been 20% better ([reselect]), 0 when it isn't. It takes over after 10 s of that. */
    @Volatile var challengerSince = 0L
        private set
    /** The GPS or NTP source about to take over, or null. For the screens: nothing here decides anything. */
    val challenger: Source? get() = if (challengerSince == 0L) null else when (chosen) { Source.GPS -> Source.NTP; Source.NTP -> Source.GPS; else -> null }

    // ---- Liveness (display and diagnosis only: the fit flowtime uses is the same either way, so timing doesn't change) ----
    /** Boot ns of GPS's last usable report this process, 0 if none. Written by GpsTime. */
    @Volatile var gpsSampleBoot = 0L
    /** Boot ns of NTP's last good round (one with fresh answers) this process, 0 if none. Written by NtpClient. */
    @Volatile var ntpGoodBoot = 0L
    /** NTP rounds failed in a row since the last good one. Written by NtpClient. */
    @Volatile var ntpFails = 0
    /** How long after its last good round NTP still counts as live. NtpClient sets it from the round interval: see [ntpStaleAfter]. */
    @Volatile var ntpStaleAfterNs = ntpStaleAfter(10)
    /** False while the phone has no network at all (NetWatch): NTP can't be live then, whatever its last round said. */
    @Volatile var netUp = true
    /** Boot ns of the last peer answer that made a sample, 0 if none. Written by PeerTime. */
    @Volatile var peerGoodBoot = 0L

    /** Borrowed time counts as live while peers answered within [PEER_STALE_NS]. */
    fun peerLive(boot: Long) = peerGoodBoot > 0 && boot - peerGoodBoot <= PEER_STALE_NS

    /** GPS is live while reports keep arriving: they come once a second, so 3 s without one is a lost fix (the same rule as the holdover events). */
    fun gpsLive(boot: Long) = gpsSampleBoot > 0 && boot - gpsSampleBoot <= GPS_STALE_NS
    /** NTP is live while the network is up, the last [NTP_FAILS_STALE] rounds haven't all failed, and the last good round is within [ntpStaleAfterNs]. */
    fun ntpLive(boot: Long) = ntpGoodBoot > 0 && netUp && ntpFails < NTP_FAILS_STALE && boot - ntpGoodBoot <= ntpStaleAfterNs
    fun live(src: Source, boot: Long) = when (src) { Source.GPS -> gpsLive(boot); Source.NTP -> ntpLive(boot); Source.PEER -> peerLive(boot) }
    /** Boot ns of the source's last live input (0 if none this process; a fit restored at app start then counts from its own anchor). */
    fun lastInputBoot(src: Source): Long = when (src) {
        Source.GPS -> gpsSampleBoot.takeIf { it > 0 } ?: gps?.boot0 ?: 0L
        Source.NTP -> ntpGoodBoot.takeIf { it > 0 } ?: ntp?.boot0 ?: 0L
        Source.PEER -> peerGoodBoot.takeIf { it > 0 } ?: peer?.boot0 ?: 0L
    }

    /** GPS, NTP or PEER while the source in charge is live, HOLD while flowtime runs on its last fit, null with no fit at all. */
    fun mode(boot: Long): ClockMode? {
        val c = chosen ?: return null
        if (!live(c, boot)) return ClockMode.HOLD
        return when (c) { Source.GPS -> ClockMode.GPS; Source.NTP -> ClockMode.NTP; Source.PEER -> ClockMode.PEER }
    }

    /** How many are listening to satellites now (GpsTime). */
    @Volatile var gpsListening = 0
    /** Satellite reports for the screens: some phones pass them on in bursts (the Pixel in a car: breaks of 5 to 29 s, 129 of them in an hour, and the time as good as ever). */
    fun gpsSeen(boot: Long) = gpsLive(boot) || gpsListening > 0 && gpsSampleBoot > 0 && boot - gpsSampleBoot <= GPS_BREAK_NS
    /** [mode] for the screens: a break in the satellites' reports isn't yet a hold. Never use it to choose a clock. */
    fun shown(boot: Long): ClockMode? = shownMode(mode(boot), chosen, gpsSeen(boot))

    const val GPS_STALE_NS = 3_000_000_000L
    /** Without a satellite report for this long, the screens and the event log say they're lost. */
    const val GPS_BREAK_NS = 30_000_000_000L
    /** A GPS fit restored from HoldStore whose last sample is older than this is not used (7 Dec moto: a 19:24 fit restored for hours). */
    const val MAX_RESTORED_GPS_AGE_NS = 3_600_000_000_000L
    /** True when a GPS fit restored at [now] is recent enough to hold over from: its anchor is in the past and within [MAX_RESTORED_GPS_AGE_NS]. */
    fun restoredGpsUsable(f: ClockFit, now: Long) = f.boot0 in 1..now && now - f.boot0 <= MAX_RESTORED_GPS_AGE_NS
    /** PeerTime asks every 16 s once it has a fit, so a minute with no answer means the peers have gone. */
    const val PEER_STALE_NS = 60_000_000_000L
    /** Two failed rounds in a row (the retries are 4 then 8 s apart, so about 12 s after the first failure) mean NTP is gone. */
    const val NTP_FAILS_STALE = 2

    /**
     * NTP staleness from the round interval: a round is due every [intervalMin] minutes, so missing two in a row (2 x interval, plus 60 s
     * for the round itself and its retries) means NTP is no longer answering. "Only when needed" (0) has no schedule: 30 minutes.
     */
    fun ntpStaleAfter(intervalMin: Int): Long =
        if (intervalMin <= 0) 30L * 60_000_000_000L else 2L * intervalMin * 60_000_000_000L + 60_000_000_000L

    /** A new run keeps the fits already running (from the idle clock), so flowtime never goes missing when Play is pressed. */
    fun beginRun(p: Policy) { policy = p; switches = 0; challengerSince = 0; gpsVetoed = false }

    /** True when GPS or NTP can set the clock under the current policy (always false under PEER_ONLY). */
    fun hasOwnFit(): Boolean = policy != Policy.PEER_ONLY && (gps != null || ntp != null)

    fun reset(p: Policy) {
        gps = null; ntp = null; gpsRestored = null; gpsFewSat = null; ntpRate = null; peer = null; peerNym = null; peerOf = 0; peerGoodBoot = 0L; policy = p; chosen = null; switches = 0; challengerSince = 0; gpsVetoed = false
    }

    /** The fit flowtime is using right now, or null before any source is ready. The audio thread calls this. */
    fun fit(): ClockFit? = when (chosen) {
        Source.GPS -> gps
        Source.NTP -> ntp
        Source.PEER -> peer
        null -> null
    }

    /**
     * Use the source with the smaller error estimate; switch only when the other is 20% better for 10 s. PEER is never compared: it's used
     * only while there is no GPS or NTP fit at all, and dropped the moment either has one, whatever its error.
     */
    @Synchronized
    fun reselect(boot: Long) {
        val inf = Double.POSITIVE_INFINITY
        val own = hasOwnFit()
        val eg = if (policy != Policy.NTP_ONLY && policy != Policy.PEER_ONLY && !(gpsVetoed && policy == Policy.AUTO && ntp != null)) gps?.errAt(boot) ?: inf else inf
        val en = if (policy != Policy.GPS_ONLY && policy != Policy.PEER_ONLY) ntp?.errAt(boot) ?: inf else inf
        val cur = chosen
        val eCur = when (cur) { Source.GPS -> eg; Source.NTP -> en; Source.PEER -> if (own) inf else peer?.errAt(boot) ?: inf; null -> inf }
        if (eCur == inf || cur == Source.PEER) {
            val pick = when {
                eg == inf && en == inf -> if (!own && peer != null) Source.PEER else null
                eg <= en -> Source.GPS
                else -> Source.NTP
            }
            if (cur != null && pick != null && pick != cur) switches++
            chosen = pick
            challengerSince = 0
            // The borrowed fit itself is cleared by PeerTime's next tick, a second after this hand-over, so the audio thread never reads
            // PEER chosen with its fit already gone.
            return
        }
        val other = if (cur == Source.GPS) Source.NTP else Source.GPS
        val eOther = if (other == Source.GPS) eg else en
        if (eOther < 0.8 * eCur) {
            if (challengerSince == 0L) challengerSince = boot
            else if (boot - challengerSince >= 10_000_000_000L) {
                chosen = other; switches++; challengerSince = 0
            }
        } else challengerSince = 0
    }
}

/** Least-squares line y = meanY + slope * (x - meanX), with its residual scatter. */
class Line(
    val meanX: Double, val meanY: Double, val slope: Double,
    private val sxx: Double, val rms: Double, val n: Int, val span: Double,
) {
    fun at(x: Double) = meanY + slope * (x - meanX)
    /** Standard error of the fitted line at x. */
    fun se(x: Double) = rms * sqrt(1.0 / n + (x - meanX) * (x - meanX) / sxx)
    fun slopeSe() = rms / sqrt(sxx)
}

fun fitLine(x: DoubleArray, y: DoubleArray, n: Int, w: DoubleArray? = null): Line? {
    if (n < 3) return null
    var sumW = 0.0
    for (i in 0 until n) sumW += w?.get(i) ?: 1.0
    val scale = n / sumW   // weights average 1, so with no weights this is the ordinary fit
    var mx = 0.0
    var my = 0.0
    for (i in 0 until n) { val wi = scale * (w?.get(i) ?: 1.0); mx += wi * x[i]; my += wi * y[i] }
    mx /= n; my /= n
    var sxx = 0.0
    var sxy = 0.0
    var lo = x[0]
    var hi = x[0]
    for (i in 0 until n) {
        val wi = scale * (w?.get(i) ?: 1.0)
        val dx = x[i] - mx
        sxx += wi * dx * dx; sxy += wi * dx * (y[i] - my)
        if (x[i] < lo) lo = x[i]
        if (x[i] > hi) hi = x[i]
    }
    if (sxx <= 0.0) return null
    val b = sxy / sxx
    var ss = 0.0
    for (i in 0 until n) { val r = y[i] - my - b * (x[i] - mx); ss += scale * (w?.get(i) ?: 1.0) * r * r }
    return Line(mx, my, b, sxx, sqrt(ss / (n - 2)), n, hi - lo)
}

/**
 * A chip that hasn't yet got the GPS week can report a full time that reads as 1980 (seen on the Pixel 10 Pro).
 * Any time before 2025 is one of these, so it never reaches the fit.
 */
fun gpsDateValid(utcNs: Long) = utcNs >= 1_735_689_600_000_000_000L

/** Fit, drop points further from the line than 5 robust sigmas plus [floor], fit again. */
fun robustFit(x: DoubleArray, y: DoubleArray, n: Int, floor: Double, w: DoubleArray? = null): Line? {
    val first = fitLine(x, y, n, w) ?: return null
    val res = DoubleArray(n) { abs(y[it] - first.at(x[it])) }
    val sorted = res.copyOf()
    sorted.sort()
    val limit = 5 * 1.4826 * sorted[n / 2] + floor
    val xs = DoubleArray(n)
    val ys = DoubleArray(n)
    val ws = if (w != null) DoubleArray(n) else null
    var k = 0
    for (i in 0 until n) if (res[i] <= limit) { xs[k] = x[i]; ys[k] = y[i]; if (ws != null) ws[k] = w!![i]; k++ }
    return if (k == n) first else fitLine(xs, ys, k, ws)
}

/** A measured rate of UTC minus boot: [slope] and its standard error [se] in ns per s (= ppb), over [span] seconds. */
class Rate(val slope: Double, val se: Double, val span: Double)

/**
 * The long-baseline rate of UTC minus boot from GPS samples (7 Dec): samples are averaged into [bucketNs] buckets, and a robust line through
 * the buckets of the last [keepNs] gives the rate. Arrival-paired samples jitter 3.6-5 ms, so a minute's slope is noise (s.d. ~31 ppm);
 * 30 s buckets over 15+ minutes bring it well under 2 ppm. Plain Kotlin.
 */
class RateTracker(private val bucketNs: Long = 30_000_000_000L, private val keepNs: Long = 7_200_000_000_000L) {
    private val bx = ArrayList<Long>()      // bucket mean boot, ns
    private val by = ArrayList<Long>()      // bucket mean offset, ns
    private val bn = ArrayList<Int>()       // samples in the bucket
    private var start = 0L
    private var n = 0
    private var sumDb = 0.0                  // sums relative to the bucket's first sample, so the doubles stay exact
    private var sumDo = 0.0
    private var b0 = 0L
    private var o0 = 0L
    var rate: Rate? = null
        private set

    fun reset() { bx.clear(); by.clear(); bn.clear(); n = 0; rate = null }

    fun add(b: Long, o: Long) {
        if (n > 0 && b - start >= bucketNs) close()
        if (n == 0) { start = b; b0 = b; o0 = o; sumDb = 0.0; sumDo = 0.0 }
        sumDb += (b - b0).toDouble(); sumDo += (o - o0).toDouble(); n++
    }

    private fun close() {
        if (n >= MIN_PER_BUCKET) {
            bx.add(b0 + (sumDb / n).toLong()); by.add(o0 + (sumDo / n).toLong()); bn.add(n)
            val newest = bx.last()
            while (newest - bx[0] > keepNs) { bx.removeAt(0); by.removeAt(0); bn.removeAt(0) }
            val k = bx.size
            if (k >= 3) {
                val x = DoubleArray(k) { (bx[it] - newest) / 1e9 }
                val y = DoubleArray(k) { (by[it] - by[k - 1]).toDouble() }
                val w = DoubleArray(k) { bn[it].toDouble() }
                val line = robustFit(x, y, k, 200_000.0, w)
                rate = line?.let { Rate(it.slope, it.slopeSe(), it.span) }
            }
        }
        n = 0
    }

    companion object { const val MIN_PER_BUCKET = 5 }
}

/**
 * GPS time samples -> ClockFit. A robust straight line through the last minute of samples gives the offset. The holdover rate (7 Dec) is
 * not that minute's slope: it is the best of the long-baseline GPS rate ([RateTracker], 15+ min), NTP's long-run rate (passed in while
 * NTP is live), or the minute's own slope only when that is Gold-grade (SE under [SHORT_RATE_SE_MAX]). Until one is good to
 * [RATE_SE_MAX] the slope is 0 and the bound grows at [UNKNOWN_RATE_NS_PER_S].
 */
/** [rejectFloorNs]: once a fit exists, a sample further than max(this, 6 rms) from it is an outlier (3 in a row reset the fit).
 *  1 ms for the chip's own time; BL-169's few-sat samples use more, since a change of satellite set moves them by ~1 ms. */
class GpsFitter(private val window: Int = 60, private val rejectFloorNs: Double = 1e6) {
    private val boot = LongArray(window)
    private val off = LongArray(window)
    private val unc = DoubleArray(window)
    private var n = 0
    private var head = 0
    private var strikes = 0
    var resets = 0
        private set
    var rejected = 0
        private set
    var last: Line? = null
        private set
    private val rates = RateTracker()
    /** The rate the last fit used, null for none (slope 0). */
    var rateUsed: Rate? = null
        private set

    /**
     * Adds a sample; returns the new fit, or null while there is not enough data. [uncNs] is the chip's own
     * 1-sigma figure. [linkNs] is what the chip cannot see: the bound on how late a Silver phone stamps a report.
     */
    fun add(b: Long, o: Long, uncNs: Double, current: ClockFit?, linkNs: Double = 0.0, ext: Rate? = null): ClockFit? {
        if (current != null && n >= MIN) {
            val dev = abs((o - (current.utcAt(b) - b)).toDouble())
            val limit = maxOf(rejectFloorNs, 6 * (last?.rms ?: 0.0))
            if (dev > limit) {
                rejected++
                if (++strikes < 3) return null   // a one-off outlier: ignore it
                n = 0; resets++; rates.reset()   // three in a row: the clock really moved, so start again
            }
        }
        strikes = 0
        boot[head] = b; off[head] = o; unc[head] = uncNs
        head = (head + 1) % window
        if (n < window) n++
        rates.add(b, o)
        if (n < MIN) return null
        // x: seconds before the newest sample; y: ns relative to the newest offset (keeps the doubles exact)
        // w: the chip's own confidence in each sample, so a better signal counts straight away
        val x = DoubleArray(n)
        val y = DoubleArray(n)
        val w = DoubleArray(n)
        for (i in 0 until n) {
            val j = (head - 1 - i + window) % window
            x[i] = (boot[j] - b) / 1e9
            y[i] = (off[j] - o).toDouble()
            val u = maxOf(unc[j], WEIGHT_FLOOR_NS)
            w[i] = 1.0 / (u * u)
        }
        val line = robustFit(x, y, n, 200.0, w) ?: return null
        if (line.span < 3.0) return null
        last = line
        val long = rates.rate?.takeIf { it.span >= LONG_SPAN_S && it.se < RATE_SE_MAX }
        val short = Rate(line.slope, line.slopeSe(), line.span).takeIf { it.se < SHORT_RATE_SE_MAX }
        val r = listOfNotNull(long, ext?.takeIf { it.se < RATE_SE_MAX }, short).minByOrNull { it.se }
        rateUsed = r
        // Offset at the newest sample: with a rate, the window's centre carried along that rate; without one, the minute's own line.
        val y0: Double
        val se: Double
        if (r != null) {
            y0 = line.meanY - r.slope * line.meanX
            se = sqrt(line.rms * line.rms / line.n + r.se * r.se * line.meanX * line.meanX)
        } else { y0 = line.at(0.0); se = line.se(0.0) }
        val err0 = 2 * sqrt(se * se + uncNs * uncNs) + 50.0 + linkNs   // 50 ns for what the chip cannot see
        val growth = ((if (r != null) 2 * r.se else UNKNOWN_RATE_NS_PER_S) + HOLDOVER_DRIFT_NS_PER_S) / 1e9
        return ClockFit(b, o + y0.roundToLong(), (r?.slope ?: 0.0) / 1e9, err0, growth)
    }

    companion object {
        const val MIN = 5
        const val WEIGHT_FLOOR_NS = 10.0              // chips reporting no figure, or a tiny one, don't dominate the fit
        const val SILVER_LINK_NS = 5_000_000.0        // the design's 1-5 ms Silver link, at its upper end
        /** BL-006: a clock report without the chip's own leap second (the app assumes 18 s) is trusted less: this much more error. */
        const val LEAP_UNKNOWN_NS = 1_000_000.0
        const val HOLDOVER_DRIFT_NS_PER_S = 5000.0    // 5 ppm of rate change: a starting value until phones measure it
        /** 7 Dec: arrival-paired (synthetic stamp) GPS sat ~20 ms above NTP on the moto g32: this much more error for those fits. */
        const val SYNTHETIC_BIAS_NS = 20_000_000.0
        /** A holdover rate must be known to 2 ppm (SE) before it is used; until then the slope is 0. */
        const val RATE_SE_MAX = 2000.0
        /** The long-baseline GPS rate needs this much span (s). */
        const val LONG_SPAN_S = 900.0
        /** The last minute's own slope is used only when it is this good (Gold stamps; arrival-paired ones are ~31 ppm). */
        const val SHORT_RATE_SE_MAX = 500.0
        /** Bound growth with no usable rate: phone boot clocks are within 50 ppm (as NtpFitter.UNKNOWN_DRIFT). */
        const val UNKNOWN_RATE_NS_PER_S = 50_000.0
    }
}

/**
 * Root cause of the moto g32's 189 ms (6 Dec), 570 ms, 495 ms and 720 ms (3 Dec) GPS errors: its qcom HAL does not measure
 * GnssClock.elapsedRealtimeNanos. It computes it from the chip's own GPS time plus an offset latched when the engine starts, often from
 * rough (injected) time. UTC minus that stamp is then identical to the nanosecond all session (every moto session: 0 ns over 4590 s,
 * where a real boot clock drifts 2-8 ppm against GPS, as on the Pixel and Galaxy), and when the chip corrects its rough time the stamp
 * moves with it, so the latch error stays in every sample while the fit looks perfect. Arrival minus stamp shows it: 604-621 ms on the
 * first reports of every session, then 414 / 112 / 38 / -110 / 680 ms after the chip's correction, and the GPS error against NTP
 * matched 607 ms minus that figure (+189, -84 ms).
 * So a stamp whose UTC-minus-stamp doesn't move over [WINDOW] reports ([FLAT_NS]) is synthetic: the report is then paired with its own
 * arrival on the boot clock minus [dRef], the delivery delay measured on the session's first reports (while the latch is fresh). That
 * keeps the real boot clock, drift included, and the chip's later time corrections no longer leak in. Plain Kotlin, tested in simtest.
 */
class StampLink {
    enum class Kind { PROBING, REAL, SYNTHETIC }
    private val offs = LongArray(WINDOW)
    private val first = LongArray(WINDOW)       // d of the first reports (a hot start has no rough ones)
    private val roughD = LongArray(MAX_ROUGH)   // d of the rough reports: all before the chip's time correction, so all on the fresh latch
    private var n = 0
    private var nRough = 0
    private var sawFine = false
    var kind = Kind.PROBING
        private set
    /** The chip's delivery delay (arrival minus a true stamp), ns: the median d of the rough-time reports before the first fine one, or of
     *  the first [WINDOW] reports when the session starts on fine time. Fixed from then on. Null while probing. */
    var dRef: Long? = null
        private set

    /** One chip-stamped report: [off] = its UTC minus its stamp, [d] = arrival minus stamp, [rough] = the chip's time is not yet fine
     *  (bias uncertainty over 1 ms or none decoded). Returns the link's kind after it. */
    fun add(off: Long, d: Long, rough: Boolean = false): Kind {
        if (n < WINDOW) first[n] = d
        offs[n % WINDOW] = off
        n++
        if (rough && !sawFine) { if (nRough < MAX_ROUGH) roughD[nRough++] = d }
        if (!rough) sawFine = true
        if (dRef == null && sawFine && n >= WINDOW) dRef = if (nRough > 0) median(roughD, nRough) else median(first, WINDOW)
        if (n < WINDOW || dRef == null) return kind
        if (kind != Kind.SYNTHETIC) {
            var lo = Long.MAX_VALUE; var hi = Long.MIN_VALUE
            for (v in offs) { if (v < lo) lo = v; if (v > hi) hi = v }
            kind = if (hi - lo <= FLAT_NS) Kind.SYNTHETIC else Kind.REAL
        }
        return kind
    }

    private fun median(a: LongArray, k: Int): Long { val s = a.copyOf(k); s.sort(); return s[k / 2] }

    /** BL-169: the delivery delay to pair a report with its arrival while still PROBING (the chip's time not yet fine, so no [dRef]):
     *  [dRef] once set, else the median d of the rough reports so far (all on the fresh latch, as [dRef] would be), from [WINDOW] of them. */
    fun dRefOrProvisional(): Long? = dRef ?: if (nRough >= WINDOW) median(roughD, nRough) else null

    /** The boot-clock instant of a report that arrived at [arrival]: the arrival minus the delivery delay (SYNTHETIC only). */
    fun bootOf(arrival: Long): Long = arrival - (dRef ?: 0L)

    companion object {
        const val WINDOW = 8
        /** Real stamps: never 8 reports within 5 ns in 35,000 Pixel and Galaxy reports (holdover runs still move 20-60 ns). Moto: 0-1 ns. */
        const val FLAT_NS = 5L
        const val MAX_ROUGH = 128
    }
}

/**
 * BL-001 (moto g32 cold start, 3 Dec): the chip can step its boot-clock stamps (elapsedRealtimeNanos) together with GPS time, so UTC minus boot
 * stays wrong (by ~720 ms) while every sample agrees with the fit. What gives it away is arrival minus stamp ([d], ns): steady within a few ms
 * per phone when right (600-620 ms on the moto g32), -107 ms after the step. Gold reports only. Plain Kotlin, tested in simtest.
 *  - d below -[negTolNs]: the report would have arrived before the instant it describes, which is impossible: the link is wrong ([Verdict.NEGATIVE]).
 *  - d more than [tolNs] from the band (median of the last accepted d's) on 3 reports in a row that agree with each other: a step ([Verdict.STEP]).
 *    One or two such reports are only skipped ([Verdict.OUT]): a late delivery isn't a wrong stamp, and a skipped report costs nothing.
 *  - After either, reports are refused ([Verdict.HOLDING]) until d is back in band (or, with no band yet, not negative): [Verdict.RECOVERED].
 * The caller passes each report it then accepts to [accepted], which builds the band.
 */
class StampGuard(private val tolNs: Long = 30_000_000L, private val negTolNs: Long = 20_000_000L,
                 private val confirmNs: Long = CONFIRM_NS, private val bigNs: Long = BIG_NS) {
    /** [Verdict.JITTER]: a run that would have been a step, but the fit says the time didn't move: use the report, no restart, no hold. */
    enum class Verdict { OK, OUT, STEP, NEGATIVE, HOLDING, RECOVERED, JITTER }
    /** Unconfirmed steps let through as jitter this session. */
    var jitters = 0
        private set
    private val ring = LongArray(15)
    private val tmp = LongArray(15)
    private var n = 0
    private var head = 0
    private var outRun = 0
    private var outFirst = 0L
    var holding = false
        private set
    var triggers = 0
        private set

    /** The session's arrival-minus-stamp band centre, null until [MIN_BAND] reports are accepted. */
    val band: Long?
        get() {
            if (n < MIN_BAND) return null
            ring.copyInto(tmp, 0, 0, n)
            java.util.Arrays.sort(tmp, 0, n)
            return tmp[n / 2]
        }

    /** [fitMovedNs]: |this report's UTC-boot minus the trusted GPS fit's| in ns, null when there is no trusted fit (then a step needs no confirming). */
    fun check(d: Long, fitMovedNs: Long? = null): Verdict {
        if (d < -negTolNs) {
            outRun = 0
            if (holding) return Verdict.HOLDING
            holding = true; triggers++
            return Verdict.NEGATIVE
        }
        val b = band
        if (b == null || abs(d - b) <= tolNs) {
            outRun = 0
            if (holding) { holding = false; return Verdict.RECOVERED }
            return Verdict.OK
        }
        if (holding) return Verdict.HOLDING
        if (outRun == 0 || abs(d - outFirst) > tolNs) { outRun = 1; outFirst = d } else outRun++
        if (outRun >= 3) {
            // 5 Dec balcony run: stamp jitter alone (252-432 ms against a 210-304 ms band) fired 22 steps while UTC-boot stayed within
            // 0.1 ms of the fit. A step must be confirmed: the report's UTC-boot moved from the trusted fit by more than [confirmNs], or
            // the stamp left the band by more than [bigNs]. Otherwise it is jitter: the report is used and its d tracks the band.
            if (fitMovedNs != null && fitMovedNs <= confirmNs && abs(d - b) <= bigNs) { jitters++; return Verdict.JITTER }
            outRun = 0; holding = true; triggers++; return Verdict.STEP
        }
        return Verdict.OUT
    }

    fun accepted(d: Long) {
        ring[head] = d; head = (head + 1) % ring.size
        if (n < ring.size) n++
    }

    companion object {
        const val MIN_BAND = 5
        /** A step is confirmed when the report's UTC-boot is more than this from the trusted fit (5 Dec: jitter kept it within 0.1 ms). */
        const val CONFIRM_NS = 500_000L
        /** ...or when the stamp is more than this from the band whatever the fit says (jitter reached ~220 ms; the 3 Dec step was 720 ms). */
        const val BIG_NS = 300_000_000L
    }
}

/**
 * NTP samples -> ClockFit. Uses only the better samples (those with small round trips). Until there are
 * enough of them spread over two minutes it cannot measure drift, so it assumes up to 50 ppm.
 */
class NtpFitter(private val keepNs: Long = 900_000_000_000L) {
    class Sample(val boot: Long, val off: Long, val bound: Double)

    private val list = ArrayList<Sample>()
    /** Samples in the window, for the event log's detail. */
    val size get() = list.size
    var lastLine: Line? = null
        private set

    /** Drops every sample (PeerTime, once GPS or NTP has a fit). */
    fun clear() { list.clear(); lastLine = null }

    fun add(s: Sample): ClockFit {
        list.add(s)
        while (s.boot - list[0].boot > keepNs) list.removeAt(0)
        val best = list.minOf { it.bound }
        val good = list.filter { it.bound <= 1.5 * best + 1e6 }
        val ref = good.maxBy { it.boot }
        if (good.size >= 4) {
            val x = DoubleArray(good.size) { (good[it].boot - ref.boot) / 1e9 }
            val y = DoubleArray(good.size) { (good[it].off - ref.off).toDouble() }
            val line = robustFit(x, y, good.size, 200_000.0)
            if (line != null && line.span >= 120.0) {
                lastLine = line
                return ClockFit(
                    ref.boot, ref.off + line.at(0.0).roundToLong(), line.slope / 1e9,
                    best + 2 * line.se(0.0), (2 * line.slopeSe() + HOLD_NS_PER_S) / 1e9,
                )
            }
        }
        // The round that is tightest now, not the one that was when it was heard: each has aged since (user, 27 Dec 2026, question 43).
        val b = list.minBy { it.bound + UNKNOWN_DRIFT * (s.boot - it.boot) }
        return ClockFit(b.boot, b.off, 0.0, b.bound, UNKNOWN_DRIFT)
    }

    companion object {
        const val UNKNOWN_DRIFT = 50e-6
        /** How far the clock's rate may move after the last round: 5 ppm, as for GPS ([GpsFitter]). It was 0.02 ppm, and 23% of holds of 2 to 12 h broke it (docs/clock-drift.md; user, 26 Dec). */
        const val HOLD_NS_PER_S = 5_000.0
    }
}

/**
 * Internet time after a start (user, 27 Dec 2026, question 42): [fresh] is this client's first fits, [held] the time that was there before it. A slow first round
 * used to replace a better one (Moto, 26 Dec: ±70 ms in place of ±38 ms). The held fit stays while its bound, grown since, is the smaller. If the two are further
 * apart than both bounds together, one is wrong, and the one just measured is taken.
 */
fun heldOrFresh(held: ClockFit?, fresh: ClockFit, boot: Long): ClockFit {
    if (held == null) return fresh
    val h = held.errAt(boot); val f = fresh.errAt(boot)
    return if (h >= f || abs((held.utcAt(boot) - fresh.utcAt(boot)).toDouble()) > h + f) fresh else held
}

/**
 * One borrowed-time exchange (NTP-style, every stamp on a boot clock): this phone sent at [t1] and heard the answer at [t4]; the peer heard
 * the question at [t2] and answered at [t3] on its own boot clock, with its flowtime [u2] and [u3] at those instants and its own error
 * [peerErrNs]. Gives an [NtpFitter] sample at the midpoint: UTC minus boot, with a bound of half the round trip (less the peer's time
 * holding it) plus the peer's error plus [PEER_MARGIN_NS]. Null for stamps that can't be right.
 */
fun peerSample(t1: Long, t4: Long, t2: Long, t3: Long, u2: Long, u3: Long, peerErrNs: Double): NtpFitter.Sample? {
    if (t4 <= t1 || t3 < t2 || !(peerErrNs >= 0.0)) return null
    val rtt = (t4 - t1) - (t3 - t2)
    if (rtt < 0) return null
    val off = ((u2 - t1) + (u3 - t4)) / 2
    return NtpFitter.Sample(t1 + (t4 - t1) / 2, off, rtt / 2.0 + peerErrNs + PEER_MARGIN_NS)
}

/** What the two apps' stamps can't see: the gap between a packet reaching the radio and receive() returning (or send() and the air), on each side. */
const val PEER_MARGIN_NS = 1_000_000.0

/** Borrowed-time samples with a round trip (less the peer's hold) over this are dropped: same-segment Wi-Fi is a few ms, anything slower is
 * queueing or a hop away, and its asymmetry is what the bound can't see. */
const val PEER_MAX_RTT_NS = 20_000_000L
