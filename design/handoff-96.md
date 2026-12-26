# Hand-off 96: Flowtime adjudication, "Who sets the time" (BL-173, 26 Dec)

Request: user, 8 Dec: an interactive tile on Time signals that shows which source sets flowtime, why, and what would make it switch. Name: "Flowtime adjudication".

**Boards** (design canvas, y 36300): Who sets the time · try it (playable), the screens.
**Export:** design/screens/h96-who-sets-the-time.png.
Build: BL-214. It is where Home's Internet, Nearby and Hold subtiles lead (h90), so they no longer need the older sheets.

## 1. The idea
Each source is one line. The line is how far off that source could be, centred on one thin vertical line. **The shortest line sets the time.** Nothing else on the tile needs explaining.

## 2. The tile (first on Time signals)
1. "Flowtime adjudication", 14.5, T3.
2. The source in charge, 40, −.045em. Under it, 14.5: "set the time, to within ±0.9 ms".
3. Three rows, 62 dp each: Satellites, Internet, Nearby.
   - Dot (filled = answering, ring = not), name 17, state 13 T3, ± in mono 14.5.
   - The line, 7 dp under the words. In charge: accent, 4 dp. Others: T2, 2 dp.
   - Width: `304 × err / S`, where S = 1.1 × the largest ± shown. Never under 6 dp. The scale is linear on purpose: next to the internet, good satellites are nearly a dot, and that is the truth.
   - **Two ticks** on the line in charge, at 0.8 of its width: another line has to fit between them.
4. One or two sentences, 14, T2 (§4).
5. Look ahead (§3).

The ± of the source in charge turns amber above 5 ms, as everywhere. Look once a second, five times while a source is taking over.

**Hold isn't a row.** It's the source in charge with a ring for its dot: "from memory, to within ±4.5 ms", "12 min ago".

## 3. Look ahead
Shown when the phone has a fit of its own and the two don't disagree.
- **Tap a source** to silence it. **Drag** the knob from now to 6 h: `t = 6 h × x^2.2`, marks at 10 min, 1 h, 6 h.
- Silenced: `fit.errAt(now + t)`. Not silenced: its ± as it is now. Then the app's own rule, 0.8 for 10 s, in steps of 10 s.
- The label becomes "What if" with **Back to now**. The headline says who would lead, the foot says "Nothing has changed on your phone." It never touches `FlowTime`.
- It goes back to now by itself when the tile leaves the screen.

## 4. Words
| State | Headline | Under it | Sentences |
|---|---|---|---|
| Normal | Satellites | set the time, to within ±0.9 ms | The shortest line wins. To take over, another has to be a fifth shorter for 10 seconds. |
| Challenger | Internet | Satellites take over in 4 s | Satellites just answered, and their line is much shorter. They take over if it stays that way. |
| Hold | Satellites | from memory, to within ±4.5 ms | Nothing is answering, so the phone counts on by itself from the best time it had. The line grows until something answers. |
| `gpsVetoed` | Internet | Satellites disagree, so they sit out | They can't both be right. The internet's time comes from 36 places, so satellites sit out until the two agree for 10 seconds. |
| Peer | Amber Fig Heron | lends its time, to within ±31 ms | This phone has no time of its own yet, so it borrows. It stops the moment satellites or the internet answer. |
| No source | Nobody yet | The music waits for the time. | Go near a window for satellites, or join Wi-Fi. Either one is enough. |
| Test bench policy | Satellites | the only one asked, by your choice | |

"Set" for Satellites, "sets" for Internet.

**Looking ahead:**
- Would lead: "would still lead after 10 min, ±4.0 ms". Would change: "would set the time after 29 min, ±6.0 ms".
- Satellites silent, before: "If satellites went quiet, their line would grow a little every second. The internet would take over after 22 min."
- After: "The satellites' line grew while they were quiet. After 22 min the internet's was a fifth shorter, so it took over."
- Internet silent: "Satellites don't need the internet, so nothing changes."
- Both: "With nothing answering, the phone counts on from the best time it had. Both lines grow at the same pace." Only say "same pace" if the two growths are within a tenth; otherwise stop after the first sentence.
- Past ±100 ms: "Past ±100 ms the phone is too far out to stay in step. A window or Wi-Fi puts it right in seconds."
- Nearby silent: "Nearby phones are only asked while this phone has no time of its own, so nothing changes."

## 5. Movement
- **Taking over:** the challenger's line fills with the accent from the left over its 10 s (`challengerSince`). At the switch the headline cross-fades, 200 ms. If the lead is lost, the fill drains in 300 ms.
- **They disagree:** the satellites' line is drawn off centre, by the real difference, in amber. S = 1.08 × (difference + its ±).
- Widths ease over 250 ms. Reduce motion: they step.
- **TalkBack:** a row is a button: "Satellites, heard now, plus or minus 0.9 milliseconds, sets the time. Tap to see what happens without it." The knob is a slider: "after 22 minutes". The headline is a polite live region.

## 6. BL-139: the word "nearest"
Every server is asked every round since 7 Dec, so "nearest" is wrong. Please change with this build:

| Where | Now | New |
|---|---|---|
| ClockSheet, first round | Asking the nearest servers for the first round… | Asking 54 places for the time… |
| ClockSheet, "Ask" | Every round Brocast asks the N nearest stratum 1 servers, each wired to an atomic clock or GPS, for the time. | Every round Brocast asks all N servers for the time. Each is set straight from an atomic clock or satellites. |
| ClockSheet, row | ±… asking the nearest servers | ±… asking |
| Time sources, Internet | 36 places · nearest 31 ms | 36 places · quickest 31 ms |

**On the boards:** ±0.9 ms and ±6 ms are samples. The look ahead on the playable board runs the app's rule with 5 ppm growth.
