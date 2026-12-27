package org.beachsync.proto

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs "Party here" (PartyPlan.kt has its rules): while a screen shows it, or once this phone has joined, it takes in what the phones on this Wi-Fi say, and
 * once joined says the same of this one every 2 s. One sleepy thread of its own; it reads what playback publishes and never touches it. Joining lasts until
 * Leave, or until the app closes.
 */
object Party {
    @Volatile var joined = false; private set
    /** The last speaker test this phone finished: phones that share one heard each other. */
    @Volatile var test = 0; private set
    /** What this phone says of itself; null while Brocast is neither on screen nor playing. From the activity. */
    @Volatile var mine: (() -> PartyCard?)? = null; private set
    private val list = PartyList()
    private val watching = AtomicInteger()
    private var worker: Thread? = null
    private val bell = Object()
    private val ear: (ByteArray, RoomFrom) -> Unit = { b, who ->
        PartyWire.read(b)?.let { c -> synchronized(list) { list.take(who.key, who.nym, c, SystemClock.elapsedRealtime(), who.host) } }
    }
    private var app: Context? = null
    /** A speaker test wants the Wi-Fi to itself. */
    @Volatile var hush = false

    fun setUp(ctx: Context, card: () -> PartyCard?) { app = ctx.applicationContext; mine = card }

    fun guests(): List<PartyGuest> = synchronized(list) { list.here(SystemClock.elapsedRealtime()) }

    /** A screen that shows the party came or went. */
    fun watch(on: Boolean) { if (on) { watching.incrementAndGet(); wake() } else watching.decrementAndGet() }

    fun join() { joined = true; wake() }

    fun leave() {
        val c = runCatching { mine?.invoke() }.getOrNull()
        joined = false
        if (c != null) repeat(2) { PearsEngine.roomSend(PartyWire.pack(PartyCard(c.model, false, false, c.out, Double.NaN, Double.NaN, 0))) }
    }

    /** A speaker test gave a result: these phones are in one place, so they're a party (user, 26 Dec 2026). */
    fun heardTogether(session: Int) { test = session; join() }

    @Synchronized private fun wake() {
        synchronized(bell) { bell.notifyAll() }
        if (worker?.isAlive == true) return
        worker = Thread({ run() }, "party").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }

    private fun run() {
        PearsEngine.roomListen(ear)
        while (true) {
            synchronized(this) { if (!joined && watching.get() <= 0) { PearsEngine.roomLeave(ear); worker = null; return } }
            val c = if (joined) runCatching { mine?.invoke() }.getOrNull() else null
            if (c != null) PearsEngine.roomSend(PartyWire.pack(c)) else PearsEngine.roomOpen()
            if (c != null && !hush) compare()
            synchronized(bell) { bell.wait(PartyWire.EVERY_MS) }
        }
    }

    /** One guest's clock against this one's, each about every 10 s. It only looks: neither clock is moved. */
    private fun compare() {
        val ctx = app ?: return
        val g = synchronized(list) { list.next(SystemClock.elapsedRealtime(), 10_000L) } ?: return
        val gap = PeerTime.gapTo(ctx, g.host, g.card.port) ?: return
        synchronized(list) { list.measured(g.key, gap) }
        runCatching {
            val f = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "party.csv")
            if (f.length() > 1_000_000L) f.renameTo(File(f.parentFile, "party-old.csv"))
            val fresh = !f.exists()
            f.appendText((if (fresh) "time,phone,model,ahead_us,plus_minus_us,answers,my_time_from,my_claim_us,their_claim_us\n" else "") + "%s,%s,%s,%.1f,%.1f,%d,%s,%.1f,%.1f\n".format(Locale.ROOT,
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.UK).format(Date()), g.nym ?: "", g.card.model.replace(',', ' '), gap.ms * 1000, gap.pmMs * 1000, gap.count,
                FlowTime.mode(SystemClock.elapsedRealtimeNanos())?.name ?: "", gap.mineMs * 1000, gap.theirsMs * 1000))
        }
    }
}
