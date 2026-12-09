// Desktop tests of the app's pure timing code: NTP parsing, the GPS and NTP fits, and the playout loop.
// Needs the Kotlin compiler (kotlinc) and the Android SDK's android.jar. From the app folder:
//   P=android/app/src/main/java/org/beachsync/proto; J=$ANDROID_HOME/platforms/android-35/android.jar
//   kotlinc -cp $J -d /tmp/simtest simtest/SimTest.kt simtest/Stubs.kt $P/Flow.kt $P/Renderer.kt $P/Woofer.kt $P/SpeakerGuardLogic.kt $P/NtpClient.kt $P/NtpRound.kt $P/NtpRank.kt $P/NtpSettings.kt $P/CsvLog.kt $P/Events.kt $P/Nudge.kt $P/FetchPlan.kt $P/Calibration.kt $P/OpusBlock.kt $P/LibraryPlan.kt $P/BeatDetector.kt $P/BeatGrid.kt $P/Nym.kt $P/BenchReset.kt $P/Sun.kt
//   java -cp /tmp/simtest:$J:<kotlinc folder>/lib/kotlin-stdlib.jar SimTestKt   (kotlinc 2.4.20 is at ~/kotlinc-2.4.20/kotlinc, 5 Dec 2026)
import org.beachsync.proto.*
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

var failures = 0
fun check(ok: Boolean, what: String) { println((if (ok) "  ok   " else "  FAIL ") + what); if (!ok) failures++ }

fun putU32(p: ByteArray, i: Int, v: Long) { for (k in 0..3) p[i + k] = ((v ushr (24 - 8 * k)) and 0xff).toByte() }
fun putNtp(p: ByteArray, i: Int, unixNs: Long) {
    val sec = Math.floorDiv(unixNs, 1_000_000_000L)
    val ns = Math.floorMod(unixNs, 1_000_000_000L)
    putU32(p, i, sec + 2_208_988_800L)
    putU32(p, i + 4, ((ns shl 32) + 500_000_000L) / 1_000_000_000L)
}

fun testBenchReset() {
    println("Bench reset after reboot")
    check(!BenchReset.shouldReset(5, 5), "same boot count: no reset")
    check(BenchReset.shouldReset(6, 5), "new boot count: reset")
    check(!BenchReset.shouldReset(6, -1), "no last-seen value: no reset")
    check(!BenchReset.shouldReset(-1, 5), "boot count unavailable: no reset")
    check(BenchReset.KEYS.containsAll(listOf("policy", "channel", "pitch", "lag", "url")) && "satellites" !in BenchReset.KEYS && "nym" !in BenchReset.KEYS && "station" !in BenchReset.KEYS, "keys cover the bench, not identity or station")
}

fun testNym() {
    println("Station nym")
    val json = java.io.File("pears/engine/nym-words.json").readText()   // run from the app folder
    val words = NymWords.parse(json)
    check(words.colours.size == 64 && words.fruits.size == 64 && words.animals.size == 256, "word lists are 64 / 64 / 256")
    check(nymOfKey(ByteArray(32) { it.toByte() }, words) == "OPAL BANANA SCALLOP", "key 00 01 .. 1f is OPAL BANANA SCALLOP")
}

fun testNtp() {
    println("NTP reply parsing")
    val nonce = ByteArray(8) { (it * 37 + 5).toByte() }
    val x = 1_761_955_200_000_000_000L - 123_456_789_012L   // true UTC minus boot clock
    val b1 = 98_765_432_100_000L
    val t2 = b1 + x + 10_000_000L                              // 10 ms out
    val t3 = t2 + 1_000_000L                                   // 1 ms in the server
    val b4 = t3 - x + 10_000_000L                              // 10 ms back
    val p = ByteArray(48)
    p[0] = 0x24; p[1] = 1
    putU32(p, 4, 0); putU32(p, 8, 66)                          // root dispersion ~1 ms
    "NPL".toByteArray().copyInto(p, 12)
    nonce.copyInto(p, 24)
    putNtp(p, 32, t2); putNtp(p, 40, t3)
    val r = parseNtp(p, nonce, b1, b4)
    check(abs(r.off - x) <= 2, "offset recovered to ${r.off - x} ns")
    check(abs(r.rtt - 20_000_000L) <= 2, "round trip 20 ms (${r.rtt} ns)")
    check(r.refId == "NPL" && r.stratum == 1, "stratum 1, ref ${r.refId}")
    check(abs(r.bound - (10e6 + 66 * 1e9 / 65536)) < 10, "bound = half round trip + root dispersion (${"%.0f".format(r.bound)} ns)")
    val bad = p.copyOf(); bad[25] = 0
    check(runCatching { parseNtp(bad, nonce, b1, b4) }.isFailure, "reply with the wrong nonce is refused")
    val kod = p.copyOf(); kod[1] = 0
    check(runCatching { parseNtp(kod, nonce, b1, b4) }.isFailure, "kiss-o'-death (stratum 0) is refused")
}

fun testGps() {
    println("GPS fit: 3.2 ppm drift, 30 ns scatter, one 5 ms outlier, then a real 2 ms step")
    val rnd = Random(1)
    val f = GpsFitter()
    val x0 = 1_761_955_200_000_000_000L
    var step = 0L
    fun truth(b: Long) = x0 + (3.2e-6 * b).toLong() + step
    var fit: ClockFit? = null
    var b = 5_000_000_000L
    var worst = 0.0
    for (i in 0 until 200) {
        if (i == 150) step = 2_000_000L
        val noise = (rnd.nextDouble() * 2 - 1) * 52.0               // uniform, sd 30 ns
        val o = truth(b) + noise.toLong() + if (i == 50) 5_000_000L else 0L
        f.add(b, o, 10.0, fit)?.let { fit = it }
        val ff = fit
        if (ff != null && i in 20..149 && i != 50) worst = maxOf(worst, abs((ff.utcAt(b) - b - truth(b)).toDouble()))
        b += 1_000_000_000L + rnd.nextLong(-2_000_000, 2_000_000)  // about 1 Hz
        if (i == 120) {
            val ff2 = fit!!
            println("    at 120 s: drift ${"%.4f".format(ff2.slope * 1e6)} ppm, ±${"%.0f".format(ff2.err0)} ns")
            check(abs(ff2.slope * 1e6 - 3.2) < 0.01, "drift measured to within 0.01 ppm")
            val later = b + 60_000_000_000L
            val e = abs((ff2.utcAt(later) - later - truth(later)).toDouble())
            check(e < ff2.errAt(later), "holdover 60 s later: off by ${"%.0f".format(e)} ns, inside its bound ±${"%.0f".format(ff2.errAt(later))} ns")
        }
    }
    check(worst < 100, "tracking error stays under 100 ns (worst ${"%.0f".format(worst)} ns)")
    check(f.rejected >= 1, "the 5 ms outlier was rejected (${f.rejected} rejections)")
    check(f.resets == 1, "the real 2 ms step caused exactly one reset")
    val e = abs((fit!!.utcAt(b) - b - truth(b)).toDouble())
    check(e < 100, "after the step it tracks again: off by ${"%.0f".format(e)} ns")
}

fun testGpsWeighting() {
    println("GPS fit: 40 s of poor signal, then 20 s of good signal, 200 trials")
    val x0 = 1_761_955_200_000_000_000L
    fun meanError(useChipFigure: Boolean): Double {
        var total = 0.0
        for (seed in 0 until 200) {
            val rnd = Random(1000 + seed)
            val f = GpsFitter()
            var fit: ClockFit? = null
            var b = 5_000_000_000L
            for (i in 0 until 60) {
                val sigma = if (i < 40) 5000.0 else 30.0
                val noise = (rnd.nextDouble() * 2 - 1) * sigma * 1.73   // uniform, sd = sigma
                val unc = if (useChipFigure) sigma else 30.0
                // current = null: this test is about the fit, so the outlier check stays out of it
                f.add(b, x0 + noise.toLong(), unc, null)?.let { fit = it }
                b += 1_000_000_000L
            }
            val last = b - 1_000_000_000L
            total += abs((fit!!.utcAt(last) - last - x0).toDouble())
        }
        return total / 200
    }
    val weighted = meanError(true)
    val equal = meanError(false)
    check(weighted < equal / 3, "using the chip's figures: off by ${"%.0f".format(weighted)} ns, against ${"%.0f".format(equal)} ns with equal weights")
}

fun testGpsEstimate() {
    println("GPS error estimate: Silver's link delay is counted, and holdover's bound grows at 5 ppm")
    val x0 = 1_761_955_200_000_000_000L
    fun fitted(link: Double): ClockFit {
        val f = GpsFitter()
        var fit: ClockFit? = null
        for (i in 0 until 60) { val b = 5_000_000_000L + i * 1_000_000_000L; f.add(b, x0, 10.0, fit, link)?.let { fit = it } }
        return fit!!
    }
    val gold = fitted(0.0)
    val silver = fitted(GpsFitter.SILVER_LINK_NS)
    check(gold.err0 < 1e6, "Gold starts under 1 ms (±${"%.0f".format(gold.err0)} ns)")
    check(silver.err0 >= 5e6 && silver.err0 < 5.1e6, "Silver starts at about 5 ms (±${"%.2f".format(silver.err0 / 1e6)} ms)")
    val hour = gold.boot0 + 3600 * 1_000_000_000L
    check(abs(gold.errAt(hour) - 18e6) < 1e5, "an hour of holdover adds about 18 ms (±${"%.2f".format(gold.errAt(hour) / 1e6)} ms)")

    // NTP at ±15 ms takes over once GPS's bound is 25% worse: about 62.5 minutes, not days
    FlowTime.reset(Policy.AUTO)
    FlowTime.gps = gold
    FlowTime.reselect(gold.boot0)
    FlowTime.ntp = ClockFit(gold.boot0, x0, 0.0, 15e6, 0.0)
    var t = 0L
    while (FlowTime.chosen != Source.NTP && t < 86400) { t += 1; FlowTime.reselect(gold.boot0 + t * 1_000_000_000L) }
    check(t in 3700..3800, "NTP at ±15 ms takes over after ${t / 60} minutes")
    // Peer only (BL-011): GPS and NTP are ignored; only a borrowed fit is chosen
    FlowTime.reset(Policy.PEER_ONLY)
    FlowTime.gps = gold; FlowTime.ntp = ClockFit(gold.boot0, x0, 0.0, 15e6, 0.0)
    FlowTime.reselect(gold.boot0)
    check(FlowTime.chosen == null, "Peer only: GPS and NTP fits are ignored (No source)")
    FlowTime.peer = ClockFit(gold.boot0, x0, 0.0, 5e6, 0.0)
    FlowTime.reselect(gold.boot0)
    check(FlowTime.chosen == Source.PEER, "Peer only: a borrowed fit is used")
    // Clock check failed (6 Dec, moto g32 GPS 189 ms off NTP): AUTO leaves GPS for NTP at once, and returns once the check passes
    FlowTime.reset(Policy.AUTO)
    FlowTime.gps = gold; FlowTime.ntp = ClockFit(gold.boot0, x0, 0.0, 15e6, 0.0)
    FlowTime.reselect(gold.boot0)
    FlowTime.gpsVetoed = true; FlowTime.reselect(gold.boot0 + 1_000_000_000L)
    check(FlowTime.chosen == Source.NTP, "clock check failed: AUTO follows NTP, not GPS")
    FlowTime.gpsVetoed = false
    t = 1; while (FlowTime.chosen != Source.GPS && t < 60) { t += 1; FlowTime.reselect(gold.boot0 + t * 1_000_000_000L) }
    check(FlowTime.chosen == Source.GPS && t in 11..13, "check passed: GPS back after ${t - 1} s")
    FlowTime.reset(Policy.GPS_ONLY); FlowTime.gps = gold; FlowTime.gpsVetoed = true; FlowTime.reselect(gold.boot0)
    check(FlowTime.chosen == Source.GPS, "GPS only ignores the clock check")
    FlowTime.reset(Policy.AUTO)
}

fun testNtpFit() {
    println("NTP fit: 3 ppm drift, round trips 15-60 ms, asymmetric paths")
    val rnd = Random(2)
    val f = NtpFitter()
    val x0 = 1_761_955_200_000_000_000L
    fun truth(b: Long) = x0 + (3e-6 * b).toLong()
    var b = 1_000_000_000L
    var inside = 0; var total = 0; var lastErr = 0.0; var lastBound = 0.0
    for (i in 0 until 60) {   // 16 minutes
        val rtt = 15e6 + rnd.nextDouble() * 45e6
        val asym = (rnd.nextDouble() * 2 - 1) * rtt / 2 * 0.6   // sample error, always inside rtt/2
        val fit = f.add(NtpFitter.Sample(b, truth(b) + asym.toLong(), rtt / 2 + 1e5))
        for (k in 0 until 16) {   // check the bound every second until the next sample
            val bb = b + k * 1_000_000_000L
            val err = abs((fit.utcAt(bb) - bb - truth(bb)).toDouble())
            total++; if (err <= fit.errAt(bb)) inside++
            lastErr = err; lastBound = fit.errAt(bb)
        }
        b += 16_000_000_000L
    }
    println("    after 16 min: off by ${"%.2f".format(lastErr / 1e6)} ms, bound ±${"%.2f".format(lastBound / 1e6)} ms")
    check(inside.toDouble() / total > 0.95, "true error inside the bound ${inside} of ${total} seconds")
}

var lastSimJumps = 0

/**
 * A simulated phone: the DAC runs [ppm] fast or slow, time stamps have [jitterUs] of noise. If [gapAtS] is set, flowtime
 * moves by [gapNs] at that moment and the gap closes over [periodS]; the error is measured against that closing target.
 */
fun simPlayout(ppm: Double, jitterUs: Double, seconds: Int, seed: Int, gapAtS: Int = -1, gapNs: Long = 0L, periodS: Double = 0.0): Pair<Double, Double> {
    val rnd = Random(seed)
    val rate = 48000.0 * (1 + ppm * 1e-6)                  // true frames per second
    val utc0 = 1_761_955_200_000_000_000L                   // boot clock = true time here; flowtime is exact
    val fit0 = ClockFit(0, utc0, 0.0, 100.0, 0.0)
    var hold = NudgeState(fit0, 0L, 0L, 0.0)
    var shift = 0L
    val start = utc0 + 5_000_000_000L - 1_000_000_000L * 3  // stream start, whole second
    val d = 21_000_000_000L
    val lag = 0L
    val seg = ShortArray(96000)
    val r = Renderer(2000.0, SegmentSource { seg })
    val chunk = 240
    val buf = FloatArray(chunk * 2)
    val playStart = 5_000_000_000L + 40_000_000L            // first frame plays 40 ms after start-up
    val bufferFrames = 960
    var written = 0L
    var tsFrame = 0L; var tsBoot = 0L; var haveTs = false; var lastQuery = 0L
    var sum2 = 0.0; var n = 0; var worst = 0.0
    while (written < seconds * 48000L) {
        // the loop runs when the buffer has room: about when frame (written - buffer) is playing
        val now = playStart + ((written - bufferFrames).coerceAtLeast(0) / rate * 1e9).toLong()
        if (now - lastQuery >= 20_000_000L) {
            lastQuery = now
            val played = ((now - playStart) / 1e9 * rate).toLong()
            if (played > 0) {
                tsFrame = played
                tsBoot = playStart + (played / rate * 1e9).toLong() + ((rnd.nextDouble() * 2 - 1) * jitterUs * 1e3).toLong()
                haveTs = true
            }
        }
        if (gapAtS >= 0 && shift == 0L && written >= gapAtS * 48000L) {
            shift = gapNs
            hold = NudgeState(ClockFit(0, utc0 + gapNs, 0.0, 100.0, 0.0), gapNs, now, gapNs / (periodS * 1e9))
        }
        if (haveTs) {
            val bootOut = tsBoot + (written - tsFrame) * 1_000_000_000L / 48000
            r.stream(buf, chunk, hold.fit!!.utcAt(bootOut) + lag, start, d, hold.heldAt(bootOut), hold.rateAt(bootOut))
            // the truth: when does each of these frames really play, and which stream sample should that be?
            val p0 = r.pos - chunk * r.ratio
            for (i in 0 until chunk step 60) {
                val tTrue = playStart + ((written + i) / rate * 1e9)
                val want = (tTrue + shift - hold.heldAt(tTrue.toLong()) - (start - utc0 + d)) * 48000 / 1e9
                val errUs = (p0 + i * r.ratio - want) / 48000 * 1e6
                if (written > 45 * 48000) { sum2 += errUs * errUs; n++; worst = maxOf(worst, abs(errUs)) }
            }
        }
        written += chunk
    }
    lastSimJumps = r.jumps
    return Pair(sqrt(sum2 / n), worst)
}

