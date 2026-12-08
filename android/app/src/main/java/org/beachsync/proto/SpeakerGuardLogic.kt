package org.beachsync.proto

/**
 * The speaker guard's decisions (user, 6 Dec 2026), plain Kotlin so simtest can check them; [SpeakerGuard] does the Android side.
 *
 * A phone playing Woofer that loses its external speaker (Bluetooth, wired or USB removed, or the route falls back to its own speaker
 * or earpiece) must never play on at the speaker's high volume. On the loss it mutes the playout at once ([onLost] returns true). After
 * [SETTLE_MS] it looks again ([settle]): if an external output is back it was a flap, so it only unmutes; otherwise it lowers the media
 * volume to [LOW_FRACTION] of the maximum (only if it is above that), then unmutes.
 */
class SpeakerGuardLogic {
    /** When the current loss was seen, on any monotonic ms clock; -1 when none is pending. */
    var lostAtMs = -1L
        private set

    /** An output went away, or the route changed. True: mute now and call [settle] after [SETTLE_MS]. */
    fun onLost(enabled: Boolean, channel: Int, externalNow: Boolean, nowMs: Long): Boolean {
        if (!enabled || channel != Renderer.WOOFER || externalNow) return false
        if (lostAtMs < 0) lostAtMs = nowMs   // a second event inside the window doesn't restart it
        return true
    }

    /** The outcome, or null while the loss is younger than [SETTLE_MS] (or none is pending). */
    fun settle(nowMs: Long, externalNow: Boolean, volume: Int, maxVolume: Int): Outcome? {
        if (lostAtMs < 0 || nowMs - lostAtMs < SETTLE_MS) return null
        lostAtMs = -1L
        if (externalNow) return Outcome(null, flap = true)
        val low = lowVolume(maxVolume)
        return Outcome(if (volume > low) low else null, flap = false)
    }

    /** [lowerTo]: the media volume to set, or null to leave it. [flap]: the speaker came back inside the window. Always unmute after. */
    class Outcome(val lowerTo: Int?, val flap: Boolean)

    companion object {
        const val SETTLE_MS = 1000L
        const val LOW_FRACTION = 0.2
        /** The low volume index: 20% of the maximum, rounded, at least 1. */
        fun lowVolume(maxVolume: Int) = maxOf(1, Math.round(maxVolume * LOW_FRACTION).toInt())
    }
}
