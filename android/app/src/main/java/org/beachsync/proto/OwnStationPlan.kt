package org.beachsync.proto

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The picture of a set, or the station's own. [rev]: another number whenever it changes. [x], [y]: the point (0 to 1) that every crop keeps as near its middle
 * as it can. [w], [h]: the size of the kept file. [fromFile]: it came inside the music file.
 */
data class Pic(val rev: Long, val w: Int, val h: Int, val x: Float = 0.5f, val y: Float = 0.5f, val fromFile: Boolean = false)

/** What the start-a-station screens work out from the picked files (hand-off 72). Plain Kotlin, tested in simtest/. */
object OwnStationPlan {
    const val NAME_MAX = 40   // as pears/engine/listing.js
    private const val BYTES_PER_S = 20_000L   // 160 kbps

    /** Up to three names: the most common artist's radio, the listener's nym as an FM, the first set's title. */
    fun names(artists: List<String>, nym: String?, firstTitle: String?): List<String> {
        val top = artists.filter { it.isNotBlank() }.groupingBy { it.trim() }.eachCount().maxByOrNull { it.value }?.key
        return listOfNotNull(top?.let { "$it Radio" }, nym?.takeIf { it.isNotBlank() }?.let { "$it FM" }, firstTitle?.trim())
            .filter { it.isNotEmpty() && it.length <= NAME_MAX }.distinctBy { it.lowercase() }
    }

    /** The crops phones show (pears/engine/photos.js): in lists, held upright, and wide, with the size each is sent in. */
    val CROPS = listOf(Triple("1x1", 512, 512), Triple("9x16", 720, 1280), Triple("16x9", 1280, 720))

    /** The part of a picture [w] by [h] that a crop of [ratio] (width over height) shows, around the point [x], [y]: left, top, width, height. */
    fun crop(w: Int, h: Int, ratio: Float, x: Float, y: Float): IntArray {
        val cw = min(w.toFloat(), h * ratio).toInt().coerceAtLeast(1); val ch = min(h.toFloat(), w / ratio).toInt().coerceAtLeast(1)
        return intArrayOf((x * w - cw / 2f).toInt().coerceIn(0, w - cw), (y * h - ch / 2f).toInt().coerceIn(0, h - ch), cw, ch)
    }

    /** Where to look first in a new picture: faces are in the upper part of a tall one. */
    fun lookAt(w: Int, h: Int): Pair<Float, Float> = 0.5f to if (h > w * 1.15f) 0.38f else 0.5f

    /** A station's name as its list gives it, made safe to show: one line, nothing hidden or turned round in it, 40 characters at most. Empty means none. */
    fun nameFrom(text: String): String = text.take(400).map { if (it.isWhitespace()) ' ' else it }
        .filter { it == ' ' || (!it.isISOControl() && Character.getType(it).toByte() != Character.FORMAT && it.code != 0xFFFC) }
        .joinToString("").replace(Regex(" +"), " ").trim().let { t -> if (t.codePointCount(0, t.length) > 40) t.substring(0, t.offsetByCodePoints(0, 40)).trim() else t }

    /** Two letters for the station's tile: "Pier Nine" is PN, "Low" is LO. */
    fun initials(name: String): String {
        val w = name.split(' ').map { x -> x.filter { it.isLetterOrDigit() } }.filter { it.isNotEmpty() }
        return (if (w.size > 1) w.take(2).joinToString("") { it.take(1) } else w.firstOrNull()?.take(2) ?: "··").uppercase()
    }

    /**
     * Room still needed for sets that aren't ready, given their lengths: each is kept twice for good (as the mesh's blocks and as the file this phone plays),
     * and the one in hand once more while it's made.
     */
    fun needBytes(secondsLeft: List<Long>): Long = secondsLeft.sum() * BYTES_PER_S * 2 + (secondsLeft.maxOrNull() ?: 0L) * BYTES_PER_S

    /** The order to publish: this phone's list, unless the station has sets from another phone too: then the station's order, with what's new here last. */
    fun order(mine: List<String>, station: List<String>): List<String> =
        if (station.all { it in mine }) mine else station + mine.filter { it !in station }

