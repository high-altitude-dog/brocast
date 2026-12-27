package org.beachsync.proto

import android.Manifest
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.os.Build
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

class Settings(
    val url: String, val stream: Boolean, val policy: Policy, val pitchHz: Double, val lagMs: Double, val channel: Int,
    val nudgeMode: NudgeMode, val nudgePeriodS: Double?, val tickPattern: Int = Renderer.PATTERN_OFF,
    val soloSlot: Int = 0, val soloCount: Int = 0, val library: Boolean = false,
    /** Where [lagMs] came from ("table", "earcup", "adjusted by ear", "typed" ...) and its ±, NaN if not known. For the event log. */
    val lagSource: String = "typed", val lagPlusMinusMs: Double = Double.NaN,
    /** The Woofer channel's crossover, level and polarity (hand-off 78). */
    val woofer: WooferParams = WooferParams.DEFAULT,
    /** Run a test (hand-off 79): the test's own folder for the CSVs, and for a test of the clock alone no audio thread, so there can't be a sound. */
    val folder: File? = null, val silent: Boolean = false,
)

/** A run of text in the status grid. Live numbers are [mono], so their digits don't jitter as they update. */
class StatusPart(val text: String, val mono: Boolean = false, val good: Boolean = false)

/** A row of the status grid. An [error] takes its own line, and tapping it opens the event log for [errorLane]. */
class StatusRow(val label: String, val parts: List<StatusPart>, val error: String? = null, val errorLane: Lane? = null)

/** One test run: the time sources, the stream, the audio thread, the event log and four CSV logs. */
class Session(ctx: Context, val s: Settings, private val satellitesOn: Boolean) {
    private val appCtx = ctx.applicationContext
    private val dir: File = s.folder ?: ctx.getExternalFilesDir(null) ?: ctx.filesDir
    val name = "run-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.UK).format(Date())
    val startBoot = nowBoot()
    private val lagNs = (s.lagMs * 1e6).roundToLong()
    private val statusLog = CsvLog(File(dir, "$name-status.csv"), STATUS_HEADER, LogPlan.THIN_AFTER)
    private val gpsLog = CsvLog(File(dir, "$name-gps.csv"),
        "boot_ns,utc_minus_boot_ns,gold,bias_unc_ns,er_unc_ns,leap_s,leap_from_chip,resid_vs_fit_ns,hw_discontinuities,arrival_minus_stamp_ns,sats_used,tow_decoded,fit_published,gps_err_ns")
    private val ntpLog = CsvLog(File(dir, "$name-ntp.csv"),
        "boot_mid_ns,utc_minus_boot_ns,rtt_ns,bound_ns,stratum,ref_id,host,ntp_minus_gps_us,round_ms,survey,asked,answered,candidates,hosts")
    private val gnssDiagLog = CsvLog(File(dir, "$name-gnss-diag.csv"),
        "arrival_boot_ns,has_full_bias,bias_unc_ns,has_leap,sats_seen,sats_used,meas,tow_decoded,gal_time,bds_time,glo_time,cn0_best,cn0_4th,cn0_median,n_gps,n_sbas,n_glo,n_qzss,n_bds,n_gal,n_irn,verdict," +
        "has_bias_unc,arrival_minus_stamp_ns,stamp_band_ns,accepted_total,fit_n,gps_err_ns,gps_live,flow_mode,stamp_steps,rejected_no_fix_total,implied_vs_fit_ns")
    // BL-001/BL-006 guard: one row per trigger (stamp step, restart, recovery, start gate, fit start, leap missing), also in the event log.
    private val gpsGuardLog = CsvLog(File(dir, "$name-gps-guard.csv"), "arrival_boot_ns,kind,arrival_minus_stamp_ns,band_ns,sats_used,tow_decoded,leap_from_chip,restarts,detail")
    private val orbitLog = if (OrbitStore.ON) CsvLog(File(dir, "$name-gps-orbits.csv"), OrbitTime.HEADER) else null   // BL-170: time from a few satellites and their orbits; logged only
    val gps = GpsTime(ctx, gpsLog, gnssDiagLog, gpsGuardLog, orbitLog).also { g -> g.onNote = { text, detail -> note(Lane.CLOCK, text, Kind.SATELLITE, detail) } }
    val ntp = NtpClient(ntpLog) { HoldStore.saveRound(ctx.applicationContext) }
    // Logging only (7 Dec): TEL (phone wall clock) minus NTP and GPS, and its steps.
    private val telLog = CsvLog(File(dir, "$name-tel.csv"), TelTrack.HEADER).also { l -> TelTrack.log = l; TelTrack.onStep = { t, d -> note(Lane.CLOCK, t, Kind.SYNC, d) } }
    val stream = if (s.stream) StreamClient(if (s.library) LocalSupply(LibraryStore.get(ctx)) else HttpSupply(s.url), lagNs) else null
    val renderer = Renderer(s.pitchHz, stream, s.channel, s.tickPattern, s.soloSlot, s.soloCount).also { it.woofer = s.woofer }
    val nudge = NudgeControl(s.nudgeMode, s.nudgePeriodS) { note(Lane.AUDIO, it, Kind.SYNC, nudgeDetail()) }
    val play = Playout(renderer, stream, lagNs, nudge)
    val folder: String = dir.absolutePath
    private val eventCsv = CsvLog(File(dir, "$name-events.csv"), "boot_ns,flow_utc_ns,lane,kind,text,detail")
    val events = EventLog { e -> eventCsv.row(e.boot, e.utc, e.lane, e.kind, quote(e.text), quote(e.detail)) }
    private val detector = EventDetector(LatencyTable.pathMs(android.os.Build.MODEL))
    @Volatile private var watching = true

