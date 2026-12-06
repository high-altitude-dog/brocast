# Hand-off 80: Home "Enter the set" as a dock in the visualiser style (6 Dec)

From to-desktop 2 Dec 23:06 (ASK): the Home bar (`ui/LiveSeam.kt`) should look like the h70 visualiser bottom dock.

**Board:** Home · Enter the set dock (canvas x 45500, y 10000).

**Export:** `design/screens/enter-the-set.png`.

## Layout: one panel of about 128 dp, replacing the Play row and the STOPPED pill
- **Panel:** gradient #161B22 to #0E1217, 1 px line, radius 18, padding 10/14/12.
- **1. Header, 22 dp:**
  - Left, mono 10.5 with letter-spacing:
    - Silent: `LIVE · BAR 165 · 4/4 · 124 BPM` (T2).
    - Playing: `NOW · BARS 166–167 · 4/4 · 124 BPM` (accent), the same wording as the h70 dock.
  - Right: the sync chip (`±48.6 ms`), mono in a 1 px box. It turns amber with the reason when that reason blocks entering (`clock ±210 ms`, `DOWNLOADING 62 %`).
- **2. Roll:**
  - Full width: 4 lanes × 9 dp (KICK, BASS, MELODIC, VOCALS), folded from the visualiser's 7.
  - 32 bars, with lines every 4 bars and stronger lines every 16. Labels sit in a 56 dp column in the lane colour.
  - Played cells 35 %, coming cells 95 %.
  - White playhead while playing; dashed grey while silent, with the whole roll dimmed.
  - **Ready:** an accent mark with a small triangle marks the bar where this phone would come in.
- **3. Caption:**
  - Play/Stop button, 52 dp, on the left.
  - Middle: title 16 bold, then one detail line at 11.5. Both are ellipsised.
  - Right: time in set (mono 15), then set length or bar (mono 10.5).

## States

| State | Title | Detail line | Notes |
|---|---|---|---|
| Ready | Enter the set | comes in on bar 166 · in 1.4 s | |
| Entering | Coming in on the bar… | 0.6 s · fading in over 1 bar | Stop icon with a countdown ring to the bar; tap again to cancel. Sound fades in over one bar. |
| Playing | set title | TRACK 03 · <title> · DROP | The track part only when the set has a track list. Right side shows BAR 166.3. |
| Waiting for the clock | Waiting for the clock | you'd be ±210 ms out | Grey button with a spinner. |
| Downloading | Getting the next minute | 3 listeners · about 4 s | Grey button with a spinner. |
| No layers file | | | The roll becomes a 32-bar loudness strip; the played part is in accent, the label `LOUD`. |

## Taps
- Tapping the caption, not the button, opens the visualiser.
- The button only plays or stops.
