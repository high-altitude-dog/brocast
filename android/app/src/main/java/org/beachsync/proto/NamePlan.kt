package org.beachsync.proto

/*
 * The names at the bottom right of every tile and screen (user, 31 Dec 2026), so that one can be pointed at in words: "Sync card V2". Plain Kotlin, tested in simtest; ui/NameTags.kt draws them.
 * To find what a name means, look it up here: [NameTag.by] is the function that draws it.
 */

/** The looks of Settings, Screen, Look, each with its code at the end of a name. */
enum class InLook(val code: String, val label: String) { COMPACT("C", "Compact"), V1("V1", "V1.0"), V2("V2", "V2.0"), V3("V3", "V3.0"), FULL("FS", "Full screen") }

private val C = setOf(InLook.COMPACT)
private val V1 = setOf(InLook.V1)
private val V2 = setOf(InLook.V2)
private val V3 = setOf(InLook.V3)
private val FS = setOf(InLook.FULL)
private val C_V2 = C + V2
private val V1_V2 = V1 + V2
private val V2_V3 = V2 + V3
/** The app's own pages, which every look but V3.0 shows. */
private val NOT_V3 = C + V1 + V2 + FS
private val ALL = NOT_V3 + V3

/**
 * One name for each drawing. [looks]: those it comes in by itself. Arrange can put a tile in another look too; its code stays that of the looks it was made for. [by]: the function that draws it.
 * Two drawings of the same thing may share their words, never their words and looks. The code says which look it is, so the words don't say it again (user: no "full screen FS").
 */
enum class NameTag(val text: String, val looks: Set<InLook>, val by: String) {
    // ---- Tiles: the player ----
    NOW_CARD("Now playing card", V2, "NowPlayingCompact"),
    ENTER_CARD("Enter the set card", V2, "EnterTheSet"),
    PLAYER_LINE("Player line", C_V2 + V3 + FS, "PlayLine"),   // Compact's own tile, and at the foot of every other look once the player has left the screen
    PLAYER_V3("Player", V3, "Player"),
    PLAYER_FULL("Player", FS, "JumboPlay"),
    PLAYER_FULL_V3("Photo player", V3, "JumboPlayer"),
    ENTER_FULL("Enter the set", FS, "JumboEnter"),
    LIVE_CARD("Live picture card", V2_V3, "LivePictureTile"),
    LIVE_FULL("Live picture", FS, "JumboLive"),

    // ---- Tiles: the beat ----
    BEAT_LINE("Beat line", C_V2, "BeatLine"),
    BEAT_SMALL("Beat small", C, "GlanceTile"),
    BEAT_CARD("Beat counter card", V1_V2, "BeatCounter"),
    BEAT_V3("Beat counter", V3, "BeatCounter"),
    BEAT_LINE_V3("Beat line", V3, "Line"),
    BEAT_FULL("Beat", FS, "JumboBeat"),
    FIREFLY_FULL("Firefly", FS, "JumboFirefly"),

    // ---- Tiles: the time ----
    CLOCK_LINE("Local time line", C_V2, "LocalTimeTile"),
    CLOCK_SMALL("Local time small", C, "LocalTimeTile"),
    CLOCK_CARD("Local time card", C_V2, "LocalTimeTile"),
    CLOCK_V3("Local time card", V3, "ClockCard"),
    CLOCK_LINE_V3("Local time line", V3, "Line"),
    CLOCK_DIGITS("Clock digits", FS, "ClockTile"),
    CLOCK_DIAL("Clock dial", FS, "ClockTile"),
    SOURCES_LINE("Time sources line", C_V2, "SourcesLine"),
    SOURCES_CARD("Time sources card", C_V2, "TimeSourcesTile"),
    SOURCES_V3("Time sources card", V3, "SourcesCard"),
    SOURCES_FULL("Time sources", FS, "JumboSources"),
    SKY_CARD("Satellites in 3D card", V2, "SkyTile"),
    SKY_FULL("Satellites in 3D", FS, "SkyTile"),
    PLACES_CARD("Internet time card", V2, "InternetTimeTile"),
    PLACES_FULL("Internet time", FS, "JumboPlaces"),
    ROUND_FULL("How the clock is set", FS, "JumboRound"),
    COURT_CARD("Who sets the time card", V2, "AdjudicationTile"),
    COURT_FULL("Who sets the time", FS, "JumboCourt"),
    HOLD_FULL("Hold time", FS, "JumboHold"),
    TEMP_FULL("Temperature", FS, "JumboTemp"),
    SUN_FULL("Sun", FS, "JumboSun"),
    MOON_FULL("Moon", FS, "JumboMoon"),
    TIDE_FULL("Tide", FS, "JumboTide"),
    HERE_FULL("Location", FS, "JumboHere"),
    BTC_FULL("BTC Map", FS, "JumboBtc"),
    SYNC_LINE("Sync line", C_V2, "SyncOneLine"),
    SYNC_SMALL("Sync small", C, "GlanceTile"),
    SYNC_CARD("Sync card", V1_V2, "SyncCard"),
    SYNC_V3("Sync block", V3, "SyncBlock"),
    SYNC_LINE_V3("Sync line", V3, "Line"),
    SYNC_FULL("Sync", FS, "JumboSync"),

    // ---- Tiles: the people ----
    REACT_LINE("Reactions line", C_V2, "ReactLine"),
    REACT_SMALL("Reactions small", V2, "GlanceTile"),
    REACT_CARD("Reactions card", V1_V2, "ReactionTray"),
    REACT_V3("Reactions block", V3, "ReactBlock"),
    REACT_LINE_V3("Reactions line", V3, "Line"),
    REACT_FIGURE_V3("Reactions figure", V3, "Figure"),
    REACT_FULL("Reactions", FS, "JumboReact"),
    MESH_LINE("Mesh line", C_V2, "LineTile"),
    MESH_SMALL("Mesh small", C_V2, "GlanceTile"),
    MESH_CARD("Mesh card", V2, "MeshCardCompact"),
    SWARM_V3("Swarm block", V3, "SwarmBlock"),
    SWARM_LINE_V3("Swarm line", V3, "Line"),
    SWARM_FIGURE_V3("Swarm figure", V3, "Figure"),
    SWARM_FULL("Swarm", FS, "JumboSwarm"),
    PARTY_LINE("Party here line", C_V2, "LineTile"),
    PARTY_SMALL("Party here small", C, "GlanceTile"),
    PARTY_CARD("Party here card", V2, "PartyTile"),
    PARTY_V3("Party here block", V3, "PartyBlock"),
    PARTY_LINE_V3("Party here line", V3, "Line"),
    PARTY_FIGURE_V3("Party here figure", V3, "Figure"),
    PARTY_FULL("Party here", FS, "JumboParty"),
    ONAIR_LINE("On air today line", C_V2, "OnAirLine"),
    ONAIR_SMALL("On air small", C, "GlanceTile"),
    ONAIR_CARD("On air today card", V1_V2, "OnAirToday"),
    ONAIR_V3("On air today block", V3, "OnAirBlock"),
    ONAIR_LINE_V3("On air today line", V3, "Line"),
    ONAIR_FULL("On air today", FS, "JumboLineUp"),
    SET_LIST_FULL("Set list", FS, "JumboSetList"),
    RECTANGLES_FULL("Set list rectangles", FS, "JumboRectangles"),
    TEMPO_FULL("Kept, Tempo map", FS, "JumboTempo"),
    SHARE_FULL("Share an event", FS, "ShareTile"),

