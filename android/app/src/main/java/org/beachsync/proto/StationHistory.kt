package org.beachsync.proto

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every station the person has listened to, in stations.txt in the music folder (so it survives an uninstall and can be edited by hand).
 * One line each, newest first:
 *   brocast://station/<key>[?relay=<key>]  OPAL JACKFRUIT FINCH  last 2026-11-25 01:12  first 2026-11-23 19:50
 * Reading takes the first brocast://station/ token on a line and ignores anything it can't understand. The nym is only for the reader;
 * it's worked out again from the key.
 */
class StationEntry(val key: String, val relay: String?, val nym: String?, val last: String, val first: String) {
    val link get() = "brocast://station/$key" + (relay?.let { "?relay=$it" } ?: "")
}

object StationHistory {
    private const val FILE = "stations.txt"
    private val LINK = Regex("brocast://station/([0-9a-fA-F]{64})/?(?:\\?relay=([0-9a-fA-F]{64}))?")
    private val LAST = Regex("last (\\d{4}-\\d{2}-\\d{2}(?: \\d{2}:\\d{2})?)")
    private val FIRST = Regex("first (\\d{4}-\\d{2}-\\d{2}(?: \\d{2}:\\d{2})?)")
    private val lock = Any()

    @Volatile private var words: NymWords? = null
    private fun words(ctx: Context): NymWords? = words ?: runCatching {
        NymWords.parse(ctx.assets.open("nym-words.json").bufferedReader().use { it.readText() })
    }.getOrNull()?.also { words = it }

    /** The nym of a station key, in capitals, or null if it can't be worked out. */
    fun nym(ctx: Context, key: String): String? = words(ctx)?.let { nymOfHexKey(key, it) }

    /** Parses the file's text; bad lines are skipped. */
    fun parse(text: String, nymOf: (String) -> String?): List<StationEntry> = text.lines().mapNotNull { line ->
        val m = LINK.find(line) ?: return@mapNotNull null
        val key = m.groupValues[1].lowercase()
        val now = stamp(System.currentTimeMillis())
        val last = LAST.find(line)?.groupValues?.get(1) ?: FIRST.find(line)?.groupValues?.get(1) ?: now
        StationEntry(key, m.groupValues[2].lowercase().ifEmpty { null }, nymOf(key), last, FIRST.find(line)?.groupValues?.get(1) ?: last)
    }

    private fun stamp(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    /** The history, newest first. Reads a small file; call off the UI thread when convenient. */
    fun load(ctx: Context): List<StationEntry> = synchronized(lock) {
        val f = File(SharedLibrary.dir(ctx), FILE)
        val nymOf = { k: String -> nym(ctx, k) }
        runCatching { if (f.isFile) parse(f.readText(), nymOf) else emptyList() }.getOrDefault(emptyList())
    }

    /** Notes that this station is being listened to now: moves it to the top, keeps its first date, keeps a relay if the link had one. Runs in the background. */
    fun record(ctx: Context, key: String, relay: String?) {
        val k = key.trim().lowercase()
        if (!Regex("[0-9a-f]{64}").matches(k)) return
        val app = ctx.applicationContext
        Thread {
            runCatching {
                synchronized(lock) {
                    val dir = SharedLibrary.dir(app)
                    val f = File(dir, FILE)
                    val nymOf = { x: String -> nym(app, x) }
                    val old = if (f.isFile) parse(f.readText(), nymOf) else emptyList()
                    val prev = old.firstOrNull { it.key == k }
                    val now = stamp(System.currentTimeMillis())
                    val fresh = StationEntry(k, relay?.lowercase()?.takeIf { Regex("[0-9a-f]{64}").matches(it) } ?: prev?.relay, nymOf(k), now, prev?.first ?: now)
                    val all = listOf(fresh) + old.filter { it.key != k }
                    val tmp = File(dir, "$FILE.tmp")
                    tmp.writeText(all.joinToString("\n", postfix = "\n") { "${it.link}  ${it.nym ?: "-"}  last ${it.last}  first ${it.first}" })
                    if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                }
            }
        }.start()
    }
}
