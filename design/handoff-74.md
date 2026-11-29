# Hand-off 74 — Web player v3, Share the station, station costs and Blossom (28 Nov)

From to-desktop.log 23:21 (three lines) and feedback.md "Blossom and cost settings in the station manager".
Boards (canvas, row at y 2800 from x 44600):
- Web player v3 · desktop
- Web player v3 · sync tools
- Web player v3 · states
- Web player v3 · phone fallback
- Share the station · app and web
- Station manager · costs and Blossom

Exports in `design/screens/`:
- `web-player-v3-desktop.png`
- `web-player-v3-sync.png`
- `web-player-v3-states.png`
- `web-player-v3-phone.png`
- `share-station.png`
- `station-costs-blossom.png`

The listener-count DECISION (23:21) is already designed in **h73 §6** (Mesh gossip): `≈ N listening · seen from here`, with a tap-through breakdown.

## Phasing (web)
- **v3.0:**
  - desktop layout with beat counter, Sync card and Sync sheet;
  - Later today + Running order link;
  - calmer Opening/Waiting;
  - distinct Off air / Offline / Allowance;
  - polish 1–9;
  - Share (matches the app).
- **v3.1:**
  - Sync test (flash + tick);
  - headphone calibration;
  - Measure against a phone (needs the app's "Ticks on").
- **v3.2:** co-listeners line (needs listener count + countries in the web feed).

## 1. Desktop, 1440 × 900 (web-player-v3-desktop)
- **Left half:** as h67. The time line now reads `ends 23:31 · next Overpass`. Artist flags are 4:3 (h71).
- **Right column** (x 944 → 1400, top to bottom, gap 14):
  1. **Link pill** (`Station linked`).
  2. **Station clock:** 60 px (was 72), your-time line.
  3. **Play row:** 64 px ring, "Listening in sync / Keep this tab open while you listen".
  4. **Beat counter:** the app's (h73 §1): 3–7 cells, metre tag, ODD BAR, `4/4?`.
  5. **Sync card** (replaces the amber Internet time box):
     - Header: dot + `IN SYNC` + ± total + ›.
     - Station time: `internet time · stratum 1 · 3 servers · next round in 4 min`, ±17.3 ms.
     - This computer's output: `reported by the browser · speakers`, 72 ms.
     - Your phone: `Measure against a phone ›` / measured value.
  6. **Later today:** 3 rows (5 above 1000 px tall). Each row has the time, a set-colour bar, a 32 px tile, the title, a 4:3 flag and the artist. Header link `Running order ›` opens the full order.
  7. **Co-listeners, one line:** `≈ 14 listening on this link · seen from here` + up to 5 4:3 flags + `+N`.
  8. **Footer** (pinned, top border): `Headphones · 0 ms · Calibrate`, `Sync test`, then Share on the right. These are 40 px outlined buttons.
- **1024–1279 px:** title 48 px, right column 400 px.

## 2. Sync tools (web-player-v3-sync)
- **Sync card colour by size of ±, never by source:**
  - < 20 ms: green `IN SYNC`;
  - 20–50 ms: grey `IN SYNC · WIDE`;
  - > 50 ms: amber `DRIFTING` with the reason.
- **Sync sheet** (the web's Sync view; replaces the clock sheet):
  - A 460 px panel sliding over the right column (a bottom sheet on phones); Esc or ✕ closes.
  - Big ± and a one-line meaning.
  - A 10-minute chart of the offset with a ±20 ms band.
  - kv rows: Station time · Output · Your phone (Measure ›).
- **Measure against a phone:**
  - The phone runs Sync test › **Ticks on** (new in the app's Calibration › Sync test). The tab listens with the mic for 10 s, with the tab's music paused.
  - While listening: a progress ring and `Listening… N ticks heard`.
  - Result: `This tab is 12 ms behind your phone` / `± 4 ms from 18 ticks · checked 22:44`. Buttons: `Play 12 ms earlier` (adds to this browser's offset), `Measure again`.
  - Fails if the result is over ±40 ms or fewer than 8 ticks were heard: "Couldn't measure: move the phone closer".
- **Headphones · calibrate this browser:**
  - Four steps: allow mic → hold an earcup to the mic → 12 clicks (take the median) → `Done: 186 ms ± 6`, saved as "Headphones (Bluetooth)" for this browser.
  - Also `Type a number`.
  - Mic blocked: amber hint.
- **Sync test:**
  - Armed panel: "Start sync test · sound on", with a photosensitivity warning above the button. Nothing flashes or sounds before the button is pressed.
  - Running:
    - the whole tab flashes white with a giant `1` on each beat 1, and a 2 kHz tick plays;
    - beats 2–4: a dark screen with a dim number, `SYNC TEST · BAR n · BEAT n`, station time to the ms, and "Esc to leave".
  - Reduce motion: a thick white bar instead of the flash.
  - Opened from the footer or the link flag `#test`.
- **Beat counter, no beat data:** collapses to one dashed line, `No beat data for this set · talk · ambient`. Below 760 px tall the counter hides.

## 3. States and the polish list (web-player-v3-states) — all nine accepted
1. **Opening:** one screen, "Finding the station / Usually 5–20 seconds…", with a 3-line mono checklist (✓ time ±24 ms · ✓ station found on the mesh · … running order) and 5 dots.
   - **Waiting > 20 s:** "Still looking · 34 s / Some networks take longer. Nothing to do…" + `Why so slow? ›`.
   - The red error appears only after 90 s with neither time nor station.
2. **Off air, Offline and Allowance each get their own picture:**
   - **Off air:** grey gradient, `OFF AIR` / `Back at 18:00` / next set line.
   - **Offline:** red pill `No connection`, wifi-off icon, "This computer is offline / Playing from what's already here: 18 min left…".
   - **Allowance:** big `2.0 / 2.0 GB`, then why, `Get the app ›`.
3. **Amber badge:** replaced by the Sync card colour rule (§2).
4. **Clock sheet:** becomes the Sync sheet.
5. **Error states:** no Headphones, Share or Sync test buttons on Offline, Off air or Allowance.
6. **Keep the page in front:** a hint under the Play button before playing, once.
7. **Empty lower half:** filled; on tall screens Later today shows 5 rows.
8. **1440 × 900:** checked, no scroll.
9. **Motion:**
   - Play: square → stop over 200 ms, plus one ring pulse on the next beat 1.
   - First clock round: ± counts down from "—" over 600 ms.
   - Set change: 400 ms cross-fade on the set's first beat.
   - Reduce motion: none of these.
- **Tab takeover:** as built, over the photo at 35 %.

## 4. Phone fallback (web-player-v3-phone)
- Order:
  1. photo with title/artist;
  2. clock (40 px) + Play (56 px) side by side;
  3. beat counter;
  4. Sync card;
  5. `Get the app` (primary) + `Share`.
- Dropped on phones: Later today, co-listeners, Sync test, calibration. "Measure ›" reads "Use the app to measure".

## 5. Share the station — app and web together (share-station)
- **App, Now playing top row:** a new 46 px icon button **right of Archive** (share-up arrow in the accent, outline at 55 % accent). Find stays the only filled button.
- **Share sheet** (bottom sheet), in this order:
  1. title `Share <station>`;
  2. **preview card** (what WhatsApp/email will show);
  3. link field in mono, shortened (`brocast.example/#s=a71c…&c=e14`), with `Copy`;
  4. note "Opens the web player on this station, in sync, in any browser. People with the app are offered to open it there.";
  5. `Share…` (Android chooser) and `QR code` (the h69 white QR sheet, carrying the **web link** when opened from here).
- **Web footer Share:** same order, Copy link · QR · Share…. Without the Web Share API, Share… becomes Copy link, then "Copied" for 2 s.
- **Link:** `https://<host>/#s=<station>&c=<catalog>` (format from the web session; the hash keeps the key out of server logs).
- **Share text:** "Listening to <station>, in sync: <link>". The link goes last so the preview builds.
- **og:image** (web gateway), 1200 × 630:
  - Background: darkened artist photo, or the station-colour gradient.
  - Content: BROCAST + station chip, ON AIR NOW, the set title, the artist with a 4:3 flag, the station time.
  - og:title "<set> · <artist> on <station>"; og:description "Listen in sync in your browser."
  - Off air: the next set and its time.

## 6. Station manager · Costs and Blossom (proposal, not decided)
- Settings tab "Costs and Blossom" (laptop, 1304 px content), in six groups.
- **Costs and order:**
  - **Verdict line** first, which answers the user's question: `Blossom is cheaper` / `Your host is cheaper` / `Can't compare: add your host's price`.
  - Station host: Flat rate | Per GB + price.
  - Monthly cap (exists).
  - Blossom: Free | Paid.
  - Order: Automatic | Station first | Blossom first.
  - **Resulting order** chain: Nearby → Listeners → Blossom → Station. Boxes are outlined accent for peers, T2 for Blossom, amber for a paid station.
- **Blossom use:** Low | Normal | High, plus two read-only estimates (Blossom traffic a day; station egress saved, in GB and €).
- **Servers** (full width):
  - Table columns: on/off toggle · URL (mono) · weight · plan · status from the last check.
  - "Servers needed per set".
  - `+ Add a server`.
- **What goes up:**
  - Freely distributable toggle (required);
  - licence + attribution;
  - Visuals and Artist photos toggles;
  - chunk length (advanced).
- **Pushing:**
  - upload speed cap;
  - parallel uploads;
  - Copy between servers (mirror);
  - Remind me to check servers: Off | Weekly | Monthly. Reminder only; Brocast never re-uploads by itself.
- **Advanced · phone timing:** hedge window 30 s, stall 4 s, cold start 10 min. These go out with the catalog.
- **Defaults proposed:**
  - Per GB with no price (Automatic then behaves like Station first);
  - Blossom Free, Normal;
  - 2 servers per set;
  - 4 MB/s;
  - Weekly.
- Matches h73 §8 (phone Your station › Blossom). The phone keeps the simple version; the laptop gets the full settings.

## For the main session (app)
- Share button + sheet (§5).
- Calibration › Sync test gains **Ticks on** (a 2 kHz tick on each beat 1 through the speaker, no flash needed), so the web can measure against a phone.
