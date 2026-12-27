package org.beachsync.proto

import kotlin.math.ceil

/*
 * Home's Time sources tile (hand-off 90, BL-184): what each of the four sources is doing, in one word and one line. It only says what FlowTime has
 * already decided. Plain Kotlin, tested in simtest.
 */

enum class SourceKind(val label: String) { SATELLITES("Satellites"), INTERNET("Internet"), NEARBY("Nearby"), HOLD("Hold") }
enum class SourceWord(val text: String) { IN_CHARGE("IN CHARGE"), TAKING_OVER("TAKING OVER"), READY("READY"), SEARCHING("SEARCHING"), OFF("OFF") }
/** How a line is coloured: as the state is, quiet, or a hint to act on. */
enum class SourceTone { STATE, QUIET, HINT }

/** One subtile. [errNs]: the source's own ± now, null without a fit. [second]: the sky's second caption. */
class SourceTile(val kind: SourceKind, val word: SourceWord, val errNs: Double?, val detail: String, val second: String? = null, val secondTone: SourceTone = SourceTone.QUIET)

/** [gpsErrNs], [ntpErrNs], [peerErrNs]: each fit's error now, null without one. [leadLost]: a take-over was called off in the last 3 s. [lastFixS]: since the last satellite fix. */
class SourceFacts(
    val mode: ClockMode?, val chosen: Source?, val gpsErrNs: Double?, val ntpErrNs: Double?, val peerErrNs: Double?,
    val challenger: Source?, val challengerS: Double, val leadLost: Source?,
    val satellitesOn: Boolean, val vetoed: Boolean, val gpsLive: Boolean, val used: Int, val seen: Int, val lastFixS: Double?,
    val netUp: Boolean, val ntpLive: Boolean, val places: Int, val placesUsed: Int?, val nearestMs: Double?, val apartNs: Double?,
    val meshOn: Boolean, val lender: String?, val nearby: List<String>, val inputAgeS: Double,
)

const val TAKE_OVER_S = 10.0

fun ageWords(s: Double): String = when { s < 60 -> "${s.toInt().coerceAtLeast(0)} s"; s < 5400 -> "${(s / 60).toInt()} min"; s < 48 * 3600 -> "${(s / 3600).toInt()} h"; else -> "${(s / 86400).toInt()} days" }
/** What a source is called where the listener reads it. */
fun sourceName(s: Source) = when (s) { Source.GPS -> "satellites"; Source.NTP -> "internet"; Source.PEER -> "a phone nearby" }

fun sourceTiles(f: SourceFacts): List<SourceTile> = listOf(satellites(f), internet(f), nearby(f), hold(f))

private fun left(f: SourceFacts) = ceil(TAKE_OVER_S - f.challengerS).toInt().coerceIn(1, TAKE_OVER_S.toInt())

private fun satellites(f: SourceFacts): SourceTile {
    val k = SourceKind.SATELLITES
    val sky = "${f.used} of ${f.seen} in use · " + when { f.used >= 4 -> "3D fix"; f.used == 3 -> "2D fix"; else -> "no fix" }
    if (!f.satellitesOn) return SourceTile(k, SourceWord.OFF, null, "Privacy mode", "turn on ›", SourceTone.HINT)
    if (f.mode == ClockMode.GPS) return SourceTile(k, SourceWord.IN_CHARGE, f.gpsErrNs, sky)
    if (f.vetoed && f.gpsErrNs != null) return SourceTile(k, SourceWord.OFF, f.gpsErrNs, sky, "disagrees with the internet · not used", SourceTone.HINT)
    if (f.challenger == Source.GPS) return SourceTile(k, SourceWord.TAKING_OVER, f.gpsErrNs, sky, "taking over in ${left(f)} s", SourceTone.STATE)
    if (f.gpsErrNs != null && f.gpsLive) return SourceTile(k, SourceWord.READY, f.gpsErrNs, sky, if (f.leadLost == Source.GPS) "lead lost · starts again" else null)
    return SourceTile(k, SourceWord.SEARCHING, null, when {
        f.seen > 0 && f.used == 0 -> "${f.seen} seen · none strong enough"
        f.seen > 0 -> sky
        f.lastFixS != null -> "0 in use · last fix ${ageWords(f.lastFixS)} ago"
        else -> "looking for satellites"
    }, if (f.seen > 0) "a window helps" else null, SourceTone.HINT)
}

