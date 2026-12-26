# Hand-off 94: Goosebumps (BL-167, 26 Dec)

Request: user, 8 Dec: in Auto, a tap just after something gives goosebumps records what was on screen, to learn what works. Off by default, one small button, a brief confirmation, no counter or score, stays on the phone.

**Boards** (design canvas, y 30900): Goosebumps · try it (playable), the screens.
**Export:** design/screens/h94-goosebumps.png.
Build: BL-168 (button and log), BL-209 (Your moments).

## 1. The button
- **Circle 44 dp, touch area 56 dp.** Right edge: 16 dp in from the safe area. Upright: its centre 264 dp above the bottom, so it clears the dock. On its side: centre 45 % up. Same place whether the controls are showing or hidden.
- **Glyph:** seven dots, 2-3-2, like skin.

| State | Fill | Ring | Dots |
|---|---|---|---|
| Controls hidden | #04060B at 25 % | #ECEFF2 at 34 % | #ECEFF2 at 50 % |
| Controls showing | #04060B at 55 % | #ECEFF2 at 80 % | #ECEFF2 |
| Tapped | station colour | station colour | #0A0C0F |

- **Shown only when** it is switched on, the scene is Auto and music is playing. Until Auto exists (BL-204), show it on every scene; the scene is in the record.
- **It never asks.** No blink, no brightening after a drop, no hint, no count. A nudge would change the answer.

## 2. A tap
1. On touch down: fills with the station colour. One haptic tick (`EFFECT_TICK`).
2. Thirty-eight short hairs stand up around it, all leaning the same way: 270 ms up, hold, gone by 900 ms. They reach 17 dp past the circle and nothing else on the picture moves.
3. It stays filled for 3 s. **Tap again in that time to take it back.** Then it goes back to waiting.
4. The first time only, beside it: "Noted. Only on this phone."

- A tap on it doesn't show or hide the controls.
- Reduce motion or No flashing: it fills, no hairs.
- TalkBack: "Goosebumps, button". After: "Noted. Tap again to take it back." Then "Taken back."

## 3. Turning it on
- Visuals › Screen › What's shown: a seventh line, **Goosebumps**, and its dot on the small phone. That page's sheet is 474 px high. "Just the picture" doesn't switch it off.
- Until the new menu is built (BL-203): one switch in today's settings panel.
- **Your moments** is a text button under the list, and in Settings › Visuals.
- Run a test (h79) can offer "Goosebumps button on for this test". It goes back after.

## 4. What is kept
One file, `goosebumps.csv`, beside the events CSV. The page sends one message to the app; the app writes it. Write the row when the 3 s are over, or when the visualiser closes, so a tap taken back leaves nothing.

| Column | |
|---|---|
| `kind` | `tap`, or `seen` (below) |
| `wall_ms`, `flow_utc_ns` | when |
| `set_id`, `set_ms` | where in the set |
| `bar_beat`, `section`, `bars_in` | `324.2`, `breakdown`, `4` |
| `track_id` | |
| `scene`, `auto` | `Drift`, `1` |
| `cfg` | the settings in force, JSON |
| `cfg_10s` | what changed in the last 10 s: `[[-6.2,"scene","Club"]]` |
| `touched` | seconds since the camera was last moved by hand, or empty |
| `tier`, `size` | picture quality and window size |
| `output`, `pm_ms` | headphones or speaker, and the ± |
| `app` | version |

- The picture is worked out from the set, the time and the settings, so this row is enough to draw it again. No screenshot is needed.
- **`seen` rows matter as much.** One row for each stretch the button was on screen with music: `set_id`, `set_ms` from, `to_ms`. Without them nobody can tell "no goosebumps" from "not watching".
- **Don't correct the time.** Log the tap as it came. People tap a second or more after the thing that moved them (one study found the feeling peaks about 2 s after the sound changes: PMC8107501), so the analysis should look at the 4 s before.
- **Never:** sound, place, station key, name, contacts. Nothing is sent. 2 MB cap, oldest first.

## 5. Your moments (BL-209)
- Title at 44, "Only on this phone." Grouped by set.
- Each: the picture (320 × 172, radius 14), the time at 30, and where it was in words: "Two bars into the drop", "First bar of the breakdown".
- Draw each picture from its row when the page opens, one at a time, and keep it as a small JPEG in the cache.
- **Tap one:** the picture plays from 8 bars before. If other music is on, it plays without its own sound and the music carries on.
- **Swipe left** to delete, with Undo for 5 s. **Delete all** asks once.
- **Save a copy:** the share sheet, a zip with the CSV and the pictures.
- Run a test includes it only if its line is ticked. It starts unticked.
- Empty: "Nothing yet. Tap the circle when a moment gets you."

**On the boards:** the pictures come from the real visualiser page and a real set. The tapped moments are made up.
