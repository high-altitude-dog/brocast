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
class NtpClient(private val log: CsvLog?, private val locate: () -> Pair<Double, Double>? = { null }) : Thread("ntp") {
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

    /**
     * BL-112. The servers for this round, and whether it is a survey. A survey (first round, then hourly or after a network change,
     * at most once an hour per phone: [NtpSurvey]) asks the nearest [SURVEY_ASK] of the pool once, in prior order (BL-103: the pool is
     * every listed host, 112 on 6 Dec, so the explore slot reaches the rest over later rounds). Between surveys: the survey's
     * nearest [SURVEY_KEEP] by measured RTT, slow hosts dropped and results over 24 h old forgotten ([rankBook]), with the last slot
     * given to one unranked host, nearest untried first, so a nearer server is found without waiting for the next survey ([exploreHost],
     * BL-007). With no usable survey yet (it failed or is waiting out its retry gap): the old rule,
     * hosts that have answered nearest first, topped up in prior order (distance from coarse location, else time zone).
     */
    private fun pick(): Triple<List<String>, Boolean, String?> {
        val base = NtpServers.pool()   // BL-103: every listed host (Auto), or the listener's ticked ones (Choose), plus hosts they added
        val extra = NtpSurvey.sharedFor(base.toHashSet(), NtpServers.mode)   // BL-008: neighbours' hosts, never outside Choose's ticked ones
        val pool = (extra + base).distinct()
        val inPool = pool.toHashSet()
        val prior = { withShared(NtpServers.prior(locate(), pool), extra) }
        if (NtpSurvey.claim(inPool)) return Triple(surveyHosts(prior()), true, null)
        NtpSurvey.ranking(inPool).takeIf { it.isNotEmpty() }?.let { ranked ->
            val ex = NtpSurvey.explore(prior(), ranked)
            return Triple(roundServers(ranked, ex), false, ex)
        }
        val now = SystemClock.elapsedRealtimeNanos()
        val measured = history.entries.filter { e -> e.key in inPool && e.value.any { now - it.mid < RESULT_TTL_MS * 1_000_000L } }
            .sortedBy { e -> e.value.minOf { it.rtt } }.map { it.key }.take(TARGET)
        val want = if (measured.size < MIN_MEASURED) PROBE else TARGET + 2
        return Triple((measured + prior().filter { it !in measured }).take(want), false, null)
    }

