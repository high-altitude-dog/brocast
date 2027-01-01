package org.beachsync.proto.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sin
import org.beachsync.proto.NameTag

/*
 * The shared pieces of the tuned look's sheets and settings (hand-offs 21 to 23), and Data and sharing. The made-up profiles, tuner and ledger that were here went on 27 Dec 2026
 * (question 38): what is real is on Swarm and on What leaves this phone.
 */

// ---- Shared pieces: sheet, toast, choice, rows, step slider ----

private val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }

internal fun DrawScope.monoText(text: String, x: Float, y: Float, sizeSp: Float, color: Color, align: Paint.Align = Paint.Align.CENTER) {
    drawIntoCanvas { c ->
        monoPaint.textSize = sizeSp.sp.toPx(); monoPaint.color = color.toArgb(); monoPaint.textAlign = align
        c.nativeCanvas.drawText(text, x, y, monoPaint)
    }
}

/** A bottom sheet over a dimmed screen. Tap outside, swipe the handle down or press Back to close. */
@Composable
internal fun Sheet(onClose: () -> Unit, container: Color = Ink.surface, content: @Composable ColumnScope.() -> Unit) {
    val close by rememberUpdatedState(onClose)
    BackHandler { close() }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).pointerInput(Unit) { detectTapGestures { close() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        val shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxHeight * 0.9f).background(container, shape).border(Tokens.Stroke.card.dp, Ink.border, shape)
                .pointerInput(Unit) { detectTapGestures { } }.navigationBarsPadding(),
        ) {
            var dragged by remember { mutableFloatStateOf(0f) }
            Box(
                Modifier.fillMaxWidth().height(28.dp).pointerInput(Unit) {
                    detectVerticalDragGestures(onDragStart = { dragged = 0f }, onDragEnd = { if (dragged > 60.dp.toPx()) close() }) { _, d -> dragged += d }
                },
                Alignment.Center,
            ) { Box(Modifier.size(40.dp, 4.dp).background(Ink.faint, RoundedCornerShape(2.dp))) }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
        }
    }
}

@Composable
internal fun Toast(text: String, action: String?, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).background(Ink.text, RoundedCornerShape(14.dp)).heightIn(min = 52.dp).padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(text, Modifier.weight(1f), Tokens.Text.body.style(Ink.bg))
        if (action != null) BasicText(action, Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onAction).padding(horizontal = 12.dp).wrapContentHeight(), Tokens.Text.bodyStrong.style(Ink.bg))
    }
}

/** A full-width segmented control. [underline] marks the option Auto picked. */
@Composable
internal fun Choice(options: List<String>, selected: Int, onSelect: (Int) -> Unit, underline: Int? = null, enabled: Boolean = true) {
    val r = Tokens.Radius.control.dp
    val small = options.size > 3
    Row(Modifier.fillMaxWidth().border(Tokens.Stroke.control.dp, Ink.grid, RoundedCornerShape(r)).selectableGroup()) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            val last = i == options.lastIndex
            val shape = RoundedCornerShape(if (i == 0) r else 0.dp, if (last) r else 0.dp, if (last) r else 0.dp, if (i == 0) r else 0.dp)
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).background(if (on) Ink.text else Color.Transparent, shape)
                    .drawBehind {
                        if (i > 0) drawLine(Ink.grid, Offset.Zero, Offset(0f, size.height), 1.dp.toPx())
                        if (underline == i && !on) drawLine(Ink.accent, Offset(4.dp.toPx(), size.height - 2.dp.toPx()), Offset(size.width - 4.dp.toPx(), size.height - 2.dp.toPx()), 3.dp.toPx())
                    }
                    .selectable(on, enabled, Role.RadioButton) { onSelect(i) },
                Alignment.Center,
            ) {
                BasicText(o, style = Tokens.Text.body.style(if (on) Ink.bg else Ink.text).copy(fontWeight = if (on) FontWeight.Bold else null, fontSize = if (small) 13.sp else 15.sp), maxLines = 1)
            }
        }
    }
}

@Composable
internal fun SwitchRow(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(on, role = Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BasicText(title, style = Tokens.Text.bodyStrong.style())
            BasicText(detail, style = Tokens.Text.small.style(Ink.textSecondary))
        }
        Spacer(Modifier.width(10.dp))
        SatellitesSwitch(on)
    }
}

/**
 * Settings › Data and sharing › Use Blossom servers (h73 §9): a real setting, sent to the engine at once. Off and greyed in Privacy mode,
 * where the app also refuses every Blossom request.
 */
@Composable
internal fun BlossomCard() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var on by remember { mutableStateOf(org.beachsync.proto.BlossomHttp.useServers(ctx)) }
    val privacy = org.beachsync.proto.PearsEngine.privacy
    Card(NameTag.IN_BLOSSOM_SERVERS) {
        Column(Modifier.alpha(if (privacy) 0.4f else 1f)) {
            SwitchRow(
                "Use Blossom servers",
                if (privacy) "Off in Privacy mode: a server would see this phone's address."
                else "A fallback when the station and listeners can't be reached. Servers see this phone's internet address and which set it fetched. Counts towards your mobile-data allowance.",
                on && !privacy,
            ) { if (!privacy) { on = it; org.beachsync.proto.PearsEngine.setUseBlossom(ctx, it) } }
        }
        org.beachsync.proto.PearsEngine.blossom?.takeIf { it.bytes > 0 }?.let { b ->
            BasicText("Since the engine started: %.1f MB, %,d blocks from Blossom".format(Locale.UK, b.bytes / 1e6, b.blocks), style = Tokens.Text.small.style(Ink.textSecondary))
        }
    }
}

