package org.beachsync.proto

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The speaker test for 2 to 8 phones: the timetable, the sums and the messages. Plain Kotlin, tested in simtest/. It never runs while music plays.
 *
 * The phones click in turn and every phone listens to all of them. Phone j's mic hears phone i at
 *     when i's click left (its Android output time stamp) + i's speaker delay + the distance + j's mic delay.
 * Taking off the time j heard its own click cancels j's mic delay; averaging what i and j each heard cancels the distance ([handshake]).
 * What's left is how much later i's speaker is than j's, plus any mistake in comparing the two phones' clocks, which no amount of clicking
 * can show. So the clocks are compared directly over the Wi-Fi all through the test ([ClockPair]), never through internet time.
 * It finds differences only: one phone, the anchor, has to be right already. The table's reference, the Pixel 10 Pro, is the best one.
 */
object Speakers {
    const val RATE = Earcup.RATE
    const val MAX_PHONES = 8
    const val RUNS = 3
    const val ROUNDS = 8
    /** One click every 0.4 s, whoever's turn it is. The search window is shorter than that, so a click is never taken for a neighbour's. */
    const val SLOT_MS = 400.0
    const val BEFORE_MS = 80.0
    const val AFTER_MS = 220.0
    /** A click must stand this far above the usual level in its window. Noise alone reaches about 4. */
    const val MIN_STRENGTH = 6.0
    /** From "go" to the first click: time for each phone's mic and speaker to start and settle. */
    const val LEAD_MS = 3000.0
    /** Clocks compared worse than this can't give a useful answer. */
    const val MAX_CLOCK_MS = 6.0
    const val TAIL_MS = 400.0

    fun runMs(phones: Int) = LEAD_MS + phones * ROUNDS * SLOT_MS + TAIL_MS
    /** When [slot]'s click in [round] is due, ms after the first click. */
    fun dueMs(slot: Int, round: Int, phones: Int) = (round * phones + slot) * SLOT_MS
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
    class Fit(private val at: Long, private val off: Double, private val slope: Double, val plusMinusMs: Double) {
        fun offset(t: Long) = off + slope * (t - at)
    }

    /** Over [from] to [to] on this phone's clock: the quickest answers in each of several stretches, and the line through them. */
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
        return Fit(mid, my - k * mx, k, bound)
    }

    private companion object { const val STRETCHES = 8 }
}

/** What one phone did and heard in a run, all in ms against the timetable on its own clock. NaN: not heard. [heardMs]: by slot, then round. */
class ClickReport(val emitMs: DoubleArray, val heardMs: Array<DoubleArray>, val level: Float)

/** Where the click starting nearest [expected] was heard, in ms after it, or NaN if nothing stands out. */
fun findClick(rec: FloatArray, filled: Int, expected: Long, click: FloatArray): Double {
    val perMs = Speakers.RATE / 1000.0
    val before = (Speakers.BEFORE_MS * perMs).toInt()
    val span = before + (Speakers.AFTER_MS * perMs).toInt()
    val from = expected - before
    if (from < 0 || from + span + click.size > filled) return Double.NaN
    val at = from.toInt()
    val c = FloatArray(span) { k ->
        var sum = 0f
        for (j in click.indices) sum += click[j] * rec[at + k + j]
        abs(sum)
    }
    val top = c.indices.maxByOrNull { c[it] }!!
    val typical = c.sortedArray()[span / 2]
    return if (c[top] <= 0f || c[top] < Speakers.MIN_STRENGTH * typical) Double.NaN else (top - before) / perMs
}

/** One run's answer: each phone's speaker delay against phone 0's, ms later, and its ±. NaN for a phone that couldn't be placed. */
class GroupRun(val laterMs: DoubleArray, val plusMinusMs: DoubleArray)

/**
 * [shiftMs]: by phone and round, what turns that phone's timetable into phone 0's (from its [ClockPair]); [clockMs]: each phone's clock ±, 0 for phone 0.
 * Every pair that heard each other counts equally. With three or more phones the pairs overlap, and how far they disagree goes into the ±.
 */
