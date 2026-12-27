package org.beachsync.proto

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The speaker test for 2 to 8 phones: the timetable, the sums and the messages. Plain Kotlin, tested in simtest/. It never runs while music plays.
 *
 * The phones click in turn, at four pitches, and every phone listens to all of them. Phone j's mic hears phone i at
 *     when i's click left (its Android output time stamp) + i's speaker delay + the distance + j's mic delay.
 * Taking off the time j heard its own click cancels j's mic delay; averaging what i and j each heard cancels the distance ([handshake]).
 * What's left is how much later i's speaker is than j's, plus any mistake in comparing the two phones' clocks, which no amount of clicking
 * can show. So the clocks are compared directly over the Wi-Fi all through the test ([ClockPair]), never through internet time.
 * It finds differences only: one phone, the anchor, has to be right already. The table's reference, the Pixel 10 Pro, is the best one.
 */
object Speakers {
    const val RATE = Earcup.RATE
    const val MAX_PHONES = 8
    /** Two runs, and a third only if they don't agree ([enough]). On the Moto and Pixel (26 Dec 2026) six runs in a row agreed within 0.6 ms with every click heard. */
    const val RUNS = 3
    const val AGREE_MS = 1.0
    /** A pitch further than this from the middle of the four was heard wrongly. Real speakers differ by under 1 ms between these pitches. */
    const val PITCH_APART_MS = 3.0
    /**
     * The sounds: four short sweeps, one after another from 1 to 4 kHz, the band that matters most for timing. Everyone plays all four in turn (user, 26 Dec 2026).
     * A speaker's delay changes with pitch, by up to 8 ms on the Galaxy (2 Nov 2026), so phones are only ever compared at the same pitch and the four averaged.
     * As neighbours in the timetable sound different, the clicks can follow each other closely, and an echo of one can't pass for the next.
     */
    const val PITCHES = 4
    const val LOW_HZ = 1000.0
    const val STEP_HZ = 750.0
    const val CLICK_MS = 40.0
    /** One of each pitch that doesn't count, over the quiet warm-up sound: a speaker, amplifier or mic can take a moment to settle (user, 26 Dec 2026). */
    const val PRACTICE = 4
    const val ROUNDS = PRACTICE + 12
    /** A click every 0.1 s, whoever's turn it is. The same pitch comes round no sooner than 0.4 s, longer than the search window. */
    const val SLOT_MS = 100.0
    const val BEFORE_MS = 80.0
    const val AFTER_MS = 220.0
    /** Within this of a click, another pitch this many times stronger means it's only that one showing through. */
    const val LEAK_MS = 45.0
    const val LEAK = 4f
    /** A click must stand this far above the usual level in its window. Noise alone reaches about 4. */
    const val MIN_STRENGTH = 6.0
    /** From "go" to the first click: time for each phone's mic and speaker to start and settle. */
    const val LEAD_MS = 3000.0
    /** Clocks compared worse than this can't give a useful answer. */
    const val MAX_CLOCK_MS = 6.0
    const val TAIL_MS = 400.0

    /** Turns in a round. An odd number (one is left empty if need be), so that each phone's pitch moves on by itself every time round. */
    fun cycle(phones: Int) = if (phones % 2 == 1) phones else phones + 1
    fun runMs(phones: Int) = LEAD_MS + cycle(phones) * ROUNDS * SLOT_MS + TAIL_MS
    /** When [slot]'s click in [round] is due, ms after the first click. */
    fun dueMs(slot: Int, round: Int, phones: Int) = (round * cycle(phones) + slot) * SLOT_MS
    fun pitch(slot: Int, round: Int, phones: Int) = (round * cycle(phones) + slot) % PITCHES
    /** The round in which [other] makes the sound that [slot] makes in [round]: one of the same four. */
    fun match(slot: Int, round: Int, other: Int, phones: Int): Int {
        val p = pitch(slot, round, phones); val from = round / PITCHES * PITCHES
        return (from until from + PITCHES).first { pitch(other, it, phones) == p }
    }

    /** One of the four sounds. [aside]: the same a quarter of a wave on, so that together they find its place whatever way round a speaker or mic is wired. */
    fun sound(pitch: Int, rate: Int = RATE, aside: Boolean = false): FloatArray {
        val s = CLICK_MS / 1000; val n = (s * rate).toInt(); val low = LOW_HZ + pitch * STEP_HZ
        return FloatArray(n) { i ->
            val t = i.toDouble() / rate; val a = 2 * PI * (low * t + STEP_HZ * t * t / (2 * s)); val e = sin(PI * t / s)
            ((if (aside) cos(a) else sin(a)) * e * e).toFloat()
        }
    }
}

