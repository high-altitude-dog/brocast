package org.beachsync.proto

/*
 * Designs for an event's pictures (user, 1 Jan 2027): what one is, those that come with Brocast, which one an event uses for its posts, stories, posters and stickers, what was posted where and when,
 * and where every word of a picture stands. Plain Kotlin, tested in simtest; DesignStore.kt keeps them, ui/DesignDraw.kt draws them, ui/DesignPages.kt shows them.
 */

/** What a picture is for. The names are stored. */
enum class DesignKind(val label: String, val many: String) { POST("Post", "posts"), STORY("Story", "stories"), POSTER("Poster", "posters"), STICKER("Sticker", "stickers") }

/** Where the words stand. The names are stored. */
enum class DesignLayout(val label: String) { TOP("Words on top"), LOW("Words below"), DATE("Big date"), TICKET("Ticket"), FRAME("Frame") }

/** What's behind them. The names are stored. */
enum class DesignGround(val label: String) { PHOTO("Photo"), COLOUR("Colour"), RINGS("Rings"), DARK("Dark"), PAPER("White") }

/** What can be left out; the name always stays. The order is stored. */
enum class DesignPart(val label: String) { WHEN("Date and place"), BRING("What to bring"), FIND("How to find it"), CODE("Code to scan") }

/** [id]: a word for one that comes with Brocast, "u" and a number for the listener's own. [colour]: null for the station's. [x], [y]: the point of the photo that's in the middle, [zoom] how close. [size]: of the name, 0 to 2. [line]: words of their own. */
data class Design(val id: String, val name: String, val layout: DesignLayout, val ground: DesignGround, val parts: Set<DesignPart>, val colour: Int? = null, val x: Float = .5f, val y: Float = .5f, val zoom: Float = 1f, val size: Int = 1, val line: String = "") {
    val own get() = id.startsWith("u")
}

/** One post that's out. [kind] and [design] null: a site's form, without a picture. */
data class Posted(val event: Long, val app: ShareApp, val kind: DesignKind?, val design: String?, val ms: Long)

/** What a picture is drawn on, in its own units: 1080 across. [top], [foot], [side]: clear of words. */
class DesignSheet(val kind: DesignKind, val h: Float, val top: Float, val foot: Float, val side: Float, val round: Boolean = false) { val w = 1080f }

/** The day in three words: "Saturday", "2", "January". */
class DayParts(val week: String, val day: String, val month: String)

/** One thing to draw, in order. Colours have their strength in the top byte. */
sealed class DesignPiece {
    /** The ground itself: the photo, or rings of [rings] on [under]. */
    class Picture(val foot: Float, val photo: Boolean, val under: Int, val rings: Int?) : DesignPiece()
    class Shade(val stops: List<Pair<Float, Float>>) : DesignPiece()
    class Fill(val l: Float, val t: Float, val r: Float, val b: Float, val colour: Int) : DesignPiece()
    class Spot(val x: Float, val y: Float, val r: Float, val colour: Int) : DesignPiece()
    class Dashes(val l: Float, val r: Float, val y: Float, val colour: Int) : DesignPiece()
    class Border(val inset: Float, val top: Float, val foot: Float, val colour: Int) : DesignPiece()
    class Words(val text: String, val x: Float, val y: Float, val size: Float, val weight: Int, val colour: Int, val wide: Float) : DesignPiece()
    class Code(val x: Float, val y: Float, val side: Float) : DesignPiece()
}

enum class Paper(val label: String, val w: Float, val h: Float) { A4("A4", 210f, 297f), LETTER("Letter", 215.9f, 279.4f), A3("A3", 297f, 420f) }

object DesignPlan {
    const val NAME_MAX = 30
    const val LINE_MAX = 80
    const val OWN_MAX = 30
    const val LOG_MAX = 1000
    const val DARK = 0xFF0A0C0F.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    private val ALL = DesignPart.entries.toSet()
    private val USUAL = ALL - DesignPart.CODE

