# Adjudicator: how Brocast picks the source that sets flowtime

Read from code on 8 Dec 2026. Files are in android/app/src/main/java/org/beachsync/proto/. "(inferred)" marks anything not read directly.
Flowtime = UTC as a boot-clock offset (ClockFit). Every source makes a ClockFit with a 95% error bound that GROWS with time since its last sample:
`error(t) = err0 + |t - boot0| * growth`. The adjudicator (`FlowTime.reselect`, Flow.kt) just compares those numbers.

## 1. Candidates and their error estimates
- GPS chip fit (`FlowTime.gps`). Robust line through last 60 samples (needs >=5 samples, >=3 s span). err0 = 2*sqrt(fit_se^2 + chip_unc^2) + 50 ns
  + link: +5 ms if the chip stamp is "Silver" (arrival-paired), +1 ms if the chip gives no leap second (18 s assumed), +20 ms if the stamp is
  synthetic (moto g32 case). Good phone: tens of ns to ~1 us. Poor phone: 5-26 ms.
- Few-sat GPS (`FlowTime.gpsFewSat`, BL-169). A/B feature, only runs when `GnssAb.fewSat` is on. 2+ satellites, ms-level bound (sample reject floor
  is wider than the chip's 1 ms). Stored INSIDE `FlowTime.gps` (same object); gpsFewSat just marks it. Replaced the moment the chip's own time
  solution gives a fit. Published only if there is no GPS fit, or the existing one is a few-sat/suspect fit, or a holdover with a larger error.
  Never saved by HoldStore.
- NTP (`FlowTime.ntp`). Stratum-1 servers only. Round bound = see rules below, min 1 ms; typically ~10-50 ms. Fit err0 = best sample bound +
  2*line SE once >=4 good samples spanning >=120 s; before that, the best single bound with growth 50 ppm.
- Peer (`FlowTime.peer`, enum PEER). Time borrowed from a nearby Brocast phone. Sample bound = rtt/2 + peer's own error + 1 ms. Same-subnet
  Wi-Fi only, RTT (less the peer's hold time) <= 20 ms. Asked every 16 s.
- Holdover: not a separate candidate. It is the same GPS/NTP ClockFit running on after its source stops; error keeps growing (section 3).
  HoldStore can bring back a saved GPS and NTP fit at app start (same boot only; GPS fit must be <1 h old).
- Phone clock ("TEL"/Telecom, `TelecomTime`, `TelTrack`): DIAGNOSTICS ONLY. Never a candidate; flowtime never uses it. Shown as "TEL minus GPS/NTP".

## 2. Decision rule (`FlowTime.reselect`, called about every 100 ms; Idle clock thread sleeps 100 ms; Session likely the same, inferred)
1. Policy filter (`FlowTime.policy`): AUTO, GPS_ONLY, NTP_ONLY, PEER_ONLY (test bench). GPS_ONLY hides NTP; NTP_ONLY hides GPS; PEER_ONLY hides both.
2. Veto: under AUTO, if `FlowTime.gpsVetoed` AND an NTP fit exists, GPS is treated as missing. gpsVetoed = clock check failed: |NTP fit - GPS fit|
   > max(50 ms, NTP's own bound) for 10 s (Events.kt). Clears when they agree for 10 s. No NTP fit means GPS is not vetoed.
3. eg = GPS errAt(now), en = NTP errAt(now); a missing/hidden source = infinity.
4. If nothing is chosen yet, or the chosen source's error is infinity, or PEER is chosen: pick at once. Both infinite: PEER if a peer fit exists and
   the phone has no own GPS/NTP fit, otherwise none. Else GPS if eg <= en (ties go to GPS), else NTP. No hysteresis here.
5. Otherwise (a GPS or NTP source is chosen): the other source must be strictly better than 0.8 x the chosen source's error (20% better) for a
   continuous 10 s before it takes over. Any tick where it is not 20% better resets the 10 s timer. `FlowTime.switches` counts switches.
6. PEER is never compared on error. It is used only while the phone has no GPS or NTP fit at all, and dropped the moment either appears, whatever
   its error. (Flow.kt comment: "option A, 2 Dec".)
Outlier/reject rules inside each source:
- GPS sample: once a fit exists, a sample further than max(1 ms, 6 x fit rms) from it is rejected; 3 in a row reset the fit. Also fit drops
  points beyond 5 robust sigmas (+200 ns). Dates before 2025 (chip without GPS week) are ignored. Stamp-step guard (BL-001): bad steps put the
  fit in `FlowTime.gpsSuspect`; used as holdover this run only, never saved.
- NTP round (`decideRound`, NtpRound.kt): ask EVERY stratum-1 server in the pool; stratum 2+ rejected; replies with RTT over 250 ms
  (`NtpSettings.MAX_RTT_MS`) dropped (if all are over, the lowest-RTT one is used anyway); needs >=4 answers else the single narrowest stands in
  ("single"); Marzullo intersection drops falsetickers; IQR fences [Q1,Q3] (k=0) but never narrower than median +-5 ms drop outliers; mean of
  survivors = round offset. Bound = mean's distance to the overlap's far edge (min 1 ms).
- Peer sample: refused unless direct, non-relayed, same Wi-Fi subnet, RTT <= 20 ms, sane stamps.

## 3. On loss
- No separate switch happens on loss by itself. The chosen fit simply keeps running; its error grows every second, so the other source wins by
  the rule in section 2 (after 10 s of being 20% better) when it becomes the smaller number.
- Growth rates (`ClockFit.growth`): GPS with a known rate = (2 x rate SE + 5 ppm) ns/s, so at least 5000 ns per second
  (5 us/s). Rate is known only if SE < 2 ppm: long GPS rate (>=15 min span), or NTP's long-run rate (>=10 min span, used while NTP live), or the
  last minute's slope if SE < 0.5 ppm. Otherwise slope 0 and growth = 50,000 + 5,000 = 55,000 ns/s (55 us/s, 3.3 ms per minute).
  NTP fit growth = (2 x slope SE + 5 ppm), as GPS; 50 us/s until a rate is measured. Borrowed time the same.
  It was 20 ns/s until 26 Dec (BL-210): replays put 23% of holds of 2 to 12 h outside that (docs/clock-drift.md).
- HOLD (`ClockMode.HOLD`): shown when the chosen source is no longer live. Live = GPS: a report within 3 s; NTP: network up, fewer than 2 failed
  rounds in a row, last good round within 2 x interval + 60 s (interval default 10 min, so 21 min; "only when needed" = 30 min); PEER: answer
  within 60 s. HOLD changes nothing in the audio: it only labels that flowtime runs on the last fit. Audio keeps playing.
- Restart: HoldStore saves GPS (not restored-only, not suspect, not few-sat, not vetoed) and NTP fits (on leaving screen and every few min);
  restored only if the phone has not rebooted. A restored GPS fit older than 1 h (`MAX_RESTORED_GPS_AGE_NS`) is not used.
- Fully offline, never had a fit: `FlowTime.chosen` null, `mode()` null, "No source"; nothing plays (per HoldStore comment).

## 4. What a tile can read (all in `FlowTime`, @Volatile; no events, poll them)
| Value | Field | Updates |
|---|---|---|
| Chosen source | `FlowTime.chosen` (GPS/NTP/PEER/null) | reselect ~10 Hz; changes rarely |
| Mode label | `FlowTime.mode(boot)` -> ClockMode GPS/NTP/PEER/HOLD/null | computed on call; boot = `Session.nowBoot()` |
| Current error | `FlowTime.fit()?.errAt(boot)` (ns) | computed on call, rises continuously |
| GPS error | `FlowTime.gps?.errAt(boot)`; `.err0`, `.growth`, `.boot0` | new fit ~1 per second while GPS reports |
| NTP error | `FlowTime.ntp?.errAt(boot)` | new fit per NTP round |
| Peer error | `FlowTime.peer?.errAt(boot)`, `FlowTime.peerNym` | each peer answer, ~16 s |
| Few-sat | `FlowTime.gpsFewSat !== null && gpsFewSat === gps` | with GPS reports |
| Suspect / restored | `FlowTime.gpsSuspect`, `FlowTime.gpsRestored` (identity compare with gps) | event-driven |
| Liveness | `gpsLive(boot)`, `ntpLive(boot)`, `peerLive(boot)`, `live(src, boot)` | on call |
| Last-input age | `FlowTime.lastInputBoot(src)` ; `gpsSampleBoot`, `ntpGoodBoot`, `peerGoodBoot` | per report/round/answer |
| NTP fails / net | `FlowTime.ntpFails`, `FlowTime.netUp` | per round / on network change |
| Veto | `FlowTime.gpsVetoed` (Session sets from `Events.detector.clockCheckFailed`) | evaluated each Events tick |
| Policy, switches | `FlowTime.policy`, `FlowTime.switches` | on change |
| Rates | `FlowTime.ntpRate` (Rate: slope, se, span), `GpsFitter.rateUsed` | per NTP round / GPS fit |
| NTP round detail | `NtpClient.host, stratum, rttMs, boundMs, samples, lastUsed, lastRoundWallMs, rounds`; `lastSnapshot` (per-server fate: KEPT, REJECTED_BY_INTERSECTION, REJECTED_BY_IQR, REJECTED_THIN_ROUND) | per round: burst of 4 rounds 45 s apart, then every `NtpSettings.intervalMin` (default 10) min |
| Switch candidate timer | `FlowTime.challenger` and `challengerSince` (read-only, 26 Dec, BL-184) | n/a |
| Clock check | `Session.clockCheckFailed` | per Events tick |

## 5. Examples (numbers illustrative, inferred from the formulas)
A. Balcony GPS. Chip gives fit, ~3 us error, growing 5 us/s only once the rate is known; NTP is ~20 ms. eg << 0.8 x en, so GPS wins at once (step 4 if
   nothing chosen yet; otherwise after 10 s of being 20% better). Mode GPS. If NTP agrees, no veto. If NTP is rejected by 50 ms check
   (GPS wrong by >50 ms), GPS is vetoed and NTP takes over immediately.
B. Indoors, NTP only. No GPS fit, eg = infinity. NTP round bound ~25 ms (after IQR/RTT cap), so NTP wins at once. Mode NTP. Peers ignored because the
   phone has an own fit. If a GPS few-sat fit arrives at ~3 ms it must beat 0.8 x NTP for 10 s, then takes over (few-sat A/B on only).
C. Offline. Walk out of signal: GPS stops, mode flips to HOLD after 3 s. GPS fit grows 55 us/s without a known rate (3.3 ms/min); NTP's old fit
   also grows. After ~7 min the GPS error is ~23 ms; with no network NTP is in HOLD too. Whichever has the lower
   error keeps running. With no fit at all but a Brocast phone on the same Wi-Fi, PEER is used. With nothing: "No source", no playback.
