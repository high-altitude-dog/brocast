# Hand-off 79: User-run diagnostic test with a conditions questionnaire (6 Dec)

From feedback.md, "User-run diagnostic test with conditions questionnaire" (5 Dec), and docs/ux-datapoints-plan.md.
User decisions, 5 Dec:
- Screen and permission logging only while a test runs.
- 20 MB cap.
- Share-sheet zip.
- The first two tests are cold_listen and clock_trust.

**Boards:** Run a test · choose and check, and Run a test · running, questions, result (canvas y 10000 from x 44600).

**Exports:** `design/screens/test-choose.png`, `design/screens/test-run.png`.

## 1. Entry
- **Where:** the test bench (hold the station name) and Settings › Test features › **Run a test**. Only shown with Test features on.
- **Screen:** title "Run a test", with "Saved (N)" on the right. Under it:

  > "A short test you start when you like. It records what the phone did, asks a few questions about where you were, and saves both so the results can be read later. Nothing leaves the phone unless you share it."
- **One card per test type:**
  - Name, then the length in mono (`up to 5 min`).
  - One sentence on what it measures.
  - Chips for what it needs.
  - The last result: `Last run yesterday 23:46 · PASS · 4/5`.
  - The selected card gets an accent outline.
  - Types not built yet are greyed and say `coming` (Mesh and peers, Sync by ear), so new types slot in.
- **The two test types:**

| Type | What it measures | Chips |
|---|---|---|
| **Clock trust** | How long until Brocast trusts its clock, and from what source. Stops early once settled. | Satellites on · Sky view helps · Silent |
| **First listen** | From opening the app to the first sound: buffer, gaps, data used. Plays music, so you press Go first. | Sound · Wi-Fi or mobile data |

## 2. Pre-flight
- Rows are only those the chosen test needs, taken from the plan's list.
- Each row has a dot, a label and a detail line:
  - **Green:** fine.
  - **Red:** blocks Start. The row has one accent Fix button ("Turn on", "Allow") that goes straight to the right screen; the list re-checks on return.
  - **Amber:** noted but doesn't block.
- **Header:** `BEFORE YOU START` · `2 to fix` (red).
- **Start test:** greyed while any row is red. Under it: "Fix the red rows first · Start anyway (marked 'may be void')".
- **Start anyway** writes `preflight_override`, and the result is then "may be void".
- **When all rows are green:** the button reads `Start test · up to 5 min`, with the note "Keep the app open. You can lock the screen."
- **First listen** checks only sound, volume and network. It does not fix the things it measures.

## 3. Running
- **Ring:** 132 dp, showing elapsed time against the limit (`1:21` / `of 5:00`).
- **Headline:** mono label `CLOCK TRUST · RUNNING`, then the live line at 17 sp ("Waiting for a trusted clock…"), then one detail line (satellites seen and used, NTP ±).
- **Step list:** ✓ done (green), ● now (accent), ○ to do. Each step has its time or value on the right.
- **Clock trust steps:**
  1. Internet time answered
  2. First satellite fix
  3. Clock error under 5 ms
  4. Settled for 30 s

  The test ends when the last step is done.
- Stop is a ghost button.
- **Locked screen:** a notification reads "Clock trust test · 1:21".
- **Tests with sound:** a `Go` step, then a 10 s countdown ring with "Music starts at 0. Volume is at 40 %…". Stop cancels, and sound stops the moment the test ends.

## 4. Conditions questionnaire
- **Header:** `WHERE WERE YOU?` · Skip all. Then: "Each one is optional. One tap each; they're saved with the test."
- **Single-choice chip rows:**
  - **Where:** Outdoors / By a window / Indoors / In a vehicle / Shielded room
  - **Sky view:** Clear / Partly / Blocked
  - **Network:** Wi-Fi / Mobile data / None
  - **Phone was:** In hand / On a table / In a pocket / In a bag
  - **Power:** Plugged in / On battery
  - **Listening on:** Phone speaker / Headphones / External speaker
- Network, Power and Listening on are **pre-selected** from what the phone knows. The person only confirms or changes them.
- **How did that feel?** Five 44 dp number buttons (1–5), then tag chips: gap, stutter, late start, confusing, drain, hot, great.
- **Anything unusual?** A one-line text field.
- **Save test** (accent).
- The questions also show on any saved test that has none.

## 5. Result card
- **Header:** `CLOCK TRUST · SAT 5 DEC 23:46` with the rating on the right.
- **Verdict chip and one line:**
  - **PASS** (green): the target was met. Clock trust: trusted under 5 min. First listen: first sound under 15 s with no gaps.
  - **FAIL** (red): not met, with the reason.
  - **VOID** (amber): started anyway, stopped by you, or the app was killed.
- **Figures:** a 2×2 grid, mono 17. Clock trust shows: time to trusted, source, settled error, NTP minus GPS.
- **Conditions:** one line, e.g. "By a window · partly blocked sky · Wi-Fi · on a table · late start".
- **Buttons:** Share, Event log.
- **Folder line:** the folder it's saved in, at 10.5 sp.

## 6. Saved tests
- One row per test: type, date (mono), verdict chip, rating.
- A VOID row gets its reason underneath, in amber.
- Swipe a row left to delete it. "Share all" in the header.
- **Footer:** "14 MB of 20 MB. When full, the oldest test is removed. Swipe a row left to delete it. Nothing is uploaded."
- **What each test saves:** one folder holding
  - the CSVs for that window
  - `session.json` (type, verdict, figures, answers, rating, tags, note, phone model, Android and app version, settings in force, pre-flight result)
  - `summary.txt` (the result card as text)
- **Share:** a zip through the share sheet.
