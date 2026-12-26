package org.beachsync.proto

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToLong

/*
 * Flowtime adjudication (hand-off 96, BL-214): which source sets the time, why, and what would make it change. It describes what FlowTime has already
 * decided, and its look ahead runs the same rule on a copy: nothing here can change the time. Plain Kotlin, tested in simtest.
 */

/** One source as it is at a moment. [at]: boot ns it last answered. */
class Witness(val fit: ClockFit?, val live: Boolean, val at: Long)

class Bench(
    val boot: Long, val policy: Policy, val chosen: Source?, val mode: ClockMode?,
    val gps: Witness, val ntp: Witness, val peer: Witness,
    val vetoed: Boolean, val challenger: Source?, val challengerSince: Long,
    val satellitesOn: Boolean, val netUp: Boolean, val meshOn: Boolean,
    /** The phone that lends its time, and the ones on this Wi-Fi that could. */
    val lender: String?, val nearby: List<String>,
    /** Places the internet's time came from in its last round. */
    val places: Int?,
) {
    fun of(s: Source) = when (s) { Source.GPS -> gps; Source.NTP -> ntp; Source.PEER -> peer }
    /** The satellites' time isn't used because it can't be right together with the internet's. */
    val disagree get() = vetoed && policy == Policy.AUTO && gps.fit != null && ntp.fit != null
    fun asked(s: Source) = when (policy) { Policy.AUTO -> true; Policy.GPS_ONLY -> s == Source.GPS; Policy.NTP_ONLY -> s == Source.NTP; Policy.PEER_ONLY -> s == Source.PEER }
}

/** One row. [errNs] null: no line. [offNs]: how far its middle is from the time in use. [fill]: 0 to 1 of the ten seconds before it takes over. */
class CourtRow(
    val source: Source, val lead: Boolean, val answering: Boolean, val state: String, val errNs: Double?,
    val offNs: Double = 0.0, val fill: Float = 0f, val amber: Boolean = false, val ticks: Boolean = false,
)

/** The tile. [scaleNs]: a source this far off would have a line as wide as the tile. [ahead]: the look ahead can be used. */
class Court(val title: String, val under: String, val why: String, val rows: List<CourtRow>, val scaleNs: Double, val ahead: Boolean, val whatIf: Boolean)

const val AHEAD_NS = 6 * 3_600_000_000_000L
private const val STEP_NS = 10_000_000_000L
private const val AMBER_NS = 5e6
private const val OUT_NS = 100e6
private const val MIN_NS = 60_000_000_000L

/** Where the knob stands (0 to 1) and how far ahead that is: fine at first, coarse later. */
fun aheadAt(x: Float): Long = (AHEAD_NS * x.coerceIn(0f, 1f).toDouble().pow(2.2) / STEP_NS).roundToLong() * STEP_NS
fun knobAt(t: Long): Float = (t.toDouble() / AHEAD_NS).coerceIn(0.0, 1.0).pow(1 / 2.2).toFloat()

/** "±0.9 ms", "±31 ms", "±40 µs". */
fun pmWords(ns: Double): String = "±" + when {
    ns < 95_000 -> "${(ns / 1e3).roundToLong()} µs"
    ns < 9.95e6 -> "%.1f ms".format(Locale.ROOT, ns / 1e6)
    ns < 999.5e6 -> "${(ns / 1e6).roundToLong()} ms"
    else -> "%.1f s".format(Locale.ROOT, ns / 1e9)
}

/** "22 min", "1 h 40 min", "20 s". */
fun spanWords(ns: Long): String {
    val s = max(0L, ns) / 1_000_000_000L; val m = s / 60
    return when { s < 60 -> "$s s"; m < 60 -> "$m min"; m < 48 * 60 -> "${m / 60} h" + if (m % 60 > 0 && m < 600) " ${m % 60} min" else ""; else -> "${m / 1440} days" }
}

private fun ago(ns: Long) = if (ns < MIN_NS) "just now" else spanWords(ns) + " ago"

