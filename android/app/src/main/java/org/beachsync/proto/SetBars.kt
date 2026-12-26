package org.beachsync.proto

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Where a set's bars aren't 4 beats long (hand-off 73 §1, BL-018): stretches in 3, 5, 6 or 7, and single odd bars. [SetBeats] stays as it is, a grid that
 * counts in 4 all the way through, and this lies over it: a screen counts by it only while [SetBeats.countBars] is on. Kept beside the set as `<id>.bars`.
 *
 * [find] is careful, because most sets are in 4 throughout and a wrong bar 1 is worse than a missed waltz. A stretch is counted in another length only if
 * two separate things say so for at least [MIN_RUN] windows (48 s): the sound repeats every n beats more than every 4 (whatever beat the bars start on),
 * and the changes in the sound fall on one beat of those n. Where only the first says so it is [unsure], and still counted in 4.
 * Its thresholds haven't been tried on real music yet (26 Dec 2026). Plain Kotlin, tested in simtest.
 */
class SetBars(val spans: List<Span>, val unsure: List<IntRange>) {
    /**
     * Bars counted on their own, from starts[0] until [to] (file samples, both on a bar line): bar j starts at starts[j] and has beats[j] beats. [odd] is
     * which of them is an odd bar, or -1 in a stretch with all its bars alike. The first is number [bar0]; [added] goes on to the grid's bar numbers from
     * [to] until [until], where the next track's begin.
     */
    class Span(val starts: LongArray, val beats: IntArray, val to: Long, val bar0: Long, val added: Long, val until: Long, val confidence: Float, val odd: Int = -1) {
        val from get() = starts[0]
        /** Beats in each bar of a stretch, or 0 round an odd bar. */
        val metre get() = if (odd < 0) beats[0] else 0

        fun barAt(sample: Double): Int {
            var lo = 0; var hi = starts.size - 1
            while (lo < hi) { val m = (lo + hi + 1) ushr 1; if (starts[m] <= sample) lo = m else hi = m - 1 }
            return lo
        }
    }

    fun spanAt(sample: Double): Span? = spans.firstOrNull { sample >= it.from && sample < it.to }
    fun addedAt(sample: Double): Long = spans.lastOrNull { it.to <= sample && sample < it.until }?.added ?: 0L

    fun encode(grid: SetBeats): String = buildString {
        append(headerOf(grid)).append('\n')
        for (u in unsure) append("unsure ${u.first} ${u.last}\n")
        for (s in spans) {
            append("span ${s.confidence} ${s.odd} ${s.bar0} ${s.added} ${s.until} ${s.to}")
            for (j in s.starts.indices) append(" ${s.starts[j]} ${s.beats[j]}")
            append('\n')
        }
    }