    /** Once a second, whether or not the screen is on: the event log and status.csv. */
    private val watcher = Thread({
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (watching) {
            checkEvents()
            logRow(nowBoot())
            try { Thread.sleep(1000) } catch (_: InterruptedException) { }
        }
    }, "events")

    /** Picks the time source and hands flowtime to the audio thread, whether or not the screen is on. */
    private val control = Thread({
        while (watching) {
            val boot = nowBoot()
            FlowTime.reselect(boot)
            nudge.tick(boot, FlowTime.fit())
            try { Thread.sleep(100) } catch (_: InterruptedException) { }
        }
    }, "nudge")

    // Assistance while the run is alive, on its own low-priority thread (never the UI or audio thread): once online, then at most every 6 h
    // (docs/gnss-indoor-research.md rec. 3). The time of the last request is shared with the between-sessions job (WarmJob), in prefs.
    @Volatile private var assistedThisRun = false
    private val warmer = Thread({
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (watching) {
            try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
            if (!watching) break
            val located = appCtx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (located && FlowTime.netUp && WarmJob.assistDue(appCtx)) {
                WarmJob.markAssist(appCtx)
                assistedThisRun = true
                note(Lane.CLOCK, "satellite assistance requested: " + gps.requestAssistance(), Kind.SYNC)
            } else if (located && FlowTime.netUp && GnssAb.assistEveryStart && !assistedThisRun) {
                // A/B assist-every-start: once per run, ignoring the 6 h limit (the limit is not reset by it)
                assistedThisRun = true
                note(Lane.CLOCK, "A/B assist-every-start: satellite assistance requested: " + gps.requestAssistance(), Kind.SYNC)
            }
        }
    }, "assist")