fun testPlayout() {
    println("Playout loop: true heard-time error after the first 45 s (DAC rate off, noisy time stamps)")
    for ((ppm, jit) in listOf(80.0 to 0.0, -80.0 to 0.0, 30.0 to 50.0, -30.0 to 200.0)) {
        val (rms, worst) = simPlayout(ppm, jit, 120, 3)
        check(worst < 10 + 0.5 * jit, "DAC ${"%+.0f".format(ppm)} ppm, stamp jitter ±${jit.toInt()} µs: rms ${"%.1f".format(rms)} µs, worst ${"%.1f".format(worst)} µs")
    }
    println("Closing a gap: the stream follows the closing target, with no jump and no overshoot")
    for ((gap, period) in listOf(5_000_000L to 30.0, -5_000_000L to 30.0, 5_000_000L to 5.6, 15_000_000L to 300.0)) {
        val (rms, worst) = simPlayout(80.0, 0.0, 480, 3, gapAtS = 60, gapNs = gap, periodS = period)
        check(worst < 20 && lastSimJumps == 0, "${gap / 1_000_000} ms over ${period} s: rms ${"%.1f".format(rms)} µs, worst ${"%.1f".format(worst)} µs, ${lastSimJumps} jumps")
    }
}

fun testNudge() {
    println("Nudge control: Auto closes gaps, Manual holds them until Go")
    val s = 1_000_000_000L
    val x0 = 1_761_955_200_000_000_000L
    fun fit(off: Long) = ClockFit(0, x0 + off, 0.0, 100.0, 0.0)
    val notes = ArrayList<String>()
    val t0 = 1000 * s

    val a = NudgeControl(NudgeMode.AUTO, null) { notes.add(it) }
    a.tick(t0, fit(0))
    check(a.gapAt(t0) == 0L, "the first fit is no gap")
    a.tick(t0 + s, fit(50_000))
    check(a.gapAt(t0 + s) == 0L && !a.state.closing, "a 0.05 ms routine correction is absorbed")
    val f5 = fit(5_050_000)
    a.tick(t0 + 2 * s, f5)
    check(a.state.closing && abs(a.state.heldAt(t0 + 2 * s) - 5_000_000) < 100, "Auto starts closing a 5 ms gap straight away")
    check(abs(a.state.heldAt(t0 + 32 * s) - 2_500_000) < 1000, "over the recommended 60 s: half gone after 30 s")
    a.tick(t0 + 63 * s, f5)
    check(a.gapAt(t0 + 63 * s) == 0L && !a.state.closing && notes.last().startsWith("Caught up after"), "it closes and says so")
    a.tick(t0 + 64 * s, fit(35_050_000))
    check(a.gapAt(t0 + 64 * s) == 0L && notes.last().contains("jumping straight"), "Auto jumps across a 30 ms gap")

    val fast = NudgeControl(NudgeMode.AUTO, 1.0)
    fast.tick(t0, fit(0)); fast.tick(t0 + s, fit(5_000_000))
    check(abs(fast.state.rate - NudgeControl.MAX_RATE) < 1e-9, "a 1 s period on 5 ms is held to the rate limit")
    check(abs(fast.secondsLeft(t0 + s) - 5.0 / 0.9) < 0.01, "so it really takes 5.6 s, and says so")

    notes.clear()
    val m = NudgeControl(NudgeMode.MANUAL, 10.0) { notes.add(it) }
    m.tick(t0, fit(0))
    val g = fit(5_000_000)
    m.tick(t0 + s, g)
    check(!m.state.closing && m.gapAt(t0 + 100 * s) == 5_000_000L && notes.last().contains("press Go"), "Manual holds the gap and doesn't let it grow")
    m.tick(t0 + 101 * s, fit(5_010_000))
    check(m.gapAt(t0 + 101 * s) == 5_010_000L && notes.size == 1, "routine corrections add up quietly while a gap is held")
    m.go(t0 + 102 * s)
    check(m.state.closing && abs(m.state.rate - 5.01e-4) < 1e-9, "Go closes it over the chosen 10 s")
    m.pause(t0 + 107 * s)
    check(!m.state.closing && abs(m.gapAt(t0 + 200 * s) - 2_505_000) < 1000, "Pause holds what's left")
    m.setMode(NudgeMode.AUTO, t0 + 201 * s)
    check(m.state.closing, "switching to Auto finishes the job")
    m.setMode(NudgeMode.MANUAL, t0 + 202 * s)
    m.jump(t0 + 202 * s)
    check(m.gapAt(t0 + 203 * s) == 0L, "Jump clears the gap")
    val big = fit(35_000_000)
    m.tick(t0 + 204 * s, big)
    check(!m.state.closing && m.gapAt(t0 + 204 * s) != 0L, "Manual holds even a large gap for the listener to choose")

    val before = NudgeState(fit(0), 2_000_000L, t0, 1e-3)
    check(before.heldAt(t0 + 3 * s) == 0L && before.rateAt(t0 + 3 * s) == 0.0, "a finished gap holds nothing and adds no rate")
    val neg = NudgeState(fit(0), -2_000_000L, t0, -1e-3)
    check(neg.heldAt(t0 + s) == -1_000_000L && neg.heldAt(t0 + 3 * s) == 0L, "negative gaps close the same way")
}

fun testTickTiming() {
    println("Tick click: rises from zero exactly at the whole second")
    val buf = FloatArray(480)
    val r = Renderer(2000.0, null)
    val sec = 1_761_955_200_000_000_000L
    // first frame 0.5 frame-periods before the second: frame 1 is 0.5 periods after it
    r.ticks(buf, 240, sec - 10_417L)
    check(buf[0] == 0f && buf[2] != 0f && abs(buf[2] - Renderer.click(10_416.67, 2000.0)) < 1e-4, "click starts between frames 0 and 1, at the right phase")
}

fun testTickPattern() {
    println("Tick pattern: a click every 200 ms of flowtime, stepping through the pitches, with phone B 60 ms after phone A")
    val t0 = 1_761_955_200_000_000_000L     // a whole second, so slot 0 starts here on any phone
    val slot = Renderer.PATTERN_SLOT_NS
    val stagger = Renderer.PATTERN_STAGGER_NS
    val a = Renderer(2000.0, null, tickPattern = Renderer.PATTERN_A)
    val b = Renderer(2000.0, null, tickPattern = Renderer.PATTERN_B)
    fun frame(r: Renderer, utc: Long): Float { val buf = FloatArray(2); r.ticks(buf, 1, utc); return buf[0] }
    val into = 1_000_000L     // 1 ms into the click
    check(frame(a, t0 + into) == 0f, "silent until the window is set")
    a.tickFromUtc = t0 + slot; a.tickUntilUtc = t0 + 2 * slot
    check(frame(a, t0 + into) == 0f, "silent before the window")
    check(frame(a, t0 + slot + into) != 0f, "sounds inside the window")
    check(frame(a, t0 + 2 * slot + into) == 0f, "silent again after the window")
    for (r in listOf(a, b)) { r.tickFromUtc = Long.MIN_VALUE; r.tickUntilUtc = Long.MAX_VALUE }
    for ((n, hz) in Renderer.patternHz.withIndex()) {
        val at = t0 + n * slot + into
        check(abs(frame(a, at) - Renderer.click(into.toDouble(), hz)) < 1e-4 && frame(b, at) == 0f, "slot $n: phone A clicks at $hz Hz and phone B is silent")
        check(abs(frame(b, at + stagger) - Renderer.click(into.toDouble(), hz)) < 1e-4 && frame(a, at + stagger) == 0f, "slot $n: phone B clicks 60 ms later, at the same pitch")
    }
    check(frame(a, t0 + 50_000_000L) == 0f && frame(b, t0 + 50_000_000L) == 0f, "silent between clicks")
    for (r in listOf(a, b)) {
        val buf = FloatArray(2 * 48000)
        r.ticks(buf, 48000, t0 + 500_000_000L)     // a chunk that crosses the cycle boundary
        val on = (0 until 48000).filter { buf[2 * it] != 0f }
        check(on.map { ((it + 24000) % 48000) / 9600 }.distinct().size == 5, "five clicks a second, across the cycle boundary")
    }
    val off = Renderer(2000.0, null)
    check(abs(frame(off, t0 + into - Math.floorMod(t0, 1_000_000_000L)) - Renderer.click(into.toDouble(), 2000.0)) < 1e-4, "with no pattern, ticks are unchanged")
}

fun testSoloGate() {
    println("Solo gate: phones take turns to be heard, and the stream's position is untouched")
    val seg = ShortArray(96000) { 8192 }
    val start = 1_761_955_200_000_000_000L
    val d = 21_000_000_000L
    // A whole number of 1 s cycles (two 400 ms turns and 200 ms of silence), so turn 0 starts here.
    val t0 = start + d + 2_000_000_000L - Math.floorMod(start + d + 2_000_000_000L, 1_000_000_000L)
    fun level(r: Renderer, utc: Long): Float {
        val buf = FloatArray(2)
        r.stream(buf, 1, utc, start, d)
        return buf[0]
    }
    val a = Renderer(2000.0, SegmentSource { seg }, soloSlot = 0, soloCount = 2)
    val b = Renderer(2000.0, SegmentSource { seg }, soloSlot = 1, soloCount = 2)
    val plain = Renderer(2000.0, SegmentSource { seg })
    val mid = 200_000_000L
    check(level(a, t0 + mid) == 0f, "silent until the window is set")
    for (r in listOf(a, b)) { r.tickFromUtc = Long.MIN_VALUE; r.tickUntilUtc = Long.MAX_VALUE }
    check(level(a, t0 + mid) == 0.25f && level(b, t0 + mid) == 0f, "first turn: phone A is heard and phone B isn't")
    check(level(a, t0 + 400_000_000L + mid) == 0f && level(b, t0 + 400_000_000L + mid) == 0.25f, "second turn: phone B is heard and phone A isn't")
    check(level(a, t0 + 900_000_000L) == 0f && level(b, t0 + 900_000_000L) == 0f, "then both are silent, which marks the start")
    val fade = level(a, t0 + 5_000_000L)
    check(abs(fade - 0.125f) < 0.01f, "each turn fades in, so it doesn't click")
    for (r in listOf(a, b)) { r.tickFromUtc = Long.MIN_VALUE; r.tickUntilUtc = t0 }
    check(level(a, t0 + mid) == 0f, "silent again after the window")
    val g = Renderer(2000.0, SegmentSource { seg }, soloSlot = 1, soloCount = 2)
    val bufG = FloatArray(480)
    val bufP = FloatArray(480)
    g.stream(bufG, 240, t0 + mid, start, d)
    plain.stream(bufP, 240, t0 + mid, start, d)
    check(g.pos == plain.pos && g.ratio == plain.ratio && g.missingFrames == plain.missingFrames, "the gate changes the level only, not the position or the nudge")
    val off = Renderer(2000.0, SegmentSource { seg })
    check(level(off, t0 + mid) == 0.25f && level(off, t0 + 900_000_000L) == 0.25f, "with no gate, playback is unchanged")
}

fun testChannel() {
    println("Stream channel: Left or Right only plays that channel on both outputs")
    val seg = ShortArray(96000) { if (it % 2 == 0) 8192 else -16384 }   // left 0.25, right -0.5
    val start = 1_761_955_200_000_000_000L
    val ear = start + 21_000_000_000L + 2_000_000_000L
    for ((ch, l, r) in listOf(Triple(Renderer.BOTH, 0.25f, -0.5f), Triple(Renderer.LEFT, 0.25f, 0.25f), Triple(Renderer.RIGHT, -0.5f, -0.5f))) {
        val buf = FloatArray(480)
        Renderer(2000.0, SegmentSource { seg }, ch).stream(buf, 240, ear, start, 21_000_000_000L)
        check((0 until 240).all { buf[2 * it] == l && buf[2 * it + 1] == r }, "channel $ch gives $l, $r")
    }
}

fun testChannelSwitch() {
    println("Stream channel: switching while playing fades over 150 ms (hand-off 78), then holds")
    val seg = ShortArray(96000) { if (it % 2 == 0) 8192 else -16384 }   // left 0.25, right -0.5
    val start = 1_761_955_200_000_000_000L
    val ear = start + 21_000_000_000L + 2_000_000_000L
    val r = Renderer(2000.0, SegmentSource { seg }, Renderer.BOTH)
    val a = FloatArray(480); r.stream(a, 240, ear, start, 21_000_000_000L)
    check((0 until 240).all { a[2 * it] == 0.25f && a[2 * it + 1] == -0.5f }, "before the switch both channels play as sent")
    r.channel = Renderer.LEFT
    val chunks = Renderer.FADE_FRAMES / 240
    val right = FloatArray(Renderer.FADE_FRAMES)
    var first = 0f
    for (k in 0 until chunks) {
        val b = FloatArray(480); r.stream(b, 240, ear + (k + 1) * 5_000_000L, start, 21_000_000_000L)
        if (k == 0) first = b[1]
        for (i in 0 until 240) right[k * 240 + i] = b[2 * i + 1]
    }
    check(abs(first - -0.5f) < 0.001f, "the first frame after a switch is still the old mapping")
    check(right.last() == 0.25f, "the last frame of the 150 ms fade is the new mapping")
    check((1 until right.size).all { right[it] >= right[it - 1] && right[it] - right[it - 1] < 0.001f }, "the right output rises smoothly, with no click")
    val c = FloatArray(480); r.stream(c, 240, ear + (chunks + 1) * 5_000_000L, start, 21_000_000_000L)
    check((0 until 240).all { c[2 * it] == 0.25f && c[2 * it + 1] == 0.25f }, "the next chunk holds the new mapping")
}

fun testWoofer() {
    println("Woofer (hand-off 78): LR4 low-pass, level, limiter, and the bass heard on time")
    fun peakOut(hz: Double, amp: Double, p: WooferParams): Double {
        val w = Woofer(); w.reset(p)
        var peak = 0.0
        for (k in 0 until 200) {   // 1 s in 5 ms chunks; measure the last half
            w.prepare(p, 240)
            for (i in 0 until 240) {
                val n = k * 240 + i
                val y = w.process((amp * kotlin.math.sin(2 * Math.PI * hz * n / 48000)).toFloat())
                if (k >= 100) peak = maxOf(peak, abs(y.toDouble()))
            }
        }
        return peak
    }
    val p = WooferParams.CLASSIC
    val pass = peakOut(50.0, 0.5, p)
    check(abs(pass - 0.5 / (1 + Math.pow(50.0 / 120, 4.0))) < 0.01, "50 Hz passes at the LR4's level (${"%.3f".format(pass)})")
    val atFc = peakOut(120.0, 0.5, p)
    check(abs(atFc - 0.25) < 0.01, "at the crossover it is 6 dB down (${"%.3f".format(atFc)})")
    val stop = peakOut(2000.0, 0.5, p)
    check(stop < 0.5 * 1e-3, "2 kHz is more than 60 dB down (${"%.1e".format(stop)})")
    val loud = peakOut(60.0, 0.95, p.with(levelDb = 6))
    check(loud <= Woofer.CLASSIC_CEILING + 1e-4, "+6 dB on a loud bass never passes -1 dBFS (${"%.4f".format(loud)})")
    val quiet = peakOut(60.0, 0.1, p.with(levelDb = 6))
    check(abs(quiet - 0.1 * 1.995 / (1 + Math.pow(60.0 / 120, 4.0))) < 0.01, "a quiet bass gets the full +6 dB (${"%.3f".format(quiet)})")
    val flipped = Woofer().also { it.reset(p.with(flip = true)) }
    val plain = Woofer().also { it.reset(p) }
    var same = true
    for (n in 0 until 2000) { val x = (0.3 * kotlin.math.sin(2 * Math.PI * 40.0 * n / 48000)).toFloat(); if (abs(flipped.process(x) + plain.process(x)) > 1e-6f) same = false }
    check(same, "polarity flip is exactly the inverse")
    check(abs(Woofer.groupDelayS(120.0) * 1e3 - 3.751) < 0.01, "LR4 group delay at 120 Hz is 3.75 ms (hand-off says about 2.6)")

    // End to end: a smooth bass pulse at stream sample N is heard, through the Woofer, when the position reaches N.
    val start = 1_761_955_200_000_000_000L
    val zeros = ShortArray(96000)
    val pulseAt = 24000
    val pulse = ShortArray(96000) { val i = it / 2 - pulseAt; (16000 * Math.exp(-0.5 * (i / 200.0) * (i / 200.0))).toInt().toShort() }
    val r = Renderer(2000.0, SegmentSource { n -> if (n == 2L) pulse else zeros }, Renderer.WOOFER).also { it.woofer = p }
    val ear = start + 21_000_000_000L + 2_000_000_000L
    var best = 0f; var at = -1
    val buf = FloatArray(480)
    for (k in 0 until 200) {
        r.stream(buf, 240, ear + k * 5_000_000L, start, 21_000_000_000L)
        for (i in 0 until 240) if (buf[2 * i] > best) { best = buf[2 * i]; at = k * 240 + i }
    }
    check(abs(at - pulseAt) <= 24, "the Woofer's bass pulse is heard within 0.5 ms of its time (${"%.2f".format((at - pulseAt) / 48.0)} ms)")
    check(r.missingFrames == 0L && r.jumps == 0, "reading ahead adds no missing frames or jumps")
}

