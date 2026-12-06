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

/** One host's answer to a survey: answered (any reply at all), its stratum (0 if none) and RTT in ns (-1 if none). */
class HostProbe(val host: String, val answered: Boolean, val stratum: Int, val rttNs: Long)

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