    /** Those that come with Brocast. Never rename an id: it's stored. */
    val READY = listOf(
        Design("PHOTO", "Photo", DesignLayout.TOP, DesignGround.PHOTO, USUAL),
        Design("LOW", "Photo, words below", DesignLayout.LOW, DesignGround.PHOTO, USUAL),
        Design("TICKET", "Ticket", DesignLayout.TICKET, DesignGround.PHOTO, ALL),
        Design("DATE", "Big date", DesignLayout.DATE, DesignGround.COLOUR, USUAL),
        Design("COLOUR", "Colour", DesignLayout.TOP, DesignGround.COLOUR, USUAL),
        Design("RINGS", "Rings", DesignLayout.TOP, DesignGround.RINGS, USUAL),
        Design("FRAME", "Frame", DesignLayout.FRAME, DesignGround.DARK, USUAL),
        Design("PAPER", "White paper", DesignLayout.DATE, DesignGround.PAPER, ALL),
        Design("BADGE", "Badge", DesignLayout.FRAME, DesignGround.COLOUR, setOf(DesignPart.WHEN, DesignPart.CODE)),
    )
    /** Without a photo, the two that are all photo would only be Rings again. */
    fun ready(photo: Boolean) = if (photo) READY else READY.filter { it.ground != DesignGround.PHOTO || it.layout == DesignLayout.TICKET }

    /** White paper for the printer, a badge to stick on things, and for a screen the photo if there's one. */
    fun usual(kind: DesignKind, photo: Boolean) = when (kind) { DesignKind.POSTER -> "PAPER"; DesignKind.STICKER -> "BADGE"; else -> if (photo) "PHOTO" else "RINGS" }
    fun find(id: String?, own: List<Design>) = own.firstOrNull { it.id == id } ?: READY.firstOrNull { it.id == id }
    /** The one in use; one that was deleted gives way to the usual one. */
    fun inUse(picked: String?, kind: DesignKind, own: List<Design>, photo: Boolean): Design = find(picked, own)?.takeIf { it.own || it in ready(photo) } ?: find(usual(kind, photo), own)!!

    /** A new one of the listener's own, from [d], with a name that isn't taken. */
    fun copy(d: Design, own: List<Design>, nowMs: Long): Design {
        val n = maxOf(nowMs, (own.mapNotNull { it.id.drop(1).toLongOrNull() }.maxOrNull() ?: 0L) + 1)
        val taken = own.map { it.name }.toSet(); val base = "My ${d.name.removePrefix("My ").replaceFirstChar { it.lowercase() }}".let { EventPlan.typed(it, NAME_MAX - 3) }
        return d.copy(id = "u$n", name = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { it !in taken })
    }
    fun put(own: List<Design>, d: Design) = if (own.any { it.id == d.id }) own.map { if (it.id == d.id) d else it } else listOf(d) + own

    // -- The photo in it --

    /** What's shown of a photo [w] by [h], for a picture so many times as wide as it's high: left, top, width, height. */
    fun crop(w: Int, h: Int, shape: Float, d: Design): FloatArray {
        val cw = minOf(w.toFloat(), h * shape) / d.zoom.coerceIn(1f, 4f); val ch = cw / shape
        return floatArrayOf((d.x * w - cw / 2).coerceIn(0f, (w - cw).coerceAtLeast(0f)), (d.y * h - ch / 2).coerceIn(0f, (h - ch).coerceAtLeast(0f)), cw, ch)
    }
    /** After a finger moved the photo by [dx], [dy], as parts of the picture's width and height, and two drew it [by] times as close. It stops at the photo's edges, so the way back begins at once. */
    fun moved(d: Design, dx: Float, dy: Float, by: Float, w: Int, h: Int, shape: Float): Design {
        val z = d.copy(zoom = (d.zoom * by).coerceIn(1f, 4f)); val r = crop(w, h, shape, z)
        fun stop(at: Float, half: Float) = at.coerceAtLeast(half).coerceAtMost(1 - half).coerceIn(0f, 1f)
        return z.copy(x = stop((r[0] + r[2] / 2 - dx * r[2]) / w, r[2] / 2 / w), y = stop((r[1] + r[3] / 2 - dy * r[3]) / h, r[3] / 2 / h))
    }

