package org.beachsync.proto.ui

import android.Manifest
import android.app.Activity
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.beachsync.proto.NameTag
import org.beachsync.proto.Gatherer
import org.beachsync.proto.Gatherer.Group
import org.beachsync.proto.Gatherer.Is
import org.beachsync.proto.Identity
import org.beachsync.proto.PearsEngine
import org.beachsync.proto.Rpc
import org.beachsync.proto.lowBits
import org.beachsync.proto.ui.look.LookBeforeWords
import org.beachsync.proto.ui.look.LookCheckWords
import org.beachsync.proto.ui.look.LookGather
import org.beachsync.proto.ui.look.LookMeet
import org.beachsync.proto.ui.look.LookMix
import org.beachsync.proto.ui.look.LookName
import org.beachsync.proto.ui.look.LookScribble
import org.beachsync.proto.ui.look.LookWelcome
import org.beachsync.proto.ui.look.LookWords24
import org.beachsync.proto.ui.look.NewLook

/**
 * The listener's identity (hand-off 24; docs/keys.md; Identity.kt). MAKE is the wizard: gathering starts while its first page is read, and nothing on the
 * phone changes until the listener keeps the name. NAME, BACKUP and RESTORE are the single pages Settings opens. COMPUTER is still a demo: the seeder on a
 * computer keeps its own key.
 */
enum class IdentityAt { MAKE, NAME, BACKUP, RESTORE, COMPUTER }

private val STEP_NAMES = listOf("WELCOME", "GATHER", "ADD YOURS", "MIX", "YOUR NAME", "BACK UP")

private fun bytesText(b: Int) = if (b < 1000) "$b B" else "%.1f KB".format(java.util.Locale.UK, b / 1000.0)
private fun shownNym(nym: String) = nym.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

/** [playing]: music is on, so the microphone isn't opened. */
@Composable
fun IdentityWizard(startAt: IdentityAt, playing: Boolean, state: BenchState? = null, actions: BenchActions? = null, close: () -> Unit) {
    val ctx = LocalContext.current
    var at by remember { mutableStateOf(startAt) }
    LaunchedEffect(Unit) { Identity.load(ctx) }
    when (at) {
        IdentityAt.MAKE -> Wizard(playing) { if (startAt == IdentityAt.MAKE) close() else at = startAt }
        IdentityAt.NAME -> { BackHandler(onBack = close); NamePage(state, actions, { at = IdentityAt.MAKE }, { at = IdentityAt.BACKUP }, { at = IdentityAt.RESTORE }, close) }
        IdentityAt.BACKUP -> { val back = { if (startAt == IdentityAt.BACKUP) close() else at = startAt }; BackHandler(onBack = back); BackupPages(null, back, back) }
        IdentityAt.RESTORE -> { val back = { if (startAt == IdentityAt.RESTORE) close() else at = startAt }; BackHandler(onBack = back); RestoreName(back) }
        IdentityAt.COMPUTER -> { BackHandler(onBack = close); if (NewLook.on) org.beachsync.proto.ui.look.LookKeeper(state, close) else KeeperPage(state, close) }
    }
}

@Composable
private fun Wizard(playing: Boolean, close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableIntStateOf(0) }
    var round by remember { mutableIntStateOf(0) }   // another go at gathering, after a fault
    val gatherer = remember(round) { Gatherer(ctx) }
    DisposableEffect(gatherer) { onDispose { gatherer.end() } }
    var rows by remember { mutableStateOf(gatherer.rows()) }
    LaunchedEffect(gatherer, step) { while (step < 3) { rows = gatherer.rows(); delay(250) } }
    var made by remember { mutableStateOf<Identity.Made?>(null) }
    var fault by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun mix(before: Identity.Made?) {
        if (busy) return
        busy = true; fault = null
        scope.launch {
            try { made = Identity.mix(ctx, if (before == null) withContext(Dispatchers.IO) { gatherer.take() } else org.json.JSONArray(), before) }
            catch (e: Rpc.RpcException) { fault = e.message ?: e.code }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { fault = e.javaClass.simpleName }
            busy = false
        }
    }
    LaunchedEffect(step) { if (step == 3 && made == null) mix(null) }
    // What was gathered is mixed once: from there, back is out. Once the name is kept, back only leaves the backup for later.
    BackHandler { if (step in 1..2) step-- else if (step == 4 && !busy) { fault = null; step = 3 } else if (!busy) close() }
    val m = made
    val keep = {
        if (m != null) {
            busy = true; fault = null
            scope.launch {
                try { Identity.use(ctx, m); step = 5 } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; fault = "It couldn't be kept. Try again." }
                busy = false
            }
        }
    }
    val afresh = { made = null; fault = null; round++; step = 1 }
    if (NewLook.on && step < 5) {
        when (step) {
            0 -> LookWelcome(rows.count { it.state == Is.USED || (it.state == Is.GATHERING && it.bytes > 0) }, { step = 1 }, close)
            1 -> Gather(rows, playing, gatherer, { step = 2 }, { step = 3 }) { step = 0 }
            2 -> LookScribble(gatherer, { step = 3 }) { step = 1 }
            3 -> LookMix(m, rows.associate { it.id to it.name }, fault, afresh, { step = 4 }) { if (!busy) close() }
            else -> if (m != null) LookMeet(m, busy, fault, { mix(m) }, keep) { if (!busy) { fault = null; step = 3 } }
        }
        return
    }
    when (step) {
        0 -> Welcome(rows) { step = 1 }
        1 -> Gather(rows, playing, gatherer, { step = 2 })
        2 -> AddYours(gatherer) { step = 3 }
        3 -> Mix(m, fault, afresh) { step = 4 }
        4 -> if (m != null) MeetName(m, busy, fault, { mix(m) }, keep)
        else -> BackupPages(5, close, close)
    }
}

