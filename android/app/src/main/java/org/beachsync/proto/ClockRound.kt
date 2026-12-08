package org.beachsync.proto

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * "How the clock is set" (hand-off 75 §1): one NTP round (NtpClient.lastSnapshot) as the sheet draws it. Mirrors web/src/shell/clock-view.ts so the
 * page and the app teach the same picture. Pure arithmetic apart from the holder; screens read it, the audio thread never does.
 */

/** Where the sheet finds the idle clock's NTP client when no session is playing, so it has a round to show while stopped. */
object ClockRounds {
    @Volatile var idleNtp: NtpClient? = null
}

/** The server's short name and city, for the chart's labels. The app knows the host, so it shows it (hand-off 75). */
fun serverLabel(host: String): String = listedLabel(host, NtpServers.hosts) ?: when {
    // 6 Dec: listed hosts take their operator and city from assets/ntp-servers.json above. Before that every *.nist.gov showed
    // "Gaithersburg", though NIST's -b hosts are in Boulder and -wwv in Fort Collins (Pixel in Edmonton: all 12 looked like one site).
    host.endsWith("-g.nist.gov") -> "NIST · Gaithersburg"
    host.endsWith("-b.nist.gov") -> "NIST · Boulder"
    host.endsWith("-wwv.nist.gov") -> "NIST · Fort Collins"
    host.endsWith("nist.gov") -> "NIST"
    host.endsWith("npl.co.uk") -> "NPL · Teddington"
    host.endsWith("ptb.de") -> "PTB · Braunschweig"
    host.endsWith("oma.be") -> "ROB · Brussels"
    host == "ntp.metas.ch" -> "METAS · Bern"
    host == "hora.roa.es" -> "ROA · San Fernando"
    host.endsWith("inrim.it") -> "INRiM · Turin"
    host == "ntp.obspm.fr" -> "OBSPM · Paris"
    host == "ntp.sp.se" -> "SP · Borås"
    host.endsWith("colorado.edu") -> "NIST · Boulder"
    host.endsWith("usno.navy.mil") -> "USNO · Washington"
    host == "time.nrc.ca" -> "NRC · Ottawa"
    host == "ntp.nict.jp" -> "NICT · Tokyo"
    host.endsWith("mfeed.ad.jp") -> "MFEED · Tokyo"
    host == "time.kriss.re.kr" -> "KRISS · Daejeon"
    host == "stdtime.gov.hk" -> "HKO · Hong Kong"
    host == "time.stdtime.gov.tw" -> "TL · Taipei"
    host == "ntp.ntsc.ac.cn" -> "NTSC · Xi'an"
    host.endsWith("nim.ac.cn") -> "NIM · Beijing"
    host == "ntp.nml.csiro.au" -> "NMI · Sydney"
    host.endsWith("ntp.br") -> "NIC.br · São Paulo"
    host == "ntp.shoa.cl" -> "SHOA · Valparaíso"
    host == "ntp.inti.gob.ar" -> "INTI · Buenos Aires"
    host == "ntp.on.br" -> "ON · Rio de Janeiro"
    host == "ntp.measurement.govt.nz" -> "MSL · Lower Hutt"
    else -> "pool server"
}

/** The server's reference clock in words, for the caption. */
fun refWords(refId: String): String = when (refId.uppercase()) {
    "GPS", "GPSS", "GNSS", "GAL", "GLO" -> "GPS clock"
    "PPS" -> "PPS clock"
    "" -> "server"
    else -> "atomic clock"
}

/** A span on the chart, as fractions of its width, 0 at the left edge. */
class Span(val left: Float, val width: Float)

class SheetRow(
    val label: String, val left: Float, val width: Float, val dot: Float, val agree: Boolean, val gps: Boolean,
    val offLeft: Boolean, val offRight: Boolean, val outside: String, val rtt: String, val says: String, val fate: NtpFate?, val bound: Double,
)

class SheetView(
    val rows: List<SheetRow>, val band: Span, val mean: Span, val ticks: List<Pair<Float, String>>,
    val cut: Boolean, val half: Double, val agreeing: Int, val n: Int, val gpsDisagrees: Boolean, val averageBound: Double,
)

private val STEPS = doubleArrayOf(0.005, 0.01, 0.02, 0.05, 0.1, 0.15, 0.2, 0.25, 0.3, 0.4, 0.5, 1.0, 2.0, 5.0, 10.0)

/** Seconds as the web shows them: whole ms from 10 ms, one decimal from 1 ms, two below. */
fun fmtSecMs(s: Double): String {
    val ms = abs(s) * 1000
    return when { ms >= 10 -> "%.0f"; ms >= 1 -> "%.1f"; else -> "%.2f" }.format(java.util.Locale.ROOT, ms)
}
fun signedSecMs(s: Double): String = (if (s < -5e-7) "−" else if (s > 5e-7) "+" else "") + fmtSecMs(s)

/** What averaging every answer would say (the interquartile mean of all of them, bound = mean of their bounds), in seconds from Brocast's time. */
fun averageOf(r: NtpRoundSnapshot): Pair<Double, Double> {
    val offs = r.servers.map { it.offRelNs / 1e9 }
    val f = iqrFences(offs)
    val kept = r.servers.filter { f == null || (it.offRelNs / 1e9 >= f.first && it.offRelNs / 1e9 <= f.second) }.ifEmpty { r.servers }
    return Pair(kept.sumOf { it.offRelNs } / kept.size / 1e9, max(kept.sumOf { it.boundNs } / kept.size / 1e9, MIN_BOUND_S))
}

