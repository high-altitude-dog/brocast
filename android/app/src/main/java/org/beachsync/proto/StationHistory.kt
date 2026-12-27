package org.beachsync.proto

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every station the person has listened to, in stations.txt in the music folder (so it survives an uninstall and can be edited by hand).
 * One line each, newest first:
 *   brocast://station/<key>[?relay=<key>]  OPAL JACKFRUIT FINCH  last 2026-11-25 01:12  first 2026-11-23 19:50[  was <old key> 2026-12-26 04:30]
 * Reading takes the first brocast://station/ token on a line and ignores anything it can't understand. The nym is only for the reader;
 * it's worked out again from the key.
 */
class StationEntry(val key: String, val relay: String?, val nym: String?, val last: String, val first: String,
    /** Keys the station had before, newest first, each with when it changed (hand-off 95 §3). */
    val was: List<Pair<String, String>> = emptyList()) {
    val link get() = "brocast://station/$key" + (relay?.let { "?relay=$it" } ?: "")
}

object StationHistory {
    private const val FILE = "stations.txt"
    private val LINK = Regex("brocast://station/([0-9a-fA-F]{64})/?(?:\\?relay=([0-9a-fA-F]{64}))?")
    private val LAST = Regex("last (\\d{4}-\\d{2}-\\d{2}(?: \\d{2}:\\d{2})?)")
    private val FIRST = Regex("first (\\d{4}-\\d{2}-\\d{2}(?: \\d{2}:\\d{2})?)")
    private val WAS = Regex(" was ([0-9a-f]{64}) (\\d{4}-\\d{2}-\\d{2}(?: \\d{2}:\\d{2})?)")
    private val lock = Any()

    @Volatile private var words: NymWords? = null
    private fun words(ctx: Context): NymWords? = words ?: runCatching {
        NymWords.parse(ctx.assets.open("nym-words.json").bufferedReader().use { it.readText() })
    }.getOrNull()?.also { words = it }

    /** The nym of a station key, in capitals, or null if it can't be worked out. */
    fun nym(ctx: Context, key: String): String? = words(ctx)?.let { nymOfHexKey(key, it) }

    /** A person's, from their key: this phone's own name before the engine has said it. */
    fun person(ctx: Context, key: String): String? = words(ctx)?.let { nymOfHexKey(key, it, ::nymOfPerson) }

    /** Parses the file's text; bad lines are skipped. */
    fun parse(text: String, nymOf: (String) -> String?): List<StationEntry> = text.lines().mapNotNull { line ->
        val m = LINK.find(line) ?: return@mapNotNull null
        val key = m.groupValues[1].lowercase()
        val now = stamp(System.currentTimeMillis())
        val last = LAST.find(line)?.groupValues?.get(1) ?: FIRST.find(line)?.groupValues?.get(1) ?: now
        StationEntry(key, m.groupValues[2].lowercase().ifEmpty { null }, nymOf(key), last, FIRST.find(line)?.groupValues?.get(1) ?: last,
            WAS.findAll(line).map { it.groupValues[1] to it.groupValues[2] }.toList())
    }

