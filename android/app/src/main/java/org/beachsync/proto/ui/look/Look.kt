@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package org.beachsync.proto.ui.look

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.beachsync.proto.SourceKind
import org.beachsync.proto.ui.*
import kotlin.math.roundToInt

/*
 * The new look (hand-off 99): the switch, the text and the parts every screen in this folder is made of. The screens as they were are untouched beside it. Sizes and colours come from
 * the `look` block of design/tokens.json.
 */

/**
 * Settings › Look (user, 26 Dec 2026): Compact and Standard are the app's own screens, Clean the ones Desktop designed, in this folder. Somebody new starts with Clean, which asks the least of
 * them; a phone that already had Brocast keeps Standard. Read at once.
 */
object NewLook {
    var chosen by mutableStateOf(HomePreset.STANDARD); private set
    val on get() = chosen == HomePreset.CLEAN
    private var loaded = false
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val was = prefs(ctx).getString("look", null)
        // Decided once and kept, or the first update would move a new listener to another look.
        val new = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime } }.getOrDefault(false)
        // Up to 0.2.0 a new phone stored Clean but showed Standard, the switch being behind Test features: it keeps what it showed.
        val unseen = was != null && !prefs(ctx).getBoolean("lookShown", false) && !TestFeatures.on
        chosen = if (unseen) HomePreset.STANDARD else HomePreset.entries.firstOrNull { it.name == was } ?: if (new) HomePreset.CLEAN else HomePreset.STANDARD
        // "New home screen" off became the look V1.0 (31 Dec 2026).
        chosen = HomePreset.valueOf(org.beachsync.proto.LookPlan.withFirstHome(chosen.name, prefs(ctx).getBoolean("newHome", true)))
        if (prefs(ctx).contains("newHome")) prefs(ctx).edit().remove("newHome").apply()
        if (was != chosen.name || !prefs(ctx).getBoolean("lookShown", false)) prefs(ctx).edit().putString("look", chosen.name).putBoolean("lookShown", true).apply()
        LookLayout.load(ctx)
    }
    fun set(ctx: Context, to: HomePreset) { chosen = to; prefs(ctx).edit().putString("look", to.name).apply() }
    internal fun prefs(ctx: Context) = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE)
}

internal typealias L = LookTokens.Text
internal typealias LS = LookTokens.Size

private val SIDE = LS.side.dp

/** How far a card reaches past the text beside it. None among the cards of the Standard Home. */
internal val cardOut = androidx.compose.runtime.staticCompositionLocalOf { LS.cardOut.dp }

/** Large styles stop growing at a text size of 1.3 (h99 §5). */
@Composable
internal fun large(token: TextToken, sp: Float = token.size, tint: Color? = null): TextStyle {
    val scale = LocalDensity.current.fontScale
    val s = if (scale > 1.3f) sp * 1.3f / scale else sp
    return token.style(tint).copy(fontSize = s.sp, lineHeight = (s * 1.02f).sp, fontFeatureSettings = "tnum")
}

/** From here on a figure goes under its name instead of beside it (h99 §5). */
@Composable internal fun bigText() = LocalDensity.current.fontScale >= 1.29f

internal val nameStyle get() = L.name.style().copy(lineHeight = 21.sp)
internal val textStyle get() = L.text.style().copy(lineHeight = (L.text.size * L.textLine).sp)
internal val whatStyle get() = L.what.style().copy(lineHeight = (L.what.size * L.whatLine).sp)
internal val monoStyle get() = L.mono.style()
/** A word, not a figure, at the end of a line. */
internal val endStyle get() = L.text.style(Ink.text)

/** The sources' colours (h99 §3). The satellites have the station's. */
internal fun lookColour(k: SourceKind) = when (k) {
    SourceKind.SATELLITES -> Ink.accent; SourceKind.INTERNET -> Color(LookTokens.Colors.sourceInternet)
    SourceKind.NEARBY -> Color(LookTokens.Colors.sourceNearby); SourceKind.HOLD -> Color(LookTokens.Colors.sourceHold)
}

private val LINE = Color(LookTokens.Colors.lineButton)
private val DOT_OFF = Color(LookTokens.Colors.dotOff)

