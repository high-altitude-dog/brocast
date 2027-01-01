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
import kotlin.math.roundToLong

/**
 * The Pears engine (pears/host/worklet.js) in a bare-kit worklet, spoken to over bare-rpc as in docs/engine-api.md. Given a station's key, it
 * fetches the library over the mesh into [LibraryStore]'s folder, where [LocalSupply] plays it unchanged, and shares what it holds. It runs on
 * its own threads and never touches the audio thread.
 *
 * On a metered network it's receive-only (nothing announced, each block cleared once it's in the built file): sharing on mobile data needs the
 * listener's opt-in, which isn't built yet. On a hotspot, or giving one, it also shares with the phones on that Wi-Fi and nobody else ([near]; question 15).
 * A change between Wi-Fi and mobile restarts it.
 *
 * Not yet (pears-spike-results.md, "What the main app needs"): the health gate and version slots, and MeshSupply for playing a set before it's whole.
 */
/**
 * One live peer, from the engine's status. [path] is lan, direct, punched or relayed (null if not yet known). [country] (hand-off 38) is an
 * ISO code, `hidden` (the peer doesn't allow it) or `unknown` (relayed, or not in the table); null from an engine that doesn't say.
 */
/** One reaction as the engine saw it: the sender's short key, the emoji (0–5), how long ago in ms, and whether it was this phone's. */
class Reaction(val key8: String, val emoji: Int, val agoMs: Long, val mine: Boolean)

/** Who sent a room message: the key its connection proved, the derived nym of that key, and its address on this Wi-Fi. */
class RoomFrom(val key: String, val nym: String?, val host: String)

class MeshPeer(
    val key: String, val station: Boolean, val path: String?, val toYouKbps: Int, val fromYouKbps: Int, val country: String? = null, val rxBytes: Long = 0L,
    // Swarm listener details (hand-off 46): their nym once its signature checks out, versions and holding from their hello, round trip, when they connected.
    val txBytes: Long = 0L, val nym: String? = null, val verified: Boolean = false, val app: String? = null, val engineVersion: String? = null,
    val heldPct: Int? = null, val rttMs: Int? = null, val connectedAtMs: Long? = null,
    /** What a person was called before 27 Dec 2026 (docs/nym.md); null for a station or a keeper. */
    val was: String? = null,
) {
    val countryCode get() = country?.takeIf { it.length == 2 }
}

/**
 * First listen and the mesh moments (hand-offs 35 and 36), timed from the engine's phases on its event thread. [stageS] holds each stage's
 * time in seconds from the engine's start, null until it's done: finding the station, getting the set list, first music, rest of the sets.
 * First music is the next 5 s to be heard (the first 5 blocks held, until flowtime says what's due).
 */
class MeshMoments(
    val startedMs: Long, val stageS: List<Double?>, val elapsedS: Double, val heldPct: Int,
    val stationOfflineSinceMs: Long?, val allRelayed: Boolean, val musicOnPhone: Boolean = false,
) {
    /** First listen is over once the first music arrives, or straight away when the set due now is already on the phone. */
    val firstMusicDone get() = stageS[2] != null || musicOnPhone
}

/** How far the music on the phone reaches from the playhead, parts of sets included, and the set the first missing block is in (null: none due). */
class MeshBuffer(val aheadS: Long, val setId: String?)

/**
 * Storage for the station's music (BL-195, pears/engine/space.js). [state]: ok; full (under 500 MB free on the phone: nothing is fetched); or
 * limit ([heldBack] sets don't fit in [limitBytes], until the listener allows more: [PearsEngine.allowSpace]). [needBytes] is for all its sets.
 */
class MeshSpace(val state: String, val needBytes: Long, val limitBytes: Long, val heldBack: Int)

