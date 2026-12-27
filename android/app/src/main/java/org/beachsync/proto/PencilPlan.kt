package org.beachsync.proto

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max

/*
 * The pencil drawings of what the sound comes out of (hand-off 98): the file, the smooth curve through a stroke, and which drawing a Bluetooth name gets. tools/pencils/pack.py makes the
 * files; ui/look/Pencil.kt draws. Plain Kotlin, tested in simtest/.
 */

/** One stroke: 0 outline, 1 inner line, 2 hatching, 3 shadow on the ground; how hard it's pressed, 0 to 1; its points, x and y in turn, in parts of the drawing's side. */
class PencilStroke(val kind: Int, val press: Float, val xy: FloatArray)

object PencilPlan {
    /** Every drawing by its name, each with its views: one, or two for the pictures of how to hold things (the phone, then the other thing). */
    fun read(file: ByteArray): Map<String, List<List<PencilStroke>>> {
        val b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        require(b.int == 0x314B5042) { "not a pencil file" }   // "BPK1"
        val out = LinkedHashMap<String, List<List<PencilStroke>>>()
        repeat(b.get().toInt() and 255) {
            val name = ByteArray(b.get().toInt() and 255).also { b.get(it) }.decodeToString()
            out[name] = List(b.get().toInt() and 255) { val end = b.int + b.position(); val s = ArrayList<PencilStroke>(); while (b.position() < end) s.add(stroke(b)); s }
        }
        return out
    }

    private fun stroke(b: ByteBuffer): PencilStroke {
        val k = b.get().toInt() and 255; val n = b.get().toInt() and 255
        var x = b.short.toInt() and 0xFFFF; var y = b.short.toInt() and 0xFFFF
        val xy = FloatArray(2 * n); xy[0] = x / 4095f; xy[1] = y / 4095f
        for (i in 1 until n) { x += 2 * b.get(); y += 2 * b.get(); xy[2 * i] = x / 4095f; xy[2 * i + 1] = y / 4095f }
        return PencilStroke(k shr 6, (k and 63) / 63f, xy)
    }

    /** Points about a sixtieth of the side apart, along a smooth curve through the stroke's own, for a drawing [side] wide. */
    fun along(xy: FloatArray, side: Float): FloatArray {
        val n = xy.size / 2; val step = side / 60
        fun px(i: Int) = xy[2 * i] * side
        fun py(i: Int) = xy[2 * i + 1] * side
        if (n < 2) return floatArrayOf(px(0), py(0))
        val out = ArrayList<Float>(n * 8)
        if (n == 2) {
            val parts = max(1, floor(hypot(px(1) - px(0), py(1) - py(0)) / step).toInt())
            for (i in 0..parts) { out.add(px(0) + (px(1) - px(0)) * i / parts); out.add(py(0) + (py(1) - py(0)) * i / parts) }
            return out.toFloatArray()
        }
        val e = n - 1; val shut = hypot(px(0) - px(e), py(0) - py(e)) < 0.5f
        // One point more at each end: round the loop, or straight on.
        val x = FloatArray(n + 2) { i -> when (i) { 0 -> if (shut) px(e - 1) else 2 * px(0) - px(1); n + 1 -> if (shut) px(1) else 2 * px(e) - px(e - 1); else -> px(i - 1) } }
        val y = FloatArray(n + 2) { i -> when (i) { 0 -> if (shut) py(e - 1) else 2 * py(0) - py(1); n + 1 -> if (shut) py(1) else 2 * py(e) - py(e - 1); else -> py(i - 1) } }
        fun at(v: FloatArray, i: Int, t: Float) = 0.5f * (2 * v[i] + (v[i + 1] - v[i - 1]) * t + (2 * v[i - 1] - 5 * v[i] + 4 * v[i + 1] - v[i + 2]) * t * t + (3 * v[i] - v[i - 1] - 3 * v[i + 1] + v[i + 2]) * t * t * t)
        out.add(px(0)); out.add(py(0))
        for (i in 1 until n) {
            val parts = max(1, floor(hypot(x[i + 1] - x[i], y[i + 1] - y[i]) / step).toInt())
            for (j in 1..parts) { val t = j.toFloat() / parts; out.add(at(x, i, t)); out.add(at(y, i, t)) }
        }
        return out.toFloatArray()
    }

    /** What a Bluetooth name says without what the phone or its owner added: "LE_", "Anna's", "(3F1A)", "Stereo". For the picture only; calibrations keep the name as it is. */
    fun cleanName(name: String): String {
        var t = name.trim()
        t = t.replace(Regex("^LE[_-]"), "").replace(Regex("^\\S+['’]s\\s+"), "").replace(Regex("\\s*\\([0-9A-Fa-f]{4}\\)$"), "").replace(Regex("\\s+(Stereo|Hands-Free)$", RegexOption.IGNORE_CASE), "")
        if (t.equals("YY2954", true)) t = "WH-1000XM5"   // a name Sony says it can show by mistake
        return t.ifEmpty { name }
    }

    class Rule(val drawing: String, val match: Regex)
    fun rules(text: String): List<Rule> = text.lines().filter { '\t' in it }.map { Rule(it.substringBefore('\t'), Regex(it.substringAfter('\t'), RegexOption.IGNORE_CASE)) }

    /** The drawing for what's connected: by its name, or by the kind it says it is. Null for the phone's own speaker, and for what can't be known. */
    fun drawing(rules: List<Rule>, name: String, kind: OutputKind, icon: OutputIcon): String? {
        if (kind == OutputKind.CAR) return if (named(rules, name) == "pickup") "pickup" else "car"
        if (!icon.bluetooth) return if (icon == OutputIcon.WIRED || icon == OutputIcon.USB) "over-ear" else null
        return named(rules, name) ?: when (icon) { OutputIcon.BT_EARBUDS -> "stem-buds"; OutputIcon.BT_SPEAKER -> "box-speaker"; else -> "over-ear" }
    }
    fun named(rules: List<Rule>, name: String): String? = cleanName(name).let { n -> rules.firstOrNull { it.match.containsMatchIn(n) }?.drawing }

    /** What to call it, when Android won't say or the name says nothing. */
    fun plainName(drawing: String?): String = when (drawing) {
        null -> "This phone’s speaker"
        "over-ear" -> "Over-ear headphones"; "on-ear" -> "On-ear headphones"; "stem-buds", "round-buds" -> "Earbuds"; "hook-buds" -> "Open earbuds"; "open-band" -> "Open headphones"; "neckband" -> "Neckband"
        "car" -> "Your car"; "pickup" -> "Your truck"; else -> "Speaker"
    }
}
