package org.beachsync.proto

/*
 * Sharing an event app by app (user, 27 Dec 2026): the steps of each post, what a pull does and how far it has to go, how much of a strip is lit, where the strips stand, what's kept.
 * Plain Kotlin, tested in simtest; ShareStore.kt keeps it, ui/ShareTile.kt draws it, ui/SharePicture.kt makes the pictures.
 */

/** A post for a feed, a story, or an event on Facebook's own site. The names are stored: don't rename them. */
enum class ShareShape(val label: String) { STORY("Story"), POST("Post"), EVENT("Event") }

/** One strip each, in this order. [shapes]: what there is to choose from, if anything. [form]: a site with a form to fill in instead of a picture to take. The names are stored. */
enum class ShareApp(val label: String, val shapes: List<ShareShape> = emptyList(), val form: PostForm? = null) {
    INSTAGRAM("Instagram", listOf(ShareShape.STORY, ShareShape.POST)), TIKTOK("TikTok"), FACEBOOK("Facebook", listOf(ShareShape.POST, ShareShape.EVENT)), REDDIT("Reddit"),
    MEETUP("Meetup", form = PostForm.MEETUP), NOMADS("Nomads.com", form = PostForm.NOMADS), OTHER("Another app"),
}

enum class ShareStep(val label: String) { PICTURE("Picture"), WORDS("Words"), TITLE("Title"), NAME("Name"), WHEN("When"), PLACE("Place"), UP("Is it up?") }

/** How far one app has got. [at]: 0 not begun, from 1 the step that's next, [SharePlan.OUT] when it's out; from there it begins again for another post. [shape] null: the usual one. [left]: left out. How often it was posted is in [Posted]. */
data class ShareAt(val at: Int = 0, val shape: ShareShape? = null, val left: Boolean = false)

/** Where a strip stands, in dp. [row]: how much of it, from its top, has the name. */
data class ShareStrip(val x: Float, val top: Float, val wide: Float, val high: Float, val row: Float)

object SharePlan {
    const val OUT = 9
    const val NAME = "Share an event"
    const val NONE = "No event to come yet"
    const val PULL = "Pull a strip to the left to post"
    const val AGAIN = "Pull one again to post again"
    const val UP = "Brocast can’t see whether you pressed Post, so you say."
    const val TITLE_WHY = "Reddit asks for a title with a picture."

    // -- The steps. [has]: Facebook, or whichever app it is, is on this phone. --

    /** Without its app Facebook still has its site, and there only events. */
    fun shapes(a: ShareApp, has: Boolean) = if (a == ShareApp.FACEBOOK && !has) listOf(ShareShape.EVENT) else a.shapes
    fun shape(a: ShareApp, s: ShareAt, has: Boolean): ShareShape = shapes(a, has).let { l -> s.shape?.takeIf { it in l } ?: if (ShareShape.POST in l) ShareShape.POST else l.firstOrNull() } ?: if (a == ShareApp.TIKTOK) ShareShape.STORY else ShareShape.POST
    fun form(a: ShareApp, shape: ShareShape): PostForm? = a.form ?: if (shape == ShareShape.EVENT) PostForm.FACEBOOK_EVENT else null
    fun absent(a: ShareApp, has: Boolean) = !has && a in listOf(ShareApp.INSTAGRAM, ShareApp.TIKTOK, ShareApp.REDDIT)
    /** The picture it takes; null for a site's form. */
    fun kind(a: ShareApp, shape: ShareShape): DesignKind? = if (form(a, shape) != null) null else if ((target(a, shape)?.shape ?: PosterShape.POST) == PosterShape.STORY) DesignKind.STORY else DesignKind.POST
    /** Which hand-over the app has for its picture; null for a site, and for Android's own list. */
    fun target(a: ShareApp, shape: ShareShape): PostTarget? = when (a) {
        ShareApp.INSTAGRAM -> if (shape == ShareShape.STORY) PostTarget.INSTAGRAM_STORY else PostTarget.INSTAGRAM_POST
        ShareApp.TIKTOK -> PostTarget.TIKTOK; ShareApp.REDDIT -> PostTarget.REDDIT
        ShareApp.FACEBOOK -> if (shape == ShareShape.EVENT) null else PostTarget.FACEBOOK
        else -> null
    }

    private val SITE = listOf(ShareStep.NAME, ShareStep.WHEN, ShareStep.PLACE, ShareStep.WORDS, ShareStep.UP)
    fun steps(a: ShareApp, shape: ShareShape): List<ShareStep> = when {
        form(a, shape) != null -> SITE
        a == ShareApp.REDDIT -> listOf(ShareStep.PICTURE, ShareStep.TITLE, ShareStep.UP)
        a == ShareApp.OTHER || a == ShareApp.INSTAGRAM && shape == ShareShape.STORY -> listOf(ShareStep.PICTURE, ShareStep.UP)
        else -> listOf(ShareStep.PICTURE, ShareStep.WORDS, ShareStep.UP)
    }
    /** The step that's next; null before the first and after the last. */
    fun step(a: ShareApp, shape: ShareShape, at: Int): ShareStep? = if (at <= 0 || at >= OUT) null else steps(a, shape).let { it[(at - 1).coerceAtMost(it.lastIndex)] }
    fun isOut(s: ShareAt) = s.at >= OUT

