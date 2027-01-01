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

/**
 * The listener's own designs (designs.txt, for every event), and for each event which ones it uses and what was posted where (posts.txt: numbers and names of apps, nothing of the event).
 * In the app's own folder, [DesignPlan] is the rules. Main thread; the files are read and written off it. Never log a design: it can hold words of the listener's.
 */
object DesignStore {
    var own by mutableStateOf<List<Design>>(emptyList())
        private set
    private var picks by mutableStateOf<Map<Pair<Long, DesignKind>, String>>(emptyMap())
    var log by mutableStateOf<List<Posted>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    private val writing = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun designs(ctx: Context) = AtomicFile(File(ctx.filesDir, "designs.txt"))
    private fun posts(ctx: Context) = AtomicFile(File(ctx.filesDir, "posts.txt"))
    private fun text(f: AtomicFile) = runCatching { String(f.readFully(), Charsets.UTF_8) }.getOrNull()

    /** Reads them, once, after the events: what belongs to none of them goes. */
    suspend fun load(ctx: Context) {
        if (loaded) return
        EventStore.load(ctx); val app = ctx.applicationContext
        val (d, p) = withContext(Dispatchers.IO) { DesignPlan.read(text(designs(app))) to DesignPlan.readPosts(text(posts(app))) }
        if (loaded) return
        val there = EventStore.all.map { it.id }.toSet()
        own = d; picks = p.first.filterKeys { it.first in there }; log = p.second.filter { it.event in there }; loaded = true
    }

    fun inUse(e: StationEvent, kind: DesignKind) = DesignPlan.inUse(picks[e.id to kind], kind, own, e.photo > 0)
    fun use(ctx: Context, event: Long, kind: DesignKind, id: String) { if (!loaded) return; picks = picks + ((event to kind) to id); keepPosts(ctx) }

    fun put(ctx: Context, d: Design) { if (!loaded || !d.own) return; own = DesignPlan.put(own, d); keepDesigns(ctx) }
    fun delete(ctx: Context, id: String) { if (!loaded) return; own = own.filter { it.id != id }; keepDesigns(ctx) }

    fun posted(ctx: Context, p: Posted) { if (!loaded) return; log = (log + p).takeLast(DesignPlan.LOG_MAX); keepPosts(ctx) }
    fun undo(ctx: Context, event: Long, app: ShareApp) { if (!loaded) return; log = DesignPlan.undo(log, event, app); keepPosts(ctx) }
    /** The event is gone. */
    suspend fun forget(ctx: Context, event: Long) { load(ctx); picks = picks.filterKeys { it.first != event }; log = log.filter { it.event != event }; keepPosts(ctx) }

    private fun keepDesigns(ctx: Context) = keep(ctx, ::designs) { DesignPlan.write(own) }
    private fun keepPosts(ctx: Context) = keep(ctx, ::posts) { DesignPlan.writePosts(picks, log) }
    /** Always the latest, one after another; it goes on to the end whatever page is left. */
    private fun keep(ctx: Context, file: (Context) -> AtomicFile, what: () -> String) { val app = ctx.applicationContext
        scope.launch { writing.withLock { val t = what(); withContext(Dispatchers.IO) { val f = file(app); runCatching { val o = f.startWrite(); try { o.write(t.toByteArray()); f.finishWrite(o) } catch (x: java.io.IOException) { f.failWrite(o) } } } } }
    }
}
