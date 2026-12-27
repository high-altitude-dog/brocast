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
 * no more than that is taken as it is, if the engine can use it. It runs at background priority on the caller's thread, away from the audio thread,
 * and the decoded sound never leaves this phone. Never made louder or upscaled.
 */
object SetMaker {
    private const val RATE = 48000
    private const val KBPS = 160
    private const val WAIT_US = 10_000L
    private const val STUCK_MS = 20_000L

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

    /** [going] is asked often: false stops, and it may wait there (battery). [progress] is 0 to 100. */
    fun convert(ctx: Context, uri: Uri, out: File, going: () -> Boolean, progress: (Int) -> Unit) {
        val before = Process.getThreadPriority(Process.myTid())
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        var enc: Encoder? = null
        var whole = false
        try {
            try { ex.setDataSource(ctx, uri, null) } catch (e: IOException) { throw SetMakerError("READ", "can't be read: ${e.message}") }
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: throw SetMakerError("NOT_AUDIO", "no sound in the file")
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val lengthUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val d = try { MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!) } catch (e: Exception) { throw SetMakerError("NOT_AUDIO", "this phone can't play it") }
            dec = d
            fmt.setInteger(MediaFormat.KEY_PRIORITY, 1)   // not in real time: the music that's playing comes first
            d.configure(fmt, null, null, 0)
            d.start()
            val e = Encoder(out).also { enc = it }
            var rate = 0; var channels = 0; var float = false
            var same: Resample? = null
            val info = MediaCodec.BufferInfo()
            var fedAll = false
            var movedAt = android.os.SystemClock.uptimeMillis()
            var pct = -1
            while (true) {
                val asked = android.os.SystemClock.uptimeMillis()
                if (!going()) throw SetMakerError("GONE", "left out")
                movedAt += android.os.SystemClock.uptimeMillis() - asked   // it may have waited there: that's not a stuck decoder
                if (!fedAll) {
                    val i = d.dequeueInputBuffer(0)
                    if (i >= 0) {
                        val n = ex.readSampleData(d.getInputBuffer(i)!!, 0)
                        if (n < 0) { d.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fedAll = true }
                        else { d.queueInputBuffer(i, 0, n, maxOf(0L, ex.sampleTime), 0); ex.advance() }
                    }
                }
                val o = d.dequeueOutputBuffer(info, WAIT_US)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = d.outputFormat
                    val r = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); val c = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val enc16 = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else android.media.AudioFormat.ENCODING_PCM_16BIT
                    if (enc16 != android.media.AudioFormat.ENCODING_PCM_16BIT && enc16 != android.media.AudioFormat.ENCODING_PCM_FLOAT) throw SetMakerError("NOT_AUDIO", "sound of an unknown kind")
                    if (rate != 0 && r != rate) { same?.end()?.let { e.feed(it, it.size / 2) }; same = null }   // some files change half-way
                    rate = r; channels = c; float = enc16 == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    if (same == null && rate != RATE) same = Resample(rate, RATE)
                    movedAt = android.os.SystemClock.uptimeMillis()
                    continue
                }
                if (o < 0) {
                    if (android.os.SystemClock.uptimeMillis() - movedAt > STUCK_MS) throw SetMakerError("READ", "the decoder stopped")
                    continue
                }
                movedAt = android.os.SystemClock.uptimeMillis()
                if (info.size > 0 && channels > 0) {
                    val b = d.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()); b.position(info.offset); b.limit(info.offset + info.size)
                    val stereo = stereo(b, channels, float)
                    val s = same?.feed(stereo, stereo.size / 2) ?: stereo
                    e.feed(s, s.size / 2)
                }
                d.releaseOutputBuffer(o, false)
                if (lengthUs > 0) { val p = (100 * info.presentationTimeUs / lengthUs).toInt().coerceIn(0, 99); if (p > pct) { pct = p; progress(p) } }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            same?.end()?.let { e.feed(it, it.size / 2) }
            e.end()
            if (e.frames < RATE) throw SetMakerError("CUT_SHORT", "less than a second of sound")
            whole = true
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
    }

    /** Any number of channels as stereo: mono twice, surround (FL FR FC LFE BL BR) folded in, quietened so that it can't clip. */
    private fun stereo(b: ByteBuffer, channels: Int, float: Boolean): FloatArray {
        val n: Int
        val at: (Int) -> Float
        if (float) { val f = b.asFloatBuffer(); n = f.remaining() / channels; at = { f.get(it) } }
        else { val s = b.asShortBuffer(); n = s.remaining() / channels; at = { s.get(it) / 32768f } }
        val out = FloatArray(2 * n)
        for (i in 0 until n) {
            val k = i * channels
            when {
                channels == 1 -> { val v = at(k); out[2 * i] = v; out[2 * i + 1] = v }
                channels == 2 -> { out[2 * i] = at(k); out[2 * i + 1] = at(k + 1) }
                channels >= 6 -> {
                    val c = 0.7071f * at(k + 2)
                    out[2 * i] = (at(k) + c + 0.7071f * at(k + 4)) / 2.4142f; out[2 * i + 1] = (at(k + 1) + c + 0.7071f * at(k + 5)) / 2.4142f
                }
                else -> { val c = at(k + 2); out[2 * i] = (at(k) + 0.7071f * c) / 1.7071f; out[2 * i + 1] = (at(k + 1) + 0.7071f * c) / 1.7071f }
            }
        }
        return out
    }

    /** Android's own Opus encoder (in software on every phone since Android 10) into an Ogg file. */
    private class Encoder(out: File) {
        var frames = 0L
            private set
        private val codec: MediaCodec
        private val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        private var track = -1
        private val info = MediaCodec.BufferInfo()
        private var closed = false

        init {
            val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, RATE, 2).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, KBPS * 1000)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                setInteger(MediaFormat.KEY_COMPLEXITY, 10)
                setInteger(MediaFormat.KEY_PRIORITY, 1)
            }
            val known = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.any { it.isEncoder && it.name == SOFTWARE }
            codec = try { if (known) MediaCodec.createByCodecName(SOFTWARE) else MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS) }
            catch (e: Exception) { muxer.release(); throw SetMakerError("NO_ENCODER", "this phone has no Opus encoder") }
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        }

        fun feed(pcm: FloatArray, n: Int) {
            var at = 0
            while (at < n) {
                val i = slot()
                val b = codec.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()); b.clear()
                val s = b.asShortBuffer()
                val take = minOf(n - at, s.remaining() / 2)
                for (k in 2 * at until 2 * (at + take)) s.put((pcm[k] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                codec.queueInputBuffer(i, 0, take * 4, frames * 1_000_000L / RATE, 0)
                at += take
                frames += take
                drain(0)
            }
        }

        fun end() {
            val i = slot()
            codec.queueInputBuffer(i, 0, 0, frames * 1_000_000L / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            val from = android.os.SystemClock.uptimeMillis()
            while (!drain(WAIT_US)) if (android.os.SystemClock.uptimeMillis() - from > STUCK_MS) throw SetMakerError("READ", "the encoder stopped")
            if (track < 0) throw SetMakerError("CUT_SHORT", "no sound in the file")
            muxer.stop()
        }

        private fun slot(): Int {
            val from = android.os.SystemClock.uptimeMillis()
            while (true) {
                val i = codec.dequeueInputBuffer(WAIT_US)
                if (i >= 0) return i
                drain(0)
                if (android.os.SystemClock.uptimeMillis() - from > STUCK_MS) throw SetMakerError("READ", "the encoder stopped")
            }
        }

        /** Writes what the encoder has ready. True at the end of the stream. */
        private fun drain(waitUs: Long): Boolean {
            while (true) {
                val o = codec.dequeueOutputBuffer(info, waitUs)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = muxer.addTrack(codec.outputFormat); muxer.start(); continue }
                if (o < 0) return false
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && track >= 0) muxer.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
            }
        }

        fun close() { if (closed) return; closed = true; runCatching { codec.release() }; runCatching { muxer.release() } }

        private companion object { const val SOFTWARE = "c2.android.opus.encoder" }
    }
}