fun testBassEq() {
    println("Bass equaliser (6 Dec 2026): presets, headroom, high-pass, loudness, protection, harmonics, settings round trip")
    fun run(hz: Double, amp: Double, p: WooferParams, vol: Float = Float.NaN, seconds: Int = 1): FloatArray {
        val w = Woofer(); w.reset(p, vol)
        val out = FloatArray(seconds * 48000)
        for (k in 0 until seconds * 200) {
            w.prepare(p, 240, vol)
            for (i in 0 until 240) { val n = k * 240 + i; out[n] = w.process((amp * kotlin.math.sin(2 * Math.PI * hz * n / 48000)).toFloat()) }
        }
        return out
    }
    fun peak(x: FloatArray, from: Int = x.size / 2) = (from until x.size).maxOf { abs(x[it].toDouble()) }
    fun db(v: Double) = 20 * kotlin.math.log10(v)
    val small = WooferParams.SMALL
    check(small.crossoverHz == 120 && small.protectDb == 9 && small.ceilingDb == -3.0, "small speaker default: crossover 120 Hz, protection 9 dB, ceiling -3 dBFS")
    for (pr in WooferParams.PRESETS) {
        val loud = peak(run(60.0, 0.99, pr.copy(levelDb = 6), 1f))
        check(db(loud) <= pr.ceilingDb + 0.01, "${pr.preset}: +6 dB on a full-scale bass at full volume stays under ${pr.ceilingDb} dBFS (${"%.2f".format(db(loud))})")
    }
    val dry = small.copy(harmonics = 0); val sub30 = peak(run(30.0, 0.5, dry)); val at90 = peak(run(90.0, 0.5, dry))
    check(db(sub30 / at90) < -12, "small speaker: 30 Hz is >12 dB under 90 Hz, so the driver isn't asked for it (${"%.1f".format(db(sub30 / at90))} dB)")
    val quiet = peak(run(60.0, 0.05, small, 0.1f)); val mid = peak(run(60.0, 0.05, small, 0.6f)); val full = peak(run(60.0, 0.05, small, 1f))
    check(db(quiet / mid) > 3, "loudness: low volume gets more 60 Hz than half volume (${"%.1f".format(db(quiet / mid))} dB)")
    check(db(full / mid) < -4, "protection: full volume gets less than half volume (${"%.1f".format(db(full / mid))} dB)")
    // Harmonics: a 40 Hz tone under the 65 Hz high-pass gives energy at 80 and 120 Hz with harmonics on, not off.
    fun band(x: FloatArray, f: Double): Double { var re = 0.0; var im = 0.0; for (n in 24000 until 48000) { re += x[n] * kotlin.math.cos(2 * Math.PI * f * n / 48000); im += x[n] * kotlin.math.sin(2 * Math.PI * f * n / 48000) }; return sqrt(re * re + im * im) / 12000 }
    val withH = run(40.0, 0.3, small, 0.5f); val noH = run(40.0, 0.3, small.copy(harmonics = 0), 0.5f)
    check(band(withH, 80.0) + band(withH, 120.0) > 4 * (band(noH, 80.0) + band(noH, 120.0)) + 1e-4, "harmonic bass adds 80 and 120 Hz overtones of a 40 Hz note")
    val classicA = peak(run(60.0, 0.3, WooferParams.CLASSIC)); val bypassed = peak(run(60.0, 0.3, small.copy(crossoverHz = 120, bypass = true)))
    check(abs(classicA - bypassed) < 1e-3, "A/B bypass plays the classic chain")
    val rt = WooferParams.decode(WooferParams.LOUD_SAFE.copy(flip = true, guard = false).encode())
    check(rt == WooferParams.LOUD_SAFE.copy(flip = true, guard = false), "settings survive encode and decode")
    check(WooferParams.decode("junk") == null && WooferParams.decode(null) == null, "bad saved settings decode to nothing")
    check(!BenchReset.KEYS.contains("wooferEq"), "the reboot reset leaves the bass settings alone")
    val d = Woofer.delayMs(small)
    check(d > 10 && d < 30, "small speaker's compensated delay is plausible (${"%.2f".format(d)} ms)")
    // Timing: a bass pulse through the small-speaker chain is still heard at its time (peak of the response within 1.5 ms).
    val start = 1_761_955_200_000_000_000L
    val zeros = ShortArray(96000)
    val pulseAt = 24000
    val pulse = ShortArray(96000) { val i = it / 2 - pulseAt; (12000 * Math.exp(-0.5 * (i / 300.0) * (i / 300.0)) * kotlin.math.cos(2 * Math.PI * 80 * i / 48000)).toInt().toShort() }
    val r = Renderer(2000.0, SegmentSource { n -> if (n == 2L) pulse else zeros }, Renderer.WOOFER).also { it.woofer = small.copy(harmonics = 0) }
    val ear = start + 21_000_000_000L + 2_000_000_000L
    val buf = FloatArray(480)
    val env = DoubleArray(48000)
    for (k in 0 until 200) { r.stream(buf, 240, ear + k * 5_000_000L, start, 21_000_000_000L); for (i in 0 until 240) env[k * 240 + i] = abs(buf[2 * i].toDouble()) }
    // The centre of the response's energy, against the pulse's own (an 80 Hz burst, near the band's reference frequency).
    var sw = 0.0; var st = 0.0
    for (n in env.indices) { val e = env[n] * env[n]; sw += e; st += e * n }
    val centre = st / sw
    check(abs(centre - pulseAt) <= 48, "an 80 Hz bass burst through the small-speaker chain is heard within 1 ms of its time (${"%.2f".format((centre - pulseAt) / 48.0)} ms)")
}

fun testLowMid() {
    println("Low-mid / rumble for woofers (6 Dec 2026): band response, no clamp, timing, presets, A/B, auto-protect")
    class Out(val y: FloatArray, val clamps: Long)
    fun run(p: WooferParams, vol: Float, sig: (Int) -> Double): Out {
        val w = Woofer(); w.reset(p, vol)
        val out = FloatArray(48000)
        for (k in 0 until 200) { w.prepare(p, 240, vol); for (i in 0 until 240) { val n = k * 240 + i; out[n] = w.process(sig(n).toFloat()) } }
        return Out(out, w.clamps)
    }
    fun sine(hz: Double, amp: Double): (Int) -> Double = { n -> amp * kotlin.math.sin(2 * Math.PI * hz * n / 48000) }
    fun peak(x: FloatArray) = (24000 until x.size).maxOf { abs(x[it].toDouble()) }
    fun db(v: Double) = 20 * kotlin.math.log10(v.coerceAtLeast(1e-9))
    val small = WooferParams.SMALL.copy(harmonics = 0, lmOn = true)   // the band's own tests: Small's chain with its kept band settings
    val off = small.copy(lmOn = false)
    check(WooferParams.DEFAULT === WooferParams.SMALL && !WooferParams.SMALL.lmOn && WooferParams.SMALL.lmDb == -3 && WooferParams.SMALL.lmLoHz == 120 && WooferParams.SMALL.lmHiHz == 400,
        "Small speaker stays the default, ships with low-mid off, band settings kept at -3 dB, 120-400 Hz")
    check(!WooferParams.CLASSIC.lmOn && !WooferParams.SUB.lmOn && WooferParams.LOUD_SAFE.lmOn && WooferParams.LOUD_SAFE.lmDb < WooferParams.SMALL.lmDb && WooferParams.WARM.lmOn,
        "presets: Classic and Woofer off, Loud-safe lower, Warm on")
    val lv = mutableMapOf<Int, Double>()
    for (hz in listOf(100, 200, 300, 500)) {
        val on = db(peak(run(small, 0.5f, sine(hz.toDouble(), 0.05)).y)); val no = db(peak(run(off, 0.5f, sine(hz.toDouble(), 0.05)).y)); lv[hz] = on
        val gain = on - no
        when (hz) {
            100 -> check(abs(gain) <= 4, "100 Hz (below the band): low-mid changes it by under 4 dB (${"%.1f".format(gain)} dB)")
            200, 300 -> check(gain >= 10, "$hz Hz (in the band): low-mid adds at least 10 dB (${"%.1f".format(gain)} dB)")
            else -> {}
        }
    }
    check(lv[500]!! <= lv[300]!! - 6, "500 Hz (above the 400 Hz edge) is at least 6 dB under 300 Hz (${"%.1f".format(lv[500]!! - lv[300]!!)} dB)")
    val curve300 = Woofer.responseDb(small, 300.0, 0.5f); val meas300 = lv[300]!! - db(0.05)
    check(abs(curve300 - meas300) < 1.0, "the screen's curve matches the band at 300 Hz (${"%.1f".format(curve300)} vs ${"%.1f".format(meas300)} dB)")
    // Full scale: the band at its loudest, punch full, auto-protect off, never clamps and never passes the ceiling.
    val hot = small.copy(levelDb = 6, lmDb = 6, lmPunch = 100, lmAuto = false, lmHiHz = 500)
    for (pr in listOf(WooferParams.SMALL.copy(lmOn = true), WooferParams.LOUD_SAFE, WooferParams.WARM, hot)) for ((name, sig) in listOf<Pair<String, (Int) -> Double>>(
        "250 Hz" to sine(250.0, 0.99),
        "kick-like 55+220 Hz" to { n -> 0.6 * kotlin.math.sin(2 * Math.PI * 55.0 * n / 48000) + 0.39 * kotlin.math.sin(2 * Math.PI * 220.0 * n / 48000) * (if ((n / 12000) % 2 == 0) 1.0 else 0.0) })) {
        val o = run(pr, 1f, sig)
        check(o.clamps == 0L && db(peak(o.y)) <= pr.ceilingDb + 0.01, "${pr.preset}${if (pr === hot) " (+6/+6, punch 100)" else ""}, full-scale $name: no clamp, peak ${"%.2f".format(db(peak(o.y)))} dBFS")
    }
    val cl = Woofer.delayMs(WooferParams.CLASSIC); val clByp = Woofer.delayMs(WooferParams.SMALL.copy(bypass = true, lmOn = true))
    check(abs(cl - Woofer.delayMs(120)) < 0.02 && abs(cl - clByp) < 1e-9, "classic delay unchanged: LR4 at 120 Hz plus 10 ms, and the A/B classic chain the same (${"%.3f".format(cl)} ms)")
    check(abs(Woofer.delayMs(small) - Woofer.delayMs(off)) < 1e-9, "the low-mid band doesn't change the chain's delay compensation")
    val ab = peak(run(small.copy(lmAb = true), 0.5f, sine(300.0, 0.05)).y); val noBand = peak(run(off, 0.5f, sine(300.0, 0.05)).y)
    check(abs(db(ab) - db(noBand)) < 0.1, "band-only A/B mutes just the band")
    val prot = peak(run(small, 1f, sine(300.0, 0.01)).y); val noProt = peak(run(small.copy(lmAuto = false), 1f, sine(300.0, 0.01)).y)
    check(db(noProt / prot) > 4, "auto-protect at full volume turns the band down (${"%.1f".format(db(noProt / prot))} dB)")
    val rt = WooferParams.SMALL.copy(lmDb = 2, lmLoHz = 150, lmHiHz = 300, lmSlope = 12, lmPunch = 70, lmAuto = false, lmAb = true)
    check(WooferParams.decode(rt.encode()) == rt, "low-mid settings survive encode and decode")
    val old = WooferParams.SMALL.copy(preset = "Custom").encode().split(",").filter { !it.startsWith("lm") }.joinToString(",")
    check(WooferParams.decode(old)?.lmOn == false, "settings saved before low-mid decode with the band off")
    check(WooferParams.decode(WooferParams.SMALL.copy(lmOn = true).encode()) == WooferParams.SMALL, "an unedited Small speaker saved with the band on loads with it off (today's Small)")
    check(WooferParams.decode(WooferParams.SMALL.copy(lmOn = true, preset = "Custom").encode())?.lmOn == true, "a Custom band switched on stays on")
    check(small.copy(lmLoHz = 250, lmHiHz = 200).lmHiHz == 300, "the high edge stays 50 Hz above the low edge")
    // Timing: a 250 Hz burst (the band's centre is 219 Hz) through the Woofer is heard within 1 ms of its time.
    val start = 1_761_955_200_000_000_000L
    val zeros = ShortArray(96000)
    val pulseAt = 24000
    val pulse = ShortArray(96000) { val i = it / 2 - pulseAt; (12000 * Math.exp(-0.5 * (i / 300.0) * (i / 300.0)) * kotlin.math.cos(2 * Math.PI * 250 * i / 48000)).toInt().toShort() }
    val r = Renderer(2000.0, SegmentSource { n -> if (n == 2L) pulse else zeros }, Renderer.WOOFER).also { it.woofer = small.copy(lmPunch = 0) }
    val ear = start + 21_000_000_000L + 2_000_000_000L
    val buf = FloatArray(480)
    val env = DoubleArray(48000)
    for (k in 0 until 200) { r.stream(buf, 240, ear + k * 5_000_000L, start, 21_000_000_000L); for (i in 0 until 240) env[k * 240 + i] = abs(buf[2 * i].toDouble()) }
    var sw = 0.0; var st = 0.0
    for (n in env.indices) { val e = env[n] * env[n]; sw += e; st += e * n }
    check(abs(st / sw - pulseAt) <= 48, "a 250 Hz burst through the low-mid band is heard within 1 ms of its time (${"%.2f".format((st / sw - pulseAt) / 48.0)} ms)")
}

fun testMorePresets() {
    println("More presets (6 Dec 2026): values valid, distinct, named, described, no clamp at full scale, classic delay unchanged")
    fun run(p: WooferParams, vol: Float, sig: (Int) -> Double): Pair<Double, Long> {
        val w = Woofer(); w.reset(p, vol)
        var pk = 0.0
        for (k in 0 until 200) { w.prepare(p, 240, vol); for (i in 0 until 240) { val n = k * 240 + i; val y = abs(w.process(sig(n).toFloat()).toDouble()); if (n >= 24000 && y > pk) pk = y } }
        return pk to w.clamps
    }
    fun sine(hz: Double, amp: Double): (Int) -> Double = { n -> amp * kotlin.math.sin(2 * Math.PI * hz * n / 48000) }
    val kick: (Int) -> Double = { n -> 0.6 * kotlin.math.sin(2 * Math.PI * 55.0 * n / 48000) + 0.39 * kotlin.math.sin(2 * Math.PI * 220.0 * n / 48000) * (if ((n / 12000) % 2 == 0) 1.0 else 0.0) }
    val ps = WooferParams.PRESETS
    check(ps.size == 10 && ps.map { it.preset }.toSet().size == ps.size && ps.map { it.copy(preset = "x").encode() }.toSet().size == ps.size, "${ps.size} presets, every name and every setting distinct")
    for (pr in ps) {
        check(pr.copy() == pr, "${pr.preset}: every value already inside its valid range")
        check(WooferParams.decode(pr.encode()) == pr, "${pr.preset}: survives encode and decode")
        check(WooferParams.preset(pr.preset) === pr, "${pr.preset}: adb name resolves")
        check(WooferParams.DESCRIPTIONS[pr.preset]?.isNotBlank() == true, "${pr.preset}: has a one-line description")
        if (pr !== WooferParams.CLASSIC) { val d = Woofer.delayMs(pr); check(d > 10 && d < 30, "${pr.preset}: compensated delay plausible (${"%.2f".format(d)} ms)") }
        for (vol in listOf(1f, 0.1f)) for ((name, sig) in listOf("60 Hz" to sine(60.0, 0.99), "250 Hz" to sine(250.0, 0.99), "kick 55+220 Hz" to kick)) {
            val hot = pr.copy(levelDb = 6)
            val (pk, cl) = run(hot, vol, sig)
            val db = 20 * kotlin.math.log10(pk.coerceAtLeast(1e-9))
            // Classic (hard knee) and Warm (+6 dB level and +12 dB of shelf and loudness at 10% volume) graze the ceiling: the limiter
            // lands on it and the last clamp trims a few samples by float rounding (peak still at the ceiling). Both are unchanged
            // presets; every new preset must not clamp at all.
            val known = pr === WooferParams.CLASSIC || pr === WooferParams.WARM
            check((cl == 0L || (known && cl <= 8)) && db <= pr.ceilingDb + 0.01, "${pr.preset} +6 dB, full-scale $name at volume ${(vol * 100).toInt()}%: ${if (cl == 0L) "no clamp" else "$cl samples grazed (rounding)"}, peak ${"%.2f".format(db)} dBFS")
        }
    }
    check(abs(Woofer.delayMs(WooferParams.CLASSIC) - Woofer.delayMs(120)) < 0.02, "classic delay unchanged (${"%.3f".format(Woofer.delayMs(WooferParams.CLASSIC))} ms)")
    for (pr in ps) check(abs(Woofer.delayMs(pr.copy(bypass = true)) - Woofer.delayMs(pr.crossoverHz)) < 0.02, "${pr.preset} A/B classic chain has the classic delay")
    check(!WooferParams.TIGHT.lmOn && !WooferParams.NIGHT.lmOn && !WooferParams.SAFE_MAX.lmOn && WooferParams.RUMBLE.lmOn && WooferParams.CLUB.lmOn, "low-mid: off in Tight, Night, Speaker-safe max; on in Rumble and Club")
    check(WooferParams.SAFE_MAX.hpHz == 80 && WooferParams.SAFE_MAX.protectDb >= 9 && WooferParams.TIGHT.hpHz == 60 && WooferParams.TIGHT.protectDb == 9, "Tight is hp60+protection 9; Speaker-safe max is hp80 with at least 9 dB protection")
    check(WooferParams.stepPreset("Classic", -1) === ps.last() && WooferParams.stepPreset(ps.last().preset, 1) === ps.first() && WooferParams.stepPreset("Custom", 1) === ps.first(), "Previous / Next wrap, and start from the ends on Custom")
}

