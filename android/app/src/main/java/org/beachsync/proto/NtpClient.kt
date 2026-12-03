package org.beachsync.proto

import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.SecureRandom
import kotlin.math.roundToLong

/**
 * NTP in rounds (user, 25 Nov). Each round asks the nearest public stratum 1 servers, 150 ms apart and never one server more
 * than once per 4 s; keeps each server's lowest-delay answer of its last few (NTP's clock filter); then (decideRound, NtpRound.kt)
 * Marzullo-intersects them to drop falsetickers, rejects survivors outside the IQR fences and averages the rest into one sample
 * for the NtpFitter and GPS comparison. Each round is published whole as [lastSnapshot].
 * The first round runs at once; a short burst of rounds follows so the fit can measure drift; then one round every
 * [NtpSettings.intervalMin] minutes. With Test features on, every answer and round goes to logcat under [TAG].
 */
class NtpClient(private val log: CsvLog?) : Thread("ntp") {
    @Volatile var running = true
    @Volatile var host = ""
    @Volatile var stratum = 0
    @Volatile var refId = ""
    @Volatile var rttMs = Double.NaN
    @Volatile var boundMs = Double.NaN
    @Volatile var minusGpsUs = Double.NaN
    @Volatile var samples = 0
    /** The last good round: wall time (for display), boot time in ms, servers used. Read by the screens only. */
    @Volatile var lastRoundWallMs = 0L
    @Volatile var lastRoundBootMs = 0L
    @Volatile var lastUsed = 0
    @Volatile private var roundNowFlag = false
    /** The last few rounds, newest last: (wall ms, servers used, of how many asked, ± ms). */
    val rounds: List<List<Double>> get() = synchronized(roundList) { roundList.toList() }
    private val roundList = ArrayList<List<Double>>()

    /** "Round now": the wait loop sees it within a second. */
    fun roundNow() { roundNowFlag = true }

    /** Only-when-needed mode: satellites aren't in charge and the ± is past 5 ms, or the phone clock jumped. Never on the audio thread. */
    private fun needed(jumped: Boolean): Boolean {
        val n = FlowTime.ntp
        val sinceMs = SystemClock.elapsedRealtime() - lastRoundBootMs
        return jumped || (sinceMs > 60_000L && FlowTime.chosen != Source.GPS && (n == null || n.errAt(SystemClock.elapsedRealtimeNanos()) > 5e6))
    }
    @Volatile var lastError: String? = null
    /** The last good round, whole, for the event log. Replaced, never changed. */
    @Volatile var lastRound: NtpRoundInfo? = null
    /** The last good round server by server, for the clock explainer sheet. Replaced, never changed. */
    @Volatile var lastSnapshot: NtpRoundSnapshot? = null
    private val fitter = NtpFitter(FIT_KEEP_NS)
    private val rnd = SecureRandom()
    private val candidates = NtpServers.candidates()
    private val history = HashMap<String, ArrayDeque<Answer>>()
    private val lastAsked = HashMap<String, Long>()

    class Answer(val host: String, val mid: Long, val off: Long, val rtt: Long, val bound: Double, val stratum: Int, val refId: String)

