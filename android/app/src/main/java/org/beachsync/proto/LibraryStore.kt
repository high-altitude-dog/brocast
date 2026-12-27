package org.beachsync.proto

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Process
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Holds the library on the phone and downloads each file once, at low priority and never on the audio thread. On mobile data
 * it fetches only the two files due next. The list is kept too, so the music carries on with no connection at all.
 */
class LibraryStore private constructor(ctx: Context) : Thread("library") {
    private val app = ctx.applicationContext
    // Music/Brocast with All files access, else the app's own folder; chosen once, so it can't change under a running store.
    private val dir = SharedLibrary.dir(app)
    /** Set once what the old app folder held has been moved over, or at once when there was nothing to move. */
    private val moved = java.util.concurrent.CountDownLatch(1)
    private val toMove = SharedLibrary.leftBehind(app)
    /** After a reinstall with a picked folder, the old files are copied back in; the status line says how far it is. */
    private val takeBack = SharedLibrary.choice(app) == SharedLibrary.FOLDER && SharedLibrary.inUse(app)

    /** Waits until the app folder's old files are in [folder]. Call it off the main thread. */
    fun awaitFolder() { moved.await() }
    private val listFile = File(dir, "library.json")

    @Volatile var editions: List<Edition> = emptyList()
    /** Starts of queued editions the station called off before they began (hand-off 41), so a phone that saw one coming can say so. */
    @Volatile var calledOff: Set<Long> = emptySet()
    @Volatile var dMs = 60000L
    /** The station's news bulletin (hand-off 49) from its announcement: null when it hasn't said, name "None" when it chose none. */
    @Volatile var news: StationNews? = null
    /** The station colour (hand-off 43) from its announcement, or null for Lime. */
    @Volatile var colour: StationColourSpec? = null
    /** The station's colour for each beat of the bar, beat one first, "#RRGGBB" ([FireflyPlan]); null when it hasn't chosen four of the 21. */
    @Volatile var firefly: List<String>? = null
    @Volatile var url = ""
    // Snapshot state, not plain fields: Compose skips unchanged inputs, so the Set list button and the cards must see these change.
    var status by androidx.compose.runtime.mutableStateOf("Library not downloaded yet")
    var haveSets by androidx.compose.runtime.mutableIntStateOf(0)
    var totalSets by androidx.compose.runtime.mutableIntStateOf(0)
    /** How much of the file being downloaded has arrived, 0 to 100; -1 when nothing is downloading. */
    var partPct by androidx.compose.runtime.mutableIntStateOf(-1)
    // The set arriving now, for the Receiving box (hand-off 57): its name, bytes so far and in all, and whether listeners are sending it.
    @Volatile var partTitle = ""
    @Volatile var partId = ""
    @Volatile var partBytes = 0L
    @Volatile var partTotal = 0L
    @Volatile var partMesh = false
    @Volatile private var going = true

