package org.beachsync.proto

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** The pages behind the strips: designs, and paper. */
enum class Studio { DESIGNS, PRINT }

/** How far each event has been shared, app by app ([SharePlan]), in shares.txt in the app's own folder: numbers and names of apps, nothing of the event. Main thread; the file is read and written off it. */
object ShareStore {
    private var all by mutableStateOf<Map<Pair<Long, ShareApp>, ShareAt>>(emptyMap())
    var loaded by mutableStateOf(false)
        private set
    /** The strip that has the screen, and of which event; while Brocast runs. */
    var open by mutableStateOf<Pair<Long, ShareApp>?>(null)
    /** Asked for from the tile on Home: a page of the events' ones, and for which event. */
    var wanted by mutableStateOf<Pair<Long, Studio>?>(null)
    private val writing = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun file(ctx: Context) = AtomicFile(File(ctx.filesDir, "shares.txt"))
    fun of(event: Long, app: ShareApp) = all[event to app] ?: ShareAt()

    /** Reads it, once, after the events: what belongs to none of them goes. */
    suspend fun load(ctx: Context) {
        if (loaded) return
        EventStore.load(ctx); val app = ctx.applicationContext
        val was = withContext(Dispatchers.IO) { runCatching { SharePlan.read(String(file(app).readFully(), Charsets.UTF_8)) }.getOrDefault(emptyMap()) }
        if (!loaded) { all = SharePlan.tidy(was, EventStore.all.map { it.id }.toSet()); loaded = true }
    }

    fun put(ctx: Context, event: Long, app: ShareApp, s: ShareAt) = change(ctx) { it + ((event to app) to s) }
    /** The event is gone. */
    suspend fun forget(ctx: Context, event: Long) { DesignStore.forget(ctx, event); load(ctx); if (open?.first == event) open = null; change(ctx) { m -> m.filterKeys { it.first != event } } }

    /** Always the latest, one after another; it goes on to the end whatever page is left. */
    private fun change(ctx: Context, how: (Map<Pair<Long, ShareApp>, ShareAt>) -> Map<Pair<Long, ShareApp>, ShareAt>) {
        if (!loaded) return
        all = how(all); val app = ctx.applicationContext
        scope.launch { writing.withLock { val text = SharePlan.write(all); withContext(Dispatchers.IO) { val f = file(app); runCatching { val o = f.startWrite(); try { o.write(text.toByteArray()); f.finishWrite(o) } catch (x: java.io.IOException) { f.failWrite(o) } } } } }
    }
}
