package org.beachsync.proto

import android.content.Context
import org.beachsync.proto.ui.TestFeatures
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Every reaction this phone sent, saw or refused, in `reactions.csv` (Test features; user, 26 Dec): set two phones' files side by side to see whether a
 * reaction arrived, by which way and how late. Kept on the phone and never sent. The event log gets the same line without the sender's name.
 * Off the main thread and nowhere near the audio thread.
 */
object ReactLog {
    private val NAMES = listOf("fire", "bolt", "love", "wow", "party", "arooo")
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "react-log").apply { priority = Thread.MIN_PRIORITY; isDaemon = true } }

    /** From the engine: `what` is sent, seen or refused. */
    fun heard(ctx: Context?, j: JSONObject) {
        if (!TestFeatures.on) return
        val what = j.optString("what"); val name = NAMES.getOrNull(j.optInt("e", -1)) ?: "?"
        val phones = j.optInt("phones", -1); val hops = j.optInt("hops", -1); val took = if (j.isNull("took")) null else j.optLong("took")
        val nym = if (j.isNull("nym")) "" else j.optString("nym"); val why = if (j.isNull("why")) "" else j.optString("why")
        when (what) {
            "sent" -> PearsEngine.note(if (phones > 0) "Reaction sent: $name, to $phones ${if (phones == 1) "phone" else "phones"}" else "Reaction sent: $name, but no phone was linked to get it", "")
            "seen" -> PearsEngine.note("Reaction seen: $name", "Passed on $hops times on the way; ${took ?: "?"} ms after it was sent, by the two phones' own times.")
            else -> PearsEngine.note("Reaction not taken: $name ($why)", "")
        }
        write(ctx, listOf(what, name, nym, if (phones < 0) "" else phones, if (hops < 0) "" else hops, took ?: "", why))
    }

    private fun write(ctx: Context?, cells: List<Any>) {
        val c = ctx?.applicationContext ?: return
        val at = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.UK).format(Date())
        io.execute {
            runCatching {
                val f = File(c.getExternalFilesDir(null) ?: c.filesDir, "reactions.csv")
                if (f.length() > 1_000_000L) f.renameTo(File(f.parentFile, "reactions-old.csv"))
                val head = if (f.exists()) "" else "time,what,reaction,from,phones_sent_to,times_passed_on,took_ms,why\n"
                f.appendText(head + at + "," + cells.joinToString(",") { it.toString().replace(',', ' ') } + "\n")
            }
        }
    }
}