    /** The strongest colours of a picture, at most [n], each as the palette's nearest by hue. Greys and near-blacks don't count. */
    fun colours(pixels: IntArray, palette: Collection<Int>, n: Int = 4): List<Int> {
        val hues = palette.map { it to hue(it) }
        val weight = HashMap<Int, Double>()
        for (p in pixels) {
            val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            val hi = max(r, max(g, b)); val lo = min(r, min(g, b))
            if (hi < 64 || hi - lo < hi / 4) continue
            val h = hue(p)
            val near = hues.minBy { (_, x) -> abs(x - h).let { min(it, 360 - it) } }.first
            weight[near] = (weight[near] ?: 0.0) + (hi - lo) / 255.0
        }
        val all = weight.values.sum()
        return weight.entries.filter { it.value > all * 0.04 }.sortedByDescending { it.value }.take(n).map { it.key }
    }

    fun hue(rgb: Int): Double {
        val r = rgb shr 16 and 255; val g = rgb shr 8 and 255; val b = rgb and 255
        val hi = max(r, max(g, b)); val d = (hi - min(r, min(g, b))).toDouble()
        if (d == 0.0) return 0.0
        val h = when (hi) { r -> (g - b) / d; g -> 2 + (b - r) / d; else -> 4 + (r - g) / d }
        return (h * 60 + 360) % 360
    }

    /** One round of the order as a ring, from the top: where each set's stretch begins and how far it goes, in degrees, with a gap after each. A short set still shows. */
    fun ring(seconds: List<Long>, gap: Float = 2.4f): List<Pair<Float, Float>> {
        val s = seconds.filter { it > 0 }; val total = s.sum()
        if (total <= 0) return emptyList()
        if (s.size == 1) return listOf(0f to 360f)
        val g = min(gap, 180f / s.size); val least = g / 2
        val raw = s.map { max(least, 360f * it / total - g) }; val fit = (360f - g * s.size) / raw.sum()
        var at = g / 2
        return raw.map { r -> (at to r * fit).also { at += r * fit + g } }
    }

    /** How often a round shorter than a day comes by. */
    fun timesADay(total: Long): String { val n = 86400.0 / total; return if (n < 1.5) "about once a day" else if (n < 2.5) "about twice a day" else "about ${n.toLong()} times a day" }

    /** What the listeners seen from here mean for the music: [held] is how many of them have each set. */
    fun heldSaid(held: List<Int>): String {
        val none = held.count { it == 0 }; val least = held.minOrNull() ?: 0
        return when {
            none == held.size -> "Only this phone has your music, as far as it can see. Leave it on Wi-Fi until a few listeners have it."
            none > 0 -> "${if (none == 1) "One set is" else "$none sets are"} only on this phone, as far as it can see. Leave it on Wi-Fi until a few listeners have ${if (none == 1) "it" else "them"}."
            held.max() == 1 -> "Your music plays on if this phone goes away, but it’s on only one other phone."
            least == 1 -> "Your music plays on if this phone goes away, but some of it is on only one other phone."
            else -> "Your music plays on even if this phone goes away."
        }
    }

    /**
     * The same before people are invited (the user, 27 Dec 2026: "there is a risk of someone advertising an event, but then failing to seed the station"):
     * what to say, and whether to say it as a warning. [out]: the sets that are on air.
     */
    fun beforeInviting(held: List<Int>): Pair<String, Boolean> = when {
        held.isEmpty() -> "Your station isn’t out yet. Publish it before you invite anyone." to true
        held.min() == 0 -> "Before you invite people: only this phone has all your music. If it goes off, nobody new can listen. Let a second phone listen on Wi-Fi until it has every set." to true
        held.max() == 1 || held.min() == 1 -> "One other phone has your music too. If both go off, nobody new can listen, so leave them on Wi-Fi and charging." to false
        else -> "At least ${held.min()} other phones have every set, so your station doesn’t hang on this one." to false
    }

    /** What somebody agrees to before their first set goes out (R14): asked once on each phone, and again when [TERMS] goes up with words that ask for more. */
    const val TERMS = 1
    const val TERMS_ASK = "Is it yours to share?"
    const val TERMS_WHY = "Phones that hear your station keep its sets and pass them on. You can take one out later, but copies may stay. Nobody checks a station first: you answer for yours."
    val TERMS_LINES = listOf(
        "The music, photos and words are mine, or I may share them like this, anywhere in the world.",
        "Nothing in them is against the law or hateful, or shows somebody who hasn’t agreed to it.",
    )

    /** Three different places of 24, in order, and for each the right word among [choices] others from the list of 24, shuffled. */
    fun quiz(words: List<String>, random: java.util.Random, choices: Int = 5): List<Pair<Int, List<String>>> =
        words.indices.shuffled(random).take(3).sorted().map { i -> i to ((words - words[i]).distinct().shuffled(random).take(choices) + words[i]).shuffled(random) }
}
