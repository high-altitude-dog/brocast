package org.beachsync.proto

import java.util.Locale
import kotlin.math.abs

/*
 * The plain event log: what changed during a run, in plain words.
 * A low-priority thread compares readings of the app's existing counters once a second, so nothing here
 * ever runs on the audio thread. Plain Kotlin (no Android calls), so simtest can run it on a desktop.
 */

/** A duration in adaptive units at three significant figures, as design/ui-spec.md asks. Always positive. */
fun fmtDuration(ns: Double): String {
    if (ns.isNaN() || ns.isInfinite()) return "—"
    val a = abs(ns)
    if (a == 0.0) return "0 µs"   // zero is under 1 ms too
    if (a < 1e3) return "%.0f ns".format(Locale.ROOT, a)
    val (v, unit) = when {
        a < 1e6 -> a / 1e3 to "µs"
        a < 1e9 -> a / 1e6 to "ms"
        else -> a / 1e9 to "s"
    }
    val digits = when { v < 10 -> 2; v < 100 -> 1; else -> 0 }
    return "%.${digits}f %s".format(Locale.ROOT, v, unit)
}

/** A value given in milliseconds, in microseconds (or nanoseconds) when it is under 1 ms, as the user decided on 2 Nov. [digits] applies to the milliseconds form. */
fun fmtMillis(ms: Double, digits: Int = 1): String {
    if (ms.isNaN() || ms.isInfinite()) return "—"
    val a = abs(ms)
    if (a < 1.0) return (if (ms < 0) "-" else "") + fmtDuration(a * 1e6)
    return "%.${digits}f ms".format(Locale.ROOT, ms)
}

/** Calibration results, always in whole µs (user, 26 Dec 2026): 18,490 µs. */
fun fmtMicros(ms: Double): String =
    if (ms.isNaN() || ms.isInfinite()) "—" else java.text.DecimalFormat("#,##0", java.text.DecimalFormatSymbols(Locale.ROOT)).format(Math.round(ms * 1000)) + " µs"

/** The same, with a sign in front. */
fun fmtSigned(ns: Double): String = when {
    ns.isNaN() || ns.isInfinite() -> "—"
    ns < 0 -> "−" + fmtDuration(ns)
    else -> "+" + fmtDuration(ns)
}

enum class Lane { CLOCK, AUDIO, NET, OUTPUT }

/**
 * What kind of thing happened. The shape carries the type on the timeline and in the log (colour-blind safe); the lane only groups rows.
 * [glyph] is for text copies (clipboard, CSV); the screens draw the shape themselves, so no font has to carry it.
 */
enum class Kind(val glyph: String, val label: String) {
    SYNC("✚", "Sync"), NTP("▲", "NTP"), SATELLITE("◆", "Satellite"), AUDIO("●", "Audio"), OUTPUT("■", "Output"),
    STATION("▼", "Station"), MESH("⬟", "Mesh"), ERROR("✕", "Error"), YOU("○", "You");

    companion object {
        fun of(lane: Lane) = when (lane) { Lane.CLOCK -> SYNC; Lane.AUDIO -> AUDIO; Lane.NET -> STATION; Lane.OUTPUT -> OUTPUT }
    }
}

/** [text] is the plain line; [detail] says how it happened, in a developer's terms (sources, figures, thresholds, what was applied). */
class Event(val boot: Long, val utc: Long?, val lane: Lane, val text: String, val detail: String = "", val kind: Kind = Kind.of(lane))

/** A time source in a listener's words: no internal names ("internet time", not "NTP"). */
private fun srcWord(s: Source?): String = when (s) { Source.NTP -> "internet time"; Source.PEER -> "time borrowed from a nearby phone"; else -> s.toString() }

/** The last NTP round as NtpClient made it. Immutable: a new one per round, so a reader never sees half of one. */
class NtpRoundInfo(
    val seq: Int,
    val asked: Int,
    val answered: Int,        // fresh stratum 1 answers this round (others were rejected or timed out)
    val used: Int,
    val of: Int,              // candidates after each server's clock filter
    val method: String,       // "intersection", "mean" or "single", from decideRound
    val boundNs: Double,
    val residualNs: Double,   // this round's offset minus what the fit before it predicted; NaN for the first round
    val spreadNs: Double,     // highest minus lowest candidate offset
    val host: String,
    val stratum: Int,
    val refId: String,
    val rttNs: Long,
    val fitPoints: Int,       // rounds in the NTP fit's window
    val agreeing: Int = 0,    // answers touching the Marzullo overlap; 0 without a majority
)

