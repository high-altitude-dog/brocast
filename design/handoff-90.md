# Hand-off 90: "Time and sky" becomes Local time + Time sources (BL-184, 26 Dec)

Request: user via main, 26 Dec 01:16 (design/feedback.md, "Time sources split").

**Boards** (design canvas, y 24000): Time sources · states, and Time sources · on Home and rules.
**Exports:** design/screens/h90-time-sources-states.png, design/screens/h90-time-sources-home.png.

This replaces the h84 "Time and sky" tile on Home:

| Old (h84 "Time and sky") | New home |
|---|---|
| Local time, GMT line, "you'd hear it within" | **Local time** tile |
| Source chip | "fed by" chip on Local time |
| Sky, "N of M in use", "would give ±X" | Satellites subtile of **Time sources** |

## Local time (h87 sizes: Full, Line)
**Content:**
- Label `LOCAL TIME · GMT−7`.
- Flowtime as HH:mm:ss, 44 sp mono.
- GMT line, 11.5 mono T3.
- A **fed-by chip**: `● fed by satellites ±0.9 ms`, 10.5 mono, in the state colour.
- "you'd hear it within ±X", 11 sp T2.

**What the in-charge source shares with Local time** (colour is never the only signal):
1. **Edge colour:** Local time gets a 3 dp left edge in the state colour, matching the subtile's 1.5 dp border.
2. **A tag:** the subtile shows `↑ TIME` (mono 9, state colour) where its › would be.
3. **One pulse per second:** the seconds digits glow and the subtile's dot glows with them, 300 ms ease-out.

**No time yet:** the phone clock, in T3 with seconds in T4. A dashed chip reads "phone clock · not synced", plus "music waits for a time source". No edge, no pulse.

**Line size:** a single row, `00:23:02  GMT−7  ● satellites ±0.9 ms`.

## Time sources (one size; pinned in h87: can move, can't be removed, so the satellites stay on Home)
**Header:** `TIME SOURCES` on the left; `flowtime ±0.9 ms ›` on the right, which opens Time signals.

**Body:** two equal columns with an 8 dp gap.
- **Left:** the Satellites subtile, full height.
- **Right:** Internet, Nearby and Hold, stacked with 6 dp gaps.

The 1 + 3 layout holds from 300 to 560 dp. In tablet columns of 400 dp or more, the sky grows to 140 dp.

**Each subtile** (radius 12, padding 8/10, bg #0E1217, 1 dp LINE border). The whole subtile is the tap target.
1. Name, 10 sp caps T3, then › or `↑ TIME`.
2. Dot plus the state word, 13.5 sp bold.
3. ±ms: that source's own `errAt(now)`, mono 12 T1. Leave it blank when there's no fit.
4. One detail line, 10.5 sp.

**States.** Colour belongs to the state, not the source:

| State | Look | Meaning |
|---|---|---|
| IN CHARGE | lime, 1.5 dp lime border, lime tint 7 % | sets flowtime now |
| TAKING OVER | cyan; cyan border at 55 %; a 20 dp ring round the dot fills over 10 s | the challenger |
| READY | T2 | has a fit |
| SEARCHING | T3, three dots | no fit yet |
| OFF | T4, dashed border | off, no network, or nothing to hold |
| Hold in charge | amber, border and tint | flowtime runs on the last fit |

**Satellites subtile:**
- **Sky:** 106 dp, or 120 dp when Satellites are in charge, with the satellites in use ringed in lime.
- **While searching:** a slow sweep, one turn per 4 s.
- **Fading:** dots fade over 30 s as satellites drop.
- **Caption:** "4 of 9 in use · 3D fix". A second caption carries "taking over in 6 s" (cyan), "lead lost · starts again" (T3) or "a window helps" (amber).

**Countdown:**
- **Who counts down:** the GPS or NTP source that isn't in charge and whose error is below 0.8 × the chosen source's.
- **Running:** the ring fills over 10 s, the caption reads "taking over in N s", and at the switch both tiles swap over 300 ms.
- **Reset:** a single tick that isn't 20 % better drains the ring in 300 ms, sets the word back to READY, and shows "lead lost · starts again" for 3 s.
- **Code needs:** a FlowTime getter for the challenger and `challengerSince` (BL-173 needs the same one).

**Nearby:**
- READY ("· spare") while a Brocast phone on this Wi-Fi answers but this phone has its own fit.
- IN CHARGE only when there's no GPS or NTP fit.
- Never TAKING OVER.

**Hold:**
- Lit amber when `mode()` is HOLD. The detail line reads "from satellites · 12 min": the chosen source and the age since `lastInputBoot`.
- Below that, a 126 × 20 amber line plots the error since the last fit (±0.9 → ±2.1).
- A third line is reserved for the learned hold model, e.g. "learned drift 0.4 ppm" (BL-181).

**Taps:**
- Satellites → Satellites screen.
- Internet, Nearby, Hold → Time signals, scrolled to the Flowtime adjudication tile (BL-173), with that source picked.
- Local time and the header → Time signals.

**Default order** (h87): Beat counter → Local time → Time sources. On a 360 × 800 phone, Time sources starts at the fold.

**Reduce motion:** no pulse or sweep, and the ring moves in 1 s steps.

**Screen reader:** "Satellites, in charge, plus or minus 0.9 milliseconds, 4 of 9 in use. Opens Satellites." The countdown is announced at its start and at the switch only.
