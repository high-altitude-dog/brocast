package org.beachsync.proto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The six intersection cases of web/test/ensemble.test.ts, so the page and the app agree. */
class NtpRoundTest {
    private fun iv(vararg p: Pair<Double, Double>) = p.map { RoundAnswer(100.0, it.first, it.second) }
    private fun near(a: Double, b: Double) = abs(a - b) < 1e-12

    @Test fun intersectionIsTheOverlapMidpoint() {
        val s = intersectRound(iv(0.0 to 0.1, 0.1 to 0.1, 0.0 to 0.05, 0.03 to 0.01))
        assertNotNull(s); assertTrue(near(s!!.off, 0.03)); assertTrue(near(s.bound, 0.01))
    }

    @Test fun farServersNarrowRatherThanWiden() {
        val r = iv(0.0 to 0.09, 0.15 to 0.2, -0.15 to 0.2, 0.1 to 0.2, -0.12 to 0.2)
        val s = intersectRound(r); val m = combineRound(r)
        assertNotNull(s); assertNotNull(m)
        assertTrue("cut ${s!!.bound}", s.bound < 0.09)
        assertTrue("mean ${m!!.bound}", m.bound > 0.15)
        for (x in listOf(-0.01, 0.0, 0.01)) assertTrue(abs(x - s.off) <= s.bound + 1e-12)
    }

    @Test fun falsetickerIsLeftOut() {
        val s = intersectRound(iv(0.0 to 0.02, 0.01 to 0.02, -0.01 to 0.02, 0.005 to 0.02, 5.0 to 0.01))
        assertNotNull(s); assertTrue(abs(s!!.off) < 1e-12); assertTrue(near(s.bound, 0.01))
    }

    @Test fun noMajorityOrUnderFourGivesNull() {
        assertNull(intersectRound(iv(0.0 to 0.01, 1.0 to 0.01, 2.0 to 0.01, 3.0 to 0.01)))
        assertNull(intersectRound(iv(0.0 to 0.01, 0.0 to 0.01, 0.0 to 0.01, 3.0 to 0.01, 4.0 to 0.01, 5.0 to 0.01)))
        assertNull(intersectRound(iv(0.0 to 0.1, 0.0 to 0.1, 0.0 to 0.1)))
    }

    @Test fun cutNeverClaimsUnderOneMillisecond() {
        val s = intersectRound(iv(0.0 to 0.01, 0.02 to 0.01, 0.01 to 0.01, 0.015 to 0.005))
        assertEquals(MIN_BOUND_S, s!!.bound, 0.0); assertTrue(near(s.off, 0.01))
    }

    @Test fun distantAnswersAreWidenedByDrift() {
        fun at(t: Double, off: Double, b: Double) = RoundAnswer(t, off, b)
        val s = intersectRound(listOf(at(0.0, 0.0, 0.01), at(0.0, 0.019, 0.01), at(100.0, 0.019, 0.01), at(100.0, 0.0, 0.01)))
        assertNotNull(s); assertTrue(near(s!!.bound, (0.001 + 0.005) / 2))
    }

    @Test fun roundIntersectsAllAndLeavesOutTheOddOne() {
        val r = decideRound((listOf(0.0, 0.001, 0.002, 0.0015, 0.0005, 0.001, 0.0012, 9.0)).map { RoundAnswer(1.0, it, 0.02) })
        assertNotNull(r); assertEquals("intersection", r!!.method); assertEquals(NtpFate.REJECTED_BY_INTERSECTION, r.fate[7])
    }
}
