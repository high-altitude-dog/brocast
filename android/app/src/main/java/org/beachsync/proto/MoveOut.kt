package org.beachsync.proto

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import java.io.File
import java.io.FileNotFoundException

/** Whether this install has moved out ([MovePlan.Out]), and to which app. Asked before anything starts. */
object Moved {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("move", Context.MODE_PRIVATE)
    fun out(ctx: Context) = runCatching { MovePlan.Out.valueOf(prefs(ctx).getString("out", null) ?: "HERE") }.getOrDefault(MovePlan.Out.HERE)
    /** Nothing may start here: no engine, no music, no jobs. The name and the station may already be on the air from the new app. */
    fun shut(ctx: Context) = out(ctx) != MovePlan.Out.HERE
    fun to(ctx: Context): String? = prefs(ctx).getString("to", null)
    /** On the disk before anybody is told. */
    fun over(ctx: Context) = prefs(ctx).edit().putBoolean("over", true).commit()
    fun isOver(ctx: Context) = prefs(ctx).getBoolean("over", false)
    fun set(ctx: Context, o: MovePlan.Out, to: String? = to(ctx)) = prefs(ctx).edit().putString("out", o.name).putString("to", to).commit()
}

/**
 * The old app's half of a move (docs/moving.md): it hands what's the listener's to a Brocast with another app id on the same phone. Any app may call this, and
 * only one signed with Brocast's own release key is answered. Before anything is handed over this app stops, engine and all: `begin` ends the process, and
 * the next one starts shut. Never log what `secrets` gives.
 */
class MoveOut : ContentProvider() {
    /** This process began shut, so nothing here has a file open. */
    private var still = false

    override fun onCreate(): Boolean { still = Moved.shut(context!!); return true }

