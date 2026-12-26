package org.beachsync.proto

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * A whole set's beat and bar grid, worked out once on the phone after the set downloads ([SetBeatAnalyser]) and kept beside the file as `<id>.beats`
 * (user, 7 Nov: establish the beats and bars well before play-out, on the phone). Plain Kotlin, tested in simtest.
 *
 * The set is cut into the same windows as the live tracker (16 s from 8w, used for the 8 s from 8w + 4) and each is analysed by [BeatGrid]. Because the whole
 * set is in hand, [resolve] can then look both ways: a window locked onto a wrong multiple of the tempo is dropped, a drumless window borrows the nearest good
 * grid, one beat count runs through each track (a stretch of steady tempo), and the bar start follows the sound through the track: a DJ who mixes the
 * next record in on beat 3 moves it, and the grid follows once the evidence holds for about half a minute ([realigned] marks where). Bars are numbered
 * from the start of the set.
 * It is a pure function of the file, so every phone holding the same file gets the same grid.
 */
class SetBeats(val windows: List<Win?>) {
    /** Beats fall at [downbeat] + k × [period] (file samples at 48 kHz); k divisible by 4 starts a bar, and that bar is number [bar0] + k / 4. */
    class Win(val period: Double, val downbeat: Double, val bar0: Long, val confidence: Float, val realigned: Boolean = false)

    /**
     * Where [at] puts a file sample: tempo, beat 0 to 3 within the bar, how far through that beat, and the bar number from the set's start. While [countBars]
     * is on, [beats] is this bar's length (3 to 7), [odd] says that it's a single bar of another length, and [unsure] that 4 may be wrong here.
     */
    class Pos(val bpm: Double, val beatInBar: Int, val beatFrac: Double, val bar: Long, val sinceBeatSamples: Double, val realigned: Boolean = false,
              val beats: Int = 4, val odd: Boolean = false, val unsure: Boolean = false)

    /** A listener's correction (user, 15 Nov): from window [fromW] to [toW], bar 1 is the grid's beat [shift] (0–3). [beats]: of a stretch in bars that long ([SetBars]). */
    class Fix(val fromW: Int, val toW: Int, val shift: Int, val beats: Int = 4)

    /** This phone's corrections, kept beside the set as `<id>.barfix`; set by [LibraryStore]. */
    @Volatile var fixes: List<Fix> = emptyList()

    /** The bars that aren't 4 long, or null until they're worked out; set by [LibraryStore]. */
    @Volatile var bars: SetBars? = null

    /** Where [at] puts a file sample, with any listener's correction applied. */
    fun at(fileSample: Double): Pos? = at(fileSample, true)

    /** The window [fileSample] falls in, or -1. */
    fun windowOf(fileSample: Double): Int = if (windows.isEmpty()) -1 else windowAt(floor(fileSample).toLong()).coerceIn(0L, windows.lastIndex.toLong()).toInt()

    /** The stretch a correction at window [w] covers: since the grid's bar start last moved, until it next moves (a DJ's next record). */
    fun segmentOf(w: Int): IntRange {
        var a = w; while (a > 0 && windows[a]?.realigned != true && windows[a - 1] != null) a--
        var b = w; while (b < windows.lastIndex && windows[b + 1]?.realigned != true && windows[b + 1] != null) b++
        return a..b
    }