/** An icon as Desktop draws it: 24 by 24, a line of 1.7. */
internal enum class Glyph(vararg val paths: String) {
    BACK("M15 5l-7 7 7 7"), FIND("M4 8V5a1 1 0 0 1 1-1h3M16 4h3a1 1 0 0 1 1 1v3M20 16v3a1 1 0 0 1-1 1h-3M8 20H5a1 1 0 0 1-1-1v-3", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0"),
    SHARE("M12 15V4M8 8l4-4 4 4M5 13v6h14v-6"), ALL("M4 7h16M4 12h16M4 17h10"), CHEVRON("M6 9l6 6 6-6"), CROSS("M7 7l10 10M17 7L7 17"), GRIP("M5 9h14M5 15h14"), TICK("M5 13l4.5 4.5L19 7"),
    LOCK("M7 11h10a2 2 0 0 1 2 2v5a2 2 0 0 1 -2 2H7a2 2 0 0 1 -2 -2v-5a2 2 0 0 1 2 -2z", "M8 11V8a4 4 0 0 1 8 0v3");

    val drawn by lazy { paths.map { PathParser().parsePathString(it).toPath() } }
}

@Composable
internal fun Icon(g: Glyph, size: Dp = 22.dp, tint: Color = Ink.text, modifier: Modifier = Modifier) = Canvas(modifier.size(size)) {
    val s = this.size.minDimension / 24f
    scale(s, Offset.Zero) { for (p in g.drawn) drawPath(p, tint, style = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
}

@Composable
internal fun IconButton(g: Glyph, say: String, size: Dp = 22.dp, tint: Color = Ink.text, onClick: () -> Unit) =
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = say }, Alignment.Center) { Icon(g, size, tint) }

/** [by] wider than the column on both sides, so what's inside lines up with the text around it (cards). */
internal fun Modifier.outset(by: Dp) = layout { m, c ->
    val o = by.roundToPx()
    val wide = if (c.hasBoundedWidth) c.maxWidth + 2 * o else Constraints.Infinity
    val p = m.measure(c.copy(minWidth = if (c.hasBoundedWidth) wide else 0, maxWidth = wide))
    layout(p.width - 2 * o, p.height) { p.place(-o, 0) }
}

/** A page comes in with a short fade; none with Reduce motion or No flashing. */
@Composable
internal fun Modifier.pageFade(): Modifier {
    if (calm()) return this
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(LookTokens.Motion.page.toInt())) }
    return graphicsLayer { alpha = a.value }
}

/** Side space for the column: 20, or what a cutout or a wide window asks for. */
@Composable
internal fun sidePadding(): PaddingValues {
    val i = WindowInsets.safeDrawing.asPaddingValues()
    return PaddingValues(start = maxOf(SIDE, i.calculateLeftPadding(LayoutDirection.Ltr)), end = maxOf(SIDE, i.calculateRightPadding(LayoutDirection.Ltr)))
}

/**
 * A page: the back chevron, the title that stays, and one column that scrolls. [title] null: the page starts with its own. [lead]: one sentence under the title. [foot]: stays put at the
 * bottom. A page is never wider than a hand can read, 560.
 */