/** Why an answer was left out, in a listener's words; null when it was used. */
fun leftOutReason(f: NtpFate): String? = when (f) {
    NtpFate.KEPT -> null
    NtpFate.REJECTED_BY_INTERSECTION -> "Left out: its range misses where the others overlap."
    NtpFate.REJECTED_BY_IQR -> "Left out: its range holds the overlap, but its reading is outside the middle half of the answers that do."
    NtpFate.REJECTED_THIN_ROUND -> "Left out: too few answers to compare, so only the narrowest counts."
}

/**
 * The chart for [r], on one axis centred on the time Brocast uses (0). [gpsOff]/[gpsBound] (seconds from that time) add GPS
 * as the top row when it's on. [maxRows] keeps the narrowest few plus every left-out answer (the inline Time signals version).
 */
fun sheetView(r: NtpRoundSnapshot, gpsOff: Double?, gpsBound: Double?, maxRows: Int = Int.MAX_VALUE): SheetView {
    val cut = r.majority && r.method == "intersection" && !r.overlapLoRelNs.isNaN()
    val oLo = r.overlapLoRelNs / 1e9; val oHi = r.overlapHiRelNs / 1e9
    val (meanOff, meanBound) = averageOf(r)
    val half = if (cut) (oHi - oLo) / 2 else r.boundNs / 1e9
    var need = max(max(meanBound + abs(meanOff), r.boundNs / 1e9), 0.001)
    if (cut) need = max(need, max(abs(oLo), abs(oHi)))
    for (a in r.servers) if (a.fate != NtpFate.REJECTED_BY_INTERSECTION) need = max(need, max(abs(a.loRelNs), abs(a.hiRelNs)) / 1e9)
    val axis = STEPS.firstOrNull { it >= need * 1.06 } ?: STEPS.last()
    fun x(v: Double) = 0.5 + 0.5 * v / axis
    fun clamp(v: Double) = min(1.0, max(0.0, v))
    fun span(lo: Double, hi: Double): Span { val l = clamp(x(lo)); return Span(l.toFloat(), max(clamp(x(hi)) - l, 0.0).toFloat()) }

    val sorted = r.servers.sortedBy { it.widenedNs }
    val used = sorted.filter { it.fate == NtpFate.KEPT }
    val shown = if (sorted.size <= maxRows) sorted else used.take(maxRows) + sorted.filter { it.fate != NtpFate.KEPT }
    val rows = ArrayList<SheetRow>()
    var gpsDisagrees = false
    if (gpsOff != null && gpsBound != null) {
        gpsDisagrees = abs(gpsOff) > 2 * max(half, 0.0005)
        val s = span(gpsOff - gpsBound, gpsOff + gpsBound)
        val holds = if (gpsDisagrees) "GPS and internet time disagree: using internet time." else "Its tick should sit inside the overlap: that is the safety check."
        rows.add(SheetRow("GPS · this phone", s.left, max(s.width, 0.004f), clamp(x(gpsOff)).toFloat(), !gpsDisagrees, true, false, false, "", "–",
            "GPS · this phone · satellites · says the time is ${signedSecMs(gpsOff)} ms from Brocast's, ±${fmtSecMs(gpsBound)} ms. $holds", null, gpsBound))
    }
    for (a in shown) {
        val off = a.offRelNs / 1e9; val lo = a.loRelNs / 1e9; val hi = a.hiRelNs / 1e9
        val label0 = serverLabel(a.host)
        val label = when (a.fate) { NtpFate.REJECTED_BY_INTERSECTION -> "$label0 · outside the overlap"; NtpFate.REJECTED_BY_IQR -> "$label0 · outlier"; else -> label0 }
        val why = leftOutReason(a.fate)
        val where = why ?: if (cut) "Its range holds the overlap." else "Counted in the average."
        val s = span(lo, hi)
        rows.add(SheetRow(
            label, s.left, s.width, clamp(x(off)).toFloat(), a.fate == NtpFate.KEPT, false,
            x(lo) < 0, x(hi) > 1,
            if (x(lo) > 1) "${signedSecMs(off)} ms →" else if (x(hi) < 0) "← ${signedSecMs(off)} ms" else "",
            fmtSecMs(a.rttNs / 1e9) + " ms",
            "$label0 · ${refWords(a.refId)} · round trip ${fmtSecMs(a.rttNs / 1e9)} ms (best of its last 4) · says the time is between ${signedSecMs(lo)} and ${signedSecMs(hi)} ms of Brocast's. $where",
            a.fate, a.widenedNs / 1e9,
        ))
    }
    val ticks = listOf(-1.0, -0.5, 0.0, 0.5, 1.0).map { k -> (0.5 + 0.5 * k).toFloat() to if (k == 0.0) "0" else signedSecMs(k * axis) }
    return SheetView(
        rows,
        if (cut) span(oLo, oHi) else span(-r.boundNs / 1e9, r.boundNs / 1e9),
        span(meanOff - meanBound, meanOff + meanBound), ticks, cut, max(half, 0.001),
        if (cut) r.agreeing else r.used, r.of, gpsDisagrees, meanBound,
    )
}