private fun internet(f: SourceFacts): SourceTile {
    val k = SourceKind.INTERNET
    if (f.mode == ClockMode.NTP) return SourceTile(k, SourceWord.IN_CHARGE, f.ntpErrNs, listOfNotNull(f.placesUsed?.let { if (it == 1) "1 place" else "$it places" }, f.nearestMs?.let { "quickest ${Math.round(it)} ms" }).joinToString(" · ").ifEmpty { "sets flowtime now" })
    if (f.challenger == Source.NTP) return SourceTile(k, SourceWord.TAKING_OVER, f.ntpErrNs, "in ${left(f)} s · 20 % better")
    if (!f.netUp) return SourceTile(k, SourceWord.OFF, null, "no internet")
    if (f.ntpErrNs != null && f.ntpLive) return SourceTile(k, SourceWord.READY, f.ntpErrNs, when {
        f.leadLost == Source.NTP -> "lead lost · starts again"
        f.apartNs == null -> "ready if needed"
        f.apartNs <= f.ntpErrNs + (f.gpsErrNs ?: 0.0) -> "agrees · ${fmtDuration(f.apartNs)} apart"
        else -> "${fmtDuration(f.apartNs)} apart"
    })
    return SourceTile(k, SourceWord.SEARCHING, null, if (f.ntpErrNs != null) "no answer lately" else "asking ${f.places} places")
}

private fun nearby(f: SourceFacts): SourceTile {
    val k = SourceKind.NEARBY
    if (f.mode == ClockMode.PEER) return SourceTile(k, SourceWord.IN_CHARGE, f.peerErrNs, "from ${f.lender ?: "a phone nearby"}")
    if (!f.meshOn) return SourceTile(k, SourceWord.OFF, null, "not connected yet")
    // Phones nearby aren't asked for the time while this one has its own, so there's no ± to show.
    if (f.nearby.isNotEmpty() && (f.gpsErrNs != null || f.ntpErrNs != null)) return SourceTile(k, SourceWord.READY, null, (if (f.nearby.size == 1) f.nearby[0] else "${f.nearby.size} phones") + " · spare")
    return SourceTile(k, SourceWord.SEARCHING, null, if (f.nearby.isNotEmpty()) "asking ${if (f.nearby.size == 1) f.nearby[0] else "${f.nearby.size} phones"}" else "no Brocast phone on this Wi-Fi")
}

private fun hold(f: SourceFacts): SourceTile {
    val k = SourceKind.HOLD
    if (f.mode == ClockMode.HOLD) return SourceTile(k, SourceWord.IN_CHARGE, when (f.chosen) { Source.GPS -> f.gpsErrNs; Source.NTP -> f.ntpErrNs; Source.PEER -> f.peerErrNs; null -> null }, "from ${f.chosen?.let(::sourceName) ?: "the last fit"} · ${ageWords(f.inputAgeS)}")
    return if (f.mode != null) SourceTile(k, SourceWord.READY, null, "keeps time if all go quiet") else SourceTile(k, SourceWord.OFF, null, "nothing to hold yet")
}

/** "Satellites, in charge, plus or minus 0.9 milliseconds, 4 of 9 in use. Opens Satellites." */
fun sourceTalk(t: SourceTile): String {
    val err = t.errNs?.let { ", plus or minus " + if (it >= 1e6) "${"%.1f".format(java.util.Locale.ROOT, it / 1e6)} milliseconds" else "${Math.round(it / 1e3)} microseconds" } ?: ""
    return "${t.kind.label}, ${t.word.text.lowercase()}$err, ${t.detail.replace(" · ", ", ")}${t.second?.takeIf { t.word != SourceWord.TAKING_OVER }?.let { ", " + it.replace(" · ", ", ").removeSuffix(" ›") } ?: ""}. Opens ${if (t.kind == SourceKind.SATELLITES) "Satellites" else "Time signals"}."
}

/** What the screens call the clock: satellites that have only paused are still in charge. */
fun shownMode(mode: ClockMode?, chosen: Source?, gpsSeen: Boolean) = if (mode == ClockMode.HOLD && chosen == Source.GPS && gpsSeen) ClockMode.GPS else mode