/** The satellites as GpsTime last saw them. */
class GpsInfo(
    val used: Int, val seen: Int, val gold: Boolean?, val scatterNs: Double, val biasUncNs: Double, val stampUncNs: Double,
    val fitN: Int, val rejected: Int, val resets: Int, val deliveryMs: Double, val chip: String, val constellations: String,
    val bestCn0: Float, val accuracyM: Float,
)

/** The output-latency term and the AudioTrack's own figures. */
class OutputInfo(
    val lagMs: Double, val lagPlusMinusMs: Double, val lagSource: String, val byEarMs: Double, val diagMs: Double,
    val aheadMs: Double, val stampJitterUs: Double, val bufferFrames: Int,
)

/** The renderer, the held gap and where the audio blocks come from. */
class AudioInfo(
    val ratioPpm: Double, val posErrUs: Double, val heldNs: Long, val gapRatePpm: Double, val nudgeMode: String,
    val setName: String?, val blockFrom: String?, val fromFile: Int, val fromMesh: Int, val fromHttp: Int, val silentBlocks: Int,
    val buffered: Int, val fetchMs: Double, val dMs: Long,
)

/** One look at the app's state. */
class Reading(
    val boot: Long,
    val utc: Long?,
    val source: Source?,
    val errNs: Double,
    val gpsLastBoot: Long,       // 0 until the first GPS report
    val underruns: Int,
    val jumps: Int,
    val missingFrames: Long,
    val fetchError: String?,     // null while stream fetches are working
    val fetchErrors: Int,
    val ntpError: String?,       // null while NTP is working
    val route: String?,          // null until there is an output
    val audioError: String?,
    val satellites: Int = 0,
    val ntpMinusGpsNs: Double = Double.NaN,   // NaN unless both fits exist
    val ntpErrNs: Double = Double.NaN,
    // For the technical detail only: none of these start an event on its own, except the NTP round, a satellite grade or count
    // change, a resample change, a set switch and a block source change, and each of those only once the field is given.
    val gpsFit: ClockFit? = null,
    val ntpFit: ClockFit? = null,
    val policy: Policy? = null,
    val switches: Int = 0,
    val ntpRound: NtpRoundInfo? = null,
    val gps: GpsInfo? = null,
    val out: OutputInfo? = null,
    val audio: AudioInfo? = null,
    /** Borrowed flowtime (PeerTime) and the derived nym of the peer it came from. */
    val peerFit: ClockFit? = null,
    val peerNym: String? = null,
)

private fun ppm(x: Double) = if (x.isNaN()) "—" else "%+.2f ppm".format(Locale.ROOT, x)
private fun ms1(x: Double) = if (x.isNaN()) "—" else "%.1f ms".format(Locale.ROOT, x)
private fun pm(ns: Double) = "±" + fmtDuration(ns)

/** How a fit runs: UTC − boot at this instant, rate, bound now and how fast it grows. */
fun fitDetail(fit: ClockFit?, boot: Long): String {
    if (fit == null) return "no fit yet"
    val off = fit.utcAt(boot) - boot
    return "UTC−boot %.6f s, boot clock rate %s, bound %s growing %s/s (fit epoch %.0f s ago)".format(
        Locale.ROOT, off / 1e9, ppm(fit.slope * 1e6), pm(fit.errAt(boot)), fmtDuration(fit.growth * 1e9), (boot - fit.boot0) / 1e9)
}

