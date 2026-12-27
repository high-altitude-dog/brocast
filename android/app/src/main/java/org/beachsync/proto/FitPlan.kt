package org.beachsync.proto

import kotlin.math.abs

/*
 * Home as a stack of tiles that always fills the screen with whole ones (user, 26 Dec 2026). Wherever a swipe stops, some tile is at the top; this decides which others stand under it, and
 * what gives way so that nothing hangs over the edge: the gaps first, then everything a little smaller or larger, then a tile as a line. It also decides how far a swipe goes: a short one
 * as many tiles as the finger passed, a long one the whole screen. Plain Kotlin, tested in simtest; the drawing is in ui/SnapHome.kt. Heights in dp.
 */

/** One thing on Home. [high]: the height of each style it may have, the wanted one first; 0: nothing to show. [cost]: what is lost by each, 0 for the first, less than 0 where it's better if there's room. [grows]: how much higher it may stand and look better for it. [top]: a swipe may stop with it at the top. [full]: it has a screen of its own, edge to edge. */
class FitTile(val high: List<Int>, val cost: List<Float> = List(high.size) { 0f }, val grows: Int = 0, val top: Boolean = true, val full: Boolean = false)

/** What the screen shows when a swipe has stopped: tiles [from] until [to], each in [style] and [more] higher than it need be, [gap] apart, all drawn [zoom] times as large. [shift]: how far a tile higher than the screen is moved up. */
class FitWindow(val from: Int, val to: Int, val style: IntArray, val more: IntArray, val gap: Float, val zoom: Float, val shift: Int = 0, val full: Boolean = false) {
    fun styleOf(i: Int) = if (i in from until to) style[i - from] else -1
    fun moreOf(i: Int) = if (i in from until to) more[i - from] else 0
    /** Equal for two that look the same. Gaps and size count too: the same tiles a little higher need smaller ones, and would hang over the edge without (26 Dec 2026). */
    fun face(): List<Any> = listOf(from, to, style.toList(), more.toList(), shift, Math.round(gap * 4), Math.round(zoom * 1000))
}

object FitPlan {
    /** Everything may be drawn this much smaller or larger to fill the screen exactly. Not at large text sizes. */
    const val SMALLEST = 0.95f
    const val LARGEST = 1.012f
    /** Room left empty, by the square of its share: a sixth of a screen is nothing, a third is worth a tile as a line. Hardly counts at the end. */
    private const val EMPTY = 45f
    private const val EMPTY_LAST = 2f
    private const val SQUEEZED = 1.2f
    /** A tile that is a line at one stop and whole at the next: only if it's worth it. */
    private const val FLIP = 0.6f
    /** What it is worth to have all of Home on one screen, and to reach its end with this one: two tiles as lines, or three. */
    private const val ALL = 7f
    private const val END = 4f
    /** This much of a screen is worth a stop of its own before a full one. */
    private const val WORTH = 0.35f

    /**
     * Every place a swipe can stop, from the top of Home to its end. [room]: how high the screen is, [rest] once the player has become a line at the foot, which is when the tile at the top
     * comes after [main]. [zoom] false: gaps only.
     */
    fun windows(tiles: List<FitTile>, room: Int, rest: Int, main: Int, gap: Int, zoom: Boolean = true): List<FitWindow> {
        if (tiles.isEmpty() || room <= 0 || rest <= 0) return emptyList()
        val out = ArrayList<FitWindow>(); var was: FitWindow? = null; var page = 0          // where the next long swipe begins
        for (k in tiles.indices) {
            if (k > 0 && (!tiles[k].top || tiles[k].high[0] == 0)) continue
            // The screen before a full one shows all there is down to it: no stops with less and less on them.
            if (was != null && k < was.to && was.to < tiles.size && tiles[was.to].full) continue
            if (tiles[k].full) {
                // What only ever stands at the foot stands on it.
                val to = if ((k + 1..tiles.lastIndex).all { !tiles[it].top }) tiles.size else k + 1
                was = FitWindow(k, to, IntArray(to - k), IntArray(to - k), gap.toFloat(), 1f, full = true); out.add(was); page = to
                if (to == tiles.size) break else continue
            }
            val r = if (k > main) rest else room; val until = (k + 1..tiles.lastIndex).firstOrNull { tiles[it].full } ?: tiles.size
            val w = window(tiles, k, until, k == 0 || tiles[k - 1].full, r, gap, zoom, was) ?: tall(tiles, k, gap)
            // On the way to a full one: whoever swipes far lands on [page], and has to find the rest there. Only if that's next to nothing does this one, with more on it, do for both.
            if (k < page && w.to == until && until < tiles.size && (page until until).sumOf { tiles[it].high[0] } > r * WORTH) continue
            out.add(w); was = w; if (k >= page) page = w.to
            if (w.to == k + 1 && w.shift == 0 && tiles[k].high[w.style[0]] > r) {
                // Higher than the screen by itself: it stops on the way, and at its own end.
                val end = tiles[k].high[w.style[0]] - r; var s = 0
                while (s < end) { s = minOf(end, s + r * 4 / 5); out.add(FitWindow(k, k + 1, w.style, w.more, w.gap, 1f, s)) }
            }
            if (w.to == tiles.size) break
        }
        return out
    }

