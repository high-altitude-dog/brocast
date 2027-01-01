package org.beachsync.proto

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/*
 * How this phone's boot clock drifts with its battery's temperature, learnt on this phone (31 Dec 2026, docs/clock-drift.md section 5), and what that
 * says about a held time. Plain Kotlin, no android.*: simtest tests it. HoldLearn.kt does the storage, the temperature and the thread.
 * The model: ppm of UTC minus boot = a + b x (battery C - 25) + c x (share of the time asleep).
 */

/**
 * Where a fix to learn from came from. Not [Source]: [ANDROID] is Android's own network time, too rough to play by. It only teaches, and having no [Source]
 * it can't become a clock, a fit, a bound on the screen or the end of a hold.
 */
enum class HoldSource(val clock: Source?) { GPS(Source.GPS), NTP(Source.NTP), ANDROID(null) }

/** One time as it was measured, never a held or corrected one: UTC minus boot at [boot], ns. [sleepNs] is the phone's total time asleep in this boot. */
class HoldTimeFix(val src: HoldSource, val boot: Long, val off: Long, val boundNs: Double, val sleepNs: Long)

/** The model with its covariance: aa, ab, bb, ac, bc, cc. [asleep] is a share, 0 to 1. */
class HoldModel(val a: Double, val b: Double, val c: Double, private val v: DoubleArray) {
    fun ppm(tempC: Double, asleep: Double = 0.0) = a + b * (tempC - HoldLearner.REF_C) + c * asleep
    fun se(tempC: Double, asleep: Double = 0.0): Double {
        val x = tempC - HoldLearner.REF_C
        return sqrt(max(0.0, v[0] + 2 * x * v[1] + x * x * v[2] + 2 * asleep * (v[3] + x * v[4]) + asleep * asleep * v[5]))
    }
    val seA get() = sqrt(v[0])
    val seB get() = sqrt(v[2])
    val seC get() = sqrt(max(0.0, v[5]))
    /** The awake rate's own error at the temperature it knows best. */
    val bestSe get() = sqrt(max(0.0, v[0] - v[1] * v[1] / v[2]))
}

/** The temperature over a stretch: its mean, its range, and how much of the stretch had no reading for over [HoldLearner.TEMP_GAP_NS]. */
class TempSpan(val mean: Double, val low: Double, val high: Double, val gapNs: Long)

/** A held time brought up to now. [movedMs] is the change in flowtime: positive moves it later. [growthPpm] is what its bound grows by. */
class HoldCorrection(val fit: ClockFit, val movedMs: Double, val growthPpm: Double, val span: TempSpan, val asleep: Double)

/** One rate for the chart: the mean temperature [c] and [ppm] over [hours], and the share of them [asleep], which moves the rate too. */
data class HoldPoint(val c: Double, val ppm: Double, val hours: Double, val asleep: Double = 0.0)

/** One battery reading for the temperature chart, by the phone's own date and time. [gapBefore]: nothing was read for over 3 h before it, so no line goes to it. */
data class HoldTemp(val wallMs: Long, val c: Double, val gapBefore: Boolean)

/** How a hold ended. The misses are the held time minus the fresh fix, ms: positive means the phone was rushing. */
data class HoldScore(
    val wallMs: Long, val src: Source, val holdHours: Double,
    /** Without learning, and with what was learnt before this fix. */
    val missPlainMs: Double, val missLearntMs: Double,
    /** The fresh fix's own ±. */
    val fixErrMs: Double,
    val lowC: Double, val highC: Double,
    /** Share of the hold spent asleep, 0 to 1. NaN if it isn't known. */
    val asleep: Double,
    /** True if flowtime really ran on the corrected time; false if the correction was only worked out for this score. */
    val applied: Boolean,
    /** Why the restore left this hold's time as it was. Null when it was corrected, or when no restore looked at it (the app stayed open). */
    val left: HoldLeft? = null,
) {
    val better get() = abs(missLearntMs) < abs(missPlainMs)
}

enum class HoldStage { NOTHING_YET, LEARNING, LEARNT }

/** What is still needed: two fixes 20 minutes apart; more such pairs; or a rate that is known more closely. */
enum class HoldNeed { FIRST_PAIR, MORE_PAIRS, CLOSER_RATE, NOTHING }

