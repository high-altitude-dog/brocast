package org.beachsync.proto

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

// The compact Mesh card's rules (hand-off 81, BL-091): who is on the map and where, the three figures, the one line of news. Plain Kotlin, tested
// in simtest. The drawing is ui/MeshMap.kt.

/** A connection as the map shows it. [path]: the engine's word for it. */
class MapPeer(val key: String, val station: Boolean, val path: String?, val inKbps: Int, val outKbps: Int, val country: String?, val rttMs: Int?, val name: String?) {
    val relayed get() = path == "relayed"
    val punched get() = path == "punched"
}

/** Who sent the block at the ear. [LIBRARY]: it was on this phone before anyone sent it. [NOTHING]: nothing is due now. */
class Server(val kind: Kind, val key: String? = null, val name: String? = null, val country: String? = null, val path: String? = null) {
    enum class Kind { LISTENER, STATION, WEB, LIBRARY, NOTHING }
}

const val MAP_PEERS = 6

/**
 * Who is on the map, nearest first by round trip. The order is kept while the same peers are there, since round trips change every second and flags
 * that jump about can't be read. Whoever sends the block at the ear is always on it.
 */
class MapOrder {
    private var order = emptyList<String>()

    fun shown(peers: List<MapPeer>, serving: String?): List<MapPeer> {
        val by = peers.associateBy { it.key }
        if (order.size != by.size || !by.keys.containsAll(order)) order = peers.sortedWith(compareBy({ it.rttMs ?: Int.MAX_VALUE }, { it.key })).map { it.key }.distinct()
        val first = order.take(MAP_PEERS)
        val with = if (serving == null || serving in first || serving !in by) first else first.dropLast(1) + serving
        return with.mapNotNull { by[it] }
    }
}

/** The arc the flags sit on, in dp from YOU: x to the right, y down. */
private fun arcX(y: Double) = 92 - 49 * (y / ARC_Y) * (y / ARC_Y)
private const val ARC_Y = 45.0
private val ARC: List<DoubleArray> = run {   // y, and how far along the arc it is
    var at = 0.0; var was = -ARC_Y
    (0..180).map { i -> val y = -ARC_Y + i * 0.5; at += hypot(arcX(y) - arcX(was), y - was); was = y; doubleArrayOf(y, at) }
}

/** Where [n] flags go: evenly along the arc from top to bottom, one alone in the middle. */
fun mapPlaces(n: Int): List<Pair<Float, Float>> = List(n) { i ->
    val want = if (n == 1) ARC.last()[1] / 2 else ARC.last()[1] * i / (n - 1)
    val y = ARC.minBy { abs(it[1] - want) }[0]
    arcX(y).toFloat() to y.toFloat()
}

/** How many blocks to draw on a line at [kbps]: a block is a second of music, so a line that carries two or more a second shows two. */
fun blocksOn(kbps: Int) = when { kbps <= 0 -> 0; kbps < 300 -> 1; else -> 2 }

/** Both rates in one unit, the one that suits the larger. */
fun rateWords(inKbps: Int, outKbps: Int): String {
    val mb = maxOf(inKbps, outKbps) >= 800
    fun n(kbps: Int) = when { kbps <= 0 -> "0"; mb -> "%.1f".format(Locale.ROOT, kbps / 8000.0); else -> "${maxOf(1, (kbps + 4) / 8)}" }
    val none = inKbps <= 0 && outKbps <= 0
    return "↓ ${n(inKbps)}  ↑ ${n(outKbps)}" + if (none) "" else if (mb) " MB/s" else " kB/s"
}

/** The number connected, and how. A path the engine hasn't named isn't guessed at. */
fun peerWords(peers: List<MapPeer>): Pair<String, String> {
    val n = peers.size
    val head = if (n == 0) "No one yet" else if (n == 1) "1 peer" else "$n peers"
    val relayed = peers.count { it.relayed }; val punched = peers.count { it.punched }; val direct = peers.count { it.path == "direct" || it.path == "lan" }
    val how = when {
        n == 0 -> ""
        relayed == n -> when (n) { 1 -> "through a relay"; 2 -> "both through a relay"; else -> "all through a relay" }
        n == 1 && peers[0].station -> "the station"
        peers.any { it.station } -> "including the station"
        else -> listOfNotNull("$direct direct".takeIf { direct > 0 }, "$punched punched".takeIf { punched > 0 }, "$relayed relay".takeIf { relayed > 0 }).joinToString(" · ").ifEmpty { "connecting" }
    }
    return head to how
}

/** Who sent the block at the ear, and from where or how. [place]: a country code in words, or null. */
fun serverWords(s: Server, place: (String) -> String?): Pair<String, String> {
    val from = s.country?.let(place)
    val how = when (s.path) { "relayed" -> "via relay"; "punched" -> "hole-punched"; "lan" -> "same Wi-Fi"; "direct" -> "direct"; else -> null }
    return when (s.kind) {
        Server.Kind.STATION -> "The station" to "this block" + (how?.let { ", $it" } ?: "")
        Server.Kind.LISTENER -> (s.name ?: "A listener") to "this block, " + (if (s.path == "relayed") "via relay" else from?.let { "from $it" } ?: how ?: "from a listener")
        Server.Kind.WEB -> (s.name ?: "A web server") to "this block, over the web"
        Server.Kind.LIBRARY -> "This phone" to "this block was already here"
        Server.Kind.NOTHING -> "Nothing playing" to "no block due now"
    }
}