@Composable
private fun WizardPage(step: Int?, buttons: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Ink.bg).safeDrawingPadding().padding(horizontal = Tokens.Space.screenPaddingSide.dp)) {
        if (step != null) Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 0..5) Box(Modifier.weight(1f).height(3.dp).background(if (i < step) Ink.accent else if (i == step) Ink.text else Ink.track, RoundedCornerShape(2.dp)))
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp)) {
            BasicText(if (step != null) "YOUR IDENTITY · ${step + 1} OF 6" else "YOUR IDENTITY", Modifier.weight(1f), Tokens.Text.cardLabel.style())
            if (step != null) BasicText(STEP_NAMES[step], style = Tokens.Text.cardLabel.style())
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            content()
            Spacer(Modifier.height(8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { buttons() }
    }
}

@Composable
private fun Title(text: String) = BasicText(text, style = Tokens.Text.screenTitle.style().copy(fontSize = 28.sp))

@Composable
private fun Lead(text: String) = BasicText(text, style = Tokens.Text.body.style(Ink.textSecondary).copy(fontSize = 16.sp))

@Composable
private fun RowScope.Primary(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.pill.dp)
    Box(
        Modifier.weight(1f).heightIn(min = 56.dp).background(if (enabled) Ink.accent else Ink.surface, shape).clickable(enabled, role = Role.Button, onClick = onClick),
        Alignment.Center,
    ) { BasicText(text, style = Tokens.Text.bodyStrong.style(if (enabled) Ink.onAccent else Ink.muted).copy(fontSize = 17.sp)) }
}

@Composable
private fun Outline(text: String, onClick: () -> Unit) {
    BasicText(
        text,
        Modifier.heightIn(min = 56.dp).border(Tokens.Stroke.emphasis.dp, Ink.grid, RoundedCornerShape(Tokens.Radius.pill.dp)).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp).wrapContentHeight(),
        Tokens.Text.body.style().copy(fontSize = 17.sp),
    )
}

@Composable
private fun Tag(text: String, color: Color) {
    BasicText(text, Modifier.background(color, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 3.dp), Tokens.Text.cardLabel.style(Ink.bg))
}

@Composable
private fun Tick(text: String) = Row {
    BasicText("✓", Modifier.width(28.dp), Tokens.Text.body.style(Ink.accent))
    BasicText(text, Modifier.weight(1f), Tokens.Text.body.style())
}

// ---- 1 Welcome ----

@Composable
private fun Welcome(rows: List<Gatherer.Row>, next: () -> Unit) {
    Named(NameTag.NAME_WELCOME)
    val sources = rows.count { it.state == Is.USED || (it.state == Is.GATHERING && it.bytes > 0) }
    WizardPage(0, { Primary("Start", onClick = next) }) {
        Canvas(Modifier.padding(vertical = 8.dp).size(56.dp)) {
            val w = 3.dp.toPx()
            drawCircle(Ink.accent, size.width * 0.22f, Offset(size.width * 0.3f, size.height * 0.5f), style = Stroke(w))
            drawLine(Ink.accent, Offset(size.width * 0.52f, size.height * 0.5f), Offset(size.width * 0.95f, size.height * 0.5f), w, StrokeCap.Round)
            drawLine(Ink.accent, Offset(size.width * 0.8f, size.height * 0.5f), Offset(size.width * 0.8f, size.height * 0.68f), w, StrokeCap.Round)
            drawLine(Ink.accent, Offset(size.width * 0.92f, size.height * 0.5f), Offset(size.width * 0.92f, size.height * 0.64f), w, StrokeCap.Round)
        }
        Title("Your phone makes its own identity.")
        Lead("No account, no email, no server. Your phone makes a key from its own randomness, and the key never leaves it.")
        Tick("Your name for other listeners comes from your key.")
        Tick("Other phones know yours by it, so nobody else can be you.")
        Tick("It takes about 10 seconds.")
        BasicText("● Already gathering: $sources sources while you read", style = Tokens.Text.small.style(Ink.accent))
    }
}

