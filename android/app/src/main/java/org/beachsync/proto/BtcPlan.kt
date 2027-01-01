package org.beachsync.proto

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/** One place on BTC Map (btcmap.org). [checked]: the day somebody last made sure, "2026-05-25", or null. */
class BtcPlace(val id: Long, val lat: Double, val lon: Double, val icon: String, val name: String, val address: String, val hours: String, val checked: String?, val comments: Int = 0) {
    val atm get() = icon == "local_atm"
}

/**
 * What BTC Map knows of how a place deals in bitcoin; null: nobody has said. [tap]: Lightning by holding the phone to the till. [buy] and [sell]: an ATM that takes cash, or gives it.
 * [through]: who handles the payment. [app]: the site of an app it can't be paid without. [bitcoin]: the day taking bitcoin itself was last checked. [notes]: what visitors wrote, newest first, each with its day.
 */
class BtcDetail(val lightning: Boolean?, val tap: Boolean?, val onchain: Boolean?, val buy: Boolean?, val sell: Boolean?, val through: String, val runBy: String, val app: String, val bitcoin: String?, val notes: List<Pair<String, String>>)

/** One thing it accepts or doesn't; [yes] null: not known. */
class BtcMark(val what: String, val yes: Boolean?) { val sign get() = when (yes) { true -> "✓"; false -> "✕"; null -> "?" }; val aloud get() = when (yes) { true -> "$what, yes"; false -> "$what, no"; null -> "$what, not known" } }

/** A square of the map picture, as OpenStreetMap numbers them. */
data class MapSquare(val z: Int, val x: Int, val y: Int)

/** The BTC Map tile (user, 1 Jan 2027): what it asks for, where things stand on the map and what it says. Plain Kotlin, tested in simtest; BtcMap.kt fetches, ui/BtcTile.kt draws. */
object BtcPlan {
    const val NAME = "BTC Map"
    const val WHAT = "Places near you that take bitcoin"
    const val ASK = "The map comes from OpenStreetMap and the places from btcmap.org. Both see your internet address and which area you look at and which places you tap, to within a few streets, not your exact position."
    const val CREDIT = "© OpenStreetMap contributors. Places: btcmap.org"
    const val START = 13.0; const val LEAST = 11.0; const val MOST = 18.0
    /** Wide enough for the widest view from anywhere in a cell. */
    const val RADIUS_KM = 35

    /** What BTC Map is asked about: the position to a tenth of a degree (about 10 km), never the position itself. */
    fun cell(lat: Double, lon: Double): Pair<Int, Int> = (lat * 10).roundToInt() to (lon * 10).roundToInt()
    fun url(c: Pair<Int, Int>) = "https://api.btcmap.org/v4/places/search?lat=${tenth(c.first)}&lon=${tenth(c.second)}&radius_km=$RADIUS_KM"
    private fun tenth(n: Int) = (if (n < 0) "-" else "") + "${kotlin.math.abs(n) / 10}.${kotlin.math.abs(n) % 10}"
    fun picture(s: MapSquare) = "https://tile.openstreetmap.org/${s.z}/${s.x}/${s.y}.png"
    private const val FIELDS = "id,payment_provider,required_app_url,osm:payment:lightning,osm:payment:lightning_contactless,osm:payment:onchain,osm:cash_in,osm:cash_out,osm:operator,osm:brand,osm:check_date:currency:XBT"
    /** The area's answer leaves out what a place accepts, so a place that's tapped is asked about by itself. */
    fun detail(id: Long) = "https://api.btcmap.org/v4/places/$id?fields=$FIELDS"
    fun comments(id: Long) = "https://api.btcmap.org/v4/places/$id/comments"
    fun site(id: Long) = "https://btcmap.org/merchant/$id"

