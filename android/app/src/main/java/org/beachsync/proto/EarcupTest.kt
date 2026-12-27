package org.beachsync.proto

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The output a listener would hear, and the name Android gives it: for a Bluetooth headset, usually the name it reports. */
/**
 * What the output is, for its picture and heading (hand-off 34). [named] is false for Bluetooth without the nearby devices permission: then its name
 * isn't shown or used, and all Bluetooth headphones share one lag. [codec] is Bluetooth's own report (Android 13 and later), else null.
 */
class AudioOutput(val device: AudioDeviceInfo?, val name: String, val route: String, val kind: OutputKind, val icon: OutputIcon = OutputIcon.SPEAKER, val named: Boolean = true, val codec: String? = null) {
    val key get() = "$route|$name"
    val external get() = device != null && device.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
}

fun currentOutput(ctx: Context): AudioOutput {
    val all = ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val order = listOf(
        AudioDeviceInfo.TYPE_BLE_HEADSET to "Bluetooth LE", AudioDeviceInfo.TYPE_BLUETOOTH_A2DP to "Bluetooth",
        AudioDeviceInfo.TYPE_USB_HEADSET to "USB headset", AudioDeviceInfo.TYPE_WIRED_HEADPHONES to "Wired headphones", AudioDeviceInfo.TYPE_WIRED_HEADSET to "Wired headset",
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER to "Phone speaker",
    )
    for ((type, route) in order) {
        val d = all.firstOrNull { it.type == type } ?: continue
        val bt = bluetoothDevice(ctx, d)
        val wireless = type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLE_HEADSET
        val named = !wireless || ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        // The name the device itself reports, never the one a person gave it on their phone: results get compared across listeners.
        @SuppressLint("MissingPermission") val reported = try { bt?.name } catch (_: Exception) { null }
        val product = if (named) reported ?: d.productName?.toString().orEmpty() else ""
        val name = if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || product.isBlank() || product == Build.MODEL) route else product
        val kind = if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) OutputKind.PHONE_SPEAKER else bluetoothKind(bt)
        val icon = when {
            type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputIcon.SPEAKER
            type == AudioDeviceInfo.TYPE_USB_HEADSET -> OutputIcon.USB
            !wireless -> OutputIcon.WIRED
            kind == OutputKind.PORTABLE_SPEAKER -> OutputIcon.BT_SPEAKER
            kind == OutputKind.CAR -> OutputIcon.OTHER
            // Bluetooth classes don't tell earbuds from headphones, so this goes by the name the device reports.
            named && EARBUD_NAME.containsMatchIn(name) -> OutputIcon.BT_EARBUDS
            else -> OutputIcon.BT_HEADPHONES
        }
        return AudioOutput(d, name, route, kind, icon, named, bt?.let { A2dpCodec.of(it) })
    }
    return AudioOutput(null, "No output", "None", OutputKind.PHONE_SPEAKER)
}

private val EARBUD_NAME = Regex("buds|pods|earbud|\\bear\\b", RegexOption.IGNORE_CASE)