/**
 * Why a held time was left as it was: not enough learnt yet; too little known of this phone's clock asleep, for as long as it slept; too many hours without a
 * temperature; colder or warmer than it has learnt from; or the correction wouldn't have made the bound any smaller.
 */
enum class HoldLeft { NOT_LEARNT, NOT_LEARNT_ASLEEP, NO_TEMPERATURE, UNKNOWN_TEMPERATURE, NO_GAIN }

/** For the screens. A snapshot: replaced, never changed. */
data class HoldLearnFacts(
    val stage: HoldStage = HoldStage.NOTHING_YET,
    val need: HoldNeed = HoldNeed.FIRST_PAIR,
    /** Pairs still to come before [HoldLearner.MIN_PAIRS]. */
    val pairsNeeded: Int = HoldLearner.MIN_PAIRS,
    /** The rate's own error now, ppm, and what it must come down to. */
    val ratePlusMinusPpm: Double = HoldLearner.PRIOR_A, val rateTargetPpm: Double = HoldLearner.LEARNT_SE_PPM,
    val hoursLearnt: Double = 0.0, val pairs: Int = 0,
    /** How many of [hoursLearnt] the phone was asleep. */
    val hoursAsleep: Double = 0.0,
    /** ppm = a + b x (C - 25) + c x (share asleep), each with its standard error. */
    val a: Double = 0.0, val b: Double = 0.0, val seA: Double = HoldLearner.PRIOR_A, val seB: Double = HoldLearner.PRIOR_B,
    val c: Double = 0.0, val seC: Double = HoldLearner.PRIOR_C,
    /** Now, awake. NaN until a temperature was read. */
    val currentC: Double = Double.NaN, val currentPpm: Double = Double.NaN,
    /** The battery over the last 48 h of readings, oldest first, at most [HoldLearner.MAX_CHART]; also from before a restart of the phone. */
    val temps: List<HoldTemp> = emptyList(),
    /** Oldest first, at most [HoldLearner.MAX_POINTS]. */
    val points: List<HoldPoint> = emptyList(),
    /** Newest first, at most [HoldLearner.MAX_SCORES]. */
    val scores: List<HoldScore> = emptyList(),
    /** True while flowtime runs on a held time that was corrected, and by how much (positive: flowtime was moved later). */
    val heldCorrected: Boolean = false, val heldCorrectedMs: Double = 0.0,
    /** Why the held time flowtime runs on was brought back uncorrected. Null when it was corrected, and when flowtime runs on anything else. */
    val heldLeft: HoldLeft? = null,
)

/** Which corrected fit came from which saved one. The saved one is what gets saved again, so every correction starts from the measured time. */
class HoldSwaps {
    private class Swap(val fixed: ClockFit, val raw: ClockFit, val movedMs: Double)
    @Volatile private var all = listOf<Swap>()
    @Volatile private var left = listOf<Pair<ClockFit, HoldLeft>>()
    @Synchronized fun put(raw: ClockFit, c: HoldCorrection) { all = all + Swap(c.fit, raw, c.movedMs) }
    fun rawOf(f: ClockFit): ClockFit = all.firstOrNull { it.fixed === f }?.raw ?: f
    /** [raw] was brought back as it was, and why. */
    @Synchronized fun leave(raw: ClockFit, why: HoldLeft) { left = left + (raw to why) }
    fun whyLeft(f: ClockFit?): HoldLeft? = left.lastOrNull { it.first === f }?.second
    fun movedMs(f: ClockFit?): Double? = all.firstOrNull { it.fixed === f }?.movedMs
}

/**
 * Learns the model from pairs of fixes, corrects a held time and keeps the scores. Not thread-safe: the caller locks.
 *
 * The regression runs fix by fix (a Kalman filter). Next to a, b and c it keeps, for each source, how far its last fix was from the true time, in ms.
 * Neighbouring pairs share a fix, so a fix that is 2 ms out makes one pair fast and the next slow; this way that cancels instead of counting twice. A
 * source is only ever compared with itself. The crystal is one, so where pairs of two sources cover the same hours, those hours count once.
 * a, b and c are the crystal's and stay across restarts of the phone. Temperatures and open pairs count for one boot only.
 */
