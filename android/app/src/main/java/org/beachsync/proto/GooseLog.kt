package org.beachsync.proto

import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * The goosebumps log (hand-off 94, BL-168): what each row holds, where in the music a moment was, and when a stretch of watching starts and ends.
 * Plain Kotlin, tested in simtest. Only on this phone: nothing here is ever sent. No place, name, station or sound goes in a row.
 */

/** A place in a set: `324.2` (bar and beat, as the visualiser shows them), the kind of section, whole bars since it began, and the track's number from 1. */
class SetPlace(val barBeat: String, val section: String, val barsIn: Int, val track: Int)

/** The beats, bars, sections and tracks of one set, from the head of its `.viz` file (visualiser/docs/viz-format.md). */
class VizMap private constructor(private val t: DoubleArray, private val bar: IntArray, private val inBar: ByteArray, private val sections: List<Section>, private val tracks: List<Int>, private val loud: FloatArray?) {
    private class Section(val beat: Int, val bar: Int, val kind: String)

    private fun beat(ms: Long): Int {
        val s = ms / 1000.0
        var lo = 0; var hi = t.size                        // the last beat at or before s, or the first beat
        while (lo < hi) { val m = (lo + hi) / 2; if (t[m] <= s) lo = m + 1 else hi = m }
        return (lo - 1).coerceAtLeast(0)
    }

    fun at(ms: Long): SetPlace {
        val i = beat(ms)
        val s = sections.lastOrNull { it.beat <= i }
        return SetPlace("${bar[i]}.${inBar[i] + 1}", s?.kind ?: "", if (s == null) 0 else (bar[i] - s.bar).coerceAtLeast(0), tracks.count { it <= i }.coerceAtLeast(1))
    }

    /** [ms] moved by [beats], on the set's own beats, so 8 bars is 8 bars at any tempo. Kept inside the set. */
    fun shift(ms: Long, beats: Int): Long {
        val i = beat(ms)
        val j = (i + beats).coerceIn(0, t.size - 1)
        val past = (ms - (t[i] * 1000).toLong()).coerceAtLeast(0)
        return ((t[j] * 1000).toLong() + if (j == i + beats) past else 0L).coerceAtLeast(0)
    }

    /** The set's parts, with where each starts. */
    fun parts(): List<SetPart> = sections.map { SetPart((t[it.beat.coerceIn(0, t.size - 1)] * 1000).toLong(), it.kind) }
    /** Its loudness round the lock page's dial, or null if the file has none. */
    fun ring(seconds: Double): FloatArray? = loud?.let { ringHeights(t, it, seconds) }

    companion object {
        /** Null if [file] isn't a `.viz` file this app can read. */
        fun parse(file: ByteArray): VizMap? = runCatching {
            val b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
            if (file.size < 12 || String(file, 0, 4, Charsets.US_ASCII) != "BVIZ") return null
            val len = b.getInt(8)
            val head = String(file, 12, len, Charsets.UTF_8)
            // Escape every }: Android's engine throws on a bare }, which hid every set's sections until 26 Dec 2026 (simtest, testPatterns).
            fun list(name: String) = Regex("\"$name\":\\s*\\[([^\\]]*)\\]").find(head)!!.groupValues[1]
            fun things(name: String) = Regex("\\{[^}]*\\}").findAll(list(name)).map { it.value }
            fun String.num(k: String) = Regex("\"$k\":\\s*(-?\\d+)").find(this)!!.groupValues[1].toInt()
            fun String.word(k: String) = Regex("\"$k\":\\s*\"([^\"]*)\"").find(this)!!.groupValues[1]
            val at = things("fields").associate { it.word("name") to 12 + len + it.num("offset") }
            val n = Regex("\"beats\":\\s*(\\d+)").find(head)!!.groupValues[1].toInt()
            if (n < 1) return null
            val t0 = at.getValue("t"); val b0 = at.getValue("bar"); val i0 = at.getValue("beatInBar")
            VizMap(DoubleArray(n) { b.getDouble(t0 + it * 8) }, IntArray(n) { b.getInt(b0 + it * 4) }, file.copyOfRange(i0, i0 + n),
                things("sections").map { Section(it.num("beat"), it.num("bar"), it.word("kind")) }.toList(),
                Regex("\\d+").findAll(list("tracks")).map { it.value.toInt() }.toList(),
                at["loudness"]?.let { l -> FloatArray(n) { b.getFloat(l + it * 4) } })
        }.getOrNull()
    }
}

/**
 * One row of `goosebumps.csv`. [kind] is `tap`, or `seen`: a stretch of music with the button on screen, from [setMs] to [toMs], so that no taps and not
 * watching can be told apart. The rest is what the picture was made of; the picture itself can be drawn again from it. The time is as it was tapped, not corrected.
 */
