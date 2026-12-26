# Test bench redesign: datapoints that improve UX (plan, 5 Dec 2026)

Today the bench (hold the station name → `ui/TestBench.kt`) gives engineering telemetry only: `run-<stamp>-status.csv`
(1 Hz), `-events.csv` (`boot_ns,flow_utc_ns,lane,kind,text,detail`), gps/ntp/gnss-diag/guard CSVs. Three gaps:
1. **Logs exist only inside a run** (`Session`), so nothing records app open, screens, permission prompts or first sound
   outside START RUN, which is exactly where UX happens.
2. **No pre-flight.** 5 Dec: Moto g32 runs void (location off), Galaxy START RUN tap failed under `sat_session.py`.
   The checks live in a laptop script, not the phone.
3. **No verdict or human rating** is stored with a run, so "how it felt" lives only in chat.

**26 Dec:** steps 2 to 5 of the build order are built for `clock_trust` and `first_listen` (Run a test, `TestRun.kt`), never run. Step 1, the silent event layer, exists only inside a test (`ux.csv`).

## 1. UX questions → datapoints
All rows go to one app-level log, `ux/ux-<yyyyMMdd>.csv` (`boot_ns,wall_ms,flow_utc_ns,session_id,event,k1,v1,k2,v2,...`),
written by a background-priority writer (never the audio thread; `Playout`/`Renderer` untouched). A = automatic, R = one-tap rating.

| Question | Datapoint | Event(s), fields | A/R |
|---|---|---|---|
| Time from app open to sound | `open_to_sound_ms` | `app_open{cold\|warm}`, `play_tap`, `first_audible{ms_from_open, ms_from_tap, source=lib\|stream\|mesh}` (first non-silent frame past the output stamp) | A |
| Time to trusted clock | `open_to_trusted_ms`, source | `clock_trusted{ms_from_open, src=GPS\|NTP\|PEER\|HOLD, err_ns}` when error first < 5 ms (badge rule) | A |
| First-listen friction | steps and seconds before first sound on a fresh install | `first_run_step{step=music_choice\|perm_location\|perm_nearby\|country_offer, ms, outcome}`; `first_listen_done{taps, ms}` | A |
| Where users hesitate / back out | dwell, back-without-action | `screen_enter{screen}`, `screen_exit{screen, dwell_ms, acted=0\|1, via=back\|nav\|home}`; `app_background{screen}` | A |
| Permission prompts and refusals | ask, answer, sent-to-Settings | `perm_ask{perm, reason_screen}`, `perm_result{perm, granted, ms, via=dialog\|settings}` | A |
| Screens/tiles opened, how long | tile open counts, dwell | `tile_open{tile}` (Mesh card, Clock diagnosis, Time signals, Event log, Swarm...) + `screen_exit.dwell_ms` | A |
| Errors and dead ends | user-visible error, recovered? | `ux_error{screen, code, text}`, `ux_recover{code, ms}`; dead end = `screen_exit{acted=0}` after `ux_error` | A |
| Perceived sync / lag | heard-in-step rating vs measured | `rating{q=in_step, 1-5}` next to `sync_err_ns`, `nudge_gap_ns`, `output`, `lag_ms` at rating time | R + A |
| Wi-Fi / mobile data cost | bytes per listened hour, by path | `net_usage{wifi_rx, wifi_tx, cell_rx, cell_tx}` every 5 min from `TrafficStats.getUidRx/TxBytes` + network type; mesh bytes from `PearsEngine` status | A |
| Battery | % per listened hour, screen on/off | `battery{pct, charging, temp_c, screen_on}` every 5 min (BatteryManager, sticky intent, no extra permission) | A |
| Overall feel | 1-5 + tags | `rating{q=overall, 1-5, tags=gap\|stutter\|late_start\|confusing\|drain\|hot\|great}` | R |

Never logged: positions, SSIDs, MACs, contacts, track audio, account names. Identity is the derived nym only.

