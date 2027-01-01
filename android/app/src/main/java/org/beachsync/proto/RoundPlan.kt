package org.beachsync.proto

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/*
 * "How the clock is set" as a whole screen (user, 31 Dec 2026): one round of questions to the time servers, and Marzullo's rule as a picture. Every answer is a line, as long as the time it allows;
 * under them, how many of the answers agree at each moment; the time is where most do. What it says and where things stand is here, tested in simtest; ui/RoundTile.kt draws it.
 * It only shows the round that was decided (NtpRound.kt). All times here are in ms from the time Brocast uses.
 */

/** One answer. [from] to [to]: the time it allows; [at]: its own reading. [gps]: this phone's satellites, which are beside the vote. */
class RoundLine(val name: String, val from: Double, val to: Double, val at: Double, val kept: Boolean, val gps: Boolean) {
    fun holds(ms: Double) = ms in from..to
}

/** [lines]: those drawn, of [answers] in the round. [axis]: the picture goes from minus this to this. [steps]: from each moment on, how many agree. [band]: where the overlap is, null without one. */
class RoundPicture(val lines: List<RoundLine>, val servers: Int, val answers: Int, val axis: Double, val steps: List<Pair<Double, Int>>, val most: Int, val band: Pair<Double, Double>?, private val ranges: List<Pair<Double, Double>>) {
    /** How many answers allow the moment [ms]. Ranges are closed, so where one ends and another begins both count. */
    fun agree(ms: Double) = ranges.count { ms >= it.first && ms <= it.second }
    /** Across the picture, 0 to 1. */
    fun x(ms: Double) = (0.5 + 0.5 * ms / axis).toFloat()
    fun ms(x: Float) = (x.coerceIn(0f, 1f) - 0.5) * 2 * axis
}

object RoundPlan {
    const val NAME = "How the clock is set"
    const val WHAT = "Every time server's answer, and where they overlap"
    const val AXIS = "Milliseconds from the time Brocast uses"
    const val AGREE = "How many answers agree, moment by moment"
    const val OVERLAP = "where most overlap"
    const val STEPS = "Step by step"

    private val NICE = doubleArrayOf(1.0, 2.0, 5.0, 10.0, 20.0, 30.0, 40.0, 50.0, 60.0, 80.0, 100.0, 150.0, 200.0, 300.0, 400.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0)

    /** A saved Full screen arrangement with the tile added, by its stored name: right after Internet time, or at the end without it. */
    fun withTile(list: List<String>): List<String> {
        if ("ROUND" in list) return list
        val at = list.indexOf("PLACES").let { if (it < 0) list.size else it + 1 }
        return list.take(at) + "ROUND" + list.drop(at)
    }

    /**
     * The picture of [r] with room for [rows] lines. The answers that count come first, narrowest first, since those make the overlap; up to a third of the lines go to those left out, so that it
     * shows what the rule threw away. [gps]: the satellites' time and its ±, in ms from Brocast's, if there is one.
     */
    fun picture(r: NtpRoundSnapshot, rows: Int, gps: Pair<Double, Double>? = null): RoundPicture {
        val room = (rows - if (gps != null) 1 else 0).coerceAtLeast(2)
        val (kept, out) = r.servers.sortedBy { it.widenedNs }.partition { it.fate == NtpFate.KEPT }
        val outs = minOf(out.size, max(room / 3, room - kept.size))
        val some = kept.take(room - outs) + out.take(outs)
        fun line(s: NtpServerRow) = RoundLine(serverLabel(s.host) + when (s.fate) {
            NtpFate.KEPT -> ""; NtpFate.REJECTED_BY_INTERSECTION -> ", misses the overlap"; NtpFate.REJECTED_BY_IQR -> ", odd one out"; NtpFate.REJECTED_THIN_ROUND -> ", not used"
        }, s.loRelNs / 1e6, s.hiRelNs / 1e6, s.offRelNs / 1e6, s.fate == NtpFate.KEPT, false)
        val lines = listOfNotNull(gps?.let { RoundLine("Satellites, a check beside the vote", it.first - it.second, it.first + it.second, it.first, true, true) }) + some.map(::line)
        val band = if (r.majority && !r.overlapLoRelNs.isNaN() && !r.overlapHiRelNs.isNaN()) r.overlapLoRelNs / 1e6 to r.overlapHiRelNs / 1e6 else null
        // As wide as the lines that count; one that misses them all may hang over the edge.
        var need = max(r.boundNs / 1e6, 0.5)
        for (l in lines) if (l.kept && !l.gps) need = max(need, max(abs(l.from), abs(l.to)))
        if (band != null) need = max(need, max(abs(band.first), abs(band.second)))
        val axis = NICE.firstOrNull { it >= need * 1.05 } ?: NICE.last()
        val ranges = r.servers.map { it.loRelNs / 1e6 to it.hiRelNs / 1e6 }
        val steps = steps(ranges)
        return RoundPicture(lines, some.size, r.servers.size, axis, steps, steps.maxOfOrNull { it.second } ?: 0, band, ranges)
    }

    /** Marzullo's count: go through every range's ends in order, one more where a range opens, one less where it closes. */
    fun steps(ranges: List<Pair<Double, Double>>): List<Pair<Double, Int>> {
        val ends = ranges.flatMap { listOf(it.first to 1, it.second to -1) }.sortedWith(compareBy({ it.first }, { -it.second }))
        val out = ArrayList<Pair<Double, Int>>(); var n = 0
        for ((at, d) in ends) { n += d; out.add(at to n) }
        return out
    }

    /** "+3.2", "−12", "0". */
    fun signed(ms: Double): String {
        val a = abs(ms); val s = if (a >= 10) "%.0f".format(Locale.ROOT, a) else "%.1f".format(Locale.ROOT, a).removeSuffix(".0")
        return if (s == "0") "0" else (if (ms < 0) "−" else "+") + s
    }

    /** Under the ±: how the round was decided. */
    fun under(method: String, agreeing: Int, used: Int, of: Int, age: String): String = when (method) {
        "intersection" -> "$agreeing of $of time servers overlap"
        "single" -> "only $of answered, so the narrowest answer counts"
        else -> "too few overlap, so the middle $used of $of are averaged"
    } + ", asked $age"

    /** Over the lines. */
    fun over(p: RoundPicture) = "Each line is one server: the true time is somewhere along it. " + if (p.servers < p.answers) "${p.servers} of ${p.answers} drawn." else "All ${p.answers} drawn."

    /** At the foot: the rule in one breath, or what's under the finger. */
    fun foot(p: RoundPicture?, at: Double?): String = when {
        p == null -> ""
        at != null -> "At ${signed(at)} ms, ${p.agree(at)} of ${p.answers} answers agree" + (if (p.band != null && at >= p.band.first && at <= p.band.second) ": this is in the overlap." else ".") + " Tap the picture to let go."
        p.band != null -> "One server can be wrong, most can’t. So Brocast looks for the stretch where most lines overlap, and averages the middle ones of those. Draw a finger across to count them."
        else -> "No stretch is shared by most of the answers this time. The next round looks for one again. Draw a finger across to count them."
    }

    fun talk(answer: String, under: String) = "$NAME. ${answer.replace("±", "within ").replace(" ms", " milliseconds")}, $under."
}
