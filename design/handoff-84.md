# Hand-off 84: Home redesign (6 Dec)

From the user, 6 Dec 04:55:
- More satellite data while non-satellite time sources are in use.
- Easier entry to Satellites.
- Local time more prominent than Greenwich.
- Not two identical artist flags.
- More features on the first screen before scrolling.

**Boards:** Home · redesign, and Home · time and sky card (canvas x 47400, y 10000).

**Exports:** `design/screens/home-redesign.png`, `design/screens/home-time-sky.png`.

## Above the fold (390×844), top to bottom
1. **Top bar:** unchanged. Five icon buttons, plus Find.
2. **Station line, one row:**
   - Left: the nym in caps (T2, letter-spaced), then "· 2 listening" (T3), ellipsised.
   - Right: the source chip (`FROM LISTENERS` cyan / `FROM STATION` accent).
   - "0 connected · station away since 15:00" moves to the Mesh card news line (h81).
3. **Now playing, compact card:**
   - Photo 84 dp with **no flag on it**.
   - Track title 17 bold.
   - **One 4:3 flag, 22 dp, beside the artist name**, then the artist at 13.5.
   - `GERMANY · 1 h 52 m SET` in caps, 10.5 sp.
   - One chip row: `◎ STEREO` · `▮ KEPT` · `☰ 25 of 25 ›` (Set list). The separate Set list row goes.
4. **Time and sky card** (replaces the round GMT dial; see below).
5. **Enter the set dock** (h80).
6. **Glance row:** three small tiles: MESH (`2 peers` · rate and source), AHEAD (`2:58` · gaps · kept), REACT (`🔥 21` · last minute).
   - Each has a › and opens its card or sheet.
   - On screens under 760 dp tall, this row is the first to drop below the fold.
7. **Last event row:** 40 dp.

Below the fold, in this order: React tile with Chat (h77), Mesh card (h81), Sync detail, Ahead.

## Time and sky card
- **Left column:**
  - `LOCAL TIME · GMT−7` (the city name instead, if the phone has one).
  - Local time in **mono 34**, with the seconds in T2. This is the phone's time zone, corrected by flowtime.
  - `07:23:02 GMT · 6 Dec` in mono 12, T3.
  - The **source chip**: NTP grey, GPS accent, HOLD amber, PEER cyan, with ±. Tapping it opens Time signals.
  - "you'd hear it within ±N ms" at 11.5. This is the Sync card's headline, moved here.
- **Right column, the sky half:** 132 dp, with a divider on its left. **Tapping anywhere on it opens Satellites.**
  - **State word** at 9.5 with letter-spacing, and a › on the right:

    | State | Colour |
    |---|---|
    | STANDBY | cyan |
    | IN CHARGE | accent |
    | SEARCHING | cyan |
    | TAKING OVER | cyan |
    | OFF | T3 |
  - **Polar sky, 112 dp:**
    - Horizon ring, 45° ring, crosshair, N/E/S/W.
    - Satellites at their azimuth and elevation, sized by signal strength (C/N0), coloured by constellation (the Satellites screen's colours).
    - Satellites in use are filled with a ring around them; those seen but not used are outlines.
    - Updates at 1 Hz from GnssStatus.
  - **Two lines under the sky:**

    | State | Line 1 | Line 2 |
    |---|---|---|
    | Standby | 4 of 9 in use · 3D fix | would give ±0.9 ms |
    | In charge | 4 of 9 in use · 3D fix | NTP agrees, 0.4 ms apart |
    | Searching | 3 seen, none strong enough | a window or outdoors helps (amber) |
    | Taking over (HOLD in charge) | 2 of 7 in use · 2D fix | in charge in about 20 s |
    | Off | Privacy mode keeps them off | Turn on › (accent) |

    "Turn on ›" opens Satellites with its switch highlighted. It doesn't change Privacy mode itself.
  - **Searching:** a slow dashed scan ring. Reduce motion stops it.
- **TalkBack:** "Local time 00:23:02. Internet time in charge, plus or minus 48.6 milliseconds. Satellites on standby, 4 of 9 in use. Opens Satellites."

## Removed
- The round Teddington–Greenwich dial with GMT as the hero.
- The flag on the photo.
- The separate Set list row.
- The STOPPED pill and play row (now the dock).
- The Sync card above the fold (its headline is now in the time card).
