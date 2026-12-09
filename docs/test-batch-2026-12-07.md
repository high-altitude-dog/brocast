# Phone test batch, 7 Dec 2026

Covers BL-007, 008, 012, 021, 097, 098, 117, 118, 120, 122. Phones: Pixel, Galaxy, Moto (all have the release build installed).
Total about 75 min (10 steps). Everything is silent: set media volume to 0 on all three and say so before step 7. If any step needs sound, wait for Claude's "Go" and the 10 s countdown.
Write a result in each "Note" line, then tell Claude "batch done" with any FAIL.

## Preflight (2 min per phone, do first)
Per phone (Pixel / Galaxy / Moto):
- [ ] Screen unlocked, screen timeout 10 min or longer, battery above 30%
- [ ] Location on (quick settings); Brocast location = Precise, Allow all the time
- [ ] Wi-Fi on, all three on the SAME router (no VPN, no mobile data hotspot)
- [ ] Brocast: Settings > Developer options > Test features ON (needed for BL-007/012 NTP log only on Moto)
- [ ] Settings > Time > Keep satellites warm: leave as is, note it: ______
- [ ] Media volume 0 (read it back on the volume slider)
- [ ] Moto only: io.keet.app AND io.keet.chat both installed (needed for BL-098)
Anything odd (location off, permission missing, no Wi-Fi): tell Claude now, before starting.

## Part A. Indoors, no station (about 25 min)

### 1. BL-117 Developer options + reboot reset (Moto, 6 min)
- [ ] Settings, scroll to DEVELOPER card (under YOU), tap "Developer options" (sub-text "Test bench · resets after a reboot")
- PASS: the test bench opens; Back returns to Settings.
- [ ] In the bench set "Time source" to "Peer only". Restart the phone, open Brocast, Settings > Developer options.
- PASS: "Time source" is back on "Auto". Your name, library and station unchanged. Use satellites keeps the value you set.
- FAIL: still "Peer only", or name/library lost.
- [ ] Also: hold the station name on Home: bench still opens.
- Note: ______

### 2. BL-118 Internet time servers screen (Pixel, 8 min)
- [ ] Settings > TIME > "Internet time" card > row "Internet time servers" (summary "Auto · nearest of N")
- PASS: screen titled "Internet time servers"; "Auto (recommended)" selected by default.
- [ ] Tap "Choose servers", tick 3 servers by region (or "Tick all" then "Untick all"). Summary on the row changes to "Your choice · N servers".
- [ ] Under ADD A SERVER type `pool.ntp.org`, tap "Check and add".
- PASS: rejected (not stratum 1 / not a primary server). Then type `time.nist.gov`: "Added time.nist.gov." and it appears with a "Remove" link. Type `google.com`: "That doesn't look like a server name" or rejected.
- FAIL: a non-stratum-1 host accepted; app crashes; choice lost after Back.
- [ ] Put it back to "Auto (recommended)", Remove the added host.
- Note (which hosts accepted/rejected): ______

### 3. BL-007 + BL-012 NTP rounds, 3 rounds, silent (Moto, 5 min, start now, check at end)
- [ ] Moto: Settings > Time > Internet time: tap "1 min". Test features ON (preflight). Leave the app open, screen on.
- [ ] Wait 5 min. Look at the Internet time card (round count / servers answered "n of m"), then Time signals (tap the clock on Home): Server, Stratum, Round trip.
- PASS: a new round about every minute (about 5 in 5 min); n answered of m asked is shown (expect most answered, e.g. 10 of 12); the clock never goes empty; server shown is stratum S1.
- FAIL: rounds stop; clock shows "--"; stratum not S1; app slow.
- [ ] Then tap "Only when needed", then back to "10 min" (default). Check the highlighted option moves.
- [ ] Tell Claude when done: Claude reads the BrocastNTP logcat to confirm nearer servers chosen, the untried slot used, RTT cap and 24 h expiry. (Open defaults k=3, 30 ms, keep-6 need your OK: say yes/no.)
- Note: rounds seen ____ , n of m ____ , server ____

### 4. BL-008 NTP hosts shared over the mesh (Pixel fresh + Galaxy, 6 min)
Needs one FRESH phone with no remembered NTP servers, on the same Wi-Fi as a phone that already has them.
- NOT doable by wiping data on the Pixel (1.4 GB library): ask Claude first; Claude may clear only the NTP host list instead. Skip until Claude says which phone.
- [ ] Fresh phone: open Brocast, join the station/mesh (Galaxy running with its servers known), wait 5 min.
- PASS: fresh phone's first NTP round uses servers the Galaxy was using (Claude confirms from logcat: mesh answer field n, up to 6 hosts).
- FAIL: fresh phone picks its own list only.
- Note: ______

## Part B. Station running, laptop on Wi-Fi (about 25 min)
Claude starts: `station --chat <keet link>` (work/main-station). Wait for "station connected" on Pixel, Galaxy and Moto (Swarm shows the others). Station auto-stops after 10 min, ask Claude to restart if it lapses.

### 5. BL-097 Chat chip on both phones (Moto + Galaxy, 5 min)
- [ ] Home > Now playing > React card: after the five gestures, a thin line then the parakeet/Keet icon with "chat" bubble, label "Chat".
- PASS: chip is visible on Moto and Galaxy. First tap may show "Chat opens in Keet" (Not now / Open Keet): tap Open Keet. Keet opens.
- FAIL: no chip; chip says "Get chat app" while Keet is installed; Keet does not open.
- [ ] Chip absent with no link: Claude restarts the station WITHOUT --chat; wait 1 min; the chip must disappear on both phones (listener may need to leave Home and come back).
- Note: chip on Moto Y/N, Galaxy Y/N, absent without link Y/N: ______