class HoldLearner(priorC: Double = PRIOR_C) {
    var boot = -1; private set
    private var z = DoubleArray(N)              // a source's last fix each (ms), then a, b, c
    private var p = Array(N) { DoubleArray(N) }.also { it[A][A] = PRIOR_A * PRIOR_A; it[B][B] = PRIOR_B * PRIOR_B; it[C][C] = priorC * priorC }
    private val last = arrayOfNulls<HoldTimeFix>(A)     // by source: where its next pair starts
    private var at = 0L; private var atSleep = 0L       // where the filter stands: the newest fix it took in
    var pairs = 0; private set
    var hours = 0.0; private set
    var hoursAsleep = 0.0; private set
    private var coverEnd = 0L; private var coverSleep = 0L   // the hours counted reach to here
    private var seenBoot = 0L; private var seenSleep = 0L    // the newest fix that can end a hold, also one too soon for a pair
    private val tBoot = ArrayList<Long>(); private val tC = ArrayList<Double>()
    private val wMs = ArrayList<Long>(); private val wC = ArrayList<Double>()     // the same readings by wall time: for the chart only, never learnt from
    private val points = ArrayList<HoldPoint>(); private var pointEnd = 0L    // end of the newest point, 0 when it can't grow
    private val scores = ArrayList<HoldScore>()
    /** Why the last [correct] gave nothing; null when it did. Not kept in the file. */
    var left: HoldLeft? = null; private set
    // Android's own network time as it was last read: UTC minus boot between osLo and osHi ms, read at osBoot. osBoot 0: never in this boot.
    private var osLo = 0L; private var osHi = 0L; private var osBoot = 0L; private var osSleep = 0L

    val model get() = HoldModel(z[A], z[B], z[C], doubleArrayOf(p[A][A], p[A][B], p[B][B], p[A][C], p[B][C], p[C][C]))
    val currentC get() = tC.lastOrNull() ?: Double.NaN

    /** Three pairs, so that no single bad one decides, and a rate known to [LEARNT_SE_PPM]. */
    val learnt get() = pairs >= MIN_PAIRS && model.bestSe <= LEARNT_SE_PPM

    /** Another boot count: the boot clock started again, so its fixes and temperatures mean nothing now. */
    fun startBoot(count: Int) {
        if (count == boot) return
        boot = count
        for (i in 0 until A) forget(i)
        at = 0L; atSleep = 0L; coverEnd = 0L; coverSleep = 0L
        seenBoot = 0L; seenSleep = 0L; tBoot.clear(); tC.clear(); pointEnd = 0L; osBoot = 0L
    }

    /** A battery temperature. Kept on every 1 °C, every hour, and when [force]d (at a fix and at a restore). [wallMs] is for the chart. True if it was kept. */
    fun temp(at: Long, c: Double, force: Boolean = false, wallMs: Long = 0L): Boolean {
        if (!(c in -40.0..90.0)) return false
        if (tBoot.isNotEmpty() && (at <= tBoot.last() || !force && abs(c - tC.last()) < 1.0 && at - tBoot.last() < TEMP_EVERY_NS)) return false
        tBoot.add(at); tC.add(c)
        if (tBoot.size > MAX_TEMPS) { tBoot.removeAt(0); tC.removeAt(0) }
        if (wallMs > 0) chart(wallMs, c)
        return true
    }

    /** Adds to the chart. When it is full, the reading that the line between its neighbours shows best goes: never the newest, and never so that a gap appears. */
    private fun chart(ms: Long, c: Double) {
        while (wMs.isNotEmpty() && wMs.last() >= ms) { wMs.removeAt(wMs.size - 1); wC.removeAt(wC.size - 1) }     // the phone's date was set back
        wMs.add(ms); wC.add(c)
        while (wMs[0] < ms - CHART_MS) { wMs.removeAt(0); wC.removeAt(0) }
        while (wMs.size > MAX_CHART) {
            var least = 1; var off = Double.POSITIVE_INFINITY
            for (i in 1 until wMs.size - 1) {
                val over = wMs[i + 1] - wMs[i - 1]
                if (over > TEMP_GAP_NS / 1_000_000) continue
                val d = abs(wC[i] - wC[i - 1] - (wC[i + 1] - wC[i - 1]) * ((wMs[i] - wMs[i - 1]).toDouble() / over))
                if (d < off) { off = d; least = i }
            }
            wMs.removeAt(least); wC.removeAt(least)
        }
    }