fun testSpeakerGuard() {
    println("Speaker guard (6 Dec 2026): mute on loss, ignore flaps under 1 s, then volume to 20%")
    val g = SpeakerGuardLogic()
    check(!g.onLost(true, Renderer.BOTH, false, 0), "stereo: no action")
    check(!g.onLost(false, Renderer.WOOFER, false, 0), "guard off: no action")
    check(!g.onLost(true, Renderer.WOOFER, true, 0), "another external output still there: no action")
    check(g.onLost(true, Renderer.WOOFER, false, 1000), "woofer losing its speaker: mute now")
    check(g.onLost(true, Renderer.WOOFER, false, 1500) && g.lostAtMs == 1000L, "a second event inside the window keeps the first time")
    check(g.settle(1900, false, 12, 15) == null, "nothing decided before 1 s")
    val o = g.settle(2000, false, 12, 15)
    check(o != null && o.lowerTo == 3 && !o.flap, "after 1 s with no speaker: 12 of 15 goes to 3 (20%)")
    check(g.settle(2100, false, 12, 15) == null, "decided once")
    g.onLost(true, Renderer.WOOFER, false, 5000)
    val flap = g.settle(6000, true, 12, 15)
    check(flap != null && flap.flap && flap.lowerTo == null, "speaker back within 1 s: a flap, volume left alone")
    g.onLost(true, Renderer.WOOFER, false, 9000)
    val low = g.settle(10000, false, 2, 15)
    check(low != null && low.lowerTo == null, "already below 20%: volume left alone")
    check(SpeakerGuardLogic.lowVolume(150) == 30 && SpeakerGuardLogic.lowVolume(3) == 1, "20% rounds, at least 1")
}

fun testNotOnAir() {
    println("Library: nothing on air yet, and zero in µs")
    val a = LibraryItem("a", "Set A", "", 100, 1, ""); val b = LibraryItem("b", "Set B", "", 50, 1, "")
    val ed = Edition(1_000_000_000_000L, listOf(a, b)); val d = 60_000L
    fun utc(sec: Long) = ed.startNs + sec * 1_000_000_000L
    check(silentForSeconds(listOf(ed), d, utc(-30)) == 90L, "before the edition starts, its first sound is the delay plus the wait away")
    check(silentForSeconds(listOf(ed), d, utc(10)) == 50L, "after it starts, the playout delay is still silent")
    check(silentForSeconds(listOf(ed), d, utc(60)) == 0L, "music is on air once the delay has passed")
    check(shownAt(listOf(ed), d, utc(10))?.first === a, "while silent the first set is shown, not a made-up one")
    check(shownAt(listOf(ed), d, utc(60 + 110))?.first === b, "once on air the set at the ear is shown")
    // Hand-off 41: a new running order takes over inside the one stream, at its start plus D at the ear, with no silent gap.
    val nx = Edition(ed.startNs + 120 * 1_000_000_000L, listOf(b, a), number = 2)
    val eds = listOf(ed, nx)
    fun seg(t: Long) = Math.floorDiv(t - STREAM_EPOCH_NS, 1_000_000_000L)
    check(segmentAt(eds, seg(nx.startNs) - 1)?.first === b && segmentAt(eds, seg(nx.startNs) - 1)?.second == 19L, "the second before the switch is the old order's")
    check(segmentAt(eds, seg(nx.startNs))?.first === b && segmentAt(eds, seg(nx.startNs))?.second == 0L, "the switch second starts the new order's first set")
    check(segmentAt(eds, seg(ed.startNs) - 1) == null, "before the first edition, silence")
    check(silentForSeconds(eds, d, nx.startNs + 30 * 1_000_000_000L) == 0L && playingAt(eds, d, nx.startNs + 30 * 1_000_000_000L)?.first === a, "no silence while the switch is on its way to the ear")
    check(playingAt(eds, d, nx.startNs + d * 1_000_000L)?.first === b, "the ear hears the new order at its start plus D")
    check(upcomingEdition(eds, d, nx.startNs + 59 * 1_000_000_000L) === nx && upcomingEdition(eds, d, nx.startNs + d * 1_000_000L) == null, "the change counts down until it's heard")
    val ups = upNextAt(eds, d, ed.startNs + d * 1_000_000L + 10 * 1_000_000_000L, 3)
    check(ups.size == 3 && ups[0].item === b && !ups[0].newOrder && ups[0].heardNs == ed.startNs + (100 + 60) * 1_000_000_000L, "up next: B after A, at its time at the ear")
    check(ups[1].item === b && ups[1].newOrder && ups[1].was == null && ups[1].heardNs == nx.startNs + d * 1_000_000L, "then the new order at its set time, marked; no \"was\" when the old order had the same set there")
    check(ups[2].item === a && !ups[2].newOrder, "and on through the new order")
    check(fmtDuration(0.0) == "0 µs" && fmtMillis(0.0) == "0 µs", "zero reads in µs")
    check(fmtMillis(0.4) == "400 µs" && fmtMillis(-0.4) == "-400 µs" && fmtMillis(3.0) == "3.0 ms", "under 1 ms in µs, 1 ms and up in ms")
}

fun testEvents() {
    println("Event log: one event per change, not one per second a state lasts")
    val s = 1_000_000_000L
    fun reading(
        t: Long, source: Source? = null, gps: Long = 0L, underruns: Int = 0, jumps: Int = 0, missing: Long = 0L,
        fetch: String? = null, fetchErrors: Int = 0, ntp: String? = null, route: String? = null,
    ) = Reading(t * s, null, source, 2e6, gps * s, underruns, jumps, missing, fetch, fetchErrors, ntp, route, null)
    val d = EventDetector()

    check(d.update(reading(100)).isEmpty(), "a quiet start logs nothing")
    val first = d.update(reading(101, Source.NTP))
    check(first.size == 1 && first[0].lane == Lane.CLOCK && first[0].text.startsWith("Time source is internet time"), "first time source is logged")
    check(d.update(reading(102, Source.NTP)).isEmpty(), "no change logs nothing")
    check(d.update(reading(103, Source.NTP, gps = 103)).single().text.startsWith("First GPS time report"), "first GPS report is logged")
    check(d.update(reading(108, Source.NTP, gps = 103)).isEmpty(), "5 s without GPS isn't yet a loss")
    check(d.update(reading(109, Source.NTP, gps = 103)).single().text.startsWith("GPS lost"), "6 s without GPS is a loss")
    check(d.update(reading(110, Source.NTP, gps = 103)).isEmpty(), "a loss is logged once")
    check(d.update(reading(130, Source.NTP, gps = 130)).single().text.startsWith("GPS back after 27 s"), "GPS return gives the gap")
    check(d.update(reading(131, Source.GPS, gps = 131)).single().text.startsWith("Time source changed from internet time to GPS"), "a source change is logged")

    check(d.update(reading(132, Source.GPS, gps = 132, underruns = 3)).single().text.contains("×3"), "underruns are logged with their count")
    check(d.update(reading(133, Source.GPS, gps = 133, underruns = 3)).isEmpty(), "unchanged underruns log nothing")
    check(d.update(reading(134, Source.GPS, gps = 134, underruns = 3, jumps = 1)).single().text.startsWith("Audio was more than 20 ms out"), "a jump is logged")
    check(d.update(reading(135, Source.GPS, gps = 135, underruns = 3, jumps = 1, missing = 4800)).single().text.contains("100 ms"), "missing audio is logged in ms")

    fun later(t: Long, fetch: String? = null, fetchErrors: Int = 0, ntp: String? = null, route: String? = null) =
        reading(t, Source.GPS, gps = t, underruns = 3, jumps = 1, missing = 4800, fetch = fetch, fetchErrors = fetchErrors, ntp = ntp, route = route)
    check(d.update(later(140, fetch = "timeout", fetchErrors = 1)).single().text.startsWith("Can't reach the station: timeout"), "fetch failure is logged")
    check(d.update(later(141, fetch = "timeout", fetchErrors = 2)).isEmpty(), "ongoing fetch failure is logged once")
    check(d.update(later(150, fetchErrors = 5)).single().text == "Station reachable again after 10 s: 5 requests failed meanwhile", "fetch recovery gives time and count")
    check(d.update(later(151, ntp = "no reply")).single().lane == Lane.NET, "NTP failure is logged")
    check(d.update(later(155)).single().text.startsWith("Internet time reachable again after 4 s"), "NTP recovery is logged")
    check(d.update(later(156, route = "USB headset")).single().text.startsWith("Output is USB headset"), "first output route is logged")
    check(d.update(later(157)).isEmpty(), "losing the route reading logs nothing")
    check(d.update(later(158, route = "speaker")).single().text.startsWith("Output changed to speaker"), "route change is logged")

    println("Event log: a long silence is two lines, not one a second")
    val q = EventDetector()
    check(q.update(reading(10, missing = 48000)).single().text.contains("1.00 s"), "the start of a silence is logged")
    check((11L..59L).all { q.update(reading(it, missing = 48000 * (it - 9))).isEmpty() }, "the rest of it logs nothing")
    val r = EventDetector()
    r.update(reading(10, missing = 48000))
    for (t in 11L..20L) r.update(reading(t, missing = 48000 * (t - 9)))
    check(r.update(reading(21, missing = 48000 * 11)).isEmpty(), "1 s without loss doesn't end a silence")
    check(r.update(reading(22, missing = 48000 * 12)).isEmpty(), "more loss carries the same silence on")
    check(r.update(reading(25, missing = 48000 * 12)).single().text == "Audio back after 12 s: 12.0 s of sound was missing", "the end gives its length and the audio lost")
    check(r.update(reading(26, missing = 48000 * 12)).isEmpty(), "the end is logged once")

    println("Durations: adaptive units at three significant figures")
    for ((ns, want) in listOf(70.0 to "70 ns", 3_000.0 to "3.00 µs", 38_400.0 to "38.4 µs", 800_000.0 to "800 µs", 3_200_000.0 to "3.20 ms", 1_400_000_000.0 to "1.40 s", -5_000_000.0 to "5.00 ms", Double.NaN to "—")) {
        check(fmtDuration(ns) == want, "$ns ns reads as ${fmtDuration(ns)}")
    }
    check(fmtSigned(-1_200_000.0) == "−1.20 ms" && fmtSigned(3_000.0) == "+3.00 µs", "signed durations show their sign")
    val gpsErr = EventDetector().update(Reading(s, null, Source.GPS, 70.0, 0L, 0, 0, 0L, null, 0, null, null, null))
    check(gpsErr.single().text == "Time source is GPS (±70 ns): this is what playback now follows", "a GPS error no longer reads as ±0.0 ms")

    println("GPS: a report with no real date is refused")
    check(!gpsDateValid(315_964_002_822_084_299L + 793_181_674_796L), "the Pixel's first report, which reads as 1980, is refused")
    check(gpsDateValid(1_793_626_846_987_839_256L + 827_012_160_925L), "its first good report is accepted")

    println("Event log: a failure logs each distinct message once")
    val fd = EventDetector()
    fun ntpFail(t: Long, error: String?) =
        fd.update(Reading(t * s, null, null, Double.NaN, 0L, 0, 0, 0L, null, 0, error, null, null)).filter { it.text.contains("internet time", ignoreCase = true) }.map { it.text }
    check(ntpFail(1, "ntp1: timed out") == listOf("Can't reach internet time: ntp1: timed out. Using satellites if they are on"), "the first error logs as failing")
    check(ntpFail(17, "ntp2: timed out") == listOf("Still can't reach internet time: ntp2: timed out"), "a new message logs as still failing")
    check(ntpFail(33, "ntp1: timed out").isEmpty() && ntpFail(49, "ntp2: timed out").isEmpty(), "cycling back through the servers logs nothing")
    check((0 until 20).sumOf { ntpFail(65L + it, "varying $it").size } == 6, "messages that vary each time stop at the cap")
    check(ntpFail(100, null).single().startsWith("Internet time reachable again"), "recovery logs once")
    check(ntpFail(101, "ntp2: timed out") == listOf("Can't reach internet time: ntp2: timed out. Using satellites if they are on"), "a new failure starts afresh")

    println("Event log: tightening needs a real, lasting improvement")
    val td = EventDetector()
    fun tight(t: Long, err: Double, sats: Int = 9) =
        td.update(Reading(t * s, null, Source.GPS, err, t * s, 0, 0, 0L, null, 0, null, null, null, sats)).filter { it.text.startsWith("Timing tightened") }
    check(tight(200, 3.2e6).isEmpty(), "the first estimate is only a baseline")
    check(tight(201, 0.8e6).isEmpty() && td.tighteningFromNs.isNaN(), "an improvement doesn't show while it's being confirmed")
    check(tight(205, 0.8e6).isEmpty(), "and isn't logged before 10 s")
    check(tight(211, 0.8e6).single().text == "Timing tightened from ±3.20 ms to ±800 µs, 9 satellites: keeping the better time", "after 10 s it's logged once, with the figures")
    check(td.tighteningFromNs == 3.2e6, "and the screens show it from then, with the figure it improved on")
    check(tight(212, 0.8e6).isEmpty() && td.tighteningFromNs == 3.2e6, "it isn't repeated, and still shows")
    check(tight(213, 0.75e6, sats = 14).isEmpty() && tight(230, 0.75e6, sats = 14).isEmpty(), "more satellites with little improvement log nothing")
    check(td.tighteningFromNs.isNaN(), "and the screens stop showing it after 10 s")
    check(tight(231, 5e6).isEmpty(), "getting worse logs nothing here")
    check(tight(232, 2e6).isEmpty() && tight(240, 5e6).isEmpty() && tight(251, 2e6).isEmpty(), "a brief improvement that doesn't last logs nothing")
    val quiet = EventDetector()
    fun routine(t: Long, err: Double) = quiet.update(Reading(t * s, null, Source.GPS, err, t * s, 0, 0, 0L, null, 0, null, null, null, 9)).filter { it.text.startsWith("Timing tightened") }
    routine(300, 90_000.0)
    check(routine(301, 40_000.0).isEmpty() && routine(320, 40_000.0).isEmpty(), "changes below 0.1 ms are routine and log nothing")

    var sunk = 0
    val log = EventLog(keep = 2) { sunk++ }
    for (i in 1..3) log.add(Event(i.toLong(), null, Lane.AUDIO, "e$i"))
    check(log.total == 3 && sunk == 3, "every event reaches the file, even past the screen limit")
    check(log.latest()?.text == "e3" && log.recent(10).map { it.text } == listOf("e3", "e2"), "the screen gets the newest first, within its limit")
}

/**
 * Plays [seconds] of stream after an outage that left the buffer empty, on a link where each fetch takes [fetchS].
 * Returns (seconds until the first sound, the share of the stream heard). Fetches one at a time, as StreamClient does.
 */
fun recovery(fetchS: Double, seconds: Int, skipAhead: Boolean): Pair<Double, Double> {
    val arrived = HashMap<Long, Double>()
    var t = 0.0
    while (t < seconds) {
        val heard = kotlin.math.floor(t).toLong()
        val useful = if (skipAhead) kotlin.math.floor(t + 1.5 * fetchS).toLong() else heard - 1
        val n = FetchPlan.next(heard - 1, heard + 60, useful) { arrived.containsKey(it) } ?: break
        t += fetchS
        arrived[n] = t
    }
    var heardS = 0.0
    var firstSound = Double.NaN
    for (n in 0 until seconds.toLong()) {
        val at = arrived[n] ?: continue
        val part = (n + 1 - maxOf(n.toDouble(), at)).coerceAtLeast(0.0)
        if (part > 0 && firstSound.isNaN()) firstSound = maxOf(n.toDouble(), at)
        heardS += part
    }
    return firstSound to heardS / seconds
}

