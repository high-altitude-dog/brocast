package org.beachsync.proto

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.graphics.toArgb
import org.beachsync.proto.ui.Ink
import org.beachsync.proto.ui.StationColour
import org.beachsync.proto.ui.nowPlayingItem

/**
 * Brocast on the lock screen, in the shade and in quick settings (hand-offs 03, 04 and 71, BL-020). Android draws the player; this gives it the words, the
 * picture of the sync state and the satellites button. A background thread of its own looks once a second at what the run already publishes and tells Android
 * only when something has changed. It never touches the audio thread or flowtime. [changed] posts the notice again.
 */
internal class LockPlayer(private val ctx: Context, private val media: MediaSession, private val changed: () -> Unit) {
    private val thread = HandlerThread("lock-player", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
    private val handler = Handler(thread.looper)
    private val rule = RedrawRule()
    @Volatile private var stopped = false

    @Volatile private var words = "Brocast Radio" to ""
    @Volatile private var picture: Bitmap? = null
    @Volatile private var colour = Ink.accent.toArgb()
    private var album = ""
    private var flag: String? = null
    /** Whether satellites are on, or null when there's no button for them: Location isn't allowed, and the lock screen is no place to ask. */
    @Volatile private var satellites: Boolean? = null
    private var said = false
    /** Whether the phone is locked: a tap then opens the page over the lock screen ([LockedActivity]), else Brocast itself. */
    @Volatile var locked = false
        private set
    private val keyguard = ctx.getSystemService(android.app.KeyguardManager::class.java)

    fun start() { handler.post(::look) }

    /** Before the notice goes, so nothing puts it back. */
    fun stop() { stopped = true; handler.removeCallbacksAndMessages(null); thread.quitSafely() }

    private fun look() {
        if (stopped) return
        try { update() } catch (e: Exception) { Log.w(TAG, "look: $e") }
        if (!stopped) handler.postDelayed(::look, 1000L)
    }

    private fun update() {
        val s = MainActivity.session ?: return
        val boot = Session.nowBoot()
        val lib = LibraryStore.existing()
        val item = nowPlayingItem(lib, boot)
        val reg = item?.let { lib?.artistOf(it.id) }
        val named = playerWords(null, item?.title?.ifEmpty { null } ?: s.stream?.manifest?.source, item?.artist?.ifEmpty { null } ?: reg?.first?.ifBlank { null }).let { if (s.quiet) it.first to "Quiet, still in step" else it }
        val fit = FlowTime.fit()
        val errMs = s.syncErrorNs(boot, if (s.s.lagPlusMinusMs.isNaN()) 0.0 else s.s.lagPlusMinusMs * 1e6) / 1e6
        val state = syncState(fit != null, s.clockCheckFailed, s.stream == null || s.stream.manifest != null, s.gps.active, FlowTime.shown(boot), FlowTime.chosen)
        // The colour once its 2 s fade is over, not every shade on the way.
        val tint = if (lib == null || fit == null) colour else {
            val utc = fit.utcAt(boot)
            val now = StationColour.at(lib, utc)
            if (now == StationColour.at(lib, utc + 2_100_000_000L) && now == StationColour.at(lib, utc - 2_100_000_000L)) now.toArgb() else colour
        }
        val country = reg?.second?.firstOrNull()
        var news = !said
        if (rule.due(Triple(state, tint, country), errMs, SystemClock.elapsedRealtime())) {
            val figure = if (errMs.isNaN()) "" else "±" + fmtMillis(errMs)
            colour = tint; flag = country
            album = albumWords(state, figure)
            picture = draw(ctx, state, lookOf(state, errMs), if (state.look == SyncLook.DANGER) "" else figure, tint, country)
            news = true
        }
        if (named != words) { words = named; news = true }
        val lock = keyguard.isKeyguardLocked
        if (lock != locked) { locked = lock; news = true }
        val sats = s.gps.active.takeIf { ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED }
        if (sats != satellites || !said) { satellites = sats; media.setPlaybackState(playing(sats)); news = true }
        if (!news) return
        said = true
        // No duration, so no seek bar: it's live.
        media.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, words.first).putString(MediaMetadata.METADATA_KEY_ARTIST, words.second)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, album).putBitmap(MediaMetadata.METADATA_KEY_ART, picture).build())
        if (!stopped && MainActivity.session === s) changed()
    }

    /** From Android 13 the player's buttons come from here: its own pause picture for our Stop, and the satellites. Before that they come from [notice]. */
    private fun playing(sats: Boolean?) = PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP)
        .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
        .apply { if (sats != null) addCustomAction(PlaybackState.CustomAction.Builder(SATELLITES, satelliteWords(sats), satelliteIcon(sats)).build()) }.build()
    private fun satelliteWords(on: Boolean) = if (on) "Satellites on" else "Satellites off (Privacy mode)"
    private fun satelliteIcon(on: Boolean) = if (on) R.drawable.ic_satellites_on else R.drawable.ic_satellites_off

    fun notice(channel: String, open: PendingIntent, stop: PendingIntent, turn: PendingIntent): Notification {
        val sats = satellites
        val b = Notification.Builder(ctx, channel).setSmallIcon(R.drawable.ic_brocast).setContentTitle(words.first).setContentText(words.second.ifEmpty { null }).setLargeIcon(picture)
            .setColor(colour).setContentIntent(open).setOngoing(true).setShowWhen(false).setVisibility(Notification.VISIBILITY_PUBLIC).setCategory(Notification.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (sats != null) b.addAction(Notification.Action.Builder(Icon.createWithResource(ctx, satelliteIcon(sats)), satelliteWords(sats), turn).build())
        b.addAction(Notification.Action.Builder(Icon.createWithResource(ctx, R.drawable.ic_stop), "Stop", stop).build())
        return b.setStyle(Notification.MediaStyle().setMediaSession(media.sessionToken).setShowActionsInCompactView(*(if (sats != null) intArrayOf(0, 1) else intArrayOf(0)))).build()
    }

    companion object {
        private const val TAG = "LockPlayer"
        const val SATELLITES = "satellites"

        /** The state tile (design/screens/notification-art): a still picture, not a clock. All that matters is in the middle 60%, since Android crops it. */
        fun draw(ctx: Context, state: SyncState, look: SyncLook, figure: String, station: Int, country: String?): Bitmap {
            val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val white = Ink.text.toArgb()
            val tint = when (look) { SyncLook.STATION -> station; SyncLook.NEUTRAL -> Ink.textSecondary.toArgb(); SyncLook.WARN -> Ink.warn.toArgb(); SyncLook.DANGER -> Ink.danger.toArgb() }
            c.drawColor(Ink.bg.toArgb())
            fun line(colour: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = colour; strokeWidth = width; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            fun fill(colour: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
            fun text(font: Int, weight: Int, size: Float, spacing: Float, colour: Int) = fill(colour).apply {
                typeface = ctx.resources.getFont(font); fontVariationSettings = "'wght' $weight"; textSize = size; letterSpacing = spacing / size; textAlign = Paint.Align.CENTER
            }
            fun ring(r: Float) = RectF(256 - r, 256 - r, 256 + r, 256 + r)
            c.drawCircle(256f, 256f, 186f, line(Ink.grid.toArgb(), 12f).apply { strokeCap = Paint.Cap.BUTT; pathEffect = DashPathEffect(floatArrayOf(2.6f, 16.87f), 0f) })
            c.drawLine(256f, 58f, 256f, 84f, line(if (look == SyncLook.NEUTRAL) white else tint, 5f).apply { strokeCap = Paint.Cap.BUTT })
            if (look != SyncLook.DANGER) c.drawArc(ring(160f), -90f, 272f, false, line(if (look == SyncLook.NEUTRAL) Ink.muted.toArgb() else tint, 7f))
            if (look == SyncLook.STATION) c.drawCircle(256f, 256f, 138f, line(tint, 18f).apply { alpha = 38 })
            c.drawTextOnPath("TEDDINGTON · GREENWICH", Path().apply { addArc(ring(210f), 180f, 180f) }, 0f, 0f, text(R.font.space_grotesk, 500, 24f, 6f, Ink.textSecondary.toArgb()))
            when (state.mark) {
                SyncMark.DOT -> c.drawCircle(256f, 212f, 12f, fill(tint))
                SyncMark.RING -> c.drawCircle(256f, 212f, 10f, line(tint, 5f))
                SyncMark.TRIANGLE -> c.drawPath(Path().apply { moveTo(256f, 194f); lineTo(272f, 222f); lineTo(240f, 222f); close() }, fill(tint))
                SyncMark.CROSS -> line(tint, 7f).let { p -> c.drawLine(244f, 196f, 268f, 220f, p); c.drawLine(268f, 196f, 244f, 220f, p) }
                SyncMark.LOCK -> line(white, 5f).let { p ->
                    c.drawRoundRect(RectF(238f, 202f, 274f, 228f), 4f, 4f, p)
                    c.drawPath(Path().apply { moveTo(245f, 202f); lineTo(245f, 195f); arcTo(RectF(245f, 184f, 267f, 206f), 180f, 180f); lineTo(267f, 202f) }, p)
                }
            }
            val big = text(R.font.space_grotesk, 700, state.size, state.size / 10, white)
            state.tile.forEachIndexed { i, w -> c.drawText(w, 256f, 278f + 52 * i, big) }
            if (figure.isNotEmpty() && state.tile.size == 1) c.drawText(figure, 256f, 334f, text(R.font.jetbrains_mono, 600, 44f, 0f, tint))
            // The artist's country in the corner, as on Now playing (hand-off 71); the words stay names only.
            country?.lowercase()?.takeIf { it.length == 2 && it.all { ch -> ch in 'a'..'z' } }?.let { cc -> runCatching { ctx.assets.open("flags/4x3/$cc.webp").use { BitmapFactory.decodeStream(it) } }.getOrNull() }?.let { f ->
                val at = RectF(336f, 360f, 420f, 424f)
                c.drawRoundRect(RectF(at.left - 8, at.top - 8, at.right + 8, at.bottom + 8), 14f, 14f, fill(Ink.bg.toArgb()))
                c.save(); c.clipPath(Path().apply { addRoundRect(at, 8f, 8f, Path.Direction.CW) }); c.drawBitmap(f, null, at, Paint(Paint.FILTER_BITMAP_FLAG)); c.restore()
            }
            return bmp
        }
    }
}
