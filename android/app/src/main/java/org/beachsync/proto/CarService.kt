package org.beachsync.proto

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser.MediaItem
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Process
import android.service.media.MediaBrowserService
import android.util.Log
import android.view.KeyEvent
import java.security.MessageDigest

/**
 * Brocast's list for a car's screen (Android Auto), and for the player Android keeps in the shade after Stop, so that Play works without opening the app
 * (docs/car.md). It names the phone's stations and starts one ([Listening]); the run itself is [SessionService]'s, as always. On the main thread, and far from
 * the audio thread. Waiting for a check in a real car: `Waiting.CAR` turns the whole service on.
 */
class CarService : MediaBrowserService() {
    override fun onCreate() {
        super.onCreate()
        StationNames.load(this); HiddenStations.load(this)
        sessionToken = OnePlayer.take(this, this).sessionToken
        OnePlayer.rest()
    }

    override fun onDestroy() { OnePlayer.leave(this); super.onDestroy() }

    override fun onGetRoot(pkg: String, uid: Int, hints: Bundle?): BrowserRoot? {
        if (!allowed(pkg, uid)) { Log.i(TAG, "refused: $pkg"); return null }
        // Android's shade wants the one thing to play again, and says so.
        if (hints?.getBoolean(BrowserRoot.EXTRA_RECENT) == true) return BrowserRoot(CarPlan.AGAIN, Bundle().apply { putBoolean(BrowserRoot.EXTRA_RECENT, true) })
        return BrowserRoot(CarPlan.ROOT, null)
    }

    override fun onLoadChildren(parent: String, result: Result<List<MediaItem>>) {
        if (parent == CarPlan.ROOT) {
            // A car shows only folders at the top, as tabs. One tab, so it opens on the stations.
            val d = MediaDescription.Builder().setMediaId(CarPlan.STATIONS).setTitle("Stations").setIconUri(android.net.Uri.parse("android.resource://$packageName/${R.drawable.ic_brocast}")).build()
            result.sendResult(listOf(MediaItem(d, MediaItem.FLAG_BROWSABLE)))
            return
        }
        if (parent != CarPlan.STATIONS && parent != CarPlan.AGAIN) { result.sendResult(emptyList()); return }
        val here = Saved.station(this)
        if (here.isEmpty()) { result.sendResult(emptyList()); return }
        val now = nowOn(here)
        result.detach()
        Thread({   // the list of stations is a file
            val lines = runCatching { CarPlan.lines(here, if (parent == CarPlan.AGAIN) emptyList() else known(this), org.beachsync.proto.ui.stationName(this, here), now) }.getOrDefault(emptyList())
            result.sendResult(lines.map { MediaItem(MediaDescription.Builder().setMediaId(it.id).setTitle(it.title).setSubtitle(it.under).build(), MediaItem.FLAG_PLAYABLE) })
        }, "car-list").start()
    }

    /** The set and artist on air on the station in use, if its list is already open in this process: a car's look at the list must not open the library. */
    private fun nowOn(here: String): Pair<String, String>? {
        val lib = LibraryStore.existing()?.takeIf { it.meshKey == here } ?: return null
        val item = org.beachsync.proto.ui.nowPlayingItem(lib, Session.nowBoot()) ?: return null
        return item.title to (lib.artistNames(item.id) ?: item.artist)
    }

    private fun allowed(pkg: String, uid: Int): Boolean {
        if (uid == Process.myUid()) return true
        val pm = packageManager
        if (pm.getPackagesForUid(uid)?.contains(pkg) != true) return false
        // Android itself, what is signed with its key (the shade, Bluetooth), and what it lets control any player.
        val system = uid == Process.SYSTEM_UID || pm.checkSignatures("android", pkg) == PackageManager.SIGNATURE_MATCH ||
            pm.checkPermission(Manifest.permission.MEDIA_CONTENT_CONTROL, pkg) == PackageManager.PERMISSION_GRANTED
        return CarPlan.allowed(pkg, false, system, if (system) emptyList() else prints(pkg))
    }

