package org.beachsync.proto

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import android.os.SystemClock
import kotlin.math.abs

/**
 * The audio thread. Each 5 ms chunk: work out when its first frame will leave the phone (from Android's
 * output time stamp), convert that to flowtime, add the headphone lag, and let the Renderer fill it.
 * Lean on purpose: no allocation, no locks, no logging in the loop.
 */
class Playout(
    private val renderer: Renderer,
    private val stream: StreamClient?,
    private val lagNs: Long,
    private val nudge: NudgeControl,
) : Thread("playout") {
    @Volatile var running = true
    @Volatile var state = "starting"
    @Volatile var aheadMs = Double.NaN      // how far ahead of the output the next frame is written
    @Volatile var underruns = 0
    @Volatile var stampDevUs = Double.NaN   // average disagreement between successive output time stamps
    @Volatile var track: AudioTrack? = null
    @Volatile var error: String? = null
    /** A temporary diagnostic offset on top of the headphone lag, in ns, set from the Sync view. Larger plays earlier. 0 unless someone is testing. */
    @Volatile var extraLagNs = 0L
    /** Silenced for a phone call. Volume only: the timeline keeps running, so the music comes back in sync. */
    @Volatile var muted = false
        set(v) { field = v; track?.setVolume(if (v) 0f else gain) }
    /** The music's level, 0..1, for news over the music (hand-off 47). Set from the news thread, never read in the loop: AudioTrack applies it. */
    @Volatile var gain = 1f
        set(v) { field = v; if (!muted) track?.setVolume(v) }
    /**
     * When the listener actually hears music (user, 29 Nov: the beat counter starts then, not on Play), on the boot clock at the ear:
     * the first audible frame's output time stamp plus the headphone lag. [heardFromBoot] is the start of the current stretch of sound
     * (reset after [HEARD_GAP_NS] of silence or mute), [lastHeardBoot] the last audible frame written. Written in that order, so a reader
     * that reads [lastHeardBoot] first never sees a new stretch's end with an old start. Long.MAX_VALUE / MIN_VALUE until there is sound.
     */
    @Volatile var heardFromBoot = Long.MAX_VALUE
    @Volatile var lastHeardBoot = Long.MIN_VALUE

    override fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val t = try { makeTrack() } catch (e: Exception) { error = e.toString(); state = "audio failed"; return }
        track = t
        if (muted) t.setVolume(0f) else if (gain != 1f) t.setVolume(gain)
        val buf = FloatArray(CHUNK * 2)
        val ts = AudioTimestamp()
        var written = 0L
        var tsFrame = 0L
        var tsBoot = 0L
        var haveTs = false
        var lastQuery = 0L
        var m2b = monoToBootNs()
        var lastM2b = SystemClock.elapsedRealtimeNanos()
        var dev = Double.NaN
        t.play()
        try {
            while (running) {
                val now = SystemClock.elapsedRealtimeNanos()
                if (now - lastM2b > 1_000_000_000L) { m2b = monoToBootNs(); lastM2b = now }
                if (now - lastQuery >= 20_000_000L) {
                    lastQuery = now
                    if (t.getTimestamp(ts) && ts.framePosition > 0) {
                        val boot = ts.nanoTime + m2b
                        if (haveTs && ts.framePosition != tsFrame) {
                            val predicted = tsBoot + (ts.framePosition - tsFrame) * 1_000_000_000L / Renderer.RATE
                            val d = abs(boot - predicted) / 1e3
                            dev = if (dev.isNaN()) d else 0.95 * dev + 0.05 * d
                            stampDevUs = dev
                        }
                        tsFrame = ts.framePosition; tsBoot = boot; haveTs = true
                    }
                }
                val hold = nudge.state   // one read: the fit and its held gap always belong together
                val fit = hold.fit
                val m = stream?.manifest
                if (fit == null) {
                    renderer.silence(buf, CHUNK); renderer.reset(); state = "waiting for flowtime"
                } else if (!haveTs) {
                    renderer.silence(buf, CHUNK); state = "waiting for the output time stamp"
                } else if (stream != null && m == null) {
                    renderer.silence(buf, CHUNK); state = "waiting for the stream"
                } else {
                    // boot-clock time at which frame `written` leaves the phone, then flowtime at the ear
                    val bootOut = tsBoot + (written - tsFrame) * 1_000_000_000L / Renderer.RATE
                    aheadMs = (bootOut - now) / 1e6
                    val ear = fit.utcAt(bootOut) + lagNs + extraLagNs
                    val held = hold.heldAt(bootOut)
                    if (m == null) {
                        renderer.ticks(buf, CHUNK, ear - held); state = "ticking"
                    } else {
                        renderer.stream(buf, CHUNK, ear, m.startNs, m.dMs * 1_000_000L, held, hold.rateAt(bootOut)); state = "streaming"
                        if (!muted) markHeard(buf, bootOut + lagNs + extraLagNs)
                    }
                }
                t.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
                written += CHUNK
                underruns = t.underrunCount
            }
        } finally {
            track = null
            t.pause(); t.flush(); t.release()
        }
    }

    /**
     * After rendering, before the write: finds the chunk's first and last frames above [HEARD_LEVEL] and turns them into ear times.
     * Reads the buffer only (two short loops over 240 frames, no allocation), so the timing path is unchanged. [earBoot0] is frame 0's ear time.
     */
    private fun markHeard(buf: FloatArray, earBoot0: Long) {
        var first = -1
        var last = -1
        for (i in 0 until CHUNK) {
            if (abs(buf[2 * i]) > HEARD_LEVEL || abs(buf[2 * i + 1]) > HEARD_LEVEL) { first = i; break }
        }
        if (first < 0) return
        for (i in CHUNK - 1 downTo first) {
            if (abs(buf[2 * i]) > HEARD_LEVEL || abs(buf[2 * i + 1]) > HEARD_LEVEL) { last = i; break }
        }
        val a = earBoot0 + first * 1_000_000_000L / Renderer.RATE
        val prev = lastHeardBoot
        if (prev == Long.MIN_VALUE || a - prev > HEARD_GAP_NS) heardFromBoot = a
        lastHeardBoot = earBoot0 + last * 1_000_000_000L / Renderer.RATE
    }

    private fun makeTrack(): AudioTrack {
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(Renderer.RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val min = AudioTrack.getMinBufferSize(Renderer.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min * 2, CHUNK * 8 * 4))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
    }

    companion object {
        const val CHUNK = 240   // 5 ms at 48 kHz
        const val HEARD_LEVEL = 0.001f              // -60 dBFS: below this a frame counts as silence
        const val HEARD_GAP_NS = 1_500_000_000L     // this much silence ends a stretch of sound; the beat counter goes idle
    }
}

/**
 * Android stamps audio output on the monotonic clock; flowtime is kept on the boot clock. While the phone
 * is awake the two tick together, so the gap between them is a constant. Read it with the tightest of five tries.
 */
fun monoToBootNs(): Long {
    var best = Long.MAX_VALUE
    var off = 0L
    repeat(5) {
        val a = System.nanoTime()
        val b = SystemClock.elapsedRealtimeNanos()
        val c = System.nanoTime()
        if (c - a < best) { best = c - a; off = b - (a + (c - a) / 2) }
    }
    return off
}
