# Hand-off 70 — Visualiser bottom dock (user 28 Nov)

User: "in the visualiser screen, make better use of the space at the bottom bar, set/track name, and the settings button. The 'nodes' option can be inside settings (right at the bottom)".
Board: Visualiser · bottom dock (canvas x 39450, y 2600). Export: `design/screens/visualiser-dock.png` (portrait, Settings open, landscape).
Repo: `visualiser/looks/` (index.html, look-nodes.js, settings.js, main.js).

## Was
Roll with `NOW BARS 165-166` and `35436 NODES 40 MFCC > PCA > 3D` over it; title and track line centred under it; Settings and `LOOK · NODES` floating bottom-right on top of the right end of the roll (the overlap noted in docs/progress.md).

## Now: one dock along the bottom, nothing floating
Background: vertical gradient `rgba(4,6,11,0) 0% → .88 at 22% → .96 100%` so the cloud fades out behind it. Side padding 14 px portrait / 18 px landscape, bottom 14 px + safe-area inset.

1. **Header row, 44 px**
   - Left: `NOW · BARS 165–166` (10.5 px, .1em, #c9d4e8 at 85 %) then `4 / 4 · 124 BPM` (10 px, #8d9bb5).
   - Right: the Settings button (DOM, `#setBtn`): 34 px square, 1 px #2a3550 border, rgba(8,11,18,.82) fill, sliders icon 20 px, inside a 44 px hit target, flush right. `aria-label="Visual settings"`. Replaces the text "Settings" button.
   - The `N NODES · 40 MFCC → PCA → 3D` label is removed from the HUD (it moves into Settings › Look).
2. **Roll** — full dock width; 7 lanes × 15 px; instrument names right-aligned in a **60 px** label column (46 px clips "VOCALS"/"MELODIC"), lane colour, dimmed (35 %) when nothing is coming; bar lines every bar, stronger every 4; played cells 35 %, upcoming 95 %; white playhead. Otherwise as built.
3. **Caption, 2 lines, left/right** (was centred)
   - Left, flex 1, ellipsis: set title 15 px .2em white 600; below `TRACK 03 · <track title> · DROP` 11 px .1em #c9d4e8 (track title only when the set has a track list).
   - Right, no shrink: time in set mono 15 px tabular; below `BAR 165.4 · of 1:52` mono 10.5 px #8d9bb5 (set length).

## Landscape
Dock is one row: header + roll on the left at 42 % of the width, caption on the right aligned to the bottom; the header drops the metre (`124 BPM` only).

## Settings sheet: Look moves to the bottom
- Remove `#looks`, `#looksMenu`, `#looksBtn` from the HUD.
- In settings.js append a last group **LOOK** (after Motion, below a 1 px #2a3550 divider), sub: "Right at the bottom: the look itself. Others are the earlier prototypes."
- Rows (role=option, min 44 px): title 11 px .08em + verdict chip (CURRENT #3fe0a0, REJECTED #ff8a6b) + one-line description. Selected row: rgba(30,40,64,.97) with 3 px white inset bar on the left.
  - NODES · CURRENT — "Per-instrument nodes in a shared timbre space. 35,436 nodes · 40 MFCC → PCA → 3D · stems: Visuals" (live numbers).
  - Prototypes as they are listed today; a look that needs missing data is greyed (45 %) with the reason, e.g. "Needs the set's .layers file (not on this phone)".
- Choosing a look closes nothing; the sheet stays open so the change can be seen behind it.

## Fit and switches
- Camera fit / `capY` use the dock's real height: header 44 + roll 111 + caption ≈46 + 14 + safe area (portrait ≈215 px + inset).
- Display › Time bar off → header + caption only. Caption off → header + roll only. Both off → only the Settings button, bottom-right, 44 px.
- Full screen: dock clears the gesture bar (env(safe-area-inset-bottom)).
- Heights from `--vh`, never `vh` (WebView bug).
