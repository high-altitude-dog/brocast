package org.beachsync.proto

import kotlin.math.log10

/**
 * "Time floods in" (user, 26 Dec 2026): Home's clock fills with the colour of whichever source feeds it. When a source gives a reading its box
 * flashes, and if it's the one in charge its colour floods the clock, from the side the box is on, wherever the tiles have been put. What stays
 * is a level: higher for a more exact clock. On hold nothing flows, and the level sinks as the error grows. Plain Kotlin, tested in simtest/;
 * it only reads what the clock code already publishes.
 */
enum class FloodLook(val label: String) {
    // In the order of the numbers in assets/flood.agsl. OFF is last and has no number there.
    LIQUID("Liquid"), LAVA("Lava lamp"), OIL("Oil"), DIFFUSION("Diffusion"), INK("Ink"), AURORA("Aurora"), FROST("Frost"), CIRCUIT("Circuit"), GRAIN("Grain"), STRANDS("Strands"), OFF("Off")
}

enum class FloodSpeed(val label: String, val rate: Float) { SLOW("Slow motion", 0.22f), GENTLE("Gentle", 0.55f), NORMAL("Normal", 1f), FAST("Fast", 1.7f) }

object Flood {
    /** The box flashes this long before its colour reaches the clock, and the colour is all but gone this long after. Seconds, at normal speed. */
    const val HEAD_S = 0.3f
    const val BURST_S = 3.2f
    /** Then the level keeps moving a little, slower and slower, and stops. */
    const val DRIFT_S = 9f
    /** Satellites give a reading every second. The clock floods for one in ten. */
    const val GAP_NS = 10_000_000_000L

    /** 0.2 ms fills nine tenths of the clock, 26 ms two fifths, a second hardly any. */
    fun level(errNs: Double): Float = if (errNs.isNaN()) 0.03f else ((3 - log10((errNs / 1e6).coerceAtLeast(1e-3))) / 4).coerceIn(0.03, 0.92).toFloat()

    fun kindOf(m: ClockMode) = when (m) { ClockMode.GPS -> SourceKind.SATELLITES; ClockMode.NTP -> SourceKind.INTERNET; ClockMode.PEER -> SourceKind.NEARBY; ClockMode.HOLD -> SourceKind.HOLD }

    class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) { val x get() = (left + right) / 2; val y get() = (top + bottom) / 2 }

    /** Where colour enters the clock, from the clock's own corner, and which way it heads. */
    class Inlet(val x: Float, val y: Float, val dx: Float, val dy: Float)

    /** From the side that faces [source], as near level with it as the clock's edge allows; [source] null (not on this page): each kind has its own side. */
    fun inlet(clock: Box, source: Box?, kind: SourceKind, round: Boolean = false): Inlet {
        val w = clock.right - clock.left; val h = clock.bottom - clock.top
        if (source == null) return when (kind) {
            SourceKind.SATELLITES -> Inlet(w / 2, 0f, 0f, 1f)                                   // from the sky
            SourceKind.INTERNET -> Inlet(if (round) w / 2 else w * 0.2f, h, 0f, -1f)
            SourceKind.NEARBY -> Inlet(0f, h / 2, 1f, 0f)
            SourceKind.HOLD -> Inlet(if (round) w / 2 else w * 0.8f, h, 0f, -1f)
        }
        val gaps = floatArrayOf(source.top - clock.bottom, clock.top - source.bottom, source.left - clock.right, clock.left - source.right)   // below, above, right, left
        val side = gaps.indices.maxByOrNull { gaps[it] }!!
        val rim = minOf(w, h) * 0.08f
        val x = (source.x - clock.left).coerceIn(rim, w - rim); val y = (source.y - clock.top).coerceIn(rim, h - rim)
        return when (side) { 0 -> Inlet(x, h, 0f, -1f); 1 -> Inlet(x, 0f, 0f, 1f); 2 -> Inlet(w, y, -1f, 0f); else -> Inlet(0f, y, 1f, 0f) }
    }
}

/** What the whole-screen Local time decides (user, 31 Dec 2026): sideways changes the look, a tap brings the other Clock colours settings. */
object ClockSwipe {
    /**
     * Whose whole screen fills with colour: Local time's alone. The height says how exact the time is, which has nothing to do with the sun or with where the artists are,
     * and the dial and the hundredths say it in their own way (user, 31 Dec 2026).
     */
    fun fills(f: ClockFace) = f == ClockFace.DIGITS
    /** The looks a swipe goes through, round and round. Off isn't one: landing on nothing looks broken. */
    val ROUND = FloodLook.entries.filter { it != FloodLook.OFF }
    /** The look [by] on from [from]. From Off a swipe turns it on, at the first or the last. */
    fun turned(from: FloodLook, by: Int): FloodLook = if (from == FloodLook.OFF) (if (by > 0) ROUND.first() else ROUND.last()) else ROUND[Math.floorMod(ROUND.indexOf(from) + by, ROUND.size)]
    /** A flick from this speed counts, in dp a second: what the platform's pager takes, so it's what the faces took. */
    const val FLING_DP_S = 400f
    /**
     * A finger that moved [dx] of a tile [wide] and left at [v]: 1 the next look (to the left), -1 the one before, 0 springs back. A flick ([fling] or faster) goes however short it was,
     * and one back the other way cancels; a slower finger has to come a quarter of the way.
     */
    fun go(dx: Float, wide: Float, v: Float, fling: Float): Int {
        val by = if (dx < 0) 1 else -1
        return when {
            wide <= 0f || dx == 0f -> 0
            kotlin.math.abs(v) >= fling -> if ((v < 0) == (dx < 0)) by else 0
            kotlin.math.abs(dx) >= wide / 4 -> by
            else -> 0
        }
    }
    /** How much of the old colour is gone with the finger [dx] along: most of it by half way. */
    fun faded(dx: Float, wide: Float): Float = if (wide <= 0f) 0f else (kotlin.math.abs(dx) / wide * 2).coerceAtMost(1f) * 0.85f
    /** What "On" turns back on. */
    fun back(last: FloodLook?): FloodLook = last?.takeIf { it != FloodLook.OFF } ?: FloodLook.LIQUID

