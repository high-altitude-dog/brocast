package org.beachsync.proto

import java.util.PriorityQueue
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * The cable globe of "Internet time" (user, 31 Dec 2026): the sea cables on the public map, and the shortest way along them from this phone to each clock it asks. Nobody outside the networks can see
 * the real route, so every way is a guess and the screen says so. The data is in assets/cables/ (CC BY-SA: assets/licenses/cables-CC-BY-SA.txt), made by tools/cables.py. Plain Kotlin, tested in simtest; ui/CableGlobe.kt draws.
 * A line is a FloatArray of points on a ball of radius 1, x, y and z in turn.
 */
object CablePlan {
    /** [type]: p a clock's city, c a city, l where a cable lands, j a junction. */
    class Node(val lat: Double, val lon: Double, val type: Char)
    /** [kind]: m a sea cable from the map, e a sea cable guessed, l over land, guessed. */
    class Edge(val a: Int, val b: Int, val km: Double, val kind: Char, val via: List<Pair<Double, Double>>)
    /** [km]: as published, 0 when that isn't known; [mapped]: how much of it is on the map. */
    class Cable(val name: String, val km: Int, val mapped: Int, val year: String, val owner: String, val lands: List<String>) { val lines = ArrayList<FloatArray>() }
    /** [net]: every mapped cable, those without a name too. */
    class World(val nodes: List<Node>, val edges: List<Edge>, val cables: List<Cable>, val net: List<FloatArray>)
    class Fact(val lat: Double, val lon: Double, val place: String, val text: String, val source: String)
    /** A stretch of a route, from [d0] to [d1] km from the phone. The same [id] is the same stretch, whichever clock it leads to. */
    class Leg(val id: Long, val kind: Char, val d0: Double, val d1: Double, val line: FloatArray)
    class Route(val km: Double, val legs: List<Leg>)

    /** Light in glass, there and back: a millisecond for every 102 km. */
    private const val KM_PER_MS = 204.0
    private const val RAD = PI / 180

    fun point(lat: Double, lon: Double): FloatArray = floatArrayOf((cos(lat * RAD) * cos(lon * RAD)).toFloat(), (cos(lat * RAD) * sin(lon * RAD)).toFloat(), sin(lat * RAD).toFloat())

    /** Points along the shortest way over the ball, no more than [step] degrees apart. */
    fun line(at: List<Pair<Double, Double>>, step: Double = 3.0): FloatArray {
        val out = ArrayList<Float>(at.size * 6); val p = at.map { point(it.first, it.second) }; for (c in p[0]) out.add(c)
        for (i in 1 until p.size) {
            val u = p[i - 1]; val v = p[i]; val w = acos((u[0] * v[0] + u[1] * v[1] + u[2] * v[2]).toDouble().coerceIn(-1.0, 1.0))
            if (w < 1e-6) continue
            val n = ceil(w / RAD / step).toInt().coerceAtLeast(1)
            for (k in 1..n) { val a = sin((1 - k.toDouble() / n) * w) / sin(w); val b = sin(k.toDouble() / n * w) / sin(w); for (c in 0..2) out.add((a * u[c] + b * v[c]).toFloat()) }
        }
        return out.toFloatArray()
    }

    /** "lat,lon" in tenths of a degree, the first as it is and each later one as the step from the one before. */
    private fun unpack(s: String): List<Pair<Double, Double>> { var a = 0; var b = 0; return s.trim().split(' ').map { t -> val (x, y) = t.split(','); a += x.toInt(); b += y.toInt(); a / 10.0 to b / 10.0 } }
    private fun rows(s: String) = s.lineSequence().filter { it.isNotBlank() && it[0] != '#' }

