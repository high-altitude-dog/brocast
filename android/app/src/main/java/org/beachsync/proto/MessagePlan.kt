package org.beachsync.proto

/*
 * One thing at a time (hand-off 97, BL-215): which notice has Home's one slot before any card of its own, and the 24 words as they're typed.
 * Plain Kotlin, tested in simtest.
 */

/** A version that has a fault, Brocast having stopped by itself, a full phone, and a station that needs more room than it may have, in that order. */
enum class Notice { FAULT, STOPPED, FULL, ROOM }

/** [faultNoMs], [fullNo], [roomNoBytes]: what the listener has answered: when, whether, and how much music the station had then. */
class NoticeFacts(val nowMs: Long, val withdrawn: Boolean, val faultNoMs: Long, val space: String?, val needBytes: Long, val fullNo: Boolean, val roomNoBytes: Long, val stopped: Boolean = false)

private const val DAY_MS = 24L * 3600 * 1000

fun pickNotice(f: NoticeFacts): Notice? = when {
    f.withdrawn && (f.faultNoMs == 0L || f.nowMs - f.faultNoMs !in 0 until DAY_MS) -> Notice.FAULT   // a clock that was set back doesn't silence it
    f.stopped -> Notice.STOPPED
    f.space == "full" && !f.fullNo -> Notice.FULL
    f.space == "limit" && (f.roomNoBytes == 0L || f.needBytes >= f.roomNoBytes / 2 * 3) -> Notice.ROOM
    else -> null
}

private const val GB = 1_000_000_000L
/** "24 GB", and "0.6 GB" under one. */
fun wholeGb(bytes: Long): String = if (bytes >= GB) "${(bytes + GB / 2) / GB} GB" else "%.1f GB".format(java.util.Locale.ROOT, bytes / 1e9)
/** What to ask for: whole gigabytes and at least one over, so a few new sets don't ask again. */
fun roomToAsk(needBytes: Long): Long = (needBytes / GB + 2) * GB

/** Checks the 24 words as they're typed, against the list (pears/engine/recovery-words.json; the rules are words.js's). Nothing typed leaves this class. */
class WordBook(private val list: List<String>) {
    private val known = list.toHashSet()
    private val short = HashMap<String, String>().apply { for (w in list) if (w.length >= 4) putIfAbsent(w.substring(0, 4), w) }

    /** One typed word, at [start] until [end]. [word]: the one it stands for, or null. [ended]: something follows it, so it's no longer being typed. */
    class Typed(val start: Int, val end: Int, val word: String?, val ended: Boolean)
    /** [good]: how many are right so far. [bad]: the first that isn't on the list (from 0), or -1. [offers]: what it may have been meant to be. */
    class Look(val typed: List<Typed>, val good: Int, val bad: Int, val offers: List<String>)

    fun wordFor(w: String): String? = if (w in known) w else if (w.length >= 4) short[w.substring(0, 4)]?.takeIf { it.startsWith(w) } else null

    fun look(text: String): Look {
        val typed = WORD.findAll(text).map { m -> Typed(m.range.first, m.range.last + 1, wordFor(m.value.lowercase()), m.range.last + 1 < text.length) }.toList()
        val bad = typed.indexOfFirst { it.word == null && it.ended }
        return Look(typed, typed.count { it.word != null }, bad, if (bad < 0) emptyList() else offers(text.substring(typed[bad].start, typed[bad].end).lowercase()))
    }

    /** No two words on the list are one letter apart, but a slip can be one letter from two of them: then both are offered, and three or more are no help. */
    fun offers(w: String): List<String> {
        if (w.length < 2) return emptyList()
        val near = list.filter { oneOff(w, it) }.ifEmpty { list.filter { it.startsWith(w) } }
        return if (near.size <= 2) near else emptyList()
    }

    companion object {
        const val COUNT = 24
        private val WORD = Regex("[A-Za-z]+")
        fun parse(json: String) = WordBook(Regex("\"([a-z]+)\"").findAll(json).map { it.groupValues[1] }.toList())

        /** One letter changed, added, left out, or two neighbours swapped. */
        internal fun oneOff(a: String, b: String): Boolean {
            if (a == b || a.length - b.length !in -1..1) return false
            var i = 0; while (i < a.length && i < b.length && a[i] == b[i]) i++
            var x = a.length - 1; var y = b.length - 1
            while (x >= i && y >= i && a[x] == b[y]) { x--; y-- }
            val left = x - i + 1; val right = y - i + 1
            return left <= 1 && right <= 1 || left == 2 && right == 2 && a[i] == b[i + 1] && a[i + 1] == b[i]
        }
    }
}
