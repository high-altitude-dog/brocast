package org.beachsync.proto

import java.nio.ByteBuffer
import kotlin.math.hypot

/*
 * "Party here" (user, 26 Dec 2026; Test features): the people with Brocast who are in the same place, on one beach or in one square. This is its rules
 * and its messages, in plain Kotlin; Party.kt runs it, ui/PartyHere.kt draws it.
 *
 * Who's here: a phone on the same Wi-Fi that has joined (engine/room.js carries the messages, and no further than that). A phone that did a speaker test
 * with this one was heard by its mic, so it's certainly here; one that's only on the same Wi-Fi may be a few rooms away, and the screens say which.
 * No message holds a name, a key or a place: the derived nym comes from the key the connection proved.
 */

enum class PartyOut(val words: String) { SPEAKER("phone speaker"), HEADPHONES("headphones"), PORTABLE("portable speaker"), CAR("car audio") }

/**
 * What a phone says of itself every [PartyWire.EVERY_MS]. [joined] false: goodbye. [clockMs]: the ± of its time; [delayMs]: the ± of its output's measured
 * delay; NaN if it has none. [test]: the last speaker test it finished, 0 for none. [port]: where it answers what time it makes it (PeerTime), 0 for nowhere.
 */
class PartyCard(val model: String, val joined: Boolean, val playing: Boolean, val out: PartyOut, val clockMs: Double, val delayMs: Double, val test: Int, val port: Int = 0) {
    /** How far from flowtime its sound can be. NaN: not known. */
    val withinMs get() = hypot(clockMs, delayMs)
    val measured get() = !delayMs.isNaN()
}

object PartyWire {
    const val EVERY_MS = 2_000L
    /** Four messages missed: gone. */
    const val STALE_MS = 9_000L
    private const val MAGIC = 0x42505254   // "BPRT"
    private const val VERSION: Byte = 2
    private const val NAME = 40

    private fun clean(s: String) = s.filter { it in ' '..'~' }.take(NAME).trim().ifEmpty { "A phone" }

    fun pack(c: PartyCard): ByteArray {
        val name = clean(c.model).toByteArray()
        return ByteBuffer.allocate(22 + name.size).putInt(MAGIC).put(VERSION).put(((if (c.joined) 1 else 0) or (if (c.playing) 2 else 0)).toByte()).put(c.out.ordinal.toByte())
            .putFloat(c.clockMs.toFloat()).putFloat(c.delayMs.toFloat()).putInt(c.test).putShort(c.port.toShort()).put(name.size.toByte()).put(name).array()
    }

    /** Null for anything else that comes the same way, and for nonsense. */
    fun read(b: ByteArray): PartyCard? = try {
        val p = ByteBuffer.wrap(b)
        if (b.size > 22 + NAME || p.getInt() != MAGIC || p.get() != VERSION) null else {
            val f = p.get().toInt(); val out = PartyOut.entries[p.get().toInt()]
            fun ms() = p.getFloat().toDouble().let { if (it.isFinite() && it >= 0 && it < 10_000) it else Double.NaN }
            val clock = ms(); val delay = ms(); val test = p.getInt(); val port = p.getShort().toInt() and 0xffff
            val name = ByteArray(p.get().toInt().also { require(it in 1..NAME) }).also { p.get(it) }
            PartyCard(clean(String(name)), f and 1 != 0, f and 2 != 0, out, clock, delay, test, port)
        }
    } catch (_: RuntimeException) { null }
}

/** Another phone's flowtime less this one's, measured over the Wi-Fi: [ms] ± [pmMs], when both claimed to be right to [mineMs] and [theirsMs]. */
class PartyGap(val ms: Double, val pmMs: Double, val mineMs: Double, val theirsMs: Double, val atMs: Long, val count: Int)

/** Takes in questions and answers. No message arrives before it's sent, so each gives a limit on either side, and the narrowest pair is the answer. In ns of flowtime. */
class GapLimits {
    private var lo = Double.NEGATIVE_INFINITY; private var hi = Double.POSITIVE_INFINITY; private var err = 0.0; private var n = 0