@Composable
internal fun LookPage(title: String?, back: () -> Unit, lead: String? = null, foot: (@Composable ColumnScope.() -> Unit)? = null, over: (@Composable BoxScope.() -> Unit)? = null, scroll: androidx.compose.foundation.ScrollState = rememberScrollState(), onView: ((Int) -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val pad = sidePadding(); val i = WindowInsets.safeDrawing.asPaddingValues()
    Box(Modifier.fillMaxSize().background(Ink.bg), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxSize().pageFade().padding(top = i.calculateTopPadding())) {
            Row(Modifier.fillMaxWidth().padding(pad).offset(x = (-13).dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) { IconButton(Glyph.BACK, "Back", onClick = back) }
            if (title != null) BasicText(title, Modifier.padding(pad).offset(x = (-2).dp, y = (-8).dp).semantics { heading() }, large(L.title, if (title.length > 14) L.titleLong else L.title.size))
            Column(Modifier.weight(1f).then(if (onView != null) Modifier.onSizeChanged { onView(it.height) } else Modifier).verticalScroll(scroll).padding(pad).padding(top = if (title == null) 4.dp else if (lead != null) 2.dp else 14.dp, bottom = if (foot == null) 28.dp + i.calculateBottomPadding() else 14.dp)) {
                if (lead != null) { BasicText(lead, style = textStyle); Gap(14.dp) }
                content()
            }
            if (foot != null) Column(Modifier.fillMaxWidth().padding(pad).padding(top = 8.dp, bottom = 24.dp + i.calculateBottomPadding()), Arrangement.spacedBy(6.dp), content = foot)
        }
        over?.invoke(this)
    }
}

/**
 * One line: a name, what it means under it, and at its end a figure (mono) or a word. The whole line is the target when it opens something; no chevron, no divider. With large text the
 * figure goes under the name. [talk]: said instead of the parts in their order.
 */
@Composable
internal fun LookRow(name: String, what: String? = null, figure: String? = null, word: String? = null, min: Dp = LS.row.dp, dim: Boolean = false, wordTint: Color? = null, whatTint: Color? = null, lead: (@Composable () -> Unit)? = null, end: (@Composable () -> Unit)? = null, talk: String? = null, whatLines: Int = 3, nameLines: Int = 2, onClick: (() -> Unit)? = null) {
    val under = bigText()
    @Composable fun tail(m: Modifier = Modifier) {
        if (figure != null) BasicText(figure, m, monoStyle, maxLines = if (under) 3 else 1, softWrap = under)
        // A person's or a station's name may be 32 letters long: it wraps, so it's never cut and the line keeps its own name.
        else if (word != null && !under && word.length > 24) BasicText(word, m.widthIn(max = 180.dp), endStyle.copy(color = wordTint ?: Ink.text, textAlign = androidx.compose.ui.text.style.TextAlign.End), maxLines = 3)
        else if (word != null) BasicText(word, m, endStyle.copy(color = wordTint ?: Ink.text), maxLines = if (under) 3 else 1, softWrap = under)
    }
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).heightIn(min = min).padding(vertical = 5.dp)
            .then(if (talk != null) Modifier.clearAndSetSemantics { contentDescription = talk } else Modifier.semantics(mergeDescendants = true) {}),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        lead?.invoke()
        Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
            BasicText(name, style = nameStyle.copy(color = if (dim) Ink.textSecondary else Ink.text), maxLines = if (under) 3 else nameLines, overflow = TextOverflow.Ellipsis)
            if (what != null) BasicText(what, style = whatStyle.copy(color = whatTint ?: whatStyle.color, lineHeight = 18.sp), maxLines = if (under) 6 else whatLines, overflow = TextOverflow.Ellipsis)
            if (under) tail()
        }
        if (!under) tail()
        end?.invoke()
    }
}

/** 24 of space, then what the lines below have in common. */
@Composable
internal fun LookGroup(name: String) = BasicText(name, Modifier.padding(top = LS.group.dp, bottom = 6.dp).semantics { heading() }, nameStyle.copy(color = Ink.muted))

/** A count and its words on one baseline: "12 reactions in the last minute". */
@Composable
internal fun LookCount(figure: String, words: String, top: Dp = LS.group.dp) = Row(Modifier.fillMaxWidth().padding(top = top, bottom = 6.dp).semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(10.dp)) {
    BasicText(figure, Modifier.alignByBaseline(), large(L.count))
    BasicText(words, Modifier.alignByBaseline().weight(1f, fill = false), nameStyle)
}

@Composable internal fun LookText(text: String, modifier: Modifier = Modifier, tint: Color? = null) = BasicText(text, modifier, textStyle.copy(color = tint ?: textStyle.color))
@Composable internal fun Gap(h: Dp) = Spacer(Modifier.height(h))

/** Tabs, or a choice of two to four: words, with a dot before the one you're on. The dots hang to the left, so the first word lines up with the text. */
@Composable
internal fun LookWords(options: List<String>, on: Int, modifier: Modifier = Modifier, pick: (Int) -> Unit) {
    FlowRow(modifier.offset(x = (-15).dp).selectableGroup(), Arrangement.spacedBy(LS.wordGap.dp)) {
        options.forEachIndexed { i, o ->
            Row(Modifier.heightIn(min = 46.dp).selectable(i == on, role = Role.Tab) { pick(i) }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.size(LS.wordDot.dp).background(if (i == on) Ink.accent else Color.Transparent, CircleShape))
                BasicText(o, style = nameStyle.copy(color = if (i == on) Ink.text else Ink.muted), maxLines = 1)
            }
        }
    }
}