    private fun stamp(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    /** The history, newest first. Reads a small file; call off the UI thread when convenient. */
    fun load(ctx: Context): List<StationEntry> = synchronized(lock) {
        val f = File(SharedLibrary.dir(ctx), FILE)
        val nymOf = { k: String -> nym(ctx, k) }
        runCatching { if (f.isFile) parse(f.readText(), nymOf) else emptyList() }.getOrDefault(emptyList())
    }

    private fun write(dir: File, all: List<StationEntry>) {
        val f = File(dir, FILE)
        val tmp = File(dir, "$FILE.tmp")
        tmp.writeText(all.joinToString("\n", postfix = if (all.isEmpty()) "" else "\n") { e ->
            "${e.link}  ${e.nym ?: "-"}  last ${e.last}  first ${e.first}" + e.was.joinToString("") { "  was ${it.first} ${it.second}" } })
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** The station [from] is [to] now (its key changed): the new entry takes the old one's place and its dates, and remembers it. Runs in the background. */
    fun renamed(ctx: Context, from: String, to: String, relay: String?) {
        val app = ctx.applicationContext
        Thread {
            runCatching {
                synchronized(lock) {
                    val dir = SharedLibrary.dir(app)
                    val nymOf = { x: String -> nym(app, x) }
                    val list = File(dir, FILE).let { if (it.isFile) parse(it.readText(), nymOf) else emptyList() }
                    val old = list.firstOrNull { it.key == from }
                    val now = stamp(System.currentTimeMillis())
                    val had = list.firstOrNull { it.key == to }
                    val e = StationEntry(to, had?.relay ?: relay?.ifEmpty { null } ?: old?.relay, nymOf(to), old?.last ?: now, old?.first ?: had?.first ?: now,
                        (listOf(from to now) + old?.was.orEmpty() + had?.was.orEmpty()).distinctBy { it.first }.filter { it.first != to })
                    val at = list.indexOfFirst { it.key == from }.let { if (it < 0) 0 else it }
                    write(dir, list.toMutableList().apply { add(at, e) }.filter { it === e || (it.key != from && it.key != to) })
                }
            }
        }.start()
    }

    /** The station that [key] has become, if this phone followed the change; else null. */
    fun nowOf(ctx: Context, key: String): StationEntry? = load(ctx).firstOrNull { e -> e.key != key && e.was.any { it.first == key } }

    /** Takes a station out of the list (swipe left): rewrites stations.txt without it. */
    fun remove(ctx: Context, key: String) {
        val app = ctx.applicationContext
        synchronized(lock) {
            runCatching {
                val dir = SharedLibrary.dir(app)
                val f = File(dir, FILE)
                if (!f.isFile) return
                write(dir, parse(f.readText()) { x: String -> nym(app, x) }.filter { it.key != key.lowercase() })
            }
        }
    }

    /** "last Friday", "yesterday", "today" or "12 Nov" for a stored "yyyy-MM-dd[ HH:mm]" stamp. */
    fun lastWords(stamp: String): String = runCatching {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(stamp.take(10))!!
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()))!!
        val days = ((today.time - day.time) / 86_400_000L).toInt()
        when {
            days <= 0 -> "today"
            days == 1 -> "yesterday"
            days < 7 -> "last " + SimpleDateFormat("EEEE", Locale.getDefault()).format(day)
            else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(day)
        }
    }.getOrDefault(stamp.take(10))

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
                    val fresh = StationEntry(k, relay?.lowercase()?.takeIf { Regex("[0-9a-f]{64}").matches(it) } ?: prev?.relay, nymOf(k), now, prev?.first ?: now, prev?.was.orEmpty())
                    val all = listOf(fresh) + old.filter { it.key != k }
                    write(dir, all)
                }
            }
        }.start()
    }
}

/**
 * What stations call themselves, by key: from their own signed set lists, so only the station can have said it. A station that says nothing goes by the name
 * its key gives it. Kept, so that the name is there before the list has come.
 */
object StationNames {
    private val names = androidx.compose.runtime.mutableStateMapOf<String, String>()
    private var read = false

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("stationNames", Context.MODE_PRIVATE)

    /** Once, on the main thread before the first screen. */
    fun load(ctx: Context) { if (!read) { read = true; prefs(ctx).all.forEach { (k, v) -> if (v is String && v.isNotEmpty()) names[k] = v } } }

    fun of(key: String): String? = names[key.trim().lowercase()]

    /** From any thread. */
    fun take(ctx: Context, key: String, said: String) {
        val name = OwnStationPlan.nameFrom(said)
        if (key.isEmpty() || names[key].orEmpty() == name) return
        prefs(ctx).edit().apply { if (name.isEmpty()) remove(key) else putString(key, name) }.apply()
        if (name.isEmpty()) names.remove(key) else names[key] = name
    }
}
