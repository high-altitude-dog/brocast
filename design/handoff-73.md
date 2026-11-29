# Hand-off 73 — bus backlog and the 28 Nov feedback.md items

Boards (canvas x 44600 →): Beat counter · 3 to 7 beats per bar · Kept stats and the VISUALS marker · In-app QR scanner · Lamppost sticker · A6 · Mesh gossip · Derived nym and nickname · Blossom · your station · Blossom · listeners.
Exports in `design/screens/`: beats-per-bar, kept-visuals-fixes, qr-scanner, lamppost-sticker, mesh-gossip, nickname, blossom-station, blossom-listener (.png).

## 1. Beats per bar 3–7 (ASK 9 Nov 11:20)
- Counter has n cells (3–7). Beat 1 is 1.45× wide; gap 6 px; 44 px tall; numbers mono 15 px up to 5 beats, 13 px for 6–7.
- **Metre tag** beside BAR when the bar isn't 4 (`3/4`, `5/4`, `6/8`, `7/8`): mono 11 px, 1 px #2A323C border. On a change it is shown in the accent for one bar (like the tempo change). Cells re-lay out on the downbeat only, 150 ms cross-fade (none with Reduce motion).
- 6/8 is counted in 6 at the eighth-note pulse; BPM = the reported eighth-note tempo. More than 7 is reported as two bars.
- **Odd bar** (a single bar of another length): its own cells for that bar only, with an amber `ODD BAR · n` tag. Two or more in a row count as a metre change.
- **Unsure** metre (low confidence): treated as 4, with a grey `4/4?` tag. The beat-report sheet (h69) gets a 4th option: "The bar has a different number of beats".
- **Settings › Screen › Always count in 4**: default **off**. When on, count 1–4 on the beat and ignore odd bars; the tag reads `count in 4`. Reports still carry the real metre.
- Engine: `beatsPerBar` (3–7, else 4) and `confidence` per stretch, plus odd bars as single entries. Time signals' beat animation (h61) uses the same count. Screen readers announce the metre when it changes.

## 2. Kept stats wrap (ASK 16 Nov 12:43)
- Numbers stay mono 18; units become words in the text face, 12 px T3 (`14h 43m` shows as 14 h 43 m with small units).
- Columns .8 / 1.3 / 1 instead of equal.
- Over 99 h at under 330 dp: hours only (`112 h`). Under an hour: `43 m`. If it still doesn't fit, drop the figure to 16 px; never wrap.

## 3. VISUALS marker (FYI 18 Nov 19:00, review)
- Chip with the nodes icon. Visible to everyone (leaves Test features).
- States:
  - **Ready**: accent text on a 16 % accent fill.
  - **Arriving n %**: 1 px #2A323C border, T2.
  - **At the station**: dashed T4 border, T3, `VISUALS · AT THE STATION`.
  - No chip when the set has no visuals.
- Set sheet has one kv line "Visuals" for each state. Tapping the chip in the sheet when Ready opens the visualiser on that set.
- Station manager uses the same chip, plus a red `VISUALS · 1 file missing` when only one of .viz / .nodes is present.

## 4. In-app QR scanner (DECISION 23 Nov 20:54)
- Find a station › Scan. Bundled scanner (CameraX + ZXing); no Google Play services.
- **Explainer before the system prompt**, once: "Scan station codes with the camera — Brocast uses the camera only while this screen is open, to read QR codes. Nothing is recorded, saved or sent." Buttons: Continue / Paste a station link instead.
- **Viewfinder**:
  - accent corner marks, 230 px;
  - hint "Point at a Brocast QR / on a phone screen or a sticker";
  - torch button 48 px, which turns on by itself when the picture is dark, with the pill "Dark here: torch on".
- **Found** sheet: station tile, the four station words in the station colour, and "includes the station's relay · N sets · length". Buttons Not now / Listen. A short vibration on a read; no sound.
- **Denied** card: "The camera is off for Brocast". Alternatives: Paste a station link · Share › Brocast · your phone's camera app. Button: Turn the camera on in Settings (opens the app's system settings).
- **Wrong code** (amber): "That isn't a Brocast code … Nothing was opened."

## 5. Lamppost sticker (DECISION 23 Nov 20:55)
- A6, 105 × 148 mm, black on white.
- QR is 62 mm, error correction **H**, with a 4-module quiet zone inside a 3 px frame. Under the QR: the station name and the four words in mono.
- Copy: "Headphones on. Same beat, same second." · "Scan with the Brocast app…" · "Download sets at home; play here with no Wi-Fi."
- Print: matte vinyl with matte laminate, 100 % K, 3 mm white margin for the cutter.
- The code carries the station key and relay key with no expiry, so it stays valid for months.
- Your station › Share › **Print a sticker** generates the PDF at A6 and A5.

