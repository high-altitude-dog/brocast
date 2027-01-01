package org.beachsync.proto.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.*
import org.beachsync.proto.ui.look.Glyph
import org.beachsync.proto.ui.look.IconButton
import org.beachsync.proto.ui.look.NewLook
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Share an event (user, 27 Dec 2026): the event's photo cut into strips, one for each app. A strip is dark until its post is out and then in full colour. Pull it to the left for the next step,
 * push it to the right for the one before. A tile for the whole screen on Home, and the page "Post it" of an event. SharePlan.kt is the rules, SharePicture.kt the strips' pictures, ShareStore.kt keeps
 * how far it got. Each can be posted again and again, in any design (DesignPages.kt; user, 1 Jan 2027). Everything that follows the finger is only drawn: nothing is composed, measured or made for it.
 */

private val GROUND_OF = Color(0xFF0A0C0F)
private val QUIET = Color(0xFFA3ACB6)
private val PLATE = Color(0xB80A0C0F)
private val EASE_OUT = CubicBezierEasing(0.215f, 0.61f, 0.355f, 1f)
private val SETTLE = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1.06f)
private fun words(sp: Float, tint: Color = Ink.text, weight: Int = 400, track: Float = 0f, lead: Float = 1.35f) = Tokens.Text.body.style(tint).copy(fontSize = sp.sp, fontWeight = FontWeight(weight), letterSpacing = track.em, lineHeight = (sp * lead).sp)

/** On Home the next event to come; as a page [one] event. [station]: the one that's on, [colour] its colour. */
@Composable
internal fun ShareTile(station: String, colour: String?, one: StationEvent? = null, studio: ((Studio) -> Unit)? = null) {
    if (LocalRoom.current == null) { JumboCard { ShareTile(station, colour, one, studio) }; return }
    val ctx = LocalContext.current; val key = station.trim().lowercase()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { OwnStation.load(ctx) }; EventStore.load(ctx); DesignStore.load(ctx); ShareStore.load(ctx) }
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(60_000); value = System.currentTimeMillis() } }
    if (!ShareStore.loaded || !DesignStore.loaded) { Box(Modifier.fillMaxSize().background(GROUND_OF)); return }
    val e = one ?: EventPlan.sorted(EventStore.all, now).first.firstOrNull()
    if (e == null) NoEvent(key, colour) else key(e.id) { Sharing(e, key, colour, studio ?: { ShareStore.wanted = e.id to it; HomeCards.sheet = HomeSheet.EVENTS }) }
}

/** "Post it" for one event: the tile with a way back, and the list there was before it. */
@Composable
internal fun SharePage(e: StationEvent, station: String, colour: String?, back: () -> Unit, studio: (Studio) -> Unit, asList: () -> Unit) {
    Named(NameTag.EVENT_POST)
    val i = WindowInsets.safeDrawing.asPaddingValues(); val left = i.calculateLeftPadding(LayoutDirection.Ltr); val right = i.calculateRightPadding(LayoutDirection.Ltr); val top = i.calculateTopPadding()
    Box(Modifier.fillMaxSize().background(GROUND_OF)) {
        CompositionLocalProvider(LocalRoom provides PaddingValues(start = maxOf(20.dp, left), end = maxOf(20.dp, right), top = top + 48.dp, bottom = i.calculateBottomPadding())) { ShareTile(station, colour, e, studio) }
        Row(Modifier.fillMaxWidth().padding(start = maxOf(8.dp, left), end = maxOf(8.dp, right), top = top).heightIn(min = 48.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (NewLook.on) IconButton(Glyph.BACK, "Back", onClick = back) else TextKey("‹ Back", Ink.text, back)
            TextKey("As a list", Ink.text, asList)
        }
    }
}

@Composable
internal fun TextKey(text: String, tint: Color, go: () -> Unit) = Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button, onClick = go).padding(horizontal = 12.dp), Alignment.Center) { BasicText(text, style = words(16f, tint).copy(shadow = LIFT)) }

@Composable
private fun FilledKey(text: String, tint: Color, modifier: Modifier, arrows: Boolean = false, go: () -> Unit) = Row(
    modifier.heightIn(min = 56.dp).background(tint, RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = go).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
    if (arrows) Canvas(Modifier.size(20.dp, 18.dp)) { arrows(0f, center.y, GROUND_OF) }
    BasicText(text, Modifier.weight(1f, false), words(18f, GROUND_OF, 500, lead = 1.15f).copy(textAlign = TextAlign.Center))
}

/** Two arrows to the left, their points at [x]: 17 wide, 14 high. */
private fun DrawScope.arrows(x: Float, y: Float, tint: Color) {
    val u = 1.dp.toPx(); val w = 2.1f * u
    for (k in 0..1) { val at = x + (1.5f + 9f * k) * u; drawLine(tint, Offset(at, y), Offset(at + 7 * u, y - 7 * u), w, StrokeCap.Round); drawLine(tint, Offset(at, y), Offset(at + 7 * u, y + 7 * u), w, StrokeCap.Round) }
}

/** What's in it as large as it is, or as much smaller as it takes to be all in view. */
@Composable
private fun Fitted(modifier: Modifier = Modifier, at: Alignment.Vertical = Alignment.CenterVertically, content: @Composable () -> Unit) = Box(modifier.layout { m, c ->
    val p = m.measure(Constraints(minWidth = 0, maxWidth = c.maxWidth)); val s = if (c.hasBoundedHeight) minOf(1f, c.maxHeight / p.height.coerceAtLeast(1).toFloat()) else 1f
    val h = if (c.hasBoundedHeight) maxOf(c.minHeight, (p.height * s).toInt()) else p.height
    layout(c.maxWidth, h) { p.placeWithLayer(0, at.align((p.height * s).toInt(), h)) { scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0f, 0f) } }
}) { content() }

@Composable
private fun rememberArt(e: StationEvent?, w: Int, h: Int, tint: Int): ShareArt? {
    val ctx = LocalContext.current; val now by rememberUpdatedState(e)
    return produceState<ShareArt?>(null, e?.id, e?.photo, w, h, if (e == null || e.photo == 0L) tint else 0) { if (w > 0 && h > 0) shareArt(ctx, now, w, h, tint)?.let { value = it } }.value
}

