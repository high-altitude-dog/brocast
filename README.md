# Brocast

**Every phone, the same beat, the same instant.**

Brocast is an Android app that plays the same music at the same instant on every phone. All phones follow a shared clock, called flowtime, taken from GPS satellites or from NTP. Use it as a 24-hour radio or as a silent disco with no limit on size or distance. The first channel is electronic dance music sets.

**Product backlog: what's built, what's next.** See [BACKLOG.md](BACKLOG.md), a read-only list of every planned item, sorted by how soon it can ship.

Brocast needs no Google Play services. It works on de-Googled phones.

https://github.com/user-attachments/assets/e1001f2a-a013-4da0-9e47-c0a19409fdb3


<table>
<tr>
<td align="center" valign="top"><img src="docs/images/screens/home.png" width="220" alt="Home: the shared clock and the player"><br><sub>Home: the shared clock and the player</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/set-list.png" width="220" alt="The set list, the same for everyone"><br><sub>The set list, the same for everyone</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/channel-left-right-stereo.png" width="220" alt="This phone plays Left, Right or Stereo"><br><sub>This phone plays Left, Right or Stereo</sub></td>
</tr>
</table>

## Why Pears

Sets reach phones over the [Pears](https://pears.com) peer-to-peer stack from Holepunch: Hyperswarm and HyperDHT to find peers, Corestore and Hypercore to store and share the files, and bare-kit to run it all on Android.

- **No cost per listener.** Listeners pass sets on to each other, so there is no server bandwidth bill that grows with the audience. Millions of listeners become affordable.
- **Works on a LAN with no internet.** Phones on the same network find each other and share sets directly.
- **A signed catalog.** Every block is checked against the station's key, so nobody can inject audio into a station.
- **No central server to shut down.** Stations are found by key, not by server address. There are no accounts.
- **Phones keep playing without the station.** Once a phone has the sets, it plays them with no network at all, and listeners can keep passing them on.

## Multi-room audio from old phones

Two or more old Android phones make a synchronised multi-room or stereo system. Plug each phone into a wired speaker (USB-C or 3.5 mm), or pair it with a Bluetooth speaker. The result rivals proprietary systems such as Sonos, at a fraction of the cost.

- **Left, Right or Stereo.** Hold the channel chip on the player to choose. There is no pairing: each phone plays its own channel against flowtime, so the phones stay together without a link between them.
- **Delay calibration for each device.** Bluetooth and codec latency differ from speaker to speaker. Calibration measures the delay of each output, so every room lines up.

### A labyrinth speaker you can print

A labyrinth (transmission-line) speaker folds a long sound path inside a small box. That gives deep bass from a compact cabinet. You can 3D-print the cabinets and put an old phone behind each one.

<table>
<tr>
<td align="center"><img src="docs/images/speakers/maze.jpg" width="400" alt="A blue 3D-printed labyrinth speaker with the side open to show the folded path"></td>
<td align="center"><img src="docs/images/speakers/maze-speaker-box.jpg" width="400" alt="A grey 3D-printed labyrinth speaker box with the folded path visible beside the driver"></td>
</tr>
</table>

[3D-printable labyrinth speaker on MakerWorld](https://makerworld.com/en/models/1021712-labyrinth-speaker#profileId-1003195)

## How it works

**One shared clock.** Every phone works out flowtime, a precise shared timeline, and plays each part of the stream at its flowtime. Flowtime comes from two sources:

- **Satellites (GPS).** The phone reads time straight from GNSS satellites. The more satellites in view, the tighter the sync, and the app shows it tightening.
- **NTP, benchmarked to the UK National Physical Laboratory (NPL) in Teddington.** The default for phones without GPS, and for anyone who turns satellites off for privacy. Listeners can switch "Use satellites" on or off at any point, even mid-song.

**Hardware delay compensation.** Sound takes a different time to leave different devices. The app measures and corrects for it:

- the phone's built-in speaker
- wired headphones and external speakers
- Bluetooth headphones and speakers, including codec-dependent delay (LDAC, SBC and AAC differ by tens of milliseconds)

Calibration screens measure the delay of your own device. Results can be shared so other listeners with the same gear get a head start. Sharing is on by default and off in Privacy mode.

**Drift correction.** The player continuously nudges its playback rate so it stays locked to flowtime without audible glitches.

**Delivery.** Sets are compressed (Opus), downloaded once and played locally in sync with flowtime. The Pears mesh shares the files between phones, over direct phone-to-phone links and across the internet. Each block is checked against the station's signed catalog. Sets already on a phone are not downloaded again.

## Screenshots

<table>
<tr>
<td align="center" valign="top"><img src="docs/images/screens/time-signals.png" width="220" alt="Time signals: satellites, NTP and the clock diagnosis"><br><sub>Time signals: satellites, NTP and the clock diagnosis</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/satellites.png" width="220" alt="Satellites: your chip and your sky"><br><sub>Satellites: your chip and your sky</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/ntp-servers.png" width="220" alt="NTP servers compared against the clock in use"><br><sub>NTP servers compared against the clock in use</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/calibration.png" width="220" alt="Calibration: the delay of your speaker or headphones"><br><sub>Calibration: the delay of your speaker or headphones</sub></td>
</tr>
<tr>
<td align="center" valign="top"><img src="docs/images/screens/stereo-pair.png" width="220" alt="Stereo: no pairing, each phone plays its own channel"><br><sub>Stereo: no pairing, each phone plays its own channel</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/swarm.png" width="220" alt="Swarm: music passed on to other listeners"><br><sub>Swarm: music passed on to other listeners</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/mesh-status.png" width="220" alt="Mesh status: playing from listeners"><br><sub>Mesh status: playing from listeners</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/kept-sets.png" width="220" alt="Kept: every set stored and verified on the phone"><br><sub>Kept: every set stored and verified on the phone</sub></td>
</tr>
<tr>
<td align="center" valign="top"><img src="docs/images/screens/kept-library.png" width="220" alt="Kept sets in detail, playable offline"><br><sub>Kept sets in detail, playable offline</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/all-sets.png" width="220" alt="All sets in the library"><br><sub>All sets in the library</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/settings.png" width="220" alt="Settings: satellites, privacy and reactions"><br><sub>Settings: satellites, privacy and reactions</sub></td>
<td align="center" valign="top"><img src="docs/images/screens/settings-delivery.png" width="220" alt="Settings: delivery and the music folder"><br><sub>Settings: delivery and the music folder</sub></td>
</tr>
</table>

## Repository

| Folder | What it is |
|---|---|
| `android/` | The Android app (Kotlin, Jetpack Compose) |
| `pears/` | The Pears mesh engine (sets, visuals and artist photos between phones) and the station tool |
| `server/` | The stream server and library tools |
| `measure/` | Scripts that measure how far apart phones play the same sound |
| `simtest/` | Desktop tests of the app's timing code |
| `design/` | Screen designs and hand-offs |
| `docs/` | Design notes and the [test guide](docs/prototype-test-guide.md), which covers measuring sync on real hardware |

## Licence

MIT. See [LICENSE](LICENSE).

The app's IP-to-country table (`android/app/src/main/assets/countries-v4.bin`, built by `pears/tools/country-table.js`) comes from [IP Geolocation by DB-IP](https://db-ip.com), licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

## Install and build

### Download and install the APK

You need an Android phone running Android 12 or later, with an arm64 processor.

1. On the phone, open <https://github.com/high-altitude-dog/brocast/releases/latest> and download the `.apk` asset.
2. When asked, allow "install unknown apps" for your browser, then install the file.
3. Updates install over the previous version and keep the sets already on the phone.
4. Open Brocast, tap **Find**, then **Scan a code**, and scan a station's QR code. The station's sets, visuals and artist photos arrive over the Pears mesh.

On Wi-Fi that blocks device-to-device traffic (many guest and public networks), the phone can only reach the station if the QR carries a relay key.

### Build from source (optional)

You need:

- JDK 17 or later (21 works)
- the Android SDK with platform 36 and build-tools
- Node.js and npm
- Python 3 and git (the build uses them for a small download and for the visualiser page)

```
git clone https://github.com/high-altitude-dog/brocast.git
cd brocast/pears
npm install          # once; the build packs the Pears engine with bare-pack and bare-link
cd ../android
chmod +x gradlew
echo "sdk.dir=<path to your Android SDK>" > local.properties
./gradlew assembleDebug
```

The APK is `app/build/outputs/apk/debug/app-debug.apk`. Install it with:

```
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Notes:

- The visualiser page is bundled from a sibling `../visualiser` checkout (next to this repository) if one is present. A debug build skips it when it is missing. A release build requires it.
- Release builds are signed with the debug key unless `brocastReleaseStore`, `brocastReleaseAlias` and `brocastReleasePassword` are set in `~/.gradle/gradle.properties`.
- The build fetches one NDK C++ runtime file (about 1.8 MB) over the network.
- The first build also downloads Gradle and the Android plugins, which takes a few minutes.
