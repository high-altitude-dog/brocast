package org.beachsync.proto

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.DeadObjectException
import android.os.StatFs
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/**
 * The new app's half of a move (docs/moving.md). Each step can be broken off by anything, a flat battery too, and goes on at the next start:
 * COPY begins again from nothing (the old app has stopped and has everything), then the old app is told that it's over for good, then PLACE and MUSIC go on
 * from where they were. Nothing else of the app may have started: [MoveActivity] runs in a process of its own making, and each stage ends in a fresh one.
 */
object MoveIn {
    /** The app id that this one takes over from. */
    val FROM: String = BuildConfig.MOVE_FROM

    class Old(val station: Boolean, val sets: Int, val bytes: Long)
    private class Stop(val why: MovePlan.Cant, val short: Long = 0L) : Exception(why.name)

    var part by mutableFloatStateOf(0f)
        private set
    var done by mutableIntStateOf(0)
        private set
    var of by mutableIntStateOf(0)
        private set
    var failed by mutableStateOf<Pair<MovePlan.Cant, Long>?>(null)
    @Volatile private var stop = false

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("move", Context.MODE_PRIVATE)
    fun step(ctx: Context) = runCatching { MovePlan.Step.valueOf(prefs(ctx).getString("step", null) ?: "ASK") }.getOrDefault(MovePlan.Step.ASK)
    fun set(ctx: Context, s: MovePlan.Step) { check(prefs(ctx).edit().putString("step", s.name).commit()) { "not kept" } }

    /** Whether this start belongs to the move: one is under way, or this is a new install beside the app it takes over from. */
    fun due(ctx: Context): Boolean {
        if (ctx.packageName == FROM) return false
        return when (step(ctx)) {
            MovePlan.Step.DONE, MovePlan.Step.FRESH -> false
            MovePlan.Step.ASK -> ctx.getSharedPreferences("proto", Context.MODE_PRIVATE).all.isEmpty() && beside(ctx) != MovePlan.Beside.NONE
            else -> true
        }
    }

    /** Whether the old app is on this phone, signed as this one is, and knows how to move. Cheap: it isn't asked yet. */
    private fun beside(ctx: Context): MovePlan.Beside = runCatching {
        if (ctx.packageManager.checkSignatures(ctx.packageName, FROM) != android.content.pm.PackageManager.SIGNATURE_MATCH) MovePlan.Beside.NONE
        else if (there(ctx)) MovePlan.Beside.READY else MovePlan.Beside.OLDER
    }.getOrDefault(MovePlan.Beside.NONE)

    /** Off the main thread. [MovePlan.Beside.READY] with nothing more: it's there and didn't answer. */
    fun look(ctx: Context): Pair<MovePlan.Beside, Old?> {
        val b = beside(ctx)
        if (b != MovePlan.Beside.READY) return b to null
        val l = runCatching { ask(ctx, "look") }.getOrNull() ?: return b to null
        return if (l.getString("out") == MovePlan.Out.GONE.name) MovePlan.Beside.GONE to null else b to Old(l.getBoolean("station"), l.getInt("sets"), l.getLong("bytes"))
    }

    /** The old app ends its process in between, so each question finds it anew; a client that isn't "unstable" would be ended with it. */
    private fun <T> old(ctx: Context, f: (android.content.ContentProviderClient) -> T): T {
        repeat(2) { i ->
            val c = ctx.contentResolver.acquireUnstableContentProviderClient("$FROM.move") ?: throw Stop(MovePlan.Cant.SILENT)
            try { return f(c) } catch (e: DeadObjectException) { if (i == 1) throw e } finally { c.close() }
        }
        throw Stop(MovePlan.Cant.SILENT)
    }
    private fun ask(ctx: Context, what: String, arg: String? = null): Bundle = old(ctx) { it.call(what, arg, null) } ?: throw Stop(MovePlan.Cant.SILENT)

    /** Copying was broken off, and the old app was told to go on meanwhile: then nothing goes on by itself. Off the main thread. */
    fun settle(ctx: Context) { if (!busy && step(ctx) == MovePlan.Step.COPY && runCatching { ask(ctx, "look").getString("out") }.getOrNull() == MovePlan.Out.HERE.name) forget(ctx) }