    override fun run() {
        var round = 0
        var fails = 0
        while (running) {
            val ok = try { doRound() } catch (e: Exception) { lastError = e.message ?: e.javaClass.simpleName; false }
            if (ok) { lastError = null; fails = 0; round++ } else fails++
            FlowTime.ntpFails = fails
            FlowTime.ntpStaleAfterNs = FlowTime.ntpStaleAfter(NtpSettings.intervalMin)
            val gap = when {
                !ok -> minOf(16_000L, 4_000L shl (fails - 1).coerceAtMost(2))          // no answer yet: 4, 8, then 16 s
                round < BURST_ROUNDS -> minOf(BURST_GAP_MS, NtpSettings.intervalMin.takeIf { it > 0 }?.times(60_000L) ?: BURST_GAP_MS)
                NtpSettings.intervalMin == NtpSettings.ONLY_WHEN_NEEDED -> Long.MAX_VALUE / 4
                else -> NtpSettings.intervalMin * 60_000L
            }
            val until = SystemClock.elapsedRealtime() + gap
            var skew = System.currentTimeMillis() - SystemClock.elapsedRealtime()
            roundNowFlag = false
            var netWas = FlowTime.netUp
            while (running && SystemClock.elapsedRealtime() < until) {
                val now = System.currentTimeMillis() - SystemClock.elapsedRealtime()
                val jumped = kotlin.math.abs(now - skew) > 1_000L
                skew = now
                val netBack = !netWas && FlowTime.netUp   // the network came back: ask now rather than wait out the interval
                netWas = FlowTime.netUp
                if (roundNowFlag || netBack || (ok && NtpSettings.intervalMin == NtpSettings.ONLY_WHEN_NEEDED && needed(jumped))) break
                try { sleep(minOf(1_000L, (until - SystemClock.elapsedRealtime()).coerceAtLeast(1L))) } catch (_: InterruptedException) { }
            }
        }
    }

    /** The servers for this round: those that have answered, nearest first, topped up from the regional list. */
    private fun pick(): List<String> {
        val measured = history.entries.filter { it.value.isNotEmpty() }
            .sortedBy { e -> e.value.minOf { it.rtt } }.map { it.key }.take(TARGET)
        val want = if (measured.size < MIN_MEASURED) PROBE else TARGET + 2
        return (measured + candidates.filter { it !in measured }).take(want)
    }

