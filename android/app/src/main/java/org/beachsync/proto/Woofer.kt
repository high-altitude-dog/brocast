package org.beachsync.proto

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The Woofer channel's settings (hand-off 78), as one immutable snapshot: the UI replaces the whole object and the audio thread
 * reads the reference once a chunk, as with [NudgeState]. Persisted by the activity; the channel itself is not.
 */
class WooferParams(val crossoverHz: Int = 120, val levelDb: Int = 0, val flip: Boolean = false) {
    fun with(crossoverHz: Int = this.crossoverHz, levelDb: Int = this.levelDb, flip: Boolean = this.flip) = WooferParams(crossoverHz, levelDb.coerceIn(MIN_DB, MAX_DB), flip)

    companion object {
        val DEFAULT = WooferParams()
        val CROSSOVERS = intArrayOf(80, 100, 120, 150)
        const val MIN_DB = -12
        const val MAX_DB = 6
    }
}

/**
 * The Woofer signal path, after the mono sum: a 4th-order Linkwitz-Riley low-pass (two cascaded Butterworth biquads, Q 0.707),
 * the bass level, the optional polarity flip, then a look-ahead limiter with its ceiling at -1 dBFS.
 *
 * Plain Kotlin and allocation-free after construction: every buffer is made here, once, and [prepare] and [process] only do
 * arithmetic, so it is safe on the audio thread and testable in simtest. A crossover, level or polarity change glides (about
 * 80 ms for the crossover, 30 ms for the gain, which passes through zero for a flip), so changes never click.
 *
 * Its total delay, [delaySamples]: the filter's group delay at the crossover plus the limiter's look-ahead. The Renderer reads the
 * stream that far ahead for this channel, so the bass is heard on the beat with the other phones without touching the clock loop.
 */
class Woofer {
    // Biquad coefficients (the same for both stages) and the two stages' transposed direct form II state.
    private var b0 = 0.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private var z1a = 0.0; private var z2a = 0.0; private var z1b = 0.0; private var z2b = 0.0

    private var params: WooferParams? = null
    private var fcTarget = 120.0
    private var gainTarget = 1.0
    /** The crossover now, in Hz: glides toward the snapshot's. */
    var fc = 120.0
        private set
    private var gain = 1.0          // signed: the flip is a negative gain, so it fades through zero
    private var gainStep = 0.0
    /** The delay at the start and end of the last prepared chunk, in samples; interpolate across the chunk. */
    var delayStart = delaySamples(120.0)
        private set
    var delayEnd = delayStart
        private set

    // Limiter: a delay line of LOOKAHEAD samples, a sliding minimum of the gain each sample needs over WINDOW samples
    // (a monotonic deque), a moving average of that minimum over WINDOW samples, then an instant-attack, slow-release envelope.
    // Every sample's needed gain is in each of the WINDOW minima that the average covers, so the output never passes the ceiling.
    private val line = FloatArray(RING)
    private val dqVal = FloatArray(RING)
    private val dqIdx = LongArray(RING)
    private var dqHead = 0
    private var dqCount = 0
    private val box = FloatArray(WINDOW)
    private var boxAt = 0
    private var boxSum = WINDOW.toDouble()
    private var env = 1.0
    private var n = 0L

    /** Clears all state: on start, after a jump in the stream, and whenever the channel starts using it. */
    fun reset(p: WooferParams) {
        z1a = 0.0; z2a = 0.0; z1b = 0.0; z2b = 0.0
        java.util.Arrays.fill(line, 0f)
        java.util.Arrays.fill(box, 1f)
        boxSum = WINDOW.toDouble(); boxAt = 0
        dqHead = 0; dqCount = 0
        env = 1.0; n = 0L
        params = p
        fcTarget = p.crossoverHz.toDouble(); gainTarget = signedGain(p)
        fc = fcTarget; gain = gainTarget; gainStep = 0.0
        coefficients(fc)
        delayStart = delaySamples(fc); delayEnd = delayStart
    }

