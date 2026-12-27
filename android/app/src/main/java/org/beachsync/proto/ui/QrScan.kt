package org.beachsync.proto.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors

/**
 * The in-app QR scanner (23 Nov rule: no Google Play dependency). CameraX preview + ZXing core (plain Java) on the Y plane, also
 * tried inverted. One request at a time: [start] shows [QrScanHost] over the page, and the callback gets the raw text, or null if
 * closed. MainActivity draws the host over whichever page is up.
 */
object QrScan {
    internal var request by mutableStateOf<((String?) -> Unit)?>(null)
    /** Whether a code is the kind that was asked for. Others are said to be wrong, and the camera stays on (hand-off 91 §3). */
    internal var accept: (String) -> Boolean = { true }
    fun start(accept: (String) -> Boolean = { true }, done: (String?) -> Unit) { this.accept = accept; request = done }
}

@Composable
fun QrScanHost() {
    val done = QrScan.request ?: return
    val finish = { r: String? -> QrScan.request = null; done(r) }
    if (TestFeatures.on) { ScanScreen(finish); return }
    BackHandler { finish(null) }
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; denied = !it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    Box(Modifier.fillMaxSize().background(Ink.bg)) {
        if (granted) Camera { finish(it); true }
        else Column(Modifier.align(Alignment.Center).padding(horizontal = Tokens.Space.screenPaddingSide.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText(if (denied) "Brocast needs the camera to scan a code. Allow it in Settings › Apps › Brocast › Permissions, or go back." else "Waiting for camera permission…", style = Tokens.Text.body.style(Ink.textSecondary))
            if (denied) PillButton("Try again", true) { ask.launch(Manifest.permission.CAMERA) }
        }
        Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(Tokens.Space.screenPaddingSide.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (granted) BasicText("Point the camera at a Brocast code", Modifier.fillMaxWidth(), Tokens.Text.small.style(Ink.text).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center))
            PillButton("Close", false) { finish(null) }
        }
    }
}

/** The scanner of hand-off 91 §3: the camera edge to edge, a torch, Paste a link instead, and a way on when the camera was refused. */
@Composable
private fun ScanScreen(finish: (String?) -> Unit) {
    val ctx = LocalContext.current
    val has = { ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED }
    var granted by remember { mutableStateOf(has()) }
    var denied by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    var canLight by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Pair<String, String>?>(null) }
    // Android shows its question again after Back, and says no at once, without showing it, only when the answer was no for good: then its settings are the only way (BL-247).
    var askedAt by remember { mutableLongStateOf(0L) }; var tapped by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; denied = !it; if (!it && tapped && android.os.SystemClock.uptimeMillis() - askedAt < 400) openAppSettings(ctx) }
    LaunchedEffect(Unit) { if (!granted) { JoinFlow.question(); ask.launch(Manifest.permission.CAMERA) } }
    // Allowed in Android's settings meanwhile.
    LaunchedEffect(denied) { while (denied && !granted) { kotlinx.coroutines.delay(500); if (has()) granted = true } }
    LaunchedEffect(said) { if (said != null) { kotlinx.coroutines.delay(3000); said = null } }
    val take = { raw: String -> if (QrScan.accept(raw)) { finish(raw); true } else { said = "That code isn't from Brocast" to "Look for one that says Brocast above it."; false } }
    val paste = { val t = pasted(ctx); if (t != null && QrScan.accept(t)) finish(t) else said = "No Brocast link in what you copied" to "A station's link starts with brocast://station" }
    Box(Modifier.fillMaxSize().background(Ink.bg)) {
        if (granted) Camera(torch, { canLight = it }, take)
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(Tokens.Space.screenPaddingSide.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                RoundButton("✕", "Close", false) { finish(null) }
                if (granted && canLight) RoundButton(if (torch) "Light off" else "Light", if (torch) "Turn the light off" else "Turn the light on", torch) { torch = !torch }
            }
            Spacer(Modifier.weight(1f))
            if (!granted && denied) Card {
                BasicText("Use your phone's own camera", style = Tokens.Text.bodyStrong.style())
                BasicText("Open the Camera app, point it at the code and tap the link. Or let Brocast use the camera.", style = Tokens.Text.body.style(Ink.textSecondary))
                SmallPill("Allow the camera", true) { tapped = true; askedAt = android.os.SystemClock.uptimeMillis(); ask.launch(Manifest.permission.CAMERA) }
            }
            said?.let { (a, b) -> Card(borderColor = Ink.warn) { BasicText(a, style = Tokens.Text.bodyStrong.style()); BasicText(b, style = Tokens.Text.small.style(Ink.textSecondary)) } }
                ?: if (granted) BasicText("Point at a Brocast code", Modifier.align(Alignment.CenterHorizontally).background(Ink.bg.copy(alpha = 0.8f), androidx.compose.foundation.shape.RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 10.dp), Tokens.Text.body.style()) else Unit
            Box(Modifier.background(Ink.bg.copy(alpha = 0.8f), androidx.compose.foundation.shape.RoundedCornerShape(Tokens.Radius.pill.dp))) { PillButton("Paste a link instead", false) { paste() } }
        }
    }
}

@Composable
private fun RoundButton(text: String, says: String, on: Boolean, tap: () -> Unit) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)
    Box(Modifier.heightIn(min = 44.dp).widthIn(min = 44.dp).background(if (on) Ink.accent else Ink.bg.copy(alpha = 0.8f), shape).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = tap)
        .semantics { contentDescription = says }.padding(horizontal = 14.dp, vertical = 11.dp), Alignment.Center) { BasicText(text, style = Tokens.Text.body.style(if (on) Ink.onAccent else Ink.text)) }
}

@Composable
private fun Camera(torch: Boolean = false, hasTorch: (Boolean) -> Unit = {}, found: (String) -> Boolean) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val exec = remember { Executors.newSingleThreadExecutor() }
    val latest by rememberUpdatedState(found)
    DisposableEffect(Unit) { onDispose { exec.shutdown() } }
    var cam by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    LaunchedEffect(cam, torch) { cam?.let { runCatching { it.cameraControl.enableTorch(torch) } } }
    AndroidView({ c ->
        val view = PreviewView(c)
        val future = ProcessCameraProvider.getInstance(c)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            var done = false
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().also {
                it.setAnalyzer(exec) { img ->
                    val text = if (done) null else decodeQr(img)
                    if (text != null) { done = true; view.post { if (!latest(text)) done = false } }
                }
            }
            runCatching { provider.unbindAll(); cam = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis); hasTorch(cam?.cameraInfo?.hasFlashUnit() == true) }
        }, ContextCompat.getMainExecutor(c))
        view
    }, Modifier.fillMaxSize(), onRelease = { runCatching { ProcessCameraProvider.getInstance(ctx).get().unbindAll() } })
}

private val reader = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)) }

/** The Y (brightness) plane as is, then inverted; null when there's no code in the frame. */
private fun decodeQr(img: ImageProxy): String? = img.use {
    val p = it.planes[0]; val buf = p.buffer; val w = it.width; val h = it.height; val stride = p.rowStride
    val y = ByteArray(stride * h).also { b -> buf.get(b, 0, minOf(b.size, buf.remaining())) }
    val src = PlanarYUVLuminanceSource(y, stride, h, 0, 0, w, h, false)
    runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(src))).text }.getOrNull()
        ?: runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(src.invert()))).text }.getOrNull()
}
