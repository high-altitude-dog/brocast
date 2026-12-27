# Moving to a new app id (BL-252, R10)

Built 27 Dec 2026, **never run on a phone.** The id of the app is still `org.beachsync.proto`. Android sees a new id as a new app, so the old one has to hand over what is the listener's: name, own station, settings, layout, measured delays, moments and music. Both halves are in every build from now on; a build under another id does the rest.

**The one rule:** a name and a station are never on the air from both apps. Two phones with one name confuse the mesh, and two copies of a station's set list spoil it for good.

## What the listener sees

1. They install the new Brocast beside the old one and open it: "Carry on as you?" with Move everything or Start fresh.
2. The old one stops. Name, settings, station and moments are copied (seconds), then the music moves, set by set (minutes).
3. The new one starts as the same listener, with the same stations and the same Home. Android asks for location, notices and the microphone again: it does so for every app.
4. The old one shows only "Brocast has moved", with Open Brocast and Remove this one.

Nothing leaves the phone, and no folder has to be picked.

## How it works

| Stage | New app (`MoveIn.kt`) | Old app (`MoveOut.kt`) | If it breaks off here |
|---|---|---|---|
| ASK | Finds the old app: same signature, and it knows how to move. If it's too old for that, or doesn't answer, the page says so: nobody starts afresh without choosing to | As ever | Asked again at the next start |
| COPY | `begin`, waits for the old process to end, then copies private files, settings and moments to a folder of its own; the two secrets come in memory and are sealed at once | GOING: its process ends, and the next one starts nothing. "Go on here instead" is still possible | Begins again from nothing. A stop on either side undoes it |
| PLACE | `commit`, then puts the copies in their places | GONE, for good | Goes on from where it was |
| MUSIC | Copies a set, says `took`, renames its copy | Deletes that set | Goes on with the next set |
| DONE | An ordinary start | Only its last page | |

- **Who may ask:** any app can call `MoveOut`; it answers only one signed with the same key (`checkSignatures`), and only once it has stopped.
- **The mesh store** goes without `CORESTORE`. That file ties the store to its place on the disk, so that nobody runs a copy by mistake: with it a copy is refused, without it the new app makes its own (`pears/tools/own-station-test.js` part E).
- **The music** ends up in Documents/Brocast, or in the app's own folder if that's where it was. A folder the listener picked, and All files access, were given to the old app only.
- **Logs stay behind** and go when the old app is removed.

`MovePlan.kt` is what goes and what the pages say, plain Kotlin, tested in `simtest/`.

## Building and trying it

`./gradlew assembleRelease -PappId=<new id>` builds the new app. `-PmoveFrom=<id>` changes the one it takes over from, so a trial needn't touch anybody's real Brocast: build one app under a trial id, and a second under another that takes over from the first.

Try, in this order: a listener with music, a listener with a station of their own (it must publish again afterwards), a stop on each side while copying, the app ended by force in each stage, a phone with little room.

## Before the new id is used

- Choose it (questions 50 and R10). It can never change again.
- **Google Play must sign with our own release key** (choose "use your own key" when the app is made there). With a key of Google's making, no phone could move from the GitHub edition to the Play one, nor update from one to the other.
- Commands with `org.beachsync.proto/.AdbStart` become `<new id>/org.beachsync.proto.AdbStart`, and logs are in the new id's folder: `measure/`, `tools/`, `docs/`.
- Obtainium sees a new app: say so in the release notes, and keep the old id's last release up with this in it.

## The files' folders, on the same day (BL-254)

230 files lie in three folders today. Their folders have to match their package names, so both change once, with the id: `git mv`, `package` and `import` lines, nothing else. Proof that nothing changed: the tests, and the same `classes.dex` apart from the names.

| Folder | What goes there |
|---|---|
| (top) | The way from the time to the ear, and nothing else: Flow, Nudge, Renderer, Playout, Session, StreamClient, OpusDecoder, OpusBlock, LibraryPlan, LibraryStore, FetchPlan, Woofer, SpeakerGuard. It moves last and alone |
| `time/` | Satellites, internet, nearby, hold: GpsTime, Ntp…, Peer…, Hold…, Orbit…, Tel…, Adjudication, ClockRound |
| `sound/` | Calibration, the earcup and speaker tests, outputs, bass |
| `beats/` | Beat…, Set…, DockPlan |
| `mesh/` | PearsEngine, Rpc, stations and people, names and secrets, privacy, party |
| `station/` | A station of one's own: OwnStation…, SetMaker, Handover, CoHostPlan, PosterPlan |
| `away/` | With the screen off or elsewhere: SessionService, Lock…, Car…, Listening |
| `sky/` | Moon, Sun, Tides, SkyDay, SatFacts |
| `app/` | Starting, moving, logs, stop reports, messages, cards, looks, tests |
| `ui/`, `ui/look/` | The same subjects again, under each look |

`simtest/SimTest.kt` line 4 lists files by path. So do `visualiser/tools/beats/build.sh` (BeatGrid, SetBeats) and `web/tools/vectors/run.sh` (Flow, Renderer, NtpClient, CsvLog, OpusBlock, LibraryPlan): tell those sessions first.

