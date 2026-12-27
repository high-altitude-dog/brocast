<p align="center"><img src="docs/logo.svg" width="72" alt="Brocast logo"></p>

<h1 align="center">Brocast</h1>

<p align="center"><b>Every phone, the same beat, the same instant.</b><br>
A phone-only silent disco and 24-hour radio: Android phones play the same music in sync from a shared clock, and pass it to each other over a peer-to-peer mesh.</p>

<p align="center"><sub>Status: works on real phones, in testing, APKs on <a href="https://github.com/high-altitude-dog/brocast/releases/latest">Releases</a>; screens shown are the current designs.</sub></p>

<p align="center">
<a href="https://high-altitude-dog.github.io/brocast/"><b>▶ Open the interactive tour</b></a> ·
<a href="#features">Features</a> ·
<a href="#how-it-works">How it works</a> ·
<a href="#status">Status</a> ·
<a href="#repository">Tech</a>
</p>

<p align="center">
<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22org.beachsync.proto%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fhigh-altitude-dog%2Fbrocast%22%2C%22author%22%3A%22high-altitude-dog%22%2C%22name%22%3A%22Brocast%22%7D"><img src="docs/readme/badge_obtainium.png" height="48" alt="Get it on Obtainium"></a><br>
<sub>or <a href="https://github.com/high-altitude-dog/brocast/releases/latest">download the APK</a> · Android 12 or later, arm64 · <a href="#install-and-build">how to install</a></sub>
</p>

<p align="center"><a href="https://high-altitude-dog.github.io/brocast/"><img src="docs/readme/hero.gif" width="718" alt="Brocast screens cycling: listening, finding a station, the shared clock and sky, reactions, speaker channels, the web player"></a></p>

Brocast is an Android app that plays the same music at the same instant on every phone. All phones follow a shared clock, called flowtime, taken from GPS satellites or from NTP. Use it as a 24-hour radio or as a silent disco with no limit on size or distance. The first channel is electronic dance music sets.

Brocast needs no Google Play services. It works on de-Googled phones.

**Product backlog: what's built, what's next.** See [BACKLOG.md](BACKLOG.md), a read-only list of every planned item, sorted by how soon it can ship.

https://github.com/user-attachments/assets/b560f812-8816-4627-9f61-e0a337631278

<details>
<summary><b>Background</b></summary>

A silent disco needs headphones, a transmitter and a crowd in one place. Streaming radio needs servers whose bill grows with every listener. Brocast does neither: every listener's phone is the receiver, the speaker driver and part of the distribution network. Phones follow one shared clock, called flowtime, so a crowd on a beach, a pair of old phones used as stereo speakers, and a listener on another continent all hear the same beat at the same instant. The first channel is electronic dance music sets.
</details>

<details>
<summary><b>Objectives</b></summary>