    /** The temperature from [t0] to [t1]: straight lines between readings, and the nearest reading outside them. Null with no reading. */
    fun span(t0: Long, t1: Long): TempSpan? {
        if (tBoot.isEmpty() || t1 <= t0) return null
        var i = tBoot.binarySearch(t0).let { if (it >= 0) it + 1 else -it - 1 }     // the first reading after t0
        var at = t0; var c = tempAt(t0)
        var sum = 0.0; var lo = c; var hi = c; var gap = 0L
        // The reading before t0 counts for a gap too: only the part inside the stretch is unlogged.
        var from = if (i > 0) tBoot[i - 1] else t0
        while (at < t1) {
            val inside = i < tBoot.size && tBoot[i] < t1
            val next = if (inside) tBoot[i] else t1
            val cn = if (inside) tC[i] else tempAt(t1)
            val reading = if (i < tBoot.size) tBoot[i] else t1
            if (reading - from > TEMP_GAP_NS) gap += next - at
            sum += (c + cn) / 2 * (next - at)
            lo = min(lo, cn); hi = max(hi, cn)
            at = next; c = cn; from = next; i++
        }
        return TempSpan(sum / (t1 - t0), lo, hi, gap)
    }

    private fun tempAt(t: Long): Double {
        val i = tBoot.binarySearch(t)
        if (i >= 0) return tC[i]
        val k = -i - 1
        if (k == 0) return tC[0]
        if (k == tBoot.size) return tC.last()
        return tC[k - 1] + (tC[k] - tC[k - 1]) * ((t - tBoot[k - 1]).toDouble() / (tBoot[k] - tBoot[k - 1]))
    }

    /**
     * A fresh fix. If it ends a hold of [MIN_HOLD_NS] or more from [heldRaw] (as it was measured, before any correction), the hold is scored first, with
     * what was learnt until now; [used] is the fit flowtime really ran on. Only then does the fix teach anything. Android's own time never ends a hold.
     */
    fun fix(f: HoldTimeFix, heldRaw: ClockFit? = null, used: ClockFit? = heldRaw, wallMs: Long = 0L, why: HoldLeft? = null): HoldScore? {
        val clock = f.src.clock
        if (clock == null) { learn(f); return null }
        if (f.boot <= seenBoot) return null
        val s = if (heldRaw != null && f.boot - heldRaw.boot0 >= MIN_HOLD_NS && (seenBoot == 0L || f.boot - seenBoot >= MIN_HOLD_NS)) score(f, clock, heldRaw, used, wallMs)?.let { if (it.applied) it else it.copy(left = why) } else null
        if (s != null) { scores.add(0, s); while (scores.size > MAX_SCORES) scores.removeAt(scores.size - 1) }
        learn(f)
        seenBoot = f.boot; seenSleep = f.sleepNs
        return s
    }

    private fun score(f: HoldTimeFix, clock: Source, raw: ClockFit, used: ClockFit?, wallMs: Long): HoldScore? {
        val t = span(raw.boot0, f.boot) ?: return null
        val truth = f.boot + f.off
        val asleep = if (seenBoot > 0) share(f.sleepNs - seenSleep, f.boot - seenBoot) else Double.NaN
        val applied = used != null && used !== raw
        // A hold that [correct] leaves alone, for want of temperatures or of learning about sleep, has nothing to show for the learning.
        val learntUtc = if (used != null && applied) used.utcAt(f.boot) else if (blind(t, f.boot - raw.boot0) || sleepUnknown(if (asleep.isNaN()) 0.0 else asleep)) raw.utcAt(f.boot) else f.boot + raw.off0 + moved(raw.boot0, f.boot, t, if (asleep.isNaN()) 0.0 else asleep)
        return HoldScore(wallMs, clock, (f.boot - raw.boot0) / 3.6e12, (raw.utcAt(f.boot) - truth) / 1e6, (learntUtc - truth) / 1e6, f.boundNs / 1e6, t.low, t.high, asleep, applied)
    }

    private fun share(slept: Long, over: Long) = if (over <= 0) 0.0 else (slept.toDouble() / over).coerceIn(0.0, 1.0)

    private fun blind(t: TempSpan, over: Long) = t.gapNs > MAX_UNLOGGED * over
    private fun sleepUnknown(asleep: Double) = asleep * model.seC > MAX_SLEEP_DOUBT_PPM

