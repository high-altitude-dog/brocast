# Hand-off 89: Visual quality on every screen (BL-177, 11 Dec)

From the user, 11 Dec: optimise the visualisations for every screen type, so people with high-quality, high-DPI screens get the very best visualisation experience.

Backlog:
- **BL-177:** this design.
- **BL-178:** page build (vis, `visualiser/looks`).
- **BL-179:** app build (main).

Related: BL-165 (immersive), BL-166 (wow defaults: judge them at High or Ultra, then check Saver), BL-061 (frame rate baseline).

**Board:** Visualiser · quality on every screen (canvas y 22400).
**Export:** `design/screens/h89-visual-quality.png`.

## What the code does today (`visualiser/looks/main.js`, `look-nodes.js`, `post.js`, read 11 Dec)
- **Resolution:** `resize()` caps the render scale at **1.5 × devicePixelRatio** ("research §5"). On a 3× screen (Pixel Pro, Galaxy S Ultra, most flagship tablets) that's half the pixels on each side, so a quarter of the pixels, stretched.
- **Anti-aliasing:** `WebGLRenderer({ antialias: false })`, and the scene render target has no MSAA samples, so lines and points stair-step.
- **Point size:** `gl_PointSize = uSize`, about 2 render px and not scaled by the render scale. The sharper the screen, the smaller the nodes.
- **Adapting:** the fine scale only steps down once frames pass 32 ms (about 31 fps), and only steps up below 18.5 ms. Nothing aims for 90 or 120 Hz.
- **Wasted work:** `preserveDrawingBuffer: true` is always on, which costs a full-frame copy every frame. It's only needed for captures.

## 1. Quality tiers
| Tier | Render scale | Anti-aliasing | Bloom | Frame target | Colour |
|---|---|---|---|---|---|
| **Ultra** | the screen's own DPR (cap 3) | 4× MSAA (`samples: 4` on the scene target) | full chain, half-float | the display's rate (90/120) | Display P3 where allowed |
| **High** | up to 2× | 2× MSAA | full chain | the display's rate, at least 60 | Display P3 where allowed |
| **Standard** (today's look) | up to 1.5× | none | full chain | 60 | sRGB |
| **Saver** | 1× | none | half size, 2 levels (skip 1/16) | 30 | sRGB |

Within a tier, the existing fine scale still steps by 15 %, with a floor of 0.7 of the tier's scale.

## 2. Measure the screen (app → page, BL-179)
**Send on load and on change:** `window.setDisplay({...})` with:

| Field | Source |
|---|---|
| `dpr`, `wPx`, `hPx` | the physical size |
| `refresh` | the current rate |
| `refreshMax` | the highest refresh rate among the supported modes |
| `wideColor` | `Display.isWideColorGamut` |
| `hdr` | `Display.getHdrCapabilities` (reported, not used yet) |
| `lowRam` | `ActivityManager.isLowRamDevice` |
| `batterySaver` | Battery saver on or off |
| `thermal` | `PowerManager.currentThermalStatus`, plus `getThermalHeadroom` where available |

**The page adds** the GPU, from `WEBGL_debug_renderer_info`.

**Refresh rate:** while the visualiser is in front, set the window's `preferredDisplayModeId` to the highest-refresh mode at the current resolution. Restore it on leaving.

## 3. Start tier
- **The first time the visualiser opens on a device** (and again after each app update), run a silent **3 s benchmark**:
  - Draw the current scene at Ultra, then High, then Standard, behind the first-frame cover. Music is unaffected.
  - Pick the highest tier whose 95th-percentile frame time is under **80 % of the frame budget** (budget = 1000 / target fps).
  - Cache the result per device and app version.
- **Why? › Test again** re-runs it.

## 4. Adapting
- **Step down a tier:** if the 95th-percentile frame time stays over budget for 2 s.
- **Step up a tier:** after 15 s comfortably under 60 % of the budget, try one tier up.
- **Limit:** at most one tier change per 15 s.
- **Timing:** tier and resolution changes wait for the next bar 1, or the next cut on a drop, and cross-fade over 200 ms. They never happen during a drop.

**Heat and battery always win:**
- Thermal *moderate*: cap at High.
- Thermal *severe* or worse: Saver.
- Battery saver: Saver, 30 fps.
- Low-RAM device: High at most.

## 5. Same size in millimetres on every screen
- Set every size in **CSS px** × the render scale:
  - point size (`gl_PointSize = uSize * uDpr`);
  - line width (draw lines as quads, not GL lines);
  - label text;
  - bloom radius and the roll's cells.
- Nodes then look the same physical size on a 1.5× Moto and a 3× flagship. Ultra is simply sharper.

## 6. Wide colour
- **When to use it:** when `wideColor` is true and the WebView supports `drawingBufferColorSpace`. Set it to `'display-p3'` on Ultra and High.
- **Colours:** re-specify the 7 instrument colours and the station colour in P3, so the saturated greens, magentas and cyans no longer clip to sRGB.
- **Out of scope:** HDR output waits for WebGL support.

## 7. Cheaper for the same picture
- `preserveDrawingBuffer` only while capturing (`window.__capturing`).
- Half-float bloom targets only on Ultra and High.
- Skip the 1/16 bloom level on Saver.

## 8. Setting
In Visual settings, under LOOK (the panel itself is BL-147), add **Quality**, a 4-way segmented control:

| Option | Behaviour |
|---|---|
| **Auto** (default) | as above |
| **Best looking** | starts at Ultra; steps down only for heat, or when under 45 fps |
| **Balanced** | High at most |
| **Battery saver** | Saver |

Under the control, a mono 11 line shows what is running: `Now: Ultra · 1344 × 2992 · 120 fps · 4× MSAA · P3`. A **Why?** link opens one line per reason it isn't higher, for example:
- "Phone is warm (moderate): kept at High"
- "Battery saver on"
- "Frames under 90 for 2 s: stepped down at bar 1"

## 9. Acceptance (BL-178 + BL-179)
Run on Pixel, Galaxy, Moto and an emulated 10-inch tablet (2560 × 1600). The `perf=1` overlay and `frameLog` show the start tier and the steady tier.

It passes when:
- **Sharpness:** on any 3× phone that holds Ultra, a 1:1 screenshot crop shows no stair-stepping on lines.
- **Frame rate:** 95 % of frames meet the target over a 10-minute set.
- **Size:** nodes measure the same physical size (±10 %) on all phones.
- **Heat:** a 20-minute run shows no stutter from heat. Step-downs happen at bar 1, never mid-phrase.
- **Battery:** drain per hour is reported next to Standard.