    companion object {
        /** The beat grid these bars were found on is part of the file's first line: a corrected grid makes them out of date. */
        private fun headerOf(grid: SetBeats) = "bars 1 " + java.lang.Long.toHexString(grid.windows.fold(17L) { h, w ->
            31 * h + if (w == null) 1 else w.period.toBits() xor (w.downbeat.toBits() * 7) xor (w.bar0 * 1000003)
        })

        /** Null if it's for another grid, or damaged. */
        fun decode(text: String, grid: SetBeats): SetBars? {
            val lines = text.lines().filter { it.isNotBlank() }
            if (lines.firstOrNull() != headerOf(grid)) return null
            return try {
                val spans = ArrayList<Span>(); val unsure = ArrayList<IntRange>()
                for (l in lines.drop(1)) {
                    val f = l.split(' ')
                    if (f[0] == "unsure") { unsure.add(f[1].toInt()..f[2].toInt()); continue }
                    val n = (f.size - 7) / 2
                    val s = Span(LongArray(n) { f[7 + 2 * it].toLong() }, IntArray(n) { f[8 + 2 * it].toInt() }, f[6].toLong(), f[3].toLong(), f[4].toLong(), f[5].toLong(), f[1].toFloat(), f[2].toInt())
                    if (f[0] != "span" || n < 1 || s.odd >= n || s.beats.any { it !in 3..7 } || (1 until n).any { s.starts[it] <= s.starts[it - 1] } || s.to <= s.starts[n - 1]) return null
                    spans.add(s)
                }
                SetBars(spans, unsure)
            } catch (_: RuntimeException) { null }
        }

        private const val SAME_TEMPO = 0.02
        private const val LAGS = 14          // beats apart that are compared: two bars of 7
        private const val AROUND = 3         // windows either side that count towards a window's choice
        const val MIN_RUN = 6                // windows a stretch must last
        @JvmField var MIN_LEAD = 0.05        // how much more the sound must repeat every n beats than every 4, as a part of its usual difference
        @JvmField var SURE = 4.0             // that lead in standard errors, to count in n
        @JvmField var MAYBE = 2.0            // the same, to say that it's unsure
        @JvmField var PHASE = 2.0            // how clearly one beat of the n must start the bars, in standard errors

        /** The bars of [grid] that aren't 4 long. [feat] and [bass]: the set's sound, as [SetBeats.resolve] takes it. */
        fun find(grid: SetBeats, feat: FloatArray, bass: FloatArray): SetBars {
            val spans = ArrayList<Span>(); val unsure = ArrayList<IntRange>()
            val wins = grid.windows
            if (feat.isEmpty()) return SetBars(spans, unsure)
            // Where the low end leaves or comes back: it does so on bar 1 (SetBeats.resolve). A real break or drop first, then short ones, which a loud
            // beat 1 can look like.
            val changes = listOf(SetBeats.lowEndChanges(feat), SetBeats.lowEndChanges(feat, 1, SetBeats.SHORT_THRESH).filter { it.second })
                .map { l -> l.map { it.first * SetBeats.RATE / BeatFeatures.PER_S + 1024 } }
            var w = 0
            while (w < wins.size) {
                if (wins[w] == null) { w++; continue }
                var e = w + 1
                while (e < wins.size && wins[e] != null && abs(wins[e]!!.period / wins[e - 1]!!.period - 1) <= SAME_TEMPO) e++
                Track(grid, w, e - w, feat, bass).find(changes, spans, unsure)
                w = e
            }
            return SetBars(spans, unsure)
        }
    }

    /** Bars found in a track, by beat number, before they're put in order: [beats] from beat [from]. */
    private class Found(val from: Int, val beats: IntArray, val confidence: Float, val odd: Int) { val to = from + beats.sum() }

    /** A stretch of steady tempo: [count] windows from window [w0], with its beats numbered from 0. */
    private class Track(val grid: SetBeats, val w0: Int, val count: Int, feat: FloatArray, bass: FloatArray) {
        fun win(c: Int) = grid.windows[w0 + c]!!
        fun startOf(c: Int) = (SetBeats.WINDOW_S * (w0 + c) + 4) * SetBeats.RATE
        val at = DoubleArray(count)      // the first beat in each window, as a file sample
        val first = IntArray(count + 1)  // and its number; the last entry is how many beats there are
        val four = IntArray(count)       // beat numbers that leave this over 4 start the grid's bars

        init {
            for (c in 0 until count) {
                val p = win(c).period
                val j = ceil((startOf(c) - win(c).downbeat) / p - 1e-3).toLong()
                at[c] = win(c).downbeat + j * p
                if (c > 0) first[c] = first[c - 1] + ((at[c] - at[c - 1]) / ((p + win(c - 1).period) / 2)).roundToInt()
                four[c] = Math.floorMod(first[c] - j, 4L).toInt()
            }
            first[count] = first[count - 1] + ceil((startOf(count) - at[count - 1]) / win(count - 1).period - 1e-3).toInt()
        }
        val beats = first[count]

        /** The window a beat is in; the first and last windows carry on past the track's ends. */
        fun windowOf(i: Int): Int { var c = count - 1; while (c > 0 && first[c] > i) c--; return c }
        fun sample(i: Int): Double { val c = windowOf(i); return at[c] + (i - first[c]) * win(c).period }
        fun startsBar4(i: Int) = Math.floorMod(i - four[windowOf(i)], 4) == 0