    /** What the model says UTC minus boot moved by over a stretch, ns. */
    private fun moved(t0: Long, t1: Long, t: TempSpan, asleep: Double) = (model.ppm(t.mean, asleep) * 1e-6 * (t1 - t0)).toLong()

    /** Hours without a reading: the battery may have been [GAP_C] warmer or colder than the straight line across them. ns. */
    private fun unlogged(gapNs: Long) = gapNs * GAP_C * (abs(z[B]) + 2 * sqrt(p[B][B])) * 1e-6

    private fun learn(f: HoldTimeFix) {
        if (last.all { it == null }) { at = f.boot; atSleep = f.sleepNs }
        if (f.boot < at - LATE_NS) return
        val i = f.src.ordinal
        val l = last[i]
        val dt = if (l == null) 0L else f.boot - l.boot
        if (l != null && dt < MIN_PAIR_NS) return
        if (!moveTo(f)) return begin(f)                 // no temperature at all: nothing is known of the time since
        val t = if (l == null) null else span(l.boot, f.boot)
        if (l == null || t == null) return begin(f)
        val ppm = (f.off - l.off).toDouble() / dt * 1e6
        if (abs(ppm) > MAX_PPM) return begin(f)
        // The model's movement since this source's last fix against the measured one.
        val out = z[i] - (f.off - l.off) / 1e6
        val r = scatterMs(f); val v = p[i][i] + r * r
        val k = DoubleArray(N) { p[it][i] / v }; val row = p[i].copyOf()
        for (m in 0 until N) { z[m] -= k[m] * out; for (n in 0 until N) p[m][n] -= k[m] * row[n] }
        z[i] -= (f.off - l.off) / 1e6                    // from now on measured from this fix
        last[i] = f; pairs++
        // Hours another source's pairs reached already aren't counted again.
        val from = max(l.boot, coverEnd); val fromSleep = if (coverEnd > l.boot) coverSleep else l.sleepNs
        if (f.boot > from) {
            hours += (f.boot - from) / 3.6e12; hoursAsleep += share(f.sleepNs - fromSleep, f.boot - from) * (f.boot - from) / 3.6e12
            coverEnd = f.boot; coverSleep = f.sleepNs
            if ((f.boot - from) * 2 >= dt) point(HoldPoint(t.mean, ppm, dt / 3.6e12, share(f.sleepNs - l.sleepNs, dt)), l.boot, f.boot)
        }
    }

    /** Brings every source's last fix on to [f]'s time: the model's movement, the crystal's own wander, and the doubt across hours with no temperature. */
    private fun moveTo(f: HoldTimeFix): Boolean {
        val dt = f.boot - at
        if (dt <= 0) return true
        val t = span(at, f.boot)
        if (t == null) { for (i in 0 until A) forget(i); at = f.boot; atSleep = f.sleepNs; return false }
        val d = dt / 1e12                                // ppm x s / 1000 = ms
        val g = doubleArrayOf(d, d * (t.mean - REF_C), d * share(f.sleepNs - atSleep, dt))
        val gapMs = unlogged(t.gapNs) / 1e6
        val more = WANDER_MS2_PER_S * dt / 1e9 + gapMs * gapMs
        val on = BooleanArray(N) { it < A && last[it] != null }
        // P = F P F' + Q, one side at a time. The wander is the crystal's, so all sources share it.
        for (i in 0 until A) if (on[i]) { for (k in 0..2) z[i] += g[k] * z[A + k]; for (n in 0 until N) for (k in 0..2) p[i][n] += g[k] * p[A + k][n] }
        for (i in 0 until A) if (on[i]) for (n in 0 until N) for (k in 0..2) p[n][i] += g[k] * p[n][A + k]
        for (i in 0 until A) for (j in 0 until A) if (on[i] && on[j]) p[i][j] += more
        at = f.boot; atSleep = f.sleepNs
        return true
    }

    /** Starts a new row of pairs for its source at this fix. What is known of a, b and c stays. */
    private fun begin(f: HoldTimeFix) {
        val i = f.src.ordinal
        forget(i); last[i] = f
        val r = scatterMs(f); p[i][i] = r * r
    }

    private fun forget(i: Int) { last[i] = null; z[i] = 0.0; for (n in 0 until N) { p[i][n] = 0.0; p[n][i] = 0.0 } }