    fun start() {
        FlowTime.beginRun(s.policy)   // fits already running stay, so Play never leaves flowtime without a source
        runCatching { File(dir, "$name-info.txt").writeText(info()) }   // a full phone still plays
        note(Lane.CLOCK, "Run started: time source setting ${s.policy}, satellites ${if (satellitesOn) "on" else "off"}", Kind.YOU,
            "${Build.MANUFACTURER} ${Build.MODEL}, API ${Build.VERSION.SDK_INT}; GNSS chip ${gps.chip}, raw clocks ${gps.reportsRaw}; " +
                "NTP: stratum 1 only, nearest first, clock filter then Marzullo intersection (IQR mean when no majority), every ${NtpSettings.intervalMin} min after a 4-round burst; " +
                "${info().lineSequence().first { it.startsWith("mode:") }}; ${outputDetail(outputInfo(), null)}")
        note(Lane.CLOCK, GnssAb.line(appCtx), Kind.SYNC)
        if (satellitesOn) gps.start()
        ntp.start()
        stream?.start()
        control.start()
        if (s.silent) play.state = "off: a test of the clock alone" else play.start()
        watcher.start()
        warmer.start()
    }

    /** A call or other short interruption. Called from the main thread, never the audio thread. */
    fun mute(on: Boolean) { interrupted = on; play.muted = on || quiet }
    private var interrupted = false

    /** Made quiet by the listener: no sound from this phone, but the timeline runs on, so it comes back in step at once. The end of a call leaves it quiet. */
    var quiet by androidx.compose.runtime.mutableStateOf(false)
        private set
    fun makeQuiet(on: Boolean) {
        if (quiet == on) return
        quiet = on; play.muted = on || interrupted
        note(Lane.AUDIO, if (on) "Made quiet by you" else "Sound back on", Kind.YOU, "Volume only: the timeline and the rate nudge run on")
    }

    /** Gaps in this phone's sound, looked at once a second on the watcher's thread. */
    val gaps = SoundGaps()

    /** What a visit to the lock page did to the sound, so that a test can tell. */
    fun logLockPage(seconds: Long, gapsDuring: Int, jitterUs: Double, openedMs: Long) =
        note(Lane.AUDIO, "Lock screen page: $seconds s, " + if (gapsDuring == 0) "no gaps in the sound" else "$gapsDuring gaps in the sound", Kind.AUDIO,
            "underruns ${play.underruns}, gaps in the run ${gaps.count}, highest output stamp jitter ${if (jitterUs.isNaN()) "—" else "%.0f µs".format(java.util.Locale.ROOT, jitterUs)}, first picture after $openedMs ms, kept still: ${gaps.still}")

    /** The music's level under the news (hand-off 47): volume only, the timeline never pauses. Never the audio thread. */
    fun setGain(g: Float) { play.gain = g }

    fun stop() {
        play.running = false
        stream?.running = false; stream?.interrupt()
        ntp.running = false; ntp.interrupt()
        gps.close()
        play.join(500)
        watching = false
        control.interrupt(); control.join(500)
        watcher.interrupt(); watcher.join(500)
        warmer.interrupt(); warmer.join(500)
        note(Lane.CLOCK, "Run stopped", Kind.YOU, "underruns ${play.underruns}, jumps ${renderer.jumps}, missing frames ${renderer.missingFrames}, source switches ${FlowTime.switches}, NTP rounds ${ntp.samples}")
        statusLog.close(); gpsLog.close(); gnssDiagLog.close(); gpsGuardLog.close(); orbitLog?.close(); ntpLog.close(); eventCsv.close()
        if (TelTrack.log === telLog) { TelTrack.log = null; TelTrack.onStep = null }
        telLog.close()
    }

    /** The stereo side, changed while playing; the audio thread picks it up on its next chunk. */
    fun setChannel(channel: Int) { renderer.channel = channel }

    /** The Woofer's settings, as one new snapshot; the audio thread glides to them over its next chunks. */
    fun setWoofer(p: WooferParams) { renderer.woofer = p }

    /** "Use satellites" during a run. The audio keeps playing: flowtime carries on from the last fit, then picks the best source. */
    fun setSatellites(on: Boolean) {
        if (on == gps.active) return
        if (on) gps.start() else gps.stop()
        note(Lane.CLOCK, "Satellites turned ${if (on) "on" else "off"} by you", Kind.YOU,
            if (on) "GNSS measurements + status registered; a fresh GPS fit starts, the last one runs as holdover meanwhile" else "GNSS unregistered; FlowTime keeps the last GPS fit as holdover: ${fitDetail(FlowTime.gps, nowBoot())}")
    }