/** What's connected, as far as Bluetooth says. Null without the nearby devices permission. */
@SuppressLint("MissingPermission")     // checked here
private fun bluetoothDevice(ctx: Context, d: AudioDeviceInfo): BluetoothDevice? {
    if (d.type != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && d.type != AudioDeviceInfo.TYPE_BLE_HEADSET) return null
    if (ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return null
    if (!BluetoothAdapter.checkBluetoothAddress(d.address)) return null
    return try { ctx.getSystemService(BluetoothManager::class.java).adapter?.getRemoteDevice(d.address) } catch (_: Exception) { null }
}

/** The kind of Bluetooth audio device, from the class it declares. Some devices declare this wrongly or vaguely. */
@SuppressLint("MissingPermission")
private fun bluetoothKind(device: BluetoothDevice?) = bluetoothKindOf(try { device?.bluetoothClass?.deviceClass } catch (_: Exception) { null })

/**
 * One earcup test, on its own threads and its own audio objects: never during a run, so it can't touch the timing path.
 * The same mic session hears both legs, so its latency cancels. Each leg is timed from the output time stamp, the same one
 * playback uses, so the difference is exactly the extra lag playback would need.
 */
class EarcupRun(private val ctx: Context, private val output: AudioOutput, val count: Int = 3) : Thread("earcup") {
    enum class Phase { SPEAKER, HEADPHONES, ANALYSING, DONE }

    @Volatile var phase = Phase.SPEAKER
    @Volatile var outcome: EarcupOutcome? = null
    @Volatile private var cancelled = false
    @Volatile private var recording = true
    /** When the run in progress started. */
    @Volatile var startedMs = System.currentTimeMillis()
    /** Three runs back to back (hand-off 51): which one is going (0-based), and each finished run's gap in ms, null where it failed. */
    @Volatile var runIndex = 0
    val results = java.util.concurrent.CopyOnWriteArrayList<Double?>()

    fun cancel() { cancelled = true; interrupt() }

    /**
     * The runs: a failed one is repeated once, and a second failure stops the test. The result is their average; its ± is half
     * their spread, since the error shows between runs, not within one (2 Nov measurements).
     */
    override fun run() {
        val passes = ArrayList<EarcupOutcome.Pass>()
        var fails = 0
        var last: EarcupOutcome? = null
        while (passes.size < count && !cancelled) {
            runIndex = passes.size; phase = Phase.SPEAKER; startedMs = System.currentTimeMillis()
            val o = once() ?: return
            last = o
            when (o) {
                is EarcupOutcome.Pass -> { passes.add(o); results.add(o.laterMs) }
                is EarcupOutcome.Fail -> { results.add(null); if (++fails >= 2) break }
                is EarcupOutcome.Problem -> { finish(o); return }
            }
        }
        if (cancelled) return
        if (passes.isEmpty()) { finish(last ?: EarcupOutcome.Problem("No run finished.")); return }
        val gaps = passes.map { it.laterMs }
        val spread = gaps.max() - gaps.min()
        val p = passes.last()
        finish(EarcupOutcome.Pass(gaps.average(), p.speaker, p.headphones, if (passes.size > 1) spread / 2 else p.scatterMs, gaps))
    }

    @SuppressLint("MissingPermission")     // MainActivity asks before starting this
    private fun once(): EarcupOutcome? {
        val am = ctx.getSystemService(AudioManager::class.java)
        val speaker = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        val mic = am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        // The output as it is now: a car or headset that has dropped out and come back since the page opened has another number.
        val out = output.device?.let { o -> am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).let { l -> l.firstOrNull { it.type == o.type && it.address == o.address } ?: l.firstOrNull { it.type == o.type } } }
        if (speaker == null || mic == null || out == null) return stopped(EarcupStop.NO_PARTS)
        val rec = try { makeRecorder(am, mic) } catch (_: Exception) { return stopped(EarcupStop.NO_MIC) }
        val samples = FloatArray((2 * (legSeconds() + ROUTE_WAIT_S) + 4).toInt() * Earcup.RATE)
        var filled = 0
        val reader = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val chunk = ShortArray(960)
            rec.startRecording()
            while (recording) {
                val n = rec.read(chunk, 0, chunk.size)
                if (n <= 0) continue
                val take = minOf(n, samples.size - filled)
                for (i in 0 until take) samples[filled + i] = chunk[i] / 32768f
                filled += take
            }
        }, "earcup-mic")
        reader.start()
        try {
            sleep(300)
            val first = playLeg(speaker, rec, driftSpeaker, EarcupStop.PHONE_ROUTE, EarcupStop.PHONE_STAMP)
            if (cancelled) return null
            if (first == null) return stopped(why)       // no point in the second half
            phase = Phase.HEADPHONES
            val second = playLeg(out, rec, driftHeadphones, EarcupStop.OUTPUT_ROUTE, EarcupStop.OUTPUT_STAMP)
            recording = false
            reader.join(500)
            if (cancelled) return null
            phase = Phase.ANALYSING
            if (second == null) return stopped(why)
            val result = earcupVerdict(analyseLeg(samples, first, practice = Earcup.PRACTICE), analyseLeg(samples, second, practice = Earcup.PRACTICE))
            log(result)
            return result
        } catch (_: InterruptedException) {
            return null
        } finally {
            recording = false
            reader.join(500)
            rec.stop(); rec.release()
            if (cancelled) phase = Phase.DONE
        }
    }

    private fun finish(o: EarcupOutcome) { outcome = o; phase = Phase.DONE }

    /** Why [playLeg] gave up. */
    @Volatile private var why = EarcupStop.WRITE

    private fun stopped(w: EarcupStop): EarcupOutcome.Problem { why = w; return EarcupOutcome.Problem(w.words(output.name)).also { log(it) } }

    @SuppressLint("MissingPermission")
    @Volatile private var micSource = "?"
    /** How far the output time stamp's offset moved during a leg, in ms: from near the start to the middle stamp, and the middle to the end. Logged only. */
    private val driftSpeaker = DoubleArray(2) { Double.NaN }
    private val driftHeadphones = DoubleArray(2) { Double.NaN }

    private fun makeRecorder(am: AudioManager, mic: AudioDeviceInfo): AudioRecord = micRecorder(am, mic).let { (r, source) -> micSource = source; r }

    /**
     * Built like Playout's track, so its output time stamp means the same thing. Returns where each click would be in the recording, or null, with [why] set.
     * The clicks wait, over the warm-up sound, until Android has moved the sound to [device]: a car or speaker that has dozed off can take seconds.
     */
    private fun playLeg(device: AudioDeviceInfo, rec: AudioRecord, drift: DoubleArray, noRoute: EarcupStop, noStamp: EarcupStop): LongArray? {
        why = EarcupStop.WRITE
        val t = clickTrack()
        val ts = AudioTimestamp()
        val rs = AudioTimestamp()
        val tsx = AudioTimestamp()
        fun offsetMs(x: AudioTimestamp) = (x.nanoTime - x.framePosition * 1_000_000_000L / Earcup.RATE) / 1e6
        var offStart = Double.NaN
        var offEnd = Double.NaN
        try {
            t.preferredDevice = device
            t.play()
            val click = Earcup.click()
            val warm = warmUp()   // under everything, so nothing dozes off
            val spacing = (Earcup.SPACING_S * Earcup.RATE).toInt()
            var firstClick = (Earcup.PREROLL_S * Earcup.RATE).toInt()
            var total = firstClick + Earcup.ALL * spacing + (Earcup.TAIL_S * Earcup.RATE).toInt()
            var stampAt = firstClick + (Earcup.PRACTICE + Earcup.CLICKS / 2) * spacing
            val buf = FloatArray(960)
            var frame = 0
            var stamped = false
            var routed = false
            var lookAt = firstClick / 2
            var waited = 0
            while (frame < total && !cancelled) {
                val frames = minOf(480, total - frame)
                val gain = warmGain(frame.toLong())
                for (i in 0 until frames) { val v = warm[(frame + i) % Earcup.RATE] * gain; buf[2 * i] = v; buf[2 * i + 1] = v }
                for (c in 0 until Earcup.ALL) {
                    val start = firstClick + c * spacing
                    for (i in 0 until frames) {
                        val at = frame + i - start
                        if (at >= 0 && at < click.size) { buf[2 * i] += click[at] * 0.8f; buf[2 * i + 1] += click[at] * 0.8f }
                    }
                }
                if (t.write(buf, 0, frames * 2, AudioTrack.WRITE_BLOCKING) < 0) return null
                frame += frames
                if (!routed && frame > lookAt) {
                    if (t.routedDevice?.id == device.id) routed = true
                    else if (waited >= ROUTE_WAIT_S * Earcup.RATE) { why = noRoute; return null }
                    else { val more = Earcup.RATE / 4; firstClick += more; total += more; stampAt += more; lookAt += more; waited += more }
                }
                if (!stamped && frame >= stampAt) stamped = t.getTimestamp(ts) && rec.getTimestamp(rs, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                if (offStart.isNaN() && frame >= Earcup.RATE / 2 && t.getTimestamp(tsx) && tsx.framePosition > 0) offStart = offsetMs(tsx)
                if (offEnd.isNaN() && total - frame <= 960 && t.getTimestamp(tsx) && tsx.framePosition > 0) offEnd = offsetMs(tsx)
            }
            if (!stamped) why = noStamp
            if (!stamped || cancelled) return null
            val mid = offsetMs(ts)
            drift[0] = offStart - mid
            drift[1] = offEnd - mid
            return LongArray(Earcup.ALL) { c ->
                val start = firstClick + c * spacing
                val outNs = ts.nanoTime + (start - ts.framePosition) * 1_000_000_000L / Earcup.RATE
                rs.framePosition + (outNs - rs.nanoTime) * Earcup.RATE / 1_000_000_000L
            }
        } finally {
            t.pause(); t.flush(); t.release()
        }
    }

    private fun log(o: EarcupOutcome) {
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        val f = File(dir, "earcup-results.csv")
        // Rows gained a column: an older file keeps its own header, so it moves aside rather than mixing the two.
        if (f.exists() && !f.useLines { it.first() }.endsWith(",why")) f.renameTo(File(dir, "earcup-results-old.csv"))
        val fresh = !f.exists()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.UK).format(Date())
        val row = when (o) {
            is EarcupOutcome.Pass -> {
                val a = summarise(o.speaker.readingsMs)
                val b = summarise(o.headphones.readingsMs)
                "pass,%.2f,%.2f,%.2f,%.2f,%.1f,%.1f,%.3f,%.3f,%.2f,%.2f,%d,%d,%s,%.3f,%.3f,%.3f,%.3f,%d,%.3f,%d,%.3f,".format(Locale.ROOT, o.laterMs, o.speaker.peakMs, o.headphones.peakMs, o.scatterMs, o.speaker.strength, o.headphones.strength, o.speaker.level, o.headphones.level,
                    a?.scatterMs ?: Double.NaN, b?.scatterMs ?: Double.NaN, o.speaker.readingsMs.size, o.headphones.readingsMs.size, micSource,
                    driftSpeaker[0], driftSpeaker[1], driftHeadphones[0], driftHeadphones[1],
                    o.speaker.practice, o.speaker.firstMs, o.headphones.practice, o.headphones.firstMs)
            }
            is EarcupOutcome.Fail -> "${o.fault}" + ",".repeat(22)
            is EarcupOutcome.Problem -> "problem" + ",".repeat(22) + why.log
        }
        FileWriter(f, true).use {
            if (fresh) it.write("time,phone,route,kind,output,result,later_ms,speaker_ms,headphones_ms,scatter_ms,speaker_strength,headphones_strength,speaker_level,headphones_level,speaker_scatter_ms,headphones_scatter_ms,speaker_clicks,headphones_clicks,mic_source,speaker_drift_start_ms,speaker_drift_end_ms,headphones_drift_start_ms,headphones_drift_end_ms,speaker_practice,speaker_first_ms,headphones_practice,headphones_first_ms,why\n")
            it.write("$time,${Build.MODEL},${output.route},${output.kind},\"${output.name.replace("\"", "'")}\",$row\n")
        }
    }

    companion object {
        /** How long the clicks wait for the sound to reach the right output. */
        const val ROUTE_WAIT_S = 4
        fun legSeconds() = Earcup.PREROLL_S + Earcup.ALL * Earcup.SPACING_S + Earcup.TAIL_S
    }
}

/** The phone's own mic, as raw as it gives it, and which kind that is. The caller has the permission. */
@SuppressLint("MissingPermission")
internal fun micRecorder(am: AudioManager, mic: AudioDeviceInfo): Pair<AudioRecord, String> {
    val unprocessed = am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
    val min = AudioRecord.getMinBufferSize(Earcup.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val r = AudioRecord.Builder()
        .setAudioSource(if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC)
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(Earcup.RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
        .setBufferSizeInBytes(maxOf(min * 4, Earcup.RATE))
        .build()
    r.preferredDevice = mic
    return r to if (unprocessed) "UNPROCESSED" else "MIC"
}

/** Built like Playout's track, so its output time stamp means the same thing. */
internal fun clickTrack(): AudioTrack {
    val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(Earcup.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
    val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    val min = AudioTrack.getMinBufferSize(Earcup.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
    return AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt).setBufferSizeInBytes(maxOf(min * 2, 3840))
        .setTransferMode(AudioTrack.MODE_STREAM).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build()
}
