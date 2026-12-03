package org.beachsync.proto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerWireTest {
    @Test fun offsetAndBound() {
        // Lender's UTC = boot + 5 s exactly; asker's boot is lender's boot - 2 s. One-way 1 ms each way, 0.2 ms hold.
        val t1 = 10_000_000_000L; val t2 = 12_001_000_000L; val t3 = 12_001_200_000L; val t4 = 10_002_200_000L
        val s = peerSample(t1, t4, t2, t3, t2 + 5_000_000_000L, t3 + 5_000_000_000L, 300_000.0)!!
        assertEquals(7_000_000_000L, s.off)   // asker's UTC - boot
        assertEquals(1_000_000.0 + 300_000.0 + PEER_MARGIN_NS, s.bound, 1.0)
        assertNull(peerSample(t1, t1, t2, t3, 0, 0, 0.0))
    }

    @Test fun wireRoundTrip() {
        val req = ByteArray(PeerWire.REQ_LEN); PeerWire.request(req, PeerWire.TIMED, 1003)
        assertEquals(PeerWire.TIMED, PeerWire.requestType(req, req.size)); assertEquals(1003, PeerWire.requestId(req))
        assertNull(PeerWire.requestType(req, 8))
        val out = ByteArray(PeerWire.ANSWER_LEN)
        PeerWire.answerHead(out, 1003, 11L, 22L, 1.5e5, "HOLD"); PeerWire.stamp(out, 33L, 44L)
        val a = PeerWire.answer(out, out.size, 1003)!!
        assertEquals(listOf(11L, 33L, 22L, 44L), listOf(a.t2, a.t3, a.u2, a.u3)); assertEquals("HOLD", a.src); assertEquals(1.5e5, a.err, 0.0)
        PeerWire.answerHead(out, 1003, 1, 1, 0.0, "NTP"); assertEquals("NTP", PeerWire.answer(out, out.size, 1003)!!.src)
        assertNull(PeerWire.answer(out, out.size, 1004)); assertNull(PeerWire.answer(req, req.size, 1003))
    }

    @Test fun subnet() {
        fun ip(s: String) = s.split('.').map { it.toInt().toByte() }.toByteArray()
        assertTrue(PeerWire.sameSubnet(ip("192.168.1.20"), 24, ip("192.168.1.200")))
        assertFalse(PeerWire.sameSubnet(ip("192.168.1.20"), 24, ip("192.168.2.20")))
        assertTrue(PeerWire.sameSubnet(ip("10.0.0.5"), 22, ip("10.0.3.9")))
        assertFalse(PeerWire.sameSubnet(ip("10.0.0.5"), 22, ip("10.0.4.9")))
        assertFalse(PeerWire.sameSubnet(ip("10.0.0.5"), 0, ip("10.0.0.6")))
        assertNotNull(ip("1.2.3.4"))
    }
}