/** The rings, one line, and the way to make one. */
@Composable
private fun NoEvent(key: String, colour: String?) = BoxWithConstraints(Modifier.fillMaxSize().background(GROUND_OF).clipToBounds()) {
    val ctx = LocalContext.current; val room = LocalRoom.current!!; val of = key.ifEmpty { OwnStation.key.orEmpty() }; val tint = Color(remember(of, colour) { tintOf(of, key, colour) })
    val art = rememberArt(null, constraints.maxWidth, constraints.maxHeight, tint.toArgb())
    if (art != null) Image(art.dark, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
    Fitted(Modifier.fillMaxSize().padding(room).padding(vertical = 16.dp)) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
            BasicText(SharePlan.NONE, Modifier.semantics { heading() }, words(44f, weight = 500, track = -0.03f, lead = 1.02f).copy(shadow = LIFT))
            if (of.isNotEmpty()) FilledKey("Make an event", tint, Modifier.fillMaxWidth()) { HomeCards.sheet = HomeSheet.EVENTS }
        }
    }
}

/** The strip under the finger: how far it is pulled ([d], px; below 0 pushed), where the finger is on it ([y]), and once it has been let go how far from the left the light still reaches ([r]). */
@Stable
private class Pull { var i by mutableIntStateOf(-1); val d = mutableFloatStateOf(0f); val y = mutableFloatStateOf(0f); val r = mutableFloatStateOf(Float.MAX_VALUE); var busy = false; var spring: Job? = null
    fun rest() { i = -1; d.floatValue = 0f; r.floatValue = Float.MAX_VALUE }
    fun of(k: Int) = if (i == k) d.floatValue else 0f }

/** Where the strips are now, on their way to where they belong. */
@Stable
private class Places { var from: List<ShareStrip> = emptyList(); var to: List<ShareStrip> = emptyList(); val t = mutableFloatStateOf(1f)
    private fun mix(a: Float, b: Float) = a + (b - a) * t.floatValue
    fun x(i: Int) = mix(from[i].x, to[i].x); fun top(i: Int) = mix(from[i].top, to[i].top); fun wide(i: Int) = mix(from[i].wide, to[i].wide); fun high(i: Int) = mix(from[i].high, to[i].high).coerceAtLeast(0f); fun row(i: Int) = mix(from[i].row, to[i].row).coerceAtLeast(0f) }

/** One app as it stands, with its words measured. */
private class Strip(val app: ShareApp, val s: ShareAt, val posts: Int, val shape: ShareShape, val has: Boolean, val open: Boolean, val named: Boolean, val name: TextLayoutResult, val word: TextLayoutResult?, val push: TextLayoutResult, val pull: TextLayoutResult) {
    val absent = SharePlan.absent(app, has); val out = SharePlan.isOut(s) || posts > 0; val lit = if (posts > 0 && !open) 1f else SharePlan.lit(app, shape, s.at); val live = !absent && !s.left
    /** Nothing more to pull it to. */
    val fixed = absent
    val grip = named && !open && live && !out && lit == 0f
}

/** One line, or as much smaller as it takes to fit. */
private fun TextMeasurer.line(text: String, style: TextStyle, wide: Float, high: Float = Float.MAX_VALUE): TextLayoutResult {
    val r = measure(text, style, maxLines = 1, softWrap = false); val s = minOf(wide.coerceAtLeast(1f) / r.size.width.coerceAtLeast(1), high.coerceAtLeast(1f) / r.size.height.coerceAtLeast(1))
    return if (s >= 1f) r else measure(text, style.copy(fontSize = style.fontSize * (s * 0.98f), lineHeight = style.lineHeight * (s * 0.98f)), maxLines = 1, softWrap = false)
}

/** The largest of [sizes] at which [text] fits [wide] with every word whole: one line of the larger, two from 44 down. */
private fun TextMeasurer.title(text: String, sizes: List<Float>, f: Float, wide: Int): Pair<Float, Int> {
    for (z in sizes) {
        val r = measure(text, words(z * f, weight = 500, track = -0.03f, lead = 1.02f), constraints = Constraints(maxWidth = wide))
        if (r.lineCount <= (if (z > 44f) 1 else 2) && r.multiParagraph.intrinsics.minIntrinsicWidth <= wide) return z * f to r.size.height
    }
    val z = sizes.last() * f
    return z to measure(text, words(z, weight = 500, track = -0.03f, lead = 1.02f), maxLines = 3, constraints = Constraints(maxWidth = wide)).size.height
}

private val TITLES = listOf(58f, 52f, 46f, 40f, 34f, 28f)