    // ---- Tiles: what is here and what comes in ----
    AHEAD_LINE("Ahead line", C_V2, "LineTile"),
    AHEAD_SMALL("Ahead small", C_V2, "GlanceTile"),
    AHEAD_CARD("Ahead card", V2, "GlanceTile"),
    AHEAD_V3("Ahead card", V3, "CleanFigure"),
    AHEAD_LINE_V3("Ahead line", V3, "Line"),
    AHEAD_FIGURE_V3("Ahead figure", V3, "Figure"),
    AHEAD_FULL("Ahead", FS, "JumboAhead"),
    ARRIVING_LINE("Arriving line", C_V2, "LineTile"),
    ARRIVING_SMALL("Arriving small", C, "GlanceTile"),
    ARRIVING_CARD("Receiving card", V1_V2, "ReceivingBox"),
    ARRIVING_V3("Arriving block", V3, "ArrivingBlock"),
    ARRIVING_LINE_V3("Arriving line", V3, "Line"),
    ARRIVING_FULL("Arriving", FS, "JumboArriving"),
    WHERE_FULL("Where it came from", FS, "JumboWhere"),
    SOUND_FULL("Your sound", FS, "JumboSound"),
    NEWS_LINE("News line", C_V2, "NewsLine"),
    NEWS_CARD("Play news card", V1_V2, "PlayNewsBox"),
    NEWS_V3("News block", V3, "NewsBlock"),
    NEWS_LINE_V3("News line", V3, "Line"),
    NEWS_FULL("News", FS, "JumboNews"),
    EVENT_SMALL("Last event small", C, "GlanceTile"),
    EVENT_CARD("Last event card", C + V1_V2, "EventRow"),
    EVENT_V3("Last event card", V3, "CleanFigure"),
    EVENT_LINE_V3("Last event line", V3, "Line"),
    EVENT_FULL("Last event", FS, "JumboEvents"),

    // ---- Cards that come and go on Home ----
    BULLETIN_CARD("News bulletin card", ALL, "NewsCard"),
    ORDER_CARD("Running order change card", ALL, "OrderChangeCard"),
    CALLED_OFF_CARD("Change called off card", ALL, "CalledOffCard"),
    MESSAGE_CARD("Message card", ALL, "MessageCard"),
    TIP_CARD("Tip card", C_V2 + V3 + FS, "SlotCard"),

    // ---- Tiles only V1.0 has, the first home screen ----
    BEFORE_NOW("Now playing card", V1, "NowPlaying"),
    BEFORE_DIAL("Clock dial", V1, "Dial"),
    BEFORE_PLAY("Play and sync state", V1, "SyncBadge"),
    BEFORE_MESH("Mesh card", V1, "MeshCard"),
    BEFORE_SOURCE("Source", V1, "Tile"),
    BEFORE_OUTPUT("Output", V1, "OutputTile"),
    BEFORE_AHEAD("Ahead", V1, "Tile"),
    BEFORE_SATELLITES("Satellites switch", V1, "SatellitesRow"),