    /** How much of its strip is in full colour, from the right: the steps behind it. */
    fun lit(a: ShareApp, shape: ShareShape, at: Int): Float = if (at >= OUT) 1f else steps(a, shape).size.let { n -> (at.coerceAtMost(n) - 1).coerceAtLeast(0) / n.toFloat() }

    // -- A pull --

    /** Whether the next pull opens another app. */
    fun leaves(a: ShareApp, shape: ShareShape, at: Int, open: Boolean): Boolean { val s = step(a, shape, at); return open && s != null && s != ShareStep.UP && !(s == ShareStep.PICTURE && steps(a, shape)[1] != ShareStep.UP) }
    /** How much of the width it takes. */
    fun need(leaves: Boolean) = if (leaves) 0.42f else 0.26f
    /** A strip that can't go that way gives a little and no more. Any unit in which 44 is a finger's width. */
    fun rubber(d: Float) = (if (d < 0) -44f else 44f) * (1f - kotlin.math.exp(-kotlin.math.abs(d) / 90f))

    /** After a pull to the left: opened, or a step on. One that's out begins again. */
    fun next(a: ShareApp, shape: ShareShape, s: ShareAt, open: Boolean): ShareAt { val n = steps(a, shape).size; return if (!open) s.copy(at = if (isOut(s)) 1 else s.at.coerceIn(1, n), left = false) else if (s.at >= n) s.copy(at = OUT) else s.copy(at = s.at + 1) }
    /** After a push to the right: a step back, or at rest left out and brought back. An open strip closes at 0. */
    fun back(a: ShareApp, shape: ShareShape, s: ShareAt, open: Boolean): ShareAt { val n = steps(a, shape).size; return if (s.at > 0) s.copy(at = minOf(s.at, n + 1) - 1) else if (open) s else s.copy(left = !s.left) }

    // -- What it says --

    /** What a pull to the left does from here. */
    fun action(a: ShareApp, shape: ShareShape, at: Int, open: Boolean): String {
        val app = if (a == ShareApp.OTHER) "the list" else a.label
        if (!open) return if (at >= OUT) "Post it again" else if (at > 0) "Carry on" else if (form(a, shape) != null) "The name" else "The picture"
        return when (step(a, shape, at)) {
            ShareStep.UP, null -> "It’s out"
            ShareStep.PICTURE -> when (steps(a, shape)[1]) { ShareStep.UP -> "Open $app"; ShareStep.TITLE -> "Next, the title"; else -> "Next, the words" }
            ShareStep.NAME -> "Copy the name, open $app"; ShareStep.WHEN -> "Copy the time, open $app"; ShareStep.PLACE -> "Copy the place, open $app"
            ShareStep.TITLE -> "Copy the title, open $app"; ShareStep.WORDS -> "Copy the words, open $app"
        }
    }
    /** What a push to the right does. */
    fun pushed(s: ShareAt, open: Boolean) = if (isOut(s)) "Not out yet" else if (s.at > 0) (if (open && s.at == 1) "All apps" else "A step back") else if (s.left) "Bring it back" else "Leave it out"

    /** How it stands, in a word or two; empty when it isn't begun. [posts]: how often it has been posted. */
    fun state(a: ShareApp, shape: ShareShape, s: ShareAt, has: Boolean, posts: Int = 0): String = when {
        absent(a, has) -> PostPlan.ABSENT; s.left -> "Left out"; isOut(s) || s.at == 0 && posts > 0 -> DesignPlan.timesWord(maxOf(1, posts))
        else -> step(a, shape, s.at)?.let { if (it == ShareStep.UP) it.label else "${it.label} next" } ?: ""
    }
    fun talk(a: ShareApp, shape: ShareShape, s: ShareAt, has: Boolean, posts: Int = 0) = "${a.label}, " + state(a, shape, s, has, posts).ifEmpty { "Not started" }
    /** After another app has opened: what was copied, and what to do there. Null for Android's own list, which says it itself. */
    fun said(a: ShareApp, shape: ShareShape, step: ShareStep): String? {
        if (a == ShareApp.OTHER) return null
        val copied = when (step) { ShareStep.NAME -> "The name is copied. "; ShareStep.WHEN -> "The time is copied. "; ShareStep.PLACE -> "The place is copied. "; ShareStep.TITLE -> "The title is copied. "; ShareStep.WORDS -> "The words are copied. "; else -> "" }
        return copied + when { form(a, shape) != null -> if (step == ShareStep.WORDS) "Paste, then publish it there." else "Paste it there, then come back for the next."; copied.isEmpty() -> "You press Post there."; else -> "Paste, then press Post there." }
    }

