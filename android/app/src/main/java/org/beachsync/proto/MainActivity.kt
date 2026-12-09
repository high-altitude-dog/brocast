package org.beachsync.proto

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import org.beachsync.proto.ui.PocketGuard
import org.beachsync.proto.ui.NewsSettingsScreen
import org.beachsync.proto.ui.SyncLineScreen
import org.beachsync.proto.ui.DataSharingScreen
import org.beachsync.proto.ui.DataSharingAdvancedScreen
import org.beachsync.proto.ui.DataLogScreen
import org.beachsync.proto.ui.IdentityWizard
import org.beachsync.proto.ui.KeptScreen
import org.beachsync.proto.ui.TestCardScreen
import org.beachsync.proto.ui.TestCardSetupScreen
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.beachsync.proto.ui.BenchActions
import org.beachsync.proto.ui.BenchState
import org.beachsync.proto.ui.CalibrationPage
import org.beachsync.proto.ui.EarcupPage
import org.beachsync.proto.ui.SatellitesScreen
import org.beachsync.proto.ui.SyncScope
import org.beachsync.proto.ui.BeatSyncScope
import org.beachsync.proto.ui.NowPlaying
import org.beachsync.proto.ui.EventLogScreen
import org.beachsync.proto.ui.StreamGapScreen
import org.beachsync.proto.ui.StereoScreen
import org.beachsync.proto.ui.ArtistPhotoScreen
import org.beachsync.proto.ui.SwarmScreen
import org.beachsync.proto.ui.BufferScreen
import org.beachsync.proto.ui.TimeSignalsScreen
import org.beachsync.proto.ui.SettingsPage
import org.beachsync.proto.ui.TestBench

/** Opens on Now playing. The test scripts launch straight into the test bench. The run itself lives in [Session]. */
class MainActivity : ComponentActivity(), BenchActions {
    private val prefs by lazy { getSharedPreferences("proto", MODE_PRIVATE) }
    private val state = BenchState()