    // ---- Cards inside a page: the page, then the card ----
    IN_BEAT_SYNC_FLASH_ON_THE_BEAT("Beat sync, Flash on the beat", NOT_V3, "BeatSyncScope"),
    IN_BEAT_SYNC_NEEDS_MUSIC("Beat sync, Needs music", NOT_V3, "BeatSyncScope"),
    IN_BLOSSOM_SERVERS("Blossom servers", ALL, "BlossomCard"),
    IN_BRING_SOMEONE_IN_SEND_A_LINK("Bring someone in, Send a link", NOT_V3, "BringSheet"),
    IN_BRING_SOMEONE_IN_SEND_THE_APP("Bring someone in, Send the app", NOT_V3, "BringSheet"),
    IN_BUFFER_AHEAD("Buffer, Ahead", NOT_V3, "BufferScreen"),
    IN_BUFFER_FILLING("Buffer, Filling", NOT_V3, "BufferScreen"),
    IN_BUFFER_FROM_STATION("Buffer, From station", NOT_V3, "BufferScreen"),
    IN_BUFFER_REST_OF_THE_SETS("Buffer, Rest of the sets", NOT_V3, "BufferScreen"),
    IN_BUFFER_UP_NEXT("Buffer, Up next", NOT_V3, "BufferScreen"),
    IN_CALIBRATION_SHARED_TABLE("Calibration, Shared table", NOT_V3, "CalibrationPage"),
    IN_CALIBRATION_THIS_OUTPUT("Calibration, This output", NOT_V3, "CalibrationPage"),
    IN_CAMERA_TEST_CARD_BRIGHTNESS("Camera test card, Brightness", NOT_V3, "TestCardSetupScreen"),
    IN_CAMERA_TEST_CARD_FILMING("Camera test card, Filming", NOT_V3, "TestCardSetupScreen"),
    IN_CAMERA_TEST_CARD_LABEL("Camera test card, Label", NOT_V3, "TestCardSetupScreen"),
    IN_CLOCK_COLOURS_LOOK("Clock colours, Look", NOT_V3, "FloodPage"),
    IN_CLOCK_COLOURS_SPEED("Clock colours, Speed", NOT_V3, "FloodPage"),
    IN_CLOCK_COLOURS_WHERE("Clock colours, Where", NOT_V3, "FloodPage"),
    IN_DEFINITIONS_ONE_WORD("Definitions, One word", NOT_V3, "DefinitionsScreen"),
    IN_DEFINITIONS_SEARCH("Definitions, Search", NOT_V3, "DefinitionsScreen"),
    IN_EARCUP_TEST_LISTENING("Earcup test, Listening", NOT_V3, "EarcupPage"),
    IN_EARCUP_TEST_MIC_CHECK("Earcup test, Mic check", NOT_V3, "EarcupResult"),
    IN_EARCUP_TEST_NOT_MEASURED("Earcup test, Not measured", NOT_V3, "Failure"),
    IN_EARCUP_TEST_PLACE_IT("Earcup test, Place it", NOT_V3, "EarcupPage"),
    IN_EARCUP_TEST_WHAT_SAVING_DOES("Earcup test, What saving does", NOT_V3, "EarcupResult"),
    IN_ECHO_ONE_CAUSE("Echo, One cause", ALL, "Cause"),
    IN_EQUALISER_BANDS("Equaliser, Bands", NOT_V3, "BassEqScreen"),
    IN_EQUALISER_CURVE("Equaliser, Curve", NOT_V3, "BassEqScreen"),
    IN_EQUALISER_FILTERS("Equaliser, Filters", NOT_V3, "BassEqScreen"),
    IN_EQUALISER_LIMITER("Equaliser, Limiter", NOT_V3, "BassEqScreen"),
    IN_EQUALISER_LOW_MID("Equaliser, Low-mid", NOT_V3, "LowMidCard"),
    IN_EQUALISER_PRESET("Equaliser, Preset", NOT_V3, "BassEqScreen"),
    IN_EQUALISER_QUICK_COMPARE("Equaliser, Quick compare", NOT_V3, "QuickCompare"),
    IN_EQUALISER_SPEAKER_GUARD("Equaliser, Speaker guard", NOT_V3, "BassEqScreen"),
    IN_EQUALISER_VOLUME_AND_LOUDNESS("Equaliser, Volume and loudness", NOT_V3, "BassEqScreen"),
    IN_EVENT_LOG_EMPTY("Event log, Empty", NOT_V3, "EventLogScreen"),
    IN_EVENT_LOG_TIMELINE("Event log, Timeline", NOT_V3, "Timeline"),
    IN_FIND_A_STATION_HIDDEN_STATIONS("Find a station, Hidden stations", NOT_V3, "HiddenRows"),
    IN_FIND_A_STATION_ON_THE_MESH("Find a station, On the mesh", NOT_V3, "FindStationScreen"),
    IN_FIND_A_STATION_SCAN_A_CODE("Find a station, Scan a code", NOT_V3, "FindStationScreen"),
    IN_FIRST_MUSIC_PREVIOUS_HOME("First music, previous Home", NOT_V3, "FirstListenCard"),
    IN_GOING_ON_AIR_STEPS("Going on air, Steps", NOT_V3, "AirPage"),
    IN_JOINING_STEPS("Joining, Steps", ALL, "JoiningScreen"),
    IN_KEPT_TEMPO_MAP("Kept, Tempo map", NOT_V3, "KeptScreen"),
    IN_LOOK_OVER_YOUR_STATION_SUMMARY("Look over your station, Summary", NOT_V3, "ReviewPage"),
    IN_MAKE_A_STATION_PICK_SETS("Make a station, Pick sets", NOT_V3, "PickPage"),
    IN_MAKE_A_STATION_WHAT_HAPPENS_NEXT("Make a station, What happens next", NOT_V3, "PickPage"),
    IN_MUSIC_FOLDER_CHOOSE("Music folder, Choose", NOT_V3, "MusicChoiceScreen"),
    IN_MUSIC_FOUND_TAKING_IT_BACK("Music found, Taking it back", ALL, "TakingBackCard"),
    IN_MUSIC_FOUND_WHAT_WAS_FOUND("Music found, What was found", ALL, "FoundMusicScreen"),
    IN_NAME_YOUR_STATION_PREVIEW("Name your station, Preview", NOT_V3, "NamePage"),
    IN_NEWS_SETTINGS_CHOICES("News settings, Choices", NOT_V3, "NewsSettingsScreen"),
    IN_NEWS_SETTINGS_FADE("News settings, Fade", NOT_V3, "NewsSettingsScreen"),
    IN_NEW_NAME_CAMERA_AND_MICROPHONE("New name, Camera and microphone", NOT_V3, "Gather"),
    IN_NEW_NAME_HOW_THIS_WORKS("New name, How this works", NOT_V3, "Mix"),
    IN_NEW_NAME_NOT_KEEN_ON_IT("New name, Not keen on it", NOT_V3, "MeetName"),
    IN_NEW_NAME_WHAT_WENT_IN("New name, What went in", NOT_V3, "Mix"),
    IN_ONE_LISTENER_FROM_YOU("One listener, From you", NOT_V3, "PeerSheet"),
    IN_ONE_LISTENER_ROUND_TRIP("One listener, Round trip", NOT_V3, "PeerSheet"),
    IN_ONE_LISTENER_TO_YOU("One listener, To you", NOT_V3, "PeerSheet"),
    IN_ON_A_COMPUTER_NO_STATION("On a computer, No station", NOT_V3, "KeeperPage"),
    IN_ON_A_COMPUTER_STEPS("On a computer, Steps", NOT_V3, "KeeperPage"),
    IN_PARTY_HERE_A_CLOCK_IS_OFF("Party here, A clock is off", NOT_V3, "Odd"),
    IN_PARTY_HERE_SOUND_AS_ONE("Party here, Sound as one", NOT_V3, "PartyPage"),
    IN_PARTY_HERE_TOGETHER("Party here, Together", NOT_V3, "PartyPage"),
    IN_PARTY_HERE_WHOS_HERE("Party here, Who's here", NOT_V3, "PartyPage"),
    IN_PASS_IT_ON_CODE("Pass it on, Code", NOT_V3, "PassGiveScreen"),
    IN_PASS_IT_ON_SENDING("Pass it on, Sending", NOT_V3, "PassGiveScreen"),
    IN_PLACING_HOW_MANY_PHONES("Placing, How many phones", NOT_V3, "PlacingPage"),
    IN_PLACING_WHAT_YOURE_TESTING("Placing, What you're testing", NOT_V3, "PlacingPage"),
    IN_REALIGNMENT_CLOSE_IT_OVER("Realignment, Close it over", NOT_V3, "StreamGapScreen"),
    IN_REALIGNMENT_HELD_GAP("Realignment, Held gap", NOT_V3, "StreamGapScreen"),
    IN_REALIGNMENT_PITCH_CHANGE("Realignment, Pitch change", NOT_V3, "StreamGapScreen"),
    IN_REALIGNMENT_TIME_LEFT("Realignment, Time left", NOT_V3, "StreamGapScreen"),
    IN_RECEIVE_A_SET_KEPT("Receive a set, Kept", NOT_V3, "PassReceiveScreen"),
    IN_RUN_A_TEST_CHECKS("Run a test, Checks", NOT_V3, "Check"),
    IN_RUN_A_TEST_TIME_LEFT("Run a test, Time left", NOT_V3, "Running"),
    IN_RUN_A_TEST_VERDICT("Run a test, Verdict", NOT_V3, "Result"),
    IN_RUN_A_TEST_WHERE_YOU_WERE("Run a test, Where you were", NOT_V3, "Questions"),
    IN_SATELLITES_CHIP_TIME_STAMP("Satellites, Chip time stamp", NOT_V3, "SatellitesScreen"),
    IN_SATELLITES_GOLD_OR_SILVER("Satellites, Gold or Silver", NOT_V3, "SatellitesScreen"),
    IN_SATELLITES_NOT_RUNNING("Satellites, Not running", NOT_V3, "SatellitesScreen"),
    IN_SATELLITES_ONE_SATELLITE("Satellites, One satellite", NOT_V3, "SatCard"),
    IN_SAVED_TESTS_LIST("Saved tests, List", NOT_V3, "Saved"),
    IN_SCAN_ALLOW_THE_CAMERA("Scan, Allow the camera", ALL, "ScanScreen"),
    IN_SCAN_CAMERA_PICTURE("Scan, Camera picture", ALL, "ScanScreen"),
    IN_SETTINGS_BLOCKED_LISTENERS("Settings, Blocked listeners", NOT_V3, "SettingsPage"),
    IN_SETTINGS_DATA_AND_SHARING("Settings, Data and sharing", NOT_V3, "SettingsPage"),
    IN_SETTINGS_FLOWTIME_REALIGNMENT("Settings, Flowtime realignment", NOT_V3, "SettingsPage"),
    IN_SETTINGS_INTERNET_TIME("Settings, Internet time", NOT_V3, "InternetTimeCard"),
    IN_SETTINGS_KEPT("Settings, Kept", NOT_V3, "SettingsPage"),
    IN_SETTINGS_LISTENING("Settings, Listening", NOT_V3, "SettingsPage"),
    IN_SETTINGS_MUSIC_FOLDER("Settings, Music folder", NOT_V3, "SettingsPage"),
    IN_SETTINGS_SCREEN("Settings, Screen", NOT_V3, "SettingsPage"),
    IN_SETTINGS_SOUND_AND_TESTS("Settings, Sound and tests", NOT_V3, "SettingsPage"),
    IN_SETTINGS_TESTS_AND_TOOLS("Settings, Tests and tools", NOT_V3, "SettingsPage"),
    IN_SETTINGS_THANK_YOU_NOTES("Settings, Thank-you notes", NOT_V3, "SettingsPage"),
    IN_SETTINGS_TIPS_AND_HELP("Settings, Tips and help", NOT_V3, "SettingsPage"),
    IN_SETTINGS_VERSION("Settings, Version", NOT_V3, "SettingsPage"),
    IN_SETTINGS_WHERE_IT_CAME_FROM("Settings, Where it came from", NOT_V3, "SettingsPage"),
    IN_SETTINGS_YOU("Settings, You", NOT_V3, "SettingsPage"),
    IN_SETTINGS_YOUR_STATION("Settings, Your station", NOT_V3, "OwnStationRow"),
    IN_SET_LIST_EMPTY("Set list, Empty", NOT_V3, "SetListScreen"),
    IN_SHOW_YOUR_HEADPHONES_NAME("Show your headphones' name", ALL, "HeadphonesNameCard"),
    IN_SPEAKER_TEST_CHOOSE("Speaker test, Choose", NOT_V3, "Choose"),
    IN_SPEAKER_TEST_JOINED("Speaker test, Joined", NOT_V3, "SpeakerTestPage"),
    IN_SPEAKER_TEST_PHONES_HERE("Speaker test, Phones here", NOT_V3, "Gather"),
    IN_SPEAKER_TEST_RESULT_CARD("Speaker test, Result card", NOT_V3, "Result"),
    IN_SPEAKER_TEST_SAME_PLACE("Speaker test, Same place", NOT_V3, "SpeakerTestPage"),
    IN_SPEAKER_TEST_STOPPED_CARD("Speaker test, Stopped card", NOT_V3, "SpeakerTestPage"),
    IN_SPEAKER_TEST_TAKING_TURNS("Speaker test, Taking turns", NOT_V3, "Turns"),
    IN_STEREO_PAIR_BASS("Stereo pair, Bass", NOT_V3, "StereoScreen"),
    IN_STEREO_PAIR_NO_PAIRING_NEEDED("Stereo pair, No pairing needed", NOT_V3, "StereoScreen"),
    IN_STEREO_PAIR_SET_UP("Stereo pair, Set up", NOT_V3, "StereoScreen"),
    IN_STEREO_PAIR_THIS_PHONE_PLAYS("Stereo pair, This phone plays", NOT_V3, "StereoScreen"),
    IN_SWARM_CONNECTED("Swarm, Connected", NOT_V3, "LiveSwarm"),
    IN_SWARM_FROM_YOU("Swarm, From you", NOT_V3, "LiveSwarm"),
    IN_SWARM_LISTENERS("Swarm, Listeners", NOT_V3, "LiveSwarm"),
    IN_SWARM_NOT_CONNECTED("Swarm, Not connected", NOT_V3, "SwarmScreen"),
    IN_SWARM_PASSED_ON("Swarm, Passed on", NOT_V3, "LiveSwarm"),
    IN_SWARM_RECEIVE_ONLY("Swarm, Receive-only", NOT_V3, "LiveSwarm"),
    IN_SWARM_TO_YOU("Swarm, To you", NOT_V3, "LiveSwarm"),
    IN_SWARM_WHERE_LISTENERS_ARE("Swarm, Where listeners are", ALL, "CountriesCard"),
    IN_SWARM_WHERE_THE_MUSIC_CAME_FROM("Swarm, Where the music came from", NOT_V3, "CameFromCard"),
    IN_SWARM_WI_FI_ONLY("Swarm, Wi-Fi only", NOT_V3, "LiveSwarm"),
    IN_SYNC_VIEW_NUDGE("Sync view, Nudge", NOT_V3, "Nudge"),
    IN_SYNC_VIEW_SEEING_A_GAP("Sync view, Seeing a gap", NOT_V3, "SeeingAGap"),
    IN_TEST_BENCH_CLOCK("Test bench, Clock", ALL, "ClockCard"),
    IN_TEST_BENCH_HOLD_AUDIT("Test bench, Hold audit", ALL, "HoldAuditSection"),
    IN_TEST_BENCH_SET_UP("Test bench, Set-up", ALL, "TestBench"),
    IN_TEST_BENCH_STATUS("Test bench, Status", ALL, "StatusGrid"),
    IN_TIME_SIGNALS_CLOCK_DIAGNOSIS("Time signals, Clock diagnosis", NOT_V3, "ClockDiagnosis"),
    IN_TIME_SIGNALS_INTERNET_TIME("Time signals, Internet time", NOT_V3, "InternetTimeTile"),
    IN_TIME_SIGNALS_SAFETY_CHECK("Time signals, Safety check", NOT_V3, "TimeSignalsScreen"),
    IN_TIME_SIGNALS_SKY("Time signals, Sky", NOT_V3, "TimeSignalsScreen"),
    IN_TIME_SIGNALS_SOURCES("Time signals, Sources", NOT_V3, "TimeSignalsScreen"),
    IN_TIME_SIGNALS_WHO_SETS_THE_TIME("Time signals, Who sets the time", NOT_V3, "AdjudicationTile"),
    IN_WELCOME_WAYS_IN("Welcome, Ways in", ALL, "WelcomeScreen"),
    IN_WHAT_LEAVES_THIS_PHONE_LIST("What leaves this phone, List", ALL, "Rows"),
    IN_WHERE_YOUR_MUSIC_IS_KEPT("Where your music is kept", ALL, "MusicNoticeCard"),
    IN_YOUR_STATION_CARD("Your station, Card", ALL, "StationCard"),
    IN_YOUR_STATION_WHO_HOLDS_YOUR_SETS("Your station, Who holds your sets", NOT_V3, "HomePage"),
    IN_FIND_A_STATION_ONE_LISTED("Find a station, One on the list", NOT_V3, "ListedRow"),
    IN_FIND_A_STATION_ONE_BEFORE("Find a station, One from before", NOT_V3, "HistoryRow"),
    IN_KEPT_ONE_SET("Kept, One set", NOT_V3, "KeptCard"),
    IN_SET_LIST_ONE_SET("Set list, One set", NOT_V3, "SetRow"),
    IN_SYNC_LINE_CONTROLS("Sync line, Controls", NOT_V3, "Controls"),

