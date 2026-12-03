# GNSS time near a window: research note (2 Dec 2026)

Desk research from memory of the Android docs and AOSP source. No web fetches, no phone runs, so nothing below was re-checked live.
Labels: confirmed (API docs / our code), likely (AOSP behaviour recalled, varies by version), speculative (chip behaviour).

## What the app does today (GpsTime.kt)
- `start()`: `registerGnssMeasurementsCallback(GnssMeasurementRequest{fullTracking=true})`, a `GnssStatus` callback, and `requestLocationUpdates(GPS_PROVIDER, 1000 ms, 0 m)`. (confirmed)
- A clock report becomes a sample only if: `hasFullBiasNanos()`; NOT (`used == 0 && biasUncertainty <= 0`); `biasUncertainty <= 1 ms`; date valid (>= 2025). (confirmed, lines 123-130)
- `used` counts satellites with `usedInFix`, so a time-only solution that the chip does not call "in fix" can read 0.
- Statuses: "waiting for satellites" (nothing yet), "waiting for GPS time" (no fullBias), "no satellites in use: ignoring the chip's clock", "GPS time still rough". The UI shows per-satellite C/N0 already (SatellitesScreen.kt, strongest signal per SV).
- The app never looks at `GnssMeasurement.getState()` (TOW decoded etc.), per-constellation, or time since last sample.

## Q1. Can an app raise sensitivity?
- No public API sets integration time, acquisition mode or sensitivity. (confirmed: none in `LocationManager`, `GnssMeasurementRequest`, `GnssCapabilities`)
- What helps, all already on or cheap:
  - Full tracking stops duty cycling (API 31 `setFullTracking`); needed for continuous clock reports. Already on. Check `GnssCapabilities.hasMeasurementsFullTracking`-style capability: if false the request is silently duty-cycled. (likely; worth logging)
  - An active GPS_PROVIDER request keeps the engine on; measurements alone may not (comment in code agrees). Already on. 1 s interval is right; longer intervals invite duty cycling. (likely)
  - The engine stops when the screen is off under Battery Saver "GPS off when screen off" or when backgrounded without a location foreground service. (likely) Not a sensitivity lever, but a common cause of "no satellites".
  - Warm vs cold: GPS ephemeris is usable about 2 to 4 h, Galileo about 3 h, almanac weeks. With valid ephemeris and a recent position/time the chip can use assisted, longer-integration tracking and needs far less signal than cold decode. With stale ephemeris it must demodulate subframes 1-3 (18 to 30 s at the C/N0 below). (confirmed GNSS literature; chip behaviour speculative)
  - Keeping the engine alive between sessions keeps ephemeris and clock aging fresh. A fix inside the last 2 h is a warm start. (likely)
- Indoor reality: ordinary glass costs ~3 dB, low-E / metal-coated glass 20 to 30 dB. Outdoor C/N0 is 40 to 45 dB-Hz; near a window it is typically 20 to 32. (confirmed literature, order of magnitude)

## Q2. Time without a position fix
- `fullBiasNanos` is the offset from the chip's hardware clock to GPS time; docs say it is valid only once the receiver has resolved time (HAS_FULL_BIAS flag). It needs a receiver-clock solve, which chips usually do with >= 4 SVs, or fewer with a known position/clock-aiding. (confirmed doc; chip policy likely)
- A single satellite can give time if position is known: pseudorange minus geometric range, range needs the SV position (ephemeris) and the phone position (last fix or coarse). Position error of 1 km is ~3 us, 100 km ~330 us. No fix at all (never had position) leaves it unbounded (up to ~20 ms). (derived, confirmed physics)
- Observed risk: the Pixel 10 Pro reported fullBias 1.03 s behind with 0 satellites used (our code comment, 2 Nov). So HAS_FULL_BIAS alone is NOT trustworthy; a chip can set it from coarse injected time. The existing reject rule is right. (confirmed, our own data)
- Signal thresholds, GPS L1 C/A: acquisition ~ 18 to 22 dB-Hz (assisted high-sensitivity), tracking down to ~ 15 to 20, bit/TOW decode needs ~ 25 to 28 dB-Hz (20 ms bits, 6 s subframes, bit-error floor). Pilot signals (L5, Galileo E1C/E5a, BDS B1C) track ~ 3 dB better, with no data to decode, but then rely on assistance for time-of-week. (confirmed literature, thresholds are rules of thumb)
- `GnssMeasurement.getState()` tells which SVs have TOW decoded (`STATE_TOW_DECODED`, `STATE_GAL_E1BC_CODE_LOCK` etc.). Only TOW-decoded or time-resolved measurements can carry absolute time. (confirmed)
- Can we accept fewer/weaker? The gate `biasUnc > 1 ms` already admits weak solutions; the only extra gate is `used == 0 && biasUnc <= 0`. If a chip reports `biasUnc > 0` with 0 "used" it already passes. So the binding limit is the chip's own decision to publish a full bias, which the app cannot change. Self-computing time from raw measurements + broadcast ephemeris (GnssNavigationMessage) + last position is possible but large and chips often withhold nav messages. (likely)
- Error bound if relaxed: use the chip's `biasUncertaintyNanos`; add a position-age term (~3.3 us per km of position error). GpsFitter weights by this already (sqrt(biasUnc^2 + erUnc^2)).

