package org.beachsync.proto

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What a picked file says of itself (hand-off 72). [cover] is the picture inside it, if any. */
class PickedFile(val title: String, val artist: String, val seconds: Long, val mime: String, val kbps: Int, val cover: ByteArray?)

/** Why a picked file can't be a set. [code] goes with the engine's own codes (docs/phone-station.md). */
class SetMakerError(val code: String, message: String) : IOException(message)

private val YOUTUBE_ID = Regex("""\s*\[[A-Za-z0-9_-]{11}\]$""")

/** A title from a file's name: no extension, no underscores, no video ID (14 Nov rule). */
fun titleOf(fileName: String): String = fileName.substringBeforeLast('.').replace('_', ' ').trim().replace(YOUTUBE_ID, "").trim().ifEmpty { "Untitled" }

/**
 * Turns a picked file into a set for a station run from this phone: Ogg Opus, stereo, 48 kHz, 20 ms packets, 160 kbps (hand-offs 59 and 72). An Opus file of
 * no more than that is taken as it is, if the engine can use it. While music plays it runs at background priority, on the caller's thread and away from the
 * audio thread, hardly faster than the music itself; with nothing playing, as fast as the phone can (27 Dec 2026: an hour of MP3 took 50 minutes either way).
 * The decoded sound never leaves this phone. Never made louder or upscaled.
 */
object SetMaker {
    private const val TAG = "Brocast"
    private const val RATE = 48000
    private const val KBPS = 160
    private const val WAIT_US = 10_000L
    private const val STUCK_MS = 20_000L
    /** How many times faster than the music it may go while something plays. */
    private const val GENTLE = 1.5

