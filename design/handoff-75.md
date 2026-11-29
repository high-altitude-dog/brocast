# Hand-off 75: How the clock is set (app), station chat in Keet, Blossom defaults (29 Nov)

From to-desktop.log 03:09 and 03:13, plus blossom.log 02:50 (defaults decided).

**Boards:** How the clock is set · app, its states board, and Station chat in Keet (canvas y 5200 from x 44600). Station manager · costs and Blossom (h74) and Blossom · listeners (h73) are updated.

**Exports in `design/screens/`:**
- `clock-round-app.png`
- `clock-round-app-states.png`
- `keet-chat.png`
- `station-costs-blossom.png` (updated)
- `blossom-listener.png` (updated)

## 0. Updates from the bus at 03:16
- **On air today (h71) is now optional** (user DECISION 03:16):
  - Settings › Screen › **On air today card**, default **off**. Its sub-line reads "the day's artist countries under Set list on Now playing".
  - Now playing by default shows no extra card.
  - The ArtistFlagBold board shows the default first, then the optional card with its Settings row.
- **Keet:** the explainer's first line now reads "It opens and offers to join <station>'s room; Brocast doesn't see the chat. The invite doesn't expire."

## 1. How the clock is set (app; reference: web/docs/clock-sheet-desktop-request.md)

### Where it opens
- Tap the ± on the Now playing badge to open it as a bottom sheet.
- Time signals' **NTP servers** section shows the same picture inline: the 5 narrowest answers plus any left out, with no caption or lesson. Tapping it opens the sheet.
- Settings › Time › Internet time has a `How the clock is set ›` link under the round interval.

### The sheet, top to bottom
1. **Title and close:** `How the clock is set`, with Close.
2. **Lead:**
   - Eyebrow `THIS ROUND`.
   - `±13 ms` in mono, 34 px, accent.
   - `where 8 of 9 answers overlap · round 7 min ago`.
3. **Now, between rounds** (app only):
   - A card with the current ± (`±14.6 ms`).
   - Text: "This round's ±13 ms, plus up to 1.6 ms the phone's clock may have drifted in the 7 min since. Next round in 3 min."
   - A sawtooth chart of ± over the last 30 min. Accent dots mark rounds; the line climbs between them; "now" is dashed; "next" is a hollow dot.
4. **Round chart:**
   - Column heads `CLOCK` · `ROUND TRIP`.
   - One 22 dp row per answer, narrowest first.
   - Label: the server's short name and city (`NPL · London`, `PTB · Braunschweig`, …), because the app knows the host. The reference clock goes in the caption.
   - Bar: the answer's range, with a tick at its reading. Round trip on the right is each server's **best of its last 4** (the clock filter).
   - Overlap: a lit accent band labelled `OVERLAP`, with a centre line at 0.
   - Average: a dashed bracket labelled `AVERAGE`.
   - Axis: ±full and ±half scale, labelled `ms from the time Brocast uses`.
   - Left out: a dashed amber bar and an amber label. Off the chart, it shows `+607 ms →` at the edge.
   - **GPS** is the top row when it is on: very narrow, in the accent.
5. **Caption** for the picked row (tap or drag):
   - Example: `METAS · Bern · atomic clock · round trip 33 ms (best of its last 4) · says the time is between −28 and +16 ms of Brocast's. Its range holds the overlap.`
   - The picked row is highlighted at 6 % white.
6. **Compare and replay:** `Averaging the same answers would say ±41 ms.` Then `Show me again`.
7. **Four steps:** Ask · Each answer is a range · Keep the overlap · Leave out the odd one.
   - Web copy, except "Ask" uses the app's numbers: "the 8 nearest stratum 1 servers … keeps each server's quickest answer of its last 4".
8. **Foot note**, filled in from Settings: Marzullo, then "a round every 16 s for 2 minutes after start, wake or network change; then every 10 min (Settings › Time › Internet time)", then why the badge's ± grows between rounds.

### States
- **Waiting:** `±…` in grey and "Asking the 8 nearest servers for the first round…". No chart and no hint.
- **Fallback (average):**
  - Sub-line `the average of 9 answers: too few agreed to overlap this round`.
  - Grey band, no OVERLAP label, no compare line, no Show me again.
  - The next round is asked at once.
- **GPS as the safety check:**
  - GPS's tick should sit inside the overlap.
  - If it is more than 2× the band away, the GPS row turns amber with `GPS and internet time disagree: using internet time`, and Time signals' GPS source drops to standby.

### Motion
- Same as the web. Bars grow from their reading, 35 ms apart and 350 ms each. Then the band closes from the average's width to the overlap, finishing by 0.9 s.
- A new round while the sheet is open just moves the band.
- With Reduce motion, everything appears in place.

## 2. Station chat in Keet (keet-chat-request.md)

### Control
- An outlined **Chat** chip, 36 dp high with a speech-bubble icon, right-aligned on Now playing's station name line. The top icon row is full. The touch target is 44 dp.
- It is shown only when the playing station's signed catalog has `chat` and the value starts with `keet://chat/`.

### First tap: explainer sheet, once
- Title: **Chat opens in Keet**. Three numbered lines:
  1. "Keet is a separate peer-to-peer chat app. It opens and offers to join <station>'s room; Brocast doesn't see the chat. The invite doesn't expire."
  2. "People in the room can see your network address, as with any peer-to-peer app."
  3. "Your Keet name is separate from your Brocast name (<nym>). Pick what you like there."
- Buttons: Not now / **Open Keet**.
- Settings › Data and sharing › Chat repeats the explanation.

### States
- **No link:** no control at all, and no Chat row on the station page.
- **Keet missing** (`resolveActivity` null):
  - The chip reads **Get Keet**, in the accent, with "Keet isn't on this phone".
  - Tapping it shows the explainer saying "Keet isn't installed. Get it from keet.io, then come back and tap Chat", with a `Get Keet` button that opens keet.io in the browser.
- **Privacy mode on:**
  - The chip is grey with an amber ▲.
  - Tapping it shows an amber warning: "Keet is peer-to-peer: people in the room would see this phone's network address, which Privacy mode otherwise keeps hidden. Open anyway? · Cancel".
- **Station page:** a `Chat` row with an `Open in Keet` chip.

### Host side
- **Start a station › Review (h72):** an optional field **Chat room link** (mono, ellipsised).
  - Hint: "In Keet: New room › Invite › copy the link, then paste it here. Listeners get a Chat button that opens the room. Leave empty for no chat."
  - Error: "That isn't a Keet room link. It must start keet://chat/. Web links and other apps' links aren't accepted."
- **Your station › Settings › Chat room link:** a change goes out with the next edition.
- The link is never committed; boards show it shortened.
- **Screen reader:** "Chat, opens <station>'s room in the Keet app".

## 3. Blossom defaults decided (blossom.log 02:50; feedback.md 29 Nov)
- h74 §6, phone timing: hedge **120 s**, stall **15 s**, no-peer **30 s** (was 30 s / 4 s / 10 min cold start).
- h74 §6, other defaults:
  - A per-GB host with no price counts as dearer, so Automatic puts **Blossom first**.
  - Upload cap is **4 MB/s until the uplink is measured, then half of it**.
  - **Copy between servers off** (untested).
  - Reminder **Monthly**.
- h73 §9, when a phone tries Blossom: "after 15 s with no progress on a block needed within 2 min, or 30 s with no peer at all".
- The station manager board's footer now reads "Defaults decided 29 Nov".
