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

/** One stroke: 0 outline, 1 inner line, 2 hatching, 3 shadow on the ground; how hard it's pressed, 0 to 1; its points, x and y in turn, in parts of the drawing's side; how far the turning takes each in one view, null for what stays. */
class PencilStroke(val kind: Int, val press: Float, val xy: FloatArray, val move: FloatArray? = null)

object PencilPlan {
    /** One view is this much further round than the one before. */
    const val STEP_DEG = 3.75
    /** The view a thing rests at: 30 degrees round. */
    const val REST = 8
    /** One view to the next while it turns (hand-off 98 section 3): once round in 12 s. What's between them is worked out for each frame. */
    const val VIEW_MS = 125L

    /** Every drawing by its name, each with its views: all the way round, or half for what looks the same from behind, or two for the pictures of how to hold things (the phone, then the other thing). A view is only read when it's asked for. */
    fun read(file: ByteArray): Map<String, List<List<PencilStroke>>> {
        val b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        require(b.int == 0x324B5042) { "not a pencil file" }   // "BPK2"
        val out = LinkedHashMap<String, List<List<PencilStroke>>>()
        repeat(b.get().toInt() and 255) {
            val name = ByteArray(b.get().toInt() and 255).also { b.get(it) }.decodeToString()
            val from = IntArray((b.get().toInt() and 255) + 1); for (i in 0 until from.size - 1) { val long = b.int; from[i] = b.position(); b.position(b.position() + long) }; from[from.size - 1] = b.position() + 4
            out[name] = object : AbstractList<List<PencilStroke>>() {
                override val size = from.size - 1
                override fun get(index: Int): List<PencilStroke> { val r = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN); r.position(from[index]); val end = from[index + 1] - 4; val s = ArrayList<PencilStroke>(); while (r.position() < end) s.add(stroke(r)); return s }
            }
        }
        return out
    }

    private fun stroke(b: ByteBuffer): PencilStroke {
        val k = b.get().toInt() and 255; val n = b.get().toInt() and 255
        var x = b.short.toInt() and 0xFFFF; var y = b.short.toInt() and 0xFFFF
        val xy = FloatArray(2 * n); xy[0] = x / 4095f; xy[1] = y / 4095f
        for (i in 1 until n) { x += 2 * b.get(); y += 2 * b.get(); xy[2 * i] = x / 4095f; xy[2 * i + 1] = y / 4095f }
        return PencilStroke(k shr 6, (k and 63) / 63f, xy, if (k shr 6 < 2) FloatArray(2 * n) { 2 * b.get() / 4095f } else null)
    }

    /** The phone by itself, [view] steps round: no file has it turning, so it's worked out here. A thin slab with round corners, seen from a little above. */
    fun phone(view: Int): List<PencilStroke> {
        val a = Math.toRadians(view * STEP_DEG); val ca = Math.cos(a); val sa = Math.sin(a); val up = Math.sin(Math.toRadians(7.0)); val flat = Math.cos(Math.toRadians(7.0))
        val step = Math.toRadians(STEP_DEG)
        fun at(x: Double, y: Double, z: Double) = At((0.5 + x * ca + z * sa).toFloat(), (0.48 + y * flat + (-x * sa + z * ca) * up).toFloat(), ((-x * sa + z * ca) * step).toFloat(), ((-x * ca - z * sa) * up * step).toFloat())
        // A rectangle with round corners on the plane [z], clockwise from the top, closed.
        fun sheet(cx: Double, cy: Double, w: Double, h: Double, r: Double, z: Double): List<At> {
            val p = ArrayList<At>()
            for ((k, c) in listOf(w - r to -(h - r), w - r to h - r, -(w - r) to h - r, -(w - r) to -(h - r)).withIndex()) for (i in 0..5) { val t = Math.toRadians(-90.0 + 90 * k + 18 * i); p.add(at(cx + c.first + r * Math.cos(t), cy + c.second + r * Math.sin(t), z)) }
            // Long sides get points of their own, so that the curve through them stays straight.
            val q = ArrayList<At>(); for (i in p.indices) { val u = p[i]; val v = p[(i + 1) % p.size]; q.add(u); if (i % 6 == 5) for (j in 1..7) q.add(u.to(v, j / 8f)) }
            q.add(q[0]); return q
        }
        fun stroke(kind: Int, press: Float, p: List<At>) = PencilStroke(kind, press, FloatArray(2 * p.size) { if (it % 2 == 0) p[it / 2].first else p[it / 2].second }, FloatArray(2 * p.size) { if (it % 2 == 0) p[it / 2].mx else p[it / 2].my })
        val w = 0.205; val h = 0.42; val d = 0.022; val front = ca >= 0; val z = if (front) d else -d
        val near = sheet(0.0, 0.0, w, h, 0.05, z); val far = sheet(0.0, 0.0, w, h, 0.05, -z); val out = ArrayList<PencilStroke>()
        for (i in 0..4) { val y = 0.935f + 0.008f * i; val half = (0.06 + 0.17 * Math.abs(ca)).toFloat() * (1 - 0.12f * i); out.add(stroke(3, 0.35f, listOf(At(0.5f - half, y), At(0.5f, y + 0.002f), At(0.5f + half, y)))) }
        // Of the far side only what stands out from behind the near one.
        var run = ArrayList<At>()
        for (p in far) if (inside(near, p)) { if (run.size > 1) out.add(stroke(0, 0.7f, run)); run = ArrayList() } else run.add(p)
        if (run.size > 1) out.add(stroke(0, 0.7f, run))
        out.add(stroke(0, 0.95f, near))
        if (Math.abs(ca) > 0.12) {
            if (front) {
                out.add(stroke(1, 0.7f, sheet(0.0, 0.0, w - 0.014, h - 0.014, 0.038, z))); out.add(stroke(1, 0.8f, sheet(0.0, -h + 0.04, 0.009, 0.009, 0.0089, z)))
                for (i in 0..8) out.add(stroke(2, 0.4f, listOf(at(-0.15 + 0.012 * i, 0.02 + 0.03 * i, z), at(-0.02 + 0.012 * i, -0.24 + 0.03 * i, z))))
            } else {
                out.add(stroke(1, 0.8f, sheet(0.105, -0.315, 0.072, 0.072, 0.025, z))); for (y in listOf(-0.346, -0.284)) out.add(stroke(1, 0.9f, sheet(0.105, y, 0.024, 0.024, 0.0239, z)))
                for (i in 0..8) out.add(stroke(2, 0.35f, listOf(at(-0.14 + 0.02 * i, 0.3, z), at(-0.08 + 0.02 * i, 0.1, z))))
            }
        }
        return out
    }
    private class At(val first: Float, val second: Float, val mx: Float = 0f, val my: Float = 0f) {
        operator fun component1() = first
        operator fun component2() = second
        fun to(o: At, t: Float) = At(first + (o.first - first) * t, second + (o.second - second) * t, mx + (o.mx - mx) * t, my + (o.my - my) * t)
    }
    private fun inside(loop: List<At>, p: At): Boolean {
        var odd = false
        for (i in 0 until loop.size - 1) { val (x1, y1) = loop[i]; val (x2, y2) = loop[i + 1]; if ((y1 > p.second) != (y2 > p.second) && p.first < x1 + (x2 - x1) * (p.second - y1) / (y2 - y1)) odd = !odd }
        return odd
    }

    /** Points about a sixtieth of the side apart, along a smooth curve through the stroke's own, for a drawing [side] wide. [each] hears of every one: the stroke's own point before it, and how far on to the next. */
    fun along(xy: FloatArray, side: Float, each: ((Int, Float) -> Unit)? = null): FloatArray {
        val n = xy.size / 2; val step = side / 60
        fun px(i: Int) = xy[2 * i] * side
        fun py(i: Int) = xy[2 * i + 1] * side
        if (n < 2) { each?.invoke(0, 0f); return floatArrayOf(px(0), py(0)) }
        val out = ArrayList<Float>(n * 8)
        if (n == 2) {
            val parts = max(1, floor(hypot(px(1) - px(0), py(1) - py(0)) / step).toInt())
            for (i in 0..parts) { out.add(px(0) + (px(1) - px(0)) * i / parts); out.add(py(0) + (py(1) - py(0)) * i / parts); each?.invoke(0, i.toFloat() / parts) }
            return out.toFloatArray()
        }
        val e = n - 1; val shut = hypot(px(0) - px(e), py(0) - py(e)) < 0.5f
        // One point more at each end: round the loop, or straight on.
        val x = FloatArray(n + 2) { i -> when (i) { 0 -> if (shut) px(e - 1) else 2 * px(0) - px(1); n + 1 -> if (shut) px(1) else 2 * px(e) - px(e - 1); else -> px(i - 1) } }
        val y = FloatArray(n + 2) { i -> when (i) { 0 -> if (shut) py(e - 1) else 2 * py(0) - py(1); n + 1 -> if (shut) py(1) else 2 * py(e) - py(e - 1); else -> py(i - 1) } }
        fun at(v: FloatArray, i: Int, t: Float) = 0.5f * (2 * v[i] + (v[i + 1] - v[i - 1]) * t + (2 * v[i - 1] - 5 * v[i] + 4 * v[i + 1] - v[i + 2]) * t * t + (3 * v[i] - v[i - 1] - 3 * v[i + 1] + v[i + 2]) * t * t * t)
        out.add(px(0)); out.add(py(0)); each?.invoke(0, 0f)
        for (i in 1 until n) {
            val parts = max(1, floor(hypot(x[i + 1] - x[i], y[i + 1] - y[i]) / step).toInt())
            for (j in 1..parts) { val t = j.toFloat() / parts; out.add(at(x, i, t)); out.add(at(y, i, t)); each?.invoke(i - 1, t) }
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