/** Who would set the time [t] from now, since when (null: since before now), and both lines then. */
class Ahead(val leader: Source, val changedAt: Long?, val gpsErr: Double?, val ntpErr: Double?) { fun err(s: Source) = if (s == Source.GPS) gpsErr else ntpErr }

/** A source's ± [t] from now: growing if it's quiet, as it is now if it goes on answering. */
private fun errThen(b: Bench, s: Source, quiet: Set<Source>, t: Long): Double? {
    val w = b.of(s); val f = w.fit ?: return null
    if (!b.asked(s)) return null
    return f.errAt(b.boot + if (s in quiet || !w.live) t else 0L)
}

/** [FlowTime.reselect]'s rule for two sources of the phone's own, in steps of 10 s: a fifth shorter, for 10 s. Null without a source to start from. */
fun lookAhead(b: Bench, quiet: Set<Source>, t: Long): Ahead? {
    var lead = b.chosen?.takeIf { it != Source.PEER && errThen(b, it, quiet, 0) != null } ?: return null
    var changed: Long? = null; var since = -1L; var k = 0L
    while (k <= t) {
        val other = if (lead == Source.GPS) Source.NTP else Source.GPS
        val mine = errThen(b, lead, quiet, k)!!; val theirs = errThen(b, other, quiet, k)
        if (theirs != null && theirs < 0.8 * mine) {
            if (since < 0) since = k else if (k - since >= STEP_NS) { lead = other; changed = k; since = -1 }
        } else since = -1
        k += STEP_NS
    }
    return Ahead(lead, changed, errThen(b, Source.GPS, quiet, t), errThen(b, Source.NTP, quiet, t))
}

private fun name(s: Source, b: Bench) = when (s) { Source.GPS -> "Satellites"; Source.NTP -> "Internet"; Source.PEER -> b.lender ?: "A phone nearby" }
/** As in a sentence: "satellites", "the internet". */
private fun said(s: Source) = when (s) { Source.GPS -> "satellites"; Source.NTP -> "the internet"; Source.PEER -> "a phone nearby" }
private fun String.cap() = replaceFirstChar { it.uppercase() }

/** The tile now ([t] 0 and nothing in [quiet]) or as it would be. */
fun court(b: Bench, quiet: Set<Source> = emptySet(), t: Long = 0): Court {
    val can = b.policy != Policy.PEER_ONLY && b.chosen != null && b.chosen != Source.PEER && !b.disagree && b.of(b.chosen).fit != null
    val what = can && (t > 0 || quiet.isNotEmpty())
    val then = if (what) lookAhead(b, quiet, t) else null
    if (then != null) return courtAhead(b, quiet, t, then)
    val lead = b.chosen?.takeIf { b.of(it).fit != null }
    val err = lead?.let { b.of(it).fit!!.errAt(b.boot) }
    val rival = b.challenger?.takeIf { !b.disagree && b.of(it).fit != null }
    val left = ceil(TAKE_OVER_S - (b.boot - b.challengerSince) / 1e9).toInt().coerceIn(1, TAKE_OVER_S.toInt())
    val held = b.mode == ClockMode.HOLD
    val rows = Source.entries.map { rowNow(it, b, lead, rival) }
    val plural = lead == Source.GPS
    val (under, why) = when {
        lead == null -> "The music waits for the time." to "Go near a window for satellites, or join Wi-Fi. Either one is enough."
        b.policy != Policy.AUTO -> "the only one asked, by your choice" to ""
        b.disagree -> "Satellites disagree, so they sit out" to
            "They can’t both be right. The internet’s time comes from ${if ((b.places ?: 0) > 1) "${b.places} places" else "many places"}, so satellites sit out until the two agree for 10 seconds."
        rival != null -> (if (rival == Source.GPS) "Satellites take over in $left s" else "Internet takes over in $left s") to when {
            rival == Source.NTP -> "The internet’s line is a fifth shorter now. It takes over if it stays that way."
            b.gps.fit!!.errAt(b.boot) < 0.5 * err!! -> "Satellites just answered, and their line is much shorter. They take over if it stays that way."
            else -> "The satellites’ line is a fifth shorter now. They take over if it stays that way."
        }
        held -> "from memory, to within ${pmWords(err!!)}" to when {
            lead == Source.GPS && b.ntp.live && b.ntp.fit != null -> "Satellites are quiet, so the phone counts on from the best time they gave. The internet takes over when its line is a fifth shorter."
            lead == Source.NTP && b.gps.live && b.gps.fit != null -> "The internet is quiet, so the phone counts on from the best time it gave. Satellites take over when their line is a fifth shorter."
            else -> "Nothing is answering, so the phone counts on by itself from the best time it had. The line grows until something answers."
        }
        lead == Source.PEER -> "lends its time, to within ${pmWords(err!!)}" to "This phone has no time of its own yet, so it borrows. It stops the moment satellites or the internet answer."
        else -> "${if (plural) "set" else "sets"} the time, to within ${pmWords(err!!)}" to "The shortest line wins. To take over, another has to be a fifth shorter for 10 seconds."
    }
    val off = rows.maxOf { if (it.offNs != 0.0) abs(it.offNs) + (it.errNs ?: 0.0) else 0.0 }
    val scale = max(1.1 * rows.maxOf { it.errNs ?: 0.0 }, 1.08 * off)
    return Court(lead?.let { name(it, b) } ?: "Nobody yet", under, why, rows, max(scale, 1.0), can && rival == null, false)
}

