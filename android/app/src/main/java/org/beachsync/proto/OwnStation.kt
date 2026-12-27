package org.beachsync.proto

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.BatteryManager
import android.os.StatFs
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The listener's own station, on the app's side (docs/phone-station.md; hand-off 72): the picked files made into sets, the station's secret, and
 * publishing, through the engine (pears/engine/publisher.js), which keeps the sets and the running order. The screens (ui/OwnStationScreen.kt) read the
 * state here. All work is on a background thread of its own and coroutines: nothing here touches the audio thread.
 *
 * Files are made ready while the app runs. If it's closed half-way, a set starts again from its file, if Android still lets the app read it.
 */
object OwnStation {
    enum class Step { WAITING, READING, CONVERTING, STORING, READY, FAILED }

    /** One picked file. [no] is the app's name for it, [engineNo] the engine's. [why] is a code: SetMaker's or publisher.js's. */
    data class OwnSet(
        val no: Int, val uri: String, val fileName: String, val title: String, val artist: String = "", val seconds: Long = 0, val format: String = "", val kbps: Int = 0,
        val bytes: Long = 0, val kept: Boolean = false, val step: Step = Step.WAITING, val pct: Int = 0, val why: String? = null, val made: Boolean = false,
        val engineNo: Int? = null, val id: String? = null, val colour: String? = null, val out: Boolean = false, val holders: Int? = null,
        val pic: Pic? = null,
    ) {
        val pending get() = step != Step.READY && step != Step.FAILED
    }

    /** The station as the engine has it. Null while the engine isn't running or hasn't opened it. */
    class Engine(
        val tuned: Boolean, val leading: Boolean, val reachable: Boolean, val onDht: Boolean, val off: Boolean, val backAtS: Long?,
        val liveNo: Int?, val queuedNo: Int?, val queuedAtMs: Long, val behind: Boolean, val behindAtMs: Long?, val behindSets: Int?, val order: List<String>, val published: Boolean,
        /** The pictures the engine has, by its numbers (0: the station's own): each a [Pic.rev]. */
        val pics: Map<Int, String?> = emptyMap(),
        /** The four Firefly colours that are out. */
        val firefly: List<String>? = null,
    )

    enum class Going { NO, TUNING, SETS, CLOCK, SIGNING, NO_MESH, BEHIND, FAILED, DONE }

    var sets by mutableStateOf<List<OwnSet>>(emptyList())
        private set
    var name by mutableStateOf("")
        private set
    var line by mutableStateOf("")
        private set
    var tags by mutableStateOf<List<String>>(emptyList())
        private set
    var colour by mutableStateOf<String?>(null)
        private set
    /** A colour for each beat of the bar, beat one first, "#RRGGBB" ([FireflyPlan]); null until the owner changes one, and phones work them out from [colour]. */
    var firefly by mutableStateOf<List<String>?>(null)
        private set
    /** The owner went back to [colour]: said to the engine, which leaves the four that are out as they are when it's told nothing. */
    private var noFirefly by mutableStateOf(false)
    /** The station's own four: chosen here, or out already (a station from its 24 words); null when they come from its colour. */
    val fireflyOwn get() = firefly ?: if (noFirefly) null else engine?.firefly
    /** The artwork's strongest colours, "#RRGGBB", from the station palette. */
    var suggested by mutableStateOf<List<String>>(emptyList())
        private set
    /** The station's own picture, for the sets that have none. */
    var picture by mutableStateOf<Pic?>(null)
        private set
    /** [mark] as it was when the station last went out, or empty. */
    private var sent by mutableStateOf("")
    /** Something was changed here since the station last went out. */
    val changed get() = published && sent.isNotEmpty() && sent != mark()
    var key by mutableStateOf<String?>(null)
        private set
    var nym by mutableStateOf("")
        private set
    /** The 24 words have been written down and checked, or the station came from them. */
    var backedUp by mutableStateOf(false)
        private set
    /** Published from this phone, or restored: from then on it's a station, not a draft. */
    var published by mutableStateOf(false)
        private set
    /** The phones this one gave the station to, by their three words, and when. Only what this phone did: the key itself doesn't know who has it. */
    var given by mutableStateOf<List<Pair<String, Long>>>(emptyList())
        private set
    /** This phone has a station but its Keystore can't open the secret any more: only the 24 words bring it back. */
    var lost by mutableStateOf(false)
        private set
    /** Why getting ready waits: BATTERY, SPACE ([spaceNeed] and [spaceFree], bytes), or null. */
    var paused by mutableStateOf<String?>(null)
        private set
    var spaceNeed by mutableStateOf(0L)
        private set
    var spaceFree by mutableStateOf(0L)
        private set
    var engine by mutableStateOf<Engine?>(null)
        private set
    var going by mutableStateOf(Going.NO)
        private set
    var goingCode by mutableStateOf<String?>(null)
        private set
    var onAirMs by mutableStateOf(0L)
        private set
    var editionNo by mutableStateOf(0)
        private set

    private const val TAG = "Brocast"
    private const val MIN_BATTERY = 20
    private const val PIC_SIDE = 1920
    private const val KEEP_FREE = 500_000_000L   // as the engine's own floor (space.js)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var app: Context? = null
    private val workers = ArrayList<Thread>()
    /** How many sets are made at once while nothing plays; while something does, one, and gently ([SetMaker]). */
    private const val AT_ONCE = 2
    /** Something sounds on this phone, or a test runs: that comes first. */
    private fun playing() = SessionService.alive || TestRun.running
    private var job: Job? = null
    private val adding = HashSet<Int>()
    private var nextNo = 1               // never used twice: the engine knows a set by it
    private var gone = emptySet<Int>()   // left out here, and still to be left out by the engine

