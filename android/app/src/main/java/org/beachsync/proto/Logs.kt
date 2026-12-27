package org.beachsync.proto

import android.content.Context
import android.os.Process
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

/** Clears old logs (LogPlan.kt) once in each process, when nothing plays, on a thread of the lowest priority. With Test features on, every log stays. */
object Logs {
    private var done = false

    fun tidy(ctx: Context, keepAll: Boolean) {
        if (done || keepAll || MainActivity.session != null) return
        done = true
        thread(name = "logs", priority = Thread.MIN_PRIORITY) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST)
            runCatching {
                val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
                val go = LogPlan.toClear(dir.listFiles().orEmpty().filter { it.isFile }.map { LogFile(it.name, it.length(), it.lastModified()) }, System.currentTimeMillis())
                for (n in go) { if (MainActivity.session != null) return@thread; File(dir, n).delete() }   // music has started: the rest another time
                if (go.isNotEmpty()) Log.i("BeachSync", "Logs: ${go.size} old files cleared")
            }
        }
    }
}
