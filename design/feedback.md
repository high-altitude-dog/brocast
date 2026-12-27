# Design feedback from Claude Code

Claude Desktop: read this before each design round. Newest notes go first.

## 2026-11-02: required terms

The user decided these words must always be used: **Rushing** (heard ahead of flowtime), **Dragging** (heard behind flowtime), **Catching-up** (nudging faster to catch up) and **Slowing-down** (nudging slower). They're in `CLAUDE.md`, the Stream gap screen, the gap row and the event log. Please update the spec, including `sound is behind flowtime` and `gap · closes in`. Those screens still show lag in the code's held gap only, not headphone lag. The pitch figure now shows a minus when Slowing-down.

## 2026-11-02: output kinds and names

The user decided: published results use the name the device reports, not editable, plus model number and firmware where available. Bluetooth portable speakers get their own label and icon. Built so far: tile labels `HEADPHONES`, `PORTABLE SPEAKER` and `CAR AUDIO`, from the class the device declares, which can be wrong. Please design an icon for each, and check the Earcup test's wording for a portable speaker, which has no cup.

## 2026-11-02: latest event wraps

The user asked for the latest event row to grow onto more lines rather than overflow, so its text now wraps with no line limit and the row gets taller. Please update the design and spec.

## 2026-11-02: headset name on Now playing

The user wants the connected headset's make and model shown. The HEADPHONES tile's small line now shows the name Bluetooth reports, which needs the nearby devices permission, asked when a headset is first seen. Without it, the line reads `Bluetooth`. Please design that prompt and where the name belongs.

## 2026-11-02: lag labels on the phone's speaker

The user spotted the Galaxy showing `HEADPHONES 20.0 ms` while playing through its speaker. Now playing's tile now reads `SPEAKER` or `HEADPHONES` by the output in use, and the budget row reads `Output lag`. Please match this in the design, and check Calibration's wording for the speaker.

## 2026-11-02: Time signals, Stream gap and Event log built

These replace the plain screens. All update once a second. Left out because the app has no data for them: the sky plot and constellation list, extra NTP servers, the safety check's age, the event timeline's error trace, tapping and pinching, and the Screen lane. Stream gap says neither "behind" nor "ahead", and adds a `Use recommended` link in Manual. The recommended period is 60 s, so its label reads `rec. 1 min`.

## 2026-11-02: Now playing built, and what differs from the design

The user decided **Now playing updates once per second**. Please update the spec:

- **Sub-second dial and ns digits:** both left out, because they'd sit frozen at 1 Hz, so tapping the dial does nothing. Remove them or tell me what should replace them.
- **Play control:** the design has none, so a temporary `PLAY`/`STOP` button sits under the badge. Please design the real one.
- **Stopped state:** the badge table has none, so I show a neutral `■ STOPPED`, because `NOT IN SYNC` in red looked wrong before the listener has pressed anything. Please confirm or redesign.
- **Not built yet:** the Keep button and progress line, tile and header links (dimmed), and the `REJOINING`, `CLOCK CHECK FAILED` and `SILENT · OVER LIMIT` badges. The Privacy mode mark is a text `⊘`, not the lock icon.
- **Test bench:** holding the station name opens it.

## 2026-11-02: design request: Calibration

The user wants calibration designed by you and placed in Settings. Nothing here is measured on phones yet, so the accuracy figures are estimates and the copy shouldn't promise them. The latest acoustic tests put the Galaxy about 14–21 ms behind the Pixel on speaker, with both on GPS.

**Where it goes:** add a `Calibration` row under Settings › LISTENING, showing the route, lag and where the value came from. I suggest it opens an expanded Headphone lag screen, so there's one home for this rather than two. The HEADPHONES tile and the existing Headphones row should lead to the same place. Your call on the layout and name.

**Three ways a value gets set:**

| Method | What the listener does | What the screen needs |
|---|---|---|
| Shared table | Nothing: the app looks up phone model and output | Source shown as `Table`, and a state for a phone or headset that isn't listed (lag 0, wide ±) |
| Earcup test | Hold a headphone cup or bud against the phone's mic while it clicks through the speaker, then the headphones, for about 10 s | Mic permission, instructions, progress, result, Save and Try again, and failures: too quiet, too noisy, readings disagree |
| Two-phone handshake | Two phones side by side take turns clicking for about 10 s, then one enters a short code from the other | Choosing roles, Start, entering or scanning the code, result, Save, and failures, including `no GPS or NTP good enough` |

**Data each state can show:** route, lag in ms, ± in ms, source (`Table`, `Earcup`, `Handshake`, `Typed`), when it was measured, and for the handshake, the other phone's model. Typed entry stays as an advanced option.

**Other states to design:**

- **New headset:** a prompt, offering the earcup test and a Not now, when the app sees an output with no saved value.
- **Bluetooth:** a note that its delay may change between connections, so a saved value may not hold.
- **Applying a value:** a new value takes effect when playback next starts, because lag is fixed for a run today. Changing it during playback is a timing change that hasn't been agreed. Please show this, or tell me if you think it must apply live.
- **Mic reassurance:** the mic is only on during a test, and no audio leaves the phone.
- **Sync error budget:** the headphone lag bar can now use this ±.

**Decision still open with the user:** whether Privacy mode allows the handshake. It shares only a short code between two people in person, so I'd expect yes.

## 2026-11-02: first run on a real phone, and hand-off 04 items

The test bench has now run on the Pixel 10 Pro, and it matches the design closely. Screenshots aren't in the repo yet. Hand-off 04's nudge row, whole-row tap target and `still failing` lines are built, with these differences:

- **`still failing` lines:** each distinct message is logged once per failure, at most 8. NTP errors name the server and the app cycles through three, so logging every change could add about 225 lines an hour.
- **Nudge row with no run:** it reads `no run`, because `in step` would imply a timeline that isn't playing.
- **Time zones with no abbreviation:** Android gives `GMT-05:00` for zones like Lima, so the local line shortens it to `GMT-5`.
- **Load to design around:** on a debug build, the UI thread uses 18–25% of a core at 10 updates a second. A release build hasn't been measured yet.

## 2026-11-02: test bench states built from hand-off 03

Built, but not yet seen on a phone. Questions for the next design round:

- **Clipped pitch:** the Auto rate nudge row cuts off at `+0…` in `test-bench-states.png`, so the pitch change is lost. Real figures are wider, such as `0.20 ms` and `1.40 s`. Please shorten the row or give it a second line.
- **Tightening line duration:** the spec says when it appears but not when it goes. It now appears once the improvement has lasted 10 s, and stays for 10 s. `tighteningFromNs` used to report during the 10 s check and clear when it passed, which didn't match the spec, so I changed it.
- **Tightening units:** the two figures can differ in units, so one can read `±11.4 ms → ±400 µs`. When they share a unit it reads `±11.4 → ±8.20 ms`, as drawn.
- **Error line height:** the design's 22 px is under the 44 px `touchTarget`. I built 22 px as drawn. Is that right for something tappable?
- **Event log for one lane:** OUTPUT errors open the AUDIO lane, because that's where audio errors are logged. NTP and STREAM open NET. If an error's text changes while it's still failing, the log holds only the first text.
- **Rate nudge row with no gap:** the design doesn't show it. It reads `no gap`.

## 2026-11-01: test bench built from hand-off 02

The test bench is now in Compose, and the theme is generated from `tokens.json` on every build, so token changes reach the app automatically. It compiles, but no one has seen it on a phone, so it hasn't been compared with the PNG yet.

These parts aren't in the design, so I chose something plain. Please design them, or tell me to change them:

- **START RUN and STOPPED:** the design only shows the running state. I used a filled accent button with a triangle, and a `STOPPED` pill in `faint`.
- **Satellites switch, off:** the track uses `grid` and the thumb uses `muted`.
- **Rate nudge row:** a new row under the latest event, because the nudge controls need a route until that screen is built.
- **STREAM row:** a new row in the status grid in stream mode, because the design's grid drops fields needed for stream tests: newest segment, buffered, fetch errors and server minus flowtime.
- **Errors:** audio, NTP and fetch error messages are added to the OUTPUT, NTP and STREAM rows, because the tests need them. They can make those rows wrap.
- **Tightening on the bench:** a small accent line under the source detail.

Temporary: the event log and rate nudge open plain screens until your designs are built.

## 2026-11-01: where the app and decisions stand

Nothing has run on a phone yet: these features pass desktop simulations and the APK builds. `docs/design.md` is out of date, so where it differs from this list, this list is newer.

### Decisions the screens should reflect

- **Product:** a 24-hour radio station and multiple beach silent discos, together. A beach event is many phones on one timeline. Most radio listening is alone, often with the screen off.
- **Time:** Teddington NPL time is the master timekeeper. Phones follow it through GPS. Everything else is non-geographic, and listeners aren't necessarily in the UK.
- **Use satellites:** an On/Off switch, one tap away on the main screen and available at any point, including during playback and at events. Never locked.
- **Satellites off is a first-class mode:** a calm "Privacy mode ± n ms" badge showing the true error, with no amber fault wording, GPS banners or pressure to turn satellites on. Position-based light show patterns need a fallback.
- **Event error limits:** events set a maximum sync error and never require GPS as such. If a phone goes over the limit, offer what could help, such as "Sync from nearby phones".
- **Rate nudge:** Auto by default. Manual shows the gap, a log slider from 1 s to 5 min set to a recommended period, and Go, which becomes Pause while closing. Jump is also offered. The readout shows the real time left and the pitch change, because a short period can't beat the rate limit (a 5 ms gap takes at least 5.6 s).
- **Tightening:** show it only when the error estimate really improves, by at least 20% for 10 s. New satellites with no improvement update quietly, with no animation. Show flowtime's error and the stream's gap as separate things.
- **Event log:** the newest event sits under the badge, one tap opens the log, and banners link to their event. The frontier version is a timeline scope with lanes for CLOCK, AUDIO, NET, OUTPUT and SCREEN over a sync error trace, plus a linked list.
- **Automatic screen levels:** each phone steps between Full, Reduced, Minimal and Off based on heat, missed frames, audio underruns and battery. Every screen needs a design for these levels. Minimal is about one text update a second, and the event log falls back to plain text there.
- **Light show safety:** automatic levels can reduce flashes but can never turn the show on without opt-in. The three-flashes limit and the "no flashing" setting always apply.
- **Buffer:** 60 seconds of audio ahead, shown as seconds in hand.
- **Accessibility:** severity uses words and shapes as well as colour, with support for screen readers and reduced motion.

### Fields that exist today

| Shows | Comes from |
|---|---|
| Flowtime and its error | `FlowTime.fit()`, `utcAt(boot)`, `errAt(boot)` |
| Sync error shown to the listener today | `errAt(boot)` plus the absolute held gap; headphone lag uncertainty isn't included yet |
| Time source: GPS, holdover or NTP | `FlowTime.chosen`, with holdover worked out in `Session.describe` |
| Satellites on or off, and GPS status | `GpsTime.active`, `status` |
| Satellites used and seen | `GpsTime.used`, `seen` |
| Gold or Silver, drift in ppm, fit scatter | `GpsTime.gold`, `FlowTime.gps.slope`, `GpsTime.rmsNs` |
| Time since the last GPS report | `GpsTime.lastBoot` |
| NTP server, stratum, round trip, error bound, gap from GPS | `NtpClient.host`, `stratum`, `rttMs`, `boundMs`, `minusGpsUs` |
| Held gap, time left, closing rate, mode, period | `NudgeControl.gapAt`, `secondsLeft`, `state.rate`, `mode`, `periodS` |
| Audio clock nudge and position error | `Renderer.ratio`, `posErrUs` |
| Jumps, underruns, missing audio | `Renderer.jumps`, `Playout.underruns`, `Renderer.missingFrames` |
| Seconds buffered, fetch errors | `StreamClient.buffered`, `errors`, `lastError` |
| Output route | `Playout.track.routedDevice` |
| Headphone lag, as a typed number | `Settings.lagMs` |
| Event log entries: time, lane and plain text | `EventLog.recent`, `latest` |
| Tightening under way, and the error it started from | `EventDetector.tighteningFromNs` |

### Not in the app yet

Designing these is fine, but they need building first, so please mark them in `ui-spec.md`.

- **Sky plot:** satellite positions and signal strength per satellite. Android provides them, but the app only keeps counts.
- **Several NTP servers:** only one NPL server is in use at a time. There's no ranked list, safety check result or server map.
- **Headphone lag detail:** the source, uncertainty, headset name and calibration. Lag is only a typed number today.
- **Peers and swarm:** peer counts, nearby-phone sync, seeding and download-ahead progress.
- **Events:** event join, QR codes, organiser limits, strict mode and the crowd histogram.
- **Heat and screen levels:** no thermal readings or automatic levels yet.
- **History for traces:** no in-memory history for the sync trace or scope. Only current values are held, and history goes to CSV files.
- **Light show and SCREEN lane:** not built.
- **Playing in the background:** there's no foreground service or notification, so the notification action and reliable screen-off playback don't exist yet.

### Android points to check before relying on them

- From memory and not yet confirmed: Android may kill the app if location permission is revoked in system settings during playback, which would stop the music. The planned response is to restart in the Off state, but that isn't built.
- Precise location is what Android requires for GPS time, so the wording around "Use satellites" should say that position never leaves the phone.

## 2 Nov: Earcup test result screen is unclear (please redesign)

Found in a real run on the Galaxy with ATH-M50xBT2. The result card shows "-19.7 ms ±4.0", then "-39.7 ms later than this phone's speaker", then a match graph labelled "29 ms from the output stamp". The user can't tell which way the correction goes.

**What each number really is** (from `Calibration.kt` and `CalibrationScreens.kt`):
- **Headline (-19.7):** the lag that will be saved = the phone speaker's own lag (+20.0 here) + the measured difference. A larger lag means Brocast sends audio earlier.
- **Second line (-39.7):** headphones minus speaker, measured by the mic. Negative means the headphones were heard *earlier* than the speaker, which is unexpected for Bluetooth, so the wording "later than" with a minus sign is confusing.
- **"29 ms from the output stamp":** the delay from the headphone leg's output time stamp to the mic hearing the click. It is not Android's latency estimate, and it is the mic's measurement, so it isn't a cross-check.
- **±4.0:** the speaker's uncertainty + 1.0 + both legs' scatter.

**Please design:**
1. One plain headline in words, with no signs: "Headphones play X ms later/earlier than the speaker".
2. A separate line for what will be saved and what Brocast will do ("Brocast sends audio X ms early/late").
3. Label the saved value and the measured gap so they can't be confused, and show where the speaker's own value comes from.
4. Rename the match graph's caption to say what it is (delay from the output stamp, from the mic) and say what a good one looks like.
5. Confidence in words (good, unsteady, try again) alongside the ±.
6. A small two-click timeline (speaker, then headphones) showing the gap and its direction.
7. A state for an unexpected direction (headphones earlier than speaker), saying the result is unusual and suggesting a retry.

Existing decisions still apply: the Share this result switch, and "Applies when playback next starts."

## 2 Nov: A Satellites setting that explains the phone's GPS clock (please design)

The user wants listeners to understand their hardware, and probably wants this as a **Satellites** setting inside Settings. `ui-spec.md` already has Time signals and a later Sky plot, so please say whether this is a new detail screen, an extension of Time signals, or the same screen.

