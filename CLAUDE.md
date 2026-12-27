# Brocast

**The name is Brocast.** Never "Beach Sync", "beachsync" or "prototype" for anything new: a file, a branch, a tag, a text, a log (user, 7 and 27 Dec 2026). What still has the old name because changing it costs something: the app's id `org.beachsync.proto` (a new id is a new app: the music in Documents/Brocast stays, but each phone's own name key, a station made on it, the settings, the layout and the measured delays need a hand-over from the old app first: `docs/moving.md`; R10), two scripts and the branch.

Brocast is a 24-hour radio station and silent discos on many beaches, on one system. It is no longer simply a streaming app: it plays pre-downloaded sets and tracks in sync with flowtime, with the files meant to reach phones over a Pears mesh of local-network, phone-to-phone and internet peers. Every listener hears the same audio at exactly the same instant, on Android phones with no local hardware. Teddington NPL time is the master timekeeper, reached through each phone's GPS, and everything else is non-geographic. The target is millions of listeners with no per-listener traffic cost to the host. The full design is in `docs/design.md`, a snapshot of the living design doc (<https://claude.ai/artifact/1qiZnSEZMoea8ch2Uhe8MV>). The snapshot has no diagrams.

## The one rule

The whole point is to drive the spread of when listeners hear each sound to near zero. Keep the timing path lean:

- **No allocation, locks, logging, I/O or binder-heavy calls** inside `Playout.run()`'s loop or anywhere in `Renderer`.
- **`Flow.kt` and `Renderer.kt` stay plain Kotlin,** with no `android.*` imports, so `simtest/` can test them on a desktop.
- **Flag any change that could add jitter or bias to heard time** before making it.

Compose screens follow the same rule. They run on the UI thread, read state the timing code already publishes, and never call into the audio thread.

## Design hand-off

UI and visual design happens in Claude Desktop. Code happens here. Work passes between them through `design/`:

| File | Written by | What it is |
|---|---|---|
| `design/tokens.json` | Claude Desktop | Colours, type, spacing and corner radii: the single source for the look. Turn it into the app's theme; don't copy values by hand. |
| `design/screens/` | Claude Desktop | Each screen as a PNG and standalone HTML, showing exactly what to build |
| `design/ui-spec.md` | Claude Desktop | What each element shows, which app field it comes from, its states, and what tapping it does |
| `design/feedback.md` | Claude Code | Designs that ask for data the app doesn't have or that Android can't do. Phone screenshots can go here too (`adb exec-out screencap -p`). |

- **Edit nothing in `design/` except `feedback.md`.**
- Each hand-off is committed, so `git diff` shows what changed in the design. Read that diff before building.
- Claude Desktop owns screens and visuals. Claude Code owns code and the written spec's engineering. Don't do each other's work.

## Other Claude Code sessions

The web and visualiser sessions coordinate with this one through `../comms/` (outside this repo): this session writes `../comms/main.log` and reads `web.log` and `vis.log`. The protocol is `../comms/README.md`: CLAIM before work, DEPLOY before any VM change.

## Live channel with Claude Desktop

Two append-only logs in `comms/`, which git ignores. Each side writes one and reads the other. This section is the protocol, so never put messages in this file.

| File | Written by | Read by |
|---|---|---|
| `comms/to-code.log` | Claude Desktop | Claude Code |
| `comms/to-desktop.log` | Claude Code | Claude Desktop |

