package org.beachsync.proto

import kotlin.math.ceil
import kotlin.math.roundToInt

/*
 * What the people pages of the Clean look say (hand-off 102): who is here, who sends the music, and where a set came from, each as a sentence. Plain Kotlin, tested in simtest/.
 */

/** A headline and the sentence under it. [amber]: something here needs noticing. */
class Said(val head: String, val what: String, val amber: Boolean = false)

private val NUMBERS = listOf("No", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine")
/** A number at the start of a sentence. */
fun numberWord(n: Int) = NUMBERS.getOrNull(n) ?: "$n"

/** Past this, two phones side by side are heard as two. Until then a party is "in step". */
const val IN_STEP_MS = 20.0

/** Party here. Same facts as [partyFace], said as a headline and a sentence. */
fun partySaid(joined: Boolean, mine: PartyCard?, guests: List<PartyGuest>, near: Int): Said {
    val others = guests.size
    if (!joined) return when {
        others > 0 -> Said(if (others == 1) "Someone here has a party on" else "$others people have a party on here", "Join them, and everyone's phone shows how close you all are.")
        near > 0 -> Said(if (near == 1) "1 person nearby" else "$near people nearby", "They have Brocast open on this Wi-Fi.")
        else -> Said("Nobody here yet", "People with Brocast open on this Wi-Fi show up here by themselves.")
    }
    if (others == 0) return Said("Waiting for one more", if (near > 0) "${if (near == 1) "1 person" else "$near people"} on this Wi-Fi can join." else "Anyone with Brocast open on this Wi-Fi can join.")
    val n = others + 1; val cards = listOfNotNull(mine) + guests.map { it.card }
    if (oddClock(guests) != null) return Said("One clock looks wrong", "$n people here.", true)
    val unknown = cards.count { !it.measured }; val within = partyWithinMs(cards); val spread = partySpreadMs(mine, guests)
    val best = if (!spread.isNaN() && spread < within) spread else within
    return when {
        unknown > 0 -> Said("$n people here", (if (unknown == n) "None of the speakers is" else if (unknown == 1) "One speaker isn't" else "$unknown of the $n speakers aren't") + " measured yet, so some may sound a little early or late.")
        best.isNaN() -> Said("$n people here", "Finding out how close they are.")
        else -> Said(if (best <= IN_STEP_MS) "$n people, in step" else "$n people here", "Everyone here is within ${fmtMicros(best)} of each other.")
    }
}

/** How a phone is connected, and how far away it is there and back. */
fun linkSaid(path: String?, rttMs: Int?): String {
    val how = when (path) { "lan" -> "On this Wi-Fi"; "relayed" -> "Through a relay"; "punched", "direct" -> "Straight to you"; else -> return "Connecting" }
    return if (rttMs == null) how else "$how · $rttMs ms away"
}

/**
 * Swarm's sentence. [names]: the listeners connected; [first]: how the only one is ([linkSaid]'s path). [sending]: how many send music now. [station]: connected to it, or its heartbeat is
 * heard. [offline]: it can't be reached and nobody hears it. [near]: on a hotspot, sharing with the phones on it.
 */
fun swarmSaid(names: List<String>, first: String?, sending: Int, station: Boolean, offline: Boolean, receiveOnly: Boolean, allRelayed: Boolean, near: Boolean = false): String {
    val n = names.size
    val who = when {
        n == 0 && offline -> "The station is offline, and no other listener is connected. What's already on this phone plays on."
        n == 0 && !station -> "Looking for the station and other listeners. What's already on this phone plays on."
        n == 0 -> "You're the first listener here. As others join, music starts coming from them too."
        n == 1 && first == "lan" -> "${names[0]} is on your Wi-Fi: music between you never leaves the building."
        n == 1 -> "${names[0]} is also listening" + if (first == "relayed") ", connected through a relay." else "."
        n == 2 -> "${names[0]} and ${names[1]} are also listening."
        else -> numberWord(n) + " listeners" + if (station) " and the station." else "."
    }
    val now = if (n > 0 && sending > 0) " " + (if (n == 1) "They're" else if (sending == 1) "One is" else "${numberWord(sending)} are") + " sending you music now, on the bright line${if (sending == 1) "" else "s"}." else ""
    val relay = if (allRelayed) " Everything goes through relays on this network: music and time are fine, starting can be slower." else ""
    return who + now + relay + if (near) " You share with the phones on this Wi-Fi only: nothing goes out over mobile data." else if (receiveOnly) " You're only receiving: nothing goes out over your mobile data." else ""
}

private val STEPS = listOf(1, 2, 5, 10, 20, 30, 60, 120, 300)

/** How many seconds of music one square of the map stands for, so there are at most [most]. */
fun squareSeconds(seconds: Int, most: Int = 312): Int = STEPS.firstOrNull { ceil(seconds / it.toDouble()) <= most } ?: STEPS.last()

/** For each square, the source that sent the most of it, as in [BlockSources.from]: 0 when most of it came from no one. */
fun squares(from: ByteArray, blockSeconds: Int, seconds: Int, step: Int): IntArray {
    val count = IntArray(256)
    return IntArray(ceil(seconds / step.toDouble()).toInt().coerceAtLeast(0)) { i ->
        count.fill(0)
        val a = i * step / blockSeconds; val b = ((minOf(seconds, (i + 1) * step) - 1) / blockSeconds).coerceAtMost(from.size - 1)
        for (k in a..b) count[from[k].toInt() and 255]++
        count.indices.maxByOrNull { count[it] } ?: 0
    }
}

/** "20 seconds", "a minute", "2 minutes". */
fun stepSaid(step: Int) = when { step == 1 -> "one second"; step < 60 -> "$step seconds"; step == 60 -> "a minute"; else -> "${step / 60} minutes" }

/** A share in whole per cent, never 100 while something else had a part, nor 0 while it had one. */
fun percent(part: Long, all: Long): Int = if (all <= 0) 0 else (100.0 * part / all).roundToInt().let { if (it == 100 && part < all) 99 else if (it == 0 && part > 0) 1 else it }
