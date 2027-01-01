package org.beachsync.proto.ui

import android.app.Activity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.beachsync.proto.NameTag
import org.beachsync.proto.FlowTime
import org.beachsync.proto.Renderer
import org.beachsync.proto.monoToBootNs
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 * Hand-off 31: the camera test card. A third phone films two phones side by side; each flashes its whole screen white on each beat (or each flowtime
 * second) and, in Every second mode, clicks at the same moment through the app's own tick (Left 2 kHz, Right 3 kHz). Between flashes nothing on screen
 * changes. Every flash is logged with the display frame it landed on (testcard-*.csv in the app's files), so the video analysis can remove frame steps.
 * It reads flowtime and the beat grid only; it never touches the audio thread.
 */

// flashOn: 0 every beat, 1 beat 1 only, 2 every second. ticksOn (hand-off 74): a 2 kHz tick on each beat 1 of the set on air, no flash, for the web player's Measure.
class TestCardSetup(val label: String, val channel: Int, val flashOn: Int, val click: Boolean, val ticksOn: Boolean = false)

private val CARD_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.of("Europe/London"))

@Composable
fun TestCardSetupScreen(state: BenchState, actions: BenchActions, back: () -> Unit, start: (TestCardSetup) -> Unit) {
    Named(NameTag.CARD_SETUP)
    var label by remember { mutableIntStateOf(0) }
    var channel by remember { mutableIntStateOf(listOf(Renderer.LEFT, Renderer.BOTH, Renderer.RIGHT).indexOf(state.channel).coerceAtLeast(1)) }
    var flashOn by remember { mutableIntStateOf(2) }
    var click by remember { mutableStateOf(true) }
    var ticksOn by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { ScreenPrefs.load(ctx) }
    val labels = listOf("L", "R", "A", "B", "Name")
    Screen {
        ScreenHeader("Camera test card", back)
        BasicText("A full-screen card for a third phone to film, side by side with another phone, to time each phone's screen flash and sound.", style = Tokens.Text.body.style(Ink.textSecondary))
        Card(NameTag.IN_CAMERA_TEST_CARD_LABEL) {
            BasicText("LABEL ON THE CARD", style = Tokens.Text.cardLabel.style())
            Choice(labels, label, { label = it })
            BasicText("CHANNEL", style = Tokens.Text.cardLabel.style())
            Choice(listOf("Left", "Stereo", "Right"), channel, { channel = it })
            BasicText("FLASH ON", style = Tokens.Text.cardLabel.style())
            Choice(listOf("Every beat", "Beat 1 only", "Every second"), flashOn, { flashOn = it })
            SwitchRow("Ticks on", "A 2 kHz tick on each beat 1 of the set on air, through the speaker, with no flash. The web player's Measure listens for it.", ticksOn) { ticksOn = it }
            if (!ticksOn) SwitchRow("Click", if (flashOn == 2) "A 10 ms click at each flash: Left 2 kHz, Right 3 kHz" else "With music, the kick drum is the sound to time; no click", click && flashOn == 2) { click = it }
        }
        if (!ticksOn) Card(NameTag.IN_CAMERA_TEST_CARD_BRIGHTNESS) {
            BasicText("BRIGHT FLASHES", style = Tokens.Text.cardLabel.style(Ink.warn))
            BasicText("The whole screen flashes white up to 3 times a second. Don't use it if flashing light affects you." +
                if (ScreenPrefs.noFlashing) " No flashing is on: starting turns it off for the test, and it comes back on when the card closes." else "", style = Tokens.Text.small.style(Ink.textSecondary))
        }
        Card(NameTag.IN_CAMERA_TEST_CARD_FILMING) {
            BasicText("FILMING", style = Tokens.Text.cardLabel.style())
            BasicText("Both phones side by side, flat, same distance from the camera. Film at the highest frame rate (slow motion if the camera has it) with sound recording on, held still, for 60 s. Wait until both phones show a satellite fix. Music modes need the music playing first; Every second plays clicks, so only when you're ready for sound.", style = Tokens.Text.small.style(Ink.textSecondary))
        }
        Row { PillButton("Start test card", true) {
            val c = listOf(Renderer.LEFT, Renderer.BOTH, Renderer.RIGHT)[channel]
            start(TestCardSetup(if (label == 4) org.beachsync.proto.Identity.shown else labels[label], c, if (ticksOn) 1 else flashOn, click && flashOn == 2 && !ticksOn, ticksOn))
        } }
    }
}

