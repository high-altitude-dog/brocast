package org.beachsync.proto

import java.util.Locale

/*
 * What Brocast keeps when it stopped without being asked (R6): what goes in a report, what never does, and when to say so.
 * Plain Kotlin, tested in simtest. StopNews.kt gathers and shows it. Nothing is sent by itself, to anybody.
 */

/** [FAULT]: a fault in the app's own code. [ENGINE]: in its native parts. [STUCK]: it stopped answering and Android closed it. */
enum class StopKind { FAULT, ENGINE, STUCK }

/** One stop, as its file's name says it. [upS]: seconds since the app had started, or -1 where nobody knows. */
class Stop(val atMs: Long, val kind: StopKind, val upS: Long) {
    val name get() = "stop-$atMs-${kind.name}-$upS.txt"

    companion object {
        private val NAME = Regex("stop-(\\d{1,15})-([A-Z]+)-(-?\\d{1,9})\\.txt")
        fun of(name: String): Stop? {
            val m = NAME.matchEntire(name) ?: return null
            return Stop(m.groupValues[1].toLong(), StopKind.entries.firstOrNull { it.name == m.groupValues[2] } ?: return null, m.groupValues[3].toLong())
        }
    }
}

/** Where a report is, once the listener has sent it to the station. [WAITING]: until the phone reaches it. [REFUSED]: this station takes none. */
enum class StopSent { NO, WAITING, SENT, REFUSED }

object StopPlan {
    const val KEEP = 10

    /** What the station's answer means for a report that's on its way. "full", "away" and "silent" are tried again. */
    fun after(answer: String): StopSent = when (answer) { "kept" -> StopSent.SENT; "refused" -> StopSent.REFUSED; else -> StopSent.WAITING }

    /** How long to leave it after [answer]: the connection comes back by itself, a busy or full station needs time. */
    fun againMs(answer: String): Long = if (answer == "away") 5_000L else 10 * 60_000L

    /** The report page's one sentence about where it goes, for the station [station] (null: none yet). */
    fun where(sent: StopSent, station: String?): String = when {
        sent == StopSent.SENT -> "${station ?: "The station"} has it. Thank you."
        sent == StopSent.WAITING -> "It goes as soon as this phone reaches ${station ?: "a station"}."
        sent == StopSent.REFUSED -> "${station ?: "This station"} doesn’t take reports. You can still share it."
        station == null -> "It’s on this phone only, until you share it."
        else -> "It’s on this phone only, until you send it."
    }
    private const val DAY_MS = 24L * 3600 * 1000
    private const val LINES = 60
    private const val LONG = 12_000

    /** The stop Home's card is about: the newest one after the last that was answered, for a week. */
    fun news(all: List<Stop>, answeredMs: Long, nowMs: Long): Stop? = all.filter { it.atMs > answeredMs && nowMs - it.atMs in 0 until 7 * DAY_MS }.maxByOrNull { it.atMs }

    fun today(all: List<Stop>, nowMs: Long): Int = all.count { nowMs - it.atMs in 0 until DAY_MS }

    /** Twice in ten minutes within 15 s of starting: Home itself may be what stops it, so the report comes before Home. */
    fun beforeHome(all: List<Stop>, answeredMs: Long, nowMs: Long): Boolean = all.count { it.atMs > answeredMs && it.upS in 0..15 && nowMs - it.atMs in 0 until 600_000L } >= 2

    /** Whether Android's own record at [atMs] is a stop that the app wrote down itself. */
    fun known(all: List<Stop>, atMs: Long): Boolean = all.any { kotlin.math.abs(it.atMs - atMs) < 10_000 }

    fun tooMany(all: List<Stop>): List<Stop> = all.sortedByDescending { it.atMs }.drop(KEEP)

    /** The report's text: [head] line by line, then the [trace] without anything private. */
    fun report(head: List<Pair<String, String>>, trace: String): String {
        val body = clean(trace).lines().map { it.trimEnd() }.dropWhile { it.isEmpty() }
        val where = placeOf(trace)
        val all = head + listOfNotNull(where?.let { "Where" to it })
        return (all.joinToString("\n") { (k, v) -> "$k: ${clean(v)}" } + "\n\n" + (if (body.size > LINES) body.take(LINES) + "… ${body.size - LINES} more lines" else body).joinToString("\n")).take(LONG)
    }

    private val AT = Regex("^\\s*at ([\\w.$]+)\\(([^)]*)\\)")

    /** "Identity.kt, line 31": the app's own line nearest to the cause, or the first line there is. */
    fun placeOf(trace: String): String? {
        val lines = trace.lines()
        val cause = lines.indexOfLast { it.startsWith("Caused by:") }.coerceAtLeast(0)
        val at = lines.drop(cause).mapNotNull { AT.find(it) }.ifEmpty { lines.mapNotNull { AT.find(it) } }
        val m = at.firstOrNull { it.groupValues[1].startsWith("org.beachsync.") && !it.groupValues[2].endsWith(":0)") } ?: lines.mapNotNull { AT.find(it) }.firstOrNull { it.groupValues[1].startsWith("org.beachsync.") } ?: at.firstOrNull() ?: return null
        val (file, line) = m.groupValues[2].split(':').let { it[0] to it.getOrNull(1) }
        return if (line == null) m.groupValues[1] else "$file, line $line"
    }