    /** What there is to do of all the strips: those that are here and not left out; and how many of them are out, now or before. [has]: the apps on this phone. [posted]: those posted to at least once. */
    fun count(all: Map<ShareApp, ShareAt>, has: Set<ShareApp>, posted: Set<ShareApp> = emptySet()): Pair<Int, Int> { val l = ShareApp.entries.filter { !absent(it, it in has) && !(all[it] ?: ShareAt()).left }; return l.count { it in posted || isOut(all[it] ?: ShareAt()) } to l.size }
    fun countWord(c: Pair<Int, Int>) = if (c.second == 0) "All left out" else if (c.first == 0) "None of ${c.second} out yet" else "${c.first} of ${c.second} out"
    /** The photo stands whole. */
    fun whole(c: Pair<Int, Int>) = c.first > 0 && c.first == c.second
    fun wholeWord(n: Int) = if (n == 1) "Out in 1 place" else "Out in $n places"

    // -- Where the strips stand, in dp --

    /** The least a finger can hit, and how high a strip is that's left out. */
    const val THIN = 44f
    /** [left]: which are left out. [open]: the one that has the screen; the others are bars, [bar] high, and its name's row is [row]. In too little [room] for a column of them there are two. */
    fun strips(left: List<Boolean>, open: Int?, wide: Float, top: Float, room: Float, row: Float, bar: Float): List<ShareStrip> {
        val n = left.size; var y = top
        if (open != null) return List(n) { i -> val h = if (i == open) room - (n - 1) * bar else bar; ShareStrip(0f, y, wide, h, if (i == open) row else h).also { y += h } }
        if (room < n * THIN) { val rows = (n + 1) / 2; val h = maxOf(THIN, room / rows); return List(n) { i -> ShareStrip(if (i < rows) 0f else wide / 2, top + i % rows * h, wide / 2, h, h) } }
        val k = left.count { it }; val each = if (k == n) THIN else (room - k * THIN) / (n - k)
        return left.map { l -> val h = if (l) THIN else each; ShareStrip(0f, y, wide, h, h).also { y += h } }
    }

    // -- The picture --

    /** What to bring, from the event's own ticks. */
    fun bring(p: Poster) = "Bring a phone" + when { p.headphones && p.speaker -> ", and headphones or a small speaker"; p.headphones -> " and headphones"; p.speaker -> " and a small speaker"; else -> "" }
    fun find(p: Poster) = "Get Brocast, then find “${p.station}”"
    /** What's shown of the words that go with it: they end in links nobody reads. */
    fun words(p: Poster) = listOf(PosterPlan.bring(p) + " " + PosterPlan.PROMISE, "Then how to get Brocast and find “${p.station}”, with the links.")

    /** How dark the shade over the photo is, from the top (0) to the foot (1), as places and strengths: dark enough for white words on a white photo, down to [top], where the upper ones end, and from [foot]; none between. */
    fun shade(top: Float, foot: Float): List<Pair<Float, Float>> {
        val fade = .16f; val a = .62f
        return if (foot - top < 2 * fade) listOf(0f to .74f, top to a, foot to a, 1f to .78f) else listOf(0f to .74f, top to a, top + fade to 0f, foot - fade to 0f, foot to a, 1f to .78f)
    }

    // -- Kept as text: a line for each event and app that has something to say, with tabs between --

    fun write(all: Map<Pair<Long, ShareApp>, ShareAt>) = all.entries.filter { it.value != ShareAt() }.joinToString("") { (k, s) -> listOf("${k.first}", k.second.name, "${s.at}", s.shape?.name ?: "-", "-", if (s.left) "1" else "0").joinToString("\t") + "\n" }

    fun read(text: String?): Map<Pair<Long, ShareApp>, ShareAt> = text.orEmpty().split('\n').mapNotNull { line ->
        val p = line.split('\t'); if (p.size != 6) return@mapNotNull null
        val id = p[0].toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null; val app = ShareApp.entries.firstOrNull { it.name == p[1] } ?: return@mapNotNull null
        val at = p[2].toIntOrNull()?.takeIf { it in 0..SITE.size || it == OUT } ?: return@mapNotNull null
        val shape = if (p[3] == "-") null else ShareShape.entries.firstOrNull { it.name == p[3] } ?: return@mapNotNull null
        if (p[4] !in LOOKS) return@mapNotNull null   // one of three looks, until there were designs
        if (p[5] != "0" && p[5] != "1") return@mapNotNull null
        (id to app) to ShareAt(at, shape, p[5] == "1")
    }.toMap()
    private val LOOKS = setOf("-", "PHOTO", "COLOUR", "RINGS")

    /** Only what belongs to an event that's still there. */
    fun tidy(all: Map<Pair<Long, ShareApp>, ShareAt>, events: Set<Long>) = all.filterKeys { it.first in events }
}