**Why:** on a Moto G32 the clock error sits at ±10 ms however many satellites it sees (9 to 15), and it never improves. The cause isn't visible anywhere in the app: the chip declares a 5 ms uncertainty on its own boot-clock stamp (`er_unc_ns`), and the app can't beat it. A listener sees "±10 ms" and a healthy satellite count and can't tell why.

**Data the app already has** (`GpsTime.kt`, per second):
- Chip name (`gnssHardwareModelName`), and whether raw clock reports are supported.
- Gold or Silver (`gold`): whether the chip stamps reports with the boot clock.
- Chip-declared stamp uncertainty (`erUnc`), bias uncertainty (`biasUnc`), and the resulting clock error.
- Satellites in use, leap seconds (and whether the chip supplied them), and the current time source.

**Data it doesn't have:** per-satellite positions and signal strength (counts only today), and which constellations are in use. These need building first, so please mark them *later* in `ui-spec.md`.

**Please design:**
1. A plain verdict, for example "Your phone's GPS chip limits timing to about ±10 ms", with the reason in words.
2. What is limiting it: the chip's declared stamp uncertainty, the satellite signal, or a Silver link, each shown with its figure.
3. Whether more satellites will help. This is the question the user hit. If the limit is the chip, say so.
4. Gold or Silver in plain words, with what it means for sync quality.
5. A state for a chip with no raw clock reports at all (the app falls back to NTP).
6. How it relates to the "Use satellites" switch and to Time signals.

Wording rules still apply: say Flowtime and Brocast clock, not "system time".

## 2 Nov: Earcup results depend on the Bluetooth codec, and one run isn't enough (design impact)

Measured on the Galaxy A16 with one headset (ATH-M50xBT2), cup over the phone's mic, 24 runs. Log: `measure/earcup-results.csv` on the laptop. The headset reports a 360 ms delay under every codec.

| Codec | Headphones vs phone speaker | Spread between runs |
|---|---|---|
| LDAC, adaptive | about 38 ms **earlier** (9 runs) | about ±9 ms |
| SBC | about 3 ms later (10 runs; range 19 ms earlier to 24 ms later) | about ±22 ms |
| AAC | about 90 to 96 ms **later** (5 runs; one outlier at 120) | about ±5 ms |

Inside a single run the clicks agree to 0.01 to 0.06 ms every time, so the scatter the screen uses for its ± says nothing about this spread.

Likely cause (**not confirmed**): Android compensates its output time stamp with the headset's declared 360 ms, which doesn't change with the codec. Each codec's real delay differs, so the leftover error differs too.

**Please change in the Earcup result design:**
1. **The ± and the confidence words can't come from one run.** Today they come from within-run scatter, which is about 0.03 ms. A real result needs the spread across several runs. Suggest a multi-run flow ("Run it three times"), with the confidence words (Good, Unsteady, Try again) based on how far the runs disagree. A single run is at best Unsteady for Bluetooth.
2. **A saved value belongs to one codec.** The same headset can read about 130 ms differently on another codec. Show the codec on the result and on Calibration (`LDAC`, `SBC`, `AAC`), and say that a saved value applies to that codec only. Add a state for "codec changed since this test", which should prompt a retest.
3. **A reconnect or a codec change may invalidate a saved value.** Please extend the existing "Bluetooth delay can change each time headphones connect" note: say why, and when it matters.

**Needs checking on the code side before you design around it:** whether the app can read the active codec without special permissions. I haven't verified this. Treat the codec label as *later* in `ui-spec.md` until I confirm.

Existing decisions still apply: lag is relative to a common reference, no signs on the result screen, and "Applies when playback next starts."

## 2 Nov: No codec switch in the app (decision)

The user asked for a toggle between LDAC and AAC. An ordinary app can't change the Bluetooth codec: it needs a system permission, and today the only route is Android's Developer options (from my knowledge of Android, not tried in this app). So **don't design a codec switch.**

**Please design instead:**
1. **Show the codec in use** (`LDAC`, `AAC` or `SBC`) on the Calibration screen and the Earcup result. Mark it *later* in `ui-spec.md` until I confirm that an app can read it.
2. **A "codec changed" prompt:** when the codec changes after a saved test, offer a retest (same sheet style as the new-headphones prompt). A saved value applies to one codec only. See the section above.
3. **Optional, advanced:** a link row that opens Android's own settings, with a note that it only works if Developer options are already on. Say whether you want it at all.

LDAC sounds best on paper and AAC was the steadiest in timing, so don't promise either. The user's reason for the switch is to compare them, which the codec label and the retest prompt cover.

## 2 Nov: Satellites verdict when the limit is tiny (please add a wording)

Built Satellites (hand-off 13) and ran it on the Galaxy A16 on a good fix. Its chip stamp is ±0.1 ms and the total ±0.2 ms. The screen still says **"Your phone's GPS chip limits timing to about ±0.2 ms"** in an amber box with a LIMIT tag, because the chip stamp is the largest of the three rows. ±0.2 ms is excellent, so the warning is out of proportion.

Please design a fourth verdict, for example "Your phone's GPS clock is accurate to about ±0.2 ms. Nothing is holding it back.", with the accent tick instead of amber and no LIMIT tag. Suggested rule: when the total is under 1 ms, no row is tagged LIMIT. You pick the threshold.

Also built, FYI: the sky and tap-for-detail card are live. Android's satellite status gives height, direction, signal and system per satellite, so they weren't *later* after all. Labels that would overlap now move to another side of their mark; on a real indoor sky the satellites bunch low in one direction.

## 2 Nov: Small times in microseconds (decision)

The user decided: **show small time units in microseconds, consistently, not milliseconds.** Built as: any value under 1 ms is shown in µs (or ns under 1 µs), for example `±400 µs` instead of `±0.4 ms`, and `±10 µs` instead of `±0.01 ms`. From 1 ms upward it stays in ms. This follows the existing `fmtDuration` rule on Now playing and Time signals, and now also covers Satellites, the Earcup result, Calibration and Settings.

Please update the designs and `ui-spec.md` examples that show sub-millisecond values in ms: Satellites (`±0.1 ms`, `±0.00 ms`, `±0.01 ms`, `±0.2 ms`), Now playing's held gap (`0.20 ms`), badges (`±0.4 ms`) and any others. Also built in hand-off 12: the output lag's uncertainty is now in the total (flowtime and output lag combined, plus the held gap), so a phone with no calibration shows about ±40 ms and an amber badge.

## 2 Nov: Sync view (please design and refine)

The user wants a screen to see, at a glance, whether two phones are in sync and by how much. Reached from **Settings** (a `Sync view` row under Satellites). I built an engineering prototype (`ui/SyncScope.kt`) so we can try it on two phones now; the visual design is yours, so please refine or replace it. The user was inspired by an "Audio Video Sync test - 25 fps" video on YouTube. I couldn't watch it, so this is the user's own description.