    private fun dir(ctx: Context) = File(ctx.filesDir, "own-station").apply { mkdirs() }
    private fun made(ctx: Context, no: Int) = File(dir(ctx), "set-$no.opus")
    /** A set's picture, small, for lists. */
    fun cover(ctx: Context, no: Int) = File(dir(ctx), "cover-$no.jpg")
    /** The whole picture of set [no], or the station's (0), as it was picked: no larger than [PIC_SIDE] and with nothing in it but the picture. */
    fun pictureFile(ctx: Context, no: Int) = File(dir(ctx), "pic-$no.jpg")

    /** Reads what's kept, once. Call it off the main thread, before anything else here. */
    @Synchronized
    fun load(ctx: Context) {
        if (app != null) return
        val c = ctx.applicationContext
        runCatching {
            val f = File(dir(c), "draft.json")
            if (!f.exists()) return@runCatching
            val j = JSONObject(f.readText())
            name = j.optString("name"); line = j.optString("line"); colour = j.optString("colour").ifEmpty { null }; nym = j.optString("nym")
            readFirefly(j.optJSONArray("firefly"))
            picture = picOf(j.optJSONObject("picture")); sent = j.optString("sent")
            given = j.optJSONArray("given")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { g -> g.getString("who") to g.getLong("at") } } }.orEmpty()
            tags = strings(j.optJSONArray("tags")); suggested = strings(j.optJSONArray("suggested"))
            backedUp = j.optBoolean("backedUp"); published = j.optBoolean("published"); nextNo = j.optInt("nextNo", 1)
            gone = strings(j.optJSONArray("gone")).mapNotNull { it.toIntOrNull() }.toSet()
            val a = j.optJSONArray("sets") ?: JSONArray()
            sets = (0 until a.length()).map { a.getJSONObject(it) }.map { s ->
                val step = Step.entries.firstOrNull { it.name == s.optString("step") } ?: Step.WAITING
                val no = s.getInt("no")
                val isMade = s.optBoolean("made") && (step == Step.READY || made(c, no).exists())
                OwnSet(
                    no, s.optString("uri"), s.optString("file"), s.optString("title"), s.optString("artist"), s.optLong("seconds"), s.optString("format"), s.optInt("kbps"), s.optLong("bytes"),
                    s.optBoolean("kept"), if (step == Step.READY || step == Step.FAILED) step else if (isMade) Step.STORING else Step.WAITING, if (step == Step.READY) 100 else 0,
                    s.optString("why").ifEmpty { null }, isMade, null, s.optString("id").ifEmpty { null }, s.optString("colour").ifEmpty { null }, s.optBoolean("out"),
                    pic = picOf(s.optJSONObject("pic")),
                )
            }
        }.onFailure { Log.w(TAG, "own station: the draft can't be read: $it") }
        val s = StationSecret.load(c)
        key = s?.second
        lost = s == null && StationSecret.exists(c)
        app = c
        work()
    }

    private fun picOf(j: JSONObject?) = j?.let { Pic(it.getLong("rev"), it.getInt("w"), it.getInt("h"), it.optDouble("x", 0.5).toFloat(), it.optDouble("y", 0.5).toFloat(), it.optBoolean("file")) }
    private fun json(p: Pic?) = p?.let { JSONObject().put("rev", it.rev).put("w", it.w).put("h", it.h).put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("file", it.fromFile) } ?: JSONObject.NULL

    /** All that listeners would see change, in short. */
    private fun mark(): String = Integer.toHexString(listOf(name, line, tags, colour, picture?.rev, sets.filter { it.step == Step.READY }.map { listOf(it.no, it.title, it.artist, it.pic?.rev) }).plus(firefly.orEmpty()).hashCode())

    private fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }

    @Synchronized
    private fun save() {
        val c = app ?: return
        val j = JSONObject().put("name", name).put("line", line).put("tags", JSONArray(tags)).put("colour", colour ?: "").put("firefly", sayFirefly()).put("suggested", JSONArray(suggested)).put("nym", nym)
            .put("backedUp", backedUp).put("published", published).put("nextNo", nextNo).put("picture", json(picture)).put("sent", sent).put("given", JSONArray(given.map { JSONObject().put("who", it.first).put("at", it.second) })).put("gone", JSONArray(gone.map { it.toString() }))
            .put("sets", JSONArray(sets.map { s ->
                JSONObject().put("no", s.no).put("uri", s.uri).put("file", s.fileName).put("title", s.title).put("artist", s.artist).put("seconds", s.seconds).put("format", s.format).put("kbps", s.kbps)
                    .put("bytes", s.bytes).put("kept", s.kept).put("step", s.step.name).put("why", s.why ?: "").put("made", s.made).put("id", s.id ?: "").put("colour", s.colour ?: "").put("out", s.out).put("pic", json(s.pic))
            }))
        val t = File(dir(c), "draft.json.tmp")
        // A full phone keeps the draft that was saved last, and the station page says that there's no room.
        runCatching { t.writeText(j.toString()); t.renameTo(File(dir(c), "draft.json")) }.onFailure { Log.w(TAG, "Draft not saved: $it") }
    }

    @Synchronized
    private fun change(no: Int, keep: Boolean = true, f: (OwnSet) -> OwnSet) {
        val next = sets.map { if (it.no == no) f(it) else it }
        if (next == sets) return
        sets = next
        if (keep) save()
    }

    private fun of(no: Int) = sets.firstOrNull { it.no == no }

    // The draft.

    /** Files from the picker or another app's Share. */
    fun add(ctx: Context, uris: List<Uri>) {
        scope.launch {
            load(ctx)
            for (u in uris) {
                // The picker's files can be read again after a restart; another app's can't, and that's no error.
                runCatching { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                val (n, size) = nameOf(ctx, u)
                synchronized(this@OwnStation) {
                    if (sets.none { it.uri == u.toString() && it.step != Step.FAILED }) {
                        sets = sets + OwnSet(nextNo++, u.toString(), n, titleOf(n), bytes = size)
                        save()
                    }
                }
            }
            makeKey(ctx.applicationContext)
            work()
        }
    }

    private fun nameOf(ctx: Context, u: Uri): Pair<String, Long> = runCatching {
        ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) (c.getString(0) ?: "Untitled") to c.getLong(1) else null }
    }.getOrNull() ?: ((u.lastPathSegment ?: "Untitled") to 0L)

    fun edit(no: Int, title: String, artist: String) {
        scope.launch {
            change(no) { it.copy(title = title.trim().ifEmpty { it.title }.take(200), artist = artist.trim().take(200)) }
            val s = of(no) ?: return@launch
            s.engineNo?.let { n -> tell("edit", JSONObject().put("no", n).put("title", s.title).put("artist", s.artist)) }
        }
    }

    fun remove(no: Int) {
        scope.launch {
            val s = of(no) ?: return@launch
            synchronized(this@OwnStation) { sets = sets.filter { it.no != no }; if (s.made) gone = gone + no; save() }
            s.engineNo?.let { tell("remove", JSONObject().put("no", it)) }   // if that can't be done now, [take] does it
            app?.let { made(it, no).delete(); cover(it, no).delete(); pictureFile(it, no).delete() }
        }
    }

    /** Moves a set to place [to] in the list, which is the running order. [done] when the finger is up: only then is it written down. */
    @Synchronized
    fun move(no: Int, to: Int, done: Boolean) {
        val s = of(no) ?: return
        val rest = sets.filter { it.no != no }
        val next = rest.toMutableList().apply { add(to.coerceIn(0, rest.size), s) }
        if (next != sets) sets = next
        if (done) scope.launch { save() }
    }

    fun about(name: String = this.name, line: String = this.line, tags: List<String> = this.tags, colour: String? = this.colour) {
        this.name = name.take(OwnStationPlan.NAME_MAX); this.line = line.take(80); this.tags = tags.take(5); this.colour = colour
        scope.launch { save() }
    }

    /** The four as phones show them: the station's own, or worked out from the station's colour (Lime when it has none). */
    fun fireflyNow(): List<String> {
        val palette = org.beachsync.proto.ui.StationColour.PALETTE.values.map { (it and 0xFFFFFF).toInt() }
        fun rgb(hex: String) = hex.removePrefix("#").toIntOrNull(16)
        return FireflyPlan.colours(fireflyOwn?.mapNotNull(::rgb), colour?.let(::rgb) ?: palette[0], palette).map { "#%06X".format(it) }
    }

    /** Another colour for [beat], from 0; the other three stay as they are now. */
    fun firefly(beat: Int, hex: String) {
        if (org.beachsync.proto.ui.StationColour.parse(hex) == null) return
        firefly = fireflyNow().mapIndexed { k, h -> if (k == beat) hex else h }; noFirefly = false
        scope.launch { save() }
    }

    /** Back to the four that come from the station's colour. */
    fun fireflyFromColour() { firefly = null; noFirefly = true; scope.launch { save() } }

    /** For the engine, the draft and a co-host: the four, none on purpose ([]), or nothing said (null). */
    private fun sayFirefly(): Any = firefly?.let { JSONArray(it) } ?: if (noFirefly) JSONArray() else JSONObject.NULL
    private fun readFirefly(a: JSONArray?) {
        val four = strings(a)
        firefly = four.takeIf { it.size == FireflyPlan.BEATS && it.all { h -> org.beachsync.proto.ui.StationColour.parse(h) != null } }; noFirefly = a != null && four.isEmpty()
    }

    // Pictures. Everything about them happens on this phone until the station is published: then listeners get the three crops, and nothing of the file they
    // came from: no place, time or camera.

    fun picOf(no: Int): Pic? = if (no == 0) picture else of(no)?.pic

    private fun decode(src: ImageDecoder.Source): Bitmap = ImageDecoder.decodeBitmap(src) { d, i, _ ->
        val big = maxOf(i.size.width, i.size.height)
        if (big > PIC_SIDE) d.setTargetSize((i.size.width.toLong() * PIC_SIDE / big).toInt().coerceAtLeast(1), (i.size.height.toLong() * PIC_SIDE / big).toInt().coerceAtLeast(1))
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    }

    /** [b]'s part [r] (left, top, width, height) as a plain bitmap [w] by [h]: drawn anew, so that nothing hidden in the file comes along. */
    private fun part(b: Bitmap, r: IntArray, w: Int, h: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { out ->
        Canvas(out).apply { drawColor(android.graphics.Color.BLACK); drawBitmap(b, Rect(r[0], r[1], r[0] + r[2], r[1] + r[3]), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG)) }
    }

    /** Set [no]'s picture from the photo picker, or the station's (0). [done], on the main thread: whether it could be read. */
    fun setPicture(ctx: Context, no: Int, from: Uri, done: (Boolean) -> Unit = {}) {
        scope.launch {
            val ok = runCatching { load(ctx); keepPicture(ctx.applicationContext, no, decode(ImageDecoder.createSource(ctx.contentResolver, from)), false) }.onFailure { Log.w(TAG, "own station: a picture can't be read: $it") }.isSuccess
            withContext(Dispatchers.Main) { done(ok) }
        }
    }

    private fun write(f: File, b: Bitmap, quality: Int) {
        val t = File(f.path + ".tmp")
        t.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        if (!t.renameTo(f)) throw java.io.IOException("can't be kept")
    }

    /** Where the faces in [b] are, found on this phone by Android's own detector (not a Google service), or null. */
    private fun faces(b: Bitmap): Pair<Float, Float>? = runCatching {
        val k = minOf(1f, 640f / maxOf(b.width, b.height)); val w = (b.width * k).toInt() / 2 * 2; val h = (b.height * k).toInt()
        if (w < 64 || h < 64) return@runCatching null
        val small = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        android.graphics.Canvas(small).drawBitmap(b, null, android.graphics.Rect(0, 0, w, h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        val seen = arrayOfNulls<android.media.FaceDetector.Face>(5); val n = android.media.FaceDetector(w, h, 5).findFaces(small, seen); small.recycle()
        val good = seen.take(n).filterNotNull().filter { it.confidence() >= 0.5f }.map { f -> val p = android.graphics.PointF(); f.getMidPoint(p); Triple(p.x, p.y + 0.4f * f.eyesDistance(), f.eyesDistance()) }
        if (good.isEmpty()) null else good.sumOf { it.third.toDouble() }.let { all -> (good.sumOf { (it.first * it.third).toDouble() } / all / w).toFloat().coerceIn(0f, 1f) to (good.sumOf { (it.second * it.third).toDouble() } / all / h).toFloat().coerceIn(0f, 1f) }
    }.getOrNull()

    private fun keepPicture(c: Context, no: Int, b: Bitmap, fromFile: Boolean) {
        write(pictureFile(c, no), part(b, intArrayOf(0, 0, b.width, b.height), b.width, b.height), 90)
        val (x, y) = faces(b) ?: OwnStationPlan.lookAt(b.width, b.height)
        showPicture(c, no, b, Pic(System.currentTimeMillis(), b.width, b.height, x, y, fromFile))
    }

    /** The small one for lists, the colours, and the note of it. */
    private fun showPicture(c: Context, no: Int, b: Bitmap, p: Pic) {
        val small = part(b, OwnStationPlan.crop(b.width, b.height, 1f, p.x, p.y), 192, 192)
        write(cover(c, no), small, 85)
        val px = IntArray(small.width * small.height).also { small.getPixels(it, 0, small.width, 0, 0, small.width, small.height) }
        val hex = OwnStationPlan.colours(px, org.beachsync.proto.ui.StationColour.PALETTE.values.map { (it and 0xFFFFFF).toInt() }).map { "#%06X".format(it) }
        synchronized(this) {
            if (no == 0) picture = p else change(no, keep = false) { it.copy(pic = p, colour = hex.firstOrNull() ?: it.colour) }
            if (hex.isNotEmpty()) { suggested = (if (no == 0) hex + suggested else suggested + hex).distinct().take(4); if (colour == null) colour = suggested.first() }
            save()
        }
        of(no)?.let { s -> s.engineNo?.let { n -> scope.launch { tell("edit", JSONObject().put("no", n).put("color", s.colour ?: JSONObject.NULL)) } } }
    }

    /** The point that every crop of [no]'s picture keeps, and the same picture for the sets [also]. */
    fun place(no: Int, x: Float, y: Float, also: List<Int> = emptyList()) {
        val c = app ?: return
        scope.launch {
            val p = picOf(no) ?: return@launch
            if (p.x != x || p.y != y) runCatching { showPicture(c, no, decode(ImageDecoder.createSource(pictureFile(c, no))), p.copy(rev = System.currentTimeMillis(), x = x, y = y)) }.onFailure { Log.w(TAG, "own station: picture: $it") }
            val now = picOf(no) ?: return@launch
            val colour = of(no)?.colour
            for (n in also) runCatching { pictureFile(c, no).copyTo(pictureFile(c, n), true); cover(c, no).copyTo(cover(c, n), true); change(n) { it.copy(pic = now, colour = colour ?: it.colour) } }
        }
    }

    fun noPicture(no: Int) {
        val c = app ?: return
        scope.launch {
            synchronized(this@OwnStation) { if (no == 0) picture = null else change(no, keep = false) { it.copy(pic = null) }; save() }
            pictureFile(c, no).delete(); cover(c, no).delete()
        }
    }

    /** Gives the engine the pictures it hasn't got, and takes back those that are gone. False if one couldn't be given: the rest goes out without it. */
    private suspend fun givePictures(c: Context): Boolean {
        val has = engine?.pics.orEmpty(); var all = true
        for ((no, at, p) in listOf(Triple(0, 0, picture)) + sets.mapNotNull { s -> s.engineNo?.let { Triple(s.no, it, s.pic) } }) {
            val tag = p?.rev?.toString()
            if (has[at] == tag) continue
            val made = OwnStationPlan.CROPS.associate { (n, _, _) -> n to File(dir(c), "send-$no-$n.jpg") }
            try {
                if (p != null) {
                    val b = decode(ImageDecoder.createSource(pictureFile(c, no)))
                    for ((n, w, h) in OwnStationPlan.CROPS) {
                        val r = OwnStationPlan.crop(b.width, b.height, w / h.toFloat(), p.x, p.y); val f = minOf(1f, r[2] / w.toFloat())   // never made larger than it was
                        write(made.getValue(n), part(b, r, (w * f).toInt().coerceAtLeast(1), (h * f).toInt().coerceAtLeast(1)), 84)
                    }
                }
                PearsEngine.mine(c, "photo", JSONObject().put("no", at).put("tag", tag ?: JSONObject.NULL).put("files", if (p == null) JSONObject.NULL else JSONObject(made.mapValues { it.value.path })))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { all = false; Log.w(TAG, "own station: a picture isn't going out: ${e.message}") } finally { made.values.forEach { it.delete() } }
        }
        return all
    }

    /** Throws the draft away, its key too. Only before the first publish: a station that's out is kept until its owner has the words. */
    fun discard() {
        val c = app ?: return
        if (published) return
        scope.launch {
            job?.cancel(); going = Going.NO
            val old = sets
            synchronized(this@OwnStation) { sets = emptyList(); gone = emptySet(); name = ""; line = ""; tags = emptyList(); colour = null; firefly = null; noFirefly = false; suggested = emptyList(); backedUp = false; nym = ""; picture = null; sent = ""; given = emptyList() }
            for (s in old) s.engineNo?.let { tell("remove", JSONObject().put("no", it)) }
            tell("close", JSONObject())
            StationSecret.forget(c)
            key = null; lost = false; engine = null
            dir(c).listFiles()?.forEach { it.delete() }
        }
    }

    /**
     * Takes a station off this phone: off the air first, if it's on from here. The 24 words bring it back, on this phone or another; without them it's gone, so
     * the screen asks for them first. The music that was published stays in the music folder, as any station's.
     */
    fun leave(done: () -> Unit) {
        val c = app ?: return
        if (!published || lost) return
        scope.launch {
            job?.cancel(); going = Going.NO
            if (engine?.leading == true && engine?.off == false) { tell("off", JSONObject()); delay(4000) }   // so that the mesh hears of it
            tell("close", JSONObject())
            StationSecret.forget(c)
            synchronized(this@OwnStation) { sets = emptyList(); gone = emptySet(); name = ""; line = ""; tags = emptyList(); colour = null; firefly = null; noFirefly = false; suggested = emptyList(); backedUp = false; nym = ""; picture = null; sent = ""; given = emptyList() }
            key = null; published = false; engine = null
            dir(c).listFiles()?.forEach { it.delete() }
            withContext(Dispatchers.Main) { done() }
        }
    }

    /**
     * A new station in place of one whose key can't be opened. The old key's file and draft are set aside, not deleted: a Keystore has been known to come
     * back, and the 24 words may turn up.
     */
    fun startOver(done: () -> Unit) {
        val c = app ?: return
        if (!lost) return
        scope.launch {
            job?.cancel(); going = Going.NO
            tell("close", JSONObject())
            StationSecret.setAside(c)
            synchronized(this@OwnStation) { sets = emptyList(); gone = emptySet(); name = ""; line = ""; tags = emptyList(); colour = null; firefly = null; noFirefly = false; suggested = emptyList(); backedUp = false; nym = ""; picture = null; sent = ""; given = emptyList() }
            key = null; lost = false; published = false; engine = null
            File(c.filesDir, "own-station").let { d -> val old = File(c.filesDir, "own-station-before"); old.deleteRecursively(); d.renameTo(old) }
            withContext(Dispatchers.Main) { done() }
        }
    }

    // The station's key.

    private val keyLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun makeKey(ctx: Context) {
        keyLock.lock()
        try {
            if (key != null || StationSecret.exists(ctx)) return
            keep(ctx, PearsEngine.mine(ctx, "new", JSONObject().put("sources", Entropy.machine())))
        } catch (e: Exception) { Log.w(TAG, "own station: no key yet: ${e.message}") } finally { keyLock.unlock() }
        open()
    }

    private fun keep(ctx: Context, made: JSONObject) {
        StationSecret.save(ctx, made.getString("secret"), made.getString("key"))
        nym = made.optString("nym"); key = made.getString("key"); lost = false
        save()
    }

    /** The 24 words, for the backup screen only. Not kept anywhere. */
    suspend fun words(): List<String> = withContext(Dispatchers.IO) {
        val c = app ?: throw IllegalStateException("not loaded")
        if (key == null && !lost) makeKey(c)
        val s = StationSecret.load(c) ?: throw Rpc.RpcException("LOST", "the station's secret can't be opened")
        strings(PearsEngine.mine(c, "words", JSONObject().put("secret", s.first)).getJSONArray("words"))
    }

    fun wordsChecked() { backedUp = true; scope.launch { save() } }

    /** Another station's key takes the draft's place: the engine kept the draft's sets under the old one, so they're made ready again from their files. */
    private fun anew() { for (s in sets) if (s.step != Step.FAILED) change(s.no) { it.copy(step = Step.WAITING, pct = 0, why = null, made = false, engineNo = null, id = null, out = false, holders = null) } }

    /** A station from its 24 words, on this phone. Throws with code WORDS (the words are wrong) or HAVE_ONE (this phone has another station). */
    suspend fun restore(ctx: Context, words: String) = withContext(Dispatchers.IO) {
        load(ctx)
        val c = ctx.applicationContext
        val r = PearsEngine.mine(c, "secret", JSONObject().put("words", words))
        if (published && !lost && key != null && key != r.getString("key")) throw Rpc.RpcException("HAVE_ONE", "this phone already has a station")
        if (key != null && key != r.getString("key")) { tell("close", JSONObject()); anew() }
        keep(c, r)
        backedUp = true; published = true
        save()
        open()
        work()
    }

    // A co-host (Handover.kt).

    /** A code for a co-host's phone: { link, ms }. Throws when the engine isn't running or the secret can't be opened. */
    suspend fun give(ctx: Context): JSONObject = withContext(Dispatchers.IO) {
        load(ctx)
        val s = StationSecret.load(ctx.applicationContext) ?: throw Rpc.RpcException("LOST", "the station's secret can't be opened")
        PearsEngine.mine(ctx, "give", JSONObject().put("secret", s.first).put("about", JSONObject().put("n", name).put("l", line).put("t", JSONArray(tags)).put("c", colour ?: "").put("f", sayFirefly())))
    }

    fun gave(who: String) { given = given + (who to System.currentTimeMillis()); scope.launch { save() } }

    /** A friend's station is on this phone too. [about]: what it says of itself, so that publishing from here doesn't change it. Sets picked here before stay, not published. */
    suspend fun takeOver(ctx: Context, secret: String, about: JSONObject?) = withContext(Dispatchers.IO) {
        load(ctx)
        val c = ctx.applicationContext
        val r = PearsEngine.mine(c, "key", JSONObject().put("secret", secret))
        if (published && key != r.getString("key")) throw Rpc.RpcException("HAVE_ONE", "this phone already has a station")
        if (key != null && key != r.getString("key")) { tell("close", JSONObject()); anew() }
        name = about?.optString("n").orEmpty().take(OwnStationPlan.NAME_MAX); line = about?.optString("l").orEmpty().take(80); tags = strings(about?.optJSONArray("t")).take(5)
        colour = about?.optString("c")?.takeIf { it.isNotEmpty() }; readFirefly(about?.optJSONArray("f")); picture = null; given = emptyList(); backedUp = false; published = true
        keep(c, r)
        sent = mark(); save()
        open()
        work()
    }

    /** For the engine's start: the station is open from then on, and on air again if it was. Reads the Keystore: not on the main thread. */
    fun forStart(ctx: Context): JSONObject? { load(ctx); return StationSecret.load(ctx)?.let { JSONObject().put("secret", it.first) } }

    /** The engine has started: what waited for it goes on. */
    fun engineUp(ctx: Context) { scope.launch { load(ctx); open() } }

    private suspend fun open() {
        val c = app ?: return
        if (!PearsEngine.up) return
        val s = StationSecret.load(c) ?: return
        runCatching { take(PearsEngine.mine(c, "open", JSONObject().put("secret", s.first))) }.onFailure { Log.w(TAG, "own station: not opened: ${it.message}") }
    }

    private suspend fun tell(op: String, body: JSONObject) { val c = app ?: return; if (PearsEngine.up) runCatching { PearsEngine.mine(c, op, body) }.onFailure { Log.w(TAG, "own station: $op: ${it.message}") } }

    // Getting sets ready: made into Opus here, then put on the mesh by the engine.

    @Synchronized
    private fun work() {
        while (workers.size < (if (playing()) 1 else AT_ONCE) && workers.size < sets.count { it.step == Step.WAITING }) {
            val first = workers.isEmpty()
            val t = Thread({
                while (true) {
                    // Taken in one go with looking for it: two never make the same one. The second stops once music plays.
                    val s = synchronized(this) {
                        (if (first || !playing()) sets.firstOrNull { it.step == Step.WAITING } else null)?.also { w -> change(w.no, keep = false) { it.copy(step = Step.READING, pct = 0) } }
                            ?: run { workers.remove(Thread.currentThread()); if (workers.isEmpty()) paused = null; null }
                    } ?: return@Thread
                    try { prepare(s) }
                    catch (e: SetMakerError) { if (of(s.no) != null) { Log.i(TAG, "own station: ${s.fileName}: ${e.message}"); fail(s.no, e.code) } }
                    catch (e: Exception) { Log.w(TAG, "own station: ${s.fileName}", e); fail(s.no, if (e.message?.contains("ENOSPC") == true) "SPACE" else "READ") }
                }
            }, "own-station").apply { isDaemon = true }
            workers.add(t); t.start()
        }
    }

    private fun fail(no: Int, code: String) { app?.let { made(it, no).delete() }; change(no) { it.copy(step = Step.FAILED, why = code, pct = 0, made = false) } }

    private fun prepare(s: OwnSet) {
        val c = app ?: return
        val uri = Uri.parse(s.uri)
        val out = made(c, s.no)
        val f = SetMaker.read(c, uri, s.fileName)
        val ext = s.fileName.substringAfterLast('.', "").lowercase()
        val opus = f.mime.contains("opus") || (f.mime.contains("ogg") && ext != "oga")
        val mp3 = f.mime == "audio/mpeg" || f.mime == "audio/mp3"
        val format = if (opus) "OPUS" else if (mp3) "MP3" else ext.uppercase().ifEmpty { f.mime.substringAfter('/').uppercase() }
        val kbps = if (f.kbps > 0) f.kbps else if (f.seconds > 0) (s.bytes * 8 / f.seconds / 1000).toInt() else 0
        change(s.no) {
            it.copy(title = if (it.title == titleOf(it.fileName)) f.title else it.title, artist = it.artist.ifEmpty { f.artist }, seconds = f.seconds, format = format, kbps = kbps)
        }
        f.cover?.let { runCatching { art(c, s.no, it) } }
        // After a file the engine wouldn't take as it was ([OwnSet.why] says so), it's converted.
        val asItIs = opus && s.why == null && SetMaker.asItIs(f.mime, kbps, s.fileName)
        change(s.no) { it.copy(step = Step.CONVERTING, kept = asItIs, pct = 0) }
        var looked = 0L
        val go = {
            val t = android.os.SystemClock.uptimeMillis()
            if (t - looked > 3000) { waitForPowerAndRoom(c, s.no); looked = android.os.SystemClock.uptimeMillis() }
            of(s.no) != null
        }
        val from = android.os.SystemClock.uptimeMillis()
        if (asItIs) SetMaker.copy(c, uri, out, go) else SetMaker.convert(c, uri, out, go, ::playing) { p -> change(s.no, keep = false) { it.copy(pct = p) } }
        if (of(s.no) == null) { out.delete(); return }
        Log.i(TAG, "own station: set ${s.no}, ${f.seconds} s of $format, made in ${(android.os.SystemClock.uptimeMillis() - from) / 1000} s")
        change(s.no) { it.copy(step = Step.STORING, made = true, pct = 0, why = null) }
        hand(s.no)
    }

    private fun waitForPowerAndRoom(c: Context, no: Int) {
        val b = c.getSystemService(BatteryManager::class.java)
        while (of(no) != null) {
            val low = !b.isCharging && b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).let { it in 1 until MIN_BATTERY }
            val need = OwnStationPlan.needBytes(sets.filter { it.pending }.map { it.seconds })
            val free = StatFs(c.filesDir.path).availableBytes
            spaceNeed = need; spaceFree = free
            // Only what's in hand has to fit now: a long list is no reason to stop the first set.
            val short = free - KEEP_FREE < OwnStationPlan.needBytes(listOf(of(no)?.seconds ?: 0L))
            paused = if (low) "BATTERY" else if (short) "SPACE" else null
            if (paused == null) return
            Thread.sleep(3000)
        }
        paused = null
    }

    /** The picture inside a music file is the set's, unless another was picked. */
    private fun art(c: Context, no: Int, bytes: ByteArray) { if (of(no)?.pic == null) keepPicture(c, no, decode(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))), true) }

    /** Gives a finished file to the engine. If the engine isn't up or the station isn't open, [take] does it later. */
    private fun hand(no: Int) {
        val c = app ?: return
        synchronized(adding) { if (!PearsEngine.up || engine == null || !adding.add(no)) return }
        scope.launch {
            try {
                val s = of(no) ?: return@launch
                val r = PearsEngine.mine(c, "add", JSONObject().put("ref", "app$no").put("file", made(c, no).path).put("title", s.title).put("artist", s.artist).put("color", s.colour ?: JSONObject.NULL))
                change(no, keep = false) { it.copy(engineNo = r.getInt("no")) }
            } catch (e: Rpc.RpcException) { if (e.code == "MANY") fail(no, "MANY") else Log.w(TAG, "own station: add: ${e.message}") }
            finally { synchronized(adding) { adding.remove(no) } }
        }
    }

    /** The engine's status of the station (event 112), or null when the engine ends. On the engine's thread. */
    fun take(j: JSONObject?) {
        if (j == null || j.optString("key") != key) { engine = null; return }
        fun JSONObject.obj(k: String) = if (isNull(k)) null else optJSONObject(k)
        val off = j.obj("off"); val behind = j.obj("behind"); val live = j.obj("live"); val queued = j.obj("queued")
        engine = Engine(
            j.optBoolean("tuned"), j.optBoolean("leading"), j.optBoolean("reachable"), j.optBoolean("onDht"), off != null, off?.let { if (it.isNull("backAt")) null else it.getLong("backAt") },
            live?.optInt("n"), queued?.optInt("n"), queued?.optLong("startMs") ?: 0L, behind != null, behind?.let { if (it.isNull("atMs")) null else it.getLong("atMs") }, behind?.let { if (it.isNull("sets")) null else it.getInt("sets") },
            strings(j.optJSONArray("order")).minus(leftOut(j)), (j.optJSONArray("published")?.length() ?: 0) > 0,
            pics = buildMap {
                put(0, if (j.isNull("photo")) null else j.optString("photo"))
                val l = j.optJSONArray("sets") ?: JSONArray()
                for (i in 0 until l.length()) l.getJSONObject(i).let { put(it.optInt("no"), if (it.isNull("photo")) null else it.optString("photo")) }
            },
            firefly = strings(j.optJSONArray("firefly")).takeIf { it.size == FireflyPlan.BEATS },
        )
        nym = j.optString("nym")
        // The app may have died between the engine's publishing and its own note of it. A station that's out is no draft: its key can't be thrown away.
        if (engine?.published == true && !published) { published = true; save() }
        val c = app ?: return
        val a = j.optJSONArray("sets") ?: JSONArray()
        val theirs = (0 until a.length()).map { a.getJSONObject(it) }.associateBy { it.optString("ref") }
        // Sets left out here while the engine wasn't listening, or while it was being given them.
        for ((ref, e) in theirs) {
            val no = ref.removePrefix("app").toIntOrNull() ?: continue
            if (of(no) == null && (no in gone || !e.optBoolean("out"))) scope.launch { tell("remove", JSONObject().put("no", e.getInt("no"))) }
        }
        synchronized(this) { val still = gone.filter { "app$it" in theirs }.toSet(); if (still != gone && adding.isEmpty()) { gone = still; save() } }
        for (s in sets) {
            val e = theirs["app${s.no}"]
            if (e == null) { if (s.step == Step.STORING && s.made) hand(s.no); continue }
            val why = if (e.isNull("why")) null else e.optString("why")
            when (e.optString("state")) {
                "ready" -> {
                    change(s.no, keep = s.step != Step.READY || s.out != e.optBoolean("out")) {
                        it.copy(step = Step.READY, pct = 100, why = null, engineNo = e.getInt("no"), id = e.optString("id"), seconds = e.optLong("seconds"), bytes = e.optLong("bytes"), out = e.optBoolean("out"),
                            holders = if (e.isNull("holders")) null else e.optInt("holders"))
                    }
                    if (s.step != Step.READY) made(c, s.no).delete()
                }
                "failed" -> if (s.step == Step.STORING) {
                    if (s.kept && (why == "FRAMES" || why == "CHANNELS" || why == "NOT_OPUS")) { change(s.no) { it.copy(step = Step.WAITING, why = why, made = false, engineNo = null) }; work() }   // convert it after all
                    else fail(s.no, why ?: "READ")
                }
                else -> if (s.step == Step.STORING) change(s.no, keep = false) { it.copy(pct = e.optInt("pct"), engineNo = e.getInt("no")) }
            }
        }
    }

    /** The ids of sets the engine still has that were left out here: never part of the station's order. */
    private fun leftOut(j: JSONObject): Set<String> {
        val a = j.optJSONArray("sets") ?: return emptySet()
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { e -> !e.isNull("id") && e.optString("ref").removePrefix("app").toIntOrNull()?.let { no -> of(no) == null } == true }.map { it.optString("id") }.toSet()
    }

    // Publishing.

    /**
     * Tunes in to the station ([tune], on the main thread), waits for the sets, the clock and the mesh as long as it takes, and publishes: on air 10 minutes
     * later, or at [atMs]. [going] says how far it is.
     */
    fun publish(atMs: Long?, tune: (String) -> Unit) {
        val c = app ?: return
        if (job?.isActive == true) return
        goingCode = null
        going = Going.TUNING
        job = scope.launch {
            try { send(c, atMs, tune) } catch (e: Rpc.RpcException) { goingCode = e.code; going = Going.FAILED }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { Log.w(TAG, "own station: publish", e); goingCode = "ENGINE"; going = Going.FAILED }
        }
    }

    private suspend fun send(c: Context, atMs: Long?, tune: (String) -> Unit) {
        if (!backedUp) throw Rpc.RpcException("BACKUP", "the 24 words come first")
        val k = key ?: throw Rpc.RpcException("LOST", "no station key")
        withContext(Dispatchers.Main) { tune(k) }
        waitFor(60_000L, "ENGINE") { engine?.tuned == true }
        going = Going.SETS
        while (sets.any { it.pending }) delay(500)
        going = Going.CLOCK   // the order starts at a time of flowtime's: a phone with a wrong clock must not be the one to say when
        var offset = PearsEngine.clockOffsetMs()
        while (offset == null) { delay(1000); offset = PearsEngine.clockOffsetMs() }
        going = Going.SIGNING
        val pictures = givePictures(c)
        var at = atMs
        val from = android.os.SystemClock.uptimeMillis()
        while (true) {
            try {
                PearsEngine.mine(c, "about", JSONObject().put("about", JSONObject().put("name", name).put("line", line).put("tags", JSONArray(tags)).put("color", colour ?: JSONObject.NULL).put("firefly", sayFirefly())))
                val order = OwnStationPlan.order(sets.filter { it.step == Step.READY }.mapNotNull { it.id }, engine?.order.orEmpty())
                PearsEngine.mine(c, "order", JSONObject().put("ids", JSONArray(order)))
                val r = PearsEngine.mine(c, "publish", JSONObject().put("clockOffsetMs", PearsEngine.clockOffsetMs() ?: offset).apply { if (at != null) put("atMs", at) })
                onAirMs = r.getLong("onAirMs"); editionNo = r.getInt("edition")
                published = true
                sent = if (pictures) mark() else "-"   // one that didn't go: the station's page says that something is still to go out
                save()
                going = Going.DONE
                return
            } catch (e: Rpc.RpcException) {
                when (e.code) {
                    "OFFLINE" -> { going = Going.NO_MESH; delay(15_000) }
                    "FETCHING", "BUSY", "NOT_STARTED", "NOT_OPEN", "NOT_TUNED" -> { if (android.os.SystemClock.uptimeMillis() - from > 120_000L) throw e; delay(3000) }
                    "SOON" -> if (at != null) at = null else throw e   // the picked time has come too close while waiting: as soon as it can be, then
                    "BEHIND" -> { going = Going.BEHIND; return }
                    else -> throw e
                }
            }
        }
    }

    private suspend fun waitFor(ms: Long, code: String, what: () -> Boolean) {
        val from = android.os.SystemClock.uptimeMillis()
        while (!what()) { if (android.os.SystemClock.uptimeMillis() - from > ms) throw Rpc.RpcException(code, "no answer"); delay(300) }
    }

    /** Stops trying to publish. What went out already is out. */
    fun cancel() { job?.cancel(); going = Going.NO; goingCode = null }

    /** Another phone has published: this phone's list goes on top of that order. [done] gets how many sets of this phone's were added, or null. */
    fun rebase(done: (Int?) -> Unit) {
        val c = app ?: return
        scope.launch {
            val n = runCatching { PearsEngine.mine(c, "rebase").getJSONArray("added").length() }.getOrNull()
            if (going == Going.BEHIND) going = Going.NO
            withContext(Dispatchers.Main) { done(n) }
        }
    }

    /** A planned stop, for [minutes] or (null) with no end given, and on again. */
    fun stop(minutes: Int?) { scope.launch { tell("off", JSONObject().apply { if (minutes != null) put("minutes", minutes) }) } }
    fun start() { scope.launch { tell("on", JSONObject()) } }
}
