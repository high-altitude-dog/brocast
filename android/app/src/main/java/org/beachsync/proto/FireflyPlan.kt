package org.beachsync.proto

import kotlin.math.floor

/**
 * Firefly: the whole screen lights up on the beats of the bar picked on this phone, each in its own colour: the one the station gave that beat, or one of the palette's 21. Colours are 0xRRGGBB
 * or a number in the palette, beats count from 0. Never more than three flashes in any second, whatever is picked and however fast the music is: [flashing] leaves beats out for that, and
 * [FlashGuard] stands behind it for the moments when the pattern, the music or the time jumps.
 */
object FireflyPlan {
    const val BEATS = 4
    /** What a beat can have besides a colour's number (0 to 20): no flash, or the station's colour for it. */
    const val DARK = -1
    const val STATION = -2
    private const val COLOURS = 21

    /** Three flashes, and the fourth no sooner than this after the first: a second, and a frame over, since a screen shows each up to a frame late. */
    const val FOURTH_MS = 1020.0

    const val HINT = "Hold a beat to change its colour"

    /** The station's four, beat one first, if all of them are in the [palette]. Else four spread round the palette from the station's own colour, so that every phone has the same ones. */
    fun colours(given: List<Int>?, station: Int, palette: List<Int>): List<Int> {
        if (given != null && given.size == BEATS && given.all { it in palette }) return given
        val at = palette.indexOf(station).coerceAtLeast(0)
        return List(BEATS) { palette[(at + it * palette.size / BEATS) % palette.size] }
    }

    // -- The pattern --

    fun store(pattern: List<Int>) = pattern.joinToString(",")

    private fun four(kept: String?): List<Int>? = kept?.split(',')?.map { it.toIntOrNull() ?: DARK }?.takeIf { it.size == BEATS && it.all { v -> v in STATION until COLOURS } }

    /** The pattern as it was kept. A phone that has none yet flashes on [oldBeat] in the station's colour, as it did when there was one beat to pick. */
    fun read(kept: String?, oldBeat: Int): List<Int> = four(kept) ?: List(BEATS) { if (it == oldBeat.coerceIn(0, BEATS - 1)) STATION else DARK }

    /** The colour each beat has, also while it is off: what [pattern] shows where it is on, else what was [kept], else the station's. */
    fun coloursKept(kept: String?, pattern: List<Int>): List<Int> = four(kept).let { c -> pattern.mapIndexed { k, v -> if (v != DARK) v else c?.get(k)?.takeIf { it != DARK } ?: STATION } }

    /** A tap turns beat [k] on, in its colour, or off. */
    fun tap(pattern: List<Int>, colours: List<Int>, k: Int): List<Int> = pattern.mapIndexed { i, v -> if (i != k) v else if (v == DARK) colours[i] else DARK }

    /** The pattern with every colour as its number in the palette; [station] has the station's four that way. */
    fun numbers(pattern: List<Int>, station: List<Int>): List<Int> = pattern.mapIndexed { k, v -> if (v == STATION) station[k] else v }

    fun picked(pattern: List<Int>) = pattern.indices.filter { pattern[it] != DARK }

    /** "1", "1 and 3", "1, 2 and 4". */
    private fun said(beats: List<Int>) = beats.map { "${it + 1}" }.let { if (it.size < 2) it.joinToString() else it.dropLast(1).joinToString() + " and " + it.last() }

    fun headline(pattern: List<Int>): String = picked(pattern).let { if (it.isEmpty()) "Pick a beat" else "${if (it.size == 1) "Beat" else "Beats"} ${said(it)}" }

    // -- What flashes --

    /** Whether flashes on these beats, bar after bar, are never more than three in a second. */
    private fun calmEnough(on: List<Int>, bpm: Double, beats: Int): Boolean = on.indices.all { i ->
        val fourth = i + 3
        (fourth / on.size * beats + on[fourth % on.size] - on[i]) * 60_000.0 / bpm >= FOURTH_MS
    }

