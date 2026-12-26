package org.beachsync.proto

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/*
 * One round of NTP answers made into one sample. Mirrors web/src/time/ensemble.ts (overlapRound, intersectRound), so the page and
 * the app agree. Pure arithmetic, no Android. Times and offsets are in seconds, relative to some shared reference by the caller.
 */

/** One server's answer: t = when it was taken, off = clock offset, bound = half-width of its range, all in seconds. */
class RoundAnswer(val t: Double, val off: Double, val bound: Double)

const val MIN_REPLIES = 4
const val DRIFT_ALLOWANCE = 50e-6      // 50 ppm
const val MIN_BOUND_S = 0.001

class Overlap(val lo: Double, val hi: Double, val agree: BooleanArray, val t: Double)

fun quantile(sorted: List<Double>, q: Double): Double {
    val at = (sorted.size - 1) * q
    val low = floor(at).toInt()
    val high = min(low + 1, sorted.size - 1)
    return sorted[low] + (sorted[high] - sorted[low]) * (at - low)
}

private fun meanOf(v: List<Double>) = v.sum() / v.size

/**
 * Fences for the interquartile step: Q1 - k*IQR and Q3 + k*IQR. k = 0 keeps only [Q1, Q3], as web/src/time/ensemble.ts does
 * (user, 18 Nov); 1.5 would be Tukey's fences. Null under [MIN_REPLIES] answers: quartiles need four.
 */
const val IQR_FENCE_K = 0.0

/**
 * BL-104: the fences always reach at least this far either side of the median. With a tiny spread, [Q1, Q3] alone threw out
 * servers agreeing to 1-3 ms (6 Dec Galaxy: 5 of 11 kept in all 9 rounds). The agreeing NIST/NPL/PTB cluster sat within about
 * ±4 ms of its median, while the two USNO servers ran a steady +7.5 to +11.5 ms off; 5 ms keeps the whole cluster (9 of 11 every
 * round; 3-4 ms still dropped cluster members in some rounds) and still leaves USNO out. Far below the ~40 ms round bounds, so it
 * cannot widen the result; a wide spread's own fences are already wider and are left unchanged.
 */
const val IQR_MIN_HALF_WIDTH_S = 0.005

fun iqrFences(offs: List<Double>, k: Double = IQR_FENCE_K, minHalf: Double = IQR_MIN_HALF_WIDTH_S): Pair<Double, Double>? {
    if (offs.size < MIN_REPLIES) return null
    val sorted = offs.sorted()
    val q1 = quantile(sorted, 0.25)
    val q3 = quantile(sorted, 0.75)
    val med = quantile(sorted, 0.5)
    return Pair(min(q1 - k * (q3 - q1), med - minHalf), max(q3 + k * (q3 - q1), med + minHalf))
}

/** Answers whose offset is inside the IQR fences (kept = true). Needs at least [MIN_REPLIES]; else everything is kept. */
fun iqrKeep(samples: List<RoundAnswer>): BooleanArray {
    val f = iqrFences(samples.map { it.off }) ?: return BooleanArray(samples.size) { true }
    return BooleanArray(samples.size) { samples[it].off >= f.first && samples[it].off <= f.second }
}

/** The mean of the answers inside the interquartile range, at their mean time; null if the round is too thin. */
fun combineRound(samples: List<RoundAnswer>): RoundAnswer? {
    if (samples.size < MIN_REPLIES) return null
    val keep = iqrKeep(samples)
    val kept = samples.filterIndexed { i, _ -> keep[i] }
    return RoundAnswer(meanOf(kept.map { it.t }), meanOf(kept.map { it.off }), meanOf(kept.map { it.bound }))
}

/** Marzullo: where most intervals overlap. Null without a majority of at least [MIN_REPLIES]. */
fun overlapRound(samples: List<RoundAnswer>): Overlap? {
    if (samples.size < MIN_REPLIES) return null
    val t = meanOf(samples.map { it.t })
    val widened = samples.map { it.bound + DRIFT_ALLOWANCE * abs(it.t - t) }
    val edges = ArrayList<Pair<Double, Int>>()   // value, +1 opening or -1 closing
    samples.forEachIndexed { i, s -> edges.add(Pair(s.off - widened[i], 1)); edges.add(Pair(s.off + widened[i], -1)) }
    edges.sortWith { a, b -> if (a.first != b.first) a.first.compareTo(b.first) else b.second.compareTo(a.second) } // at a tie, open first
    var count = 0; var most = 0; var lo = 0.0; var hi = 0.0
    for (i in edges.indices) {
        count += edges[i].second
        if (edges[i].second == 1 && count > most) { most = count; lo = edges[i].first; hi = edges[i + 1].first }
        else if (edges[i].second == 1 && count == most) hi = edges[i + 1].first   // a second region as good: span both
    }
    if (most < MIN_REPLIES || most * 2 <= samples.size) return null
    val agree = BooleanArray(samples.size) { samples[it].off - widened[it] <= hi && samples[it].off + widened[it] >= lo }
    return Overlap(lo, hi, agree, t)
}