    private val PRIVATE = listOf(
        Regex("[a-z][a-z0-9+.-]*://[^\\s\"')]+", RegexOption.IGNORE_CASE) to "(a link)",
        Regex("[\\w.+-]+@[\\w-]+\\.[\\w.-]+") to "(an address)",
        Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d{1,5})?\\b") to "(a network address)",
        Regex("(?<![\\w:])(?:[0-9a-f]{1,4}:){3,7}[0-9a-f]{0,4}(?::[0-9a-f]{1,4})*(?![\\w:])", RegexOption.IGNORE_CASE) to "(a network address)",
        Regex("(?<![\\w:])(?:[0-9a-f]{1,4}:){1,6}:(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*)?(?![\\w:])", RegexOption.IGNORE_CASE) to "(a network address)",
        Regex("\\b[0-9a-fA-F]{16,}\\b") to "(a key)",
        Regex("(?<![\\w./$-])(?=[A-Za-z0-9+/_=-]*\\d)(?=[A-Za-z0-9+/_=-]*[A-Za-z])[A-Za-z0-9+/_=-]{40,}(?![\\w./$-])") to "(a key)",
        Regex("-?\\b\\d{1,3}\\.\\d{4,}\\b") to "(a number)",
        Regex("(/(?:data|storage|sdcard|mnt)/)[^\\s:\"')]+") to "$1…",
    )

    /** [text] without links, addresses, keys, places on the map or the phone's file names. The listener can still read all of what's left before sending. */
    fun clean(text: String): String = PRIVATE.fold(text) { t, (what, instead) -> what.replace(t, instead) }

    /** The main thread's part of Android's own text about an app that stopped answering. */
    fun stuckTrace(all: String): String {
        val lines = all.lines()
        val at = lines.indexOfFirst { it.startsWith("\"main\"") }
        if (at < 0) return lines.take(LINES).joinToString("\n")
        return lines.drop(at).takeWhile { it.isNotBlank() }.filterNot { it.trimStart().startsWith("|") }.joinToString("\n")
    }

    /**
     * What a report says of a stop in the native parts, from Android's own record (a protobuf "Tombstone"): the signal, the last words and the thread's
     * way there. Its log lines, memory and open files, which can hold anything, are never read. Null if it isn't one.
     */
    fun nativeTrace(b: ByteArray): String? = try {
        var tid = 0L; var signal = ""; var words = ""; val threads = HashMap<Long, Pair<String, List<String>>>()
        walk(b, 0, b.size) { f, n, from, to ->
            when (f) {
                6 -> tid = n
                10 -> { val s = arrayOf("", ""); walk(b, from, to) { g, _, a, z -> if (g == 2) s[0] = str(b, a, z) else if (g == 4) s[1] = str(b, a, z) }; signal = s.filter { it.isNotEmpty() }.joinToString(", ") }
                14 -> words = str(b, from, to)
                16 -> {
                    var id = 0L; var name = ""; val way = ArrayList<String>()
                    walk(b, from, to) { g, k, a, z ->
                        if (g == 1) id = k
                        if (g == 2) walk(b, a, z) { h, _, c, d ->
                            if (h == 2) name = str(b, c, d)
                            if (h == 4 && way.size < LINES) {
                                var pc = 0L; var fn = ""; var off = 0L; var file = ""
                                walk(b, c, d) { i, v, x, y -> when (i) { 1 -> pc = v; 4 -> fn = str(b, x, y); 5 -> off = v; 6 -> file = str(b, x, y) } }
                                way += "#%02d %x %s%s".format(Locale.ROOT, way.size, pc, file.substringAfterLast('/').ifEmpty { "?" }, if (fn.isEmpty()) "" else " ($fn+$off)")
                            }
                        }
                    }
                    threads[id] = name to way
                }
            }
        }
        val t = threads[tid]
        if (signal.isEmpty() && t == null) null else listOfNotNull(signal.ifEmpty { null }, words.trim().ifEmpty { null }, t?.let { "thread ${it.first}" }).plus(t?.second.orEmpty()).joinToString("\n")
    } catch (_: RuntimeException) { null }

    private fun str(b: ByteArray, from: Int, to: Int) = String(b, from, to - from, Charsets.UTF_8)

    /** Calls [f] with each field's number, its value if it's a number, and where its bytes are. */
    private fun walk(b: ByteArray, from: Int, to: Int, f: (Int, Long, Int, Int) -> Unit) {
        var i = from
        fun varint(): Long { var v = 0L; var s = 0; while (true) { require(i < to && s < 64); val c = b[i++].toInt(); v = v or ((c and 0x7f).toLong() shl s); if (c >= 0) return v; s += 7 } }
        while (i < to) {
            val key = varint(); val field = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> f(field, varint(), i, i)
                1 -> { require(i + 8 <= to); i += 8 }
                2 -> { val n = varint(); require(n in 0..(to - i).toLong()); val at = i; i += n.toInt(); f(field, 0L, at, i) }
                5 -> { require(i + 4 <= to); i += 4 }
                else -> throw IllegalArgumentException("not a protobuf")
            }
        }
    }
}