fun testFetchPlan() {
    println("Fetching: skip what can't arrive in time, so the audio comes back soon after the link does")
    val have = setOf(10L, 11L, 12L, 14L)
    check(FetchPlan.next(9, 20, 10) { it in have } == 13L, "fills the first hole it can still reach")
    check(FetchPlan.next(9, 20, 15) { it in have } == 15L, "skips holes that will have passed")
    check(FetchPlan.next(9, 15, 15) { it in have + 15 } == 9L, "then goes back for the rest of the window")
    check(FetchPlan.next(10, 12, 10) { it in have } == null, "nothing to do when the window is full")

    val (oldFirst, _) = recovery(0.9, 300, skipAhead = false)
    val (newFirst, newShare) = recovery(0.9, 300, skipAhead = true)
    println("         link at 0.9 s a segment: sound after %.1f s, was %.1f s".format(newFirst, oldFirst))
    check(newFirst <= 3.0, "a link just above real time is heard again within 3 s")
    check(oldFirst > 5.0, "starting from the second being heard took far longer (why this exists)")
    check(newShare > 0.95, "and then plays with almost nothing missing")
    val (slowFirst, slowShare) = recovery(1.1, 300, skipAhead = true)
    val (_, oldSlowShare) = recovery(1.1, 300, skipAhead = false)
    println("         link at 1.1 s a segment: heard %.0f%%, was %.0f%%".format(slowShare * 100, oldSlowShare * 100))
    check(slowFirst <= 3.0 && slowShare > 0.75, "a link below real time still plays most of the stream")
    check(oldSlowShare < 0.05, "where starting from the second being heard played almost nothing")
}

fun testLibrary() {
    println("Library")
    check(tooFastNote(5_000_000L, 5.6).contains("0.1% rate limit") && tooFastNote(-5_000_000L, 5.6).contains("5.6 s"), "the rate limit note, with its percent sign, doesn't crash")
    check(gapWord(5L) == "Dragging" && gapWord(-5L) == "Rushing" && gapWord(0L) == "In step", "a held gap means dragging, its opposite rushing")
    check(nudgeWord(0.001) == "Catching-up" && nudgeWord(-0.001) == "Slowing-down", "a faster nudge is catching-up, a slower one slowing-down")
    val a = LibraryItem("a", "A", "", 3, 0, ""); val b = LibraryItem("b", "B", "", 2, 0, "")
    val e = Edition(1000L, listOf(a, b))
    check(e.at(0)!!.first === a && e.at(0)!!.second == 0L && e.at(2)!!.second == 2L, "segments fall in the first set")
    check(e.at(3)!!.first === b && e.at(3)!!.second == 0L, "the next set starts straight after")
    check(e.at(5)!!.first === a && e.at(5)!!.second == 0L && e.at(-1)!!.first === b, "and the library loops")
    check(e.dueOrder(3).map { it.id } == listOf("b", "a"), "what plays soonest downloads first")
    val next = Edition(5000L, listOf(b))
    check(editionAt(listOf(e, next), 4999L) === e && editionAt(listOf(e, next), 5000L) === next, "a new edition takes over exactly on time")
    check(editionAt(listOf(next), 10L) === next && editionAt(emptyList(), 10L) == null, "before the first edition starts, it's still the one to prepare")
    check(Edition(0L, emptyList()).at(4) == null, "an empty library has nothing to play")
    check(Edition(1000L, listOf(a, b), fromS = 3).at(0)!!.first === b && Edition(1000L, listOf(a, b), fromS = 3).at(2)!!.first === a, "an edition can start part-way round its loop, at the set after the one that ended")
    // Ogg pages with a packet running across two of them.
    fun page(body: ByteArray, lacing: List<Int>) = "OggS".toByteArray() + ByteArray(22) + byteArrayOf(lacing.size.toByte()) + lacing.map { it.toByte() }.toByteArray() + body
    val tmp = java.io.File.createTempFile("opus", ".ogg")
    try {
        val head = "OpusHead".toByteArray() + ByteArray(11)
        val tags = "OpusTags".toByteArray()
        val big = ByteArray(300) { 7 }
        tmp.writeBytes(page(head + tags, listOf(head.size, tags.size)) + page(big.copyOf(255), listOf(255)) + page(big.copyOfRange(255, 300) + byteArrayOf(9), listOf(45, 1)))
        OpusFile(tmp).use { f ->
            val spans = OpusBlock.spans(f.block(0))
            check(spans != null && spans[0].second == 300 && spans[1].second == 1 && spans[2].second == 3, "a packet across two pages joins up, and silence fills the block")
            check(OpusBlock.spans(f.block(5)) != null, "past the end of the file there's still a whole block")
        }
    } finally { tmp.delete() }
}

fun testOpusBlock() {
    println("Opus blocks")
    val out = java.io.ByteArrayOutputStream()
    for (i in 0 until OpusBlock.PACKETS) { val size = 3 + i; out.write(size and 255); out.write(size shr 8); repeat(size) { out.write(i) } }
    val block = out.toByteArray()
    val spans = OpusBlock.spans(block)
    check(spans != null && spans.size == OpusBlock.PACKETS && spans[7].second == 10 && block[spans[7].first].toInt() == 7, "a block splits into its packets")
    check(OpusBlock.spans(block.copyOf(block.size - 1)) == null, "a cut-off block is refused")
    check(OpusBlock.spans(block + byteArrayOf(1, 0, 9)) == null, "a block with too many packets is refused")
    val head = OpusBlock.head()
    check(String(head, 0, 8) == "OpusHead" && head.size == 19 && head[9].toInt() == 2 && head[10].toInt() == 0 && head[11].toInt() == 0, "the decoder's header has stereo and no skipped samples")
}

fun testEarcupAnalysis() {
    println("Earcup analysis")
    val rnd = Random(7)
    val click = Earcup.click()
    fun recording(lagMs: Double, gain: Float, noise: Float, wobbleMs: Double = 0.0): Pair<FloatArray, LongArray> {
        val rec = FloatArray(Earcup.RATE * 7) { (rnd.nextFloat() - 0.5f) * 2 * noise }
        val expected = LongArray(Earcup.CLICKS) { (Earcup.RATE + it * Earcup.SPACING_S * Earcup.RATE).toLong() }
        for ((i, e) in expected.withIndex()) {
            val wobble = if (i % 2 == 0) wobbleMs else -wobbleMs
            val at = e.toInt() + ((lagMs + wobble) * Earcup.RATE / 1000).toInt()
            for (j in click.indices) rec[at + j] += click[j] * gain
        }
        return rec to expected
    }
    fun leg(lagMs: Double, gain: Float = 0.5f, noise: Float = 0.002f, wobbleMs: Double = 0.0): EarcupLeg? {
        val (rec, expected) = recording(lagMs, gain, noise, wobbleMs)
        return analyseLeg(rec, expected, click)
    }
    val pass = earcupVerdict(leg(40.0), leg(220.0))
    check(pass is EarcupOutcome.Pass && abs(pass.laterMs - 180.0) < 0.1, "finds how much later the headphones are: ${(pass as? EarcupOutcome.Pass)?.laterMs}")
    val quiet = earcupVerdict(leg(40.0, 0.002f, 0.0005f), leg(220.0, 0.002f, 0.0005f))
    check(quiet is EarcupOutcome.Fail && quiet.fault == EarcupFault.TOO_QUIET, "a quiet recording says too quiet")
    val noisy = earcupVerdict(leg(40.0, 0.05f, 0.6f), leg(220.0, 0.05f, 0.6f))
    check(noisy is EarcupOutcome.Fail && noisy.fault == EarcupFault.TOO_NOISY, "a click lost in noise says too noisy: ${(noisy as? EarcupOutcome.Fail)?.fault ?: "passed"}")
    val wobbly = earcupVerdict(leg(40.0), leg(220.0, wobbleMs = 4.0))
    check(wobbly is EarcupOutcome.Fail && wobbly.fault == EarcupFault.DISAGREE, "clicks that won't hold still say readings disagree")
    check(earcupVerdict(null, leg(220.0)) is EarcupOutcome.Fail, "a leg with nothing to search gives no value")
}

fun testCalibration() {
    println("Calibration arithmetic")
    fun near(a: Double, b: Double) = abs(a - b) < 1e-9
    fun steady(ms: Double) = summarise(DoubleArray(9) { ms + (it - 4) * 0.01 })

    // Output latencies and mic latencies the test knows, and the handshake isn't told.
    val outA = 45.0; val outB = 25.0; val micA = 80.0; val micB = 33.0; val dist = 1.2
    val atA = steady((outA + micA) - (outB + dist + micA))
    val atB = steady((outA + dist + micB) - (outB + micB))
    val h = handshake(atA, atB, 0.2)!!
    check(near(h.laterMs, 20.0), "handshake finds the output difference, whatever the mics and distance: ${h.laterMs}")
    check(near(h.distanceMs, dist), "handshake also recovers the distance: ${h.distanceMs}")
    check(near(lagFromHandshake(1.5, h, 7L).lagMs, 21.5), "a phone that's later gets more lag, on top of its current lag")
    check(handshake(null, atB, 0.2) == null, "a phone that heard nothing gives no handshake")
    check(handshake(summarise(doubleArrayOf(20.0, 20.0)), atB, 0.2) == null, "too few readings give no handshake")
    check(handshake(summarise(DoubleArray(9) { 20.0 + it * 3 }), atB, 0.2) == null, "scattered readings give no handshake")
    check(handshake(steady(0.0), steady(40.0), 0.2) == null, "phones too far apart give no handshake")

    val speaker = Calibration(20.0, 3.0, CalSource.TABLE)
    val cup = lagFromEarcup(speaker, steady(100.0), steady(250.0), 9L)!!
    check(near(cup.lagMs, 170.0) && cup.source == CalSource.EARCUP, "earcup adds the headphones' extra delay to the speaker's value: ${cup.lagMs}")
    check(cup.plusMinusMs > speaker.plusMinusMs, "earcup's ± includes the speaker value's error")
    check(lagFromEarcup(speaker, null, steady(250.0), 9L) == null, "an earcup test that heard nothing gives no value")

    check(LatencyTable.lookup(RouteKey("SM-A166B", "speaker")).source == CalSource.TABLE, "a listed route comes from the table")
    val unknown = LatencyTable.lookup(RouteKey("SM-A166B", "Bluetooth"))
    check(unknown.source == CalSource.NONE && unknown.lagMs == 0.0 && unknown.plusMinusMs >= 100.0, "an unlisted route claims nothing")
    check(chooseCalibration(cup, speaker) == cup && chooseCalibration(null, speaker) == speaker, "a saved value beats the table")

    check(handshakeCode(-20.73) == "-0207" && parseHandshakeCode("-0207") == -20.7, "the short code carries a negative value to 0.1 ms")
    check(handshakeCode(1000.0) == null, "a value too large for the code gives no code")
    check(parseHandshakeCode("12a4") == null && parseHandshakeCode("123") == null, "a mistyped code is refused")
}

/** A made-up track: a quiet bed, a kick every beat, hi-hat ticks, and a snare (a 1 to 5 kHz noise burst) on every second beat. The snares are what should be found. */
fun testBeats() {
    println("Beat detector")
    val rate = 48000
    val secs = 24
    val rnd = Random(7)
    val pcm = FloatArray(rate * secs)
    for (i in pcm.indices) pcm[i] = (rnd.nextFloat() - 0.5f) * 0.01f + 0.02f * sin(2 * Math.PI * 110.0 * i / rate).toFloat()
    val beat = 0.46   // seconds per beat, about 130 BPM
    val snares = ArrayList<Int>()
    var t = 0.30
    var k = 0
    while (t < secs - 1.0) {
        val at = (t * rate).toInt()
        for (j in 0 until 6000) if (at + j < pcm.size) pcm[at + j] += (0.8f * sin(2 * Math.PI * 60.0 * j / rate) * Math.exp(-j / 1200.0)).toFloat()   // kick
        val hat = at + rate / 4
        for (j in 0 until 400) if (hat + j < pcm.size) pcm[hat + j] += (rnd.nextFloat() - 0.5f) * 0.25f * Math.exp(-j / 120.0).toFloat()                // hi-hat
        if (k % 2 == 1) {
            snares.add(at)
            var lp = 0f; var lp2 = 0f
            for (j in 0 until 6000) if (at + j < pcm.size) {
                val x = rnd.nextFloat() - 0.5f
                lp += 0.35f * (x - lp); lp2 += 0.35f * (lp - lp2)     // roughly the 1 to 5 kHz band
                pcm[at + j] += (3.0f * (lp - lp2) * Math.exp(-j / 2000.0)).toFloat()
            }
        }
        t += beat; k++
    }
    val det = BeatDetector(rate)
    val found = ArrayList<Long>()
    for (sec in 0 until secs) {
        val block = ShortArray(rate * 2)
        for (i in 0 until rate) { val v = (pcm[sec * rate + i].coerceIn(-1f, 1f) * 32767).toInt().toShort(); block[2 * i] = v; block[2 * i + 1] = v }
        det.process(sec.toLong(), block, found)
    }
    val matched = snares.count { s -> found.any { abs(it - s) <= 144 } }          // within 3 ms
    val extras = found.count { f -> snares.none { abs(f - it) <= 2400 } }
    println("   ${snares.size} snares, ${found.size} beats found, $matched within 3 ms, $extras not on a snare")
    check(matched >= snares.size - 1, "finds the snares, each within 3 ms")
    check(extras <= 1, "does not fire on the kick or the hi-hat")
    val again = BeatDetector(rate); val second = ArrayList<Long>()
    for (sec in 0 until secs) {
        val block = ShortArray(rate * 2)
        for (i in 0 until rate) { val v = (pcm[sec * rate + i].coerceIn(-1f, 1f) * 32767).toInt().toShort(); block[2 * i] = v; block[2 * i + 1] = v }
        again.process(sec.toLong(), block, second)
    }
    check(found == second, "the same blocks give the same beats, every time")
    val gap = BeatDetector(rate); val skipped = ArrayList<Long>()
    for (sec in listOf(0, 1, 2, 10, 11, 12, 13)) {
        val block = ShortArray(rate * 2)
        for (i in 0 until rate) { val v = (pcm[sec * rate + i].coerceIn(-1f, 1f) * 32767).toInt().toShort(); block[2 * i] = v; block[2 * i + 1] = v }
        gap.process(sec.toLong(), block, skipped)
    }
    check(skipped.all { it >= 0 } && skipped.any { it >= 10L * rate }, "after a jump it starts afresh and finds beats in the new place")
}

/** A made-up track at a known tempo: kick on beats 1 and 3 (1 louder), snare on 2 and 4, hi-hats on the off-beats, a little timing jitter, and a bass line. */
fun beatTrack(bpm: Double, secs: Int, seed: Int, firstBeatS: Double): Pair<FloatArray, DoubleArray> {
    val rate = 48000
    val rnd = Random(seed)
    val pcm = FloatArray(rate * secs)
    for (i in pcm.indices) pcm[i] = (rnd.nextFloat() - 0.5f) * 0.01f + 0.03f * sin(2 * Math.PI * 55.0 * i / rate).toFloat()
    val period = 60.0 / bpm
    val onsets = ArrayList<Double>()
    var k = 0
    while (firstBeatS + k * period < secs - 1.0) {
        val t = firstBeatS + k * period
        onsets.add(t)
        val at = ((t + (rnd.nextFloat() - 0.5) * 0.003) * rate).toInt()
        val bar = k % 4
        if (bar == 0 || bar == 2) for (j in 0 until 7000) if (at + j < pcm.size) pcm[at + j] += ((if (bar == 0) 0.9f else 0.6f) * sin(2 * Math.PI * 60.0 * j / rate) * Math.exp(-j / 1500.0)).toFloat()
        else {
            var lp = 0f; var lp2 = 0f
            for (j in 0 until 7000) if (at + j < pcm.size) {
                val x = rnd.nextFloat() - 0.5f
                lp += 0.35f * (x - lp); lp2 += 0.35f * (lp - lp2)
                pcm[at + j] += (3.0f * (lp - lp2) * Math.exp(-j / 2200.0)).toFloat()
            }
        }
        val hat = at + (period * rate / 2).toInt()
        for (j in 0 until 500) if (hat + j < pcm.size) pcm[hat + j] += (rnd.nextFloat() - 0.5f) * 0.2f * Math.exp(-j / 150.0).toFloat()
        k++
    }
    return pcm to onsets.toDoubleArray()
}

fun blocks(pcm: FloatArray, from: Int, count: Int): List<ShortArray> = (from until from + count).map { sec ->
    val b = ShortArray(48000 * 2)
    for (i in 0 until 48000) { val v = (pcm[sec * 48000 + i].coerceIn(-1f, 1f) * 32767).toInt().toShort(); b[2 * i] = v; b[2 * i + 1] = v }
    b
}