    /** Rounds scatter by about 2 ms at their usual ±24 ms, more when the ± is wider. The bounds of a satellite fit and of Android's time are taken as 95%. */
    private fun scatterMs(f: HoldTimeFix) = when (f.src) {
        HoldSource.GPS -> max(0.1, f.boundNs / 2e6)
        HoldSource.NTP -> max(2.0, f.boundNs / 12e6)
        HoldSource.ANDROID -> f.boundNs / 2e6
    }

    /**
     * Android's own network time, read at [now]: UTC minus boot is between [loMs] and [hiMs]. It stands still until Android has checked the time again, so a
     * change is one new fix, made somewhere since the last reading. Returns it, to be given to [fix]; null when nothing is new, or at the first reading of a
     * boot, whose check can be of any age. A change under [OS_STEP_MS] is left for later: were it only rounding, it would teach that nothing drifts.
     */
    fun osTime(loMs: Long, hiMs: Long, now: Long, sleepNs: Long): HoldTimeFix? {
        if (hiMs < loMs || now <= osBoot) return null
        val first = osBoot == 0L
        val changed = !first && (loMs - osHi >= OS_STEP_MS || osLo - hiMs >= OS_STEP_MS)
        val from = osBoot; val fromSleep = osSleep
        if (first || changed) { osLo = loMs; osHi = hiMs }
        else if (max(osLo, loMs) <= min(osHi, hiMs)) { osLo = max(osLo, loMs); osHi = min(osHi, hiMs) }
        osBoot = now; osSleep = sleepNs
        if (!changed) return null
        // The middle of the two readings, or later if the filter is past it: anywhere between them is inside the bound.
        val boot = max(from + (now - from) / 2, min(at, now))
        val slept = fromSleep + ((sleepNs - fromSleep) * ((boot - from).toDouble() / (now - from))).toLong()
        return HoldTimeFix(HoldSource.ANDROID, boot, (osLo + osHi) * 500_000L, OS_BOUND_NS + NtpFitter.HOLD_NS_PER_S * (now - from) / 1e9, slept)
    }

    /** Neighbouring pairs share a point until it spans two hours: a pair of 20 minutes is too rough to draw. */
    private fun point(n: HoldPoint, from: Long, to: Long) {
        val q = points.lastOrNull()
        if (q != null && pointEnd == from && q.hours < 2.0) {
            val h = q.hours + n.hours
            fun mix(x: Double, y: Double) = (x * q.hours + y * n.hours) / h
            points[points.size - 1] = HoldPoint(mix(q.c, n.c), mix(q.ppm, n.ppm), h, mix(q.asleep, n.asleep))
        } else points.add(n)
        pointEnd = to
        while (points.size > MAX_POINTS) points.removeAt(0)
    }

    /**
     * The held fit [raw] brought up to [now], or null to leave it alone. [sleptNs] is the time asleep since the fit. Only when enough was learnt, when the
     * model's doubt (2 x its error) at the temperatures and the sleep of the hold is no more than the 5 ppm that is always added (so a cold it never learnt
     * from is left alone), when its temperatures were logged ([MAX_UNLOGGED]), when what isn't known about sleep hardly matters for it
     * ([MAX_SLEEP_DOUBT_PPM]), and when the bound comes out smaller than the fit's own. [left] then says why not.
     */
    fun correct(raw: ClockFit, now: Long, sleptNs: Long): HoldCorrection? {
        fun no(why: HoldLeft): HoldCorrection? { left = why; return null }
        left = null
        if (!learnt) return no(HoldLeft.NOT_LEARNT)
        if (raw.boot0 !in 1 until now) return no(HoldLeft.NO_GAIN)
        val t = span(raw.boot0, now) ?: return no(HoldLeft.NO_TEMPERATURE)
        if (blind(t, now - raw.boot0)) return no(HoldLeft.NO_TEMPERATURE)
        val m = model; val asleep = share(sleptNs, now - raw.boot0)
        if (sleepUnknown(asleep)) return no(HoldLeft.NOT_LEARNT_ASLEEP)
        val doubt = 2e3 * maxOf(m.se(t.low, asleep), m.se(t.high, asleep), m.se(t.low), m.se(t.high))      // ns per s
        if (doubt > NtpFitter.HOLD_NS_PER_S) return no(HoldLeft.UNKNOWN_TEMPERATURE)
        val growth = (NtpFitter.HOLD_NS_PER_S + doubt) / 1e9
        val err = raw.err0 + (now - raw.boot0) * growth + unlogged(t.gapNs)
        if (growth >= raw.growth || err >= raw.errAt(now)) return no(HoldLeft.NO_GAIN)
        // From here on the phone is awake: it is about to play.
        val fit = ClockFit(now, raw.off0 + moved(raw.boot0, now, t, asleep), m.ppm(tempAt(now)) * 1e-6, err, growth)
        return HoldCorrection(fit, (fit.utcAt(now) - raw.utcAt(now)) / 1e6, growth * 1e6, t, asleep)
    }