// ---- 2 Gathering ----

@Composable
private fun Gather(rows: List<Gatherer.Row>, playing: Boolean, gatherer: Gatherer, next: () -> Unit, mix: () -> Unit = next, back: () -> Unit = {}) {
    Named(if (NewLook.on) NameTag.NAME_GATHER_V3 else NameTag.NAME_GATHER)
    val ctx = LocalContext.current
    var ask by remember { mutableStateOf(false) }
    var looking by remember { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        if (got[Manifest.permission.CAMERA] == true) looking = true else gatherer.listenAndLook(playing, null)
    }
    val waiting = rows.count { it.state == Is.GATHERING }
    val dropped = rows.count { it.state == Is.DROPPED }
    val used = rows.filter { it.state == Is.USED || it.state == Is.GATHERING }
    if (looking) { DarkPage { looking = false; gatherer.listenAndLook(playing, it) }; return }
    Box(Modifier.fillMaxSize()) {
        if (NewLook.on) LookGather(rows, playing, { ask = true }, next, mix, back) else WizardPage(1, { Primary("Next", waiting == 0 && !looking, next) }) {
            Title("Gathering randomness")
            Lead("Every source this phone has. You see each one's name and how much it gave, never what it gave.")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    BasicText("${used.size} sources", style = Tokens.Text.value.style().copy(fontSize = 30.sp))
                    BasicText(if (waiting > 0) "$waiting still gathering" else if (dropped > 0) "✓ enough · $dropped dropped" else "✓ enough", style = Tokens.Text.small.style(Ink.textSecondary))
                }
                Column(horizontalAlignment = Alignment.End) {
                    BasicText(bytesText(used.sumOf { it.bytes }), style = Tokens.Text.value.style().copy(fontSize = 30.sp))
                    BasicText("raw noise, not key size", style = Tokens.Text.small.style(Ink.textSecondary))
                }
            }
            for ((head, group) in listOf("MACHINE · ALWAYS USED" to Group.MACHINE, "SENSORS · 3 s" to Group.SENSOR, "OTHER" to Group.OTHER)) {
                val list = rows.filter { it.group == group }
                if (list.isEmpty()) continue
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    BasicText(head, Modifier.weight(1f), Tokens.Text.cardLabel.style())
                    BasicText("${list.count { it.state == Is.USED }} of ${list.size}", style = Tokens.Text.small.style(Ink.textSecondary))
                }
                for (row in list) SourceRow(row)
            }
            BasicText("Dropped means no noise: a sensor that reads the same every time adds nothing, so it's left out and listed here.", style = Tokens.Text.small.style(Ink.textSecondary))
            if (rows.none { it.id == "camera-dark" }) Card(NameTag.IN_NEW_NAME_CAMERA_AND_MICROPHONE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        BasicText("Also use the camera and microphone?", style = Tokens.Text.bodyStrong.style())
                        BasicText("A dark photo with your finger over the lens, and 1 s of room noise. Asks permission; nothing is kept.", style = Tokens.Text.small.style(Ink.textSecondary))
                    }
                    Spacer(Modifier.width(8.dp))
                    Outline("Add") { ask = true }
                }
            }
        }
        if (ask) Sheet({ ask = false }) {
            Named(NameTag.SHEET_NOISE)
            BasicText("Camera and microphone", style = Tokens.Text.screenTitle.style().copy(fontSize = 20.sp))
            BasicText("Cover the lens on the back with a finger: the noise in one dark photo is used. " + (if (playing) "The microphone is left out while music plays." else "Then 1 s of room noise from the microphone.") +
                " Only the lowest bits of each are taken, too few to see or hear anything in, and nothing is kept.", style = Tokens.Text.body.style(Ink.textSecondary))
            PillButton(if (playing) "Add the camera" else "Add both", true) { ask = false; permissions.launch(if (playing) arrayOf(Manifest.permission.CAMERA) else arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }
            PillButton("Not now", false) { ask = false }
        }
    }
}

private const val DARK = 24          // the mean of 0 to 255 that counts as covered
private const val SEEN = 72          // points across the small picture in the ring

