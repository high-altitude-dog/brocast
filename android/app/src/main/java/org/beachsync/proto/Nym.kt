package org.beachsync.proto

/**
 * Nyms, worked out from a public key alone (nym v2, the same as pears/engine/nym.js): h = BLAKE2b-256("brocast/nym/v2" + the 32 key bytes).
 * A station's: colour = colours[h[0] & 63], fruit = fruits[h[1] & 63], animal = animals[h[2]]. A person's: doing = doings[h[3]], the same colour, breed = breeds[h[4] & 63].
 * Plain Kotlin, no Android, so the desktop test can run it.
 */
class NymWords(val colours: List<String>, val fruits: List<String>, val animals: List<String>, val doings: List<String>, val breeds: List<String>) {
    companion object {
        /** Reads nym-words.json: lists of quoted words, each under its name. */
        fun parse(json: String): NymWords {
            fun list(name: String): List<String> {
                val body = Regex("\"$name\"\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL).find(json)?.groupValues?.get(1) ?: return emptyList()
                return Regex("\"([^\"]*)\"").findAll(body).map { it.groupValues[1] }.toList()
            }
            return NymWords(list("colours"), list("fruits"), list("animals"), list("doings"), list("breeds"))
        }
    }
}

private fun hashOf(key: ByteArray) = Blake2b.digest256("brocast/nym/v2".toByteArray(Charsets.UTF_8) + key).map { it.toInt() and 0xff }

/** A station's nym in capitals with spaces, e.g. "OPAL BANANA SCALLOP"; null if the key isn't 32 bytes or the word lists are short. */
fun nymOfKey(key: ByteArray, words: NymWords): String? {
    if (key.size != 32 || words.colours.size < 64 || words.fruits.size < 64 || words.animals.size < 256) return null
    val h = hashOf(key)
    return "${words.colours[h[0] and 63]} ${words.fruits[h[1] and 63]} ${words.animals[h[2]]}".uppercase()
}

/** A person's nym, e.g. "LIFTING OPAL KEESHOND"; null as above. */
fun nymOfPerson(key: ByteArray, words: NymWords): String? {
    if (key.size != 32 || words.colours.size < 64 || words.doings.size < 256 || words.breeds.size < 64) return null
    val h = hashOf(key)
    return "${words.doings[h[3]]} ${words.colours[h[0] and 63]} ${words.breeds[h[4] and 63]}".uppercase()
}

/** The nym of a 64-hex key, a station's unless [of] says otherwise, or null if the key is malformed. */
fun nymOfHexKey(hex: String, words: NymWords, of: (ByteArray, NymWords) -> String? = ::nymOfKey): String? {
    if (!Regex("[0-9a-fA-F]{64}").matches(hex)) return null
    return of(ByteArray(32) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }, words)
}

/** BLAKE2b (RFC 7693), unkeyed, 32-byte digest. Whole message in memory; fine for 46 bytes. */
object Blake2b {
    private val IV = longArrayOf(
        0x6a09e667f3bcc908L, -0x4498517a7b3558c5L, 0x3c6ef372fe94f82bL, -0x5ab00ac5a0e2c90fL,
        0x510e527fade682d1L, -0x64fa9773d4c193e1L, 0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L,
    )
    private val SIGMA = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15), intArrayOf(14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3),
        intArrayOf(11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4), intArrayOf(7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8),
        intArrayOf(9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13), intArrayOf(2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9),
        intArrayOf(12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11), intArrayOf(13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10),
        intArrayOf(6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5), intArrayOf(10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0),
    )

    fun digest256(msg: ByteArray): ByteArray {
        val h = IV.copyOf()
        h[0] = h[0] xor 0x01010000L xor 32L   // parameter block: digest length 32, no key, fanout 1, depth 1
        var done = 0L
        var off = 0
        // every block but the last, then the last one (zero-padded; an empty message is one empty last block)
        while (msg.size - off > 128) { done += 128; compress(h, msg, off, done, false); off += 128 }
        val last = ByteArray(128).also { System.arraycopy(msg, off, it, 0, msg.size - off) }
        compress(h, last, 0, done + (msg.size - off), true)
        return ByteArray(32) { (h[it / 8] ushr (8 * (it % 8))).toByte() }
    }

    private fun compress(h: LongArray, block: ByteArray, off: Int, t: Long, final: Boolean) {
        val m = LongArray(16) { w -> var v = 0L; for (k in 7 downTo 0) v = (v shl 8) or (block[off + w * 8 + k].toLong() and 0xff); v }
        val v = LongArray(16)
        for (i in 0..7) { v[i] = h[i]; v[i + 8] = IV[i] }
        v[12] = v[12] xor t   // counter high word is 0 for anything we hash
        if (final) v[14] = v[14].inv()
        fun g(a: Int, b: Int, c: Int, d: Int, x: Long, y: Long) {
            v[a] = v[a] + v[b] + x; v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 32)
            v[c] = v[c] + v[d]; v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 24)
            v[a] = v[a] + v[b] + y; v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 16)
            v[c] = v[c] + v[d]; v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 63)
        }
        for (r in 0 until 12) {
            val s = SIGMA[r % 10]
            g(0, 4, 8, 12, m[s[0]], m[s[1]]); g(1, 5, 9, 13, m[s[2]], m[s[3]]); g(2, 6, 10, 14, m[s[4]], m[s[5]]); g(3, 7, 11, 15, m[s[6]], m[s[7]])
            g(0, 5, 10, 15, m[s[8]], m[s[9]]); g(1, 6, 11, 12, m[s[10]], m[s[11]]); g(2, 7, 8, 13, m[s[12]], m[s[13]]); g(3, 4, 9, 14, m[s[14]], m[s[15]])
        }
        for (i in 0..7) h[i] = h[i] xor v[i] xor v[i + 8]
    }
}
