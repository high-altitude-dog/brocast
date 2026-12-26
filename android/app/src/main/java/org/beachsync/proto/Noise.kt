package org.beachsync.proto

/**
 * What one source of randomness has given so far (Entropy.kt, docs/keys.md). Plain Kotlin, tested in simtest. It keeps the readings and the times they came
 * at, up to [cap] bytes, and whether the readings ever changed: a sensor that says the same every time gives no noise, and the times alone don't count.
 * One thread adds; [size], [varies] and [full] may be read from any.
 */
class Noise(private val cap: Int = 16_384) {
    private val buf = ByteArray(cap)
    private var first: FloatArray? = null
    @Volatile var size = 0
        private set
    @Volatile var varies = false
        private set
    val full get() = size > cap - 64

    /** One reading: up to 8 values, whole, and when it came. */
    fun add(values: FloatArray, tNs: Long) {
        val n = minOf(values.size, 8)
        if (n * 4 + 8 > cap - size) return
        val f = first
        if (f == null) first = values.copyOf(n)
        else if (!varies) for (i in 0 until n) if (values[i].toRawBits() != f.getOrElse(i) { 0f }.toRawBits()) { varies = true; break }
        var at = size
        for (i in 0 until n) { val v = values[i].toRawBits(); for (k in 0..3) buf[at++] = (v ushr (8 * k)).toByte() }
        for (k in 0..7) buf[at++] = (tNs ushr (8 * k)).toByte()
        size = at
    }

    /** Bytes that are noise already (a clock's jitter, the low bits of a microphone or a camera). */
    fun add(b: ByteArray, n: Int = b.size) {
        val m = minOf(n, cap - size)
        for (i in 0 until m) { buf[size + i] = b[i]; if (!varies && b[i] != (if (size > 0) buf[0] else b[0])) varies = true }
        size += m
    }

    /** Why it's no use, or null. */
    fun fault(): String? = if (size == 0) "gave nothing" else if (!varies) "always the same" else null

    /** What it gave, in hex, for the engine to mix. Nothing is left here after. */
    fun takeHex(): String {
        val out = StringBuilder(size * 2)
        for (i in 0 until size) { val v = buf[i].toInt() and 0xff; out.append(HEX[v ushr 4]).append(HEX[v and 15]) }
        wipe()
        return out.toString()
    }

    fun wipe() { buf.fill(0); first?.fill(0f); first = null; size = 0; varies = false }

    private companion object { const val HEX = "0123456789abcdef" }
}

/** The lowest [bits] (2 or 4) of each byte, packed, so that no picture or sound can be made of what's kept. [step] is the distance between the bytes used. */
fun lowBits(from: ByteArray, bits: Int, max: Int, step: Int = 1): ByteArray {
    val per = 8 / bits
    val out = ByteArray(minOf(max, from.size / step / per))
    val mask = (1 shl bits) - 1
    for (i in out.indices) { var v = 0; for (k in 0 until per) v = (v shl bits) or (from[(i * per + k) * step].toInt() and mask); out[i] = v.toByte() }
    return out
}