    /**
     * The Sync view's temporary diagnostic offset (ms, larger plays earlier). Logged, because it changes what is heard; it ends with the session.
     * It rides on the lag kept by ear ([keptNs]), so both reach the audio thread as the one value it already reads.
     */
    fun setDiagnosticOffsetMs(ms: Double) {
        play.extraLagNs = keptNs + Math.round(ms * 1e6)
        note(Lane.AUDIO, if (ms == 0.0) "Diagnostic audio offset cleared" else "Diagnostic audio offset set to %+.0f ms (%s)".format(java.util.Locale.ROOT, ms, if (ms > 0) "plays earlier" else "plays later"),
            Kind.YOU, "extraLagNs = by-ear ${keptNs / 1e6} ms + diagnostic $ms ms, read by the audio thread on its next 5 ms chunk. ${outputDetail(outputInfo(), outputName())}")
    }
    val diagnosticOffsetMs get() = (play.extraLagNs - keptNs) / 1e6

    /** Lag kept as calibration by ear during this run. The saved value applies from the next start; this keeps the sound where it is until then. */
    @Volatile private var keptNs = 0L

    /** The diagnostic offset becomes kept lag. The audio thread's value doesn't change, so the sound doesn't move. */
    fun keepDiagnostic() {
        keptNs = play.extraLagNs
        note(Lane.AUDIO, "Lag adjusted by ear: the audio offset is kept as calibration", Kind.YOU, outputDetail(outputInfo(), outputName()))
    }

    /** Kept lag added after the diagnostic offset was already removed (the Sync view's Keep-it toast), so the sound goes back to where it was nudged. */
    fun keepOffsetMs(ms: Double) {
        val diag = play.extraLagNs - keptNs
        keptNs += Math.round(ms * 1e6)
        play.extraLagNs = keptNs + diag
        note(Lane.AUDIO, "Lag adjusted by ear: %+.0f ms kept as calibration".format(java.util.Locale.ROOT, ms), Kind.YOU, outputDetail(outputInfo(), outputName()))
    }
    val lagInUseMs get() = s.lagMs + keptNs / 1e6

    /** From the UI thread: the channel chip's change, for the event log. */
    fun logChannel(text: String) = note(Lane.AUDIO, text, Kind.YOU, "Renderer channel map: the next 150 ms crossfades from the old mapping to the new one" + if (renderer.channel == Renderer.WOOFER) "; Woofer reads the stream ${"%.2f".format(java.util.Locale.ROOT, Woofer.delayMs(renderer.woofer))} ms ahead (filter group delay + 10 ms limiter look-ahead), bass preset ${renderer.woofer.preset}" else "")

    /** From the speaker guard (main thread): a lost speaker in Woofer mode and what was done about it. */
    fun logGuard(text: String) = note(Lane.OUTPUT, text, Kind.of(Lane.OUTPUT), "Speaker guard: muted on the loss, waited ${SpeakerGuardLogic.SETTLE_MS} ms for a flap, " +
        "then set media volume to at most ${(SpeakerGuardLogic.LOW_FRACTION * 100).toInt()}% and unmuted")

    private fun note(lane: Lane, text: String, kind: Kind = Kind.of(lane), detail: String = "") {
        val boot = nowBoot()
        events.add(Event(boot, FlowTime.fit()?.utcAt(boot), lane, text, detail, kind))
    }

    /** The nudge's state, for its own lines. Runs on the control thread, inside NudgeControl's lock. */
    private fun nudgeDetail(): String {
        val boot = nowBoot()
        val st = nudge.state
        return "Nudge ${nudge.mode}: fit change ≤ 0.1 ms is absorbed by the renderer; above 20 ms Auto steps; between, slew by resampling at |gap| / period " +
            "(capped 900 ppm); held gap now ${fmtSigned(st.heldAt(boot).toDouble())}, rate %+.1f ppm; renderer at %+.1f ppm, position error %s. Clock: %s".format(
                Locale.ROOT, st.rateAt(boot) * 1e6, (renderer.ratio - 1) * 1e6, fmtSigned(renderer.posErrUs * 1e3), fitDetail(FlowTime.fit(), boot))
    }

