package org.beachsync.proto

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Process
import java.io.File
import java.io.FileWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The speaker test on one phone, for 2 to 8 phones side by side ([Speakers] has the how and the sums). One phone leads: it finds the others
 * on the same Wi-Fi, compares clocks with each all the way through, sends out the timetable, collects what everyone heard and works out the
 * answer. The others join and only ever reply. Its own threads and audio objects, and never while music plays, so it can't touch the timing path.
 */
class SpeakerTest(private val ctx: Context, val lead: Boolean, private val mine: () -> Calibration, private val playing: () -> Boolean) : Thread("speaker-test") {
    enum class Stage { FINDING, CLICKING, WORKING, DONE }

    /** A phone that has joined, as the leader sees it. [timed]: its clock has been compared often enough to start. */
    class Found(val name: String, val ready: SpeakerWire.Ready, val volume: Int, val timed: Boolean)

    // Read by the screen, four times a second.
    @Volatile var stage = Stage.FINDING; private set
    @Volatile var found: List<Found> = emptyList(); private set
    /** The phone that leads, once this one has joined it. */
    @Volatile var leader: String? = null; private set
    @Volatile var names: List<String> = emptyList(); private set
    @Volatile var slot = 0; private set
    @Volatile var runIndex = 0; private set
    /** When the run's first click is due, on System.nanoTime(). */
    @Volatile var firstClick = 0L; private set
    @Volatile var result: GroupResult? = null; private set
    /** Why there's no result: what happened, then what to do. */
    @Volatile var problem: Pair<String, String>? = null; private set

    @Volatile private var stopping = false
    @Volatile private var wanted = false

    /** Start, or go again, with the phones found. */
    fun go() { wanted = true }
    fun cancel() { stopping = true }

    fun ready(): SpeakerWire.Ready = when {
        playing() -> SpeakerWire.Ready.PLAYING
        currentOutput(ctx).external -> SpeakerWire.Ready.HEADPHONES
        volume() == 0 -> SpeakerWire.Ready.SILENT
        else -> SpeakerWire.Ready.YES
    }

