# Hand-off 101: Time, in the new look

26 Dec 2026 · Build: BL-237 · Rules and parts: h99 · Picture: `screens/h101-time.png` · Try it: `new-look.html`

No change to how time is chosen, measured or shown to other phones. Words from `DefinitionsScreen` and h96 stay.

## 1. Time signals

Words: **Now, Compare, Check.**

- **Now.** "±0.9 ms" at 64, "Satellites set the time." Then one line for each source, out from the middle on a log scale (0.1 to 100 ms): the shortest is in charge and thicker (3, the others 1.6). It's h96's picture at rest; dragging it looks ahead, as built. Rows with a dot in the source's colour: Satellites, Internet, Hold, Nearby. Folds: *Who takes over, and when* (h96's rule, hand-overs since you started, sunrise and sunset), *Technical detail* (reference, fit window, drift, link, safety limit).
- **Compare** (was Clock diagnosis). For each clock its name, "38 ms behind", and a line from the middle, on a log scale, left behind and right ahead. What Brocast doesn't use says so. Flash each clock on its second. Fold: every clock against every other, as the grid.
- **Check** (was Safety check). "Passed" with a tick, or "They don't agree" in amber. What it means, the difference, the 50 ms limit, when it was checked, how many failed.

The moving picture of the sources (satellites, mast, hourglass) moves to Technical detail; its tap-to-explain text is each row's own line now.

## 2. Internet time (h93, and "How the clock is set")

"±6.0 ms", one sentence, then the round: each answer a line with a dot, the stretch where they overlap shaded, the ones left out dotted. Rows: answered, averaged (with why some weren't), last round, ask every. "Ask now" is a line button. Folds: Technical detail (the five steps and the formulas as they are now), Every server. Places, Choose and Add: h93.

## 3. Satellites

- The sky at 304. Shapes stay as you have them (● ◆ ▲ ■, ring when not used); the boards show dots only for speed of drawing.
- "10 of 14 in use", then your verdict sentence. "No satellite time yet." and "Holding the last satellite time" (18:06) open the page as its sentence, h104 §4.
- One satellite: a page of its own, distance first ("23,410 km"), then the rest of SatCard as rows. Same figures, same credit line.
- 3D: the picture fills the screen; under it the one satellite it shows, and Your sky, Orbits, Whole Earth as words.
- What limits it: three bars, the longest in the station colour. Its name wraps.

## 4. Sync, Realign, Event log

- **Sync** (Sync view and Beat sync view in one). Words: Seconds, Beats, Both, Line. The hand, one sentence, Picture and Sound sliders with a tick at zero, flash, *Full-screen line*, *I hear an echo*. The "audio nudged" banner is h97's message.
- **Sync line.** Black, one white line. Words only at the start mark and the foot. Hold 2 s to leave, tap for controls, as now.
- **Realign** (was Flowtime realignment). "2.4 ms behind", the curve of how it closes, one slider, what it does to the speed, "Close the gap". Jump is text. In step: "In step", and only the switch.
- **Event log.** Words: All, Time, Music, People. Time in mono 12.5, the event at 17, its detail under it. The log-time strip (1 s to 1 h) goes above the list when there are more than 20 events. Copy and Share at the foot.
