package org.beachsync.proto

import kotlin.math.abs

/**
 * Works out a route's headphone lag from the shared table, the earcup test or the two-phone handshake. Plain Kotlin, tested
 * in simtest/. It only does the arithmetic: nothing here touches the audio thread, and nothing uses these values yet.
 *
 * A larger lag makes the app output earlier, so a phone or route that's later by x ms needs x ms more lag. All times are in
 * ms. Every lag is relative to REFERENCE: the table can't yet say what the absolute delay to the ear is.
 */
enum class CalSource { NONE, TABLE, EARCUP, HANDSHAKE, TYPED, BY_EAR }   // BY_EAR: a value nudged by ear in the Sync view, kept on top of another

data class Calibration(val lagMs: Double, val plusMinusMs: Double, val source: CalSource, val measuredUtcMs: Long = 0L)

data class RouteKey(val model: String, val route: String)

/** Middle value, how far readings typically sit from it, and how many there were. */
data class Readings(val medianMs: Double, val scatterMs: Double, val count: Int)

object CalLimits {
    const val MIN_READINGS = 5
    const val MAX_SCATTER_MS = 2.0
    /** Sound travels about 0.34 m in 1 ms, so phones "side by side" shouldn't show more than this. */
    const val MAX_DISTANCE_MS = 5.0
    /** Used when nothing is known. Bluetooth alone can be hundreds of ms out, so this claims nothing. */
    const val UNKNOWN_PLUS_MINUS_MS = 300.0
}

/** Empty readings give null, so a test that heard nothing can never produce a value. */
fun summarise(readingsMs: DoubleArray): Readings? {
    if (readingsMs.isEmpty()) return null
    val med = median(readingsMs)
    return Readings(med, median(DoubleArray(readingsMs.size) { abs(readingsMs[it] - med) }), readingsMs.size)
}

private fun median(x: DoubleArray): Double {
    val s = x.sortedArray()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}

private fun usable(r: Readings?) = r != null && r.count >= CalLimits.MIN_READINGS && r.scatterMs <= CalLimits.MAX_SCATTER_MS

/** Measured values, for the routes tested so far. Relative to the Pixel's speaker. */
object LatencyTable {
    const val REFERENCE = "Pixel 10 Pro"
    private val rows = mapOf(
        RouteKey(REFERENCE, "speaker") to Calibration(0.0, 3.0, CalSource.TABLE),
        // 4 Nov 2026: five runs of measure/quicktest.py, both phones on GPS at about ±0.2 ms, gave 14.3 to 14.9 ms (mean 14.7), and
        // setting 14.7 ms brought the gap to -0.04 and -0.09 ms. Across pitches it ranges about ±2 ms, hence the ±2.0. The 2 Nov tick tests
        // had given 18 to 22 ms; the difference is unexplained. One phone of this model, so model variation is unknown.
        RouteKey("SM-A166B", "speaker") to Calibration(14.7, 2.0, CalSource.TABLE),
    )

    /** How far ahead of the output time stamps playback writes to this model's own speaker (`ahead_ms`), as it nearly always is and as it was when the delays above were measured. */
    private val paths = mapOf(REFERENCE to 189.0, "SM-A166B" to 178.0, "moto g32" to 107.0)
    fun pathMs(model: String): Double = paths[model] ?: Double.NaN

    fun lookup(key: RouteKey): Calibration = rows[key] ?: Calibration(0.0, CalLimits.UNKNOWN_PLUS_MINUS_MS, CalSource.NONE)
}

/**
 * Notices when the way to a phone's speaker isn't its usual length ([usualMs]). In a month of logs the Pixel's was 189 ms in 80 runs of 88, else 149, 169 or 229; the Moto's 107
 * in 97 of 105, else 187. It stays so when the app restarts. On 26 Dec 2026 the Pixel went from 189 to 169 and its sound came 20 ms later, by the laptop's mics and by
 * the speaker test: the time stamps had moved, not the sound. This only tells: it changes no timing.
 */
class PathWatch(private val usualMs: Double) {
    private var from = 0L; private var lo = 0.0; private var hi = 0.0; private var sum = 0.0; private var n = 0
    private var told = Double.NaN