/** The other phone's monotonic clock minus this one's, from requests answered over the Wi-Fi, NTP-style. */
class ClockPair {
    private class S(val at: Long, val off: Double, val rtt: Double)
    private val all = ArrayList<S>()
    val count get() = all.size

    /** [t1] sent and [t4] back on this phone; [t2] arrived and [t3] answered on the other. */
    fun add(t1: Long, t2: Long, t3: Long, t4: Long) {
        val rtt = (t4 - t1) - (t3 - t2)
        if (rtt < 0 || t3 < t2 || rtt > 200_000_000L) return
        if (all.size >= 4000) all.subList(0, 1000).clear()
        all.add(S(t1 + (t4 - t1) / 2, ((t2 - t1) + (t3 - t4)) / 2.0, rtt.toDouble()))
    }

    /** The same comparison from two clocks that each know the time to within [errNs] between them. */
    fun known(at: Long, off: Double, errNs: Double) {
        if (errNs > 0 && errNs < 1e8) { if (all.size >= 4000) all.subList(0, 1000).clear(); all.add(S(at, off, 2 * errNs)) }
    }

    /** [offset]: ns to add to this phone's time to get the other's. [plusMinusMs]: half the quickest round trips, the most a one-sided delay can hide. */
    class Fit(private val at: Long, private val off: Double, val slope: Double, val plusMinusMs: Double) {
        fun offset(t: Long) = off + slope * (t - at)
        fun seenAt(t: Long) = Compared(offset(t), plusMinusMs)
    }

    /**
     * Over [from] to [to] on this phone's clock. The quickest answers in each of several stretches give the drift. Then every answer sets hard limits, as no packet
     * arrives before it's sent: the truth is between the tightest from each side, which can come from different packets, so it's narrower than any one round trip.
     */
    fun fit(from: Long, to: Long): Fit? {
        val s = all.filter { it.at in from..to }
        if (s.size < 8 || to <= from) return null
        val best = s.groupBy { ((it.at - from) * STRETCHES / (to - from + 1)).toInt() }.values.map { g -> g.minByOrNull { it.rtt }!! }
        val bound = best.map { it.rtt }.sorted().let { it[it.size / 2] } / 2e6
        val mid = from + (to - from) / 2
        // Real clocks differ by up to about 0.1 ms a second. A steeper line is only noise, so it's held flat.
        val mx = best.map { (it.at - mid).toDouble() }.average()
        val my = best.map { it.off }.average()
        val sxx = best.sumOf { (it.at - mid - mx) * (it.at - mid - mx) }
        var k = if (best.size >= 4 && sxx > 0) best.sumOf { (it.at - mid - mx) * (it.off - my) } / sxx else 0.0
        if (abs(k) > 1e-4) k = 0.0
        val plain = Fit(mid, my - k * mx, k, bound)
        var lo = Double.NEGATIVE_INFINITY; var hi = Double.POSITIVE_INFINITY
        for (x in s) { val flat = x.off - k * (x.at - mid); lo = maxOf(lo, flat - x.rtt / 2); hi = minOf(hi, flat + x.rtt / 2) }
        // The drift isn't known exactly either: twice its likely mistake, over half the time.
        val off = best.map { it.off - (my + k * (it.at - mid - mx)) }
        val unsure = if (k != 0.0 && best.size > 2) 2 * kotlin.math.sqrt(off.sumOf { it * it } / (best.size - 2) / sxx) * (to - from) / 2 else 0.0
        val pm = (hi - lo) / 2e6 + unsure / 1e6
        return if (hi < lo || pm > bound) plain else Fit(mid, (lo + hi) / 2, k, pm)
    }

    private companion object { const val STRETCHES = 8 }
}

/** Another phone's clock minus this one's in the middle of a run, and its ±. */
class Compared(val offNs: Double, val plusMinusMs: Double)

/**
 * How the phones' timetables really lie to each other. [aheadMs] a, b: how much further on phone b's is than phone a's, true to within [pmMs] a, b;
 * NaN if nothing joins them. [satellites]: they helped.
 */
class GroupClocks(val aheadMs: Array<DoubleArray>, val pmMs: Array<DoubleArray>, val satellites: Boolean = false, private val most: Double = Speakers.MAX_CLOCK_MS) {
    fun usable(a: Int, b: Int) = pmMs[a][b] <= most
}