    private fun doRound(): Boolean {
        val (servers, survey, explore) = pick()
        val startMs = SystemClock.elapsedRealtime()
        val found = java.util.Collections.synchronizedList(ArrayList<Answer>())
        val probes = java.util.concurrent.ConcurrentHashMap<String, HostProbe>()
        val threads = servers.mapIndexed { i, h ->
            Thread({
                try { sleep(i * SPACING_MS) } catch (_: InterruptedException) { return@Thread }
                val since = SystemClock.elapsedRealtime() - (synchronized(lastAsked) { lastAsked[h] } ?: -MIN_GAP_MS)
                if (since < MIN_GAP_MS) { try { sleep(MIN_GAP_MS - since) } catch (_: InterruptedException) { return@Thread } }
                synchronized(lastAsked) { lastAsked[h] = SystemClock.elapsedRealtime() }
                try { found.add(query(h).also { probes[h] = HostProbe(h, true, it.stratum, it.rtt) }) } catch (e: Exception) {
                    probes[h] = if (e is NotStratum1) HostProbe(h, true, e.stratum, e.rtt) else HostProbe(h, false, 0, -1)
                    if (NtpSettings.verbose) Log.i(TAG, "$h no answer: ${e.message ?: e.javaClass.simpleName}")
                    if (found.isEmpty() && i == servers.size - 1) lastError = "$h: ${e.message ?: e.javaClass.simpleName}"
                }
            }, "ntp-$h").also { it.start() }
        }
        val deadline = SystemClock.elapsedRealtime() + servers.size * SPACING_MS + 8_000L
        for (t in threads) t.join((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
        val fresh = synchronized(found) { found.toList() }
        val roundMs = SystemClock.elapsedRealtime() - startMs
        val probeList = servers.map { probes[it] ?: HostProbe(it, false, 0, -1) }
        NtpSurvey.record(probeList, survey)
        if (NtpSettings.verbose) Log.i(TAG, "${if (survey) "survey" else "round"} ${roundMs} ms, asked ${servers.size}, answered ${fresh.size}" +
            (explore?.let { e -> ", explore $e: " + (probes[e]?.takeIf { it.answered && it.stratum == 1 }?.let { "rtt ${fmt(it.rttNs / 1e6)} ms" } ?: "no stratum 1 answer") } ?: "") +
            ": ${probesCsv(probeList)}")
        // No server answered this round (offline): it failed. Before 2 Dec the clock filter below re-used answers up to 20 min old, so an
        // offline round still "succeeded" and NTP stayed in charge, live, with nothing new.
        if (fresh.isEmpty()) { if (lastError == null) lastError = "no answers this round"; return false }
        for (a in fresh) {
            val d = history.getOrPut(a.host) { ArrayDeque() }
            d.addLast(a); while (d.size > FILTER) d.removeFirst()
        }
        val now = SystemClock.elapsedRealtimeNanos()
        // The clock filter: each server's lowest-delay answer of its last few, not older than MAX_AGE, for the servers asked this
        // round only (BL-112: so a survey's far hosts don't linger in the next 20 min of rounds).
        // Why "N of M" can exceed "answered" (BL-103 note, 6 Dec: "IQR fences on those 14" / "7 of 13" vs "12 answered"): M counts
        // filtered answers, not this round's answers. A server asked this round that timed out still brings its best answer from
        // the last 20 min, and before BL-112 so did servers not asked at all (the old 14-host probe rounds left their answers in
        // history). Not a counting bug: the clock filter is meant to reuse recent answers. Now M <= asked, M >= answered.
        val asked = servers.toHashSet()
        val filtered = history.entries.filter { it.key in asked }.mapNotNull { (_, d) -> d.filter { now - it.mid < MAX_AGE_NS }.minByOrNull { it.rtt } }
        if (filtered.isEmpty()) { if (lastError == null) lastError = "no stratum 1 answers"; return false }
        // RTT cap (5 Dec), before the intersection and IQR: long round trips carried the large errors.
        val cap = capByRtt(filtered, NtpSettings.MAX_RTT_MS * 1_000_000L) { it.rtt }
        val best = cap.kept
        for (a in cap.ignored) Log.i(TAG, "${a.host} ignored: rtt ${fmt(a.rtt / 1e6)} ms over the ${NtpSettings.MAX_RTT_MS} ms cap")
        if (cap.fellBack) Log.w(TAG, "every answer over the ${NtpSettings.MAX_RTT_MS} ms rtt cap: using the lowest, ${best[0].host} at ${fmt(best[0].rtt / 1e6)} ms")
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
        log?.row(mid, off, nearest.rtt, bound.roundToLong(), nearest.stratum, nearest.refId, "${nearest.host} (${res.used} of ${res.of}, ${res.method})", minusGpsUs,
            roundMs, if (survey) 1 else 0, servers.size, fresh.size, res.of, probesCsv(probeList))
        if (NtpSettings.verbose) NtpVsGps.round(samples, fresh) { a -> best.indexOfFirst { it === a }.let { i -> if (i >= 0) res.fate[i].toString() else if (cap.ignored.any { it === a }) "rtt_over_cap" else "filtered" } }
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
                throw NotStratum1(r.stratum, r.rtt)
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
 * BL-112 prior: the phone's coarse location (rounded to 0.5 degree), or null. Only when the listener has satellites on (Privacy mode
 * off) and location permission is already granted; never asks for it. The last GPS fix in memory, else the OS's last known
 * location (no new request). Used only to order the NTP shortlist on the phone: never logged, saved or sent.
 */
fun coarseHere(ctx: android.content.Context, satellitesOn: Boolean, fix: Pair<Double, Double>?): Pair<Double, Double>? {
    if (!satellitesOn) return null
    val granted = listOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ctx.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
    if (!granted) return null
    val p = fix ?: try {
        val lm = ctx.getSystemService(android.location.LocationManager::class.java)
        lm?.getProviders(true)?.mapNotNull { lm.getLastKnownLocation(it) }?.maxByOrNull { it.elapsedRealtimeNanos }?.let { it.latitude to it.longitude }
    } catch (_: SecurityException) { null } ?: return null
    val r = { v: Double -> Math.round(v * 2) / 2.0 }
    return r(p.first) to r(p.second)
}

/**
 * One check of a host the listener typed (Settings > Internet time servers > Add): up to two NTP queries, [timeoutMs] each. Never on
 * the UI or audio thread. answered = any valid reply; stratum 0 when none.
 */
fun checkHost(host: String, timeoutMs: Int = 3000): HostProbe {
    val rnd = SecureRandom()
    val addr = try { InetAddress.getByName(host) } catch (_: Exception) { return HostProbe(host, false, 0, -1) }
    repeat(2) {
        try {
            val req = ByteArray(48); req[0] = 0x23
            val nonce = ByteArray(8).also { rnd.nextBytes(it) }
            nonce.copyInto(req, 40)
            val resp = ByteArray(48)
            DatagramSocket().use { s ->
                s.soTimeout = timeoutMs
                val b1 = SystemClock.elapsedRealtimeNanos()
                s.send(DatagramPacket(req, 48, addr, 123))
                s.receive(DatagramPacket(resp, 48))
                val r = parseNtp(resp, nonce, b1, SystemClock.elapsedRealtimeNanos())
                return HostProbe(host, true, r.stratum, r.rtt)
            }
        } catch (_: Exception) { }
    }
    return HostProbe(host, false, 0, -1)
}

/** A reply that isn't stratum 1: kept apart from no-answer so the survey can log the stratum. */
class NotStratum1(val stratum: Int, val rtt: Long) : IOException("stratum $stratum, not 1")

/**
 * BL-112/BL-007: the survey's state, one per phone (shared by the idle clock's and a run's NtpClient, so the polite cap of one
 * survey (at most SURVEY_ASK hosts) an hour holds across both, and kept in prefs "ntp" across restarts). Holds host names, RTTs and wall times only:
 * no location. The ranking is by measured RTT ([rankBook]), updated by every round's results; it replaces any prior order.
 */
object NtpSurvey {
    private var prefs: android.content.SharedPreferences? = null
    private var lastMs: Long? = null
    /** BL-007: every host's latest result (RTT, wall time), from surveys and rounds; the ranking is read from it. */
    private var book: Map<String, HostRecord> = emptyMap()
    private var usable = 0
    private var netGen = -1

    @Synchronized fun load(ctx: android.content.Context) {
        val p = ctx.getSharedPreferences("ntp", android.content.Context.MODE_PRIVATE)
        prefs = p
        lastMs = p.getLong("surveyWallMs", -1L).takeIf { it > 0 }
        book = bookFromString(p.getString("surveyBook", "")!!)   // the pre-BL-007 "surveyRank" (names only) is ignored
        usable = rankBook(book, System.currentTimeMillis()).size
        seed = p.getLong("rerollSeed", 0L)
        netGen = -1   // the network may have changed while the app was closed; the hourly cap still holds
    }

    /**
     * True if a survey is due, and then claims it: the cap counts from now, even if nothing answers (then the 5 min retry applies).
     * Usable hosts are counted in [pool] only, so switching to a few chosen hosts that have no results yet brings a survey soon.
     */
    @Synchronized fun claim(pool: Set<String>): Boolean {
        val now = System.currentTimeMillis()
        usable = rankBook(book.filterKeys { it in pool }, now).size
        if (!surveyDue(now, lastMs, usable, netGen >= 0 && netGen != NetWatch.gen)) return false
        lastMs = now; netGen = NetWatch.gen
        prefs?.edit()?.putLong("surveyWallMs", now)?.apply()
        return true
    }

    /**
     * The hosts for rounds between surveys, from [pool] only: fresh stratum 1 results by RTT, slow ones dropped, [SITE_KEEP] (1)
     * per site first, then a site's extra hosts as fill ([rankBook]); empty before one. The re-roll seed applies in Auto only (Choose: the listener's ticks decide).
     */
    @Synchronized fun ranking(pool: Set<String>): List<String> = rankBook(book.filterKeys { it in pool }, System.currentTimeMillis(),
        site = siteKeys(NtpServers.hosts), seed = if (NtpServers.mode == NtpMode.AUTO) seed else 0L)

    /** Re-roll seed (0 = nearest sites by RTT). Kept in prefs so the drawn set survives a restart. */
    private var seed = 0L

    /**
     * Re-roll (engine hook for the "Internet time servers" screen; UI waits for Desktop's design): draw a fresh set from the hosts
     * that already answered at stratum 1 within the RTT limits, nearest site kept, the rest drawn at random. No extra packets: the
     * next round simply asks the new set. [reset] true goes back to the nearest sites.
     */
    @Synchronized fun reroll(reset: Boolean = false) {
        seed = if (reset) 0L else java.security.SecureRandom().nextLong().let { if (it == 0L) 1L else it }
        prefs?.edit()?.putLong("rerollSeed", seed)?.apply()
    }

    /** BL-008: neighbours' host names with the wall time they arrived (memory only; they expire like results). */
    private var shared: Map<String, Long> = emptyMap()

    /** Neighbours' hosts (from [parseSharedHosts]) become candidates: not results, only names to try. */
    @Synchronized fun addShared(hosts: List<String>) {
        if (hosts.isEmpty()) return
        val now = System.currentTimeMillis()
        shared = shared.filterValues { now - it in 0 until RESULT_TTL_MS } + hosts.associateWith { now }
    }

    /** Shared hosts still fresh and allowed by [mode] and [pool], newest first. */
    @Synchronized fun sharedFor(pool: Set<String>, mode: NtpMode): List<String> {
        val now = System.currentTimeMillis()
        return sharedCandidates(shared.filterValues { now - it in 0 until RESULT_TTL_MS }.entries.sortedByDescending { it.value }.map { it.key }, pool, mode)
    }

    /** This phone's best hosts to tell a neighbour (listed ones only), as the wire text; empty before any result. */
    @Synchronized fun shareOut(): String {
        val listed = NtpServers.hosts.mapTo(HashSet()) { it.host }
        return shareHosts(rankBook(book, System.currentTimeMillis()), listed)
    }

    /** The explore slot's host for this round ([exploreHost]), or null. */
    @Synchronized fun explore(prior: List<String>, ranked: List<String>): String? = exploreHost(prior, ranked, book, System.currentTimeMillis())

    /** A round's or survey's results into the book. A survey with too few usable hosts counts as failed, so it's retried after 5 min. */
    @Synchronized fun record(probes: List<HostProbe>, survey: Boolean) {
        val now = System.currentTimeMillis()
        book = recordProbes(book, probes, now, survey)
        val n = rankBook(book, now).size
        usable = n   // thinned by expiry or drops between surveys: below SURVEY_MIN_USABLE the next survey comes after 5 min
        prefs?.edit()?.putString("surveyBook", bookToString(book))?.putInt("surveyUsable", usable)?.apply()
    }
}

/**
 * BL-081: with Test features on, each NTP server's answer against GPS flowtime, while a GPS clock is trusted (live, and not a fit from before a
 * stamp step): one row per server per round in ntp-vs-gps-<start>.csv in the app's files folder. Silent (no screen, no event) and read-only:
 * clock selection doesn't see it. Runs on the NTP thread, after the round is decided.
 */
object NtpVsGps {
    /** The app's files folder, set at app start (NtpSettings.load). Null: nothing is written. */
    @Volatile var dir: java.io.File? = null
    private var log: CsvLog? = null

    @Synchronized
    fun round(round: Int, answers: List<NtpClient.Answer>, fate: (NtpClient.Answer) -> String) {
        val g = FlowTime.gps ?: return
        val now = SystemClock.elapsedRealtimeNanos()
        if (!FlowTime.gpsLive(now) || g === FlowTime.gpsSuspect) return
        val out = log ?: dir?.let { d ->
            val name = "ntp-vs-gps-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.UK).format(java.util.Date()) + ".csv"
            CsvLog(java.io.File(d, name), "utc_iso,gps_utc_ns,boot_mid_ns,host,ref_id,stratum,ntp_minus_gps_ns,rtt_ns,bound_ns,gps_err_ns,gps_sample_age_ms,round,fate")
        }?.also { log = it } ?: return
        for (a in answers) {
            val gpsUtc = g.utcAt(a.mid)
            out.row(java.time.Instant.ofEpochMilli(Math.floorDiv(gpsUtc, 1_000_000L)).toString(), gpsUtc, a.mid, a.host, a.refId, a.stratum,
                a.off - (gpsUtc - a.mid), a.rtt, a.bound.roundToLong(), g.errAt(a.mid).roundToLong(), (now - FlowTime.gpsSampleBoot) / 1_000_000L, round, fate(a))
        }
    }
}

/**
 * Whether the phone has any network (the default network's callbacks). Without one NTP can't be live, so flowtime shows HOLD at once
 * instead of waiting for the next scheduled round to fail. Started once from MainActivity; never touches the audio thread.
 */
object NetWatch {
    @Volatile private var started = false
    /** Counts default-network changes (BL-112 re-survey trigger). */
    @Volatile var gen = 0
        private set

    fun start(ctx: android.content.Context) {
        if (started) return
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        started = true
        FlowTime.netUp = cm.activeNetwork != null
        try {
            cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                @Volatile var current: android.net.Network? = null
                override fun onAvailable(network: android.net.Network) { if (network != current) gen++; current = network; FlowTime.netUp = true }
                override fun onLost(network: android.net.Network) { if (network == current || current == null) { current = null; FlowTime.netUp = false } }
            })
        } catch (e: Exception) { FlowTime.netUp = true; started = false }   // no callback: fall back to round failures alone
    }
}

/** The RTT cap's outcome: answers kept, answers ignored, and whether all were over the cap so the lowest round trip stood in. */
class RttCap<T>(val kept: List<T>, val ignored: List<T>, val fellBack: Boolean)

/** Drops answers whose round trip is over [capNs]; never returns no answer from a non-empty list (the lowest round trip stands in). */
fun <T> capByRtt(all: List<T>, capNs: Long, rtt: (T) -> Long): RttCap<T> {
    val (kept, ignored) = all.partition { rtt(it) <= capNs }
    if (kept.isNotEmpty() || all.isEmpty()) return RttCap(kept, ignored, false)
    val lowest = all.minBy(rtt)
    return RttCap(listOf(lowest), ignored.filter { it !== lowest }, true)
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
