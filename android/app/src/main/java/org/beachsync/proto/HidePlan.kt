package org.beachsync.proto

/*
 * "Hide this station" (question 18): a station whose name or music somebody doesn't want to see is gone from their own lists, and nobody else's. No word filter
 * and no judge. Plain Kotlin, tested in simtest; HiddenStations.kt keeps it.
 */
object HidePlan {
    class Hidden(val key: String, val name: String)

    /** More than anybody hides by hand; the oldest go first. */
    const val MOST = 500

    fun write(all: List<Hidden>) = all.joinToString("\n") { "${it.key} ${it.name.replace('\n', ' ')}" }
    fun read(text: String?): List<Hidden> = text.orEmpty().lines().mapNotNull { line ->
        val key = line.substringBefore(' ')
        if (key.length == 64 && key.all { it in '0'..'9' || it in 'a'..'f' }) Hidden(key, line.substringAfter(' ', "")) else null
    }.distinctBy { it.key }

    fun hide(all: List<Hidden>, key: String, name: String): List<Hidden> {
        val k = key.trim().lowercase()
        return (listOf(Hidden(k, name)) + all.filter { it.key != k }).take(MOST)
    }
    fun show(all: List<Hidden>, key: String) = all.filter { it.key != key.trim().lowercase() }

    fun count(n: Int) = if (n == 1) "1 hidden station" else "$n hidden stations"
    const val WHAT = "It goes from the lists on this phone, and this phone stops telling others about it. The station isn’t told. You can bring it back at the foot of this page, and its code still opens it."
}
