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

/** Answers whose offset is inside the interquartile range (kept = true). Needs at least [MIN_REPLIES]; else everything is kept. */
fun iqrKeep(samples: List<RoundAnswer>): BooleanArray {
    if (samples.size < MIN_REPLIES) return BooleanArray(samples.size) { true }
    val sorted = samples.map { it.off }.sorted()
    val q1 = quantile(sorted, 0.25)
    val q3 = quantile(sorted, 0.75)
    return BooleanArray(samples.size) { samples[it].off in q1..q3 }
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

/** A round's outcome: the sample, how it was made, and each input's fate. */
class RoundResult(val sample: RoundAnswer, val method: String, val used: Int, val of: Int, val fate: List<String>)

/**
 * Reject answers outside the interquartile range, then intersect the survivors. No majority: the mean of the survivors.
 * Fewer than four answers cannot form a majority: the single narrowest answer stands in so a first fix is still possible.
 */
fun decideRound(all: List<RoundAnswer>): RoundResult? {
    if (all.isEmpty()) return null
    if (all.size < MIN_REPLIES) {
        val b = all.minBy { it.bound }
        return RoundResult(b, "single", 1, all.size, all.map { if (it === b) "kept: narrowest of a thin round" else "rejected: thin round" })
    }
    // As the web page (ensemble.ts): intersect every answer; the interquartile mean is only the fallback when no majority overlaps.
    val o = overlapRound(all)
    if (o != null) {
        val s = RoundAnswer(o.t, (o.lo + o.hi) / 2, max((o.hi - o.lo) / 2, MIN_BOUND_S))
        val fate = all.indices.map { if (o.agree[it]) "kept: in the overlap" else "rejected: outside the overlap" }
        return RoundResult(s, "intersection", o.agree.count { it }, all.size, fate)
    }
    val keep = iqrKeep(all)
    val surv = all.filterIndexed { i, _ -> keep[i] }
    val m = combineRound(surv) ?: surv.minBy { it.bound }
    val fate = all.indices.map { if (keep[it]) "kept: interquartile mean (no majority)" else "rejected: outside interquartile range" }
    return RoundResult(m, "mean", surv.size, all.size, fate)
}