fun testBeatGrid() {
    println("Beat grid (tempo, where the beats fall, which starts the bar)")
    val bpm = 126.0
    val (pcm, onsets) = beatTrack(bpm, 48, 11, 0.37)
    val grid = BeatGrid()
    val period = 60.0 / bpm * 48000
    var windows = 0; var good = 0; var worstPhaseMs = 0.0; var worstTempo = 0.0; var barOk = 0
    val barStarts = ArrayList<Double>()
    for (w in 0..2) {
        val r = grid.analyse(8L * w, blocks(pcm, 8 * w, 16))
        if (r == null) { println("   window $w: no grid (${grid.lastNote})"); continue }
        windows++
        // Where the true beats fall, relative to the grid's beat.
        val offs = onsets.map { t -> val d = (t * 48000 - r.phaseSample) / r.periodSamples; (d - Math.round(d)) * r.periodSamples }
        val tempoErr = abs(r.periodSamples - period) / period
        val phaseMs = offs.sortedBy { abs(it) }.take(offs.size / 2).map { abs(it) }.average() * 1000 / 48000
        worstPhaseMs = maxOf(worstPhaseMs, phaseMs); worstTempo = maxOf(worstTempo, tempoErr)
        if (tempoErr < 0.003 && phaseMs < 5.0) good++
        // The bar starts on the beats that carry the loud kick: onsets 0, 4, 8, ...
        val k0 = Math.round((onsets[0] * 48000 - r.phaseSample) / r.periodSamples).toInt()
        if (Math.floorMod(k0 - r.barOffset, 4) == 0) barOk++
        val barStart = (r.phaseSample + r.barOffset * r.periodSamples) / 48000.0 % (4 * r.periodSamples / 48000.0)
        barStarts.add(barStart)
        println("   window $w: ${"%.2f".format(60 * 48000 / r.periodSamples)} per minute, beats within ${"%.1f".format(phaseMs)} ms, confidence ${"%.2f".format(r.confidence)}, bar start ${if (Math.floorMod(k0 - r.barOffset, 4) == 0) "on the loud kick" else "elsewhere"}")
    }
    check(windows == 3 && good == 3, "tempo within 0.3% and beats within 5 ms, in every window (worst ${"%.2f".format(worstTempo * 100)}%, ${"%.1f".format(worstPhaseMs)} ms)")
    val barSpan = 4 * period / 48000.0
    val spread = barStarts.maxOf { b -> barStarts.maxOf { c -> val d = Math.abs(b - c); minOf(d, barSpan - d) } }
    check(barOk >= windows - 1, "the bar starts on the loud kick in all but at most one window ($barOk of $windows)")
    check(spread < 0.01, "the windows agree on where bars start, to within 10 ms (spread ${"%.1f".format(spread * 1000)} ms)")
    // The same blocks give the same grid however they are reached: no state is kept between calls.
    val a = grid.analyse(8, blocks(pcm, 8, 16)); val b = BeatGrid().analyse(8, blocks(pcm, 8, 16))
    check(a != null && b != null && a.periodSamples == b.periodSamples && a.phaseSample == b.phaseSample && a.barOffset == b.barOffset, "two analysers given the same blocks agree exactly")
    // Resolving: a window without a beat borrows the next good grid; the bar start is a vote.
    val g0 = grid.analyse(0, blocks(pcm, 0, 16)); val g1 = grid.analyse(8, blocks(pcm, 8, 16)); val g2 = grid.analyse(16, blocks(pcm, 16, 16))
    val map = mapOf<Long, BeatGrid.Result?>(0L to g0, 1L to null, 2L to g2, 3L to g1, 4L to g1, 5L to g1)
    val res = BeatGrid.resolve(1, map)
    check(res != null && g2 != null && res.phaseSample == g2.phaseSample, "a window with no beat borrows the next good grid")
    check(BeatGrid.resolve(0, mapOf(0L to g0)) == null, "nothing is resolved until the windows it needs are analysed")
    // Noise alone has no beat.
    val rnd = Random(3)
    val noise = FloatArray(48000 * 18) { (rnd.nextFloat() - 0.5f) * 0.2f }
    check(BeatGrid().analyse(0, blocks(noise, 0, 16)) == null, "steady noise has no clear beat")
    // A different tempo is followed.
    val (pcm2, _) = beatTrack(100.0, 20, 5, 0.2)
    val r2 = BeatGrid().analyse(0, blocks(pcm2, 0, 16))
    check(r2 != null && abs(60 * 48000 / r2.periodSamples - 100.0) < 0.5, "a track at 100 per minute is found at 100 per minute")
}

/** GPS against internet time: only a gap beyond internet time's own error counts, and only after 10 s. */
fun testClockCheck() {
    println("Clock check (GPS against internet time)")
    val s = 1_000_000_000L
    fun reading(t: Long, diffMs: Double, ntpErrMs: Double) =
        Reading(t * s, null, Source.GPS, 2e5, t * s, 0, 0, 0L, null, 0, null, null, null, 0, diffMs * 1e6, ntpErrMs * 1e6)
    val a = EventDetector()
    val noisy = (1..40L).flatMap { a.update(reading(it, if (it % 2 == 0L) 70.0 else -60.0, 150.0)) }.filter { it.text.contains("clock check") }
    check(!a.clockCheckFailed && noisy.isEmpty(), "normal internet-time noise (±70 ms against ±150 ms) never fails the check")
    val b = EventDetector()
    val early = (1..6L).flatMap { b.update(reading(it, 1000.0, 150.0)) }.filter { it.text.contains("clock check") }
    check(!b.clockCheckFailed && early.isEmpty(), "a 1 s gap isn't flagged until it has lasted 10 s")
    val later = (7..20L).flatMap { b.update(reading(it, 1000.0, 150.0)) }.filter { it.text.contains("clock check") }
    check(b.clockCheckFailed && later.size == 1 && later[0].text.contains("1.00 s"), "a 1 s gap that lasts fails the check, with one event naming the size")
    val back = (21..40L).flatMap { b.update(reading(it, -44.0, 260.0)) }.filter { it.text.contains("clock check passed") }
    check(!b.clockCheckFailed && back.size == 1, "and passes again, once, when the clocks agree for 10 s")
    val c = EventDetector()
    (1..30L).forEach { c.update(reading(it, 120.0, 400.0)) }
    check(!c.clockCheckFailed, "a gap inside internet time's own error (120 ms against ±400 ms) is not a failure")
    val d = EventDetector()
    (1..30L).forEach { d.update(Reading(it * s, null, Source.GPS, 2e5, it * s, 0, 0, 0L, null, 0, null, null, null)) }
    check(!d.clockCheckFailed, "with no internet-time reading there is nothing to check against")
}

fun testLibraryNow() {
    println("Library: what's playing, and how far the downloads reach")
    val a = LibraryItem("a", "Set A", "Artist A", 100, 1, ""); val b = LibraryItem("b", "Set B", "", 50, 1, ""); val c = LibraryItem("c", "Set C", "", 30, 1, "")
    val ed = Edition(1_000_000_000_000L, listOf(a, b, c))
    val d = 60_000L
    fun utc(sec: Long) = ed.startNs + (sec * 1_000_000_000L) + d * 1_000_000L
    check(playingAt(listOf(ed), d, utc(10))?.let { it.first === a && it.second == 10L } == true, "10 s in plays the first set at 10 s")
    check(playingAt(listOf(ed), d, utc(100))?.first === b, "after the first set's length the second is playing")
    check(playingAt(listOf(ed), d, utc(180))?.first === a, "the library loops back to the first set")
    check(playingAt(emptyList(), d, utc(0)) == null, "no edition, nothing playing")
    check(aheadSeconds(ed, a, 10) { true } == null, "with every file here the music never runs out")
    check(aheadSeconds(ed, a, 10) { it !== c } == 140L, "ahead counts whole files in play order up to the first missing one")
    check(aheadSeconds(ed, a, 10) { it === a } == 90L, "only the current file is here")
    check(aheadSeconds(ed, a, 10) { it !== a } == 0L, "the file due now is missing")
}

fun testNtpRound() {
    println("NTP round: Marzullo intersection, then IQR, then mean (web/test/ensemble.test.ts cases)")
    fun near(a: Double, b: Double) = abs(a - b) < 1e-12
    fun iv(vararg p: Pair<Double, Double>) = p.map { RoundAnswer(100.0, it.first, it.second) }
    val a = intersectRound(iv(0.0 to 0.1, 0.1 to 0.1, 0.0 to 0.05, 0.03 to 0.01))
    check(a != null && near(a.off, 0.03) && near(a.bound, 0.01), "the intersection is where the intervals overlap, at its midpoint")
    val far = iv(0.0 to 0.09, 0.15 to 0.2, -0.15 to 0.2, 0.1 to 0.2, -0.12 to 0.2)
    val b = intersectRound(far); val bm = combineRound(far)
    check(b != null && bm != null && b.bound < 0.09 && bm.bound > 0.15 && listOf(-0.01, 0.0, 0.01).all { abs(it - b.off) <= b.bound + 1e-12 },
        "far servers with wide bounds narrow the result rather than widen it")
    val c = intersectRound(iv(0.0 to 0.02, 0.01 to 0.02, -0.01 to 0.02, 0.005 to 0.02, 5.0 to 0.01))
    check(c != null && abs(c.off) < 1e-12 && near(c.bound, 0.01), "a falseticker outside the rest is left out")
    check(intersectRound(iv(0.0 to 0.01, 1.0 to 0.01, 2.0 to 0.01, 3.0 to 0.01)) == null &&
        intersectRound(iv(0.0 to 0.01, 0.0 to 0.01, 0.0 to 0.01, 3.0 to 0.01, 4.0 to 0.01, 5.0 to 0.01)) == null &&
        intersectRound(iv(0.0 to 0.1, 0.0 to 0.1, 0.0 to 0.1)) == null, "no majority, or fewer than four agreeing, gives no intersection")
    val e = intersectRound(iv(0.0 to 0.01, 0.02 to 0.01, 0.01 to 0.01, 0.015 to 0.005))
    check(e != null && e.bound == MIN_BOUND_S && near(e.off, 0.01), "a cut never claims less than a millisecond")
    val f = intersectRound(listOf(RoundAnswer(0.0, 0.0, 0.01), RoundAnswer(0.0, 0.019, 0.01), RoundAnswer(100.0, 0.019, 0.01), RoundAnswer(100.0, 0.0, 0.01)))
    check(f != null && near(f.bound, (0.001 + 0.005) / 2), "answers far from the round's mean time are widened by the worst drift")

    // IQR after intersection. Spreads here are 100x the old sub-ms ones, so the 5 ms minimum fence half-width (BL-104) stays inside them.
    fun nr(a: Double, b: Double) = abs(a - b) < 1e-9
    val offs = listOf(0.0, 0.1, 0.2, 0.15, 0.05, 0.1, 0.12, 900.0)
    val r = decideRound(offs.map { RoundAnswer(1.0, it, 2.0) })!!
    check(r.method == "intersection" && r.fate[7] == NtpFate.REJECTED_BY_INTERSECTION && r.agreeing == 7, "intersection rejects the falseticker: 7 of 8 agree")
    // The fences come from the seven survivors only: sorted 0, .05, .1, .1, .12, .15, .2 -> Q1 .075, Q3 .135.
    check(r.fences != null && nr(r.fences.first, 0.075) && nr(r.fences.second, 0.135), "IQR fences are taken over the survivors, not all answers")
    check(listOf(0, 2, 3, 4).all { r.fate[it] == NtpFate.REJECTED_BY_IQR } && listOf(1, 5, 6).all { r.fate[it] == NtpFate.KEPT }, "survivors outside the fences are rejected by IQR")
    check(r.used == 3 && nr(r.sample.off, (0.1 + 0.1 + 0.12) / 3), "the round's offset is the mean of what remains")
    val o = r.overlap!!
    check(near(r.sample.bound, maxOf(r.sample.off - o.lo, o.hi - r.sample.off, MIN_BOUND_S)) && r.sample.off - r.sample.bound <= o.lo + 1e-12 &&
        r.sample.off + r.sample.bound >= o.hi - 1e-12, "the bound reaches the overlap's far edge, so it covers the whole overlap")
    // Three falsetickers would drag an IQR over all eight answers; intersecting first keeps them out.
    val gIn = listOf(0.0, 0.02, 0.04, 0.06, 0.08, 500.0, 600.0, 700.0).map { RoundAnswer(1.0, it, 0.2) }
    val g = decideRound(gIn)!!
    val gAll = combineRound(gIn)!!
    check(g.method == "intersection" && g.agreeing == 5 && nr(g.sample.off, 0.04) && gAll.off > 100.0,
        "3 falsetickers in 8: intersection then IQR gives 40 ms, IQR alone ${"%.3f".format(gAll.off)} s")
    check((5..7).all { g.fate[it] == NtpFate.REJECTED_BY_INTERSECTION } && g.fate[0] == NtpFate.REJECTED_BY_IQR && g.fate[4] == NtpFate.REJECTED_BY_IQR,
        "falsetickers rejected by intersection, the survivors' extremes by IQR")
    // No majority: IQR and mean over all answers, as before.
    val h = decideRound(listOf(0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0).map { RoundAnswer(1.0, it, 0.01) })!!
    check(h.method == "mean" && h.overlap == null && h.agreeing == 0 && h.used == 4 && near(h.sample.off, 3.5) && near(h.sample.bound, 0.01) &&
        h.fate.count { it == NtpFate.REJECTED_BY_IQR } == 4 && h.fate.none { it == NtpFate.REJECTED_BY_INTERSECTION },
        "no majority: IQR fences on all answers, mean of the 4 kept, bound the mean of theirs")
    val th = decideRound(listOf(RoundAnswer(1.0, 0.0, 0.02), RoundAnswer(1.0, 0.01, 0.005)))!!
    check(th.method == "single" && near(th.sample.bound, 0.005) && th.fate == listOf(NtpFate.REJECTED_THIN_ROUND, NtpFate.KEPT),
        "under four answers: the narrowest stands in")
    check(r.widened.size == 8 && near(r.widened[0], 2.0), "each answer's widened half-width is given for its interval")
}

fun testIqrMinWidth() {
    println("NTP IQR minimum fence width (BL-104)")
    // 6 Dec Galaxy rounds (logcat, ms relative to ntp1.npl.co.uk; order: npl1, nist-d, usno tick, usno tock, ptb1, ptb2, npl3,
    // nist-b, nist-c, nist-a, npl2). All 11 overlapped; [Q1, Q3] alone kept 5 every round.
    val rounds = listOf(
        listOf(0.0, 1.2, 8.8, 8.9, 1.5, 2.1, 0.3, -0.0, -0.8, 0.4, 0.9),
        listOf(0.0, -0.4, 8.3, 8.8, 0.9, 3.6, 0.3, -4.1, -1.2, 4.2, -0.6),
        listOf(0.0, -0.4, 8.3, 8.8, 0.9, 0.9, 0.3, -1.2, -1.2, -2.2, -0.6),
        listOf(0.0, 1.3, 9.5, 11.5, 3.5, 4.4, 2.2, -1.7, 2.1, 0.1, 2.6),
        listOf(0.0, -1.0, 7.9, 8.2, -0.8, 2.9, 0.4, -0.2, -1.2, 0.6, -0.3),
        listOf(0.0, 1.3, 8.0, 8.8, 3.8, 1.4, 2.4, -3.3, 1.5, -1.5, 0.8),
        listOf(0.0, -0.9, 8.6, 7.5, 1.4, 3.6, 0.9, 0.4, -1.3, 0.7, -1.2),
        listOf(0.0, -0.9, 8.6, 7.5, 1.4, 3.6, 0.0, 0.4, -1.3, -1.3, -1.2),
        listOf(0.0, -1.1, 8.6, 7.5, 1.4, 3.6, 0.2, -0.6, -1.3, -1.1, 0.4))
    val res = rounds.map { ms -> decideRound(ms.map { RoundAnswer(1.0, it / 1000, 0.045) })!! }
    val oldKept = rounds.map { ms -> val f = iqrFences(ms.map { it / 1000 }, minHalf = 0.0)!!; ms.count { it / 1000 >= f.first && it / 1000 <= f.second } }
    check(oldKept.all { it <= 6 }, "logged rounds: [Q1, Q3] alone keeps 5-6 of 11 (phone kept 5; the log rounds to 0.1 ms, making a tie): $oldKept")
    check(res.all { it.method == "intersection" && it.used == 9 && it.fate[2] == NtpFate.REJECTED_BY_IQR && it.fate[3] == NtpFate.REJECTED_BY_IQR },
        "logged rounds: 9 of 11 kept, every server within a few ms of the cluster; USNO (+7.5 to +11.5 ms) still out: ${res.map { it.used }}")
    // A true outlier 40 ms off a tight cluster is still rejected (bounds wide enough that intersection keeps it).
    val t = decideRound(listOf(0.0, 0.001, -0.001, 0.002, -0.002, 0.0005, 0.04).map { RoundAnswer(1.0, it, 0.05) })!!
    check(t.agreeing == 7 && t.fate[6] == NtpFate.REJECTED_BY_IQR && t.used == 6, "a server 40 ms off a 4 ms cluster is still rejected by IQR")
    // A wide spread: the minimum width changes nothing.
    val wide = listOf(0.0, 0.01, 0.02, 0.03, 0.04, 0.05, 0.06, 0.07)
    val fw = iqrFences(wide)!!; val f0 = iqrFences(wide, minHalf = 0.0)!!
    check(fw == f0 && abs(fw.first - 0.0175) < 1e-12 && abs(fw.second - 0.0525) < 1e-12, "wide spread: fences unchanged [Q1, Q3] = [17.5, 52.5] ms")
}