    /**
     * The order they stand in. A tile with a screen of its own waits until the one before it is full: what comes after moves up in front of it, so nobody swipes past a screen that is half empty
     * because the next thing is a large one. Everything else stays as it was arranged.
     */
    fun order(tiles: List<FitTile>, room: Int, rest: Int, gap: Int): List<Int> {
        val out = ArrayList<Int>(); val wait = ArrayList<Int>(); var used = 0; var r = room
        fun flush() { if (wait.isNotEmpty()) { out.addAll(wait); wait.clear(); used = 0; r = rest } }
        for (i in tiles.indices) {
            val t = tiles[i]; val h = t.high[0]
            if (t.full) { if (used in 1..(r * FULL_ENOUGH).toInt()) wait.add(i) else { flush(); out.add(i); used = 0; r = rest }; continue }
            if (wait.isNotEmpty() && (!t.top || used + gap / 2 + h > r / SMALLEST)) flush()
            out.add(i); if (h == 0) continue
            used += h + if (used > 0) gap else 0
            if (used > r / SMALLEST) { used = h; r = rest }
            if (used > r * FULL_ENOUGH) flush()
        }
        flush()
        return out
    }
    private const val FULL_ENOUGH = 0.86f

    private fun tall(tiles: List<FitTile>, k: Int, gap: Int): FitWindow { val t = tiles[k]; return FitWindow(k, k + 1, intArrayOf(t.high.indices.minByOrNull { t.high[it] }!!), intArrayOf(0), gap.toFloat(), 1f) }

    /**
     * The best screen with [from] at the top and nothing from [until] on, or null if not even that one fits. By height used, with the gaps at their smallest: the least lost so far, and for each tile which style that
     * took, to be read back from the end. A few arrays and nothing else, as it runs on a phone that is playing music.
     */
    private fun window(tiles: List<FitTile>, from: Int, until: Int, first: Boolean, room: Int, gap: Int, zoom: Boolean, was: FitWindow?): FitWindow? {
        val least = gap / 2; val small = if (zoom) SMALLEST else 1f; val most = (room / small).toInt() + 1
        var lost = FloatArray(most + 1) { NEVER }; var now = FloatArray(most + 1); lost[0] = 0f
        val took = Array(tiles.size - from) { EMPTY_ROW }; val joins = IntArray(tiles.size - from); var shown = 0; var top = 0
        var best = NEVER; var end = -1; var endAt = 0; var sum = 0; var gaps = 0
        for (i in from until until) {
            val t = tiles[i]; val none = t.high[0] == 0; val join = if (shown > 0 && !none) least else 0; val row = ByteArray(most + 1) { -1 }
            now.fill(NEVER); var any = false; var reach = 0
            for (z in t.high.indices) {
                if (if (none) z > 0 else t.high[z] == 0) continue                // nothing to show as it was picked: then not as a line either
                val add = t.high[z] + join; val c = t.cost[z] + if (was != null && was.styleOf(i).let { it >= 0 && it != z }) FLIP else 0f
                for (h in 0..minOf(top, most - add)) { val l = lost[h]; if (l != NEVER && l + c < now[h + add]) { now[h + add] = l + c; row[h + add] = z.toByte(); any = true; if (h + add > reach) reach = h + add } }
            }
            if (!any) break
            if (!none) shown++
            took[i - from] = row; joins[i - from] = join; top = reach
            val last = i == until - 1; val between = (shown - 1).coerceAtLeast(0)
            for (h in 0..top) if (now[h] != NEVER) {
                val tall = h - between * least                                   // the tiles alone
                if (tall * small + between * least > room) continue
                val natural = tall + between * gap
                val c = now[h] + if (natural <= room) { val f = (room - natural) / room.toFloat(); (if (last) EMPTY_LAST else EMPTY) * f * f }
                    else SQUEEZED * (natural - room) / (natural - (tall * small + between * least)).coerceAtLeast(1f)
                val worth = c - if (!last) 0f else if (first) ALL else END
                if (worth < best || (none && worth <= best)) { best = worth; end = i; endAt = h; sum = tall; gaps = between }
            }
            val swap = lost; lost = now; now = swap
        }
        if (end < 0) return null
        val z = IntArray(end - from + 1); var h = endAt
        for (i in end downTo from) { z[i - from] = took[i - from][h].toInt(); h -= tiles[i].high[z[i - from]] + joins[i - from] }
        return fill(tiles, from, z, sum, gaps, room, gap, zoom, end == tiles.lastIndex && !first)
    }
    private const val NEVER = Float.MAX_VALUE
    private val EMPTY_ROW = ByteArray(0)

