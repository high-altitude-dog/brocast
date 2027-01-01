# Brocast

**The name is Brocast.** Never "Beach Sync", "beachsync" or "prototype" for anything new: a file, a branch, a tag, a text, a log (user, 7 and 27 Dec 2026). What still has the old name because changing it costs something: the app's id `org.beachsync.proto` (a new id is a new app: the music in Documents/Brocast stays, but each phone's own name key, a station made on it, the settings, the layout and the measured delays need a hand-over from the old app first: `docs/moving.md`; R10), two scripts and the branch.

Brocast is a 24-hour radio station and silent discos on many beaches, on one system. It is no longer simply a streaming app: it plays pre-downloaded sets and tracks in sync with flowtime, with the files meant to reach phones over a Pears mesh of local-network, phone-to-phone and internet peers. Every listener hears the same audio at exactly the same instant, on Android phones with no local hardware. Teddington NPL time is the master timekeeper, reached through each phone's GPS, and everything else is non-geographic. The target is millions of listeners with no per-listener traffic cost to the host. The full design is in `docs/design.md`, a snapshot of the living design doc (<https://claude.ai/artifact/1qiZnSEZMoea8ch2Uhe8MV>). The snapshot has no diagrams.

## The one rule

The whole point is to drive the spread of when listeners hear each sound to near zero. Keep the timing path lean:

- **No allocation, locks, logging, I/O or binder-heavy calls** inside `Playout.run()`'s loop or anywhere in `Renderer`.
- **`Flow.kt` and `Renderer.kt` stay plain Kotlin,** with no `android.*` imports, so `simtest/` can test them on a desktop.
- **Flag any change that could add jitter or bias to heard time** before making it.

Compose screens follow the same rule. They run on the UI thread, read state the timing code already publishes, and never call into the audio thread.

## Rules for every change

- **Rules live in plain Kotlin.** What a screen says and decides goes in a `…Plan.kt` with no `android.*`, tested in `simtest/`. Screens only show it.
- **Two looks.** A new setting or page goes in V2.0 (`ui/`) and in V3.0 (`ui/look/`). Never remove a V2.0 screen because V3.0 has one. Improve the tuned tiles; never replace one without offering both.
- **Keet is in every look of React and in every player, always** (user, 31 Dec 2026), with or without a chat room: `KeetBird` or `KeetLine` (`ui/KeetChat.kt`). `testKeet` in `simtest/` guards it. Start a station with its `--chat` link, or the button has no room to open.
- **Every tile, card, page and sheet has a name** in `NamePlan.kt`, those inside a page too ("Time signals, Sky"): `Card` asks for it. A tile drawn by hand gets `Modifier.nameTag(…)`.
- **One app.** A new feature never asks `TestFeatures.on`: it goes straight into the app, or gets a line in `ui/Waiting.kt`.
- **Messages** use `MessageCard` or `MessagePage` (`ui/OneThing.kt`): never two filled buttons, red, or the word "error".
- **A new `object` with state that screens watch** goes in `ui/SharedStates.kt`, or a start can crash.
- **What MainActivity must do before a run** also goes in `Listening.kt`, which starts the music with no screen.
- **What starts by itself** (a job, a receiver, a service) does nothing when `Moved.shut` or `MoveIn.due`.
- **What sends or asks for something** gets a row in `PrivacyPlan.kt`.
- **A new message channel in the engine** is registered with `guarded(…)`.
- **No raw audio over any network,** no Google Play services, no secret in a log. Escape a bare `{` or `}` in a regex: Android refuses it and the desktop doesn't.

## Layout

| Path | What it is | Its own guide |
|---|---|---|
| `android/` | The app: Kotlin and Compose, package `org.beachsync.proto` | **`android/CLAUDE.md`: read it before you change the app** |
| `pears/` | The engine: the mesh, stations, the keeper, their tests | `pears/CLAUDE.md` |
| `relay/` | Reads a station's Keet room, for listeners to read in Brocast | `docs/keet-relay.md` |
| `server/` | The test server and the upload page | `server/CLAUDE.md` |
| `measure/` | Measuring phones by sound or adb, and the test rig | `measure/CLAUDE.md` |
| `tools/` | Releases, checks before one, drawings, tides | each script's header |
| `design/` | Claude Desktop's hand-offs | below |
| `simtest/SimTest.kt` | Desktop tests of the pure timing code. The commands are in its header. `testPatterns` finds regex patterns with a bare `{` or `}`, which Android refuses and the desktop accepts: escape them. | |
| `docs/keeping-a-station-on-air.md` | What keeps a phone's station going when the phone is off: a second phone, a keeper, a rented server, with prices | |
| `docs/iphone-route.md` | Which way to an iPhone app: what is known, and the two-week trial that would decide it (question 41) | |
| `docs/speaker-path.md` | What moves a phone's sound path (the Pixel's 20 ms, 26 Dec 2026), what the app notices, and the fix waiting for a decision | |
| `docs/test-guide.md` | The human test guide, from build to results | |
| `docs/history-2026-11.md` | How it stood at the start | |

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

## Where things stand

The Claude Sheet "Brocast product backlog" is the master list of work and status; `docs/work-queue.md` holds queued tests; `docs/test-features.md` says what waits for a check. Backlog: start on the Agents tab of the backlog Sheet (https://claude.ai/artifact/77Tvsn6EVrmurxeq31Kocg); without the connector, ~/Documents/brocast/backlog/README.md.

Don't change timing behaviour to make a build pass.

**All desktop tests:** `bash simtest/run.sh ~/kotlinc-2.4.20/kotlinc ~/Android/Sdk/platforms/android-35/android.jar <scratch folder>`. The list of files it compiles is in `simtest/SimTest.kt`'s header.

## This machine

- It runs Debian 13. Its JDK is probably 21, which Gradle 8.11.1 and AGP 8.7.3 both accept. Debian 13 doesn't ship openjdk-17.
- `~/Android` and `~/.android` exist, so the SDK is probably at `~/Android/Sdk`. Write `sdk.dir=<path>` into `android/local.properties`.
- File copying may have dropped the executable bit, so run `chmod +x android/gradlew` first.
- `-Pplay` builds the Google Play edition: `src/play/AndroidManifest.xml` takes permissions out and `BuildConfig.PLAY` hides what needed them. Check both when a permission or a plain-http address is added.
- **An APK for GitHub or anyone else: `./gradlew assembleRelease -Ppublic`, then `tools/release-scan.py <apk>`.** Without `-Ppublic` the APK holds the web player's address and the news feed's key from `local.properties`, and anyone can read them out (the releases of 2 and 8 Dec 2026 did). The builds for the user's own phones go without it. Then `tools/publish-release.sh NOTES.md`, which checks all of it and publishes with `--publish`: tag `v` and the app's version name (three numbers), one APK, `code` in `android/version.properties` one higher. Obtainium needs that shape (`tools/obtainium-check.py`): it orders releases by the number in the tag, so dated tags stay marked as pre-releases.
- The build stops on `NewApi`: a call newer than Android 12 crashed the Moto twice (26 Dec 2026) and the compiler says nothing.
- Build with `cd android && ./gradlew assembleDebug`. The APK lands at `app/build/outputs/apk/debug/app-debug.apk`.
- For tests over mobile data, the server runs as the `brocast-test` and `brocast-admin` containers on a test VM (`http://<server-ip>:8765`). That VM also runs other services, so keep the limits in `docs/test-guide.md`, stop `brocast-test` between tests, never publish the upload page's port, and change nothing else there. This repo is public, so the server's address, login and key names stay out of it.
