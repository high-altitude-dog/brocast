package org.beachsync.proto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** User rule, 7 Dec: all stratum 1 hosts, RTT cap per round, then intersection, IQR and mean. */
class NtpSelectionTest {
    @Test fun removedHostsAreNotListed() {
        val hosts = parseNtpHosts(File("src/main/assets/ntp-servers.json").readText()).map { it.host }
        assertTrue(hosts.size >= 100)
        for (h in listOf("tick.usno.navy.mil", "tock.usno.navy.mil", "time-c-g.nist.gov")) assertFalse(h, h in hosts)
    }

    @Test fun rttCapDropsSlowAnswers() {
        val c = capByRtt(listOf(100L, 300L, 200L, 900L), 250L) { it }
        assertEquals(listOf(100L, 200L), c.kept); assertEquals(listOf(300L, 900L), c.ignored); assertFalse(c.fellBack)
        val all = capByRtt(listOf(400L, 300L), 250L) { it }
        assertEquals(listOf(300L), all.kept); assertTrue(all.fellBack)
    }

    @Test fun noMajorityFallsBackToIqrMeanOnAll() {
        // Six narrow, mutually disjoint intervals: no overlap of MIN_REPLIES, so IQR + mean over all answers.
        val r = listOf(0.0, 0.010, 0.020, 0.030, 0.040, 1.0).map { RoundAnswer(100.0, it, 0.001) }
        val res = decideRound(r)
        assertNotNull(res); assertEquals("mean", res!!.method)
        assertEquals(NtpFate.REJECTED_BY_IQR, res.fate[5])
    }
}
