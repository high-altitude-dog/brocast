package org.beachsync.proto

import java.nio.ByteBuffer

/**
 * The borrowed-time UDP packets (PeerTime) and the subnet test, in plain Kotlin so a JVM test can check them. Big-endian.
 *
 * Request, 9 bytes: magic, type ([PRIME] or [TIMED]), question id. No stamps: the asker keeps t1 and t4 to itself.
 * Answer to [PRIME]: the request echoed, nothing else. Answer to [TIMED], 53 bytes: magic, type, id, then the answering phone's boot-clock
 * stamps t2 (request received) and t3 (answer sent), its flowtime u2 and u3 at those instants (NTP's receive and transmit stamps), its
 * error bound in ns, and a 4-byte source word (GPS, NTP or HOLD; PEER is never sent and is ignored if it is). No keys, no nym.
 */
object PeerWire {
    const val MAGIC = 0x42543101   // "BT", 0x31, version 1
    const val PRIME: Byte = 0
    const val TIMED: Byte = 1
    const val REQ_LEN = 9
    const val ANSWER_LEN = 53
    const val MAX_LEN = 64

    class Answer(val id: Int, val t2: Long, val t3: Long, val u2: Long, val u3: Long, val err: Double, val src: String)

    fun request(out: ByteArray, type: Byte, id: Int) {
        ByteBuffer.wrap(out).putInt(MAGIC).put(type).putInt(id)
    }

    /** The request's type, or null for anything that isn't one. */
    fun requestType(b: ByteArray, len: Int): Byte? {
        if (len != REQ_LEN) return null
        val bb = ByteBuffer.wrap(b, 0, len)
        if (bb.getInt() != MAGIC) return null
        val t = bb.get()
        return if (t == PRIME || t == TIMED) t else null
    }

    fun requestId(b: ByteArray): Int = ByteBuffer.wrap(b).getInt(5)

    /** The head of a timed answer; [stamp] fills in t3 and u3 at the last moment. */
    fun answerHead(out: ByteArray, id: Int, t2: Long, u2: Long, err: Double, src: String) {
        val bb = ByteBuffer.wrap(out).putInt(MAGIC).put(TIMED).putInt(id)
        bb.putLong(9, t2).putLong(25, u2).putDouble(41, err)
        for (i in 0 until 4) out[49 + i] = (src.getOrNull(i)?.code ?: ' '.code).toByte()
    }

    fun stamp(out: ByteArray, t3: Long, u3: Long) {
        ByteBuffer.wrap(out).putLong(17, t3).putLong(33, u3)
    }

    /** A timed answer to question [id], or null for anything else (a late priming echo, a stray, a wrong length). */
    fun answer(b: ByteArray, len: Int, id: Int): Answer? {
        if (len != ANSWER_LEN) return null
        val bb = ByteBuffer.wrap(b, 0, len)
        if (bb.getInt(0) != MAGIC || bb.get(4) != TIMED || bb.getInt(5) != id) return null
        val src = String(CharArray(4) { (b[49 + it].toInt() and 0xff).toChar() }).trim()
        return Answer(id, bb.getLong(9), bb.getLong(17), bb.getLong(25), bb.getLong(33), bb.getDouble(41), src)
    }

    /** Whether [peer] is on the subnet [mine]/[prefix]: both addresses of one family, first [prefix] bits equal. */
    fun sameSubnet(mine: ByteArray, prefix: Int, peer: ByteArray): Boolean {
        if (mine.size != peer.size || prefix < 1 || prefix > mine.size * 8) return false
        var bits = prefix
        for (i in mine.indices) {
            if (bits <= 0) return true
            val mask = if (bits >= 8) 0xff else (0xff shl (8 - bits)) and 0xff
            if ((mine[i].toInt() xor peer[i].toInt()) and mask != 0) return false
            bits -= 8
        }
        return true
    }
}