fun intersectRound(samples: List<RoundAnswer>): RoundAnswer? {
    val o = overlapRound(samples) ?: return null
    return RoundAnswer(o.t, (o.lo + o.hi) / 2, max((o.hi - o.lo) / 2, MIN_BOUND_S))
}

/** What became of one answer in a round. */
enum class NtpFate { KEPT, REJECTED_BY_INTERSECTION, REJECTED_BY_IQR, REJECTED_THIN_ROUND }

/** Each answer's half-width widened by the worst drift over its distance from the round's mean time, as [overlapRound] uses. */
fun widenedBounds(samples: List<RoundAnswer>): DoubleArray {
    if (samples.isEmpty()) return DoubleArray(0)
    val t = meanOf(samples.map { it.t })
    return DoubleArray(samples.size) { samples[it].bound + DRIFT_ALLOWANCE * abs(samples[it].t - t) }
}

/**
 * A round's outcome: the sample, how it was made ("intersection", "mean" or "single"), how many answers it used of how many,
 * each answer's fate, the Marzullo overlap (null without a majority), how many answers touch it, the IQR fences applied (null if
 * too few for quartiles), and each answer's widened half-width (its interval is off ± widened).
 */
class RoundResult(
    val sample: RoundAnswer, val method: String, val used: Int, val of: Int, val fate: List<NtpFate>,
    val overlap: Overlap? = null, val agreeing: Int = 0, val fences: Pair<Double, Double>? = null,
    val widened: DoubleArray = DoubleArray(0),
)

/**
 * The round rule (user, 29 Nov 2026):
 *  1. stratum 1 only, nearest servers (done by NtpClient before this);
 *  2. Marzullo intersection (RFC 5905 11.2.1, as web/src/time/ensemble.ts) of every answer's [off - w, off + w], w widened by
 *     drift: answers whose intervals touch the majority overlap survive, the rest are falsetickers;
 *  3. among the survivors, offsets outside the IQR fences are rejected;
 *  4. the mean of what remains is the round's offset, at the mean of their times.
 * Bound: with a majority the truth lies in the overlap [lo, hi], so the bound is the mean's distance to the overlap's far edge,
 * max(mean - lo, hi - mean); with no majority (steps 3-4 on all answers) it is the mean of the kept answers' bounds. Never under
 * [MIN_BOUND_S]. Fewer than four answers cannot form a majority or quartiles: the single narrowest answer stands in.
 */
fun decideRound(all: List<RoundAnswer>): RoundResult? {
    if (all.isEmpty()) return null
    val widened = widenedBounds(all)
    if (all.size < MIN_REPLIES) {
        val b = all.minBy { it.bound }
        return RoundResult(b, "single", 1, all.size, all.map { if (it === b) NtpFate.KEPT else NtpFate.REJECTED_THIN_ROUND },
            widened = widened)
    }
    val o = overlapRound(all)
    val pool = if (o != null) all.indices.filter { o.agree[it] } else all.indices.toList()
    val fences = iqrFences(pool.map { all[it].off })
    val keep = all.indices.map { i ->
        when {
            o != null && !o.agree[i] -> NtpFate.REJECTED_BY_INTERSECTION
            fences != null && (all[i].off < fences.first || all[i].off > fences.second) -> NtpFate.REJECTED_BY_IQR
            else -> NtpFate.KEPT
        }
    }
    val kept = all.filterIndexed { i, _ -> keep[i] == NtpFate.KEPT }
    val off = meanOf(kept.map { it.off })
    val bound = if (o != null) max(max(off - o.lo, o.hi - off), MIN_BOUND_S) else max(meanOf(kept.map { it.bound }), MIN_BOUND_S)
    val s = RoundAnswer(meanOf(kept.map { it.t }), off, bound)
    return RoundResult(s, if (o != null) "intersection" else "mean", kept.size, all.size, keep, o,
        o?.agree?.count { it } ?: 0, fences, widened)
}

