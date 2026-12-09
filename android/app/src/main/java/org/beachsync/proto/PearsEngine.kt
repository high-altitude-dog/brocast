package org.beachsync.proto

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import to.holepunch.bare.kit.Ipc
import to.holepunch.bare.kit.Worklet
import java.io.File
import java.security.SecureRandom
import kotlin.math.roundToLong

/**
 * The Pears engine (pears/host/worklet.js) in a bare-kit worklet, spoken to over bare-rpc as in docs/engine-api.md. Given a station's key, it
 * fetches the library over the mesh into [LibraryStore]'s folder, where [LocalSupply] plays it unchanged, and shares what it holds. It runs on
 * its own threads and never touches the audio thread.
 *
 * On a metered network it's receive-only (nothing announced, each block cleared once it's in the built file): sharing on mobile data needs the
 * listener's opt-in, which isn't built yet. A change between Wi-Fi and mobile restarts it.
 *
 * Not yet (pears-spike-results.md, "What the main app needs"): the health gate and version slots, the identity wizard's seed in the
 * Keystore (a random seed in the app's private files stands in), and MeshSupply for playing a set before it's whole.
 */
/**
 * One live peer, from the engine's status. [path] is lan, direct, punched or relayed (null if not yet known). [country] (hand-off 38) is an
 * ISO code, `hidden` (the peer doesn't allow it) or `unknown` (relayed, or not in the table); null from an engine that doesn't say.
 */
/** One reaction as the engine saw it: the sender's short key, the emoji (0–5), how long ago in ms, and whether it was this phone's. */
class Reaction(val key8: String, val emoji: Int, val agoMs: Long, val mine: Boolean)

class MeshPeer(
    val key: String, val station: Boolean, val path: String?, val toYouKbps: Int, val fromYouKbps: Int, val country: String? = null, val rxBytes: Long = 0L,
    // Swarm listener details (hand-off 46): their nym once its signature checks out, versions and holding from their hello, round trip, when they connected.
    val txBytes: Long = 0L, val nym: String? = null, val verified: Boolean = false, val app: String? = null, val engineVersion: String? = null,
    val heldPct: Int? = null, val rttMs: Int? = null, val connectedAtMs: Long? = null,
) {
    val countryCode get() = country?.takeIf { it.length == 2 }
}

/**
 * First listen and the mesh moments (hand-offs 35 and 36), timed from the engine's phases on its event thread. [stageS] holds each stage's
 * time in seconds from the engine's start, null until it's done: finding the station, getting the set list, first music, rest of the sets.
 * First music is the first 5 blocks held, not yet the due set's own 5 s (the engine doesn't say which blocks it holds).
 */
class MeshMoments(
    val startedMs: Long, val stageS: List<Double?>, val elapsedS: Double, val heldPct: Int,
    val stationOfflineSinceMs: Long?, val allRelayed: Boolean, val musicOnPhone: Boolean = false,
) {
    /** First listen is over once the first music arrives, or straight away when the set due now is already on the phone. */
    val firstMusicDone get() = stageS[2] != null || musicOnPhone
}

