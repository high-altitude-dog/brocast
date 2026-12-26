package org.beachsync.proto

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * One station on the mesh's list (hand-offs 60 and 62; docs/station-directory.md). The record behind it is signed by the station's [key], but all it says
 * is the station's own word and anyone can list any name, so [nym] (the key's words) is always shown with [name]. [told] is how many different
 * networks told this phone of it. [backAtS] (Unix s) is when a station that is off air means to be back, if it said.
 */
class ListedStation(val key: String, val nym: String, val name: String, val line: String?, val tags: List<String>, val rgb: Int?, val country: String?, val onAir: Boolean, val backAtS: Long?, val told: Int) {
    /** Whether [q] is found in its name, its words, its line or its tags. */
    fun matches(q: String): Boolean = q.isBlank() || q.trim().lowercase().split(' ').filter { it.isNotEmpty() }.all { w ->
        name.lowercase().contains(w) || nym.lowercase().contains(w) || line?.lowercase()?.contains(w) == true || tags.any { it.contains(w) }
    }
}

/** What the engine last said of the stations on the mesh, while Find a station is open. Written on the engine's event thread, read by the screen. */
object StationList {
    /** [looking]: a look is under way. [total]: how many there are, of which [stations] are the first 100. */
    class View(val looking: Boolean, val total: Int, val stations: List<ListedStation>)

    var view by mutableStateOf<View?>(null)
        private set

    fun clear() { view = null }

    fun take(j: JSONObject) {
        val a = j.optJSONArray("stations")
        val list = (0 until (a?.length() ?: 0)).mapNotNull { i ->
            val s = a?.optJSONObject(i) ?: return@mapNotNull null
            fun str(k: String) = if (s.isNull(k)) null else s.optString(k).ifEmpty { null }
            val key = str("key")?.takeIf { Regex("^[0-9a-f]{64}$").matches(it) } ?: return@mapNotNull null
            ListedStation(
                key, str("nym") ?: return@mapNotNull null, str("name") ?: return@mapNotNull null, str("line"),
                s.optJSONArray("tags")?.let { t -> (0 until t.length()).map { t.optString(it) } }.orEmpty(),
                str("color")?.takeIf { Regex("^#[0-9A-Fa-f]{6}$").matches(it) }?.drop(1)?.toInt(16), str("cc"),
                s.optBoolean("onAir", true), if (s.isNull("backAt")) null else s.optLong("backAt").takeIf { it > 0 }, s.optInt("told"),
            )
        }
        view = View(j.optBoolean("looking"), j.optInt("total", list.size), list)
    }
}
