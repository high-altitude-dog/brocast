# Why a phone's clock drifts, and what to do about it (BL-127, 26 Dec 2026)

A phone that loses GPS and the internet keeps time on its own crystal (the hold). This ranks what moves that crystal, from 96 runs the three test phones logged between 28 Nov and 8 Dec. Redo it at any time: `python3 measure/clock_drift.py [folder]` (reads only, under a second).

**In short**
- The crystal's speed is not fixed. The Pixel's went from −3.5 to −8.9 ppm, the Galaxy's from +0.5 to +4.1. It moves smoothly, up to about 1 ppm in 5 minutes. Temperature fits everything seen, but it wasn't logged, so that is still inferred.
- Each phone has its own middle: about −6.3 ppm for the Pixel, +2 to +4 for the Galaxy, +0.5 for the Moto. The app forgets it at every restart.
- **The 5 ppm GPS hold bound is right.** No replayed hold of 2 minutes to 12 hours broke it, and none broke 4 ppm. At 3 ppm, 0.3% did within an hour and 1.6% later.
- **The internet-time hold bound was wrong.** It grew by almost nothing (0.02 ppm plus the rate's own error). After 2 to 12 hours, 23% of the Pixel's replayed holds were outside it. With 5 ppm added, 2%. The app adds 5 ppm since 26 Dec (BL-210); not on the phones yet.

Positive ppm means the boot clock runs slow. 1 ppm is 3.6 ms an hour.

## 1. Causes, ranked

| | Cause | Size | How sure |
|---|---|---|---|
| 1 | **Not knowing this phone's own rate.** With no measured rate the app assumes 0 | 0.5 to 9 ppm: 17 ms (median) after 30–60 min on the Pixel, against 2 ms with the last minute's rate | Confirmed (both rates and replays) |
| 2 | **Temperature:** the sun, a pocket, the screen, charging, cold air | 3.5 to 5.4 ppm from end to end, on two phones | The movement is confirmed; its cause is inferred. The most negative rates were on a cold balcony (−8.9) and idle at night (−7.2 to −7.8), the least in use indoors (−3.5 to −5). A quartz crystal's speed does follow its temperature, near enough in a straight line from 15 to 45 °C ([patent US 7,403,078](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/7403078) and others) |
| 3 | **A restart of the phone** | The hold is lost: the boot clock starts again. Only the wall clock crosses it | Confirmed that the hold is lost. How well the wall clock does is what the hold audit's `p_wall` measures: no data read yet |
| 4 | **The GPS chip's own clock:** a stamp step, a wrong first time | A jump, not a drift: 0.72 s once (BL-001), 0.76 ms between two GPS sessions on 5 Dec | Confirmed. The guard (BL-001) deals with the big ones |
| 5 | **Deep sleep.** Some chips count with a different crystal while asleep | Under 2 ppm if anything: across 6 to 12 h with idle time the Pixel averaged −5.0 to −6.3, inside its waking range | Inferred. The old logs don't say when it slept; the new ones do |
| 6 | **Screen, processor load, charging, battery saver** | Only as heat, through 2 | Inferred. Battery saver and doze delay when code runs, not how fast the crystal turns |
| 7 | **Age of the crystal** | Of the order of 1 ppm a year | Inferred, and learnt again anyway |
| 8 | **Android setting the clock, time zone, leap second, aeroplane mode** | None: they move the wall clock, and the app times nothing by it | Documented (`elapsedRealtime` counts on regardless), and the GPS runs show no step in it |
| 9 | **Restarting the app** | None on the clock. The long rate (15 min or more) starts again; the last fit is kept | Confirmed in the code (`HoldStore`) |

The model matters less than the phone: two phones of one model will differ, so nothing should be looked up by model.

## 2. How far a hold goes wrong

Pixel, holds started at every minute that GPS was running. Error in ms: median / 95% / most.

| Rate used in the hold | 5–10 min | 30–60 min | 1–2 h | 4–12 h |
|---|---|---|---|---|
| None | 2.8 / 4.4 / 5.0 | 17 / 25 / 28 | 35 / 51 / 55 | 121 / 178 / 214 |
| The last minute's (what the app does on gold GPS) | 0.1 / 0.4 / 1.0 | 2.2 / 5.2 / 12 | 3.7 / 12 / 22 | 27 / 74 / 91 |
| The phone's own, from its other restarts | 0.6 / 1.4 / 1.8 | 2.9 / 7.1 / 8.6 | 9.2 / 14 / 15 | 27 / 40 / 41 |
| The last minute's, going back to its own over an hour | 0.1 / 0.4 / 1.0 | 1.2 / 5.3 / 10 | 3.0 / 12 / 18 | 27 / 41 / 46 |

**Weak points:** only three restarts of one phone have GPS hours apart, so the long columns rest on three stretches, however many replays they hold. The Galaxy has under an hour (last minute's rate: 1.3 ms at worst). The Moto's GPS stamps can't measure its clock at all.

## 3. What to change

Only the first is built. Each one changes flowtime, so it needs the user's yes.

1. **Internet-time hold: add 5 ppm to its growth,** as GPS has. **Built 26 Dec (BL-210; the user said yes).** One number, `NtpFitter.HOLD_NS_PER_S` (it was 20, now 5000). Borrowed time goes through the same fit, so it gets the same. What it does: a phone long without internet shows an honest ±, and stops preferring stale internet time over a fresher GPS hold. While rounds arrive nothing is heard to change, but the ± between rounds grows by up to 3 ms in 10 minutes, so GPS takes over a little sooner.
2. **Remember the phone's own rate,** its mean and spread, across restarts. Use it when no rate has been measured yet: the first minutes of internet time, and phones whose GPS isn't gold. The bound could then grow at about 8 ppm instead of 50, so a phone that saw time only briefly holds for six times as long. It also replaces a rate drawn through two minutes of internet rounds, which was seconds out after 12 hours in the worst replay.
3. **Let a held rate go back to the phone's own over about an hour.** It halves the worst case after 4 hours and does nothing in the first hour. It needs a curve where `ClockFit` has a straight line, so it comes last.
4. **Temperature:** decide when the new log has it. If it explains most of the movement, a hold could stay inside 1 to 2 ppm: 5 ms after an hour or so, instead of 17 minutes.
5. **Keep the 5 ppm GPS bound** until more phones have been measured.

## 4. The log

The hold audit (`HoldAudit.kt`) already wrote temperature, screen, charger, sleep, restarts and clock steps, but not the rate itself. It now adds a row every 5 minutes while GPS is good: `RATE ppm=…;over_s=…;c=…;plugged=…;screen=…;saver=…;heat=…;slept_s=…`. It reads two fits that exist already, on the audit's own thread, and changes nothing. It isn't on the phones yet; the rest has been collecting since the 26 Dec build.

To read it: `adb pull /sdcard/Android/data/org.beachsync.proto/files/holdaudit <folder>/<phone>/holdaudit`, then `measure/clock_drift.py <folder>`. It gives ppm per °C, what is left over with the screen, charger and sleep, and how each guess at the time did after a real hold.

**Best data for least trouble:** one phone with a clear sky for 2 hours, taken from indoors to outdoors and back, once with the screen on and once off. Silent, nothing to press.