/** What one NTP round did, step by step. Follows NtpClient: stratum 1 only, nearest first, clock filter, then decideRound. */
fun ntpDetail(n: NtpRoundInfo?): String {
    if (n == null) return "NTP: no round yet"
    val how = when (n.method) {
        "intersection" -> "Marzullo intersection: ${n.agreeing} of ${n.of} intervals (offset ± bound, widened 50 ppm for drift) overlap " +
            "the majority, ${n.of - n.agreeing} rejected as falsetickers; IQR fences on those ${n.agreeing}: ${n.used} kept, " +
            "${n.agreeing - n.used} rejected; mean of the ${n.used} taken; bound = mean's distance to the overlap's far edge"
        "mean" -> "no majority overlap, so IQR fences on all ${n.of}: ${n.used} kept, ${n.of - n.used} rejected; " +
            "mean of the ${n.used} taken; bound = mean of their bounds"
        "single" -> "thin round (${n.of} < 4 answers): the single narrowest answer stands in"
        else -> "${n.method}: ${n.used} of ${n.of} kept"
    }
    val res = if (n.residualNs.isNaN()) "first round" else "offset vs previous fit ${fmtSigned(n.residualNs)}"
    return "NTP round #${n.seq}: asked ${n.asked} stratum-1 servers nearest-first (150 ms apart), ${n.answered} answered; " +
        "each server's lowest-RTT answer of its last 4 kept (clock filter, so a server asked now that timed out may still count: candidates can exceed answered); candidate spread ${fmtDuration(n.spreadNs)}; $how; " +
        "round bound ${pm(n.boundNs)} (each answer's bound is RTT/2 + root distance, at least 1 ms for the round); $res; nearest ${n.host} S${n.stratum} ${n.refId} RTT ${fmtDuration(n.rttNs.toDouble())}; " +
        "fit over ${n.fitPoints} rounds"
}

/** The satellites: how many, which, and how the chip's clock reports were turned into a fit. */
fun gpsDetail(g: GpsInfo?, lastBoot: Long, boot: Long): String {
    if (g == null) return "GNSS: no report"
    val grade = when (g.gold) {
        true -> "Gold (chip stamps each clock report on elapsedRealtimeNanos, stamp σ ${fmtDuration(g.stampUncNs)})"
        false -> "Silver (no chip stamp: stamped on arrival, +5 ms link bound)"
        null -> "grade unknown"
    }
    val age = if (lastBoot > 0) ", last clock report ${fmtDuration((boot - lastBoot).toDouble())} ago" else ""
    val acc = if (g.accuracyM.isNaN() || g.accuracyM <= 0f) "" else ", fix accuracy %.0f m".format(Locale.ROOT, g.accuracyM)
    val cn0 = if (g.bestCn0 > 0f) ", best C/N0 %.0f dB-Hz".format(Locale.ROOT, g.bestCn0) else ""
    return "GNSS ${g.chip}: ${g.used} of ${g.seen} satellites used${if (g.constellations.isNotEmpty()) " (${g.constellations})" else ""}$cn0$acc; " +
        "$grade; clock bias σ ${fmtDuration(g.biasUncNs)}; weighted robust line over ${g.fitN} epochs, scatter ${fmtDuration(g.scatterNs)}, " +
        "${g.rejected} outliers rejected, ${g.resets} resets; delivery ${ms1(g.deliveryMs)}$age"
}

/** The output-latency term: what is added so the sound leaves the speaker or earbud on time. */
fun outputDetail(o: OutputInfo?, route: String?): String {
    if (o == null) return "Output term: not known"
    val pmText = if (o.lagPlusMinusMs.isNaN()) "± unknown" else "± ${ms1(o.lagPlusMinusMs)}"
    val total = o.lagMs + o.byEarMs + o.diagMs
    return "Output term: ${route ?: "no route"}; device/route lag ${ms1(o.lagMs)} $pmText (${o.lagSource})" +
        " + by-ear calibration %+.1f ms + diagnostic %+.1f ms = %.1f ms sent early; ".format(Locale.ROOT, o.byEarMs, o.diagMs, total) +
        "AudioTrack float 48 kHz low-latency, buffer ${o.bufferFrames} frames (${ms1(o.bufferFrames / 48.0)}), " +
        "writes ${ms1(o.aheadMs)} ahead of the output timestamp (getTimestamp, monotonic→boot), stamp jitter ${fmtDuration(o.stampJitterUs * 1e3)}"
}

