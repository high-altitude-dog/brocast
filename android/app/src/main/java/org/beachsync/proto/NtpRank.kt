package org.beachsync.proto

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * BL-112: which NTP servers to ask, in two layers. Pure Kotlin, no Android, so simtest can check it.
 *  1. Prior, before any measurement: the shortlist ordered by great-circle distance from the phone's coarse location (only when
 *     location is already granted and Privacy mode is off; used here and nowhere else), else the time-zone region order.
 *  2. Survey: ask every shortlisted host once, drop those that didn't answer or aren't stratum 1, rank the rest by measured RTT
 *     and keep the nearest [SURVEY_KEEP] for the following rounds. Measured RTT always overrides the prior (5G CGNAT and VPN
 *     paths break geography).
 */

/** One host's answer to a survey: answered (any reply at all), its stratum (0 if none) and RTT in ns (-1 if none). A typed host's check also gives its clock offset. */
class HostProbe(val host: String, val answered: Boolean, val stratum: Int, val rttNs: Long, val dnsFailed: Boolean = false, val offNs: Long? = null, val boundNs: Double = 0.0, val midNs: Long = 0L)

/** Hosts kept for the following rounds = TARGET + 2 in NtpClient. */
const val SURVEY_KEEP = 12
/** Polite load (user): at most one full survey per hour per phone. */
const val RESURVEY_MS = 60L * 60_000L
/** A network change asks for a new survey, but never sooner than this after the last (= the polite hourly cap). */
const val NET_CHANGE_MIN_GAP_MS = RESURVEY_MS
/** A survey that found too few usable hosts may be retried after this, instead of waiting the hour. */
const val SURVEY_RETRY_MS = 5L * 60_000L
/** Fewer usable hosts than this from a survey (MIN_REPLIES): it counts as failed for [surveyDue]. */
const val SURVEY_MIN_USABLE = 4

/** Stratum 1 answers only, lowest RTT first, nearest [keep]. Non-answers and stratum 2+ are dropped. */
fun rankSurvey(probes: List<HostProbe>, keep: Int = SURVEY_KEEP): List<String> =
    probes.filter { it.answered && it.stratum == 1 && it.rttNs >= 0 }.sortedBy { it.rttNs }.map { it.host }.distinct().take(keep)

/** Great-circle distance in km (haversine, mean Earth radius). */
fun greatCircleKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = Math.toRadians(1.0)
    val dLat = (lat2 - lat1) * r
    val dLon = (lon2 - lon1) * r
    val a = sin(dLat / 2) * sin(dLat / 2) + cos(lat1 * r) * cos(lat2 * r) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * 6371.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
}

/**
 * The prior order. [here] null (no permission, Privacy mode, no fix): [tzOrder] unchanged. Otherwise nearest first by
 * great-circle distance; hosts without coordinates follow in [tzOrder] order. Ties keep [tzOrder] order (stable sort).
 */
fun priorOrder(tzOrder: List<String>, coords: Map<String, Pair<Double, Double>>, here: Pair<Double, Double>?): List<String> {
    if (here == null) return tzOrder
    val (known, unknown) = tzOrder.partition { it in coords }
    return known.sortedBy { h -> coords.getValue(h).let { greatCircleKm(here.first, here.second, it.first, it.second) } } + unknown
}

/**
 * Whether the next round should be a full survey. [lastMs] null: never surveyed. [usable] = hosts the last survey ranked.
 * Never more often than [SURVEY_RETRY_MS] (failed survey) or [RESURVEY_MS] (good survey); a network change since the last
 * survey makes it due after [NET_CHANGE_MIN_GAP_MS]. A clock that went backwards ([nowMs] < [lastMs]) counts as due.
 */
