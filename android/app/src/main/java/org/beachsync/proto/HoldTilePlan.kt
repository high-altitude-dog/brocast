package org.beachsync.proto

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/*
 * The two Jumbo tiles about holding time (31 Dec 2026): "Hold time", how well this phone keeps time by itself, and "Temperature", its battery over the last day.
 * Which screen, its words and where things stand in its chart. Plain Kotlin, no android.*: simtest tests it. ui/HoldTiles.kt draws it.
 * No screen says "ppm", "model" or "error".
 */

/** One hold in the chart, oldest first. [learnt] is null unless the corrected time really ran. [plain] and [learnt] are how far out, ms, never negative. */
data class HoldBar(val date: String, val hours: String, val plain: Double, val learnt: Double?, val plainText: String, val learntText: String)

/** A line over neighbouring holds that were left as they were: from bar [from] to bar [to]. */
data class HoldBracket(val from: Int, val to: Int, val label: String)

/** [nowHours] is set while a hold is going on: an empty dashed bar after the others. [lit] is the bar the headline is about, null when none. [named] carries the bars' names. */
data class HoldChart(
    val bars: List<HoldBar>, val nowHours: String?, val top: Int, val step: Int, val seconds: Boolean, val brackets: List<HoldBracket>, val lit: Int?, val named: Int?,
) {
    val title get() = "How far out the time was (" + (if (seconds) "s" else "ms") + ")"
    fun tick(v: Int) = if (seconds) (if (v % 1000 == 0) "${v / 1000}" else "%.1f".format(Locale.ROOT, v / 1000.0)) else "$v"
}

/** One of the two bars of "Still learning": [done] is 0 to 1. */
data class HoldProgress(val label: String, val done: Float, val note: String)

data class HoldScreen(
    val kind: Kind, val headline: String, val sentence: String,
    /** The paragraph and the two bars of "Still learning". */
    val paragraph: String = "", val progress: List<HoldProgress> = emptyList(),
    /** What to do about it, at the foot of "Still learning". */
    val advice: String = "",
    val chart: HoldChart? = null,
    /** "This phone’s clock: at 5 °C it rushes ...". */
    val rates: String = "",
) {
    enum class Kind { HOLDING, LEARNING, LEARNT, WAITING }
    val talk get() = HoldTilePlan.aloud(listOfNotNull("${HoldTilePlan.NAME}. $headline. ${sentence.removeSuffix(".")}",
        progress.takeIf { it.isNotEmpty() }?.joinToString(". ") { "${it.label}. ${it.note.removeSuffix(".").replace("\n", " ")}" },
        chart?.bars?.lastOrNull()?.let { "Newest: ${it.date}, after ${it.hours}, without learning ${it.plainText} out" + (it.learnt?.let { _ -> ", with learning ${it.learntText} out" } ?: ", left as it was") },
        rates.takeIf { it.isNotEmpty() }?.removeSuffix(".")).joinToString(". ") + ".")
}

/** A reading in the temperature chart: [at] is 0 (24 h ago) to 1 (now). */
data class TempDot(val at: Float, val c: Double)

/** A time along the foot; at midnight the chart says "yesterday | today". */
data class TempTick(val at: Float, val label: String, val midnight: Boolean)

data class TempChart(
    /** The scale, °C, with a line every [step]. */
    val low: Int, val high: Int, val step: Int,
    val ticks: List<TempTick>,
    /** Readings with no gap between them. No line goes from one run to the next. */
    val runs: List<List<TempDot>>,
    /** Where Brocast had no reading. */
    val empty: List<Pair<Float, Float>>,
    val highest: TempDot, val highestText: String, val lowest: TempDot?, val lowestText: String,
    /** The newest reading, when it is fresh enough to be now's. */
    val now: TempDot?,
)

