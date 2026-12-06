# Hand-off 76: Clock diagnosis tile, redesigned (5 Dec)

From the user, 5 Dec: "Improve the 'Clock Diagnosis' tile in the 'Time Signals' page." Replaces the 4×4 grid (main.log 2–3 Dec, work-queue test 21).

**Boards:** Clock diagnosis · tile, and Clock diagnosis · states (canvas y 7600 from x 44600).

**Exports in `design/screens/`:** `clock-diagnosis.png`, `clock-diagnosis-states.png`.

## Why
- The grid showed every pair twice (A−B and B−A) and left the reader to work out which clock was the odd one out.
- Now every clock is compared with one reference: the clock flowtime uses (NTP, GPS or HOLD).

## The tile, top to bottom
1. **Header:** `CLOCK DIAGNOSIS` on the left; `compared with NTP` (the reference) on the right. If nothing is in charge, it reads `nothing in charge yet`.
2. **Dials row:**
   - The shared SecondsClock, 50 dp, smooth per frame, in fixed order NTP · GPS · HOLD · TEL.
   - The clock in charge gets an accent ring and hand plus an `IN CHARGE` pill. This replaces the row/column highlight.
   - Status under each dial:
     - `live · N s`
     - `held N s` (amber)
     - `stale N s` (amber)
     - `auto (NITZ or NTP)` or `set by hand` (TEL only)
     - `—` when unavailable, with a dashed, empty dial.
3. **The line:**
   - One axis with 0 = the reference (accent line and label).
   - Log steps either side: a linear core of ±10 µs, then 100 µs, 1 ms, 10 ms, 100 ms, 1 s. Labelled −1 s, −1 ms, 0, +1 ms, +1 s, with `behind <ref>` and `ahead of <ref>` above the ends.
   - Each other clock is a dot with a faint bar for its ±. Past ±1 s it becomes an arrow at the edge.
   - Labels step up a lane when two dots are within 34 dp.
4. **Rows** (one per clock other than the reference):
   - Name, then clock minus reference in µs with comma grouping (decision 3 Dec), then a one-line note, then a verdict chip.
   - **agrees** (grey): the gap is inside both ± added together.
   - **drifting** (amber): within 10× of that.
   - **far off** (red): beyond 10×.
   - TEL always gets **phone clock** (grey). It has no ± and is never judged. If it's 1 s or more out *and* set by hand, it's **far off**, with the note "Brocast doesn't use it".
   - No reading: `—` with a **no reading** chip, and the note says why (`last answer 14 s ago; next try in 2 s`, `satellites off`).
5. **Footer:** "Tap a clock to flash it on its second" · `All pairs ›`.

## Behaviour
- Dials and dots move per frame. Numbers and verdicts refresh 4× a second, as now.
- A verdict must hold for 2 s before it changes.
- **Reference change** (for example NTP lost, so HOLD takes over): within ~250 ms the pill moves and the line re-centres on the new reference with a 300 ms ease.
- **No fit, or PEER in charge:** the line shows its scale only, with "Nothing to compare with until NTP or GPS answers"; the rows are hidden. With PEER it says "Borrowed from <nym>: compare on that phone".
- **Flash on the second:** unchanged (tap a dial; ~80 ms accent disc; off by default; forgotten on leave). With No flashing or Reduce motion, a 3.5 dp outline is used instead.
- **All pairs ›:** opens the old comparison as a triangle, each pair once (row − column), with the column of the clock in charge tinted. Close returns. It is for debugging.
- **TalkBack:** one summary, e.g. "Clock diagnosis. NTP in charge. GPS 183 microseconds behind, agrees. Hold 41 microseconds ahead, agrees. Phone clock 413 milliseconds ahead." Each dial keeps its "Flash on the second" action.
- **360 dp:** dial cells shrink to 72 dp, the dial stays 50 dp, and status wraps to 2 lines. Row notes wrap; numbers never truncate.
