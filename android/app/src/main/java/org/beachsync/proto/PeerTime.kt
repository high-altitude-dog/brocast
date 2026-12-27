package org.beachsync.proto

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.Executors

/**
 * Borrowed flowtime (option A, user 2 Dec; hardened 2 Dec). A phone with no time fit at all (no GPS, no NTP, nothing restored by
 * [HoldStore]) borrows it from a nearby Brocast phone on the same Wi-Fi segment instead of staying silent.
 *
 * The Pears mesh (pears/engine/mesh.js, protocol brocast/time/1) only finds the lender: the asker sends a question id, and a phone with a
 * live or holdover GPS or NTP fit answers with the local UDP port of its time server. The asker's engine adds the lender's address and the
 * connection's path as it sees them. The asker then borrows only from a direct, non-relayed connection whose IPv4 address is on its own
 * Wi-Fi subnet (the active Wi-Fi network's LinkProperties), and times a tiny direct UDP exchange ([PeerWire]) on its own thread:
 * a Wi-Fi low-latency lock for the exchange only, [PRIMES] throwaway packets [PRIME_GAP_MS] apart to wake both radios and the access point,
 * then [TIMED] timed requests. Both sides stamp the boot clock right next to send() and receive(); the lender reports its own receive and
 * transmit stamps (t2, t3) and its flowtime at each (u2, u3), NTP-style. Samples with a round trip over [PEER_MAX_RTT_NS] are dropped.
 * [peerSample] turns each into an [NtpFitter] sample (bound = RTT/2 + lender's error + 1 ms). Up to [LENDERS] neighbours are timed for each
 * question, one after another, and [PeerVote] picks whose samples to use (BL-198: the middle of three or more); the fitter keeps the
 * smallest-RTT ones and its fit goes to [FlowTime.peer], which [FlowTime.reselect] uses only while there is no GPS or NTP fit.
 *
 * Loop rules: a phone whose own time is borrowed never answers (mesh or UDP), and an answer marked PEER is ignored; holdover answers are
 * marked HOLD. The server answers only packets from its own Wi-Fi subnet, and is bound only while the engine runs a station session.
 * Nothing here runs on the audio thread. Packets carry no keys and no nym.
 *
 * TODO(option B, user 2 Dec): a rough-time fallback for when no peer answers. Until then a phone with no fit and no answering peer behaves
 * as before: no flowtime, so nothing plays.
 */
object PeerTime {
    private val vote = PeerVote()
    private val askId = IntArray(8)
    private val askBoot = LongArray(8)
    private var nextId = 0
    private var lastAsk = 0L
    // The question whose offers are being timed: the lenders taken up so far, when the first offered, and exchanges still to finish.
    private var timedId = 0
    private val lenders = HashSet<String>()
    private var firstOffer = 0L
    private var pending = 0

    /** Timed samples kept, and timed requests answered for others, for the event log's detail. */
    @Volatile var samples = 0
        private set
    @Volatile var answered = 0
        private set