    fun volume(): Int = ctx.getSystemService(AudioManager::class.java).let { it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    private lateinit var socket: DatagramSocket
    private lateinit var wifi: PeerTime.Wifi
    private var turn: ClickTurn? = null
    private var monoToBoot = 0L

    override fun run() {
        wifi = PeerTime.wifi(ctx) ?: run { problem = "No Wi-Fi" to "Put all the phones on the same Wi-Fi, then try again."; stage = Stage.DONE; return }
        monoToBoot = monoToBootNs()
        val wm = ctx.getSystemService(WifiManager::class.java)
        // Without this, Android drops the packet that looks for other phones before the app sees it.
        val hear = wm.createMulticastLock("brocast:speaker-test").apply { setReferenceCounted(false) }
        val quick = PeerTime.wifiLock(ctx)
        try {
            hear.acquire(); quick?.acquire()
            socket = DatagramSocket(null).apply { reuseAddress = true; if (lead) broadcast = true; bind(InetSocketAddress(if (lead) 0 else SpeakerWire.PORT)) }
            wifi.net.bindSocket(socket)
            if (lead) try { leading() } finally { stopAll() } else joining()
        } catch (e: Exception) {
            if (!stopping) { problem = "The test stopped" to "The phones lost touch over the Wi-Fi. Check they're all on the same one, then try again."; stage = Stage.DONE }
        } finally {
            turn?.cancel()
            if (::socket.isInitialized) socket.close()
            if (quick?.isHeld == true) quick.release()
            if (hear.isHeld) hear.release()
        }
    }

    private val inBuf = ByteArray(SpeakerWire.MAX_LEN)
    private val inPkt = DatagramPacket(inBuf, inBuf.size)
    private var arrived = 0L

    /** The next good packet from this Wi-Fi, or null at [until]. [arrived] is stamped as it comes in. */
    private fun receive(until: Long): SpeakerWire.Msg? {
        while (!stopping) {
            val left = (until - System.nanoTime()) / 1_000_000
            if (left <= 0) return null
            socket.soTimeout = left.toInt().coerceAtLeast(1)
            inPkt.length = inBuf.size
            try { socket.receive(inPkt) } catch (_: SocketTimeoutException) { return null }
            arrived = System.nanoTime()
            if (!PeerTime.onSubnet(wifi.lp, inPkt.address)) continue
            return SpeakerWire.read(inBuf, inPkt.length) ?: continue
        }
        return null
    }

    private fun send(b: ByteArray, to: InetSocketAddress) { try { socket.send(DatagramPacket(b, b.size, to)) } catch (_: java.io.IOException) { } }   // a lost packet is asked for again

    // ---- Leading ----

    private inner class Peer(val addr: InetSocketAddress) {
        var here: SpeakerWire.Here? = null
        var seen = 0L
        val wifi = ClockPair()
        /** The same comparison through satellite time, when both phones have it. */
        val gps = ClockPair()
        var goOk = -1
        var report: ClickReport? = null
        var gotResult = false
        var left = false
        var startNs = 0L
        fun fresh(now: Long) = !left && now - seen < 3_000_000_000L
    }

    private val session = kotlin.random.Random.nextInt()
    private val peers = LinkedHashMap<InetSocketAddress, Peer>()
    private val pingAt = LongArray(1024)
    private var pingSeq = 0
    private var nextPing = 0L
    private var nextLook = 0L
    private var pingTurn = 0
    private var phonesNow = 2

    /** Keeps the phones talking until [until]: looks for new ones, compares clocks, and takes in whatever arrives. */
    private fun pump(until: Long) {
        while (!stopping) {
            val now = System.nanoTime()
            if (now >= until) return
            if (now >= nextLook) { nextLook = now + 500_000_000L; everyone()?.let { send(SpeakerWire.look(session, Build.MODEL), it) } }
            if (now >= nextPing) {
                nextPing = now + 25_000_000L
                val p = peers.values.filter { it.fresh(now) }
                if (p.isNotEmpty()) {
                    val to = p[pingTurn++ % p.size]
                    val b = SpeakerWire.plain(SpeakerWire.PING, session, ++pingSeq)
                    pingAt[pingSeq and 1023] = System.nanoTime()
                    send(b, to.addr)
                }
            }
            val m = receive(minOf(until, nextPing, nextLook)) ?: continue
            if (m.session != session) continue
            val from = inPkt.socketAddress as InetSocketAddress
            if (m.type == SpeakerWire.HERE) {
                val h = SpeakerWire.asHere(m) ?: continue
                val p = peers[from] ?: if (peers.size < 32) Peer(from).also { peers[from] = it } else continue
                p.here = h; p.seen = arrived; p.left = false
                continue
            }
            val p = peers[from] ?: continue
            when (m.type) {
                SpeakerWire.PONG -> {
                    val a = SpeakerWire.asPong(m) ?: continue
                    if (pingSeq - m.seq !in 0..1000) continue
                    val t1 = pingAt[m.seq and 1023]
                    p.wifi.add(t1, a.t2, a.t3, arrived)
                    p.seen = arrived
                    val mine = FlowTime.gps
                    if (mine != null && a.errNs > 0) {   // NaN without a satellite fit
                        val boot = arrived + monoToBoot
                        p.gps.known(arrived, ((mine.utcAt(boot) - arrived) - (a.utc - a.t3)).toDouble(), mine.errAt(boot) + a.errNs)
                    }
                }
                SpeakerWire.GO_OK -> p.goOk = m.seq
                SpeakerWire.REPORT -> if (p.report == null && m.seq == runIndex) p.report = SpeakerWire.asReport(m, phonesNow)
                SpeakerWire.RESULT_OK -> p.gotResult = true
                SpeakerWire.STOP -> p.left = true
            }
        }
    }

    /** This Wi-Fi's everyone address. */
    private fun everyone(): InetSocketAddress? {
        val la = wifi.lp.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
        val a = la.address.address
        val host = if (la.prefixLength >= 32) 0 else (-1 ushr la.prefixLength)
        for (i in 0..3) a[i] = (a[i].toInt() or (host ushr (24 - 8 * i))).toByte()
        return InetSocketAddress(InetAddress.getByAddress(a), SpeakerWire.PORT)
    }

    /** The others go back to waiting, and can join again at once. */
    private fun stopAll() = repeat(3) { peers.values.forEach { send(SpeakerWire.plain(SpeakerWire.STOP, session), it.addr) } }

    private fun leading() {
        while (!stopping) {
            pump(System.nanoTime() + 100_000_000L)
            val now = System.nanoTime()
            found = peers.values.filter { it.fresh(now) }.mapNotNull { p -> p.here?.let { Found(it.name, it.ready, it.volume, p.wifi.count >= 20) } }
            if (!wanted) continue
            wanted = false
            result = null; problem = null
            test()
            if (problem != null) stopAll()
            if (!stopping) stage = Stage.DONE
        }
    }

    private fun test() {
        val begin = System.nanoTime()
        val team = peers.values.filter { it.fresh(begin) && it.here?.ready == SpeakerWire.Ready.YES && it.wifi.count >= 20 }.take(Speakers.MAX_PHONES - 1)
        if (ready() != SpeakerWire.Ready.YES || team.isEmpty()) { problem = "The phones aren't ready" to "Check each one has joined, with its volume up and nothing playing."; return }
        val n = team.size + 1
        val phones = listOf(GroupPhone(Build.MODEL, mine())) + team.map { GroupPhone(it.here!!.name, it.here!!.now) }
        phonesNow = n; names = phones.map { it.name }; slot = 0
        val runs = ArrayList<GroupRun>()
        var levels = FloatArray(n)
        var loose = 0.0
        for (r in 0 until Speakers.RUNS) {
            runIndex = r
            val t0 = System.nanoTime()
            val start = t0 + (Speakers.LEAD_MS * 1e6).toLong()
            for (p in team) {
                val c = p.wifi.fit(t0 - 6_000_000_000L, t0) ?: run { problem = "Lost touch with ${p.here!!.name}" to "Check it's still on the same Wi-Fi with the test open, then try again."; return }
                p.startNs = start + c.offset(start).roundToLong()
                p.goOk = -1; p.report = null
            }
            firstClick = start
            stage = Stage.CLICKING
            val own = ClickTurn(ctx, start, 0, n).also { turn = it; it.start() }
            while (!stopping && team.any { it.goOk != r }) {
                if (System.nanoTime() > t0 + 1_200_000_000L) {
                    own.cancel()
                    problem = "${team.first { it.goOk != r }.here!!.name} didn't answer" to "Check it's still on the same Wi-Fi with the test open, then try again."
                    return
                }
                for (i in team.indices) if (team[i].goOk != r) send(SpeakerWire.go(session, SpeakerWire.Go(r, i + 1, n, team[i].startNs, names)), team[i].addr)
                pump(System.nanoTime() + 100_000_000L)
            }
            val end = start + ((Speakers.runMs(n) - Speakers.LEAD_MS) * 1e6).toLong()
            pump(end)
            if (stopping) return
            stage = Stage.WORKING
            val late = System.nanoTime() + 15_000_000_000L
            while (!stopping && System.nanoTime() < late && (own.report == null || team.any { it.report == null && it.fresh(System.nanoTime()) })) {
                team.forEach { if (it.report == null) send(SpeakerWire.plain(SpeakerWire.GET, session, r), it.addr) }
                pump(System.nanoTime() + 150_000_000L)
            }
            if (stopping) return
            // Each phone's timetable against this one's, through whichever comparison is tighter: the Wi-Fi's or the satellites'.
            val clock = DoubleArray(n)
            val apart = DoubleArray(n) { Double.NaN }
            val shift = ArrayList<DoubleArray>().apply { add(DoubleArray(Speakers.ROUNDS)) }
            val reports = arrayListOf(own.report)
            team.forEachIndexed { i, p ->
                val w = p.wifi.fit(t0, end)
                val g = p.gps.fit(t0, end)
                if (w != null && g != null) apart[i + 1] = (g.offset(start) - w.offset(start)) / 1e6
                val c = listOfNotNull(w, g).minByOrNull { it.plusMinusMs }
                clock[i + 1] = c?.plusMinusMs ?: Double.NaN
                val usable = c != null && c.plusMinusMs <= Speakers.MAX_CLOCK_MS
                if (!usable) loose = maxOf(loose, c?.plusMinusMs ?: 0.0)
                reports.add(p.report.takeIf { usable })
                shift.add(DoubleArray(Speakers.ROUNDS) { k ->
                    if (c == null) Double.NaN else { val t = start + (Speakers.dueMs(i + 1, k, n) * 1e6).toLong(); ((p.startNs - start) - c.offset(t)) / 1e6 }
                })
            }
            levels = FloatArray(n) { maxOf(levels[it], reports[it]?.level ?: 0f) }
            val solved = solveGroup(reports, shift, clock)
            runs.add(solved)
            log(r, phones, solved, clock, apart, reports)
            if (r == Speakers.RUNS - 2 && groupResult(phones, runs) == null && runs.all { x -> x.laterMs.count { !it.isNaN() } < 2 }) break   // two silent runs: a third can't save it
        }
        val got = groupResult(phones, runs)
        if (got == null) {
            problem = if (loose > 0) "The Wi-Fi is too slow just now" to "The phones could only compare clocks to about ±${loose.toInt()} ms. Move nearer the router, then try again."
            else "Clicks not heard" to ((0 until n).firstOrNull { levels[it] < Earcup.QUIET }?.let { "${phones[it].name}: turn its volume up. Then put the phones closer together." } ?: "Put the phones closer together, somewhere quieter, with the volume up.")
            return
        }
        result = got
        val until = System.nanoTime() + 2_500_000_000L
        team.forEach { it.gotResult = false }
        while (!stopping && System.nanoTime() < until && team.any { !it.gotResult && it.fresh(System.nanoTime()) }) {
            team.forEachIndexed { i, p -> if (!p.gotResult) send(SpeakerWire.result(session, i + 1, got), p.addr) }
            pump(System.nanoTime() + 100_000_000L)
        }
    }

    // ---- Joining ----

    private fun joining() {
        var boss: InetSocketAddress? = null
        var theirs = 0
        var bossSeen = 0L
        var started = 0L
        var runNow = -1
        while (!stopping) {
            val m = receive(System.nanoTime() + 200_000_000L)
            val now = System.nanoTime()
            if (stage == Stage.CLICKING && turn?.report != null) stage = Stage.WORKING
            if (boss != null && now - bossSeen > 6_000_000_000L) {
                boss = null; leader = null; turn?.cancel()
                if (stage != Stage.DONE) stage = Stage.FINDING
            }
            if (m == null) continue
            val from = inPkt.socketAddress as InetSocketAddress
            if (m.type == SpeakerWire.LOOK) {
                if (boss != null && boss != from) continue   // already with another phone
                val who = SpeakerWire.asLook(m) ?: continue
                boss = from; theirs = m.session; leader = who; bossSeen = now
                send(SpeakerWire.here(theirs, SpeakerWire.Here(Build.MODEL, if (stage == Stage.CLICKING) SpeakerWire.Ready.BUSY else ready(), volume(), mine())), from)
                continue
            }
            if (from != boss || m.session != theirs) continue
            bossSeen = now
            when (m.type) {
                SpeakerWire.PING -> {
                    val at = arrived
                    val gps = FlowTime.gps
                    val t3 = System.nanoTime()
                    val boot = t3 + monoToBoot
                    send(SpeakerWire.pong(theirs, m.seq, at, t3, gps?.utcAt(boot) ?: 0L, gps?.errAt(boot) ?: Double.NaN), from)
                }
                SpeakerWire.GO -> {
                    val g = SpeakerWire.asGo(m) ?: continue
                    if (g.startNs != started) {
                        if (g.startNs - now !in 1_500_000_000L..6_000_000_000L || ready() != SpeakerWire.Ready.YES) continue
                        turn?.cancel()
                        started = g.startNs; runNow = g.run
                        result = null; problem = null
                        names = g.names; slot = g.slot; runIndex = g.run; firstClick = g.startNs
                        turn = ClickTurn(ctx, g.startNs, g.slot, g.phones).also { it.start() }
                        stage = Stage.CLICKING
                    }
                    send(SpeakerWire.plain(SpeakerWire.GO_OK, theirs, g.run), from)
                }
                SpeakerWire.GET -> send(SpeakerWire.report(theirs, m.seq, turn?.report.takeIf { m.seq == runNow }), from)
                SpeakerWire.RESULT -> {
                    val (you, r) = SpeakerWire.asResult(m) ?: continue
                    slot = you; result = r; stage = Stage.DONE
                    send(SpeakerWire.plain(SpeakerWire.RESULT_OK, theirs), from)
                }
                SpeakerWire.STOP -> { turn?.cancel(); boss = null; leader = null; if (stage != Stage.DONE) stage = Stage.FINDING }
            }
        }
        boss?.let { b -> repeat(3) { send(SpeakerWire.plain(SpeakerWire.STOP, theirs), b) } }
    }

    /** One row for each phone in each run, on the phone that led. */
    private fun log(r: Int, phones: List<GroupPhone>, g: GroupRun, clock: DoubleArray, apart: DoubleArray, reports: List<ClickReport?>) = runCatching {
        val f = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "speaker-test.csv")
        val fresh = !f.exists()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.UK).format(Date())
        FileWriter(f, true).use { w ->
            if (fresh) w.write("time,run,phone,model,later_ms,plus_minus_ms,clock_ms,gps_minus_wifi_ms,level,heard_by_slot\n")
            phones.forEachIndexed { i, p ->
                val heard = reports[i]?.heardMs?.joinToString("/") { row -> row.count { !it.isNaN() }.toString() } ?: "none"
                w.write("%s,%d,%d,%s,%.3f,%.3f,%.3f,%.3f,%.3f,%s\n".format(Locale.ROOT, time, r + 1, i + 1, p.name.replace(',', ' '), g.laterMs[i], g.plusMinusMs[i], clock[i], apart[i], reports[i]?.level ?: 0f, heard))
            }
        }
    }
}

