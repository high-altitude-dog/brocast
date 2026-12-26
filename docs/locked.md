# Brocast while the phone is locked

Asked for by the user on 26 December 2026: use Brocast with the phone locked, with a good page, plenty of data, and no judder in the sound. Behind Test features. Built, not yet run on a phone. The picture (`images/locked.png`) is the design, drawn from a real set's file; it isn't a phone screenshot.

## How you get there
- **Tap Brocast's player on the lock screen.** The page opens over the lock, without unlocking.
- **By itself:** lock the phone with Brocast playing on screen, and the page is there when you wake it. Settings › Listening › Brocast on the lock screen turns this off.
- Back returns to the lock screen. Unlock opens Brocast.

## The page
One dial with four faces. Swipe it, or tap one of the four figures under it, which always show.

| Face | Dial | Words |
|---|---|---|
| Music | The set's loudness as a ring: played in the station's colour, the next drop in white. In the middle, the time to the next drop and the beat. | Set, artist and flag, time in and left |
| Time | The satellites overhead. The rim lights up while they set the time. | The ±, who sets the time, gaps in the sound, the headphones; a satellites switch |
| People | You in the middle, phones on this Wi-Fi close by, the rest further out | How many, where the music came from, the rates |
| Next | The next 12 hours of sets on a clock; thin where a set isn't on the phone yet | The next set and when, how many sets are here |

**Buttons:** five reactions; Make it quiet (hold 0.9 s to stop the music); Unlock. Quiet is volume only: the timeline runs on, so the sound comes back in step at once, and the end of a call doesn't undo it. Home says when it's quiet.

**Nothing private:** no names of people, no station code, no position, no settings. Touches don't count while the phone is in a pocket (proximity sensor) or in the first second after waking.

## Keeping the sound free of judder
Playback uses Android's low-latency mode, whose small buffer can run dry when the phone is busy. So:
- **The audio thread isn't touched.** The page only reads what it already publishes.
- **Figures are gathered once a second,** on one thread at the lowest priority. Nothing is drawn every frame: seconds once a second, the beat dots once a beat, the ring every 12 to 75 s. A touch may start a movement of half a second. The one exception is the Time dial: with Clock colours on, it floods for about three seconds at up to 30 frames a second, at most every 20 s, then drifts to a stop. Settings, Screen, Clock colours has a switch for it.
- **The set's file is read a second after the page opens,** once per set. Everything stops when the screen goes off.
- **If the sound has a gap while the page is up, the page keeps still** for the rest of the run: no beat dots, no movement. Battery Saver does the same.
- **Every visit is logged** in the event log: "Lock screen page: 42 s, no gaps in the sound", with the highest stamp jitter and the time to the first picture.

This limits the load; only a phone can show whether it's enough.

## Code
`LockFace.kt` (rules, plain Kotlin, `testLockFace` in simtest), `LockedActivity.kt` (gathers the figures), `ui/LockedPage.kt` (draws). `Session.makeQuiet`, `Session.gaps`. The page has an Android task of its own, so `SessionService.onTaskRemoved` ignores it: otherwise closing the page could stop the music.