    fun read(graph: String, lines: String, named: String): World {
        val nodes = ArrayList<Node>(); val edges = ArrayList<Edge>()
        for (r in rows(graph)) {
            val f = r.split(' ')
            if (f[0] == "N") nodes.add(Node(f[1].toDouble(), f[2].toDouble(), f[3][0]))
            else if (f[0] == "E") edges.add(Edge(f[1].toInt(), f[2].toInt(), f[3].toDouble(), f[4][0], f.getOrNull(5)?.takeIf { it.isNotBlank() }?.split(';')?.map { p -> p.split(',').let { it[0].toDouble() to it[1].toDouble() } }.orEmpty()))
        }
        val cables = rows(named).map { r -> val f = r.split('\t'); Cable(f[1], f.getOrNull(2)?.toIntOrNull() ?: 0, f.getOrNull(3)?.toIntOrNull() ?: 0, f.getOrNull(4).orEmpty(), f.getOrNull(5).orEmpty(), f.getOrNull(6).orEmpty().split(';').filter { it.isNotBlank() }) }.toList()
        val net = rows(lines).map { r -> val i = r.substringBefore('|').toInt(); line(unpack(r.substringAfter('|'))).also { cables.getOrNull(i)?.lines?.add(it) } }.toList()
        return World(nodes, edges, cables, net)
    }
    fun facts(s: String): List<Fact> = rows(s).map { r -> val f = r.split('\t'); Fact(f[0].toDouble(), f[1].toDouble(), f[2], f[3], f[4]) }.toList()

    private val AFRICA = listOf(37.6 to 9.8, 33.0 to 12.0, 32.0 to 20.0, 31.6 to 32.4, 29.9 to 32.6, 27.0 to 34.0, 22.0 to 37.0, 15.0 to 40.0, 12.6 to 43.3, 12.0 to 51.5, -35.0 to 52.0, -36.0 to 15.0, 4.0 to -20.0, 21.0 to -20.0, 35.9 to -6.5, 36.0 to -2.0, 37.3 to 8.0)
    /** The land mass a place is on: a phone joins the cables on its own. */
    private fun land(la: Double, lo: Double): String {
        if (lo < -30) return if (la < 12.6 && lo > -77.4 || la < 7) "SA" else "NA"
        if (la < -10.5 && lo > 110 || la < 0 && lo > 141 || lo > 165 && la < 20) return "OC"
        var inside = false
        AFRICA.forEachIndexed { i, (y1, x1) -> val (y2, x2) = AFRICA[(i + 1) % AFRICA.size]; if ((y1 > la) != (y2 > la) && lo < x1 + (x2 - x1) * (la - y1) / (y2 - y1)) inside = !inside }
        return if (inside) (if (la > 18) "NAF" else "AF") else "EA"
    }

    private class Step(val node: Int, val km: Double, /** km over land since the last sea. */ val dry: Double, val from: Step?, val edge: Edge?)
    private const val DRY = 6000.0
    /** A clock further than this from every city on the map, as one somebody added may be, gets no route. */
    private const val FAR = 150.0

    /** The shortest way from [here] to each of [clocks], with never more than [DRY] km of land in one go; null where there's none to believe. Takes a moment: not on the main thread. */
    fun routes(w: World, here: Pair<Double, Double>, clocks: List<Pair<Double, Double>>): List<Route?> {
        fun km(n: Int) = JumboPlan.km(here.first, here.second, w.nodes[n].lat, w.nodes[n].lon)
        val near = Array(w.nodes.size) { ArrayList<Edge>(4) }; for (e in w.edges) { near[e.a].add(e); near[e.b].add(e) }
        val seen = Array(w.nodes.size) { ArrayList<Step>(2) }; val best = arrayOfNulls<Step>(w.nodes.size); val queue = PriorityQueue<Step>(compareBy { it.km })
        fun push(s: Step) { if (s.dry > DRY || seen[s.node].any { it.km <= s.km && it.dry <= s.dry }) return; seen[s.node].add(s); queue.add(s) }
        val mine = land(here.first, here.second)
        w.nodes.indices.filter { w.nodes[it].type != 'j' && land(w.nodes[it].lat, w.nodes[it].lon) == mine }.sortedBy(::km).take(3).forEach { val d = km(it) * 1.2; push(Step(it, d, d, null, null)) }
        while (true) {
            val s = queue.poll() ?: break; if (best[s.node] == null) best[s.node] = s
            for (e in near[s.node]) push(Step(if (e.a == s.node) e.b else e.a, s.km + e.km, if (e.kind == 'l') s.dry + e.km else if (e.km >= 100) 0.0 else s.dry, s, e))
        }
        val cities = w.nodes.indices.filter { w.nodes[it].type == 'p' }; val made = HashMap<Step, Leg>()   // by the step itself: the same two places can be reached after different distances
        return clocks.map { (la, lo) ->
            val end = cities.minByOrNull { JumboPlan.km(la, lo, w.nodes[it].lat, w.nodes[it].lon) }?.takeIf { JumboPlan.km(la, lo, w.nodes[it].lat, w.nodes[it].lon) < FAR }
            val last = end?.let { best[it] } ?: return@map null
            val legs = ArrayList<Leg>(); var s: Step? = last
            while (s != null) {
                val at = s; val from = at.from; val to = w.nodes[at.node]; val a = from?.let { w.nodes[it.node] }; val e = at.edge
                legs.add(0, made.getOrPut(at) {
                    val via = e?.let { if (it.a == from!!.node) it.via else it.via.asReversed() }.orEmpty()
                    Leg(made.size.toLong(), e?.kind ?: 'l', from?.km ?: 0.0, at.km, line(listOf(a?.let { it.lat to it.lon } ?: here) + via + (to.lat to to.lon)))
                })
                s = from
            }
            Route(last.km, legs)
        }
    }

