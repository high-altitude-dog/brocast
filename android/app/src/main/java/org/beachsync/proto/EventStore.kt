package org.beachsync.proto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** The events made on this phone ([EventPlan]), in events.txt in the app's own folder, and their photos beside it. Main thread; the files are read and written off it. Never log a name or a place. */
object EventStore {
    var all by mutableStateOf<List<StationEvent>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    private val writing = Mutex()

    private fun file(ctx: Context) = File(ctx.filesDir, "events.txt")
    private fun photos(ctx: Context) = File(ctx.filesDir, "event-photos")

    /** All of it or none. */
    private fun write(to: File, b: ByteArray) { val f = AtomicFile(to); val o = f.startWrite(); try { o.write(b); f.finishWrite(o) } catch (x: java.io.IOException) { f.failWrite(o); throw x } }

    /** Only the photos of [events] stay. */
    private fun tidy(ctx: Context, events: List<StationEvent>) { val keep = events.mapNotNull { EventPlan.photoFile(it) }.toSet(); photos(ctx).listFiles()?.forEach { if (it.name !in keep) it.delete() } }

    /** Reads them, once. Nothing may be saved before that. */
    suspend fun load(ctx: Context) {
        if (loaded) return
        val app = ctx.applicationContext
        val was = withContext(Dispatchers.IO) { runCatching { EventPlan.read(String(AtomicFile(file(app)).readFully(), Charsets.UTF_8)).also { tidy(app, it) } }.getOrDefault(emptyList()) }
        if (!loaded) { all = was; loaded = true }
    }

    /** False if the phone couldn't keep it: then all is as it was. [photo]: a new one, from [readPhoto]. */
    suspend fun save(ctx: Context, e: StationEvent, photo: ByteArray? = null) = keep(ctx, { app -> val name = EventPlan.photoFile(e); if (photo != null && name != null) { photos(app).mkdirs(); write(File(photos(app), name), photo) } }) { EventPlan.put(it, e) }
    suspend fun delete(ctx: Context, id: Long) = keep(ctx, {}) { EventPlan.without(it, id) }.also { if (it) ShareStore.forget(ctx, id) }

    /** A picked photo, upright and no larger than it needs to be, as a JPEG; null if it can't be read. Drawn anew, so nothing hidden in the file comes along: no place, time or camera. */
    suspend fun readPhoto(ctx: Context, from: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, from)) { d, i, _ ->
                val w = i.size.width; val h = i.size.height; val big = maxOf(w, h); val side = EventPlan.PHOTO_SIDE
                if (big > side) d.setTargetSize((w.toLong() * side / big).toInt().coerceAtLeast(1), (h.toLong() * side / big).toInt().coerceAtLeast(1))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            }
            val plain = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888); Canvas(plain).apply { drawColor(Color.BLACK); drawBitmap(b, 0f, 0f, null) }
            ByteArrayOutputStream().also { check(plain.compress(Bitmap.CompressFormat.JPEG, 90, it)) }.toByteArray()
        }.getOrNull()
    }

    /** The photo of [e], or null without one, or if its file is gone or spoiled. [picked]: it isn't saved yet. [part]: one in so many pixels, for a small preview. */
    suspend fun photo(ctx: Context, e: StationEvent, picked: ByteArray? = null, part: Int = 1): Bitmap? = withContext(Dispatchers.IO) {
        val how = BitmapFactory.Options().apply { inSampleSize = part }
        runCatching { if (picked != null) BitmapFactory.decodeByteArray(picked, 0, picked.size, how) else EventPlan.photoFile(e)?.let { BitmapFactory.decodeFile(File(photos(ctx), it).path, how) } }.getOrNull()
    }

    /** Goes on to the end even if the page that asked is left, so that the list and the file always agree. */
    private suspend fun keep(ctx: Context, first: (Context) -> Unit, change: (List<StationEvent>) -> List<StationEvent>): Boolean = withContext(NonCancellable) { writing.withLock {
        if (!loaded) return@withLock false
        val was = all; val now = change(was); val app = ctx.applicationContext
        val ok = withContext(Dispatchers.IO) {
            val done = runCatching { first(app); write(file(app), EventPlan.write(now).toByteArray()) }.isSuccess
            tidy(app, if (done) now else was); done
        }
        if (ok) all = now
        ok
    } }
}