    private fun friend(): Boolean {
        val uid = Binder.getCallingUid()
        return uid != Process.myUid() && context!!.packageManager.checkSignatures(Process.myUid(), uid) == android.content.pm.PackageManager.SIGNATURE_MATCH
    }
    private fun guard() { if (!friend()) throw SecurityException("not Brocast") }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        guard()
        val ctx = context!!; val out = Moved.out(ctx); val r = Bundle()
        when (method) {
            "look" -> {
                val sets = if (out == MovePlan.Out.GOING) emptyList() else SharedLibrary.sets(ctx)   // not worth the walk while it polls
                r.putString("out", out.name); r.putBoolean("still", still)
                r.putBoolean("station", StationSecret.exists(ctx)); r.putInt("sets", sets.count { it.first.endsWith(".opus") }); r.putLong("bytes", sets.sumOf { it.second.length() })
            }
            "begin" -> when {
                out == MovePlan.Out.GONE || still && out == MovePlan.Out.GOING -> r.putBoolean("ok", true)
                Handover.give.at == Giving.WAITING || Handover.give.at == Giving.DIGITS || Handover.take?.at in listOf(Taking.REACHING, Taking.ASK) -> r.putString("no", MovePlan.Cant.BUSY.name)
                else -> {
                    val who = callingPackage
                    if (!Moved.set(ctx, MovePlan.Out.GOING, who)) throw IllegalStateException("not kept")
                    Log.i("Brocast", "Move: stopping here, to $who")
                    Handler(Looper.getMainLooper()).post { MainActivity.bassHook?.finishAndRemoveTask(); SessionService.end(ctx) }
                    PearsEngine.stop()
                    Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, END_MS)
                    r.putBoolean("ok", true)
                }
            }
            "secrets" -> { ready(out)
                // Its own name can't be opened just now (Identity.forStart tries at three starts before it gives one up): then the move waits too.
                check(!IdentitySecret.exists(ctx) || IdentitySecret.load(ctx) != null) { "the name does not open" }
                IdentitySecret.load(ctx)?.let { (s, k) -> r.putString("identity", s); r.putString("identityOf", k) } ?: Identity.unsealed(ctx)?.let { r.putString("identity", it) }
                StationSecret.load(ctx)?.let { (s, k) -> r.putString("station", s); r.putString("stationOf", k) }
            }
            "list" -> { ready(out)
                val files = list(MovePlan.Root.valueOf(arg!!))
                r.putStringArray("names", files.map { it.first }.toTypedArray()); r.putLongArray("sizes", files.map { it.second.length() }.toLongArray())
                if (arg == MovePlan.Root.MUSIC.name) r.putBoolean("inApp", SharedLibrary.choice(ctx) == SharedLibrary.APP)
            }
            "commit" -> {
                val ok = still && (out == MovePlan.Out.GONE || out == MovePlan.Out.GOING && Moved.set(ctx, MovePlan.Out.GONE))
                if (ok) ctx.getSystemService(android.app.job.JobScheduler::class.java)?.cancelAll()
                r.putBoolean("ok", ok)
            }
            "cancel" -> if (out == MovePlan.Out.GOING && Moved.set(ctx, MovePlan.Out.HERE, null)) {
                still = false
                Handler(Looper.getMainLooper()).postDelayed({ if (!Moved.shut(ctx)) Process.killProcess(Process.myPid()) }, 300)   // the next start is an ordinary one
                r.putBoolean("ok", true)
            }
            // The new app has tried everything twice: what's left of the music stays where it is.
            "over" -> r.putBoolean("ok", out == MovePlan.Out.GONE && Moved.over(ctx))
            // A set the new app has a whole copy of. Only once this app has gone for good: until then it may still need its music.
            "took" -> r.putBoolean("ok", out == MovePlan.Out.GONE && list(MovePlan.Root.MUSIC).firstOrNull { it.first == arg }?.second?.delete() == true)
            else -> throw IllegalArgumentException(method)
        }
        return r
    }

    private fun ready(out: MovePlan.Out) { check(still && out != MovePlan.Out.HERE) { "not stopped" } }

    private fun list(root: MovePlan.Root): List<Pair<String, File>> = of(context!!, root).filter { MovePlan.goes(root, it.first) }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        guard()
        ready(Moved.out(context!!))
        val at = uri.pathSegments; val path = at.drop(1).joinToString("/")
        if (mode != "r") throw FileNotFoundException("$uri")
        val root = runCatching { MovePlan.Root.valueOf(at[0]) }.getOrNull()
        val base = root?.let { base(context!!, it) }
        val f = base?.let { File(it, path) }
        if (root == null || f == null || !MovePlan.goes(root, path) || !f.isFile || !f.canonicalPath.startsWith(base.canonicalPath + "/")) throw FileNotFoundException("$uri")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0

    companion object {
        /** The engine is asked to close first ([PearsEngine.stop] gives it 2 s). */
        private const val END_MS = 2500L

        fun base(ctx: Context, root: MovePlan.Root): File? = when (root) {
            MovePlan.Root.FILES -> ctx.filesDir
            MovePlan.Root.PREFS -> File(ctx.dataDir, "shared_prefs")
            MovePlan.Root.KEPT -> ctx.getExternalFilesDir(null)
            MovePlan.Root.MUSIC -> SharedLibrary.dir(ctx)
        }

        private fun of(ctx: Context, root: MovePlan.Root): List<Pair<String, File>> {
            if (root == MovePlan.Root.MUSIC) return SharedLibrary.sets(ctx)
            val base = base(ctx, root) ?: return emptyList()
            // Settings that were being written when the process ended: Android goes back to the copy it made first, and so does this.
            if (root == MovePlan.Root.PREFS) base.listFiles { f -> f.name.endsWith(".xml.bak") }?.forEach { it.renameTo(File(base, it.name.removeSuffix(".bak"))) }
            return base.walkTopDown().filter { it.isFile }.map { it.relativeTo(base).path to it }.toList()
        }
        /** Sets still to be fetched by the new app. */
        fun left(ctx: Context) = if (Moved.isOver(ctx)) 0 else SharedLibrary.sets(ctx).size
    }
}