/** How the renderer is taking flowtime's moves: absorbed, slewed by resampling, held as a gap, or stepped. */
fun correctionDetail(a: AudioInfo?, movedNs: Double, jumps: Int): String {
    val moved = if (movedNs.isNaN()) "" else "flowtime moved ${fmtSigned(movedNs)}; "
    if (a == null) return "${moved}no audio running, so nothing to correct"
    val how = when {
        a.heldNs != 0L && a.gapRatePpm != 0.0 -> "slew: gap ${fmtSigned(a.heldNs.toDouble())} held and closing at ${ppm(a.gapRatePpm)} (${a.nudgeMode}, cap 900 ppm)"
        a.heldNs != 0L -> "gap ${fmtSigned(a.heldNs.toDouble())} held, waiting for Go (${a.nudgeMode})"
        !movedNs.isNaN() && abs(movedNs) > 20e6 -> "step: over 20 ms, the renderer jumped (jumps $jumps)"
        else -> "slew: at most 0.1 ms per fit change, absorbed by the renderer's PI loop (3 ms → 0.1 % rate)"
    }
    return "$moved$how; renderer resampling at ${ppm(a.ratioPpm)}, position error ${fmtSigned(a.posErrUs * 1e3)}"
}

/** Where the audio blocks come from. */
fun blockDetail(a: AudioInfo?): String {
    if (a == null) return "no stream"
    return "Blocks (1 s Opus): last from ${a.blockFrom ?: "—"}; file ${a.fromFile} · mesh ${a.fromMesh} · HTTP ${a.fromHttp} · silent ${a.silentBlocks}; " +
        "${a.buffered} s buffered ahead, last fetch ${ms1(a.fetchMs)}, D = ${a.dMs / 1000} s"
}

/** Turns successive readings into events: one for each change, not one for each second a state lasts. */
class EventDetector(usualPathMs: Double = Double.NaN) {
    private val path = PathWatch(usualPathMs)
    /** How far the way to this phone's speaker is from its usual length, ms ([PathWatch]); 0 when it's as usual or not known. The sound may be out by as much. */
    @Volatile var pathOffMs = 0.0
        private set
    private var source: Source? = null
    private var gpsSeen = false
    private var gpsLost = false
    private var gpsLostSince = 0L
    private var underruns = 0
    private var jumps = 0
    private var missingFrames = 0L
    private var silent = false
    private var silentSince = 0L
    private var silentLast = 0L
    private var silentFrames = 0L
    private var silentReadings = 0
    private var fetchFailing = false
    private var fetchSince = 0L
    private var fetchErrorsAtStart = 0
    private var ntpFailing = false
    private var ntpSince = 0L
    private val fetchTexts = HashSet<String>()
    private val ntpTexts = HashSet<String>()
    private var route: String? = null
    private var audioError: String? = null
    private var tightRef = Double.NaN
    private var tightRefFit: ClockFit? = null
    private var tightSince = -1L
    private var shownFrom = Double.NaN
    private var shownUntil = 0L
    private var checkBadSince = -1L
    private var checkGoodSince = -1L
    private var ntpSeq = 0
    private var gold: Boolean? = null
    private var satsReported = -1
    private var ratioReported = Double.NaN
    private var ratioOff = 0
    private var setName: String? = null
    private var blockFrom: String? = null

    /** True while GPS and internet time disagree by more than internet time's own error (and 50 ms) for 10 s. The design's CLOCK CHECK FAILED. */
    @Volatile var clockCheckFailed = false
        private set

    /** For a short while after a lasting improvement is confirmed, the error it improved on; otherwise NaN. For the screens. */
    @Volatile var tighteningFromNs = Double.NaN
        private set

    private fun chosenFit(r: Reading) = when (r.source) { Source.GPS -> r.gpsFit; Source.NTP -> r.ntpFit; Source.PEER -> r.peerFit; null -> null }

    /** Which clock is in charge and how it got its figure. */
    private fun clockDetail(r: Reading): String = when (r.source) {
        Source.NTP -> "Clock source NTP: ${ntpDetail(r.ntpRound)}; fit: ${fitDetail(r.ntpFit, r.boot)}"
        Source.GPS -> {
            val hold = if (r.gpsLastBoot > 0 && r.boot - r.gpsLastBoot > 3_000_000_000L) " (HOLDOVER: running the last fit, no fresh reports)" else ""
            "Clock source GPS$hold: ${gpsDetail(r.gps, r.gpsLastBoot, r.boot)}; fit: ${fitDetail(r.gpsFit, r.boot)}"
        }
        Source.PEER -> "Clock source PEER (borrowed from ${r.peerNym ?: "a nearby phone"} over brocast/time/1, used only while there is no GPS or NTP fit): fit: ${fitDetail(r.peerFit, r.boot)}"
        null -> "No clock source"
    }

