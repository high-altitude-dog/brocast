# The way to a phone's speaker changes length (found 26 Dec 2026)

**In one line:** about 1 run in 12, the Pixel's and the Moto's output time stamps are off by a fixed step (20, 40 or 80 ms), and the Pixel then plays that much out of step. Brocast doesn't correct for it yet (BL-224).

## What we know

Playback writes a certain time ahead of the output time stamps (`ahead_ms` in `status.csv`, `path_ms` in `speaker-test.csv`). On one phone and one output that should always be the same. From every saved run on the phone's own speaker:

| Phone | Usual | Other lengths |
|---|---|---|
| Pixel 10 Pro | 189 ms, 80 of 88 runs | 229 (4 runs), 149 (3), 169 (1, and every run since) |
| moto g32 | 107 ms, 97 of 105 | 187 (8) |
| Galaxy A16 | 178 ms, 93 of 93 | none |

**The Pixel's step from 189 to 169 was heard**, by two methods that share nothing but the phones:

| Method | At 189 (13:18 to 14:05) | At 169 (14:48 to 15:04) |
|---|---|---|
| Laptop's microphones, real playback, Moto against Pixel | Pixel 24.5 to 27 ms earlier | 1.4 to 1.8 ms earlier |
| Speaker test, clocks compared over Wi-Fi, Moto against Pixel | Pixel 23.6 to 24.0 ms earlier | 3.6 to 4.1 ms earlier |

So the path got 20 ms shorter and the sound 20 ms later: the sound itself hadn't moved, only the time stamps had. It happened between 14:35:51 and 14:36:46, as the phone was unplugged and slept for the first time since its restart. It has stayed so through app restarts and new installs, so it's in the phone's audio system.

**A third length, heard too (27 Dec, 11:18 to 11:20).** After its restart the Pixel's path was 179 ms, a length not seen before. Two speaker tests with all three phones, every click heard by every phone:

| Pixel's path | Moto after the Pixel | Pixel hears itself after | path + own |
|---|---|---|---|
| 189 ms (26 Dec) | 23.6 to 24.0 ms | not logged yet | |
| 179.0 ms (27 Dec) | 13.6 to 14.1 ms | 172.4 to 172.9 ms | 351.8 ms |
| 169.0 ms (26 Dec) | 3.7 to 4.0 ms | 182.5 to 183.2 ms | 351.9 ms |

Ten milliseconds of path is ten milliseconds of sound, each time, and the two lengths logged add up to the same within 0.1 ms. The Galaxy (177 ms) and the Moto (107 ms) kept theirs, and stayed 4.9 to 5.9 ms apart.

## What we don't know

- Whether the other lengths (the Pixel's 149 and 229, the Moto's 187) mean the same. If they do, the Pixel was 40 ms early all evening on 30 Nov, and the Moto 80 ms early in eight runs. A phone that really has a longer path, with right stamps, would look the same in the log.
- What sets it off: the sleep, the unplugging, or something else.
- What Bluetooth does. Its lengths wander anyway (Galaxy 310 to 330 ms, Moto 550 to 990).

## What Brocast does now

- `PathWatch` (`Calibration.kt`) puts a line in the event log when the length isn't the model's usual one. It changes no timing.
- The speaker test logs `path_ms` and `own_ms` (the phone's own click to its own mic) for every phone.

## The fix to decide on (question 37)

Keep the path length with every measured delay, and when it changes on the speaker, move the delay by the difference: 20 ms shorter, 20 ms more delay. One subtraction outside the audio loop. It waited for one more state to be heard: that was 27 Dec, 179 ms. The user said yes to the fix, Pixel first (question 37, 27 Dec). Not built yet.

**To check:** restart the Pixel, leave it plugged in, run the speaker test (expect 189, and the Moto 24 ms later). Unplug it, screen off for 2 minutes, plug it in, run it again (expect 169, and 4 ms).

A phone could also notice this alone, with no second phone: a quiet click and its own mic. `own_ms` should move with the time stamps while `path_ms` moves the other way.

## The Galaxy moves about 2 ms between runs (26 Dec)

The Galaxy A16's path length never changes in the log (177 to 178 ms), but its sound does. Two speaker tests with the Moto, half an hour and two app starts apart:

| | Moto after Galaxy | Galaxy hears itself after | Moto hears itself after |
|---|---|---|---|
| 15:52 | 3,645 µs | 65,986 µs | 59,516 to 59,552 µs |
| 16:22 | 5,737 µs | 63,413 µs | 59,435 to 59,833 µs |

The gap grew by 2,092 µs, while the Galaxy heard its own clicks 2,573 µs sooner and the Moto's stayed within 400 µs. So it's the Galaxy that moves, and a phone's own
clicks can show it (`own_ms` in `speaker-test.csv`), without a second phone. In between, the laptop's microphones had the Moto 3.6 to 4.0 ms after the Galaxy (16:02 to 16:07), as in the
first test. What a phone can't tell alone is whether its speaker or its microphone moved; here the second phone says it was the speaker.

### Borrowed time, and the same jump again (17:07 to 17:20)

| Galaxy and Moto, laptop microphones, 5 rounds each | Moto after Galaxy, raw | as heard | within the run |
|---|---|---|---|
| The Moto on the Galaxy's time only ("Peer only") | +4.25 to +4.59 ms | half within 0.62 ms | 0.34 ms |
| Each on its own internet time | +5.98 to +6.75 ms | half within 2.64 ms | 0.77 ms |

The two runs differ by about 2 ms, but the party page, which compares the clocks over the Wi-Fi, had them within 0.4 ms (±2) two minutes later. The apps were started again
between the runs, and 2 ms is what the Galaxy's speaker moves at a start. So this shows that borrowed time works and is steady, not that it's closer than internet time. To tell the
two apart, a run has to measure the clocks and the sound at once, as the speaker test does.
