package org.beachsync.proto

/** Firefly: the whole screen lights up once a bar, on the beat picked on this phone, in the colour the station gave that beat. Colours are 0xRRGGBB, beats count from 0. */
object FireflyPlan {
    const val BEATS = 4

    /** The station's four, beat one first, if all of them are in the [palette]. Else four spread round the palette from the station's own colour, so that every phone has the same ones. */
    fun colours(given: List<Int>?, station: Int, palette: List<Int>): List<Int> {
        if (given != null && given.size == BEATS && given.all { it in palette }) return given
        val at = palette.indexOf(station).coerceAtLeast(0)
        return List(BEATS) { palette[(at + it * palette.size / BEATS) % palette.size] }
    }

    /** How much light there is, 0 to 1: all of it as the beat falls, gone before the next one. */
    fun light(mine: Int, beatInBar: Int, part: Float): Float {
        if (beatInBar != mine || part < 0f || part >= 1f) return 0f
        val left = ((1f - part) / 0.7f).coerceAtMost(1f); return left * left
    }

    /** Never more than three flashes a second, whatever a set says its bars are. */
    fun safe(bpm: Double, beats: Int) = bpm > 0 && beats > 0 && bpm / 60.0 / beats <= 3.0

    /** Why there is no flash, or null when there is one. */
    fun still(mine: Int, bpm: Double?, beats: Int, calm: Boolean, playing: Boolean): String? = when {
        bpm == null -> if (playing) "This set's beats aren't worked out yet" else "It comes with the music"
        calm -> "No flashing is on, so your colour stays still"
        mine >= beats -> "This music has $beats ${if (beats == 1) "beat" else "beats"} in a bar"
        !safe(bpm, beats) -> "This music is too fast to flash to"
        else -> null
    }
}
