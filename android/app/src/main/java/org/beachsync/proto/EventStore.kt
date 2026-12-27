package org.beachsync.proto

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** The events made on this phone ([EventPlan]), in events.txt in the app's own folder. Main thread; the file is read and written off it. Never log a name or a place. */
object EventStore {
    var all by mutableStateOf<List<StationEvent>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    private val writing = Mutex()

    private fun file(ctx: Context) = AtomicFile(File(ctx.filesDir, "events.txt"))

    /** Reads them, once. Nothing may be saved before that. */
    suspend fun load(ctx: Context) {
        if (loaded) return
        val app = ctx.applicationContext
        val was = withContext(Dispatchers.IO) { runCatching { EventPlan.read(String(file(app).readFully(), Charsets.UTF_8)) }.getOrDefault(emptyList()) }
        if (!loaded) { all = was; loaded = true }
    }

    /** False if the phone couldn't keep it: then the list is as it was. */
    suspend fun save(ctx: Context, e: StationEvent) = keep(ctx) { EventPlan.put(it, e) }
    suspend fun delete(ctx: Context, id: Long) = keep(ctx) { EventPlan.without(it, id) }

    /** Goes on to the end even if the page that asked is left, so that the list and the file always agree. */
    private suspend fun keep(ctx: Context, change: (List<StationEvent>) -> List<StationEvent>): Boolean = withContext(NonCancellable) { writing.withLock {
        if (!loaded) return@withLock false
        val now = change(all); val app = ctx.applicationContext
        val ok = withContext(Dispatchers.IO) {
            val f = file(app)
            runCatching { val o = f.startWrite(); try { o.write(EventPlan.write(now).toByteArray()); f.finishWrite(o) } catch (x: java.io.IOException) { f.failWrite(o); throw x } }.isSuccess
        }
        if (ok) all = now
        ok
    } }
}