fun surveyDue(nowMs: Long, lastMs: Long?, usable: Int, netChanged: Boolean): Boolean {
    if (lastMs == null) return true
    val age = nowMs - lastMs
    if (age < 0) return true
    if (usable < SURVEY_MIN_USABLE) return age >= SURVEY_RETRY_MS
    return age >= RESURVEY_MS || (netChanged && age >= NET_CHANGE_MIN_GAP_MS)
}

/** The ntp.csv per-host column: host:answered(0/1):stratum:rtt ms, ';' between hosts. No location, only what the network said. */
fun probesCsv(probes: List<HostProbe>): String = probes.joinToString(";") { p ->
    "${p.host}:${if (p.answered) 1 else 0}:${p.stratum}:${if (p.rttNs >= 0) String.format(java.util.Locale.US, "%.1f", p.rttNs / 1e6) else ""}"
}

/*
 * BL-007: keep exploring, drop slow hosts, let results expire. The survey's results and every later round's go into one book of
 * per-host results (host name, RTT, wall time: no location). The ranking is read from the book, so a nearer host found by the
 * explore slot moves up at once, and nothing older than [RESULT_TTL_MS] counts.
 */

/** A host's latest result: its stratum 1 RTT in ns, or -1 if it didn't answer at stratum 1; [atMs] = wall time of the result. */
class HostRecord(val host: String, val rttNs: Long, val atMs: Long)

/** Results older than this are forgotten: the host counts as untried again. */
const val RESULT_TTL_MS = 24L * 3_600_000L
/** A host is dropped from the ranking if its RTT is over [RTT_DROP_K] x the best and over best + [RTT_DROP_SLACK_NS]... */
const val RTT_DROP_K = 3.0
const val RTT_DROP_SLACK_NS = 30_000_000L
/** ...but the nearest [RTT_DROP_MIN_KEEP] always stay, so the intersection and IQR have enough servers. */
const val RTT_DROP_MIN_KEEP = 6

private fun fresh(r: HostRecord, nowMs: Long) = r.atMs <= nowMs && nowMs - r.atMs < RESULT_TTL_MS

/**
 * The book after a round's [probes]. A stratum 1 answer records its RTT; a stratum 2+ answer records -1. A non-answer records -1
 * in a [survey] (the full hourly re-check), but between surveys it leaves a host's earlier good result alone, so one lost packet
 * doesn't drop a good host. Expired results are removed.
 */
fun recordProbes(book: Map<String, HostRecord>, probes: List<HostProbe>, nowMs: Long, survey: Boolean): Map<String, HostRecord> {
    val out = HashMap(book)
    for (p in probes) {
        val good = p.answered && p.stratum == 1 && p.rttNs >= 0
        val old = out[p.host]
        if (!good && !p.answered && !survey && old != null && old.rttNs >= 0 && fresh(old, nowMs)) continue
        out[p.host] = HostRecord(p.host, if (good) p.rttNs else -1L, nowMs)
    }
    return out.filterValues { fresh(it, nowMs) }
}

/**
 * Fresh stratum 1 results, lowest RTT first, without hosts slower than k x best (+ slack, beyond the nearest few), nearest [keep].
 * With [site] (host -> operator+city, from the list), at most [SITE_KEEP] hosts per site come first ([spreadSites]); [seed] != 0
 * is a re-roll ([NtpSurvey.reroll]). Empty [site] and seed 0: the plain RTT order, as before 6 Dec.
 */
fun rankBook(book: Map<String, HostRecord>, nowMs: Long, keep: Int = SURVEY_KEEP, site: Map<String, String> = emptyMap(), seed: Long = 0L): List<String> {
    val ok = book.values.filter { it.rttNs >= 0 && fresh(it, nowMs) }.sortedBy { it.rttNs }
    if (ok.isEmpty()) return emptyList()
    val best = ok[0].rttNs
    val limit = maxOf((best * RTT_DROP_K).toLong(), best + RTT_DROP_SLACK_NS)
    val ranked = ok.filterIndexed { i, r -> i < RTT_DROP_MIN_KEEP || r.rttNs <= limit }.map { it.host }
    return (if (site.isEmpty() && seed == 0L) ranked else spreadSites(ranked, site, seed)).take(keep)
}