    fun facts(heldMovedMs: Double? = null, heldLeft: HoldLeft? = null): HoldLearnFacts {
        val m = model; val now = currentC
        return HoldLearnFacts(
            stage = if (learnt) HoldStage.LEARNT else if (pairs > 0) HoldStage.LEARNING else HoldStage.NOTHING_YET,
            need = if (learnt) HoldNeed.NOTHING else if (pairs == 0) HoldNeed.FIRST_PAIR else if (pairs < MIN_PAIRS) HoldNeed.MORE_PAIRS else HoldNeed.CLOSER_RATE,
            pairsNeeded = max(0, MIN_PAIRS - pairs), ratePlusMinusPpm = m.bestSe,
            hoursLearnt = hours, hoursAsleep = hoursAsleep, pairs = pairs, a = m.a, b = m.b, seA = m.seA, seB = m.seB, c = m.c, seC = m.seC,
            currentC = now, currentPpm = if (now.isNaN()) Double.NaN else m.ppm(now),
            temps = wMs.indices.map { HoldTemp(wMs[it], wC[it], it > 0 && wMs[it] - wMs[it - 1] > TEMP_GAP_NS / 1_000_000) },
            points = points.toList(), scores = scores.toList(),
            heldCorrected = heldMovedMs != null, heldCorrectedMs = heldMovedMs ?: 0.0, heldLeft = heldLeft,
        )
    }

    /** One thing a line, for a small file. */
    fun encode(): String = buildString {
        append("v $VERSION\nboot $boot\nz ${z.joinToString(" ")}\n")
        for (r in p) append("p ${r.joinToString(" ")}\n")
        append("n $pairs $hours $hoursAsleep\nat $at $atSleep\ncover $coverEnd $coverSleep\nseen $seenBoot $seenSleep\nend $pointEnd\nos $osLo $osHi $osBoot $osSleep\n")
        for (f in last) if (f != null) append("last ${f.src} ${f.boot} ${f.off} ${f.boundNs} ${f.sleepNs}\n")
        for (i in tBoot.indices) append("t ${tBoot[i]} ${tC[i]}\n")
        for (i in wMs.indices) append("w ${wMs[i]} ${wC[i]}\n")
        for (q in points) append("c ${q.c} ${q.ppm} ${q.hours} ${q.asleep}\n")
        for (s in scores) append("s ${s.wallMs} ${s.src} ${s.holdHours} ${s.missPlainMs} ${s.missLearntMs} ${s.fixErrMs} ${s.lowC} ${s.highC} ${s.asleep} ${s.applied} ${s.left ?: "-"}\n")
    }

