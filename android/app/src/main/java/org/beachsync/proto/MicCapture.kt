package org.beachsync.proto

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import java.io.File
import java.io.RandomAccessFile

/**
 * A short microphone recording for measure/bass_presets.py: 48 kHz mono 16-bit WAV in the app's files (pulled over USB by adb; nothing
 * is sent over a network). Unprocessed source where the phone has one, so the low end isn't filtered. At most 30 s, one at a time, on
 * its own thread. Android only lets an app record while it is on screen, so the script opens the app first.
 */
object MicCapture {
    @Volatile private var busy = false

    fun record(ctx: Context, ms: Int, name: String) {
        if (busy) return
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { Log.w(TAG, "no RECORD_AUDIO"); return }
        val safe = name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
        val frames = RATE.toLong() * ms.coerceIn(100, 30_000) / 1000
        busy = true
        Thread({
            val out = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "mic-$safe.wav")
            val part = File(out.path + ".part")
            try {
                val unprocessed = ctx.getSystemService(AudioManager::class.java).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                @Suppress("MissingPermission")
                val rec = AudioRecord.Builder()
                    .setAudioSource(if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(maxOf(min * 4, RATE)).build()
                val buf = ByteArray(RATE / 10 * 2)
                RandomAccessFile(part, "rw").use { f ->
                    f.setLength(0); f.write(ByteArray(44))
                    rec.startRecording()
                    var left = frames * 2
                    while (left > 0) {
                        val n = rec.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n <= 0) break
                        f.write(buf, 0, n); left -= n
                    }
                    rec.stop(); rec.release()
                    val data = (f.length() - 44).toInt()
                    f.seek(0); f.write(header(data))
                }
                part.renameTo(out)
                Log.i(TAG, "recorded ${out.path} (${if (unprocessed) "unprocessed" else "mic"})")
            } catch (e: Exception) {
                Log.w(TAG, "recording failed", e)
            } finally { busy = false }
        }, "mic-capture").start()
    }

    private fun header(data: Int): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray()).put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(data)
        return b.array()
    }

    private const val RATE = 48000
    private const val TAG = "MicCapture"
}