    /** [counted]: in bars of their own length, where [bars] has them; otherwise in 4 all the way. The beats are the same either way. */
    fun at(fileSample: Double, fixed: Boolean, counted: Boolean = countBars): Pos? {
        if (windows.isEmpty()) return null
        val w = windowAt(floor(fileSample).toLong()).coerceIn(0L, windows.lastIndex.toLong()).toInt()
        val win = windows[w] ?: return null
        val x = (fileSample - win.downbeat) / win.period
        val k = floor(x)
        val shift = if (fixed) fixes.lastOrNull { it.beats == 4 && w in it.fromW..it.toW }?.shift ?: 0 else 0
        val kl = k.toLong() - shift
        // For the first two bars after the bar start moved, so the counter can show it.
        val fresh = win.realigned && fileSample - (WINDOW_S * w + 4) * RATE < 8 * win.period
        val own = if (counted) bars else null
        val mid = win.downbeat + (k + 0.5) * win.period   // the middle of this beat: bar lines fall between those
        val span = own?.spanAt(mid)
        // A listener who said where bar 1 is knows better than an odd bar worked out from where the grid's bars moved.
        if (span != null && (span.metre > 0 || !fixed || fixes.none { it.beats == 4 && it.fromW <= windowOf(span.to.toDouble()) && it.toW >= windowOf(span.from.toDouble()) })) {
            val j = span.barAt(mid)
            val b = ((mid - span.starts[j]) / win.period - 0.5).roundToLong().coerceIn(0L, span.beats[j] - 1L)
            val n = span.metre
            if (n == 0) return Pos(60.0 * RATE / win.period, b.toInt(), x - k, span.bar0 + j, (x - k) * win.period, beats = span.beats[j], odd = j == span.odd)
            val t = j.toLong() * n + b - if (fixed) fixes.lastOrNull { it.beats == n && w in it.fromW..it.toW }?.shift ?: 0 else 0
            return Pos(60.0 * RATE / win.period, Math.floorMod(t, n.toLong()).toInt(), x - k, span.bar0 + Math.floorDiv(t, n.toLong()), (x - k) * win.period, beats = n)
        }
        return Pos(60.0 * RATE / win.period, Math.floorMod(kl, 4L).toInt(), x - k, win.bar0 + Math.floorDiv(kl, 4L) + (own?.addedAt(mid) ?: 0L), (x - k) * win.period, fresh,
            unsure = own?.unsure?.any { w in it } == true)
    }

    /** The grid, then the raw window results it came from (so a better [resolve] later needs no new analysis). */
    fun encode(raw: List<BeatGrid.Result?> = emptyList()): String = buildString {
        append(HEADER).append('\n')
        for (w in windows) append(if (w == null) "-" else "${w.period} ${w.downbeat} ${w.bar0} ${w.confidence}" + if (w.realigned) " r" else "").append('\n')
        append("raw\n")
        for (r in raw) append(if (r == null) "-" else "${r.periodSamples} ${r.phaseSample} ${r.barOffset} ${r.confidence}").append('\n')
    }