    @Volatile private var busy = false
    private var then: () -> Unit = {}

    /** One stage after another, on a thread of its own. [next]: a fresh process is due. Called again by a page that was closed and opened: the same run tells the new one. */
    @Synchronized
    fun go(ctx: Context, next: () -> Unit) {
        then = next
        if (busy) return
        busy = true; failed = null; stop = false
        Thread({
            try {
                when (step(ctx)) {
                    MovePlan.Step.ASK, MovePlan.Step.COPY -> { copy(ctx); place(ctx) }
                    MovePlan.Step.PLACE -> place(ctx)
                    MovePlan.Step.MUSIC -> music(ctx)
                    else -> {}
                }
                synchronized(this) { busy = false; then() }
            } catch (e: Stop) { Log.i("Brocast", "Move: ${e.why}"); busy = false; failed = e.why to e.short } catch (e: Exception) {
                Log.w("Brocast", "Move: broke off", e); busy = false; failed = MovePlan.Cant.BROKE to 0L
            }
        }, "move-in").start()
    }

    /** Only while copying: the old app goes on as if nothing had happened. */
    fun cancel() { stop = true }

    private fun there(ctx: Context) = ctx.packageManager.resolveContentProvider("$FROM.move", 0) != null
    private fun staged(ctx: Context) = File(ctx.dataDir, "moving")

    private fun copy(ctx: Context) {
        part = 0f
        val to = staged(ctx); to.deleteRecursively()
        val b = ask(ctx, "begin")
        b.getString("no")?.let { throw Stop(MovePlan.Cant.valueOf(it)) }
        set(ctx, MovePlan.Step.COPY)
        try {
            // Its process ends about 2.5 s after "begin"; the one that answers next has nothing open.
            val by = System.nanoTime() + 20_000_000_000L
            while (!runCatching { ask(ctx, "look").getBoolean("still") }.getOrDefault(false)) { if (stop) throw Stop(MovePlan.Cant.STOPPED); if (System.nanoTime() > by) throw Stop(MovePlan.Cant.SILENT); Thread.sleep(500) }
            val all = listOf(MovePlan.Root.FILES, MovePlan.Root.PREFS, MovePlan.Root.KEPT).flatMap { r -> list(ctx, r).first.map { Triple(r, it.first, it.second) } }
            val largest = list(ctx, MovePlan.Root.MUSIC).first.maxOfOrNull { it.second } ?: 0L
            val bytes = all.sumOf { it.third }
            val short = MovePlan.room(bytes, largest) - StatFs(ctx.filesDir.path).availableBytes
            if (short > 0) throw Stop(MovePlan.Cant.ROOM, short)
            var had = 0L
            for ((root, path, size) in all) {
                if (stop) throw Stop(MovePlan.Cant.STOPPED)
                fetch(ctx, root, path, size, File(File(to, root.name), path)) { part = (had + it).toFloat() / maxOf(1L, bytes) }
                had += size
            }
            val s = ask(ctx, "secrets")
            secret(ctx, IdentitySecret, s, "identity"); secret(ctx, StationSecret, s, "station")
            if (stop) throw Stop(MovePlan.Cant.STOPPED)
        } catch (e: Exception) {
            val wentOn = runCatching { ask(ctx, "look").getString("out") }.getOrNull() == MovePlan.Out.HERE.name   // it was told to, over there
            if (!wentOn) runCatching { ask(ctx, "cancel") }
            forget(ctx)
            throw if (wentOn) Stop(MovePlan.Cant.STOPPED) else e
        }
        set(ctx, MovePlan.Step.PLACE)
    }

    /** What was copied goes, so that no name or station is left here while the old app has them. */
    private fun forget(ctx: Context) {
        staged(ctx).deleteRecursively(); IdentitySecret.forget(ctx); StationSecret.forget(ctx); Identity.forgetUnsealed(ctx)
        set(ctx, MovePlan.Step.ASK)
    }

    private fun secret(ctx: Context, into: SealedSecret, s: Bundle, name: String) {
        val secret = s.getString(name) ?: return
        val of = s.getString(name + "Of")
        if (of != null) into.save(ctx, secret, of) else Identity.keepUnsealed(ctx, secret)
    }