data class TempScreen(val headline: String, val sentence: String, val chart: TempChart?) {
    val talk get() = HoldTilePlan.aloud(listOfNotNull("${HoldTilePlan.TEMP_NAME}, the battery’s. $headline. ${sentence.removeSuffix(".")}",
        chart?.let { listOfNotNull(it.highestText, it.lowestText.ifEmpty { null }).joinToString(". ") }).joinToString(". ") + ".")
}

object HoldTilePlan {
    const val NAME = "Hold time"
    const val OPENING = "With no satellites or internet, this phone’s clock keeps the time. Warmth and cold change its speed. Brocast learns how much, and corrects it."
    const val OPENING_SHORT = "Warmth and cold change this phone’s clock. Brocast learns how much, and corrects it."
    const val PARAGRAPH = "Whenever Brocast gets the time twice, some while apart, it sees how fast the clock ran in between and how warm the phone was."
    const val PRIVATE = "Learnt on this phone. Nothing leaves it."
    const val TEMP_NAME = "Temperature"
    const val TEMP_OPENING = "This phone’s clock runs at a different speed when it is warm or cold. Brocast watches the temperature to keep good time."
    const val TEMP_OPENING_SHORT = "Warmth and cold change this phone’s clock speed."
    const val AIR = "The battery’s temperature, not the air’s."
    const val FILLS = "The chart fills as Brocast stays open."
    const val NO_READING = "Brocast had no reading here"
    const val BARS_AXIS = "Each time Brocast kept time by itself"
    const val TEMP_AXIS_TOP = "Battery temperature (°C)"
    const val TEMP_AXIS = "Time of day, last 24 hours"
    const val SHOWN = 6

    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    /** A reading older than this isn't "now": a steady battery is written down every hour while the app runs. */
    const val FRESH_MS = 65 * 60_000L
    /** A ppm is this many ms an hour. */
    private const val MS_AN_HOUR = 3.6

    /** A saved Full screen arrangement with the two tiles added, by their stored names: after the internet and satellite time tiles, or at the end without those. */
    fun withTiles(list: List<String>): List<String> {
        val add = listOf("HOLD", "TEMP").filter { it !in list }
        val at = list.indexOfLast { it == "SKY" || it == "PLACES" }.let { if (it < 0) list.size else it + 1 }
        return list.take(at) + add + list.drop(at)
    }

    fun aloud(s: String): String = JumboPlan.aloud(s.replace("°C", "degrees").replace(Regex("(\\d) ms\\b"), "$1 milliseconds").replace(Regex("(\\d\\.\\d) s\\b"), "$1 seconds"))

    /** "8 ms", and from 1,000 ms "1.4 s". */
    fun far(ms: Double): String { val m = abs(ms).roundToLong(); return if (m >= 1000) "%.1f s".format(Locale.ROOT, abs(ms) / 1000) else "$m ms" }

    /** "18 hours", "1 hour", "40 minutes". */
    fun lasted(ms: Long): String {
        if (ms < 60_000) return "less than a minute"
        if (ms < HOUR) return (ms / 60_000).let { if (it == 1L) "1 minute" else "$it minutes" }
        return (ms.toDouble() / HOUR).roundToLong().let { if (it == 1L) "1 hour" else "$it hours" }
    }

    private fun short(ms: Long) = if (ms < HOUR) "${ms / 60_000} min" else "${(ms.toDouble() / HOUR).roundToLong()} h"

    /** Why a time that was brought back was left as it was. */
    fun why(left: HoldLeft): String = when (left) {
        HoldLeft.NOT_LEARNT -> "Brocast hasn’t yet learnt enough about this phone’s clock."
        HoldLeft.NOT_LEARNT_ASLEEP -> "Brocast hasn’t yet learnt how this phone’s clock runs while it sleeps."
        HoldLeft.NO_TEMPERATURE -> "Brocast doesn’t know how warm or cold the phone was for too much of that time."
        HoldLeft.UNKNOWN_TEMPERATURE -> "the phone has been warmer or colder than Brocast has learnt from."
        HoldLeft.NO_GAIN -> "a correction wouldn’t have made the time any surer."
    }