@Composable
fun TestCardScreen(state: BenchState, actions: BenchActions, setup: TestCardSetup, close: () -> Unit) {
    Named(NameTag.CARD)
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val scope = rememberCoroutineScope()
    // Full brightness, no system bars, No flashing off for the test; all put back on close.
    DisposableEffect(Unit) {
        val w = activity?.window
        val oldBrightness = w?.attributes?.screenBrightness
        val oldMode = w?.attributes?.preferredDisplayModeId ?: 0
        // The display's fastest mode at its current size, held for the test, so the flash length doesn't change under us.
        val d = activity?.display
        val fastest = d?.supportedModes?.filter { it.physicalWidth == d.mode.physicalWidth && it.physicalHeight == d.mode.physicalHeight }?.maxByOrNull { it.refreshRate }
        w?.let { it.attributes = it.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL; fastest?.let { preferredDisplayModeId = it.modeId } } }
        w?.insetsController?.hide(WindowInsets.Type.systemBars())
        val wasNoFlashing = ScreenPrefs.noFlashing
        if (wasNoFlashing) ScreenPrefs.set(ctx, noFlashing = false)
        actions.setChannel(setup.channel)
        onDispose {
            w?.let { it.attributes = it.attributes.apply { screenBrightness = oldBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE; preferredDisplayModeId = oldMode } }
            w?.insetsController?.show(WindowInsets.Type.systemBars())
            if (wasNoFlashing) ScreenPrefs.set(ctx, noFlashing = true)
        }
    }
    // Every second with a click: a tick run (the app's per-second click), at the channel's pitch. It ends when the card closes.
    // Ticks on is the same tick run at 2 kHz, told by the loop below to click only on beat 1s.
    val ticking = setup.click || setup.ticksOn
    DisposableEffect(ticking) {
        val before = Triple(state.stream, state.pitch, state.session != null)
        if (ticking) {
            if (state.session != null) actions.startOrStop()
            state.stream = false
            state.pitch = if (setup.channel == Renderer.RIGHT && !setup.ticksOn) "3000" else "2000"
            actions.listen(clicks = true)
        }
        onDispose {
            if (ticking) {
                if (state.session != null) actions.startOrStop()
                state.stream = before.first; state.pitch = before.second
            }
        }
    }
    BackHandler { close() }
    val monoToBoot = remember { monoToBootNs() }
    val log = remember { File(ctx.getExternalFilesDir(null), "testcard-${System.currentTimeMillis()}.csv").apply { writeText("event_utc_ns,frame_utc_ns,frame_boot_ns,label,channel,mode,frame_period_ns,refresh_hz\n") } }
    var lit by remember { mutableIntStateOf(0) }            // frames left to show white
    var shownUtc by remember { mutableLongStateOf(0L) }      // flowtime of the last flash
    var beatLine by remember { mutableStateOf("waiting for the first flash") }
    var lastEvent by remember { mutableLongStateOf(0L) }
    var sync by remember { mutableStateOf<String?>(null) }
    var lastFrame by remember { mutableLongStateOf(0L) }
    var tickRenderer by remember { mutableStateOf<Renderer?>(null) }
    var onesAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(setup) {
        while (true) withFrameNanos { frame ->
            val period = if (lastFrame > 0) frame - lastFrame else 0L
            lastFrame = frame
            if (lit > 0) lit--
            // Ticks on: a new tick run starts silent at once (no whole-second click), then gets the next beat 1s every 200 ms.
            if (setup.ticksOn) state.session?.renderer?.let { r -> if (r !== tickRenderer) { r.beatOnes = LongArray(0); tickRenderer = r; onesAt = 0L } }
            val fit = FlowTime.fit() ?: return@withFrameNanos
            val boot = frame + monoToBoot
            val utc = fit.utcAt(boot)
            if (setup.ticksOn) {
                val r = tickRenderer
                val lib = state.library
                if (r != null && lib != null && frame - onesAt >= 200_000_000L) { onesAt = frame; r.beatOnes = beatOnes(lib, utc) }
                val p = lib?.let { libraryBeat(it, utc, libraryPos(it, utc)) }
                beatLine = if (p == null) "NO BEAT DATA · NO TICKS" else "BEAT ${p.beatInBar + 1} · BAR ${p.bar + 1}"
                if (p != null && p.beatInBar == 0) shownUtc = utc - (p.sinceBeatSamples / 48000.0 * 1e9).toLong()
                sync = state.session?.syncErrorNs(boot)?.takeIf { !it.isNaN() && it > 5e6 }?.let { "OUT OF SYNC ±${(it / 1e6).toInt()} ms" }
                return@withFrameNanos
            }
            val s = state.session
            sync = s?.syncErrorNs(boot)?.takeIf { !it.isNaN() && it > 5e6 }?.let { "OUT OF SYNC ±${(it / 1e6).toInt()} ms" }
            // The most recent event at or before this frame: a flowtime second, or a beat from the playing set's grid.
            var event = Long.MIN_VALUE; var line = "NO BEAT · SECOND"
            if (setup.flashOn == 2) event = Math.floorDiv(utc, 1_000_000_000L) * 1_000_000_000L
            else {
                val m = s?.stream?.manifest; val lib = state.library
                if (s != null && s.s.library && m != null && lib != null) {
                    val pos = (utc - m.startNs - m.dMs * 1_000_000L).toDouble() * 48000.0 / 1e9
                    libraryBeat(lib, utc, pos)?.let { p ->
                        val every = if (p.bpm > 180) 2 else 1   // never more than 3 flashes a second
                        val beatIndex = p.bar * 4 + p.beatInBar
                        val wanted = if (setup.flashOn == 1) p.beatInBar == 0 else beatIndex % every == 0L
                        if (wanted) { event = utc - (p.sinceBeatSamples / 48000.0 * 1e9).toLong(); line = "BEAT ${p.beatInBar + 1} · BAR ${p.bar + 1}" }
                    }
                }
            }
            if (event != Long.MIN_VALUE && event > lastEvent && utc - event < 100_000_000L) {
                lastEvent = event; shownUtc = event; beatLine = line; lit = 2
                val row = "$event,$utc,$boot,${setup.label},${setup.channel},${setup.flashOn},$period,${activity?.display?.refreshRate ?: 0f}\n"
                scope.launch(Dispatchers.IO) { log.appendText(row) }
            }
        }
    }
    val flash = lit > 0
    val bg = if (flash) Color.White else Color.Black
    val fg = if (flash) Color.Black else Color.White
    val second = Math.floorMod(Math.floorDiv(shownUtc, 1_000_000_000L), 256L).toInt()
    val bits = (7 downTo 0).map { (second shr it) and 1 }
    Box(
        Modifier.fillMaxSize().background(bg).pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                val up = withTimeoutOrNull(2000) { waitForUpOrCancellation() }
                if (up == null) close()
            }
        },
    ) {
        BasicText(if (setup.ticksOn) "TICKS ON · 2 kHz · BEAT 1" else "${listOf("STEREO", "LEFT", "RIGHT")[setup.channel]}${if (setup.click) " · CLICK ${if (setup.channel == Renderer.RIGHT) 3 else 2} kHz" else ""}",
            Modifier.align(Alignment.TopStart).padding(16.dp), Tokens.Text.valueSmall.style(fg.copy(alpha = 0.4f)).copy(fontSize = 11.sp))
        BasicText(sync ?: org.beachsync.proto.Identity.shown.lowercase(), Modifier.align(Alignment.TopEnd).padding(16.dp),
            Tokens.Text.valueSmall.style(if (sync != null) Ink.warn else fg.copy(alpha = 0.4f)).copy(fontSize = 11.sp))
        Column(Modifier.fillMaxSize().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            BasicText(setup.label, style = Tokens.Text.screenTitle.style(fg).copy(fontSize = if (setup.label.length <= 2) 240.sp else 40.sp, fontWeight = FontWeight.Bold))
            BasicText(if (shownUtc == 0L) "--:--:--.---" else CARD_CLOCK.format(Instant.ofEpochSecond(0, shownUtc)), style = Tokens.Text.value.style(fg).copy(fontSize = 40.sp))
            BasicText("FLOWTIME · UK · $beatLine", style = Tokens.Text.cardLabel.style(fg.copy(alpha = 0.7f)))
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                // Two references (on, off), then the second mod 256, most significant bit first.
                Box(Modifier.size(28.dp).background(fg))
                Box(Modifier.size(28.dp).background(bg).then(Modifier.background(bg)))
                for (b in bits) Box(Modifier.size(28.dp).background(if (b == 1) fg else bg).then(if (b == 0) Modifier.background(bg) else Modifier))
            }
            BasicText("CODE $second · ${bits.joinToString("")} · second mod 256", Modifier.padding(top = 6.dp), Tokens.Text.valueSmall.style(fg.copy(alpha = 0.6f)).copy(fontSize = 11.sp))
            Spacer(Modifier.weight(1f))
            BasicText("Hold 2 s anywhere to leave", Modifier.padding(bottom = 24.dp), Tokens.Text.small.style(fg.copy(alpha = 0.4f)))
        }
    }
}

