# Hand-off 87: Build your own Home (BL-175, 11 Dec)

From the user, 11 Dec 12:07: "allow [users] to build their own screen by placing, deleting, and rearranging tiles."

Builds on h86 (responsive layout). Backlog: **BL-175** (this design); the build is **BL-176**, which depends on BL-160.

**Boards** (design canvas, row at y 19200): Arrange Home · phone; Arrange Home · tablet and rules.

**Exports:** `design/screens/h87-arrange-phone.png`, `design/screens/h87-arrange-tablet.png`.

## 1. Getting into edit mode
There are three ways in:
- Hold any tile's **label** for 0.5 s. Labels have no other hold action. The beat-strip hold (h69) and the Stereo chip hold (h78) are not labels, so they keep their own.
- Settings › Screen › **Arrange Home**.
- **"Arrange this screen"**, a text button at the very bottom of Home.

A haptic tick plays on entry.

## 2. Edit mode
- **Edit bar** (replaces the top bar or rail header):
  - Left: `Cancel`.
  - Middle: `Arrange Home`.
  - Right: `Reset`, then the accent `Done` pill.
- **Hint line** (T3 11.5): "Drag ⠿ to move · − to remove · sizes where a tile has them. Playback carries on."
- **Every tile:**
  - Gets a dashed accent outline at 45 %.
  - Gets a 30 dp strip above its content: place number (mono 10, T3), ⠿ handle, name in caps, the size control where the tile has one, and − (26 dp red-outlined circle).
  - Keeps updating its content live, but taps on the content do nothing.
- **The Play tile:**
  - Now playing and Enter the set together are one tile. It shows `🔒 always on Home` instead of −.
  - It can move, but it always stays first. In multi-column layouts it heads column 1.
- **Small tiles** (glance size) share a row, up to three per row. Each keeps its own mini strip: place, ⠿, ⤢ (make Full), −.
- **Below the last tile:** a dashed `+ Add a tile` button, 52 dp.
- **Playback** is untouched. The session isn't paused or re-laid out.

## 3. Moving
- **Lift** with ⠿ immediately, or by holding anywhere on the tile for 0.3 s.
- **While lifted:**
  - The tile rises (1.5 dp accent outline, deep shadow, tilted 1°, offset 10/−6 dp).
  - The others slide apart.
  - A dashed accent slot shows where it will land.
- **Auto-scroll** near the top or bottom edge.
- **Drop:** haptic tick, and the place numbers update.
- **Reduce motion:** no tilt or slide; tiles swap places instantly.

## 4. Removing, sizes, adding
- **−** removes the tile at once and shows a snackbar for 6 s: "Removed Sync · **Undo**".
- **Sizes**, only where a tile has a short form:

  | Tile | Sizes |
  |---|---|
  | Mesh, Ahead, React | Small (glance tile) · Full |
  | Sync | Line (BL-162's one line) · Full |
  | Live picture | Short · Tall |

  The segmented control is 22 dp, with the selected option on accent.
- **Add a tile** opens a drawer. It's a bottom sheet on compact and medium, and a 380 dp side sheet on expanded, where you can also drag a tile straight onto Home.
  - **Header:** "Add a tile", plus "N not on Home".
  - **Groups:**

    | Group | Tiles |
    |---|---|
    | PLAY | Live picture, Beat counter |
    | TIME | Time and sky, Clock diagnosis, Sync |
    | PEOPLE | React, Mesh, On air today |
    | LISTENING | Receiving, News on the button, Kept |

  - **Each row:** a 52 × 40 thumbnail, the name, a one-line description, and either `+ Add` (accent outline pill) or `On Home` (row at 60 %).
  - **+ Add** puts the tile at the end. TalkBack says "Added at place 9 of 9".
  - **A tile added in an app update** gets a cyan `NEW` tag in the drawer. It joins Home by itself only for people still on the default layout.
- **Each tile can be on Home once.** That also keeps BL-161's "each metric once".

## 5. Done, Cancel, Reset
- **Done** saves and leaves edit mode.
- **Cancel** puts back the layout from before edit mode, after asking "Discard changes?" if anything changed.
- **Reset** asks "Put Home back the way it came?" and then shows a snackbar with Undo.

## 6. One list for every screen size
- The layout is **one ordered list** of `{tileId, size}`, stored on the phone only (ScreenPrefs).
- **Compact** shows the list top to bottom.
- **Compact height, medium and expanded** flow it into columns in order (h86): down column 1, then column 2. Small tiles next to each other share a row.
- No per-device layouts, so rotation never reshuffles.
- **While the drawer is open as a side sheet,** the grid uses the space left (2 columns on a 1280 dp tablet) and goes back to 3 when the sheet closes.
- **Notices are not tiles:** first listen, taking back music, headphones name, Find help and order news still appear above the tiles when they apply.

## 7. Default layout
People who never edit see h84/h86 exactly:
Play · Beat counter · Time and sky · Mesh (Small) · Ahead (Small) · React (Small) · Last event · React (Full)\* · Mesh (Full)\* · Sync · Receiving · On air today · News.

\*The glance row and the full cards are the same tiles today. For the default only, when a tile's Small size is near the top, its Full card also shows further down. Once someone edits, each tile appears once, at the size they chose.

## 8. Screen readers
- Each tile in edit mode has custom actions: **Move up, Move down, Move to top, Remove, Change size**. Nothing needs dragging.
- The edit bar is announced as "Arrange Home. Editing. Done button."

## 9. Acceptance (BL-176)
Run on a Pixel and on an emulated tablet:
1. Enter edit mode.
2. Move 3 tiles.
3. Remove 2 tiles, then undo one removal.
4. Add 2 tiles from the drawer.
5. Resize one tile.
6. Tap Done.

It passes when:
- The layout survives rotation and an app restart.
- Reset restores the default.
- TalkBack can move a tile without dragging.
- Playback never stops at any point.
