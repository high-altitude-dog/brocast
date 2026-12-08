package org.beachsync.proto

/** Test-bench settings go back to their defaults after a device reboot, so a forgotten Peer-only or channel setting can't linger. Plain Kotlin, tested in simtest/. */
object BenchReset {
    /** The prefs keys that belong to the test bench. User settings (including Use satellites, user decision 6 Dec), identity and the library are not here. */
    val KEYS = listOf("policy", "stream", "url", "pitch", "lag", "channel", "nudgeManual", "nudgePeriod")

    /** True when the boot count differs from the one last seen. No last-seen value (first run, or an update from before this) never resets. */
    fun shouldReset(bootCount: Int, lastSeen: Int): Boolean = lastSeen >= 0 && bootCount >= 0 && bootCount != lastSeen
}
