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
            NotificationChannel(CHANNEL, "Test run", NotificationManager.IMPORTANCE_LOW))
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "beachsync:session")
            .apply { acquire(WAKE_MAX_MS) }
        takeAudioFocus()
        takeMediaButton()
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), RECEIVER_NOT_EXPORTED)
        noisyOn = true
        guard = SpeakerGuard(this).also { it.start() }
    }

    /**
     * The headphones' play/pause (hand-off 47): news over the music while it plays, else it stops the music as before.
     * Next and previous mean nothing on a live station, and double or triple presses are taken here so Android doesn't
     * turn them into skips. Runs on the main thread.
     */
    private fun takeMediaButton() {
        media = MediaSession(this, "brocast").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onMediaButtonEvent(intent: Intent): Boolean {
                    val k = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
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

    private fun endRun() {
        MainActivity.stopRun()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            endRun()
            return START_NOT_STICKY
        }
        val satellites = intent?.getBooleanExtra(EXTRA_SATELLITES, false) == true &&
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        // The warm-up (Settings > Time > Keep satellites warm) also needs the location type, or Android stops the GNSS engine in the background.
        val located = satellites || (NtpSettings.warmMin != 0 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
        val music = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        try {
            startForeground(ID, notice(), if (located) music or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else music)
        } catch (e: RuntimeException) {
            // The music matters more than GPS in the background, so fall back to music alone.
            Log.w(TAG, "foreground with location refused", e)
            try { startForeground(ID, notice(), music) } catch (e2: RuntimeException) { Log.w(TAG, "foreground refused", e2); stopSelf() }
        }
        guard?.publishVolume()
        return START_NOT_STICKY
    }

    /** Swiping the app away from Recents closes it, so the music stops. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        endRun()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (noisyOn) { unregisterReceiver(noisy); noisyOn = false }
        guard?.stop()
        guard = null
        News.stop()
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
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Brocast test run")
            .setContentText("Playing. Tap to open.")
            .setContentIntent(open)
            .setOngoing(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        /** True while a run's service exists; the between-sessions warm-up job stays out of its way. */
        @Volatile var alive = false
        private const val TAG = "SessionService"
        private const val CHANNEL = "run"
        private const val ID = 1
        private const val ACTION_STOP = "org.beachsync.proto.STOP"
        private const val EXTRA_SATELLITES = "satellites"
        private const val WAKE_MAX_MS = 24 * 60 * 60 * 1000L   // a safety limit: a forgotten run can't hold the phone awake for ever

        /** Starts the service, or changes its type when "Use satellites" changes. Call only while the app is on screen. */
        fun run(ctx: Context, satellites: Boolean) {
            ctx.startForegroundService(Intent(ctx, SessionService::class.java).putExtra(EXTRA_SATELLITES, satellites))
        }

        fun end(ctx: Context) {
            ctx.stopService(Intent(ctx, SessionService::class.java))
        }
    }
}
