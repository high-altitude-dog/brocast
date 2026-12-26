package org.beachsync.proto

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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

    /** Three different places of 24, in order, and for each the right word among [choices] others from the list of 24, shuffled. */
    fun quiz(words: List<String>, random: java.util.Random, choices: Int = 5): List<Pair<Int, List<String>>> =
        words.indices.shuffled(random).take(3).sorted().map { i -> i to ((words - words[i]).distinct().shuffled(random).take(choices) + words[i]).shuffled(random) }
}