/** What the screens show of the mesh, parsed once per status (once a second). Null while the engine isn't running. */
class MeshView(val nym: String, val listeners: Int, val peers: List<MeshPeer>, val foundNotConnected: Int, val upBytes: Long, val downBytes: Long, val sharing: Boolean, val counted: Boolean = true, val moments: MeshMoments? = null, val countrySource: String? = null,
    /** Silent reactions (hand-off 53): the last minute's count per emoji, and the last 5 s one by one. */
    val reactCounts: IntArray = IntArray(6), val reactRecent: List<Reaction> = emptyList(),
    /** Our own country (hand-off 71), only when Show my country is on; null when unknown. Never from GPS. */
    val ownCountry: String? = null) {
    val stations get() = peers.filter { it.station }
    val listenerPeers get() = peers.filter { !it.station }
    /** Other listeners: the estimate counts this phone too unless it's switched out of the count. */
    val others get() = maxOf(0, if (counted) listeners - 1 else listeners)

    companion object {
        fun of(s: JSONObject, sharing: Boolean, counted: Boolean = true, moments: MeshMoments? = null): MeshView {
            val sw = s.optJSONObject("swarm")
            val list = sw?.optJSONArray("peers")
            val peers = (0 until (list?.length() ?: 0)).map { i ->
                val p = list!!.getJSONObject(i)
                MeshPeer(p.optString("key"), p.optString("role") == "station-seed", p.optString("path").ifEmpty { null }?.takeIf { it != "null" }, p.optInt("toYouKbps"), p.optInt("fromYouKbps"), p.optString("country").ifEmpty { null }, p.optLong("rxBytes"),
                    p.optLong("txBytes"), p.optString("nym").takeIf { !p.isNull("nym") && it.isNotEmpty() }, p.optBoolean("verified"),
                    p.optString("app").takeIf { !p.isNull("app") && it.isNotEmpty() }, p.optString("engineVersion").takeIf { !p.isNull("engineVersion") && it.isNotEmpty() },
                    if (p.isNull("heldPct") || !p.has("heldPct")) null else p.optInt("heldPct"), if (p.isNull("rttMs") || !p.has("rttMs")) null else p.optInt("rttMs"),
                    if (p.isNull("connectedAt") || !p.has("connectedAt")) null else p.optLong("connectedAt"))
            }
            val today = s.optJSONObject("ledger")?.optJSONObject("today")
            return MeshView(
                s.optJSONObject("me")?.optString("nym").orEmpty(), s.optJSONObject("listeners")?.optInt("estimate") ?: 0, peers,
                sw?.optInt("foundNotConnected") ?: 0, today?.optLong("upBytes") ?: 0L, today?.optLong("downBytes") ?: 0L, sharing, counted, moments,
                s.optJSONObject("countries")?.optString("source")?.ifEmpty { null },
                s.optJSONObject("reactions")?.optJSONArray("counts")?.let { a -> IntArray(6) { a.optInt(it) } } ?: IntArray(6),
                s.optJSONObject("reactions")?.optJSONArray("recent")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { r -> Reaction(r.optString("k"), r.optInt("e"), r.optLong("ago"), r.optBoolean("mine")) } } }.orEmpty(),
                s.optJSONObject("me")?.takeIf { !it.isNull("country") }?.optString("country")?.takeIf { it.length == 2 && counted },
            )
        }
    }
}

/** A Keet room invite we accept (pears/engine/chat.js, checked again here): keet://chat/ plus letters and digits, at most 1024 characters. */
fun chatLink(v: String?): String? = v?.takeIf { it.length <= 1024 && Regex("^keet://chat/[0-9A-Za-z]{16,}$").matches(it) }

object PearsEngine {
    /** The live mesh for the screens: Compose state, so they redraw when it changes. Null while the engine isn't running. */
    var view by androidx.compose.runtime.mutableStateOf<MeshView?>(null)
        private set
    /** The playing station's Keet room (handoff-75 §2): the signed catalog's `chat`, only if [chatLink] accepts it; null = no Chat control. */
    var chat by androidx.compose.runtime.mutableStateOf<String?>(null)
        private set
    /** Privacy mode: this phone isn't counted among listeners. Read at each start; a change restarts the engine. */
    @Volatile private var counted = true
    /** Show my country (hand-off 38): sent to peers at start and live on a change, with no restart. */
    @Volatile private var showCountry = false

    /** The engine's latest status snapshot (API §6), or null before the first. */
    @Volatile var status: JSONObject? = null
        private set
    /** What went wrong, if the engine stopped by itself. */
    @Volatile var error: String? = null
        private set
    @Volatile var sharing = false
        private set

