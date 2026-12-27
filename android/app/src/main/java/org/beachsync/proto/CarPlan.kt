package org.beachsync.proto

/*
 * Brocast on a car's screen (docs/car.md, question 44): what its list holds, what each line says, who may read it, and what a spoken request means. The player
 * Android keeps in the shade after Stop asks the same questions. Plain Kotlin, tested in simtest; CarService.kt does it.
 */
object CarPlan {
    /** The list's top, its one tab, and the list Android's shade asks for: a single line to play again. */
    const val ROOT = "brocast"
    const val STATIONS = "stations"
    const val AGAIN = "again"
    /** A car shows a short list only, and nobody should scroll while driving. */
    const val MOST = 12

    /** A station this phone knows. [last]: "today", "last Friday". */
    class Station(val key: String, val name: String, val last: String)
    class Line(val id: String, val title: String, val under: String)

    fun idOf(key: String) = "station/$key"
    fun keyOf(id: String?): String? = id?.removePrefix("station/")?.takeIf { it != id && it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }

    /** The station in use first, then the others, newest first. [now]: the set and artist on air there, if this phone knows. */
    fun lines(here: String, known: List<Station>, hereName: String, now: Pair<String, String>?, most: Int = MOST): List<Line> {
        if (here.isEmpty()) return emptyList()
        val first = Line(idOf(here), hereName, now?.let { (set, artist) -> listOf(set, artist).filter { it.isNotBlank() }.joinToString(" · ") }?.ifEmpty { null } ?: "Play")
        return listOf(first) + known.filter { it.key != here }.distinctBy { it.key }.take(most - 1).map { Line(idOf(it.key), it.name, "Last heard ${it.last}") }
    }

    private val FILLER = setOf("play", "listen", "to", "the", "some", "a", "music", "station", "radio", "on", "in", "brocast", "please")
    private fun words(s: String): List<String> {
        val all = s.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }
        return all.filter { it !in FILLER }.ifEmpty { if (all.all { it in FILLER }) emptyList() else all }
    }

    /** The station a spoken request names, or null for "some music", "Brocast" or a name this phone doesn't know: then it's the station in use. */
    fun asked(said: String?, known: List<Station>): Station? {
        val q = words(said.orEmpty()).ifEmpty { return null }
        return known.firstOrNull { words(it.name) == q }
            ?: known.firstOrNull { s -> words(s.name).let { n -> n.isNotEmpty() && q.containsAll(n) } }
            ?: known.firstOrNull { s -> words(s.name).containsAll(q) }
    }

    /**
     * Who may read the list and press Play: Brocast itself, Android's own parts ([system]), and the apps known to run a car's screen, a watch or a voice, by the
     * certificate that signed them ([prints], SHA-256 in hex). Any other app gets nothing: which stations somebody listens to is their own business.
     */
    fun allowed(pkg: String, own: Boolean, system: Boolean, prints: Collection<String>) = own || system || KNOWN[pkg].orEmpty().any { it in prints }

    // From Google's own sample player (android/uamp, allowed_media_browser_callers.xml, read 27 Dec 2026): the release certificates only.
    private val KNOWN = mapOf(
        "com.google.android.projection.gearhead" to listOf(   // Android Auto
            "fdb00c43dbde8b51cb312aa81d3b5fa17713adb94b28f598d77f8eb89daceedf", "1ca8dcc0bed3cbd872d2cb791200c0292ca9975768a82d676b8b424fb65b5295"),
        "com.google.android.googlequicksearchbox" to listOf("f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"),   // the voice
        "com.google.android.wearable.app" to listOf("85cd5973541be6f477d847a0bcc6aa2527684b819cd5968529664cb07157b6fe"),   // a watch
    )

    /** Why the music can't start from here, in words a driver can take in at a glance. */
    enum class Cant(val say: String) {
        NO_STATION("Open Brocast on your phone and choose a station first."),
        TESTING("Brocast is running a test on your phone. Try again when it’s done."),
        PHONE("Android wants you to start this on the phone. Open Brocast there and press Play."),
    }

    /** The player's two lines before there's music: the station, and what it's waiting for. Null once there's a set to name. */
    fun waiting(clock: Boolean, music: Boolean): String? = if (!music) "Getting the music" else if (!clock) "Finding the exact time" else null

    /**
     * Said in the car in place of "In sync": the sound goes to the car in Android Auto's own way, which takes a time nobody has measured, so Brocast can't say it
     * keeps time with the phones around it.
     */
    const val DELAY = "Live · the car’s delay isn’t measured"

    /** The heart: sent, it's a tick for as long as the station takes no other. */
    const val SENT_MS = 3_000L
    fun heart(sentAtMs: Long, nowMs: Long) = if (sentAtMs != 0L && nowMs - sentAtMs in 0 until SENT_MS) "Sent" else "Send love"
}