    /** Asked when this phone made it [mine1]; heard there at [theirs2] and answered at [theirs3], by its flowtime; back here at [mine4]. */
    fun add(mine1: Long, theirs2: Long, theirs3: Long, mine4: Long, theirErrMs: Double) {
        if (mine4 <= mine1 || theirs3 < theirs2 || !(theirErrMs >= 0) || (mine4 - mine1) - (theirs3 - theirs2) !in 0..200_000_000L) return
        lo = maxOf(lo, (theirs3 - mine4).toDouble()); hi = minOf(hi, (theirs2 - mine1).toDouble()); err = theirErrMs; n++
    }

    /** Null with fewer than 4, or if they contradict each other (one of the clocks was moved meanwhile). */
    fun gap(nowMs: Long, mineErrMs: Double): PartyGap? = if (n < 4 || hi < lo) null else PartyGap((lo + hi) / 2e6, (hi - lo) / 2e6, mineErrMs, err, nowMs, n)
}

/** [key]: the public key its connection proved, only to tell phones apart. [host]: its address on this Wi-Fi. */
class PartyGuest(val key: String, val nym: String?, val card: PartyCard, val seenMs: Long, val host: String = "", val gap: PartyGap? = null)

/** Who's here, in the order they came. For one thread at a time. */
class PartyList {
    private val all = LinkedHashMap<String, PartyGuest>()

    fun take(key: String, nym: String?, card: PartyCard, nowMs: Long, host: String = "") {
        if (!card.joined) { all.remove(key); return }
        if (key !in all && all.size >= MOST) { drop(nowMs); if (all.size >= MOST) return }
        all[key] = PartyGuest(key, nym, card, nowMs, host, all[key]?.gap)
    }

    fun measured(key: String, gap: PartyGap) { all[key]?.let { all[key] = PartyGuest(it.key, it.nym, it.card, it.seenMs, it.host, gap) } }

    /** Whose clock to compare next: the one waiting longest, once it's been [every] ms. */
    fun next(nowMs: Long, every: Long): PartyGuest? = here(nowMs).filter { it.card.port > 0 && it.host.isNotEmpty() && nowMs - (it.gap?.atMs ?: 0L) >= every }.minByOrNull { it.gap?.atMs ?: 0L }

    fun here(nowMs: Long): List<PartyGuest> { drop(nowMs); return all.values.toList() }
    private fun drop(nowMs: Long) { all.values.removeAll { nowMs - it.seenMs !in 0..PartyWire.STALE_MS } }

    companion object { const val MOST = 100 }
}

/**
 * The furthest apart that any two sounds here can be, from clocks compared with each other: a gap that's been measured counts as it is, and the rest is what isn't
 * known. NaN until every guest has been measured both ways. Mostly far less than what the clocks claim, as phones in one place needn't know the true time to agree.
 */
fun partySpreadMs(mine: PartyCard?, guests: List<PartyGuest>): Double {
    if (mine == null || !mine.measured || guests.isEmpty() || guests.any { it.gap == null || !it.card.measured }) return Double.NaN
    val at = guests.map { it.gap!!.ms } + 0.0
    val d = (guests.map { it.card.delayMs } + mine.delayMs).sortedDescending()
    return at.max() - at.min() + guests.maxOf { it.gap!!.pmMs } + hypot(d[0], d[1])
}

/** A clock that can't be right. [who]: the guest's place in the list, -1 for this phone, null if there's no telling which. [offMs]: ahead of the others. */
class OddClock(val who: Int?, val offMs: Double)

/**
 * Whether the clocks here can all be right at once, each within its own ±. If most agree and one doesn't, that's the one to doubt: on 26 Dec 2026 the Pixel's satellites
 * had been 27 ms ahead for two days, claiming ±0.2. Two phones that disagree can't tell which of them it is. This only tells the listener; it moves no clock.
 */
