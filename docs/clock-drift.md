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

The first is built, and 2 and 4 in part (section 5). Each one changes flowtime, so it needs the user's yes.

1. **Internet-time hold: add 5 ppm to its growth,** as GPS has. **Built 26 Dec (BL-210; the user said yes).** One number, `NtpFitter.HOLD_NS_PER_S` (it was 20, now 5000). Borrowed time goes through the same fit, so it gets the same. What it does: a phone long without internet shows an honest ±, and stops preferring stale internet time over a fresher GPS hold. While rounds arrive nothing is heard to change, but the ± between rounds grows by up to 3 ms in 10 minutes, so GPS takes over a little sooner.
2. **Remember the phone's own rate,** its mean and spread, across restarts. Use it when no rate has been measured yet: the first minutes of internet time, and phones whose GPS isn't gold. The bound could then grow at about 8 ppm instead of 50, so a phone that saw time only briefly holds for six times as long. It also replaces a rate drawn through two minutes of internet rounds, which was seconds out after 12 hours in the worst replay.
3. **Let a held rate go back to the phone's own over about an hour.** It halves the worst case after 4 hours and does nothing in the first hour. It needs a curve where `ClockFit` has a straight line, so it comes last.
4. **Temperature:** the log has it now, and on the Moto it explains most of the movement (section 5). It should come with 2, not after it: on a long cold hold the phone's own rate alone made things worse. Built with 2 on 31 Dec, for held times that are brought back (section 5).
5. **Keep the 5 ppm GPS bound** until more phones have been measured.

## 4. The log

The hold audit (`HoldAudit.kt`) already wrote temperature, screen, charger, sleep, restarts and clock steps, but not the rate itself. It now adds a row every 5 minutes while GPS is good: `RATE ppm=…;over_s=…;c=…;plugged=…;screen=…;saver=…;heat=…;slept_s=…`. It reads two fits that exist already, on the audit's own thread, and changes nothing. It isn't on the phones yet; the rest has been collecting since the 26 Dec build.

To read it: `adb pull /sdcard/Android/data/org.beachsync.proto/files/holdaudit <folder>/<phone>/holdaudit`, then `measure/clock_drift.py <folder>`. It gives ppm per °C, what is left over with the screen, charger and sleep, and how each guess at the time did after a real hold.

**Best data for least trouble:** one phone with a clear sky for 2 hours, taken from indoors to outdoors and back, once with the screen on and once off. Silent, nothing to press.

## 5. Four days on hold, from 34 °C to 2 °C (Moto, 27 to 31 Dec 2026)

The Moto had its last round of internet time on 27 Dec at 11:57 and the next on 31 Dec at 13:11, 97 hours later. It was then **rushing by 565 ms**, and jumped. Redo it: `python3 measure/hold_temperature.py`. The Moto's GPS can't measure its clock, so this uses the app's internet rounds and five checks Android made by itself during the hold (`dumpsys time_detector`, ±12 to 18 ms each).

**Why it was so far out**
- The hold ran with **no rate at all**. The last run had two rounds, a rate needs four over two minutes, and the rates measured in earlier runs of the same boot had gone with each app restart.
- The rate reversed. It was +0.2 to +1.6 ppm in the warm on 26 Dec, −3.3 through the coldest day, and +0.6 again by the end.
- The ± said 17.4 s, 31 times the real error, because with no rate the bound grows at 50 ppm. 5 ppm would have said about 1.8 s and still held.

**What fits it:** ppm = +0.85 + 0.22 × (battery °C − 25) − 1.84 × (share of the time asleep). Leave any one of Android's checks out and the rest predict it to within 25 ms.

| Rate used in the hold | Miss after 97 h |
|---|---|
| None (what the app did) | 566 ms |
| The phone's own, +0.85 ppm, from before the hold | 863 ms: worse, since the cold turned the sign |
| Temperature, learnt before the hold | 59 ms (up to about 120 ms on the way) |
| Temperature and sleep, from the whole log | 11 ms, but it has seen the answer |