/**
 * Every phone's comparison with every other, put together (user, 26 Dec 2026). Each is a pair of hard limits, so going round by a third phone gives limits too, and the
 * narrowest count. The answer is the one that fits the middles of all of them best. [startNs]: each phone's timetable start, on its own clock. [wifi], [gps]: by phone,
 * then by the other phone. Satellites, which can be wrong and not know it, count only if all of them fit inside what the Wi-Fi allows.
 */
fun settleClocks(startNs: LongArray, wifi: List<List<Compared?>>, gps: List<List<Compared?>> = emptyList()): GroupClocks {
    val n = startNs.size; val none = Double.POSITIVE_INFINITY
    // most[a][b]: the furthest b can be ahead of a.
    fun tighten(from: Array<DoubleArray>?, seen: List<List<Compared?>>, phones: IntRange): Array<DoubleArray>? {
        val h = Array(n) { a -> DoubleArray(n) { b -> from?.get(a)?.get(b) ?: if (a == b) 0.0 else none } }
        for (a in phones) seen.getOrNull(a)?.forEachIndexed { b, c ->
            if (c != null && b != a && b < n) {
                val e = (c.offNs + (startNs[a] - startNs[b]).toDouble()) / 1e6
                h[a][b] = minOf(h[a][b], e + c.plusMinusMs); h[b][a] = minOf(h[b][a], c.plusMinusMs - e)
            }
        }
        for (k in 0 until n) for (a in 0 until n) for (b in 0 until n) h[a][b] = minOf(h[a][b], h[a][k] + h[k][b])
        return h.takeIf { (0 until n).all { i -> h[i][i] >= -1e-6 } }   // less than nothing: they contradict each other
    }
    val air = tighten(null, wifi, 0 until n) ?: tighten(null, wifi, 0..0) ?: Array(n) { DoubleArray(n) { none } }
    val sky = if (gps.any { row -> row.any { it != null } }) tighten(air, gps, 0 until n) else null
    val h = sky ?: air
    fun middle(a: Int, b: Int) = if (a == b) 0.0 else (h[a][b] - h[b][a]) / 2
    val x = DoubleArray(n) { b -> if (h[0][b] == none || h[b][0] == none) Double.NaN else (0 until n).filter { h[it][b] < none && h[b][it] < none }.map { middle(it, b) }.average() }
    val ahead = Array(n) { a -> DoubleArray(n) { b -> x[b] - x[a] } }
    return GroupClocks(ahead, Array(n) { a -> DoubleArray(n) { b -> if (a == b) 0.0 else maxOf(h[a][b] - ahead[a][b], h[b][a] + ahead[a][b]) } }, sky != null)
}

/** What one phone did and heard in a run, all in ms against the timetable on its own clock. NaN: not heard. [heardMs]: by slot, then round. [wifi], [gps]: every other phone's clock against its own, by slot.
 * [pathMs]: how far ahead of its output time stamps the phone was writing, the same figure as playback's `ahead_ms`. On 26 Dec 2026 the Pixel's got 20 ms shorter after a sleep, and its sound 20 ms later. */
class ClickReport(val emitMs: DoubleArray, val heardMs: Array<DoubleArray>, val level: Float, val wifi: List<Compared?> = emptyList(), val gps: List<Compared?> = emptyList(), val pathMs: Double = Double.NaN)

/**
 * A quiet rustle to play under a test, a second long and without a seam: some speakers, amplifiers and headphones doze off in silence, and then clip the
 * next sound or take longer over it. Below 700 Hz, so the search never hears it.
 */
fun warmUp(rate: Int = Speakers.RATE): FloatArray {
    val rnd = kotlin.random.Random(7); val out = FloatArray(rate)
    for (hz in 250..650 step 10) { val at = rnd.nextDouble(2 * PI); for (i in out.indices) out[i] += (0.0009 * sin(2 * PI * hz * i / rate + at)).toFloat() }
    return out
}

/** The warm-up fades in over half a second. */
fun warmGain(frame: Long) = if (frame >= Speakers.RATE / 2) 1f else frame.toFloat() / (Speakers.RATE / 2)

/**
 * A recording, searched for the four sounds. At a quarter of the rate, which holds all of them and is 16 times less work. [strength]: how strongly each pitch
 * starts at each moment, from both halves of the wave, so it has one smooth top.
 */