    private val locationPermissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    private val runStopped: () -> Unit = { state.session = null; runOnUiThread { startIdle() } }
    private var idle: IdleClock? = null
    private var visible = false
    private var listenLag: Double? = null
    private var listenFromLibrary = false
    private var earcupOutput: AudioOutput? = null
    private var earcupRuns = 3
    /** Pass it on (hand-off 53): a brocast://pass link, from the camera app or the in-app scan. */
    private var incomingPass by mutableStateOf<org.beachsync.proto.ui.PassLink?>(null)
    // Debug builds: `am start --es open visualiser [--es visQuery …]` opens the visualiser spike, also into a running app without
    // restarting it, so a run (the music) carries on. The count makes a repeat request reopen it.
    private var visRequest by mutableStateOf(0 to "")
    private fun takeVisRequest(i: Intent?) { if (BuildConfig.DEBUG && i?.getStringExtra("open") == "visualiser") visRequest = visRequest.first + 1 to (i.getStringExtra("visQuery") ?: "") }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        org.beachsync.proto.ui.PassLink.parse(intent.dataString)?.let { incomingPass = it }
        takeVisRequest(intent)
        takeTestFeatures(intent)
    }

    // Test features from adb, release builds too (for the measure scripts): am start -n org.beachsync.proto/.MainActivity --ez testFeatures true|false
    private fun takeTestFeatures(i: Intent?) {
        if (i?.hasExtra("testFeatures") == true) org.beachsync.proto.ui.TestFeatures.set(this, i.getBooleanExtra("testFeatures", false))
        // GNSS A/B arms (measure/sat_session.py --extras): --ez abAssist|abNetAid|abFewSat true|false, remembered like the bench switches.
        for ((extra, key) in listOf("abAssist" to "assistEveryStart", "abNetAid" to "netAid", "abFewSat" to "fewSat"))
            if (i?.hasExtra(extra) == true) GnssAb.set(this, key, i.getBooleanExtra(extra, false))
    }

    /** Asked only from Now playing's card or Calibration's row, once Bluetooth headphones are connected, because their name is the only reason the app wants this. */
    private val askForHeadsetName = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) A2dpCodec.connect(this) else prefs.edit().putInt(KEY_BT_NAME_REFUSED, prefs.getInt(KEY_BT_NAME_REFUSED, 0) + 1).apply()
    }

    /** The clock runs with no run going, so the screen always has a source and Play starts with a clock in hand. Only while on screen. */
    private fun startIdle() {
        if (!visible || idle != null || session != null) return
        val c = IdleClock(applicationContext, state.policy)
        c.start(state.satellites && hasLocation())
        idle = c
        state.idleGps = c.gps
    }

    private fun stopIdle() {
        idle?.stop(); idle = null; state.idleGps = null
    }

    override fun onStart() { super.onStart(); visible = true; HoldStore.restore(this); startIdle() }

    override fun onStop() { visible = false; HoldStore.save(this); if (session == null) stopIdle(); super.onStop() }

    private val proximity = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) { PocketGuard.covered = e.values[0] < e.sensor.maximumRange.coerceAtMost(5f) }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    override fun onPause() {
        getSystemService(SensorManager::class.java).unregisterListener(proximity)
        PocketGuard.covered = false
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        PocketGuard.resumedAt = SystemClock.uptimeMillis()
        getSystemService(SensorManager::class.java).let { sm -> sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sm.registerListener(proximity, it, SensorManager.SENSOR_DELAY_NORMAL) } }
        A2dpCodec.connect(this)   // also after the permission is given in app settings
        if (leftForFilesAccess) {
            leftForFilesAccess = false
            finishMusicChoice()
            if (SharedLibrary.permitted() && !SharedLibrary.following(this)) android.widget.Toast.makeText(this, "Restart Brocast to keep your music in Music/Brocast", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private val askForMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) earcupOutput?.let { beginEarcup(it) }
    }

    private val askForStart = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (state.satellites && !hasLocation()) satellitesOff()
        begin(state.satellites)
    }

    private val askForSwitch = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) satellitesInRun(true) else satellitesOff()
    }

    private var backgroundDone: ((Boolean) -> Unit)? = null
    private val askForBackground = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        backgroundDone?.invoke(WarmJob.hasFine(this) && WarmJob.hasBackground(this)); backgroundDone = null
    }
    private val askForFineThenBackground = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (WarmJob.hasFine(this)) askForBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        else { backgroundDone?.invoke(false); backgroundDone = null }
    }
    override fun hasBackgroundLocation() = WarmJob.hasFine(this) && WarmJob.hasBackground(this)
    override fun askBackgroundLocation(done: (Boolean) -> Unit) {
        backgroundDone = done
        if (WarmJob.hasFine(this)) askForBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) else askForFineThenBackground.launch(locationPermissions)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onRunStopped = runStopped
        bassHook = this
        org.beachsync.proto.ui.ScreenPrefs.load(this)
        GnssAb.load(this)
        NtpSettings.load(this)
        WarmJob.sync(this)   // re-sync the between-sessions warm-up job with the setting and the permission
        NetWatch.start(applicationContext)
        News.load(this)
        // The app is always dark, so the bars' icons stay light whatever the phone's own theme is.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC
        val firstLaunch = !prefs.getBoolean(KEY_LAUNCHED, false) && prefs.all.isEmpty()   // an app updated from before this key isn't new
        prefs.edit().putBoolean(KEY_LAUNCHED, true).apply()
        state.headphonesNameOffer = !firstLaunch && !prefs.getBoolean(KEY_BT_NAME_ASKED, false)
        state.musicChoice = SharedLibrary.choice(this)
        state.musicFolderText = SharedLibrary.describe(this)
        if (!SharedLibrary.chosen(this)) {
            // A fresh install that finds Documents/Brocast from an earlier one asks first; anything else just starts with the default.
            if (firstLaunch && SharedLibrary.earlierInstallFolder()) { state.musicFound = true; awaitingChoice = true }
            else { SharedLibrary.setChoice(this, SharedLibrary.DOCS); state.musicChoice = SharedLibrary.DOCS; state.musicFolderText = SharedLibrary.describe(this) }
        }
        state.musicNotice = SharedLibrary.choice(this) == SharedLibrary.DOCS && !prefs.getBoolean(KEY_DOCS_NOTICE, false)
        load()
        state.session = session
        val testScript = intent?.hasExtra("tickPattern") == true || (intent?.hasExtra("soloSlot") == true && intent?.hasExtra("library") != true)
        if (!testScript) applyStation()
        window.decorView.post(newsTicker)
        state.eventLog = eventLog
        org.beachsync.proto.ui.PassLink.parse(intent?.dataString)?.let { incomingPass = it }
        setContent {
            val fromTestScript = intent?.hasExtra("tickPattern") == true || intent?.hasExtra("soloSlot") == true
            val home = if (fromTestScript) Page.BENCH else Page.NOW
            var page by remember { mutableStateOf(home) }
            var benchFromSettings by remember { mutableStateOf(false) }   // Developer options opened the bench, so Back returns to Settings
            var from by remember { mutableStateOf(home) }   // where the event log and nudge screens go back to
            var logLane by remember { mutableStateOf<Lane?>(null) }
            var artistFrom by remember { mutableStateOf(home) }
            org.beachsync.proto.ui.StationColour.Driver(state.library)
            var passGive by remember { mutableStateOf<String?>(null) }
            var passFrom by remember { mutableStateOf(Page.KEPT) }   // Pass it on goes back to Kept or the Set list
            var keptFrom by remember { mutableStateOf(home) }       // Kept goes back to Now playing, Settings or the Set list
            var whereId by remember { mutableStateOf("") }               // Where it came from: which set, and where Back goes
            var whereFrom by remember { mutableStateOf(home) }
            var identityAt by remember { mutableStateOf(0 to 0) }   // Settings › You opens the identity flow at a step and role
            LaunchedEffect(incomingPass) { if (incomingPass != null) page = Page.PASS_RECEIVE }
            LaunchedEffect(Unit) { takeVisRequest(intent); org.beachsync.proto.ui.TestFeatures.load(this@MainActivity) }
            LaunchedEffect(visRequest) { if (visRequest.first > 0) page = Page.VIS }
            var artistItem by remember { mutableStateOf<String?>(null) }
            var cardSetup by remember { mutableStateOf<org.beachsync.proto.ui.TestCardSetup?>(null) }
            var visFromSeam by remember { mutableStateOf(false) }   // the visualiser was entered from the Live Seam, so it folds back into Now playing
            val leaveVisual = { if (visFromSeam) { visFromSeam = false; org.beachsync.proto.ui.SeamPortal.returning = true; page = home } else page = Page.BENCH }
            BackHandler(page == Page.VIS) { leaveVisual() }
            BackHandler(page != home && page != Page.VIS) {
                if (page == Page.EARCUP) cancelEarcup()
                page = when (page) { Page.LOG, Page.NUDGE -> from; Page.EARCUP -> Page.CALIBRATION; Page.ADVANCED, Page.DATALOG -> Page.DATA; Page.SYNC_LINE -> Page.SYNC; Page.DATA, Page.IDENTITY, Page.CARD_SETUP, Page.NEWS -> Page.SETTINGS; Page.CARD -> Page.CARD_SETUP; Page.PASS_GIVE -> passFrom; Page.KEPT -> keptFrom; Page.WHERE -> whereFrom; Page.WHERE_PICK, Page.BASS_EQ -> Page.SETTINGS; Page.VIS -> Page.BENCH; Page.BENCH -> if (benchFromSettings) Page.SETTINGS else home; Page.ARTIST -> if (artistFrom == Page.KEPT) Page.KEPT else home; else -> home }
            }
            when (page) {
                // Hand-off 84: the new Home by default; Settings › Screen › New home screen off brings back the previous one.
                Page.NOW -> if (org.beachsync.proto.ui.ScreenPrefs.newHome) org.beachsync.proto.ui.HomeV2(state, this, { logLane = null; from = Page.NOW; page = Page.LOG }, { from = Page.NOW; page = Page.NUDGE }, { benchFromSettings = false; page = Page.BENCH }, { page = Page.SETTINGS }, { page = Page.SIGNALS }, { page = Page.CALIBRATION }, { page = Page.SATELLITES }, { page = Page.STEREO }, { page = Page.ARTIST }, { page = Page.SWARM }, { page = Page.BUFFER }, { keptFrom = Page.NOW; page = Page.KEPT }, { id -> whereId = id; whereFrom = Page.NOW; page = Page.WHERE }, openFind = { page = Page.FIND }, openVisual = { visFromSeam = true; page = Page.VIS }) { page = Page.SET_LIST }
                    else NowPlaying(state, this, { logLane = null; from = Page.NOW; page = Page.LOG }, { from = Page.NOW; page = Page.NUDGE }, { benchFromSettings = false; page = Page.BENCH }, { page = Page.SETTINGS }, { page = Page.SIGNALS }, { page = Page.CALIBRATION }, { page = Page.SATELLITES }, { page = Page.STEREO }, { page = Page.ARTIST }, { page = Page.SWARM }, { page = Page.BUFFER }, { keptFrom = Page.NOW; page = Page.KEPT }, { id -> whereId = id; whereFrom = Page.NOW; page = Page.WHERE }, openFind = { page = Page.FIND }, openVisual = { visFromSeam = true; page = Page.VIS }) { page = Page.SET_LIST }
                Page.KEPT -> KeptScreen(state, { page = keptFrom }, { id -> artistFrom = Page.KEPT; artistItem = id; page = Page.ARTIST }, { id -> passGive = id; passFrom = Page.KEPT; page = Page.PASS_GIVE }) {
                    org.beachsync.proto.ui.scanPassCode(this) { link -> if (link != null) incomingPass = link else android.widget.Toast.makeText(this, "That isn't a Brocast code", android.widget.Toast.LENGTH_SHORT).show() }
                }
                Page.PASS_GIVE -> passGive?.let { org.beachsync.proto.ui.PassGiveScreen(state.library, it, state.stationKey.trim().lowercase()) { page = passFrom } }
                Page.SET_LIST -> org.beachsync.proto.ui.SetListScreen(state, { page = home }, { keptFrom = Page.SET_LIST; page = Page.KEPT }, { id -> whereId = id; whereFrom = Page.SET_LIST; page = Page.WHERE }, { id -> passGive = id; passFrom = Page.SET_LIST; page = Page.PASS_GIVE }, { visFromSeam = false; page = Page.VIS })
                Page.PASS_RECEIVE -> incomingPass?.let { link -> org.beachsync.proto.ui.PassReceiveScreen(state.library, link, state.stationKey.trim().lowercase(), { st -> state.stationKey = st; save(); applyStation() }) { incomingPass = null; page = home } }
                Page.CALIBRATION -> CalibrationPage(state, this, { page = home }, { resetEarcup(); page = Page.EARCUP })
                Page.EARCUP -> EarcupPage(state, this) { page = Page.CALIBRATION }
                Page.SIGNALS -> TimeSignalsScreen(state, this, { page = Page.SATELLITES }) { page = home }
                Page.SYNC -> SyncScope(state, this, { page = Page.SETTINGS }, { page = Page.SYNC_LINE }) { page = Page.CARD_SETUP }
                Page.SYNC_LINE -> SyncLineScreen(state) { page = Page.SYNC }
                Page.BEAT -> BeatSyncScope(state) { page = Page.SETTINGS }
                Page.STEREO -> StereoScreen(state, this, openBassEq = { page = Page.BASS_EQ }) { page = home }
                Page.BASS_EQ -> org.beachsync.proto.ui.BassEqScreen(state, this) { page = Page.SETTINGS }
                Page.ARTIST -> ArtistPhotoScreen(state, if (artistFrom == Page.KEPT) artistItem else null) { page = if (artistFrom == Page.KEPT) Page.KEPT else home; artistFrom = home }
                Page.SWARM -> SwarmScreen { page = home }
                Page.WHERE -> org.beachsync.proto.ui.WhereFromScreen(state.library, whereId, { page = whereFrom }) { page = Page.SWARM }
                Page.WHERE_PICK -> org.beachsync.proto.ui.WhereFromPickScreen(state.library, { page = Page.SETTINGS }) { id -> whereId = id; whereFrom = Page.WHERE_PICK; page = Page.WHERE }
                Page.BUFFER -> BufferScreen(state, { page = home }) { page = Page.SWARM }
                Page.SATELLITES -> SatellitesScreen(state, this, { page = home }, { page = Page.SIGNALS })
                Page.SETTINGS -> SettingsPage(state, this, { page = home }, { page = Page.CALIBRATION }, { page = Page.SATELLITES }, { page = Page.SYNC }, { page = Page.BEAT }, { page = Page.STEREO }, { page = Page.DATA }, { step, role -> identityAt = step to role; page = Page.IDENTITY }, { keptFrom = Page.SETTINGS; page = Page.KEPT }, { page = Page.WHERE_PICK }, { page = Page.CARD_SETUP }, openRealign = { from = Page.SETTINGS; page = Page.NUDGE }, openDeveloper = { benchFromSettings = true; page = Page.BENCH }, openBassEq = { page = Page.BASS_EQ }) { page = Page.NEWS }
                Page.CARD_SETUP -> TestCardSetupScreen(state, this, { page = Page.SETTINGS }) { cardSetup = it; page = Page.CARD }
                Page.CARD -> cardSetup?.let { TestCardScreen(state, this, it) { page = Page.CARD_SETUP } }
                Page.NEWS -> NewsSettingsScreen(state.library) { page = Page.SETTINGS }
                Page.IDENTITY -> androidx.compose.runtime.key(identityAt) { IdentityWizard(!state.satellites, identityAt.first, identityAt.second) { page = Page.SETTINGS } }
                Page.DATA -> DataSharingScreen({ page = Page.SETTINGS }, { page = Page.DATALOG }, { page = Page.ADVANCED })
                Page.ADVANCED -> DataSharingAdvancedScreen { page = Page.DATA }
                Page.DATALOG -> DataLogScreen { page = Page.DATA }
                Page.BENCH -> TestBench(state, this, { logLane = it; from = Page.BENCH; page = Page.LOG }, { from = Page.BENCH; page = Page.NUDGE }) { page = Page.VIS }
                Page.FIND -> org.beachsync.proto.ui.FindStationScreen(state, state.stationKey.trim().lowercase(), { key -> state.stationKey = key; save(); applyStation(); page = home }, { link -> incomingPass = link }) { page = home }
                Page.VIS -> androidx.compose.runtime.key(visRequest) { org.beachsync.proto.ui.VisualiserScreen(state, visRequest.second, visFromSeam) { leaveVisual() } }
                Page.LOG -> EventLogScreen(state, logLane) { page = from }
                Page.NUDGE -> StreamGapScreen(state, this) { page = from }
            }
            if (state.musicFound) { BackHandler {}; org.beachsync.proto.ui.FoundMusicScreen(state.musicChoiceError, ::answerFoundMusic) }
            else if (state.musicChoiceOpen) {
                BackHandler { closeMusicChoice() }
                org.beachsync.proto.ui.MusicChoiceScreen(state.musicChoice, state.musicChoiceError, state.musicFolderText, ::chooseMusicPlace) { closeMusicChoice() }
            }
            org.beachsync.proto.ui.QrScanHost()   // the in-app QR scanner, over whichever page asked for it
            org.beachsync.proto.ui.SyncNudgeOverlays(state, this)   // the Sync view's Keep-it toast and sheet, over whichever page it left for
            org.beachsync.proto.ui.ClockSheetHost(state)   // How the clock is set (hand-off 75), over whichever page opened it
        }
    }

    /** Running-order news (hand-off 41), once a second while the app is alive, on the main thread, from the library only. */
    private val newsTicker = object : Runnable {
        override fun run() {
            org.beachsync.proto.ui.OrderNews.tick(this@MainActivity, state.library, state.eventLog)
            window.decorView.postDelayed(this, 1000L)
        }
    }

    override fun onDestroy() {
        window.decorView.removeCallbacks(newsTicker)
        if (onRunStopped === runStopped) onRunStopped = null
        if (bassHook === this) bassHook = null
        // Closing the app (Back out of it, or finished) stops the music. Home, the screen going off or a rotation don't.
        if (isFinishing && !isChangingConfigurations && session != null) { stopRun(); SessionService.end(this) }
        super.onDestroy()
    }

    override fun startOrStop() {
        if (session != null) {
            stopRun()
            SessionService.end(this)
            return
        }
        save()
        val ask = ArrayList<String>()
        if (state.satellites && !hasLocation()) ask.addAll(locationPermissions)
        // Saying no only hides the notice: the run still stays alive off screen.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ask.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ask.isEmpty()) begin(state.satellites) else askForStart.launch(ask.toTypedArray())
    }

    private fun begin(satellitesOn: Boolean) {
        val fromLibrary = listenFromLibrary || intent?.getBooleanExtra("library", false) == true
        listenFromLibrary = false
        val settings = Settings(
            url = state.url.trim(),
            stream = state.stream || fromLibrary,
            policy = state.policy,
            pitchHz = state.pitch.toDoubleOrNull() ?: 2000.0,
            lagMs = listenLag ?: state.lag.toDoubleOrNull() ?: 0.0,
            channel = playedChannel(state.channel),   // headphones give each ear its own side; Woofer needs an external output
            nudgeMode = state.nudgeMode,
            nudgePeriodS = state.nudgePeriodS,
            // Only measure/quicktest.py sets this, for the launch it starts. It isn't saved, so a run from the screen never gets it.
            tickPattern = when (intent?.getStringExtra("tickPattern")) { "A" -> Renderer.PATTERN_A; "B" -> Renderer.PATTERN_B; else -> Renderer.PATTERN_OFF },
            // The same goes for these, from measure/musictest.py.
            soloSlot = intent?.getIntExtra("soloSlot", 0) ?: 0,
            soloCount = intent?.getIntExtra("soloCount", 0) ?: 0,
            library = fromLibrary,
            lagSource = if (listenLag != null) state.lagSource else "typed",
            lagPlusMinusMs = if (listenLag != null) output().let { savedCalibration(it) ?: tableCalibration(it) }.plusMinusMs else Double.NaN,
            woofer = state.woofer,
        )
        listenLag = null
        stopIdle()   // the run brings its own time sources; the fits they inherit carry on
        SessionService.run(this, satellitesOn)
        val started = Session(applicationContext, settings, satellitesOn)
        PearsEngine.flushTo(started.events)   // first listen's lines come before the run's own
        started.start()
        session = started
        eventLog = started.events
        state.session = started
        state.eventLog = started.events
    }

    /** Location is asked for only when the listener wants satellites. Saying no leaves the switch off and the music playing. */
    override fun setSatellites(on: Boolean) {
        state.satellites = on
        prefs.edit().putBoolean(KEY_SATELLITES, on).apply()
        if (on && !hasLocation()) askForSwitch.launch(locationPermissions) else satellitesInRun(on)
    }

    /** Be counted as a listener (hand-off 36, the user's split from Use satellites): off leaves this phone out of the listener count. */
    override fun setCounted(on: Boolean) {
        state.counted = on
        prefs.edit().putBoolean(KEY_COUNTED, on).apply()
        if (state.library != null) applyStation()
    }

    /** Show my country (hand-off 38): live, without restarting the engine. */
    override fun setShowCountry(on: Boolean) {
        state.showCountry = on
        prefs.edit().putBoolean(KEY_SHOW_COUNTRY, on).apply()
        PearsEngine.setShowCountry(on)
    }

    override fun answerCountry(show: Boolean) {
        state.countryOffer = false
        prefs.edit().putBoolean(KEY_COUNTRY_ASKED, true).apply()
        if (show) setShowCountry(true)
    }

    /** Left, Right, Both or Woofer, also while playing. Headphones always get Both for Left and Right. */
    override fun setChannel(channel: Int) {
        state.channel = channel
        save()
        session?.setChannel(playedChannel(channel))
    }

    /**
     * What the Renderer plays for [channel] on the output in use (hand-off 78): Left and Right stay locked to Both on headphones (a wired
     * output counts, since Android can't tell headphones from a cable to a speaker); Woofer needs a wired or Bluetooth output.
     */
    private fun playedChannel(channel: Int): Int {
        val out = currentOutput(this)
        return when {
            channel == Renderer.WOOFER -> if (out.external) channel else Renderer.BOTH
            out.kind == OutputKind.HEADPHONES -> Renderer.BOTH
            else -> channel
        }
    }

    /** The Woofer's crossover, level and polarity: saved, and sent to a run as one snapshot. */
    override fun setWoofer(p: WooferParams) {
        state.woofer = p
        prefs.edit().putInt(KEY_WOOFER_HZ, p.crossoverHz).putInt(KEY_WOOFER_DB, p.levelDb).putBoolean(KEY_WOOFER_FLIP, p.flip).putString(KEY_WOOFER_EQ, p.encode()).apply()
        session?.setWoofer(p)
    }

    /** measure/bass_presets.py, through [BassTestReceiver] (adb only): a preset or saved settings, A/B, and the channel. */
    fun applyBassFromAdb(i: Intent) {
        var p = state.woofer
        i.getStringExtra("bassPreset")?.let { id -> WooferParams.preset(id)?.let { p = it.copy(flip = p.flip, guard = p.guard) } }
        i.getStringExtra("bassParams")?.let { WooferParams.decode(it)?.let { d -> p = d } }
        if (i.hasExtra("bassBypass")) p = p.copy(bypass = i.getBooleanExtra("bassBypass", false))
        if (p != state.woofer) setWoofer(p)
        when (i.getStringExtra("channel")?.lowercase()) {
            "woofer" -> setChannel(Renderer.WOOFER); "stereo", "both" -> setChannel(Renderer.BOTH); "left" -> setChannel(Renderer.LEFT); "right" -> setChannel(Renderer.RIGHT)
        }
    }

    override fun setLocalTime(on: Boolean) {
        state.localTime = on
        prefs.edit().putBoolean(KEY_LOCAL_TIME, on).apply()
    }

    private fun satellitesInRun(on: Boolean) {
        val running = session ?: run { idle?.setSatellites(on); return }
        SessionService.run(this, on)
        running.setSatellites(on)
    }

    private fun satellitesOff() {
        state.satellites = false
        prefs.edit().putBoolean(KEY_SATELLITES, false).apply()
    }

    override fun setNudgeMode(mode: NudgeMode) {
        state.nudgeMode = mode
        prefs.edit().putBoolean(KEY_NUDGE_MANUAL, mode == NudgeMode.MANUAL).apply()
        session?.nudge?.setMode(mode, Session.nowBoot())
    }

    override fun setNudgePeriod(seconds: Double?) {
        state.nudgePeriodS = seconds
        prefs.edit().putFloat(KEY_NUDGE_PERIOD, seconds?.toFloat() ?: -1f).apply()
        session?.nudge?.setPeriod(seconds, Session.nowBoot())
    }

    override fun listen(clicks: Boolean) {
        listenFromLibrary = !clicks
        val out = output()
        val cal = savedCalibration(out) ?: tableCalibration(out)
        if (cal.source != CalSource.NONE) { listenLag = cal.lagMs; state.lagSource = if (cal.source == CalSource.BY_EAR) "adjusted by ear" else cal.source.name.lowercase() } else state.lagSource = "not measured"
        startOrStop()
    }

    override fun output() = currentOutput(this)

    override fun askHeadphonesName() {
        notNowHeadphonesName()
        if (prefs.getInt(KEY_BT_NAME_REFUSED, 0) >= 2) startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        else askForHeadsetName.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    /** The person went to All files access settings, so on return the library starts and a restart is suggested if it wasn't allowed in time. */
    private var leftForFilesAccess = false
    /** The library waits for the answer to "Found music from an earlier install". */
    private var awaitingChoice = false

    /** Whether the picker opens at Documents/Brocast (taking back an earlier install's music) or at Documents. */
    private var pickAtBrocast = false

    private val pickMusicFolder: androidx.activity.result.ActivityResultLauncher<Intent> = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val tree = r.data?.data
        if (r.resultCode != RESULT_OK || tree == null) return@registerForActivityResult
        val path = SharedLibrary.pathFromTree(tree)
        if (path == null || !SharedLibrary.pickable(tree)) { state.musicChoiceError = "Android doesn't let apps keep files there. Pick a folder inside Documents or Download."; launchPicker(pickAtBrocast); return@registerForActivityResult }
        try { contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (e: Exception) { state.musicChoiceError = "Android wouldn't keep access to that folder. Pick another one inside Documents or Download."; return@registerForActivityResult }
        SharedLibrary.setChoice(this, SharedLibrary.FOLDER, tree, path)
        finishMusicChoice()
    }

    /** Our hint over the system picker (hand-off 69). */
    private fun launchPicker(atBrocast: Boolean) {
        android.widget.Toast.makeText(this, "Tap Use this folder. Brocast only sees this folder.", android.widget.Toast.LENGTH_LONG).show()
        pickMusicFolder.launch(SharedLibrary.pickerIntent(atBrocast))
    }

    override fun chooseMusicPlace(choice: String) {
        state.musicChoiceError = ""
        when (choice) {
            SharedLibrary.FOLDER -> { pickAtBrocast = false; launchPicker(false) }
            SharedLibrary.DOCS -> if (SharedLibrary.docsNeedsGrant(this)) { pickAtBrocast = true; launchPicker(true) }
                else { SharedLibrary.setChoice(this, SharedLibrary.DOCS); finishMusicChoice() }
            SharedLibrary.ALL -> { SharedLibrary.setChoice(this, SharedLibrary.ALL); leftForFilesAccess = true; startActivity(SharedLibrary.settingsIntent(this)) }
            else -> { SharedLibrary.setChoice(this, SharedLibrary.APP); finishMusicChoice() }
        }
    }

    override fun closeMusicChoice() { state.musicChoiceOpen = false; state.musicChoiceError = "" }

    override fun answerFoundMusic(use: Boolean) {
        state.musicChoiceError = ""
        if (use) { pickAtBrocast = true; launchPicker(true); return }
        SharedLibrary.setChoice(this, SharedLibrary.APP)
        android.widget.Toast.makeText(this, "Starting fresh in app storage. The old Documents/Brocast folder is left untouched.", android.widget.Toast.LENGTH_LONG).show()
        finishMusicChoice()
    }

    override fun dismissMusicNotice() { state.musicNotice = false; prefs.edit().putBoolean(KEY_DOCS_NOTICE, true).apply() }

    private fun finishMusicChoice() {
        state.musicChoiceOpen = false
        state.musicFound = false
        state.musicNotice = false
        state.musicChoice = SharedLibrary.choice(this)
        state.musicFolderText = SharedLibrary.describe(this)
        // The library already opened its folder this start (the screens use it before the choice): when the choice moves it, start
        // the app again so every part of it, the Pears engine included, uses the new folder. The move itself runs as it starts.
        val open = LibraryStore.existing()
        SharedLibrary.forget()
        if (open != null && open.folder.path != SharedLibrary.dir(this).path) { restartApp(); return }
        if (awaitingChoice) { awaitingChoice = false; applyStation() }
    }

    private fun restartApp() {
        android.widget.Toast.makeText(this, "Moving your music to the new folder…", android.widget.Toast.LENGTH_SHORT).show()
        val again = packageManager.getLaunchIntentForPackage(packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        startActivity(again)
        finishAffinity()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    override fun notNowHeadphonesName() {
        state.headphonesNameOffer = false
        prefs.edit().putBoolean(KEY_BT_NAME_ASKED, true).apply()
    }

    override fun tableCalibration(o: AudioOutput) = LatencyTable.lookup(RouteKey(Build.MODEL, tableRoute(o)))

    private fun tableRoute(o: AudioOutput) = if (o.external) o.key else "speaker"

    override fun savedCalibration(o: AudioOutput): Calibration? {
        val p = prefs.getString(KEY_CAL + o.key, null)?.split("|") ?: return null
        val lag = p.getOrNull(0)?.toDoubleOrNull() ?: return null
        val source = p.getOrNull(3)?.let { n -> CalSource.entries.firstOrNull { it.name == n } } ?: CalSource.EARCUP
        return Calibration(lag, p.getOrNull(1)?.toDoubleOrNull() ?: 0.0, source, p.getOrNull(2)?.toLongOrNull() ?: 0L)
    }

    override fun saveCalibration(o: AudioOutput, c: Calibration) {
        prefs.edit().putString(KEY_CAL + o.key, "${c.lagMs}|${c.plusMinusMs}|${c.measuredUtcMs}|${c.source.name}").apply()
    }

    override fun earcupValue(pass: EarcupOutcome.Pass): Calibration {
        val speaker = LatencyTable.lookup(RouteKey(Build.MODEL, "speaker"))
        return Calibration(speaker.lagMs + pass.laterMs, speaker.plusMinusMs + 1.0 + pass.scatterMs, CalSource.EARCUP, System.currentTimeMillis())
    }

    override fun startEarcup(o: AudioOutput, runs: Int) {
        earcupRuns = runs
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) beginEarcup(o)
        else { earcupOutput = o; askForMic.launch(Manifest.permission.RECORD_AUDIO) }
    }

    private fun beginEarcup(o: AudioOutput) {
        if (session != null || state.earcup != null) return
        state.earcup = EarcupRun(applicationContext, o, earcupRuns).also { it.start() }
    }

    override fun cancelEarcup() {
        state.earcup?.cancel()
        state.earcup = null
    }

    override fun resetEarcup() { state.earcup = null }

    private fun hasLocation() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun load() {
        takeTestFeatures(intent)
        resetBenchAfterReboot()
        state.url = prefs.getString(KEY_URL, "http://192.168.1.10:8080") ?: ""
        // A station's key fetches the library over the Pears mesh instead of from the server. adb: am start ... --es station <64 hex digits>, or "-" for the server.
        state.stationKey = intent?.getStringExtra("station")?.let { if (it == "-") "" else it } ?: prefs.getString(KEY_STATION, "") ?: ""
        prefs.edit().putString(KEY_STATION, state.stationKey).apply()
        // A blind relay for peers that can't reach each other directly (client-isolated Wi-Fi; user, 15 Nov). adb: --es relay <64 hex digits>, or "-" for none.
        // Kept out of the source: the key locates the server that runs it.
        intent?.getStringExtra("relay")?.let { prefs.edit().putString("relay", if (it == "-") "" else it.lowercase()).apply() }
        state.stream = prefs.getBoolean(KEY_STREAM, false)
        state.policy = when (prefs.getString(KEY_POLICY, "AUTO")) { "GPS" -> Policy.GPS_ONLY; "NTP" -> Policy.NTP_ONLY; "PEER" -> Policy.PEER_ONLY; else -> Policy.AUTO }
        state.channel = Renderer.BOTH   // Stereo at every app start (hand-off 18); a change lasts until the app restarts
        // The Woofer's settings persist (hand-off 78), including the bass equaliser (6 Dec 2026), and survive the reboot reset; the channel doesn't.
        // Before the equaliser only the flip was kept from the old keys: the new default is the small-speaker preset.
        state.woofer = WooferParams.decode(prefs.getString(KEY_WOOFER_EQ, null)) ?: WooferParams.DEFAULT.copy(flip = prefs.getBoolean(KEY_WOOFER_FLIP, false))
        state.pitch = prefs.getString(KEY_PITCH, "2000") ?: "2000"
        state.lag = prefs.getString(KEY_LAG, "0") ?: "0"
        state.satellites = prefs.getBoolean(KEY_SATELLITES, true)
        state.localTime = prefs.getBoolean(KEY_LOCAL_TIME, true)
        state.counted = prefs.getBoolean(KEY_COUNTED, true)
        state.showCountry = prefs.getBoolean(KEY_SHOW_COUNTRY, false)
        state.countryOffer = !prefs.getBoolean(KEY_COUNTRY_ASKED, false)
        PearsEngine.setShowCountry(state.showCountry)
        state.nudgeMode = if (prefs.getBoolean(KEY_NUDGE_MANUAL, false)) NudgeMode.MANUAL else NudgeMode.AUTO
        state.nudgePeriodS = prefs.getFloat(KEY_NUDGE_PERIOD, -1f).let { if (it > 0f) it.toDouble() else null }
    }

    /** After a device reboot (Settings.Global.BOOT_COUNT changed) the test-bench keys go back to their defaults; nothing else is touched. */
    private fun resetBenchAfterReboot() {
        val boot = try { android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) } catch (_: Exception) { -1 }
        if (boot < 0) return
        val last = prefs.getInt(KEY_BOOT_COUNT, -1)
        val e = prefs.edit().putInt(KEY_BOOT_COUNT, boot)
        if (BenchReset.shouldReset(boot, last)) BenchReset.KEYS.forEach { e.remove(it) }
        e.apply()
    }

    /** The library's source: the station's key over the mesh, or the server. Only acts on a change. */
    private fun applyStation() {
        if (awaitingChoice) return   // the library starts once the music folder is chosen
        val key = state.stationKey.trim().lowercase()
        val privacy = !state.counted   // Be counted as a listener, a setting of its own since hand-off 36
        if (state.library != null && "$key/$privacy" == appliedStation) return
        appliedStation = "$key/$privacy"
        // Every station switch lands here (scan, link, Find, bench): note it in stations.txt (keeps the link's relay, if it had one).
        if (key.isNotEmpty()) StationHistory.record(this, key, prefs.getString("relay", ""))
        val lib = LibraryStore.begin(this, state.url.trim(), key)
        state.library = lib
        PearsEngine.use(this, key, lib, privacy)
    }
    private var appliedStation: String? = null

    private fun save() {
        prefs.edit()
            .putString(KEY_URL, state.url.trim())
            .putString(KEY_STATION, state.stationKey.trim())
            .putBoolean(KEY_STREAM, state.stream)
            .putString(KEY_POLICY, when (state.policy) { Policy.GPS_ONLY -> "GPS"; Policy.NTP_ONLY -> "NTP"; Policy.PEER_ONLY -> "PEER"; Policy.AUTO -> "AUTO" })
            .putString(KEY_PITCH, state.pitch)
            .putString(KEY_LAG, state.lag)
            .putString(KEY_CHANNEL, when (state.channel) { Renderer.LEFT -> "LEFT"; Renderer.RIGHT -> "RIGHT"; Renderer.WOOFER -> "WOOFER"; else -> "BOTH" })
            .apply()
        if (state.library != null) applyStation()
    }

    private enum class Page { NOW, BENCH, LOG, NUDGE, SETTINGS, SIGNALS, CALIBRATION, EARCUP, SATELLITES, SYNC, SYNC_LINE, BEAT, STEREO, ARTIST, SWARM, BUFFER, DATA, ADVANCED, DATALOG, IDENTITY, KEPT, CARD_SETUP, CARD, NEWS, PASS_GIVE, PASS_RECEIVE, SET_LIST, WHERE, WHERE_PICK, VIS, FIND, BASS_EQ }

    companion object {
        /** Kept outside the activity, so a test run survives the screen being rebuilt. */
        var session: Session? = null

        /** The live screen, for [BassTestReceiver]; null when there is none. */
        var bassHook: MainActivity? = null

        /** The latest run's events, kept so they can still be read after Stop. */
        var eventLog: EventLog? = null

        /** Tells a live screen that the run stopped, including from the notification's Stop button. */
        private var onRunStopped: (() -> Unit)? = null

        fun stopRun() {
            session?.stop()
            session = null
            onRunStopped?.invoke()
        }

        private const val KEY_BOOT_COUNT = "bootCountSeen"
        private const val KEY_URL = "url"
        private const val KEY_STATION = "station"
        private const val KEY_STREAM = "stream"
        private const val KEY_POLICY = "policy"
        private const val KEY_PITCH = "pitch"
        private const val KEY_LAG = "lag"
        private const val KEY_CHANNEL = "channel"
        private const val KEY_WOOFER_HZ = "wooferHz"
        private const val KEY_WOOFER_DB = "wooferDb"
        private const val KEY_WOOFER_FLIP = "wooferFlip"
        private const val KEY_WOOFER_EQ = "wooferEq"
        private const val KEY_SATELLITES = "satellites"
        private const val KEY_LOCAL_TIME = "localTime"
        private const val KEY_COUNTED = "counted"
        private const val KEY_SHOW_COUNTRY = "showCountry"
        private const val KEY_COUNTRY_ASKED = "countryAsked"
        private const val KEY_CAL = "cal."
        private const val KEY_LAUNCHED = "launched"
        private const val KEY_DOCS_NOTICE = "docsNoticeSeen"
        private const val KEY_BT_NAME_ASKED = "btNameAsked"
        private const val KEY_BT_NAME_REFUSED = "btNameRefused"
        private const val KEY_NUDGE_MANUAL = "nudgeManual"
        private const val KEY_NUDGE_PERIOD = "nudgePeriod"
    }
}