    // ---- Screens: Home ----
    HOME_COMPACT("Home", C, "HomeV2"),
    HOME_V2("Home", V2, "HomeV2"),
    HOME_V3("Home", V3, "LookHome"),
    HOME_FULL("Home", FS, "HomeV2"),
    HOME_BEFORE("Home", V1, "NowPlaying"),
    ARRANGE("Arrange Home", NOT_V3, "ArrangeHome"),
    ARRANGE_V3("Arrange Home", V3, "LookArrange"),
    ARRANGE_ADD("Arrange Home, add a tile", NOT_V3, "AddDrawer"),
    ARRANGE_ASK("Arrange Home, a question", NOT_V3, "ArrangeHome"),
    WELCOME("Welcome, no station yet", ALL, "WelcomeScreen"),

    // ---- Screens: the music ----
    SET_LIST("Set list page", NOT_V3, "SetListScreen"),
    SET_LIST_V3("Set list page", V3, "LookSetList"),
    A_SET("One set page", V3, "LookSet"),
    EVERYTHING("Everything page", V3, "LookEverything"),
    AHEAD_PAGE("Buffer page", NOT_V3, "BufferScreen"),
    AHEAD_PAGE_V3("Ahead page", V3, "LookAhead"),
    KEPT("Kept page", NOT_V3, "KeptScreen"),
    KEPT_V3("Kept page", V3, "LookKept"),
    PASS_GIVE("Pass it on page", NOT_V3, "PassGiveScreen"),
    PASS_GIVE_V3("Pass it on page", V3, "LookPassGive"),
    PASS_TAKE("Receive a set page", NOT_V3, "PassReceiveScreen"),
    PASS_TAKE_V3("Receive a set page", V3, "LookPassReceive"),
    WHERE("Where it came from page", NOT_V3, "WhereFromScreen"),
    WHERE_V3("Where it came from page", V3, "LookWhere"),
    WHERE_PICK("Where it came from, pick a set", NOT_V3, "WhereFromPickScreen"),
    WHERE_PICK_V3("Where it came from, pick a set", V3, "LookWherePick"),
    ARTIST("Artist photo page", ALL, "ArtistPhotoScreen"),
    VISUALS("Visualiser", ALL, "VisualiserScreen"),
    MOMENTS("Your moments page", ALL, "MomentsScreen"),
    NEWS("News settings page", NOT_V3, "NewsSettingsScreen"),
    NEWS_PAGE_V3("News settings page", V3, "LookNews"),
    MUSIC_PLACE("Music folder page", NOT_V3, "MusicChoiceScreen"),
    MUSIC_PLACE_V3("Music folder page", V3, "LookMusicPlace"),
    FOUND_MUSIC("Music found on this phone", ALL, "FoundMusicScreen"),

