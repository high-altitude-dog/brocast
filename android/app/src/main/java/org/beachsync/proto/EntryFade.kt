package org.beachsync.proto

import android.util.Log
import org.beachsync.proto.ui.earAt
import kotlin.math.PI
import kotlin.math.sin

/**
 * Coming in on the bar (hand-off 80, BL-090): after Play on Home's dock the music stays silent until a bar line and comes up over that bar. Volume only, set
 * from a thread of its own as the news does ([Playout.gain]): the timeline runs from the start, so nothing is heard earlier or later than it would be.
 * Whatever goes wrong, the volume ends at full.
 */
internal object EntryFade {
    /** One entry: [from] and [to] are the bar at the ear, on the boot clock; 0 until the music is ready and the bar is chosen. */
    class Entry(val run: Session, val asked: Long) {
        @Volatile var bar = 0L
        @Volatile var to = 0L
        @Volatile var from = 0L   // written last
    }

    @Volatile var now: Entry? = null
        private set
    /** How soon after Play the music can come in, by how long the last start took, so that the dock can say which bar it will be. */
    val soonestS get() = readyS + LEAD_S
    @Volatile private var readyS = 1.5

    /** Straight after the run has started. Main thread. */
    fun begin(run: Session) {
        val lib = LibraryStore.existing() ?: return
        if (newsOver()) return
        val e = Entry(run, Session.nowBoot())
        now = e
        run.setGain(0f)
        Thread({
            try { enter(e, lib) } catch (x: Exception) { Log.w("EntryFade", "enter: $x") } finally {
                // Over the music, the news has the volume. A run that has ended has no sound to set.
                if (!newsOver() && MainActivity.session === run) runCatching { run.setGain(1f) }
                if (now === e) now = null
            }
        }, "enter-the-set").start()
    }

    private fun newsOver() = News.phase == News.Phase.PLAYING || News.phase == News.Phase.ENDING
    private fun gone(e: Entry) = now !== e || MainActivity.session !== e.run || newsOver()

    private fun enter(e: Entry, lib: LibraryStore) {
        while (e.run.play.lastHeardBoot == Long.MIN_VALUE) {
            if (gone(e) || Session.nowBoot() - e.asked > GIVE_UP_NS) return
            Thread.sleep(20)
        }
        val boot = Session.nowBoot()
        readyS = ((boot - e.asked) / 1e9).coerceIn(0.2, 8.0)
        val (item, s) = earAt(lib, boot) ?: return
        val line = lib.beats(item.id)?.let { nextBarLine(it, s, LEAD_S) }?.takeIf { it.inS < 6.0 } ?: return   // no bars here: straight in
        e.bar = line.number
        e.to = boot + ((line.inS + line.barS) * 1e9).toLong()
        e.from = boot + (line.inS * 1e9).toLong()
        val lag = (e.run.lagInUseMs * 1e6).toLong()   // the volume changes as the sound leaves the phone, which is this much before the ear
        while (!gone(e)) {
            val x = ((Session.nowBoot() + lag - e.from).toDouble() / (e.to - e.from)).coerceIn(0.0, 1.0)
            e.run.setGain(sin(x * PI / 2).toFloat())
            if (x >= 1.0) return
            Thread.sleep(20)
        }
    }

    private const val LEAD_S = 0.3
    private const val GIVE_UP_NS = 10_000_000_000L
}