class Hearing(rec: FloatArray, filled: Int) {
    private val low: FloatArray
    private val strength: Array<FloatArray>
    init {
        val n = (filled - TAPS) / 4
        val h = FloatArray(TAPS) { val x = it - TAPS / 2; val w = 0.54 + 0.46 * cos(2 * PI * x / (TAPS - 1)); ((if (x == 0) 0.25 else sin(PI * x / 4) / (PI * x)) * w).toFloat() }
        low = FloatArray(maxOf(0, n)) { k -> val at = 4 * k - TAPS / 2; var sum = 0f; if (at >= 0) for (j in h.indices) sum += h[j] * rec[at + j]; sum }
        strength = Array(Speakers.PITCHES) { p ->
            val a = Speakers.sound(p, RATE); val b = Speakers.sound(p, RATE, aside = true); val e = a.sumOf { (it * it).toDouble() }.toFloat()
            FloatArray(maxOf(0, low.size - a.size)) { k ->
                var x = 0f; var y = 0f
                for (j in a.indices) { val v = low[k + j]; x += a[j] * v; y += b[j] * v }
                sqrt(x * x + y * y) / e
            }
        }
    }

    /** When the sound of this [pitch] due at sample [expected] was heard, in ms after that, or NaN if nothing stands out. */
    fun at(expected: Long, pitch: Int): Double {
        val s = strength[pitch]; val due = expected / 4.0; val from = (due - Speakers.BEFORE_MS * PER_MS).toInt(); val to = (due + Speakers.AFTER_MS * PER_MS).toInt()
        if (from < 1 || to + 1 >= s.size) return Double.NaN
        var top = from
        for (k in from..to) if (s[k] > s[top]) top = k
        val w = s.copyOfRange(from, to + 1); w.sort()
        if (s[top] <= 0f || s[top] < Speakers.MIN_STRENGTH * w[w.size / 2]) return Double.NaN
        val near = (Speakers.LEAK_MS * PER_MS).toInt()
        for (q in strength.indices) if (q != pitch) for (k in maxOf(0, top - near)..minOf(s.size - 1, top + near)) if (strength[q][k] > Speakers.LEAK * s[top]) return Double.NaN
        val a = s[top - 1]; val b = s[top + 1]; val bend = a - 2 * s[top] + b
        return (top + (if (bend < 0f) 0.5 * (a - b) / bend else 0.0) - due) / PER_MS
    }

    private companion object { const val TAPS = 49; const val RATE = Speakers.RATE / 4; const val PER_MS = RATE / 1000.0 }
}

/**
 * One run's answer: each phone's speaker delay against phone 0's, ms later, and its ±. NaN for a phone that couldn't be placed. [pitchMs]: the same at each pitch.
 * [settleMs]: how far each phone's own sound moved from the first counted clicks to the last; one still settling is less sure.
 * [noiseMs]: the ± without the clocks; [clockMs]: the clocks' part, between any two phones.
 */
class GroupRun(val laterMs: DoubleArray, val plusMinusMs: DoubleArray, val pitchMs: List<DoubleArray> = emptyList(), val settleMs: DoubleArray = DoubleArray(0),
    val noiseMs: DoubleArray = plusMinusMs, val clockMs: Array<DoubleArray> = Array(laterMs.size) { DoubleArray(laterMs.size) })

/** [clockMs]: each phone's clock ±, 0 for phone 0, all compared with phone 0 only; [shiftMs] then holds the whole comparison. */
fun solveGroup(reports: List<ClickReport?>, shiftMs: List<DoubleArray>, clockMs: DoubleArray) = clockMs.size.let { n ->
    solveGroup(reports, shiftMs, GroupClocks(Array(n) { DoubleArray(n) }, Array(n) { a -> DoubleArray(n) { b -> if (a == b) 0.0 else clockMs[a] + clockMs[b] } }, most = Double.MAX_VALUE))
}

/**
 * [shiftMs]: by phone and round, what turns that phone's timetable into phone 0's, beyond what [clocks] says for the middle of the run: its drift.
 * Every pair that heard each other counts equally. With three or more phones the pairs overlap, and how far they disagree goes into the ±.
 */