/**
 * One server's line in [NtpRoundSnapshot]. Offsets and interval edges are in ns relative to the round's final offset (0 = the
 * answer agrees with the result exactly); [offsetNs] is the server's own UTC − boot clock.
 */
class NtpServerRow(
    val host: String,
    val stratum: Int,
    val refId: String,
    val rttNs: Long,
    val offsetNs: Long,        // UTC − boot clock from this answer
    val offRelNs: Double,      // this answer's offset minus the round's offset
    val boundNs: Double,       // its own bound: RTT/2 + root distance
    val widenedNs: Double,     // bound widened by 50 ppm drift over its distance from the round's mean time
    val loRelNs: Double,       // interval [offRel - widened, offRel + widened]
    val hiRelNs: Double,
    val fate: NtpFate,
)

/**
 * What became of one server asked in a round (hand-off 93 §7, BL-208). COUNTED: averaged into the round. OUTVOTED: it reached the round and was left out,
 * [NtpFate] says why. SPARE: a quicker server at the same place counted. TOO_SLOW: over the round-trip cap. NOT_STRATUM_1: it answered, but isn't a primary
 * clock. SILENT: no answer, now or lately.
 */
enum class NtpOutcome { COUNTED, OUTVOTED, SPARE, TOO_SLOW, NOT_STRATUM_1, SILENT }

/** One server asked. [rttNs]: of the answer the outcome is about, -1 if none. [fresh]: that answer came in this round, not an earlier one of the last 20 min. [fate]: of one that reached the round. */
class NtpAsked(val host: String, val outcome: NtpOutcome, val rttNs: Long, val fresh: Boolean, val fate: NtpFate? = null)

/**
 * One outcome for every server [asked], in that order. [reached]: the fate and round trip of those in the round; [spare] and [slow]: round trips of those
 * dropped before it; [other]: round trips of those that answered without being stratum 1; [fresh]: those with a good answer in this round.
 */
fun askedOutcomes(asked: List<String>, reached: Map<String, Pair<NtpFate, Long>>, spare: Map<String, Long>, slow: Map<String, Long>, other: Map<String, Long>, fresh: Set<String>): List<NtpAsked> =
    asked.distinct().map { h ->
        val r = reached[h]
        when {
            r != null -> NtpAsked(h, if (r.first == NtpFate.KEPT) NtpOutcome.COUNTED else NtpOutcome.OUTVOTED, r.second, h in fresh, r.first)
            h in spare -> NtpAsked(h, NtpOutcome.SPARE, spare.getValue(h), h in fresh)
            h in slow -> NtpAsked(h, NtpOutcome.TOO_SLOW, slow.getValue(h), h in fresh)
            h in other -> NtpAsked(h, NtpOutcome.NOT_STRATUM_1, other.getValue(h), true)
            else -> NtpAsked(h, NtpOutcome.SILENT, -1, false)
        }
    }

/**
 * The last good NTP round, whole, for the clock explainer sheet. Immutable: NtpClient makes a new one per round and swaps the
 * reference (NtpClient.lastSnapshot), so a reader never sees half of one. Relative fields are ns from [offsetNs]; NaN when absent.
 */
class NtpRoundSnapshot(
    val seq: Int,
    val wallMs: Long,          // when the round finished, wall clock, for display only
    val midBootNs: Long,       // boot-clock time the round's offset applies at
    val method: String,        // "intersection", "mean" (no majority) or "single" (under four answers)
    val asked: Int,
    val answered: Int,         // fresh stratum 1 answers this round
    val servers: List<NtpServerRow>,   // every candidate after each server's clock filter, nearest (lowest RTT) first
    val majority: Boolean,     // a Marzullo majority overlap was found
    val overlapLoRelNs: Double,
    val overlapHiRelNs: Double,
    val agreeing: Int,         // answers touching the overlap (n of [of]); 0 without a majority
    val iqrLoRelNs: Double,    // IQR fences used in step 3
    val iqrHiRelNs: Double,
    val used: Int,             // answers averaged into the result
    val of: Int,
    val offsetNs: Long,        // the round's UTC − boot clock
    val boundNs: Double,
    val hosts: List<NtpAsked> = emptyList(),   // every server asked, each with one outcome
)