    /** How much longer than usual the path is, once it has kept still for 8 s and that's news; else null. 0: usual again. */
    fun see(aheadMs: Double, bootNs: Long): Double? {
        if (usualMs.isNaN()) return null
        if (aheadMs.isNaN() || n > 0 && (maxOf(hi, aheadMs) - minOf(lo, aheadMs) > 8)) { n = 0; if (aheadMs.isNaN()) return null }
        if (n == 0) { from = bootNs; lo = aheadMs; hi = aheadMs; sum = 0.0 }
        lo = minOf(lo, aheadMs); hi = maxOf(hi, aheadMs); sum += aheadMs; n++
        if (n < 4 || bootNs - from < 8_000_000_000L) return null
        val off = (sum / n - usualMs).let { if (abs(it) < 8) 0.0 else it }
        n = 0
        if (abs(off - (if (told.isNaN()) 0.0 else told)) < 8) return null
        told = off
        return off
    }
}

/** What the listener saved for this route beats the table. Saving a new value replaces the old one, whichever method made it. */
fun chooseCalibration(saved: Calibration?, table: Calibration): Calibration = saved ?: table

data class HandshakeResult(val laterMs: Double, val distanceMs: Double, val plusMinusMs: Double)

/**
 * Each phone records both phones' clicks, and subtracts the time it heard B's from the time it heard A's:
 *     at A's mic: (A's output + A's mic) - (B's output + distance + A's mic) = A's output - B's output - distance
 *     at B's mic: (A's output + distance + B's mic) - (B's output + B's mic) = A's output - B's output + distance
 * Each mic's own latency cancels within its subtraction, and averaging cancels the distance. Each click's scheduled time must
 * already be taken off, so that only output latency remains. Positive laterMs means phone A's sound comes out later.
 *
 * Each phone's speaker sits a little way from its own mic, which adds an error this can't see: the reason for the ± floor.
 */
fun handshake(atA: Readings?, atB: Readings?, clockPlusMinusMs: Double): HandshakeResult? {
    if (!usable(atA) || !usable(atB)) return null
    val distance = (atB!!.medianMs - atA!!.medianMs) / 2
    if (abs(distance) > CalLimits.MAX_DISTANCE_MS) return null
    val spread = atA.scatterMs + atB.scatterMs
    return HandshakeResult((atA.medianMs + atB.medianMs) / 2, distance, 0.5 + spread / 2 + clockPlusMinusMs)
}

/** The new lag for phone A, when both phones ran the handshake at their current lags. */
fun lagFromHandshake(lagAMs: Double, r: HandshakeResult, utcMs: Long) =
    Calibration(lagAMs + r.laterMs, r.plusMinusMs, CalSource.HANDSHAKE, utcMs)

/**
 * The earcup test: one mic hears the speaker and then the headphones, so its latency cancels, and the difference is how much
 * later the headphones are. Both legs must run at the same lag, or that lag must be added back by the caller. The speaker's
 * own value then gives the headphones': this inherits that value's error, which is why it's in the ±.
 */
fun lagFromEarcup(speaker: Calibration, viaSpeaker: Readings?, viaHeadphones: Readings?, utcMs: Long): Calibration? {
    if (!usable(viaSpeaker) || !usable(viaHeadphones)) return null
    val later = viaHeadphones!!.medianMs - viaSpeaker!!.medianMs
    return Calibration(speaker.lagMs + later, speaker.plusMinusMs + 1.0 + viaSpeaker.scatterMs + viaHeadphones.scatterMs, CalSource.EARCUP, utcMs)
}

/** The one number the second phone needs for the handshake: at 0.1 ms, as a short code. Null if it won't fit in 5 characters. */
fun handshakeCode(ms: Double): String? {
    val tenths = Math.round(ms * 10)
    return if (abs(tenths) > 9999) null else (if (tenths < 0) "-" else "") + abs(tenths).toString().padStart(4, '0')
}

fun parseHandshakeCode(code: String): Double? {
    val t = code.trim()
    if (!Regex("-?\\d{4}").matches(t)) return null
    return t.toInt() / 10.0
}

// ---- The earcup test's analysis ----

object Earcup {
    const val RATE = 48000
    const val CLICKS = 10
    /** Clicks before those, over the quiet warm-up sound, that don't count until the output's delay has settled ([settledFrom]; user, 26 Dec 2026). */
    const val PRACTICE = 6
    const val ALL = PRACTICE + CLICKS
    const val SPACING_S = 0.5
    const val PREROLL_S = 1.5       // Bluetooth headsets can miss the first moments of sound
    const val TAIL_S = 0.6
    /** Where a click can arrive after its output time stamp: mic latency, and whatever lag the stamp doesn't cover. */
    const val BEFORE_MS = 40.0
    const val AFTER_MS = 450.0
    const val QUIET = 0.01f         // the loudest sample in a leg, full scale being 1
    const val MIN_STRENGTH = 5.0    // the leg's peak against its typical level