On short holds on 26 and 27 Dec, awake and indoors, learnt from the first 15 hours: the median miss after 2 to 6 h was 13.7 ms with no rate, 2.5 with the phone's own and 1.0 with temperature.

**What was then built** (`HoldLearnPlan.kt` and `HoldLearn.kt`, not on the phones yet). The phone learns ppm = a + b × (battery °C − 25) + c × (share of the time asleep), step by step, from pairs of fixes of one source at least 20 minutes apart: internet rounds, good satellite fits, and Android's own network time. That last one only teaches and is never used as a clock; whether the phones give it to an app isn't known yet. The model stays when the phone restarts.

A held time is corrected once, when the app brings it back and before anything plays. It is left alone, and the app says why, unless all of these hold:
- At least 3 pairs were learnt, and the awake rate is known to 0.5 ppm.
- No more than 20% of the hold is in stretches of over 3 h without a temperature.
- The share asleep × the error of c is at most 0.5 ppm. Before it has learnt, a phone takes c as 0 ± 15, so only one that slept less than about 3% of the hold is corrected.
- Twice the model's error, at the coldest and warmest of the hold, is at most 5 ppm, and the new ± is smaller than the old one. The ± always grows by at least 5 ppm.

**This hold, learnt only from before it, would now be left alone:** the phone had hardly slept until then. The miss stays as it was.

| Hours into the hold | 7.4 | 34.6 | 55.6 | 73.6 | 91.7 | 97.2 |
|---|---|---|---|---|---|---|
| Miss, ms | 6 | 327 | 484 | 564 | 576 | 566 |

Earlier versions gave 154 and 147 ms at the end, not 59. They took c as 0 or as 0 ± 2, which the Galaxy (below) showed to be too sure.

**If it also learns from Android's checks as they come,** it starts correcting after about three days. Each check is predicted from the one before it:

| Hours since the phone started | Clock moved, ms | Miss with sleep | Miss without sleep | Error of c, ppm | Corrected |
|---|---|---|---|---|---|
| 18–36 | −2 | +10 | −13 | 14.5 | no |
| 36–63 | −321 | +111 | +79 | 1.31 | no |
| 63–84 | −157 | −49 | −66 | 1.17 | no |
| 84–102 | −80 | −16 | −61 | 0.40 | yes |
| 102–120 | −12 | −7 | −58 | 0.26 | yes |
| 120–126 | +11 | −8 | −11 | 0.20 | yes |

**The other two phones, awake,** from the audit's `RATE` rows. The last column is the typical (rms) miss when the first half of the rows predicts the second.

| Phone | ppm at 25 °C | ppm per °C | Miss, ppm |
|---|---|---|---|
| Galaxy | +2.74 | +0.204 | 0.35 |
| Pixel | −6.50 | +0.328 | 0.46 |

**The Galaxy's 33.4 h hold** with the app closed: the battery was at 25.5 °C on average and the phone was suspended for 36% of the time. Uncorrected it was 261 ms out. The awake line alone would have made that 496. Sleep is the likely cause, but that isn't shown. It would need about −14 ppm asleep, against −1.7 on the Moto. A first reading of Android's log had this battery at 4 °C: it took `ap_temp` for the battery's `temp`. That was found and fixed, and nothing here rests on it.

**Weak points:** one phone, one boot and one hold for everything about the Moto. The sleep figure rests on this hold alone (the phone never slept before it), and may partly be the board being cooler than the battery when it sleeps, not a different crystal. The battery was read every 1 °C, with gaps of up to 5.5 h. About 7 h of the sleep were placed by the app's own total, not by the log.

**No reading while the app is closed (user, 31 Dec 2026).** An hourly background job that reads the temperature was offered and turned down: don't build or offer it again unasked. Such holds stay uncorrected. The user leaves Brocast open on the next cold trip instead (work-queue, 0-cold).

**Not built:** changing the rate during a hold that is already playing.