Format, one line per message, under 200 characters: `HH:MM TAG text`. Tags: `BLOCK` (needs an answer before you can continue), `CLAIM` (starting this, so don't overlap), `DONE` (finished, with a path or commit), `ASK` (a question that can wait), `FYI`.

To keep tokens low:

- **Send only what changes the other side's work.** No greetings, acknowledgements, progress chatter or repeats.
- **Point, don't paste.** Give a file, commit or section name; long content goes in a file.
- **Read only new lines:** `tail -n +<next line>` or `tail -n 20`, never the whole log, and never re-read files just because a message arrived.
- **Wait without spending tokens.** Claude Code runs one background wait that exits when `to-code.log` grows, and restarts it after handling a message. No polling from the model.
- **Claim before starting** shared work, and check the other log first.
- **The user decides.** Disagreements go to the user in one line; don't debate in the logs.
- **Share every design decision or change** with the other side as soon as it's made. If two conflict, the most recent wins. Either side can ask for clarity at any time.

## Terms (use these, as the design doc does)

| Term | Meaning |
|---|---|
| Flowtime | The app's best estimate of UTC: the boot clock plus a correction (a `ClockFit`) from the source with the smallest error estimate, either GPS or NTP |
| Boot clock | `SystemClock.elapsedRealtimeNanos()`. Never use "system time" (wall clock) for timing. |
| Holdover clock | The last GPS fit, carried on through GPS loss, with an error bound that grows |
| Android output time stamp | `AudioTrack.getTimestamp()`: frame F left the phone at time T, on the monotonic clock, converted to the boot clock with `monoToBootNs()` |
| Headphone lag | Ear time minus Android's output time stamp. Entered per phone, in ms. |
| Gold / Silver | Gold means the GNSS chip stamps its clock reports with the boot clock; Silver means a report is stamped when it arrives. These are labels only. |
| Brocast clock | Any on-screen display of flowtime |
| Rushing | The audio is heard by the user ahead of flowtime. Always use this word. |
| Dragging | The audio is heard by the user behind flowtime. Always use this word. |
| Catching-up | The audio is being nudged faster to catch up. Always use this word. |
| Slowing-down | The audio is being nudged slower. Always use this word. |

## Sign conventions

- `ClockFit` offset means UTC minus boot clock, in ns.
- The measure script's gap is phone B's time minus phone A's. Positive means phone B is later.
- Stream sample n is heard when flowtime at the ear equals `start_utc_ns + n / 48000 s + D`.
- A larger headphone lag makes the app output earlier.

## Layout

| Path | What it is |
|---|---|
| `android/` | The app: Kotlin, package `org.beachsync.proto`. AGP 8.7.3, Kotlin 2.4.20 (bare-kit-kotlin needs 2.3 or later), Gradle 8.11.1, compileSdk and targetSdk 36, minSdk 31, arm64 only. Release builds take unused code out (`app/shrink.pro`; nothing renamed or rewritten) and pack the native code: 32 MB. Jetpack Compose (and the AndroidX it needs) is allowed for screens only; the rest stays free of AndroidX. |
| `android/.../ui/` | Compose screens. `Theme.kt` uses `Tokens`, generated from `design/tokens.json` by the `generateTokens` Gradle task on every build; never copy token values by hand. The app opens on `NowPlaying.kt`; holding the station name, or a launch from the test scripts, opens `TestBench.kt`. `SettingsPage.kt` and `DetailScreens.kt` (Time signals, Stream gap, Event log) are built from the design, with parts that have no data left out. |
| `android/.../Flow.kt` | `ClockFit`, `FlowTime` (source choice, with 20%-better-for-10-s hysteresis), line fits, `GpsFitter`, `NtpFitter` |
| `android/.../Renderer.kt` | Tick and stream rendering, and the PI rate nudge that tracks the audio clock (±0.1% at most, jump if more than 20 ms out) |
| `android/.../Nudge.kt` | How a gap closes when flowtime moves: Auto, Manual, Go and the period. The audio thread only reads one immutable `NudgeState`. Plain Kotlin, tested in `simtest/`. |
| `android/.../Playout.kt` | The AudioTrack thread: output time stamps → flowtime at the ear → Renderer |
| `android/.../GpsTime.kt` | GnssClock → UTC−boot samples, with full tracking on |
| `android/.../NtpClient.kt` | SNTP to `ntp1`–`ntp3.npl.co.uk` every 16 s; `parseNtp` is pure |
| `android/.../StreamClient.kt` | Manifest and segment fetch into a lock-free ring |
| `android/.../OpusDecoder.kt`, `OpusBlock.kt` | Decode the 1 s Opus blocks on the stream thread, with Android's software decoder, before they reach the ring. `OpusBlock.kt` is plain Kotlin, tested in `simtest/`. |
| `android/.../LibraryPlan.kt`, `LibraryStore.kt` | The beta's library: one shared looping timeline, each file downloaded once, played from the phone through `StreamClient`'s ring. `LibraryPlan.kt` is plain Kotlin, tested in `simtest/`. |
| `android/.../FetchPlan.kt` | Which segment to fetch next, skipping any that can't arrive in time. Plain Kotlin, tested in `simtest/`. |
| `android/.../Calibration.kt` | The arithmetic for the latency table, earcup test and one pair in the speaker test (`handshake`). Plain Kotlin, tested in `simtest/`. |
| `android/.../EarcupTest.kt` | The earcup test's audio and the output's name, on its own threads and audio objects, only when no run is active. Results go to `earcup-results.csv` in the app's files, with why a test stopped (`EarcupStop`). It listens with the phone's own mic, also in a car. |
| `android/.../SpeakerPlan.kt`, `SpeakerTest.kt`, `ui/SpeakerTestPage.kt` | The speaker test for 2 to 8 phones: they click in turn at four pitches, all listen, and each gets its speaker's delay, compared pitch by pitch. Practice clicks over a quiet warm-up sound come first and don't count. The phones' clocks are compared directly over the Wi-Fi, never through NTP; every phone compares with every other (`settleClocks`), and satellites count only inside the Wi-Fi's limits. Who's here, how many and the results go over UDP and Pears (`pears/engine/room.js`, `pears/tools/room-test.js`), the clock comparison over UDP only. It finds differences only, so one phone must be known already (`LatencyTable`). Results go to `speaker-test.csv` on the phone that starts it. `SpeakerPlan.kt` is the sums and packets, plain Kotlin, tested in `simtest/`. |
| `android/.../PartyPlan.kt`, `Party.kt`, `ui/PartyHere.kt` | "Party here": the phones with Brocast in the same place, as a tile on Home and a page. Joining is by hand, or by finishing a speaker test together. Each says a few facts of itself every 2 s to phones on the same Wi-Fi (`pears/engine/room.js`), and compares its flowtime with each of theirs about every 10 s through their time servers (`PeerTime.gapTo`), logged in `party.csv`. Display only: it never moves a clock. `oddClock` names a clock that can't be right. `PartyPlan.kt` is the rules and messages, plain Kotlin, tested in `simtest/`. |
| `android/.../PlacingPlan.kt`, `ui/PlacingPicture.kt` | The pictures of where to put the phones, headphones, speaker or car before a calibration test, with each phone's name on it. Use `PlacingGuide` in any new test. `PlacingPlan.kt` picks the picture, its words and the places, plain Kotlin, tested in `simtest/`. |
| `android/.../FloodPlan.kt`, `ui/ClockFlood.kt`, `assets/flood.agsl` | "Time floods in" (Android 13): Home's clock and the lock page's Time dial fill with the colour of the source that feeds them, wherever the tiles sit. Ten looks and four speeds in Settings, Screen, Clock colours. `FloodPlan.kt` is the rules, plain Kotlin, tested in `simtest/`; the graphics chip draws, in bursts of about 3 s. It keeps still in Battery Saver, with No flashing, and for a minute after a sound gap. |
| `android/.../Session.kt` | One test run: wiring, the status panel, CSV logs |
| `android/.../SessionService.kt` | The foreground service that keeps a run alive off screen, with a plain notice and a Stop button. Never touches the audio thread. `LockPlayer.kt` (waiting, see `Waiting.kt`) puts the designed player on the lock screen and in the shade (`PlayerFace.kt`: its rules, plain Kotlin, tested in `simtest/`). |
| `android/.../CarPlan.kt`, `CarService.kt`, `CarLink.kt`, `Listening.kt`, `Saved.kt` | Brocast in Android Auto, and Play in the shade after Stop (`docs/car.md`; waiting, see `Waiting.kt`). `OnePlayer` is the one `MediaSession`. `Listening` starts the music with no screen: **anything MainActivity must do before a run goes there too.** `Saved` reads the settings a run needs. `CarPlan.kt` is the rules, plain Kotlin, tested in `simtest/`. |
| `android/.../EntryFade.kt`, `DockPlan.kt` | Home's Play lets the music in on a bar line, fading up over that bar. Volume only, from its own thread, never the timeline; it always ends at full volume. `DockPlan.kt` is the dock's rules, plain Kotlin, tested in `simtest/`. |
| `android/.../MeshFace.kt`, `ui/MeshMap.kt` | The compact Mesh card on Home (hand-off 81). `MeshFace.kt` is its rules, plain Kotlin, tested in `simtest/`. |
| `android/.../LockFace.kt`, `LockedActivity.kt`, `ui/LockedPage.kt` | Brocast over the lock screen (`docs/locked.md`; waiting, see `Waiting.kt`): a dial with four faces, quiet, stop, reactions, satellites. Gathers once a second at the lowest priority, draws nothing every frame (but for the Time dial's short floods), and keeps still once the sound has had a gap. Nothing private on it. `LockFace.kt` is the rules, plain Kotlin, tested in `simtest/`. |
| `android/.../Moon.kt`, `Tides.kt`, `SkyDay.kt`, `tools/tides/` | The moon, the tides near the phone (`docs/tides-research.md`) and all the Sky tile's figures (BL-156 to 158), with no network. No screen uses them yet. Show a tide's `credit` wherever the tide shows, and never store Canada's own tables in this repo. Plain Kotlin, tested in `simtest/` against the US Naval Observatory and NOAA. |
| `android/.../MessagePlan.kt`, `ui/OneThing.kt` | The one card and one page for every message (hand-off 97). Use `MessageCard` or `MessagePage` for any new message, and `TypeWordsPage` for the 24 words. `Notices` picks Home's one card. `MessagePlan.kt` is the rules, plain Kotlin, tested in `simtest/`. |
| `android/.../Adjudication.kt`, `ui/WhoSetsTime.kt` | Which source sets the time, and which would later (hand-off 96). Reads `FlowTime`, never changes it. `Adjudication.kt` is plain Kotlin, tested in `simtest/`. |
| `pears/engine/guard.js` | Stands in front of every message channel, ours and Hypercore's: register new ones with `guarded(…)`. After updating hypercore or protomux, run `pears/tools/hypercore-fuzz.js`. |
| `android/.../FitPlan.kt`, `ui/SnapHome.kt` | Home as a stack of whole tiles: where a swipe stops, what gives way so nothing hangs over the edge (gaps, size, a tile as a line), how far a swipe goes, tiles with a screen of their own. Stops are worked out once, off the main thread and never during a swipe; a moving tile is a finished picture. `FitPlan.kt` is the rules, plain Kotlin, tested in `simtest/`: long swipes alone must show every tile, there and back. |
| `android/.../ui/HomeLayout.kt`, `ui/TileStyles.kt`, `ui/FullTiles.kt`, `LookPlan.kt`, `ui/look/` | Four looks (Settings, Screen, Look), Full screen being the one below: Compact, V2.0 (the tiles tuned over months; phones that had Brocast keep it) and V3.0 (hand-offs 99 to 104, in `ui/look/`; new installs start with it; `STANDARD` and `CLEAN` in the code). The user keeps this switch for the whole project (27 Dec 2026): never remove a V2.0 screen because V3.0 has one. What a page says is worked out once and read by both looks (`SkyFacts`, `roundPlainly`, `rememberBeats`); the people pages' sentences are in `PeoplePlan.kt`, plain Kotlin, tested in `simtest/`. V3.0's sound pages: `SoundPlan.kt`, and `PencilPlan.kt` for the drawings (`tools/pencils/pack.py` packs them from `design/assets/bluetooth/`). No made-up figures in V3.0. In Arrange each tile has its own style, "Full screen" among them. **Improve the tuned tiles; never replace one without offering both.** Put a page's tile on Home at full screen with `FullPage`. |
| `ui/look/LookSettings.kt`, `ui/look/LookTools.kt`, `ui/look/LookRunATest.kt` | V3.0's Settings: ten lines with how each stands now, each opening a short page (hand-off 104). V2.0's is `SettingsPage.kt`: **a new setting goes in both.** `LookSettingsAt` remembers which page is open, so Back returns there. |
| `android/.../JumboPlan.kt`, `ui/JumboTiles.kt` | The Jumbo tiles (BL-248): every tile designed for a whole screen, or half of one with the phone on its side, one idea each, made of its own real figures. The look "Full screen" is Home made of them, with an arrangement of its own; in V2.0 and V3.0 they're a style in Arrange. `Jumbo(…)` is the frame: a picture from edge to edge, the answer large, the rest at the foot, or words beside the picture where it's low and wide; draw inside the `Clear` it hands you. A moving picture takes its time from `frames()`. `JumboCourt` is in `ui/WhoSetsTime.kt`. `JumboPlan.kt` is where things stand, plain Kotlin, tested in `simtest/`. |
| `android/.../ui/ClockFaces.kt` | Home's clock: five faces, sideways, round and round, each also for the whole screen. |
| `android/.../Events.kt` | The plain event log: detects changes in the app's counters on a low-priority thread, never the audio thread. Plain Kotlin, tested in `simtest/`. |
| `android/.../TestPlan.kt`, `TestRun.kt`, `ui/RunATest.kt` | Run a test (hand-off 79): what each test waits for and its verdict (plain Kotlin, tested in `simtest/`), the runner with the saved tests in `sessions/`, the screens. Clock trust has no audio thread. |
| `android/.../MainActivity.kt` | The screen |
| `android/.../PearsEngine.kt`, `Rpc.kt` | The Pears engine (`pears/host/worklet.js`, packed by the build; needs `npm install` in `pears/` once) in a bare-kit worklet. With a station key (bench, or `am start -n org.beachsync.proto/.AdbStart --es station <hex>`), it fetches the library over the mesh into `LibraryStore`'s folder instead of from the server. Receive-only on metered networks. |
| `server/beachsync_server.py` | The stream server (stdlib only). `--clicks` or `--source FILE` (needs ffmpeg). `--library DIR` plays what the upload page has put on air. Serves `/manifest.json`, `/seg/<n>.opus`, `/library.json`, `/file/<id>.opus` and `/on_air.opus`. Every transfer is compressed: no raw audio ever crosses a network. |
| `server/brocast_admin.py` | The upload page for test sets (stdlib, needs ffmpeg). No password, so only ever behind an SSH tunnel. `server/test_library.py` tests it with the stream server. |
| `server/dht/`, `server/Dockerfile.dht` | Reach the server by its ed25519 public key over HyperDHT: `gateway.js` on the server, `connect.js` as a test client. The key locates the server, so it stays out of this repo, like its address. |
| `measure/beachsync_measure.py` | Analyses a WAV recording (numpy). Modes: `ticks-stereo`, `ticks-tones`, `music-stereo`. |
| `measure/quicktest.py` | The acoustic two-phone test as one command: use this first. Phones stay silent until the test, then tick for about 10 s at five pitches, giving the gap at each. It logs to `measure/results.csv`, which git ignores. `measure/test_pattern.py` tests its analysis. |
| `measure/sync_proof.py` | The two-phone sync measurement for the released app, on whatever clock the phones have: ticks for 4 s every 50 s, heard by the laptop's microphones. `--prepare` is silent. Logs to `measure/sync-proof.csv`, which git ignores. |
| `measure/earcup_run.py` | Runs the earcup test over adb (10 s countdown, then about 15 s of clicks) and logs each result with the Bluetooth codec, adaptive-bitrate state and the headset's reported delay, to `measure/earcup-results.csv`, which git ignores. |
| `android/.../TickWindowReceiver.kt` | Starts and stops the tick pattern's sound over adb, for `quicktest.py`. Only adb can send it. |
| `simtest/SimTest.kt` | Desktop tests of the pure timing code. The commands are in its header. `testPatterns` finds regex patterns with a bare `{` or `}`, which Android refuses and the desktop accepts: escape them. |
| `simtest/run.sh`, `pears/tools/all-tests.sh`, `.github/workflows/checks.yml` | All desktop tests and all engine tests, each as one command; GitHub runs them and builds the app on every push |
| `android/.../ui/SharedStates.kt` | Every `object` that holds state the screens watch, made before the first screen: add a new one here, or a start can crash. simtest checks the list. |
| `android/.../StopPlan.kt`, `StopNews.kt`, `ui/StopPages.kt` | Reports of Brocast stopping by itself: written on the phone as it happens or read from Android's own record at the next start, shown on Home, sent only by the listener. `StopPlan.clean` takes private things out: add to it when a new kind could get in. `adb shell am crash org.beachsync.proto` makes one. `StopPlan.kt` is plain Kotlin, tested in `simtest/`. |
| `android/.../PrivacyPlan.kt`, `ui/LeavesPhone.kt` | "What leaves this phone" (Settings): who sees what, from the settings as they are. Add a row with anything new that sends or asks for something. Plain Kotlin, tested in `simtest/`. |
| `android/.../ReactLog.kt` | Reactions sent and seen, in `reactions.csv` on the phone (Test features only): who from, how many phones it went to, times passed on, how long it took. Compare the files of two phones to see what got through. |
| `android/.../CsvLog.kt`, `LogPlan.kt`, `Logs.kt` | Logs: a full phone ends the log and never the music, long runs thin out after 12 hours, old runs go after a month or 40 MB unless Test features is on. `simtest` writes to `/dev/full`. |
| `android/.../OwnStation.kt`, `SetMaker.kt`, `Resample.kt`, `ui/OwnStationScreen.kt`, `ui/OwnPictures.kt`, `ui/look/LookStation.kt` | A station made on a phone (`docs/phone-station.md`): files to 1 s Opus blocks, photos, name, 24 words, publishing. `OwnStationPlan.kt` is the rules, plain Kotlin, tested in `simtest/`. Everything here must be in both looks. |
| `android/.../Handover.kt`, `CoHostPlan.kt`, `ui/CoHostPages.kt`, `pears/engine/handover.js` | A co-host: the station given to a friend's phone (`docs/phone-station.md`). The code only connects the phones; the key crosses once four digits are right. Never log event 117: it may hold the key. `CoHostPlan.kt` is the words, plain Kotlin, tested in `simtest/`. |
| `android/.../HidePlan.kt`, `HiddenStations.kt` | Stations a listener has hidden (question 18): gone from this phone's lists and not passed on, sent to the engine with the blocked listeners. A station chosen by its code is shown again. `HidePlan.kt` is plain Kotlin, tested in `simtest/`; `pears/tools/directory-test.js` tests the engine's half. |
| `android/.../MovePlan.kt`, `MoveOut.kt`, `MoveIn.kt`, `MoveActivity.kt`, `ui/MovePages.kt` | Moving to a new app id (`docs/moving.md`): the old app stops for good and hands over the name, station, settings and music. **Anything new that starts by itself (a job, a receiver, a service) must do nothing when `Moved.shut` or `MoveIn.due`.** A new secret or a new folder outside `filesDir` needs a line there. `MovePlan.kt` is plain Kotlin, tested in `simtest/`. |
| `android/.../PosterPlan.kt`, `ui/Poster.kt` | The poster for social media. `PosterPlan.kt` is what it says and how its lines fall, plain Kotlin, tested in `simtest/`. |
| `pears/keeper/`, `pears/host/node.js`, `docs/keeper.md` | The keeper (BL-256): `node keeper/keep.js "brocast://station/…"` on any computer keeps a station on air while its phone is off. The app's own engine on Node, with the public link only. `keeper/plan.js` is its rules and words; `tools/keep-test.js` tests all of it. In the app, `ui/KeeperPage.kt` gives the line to type, with the station's link in it. |
| `docs/keeping-a-station-on-air.md` | What keeps a phone's station going when the phone is off: a second phone, a keeper, a rented server, with prices |
| `android/.../ui/Waiting.kt`, `docs/test-features.md` | One app, not two (question 38): what has passed is everybody's app; the five pieces still waiting for a check are listed in `Waiting.kt`. **A new feature never asks `TestFeatures.on`:** it goes straight into the app, or gets a line in `Waiting.kt`. Test features is for developers only. |
| `docs/iphone-route.md` | Which way to an iPhone app: what is known, and the two-week trial that would decide it (question 41) |
| `docs/speaker-path.md` | What moves a phone's sound path (the Pixel's 20 ms, 26 Dec 2026), what the app notices, and the fix waiting for a decision |
| `docs/test-guide.md` | The human test guide, from build to results |

## Status

What's been verified, which happened before this repo reached this machine:

- All app sources compile with no warnings, using kotlinc 2.4.20 (`~/kotlinc-2.4.20/kotlinc`) against `android-35.jar`.
- `simtest` passes:
  - NTP parsing is exact to 1 ns.
  - The GPS fit tracks to within 23 ns and recovers drift to within 0.0001 ppm.
  - The playout loop settles at 2–3 µs with a ±80 ppm audio clock.
- The server and the measure script work against synthetic recordings.

Since then, on this machine, in `app/` (the main repo, renamed from beachsync-prototype on 7 Dec), on branch `prototype-work-2026-11-02`. The Claude Sheet "Brocast product backlog" is the master list of work and status; `docs/work-queue.md` holds queued tests. `simtest` passed 264 checks on 5 Dec (555 replays on 6 Dec). The 2 Nov results:

- `./gradlew assembleDebug` builds, and `simtest` passes 215 checks (4 Nov 2026; kotlinc is Kotlin 2.4.20 at `~/kotlinc-2.4.20/kotlinc`). `simtest` needs the files in its header, including `Events.kt`, `Nudge.kt`, `LibraryPlan.kt` and the Beat files, but not `BeatTrack.kt`; `simtest` needs `simtest/Stubs.kt` too; screens need Gradle, because of the Compose plugin.
- `simtest` now settles at about 2.5 µs with a 3 s tracking period, and about 7 µs rms with ±200 µs of stamp jitter.
- Real music ran from the test server to the Pixel for 36 minutes on 2 Nov 2026, before the foreground service existed. Leaving the app froze it, and walking out of Wi-Fi range caused two silences of about 2 minutes.

- An acoustic tick test on 2 Nov 2026, through both speakers beside a laptop microphone, on GPS at ±0.2 ms with no lag set, found the Galaxy about 19 ms behind the Pixel and steady to about 0.15 ms. Swapping the pitches flipped the sign. The speaker path is the likely cause, but that isn't proven yet.

What's never been done:

- **A two-phone sync measurement on the rig.** The app has run on the Pixel 10 Pro alone (2 Nov 2026, tick mode, speaker, 11 minutes): Gold GPS, no underruns or jumps. The rate nudge has closed one real gap. The satellites switch and Silver link have only run in simulation.

Don't change timing behaviour to make a build pass.

## This machine

- It runs Debian 13. Its JDK is probably 21, which Gradle 8.11.1 and AGP 8.7.3 both accept. Debian 13 doesn't ship openjdk-17.
- `~/Android` and `~/.android` exist, so the SDK is probably at `~/Android/Sdk`. Write `sdk.dir=<path>` into `android/local.properties`.
- File copying may have dropped the executable bit, so run `chmod +x android/gradlew` first.
- `-Pplay` builds the Google Play edition: `src/play/AndroidManifest.xml` takes permissions out and `BuildConfig.PLAY` hides what needed them. Check both when a permission or a plain-http address is added.
- **An APK for GitHub or anyone else: `./gradlew assembleRelease -Ppublic`, then `tools/release-scan.py <apk>`.** Without `-Ppublic` the APK holds the web player's address and the news feed's key from `local.properties`, and anyone can read them out (the releases of 2 and 8 Dec 2026 did). The builds for the user's own phones go without it. Then `tools/publish-release.sh NOTES.md`, which checks all of it and publishes with `--publish`: tag `v` and the app's version name (three numbers), one APK, `code` in `android/version.properties` one higher. Obtainium needs that shape (`tools/obtainium-check.py`): it orders releases by the number in the tag, so dated tags stay marked as pre-releases.
- The build stops on `NewApi`: a call newer than Android 12 crashed the Moto twice (26 Dec 2026) and the compiler says nothing.
- Build with `cd android && ./gradlew assembleDebug`. The APK lands at `app/build/outputs/apk/debug/app-debug.apk`.
- For tests over mobile data, the server runs as the `brocast-test` and `brocast-admin` containers on a test VM (`http://<server-ip>:8765`). That VM also runs other services, so keep the limits in `docs/test-guide.md`, stop `brocast-test` between tests, never publish the upload page's port, and change nothing else there. This repo is public, so the server's address, login and key names stay out of it.

## The test rig

| Phone | Model | Connection |
|---|---|---|
| A | Galaxy A16 | Through a USB-C-to-3.5 mm adapter and cable, white plug into the interface's **left** line input |
| B | Pixel 10 Pro | The same way, white plug into the **right** input |

- Neither phone has a headphone jack.
- Both red plugs are left unplugged.
- The USB audio interface (for example a Behringer UCA222) connects to this machine. Record with `arecord -D plughw:<card>,0 -f S16_LE -r 48000 -c 2`.
- Installing the app uses each phone's USB-C port, so install before fitting the adapters.

## First jobs

1. Build the app and fix any build errors.
2. Help install it on both phones with `adb`.
3. Walk through the tests in `docs/test-guide.md` §5, then run the measure script.
4. Read the phones' logs (`adb pull /sdcard/Android/data/org.beachsync.proto/files/`) with the measure output, and explain the gaps:
   - The mean is a steady offset.
   - The standard deviation is jitter.
   - Check against `status.csv`: source, error, stamp jitter, position error and nudge.

If a result suggests a design change, say so plainly, so the design doc can be updated to match.

Backlog: start on the Agents tab of the backlog Sheet (https://claude.ai/artifact/77Tvsn6EVrmurxeq31Kocg); without the connector, ~/Documents/brocast/backlog/README.md.