    /** A 20 ms sweep from 1 to 4 kHz, the band that matters most for timing. Far easier to find exactly than a single pitch. */
    fun click(): FloatArray {
        val n = RATE / 50
        var phase = 0.0
        return FloatArray(n) { i ->
            val t = i.toDouble() / n
            phase += 2 * Math.PI * (1000.0 + 3000.0 * t) / RATE
            (Math.sin(phase) * Math.sin(Math.PI * t) * Math.sin(Math.PI * t)).toFloat()
        }
    }
}

/** One leg's clicks. Readings are ms from each click's output time stamp to when the mic heard it. */
class EarcupLeg(val readingsMs: DoubleArray, val peakMs: Double, val strength: Double, val level: Float, val profile: FloatArray, val practice: Int = 0, val firstMs: Double = Double.NaN)

/**
 * How many of the first [most] clicks came before the output settled, so don't count: all up to the last one that's off from where the delay ended up. At least one,
 * as the first is always the most doubtful. [ms]: every click's delay in order, NaN if it wasn't heard. Music plays on and on, so the settled delay is the one that matters.
 */
fun settledFrom(ms: DoubleArray, most: Int): Int {
    if (most <= 0) return 0
    val end = summarise(ms.takeLast(8).filter { !it.isNaN() }.toDoubleArray()) ?: return most
    val near = maxOf(1.0, 4 * end.scatterMs)
    return maxOf(1, (0 until minOf(most, ms.size)).lastOrNull { ms[it].isNaN() || abs(ms[it] - end.medianMs) > near }?.plus(1) ?: 1)
}

/** [expected] holds where each click would sit in [rec] if it took no time at all. Null if the leg has no audio to search. */
fun analyseLeg(rec: FloatArray, expected: LongArray, click: FloatArray = Earcup.click(), practice: Int = 0): EarcupLeg? {
    val perMs = Earcup.RATE / 1000.0
    val before = (Earcup.BEFORE_MS * perMs).toInt()
    val span = before + (Earcup.AFTER_MS * perMs).toInt()
    val energy = click.sumOf { (it * it).toDouble() }.toFloat()
    val total = FloatArray(span)
    val each = ArrayList<FloatArray>()
    var level = 0f
    for (e in expected) {
        val from = e.toInt() - before
        if (from < 0 || from + span + click.size > rec.size) continue
        val c = FloatArray(span) { k ->
            var sum = 0f
            for (j in click.indices) sum += click[j] * rec[from + k + j]
            kotlin.math.abs(sum) / energy
        }
        for (k in 0 until span + click.size) level = maxOf(level, kotlin.math.abs(rec[from + k]))
        each.add(c)
    }
    if (each.isEmpty()) return null
    fun readings(from: Int): List<Double> {
        val tops = each.drop(from).map { c -> c.indices.maxByOrNull { c[it] }!!.let { it to c[it] } }
        val usual = median(DoubleArray(tops.size) { tops[it].second.toDouble() })
        return tops.map { if (it.second >= 0.3 * usual) (it.first - before) / perMs else Double.NaN }
    }
    val every = readings(0)
    val skip = if (practice in 1 until each.size) settledFrom(every.toDoubleArray(), practice) else 0
    for (c in each.drop(skip)) for (k in 0 until span) total[k] += c[k]
    val peak = total.indices.maxByOrNull { total[it] }!!
    val typical = median(DoubleArray(span) { total[it].toDouble() })
    // Each click finds its own peak anywhere in the window, so clicks that disagree show up as scatter rather than being hidden.
    val counted = readings(skip).filter { !it.isNaN() }.toDoubleArray()
    val first = if (skip > 0 && counted.isNotEmpty()) every[0] - median(counted) else Double.NaN
    return EarcupLeg(counted, (peak - before) / perMs, if (typical > 0) total[peak] / typical else 0.0, level, total, skip, first)
}

enum class EarcupFault { TOO_QUIET, TOO_NOISY, DISAGREE }