fun solveGroup(reports: List<ClickReport?>, shiftMs: List<DoubleArray>, clocks: GroupClocks): GroupRun {
    val n = reports.size
    val pair = Array(n) { arrayOfNulls<HandshakeResult>(n) }
    val pitch = List(n) { DoubleArray(Speakers.PITCHES) { Double.NaN } }
    for (a in 0 until n) for (b in a + 1 until n) {
        val ra = reports[a] ?: continue
        val rb = reports[b] ?: continue
        if (!clocks.usable(a, b)) continue
        // Phone a's click minus phone b's, as each mic heard them, less the time between them leaving the two phones: always at the same pitch.
        fun at(r: ClickReport) = List(Speakers.PITCHES) { p ->
            (Speakers.PRACTICE until Speakers.ROUNDS).filter { Speakers.pitch(a, it, n) == p }.map { k ->
                val m = Speakers.match(a, k, b, n)
                (r.heardMs[a][k] - r.heardMs[b][m]) - ((ra.emitMs[k] + shiftMs[a][k]) - (rb.emitMs[m] + shiftMs[b][m]) + clocks.aheadMs[a][b])
            }.filter { !it.isNaN() }.toDoubleArray()
        }
        val xa = at(ra); val xb = at(rb)
        val all = (0 until Speakers.PITCHES).filter { xa[it].size >= 2 && xb[it].size >= 2 }
        if (a == 0) for (p in all) pitch[b][p] = -(summarise(xa[p])!!.medianMs + summarise(xb[p])!!.medianMs) / 2
        // One pitch far from the rest, by either mic, was heard wrongly (26 Dec 2026: 14 ms, five rounds of eight). It's left out, and shows in the log.
        fun fits(x: List<DoubleArray>): (Int) -> Boolean { val m = all.associateWith { summarise(x[it])!!.medianMs }; val mid = summarise(m.values.toDoubleArray())?.medianMs ?: 0.0; return { abs(m[it]!! - mid) <= Speakers.PITCH_APART_MS } }
        val fa = fits(xa); val fb = fits(xb)
        val both = all.filter { fa(it) && fb(it) }
        if (both.size < Speakers.PITCHES - 1) continue
        fun together(x: List<DoubleArray>) = both.map { summarise(x[it])!! }.let { m -> Readings(m.map { it.medianMs }.average(), m.map { it.scatterMs }.average(), both.sumOf { x[it].size }) }
        pair[a][b] = handshake(together(xa), together(xb), 0.0)
    }
    // Each four in a row holds every pitch once, so their middles compare like with like.
    val settle = DoubleArray(n) { i -> reports[i]?.let { r ->
        fun mid(k: IntRange) = summarise(k.map { r.heardMs[i][it] - r.emitMs[it] }.filter { !it.isNaN() }.toDoubleArray())?.takeIf { it.count >= 3 }?.medianMs ?: Double.NaN
        mid(Speakers.ROUNDS - 4 until Speakers.ROUNDS) - mid(Speakers.PRACTICE until Speakers.PRACTICE + 4)
    } ?: Double.NaN }
    fun gap(i: Int, j: Int): Double? = if (i < j) pair[i][j]?.laterMs else pair[j][i]?.let { -it.laterMs }
    val later = DoubleArray(n) { Double.NaN }
    later[0] = 0.0
    // Reach every phone through any pair first, then settle them all to the least-squares answer.
    repeat(n) { for (i in 0 until n) if (later[i].isNaN()) (0 until n).firstOrNull { it != i && !later[it].isNaN() && gap(i, it) != null }?.let { later[i] = later[it] + gap(i, it)!! } }
    repeat(200) {
        for (i in 1 until n) if (!later[i].isNaN()) {
            val v = (0 until n).filter { it != i && !later[it].isNaN() }.mapNotNull { j -> gap(i, j)?.let { later[j] + it } }
            if (v.isNotEmpty()) later[i] = v.average()
        }
    }
    val noise = DoubleArray(n) { i ->
        if (later[i].isNaN()) return@DoubleArray Double.NaN
        val mine = (0 until n).filter { it != i && !later[it].isNaN() && gap(i, it) != null }
        if (mine.isEmpty()) return@DoubleArray Double.NaN
        val own = mine.minOf { j -> (if (i < j) pair[i][j] else pair[j][i])!!.plusMinusMs }
        own + mine.maxOf { j -> abs(gap(i, j)!! - (later[i] - later[j])) } + (if (settle[i].isNaN()) 0.0 else abs(settle[i]))
    }
    if (noise[0].isNaN()) later[0] = Double.NaN
    return GroupRun(later, DoubleArray(n) { noise[it] + clocks.pmMs[0][it] }, pitch, settle, noise, clocks.pmMs)
}

/** A phone in the test: its model, and the delay its speaker uses now. */
class GroupPhone(val name: String, val now: Calibration)