    /** Once a chunk, before [process]: takes the snapshot, moves the crossover and gain along their glides. No allocation. */
    fun prepare(p: WooferParams, frames: Int) {
        if (p !== params) { params = p; fcTarget = p.crossoverHz.toDouble(); gainTarget = signedGain(p) }
        delayStart = delaySamples(fc)
        if (fc != fcTarget) {
            fc += (fcTarget - fc) * (1 - exp(-frames / (FC_GLIDE_S * Renderer.RATE)))
            if (abs(fc - fcTarget) < 0.05) fc = fcTarget
            coefficients(fc)
        }
        delayEnd = delaySamples(fc)
        var g1 = gain + (gainTarget - gain) * (1 - exp(-frames / (GAIN_GLIDE_S * Renderer.RATE)))
        if (abs(g1 - gainTarget) < 1e-4) g1 = gainTarget
        gainStep = (g1 - gain) / frames
    }

    /** One mono sample in, one out: filter, level, then the limiter (which delays by [LOOKAHEAD] samples). */
    fun process(x: Float): Float {
        val s = x.toDouble()
        val ya = b0 * s + z1a
        z1a = b1 * s - a1 * ya + z2a
        z2a = b2 * s - a2 * ya
        val yb = b0 * ya + z1b
        z1b = b1 * ya - a1 * yb + z2b
        z2b = b2 * ya - a2 * yb
        gain += gainStep
        val y = (yb * gain).toFloat()

        // The gain this sample needs, into the sliding minimum.
        val a = abs(y)
        val need = if (a > CEILING) CEILING / a else 1f
        while (dqCount > 0 && dqVal[(dqHead + dqCount - 1) and MASK] >= need) dqCount--
        val back = (dqHead + dqCount) and MASK
        dqVal[back] = need; dqIdx[back] = n; dqCount++
        while (dqIdx[dqHead] <= n - WINDOW) { dqHead = (dqHead + 1) and MASK; dqCount-- }
        val held = dqVal[dqHead]
        boxSum += held - box[boxAt]
        box[boxAt] = held
        boxAt = if (boxAt + 1 == WINDOW) 0 else boxAt + 1
        val smooth = boxSum / WINDOW
        env = if (smooth < env) smooth else env + (smooth - env) * RELEASE

        val w = (n and MASK.toLong()).toInt()
        line[w] = y
        val out = line[(w - LOOKAHEAD) and MASK]
        n++
        return (out * env).toFloat()
    }

    private fun coefficients(f: Double) {
        // RBJ low-pass, Q = 1/sqrt(2): a 2nd-order Butterworth. Two in series make the LR4.
        val w0 = 2 * PI * f / Renderer.RATE
        val alpha = sin(w0) / (2 * Q)
        val cw = cos(w0)
        val a0 = 1 + alpha
        b0 = (1 - cw) / 2 / a0; b1 = (1 - cw) / a0; b2 = b0
        a1 = -2 * cw / a0; a2 = (1 - alpha) / a0
    }

    companion object {
        const val Q = 0.7071067811865476
        const val LOOKAHEAD = 240                 // 5 ms at 48 kHz
        const val WINDOW = LOOKAHEAD + 1
        private const val RING = 256
        private const val MASK = RING - 1
        val CEILING = 10.0.pow(-1.0 / 20).toFloat()    // -1 dBFS
        private const val RELEASE_S = 0.1
        private val RELEASE = 1 - exp(-1.0 / (RELEASE_S * Renderer.RATE))
        private const val FC_GLIDE_S = 0.08
        private const val GAIN_GLIDE_S = 0.03

        fun signedGain(p: WooferParams) = 10.0.pow(p.levelDb / 20.0) * if (p.flip) -1 else 1

        /**
         * The LR4's group delay at its crossover: each Butterworth stage gives sqrt(2) / (2 pi fc), so the pair gives
         * sqrt(2) / (pi fc): 3.75 ms at 120 Hz. The bilinear transform's warping changes this by under 0.1% at these frequencies.
         */
        fun groupDelayS(fc: Double) = sqrt(2.0) / (PI * fc)

        /** Everything the Woofer path delays the music by, in samples: group delay plus the look-ahead. */
        fun delaySamples(fc: Double) = groupDelayS(fc) * Renderer.RATE + LOOKAHEAD

        /** The same in ms, for the screens. */
        fun delayMs(crossoverHz: Int) = delaySamples(crossoverHz.toDouble()) * 1000.0 / Renderer.RATE
    }
}
