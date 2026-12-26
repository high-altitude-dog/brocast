package org.beachsync.proto

import kotlin.math.abs

/**
 * Whose time to borrow (BL-198). The first neighbour that answered used to be believed, so one phone with a wrong clock, or a hostile one, set
 * the time for every phone around it that had none. Now each question is put to every neighbour, and with three or more the middle one's time is
 * taken: a wrong one can't be in the middle unless it's as good as right. In plain Kotlin, tested in simtest.
 *
 *  - Three or more: the middle offset. Among the neighbours whose own error bound reaches it, the one with the smallest bound is used, so a
 *    close, precise neighbour isn't passed over for a vaguer one that happens to be in the middle.
 *  - Two that agree: the more precise. Two that don't: the one nearer the phone's own clock, which is no use for timing but settles which is wild.
 *  - One: that one. There is nothing to check it against, and the screens say so.
 *
 * Time already borrowed isn't dropped for a neighbour that contradicts it unless at least as many stand behind the new one. One address is one
 * vote: a phone with several addresses has several, so this stops a mistake or one hostile phone, not a determined group.
 */
class PeerVote(private val keepNs: Long = HEARD_NS, private val fitter: NtpFitter = NtpFitter(FIT_NS)) {
    /** One neighbour's timed samples from one exchange. [who] is its address, [nym] its derived nym. */
    class Heard(val who: String, val nym: String?, val samples: List<NtpFitter.Sample>) {
        val best = samples.minBy { it.bound }
        internal var taken = false
        fun boundAt(boot: Long) = best.bound + NtpFitter.UNKNOWN_DRIFT * abs(boot - best.boot)
    }

    /** The neighbour chosen, how many were heard, and how many of them agree with it (itself included). */
    class Pick(val from: Heard, val of: Int, val agree: Int)

    private val heard = LinkedHashMap<String, Heard>()
    private var basis = 0          // how many agreed on the time in use
    private var basisBoot = 0L
    var fit: ClockFit? = null
        private set

    fun clear() { heard.clear(); fitter.clear(); fit = null; basis = 0 }

    fun hear(h: Heard) { heard[h.who] = h }

    /** The choice among everyone heard lately, or null if nobody was. [wallOff]: the phone's own clock minus its boot clock, in ns. */
    fun pick(boot: Long, wallOff: Long): Pick? {
        heard.values.removeAll { boot - it.best.boot > keepNs }
        val all = heard.values.sortedBy { it.best.off }
        if (all.isEmpty()) return null
        val a = all[(all.size - 1) / 2]
        val b = all[all.size / 2]
        val mid = when {
            all.size == 2 && !agree(a, b, boot) -> if (abs(a.best.off - wallOff) <= abs(b.best.off - wallOff)) a else b
            else -> if (a.boundAt(boot) <= b.boundAt(boot)) a else b
        }
        val from = all.filter { it === mid || abs(it.best.off - mid.best.off) <= it.boundAt(boot) }.minBy { it.boundAt(boot) }
        return Pick(from, all.size, all.count { it === mid || agree(it, mid, boot) })
    }

    private fun agree(x: Heard, y: Heard, boot: Long) = abs(x.best.off - y.best.off) <= x.boundAt(boot) + y.boundAt(boot)

    /** Takes the pick's samples into the borrowed fit, and returns it; null if it contradicts time that more neighbours agreed on. */
    fun take(p: Pick): ClockFit? {
        if (p.from.taken) return fit   // chosen again on what it said before: nothing new to add
        val s = p.from.best
        fit?.let { f ->
            if (abs(f.utcAt(s.boot) - s.boot - s.off) > s.bound + f.errAt(s.boot)) {
                if (p.agree < basis && s.boot - basisBoot <= FIT_NS) return null
                fitter.clear()
                basis = 0
            }
        }
        if (p.agree >= basis || s.boot - basisBoot > FIT_NS) { basis = p.agree; basisBoot = s.boot }
        p.from.taken = true
        for (x in p.from.samples) fit = fitter.add(x)
        return fit
    }

    companion object {
        /** A neighbour's answer counts this long: a few of PeerTime's 16 s rounds. */
        const val HEARD_NS = 60_000_000_000L
        /** Samples kept in the fit, as for NTP's smaller window. */
        const val FIT_NS = 600_000_000_000L
    }
}