        // Each beat's sound: its mean band energies, and its bass note.
        private val sound = Array(beats) { i -> mean(feat, BeatFeatures.BANDS, (sample(i) * BeatFeatures.PER_S / SetBeats.RATE).toInt(), (sample(i + 1) * BeatFeatures.PER_S / SetBeats.RATE).toInt()) }
        private val note = Array(beats) { i -> mean(bass, BassChroma.PCS, BassChroma.frameAt(sample(i)), BassChroma.frameAt(sample(i + 1))) }

        private fun mean(all: FloatArray, size: Int, a: Int, b: Int): FloatArray? {
            if (a < 0 || b <= a || b * size > all.size) return null
            val m = FloatArray(size)
            for (f in a until b) for (k in 0 until size) m[k] += all[f * size + k]
            for (k in 0 until size) m[k] /= (b - a)
            return m
        }

        private fun bandDiff(a: FloatArray, b: FloatArray): Double { var d = 0.0; for (k in a.indices) d += abs(a[k] - b[k]); return d / a.size }
        private fun noteDiff(a: FloatArray, b: FloatArray): Double? {
            var ab = 0.0; var aa = 0.0; var bb = 0.0
            for (k in a.indices) { ab += a[k] * b[k]; aa += a[k] * a[k]; bb += b[k] * b[k] }
            return if (aa < 1e-12 || bb < 1e-12) null else 1 - ab / sqrt(aa * bb)
        }

        /**
         * How much more alike window [c]'s beats are to those n, 2n … beats later than to the ones either side of those, for n = 3 to 7 (index n), as a
         * part of the usual difference between beats. A bar's pattern repeats, so this is highest at the bar's own length. Null without enough sound.
         */
        fun repeats(c: Int): DoubleArray? {
            val r = DoubleArray(LAGS + 2); var kinds = 0
            for (kind in 0..1) {
                val d = DoubleArray(LAGS + 2); val n = IntArray(LAGS + 2)
                for (i in first[c] until min(first[c + 1], beats - LAGS - 1)) for (l in 1..LAGS + 1) {
                    val v = if (kind == 0) { val a = sound[i]; val b = sound[i + l]; if (a == null || b == null) null else bandDiff(a, b) }
                    else { val a = note[i]; val b = note[i + l]; if (a == null || b == null) null else noteDiff(a, b) }
                    if (v != null) { d[l] += v; n[l]++ }
                }
                if ((1..LAGS + 1).any { n[it] < 4 }) continue
                for (l in 1..LAGS + 1) d[l] /= n[l]
                val usual = (1..LAGS + 1).sumOf { d[it] } / (LAGS + 1)
                if (usual < 1e-6) continue
                for (l in 1..LAGS + 1) r[l] += d[l] / usual
                kinds++
            }
            if (kinds == 0) return null
            return DoubleArray(8) { n ->
                if (n < 3) 0.0 else { var s = 0.0; var m = n; while (m <= LAGS) { s += (r[m - 1] + r[m + 1]) / 2 - r[m]; m += n }; s / (LAGS / n) / kinds }
            }
        }