/**
 * Cover the lens (hand-off 97): the ring fills as the camera's picture darkens, and once it has been dark for half a second that one picture is taken by itself.
 * Only the two lowest bits of each of its points go on. The small picture in the ring is what the camera sees; neither is kept.
 */
@Composable
private fun DarkPage(done: (ByteArray?) -> Unit) {
    Named(NameTag.NAME_DARK)
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(done)
    var covered by remember { mutableFloatStateOf(0f) }
    var sees by remember { mutableStateOf<Pair<androidx.compose.ui.graphics.ImageBitmap, Int>?>(null) }
    val ring by androidx.compose.animation.core.animateFloatAsState(covered, androidx.compose.animation.core.tween(200), label = "covered")
    DisposableEffect(Unit) {
        val exec = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(ctx)
        val since = SystemClock.uptimeMillis()
        var over = false       // main thread only
        var lightest = 60f; var darkAt = 0L; var frame = 0   // the camera's thread only
        val finish = { b: ByteArray? -> main.execute { if (!over) { over = true; latest(b) } } }
        val future = ProcessCameraProvider.getInstance(ctx)
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        analysis.setAnalyzer(exec) { img ->
            img.use {
                val now = SystemClock.uptimeMillis()
                if (now - since <= 700) return@use   // the first pictures are black whatever the camera sees
                val plane = it.planes[0]
                val y = ByteArray(plane.buffer.remaining()).also { b -> plane.buffer.get(b) }
                var sum = 0L
                for (i in y.indices step 64) sum += y[i].toInt() and 0xff
                val mean = sum.toFloat() / (y.size / 64 + 1)
                lightest = maxOf(lightest, mean)
                val f = ((lightest - mean) / (lightest - DARK)).coerceIn(0f, 1f)
                if (mean < DARK) { if (darkAt == 0L) darkAt = now } else darkAt = 0L
                if (frame++ % 3 == 0) {
                    val side = minOf(it.width, it.height); val x0 = (it.width - side) / 2; val y0 = (it.height - side) / 2
                    val px = IntArray(SEEN * SEEN) { k ->
                        val v = y[(y0 + k / SEEN * side / SEEN) * plane.rowStride + (x0 + k % SEEN * side / SEEN) * plane.pixelStride].toInt() and 0xff
                        (0xff shl 24) or (v shl 16) or (v shl 8) or v
                    }
                    val small = android.graphics.Bitmap.createBitmap(px, SEEN, SEEN, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
                    val turn = it.imageInfo.rotationDegrees
                    main.execute { if (!over) { covered = f; sees = small to turn } }
                }
                if (darkAt > 0 && now - darkAt >= 500) finish(lowBits(y, 2, 16_384))
                y.fill(0)
            }
        }
        future.addListener({ if (!over) runCatching { future.get().bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis) }.onFailure { finish(null) } }, main)
        onDispose { over = true; if (future.isDone) runCatching { future.get().unbind(analysis) }; exec.shutdown() }
    }
    val skip = { latest(null) }
    MessagePage(null, "Cover the lens", "With a finger. One dark picture is full of noise nobody can guess. It’s used once and never kept.", skip, 44f,
        first = Act("Not dark enough yet", on = false) {}, second = Act("Skip this", Look.WORD, go = skip), middle = {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), Alignment.Center) {
                Canvas(Modifier.size(190.dp).semantics { contentDescription = "What the camera sees"; progressBarRangeInfo = ProgressBarRangeInfo(covered, 0f..1f) }) {
                    val w = 3.dp.toPx(); val r = size.minDimension / 2 - w / 2
                    drawCircle(Ink.track, r, style = Stroke(w))
                    drawArc(Ink.accent, -90f, 360f * ring, false, Offset(center.x - r, center.y - r), androidx.compose.ui.geometry.Size(2 * r, 2 * r), style = Stroke(w, cap = StrokeCap.Round))
                    val hole = r - 9.dp.toPx()
                    drawCircle(Color.Black, hole)
                    sees?.let { (b, turn) ->
                        val clip = androidx.compose.ui.graphics.Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, hole)) }
                        clipPath(clip) { rotate(turn.toFloat(), center) { drawImage(b, dstOffset = androidx.compose.ui.unit.IntOffset((center.x - hole).toInt(), (center.y - hole).toInt()), dstSize = androidx.compose.ui.unit.IntSize((2 * hole).toInt(), (2 * hole).toInt())) } }
                    }
                }
            }
        })
}