    companion object {
        /** Whether [SetBars] are worked out (Test features), and whether screens count by them (not with Always count in 4). */
        @Volatile var wantBars = false
        @Volatile var countBars = false

        const val RATE = 48000.0
        const val WINDOW_S = 8L
        const val LENGTH_S = 16
        const val HEADER = "beats 8"   // 8: the bass note changing votes for bar 1 and can confirm a move (19 Nov); 7: a move of the bar start needs a drop to confirm it (15 Nov); 6: short breaks vote too (15 Nov); 5: features at 32 frames a second (9 Nov); 4: drops and breaks vote for bar 1 (9 Nov); 3: the bar start can move within a track (8 Nov); older files are resolved again from their raw results
        private const val REALIGN_COST = 4.5  // how much evidence a move of the bar start needs (tuned on 11 real sets, 8 Nov: no back-and-forth pairs)
        private const val FILL = 4            // a window with no beat borrows a good one up to this many windows away
        private const val SPAN = 8            // windows either side that vote on the bar start: about a minute each way
        private const val SAME_TEMPO = 0.02   // tempi within 2% count as the same track
        private val WRONG_PULSE = listOf(1.5, 2.0, 2.0 / 3.0, 0.5)

        /** The window whose middle 8 s hold file sample [sample]. */
        fun windowAt(sample: Long): Long = Math.floorDiv(Math.floorDiv(sample, RATE.toLong()) - 4, WINDOW_S)

        /** The raw window results saved after "raw" in a grid file or a progress file. */
        fun decodeRaw(text: String): List<BeatGrid.Result?> = try {
            text.lines().dropWhile { it != "raw" }.drop(1).filter { it.isNotBlank() }.map { l ->
                if (l == "-") null else l.split(' ').let { BeatGrid.Result(it[0].toDouble(), it[1].toLong(), it[2].toInt(), it[3].toFloat()) }
            }
        } catch (_: RuntimeException) { emptyList() }

        fun decode(text: String, anyVersion: Boolean = false): SetBeats? {
            val lines = text.lines().filter { it.isNotBlank() }.takeWhile { it != "raw" }
            if (lines.firstOrNull() != HEADER && !(anyVersion && lines.firstOrNull()?.startsWith("beats ") == true)) return null
            return try {
                SetBeats(lines.drop(1).map { l ->
                    if (l == "-") null else l.split(' ').let { Win(it[0].toDouble(), it[1].toDouble(), it[2].toLong(), it[3].toFloat(), it.getOrNull(4) == "r") }
                })
            } catch (_: RuntimeException) { null }
        }

        /**
         * A listener's corrections made on grid [old], re-expressed on grid [new] of the same file (same windows and tempo): each keeps the beat it
         * marked as bar 1, so it becomes 0 (and is dropped) where the new grid already agrees.
         */
        fun carryFixes(fixes: List<Fix>, old: SetBeats, new: SetBeats): List<Fix> = fixes.filter { it.beats == 4 }.flatMap { f ->
            // Window by window (the new grid may move the bar start inside the stretch), then joined into runs of the same shift.
            val per = (f.fromW..f.toW).map { w ->
                val o = old.windows.getOrNull(w); val nw = new.windows.getOrNull(w)
                w to if (o == null || nw == null) null else Math.floorMod(Math.round((o.downbeat + f.shift * o.period - nw.downbeat) / nw.period), 4L).toInt()
            }
            val out = ArrayList<Fix>()
            var start = -1; var cur: Int? = null; var last = -1
            fun close() { if (cur != null && cur != 0) out.add(Fix(start, last, cur!!)) }
            for ((w, sh) in per) {
                if (sh == null) continue
                if (sh != cur) { close(); start = w; cur = sh }
                last = w
            }
            close()
            out
        }

        /** From each window's own grid (null where it found no clear beat), in window order from the set's start, to one grid for the whole set. */
        fun resolve(raw: List<BeatGrid.Result?>, feat: FloatArray = FloatArray(0), bass: FloatArray = FloatArray(0)): SetBeats {
            val n = raw.size
            // A window locked onto 2/3, 1/2, 3/2 or 2 times its neighbours' tempo has found the wrong pulse: drop it, so it borrows a neighbour.
            val clean = raw.mapIndexed { w, g ->
                if (g == null) return@mapIndexed null
                val near = (max(0, w - SPAN)..min(n - 1, w + SPAN)).mapNotNull { raw[it]?.periodSamples }.sorted()
                val r = g.periodSamples / near[near.size / 2]
                if (WRONG_PULSE.any { abs(r / it - 1) < 0.04 }) null else g
            }
            // A drumless stretch: borrow the nearest good grid, ahead first, so the beat carries on through it.
            val filled = List(n) { w -> clean[w] ?: (1..FILL).asSequence().flatMap { sequenceOf(w + it, w - it) }.firstNotNullOfOrNull { clean.getOrNull(it) } }
            // Tracks: a new one starts wherever the tempo jumps by more than 2%.
            val track = IntArray(n)
            var last: BeatGrid.Result? = null
            var t = 0
            for (w in 0 until n) {
                val g = filled[w]
                if (g == null) { last = null; t++; track[w] = t; continue }
                if (last == null || abs(g.periodSamples / last.periodSamples - 1) > SAME_TEMPO) t++
                last = g; track[w] = t
            }
            // A steadier tempo: the median period of the same track within four windows. Each window keeps its own beat positions.
            val period = DoubleArray(n) { w ->
                val g = filled[w] ?: return@DoubleArray Double.NaN
                val near = (max(0, w - 4)..min(n - 1, w + 4)).filter { track[it] == track[w] }.mapNotNull { filled[it]?.periodSamples }.sorted()
                if (near.isEmpty()) g.periodSamples else near[near.size / 2]
            }
            // One beat count through each track: each window's beat nearest its start is numbered on from the window before.
            val anchor = DoubleArray(n); val index = LongArray(n)
            for (w in 0 until n) {
                val g = filled[w] ?: continue
                val p = period[w]
                val start = (WINDOW_S * w + 4) * RATE
                val own = g.phaseSample + Math.round((start - g.phaseSample) / g.periodSamples) * g.periodSamples
                anchor[w] = own
                index[w] = if (w > 0 && filled[w - 1] != null && track[w - 1] == track[w]) index[w - 1] + Math.round((own - anchor[w - 1]) / ((p + period[w - 1]) / 2))
                else Math.round(own / p)
            }
            // The bar start, once per track: every window's own downbeat votes on which beat number (mod 4) starts the bars.
            val votes = HashMap<Int, DoubleArray>()
            for (w in 0 until n) {
                val h = clean[w] ?: continue
                val x = (h.phaseSample + h.barOffset * h.periodSamples - anchor[w]) / period[w]
                val k = Math.round(x)
                if (abs(x - k) > 0.25) continue
                votes.getOrPut(track[w]) { DoubleArray(4) }[Math.floorMod(index[w] + k, 4L).toInt()] += h.confidence.toDouble()
            }
            // Better, where the sound is known: bar 1 is where the sound changes most. For each beat, the change in band energies between the two beats
            // after it and the two before it; summed by beat number mod 4 over the whole track, the largest sum marks the bar start.
            val change = HashMap<Int, DoubleArray>()
            val winChange = HashMap<Int, DoubleArray>()   // the same, per window
            val frames = feat.size / BeatFeatures.BANDS
            if (frames > 0) {
                val perFrame = RATE / BeatFeatures.PER_S
                val means = HashMap<Long, FloatArray>()   // per beat number, within the current track
                val beatWin = HashMap<Long, Int>()          // which window each beat was measured in
                fun mean(from: Double, to: Double): FloatArray? {
                    val a = (from / perFrame).toInt(); val b = (to / perFrame).toInt()
                    if (a < 0 || b > frames || b <= a) return null
                    val m = FloatArray(BeatFeatures.BANDS)
                    for (f in a until b) for (k in 0 until BeatFeatures.BANDS) m[k] += feat[f * BeatFeatures.BANDS + k]
                    for (k in m.indices) m[k] /= (b - a)
                    return m
                }
                var w = 0
                while (w < n) {
                    val tr = track[w]
                    means.clear(); beatWin.clear()
                    var e = w
                    while (e < n && track[e] == tr) {
                        if (filled[e] != null) {
                            val p = period[e]
                            val start = (WINDOW_S * e + 4) * RATE
                            var j = Math.round((start - anchor[e]) / p)
                            while (anchor[e] + j * p < start + WINDOW_S * RATE) {
                                val at = anchor[e] + j * p
                                mean(at, at + p)?.let { means[index[e] + j] = it; beatWin[index[e] + j] = e }
                                j++
                            }
                        }
                        e++
                    }
                    val sums = DoubleArray(4)
                    for ((i, _) in means) {
                        val after = listOf(means[i], means[i + 1]); val before = listOf(means[i - 2], means[i - 1])
                        if (after.any { it == null } || before.any { it == null }) continue
                        var d = 0.0
                        for (k in 0 until BeatFeatures.BANDS) d += abs((after[0]!![k] + after[1]!![k]) - (before[0]!![k] + before[1]!![k])) / 2
                        sums[Math.floorMod(i, 4L).toInt()] += d
                        beatWin[i]?.let { ew -> winChange.getOrPut(ew) { DoubleArray(4) }[Math.floorMod(i, 4L).toInt()] += d }
                    }
                    if (sums.sum() > 0) change[tr] = sums
                    w = e
                }
            }
            // The bass note (visualiser hand-off, 19 Nov: it matched the listener's bar 1 in 5 of 5 corrections the music supports): for each beat,
            // the cosine distance between the bass pitch classes of the two beats after it and the two before it, summed the same way.
            val bassChange = HashMap<Int, DoubleArray>()
            val winBass = HashMap<Int, DoubleArray>()
            val bassBeat = HashMap<Long, Pair<Int, Double>>()   // per beat number: its window and distance, for confirming moves
            val bFrames = bass.size / BassChroma.PCS
            if (bFrames > 0) {
                fun sum(from: Double, to: Double): FloatArray? {
                    val a = max(0, BassChroma.frameAt(from)); val b = min(bFrames, BassChroma.frameAt(to))
                    if (b <= a) return null
                    val m = FloatArray(BassChroma.PCS)
                    for (f in a until b) for (k in 0 until BassChroma.PCS) m[k] += bass[f * BassChroma.PCS + k]
                    for (k in m.indices) m[k] /= (b - a)
                    return m
                }
                fun cosd(a: FloatArray, b: FloatArray): Double? {
                    var ab = 0.0; var aa = 0.0; var bb = 0.0
                    for (k in a.indices) { ab += a[k] * b[k]; aa += a[k] * a[k]; bb += b[k] * b[k] }
                    return if (aa < 1e-12 || bb < 1e-12) null else 1 - ab / Math.sqrt(aa * bb)
                }
                var w = 0
                while (w < n) {
                    val tr = track[w]
                    val sums = DoubleArray(4)
                    var e = w
                    while (e < n && track[e] == tr) {
                        if (filled[e] != null) {
                            val p = period[e]
                            val start = (WINDOW_S * e + 4) * RATE
                            var j = Math.round((start - anchor[e]) / p)
                            while (anchor[e] + j * p < start + WINDOW_S * RATE) {
                                val at = anchor[e] + j * p
                                val after = sum(at, at + 2 * p); val before = sum(at - 2 * p, at)
                                val d = if (after != null && before != null) cosd(after, before) else null
                                if (d != null) {
                                    val ph = Math.floorMod(index[e] + j, 4L).toInt()
                                    sums[ph] += d
                                    winBass.getOrPut(e) { DoubleArray(4) }[ph] += d
                                    bassBeat[index[e] + j] = e to d
                                }
                                j++
                            }
                        }
                        e++
                    }
                    if (sums.sum() > 0) bassChange[tr] = sums
                    w = e
                }
            }
            // EDM structure (hand-off research, 9 Nov): sections change on bar 1 of a phrase, and the clearest change is the low end (kick and bass)
            // leaving for a break or coming back for the drop. Each such moment votes strongly for its own beat as bar 1.
            val structural = HashMap<Int, DoubleArray>()
            // A short break (a beat or two without the kick, then the drop) counts too, from a 1 s look either side (user, 15 Nov: a bar a beat out after one).
            if (frames > 0) for (ev in lowEndChanges(feat) + lowEndChanges(feat, 1, SHORT_THRESH).filter { it.second }) {
                if (STRUCT_MODE == 1 && !ev.second || STRUCT_MODE == 2 && ev.second || STRUCT_MODE == 0) continue
                val sample = ev.first * RATE / BeatFeatures.PER_S + 1024
                val w = windowAt(sample.toLong()).toInt()
                if (w !in 0 until n || filled[w] == null) continue
                val j = Math.round((sample - anchor[w]) / period[w])
                structural.getOrPut(w) { DoubleArray(4) }[Math.floorMod(index[w] + j, 4L).toInt()] += 1.0
            }
            // (A clap-on-2-and-4 cue was tried on 9 Nov, at 8 and 32 frames a second: it added nothing to this evidence.)
            val phaseOf = barPhases(n, track, filled.map { it != null }, change, winChange, structural, bassChange, winBass)
            // How strongly the bass note says beat [ph] starts the bars over windows [ws]: a t-like lead over the next beat (the sandbox's measure),
            // or 0 with fewer than BASS_BARS bars of evidence.
            fun bassLead(ws: IntRange, ph: Int): Double {
                val vals = bassBeat.entries.filter { it.value.first in ws }
                if (vals.size < 4 * BASS_BARS) return 0.0
                val m = DoubleArray(4); val c = IntArray(4)
                for ((i, v) in vals) { val k = Math.floorMod(i, 4L).toInt(); m[k] += v.second; c[k]++ }
                if (c.any { it == 0 }) return 0.0
                for (k in 0..3) m[k] /= c[k]
                val all = vals.map { it.value.second }; val mu = all.average()
                val sd = Math.sqrt(all.sumOf { (it - mu) * (it - mu) } / all.size) / Math.sqrt(all.size / 4.0) + 1e-9
                val others = (0..3).filter { it != ph }.maxOf { m[it] }
                return (m[ph] - others) / sd
            }
            // A move of the bar start stands only if a drop or break lands on bar 1 in its new place before it moves again (user, 15 Nov: the
            // sound-change cue alone moved one set a beat early for 8 minutes). Otherwise the bar start stays where it was.
            if (CONFIRM_MOVES) {
                var held: Int? = null; var heldTrack = -1
                var w = 0
                while (w < n) {
                    val ph = phaseOf[w]
                    if (ph == null) { w++; continue }
                    if (track[w] != heldTrack) { held = ph; heldTrack = track[w] }
                    var e = w
                    while (e < n && (phaseOf[e] == null || phaseOf[e] == ph) && track[e] == track[w]) e++
                    if (ph != held) {
                        val confirmed = (w until e).any { c -> structural[c]?.let { v -> v.max() > 0 && (0..3).maxBy { v[it] } == ph } == true } ||
                            bassLead(w until e, ph) >= BASS_CONFIRM
                        if (confirmed) held = ph else for (c in w until e) if (phaseOf[c] != null) phaseOf[c] = held
                    }
                    w = e
                }
            }
            val wins = arrayOfNulls<Win>(n)
            for (w in 0 until n) {
                val g = filled[w] ?: continue
                val p = period[w]
                val v = change[track[w]] ?: votes[track[w]]
                val phase = phaseOf[w] ?: if (v == null) Math.floorMod(index[w] + g.barOffset, 4L).toInt() else (0..3).maxBy { v[it] }
                // The downbeat at or just before the start of the 8 s this window is used for, and its bar number from the set's start.
                var k = Math.floorMod(phase - index[w], 4L)
                val start = (WINDOW_S * w + 4) * RATE
                if (anchor[w] + k * p > start) k -= 4
                val down = anchor[w] + k * p
                val moved = w > 0 && track[w - 1] == track[w] && phaseOf[w] != null && phaseOf[w - 1] != null && phaseOf[w] != phaseOf[w - 1]
                wins[w] = Win(p, down, Math.floorDiv(index[w] + k - phase, 4L), g.confidence, moved)
            }
            return SetBeats(wins.toList())
        }

        // Tuned on 11 real sets (9 Nov): drops and breaks then land on beat 1 far more often, and weaker changes not used as evidence do too.
        @JvmField var STRUCT_MODE = 3        // 1: only the low end coming back, 2: only leaving, 3: both (for testing)
        @JvmField var STRUCT_WEIGHT = 2.0    // each change's vote, in units of one window's relative evidence
        @JvmField var STRUCT_REACH = 6       // windows either side it reaches (±48 s: across a breakdown)
        @JvmField var STRUCT_THRESH = 0.8    // how big a low-end change must be to count
        @JvmField var CONFIRM_MOVES = true  // a move needs a drop or break to confirm it
        @JvmField var SHORT_THRESH = 0.8     // the same, for the kick coming back after a short break
        @JvmField var BASS_WEIGHT = 1.0      // the bass-note cue's weight against the band change (19 Nov: equal to start)
        @JvmField var BASS_CONFIRM = 3.0     // a bass-note lead this strong confirms a move of the bar start, as a drop does
        @JvmField var BASS_BARS = 16         // over at least this many bars

        /**
         * Where the low end (40–150 Hz: kick and bass) comes back after a break (true) or leaves for one (false), as feature frames: the steepest step
         * near a point where the [halfS] s after differs from the [halfS] s before by more than [thresh] of the set's usual low-end range.
         */
        internal fun lowEndChanges(feat: FloatArray, halfS: Int = 4, thresh: Double = STRUCT_THRESH): List<Pair<Int, Boolean>> {
            val b = BeatFeatures.BANDS; val n = feat.size / b
            if (n < 80) return emptyList()
            val low = DoubleArray(n) { f -> (feat[f * b] + feat[f * b + 1] + feat[f * b + 2] + feat[f * b + 3]) / 4.0 }
            val sorted = low.sorted(); val span = (sorted[(n * 0.75).toInt()] - sorted[(n * 0.05).toInt()]).coerceAtLeast(1e-6)
            val half = halfS * BeatFeatures.PER_S
            val out = ArrayList<Pair<Int, Boolean>>()
            var f = half
            while (f < n - half) {
                var before = 0.0; var after = 0.0
                for (k in f - half until f) before += low[k]
                for (k in f until f + half) after += low[k]
                val d = (after - before) / half / span
                if (abs(d) > thresh) {
                    // The change's centre is where the before/after difference peaks, not where it first crosses; then the steepest step near it.
                    fun diff(c: Int): Double { var a = 0.0; for (k in c until c + half) a += low[k] - low[k - half]; return a / half / span }
                    val c = (f until minOf(f + half, n - half)).maxBy { if (d > 0) diff(it) else -diff(it) }
                    val r = minOf(3 * BeatFeatures.PER_S / 8, half / 4)
                    val best = (c - r..c + r).maxBy { k -> if (d > 0) low[k] - low[k - 1] else low[k - 1] - low[k] }
                    out.add(best to (d > 0)); f += 2 * half
                } else f++
            }
            return out
        }

        /**
         * The bar start (beat number mod 4) for each window, where the sound says: within each track, the path through the windows that best fits each
         * window's own evidence (how much the sound changes on each beat number, averaged over the window and the two either side), paying
         * [REALIGN_COST] for each move. A DJ's mix that lands the next record on another beat of the bar moves it; a noisy window doesn't.
         * Null where a window has no evidence or its track has none.
         */
        internal fun barPhases(n: Int, track: IntArray, has: List<Boolean>, change: Map<Int, DoubleArray>, winChange: Map<Int, DoubleArray>, structural: Map<Int, DoubleArray> = emptyMap(),
                               bassChange: Map<Int, DoubleArray> = emptyMap(), winBass: Map<Int, DoubleArray> = emptyMap()): Array<Int?> {
            val out = arrayOfNulls<Int>(n)
            var w = 0
            while (w < n) {
                val tr = track[w]
                var e = w
                while (e < n && track[e] == tr) e++
                val ids = (w until e).filter { has[it] }
                if (change[tr] != null && ids.isNotEmpty()) {
                    // Each window's evidence, relative to its own mean, smoothed over ±2 windows; the track's own sums as a gentle prior.
                    fun rel(t: DoubleArray): DoubleArray { val m = t.average().coerceAtLeast(1e-9); return DoubleArray(4) { t[it] / m - 1 } }
                    val track4 = rel(change[tr]!!).let { t -> bassChange[tr]?.let { b -> val r = rel(b); DoubleArray(4) { t[it] + BASS_WEIGHT * r[it] } } ?: t }
                    val ev = ids.map { c ->
                        val acc = DoubleArray(4)
                        for (o in -2..2) winChange[c + o]?.takeIf { track[c + o] == tr }?.let { v -> val m = v.average().coerceAtLeast(1e-9); for (k in 0..3) acc[k] += v[k] / m - 1 }
                        for (o in -2..2) winBass[c + o]?.takeIf { track[c + o] == tr }?.let { v -> val m = v.average().coerceAtLeast(1e-9); for (k in 0..3) acc[k] += BASS_WEIGHT * (v[k] / m - 1) }
                        for (o in -STRUCT_REACH..STRUCT_REACH) structural[c + o]?.takeIf { track[c + o] == tr }?.let { v -> for (k in 0..3) acc[k] += STRUCT_WEIGHT * v[k] }
                        DoubleArray(4) { acc[it] + 0.1 * track4[it] }
                    }
                    val score = Array(ids.size) { DoubleArray(4) }
                    val from = Array(ids.size) { IntArray(4) }
                    for (k in 0..3) score[0][k] = ev[0][k]
                    for (i in 1 until ids.size) for (k in 0..3) {
                        var best = score[i - 1][k]; var arg = k
                        for (j in 0..3) if (j != k && score[i - 1][j] - REALIGN_COST > best) { best = score[i - 1][j] - REALIGN_COST; arg = j }
                        score[i][k] = best + ev[i][k]; from[i][k] = arg
                    }
                    var k = (0..3).maxBy { score[ids.size - 1][it] }
                    for (i in ids.indices.reversed()) { out[ids[i]] = k; k = from[i][k] }
                }
                w = e
            }
            return out
        }
    }
}