/** What the screens show of the mesh, parsed once per status (once a second). Null while the engine isn't running. */
/** [sharing]: it passes music on, to anybody or, with [near], to the phones on this hotspot only. */
class MeshView(val nym: String, val listeners: Int, val peers: List<MeshPeer>, val foundNotConnected: Int, val upBytes: Long, val downBytes: Long, val sharing: Boolean, val counted: Boolean = true, val moments: MeshMoments? = null, val countrySource: String? = null,
    /** Silent reactions (hand-off 53): the last minute's count per emoji, and the last 5 s one by one. */
    val reactCounts: IntArray = IntArray(6), val reactRecent: List<Reaction> = emptyList(),
    /** Our own country (hand-off 71), only when Show my country is on; null when unknown. Never from GPS. */
    val ownCountry: String? = null,
    /** Null until the engine knows what's due (flowtime and the set list). */
    val buffer: MeshBuffer? = null, val space: MeshSpace? = null,
    /** Whether the station is on air (h73 §6), the listeners heard of and not connected to, and the countries of those who show theirs. */
    val air: StationAir? = null, val heardOf: Int = 0, val heardCountries: List<Pair<String, Int>> = emptyList(),
    /** The station has named the key that would take over from it (docs/station-keys.md). */
    val nextNamed: Boolean = false,
    /** Others can find this phone by the station or its set list now (engine/policy.js announcing). */
    val announcing: Boolean = false,
    /** Bytes of music and visuals since the engine started, by its kinds of source (engine/cost.js). */
    val from: Map<String, Long> = emptyMap(), val near: Boolean = false,
    /** What this phone was called before 27 Dec 2026 (docs/nym.md). */
    val was: String? = null) {
    val stations get() = peers.filter { it.station }
    val listenerPeers get() = peers.filter { !it.station }
    /** Other listeners: the estimate counts this phone too unless it's switched out of the count. */
    val others get() = maxOf(0, if (counted) listeners - 1 else listeners)

    companion object {
        fun airOf(s: JSONObject, linked: Boolean): StationAir? = s.optJSONObject("station")?.let { st ->
            // A heartbeat this phone can't place in time yet has no age; live is null for a station that gives none.
            stationAir(linked, if (st.isNull("live") || st.isNull("beatAgoS")) null else st.optLong("beatAgoS"), st.optString("beatFrom") == "station", st.optBoolean("off"), if (st.isNull("backAt")) null else st.optLong("backAt").takeIf { it > 0 })
        }

        fun of(s: JSONObject, all: Boolean, counted: Boolean = true, moments: MeshMoments? = null): MeshView {
            val near = !all && s.optBoolean("sharesNear"); val sharing = all || near
            val sw = s.optJSONObject("swarm")
            val list = sw?.optJSONArray("peers")
            val peers = (0 until (list?.length() ?: 0)).map { i ->
                val p = list!!.getJSONObject(i)
                MeshPeer(p.optString("key"), p.optString("role") == "station-seed", p.optString("path").ifEmpty { null }?.takeIf { it != "null" }, p.optInt("toYouKbps"), p.optInt("fromYouKbps"), p.optString("country").ifEmpty { null }, p.optLong("rxBytes"),
                    p.optLong("txBytes"), p.optString("nym").takeIf { !p.isNull("nym") && it.isNotEmpty() }, p.optBoolean("verified"),
                    p.optString("app").takeIf { !p.isNull("app") && it.isNotEmpty() }, p.optString("engineVersion").takeIf { !p.isNull("engineVersion") && it.isNotEmpty() },
                    if (p.isNull("heldPct") || !p.has("heldPct")) null else p.optInt("heldPct"), if (p.isNull("rttMs") || !p.has("rttMs")) null else p.optInt("rttMs"),
                    if (p.isNull("connectedAt") || !p.has("connectedAt")) null else p.optLong("connectedAt"),
                    p.optString("was").takeIf { !p.isNull("was") && it.isNotEmpty() })
            }
            val today = s.optJSONObject("ledger")?.optJSONObject("today")
            return MeshView(
                s.optJSONObject("me")?.optString("nym").orEmpty(), s.optJSONObject("listeners")?.optInt("estimate") ?: 0, peers,
                sw?.optInt("foundNotConnected") ?: 0, today?.optLong("upBytes") ?: 0L, today?.optLong("downBytes") ?: 0L, sharing, counted, moments,
                s.optJSONObject("countries")?.optString("source")?.ifEmpty { null },
                s.optJSONObject("reactions")?.optJSONArray("counts")?.let { a -> IntArray(6) { a.optInt(it) } } ?: IntArray(6),
                s.optJSONObject("reactions")?.optJSONArray("recent")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { r -> Reaction(r.optString("k"), r.optInt("e"), r.optLong("ago"), r.optBoolean("mine")) } } }.orEmpty(),
                s.optJSONObject("me")?.takeIf { !it.isNull("country") }?.optString("country")?.takeIf { it.length == 2 && counted },
                s.optJSONObject("buffer")?.let { b -> MeshBuffer(b.optLong("aheadSec"), if (b.isNull("setId")) null else b.optString("setId")) },
                s.optJSONObject("space")?.let { MeshSpace(it.optString("state"), it.optLong("needBytes"), it.optLong("limitBytes"), it.optInt("heldBack")) },
                airOf(s, peers.any { it.station }), s.optJSONObject("listeners")?.optInt("heardOf") ?: 0,
                s.optJSONObject("countries")?.optJSONObject("heard")?.let { h -> h.keys().asSequence().filter { Regex("^[A-Z]{2}$").matches(it) }.map { it to h.optInt(it) }.toList() }.orEmpty()
                    .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first }),
                s.optJSONObject("station")?.optBoolean("next") == true,
                s.optJSONObject("announce")?.let { it.optBoolean("station") || it.optBoolean("catalog") } == true,
                sw?.optJSONObject("from")?.let { f -> f.keys().asSequence().associateWith { f.optLong(it) } }.orEmpty(), near,
                s.optJSONObject("me")?.optString("was")?.takeIf { it.isNotEmpty() },
            )
        }
    }
}

/**
 * Blossom on this phone (h73 §9), from the engine's status: on or off and why, what it has fetched, the server sending now (null when none)
 * and the last chunk's server, size and time. [lastAtMs] is the wall clock (the engine's Date.now), for "a moment ago" only.
 */
class BlossomView(
    val enabled: Boolean, val why: String, val bytes: Long, val blocks: Int, val activeHost: String?, val activeSetId: String?,
    val lastHost: String?, val lastBytes: Long, val lastMs: Long, val lastAtMs: Long,
) {
    /** The last chunk's rate in bytes a second, or 0 when unknown. */
    val lastRate get() = if (lastMs > 0) lastBytes * 1000.0 / lastMs else 0.0

    companion object {
        fun of(b: JSONObject?): BlossomView? {
            b ?: return null
            val a = b.optJSONObject("active")
            val l = b.optJSONObject("last")
            fun str(o: JSONObject?, k: String) = o?.takeIf { !it.isNull(k) }?.optString(k)?.ifEmpty { null }
            return BlossomView(b.optBoolean("enabled"), b.optString("why"), b.optLong("bytes"), b.optInt("blocks"), str(a, "host"), str(a, "id"),
                str(l, "host"), l?.optLong("bytes") ?: 0L, l?.optLong("ms") ?: 0L, l?.optLong("at") ?: 0L)
        }
    }
}

/**
 * What the station says about Blossom in its signed catalog (h73 §9, station page): whether its audio is marked freely distributable, the
 * licence and attribution, and its servers' domains. [free] false: "not used".
 */
