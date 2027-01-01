package org.beachsync.proto.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.beachsync.proto.NameTag
import org.beachsync.proto.CityPlan
import org.beachsync.proto.Sun
import java.time.ZoneId

/** The city by the clock and for the sun and moon (CityPlan). The pick is stored on this phone and never sent; no position is kept or logged. */
internal object CityPick {
    /** The city's zone id; null until first looked for. */
    var id by mutableStateOf<String?>(null); private set
    /** A pick holds now. */
    var picked by mutableStateOf(false); private set
    /** The picker is showing. */
    var open by mutableStateOf(false)
    private val one = Mutex()
    private var seen = ""
    private var seenAt = 0L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("proto", Context.MODE_PRIVATE)
    private fun offset(id: String): Int? = java.util.TimeZone.getTimeZone(id).takeIf { it.id == id }?.getOffset(System.currentTimeMillis())
    private fun region(id: String): String? = runCatching { android.icu.util.TimeZone.getRegion(id) }.getOrNull()

    /** Looks again when a minute has passed, or the phone's zone or the satellites switch has changed. */
    suspend fun look(ctx: Context) = one.withLock {
        val p = prefs(ctx); val zone = ZoneId.systemDefault().id; val satellites = p.getBoolean("satellites", true)
        val key = "$zone $satellites"; val now = android.os.SystemClock.elapsedRealtime()
        if (key == seen && now - seenAt < 60_000) return@withLock
        val (city, held) = withContext(Dispatchers.Default) {
            val pick = p.getString("city_pick", null)?.let { CityPlan.Pick(it, p.getString("city_pick_zone", null).orEmpty()) }
            val at = if (satellites) lastPosition(ctx) else null
            CityPlan.city(zone, at, pick, ::offset, ::region) to (CityPlan.held(zone, pick) != null)
        }
        id = city; picked = held; seen = key; seenAt = now
    }

    /** [city] null: back to the time zone's own. */
    suspend fun pick(ctx: Context, city: String?) {
        prefs(ctx).edit().apply { if (city == null) remove("city_pick").remove("city_pick_zone") else putString("city_pick", city).putString("city_pick_zone", ZoneId.systemDefault().id) }.apply()
        one.withLock { seen = "" }
        look(ctx)
    }

    fun list(): List<String> = CityPlan.list(ZoneId.systemDefault().id, ::offset, ::region)
}

/** The city's zone id now, kept fresh while this is on screen. */
@Composable
internal fun rememberCity(): String {
    val ctx = LocalContext.current.applicationContext
    LaunchedEffect(Unit) { while (true) { CityPick.look(ctx); delay(1000) } }
    return CityPick.id ?: ZoneId.systemDefault().id
}

/** The city as a clock names it, or null for a zone without one. Arrange's small picture keeps the zone's city. */
@Composable
internal fun cityByClock(zone: ZoneId): String? = if (LocalSmall.current) zoneCity(zone) else CityPlan.name(rememberCity())

/** Where the sun is worked out for when there's no position. */
internal fun cityPlace(id: String): Pair<Double, Double> = Sun.place(id)

/** The picker, over Home. Back closes it. */
@Composable
internal fun CityPickSheet() {
    Named(NameTag.SHEET_CITY)
    val ctx = LocalContext.current.applicationContext; val scope = rememberCoroutineScope()
    val cities = remember { CityPick.list() }
    Sheet({ CityPick.open = false }) {
        BasicText("Your city", style = Tokens.Text.bodyStrong.style())
        BasicText("This sets the sun, the moon and the city by the clock, and the tide while this phone doesn’t know its place. The time stays your phone’s.", style = Tokens.Text.small.style(Ink.textSecondary))
        @Composable fun Line(words: String, chosen: Boolean, city: String?) = Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
                // Closed only once it's stored: closing first would end this scope.
                scope.launch { CityPick.pick(ctx, city); CityPick.open = false }
            }, Alignment.CenterStart,
        ) { BasicText(if (chosen) "$words ✓" else words, style = Tokens.Text.body.style()) }
        Line(CityPlan.name(ZoneId.systemDefault().id)?.let { "$it, your time zone’s city" } ?: "Your time zone’s own", !CityPick.picked || CityPick.id == ZoneId.systemDefault().id, ZoneId.systemDefault().id.takeIf { org.beachsync.proto.Sun.knows(it) })
        for (c in cities) CityPlan.name(c)?.let { Line(it, CityPick.picked && CityPick.id == c, c) }
    }
}
