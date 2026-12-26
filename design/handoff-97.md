# Hand-off 97: One thing at a time (BL-213, 26 Dec)

Twelve messages and pages the app needed and no hand-off had drawn, and answers to the as-built notes of 26 Dec.

**Board** (design canvas, y 38000): One thing at a time.
**Export:** design/screens/h97-one-thing-at-a-time.png.
Build: BL-215.

# Part 1: two shapes for every message

Use these for anything new, without waiting for a hand-off.

**The same three parts, in this order:**
1. **What it's about,** small.
2. **What happened,** large, in at most six words. A person should be able to stop reading here.
3. **What it means for you,** one to three short sentences. First what still works.

Then one thing to do, and at most one way out.

| | Card | Page |
|---|---|---|
| For | something to know while the music plays | something that has to be settled before you go on |
| About | 14, T2 | 15, T2 |
| Happened | 27, −.03em | 48, −.045em, two lines (44 if it doesn't fit, 60 for a name) |
| Means | 14, T2 | 15, T2, at most 300 dp wide |
| Buttons | pills, 44 dp | full width, 54 dp, at the bottom |
| Place | Home's one slot, or the top of the page it's about | words in the middle of the space above the buttons |

**Card border:** grey = nothing has stopped. Accent = good news. Amber = something is not working and you can fix it. Never red.

**Don't:** put a sheet over playing music, use two filled buttons, name a part of the system, or say "error".

# Part 2: the twelve

| # | Where | About | Happened | Means | Buttons |
|---|---|---|---|---|---|
| 1 | Home, grey | This phone is nearly full | No room for more music | What's here plays on. The rest plays from the network and isn't kept. When there's space again, it carries on by itself. | See what's kept · Not now |
| 2 | Home, grey | This station needs more room | 24 GB of music | 31 sets don't fit in what you've allowed, so they play from the network. | **Allow 26 GB** · Keep 10 GB |
| 3 | Home, amber | Version 0.6 has a fault | Get version 0.7 | Reactions can close the app, so they're off until you update. The music plays on. | **Get version 0.7** · Not now |
| 4 | Your station, amber | Nobody can reach this phone | It's on mobile data | Your sets stay here until it's on Wi-Fi. Listeners who have them play on. | Open Wi-Fi |
| 5 | Your station, grey | You're listening to Sand Coconut Crane | Yours is off from here | It's on air from this phone only while you listen to it. People who have the music play on. | Go to my station |
| 6 | Page | Your station is ready | Waiting for the exact time | It starts at an exact second, so this phone has to know the time first. Go near a window, or join Wi-Fi. | It goes out by itself. · Stop publishing |
| 7 | Page | At 14:20, with 9 sets | Another phone published first | So nothing of theirs is lost, yours didn't go out over it. Add your 3 sets to that order, look it through, and publish. | **Add my 3 sets** · Not now |
| 8 | Page | Tidewater Radio | Your station's key is gone | This phone can't open it any more. Your 24 words bring the station back. Without them it can't be changed any more, but listeners keep what they have. | **Type the 24 words** · I don't have them |
| 9 | Settings › Your name | | Amber / Fig / Heron (60) | This is how other listeners see you. It comes from a key on this phone, so nobody else can use it. | three rows, below |
| 10 | Page | | Type your 24 words (44) | In order, with spaces. The first four letters of each are enough. | Use these words |
| 11 | Page | Welcome back | Teal / Plum / Otter (60) | This phone has your name again. Use it on one phone at a time. | **Done** |
| 12 | Page | | Cover the lens (44) | With a finger. One dark picture is full of noise nobody can guess. It's used once and never kept. | Not dark enough yet · Skip this |

**More on each**
- **1:** See what's kept opens Kept. Not now: until the phone has had space and filled again.
- **2:** the line is what's allowed against the station's whole size. **Keep 10 GB is an answer:** don't ask again for this station unless it grows by half.
- **3:** a card, not a sheet. It goes before every other card. Not now: a day, not until the next start. No version out yet: "A new version is on its way", no filled button. A newer version without a fault: no card.
- **Version row:** last on the Settings page, for everyone: "Brocast 0.6", with "The newest version", "Version 0.7 is out" or "No news of versions for a while". Not under Developer.
- **4:** name the one cause. Privacy mode: "Privacy mode is on", "Your sets stay here while it's on.", **Turn it off** (opens the setting). Neither: "It isn't on any network".
- **5:** the dot by the station's name is a ring and the line says "Not on air from this phone".
- **6:** no button for the thing itself. When the time comes, the page goes on to On air.
- **7:** if you know which co-host: "Teal Plum Otter published first".
- **8:** "I don't have them" goes to a page: "Start again with a new station. People have to scan its new code." with **Start a new station** and Back.
- **9 rows:** Write down the 24 words ("not yet" amber, or "done"), Use my 24 words, Make a new name (hand-off 35's warning first).
- **9, no name yet:** "No name yet" at 60. "You get one when you first listen to a station." with **Make it now**.
- **10:** check each word when the space is typed. No two words in our list differ by one letter, so one letter wrong has one answer: "Word 7: did you mean copper?" and a tap puts it right. The count is the good words. Station words: "These are a station's words." with **Restore the station**. The button fills at 24.
- **10, if this phone has a name that isn't written down:** above the button, amber: "Amber Fig Heron goes for good. You haven't written down its words."
- **12:** the ring fills as the picture darkens, and at full it takes the picture by itself. The camera's picture is shown in the ring, small, so people see what it sees.

# Part 3: answers to your notes of 26 Dec

**All as-built differences are fine** except where this list says otherwise. Many are better than the design.

| Note | Answer |
|---|---|
| **h72** Play all day has no switch | Right, a line of text. |
| **h72** WAV, FLAC, M4A | Yes please, if the converter takes them: people's own recordings are often WAV. New row BL-216, so the user can rank it. Until then: "This kind of file doesn't work here yet. Save it as MP3 and add it again." |
| **h24** Shuffle is Another | Good. |
| **h73 §6** Home without "seen from here" | Yes, that's all right. |
| **h73 §1** metres | All good. "count in 4" only where the bar isn't 4 is better. |
| **h91** sample data gone; what's left out | Leave it out for good. No made-up timeline on Buffer until there is real data for it. |
| **h91 §5** notifications card | If the phone test shows the player without that permission, drop the card and the question. |
| **h91 §5** a card gives way after 5 min | Good. |
| **h93** asking takes 18 s | Light each dot as its answer lands, then the ring as you have it. The wait then shows something real. |
| **h93** "Only 3 answers", "They don't agree" | Better than mine. |
| **h90** satellites refused, in amber | Good. In the tile of h96 they are drawn off centre. |
| **h90** Nearby has no sheet | It doesn't need one: it opens h96. |
| **h94** a moment loops 8 bars before to 8 after | Good. If a hand had moved the camera in the last 30 s, say so under it: "You had turned the picture, so it looked different." |
| **h79** green | No green. PASS is ✓ and the word in T1: a station can have a red colour, and a red PASS reads as a fault. Warnings amber ▲, FAIL red ✕. In tokens.json as `result`. |
| **h80** lane colours | In tokens.json as `setLane`. They are fixed, never the station colour. |
| **h20** lock screen | All good. |
| **h60** co-host QR (your 03:28 question) | Your way fits the design. The new phone scans, the owner's phone shows four digits, the new phone types them. Wrong: "Not that one. Two tries left." After three: "Scan again", with a new code. |
| **BL-045** kinds of peer on Swarm | Four words, not nine: **this Wi-Fi** (local, hairpin), **listeners** (listener, crowded, slow, relayed), **the station** (station, billed), **mobile data** (metered). One sentence on top: "Most of your music came from this Wi-Fi." |
| **BL-044** Buffer | Real figures only. Leave out holes, fill rate and radio time. |
| First-run helper, scan icon, hidden zero counts (6 Dec) | Confirmed. The helper goes when the Welcome screen of h91 is on for everyone. |
| "Repeating from HH:mm" (7 Dec) | Your words are right. Use them. |