    // The world as a square from 0 to 1, the way map pictures are cut.
    fun x(lon: Double) = (lon + 180) / 360
    fun y(lat: Double): Double { val a = lat.coerceIn(-85.0, 85.0) * PI / 180; return (1 - ln(tan(a) + 1 / cos(a)) / PI) / 2 }
    fun lon(x: Double) = x * 360 - 180
    fun lat(y: Double) = atan(sinh(PI * (1 - 2 * y))) * 180 / PI

    fun zoom(z: Double) = z.coerceIn(LEAST, MOST)
    /** How many px the whole world is wide, at [z] on a screen with [density]. */
    fun world(z: Double, density: Float) = 256.0 * density * 2.0.pow(z)
    /** The pictures' own level: one finer on a sharp screen. */
    fun level(z: Double, density: Float) = (z.roundToInt() + if (density >= 2f) 1 else 0).coerceIn(0, 19)

    /** The squares in view, nearest the middle first. ([cx], [cy]) is the place at ([midX], [midY]) px of a view [w] by [h]. */
    fun squares(cx: Double, cy: Double, world: Double, level: Int, midX: Float, midY: Float, w: Float, h: Float): List<MapSquare> {
        val n = 1 shl level; val side = world / n; val mx = cx * n; val my = cy * n
        val x0 = floor(mx - midX / side).toInt(); val x1 = floor(mx + (w - midX) / side).toInt(); val y0 = floor(my - midY / side).toInt().coerceAtLeast(0); val y1 = floor(my + (h - midY) / side).toInt().coerceAtMost(n - 1)
        return (y0..y1).flatMap { y -> (x0..x1).map { x -> x to y } }.sortedBy { (x, y) -> (x + 0.5 - mx).pow(2) + (y + 0.5 - my).pow(2) }.map { (x, y) -> MapSquare(level, Math.floorMod(x, n), y) }.distinct()
    }

    fun far(km: Double) = if (km < 0.995) "${((km * 100).roundToInt() * 10).coerceAtLeast(10)} m" else if (km < 10) "%.1f km".format(java.util.Locale.ROOT, km) else "${km.roundToInt()} km"

    fun kind(icon: String) = KINDS[icon] ?: icon.removePrefix("local_").replace('_', ' ').trim().replaceFirstChar { it.uppercase() }.ifEmpty { "Place" }
    private val KINDS = mapOf("local_atm" to "Bitcoin ATM", "currency_exchange" to "Exchange", "local_cafe" to "Café", "storefront" to "Shop", "content_cut" to "Hairdresser", "icecream" to "Ice cream", "lunch_dining" to "Food", "business" to "Business",
        "computer" to "Computers", "group" to "Community", "medical_services" to "Health", "dentistry" to "Dentist", "directions_car" to "Cars", "pedal_bike" to "Bicycles", "checkroom" to "Clothes", "chair" to "Furniture", "local_grocery_store" to "Groceries", "fitness_center" to "Fitness", "design_services" to "Design", "construction" to "Building", "photo_camera" to "Photography")

    fun nearest(all: Collection<BtcPlace>, lat: Double, lon: Double): List<Pair<BtcPlace, Double>> = all.map { it to JumboPlan.km(lat, lon, it.lat, it.lon) }.sortedBy { it.second }

    /** [near] is null until an answer came; [failed]: the last try got none. [you]: from the phone's own position, not a city's. */
    fun says(near: List<Pair<BtcPlace, Double>>?, failed: Boolean, you: Boolean): Pair<String, String> {
        if (near == null) return if (failed) "Can’t reach BTC Map" to "it tries again by itself" else "One moment" to "asking btcmap.org"
        val here = near.filter { it.second <= RADIUS_KM - 8 }; val first = here.firstOrNull() ?: return "None here yet" to "nobody within ${RADIUS_KM - 8} km is on BTC Map"
        val km = if (first.second <= 5) 5 else RADIUS_KM - 8; val n = here.count { it.second <= km }; val atms = here.count { it.second <= km && it.first.atm }
        val what = if (atms == 0) "" else if (atms == n) if (n == 1) ", a bitcoin ATM" else ", all bitcoin ATMs" else ", $atms of them ATMs"
        return (if (n == 1) "1 place" else "$n places") to "for bitcoin within $km km$what. Nearest: ${first.first.name}, ${far(first.second)}" + if (you) "" else " from the city’s middle"
    }

