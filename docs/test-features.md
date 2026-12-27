# One app, not two

Written 26 December 2026, changed 27 December. Until then most new work showed only while **Test features** was on, so listeners got an older app that nobody
here had opened for weeks. The user decided (question 38): what has passed becomes the normal app, and the old forms go. **Built on 27 December; not on any
phone yet, not published.**

## 1. The normal app now

Passed on real phones, or needed by the new look that new listeners start with:

- Home: Local time and Time sources instead of Time and sky; time floods in, with Clock colours; Enter the set, with the music let in on the bar line; the
  compact Mesh card; Party here; swiping screen by screen; every tile's styles; the four looks (Settings, Screen, Look).
- Time: Who sets the time; internet time by place.
- Sound: the speaker test for 2 to 8 phones; pictures of how to place things.
- People: Swarm as seen from here; Goosebumps and Your moments; Your name and its 24 words; Bring someone in; I hear an echo.
- Starting: Welcome, Joining, and each question on its own card when there's something to gain. The scanner.
- Honesty: What leaves this phone; reports of Brocast stopping by itself.

A phone that had Brocast keeps the look it had (V2.0); a new one starts with V3.0.

**Before publishing:** one first start on a phone, or a copy of the app, that has never had Brocast: Welcome, a code, the first music, in the daytime. And one
update over 0.2.0: the look, the arrangement and the name must stay.

## 2. Waiting for one check

`ui/Waiting.kt` lists them. Each shows only while Test features is on; set it to `true` there once it has passed.

| Piece | Row | What's left | Needs |
|---|---|---|---|
| Lock screen player, Brocast over the lock screen (`LOCK`) | BL-020, BL-217 | With music, and unlock again | The PIN |
| The screen may go dark while music plays (`SLEEP`) | BL-193 | 30 minutes with it off, the same error (question 29) | A Go |
| New-name notice, "quiet for now" (`NEW_NAME`) | BL-206, BL-190 | A station that changes its name or goes away for a day | The station |
| Beats per bar 3 to 7, Always count in 4 (`METRE`) | BL-018 | A set in 3 or 6 | A set |
| Start a station from the phone (`OWN_STATION`) | BL-025 | One whole broadcast | The user, 15 min |
| The car's screen, and Play in the shade after Stop (`CAR`, after `LOCK`) | BL-260 | A drive, or Google's test screen on the laptop (`docs/car.md`) | The Galaxy, a Go |

Also not tried in full, but in the app because the new look rests on them: a code scanned with any camera (BL-186), I hear an echo with two people (BL-191),
the 24 words brought back on another phone (BL-031).

## 3. For developers

Test features, on the test bench, off by default: Run a test, the visualiser link, the satellite diagnostics lines, the reactions log, logs kept for longer.

## 4. Gone

Time and sky, the old Play row, the server list, the scanner before hand-off 91, and everything made up: the sharing profiles and their tuner, the data ledger,
the buffer's drawing, a block's "proof" page. **Left on purpose:** the very first Home ("New home screen" off, `NowPlaying.kt`) with its large Mesh card, its
first-listen card and its country sheet, until the user says it may go (question 54).

## The rule from now on

A new feature doesn't ask `TestFeatures.on`. It goes straight into the app, in both looks, or gets a line in `ui/Waiting.kt` with what it waits for.
