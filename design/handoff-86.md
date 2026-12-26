# Hand-off 86: Responsive layout for phones and tablets, upright and on their side (BL-159, 11 Dec)

From the user, 8 Dec:
- Screen space is wasted at the left, right, top and bottom.
- Tablets get rotated between portrait and landscape often.
- Keep the UI and features organised in tiles.

Backlog: **BL-159** (this design). Build is **BL-160**. Related: BL-161 (each metric once), BL-162 (shorter SYNC tile), BL-164/165 (immersive visualiser, auto-hiding dock), BL-147 (Visualisations settings panel).

**Boards** (design canvas, row at y 14400): Responsive · the system, Responsive · Home on phones, Responsive · Home on tablets; row at y 16800: Responsive · Visualiser, Responsive · Satellites, Responsive · Settings.

**Exports:** `design/screens/h86-system.png`, `h86-home-phones.png`, `h86-home-tablets.png`, `h86-visualiser.png`, `h86-satellites.png`, `h86-settings.png`.

"Home" here is the Now playing screen (HomeV2); there is no separate Now playing screen to lay out.

## 1. Window classes
Go by the **app window**, not the device, so split screen and freeform windows work. Read them from `currentWindowAdaptiveInfo().windowSizeClass` (material3-adaptive) or work them out from `LocalWindowInfo`/`BoxWithConstraints`.

| Class | When | Home | Visualiser | Satellites | Settings | Navigation |
|---|---|---|---|---|---|---|
| Compact | width < 600 dp | 1 column | stacked dock | sky full width, lists below | one list | top bar |
| Compact height | height < 480 dp, any width (phones on their side) | rail + 2 columns | one-row dock | sky left 470, pane right | index + detail | rail |
| Medium | width 600–839, height ≥ 480 | top bar + 2 columns | stacked dock, 24 gutters | sky ≤ 560 tall, lists side by side | index + detail | top bar |
| Expanded | width ≥ 840, height ≥ 480 | rail + 3 columns | one-row dock; settings as side sheet | sky left (fills height), pane 420 | index + 2 columns of groups | rail |

Compact height is checked first: a 915 × 412 phone is wide, but it is laid out as compact height.

## 2. Spacing (dp)
| | Compact | Compact height | Medium | Expanded |
|---|---|---|---|---|
| Side space | max(12, inset) | rail, then 12 | max(24, inset) | rail, then 24 |
| Gap between tiles | 8 | 8 (12 between columns) | 12 | 12 |
| Columns | 1 | 372 + the rest | 2 equal | 3 equal |
| Tile width | full | ≥ 300 | 300–560 | 300–440; past 1440 dp of content the grid centres |
| Top | status inset + 4 | status inset + 4 | status inset + 8 | status inset + 8 |
| Bottom | nav inset + 12 | nav inset + 12 | nav inset + 16 | nav inset + 16 |

Today: Home uses 14 dp sides and 6 dp gaps. Compact becomes 12 and 8.

## 3. Edge to edge
1. **Draw to every edge.** Every screen paints its background behind the status bar, the gesture or button bar and the cutout. `enableEdgeToEdge` is already on in MainActivity.
2. **Insets go on content, not on the screen.** Replace `safeDrawingPadding()` before `verticalScroll` (HomeV2, SettingsPage, Satellites) with content padding from `WindowInsets.safeDrawing`:
   - Tiles scroll under the status bar behind a scrim: a 24 dp gradient from bg at 95 % to 0.
   - The last tile stops at nav inset + 12 (16 on tablets).
3. **Side space is max(gutter, inset), never gutter + inset.** A 32 dp cutout on its side gives 32 dp, not 46.
4. **Pictures go to the edge; controls are inset.**
   - The visualiser canvas and the 3D sky draw behind every bar and the cutout.
   - Buttons, chips and text keep to the safe area.
   - VisualiserScreen's not-full-screen `safeDrawingPadding()` on the AndroidView goes; that is where the black bands come from.
5. **The rail owns the cutout side.** Its background runs under the cutout and 3-button nav. Its buttons start after the inset.
6. **Font scale 1.3:** tiles grow taller, never wider. A column that would fall under 300 dp drops a column instead (expanded → 2, medium → 1).

## 4. Navigation: top bar or rail
- **Compact and medium:** the top bar as now. Four icon buttons (Settings, Time signals, Calibration, Share), then Find.
- **Compact height and expanded:** a `NavigationRail` on the start edge (72 dp on phones, 80 on tablets).
  - Find goes at the top, as a 48 × 56 outlined button with the scan icon and "Find".
  - The same four buttons follow, upright, in the same order.
  - Rail background `#0D1014`, with a 1 dp divider on its end side.
- The station line moves to the top of the first column.

## 5. Home
Same tiles, same contents (h84, h80, h77, h81). Only where they sit changes.

**Compact** (360 × 800, 412 × 915): one column, as now:
top bar · station line · Now playing · Enter the set dock · beat counter · time and sky · glance row · last event · React · Mesh · Sync · Receiving · On air today · News.
- On 360 × 800 the fold falls after the glance row.
- On 412 × 915, the last event and React also come above it.

**Compact height** (915 × 412):
- Rail, then two columns.
- **Play column, 372 dp:** station line, Now playing, dock.
  - The beat counter folds into the dock header, which already reads `LIVE · BAR 165 · 4/4 · 124 BPM`. That way the column fits 412 dp without scrolling.