/*
 * 6 Dec (Pixel in Edmonton: every kept server was NIST, 11 of 12 slots, three sites run by one lab). Nearest-by-RTT alone lets one
 * operator's many hosts fill the round, so the intersection and IQR see one timescale and near-identical network paths. A site
 * (operator + city) may now fill at most [SITE_KEEP] slots ahead of other sites; its extra hosts follow, so a phone with few sites
 * nearby still gets a full round. Only hosts that already passed the RTT drop rule are re-ordered: no slow host is added.
 * 6 Dec, docs/ntp-same-site-analysis.md: hosts at one site share the network path, so their errors move together (same-site pairs
 * differ by a median 0.8 ms on the laptop and 2.2 ms on the Moto; different sites 5.7 and 8.1 ms). A second host from a site
 * adds almost nothing, but it gives that site's path more weight in the mean. One per site first (was 3) cut the simulated
 * round error by 12-16% (and 14-25% with one bad site), with the bound unchanged. Extra hosts from a site still fill the round.
 */
const val SITE_KEEP = 1

/** A listed host's site key (operator + city); a host not on the list (added by the listener) is its own site. */
fun siteKeys(hosts: List<NtpHost>): Map<String, String> = hosts.associate { it.host to "${it.operator}|${it.city}" }

/**
 * [ranked] (RTT order) with at most [perSite] hosts per site first, then the rest, each part in [ranked] order. [seed] 0: each
 * site's nearest hosts by RTT. [seed] != 0 (a re-roll): each site's hosts, and which sites fill the slots, are drawn by the seed,
 * nearest site still first, so a re-roll changes the set but never drops the closest site.
 */
fun spreadSites(ranked: List<String>, site: Map<String, String>, seed: Long, perSite: Int = SITE_KEEP): List<String> {
    val key = { h: String -> site[h] ?: h }
    val order = if (seed == 0L) ranked else {
        val rnd = java.util.Random(seed)
        val sites = ranked.map(key).distinct()
        val siteRank = (listOf(sites.first()) + sites.drop(1).shuffled(rnd)).withIndex().associate { it.value to it.index }
        val members = ranked.shuffled(rnd).withIndex().associate { it.value to it.index }
        ranked.sortedWith(compareBy({ siteRank.getValue(key(it)) }, { members.getValue(it) }))
    }
    val count = HashMap<String, Int>()
    val first = order.filter { h -> val k = key(h); val n = count[k] ?: 0; count[k] = n + 1; n < perSite }
    val chosen = first.toHashSet()
    return if (seed == 0L) first + ranked.filter { it !in chosen }
           else first.take(SURVEY_KEEP).sortedBy { ranked.indexOf(it) } + (first.drop(SURVEY_KEEP) + ranked.filter { it !in chosen })
}

/*
 * BL-133 (7 Dec balcony: NIST Fort Collins and USNO Colorado Springs hosts both KEPT after IQR in 4 of 5 rounds). Since 7 Dec every
 * pool host is asked every round, so [spreadSites] no longer shapes the round and same-site answers all reached the IQR mean. The
 * round now keeps one answer per site (operator + city): the lowest RTT one; another host of that site counts only when the first
 * gave no usable answer (it is then the lowest of what is left). Applied after the RTT cap, before the intersection and IQR.
 */
class SiteSplit<T>(val kept: List<T>, val dropped: List<T>)