        /** Which of [n] beats starts the bars from beat [a] until [b]: where the sound and the bass note change most and the low end is strongest; and how clearly. */
        fun phase(a: Int, b: Int, n: Int): Pair<Int, Double> {
            val z = DoubleArray(b - a); val ok = BooleanArray(b - a)
            for (cue in 0..2) {
                val v = DoubleArray(b - a) { Double.NaN }
                for (i in max(a, 2) until min(b, beats - 1)) {
                    v[i - a] = if (cue == 2) sound[i]?.let { (it[0] + it[1] + it[2] + it[3]) / 4.0 } ?: Double.NaN else {
                        val x = if (cue == 0) sound else note
                        val p = x[i - 2]; val q = x[i - 1]; val r = x[i]; val s = x[i + 1]
                        if (p == null || q == null || r == null || s == null) Double.NaN else {
                            val before = FloatArray(p.size) { p[it] + q[it] }; val after = FloatArray(p.size) { r[it] + s[it] }
                            if (cue == 0) bandDiff(before, after) else noteDiff(before, after) ?: Double.NaN
                        }
                    }
                }
                val known = v.filter { !it.isNaN() }
                if (known.size < 4 * n) continue
                val mu = known.average(); val sd = sqrt(known.sumOf { (it - mu) * (it - mu) } / known.size)
                if (sd < 1e-9) continue
                for (k in v.indices) if (!v[k].isNaN()) { z[k] += (v[k] - mu) / sd; ok[k] = true }
            }
            val sum = DoubleArray(n); val num = IntArray(n); val all = ArrayList<Double>()
            for (k in z.indices) if (ok[k]) { val ph = Math.floorMod(a + k, n); sum[ph] += z[k]; num[ph]++; all.add(z[k]) }
            if (num.any { it < 4 }) return 0 to 0.0
            val m = DoubleArray(n) { sum[it] / num[it] }
            val best = (0 until n).maxBy { m[it] }
            val mu = all.average(); val sd = sqrt(all.sumOf { (it - mu) * (it - mu) } / all.size) + 1e-9
            return best to (m[best] - (0 until n).filter { it != best }.maxOf { m[it] }) / (sd / sqrt(all.size.toDouble() / n))
        }

        /** Beats in a bar, by [repeats]. */
        private fun choose(s: DoubleArray): Int {
            var best = 4
            for (n in intArrayOf(3, 5, 6, 7)) if (s[n] > s[best]) best = n
            // Bars of 3 repeat every 6 beats just as well: 6 is for when 3 alone doesn't.
            return if (best == 6 && s[3] > s[4] && s[3] > 0.8 * s[6]) 3 else best
        }

        fun find(changes: List<List<Double>>, spans: ArrayList<Span>, unsure: ArrayList<IntRange>) {
            val found = ArrayList<Found>()
            val comb = Array(count) { repeats(it) }
            val pick = IntArray(count) { c ->
                val near = (max(0, c - AROUND)..min(count - 1, c + AROUND)).mapNotNull { comb[it] }
                val s = DoubleArray(8) { n -> if (near.isEmpty()) 0.0 else near.sumOf { it[n] } / near.size }
                choose(s)
            }
            var c = 0
            var done = 0   // the first window no stretch has yet
            while (c < count) {
                val n = pick[c]
                var e = c
                while (e + 1 < count && pick[e + 1] == n) e++
                if (n != 4 && e - c + 1 >= MIN_RUN) {
                    // The choice looks [AROUND] windows each way, and 3 mixed with 4 looks like 6, so a stretch comes out short by up to that: each end
                    // goes on while the windows there say so by themselves.
                    val own = { i: Int -> comb[i]?.let { choose(it) == n && it[n] - it[4] >= MIN_LEAD } ?: false }
                    var more = AROUND; while (more-- > 0 && e + 1 < count && own(e + 1)) e++
                    more = AROUND; while (more-- > 0 && c > done && own(c - 1)) c--
                    done = e + 1
                }
                if (n != 4 && e - c + 1 >= MIN_RUN) stretch(c, e, n, comb)?.let { if (it.confidence > 0) found.add(it) else unsure.add(w0 + c..w0 + e) }
                c = e + 1
            }
            for (m in 1 until count) if (win(m).realigned && four[m] != four[m - 1]) oddBar(m, changes)?.takeIf { o -> found.none { o.from < it.to && it.from < o.to } }?.let { found.add(it) }
            for (f in found.sortedBy { it.from }) add(f, spans)
        }