    // ---- Screens: the time ----
    SIGNALS("Time signals page", NOT_V3, "TimeSignalsScreen"),
    SIGNALS_NOW_V3("Time signals, Now", V3, "TimeNow"),
    SIGNALS_COMPARE_V3("Time signals, Compare", V3, "Compare"),
    SIGNALS_CHECK_V3("Time signals, Check", V3, "Check"),
    NET("Internet time page", NOT_V3, "InternetTimePage"),
    NET_V3("Internet time page", V3, "LookInternetTime"),
    SATELLITES("Satellites page", NOT_V3, "SatellitesScreen"),
    SATELLITES_V3("Satellites page", V3, "LookSatellites"),
    ONE_SATELLITE_V3("One satellite page", V3, "OneSatellite"),
    SPACE_V3("Satellites from space page", V3, "Space"),
    REALIGN("Flowtime realignment page", NOT_V3, "StreamGapScreen"),
    REALIGN_V3("Realign page", V3, "LookRealign"),
    LOG("Event log page", NOT_V3, "EventLogScreen"),
    LOG_V3("Event log page", V3, "LookLog"),
    SYNC_VIEW("Sync view", NOT_V3, "SyncScope"),
    BEAT_SYNC("Beat sync view", NOT_V3, "BeatSyncScope"),
    SYNC_SECONDS_V3("Sync page, Seconds", V3, "LookSync"),
    SYNC_BEATS_V3("Sync page, Beats", V3, "LookSync"),
    SYNC_BOTH_V3("Sync page, Both", V3, "LookSync"),
    SYNC_RULER("Sync line page", ALL, "SyncLineScreen"),
    CARD_SETUP("Camera test card set-up", NOT_V3, "TestCardSetupScreen"),
    CARD_SETUP_V3("Camera card set-up", V3, "LookCameraCard"),

    // ---- Screens: the sound ----
    SOUND_PAGE("Sound page", V3, "LookSound"),
    BASS_V3("Bass speaker page", V3, "LookBassSpeaker"),
    PLAYS("Stereo pair page", NOT_V3, "StereoScreen"),
    PLAYS_V3("This phone plays page", V3, "LookPlays"),
    EQUALISER("Bass equaliser page", NOT_V3, "BassEqScreen"),
    EQUALISER_V3("Equaliser page", V3, "LookEqualiser"),
    CALIBRATION("Calibration page", NOT_V3, "CalibrationPage"),
    CALIBRATION_V3("Calibration page", V3, "LookCalibration"),
    PLACING("How to place things page", NOT_V3, "PlacingPage"),
    PLACING_V3("How to place things page", V3, "LookPlacing"),
    EARCUP("Earcup test", NOT_V3, "EarcupPage"),
    EARCUP_PLACE_V3("Earcup test, place it", V3, "Place"),
    EARCUP_LISTEN_V3("Earcup test, listening", V3, "Listen"),
    EARCUP_HEARD_V3("Earcup test, result", V3, "Heard"),
    EARCUP_MISSED_V3("Earcup test, not measured", V3, "Missed"),
    SPEAKERS("Speaker test", NOT_V3, "SpeakerTestPage"),
    SPEAKERS_CHOOSE_V3("Speaker test, how many", V3, "Choose"),
    SPEAKERS_GATHER_V3("Speaker test, gathering", V3, "Gather"),
    SPEAKERS_TURNS_V3("Speaker test, clicking", V3, "Turns"),
    SPEAKERS_RESULT_V3("Speaker test, result", V3, "Together"),
    SPEAKERS_STOPPED_V3("Speaker test, stopped", V3, "LookSpeakers"),

