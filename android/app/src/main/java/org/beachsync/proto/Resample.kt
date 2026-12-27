package org.beachsync.proto

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Changes the sample rate of stereo sound, for sets made on the phone (SetMaker): never in the playout path. A polyphase windowed-sinc filter with an
 * exact ratio, so a set keeps its length to the sample however long it is. Plain Kotlin, tested in simtest/.
 */
class Resample(inRate: Int, outRate: Int) {
    private val up: Int
    private val down: Int
    private val taps: Int
    private val table: Array<FloatArray>   // one short filter for each of the [up] places an output sample can fall between two input samples
    private var held = FloatArray(0)       // interleaved input still needed, oldest first
    private var heldFrames = 0
    private var phase = 0                  // the next output's place, in 1/up of an input sample, from the first held frame's filter
    private var fed = 0L
    private var made = 0L

    init {
        require(inRate in 4000..384000 && outRate in 4000..384000) { "sample rate $inRate" }
        var a = inRate; var b = outRate
        while (b != 0) { val t = a % b; a = b; b = t }
        up = outRate / a; down = inRate / a
        val cut = if (outRate < inRate) outRate.toDouble() / inRate else 1.0   // going down, what the new rate can't hold is filtered out
        val half = (48.0 / cut).toInt()
        taps = 2 * half
        val pass = cut * 0.95                                                  // half-way down the filter's edge: from 44.1 kHz, flat to about 19.5 kHz and nothing past 22.3
        table = Array(up) { p ->
            val h = DoubleArray(taps) { k ->
                val x = k - (half - 1) - p.toDouble() / up
                val w = x / half
                (if (x == 0.0) pass else sin(PI * pass * x) / (PI * x)) * (if (w <= -1 || w >= 1) 0.0 else bessel(BETA * sqrt(1 - w * w)) / bessel(BETA))
            }
            val sum = h.sum()
            FloatArray(taps) { (h[it] / sum).toFloat() }                       // each place passes a steady level unchanged
        }
        // The first output sample is the first input sample: the filter's first half looks at silence before it.
        held = FloatArray(2 * (half - 1) + 8192)
        heldFrames = half - 1
    }

    /** Takes [frames] interleaved stereo frames and gives what can be worked out so far. */
    fun feed(pcm: FloatArray, frames: Int): FloatArray {
        val need = 2 * (heldFrames + frames)
        if (held.size < need) held = held.copyOf(max(need, 2 * held.size))
        System.arraycopy(pcm, 0, held, 2 * heldFrames, 2 * frames)
        heldFrames += frames
        fed += frames
        return run(Long.MAX_VALUE)
    }

    /** The rest, once everything is in: the output is then exactly as long as the input. */
    fun end(): FloatArray {
        val total = (fed * up + down - 1) / down
        val silence = FloatArray(2 * (taps + down))
        val need = 2 * heldFrames + silence.size
        if (held.size < need) held = held.copyOf(need)
        System.arraycopy(silence, 0, held, 2 * heldFrames, silence.size)
        heldFrames += silence.size / 2
        return run(total - made)
    }

    private fun run(most: Long): FloatArray {
        var at = 0; val held = held
        val room = minOf(most, max(0L, (heldFrames - taps + 1).toLong()) * up / down + 1).toInt()
        val out = FloatArray(2 * max(0, room))
        var n = 0
        while (at + taps <= heldFrames && n < room) {
            val h = table[phase]
            // Two by two (there is always an even number): the sums don't wait for each other, which is most of the time a phone spends here.
            var l = 0f; var r = 0f; var l2 = 0f; var r2 = 0f
            var i = 2 * at; var k = 0
            while (k < taps) {
                val a = h[k]; val b = h[k + 1]
                l += a * held[i]; r += a * held[i + 1]; l2 += b * held[i + 2]; r2 += b * held[i + 3]
                i += 4; k += 2
            }
            out[2 * n] = l + l2; out[2 * n + 1] = r + r2
            n++
            phase += down
            at += phase / up
            phase %= up
        }
        heldFrames -= at   // never below 0: the filter is longer than any step
        if (at > 0) System.arraycopy(held, 2 * at, held, 0, 2 * heldFrames)
        made += n
        return if (2 * n == out.size) out else out.copyOf(2 * n)
    }

    private companion object {
        const val BETA = 9.0   // about 90 dB down outside the band
        fun bessel(x: Double): Double { var s = 1.0; var t = 1.0; var k = 1; while (t > 1e-12 * s) { t *= (x / (2 * k)) * (x / (2 * k)); s += t; k++ }; return s }
    }
}