/**
 * How the sound changes over the set, for finding bar starts: [PER_S] frames a second, each the log energy in 16 bands from 40 Hz to 8 kHz. Plain Kotlin.
 * In dance music the kick lands on every beat, so it can't tell beat 1 from beat 3; what marks a bar start is the sound changing there (a chord, a bass
 * note, a new part coming in), which these frames show.
 */
class BeatFeatures {
    companion object {
        const val PER_S = 32   // 32 since 9 Nov (was 8): frames overlap, so a change is placed to within about 30 ms
        const val BANDS = 16
        private const val N = 2048
    }

    private val window = FloatArray(N) { (0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * it / N)).toFloat() }
    private val cosT = FloatArray(N / 2) { kotlin.math.cos(2 * Math.PI * it / N).toFloat() }
    private val sinT = FloatArray(N / 2) { (-kotlin.math.sin(2 * Math.PI * it / N)).toFloat() }
    // Band edges in FFT bins, log-spaced from 40 Hz to 8 kHz at 48 kHz.
    private val edges = IntArray(BANDS + 1) { (40.0 * Math.pow(200.0, it.toDouble() / BANDS) * N / 48000.0).toInt().coerceAtLeast(1) }
    private val re = FloatArray(N); private val im = FloatArray(N)

    /** One 1 s stereo block (48000 frames) to PER_S × BANDS values. */
    fun block(stereo: ShortArray): FloatArray {
        val out = FloatArray(PER_S * BANDS)
        val hop = stereo.size / 2 / PER_S
        for (f in 0 until PER_S) {
            for (i in 0 until N) {
                val j = f * hop + i
                re[i] = if (j < stereo.size / 2) (stereo[2 * j] + stereo[2 * j + 1]) / 65536f * window[i] else 0f
                im[i] = 0f
            }
            fft()
            for (b in 0 until BANDS) {
                var e = 0f
                for (k in edges[b] until maxOf(edges[b] + 1, edges[b + 1])) e += re[k] * re[k] + im[k] * im[k]
                out[f * BANDS + b] = kotlin.math.ln(1f + 1e4f * e / N)
            }
        }
        return out
    }

    private fun fft() = Fft.run(re, im, cosT, sinT)
}