fun solveGroup(reports: List<ClickReport?>, shiftMs: List<DoubleArray>, clockMs: DoubleArray): GroupRun {
    val n = reports.size
    val pair = Array(n) { arrayOfNulls<HandshakeResult>(n) }
    for (a in 0 until n) for (b in a + 1 until n) {
        val ra = reports[a] ?: continue
        val rb = reports[b] ?: continue
        // Phone a's click minus phone b's, as each mic heard them, less the time between them leaving the two phones.
        fun at(r: ClickReport) = summarise(ra.emitMs.indices.map { k ->
            (r.heardMs[a][k] - r.heardMs[b][k]) - ((ra.emitMs[k] + shiftMs[a][k]) - (rb.emitMs[k] + shiftMs[b][k]))
        }.filter { !it.isNaN() }.toDoubleArray())
        pair[a][b] = handshake(at(ra), at(rb), 0.0)
    }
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
    val pm = DoubleArray(n) { i ->
        if (later[i].isNaN()) return@DoubleArray Double.NaN
        val mine = (0 until n).filter { it != i && !later[it].isNaN() && gap(i, it) != null }
        if (mine.isEmpty()) return@DoubleArray Double.NaN
        val own = mine.minOf { j -> (if (i < j) pair[i][j] else pair[j][i])!!.plusMinusMs }
        own + mine.maxOf { j -> abs(gap(i, j)!! - (later[i] - later[j])) } + clockMs[i]
    }
    if (pm[0].isNaN()) later[0] = Double.NaN
    return GroupRun(later, pm)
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
            // The anchor's own clock ± is in its pm; phone 0's is nothing, so for two phones this is the one clock comparison, once.
            val each = both.map { maxOf(it.plusMinusMs[i], it.plusMinusMs[anchor], if (i != 0 && anchor != 0) it.plusMinusMs[i] + it.plusMinusMs[anchor] - 0.5 else 0.0) }
            val pm = each.average() + (g.max() - g.min()) / 2
            GroupRow(p.name, g.average(), pm, base.lagMs + g.average(), hypot(base.plusMinusMs, pm))
        }
    }
    if (rows.count { it.ok } < 2) return null
    return GroupResult(rows, anchor, base.source != CalSource.NONE)
}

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
    private const val VERSION: Byte = 1
    private const val NAME = 40

    const val LOOK = 1; const val HERE = 2; const val PING = 3; const val PONG = 4; const val GO = 5; const val GO_OK = 6
    const val GET = 7; const val REPORT = 8; const val RESULT = 9; const val RESULT_OK = 10; const val STOP = 11

    /** [body] is what follows the header. */
    class Msg(val type: Int, val session: Int, val seq: Int, val body: ByteBuffer)

    /** Why a phone can't take part yet, as it tells the one that started. */
    enum class Ready { YES, PLAYING, HEADPHONES, SILENT, BUSY }

    class Here(val name: String, val ready: Ready, val volume: Int, val now: Calibration)
    class Pong(val t2: Long, val t3: Long, val utc: Long, val errNs: Double)
    class Go(val run: Int, val slot: Int, val phones: Int, val startNs: Long, val names: List<String>)

    private fun start(type: Int, session: Int, seq: Int) = ByteBuffer.allocate(MAX_LEN).putInt(MAGIC).put(VERSION).put(type.toByte()).putInt(session).putInt(seq)
    private fun ByteBuffer.done(): ByteArray = array().copyOf(position())
    private fun ByteBuffer.putName(s: String): ByteBuffer { val b = clean(s).toByteArray().let { if (it.size > NAME) it.copyOf(NAME) else it }; return put(b.size.toByte()).put(b) }
    private fun ByteBuffer.name(): String { val n = get().toInt(); require(n in 0..NAME); val b = ByteArray(n); get(b); return clean(String(b)) }
    /** A model name comes from another phone and goes on the screen: plain letters only. */
    private fun clean(s: String) = s.filter { it in ' '..'~' }.take(NAME).trim().ifEmpty { "A phone" }

    fun plain(type: Int, session: Int, seq: Int = 0) = start(type, session, seq).done()
    fun look(session: Int, name: String) = start(LOOK, session, 0).putName(name).done()
    fun here(session: Int, h: Here) = start(HERE, session, 0).putName(h.name).put(h.ready.ordinal.toByte()).put(h.volume.toByte())
        .put(h.now.source.ordinal.toByte()).putFloat(h.now.lagMs.toFloat()).putFloat(h.now.plusMinusMs.toFloat()).done()
    fun pong(session: Int, seq: Int, t2: Long, t3: Long, utc: Long, errNs: Double) = start(PONG, session, seq).putLong(t2).putLong(t3).putLong(utc).putDouble(errNs).done()
    fun go(session: Int, g: Go) = start(GO, session, g.run).put(g.slot.toByte()).put(g.phones.toByte()).putLong(g.startNs).also { b -> g.names.forEach { b.putName(it) } }.done()

    /** [r] null: not ready yet. */
    fun report(session: Int, run: Int, r: ClickReport?): ByteArray {
        val b = start(REPORT, session, run)
        if (r == null) return b.put(0).done()
        b.put(1).put(r.heardMs.size.toByte()).putFloat(r.level)
        r.emitMs.forEach { b.putFloat(it.toFloat()) }
        r.heardMs.forEach { row -> row.forEach { b.putFloat(it.toFloat()) } }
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

    fun asLook(m: Msg): String? = safely { m.body.name() }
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
        Go(m.seq, slot, n, at, List(n) { m.body.name() })
    }
    /** Null if it doesn't parse or isn't ready. [phones]: how many the report has to cover. */
    fun asReport(m: Msg, phones: Int): ClickReport? = safely {
        if (m.body.get().toInt() != 1) return null
        require(m.body.get().toInt() == phones)
        val level = m.body.getFloat()
        fun ms() = m.body.getFloat().toDouble().also { require(it.isNaN() || abs(it) < 1000) }
        ClickReport(DoubleArray(Speakers.ROUNDS) { ms() }, Array(phones) { DoubleArray(Speakers.ROUNDS) { ms() } }, level)
    }
    fun asResult(m: Msg): Pair<Int, GroupResult>? = safely {
        val you = m.body.get().toInt(); val n = m.body.get().toInt(); val anchor = m.body.get().toInt(); val known = m.body.get().toInt() == 1
        require(n in 2..Speakers.MAX_PHONES && you in 0 until n && anchor in 0 until n)
        fun ms() = m.body.getFloat().toDouble().also { require(it.isNaN() || abs(it) < 2000) }
        you to GroupResult(List(n) { GroupRow(m.body.name(), ms(), ms(), ms(), ms()) }, anchor, known)
    }
}