    /** Hands out what's left, or takes what's missing. [last]: Home ends here after other screens, so what is left stays below it. */
    private fun fill(tiles: List<FitTile>, from: Int, z: IntArray, sum: Int, gaps: Int, room: Int, gap: Int, zoom: Boolean, last: Boolean): FitWindow {
        val more = IntArray(z.size); var g = gap.toFloat(); var s = 1f
        var left = (room - sum - gaps * gap).toFloat()
        if (left >= 0) {
            for (k in z.indices) { val t = tiles[from + k]; if (t.grows > 0 && t.high[z[k]] > 0 && t.high[z[k]] == t.high.max() && !last) { more[k] = minOf(left.toInt(), t.grows); left -= more[k] } }
            if (!last && gaps > 0) { val wide = minOf(gap.toFloat(), left / gaps); g += wide; left -= wide * gaps }
            if (!last && zoom && left > 0) s = minOf(LARGEST, (room - gaps * g) / (sum + more.sum()).coerceAtLeast(1))
        } else {
            // The gaps give first, down to half; then all of it a little smaller.
            if (gaps > 0) g = maxOf(gap / 2f, (room - sum) / gaps.toFloat()).coerceAtMost(gap.toFloat())
            if (zoom) s = ((room - gaps * g) / sum).coerceIn(SMALLEST, 1f)
        }
        return FitWindow(from, from + z.size, z, more, g, s)
    }

    /** The stop a whole screen further: the first tile that isn't in view comes to the top. */
    fun next(w: List<FitWindow>, at: Int): Int {
        if (at >= w.lastIndex) return w.lastIndex
        if (w[at + 1].from == w[at].from) return at + 1                          // still inside a tile higher than the screen
        val i = (at + 1..w.lastIndex).firstOrNull { w[it].from >= w[at].to } ?: return w.lastIndex
        // What stands before a full one may only be on the stop just before it: nothing is jumped over.
        return if (w[i].full && i - 1 > at && w[i - 1].to > w[at].to) i - 1 else i
    }

    /** The stop a whole screen back: the one a long swipe came from, or, where that would leave some of these tiles standing, the furthest one that ends where this one begins. */
    fun back(w: List<FitWindow>, at: Int): Int {
        if (at <= 0) return 0
        val way = screens(w); val n = way.indexOf(at); if (n > 0 && w[way[n - 1]].to <= w[at].from) return way[n - 1]
        if (w[at - 1].from == w[at].from) return at - 1
        return (0 until at).firstOrNull { w[it].to >= w[at].from && (it == at - 1 || w[it + 1].from != w[it].from || w[it].from != w[at - 1].from) } ?: (at - 1)
    }

    /** The stops long swipes make, from the top. */
    fun screens(w: List<FitWindow>): List<Int> { val out = arrayListOf(0); if (w.isEmpty()) return emptyList(); while (out.last() < w.lastIndex) out.add(next(w, out.last())); return out }

    /**
     * Where a swipe ends. [path]: how far each stop is from the top, in any unit; [start]: the stop it began at; [at]: where the finger let go; [carry]: how much further its speed would take
     * it; [screen]: the height of the screen. About half a screen or more is a long swipe and goes one screen, never further. Less goes to the nearest tile, and always at least one, unless it
     * was hardly a movement. In a [ring] a swipe on from the last stop ends at the number after it, and one back from the first at -1: the other end of Home.
     */
    fun land(w: List<FitWindow>, path: FloatArray, start: Int, at: Float, carry: Float, screen: Float, ring: Boolean = false): Int {
        val go = at + carry - path[start]; val on = go > 0
        if (ring && go != 0f && start == (if (on) w.lastIndex else 0)) return if (abs(go) < screen * 0.06f) start else if (on) w.size else -1
        val end = if (on) next(w, start) else back(w, start)
        if (go == 0f || end == start) return start
        val one = if (on) start + 1 else start - 1
        if (abs(go) < minOf(abs(path[one] - path[start]) * 0.3f, screen * 0.06f)) return start
        if (abs(go) >= screen * LONG) return end
        var best = one; for (i in if (on) one..end else end..one) if (abs(path[i] - path[start] - go) < abs(path[best] - path[start] - go)) best = i
        return best
    }
    const val LONG = 0.48f

    /** Whether Home can go round (Full screen, user, 27 Dec 2026: "when a user reaches the last tile, the next swipe is the first tile"): nothing may stand at both ends, as it can't be in two places. */
    fun rings(w: List<FitWindow>) = w.size > 1 && w.first().to <= w.last().from
    /** Between the last stop and the first: how much of the way [s] is, from 0 at the last to 1 at the first; -1 anywhere else. Beyond [last] the count goes on, before the first it's below 0. */
    fun seam(s: Float, last: Int): Float = if (s > last) s - last else if (s < 0f) s + 1f else -1f

    /** How far beyond the end the stack gives, [pulled] so far with [limit] as the most: the further, the harder. */
    fun rubber(pulled: Float, limit: Float): Float = if (limit <= 0f) 0f else limit * (1 - 1 / (abs(pulled) / limit * 0.55f + 1)) * if (pulled < 0) -1 else 1
}
