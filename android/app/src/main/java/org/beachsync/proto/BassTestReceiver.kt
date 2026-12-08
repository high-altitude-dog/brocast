package org.beachsync.proto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * For measure/bass_presets.py over adb. Only adb can send it (the manifest requires DUMP). Extras:
 *   --es bassPreset classic|small|woofer|loudsafe|warm   --es bassParams <WooferParams.encode()>   --ez bassBypass true|false
 *                                                        (bassParams carries the low-mid band too: lm, lml, lmlo, lmhi, lms, lmp, lma, lmab;
 *                                                        missing low-mid keys mean the band is off)
 *   --es channel woofer|stereo|left|right               (needs the screen: the activity owns the channel)
 *   --ei micMs 15000 --es micName <name>                 records the microphone to files/mic-<name>.wav (the app must be on screen)
 *   --ez bassStats true                                  returns the Woofer limiter's cumulative statistics as the result data, and
 *                                                        resets the smallest gain: chunks, limited, grDbSum, minGain, clamps
 */
class BassTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getBooleanExtra("bassStats", false)) {
            val r = MainActivity.session?.renderer
            resultData = if (r == null) "none" else
                "chunks=${r.wooferChunks} limited=${r.wooferLimited} grDbSum=${"%.2f".format(r.wooferGrDbSum)} minGain=${r.wooferMin} clamps=${r.wooferClamps}"
            r?.wooferMin = 1.0
        }
        val ms = intent.getIntExtra("micMs", 0)
        if (ms > 0) MicCapture.record(context.applicationContext, ms, intent.getStringExtra("micName") ?: "take")
        if (intent.hasExtra("bassPreset") || intent.hasExtra("bassParams") || intent.hasExtra("bassBypass") || intent.hasExtra("channel")) {
            MainActivity.bassHook?.applyBassFromAdb(intent) ?: run {
                // No screen: still change a running session's sound, not saved.
                val s = MainActivity.session ?: return
                var p = s.renderer.woofer
                intent.getStringExtra("bassPreset")?.let { id -> WooferParams.preset(id)?.let { p = it.copy(flip = p.flip, guard = p.guard) } }
                intent.getStringExtra("bassParams")?.let { WooferParams.decode(it)?.let { d -> p = d } }
                if (intent.hasExtra("bassBypass")) p = p.copy(bypass = intent.getBooleanExtra("bassBypass", false))
                s.setWoofer(p)
                when (intent.getStringExtra("channel")?.lowercase()) {
                    "woofer" -> if (currentOutput(context).external) s.setChannel(Renderer.WOOFER)
                    "stereo", "both" -> s.setChannel(Renderer.BOTH)
                }
            }
        }
    }
}
