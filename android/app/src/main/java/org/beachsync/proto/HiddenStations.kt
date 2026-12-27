package org.beachsync.proto

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The stations this listener has hidden ([HidePlan]), newest first. The engine gets them with the blocked listeners, so it neither lists them nor passes them on. */
object HiddenStations {
    var all by mutableStateOf<List<HidePlan.Hidden>>(emptyList())
        private set
    private var read = false

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("mesh", Context.MODE_PRIVATE)
    fun load(ctx: Context) { if (!read) { read = true; all = HidePlan.read(prefs(ctx).getString("hiddenStations", null)) } }
    fun has(key: String) = all.any { it.key == key.trim().lowercase() }

    fun hide(ctx: Context, key: String, name: String) = keep(ctx, HidePlan.hide(all, key, name))
    fun show(ctx: Context, key: String) { if (has(key)) keep(ctx, HidePlan.show(all, key)) }
    private fun keep(ctx: Context, now: List<HidePlan.Hidden>) {
        all = now
        prefs(ctx).edit().putString("hiddenStations", HidePlan.write(now)).apply()
        PearsEngine.refuse()
    }
}