    private fun selectorDetail(r: Reading): String {
        val eg = r.gpsFit?.errAt(r.boot); val en = r.ntpFit?.errAt(r.boot)
        return "Selector (${r.policy ?: "policy ?"}): GPS ${eg?.let { pm(it) } ?: "none"} vs NTP ${en?.let { pm(it) } ?: "none"}; " +
            "switches only when the other is 20 % better for 10 s (switch #${r.switches})"
    }

    fun update(r: Reading): List<Event> {
        val out = ArrayList<Event>()
        fun add(lane: Lane, text: String, kind: Kind = Kind.of(lane), detail: String = "") { out.add(Event(r.boot, r.utc, lane, text, detail, kind)) }

        if (r.source != source) {
            val err = if (r.errNs.isNaN() || r.errNs.isInfinite()) "" else " (±${fmtDuration(r.errNs)})"
            add(Lane.CLOCK, when {
                r.source == null -> "No time source: playback has nothing to keep time with"
                source == null -> "Time source is ${srcWord(r.source)}$err: this is what playback now follows"
                else -> "Time source changed from ${srcWord(source)} to ${srcWord(r.source)}$err: playback now follows it"
            }, if (r.source == null) Kind.ERROR else Kind.SYNC, "${selectorDetail(r)}. ${clockDetail(r)}. ${correctionDetail(r.audio, Double.NaN, r.jumps)}")
            source = r.source
        }

        // Tightened: the estimate is at least 20% better and stays so for 10 s. Satellite count alone never triggers it.
        if (r.source == null || r.errNs.isNaN() || r.errNs.isInfinite()) {
            tightRef = Double.NaN; tightSince = -1; shownFrom = Double.NaN; tightRefFit = null
        } else if (tightRef.isNaN() || r.errNs > TIGHT_WORSE * tightRef) {
            tightRef = r.errNs; tightSince = -1; shownFrom = Double.NaN; tightRefFit = chosenFit(r)
        } else if (r.errNs < TIGHT_BETTER * tightRef && tightRef >= TIGHT_FLOOR_NS) {
            if (tightSince < 0) tightSince = r.boot
            if (r.boot - tightSince >= TIGHT_HOLD_NS) {
                val sats = if (r.satellites > 0) ", ${r.satellites} satellites" else ""
                val now = chosenFit(r)
                val ref = tightRefFit
                val moved = if (now != null && ref != null) (now.utcAt(r.boot) - ref.utcAt(r.boot)).toDouble() else Double.NaN
                add(Lane.CLOCK, "Timing tightened from ±${fmtDuration(tightRef)} to ±${fmtDuration(r.errNs)}$sats: keeping the better time", Kind.SYNC,
                    "Error ${pm(tightRef)} → ${pm(r.errNs)} (better by ≥20 %, held 10 s). ${clockDetail(r)}. Correction: ${correctionDetail(r.audio, moved, r.jumps)}. " +
                        outputDetail(r.out, r.route))
                if (shownFrom.isNaN()) shownFrom = tightRef   // a second step straight after keeps the first figure
                shownUntil = r.boot + TIGHT_SHOW_NS
                tightRef = r.errNs; tightSince = -1; tightRefFit = now
            }
        } else tightSince = -1
        if (r.boot >= shownUntil) shownFrom = Double.NaN
        tighteningFromNs = shownFrom

        // The cross-check: both clocks can't be right. Internet time is rough (tens to hundreds of ms), so it only counts when the gap is bigger than its own error.
        if (!r.ntpMinusGpsNs.isNaN() && !r.ntpErrNs.isNaN()) {
            val limit = maxOf(CHECK_MIN_NS, r.ntpErrNs)
            fun why() = "NTP fit minus GPS fit at the same boot instant ${fmtSigned(r.ntpMinusGpsNs)}, limit ${pm(limit)} (max of 50 ms and NTP's own bound), must hold 10 s. " +
                "${ntpDetail(r.ntpRound)}. ${gpsDetail(r.gps, r.gpsLastBoot, r.boot)}"
            if (abs(r.ntpMinusGpsNs) > limit) {
                checkGoodSince = -1
                if (checkBadSince < 0) checkBadSince = r.boot
                if (!clockCheckFailed && r.boot - checkBadSince >= CHECK_HOLD_NS) {
                    clockCheckFailed = true
                    add(Lane.CLOCK, "GPS and internet time differ by ${fmtDuration(abs(r.ntpMinusGpsNs))} (internet time ±${fmtDuration(r.ntpErrNs)}): clock check failed, so the time can't be trusted yet", Kind.ERROR, why())
                }
            } else {
                checkBadSince = -1
                if (clockCheckFailed) {
                    if (checkGoodSince < 0) checkGoodSince = r.boot
                    if (r.boot - checkGoodSince >= CHECK_HOLD_NS) { clockCheckFailed = false; add(Lane.CLOCK, "GPS and internet time agree again: clock check passed", Kind.SYNC, why()) }
                }
            }
        }

        val n = r.ntpRound
        if (n != null && n.seq != ntpSeq) {
            ntpSeq = n.seq
            add(Lane.CLOCK, "Internet time round: ${n.used} of ${n.of} servers agreed, ±${fmtDuration(n.boundNs)}", Kind.NTP,
                "${ntpDetail(n)}. NTP fit: ${fitDetail(r.ntpFit, r.boot)}${if (r.source == Source.NTP) " (in charge)" else " (not in charge: ${srcWord(r.source)} is)"}")
        }

        if (r.gpsLastBoot > 0) {
            if (!gpsSeen) { gpsSeen = true; add(Lane.CLOCK, "First GPS time report: the satellites are sharing their clock", Kind.SATELLITE, gpsDetail(r.gps, r.gpsLastBoot, r.boot)) }
            val age = r.boot - r.gpsLastBoot
            if (!gpsLost && age > GPS_LOST_NS) {
                gpsLost = true; gpsLostSince = r.gpsLastBoot
                add(Lane.CLOCK, "GPS lost, no report for ${age / 1_000_000_000L} s: holding time from the last fit, with the error growing", Kind.SATELLITE,
                    "HOLDOVER: last GPS fit keeps running: ${fitDetail(r.gpsFit, r.boot)}; ${selectorDetail(r)}. ${gpsDetail(r.gps, r.gpsLastBoot, r.boot)}")
            } else if (gpsLost && age <= GPS_LOST_NS) {
                gpsLost = false
                add(Lane.CLOCK, "GPS back after ${(r.gpsLastBoot - gpsLostSince) / 1_000_000_000L} s: timing tightening again", Kind.SATELLITE,
                    "${gpsDetail(r.gps, r.gpsLastBoot, r.boot)}; fit: ${fitDetail(r.gpsFit, r.boot)}")
            }
        }
        val g = r.gps
        if (g != null) {
            if (g.gold != null && gold != null && g.gold != gold) {
                add(Lane.CLOCK, "Satellite timing now ${if (g.gold) "Gold" else "Silver"}", Kind.SATELLITE, gpsDetail(g, r.gpsLastBoot, r.boot))
            }
            if (g.gold != null) gold = g.gold
            if (satsReported < 0 || abs(g.used - satsReported) >= SATS_STEP) {
                if (satsReported >= 0 || g.used > 0) add(Lane.CLOCK, "Satellites in use: ${g.used} of ${g.seen}", Kind.SATELLITE, gpsDetail(g, r.gpsLastBoot, r.boot))
                satsReported = g.used
            }
        }

        val a = r.audio
        if (r.underruns > underruns) {
            add(Lane.AUDIO, "Audio ran dry (×${r.underruns - underruns}): played silence and stayed in step", Kind.AUDIO,
                "AudioTrack.underrunCount ${underruns} → ${r.underruns}: the output drained its buffer before the next 5 ms write (240 frames @ 48 kHz). " +
                    "Each chunk's time comes from the output timestamp, not from frames written, so the timeline kept running and sync held. ${outputDetail(r.out, r.route)}")
        }
        underruns = r.underruns
        if (r.jumps > jumps) {
            add(Lane.AUDIO, "Audio was more than 20 ms out (×${r.jumps - jumps}): moved straight to the right point", Kind.AUDIO,
                "Step: the renderer's read position differed from flowtime at the ear by more than 20 ms (960 frames), too far to resample, so it jumped (jumps ${r.jumps}). " +
                    "${correctionDetail(a, Double.NaN, r.jumps)}. ${clockDetail(r)}")
        }
        jumps = r.jumps
        // One line when a silence starts, and one when it ends if it lasted more than a single reading.
        if (r.missingFrames > missingFrames) {
            val lost = r.missingFrames - missingFrames
            if (!silent) {
                silent = true; silentSince = r.boot; silentFrames = 0L; silentReadings = 0
                add(Lane.AUDIO, "Audio ran dry for ${fmtDuration(lost * 1e9 / (FRAMES_PER_MS * 1000))}: played silence and stayed in step", Kind.AUDIO,
                    "Buffer underrun in the block ring: $lost frames needed had no decoded block yet, filled with zeros; the read position kept advancing on flowtime. ${blockDetail(a)}")
            }
            silentFrames += lost; silentReadings++; silentLast = r.boot
        } else if (silent && r.boot - silentLast >= SILENCE_OVER_NS) {
            silent = false
            if (silentReadings > 1) {
                add(Lane.AUDIO, "Audio back after ${(silentLast - silentSince) / 1_000_000_000L} s: ${fmtDuration(silentFrames * 1e9 / (FRAMES_PER_MS * 1000))} of sound was missing", Kind.AUDIO,
                    "$silentFrames frames missing over $silentReadings readings; no missing frames for 3 s. ${blockDetail(a)}")
            }
        }
        missingFrames = r.missingFrames
        if (r.audioError != null && r.audioError != audioError) add(Lane.AUDIO, "Audio output error: ${r.audioError}. Trying to carry on", Kind.ERROR, outputDetail(r.out, r.route))
        audioError = r.audioError

        if (a != null) {
            // Resampling: a lasting change of 100 ppm or more in the renderer's rate (3 readings in a row), not each wobble.
            if (ratioReported.isNaN()) { if (!a.ratioPpm.isNaN()) ratioReported = a.ratioPpm }
            else if (!a.ratioPpm.isNaN() && abs(a.ratioPpm - ratioReported) >= RATIO_STEP_PPM) {
                if (++ratioOff >= 3) {
                    add(Lane.AUDIO, "Playback rate now ${ppm(a.ratioPpm)} to stay on flowtime", Kind.AUDIO,
                        "Resample: linear-interpolation rate ${ppm(ratioReported)} → ${ppm(a.ratioPpm)} (PI loop on read position vs flowtime at the ear, KP 3 ms → 0.1 %, " +
                            "integral learns the audio clock's rate, cap ±1000 ppm), includes gap closing ${ppm(a.gapRatePpm)}; position error ${fmtSigned(a.posErrUs * 1e3)}")
                    ratioReported = a.ratioPpm; ratioOff = 0
                }
            } else ratioOff = 0
            if (a.setName != null && a.setName != setName) {
                if (setName != null) add(Lane.AUDIO, "Set switch: now ${a.setName}", Kind.AUDIO,
                    "Edition running order moved to the next set between two 1 s blocks (no restart: one stream epoch); Opus decoder reset at the file's first block; was $setName. ${blockDetail(a)}")
                setName = a.setName
            }
            if (a.blockFrom != null && a.blockFrom != blockFrom) {
                add(Lane.AUDIO, "Audio blocks now from ${a.blockFrom}", Kind.AUDIO, "Block source ${blockFrom ?: "none"} → ${a.blockFrom}. ${blockDetail(a)}")
                blockFrom = a.blockFrom
            }
        }

        if (r.fetchError != null && !fetchFailing) {
            fetchFailing = true; fetchSince = r.boot; fetchErrorsAtStart = r.fetchErrors - 1
            fetchTexts.clear(); fetchTexts.add(r.fetchError)
            add(Lane.NET, "Can't reach the station: ${r.fetchError}. Playing from downloads", Kind.ERROR,
                "Manifest/block fetch failed (${r.fetchErrors} errors this run); retrying every 1 s; playing what the ring already holds. ${blockDetail(a)}")
        } else if (r.fetchError != null && fetchTexts.size < MAX_FAIL_TEXTS && fetchTexts.add(r.fetchError)) {
            add(Lane.NET, "Still can't reach the station: ${r.fetchError}. Playing from downloads", Kind.ERROR, "${r.fetchErrors} errors this run. ${blockDetail(a)}")
        } else if (r.fetchError == null && fetchFailing) {
            fetchFailing = false
            add(Lane.NET, "Station reachable again after ${(r.boot - fetchSince) / 1_000_000_000L} s: ${r.fetchErrors - fetchErrorsAtStart} requests failed meanwhile", Kind.STATION, blockDetail(a))
        }

        if (r.ntpError != null && !ntpFailing) {
            ntpFailing = true; ntpSince = r.boot
            ntpTexts.clear(); ntpTexts.add(r.ntpError)
            add(Lane.NET, "Can't reach internet time: ${r.ntpError}. Using satellites if they are on", Kind.ERROR,
                "No usable stratum-1 answer (non-stratum-1 replies are rejected); retry in 4, 8 then 16 s. NTP fit keeps running: ${fitDetail(r.ntpFit, r.boot)}")
        } else if (r.ntpError != null && ntpTexts.size < MAX_FAIL_TEXTS && ntpTexts.add(r.ntpError)) {
            // Each server's message once: NTP cycles through its servers, which would otherwise add a line every poll.
            add(Lane.NET, "Still can't reach internet time: ${r.ntpError}", Kind.ERROR, "NTP fit: ${fitDetail(r.ntpFit, r.boot)}")
        } else if (r.ntpError == null && ntpFailing) {
            ntpFailing = false
            add(Lane.NET, "Internet time reachable again after ${(r.boot - ntpSince) / 1_000_000_000L} s: nothing was missed", Kind.NTP, ntpDetail(r.ntpRound))
        }

        if (r.route != null && r.route != route) {
            add(Lane.OUTPUT, if (route == null) "Output is ${r.route}: audio is sent early to match its delay" else "Output changed to ${r.route}: audio now sent early to match its delay",
                Kind.OUTPUT, (if (route != null) "Route change $route → ${r.route}. " else "") + outputDetail(r.out, r.route))
            route = r.route
        }
        r.out?.let { o -> path.see(if (r.route?.startsWith("speaker") == true) o.aheadMs else Double.NaN, r.boot) }?.let { off ->
            pathOffMs = off
            val by = "%.0f ms".format(Locale.ROOT, abs(off))
            add(Lane.OUTPUT, if (off == 0.0) "The way to this phone's speaker is its usual length again" else "The way to this phone's speaker is $by ${if (off < 0) "shorter" else "longer"} than usual, so its sound may be about $by ${if (off < 0) "late" else "early"}",
                Kind.OUTPUT, "Playback writes ${ms1(r.out.aheadMs)} ahead of the output time stamps. Nothing is corrected for this. " + outputDetail(r.out, r.route))
        }
        return out
    }