/** The dot at the end of a line: filled is on, a ring is off. */
@Composable
internal fun Dot(on: Boolean, size: Dp = LS.dot.dp, tint: Color = Ink.accent) =
    Box(Modifier.size(size).then(if (on) Modifier.background(tint, CircleShape) else Modifier.border(LS.line.dp, DOT_OFF, CircleShape)))

@Composable
private fun DotRow(name: String, what: String?, on: Boolean, modifier: Modifier) = Row(modifier.fillMaxWidth().heightIn(min = LS.row.dp).padding(vertical = 5.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
        BasicText(name, style = nameStyle.copy(color = if (on) Ink.text else Ink.textSecondary))
        if (what != null) BasicText(what, style = whatStyle.copy(lineHeight = 18.sp))
    }
    Dot(on)
}

@Composable
internal fun LookSwitch(name: String, what: String?, on: Boolean, set: (Boolean) -> Unit) =
    DotRow(name, what, on, Modifier.toggleable(on, role = Role.Switch, onValueChange = set).semantics { stateDescription = if (on) "on" else "off" })

/** One of a few. Put them in a column with [selectableGroup]. */
@Composable
internal fun LookChoice(name: String, what: String?, on: Boolean, pick: () -> Unit) = DotRow(name, what, on, Modifier.selectable(on, role = Role.RadioButton, onClick = pick))

/** Technical detail and the like: a line whose chevron turns; what's in it opens in place and stays open until the page is left. */
@Composable
internal fun LookFold(name: String, what: String? = null, open: Boolean, set: (Boolean) -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val still = calm()
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(if (still) 0 else LookTokens.Motion.fold.toInt()), label = "fold")
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { set(!open) }.heightIn(min = LS.row.dp).padding(vertical = 5.dp).semantics(mergeDescendants = true) { stateDescription = if (open) "open" else "closed" }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) { BasicText(name, style = nameStyle); if (what != null) BasicText(what, style = whatStyle) }
            Icon(Glyph.CHEVRON, 16.dp, Ink.muted, Modifier.rotate(turn))
        }
        val ms = if (still) 0 else LookTokens.Motion.fold.toInt()
        AnimatedVisibility(open, enter = fadeIn(tween(ms)) + expandVertically(tween(ms)), exit = fadeOut(tween(ms)) + shrinkVertically(tween(ms))) { Column(Modifier.fillMaxWidth(), content = content) }
    }
}

/**
 * A slider: its name and value on one line, a thin line with a knob, a word at each end. [at] and [steps]: which of the steps, from 0. [value]: as it reads now. TalkBack moves it a step.
 */
@Composable
internal fun LookSlider(name: String, value: String, at: Int, steps: Int, low: String, high: String, what: String? = null, set: (Int) -> Unit) {
    val now by rememberUpdatedState(set); val here by rememberUpdatedState(at)
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp).semantics(mergeDescendants = true) {
        contentDescription = "$name, $value"; progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..(steps - 1).toFloat(), (steps - 2).coerceAtLeast(0))
        setProgress { v -> val to = v.roundToInt().coerceIn(0, steps - 1); if (to != here) { now(to); true } else false }
    }) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { BasicText(name, style = nameStyle); if (what != null) BasicText(what, style = whatStyle) }
            BasicText(value, style = endStyle)
        }
        val knob = LS.knob.dp
        Canvas(Modifier.fillMaxWidth().height(LS.slider.dp)
            .pointerInput(steps) { fun to(x: Float) { val r = knob.toPx() / 2; now((((x - r) / (size.width - 2 * r)) * (steps - 1)).roundToInt().coerceIn(0, steps - 1)) }; detectTapGestures { to(it.x) } }
            .pointerInput(steps) { fun to(x: Float) { val r = knob.toPx() / 2; now((((x - r) / (size.width - 2 * r)) * (steps - 1)).roundToInt().coerceIn(0, steps - 1)) }; detectHorizontalDragGestures { c, _ -> c.consume(); to(c.position.x) } }) {
            val r = knob.toPx() / 2; val y = center.y; val x = r + (size.width - 2 * r) * (if (steps > 1) at.toFloat() / (steps - 1) else 0f); val w = LS.line.dp.toPx()
            drawLine(Color(LookTokens.Colors.sliderLine), Offset(0f, y), Offset(size.width, y), w); drawLine(Ink.text, Offset(0f, y), Offset(x, y), w); drawCircle(Ink.text, r, Offset(x, y))
        }
        Row(Modifier.fillMaxWidth()) { BasicText(low, Modifier.weight(1f), whatStyle); BasicText(high, style = whatStyle) }
    }
}

