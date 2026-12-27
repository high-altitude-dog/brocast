package org.beachsync.proto

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * The Enter the set dock on Home (hand-off 80, BL-090): the set's bars, which layers play in each, the 32 bars on screen, and the dock's words.
 * Plain Kotlin, tested in simtest. ui/EnterTheSet.kt draws it.
 */

enum class DockLane { KICK, BASS, MELODIC, VOCALS }

/**
 * The lane an instrument of the visual file shows in, or null. Snare, hats and noise have none: in the sets looked at (26 Dec) the kick plays in 6 to 28% of
 * the bars of a breakdown and hats in up to 47%, so a lane with both would hide the very gap that says a drop is coming.
 */
fun dockLane(instrument: String): DockLane? = when (instrument) {
    "kick" -> DockLane.KICK
    "bass" -> DockLane.BASS
    "melodic", "chords", "lead", "pad" -> DockLane.MELODIC
    "vocals" -> DockLane.VOCALS
    else -> null
}

/** A set's bars in order: when each starts and ends in seconds of the set, its number from 0, and its beats. */
class DockBars(val from: DoubleArray, val to: DoubleArray, val number: LongArray, val beats: IntArray) {
    val size get() = from.size

    /** The bar at [s], or the last one before it; -1 before the first. */
    fun index(s: Double): Int {
        var lo = 0; var hi = size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (from[m] <= s) lo = m + 1 else hi = m }
        return lo - 1
    }

    /** [s] counted in bars: 12.5 is half-way through bar 12. Where the set has no bars it waits at the last one's end. */
    fun place(s: Double): Double {
        val i = index(s)
        return if (i < 0) 0.0 else i + ((s - from[i]) / (to[i] - from[i])).coerceIn(0.0, 1.0)
    }

    /** The first bar to start after [s], or null at the end of the set. */
    fun after(s: Double): Int? = (index(s) + 1).takeIf { it < size }
}

/** [seconds] of a set in bars, by its beat grid. A stretch with no grid has none. */
fun dockBars(beats: SetBeats, seconds: Double): DockBars {
    val from = ArrayList<Double>(); val to = ArrayList<Double>(); val number = ArrayList<Long>(); val n = ArrayList<Int>()
    var s = 0.0
    while (s < seconds) {
        val p = beats.at(s * SetBeats.RATE)
        if (p == null || p.bpm <= 0.0) { s += 1.0; continue }
        val beat = 60.0 / p.bpm
        val start = s - (p.beatInBar + p.beatFrac) * beat
        val end = start + p.beats * beat
        // Where the grid's bars move (the next record), the new bar cuts the old one short.
        if (from.isNotEmpty() && start <= from.last() + beat / 2) { from.removeAt(from.lastIndex); to.removeAt(to.lastIndex); number.removeAt(number.lastIndex); n.removeAt(n.lastIndex) }
        else if (to.isNotEmpty() && start < to.last()) to[to.lastIndex] = start
        from.add(start); to.add(end); number.add(p.bar); n.add(p.beats)
        s = max(end + beat / 4, s + 0.1)   // a quarter of a beat in, never on the line itself
    }
    return DockBars(from.toDoubleArray(), to.toDoubleArray(), number.toLongArray(), n.toIntArray())
}

/** How far under its instrument's loud level a sound may be and still count as playing. Real sets split cleanly here: a layer is near its loud level or absent. */
const val DOCK_FLOOR_DB = -12f

/** Which lanes play in each bar, a bit for each. [t]: the sounds' times, in order; [lane] and [db] say each one's lane (-1 for none) and level against its loud level. */
fun dockLanes(bars: DockBars, t: FloatArray, lane: (Int) -> Int, db: (Int) -> Float): ByteArray {
    val on = ByteArray(bars.size)
    if (on.isEmpty()) return on
    var b = 0
    for (i in t.indices) {
        val at = t[i] + 0.04   // a hit found a moment before its bar line belongs to the bar it starts
        while (b < bars.size - 1 && at >= bars.from[b + 1]) b++
        val l = lane(i)
        if (l < 0 || at < bars.from[b] || at >= bars.to[b] || db(i) < DOCK_FLOOR_DB) continue
        on[b] = (on[b].toInt() or (1 shl l)).toByte()
    }
    return on
}

const val DOCK_BARS = 32

/** The first of the 32 bars on screen, with the playhead at [place]: 16 to 20 bars in. It moves on by 4 bars at every fourth, over a beat. */
fun dockWindow(place: Double, size: Int, beats: Int, slide: Boolean): Double {
    val i = floor(place).toInt()
    val x = (place - i) * beats
    val still = i - i.mod(4) - 16.0
    val first = if (slide && i.mod(4) == 0 && x < 1.0) still - 4 * (1 - x * x * (3 - 2 * x)) else still
    return first.coerceIn(0.0, max(0, size - DOCK_BARS).toDouble())
}

