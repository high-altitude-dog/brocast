# BL-081: NTP vs GPS offsets (feeds BL-007, NTP server selection)
Data: 15 `ntp-vs-gps-*.csv` (5-6 Dec 2026, 224 lines, 209 rows) in `~/.cache/brocast-sat/*/<device>/` (pulled by the satellite runs; none left on app/). Pixel 10 Pro 81 rows (6 files), Samsung A16 118 (8), Moto G32 10 (1).
Script: `app/measure/bl081_ntp_vs_gps.py` (offline, `python3 -I`). Offset = NTP minus GPS flowtime, ms; GPS error estimate about 0.2 ms.
No distance column; RTT is the only proximity measure. Moto excluded: GPS error 10 ms and a constant +555 ms bias, so the GPS fit was bad, not NTP (needs its own look).
Caveats: one site (balcony), 14 files, only 20 rounds of 4+ answers, so small samples. Rounds are not independent.

## Per host (199 rows, Moto excluded), sorted by median RTT
| Host | n | RTT med | off med | IQR | stdev | MAE |
|---|---|---|---|---|---|---|
| tick.usno.navy.mil | 20 | 94 | +5.7 | 4.0 | 30.6 | 16.1 |
| tock.usno.navy.mil | 20 | 95 | +6.6 | 4.2 | 70.9 | 33.9 |
| time-a-g.nist.gov | 20 | 95 | -3.5 | 3.6 | 30.4 | 12.3 |
| time-b-g.nist.gov | 20 | 94 | -3.4 | 5.0 | 64.2 | 26.4 |
| time-c-g.nist.gov | 20 | 95 | -1.1 | 6.3 | 79.0 | 39.1 |
| time-d-g.nist.gov | 20 | 94 | -1.7 | 18.2 | 39.2 | 22.8 |
| ntp1.npl.co.uk | 20 | 148 | -2.9 | 2.1 | 21.1 | 8.3 |
| ntp2.npl.co.uk | 13 | 148 | -2.8 | 1.4 | 1.8 | 2.7 |
| ntp3.npl.co.uk | 15 | 150 | -3.2 | 1.8 | 3.3 | 3.7 |
| ptbtime1.ptb.de | 18 | 170 | -1.9 | 2.2 | 3.1 | 2.6 |
| ptbtime2.ptb.de | 13 | 171 | -1.8 | 1.7 | 21.9 | 12.7 |

By device: Samsung A16 offset med -2.3, stdev 3.7, MAE 3.4 (118 rows). Pixel med +1.4 but stdev 69, MAE 38: all the big misses are on the Pixel.

## Does RTT predict accuracy? Yes, strongly (per answer)
| RTT bin (ms) | n | median abs error | p90 | max |
|---|---|---|---|---|
| under 120 | 93 | 4.2 | 7.7 | 11.3 |
| 120-200 | 85 | 2.8 | 9.3 | 45.7 |
| 200-400 | 14 | 81.7 | 117.6 | 128.6 |
| over 400 | 7 | 212.4 | 258.4 | 261.3 |

corr(RTT, abs error) = 0.92. Over about 200 ms the error is roughly RTT/2 (path asymmetry): a high-RTT answer is wrong by the size of the delay. Below 200 ms, nearer is NOT better: the US hosts (94 ms) are no better than NPL/PTB (148-170 ms), and the usno pair sits about +6 ms from everything else (median +5.7/+6.6 versus -2 to -3 for the rest).
The ~-2.5 ms median common to all other hosts is probably a constant bias (GPS fit or phone path), not a server issue.

## Selection rules (per round, error vs GPS in ms, 20 rounds with 4+ answers)
| Rule | mean | stdev | MAE | p90 abs |
|---|---|---|---|---|
| all mean | +10.2 | 17.4 | 11.8 | 35.9 |
| all median | -0.6 | 5.3 | 3.3 | 3.6 |
| lowest RTT of round | -1.7 | 6.7 | 5.4 | 9.2 |
| mean of 3 lowest RTT | -1.8 | 5.0 | 3.9 | 5.7 |
| 5 nearest hosts (by host median RTT) | +17.5 | 25.8 | 17.7 | 63.0 |
| IQR reject (1.5x) then mean | +1.2 | 6.8 | 3.9 | 6.0 |
| RTT under 150 + IQR + mean | +0.2 | 6.7 | 3.7 | 6.7 |
| app's actual KEPT set, mean (18 rounds) | -1.4 | 2.6 | 2.6 | 3.5 |

The user rule (stratum 1, reject outside IQR, mean) works: IQR-then-mean beats plain mean (MAE 3.9 versus 11.8). Best of all is the app's own pipeline (RTT cap, then IQR, then mean over KEPT): MAE 2.6, p90 3.5. All 209 answers are stratum 1, so the stratum filter is untested here (no non-stratum-1 data).
"Nearest" by RTT as a fixed host choice did worst (5 nearest = US hosts, MAE 17.7), because a few congested answers dominate. Nearest-per-round (lowest RTT) is fine but noisier than the IQR rule.

## Findings for BL-007

1. Keep the RTT cap: answers over about 200 ms were 21 of 199 and carry 80-260 ms error. Rejecting them is the biggest single gain.
2. Do not choose servers by static distance/RTT rank. Use all stratum-1 hosts, cap by RTT per round, then IQR, then mean (current app rule is best measured).
3. Hosts to drop or deprioritise: tock.usno.navy.mil and tick.usno.navy.mil (about +6 ms bias against all others, so they pull the mean; tock has the worst spread of the pair); time-c-g.nist.gov (stdev 79, MAE 39). ptbtime2 and ntp1.npl were each hit by a few outlier rounds only (medians fine), so keep.
4. Most reliable at this site: ntp2/ntp3.npl, ptbtime1 (MAE under 4 ms) despite higher RTT.

## Open questions
- Site: all data from one balcony (RTT suggests the US hosts are nearest). Repeat elsewhere before removing hosts; distance needs the phone location logged.
- Pixel gets many 200+ ms answers (Samsung almost none): Wi-Fi/radio behaviour? Check RTT cap on Pixel specifically.
- Moto G32: +555 ms bias with 10 ms GPS error; probably GPS fit not trusted. Needs a GPS-quality gate in the test log.