    // -- Where everything stands --

    fun sheet(kind: DesignKind, paper: Paper = Paper.A4, round: Boolean = false) = when (kind) {
        DesignKind.POST -> DesignSheet(kind, 1350f, 57f, 50f, 50f)
        // A story's edges are under the other app's own buttons.
        DesignKind.STORY -> DesignSheet(kind, 1920f, PosterShape.STORY.top.toFloat(), PosterShape.STORY.foot.toFloat(), 66f)
        DesignKind.POSTER -> DesignSheet(kind, 1080f * paper.h / paper.w, 76f, 76f, 76f)
        DesignKind.STICKER -> if (round) DesignSheet(kind, 1080f, 165f, 165f, 205f, true) else DesignSheet(kind, 1080f, 84f, 84f, 84f)
    }
    fun groundOf(d: Design, photo: Boolean) = if (d.ground == DesignGround.PHOTO && !photo) DesignGround.RINGS else d.ground
    /** Whether its colour shows at all. */
    fun coloured(d: Design) = d.layout == DesignLayout.TICKET || d.ground == DesignGround.COLOUR || d.ground == DesignGround.RINGS || d.layout == DesignLayout.FRAME && d.ground != DesignGround.PAPER
    /** A sticker has room for less. */
    fun partsOn(d: Design, on: DesignSheet): Set<DesignPart> = if (on.kind != DesignKind.STICKER) d.parts else (d.parts - DesignPart.BRING).let { if (DesignPart.CODE in it) it - DesignPart.FIND else it }

    private class Line(val text: String, val size: Float, val weight: Int, val lead: Float)
    private fun List<Line>.high() = sumOf { (it.size * it.lead).toDouble() }.toFloat()