/**
 * One phone's part in one run: its clicks at their places in the timetable, and its mic open for everyone's. The clicks are timed from the
 * output time stamp, as playback is, and each one's true time is read back afterwards. [report] is set at the end, whatever happened.
 */
class ClickTurn(private val ctx: Context, private val startNs: Long, private val slot: Int, private val phones: Int) : Thread("speaker-clicks") {
    @Volatile var report: ClickReport? = null; private set
    @Volatile private var cancelled = false
    @Volatile private var recording = true
    @Volatile private var filled = 0

    fun cancel() { cancelled = true }

    override fun run() { report = try { clicks() } catch (_: Exception) { null } ?: ClickReport(DoubleArray(Speakers.ROUNDS) { Double.NaN }, Array(phones) { DoubleArray(Speakers.ROUNDS) { Double.NaN } }, 0f) }

    private fun due(s: Int, round: Int) = startNs + (Speakers.dueMs(s, round, phones) * 1e6).toLong()

    @SuppressLint("MissingPermission")     // MainActivity asks before starting the test
    private fun clicks(): ClickReport? {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val am = ctx.getSystemService(AudioManager::class.java)
        val speaker = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: return null
        val mic = am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC } ?: return null
        val endNs = startNs + ((Speakers.runMs(phones) - Speakers.LEAD_MS) * 1e6).toLong()
        val samples = FloatArray((((endNs - System.nanoTime()) / 1e9 + 1.0).coerceIn(1.0, 60.0) * Speakers.RATE).toInt())
        val rec = micRecorder(am, mic).first
        val track = try { clickTrack() } catch (e: Exception) { rec.release(); throw e }
        val reader = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val chunk = ShortArray(960)
            rec.startRecording()
            while (recording) {
                val n = rec.read(chunk, 0, chunk.size)
                if (n <= 0) continue
                val at = filled
                val take = minOf(n, samples.size - at)
                for (i in 0 until take) samples[at + i] = chunk[i] / 32768f
                filled = at + take
            }
        }, "speaker-mic")
        reader.start()
        val click = Earcup.click()
        val starts = LongArray(Speakers.ROUNDS)
        val stampFrame = LongArray(8192)
        val stampOff = DoubleArray(8192)
        var stamps = 0
        val rs = AudioTimestamp()
        var micStamped = false
        try {
            track.preferredDevice = speaker
            track.play()
            val ts = AudioTimestamp()
            val buf = FloatArray(960)
            var frame = 0L
            var placed = false
            while (!cancelled) {
                java.util.Arrays.fill(buf, 0f)
                if (placed) for (s in starts) for (i in 0 until 480) {
                    val at = frame + i - s
                    if (at >= 0 && at < click.size) { val v = click[at.toInt()] * 0.8f; buf[2 * i] = v; buf[2 * i + 1] = v }
                }
                if (track.write(buf, 0, 960, AudioTrack.WRITE_BLOCKING) < 0) return null
                frame += 480
                if (stamps < stampFrame.size && track.getTimestamp(ts) && ts.framePosition > 0 && (stamps == 0 || ts.framePosition != stampFrame[stamps - 1])) {
                    stampFrame[stamps] = ts.framePosition
                    stampOff[stamps++] = ts.nanoTime - ts.framePosition * 1e9 / Speakers.RATE
                }
                val now = System.nanoTime()
                if (!placed && now > startNs - 800_000_000L) {
                    if (stamps < 5 || track.routedDevice?.id != speaker.id) return null
                    val off = stampOff.copyOfRange(maxOf(0, stamps - 9), stamps).sortedArray().let { it[it.size / 2] }
                    for (r in starts.indices) starts[r] = ((due(slot, r) - off) * Speakers.RATE / 1e9).roundToLong()
                    if (starts[0] <= frame) return null
                    placed = true
                }
                if (!micStamped && now > startNs) micStamped = rec.getTimestamp(rs, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                if (now > endNs) break
            }
        } finally {
            recording = false
            track.pause(); track.flush(); track.release()
            reader.join(500)
            rec.stop(); rec.release()
        }
        if (cancelled || !micStamped) return null
        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
        // When each click really left, from the stamps in the second either side of it.
        val emit = DoubleArray(Speakers.ROUNDS) { r ->
            val near = (0 until stamps).filter { abs(stampFrame[it] - starts[r]) < Speakers.RATE }.map { stampOff[it] }.sorted()
            if (near.isEmpty()) Double.NaN else (near[near.size / 2] + starts[r] * 1e9 / Speakers.RATE - due(slot, r)) / 1e6
        }
        val got = filled
        val heard = Array(phones) { s -> DoubleArray(Speakers.ROUNDS) { r ->
            if (cancelled) return null
            findClick(samples, got, rs.framePosition + ((due(s, r) - rs.nanoTime) * (Speakers.RATE / 1e9)).roundToLong(), click)
        } }
        var level = 0f
        for (i in (rs.framePosition - Speakers.RATE).coerceIn(0, got.toLong()).toInt() until got) level = maxOf(level, abs(samples[i]))
        return ClickReport(emit, heard, level)
    }
}
