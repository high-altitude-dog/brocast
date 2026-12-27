package org.beachsync.proto

import kotlin.math.abs

/*
 * What the sound pages say (hand-off 103), worked out from the measurements the app already has. Lines come as a head and what it means. Plain Kotlin, tested in simtest/.
 */

/** A measured value's worth: the word beside it, what to do about it, and whether it can be used, and should. */
class Worth(val word: String, val good: Boolean, val usable: Boolean, val advised: Boolean, val todo: String?)

/** The earcup test (hand-off 51): Good to 10 ms between runs, Unsteady to 30 ms or from a single run, and past that again. [spreadMs] NaN: one run. */
fun earcupWorth(laterMs: Double, spreadMs: Double, plusMinusMs: Double, bluetooth: Boolean, held: String): Worth {
    val usable = plusMinusMs <= 15.0
    return when {
        laterMs < 0 -> Worth("Unusual", false, usable, false, if (bluetooth) "Bluetooth is almost always later than the phone. $held, then try again." else "$held, then try again.")
        spreadMs.isNaN() && !usable || spreadMs > 30.0 -> Worth("Try again", false, usable, false, "The runs are too far apart to trust. $held, then try again.")
        spreadMs.isNaN() -> Worth("Unsteady", false, usable, usable, "One run can't show how much it moves. Three can.")
        spreadMs > 10.0 -> Worth("Unsteady", false, usable, usable, "The runs moved more than usual. It's better than nothing, and three more may agree.")
        else -> Worth("Good", true, usable, usable, null)
    }
}

/** One phone in the speaker test: Good within 5 ms, Unsteady to 15, and past that again. */
fun speakerWorth(ok: Boolean, measuredMs: Double): Worth = when {
    !ok -> Worth("Not heard", false, false, false, "Move it closer to the others, with its volume up.")
    measuredMs < 5.0 -> Worth("Good", true, true, true, null)
    measuredMs < 15.0 -> Worth("Unsteady", false, true, true, "Its clicks moved about. Another round may be closer.")
    else -> Worth("Try again", false, false, false, "Its clicks moved too much to use.")
}

/** "18,490 µs early", and what that does. A value below nothing means sent late. */
fun sentSaid(lagMs: Double): Pair<String, String> =
    if (lagMs >= 0) "early" to "Brocast sends the sound this much early, so it reaches your ears with everyone else’s."
    else "late" to "Brocast sends the sound this much late, so it reaches your ears with everyone else’s."

/** Where a value came from, as the end of a line: "from the earcup test". */
fun cameFrom(s: CalSource): String = when (s) {
    CalSource.TABLE -> "from the shared table"; CalSource.EARCUP -> "from the earcup test"; CalSource.HANDSHAKE -> "from the speaker test"
    CalSource.TYPED -> "typed in"; CalSource.BY_EAR -> "set by ear"; CalSource.NONE -> "not measured"
}

/** How loud it has to be for the clicks to be heard. */
fun volumeSaid(percent: Int): Pair<String, Boolean> = when { percent == 0 -> "Turn it up, or there’s nothing to hear" to false; percent < 50 -> "Turn it up to about 70 %" to false; else -> "Loud enough" to true }

/** What to do with the thing under test, as a title; the sentence under it is [Placing.how]. */
fun Placing.headline(): String = when (this) {
    Placing.PHONES -> "Lay the phones together"; Placing.CUP, Placing.WIRED -> "Hold one cup over the mic"; Placing.BUD -> "Hold one bud to the mic"
    Placing.SPEAKER -> "Lay the phone in front of it"; Placing.CAR -> "Hold the phone where your head is"
}

/** The same in a few words, for doing it better the next time: "Hold the cup closer". */
fun Placing.better(): String = when (this) { Placing.SPEAKER -> "Lay the phone closer to the speaker"; Placing.CAR -> "Hold the phone still, with the car’s sound up"; Placing.BUD -> "Hold the bud right on the mic"; Placing.PHONES -> "Lay them closer"; else -> "Press the cup flat over the mic" }

/** One line of [Placing] for the list of all of them. */
fun Placing.brief(): String = when (this) {
    Placing.PHONES -> "Flat, screens up, a hand apart. In a star from three on"; Placing.CUP -> "One cup flat over the mic, at the bottom edge"; Placing.BUD -> "One bud against the mic, its tip facing in"
    Placing.WIRED -> "One cup over the mic, beside the plug"; Placing.SPEAKER -> "The phone a hand away from its front"; Placing.CAR -> "The phone where your head is, engine and fan off"
}

/** Marks on one line of time and where their words go: at most [room] of them apart, those that would run into the one before are left out (their figures are in the rows below). [at]: 0 to 1. */
fun marksThatFit(at: List<Float>, room: Float, first: Int = -1): Set<Int> {
    val kept = ArrayList<Int>()
    for (i in at.indices.sortedWith(compareBy<Int> { it != first }.thenBy { at[it] })) if (kept.none { abs(at[it] - at[i]) < room }) kept.add(i)
    return kept.toSet()
}

/** The furthest apart two phones play, of those that were heard. */
fun furthest(laterMs: List<Double>): Double = if (laterMs.size < 2) 0.0 else laterMs.max() - laterMs.min()
