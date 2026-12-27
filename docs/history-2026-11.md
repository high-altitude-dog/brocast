# How it stood at the start (November 2026)

Two sections of the first `CLAUDE.md`, kept as they were. **Old:** the app has been on three phones since, the two-phone measurement has been done, and the backlog Sheet says how things stand now.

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