    /** The beats that flash, lowest first: those picked, as long as the bar has them and they stay within three a second. Where they don't, beat 1 goes first, then 3, 2 and 4. */
    fun flashing(pattern: List<Int>, bpm: Double, beats: Int): List<Int> {
        if (!(bpm > 0) || beats <= 0) return emptyList()
        var on = emptyList<Int>()
        for (k in listOf(0, 2, 1, 3)) if (k < beats && pattern.getOrElse(k) { DARK } != DARK) { val more = (on + k).sorted(); if (calmEnough(more, bpm, beats)) on = more }
        return on
    }

    /** The line under the headline when something of the pattern can't be had: why nothing flashes, or what is left out. Null when every picked beat flashes, or none is picked. */
    fun word(pattern: List<Int>, bpm: Double?, beats: Int, calm: Boolean, playing: Boolean): String? {
        val picked = picked(pattern)
        if (picked.isEmpty()) return null
        if (bpm == null) return if (playing) "This set's beats aren't worked out yet" else "It comes with the music"
        if (calm) return "No flashing is on, so your colours stay still"
        val there = picked.filter { it < beats }; val on = flashing(pattern, bpm, beats)
        val bar = "This music has $beats ${if (beats == 1) "beat" else "beats"} in a bar"
        return when {
            there.isEmpty() -> bar
            on.isEmpty() -> "This music is too fast to flash to"
            on.size < there.size -> "This music is fast, so only ${if (on.size == 1) "beat ${said(on)} flashes" else "beats ${said(on)} flash"}"
            there.size < picked.size -> bar
            else -> null
        }
    }

    /** How much light there is [part] of the way through a beat that flashes, 0 to 1: all of it as the beat falls, gone before the next one. */
    fun light(part: Float): Float {
        if (part < 0f || part >= 1f) return 0f
        val left = ((1f - part) / 0.7f).coerceAtMost(1f); return left * left
    }

    /** How long until the next of the beats [on], in ms: from [part] of the way through [beatInBar]. */
    fun nextMs(on: List<Int>, beatInBar: Int, part: Double, beats: Int, bpm: Double): Double? =
        on.minOfOrNull { k -> (k - beatInBar - part).let { if (it <= 0) it + beats else it } }?.let { it * 60_000 / bpm }

    /** The hand: how far round it is, 0 to 1. Always once round for one bar, whichever beats are picked, with beat 1 at the top (user, 31 Dec 2026). */
    fun round(beatInBar: Int, part: Double, beats: Int): Float = if (beats <= 0) 0f else ((beatInBar + part) / beats).toFloat().coerceIn(0f, 1f)

    /** In the ring: the next of the beats [on], and how much of the way from the one before it has gone, 0 to 1. Null when none flashes. */
    fun toNext(on: List<Int>, beatInBar: Int, part: Double, beats: Int): Pair<Int, Float>? {
        if (on.isEmpty() || beats <= 0) return null
        val at = beatInBar + part
        fun ahead(k: Int) = (k - at).let { it - floor(it / beats) * beats }.let { if (it == 0.0) beats.toDouble() else it }
        val next = on.minBy { ahead(it) }; val before = on[(on.indexOf(next) + on.size - 1) % on.size]
        val gap = Math.floorMod(next - before, beats).let { if (it == 0) beats else it }
        return next to (1 - ahead(next) / gap).toFloat().coerceIn(0f, 1f)
    }
}

/**
 * The last word on the light: it lets three flashes through and no fourth within a second of the first, whatever made them: another pattern, another set, a change of tempo or of the time
 * itself. A flash that may not be isn't shown at all. Ask it for every frame, with the boot clock.
 */
class FlashGuard {
    private val at = LongArray(3) { Long.MIN_VALUE }
    private var n = 0
    private var low = 0f; private var tint = 0; private var shut = false

    /** The light that may be shown for [wanted] (0 to 1) in the colour [colour]. */
    fun give(wanted: Float, colour: Int, nowNs: Long): Float {
        // Brighter than it had become, or another colour, is another flash.
        if (wanted > 0f && (low <= 0f || wanted > low + 0.05f || colour != tint)) {
            val third = at[n]
            shut = third != Long.MIN_VALUE && nowNs - third < 1_000_000_000L
            if (!shut) { at[n] = nowNs; n = (n + 1) % 3 }
            low = wanted
        } else low = minOf(low, wanted)
        tint = colour
        return if (shut) 0f else wanted
    }
}
