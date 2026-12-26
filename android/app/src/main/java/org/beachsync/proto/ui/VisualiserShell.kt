package org.beachsync.proto.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.provider.Settings
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/*
 * The visualiser's app shell (hand-off 88, BL-165): immersive mode, the page's safe area, the screen staying on, and the native
 * controls the page shows and hides. UI thread only; nothing here goes near the audio. Bridge: docs/engine-api.md §10.
 */

private fun Context.activity() = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()

/**
 * While composed, hides the status and navigation bars unless [showBars] (a swipe from an edge shows them for a moment) and lets the
 * window use the cutout on every side. Re-applied on resume and when the window regains focus. Leaving always brings the bars back.
 */
@Composable
internal fun Immersive(showBars: Boolean) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val bars = WindowInsetsCompat.Type.systemBars()
    DisposableEffect(showBars, lifecycle) {
        val win = ctx.activity()?.window
        val ctl = win?.let { WindowCompat.getInsetsController(it, view) }
        val apply = {
            ctl?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (showBars) ctl?.show(bars) else ctl?.hide(bars)
        }
        apply()
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { if (it) apply() }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) apply() }
        lifecycle.addObserver(obs)
        onDispose { view.viewTreeObserver.removeOnWindowFocusChangeListener(focus); lifecycle.removeObserver(obs) }
    }
    DisposableEffect(Unit) {
        val win = ctx.activity()?.window
        val oldCutout = win?.attributes?.layoutInDisplayCutoutMode
        if (win != null && Build.VERSION.SDK_INT >= 30) win.attributes = win.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        onDispose {
            if (win != null) {
                if (oldCutout != null) win.attributes = win.attributes.also { it.layoutInDisplayCutoutMode = oldCutout }
                WindowCompat.getInsetsController(win, view).show(bars)
            }
        }
    }
}

/** The part of the window the page's controls must keep clear of, in CSS px (dp). */
internal data class SafeArea(val top: Float, val right: Float, val bottom: Float, val left: Float)

/**
 * The display cutout on each side and the bottom system-gesture zone; with [showBars] also the status and navigation bars. The bars are
 * counted by their size whether or not they are on screen, so bars swiped in for a moment change nothing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun safeArea(showBars: Boolean): SafeArea {
    val d = LocalDensity.current
    val dir = LocalLayoutDirection.current
    val px = LocalContext.current.resources.displayMetrics.density
    val cut = WindowInsets.displayCutout
    val gestures = WindowInsets.systemGestures
    val bars = WindowInsets.systemBarsIgnoringVisibility
    fun b(v: Int) = if (showBars) v else 0
    return SafeArea(
        maxOf(cut.getTop(d), b(bars.getTop(d))) / px,
        maxOf(cut.getRight(d, dir), b(bars.getRight(d, dir))) / px,
        maxOf(cut.getBottom(d), gestures.getBottom(d), b(bars.getBottom(d))) / px,
        maxOf(cut.getLeft(d, dir), b(bars.getLeft(d, dir))) / px,
    )
}

/** Keeps the screen on while [playing], and for 2 minutes after it stops. The app's window flag is put back on leaving. */
@Composable
internal fun ScreenOnWhilePlaying(playing: Boolean) {
    val ctx = LocalContext.current
    val win = remember { ctx.activity()?.window }
    val on = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
    LaunchedEffect(playing) {
        win?.addFlags(on)
        if (!playing) { kotlinx.coroutines.delay(120_000); win?.clearFlags(on) }
    }
    // MainActivity sets the flag again for the page that follows; with Test features off the rest of the app keeps the screen on.
    DisposableEffect(Unit) { onDispose { win?.addFlags(on) } }
}

/** TalkBack (touch exploration) or Switch Access is on: the controls must not auto-hide. */
@Composable
internal fun assistiveTechOn(): Boolean {
    val ctx = LocalContext.current
    val am = remember { ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager }
    val read = {
        am.isTouchExplorationEnabled || am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.id.contains("switchaccess", ignoreCase = true) }
    }
    var on by remember { mutableStateOf(read()) }
    DisposableEffect(am) {
        val touch = AccessibilityManager.TouchExplorationStateChangeListener { on = read() }
        val any = AccessibilityManager.AccessibilityStateChangeListener { on = read() }
        am.addTouchExplorationStateChangeListener(touch)
        am.addAccessibilityStateChangeListener(any)
        onDispose { am.removeTouchExplorationStateChangeListener(touch); am.removeAccessibilityStateChangeListener(any) }
    }
    return on
}

/** 1 when the native controls show, 0 when hidden: a 400 ms fade, or instant when the phone's animations are off (Reduce motion). */
@Composable
internal fun chromeAlpha(shown: Boolean): Float {
    val ctx = LocalContext.current
    val still = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    val a by animateFloatAsState(if (shown) 1f else 0f, tween(if (still) 0 else 400), label = "chrome")
    return a
}

/** h88 §4: 44 dp, a 55 % dark disc with ‹. */
@Composable
internal fun VisualiserBack(alpha: Float, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.alpha(alpha).size(44.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Back" },
        Alignment.Center,
    ) { BasicText("‹", style = TextStyle(color = Color.White, fontSize = 28.sp)) }
}