sealed class EarcupOutcome {
    /** [runs]: each run's gap when several were averaged (hand-off 51); [scatterMs] is then half their spread. */
    class Pass(val laterMs: Double, val speaker: EarcupLeg, val headphones: EarcupLeg, val scatterMs: Double, val runs: List<Double> = emptyList()) : EarcupOutcome() {
        /** Max − min of the runs, or NaN for a single run. */
        val spreadMs get() = if (runs.size > 1) runs.max() - runs.min() else Double.NaN
    }
    class Fail(val fault: EarcupFault, val lowMs: Double = 0.0, val highMs: Double = 0.0) : EarcupOutcome()
    class Problem(val text: String) : EarcupOutcome()
}

/** Faults first in the order that decides the fix: no signal, then a signal lost in noise, then a signal that won't hold still. */
fun earcupVerdict(speaker: EarcupLeg?, headphones: EarcupLeg?): EarcupOutcome {
    if (speaker == null || headphones == null) return EarcupOutcome.Fail(EarcupFault.TOO_QUIET)
    for (leg in listOf(speaker, headphones)) if (leg.level < Earcup.QUIET) return EarcupOutcome.Fail(EarcupFault.TOO_QUIET)
    for (leg in listOf(speaker, headphones)) if (leg.strength < Earcup.MIN_STRENGTH) return EarcupOutcome.Fail(EarcupFault.TOO_NOISY)
    val a = summarise(speaker.readingsMs)
    val b = summarise(headphones.readingsMs)
    if (!usable(a) || !usable(b)) {
        val all = (if (usable(a)) headphones else speaker).readingsMs
        return EarcupOutcome.Fail(EarcupFault.DISAGREE, all.minOrNull() ?: 0.0, all.maxOrNull() ?: 0.0)
    }
    return EarcupOutcome.Pass(b!!.medianMs - a!!.medianMs, speaker, headphones, a.scatterMs + b.scatterMs)
}

enum class OutputKind(val label: String) { PHONE_SPEAKER("SPEAKER"), HEADPHONES("HEADPHONES"), PORTABLE_SPEAKER("PORTABLE SPEAKER"), CAR("CAR AUDIO") }

/** The seven output pictures from hand-off 34, with the word each puts on Now playing's output tile. */
enum class OutputIcon(val heading: String) {
    SPEAKER("SPEAKER"), WIRED("HEADPHONES"), USB("USB-C"), BT_HEADPHONES("BLUETOOTH"), BT_EARBUDS("BLUETOOTH"), BT_SPEAKER("BLUETOOTH"), OTHER("OUTPUT");

    val bluetooth get() = this == BT_HEADPHONES || this == BT_EARBUDS || this == BT_SPEAKER
}

/**
 * What a Bluetooth output is, from the class it declares (null: not known). Many cars say "hands-free device" (0x408), not "car audio" (0x420): one did
 * (26 Dec), and was taken for headphones. A headset on the ear declares 0x404.
 */
fun bluetoothKindOf(deviceClass: Int?): OutputKind = when (deviceClass) {
    0x0414, 0x041C, 0x0428 -> OutputKind.PORTABLE_SPEAKER   // loudspeaker, portable audio, hi-fi
    0x0408, 0x0420 -> OutputKind.CAR
    else -> OutputKind.HEADPHONES
}

/** What the thing being measured is called in the calibration test's words. */
val OutputKind.said get() = when (this) { OutputKind.CAR -> "car"; OutputKind.PORTABLE_SPEAKER -> "speaker"; else -> "headphones" }

/** Why a calibration test couldn't run, in the listener's words, and [log] for its file. */
enum class EarcupStop(val log: String) {
    NO_PARTS("no speaker or mic found"), NO_MIC("mic did not start"), PHONE_ROUTE("phone speaker not given the sound"), OUTPUT_ROUTE("output not given the sound"),
    PHONE_STAMP("no time stamp on the phone speaker"), OUTPUT_STAMP("no time stamp on the output"), WRITE("sound stopped being taken");

    fun words(output: String) = when (this) {
        NO_PARTS -> "This phone's speaker or mic couldn't be found."
        NO_MIC -> "The mic couldn't start. Close any app that is recording or in a call, then try again."
        PHONE_ROUTE -> "The first clicks come from this phone's own speaker, but Android kept the sound on $output. Close other apps that play sound, then try again."
        OUTPUT_ROUTE -> "The sound didn't reach $output. Play something through it for a moment, then try again."
        PHONE_STAMP, OUTPUT_STAMP -> "Android didn't say when the sound left the phone, so there was nothing to measure from. Try again."
        WRITE -> "Android stopped taking the sound part way. If $output has just connected, wait a moment, then try again."
    }
}
