package org.beachsync.proto

import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue

/**
 * A CSV file written on its own thread, so no caller ever waits for storage. If the phone is full or the folder has gone, the log ends there and the music
 * plays on: nothing here may stop the app. [thinAfter]: past this many rows only one in ten is kept, so a phone that plays for weeks doesn't fill up.
 */
class CsvLog(file: File, header: String, private val thinAfter: Long = Long.MAX_VALUE) {
    private val queue = LinkedBlockingQueue<String>()
    private val out = try { BufferedWriter(FileWriter(file)) } catch (_: IOException) { null }
    @Volatile var ended = out == null; private set
    private val writer = Thread({
        var n = 0L
        try {
            while (out != null) {
                val line = queue.take()
                if (line == STOP) break
                if (++n > thinAfter && n % 10 != 0L) continue
                out.write(line); out.newLine()
                if (queue.isEmpty()) out.flush()
            }
        } catch (_: InterruptedException) {
        } catch (_: IOException) {
        } finally {
            ended = true
            queue.clear()
            try { out?.close() } catch (_: IOException) { }
        }
    }, "csv-${file.name}")

    init {
        queue.offer(header)
        writer.start()
    }

    fun row(vararg v: Any?) {
        if (ended) return
        queue.offer(v.joinToString(",") { x ->
            when (x) {
                null -> ""
                is Double -> if (x.isNaN()) "" else x.toString()
                else -> x.toString()
            }
        })
    }

    fun close() { queue.offer(STOP) }

    private companion object { const val STOP = "\u0000STOP" }
}