    private fun doRound(): Boolean {
        val servers = pick()
        val found = java.util.Collections.synchronizedList(ArrayList<Answer>())
        val threads = servers.mapIndexed { i, h ->
            Thread({
                try { sleep(i * SPACING_MS) } catch (_: InterruptedException) { return@Thread }
                val since = SystemClock.elapsedRealtime() - (synchronized(lastAsked) { lastAsked[h] } ?: -MIN_GAP_MS)
                if (since < MIN_GAP_MS) { try { sleep(MIN_GAP_MS - since) } catch (_: InterruptedException) { return@Thread } }
                synchronized(lastAsked) { lastAsked[h] = SystemClock.elapsedRealtime() }
                try { found.add(query(h)) } catch (e: Exception) {
                    if (NtpSettings.verbose) Log.i(TAG, "$h no answer: ${e.message ?: e.javaClass.simpleName}")
                    if (found.isEmpty() && i == servers.size - 1) lastError = "$h: ${e.message ?: e.javaClass.simpleName}"
                }
            }, "ntp-$h").also { it.start() }
        }
        val deadline = SystemClock.elapsedRealtime() + servers.size * SPACING_MS + 8_000L
        for (t in threads) t.join((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
        val fresh = synchronized(found) { found.toList() }
        // No server answered this round (offline): it failed. Before 2 Dec the clock filter below re-used answers up to 20 min old, so an
        // offline round still "succeeded" and NTP stayed in charge, live, with nothing new.
        if (fresh.isEmpty()) { if (lastError == null) lastError = "no answers this round"; return false }
        for (a in fresh) {
            val d = history.getOrPut(a.host) { ArrayDeque() }
            d.addLast(a); while (d.size > FILTER) d.removeFirst()
        }
        val now = SystemClock.elapsedRealtimeNanos()
        // The clock filter: each server's lowest-delay answer of its last few, not older than MAX_AGE.
        val best = history.values.mapNotNull { d -> d.filter { now - it.mid < MAX_AGE_NS }.minByOrNull { it.rtt } }
        if (best.isEmpty()) { if (lastError == null) lastError = "no stratum 1 answers"; return false }
        val bootRef = best.minOf { it.mid }
        val base = best[0].off
        val inputs = best.map { RoundAnswer((it.mid - bootRef) / 1e9, (it.off - base) / 1e9, it.bound / 1e9) }
        val res = decideRound(inputs) ?: return false
        val mid = bootRef + (res.sample.t * 1e9).roundToLong()
        val off = base + (res.sample.off * 1e9).roundToLong()
        val bound = res.sample.bound * 1e9
        val prev = FlowTime.ntp
        val residual = if (prev != null) (off - (prev.utcAt(mid) - mid)).toDouble() else Double.NaN
        FlowTime.ntp = fitter.add(NtpFitter.Sample(mid, off, bound))
        val g = FlowTime.gps
        minusGpsUs = if (g != null) (off - (g.utcAt(mid) - mid)) / 1e3 else Double.NaN
        val kept = best.filterIndexed { i, _ -> res.fate[i] == NtpFate.KEPT }.ifEmpty { best }
        val nearest = kept.minBy { it.rtt }
        host = nearest.host; stratum = nearest.stratum; refId = nearest.refId
        rttMs = nearest.rtt / 1e6; boundMs = bound / 1e6; samples++
        lastRound = NtpRoundInfo(samples, servers.size, fresh.size, res.used, res.of, res.method, bound, residual,
            (best.maxOf { it.off } - best.minOf { it.off }).toDouble(), nearest.host, nearest.stratum, nearest.refId, nearest.rtt, fitter.size, res.agreeing)
        val rel = { x: Double -> (x - res.sample.off) * 1e9 }
        val o = res.overlap
        val rows = best.indices.map { i ->
            val a = best[i]; val r = rel(inputs[i].off); val w = res.widened[i] * 1e9
            NtpServerRow(a.host, a.stratum, a.refId, a.rtt, a.off, r, a.bound, w, r - w, r + w, res.fate[i])
        }.sortedBy { it.rttNs }
        lastSnapshot = NtpRoundSnapshot(samples, System.currentTimeMillis(), mid, res.method, servers.size, fresh.size, rows,
            o != null, o?.let { rel(it.lo) } ?: Double.NaN, o?.let { rel(it.hi) } ?: Double.NaN, res.agreeing,
            res.fences?.let { rel(it.first) } ?: Double.NaN, res.fences?.let { rel(it.second) } ?: Double.NaN,
            res.used, res.of, off, bound)
        lastRoundWallMs = System.currentTimeMillis(); lastRoundBootMs = SystemClock.elapsedRealtime(); lastUsed = res.used
        FlowTime.ntpGoodBoot = SystemClock.elapsedRealtimeNanos(); FlowTime.ntpFails = 0
        synchronized(roundList) { roundList.add(listOf(lastRoundWallMs.toDouble(), res.used.toDouble(), res.of.toDouble(), bound / 1e6)); while (roundList.size > 6) roundList.removeAt(0) }
        log?.row(mid, off, nearest.rtt, bound.roundToLong(), nearest.stratum, nearest.refId, "${nearest.host} (${res.used} of ${res.of}, ${res.method})", minusGpsUs)
        if (NtpSettings.verbose) {
            best.forEachIndexed { i, a ->
                Log.i(TAG, "${a.host} S${a.stratum} ${a.refId} rtt=${fmt(a.rtt / 1e6)}ms off=${fmt(a.off / 1e6 - base / 1e6)}ms(rel) bound=${fmt(a.bound / 1e6)}ms ${res.fate[i]}")
            }
            Log.i(TAG, "round ${res.method} overlap ${res.agreeing} of ${res.of}, ${res.used} kept after IQR, bound=${fmt(bound / 1e6)}ms nearest=${nearest.host} fresh=${fresh.size} asked=${servers.size}")
        }
        return true
    }

    private fun fmt(v: Double) = String.format(java.util.Locale.US, "%.1f", v)

    private fun query(h: String): Answer {
        val addr = InetAddress.getByName(h)
        val req = ByteArray(48)
        req[0] = 0x23                                  // version 4, client
        val nonce = ByteArray(8).also { rnd.nextBytes(it) }
        nonce.copyInto(req, 40)                        // the server echoes this back: proves the reply is ours
        val resp = ByteArray(48)
        DatagramSocket().use { s ->
            s.soTimeout = 2000
            val b1 = SystemClock.elapsedRealtimeNanos()
            s.send(DatagramPacket(req, 48, addr, 123))
            s.receive(DatagramPacket(resp, 48))
            val b4 = SystemClock.elapsedRealtimeNanos()
            val r = parseNtp(resp, nonce, b1, b4)
            if (r.stratum != 1) {
                if (NtpSettings.verbose) Log.i(TAG, "$h S${r.stratum} ${r.refId} rejected: not stratum 1")
                throw IOException("stratum ${r.stratum}, not 1")
            }
            return Answer(h, b1 + (b4 - b1) / 2, r.off, r.rtt, r.bound, r.stratum, r.refId)
        }
    }

    companion object {
        const val TAG = "BrocastNTP"
        private const val SPACING_MS = 150L
        private const val MIN_GAP_MS = 4_000L
        private const val FILTER = 4
        private const val TARGET = 10
        private const val PROBE = 14
        private const val MIN_MEASURED = 8
        private const val BURST_ROUNDS = 4
        private const val BURST_GAP_MS = 45_000L
        private const val MAX_AGE_NS = 20L * 60_000_000_000L
        private const val FIT_KEEP_NS = 2L * 3600_000_000_000L   // rounds are minutes apart now, so the fit looks back two hours
    }
}

/**
 * Whether the phone has any network (the default network's callbacks). Without one NTP can't be live, so flowtime shows HOLD at once
 * instead of waiting for the next scheduled round to fail. Started once from MainActivity; never touches the audio thread.
 */
object NetWatch {
    @Volatile private var started = false

    fun start(ctx: android.content.Context) {
        if (started) return
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        started = true
        FlowTime.netUp = cm.activeNetwork != null
        try {
            cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                @Volatile var current: android.net.Network? = null
                override fun onAvailable(network: android.net.Network) { current = network; FlowTime.netUp = true }
                override fun onLost(network: android.net.Network) { if (network == current || current == null) { current = null; FlowTime.netUp = false } }
            })
        } catch (e: Exception) { FlowTime.netUp = true; started = false }   // no callback: fall back to round failures alone
    }
}

