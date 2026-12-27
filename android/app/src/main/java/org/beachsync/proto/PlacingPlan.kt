package org.beachsync.proto

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Where to put the phones, headphones, speaker or car before a calibration test (user, 26 Dec 2026): which picture fits what's connected, its words,
 * and where the phones go. The picture itself is ui/PlacingPicture.kt. On almost every phone the main mic and a speaker are on the bottom edge, so
 * every picture is about that edge. Plain Kotlin, tested in simtest/.
 */
enum class Placing(val title: String, val how: String, val tips: List<String>) {
    PHONES("Phones together", "Lay them flat, screens up, a hand apart, with their bottom edges level. The speaker and the mic are on that edge.", listOf("Volume about 70%", "Quiet room", "Nobody touches them during the clicks")),
    CUP("Headphones", "Take them off your head: the clicks are loud. Hold one ear cup flat over the phone's bottom edge, so it covers the mic.", listOf("Volume about 70%", "Keep your fingers off the edge", "Hold still")),
    BUD("Earbuds", "Take one out of your ear: the clicks are loud. Hold its tip against the mic, the small hole on the phone's bottom edge.", listOf("Volume about 70%", "The other bud can stay in its case if the first one still plays", "Hold still")),
    WIRED("Wired headphones", "Take them off your head: the clicks are loud. Hold one ear cup or bud over the mic, beside the plug.", listOf("Volume about 70%", "Don't let the plug cover the mic", "Hold still")),
    SPEAKER("Portable speaker", "Lay the phone in front of the speaker, a hand away, with its bottom edge facing it.", listOf("Speaker at its usual volume", "Nothing between them", "Quiet room")),
    CAR("Car", "Parked, with the engine and fan off. Hold the phone where your head is when you listen, with its bottom edge towards the front.", listOf("Usual volume", "Doors and windows shut", "Hold still"));

    /** The words for this many phones: from three on they lie in a ring. */
    fun howFor(phones: Int) = if (this == PHONES && phones > 2) "Lay them flat, screens up, in a star with their bottom edges to the middle, so they all hear each other. Any order, and the gaps needn't match." else how
}

/** The picture for what's connected. Bluetooth can't always tell earbuds from headphones, so the page lets the listener pick another. */
fun placingFor(external: Boolean, speaker: Boolean, car: Boolean, earbuds: Boolean, wired: Boolean): Placing = when {
    !external -> Placing.PHONES
    car -> Placing.CAR
    speaker -> Placing.SPEAKER
    earbuds -> Placing.BUD
    wired -> Placing.WIRED
    else -> Placing.CUP
}

/** The middle of a phone, and how far it's turned clockwise from upright. */
class PhoneSpot(val x: Float, val y: Float, val deg: Float)

/** Where [n] phones lie in a picture [w] by [h]: two side by side, more in a ring with the bottom edges to the middle. All in the picture's own units. */
class PhoneRing(n: Int, w: Float, h: Float) {
    val phoneW: Float
    val phoneH: Float
    val spots: List<PhoneSpot>
    init {
        val k = n.coerceIn(1, 8)
        if (k <= 2) {
            phoneH = min(h * 0.6f, w * 0.36f); phoneW = phoneH / 2
            val apart = phoneW * 1.24f   // a hand
            spots = if (k == 1) listOf(PhoneSpot(w / 2, h * 0.42f, 0f)) else listOf(-1, 1).map { PhoneSpot(w / 2 + it * (apart + phoneW) / 2, h * 0.42f, 0f) }
        } else {
            // Bottom edges just clear of each other, then as big as the picture allows.
            val inner = 1.3f / (2 * sin(PI / k).toFloat())
            phoneW = min(min(w, h) * 0.48f / (inner + 2.06f), h * 0.15f); phoneH = phoneW * 2
            val r = phoneW * inner + phoneH / 2
            spots = (0 until k).map { val a = 2 * PI * it / k + if (k == 4) PI / 4 else 0.0; PhoneSpot(w / 2 + r * sin(a).toFloat(), h / 2 - r * cos(a).toFloat(), Math.toDegrees(a).toFloat()) }
        }
    }
    /** The middle of a phone's top edge, where its name goes, and which way is outwards (1 across, 1 down). */
    fun top(s: PhoneSpot): Pair<Float, Float> { val (x, y) = out(s); return s.x + phoneH / 2 * x to s.y + phoneH / 2 * y }
    fun out(s: PhoneSpot): Pair<Float, Float> { val a = Math.toRadians(s.deg.toDouble()); return sin(a).toFloat() to -cos(a).toFloat() }
    /** The middle of a phone's bottom edge. */
    fun edge(s: PhoneSpot): Pair<Float, Float> { val a = Math.toRadians(s.deg.toDouble()); return s.x - phoneH / 2 * sin(a).toFloat() to s.y + phoneH / 2 * cos(a).toFloat() }
}
