package org.beachsync.proto

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the release list says to this version of the app (docs/release-list.md; pears/engine/releases.js, which checks its signatures): there's a newer
 * version, or this one was withdrawn, and which features to turn off. Kept, so a feature that is off is off from the next start on, before the engine
 * is up. It never stops the music, installs anything, or follows a link from the list: the only page it opens is the one in [PAGE] or [PLAY_PAGE].
 */
object ReleaseNews {
    class News(val n: Long, val expired: Boolean, val newest: String?, val sha256: String?, val withdrawn: String?, val off: Set<String>)

    // The features a list can name. Anything else in it is ignored.
    const val BLOSSOM = "blossom"
    const val TIME = "time"            // borrowed flowtime, both ways
    const val REACTIONS = "reactions"
    const val FIND = "find"            // the list of stations
    const val OWN_STATION = "own-station"

    private const val PAGE = "https://github.com/high-altitude-dog/brocast/releases"
    private const val PLAY_PAGE = "https://play.google.com/store/apps/details?id="   // the Play edition: Play lets no app fetch its own update elsewhere
    private const val PREFS = "release"

    var news by mutableStateOf<News?>(null)
        private set
    /** When the card about a withdrawn version was last put away (Unix ms), or 0. It's back a day later. */
    @Volatile var putAwayMs = 0L
        private set
    fun notNow(ctx: Context) { putAwayMs = System.currentTimeMillis(); ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("notNow", putAwayMs).apply() }
    private var loaded = false

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getInt("code", -1) != BuildConfig.VERSION_CODE) return   // said to another version, before an update
        putAwayMs = p.getLong("notNow", 0L)
        p.getString("news", null)?.let { t -> runCatching { news = read(JSONObject(t)) } }
    }

    /** Event 113 from the engine. */
    @Synchronized
    fun take(ctx: Context, j: JSONObject) {
        load(ctx)
        if (j.optInt("code") != BuildConfig.VERSION_CODE) return
        val was = news
        val now = read(j)
        if (was != null && now.n < was.n) return
        news = now
        if (was?.withdrawn == null && now.withdrawn != null) putAwayMs = 0L
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("code", BuildConfig.VERSION_CODE).putString("news", j.toString()).putLong("notNow", putAwayMs).apply()
        Log.i("BeachSync", "Release list ${now.n}: newest ${now.newest ?: "is this one"}${if (now.withdrawn != null) ", this version withdrawn" else ""}${if (now.off.isNotEmpty()) ", off: ${now.off}" else ""}")
    }

    private fun read(j: JSONObject): News {
        val t = if (j.isNull("newest")) null else j.optJSONObject("newest")
        val off = j.optJSONArray("off") ?: JSONArray()
        return News(j.optLong("n"), j.optBoolean("expired"), t?.optString("name"), t?.optString("sha256"), if (j.isNull("withdrawn")) null else j.optString("withdrawn").ifEmpty { null }, (0 until off.length()).map { off.optString(it) }.toSet())
    }

    /** Whether the list turns [feature] off in this version. Safe on any thread but the audio one. */
    fun off(feature: String): Boolean = news?.off?.contains(feature) == true

    fun openPage(ctx: Context) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(if (BuildConfig.PLAY) PLAY_PAGE + ctx.packageName else PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