        /** Windows [a] to [b] counted in [n]: null if that's no better than 4, confidence 0 if it's unsure. */
        private fun stretch(a: Int, b: Int, n: Int, comb: Array<DoubleArray?>): Found? {
            val lead = (a..b).mapNotNull { comb[it] }.map { it[n] - it[4] }
            if (lead.size < MIN_RUN) return null
            val mu = lead.average(); val sd = sqrt(lead.sumOf { (it - mu) * (it - mu) } / lead.size)
            // Neighbouring windows compare some of the same beats, so they count as half as many.
            val t = mu / (max(sd, 0.02) / sqrt(lead.size / 2.0))
            if (mu < MIN_LEAD / 2 || t < MAYBE) return null
            val (ph, clear) = phase(first[a], first[b + 1], n)
            if (mu < MIN_LEAD || t < SURE || clear < PHASE) return Found(first[a], IntArray(0), 0f, -1)
            // The set's first and last windows also hold what's before and after them.
            val lo = first[a] - if (w0 + a == 0) ceil(4 * SetBeats.RATE / win(a).period).toInt() else 0
            val hi = first[b + 1] + if (w0 + b == grid.windows.lastIndex) ceil(12 * SetBeats.RATE / win(b).period).toInt() else 0
            // Change over where a bar of each length starts together, if one comes within 4 bars, so that no bar is cut short.
            var from = lo + Math.floorMod(ph - lo, n)
            if (a > 0) (0..3).map { from + it * n }.firstOrNull { startsBar4(it) }?.let { from = it }
            var to = from + (hi - from) / n * n
            if (b < count - 1) (0..3).map { to - it * n }.firstOrNull { it > from + 4 * n && startsBar4(it) }?.let { to = it }
            return if (to - from < 8 * n) null else Found(from, IntArray((to - from) / n) { n }, min(1.0, t / (2 * SURE)).toFloat(), -1)
        }

        /**
         * The grid's bars moved to another beat at window [m]. If the low end left or came back on the new bar 1 near there, the bar before that is the one
         * that's another length, and everything round it is counted by the bars on its own side.
         */
        private fun oddBar(m: Int, changes: List<List<Double>>): Found? {
            val near = max(0, m - 2)..min(count - 1, m + 2)
            if (near.any { it != m && it > 0 && win(it).realigned }) return null
            val old = four[m - 1]; val new = four[m]; val b = first[m]
            val end = changes.firstNotNullOfOrNull { l ->
                l.mapNotNull { s ->
                    val c = (SetBeats.windowAt(s.toLong()) - w0).toInt()
                    if (c !in near) null else (first[c] + ((s - at[c]) / win(c).period).roundToInt()).takeIf { Math.floorMod(it - new, 4) == 0 }
                }.minByOrNull { abs(it - b) }
            } ?: return null
            val len = when (Math.floorMod(end - old, 4)) { 1 -> 5; 2 -> 6; else -> 3 }
            val from = min(end - len, b - Math.floorMod(b - old, 4))
            val to = max(end, b + Math.floorMod(new - b, 4))
            if (from < 0 || to > beats) return null
            val before = (end - len - from) / 4
            return Found(from, IntArray(before + 1 + (to - end) / 4) { if (it == before) len else 4 }, 0.5f, before)
        }

        /** The grid's own number for the bar that beat [i] is in. */
        private fun bar4(i: Int) = grid.at(sample(i) + win(windowOf(i)).period / 2, false, false)?.bar ?: 0L

        private fun add(f: Found, spans: ArrayList<Span>) {
            val starts = LongArray(f.beats.size); var i = f.from
            for (j in starts.indices) { starts[j] = sample(i).roundToLong(); i += f.beats[j] }
            if (spans.isNotEmpty() && spans.last().to > starts[0]) return
            val was = spans.lastOrNull { it.to <= starts[0] && starts[0] < it.until }?.added ?: 0L
            val bar0 = was + if (f.from <= 0) bar4(f.from) else bar4(f.from - 1) + 1
            val inTrack = f.to < beats
            val until = if (w0 + count == grid.windows.size) Long.MAX_VALUE else sample(beats).roundToLong()
            spans.add(Span(starts, f.beats, sample(f.to).roundToLong(), bar0, if (inTrack) bar0 + f.beats.size - bar4(f.to) else 0L, until, f.confidence, f.odd))
        }
    }
}