@Composable
private fun Sharing(e: StationEvent, key: String, colour: String?, studio: (Studio) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(GROUND_OF).clipToBounds()) {
    val ctx = LocalContext.current; val density = LocalDensity.current; val scope = rememberCoroutineScope(); val calm = calm(); val room = LocalRoom.current!!; val measure = rememberTextMeasurer(64)
    val start = room.calculateLeftPadding(LayoutDirection.Ltr); val end = room.calculateRightPadding(LayoutDirection.Ltr); val top = room.calculateTopPadding(); val bottom = room.calculateBottomPadding()
    val high = maxHeight; val wide = maxWidth; val wpx = constraints.maxWidth.toFloat(); val side = high - top - bottom < 480.dp
    val tint = Color(remember(e.key, key, colour, OwnStation.colour, StationList.view) { tintOf(e.key, key, colour) })
    val art = rememberArt(e, constraints.maxWidth, constraints.maxHeight, tint.toArgb()); val photo = art?.photo ?: (e.photo > 0)
    val p = remember(e, OwnStation.name, OwnStation.line, OwnStation.published) { posterOf(ctx, e) }
    // Looked at again whenever Brocast comes back to the front: an app may have been put on the phone meanwhile.
    val front = LocalWindowInfo.current.isWindowFocused
    val here by produceState<Here?>(null, front) { if (front || value == null) value = withContext(Dispatchers.IO) { here(ctx) } }
    val has = remember(here) { ShareApp.entries.filter { a -> val h = here; val t = SharePlan.target(a, ShareShape.POST); t == null || h == null || PostPlan.choose(t, h.taking, h.apps) != null }.toSet() }
    val all = ShareApp.entries.associateWith { ShareStore.of(e.id, it) }; val open = ShareStore.open?.takeIf { it.first == e.id }?.second?.takeIf { !SharePlan.absent(it, it in has) }?.ordinal
    val posts = remember(DesignStore.log, e.id) { ShareApp.entries.associateWith { DesignPlan.postsOf(DesignStore.log, e.id, it).size } }
    val count = SharePlan.count(all, has, posts.filterValues { it > 0 }.keys); val done = here != null && SharePlan.whole(count)

    // -- The photo as one, at the moment the last one goes out; not when the page is opened again, to post again --
    var whole by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(done, here != null) { if (here == null) return@LaunchedEffect; if (whole == null) whole = false else if (done) { delay(700); whole = true } else whole = false }
    if (whole == true && done && open == null) { Whole(p, art, photo, tint, count.first, start, end, top, bottom) { whole = false }; return@BoxWithConstraints }

    // -- A photo for it --
    var reading by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u: Uri? ->
        if (u != null) { reading = true; scope.launch {
            val b = EventStore.readPhoto(ctx, u); val was = EventStore.all.firstOrNull { it.id == e.id }
            if (b == null) say(ctx, "That photo can’t be read. Try another.")
            else if (was != null) { val new = was.copy(photo = EventPlan.newPhoto(was.photo, System.currentTimeMillis())); if (EventStore.save(ctx, new, b)) { EventDraft.photoKept(new) } else say(ctx, "It couldn’t be saved. Is the phone full?") }
            reading = false
        } }
    }
    val choose = { if (!reading) pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    // -- How large the words at the top are, and so where the strips begin --
    val title = PosterPlan.big(p); val time = "${p.day}, ${p.hour}"; val scale = density.fontScale; val inner = wide - start - end; val foot = if (open != null || side) 0.dp else 56.dp
    val bar = if (open != null || side || high - top - bottom < 560.dp) 0.dp else 76.dp   // the designs, between the words and the strips
    val add = if (e.photo > 0) 0.dp else with(density) { measure.measure("Add a photo", words(16f)).size.width.toDp() }.coerceAtMost(inner * 0.45f) + 14.dp
    class Head(val f: Float, val size: Float, val high: Dp)
    val head = remember(title, time, p.place, inner, scale, high, top, bottom, side, add, bar, open != null) {
        val w = with(density) { (inner - if (e.photo > 0) 48.dp else 0.dp).roundToPx() }; val under = with(density) { (inner - add).roundToPx() }
        if (side) Head(1f, 28f, if (open != null) 0.dp else 48.dp) else if (open != null) Head(1f, 28f, 54.dp)
        else (10 downTo 4).firstNotNullOf { n ->
            val f = n / 10f; val (z, h) = measure.title(title, TITLES, f, w); val s = words(16f * f, lead = 1.4f)
            val t = with(density) { (h + measure.measure(time, s, constraints = Constraints(maxWidth = under)).size.height + measure.measure(p.place, s, constraints = Constraints(maxWidth = under)).size.height).toDp() } + 28.dp
            Head(f, z, t).takeIf { n == 4 || high - top - bottom - foot - bar - t >= (ShareApp.entries.size * 52).dp }
        }
    }
    val target = remember(all.values.map { it.left }, open, wide, high, head.high, bar, top, bottom, side) {
        SharePlan.strips(all.values.map { it.left }, open, wide.value, (top + head.high + bar).value, (high - top - bottom - head.high - bar - foot).value, if (side) 48f else 64f, if (side) 6f else 12f)
    }
    val places = remember { Places() }; val before = remember { arrayOf(IntSize.Zero) }
    remember(target) {
        val size = IntSize(constraints.maxWidth, constraints.maxHeight); val glide = !calm && before[0] == size && places.to.size == target.size
        places.from = if (glide) target.indices.map { ShareStrip(places.x(it), places.top(it), places.wide(it), places.high(it), places.row(it)) } else target
        places.to = target; before[0] = size; places.t.floatValue = if (glide) 0f else 1f; 0
    }
    LaunchedEffect(target) { if (places.t.floatValue < 1f) animate(0f, 1f, animationSpec = tween(340, easing = SETTLE)) { v, _ -> places.t.floatValue = v }; places.t.floatValue = 1f }

    // -- Each app as it stands --
    val faces = remember(all, posts, has, open, target, scale, tint) {
        with(density) {
            fun word(a: ShareApp, s: ShareAt, shape: ShareShape): String = if (open == a.ordinal) (if (side) "" else SharePlan.steps(a, shape).let { l -> if (SharePlan.form(a, shape) != null && s.at in 1 until l.size) "${s.at} of ${l.size - 1}" else "" }) else SharePlan.state(a, shape, s, a in has, posts.getValue(a))
            class Raw(val word: TextLayoutResult?, val room: Float)
            val raw = ShareApp.entries.map { a ->
                val s = all.getValue(a); val shape = SharePlan.shape(a, s, a in has); val r = target[a.ordinal]; val w = word(a, s, shape)
                val t = if (w.isEmpty()) null else measure.line(w, words(14f, lead = 1.15f), r.wide.dp.toPx() * 0.42f, r.row.dp.toPx() * 0.7f)
                val grip = open != a.ordinal && !SharePlan.absent(a, a in has) && !s.left && s.at <= 1 && posts.getValue(a) == 0
                Raw(t, (r.wide.dp - (if (r.x > 0f) 14.dp else start) - 25.dp - 14.dp - 12.dp).toPx() - (if (grip) 57.dp + (if (t != null) 12.dp else 0.dp) else end).toPx() - (t?.size?.width ?: 0))
            }
            // The names are all as large as the longest lets them be; one that shares its line with a word may be smaller.
            val usual = if (side) 20f else 26f; val style = words(usual, weight = 500, track = -0.02f, lead = 1.1f)
            val names = ShareApp.entries.map { a -> val r = target[a.ordinal]; if (open != null && open != a.ordinal) 1f else if (all.getValue(a).left && open == null) 1f else measure.line(a.label, style, raw[a.ordinal].room, r.row.dp.toPx() * 0.8f).layoutInput.style.fontSize.value / usual }
            val f = names.filterIndexed { i, _ -> raw[i].word == null }.minOrNull() ?: 1f
            ShareApp.entries.map { a ->
                val s = all.getValue(a); val shape = SharePlan.shape(a, s, a in has); val i = a.ordinal; val r = target[i]; val isOpen = open == i; val z = if (s.left && open == null) minOf(17f, usual * f) else usual * minOf(f, names[i])
                Strip(a, s, posts.getValue(a), shape, a in has, isOpen, isOpen || open == null, measure.line(a.label, words(z, weight = 500, track = -0.02f, lead = 1.1f), raw[i].room), raw[i].word,
                    measure.line(SharePlan.pushed(s, isOpen), words(16f), r.wide.dp.toPx() * 0.5f, r.row.dp.toPx() * 0.8f), measure.fitted(SharePlan.action(a, shape, s.at, isOpen), words(20f, weight = 700, lead = 1.1f), minOf(210.dp, r.wide.dp - 60.dp).toPx(), (if (isOpen) 200.dp else r.high.dp - 16.dp).toPx()))
            }
        }
    }

    // -- What a pull does --
    val pull = remember { Pull() }; val hand by rememberUpdatedState(here); val now by rememberUpdatedState(faces); val poster by rememberUpdatedState(p); val event by rememberUpdatedState(e)
    val hue by rememberUpdatedState(tint.toArgb())
    suspend fun run(v: MutableFloatState, to: Float, how: AnimationSpec<Float>) { if (calm) v.floatValue = to else animate(v.floatValue, to, animationSpec = how) { x, _ -> v.floatValue = x } }
    /** The light goes on over the strip to the left, and off it, and what it uncovers is the next step. */
    suspend fun wipe(i: Int) { pull.i = i; pull.d.floatValue = wpx; pull.y.floatValue = with(density) { 200.dp.toPx() }; pull.r.floatValue = wpx; run(pull.r, 0f, tween(300, easing = EASE_OUT)); pull.rest() }
    /** Hands [f] to its app. True if that opened. [again]: only the app, nothing is copied. */
    suspend fun hand(f: Strip, again: Boolean): Boolean {
        val poster = poster; val step = SharePlan.step(f.app, f.shape, f.s.at) ?: return false; val form = SharePlan.form(f.app, f.shape)
        if (form != null) {
            if (!again) copyWords(ctx, PostPlan.fields(poster)[when (step) { ShareStep.NAME -> 0; ShareStep.WHEN -> 1; ShareStep.PLACE -> 2; else -> 3 }].second)
            if (!opens(ctx, form.url)) { say(ctx, "No browser on this phone can open it."); return false }
        } else {
            val h = hand; val t = SharePlan.target(f.app, f.shape); val to = if (t == null || h == null) null else PostPlan.choose(t, h.taking, h.apps)
            if (t != null && to == null) { say(ctx, "${f.app.label} didn’t open. Try Another app."); return false }
            val shape = t?.shape ?: PosterShape.POST; val kind = SharePlan.kind(f.app, f.shape) ?: DesignKind.POST; val design = DesignStore.inUse(event, kind)
            val b = designPicture(ctx, event, poster, design, DesignPlan.sheet(kind), hue, shape.w)
            if (b == null) { say(ctx, if (design.ground == DesignGround.PHOTO) "The photo can’t be read. Pick another design." else "It couldn’t be made. Try again."); return false }
            if (!withContext(Dispatchers.IO) { writePicture(ctx, b, shape, tile = true) }) { say(ctx, "It couldn’t be made. Is the phone full?"); return false }
            if (!again) { if (step == ShareStep.WORDS) copyWords(ctx, PosterPlan.caption(poster)); if (step == ShareStep.TITLE) copyWords(ctx, PostPlan.title(poster)) }
            if (!(if (to == null) AppFile.sendPoster(ctx, shape, PosterPlan.caption(poster), tile = true) else AppFile.post(ctx, shape, to.first, to.second, tile = true))) { say(ctx, if (to == null) "It couldn’t be shared. Try again." else "${f.app.label} didn’t open. Try Another app."); return false }
        }
        if (!again) SharePlan.said(f.app, f.shape, step)?.let { say(ctx, it) }
        return true
    }
    suspend fun forward(i: Int) {
        val f = now[i]; val next = SharePlan.next(f.app, f.shape, f.s, f.open)
        if (SharePlan.leaves(f.app, f.shape, f.s.at, f.open)) {
            if (hand(f, false)) { ShareStore.put(ctx, event.id, f.app, next); pull.rest() } else { run(pull.d, 0f, spring(0.72f, 420f, 0.5f)); pull.rest() }
            return
        }
        ShareStore.put(ctx, event.id, f.app, next)
        if (SharePlan.isOut(next)) { val kind = SharePlan.kind(f.app, f.shape); DesignStore.posted(ctx, Posted(event.id, f.app, kind, kind?.let { DesignStore.inUse(event, it).id }, System.currentTimeMillis())); ShareStore.open = null; pull.rest() } else { ShareStore.open = event.id to f.app; wipe(i) }
    }
    fun backward(i: Int) { val f = now[i]; if (SharePlan.isOut(f.s)) DesignStore.undo(ctx, event.id, f.app); val s = SharePlan.back(f.app, f.shape, f.s, f.open); ShareStore.put(ctx, event.id, f.app, s); if (f.open && s.at == 0) ShareStore.open = null; pull.rest() }
    /** One at a time, and whatever ends it, the strips are free again. */
    fun act(what: suspend () -> Unit) { if (pull.busy) return; pull.spring?.cancel(); pull.busy = true; scope.launch { try { what() } finally { pull.busy = false; if (pull.i >= 0) pull.rest() } } }
    /** A tap, the button and a screen reader do what the pull does. */
    fun go(i: Int) { val f = now[i]; if (f.absent || f.fixed || here == null) return; if (f.s.left) { if (!pull.busy) backward(i); return }
        act { pull.rest(); pull.y.floatValue = with(density) { 40.dp.toPx() }; pull.i = i; run(pull.d, places.wide(i).dp(density), tween(220, easing = EASE_OUT)); forward(i) } }
    fun step(i: Int) { if (!pull.busy && !now[i].absent) backward(i) }
    fun lift(i: Int, counts: Boolean) {
        val f = now[i]; val w = places.to[i].wide.dp(density); val d = pull.d.floatValue
        if (counts && d > w * SharePlan.need(SharePlan.leaves(f.app, f.shape, f.s.at, f.open)) && !f.fixed && !f.s.left) act { run(pull.d, w, tween(200, easing = EASE_OUT)); forward(i) }
        else if (counts && d < -w * SharePlan.need(false) && !f.absent) act { run(pull.d, -w, tween(180, easing = EASE_OUT)); backward(i) }
        // Not far enough: it springs back, and a finger may take it again meanwhile.
        else pull.spring = scope.launch { run(pull.d, 0f, spring(0.62f, 420f, 0.5f)); pull.rest() }
    }
    BackHandler(open != null && inView.current()) { ShareStore.open = null }

    val icons = remember { ShareApp.entries.map { AppMarks.of(it) } }; val path = remember { Path() }; val edge = remember { Path() }; val stroke = with(density) { remember(density) { Stroke(3.dp.toPx()) } }
    val scrim = remember { Brush.horizontalGradient(0f to Color(0xB30A0C0F), 0.58f to Color(0x000A0C0F)) }
    fun DrawScope.left(i: Int) = places.x(i).dp.toPx() + (if (target[i].x > 0f) 14.dp else start).toPx()
    fun DrawScope.name(f: Strip, i: Int, x: Float, tint: Color, plate: Color?, soft: Boolean) {
        val y = places.top(i).dp.toPx(); val mid = y + places.row(i).dp.toPx() / 2; val z = (if (f.s.left && !f.open) 18.dp else if (side) 20.dp else 25.dp).toPx(); val gap = 14.dp.toPx(); val six = 6.dp.toPx()
        if (plate != null) { val h = maxOf(z, f.name.size.height.toFloat()); drawRect(plate, Offset(x - six, mid - h / 2 - six), Size(z + gap + f.name.size.width + 2 * six, h + 2 * six)) }
        withTransform({ translate(x, mid - z / 2); scale(z / 24f, z / 24f, Offset.Zero) }) { drawPath(icons[i], tint) }
        drawText(f.name, tint, Offset(x + z + gap, mid - f.name.size.height / 2f), shadow = if (soft) LIFT else null)
    }

    Box(Modifier.fillMaxSize().pointerInput(e.id, wpx, calm) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false); val at = down.position; val u = density.density
            val i = places.to.indexOfFirst { r -> at.x >= r.x * u && at.x < (r.x + r.wide) * u && at.y >= r.top * u && at.y < (r.top + r.high) * u }
            if (i < 0 || pull.busy || hand == null || now.any { it.open } && !now[i].open) return@awaitEachGesture
            val slop = viewConfiguration.touchSlop; var on = false
            while (true) {
                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                // Taken by Home's own swipe, or by Android's Back at the edge.
                if (c == null || c.isConsumed) { if (on) lift(i, false); break }
                if (!c.pressed) { if (on) { c.consume(); lift(i, true) }; break }
                val dx = c.position.x - at.x; val dy = c.position.y - at.y
                if (!on) { if (abs(dy) > slop && abs(dy) >= abs(dx)) break; if (abs(dx) < slop) continue; if (pull.busy) break; on = true; pull.spring?.cancel(); pull.rest(); pull.i = i }
                c.consume(); val f = now[i]; val d = -dx
                pull.y.floatValue = c.position.y - places.to[i].top * u
                pull.d.floatValue = if (d > 0 && (f.fixed || f.s.left) || d < 0 && f.absent) SharePlan.rubber(d / u) * u else d
            }
        }
    }) {
        // What's dark, with the names on it.
        Canvas(Modifier.fillMaxSize()) {
            art?.let { drawImage(it.dark, dstSize = IntSize(size.width.toInt(), size.height.toInt())) }
            for ((i, f) in faces.withIndex()) {
                val x = places.x(i).dp.toPx(); val y = places.top(i).dp.toPx(); val w = places.wide(i).dp.toPx(); val row = places.row(i).dp.toPx(); val d = pull.of(i)
                drawRect(Ink.grid, Offset(x, y), Size(w, 1.dp.toPx())); if (x > 0f) drawRect(Ink.grid, Offset(x, y), Size(1.dp.toPx(), row))
                if (f.named) clipRect(x, y, x + w, y + places.high(i).dp.toPx()) {
                    val by = if (d < 0f && !f.open) -d else 0f; val ink = if (f.live) Ink.text else QUIET; val mid = y + row / 2
                    name(f, i, left(i) + by, ink, null, false)
                    if (d < -30.dp.toPx() && !f.absent && !f.open) drawText(f.push, Ink.textSecondary, Offset(left(i), mid - f.push.size.height / 2f), alpha = ((-d - 30.dp.toPx()) / 40.dp.toPx()).coerceIn(0f, 1f))
                    val tail = x + w - if (f.grip) 57.dp.toPx() else end.toPx()
                    if (f.grip) arrows(tail + by, mid, tint)
                    if (f.word != null && i != pull.i) drawText(f.word, QUIET, Offset(tail - f.word.size.width - if (f.grip) 12.dp.toPx() else 0f, mid - f.word.size.height / 2f))
                }
            }
            if (open == null && !side) drawRect(Ink.grid, Offset(0f, (high - bottom - foot).toPx()), Size(size.width, 1.dp.toPx()))
        }

        // The words over it, and under it.
        if (open == null && !side) {
            Column(Modifier.padding(start = start, end = end, top = top).fillMaxWidth().height(head.high)) {
                Row(Modifier.fillMaxWidth()) {
                    BasicText(title, Modifier.weight(1f).semantics { heading() }, words(head.size, weight = 500, track = -0.03f, lead = 1.02f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (e.photo > 0) Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = choose).semantics { contentDescription = if (reading) "Getting the photo" else "Change the photo" }, Alignment.Center) { PhotoSign(if (reading) QUIET else Ink.text) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { for (t in listOf(time, p.place)) BasicText(t, style = words(16f * head.f, Ink.textSecondary, lead = 1.4f)) }
                    if (e.photo == 0L) Box(Modifier.width(add).height(48.dp).clickable(role = Role.Button, onClick = choose), Alignment.CenterEnd) { Fitted { BasicText(if (reading) "Getting it…" else "Add a photo", Modifier.fillMaxWidth(), words(16f, if (reading) QUIET else tint).copy(textAlign = TextAlign.End)) } }
                }
            }
            if (bar > 0.dp) DesignBar(e, p, tint.toArgb(), bar, Modifier.padding(start = start, end = end).offset(y = top + head.high)) { studio(Studio.DESIGNS) }
            Row(Modifier.align(Alignment.BottomStart).padding(start = start, end = end, bottom = bottom).fillMaxWidth().height(foot), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Fitted(Modifier.weight(0.5f).fillMaxHeight()) { BasicText(if (count.first == 0) SharePlan.PULL else "${SharePlan.countWord(count)}. ${SharePlan.AGAIN}", style = words(14f, Ink.textSecondary, lead = 1.2f)) }
                Box(Modifier.weight(0.5f).heightIn(min = 48.dp).clickable(role = Role.Button) { studio(Studio.PRINT) }, Alignment.CenterEnd) { Fitted { BasicText("Print posters, stickers ›", Modifier.fillMaxWidth(), words(15f, tint, lead = 1.2f).copy(textAlign = TextAlign.End)) } }
            }
        } else if (open == null) Row(Modifier.padding(start = start, end = end, top = top).fillMaxWidth().height(head.high), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Fitted(Modifier.weight(0.55f).fillMaxHeight()) { BasicText(title, Modifier.semantics { heading() }, words(28f, weight = 500, track = -0.03f, lead = 1.05f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            Fitted(Modifier.weight(0.25f).fillMaxHeight()) { BasicText(SharePlan.countWord(count), Modifier.fillMaxWidth(), words(14f, Ink.textSecondary, lead = 1.15f).copy(textAlign = TextAlign.End)) }
            TextKey("Designs", tint) { studio(Studio.DESIGNS) }
        } else if (!side) Row(Modifier.padding(start = start, end = (end - 12.dp).coerceAtLeast(0.dp), top = top).fillMaxWidth().height(head.high), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Fitted(Modifier.weight(1f).fillMaxHeight()) { BasicText(title, Modifier.semantics { heading() }, words(28f, weight = 500, track = -0.02f, lead = 1.05f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            TextKey("All apps", Ink.textSecondary) { if (!pull.busy) ShareStore.open = null }
        }

        // What a finger or a screen reader finds of each strip.
        for ((i, f) in faces.withIndex()) if (f.named) key(f.app) {
            val r = target[i]; val fine = !f.absent && here != null
            Box(Modifier.offset(r.x.dp, r.top.dp).size(r.wide.dp, r.row.dp).then(if (!f.open && fine && !f.fixed) Modifier.clickable(onClickLabel = if (f.s.left) "bring it back" else SharePlan.action(f.app, f.shape, f.s.at, false), role = Role.Button) { go(i) } else Modifier).semantics(mergeDescendants = true) {
                contentDescription = SharePlan.talk(f.app, f.shape, f.s, f.has, f.posts)
                if (fine) customActions = listOfNotNull(
                    if (!f.fixed && !f.s.left) CustomAccessibilityAction(SharePlan.action(f.app, f.shape, f.s.at, f.open)) { go(i); true } else null,
                    CustomAccessibilityAction(SharePlan.pushed(f.s, f.open)) { step(i); true })
            })
        }

        // The open one's step, on a ground of its own.
        val f = open?.let { faces[it] }
        if (f != null) {
            val i = open; val r = target[i]
            Box(Modifier.offset(0.dp, (r.top + r.row).dp).size(wide, (r.high - r.row).coerceAtLeast(0f).dp).drawWithContent {
                translate(0f, (places.top(i) - r.top).dp.toPx()) { clipRect(0f, 0f, size.width, (places.high(i) - r.row).coerceAtLeast(0f).dp.toPx()) { this@drawWithContent.drawContent() } }
            }.background(GROUND_OF)) {
                Box(Modifier.fillMaxSize().graphicsLayer { val d = pull.of(i); translationX = if (d < 0f) -d else if (pull.r.floatValue == Float.MAX_VALUE) d * -0.1f else 0f }.padding(start = start, end = end, top = 12.dp, bottom = 14.dp)) {
                    StepOf(f.app, f.s, f.shape, f.has, e, p, tint, side, { if (!pull.busy) ShareStore.put(ctx, e.id, f.app, it) }, { studio(Studio.DESIGNS) }, { go(i) }) { act { hand(now[i], true) } }
                }
            }
            if (side) Box(Modifier.offset(0.dp, r.top.dp).width(wide).padding(end = (end - 12.dp).coerceAtLeast(0.dp)), Alignment.TopEnd) { TextKey("All apps", Ink.textSecondary) { if (!pull.busy) ShareStore.open = null } }
        }

        // What's lit: the same photo in its own colours, through the steps that are done and through the pull.
        Canvas(Modifier.fillMaxSize()) {
            val a = art ?: return@Canvas; val ink = if (a.photo) Color.White else GROUND_OF; val whole = IntSize(size.width.toInt(), size.height.toInt())
            for ((i, f) in faces.withIndex()) {
                val x = places.x(i).dp.toPx(); val y = places.top(i).dp.toPx(); val w = places.wide(i).dp.toPx(); val h = places.high(i).dp.toPx(); val row = minOf(places.row(i).dp.toPx(), h); val d = pull.of(i); val mid = y + row / 2
                fun DrawScope.light() {
                    drawImage(a.lit, dstSize = whole); if (a.photo) drawRect(scrim)
                    if (!f.named) return
                    name(f, i, left(i), ink, if (a.photo) null else tint, a.photo)
                    if (i != pull.i && f.word != null) { val tw = f.word.size.width; val th = f.word.size.height; val tx = x + w - end.toPx() - tw; val px = 9.dp.toPx(); val py = 6.dp.toPx()
                        drawRect(if (a.photo) PLATE else tint, Offset(tx - px, mid - th / 2f - py), Size(tw + 2 * px, th + 2 * py)); drawText(f.word, ink, Offset(tx, mid - th / 2f)) }
                }
                val from = x + w - f.lit * w
                if (f.lit > 0f) clipRect(from, y, x + w, y + row) { light() }
                if (d > 0f) {
                    val r = minOf(pull.r.floatValue, w); val soft = if (d >= w) 0f else minOf(70.dp.toPx(), d * 0.4f); val py = pull.y.floatValue.coerceIn(0f, h)
                    val l = x + (w - d - if (f.open) 0f else f.lit * w * (1 - d / w)).coerceAtLeast(0f); val far = l + soft
                    fun Path.bend() { cubicTo(far, y + py * 0.55f, l, y + py * 0.7f, l, y + py); cubicTo(l, y + py + (h - py) * 0.3f, far, y + py + (h - py) * 0.45f, far, y + h) }
                    path.rewind(); path.moveTo(x + r, y); path.lineTo(far, y); path.bend(); path.lineTo(x + r, y + h); path.close()
                    clipPath(path) {
                        light()
                        if (d > 60.dp.toPx() && r >= w && !f.fixed && !f.s.left) {
                            val tw = f.pull.size.width; val th = f.pull.size.height; val eight = 8.dp.toPx(); val right = x + w - 24.dp.toPx(); val ty = (if (f.open) (y + py).coerceIn(minOf(y + 100.dp.toPx(), y + h / 2), maxOf(y + h - 60.dp.toPx(), y + h / 2)) else y + h / 2) - th / 2f
                            drawRect(tint, Offset(right - tw - eight, ty - eight), Size(tw + 2 * eight, th + 2 * eight)); drawText(f.pull, GROUND_OF, Offset(right - tw, ty))
                        }
                    }
                    clipRect(x, y, x + w, y + h) { edge.rewind(); edge.moveTo(far, y); edge.bend(); drawPath(edge, tint, style = stroke); if (r < w) drawLine(tint, Offset(x + r, y), Offset(x + r, y + h), stroke.width) }
                } else if (f.lit > 0f && f.lit < 1f) drawLine(tint, Offset(from, y), Offset(from, y + row), stroke.width)
            }
        }
    }
}

private fun Float.dp(d: androidx.compose.ui.unit.Density) = this * d.density
private fun opens(ctx: Context, url: String) = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

/** In lines no wider than [wide], and as much smaller as it takes to be no higher than [high], with no word broken. */
private fun TextMeasurer.fitted(text: String, style: TextStyle, wide: Float, high: Float): TextLayoutResult {
    var s = 1f; val c = Constraints(maxWidth = wide.roundToInt().coerceAtLeast(1))
    while (true) { val r = measure(text, style.copy(fontSize = style.fontSize * s, lineHeight = style.lineHeight * s, textAlign = TextAlign.End), constraints = c); if (s < 0.35f || r.size.height <= high && r.multiParagraph.intrinsics.minIntrinsicWidth <= wide) return r; s *= 0.9f }
}

/** A picture with a plus. */
@Composable
private fun PhotoSign(tint: Color) = Canvas(Modifier.size(24.dp)) {
    val u = size.width / 24f; val w = 1.8f * u
    fun line(vararg p: Float) { for (k in 0 until p.size / 2 - 1) drawLine(tint, Offset(p[2 * k] * u, p[2 * k + 1] * u), Offset(p[2 * k + 2] * u, p[2 * k + 3] * u), w, StrokeCap.Round) }
    line(3f, 6.5f, 15.5f, 6.5f, 15.5f, 21f, 3f, 21f, 3f, 6.5f); line(3f, 17f, 7f, 12.5f, 10.5f, 16f, 12.5f, 14f, 15.5f, 17f); line(19.5f, 2f, 19.5f, 9f); line(16f, 5.5f, 23f, 5.5f)
}

/** What one step shows, what there is to choose, and the button that goes on. Beside each other where it's low. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepOf(app: ShareApp, s: ShareAt, shape: ShareShape, has: Boolean, e: StationEvent, p: Poster, tint: Color, side: Boolean, change: (ShareAt) -> Unit, designs: () -> Unit, go: () -> Unit, again: () -> Unit) {
    val step = SharePlan.step(app, shape, s.at) ?: return; val form = SharePlan.form(app, shape); val target = SharePlan.target(app, shape); val kind = SharePlan.kind(app, shape); val ctx = LocalContext.current
    @Composable fun body(m: Modifier) = when {
        step == ShareStep.UP -> Fitted(m) { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText(ShareStep.UP.label, style = words(60f, weight = 500, track = -0.04f, lead = 0.98f)); BasicText(SharePlan.UP, style = words(18f, Ink.textSecondary, lead = 1.4f))
            Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = again), Alignment.CenterStart) { BasicText("Open ${if (app == ShareApp.OTHER) "the list" else app.label} again", style = words(17f, tint)) }
        } }
        step == ShareStep.PICTURE -> Preview(e, p, kind ?: DesignKind.POST, tint, m)
        step == ShareStep.TITLE -> Fitted(m) { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { BasicText(PostPlan.title(p), style = words(34f, weight = 500, track = -0.02f, lead = 1.15f)); BasicText(SharePlan.TITLE_WHY, style = words(16f, QUIET)) } }
        form != null -> Fitted(m) { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PostPlan.fields(p).forEachIndexed { j, (name, text) -> val on = j == s.at - 1; Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                BasicText(name + if (j < s.at - 1) ", copied" else "", style = words(14f, QUIET))
                val said = if (j == 3) SharePlan.words(p).joinToString(" ") else text
                BasicText(said, style = words(if (!on) 17f else if (j == 3) 21f else 28f, if (on) Ink.text else QUIET, 500, -0.02f, 1.15f), maxLines = if (on) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            } }
            BasicText(form.how, style = words(15f, QUIET, lead = 1.4f))
        } }
        else -> Fitted(m) { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            BasicText(PosterPlan.big(p), style = words(34f, weight = 500, track = -0.02f, lead = 1.05f)); BasicText("${p.day}, ${p.hour}\n${p.place}", style = words(20f, lead = 1.4f))
            for (t in SharePlan.words(p)) BasicText(t, style = words(20f, Ink.textSecondary, lead = 1.4f))
        } }
    }
    @Composable fun chips() {
        val shapes = if (s.at == 1) SharePlan.shapes(app, has).takeIf { it.size > 1 }.orEmpty() else emptyList()
        if (s.at == 1) { val said = DesignPlan.history(DesignPlan.postsOf(DesignStore.log, e.id, app), DesignStore.own) { "${EventPlan.day(it, java.util.TimeZone.getDefault().id)}, ${EventPlan.clock(it, java.util.TimeZone.getDefault().id)}" }; if (said.isNotEmpty()) BasicText(said, style = words(14f, QUIET), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        if (shapes.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), Arrangement.Center) { for (x in shapes) Chip(x.label, x == shape, tint) { change(s.copy(shape = x, at = 1)) } }
        if (step == ShareStep.PICTURE && kind != null) DesignRail(e, p, kind, tint.toArgb(), if (side) 64.dp else 88.dp, { DesignStore.use(ctx, e.id, kind, it.id) }, designs)
    }
    val action = SharePlan.action(app, shape, s.at, true)
    if (side) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        body(Modifier.weight(1f).fillMaxHeight())
        Fitted(Modifier.weight(0.95f).fillMaxHeight()) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { chips(); FilledKey(action, tint, Modifier.fillMaxWidth(), true, go) } }
    } else Column(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) { body(Modifier.weight(1f).fillMaxWidth()); chips(); FilledKey(action, tint, Modifier.fillMaxWidth(), true, go) }
}

@Composable
internal fun Chip(text: String, on: Boolean, tint: Color, pick: () -> Unit) = Box(Modifier.heightIn(min = 48.dp).selectable(on, role = Role.RadioButton, onClick = pick).drawBehind { if (on) drawRect(tint, Offset(0f, size.height - 2.dp.toPx()), Size(size.width, 2.dp.toPx())) }.padding(horizontal = 9.dp), Alignment.Center) {
    BasicText(text, style = words(16f, if (on) Ink.text else QUIET), maxLines = 1)
}

/** The very picture that's handed over, smaller. */
@Composable
private fun Preview(e: StationEvent, p: Poster, kind: DesignKind, tint: Color, m: Modifier) = BoxWithConstraints(m, Alignment.Center) {
    val d = DesignStore.inUse(e, kind); val on = DesignPlan.sheet(kind)
    DesignView(e, p, d, on, tint.toArgb(), rememberSmallPhoto(e, 2), minOf(maxWidth, maxHeight * on.w / on.h), Modifier.border(1.dp, Ink.grid).semantics { contentDescription = "The picture, ${d.name}: ${PosterPlan.big(p)}. ${p.day}, ${p.hour}. ${p.place}" })
}

/** Out everywhere: the photo as it is. */
@Composable
private fun Whole(p: Poster, art: ShareArt?, photo: Boolean, tint: Color, n: Int, start: Dp, end: Dp, top: Dp, bottom: Dp, strips: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(if (photo) GROUND_OF else tint)) {
    val ink = if (photo) Color.White else GROUND_OF; val measure = rememberTextMeasurer(); val density = LocalDensity.current; val title = PosterPlan.big(p); val high = maxHeight; val inner = with(density) { (maxWidth - start - end).roundToPx() }
    val size = remember(title, inner, density.fontScale) { measure.title(title, listOf(76f, 66f) + TITLES, 1f, inner).first }; var words by remember { mutableIntStateOf(0) }; var foot by remember { mutableIntStateOf(0) }
    if (art != null) Image(art.lit, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
    val shade = remember(words, foot, high) { val h = with(density) { high.toPx() }.coerceAtLeast(1f); Brush.verticalGradient(*SharePlan.shade((words / h).coerceAtMost(1f), (1f - foot / h).coerceAtLeast(words / h)).map { (y, a) -> y to GROUND_OF.copy(alpha = a) }.toTypedArray()) }
    if (photo) Box(Modifier.fillMaxSize().background(shade))
    Fitted(Modifier.fillMaxWidth().heightIn(max = high * 0.6f).padding(start = start, end = end), Alignment.Top) {
        Column(Modifier.layout { m, c -> val q = m.measure(c); words = q.height; layout(q.width, q.height) { q.place(0, 0) } }.padding(top = top + 4.dp)) {
            val plate = if (photo) Modifier else Modifier.background(tint).padding(end = 8.dp)
            BasicText(title, plate.padding(bottom = 6.dp).semantics { heading() }, words(size, ink, 500, -0.045f, 0.98f)); for (t in listOf("${p.day}, ${p.hour}", p.place)) BasicText(t, plate, words(17f, ink, lead = 1.4f))
        }
    }
    Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().layout { m, c -> val q = m.measure(c); foot = q.height; layout(q.width, q.height) { q.place(0, 0) } }.then(if (photo) Modifier else Modifier.background(tint)).padding(start = start, end = end, top = 14.dp, bottom = bottom + 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        BasicText(SharePlan.wholeWord(n), Modifier.weight(1f), words(22f, ink, 500, -0.02f, 1.1f))
        Box(Modifier.weight(1f, false).heightIn(min = 48.dp).background(if (photo) Ink.text else GROUND_OF, RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = strips).padding(horizontal = 18.dp, vertical = 8.dp), Alignment.Center) { BasicText("Post again", style = words(16f, if (photo) GROUND_OF else Ink.text)) }
    }
}