/** One NTP reply, as UTC minus boot clock at the midpoint of the exchange. bound = round trip / 2 + root distance. */
class NtpReply(val off: Long, val rtt: Long, val bound: Double, val stratum: Int, val refId: String)

fun parseNtp(p: ByteArray, nonce: ByteArray, b1: Long, b4: Long): NtpReply {
    val mode = p[0].toInt() and 7
    val stratum = p[1].toInt() and 0xff
    if (mode != 4) throw IOException("not a server reply (mode $mode)")
    if (stratum == 0 || stratum > 15) throw IOException("server refused: ${String(p, 12, 4, Charsets.US_ASCII)}")
    for (k in 0 until 8) if (p[24 + k] != nonce[k]) throw IOException("reply does not match the request")
    val rootDelay = u32(p, 4) * 1e9 / 65536.0
    val rootDisp = u32(p, 8) * 1e9 / 65536.0
    val t2 = ntpNs(p, 32)
    val t3 = ntpNs(p, 40)
    val off = (t2 - b1) / 2 + (t3 - b4) / 2
    val rtt = (b4 - b1) - (t3 - t2)
    val ref = if (stratum == 1) String(p, 12, 4, Charsets.US_ASCII).trimEnd('\u0000', ' ')
              else (12..15).joinToString(".") { (p[it].toInt() and 0xff).toString() }
    return NtpReply(off, rtt, rtt / 2.0 + rootDelay / 2 + rootDisp, stratum, ref)
}

private fun u32(p: ByteArray, i: Int): Long =
    ((p[i].toLong() and 0xff) shl 24) or ((p[i + 1].toLong() and 0xff) shl 16) or
        ((p[i + 2].toLong() and 0xff) shl 8) or (p[i + 3].toLong() and 0xff)

/** NTP timestamp (seconds since 1900 plus a 32-bit fraction) to Unix-epoch ns. Good until 2036. */
private fun ntpNs(p: ByteArray, i: Int): Long =
    (u32(p, i) - 2_208_988_800L) * 1_000_000_000L + ((u32(p, i + 4) * 1_000_000_000L) ushr 32)
