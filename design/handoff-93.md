# Hand-off 93: Internet time (BL-125, 26 Dec)

Request: DESKTOP-QUEUE.md item 2 (user, 6 Dec): places as the main unit, more places, plain reasons, same-place rows, a way to ask again.

**Boards** (design canvas, y 32700): Internet time · try it (playable), the screens.
**Export:** design/screens/h93-internet-time.png.
**Replaces:** the servers tile on Time signals and `ui/NtpServersScreen.kt`. Build: BL-207, after BL-208.

## 1. One change to the request
"Pick a fresh set" is not on the tile. Since 7 Dec every place is asked every round, so there is no set to redraw: `NtpSurvey.reroll()` no longer changes what a round asks. The tile has **Ask again** instead, which does something you can see. "Pick 12 for me" lives in Choose, where a set exists.

The page also says "Each round asks about 12 of them". That is out of date; the new copy replaces it.

## 2. The tile (Time signals)
- **Label** "Internet time", 14.5, T3.
- **Headline,** 34, −.04em: "36 places agree". **Under it,** 14.5: "to within ±6 ms, 2 min ago" (this source's current ±, and the time since the round).
- **The dial,** 300 dp (up to 380 on tablets):
  - Your phone is in the middle.
  - Direction = the bearing to the place. Distance = its round trip: `r = R × √(ms / 250)`. Rings at 25, 100 and 250 ms.
  - Dot radius 2.7 dp, + 0.55 for each extra server there. Nudge touching dots apart, 2.4 dp between them.

| What happened | Mark | Words |
|---|---|---|
| Kept | filled, accent | used |
| Rejected by IQR | ring, T3 | a little off the rest |
| Rejected by intersection | ×, amber | disagreed, left out |
| Over the 250 ms cap | ring, on the rim | too slow, left out |
| Silent | tick outside the rim | no answer |

- **One place at a time.** Touch a dot or slide across: nearest dot wins, a line runs to it, and one row under the dial shows city (20), operator and words (13.5), round trip (mono 17). At rest it shows the quickest place.
- **Ask again** (accent) and **All places** (T1), 16.

**Where is "here"?** Use the last satellite fix if the phone has one in memory. If not, use the middle of the three quickest places, weighted by 1/ms². Never ask for Location for this, never store or log it.

## 3. Asking
- `NtpClient.roundNow()`. The headline counts up: "33 answers", then "asking all 54 places".
- When the round is in, replay it: a ring grows from the phone and each place lights up as the ring reaches its round trip. 250 ms of answers in 1.7 s, `ms = 250 × (t / 1.7)^1.35`. Then the marks change to what happened.
- NIST and NICT are asked at most every 256 s. Inside that time their dots stay as they were.
- Button off while asking and for 10 s after.
- Reduce motion: no ring, the marks just change.

## 4. All places
Page title "Internet time", 44. Three words under it, as in the visuals menu: **Places · Choose · Add**.

**Places.** "All of them are asked, every time. The ones that agree set the clock."
- Groups in this order: used, a little off the rest, disagreed, too slow, no answer. The count at 44 (accent for used, amber for disagreed, T1 for the rest), the words at 17. Empty groups aren't shown. Quickest first.
- Row, 52 dp: city 17, operator 13, round trip in mono 14.5. "METAS · 4 servers" when there is more than one.
- Tap a row to open it: each server's name, **counted** or **spare**, its round trip. The quickest answer of a place is the one counted.

**Choose.** "Every place" at 44, or "12 places" with "Only these are asked."
- **Pick 12 for me:** evenly spread over the places that answered, in order of round trip. **Use every place** goes back to Auto; the ticks are kept.
- Regions at 22 with "8 of 35". Tap to open and tick places.
- Under four: "Four or more is safer: one wrong clock can't win." in amber. It still works.

**Add.** One line at 26 with an underline, "Check and add".
- "It answered in 24 ms and keeps good time." / "That isn't a server name. Try one like time.example.org." / "No answer from it." / "It answered, but it isn't a primary time server."
- Added servers below, each with Remove. They show in Places under "Added by you" as the operator.

## 5. When it goes wrong
| State | Headline | Line |
|---|---|---|
| 1 to 3 usable | Only 3 agree | Too few to be sure. It asks again in five minutes. |
| Nothing answered, no network | No answer | No internet. Your clock runs on by itself, ±31 ms by now. |
| Network, but nothing answered | No answer | This network may be blocking time servers. |
| Before the first round | Asking | asking all 54 places |

## 6. Small things
- Home › Time sources › Internet: "36 places" instead of "6 servers".
- Spellings for the list: Borås, Malmö, Luleå, São Paulo, Valparaíso. The asset has them without accents.
- **TalkBack:** the dial is one control. Swipe up or down steps from nearest to farthest: "Paris, Paris Observatory, used, 28 milliseconds".
- Contrast: every mark differs in shape as well as colour.

## 7. What the engine needs to give (BL-208)
`NtpClient.lastSnapshot` has only the places that reached the round. The page also needs, per host asked: silent, over the round-trip cap, or beaten by a quicker server at the same place (spare). Plus the round's end time and how many hosts were asked. No extra packets.

**Sample data:** the places are the app's list; the times and results on the boards are made up, seen from Milan and Denver.
