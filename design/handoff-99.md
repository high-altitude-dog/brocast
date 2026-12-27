# Hand-off 99: One look (the rules, the parts, the switch)

26 Dec 2026 · Design: Desktop · Backlog: BL-235 (design), BL-236 to BL-242 (build)

The user, 26 Dec 14:41, on h92 to h98: "the improved design is nice; simple and clear and much easier for the user to read and understand while also maintining technical detail. Apply this to the rest of the project … We can revert anything I don't like later."

So every screen is redrawn in that style. This file has the rules and parts. The screens follow:

| Hand-off | Screens |
|---|---|
| h100 | Home and listening |
| h101 | Time |
| h102 | People and the network |
| h103 | Sound; you and your station |
| h104 | Settings, tests and tools; nothing to show; large screens |

**See it work:** open `design/new-look.html` in any browser. All 74 screens, clickable; on a phone it fills the screen. Every size, colour and word is in its HTML, so read a value there when this file doesn't say. Pictures: `screens/h99-one-look.png` and `screens/h100-…` to `h104-…`. The figures are examples; the code's own figures and conditions stay.

## 1. One switch, and nothing thrown away

- **Settings › New look.** Sub-line: "Off brings back the screens as they were". A stored setting, read at once, no restart.
- **Today's screens stay in the code, untouched.** Build the new ones beside them (`ui/look/`), choosing at the point where a screen opens. Delete nothing until the user says so.
- **On for the user as soon as Home (h100) is built.** A screen not built yet opens as it is today. That's fine for a while.
- **One commit per group** (h100, h101 …), so a single group can go back too.
- **Fix bugs in both** while both exist, if the bug is in the logic. A fault in an old layout only: skip it.

## 2. The rules

1. **One thing first.** Every screen opens on its answer: a word or a figure at 40 or more.
2. **Say it in words.** Sentences and lower case. No spaced capitals, no codes, no chips.
3. **Space instead of boxes.** Cards only for the clock, the time sources, a message, and what's on now (Set list).
4. **The figure stays, quietly.** Every technical number is kept, at the end of its line, monospaced. What it means is under its name.
5. **Draw what you measured.** The drawing uses the same data as the rows. Nothing on it is decoration.
6. **One filled button** on a screen, and at most quiet text beside it.
7. **The rest is one tap down.** Technical detail folds open in place, and stays open until you leave.
8. **Still by default.** Things move because time or music moves them, or a finger does.

**If an old screen shows something the new one misses, keep it:** put it in Technical detail and tell me. The aim is to lose nothing.

## 3. Tokens

`tokens.json` has a new block, `look`; the old keys stay for the old screens. dp and sp.

| Name | Size / weight | Use |
|---|---|---|
| figureXL | 76 to 96 / 400 | the one figure of a screen (countdown, beat, a percentage) |
| figure | 64 / 400 | the answer, as a figure. 52 to 56 when it's long |
| say | 48 / 500 | the answer, as a sentence |
| title | 44 / 500 | page title; 42 when long or on two lines |
| count | 44 / 400 + 17 | a count and its words on one baseline |
| head | 27 to 34 / 500 | a second headline, a message |
| name | 17 / 400 | names of things |
| text | 14.5 / 400, line 1.5 | sentences, T2 |
| what | 13 / 400, line 1.45 | what a line means, T3. The smallest size (lane names in the live strip: 10, as today) |
| mono | 14.5 (JetBrains Mono) | a figure at the end of a line; 13 inside a table |

From 24 up: letter spacing −0.045 em, line height 1.02. Large figures are Space Grotesk with tabular digits (`tnum`), so a running clock doesn't jitter.

**Colour:** the same set as today. New: `source.internet #B68CFF`, `source.nearby #F2D35B`, `source.hold #FFB547`, `source.satellites` = the station's colour. Amber means "not working, and you can fix it". Red is only for block and delete.

## 4. The parts