/** [lagMs] and [plusMinusMs]: what to save. [laterMs]: against the anchor; [measuredMs]: the ± of that alone. NaN: this phone couldn't be measured. */
class GroupRow(val name: String, val laterMs: Double, val measuredMs: Double, val lagMs: Double, val plusMinusMs: Double) {
    val ok get() = !laterMs.isNaN()
}

/** [anchor]: the row everyone is measured against. [anchorKnown]: its own delay is known, so the values hold against every listener, not just these phones. */
class GroupResult(val rows: List<GroupRow>, val anchor: Int, val anchorKnown: Boolean)

/** The runs put together, or null if fewer than two gave phones to compare. The spread between runs is where the mistakes show, so half of it goes into the ±. */
fun groupResult(phones: List<GroupPhone>, runs: List<GroupRun>): GroupResult? {
    val n = phones.size
    val good = (0 until n).map { i -> runs.filter { !it.laterMs[i].isNaN() } }
    fun ok(i: Int) = good[i].size >= 2
    val known = (0 until n).filter { ok(it) && phones[it].now.source != CalSource.NONE }
    val anchor = known.minByOrNull { phones[it].now.plusMinusMs } ?: (0 until n).firstOrNull { ok(it) } ?: return null
    val base = phones[anchor].now
    val rows = phones.mapIndexed { i, p ->
        val both = good[i].filter { !it.laterMs[anchor].isNaN() }
        if (i == anchor) GroupRow(p.name, 0.0, 0.0, base.lagMs, base.plusMinusMs)
        else if (both.size < 2) GroupRow(p.name, Double.NaN, Double.NaN, Double.NaN, Double.NaN)
        else {
            val g = both.map { it.laterMs[i] - it.laterMs[anchor] }
            val each = both.map { maxOf(it.noiseMs[i], it.noiseMs[anchor]) + it.clockMs[i][anchor] }
            val pm = each.average() + (g.max() - g.min()) / 2
            GroupRow(p.name, g.average(), pm, base.lagMs + g.average(), hypot(base.plusMinusMs, pm))
        }
    }
    if (rows.count { it.ok } < 2) return null
    return GroupResult(rows, anchor, base.source != CalSource.NONE)
}

/** How far phone [i]'s very first sound was from its settled ones at the same pitch, by its own mic: what the practice clicks are for. */
fun firstMs(r: ClickReport, i: Int, phones: Int): Double {
    fun own(k: Int) = r.heardMs[i][k] - r.emitMs[k]
    val rest = (Speakers.PRACTICE until Speakers.ROUNDS).filter { Speakers.pitch(i, it, phones) == Speakers.pitch(i, 0, phones) }.map { own(it) }.filter { !it.isNaN() }
    return own(0) - (summarise(rest.toDoubleArray())?.medianMs ?: Double.NaN)
}

/** From phone [i]'s sound leaving, by its time stamps, to its own mic hearing it, by the mic's: only useful against the same phone's other figures. */
fun ownMs(r: ClickReport, i: Int): Double = summarise((Speakers.PRACTICE until Speakers.ROUNDS).map { r.heardMs[i][it] - r.emitMs[it] }.filter { !it.isNaN() }.toDoubleArray())?.medianMs ?: Double.NaN

/** Two runs or more that place every phone alike: another would add nothing. */
fun enough(runs: List<GroupRun>) = runs.size >= 2 && runs[0].laterMs.indices.all { i -> runs.none { it.laterMs[i].isNaN() } && runs.maxOf { it.laterMs[i] } - runs.minOf { it.laterMs[i] } <= Speakers.AGREE_MS }

/** What to do about a phone that couldn't be measured. [level]: the loudest its own mic heard. */
fun groupAdvice(level: Float) = if (level < Earcup.QUIET) "It's too quiet: turn its volume up." else "Move it closer to the others, somewhere quieter."

/**
 * The messages between the phones: small UDP packets on the same Wi-Fi, all asked for by the phone that started the test. They carry timings,
 * phone models and saved delays; never sound, names or keys. Anything that doesn't parse is dropped.
 */
object SpeakerWire {
    const val PORT = 47813
    const val MAX_LEN = 1200
    private const val MAGIC = 0x4253504B   // "BSPK"
    private const val VERSION: Byte = 5   // 3: four pitches in turn. 4: every phone compares clocks with every other. 5: how long each phone's path to its speaker is. Phones on another version don't see each other here.
    private const val NAME = 40

    const val LOOK = 1; const val HERE = 2; const val PING = 3; const val PONG = 4; const val GO = 5; const val GO_OK = 6
    const val GET = 7; const val REPORT = 8; const val RESULT = 9; const val RESULT_OK = 10; const val STOP = 11

