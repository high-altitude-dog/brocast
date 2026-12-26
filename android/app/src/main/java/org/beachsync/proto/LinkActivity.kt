package org.beachsync.proto

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Takes a brocast:// link (a station's code, or a set someone passes on) from the camera app, a message or a web page to the Brocast that's already open.
 * Without it Android would open a second copy inside the other app, and going back out of that one would stop the music. It shows nothing itself.
 */
class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val link = intent?.data
        if (savedInstanceState == null && link?.scheme == "brocast") startActivity(Intent(Intent.ACTION_VIEW, link, this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