    /** The same for a hold that is over. */
    private fun whyThen(left: HoldLeft?): String = when (left) {
        HoldLeft.NOT_LEARNT -> "Brocast hadn’t yet learnt enough about this phone’s clock."
        HoldLeft.NOT_LEARNT_ASLEEP -> "Brocast hadn’t yet learnt how this phone’s clock runs while it sleeps."
        HoldLeft.NO_TEMPERATURE -> "Brocast didn’t know how warm or cold the phone was for too much of that time."
        HoldLeft.UNKNOWN_TEMPERATURE -> "the phone was warmer or colder than Brocast had learnt from."
        HoldLeft.NO_GAIN -> "a correction wouldn’t have made the time any surer."
        null -> "Brocast only corrects the time as it starts."
    }

    /** While a hold goes on with nothing corrected and no restore to say why: the time is only corrected as the app brings it back. */
    const val ONLY_AT_START = "Brocast only corrects the time as it starts."

    /**
     * Which of the four screens, in this order: keeping time by itself now ([heldMs] since the last time check, null when it isn't); still learning; learnt, with
     * the newest hold as the headline; learnt, with no hold yet.
     */
    fun hold(f: HoldLearnFacts, heldMs: Long?, zone: ZoneId): HoldScreen {
        if (heldMs != null) {
            val then = if (f.heldCorrected) "${if (abs(f.heldCorrectedMs) < 0.5) "Under 1 ms" else far(f.heldCorrectedMs)} corrected for warm and cold."
                else "Nothing corrected: " + (f.heldLeft?.let(::why) ?: ONLY_AT_START)
            return HoldScreen(HoldScreen.Kind.HOLDING, "Keeping time by itself", "${lasted(heldMs).replaceFirstChar { it.uppercase() }} since the last time check. $then",
                chart = chart(f.scores, short(heldMs), zone))
        }
        if (f.stage != HoldStage.LEARNT) return learning(f)
        val s = f.scores.firstOrNull() ?: return HoldScreen(HoldScreen.Kind.WAITING, "Ready to correct", "The first result comes after the next time Brocast keeps time by itself.", rates = rates(f))
        val date = date(s.wallMs, zone); val after = "after ${lasted((s.holdHours * HOUR).roundToLong())} without a time check"
        val under = if (date.isEmpty()) after.replaceFirstChar { it.uppercase() } else "On $date, $after"
        val plain = far(s.missPlainMs); val learnt = far(s.missLearntMs)
        val head = when {
            !s.applied -> "$plain out"
            plain == learnt -> "$learnt out, with or without learning"
            abs(s.missLearntMs) < abs(s.missPlainMs) -> "$learnt out, not $plain"
            else -> "$learnt out. Without learning: $plain"
        }
        return HoldScreen(HoldScreen.Kind.LEARNT, head, if (s.applied) under else "$under. Left as it was: ${whyThen(s.left)}", chart = chart(f.scores, null, zone), rates = rates(f))
    }