    /** [body] is what follows the header. */
    class Msg(val type: Int, val session: Int, val seq: Int, val body: ByteBuffer)

    /** Why a phone can't take part yet, as it tells the one that started. */
    enum class Ready { YES, PLAYING, HEADPHONES, SILENT, BUSY }

    class Here(val name: String, val ready: Ready, val volume: Int, val now: Calibration)
    class Pong(val t2: Long, val t3: Long, val utc: Long, val errNs: Double)
    /** [mates]: every phone's address on this Wi-Fi, in order, so that they can compare clocks with each other. */
    class Go(val run: Int, val slot: Int, val phones: Int, val startNs: Long, val names: List<String>, val mates: List<ByteArray>)

    private fun start(type: Int, session: Int, seq: Int) = ByteBuffer.allocate(MAX_LEN).putInt(MAGIC).put(VERSION).put(type.toByte()).putInt(session).putInt(seq)
    private fun ByteBuffer.done(): ByteArray = array().copyOf(position())
    private fun ByteBuffer.putName(s: String): ByteBuffer { val b = clean(s).toByteArray().let { if (it.size > NAME) it.copyOf(NAME) else it }; return put(b.size.toByte()).put(b) }
    private fun ByteBuffer.name(): String { val n = get().toInt(); require(n in 0..NAME); val b = ByteArray(n); get(b); return clean(String(b)) }
    /** A model name comes from another phone and goes on the screen: plain letters only. */
    private fun clean(s: String) = s.filter { it in ' '..'~' }.take(NAME).trim().ifEmpty { "A phone" }

    fun plain(type: Int, session: Int, seq: Int = 0) = start(type, session, seq).done()
    /** Who's here so far, in order, the one that leads first; [want]: how many there are to be; [you]: the place of the phone it's sent to, or -1 for everyone. */
    class Look(val want: Int, val you: Int, val names: List<String>)

    fun look(session: Int, l: Look) = start(LOOK, session, 0).put(l.want.toByte()).put(l.you.toByte()).put(l.names.size.toByte()).also { b -> l.names.forEach { b.putName(it) } }.done()
    fun typeOf(p: ByteArray) = p[5].toInt()
    fun here(session: Int, h: Here) = start(HERE, session, 0).putName(h.name).put(h.ready.ordinal.toByte()).put(h.volume.toByte())
        .put(h.now.source.ordinal.toByte()).putFloat(h.now.lagMs.toFloat()).putFloat(h.now.plusMinusMs.toFloat()).done()
    fun pong(session: Int, seq: Int, t2: Long, t3: Long, utc: Long, errNs: Double) = start(PONG, session, seq).putLong(t2).putLong(t3).putLong(utc).putDouble(errNs).done()
    fun go(session: Int, g: Go) = start(GO, session, g.run).put(g.slot.toByte()).put(g.phones.toByte()).putLong(g.startNs).also { b -> g.names.forEach { b.putName(it) }; g.mates.forEach { b.put(it, 0, 4) } }.done()

    /** [r] null: not ready yet. */
    fun report(session: Int, run: Int, r: ClickReport?): ByteArray {
        val b = start(REPORT, session, run)
        if (r == null) return b.put(0).done()
        b.put(1).put(r.heardMs.size.toByte()).putFloat(r.level).putFloat(r.pathMs.toFloat())
        r.emitMs.forEach { b.putFloat(it.toFloat()) }
        r.heardMs.forEach { row -> row.forEach { b.putFloat(it.toFloat()) } }
        for (seen in listOf(r.wifi, r.gps)) for (i in r.heardMs.indices) { val c = seen.getOrNull(i); b.putDouble(c?.offNs ?: 0.0).putFloat(c?.plusMinusMs?.toFloat() ?: Float.NaN) }
        return b.done()
    }

    /** [you]: the row of the phone it's sent to. */
    fun result(session: Int, you: Int, r: GroupResult): ByteArray {
        val b = start(RESULT, session, 0).put(you.toByte()).put(r.rows.size.toByte()).put(r.anchor.toByte()).put(if (r.anchorKnown) 1 else 0)
        for (x in r.rows) b.putName(x.name).putFloat(x.laterMs.toFloat()).putFloat(x.measuredMs.toFloat()).putFloat(x.lagMs.toFloat()).putFloat(x.plusMinusMs.toFloat())
        return b.done()
    }

