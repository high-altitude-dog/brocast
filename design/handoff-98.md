# Hand-off 98: New headphones (BL-126, 26 Dec)

Request: DESKTOP-QUEUE.md item 6 (user, 6 Dec): when a new Bluetooth device connects, a card nudges people to Calibration, with a slowly turning pencil drawing in the station's colour. About 100 devices.

**Boards** (design canvas, y 40700): New headphones · try it (playable), the screens, Twelve drawings.
**Exports:** design/screens/h98-new-headphones.png, h98-twelve-drawings.png.
**Files:** design/assets/bluetooth/ (§3, §4).
Build: BL-220.

## 1. One change to the request
**Twelve drawings, not a hundred.** Each is a kind of thing (over the ear, buds with stems, a speaker lying down…), drawn from scratch and not a copy of anyone's product. The large name says which device it is. `devices.json` sends 194 names to the twelve, and anything unknown still gets a drawing from the kind Bluetooth reports. New models need one line, not a new picture.

## 2. The card
Home's one card slot, grey border (h97: nothing has stopped).

| | Headphones, earbuds | Speaker |
|---|---|---|
| About (14, T2) | New headphones / New earbuds | New speaker |
| Name (27) | WH-1000XM5 | JBL Flip 6 |
| Text (14, T2) | Bluetooth is late, by a different amount for every pair. You'd hear the beat after your friends. | Bluetooth is late, by a different amount for every speaker. It would echo with the phones around it. |
| Buttons | **Set them right** · Not now | **Set it right** · Not now |

- The drawing is 172 dp, at the right, its top 16 dp up beside the name. The name is drawn over it and may take two lines.
- **It turns once** (12 s) when the card appears, then rests at drawing 8. Drag it sideways to turn it by hand: 60 steps per width. Reduce motion: it rests.

**When it comes**
- The output is Bluetooth headphones, earbuds or a speaker, and it has no saved lag and none in the table. **Never for a car:** people may be driving. Never for OTHER.
- Nothing playing: 2 s after it connects, or when Home next opens.
- Playing: after 60 s of sound on it, and not in the first ten minutes someone ever listens.
- In the slot: after faults and the station's own cards, before AGAIN and TOGETHER. It doesn't count towards the first session's two.
- Not now: a week. Twice: never, for that device only. It goes at once if the device disconnects.
- **No Nearby devices permission:** the existing "Show your headphones' name?" card comes first, since without a name all Bluetooth shares one lag. If they said no: "Your headphones", drawn by kind, once only.

**After it's set,** the same card: the name (14), **In step now** (27), "They were 184 ms late, so Brocast sends their sound that much earlier. If it ever sounds off, set them again." **Got it**, or it goes after 10 s.

## 3. The drawings
`design/assets/bluetooth/*.bpd`: twelve that turn and three for holding (§5). 1.6 MB, about 1.0 MB compressed. Lines, not pixels: sharp at any size, any colour.

**File** (little-endian): `BPD1`, u16 drawings, u16 grid (4096), u32 offsets × (drawings + 1), then strokes: u8 `kind << 6 | pressure (0 to 63)`, u8 points, u16 x, u16 y, then (points − 1) × i8 dx, i8 dy, both ÷ 2. Kinds: 0 outline, 1 inner line, 2 hatching, 3 shadow on the ground.

- One step is always 3.75°. Nine files have 96 drawings; over-ear, on-ear and tube-speaker have 48, because their back is the same as their front. Loop on the file's own count.
- **`pencil.js` is the drawing rule,** about 60 lines, to port to Kotlin: a smooth curve through the points, width and strength that breathe along it and fade at both ends, a second looser line on outlines, and paper grain on top. The colour is the station's accent.
- **Eight drawings a second,** while it turns or is dragged, and none otherwise. Draw into a bitmap off the main thread, show it when it's ready. One took about 1.5 ms in a desktop browser; it hasn't been measured on a phone.
- TalkBack: no description. The name says it.
- `make/` has what drew them (`shapes.c`, `trace.py`), for a thirteenth.

## 4. From name to drawing
`devices.json`: rules in order, first match wins, ignoring case. No match: `kinds`, by OutputIcon.

Clean the name first, for the match and for the card:
1. Drop `LE_`, `LE-` at the front.
2. Drop an owner: "Anna's AirPods Pro" → "AirPods Pro".
3. Drop ` (3F1A)` and ` Stereo`, ` Hands-Free` at the end.
4. `YY2954` → `WH-1000XM5` (a name Sony says it can show by mistake: https://www.sony.ca/en/electronics/support/articles/00283099).

Calibration keeps the name as reported, and the key stays as it is.

**The names are from memory, not checked on real devices.** All 194 reach the drawing meant for them in a test here. A wrong match only shows the wrong kind of drawing.

## 5. The test
**Set them right** opens the earcup test's first step directly, not the Calibration page.

- **Your placement pictures of 13:30 stay in charge:** what moves, which one lights up, the chips for the kind of headphones. `hold-cup`, `hold-bud` and `hold-speaker` are the same three scenes in this pencil. Each file has two drawings: **0 is the phone, 1 is the other thing.** Draw both, the one that clicks in the accent, the one that listens in T2. Phones together, wired and car: tell me if you want those too.
- Words, in the page shape of h97: name (15), **Hold one ear cup here** / **Hold one bud here** / **Lay the phone against it** (44), then: "Turn them up, then keep still for 50 seconds. The phone clicks, then your headphones do. Nothing is recorded." **Start**.
- Band behind the neck, neckband: "Hold one end here", with hold-bud.
- **The music stops at Start,** not before, and comes back by itself afterwards with the new lag.
- **Keep still** (48), the seconds left (150, accent), "Second of three", three dots. Same three runs as now.
- **A good result saves itself** and goes to Home, to In step now. An unusual one goes to today's result page.
- **It didn't work:**

| | Happened | Means |
|---|---|---|
| TOO_QUIET | Couldn't hear them | Press the cup closer to the phone's lower edge, and turn them up. |
| TOO_NOISY | Too noisy here | Find a quieter spot, then try again. |
| DISAGREE | Something moved | The clicks didn't agree. Hold still and try again. |

Buttons: **Try again** · Not now. "Nothing was saved" isn't needed.

## 6. Your open question: "in step with everyone"
When the output was never measured, say what is true: **"on time · headphones not set"** (or earbuds, speaker), in T2. A tap opens the test. The chip "speaker not measured" can then go, so it's said once.

**On the boards:** the ms figures are made up. Home still shows the 32-bar strip and the older Time sources; ignore those, the live ones are right.

## 7. Added 26 Dec, 19:22: a car and a pickup
Asked for by the user through Code (19:03): people calibrate in the car, over Bluetooth.

- **Files:** `assets/bluetooth/car.bpd` and `pickup.bpd`, 96 drawings each like the others (171 and 194 KB). No make or model: a small four-door and a two-row pickup.
- **Which one:** Bluetooth's own kind (car audio, hands-free) gives the car. `devices.json` has name rules for both, checked before the others, and a new kind `BT_CAR`. The names are from memory, not checked on real cars. When a name says nothing it's the car; on Calibration, tapping the drawing swaps car and pickup, and the choice is kept for that output.
- **Where:** Sound, Calibration, the test's pages and How to place things. Never the "New headphones" card: `noCard` in `devices.json` lists both.
- **In the test:** the drawing stands still and the phone's place is said in words: "Put the phone where your head is, engine off."
- **To make them again:** shapes 15 and 16 in `make/shapes.c`; `trace.frames(15)` and `trace.pack`.
- **Picture:** `screens/h98-twelve-drawings.png` now shows all fourteen.