    private fun prints(pkg: String): List<String> = runCatching {
        val s = packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return emptyList()
        // An app signed by several at once is none of the known ones; one whose key was changed shows its latest.
        (if (s.hasMultipleSigners()) emptyArray() else s.apkContentsSigners).map { c -> MessageDigest.getInstance("SHA-256").digest(c.toByteArray()).joinToString("") { "%02x".format(it) } }
    }.getOrDefault(emptyList())

    companion object {
        private const val TAG = "CarService"

        /** The phone's stations, newest first. Reads a file. */
        internal fun known(ctx: Context): List<CarPlan.Station> =
            StationHistory.load(ctx).filter { !HiddenStations.has(it.key) }.map { CarPlan.Station(it.key, org.beachsync.proto.ui.stationName(ctx, it.key), StationHistory.lastWords(it.last)) }
    }
}

/**
 * Brocast's one line in Android's list of players. A run ([SessionService]) and the car's list ([CarService]) share it, because a car keeps the one it was given
 * for the whole drive, from run to run. Main thread only.
 */
internal object OnePlayer {
    /** What the buttons do while a run is going. */
    interface Run { fun stop(); fun key(k: KeyEvent); fun action(name: String) }

    private var media: MediaSession? = null
    private val users = HashSet<Any>()
    private var run: Run? = null
    private var app: Context? = null

    fun take(ctx: Context, who: Any): MediaSession {
        users += who; app = ctx.applicationContext
        return media ?: MediaSession(ctx.applicationContext, "brocast").also { it.setCallback(buttons); media = it }
    }

    fun leave(who: Any) {
        users -= who
        if (users.isEmpty()) { media?.release(); media = null; app = null }
    }

    fun running(r: Run) {
        run = r
        media?.setPlaybackState(state(PlaybackState.STATE_PLAYING).build()); media?.isActive = true
    }

    /** The run [who] is over. A car or the shade may still show the player: it then waits with a Play button. */
    fun ended(who: Any) { run = null; leave(who); rest() }

    fun rest() { if (run == null) still(null) }

    /** Nothing plays. [why]: what to tell somebody who just pressed Play. */
    private fun still(why: CarPlan.Cant?) {
        val m = media ?: return; val ctx = app ?: return
        val here = Saved.station(ctx)
        val say = why ?: if (here.isEmpty()) CarPlan.Cant.NO_STATION else null
        m.setPlaybackState(state(if (say != null) PlaybackState.STATE_ERROR else PlaybackState.STATE_STOPPED).apply { if (say != null) setErrorMessage(say.say) }.build())
        m.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, if (here.isEmpty()) "Brocast" else org.beachsync.proto.ui.stationName(ctx, here)).putString(MediaMetadata.METADATA_KEY_ARTIST, "").build())
        m.isActive = false   // the headphones' button belongs to whoever plays
    }

    /** No pause: a shared timeline doesn't wait, so Android's pause is our Stop. There's no time bar either, since it's live. */
    fun state(s: Int): PlaybackState.Builder = PlaybackState.Builder().setState(s, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (s == PlaybackState.STATE_PLAYING) 1f else 0f).setActions(
        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP or
            if (org.beachsync.proto.ui.Waiting.car) PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or PlaybackState.ACTION_PLAY_FROM_SEARCH else 0L)

    private fun play(key: String?) {
        val ctx = app ?: return
        Listening.play(ctx, key)?.let { Log.i("OnePlayer", "can't play: $it"); still(it) }
    }

    private val buttons = object : MediaSession.Callback() {
        override fun onPlay() { if (run == null) play(null) }
        override fun onPlayFromMediaId(id: String?, extras: Bundle?) { CarPlan.keyOf(id)?.let { play(it) } }
        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            val ctx = app ?: return
            Thread({ val key = CarPlan.asked(query, CarService.known(ctx))?.key; android.os.Handler(android.os.Looper.getMainLooper()).post { if (key != null || run == null) play(key) } }, "car-asked").start()
        }
        override fun onPause() { run?.stop() }
        override fun onStop() { run?.stop() }
        override fun onCustomAction(action: String, extras: Bundle?) { run?.action(action) }
        override fun onMediaButtonEvent(intent: Intent): Boolean {
            val r = run ?: return super.onMediaButtonEvent(intent)
            val k = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
            if (k.action == KeyEvent.ACTION_DOWN && k.repeatCount == 0) r.key(k)
            return true
        }
    }
}