    private fun outputInfo() = OutputInfo(
        s.lagMs, s.lagPlusMinusMs, s.lagSource, keptNs / 1e6, diagnosticOffsetMs, play.aheadMs, play.stampDevUs,
        try { play.track?.bufferSizeInFrames ?: 0 } catch (_: Exception) { 0 },
    )

    private fun gpsInfo(): GpsInfo {
        val g = gps
        val sats = g.sats
        val by = sats.filter { it.used }.groupingBy { it.letter }.eachCount().entries.sortedByDescending { it.value }.joinToString(" ") { "${it.key}${it.value}" }
        return GpsInfo(g.used, g.seen, g.gold, g.rmsNs, g.biasUncNs, g.erUncNs, g.fitN, g.rejected, g.resets, g.deliveryMs, g.chip, by,
            sats.maxOfOrNull { it.cn0DbHz } ?: 0f, g.accuracyM)
    }

    private fun audioInfo(boot: Long): AudioInfo {
        val st = stream
        val c = st?.blockCounts
        val held = nudge.state
        return AudioInfo((renderer.ratio - 1) * 1e6, renderer.posErrUs, held.heldAt(boot), held.rateAt(boot) * 1e6, nudge.mode.name,
            st?.manifest?.source?.ifEmpty { null }, c?.last, c?.file ?: 0, c?.mesh ?: 0, c?.http ?: 0, c?.silent ?: 0,
            st?.buffered ?: 0, st?.fetchMs ?: Double.NaN, st?.manifest?.dMs ?: 0L)
    }

    /** Runs on the watcher thread only. It reads the counters the status grid already shows. */
    private fun checkEvents() {
        gaps.look(play.underruns, SystemClock.elapsedRealtime())
        val boot = nowBoot()
        val fit = FlowTime.fit()
        val found = detector.update(Reading(
            boot, fit?.utcAt(boot), FlowTime.chosen, fit?.errAt(boot) ?: Double.NaN,
            if (gps.active) gps.lastBoot else 0L, play.underruns, renderer.jumps, renderer.missingFrames,
            stream?.lastError, stream?.errors ?: 0, ntp.lastError,
            if (play.track != null) routeName(play) else null, play.error, gps.used,
            ntpMinusGpsNs = run {
                val g = FlowTime.gps; val n = FlowTime.ntp
                if (g != null && n != null) (n.utcAt(boot) - g.utcAt(boot)).toDouble() else Double.NaN
            },
            ntpErrNs = FlowTime.ntp?.errAt(boot) ?: Double.NaN,
            gpsFit = FlowTime.gps, ntpFit = FlowTime.ntp, policy = FlowTime.policy, switches = FlowTime.switches,
            ntpRound = ntp.lastRound, gps = if (gps.active) gpsInfo() else null, out = outputInfo(), audio = audioInfo(boot),
            peerFit = FlowTime.peer, peerNym = FlowTime.peerNym,
        ))
        for (e in found) events.add(e)
        // A failed clock check means GPS can't be trusted (6 Dec, moto g32: 189 ms out with no stamp step): AUTO follows NTP until it passes.
        FlowTime.gpsVetoed = detector.clockCheckFailed
    }

