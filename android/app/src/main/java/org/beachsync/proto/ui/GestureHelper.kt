package org.beachsync.proto.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * First-time gesture helpers, shared by the Satellites and Visualisations screens. Each screen's helper has a "seen" key in the "ui" preferences;
 * [resetAll] clears them all (for a Settings "Show tips again" row, if one is added). The Satellites helper's own counters are listed here too.
 */
object HelperFlags {
    const val VIS = "helper_vis_seen"
    private val ALL = listOf(VIS, "sat3d_opens", "sat3d_two_finger")
    private fun prefs(c: Context) = c.getSharedPreferences("ui", Context.MODE_PRIVATE)
    fun seen(c: Context, key: String) = prefs(c).getBoolean(key, false)
    fun markSeen(c: Context, key: String) { prefs(c).edit().putBoolean(key, true).apply() }
    fun resetAll(c: Context) { prefs(c).edit().apply { ALL.forEach { remove(it) } }.apply() }
}

/** The helper card: a glyph, one line per gesture, and "Got it". Same look as the Satellites helper's still card. */
@Composable
fun GestureHelperCard(glyph: String, lines: List<String>, modifier: Modifier = Modifier, onDone: () -> Unit) {
    Column(
        modifier.padding(24.dp).background(Color(0xF0101418), RoundedCornerShape(14.dp)).border(1.dp, Ink.border, RoundedCornerShape(14.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicText(glyph, style = Tokens.Text.bodyStrong.style().copy(fontSize = 22.sp))
        for (l in lines) BasicText(l, style = Tokens.Text.bodyStrong.style())
        BasicText("Got it", Modifier.border(1.dp, Ink.border, RoundedCornerShape(20.dp)).clickable(role = Role.Button, onClick = onDone).padding(horizontal = 20.dp, vertical = 10.dp), Tokens.Text.body.style())
    }
}
