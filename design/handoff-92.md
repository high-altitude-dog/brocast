# Hand-off 92: the visuals menu (BL-147, 26 Dec)

Request: user, 26 Dec: "Improve the visuals menu", then "when designing artistic things, try to be more Italian". Also the 8 Dec asks: better layout and grouping, a first look with a "wow", fun to play with.

**Boards** (design canvas, y 28800): Visuals menu · try it (playable), the screens, the scenes, every size.
**Exports:** design/screens/h92-visuals-menu-screens.png, -scenes.png, -sizes.png.
**Replaces:** the Settings panel in `looks/settings.js`, h70 "Settings sheet: Look moves to the bottom", and h89 §8's place for Quality (its behaviour stays).

**Style:** few things, large type, space, one gesture per page. No boxes inside boxes, no chips, no thumbnails. If something new needs a place, give it a word before a panel.

**Measured today** (real page, 360 × 800): 39 controls plus 6 looks; 3,120 px of list in a 455 px window, 6.9 screens. Effects start 2,091 px down.

## 1. First, make the picture bigger (BL-202, `look-nodes.js`)
On an upright phone the "keep the newest nodes clear of the HUD" box reserves room for the MFCC column and the key even when both are off, so the camera pulls back. Before and after are on the sizes board, rendered with the real page.
```js
const box = land ? [-0.88, HUD.mfcc ? 0.72 : 0.90, -1 + 2 * resB + 0.08, 0.84]
                 : [-0.86, HUD.mfcc ? 0.34 : 0.86, -1 + 2 * resB - 0.02, HUD.key ? 0.60 : HUD.legend ? 0.86 : 0.94];
```

## 2. The sheet
- **Name:** "Visuals". Same button in the dock.
- **Phone upright:** 404 px + safe area, flat top edge, `rgba(8,10,13,.86)`. No title bar.
- **Top row, 48 px:** Scenes · Screen · Tune, 16 px. The current one is T1 with a 7 px accent dot. ✕ on the right. Swipe down also closes.
- **The dock hides** while the sheet is open. The picture stays live and slides up; it doesn't shrink to fit the gap (I tried: it becomes a stamp).
  - fill 0.74 of the height, `shiftY = 0.03 − 0.92 × sheetHeight / windowHeight`, box y from −0.70, 300 ms. This changes h88 §3 for phones.
- **On its side and tablets:** a panel on the right, full height. 360 px on phones (pad 92 px high), 400 px on tablets (content at the bottom, pad 240 px). The picture shifts left by `panel / width` (NDC), size unchanged.
- Tapping the picture closes the sheet, as now.

## 3. Scenes (opens here)
1. **Names,** 44 px, weight 500, −.035em, in one row: Auto, Drift, Club, Chase, Stars, Lab, then Mine if there is one. The current name sits at the left edge in T1; the others are #66717D. Swipe or tap; 450 ms ease-out. The change shows on the next frame through the existing 200 ms cross-fade.
2. **One line,** 14 px: what the scene is. On Auto: "Now Drift. Changes with the music." After any change: "Club, your way." with **Undo** and **Keep as mine**.
3. **The pad,** 128 px high. Left to right: calm to wild. Bottom to top: far to close. The centre cross is normal.
   - Finger down: everything but the pad fades out in 200 ms and the sheet's background goes clear. Finger up: it comes back.
   - On Auto the dot is hollow and moves by itself. Touching anything stops Auto at the scene it's on, and it becomes yours.
4. **Five beat effects,** 52 px round switches: Pulse, Ripple, Echo, Steps, Snap. (Cluster Pulse, Trail Ripple, Echo Square, Step Ring, Corner Snap.)

**Pad values.** Middle = today's defaults. Between the points: straight line, or geometric where marked g.

| Setting | calm | middle | wild |
|---|---|---|---|
| cam.orbit | 0.3 | 1 | 2.4 |
| cam.kick | 0 | 1.2 | 4 |
| cam.swoop (g) | 32 | 8 | 2 |
| cam.follow (g) | 2.4 | 1 | 0.5 |
| cam.dropCut | off below 0.3 | on | on |
| lead.hold (g) | 16 | 8 | 4 |
| lead.release (g) | 8 | 4 | 1.5 |

| Setting | far | middle | close |
|---|---|---|---|
| cam.distance (g) | 1.6 | 1 | 0.72 |
| lead.depth | 20 | 60 | 100 |
| mk.size | 0.8 | 1 | 1.3 |
| cam.loose (new) | 0 | 0 | 0.8 |

`cam.loose` multiplies `hold` by `(1 − loose)`. Without it, "close" does nothing: the keep-clear rule pulls the camera straight back.