    /** What is known of a place, after its name. */
    fun about(p: BtcPlace, km: Double): String = listOf(kind(p.icon), far(km)).joinToString(", ")
    fun more(p: BtcPlace): String = listOfNotNull(p.address.ifEmpty { null }, p.hours.ifEmpty { null }?.let { "Open: $it" }).joinToString("\n")

    fun yes(s: String): Boolean? = when (s.lowercase()) { "yes", "only" -> true; "no" -> false; else -> null }
    fun accepts(p: BtcPlace, d: BtcDetail): List<BtcMark> =
        (if (p.atm || d.buy != null || d.sell != null) listOf(BtcMark("Buy with cash", d.buy), BtcMark("Sell for cash", d.sell)) else emptyList()) +
            listOf(BtcMark("Lightning", d.lightning), BtcMark("Lightning by tap", d.tap), BtcMark("On-chain", d.onchain)).let { l -> if (p.atm) l.filter { it.yes != null } else l }

    /** Checked within a year, as BTC Map itself counts it. */
    fun fresh(day: String?, today: LocalDate) = date(day)?.let { !it.isBefore(today.minusYears(1)) } ?: false
    private fun date(day: String?) = day?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
    private fun day(s: String?) = date(s)?.let(DAY::format)
    private fun ago(from: LocalDate, today: LocalDate): String {
        val days = ChronoUnit.DAYS.between(from, today); val months = ChronoUnit.MONTHS.between(from, today); val years = ChronoUnit.YEARS.between(from, today)
        return when { days <= 0 -> "today"; days == 1L -> "yesterday"; months < 1 -> "$days days ago"; months == 1L -> "a month ago"; months < 12 -> "$months months ago"; years == 1L -> "over a year ago"; else -> "over $years years ago" }
    }
    /** When somebody last made sure of it, and of its bitcoin when that was another day. */
    fun verified(p: BtcPlace, d: BtcDetail?, today: LocalDate): String {
        val at = date(p.checked) ?: return "Never verified: ask before you count on it"
        val own = d?.bitcoin?.takeIf { it != p.checked }?.let(::day)?.let { ". Its bitcoin: $it" } ?: ""
        return (if (fresh(p.checked, today)) "Verified " else "Last verified ") + "${DAY.format(at)}, ${ago(at, today)}$own"
    }
    fun how(d: BtcDetail): String = listOfNotNull(d.through.ifEmpty { null }?.let { "Paid through ${names(it)}" }, d.app.ifEmpty { null }?.let { "Needs an app: ${host(it)}" }, d.runBy.ifEmpty { null }?.let { "Run by $it" }).joinToString(". ")
    private fun names(s: String) = s.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" or ") { n -> n.replaceFirstChar { it.uppercase() } }
    private fun host(url: String) = url.substringAfter("://").removePrefix("www.").substringBefore('/')
    fun note(d: BtcDetail): String = d.notes.firstOrNull()?.let { (at, words) -> "“$words”" + (day(at)?.let { ", a visitor, $it" } ?: "") } ?: ""

    /** Under the map: what the dots mean, and how many are fresh. */
    fun legend(near: List<Pair<BtcPlace, Double>>?, today: LocalDate): String {
        val here = near.orEmpty().filter { it.second <= RADIUS_KM - 8 }; val n = here.count { fresh(it.first.checked, today) }
        return "Orange: shops and more. Grey: ATMs. Faint: not verified for a year." + if (here.isEmpty()) "" else " ${if (n == 0) "None" else "$n"} of ${here.size} within ${RADIUS_KM - 8} km verified in the last year."
    }
}