    /** Everything to draw, in order. [tint]: the station's colour. [photo]: there's one. [measure]: how wide a text is at a size and a weight. */
    fun lay(p: Poster, day: DayParts, d: Design, on: DesignSheet, tint: Int, photo: Boolean, measure: (String, Float, Int) -> Float): List<DesignPiece> {
        val out = ArrayList<DesignPiece>(); val ground = groundOf(d, photo); val parts = partsOn(d, on); val accent = (d.colour ?: tint) or 0xFF000000.toInt(); val w = on.w; val h = on.h
        val under = when (ground) { DesignGround.COLOUR -> accent; DesignGround.PAPER -> WHITE; else -> DARK }
        val rings = when (ground) { DesignGround.COLOUR -> if (d.layout == DesignLayout.FRAME) null else DARK; DesignGround.RINGS -> accent; else -> null }
        val ticket = d.layout == DesignLayout.TICKET; val frame = d.layout == DesignLayout.FRAME
        val panel = if (ground == DesignGround.COLOUR) DARK else accent
        val ink = if (ticket) (if (panel == DARK) WHITE else DARK) else if (ground == DesignGround.COLOUR || ground == DesignGround.PAPER) DARK else WHITE
        val plate = if (ticket || rings == null) null else under
        val room = w - 2 * on.side; val story = on.kind == DesignKind.STORY; val z = if (story) 66f else if (on.kind == DesignKind.STICKER) 58f else 52f; val fz = if (story) 56f else 45f
        val big = (if (story) 188f else if (on.kind == DesignKind.STICKER) 130f else 146f) * listOf(.68f, 1f, 1.34f)[d.size.coerceIn(0, 2)]

        fun lines(t: String, size: Float, wide: Float, max: Int, weight: Int = 500, lead: Float = 1.32f) = if (t.isBlank()) emptyList() else PosterPlan.wrap(t, wide, max) { measure(it, size, weight) }.first.map { Line(it, size, weight, lead) }
        fun one(t: String, size: Float, least: Float, wide: Float, weight: Int = 500, lead: Float = 1.32f) = Line(t, PosterPlan.shrink(size, least, wide) { measure(t, it, weight) }, weight, lead)
        /** The name and what belongs to it, no higher than [high]. */
        fun body(high: Float, date: Boolean, scale: Float = 1f): List<Line> {
            val rest = ArrayList<Line>()
            if (DesignPart.WHEN in parts) { if (date) rest.add(one("${p.day}, ${p.hour}", z, 26f, room, 600)); rest.addAll(lines(p.place, z, room, 2)) }
            // Where it's too much, their own line goes first, and then the place is cut to one line: the name has to stay.
            val own = lines(d.line, z * .84f, room, 2, 400); if (rest.high() + own.high() + 130f <= high) rest.addAll(own)
            if (DesignPart.WHEN in parts && rest.high() + 100f > high) { while (rest.size > (if (date) 1 else 0)) rest.removeAt(rest.lastIndex); val place = lines(p.place, z * .8f, room, 1); if (rest.high() + place.high() + 62f <= high) rest.addAll(place) }
            val sizes = generateSequence(big * scale) { it - 5f }.takeWhile { it > 52f }.toList() + listOf(52f, 44f)
            val name = PosterPlan.fit(PosterPlan.big(p), room, high - rest.high() - 10f, 1f, 3, sizes) { t, s -> measure(t, s, 600) }
            return name.lines.map { Line(it, name.size, 600, 1f) } + rest
        }

        // The foot: how to come in, and the code at its right, or under it where all is in the middle.
        val code = DesignPart.CODE in parts; val card = if (!code) 0f else if (on.kind == DesignKind.STICKER) 380f else if (frame) 390f else 300f
        val beside = if (code && !frame) card + 34f else 0f
        val foot = listOfNotNull(if (DesignPart.BRING in parts) SharePlan.bring(p) else null, if (DesignPart.FIND in parts) SharePlan.find(p) else null).flatMap { lines(it, fz, room - beside, 3) }
        val footHigh = if (frame) foot.high() + (if (code) card + (if (foot.isEmpty()) 0f else 24f) else 0f) else maxOf(foot.high(), card)
        val gap = if (footHigh > 0f) 44f else 0f; val low = h - on.foot

        fun put(l: List<Line>, from: Float): Float { var y = from
            for (i in l) { val wide = measure(i.text, i.size, i.weight); val x = if (frame) (w - wide) / 2 else on.side - if (i.size > 90f) i.size * .04f else 0f
                out.add(DesignPiece.Words(i.text, x, y + i.size * (if (i.lead <= 1f) .8f else .98f), i.size, i.weight, ink, wide)); y += i.size * i.lead }
            return y }
        fun putFoot(top: Float) {
            if (frame) { val y = put(foot, top); if (code) out.add(DesignPiece.Code((w - card) / 2, y + if (foot.isEmpty()) 0f else 24f, card)) }
            else { put(foot, low - foot.high()); if (code) out.add(DesignPiece.Code(w - on.side - card, low - card, card)) }
        }
        val most = low - on.top - footHigh - gap
        when (d.layout) {
            DesignLayout.TICKET -> {
                val l = body(minOf(most, h * .46f), true); val pad = 46f; val tear = low - footHigh - gap / 2; val top = tear - gap / 2 - l.high() - pad * .5f
                val edge = (top - pad * .5f).coerceAtLeast(0f)
                out.add(DesignPiece.Picture(edge + 2f, ground == DesignGround.PHOTO, under, rings)); out.add(DesignPiece.Fill(0f, edge, w, h, panel))
                put(l, top)
                if (footHigh > 0f) { out.add(DesignPiece.Dashes(54f, w - 54f, tear, (ink and 0xFFFFFF) or (0x80 shl 24))); val hole = if (panel == DARK) accent else DARK; out.add(DesignPiece.Spot(0f, tear, 30f, hole)); out.add(DesignPiece.Spot(w, tear, 30f, hole)) }
                putFoot(0f)
            }
            DesignLayout.FRAME -> {
                out.add(DesignPiece.Picture(h, ground == DesignGround.PHOTO, under, rings)); if (ground == DesignGround.PHOTO) out.add(DesignPiece.Shade(listOf(0f to .62f, 1f to .62f)))
                out.add(DesignPiece.Border(if (on.round) 46f else 34f, if (story) 150f else 34f, if (story) 170f else 34f, if (ink == WHITE) accent else DARK))
                val l = body(most, true, 1.35f); val top = on.top + (most - l.high()) / 2
                val y = put(l, top); putFoot(y + gap)
            }
            DesignLayout.LOW -> {
                val l = body(most, true); val top = low - footHigh - gap - l.high()
                out.add(DesignPiece.Picture(h, ground == DesignGround.PHOTO, under, rings))
                if (ground == DesignGround.PHOTO) { val a = (top / h - .02f).coerceAtLeast(0f); out.add(DesignPiece.Shade(listOf(0f to if (a < .16f) .62f else 0f, (a - .16f).coerceAtLeast(0f) to if (a < .16f) .62f else 0f, a to .62f, 1f to .8f))) }
                put(l, top); putFoot(0f)
            }
            else -> {
                val date = d.layout == DesignLayout.DATE && DesignPart.WHEN in parts
                // The day as large as a third of it, and the name under it.
                val head = if (!date) emptyList() else { val n = minOf(h * .30f, 460f, most * .36f); listOf(one(day.week, z * 1.1f, 26f, room, 600, 1.1f), one(day.day, n, 90f, room, 600, .86f), one("${day.month}, ${p.hour}", z * 1.1f, 26f, room, 600, 1.7f)) }
                val l = body(most - head.high(), !date, if (date) .72f else 1f); val end = on.top + head.high() + l.high(); val from = low - footHigh
                out.add(DesignPiece.Picture(h, ground == DesignGround.PHOTO, under, rings))
                if (ground == DesignGround.PHOTO) out.add(DesignPiece.Shade(if (footHigh > 0f) SharePlan.shade((end / h).coerceAtMost(1f), (from / h).coerceAtLeast((end / h).coerceAtMost(1f))) else listOf(0f to .74f, (end / h).coerceAtMost(.84f) to .62f, (end / h + .16f).coerceAtMost(1f) to 0f, 1f to 0f)))
                val y = put(head, on.top); put(l, y); putFoot(0f)
            }
        }
        // Each line on a piece of the ground, so that no ring runs through it; all of them under all of the words.
        if (plate != null) { val at = out.indexOfFirst { it is DesignPiece.Words }; out.addAll(at, out.filterIsInstance<DesignPiece.Words>().map { DesignPiece.Fill(it.x - 8f, it.y - it.size * .84f, it.x + it.wide + 18f, it.y + it.size * .3f, plate) }) }
        return out
    }