    private fun learning(f: HoldLearnFacts): HoldScreen {
        val all = HoldLearner.MIN_PAIRS; val got = (all - f.pairsNeeded).coerceIn(0, all)
        val more = when (f.pairsNeeded) { 0 -> "Enough."; 1 -> "One more, at least."; 2 -> "Two more, at least."; else -> "Three more, at least." }
        val times = if (f.pairs > all) "Times it could compare: ${f.pairs}" else "Times it could compare: $got of $all needed"
        // Rounded up, so that a figure that isn't there yet never reads as the one that is needed.
        fun rate(ppm: Double) = "%.1f".format(Locale.ROOT, ceil(ppm * MS_AN_HOUR * 10 - 1e-6) / 10)
        val known = f.pairs > 0
        val need = "Needs ${rate(f.rateTargetPpm)} ms an hour, or closer."
        val speed = HoldProgress("How well it knows the clock’s speed", if (known) (f.rateTargetPpm / f.ratePlusMinusPpm).toFloat().coerceIn(0f, 1f) else 0f,
            if (known) "Now to within ${rate(f.ratePlusMinusPpm)} ms an hour.\n$need" else "Not known yet.\n$need")
        val advice = when (f.need) {
            HoldNeed.FIRST_PAIR -> "Leave Brocast open for half an hour where it gets satellites or internet, and it learns by itself."
            HoldNeed.CLOSER_RATE -> "It has compared often enough. Leave Brocast open longer where it gets satellites or internet, and it learns the speed more closely."
            else -> "Leave Brocast open where it gets satellites or internet, and it learns by itself."
        }
        return HoldScreen(HoldScreen.Kind.LEARNING, "Still learning", "Nothing is corrected yet.", paragraph = PARAGRAPH,
            progress = listOf(HoldProgress(times, got / all.toFloat(), more), speed), advice = advice)
    }

    private val DATE = DateTimeFormatter.ofPattern("d MMM", Locale.US)
    private val HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private fun date(ms: Long, zone: ZoneId) = if (ms <= 0) "" else DATE.format(Instant.ofEpochMilli(ms).atZone(zone))
    private fun time(ms: Long, zone: ZoneId) = HM.format(Instant.ofEpochMilli(ms).atZone(zone))

    /** The last [SHOWN] holds, oldest first; [scores] is newest first. Null when there is nothing to draw. */
    fun chart(scores: List<HoldScore>, nowHours: String?, zone: ZoneId): HoldChart? {
        val last = scores.take(SHOWN).reversed()
        if (last.isEmpty() && nowHours == null) return null
        val bars = last.map { s -> val l = if (s.applied) abs(s.missLearntMs) else null
            HoldBar(date(s.wallMs, zone), short((s.holdHours * HOUR).roundToLong()), abs(s.missPlainMs), l, value(s.missPlainMs), l?.let(::value) ?: "") }
        val most = bars.maxOfOrNull { max(it.plain, it.learnt ?: 0.0) } ?: 0.0
        val (step, top) = scale(most)
        val seconds = top > 1000
        fun text(v: Double) = if (seconds) far(v) else "${v.roundToLong()}"
        val brackets = ArrayList<HoldBracket>()
        var from = -1
        for (i in 0..last.size) {
            if (i < last.size && !last[i].applied) { if (from < 0) from = i; continue }
            if (from < 0) continue
            val learning = (from until i).all { last[it].left == HoldLeft.NOT_LEARNT || last[it].left == HoldLeft.NOT_LEARNT_ASLEEP }
            brackets.add(HoldBracket(from, i - 1, if (learning) "Still learning: left as it was" else "Left as it was"))
            from = -1
        }
        return HoldChart(bars.map { it.copy(plainText = text(it.plain), learntText = it.learnt?.let(::text) ?: "") }, nowHours, top, step, seconds, brackets,
            lit = if (nowHours == null) bars.lastIndex.takeIf { it >= 0 } else null, named = bars.indexOfLast { it.learnt != null }.takeIf { it >= 0 })
    }

    private fun value(ms: Double) = "${abs(ms).roundToLong()}"

    /** Four equal steps from 0 to a round number, with room above the tallest bar for its figure and the line over it: the step and the top, ms. */
    fun scale(most: Double): Pair<Int, Int> {
        var ten = 1
        while (true) {
            for (s in intArrayOf(5 * ten, 10 * ten, 25 * ten)) if (s * 4 >= most * 1.2) return s to s * 4
            ten *= 10
        }
    }