    /** The part of a leg between two distances from the phone, or null when none of it is. */
    fun part(leg: Leg, from: Double, to: Double): FloatArray? {
        if (to <= leg.d0 || from >= leg.d1 || leg.d1 <= leg.d0) return null
        val n = leg.line.size / 3 - 1; if (n < 1) return null
        val a = ((from - leg.d0) / (leg.d1 - leg.d0)).coerceIn(0.0, 1.0) * n; val b = ((to - leg.d0) / (leg.d1 - leg.d0)).coerceIn(0.0, 1.0) * n
        val i0 = a.toInt() + 1; val i1 = ceil(b).toInt() - 1; val inner = (i1 - i0 + 1).coerceAtLeast(0); val out = FloatArray(3 * (inner + 2))
        fun put(at: Int, t: Double) { val i = t.toInt().coerceAtMost(n - 1); val f = (t - i).toFloat(); for (c in 0..2) out[3 * at + c] = leg.line[3 * i + c] + (leg.line[3 * i + 3 + c] - leg.line[3 * i + c]) * f }
        put(0, a); for (k in 0 until inner) for (c in 0..2) out[3 * (k + 1) + c] = leg.line[3 * (i0 + k) + c]; put(inner + 1, b)
        return out
    }

    /** How far the light has come, 0 to 1 and back to 0, [s] seconds after it was asked for; null in the pause before it goes again. */
    fun thereAndBack(s: Double, rttNs: Long, slower: Int): Double? { val long = rttNs / 1e9 * slower; val f = (s % (long + 0.8)) / long; return if (f > 1 || f < 0) null else if (f < 0.5) 2 * f else 2 - 2 * f }

    private fun tens(km: Double) = "%,d km".format(java.util.Locale.ROOT, (km / 10).roundToInt() * 10)

    /** What a clock's card says: how far, and how quick an answer could be at best. [rttNs] below 0: no answer. */
    fun clock(route: Route?, rttNs: Long): String {
        if (route == null) return if (rttNs > 0) "The answer took ${(rttNs / 1e6).roundToInt()} ms. We know no cable route to this clock, so none is drawn." else "No answer this time, and we know no cable route to this clock."
        val least = 2 * route.km / KM_PER_MS; val far = "About ${tens(route.km)} of cable from you, by our guess. Light needs at least ${least.roundToInt().coerceAtLeast(1)} ms there and back."
        if (rttNs <= 0) return "$far No answer this time."
        val took = rttNs / 1e6
        return "$far The answer took ${took.roundToInt()} ms" + if (took < least) ", so the real route must be shorter than our guess." else if (least < 1) "." else ": %.1f times that.".format(java.util.Locale.ROOT, took / least)
    }
    const val LIGHT = "The white light is your phone’s question going out and the clock’s answer coming back, 20 times slower than real. The quicker the trip, the more exact the time."

    fun cable(c: Cable): String {
        val long = if (c.km > 0) c.km else c.mapped; val ms = long / KM_PER_MS
        return listOfNotNull(
            if (c.km > 0) "%,d km long.".format(java.util.Locale.ROOT, c.km) else if (c.mapped > 0) "About ${tens(c.mapped.toDouble())} long, as it's drawn." else null,
            if (c.year.isNotBlank()) "Opened in ${c.year}." else null,
            if (long > 0) "Light runs through it in ${if (ms < 1) "under 1" else "about ${ms.roundToInt()}"} ms." else null,
            if (c.lands.isNotEmpty()) "Comes ashore near ${c.lands.take(3).joinToString("; ")}${if (c.lands.size > 3) "; and more" else ""}." else null,
            if (c.owner.isNotBlank()) "Owner: ${c.owner}." else null,
        ).joinToString(" ")
    }
}
