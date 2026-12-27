package org.beachsync.proto

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import org.beachsync.proto.ui.look.LookAhead
import org.beachsync.proto.ui.look.LookEverything
import org.beachsync.proto.ui.look.LookHome
import org.beachsync.proto.ui.look.LookNav
import org.beachsync.proto.ui.look.LookNews
import org.beachsync.proto.ui.look.LookReact
import org.beachsync.proto.ui.look.LookSet
import org.beachsync.proto.ui.look.LookSetList
import org.beachsync.proto.ui.look.NewLook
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.beachsync.proto.ui.BenchActions
import org.beachsync.proto.ui.BenchState
import org.beachsync.proto.ui.CalibrationPage
import org.beachsync.proto.ui.EarcupPage
import org.beachsync.proto.ui.SpeakerTestPage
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

    /**
     * The station changed its key (docs/station-keys.md): the listener's station becomes the new one, with the same sets. Never while music plays, since
     * a switch restarts the engine and the library; the engine tells again until it's done.
     */
    private val successor: (String, String, Boolean) -> Unit = { from, to, foretold ->
        runOnUiThread {
            if (!isDestroyed && state.stationKey.trim().lowercase() == from) when {
                // An old code, found out only now: the person decides (hand-off 95 §4).
                org.beachsync.proto.ui.TestFeatures.on && org.beachsync.proto.ui.JoinFlow.code?.key == from -> org.beachsync.proto.ui.JoinFlow.movedTo = to
                session == null -> followStation(org.beachsync.proto.ui.NameChange(from, to, foretold))
                org.beachsync.proto.ui.TestFeatures.on && !org.beachsync.proto.ui.HomeCards.changing -> org.beachsync.proto.ui.HomeCards.waiting = org.beachsync.proto.ui.NameChange(from, to, foretold)
            }
        }
    }
    private fun followStation(c: org.beachsync.proto.ui.NameChange) {
        state.stationKey = c.to; save(); applyStation(record = false)
        StationHistory.renamed(this, c.from, c.to, prefs.getString("relay", ""))   // the old name stays with the new one
        org.beachsync.proto.ui.HomeCards.follow(this, c)
    }
    override fun changeOver() {
        val c = org.beachsync.proto.ui.HomeCards.waiting ?: return
        org.beachsync.proto.ui.HomeCards.changing = true
        if (session != null) { stopRun(); state.session = null }   // follows the change, as any stop does
        if (state.stationKey.trim().lowercase() == c.from) followStation(c)
        listenNow()   // from the sets on the phone: they're the same
        window.decorView.postDelayed({ org.beachsync.proto.ui.HomeCards.changing = false }, 60_000)
    }
    private val runStopped: () -> Unit = {
        state.session = null
        runOnUiThread {
            startIdle()
            // The station's new name waited for the music to stop.
            org.beachsync.proto.ui.HomeCards.waiting?.takeIf { it.from == state.stationKey.trim().lowercase() }?.let(::followStation)
        }
    }
    private var idle: IdleClock? = null
    private var onScreen by mutableStateOf(false)
    private var listenLag: Double? = null
    private var listenFromLibrary = false
    private var earcupOutput: AudioOutput? = null
    private var earcupRuns = 3
    /** The speaker test waiting for the mic permission: leading or joining. */
    private var speakersLead: Boolean? = null
    /** Pass it on (hand-off 53): a brocast://pass link, from the camera app or the in-app scan. */
    private var incomingPass by mutableStateOf<org.beachsync.proto.ui.PassLink?>(null)
    // Debug builds: `am start --es open visualiser [--es visQuery …]` opens the visualiser spike, also into a running app without
    // restarting it, so a run (the music) carries on. The count makes a repeat request reopen it.
    private var visRequest by mutableStateOf(0 to "")
    private fun takeVisRequest(i: Intent?) { if (BuildConfig.DEBUG && i?.getStringExtra("open") == "visualiser") visRequest = visRequest.first + 1 to (i.getStringExtra("visQuery") ?: "") }

    /** Music files another app shared with Brocast (hand-off 72): they join the listener's own station. The count opens its screen. */
    private var sharedFiles by mutableStateOf(0)
    private fun takeShared(i: Intent?) {
        if (i?.component?.className != "org.beachsync.proto.ShareToStation") return
        val uris = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> androidx.core.content.IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }.filter { it.scheme == "content" }   // never a file of our own that another app names by its path
        if (uris.isEmpty()) return
        OwnStation.add(applicationContext, uris)
        sharedFiles++
    }

    /** A station's code from the camera app, a message or a web page (hand-off 91 §1). Any app can send one, so it only opens a page that asks. */
    private var incomingStation by mutableStateOf<org.beachsync.proto.ui.StationCode?>(null)

    override fun joinStation(code: org.beachsync.proto.ui.StationCode) {
        val here = state.stationKey.trim().lowercase() == code.key
        // A code without a relay doesn't keep the last station's: that would tell its relay about this one, and pass it on in this station's own code.
        val flow = org.beachsync.proto.ui.JoinFlow
        if (!here && flow.before == null) flow.before = state.stationKey to (prefs.getString("relay", "") ?: "")
        if (!here || code.relay != null) prefs.edit().putString("relay", code.relay ?: "").apply()
        if (here) return
        state.stationKey = code.key
        save()
        applyStation()
    }

    override fun unjoinStation(evenToNone: Boolean): Boolean {
        val (key, relay) = org.beachsync.proto.ui.JoinFlow.before ?: return false
        org.beachsync.proto.ui.JoinFlow.before = null
        if (key.isBlank() && session == null && !evenToNone) return false   // no station before, and nothing playing: the new one may as well stay
        prefs.edit().putString("relay", relay).apply()
        state.stationKey = key
        save()
        applyStation()
        return true
    }

    /** What only a test command may set (es station, es relay): null unless adb started the app, through .AdbStart. */
    private fun adbExtra(i: Intent?, name: String): String? = i?.getStringExtra(name)?.takeIf { i.component?.className == "org.beachsync.proto.AdbStart" }

    /** A station's code from outside, in a link or an extra. */
    private fun takeStation(i: Intent?) {
        (org.beachsync.proto.ui.StationCode.parse(i?.dataString) ?: i?.takeIf { adbExtra(it, "station") == null }?.getStringExtra("station")?.let { org.beachsync.proto.ui.StationCode.parse(it) })
            ?.let { incomingStation = it }
    }

    override fun listenNow() {
        // The run that's playing holds a minute of the station before, so the new one gets a run of its own.
        if (session != null) { stopRun(); state.session = null }
        state.stream = true
        readyToListen(true)
        save()
        begin(state.satellites && hasLocation())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
        takeStation(intent)
        org.beachsync.proto.ui.PassLink.parse(intent.dataString)?.let { incomingPass = it }
        takeVisRequest(intent)
        takeTestFeatures(intent)
        // A new station into a running app (am start -n org.beachsync.proto/.AdbStart --es station <key>, or "-" for the server), as at a cold start (BL-174).
        adbExtra(intent, "station")?.let { state.stationKey = if (it == "-") "" else it; save(); applyStation() }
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
        if (!onScreen || idle != null || session != null) return
        val c = IdleClock(applicationContext, state.policy)
        c.start(state.satellites && hasLocation())
        idle = c
        state.idleGps = c.gps
    }

    private fun stopIdle() {
        idle?.stop(); idle = null; state.idleGps = null
    }

    override fun onStart() {
        super.onStart(); onScreen = true; TestRun.visible = true; if (!TestRun.clockCleared) HoldStore.restore(this); startIdle()
        noticesNow()
        if (leftPlaying && session != null) org.beachsync.proto.ui.HomeCards.returned = true
        leftPlaying = false
        if (wantSatellites && hasLocation()) satellitesAllowed()   // allowed in Android's settings
        wantSatellites = false
    }
    private var leftPlaying = false

    override fun onStop() { onScreen = false; endSpeakers(); leftAt = SystemClock.uptimeMillis(); TestRun.visible = false; leftPlaying = session != null && !TestRun.running && !isChangingConfigurations; if (!TestRun.clockCleared) HoldStore.save(this); if (session == null) stopIdle(); super.onStop() }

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
        WarmJob.sync(this)   // background location may have been given meanwhile (system settings, pm grant): schedule then, not at the next start
        PearsEngine.ensure("resume")   // BL-174: rejoin the last station if its engine died while the app was away
        if (leftForFilesAccess) {
            leftForFilesAccess = false
            finishMusicChoice()
            if (SharedLibrary.permitted() && !SharedLibrary.following(this)) android.widget.Toast.makeText(this, "Restart Brocast to keep your music in Music/Brocast", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private val askForMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val lead = speakersLead; speakersLead = null
        if (granted) { if (lead != null) startSpeakers(lead, speakersPhones) else earcupOutput?.let { beginEarcup(it) } }
    }

    private val askForStart = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (state.satellites && !hasLocation()) satellitesOff()
        begin(state.satellites)
    }

    private val askForSwitch = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        state.approximate = result[Manifest.permission.ACCESS_FINE_LOCATION] != true && result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) satellitesAllowed()
        else {
            satellitesOff()
            refused(KEY_NO_LOCATION)
            if (org.beachsync.proto.ui.TestFeatures.on) {
                org.beachsync.proto.ui.HomeCards.notNow(this, HomeCard.SATELLITES)
                state.approximateNotice = state.approximate && org.beachsync.proto.ui.JoinFlow.code == null   // Joining's own row says it
            }
        }
    }
    private fun satellitesAllowed() {
        state.approximate = false; state.approximateNotice = false; wantSatellites = false
        state.satellites = true
        prefs.edit().putBoolean(KEY_SATELLITES, true).apply()
        satellitesInRun(true)
        if (org.beachsync.proto.ui.TestFeatures.on) org.beachsync.proto.ui.HomeCards.satellitesGiven()
    }
    private var wantSatellites = false   // Android's settings were opened for it

    /** Android stops showing its question after two refusals: from then on only its settings can allow it. */
    private fun refused(key: String) = prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
    private fun stoppedAsking(key: String, permission: String) = prefs.getInt(key, 0) >= 2 && !shouldShowRequestPermissionRationale(permission)

    override fun allowSatellites() {
        state.satelliteSheet = false
        when {
            hasLocation() -> satellitesAllowed()
            state.approximate || stoppedAsking(KEY_NO_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION) -> { wantSatellites = true; org.beachsync.proto.ui.openAppSettings(this) }
            else -> { org.beachsync.proto.ui.JoinFlow.question(); askForSwitch.launch(locationPermissions) }
        }
    }

    private val askForNotices = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        noticesNow()
        if (granted) { org.beachsync.proto.ui.HomeCards.done(this, HomeCard.KEPT_PLAYING); if (session != null) SessionService.run(this, state.satellites && hasLocation()) }   // posts it again, seen this time
        else { refused(KEY_NO_NOTICES); org.beachsync.proto.ui.HomeCards.notNow(this, HomeCard.KEPT_PLAYING) }
    }
    override fun askNotices() {
        if (Build.VERSION.SDK_INT >= 33 && !stoppedAsking(KEY_NO_NOTICES, Manifest.permission.POST_NOTIFICATIONS) && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            askForNotices.launch(Manifest.permission.POST_NOTIFICATIONS)
        else runCatching { startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)) }
    }
    private fun noticesNow() { org.beachsync.proto.ui.HomeCards.notices = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled() }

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
        org.beachsync.proto.Party.setUp(applicationContext, ::partyCard)
        registerReceiver(screenOff, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        onRunStopped = runStopped
        PearsEngine.onSuccessor = successor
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
        if (!testScript || adbExtra(intent, "engine") != null) applyStation()   // sync_proof.py --engine: borrowed time needs neighbours
        window.decorView.post(newsTicker)
        state.eventLog = eventLog
        org.beachsync.proto.ui.PassLink.parse(intent?.dataString)?.let { incomingPass = it }
        org.beachsync.proto.ui.TestFeatures.load(this)   // before the first page: which page a station's code opens depends on it
        if (savedInstanceState == null) { takeShared(intent); takeStation(intent) }
        org.beachsync.proto.ui.SharedStates.ready()
        StationNames.load(this)
        NewLook.load(this)   // before the first page, so the old Home never shows for a moment
        if (org.beachsync.proto.ui.TestFeatures.on) StopNews.atStart(this)
        setContent {
            val fromTestScript = intent?.hasExtra("tickPattern") == true || intent?.hasExtra("soloSlot") == true
            val home = if (fromTestScript) Page.BENCH else Page.NOW
            var page by remember { mutableStateOf(home) }
            // The new look's way back (h99, h100): each page it opened, and from where. A page opened any other way goes back as it always did.
            val trail = remember { ArrayList<Pair<Page, Page>>() }
            val go = { to: Page -> trail.add(to to page); page = to }
            val upOr = { usual: Page -> if (trail.lastOrNull()?.first == page) trail.removeAt(trail.lastIndex).second else usual }
            LaunchedEffect(page) { if (page == home) { trail.clear(); org.beachsync.proto.ui.look.LookSettingsAt.close() } }
            var setId by remember { mutableStateOf("") }
            var benchFromSettings by remember { mutableStateOf(false) }   // Developer options opened the bench, so Back returns to Settings
            var from by remember { mutableStateOf(home) }   // where the event log and nudge screens go back to
            var logLane by remember { mutableStateOf<Lane?>(null) }
            var artistFrom by remember { mutableStateOf(home) }
            var speakersFrom by remember { mutableStateOf(Page.CALIBRATION) }   // the speaker test goes back to Calibration or the party
            var partySize by remember { mutableIntStateOf(2) }
            org.beachsync.proto.ui.StationColour.Driver(state.library)
            var passGive by remember { mutableStateOf<String?>(null) }
            var passFrom by remember { mutableStateOf(Page.KEPT) }   // Pass it on goes back to Kept or the Set list
            var keptFrom by remember { mutableStateOf(home) }       // Kept goes back to Now playing, Settings or the Set list
            var whereId by remember { mutableStateOf("") }               // Where it came from: which set, and where Back goes
            var whereFrom by remember { mutableStateOf(home) }
            var identityAt by remember { mutableStateOf(org.beachsync.proto.ui.IdentityAt.NAME) }   // which page of it Settings › You opens
            LaunchedEffect(sharedFiles) { if (sharedFiles > 0) page = Page.OWN }
            LaunchedEffect(incomingPass) { if (incomingPass != null) page = Page.PASS_RECEIVE }
            var testFrom by remember { mutableStateOf(Page.SETTINGS) }
            LaunchedEffect(page) { if (page != Page.TEST) TestRun.leave() }   // a test never runs on behind another page
            LaunchedEffect(page) { if (page != Page.JOIN) org.beachsync.proto.ui.JoinFlow.close() }   // left for another page, by a link or a share
            val joining = { c: org.beachsync.proto.ui.StationCode ->
                org.beachsync.proto.ui.JoinFlow.open(c, state.stationKey.trim().lowercase() == c.key)
                org.beachsync.proto.ui.JoinFlow.movedTo = StationHistory.nowOf(this, c.key)?.key   // an old code, from before a change this phone followed
                page = Page.JOIN
            }
            LaunchedEffect(incomingStation) {
                val c = incomingStation ?: return@LaunchedEffect
                if (org.beachsync.proto.ui.TestFeatures.on) { incomingStation = null; joining(c) } else page = Page.FIND
            }
            // Let the screen sleep (hand-off 91 §7), but for the pages where the phone is watched and not touched, and runs a script started. Only while
            // the features under test are on: with the screen off Android may slow the network and the satellites, and that isn't measured yet.
            val awake = !org.beachsync.proto.ui.TestFeatures.on || SCRIPT_EXTRAS.any { intent?.hasExtra(it) == true } || page in AWAKE
            LaunchedEffect(awake, page) { if (awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            LaunchedEffect(Unit) { takeVisRequest(intent); org.beachsync.proto.ui.TestFeatures.load(this@MainActivity); org.beachsync.proto.Identity.load(this@MainActivity) }
            LaunchedEffect(visRequest) { if (visRequest.first > 0) page = Page.VIS }
            var artistItem by remember { mutableStateOf<String?>(null) }
            var cardSetup by remember { mutableStateOf<org.beachsync.proto.ui.TestCardSetup?>(null) }
            var momentsFrom by remember { mutableStateOf(Page.SETTINGS) }
            var visFromSeam by remember { mutableStateOf(false) }   // the visualiser was entered from the Live Seam, so it folds back into Now playing
            val leaveVisual = { if (visFromSeam) { visFromSeam = false; org.beachsync.proto.ui.SeamPortal.returning = true; page = home } else page = upOr(Page.BENCH) }
            BackHandler(page == Page.VIS) { leaveVisual() }
            BackHandler(page != home && page != Page.VIS && page != Page.JOIN) {
                incomingStation = null
                if (page == Page.EARCUP) cancelEarcup()
                if (page == Page.SPEAKERS) endSpeakers()
                val usual = when (page) { Page.LOG, Page.NUDGE -> from; Page.SPEAKERS -> speakersFrom; Page.EARCUP, Page.PLACING -> Page.CALIBRATION; Page.ADVANCED, Page.DATALOG -> Page.DATA; Page.SYNC_LINE -> Page.SYNC; Page.DATA, Page.IDENTITY, Page.CARD_SETUP, Page.NEWS, Page.FLOOD, Page.SYNC, Page.BEAT -> Page.SETTINGS; Page.BASS -> Page.SOUND; Page.OWN -> Page.FIND; Page.TEST -> testFrom; Page.CARD -> Page.CARD_SETUP; Page.PASS_GIVE -> passFrom; Page.KEPT -> keptFrom; Page.WHERE -> whereFrom; Page.WHERE_PICK, Page.BASS_EQ -> Page.SETTINGS; Page.VIS -> Page.BENCH; Page.MOMENTS -> momentsFrom; Page.BENCH -> if (benchFromSettings) Page.SETTINGS else home; Page.ARTIST -> artistFrom.also { artistFrom = home }; else -> home }
                page = upOr(usual)
            }
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(3000); if (org.beachsync.proto.ui.TestFeatures.on) StopNews.look(applicationContext); kotlinx.coroutines.delay(20_000); Logs.tidy(applicationContext, org.beachsync.proto.ui.TestFeatures.on) }   // after the first seconds, which are busy
            // Where the new look's lines and words lead; built once, and it only sets the page.
            val look = remember {
                LookNav(
                    log = { logLane = null; from = page; go(Page.LOG) }, nudge = { from = page; go(Page.NUDGE) }, bench = { benchFromSettings = false; page = Page.BENCH }, settings = { go(Page.SETTINGS) }, signals = { go(Page.SIGNALS) },
                    calibration = { go(Page.CALIBRATION) }, satellites = { go(Page.SATELLITES) }, stereo = { go(Page.STEREO) }, aSet = { id -> setId = id; go(Page.A_SET) }, swarm = { go(Page.SWARM) }, ahead = { go(Page.BUFFER) },
                    kept = { keptFrom = page; go(Page.KEPT) }, whereFrom = { id -> whereId = id; whereFrom = page; go(Page.WHERE) }, wherePick = { go(Page.WHERE_PICK) }, party = { go(Page.PARTY) }, find = { go(Page.FIND) },
                    visuals = { visFromSeam = false; go(Page.VIS) }, visualsFromHome = { visFromSeam = true; page = Page.VIS }, setList = { go(Page.SET_LIST) }, react = { go(Page.REACT) }, everything = { go(Page.EVERYTHING) },
                    news = { go(Page.NEWS) }, beat = { go(Page.BEAT) }, sync = { go(Page.SYNC) }, ownStation = { go(Page.OWN) }, moments = { momentsFrom = page; go(Page.MOMENTS) }, sound = { go(Page.SOUND) },
                )
            }
            val stop = StopNews.open
            if (stop != null) { if (NewLook.on) org.beachsync.proto.ui.look.LookStopped(stop) { StopNews.open = null } else org.beachsync.proto.ui.StopPage(stop) { StopNews.open = null } }
            else when (page) {
                // Hand-off 84: the new Home by default; Settings › Screen › New home screen off brings back the previous one.
                // Nothing to show yet: no station and no music on the phone (hand-off 91 §3).
                Page.NOW -> if (org.beachsync.proto.ui.TestFeatures.on && org.beachsync.proto.ui.NtpServersNav.open) (if (NewLook.on) org.beachsync.proto.ui.look.LookInternetTime(state) { org.beachsync.proto.ui.NtpServersNav.open = false } else org.beachsync.proto.ui.InternetTimePage { org.beachsync.proto.ui.NtpServersNav.open = false })   // All places, from its tile
                    else if (org.beachsync.proto.ui.TestFeatures.on && state.stationKey.isBlank() && state.session == null && (state.library?.totalSets ?: 0) == 0) org.beachsync.proto.ui.WelcomeScreen(joining, { incomingPass = it }) { page = Page.SETTINGS }
                    else if (NewLook.on && home == Page.NOW) LookHome(state, this, look)
                    else if (org.beachsync.proto.ui.ScreenPrefs.newHome) org.beachsync.proto.ui.HomeV2(state, this, { logLane = null; from = Page.NOW; page = Page.LOG }, { from = Page.NOW; page = Page.NUDGE }, { benchFromSettings = false; page = Page.BENCH }, { page = Page.SETTINGS }, { page = Page.SIGNALS }, { page = Page.CALIBRATION }, { page = Page.SATELLITES }, { page = Page.STEREO }, { page = Page.ARTIST }, { page = Page.SWARM }, { page = Page.BUFFER }, { keptFrom = Page.NOW; page = Page.KEPT }, { id -> whereId = id; whereFrom = Page.NOW; page = Page.WHERE }, openParty = { page = Page.PARTY }, openFind = { page = Page.FIND }, openVisual = { visFromSeam = true; page = Page.VIS }, look = look) { page = Page.SET_LIST }
                    else NowPlaying(state, this, { logLane = null; from = Page.NOW; page = Page.LOG }, { from = Page.NOW; page = Page.NUDGE }, { benchFromSettings = false; page = Page.BENCH }, { page = Page.SETTINGS }, { page = Page.SIGNALS }, { page = Page.CALIBRATION }, { page = Page.SATELLITES }, { page = Page.STEREO }, { page = Page.ARTIST }, { page = Page.SWARM }, { page = Page.BUFFER }, { keptFrom = Page.NOW; page = Page.KEPT }, { id -> whereId = id; whereFrom = Page.NOW; page = Page.WHERE }, openFind = { page = Page.FIND }, openVisual = { visFromSeam = true; page = Page.VIS }) { page = Page.SET_LIST }
                Page.KEPT -> {
                    val scan = { org.beachsync.proto.ui.scanPassCode(this) { link -> if (link != null) incomingPass = link else android.widget.Toast.makeText(this, "That isn't a Brocast code", android.widget.Toast.LENGTH_SHORT).show() } }
                    if (NewLook.on) org.beachsync.proto.ui.look.LookKept(state, look, scan) { page = upOr(keptFrom) }
                    else KeptScreen(state, { page = upOr(keptFrom) }, { id -> artistFrom = Page.KEPT; artistItem = id; page = Page.ARTIST }, { id -> passGive = id; passFrom = Page.KEPT; page = Page.PASS_GIVE }, scan)
                }
                Page.EVERYTHING -> LookEverything(state, this, look) { page = upOr(home) }
                Page.REACT -> LookReact(state) { page = upOr(home) }
                Page.A_SET -> LookSet(state, this, setId, look, { id -> passGive = id; passFrom = Page.A_SET; page = Page.PASS_GIVE }, { id -> artistFrom = Page.A_SET; artistItem = id; page = Page.ARTIST }) { page = upOr(home) }
                Page.PASS_GIVE -> passGive?.let { if (NewLook.on) org.beachsync.proto.ui.look.LookPassGive(state.library, it, state.stationKey.trim().lowercase()) { page = upOr(passFrom) } else org.beachsync.proto.ui.PassGiveScreen(state.library, it, state.stationKey.trim().lowercase()) { page = upOr(passFrom) } }
                Page.SET_LIST -> if (NewLook.on) LookSetList(state, this, look) { page = upOr(home) } else org.beachsync.proto.ui.SetListScreen(state, { page = upOr(home) }, { keptFrom = Page.SET_LIST; page = Page.KEPT }, { id -> whereId = id; whereFrom = Page.SET_LIST; page = Page.WHERE }, { id -> passGive = id; passFrom = Page.SET_LIST; page = Page.PASS_GIVE }, { visFromSeam = false; page = Page.VIS })
                Page.PASS_RECEIVE -> incomingPass?.let { link -> if (NewLook.on) org.beachsync.proto.ui.look.LookPassReceive(state.library, link, state.stationKey.trim().lowercase(), { st -> state.stationKey = st; save(); applyStation() }) { incomingPass = null; page = home } else org.beachsync.proto.ui.PassReceiveScreen(state.library, link, state.stationKey.trim().lowercase(), { st -> state.stationKey = st; save(); applyStation() }) { incomingPass = null; page = home } }
                Page.SOUND -> org.beachsync.proto.ui.look.LookSound(state, this, look, { go(Page.BASS) }, { go(Page.PLACING) }) { page = upOr(home) }
                Page.BASS -> org.beachsync.proto.ui.look.LookBassSpeaker(state, this, { go(Page.BASS_EQ) }) { page = upOr(Page.SOUND) }
                Page.CALIBRATION -> if (NewLook.on) org.beachsync.proto.ui.look.LookCalibration(state, this, { page = upOr(home) }, { resetEarcup(); page = Page.EARCUP }, { partySize = 2; speakersFrom = Page.CALIBRATION; page = Page.SPEAKERS }, { go(Page.PLACING) }) { go(Page.SYNC) }
                    else CalibrationPage(state, this, { page = upOr(home) }, { resetEarcup(); page = Page.EARCUP }, { partySize = 2; speakersFrom = Page.CALIBRATION; page = Page.SPEAKERS }, { page = Page.PLACING })
                Page.PLACING -> if (NewLook.on) org.beachsync.proto.ui.look.LookPlacing(state, this) { page = upOr(Page.CALIBRATION) } else org.beachsync.proto.ui.PlacingPage(state, this) { page = Page.CALIBRATION }
                Page.SPEAKERS -> if (NewLook.on) org.beachsync.proto.ui.look.LookSpeakers(state, this, partySize, { endSpeakers(); page = Page.PARTY }) { endSpeakers(); page = speakersFrom }
                    else SpeakerTestPage(state, this, partySize, { endSpeakers(); page = Page.PARTY }) { endSpeakers(); page = speakersFrom }
                Page.PARTY -> if (NewLook.on) org.beachsync.proto.ui.look.LookParty(state, { page = upOr(home) }, { n -> partySize = n; speakersFrom = Page.PARTY; page = Page.SPEAKERS }) { org.beachsync.proto.ui.HomeCards.sheet = org.beachsync.proto.ui.HomeSheet.BRING }
                    else org.beachsync.proto.ui.PartyPage(state, this, { page = upOr(home) }) { n -> partySize = n; speakersFrom = Page.PARTY; page = Page.SPEAKERS }
                Page.EARCUP -> if (NewLook.on) org.beachsync.proto.ui.look.LookEarcup(state, this) { page = Page.CALIBRATION } else EarcupPage(state, this) { page = Page.CALIBRATION }
                Page.SIGNALS -> if (NewLook.on) org.beachsync.proto.ui.look.LookTimeSignals(state, this, { go(Page.SATELLITES) }) { page = upOr(home) } else TimeSignalsScreen(state, this, { go(Page.SATELLITES) }) { page = upOr(home) }
                Page.SYNC -> if (NewLook.on) org.beachsync.proto.ui.look.LookSync(state, this, 0, { page = upOr(Page.SETTINGS) }, { page = Page.SYNC_LINE }) { page = Page.CARD_SETUP } else SyncScope(state, this, { page = upOr(Page.SETTINGS) }, { page = Page.SYNC_LINE }) { page = Page.CARD_SETUP }
                Page.SYNC_LINE -> SyncLineScreen(state, NewLook.on) { page = Page.SYNC }
                Page.BEAT -> if (NewLook.on) org.beachsync.proto.ui.look.LookSync(state, this, 1, { page = upOr(Page.SETTINGS) }, { page = Page.SYNC_LINE }) { page = Page.CARD_SETUP } else BeatSyncScope(state) { page = upOr(Page.SETTINGS) }
                Page.STEREO -> if (NewLook.on) org.beachsync.proto.ui.look.LookPlays(state, this, { go(Page.BASS) }) { page = upOr(home) } else StereoScreen(state, this, openBassEq = { page = Page.BASS_EQ }) { page = upOr(home) }
                Page.FLOOD -> if (NewLook.on) org.beachsync.proto.ui.look.LookColours { page = Page.SETTINGS } else org.beachsync.proto.ui.FloodPage(state) { page = Page.SETTINGS }
                Page.BASS_EQ -> if (NewLook.on) org.beachsync.proto.ui.look.LookEqualiser(state, this) { page = upOr(Page.SETTINGS) } else org.beachsync.proto.ui.BassEqScreen(state, this) { page = Page.SETTINGS }
                Page.ARTIST -> ArtistPhotoScreen(state, if (artistFrom == home) null else artistItem) { page = artistFrom; artistFrom = home }
                Page.SWARM -> if (NewLook.on) org.beachsync.proto.ui.look.LookSwarm({ go(Page.WHERE_PICK) }) { page = upOr(home) } else SwarmScreen { page = upOr(home) }
                Page.WHERE -> if (NewLook.on) org.beachsync.proto.ui.look.LookWhere(state.library, whereId, { go(Page.SWARM) }, { go(Page.WHERE_PICK) }) { page = upOr(whereFrom) } else org.beachsync.proto.ui.WhereFromScreen(state.library, whereId, { page = upOr(whereFrom) }) { page = Page.SWARM }
                Page.WHERE_PICK -> if (NewLook.on) org.beachsync.proto.ui.look.LookWherePick(state.library, { page = upOr(Page.SETTINGS) }) { id -> whereId = id; whereFrom = Page.WHERE_PICK; go(Page.WHERE) } else org.beachsync.proto.ui.WhereFromPickScreen(state.library, { page = upOr(Page.SETTINGS) }) { id -> whereId = id; whereFrom = Page.WHERE_PICK; page = Page.WHERE }
                Page.BUFFER -> if (NewLook.on) LookAhead(state, this, look) { page = upOr(home) } else BufferScreen(state, { page = upOr(home) }) { page = Page.SWARM }
                Page.SATELLITES -> if (NewLook.on) org.beachsync.proto.ui.look.LookSatellites(state, this, { page = upOr(home) }) { go(Page.SIGNALS) } else SatellitesScreen(state, this, { page = upOr(home) }, { go(Page.SIGNALS) })
                Page.SETTINGS -> if (NewLook.on) org.beachsync.proto.ui.look.LookSettings(state, this, look, org.beachsync.proto.ui.look.SettingsDoors(
                    home = { page = home }, data = { page = Page.DATA }, identity = { at -> identityAt = at; page = Page.IDENTITY }, card = { page = Page.CARD_SETUP }, tests = { testFrom = Page.SETTINGS; org.beachsync.proto.ui.TestPages.open(); page = Page.TEST },
                    saved = { testFrom = Page.SETTINGS; org.beachsync.proto.ui.TestPages.openSaved(); page = Page.TEST }, colours = { page = Page.FLOOD }, equaliser = { page = Page.BASS_EQ }, bench = { benchFromSettings = true; page = Page.BENCH },
                )) { page = upOr(home) } else SettingsPage(state, this, { page = upOr(home) }, { go(Page.CALIBRATION) }, { go(Page.SATELLITES) }, { go(Page.SYNC) }, { go(Page.BEAT) }, { go(Page.STEREO) }, { page = Page.DATA }, { at -> identityAt = at; page = Page.IDENTITY }, { keptFrom = Page.SETTINGS; page = Page.KEPT }, { page = Page.WHERE_PICK }, { page = Page.CARD_SETUP }, openOwn = { go(Page.OWN) }, openRealign = { from = Page.SETTINGS; page = Page.NUDGE }, openDeveloper = { benchFromSettings = true; page = Page.BENCH }, openBassEq = { page = Page.BASS_EQ }, openMoments = { momentsFrom = Page.SETTINGS; page = Page.MOMENTS }, openTests = { testFrom = Page.SETTINGS; org.beachsync.proto.ui.TestPages.open(); page = Page.TEST }, openFlood = { page = Page.FLOOD }) { page = Page.NEWS }
                Page.CARD_SETUP -> if (NewLook.on) org.beachsync.proto.ui.look.LookCameraCard(state, { page = Page.SETTINGS }) { cardSetup = it; page = Page.CARD } else TestCardSetupScreen(state, this, { page = Page.SETTINGS }) { cardSetup = it; page = Page.CARD }
                Page.CARD -> cardSetup?.let { TestCardScreen(state, this, it) { page = Page.CARD_SETUP } }
                Page.NEWS -> if (NewLook.on) LookNews(state.library) { page = upOr(Page.SETTINGS) } else NewsSettingsScreen(state.library) { page = upOr(Page.SETTINGS) }
                Page.IDENTITY -> androidx.compose.runtime.key(identityAt) { IdentityWizard(identityAt, state.session != null, state, this@MainActivity) { page = Page.SETTINGS } }
                Page.DATA -> if (NewLook.on) org.beachsync.proto.ui.look.LookData({ go(Page.SWARM) }) { page = Page.SETTINGS } else DataSharingScreen({ page = Page.SETTINGS }, { page = Page.DATALOG }, { page = Page.ADVANCED })
                Page.ADVANCED -> DataSharingAdvancedScreen { page = Page.DATA }
                Page.DATALOG -> DataLogScreen { page = Page.DATA }
                Page.BENCH -> TestBench(state, this, { logLane = it; from = Page.BENCH; page = Page.LOG }, { from = Page.BENCH; page = Page.NUDGE }, { testFrom = Page.BENCH; org.beachsync.proto.ui.TestPages.open(); page = Page.TEST }) { page = Page.VIS }
                Page.TEST -> if (NewLook.on) org.beachsync.proto.ui.look.LookRunATest(state, this, { logLane = null; from = Page.TEST; page = Page.LOG }) { page = testFrom } else org.beachsync.proto.ui.RunATestScreen(state, this, { logLane = null; from = Page.TEST; page = Page.LOG }) { page = testFrom }
                Page.FIND -> if (NewLook.on) org.beachsync.proto.ui.look.LookFind(state, this, { key -> incomingStation = null; state.stationKey = key; save(); applyStation(); page = home }, { link -> incomingPass = link }, { page = Page.OWN }, incomingStation, joining) { incomingStation = null; page = home }
                    else org.beachsync.proto.ui.FindStationScreen(state, state.stationKey.trim().lowercase(), { key -> incomingStation = null; state.stationKey = key; save(); applyStation(); page = home }, { link -> incomingPass = link }, { page = Page.OWN }, incomingStation, if (org.beachsync.proto.ui.TestFeatures.on) joining else null) { incomingStation = null; page = home }
                Page.JOIN -> org.beachsync.proto.ui.JoiningScreen(state, this, { page = Page.FIND }) { if (page == Page.JOIN) page = home }
                Page.OWN -> org.beachsync.proto.ui.OwnStationScreen({ key -> if (state.stationKey.trim().lowercase() != key) { state.stationKey = key; save(); applyStation() } }, { page = upOr(Page.SETTINGS) }) { page = upOr(Page.FIND) }
                Page.VIS -> androidx.compose.runtime.key(visRequest) { org.beachsync.proto.ui.VisualiserScreen(state, visRequest.second, visFromSeam, { momentsFrom = Page.VIS; page = Page.MOMENTS }) { leaveVisual() } }
                Page.MOMENTS -> org.beachsync.proto.ui.MomentsScreen(state) { page = upOr(momentsFrom) }
                Page.LOG -> if (NewLook.on) org.beachsync.proto.ui.look.LookLog(state, logLane) { page = upOr(from) } else EventLogScreen(state, logLane) { page = upOr(from) }
                Page.NUDGE -> if (NewLook.on) org.beachsync.proto.ui.look.LookRealign(state, this) { page = upOr(from) } else StreamGapScreen(state, this) { page = upOr(from) }
            }
            if (state.musicFound) { BackHandler {}; org.beachsync.proto.ui.FoundMusicScreen(state.musicChoiceError, ::answerFoundMusic) }
            else if (state.musicChoiceOpen) {
                BackHandler { closeMusicChoice() }
                if (NewLook.on) org.beachsync.proto.ui.look.LookMusicPlace(state, ::chooseMusicPlace) { closeMusicChoice() } else org.beachsync.proto.ui.MusicChoiceScreen(state.musicChoice, state.musicChoiceError, state.musicFolderText, ::chooseMusicPlace) { closeMusicChoice() }
            }
            org.beachsync.proto.ui.QrScanHost()   // the in-app QR scanner, over whichever page asked for it
            org.beachsync.proto.ui.SyncNudgeOverlays(state, this)   // the Sync view's Keep-it toast and sheet, over whichever page it left for
            org.beachsync.proto.ui.HomeCardsDriver(state, page == Page.NOW && onScreen)
            org.beachsync.proto.ui.HomeCardSheets(state, this) { page = Page.CALIBRATION }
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

    /** The screen went off with Brocast playing on it: the page over the lock screen gets ready for when it's woken. Not in a test. */
    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            val seen = onScreen || SystemClock.uptimeMillis() - leftAt < 1500
            if (seen && session != null && !TestRun.running && org.beachsync.proto.ui.TestFeatures.on && org.beachsync.proto.ui.ScreenPrefs.lockPage && SCRIPT_EXTRAS.none { intent?.hasExtra(it) == true })
                runCatching { startActivity(LockedActivity.intent(this@MainActivity, true)) }.onFailure { android.util.Log.w("MainActivity", "lock page: $it") }
        }
    }
    private var leftAt = 0L

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenOff) }
        window.decorView.removeCallbacks(newsTicker)
        if (onRunStopped === runStopped) onRunStopped = null
        if (PearsEngine.onSuccessor === successor) PearsEngine.onSuccessor = null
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
        // The questions come later, each on its own card, when there's something to gain (hand-off 91 §5).
        if (org.beachsync.proto.ui.TestFeatures.on) { begin(state.satellites && hasLocation()); return }
        val ask = ArrayList<String>()
        if (state.satellites && !hasLocation()) ask.addAll(locationPermissions)
        // Saying no only hides the notice: the run still stays alive off screen.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ask.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ask.isEmpty()) begin(state.satellites) else askForStart.launch(ask.toTypedArray())
    }

    override fun startTest(kind: TestKind, folder: java.io.File): Session? {
        if (session != null || !onScreen || isDestroyed) return null
        if (kind.sound) readyToListen(true) else { stopIdle(); TestRun.clearClock(this) }
        begin(state.satellites && hasLocation(), kind, folder)
        return session
    }

    private fun begin(satellitesOn: Boolean, test: TestKind? = null, folder: java.io.File? = null) {
        val silent = test?.sound == false
        val fromLibrary = listenFromLibrary || (test == null && intent?.getBooleanExtra("library", false) == true)
        listenFromLibrary = false
        val settings = Settings(
            url = state.url.trim(),
            stream = !silent && (fromLibrary || (state.stream && intent?.hasExtra("tickPattern") != true)),   // a tick run never streams, whatever the bench was last set to
            policy = state.policy,
            pitchHz = state.pitch.toDoubleOrNull() ?: 2000.0,
            lagMs = listenLag ?: state.lag.toDoubleOrNull() ?: 0.0,
            channel = playedChannel(state.channel),   // headphones give each ear its own side; Woofer needs an external output
            nudgeMode = state.nudgeMode,
            nudgePeriodS = state.nudgePeriodS,
            // Only measure/quicktest.py sets this, for the launch it starts. It isn't saved, so a run from the screen never gets it.
            tickPattern = when (intent?.getStringExtra("tickPattern")) { "A" -> Renderer.PATTERN_A; "B" -> Renderer.PATTERN_B; else -> Renderer.PATTERN_OFF },
            // The same goes for these, from measure/musictest.py.
            soloSlot = if (test != null) 0 else intent?.getIntExtra("soloSlot", 0) ?: 0,
            soloCount = if (test != null) 0 else intent?.getIntExtra("soloCount", 0) ?: 0,
            library = fromLibrary,
            lagSource = if (listenLag != null) state.lagSource else "typed",
            lagPlusMinusMs = if (listenLag != null) output().let { savedCalibration(it) ?: tableCalibration(it) }.plusMinusMs else Double.NaN,
            woofer = state.woofer,
            folder = folder, silent = silent,
        )
        listenLag = null
        endSpeakers()   // music wins over a speaker test
        stopIdle()   // the run brings its own time sources; the fits they inherit carry on
        SessionService.test = test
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
        if (on && org.beachsync.proto.ui.TestFeatures.on) { if (hasLocation()) satellitesAllowed() else state.satelliteSheet = true; return }   // our own page first
        state.satellites = on
        prefs.edit().putBoolean(KEY_SATELLITES, on).apply()
        if (on && !hasLocation()) { org.beachsync.proto.ui.JoinFlow.question(); askForSwitch.launch(locationPermissions) } else satellitesInRun(on)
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

    override fun listen(clicks: Boolean) { readyToListen(!clicks); startOrStop() }

    private fun readyToListen(fromLibrary: Boolean) {
        listenFromLibrary = fromLibrary
        val out = output()
        val cal = savedCalibration(out) ?: tableCalibration(out)
        if (cal.source != CalSource.NONE) { listenLag = cal.lagMs; state.lagSource = if (cal.source == CalSource.BY_EAR) "adjusted by ear" else cal.source.name.lowercase() } else state.lagSource = "not measured"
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

    override fun savedCalibration(o: AudioOutput): Calibration? = readCalibration(KEY_CAL + o.key)
    override fun asideCalibration(o: AudioOutput): Calibration? = readCalibration(KEY_CAL_ASIDE + o.key)

    override fun useMeasured(o: AudioOutput, measured: Boolean) {
        val (from, to) = if (measured) KEY_CAL_ASIDE + o.key to KEY_CAL + o.key else KEY_CAL + o.key to KEY_CAL_ASIDE + o.key
        prefs.getString(from, null)?.let { prefs.edit().putString(to, it).remove(from).apply() }
    }

    private fun readCalibration(key: String): Calibration? {
        val p = prefs.getString(key, null)?.split("|") ?: return null
        val lag = p.getOrNull(0)?.toDoubleOrNull() ?: return null
        val source = p.getOrNull(3)?.let { n -> CalSource.entries.firstOrNull { it.name == n } } ?: CalSource.EARCUP
        return Calibration(lag, p.getOrNull(1)?.toDoubleOrNull() ?: 0.0, source, p.getOrNull(2)?.toLongOrNull() ?: 0L)
    }

    override fun saveCalibration(o: AudioOutput, c: Calibration) {
        prefs.edit().putString(KEY_CAL + o.key, "${c.lagMs}|${c.plusMinusMs}|${c.measuredUtcMs}|${c.source.name}").remove(KEY_CAL_ASIDE + o.key).apply()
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

    private var speakersPhones = 2

    override fun startSpeakers(lead: Boolean, phones: Int) {
        if (session != null || state.earcup != null || state.speakers != null) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { speakersLead = lead; speakersPhones = phones; askForMic.launch(Manifest.permission.RECORD_AUDIO); return }
        val mine = { currentOutput(this).let { savedCalibration(it) ?: tableCalibration(it) } }
        state.speakers = SpeakerTest(applicationContext, lead, phones, mine) { session != null }.also { it.start() }
    }

    /** What Party here says of this phone; nothing while Brocast is neither on screen nor playing. On the party's own thread. */
    private fun partyCard(): org.beachsync.proto.PartyCard? {
        val playing = session != null && !TestRun.running
        if (!onScreen && !playing) return null
        val out = currentOutput(this); val cal = savedCalibration(out) ?: tableCalibration(out)
        val kind = when (out.kind) { OutputKind.PHONE_SPEAKER -> org.beachsync.proto.PartyOut.SPEAKER; OutputKind.HEADPHONES -> org.beachsync.proto.PartyOut.HEADPHONES; OutputKind.PORTABLE_SPEAKER -> org.beachsync.proto.PartyOut.PORTABLE; OutputKind.CAR -> org.beachsync.proto.PartyOut.CAR }
        val clock = FlowTime.fit()?.errAt(SystemClock.elapsedRealtimeNanos())?.div(1e6) ?: Double.NaN
        return org.beachsync.proto.PartyCard(Build.MODEL, true, playing, kind, clock, if (cal.source == CalSource.NONE) Double.NaN else cal.plusMinusMs + kotlin.math.abs(if (kind == org.beachsync.proto.PartyOut.SPEAKER) session?.pathOffMs ?: 0.0 else 0.0), org.beachsync.proto.Party.test, org.beachsync.proto.PeerTime.serverPort)
    }

    override fun endSpeakers() {
        state.speakers?.cancel()
        state.speakers = null
    }

    private fun hasLocation() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun load() {
        takeTestFeatures(intent)
        resetBenchAfterReboot()
        state.url = prefs.getString(KEY_URL, "http://192.168.1.10:8080") ?: ""
        // A station's key fetches the library over the Pears mesh instead of from the server. adb: am start -n org.beachsync.proto/.AdbStart --es station <64 hex digits>, or "-" for the server.
        state.stationKey = adbExtra(intent, "station")?.let { if (it == "-") "" else it } ?: prefs.getString(KEY_STATION, "") ?: ""
        prefs.edit().putString(KEY_STATION, state.stationKey).apply()
        // A blind relay for peers that can't reach each other directly (client-isolated Wi-Fi; user, 15 Nov). adb, the same way: --es relay <64 hex digits>, or "-" for none.
        // Kept out of the source: the key locates the server that runs it.
        adbExtra(intent, "relay")?.let { prefs.edit().putString("relay", if (it == "-") "" else it.lowercase()).apply() }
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
    private fun applyStation(record: Boolean = true) {
        if (awaitingChoice) return   // the library starts once the music folder is chosen
        val key = state.stationKey.trim().lowercase()
        val privacy = !state.counted   // Be counted as a listener, a setting of its own since hand-off 36
        if (state.library != null && "$key/$privacy" == appliedStation) return
        appliedStation = "$key/$privacy"
        // Every station switch lands here (scan, link, Find, bench): note it in stations.txt (keeps the link's relay, if it had one).
        if (record && key.isNotEmpty()) StationHistory.record(this, key, prefs.getString("relay", ""))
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

    private enum class Page { NOW, PARTY, TEST, MOMENTS, BENCH, LOG, NUDGE, SETTINGS, SIGNALS, CALIBRATION, EARCUP, SPEAKERS, SOUND, BASS, SATELLITES, SYNC, SYNC_LINE, BEAT, STEREO, ARTIST, SWARM, BUFFER, DATA, ADVANCED, DATALOG, IDENTITY, KEPT, CARD_SETUP, CARD, NEWS, PASS_GIVE, PASS_RECEIVE, SET_LIST, WHERE, WHERE_PICK, VIS, FIND, JOIN, OWN, BASS_EQ, FLOOD, PLACING, EVERYTHING, REACT, A_SET }

    companion object {
        /** Where the screen stays on. The visualiser, the sync view and the beat view see to it themselves. */
        private val AWAKE = setOf(Page.PARTY, Page.JOIN, Page.VIS, Page.CALIBRATION, Page.EARCUP, Page.SPEAKERS, Page.PLACING, Page.CARD, Page.SYNC, Page.SYNC_LINE, Page.BEAT, Page.BENCH, Page.TEST)

        /** What the measure scripts start the app with: those runs keep the screen on. */
        private val SCRIPT_EXTRAS = listOf("tickPattern", "soloSlot", "library", "testFeatures", "abAssist", "abNetAid", "abFewSat", "open")

        /** Kept outside the activity, so a test run survives the screen being rebuilt. */
        var session: Session? = null

        /** The live screen, for [BassTestReceiver]; null when there is none. */
        var bassHook: MainActivity? = null

        /** The latest run's events, kept so they can still be read after Stop. */
        var eventLog: EventLog? = null

        /** Tells a live screen that the run stopped, including from the notification's Stop button. */
        private var onRunStopped: (() -> Unit)? = null

        /** The player's satellites button (SessionService) was pressed: kept, and shown on a live screen. */
        fun satellitesTurned(ctx: android.content.Context, on: Boolean) {
            ctx.getSharedPreferences("proto", MODE_PRIVATE).edit().putBoolean(KEY_SATELLITES, on).apply()
            bassHook?.state?.satellites = on
        }

        fun stopRun() {
            session?.stop()
            session = null
            onRunStopped?.invoke()
        }

        private const val KEY_BOOT_COUNT = "bootCountSeen"
        private const val KEY_NO_LOCATION = "refusedLocation"
        private const val KEY_NO_NOTICES = "refusedNotices"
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
        private const val KEY_CAL_ASIDE = "calAside."
        private const val KEY_LAUNCHED = "launched"
        private const val KEY_DOCS_NOTICE = "docsNoticeSeen"
        private const val KEY_BT_NAME_ASKED = "btNameAsked"
        private const val KEY_BT_NAME_REFUSED = "btNameRefused"
        private const val KEY_NUDGE_MANUAL = "nudgeManual"
        private const val KEY_NUDGE_PERIOD = "nudgePeriod"
    }
}