    private fun info() = buildString {
        appendLine("phone: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        appendLine("android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), build ${Build.FINGERPRINT}")
        appendLine("gnss chip: ${gps.chip}; raw clock reports: ${gps.reportsRaw}; satellites at start: ${if (satellitesOn) "on" else "off"}")
        appendLine("mode: ${when {
            s.library -> "library on this phone, ${channelName()} channel" + if (s.soloCount > 0) ", solo ${s.soloSlot} of ${s.soloCount}" else ""
            s.stream && s.soloCount > 0 -> "stream from ${s.url}, ${channelName()} channel, solo ${s.soloSlot} of ${s.soloCount}"
            s.stream -> "stream from ${s.url}, ${channelName()} channel"
            s.tickPattern == Renderer.PATTERN_A -> "tick pattern A"
            s.tickPattern == Renderer.PATTERN_B -> "tick pattern B"
            else -> "tick at ${s.pitchHz} Hz"
        }}")
        appendLine("time source: ${s.policy}; headphone lag: ${s.lagMs} ms")
    }

    private fun channelName() = when (s.channel) { Renderer.LEFT -> "left"; Renderer.RIGHT -> "right"; Renderer.WOOFER -> "woofer"; else -> "both" }

    private fun logRow(boot: Long) {
        val fit = FlowTime.fit()
        val g = gps
        val st = stream
        statusLog.row(
            boot, fit?.utcAt(boot), FlowTime.chosen, fit?.errAt(boot),
            FlowTime.gps?.errAt(boot), FlowTime.ntp?.errAt(boot),
            g.gold, g.used, g.seen, g.rmsNs, FlowTime.gps?.slope?.times(1e6),
            if (g.lastBoot > 0) (boot - g.lastBoot) / 1e6 else null,
            ntp.minusGpsUs, ntp.rttMs, ntp.boundMs,
            play.state, renderer.posErrUs, (renderer.ratio - 1) * 1e6, renderer.jumps,
            play.underruns, renderer.missingFrames, play.aheadMs, play.stampDevUs,
            st?.serverMinusFlowMs, nudge.gapAt(boot), nudge.state.rateAt(boot) * 1e6,
            st?.buffered, st?.fetchMs, (SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()) / 1000,
        )
    }

    /** The source line above the status grid, such as "GPS (holdover)" or "PEER (from <derived nym>)". */
    fun sourceName(boot: Long): String {
        val src = FlowTime.chosen ?: return "No source"
        val name = if (src == Source.PEER) peerSourceName() else src.name
        return if (FlowTime.mode(boot) == ClockMode.HOLD) "$name (holdover)" else name
    }

    /** The sync error shown to the listener: flowtime and the output lag's uncertainty combined, plus any gap being held, which is real sync error. */
    fun syncErrorNs(boot: Long, outputLagUncNs: Double = 0.0): Double {
        val fit = FlowTime.fit() ?: return Double.NaN
        val flow = fit.errAt(boot)
        return Math.sqrt(flow * flow + outputLagUncNs * outputLagUncNs) + abs(nudge.gapAt(boot)).toDouble()
    }

    /** The line beside the clock, such as "Gold · 14 of 16 sats · switches 1". */
    fun sourceDetail(): String {
        val switches = "switches ${FlowTime.switches}"
        if (!gps.active) return "Satellites off · $switches"
        val grade = when (gps.gold) { true -> "Gold · "; false -> "Silver · "; null -> "" }
        return "$grade${gps.used} of ${gps.seen} sats · $switches"
    }

    /** True while a better error estimate is being confirmed, with the figure it improves on. */
    fun tighteningFromNs() = detector.tighteningFromNs

    /** True while GPS and internet time disagree beyond internet time's own error: one of them is wrong. */
    val clockCheckFailed get() = detector.clockCheckFailed
    val pathOffMs get() = detector.pathOffMs

    /** The test bench's status grid, from the fields design/ui-spec.md names. */
    fun statusRows(boot: Long): List<StatusRow> {
        fun t(text: String) = StatusPart(text)
        fun n(text: String, good: Boolean = false) = StatusPart(text, mono = true, good = good)
        val rows = ArrayList<StatusRow>()

        val output = mutableListOf(
            t("${routeName(play)} · ahead "), n(fmtMs(play.aheadMs)), t(" · jitter "), n(fmtDuration(play.stampDevUs * 1e3)),
            t(" · underruns "), n(play.underruns.toString()),
        )
        if (play.state != "streaming" && play.state != "ticking") output.add(t(" · ${play.state}"))
        rows.add(StatusRow("OUTPUT", output, play.error, Lane.AUDIO))

        val posNs = renderer.posErrUs * 1e3
        rows.add(StatusRow("PLAYOUT", listOf(
            t("position "), n(fmtSigned(posNs), good = abs(posNs) < 5e6), t(" · nudge "), n("%+.0f ppm".format(Locale.ROOT, (renderer.ratio - 1) * 1e6)),
            t(" · jumps "), n(renderer.jumps.toString()), t(" · missing "), n(renderer.missingFrames.toString()),
        )))

        val st = stream
        if (st != null) {
            val m = st.manifest
            val parts = if (m == null) listOf(t("connecting to ${s.url}")) else listOf(
                t("#"), n(m.newest.toString()), t(" · "), n("${st.buffered} s"), t(" buffered · "), n(st.errors.toString()),
                t(" errors · server−flow "), n(fmtSigned(st.serverMinusFlowMs * 1e6)),
            )
            rows.add(StatusRow("STREAM", parts, st.lastError, Lane.NET))
        }

        val gap = nudge.gapAt(boot)
        val mode = if (nudge.mode == NudgeMode.AUTO) "Auto" else "Manual"
        rows.add(StatusRow("GAP", when {
            gap == 0L -> listOf(n("0"), t(" · $mode"))
            nudge.state.closing -> listOf(n(fmtDuration(gap.toDouble())), t(" · $mode · closes in "), n(fmtDuration(nudge.secondsLeft(boot) * 1e9)))
            else -> listOf(n(fmtDuration(gap.toDouble())), t(" · $mode · paused"))
        }))

        val ntpParts = if (ntp.samples == 0) listOf(t("asking ${ntp.host}")) else listOf(
            t("${ntp.host} S${ntp.stratum} · rtt "), n(fmtMs(ntp.rttMs)), t(" · NTP−GPS "), n(fmtSigned(ntp.minusGpsUs * 1e3)),
        )
        rows.add(StatusRow("NTP", ntpParts, ntp.lastError, Lane.NET))

        val fitted = FlowTime.gps
        rows.add(StatusRow("GPS", when {
            !gps.active -> listOf(t("off · position stays on phone"))
            fitted == null || gps.lastBoot == 0L -> listOf(t(gps.status))
            else -> listOf(
                t("scatter "), n(fmtDuration(gps.rmsNs)), t(" · clock "), n("%+.2f ppm".format(Locale.ROOT, fitted.slope * 1e6)),
                t(" · delivery "), n(fmtMs(gps.deliveryMs)),
            )
        }))

        rows.add(StatusRow("LOG", listOf(n("$name-*.csv"))))
        return rows
    }

    /** The output in use, such as "speaker" or "Bluetooth". */
    fun outputName() = routeName(play)

    private fun routeName(p: Playout): String {
        val d = try { p.track?.routedDevice } catch (_: Exception) { null } ?: return "no output yet"
        val type = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired headphones"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired headset"
            AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB audio"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth LE"
            else -> "output type ${d.type}"
        }
        return "$type \"${d.productName}\""
    }

    companion object {
        
        const val STATUS_HEADER = "boot_ns,flow_utc_ns,source,err_ns,gps_err_ns,ntp_err_ns,gold,sats_used,sats_seen," +
            "gps_scatter_ns,boot_clock_ppm,gps_age_ms,ntp_minus_gps_us,ntp_rtt_ms,ntp_bound_ms," +
            "state,pos_err_us,nudge_ppm,jumps,underruns,missing_frames,ahead_ms,stamp_jitter_us,server_minus_flow_ms," +
            "held_gap_ns,gap_rate_ppm,buffered_s,fetch_ms,asleep_s"   // asleep_s: since the phone started (docs/satellite-slide.md)

        private fun fmtMs(ms: Double) = fmtDuration(ms * 1e6)
        private fun quote(t: String) = "\"" + t.replace("\"", "\"\"") + "\""

        fun nowBoot() = SystemClock.elapsedRealtimeNanos()
    }
}