/** [answers] split into one per site (lowest [rtt], ties in input order; input order kept) and the same-site rest. */
fun <T> onePerSite(answers: List<T>, site: Map<String, String>, host: (T) -> String, rtt: (T) -> Long): SiteSplit<T> {
    val best = HashMap<String, T>()
    for (a in answers) { val k = site[host(a)] ?: host(a); val b = best[k]; if (b == null || rtt(a) < rtt(b)) best[k] = a }
    val chosen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<T, Boolean>()).apply { addAll(best.values) }
    val (kept, dropped) = answers.partition { it in chosen }
    return SiteSplit(kept, dropped)
}

/** The label for a listed host: "operator · city" from the list, or null if it isn't listed. */
fun listedLabel(host: String, hosts: List<NtpHost>): String? = hosts.firstOrNull { it.host == host }?.let { "${it.operator} · ${it.city}" }

/**
 * The explore slot's host: of the [prior] hosts not in [ranked], the nearest untried one (no fresh result), else the one tried
 * longest ago (ties in prior order, so nearest first). Null if every host is ranked.
 */
fun exploreHost(prior: List<String>, ranked: List<String>, book: Map<String, HostRecord>, nowMs: Long): String? {
    val rest = prior.filter { it !in ranked }
    rest.firstOrNull { h -> book[h]?.let { fresh(it, nowMs) } != true }?.let { return it }
    return rest.minByOrNull { book.getValue(it).atMs }   // stable: first of equal ages wins
}

/** A round between surveys: the ranked hosts, with the last of [SURVEY_KEEP] slots given to [explore] if there is one. */
fun roundServers(ranked: List<String>, explore: String?): List<String> =
    if (explore == null) ranked.take(SURVEY_KEEP) else ranked.take(SURVEY_KEEP - 1) + explore

/** The book as one prefs string: host:rttNs:atMs, ',' between hosts. Host names only, no location. */
fun bookToString(book: Map<String, HostRecord>): String = book.values.joinToString(",") { "${it.host}:${it.rttNs}:${it.atMs}" }

fun bookFromString(s: String): Map<String, HostRecord> = s.split(',').mapNotNull { e ->
    val f = e.split(':')
    if (f.size != 3) null else {
        val rtt = f[1].toLongOrNull(); val at = f[2].toLongOrNull()
        if (f[0].isEmpty() || rtt == null || at == null) null else HostRecord(f[0], rtt, at)
    }
}.associateBy { it.host }

/*
 * BL-103 (all hosts) and the "Internet time servers" screen. The full list of public stratum 1 hosts lives in
 * assets/ntp-servers.json, so it can be updated without touching code. A survey asks only the nearest [SURVEY_ASK] of the
 * phone's pool; rounds between surveys ask [SURVEY_KEEP] (ranking + explore slot), so the explore slot slowly tries the rest,
 * nearest first. A host that doesn't answer gets a -1 result: it's skipped on this phone and tried again when it is the
 * longest-untried host, or after its result expires.
 */

/** A survey asks at most this many hosts, nearest first in the prior order (one packet each, at most once an hour). */
const val SURVEY_ASK = 25

/** One listed host: name, region (EU, NA, SA, ASIA, AFR), operator, city and the city's coordinates, and when it was checked. */
class NtpHost(val host: String, val region: String, val operator: String, val city: String, val lat: Double, val lon: Double, val verified: String)

/** The regions in list order; the phone's own region goes first ([regionOrder]). */
val NTP_REGIONS = listOf("EU", "NA", "ASIA", "SA", "AFR")

/**
 * The asset's hosts. The file is a JSON object whose "hosts" array holds flat objects of string and number fields; this
 * reads only that shape (no JSON library, so simtest can run it). Entries without a host name or coordinates are skipped,
 * duplicates keep the first.
 */
