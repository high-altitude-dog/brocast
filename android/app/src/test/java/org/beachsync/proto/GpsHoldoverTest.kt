package org.beachsync.proto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/** 7 Dec moto g32: arrival-paired GPS samples jitter ~4 ms, so the holdover rate must not come from the last minute's slope. */
class GpsHoldoverTest {
    private val sec = 1_000_000_000L
    private val rateNsPerS = 800.0          // true +0.8 ppm, as NTP measured on the moto
    private val b0 = 5_000 * sec
    private val o0 = 1_765_000_000L * sec
    private fun trueOff(b: Long) = o0 + Math.round((b - b0) / 1e9 * rateNsPerS)
    private val link = GpsFitter.SILVER_LINK_NS + GpsFitter.SYNTHETIC_BIAS_NS

    /** Feeds [seconds] of 1 Hz samples with 4 ms jitter; returns the last fit and the last boot. */
    private fun run(seconds: Int, ext: Rate? = null, seed: Int = 1): Pair<ClockFit, Long> {
        val rnd = Random(seed)
        val f = GpsFitter()
        var fit: ClockFit? = null
        var b = b0
        for (i in 0 until seconds) {
            b = b0 + i * sec
            val noise = Math.round(rnd.nextGaussianCompat() * 4e6)
            f.add(b, trueOff(b) + noise, 0.0, fit, link, ext)?.let { fit = it }
        }
        return fit!! to b
    }

    private fun Random.nextGaussianCompat(): Double {
        val u1 = nextDouble().coerceAtLeast(1e-12); val u2 = nextDouble()
        return Math.sqrt(-2 * Math.log(u1)) * Math.cos(2 * Math.PI * u2)
    }

    private fun holdErr(fit: ClockFit, end: Long, holdS: Long): Pair<Double, Double> {
        val b = end + holdS * sec
        val err = abs((fit.utcAt(b) - b - trueOff(b)).toDouble())
        return err to fit.errAt(b)
    }

    @Test fun longRunGivesTrueRateAndBoundHoldsFor4h() {
        for (seed in 1..5) {
            val (fit, end) = run(30 * 60, seed = seed)
            assertEquals("slope ppm, seed $seed", 0.8, fit.slope * 1e6, 0.5)
            val (err, bound) = holdErr(fit, end, 4 * 3600)
            assertTrue("seed $seed: error ${err / 1e6} ms over bound ${bound / 1e6} ms", err <= bound)
            assertTrue("seed $seed: error ${err / 1e6} ms", err < 30e6)   // the old fit was -562 ms
        }
    }

    @Test fun shortNoisyWindowAloneGivesNoSlope() {
        val (fit, end) = run(60)
        assertEquals(0.0, fit.slope, 0.0)
        val (err, bound) = holdErr(fit, end, 4 * 3600)
        assertTrue(err <= bound)
    }

    @Test fun ntpRateUsedWhileShort() {
        val (fit, end) = run(60, Rate(rateNsPerS, 300.0, 3600.0))
        assertEquals(0.8, fit.slope * 1e6, 1e-9)
        val (err, bound) = holdErr(fit, end, 4 * 3600)
        assertTrue("error ${err / 1e6} ms over bound ${bound / 1e6} ms", err <= bound)
        assertEquals((2 * 300.0 + GpsFitter.HOLDOVER_DRIFT_NS_PER_S) / 1e9, fit.growth, 1e-15)
    }

    @Test fun poorNtpRateIgnored() {
        val (fit, _) = run(60, Rate(-38_700.0, 5_000.0, 600.0))
        assertEquals(0.0, fit.slope, 0.0)
    }

    @Test fun syntheticBiasInBound() {
        val (fit, _) = run(120)
        assertTrue(fit.err0 >= GpsFitter.SYNTHETIC_BIAS_NS)
    }

    @Test fun staleRestoredFitRejected() {
        val now = 50_000 * sec
        val f = { boot0: Long -> ClockFit(boot0, 0L, -38.7e-6, 1e6, 7e-5) }
        assertFalse(FlowTime.restoredGpsUsable(f(now - 61 * 60 * sec), now))
        assertTrue(FlowTime.restoredGpsUsable(f(now - 59 * 60 * sec), now))
        assertFalse(FlowTime.restoredGpsUsable(f(now + sec), now))
        assertFalse(FlowTime.restoredGpsUsable(f(0L), now))
    }

    @Test fun rateTrackerNeedsBuckets() {
        val t = RateTracker()
        for (i in 0 until 60) t.add(b0 + i * sec, trueOff(b0 + i * sec))
        assertEquals(null, t.rate)
        for (i in 60 until 200) t.add(b0 + i * sec, trueOff(b0 + i * sec))
        assertNotNull(t.rate)
        assertEquals(rateNsPerS, t.rate!!.slope, 1.0)
    }
}