/** An in-place radix-2 FFT of [re]/[im] with twiddles [cosT]/[sinT] (length n/2). Shared by [BeatFeatures] and [BassChroma]. */
internal object Fft {
    fun twiddles(n: Int) = FloatArray(n / 2) { kotlin.math.cos(2 * Math.PI * it / n).toFloat() } to FloatArray(n / 2) { (-kotlin.math.sin(2 * Math.PI * it / n)).toFloat() }

    fun run(re: FloatArray, im: FloatArray, cosT: FloatArray, sinT: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
        }
        var len = 2
        while (len <= n) {
            val step = n / len
            for (s in 0 until n step len) for (k in 0 until len / 2) {
                val wr = cosT[k * step]; val wi = sinT[k * step]
                val a = s + k; val b = a + len / 2
                val tr = re[b] * wr - im[b] * wi; val ti = re[b] * wi + im[b] * wr
                re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti
            }
            len = len shl 1
        }
    }
}

/**
 * The bass note over the set (visualiser hand-off, 19 Nov), for finding bar starts: [PER_S] frames a second, each the energy of 40–260 Hz folded into
 * 12 pitch classes (C = 0) and scaled so the loudest is 1. The sound is filtered and decimated to 4 kHz, then a 2048-point FFT (about 2 Hz bins, 0.5 s).
 * Feed it the set's 1 s blocks in order; plain Kotlin.
 */