internal enum class Btn { FILLED, LINE, TEXT }

/** 54 high and as wide as the page at its foot, 44 on a card. One filled button on a screen. */
@Composable
internal fun LookButton(text: String, kind: Btn = Btn.FILLED, small: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val h = if (small) LS.buttonCard.dp else LS.button.dp; val shape = RoundedCornerShape(50)
    val m = when (kind) { Btn.FILLED -> Modifier.background(if (enabled) Ink.accent else Ink.track, shape); Btn.LINE -> Modifier.border(LS.line.dp, LINE, shape); Btn.TEXT -> Modifier }
    Box((if (small) Modifier else Modifier.fillMaxWidth()).heightIn(min = if (kind == Btn.TEXT) 44.dp else h).clip(shape).then(m).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = if (kind == Btn.TEXT) 8.dp else 20.dp, vertical = 8.dp), Alignment.Center) {
        BasicText(text, style = L.name.style(when { !enabled -> Ink.muted; kind == Btn.FILLED -> Ink.onAccent; kind == Btn.TEXT -> Ink.accent; else -> Ink.text }).copy(fontSize = if (small) 15.sp else 16.sp, fontWeight = if (kind == Btn.TEXT) FontWeight(400) else FontWeight(500), textAlign = TextAlign.Center))
    }
}

/** Only for the clock, the time sources, a message and what's on now. */
@Composable
internal fun LookCard(modifier: Modifier = Modifier, gap: Dp = 14.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.outset(cardOut.current).clip(RoundedCornerShape(LS.cardRadius.dp)).background(Ink.surface).then(modifier).padding(horizontal = LS.cardPaddingH.dp, vertical = LS.cardPaddingV.dp), Arrangement.spacedBy(gap), content = content)

/** How far along, with no numbers on it. */
@Composable
internal fun LookBar(part: Float, tint: Color = Ink.text, height: Dp = LS.bar.dp, modifier: Modifier = Modifier) = Canvas(modifier.fillMaxWidth().height(height)) {
    val r = CornerRadius(2.dp.toPx()); drawRoundRect(Ink.grid, cornerRadius = r)
    if (part > 0f) drawRoundRect(tint, size = Size(size.width * part.coerceIn(0f, 1f), size.height), cornerRadius = r)
}

/**
 * A name as large as it fits: [sp], smaller where it's too wide, and two lines at [small]. Below that it's cut, as only names of sets and stations may be (h99 §5).
 */
@Composable
internal fun FitTitle(text: String, sp: Float, modifier: Modifier = Modifier, small: Float = 30f, weight: Int = 500) {
    val measure = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val sizes = listOf(sp) + listOf(44f, 38f, 34f, small).filter { it < sp }
        val styles = sizes.map { large(L.title, it).copy(fontWeight = FontWeight(weight)) }
        val wide = constraints.maxWidth
        val at = remember(text, wide, sizes, LocalDensity.current.fontScale) { styles.indexOfFirst { !measure.measure(text, it, maxLines = 1, softWrap = false).let { r -> r.size.width > wide } }.let { if (it < 0) styles.lastIndex else it } }
        BasicText(text, Modifier.offset(x = (-2).dp).semantics { heading() }, styles[at], maxLines = if (at == styles.lastIndex) 3 else 1, overflow = TextOverflow.Ellipsis)
    }
}