    // -- Paper --

    /** In how many across and down stickers [size] mm wide fit, and where the first one stands. Printers leave about 6 mm at each edge. */
    class Grid(val across: Int, val down: Int, val x: Float, val y: Float, val step: Float) { val count get() = across * down }
    fun grid(paper: Paper, size: Float, gap: Float = 4f, edge: Float = 7f): Grid {
        fun n(l: Float) = ((l - 2 * edge + gap) / (size + gap)).toInt().coerceAtLeast(1)
        val a = n(paper.w); val d = n(paper.h); val step = size + gap
        return Grid(a, d, (paper.w - a * step + gap) / 2, (paper.h - d * step + gap) / 2, step)
    }
    val STICKERS = listOf(50f, 70f, 95f)
    /** What the printers there hold. */
    fun paperIn(country: String) = if (country.uppercase() in setOf("US", "CA", "MX", "PH", "CL", "CO", "VE")) Paper.LETTER else Paper.A4

    // -- What was posted --

    fun postsOf(log: List<Posted>, event: Long, app: ShareApp) = log.filter { it.event == event && it.app == app }
    fun timesWord(n: Int) = if (n == 1) "Posted" else "Posted $n times"
    /** "Posted 2 times. Last on Sat 2 Jan, 18:05, with Ticket." */
    fun history(l: List<Posted>, own: List<Design>, day: (Long) -> String): String {
        val last = l.maxByOrNull { it.ms } ?: return ""
        return "${timesWord(l.size)}. " + (if (l.size == 1) "On " else "Last on ") + day(last.ms) + (find(last.design, own)?.let { ", with “${it.name}”" } ?: "") + "."
    }
    /** The last of them wasn't out after all. */
    fun undo(log: List<Posted>, event: Long, app: ShareApp): List<Posted> { val i = log.indexOfLast { it.event == event && it.app == app }; return if (i < 0) log else log.filterIndexed { k, _ -> k != i } }