    /** Moves old files into the chosen folder, and takes back a reinstalled folder's, on a thread of its own, then reads the list, so the screen never waits for it. */
    private fun moveOldFiles() {
        if (toMove.isEmpty() && !takeBack) { SharedLibrary.noteDir(app); moved.countDown(); return }
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            // Take back first: once an earlier install's files are this install's own, the move can replace or skip them.
            try { if (takeBack) SharedLibrary.takeBack(app, dir) { done, all -> status = "Taking back your music: $done of $all files" } } catch (e: Exception) { Log.w("Brocast", "Take back: $e") }
            try { if (toMove.isNotEmpty()) SharedLibrary.migrate(toMove, dir) } catch (e: Exception) { Log.w("Brocast", "Library move: $e") }
            SharedLibrary.noteDir(app)
            try { if (listFile.exists()) { read(listFile.readText()); summarise(null) } } catch (e: Exception) { Log.w("Brocast", "Library file: $e") }
            moved.countDown()
        }, "library-move").start()
    }


    fun file(id: String) = File(dir, "$id.opus")

    /** Where the sets live. The Pears engine builds into it too, through `.building/`, so a set appears whole or not at all. */
    val folder: File get() = dir

    /** A station's key when the library comes over the Pears mesh ([PearsEngine]): then nothing is fetched from the server. Blank means the server. */
    @Volatile var meshKey = ""

    /** The station's library list from its catalog: the same format as the server's library.json. */
    /** What the station calls itself, as its list says it; empty where it doesn't. Show it through [StationNames]. */
    @Volatile var stationName = ""
        private set

    fun fromMesh(text: String) {
        read(text)
        val temp = File(dir, "library.json.tmp")
        temp.writeText(text)
        temp.renameTo(listFile)
        summarise(null)
    }

    /** A set finished building over the mesh. */
    fun meshBuilt() = summarise(null)

    /** The engine's status: how much of the set being built has arrived, for the DOWNLOADING badge. */
    fun meshProgress(status: JSONObject) {
        val sets = status.optJSONObject("library")?.optJSONArray("sets") ?: return
        // The engine fetches from the playhead, so the set it's on is the one with the first block missing; past the sets due, the first one begun.
        val open = (0 until sets.length()).map { sets.getJSONObject(it) }.filter { it.optString("state") == "building" }
        val nextId = status.optJSONObject("buffer")?.takeIf { !it.isNull("setId") }?.optString("setId")
        val building = open.firstOrNull { it.optString("id") == nextId } ?: open.firstOrNull { it.optInt("pct") > 0 } ?: open.firstOrNull()
        partPct = building?.optInt("pct", 0) ?: -1
        if (building != null) {
            partMesh = true
            val item = editions.asSequence().flatMap { it.items.asSequence() }.firstOrNull { it.id == building.optString("id") }
            partId = building.optString("id"); partTitle = item?.title ?: building.optString("title"); partTotal = item?.bytes ?: 0L; partBytes = partTotal * partPct / 100
        }
        if (building == null) summarise(null)
        else {
            val ed = editionAt(editions, System.currentTimeMillis() * 1_000_000L)
            val have = ed?.items?.count { file(it.id).exists() } ?: 0
            if (status.optJSONObject("space")?.optString("state") == "full") this.status = "Not enough free space on this phone"
            else status.optString("phase").let { phase -> this.status = if (phase == "fetching") "Downloading ${have + 1} of ${ed?.items?.size ?: "?"} over the mesh · $partPct%" else "Mesh: $phase" }
        }
    }

    /** The artist photo for a track, copied here by hand for now (the photos stay out of the repo). It may not exist. */
    /** Artists from the server's registry: name and photo version, and which artists each set is by. */
    @Volatile var artists: Map<String, Pair<String, Long>> = emptyMap()
    @Volatile var setArtists: Map<String, List<String>> = emptyMap()
    /** Where each registry artist is from (hand-off 56): ISO codes, at most two. */
    @Volatile var artistCountries: Map<String, List<String>> = emptyMap()

    /** The set's registry artist: name and countries, or null. */
    fun artistOf(itemId: String): Pair<String, List<String>>? = setArtists[itemId]?.firstOrNull()?.let { a -> artists[a]?.let { it.first to (artistCountries[a] ?: emptyList()) } }

    // What is already on the phone shows at once, with no network. After the fields above, which would otherwise start empty again
    // (15 Nov: the artists and photos vanished whenever the server was off).
    init { if (toMove.isEmpty() && !takeBack && listFile.exists()) try { read(listFile.readText()); summarise(null) } catch (e: Exception) { Log.w("Brocast", "Library file: $e") } }
    private val artistDir = File(dir, "artists").apply { mkdirs() }
    private fun artistFile(aid: String, crop: String) = artists[aid]?.let { File(artistDir, "$aid-$crop-${it.second}.jpg") }

    /**
     * The set's photo: its first artist's crop from the registry (1x1 for thumbnails, 9x16 full screen, 16x9 wide; hand-off 28), or a photo copied
     * onto the phone by hand before the registry existed.
     */
    fun photo(id: String, crop: String = "1x1"): File =
        photoRev.intValue.let { setArtists[id]?.firstNotNullOfOrNull { artistFile(it, crop)?.takeIf { f -> f.exists() } } ?: File(dir, "$id.jpg") }

    /** Read by [photo], so a photo the engine writes over the mesh (23 Nov) recomposes whoever shows it. */
    private val photoRev = androidx.compose.runtime.mutableIntStateOf(0)
    fun photosArrived() { photoRev.intValue++ }

    /** The registry's names for the set's artists, joined, or null if it has none. */
    fun artistNames(id: String): String? = setArtists[id]?.mapNotNull { artists[it]?.first?.ifBlank { null } }?.takeIf { it.isNotEmpty() }?.joinToString(" & ")

    /** Which peer sent each block (h58), written by the engine; read with [BlockSources.read]. */
    fun sourcesFile(id: String) = File(dir, "$id.src")
    /** The set's beat and bar grid, saved by [SetBeatAnalyser]. */
    fun beatsFile(id: String) = File(dir, "$id.beats")
    /** The set's sound features at [BeatFeatures.PER_S] frames a second; `.feat` held the older 8-a-second ones. */
    fun featuresFile(id: String) = File(dir, "$id.f32")
    /** The set's bars that aren't 4 beats long ([SetBars]). */
    fun barsFile(id: String) = File(dir, "$id.bars")
    fun oldFeaturesFile(id: String) = File(dir, "$id.feat")
    /** The set's bass pitch classes at [BassChroma.PER_S] frames a second (19 Nov). */
    fun bassFile(id: String) = File(dir, "$id.bass")
    /** The visualiser's files for a set (`viz` or `nodes`), made by the visualiser repo's pipeline; debug builds only use them for now. */
    fun visFile(id: String, ext: String) = File(dir, "$id.$ext")
    /** Whether this phone holds the set's whole visual. Touches the disk, so call it off the UI thread. */
    fun hasVisual(id: String) = visFile(id, "viz").length() > 0 && visFile(id, "nodes").length() > 0

    /** A set's visual (and the renderer's beat grid with it) arrived over the mesh: forget any grid read earlier so the next look finds it. */
    fun visualArrived(id: String) { beatCache.remove(id); beatLooked.remove(id) }

    private val beatCache = java.util.concurrent.ConcurrentHashMap<String, SetBeats>()
    private val beatLooked = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** The set's grid, or null until it's worked out. Cheap enough for every frame: a missing file is looked for again at most every 5 s. */
    fun beats(id: String, fresh: Boolean = false): SetBeats? {
        beatCache[id]?.let { return it }
        val now = android.os.SystemClock.uptimeMillis()
        if (!fresh && now - (beatLooked[id] ?: Long.MIN_VALUE / 2) < 5000) return null
        beatLooked[id] = now
        val f = beatsFile(id)
        return if (f.exists()) SetBeats.decode(f.readText())?.also { g -> g.fixes = readFixes(id); g.bars = runCatching { barsFile(id).takeIf { it.exists() }?.readText()?.let { SetBars.decode(it, g) } }.getOrNull(); beatCache[id] = g } else null
    }

    private fun fixText(l: List<SetBeats.Fix>) = l.joinToString("\n") { "${it.fromW} ${it.toW} ${it.shift}" + if (it.beats == 4) "" else " ${it.beats}" }

    /**
     * A listener's 8-tap bar-1 correction (user, 15 Nov), for the stretch around window [w]; [shift] 0 removes it. [beats]: how many the bars have there; in
     * bars of other than 4 it's kept on this phone, as the station's list has no place for them yet.
     */
    fun addBarFix(id: String, w: Int, shift: Int, beats: Int = 4) {
        if (beats != 4) {
            val g = beats(id, fresh = true) ?: return
            val sp = g.bars?.spans?.firstOrNull { it.metre == beats && w in g.windowOf(it.from.toDouble())..g.windowOf(it.to.toDouble()) } ?: return
            val a = g.windowOf(sp.from.toDouble()); val b = g.windowOf(sp.to.toDouble())
            g.fixes = g.fixes.filter { it.beats != beats || it.toW < a || it.fromW > b } + (if (shift != 0) listOf(SetBeats.Fix(a, b, shift, beats)) else emptyList())
            saveFixes(id, fixText(g.fixes))
            return
        }
        val g = beats(id, fresh = true) ?: return
        val seg = g.segmentOf(w)
        val list = g.fixes.filter { it.beats != 4 || it.toW < seg.first || it.fromW > seg.last } + (if (shift != 0) listOf(SetBeats.Fix(seg.first, seg.last, shift)) else emptyList())
        g.fixes = list
        saveFixes(id, fixText(list))
        android.util.Log.i("SetBeats", "bar fix $id: windows ${seg.first}..${seg.last}, bar 1 on grid beat ${shift + 1}")
        // Shared through the station (user, 15 Nov): every phone gets it, and it's kept to tune the bar finder.
        if (url.isNotEmpty() && meshKey.isEmpty()) Thread({
            try {
                val q = "/barfix?set=$id&grid=${java.net.URLEncoder.encode(SetBeats.HEADER, "UTF-8")}&from=${seg.first}&to=${seg.last}&shift=$shift"
                (URL(url.trimEnd('/') + q).openConnection() as HttpURLConnection).apply { requestMethod = "POST"; connectTimeout = 5000; readTimeout = 5000; doOutput = true; outputStream.close() }
                    .let { c -> android.util.Log.i("SetBeats", "bar fix shared: HTTP ${c.responseCode}"); c.disconnect() }
            } catch (e: Exception) { android.util.Log.w("SetBeats", "bar fix not shared: $e") }
        }, "barfix").apply { isDaemon = true }.start()
    }

    /** Everyone's bar-1 corrections from the station, for grids of this version; they replace this phone's own for those sets. */
    private fun refreshBarFixes() {
        val c = open("/barfixes.json", 0L)
        try {
            if (c.responseCode != 200) return
            val j = JSONObject(c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8))
            for (id in j.keys()) {
                val arr = j.getJSONArray(id)
                val theirs = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("grid") == SetBeats.HEADER }
                    .map { SetBeats.Fix(it.getInt("from"), it.getInt("to"), it.getInt("shift")) }
                // None yet for this grid version: keep this phone's own (carried over from the last version) rather than clear them.
                if (theirs.isEmpty()) continue
                val list = theirs + readFixes(id).filter { it.beats != 4 }
                val text = fixText(list)
                val f = File(dir, "$id.barfix")
                if ((if (f.exists()) f.readText() else "") == text) continue
                f.writeText(text)
                beatCache[id]?.fixes = list
            }
        } finally { c.disconnect() }
    }

    /** On a full phone a correction holds until Brocast closes, and nothing stops. */
    private fun saveFixes(id: String, text: String) { runCatching { File(dir, "$id.barfix").writeText(text) }.onFailure { android.util.Log.w("SetBeats", "bar fix $id not saved: $it") } }

    /** After a set's grid changes version: this phone's corrections re-expressed on the new grid, so each keeps the beat it marked. */
    fun carryBarFixes(id: String, old: SetBeats, new: SetBeats) {
        val before = readFixes(id)
        if (before.isEmpty()) return
        val after = SetBeats.carryFixes(before, old, new)
        saveFixes(id, fixText(after))
        beatCache.remove(id)
        android.util.Log.i("SetBeats", "bar fixes $id carried to ${SetBeats.HEADER}: ${before.size} -> ${after.size} (the rest now agree)")
    }

    private fun readFixes(id: String): List<SetBeats.Fix> = try {
        File(dir, "$id.barfix").takeIf { it.exists() }?.readLines()?.mapNotNull { l -> l.split(' ').takeIf { it.size in 3..4 }?.let { SetBeats.Fix(it[0].toInt(), it[1].toInt(), it[2].toInt(), it.getOrNull(3)?.toInt() ?: 4) } }.orEmpty()
    } catch (_: Exception) { emptyList() }

    private fun read(text: String) {
        val j = JSONObject(text)
        val list = j.getJSONArray("editions")
        val eds = (0 until list.length()).map { e ->
            val ed = list.getJSONObject(e)
            val items = ed.getJSONArray("items")
            Edition(ed.getLong("start_ns"), (0 until items.length()).map { i ->
                val it = items.getJSONObject(i)
                LibraryItem(it.getString("id"), it.optString("title"), it.optString("artist"), it.getLong("seconds"), it.getLong("bytes"), it.getString("sha256"), it.optString("color"))
            }, ed.optInt("n"), ed.optString("message"), ed.optLong("published_ns"), ed.optLong("from_s"))
        }
        // These ids become file names: one that isn't a plain name refuses the whole list, before anything is taken from it, and the last good list stays.
        val ids = eds.flatMap { e -> e.items.map { it.id } } + j.optJSONObject("artists")?.keys()?.asSequence()?.toList().orEmpty() + j.optJSONObject("set_artists")?.keys()?.asSequence()?.toList().orEmpty()
        require(ids.all(::safeName)) { "the list has an id that isn't a plain file name" }
        dMs = j.optLong("D_ms", 60000L)
        editions = eds
        stationName = j.optString("name")
        colour = j.optJSONObject("color")?.let { StationColourSpec(it.optString("hex"), it.optString("prev"), it.optLong("at_ns"), it.optBoolean("tell")) }
        firefly = j.optJSONArray("firefly")?.let { a -> (0 until a.length()).map { a.optString(it) } }?.takeIf { f -> f.size == FireflyPlan.BEATS && f.all { org.beachsync.proto.ui.StationColour.parse(it) != null } }
        news = j.optJSONObject("news")?.let { StationNews(it.optString("choice"), it.optString("name"), it.optString("url")) }
        calledOff = j.optJSONArray("called_off")?.let { c -> (0 until c.length()).map { c.getJSONObject(it).optLong("start_ns") }.toSet() }.orEmpty()
        artists = j.optJSONObject("artists")?.let { a -> a.keys().asSequence().associateWith { k -> a.getJSONObject(k).let { it.optString("name") to it.optLong("v") } } }.orEmpty()
        artistCountries = j.optJSONObject("artists")?.let { a -> a.keys().asSequence().associateWith { k -> a.getJSONObject(k).optJSONArray("countries")?.let { c -> (0 until c.length()).map { c.getString(it) }.filter { it.length == 2 }.take(2) }.orEmpty() } }.orEmpty()
        setArtists = j.optJSONObject("set_artists")?.let { s -> s.keys().asSequence().associateWith { k -> s.getJSONArray(k).let { l -> (0 until l.length()).map { l.getString(it) } } } }.orEmpty()
    }

    override fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        moved.await()
        while (going) {
            if (meshKey.isNotEmpty()) { try { sleep(RETRY_MS) } catch (_: InterruptedException) { }; continue }   // PearsEngine fetches instead
            val done = try { refresh(); try { refreshBarFixes() } catch (e: Exception) { Log.w("Brocast", "bar fixes: $e") }; sync() } catch (e: Exception) { Log.w("Brocast", "Library: $e"); summarise(if (e is java.net.ConnectException || e is java.net.UnknownHostException || e is java.net.SocketTimeoutException || e is java.net.NoRouteToHostException) "waiting for a station" else e.message); false }
            try { sleep(if (done) REFRESH_MS else RETRY_MS) } catch (_: InterruptedException) { }
        }
    }

    private fun refresh() {
        val c = open("/library.json", 0L)
        try {
            if (c.responseCode != 200) return    // an older server, or none: keep what's here
            val text = c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
            read(text)
            val temp = File(dir, "library.json.tmp")
            temp.writeText(text)
            temp.renameTo(listFile)
        } finally { c.disconnect() }
    }

    /** True once every file due is here. */
    private fun sync(): Boolean {
        val now = System.currentTimeMillis() * 1_000_000L
        val edition = editionAt(editions, now - dMs * 1_000_000L) ?: run { status = "The library is empty"; return true }
        val keep = editions.flatMap { it.items }.map { it.id }.toSet()
        // A set's file and its source log (h58, `<id>.src`, written by the engine) go together.
        dir.listFiles()?.forEach { f -> val ext = f.name.substringAfterLast('.', ""); if ((ext == "opus" || ext == "src") && f.name.substringBeforeLast('.') !in keep) f.delete() }
        val n = Math.floorDiv(now - dMs * 1_000_000L - edition.startNs, 1_000_000_000L)
        // Then anything in an edition still to come, so the files are here before it takes over.
        val order = (edition.dueOrder(n) + editions.flatMap { it.items }).distinctBy { it.id }
        val allowed = if (metered()) order.take(MOBILE_FILES) else order
        for (item in allowed) {
            if (!going) return false
            if (!file(item.id).exists()) get(item, edition)
        }
        if (allowed.size == order.size) syncArtists()
        summarise(if (allowed.size < order.size) "waiting for Wi-Fi" else null, edition)
        return allowed.size == order.size
    }

    /** Each artist's three crops, once per photo version (small JPEGs, after the music), and old versions removed. */
    private fun syncArtists() {
        val wanted = HashSet<String>()
        for (aid in artists.keys) for (crop in listOf("1x1", "9x16", "16x9")) {
            val f = artistFile(aid, crop) ?: continue
            wanted.add(f.name)
            if (f.exists() || !going) continue
            try {
                val c = open("/artist/$aid/$crop.jpg", 0L)
                try {
                    if (c.responseCode != 200) continue
                    val tmp = File(artistDir, f.name + ".tmp")
                    c.inputStream.use { input -> FileOutputStream(tmp).use { input.copyTo(it) } }
                    tmp.renameTo(f)
                } finally { c.disconnect() }
            } catch (e: IOException) { return }
        }
        artistDir.listFiles()?.forEach { if (it.name !in wanted && !(it.name.endsWith(".tmp") && System.currentTimeMillis() - it.lastModified() < 60_000)) it.delete() } // a young .tmp is the engine's, mid-write
    }

    private fun get(item: LibraryItem, edition: Edition) {
        if (dir.usableSpace < item.bytes + SPACE_MARGIN) throw IOException("not enough space on this phone")
        val part = File(dir, "${item.id}.part")
        val c = open("/file/${item.id}.opus", part.length())
        try {
            val resumed = c.responseCode == 206
            if (c.responseCode != 200 && !resumed) throw IOException("HTTP ${c.responseCode} for ${item.title}")
            FileOutputStream(part, resumed).use { out ->
                val buf = ByteArray(64 * 1024)
                var last = 0L
                c.inputStream.use { input ->
                    while (going) {
                        val got = input.read(buf)
                        if (got < 0) break
                        out.write(buf, 0, got)
                        val t = SystemClock.elapsedRealtime()
                        if (t - last > 500) {
                            last = t
                            val have = edition.items.count { file(it.id).exists() }
                            partPct = (part.length() * 100 / maxOf(1, item.bytes)).toInt().coerceAtMost(100)
                            partId = item.id; partTitle = item.title; partBytes = part.length(); partTotal = item.bytes; partMesh = false
                            status = "Downloading ${have + 1} of ${edition.items.size} · $partPct%"
                        }
                    }
                }
            }
        } finally { c.disconnect(); partPct = -1 }
        if (!going) return
        if (sha256(part) != item.sha256) {
            part.delete()
            throw IOException("${item.title} didn't download correctly")
        }
        part.renameTo(file(item.id))
    }

    private fun summarise(note: String?, edition: Edition? = editionAt(editions, System.currentTimeMillis() * 1_000_000L)) {
        val total = edition?.items?.size ?: 0
        val have = edition?.items?.count { file(it.id).exists() } ?: 0
        haveSets = have; totalSets = total
        status = when {
            total == 0 -> note ?: if (meshKey.isNotEmpty()) "Waiting for the station's set list" else "Library not downloaded yet"
            have == total -> "All $total on this phone"
            else -> "$have of $total on this phone" + (note?.let { " · $it" } ?: "")
        }
    }

    private fun open(path: String, from: Long): HttpURLConnection {
        val c = URL(url.trimEnd('/') + path).openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 15000
        if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
        return c
    }

    private fun metered(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun sha256(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(1024 * 1024)
            while (true) {
                val got = input.read(buf)
                if (got < 0) break
                d.update(buf, 0, got)
            }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val REFRESH_MS = 300_000L
        private const val RETRY_MS = 30_000L
        private const val MOBILE_FILES = 2
        private const val SPACE_MARGIN = 500L * 1024 * 1024

        @Volatile private var only: LibraryStore? = null

        @Synchronized
        fun get(ctx: Context): LibraryStore = only ?: LibraryStore(ctx).also { only = it; it.moveOldFiles() }

        /** The store if this process has made one, without making it. */
        fun existing(): LibraryStore? = only

        /** Starts or redirects the downloads. Safe to call more than once. */
        @Synchronized
        fun begin(ctx: Context, url: String, meshKey: String = ""): LibraryStore {
            val s = get(ctx)
            s.url = url
            s.meshKey = meshKey.trim().lowercase()
            if (!s.isAlive) s.start() else s.interrupt()
            SetBeatAnalyser.begin(s)
            return s
        }
    }
}

