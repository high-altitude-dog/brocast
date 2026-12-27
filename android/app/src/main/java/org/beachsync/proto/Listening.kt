package org.beachsync.proto

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * Starts the music with nobody at the screen: Play in a car, by voice, or on the player Android keeps in the shade (docs/car.md). If Brocast's screen exists,
 * even behind other apps, it does what its own Play does. If not, this does what the screen would have done first, from what's [Saved]. It never asks for
 * anything: no permission, no choice. The screen finds the run going when it opens. Main thread.
 */
internal object Listening {
    /** The run began with Brocast off the screen. Android then keeps the satellites from it; MainActivity asks for them again when the screen opens. */
    var away = false

    /** [key]: another of this phone's stations, or null for the one in use. Null when it has started, or was playing already; else why it can't. */
    fun play(ctx: Context, key: String?): CarPlan.Cant? {
        val app = ctx.applicationContext
        if (Moved.shut(app) || MoveIn.due(app)) return CarPlan.Cant.PHONE
        val relay = if (key == null || key == Saved.station(app)) null else StationHistory.load(app).firstOrNull { it.key == key }?.relay
        val screen = MainActivity.bassHook
        return try { if (screen != null) screen.playFromAway(key, relay) else start(app, key, relay) }
        catch (e: RuntimeException) {   // Android 12: an app that isn't on screen may be refused a service of its own
            Log.w("Listening", "refused", e)
            CarPlan.Cant.PHONE
        }
    }

    private fun start(app: Context, key: String?, relay: String?): CarPlan.Cant? {
        val p = Saved.prefs(app)
        val here = Saved.station(app)
        val to = key ?: here
        if (to.isEmpty() || !SharedLibrary.chosen(app)) return CarPlan.Cant.NO_STATION
        if (MainActivity.session != null) { if (to == here) return null; MainActivity.stopRun() }
        // As MainActivity.onCreate and load do.
        org.beachsync.proto.ui.SharedStates.ready()
        Saved.resetBenchAfterReboot(app)
        org.beachsync.proto.ui.TestFeatures.load(app)
        GnssAb.load(app); NtpSettings.load(app); NetWatch.start(app); News.load(app); StationNames.load(app)
        org.beachsync.proto.ui.ReactPrefs.load(app); Identity.load(app)
        HoldStore.restore(app)
        // As joinStation and applyStation do. A station without a relay doesn't keep the last one's.
        if (to != here) p.edit().putString(Saved.KEY_STATION, to).putString(Saved.KEY_RELAY, relay.orEmpty()).apply()
        StationHistory.record(app, to, p.getString(Saved.KEY_RELAY, ""))
        PearsEngine.setShowCountry(p.getBoolean(Saved.KEY_SHOW_COUNTRY, false))
        val lib = LibraryStore.begin(app, p.getString(Saved.KEY_URL, "").orEmpty().trim(), to)
        PearsEngine.use(app, to, lib, !p.getBoolean(Saved.KEY_COUNTED, true))
        // As listenNow and begin do.
        val out = currentOutput(app)
        val cal = Saved.calibration(p, Saved.KEY_CAL + out.key) ?: Saved.table(out)
        val known = cal.source != CalSource.NONE
        val satellites = p.getBoolean(Saved.KEY_SATELLITES, true) && app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val settings = Settings(
            url = p.getString(Saved.KEY_URL, "").orEmpty().trim(), stream = true, policy = Saved.policy(p), pitchHz = p.getString(Saved.KEY_PITCH, null)?.toDoubleOrNull() ?: 2000.0,
            lagMs = if (known) cal.lagMs else p.getString(Saved.KEY_LAG, null)?.toDoubleOrNull() ?: 0.0, channel = Renderer.BOTH,
            nudgeMode = Saved.nudgeMode(p), nudgePeriodS = Saved.nudgePeriod(p), library = true, lagSource = Saved.lagSource(cal),
            lagPlusMinusMs = if (known) cal.plusMinusMs else Double.NaN, woofer = Saved.woofer(p),
        )
        SessionService.test = null
        SessionService.run(app, satellites)   // first: if Android refuses, nothing has started
        MainActivity.began(Session(app, settings, satellites))
        away = true
        return null
    }
}