class GooseRow(
    val kind: String, val wallMs: Long, val flowNs: Long, val setId: String, val setMs: Long, var toMs: Long = -1, var place: SetPlace? = null,
    var scene: String = "", var auto: Boolean = false, var cfg: String = "", var cfg10s: String = "", var touched: String = "", var tier: String = "", var size: String = "",
    val output: String = "", val pmMs: String = "", val app: String = "",
) {
    fun csv(): String = listOf(
        kind, "$wallMs", "$flowNs", setId, "$setMs", if (toMs < 0) "" else "$toMs", place?.barBeat ?: "", place?.section ?: "", place?.barsIn?.toString() ?: "", place?.track?.toString() ?: "",
        scene, if (auto) "1" else "0", cfg, cfg10s, touched, tier, size, output, pmMs, app,
    ).joinToString(",") { cell(it) }

    /** A hand had turned the picture in the last 30 s, so drawing it again from the settings looks different. */
    fun handMoved() = touched.toDoubleOrNull()?.let { it in 0.0..30.0 } == true

    companion object {
        const val HEADER = "kind,wall_ms,flow_utc_ns,set_id,set_ms,to_ms,bar_beat,section,bars_in,track_id,scene,auto,cfg,cfg_10s,touched,tier,size,output,pm_ms,app"

        private fun cell(s: String): String {
            val one = s.replace('\n', ' ').replace('\r', ' ')
            return if (one.any { it == ',' || it == '"' }) "\"" + one.replace("\"", "\"\"") + "\"" else one
        }

        internal fun cells(line: String): List<String> {
            val out = ArrayList<String>(); val b = StringBuilder(); var quoted = false; var i = 0
            while (i < line.length) {
                val c = line[i]
                when {
                    quoted && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { b.append('"'); i++ }
                    c == '"' -> quoted = !quoted
                    c == ',' && !quoted -> { out.add(b.toString()); b.setLength(0) }
                    else -> b.append(c)
                }
                i++
            }
            return out.apply { add(b.toString()) }
        }

        /** Null for the header, or a line cut short by a flat battery. */
        fun parse(line: String): GooseRow? {
            val c = cells(line)
            if (c.size != 20 || (c[0] != "tap" && c[0] != "seen") || !safeName(c[3])) return null
            return GooseRow(c[0], c[1].toLongOrNull() ?: return null, c[2].toLongOrNull() ?: 0, c[3], c[4].toLongOrNull() ?: return null, c[5].toLongOrNull() ?: -1,
                if (c[6].isEmpty()) null else SetPlace(c[6], c[7], c[8].toIntOrNull() ?: 0, c[9].toIntOrNull() ?: 1),
                c[10], c[11] == "1", c[12], c[13], c[14], c[15], c[16], c[17], c[18], c[19])
        }
    }
}

const val GOOSE_CAP = 2_000_000

/** The file's [lines] (the header first) cut to nine tenths of [cap] bytes, oldest rows first; the same list if it's under the cap. */
fun gooseTrim(lines: List<String>, cap: Int = GOOSE_CAP): List<String> {
    var size = lines.sumOf { it.toByteArray().size + 1L }
    if (size <= cap || lines.size < 2) return lines
    var from = 1
    while (from < lines.size && size > cap * 9L / 10) size -= lines[from++].toByteArray().size + 1L
    return listOf(lines[0]) + lines.subList(from, lines.size)
}

private val SMALL = listOf("One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten", "Eleven", "Twelve")

/** Where a moment was: `Two bars into the drop`, `First bar of the breakdown`. Empty if the set's sections aren't known. */
fun momentWords(p: SetPlace?): String = when {
    p == null || p.section.isEmpty() -> ""
    p.barsIn == 0 -> "First bar of the ${p.section}"
    else -> "${SMALL.getOrNull(p.barsIn - 1) ?: "${p.barsIn}"} bar${if (p.barsIn == 1) "" else "s"} into the ${p.section}"
}

/** `5:17`, or `1:05:17` past the hour. */
fun setClock(ms: Long): String {
    val s = ms / 1000
    return if (s < 3600) "${s / 60}:${"%02d".format(s % 60)}" else "${s / 3600}:${"%02d".format(s / 60 % 60)}:${"%02d".format(s % 60)}"
}

/**
 * Follows the stretches the button is on screen with music. [step] is called about once a second and at every change; it returns a stretch when one ends:
 * the button went, the set changed, or the music jumped by more than 2 s.
 */
class SeenRun {
    class Stretch(val setId: String, val fromMs: Long, val toMs: Long)

    private var id = ""; private var from = 0L; private var last = 0L; private var lastBoot = 0L
    var open = false
        private set
    /** Counts the stretches, so a new one can be told from the last. */
    var opened = 0
        private set

    fun step(on: Boolean, setId: String?, ms: Long, bootNs: Long): Stretch? {
        var done: Stretch? = null
        if (open) {
            val follows = setId == id && kotlin.math.abs(ms - last - (bootNs - lastBoot) / 1_000_000) <= 2000
            if (follows) last = ms
            if (!on || !follows) { open = false; if (last - from >= 1000) done = Stretch(id, from, last) }
        }
        if (on && setId != null && !open) { open = true; opened++; id = setId; from = ms; last = ms }
        lastBoot = bootNs
        return done
    }
}