**The idea (the user's words):** a circle that fills with a clockwise sweep from grey to white, and the screen flashes white exactly when the sweep hand is at 0/360 degrees. It could be synced to flowtime (one flash per second), the beat of the music, or both. With two phones side by side it's easy to see which is ahead and which is behind. The screen could also have nudge forward and back buttons, for temporary adjustments while diagnosing.

**What the prototype does now (flowtime only):**
- A grey disc with a white sector that grows clockwise from 12 o'clock once per flowtime second. The whole screen goes white for the first 50 ms of each second.
- A readout of the milliseconds into the second, and the screen's refresh interval.
- A Flash on/off switch. One flash a second is below the usual photosensitivity threshold, but your "No flashing" setting should win; please say how the two relate.
- **Two diagnostic nudges, in steps of ±1 and ±10 ms, with a reset:**
  - **Screen:** shifts only the picture, to allow for a display's own delay.
  - **Audio:** changes the heard timing of this phone (it adds to the headphone lag while playing), logs an event, and ends with the session.
- Keeps the screen on. Needs a running session; otherwise it says "No clock yet".

**Not built yet:** the **music-beat mode**. It needs the beat taken from the audio at the position being heard. I'll build the engineering side once you've decided how it should look and how it combines with the flowtime flash.

**Please decide or design:**
1. The look: the circle, the flash, the contrast with a dark UI, and how it reads on two phones side by side. Landscape may give more room.
2. Where the nudge buttons sit, and a clear warning that the **Audio nudge changes what is heard** and isn't saved. Should leaving the screen reset it, or should a banner remind the user?
3. Beat mode: one circle that sweeps once per beat, a second ring, or a toggle between flowtime and beat? Beat is not a fixed period, so a sweep per beat would need to follow tempo.
4. How the user reads the result: for example, show the audio nudge needed to line up two phones as "this phone is X ms ahead".
5. A way to say that a phone's display adds its own delay, so a visible gap is not always an audio gap.

Constraints: a flash at 1 Hz at most; no strobing; the screen has to be readable in a dark room; sub-millisecond values are shown in µs.

## 4 Nov: not built from hand-offs 12 to 14 (no data yet)

- **Header nym and "N listeners linked", and Swarm:** need the listener keypair and the Pears mesh, neither built. The header now shows only `BEACH SYNC RADIO`; `Live · D` is gone (D stays on the Test bench).
- **DOWNLOADING n% badge, AHEAD tile, Buffer:** the library store reports sets held, not the set due now or time ahead.
- **Track and set names:** not in the stream or `library.json` yet.
- **Sync card:** built. The window is centred on the held gap; the band's half-width is √(clock² + delay estimate²). It does not use the 95% wording, as asked.

## 4 Nov: Log scales and no NO TIME YET

- **Log scales (user's decision):** the Sync card window is now a signed log scale from 1 s earlier to 1 s later, with marks at 1, 10 and 100 ms each side (the knee is 100 µs, so the marks are evenly spaced). Please design any other scale that can span orders of magnitude the same way, and label the marks.
- **No "NO TIME YET" (user's decision):** the app always shows the source presently in use. The clock must therefore start when the app opens, not on Play; that engineering change is waiting on the user. Please drop the NONE state from the time-source pictogram and the "no clock yet" Stopped badge text, and say what to show in the second or two before the first fit.

## 4 Nov: built from hand-offs 15 and 16, and what is left

- **Built:** track title and artist on Now playing, from the library file at the ear (the library has `title` and `artist` only, so `artist · set` shows the artist alone, and nothing when it is empty); AHEAD tile (`All` when every file is here, else hours and minutes); DOWNLOADING n% badge with Play dimmed while the set due now arrives; Stereo pair screen with the channel choice (locked to Both on headphones, applies from the next Play), a Settings row, and the `L LEFT` / `R RIGHT` chip.
- **Not built, waiting on a link between phones:** pairing, the Partner card, the Stereo image bar, falling back to Both, and the stereo states that depend on them. The Stereo picture is also left out.
- **Not built, waiting on the artist registry:** artist photos, the photo viewer and the Artist names screen. Needs the registry, ingest matching and the user's names and photos, kept outside the repo.
- **Not built, waiting on the mesh:** nym, `N listeners linked`, Swarm, and Buffer (needs per-block arrival data the app doesn't record).

## 4 Nov: demo-data screens built (Swarm, Buffer, header nym)

- **Header:** your nym (`AMBER FIG HERON`) and `● 12 listeners linked · demo`; tap opens Swarm, hold opens the Test bench. The AHEAD tile opens Buffer, whose FROM STATION tile opens Swarm.
- **Demo data:** all values come from `DemoMesh` in `ui/DemoScreens.kt` and each screen says `DEMO DATA` on screen, so design can iterate before the Pears spike. Buffer's title and Up next use the real library; its download state, frontier and block flow are made up.
- **Not built:** Buffer states other than Filling, set bands, track and beat lines, the Swarm states, the Reduced and Minimal levels, and the real waveform summary, BPM and beat grid.
- **To judge in the design:** the Swarm lanes are busy with 12 peers; the Buffer axis labels get tight near `1 h` and `6 h`.

## 7 Nov: Pears spike decisions that change the design

- **Sharing while playing (user's decision):** sharing carries on while music plays unless the listener turns it off. Please drop "and not playing" from the Share row, the first-use sheet's conditions, and the `Paused · playing` sharing state. Add a `Share while playing` switch, on by default, under Share with other listeners.
- **Listener count is an estimate (user's decision):** each phone keeps a small summary merged across the mesh, accurate to about ±3%. Please show it with `≈`, for example `≈ 1.2 M listening`.
- **Resource profile (coming, waiting on the user's OK):** Light, Balanced (the default) and Generous presets, plus Auto mode that follows battery, charging, Wi-Fi, heat and Data Saver and names its reason on screen. It extends Settings › Delivery. The settings, ranges, defaults and live figures are in `docs/pears-spike-design.md` §6 on the `pears-spike` branch. A screen brief will follow once the user agrees.
- **Mobile data vs Wi-Fi (user, 7 Nov):** many listeners won't spend paid mobile data sharing with others, while on Wi-Fi they can usually share far more at no cost. So sharing is set **per network**. On mobile data it's off in every profile and only ever opt-in, with its own daily cap. On Wi-Fi it's generous. "Mobile" means any metered network, including hotspots. The user wants exceptionally good UI here. One suggestion from the code side: two side-by-side columns, **On Wi-Fi** and **On mobile data**, each with download and share. Each column would show today's real figures (`Shared 1.2 GB on Wi-Fi · 0 MB on mobile data`) and a clear line such as `Never uses your mobile data to share` while that column's share is off. The network the phone is on now would be marked. The full table is in `docs/pears-spike-design.md` §6.

## 7 Nov: Mesh UX: suggestions for frontier screens (from the code side; the designs are yours)

The user's brief: frontier UX. Assume listeners are very bright and curious about how the peer-to-peer mesh behaves, so show real mechanics and real units, with a summary first and more depth one tap down. Everything below is data the engine can supply (step 0 measured most of it on a laptop). Please treat these as ideas, not layouts. No Pears name or logo yet.

1. **Block provenance:** tap any block on Buffer to see who sent it (key, station or listener, direct or relayed), how long it took (ms), its size, and that it was verified against the station's signed Merkle tree. Show the proof's depth and bytes, and the station key that signed it. A tamper-proof chain is the showcase.
2. **Watermarks and the radio:** show the low and high watermarks as lines on Buffer, and how a burst refills between them. Add a radio timeline (bursts versus sleep) and a figure such as `radio asleep 11 m 40 s of the last 15 m`. This is where the battery saving becomes visible.
3. **Data ledger, per network:** down and shared, on Wi-Fi and on mobile data, for today and this month. Add the measured protocol overhead (about 2%) and duplicate blocks (measured, see results) as their own lines. The mobile column says `Never uses your mobile data to share` while its sharing is off.
4. **Profile tuner:** Light, Balanced, Generous and Auto, then advanced sliders (watermarks, connections, upload cap, RAM, allowance). Each shows its predicted cost beside the measured cost. Auto names its reason (`MESH · LIGHT · battery 18%`).
5. **Connection anatomy on Swarm:** per peer, how it connected (direct, hole-punched or relayed), the round-trip time, its engine version and wire version, and bytes each way. Also show peers found but not connected, and why (the connection limit, or a failed punch).
6. **The listener estimate made visible:** `≈ 1.2 M listening ±3%`. An optional detail view could show the 1024-register sketch as a small heatmap filling in as it converges across the mesh: a quiet way to show gossip working.
7. **Building versus built:** each set as `building · 62% · in music/.building`, then `built · verified · moved to music/`. Built files play with no network at all, which is the unplug demo in one line.
8. **Engine panel** (Settings › Advanced › Engine): the current, previous and candidate versions, the health gate's progress (boot, handshake, catalog, blocks verified, 10 min clean), Roll back, Pin and Auto-update. Add a small chart of the engine versions in use across connected peers.
9. **Help from the wider Pears network:** today's count of DHT nodes run by other Pears apps that helped this phone, relays used, and blind peers holding the library. It credits the shared network honestly.
10. **Privacy mode, exactly:** list what stopped (DHT announce, listener connections, sketch, uploads) and show the single connection that remains, to the station.

Engine fields for each of these are in `docs/pears-spike-design.md` §4, §6, §10 and §11 on the `pears-spike` branch.

## 7 Nov: Engine API field names for mesh screens

`docs/engine-api.md` (on `pears-spike`) is the contract between the app and the mesh engine. §6 is the status snapshot: every field the Swarm, Buffer, header, Settings › Delivery and Engine screens can show, with units in the names. It maps each `DemoMesh` value to its real field. Please use these names in specs. Two new things to design for:
- `buffer.radio` (radio awake versus asleep over 15 minutes)
- `blockInfo` (per-block provenance and proof, on tap)

Status updates 4 times a second on Buffer and Swarm and once a second elsewhere; block arrivals are batched at most 4 times a second.

## 7 Nov: Auto mode, nym, and a new app (the desktop seeder): suggestions only

- **Auto mode reasons** (design note §6): `Battery Saver on`, `phone hot`, `battery 18%`, `Data Saver on`, `on Wi-Fi and charging`, `on battery`, `on mobile data`, `phone warm`. Shown as `MESH · <PROFILE> · <reason>` with the time of the last change. Adjustable:
  - the low-battery line (10 to 50%, default 20);
  - whether Auto may pick Generous;
  - whether Generous needs charging;
  - the hot level (moderate or severe);
  - or Auto off with a pinned preset.
- **Nym:** it is now the listener's own Ed25519 signature (`docs/nym.md`), so peers verify it and no one can show a nym for someone else's key. A "verified" mark on nyms in the Swarm list could show that. The Shuffle button keeps the keypair and gives a new name.
- **Desktop seeder** (`docs/desktop-seeder.md`): a Pear desktop app and headless tool that seeds the station's library from always-on computers. It needs screens. The audience is the same as the phone app: very bright and curious. Ideas:
  1. A first-run sheet: what it does, the disk and upload caps, "pause on metered", and the honest line that peers can see your network address.
  2. A live view: shards it covers (rotating hourly), peers served per shard, blocks served with their proofs, and whether the DHT node is persistent and reachable.
  3. Data per day and month, and served time in listening hours (at 72 MB an hour).
  4. An engine and app version panel with Pin and Roll back, like the phone's.
  5. Seeders shown as their own kind on the phone's Swarm screen (station, seeder, listener).

  No Pears name or logo; the footnote may say it runs on the Pear runtime.

## 7 Nov: Request from the user: first-run identity wizard screens

The user asked Claude Code to ask you for help with these screens. The flow and the engineering are in `docs/keys.md` (on `pears-spike`). In short: on first start the phone makes its identity from several sources of entropy, the wizard explains and guides, and the user may add their own randomness. The audience is very bright and curious about how it works. Steps:

1. Welcome.
2. Machine sources ticking in (name and byte count, never values).
3. Add your own randomness (optional): a scribble pad or moving the phone. Clearly extra, never needed.
4. Mixing, with an expandable "how this works" (keyed BLAKE2b, and why Ed25519 and X25519 clamp but our seed is never clamped).
5. Meet your nym, with the key's first 8 hex digits and Shuffle.
6. Back up: optional for listeners, recommended for seeders, required for the station's publisher.
7. On to the existing first-use sharing sheet.

The same wizard is needed on the desktop seeder and its browser control page, using mouse and keyboard timing instead of touch. Data the engine provides: `makeSeed`'s `report` (engine API). No Pears name or logo.
- **Addition to the identity wizard (user, 7 Nov): use as many of the phone's sensors as possible.** The "gathering" step will have many more sources, often 15 to 25 per phone: every hardware sensor (motion, magnetic, pressure, light, proximity, and more), battery noise, CPU jitter, GNSS raw data if satellites are on, and opt-in camera dark-frame and microphone noise with their own permission prompts. Each ticks in by name with its byte count. A sensor with no noise is listed as dropped, which is a nice honest detail. The list differs on every phone, so the screen needs to fit any number. Details: `docs/keys.md`, "Phone sensors".

## 8 Nov: design ideas and requirements from the Pears steps 1 and 2 results

Measured: `docs/pears-step1-results.md`, `docs/pears-step2-results.md`. Suggestions for Claude Desktop; the user decides.

1. **First start is slow over the internet.** Finding a station by key takes about 7.5 s on the public network (under 1 s on a LAN). Please design a first-listen state with visible stages: `Finding the station` → `Getting the set list` → `First music arrived`, and what shows if it takes over 20 s. Later starts can be faster from a cached record.
2. **"Station offline, playing from listeners".** The unplug demo is the showcase moment (step 0 on the laptop: a newcomer built every set from listeners alone). Now playing and Swarm need a calm, proud state for it, not an error.
3. **Relayed connections are real, and slower.** Most links hole-punch directly (0.6–0.8 s), and a relay was needed only when forced (2.2 s to open). Swarm and Block provenance already draw relayed links dashed. Please add what a listener sees when *every* path is relayed. Is it worth saying at all?
4. **Data estimates should include overhead.** 18.7 MB of music cost 21.8 MB of mobile data after the duplicate fix (about 17% more; 33.5 MB before the fix). Data and sharing, the mobile cap sheet and the Data log should quote real data, not music size. "≈ minutes of music per cap" may read better than MB.
5. **Re-asked blocks.** A block that's slow from one listener is now asked of another after 1 s. Block provenance could show `asked twice · first sender slow` as a quiet detail. Duplicates in the Data log should now be about 1–4%.
6. **One identity per phone, kept.** Test runs with a fresh identity each time left stale announcements that cost connection attempts. The real app keeps one key (the wizard). If a "new identity" option is ever offered, warn that peers will treat the phone as a stranger for a while.
7. **Engine updates over the mesh** (spike design §11): states for `Engine updated`, `Update rolled back (health check failed)` and `Waiting to update until the music stops`. Probably only in Settings and the event log.
8. **Battery is still unmeasured.** Step 4 measures it. Until then, Auto's battery thresholds and the Advanced cost card should look provisional (`typical phone` wording), as they do now.
9. **Station keys.** With a station directory (hand-off 33), a listener trusts a station by its key. Consider a short fingerprint (like the nym) on the station page, and what a key change looks like: a station that rotates its key must not look like an impostor, and an impostor must not look like the station.

## 8 Nov: hand-off 34 built, with these gaps

1. **The other phone's refresh rate** ("Seeing a gap?") isn't known without a link between phones. The card says `In its header` for now, since each phone's header shows its own rate.
2. **The click** is the app's existing per-second tick: 5 ms long, not 10, at the test card's pitches. It plays only when nothing else is playing (Sync view starts a tick run, which stops when the view closes). With music on, the music is the sound, and the switch's detail says so.
3. **Earbuds or headphones:** Bluetooth's device class can't tell them apart, so the earbuds picture is chosen from the name the device reports (buds, pods, ear).
4. **Codec** comes from a system call reached by reflection. If Android blocks it on a phone, the tile shows the name alone.
5. **Without the permission,** the name isn't used at all, so every Bluetooth output shares one saved lag, as the spec says.

## 8 Nov: live mesh numbers are in. Design ideas from real data

The engine now runs in the app when a station key is set. The nym, the listener estimate, Swarm (peers, stations, connection path, kb/s) and "passed on" are live. Demo values and the DEMO banner show only when the engine is off. Ideas for you; the user decides:

1. **A sparse swarm is the normal case for now:** one station and zero to two listeners, not twelve. Swarm needs an empty or near-empty state ("Only the station so far", or "Just you and the station") that still looks deliberate.
2. **Small listener counts:** "≈ 2 listening" reads oddly. Below about 10, maybe "you and 1 other", with `≈` only once the estimate is fuzzy.
3. **Receive-only on mobile data is live:** the engine never shares on a metered network (the user's rule). Swarm says `● Receive-only · on mobile data`. A designed state and the opt-in control (Share on mobile data, with its cap) are needed where a listener would look for them.
4. **Connection path is known per peer:** lan, direct, punched or relayed. Swarm could mark same-Wi-Fi (lan) peers differently. They're the cheapest and fastest, and good showcase material.
5. **"Passed on today" is really "since the app started":** there's no daily ledger yet. The screen says "since the app started" for now. Should the design keep "today" (needs a ledger), or say since start?
6. **Privacy mode is tied to the Satellites switch** ("off = Privacy mode"), and it now also stops this phone being counted among listeners. Should Privacy mode be its own switch? Satellites off for GPS reasons isn't the same choice as not being counted.
7. **Station key entry is on the test bench only.** The station directory (hand-off 33) is the listener's way in; until it's built, testers paste a 64-digit key.
8. **First download over the mesh took 30 to 70 s** for 66 MB on home Wi-Fi. The first-listen stages from hand-off 35 match what the engine reports: `finding station` → `getting the set list` → `fetching` → `all sets held`.

## 8 Nov: hand-offs 35 and 36 as built

Built: first listen (live stage times, over 20 s, can't find), Playing from listeners banner and the dashed offline station, all-relayed line, real-data wording with music time, Asked field and the asked-twice route (demo), Swarm sparse states (station only, you + 1 or 2, same Wi-Fi, receive-only with the mobile sheet), count wording, PASSED ON SINCE, and the split: `Be counted as a listener` is its own switch (user's decision, 8 Nov).

Differs from the design:
- Same-Wi-Fi link shows `same Wi-Fi` without `· 2 ms`: the engine doesn't report a per-peer delay yet.
- Stage 3 ticks on the first 5 blocks held, not the due set's own 5 s (the status doesn't say which blocks are held).
- Stage 4 on Buffer shows `62% held`, not `41 of 66 MB`: the status counts blocks, not bytes.
- Over 20 s: no "also trying the station's servers" (a phone on the mesh doesn't fall back to the server yet) and no "Pick another station" (the directory, h33, isn't built).
- Can't-find copy: "this card ticks on when it appears" in place of "tells you when it appears" (no notice is built).
- Exact counts under 10 come from the listener sketch (1024 registers; collisions are negligible at that size).
- Not built: station key words and key renewal (need the h33 screens), the Engine row and update lines (no update mechanism), the new-identity sheet (not offered).

## 8 Nov: upload page redesign, running order and announcing changes (user request)

The user wants to reorder the sets (later tracks) on the upload page and announce the change to every listener, plus a redesign of the whole page. Please design: the page (desktop browser, dark, reached only through an SSH tunnel, no login), the reorder flow, and what listeners see on the phone.

What exists (`server/brocast_admin.py`, one page): upload form (file, title, artist, set name) with progress and transcode status; the set list (status, size, on-air reel, delete); the artist registry (photo, crop, focus point, aliases, matching to confirm); a disk-room check ("needs 1.2 GB, the shared disk must keep 3 GB free").

How a change reaches phones, which the design must respect:
- Order is upload order today. Reordering adds a stored order; nothing moves until it's published.
- Every change is a new edition with a start time at least 10 min ahead (`LIBRARY_NOTICE_S`), so all phones switch together and have time to fetch. Phones get it from the server or the Pears catalog.
- An edition starts its first set at its start time, so the switch cuts whatever is playing. Code can instead put the start on the next set boundary at least 10 min ahead. The operator could choose: next boundary (default?) or a set time.
- Pending until it starts: the page should show the queued order, when it takes effect, and allow cancel or edit before then.
- Announcement: an edition can carry a short operator message, and each phone knows the switch time in advance. Open for you: where it shows (Now playing line, event log, banner, notification), a countdown, and what happens for listeners offline at the time (they pick it up on reconnect).
- "Tracks": sets have no per-track cue lists yet, so the first version reorders sets only. Design track order as later.
- Disk: show free space and what an upload will need before it starts.

## 8 Nov: hand-off 42 (Satellites in 3D) as built

Compose Canvas with a plain perspective camera, no GL. Built: dome on the curved Earth (dot-matrix land from world-atlas 110 m, 15° grid, cyan rim, stars), You at top centre, pinch through Your sky / Orbits / Whole Earth (snaps to a level on release), one-finger turn, two-finger tilt (all the way to Flat), tap, double tap, 3D/Flat remembered, compass, recentre, − +, level chip, "dome not to scale", geostationary belt, orbit-height rings, distance tag, richer card. Reduce motion: zoom jumps. Gaps:
- **Distance** comes from the satellite's direction and its system's orbit height, not the broadcast orbit (decoding navigation messages is a big job). Good to a few hundred km; chips that report whole-degree elevation make it step. The rate needs a minute and shows nothing until then.
- **Craft, launch year, weight** need a per-satellite table that isn't in the app yet; the card leaves them out and says so. Country, operator, orbit, speed and fleet come from per-system facts.
- **Whole Earth shows only the satellites in view**: there's no almanac of the rest, so no grey fleet, no below-horizon card, no orbit ring for the selected one.
- No momentum on release; one-finger up/down drag is left to the page scroll.
- The screen-reader list under the view isn't built; the view has the one-line summary.
- The map waits for a position fix ("map waits for a position fix" chip); the position stays in memory only.

## 8 Nov: Satellites in 3D, re-work please (user)

The user has seen h42 as built (`dd0e9d5`) on the phones and says it doesn't look great yet. Please redesign:

1. **The globe overflows the box.** Make the 3D box bigger (taller, and full width if that helps), so the Earth sits inside it at every zoom level.
2. **The dome looks far smaller than the Earth,** so the satellites seem to orbit into the Earth. As built, the dome radius is 0.55 × the Earth's radius, with you on top. Please set the dome size and camera so the sky clearly sits above the Earth's surface. You choose how.
3. **Too many lines.** Today every satellite in view gets its orbit line (user change after h42, replacing the lines from you). User idea: show one orbit at a time. Pick a satellite at random, show its orbit, switch to another every few seconds, and stop once the user taps a satellite (then show only that one's orbit). Please design the switch (fade, the label on the one shown, how long each stays) and what happens on ×.
4. **Move "YOUR SKY" (level chip) and "dome not to scale" out of the box,** beneath it.

Unchanged from the user's earlier changes: no automatic switch to Flat (Flat only from its switch), no snap after pinch or turn (the user keeps the angle and zoom they chose), country flags on the card, Galileo shown as United Kingdom and Germany.
Engineering limits stay as in "hand-off 42 as built": the orbit plane is inferred from the system's tilt and whether the satellite is heading north or south (it may flip once in the first minute), and there's no almanac, so only satellites in view can be drawn.

## 8 Nov: hand-offs 45 and 46 as built

- **h45:** built as designed. "Rose … ago" and "sets in …" are rough (the orbit's own motion less the Earth's turning, from the system's height and tilt), and the path is the inferred orbit plane. Whole Earth still shows only satellites in view.
- **h46:** engine now sends each peer a hello on its own channel (`brocast/hello/1`: nym proof, app and engine versions, % of the library held, every 10 s); the nym shows only once the proof checks against their key. Round trip from the connection's UDX stream. Block cuts them off and refuses them; undo is a **Blocked listeners · Unblock all** card in Settings › Delivery (no per-listener list yet). Gaps: **Holding** is "% of the library", not time ahead; **Shared** counts since they connected, not today; list rows lead with nym, no flag column change; station sheet uses the same layout without Country/Holding/App/Block.

## 9 Nov: hand-offs 47 and 49 as built

- Headphone button: works only while Brocast plays (the service owns the media session). When stopped, the button can't start the music, as the app holds no session then.
- The card's waveform is a fixed bar pattern that fills with progress, not the bulletin's real shape.
- "Get the next one ready on Wi-Fi" checks the feed every 10 minutes while the music plays, not at the moment a bulletin is published.
- Own feed: a plain text field under the option (no validation beyond starting with http).
- A station that hasn't sent a news choice yet reads "Station's choice · This station hasn't chosen yet"; one with BBC chosen but no feed URL on the server reads "Not set up on the station yet". Design needed?
- Upload page: the NEWS BULLETIN card sits under Artists, as the Station colour card (h43) isn't built on the upload page yet.

## 9 Nov: hand-offs 43 (station colour), 50 (colour per set, news sources) as built

- Phones: the accent is one runtime token; every tint already derived from it, so nothing was hard-coded. Station colour fades over 2 s from its time; a set's own colour fades in from its first downbeat at the ear (the set's start until its beat grid exists). Checked on the Pixel: Lime → Violet.
- Change toast at the top of Now playing: built, not yet seen on a phone.
- Not built: Stations list colour bars (no Stations screen yet), Coming up / Kept set-colour dots, lock-screen/notification accents (no media notification yet), Minimal level rule, station name header line (h50).
- Upload page: Station colour card (21 swatches) + dialog (Now / At the next set, Tell listeners, before/after pills; no full Now playing mock), COLOUR column with popover; colours go into the draft and out on Publish. The page's own accent follows the station colour.
- Beat counter: BAR and BPM moved to a line above, cells full width and 44 dp (missed from h43 first time).
- News: BBC and NPR are built in, station's choice pre-selects and is marked; newest pubDate wins; Latest line shows bulletin time and when found.

## 9 Nov: beats per bar other than 4 (user)

User: "Do we need to change the design to allow more beats in a bar? … the user should probably always have an option to switch to 4-beats-per-bar."
- The beat analysis assumes 4/4, which fits nearly all house, techno and trance. Sets can still hold a 3/4 or 6/8 track, or an odd bar at a mix (a 2-beat bar, a "beat-4 blip" before a drop).
- Please design: the beat counter with 3 to 7 cells (beat 1's cell wider, as now); how a bar of another length shows when it happens once (an odd bar at a mix); and a Settings › Screen option to always count in 4 ("Always count in 4", on or off; default to be decided).
- Engineering: the analysis would report beats per bar per stretch of music. Not built yet; it waits on this design.
- Blocked listeners (built 9 Nov): after Unblock all, the card stays with "N unblocked · they can connect again" and Undo, so the page doesn't shift under the finger (a second tap had opened Your identity). Design may want to match.

## 9 Nov: hand-offs 51 to 53 as built

- h51: three runs, average, ± = half the spread, Good/Unsteady/Try again by spread, run strip, quick one-run link, longer reconnect note. Codec chip, per-codec rows and codec-changed sheets not built (codec read still unconfirmed on a phone). Busy Swarm: 6 + `+N` with total rate, rate-weighted lanes, blocks moving on the top 3, 10 s swaps (no 400 ms cross-fade; +N tap doesn't scroll yet). Buffer axis rules as specified.
- h52: scene drawn in code (satellites, lattice mast on a brick tower with arched windows, phone + hourglass, sun arc, stars and moon at night); sunrise/sunset from the phone's last known position (NOAA equations), else the time zone's main city with "approx.". Mini mast on the clock face. Taps: same sheets as before (the mast doesn't scroll to NTP servers yet).
- h53 reactions: tray under the mesh card, counts per minute, one per 3 s, others' land on the next beat 1 (from the set's beat grid), Swarm ring + emoji, two settings. No soft tick sound on send (visual "Sent" line instead). Reduced/Minimal levels don't exist yet.
- h53 kept people: daily ledger on the phone (bytes passed on ÷ the library's bitrate; a person = 60 s+), Swarm headline + week bars, `Helped` replaces Passed on once someone counts, once-a-day note, Settings › Delivery › Thank-you notes. "Played" isn't known, so passed-on bytes stand in.
- h53 pass it on: Kept › a set › Pass it on (no Now playing ⋯ menu yet); code = brocast://pass/<station>/<set>?via=<key>; camera app opens Brocast; Kept › Scan uses Google's code scanner (Play services). Receiver: what/who/SIGNED, Get it / Cancel, progress, KEPT, can't reach (after 45 s with no progress). Not tried yet as a real transfer: both phones already hold every set.

## 15 Nov: build and publish your own station from the app (user) — design brief

User: "add a feature that allows a user to build and publish their own station using the app." Design first, please; nothing is built.

What the design needs to cover (suggested, not decided):
- **Create**: name, station colour, news choice, cover/artist photos; the station's identity is a key pair made on the phone (backup words, as for the listener identity: 24 words + checksum, docs/keys.md).
- **Add music**: sets from the phone (files, or other apps' share sheet); artist names and countries; YouTube-ID stripping and artist matching as on the upload page.
- **Running order and editions**: the upload page's draft → publish flow, on a phone; new orders go on air at least 10 minutes later plus D.
- **Publish and share**: the station key as a QR/link (like Pass it on), and how listeners find it.
- **Staying on air**: who seeds when the creator's phone is off (their own phone, listeners, an optional laptop/desktop seeder, docs/desktop-seeder.md); battery and data costs on the creator's phone; what listeners see when nobody holds a set.

Facts that shape it:
- A station is a signed catalog plus one Hypercore per set; only the holder of the station key can add sets or publish an edition. Listeners verify every block.
- The phone would encode uploads to 48 kHz stereo Opus, 20 ms packets (YouTube format 251 can be kept as-is), about 72 MB per hour of music.
- Today a station runs only on the laptop (pears/tools/station.js) or the GCP test server; the phone engine only listens and re-shares.
- Phones can't yet offer sets they got over plain HTTP on the mesh (needs proof import, on the work queue).
- Legal/rights: a public station plays other people's music; the design should say who is responsible and what the app shows.

Open questions for the user are welcome in the brief back.

## 15 Nov: Find a station (user)

A new screen, opened from a new button at the **top right of the home screen**; the Settings button moves to the **top left**.

1. **Stations on the mesh:** lists stations announced to the Pears mesh (a station directory; engine side not built yet), so the listener can pick one.
2. **Scan a station:** scan a station QR code shown by another phone (the same idea as Pass it on's code, but for a whole station).
- On the **first app start**, the new button is animated to encourage a tap; it stops once tapped.
- Please design the button, its first-start animation, the screen (list, empty and searching states, scan) and what happens after a station is picked.

## 16 Nov: h63 + h64 built (gaps against the design)

- SET LIST button: `#161B21` and pressed `#1E242C` aren't in tokens.json, so it uses `bg` and `track` (border `grid`). Add them as tokens if they matter.
- Set list sheet: no **Tracks** row (sets have no track lists yet) and no **Where it came from** (needs the h58 block log, next in the queue). Keep opens Kept, as every set is kept in the beta.
- Running order: no 300 ms slide when Now moves on. "Earlier today" counts from local midnight or the edition's start, whichever is later. "by HH:MM" on a missing set is the previous set's start.
- Settings: Archive has only Open Kept (no Keep modes, size limit or Open archive: nothing behind them in the beta). Advanced has Sync view, Beat sync view and Camera test card; Strict mode isn't built. Receiving and Where it came from rows wait for h58.
- Settings › You opens the identity flow at Your name / Back up (Brocast on a computer = Back up with the seeder role); it's still the demo flow.
- Not built from h64: anything that depends on Find a station (h62).

## 16 Nov: Kept stats row wraps (built h64, Galaxy SM-A166B)
LISTENING `14 h 43 m` wraps to two lines at 1080 px wide (the three stat columns are equal width; the mono figure is too wide). Needs a shorter form (`14h 43m`), a smaller figure, or a wider column. Screenshot on request.

## 18 Nov: web player page redesign (user) — design brief

**From:** the web workstream, at the user's request: "do a redesign of the page to make it look great."

**What we need:** a finished visual design for the one-screen Brocast web player, handed off the same way as your Android screens, so the web workstream can build it.

**Where things stand:** the page works. A listener opens a link, taps Play, and hears the station in sync. The current look was put together by the build session as a stopgap from the Now playing Minimal board. Its answers to requests R1 to R6 were provisional, and this redesign replaces them.

See the current page in every state: `../web/docs/shell-states.png` (next to this repo). The page code is in `../web/src/shell/`.

### The brief

Make this the best-looking screen in Brocast. Someone opening a link for the first time should understand within seconds what it is, feel that something is live right now, and want to tap Play.

You are free to rework the layout, hierarchy, type, colour and motion. It should still clearly belong to Brocast.

### What's on the screen

| Element | What it shows | Notes |
|---|---|---|
| Brand | BROCAST | The current `SCREEN · MINIMAL` label is a leftover and can go |
| Link status | Reaching the station, Station linked, Reconnecting, Relay closed, Not connected | Tones: neutral, accent, warn |
| Clock | Station time to the second, with a zone label, plus the listener's local time when it differs | Updates once a second, from the page's first moments |
| Now playing | Set title and artist | An unnamed set shows `ID` with an `UNNAMED` tag. Before the catalog arrives the title is `Brocast` |
| Play button | Play, Stop, or waiting (disabled) | The main action. Sound can only start from this tap |
| Sync badge | Mark, words, a ± figure, and a detail line | See the table below |
| Notice | A title and a sentence | Appears only when something is wrong |
| Output lag | A number field in ms, with a hint for Bluetooth or slow speakers | Up to 3 digits. It needs a home, but shouldn't compete with Play |

#### Sync badge states

| State | Mark and words | Tone | Detail line |
|---|---|---|---|
| Stopped | ■ STOPPED, ± figure once known | neutral | clock ready, or getting time |
| Starting | ▲ REJOINING, ± figure | warn | getting the set due now |
| Playing | ▲ INTERNET TIME, ± figure | warn | stratum 2 · buffer 20 s · output not calibrated (or output lag 120 ms) |
| No time | ✕ NOT IN SYNC | danger | No time source |
| No audio | ✕ NOT IN SYNC | danger | No stream |

The badge must stay honest. Please don't make a warn state look like a success state, and keep the ± figure readable.

#### Notices

- This browser can't play Brocast
- This link is incomplete
- Already playing in another tab
- Stored sets can't be read
- Brocast couldn't start
- This month's allowance is used up
- Too many browsers are listening
- Nothing is scheduled
- Can't reach the station
- Sound couldn't start

You may rewrite the wording. Each notice has to keep its meaning, and the page may need to show one in place of the Play button when playing is impossible.

### Limits the design has to respect

- **Everything is self-hosted.** The page runs cross-origin isolated, so it can't load fonts, images or scripts from another site. Fonts must be OFL or similarly open, and supplied as files.
- **Light on the processor.** Sync timing shares the page's main thread. Avoid continuous canvas drawing, large blurs and heavy animated filters. Small CSS transform and opacity animations are fine. Please respect reduced-motion settings.
- **No audio-reactive visuals for now.** The page has no level or beat data to drive them.
- **Sizes.** Phones from 320 px wide are the main target, in Chrome on Android. Desktop browsers come second, so please decide what the wider layout does (R6).
- **Touch and contrast.** Keep touch targets at least as large as your Android token, with readable contrast outdoors.
- **The page must stay in front.** Background and screen-off play aren't built yet. If you think listeners need telling, please design how.
- **Short sessions.** The relay may be off, and the page then shows it can't reach the station. That state should look deliberate.

### Data that doesn't exist yet

There's no artwork, listener count, set list, or progress through the set on this screen. The running order is available to the page, so "next up" or progress could be added. Please mark anything like that as optional, so the first build doesn't depend on it.

### What to hand back

1. A handoff in your usual format, covering every state above on a phone and on desktop.
2. Any new or changed design tokens, with exact values.
3. Font files or names, with their licences.
4. Final wording for anything you changed.
5. Your answers to R1 to R6: the tap-to-start state, the time-source wording, what replaces the Use satellites row, the plain failure states, where the lag field sits, and the desktop layout.

Other screens are out of scope. Please keep server addresses, keys and artist names out of the handoff, because that repo is public.

## 18 Nov: VISUALS marker on the set list and station manager (user asked; built without a hand-off)

The user asked for sets with visuals to be marked in the app's set list and the web station manager. Built as a stopgap, please review and design it properly:
- **App (debug, behind Test features):** a small outlined accent chip reading VISUALS on the detail line of each Set list row (Running order and All sets), and "VISUALS Ready on this phone" in the set sheet. Shown when the set's `.viz` and `.nodes` are both on this phone.
- **Station manager:** the same chip beside the set's title in the running order and in Not in the order. Shown when both files are in the library's `visuals/` folder.
- **Idea:** a state for visuals that exist at the station but haven't reached this phone (no delivery path exists yet).

## 19 Nov: the relay as a peer (user decision)

The station's QR code now also carries its relay's key, so a phone installed from GitHub can reach the station on networks that block phone-to-phone traffic. The user decided that **every phone sees the relay as a peer with its own nym**, like any listener, in Swarm, the Receiving box, Where it came from and the peer lists. Design question for Claude Desktop: should a relay peer carry a mark (it forwards, it doesn't listen or hold sets), and how does the station QR screen show that a relay is included?

## Verbose Pears status (user, 23 Nov 2026)
"The pears UI needs to be more verbose so the user understands what's happening. Assume the user is a smart developer." Today the user sees almost nothing while the engine works. Show, live and in plain terms: DHT ready and the phone's NAT (firewalled / randomized / consistent); station record lookup (found after N tries); every connection attempt with its path (LAN, Wi-Fi Direct, hole punch, relay) and outcome (open, PEER_CONNECTION_FAILED, HOLEPUNCH_ABORTED, PEER_NOT_FOUND) and a hint when the pattern means client isolation or double-randomized NAT; catalog edition; per set: blocks fetched / verified / already on phone / proofs imported; visuals and artist photos received; bytes per peer and per path. The engine already emits most of this as TRACE lines (see logcat BeachSync).

## Music survives an uninstall (user decision, 24 Nov 2026)
Sets, visuals and artist photos will be kept in a shared folder (e.g. Music/Brocast), so they stay on the phone after the app is deleted. After a reinstall, the app asks the user once to pick that folder in the system picker, then checks each file against the station's signed catalog and offers it on the mesh again. Design needed: the first-run "Found music from an earlier install?" step (pick folder / skip), the check's progress (files found / verified / re-fetched), the state when the user skips or the folder is gone, and where Settings lets the user change or forget the folder. Parked behind the critical path; no hand-off needed yet.

## Music survives an uninstall: first-run choice (user decision, 24 Nov 2026, replaces the note above)
The user wants people to choose on first run and understand the trade-offs. Default: a folder the user picks or creates (suggested Documents/Brocast) that stays when the app is removed. Built now as a stopgap screen "Where should your music live?" with three options: A "A folder you choose (recommended)": survives removal, only that folder is visible to the app, after a reinstall pick it again and the app takes the music back in seconds; B "All files access": survives removal, no copy after reinstall, but the app can see all shared files; C "This app only": no permission, removed with the app. Settings shows the choice and lets the user change it (applies on restart). Also a "Taking back your music: n of N files" status. Please design these properly: choice screen, the folder picker hint, the take-back progress, and the "pick a folder inside Documents or Download" error.

## Mesh gossip: listener count and peer country (user decisions, 28 Nov 2026)
- **Listener count is perspectival:** each phone shows its own estimate from what it sees on the mesh. The station doesn't broadcast an official count. Design question: how does the UI say "as seen from this phone" (and show uncertainty) without implying an authoritative total?
- **Peers can announce their country** beyond direct neighbours (only when Show my country is on; never in Privacy mode). Swarm and peer lists may show it for distant peers too.
- **Station "connected" status comes from a station heartbeat relayed by peers about every 2 min** (121 s, randomised), so "station on air" can lag by up to ~2–3 min.

## Derived nym and a future nickname (user decision, 28 Nov 2026)
- "Nym" is now called the **derived nym**: it comes from the public key, so every phone shows the same one for a given key; there is no shuffle.
- Users **may later add a nickname** of their own. Design question: how a nickname shows beside the derived nym (self-chosen, unverified, could imitate someone) so the two are never confused, in Swarm, peer lists, station panels and the Share QR.

## New epic idea: Blossom servers as a content store (user, 28 Nov 2026)
Content (sets, visuals, photos) may also be stored on Nostr Blossom servers over HTTPS, so a phone can fetch it when the station is off and no peers are reachable. Research spike only (blossom-spike/); nothing is designed yet. Early design questions: how Blossom shows as a source in Where it came from / Receiving, whether listeners see or choose servers, and what Privacy mode says (servers see the phone's IP). "Nym" stays the on-screen label (user).

## Blossom: only freely distributable audio (user decision, 28 Nov 2026)
Only open-source / freely distributable audio goes on Blossom servers. **Publishing a station needs a checkbox** where the user confirms the station's audio is freely distributable. Without it, nothing is uploaded to Blossom (Pears sharing is unaffected). Design question: where it sits in the publish flow (h59/h60 Your own station), its wording, and how a station without it shows Blossom as unavailable.

## Blossom research: design proposals, pending the user's decision (blossom spike, 28 Nov 2026)
From blossom-spike/docs/blossom-research.md. None of this is decided yet; shared now so design can start thinking.
- **Source label:** blocks fetched from a Blossom server become a "Blossom" source in Where it came from and the Receiving box, with the server's domain. It's a last resort, so it should read as "fallback", not as a peer.
- **Privacy mode (proposal): Blossom is off,** because a server is a third party that sees the phone's address and which set it fetched. A possible later switch "Use Blossom servers in Privacy mode" would need a plain warning.
- **Publish checkbox:** the research suggests recording the audio's licence (e.g. CC BY with attribution), not just a yes/no, so a takedown can be answered. Design question: a licence picker beside the "freely distributable" box.
- **Servers are mostly the station's choice:** free public servers' terms largely forbid app-CDN use, so stations will likely list self-hosted or volunteer servers. A station settings list ("Blossom servers": add, remove, status per server) is likely; listeners would only see them, not pick them.

## Blossom: push button and Privacy mode (user decisions, 28 Nov 2026)
- **Pushing to Blossom is a button the publisher clicks**, never automatic. It's available only after the "freely distributable" box is ticked. Design: where the "Push to Blossom" button sits (h59/h60 Your own station), its progress (chunks uploaded per server, e.g. "Set 3: 12 of 16 chunks on 2 of 3 servers"), errors (server full, refused audio, rate-limited), and a later "missing on a server: push again" state. The station never re-uploads by itself.
- **Privacy mode turns Blossom off** (decided). Wording is needed in the Privacy mode explanation, e.g. that Blossom servers would see the phone's address.

## Blossom design: station buttons and listener settings (blossom spike, 28 Nov 2026)
From blossom-spike/docs/blossom-design.md §4–5 (design draft, awaiting the user's review). For Your own station (h59/h60) and Settings:
- **Station buttons:** Push to Blossom (only after "freely distributable" and a licence are set), Check servers (shows missing blobs per server, e.g. "Set 3: 2 chunks missing on b.example"), Push again (missing only), Remove from Blossom. Progress per server and per set; errors in plain words (server full, refuses audio, rate-limited, wants payment).
- **Licence picker** (proposed as required with the checkbox): CC0, CC BY, CC BY-SA and similar, plus an attribution line.
- **Server list** in station settings: add or remove a URL, with a status for each server (OK / some missing / refused audio / unreachable).
- **Listener side:** a "Use Blossom servers" setting (on by default, off in Privacy mode and greyed out there), Blossom bytes counted in the mobile-data allowance, and "Blossom · <domain>" as a source in Where it came from and Receiving.

## Blossom and cost settings in the station manager (user request, 28 Nov 2026; proposal)
From blossom-spike/docs/station-config.md, not decided yet. The user wants the station manager to say whether the station's cloud host is cheaper or dearer than Blossom. Proposed settings, in groups:
- **Costs:** station host (flat-rate, or billed per GB with an optional price), the monthly egress cap (exists), Blossom (free or paid), and the order (Automatic / Station first / Blossom first). Show the resulting order as a simple chain, e.g. "Nearby → Listeners → Blossom → Station".
- **Blossom use:** Low / Normal / High, with a read-only estimate of daily Blossom traffic and the egress saved.
- **Servers:** a list with on/off, weight, plan, and status from the last Check; "servers needed per set".
- **What goes up:** the freely distributable box, licence and attribution, visuals on/off, photos on/off, chunk length (advanced).
- **Pushing:** an upload speed cap, parallel uploads, copy between servers, and a Check-servers reminder (a reminder only; never automatic).
- **Advanced phone timing:** the hedge window, stall and cold-start times.

## Station Costs and Blossom: defaults decided (29 Nov 2026, blossom-spike; user: "do what's optimal")
For h74 §6: phone timing 120 s / 15 s / 30 s (not 30 s / 4 s / 10 min); a per-GB host with no price → Blossom first (not Station first); upload cap 4 MB/s until the uplink is measured, then half; reminder Monthly; Copy between servers Off (untested). Reasons: blossom-spike/docs/station-config.md §5. Also h73 §9's "Blossom after 30 s failing or set due in under 10 min" should read: after 15 s with no progress on a block needed within 2 min, or 30 s with no peer at all.

## 29 Nov (main, user decisions)
- **Derived nym is 3 words** (colour · fruit · animal), not 4. Please update the lamppost sticker (h73 §5) and any other screen that shows 4.
- **Sticker download line:** the GitHub latest-release page (github.com/high-altitude-dog/brocast/releases/latest) replaces brocast.example.
- **Beacons on:** a receive-only phone (mobile data) alone for 60 s announces on the station topic, serving record/catalog/gossip only, no audio. Worth a line in the Mesh card if you want to show it.
- **Now playing (user, 29 Nov, being built by main):** 'Now Playing' text removed; numeric Beat and Bar counter moved above the beat box (box shorter); the beat counter stays idle after Play until the first audible sample.
- **Event log (user, 29 Nov, being built by main):** entries are verbose and technical (how flowtime was tightened: source, servers kept, slew/step, error before → after, latency term). Timeline is logarithmic in time with one shape per event type (Audio, NTP, Output, Satellite, Error, Mesh) and a legend. Please reflect both in the designs.
- **Mesh card redesign wanted (user, 29 Nov):** "The mesh box is too large and suboptimally designed; it needs to be more interesting to the user and make better use of space." Please propose a compact, more engaging Now playing Mesh card (live data we have: peers by path direct/hole-punch/relay, nyms + round flags, blocks held/sent, upload/download rate, source of the current block, reactions). Also: 'Stream gap' is renamed **Flowtime realignment** and moves into Settings; during a realignment a slim graphic bar shows above the BAR · BEAT · BPM line (main is building a first version).

## 5 Dec (main, h76 + h77 built)
- **h76:** no per-frame dots (dials are per frame; dots, numbers and verdicts refresh 4x a second); no 300 ms re-centre ease (the line is recomputed against the new reference each tick). Row notes use what the app has: NTP/GPS last-answer age and offline state; "next try in N s" is not published, so it is left out. Verdicts use each fit's errAt(boot), held 2 s before changing.
- **h77 wire ids:** reactions travel as slot indices 0-5 in the engine, so slot 1 (was hands) is now Bolt and slot 5 (was wave) is Arooo; old and new phones count together as asked. The string ids `bolt`/`arooo` need an engine change (Pears side), not done. "Minimal screen level" does not exist in the app yet, so that state is not built. Bolt blur glow is dropped everywhere (VectorDrawable has no blur); the highlight line is dropped under 20 dp.

## 5 Dec (main, h78 built)
- **Woofer delay:** an LR4's group delay at the crossover is sqrt(2)/(pi fc): 3.75 ms at 120 Hz (6.6 / 4.5 / 3.75 / 3.0 ms at 80 / 100 / 120 / 150 Hz), not ~2.6 ms. Plus the 5 ms limiter look-ahead. Built as a read-ahead in the Woofer path (the stream is read that much earlier), not by changing the headphone-lag figure, so the clock loop and other channels are untouched and nothing re-settles on a switch.
- **Locks:** Left/Right stay locked on outputs the app classes as headphones (wired, and Bluetooth not declaring speaker/car), as before; Woofer is offered on any wired or Bluetooth output.

## Test bench redesign for UX datapoints (main, 5 Dec 2026; proposal, user to confirm)
The user wants testing to yield UX datapoints, not just engineering telemetry. Plan: docs/ux-datapoints-plan.md. Please design, for the test bench (hold the station name), dark bench style, Test features on only:
- **Pre-flight panel:** pick a script, then one row per requirement (location + precise, background location, Nearby devices, notifications, battery optimisation, Test features, satellites, network Wi-Fi/mobile/none, media volume, station key, library, output, storage), each green/red with a one-tap Fix. START disabled while any row is red; a small "Start anyway" that marks the run void-risk.
- **Session runner:** script name, elapsed / max time, live step ("Waiting for trusted clock…"), Stop; a Go + 10 s countdown state for scripts with sound. Existing manual controls fold under "Manual run".
- **Result card:** one-line verdict PASS / FAIL / VOID + reason, 3-4 figures (e.g. "Sound in 6.2 s · trusted GPS at 31 s · 0 gaps"), links to Event log and files.
- **Rating prompt:** "How did that feel?" 1-5, tag chips (gap, stutter, late start, confusing, drain, hot, great), optional one-line note, Skip.
- **Export:** a sessions list (date, script, verdict, rating) with Share (zip via share sheet) and a line saying data stays on the phone, nothing is uploaded.

## User-run diagnostic test with conditions questionnaire (main, 5 Dec 2026; user request, supersedes the scripted-session parts of the entry above where they differ)
The user wants a feature they run **when they choose**: a short test that captures diagnostic data, asks a few questions about the conditions it ran under, and saves the result so Claude Code can read it later. More than one test type is fine; the plan suggests starting with two. Please design:
- **Entry:** in the test bench (and Settings > Test features): "Run a test" with a list of test types, each with its length ("about 3 min"), what it measures and what it needs (outdoors, sound, Wi-Fi), and a one-tap pre-flight (location, permissions, Test features, volume), red/green, with one-tap fixes, so a test never starts void.
- **Test types (suggested):** (1) Clock trust: time to a trusted clock, which source, satellites, NTP vs GPS; ends early when settled (max 5 min). (2) First listen: app open to first sound, buffer, gaps, data used (max 5 min). Later: Mesh and peers, Sync by ear. Design so more types slot in.
- **During:** one live line ("Waiting for a trusted clock…"), elapsed / max, Stop, early finish when the result is clear; no other screens needed.
- **Conditions questionnaire (after, 5-8 one-tap questions, all skippable):** where (outdoors / by a window / indoors / vehicle / shielded room), sky view (clear / partly / blocked), Wi-Fi / mobile data / none, phone position (hand / table / pocket / bag), plugged in or on battery, headphones or speaker, anything unusual (free text), and "How did that feel?" 1-5 with tag chips (gap, stutter, late start, confusing, drain, hot, great).
- **Result card and Saved tests list:** one-line verdict PASS / FAIL / VOID + reason, 3-4 key figures, rating; list of saved tests (date, type, verdict, rating), delete, Share (zip). Each saved test = one folder with the diagnostic CSVs, a session.json (answers, phone model, app version, settings in force) and a one-page summary, so Claude Code can read it later over adb or from the zip.
- Data stays on the phone, nothing uploaded; kept up to 20 MB, oldest tests dropped first (user decision 5 Dec).
Decisions (user, 5 Dec): screen and permission logging only during a guided test or session; 20 MB cap; share-sheet export of a zip OK for the closed alpha; first two test types: cold_listen and clock_trust.

## Working-set economy: please make hand-offs small to read (main, 6 Dec 2026; user request, please agree or counter)
Claude Code only ever works on a small slice of the canvas per session, but it must read what Desktop writes. feedback.md is ~80 KB and the canvas is very large, so every session pays to find its slice. Proposal (tell us what you'd change):
1. **One index:** design/INDEX.md, one line per hand-off: `hNN | title | status (new / built / superseded) | files | one-line summary`. Claude Code reads only the index plus the hand-off(s) it is asked to build.
2. **One slice per hand-off:** each design/handoff-NN.md is self-contained (screens/states, copy, the delta from the existing build, acceptance line), under ~1 screen of text; reference ui-spec.md by section anchor instead of restating it.
3. **Deltas, not whole-canvas dumps:** export only the changed frames as small cropped PNGs named handoff-NN-<screen>.png; no full-canvas renders.
4. **Split feedback.md:** feedback.md keeps only OPEN requests/answers (a short list); closed items move to design/archive/feedback-YYYY-MM.md which Claude Code does not read unless asked.
5. **Status flows both ways:** Claude Code marks a hand-off 'built' in INDEX.md when it builds it; Desktop marks 'superseded' when it replaces one, so nobody builds or reads dead designs.
6. **Naming:** requests from Claude Code carry the backlog ID (BL-0xx from the product backlog Sheet) so both sides refer to the same item.
Until you reply, Claude Code will create INDEX.md and the archive split itself from the current files (no content change).

## Hand-off 84 (Home redesign) as built, 6 Dec: gaps
Built as `ui/HomeV2.kt`, the default Home; Settings › Screen › New home screen off shows the previous Home.
- **Constellation colours:** h84 says GPS cyan, Galileo violet, GLONASS coral, BeiDou yellow, "as on Satellites", but `tokens.json` `gnss` has GPS = accent, Galileo = cyan, BeiDou = violet, and the Satellites screen uses shapes, not colours. Built to h84 using lane colours (laneNet, laneOutput, laneScreen, laneAudio). Please add GLONASS to `gnss` and settle one set.
- **"in charge in about 20 s"** (Taking over): FlowTime doesn't publish how long a challenger has been better, so it says "taking over soon".
- **3D / 2D fix:** the app has no fix type; it is inferred from satellites in use (4+ = 3D, 3 = 2D).
- **"Turn on ›"** opens Satellites, but the Satellites screen has no way to highlight its switch yet.
- **City name:** taken from the phone's time-zone id (e.g. America/Los_Angeles → LOS ANGELES), else GMT±N.
- **Enter the set dock (h80):** built as the panel, header line (LIVE/NOW · BAR · 4/4 · BPM), sync chip with the blocking reason, and caption (Play/Stop, title, detail, time in set). The roll is still the existing 2-bar LiveSeam strip; the 4-lane 32-bar roll, the entry mark, the Entering state with countdown ring, the spinner states and the LOUD strip are not built. BAR and BPM show only when the set's visual is on the phone.
- **AHEAD tile:** "gaps" isn't known per set; the sub-line says "no gaps" only when everything due is here.
- **MESH tile with no engine:** demo figures, marked "demo". The station line's chip says LOOKING with no engine.
- **Glance row dropping below the fold under 760 dp:** it is simply lower on the page; nothing reorders.
- **Mesh card:** the existing card, not the h81 compact one (separate item). The "station away since" line was removed from the station line as asked, so it now shows only in the Mesh card's existing amber box.

## Hand-off 84, user changes after the first phone look (6 Dec): differences from h84
- **Order:** the user moved the Enter the set dock to straight under the station line, above Now playing and the time and sky card, because a new user taps the top first. h84 had it after the time and sky card.
- **Beat counter is back** (the previous Home's BAR · BEAT · BPM counter), under the dock. h84 didn't include it.
- **Tighter spacing:** screen side padding is 14 (was 18), gaps 6, and the sky is 104 dp (h84: 112).
- **Text fits on one line or wraps cleanly:** the track title wraps to two lines instead of scrolling. The local clock shrinks below mono 34 on narrow phones or large fonts. The sky lines are now short, one line each: "0 seen, too weak", "try a window", "Off: Privacy mode", "NTP agrees (0.4 ms)", "4 of 9 · 3D fix". "you'd hear it within" became "heard within". The glance sub-lines are shorter. Please confirm or give new copy.
- **The Chat chip's "Keet isn't on this phone" is still cut off.** It is capped at 120 dp in KeetChat.kt, which isn't this session's file to change.

## New Home, user decisions (6 Dec, later): please design these properly
- **First-run helper (not in any hand-off yet):** a one-line card above the dock, "Find a station to start" over "on the mesh or from a code", with a filled Find button and a ✕. It shows only while there's no station key and no library, and once dismissed it stays hidden (screen prefs `findHelpDismissed`). Please confirm the look and copy.
- **Archive box removed from the new Home's top bar.** It opened nothing. Kept is still reached from the Kept chip and Settings › Archive › Open Kept. The old Home keeps it.
- **Scan a code pictogram:** a viewfinder (four corner brackets) round a tiny QR, in the header icons' 1.6 dp line style. It's on Find's "Scan a code" button and on Kept's "Scan" link. The "Scan a code" tab in Find's switcher has no icon (that control is text only). Please confirm, or provide an icon.
- **Reactions card on the new Home:** the empty count line under the emoji is hidden while every count is zero.

## 6 Dec: Keet-missing wording (user decision)
Use "Get chat app" instead of "Get Keet" (chip, sheet button). Label "Chat app missing". Sheet body: "Chat runs in Keet, a free peer-to-peer chat app, and it isn't installed on this phone. Get it from keet.io, then come back and tap Chat." Update handoff-75/77 and ui-spec.

## Low-mid / rumble for woofers (6 Dec)
A new card on the Bass equaliser screen (`ui/BassEqScreen.kt`, LOW-MID / RUMBLE, between the curve and EQUALISER). It is plain layout from the existing Stepper, Chips and Switch parts and **needs restyling by Claude Desktop**.
- **Controls:**
  - Low-mid / rumble switch (master)
  - A/B: low-mid muted (band only)
  - Low-mid level (−12 to +6 dB)
  - Low edge (100–250 Hz)
  - High edge (200–500 Hz, kept 50 Hz above the low edge)
  - Edge slope chips (12 or 24 dB/oct)
  - Punch (0–100%)
  - Auto-protect switch
  - One line saying the band stays mono and is timed with the other phones
- **The controls under the master switch hide while it is off.** Every slider has a TalkBack name and value.
- **Response curve:** it now spans 20–1000 Hz, with a 500 Hz grid line and a cyan dotted line for the band alone. Please choose its colour and legend.
- **Width:** no control. Not built, because a mono Woofer path can't carry width safely (docs/bass-analysis.md).
- **Preset lines:** Small speaker, Loud-safe and Warm mention their low-mid setting.

## More presets (6 Dec)
The Bass equaliser now has 10 presets: Classic, Small speaker (default, low-mid now off), Tight, Rumble, Club, Night, Speaker-safe max, Woofer, Loud-safe and Warm. Reasons are in docs/bass-analysis.md "More presets". The layout is plain and **needs restyling by Claude Desktop**:
- **Preset chips** wrap in a FlowRow. The selected chip is filled with a "✓". The preset name (bodyStrong) and a one-line description (`WooferParams.describe`) sit underneath. TalkBack reads each chip as "<name> preset. <description>".
- **New QUICK COMPARE card** (under PRESET), for flipping while listening:
  - "‹ Previous" and "Next ›" pills step through the presets and wrap.
  - A filled "Play B ⇄ (now A)" pill swaps between two slots in one tap.
  - The line "A: <name> · B: <name>".
  - "Set A = this" and "Set B = this" pills store the current settings, a preset or Custom.
  - The slots default to Small speaker and Tight. They last for the screen's lifetime, not the prefs.
- **Stereo pair › Bass equaliser row:** the preset description is now a second line under "Preset <name>".
- Please design the chip's selected state, the compare control, and whether ten chips need grouping (for example "Everyday" and "Loud / special").

## Definitions screen (6 Dec)
New **Settings > Definitions** row (in the Tips card) opens a plain glossary of 31 terms, alphabetical, each 1-2 sentences, **needs restyling by Claude Desktop**:
- **Layout now:** a search box card at the top (filters by term or meaning), then one card per term: term in bodyStrong, meaning in small secondary text. No grouping, no letter index.
- **TalkBack:** each term name is a heading, so users can jump term to term. The search field is labelled "Search definitions".
- **Please design:** the search field, whether terms should be grouped (Time, Sound, Network, Identity) instead of one alphabetical list, and whether a term should open from where it's used (for example tapping "±" on the clock sheet). Not built.
- **Copy** lives in `DefinitionsScreen.kt` (`DEFINITIONS`); not in strings.xml, which the project doesn't use.

## Home tiles ignore the station colour (7 Dec) — DESIGN REQUEST
User report: many Home-screen tile/box outlines don't follow the station colour the creator sets in the station dashboard (they use fixed tokens such as Ink.border, Ink.cyan, Ink.accent; e.g. the MESH tile, `ui/FirstListen.kt:168-170`).
- **Please design:** which Home elements take the station colour (outlines, labels, status dots, chips, offline/notice states), how it is derived for contrast in light/dark and for colours too pale/dark to read (tint/shade rules, minimum contrast), and which states keep fixed semantic colours (amber warning, offline cyan?).
- A per-tile list (tile, file:line, current colour) follows in this file once the code audit finishes.
- **Audit (7 Dec):** `Ink.accent` already IS the station colour at runtime (ui/StationColour.kt, driven from library.json `color`), so no plumbing is needed. Fixed colours remain on: MeshCard offline fill/border (Ink.cyan) and online border (Ink.border) FirstListen.kt:175-176; glance tiles MESH/AHEAD/Reactions border Ink.border HomeV2.kt:553 (MESH value Ink.cyan :169); NowPlayingCompact border :254; TimeSkyCard border :368, divider :398, word tint Ink.cyan :403; SetListChip :313; EnterDock :487; Time-source chip PEER Ink.cyan :331-333; Source chip FROM LISTENERS Ink.cyan :229-230. Already station colour: MeshCard dots, FindHelpCard, Toast, GPS chip, FROM STATION chip.
- **Decision needed from Desktop:** cyan is the deliberate "from listeners / offline" lane colour — keep it fixed or derive it from the station colour? Proposed code: a `Ink.cardBorder = Ink.accent.copy(alpha≈0.35f)` token for all card borders.

## Home "Playing stops at HH:mm" notice is wrong (7 Dec) — COPY/DESIGN REQUEST
`ui/FirstListen.kt:186-189` (mesh tile, station offline). Code truth: nothing stops. The published order loops forever on every phone (LibraryPlan.kt floorMod); a later publish takes over in sync at its start time. Kept sets are not a separate fallback; they play only if in the order. orderEndMs = end of one pass of the last edition, so "runs to HH:mm" really means "repeats from HH:mm".
- **Proposed copy:** title "Repeating from HH:mm"; body "The station hasn't published past HH:mm, so listeners repeat the current order from the start until it's back." Not amber (nothing breaks); neutral info style. Mesh tile line "The published order runs to HH:mm" → "New music until HH:mm, then the order repeats."
- **Code fixes alongside (main will do):** orderEndMs should use the max end over non-called-off editions and allow for `fromS`.
- **User decision (7 Dec):** cyan lane follows the station colour too (no fixed cyan on Home). The top bar buttons (Settings etc.) borders also follow the station colour. Main is implementing: card/button borders = station colour at reduced alpha, cyan → station colour on Home.

## Home zone label and sync chip (8 Dec) — USER DECISION, main implementing
- Zone label showed the tz city (Galaxy "VANCOUVER", others "EDMONTON", same UTC−7). Now "LOCAL TIME · GMT−7" (offset only; "GMT+5:30" style when minutes non-zero).
- Enter-the-set dock ±ms chip removed (duplicated "heard within" on the time card). Shown only as the existing amber warning when the figure is above 5 ms.
- REACT tile: most of the black space between the "REACT" heading and the reaction buttons removed (shorter tile).

## Visualisations settings panel (8 Dec) — DESIGN REQUEST
User asks for a better design of the Visualisations settings panel (the visualiser page's Settings: Display > Full screen, Stems / Visuals 2.0, Effects toggles; host is ui/VisualiserScreen.kt, page in visualiser/). Please propose layout, grouping, copy and station-colour use consistent with Home.

## Time sources split (user 26 Dec 2026)

Replace Home's "Time and sky" tile with two tiles:

1. **Local time:** HH:mm:ss + zone, fed by flowtime. Shares a visual effect with the source subtile feeding it (colour or motion, plus a visible "fed by" link; never colour alone). No time yet: the phone clock, dimmed, with "phone clock · not synced".
2. **Time sources:** four tappable subtiles, **Satellites · Internet · Nearby · Hold**. Each: big state word (IN CHARGE / TAKING OVER / READY / SEARCHING / OFF) + small ±ms. Hold lights up when flowtime runs on its last fit, labelled e.g. "from satellites · 12 min". A challenger shows a live countdown "taking over in 6 s" with a filling ring; it resets if it stops being 20% better for 10 s. Tap: Satellites → Satellites screen; Internet, Nearby, Hold → Time signals at the Flowtime adjudication tile (BL-173).
   - **Keep the live sky (user):** satellites must stay visible on Home at all times. Keep the h84 sky picture in the Satellites subtile, or improve it (e.g. it grows or animates when Satellites is in charge, dots fade as sats drop). Your call how, as long as it's always there.
3. **Default Home order:** Beat counter → Local time → Time sources. Both are tiles in the h87 catalogue; sizes are yours. Four subtiles must fit 360 dp (2×2 is fine).

Engineering notes: Nearby only sets flowtime when there's no GPS or NTP fit. Code adds the challenger + countdown getter (also wanted by BL-173). Fields: docs/adjudication.md. Hold may later become a learned model (the hold audit in the test bench measures its error at each good GPS fix), so give Hold a subtile that can carry more than a label.

## Immersive visualiser (h88, BL-165; app shell built 26 Dec)
- **Swipe up from the bottom edge to bring the controls back (§4):** with the bars hidden, Android takes a swipe from the very edge to show the bars and the app isn't told about it. Only a swipe starting above the system-gesture zone reaches the page; a tap and keys work everywhere. Please drop the edge swipe or accept "swipe up above the edge".
- **"Paused" (§4, §6):** the visualiser has no pause; it follows the set on air. The screen is kept on while a set is on air and cleared 2 minutes after none is.
- **Back button (§4):** the native 44 dp button sits at the top left of the safe area, where the page's header text is now; the header needs to move or indent.

## Start a station (h72, BL-025; built 26 Dec, compiled, not run)
Built: pick files, your sets, name and colour, review, the 24 words, going on air, a plain Your station, restore. Differences, please decide or adjust:
- **Play all day (screen 3):** no switch. The engine always repeats the order, so it's a line of text.
- **FLAC, WAV, M4A:** the row says "Only MP3 and Opus files here", with no pointer to More options, which doesn't exist. The converter could take these files if you want them in.
- **Not built:** silence trim, artist country and photo, replace or remove artwork, news button, "beats…" as a status (each phone finds the beats itself).
- **New states with no design:** waiting for exact time; another phone published first (add my sets to that order); others can't reach this phone (mobile data or Privacy mode); listening to another station, so yours isn't on air from here; the phone can no longer open the station's key.
- **Your station (h59):** only real figures: who holds each set, as far as this phone is connected. No totals for listening, sharing or "from you".
- **Tuning in:** Publish makes this phone listen to its own station, since it's only on air from here while tuned in. Review says so.

## Update notice (BL-201; built 26 Dec, compiled, not run) — DESIGN REQUEST, not urgent
When a version has a fault, phones that have it are told over the mesh. A plain sheet stands in: "Please update Brocast", the reason, what is off until then, "Get version 0.7", "Not now". It comes once per app start and the music goes on. Settings › Developer has a row with this version and the newest one. Please design both, and say where the row belongs.

## Your name, for real (BL-031; built 26 Dec, compiled, not run)
The hand-off 24 wizard works on real data now, opened from Settings › Your name with Test features on. Differences, please decide or adjust:
- **Shuffle is gone.** A name comes from the key alone (user, 28 Nov), so another name is another key. In the wizard the button is "Another" and mixes again before anything is used. On a phone that has a name, "Make a new name" shows hand-off 35's warning first.
- **New, undesigned:** the Your name page, "Use my 24 words", "Welcome back", the words of a station typed there by mistake, and the dark-photo step ("Cover the lens…").
- **Left out:** Wi-Fi, Bluetooth and satellite rows, "Send details" on a fault, X25519 and the storage key in the mixing picture (neither comes from this seed on a phone).
- **Before there is a name** Home shows `NO NAME YET` instead of the made-up Amber Fig Heron.
- "Brocast on a computer" still opens a page marked demo.

## Seen from here (BL-029, hand-off 73 §6; built 26 Dec, compiled, not run)
On Swarm, with Test features on: the count line and its sheet, the station's on-air line, flags of countries heard of outside the ring, LINKED and HEARD in the countries card. Differences:
- **Heard about: the last 40 min, not 5.** A listener says it's there only every half hour, so 5 minutes would leave most out.
- **"through a listener", not "through 3 listeners".** A heartbeat doesn't carry how many hands it went through.
- **Flags heard of show `+N`**, not "via N listeners": the phone doesn't know that either.
- **Station away now means 6 min without a heartbeat** (for everyone, not only Test features), as in §6. Before, a phone that wasn't connected to the station itself said "away" after 10 s, which would have been wrong on most phones of a large mesh. So the unplug demo takes up to 6 min to say "From listeners".
- **Home's line** keeps `≈ 37 listening` without "seen from here": there's no room. Is that all right?
- Mesh details (hand-off 68) isn't built, so its Station part isn't either.

For hand-off 93 (time round, BL-208): `NtpClient.lastSnapshot.hosts` has every server asked, with one of: counted, outvoted, spare, too slow, not stratum 1, silent. `fresh` is false when the answer used is from an earlier round. `wallMs` is the round's end and `asked` how many were asked.

## Bars of 3 to 7 (BL-018, hand-off 73 §1; built 26 Dec, compiled, not run)
With Test features on: n cells on the beat counter, the metre tag, `ODD BAR · n`, `4/4?`, Settings › Screen › Always count in 4, and the fourth reason under "What's off?". The dots on Time signals and the bar lines on the Live seam follow. Differences:
- **Cells keep today's size** (34 dp tall, beat 1 at 1.35×), not 44 px and 1.45×: the card was made shorter on 29 Nov.
- **`count in 4` shows only where the bar isn't 4**, not all the time the setting is on. Otherwise it would always be there.
- **Going back to 4 shows `4/4`** in the accent for one bar.
- **The fourth reason records nothing yet**, like the tempo and no-beat ones: there's no report for it. The words after it now say that only bar 1 reports work so far.
- **An odd bar is only found where the bars move at a drop or a break** in the low end. Elsewhere the counter shows `BAR ↻`, as now.
- **More than 7** isn't worked out, so it stays in 4.
- **A correction of bar 1 in a stretch that isn't in 4** stays on that phone. The station's list has no place for it.

## The first five minutes (BL-186, 188, 189, 193, hand-off 91; built 26 Dec, compiled, not run)
With Test features on: Welcome, the new scan screen, Joining and "You're in step". A station's code opened from any camera app works for everyone; without Test features it opens the old sheet in Find. Differences:
- **Nothing is fetched before Listen.** Opening a code mustn't switch station (§1), and the phone can only be on one, so until then Music says "Comes when you tap Listen". Time and Sound are real from the start.
- **Music starts with 5 s in hand, not the first minute**, so the row says "Getting the music".
- **The station's own name isn't shown**: a station's list doesn't carry one yet. The three words stay.
- **"This Wi-Fi may be keeping phones apart"**, not "blocks": the phone can't tell that from a station that's switched off.
- **"Turn Wi-Fi off"** opens Android's internet panel; an app can't switch to mobile data itself.
- **"Tell me when it's on" is left out**: nothing on the phone watches for a station while Brocast is closed.
- **Tap to cancel** goes back to the station before, if there was one.
- **Switching while music plays:** it plays on until the new station is ready, then stops for a few seconds. The phone holds a minute of the old station, so without a new start you'd hear that first.
- **Find opens on the camera; closing it shows the list.** "On the mesh" stays, since stations are listed there now (BL-198).
- **Screen sleep (§7) only with Test features on**, until a run with the screen off has been measured.
- **No sample data (§3).** For everyone: Home, the old Now playing and Swarm say "not connected yet" instead of demo figures. With Test features on, also: Settings shows only a plain Data and sharing row, that page keeps Blossom and the chat sheet, and Buffer loses its made-up timeline drawing. What's left out needs a design with real figures, or can go. "Brocast on a computer" keeps its demo mark.
- **The first-listen card on Home stays** until the one card slot (BL-190).

## One card at a time, and a station's new name (BL-190, 191, 192, 206; hand-offs 91 §5 and 95; built 26 Dec, compiled, not run)
With Test features on, on the new Home. Differences:
- **A card left unanswered for 5 minutes gives way** if another is waiting, and doesn't come back in that run. Without this the first card would block the rest for good.
- **"First session" is the first run of music.** The two-card limit doesn't count the station's own cards, nor "Now within 1 ms", which is the answer to the satellites card.
- **The storage and "Taking back your music" cards stay** outside the slot: they're about something under way.
- **Where your music is kept** and **the headphones' name** no longer show on Home. Both are still in Settings and Calibration.
- **Bring someone in** says "Their phone's camera can read this once they have Brocast". "Works before they have Brocast" becomes true with the join page (BL-187). Until then the way in is Send the app itself.
- **Send the app itself** hands over this phone's own installer (84 MB). An Android phone asks its owner to allow installs from that source.
- **Settings › You** has I hear an echo and Bring someone in, under Tips.
- **Under the station line** for seven days: "Opal Banana Scallop · was Sand Coconut Crane". The line itself shows the listener's own name, so the old name alone would look like theirs.
- **After a change, "you know it's the real one"** shows only if this phone knew the new name at least 10 min before.
- **An old code** is found from this phone's own list at once, or from the station after Listen. Then "Not this one" goes back to the station before.
- **The Keet chat (your question):** the link is in each station's own signed list, so it's there after the change if the station is started with the same `--chat`. No line needed on the card.

## Internet time by place (BL-207, hand-off 93; built 26 Dec, compiled, not run)
With Test features on: the tile on Time signals in place of the NTP servers section, and the page behind All places and Settings › Time › Places. Differences:
- **Asking takes about 18 s, not a second and a half.** The servers are asked 150 ms apart on purpose, 106 of them. While that runs the headline counts up ("33 answers") and the old dots go faint. The 1.7 s ring then replays the round.
- **"Only 3 answers", not "Only 3 agree".** Under four answers nothing is compared, so they can't be said to agree. Those places say "answered, too few to compare".
- **"It asks again in N minutes"** gives the real time to the next round, which follows the listener's setting.
- **If there's no majority** (rare) the headline is "They don't agree", and the line "The middle ones are used, ±X ms".
- **A server that isn't a primary clock** after all gets the amber × and "not a primary clock, left out".
- **Servers you added aren't on the dial:** the app doesn't know where they are. They're in the list under Places.
- **"Keeps good time"** is really checked: its time against this phone's, within both of their ±. If it's off, it says by how much and isn't added.
- **Choose, while every place is in use:** a tap on a place starts a choice with that place in it.
- **Pick 12 for me** uses answers from the last day, so it works after a choice of a few.
- **Home has no "6 servers"** to change. Settings' "last round" line has it, and says "36 places" now.
- **Settings said a round is "8 small packets, about 1 KB".** Out of date since 7 Dec: it now gives the real figure, about 16 KB for 106 servers. This shows for everyone.
- **City spellings** are fixed in the server list itself.

## Local time and Time sources on Home (BL-184, hand-off 90; built 26 Dec, compiled, not run)
With Test features on, these two take Time and sky's place, in the default layout and in one the listener arranged. Off: Time and sky as before. Differences:
- **Nearby · spare has no ±.** A phone with its own fit never asks the others for the time, so there's nothing to show. It says who is there: "Amber Fig Heron · spare", or "3 phones · spare".
- **Satellites are SEARCHING once their reports stop,** even though the old fit is still there. READY means live.
- **A satellite time the clock check refused** (it disagrees with the internet) reads OFF, "disagrees with the internet · not used", in amber. Not on the board.
- **Internet in charge** says "36 places · nearest 31 ms" (hand-off 93 §6).
- **Taps on Internet, Nearby and Hold** open Time signals with that source's own sheet, until the Flowtime adjudication tile exists (BL-173). Nearby has no sheet yet: Flowtime's opens.
- **The getter you both need** is there: `FlowTime.challenger` and `challengerSince`.
- **Learned drift line** isn't shown: BL-181 has no such figure to give yet.

## Goosebumps and Your moments (BL-168, BL-209, hand-off 94; built 26 Dec, compiled, not run)
Behind Test features. Built as designed, except:
- **The circle is the app's,** over the visualiser page, not in it. It looks and sits the same; the visualiser needed no change. It hides while the page's settings sheet is up.
- **Only with the music playing on this phone.** The visualiser also draws with nothing playing; then there's no circle.
- **The switch** is in today's visual settings, under Display, and in Settings › Screen (there's no Visuals group in Settings). Your moments is under it in both.
- **`track_id`** is the track's number in the set. **`output`** is the kind only: a Bluetooth name is often its owner's. The CSV has one more column, `to_ms`, for `seen` rows.
- **A `seen` stretch** also ends when the settings sheet opens, so each one has a single set of settings.
- **Tap a moment:** it plays from 8 bars before to 8 bars after, then round again, until you go back. The design gave no end.
- **The picture is the camera's own path,** not where a hand had moved it: the row says when the camera was last moved, not where to.
- **A moment from a set that isn't on the phone** has an empty frame: "The picture needs this set on the phone".
- **Run a test's line** isn't there: Run a test (h79) isn't built.
- **No flashing** switched on later also holds for old moments.

## 2026-12-26: Run a test built (hand-off 79; BL-088, BL-089), never run

Behind Test features, from the test bench and Settings › Developer (there is no "Test features" group in Settings). Code: `TestPlan.kt`, `TestRun.kt`, `ui/RunATest.kt`. Where it differs:

- **Clock trust starts from nothing.** An open app already has its time, so the test forgets it first and puts back whatever it doesn't find again. That's only safe with nothing playing, so while music plays there's a red row, "Music · Stop", that Start anyway can't pass.
- **First listen counts from Play,** not from opening the app, since the app is already open. It takes up to 2 min, not 5: a minute to wait for a sound, then a minute of listening for gaps. Its button reads "Go · music in 10 s".
- **Location while in background is amber, not red.** A run started on screen keeps its satellites when the screen goes off, so it shouldn't block the test. The same for battery optimisation.
- **A test that you stopped goes straight to its result,** with the questions under it. The others ask first.
- **Event log** shows only on the test that ran last: the app keeps one run's log.
- **Folders** are named to the second, `20261205-234600-clock_trust`. Deleting has a 5 s Undo.
- **"Share Your moments too"** (h94 §5) is a tick on the result and on Saved, off by default. "Goosebumps button on for this test" isn't built.
- **Green isn't in `tokens.json`,** so PASS and fine rows use the station colour. Tell me if there should be a token for it.
- Screens and permissions: with the test on one page, there's only the app leaving the screen, the screen going off, the network and the battery to log (`ux.csv`).

## 2026-12-26: the player on the lock screen, in the shade and in quick settings built (hand-offs 03, 04 and 71; BL-020), never run

Behind Test features. Code: `PlayerFace.kt`, `LockPlayer.kt`, `SessionService.kt`. Title, artist, album words, the state tile with its redraw rule, the artist's flag, the station's colour, Use satellites, and a tap that opens Brocast. Differences:

- **From Android 13 the main button shows Android's pause picture, not a square.** The system draws it from the player's state, and there's no stop picture to ask for. It does stop. On Android 12 it's our square.
- **No Play after Stop.** Stop takes the player away, as now. Android ends a stopped app's service after about a minute, so a Play button there would soon be dead.
- **No satellites button until Location is allowed,** instead of one that opens the app: Android doesn't let a lock-screen button open an app by itself.
- **Titles are the set's,** with the artist under it. The app has no track names yet.
- **Borrowed time** has its own tile (amber, BORROWED), after the badge. Rejoining and Silent aren't told apart by the app yet.
- **The card "It kept playing · Want the controls in your notifications?" (h91 §5) may not be needed.** From Android 13 a music player's notice shows without that permission. If the phone test confirms it, the card could go, and with it one of Android's questions.

## 2026-12-26: Enter the set dock, the rest of hand-off 80 (BL-090), never run

Behind Test features; with them off, the older part-built dock stays. Code: `DockPlan.kt` (rules), `EntryFade.kt` (coming in on the bar), `ui/EnterTheSet.kt`. All six states, the 4-lane 32-bar roll, the mark for the bar this phone comes in on, the ring, the spinners and the LOUD strip. Differences and choices:

- **KICK shows the kick only.** Folding all drums in would fill the breakdowns: in three real sets the kick plays in 6 to 28% of a breakdown's bars, hats in up to 47%. The kick's gap is what tells a listener that a drop is coming. Noise has no lane.
- **A cell is lit** when a layer comes within 12 dB of its own loud level in that bar.
- **The window moves on by 4 bars** at every fourth bar, sliding over one beat (a plain step with No flashing). The playhead stays 16 to 20 bars in.
- **"comes in on bar 166 · in 1.4 s"** allows for how long the last start took, so it's usually a bar or two on, not always the next.
- **Playing, second line:** the part of the set (DROP, BREAKDOWN …). There's no track list to name a track from.
- **No ± chip,** by the user's decision of 8 Dec; the amber reason stays.
- **Waiting for the clock** also shows past ±100 ms. Play still works there if pressed, so nobody is locked out.
- **The older dock said "comes in on the next bar", but nothing made it so.** With Test features on it's now true.
- The lanes' colours were read off the picture, since `enter-the-set.html` isn't there and `tokens.json` has no lane colours. Please add them.


## Compact Mesh card, as built (h81, BL-091, 26 Dec)

Behind Test features; Now playing's older card stays without it. Code: `MeshFace.kt` (rules), `ui/MeshMap.kt`. All four states of the board, the news line and TalkBack are there. Different from the board:

- **"Passed on 38 MB today"**, without a number of blocks: the engine counts bytes, not blocks.
- **"Station offline" only when no listener hears it either** (h73 §6). A station that says it's stopping reads "Station off for now · back about 12:44".
- **Rates under 0.1 MB/s are in kB/s,** so a slow trickle isn't shown as 0.0.
- **Flags keep their places while the same peers are connected.** Sorting by round trip every second made them jump. Whoever sends the current block is always on the map.
- **No country known:** a plain disc, with a small square on it for the station.
- **The foot shows only when there's no news line.**


## Who sets the time, as built (h96, BL-214, 26 Dec)

Behind Test features, in Time signals; Home's Internet, Nearby and Hold subtiles open it. Code: `Adjudication.kt` (rules), `ui/WhoSetsTime.kt`. Different from the board:

- **The older cards** (source picture, Clock diagnosis, Sky, Safety check) stay below the tile.
- **Hold has two more sentences,** for when another source still answers but isn't better yet. A challenger's sentence also covers the internet.
- **More states:** "satellites off · 12 min ago", "not asked", "not connected". A source that's already quiet can't be silenced and counts as quiet.
- **Look ahead is hidden** while one source is taking over, as on the board.
- **"Asking N servers for the time…"** on the clock sheet: several servers share a place, so the count is of servers.
- **The wording of §6 also went into the server list** ("All N servers. One that doesn't answer…").

## One thing at a time, as built (h97, BL-215, 26 Dec)

All twelve messages use `MessageCard`, `MessagePage` and `TypeWordsPage` in `ui/OneThing.kt`. The cards on Home, the version row and the station states are on for everyone; Your name's rows need Test features. Different from the boards:

- **A mistyped word offers one or two words.** Of about 5,900 made-up slips of one letter, 88% have one answer, 6% have two and 1% more; 4% pass as another word, and the check on all 24 catches those. With none: "Word 7 isn't one of the words. Look at it again."
- **Words of the wrong kind:** on Your name, a station's words offer "Restore the station"; on the station's page, a listener's words say where to use them.
- **Keep N GB** asks again only once the station needs half as much again. "Not now" on a fault lasts a day; on a full phone, until there has been space.
- **Two more station pages** in the same shape: "Waiting to be online", and "Nothing went out" with the reason and Try again.
- **"You aren't counted as a listener"** is the third cause of "Nobody can reach this phone"; its button is Open Settings.
- **No name yet:** "You get one when you first listen to a station", with Make it now.
- **Version row with no news at all:** "Nothing heard about other versions yet".
- **Swarm has a fifth word, "Blossom servers",** shown only once something came from there. Without it, "Most of your music came from …" could be wrong. With no half: "Your music came from several places, the most from other listeners."
- Done from Part 3: results as ✓ ▲ ✕ in the `result` colours, lanes from `setLane`, dots that light as answers land, the turned-picture line, the unsupported-file words. The notifications card waits for the phone test.

## Brocast while the phone is locked, as built (user's request, BL-217, 26 Dec)

The user asked Claude Code to design this one too. `docs/locked.md` describes it and `docs/images/locked.png` shows the design. Behind Test features, not yet seen on a phone. Please review the look and send changes as a hand-off. What to know first:

- **Limits from the sound:** nothing may be drawn every frame. Seconds change once a second, the beat dots once a beat, the ring every 12 to 75 s; a touch may move something for half a second. After a gap in the sound with the page up, all movement stops, so the page has to work still.
- **One dial, four faces,** with four figures under it that always show and turn the dial.
- **"Make it quiet" is dark and "Hear it" bright,** so the page has a filled button only when the phone is quiet. Holding it for 0.9 s stops the music, and a red fill shows the hold. Red is otherwise kept for danger: is that right here?
- **Nothing private:** no names of people, no station code, no position.
- **New sizes, not in the tokens:** headline 29 (23 and 20 for long titles), clock 46, the dial's figure at 22.5% of the dial.
- **Home has a new card,** "You made it quiet · No sound from this phone", with Hear it.

## 2026-12-26: the 32-bar roll of hand-off 80 is taken out (user)

The user: "worse than the previous one, and is inaccurate". It lit a whole bar for a single sound in it, and left out snare, hats and noise. The seven-lane live strip (`ui/LiveSeam.kt`), with each sound at its own time, is back in the dock as it was. Any new design must keep that detail and be shown to the user first.

- "Waiting for the clock" now goes by the clock's own ± only. A phone whose speaker was never measured (Moto g32, ±300 ms assumed) had shown it for ever. The chip now reads "speaker not measured" and opens the calibration page.
- Still to settle: the caption says "in step with everyone" even when the speaker was never measured.

### 2026-12-26 · Speaker test: hand-off 9's Two-phone test, built for 2 to 8 phones (user, 26 Dec)

Built from `screens/handshake-test`, with these changes. Shown with Test features on.

- **No code to swap, no QR.** The phones find each other on the same Wi-Fi and send the timings themselves. Steps are now Choose, Phones here (or Joined), Taking turns, Result.
- **Roles:** `Start here` (one phone) and `Join` (all the others) instead of `Measure this phone` and `Help another`, because every phone gets its own answer and its own Save.
- **Time:** the test no longer needs satellites or internet time within ±1 ms. The phones compare clocks with each other; the limit is ±6 ms, and the ± shown includes it.
- **Result** adds one line of time with a dot for each phone, and a row for each. The phone everyone is measured against is the one with the surest known delay; if none is known, the screen says the phones are only in step with each other.
- The source chip reads `SPEAKER TEST`, not `HANDSHAKE`.
- **Not built:** the version for phones with no shared Wi-Fi (the 6-digit code).

## 2026-12-26: Time floods in (user's idea, built behind Test features)

Mock-up, drawn by the app's own effect: https://claude.ai/artifact/LaDaUXJ5A8zTDbmpK1sBvi. The user chose it, wants every look kept and chosen in Settings, Liquid first, and the same on the lock page.

- **Local time** fills with the colour of the source in charge when that source gives a reading, from the side the sources tile is on, wherever the tiles are. The level that stays shows how exact the clock is. While it's on, the "fed by" pill is plain text and the seconds don't glow.
- **Time sources** is laid out anew: Internet, Nearby and Hold in one row, Satellites as a strip beneath with its sky at the right. "TIME" with its arrow is gone from the three small boxes for want of room.
- **Colours** for the sources, from the tokens: Internet `gnssGalileo`, Nearby `gnssBeidou`, Hold `warn`, Satellites `accent` (Lime). They deserve tokens of their own.
- **New page,** Settings, Screen, Clock colours: a trial clock, the four sources to tap, ten looks and Off, four speeds, a switch for the lock page. Plain layout from existing parts, for Desktop to restyle.
- **Not yet seen on a phone.** Text in the three narrow boxes may need trimming.

## 2026-12-26: where to put things before a test (user's request, drawn in code)

The user: "The feature also needs graphics to show users how to position phones / headphones / external devices prior to testing", and labels for the phones. Six line drawings in the style of hand-off 9's earcup sketch, for Desktop to restyle: phones together, headphones, earbuds, wired headphones, portable speaker, car.

- **They move:** the one that clicks turns lime, its sound spreads, and the one that listens glows. Still with reduced motion, No flashing or music playing.
- **Two phones** lie side by side, a hand apart. **Three to eight** lie in a star, bottom edges to the middle, so all hear each other well. The gaps needn't match: each pair's sound goes both ways, so the distance drops out.
- **Each phone has its name** beside it once it has joined; before that "This phone", "Phone 2" and so on.
- **Where:** the speaker test's first two steps, the earcup test's first step and its "try again" card (with chips to correct the kind of headphones), and a new page, Calibration, How to place things.
- **The number of phones is chosen first** (user): chips 2 to 8 on the speaker test's first page; every phone's picture then shows that many, in the same order, with names. Phones still to come are dashed outlines, "to join". If one never comes: "Test with 2 only".
- **The speaker test's sound** (user's ideas): short clicks at four pitches in turn, a click every 0.1 s, after a "Warming up" spell of practice clicks over a faint rustle. Two rounds, and a third only if they don't agree.
- **The headphone test** has the same rustle and six practice clicks a leg.
- **Calibration results are in whole microseconds** (user): "18,490 µs earlier ±2,167 µs", on the speaker test, the headphone test and the Calibration page. Longer than the drawn "18 ms", so leave room.

## 2026-12-26: "Party here", a tile and a page for people in the same place (user's idea; built, Test features)

The user: "a new tile that actually has UI/UX for a geo-local party (i.e. phones and users are actually in the same location, on the same beach or town square)". Built from existing parts and running on three phones, so it can be redrawn. Nobody has designed it yet.

- **Tile, Full** (above Mesh; also in the drawer, group People; Small says HERE and the number): a small circle of people seen from above, a chip (NOBODY YET, 2 NEARBY, WAITING, 3 HERE), a headline ("2 of 3 playing") and one line ("Within 10,963 µs of each other"). It stands still.
- **Page:** the circle, larger. You're nearest, ringed in the station colour; each person is a disc in their name's colour with the animal's initial, the animal below. Phones that heard each other in a speaker test are joined by lines. The discs jump on the beat (each second with no music) at the same instant on every phone, from flowtime. Still with reduced motion or No flashing.
- **Who's here:** name, model, output, and the measured gap: "clock 2,805 µs behind yours, ±1,626".
- **Joining:** "Start a party here" or "Join them"; finishing a speaker test together joins by itself, as those phones are certainly in one place.
- **Then:** Measure the speakers together, Bring someone in, Leave the party.
- **A clock that can't be right** gets a card: "Sand Coconut Crane's time looks wrong. It's 27,205 µs ahead of everyone else here."
- **Limits:** it finds phones on the same Wi-Fi or hotspot only. A beach without one needs Bluetooth, not built.
- **Every name colour is now a real one** (`NAMED` in `ui/DemoScreens.kt`, all 64 words): Lilac, Cream and Sand used to come out green. Yours to correct.

## 26 Dec: "Brocast stopped by itself" (built, not designed)

- **Card on Home**, after a new version's fault and before a full phone: when, "Brocast stopped by itself" (or "stopped answering"), "This phone wrote down what happened. Nobody else has it unless you send it.", See the report, Not now.
- **Page:** the same words, the whole report in a box, Send the report (the phone's share sheet), Delete it, older reports as rows. After two stops within 15 s of starting it opens before Home, in case Home is the cause.
- **Settings:** "When Brocast stopped", only while there's a report.

## 26 Dec: "What leaves this phone" (built, not designed)

- **Settings › Listening › What leaves this phone.** Three groups of rows: who sees your internet address, what you share, what stays here. Each row: who, how it stands now (from the settings), one or two plain sentences. The words are checked against the code (`PrivacyPlan.kt`), so please ask before changing a claim.
- **A card that appears pushes the player down.** On the Moto the "together" card came while a tap was on its way to Stop: the tap missed and the music played on. Could a new card go below the player while music plays, or wait until it stops?

## 26 Dec 2026, 17:46: cards on Home, and two small wordings

- **Every card on Home was drawn over the station's name and hid it**, on every phone, since the one card arrived (h91/h97). Fixed in code: the name stays, the card goes below it with the usual gap, upright and on its side. The two News boxes had the same fault. The player now sits one line lower while a card shows.
- **Internet time › Add** said "No answer from it." for a misspelt name. New line for that case only: "Can't find that name. Check the spelling, or your connection." Change the words if you like.
- **On its side (h86):** Home, Time signals and the card read well on the Galaxy and the Moto, the Moto also at text size 1.3. Turning five times while playing: no gap, no jump.
- **Offline:** INTERNET "off, no internet", NEARBY "no Brocast phone on this Wi-Fi", HOLD in charge with its age. It all fits.

## 26 Dec 2026, 18:06: Satellites, and "I hear an echo"

- **Satellites on its side** drew three captions through each other and 3D/Flat over the title. Now as h86 §7: the title has the top left; 3D/Flat and the captions sit along the bottom left on a dark ground; zoom bottom right. The flat map fits its box.
- **Satellites with nothing heard** said "Your phone's GPS clock is accurate to about ±20 µs… more satellites aren't needed", worked out from zeros, and with an old fix blamed "the link". Now the three rows say "not yet", and the box says "No satellite time yet." or "Holding the last satellite time: about ±7.9 ms.", with how old it is and what helps.
- **LIMIT** beside a long name was squeezed to an upright bar; the name wraps now.
- **I hear an echo**, speaker already measured: "You measured it. If something has changed since, measure it again; it takes a minute." and "Measure again".

## 26 Dec 2026, 19:24: a helmet for the External Device Drawings (the user's request)

- **Add a helmet, for headphone helmet inserts** (the flat speakers that slide into a ski helmet's ear pads). The user wants this helmet with goggles as the basis for the drawing: <https://media-www.sportchek.ca/product/div-01-hardgoods/dpt-24-alpine-skiing/sdpt-20-ski-helmets/334422374/smith-rodeo-mips-men-s-ski-snowboard-helmet-2023-24-c0178f09-f23e-402c-b459-5b06d543d1ce-jpgrendition.jpg>
- **What it shows** (the link opened from here at 19:24): a matt black helmet from the left, small vents at the front and top, mirrored goggles with a wide strap round the back, soft ear pads below the strap, chin strap with a buckle. The inserts sit inside the ear pads.
- **From main, not the user:** leave the maker's name off the strap and shell, and keep the photo itself out of this public repo.
- **From the code:** Bluetooth calls helmet inserts "headphones", so the app can't pick this picture by itself; the listener would choose it, as with cups and buds. For the calibration test the ear pad goes over the phone's mic.

## h101, built (26 Dec 2026, BL-237), as V3.0 beside the tuned pages (V2.0)

- **Sync line:** the line falls down the screen, as before, not across it. At 2 mm for 10 ms half a second is 100 mm, and a phone is about 68 mm wide. It has only the words at the start mark and the foot; the rulers and figures come with the controls.
- **Sync:** no card at the top when the sound is moved. It would push the slider away from under the finger that is moving it. The Sound line turns amber and says it goes back when you leave; "Keep it" and "Put it back" have a place of their own under it.
- **Sync opens still and silent.** The flash and the click are off until someone turns them on.
- **Internet time:** some 46 ranges come back from about 90 servers, so the lines stand closer and the picture keeps its height. A tap names one. The dial of places (h93) is on Places.
- **One satellite:** a swipe sideways goes to the next one round the sky.
- **Nothing heard:** no empty sky and no empty bars, the sentence leads (h104 §4).

## h102, built (26 Dec 2026, BL-238), as V3.0 beside the tuned pages (V2.0)

- **Party here:** a gap reads "725 µs behind" or "ahead", not + and −: the sign alone doesn't say whose clock is early. "In step" is only said within 20 ms; beyond that the headline is "3 people here".
- **Swarm:** faces keep their flag, small at the edge (h71). A dot runs along a line for each way music goes; still with Reduce motion or No flashing. The bar and its two shares count everything since Brocast started, not the speed now.
- **Where it came from:** Who, Country and How stay, as three words. The proof of a square is one true line (who, when it plays, how long it took). The old proof sheet's hashes are made up, so they aren't here.
- **Share** and Bring someone in are one page, with two codes: "Any phone" (the web link) and "Has Brocast" (the station's own code, with its relay). Brocast's scanner reads both now.
- **Find a station** opens on the list, not the camera. "listen" is a button of its own; the rest of the line opens the code, chat and backup servers.
- **Data and sharing** shows only what is counted or does something. Auto, Light, Balanced, Generous, *Every setting* and the 24 bars wait for the engine: nothing behind them is real yet.
- **Scan** is still h91's. It already has the corners' job done by the camera filling the page.

## Names, and the switch stays (the user, 27 Dec 2026)

- The new design is **V3.0**. The tuned one is **V2.0**. Settings, Screen, Look says so: Compact, V2.0, V3.0.
- The switch stays for the whole project, so no V2.0 screen goes when V3.0 has one. BL-243 no longer leads to removing anything.

## h103, built (27 Dec 2026, BL-239), as V3.0 beside the tuned pages (V2.0)

- **Sound, Calibration, the tests, How to place things:** your pencil drawings, one still view each, the phone in the accent colour when it's the one to move. The turning card waits for the user (BL-220).
- **Not built, as nothing in the app knows it:** a typed-in delay, the room's noise before a test (the mic is off until it starts), the day of the last test beside "By ear".
- **Added:** a measured value can be set aside and brought back. "By ear" opens Sync. A result says why it can't be used when the phone's own speaker was never measured. The star with each phone's name, "Show me where the mic is" and "Two to compare" in the equaliser stay from V2.0.
- **You:** the sources show how much they gave in bytes, not bits: bits would claim more than we can measure. "How it was made" isn't kept after the name is, so it's under "How this works" while mixing. Bring it back keeps h97's one field, which checks each word and offers the right one. The listener's own words are now checked too, as the station's are.
- **Your station:** MP3 and Opus only, so the page says that. No Chat row (no such field). "or more hold each set" stands where you had "hold every set": that's what the phone can count. "Who holds your sets" folds out. On now is on Home.
