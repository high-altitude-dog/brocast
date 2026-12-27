package org.beachsync.proto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Handler
import android.util.Log

/**
 * Whether the phone is showing itself on a car's screen (Android Auto). Android Auto says so to any app that asks, so this needs none of Google's code. Asked
 * at the start of a run and whenever Android Auto says it has changed, on [handler]'s thread. Only words and pictures follow it, never the sound's timing.
 */
internal class CarLink(private val ctx: Context, private val handler: Handler) {
    @Volatile var on = false
        private set
    private val news = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = look() }
    private var watching = false

    fun start() {
        look()
        ctx.registerReceiver(news, IntentFilter("androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"), null, handler, Context.RECEIVER_EXPORTED)
        watching = true
    }

    fun stop() { if (watching) { watching = false; runCatching { ctx.unregisterReceiver(news) } } }

    private fun look() {
        on = try {
            ctx.contentResolver.query(Uri.parse("content://androidx.car.app.connection"), arrayOf(STATE), null, null, null)?.use { c ->
                val at = c.getColumnIndex(STATE)
                at >= 0 && c.moveToNext() && c.getInt(at) == PROJECTION
            } == true
        } catch (e: Exception) { Log.i("CarLink", "no answer: $e"); false }   // no Android Auto on this phone
    }

    private companion object { const val STATE = "CarConnectionState"; const val PROJECTION = 2 }
}
