package org.beachsync.proto

/*
 * What Android's own player says of Brocast, in the shade, on the lock screen and on a watch or a car's display (hand-offs 03 and 04, BL-020): the sync state,
 * and when its words and picture may change. Plain Kotlin, tested in simtest. LockPlayer.kt draws it.
 */

enum class SyncMark { DOT, RING, LOCK, TRIANGLE, CROSS }
enum class SyncLook { STATION, NEUTRAL, WARN, DANGER }

/** [tile]: the picture's words, and [size] theirs on a tile of 512; [words]: the same as text. */
enum class SyncState(val words: String, val mark: SyncMark, val look: SyncLook, val size: Float, vararg val tile: String) {
    IN_SYNC("In sync", SyncMark.DOT, SyncLook.STATION, 46f, "IN SYNC"),
    HOLDING("Holding", SyncMark.RING, SyncLook.STATION, 42f, "HOLDING"),
    PRIVACY("Privacy mode", SyncMark.LOCK, SyncLook.NEUTRAL, 40f, "PRIVACY"),
    INTERNET("Internet time", SyncMark.TRIANGLE, SyncLook.WARN, 38f, "INTERNET"),
    BORROWED("Borrowed time", SyncMark.TRIANGLE, SyncLook.WARN, 36f, "BORROWED"),
    NOT_IN_SYNC("Not in sync", SyncMark.CROSS, SyncLook.DANGER, 40f, "NOT IN", "SYNC"),
    CLOCK_CHECK("Clock check failed", SyncMark.CROSS, SyncLook.DANGER, 40f, "CLOCK", "CHECK"),
}

/** The same rules, in the same order, as the badge on Now playing. */
fun syncState(clock: Boolean, checkFailed: Boolean, music: Boolean, satellites: Boolean, mode: ClockMode?, source: Source?): SyncState = when {
    !clock -> SyncState.NOT_IN_SYNC
    checkFailed -> SyncState.CLOCK_CHECK
    !music -> SyncState.NOT_IN_SYNC
    !satellites -> SyncState.PRIVACY
    mode == ClockMode.HOLD -> SyncState.HOLDING
    source == Source.PEER -> SyncState.BORROWED
    source == Source.NTP -> SyncState.INTERNET
    else -> SyncState.IN_SYNC
}

/** In sync goes amber past 5 ms, as the badge does. The rest keep their colour: Privacy mode is a choice, never a fault, and Holding stays the station's. */
fun lookOf(s: SyncState, errMs: Double) = if (s == SyncState.IN_SYNC && !(errMs <= 5.0)) SyncLook.WARN else s.look

/** "In sync ±3.2 ms · GPS", for the displays that show an album. Nothing to add where there's no figure. */
fun albumWords(s: SyncState, figure: String) = s.words + (if (figure.isEmpty() || s.look == SyncLook.DANGER) "" else " $figure") + if (s == SyncState.IN_SYNC) " · GPS" else ""

/** The track with "artist · set" under it, or the set with its artist when no track is named. */
fun playerWords(track: String?, set: String?, artist: String?): Pair<String, String> {
    val a = artist?.ifBlank { null }; val s = set?.ifBlank { null }; val t = track?.ifBlank { null }
    return if (t != null) t to listOfNotNull(a, s).joinToString(" · ") else (s ?: "Brocast Radio") to (a ?: "")
}

/** The redraw rule: at once for another state or colour, else only once the ± has been a whole step away for 10 s. Never every second. */
class RedrawRule {
    private var shown: Any? = null
    private var step = 0
    private var next = 0
    private var since = 0L

    fun due(state: Any, errMs: Double, nowMs: Long): Boolean {
        val s = stepOf(errMs)
        if (state != shown) { shown = state; step = s; next = s; return true }
        if (s == step) { next = s; return false }
        if (s != next) { next = s; since = nowMs; return false }
        if (nowMs - since < HOLD_MS) return false
        step = s
        return true
    }

    companion object {
        const val HOLD_MS = 10_000L
        private val STEPS = doubleArrayOf(1.0, 2.0, 5.0, 10.0, 20.0)
        fun stepOf(ms: Double) = if (ms.isNaN()) -1 else STEPS.count { ms > it }
    }
}