@Composable
private fun SourceRow(row: Gatherer.Row) {
    val used = row.state == Is.USED
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(when (row.state) { Is.GATHERING -> "◌"; Is.DROPPED -> "✕"; Is.OFF -> "–"; Is.USED -> "✓" }, Modifier.width(30.dp), Tokens.Text.body.style(if (used) Ink.accent else Ink.muted))
        Column(Modifier.weight(1f)) {
            BasicText(row.name, style = Tokens.Text.body.style(if (row.state == Is.DROPPED) Ink.muted else Ink.text).copy(textDecoration = if (row.state == Is.DROPPED) TextDecoration.LineThrough else null))
            BasicText(row.id, style = Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 10.sp))
        }
        BasicText(
            when (row.state) { Is.GATHERING -> if (row.bytes > 0) bytesText(row.bytes) + "…" else "gathering…"; Is.DROPPED -> "dropped · ${row.why}"; Is.OFF -> row.why ?: "not used"; Is.USED -> bytesText(row.bytes) },
            style = Tokens.Text.valueSmall.style(if (used) Ink.text else Ink.textSecondary).copy(fontSize = 12.sp),
        )
    }
}

// ---- 3 Add yours ----

@Composable
private fun AddYours(gatherer: Gatherer, next: () -> Unit) {
    Named(NameTag.NAME_SCRIBBLE)
    var mode by remember { mutableIntStateOf(0) }
    val trail = remember { mutableStateListOf<Offset>() }
    var count by remember { mutableIntStateOf(0) }
    var moved by remember { mutableIntStateOf(0) }
    DisposableEffect(mode) { gatherer.move(mode == 1); onDispose { gatherer.move(false) } }
    LaunchedEffect(mode) { while (mode == 1) { moved = gatherer.motionBytes; delay(200) } }
    WizardPage(2, {
        if (count == 0 && moved == 0) Outline("Skip", next)
        Primary("Add it and mix", count > 0 || moved > 0, next)
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag("OPTIONAL", Ink.textSecondary)
            BasicText("  Your key is already safe without this", style = Tokens.Text.small.style(Ink.textSecondary))
        }
        Title("Add your own randomness")
        Lead("Some people like to put a bit of themselves in. Every wobble of your finger goes into the mix as an extra source.")
        Choice(listOf("Scribble", "Move the phone"), mode, { mode = it })
        val shape = RoundedCornerShape(Tokens.Radius.card.dp)
        if (mode == 0) Canvas(
            Modifier.fillMaxWidth().height(300.dp).pad(shape).pointerInput(gatherer) {
                detectDragGestures { change, _ ->
                    val p = change.position
                    gatherer.touched(p.x, p.y, change.pressure, change.uptimeMillis)
                    trail.add(p); count++
                    if (trail.size > 300) trail.removeAt(0)
                }
            },
        ) {
            for (i in 1 until trail.size) {
                val a = i.toFloat() / trail.size
                drawLine(Ink.accent.copy(alpha = 0.15f + 0.6f * a), trail[i - 1], trail[i], 2.dp.toPx(), StrokeCap.Round)
            }
            trail.lastOrNull()?.let { drawCircle(Ink.accent.copy(alpha = 0.25f), 16.dp.toPx(), it); drawCircle(Ink.accent, 16.dp.toPx(), it, style = Stroke(1.5.dp.toPx())) }
            if (trail.isEmpty()) monoText("Scribble anywhere in here", size.width / 2, size.height / 2, 12f, Ink.textSecondary)
        } else Box(Modifier.fillMaxWidth().height(300.dp).pad(shape), Alignment.Center) {
            BasicText("Wave the phone about.", style = Tokens.Text.body.style(Ink.textSecondary).copy(textAlign = TextAlign.Center))
        }
        Row(Modifier.fillMaxWidth()) {
            BasicText("Added", Modifier.weight(1f), Tokens.Text.body.style())
            BasicText(listOfNotNull(if (count > 0 || moved == 0) "$count touch points" else null, if (moved > 0) bytesText(moved) + " of movement" else null).joinToString(" · "), style = Tokens.Text.valueSmall.style(Ink.accent))
        }
        BasicText("We don't count this in bits: how unpredictable a scribble is can't be measured, so the key never depends on it.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

private fun Modifier.pad(shape: RoundedCornerShape): Modifier = this.then(Modifier.background(Ink.bg, shape).border(1.dp, Ink.grid, shape))

// ---- 4 Mixing ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Mix(made: Identity.Made?, fault: String?, again: () -> Unit, next: () -> Unit) {
    Named(NameTag.NAME_MIX)
    var how by remember { mutableStateOf(false) }
    if (fault != null) { WizardPage(3, { Primary("Try again", onClick = again) }) {
        BasicText("STOPPED", style = Tokens.Text.cardLabel.style(Ink.danger))
        Title("No key was made")
        Lead(if ("SOURCE" in fault) "One of the phone's own generators gave something that can't be right. A sensor that does that is only left out, but this stops everything: a key is never made from doubtful numbers." else "The mesh part of the app didn't answer.")
        BasicText(fault.take(120), style = Tokens.Text.valueSmall.style(Ink.textSecondary))
    }; return }
    WizardPage(3, { Primary(if (made == null) "Mixing…" else "Meet your name", made != null, next) }) {
        Title("Mixing")
        Lead(if (made == null) "All sources go through one hash into a 32-byte seed." else "All ${made.used.size} sources went through one hash into a 32-byte seed. Everything this phone is on the mesh comes from that seed.")
        Card(NameTag.IN_NEW_NAME_WHAT_WENT_IN) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((id, on) in made?.used.orEmpty().map { it.first to true } + made?.dropped.orEmpty().map { it to false }) {
                    val chip = id.removePrefix("sensor-")
                    BasicText(
                        if (on) chip else "$chip ×", Modifier.alpha(if (on) 1f else 0.45f).border(1.dp, Ink.grid, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                        Tokens.Text.valueSmall.style().copy(fontSize = 11.sp),
                    )
                }
            }
            BasicText("↓", Modifier.fillMaxWidth(), Tokens.Text.body.style(Ink.accent).copy(textAlign = TextAlign.Center))
            Column(
                Modifier.fillMaxWidth().background(Ink.accent.copy(alpha = 0.08f), RoundedCornerShape(12.dp)).border(1.5.dp, Ink.accent, RoundedCornerShape(12.dp)).padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BasicText("Mixed with keyed BLAKE2b", style = Tokens.Text.bodyStrong.style())
                BasicText("each source tagged with its name and length", style = Tokens.Text.small.style(Ink.textSecondary))
            }
            BasicText("↓", Modifier.fillMaxWidth(), Tokens.Text.body.style(Ink.accent).copy(textAlign = TextAlign.Center))
            Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                val cell = 12.dp.toPx(); val gap = 2.dp.toPx()
                val x0 = (size.width - 16 * (cell + gap)) / 2
                for (i in 0 until 32) drawRoundRect(if (made != null) Ink.accent else Ink.track, Offset(x0 + (i % 16) * (cell + gap), (i / 16) * (cell + gap)), androidx.compose.ui.geometry.Size(cell, cell * 0.8f), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
            }
            BasicText("Your 32-byte seed", Modifier.fillMaxWidth(), Tokens.Text.bodyStrong.style().copy(textAlign = TextAlign.Center))
            BasicText("shown as cells, never as values", Modifier.fillMaxWidth(), Tokens.Text.small.style(Ink.textSecondary).copy(textAlign = TextAlign.Center))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((t, d) in listOf("Your key" to "Ed25519: how other phones know yours", "Your name" to "worked out from the key")) {
                    Column(Modifier.weight(1f).fillMaxHeight().border(1.dp, Ink.grid, RoundedCornerShape(10.dp)).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        BasicText(t, style = Tokens.Text.bodyStrong.style().copy(fontSize = 13.sp, textAlign = TextAlign.Center))
                        BasicText(d, style = Tokens.Text.small.style(Ink.textSecondary).copy(fontSize = 11.sp, textAlign = TextAlign.Center))
                    }
                }
            }
        }
        Card(NameTag.IN_NEW_NAME_HOW_THIS_WORKS) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button) { how = !how }, verticalAlignment = Alignment.CenterVertically) {
                BasicText("How this works", Modifier.weight(1f), Tokens.Text.bodyStrong.style())
                BasicText(if (how) "︿" else "﹀", style = Tokens.Text.body.style(Ink.textSecondary))
            }
            if (how) for ((t, d) in listOf(
                "Strongest source wins" to "Mixing with a keyed hash means the seed is at least as unpredictable as the best single source. A weak or broken source can't make it worse; it can only be dropped.",
                "Never from you alone" to "Brocast refuses to make a key from your scribble alone (the \"brain wallet\" mistake), and stops if fewer than two machine sources work.",
                "Everything comes from the seed by hashing" to "The key is made from a hash of the seed with its own label, so the seed can't be worked back from it.",
                "Clamping, and why your seed isn't touched" to "Ed25519 clears and sets a few bits of a hash of the seed, as its standard requires, to keep keys away from weak points on the curve. That's where its ~128-bit strength comes from. The seed itself keeps all its 256 bits.",
                "Stored" to "Once you keep the name, the seed is encrypted with a key held in this phone's secure hardware and kept in Brocast's private files. The readings are wiped after mixing.",
            )) {
                BasicText(t, style = Tokens.Text.bodyStrong.style())
                BasicText(d, style = Tokens.Text.small.style(Ink.textSecondary))
            }
        }
    }
}