    private var key = ""
    private var app: Context? = null
    private var library: LibraryStore? = null
    private var worklet: Worklet? = null
    private var ipc: Ipc? = null
    private var rpc: Rpc? = null
    private var watching: ConnectivityManager.NetworkCallback? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val running get() = worklet != null

    /** Starts, restarts with a new key, or (with a blank key) stops. Safe to call more than once. */
    @Synchronized
    fun use(ctx: Context, stationKey: String, lib: LibraryStore, privacy: Boolean = false) {
        val k = stationKey.trim().lowercase()
        if (k == key && counted == !privacy && (worklet != null || k.isEmpty())) return
        counted = !privacy
        stop()
        key = k
        app = ctx.applicationContext
        loadBlocked(ctx)
        library = lib
        lib.meshKey = k
        if (k.isEmpty()) return
        if (!Regex("^[0-9a-f]{64}$").matches(k)) { error = "A station key is 64 hex digits"; return }
        begin()
        watchNetwork()
    }

    /** [fresh] is false for a restart on a network change: first listen keeps its stages, so its card doesn't come back. */
    @Synchronized
    private fun begin(fresh: Boolean = true) {
        val ctx = app ?: return
        val lib = library ?: return
        error = null
        sharing = !metered(ctx)
        Log.i("BeachSync", "Mesh: start station=${key.take(8)} relay=${ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).getString("relay", "")?.take(8)} sharing=$sharing")
        if (fresh) {
            startBoot = android.os.SystemClock.elapsedRealtime(); startWallMs = System.currentTimeMillis()
            stages.fill(null); stationSeen = false; stationGoneAt = null; offlineSinceMs = null
        }
        // Borrowed time's UDP server, bound for the station session only (a network change restarts it on the new Wi-Fi).
        PeerTime.log = { t, d -> log(t, d, Kind.MESH) }
        PeerTime.startServer(ctx)
        val w = Worklet(ctx)
        w.start("engine.bundle")   // from the app's assets
        val io = Ipc(w)
        val rp = Rpc({ bytes -> scope.launch { io.write(bytes) } }, ::onEvent)
        worklet = w; ipc = io; rpc = rp
        scope.launch { io.data.collect { rp.feed(it) } }
        val store = File(ctx.filesDir, "mesh-store").apply { mkdirs() }
        call(CMD_HELLO, JSONObject().put("api", JSONArray().put(1)).put("host", JSONObject().put("app", "beachsync-proto"))) {
            lib.awaitFolder()   // the old app folder's files are moved into Music/Brocast first; this runs off the main thread
            call(CMD_START, JSONObject()
                .put("seed", seed(ctx)).put("stationKey", key).put("profile", "balanced").put("share", sharing).put("count", counted)
                .put("showCountry", showCountry).put("countryTable", countryTable(ctx)?.path)
                .put("blocked", JSONArray(blocked.toList())).put("app", appVersion(ctx))
                .apply { ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).getString("relay", "")?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }?.let { put("relayThrough", it) } }
                .put("dirs", JSONObject().put("store", store.path).put("music", lib.folder.path))) {
                call(CMD_SUBSCRIBE, JSONObject().put("hz", 1)) {}
            }
        }
    }

    @Synchronized
    fun stop() {
        watching?.let { cb -> app?.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        watching = null
        halt()
        key = ""
        chat = null
        library?.meshKey = ""
    }

    /** The worklet only: the engine gets the API's 2 s to close its connections, then the worklet ends. */
    @Synchronized
    private fun halt() {
        PeerTime.stopServer()
        val w = worklet ?: return
        val r = rpc
        worklet = null; ipc = null; rpc = null; status = null; view = null; sentOffsetMs = null
        r?.request(CMD_STOP, ByteArray(0)) { }
        scope.launch { kotlinx.coroutines.delay(2000); w.terminate() }
    }

    private fun onEvent(ev: Int, body: ByteArray) {
        // Borrowed flowtime: the boot clock first, before anything else, so t2 and t4 sit as close as possible to the message's arrival.
        if (ev == EV_TIME_REQUEST || ev == EV_TIME_ANSWER) { onTime(ev, body); return }
        val text = String(body)
        when (ev) {
            EV_STATUS -> JSONObject(text).let { s -> status = s; pushClockOffset(); askTime(s); view = MeshView.of(s, sharing, counted, moments(s)); library?.meshProgress(s); app?.let { a -> view?.let { v -> KeptLedger.update(a, v, library) } } }
            EV_CATALOG -> { Log.i("BeachSync", "Mesh: catalog edition ${JSONObject(text).opt("edition")}"); chat = chatLink(JSONObject(text).optString("chat")); JSONObject(text).optJSONObject("library")?.let { library?.fromMesh(it.toString()) } }
            EV_BUILT -> library?.meshBuilt()
            EV_VISUAL -> JSONObject(text).optString("setId").let { Log.i("BeachSync", "Mesh: visual for $it built"); library?.visualArrived(it) }
            EV_PHOTO -> library?.photosArrived()
            EV_WARNING -> {
                Log.w("BeachSync", "Mesh: $text")
                // Conn trace lines (peer, path, outcome) and edition sources go to the events CSV as well as logcat.
                val tr = if (text.contains("\"code\":\"TRACE\"")) runCatching { JSONObject(text).optString("text") }.getOrDefault("") else ""
                if (tr.startsWith("conn ") || tr.startsWith("edition ")) log("Mesh: " + tr, "", Kind.MESH)
            }
            EV_FATAL -> {
                error = JSONObject(text).optString("text").lineSequence().firstOrNull() ?: "engine stopped"; Log.e("BeachSync", "Mesh: $text")
                log("Mesh engine stopped: $error", "Bare worklet sent a fatal event; mesh blocks stop until it restarts. Engine text: ${text.take(400)}", Kind.ERROR)
            }
        }
    }

    // First listen and mesh moments: touched only on the engine's event thread.
    private var startBoot = 0L
    private var startWallMs = 0L
    private val stages = arrayOfNulls<Double>(4)
    private var stationSeen = false
    private var stationGoneAt: Long? = null
    private var offlineSinceMs: Long? = null
    /** Each stage's time, the station offline while listeners carry the music, and every link relayed. Event log lines on the way. */
    private fun moments(s: JSONObject): MeshMoments {
        val nowBoot = android.os.SystemClock.elapsedRealtime()
        val t = (nowBoot - startBoot) / 1000.0
        val phase = s.optString("phase")
        val lib = s.optJSONObject("library")
        val held = lib?.optInt("held") ?: 0
        val total = lib?.optInt("total") ?: 0
        val allHeld = phase == "all sets held"
        val peers = s.optJSONObject("swarm")?.optJSONArray("peers")
        var stationsUp = 0; var listeners = 0; var relayed = 0; var n = 0
        for (i in 0 until (peers?.length() ?: 0)) {
            val p = peers!!.getJSONObject(i)
            n++
            if (p.optString("role") == "station-seed") stationsUp++ else listeners++
            if (p.optString("path") == "relayed") relayed++
        }
        fun how() = "Pears/Hyperswarm: phase \"$phase\"; peers $n (station seeds $stationsUp, listeners $listeners; $relayed via blind relay, ${n - relayed} direct); " +
            "blocks held $held of $total; first music needs $FIRST_MUSIC_BLOCKS blocks; ${"%.1f".format(t)} s since the engine started"
        if (n != meshPeers || relayed != meshRelayed) {
            if (meshPeers >= 0) log("Mesh peers: $n (${stationsUp} station, $listeners listeners, $relayed relayed)", how())
            meshPeers = n; meshRelayed = relayed
        }
        if (stages[0] == null && phase != "finding station" && phase.isNotEmpty()) stages[0] = t
        if (stages[1] == null && (phase == "fetching" || allHeld)) stages[1] = t
        if (stages[2] == null && stages[1] != null && (held >= FIRST_MUSIC_BLOCKS || allHeld)) {
            stages[2] = t; log("Started $STATION_NAME in ${"%.1f".format(t)} s", how())
        }
        if (stages[3] == null && allHeld) { stages[3] = t; if (total > 0) log("All sets held · ${t.roundToLong()} s", how()) }
        // The station counts as offline once it's been gone 10 s while listeners still carry the music; the log says when it's back.
        // Also when this phone has never reached it (28 Nov: a fresh phone gets the station's record and sets from peers alone): peers on
        // this station are the mesh, so it's connected, from listeners.
        if (stationsUp > 0) {
            offlineSinceMs?.takeIf { stationSeen }?.let { since -> log("The station is back. Listeners carried it for ${maxOf(1L, (System.currentTimeMillis() - since) / 60_000L)} min.", how()) }
            stationSeen = true; stationGoneAt = null; offlineSinceMs = null
        } else if (listeners > 0) {
            val gone = stationGoneAt ?: nowBoot.also { stationGoneAt = it }
            if (offlineSinceMs == null && nowBoot - gone >= OFFLINE_AFTER_MS) offlineSinceMs = System.currentTimeMillis() - (nowBoot - gone)
        }
        val pct = if (total > 0) 100 * held / total else if (allHeld) 100 else 0
        // The set due now is already whole on the phone (from an earlier listen): nothing to wait for, whatever the mesh is doing.
        val onPhone = library?.let { l -> shownAt(l.editions, l.dMs, System.currentTimeMillis() * 1_000_000L)?.first?.let { l.file(it.id).exists() } } == true
        return MeshMoments(startWallMs, stages.toList(), t, pct, offlineSinceMs, n > 0 && relayed == n, onPhone)
    }

    private val pending = ArrayList<Event>()
    /** To the run's event log, or held for the next run's when nothing is playing yet (first listen usually ends before Play). */
    private var meshPeers = -1
    private var meshRelayed = 0
    @Synchronized private fun log(text: String, detail: String = "", kind: Kind = Kind.MESH) {
        val boot = android.os.SystemClock.elapsedRealtimeNanos()
        val e = Event(boot, FlowTime.fit()?.utcAt(boot), Lane.NET, text, detail, kind)
        MainActivity.eventLog?.takeIf { MainActivity.session != null }?.add(e) ?: run { pending.add(e); if (pending.size > 20) pending.removeAt(0) }
    }
    @Synchronized fun flushTo(log: EventLog) { pending.forEach(log::add); pending.clear() }

    /**
     * One 1 s block of a set that isn't built yet, from the mesh (or null): MeshSupply's part, for [LocalSupply]. Called on the stream
     * thread, never the audio thread; it waits up to [timeoutMs] for the engine, and StreamClient tries again next second if it fails.
     */
    fun block(setId: String, second: Long, timeoutMs: Long = 10_000L): ByteArray? {
        val r = rpc ?: return null
        val done = java.util.concurrent.CountDownLatch(1)
        var out: ByteArray? = null
        r.request(CMD_BLOCK, JSONObject().put("setId", setId).put("second", second).toString().toByteArray()) { res -> out = res.getOrNull(); done.countDown() }
        return if (done.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) out?.takeIf { it.isNotEmpty() } else null
    }

    private fun call(cmd: Int, body: JSONObject, ok: (JSONObject) -> Unit) {
        rpc?.request(cmd, body.toString().toByteArray()) { res ->
            res.fold({ ok(if (it.isEmpty()) JSONObject() else JSONObject(String(it))) }, { error = "command $cmd: ${it.message}" })
        }
    }

    /** Borrowed flowtime (PeerTime): each status, ask the connected peers while this phone has no fit of its own. */
    private fun askTime(s: JSONObject) {
        if (worklet == null) return
        val peers = s.optJSONObject("swarm")?.optJSONArray("peers")?.length() ?: 0
        PeerTime.tick(peers) { id -> call(CMD_TIME_ASK, JSONObject().put("id", id)) {} }
    }

    /** The mesh only finds the lender: an answer is an offer (address, path, UDP port), timed by PeerTime over direct UDP. */
    private fun onTime(ev: Int, body: ByteArray) {
        val j = runCatching { JSONObject(String(body)) }.getOrNull() ?: return
        if (ev == EV_TIME_ANSWER) { PeerTime.onOffer(j); return }
        val a = PeerTime.answer(j.optInt("token", -1)) ?: return
        if (worklet != null) call(CMD_TIME_ANSWER, a) {}
    }

    /** Show my country, now and at every start. Peers look up this phone's country only while it's on. */
    /** Listeners this phone has blocked (hand-off 46): saved, sent to the engine, which cuts them off and refuses them. */
    var blocked by androidx.compose.runtime.mutableStateOf<Set<String>>(emptySet())
        private set

    fun loadBlocked(ctx: Context) {
        blocked = ctx.getSharedPreferences("mesh", Context.MODE_PRIVATE).getStringSet("blocked", emptySet())!!.toSet()
    }

    fun setBlocked(ctx: Context, keys: Set<String>) {
        blocked = keys
        ctx.getSharedPreferences("mesh", Context.MODE_PRIVATE).edit().putStringSet("blocked", keys).apply()
        if (worklet != null) call(CMD_PREFS, JSONObject().put("blocked", JSONArray(keys.toList()))) {}
    }

    private fun appVersion(ctx: Context) = "Brocast " + runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()

    /** Pass it on (hand-off 53): connect straight to [peer] (a listener's key) and fetch [setId] first. [done] gets whether the engine knows the set. */
    fun want(setId: String, peer: String?, done: (Boolean) -> Unit = {}) {
        if (worklet == null) { done(false); return }
        call(CMD_WANT, JSONObject().put("setId", setId).apply { if (peer != null) put("peer", peer) }) { done(it.optBoolean("known")) }
    }

    /** This phone's own mesh key, once the engine has said. */
    val myKey get() = status?.optJSONObject("me")?.optString("publicKey")?.ifEmpty { null }

    /** Sends a silent reaction (0–5) over the mesh. The engine refuses one sooner than 3 s after the last. */
    fun react(emoji: Int) {
        if (worklet != null) call(CMD_REACT, JSONObject().put("e", emoji).apply { clockOffsetMs()?.let { put("clockOffsetMs", it) } }) {}
    }

    /** Flowtime (NTP or GPS) minus the phone's own clock, in ms, or null before flowtime is ready. Reactions are stamped and checked with it:
     *  the engine refuses one more than 10 min off, so a phone with a wrong clock (no network time) dropped all of them (Motorola, 29 Nov). */
    private fun clockOffsetMs(): Long? = FlowTime.fit()?.let { it.utcAt(Session.nowBoot()) / 1_000_000L - System.currentTimeMillis() }
    private var sentOffsetMs: Long? = null
    private var sentOffsetAt = 0L

    /** Tells the engine the offset when it first appears, whenever it moves by more than a second, and every 30 s (on each status). */
    private fun pushClockOffset() {
        val o = clockOffsetMs() ?: return
        val last = sentOffsetMs
        val t = android.os.SystemClock.elapsedRealtime()
        if (last != null && kotlin.math.abs(o - last) < 1000 && t - sentOffsetAt < 30_000) return
        sentOffsetMs = o; sentOffsetAt = t
        if (worklet != null) call(CMD_PREFS, JSONObject().put("clockOffsetMs", o)) {}
    }

    fun setShowCountry(on: Boolean) {
        showCountry = on
        if (worklet != null) call(CMD_PREFS, JSONObject().put("showCountry", on)) {}
    }

    /** The IPv4-to-country table (DB-IP Lite, CC BY 4.0), copied from the assets once per app install or update so the engine can read it. */
    private fun countryTable(ctx: Context): File? = runCatching {
        val f = File(ctx.filesDir, "countries-v4.bin")
        val installed = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
        if (!f.exists() || f.lastModified() < installed) {
            val tmp = File(ctx.filesDir, "countries-v4.bin.tmp")
            ctx.assets.open("countries-v4.bin").use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(f)
        }
        f
    }.getOrNull()

    /**
     * Wi-Fi to mobile or back: the engine restarts, so it never shares on a metered network. Any other change of the default network, or
     * of its addresses (a new Wi-Fi, the same Wi-Fi with a new address), is sent to the engine, which suspends and resumes its swarm so its
     * sockets are bound again (2 Dec: a Pixel with a cellular interface stayed connected to nobody until force-stopped).
     */
    private fun watchNetwork() {
        val ctx = app ?: return
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            private var net: Network? = null
            private var addrs: Set<String>? = null
            override fun onAvailable(network: Network) {
                val was = net
                net = network; addrs = null
                if (was != null && was != network) netChanged("default network changed")
            }
            override fun onLinkPropertiesChanged(network: Network, lp: android.net.LinkProperties) {
                val now = lp.linkAddresses.map { it.toString() }.toSet()
                val was = addrs
                addrs = now
                if (network == net && was != null && was != now) netChanged("addresses changed")
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val share = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                synchronized(this@PearsEngine) { if (worklet != null && share != sharing) { halt(); begin(fresh = false) } }
            }
        }
        cm.registerDefaultNetworkCallback(cb)
        watching = cb
    }

    /** Tells the engine the network changed (a restart for metered or not already starts it afresh). Not before it has started. */
    @Synchronized
    private fun netChanged(why: String) {
        val r = rpc ?: return
        if (worklet == null) return
        Log.i("BeachSync", "Mesh: network: $why")
        log("network: $why", kind = Kind.MESH)
        r.request(CMD_NETWORK, JSONObject().put("why", why).toString().toByteArray()) { }
    }

    /** The Swarm screen was opened: the engine looks for the station and neighbours now (it throttles repeats itself). */
    @Synchronized
    fun lookNow() {
        val r = rpc ?: return
        if (worklet == null) return
        r.request(CMD_LOOK_NOW, ByteArray(0)) { }
    }

    private fun metered(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** The phone's mesh identity: 32 random bytes kept in private files, until the identity wizard puts the seed in the Keystore. */
    private fun seed(ctx: Context): String {
        val f = File(ctx.filesDir, "mesh-identity.seed")
        if (!f.exists()) f.writeBytes(ByteArray(32).also { SecureRandom().nextBytes(it) })
        return f.readBytes().joinToString("") { "%02x".format(it) }
    }

    // Command and event numbers on the wire, as in pears/host/worklet.js.
    private const val FIRST_MUSIC_BLOCKS = 5
    private const val OFFLINE_AFTER_MS = 10_000L
    /** The station's name until the directory (hand-off 33) gives each station its own. */
    const val STATION_NAME = "Brocast Radio"
    private const val CMD_HELLO = 1
    private const val CMD_START = 2
    private const val CMD_SUBSCRIBE = 3
    private const val CMD_STOP = 5
    private const val CMD_BLOCK = 6
    private const val CMD_PREFS = 7
    private const val CMD_REACT = 8
    private const val CMD_WANT = 9
    private const val CMD_TIME_ASK = 10
    private const val CMD_TIME_ANSWER = 11
    private const val CMD_NETWORK = 12
    private const val CMD_LOOK_NOW = 13
    private const val EV_STATUS = 100
    private const val EV_BUILT = 102
    private const val EV_WARNING = 103
    private const val EV_FATAL = 104
    private const val EV_CATALOG = 105
    private const val EV_VISUAL = 106
    private const val EV_PHOTO = 107
    private const val EV_TIME_REQUEST = 108
    private const val EV_TIME_ANSWER = 109
}