### 6. BL-098 No chooser on the Moto (Moto, 2 min)
- [ ] With chat link back on, Moto (io.keet.app and io.keet.chat both installed): tap Chat.
- PASS: Keet (io.keet.app) opens straight away; no "Open with / Open chat with" chooser.
- FAIL: a chooser appears; or the wrong Keet app opens.
- Note: ______

### 7. BL-021 Clock diagnosis, Chat chip, Bolt/Arooo (Pixel + Galaxy on station, 10 min, silent)
- [ ] On both: Settings > Time > "Clock diagnosis" link under the interval row (or Time signals > Clock diagnosis).
- PASS: dials row with a verdict under each clock (NTP, GPS, Hold, Telecom); "All pairs ›" opens a triangle of pairs; verdicts agree between phones within a few ms; no crash.
- [ ] Back on Home, Chat chip shows on both (as step 5).
- [ ] React: Pixel taps Bolt, Galaxy taps Arooo, then swap. PASS: each phone's counts and the new emoji appear on BOTH phones within a few seconds. FAIL: shows on sender only.
- Note: ______

### 8. BL-120 Visualisations first-time helper (Galaxy, 3 min)
- [ ] First do step 9's "Tips" row? NO: do this first on a phone that has never opened Visualisations (if it has, do step 9 then return here).
- [ ] Home: tap Visualiser (in the visual card), wait for the visual to draw.
- PASS: a helper card appears once ("Drag to orbit / Pinch to zoom / Double-tap to recentre / Leave it 8 s ..."), fades by itself after about 12 s. Close and reopen Visualiser: it does NOT return.
- FAIL: no card at all; card shows every time.
- Note: ______

### 9. BL-122 Tips row (Galaxy, 2 min, right after step 8)
- [ ] Settings > YOU card > row "Tips" (sub-text "Show the first-time hints again"). Tap it.
- PASS: row text changes to "Tips will show again". Reopen Visualiser: the gesture helper shows once more (and other first-time helpers e.g. Satellites).
- FAIL: row unchanged, or helper does not return.
- Note: the row is named "Tips", not "Show tips again": tell Claude if that wording is wrong.

## Part C. Balcony / outdoor
Nothing in this batch needs outdoors (all items need only Wi-Fi). BL-097 was proved on the balcony 7 Dec; if you prefer, run Part B there with the station.

## Results (tick when done)
### Results, run over adb 7 Dec 2026 (Claude, all silent, media volume 0)
- 1 BL-117: PARTIAL. PASS: Settings > Developer options opens the bench, Back returns to Settings, holding the station name opens the bench. BLOCKED: reboot reset (Moto has a screen lock; a reboot would strand it, so not done and "Peer only" not set).
- 2 BL-118: PASS (Pixel). Row "Auto · nearest of 112"; ticking 3 gave "Your choice · 14 servers"; pool.ntp.org rejected ("level 3, needs 1"); time.nist.gov "Added" with Remove; google.com "No answer, Not added" (not the "doesn't look like a server name" text); restored to Auto, nist host removed, row back to "Auto · nearest of 112".
- 3 BL-007/012: PASS on logcat, with a UI FAIL. Moto set to 1 min at 19:24, 9 rounds by 19:32 (about every 47-62 s), asked 12 answered 12 almost every round, bound 25-32 ms, all servers S1, nearest ntp1.net.berkeley.edu, 250 ms RTT cap logged ("ignored: rtt 329 ms over the 250 ms cap"), one untried "explore" server per round. Highlight moved Only when needed > 10 min (10 min highlighted at end). BUT the Internet time card said "no round yet" throughout and Time signals showed "No source", even though rounds were running.
- 4 BL-008: BLOCKED. Release build is not debuggable (run-as refused), the test bench has no NTP reset, no targeted way to clear only the Pixel's NTP list; not attempted further (no data clear).
- 5 BL-097: PASS. Chip "chat" present on Moto and Galaxy with chat link; Keet opens on both. Station restarted without --chat ("CHAT none"): after about 2 min the React row had no chat chip on either phone. The "Chat opens in Keet" sheet was not shown (already dismissed earlier). Used a well-formed DUMMY keet://chat link (no real invite on disk), so Keet opened to its lobby, not a room.
- 6 BL-098: PASS. Moto: one tap on Chat put io.keet.app on top (topResumedActivity), no chooser.
- 7 BL-021: SKIPPED by instruction.
- 8 BL-120: PASS with caveat. Galaxy had opened the Visualiser before (first open showed no card), so checked after step 9: card "Drag to orbit / Pinch to zoom / Double-tap to recentre / Leave it 8 s" appeared at 3 s, gone by 17 s, did not return on close and reopen.
- 9 BL-122: PASS. Tips row changed to "Tips will show again"; Visualiser helper showed again.

- [ ] 1 BL-117  - [ ] 2 BL-118  - [ ] 3 BL-007/012  - [ ] 4 BL-008  - [ ] 5 BL-097
- [ ] 6 BL-098  - [ ] 7 BL-021  - [ ] 8 BL-120  - [ ] 9 BL-122
Time: preflight 6 + A 25 + B 25 + wrap-up 5 = about 60 to 75 min, step 3 runs while you do 2 and 4.