@Composable
internal fun LinkRow(text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).background(Ink.surface, RoundedCornerShape(Tokens.Radius.card.dp))
            .border(Tokens.Stroke.card.dp, Ink.border, RoundedCornerShape(Tokens.Radius.card.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(text, Modifier.weight(1f), Tokens.Text.body.style())
        BasicText("›", style = Tokens.Text.screenTitle.style(Ink.textSecondary))
    }
}

@Composable
internal fun PillButton(text: String, filled: Boolean, onClick: () -> Unit) = IconPillButton(text, filled, null, onClick)

/** PillButton with an optional pictogram before the words (Scan a code). */
@Composable
internal fun IconPillButton(text: String, filled: Boolean, icon: (@Composable () -> Unit)?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    val base = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    Box(
        (if (filled) base.background(Ink.accent, shape) else base.border(Tokens.Stroke.emphasis.dp, Ink.text, shape)).clickable(role = Role.Button, onClick = onClick),
        Alignment.Center,
    ) {
        if (icon == null) BasicText(text, style = Tokens.Text.bodyStrong.style(if (filled) Ink.onAccent else Ink.text))
        else androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            icon()
            BasicText(text, style = Tokens.Text.bodyStrong.style(if (filled) Ink.onAccent else Ink.text))
        }
    }
}

/**
 * A slider that snaps to [count] steps, evenly spaced, so a log scale is just a list of log-spaced values.
 * With [low] it has two thumbs: the low one can't pass the high one.
 */
@Composable
internal fun StepSlider(
    name: String, count: Int, index: Int, onChange: (Int) -> Unit, ticks: List<Pair<Int, String>>, valueText: (Int) -> String,
    low: Int? = null, onLow: (Int) -> Unit = {},
) {
    val hi by rememberUpdatedState(index)
    val lo by rememberUpdatedState(low)
    val change by rememberUpdatedState(onChange)
    val changeLow by rememberUpdatedState(onLow)
    Canvas(
        Modifier.fillMaxWidth().height(48.dp)
            .semantics { contentDescription = name; stateDescription = if (low != null) "${valueText(low)} to ${valueText(index)}" else valueText(index) }
            .pointerInput(count, low != null) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val pad = 14.dp.toPx(); val w = size.width - 2 * pad
                    fun at(x: Float) = (((x - pad) / w) * (count - 1)).roundToInt().coerceIn(0, count - 1)
                    val start = at(down.position.x)
                    val l0 = lo
                    val useLow = l0 != null && (start < l0 || abs(start - l0) < abs(start - hi))
                    fun apply(x: Float) {
                        val i = at(x)
                        val l = lo
                        if (useLow && l != null) { val v = i.coerceAtMost(hi - 1); if (v != l) changeLow(v) }
                        else { val v = if (l != null) i.coerceAtLeast(l + 1) else i; if (v != hi) change(v) }
                    }
                    apply(down.position.x); down.consume()
                    drag(down.id) { c -> apply(c.position.x); c.consume() }
                }
            },
    ) {
        val pad = 14.dp.toPx(); val w = size.width - 2 * pad; val y = 16.dp.toPx()
        fun x(i: Int) = pad + w * i / (count - 1).coerceAtLeast(1)
        drawLine(Ink.track, Offset(pad, y), Offset(pad + w, y), 6.dp.toPx(), StrokeCap.Round)
        drawLine(Ink.accent, Offset(x(low ?: 0), y), Offset(x(index), y), 6.dp.toPx(), StrokeCap.Round)
        if (low != null) drawCircle(Ink.accent, 11.dp.toPx(), Offset(x(low), y))
        drawCircle(Ink.accent, 11.dp.toPx(), Offset(x(index), y))
        for ((i, t) in ticks) monoText(t, x(i), 42.dp.toPx(), 9f, Ink.muted, when (i) { 0 -> Paint.Align.LEFT; count - 1 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER })
    }
}

/** How long [mb] of music lasts. */
internal fun musicTimeText(mb: Double): String {
    val min = (mb / 1.17 / 72.0 * 60).roundToInt()
    return when { min < 60 -> "$min min"; min < 600 && min % 60 >= 15 && min % 60 < 45 -> "${min / 60}½ h"; else -> "${((min + 30) / 60)} h" }
}

// ---- Data and sharing ----

/** What the station's own servers and its chat do. The rest is on What leaves this phone. */
@Composable
fun DataSharingScreen(back: () -> Unit) {
    Named(NameTag.DATA)
    var chatSheet by remember { mutableStateOf(false) }   // Chat: the Keet explanation again (handoff-75 §2)
    Box(Modifier.fillMaxSize()) {
        Screen {
            ScreenHeader("Data and sharing", back)
            BlossomCard()
            LinkRow("Chat: how a station's Keet room works") { chatSheet = true }
        }
        if (chatSheet) KeetAboutSheet { chatSheet = false }
    }
}
