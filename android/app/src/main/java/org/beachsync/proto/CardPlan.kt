package org.beachsync.proto

// The one card slot on Home (hand-off 91 §5, BL-190; hand-off 95, BL-206): which card shows now. Plain Kotlin, tested in simtest.

/**
 * NEW_NAME, RENAMED and QUIET are about the station. AGAIN follows SATELLITES once they've made the time tight. The other five are in the order they come:
 * each at the moment it helps, one at a time.
 */
enum class HomeCard { NEW_NAME, RENAMED, QUIET, AGAIN, TOGETHER, SATELLITES, SHOW_CODE, KEPT_PLAYING, COUNTRY }

/** What the listener has said to a card: [done] ends it, Not now waits a week, and twice is for good. */
class CardNote(val done: Boolean = false, val no: Int = 0, val untilMs: Long = 0L) {
    /** A wait longer than a week means that the phone's clock went back: it's over. */
    fun open(nowMs: Long) = !done && no < 2 && (nowMs >= untilMs || untilMs - nowMs > WAIT_MS)
    fun notNow(nowMs: Long) = CardNote(done, no + 1, nowMs + WAIT_MS)
    fun ended() = CardNote(true, no, untilMs)
    override fun toString() = "${if (done) 1 else 0}:$no:$untilMs"

    companion object {
        const val WAIT_MS = 7L * 24 * 3600 * 1000
        fun parse(text: String): CardNote? = text.split(':').takeIf { it.size == 3 }?.let { p -> CardNote(p[0] == "1", p[1].toIntOrNull() ?: return null, p[2].toLongOrNull() ?: return null) }
    }
}

class CardFacts(
    val nowMs: Long,
    val heardS: Double, val listenedS: Double,                 // sound in this run, 0 when nothing plays; and ever
    val firstSession: Boolean, val shown: Set<HomeCard>,       // shown in this run so far
    val passedOver: Set<HomeCard>,                             // left unanswered in this run while another waited
    val current: HomeCard?, val currentForS: Double,
    val errMs: Double?, val satellites: Boolean,               // how loose the time is; satellites on and allowed
    val satellitesJustGiven: Boolean,
    val station: Boolean,
    val returned: Boolean, val notices: Boolean,               // back in the app after leaving it playing; notifications allowed
    val countryOpen: Boolean, val day: Int,                    // never asked about the country; days since the first sound, 0 on the day itself
    val newName: Boolean, val renamed: Boolean, val quiet: Boolean,
    val note: (HomeCard) -> CardNote,
)

private const val TIGHT_MS = 5.0
private const val UNANSWERED_S = 300.0      // then another card that's waiting may have the place
private const val FIRST_SESSION = 2
private val ASKING = listOf(HomeCard.TOGETHER, HomeCard.SATELLITES, HomeCard.SHOW_CODE, HomeCard.KEPT_PLAYING, HomeCard.COUNTRY)

private fun due(c: HomeCard, f: CardFacts) = f.note(c).open(f.nowMs) && c !in f.passedOver && when (c) {
    HomeCard.TOGETHER -> f.heardS >= 20
    HomeCard.SATELLITES -> f.heardS >= 60 && !f.satellites && f.errMs != null && f.errMs > TIGHT_MS
    HomeCard.SHOW_CODE -> f.heardS > 0 && f.listenedS >= 600 && f.station
    HomeCard.KEPT_PLAYING -> f.heardS > 0 && f.returned && !f.notices
    HomeCard.COUNTRY -> f.heardS > 0 && f.countryOpen && f.day >= 1
    else -> false
}

/** The card for the slot, or null. The station's own cards come first and don't count towards the first session's two. */
fun pickCard(f: CardFacts): HomeCard? {
    if (f.newName) return HomeCard.NEW_NAME
    if (f.renamed) return HomeCard.RENAMED
    if (f.quiet && f.note(HomeCard.QUIET).open(f.nowMs)) return HomeCard.QUIET
    if (f.satellitesJustGiven && f.heardS > 0 && f.satellites && f.errMs != null && f.errMs <= TIGHT_MS) return HomeCard.AGAIN
    val waiting = ASKING.filter { due(it, f) }
    val current = f.current?.takeIf { it in waiting }
    val next = waiting.firstOrNull { it != current && (!f.firstSession || it in f.shown || f.shown.count { s -> s in ASKING } < FIRST_SESSION) }
    return if (current != null && (f.currentForS < UNANSWERED_S || next == null)) current else next
}

/**
 * Whether a station has gone quiet (h95 §5): nothing from it for a day, of which this phone was online with the engine running for an hour or more. Fed about
 * once a second; [heardMs] is when a phone of this station, or its own heartbeat, was last there.
 */
class QuietWatch(var heardMs: Long = 0L, var onlineS: Double = 0.0) {
    private var lastMs = 0L
    fun tick(nowMs: Long, heard: Boolean, online: Boolean) {
        val step = if (lastMs in 1 until nowMs) minOf(nowMs - lastMs, 5000L) / 1000.0 else 0.0
        lastMs = nowMs
        if (heard || heardMs == 0L || heardMs > nowMs) { heardMs = nowMs; onlineS = 0.0 } else if (online) onlineS += step
    }
    fun quiet(nowMs: Long) = heardMs > 0 && nowMs - heardMs >= 24L * 3600 * 1000 && onlineS >= 3600
}