fun parseNtpHosts(json: String): List<NtpHost> {
    val start = json.indexOf("\"hosts\"").takeIf { it >= 0 } ?: return emptyList()
    val obj = Regex("\\{[^{}]*\\}")
    val field = Regex("\"(\\w+)\"\\s*:\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|(-?[0-9][0-9.eE+-]*))")
    val out = LinkedHashMap<String, NtpHost>()
    for (m in obj.findAll(json, start)) {
        val f = HashMap<String, String>()
        for (g in field.findAll(m.value)) f[g.groupValues[1]] = g.groups[2]?.value ?: g.groupValues[3]
        val host = f["host"]?.let { cleanHostName(it) } ?: continue
        val lat = f["lat"]?.toDoubleOrNull() ?: continue
        val lon = f["lon"]?.toDoubleOrNull() ?: continue
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || host in out) continue
        out[host] = NtpHost(host, f["region"]?.uppercase() ?: "EU", f["operator"] ?: "", f["city"] ?: "", lat, lon, f["verified"] ?: "")
    }
    return out.values.toList()
}

/** The phone's region from its time zone (then country, for South America), as before BL-103's asset. */
fun phoneRegion(tzId: String, country: String): String = when {
    tzId.startsWith("Europe/") || tzId.startsWith("Atlantic/") -> "EU"
    tzId.startsWith("America/") && country in setOf("BR", "AR", "CL", "UY", "PY", "PE", "CO", "VE", "BO", "EC") -> "SA"
    tzId.startsWith("America/") || tzId.startsWith("US/") || tzId.startsWith("Canada/") -> "NA"
    tzId.startsWith("Asia/") || tzId.startsWith("Australia/") || tzId.startsWith("Pacific/") -> "ASIA"   // no AU/NZ host answers stratum 1
    tzId.startsWith("Africa/") -> "AFR"
    else -> "EU"
}

/** Regions nearest-likely first: the phone's own, then Africa's neighbour Europe, then the list order. */
fun regionOrder(own: String): List<String> = (listOf(own) + (if (own == "AFR") listOf("EU") else emptyList()) + NTP_REGIONS).distinct()

/** Every listed host in region order for this phone (no location needed); hosts keep the file's order inside a region. */
fun tzOrder(hosts: List<NtpHost>, own: String): List<String> {
    val order = regionOrder(own)
    return hosts.sortedBy { h -> order.indexOf(h.region).let { if (it < 0) order.size else it } }.map { it.host }
}

/** Which hosts the phone may ask. Auto: every listed host. Choose: only the ticked ones. */
enum class NtpMode { AUTO, CHOOSE }

/**
 * The phone's pool, in [ordered] order (listed hosts, region order) with the user's [added] hosts after them. Auto: all of
 * them. Choose: only those in [chosen]; if none of the ticked hosts is left (e.g. all removed from the list), Auto's pool, so
 * the clock always has servers. Added hosts were checked at stratum 1 when added; rounds still keep only stratum 1 answers.
 */
fun ntpPool(ordered: List<String>, added: List<String>, mode: NtpMode, chosen: Set<String>): List<String> {
    val all = (ordered + added).distinct()
    if (mode == NtpMode.AUTO) return all
    return all.filter { it in chosen }.ifEmpty { all }
}

/** The hosts a survey asks: the nearest [SURVEY_ASK] of the prior order. */
fun surveyHosts(prior: List<String>): List<String> = prior.take(SURVEY_ASK)

/**
 * A typed host name, cleaned: trimmed, lower case, without a scheme, port or trailing dot. Null unless it looks like a DNS
 * name with at least one dot (labels of letters, digits and hyphens, 1-63 long, 253 at most) or an IPv4 address.
 */
fun cleanHostName(typed: String): String? {
    var s = typed.trim().lowercase()
    s = s.substringAfter("://").substringBefore('/').trimEnd('.')
    if (s.count { it == ':' } == 1) s = s.substringBefore(':')
    if (s.isEmpty() || s.length > 253 || '.' !in s) return null
    val ipv4 = s.split('.').let { p -> p.size == 4 && p.all { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) && it.toInt() <= 255 } }
    if (ipv4) return s
    val label = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
    val labels = s.split('.')
    return if (labels.all { label.matches(it) } && !labels.last().all(Char::isDigit)) s else null
}