    private fun list(ctx: Context, root: MovePlan.Root): Pair<List<Pair<String, Long>>, Boolean> {
        val b = ask(ctx, "list", root.name); val sizes = b.getLongArray("sizes")!!
        return b.getStringArray("names")!!.mapIndexed { i, n -> n to sizes[i] }.filter { MovePlan.safe(it.first) } to b.getBoolean("inApp")
    }

    private fun fetch(ctx: Context, root: MovePlan.Root, path: String, size: Long, to: File, soFar: (Long) -> Unit) {
        to.parentFile?.mkdirs()
        val uri = Uri.Builder().scheme("content").authority("$FROM.move").appendPath(root.name).apply { path.split('/').forEach { appendPath(it) } }.build()
        old(ctx) { c ->
            (c.openFile(uri, "r") ?: throw Stop(MovePlan.Cant.SILENT)).use { fd ->
                java.io.FileInputStream(fd.fileDescriptor).use { i -> to.outputStream().use { o ->
                    val b = ByteArray(1 shl 18); var n = 0L
                    while (true) { val k = i.read(b); if (k < 0) break; o.write(b, 0, k); n += k; soFar(n) }
                    o.fd.sync()
                } }
            }
        }
        if (to.length() != size) throw java.io.IOException("short")
    }

    private fun place(ctx: Context) {
        // From here on there's no way back: the old app never starts again. If it was told to go on meanwhile, nothing has moved.
        if (there(ctx) && !ask(ctx, "commit").getBoolean("ok")) { forget(ctx); throw Stop(MovePlan.Cant.STOPPED) }
        stop = false; part = 1f
        for (root in listOf(MovePlan.Root.FILES, MovePlan.Root.PREFS, MovePlan.Root.KEPT)) {
            val base = MoveOut.base(ctx, root) ?: continue
            base.mkdirs()
            for (f in File(staged(ctx), root.name).listFiles().orEmpty()) {
                val to = File(base, f.name)
                to.deleteRecursively()
                if (!f.renameTo(to)) { check(f.copyRecursively(to, overwrite = true)) { "not placed" }; f.deleteRecursively() }
            }
        }
        staged(ctx).deleteRecursively()
        set(ctx, MovePlan.Step.MUSIC)
    }

    /** The sets, one by one: a whole copy here, then the old app's is deleted, then this one takes its name. The folder is Documents/Brocast from now on. */
    private fun music(ctx: Context) {
        part = 0f; done = 0; of = 0
        val p = prefs(ctx)
        if (!there(ctx)) { SharedLibrary.movedIn(ctx, false); set(ctx, MovePlan.Step.DONE); return }   // it was removed meanwhile
        val (all, inApp) = list(ctx, MovePlan.Root.MUSIC)
        SharedLibrary.movedIn(ctx, inApp)
        val dir = SharedLibrary.dir(ctx)
        p.getString("taking", null)?.let { t -> val temp = File(dir, "$t$TAKING"); if (temp.isFile && all.none { it.first == t }) temp.renameTo(File(dir, t)) }
        of = all.size
        val bytes = all.sumOf { it.second }; var had = 0L
        for ((path, size) in all) {
            val to = File(dir, path); val temp = File(dir, "$path$TAKING")
            val short = size + 20_000_000L - StatFs(ctx.filesDir.path).availableBytes
            if (short > 0) throw Stop(MovePlan.Cant.ROOM, short)
            fetch(ctx, MovePlan.Root.MUSIC, path, size, temp) { part = (had + it).toFloat() / maxOf(1L, bytes) }
            check(p.edit().putString("taking", path).commit()) { "not kept" }
            if (ask(ctx, "took", path).getBoolean("ok") && temp.renameTo(to)) done++ else { Log.w("Brocast", "Move: $path stays"); temp.delete() }
            had += size
        }
        if (done < of && !p.getBoolean("twice", false)) { p.edit().putBoolean("twice", true).commit(); throw java.io.IOException("${of - done} files stayed") }
        runCatching { ask(ctx, "over") }
        set(ctx, MovePlan.Step.DONE)
    }
    private const val TAKING = ".taking"
}
