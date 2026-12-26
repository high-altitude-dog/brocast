# Hand-off 88: Immersive, full-screen visualiser (BL-164, 11 Dec)

From the user, 8 Dec: the visualisation screen doesn't use the whole screen.

Backlog: **BL-164** (this design). The build is **BL-165**: main does the app shell; the vis session does the page in `assets/visualiser/looks/`. Related: h70 (dock), h86 §6 (where the dock sits at each size), BL-147 (settings panel), BL-166 (defaults and wow).

**Boards** (design canvas, row at y 20600): Immersive visualiser · states, and Immersive visualiser · sizes.

**Exports:** `design/screens/h88-immersive-states.png`, `design/screens/h88-immersive-sizes.png`.

**Supersedes h86 §6 on one point:** the camera no longer re-fits to the space above the dock. It fits the whole window (see §3).

## 1. Immersive by default
- On entry, hide the status and navigation bars with `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`. Leaving always shows them again. VisualiserScreen.kt already does both, but only when the page's Full screen setting is on.
- The page's **Settings › Display › Full screen** switch becomes **"Show the phone's bars"**, off by default. When on, the bars stay and the controls keep clear of them.
- A swipe in from an edge shows the bars over the picture for a moment. The picture and dock don't move.

## 2. The picture reaches every edge
- **The WebView fills the window with no padding at all.** Remove both `safeDrawingPadding()` and the `displayCutout ∪ systemGestures.bottom` padding from the AndroidView.
- **The app sends the page its safe area** with `evaluateJavascript("window.setSafeArea&&setSafeArea(t,r,b,l)")`, in CSS px:
  - It covers the display cutout on each side, plus the bottom system-gesture zone.
  - When "Show the phone's bars" is on, it also covers the status and nav bars.
  - Send it on load and whenever insets change: rotation, a fold, or a window resize. Transient bars don't count as a change.
- **The page** keeps back, the dock, sheets and pills inside that safe area, and draws the 3D picture under everything.

## 3. Camera
- **Fit:** the camera fits the whole window, not the space above the dock. Hiding or showing the dock never moves the picture.
- **Dock gradient:** while shown, the dock keeps its gradient (h70: rgba(4,6,11) 0 → .88 at 22 % → .96), so the bottom of the cloud stays readable under it.
- **Re-fit triggers:** only when the window size changes (rotation, split screen), or when Visual settings opens or closes as a side sheet on expanded screens (h86). The re-fit takes 300 ms, or is instant with Reduce motion.

## 4. Controls auto-hide
**The controls** are:
- the back button (44 dp, top-left inside the safe area, a 55 % dark disc with ‹);
- the h70 dock;
- the Live Seam pull-down handle, when entered from the seam.

**Hiding:** 3 s after the last touch while a set is playing, the controls fade out over 400 ms. With Reduce motion they go at once.

**The controls stay shown in any of these cases:**
- while a finger is down;
- while Visual settings or any sheet or menu is open;
- during the first-time gesture helper;
- when paused, between sets, or showing "Waiting for flowtime" or "No visual";
- whenever TalkBack or Switch Access is on;
- for 3 s after any change of set.

**Bringing them back:**
- a single tap anywhere (wait 250 ms so a double tap can still recentre);
- any key or D-pad press;
- a swipe up from the bottom edge.

Drags, pinches, two-finger pans and the 8 s glide-back **don't** bring them back.

**Page and app talk to each other:** the page calls `Brocast.chrome(visible)` whenever the controls show or hide, so the app can hide and show the native back button and seam handle in step. When TalkBack is on, the app calls `setAutoHide(false)`.

## 5. Warnings while hidden
- **Shape:** a pill at the top centre, inside the safe area. It's 82 % dark, with a 1 dp border in the warning colour and a dot.
- **Timing:** it shows for 4 s, one at a time, and doesn't bring the controls back.
- **Which warnings:**

  | Warning | Colour |
  |---|---|
  | "You're N ms out · resyncing" (over 5 ms) | amber |
  | "Clock lost · holding" | amber |
  | "Set ends in 1 min" | neutral |
  | "Downloads stalled" | amber |

## 6. Screen on
- Keep the screen on (`FLAG_KEEP_SCREEN_ON`) while the visualiser is in front and a set is playing.
- Clear it after 2 min paused, and when leaving.

## 7. Sizes
- **Phone portrait and tablet portrait:** the stacked dock, with gutters of 16 and 24 dp.
- **Phone landscape and tablet landscape:** the one-row dock (h86).
- In every size, the hidden state is the picture alone, edge to edge, including the cutout side.

## 8. Acceptance (BL-165, as in the backlog)
Run on the Pixel and an emulated tablet, in portrait and landscape. It passes when:
- The canvas fills the screen with no bars and no letterboxing.
- The dock hides after 3 s and returns on a tap.
- A double tap still recentres.
- Warnings appear while hidden.
- The bars come back on leaving.
- The frame rate stays at or above the BL-061 baseline.