private fun rowNow(s: Source, b: Bench, lead: Source?, rival: Source?): CourtRow {
    val w = b.of(s); val mine = s == lead
    if (s == Source.PEER) {
        if (mine) return CourtRow(s, true, w.live, if (w.live) "heard now" else ago(b.boot - w.at), w.fit!!.errAt(b.boot), amber = w.fit.errAt(b.boot) > AMBER_NS, ticks = b.policy == Policy.AUTO)
        return nearbyRow(b)
    }
    val fit = w.fit?.takeIf { b.asked(s) }
    val err = fit?.errAt(b.boot)
    val out = s == Source.GPS && b.disagree
    val apart = if (out) (b.gps.fit!!.utcAt(b.boot) - b.ntp.fit!!.utcAt(b.boot)).toDouble() else 0.0
    val age = b.boot - w.at
    val state = when {
        !b.asked(s) -> "not asked"
        out -> "${pmWords(abs(apart)).drop(1)} away"
        s == rival -> "a fifth shorter"
        fit != null && w.live -> if (s == Source.GPS) "heard now" else ago(age)
        s == Source.GPS && !b.satellitesOn -> if (fit != null) "off · ${ago(age)}" else "off"
        fit != null -> ago(age)
        s == Source.NTP && !b.netUp -> "no network"
        else -> "searching"
    }
    val fill = if (s == rival) ((b.boot - b.challengerSince) / 1e10).toFloat().coerceIn(0f, 1f) else 0f
    return CourtRow(s, mine, w.live && fit != null, state, err, apart, fill, err != null && (out || mine && err > AMBER_NS), mine && !b.disagree && b.policy == Policy.AUTO)
}

private fun nearbyRow(b: Bench): CourtRow {
    val own = b.chosen != null && b.chosen != Source.PEER
    val n = b.nearby.size; val who = if (n == 1) b.nearby[0] else "$n phones"
    return CourtRow(Source.PEER, false, n > 0 && own && b.policy == Policy.AUTO, when {
        !b.asked(Source.PEER) -> "not asked"
        !b.meshOn -> "not connected"
        n > 0 && own -> "spare · $who"
        n > 0 -> "asking $who"
        else -> "searching"
    }, null)
}