**Scenes** (x, y on the pad, 0 to 1; everything not listed is the default):

| Scene | x, y | Zoom-ins | Squares | Effects | Shown |
|---|---|---|---|---|---|
| Drift | .10, .40 | off | trail 16, no numbers | Ripple | title |
| Club | .92, .72 | crash, 1 beat, no countdown | trail 5, no numbers | Pulse, Ripple, Echo | notes ahead, title |
| Chase | .70, .80 | orbit, 4 beats, 1 bar of silence | trail 20, no numbers | Steps, Snap | instrument names, title |
| Stars | .35, .50 | off | trail 0, no links, no numbers | Pulse | nothing |
| Lab | .50, .50 | as today | as today | none | everything: exactly today's look |

These are starting points, checked on the real page at two moments of one set. BL-166 tunes them.

## 4. Auto (BL-204; ships after the menu, default once it's in)
- A pure function of the set's sections and flowtime, so every phone on Auto shows the same scene: intro and outro Stars, groove Chase, breakdown Drift, build Chase (y rises .55 → .95 with the build's progress), drop Club.
- Changes on beat 1 of a section, with the cross-fade; the drop is a cut. Never within 8 bars of the last change: skip the shorter section.
- Until it's built, leave Auto out and open on **Club**.

## 5. Screen
Second line: **What's shown · Comfort**, and on the right **Just the picture** (all six off; then "Show everything").
- **What's shown:** the phone drawn small (132 × 262) with each part where it really is, lit when on, next to its name. Tap either.

| Today | Now |
|---|---|
| Instrument key (top) | Instrument names |
| Key square (top right) | How to read it |
| MFCC column (right) | Sound fingerprint |
| Four numbers on markers | Numbers |
| Time bar (bottom) | Notes ahead |
| Title, track, section and bar | Title and time |

- **Comfort:** No flashing · Show the phone's clock and bars (h88) · Movement: As phone, Full, Less · Quality: Auto, Best, Balanced, Saver, with the h89 "now" line and Why?

## 6. Tune
Second line: **Zoom-ins · Camera · Squares · Details**. One line per setting, 41 px: name left, value right, in the accent when it isn't normal. On/off changes in place. Last line: "Put everything back" (with Undo for 6 s).

**Tap a value → one control at a time.** The sheet drops to 196 px: name, value at 44 px, slider with a small mark at normal, then "Normal 1.2 %" (tap to go back to it), Previous, Next, Done.

| Page | Lines (today's label → new) |
|---|---|
| Zoom-ins | Lead-in zoom → Zoom in before a sound plays · When it comes in · When its sound changes · When its pattern changes · Zoom type → How it moves · Arrive early by · How close · Stay for · Ease out over · Counts as coming in after → Silence before a comeback · Priority… → Favour first times and returns · Counts as a return after → A return is after · Countdown on screen |
| Camera | Orbit speed · Framing · Follow the last · Phrase change swoop → Glide between phrases · Hard cut into drops · Push on each kick |
| Squares | Trail · Size · Similarity links → Lines to similar sounds |
| Details | Stems → Instrument split: Newer, Older · Hide notes quieter than · Earlier looks (the five prototypes, as the user asked on 16 Nov; names only, no verdicts) · the "35,436 nodes · 40 MFCC → PCA → 3D" line |

## 7. Colour, type, motion
- The accent is the **station colour** (today it's a fixed green). The app sends it: `window.setAccent('#C8FF4D')`; same contrast rule as `Ink.accent`. Default #C8FF4D. Instrument colours never change.
- Bundle Space Grotesk 400/500 and JetBrains Mono 400 with the page (the app already has them).
- Reduce motion: names jump instead of sliding, no fades, the pad works as usual.

## 8. Screen readers and keys
- Names: a radio group. Effects and parts: switches. The small phone is hidden from TalkBack; the list next to it says the same.
- The pad is two sliders for TalkBack, "Calm to wild, 92" and "Far to close, 72". Arrow keys move it by 5.
- Touch targets are at least 41 px high; the ✕ and the tabs are 48.

## 9. Storage
Same key, `brocast.vis.settings`, plus `scene`, `x`, `y`, `mine`. Anyone who has changed settings before keeps them as **Mine** and opens on it. Everyone else opens on the default scene.

## 10. Passes when
- Scenes, the pad and the effects are all usable without scrolling at 360 × 640 and up.
- Each pad corner gives a clearly different picture in a groove and in a drop, never an empty one.
- Every one of today's 39 settings can still be reached and set.
- Frame rate with the sheet open is no lower than with it closed.
