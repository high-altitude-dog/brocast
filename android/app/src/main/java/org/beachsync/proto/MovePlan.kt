package org.beachsync.proto

/*
 * Brocast under a new app id (BL-252, docs/moving.md): Android sees a new app, so the old one hands over the listener's name, a station made here, the settings
 * and the music. This is what goes and what the pages say. Plain Kotlin, tested in simtest; MoveOut.kt is the old app's half and MoveIn.kt the new one's.
 *
 * The one rule: a name and a station are never on the air from both apps. The old app stops for good before the new one starts with either.
 */
object MovePlan {
    /** What the old app keeps, by where it is: its private files, its settings, what it wrote for the listener, the sets. */
    enum class Root { FILES, PREFS, KEPT, MUSIC }

    /** The old app: as ever, stopped while the new one copies (and can still be told to go on), or stopped for good. */
    enum class Out { HERE, GOING, GONE }

    /** The new app: not asked yet; copying; copied, and to be put in its place; fetching the music; done; or the listener began afresh. */
    enum class Step { ASK, COPY, PLACE, MUSIC, DONE, FRESH }

    /**
     * Whether a file goes along. Never the secrets: they're sealed with a key that can't leave the old app, so they're handed over opened, in memory. Nor the
     * mesh store's CORESTORE, which ties the store to its place on this phone's disk: a copy is refused with it, and without it the new app makes its own.
     */
    fun goes(root: Root, path: String): Boolean {
        if (!safe(path)) return false
        val top = path.substringBefore('/'); val name = path.substringAfterLast('/')
        if (name.endsWith(".tmp")) return false
        return when (root) {
            Root.FILES -> !(top.endsWith(".key") || top.endsWith(".key.before") || top.startsWith("mesh-identity.") || top == "stops" || top == "profileInstalled" || top.startsWith("countries-") ||
                path == "mesh-store/CORESTORE" || path == "mesh-store/db/LOCK")
            Root.PREFS -> name.endsWith(".xml") && '/' !in path && name !in listOf("move.xml", "stops.xml", "release.xml", "WebViewChromiumPrefs.xml")
            Root.KEPT -> path == "goosebumps.csv" || top == "sessions"
            Root.MUSIC -> true   // SharedLibrary.sets has chosen
        }
    }

    /** A path under its root, and nowhere else. */
    fun safe(path: String) = path.isNotEmpty() && !path.startsWith("/") && '\\' !in path && '\u0000' !in path && path.split('/').none { it.isEmpty() || it == "." || it == ".." }

    /** The room a copy needs: all of it at once for the private files, one set at a time for the music, and some to spare. */
    fun room(files: Long, largestSet: Long) = files + largestSet + SPARE
    private const val SPARE = 50_000_000L

    class Page(val happened: String, val means: String, val first: String?, val second: String? = null, val note: String? = null)

    fun size(bytes: Long) = if (bytes >= 950_000_000L) "%.1f GB".format(java.util.Locale.ROOT, bytes / 1e9) else "${maxOf(1L, (bytes + 500_000) / 1_000_000)} MB"

    // The new app.
    fun offer(station: Boolean, sets: Int, bytes: Long) = Page(
        "Carry on as you?",
        "The Brocast you had is still on this phone. Your name, ${if (station) "your station, " else ""}your settings and your moments can move into this one" +
            (if (sets > 0) ", with ${if (sets == 1) "the set" else "the $sets sets"} it has here (${size(bytes)})" else "") + ". Nothing leaves the phone.",
        "Move everything", "Start fresh", "The old one stops, and any music in it.",
    )
    fun fresh(station: Boolean) = Page(
        "Start as somebody new?",
        "This Brocast gets a name of its own. The old one stays as it is${if (station) ", with your station" else ""}. You won’t be asked again.",
        "Go back", "Start fresh",
    )
    /** What a new install finds beside it: no older Brocast (or one signed by somebody else), one too old to hand over, one that can, or one that has already. */
    enum class Beside { NONE, OLDER, READY, GONE }
    val UPDATE = Page("Update the old one first", "The Brocast you had is still on this phone, but it’s too old to hand over your name, settings and music. Update it the way you installed it, then come back here.", "Look again", "Start fresh")
    val NO_ANSWER = Page("No answer", "The Brocast you had is still on this phone, and didn’t answer. Open it once, then come back here to take your name, settings and music along.", "Try again", "Start fresh")
    val COPYING = Page("Moving in", "Your name, settings and what belongs to them. The old Brocast has stopped.", null, "Stop, and leave it there")
    val PLACING = Page("Moving in", "Nearly there.", null)
    fun music(done: Int, of: Int) = Page("Your music", if (of == 0) "Looking for your sets." else "${if (done >= of) "All" else "$done of"} $of files are here. Each one moves, so it takes no more room than before.", null, null, "Keep Brocast open.")

    enum class Cant { BUSY, ROOM, SILENT, STOPPED, BROKE }
    /** [music]: everything else has moved already. */
    fun cant(why: Cant, short: Long = 0L, music: Boolean = false) = when (why) {
        Cant.BUSY -> Page("Not just now", "The old Brocast is giving your station to a co-host, or getting one. Finish that first.", "Try again", "Later")
        Cant.ROOM -> Page("Not enough room", "This phone needs ${size(short)} more free ${if (music) "to move the next set. Everything else is here." else "for the move. Nothing has changed."}", "Try again", "Later")
        Cant.SILENT -> Page("No answer", "The old Brocast didn’t answer. Open it once, come back here, and try again. ${if (music) "Everything but the music is here." else "Nothing has changed."}", "Try again", "Later")
        Cant.STOPPED -> Page("It went on there", "The old Brocast was told to carry on, so nothing has moved.", "Try again", "Later")
        Cant.BROKE -> Page("It stopped half-way", "Nothing is lost. Try again, and it goes on from where it was.", "Try again", "Later")
    }

    // The old app.
    val GOING = Page("Moving out", "The new Brocast on this phone is taking over your name, settings and music. This one has stopped.", null, "Go on here instead")
    fun gone(left: Int, newHere: Boolean) = when {
        !newHere -> Page("Brocast has moved", "Your name and settings went to the new Brocast, which isn’t on this phone any more. This one can’t start again. A new Brocast can have your name back with its 24 words.", null, "Remove this one")
        left > 0 -> Page("Brocast has moved", "Your music is still on its way. Open the new one and leave it open until it says it’s done.", "Open Brocast")
        else -> Page("Brocast has moved", "Everything is in the new one. This old one does nothing any more.", "Open Brocast", "Remove this one")
    }
}