    // -- Kept as text: a line each, with tabs between --

    fun write(all: List<Design>) = all.joinToString("") { d -> listOf(d.id, EventPlan.out(d.name), d.layout.name, d.ground.name, d.parts.sumOf { 1 shl it.ordinal }.toString(), d.colour?.let { "%06X".format(java.util.Locale.ROOT, it and 0xFFFFFF) } ?: "-", "${d.x}", "${d.y}", "${d.zoom}", "${d.size}", EventPlan.out(d.line)).joinToString("\t") + "\n" }
    fun read(text: String?): List<Design> = text.orEmpty().split('\n').mapNotNull { line ->
        val p = line.split('\t'); if (p.size != 11 || !OWN.matches(p[0])) return@mapNotNull null
        val bits = p[4].toIntOrNull()?.takeIf { it in 0 until (1 shl DesignPart.entries.size) } ?: return@mapNotNull null
        fun part(t: String, r: ClosedFloatingPointRange<Float>) = t.toFloatOrNull()?.takeIf { it in r }
        Design(p[0], EventPlan.back(p[1]) ?: return@mapNotNull null, DesignLayout.entries.firstOrNull { it.name == p[2] } ?: return@mapNotNull null, DesignGround.entries.firstOrNull { it.name == p[3] } ?: return@mapNotNull null,
            DesignPart.entries.filter { bits shr it.ordinal and 1 == 1 }.toSet(), if (p[5] == "-") null else p[5].takeIf { it.length == 6 }?.toIntOrNull(16) ?: return@mapNotNull null,
            part(p[6], 0f..1f) ?: return@mapNotNull null, part(p[7], 0f..1f) ?: return@mapNotNull null, part(p[8], 1f..4f) ?: return@mapNotNull null, p[9].toIntOrNull()?.takeIf { it in 0..2 } ?: return@mapNotNull null, EventPlan.back(p[10]) ?: return@mapNotNull null)
    }.distinctBy { it.id }
    private val OWN = Regex("u[1-9]\\d{0,17}"); private val ID = Regex("u[1-9]\\d{0,17}|[A-Z]{1,20}")

    fun writePosts(picks: Map<Pair<Long, DesignKind>, String>, log: List<Posted>) =
        picks.entries.joinToString("") { (k, v) -> "pick\t${k.first}\t${k.second.name}\t$v\n" } + log.takeLast(LOG_MAX).joinToString("") { "post\t${it.event}\t${it.app.name}\t${it.kind?.name ?: "-"}\t${it.design ?: "-"}\t${it.ms}\n" }
    fun readPosts(text: String?): Pair<Map<Pair<Long, DesignKind>, String>, List<Posted>> {
        val picks = LinkedHashMap<Pair<Long, DesignKind>, String>(); val log = ArrayList<Posted>()
        for (line in text.orEmpty().split('\n')) { val p = line.split('\t'); val id = p.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0 } ?: continue
            if (p[0] == "pick" && p.size == 4 && ID.matches(p[3])) picks[id to (DesignKind.entries.firstOrNull { it.name == p[2] } ?: continue)] = p[3]
            if (p[0] == "post" && p.size == 6 && (p[4] == "-" || ID.matches(p[4]))) log.add(Posted(id, ShareApp.entries.firstOrNull { it.name == p[2] } ?: continue, if (p[3] == "-") null else DesignKind.entries.firstOrNull { it.name == p[3] } ?: continue, p[4].takeIf { it != "-" }, p[5].toLongOrNull()?.takeIf { it > 0 } ?: continue)) }
        return picks to log
    }
}