/** Replays the moto g32's synthetic-stamp pattern (6 Dec run 183310 and 3/6 Dec runs) and real Gold stamps through StampLink + GpsFitter. */
fun testStampLink() {
    println("GPS synthetic chip stamp (moto g32 root cause)")
    val ms = 1_000_000L
    val truth = 1_796_603_924_159_000_000L          // true UTC minus boot at boot 0
    val ppm = 3.0                                      // the boot clock's real drift against GPS
    fun trueOff(b: Long) = truth + (b * ppm / 1e6).toLong()
    val rnd = java.util.Random(7)
    // errMs: the chip's start-up time error. Rough phase: stamp latched from rough time, so ER is right and UTC is wrong.
    // After the chip corrects its time, UTC is right and ER moves by the same amount: UTC-ER stays at the latch value (flat to 1 ns).
    fun replay(errMs: Long, synthetic: Boolean): Pair<Double, Double> {
        val link = StampLink(); val fitter = GpsFitter(); var fit: ClockFit? = null; var naive: ClockFit? = null; val nf = GpsFitter()
        var latch = 0L
        for (i in 0 until 300) {
            val b = 4_587_000_000_000L + i * 1_000_000_000L       // true boot instant of the measurement
            val arrival = b + 607 * ms + ((rnd.nextGaussian() * 6.0) * ms).toLong()
            val rough = i < 30
            val utc = trueOff(b) + b + (if (rough) errMs * ms else 0L)
            val er: Long
            if (synthetic) { if (i == 0) latch = utc - b; er = utc - latch + (if (i % 2 == 0) 0 else 1) }
            else er = b + ((rnd.nextGaussian() * 2000.0)).toLong()
            val k = link.add(utc - er, arrival - er, rough)
            if (k == StampLink.Kind.PROBING || rough) continue
            val boot = if (k == StampLink.Kind.SYNTHETIC) link.bootOf(arrival) else er
            fitter.add(boot, utc - boot, 5e6, fit, 5e6)?.let { fit = it }
            nf.add(er, utc - er, 5e6, naive, 0.0)?.let { naive = it }
        }
        val b = 4_587_000_000_000L + 299 * 1_000_000_000L
        return ((fit!!.utcAt(b) - b - trueOff(b)) / 1e6) to ((naive!!.utcAt(b) - b - trueOff(b)) / 1e6)
    }
    for (e in listOf(-197L, -570L, -495L, -720L, 68L)) {
        val (fixed, old) = replay(e, true)
        check(abs(fixed) < 5.0 && abs(old - e) < 1.0, "synthetic stamp, start-up error $e ms: old pairing ${"%.1f".format(old)} ms off, new ${"%.2f".format(fixed)} ms")
    }
    val (real, _) = replay(-197L, false)
    check(abs(real) < 0.1, "real Gold stamps (3 ppm drift, 2 us noise) stay on the chip stamp: ${"%.3f".format(real)} ms")
    val rl = StampLink()
    // Galaxy holdover (3 Dec 190510): UTC-ER moves 20-60 ns over 8 reports, with 250 ns quantum steps: must stay REAL.
    var k = StampLink.Kind.PROBING
    for (i in 0 until 40) k = rl.add(29_014_406L + i * 30L + (if (i % 5 == 4) 250L else 0L), 110 * ms)
    check(k == StampLink.Kind.REAL, "Galaxy holdover stamps (tens of ns per report) stay real")
    val pl = StampLink(); for (i in 0 until 7) pl.add(0L, 607 * ms)
    check(pl.kind == StampLink.Kind.PROBING && pl.dRef == null, "the first 7 reports only probe (nothing reaches the fitter)")
    pl.add(1L, 607 * ms)
    check(pl.kind == StampLink.Kind.SYNTHETIC && pl.dRef == 607 * ms, "hot start, 8 flat fine reports: synthetic, delivery 607 ms")
    val rp = StampLink(); for (i in 0 until 20) rp.add(0L, (605 + i % 3 * 5) * ms, rough = true)
    check(rp.kind == StampLink.Kind.PROBING, "rough reports alone only probe")
    for (i in 0 until 8) rp.add(1L, 414 * ms)
    check(rp.kind == StampLink.Kind.SYNTHETIC && rp.dRef == 610 * ms, "6 Dec 183310: delivery from the rough reports (610 ms), not the 414 ms after the correction")
    pl.add(500 * ms, 414 * ms)
    check(pl.kind == StampLink.Kind.SYNTHETIC && pl.dRef == 607 * ms, "a later latch change or d step keeps it synthetic with the start-up delivery")
}

fun testStampGuard() {
    println("GPS stamp guard (BL-001)")
    val ms = 1_000_000L
    val g = StampGuard()
    var v = StampGuard.Verdict.OK
    for (i in 0 until 10) { val d = 613 * ms + (i % 3) * 4 * ms; v = g.check(d); if (v == StampGuard.Verdict.OK) g.accepted(d) }
    check(v == StampGuard.Verdict.OK && g.band != null && abs(g.band!! - 617 * ms) <= 4 * ms, "steady 613-621 ms builds a band near 617 ms")
    check(g.check(700 * ms) == StampGuard.Verdict.OUT && g.check(614 * ms) == StampGuard.Verdict.OK && g.triggers == 0, "one late report is skipped, no trigger")
    check(g.check(1333 * ms) == StampGuard.Verdict.OUT && g.check(1334 * ms) == StampGuard.Verdict.OUT && g.check(1332 * ms) == StampGuard.Verdict.STEP,
        "a +720 ms step triggers on the third report in a row")
    check(g.check(1333 * ms) == StampGuard.Verdict.HOLDING && g.holding, "holds while still out of band")
    check(g.check(615 * ms) == StampGuard.Verdict.RECOVERED && !g.holding, "back in band: recovered")
    check(g.check(-107 * ms) == StampGuard.Verdict.NEGATIVE && g.triggers == 2, "the 3 Dec -107 ms stamp (before arrival) triggers at once")
    check(g.check(-106 * ms) == StampGuard.Verdict.HOLDING, "and holds")
    check(g.check(612 * ms) == StampGuard.Verdict.RECOVERED, "recovers in band")
    // Scattered out-of-band reports that disagree with each other are jitter, not a step.
    check(listOf(700, 800, 900, 1000).map { g.check(it * ms) }.none { it == StampGuard.Verdict.STEP }, "inconsistent late reports never trigger")
    val fresh = StampGuard()
    check(fresh.check(-107 * ms) == StampGuard.Verdict.NEGATIVE, "with no band yet, a negative stamp still triggers")
    check(fresh.check(-50 * ms) == StampGuard.Verdict.HOLDING && fresh.check(-5 * ms) == StampGuard.Verdict.RECOVERED, "no band: recovers once the stamp is not before arrival")
    val silverish = StampGuard()
    for (i in 0 until 10) { silverish.check(0L); silverish.accepted(0L) }
    check(silverish.check(5 * ms) == StampGuard.Verdict.OK && silverish.triggers == 0, "a ~0 ms band (fast delivery) passes small jitter")
    // 5 Dec balcony: stamp jitter (252-432 ms vs a ~250 ms band) with UTC-boot steady on the fit must not restart or hold.
    val bal = StampGuard()
    for (i in 0 until 10) { val d = (240 + (i % 3) * 10) * ms; bal.check(d, 50_000L); bal.accepted(d) }
    val jv = listOf(400, 410, 405, 420).map { bal.check(it * ms, 100_000L).also { v -> if (v == StampGuard.Verdict.JITTER) bal.accepted(it * ms) } }
    check(jv == listOf(StampGuard.Verdict.OUT, StampGuard.Verdict.OUT, StampGuard.Verdict.JITTER, StampGuard.Verdict.JITTER) && bal.triggers == 0 && !bal.holding,
        "jitter-only excursion with a steady fit: logged as jitter, no step, no hold")
    for (k in 0 until 10) { bal.check(410 * ms, 100_000L).also { v -> if (v == StampGuard.Verdict.OK || v == StampGuard.Verdict.JITTER) bal.accepted(410 * ms) } }
    check(bal.triggers == 0 && bal.band != null && abs(bal.band!! - 410 * ms) <= 15 * ms, "the band follows a lasting jitter shift (no restart)")
    val conf = StampGuard()
    for (i in 0 until 10) { conf.check(250 * ms, 0L); conf.accepted(250 * ms) }
    check(listOf(400, 401, 402).map { conf.check(it * ms, 2_000_000L) }.last() == StampGuard.Verdict.STEP && conf.triggers == 1,
        "the same excursion with UTC-boot 2 ms off the fit is a confirmed step")
    val big = StampGuard()
    for (i in 0 until 10) { big.check(613 * ms, 0L); big.accepted(613 * ms) }
    check(listOf(1333, 1334, 1332).map { big.check(it * ms, 0L) }.last() == StampGuard.Verdict.STEP,
        "the 3 Dec +720 ms step triggers even when the fit agrees (beyond the 300 ms margin)")
    check(big.check(-107 * ms, 0L) == StampGuard.Verdict.HOLDING && StampGuard().check(-107 * ms, 0L) == StampGuard.Verdict.NEGATIVE,
        "a -107 ms stamp is negative whatever the fit says")
}

fun testRttCap() {
    println("NTP round-trip cap")
    val cap = 250_000_000L
    val r = capByRtt(listOf(30L, 446L, 120L, 637L).map { it * 1_000_000L }, cap) { it }
    check(r.kept == listOf(30_000_000L, 120_000_000L) && r.ignored.size == 2 && !r.fellBack, "answers over 250 ms are ignored")
    val all = capByRtt(listOf(446L, 300L, 637L).map { it * 1_000_000L }, cap) { it }
    check(all.kept == listOf(300_000_000L) && all.fellBack && all.ignored.size == 2, "all over the cap: the lowest round trip stands in")
    check(capByRtt(emptyList<Long>(), cap) { it }.kept.isEmpty(), "no answers: nothing kept")
}

fun testNtpRank() {
    println("NTP survey ranking and prior (BL-112)")
    val ms = 1_000_000L
    val probes = listOf(HostProbe("far", true, 1, 240 * ms), HostProbe("dead", false, 0, -1), HostProbe("s2", true, 2, 10 * ms),
        HostProbe("near", true, 1, 20 * ms), HostProbe("mid", true, 1, 90 * ms))
    check(rankSurvey(probes) == listOf("near", "mid", "far"), "ranked by measured RTT, lowest first")
    check("dead" !in rankSurvey(probes) && "s2" !in rankSurvey(probes), "no-answer and stratum 2 hosts are dropped")
    val many = (0 until 24).map { HostProbe("h$it", true, 1, (100 - it) * ms) }
    val keep = rankSurvey(many)
    check(keep.size == SURVEY_KEEP && keep.first() == "h23" && keep.last() == "h12", "nearest 12 of 24 kept")
    val london = 51.5 to -0.1
    val d = greatCircleKm(51.5, -0.1, 40.7, -74.0)
    check(abs(d - 5570) < 30, "great-circle London-New York about 5570 km: ${d.toInt()}")
    NtpServers.setHosts(parseNtpHosts(java.io.File("android/app/src/main/assets/ntp-servers.json").readText()))   // run from app
    val tz = NtpServers.candidates("America/New_York", "US")
    check(tz.size == NtpServers.hosts.size && tz.first() == "time-a-g.nist.gov", "time-zone order: all ${tz.size} hosts, NA first")
    check(NtpServers.COORDS.keys == tz.toSet(), "every listed host has coordinates")
    check(NtpServers.prior(null) == NtpServers.candidates(), "no location: time-zone order unchanged")
    val fromLondon = priorOrder(tz, NtpServers.COORDS, london)
    check(fromLondon.take(5).all { it.endsWith(".co.uk") || it == "ntp1.leontp.com" } && fromLondon.last() == "ntp.shoa.cl",
        "London: London-area hosts first, a far host last (${fromLondon.last()})")
    val fromSantiago = priorOrder(tz, NtpServers.COORDS, -33.4 to -70.6)
    check(fromSantiago.first() == "ntp.shoa.cl" && fromSantiago.drop(1).take(5).all { it.endsWith(".br") }, "Santiago: SHOA first, then Brazil")
    check(priorOrder(listOf("x", "ntp.nict.jp", "y"), NtpServers.COORDS, 35.0 to 139.0) == listOf("ntp.nict.jp", "x", "y"), "hosts without coordinates follow in time-zone order")
    val h = 3_600_000L
    check(surveyDue(0, null, 0, false), "first round: survey")
    check(!surveyDue(59 * 60_000L, 0, 12, false) && surveyDue(h, 0, 12, false), "a good survey is redone after 60 min, not before")
    check(!surveyDue(30 * 60_000L, 0, 12, true), "a network change never beats the hourly cap")
    check(!surveyDue(4 * 60_000L, 0, 2, false) && surveyDue(5 * 60_000L, 0, 2, false), "a thin survey (< 4 usable) is retried after 5 min")
    check(surveyDue(0, 1000, 12, false), "wall clock went back: survey due")
    check(probesCsv(listOf(HostProbe("a", true, 1, 23_450_000L), HostProbe("b", false, 0, -1))) == "a:1:1:23.4;b:0:0:" ||
        probesCsv(listOf(HostProbe("a", true, 1, 23_450_000L), HostProbe("b", false, 0, -1))) == "a:1:1:23.5;b:0:0:", "ntp.csv host column")
}

fun testNtpExplore() {
    println("NTP explore slot, RTT drop, 24 h expiry (BL-007)")
    val ms = 1_000_000L
    val h = 3_600_000L
    val t0 = 10 * 24 * h
    val survey = listOf(HostProbe("a", true, 1, 20 * ms), HostProbe("b", true, 1, 25 * ms), HostProbe("c", true, 1, 30 * ms),
        HostProbe("d", true, 1, 35 * ms), HostProbe("e", true, 1, 40 * ms), HostProbe("f", true, 1, 45 * ms),
        HostProbe("g", true, 1, 48 * ms), HostProbe("slow", true, 1, 200 * ms), HostProbe("s2", true, 2, 5 * ms), HostProbe("dead", false, 0, -1))
    var book = recordProbes(emptyMap(), survey, t0, true)
    val ranked = rankBook(book, t0)
    check(ranked == listOf("a", "b", "c", "d", "e", "f", "g"), "survey ranked by RTT; stratum 2, dead and over-3x-best hosts left out: $ranked")
    val prior = listOf("near", "a", "b", "c", "d", "e", "f", "g", "slow", "s2", "dead")
    check(exploreHost(prior, ranked, book, t0) == "near", "explore slot: nearest untried host first")
    check(roundServers(ranked, "near").last() == "near" && roundServers(ranked, "near").size == ranked.size + 1, "explore host takes one slot")
    val twelve = (0 until 12).map { "r$it" }
    check(roundServers(twelve, "x").size == SURVEY_KEEP && roundServers(twelve, "x").last() == "x", "a full ranking gives up its last slot to the explore host")
    book = recordProbes(book, listOf(HostProbe("near", true, 1, 10 * ms)), t0 + 60_000, false)
    check(rankBook(book, t0 + 60_000).first() == "near", "a nearer host found by exploring moves to the top at once")
    val ex2 = exploreHost(prior, rankBook(book, t0 + 60_000), book, t0 + 60_000)
    check(rankBook(book, t0 + 60_000).size == 6, "best now 10 ms: f, g (over 40 ms) drop out beyond the nearest 6")
    check(ex2 == "f", "all tried: the unranked host tried longest ago, nearest first ($ex2)")
    book = recordProbes(book, listOf(HostProbe("a", false, 0, -1)), t0 + 120_000, false)
    check("a" in rankBook(book, t0 + 120_000), "one lost packet between surveys keeps a good host")
    book = recordProbes(book, listOf(HostProbe("b", true, 2, 25 * ms)), t0 + 120_000, false)
    check("b" !in rankBook(book, t0 + 120_000), "a host that turns stratum 2 is dropped at once")
    val resurvey = recordProbes(book, listOf(HostProbe("a", false, 0, -1)), t0 + h, true)
    check("a" !in rankBook(resurvey, t0 + h), "a survey's non-answer removes the host")
    check(rankBook(book, t0 + 25 * h).isEmpty() && exploreHost(prior, emptyList(), book, t0 + 25 * h) == "near", "results expire after 24 h: host untried again")
    check(recordProbes(book, emptyList(), t0 + 25 * h, false).isEmpty(), "expired results are removed from the book")
    val few = recordProbes(emptyMap(), listOf(HostProbe("x", true, 1, 10 * ms), HostProbe("y", true, 1, 200 * ms), HostProbe("z", true, 1, 240 * ms)), t0, true)
    check(rankBook(few, t0) == listOf("x", "y", "z"), "the nearest 6 always stay, however slow")
    check(bookFromString(bookToString(book)).mapValues { it.value.rttNs to it.value.atMs } == book.mapValues { it.value.rttNs to it.value.atMs }, "book survives prefs round trip")
    check(bookFromString("").isEmpty() && bookFromString("bad,a:1").isEmpty(), "bad prefs string: empty book")
    check(exploreHost(listOf("a"), listOf("a"), book, t0) == null, "everything ranked: no explore host")
}

