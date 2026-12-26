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

    @Test fun usnoHostsAreNotListed() {
        val hosts = parseNtpHosts(File("src/main/assets/ntp-servers.json").readText()).map { it.host }
        assertFalse(hosts.any { it.contains("usno") })
    }

    @Test fun nistAndNictAskedOncePer256s() {
        assertEquals(256_000L, minAskIntervalMs("time-a-wwv.nist.gov")); assertEquals(256_000L, minAskIntervalMs("ntp.nict.jp"))
        assertEquals(256_000L, minAskIntervalMs("ntp.nict.go.jp")); assertEquals(4_000L, minAskIntervalMs("ntp1.npl.co.uk"))
        assertTrue(mayAsk("time-a-g.nist.gov", null, 0L))
        for (gap in listOf(45_000L, 135_000L, 255_999L)) assertFalse("$gap", mayAsk("time-a-g.nist.gov", 1_000L, 1_000L + gap))
        assertTrue(mayAsk("ntp.nict.jp", 1_000L, 1_000L + 256_000L))
        assertFalse(mayAsk("ntp.nict.jp", 1_000L, 1_000L + 45_000L))
        assertTrue(mayAsk("ntp1.npl.co.uk", 1_000L, 1_000L + 45_000L))
        // every NIST/NICT host in the list is covered
        for (h in parseNtpHosts(File("src/main/assets/ntp-servers.json").readText()).map { it.host })
            if (h.endsWith("nist.gov") || h.contains("nict.")) assertEquals(h, 256_000L, minAskIntervalMs(h))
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

    @Test fun onePerSiteKeepsLowestRttAndFallsBack() {
        val hosts = parseNtpHosts(File("src/main/assets/ntp-servers.json").readText())
        val site = siteKeys(hosts)
        // 7 Dec balcony round: two NIST Fort Collins hosts and two NPL hosts (was USNO until 11 Dec) answered.
        val a = listOf("time-b-wwv.nist.gov" to 40L, "time-a-wwv.nist.gov" to 35L, "ntp1.npl.co.uk" to 30L,
            "ntp2.npl.co.uk" to 31L, "ptbtime1.ptb.de" to 60L, "unlisted.example.org" to 50L)
        val s = onePerSite(a, site, { it.first }) { it.second }
        assertEquals(listOf("time-a-wwv.nist.gov", "ntp1.npl.co.uk", "ptbtime1.ptb.de", "unlisted.example.org"), s.kept.map { it.first })
        assertEquals(listOf("time-b-wwv.nist.gov", "ntp2.npl.co.uk"), s.dropped.map { it.first })
        // No two kept answers share operator + city.
        assertEquals(s.kept.size, s.kept.map { site[it.first] ?: it.first }.distinct().size)
        // The nearest Fort Collins host gave no answer: the next one of that site stands in.
        val f = onePerSite(a.filter { it.first != "time-a-wwv.nist.gov" }, site, { it.first }) { it.second }
        assertTrue("time-b-wwv.nist.gov" in f.kept.map { it.first }); assertTrue(f.dropped.none { it.first.endsWith("wwv.nist.gov") })
    }
}