private fun courtAhead(b: Bench, quiet: Set<Source>, t: Long, a: Ahead): Court {
    val now = b.chosen!!; val err = a.err(a.leader)!!
    val rows = listOf(Source.GPS, Source.NTP).map { s ->
        val w = b.of(s); val e = a.err(s); val silent = s in quiet || !w.live; val r = rowNow(s, b, now, null); val lead = s == a.leader
        CourtRow(s, lead, e != null && !silent, when {
            e == null || !silent -> r.state
            t == 0L && w.live -> "silenced"
            else -> "quiet for ${spanWords(t + if (w.live) 0 else b.boot - w.at)}"
        }, e, amber = lead && e!! > AMBER_NS, ticks = lead && b.policy == Policy.AUTO)
    } + nearbyRow(b).let { if (Source.PEER in quiet) CourtRow(Source.PEER, false, false, "silenced", null) else it }
    // What each silenced source's own sentence turns on: is there another that still answers, and when would it take over?
    val other = if (now == Source.GPS) Source.NTP else Source.GPS
    val spare = b.of(other).fit != null && b.asked(other)
    val bothQuiet = (now in quiet || !b.of(now).live) && spare && (other in quiet || !b.of(other).live)
    val change = a.changedAt
    val under = (if (a.leader == now && change == null) "would still lead" + (if (t > 0) " after ${spanWords(t)}" else "") else "would set the time after ${spanWords(change!!)}") + ", ${pmWords(err)}"
    val their = if (now == Source.GPS) "their" else "its"; val they = if (now == Source.GPS) "they" else "it"
    val why = when {
        err > OUT_NS -> "Past ±100 ms the phone is too far out to stay in step. A window or Wi-Fi puts it right in seconds."
        bothQuiet -> "With nothing answering, the phone counts on from the best time it had." + run {
            val g = b.gps.fit!!.growth; val n = b.ntp.fit!!.growth
            if (abs(g - n) <= 0.1 * max(g, n)) " Both lines grow at the same pace." else ""
        }
        now in quiet && change != null && a.leader == other -> "The ${if (now == Source.GPS) "satellites’" else "internet’s"} line grew while $they ${if (now == Source.GPS) "were" else "was"} quiet. " +
            "After ${spanWords(change)} ${if (other == Source.NTP) "the internet’s was a fifth shorter, so it took over." else "the satellites’ was a fifth shorter, so they took over."}"
        now in quiet -> "If ${said(now)} went quiet, $their line would grow a little every second. " + when (val at = if (spare) lookAhead(b, quiet, AHEAD_NS)?.changedAt else null) {
            null -> if (spare) "${said(other).cap()} wouldn’t take over within 6 hours." else "Nothing else has the time yet, so ${if (now == Source.GPS) "satellites" else "it"} would still set it."
            else -> "${said(other).cap()} would take over after ${spanWords(at)}."
        }
        !b.of(now).live -> "${said(now).cap()} ${if (now == Source.GPS) "are" else "is"} quiet already, so $their line grows a little every second."
        other in quiet -> if (other == Source.NTP) "Satellites don’t need the internet, so nothing changes." else "The internet sets the time without satellites, so nothing changes."
        Source.PEER in quiet -> "Nearby phones are only asked while this phone has no time of its own, so nothing changes."
        else -> "While they keep answering, their lines stay about as long as they are. Tap one to see it go quiet."
    }
    return Court(name(a.leader, b), under, why, rows, max(1.1 * rows.maxOf { it.errNs ?: 0.0 }, 1.0), true, true)
}

/** "after 22 minutes", for the knob. */
fun aheadTalk(t: Long): String = if (t <= 0) "now" else "after " + spanWords(t).replace(Regex("(\\d+) (s|min|h)\\b")) {
    val n = it.groupValues[1]; "$n " + when (it.groupValues[2]) { "s" -> "second"; "min" -> "minute"; else -> "hour" } + if (n == "1") "" else "s"
}

/** "Satellites, heard now, plus or minus 0.9 milliseconds, sets the time. Tap to see what happens without it." */
fun courtTalk(r: CourtRow, c: Court): String {
    val word = when (r.source) { Source.GPS -> "Satellites"; Source.NTP -> "Internet"; Source.PEER -> "Nearby" }
    val err = r.errNs?.let { ", " + pmWords(it).replace("±", "plus or minus ").replace(" ms", " milliseconds").replace(" µs", " microseconds").removeSuffix(" s").let { w -> if (it >= 999.5e6) "$w seconds" else w } } ?: ""
    return "$word, ${r.state.replace(" · ", ", ")}$err" + (if (r.lead) if (c.whatIf) ", would set the time" else ", sets the time" else "") + "."
}