- Phones play within a few milliseconds of each other, wherever they are.
- No cost per listener: listeners pass the music on, so a station can reach a very large audience on a small budget.
- Keep playing with no internet: on one Wi-Fi, by satellite time, or from what the phone has already kept.
- Anyone can start a station from a phone, with no account.
- Turn old phones into a synchronised multi-room or stereo speaker system, for example behind a [3D-printable labyrinth speaker](https://makerworld.com/en/models/1021712-labyrinth-speaker).
</details>

<details>
<summary><b>Scope</b></summary>

**In scope**
- Android app: listen, find and share stations, start a station, kept sets, reactions, calibration, Left / Right / Stereo / Woofer channels.
- The shared clock from GPS satellites, internet time (NTP) and holdover.
- The Pears peer-to-peer mesh for sets, visuals and catalogs; optional HTTPS fallback (Blossom).
- A web player for people without the app.

**Out of scope (for now)**
- iPhone app.
- Live microphone or DJ input; Brocast plays prepared sets.
- Accounts, payments, advertising and analytics.
</details>

<details>
<summary><b>Constraints and principles</b></summary>

- **Non-commercial and open source** (MIT).
- **Private by default:** no accounts; a station's or listener's identity is a key made on the phone; Privacy mode turns satellites and sharing off.
- **No Google Play services**, so it runs on de-Googled phones.
- **Signed content:** every block is checked against the station's key, so nobody can inject audio.
- **No central server to shut down:** stations are found by key, not by address.
- **Honest about accuracy:** the app shows how sure the clock is and where it came from.
</details>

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

```
  station phone ──signs──▶ catalog + 1 s Opus blocks
        │
        ▼  Hyperswarm / HyperDHT (direct · hole-punch · relay)
  listener ◀──▶ listener ◀──▶ listener ◀──▶ web player
        │            │            │
        ▼            ▼            ▼
  flowtime = GPS │ NTP overlap │ holdover   →  play block N at its time,
                                              minus this speaker's delay
```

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

## Features

Items marked * are designed (see the tour) but not yet built in the app.

| Listen | Clock and mesh | Host and speakers |
|---|---|---|
| Same beat on every phone, within milliseconds | Flowtime from GPS, internet time or holdover | Start a station from MP3 or Opus files in four taps* |
| Enter the set on the next bar line | Live sky of satellites, even on internet time | No account: the phone makes its own key and 3-word name |
| Set list and beat counter for everyone | Every clock compared in Clock diagnosis | Share by QR or link, or a printable sticker* |
| Silent reactions that land on the beat | Find stations on the mesh or by QR | Co-hosts* and optional HTTPS fallback servers* |
| Kept sets play offline, verified | Listeners pass music on; station can go offline | Left, Right, Stereo or Woofer per phone |
| Web player for people without the app | Pass a set to the next person with no internet | Speaker and Bluetooth delay calibration |

<p align="center"><a href="https://high-altitude-dog.github.io/brocast/"><img src="docs/readme/mosaic.jpg" alt="All the phone screens in the tour, in two rows"></a></p>

## Repository

| Folder | What it is |
|---|---|
| `android/` | The Android app (Kotlin, Jetpack Compose) |
| `pears/` | The Pears mesh engine (sets, visuals and artist photos between phones) and the station tool |
| `server/` | The stream server, library tools, and the Docker files for the relay and DHT |
| `measure/` | Scripts that measure how far apart phones play the same sound |
| `tools/` | Small shell helpers: install, ship, beat files, tunnel |
| `simtest/` | Desktop tests of the app's timing code |
| `design/` | Screen designs and hand-offs |
| `docs/` | Design notes, the [test guide](docs/test-guide.md) (measuring sync on real hardware) and the [interactive tour](https://high-altitude-dog.github.io/brocast/) |

## Status

Works, and is tested, on real phones. Designs move ahead of the build; the tour shows the current designs. Bug reports and ideas are welcome as issues.

## Licence

MIT. See [LICENSE](LICENSE).

The app's IP-to-country table (`android/app/src/main/assets/countries-v4.bin`, built by `pears/tools/country-table.js`) comes from [IP Geolocation by DB-IP](https://db-ip.com), licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

The marks of Instagram, TikTok, Facebook, Reddit and Meetup are drawings from [Simple Icons](https://simpleicons.org) (CC0 1.0), and the share sign is from Material Icons (Apache 2.0). The marks belong to their owners.

## Install and build

### Download and install the APK

You need an Android phone running Android 12 or later, with an arm64 processor.

**With [Obtainium](https://obtainium.imranr.dev), which also keeps Brocast up to date:**

1. On the phone, tap [Get it on Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22org.beachsync.proto%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fhigh-altitude-dog%2Fbrocast%22%2C%22author%22%3A%22high-altitude-dog%22%2C%22name%22%3A%22Brocast%22%7D) and confirm. Or add `https://github.com/high-altitude-dog/brocast` in Obtainium yourself. The normal settings are right: each release has one APK, and its number is the app's own version.
2. Tap **Install**. The first time, Android asks you to allow Obtainium to install apps.
3. Later updates can install by themselves, if you let Obtainium update in the background.

**By hand:** open <https://github.com/high-altitude-dog/brocast/releases/latest> on the phone, download the `.apk` file, and allow "install unknown apps" for your browser when asked. You can switch to Obtainium later without removing anything.

Updates install over the version you have and keep its sets and settings.

To check that an APK is ours, compare its signing certificate's SHA-256, for example with AppVerifier (package `org.beachsync.proto`):

```
C9:5C:69:F5:09:C2:86:3D:98:2F:3A:73:C1:FE:61:CA:BE:A9:07:54:E2:A6:CD:4B:3F:55:E8:79:0D:6F:35:35
```

Then open Brocast, tap **Find**, then **Scan a code**, and scan a station's QR code. The station's sets, visuals and artist photos arrive over the Pears mesh.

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
- A release build needs a key: set `brocastReleaseStore`, `brocastReleaseAlias` and `brocastReleasePassword` in `~/.gradle/gradle.properties`, or build with `-PunsignedRelease` and sign the APK yourself.
- The build fetches one NDK C++ runtime file (about 1.8 MB) over the network.
- The first build also downloads Gradle and the Android plugins, which takes a few minutes.