class StationBlossom(val free: Boolean, val licence: String?, val attribution: String?, val servers: List<String>, val offered: Int) {
    companion object {
        fun of(b: JSONObject?): StationBlossom? {
            b ?: return null
            val hosts = b.optJSONArray("servers")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { Regex("^[a-z0-9.-]{1,253}$").matches(it) } }.orEmpty()
            fun str(k: String) = b.takeIf { !it.isNull(k) }?.optString(k)?.ifEmpty { null }
            return StationBlossom(b.optBoolean("free"), str("licence")?.take(64), str("attribution")?.take(200), hosts, b.optInt("offered"))
        }
    }
}

/** A licence's short name for the station page: "CC BY 4.0" from "CC-BY-4.0"; other ids as they are. */
fun licenceName(spdx: String?): String? = spdx?.let { id ->
    Regex("^CC-(BY(?:-SA|-NC|-ND|-NC-SA|-NC-ND)?)-(\\d\\.\\d)$").find(id)?.let { m -> "CC " + m.groupValues[1].replace('-', ' ') + " " + m.groupValues[2] }
        ?: if (id == "CC0-1.0") "CC0" else id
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
    /** What was said in that room, as the station passed it on (pears/engine/talk.js); null if it never did. */
    var talk by androidx.compose.runtime.mutableStateOf<Talk?>(null)
        private set
    /** Blossom on this phone, from each status; null while the engine isn't running (h73 §9). */
    var blossom by androidx.compose.runtime.mutableStateOf<BlossomView?>(null)
        private set
    /** The playing station's Blossom offer, from its signed catalog; null before the first catalog. */
    var stationBlossom by androidx.compose.runtime.mutableStateOf<StationBlossom?>(null)
        private set
    /** Privacy mode (not counted as a listener): Blossom is off and greyed (h73 §9). */
    val privacy get() = !counted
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
    /** On mobile data: the networks of the Wi-Fi this phone is on or gives out, whose phones it shares with. Empty: it only receives. */
    @Volatile private var near: List<String> = emptyList()
    private var nearAt = 0L
        private set

    private var key = ""
    /** The station this phone listens to (hex), or null. */
    val stationKeyNow: String? get() = key.ifEmpty { null }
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
        if (k == key && counted == !privacy && (worklet != null || k.isEmpty())) { ensure("open"); return }
        HiddenStations.load(ctx); HiddenStations.show(ctx, k)   // chosen again, by its code: not hidden any more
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
        startWatchdog()
    }

    // BL-174: an engine that died (fatal event, a failed start, no status any more) kept `worklet` set, so a later open's use() found the
    // same key "running" and did nothing: no mesh until a force-stop. Liveness only: the station's presence plays no part (peers carry it).
    @Volatile private var begunAt = 0L       // uptime of the last begin()
    @Volatile private var startSentAt = 0L   // uptime START went out (after the folder move); 0 before
    @Volatile private var subscribed = false
    @Volatile private var lastAliveAt = 0L   // uptime of the last status event
    @Volatile private var dead: String? = null
    @Volatile private var rejoinedAt = 0L

    /** Restarts the engine for the current key if it isn't alive. Cheap; called on every app open/resume and by the watchdog. */
    @Synchronized
    fun ensure(why: String) {
        val k = key
        if (k.isEmpty() || !Regex("^[0-9a-f]{64}$").matches(k) || app == null || library == null) return
        val now = android.os.SystemClock.uptimeMillis()
        val reason = when {
            worklet == null -> "not running"
            dead != null -> dead
            subscribed && now - lastAliveAt > STALE_MS -> "no status for ${(now - lastAliveAt) / 1000} s"
            !subscribed && startSentAt == 0L && now - begunAt > START_MS && helloless -> "no answer to hello"
            !subscribed && startSentAt > 0L && now - startSentAt > START_MS -> "start not answered"
            else -> null
        } ?: return
        if (rejoinedAt != 0L && now - rejoinedAt < REJOIN_GAP_MS) return
        rejoinedAt = now
        Log.i("Brocast", "Mesh: rejoin ($why: $reason)")
        log("Mesh: rejoin ($why: $reason)", "", Kind.MESH)
        halt()
        begin()
        if (watching == null) watchNetwork()
    }
    @Volatile private var helloless = true

    private var watchdog: kotlinx.coroutines.Job? = null
    private fun startWatchdog() {
        if (watchdog?.isActive == true) return
        watchdog = scope.launch {
            var last = android.os.SystemClock.uptimeMillis()
            while (true) {
                kotlinx.coroutines.delay(WATCH_MS)
                val now = android.os.SystemClock.uptimeMillis()
                // A late tick means the process was frozen or asleep: its status gap says nothing about the engine, so start the count again.
                if (now - last > 2 * WATCH_MS) { lastAliveAt = now; if (startSentAt > 0L) startSentAt = now; begunAt = now }
                else ensure("watchdog")
                last = now
            }
        }
    }

    /** [fresh] is false for a restart on a network change: first listen keeps its stages, so its card doesn't come back. */
    @Synchronized
    private fun begin(fresh: Boolean = true) {
        val ctx = app ?: return
        val lib = library ?: return
        if (Moved.shut(ctx)) return   // the name and the station are the new app's now (MovePlan.kt)
        endFinder()   // it has the list's file open
        error = null
        dead = null; subscribed = false; startSentAt = 0L; helloless = true
        begunAt = android.os.SystemClock.uptimeMillis(); lastAliveAt = begunAt
        sharing = !metered(ctx); near = if (sharing) emptyList() else nearNets(ctx)
        Log.i("Brocast", "Mesh: start station=${key.take(8)} relay=${ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).getString("relay", "")?.take(8)} sharing=$sharing near=${near.size}")
        if (fresh) {
            startBoot = android.os.SystemClock.elapsedRealtime(); startWallMs = System.currentTimeMillis()
            listFor = ""; stages.fill(null); stationSeen = false; stationGoneAt = null; offlineSinceMs = null
        }
        // Borrowed time's UDP server, bound for the station session only (a network change restarts it on the new Wi-Fi).
        PeerTime.log = { t, d -> log(t, d, Kind.MESH) }
        ReleaseNews.load(ctx)
        if (!ReleaseNews.off(ReleaseNews.TIME)) PeerTime.startServer(ctx)
        val w = Worklet(ctx)
        w.start("engine.bundle")   // from the app's assets
        val io = Ipc(w)
        lateinit var rp: Rpc
        rp = Rpc({ bytes -> scope.launch { io.write(bytes) } }, ::onEvent) { id, cmd, body -> onRequest(rp, id, cmd, body) }
        worklet = w; ipc = io; rpc = rp
        scope.launch { io.data.collect { rp.feed(it) } }
        val store = File(ctx.filesDir, "mesh-store").apply { mkdirs() }
        call(CMD_HELLO, JSONObject().put("api", JSONArray().put(1)).put("host", JSONObject().put("app", "beachsync-proto"))) {
            helloless = false
            lib.awaitFolder()
            startSentAt = android.os.SystemClock.uptimeMillis()   // the old app folder's files are moved into Music/Brocast first; this runs off the main thread
            Identity.forStart(ctx, { op, body, answer -> call(CMD_MINE, body.put("op", op), answer) }) { seed -> call(CMD_START, JSONObject()
                .put("seed", seed).put("stationKey", key).put("profile", "balanced").put("share", sharing).put("metered", !sharing).put("near", JSONArray(near)).put("count", counted)
                .put("showCountry", showCountry).put("countryTable", countryTable(ctx)?.path)
                .put("blocked", refused()).put("app", appVersion(ctx)).put("appCode", BuildConfig.VERSION_CODE).put("orbits", OrbitStore.ON)
                .put("blossom", BlossomHttp.useServers(ctx))   // Use Blossom servers; the engine adds Privacy mode itself (count: false)
                .apply { spaceAllowed(ctx, key).takeIf { it > 0 }?.let { put("storageLimitBytes", it) } }
                .apply { ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).getString("relay", "")?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }?.let { put("relayThrough", it) } }
                .apply { if (!ReleaseNews.off(ReleaseNews.OWN_STATION)) OwnStation.forStart(ctx)?.let { put("mine", it) } }   // the listener's own station: on air again if it was
                .apply { if (BuildConfig.DHT.isNotEmpty()) put("bootstrap", JSONArray(listOf(BuildConfig.DHT))) }
                .put("dirs", JSONObject().put("store", store.path).put("music", lib.folder.path))) {
                call(CMD_SUBSCRIBE, JSONObject().put("hz", 1)) {
                    lastAliveAt = android.os.SystemClock.uptimeMillis(); subscribed = true
                    if (!ReleaseNews.off(ReleaseNews.OWN_STATION)) OwnStation.engineUp(ctx)
                    if (finding) call(CMD_FIND, JSONObject().put("on", true)) {}   // the engine restarted with the list open
                }
            } }
        }
    }

    /** The listener has another identity (Identity.kt): the engine starts again with it, if it runs. The sets on the phone play on meanwhile. */
    @Synchronized
    fun newIdentity() {
        if (worklet == null) return
        log("This phone has another name now: ${Identity.nym}", "The mesh engine starts again with the new identity.", Kind.MESH)
        halt()
        begin(fresh = false)
    }

    /** A line for the event log from the app's other parts. */
    fun note(text: String, detail: String) = log(text, detail, Kind.MESH)

    @Synchronized
    fun stop() {
        watching?.let { cb -> app?.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
        watching = null
        halt()
        key = ""
        chat = null
        talk = null
        stationBlossom = null
        library?.meshKey = ""
    }

    /** The worklet only: the engine gets the API's 2 s to close its connections, then the worklet ends. */
    @Synchronized
    private fun halt() {
        PeerTime.stopServer()
        val w = worklet ?: return
        val r = rpc
        worklet = null; ipc = null; rpc = null; status = null; view = null; sentOffsetMs = null; blossom = null; sentDueAt = 0L; subscribed = false
        OwnStation.take(null)
        r?.request(CMD_STOP, ByteArray(0)) { }
        scope.launch { kotlinx.coroutines.delay(2000); w.terminate() }
    }

    private fun onEvent(ev: Int, body: ByteArray) {
        // Borrowed flowtime: the boot clock first, before anything else, so t2 and t4 sit as close as possible to the message's arrival.
        if (ev == EV_TIME_REQUEST || ev == EV_TIME_ANSWER) { onTime(ev, body); return }
        if (ev == EV_ROOM) { runCatching { val j = JSONObject(String(body)); val b = android.util.Base64.decode(j.getString("b"), android.util.Base64.DEFAULT); val who = RoomFrom(j.optString("k"), j.optString("nym").takeIf { !j.isNull("nym") && it.isNotEmpty() }, j.optString("h").removePrefix("::ffff:")); roomEars.forEach { f -> runCatching { f(b, who) } } }; return }
        val text = String(body)
        when (ev) {
            EV_STATUS -> JSONObject(text).let { s -> lastAliveAt = android.os.SystemClock.uptimeMillis(); status = s; pushClockOffset(); pushDue(); lookNear(); app?.let(StopNews::carry); blossom = BlossomView.of(s.optJSONObject("blossom")); askTime(s); view = MeshView.of(s, sharing, counted, moments(s)); library?.meshProgress(s); app?.let { a -> view?.let { v -> KeptLedger.update(a, v, library); org.beachsync.proto.ui.StationQuiet.tick(a, key, v) } } }
            EV_CATALOG -> { Log.i("Brocast", "Mesh: catalog edition ${JSONObject(text).opt("edition")}"); chat = chatLink(JSONObject(text).optString("chat")); stationBlossom = StationBlossom.of(JSONObject(text).optJSONObject("blossom")); JSONObject(text).optJSONObject("library")?.let { l ->
                // A station's malformed list must not take the app down: the catalog is kept on the phone, so it would do so again at every open.
                runCatching { library?.fromMesh(l.toString()); listFor = key; app?.let { a -> library?.let { StationNames.take(a, key, it.stationName) } } }.onFailure { log("The station's set list couldn't be read", it.toString(), Kind.ERROR); Log.w("Brocast", "Mesh: library list refused: $it") }
            } }
            EV_MINE -> OwnStation.take(JSONObject(text))
            EV_TALK -> talk = JSONObject(text).optJSONObject("talk")?.let { t ->
                val a = t.optJSONArray("messages") ?: JSONArray()
                Talk(t.optLong("n"), (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { m -> Spoken(m.optLong("s"), m.optLong("at"), m.optString("by"), m.optString("t"), m.optInt("e") == 1) } })
            }
            EV_HANDOVER -> app?.let { Handover.event(it, JSONObject(text)) }
            EV_RELEASE -> app?.let { ReleaseNews.take(it, JSONObject(text)) }
            EV_ORBITS -> app?.let { OrbitStore.take(it, android.util.Base64.decode(JSONObject(text).getString("body"), android.util.Base64.DEFAULT)) }
            EV_STATIONS -> if (finding) StationList.take(JSONObject(text))
            EV_BUILT -> library?.meshBuilt()
            EV_VISUAL -> JSONObject(text).optString("setId").let { Log.i("Brocast", "Mesh: visual for $it built"); library?.visualArrived(it) }
            EV_PHOTO -> library?.photosArrived()
            EV_SUCCESSOR -> JSONObject(text).let { j ->
                val from = j.optString("from"); val to = j.optString("to")
                if (from == key && Regex("^[0-9a-f]{64}$").matches(to)) {
                    if (successorLogged != to) { successorLogged = to; log("The station moved to a new key: ${j.optString("nym")}", "Its next key, named in its signed record, has taken over (docs/station-keys.md). ${from.take(8)} to ${to.take(8)}.") }
                    onSuccessor?.invoke(from, to, j.optBoolean("foretold"))
                }
            }
            EV_REACTION -> ReactLog.heard(app, JSONObject(text))
            EV_WARNING -> {
                Log.w("Brocast", "Mesh: $text")
                // Conn trace lines (peer, path, outcome) and edition sources go to the events CSV as well as logcat.
                val tr = if (text.contains("\"code\":\"TRACE\"")) runCatching { JSONObject(text).optString("text") }.getOrDefault("") else ""
                if (tr.startsWith("conn ") || tr.startsWith("edition ") || tr.startsWith("dial-back")) log("Mesh: " + tr, "", Kind.MESH)
            }
            EV_FATAL -> {
                error = JSONObject(text).optString("text").lineSequence().firstOrNull() ?: "engine stopped"; Log.e("Brocast", "Mesh: $text")
                dead = "fatal: $error"   // the watchdog restarts it
                log("Mesh engine stopped: $error", "Bare worklet sent a fatal event; mesh blocks stop until it restarts. Engine text: ${text.take(400)}", Kind.ERROR)
            }
        }
    }

    /** The station's next key took over, checked by the engine: (from, to, whether this phone knew of it well before). MainActivity follows; the engine tells again every 10 min until it does. */
    @Volatile var onSuccessor: ((String, String, Boolean) -> Unit)? = null
    private var successorLogged: String? = null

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
            "blocks held $held of $total; first music needs $FIRST_MUSIC_S s from the playhead; ${"%.1f".format(t)} s since the engine started"
        if (n != meshPeers || relayed != meshRelayed) {
            if (meshPeers >= 0) log("Mesh peers: $n (${stationsUp} station, $listeners listeners, $relayed relayed)", how())
            meshPeers = n; meshRelayed = relayed
        }
        if (stages[0] == null && phase != "finding station" && phase.isNotEmpty()) stages[0] = t
        if (stages[1] == null && (phase == "fetching" || allHeld)) stages[1] = t
        if (stages[2] == null && stages[1] != null && (allHeld || (s.optJSONObject("buffer")?.let { it.optLong("aheadSec") >= FIRST_MUSIC_S } ?: (held >= FIRST_MUSIC_BLOCKS)))) {
            stages[2] = t; log("Started $STATION_NAME in ${"%.1f".format(t)} s", how())
        }
        if (stages[3] == null && allHeld) { stages[3] = t; if (total > 0) log("All sets held · ${t.roundToLong()} s", how()) }
        // The station counts as offline once it's been gone 10 s while listeners still carry the music; the log says when it's back. Its heartbeat,
        // through any listener, says that it's there: most phones of a large mesh never connect to it. Then it's gone 6 min after the last one (h73 §6).
        val air = MeshView.airOf(s, stationsUp > 0)
        // Also when this phone has never reached it (28 Nov: a fresh phone gets the station's record and sets from peers alone): peers on
        // this station are the mesh, so it's connected, from listeners.
        if (stationsUp > 0 || air?.there == true) {
            offlineSinceMs?.takeIf { stationSeen }?.let { since -> log("The station is back. Listeners carried it for ${maxOf(1L, (System.currentTimeMillis() - since) / 60_000L)} min.", how()) }
            stationSeen = true; stationGoneAt = null; offlineSinceMs = null
        } else if (listeners > 0) {
            val gone = stationGoneAt ?: nowBoot.also { stationGoneAt = it }
            if (offlineSinceMs == null && nowBoot - gone >= OFFLINE_AFTER_MS) offlineSinceMs = System.currentTimeMillis() - maxOf(nowBoot - gone, if (air?.state == OnAir.AWAY) (air.agoS ?: 0L) * 1000 else 0L)
        }
        val pct = if (total > 0) 100 * held / total else if (allHeld) 100 else 0
        // The set due now is already whole on the phone (from an earlier listen): nothing to wait for, whatever the mesh is doing.
        val onPhone = library?.let { l -> shownAt(l.editions, l.dMs, System.currentTimeMillis() * 1_000_000L)?.first?.let { l.file(it.id).exists() } } == true
        return MeshMoments(startWallMs, stages.toList(), t, pct, offlineSinceMs, n > 0 && relayed == n, onPhone)
    }

    /** The station whose own set list is in the library. Until it's here, the library still holds the list of the station before. */
    @Volatile var listFor = ""
        private set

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
            res.fold({ ok(if (it.isEmpty()) JSONObject() else JSONObject(String(it))) }, {
                error = "command $cmd: ${it.message}"; Log.w("Brocast", "Mesh: $error")
                if (cmd == CMD_HELLO || cmd == CMD_START || cmd == CMD_SUBSCRIBE || cmd == CMD_MINE) dead = error   // the engine never got going: the watchdog restarts it
            })
        }
    }

    /**
     * The engine's own requests (worklet.js HOST): Blossom's HTTPS GET/HEAD, off the main thread. Refused in Privacy mode and with "Use
     * Blossom servers" off, whatever the engine asked.
     */
    private fun onRequest(rp: Rpc, id: Int, cmd: Int, body: ByteArray) {
        if (cmd != HOST_HTTP) { rp.respondError(id, "unknown host command $cmd", "BAD_REQUEST"); return }
        val ctx = app
        val allowed = ctx != null && counted && BlossomHttp.useServers(ctx) && !ReleaseNews.off(ReleaseNews.BLOSSOM)
        scope.launch {
            try { rp.respond(id, BlossomHttp.request(body, allowed)) }
            catch (e: BlossomHttp.Refused) { rp.respondError(id, e.message ?: "refused", e.code) }
            catch (e: Exception) { rp.respondError(id, (e.message ?: e.javaClass.simpleName).take(200), "HTTP_FAILED") }
        }
    }

    /** Settings › Data and sharing › Use Blossom servers: saved, and sent to the engine at once (no restart). */
    fun setUseBlossom(ctx: Context, on: Boolean) {
        BlossomHttp.setUseServers(ctx, on)
        if (worklet != null) call(CMD_PREFS, JSONObject().put("blossom", on)) {}
    }

    /** The listener lets this station's music take [bytes] of storage: kept for this station, and sent to the engine at once. */
    fun allowSpace(ctx: Context, bytes: Long) {
        ctx.getSharedPreferences("mesh", Context.MODE_PRIVATE).edit().putLong("space:$key", bytes).apply()
        if (worklet != null) call(CMD_PREFS, JSONObject().put("storageLimitBytes", bytes)) {}
    }

    /** What the listener has allowed station [k], in bytes, or 0 for the engine's own limit. */
    private fun spaceAllowed(ctx: Context, k: String) = ctx.getSharedPreferences("mesh", Context.MODE_PRIVATE).getLong("space:$k", 0L)

    private var sentDueAt = 0L
    /**
     * Every 5 s, which sets are due and when (Blossom's hedge: a block needed within the hedge window): the set at the ear and the next two,
     * each as seconds until its first second is heard (negative while it plays). From flowtime and the library's timeline; nothing without
     * flowtime.
     */
    private fun pushDue() {
        val lib = library ?: return
        val t = android.os.SystemClock.elapsedRealtime()
        if (worklet == null || t - sentDueAt < 5_000L) return
        val utc = FlowTime.fit()?.utcAt(Session.nowBoot()) ?: return
        sentDueAt = t
        val eds = lib.editions
        val due = JSONArray()
        playingAt(eds, lib.dMs, utc)?.let { (item, off) -> due.put(JSONObject().put("id", item.id).put("inS", -off)) }
        // On mobile data the engine fetches 2 hours ahead and no more (engine/order.js), so it has to know every set in them; else the next two are enough.
        upNextAt(eds, lib.dMs, utc, if (sharing) 2 else 12).forEachIndexed { i, n ->
            val inS = (n.heardNs - utc) / 1_000_000_000L
            if (i < 2 || inS < 7_200L) due.put(JSONObject().put("id", n.item.id).put("inS", inS))
        }
        call(CMD_PREFS, JSONObject().put("due", due)) {}
    }

    /** Borrowed flowtime (PeerTime): each status, ask the connected peers while this phone has no fit of its own. */
    private fun askTime(s: JSONObject) {
        if (worklet == null || ReleaseNews.off(ReleaseNews.TIME)) return
        val peers = s.optJSONObject("swarm")?.optJSONArray("peers")?.length() ?: 0
        PeerTime.tick(peers) { id -> call(CMD_TIME_ASK, JSONObject().put("id", id)) {} }
    }

    /** A report of Brocast stopping, which the listener has read and sent, straight to the station (engine/stops.js). [done] gets "kept", "full", "refused", "away" or "silent". */
    fun stopReport(text: String, done: (String) -> Unit) { if (worklet == null) done("away") else call(CMD_STOP_REPORT, JSONObject().put("text", text)) { done(it.optString("r", "silent")) } }

    /**
     * Phones on one Wi-Fi doing something together (engine/room.js: the speaker test, Party here). While anyone listens, short messages from phones connected
     * straight to this one come on the engine's thread, with the key the connection proved and its derived nym. They're a stranger's bytes: check them. Never for timing.
     */
    private val roomEars = java.util.concurrent.CopyOnWriteArrayList<(ByteArray, RoomFrom) -> Unit>()

    fun roomListen(f: (ByteArray, RoomFrom) -> Unit) { roomEars.addIfAbsent(f); roomOpen() }
    fun roomLeave(f: (ByteArray, RoomFrom) -> Unit) { roomEars.remove(f); if (roomEars.isEmpty() && worklet != null) call(CMD_ROOM, JSONObject().put("on", false)) {} }
    /** Again now and then, as an engine that started since has it shut. */
    fun roomOpen() { if (worklet != null && roomEars.isNotEmpty()) call(CMD_ROOM, JSONObject().put("on", true)) {} }
    fun roomSend(b: ByteArray) { if (worklet != null && roomEars.isNotEmpty()) call(CMD_ROOM, JSONObject().put("on", true).put("b", android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP))) {} }

    /** The mesh only finds the lender: an answer is an offer (address, path, UDP port), timed by PeerTime over direct UDP. */
    private fun onTime(ev: Int, body: ByteArray) {
        if (ReleaseNews.off(ReleaseNews.TIME)) return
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
        HiddenStations.load(ctx)
    }

    fun setBlocked(ctx: Context, keys: Set<String>) {
        blocked = keys
        ctx.getSharedPreferences("mesh", Context.MODE_PRIVATE).edit().putStringSet("blocked", keys).apply()
        refuse()
    }

    /** Whom the engine has nothing to do with: blocked listeners, and stations hidden from the lists. */
    private fun refused() = JSONArray(blocked.toList() + HiddenStations.all.map { it.key })
    fun refuse() {
        val b = JSONObject().put("blocked", refused())
        if (worklet != null) call(CMD_PREFS, b) {} else finderRpc?.request(CMD_PREFS, b.toString().toByteArray()) { }
    }

    private fun appVersion(ctx: Context) = "Brocast " + runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()

    // Find a station (BL-026): the engine looks for stations while the screen is open and sends the list (StationList). A listener with no station yet
    // has no engine running, so one is started that does only this.
    @Volatile private var finding = false
    private var finder: Worklet? = null
    private var finderRpc: Rpc? = null

    @Synchronized
    fun find(ctx: Context, on: Boolean) {
        ReleaseNews.load(ctx)
        if (on && ReleaseNews.off(ReleaseNews.FIND)) return
        if (Moved.shut(ctx)) return
        HiddenStations.load(ctx)
        finding = on
        if (!on) StationList.clear()
        if (worklet != null) { if (subscribed) call(CMD_FIND, JSONObject().put("on", on)) {}; return }
        if (!on) { endFinder(); return }
        if (finder != null) return
        val w = Worklet(ctx.applicationContext)
        w.start("engine.bundle")
        val io = Ipc(w)
        lateinit var rp: Rpc
        rp = Rpc({ bytes -> scope.launch { io.write(bytes) } }, ::onEvent) { id, cmd, _ -> rp.respondError(id, "unknown host command $cmd", "BAD_REQUEST") }
        finder = w; finderRpc = rp
        scope.launch { io.data.collect { rp.feed(it) } }
        val store = File(ctx.filesDir, "mesh-store")
        val say = { cmd: Int, body: JSONObject, then: () -> Unit ->
            rp.request(cmd, body.toString().toByteArray()) { r -> r.fold({ then() }, { Log.w("Brocast", "Mesh: looking for stations: ${it.message}") }) }
        }
        say(CMD_HELLO, JSONObject().put("api", JSONArray().put(1))) { say(CMD_FIND, JSONObject().put("on", true).put("blocked", refused()).put("dirs", JSONObject().put("store", store.path)).apply { clockOffsetMs()?.let { put("clockOffsetMs", it) } }) {} }
    }

    @Synchronized
    private fun endFinder() {
        val w = finder ?: return
        val r = finderRpc
        finder = null; finderRpc = null
        r?.request(CMD_STOP, ByteArray(0)) { }
        scope.launch { kotlinx.coroutines.delay(1000); w.terminate() }
    }

    /** Whether the engine runs and has started: then it can open the listener's own station. */
    val up get() = worklet != null && subscribed

    /**
     * The listener's own station (command `mine`, docs/phone-station.md). Making a key and the 24 words need no station tuned in: without an engine, one is
     * started for that alone. Throws Rpc.RpcException with the engine's code, or NOT_STARTED, or TIMEOUT. Never log [body]: it may hold the secret.
     */
    suspend fun mine(ctx: Context, op: String, body: JSONObject = JSONObject()): JSONObject {
        val answer = kotlinx.coroutines.CompletableDeferred<JSONObject>()
        val take = { r: Result<ByteArray> -> r.fold({ answer.complete(if (it.isEmpty()) JSONObject() else JSONObject(String(it))) }, { answer.completeExceptionally(it) }); Unit }
        val bytes = body.put("op", op).toString().toByteArray()
        val alone = op == "new" || op == "words" || op == "secret"
        val r = synchronized(this) { if (up) rpc else null }
        var aside: Worklet? = null
        if (r != null) r.request(CMD_MINE, bytes, take)
        else if (!alone) throw Rpc.RpcException("NOT_STARTED", "the engine isn't running")
        else {
            val w = Worklet(ctx.applicationContext)
            aside = w
            w.start("engine.bundle")
            val io = Ipc(w)
            lateinit var rp: Rpc
            rp = Rpc({ b -> scope.launch { io.write(b) } }, { _, _ -> }) { id, cmd, _ -> rp.respondError(id, "unknown host command $cmd", "BAD_REQUEST") }
            scope.launch { io.data.collect { rp.feed(it) } }
            rp.request(CMD_HELLO, JSONObject().put("api", JSONArray().put(1)).toString().toByteArray()) { h -> h.fold({ rp.request(CMD_MINE, bytes, take) }, { answer.completeExceptionally(it) }) }
        }
        try { return kotlinx.coroutines.withTimeoutOrNull(MINE_MS) { answer.await() } ?: throw Rpc.RpcException("TIMEOUT", "no answer to $op") }
        finally { aside?.let { w -> scope.launch { kotlinx.coroutines.delay(500); w.terminate() } } }
    }

    /** Pass it on (hand-off 53): connect straight to [peer] (a listener's key) and fetch [setId] first. [done] gets whether the engine knows the set. */
    fun want(setId: String, peer: String?, done: (Boolean) -> Unit = {}) {
        if (worklet == null) { done(false); return }
        call(CMD_WANT, JSONObject().put("setId", setId).apply { if (peer != null) put("peer", peer) }) { done(it.optBoolean("known")) }
    }

    /** This phone's own mesh key, once the engine has said. */
    val myKey get() = status?.optJSONObject("me")?.optString("publicKey")?.ifEmpty { null }

    /** Sends a silent reaction (0–5) over the mesh. The engine refuses one sooner than 3 s after the last. */
    fun react(emoji: Int) {
        if (worklet != null && !ReleaseNews.off(ReleaseNews.REACTIONS)) call(CMD_REACT, JSONObject().put("e", emoji).apply { clockOffsetMs()?.let { put("clockOffsetMs", it) } }) {}
    }

    /** Flowtime (NTP or GPS) minus the phone's own clock, in ms, or null before flowtime is ready. Reactions are stamped and checked with it:
     *  the engine refuses one more than 10 min off, so a phone with a wrong clock (no network time) dropped all of them (Motorola, 29 Nov). */
    internal fun clockOffsetMs(): Long? = FlowTime.fit()?.let { it.utcAt(Session.nowBoot()) / 1_000_000L - System.currentTimeMillis() }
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
        Log.i("Brocast", "Mesh: network: $why")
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

    /** A hotspot switched on or off changes no network that Android tells an app about, so it's looked at every 10 s while on mobile data; a change starts the engine again. */
    private fun lookNear() {
        val ctx = app ?: return
        val t = android.os.SystemClock.elapsedRealtime()
        if (sharing || t - nearAt < 10_000L) return
        nearAt = t
        scope.launch {
            val now = nearNets(ctx)
            if (now == near) return@launch
            kotlinx.coroutines.delay(3000)   // not in the middle of the change
            synchronized(this@PearsEngine) { if (worklet != null && !sharing && metered(ctx) && now != near && nearNets(ctx) == now) { halt(); begin(fresh = false) } }
        }
    }

    /** The Wi-Fi this phone is on, if that's where its internet comes from, and the one it gives out. None behind a VPN. */
    private fun nearNets(ctx: Context): List<String> = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val net = cm.activeNetwork; val caps = cm.getNetworkCapabilities(net)
        if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return emptyList()
        val on = if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) cm.getLinkProperties(net)?.linkAddresses.orEmpty().map { it.address.address to it.prefixLength } else emptyList()
        val given = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().filter { it.isUp && wifiName(it.name) }.flatMap { i -> i.interfaceAddresses.map { it.address.address to it.networkPrefixLength.toInt() } }
        (on + given).mapNotNull { (a, bits) -> wifiNet(a, bits) }.distinct().sorted().take(4)
    }.getOrDefault(emptyList())

    private fun metered(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    // Command and event numbers on the wire, as in pears/host/worklet.js.
    private const val FIRST_MUSIC_BLOCKS = 5
    private const val FIRST_MUSIC_S = 5L
    private const val OFFLINE_AFTER_MS = 10_000L
    /** The station's name until the directory (hand-off 33) gives each station its own. */
    /** The station you're on, by the name its own list gives it. */
    val STATION_NAME: String get() = stationKeyNow?.let(StationNames::of) ?: "Brocast Radio"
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
    private const val CMD_FIND = 14
    private const val CMD_MINE = 15
    private const val CMD_ROOM = 16
    private const val CMD_STOP_REPORT = 17
    private const val MINE_MS = 45_000L   // a publish asks the mesh first, up to 10 s
    private const val HOST_HTTP = 200
    private const val EV_STATUS = 100
    private const val EV_BUILT = 102
    private const val EV_WARNING = 103
    private const val EV_FATAL = 104
    private const val EV_CATALOG = 105
    private const val EV_VISUAL = 106
    private const val EV_PHOTO = 107
    private const val EV_TIME_REQUEST = 108
    private const val EV_TIME_ANSWER = 109
    private const val EV_SUCCESSOR = 110
    private const val EV_STATIONS = 111
    private const val EV_MINE = 112
    private const val EV_RELEASE = 113
    private const val EV_ORBITS = 114
    private const val EV_ROOM = 115
    private const val EV_REACTION = 116
    private const val EV_HANDOVER = 117
    private const val EV_TALK = 118
    private const val WATCH_MS = 15_000L
    private const val STALE_MS = 30_000L       // status comes at 1 Hz once subscribed
    private const val START_MS = 60_000L       // hello, or start after the folder move, unanswered this long
    private const val REJOIN_GAP_MS = 30_000L  // at most one rejoin per 30 s, so a failing engine doesn't spin
}