    private companion object {
        const val GPS_LOST_NS = FlowTime.GPS_BREAK_NS
        const val CHECK_MIN_NS = 50_000_000.0
        const val CHECK_HOLD_NS = 10_000_000_000L
        const val FRAMES_PER_MS = 48L
        const val SILENCE_OVER_NS = 3_000_000_000L   // this long with nothing missing ends a silence
        const val TIGHT_BETTER = 0.8
        const val TIGHT_WORSE = 1.25
        const val TIGHT_HOLD_NS = 10_000_000_000L
        const val TIGHT_SHOW_NS = 10_000_000_000L
        const val MAX_FAIL_TEXTS = 8              // a message that varies each time can't fill the log
        const val TIGHT_FLOOR_NS = 100_000.0      // below 0.1 ms, changes are routine and not worth an entry
        const val SATS_STEP = 4                   // a change of this many satellites in use is worth a line
        const val RATIO_STEP_PPM = 100.0
    }
}

/** The newest events for the screen. Every event also goes to [sink], which writes the full record. */
class EventLog(private val keep: Int = 20000, private val sink: (Event) -> Unit = {}) {
    private val list = ArrayDeque<Event>()

    /** How many events have ever been added, so the screen can tell when to redraw. */
    @Volatile var total = 0
        private set

    @Synchronized
    fun add(e: Event) {
        list.addLast(e)
        if (list.size > keep) list.removeFirst()
        total++
        sink(e)
    }

    @Synchronized fun latest(): Event? = list.lastOrNull()

    /** The latest in plain words: the engine's own trace lines are for the log and the file. */
    @Synchronized fun told(): Event? = list.lastOrNull { !it.text.startsWith("Mesh: ") }

    /** Newest first. */
    @Synchronized fun recent(max: Int): List<Event> = list.takeLast(max).reversed()
}