    // ---- Screens: people and stations ----
    SWARM("Swarm page", NOT_V3, "SwarmScreen"),
    SWARM_PAGE_V3("Swarm page", V3, "LookSwarm"),
    ONE_LISTENER_V3("One listener page", V3, "OneListener"),
    PARTY("Party here page", NOT_V3, "PartyPage"),
    PARTY_PAGE_V3("Party here page", V3, "LookParty"),
    REACTIONS("Reactions page", ALL, "LookReact"),
    FIND("Find a station page", NOT_V3, "FindStationScreen"),
    FIND_V3("Find a station page", V3, "LookFind"),
    SHARE_V3("Share the station page", V3, "LookShare"),
    SHARE_CODE_V3("Share, the whole code", V3, "FullCode"),
    SCAN("Scan a code", ALL, "ScanScreen"),
    JOINING("Joining a station", ALL, "JoiningScreen"),
    JOINED("Joined, in step", ALL, "InStep"),
    OLD_CODE("Old station code page", ALL, "OldCodeScreen"),
    EVENT_LIST("Your events page", ALL, "ListPage"),
    EVENT_EDIT("One event page", ALL, "EditPage"),
    EVENT_DELETE("Delete an event page", ALL, "EventPages"),
    EVENT_POST("Post an event, strips", ALL, "SharePage"),
    EVENT_DESIGNS("Post an event, designs", ALL, "DesignsPage"),
    EVENT_DESIGN("Post an event, edit a design", ALL, "DesignEditor"),
    EVENT_PRINT("Post an event, posters and stickers", ALL, "PrintPage"),
    EVENT_POST_LIST("Post an event, as a list", ALL, "PostPage"),
    EVENT_FORM("Post an event, a site's form", ALL, "FormPage"),

    // ---- Screens: a station of one's own ----
    OWN_START("Make a station, start", NOT_V3, "PickPage"),
    OWN_START_V3("Make a station, start", V3, "Start"),
    OWN_SETS("Your station's sets", NOT_V3, "SetsPage"),
    OWN_SETS_V3("Your station's sets", V3, "Sets"),
    OWN_SET("One of your station's sets", ALL, "OwnSetPage"),
    OWN_PLACE("What stays in view of a photo", ALL, "PlacePage"),
    OWN_PICTURE("Your station's picture", ALL, "StationPicturePage"),
    OWN_NAME("Name your station", NOT_V3, "NamePage"),
    OWN_NAME_V3("Name your station", V3, "NameIt"),
    OWN_REVIEW("Look over your station", NOT_V3, "ReviewPage"),
    OWN_REVIEW_V3("Look over your station", V3, "LookOver"),
    OWN_WORDS("Your station's 24 words", ALL, "WordsPages"),
    OWN_TERMS("Before your station goes out", ALL, "OwnStationScreen"),
    OWN_AIR("Your station going on air", NOT_V3, "AirPage"),
    OWN_AIR_V3("Your station going on air", V3, "LookAir"),
    OWN_HOME("Your station page", NOT_V3, "HomePage"),
    OWN_HOME_V3("Your station page", V3, "LookStationHome"),
    OWN_OFF_V3("Your station off air", V3, "LookOffAir"),
    OWN_RESTORE("Bring your station back", ALL, "RestorePage"),
    OWN_LEAVE("Take your station off this phone", ALL, "LeaveStationPage"),
    CO_HOST_GIVE("Add a co-host", ALL, "GivePage"),
    CO_HOST_TAKE("Become a co-host", ALL, "TakePage"),

    // ---- Screens: settings ----
    SETTINGS("Settings page", NOT_V3, "SettingsPage"),
    SETTINGS_V3("Settings page", V3, "All"),
    SETTINGS_LISTENING_V3("Settings, Listening", V3, "Listen"),
    SETTINGS_YOU_V3("Settings, You", V3, "You"),
    SETTINGS_SCREEN_V3("Settings, Screen", V3, "OnScreen"),
    SETTINGS_TIME_V3("Settings, Time", V3, "Clock"),
    SETTINGS_HELP_V3("Settings, Help", V3, "Help"),
    SETTINGS_TOOLS_V3("Settings, Tests and tools", V3, "Tools"),
    COLOURS("Clock colours page", NOT_V3, "FloodPage"),
    COLOURS_V3("Clock colours page", V3, "LookColours"),
    DEFINITIONS("Definitions page", NOT_V3, "DefinitionsScreen"),
    DEFINITIONS_V3("Words explained page", V3, "LookWordsExplained"),
    LEAVES("What leaves this phone page", NOT_V3, "LeavesPhonePage"),
    LEAVES_V3("What leaves this phone page", V3, "LookLeaves"),
    DATA("Data and sharing page", NOT_V3, "DataSharingScreen"),
    DATA_V3("Data and sharing page", V3, "LookData"),
    KEEPER("Brocast on a computer page", NOT_V3, "KeeperPage"),
    KEEPER_V3("Keep a station on air page", V3, "LookKeeper"),
    STOPPED("Brocast stopped page", NOT_V3, "StopPage"),
    STOPPED_V3("Brocast stopped page", V3, "LookStopped"),

    // ---- Screens: your name ----
    NAME("Your name page", NOT_V3, "NamePage"),
    NAME_V3("Your name page", V3, "LookName"),
    NAME_RESTORE("Bring your name back", ALL, "RestoreName"),
    NAME_WELCOME("New name, welcome", NOT_V3, "Welcome"),
    NAME_WELCOME_V3("New name, welcome", V3, "LookWelcome"),
    NAME_GATHER("New name, gathering noise", NOT_V3, "Gather"),
    NAME_GATHER_V3("New name, gathering noise", V3, "LookGather"),
    NAME_DARK("New name, dark photo", ALL, "DarkPage"),
    NAME_SCRIBBLE("New name, scribble", NOT_V3, "AddYours"),
    NAME_SCRIBBLE_V3("New name, scribble", V3, "LookScribble"),
    NAME_MIX("New name, mixing", NOT_V3, "Mix"),
    NAME_MIX_V3("New name, mixing", V3, "LookMix"),
    NAME_MEET("New name, meet it", NOT_V3, "MeetName"),
    NAME_MEET_V3("New name, meet it", V3, "LookMeet"),
    NAME_BACKUP("Back up your name", NOT_V3, "BackupPages"),
    NAME_BACKUP_V3("Back up your name", V3, "LookBeforeWords"),
    NAME_WORDS("Your 24 words", NOT_V3, "BackupPages"),
    NAME_WORDS_V3("Your 24 words", V3, "LookWords24"),
    NAME_CHECK_V3("Check your 24 words", V3, "LookCheckWords"),

