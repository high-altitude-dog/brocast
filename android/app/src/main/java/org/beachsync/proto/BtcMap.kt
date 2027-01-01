package org.beachsync.proto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The BTC Map tile's places and map pictures. Nothing is asked for until the user turned it on, and only what the tile shows while it's in view. Both are kept in the app's cache: places for a day,
 * pictures for a week, as OpenStreetMap's rules for its pictures want (no fetching ahead, and a User-Agent that names the app). Off the main thread, never near the audio. Never log a position here.
 */
object BtcMap {
    private const val DAY = 86_400_000L
    private const val MOST_BYTES = 30_000_000L
    var on by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    /** The places by cell ([BtcPlan.cell]). */
    val cells = mutableStateMapOf<Pair<Int, Int>, List<BtcPlace>>()
    /** What the tapped places accept, by the place's number. */
    val details = mutableStateMapOf<Long, BtcDetail>()
    /** Goes up with each picture that arrives. */
    var drawn by mutableIntStateOf(0); private set
    private val io = Dispatchers.IO.limitedParallelism(4)
    private val pictures = LruCache<MapSquare, ImageBitmap>(96)   // 128 kB each
    private var loaded = false

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("btcmap", Context.MODE_PRIVATE)
    private fun dir(ctx: Context) = File(ctx.cacheDir, "btcmap")
    fun load(ctx: Context) { if (!loaded) { loaded = true; on = prefs(ctx).getBoolean("on", false) } }
    fun turn(ctx: Context, on: Boolean) { this.on = on; failed = false; prefs(ctx).edit().putBoolean("on", on).apply() }
    /** Off, and nothing of where it was kept. */
    suspend fun forget(ctx: Context) { turn(ctx, false); cells.clear(); details.clear(); pictures.evictAll(); withContext(io) { dir(ctx).deleteRecursively() } }

    private fun get(url: String): ByteArray {
        val c = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 15_000; setRequestProperty("User-Agent", "Brocast/${BuildConfig.VERSION_NAME}") }
        try { if (c.responseCode != 200) throw java.io.IOException("answer ${c.responseCode}"); return c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
    }

    /** What [name] holds if it's younger than [ms], else what [url] gives, else the old one. */
    private fun kept(ctx: Context, name: String, ms: Long, url: String): ByteArray? {
        val f = File(dir(ctx), name); val age = System.currentTimeMillis() - f.lastModified()
        if (f.exists() && age in 0 until ms) return f.readBytes()
        val got = runCatching { get(url) }.getOrNull() ?: return if (f.exists()) f.readBytes() else null
        if (on) runCatching { f.parentFile!!.mkdirs(); val part = File.createTempFile("part", null, f.parentFile); part.writeBytes(got); part.renameTo(f) }
        return got
    }

    /** The places round [cell]; false when there was no answer and nothing kept. */
    suspend fun places(ctx: Context, cell: Pair<Int, Int>): Boolean {
        if (cell in cells) return true
        val got = withContext(io) { trim(ctx); runCatching { kept(ctx, "places_${cell.first}_${cell.second}.json", DAY, BtcPlan.url(cell))?.let { read(it.decodeToString()) } }.getOrNull() }
        if (!on) return true
        failed = got == null; if (got != null) cells[cell] = got
        return got != null
    }

    private fun read(json: String): List<BtcPlace> = JSONArray(json).let { a ->
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null; fun s(k: String) = if (o.isNull(k)) "" else o.optString(k).trim()
            val lat = o.optDouble("lat"); val lon = o.optDouble("lon"); if (lat.isNaN() || lon.isNaN()) null else BtcPlace(o.optLong("id"), lat, lon, s("icon"), s("name").ifEmpty { BtcPlan.kind(s("icon")) }, s("address"), s("opening_hours"), s("verified_at").take(10).ifEmpty { null }, o.optInt("comments", 0))
        }
    }

    /** What [p] accepts, and what visitors wrote when there is something; false when there was no answer and nothing kept. */
    suspend fun detail(ctx: Context, p: BtcPlace): Boolean {
        if (p.id in details) return true
        val got = withContext(io) {
            runCatching {
                val o = JSONObject(kept(ctx, "place_${p.id}.json", DAY, BtcPlan.detail(p.id))!!.decodeToString()); fun s(k: String) = if (o.isNull(k)) "" else o.optString(k).trim()
                fun y(k: String) = BtcPlan.yes(s(k))
                // Without the comments the rest still counts.
                val notes = if (p.comments == 0) emptyList() else runCatching { JSONArray(kept(ctx, "comments_${p.id}.json", DAY, BtcPlan.comments(p.id))!!.decodeToString()).let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { it.optString("created_at").take(10) to it.optString("text").trim().replace(Regex("\\s+"), " ") } }.filter { it.second.isNotEmpty() }.sortedByDescending { it.first } }.getOrDefault(emptyList())
                BtcDetail(y("osm:payment:lightning"), y("osm:payment:lightning_contactless"), y("osm:payment:onchain"), y("osm:cash_in"), y("osm:cash_out"), s("payment_provider"), if (p.atm) s("osm:operator").ifEmpty { s("osm:brand") } else "", s("required_app_url"), s("osm:check_date:currency:XBT").take(10).ifEmpty { null }, notes)
            }.getOrNull()
        }
        if (on && got != null) details[p.id] = got
        return got != null || !on
    }

    fun picture(s: MapSquare): ImageBitmap? = pictures.get(s)

    /** Fetches one picture of the map. True when it's there. */
    suspend fun fetch(ctx: Context, s: MapSquare): Boolean {
        if (pictures.get(s) != null) return true
        val made = withContext(io) { runCatching { kept(ctx, "${s.z}_${s.x}_${s.y}.png", 7 * DAY, BtcPlan.picture(s))?.let { b -> BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }) } }.getOrNull() } ?: return false
        if (on) { pictures.put(s, made.asImageBitmap()); drawn++ }
        return true
    }

    /** The oldest go first once there's more than 30 MB. */
    private fun trim(ctx: Context) {
        val all = dir(ctx).listFiles().orEmpty().sortedBy { it.lastModified() }; var sum = all.sumOf { it.length() }
        for (f in all) { if (sum <= MOST_BYTES) break; sum -= f.length(); f.delete() }
    }
}