// ---- 5 Your name ----

@Composable
private fun NameCard(nym: String, key: String?) = Column(
    Modifier.fillMaxWidth().border(1.dp, Ink.grid, RoundedCornerShape(20.dp)).padding(vertical = 28.dp, horizontal = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
) {
    NymAvatar(nym, 76.dp)
    BasicText(shownNym(nym), style = Tokens.Text.screenTitle.style().copy(fontSize = 30.sp, textAlign = TextAlign.Center))
    if (key != null) BasicText("key ${key.take(8)}…", style = Tokens.Text.valueSmall.style(Ink.textSecondary))
}

@Composable
private fun MeetName(m: Identity.Made, busy: Boolean, fault: String?, another: () -> Unit, keep: () -> Unit) {
    Named(NameTag.NAME_MEET)
    val now = Identity.nym
    WizardPage(4, { Primary(if (busy) "One moment…" else "Keep this name", !busy, keep) }) {
        Title("Meet your name")
        NameCard(m.nym, m.key)
        Lead("Other listeners see this name. Every phone works it out from your key in the same way, so it stays yours for as long as you keep the key.")
        if (now != null) BasicText("Until you keep it, you are still ${shownNym(now)}.", style = Tokens.Text.body.style(Ink.warn))
        if (fault != null) BasicText(if (fault.startsWith("It ")) fault else "No other name could be made. Try again.", style = Tokens.Text.body.style(Ink.danger))
        Card(NameTag.IN_NEW_NAME_NOT_KEEN_ON_IT) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    BasicText("Not keen on it?", style = Tokens.Text.bodyStrong.style())
                    BasicText("Another name is another key. This one hasn't been used yet, so nothing is lost: it's mixed again with new numbers.", style = Tokens.Text.small.style(Ink.textSecondary))
                }
                Spacer(Modifier.width(8.dp))
                Outline("Another") { if (!busy) another() }
            }
        }
        BasicText("If two listeners ever show the same name, the first 4 digits of their keys are shown next to it.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

/** Settings › Your name (hand-off 97): the name, and three things to do with it. */
@Composable
private fun NamePage(state: BenchState?, actions: BenchActions?, make: () -> Unit, write: () -> Unit, restore: () -> Unit, close: () -> Unit) {
    Named(if (NewLook.on) NameTag.NAME_V3 else NameTag.NAME)
    var warn by remember { mutableStateOf(false) }
    val nym = PearsEngine.view?.nym?.ifEmpty { null } ?: Identity.nym
    Box(Modifier.fillMaxSize()) {
        if (NewLook.on) LookName(state, actions, write, restore, { if (nym == null) make() else warn = true }, close)
        else if (nym == null) MessagePage(null, "No name yet", "You get one when you first listen to a station.", close, 60f, "Your name",
            first = Act("Make it now", go = make), second = Act("Use my 24 words", Look.WORD, go = restore))
        else MessagePage(null, nameLines(nym), "This is how other listeners see you. It comes from a key on this phone, so nobody else can use it.", close, 60f, "Your name", middle = { nymBefore(Identity.was)?.let { BasicText(it, style = Tokens.Text.small.style(Ink.textSecondary)) } }, rows = {
            PlainRow("Write down the 24 words", if (Identity.backedUp) "done" else "not yet", if (Identity.backedUp) Ink.muted else Ink.warn, write)
            PlainRow("Use my 24 words", go = restore)
            PlainRow("Make a new name") { warn = true }
        })
        // Hand-off 35, mesh-moments: a new identity.
        if (warn) Sheet({ warn = false }) {
            Named(NameTag.SHEET_NEW_NAME)
            BasicText("Make a new name?", style = Tokens.Text.screenTitle.style().copy(fontSize = 20.sp))
            BasicText("You get a new name and a new key. Other phones treat this one as a stranger for a while. Your music, settings and calibration stay.", style = Tokens.Text.body.style(Ink.textSecondary))
            BasicText(if (Identity.backedUp) "${shownNym(nym.orEmpty())} comes back only with the 24 words you wrote down." else "You haven't written down the 24 words of ${shownNym(nym.orEmpty())}. Without them that name is gone for good.", style = Tokens.Text.body.style(Ink.warn))
            PillButton("Keep mine", true) { warn = false }
            PillButton("Make a new name", false) { warn = false; make() }
        }
    }
}

// ---- 6 Back up ----

/** [step] in the wizard, or null when opened from Settings. */
@Composable
private fun BackupPages(step: Int?, back: () -> Unit, done: () -> Unit) {
    val ctx = LocalContext.current
    var show by remember { mutableStateOf(false) }
    Named(if (show) { if (NewLook.on) NameTag.NAME_WORDS_V3 else NameTag.NAME_WORDS } else if (NewLook.on) NameTag.NAME_BACKUP_V3 else NameTag.NAME_BACKUP)
    if (!show && NewLook.on) { LookBeforeWords(Identity.nym, if (step != null) "Later" else "Not now", { show = true }, back); return }
    if (!show) { WizardPage(step, { Outline(if (step != null) "Skip for now" else "Back", back); Primary("Show my words") { show = true } }) {
        Tag("OPTIONAL", Ink.textSecondary)
        Title("Back up your name?")
        Identity.nym?.let { BasicText(shownNym(it), style = Tokens.Text.bodyStrong.style(Ink.accent)) }
        Lead("If you lose this phone without a backup, you only lose your name: a new phone makes a new one, and your music is unaffected. 24 words on paper let you keep it.")
        if (Identity.backedUp) Tick("You wrote these words down.")
    }; return }
    NoScreenshots()
    var words by remember { mutableStateOf<List<String>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(again) { failed = false; words = try { Identity.words(ctx) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }; failed = words == null }
    val list = words
    if (NewLook.on) {
        // Three of them are asked for before they count as written down; "Look at them again" leads back.
        var quiz by remember { mutableStateOf<List<Pair<Int, List<String>>>?>(null) }
        val q = quiz
        if (q != null && list != null) { BackHandler { quiz = null }; LookCheckWords(q, list, { quiz = null }) { Identity.wroteDown(ctx); done() } }
        else LookWords24("On paper, in this order, down one column and then the other.", list, if (failed) "The words can’t be shown: this phone has no name yet, or can’t open its key." else null, { again++ }, {
            list?.let { quiz = org.beachsync.proto.OwnStationPlan.quiz(it, java.util.Random()) }
        }, back)
        return
    }
    WizardPage(step, {
        if (failed) Primary("Try again") { again++ } else Primary("I wrote them down", list != null) { Identity.wroteDown(ctx); done() }
    }) {
        Title("Your 24 words")
        BasicText("BROCAST RECOVERY WORDS · NOT A CRYPTO WALLET", style = Tokens.Text.cardLabel.style(Ink.warn))
        if (failed) Lead("The words can't be shown: this phone has no name yet, or can't open its key.")
        else if (list == null) Lead("Getting them ready…")
        else for (r in 0 until 8) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (c in 0 until 3) {
                val i = r * 3 + c
                Row(Modifier.weight(1f).border(1.dp, Ink.grid, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText("${i + 1}", Modifier.width(22.dp), Tokens.Text.valueSmall.style(Ink.muted).copy(fontSize = 10.sp))
                    BasicText(list[i], style = Tokens.Text.valueSmall.style().copy(fontSize = 15.sp))
                }
            }
        }
        BasicText("Write them on paper, in order, along each row. Anyone with these words can be you. Never type them into a website or a wallet app; Brocast only ever asks for them when you set up a phone. Screenshots are blocked on this page.", style = Tokens.Text.small.style(Ink.textSecondary))
    }
}

/** One word a line. */
private fun nameLines(nym: String) = shownNym(nym).replace(' ', '\n')

@Composable
private fun RestoreName(back: () -> Unit) {
    Named(NameTag.NAME_RESTORE)
    val ctx = LocalContext.current
    var name by remember { mutableStateOf<String?>(null) }
    var station by remember { mutableStateOf(false) }
    val got = name
    if (got != null) { MessagePage("Welcome back", nameLines(got), "This phone has your name again. Use it on one phone at a time.", back, 60f, first = Act("Done", go = back)); return }
    if (station) { MessagePage("Your station", "It’s back on this phone", "It’s under Find a station. Your sets aren’t in the words: what’s on air comes from your listeners.", back, first = Act("Done", go = back)); return }
    TypeWordsPage("Type your 24 words", Identity.nym?.takeIf { !Identity.backedUp }?.let { "${shownNym(it)} goes for good. You haven’t written down its words." }, null, "Use these words", back) { text ->
        tryWords({ Identity.restore(ctx, text); name = Identity.nym }) {
            // They're whole, but a station's.
            WordsNo("These are a station’s words.", "Restore the station") { t -> tryWords({ org.beachsync.proto.OwnStation.restore(ctx, t); station = true }) { WordsNo("These are a listener’s words.") } }
        }
    }
}