    fun read(ctx: Context, uri: Uri, fileName: String): PickedFile {
        val m = MediaMetadataRetriever()
        try {
            try { m.setDataSource(ctx, uri) } catch (e: RuntimeException) { throw SetMakerError("READ", "can't be read: ${e.message}") }
            fun s(k: Int) = m.extractMetadata(k)?.trim()?.ifEmpty { null }
            val ms = s(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            return PickedFile(
                s(MediaMetadataRetriever.METADATA_KEY_TITLE)?.replace(YOUTUBE_ID, "")?.ifBlank { null } ?: titleOf(fileName), s(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "",
                ms / 1000, s(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) ?: "", (s(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0) / 1000,
                runCatching { m.embeddedPicture }.getOrNull(),
            )
        } finally { runCatching { m.release() } }
    }

    /** Whether the file may go in unchanged: Opus, and no more than the station's rate. The engine still checks every packet; if it won't do, [convert]. */
    fun asItIs(mime: String, kbps: Int, fileName: String): Boolean =
        (mime.contains("opus") || (mime.contains("ogg") && fileName.endsWith(".opus", true))) && kbps in 1..(KBPS * 11 / 10)

    fun copy(ctx: Context, uri: Uri, out: File, going: () -> Boolean) {
        (ctx.contentResolver.openInputStream(uri) ?: throw SetMakerError("READ", "can't be opened")).use { i ->
            out.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { if (!going()) throw SetMakerError("GONE", "left out"); val n = i.read(b); if (n < 0) break; o.write(b, 0, n) } }
        }
    }

    /** [going] is asked often: false stops, and it may wait there (battery). [playing]: something is sounding on this phone, which comes first. [progress] is 0 to 100. */
    fun convert(ctx: Context, uri: Uri, out: File, going: () -> Boolean, playing: () -> Boolean, progress: (Int) -> Unit) {
        if (make(ctx, uri, out, true, going, playing, progress)) return
        // A phone whose decoder or encoder doesn't take much at a time: slowly, then, one piece after the other.
        Log.i(TAG, "own station: this phone's codecs want one piece at a time")
        if (!make(ctx, uri, out, false, going, playing, progress)) Log.w(TAG, "own station: the set's length is not what the file says")
    }

    /**
     * One pass over the file. [much]: about half a second at a time while nothing plays. Every hand-over to a codec costs a phone about a millisecond, whatever is in it: with one packet each,
     * an hour of music took most of an hour (measured on the Moto, 27 Dec 2026). False if the sound came out with a piece missing.
     */
    private fun make(ctx: Context, uri: Uri, out: File, much: Boolean, going: () -> Boolean, playing: () -> Boolean, progress: (Int) -> Unit): Boolean {
        val before = Process.getThreadPriority(Process.myTid())
        var askedAt = 0L; var paceMs = 0L; var paceUs = 0L; var gentle = playing()
        val nice = { g: Boolean -> if (g) Process.THREAD_PRIORITY_BACKGROUND else Process.THREAD_PRIORITY_DEFAULT + 4 }
        Process.setThreadPriority(nice(gentle))
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        var enc: EncoderThread? = null
        var whole = false
        try {
            try { ex.setDataSource(ctx, uri, null) } catch (e: IOException) { throw SetMakerError("READ", "can't be read: ${e.message}") }
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: throw SetMakerError("NOT_AUDIO", "no sound in the file")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track); val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            val lengthUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            // Only Android's own MP3 decoder is known to take several frames in one go.
            val several = much && mime == MediaFormat.MIMETYPE_AUDIO_MPEG && known(MP3, false)
            if (several) fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MP3_ROOM)
            val d = try { if (several) MediaCodec.createByCodecName(MP3) else MediaCodec.createDecoderByType(mime) } catch (e: Exception) { throw SetMakerError("NOT_AUDIO", "this phone can't play it") }
            dec = d
            fmt.setInteger(MediaFormat.KEY_PRIORITY, 1)   // not in real time: the music that's playing comes first
            d.configure(fmt, null, null, 0)
            d.start()
            val e = EncoderThread(out, much).also { enc = it }
            var rate = 0; var channels = 0; var float = false
            var same: Resample? = null
            val stereo = Stereo(); val one = if (several) ByteBuffer.allocateDirect(8192) else null
            val info = MediaCodec.BufferInfo()
            var fedAll = false; var inFrames = 0L; var inRate = 0
            var movedAt = SystemClock.uptimeMillis()
            var pct = -1
            while (true) {
                val asked = SystemClock.uptimeMillis()
                if (!going()) throw SetMakerError("GONE", "left out")
                movedAt += SystemClock.uptimeMillis() - asked   // it may have waited there: that's not a stuck decoder
                if (askedAt == 0L || asked - askedAt > 500) {
                    askedAt = asked; val p = playing()
                    if (p != gentle) { gentle = p; paceMs = 0L; Process.setThreadPriority(nice(p)) }
                    e.gentle = gentle
                }
                if (gentle) {
                    val at = e.given * 1_000_000L / RATE
                    if (paceMs == 0L) { paceMs = asked; paceUs = at }
                    val early = ((at - paceUs) / (1000 * GENTLE)).toLong() - (asked - paceMs)
                    if (early > 20) { Thread.sleep(minOf(early, 200L)); movedAt = SystemClock.uptimeMillis(); continue }
                }
                // All the decoder will take: one piece at a time it would wait for us, and we for it.
                while (!fedAll) {
                    val i = d.dequeueInputBuffer(0)
                    if (i < 0) break
                    val b = d.getInputBuffer(i)!!; val at = maxOf(0L, ex.sampleTime); var n = ex.readSampleData(b, 0)
                    if (n < 0) { d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fedAll = true; break }
                    inFrames++; ex.advance()
                    if (one != null && !gentle) while (true) {
                        val m = ex.sampleSize; if (m <= 0 || m > one.capacity() || n + m > b.capacity()) break
                        one.clear(); val r = ex.readSampleData(one, 0); if (r < 0) break
                        one.position(0); one.limit(r); b.limit(b.capacity()); b.position(n); b.put(one); n += r; inFrames++; ex.advance()
                    }
                    d.queueInputBuffer(i, 0, n, at, 0)
                }
                val o = d.dequeueOutputBuffer(info, WAIT_US)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = d.outputFormat
                    val r = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); val c = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val enc16 = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else android.media.AudioFormat.ENCODING_PCM_16BIT
                    if (enc16 != android.media.AudioFormat.ENCODING_PCM_16BIT && enc16 != android.media.AudioFormat.ENCODING_PCM_FLOAT) throw SetMakerError("NOT_AUDIO", "sound of an unknown kind")
                    if (rate != 0 && r != rate) { same?.end()?.let { e.give(it, it.size / 2) }; same = null }   // some files change half-way
                    rate = r; channels = c; float = enc16 == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    if (same == null && rate != RATE) same = Resample(rate, RATE)
                    inRate = if (inRate == 0 || inRate == r) r else -1
                    movedAt = SystemClock.uptimeMillis()
                    continue
                }
                if (o < 0) {
                    if (SystemClock.uptimeMillis() - movedAt > STUCK_MS) throw SetMakerError("READ", "the decoder stopped")
                    continue
                }
                movedAt = SystemClock.uptimeMillis()
                if (info.size > 0 && channels > 0) {
                    val b = d.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()); b.position(info.offset); b.limit(info.offset + info.size)
                    val frames = stereo.read(b, channels, float)
                    d.releaseOutputBuffer(o, false)
                    val s = same?.feed(stereo.out, frames)
                    if (s == null) e.give(stereo.out.copyOf(2 * frames), frames) else e.give(s, s.size / 2)
                    movedAt = SystemClock.uptimeMillis()   // the encoder may have been behind
                } else d.releaseOutputBuffer(o, false)
                if (lengthUs > 0) { val p = (100 * info.presentationTimeUs / lengthUs).toInt().coerceIn(0, 99); if (p > pct) { pct = p; progress(p) } }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            same?.end()?.let { e.give(it, it.size / 2) }
            val made = e.finish()
            if (made < RATE) throw SetMakerError("CUT_SHORT", "less than a second of sound")
            // An MP3 frame is 1152 samples, or half that at the low rates; a decoder may drop a few at the start.
            val due = if (several && inRate > 0) inFrames * (if (inRate >= 32000) 1152 else 576) * RATE / inRate else made
            whole = made >= due - RATE / 4 && e.packets * 960 >= made - 2 * 960
            if (!whole) Log.i(TAG, "own station: ${made / 48} ms made, ${due / 48} due, ${e.packets * 20} ms in packets")
        } catch (e: MediaCodec.CodecException) {
            throw SetMakerError("READ", "the decoder gave up: ${e.diagnosticInfo}")
        } catch (e: IllegalStateException) {
            throw SetMakerError("READ", "the decoder gave up: ${e.message}")
        } finally {
            runCatching { dec?.release() }
            runCatching { ex.release() }
            enc?.close()
            if (!whole) out.delete()
            Process.setThreadPriority(before)
        }
        return whole
    }

    private const val MP3 = "c2.android.mp3.decoder"
    private const val MP3_ROOM = 16384
    private fun known(name: String, encoder: Boolean) = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { it.isEncoder == encoder && it.name == name }

    /** The encoder on a thread of its own, so that decoding and encoding go on at the same time. A few pieces may wait in between. */
    private class EncoderThread(out: File, much: Boolean) {
        private val q = java.util.concurrent.ArrayBlockingQueue<FloatArray>(4)
        private val end = FloatArray(0)
        private val enc = Encoder(out, much)
        @Volatile private var failed: Throwable? = null
        @Volatile private var stop = false
        @Volatile var gentle = false
        /** Frames handed over so far. */
        var given = 0L
            private set
        val packets get() = enc.packets
        private val t = Thread({
            var was: Boolean? = null
            try {
                while (!stop) {
                    val p = q.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                    val g = gentle; if (g != was) { was = g; Process.setThreadPriority(if (g) Process.THREAD_PRIORITY_BACKGROUND else Process.THREAD_PRIORITY_DEFAULT + 4) }
                    if (p === end) { enc.end(); break }
                    enc.feed(p, p.size / 2, g)
                }
            } catch (e: Throwable) { failed = e } finally { enc.close() }
        }, "own-station-enc").apply { isDaemon = true; start() }

        fun give(pcm: FloatArray, frames: Int) { if (frames > 0) { put(if (pcm.size == 2 * frames) pcm else pcm.copyOf(2 * frames)); given += frames } }
        private fun put(p: FloatArray) {
            val from = SystemClock.uptimeMillis()
            while (!q.offer(p, 100, java.util.concurrent.TimeUnit.MILLISECONDS)) { failed?.let { throw it }; if (SystemClock.uptimeMillis() - from > 2 * STUCK_MS) throw SetMakerError("READ", "the encoder stopped") }
            failed?.let { throw it }
        }
        /** Waits for the last of it; the frames that went in. */
        fun finish(): Long { put(end); t.join(3 * STUCK_MS); failed?.let { throw it }; if (t.isAlive) throw SetMakerError("READ", "the encoder stopped"); return enc.frames }
        fun close() { stop = true; if (Thread.currentThread() !== t) t.join(2000) }
    }

    /** Any number of channels as stereo: mono twice, surround (FL FR FC LFE BL BR) folded in, quietened so that it can't clip. Its arrays are used again and again. */
    private class Stereo {
        var out = FloatArray(0)
            private set
        private var inn = FloatArray(0)
        private var shorts = ShortArray(0)

        /** The frames now in [out]. */
        fun read(b: ByteBuffer, channels: Int, float: Boolean): Int {
            val all: Int
            if (float) { val f = b.asFloatBuffer(); all = f.remaining(); if (inn.size < all) inn = FloatArray(all); f.get(inn, 0, all) }
            else {
                val s = b.asShortBuffer(); all = s.remaining(); if (shorts.size < all) shorts = ShortArray(all); if (inn.size < all) inn = FloatArray(all); s.get(shorts, 0, all)
                val from = shorts; val to = inn; for (i in 0 until all) to[i] = from[i] / 32768f
            }
            val n = all / channels; if (out.size < 2 * n) out = FloatArray(2 * n)
            val x = inn; val y = out
            when {
                channels == 1 -> for (i in 0 until n) { y[2 * i] = x[i]; y[2 * i + 1] = x[i] }
                channels == 2 -> System.arraycopy(x, 0, y, 0, 2 * n)
                channels >= 6 -> for (i in 0 until n) {
                    val k = i * channels; val c = 0.7071f * x[k + 2]
                    y[2 * i] = (x[k] + c + 0.7071f * x[k + 4]) / 2.4142f; y[2 * i + 1] = (x[k + 1] + c + 0.7071f * x[k + 5]) / 2.4142f
                }
                else -> for (i in 0 until n) { val k = i * channels; val c = 0.7071f * x[k + 2]; y[2 * i] = (x[k] + c) / 1.7071f; y[2 * i + 1] = (x[k + 1] + c) / 1.7071f }
            }
            return n
        }
    }

    /** Android's own Opus encoder (in software on every phone since Android 10) into an Ogg file. */
    private class Encoder(out: File, much: Boolean) {
        @Volatile var frames = 0L
            private set
        /** Packets written. */
        @Volatile var packets = 0L
            private set
        private val codec: MediaCodec
        private val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        private var track = -1
        private val info = MediaCodec.BufferInfo()
        private var closed = false
        private var ending = false
        private var shorts = ShortArray(0)

        init {
            val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, RATE, 2).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, KBPS * 1000)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                setInteger(MediaFormat.KEY_COMPLEXITY, 10)
                if (much) setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 960 * 4 * 25)
                setInteger(MediaFormat.KEY_PRIORITY, 1)
            }
            codec = try { if (known(SOFTWARE, true)) MediaCodec.createByCodecName(SOFTWARE) else MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS) }
            catch (e: Exception) { muxer.release(); throw SetMakerError("NO_ENCODER", "this phone has no Opus encoder") }
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        }

        /** [little]: a packet at a time. */
        fun feed(pcm: FloatArray, n: Int, little: Boolean) {
            var at = 0
            while (at < n) {
                val i = slot()
                val b = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()); b.clear()
                val s = b.asShortBuffer()
                val take = minOf(n - at, if (little) minOf(960, s.remaining() / 2) else s.remaining() / 2)
                if (shorts.size < 2 * take) shorts = ShortArray(2 * take)
                val to = shorts; val from = 2 * at
                for (k in 0 until 2 * take) { val v = (pcm[from + k] * 32767f).toInt(); to[k] = (if (v > 32767) 32767 else if (v < -32768) -32768 else v).toShort() }
                s.put(to, 0, 2 * take)
                codec.queueInputBuffer(i, 0, take * 4, frames * 1_000_000L / RATE, 0)
                at += take
                frames += take
                drain(0)
            }
        }

        fun end() {
            val i = slot()
            codec.queueInputBuffer(i, 0, 0, frames * 1_000_000L / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            ending = true
            val from = SystemClock.uptimeMillis()
            while (!drain(WAIT_US)) if (SystemClock.uptimeMillis() - from > STUCK_MS) throw SetMakerError("READ", "the encoder stopped")
            if (track < 0) throw SetMakerError("CUT_SHORT", "no sound in the file")
            muxer.stop()
        }

        // It has no room until what it has made is taken away: waiting for room alone would only ever end by running out of time (27 Dec 2026: that made it as slow as the music).
        private fun slot(): Int {
            codec.dequeueInputBuffer(0).let { if (it >= 0) return it }
            val from = SystemClock.uptimeMillis();
            while (true) {
                drain(2_000)
                val i = codec.dequeueInputBuffer(0)
                if (i >= 0) return i
                if (SystemClock.uptimeMillis() - from > STUCK_MS) throw SetMakerError("READ", "the encoder stopped")
            }
        }

        /** Writes what the encoder has ready. True at the end of the stream. */
        private fun drain(waitUs: Long): Boolean {
            var wait = waitUs
            while (true) {
                val o = codec.dequeueOutputBuffer(info, wait); if (o >= 0 && !ending) wait = 0
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = muxer.addTrack(codec.outputFormat); muxer.start(); continue }
                if (o < 0) return false
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && track >= 0) { muxer.writeSampleData(track, codec.getOutputBuffer(o)!!, info); packets++ }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
            }
        }

        fun close() { if (closed) return; closed = true; runCatching { codec.release() }; runCatching { muxer.release() } }

        private companion object { const val SOFTWARE = "c2.android.opus.encoder" }
    }
}