    /** The strip of settings goes after this long without a touch. */
    const val STRIP_MS = 6_000L
    /** How long it stays from the last touch, null for as long as it likes: a screen reader takes its time. */
    fun stripMs(reader: Boolean): Long? = if (reader) null else STRIP_MS

    /** The look's name shows by itself the first few times a clock tile comes to rest, this long. */
    const val HINTS = 3
    const val HINT_MS = 2_000L
    fun hints(shown: Int) = shown < HINTS

    /** Why nothing moves, or there's no colour, or it can't be drawn; null when all is well. One reason at a time, the longest-lasting first. [noTime]: no source has given the time yet. [gap]: the sound had one, a minute ago or less. */
    fun why(possible: Boolean, noFlashing: Boolean, reducedMotion: Boolean, saver: Boolean, noTime: Boolean = false, gap: Boolean = false): String? = when {
        !possible -> "This phone can't draw these: they need Android 13."
        noFlashing -> "Keeping still: No flashing is on."
        reducedMotion -> "Keeping still: reduced motion is on."
        saver -> "Keeping still: Battery Saver is on."
        noTime -> "The colour comes with the first time check"
        gap -> "Still for a minute, because the sound had a gap"
        else -> null
    }
}

/** Where Home gives no whole screens, several clock cards stand at once: the look's name shows on one of them, once each time Home is opened. The first to ask has it until it's gone. */
class OneHint {
    private var by: Any? = null
    fun claim(who: Any): Boolean = (by == null).also { if (it) by = who }
    fun free(who: Any) { if (by === who) by = null }
}

/**
 * Whether this phone keeps up with 60 pictures a second. On the Moto g32 nearly half came late (26 Dec 2026), which also keeps its graphics chip flat out
 * while music may be playing. Once more than a quarter of 40 are late, [slow] stays on until the app is started again, and the flood is drawn at half the rate.
 */
class FloodPace {
    @Volatile var slow = false; private set
    private var last = -1L
    private var n = 0
    private var late = 0

    fun frame(atNs: Long) {
        val gap = atNs - last
        if (!slow && last >= 0 && gap in 1..200_000_000L) {
            n++; if (gap > 20_000_000L) late++
            if (n >= 40) { slow = late * 4 > n; n = 0; late = 0 }
        }
        last = atNs
    }
    /** Nothing is moving: the next picture's gap says nothing. */
    fun rest() { last = -1L }
}

/** One source has given a reading, or taken charge. [floods]: its colour goes on into the clock. [fresh]: it has just taken over from another. */
class Fed(val kind: SourceKind, val floods: Boolean, val fresh: Boolean)

/** Notices readings and changes of charge by looking now and then at what the clock code publishes. The first look only learns how things stand. */
class FloodWatch(private val gapNs: Long = Flood.GAP_NS) {
    private val seen = LongArray(Source.entries.size) { -1L }
    private var mode: ClockMode? = null
    private var first = true
    private var flooded = Long.MIN_VALUE / 2

    /** [last]: when each source last gave a reading, by its place in [Source]. */
    fun look(now: Long, mode: ClockMode?, last: LongArray): List<Fed> {
        val out = ArrayList<Fed>(1)
        val changed = !first && mode != null && mode != this.mode
        val lead = mode?.let { Flood.kindOf(it) }
        if (changed) { out.add(Fed(lead!!, floods = true, fresh = true)); flooded = now }
        for (s in Source.entries) {
            val at = last[s.ordinal]
            if (at == seen[s.ordinal]) continue
            seen[s.ordinal] = at
            if (first || at <= 0) continue
            val k = when (s) { Source.GPS -> SourceKind.SATELLITES; Source.NTP -> SourceKind.INTERNET; Source.PEER -> SourceKind.NEARBY }
            if (changed && k == lead) continue
            val floods = k == lead && now - flooded >= gapNs
            if (floods) flooded = now
            if (floods || s != Source.GPS) out.add(Fed(k, floods, false))   // the satellites' own dot already beats every second
        }
        first = false; if (mode != null || this.mode == null) this.mode = mode
        return out
    }
}