    /** This phone's clock at 5 and 30 °C, or at the nearest temperature it has really learnt near: [HoldLearnFacts.points]. */
    fun rates(f: HoldLearnFacts): String {
        if (f.points.isEmpty()) return ""
        val at = intArrayOf(5, 30).map { want -> val near = f.points.minByOrNull { abs(it.c - want) }!!.c; if (abs(near - want) <= NEAR_C) want else near.roundToInt() }
        val temps = if (abs(at[1] - at[0]) < NEAR_C) listOf(if (at[0] == 5) 5 else at[1]) else at
        return "This phone’s clock: " + temps.joinToString(", ") { t ->
            // Positive: UTC gains on the phone's own clock, so the clock drags.
            val ms = (f.a + f.b * (t - HoldLearner.REF_C)) * MS_AN_HOUR
            val n = abs(ms).roundToInt()
            if (n == 0) "at $t °C it is out by less than 1 ms an hour" else "at $t °C it ${if (ms > 0) "drags" else "rushes"} about $n ms an hour"
        } + "."
    }
    private const val NEAR_C = 5.0

    // -- the temperature --

    /** The last 24 hours of [temps] up to [now], and the number. [currentC] is the newest reading of this boot, NaN before one. */
    fun temp(temps: List<HoldTemp>, currentC: Double, now: Long, zone: ZoneId): TempScreen {
        val past = temps.filter { it.wallMs <= now + 60_000 }
        val newest = past.lastOrNull()
        val fresh = newest != null && now - newest.wallMs <= FRESH_MS
        val c = if (!fresh) Double.NaN else if (currentC.isNaN()) newest!!.c else currentC
        val head = if (c.isNaN()) "No reading yet" else "${c.roundToInt()} °C"
        val from = now - DAY
        fun at(ms: Long) = ((ms - from).toDouble() / DAY).toFloat().coerceIn(0f, 1f)
        // Runs of readings with no gap between them, cut at 24 h ago.
        val runs = ArrayList<ArrayList<Pair<Long, Double>>>()
        var before: HoldTemp? = null
        for (t in past) {
            val joined = before != null && !t.gapBefore && runs.isNotEmpty()
            if (t.wallMs >= from) {
                if (!joined) runs.add(ArrayList())
                val p = before
                if (p != null && joined && p.wallMs < from) runs.last().add(from to p.c + (t.c - p.c) * (from - p.wallMs) / max(1L, t.wallMs - p.wallMs))
                runs.last().add(t.wallMs to t.c)
            } else if (!joined) { runs.clear(); runs.add(ArrayList()) }
            before = t
        }
        runs.removeAll { it.isEmpty() }
        val inDay = runs.flatten()
        // A reading stands until the next: the line reaches now.
        if (fresh && inDay.isNotEmpty() && now > newest!!.wallMs) runs.last().add(now to (if (c.isNaN()) newest.c else c))
        val line = runs.flatten()
        if (inDay.isEmpty() || line.last().first - line.first().first < HOUR) return TempScreen(head, FILLS, null)
        val hi = line.maxByOrNull { it.second }!!; val lo = line.minByOrNull { it.second }!!
        var c0 = (floor(lo.second / 5) * 5).toInt(); var c1 = (ceil(hi.second / 5) * 5).toInt()
        var up = true
        while (c1 - c0 < 10) { if (up) c1 += 5 else c0 -= 5; up = !up }
        val step = if (c1 - c0 > 40) 10 else 5
        if (step == 10) { c0 = (floor(c0 / 10.0) * 10).toInt(); c1 = (ceil(c1 / 10.0) * 10).toInt() }
        val empty = ArrayList<Pair<Float, Float>>()
        if (at(line.first().first) > 0f && past.firstOrNull { it.wallMs >= from }?.let { it.gapBefore || past.first() === it } == true) empty.add(0f to at(line.first().first))
        for (i in 1 until runs.size) empty.add(at(runs[i - 1].last().first) to at(runs[i].first().first))
        if (now - line.last().first > HoldLearner.TEMP_GAP_NS / 1_000_000) empty.add(at(line.last().first) to 1f)
        fun dot(p: Pair<Long, Double>) = TempDot(at(p.first), p.second)
        val flat = hi.second.roundToInt() == lo.second.roundToInt()
        val chart = TempChart(c0, c1, step, ticks(from, now, zone), runs.map { r -> r.map(::dot) }, empty,
            dot(hi), if (flat) "${hi.second.roundToInt()} °C throughout" else "highest ${hi.second.roundToInt()} °C, ${time(hi.first, zone)}",
            if (flat) null else dot(lo), if (flat) "" else "lowest ${lo.second.roundToInt()} °C, ${time(lo.first, zone)}",
            if (fresh) dot(line.last()) else null)
        return TempScreen(head, if (c.isNaN()) FILLS else compared(past, c, now, zone), chart)
    }