## 6. Mesh gossip (feedback.md 28 Nov)
- **Count**:
  - Shown as `≈ 37 listening · seen from here`. Under 10 it's exact: `6 listening, seen from here`. Never "N listeners" on its own.
  - Tap shows the breakdown: connected · heard about in the last 5 min · likely range. Footer: "Another phone may show a different number. The station doesn't publish a count, so no figure here is official."
- **Countries beyond neighbours**:
  - The countries card gets LINKED and HEARD columns (heard = `+N`).
  - In the Swarm graph, heard-about peers get a round flag with a dashed T3 ring, no link line, placed outside the ring of linked peers, labelled "via N listeners".
  - Only when Show my country is on; never in Privacy mode.
- **Heartbeat** (~121 s, relayed):
  - on air, with "heard 40 s ago, through 3 listeners", for up to 3 min;
  - 3–6 min: amber `quiet · not heard for 4 min · may be away` (no change to playback);
  - over 6 min: station away (h69); one heartbeat restores it.
  - Shown on the mesh card line, in Mesh details › Station, and in the Stations list (on air only if heard within 3 min).

## 7. Derived nym and nickname (feedback.md 28 Nov)
- The derived nym is always present: plain words, no quotes.
- The nickname is always in quotes with a `SELF-NAMED` tag, never on its own, always with the derived nym on the line below it in lists.
- Swarm graph labels: derived nym only. Tapping a node shows the nickname in Listener details.
- Share QR, co-host invites and the co-host list: the derived nym is the big line and the nickname the small one.
- **Settings › Your identity › Nickname**: optional, 24 characters. Refused if it is three words from the nym list, or another peer's derived nym; red hint "Can't look like a derived nym".
- Screen reader: "DJ Kestrel, self-named, amber fig heron". The nickname travels with announcements; clearing it removes it from the next one.

## 8. Blossom · your station (feedback.md 28 Nov decisions + design draft)
- Lives under **Your station › Blossom** (h59/h60).
- **Step 1, licence**:
  - checkbox "All of this station's audio is freely distributable";
  - licence chips CC0 / CC BY / CC BY-SA / Other open licence;
  - attribution line, shown on the station page and kept with each upload.
- **Step 2, servers**: url in mono, status dot + word for each server (OK · N chunks missing · refuses audio · unreachable · wants payment), and "+ Add a server".
- **Step 3, push** (never automatic):
  - header "Pushing to N servers · x of y sets · MB";
  - for each set, "a of b chunks · c of d servers" with a bar;
  - Stop is safe; Wi-Fi only unless mobile data is allowed.
- **Buttons**:
  - Push to Blossom, greyed until the box is ticked and a licence chosen (with the reason);
  - Check servers;
  - Push again · N chunks missing (only missing chunks are sent);
  - Remove from Blossom (red outline).
- **Errors** (hints):
  - full (amber);
  - won't take audio (red);
  - rate-limited (cyan; carries on by itself);
  - wants payment (amber; "Brocast doesn't pay servers").
- **Start a station** (h72) Review gets one row: `Blossom · off · set up later in Your station › Blossom; needs an open licence`.

## 9. Blossom · listeners
- **Where it came from**: `Blossom · <domain>` as a source with a dotted texture (not a listener colour) and no nym or flag. Sorted below listeners and above the station; sub-line "fallback server · HTTPS".
- **Receiving box**: "From Blossom · fallback", the domain in mono, and the rate. Shown only while a server is sending.
- **Settings › Data and sharing › Use Blossom servers** (on):
  - Text: "A fallback when the station and listeners can't be reached. Servers see this phone's internet address and which set it fetched. Counts towards your mobile-data allowance."
  - In Privacy mode the switch is off and greyed: "Off in Privacy mode: a server would see this phone's address."
- **Station page**: `Blossom · 2 servers · CC BY 4.0 · attribution`, or "not used · this station hasn't marked its audio as freely distributable".
- **Privacy mode wording** (the mode itself is still parked): "In Privacy mode, Brocast doesn't use Blossom servers: a server is a third party that would see this phone's internet address and which set it fetched."
- **Source order**: this phone · same Wi-Fi · Wi-Fi Direct · internet listeners · station · Blossom. Blossom is tried only after the others have failed for a block for 30 s, or when the set is due in under 10 min. Every block is verified against the station signature, as always.
