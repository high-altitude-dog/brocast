package org.beachsync.proto

import android.content.Context
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast

/**
 * The Android side of [SpeakerGuardLogic], owned by [SessionService] for the length of a run; main thread only, never the audio thread.
 * It also tells the Renderer the media volume, which the Woofer's loudness contour and volume protection follow.
 * Uses only AudioManager (no new permission, no Google Play services).
 */
class SpeakerGuard(ctx: Context) {
    private val app = ctx.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val logic = SpeakerGuardLogic()
    private var started = false

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (removed.any { it.isSink && it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }) outputLost("removed")
        }
    }

    private val volumeWatch = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = publishVolume()
    }

    fun start() {
        if (started) return
        started = true
        audio.registerAudioDeviceCallback(devices, main)
        app.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeWatch)
        publishVolume()
    }

    /** Stops listening. A pending settle still runs, so a loss just before the run ended still lowers the volume. */
    fun stop() {
        if (!started) return
        started = false
        audio.unregisterAudioDeviceCallback(devices)
        app.contentResolver.unregisterContentObserver(volumeWatch)
    }

    fun publishVolume() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        MainActivity.session?.renderer?.channel?.let { lastChannel = it }
        MainActivity.session?.renderer?.volume = if (max > 0) audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max else Float.NaN
    }

    /** From the device callback, or from the becoming-noisy broadcast before the run stops. */
    fun outputLost(why: String) {
        val r = MainActivity.session?.renderer
        val enabled = r?.woofer?.guard ?: true
        r?.channel?.let { lastChannel = it }
        val channel = lastChannel
        // Becoming noisy comes just before Android moves the route, while the speaker may still be listed: count it as gone.
        val external = why != "noisy" && currentOutput(app).external
        if (!logic.onLost(enabled, channel, external, SystemClock.elapsedRealtime())) return
        Log.i(TAG, "external output lost ($why): muted, settling")
        MainActivity.session?.mute(true)
        main.postDelayed({ settle() }, SpeakerGuardLogic.SETTLE_MS + 20)
    }

    private fun settle() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val out = logic.settle(SystemClock.elapsedRealtime(), currentOutput(app).external, audio.getStreamVolume(AudioManager.STREAM_MUSIC), max) ?: return
        out.lowerTo?.let { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) }
        MainActivity.session?.mute(false)
        val text = when {
            out.flap -> "Speaker back within 1 s: volume unchanged"
            out.lowerTo != null -> "Speaker disconnected: volume lowered to ${Math.round(100.0 * out.lowerTo / max)}%"
            else -> "Speaker disconnected: volume already low"
        }
        Log.i(TAG, text)
        MainActivity.session?.logGuard(text)
        if (!out.flap) Toast.makeText(app, text, Toast.LENGTH_LONG).show()
        publishVolume()
    }

    /** The last channel seen, so a loss reported just after the run ended still knows it was Woofer. */
    private var lastChannel = Renderer.BOTH

    companion object { private const val TAG = "SpeakerGuard" }
}