## Q3. Assistance without GMS
- AOSP `GnssLocationProvider` (frameworks/base/services/core/.../location/gnss) handles `sendExtraCommand` strings: `delete_aiding_data` (clears assistance; needs `ACCESS_LOCATION_EXTRA_COMMANDS`, a normal install-time permission), `force_time_injection` (NTP time injection), `force_psds_injection` (formerly `force_xtra_injection`), and `request_power_stats`. (likely; names recalled, confirm in the device's AOSP branch before coding)
- Android 12+ framework already downloads NTP time and PSDS on engine start and periodically when the HAL asks (`NtpNetworkTimeHelper`, `GnssPsdsDownloader`), without Play Services, via the HAL's own server (Google `gpsonextra`/Qualcomm XTRA/Broadcom RXN, per OEM). (likely)
- So an explicit `force_psds_injection` when starting the Satellites screen is cheap and likely allowed; whether it does anything depends on the HAL/OEM (Pixel and Qualcomm paths exist; Samsung ships its own SUPL/XTRA agent; Motorola moto g32 is a Qualcomm Snapdragon 680 so XTRA is likely). (Pixel 10 Pro / Galaxy A16 chip paths: speculative)
- Our own NTP time cannot be injected: `injectTime` is a HAL-internal call, not an app API. (confirmed: no public API). Accurate time alone helps little: coarse time narrows code-phase search and enables assisted tracking only together with position and ephemeris (PSDS). Value is in the orbits, not the time. (likely)
- PSDS orbits stay good about 1 to 7 days, so one download a day while online keeps every start warm. SUPL needs a carrier SUPL server and may not exist on Wi-Fi-only use. (likely)
- Hard rule check: all of this is framework code, no GMS. Do not call `delete_aiding_data`: it forces a cold start.

## Q4. Multi-constellation and dual frequency
- `fullBiasNanos` is in GPS time whichever constellation the chip used (docs). The app does not filter constellation, so Galileo/BeiDou-only solutions are already accepted. (confirmed)
- No API to choose constellations or bands (confirmed). Chips on these phones normally enable GPS, GLONASS, Galileo, BeiDou, QZSS; L5 on Pixel 10 Pro (Tensor G5), likely on A16 5G, unknown on moto g32 (likely L1 only). (speculative)
- Benefit indoors: more signals gives more chances at >= 25 dB-Hz. L5 is lower-power but has stronger code gain; through windows L1 and L5 attenuate similarly. Nothing to enable; just display it (Sat.system already exists).
- Beware: GLONASS time-of-day and BeiDou leap-second offset; `leapSecond` is used with a default of 18, a 1 s bug if the chip omits it (code line 129; the `leapFromChip` flag exists). Treat a missing leap as lower trust. (confirmed in code)

## Q5. UX levers
- Show "signal strength" meter: best C/N0, count of SVs >= 25 dB-Hz, plus a plain hint: under 20 "move closer to the window or outside"; 20 to 25 "hold flat, face the sky, screen on"; >= 25 "decoding time". (likely to help; user level, no timing risk)
- Keep the session alive: the code already keeps GNSS running while the app asks; between fixes the chip stays warm only if the engine runs (battery roughly 80 to 150 mW continuous; an assumption). Compromise: keep on while the user is on the Satellites screen or a set is playing near a window, duty-cycle to ~ every 2 h otherwise for ephemeris refresh. (speculative on mW)
- Screen on / flat orientation: user body shadowing 3 to 10 dB; antenna sits near top edge of most phones. (likely)

## Ranked recommendations (gain / effort)
1. Log first, change nothing: per clock event, record `hasFullBias`, `biasUnc`, `used`, `seen`, count of SVs with TOW decoded (from the `GnssMeasurementsEvent`), best/4th-best C/N0, and constellation, in the existing status/log rows. Tells which phone hides the clock behind fix status. Size S. Risk none. Everything else depends on it.
2. Live "signal guidance" on the Satellites screen using best C/N0 and TOW-decoded count with the thresholds above ("move closer to the window", "hold flat"). Size S. Risk none to timing.
3. Ask for assistance once per session: `lm.sendExtraCommand("gps", "force_psds_injection", null)` (and `force_time_injection`) when the engine starts and the phone is online; add `ACCESS_LOCATION_EXTRA_COMMANDS` to the manifest. Test per phone whether first-fix time improves. Size S. Risk: a data download (small, KBs to ~100 KB) and OEMs ignoring it. No timing risk: it changes how fast the chip locks, not the sample math.
4. Relax the gate only where evidence supports: accept `used == 0` when `biasUnc > 0` and TOW-decoded SVs >= 1, widening the sample's variance by a position-age term; otherwise keep rejecting. Size M. Risk: this is the one that could add bias to heard time (the Pixel's 1.03 s case). Must be flagged and gated on (1).
5. Warm-start policy: keep the engine alive while a set is playing and wake it every ~2 h for ephemeris, with a user toggle. Size M. Risk: battery only.

## Biggest likely win
Assistance (3) plus guidance (2): at the signal levels indoors (20 to 32 dB-Hz) the limiting step is decoding time/ephemeris, which PSDS orbits remove, and guidance gets the phone to the better window spot. Cheap and zero timing risk.

## Not confirmed
- Exact `sendExtraCommand` strings and permission on Android 14/15 for each OEM HAL (recalled from AOSP, not re-read).
- Whether Pixel 10 Pro, Galaxy A16 and moto g32 publish fullBias without a fix (needs recommendation 1 data).
- Dual-frequency support per phone; chip C/N0 thresholds (rules of thumb, not specs).
- Battery cost numbers.