class BassChroma {
    companion object {
        const val PER_S = 8
        const val PCS = 12
        private const val DEC = 12             // 48 kHz to 4 kHz
        private const val N = 2048
        private const val HOP = 4000 / PER_S
        private const val TAPS = 121

        /** The first frame whose window centre is at or after file sample [sample]. Frame g's centre is (g + 1) × HOP − N/2 at 4 kHz. */
        fun frameAt(sample: Double): Int = Math.ceil((sample / DEC + N / 2) / HOP - 1).toInt()
    }

    // A windowed-sinc low-pass at 1.6 kHz (well under the 2 kHz Nyquist of 4 kHz), applied only at the kept samples.
    private val taps = FloatArray(TAPS) { i ->
        val x = i - (TAPS - 1) / 2.0; val fc = 1600.0 / 48000
        val sinc = if (x == 0.0) 2 * fc else Math.sin(2 * Math.PI * fc * x) / (Math.PI * x)
        (sinc * (0.54 - 0.46 * Math.cos(2 * Math.PI * i / (TAPS - 1)))).toFloat()
    }
    private val hist = FloatArray(TAPS - 1)        // the mono samples just before this block
    private val ring = FloatArray(N); private var pos = 0
    private val window = FloatArray(N) { (0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * it / N)).toFloat() }
    private val tw = Fft.twiddles(N)
    private val re = FloatArray(N); private val im = FloatArray(N)
    private val pc = IntArray(N / 2) { k ->
        val f = k * 4000.0 / N
        if (f < 40 || f > 260) -1 else Math.floorMod(Math.round(12 * Math.log(f / 440.0) / Math.log(2.0)).toInt() + 9, 12)
    }

    /** One 1 s stereo block (48000 frames) to PER_S × PCS values. */
    fun block(stereo: ShortArray): FloatArray {
        val frames = stereo.size / 2
        val mono = FloatArray(hist.size + frames)
        System.arraycopy(hist, 0, mono, 0, hist.size)
        for (i in 0 until frames) mono[hist.size + i] = (stereo[2 * i] + stereo[2 * i + 1]) / 65536f
        System.arraycopy(mono, frames, hist, 0, hist.size)
        val out = FloatArray(PER_S * PCS)
        var f = 0
        for (o in 0 until frames / DEC) {
            var acc = 0f
            val end = hist.size + o * DEC   // newest input sample for this output
            for (t in 0 until TAPS) acc += taps[t] * mono[end - t]
            ring[pos] = acc; pos = (pos + 1) % N
            if ((o + 1) % HOP == 0 && f < PER_S) { frame(out, f); f++ }
        }
        return out
    }

    private fun frame(out: FloatArray, f: Int) {
        for (i in 0 until N) { re[i] = ring[(pos + i) % N] * window[i]; im[i] = 0f }
        Fft.run(re, im, tw.first, tw.second)
        val c = FloatArray(PCS)
        for (k in pc.indices) if (pc[k] >= 0) c[pc[k]] += re[k] * re[k] + im[k] * im[k]
        val top = c.max()
        if (top > 1e-10f) for (k in 0 until PCS) out[f * PCS + k] = c[k] / top
    }
}
