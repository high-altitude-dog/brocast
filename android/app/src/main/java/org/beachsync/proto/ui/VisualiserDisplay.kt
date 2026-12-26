package org.beachsync.proto.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import android.webkit.WebView
import org.json.JSONObject

/** BL-179 (hand-off 89 §2): the screen's facts for the visualiser page. Shape documented in docs/engine-api.md ("Visualiser display bridge"). */
internal fun displayJson(ctx: Context, activity: Activity?): JSONObject {
    val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    val d: Display = activity?.display ?: dm.getDisplay(Display.DEFAULT_DISPLAY)
    val mode = d.mode
    val metrics = ctx.resources.displayMetrics
    val curSize = mode.physicalWidth to mode.physicalHeight
    // Highest rate among the supported modes at the current resolution; fall back to all modes.
    val same = d.supportedModes.filter { it.physicalWidth == curSize.first && it.physicalHeight == curSize.second }.ifEmpty { d.supportedModes.toList() }
    @Suppress("DEPRECATION") val hdrTypes = d.hdrCapabilities?.supportedHdrTypes?.toList() ?: emptyList()
    val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    val thermal = pm.currentThermalStatus
    val headroom = runCatching { pm.getThermalHeadroom(10) }.getOrDefault(Float.NaN)
    return JSONObject().apply {
        put("dpr", metrics.density.toDouble())
        put("appVersion", org.beachsync.proto.BuildConfig.VERSION_NAME)
        put("versionCode", org.beachsync.proto.BuildConfig.VERSION_CODE)
        put("wPx", mode.physicalWidth); put("hPx", mode.physicalHeight)
        put("xdpi", metrics.xdpi.toDouble()); put("ydpi", metrics.ydpi.toDouble())
        put("rotation", d.rotation)
        put("refresh", d.refreshRate.toDouble())
        put("refreshMax", (same.maxOfOrNull { it.refreshRate } ?: d.refreshRate).toDouble())
        put("refreshModes", org.json.JSONArray(d.supportedModes.map { it.refreshRate.toDouble() }.distinct().sorted()))
        put("wideColor", d.isWideColorGamut)
        put("hdr", hdrTypes.isNotEmpty())
        put("hdrTypes", org.json.JSONArray(hdrTypes))
        put("lowRam", (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice)
        put("batterySaver", pm.isPowerSaveMode)
        put("thermal", thermal)
        if (!headroom.isNaN()) put("thermalHeadroom", headroom.toDouble())
    }
}

/**
 * Sends [displayJson] to the page (`window.setDisplay`, harmless if the page lacks it) on load and when thermal status, battery saver or
 * the display (rotation, mode, refresh) changes, and holds the highest refresh mode while started. [stop] restores the window.
 */
internal class VisualiserDisplay(private val ctx: Context, private val activity: Activity?, private val webView: () -> WebView?) {
    private val main = Handler(Looper.getMainLooper())
    private val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val send = Runnable { push() }
    private val thermalL = PowerManager.OnThermalStatusChangedListener { schedule() }
    private val displayL = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) { schedule() }
    }
    private val saverR = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { schedule() } }
    private var savedMode = -1
    private var on = false

    private fun schedule() { main.removeCallbacks(send); main.postDelayed(send, 150) }

    /** Also called by the screen when the page has loaded (the page may not exist yet at start). */
    fun push() {
        val w = webView() ?: return
        val j = runCatching { displayJson(ctx, activity) }.getOrNull() ?: return
        w.evaluateJavascript("typeof window.setDisplay==='function'&&window.setDisplay($j)", null)
    }

    fun start() {
        if (on) return
        on = true
        pm.addThermalStatusListener(ctx.mainExecutor, thermalL)
        dm.registerDisplayListener(displayL, main)
        ctx.registerReceiver(saverR, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        preferHighestRefresh()
        schedule()
    }

    fun stop() {
        if (!on) return
        on = false
        main.removeCallbacks(send)
        runCatching { pm.removeThermalStatusListener(thermalL) }
        runCatching { dm.unregisterDisplayListener(displayL) }
        runCatching { ctx.unregisterReceiver(saverR) }
        val win = activity?.window ?: return
        // Restore only what we changed: 0 means "no preference".
        win.attributes = win.attributes.also { it.preferredDisplayModeId = if (savedMode >= 0) savedMode else 0 }
        savedMode = -1
    }

    /** Window's preferredDisplayModeId = the highest-refresh mode at the current resolution. */
    private fun preferHighestRefresh() {
        val win = activity?.window ?: return
        val d = activity.display ?: return
        val cur = d.mode
        val best = d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }.maxByOrNull { it.refreshRate } ?: return
        if (savedMode < 0) savedMode = win.attributes.preferredDisplayModeId
        win.attributes = win.attributes.also { it.preferredDisplayModeId = best.modeId }
    }
}
