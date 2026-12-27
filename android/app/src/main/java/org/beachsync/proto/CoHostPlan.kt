package org.beachsync.proto

/*
 * A co-host (question 20, 27 Dec 2026; docs/phone-station.md): the station on this phone given to a friend's, or a friend's to this one. pears/engine/handover.js
 * does it: the code only connects the two phones, four digits typed on the other one bring the key across, three tries. Here: what the code holds and what
 * the pages say (hand-offs 60 and 97), in plain Kotlin, tested in simtest. Handover.kt runs it, ui/CoHostPages.kt shows it.
 */

/** `brocast://cohost/<phone>/<word>/<station>`: which phone to connect to, a word that's good once, and whose station it is. Keys in hex. */
class CoHostCode(val link: String, val phone: String, val station: String) {
    companion object {
        private val FORM = Regex("^brocast://cohost/([A-Za-z0-9_-]{43})/([A-Za-z0-9_-]{22})/([A-Za-z0-9_-]{43})/?$")
        private fun hex(t: String) = runCatching { java.util.Base64.getUrlDecoder().decode(t).joinToString("") { "%02x".format(it) } }.getOrNull()
        fun parse(raw: String?): CoHostCode? {
            val text = raw?.trim() ?: return null
            val m = FORM.find(text) ?: return null
            return CoHostCode(text, hex(m.groupValues[1]) ?: return null, hex(m.groupValues[3]) ?: return null)
        }
    }
}

/** What a page says: what it's about, what happened, what it means. */
class CoHostSaid(val about: String, val happened: String, val means: String)

/** The phone that gives. OFFLINE: the engine isn't running. */
enum class Giving { ASK, WAITING, DIGITS, DONE, ENDED, OFFLINE }

/** The phone that gets it. LINK: the code came from outside Brocast, so it asks before it connects to anybody. */
enum class Taking { LINK, REACHING, ASK, DONE, ENDED }

object CoHostPlan {
    const val TRIES = 3

    fun triesLeft(n: Int) = when (n) { 1 -> "One try left."; 2 -> "Two tries left."; else -> "$n tries left." }
    fun clock(ms: Long): String { val s = ((ms + 999) / 1000).coerceAtLeast(0); return "${s / 60}:${"%02d".format(s % 60)}" }
    /** Read out one by one. */
    fun apart(digits: String) = digits.toList().joinToString(" ")

    /** [name]: the station's, may be empty. [who]: the other phone's three words, once it has scanned. [why]: from the engine. */
    fun giving(at: Giving, name: String, who: String?, left: Int, why: String?): CoHostSaid {
        val station = name.ifBlank { "your station" }
        val friend = who ?: "Their phone"
        return when (at) {
            Giving.ASK -> CoHostSaid("Add a co-host", "This is the whole station", "A co-host can publish as $station, change the running order and pass it on to others. You can’t take it back: the only way would be a new station.")
            Giving.WAITING -> CoHostSaid("Their phone scans this", "Scan it with Brocast", "On their phone: Find a station, then scan. The code only connects the two phones, so a photo of it isn’t enough to get the station.")
            Giving.DIGITS -> CoHostSaid("$friend scanned it", "They type these", if (left < TRIES) "Those weren’t the digits. ${triesLeft(left)}" else "Their phone shows its own name. If it isn’t $friend, stop.")
            Giving.DONE -> CoHostSaid(station.replaceFirstChar { it.uppercase() }, "You have a co-host", "$friend can publish now, as you can. When they do, this phone tells you, and you go on from their order.")
            Giving.ENDED -> when (why) {
                "tries" -> CoHostSaid("Add a co-host", "Three wrong tries", "Nothing was given. A new code comes with new digits.")
                "late" -> if (who == null) CoHostSaid("Add a co-host", "Nobody scanned it", "A code is good for 2 minutes. Nothing was given.") else CoHostSaid("Add a co-host", "No digits came", "$friend scanned the code, and that was 2 minutes ago. Nothing was given.")
                else -> CoHostSaid("Add a co-host", "It was stopped", "Nothing was given.")
            }
            Giving.OFFLINE -> CoHostSaid("Add a co-host", "Not connected yet", "Both phones have to be online for this. The music plays on.")
        }
    }

    /** [me]: this phone's three words, which the other phone shows. */
    fun taking(at: Taking, name: String, me: String?, left: Int, why: String?): CoHostSaid {
        val code = "A co-host’s code"
        return when (at) {
            Taking.LINK -> CoHostSaid(code, "Run a station together?", "Somebody wants you to publish on their station too. Have their phone beside you: it shows four digits next.")
            Taking.REACHING -> CoHostSaid(code, "Looking for their phone", "Keep Brocast open on both. It can take half a minute.")
            Taking.ASK -> CoHostSaid("Co-host of ${name.ifBlank { "this station" }}", "Type their four digits",
                if (left < TRIES) "Not that one. ${triesLeft(left)}" else "They’re on the other phone" + (me?.let { ", under your name there: $it. If it shows another name, don’t type them." } ?: "."))
            Taking.DONE -> CoHostSaid(name.ifBlank { "The station" }, "You’re a co-host", "It’s your station too: add sets, change the order, publish. Before you publish, write down its 24 words.")
            Taking.ENDED -> when (why) {
                "away" -> CoHostSaid(code, "Their phone didn’t answer", "Both phones have to be online, with Brocast open. Ask for a new code and scan that.")
                "taken" -> CoHostSaid(code, "Another phone was first", "Somebody else has scanned that code. Ask for a new one, and look whose name comes up.")
                "tries" -> CoHostSaid(code, "Three wrong tries", "Ask for a new code. It comes with new digits.")
                "stopped" -> CoHostSaid(code, "They stopped it", "Nothing has changed on this phone.")
                "wrong" -> CoHostSaid(code, "That isn’t the station", "What came doesn’t belong to the code, so it wasn’t kept. Nothing has changed on this phone.")
                "HAVE_ONE" -> CoHostSaid(code, "This phone has a station", "One phone runs one station for now. Take yours off this phone first, then ask for a new code.")
                "SAME" -> CoHostSaid(code, "You have it already", "This phone runs that station. Nothing has changed.")
                "late" -> CoHostSaid(code, "That code is over", "It works once, for 2 minutes. Ask for a new one.")
                else -> CoHostSaid(code, "It didn’t work", "Nothing has changed on this phone. Ask for a new code and try again.")
            }
        }
    }

    /** "2 phones", for the station's page, or nothing. */
    fun given(n: Int) = if (n == 0) "" else if (n == 1) "1 phone" else "$n phones"
}