- **Right column:** time and sky, glance row, last event, then the rest.
- Each column scrolls on its own. A 1 dp divider sits between them.

**Medium** (800 × 1280):
- Top bar and station line across the full width.
- Then two equal columns in **one** scroll:
  - **Left:** Now playing, **live picture**, dock, beat counter, React, last event.
  - **Right:** time and sky, glance row, Mesh, Sync, Receiving, On air today, News.

**Expanded** (1280 × 800):
- Rail, then three columns:
  - **Play:** station line, Now playing, live picture (196 tall), dock, beat counter.
  - **Time:** time and sky, Sync, last event, On air today, News.
  - **People:** React, Mesh, Receiving.
- **The glance row is hidden.** Its tiles jump down the page, and here everything is already in view.

**Live picture** (medium and expanded only): the spare height goes to the visualiser itself.
- **Size:**
  - Medium: square, as wide as the column.
  - Expanded: 196 dp tall.
  - Radius 14, 1 dp border.
- **Labels:** `VISUALS · <look>` bottom left in mono 10. A `⤢ Full screen` chip top right.
- **Tapping it** opens the Visualiser, the same as the dock's caption does today.
- **It pauses (last frame, dimmed)** in each of these cases:
  - when scrolled off;
  - at Screen level Reduced or lower;
  - with Battery saver on;
  - when the set has no visuals (the tile then hides).
- No flashing rules apply as on the Visualiser.

**Tile widths:** every Home tile must work from 300 to 560 dp.
- Nothing has a fixed width except the time card's sky half (132).
- The dock's roll and the beat counter's cells take the tile width.

## 6. Visualiser
The picture always fills the whole window, behind the bars and the cutout. Only the back button (44 dp, at the safe inset) and the dock are inset.

- **Compact and medium:** the stacked dock from h70.
  - Gutters: 16 on compact, 24 on medium.
  - The roll takes the full width, so its cells get wider, not taller.
- **Compact height and expanded:** the one-row dock from h70 landscape. Roll on the left (46 % of the width), caption on the right, Settings in the roll's header.
- **Camera re-fit:** on rotation and when the dock height changes, the camera re-fits to the space above the dock over 300 ms (instantly with Reduce motion).
- **Expanded, Visual settings open:**
  - The panel opens as a **380 dp side sheet** on the end side, not a bottom sheet.
  - The picture and dock take the rest of the width, and the camera re-fits to it.
  - The panel's contents are BL-147.
- Hiding the system bars and auto-hiding the dock is BL-164. This hand-off only says where things sit.

## 7. Satellites
- **Compact:** order is headline, then the 3D box, edge to edge (no gutters, height as now), then level chips, BY SYSTEM and IN VIEW.
  - The level chips stay on one line (11.5 sp, 10 dp padding, no wrap).
- **Compact height:**
  - **Sky pane:** the left 470 dp, full height, behind the status bar and cutout. The back button and level chips sit on the picture.
  - **Right pane** (scrolls): headline at 28 sp, BY SYSTEM, IN VIEW.
- **Medium:**
  - The sky box is full width, capped at **560 dp** tall. Today it is `aspectRatio(1f)`, which makes it 800 dp tall.
  - BY SYSTEM and IN VIEW sit side by side in two columns.
- **Expanded:**
  - The sky box takes the width minus 420 dp, at full height.
  - A 420 dp pane on the right holds the headline, BY SYSTEM and IN VIEW, with a 1 dp divider.
  - Today the square box would be 1280 dp tall.
- **On rotation,** the sky keeps its camera angle, zoom level and the selected satellite.

## 8. Settings
- **Compact:** one list, as now, with 16 dp gutters.
- **From 600 dp wide (and in compact height): index and detail.**
  - **Index** (200 on phones, 220–240 on tablets): Listening · You · Screen · Time · Archive · Delivery · Advanced · Developer.
    - Rows are 44 dp.
    - The selected row gets an accent tint at 12 % and a 3 dp accent bar on its start edge.
  - **Detail:** every group in order. Tapping an index row scrolls the detail to that group, and the index follows the scroll.
- **When the detail is 1100 dp wide or more** (expanded), the groups flow into two columns. That way a switch is never more than about 460 dp from its label.
  - Left column: Listening, You, Archive, Advanced.
  - Right column: Screen, Time, Delivery, Developer.
- **Sub-screens** (Internet time servers, Calibration and so on) open in the detail pane on wide windows, with a back arrow that returns to the group.

## 9. Rotation
- **No orientation lock** on any screen.
- **Playback never restarts or drifts.** The session lives in SessionService, not the activity, so rotation is a layout change only. Test it while the set is playing.
- **Scroll stays anchored** to the top tile in view. Key the tiles so `LazyColumn`/`LazyVerticalStaggeredGrid` can keep the same anchor item.
- **Open things stay open.** A bottom sheet on compact becomes a side sheet on expanded, and back again.
- **Top bar ⇄ rail**, with the same buttons in the same order.

## 10. Acceptance (BL-160's test)
Test Pixel, Galaxy and Moto, plus an emulated 10-inch tablet. Run each in portrait and landscape, at font scale 1.0 and 1.3. Pass when all of these hold:
- No clipped or overlapping text.
- No horizontal scroll.
- No gap wider than the gutters in this table.
- Playback and screen state are kept through rotation.
- Content passes under the status bar with the scrim.
- The visualiser and the 3D sky reach every edge.
