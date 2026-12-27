# Why a phone's satellite time slides away (27 Dec 2026)

The Pixel 10 Pro's satellite time was 23 ms ahead on 14 Dec and 27 ms on 26 Dec while claiming ±0.2 ms, and right after a restart. It isn't a fault that comes and goes: it grows.

**Confirmed, from the phones' own logs** (`python3 measure/satellite_slide.py FOLDER`)

| Hours since the phone's start | Pixel: internet minus satellites, median | Runs |
|---|---|---|
| 0 to 1 | +3.1 ms | 7 |
| 1 to 3 | +2.3 | 9 |
| 3 to 6 | +1.1 | 5 |
| 6 to 9 | -1.2 | 8 |
| 9 to 12 | -6.0 | 5 |
| 12 to 18 | -6.3 | 3 |
| 18 to 26 | -8.9 | 3 |
| 26 to 34 | -17.8 | 3 |
| 34 to 40 | -23.6 | 4 |

- All 47 runs of 14 starts together: -0.69 ms an hour (0.19 ppm), half of them within 0.7 ms of the line. A restart puts it back.
- The few ms at the start are about what internet time itself can be out by.
- Galaxy A16: -0.10 ms an hour over 61 runs, up to 81 hours on, 1 ms typical scatter: little or nothing. Moto g32: its stamps are synthetic (`StampLink`), so its line says nothing.
- Awake and on USB, the Pixel's boot clock and hardware counter keep the same pace to 0.001 ppm (60 s, `python3 measure/sleep_clock.py`). So the slide doesn't happen while the phone is awake.

**Inferred, to be tested**

The chip stamps its reports from the hardware counter, which runs on through sleep. Android's boot clock adds up the sleep by itself. If each sleep is counted a little too long, the boot clock gets ahead of the stamps, and the satellites seem ahead by as much. It fits the start of 26 Dec: 0.39 hours asleep out of 11.5, and no slide in the 4.7 hours that have satellite time. Not known: whether other phones with this chip do the same.

**The test:** `measure/sleep_clock.py`, unplug the Pixel with its screen off for 5 minutes or more, plug it in, run it again. Expected if the idea is right: the boot clock gains about 0.06 ms in 5 minutes asleep; the reading is good to about 0.002 ms. No gain: the idea is wrong.

**What it changes in the app** (question 35, answered yes on 27 Dec)

- Right: Android gives the hours asleep (`elapsedRealtime - uptimeMillis`), so the satellites' error can grow with them, on every phone, without the internet.
- Wrong: compare with the internet and the phones nearby, as question 35 proposes.
- Since 27 Dec each run logs the seconds asleep since the phone started (`asleep_s`, last in `run-…-status.csv`), so ordinary listening will show whether the slide follows sleep.