    fun read(p: ByteArray, len: Int): Msg? {
        if (len < 14 || len > MAX_LEN) return null
        val b = ByteBuffer.wrap(p.copyOf(len))
        if (b.getInt() != MAGIC || b.get() != VERSION) return null
        val type = b.get().toInt()
        return if (type in LOOK..STOP) Msg(type, b.getInt(), b.getInt(), b) else null
    }

    private inline fun <T> safely(f: () -> T): T? = try { f() } catch (_: RuntimeException) { null }

    fun asLook(m: Msg): Look? = safely {
        val want = m.body.get().toInt(); val you = m.body.get().toInt(); val n = m.body.get().toInt()
        require(want in 2..Speakers.MAX_PHONES && n in 1..Speakers.MAX_PHONES && you in -1 until n)
        Look(want, you, List(n) { m.body.name() })
    }

    // Over Pears (engine/room.js) the same packets go to every phone at once, so each says who it's for and where an answer goes. Not PING and PONG: they time.
    fun wrap(to: ByteArray?, from: ByteArray, port: Int, p: ByteArray): ByteArray = ByteBuffer.allocate(10 + p.size).put(to ?: ByteArray(4)).put(from).putShort(port.toShort()).put(p).array()
    class Wrapped(val forAll: Boolean, val to: ByteArray, val from: ByteArray, val port: Int, val packet: ByteArray)
    fun unwrap(b: ByteArray): Wrapped? {
        if (b.size !in 24..MAX_LEN + 10) return null
        val to = b.copyOf(4); val port = (b[8].toInt() and 255 shl 8) or (b[9].toInt() and 255); val p = b.copyOfRange(10, b.size)
        if (port < 1024 || typeOf(p) == PING || typeOf(p) == PONG) return null
        return Wrapped(to.all { it.toInt() == 0 }, to, b.copyOfRange(4, 8), port, p)
    }
    fun asHere(m: Msg): Here? = safely {
        val name = m.body.name(); val ready = Ready.entries[m.body.get().toInt()]; val vol = m.body.get().toInt().coerceIn(0, 100)
        val src = CalSource.entries[m.body.get().toInt()]; val lag = m.body.getFloat().toDouble(); val pm = m.body.getFloat().toDouble()
        require(lag.isFinite() && abs(lag) < 2000 && pm.isFinite() && pm in 0.0..1000.0)
        Here(name, ready, vol, Calibration(lag, pm, src))
    }
    fun asPong(m: Msg): Pong? = safely { Pong(m.body.getLong(), m.body.getLong(), m.body.getLong(), m.body.getDouble()) }
    fun asGo(m: Msg): Go? = safely {
        val slot = m.body.get().toInt(); val n = m.body.get().toInt(); val at = m.body.getLong()
        require(n in 2..Speakers.MAX_PHONES && slot in 0 until n && m.seq in 0 until Speakers.RUNS)
        Go(m.seq, slot, n, at, List(n) { m.body.name() }, List(n) { ByteArray(4).also { m.body.get(it) } })
    }
    /** Null if it doesn't parse or isn't ready. [phones]: how many the report has to cover. */
    fun asReport(m: Msg, phones: Int): ClickReport? = safely {
        if (m.body.get().toInt() != 1) return null
        require(m.body.get().toInt() == phones)
        val level = m.body.getFloat(); val path = m.body.getFloat().toDouble().let { if (it in 0.0..5000.0) it else Double.NaN }
        fun ms() = m.body.getFloat().toDouble().also { require(it.isNaN() || abs(it) < 1000) }
        fun seen() = List(phones) { val off = m.body.getDouble(); val pm = m.body.getFloat().toDouble(); if (off.isFinite() && pm > 0 && pm < 1000) Compared(off, pm) else null }
        ClickReport(DoubleArray(Speakers.ROUNDS) { ms() }, Array(phones) { DoubleArray(Speakers.ROUNDS) { ms() } }, level, seen(), seen(), path)
    }
    fun asResult(m: Msg): Pair<Int, GroupResult>? = safely {
        val you = m.body.get().toInt(); val n = m.body.get().toInt(); val anchor = m.body.get().toInt(); val known = m.body.get().toInt() == 1
        require(n in 2..Speakers.MAX_PHONES && you in 0 until n && anchor in 0 until n)
        fun ms() = m.body.getFloat().toDouble().also { require(it.isNaN() || abs(it) < 2000) }
        you to GroupResult(List(n) { GroupRow(m.body.name(), ms(), ms(), ms(), ms()) }, anchor, known)
    }
}