- **Page:** side 20. Back chevron in a row 52 high, title 8 above where that row ends, then one column. The column scrolls, the title with it is fixed; a foot (button) stays put, 24 from the bottom.
- **Row:** at least 52 high (58 with a face, 60 to 62 as a menu). Name left, `what` under it, figure right in mono (words: 14.5 Space Grotesk). A row that opens something has no chevron; the whole row is the target. No divider lines between rows.
- **Group:** 24 of space, then its name at 17 in T3. With a count: `count`.
- **Words** (tabs, choices of 2 to 4): 17, gap 14, a 7 dot before the one you're on, hung 15 to the left so the word lines up with the text. 46 high. Nothing slides.
- **Switch:** a row with a 14 dot at the end. Filled: on. Ring: off. The name is T1 when on, T2 when off. `Role.Switch`, state spoken "on"/"off".
- **Choice** (one of a few): the same dot, `Role.RadioButton`.
- **Slider:** name and value on one line; a 1.5 line, a 20 knob in T1, a target 32 high; low and high words under it. A 14 tick marks zero on a two-way slider. Arrow keys and TalkBack move one step.
- **Fold:** a row with a chevron (16) that turns. Opens in place in 160 ms.
- **Button:** 54 high, full width, at the foot; or 44 on a card. Filled: station colour with #0A0C0F text. Line: 1.5 in #3A434E. Text: no frame, 44 high target.
- **Card:** #12161B, radius 18, padding 18 × 20, no border. It stands 8 wider than the column on each side, so its text lines up with the text around it.
- **Bar:** 4 or 6 high, radius 2, no numbers on it.
- **Face:** a disc in the name's own colour with the animal's initial in #0A0C0F.
- **Message:** h97's card and page, unchanged.

**Was → is**

| Was | Is |
|---|---|
| SPACED CAPITALS over a card | a sentence at 14.5 |
| a bordered box round each group | 24 of space |
| chips (● SHARING, GOLD, S1) | a word at the end of the line, or in the sentence |
| a switch with a track | a 14 dot |
| segmented buttons | words with a dot |
| tiles in a grid | lines with a figure |
| "—", "n/a" | "none", "not yet", "off" |

## 5. For everyone

- **Large text:** at 1.3 and up a figure right of a name goes under it; `figure` and `say` stop growing at 1.3; words wrap to a second line. Nothing is cut with "…" except names of sets and stations.
- **TalkBack:** the answer is read first, as a heading, then the rows in order: "Internet, ±6.0 milliseconds, 20 servers in 9 countries". A drawing has one sentence that says what it shows.
- **Contrast:** T3 on the page is 6.4:1 and on a card 6.0:1, T2 12:1.
- **Motion:** a page comes in with a 160 ms fade. Reduce motion or No flashing: no fade, no hop, no clock flood.
- **Large screens:** h104 §5.

## 6. Your questions, answered

- **Play moves when the lanes appear (16:39).** In the new Home the play button is above the lanes, right under the title, and the lanes' 98 dp are always reserved. The 0.8 s guard can go with the new look.
- **A card pushes Stop away (16:58).** Cards now go below the player, always, playing or not.
- **Empty boxes in Arrange Home's drawer (18:45).** No pictures. Each is a name, one line saying what it shows, and "add".
- **Hold to stop, in red (locked.md).** Not red: stopping isn't an error. Fill it with T1 at 16 % and keep the 0.9 s.
- **The name colours (14:28).** Good as they are. None to change.
- **ui-spec line 2403 (GMT−7).** Changed: the city, as you built it.
- **"What leaves this phone" and "Brocast stopped by itself".** Both are drawn, in h104. Your words are kept exactly.
- **The live strip** isn't redesigned (user, 26 Dec 12:22). `LiveSeam.kt` stays as it is, drawn without a box, with lower-case lane names. The boards only show where it goes.

## 7. Build order

BL-236 switch, tokens, parts, Home and listening → BL-237 time → BL-238 people → BL-239 sound and station → BL-240 settings and the rest → BL-241 large screens and large text. BL-242 (web) can run at any time.

**Done when**, for each group: every screen in its hand-off opens with New look on; every figure the old screen shows can still be found; New look off gives the old screens back exactly; a screenshot of each at text size 1 and 1.3 on one phone has nothing cut or overlapping; TalkBack reads the answer first.
