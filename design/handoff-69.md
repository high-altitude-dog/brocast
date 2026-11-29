# Hand-off 69 — bus items 23–28 Nov

Boards (canvas, x 39450 → 43200): Music folder · Stations listened before · Time rounds · Station away · Beat reports (phone) · Beat reports (station head) · Swarm labels + Wi-Fi Direct on mobile data.
Exports: `design/screens/music-folder.png`, `stations-before.png`, `time-rounds.png`, `station-away.png`, `beat-report.png`, `beat-reports-head.png`, `swarm-labels-wifi-direct.png`.

## 1. Music folder (DECISION 24 Nov 23:33, FYI 23:10)
- **First run notice** (once, on Now playing, not a blocking screen): "Your music is kept in Documents/Brocast" / "It stays there if you remove the app, so a reinstall takes it back in seconds instead of downloading it again." Buttons: Change (opens Settings › Music folder), Got it.
- **Reinstall card** (shown instead of the notice when Documents/Brocast already holds sets): "Found music from an earlier install" · `Documents/Brocast · 41 sets · 3.9 GB · last used 22 Nov` · "Use it and the app checks every file against the station's signed list; anything that doesn't match is fetched again." Buttons Start fresh (ghost) / Use it (primary). Footnote: "Start fresh leaves those files where they are; nothing is deleted."
- **System picker**: our hint over the Android picker: "Tap Use this folder. Brocast only sees this folder."
- **Taking back** card: "Taking back your music · 31 of 41 sets", bar, counters matched / fetching again / visuals / photos. "Playing doesn't wait: sets already matched can play now, and are offered to other listeners again." Done toast: "41 sets back · 2 fetched again · Details".
- **Settings › Music folder**: current path + size; three radios: A folder you choose (default) with Change folder and the hint "Whatever you pick, the music goes in a Brocast folder inside it (Documents → Documents/Brocast)."; All files access; This app only (each with its trade-off line). "Changes apply after a restart. Music already here is moved, not downloaded again."
- **Errors**: "That folder can't be used — Android doesn't let apps keep files there. Pick a folder inside Documents or Download." · "Music folder not found — Documents/Brocast was moved or deleted. Pick it again, or keep going and the app fetches sets as they're needed."

## 2. Stations listened before + QR share (DECISION 25 Nov 01:06)
- In Find a station under Following: section `LISTENED BEFORE · N`, newest first. Row: station tile, name, the station's four nym words (11 px, station colour, separated by ·), last listened + duration (`last Friday · 2 h 10 m`, `now` for the current one), QR icon button (44 px). Tap row = listen; swipe left = remove (rewrites stations.txt).
- **Share sheet** (also the flashmob "Show my QR"): white sheet, black QR 250 px with 4-module quiet zone, error correction Q; tile + name + nym words above; "Includes the station's relay · works on any Wi-Fi"; Copy link / Share. Screen brightness to full while open, restored on close.
- Tapping the Brocast clock opens Time signals on any source (noted on the Time rounds board).

## 3. Internet time rounds (DECISION 25 Nov 01:22)
- Settings › Time › Internet time: segmented control `1 min · 5 min · 10 min · 30 min · Only when needed`, default 10 min. Helper: "a round is 8 small packets, about 1 KB". Only when needed = when satellites aren't in charge and ± passes 5 ms, or the phone clock jumps.
- Status line `last round 21:04 · 3 servers · ±1.1 ms` + "Round now" button.
- Between rounds the ± grows at the measured drift rate (chart on board). Badge/Time signals show e.g. `INTERNET TIME ±3.4 ms` with amber note "7 min since the last round · next in 3 min". Time signals lists each round under NTP servers.

## 4. Station away — FROM LISTENERS (FYI 28 Nov 03:42)
- Header pill: cyan dot + "From listeners"; sub `≈ 37 listening · station away since 20:52`.
- Mesh card: "Playing from listeners" / "The station is offline. 6 listeners have the next 3 sets; the published order runs to 23:44." Strip of the order's sets, brightness = how many listeners hold each; `now 21:12 … order ends 23:44`.
- Hints (amber): "Nothing published after 23:44 — playing stops at 23:44 unless it comes back; Kept sets still play." · "<Set> isn't on any listener's phone — due at 22:31; if nobody who has it comes online, it's skipped at the right second and the next set starts on time."
- Back toast: "The station is back · edition 14 unchanged".
- Rules: cyan, not a warning, while sets are held; amber only 30 min before the order runs out or when a set is held by nobody. Sync badge unchanged. Mesh details station section: `Record not found · last seen 20:52 · playing from listeners`; summary ends "station away".

## 5. Beat reports — phone (DECISIONS 25 Nov 01:17, 01:22)
- Press and hold the beat strip (was "Bar 1 wrong? press and hold") → sheet "What's off?": Bar 1 is on the wrong beat (tap along) / The tempo drifts / There's no beat here.
- Tap-along: big TAP pad, "4 taps on bar 1, a bar apart"; result line "bar 1 is 1 beat later than shown (±40 ms)". Cancel / Send report. Footnote: sent to the station and nearby listeners; only set + time named; nym attached so repeats count once.
- Others reported (amber, above the beat strip): "2 listeners say bar 1 is a beat late here · Overpass, from 1:12:00. The station corrects it when 3 agree." Buttons Looks right to me / Me too.
- After correction toast: "Beats corrected · bar 1 moved a beat later (3 listeners agreed) · Undo" (Undo is local only).
- Settings switch "Show beat reports — When other listeners report the beats where you are" (on).

## 6. Beat reports — station head (1440×900)
- Header control "Auto-correct when [3] listeners agree" (toggle + stepper).
- Table SET · FROM · REPORT · WHO · STATE · actions. States: AUTO-CORRECTED hh:mm (Undo / Keep), WAITING amber (Dismiss / Apply), DISMISSED grey. "N listener(s)" singular/plural.
- Correction goes out with the next catalog edition. Detail strip compares grids: grey dashed = old bar 1, station colour = corrected bar 1 (listeners' taps averaged, ±38 ms).

## 7. Small decisions
- **Swarm nym labels** (FYI 24 Nov 23:31): under each node, 9.5 px T2, centred, max 2 lines × 80 px, break between words (2 words / 1 word); never ellipsise inside a word. Before the nym is checked: key's first 4 hex in mono + "…", initials "··", grey; 200 ms fade to the nym. Busy (8+): only the 6 drawn nodes labelled; on collision the lower label moves below its neighbour.
- **Data and sharing**: new row "Share over Wi-Fi Direct on mobile data — Phones nearby get sets straight from yours. Uses no data, only battery." default on, stops below 20 % battery. "Share over the internet on mobile data" stays Off · fixed.