    // ---- Screens: tests ----
    TEST_CHOOSE("Run a test, choose", NOT_V3, "Choose"),
    TEST_CHOOSE_V3("Run a test, choose", V3, "Choose"),
    TEST_BEFORE("Run a test, before it starts", NOT_V3, "Check"),
    TEST_BEFORE_V3("Run a test, before it starts", V3, "Before"),
    TEST_RUNNING("Run a test, running", NOT_V3, "Running"),
    TEST_RUNNING_V3("Run a test, running", V3, "Going"),
    TEST_ASK("Run a test, questions", NOT_V3, "Questions"),
    TEST_ASK_V3("Run a test, questions", V3, "Where"),
    TEST_RESULT("Run a test, result", NOT_V3, "Result"),
    TEST_RESULT_V3("Run a test, result", V3, "Answer"),
    TEST_SAVED("Saved tests page", NOT_V3, "Saved"),
    TEST_SAVED_V3("Saved tests page", V3, "Saved"),
    CARD("Camera test card", ALL, "TestCardScreen"),
    BENCH("Test bench", ALL, "TestBench"),

    // ---- Sheets, over whichever screen ----
    SHEET_CLOCK("How the clock is set sheet", ALL, "ClockSheetContent"),
    SHEET_SOURCE("One time source sheet", ALL, "SourceSheet"),
    SHEET_CITY("Your city sheet", ALL, "CityPickSheet"),
    SHEET_FIREFLY("Firefly colour sheet", FS, "FireflyColourSheet"),
    SHEET_SOUND("Sound sheet", V3, "SoundSheet"),
    SHEET_PLAYS("This phone plays sheet", NOT_V3, "ChannelOverlays"),
    SHEET_BASS("Bass settings sheet", ALL, "ChannelOverlays"),
    SHEET_KEEP_NUDGE("Keep as calibration sheet", ALL, "KeepSheet"),
    SHEET_SHARE("Share the station sheet", NOT_V3, "StationShareSheet"),
    SHEET_WEB_CODE("Web link code sheet", NOT_V3, "WebQrSheet"),
    SHEET_STATION_CODE("Station code sheet", ALL, "ShareQrSheet"),
    SHEET_BRING("Bring someone in sheet", NOT_V3, "BringSheet"),
    SHEET_ECHO("I hear an echo sheet", ALL, "EchoSheet"),
    SHEET_LOCATION("Satellites and Location sheet", ALL, "LocationSheet"),
    SHEET_APPROXIMATE("Precise location sheet", ALL, "HomeCardSheets"),
    SHEET_WARM("Keep satellites warm sheet", NOT_V3, "KeepWarmChoice"),
    SHEET_COUNTRY("Show your country sheet", NOT_V3, "CountryAskSheet"),
    SHEET_CHAT("Chat in Keet sheet", ALL, "KeetChatSheets"),
    PAGE_CHAT("Chat page", ALL, "KeetChatSheets"),
    SHEET_CHAT_PRIVACY("Chat and Privacy mode sheet", ALL, "KeetChatSheets"),
    SHEET_SET("One set sheet", NOT_V3, "SetSheet"),
    SHEET_LISTENER("One listener sheet", NOT_V3, "PeerSheet"),
    SHEET_COUNT("Who is listening sheet", NOT_V3, "SeenFromHere"),
    SHEET_FOUND("A station found sheet", NOT_V3, "FindStationScreen"),
    SHEET_HIDE("Hide a station sheet", NOT_V3, "FindStationScreen"),
    SHEET_SET_CODE("Code for one set sheet", NOT_V3, "FindStationScreen"),
    SHEET_OFF_AIR("Take your station off air sheet", NOT_V3, "HomePage"),
    SHEET_NOISE("Camera and microphone sheet", ALL, "Gather"),
    SHEET_NEW_NAME("Make a new name sheet", ALL, "NamePage"),
    QUESTION_V3("Question card over a page", V3, "LookAsk"),

    // ---- Over the lock screen, and moving to a new app ----
    LOCK_MUSIC("Lock page, music", ALL, "LockedPage"),
    LOCK_TIME("Lock page, time", ALL, "LockedPage"),
    LOCK_PEOPLE("Lock page, people", ALL, "LockedPage"),
    LOCK_NEXT("Lock page, next set", ALL, "LockedPage"),
    MOVE_IN("Moving in from the old app", ALL, "MoveInPage"),
    MOVE_OUT("Moving out to the new app", ALL, "MoveOutPage");

    /** "C·V2·FS": always in the order of [InLook]. */
    val code: String get() = InLook.entries.filter { it in looks }.joinToString("·") { it.code }
}

object NamePlan {
    /** The switch, the same in both settings. */
    const val SETTING = "Names on tiles and screens"
    val WHAT = "Small, at the bottom right. The code after a name is the looks it comes in: " + InLook.entries.joinToString(", ") { if (it.label == it.code + ".0") it.code else "${it.code} ${it.label}" }