fun oddClock(guests: List<PartyGuest>): OddClock? {
    val g = guests.withIndex().filter { it.value.gap != null }
    if (g.isEmpty()) return null
    // Where the true time can be, against this phone's clock, by each phone's word: first this one's.
    class Span(val who: Int, val mid: Double, val half: Double) { val lo = mid - half; val hi = mid + half }
    val spans = listOf(Span(-1, 0.0, g.maxOf { it.value.gap!!.mineMs })) + g.map { (i, x) -> val p = x.gap!!; Span(i, p.ms, p.pmMs + p.theirsMs) }
    val best = spans.map { it.lo }.maxByOrNull { x -> spans.count { x >= it.lo && x <= it.hi } }!!
    val (agree, not) = spans.partition { best >= it.lo && best <= it.hi }
    if (not.isEmpty()) return null
    if (agree.size < 2 || agree.size <= not.size) return OddClock(null, spans.maxOf { it.mid } - spans.minOf { it.mid })
    val odd = not.maxByOrNull { kotlin.math.abs(it.mid - best) }!!
    return OddClock(odd.who, odd.mid - agree.minByOrNull { it.half }!!.mid)
}

/** The furthest apart that any two of these phones' sounds can be, in ms, by what each claims, from those that know; NaN with fewer than two. */
fun partyWithinMs(cards: List<PartyCard>): Double {
    val w = cards.map { it.withinMs }.filter { !it.isNaN() }.sortedDescending()
    return if (w.size < 2) Double.NaN else hypot(w[0], w[1])
}

class PartyFace(val chip: String, val headline: String, val detail: String)

private fun phones(n: Int) = if (n == 1) "1 phone" else "$n phones"

/** The tile's words. [near]: other phones on this Wi-Fi with Brocast open, joined or not. */
fun partyFace(joined: Boolean, mine: PartyCard?, guests: List<PartyGuest>, near: Int): PartyFace {
    val others = guests.size
    if (!joined) return when {
        others > 0 -> PartyFace("$others HERE", if (others == 1) "Someone here has a party on" else "A party of $others is on here", "Tap to join them")
        near > 0 -> PartyFace("$near NEARBY", "${phones(near)} on this Wi-Fi", "Start a party with the people around you")
        else -> PartyFace("NOBODY YET", "Nobody else here yet", "Phones with Brocast open on this Wi-Fi show up here")
    }
    if (others == 0) return PartyFace("WAITING", "You're the first here", if (near > 0) "${phones(near)} on this Wi-Fi can join" else "Others with Brocast open on this Wi-Fi can join")
    val cards = listOfNotNull(mine) + guests.map { it.card }
    val n = others + 1; val on = cards.count { it.playing }
    val headline = when { on == 0 -> "$n here, nobody playing yet"; on < n -> "$on of $n playing"; n == 2 -> "Both playing"; else -> "All $n playing" }
    val unknown = cards.count { !it.measured }; val within = partyWithinMs(cards); val spread = partySpreadMs(mine, guests)
    val detail = when {
        unknown > 0 -> if (unknown == n) "None of the speakers is measured yet" else "$unknown of $n not measured yet"
        !spread.isNaN() && spread < within -> "Within ${fmtMicros(spread)} of each other"
        within.isNaN() -> "Getting the time"
        else -> "In step to ±" + fmtMicros(within)
    }
    return PartyFace("$n HERE", headline, detail)
}

/** One phone's line on time: against this phone's clock once that's been measured, else what it says itself. */
fun guestWords(c: PartyCard, gap: PartyGap?, you: Boolean = false): String {
    val time = when {
        gap != null -> if (kotlin.math.abs(gap.ms) < 0.0005) "clock level with yours" else "clock ${fmtMicros(kotlin.math.abs(gap.ms))} ${if (gap.ms > 0) "ahead of" else "behind"} yours, ±${fmtMicros(gap.pmMs)}"
        c.clockMs.isNaN() -> "getting the time"
        else -> (if (you) "true time to ±" else "says it's within ±") + fmtMicros(c.clockMs)
    }
    return if (c.measured) time else "$time · speaker not measured"
}

/** Whether this phone's mic, or that one's, heard the other: they finished the same speaker test. */
fun heardHere(mine: Int, theirs: PartyCard) = mine != 0 && theirs.test == mine

/** Where [n] people stand in a circle seen from above, the first nearest you: x and y from -1 to 1. */
fun partyPlaces(n: Int): List<Pair<Float, Float>> = List(n) { i ->
    val a = Math.PI / 2 + 2 * Math.PI * i / maxOf(1, n)
    Math.cos(a).toFloat() to Math.sin(a).toFloat()
}