/** The one line of news, by what matters most. [amber]: it needs noticing. */
class MeshNews(val kind: Kind, val text: String) {
    enum class Kind { STATION, RELAY, REALIGN, ALONE }
    val amber get() = kind == Kind.STATION || kind == Kind.RELAY
}

/**
 * [offlineSinceMs]: the station can't be reached and no heartbeat says otherwise, since then. [air]: what its heartbeat says. A station that listeners
 * still hear is on air, so its silence here is no news (user, 28 Nov: nobody needs a connection to the station itself).
 */
fun meshNews(peers: List<MapPeer>, air: StationAir?, offlineSinceMs: Long?, orderEndMs: Long?, realignLeft: String?, nowMs: Long, clock: (Long) -> String): MeshNews? {
    val since = when {
        air?.state == OnAir.OFF -> null
        air?.state == OnAir.AWAY -> air.agoS?.let { nowMs - it * 1000 } ?: offlineSinceMs
        air == null || air.state == OnAir.UNKNOWN -> offlineSinceMs
        else -> null
    }
    val order = orderEndMs?.let { if (it > nowMs) " · its order runs to ${clock(it)}" else " · its last order repeats" } ?: ""
    return when {
        air?.state == OnAir.OFF -> MeshNews(MeshNews.Kind.STATION, "Station off for now" + (air.backAtMs?.takeIf { it > nowMs }?.let { " · back about ${clock(it)}" } ?: order))
        since != null -> MeshNews(MeshNews.Kind.STATION, "Station offline since ${clock(since)}$order")
        peers.isNotEmpty() && peers.all { it.relayed } -> MeshNews(MeshNews.Kind.RELAY, "Through a relay: slower, and it counts against the relay's allowance")
        realignLeft != null -> MeshNews(MeshNews.Kind.REALIGN, "Realigning with flowtime · $realignLeft left")
        peers.isEmpty() -> MeshNews(MeshNews.Kind.ALONE, "Others on this station will find you; nothing to do.")
        else -> null
    }
}

/** What has been passed on today, for the foot of the card, or null. Reactions: how many in the last minute, or null. */
fun meshFoot(upBytes: Long, reactions: Int): Pair<String?, String?> = Pair(
    if (upBytes >= 1_000_000) "Passed on ${if (upBytes >= 1_000_000_000) "%.1f GB".format(Locale.ROOT, upBytes / 1e9) else "${upBytes / 1_000_000} MB"} today" else null,
    if (reactions > 0) "$reactions reaction${if (reactions == 1) "" else "s"}" else null,
)

/** The card said aloud. */
fun meshTalk(source: String, peers: List<MapPeer>, server: Pair<String, String>, news: MeshNews?): String {
    val inKbps = peers.sumOf { it.inKbps }
    val rate = if (inKbps <= 0) "" else if (inKbps >= 800) " Receiving ${"%.1f".format(Locale.ROOT, inKbps / 8000.0)} megabytes a second." else " Receiving ${maxOf(1, (inKbps + 4) / 8)} kilobytes a second."
    val (head, how) = peerWords(peers)
    val who = if (server.first == "Nothing playing") "Nothing playing." else "${server.first}, ${server.second}."
    return "Mesh. ${source.lowercase().replaceFirstChar { it.uppercase() }}. $head${if (how.isEmpty()) "" else ", " + how.replace(" · ", ", ")}.$rate $who" + (news?.let { " " + it.text.replace(" · ", ", ").trimEnd('.') + "." } ?: "")
}

/** The three figures while nobody is connected. [announcing]: others can find this phone by the station; [sinceMin]: how long it has been alone. */
fun aloneWords(announcing: Boolean, sinceMin: Long, playingHere: Boolean): List<Pair<String, String>> = listOf(
    "No one yet" to if (playingHere) "listening from this phone's library" else "looking for others",
    if (announcing) "Announcing" to "on the station's topic" + (if (sinceMin >= 1) " for $sinceMin min" else "") else "Looking" to "for the station and its listeners",
    "↓ 0  ↑ 0" to "nothing to pass on",
)

// ---- Where the music came from (hand-off 97, BL-045): the engine's nine kinds of source (pears/engine/cost.js) in four words ----

enum class CameFrom(val word: String, val from: String, vararg val kinds: String) {
    WIFI("this Wi-Fi", "this Wi-Fi", "local", "hairpin"),
    LISTENERS("listeners", "other listeners", "listener", "crowded", "slow", "relayed"),
    STATION("the station", "the station", "station", "billed"),
    MOBILE("mobile data", "phones on mobile data", "metered"),
    /** Not one of the four, and shown only once something came from there: without it the sentence could be wrong. */
    WEB("Blossom servers", "Blossom servers"),
}

fun cameFrom(byKind: Map<String, Long>, web: Long): List<Pair<CameFrom, Long>> =
    CameFrom.entries.map { c -> c to if (c == CameFrom.WEB) web else c.kinds.sumOf { byKind[it] ?: 0L } }.filter { it.first != CameFrom.WEB || it.second > 0 }

/** The one sentence; null while nothing has come. */
fun cameWords(list: List<Pair<CameFrom, Long>>): String? {
    val all = list.sumOf { it.second }
    val (top, n) = list.maxByOrNull { it.second } ?: return null
    return when {
        all <= 0 -> null
        n == all -> "All of your music came from ${top.from}."
        n * 2 > all -> "Most of your music came from ${top.from}."
        else -> "Your music came from several places, the most from ${top.from}."
    }
}