    companion object {
        private const val VERSION = 2      // 2: sleep, and a last fix for each source. An older file starts afresh.
        private const val A = 3; private const val B = 4; private const val C = 5; private const val N = 6     // places in z and p, after the three sources
        const val REF_C = 25.0
        /** What is assumed before anything is learnt: no drift, give or take 5 ppm, 0.4 ppm per °C, and 15 ppm for a phone asleep all the time.
         * Sleep is that wide because the Galaxy, suspended for 36% of a 33 h hold at 25.5 °C, ran 5.0 ppm below its own awake rate: about -14 ppm asleep, if sleep
         * explains all of it. The boot clock may count from another crystal in suspend. Both are inferred, not shown. [MAX_SLEEP_DOUBT_PPM] keeps so wide a guess
         * from moving heard time.
         */
        const val PRIOR_A = 5.0
        const val PRIOR_B = 0.4
        const val PRIOR_C = 15.0
        /** The share of a hold spent asleep x the error of c, at most: a phone that has hardly learnt asleep isn't corrected after a long sleep. */
        const val MAX_SLEEP_DOUBT_PPM = 0.5
        const val MIN_PAIRS = 3
        /** A tenth of the 5 ppm a hold's bound always grows by: twice this adds a fifth to it, and more learning hardly shows. */
        const val LEARNT_SE_PPM = 0.5
        const val MIN_PAIR_NS = 1_200_000_000_000L
        const val MIN_HOLD_NS = 1_800_000_000_000L
        const val TEMP_GAP_NS = 10_800_000_000_000L
        /** A steady battery is still written down every hour: silence for three hours then means the app wasn't there. */
        const val TEMP_EVERY_NS = 3_500_000_000_000L
        /** Fixes come from several threads: one this much older than the newest is taken as if made with it. */
        const val LATE_NS = 300_000_000_000L
        /** Android's own time is good to about 20 ms (docs/clock-drift.md section 5). */
        const val OS_BOUND_NS = 20e6
        const val OS_STEP_MS = 3L
        const val MAX_PPM = 20.0
        /** How far out the straight line across hours without a reading is taken to be: a guess, on the wide side. */
        const val GAP_C = 25.0
        /**
         * More of a hold than this without a reading, and it is left alone. A choice, made knowing two holds: about 14% of the Moto's was unlogged and 88% of the
         * Galaxy's (33 h with the app closed, 29 Dec 2026), whose correction would have gone the wrong way.
         */
        const val MAX_UNLOGGED = 0.2
        /** The rate moves by about 0.3 ppm over two hours for reasons that aren't temperature: (0.3 ppm x 7200 s)² per 7200 s. */
        const val WANDER_MS2_PER_S = 2.16 * 2.16 / 7200
        const val MAX_TEMPS = 1500
        const val MAX_POINTS = 60
        const val MAX_CHART = 300
        const val CHART_MS = 48 * 3_600_000L
        const val MAX_SCORES = 20

        /** A file that can't be read, or makes no sense, starts afresh. */
        fun decode(text: String): HoldLearner = try { read(text) } catch (_: Exception) { HoldLearner() }

        private fun read(text: String): HoldLearner {
            val l = HoldLearner(); var v = 0; var row = 0
            for (line in text.lineSequence()) {
                val w = line.split(' ')
                fun d(i: Int) = w[i].toDouble()
                when (w[0]) {
                    "v" -> v = w[1].toInt()
                    "boot" -> l.boot = w[1].toInt()
                    "z" -> l.z = DoubleArray(N) { d(it + 1) }
                    "p" -> l.p[row++] = DoubleArray(N) { d(it + 1) }
                    "n" -> { l.pairs = w[1].toInt(); l.hours = d(2); l.hoursAsleep = d(3) }
                    "at" -> { l.at = w[1].toLong(); l.atSleep = w[2].toLong() }
                    "cover" -> { l.coverEnd = w[1].toLong(); l.coverSleep = w[2].toLong() }
                    "os" -> { l.osLo = w[1].toLong(); l.osHi = w[2].toLong(); l.osBoot = w[3].toLong(); l.osSleep = w[4].toLong() }
                    "seen" -> { l.seenBoot = w[1].toLong(); l.seenSleep = w[2].toLong() }
                    "end" -> l.pointEnd = w[1].toLong()
                    "last" -> HoldSource.valueOf(w[1]).let { l.last[it.ordinal] = HoldTimeFix(it, w[2].toLong(), w[3].toLong(), d(4), w[5].toLong()) }
                    "t" -> { l.tBoot.add(w[1].toLong()); l.tC.add(d(2)) }
                    "w" -> { l.wMs.add(w[1].toLong()); l.wC.add(d(2)) }
                    "c" -> l.points.add(HoldPoint(d(1), d(2), d(3), d(4)))
                    "s" -> l.scores.add(HoldScore(w[1].toLong(), Source.valueOf(w[2]), d(3), d(4), d(5), d(6), d(7), d(8), d(9), w[10].toBoolean(), HoldLeft.entries.firstOrNull { it.name == w.getOrNull(11) }))
                }
            }
            val sane = v == VERSION && row == N && l.z.all { it.isFinite() } && l.p.all { r -> r.all { it.isFinite() } } && l.p[A][A] > 0 && l.p[B][B] > 0
            return if (sane) l else HoldLearner()
        }
    }
}