## 2. Guided test session in the bench
Bench top becomes **Test session** (existing controls fold under "Manual run").
- **Pre-flight panel**: one row per requirement of the chosen script, green/red, one-tap fix:
  location on + precise (→ location settings), background location (→ `askBackgroundLocation`), Nearby devices,
  notifications (foreground service), battery optimisation exempt (→ `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` screen),
  Test features on, satellites switch, network as the script needs (Wi-Fi / mobile / none), media volume (0 for silent
  scripts; sound scripts need the user's Go + 10 s countdown), station key / server set, library present, output type,
  storage free. START is disabled while any required row is red; overriding writes `preflight_override{rows}` and marks the run void-risk.
- **Named scripts** the bench runs itself (no adb taps, so the 5 Dec tap failure can't recur):
  `cold_listen` (clear nothing; fresh app open → Play → first audible; silent check by output stamp, volume 0),
  `clock_trust` (satellites on, time to trusted clock, max 5 min), `blackout` (BL-015, user carries phone; mirrors `sat_session.py`),
  `offline_play` (network off, holdover), `mesh_join` (station key, time to first block + peers), `data_hour` (30-60 min,
  bytes/battery per hour). Each has a max length and stops itself; `sat_session.py` can start one by intent (`--es script`).
- **Result card**: one-line verdict (PASS / FAIL / VOID + reason), 3-4 key figures (e.g. "Sound in 6.2 s · trusted GPS at 31 s · 0 gaps"),
  and links to the event log and files.
- **Rating prompt** after each script: 1-5 "How did that feel?", tag chips, optional one-line note; Skip allowed (logged as skipped).

## 3. Data handling
- Local only: `getExternalFilesDir()/sessions/<stamp>-<script>/` holds `session.json` (script, app version, device model,
  Android version, nym, pre-flight result, verdict, figures, rating, tags, note) + `ux.csv` slice; the existing `run-*` CSVs
  are linked by name, not copied. Rolling `ux/` logs capped at 14 days / 20 MB.
- Export: `adb pull .../files/sessions/` (as today), or **Share** on the result card → Android share sheet with a zip
  (FileProvider; text CSV/JSON only, no audio, so it obeys compressed-transfers-only).
- No network upload, no analytics SDK, no Firebase/GMS; plain Android APIs only (works on de-Googled phones).
- Gate: logging of screens/permissions runs always but only in Test features builds/when the switch is on; the
  session runner and rating prompts appear only with Test features on. Off = nothing written beyond today's run logs.
- Closed alpha later: same files, user exports by share sheet by choice; add an in-app "what's collected" line.

## 4. Build order
1. **Silent event layer** (cheap, ~1 day): `UxLog` singleton + `screen_enter/exit`, `app_open`, `play_tap`,
   `first_audible`, `clock_trusted`, `perm_ask/result`, `net_usage`, `battery`. No UI.
2. **Pre-flight panel** (~1 day): checks + one-tap fixes; `sat_session.py` reads the same result via a broadcast/file so laptop and phone agree.
3. Result card + rating prompt + `session.json`.
4. Named scripts run by the bench (start with `cold_listen`, `clock_trust`).
5. Share-sheet export; later a tiny laptop `measure/ux_report.py` to roll sessions into a table.

## 5. Risks
- **Timing path:** `first_audible` must be derived from what `Playout` already publishes, read on the watcher thread; any
  hook in `Renderer`/`Playout.run()` breaks the one rule. Flag before building.
- **Observer effect:** pre-flight fixes the phone into a state real users won't have; keep `cold_listen` free of fixes (just record them).
- **Ratings from one tester** are anecdotes; value is the trend across builds, so log app version/commit in every row.
- **Battery/data figures** are per-UID and coarse (TrafficStats counts the worklet too, which is wanted); short runs are noisy, so report only runs ≥ 20 min.
- **Privacy creep:** screen names and tags only; review the field list before the closed alpha.
- **Sound rules:** scripts that need sound must stop for the user's Go and 10 s countdown, and stop sound at once after.

## Decisions (user, 5 Dec 2026)
1. Screen and permission logging only during a guided session.
2. Keep logs up to 20 MB (oldest first).
3. Share-sheet export of a zip is OK for the closed alpha.
4. First two scripts: cold_listen and clock_trust.
5. Feature wanted: user-run short tests with a post-test conditions questionnaire, saved per test (CSVs + session.json + summary) so Claude Code can read them later. Brief sent to Claude Desktop in design/feedback.md ("User-run diagnostic test with conditions questionnaire").
