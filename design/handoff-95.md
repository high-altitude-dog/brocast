# Hand-off 95: a station's new name (BL-205, 26 Dec)

Request: bus, 26 Dec 02:07: a station can move to a new key (docs/station-keys.md, BL-068). Its three words change and only an event-log line says so.

**Boards** (design canvas, y 34600): A new name · try it (playable), the screens.
**Export:** design/screens/h95-new-name.png.
Build: BL-206.

**The words.** Listeners never see "key", "moved" or "successor". What they notice is that the name changed, so that is what the app talks about.

## 1. While music plays
The card slot from h91, under the station line. It outranks every other card and doesn't count towards "two in the first session".

> Your station has a new name
> **Opal Banana Scallop** (27)
> It changes over when the music next stops. Nothing to do.
> [Change over now] with a short silence

- Shows from the first `onSuccessor` call while a session runs.
- **Change over now:** stop, `applyStation()`, play again. The dock says "Changing over", "back in a moment".
- No ✕. It goes when the change is done.
- **Why the button matters:** a radio station may never stop, so waiting could take days.

## 2. When it has changed
> Same station, new name
> Sand → Opal, Coconut → Banana, Crane → Scallop (25, old words #7D8894 at the left, new words T1 at 128 dp)
> The old one named it in advance, so you know it's the real one. The music and the time are the same.
> [Got it] [Its new code]

- The new words rise into place one at a time: 550 ms each, 260 ms apart. Reduce motion: they are just there.
- If the change happened while the app was away, this is the first thing on Home at the next open.
- Stays until Got it, or for 7 days. **Its new code** opens the share sheet from h69.
- "You know it's the real one" is only true for a phone that already had the next key. If the phone followed another way, drop that sentence.

## 3. For seven days
- Station line on Home: "was Sand Coconut Crane" under it, 13, T3.
- Listened before: the new entry takes the old one's place **and its last-listened time**, with "was Sand Coconut Crane" as its second line, for good.
- So keep `was` and `changedAt` with the station. Today `StationHistory.remove()` drops the old entry and with it the old name.

## 4. An old code
Someone scans a sticker from before the change, and the app finds the new station from it:

> You scanned an old code
> **Opal / Banana / Scallop** (52, three lines)
> Your code has its old name, Sand Coconut Crane.
> [Join] · Not this one

- Don't say it's safe or checked here. After a theft an old code can lead a new listener to the thief (docs/station-keys.md, the table).
- If the phone is already on that station: "You're already on this station", as now.

## 5. Gone quiet
Only when all of these are true: this phone was never told a next name, nothing has come from the station for 24 h (no record, no peer), and the phone was online for at least an hour of that.

> Sand Coconut Crane **has gone quiet**
> Nothing from it since yesterday, 14:10. You still have 6 hours of its music. If it has a new name, its new code brings you back.
> [Scan a code] · Not now

- Grey border, not accent: it isn't good news and it isn't urgent.
- The listener count is hidden. The dock says "from what you have".
- Not now: 7 days. Twice: never for this station. It goes by itself when the station is heard again.

## 6. Everywhere
- No notification and no sound for any of this.
- TalkBack: the card is a polite live region. "Sand Coconut Crane is now Opal Banana Scallop."
- Event log keeps its line, with both names.

**Question for main:** does the station's Keet chat follow the change? If not, the card in §2 needs a line about it.