/** The library timeline's stream position (in samples) heard at flowtime [utc]: sample n is heard at STREAM_EPOCH + n / 48000 s + D. */
private fun libraryPos(lib: org.beachsync.proto.LibraryStore, utc: Long): Double =
    (utc - org.beachsync.proto.STREAM_EPOCH_NS - lib.dMs * 1_000_000L).toDouble() * 48000.0 / 1e9

/** Ticks on: the flowtimes of the set's beat 1s, heard from 100 ms ago to 3 s ahead, ascending; empty without beat data. */
private fun beatOnes(lib: org.beachsync.proto.LibraryStore, utc: Long): LongArray {
    val out = ArrayList<Long>(8)
    var t = utc - 100_000_000L
    for (step in 0 until 24) {
        if (t > utc + 3_000_000_000L) break
        val p = libraryBeat(lib, t, libraryPos(lib, t)) ?: break
        if (p.bpm <= 0.0) break
        val start = t - (p.sinceBeatSamples / 48000.0 * 1e9).toLong()
        if (p.beatInBar == 0 && start >= utc - 100_000_000L && (out.isEmpty() || start > out.last())) out.add(start)
        t = start + (1.5 * 60e9 / p.bpm).toLong()   // the middle of the next beat
    }
    return out.toLongArray()
}