    /**
     * The name of a tile of the other looks' Home, from HomeTile's and TileSize's own names (they are Compose code, this isn't).
     * Null for what has none here: the station's line, and "Now playing" in V2.0, which is two cards with a name each.
     */
    fun ofTile(tile: String, size: String): NameTag? {
        fun pick(line: NameTag?, small: NameTag?, v2: NameTag?, v3: NameTag?, screen: NameTag?) = when (size) { "LINE" -> line; "SMALL" -> small; "LARGE" -> v3; "JUMBO" -> screen; else -> v2 }
        return when (tile) {
            "PLAY" -> pick(NameTag.PLAYER_LINE, null, null, NameTag.PLAYER_V3, NameTag.PLAYER_FULL)
            "LIVE" -> pick(null, null, NameTag.LIVE_CARD, null, NameTag.LIVE_FULL)
            "BEAT" -> pick(NameTag.BEAT_LINE, NameTag.BEAT_SMALL, NameTag.BEAT_CARD, NameTag.BEAT_V3, NameTag.BEAT_FULL)
            "LOCAL" -> pick(NameTag.CLOCK_LINE, NameTag.CLOCK_SMALL, NameTag.CLOCK_CARD, NameTag.CLOCK_V3, NameTag.CLOCK_DIGITS)
            "SOURCES" -> pick(NameTag.SOURCES_LINE, null, NameTag.SOURCES_CARD, NameTag.SOURCES_V3, NameTag.SOURCES_FULL)
            "SKY" -> pick(null, null, NameTag.SKY_CARD, null, NameTag.SKY_FULL)
            "PLACES" -> pick(null, null, NameTag.PLACES_CARD, null, NameTag.PLACES_FULL)
            "COURT" -> pick(null, null, NameTag.COURT_CARD, null, NameTag.COURT_FULL)
            "SYNC" -> pick(NameTag.SYNC_LINE, NameTag.SYNC_SMALL, NameTag.SYNC_CARD, NameTag.SYNC_V3, NameTag.SYNC_FULL)
            "REACT" -> pick(NameTag.REACT_LINE, NameTag.REACT_SMALL, NameTag.REACT_CARD, NameTag.REACT_V3, NameTag.REACT_FULL)
            "MESH" -> pick(NameTag.MESH_LINE, NameTag.MESH_SMALL, NameTag.MESH_CARD, NameTag.SWARM_V3, NameTag.SWARM_FULL)
            "PARTY" -> pick(NameTag.PARTY_LINE, NameTag.PARTY_SMALL, NameTag.PARTY_CARD, NameTag.PARTY_V3, NameTag.PARTY_FULL)
            "ONAIR" -> pick(NameTag.ONAIR_LINE, NameTag.ONAIR_SMALL, NameTag.ONAIR_CARD, NameTag.ONAIR_V3, NameTag.ONAIR_FULL)
            "AHEAD" -> pick(NameTag.AHEAD_LINE, NameTag.AHEAD_SMALL, NameTag.AHEAD_CARD, NameTag.AHEAD_V3, NameTag.AHEAD_FULL)
            "RECEIVING" -> pick(NameTag.ARRIVING_LINE, NameTag.ARRIVING_SMALL, NameTag.ARRIVING_CARD, NameTag.ARRIVING_V3, NameTag.ARRIVING_FULL)
            "NEWS" -> pick(NameTag.NEWS_LINE, null, NameTag.NEWS_CARD, NameTag.NEWS_V3, NameTag.NEWS_FULL)
            "EVENT" -> pick(null, NameTag.EVENT_SMALL, NameTag.EVENT_CARD, NameTag.EVENT_V3, NameTag.EVENT_FULL)
            // Made for a whole screen only, and the same one as in V3.0's Home.
            else -> if (size == "JUMBO") LookPiece.entries.firstOrNull { it.name == tile }?.let { of(LookItem(it, LookSize.JUMBO)) } else null
        }
    }

    /** The name of a piece of V3.0's Home. */
    fun of(i: LookItem): NameTag = when (i.piece) {
        LookPiece.CLOCK -> pick(i.size, NameTag.CLOCK_DIGITS, NameTag.CLOCK_V3, NameTag.CLOCK_LINE_V3)
        LookPiece.CLOCK_DIAL -> NameTag.CLOCK_DIAL
        LookPiece.SOURCES -> pick(i.size, NameTag.SOURCES_FULL, NameTag.SOURCES_V3)
        LookPiece.CONNECTED -> pick(i.size, NameTag.SWARM_FULL, NameTag.SWARM_V3, NameTag.SWARM_LINE_V3, NameTag.SWARM_FIGURE_V3)
        LookPiece.AHEAD -> pick(i.size, NameTag.AHEAD_FULL, NameTag.AHEAD_LINE_V3, NameTag.AHEAD_LINE_V3, NameTag.AHEAD_FIGURE_V3)
        LookPiece.REACTIONS -> pick(i.size, NameTag.REACT_FULL, NameTag.REACT_V3, NameTag.REACT_LINE_V3, NameTag.REACT_FIGURE_V3)
        LookPiece.PARTY -> pick(i.size, NameTag.PARTY_FULL, NameTag.PARTY_V3, NameTag.PARTY_LINE_V3, NameTag.PARTY_FIGURE_V3)
        LookPiece.ONAIR -> pick(i.size, NameTag.ONAIR_FULL, NameTag.ONAIR_V3, NameTag.ONAIR_LINE_V3)
        LookPiece.SETLIST -> NameTag.SET_LIST_FULL
        LookPiece.RECTANGLES -> NameTag.RECTANGLES_FULL
        LookPiece.TEMPO -> NameTag.TEMPO_FULL
        LookPiece.ARRIVING -> pick(i.size, NameTag.ARRIVING_FULL, NameTag.ARRIVING_V3, NameTag.ARRIVING_LINE_V3)
        LookPiece.NEWS -> pick(i.size, NameTag.NEWS_FULL, NameTag.NEWS_V3, NameTag.NEWS_LINE_V3)
        LookPiece.EVENT -> pick(i.size, NameTag.EVENT_FULL, NameTag.EVENT_LINE_V3)
        LookPiece.ENTER -> NameTag.ENTER_FULL
        LookPiece.LIVE -> pick(i.size, NameTag.LIVE_FULL, NameTag.LIVE_CARD)
        LookPiece.BEAT -> pick(i.size, NameTag.BEAT_FULL, NameTag.BEAT_V3, NameTag.BEAT_LINE_V3)
        LookPiece.SKY -> NameTag.SKY_FULL
        LookPiece.PLACES -> NameTag.PLACES_FULL
        LookPiece.ROUND -> NameTag.ROUND_FULL
        LookPiece.COURT -> NameTag.COURT_FULL
        LookPiece.HOLD -> NameTag.HOLD_FULL
        LookPiece.TEMP -> NameTag.TEMP_FULL
        LookPiece.SHARE -> NameTag.SHARE_FULL
        LookPiece.SUN -> NameTag.SUN_FULL
        LookPiece.MOON -> NameTag.MOON_FULL
        LookPiece.TIDE -> NameTag.TIDE_FULL
        LookPiece.HERE -> NameTag.HERE_FULL
        LookPiece.BTC -> NameTag.BTC_FULL
        LookPiece.WHERE -> NameTag.WHERE_FULL
        LookPiece.FIREFLY -> NameTag.FIREFLY_FULL
        LookPiece.SOUND -> NameTag.SOUND_FULL
        LookPiece.SYNC -> pick(i.size, NameTag.SYNC_FULL, NameTag.SYNC_V3, NameTag.SYNC_LINE_V3)
    }

    private fun pick(z: LookSize, screen: NameTag, block: NameTag, line: NameTag = block, figure: NameTag = line) = when (z) {
        LookSize.JUMBO -> screen; LookSize.LINE -> line; LookSize.SMALL -> figure; LookSize.FULL, LookSize.TALL -> block
    }
}