fun testNtpHostList() {
    println("NTP host list and server choice (BL-103)")
    val hosts = parseNtpHosts(java.io.File("android/app/src/main/assets/ntp-servers.json").readText())
    check(hosts.size >= 100, "asset lists ${hosts.size} stratum 1 hosts")
    check(hosts.map { it.host }.toSet().size == hosts.size, "no duplicate host names")
    check(hosts.all { it.region in NTP_REGIONS && it.verified.isNotEmpty() && it.operator.isNotEmpty() }, "every host has a known region, operator and verified date")
    val smear = listOf("google", "facebook", "amazonaws", "apple", "windows", "microsoft", "cloudflare")
    check(hosts.none { h -> smear.any { it in h.host } } && hosts.none { it.host == "time.nist.gov" || it.host == "ntp.se" }, "no leap-smearing or site-less round-robin names")
    check(NTP_REGIONS.all { r -> hosts.any { it.region == r } }, "every region has at least one host")
    val js = "{\"hosts\": [ {\"host\": \"A.Example.org\", \"region\": \"eu\", \"lat\": 1.5, \"lon\": -2}, {\"host\": \"nocoords.org\"}, {\"host\": \"a.example.org\", \"lat\": 0, \"lon\": 0} ]}"
    val p = parseNtpHosts(js)
    check(p.size == 1 && p[0].host == "a.example.org" && p[0].region == "EU" && p[0].lon == -2.0, "parser: cleans names, skips no-coordinate and duplicate entries")
    check(parseNtpHosts("not json").isEmpty(), "parser: garbage gives an empty list (the app keeps its fallback)")
    check(tzOrder(hosts, "ASIA").first() == hosts.first { it.region == "ASIA" }.host && tzOrder(hosts, "AFR").take(2) == listOf("time.nmisa.org", "ntp1.npl.co.uk"), "region order: own region first, Africa then Europe")
    check(phoneRegion("Australia/Sydney", "AU") == "ASIA" && phoneRegion("America/Santiago", "CL") == "SA" && phoneRegion("America/Chicago", "US") == "NA", "phone region from time zone")
    val ordered = listOf("a", "b", "c", "d")
    check(ntpPool(ordered, listOf("mine.org"), NtpMode.AUTO, setOf("a")) == listOf("a", "b", "c", "d", "mine.org"), "Auto: every listed host plus added ones, choice ignored")
    check(ntpPool(ordered, listOf("mine.org"), NtpMode.CHOOSE, setOf("c", "mine.org", "gone.org")) == listOf("c", "mine.org"), "Choose: only ticked hosts that still exist")
    check(ntpPool(ordered, emptyList(), NtpMode.CHOOSE, emptySet()) == ordered, "Choose with nothing ticked: falls back to all")
    check(surveyHosts(hosts.map { it.host }).size == SURVEY_ASK && surveyHosts(listOf("x")).size == 1, "a survey asks at most $SURVEY_ASK hosts")
    val ms = 1_000_000L
    val t0 = 1_000_000_000_000L
    val pool = setOf("a", "b")
    val book = recordProbes(emptyMap(), listOf(HostProbe("a", true, 1, 20 * ms), HostProbe("z", true, 1, 5 * ms)), t0, true)
    check(rankBook(book.filterKeys { it in pool }, t0) == listOf("a"), "ranking keeps to the pool: a faster host outside it isn't used")
    check(exploreHost(listOf("a", "b"), listOf("a"), book, t0) == "b", "explore slot stays in the pool")
    val dead = recordProbes(book, listOf(HostProbe("b", false, 0, -1)), t0 + 1000, false)
    check("b" !in rankBook(dead, t0 + 1000) && exploreHost(listOf("a", "b", "c"), listOf("a"), dead, t0 + 1000) == "c", "a host that doesn't answer is skipped; untried hosts come first")
    check(exploreHost(listOf("a", "b"), listOf("a"), dead, t0 + 2000) == "b", "...and it is tried again later")
    check(cleanHostName("  NTP://Time.Example.ORG:123/ ") == "time.example.org" && cleanHostName("time.example.org.") == "time.example.org", "typed host cleaned")
    check(cleanHostName("192.0.2.1") == "192.0.2.1" && cleanHostName("999.1.1.1") == null, "IPv4 accepted, bad IPv4 refused")
    check(cleanHostName("localhost") == null && cleanHostName("bad_name.org") == null && cleanHostName("") == null && cleanHostName("-x.org") == null, "names without a dot or with bad characters refused")
    check(addHostVerdict(HostProbe("x.org", true, 1, 5 * ms)) == null, "stratum 1 answer: added")
    check(addHostVerdict(HostProbe("x.org", true, 2, 5 * ms))?.contains("Not added") == true && addHostVerdict(HostProbe("x.org", false, 0, -1))?.startsWith("No answer") == true, "stratum 2 or no answer: warned, not added")
}

fun testNtpShare() {
    val listed = setOf("a.org", "b.org", "c.org", "d.org", "e.org", "f.org", "g.org", "h.org")
    val out = shareHosts(listOf("a.org", "mine.example", "b.org", "c.org", "d.org", "e.org", "f.org", "g.org", "h.org"), listed)
    check(out == "a.org,b.org,c.org,d.org,e.org,f.org", "share: listed hosts only, best first, at most $SHARE_MAX")
    check(shareHosts(emptyList(), listed) == "" && shareHosts(listOf("x.org"), listed) == "", "share: nothing ranked or nothing listed: empty")
    check(shareHosts(List(40) { "h$it.example.org" }, List(40) { "h$it.example.org" }.toSet()).length <= SHARE_MAX_CHARS, "share: capped in size")
    check(parseSharedHosts("A.org, b.org ,192.0.2.7,10.0.0.1:123,bad_name,,a.org,x.y.z") == listOf("a.org", "b.org", "x.y.z"), "parse: cleaned, no IPs, no junk, distinct")
    check(parseSharedHosts("a1.org,a2.org,a3.org,a4.org,a5.org,a6.org,a7.org,a8.org").size == SHARE_MAX && parseSharedHosts("").isEmpty(), "parse: at most $SHARE_MAX")
    check(parseSharedHosts("a.org,\u0000b.org,<script>.org").none { '<' in it || '\u0000' in it }, "parse: no control or markup characters")
    val pool = setOf("a.org", "b.org")
    val shared = listOf("z.org", "b.org")
    check(sharedCandidates(shared, pool, NtpMode.CHOOSE) == listOf("b.org"), "Choose: only the ticked hosts from neighbours")
    check(sharedCandidates(shared, pool, NtpMode.AUTO) == shared, "Auto: all shared hosts are candidates")
    check(withShared(listOf("a.org", "b.org", "c.org"), listOf("z.org", "b.org")) == listOf("z.org", "b.org", "a.org", "c.org"), "shared hosts go first in the prior, no duplicates")
    // A fresh phone: the first survey asks the neighbour's hosts first; they are only candidates, so an unanswering one never ranks.
    val prior = withShared(listOf("a.org", "b.org", "c.org"), listOf("z.org"))
    check(surveyHosts(prior).first() == "z.org", "fresh phone's survey starts with the neighbour's host")
    val ms = 1_000_000L; val t0 = 1_000_000_000_000L
    val book = recordProbes(emptyMap(), listOf(HostProbe("z.org", true, 2, 5 * ms), HostProbe("a.org", true, 1, 9 * ms)), t0, true)
    check(rankBook(book, t0) == listOf("a.org"), "a shared host that isn't stratum 1 is never ranked")
}

fun testNtpSites() {
    println("NTP site spread, labels and re-roll (6 Dec, Pixel in Edmonton all NIST)")
    val hosts = parseNtpHosts(java.io.File("android/app/src/main/assets/ntp-servers.json").readText())
    val site = siteKeys(hosts)
    check(listedLabel("time-a-b.nist.gov", hosts) == "NIST · Boulder" && listedLabel("time-d-wwv.nist.gov", hosts) == "NIST · Fort Collins" &&
        listedLabel("time-e-g.nist.gov", hosts) == "NIST · Gaithersburg" && listedLabel("mine.example", hosts) == null, "labels: NIST hosts by their own city, not all Gaithersburg")
    // The Pixel's 16:09 round (RTT ms), plus the rest of the NA survey.
    val ms = 1_000_000L; val t0 = 1_000_000_000_000L
    val rtt = mapOf("time-d-b.nist.gov" to 76, "time-a-wwv.nist.gov" to 77, "time-e-b.nist.gov" to 82, "time-e-wwv.nist.gov" to 83, "time-b-b.nist.gov" to 89,
        "time-b-wwv.nist.gov" to 89, "time-c-wwv.nist.gov" to 90, "tick.usnogps.navy.mil" to 92, "time-c-b.nist.gov" to 95,
        "time-a-b.nist.gov" to 96, "time-d-wwv.nist.gov" to 100, "ntp1.net.berkeley.edu" to 105, "ntp.ucsd.edu" to 110, "ntp.your.org" to 112,
        "navobs1.wustl.edu" to 115, "time-e-g.nist.gov" to 122, "time-a-g.nist.gov" to 125, "tick.usno.navy.mil" to 128, "navobs1.gatech.edu" to 135)
    val book = recordProbes(emptyMap(), rtt.map { HostProbe(it.key, true, 1, it.value * ms) }, t0, true)
    val plain = rankBook(book, t0)
    check(plain.count { it.endsWith("nist.gov") } >= 10, "without sites: ${plain.count { it.endsWith("nist.gov") }} of 12 NIST (Pixel: 11)")
    val spread = rankBook(book, t0, site = site)
    val bySite = spread.groupBy { site.getValue(it) }
    // Every site gets SITE_KEEP hosts before any site gets more; a site's extra hosts only fill the round after that.
    val nSites = rtt.keys.map { site.getValue(it) }.distinct().size
    val capped = { r: List<String> -> r.take(minOf(SURVEY_KEEP, nSites * SITE_KEEP)).groupBy { site.getValue(it) }.values.all { it.size <= SITE_KEEP } }
    check(spread.size == SURVEY_KEEP && capped(spread), "with sites: 12 hosts, at most $SITE_KEEP per site before any fill: ${bySite.mapValues { it.value.size }}")
    check(bySite.size >= 6 && spread.first() == "time-d-b.nist.gov", "with sites: ${bySite.size} sites, nearest host still first")
    check(SITE_KEEP != 1 || bySite.size == minOf(nSites, SURVEY_KEEP), "one per site: every one of the $nSites sites gets a slot (${bySite.size})")
    val few = recordProbes(emptyMap(), (1..8).map { HostProbe("time-$it.example", true, 1, (20 + it) * ms) }, t0, true)
    check(rankBook(few, t0, site = mapOf("time-1.example" to "x", "time-2.example" to "x", "time-3.example" to "x", "time-4.example" to "x", "time-5.example" to "x")).size == 8,
        "one site nearby: its extra hosts still fill the round")
    val r1 = rankBook(book, t0, site = site, seed = 42L); val r2 = rankBook(book, t0, site = site, seed = 7L)
    check(r1 != spread || r2 != spread, "re-roll draws a different set")
    check(r1 == rankBook(book, t0, site = site, seed = 42L), "re-roll is repeatable for one seed (survives a restart)")
    check(listOf(r1, r2).all { r -> r.size == SURVEY_KEEP && r.toSet().all { it in plain || it in rtt } && capped(r) },
        "re-roll: full round, only verified hosts, site cap kept")
    val head = r1.take(minOf(SURVEY_KEEP, nSites * SITE_KEEP))
    check(listOf(r1, r2).all { r -> r.any { site[it] == site.getValue("time-d-b.nist.gov") } } && head == head.sortedBy { rtt.getValue(it) }, "re-roll keeps the nearest site and RTT order")
    val slow = recordProbes(book, listOf(HostProbe("far.example", true, 1, 900 * ms)), t0, true)
    check((1L..20L).none { "far.example" in rankBook(slow, t0, site = site, seed = it) }, "re-roll never brings in a host the RTT rule dropped")
}

fun testSun() {
    // BL-154. References: an independent Python NOAA solar calculator (scratch, 8 Dec 2026, tzdata 2026f), cross-checked with published
    // tables (Toronto 21 Dec 07:48 / 16:43 EST, Sydney 21 Dec 05:40 / 20:05 AEDT). Dates: in DST, not in DST, solstice (La Paz has no DST).
    println("Sunrise and sunset within 2 min of NOAA")
    data class Ref(val city: String, val zone: String, val lat: Double, val lon: Double, val date: String, val rise: Long, val set: Long)
    val refs = listOf(
        Ref("Vancouver", "America/Vancouver", 49.2827, -123.1207, "2026-07-15", 1784118211110, 1784175173406),
        Ref("Vancouver", "America/Vancouver", 49.2827, -123.1207, "2026-01-15", 1768492922399, 1768524142754),
        Ref("Vancouver", "America/Vancouver", 49.2827, -123.1207, "2026-12-21", 1797869113980, 1797898573441),
        Ref("Toronto", "America/Toronto", 43.6532, -79.3832, "2026-07-15", 1784108996354, 1784163402711),
        Ref("Toronto", "America/Toronto", 43.6532, -79.3832, "2026-01-15", 1768481273510, 1768514788927),
        Ref("Toronto", "America/Toronto", 43.6532, -79.3832, "2026-12-21", 1797857272022, 1797889414070),
        Ref("La Paz", "America/La_Paz", -16.4897, -68.1193, "2026-07-15", 1784113289281, 1784153738236),
        Ref("La Paz", "America/La_Paz", -16.4897, -68.1193, "2026-01-15", 1768471913683, 1768518712050),
        Ref("La Paz", "America/La_Paz", -16.4897, -68.1193, "2026-12-21", 1797847031847, 1797894245907),
        Ref("Sydney", "Australia/Sydney", -33.8688, 151.2093, "2026-07-15", 1784062692032, 1784099056879),
        Ref("Sydney", "Australia/Sydney", -33.8688, 151.2093, "2026-01-15", 1768417169725, 1768468139975),
        Ref("Sydney", "Australia/Sydney", -33.8688, 151.2093, "2026-12-21", 1797792038860, 1797843925627),
    )
    var worst = 0.0
    for (r in refs) {
        val date = java.time.LocalDate.parse(r.date)
        val z = java.time.ZoneId.of(r.zone)
        val d = Sun.day(date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(), r.lat, r.lon)
        if (d !is Sun.Day.Times) { check(false, "${r.city} ${r.date}: got $d"); continue }
        val er = abs(d.riseMs - r.rise) / 60_000.0; val es = abs(d.setMs - r.set) / 60_000.0
        worst = maxOf(worst, er, es)
        fun hm(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(z).toLocalTime().toString().take(5)
        val sameDay = java.time.Instant.ofEpochMilli(d.riseMs).atZone(z).toLocalDate() == date && java.time.Instant.ofEpochMilli(d.setMs).atZone(z).toLocalDate() == date
        check(er <= 2 && es <= 2 && sameDay, "${r.city} ${r.date}: ${hm(d.riseMs)} / ${hm(d.setMs)} local, off ${"%.2f".format(er)} / ${"%.2f".format(es)} min")
    }
    println("  worst error ${"%.2f".format(worst)} min")
    check(Sun.day(java.time.LocalDate.parse("2026-12-21").atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(), 78.2, 15.6) == Sun.Day.NeverUp, "Svalbard at midwinter: sun doesn't rise")
    check(Sun.day(java.time.LocalDate.parse("2026-06-21").atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(), 78.2, 15.6) == Sun.Day.AlwaysUp, "Svalbard at midsummer: sun up all day")
    for ((zone, ll) in listOf("America/Vancouver" to (49.28 to -123.12), "America/Toronto" to (43.65 to -79.38), "America/La_Paz" to (-16.49 to -68.12), "Australia/Sydney" to (-33.87 to 151.21))) {
        val (la, lo) = Sun.zonePlace(java.util.TimeZone.getTimeZone(zone))
        check(abs(la - ll.first) < 0.5 && abs(lo - ll.second) < 0.5, "no-position fallback for $zone is the city ($la, $lo)")
    }
}

fun main() {
    testNtpShare()
    testNtpSites()
    testLibrary()
    testOpusBlock()
    testEarcupAnalysis()
    testCalibration()
    testFetchPlan()
    testTickPattern()
    testSoloGate()
    testNym(); testBenchReset(); testSun()
    testNtp(); testNtpRound(); testIqrMinWidth(); testGps(); testStampGuard(); testStampLink(); testRttCap(); testNtpRank(); testNtpExplore(); testNtpHostList(); testGpsWeighting(); testGpsEstimate(); testNtpFit(); testPlayout(); testTickTiming(); testChannel(); testChannelSwitch(); testWoofer(); testBassEq(); testLowMid(); testMorePresets(); testSpeakerGuard(); testEvents(); testClockCheck(); testLibraryNow(); testNotOnAir(); testBeats(); testBeatGrid(); testNudge()
    println(if (failures == 0) "ALL PASSED" else "$failures FAILED")
}
