package org.beachsync.proto

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableIntStateOf
import org.beachsync.proto.ui.MoveInPage
import org.beachsync.proto.ui.MoveOutPage

/** The only screen while Brocast moves from one app id to another (docs/moving.md): the old app's, or the new one's. [MainActivity] sends every start here. */
class MoveActivity : ComponentActivity() {
    private val seen = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val old = Moved.shut(this)
        if (!old && !MoveIn.due(this)) { startOver(MainActivity::class.java, end = false); return }
        setContent { org.beachsync.proto.ui.NameTagHost {
            if (old) MoveOutPage(seen.intValue, ::goOn, ::openNew, ::remove)
            else MoveInPage(seen.intValue, { again -> MoveIn.go(applicationContext) { runOnUiThread { again() } } }, { startOver(if (MoveIn.due(this)) MoveActivity::class.java else MainActivity::class.java) }) { finish() }
        } }
    }
    override fun onResume() { super.onResume(); seen.intValue++ }

    /** The old app after all: only until the new one has everything. */
    private fun goOn() {
        if (Moved.out(this) == MovePlan.Out.GOING) Moved.set(this, MovePlan.Out.HERE, null)
        if (!Moved.shut(this)) startOver(MainActivity::class.java) else seen.intValue++
    }
    private fun openNew() { Moved.to(this)?.let { packageManager.getLaunchIntentForPackage(it) }?.let { startActivity(it) } }
    private fun remove() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    /** With [end] in a fresh process: this one has read settings that have changed since, and has kept what a running app has open closed. */
    private fun startOver(to: Class<*>, end: Boolean = true) {
        startActivity(Intent(this, to).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finishAffinity()
        if (end) android.os.Process.killProcess(android.os.Process.myPid())
    }
}
