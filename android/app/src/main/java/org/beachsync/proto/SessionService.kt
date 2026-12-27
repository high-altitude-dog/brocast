package org.beachsync.proto

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.view.KeyEvent
import android.os.IBinder
import android.os.PowerManager
import android.util.Log

/**
 * Keeps a run alive when the app is off screen: playback, networking and, when on, GPS. Without it, Android cuts the
 * app's network and GPS within seconds of leaving it, then freezes it. The run itself still lives in [Session], and
 * nothing here touches the audio thread. Its notice is the plain one the test bench needs, not the designed media
 * notification in design/ui-spec.md, which comes with the listener screens.
 */
class SessionService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var focus: AudioFocusRequest? = null
    private var media: MediaSession? = null
    /** Bass mode's speaker guard and the media volume for the Woofer (6 Dec 2026). */
    private var guard: SpeakerGuard? = null
    /** Brocast in Android's own player, on the lock screen too (BL-020). Only while the features under test are on, and never for a test. */
    private var player: LockPlayer? = null

    /**
     * Headphones unplugged, or a Bluetooth headset or speaker switched off or out of range: Android is about to send the
     * music to the phone's own speaker, so stop it instead (user, 21 Nov 2026). Runs on the main thread.
     */
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { if (i.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) { Log.i(TAG, "output disconnected: stopping"); guard?.outputLost("noisy"); endRun() } }
    }
    private var noisyOn = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        alive = true
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, if (org.beachsync.proto.ui.TestFeatures.on) "Now playing" else "Test run", NotificationManager.IMPORTANCE_LOW))
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "beachsync:session")
            .apply { acquire(WAKE_MAX_MS) }
        if (test?.sound == false) return   // a silent test takes nobody's sound away, and unplugged headphones don't end it
        takeAudioFocus()
        takeMediaButton()
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), RECEIVER_NOT_EXPORTED)
        noisyOn = true
        guard = SpeakerGuard(this).also { it.start() }
        val m = media
        if (m != null && test == null && org.beachsync.proto.ui.TestFeatures.on)
            player = LockPlayer(this, m) { getSystemService(NotificationManager::class.java).notify(ID, notice()) }.also { it.start() }
    }

    /**
     * The headphones' play/pause (hand-off 47): news over the music while it plays, else it stops the music as before.
     * Next and previous mean nothing on a live station, and double or triple presses are taken here so Android doesn't
     * turn them into skips. Runs on the main thread.
     */
    private fun takeMediaButton() {
        media = MediaSession(this, "brocast").apply {
            setCallback(object : MediaSession.Callback() {
                // The player's own buttons. There's no pause on a shared timeline, so its pause is our Stop; the headphones' button comes below, as a key.
                override fun onPause() { if (player != null) endRun() }
                override fun onStop() { if (player != null) endRun() }
                override fun onCustomAction(action: String, extras: android.os.Bundle?) { if (action == LockPlayer.SATELLITES) turnSatellites() }
                override fun onMediaButtonEvent(intent: Intent): Boolean {
                    val k = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
                    if (k.action != KeyEvent.ACTION_DOWN || k.repeatCount > 0) return true
                    when (k.keyCode) {
                        KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP ->
                            if (k.keyCode == KeyEvent.KEYCODE_MEDIA_STOP || !News.press(this@SessionService)) endRun()
                    }
                    return true
                }
            })
            setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP)
                .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
            isActive = true
        }
    }

    /**
     * Keeps playing when the user switches apps, but stops for good when another music, podcast or video player starts
     * (it takes audio focus for good). A phone call mutes it, and it comes back in sync when the call ends. A navigation
     * prompt is left to Android's own ducking. Runs on the main thread, never the audio thread.
     */
    private fun takeAudioFocus() {
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> endRun()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> MainActivity.session?.mute(true)   // a call: silent, still in sync
                    AudioManager.AUDIOFOCUS_GAIN -> MainActivity.session?.mute(false)
                }
            }
            .build()
        focus = req
        getSystemService(AudioManager::class.java).requestAudioFocus(req)
    }

    /** Use satellites, from the player: the same switch as in Settings. The music plays on. Main thread. */
    private fun turnSatellites() {
        val s = MainActivity.session ?: return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val on = !s.gps.active
        MainActivity.satellitesTurned(this, on)
        s.setSatellites(on)   // the service has had the location type since the app was on screen ([foreground])
    }

    private fun endRun() {
        player?.stop()
        MainActivity.stopRun()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            endRun()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_SATELLITES) { if (MainActivity.session == null) endRun() else turnSatellites(); return START_NOT_STICKY }   // no run: a notice left behind
        foreground(intent?.getBooleanExtra(EXTRA_SATELLITES, false) == true)
        guard?.publishVolume()
        return START_NOT_STICKY
    }

    private fun foreground(wanted: Boolean) {
        // The warm-up (Settings > Time > Keep satellites warm) also needs the location type, or Android stops the GNSS engine in the background. So does the
        // player's satellites button: Android gives the type only while the app is on screen, so it's held from the start, whether or not satellites are on.
        val located = (wanted || NtpSettings.warmMin != 0 || player != null) && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val music = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        try {
            startForeground(ID, notice(), if (located) music or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else music)
        } catch (e: RuntimeException) {
            // The music matters more than GPS in the background, so fall back to music alone.
            Log.w(TAG, "foreground with location refused", e)
            try { startForeground(ID, notice(), music) } catch (e2: RuntimeException) { Log.w(TAG, "foreground refused", e2); stopSelf() }
        }
    }

    /** Swiping the app away from Recents closes it, so the music stops. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        // The page over the lock screen has a task of its own: Android clearing that away isn't the user closing Brocast.
        if (rootIntent?.component?.className == LockedActivity::class.java.name) { super.onTaskRemoved(rootIntent); return }
        endRun()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (noisyOn) { unregisterReceiver(noisy); noisyOn = false }
        guard?.stop()
        guard = null
        News.stop()
        // Gone for good: one last word from the player's thread mustn't leave a notice behind.
        player?.let { it.stop(); getSystemService(NotificationManager::class.java).cancel(ID) }
        player = null
        media?.release()
        media = null
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focus = null
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        alive = false
        super.onDestroy()
    }

    private fun notice(): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, SessionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        player?.let { p ->
            // Over the lock screen the page made for it opens without unlocking.
            val front = if (p.locked) PendingIntent.getActivity(this, 3, LockedActivity.intent(this), PendingIntent.FLAG_IMMUTABLE) else open
            return p.notice(CHANNEL, front, stop, PendingIntent.getService(this, 2, Intent(this, SessionService::class.java).setAction(ACTION_SATELLITES), PendingIntent.FLAG_IMMUTABLE))
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(test?.let { "${it.title} test" } ?: "Brocast test run")
            .setContentText(if (test == null) "Playing. Tap to open." else if (test?.sound == true) "Playing until the test ends. Tap to open." else "Silent. Tap to open.")
            .setUsesChronometer(test != null)
            .setContentIntent(open)
            .setOngoing(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        /** True while a run's service exists; the between-sessions warm-up job stays out of its way. */
        @Volatile var alive = false
        /** The test this run is for (Run a test), or null. Set before [run]. */
        @Volatile var test: TestKind? = null
        private const val TAG = "SessionService"
        private const val CHANNEL = "run"
        private const val ID = 1
        private const val ACTION_STOP = "org.beachsync.proto.STOP"
        private const val ACTION_SATELLITES = "org.beachsync.proto.SATELLITES"
        private const val EXTRA_SATELLITES = "satellites"
        private const val WAKE_MAX_MS = 24 * 60 * 60 * 1000L   // a safety limit: a forgotten run can't hold the phone awake for ever

        /** Starts the service, or changes its type when "Use satellites" changes. Call only while the app is on screen. */
        fun run(ctx: Context, satellites: Boolean) {
            ctx.startForegroundService(Intent(ctx, SessionService::class.java).putExtra(EXTRA_SATELLITES, satellites))
        }

        /** The player's own buttons, for the page over the lock screen. Only while something of Brocast's is on screen. */
        fun stop(ctx: Context) { ctx.startService(Intent(ctx, SessionService::class.java).setAction(ACTION_STOP)) }
        fun satellites(ctx: Context) { ctx.startService(Intent(ctx, SessionService::class.java).setAction(ACTION_SATELLITES)) }

        fun end(ctx: Context) {
            ctx.stopService(Intent(ctx, SessionService::class.java))
        }
    }
}
