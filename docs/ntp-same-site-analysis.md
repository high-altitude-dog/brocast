# Several NTP servers at one site: worth it? (6 Dec 2026)

Question (user): is it best to use several servers at one site (same operator and city, for example 5 NIST hosts in Boulder)?
Answer: **no. Use one server per site first. A site's extra servers only fill the round when there are too few sites nearby.**
`SITE_KEEP` in `NtpRank.kt` is now 1 (it was 3, and the user had not approved 3).

## Data

| Source | What | Same-site pairs, median \|offset difference\| | Different-site pairs |
|---|---|---|---|
| Laptop, 6 rounds x 26 NA hosts, 5 s apart | offsets of 11 sites (NIST Boulder, Fort Collins and Gaithersburg each 5 hosts) | **0.76 ms** (n = 204) | **5.67 ms** |
| Moto logcat (BrocastNTP), 6 rounds, 95 answers | `off(rel)` per host after the clock filter | **2.2 ms** (n = 62) | **8.1 ms** (n = 612) |
| Pixel logcat | 1 round only (fresh install); same pattern | n too small | |

The Galaxy wasn't connected. The phones' `ntp.csv` and `ntp-vs-gps` files log only RTTs per host, not offsets.

- Laptop site offsets relative to the median: Boulder +1.2 to +1.6 ms on all 5 hosts, Fort Collins +0.7 to +2.5, Gaithersburg
  -8.1 to -9.4, USNO Colorado Springs -9.8 and -10.2, Berkeley -6.6. Each host's own spread across rounds is 0.9 ms.
- Within-site spread is about 0.8 ms (laptop) and 2.3 ms (phone); between-site spread is about 6-8 ms. So **the error correlation
  between two hosts at one site is about 0.98 on the laptop and 0.73-0.93 on the phone**. The site's error is its network path's
  asymmetry, and every host at the site shares it. On the Moto, offset correlates with RTT (r = -0.50, about -0.15 ms per ms of
  RTT): it's the path, not the clocks.
- So a second host at a site is about 0.05 of an independent sample. With 5 of 12 slots, a site gets 5/12 of the weight in the
  mean while adding almost no information. Its path bias then pulls the mean, and its cluster can set the IQR quartiles.

## Simulation (Python on the laptop, 6,000 rounds per cell)

Model: each site's bias ~ N(0, 0.10 x its RTT); each host's own error ~ N(0, 2.3 ms). The real ranking rules apply (RTT drop,
12 slots, cap with fill), then decideRound (Marzullo, IQR with ±5 ms minimum, mean). Pools are the real RTT books: the Moto's
25-host survey and the laptop's 26 hosts. RMS error of the round's offset, in ms:

| Cap per site | Moto: sites / effective sites | normal | 1 host +30 ms | 1 whole site +30 ms | 1 site down | bound |
|---|---|---|---|---|---|---|
| 1 | 10 / 8.0 | **2.99** | 3.04 | **3.34** | 3.15 | 23.3 |
| 2 | 9 / 8.0 | 3.04 | 3.25 | 3.40 | 3.33 | 23.5 |
| 3 (was) | 8 / 6.0 | 3.40 | 3.49 | 3.89 | 3.66 | 23.7 |
| none | 7 / 4.8 | 3.58 | 3.69 | 4.79 | 3.97 | 23.8 |

Laptop pool: cap 1 = 2.39 / bad site 2.55; cap 3 = 2.83 / 3.39; no cap = 3.37 / 6.40. With half the site bias (0.05 x RTT),
cap 1 still wins by 6-10%. The Pixel's 11-host pool is the same at every cap, because all of it is used.

- **Cap 1 vs 3: round error -12% (Moto) and -16% (laptop); with one bad site -14% and -25%.** Cap 1 vs 2 is within 2-6%.
- **The bound doesn't change** (23.3 vs 23.7 ms). It comes from the nearest, narrowest intervals, and the cap keeps each site's
  nearest host. Mean RTT of the chosen hosts rises by only about 1-6 ms, because the RTT drop rule still applies first.
- **Redundancy:** a site going down (power, uplink, upstream reference) or a bad site reference takes out all its hosts at once,
  so same-site spares don't protect against the common failures. One bad host is already caught by Marzullo and the IQR across
  sites. Fill still uses a site's extra hosts when fewer than 12 sites pass the RTT rule, so thin areas still get ≥4 answers.
- **Load and politeness:** 1 host per operator site spreads the load (NIST asks for at most 1 query per 4 s per host).

## Recommendation

- **One per site first (done).** Expect about 10-15% less round-to-round offset error, and much better behaviour when a whole
  site is wrong. The bound shown is unchanged.
- **UX:** count and show **places**, not servers. Group same-place servers in a collapsible row with their average round trip
  (request to Claude Desktop, BL-125). Showing every same-site server expanded adds no information.
- Not measured: absolute error against GPS per site. The `ntp-vs-gps` CSVs hold only the round result. A per-host offset column
  in `ntp.csv` would let the next outdoor run measure each site's true bias.
