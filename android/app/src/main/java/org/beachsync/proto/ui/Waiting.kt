package org.beachsync.proto.ui

/**
 * What listeners don't get yet (docs/test-features.md, section 2): each waits for one check on a real phone, and shows only while Test features are on. Once a piece has
 * passed, say so here and it's in everybody's app; nothing else needs changing. New work goes straight into the app, or gets a line here, never a question of its own.
 */
enum class Waiting(private val passed: Boolean) {
    /** The player on the lock screen, and Brocast over it. With music, and unlocking again. */
    LOCK(false),
    /** The screen may go dark while music plays. Android may then slow the network and the satellites: a run of 30 minutes with it off (question 29). */
    SLEEP(false),
    /** A station that changes its name, or has been away for a day: what Home says then. */
    NEW_NAME(false),
    /** 3, 5, 6 or 7 beats in a bar. With a set that has them. */
    METRE(false),
    /** A station made on this phone. One whole broadcast. */
    OWN_STATION(false),
    /** Brocast in a car's list of players (Android Auto), and in the shade after Stop. It needs [LOCK], whose player it is. A real car, or Google's test screen. */
    CAR(false);

    val on get() = passed || TestFeatures.on
    companion object {
        val car get() = CAR.on && LOCK.on
        val ownStation get() = OWN_STATION.on && !org.beachsync.proto.ReleaseNews.off(org.beachsync.proto.ReleaseNews.OWN_STATION)
    }
}