/** The verdict on a typed host after one check: added only when it answered at stratum 1. */
fun addHostVerdict(probe: HostProbe): String? = when {
    probe.dnsFailed -> "Can't find ${probe.host}: the name didn't resolve. Check the spelling and your connection. Not added."
    !probe.answered -> "${probe.host} didn't answer as a time server (no NTP reply in 3 s). It may not be an NTP server, or this network blocks NTP. Not added."
    probe.stratum != 1 -> "${probe.host} answered, but it isn't a primary time server (level ${probe.stratum}, needs 1). Not added."
    else -> null
}

/** BL-108: the verbose log's per-host list, like [probesCsv] but a round trip over [capMs] gets " (RTT 312 ms > 250 cap)". The CSV is unchanged. */
fun probesLog(probes: List<HostProbe>, capMs: Long): String = probes.joinToString("; ") { p ->
    val base = probesCsv(listOf(p))
    if (p.rttNs > capMs * 1_000_000L) "$base (RTT ${Math.round(p.rttNs / 1e6)} ms > $capMs cap)" else base
}

/*
 * BL-008: neighbours' best servers. A phone answering a nearby phone's borrowed-time question (PeerTime, same Wi-Fi subnet, direct
 * connection) adds its best-ranked listed host names to the answer, comma-separated, at most [SHARE_MAX] and [SHARE_MAX_CHARS].
 * Host names only: no addresses, no locations, no keys. The receiver treats them as candidates for its survey and explore slot;
 * every host still has to answer at stratum 1 here, and the intersection, IQR and mean are unchanged.
 */
const val SHARE_MAX = 6
const val SHARE_MAX_CHARS = 200

/** The wire text: the first [SHARE_MAX] of [ranked] that are in [listed] (public list hosts only; the listener's own added hosts stay private). */
fun shareHosts(ranked: List<String>, listed: Set<String>): String {
    val out = StringBuilder()
    var n = 0
    for (h in ranked) {
        if (h !in listed || n >= SHARE_MAX) continue
        if (out.length + h.length + 1 > SHARE_MAX_CHARS) break
        if (n > 0) out.append(',')
        out.append(h); n++
    }
    return out.toString()
}

/** Host names from a neighbour's text: cleaned, DNS names only (no IP addresses), distinct, at most [SHARE_MAX]. Anything else is dropped. */
fun parseSharedHosts(s: String): List<String> =
    s.take(SHARE_MAX_CHARS + 56).split(',').mapNotNull { cleanHostName(it) }.filter { !Regex("[0-9.]+").matches(it) }.distinct().take(SHARE_MAX)

/** Shared hosts this phone may use: Choose mode only those in [pool] (the ticked hosts); Auto any. Expired ones are the caller's to drop. */
fun sharedCandidates(shared: List<String>, pool: Set<String>, mode: NtpMode): List<String> =
    if (mode == NtpMode.CHOOSE) shared.filter { it in pool } else shared

/** The prior order with the neighbours' hosts first (a fresh phone's survey and explore slot try them before the rest). */
fun withShared(prior: List<String>, shared: List<String>): List<String> = (shared + prior).distinct()

/** BL-116: NIST and NICT ask clients to poll no more than once per 256 s (minpoll 8); other hosts keep only the 4 s guard. */
fun minAskIntervalMs(host: String): Long {
    val h = host.lowercase()
    return if (h.endsWith(".nist.gov") || h.endsWith(".nict.jp") || h.endsWith(".nict.go.jp")) 256_000L else 4_000L
}

/** True when [host] may be asked now: never asked, or last asked at least its minimum interval ago (elapsed-realtime ms). */
fun mayAsk(host: String, lastAskedMs: Long?, nowMs: Long): Boolean =
    lastAskedMs == null || nowMs - lastAskedMs >= minAskIntervalMs(host)