    /** To the event log (PearsEngine sets it): text, detail. */
    @Volatile var log: ((String, String) -> Unit)? = null
    @Volatile private var app: Context? = null

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "peer-time").apply { isDaemon = true } }

    /** Once a second, on each engine status: asks the peers while this phone has no fit of its own. [ask] sends the question id. */
    @Synchronized
    fun tick(peers: Int, ask: (Int) -> Unit) {
        val boot = Session.nowBoot()
        if (FlowTime.hasOwnFit()) {
            // Hand over first; the borrowed fit is cleared a tick later, so the audio thread never reads PEER chosen with its fit gone.
            if (FlowTime.chosen == Source.PEER) FlowTime.reselect(boot) else if (vote.fit != null || FlowTime.peer != null) clear()
            return
        }
        if (peers <= 0) return
        val every = if (FlowTime.peer == null) ASK_FAST_NS else ASK_SLOW_NS
        if (lastAsk != 0L && boot - lastAsk < every) return
        val id = ++nextId
        val slot = id and 7
        askId[slot] = id
        lastAsk = boot
        askBoot[slot] = boot
        ask(id)
    }

    /**
     * A peer's offer to lend time: { id, nym, host, path, port, s } from the engine (host and path are this side's view of the connection).
     * Each offer that passes the same-segment checks starts one timed UDP exchange, for the first [LENDERS] addresses per question; the rest are
     * dropped or logged.
     */
    @Synchronized
    fun onOffer(a: JSONObject) {
        if (FlowTime.hasOwnFit()) return
        val id = a.optInt("id", -1)
        val slot = id and 7
        if (id <= 0 || askId[slot] != id || Session.nowBoot() - askBoot[slot] > 5_000_000_000L) return
        val nym = a.optString("nym").takeIf { !a.isNull("nym") && it.isNotEmpty() }
        val who = nym ?: "a nearby phone"
        if (a.optString("s") == Source.PEER.name) return reject(who, "its own time is borrowed (PEER)")
        val path = a.optString("path").takeIf { !a.isNull("path") && it.isNotEmpty() }
        if (path == null) return reject(who, "connection path not known yet")
        if (path == "relayed") return reject(who, "relayed connection")
        val port = a.optInt("port", 0)
        if (port !in 1024..65535) return reject(who, "no time port")
        val host = a.optString("host").removePrefix("::ffff:")
        if (!IPV4.matches(host)) return reject(who, "address ${host.ifEmpty { "unknown" }} is not IPv4")
        val ctx = app ?: return
        val w = wifi(ctx) ?: return reject(who, "this phone is not on Wi-Fi")
        val addr = InetAddress.getByName(host)   // a numeric literal, so no DNS lookup
        if (!onSubnet(w.lp, addr)) return reject(who, "$host ($path) is not on this phone's Wi-Fi subnet ${subnets(w.lp)}")
        // BL-008: the same checks passed (direct, same subnet): the neighbour's best NTP host names are candidates, once per question.
        if (timedId != id) {
            if (pending > 0) return   // still timing the last question's
            timedId = id; lenders.clear(); firstOffer = SystemClock.elapsedRealtimeNanos()
            NtpSurvey.addShared(parseSharedHosts(a.optString("n")))
        }
        if (lenders.size >= LENDERS || !lenders.add(host)) return
        pending++
        worker.execute {
            val got = try { exchange(ctx, w.net, addr, port, nym) } finally { synchronized(this) { pending-- } }
            if (got != null) synchronized(this) { vote.hear(PeerVote.Heard(host, nym, got)) }
            decide()
        }
    }

    /** On the peer-time thread, after each exchange: once every offer has been timed, and others have had [OFFERS_NS] to come, the choice. */
    private fun decide() {
        val wait = synchronized(this) { if (pending > 0 || lenders.size >= LENDERS) 0L else firstOffer + OFFERS_NS - SystemClock.elapsedRealtimeNanos() }
        if (wait > 0) Thread.sleep(wait / 1_000_000L + 1)
        val boot = SystemClock.elapsedRealtimeNanos()
        val p: PeerVote.Pick
        val hadPeer: Boolean
        synchronized(this) {
            if (pending > 0 || FlowTime.hasOwnFit()) return   // the last exchange decides
            p = vote.pick(boot, System.currentTimeMillis() * 1_000_000L - boot) ?: return
            hadPeer = FlowTime.chosen == Source.PEER
            val fit = vote.take(p)
            if (fit != null) {
                samples += p.from.samples.size
                FlowTime.peerNym = p.from.nym
                FlowTime.peerOf = p.of
                FlowTime.peerGoodBoot = p.from.samples.last().boot
                FlowTime.peer = fit
                FlowTime.reselect(boot)
            }
        }
        val who = p.from.nym ?: "a nearby phone"
        if (FlowTime.peer == null || vote.fit == null) return
        if (p.agree < p.of) reject("${p.of - p.agree} of ${p.of} nearby phones", "their time disagrees with the one chosen, $who")
        if (!hadPeer && FlowTime.chosen == Source.PEER) log?.invoke("Time borrowed from $who: no GPS or internet time yet" + if (p.of == 1) ". No other phone to check it against" else "",
            "PEER fit over direct UDP on this Wi-Fi subnet ($PRIMES priming packets, $TIMED timed; ${p.of} phone(s) heard, ${p.agree} agree; the middle one's time, or the most precise that fits it): " +
                "offset = ((u2 - t1) + (u3 - t4)) / 2 on the boot clock, bound = (RTT - peer hold) / 2 + peer error + 1 ms (${"%.2f".format(p.from.best.bound / 1e6)} ms); " +
                "${fitDetail(FlowTime.peer, SystemClock.elapsedRealtimeNanos())}; dropped as soon as GPS or NTP has a fit")
    }

    /** The timed exchange with one neighbour, on the peer-time thread: lock, prime, time, release. Its samples, or null if it gave none to use. */
    private fun exchange(ctx: Context, net: Network, addr: InetAddress, port: Int, nym: String?): List<NtpFitter.Sample>? {
        val got = ArrayList<NtpFitter.Sample>(TIMED)
        var slow = 0; var lost = 0; var lent = 0; var minRtt = Long.MAX_VALUE
        var failed: String? = null
        val lock = wifiLock(ctx)
        try {
            lock?.acquire()
            DatagramSocket().use { s ->
                net.bindSocket(s)
                s.connect(addr, port)
                val out = ByteArray(PeerWire.REQ_LEN)
                val buf = ByteArray(PeerWire.MAX_LEN)
                val pkt = DatagramPacket(buf, buf.size)
                val req = DatagramPacket(out, out.size)
                // Priming: wake the radios and the access point; the echoes are read and thrown away.
                for (i in 0 until PRIMES) { PeerWire.request(out, PeerWire.PRIME, i); s.send(req); Thread.sleep(PRIME_GAP_MS) }
                s.soTimeout = PRIME_GAP_MS.toInt()
                try { while (true) { pkt.length = buf.size; s.receive(pkt) } } catch (_: SocketTimeoutException) {}
                s.soTimeout = REPLY_TIMEOUT_MS
                for (k in 0 until TIMED) {
                    val q = 1000 + k
                    PeerWire.request(out, PeerWire.TIMED, q)
                    var ans: PeerWire.Answer? = null
                    var t4 = 0L
                    val t1 = SystemClock.elapsedRealtimeNanos()
                    s.send(req)
                    try {
                        while (ans == null) {
                            pkt.length = buf.size
                            s.receive(pkt)
                            t4 = SystemClock.elapsedRealtimeNanos()
                            ans = PeerWire.answer(buf, pkt.length, q)
                        }
                    } catch (_: SocketTimeoutException) {}
                    if (ans == null) { lost++; continue }
                    if (ans.src == Source.PEER.name) { lent++; continue }
                    val smp = peerSample(t1, t4, ans.t2, ans.t3, ans.u2, ans.u3, ans.err) ?: continue
                    val rtt = (t4 - t1) - (ans.t3 - ans.t2)
                    if (rtt < minRtt) minRtt = rtt
                    if (rtt > PEER_MAX_RTT_NS) { slow++; continue }
                    got.add(smp)
                    Thread.sleep(TIMED_GAP_MS)
                }
            }
        } catch (e: Exception) {
            failed = e.javaClass.simpleName + (e.message?.let { ": $it" } ?: "")
        } finally {
            if (lock?.isHeld == true) lock.release()
        }
        val who = nym ?: "a nearby phone"
        if (failed != null) { reject(who, "UDP exchange failed ($failed)"); return null }
        if (lent > 0) { reject(who, "its UDP answer was marked PEER"); return null }
        if (got.isEmpty()) {
            val why = if (slow > 0) "$slow sample(s) with RTT over ${PEER_MAX_RTT_NS / 1_000_000} ms (best ${"%.1f".format(minRtt / 1e6)} ms)" else "no answer to $TIMED timed requests"
            reject(who, why + if (lost > 0 && slow > 0) ", $lost lost" else "")
            return null
        }
        if (slow > 0) reject(who, "$slow of $TIMED samples dropped, RTT over ${PEER_MAX_RTT_NS / 1_000_000} ms")
        return got
    }

    /**
     * How far another phone's flowtime is from this one's, for Party here: about [ASKS] quick questions to its time server, on the caller's thread, about
     * 0.2 s. It only looks: nothing is borrowed and this phone's time stays as it is. Null without an answer, or without time here.
     */
    fun gapTo(ctx: Context, host: String, port: Int): PartyGap? {
        if (!IPV4.matches(host) || port !in 1024..65535) return null
        val w = wifi(ctx) ?: return null
        val addr = InetAddress.getByName(host)   // a numeric literal, so no DNS lookup
        if (!onSubnet(w.lp, addr)) return null
        val mine = FlowTime.fit() ?: return null   // one fit for the whole exchange, whatever flowtime does meanwhile
        val g = GapLimits()
        val lock = wifiLock(ctx)
        try {
            lock?.acquire()
            DatagramSocket().use { s ->
                w.net.bindSocket(s); s.connect(addr, port); s.soTimeout = 40
                val out = ByteArray(PeerWire.REQ_LEN); val buf = ByteArray(PeerWire.MAX_LEN); val pkt = DatagramPacket(buf, buf.size); val req = DatagramPacket(out, out.size)
                repeat(2) { PeerWire.request(out, PeerWire.PRIME, it); s.send(req); Thread.sleep(PRIME_GAP_MS) }
                for (q in 2000 until 2000 + ASKS) {
                    PeerWire.request(out, PeerWire.TIMED, q)
                    val t1 = SystemClock.elapsedRealtimeNanos()
                    s.send(req)
                    try {
                        while (true) {
                            pkt.length = buf.size; s.receive(pkt)
                            val t4 = SystemClock.elapsedRealtimeNanos()
                            val a = PeerWire.answer(buf, pkt.length, q) ?: continue
                            g.add(mine.utcAt(t1), a.u2, a.u3, mine.utcAt(t4), a.err / 1e6)
                            break
                        }
                    } catch (_: SocketTimeoutException) { }
                    Thread.sleep(2)
                }
            }
        } catch (_: java.io.IOException) { } finally { if (lock?.isHeld == true) lock.release() }
        return g.gap(SystemClock.elapsedRealtime(), mine.errAt(SystemClock.elapsedRealtimeNanos()) / 1e6)
    }

    /**
     * A peer's question over the mesh: the answer ({ token, port, s }) offering this phone's UDP time port, or null when there's nothing to
     * lend (no fit, or borrowed) or no server bound. Holdover counts: its error bound already says how much it has grown.
     */
    fun answer(token: Int): JSONObject? {
        val (_, src) = lend(Session.nowBoot()) ?: return null
        val port = serverPort.takeIf { it > 0 } ?: return null
        val o = JSONObject().put("token", token).put("port", port).put("s", src)
        NtpSurvey.shareOut().takeIf { it.isNotEmpty() }?.let { o.put("n", it) }   // BL-008: host names only
        return o
    }

    /** This phone's own fit and source word (GPS, NTP or HOLD), or null with none or with borrowed time. */
    private fun lend(boot: Long): Pair<ClockFit, String>? {
        // Source read once and its own fit taken, so a hand-over in between can't lend a borrowed fit under another name.
        val c = FlowTime.chosen ?: return null
        val fit = when (c) { Source.GPS -> FlowTime.gps; Source.NTP -> FlowTime.ntp; Source.PEER -> null } ?: return null
        return fit to if (FlowTime.mode(boot) == ClockMode.HOLD) ClockMode.HOLD.name else c.name
    }

    // ---- The UDP time server: bound only while the engine runs a station session. ----

    @Volatile private var server: DatagramSocket? = null
    @Volatile var serverPort = 0
        private set

    /** Binds the server to this phone's Wi-Fi IPv4 address on a free port (advertised in the mesh answer). No Wi-Fi: no server. */
    @Synchronized
    fun startServer(ctx: Context) {
        stopServer()
        app = ctx.applicationContext
        val w = wifi(ctx) ?: return
        val v4 = w.lp.linkAddresses.firstOrNull { it.address is Inet4Address }?.address ?: return
        val s = runCatching { DatagramSocket(InetSocketAddress(v4, 0)).also { w.net.bindSocket(it) } }.getOrElse {
            log?.invoke("Borrowed-time server not started", "UDP bind on ${v4.hostAddress} failed: ${it.javaClass.simpleName} ${it.message}"); return
        }
        server = s
        serverPort = s.localPort
        val c = ctx.applicationContext
        Thread({ serve(s, c) }, "peer-time-server").apply { isDaemon = true; priority = Thread.NORM_PRIORITY + 1 }.start()
    }

    @Synchronized
    fun stopServer() {
        server?.close()
        server = null
        serverPort = 0
    }

    private fun serve(s: DatagramSocket, ctx: Context) {
        val buf = ByteArray(PeerWire.MAX_LEN)
        val pkt = DatagramPacket(buf, buf.size)
        val out = ByteArray(PeerWire.ANSWER_LEN)
        val reply = DatagramPacket(out, out.size)
        var lock: WifiManager.WifiLock? = null
        var lockUntil = 0L
        var lp: LinkProperties? = null
        var lpAt = 0L
        var windowAt = 0L
        var inWindow = 0
        var offLogged = 0L
        try {
            s.soTimeout = 1000
            while (!s.isClosed) {
                pkt.length = buf.size
                try { s.receive(pkt) } catch (_: SocketTimeoutException) {
                    if (lock?.isHeld == true && SystemClock.elapsedRealtimeNanos() > lockUntil) lock.release()
                    continue
                }
                val t2 = SystemClock.elapsedRealtimeNanos()   // first thing after receive() returns
                val type = PeerWire.requestType(buf, pkt.length) ?: continue
                if (t2 - windowAt > 1_000_000_000L) { windowAt = t2; inWindow = 0 }
                if (++inWindow > SERVER_MAX_PER_S) continue
                if (lp == null || t2 - lpAt > 5_000_000_000L) { lp = wifi(ctx)?.lp; lpAt = t2 }
                val from = pkt.address
                if (lp == null || !onSubnet(lp, from)) {
                    if (t2 - offLogged > 60_000_000_000L) { offLogged = t2; log?.invoke("Borrowed-time request refused", "UDP time request from ${from.hostAddress}, not on this phone's Wi-Fi subnet") }
                    continue
                }
                reply.socketAddress = pkt.socketAddress
                if (type == PeerWire.PRIME) {
                    // A priming packet: echo it, and hold Wi-Fi in low latency for the few seconds of the exchange.
                    if (lock == null) lock = wifiLock(ctx)
                    if (lock?.isHeld == false) lock.acquire()
                    lockUntil = t2 + SERVER_LOCK_NS
                    s.send(DatagramPacket(buf, PeerWire.REQ_LEN, pkt.socketAddress))
                    continue
                }
                val (fit, src) = lend(t2) ?: continue   // nothing to lend, or borrowed: never answer
                PeerWire.answerHead(out, PeerWire.requestId(buf), t2, fit.utcAt(t2), fit.errAt(t2), src)
                val t3 = SystemClock.elapsedRealtimeNanos()   // right before send()
                PeerWire.stamp(out, t3, fit.utcAt(t3))
                s.send(reply)
                answered++
            }
        } catch (_: Exception) {
            // Closed by stopServer, or the network went away: the engine's restart binds a new one.
        } finally {
            if (lock?.isHeld == true) lock.release()
            s.close()
        }
    }

    // ---- Wi-Fi ----

    internal class Wifi(val net: Network, val lp: LinkProperties)

    /** The active network if it's Wi-Fi, else any connected Wi-Fi network, with its LinkProperties. */
    internal fun wifi(ctx: Context): Wifi? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        val nets = listOfNotNull(cm.activeNetwork) + cm.allNetworks.toList()
        for (n in nets) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            return Wifi(n, cm.getLinkProperties(n) ?: continue)
        }
        return null
    }

    internal fun onSubnet(lp: LinkProperties, peer: InetAddress): Boolean =
        peer is Inet4Address && lp.linkAddresses.any { la -> la.address is Inet4Address && la.address != peer && PeerWire.sameSubnet(la.address.address, la.prefixLength, peer.address) }

    private fun subnets(lp: LinkProperties) = lp.linkAddresses.filter { it.address is Inet4Address }.joinToString { "${it.address.hostAddress}/${it.prefixLength}" }.ifEmpty { "(none)" }

    /** Low-latency Wi-Fi (API 29+; high-perf before), not reference-counted. Held only for an exchange, released in finally. */
    internal fun wifiLock(ctx: Context): WifiManager.WifiLock? = runCatching {
        val wm = ctx.getSystemService(WifiManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wm.createWifiLock(mode, "brocast:peer-time").apply { setReferenceCounted(false) }
    }.getOrNull()

    // ---- Event log ----

    private val rejected = HashMap<String, Long>()

    /** Logs why a lender was refused, at most once a minute for each lender and reason. */
    @Synchronized
    private fun reject(who: String, why: String) {
        val now = SystemClock.elapsedRealtimeNanos()
        val k = "$who|$why"
        if ((rejected[k] ?: Long.MIN_VALUE / 2) > now - 60_000_000_000L) return
        if (rejected.size > 64) rejected.clear()
        rejected[k] = now
        log?.invoke("Borrowed time: $who refused", "PEER needs a direct, non-relayed peer on this phone's Wi-Fi subnet with RTT ≤ ${PEER_MAX_RTT_NS / 1_000_000} ms; refused: $why")
    }

    /** GPS or NTP has a fit and is already in charge: borrowed time is of no further use. */
    private fun clear() {
        vote.clear()
        FlowTime.peer = null; FlowTime.peerNym = null; FlowTime.peerOf = 0
        lastAsk = 0L
    }

    private val IPV4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    /** Neighbours timed for each question, and how long after the first offer others may still come before the choice. */
    private const val LENDERS = 5
    private const val OFFERS_NS = 400_000_000L
    private const val ASK_FAST_NS = 2_000_000_000L    // every 2 s until there's a fit
    private const val ASK_SLOW_NS = 16_000_000_000L   // then every 16 s, as NTP's rounds, to tighten it and measure drift
    /** Throwaway packets before the timed ones, and the gap between them (user 2 Dec: 2–3 packets, 5–10 ms apart). */
    const val PRIMES = 3
    const val PRIME_GAP_MS = 7L
    /** Timed requests per exchange, one at a time, and the gap between them. */
    const val TIMED = 4
    private const val TIMED_GAP_MS = 5L
    private const val ASKS = 24
    /** A timed answer later than this is lost (it would be over PEER_MAX_RTT_NS anyway). */
    private const val REPLY_TIMEOUT_MS = 100
    /** The server holds its low-latency lock this long after the last priming packet. */
    private const val SERVER_LOCK_NS = 3_000_000_000L
    /** Packets the server answers per second at most, from everyone. */
    private const val SERVER_MAX_PER_S = 64
}

/**
 * Borrowed time named honestly for the screens: "PEER (from <derived nym>)", with "only" when it was the one phone heard, so nothing checked it;
 * or plain "PEER" before a nym is known.
 */
fun peerSourceName(): String = FlowTime.peerNym?.let { "PEER (from $it${if (FlowTime.peerOf == 1) " only" else ""})" } ?: "PEER"
