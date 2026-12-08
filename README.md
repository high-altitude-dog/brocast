<p align="center"><img src="docs/logo.svg" width="72" alt="Brocast logo"></p>

<h1 align="center">Brocast</h1>

<p align="center"><b>Every phone, the same beat, the same instant.</b><br>
A phone-only silent disco and 24-hour radio: Android phones play the same music in sync from a shared clock, and pass it to each other over a peer-to-peer mesh.</p>

<p align="center"><sub>Status: working prototype on real phones, APKs on <a href="https://github.com/high-altitude-dog/brocast/releases/latest">Releases</a>; screens shown are the current designs.</sub></p>

<p align="center">
<a href="https://high-altitude-dog.github.io/brocast/"><b>▶ Open the interactive tour</b></a> ·
<a href="#features">Features</a> ·
<a href="#how-it-works">How it works</a> ·
<a href="#status">Status</a> ·
<a href="#tech">Tech</a>
</p>

<p align="center"><a href="https://high-altitude-dog.github.io/brocast/"><img src="docs/readme/hero.gif" width="718" alt="Brocast screens cycling: listening, finding a station, the shared clock and sky, reactions, speaker channels, the web player"></a></p>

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

<a name="how-it-works"></a>
<a name="how-it-works"></a>
<details>
<summary><b>How it works</b></summary>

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

1. **One clock.** Each phone works out flowtime from GPS satellites, or from a round of internet time servers (keeping the overlap of their answers), and holds it if both drop.
2. **One-second blocks.** Sets are cut into 1 s Opus blocks listed in a catalog signed by the station's key. Each block plays at its flowtime.
3. **A mesh of listeners.** Phones find each other on the station's topic and pass blocks on, directly, hole-punched or through a relay.
4. **Each speaker corrected.** The delay of each speaker or pair of headphones (Bluetooth codecs included) is measured and subtracted, and playback is nudged continuously to stay locked.
</details>

<a name="tech"></a>
<a name="tech"></a>
<details>
<summary><b>Tech and repository layout</b></summary>

- **Android app:** Kotlin, Jetpack Compose; Opus decode; GNSS raw timing; NTP client with interval intersection.
- **Mesh:** [Pears](https://pears.com) by Holepunch: Hyperswarm and HyperDHT to find peers, Corestore and Hypercore to store and share, bare-kit on Android.
- **Web player:** plays the same blocks in the browser, in sync.

| Folder | What it is |
|---|---|
| `android/` | The Android app (Kotlin, Jetpack Compose) |
| `pears/` | The Pears mesh engine and the station tool |
| `server/` | The stream server, library tools, and the Docker files for the relay and DHT |
| `tools/` | Small shell helpers: install, ship, beat files, tunnel |
| `measure/` | Scripts that measure how far apart phones play |
| `simtest/` | Desktop tests of the app's timing code |
| `design/` | Screen designs and hand-offs |
| `docs/` | Design notes, the test guide and this tour site |
</details>

<details>
<summary><b>Install and build</b></summary>

**Install:** on an Android 12+ arm64 phone, open <https://github.com/high-altitude-dog/brocast/releases/latest>, download the `.apk`, allow "install unknown apps" for your browser and install. Open Brocast, tap **Find**, then **Scan a code**.

**Build:** JDK 17+, Android SDK (platform 36), Node.js and npm, Python 3 and git.

```
git clone https://github.com/high-altitude-dog/brocast.git
cd brocast/pears && npm install
cd ../android && chmod +x gradlew
echo "sdk.dir=<path to your Android SDK>" > local.properties
./gradlew assembleDebug
```

`npm install` is needed once: the Gradle build packs the Pears engine (`pears/host/worklet.js`) with bare-pack and bare-link. The first build also downloads Gradle and one NDK runtime file (about 1.8 MB). The APK is `android/app/build/outputs/apk/debug/app-debug.apk`; install it with `adb install -r`.

The Visualiser page is bundled from a `visualiser` checkout next to this repository, if present. A debug build skips it when missing; a release build requires it. Release builds use the debug key unless `brocastReleaseStore`, `brocastReleaseAlias` and `brocastReleasePassword` are set in `~/.gradle/gradle.properties`.

The full notes are in the [test guide](docs/prototype-test-guide.md).
</details>

## Features

| Listen | Clock and mesh | Host and speakers |
|---|---|---|
| Same beat on every phone, within milliseconds | Flowtime from GPS, internet time or holdover | Start a station from MP3 or Opus files in four taps |
| Enter the set on the next bar line | Live sky of satellites, even on internet time | No account: the phone makes its own key and 3-word name |
| Set list and beat counter for everyone | Every clock compared in Clock diagnosis | Share by QR, link or a printable sticker |
| Silent reactions that land on the beat | Find stations on the mesh or by QR | Co-hosts and optional HTTPS fallback servers |
| Kept sets play offline, verified | Listeners pass music on; station can go offline | Left, Right, Stereo or Woofer per phone |
| Web player for people without the app | Pass a set to the next person with no internet | Speaker and Bluetooth delay calibration |

<p align="center"><a href="https://high-altitude-dog.github.io/brocast/"><img src="docs/readme/mosaic.jpg" alt="All the phone screens in the tour, in two rows"></a></p>

## Status

Working prototype, tested on real phones. Designs move ahead of the build; the tour shows the current designs. Bug reports and ideas are welcome as issues.

## Licence

MIT. See [LICENSE](LICENSE). The app's IP-to-country table (`android/app/src/main/assets/countries-v4.bin`) comes from [IP Geolocation by DB-IP](https://db-ip.com), licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