/**
 * Feeds StreamClient from the phone's own files, through the same ring as a server would: the audio thread can't tell the difference.
 * A set still arriving over the Pears mesh plays from the engine's blocks (MeshSupply), the same bytes the built file will hold.
 */
class LocalSupply(private val store: LibraryStore) : BlockSupply {
    override val counts = BlockCounts()
    private val open = HashMap<String, OpusFile>()

    private fun now() = FlowTime.fit()?.utcAt(SystemClock.elapsedRealtimeNanos()) ?: (System.currentTimeMillis() * 1_000_000L)

    // One stream from a fixed start, whatever the edition: a new running order takes over between two segments, not with a restart.
    override fun manifest(): ByteArray {
        if (store.editions.isEmpty()) throw IOException("Library not downloaded yet")
        val now = now()
        val newest = Math.floorDiv(now - STREAM_EPOCH_NS, 1_000_000_000L) - 1
        val heard = Math.floorDiv(now - store.dMs * 1_000_000L - STREAM_EPOCH_NS, 1_000_000_000L)
        val item = segmentAt(store.editions, heard)?.first
        return JSONObject().put("sample_rate", Renderer.RATE).put("channels", 2).put("start_utc_ns", STREAM_EPOCH_NS).put("newest", newest)
            .put("oldest", maxOf(0L, newest - RETAIN)).put("D_ms", store.dMs).put("server_utc_ns", now)
            .put("source", listOfNotNull(item?.title, item?.artist?.ifEmpty { null }).joinToString(" · "))
            .put("block_format", OpusBlock.FORMAT).toString().toByteArray()
    }

    override fun opus(n: Long): ByteArray {
        if (store.editions.isEmpty()) throw IOException("Library not downloaded yet")
        val (item, block) = segmentAt(store.editions, n) ?: return OpusFile.silentBlock().also { counts.silent++; counts.last = "silence" }   // before the first edition
        val f = store.file(item.id)
        if (!f.exists()) return (PearsEngine.block(item.id, block) ?: throw IOException("Downloading ${item.title}")).also { counts.mesh++; counts.last = "mesh" }
        if (open.size > 2 && item.id !in open) { open.values.forEach { it.close() }; open.clear() }
        return open.getOrPut(item.id) { OpusFile(f) }.block(block).also { counts.file++; counts.last = "file" }
    }

    override fun startsFile(n: Long) = segmentAt(store.editions, n)?.second == 0L

    private companion object { const val RETAIN = 120L }
}

/** A station's news choice: "bbc", "npr" or "none", its name, and the feed URL ('' if the station has none set up). */
data class StationNews(val choice: String, val name: String, val url: String)

/** The station colour: hex from the 21, the one before, and the flowtime at the ear when it takes over (hand-off 43). */
data class StationColourSpec(val hex: String, val prev: String, val atNs: Long, val tell: Boolean)
