package org.beachsync.proto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.beachsync.proto.NameTag
import org.beachsync.proto.MoveIn
import org.beachsync.proto.MoveOut
import org.beachsync.proto.MovePlan
import org.beachsync.proto.Moved

// Brocast moving from one app id to another (docs/moving.md). The same pages in every look: nothing of the listener's own is here yet to say which.

@Composable
private fun Said(p: MovePlan.Page, part: Float? = null, first: () -> Unit = {}, second: () -> Unit = {}, back: (() -> Unit)? = null) = MessagePage(
    null, p.happened, p.means, back, title = "Brocast", note = p.note, first = p.first?.let { Act(it, go = first) }, second = p.second?.let { Act(it, Look.WORD, go = second) },
    middle = part?.let { x -> { Bar(x) } },
)

@Composable
private fun Bar(part: Float) = Box(Modifier.widthIn(max = 300.dp).fillMaxWidth().height(6.dp).background(Ink.border, CircleShape).semantics { progressBarRangeInfo = ProgressBarRangeInfo(part.coerceIn(0f, 1f), 0f..1f) }) {
    Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().background(Ink.accent, CircleShape))
}

/** The new app. [seen] goes up each time the page is looked at again. [go] runs what's due and calls back when a fresh process is; [next] makes one. */
@Composable
internal fun MoveInPage(seen: Int, go: (() -> Unit) -> Unit, next: () -> Unit, leave: () -> Unit) {
    Named(NameTag.MOVE_IN)
    val ctx = LocalContext.current
    var step by remember { mutableStateOf(MoveIn.step(ctx)) }
    var beside by remember { mutableStateOf<Pair<MovePlan.Beside, MoveIn.Old?>?>(null) }; var looks by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }; var fresh by remember { mutableStateOf(false) }
    val start = { if (!running) { running = true; go { next() } } }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { MoveIn.settle(ctx) }; step = MoveIn.step(ctx)
        if (step != MovePlan.Step.ASK) start()
        while (true) { delay(300); step = MoveIn.step(ctx) }
    }
    LaunchedEffect(looks, seen) { if (!running) beside = withContext(Dispatchers.IO) { MoveIn.look(ctx) } }
    val old = beside?.second
    val failed = MoveIn.failed
    LaunchedEffect(failed) { if (failed != null) running = false }
    when {
        failed != null -> Said(MovePlan.cant(failed.first, failed.second, step == MovePlan.Step.MUSIC), first = start, second = leave, back = leave)
        running && step == MovePlan.Step.MUSIC -> Said(MovePlan.music(MoveIn.done, MoveIn.of), MoveIn.part)
        running && step == MovePlan.Step.PLACE -> Said(MovePlan.PLACING, 1f)
        running -> Said(MovePlan.COPYING, MoveIn.part, second = { MoveIn.cancel() })
        fresh -> Said(MovePlan.fresh(old?.station == true), first = { fresh = false }, second = { MoveIn.set(ctx, MovePlan.Step.FRESH); next() }, back = { fresh = false })
        old != null -> Said(MovePlan.offer(old.station, old.sets, old.bytes), first = start, second = { fresh = true }, back = leave)
        beside == null || step != MovePlan.Step.ASK -> {}
        beside?.first == MovePlan.Beside.OLDER -> Said(MovePlan.UPDATE, first = { looks++ }, second = { fresh = true }, back = leave)
        beside?.first == MovePlan.Beside.READY -> Said(MovePlan.NO_ANSWER, first = { looks++ }, second = { fresh = true }, back = leave)
        else -> LaunchedEffect(Unit) { MoveIn.set(ctx, MovePlan.Step.FRESH); next() }   // it has moved out before, or has been removed meanwhile: nothing to offer
    }
}

/** The old app. [seen] goes up each time the page is looked at again. */
@Composable
internal fun MoveOutPage(seen: Int, goOn: () -> Unit, open: () -> Unit, remove: () -> Unit) {
    Named(NameTag.MOVE_OUT)
    val ctx = LocalContext.current
    var out by remember(seen) { mutableStateOf(Moved.out(ctx)) }; var left by remember { mutableIntStateOf(0) }
    val here = remember(seen) { Moved.to(ctx)?.let { ctx.packageManager.getLaunchIntentForPackage(it) } != null }
    LaunchedEffect(seen) { while (true) { out = Moved.out(ctx); if (out == MovePlan.Out.GONE) left = withContext(Dispatchers.IO) { MoveOut.left(ctx) }; delay(2000) } }
    if (out == MovePlan.Out.GONE) Said(MovePlan.gone(left, here), first = open, second = remove, back = null) else Said(MovePlan.GOING, second = goOn, back = null)
}