/** Loudness as heights from 0.05 to 1, between the set's own quiet and loud. */
fun dockLoud(levels: FloatArray): FloatArray {
    if (levels.isEmpty()) return levels
    val d = levels.sortedArray()
    val lo = d[((d.size - 1) * 0.05).toInt()]; val hi = d[((d.size - 1) * 0.98).toInt()]
    return FloatArray(levels.size) { if (hi <= lo) 0.5f else ((levels[it] - lo) / (hi - lo)).coerceIn(0.05f, 1f) }
}

/** The bar line the music comes in on: [inS] seconds from now, the length of its bar, and its number from 0. */
class EntryLine(val inS: Double, val barS: Double, val number: Long)

/** The first bar line at least [leadS] after [s], or null where the set has no bars. */
fun nextBarLine(beats: SetBeats, s: Double, leadS: Double): EntryLine? {
    var x = s + leadS
    repeat(3) {
        val p = beats.at(x * SetBeats.RATE)?.takeIf { it.bpm > 0.0 } ?: return null
        val beat = 60.0 / p.bpm
        val line = x + (p.beats - p.beatInBar - p.beatFrac) * beat
        val n = beats.at((line + beat / 4) * SetBeats.RATE)?.takeIf { it.bpm > 0.0 } ?: return null
        if (n.beatInBar == 0) return EntryLine(line - s, n.beats * 60.0 / n.bpm, n.bar)
        x = line + beat / 4   // the grid's bars move just there: the next line by the new ones
    }
    return null
}

enum class DockState { READY, ENTERING, PLAYING, WAITING, DOWNLOADING }

/** With the clock itself past this, Play says to wait for it. It still plays if pressed: the listener decides. */
const val DOCK_WAIT_MS = 100.0

/**
 * [errMs]: the clock's own ±, without the speaker's or headphones' delay: no wait makes that better, and the Moto's speaker, never measured (±300 ms), kept Home
 * "Waiting for the clock" for ever with its clock at ±35 ms (user, 26 Dec).
 * [entering]: Play was pressed and the music isn't in yet. [missing]: the music due now isn't here and nothing is heard. */
fun dockState(running: Boolean, entering: Boolean, clock: Boolean, errMs: Double, missing: Boolean): DockState = when {
    !clock -> DockState.WAITING
    missing -> DockState.DOWNLOADING
    running -> if (entering) DockState.ENTERING else DockState.PLAYING
    errMs > DOCK_WAIT_MS -> DockState.WAITING
    else -> DockState.READY
}

/** What stands between this phone and being in step, for the header's corner: null if nothing. [clockMs] and [soundMs]: the ± of each; [sound]: "speaker". */
fun dockBlock(clockMs: Double, soundMs: Double, measured: Boolean, sound: String): String? = when {
    clockMs.isNaN() -> "no clock"
    clockMs <= DOCK_WAIT_MS && !measured -> "$sound not measured"
    Math.hypot(clockMs, soundMs) > 5.0 -> "sync error above 5 ms"
    else -> null
}

/**
 * How close this phone is while it plays. It only claims to be in step when it is: on 26 Dec 2026 a phone said so under a chip that read "sync error above 5 ms". An output nobody
 * measured is said as Desktop words it (h98). [hearMs]: the ± of clock and sound together, as text in [within].
 */
fun dockStep(clockMs: Double, hearMs: Double, measured: Boolean, sound: String, within: String): String = when {
    clockMs.isNaN() || hearMs.isNaN() -> "getting time"
    clockMs <= DOCK_WAIT_MS && !measured -> "on time · $sound not set"
    hearMs > 5.0 -> "within $within of everyone"
    else -> "in step with everyone"
}

/** The header, in the words of the visualiser's dock. [bar] from 0, or null with no bars here. */
fun dockHead(state: DockState, bar: Long?, beats: Int, bpm: Double): String {
    val first = when (state) { DockState.PLAYING -> "NOW"; DockState.ENTERING -> "ENTERING"; else -> "LIVE" }
    if (bar == null || bpm <= 0.0) return first
    return listOfNotNull(first, if (state == DockState.PLAYING) "BARS ${bar + 1}–${bar + 2}" else "BAR ${bar + 1}",
        if (state == DockState.PLAYING || state == DockState.READY) "$beats/4" else null, "${bpm.roundToInt()} BPM").joinToString(" · ")
}

/** "3 listeners · about 4 s": who the next minute comes from and how long it takes at [kbps]; no time where nothing arrives. */
fun dockWait(listeners: Int, station: Boolean, minuteBytes: Long, kbps: Int): String {
    val who = when { listeners > 0 -> "$listeners ${if (listeners == 1) "listener" else "listeners"}"; station -> "from the station"; else -> return "looking for someone who has it" }
    if (kbps <= 0 || minuteBytes <= 0) return who
    val s = max(1L, minuteBytes * 8 / 1000 / kbps)
    return "$who · about " + if (s < 100) "$s s" else "${(s + 30) / 60} min"
}