    /**
     * Against about an hour ago if there's a reading within 20 minutes of then, else the latest one at least 30 minutes old. Under 1 °C of change, for how long it
     * has been steady.
     */
    fun compared(temps: List<HoldTemp>, c: Double, now: Long, zone: ZoneId): String {
        val hour = temps.filter { abs(it.wallMs - (now - HOUR)) <= 20 * 60_000 }.minByOrNull { abs(it.wallMs - (now - HOUR)) }
        val then = hour ?: temps.lastOrNull { now - it.wallMs >= 30 * 60_000 } ?: return FILLS
        val d = c.roundToInt() - then.c.roundToInt()
        if (d == 0 || abs(c - then.c) < 1.0) {
            var since = now
            for (i in temps.indices.reversed()) {
                if (abs(temps[i].c - c) >= 1.0) break
                since = temps[i].wallMs
                if (temps[i].gapBefore) break
            }
            // A change just after the reading compared with isn't a steady stretch: that one then speaks for itself.
            val long = now - (if (since == now) then.wallMs else since)
            return "Steady for " + if (long >= 2 * HOUR) "${long / HOUR} hours" else if (long >= HOUR) "an hour" else "${max(1L, long / 60_000)} minutes"
        }
        val way = "${abs(d)} °C ${if (d > 0) "warmer" else "cooler"} than "
        return way + if (hour != null) "an hour ago" else "at " + time(then.wallMs, zone)
    }

    /** 00:00, 06:00, 12:00 and 18:00 as the phone's zone has them, also across a change of its clocks. */
    fun ticks(from: Long, to: Long, zone: ZoneId): List<TempTick> {
        val out = ArrayList<TempTick>()
        var day = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        val last = Instant.ofEpochMilli(to).atZone(zone).toLocalDate()
        while (!day.isAfter(last)) {
            for (h in 0..18 step 6) {
                val ms = day.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
                if (ms in from..to) out.add(TempTick(((ms - from).toDouble() / (to - from)).toFloat(), time(ms, zone), h == 0))
            }
            day = day.plusDays(1)
        }
        return out
    }

    /** The line's colour at [c], 0xRRGGBB: cold blue to warm amber, the same temperature always the same colour. */
    fun tint(c: Double): Int {
        val at = doubleArrayOf(4.0, 15.0, 23.0, 33.0); val of = intArrayOf(0x5CE1FF, 0xB9D7E8, 0xFFD9A0, 0xFF9A45)
        if (c <= at[0]) return of[0]
        if (c >= at[3]) return of[3]
        val i = (1..3).first { c <= at[it] }; val k = (c - at[i - 1]) / (at[i] - at[i - 1])
        fun mix(shift: Int) = (((of[i - 1] shr shift and 255) * (1 - k) + (of[i] shr shift and 255) * k).roundToInt()) shl shift
        return mix(16) or mix(8) or mix(0)
    }

    /**
     * How much of a tile fits: 0 everything, 1 without the extra lines, 2 with the opening sentence short as well. The axis names are part of the chart and never go.
     * [high] is how high the words are at each level, [room] what they may take; any unit.
     */
    fun level(high: List<Int>, room: Int): Int = high.indexOfFirst { it <= room }.let { if (it < 0) high.lastIndex else it }
}
