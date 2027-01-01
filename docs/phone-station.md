# A station run from a phone (BL-025)

Written 26 Dec 2026. **Run from start to finish on 27 Dec** (Moto as the station, Pixel as the listener, a private test network, silent files): five sets of four kinds, photos, name, 24 words, published, found by name, all sets and photos on the other phone within a minute, a change published and there in about a second, taken off the phone. Design: hand-offs 59, 60 and 72. Engine: `pears/engine/publisher.js`, `schedule.js`, `oggread.js`, `words.js`, `station-record.js`. App: `OwnStation.kt` (state and publishing), `SetMaker.kt` and `Resample.kt` (files to Opus), `SealedSecret.kt`, `OwnStationPlan.kt`, `ui/OwnStationScreen.kt`.

## How it works

- **The phone stays a listener.** Others connect to the phone's own key, and it holds and shares the sets as any listener does. The station's key only signs the record and the listing, so it's never on the network.
- **Sets.** The app hands over an Ogg Opus file with 20 ms packets. The engine reads it once to check it, puts it on the mesh in 4 s blocks, and writes the file every phone will build into the music folder. A set's id comes from its sound, so the same file added twice is found out.
- **Running order.** The upload page's rules (hand-off 41): at the next set boundary at least 10 minutes away, or at a set time; a queued order is replaced until 10 minutes before it starts.
- **On air** while the app is open and tuned to that station. If the phone goes away, phones that have the music play on, and new ones get it from them.

## No forks, by design

Hand-off 60 asked for care because two phones writing to one set list break it for good. Here that can't happen: **each phone writes a set list of its own**, and the signed record says which one counts. The newest record wins everywhere, and if two phones publish at the same moment every phone picks the same one.

What's left is one person's order replacing another's unseen. So:

| Situation | What happens |
|---|---|
| Another phone published since this draft was made | `BEHIND`: nothing goes out. `rebase` puts the draft on top of that edition, for review |
| A co-host publishes while this phone is on air | This phone stands down, and goes on holding the sets |
| This phone was offline meanwhile | It signs nothing until it has asked the mesh |
| Nobody can be reached | `OFFLINE`: nothing goes out, the draft stays |

Listening phones now follow a station to another set list without a restart (`followCatalog` in `host/worklet.js`). That answers open question 2 of `mesh-gossip-design.md` §13, and also helps when the station moves to a new computer.

## The 24 words

256 bits and an 8-bit BLAKE2b checksum, from our own list of 2,048 everyday words (`recovery-words.json`): decided 7 Nov. The first four letters are enough, no two words differ by one letter, and none is spelt differently in British and American English. **The list must never change once anyone has written words down.** Look through it before the first release.

## In the app

Find a station › **Start a station**, shown only with Test features on, as is Share › Brocast from other apps.

- **Files.** MP3, M4A, FLAC, WAV and Opus, whatever Android can read. An hour of MP3 takes about 4.5 minutes on the Moto with nothing playing; while music plays it goes no faster than one and a half times the music. Opus of up to 160 kbps goes in as it is, if its packets fit; anything else is made into 160 kbps Opus with Android's own encoder, at low priority. It waits below 20% battery (unless charging) and when space runs out. It runs while the app does: there is no background service for it.
- **Space.** Each set is kept twice, as the mesh's blocks and as the file this phone plays (about 144 MB an hour), and once more while it's made.
- **The secret** is encrypted with a key in the phone's Keystore, and is in no backup. If the Keystore loses it, only the 24 words bring the station back. The words screens can't be captured in screenshots.
- **Before the first publish** a page asks whether it's theirs to share (R14, 27 Dec; `OwnStationPlan.TERMS`), once on each phone.
- **Publishing** needs the 24 words checked, and waits for three things: every set, exact time (a phone with a wrong clock must not say when an order starts) and the mesh. The phone then tunes in to the station.

## For the app: the engine's commands

Command `mine` (15), `{ op, … }`; errors carry a code. Event `mine` (112) is the status, whenever something changes.

| op | Gives or does |
|---|---|
| `new` `{ sources }`, `words` `{ secret }`, `secret` `{ words }` | A new secret (`docs/keys.md`), its 24 words, and back. No engine start needed |
| `open` `{ secret }` | Opens the station; or `mine: { secret }` in `start`, so it's back on air at once |
| `about` `{ about: { name, line, tags, color, firefly, country, listed, news } }` | Goes out with the next edition. `firefly`: four `"#RRGGBB"`, one for each beat, beat one first, which the library list has as `firefly`; `[]` takes them back; null leaves them as they are |
| `add` `{ file, title, artist, color }`, `edit`, `remove` `{ no }`, `order` `{ ids }` | The draft. The app may delete the file once the set is `ready` or `failed` |
| `publish` `{ atMs, message }` | `{ edition, onAirMs, seq }`, or `NOT_TUNED`, `NAME`, `NOT_READY`, `OFFLINE`, `BEHIND`, `FETCHING`, `SOON`, `LOCKED` |
| `rebase`, `off` `{ minutes }`, `on`, `status`, `close` | |

A set that can't be used says why: `NOT_OPUS`, `CUT_SHORT`, `FRAMES` (not 20 ms), `CHANNELS`, `LONG`, `SPACE`, `DUPLICATE`, `READ`. The engine never stores the secret; the app must keep it encrypted.

## Not built

- From hand-off 72: trimming silence, countries, changing or removing artwork, and the news button. Photos go to the listeners since 27 Dec: one for each set and one for the station, in the three crops of `engine/photos.js`, with a ring to say what stays in view (`ui/OwnPictures.kt`; a face is found by itself). Beats are found by each phone, as now.
- An editor for a running order that has a co-host's sets in it: this phone's new sets go last.
- Artist photos and countries, visuals, beat reports and Blossom for a phone's station.
- Staying on air while the owner listens to another station.

## Tests, not run yet

- `simtest`: names, colours, order, the word check, and the sample-rate converter (files in its header).
- `node tools/engine-test.js`, section 12: files, running order, words, publishing with two phones and an unreachable DHT. No network.
- `node tools/own-station-test.js`: four phones on a local testnet, silent, about 1 min, stops itself after 180 s.
- On phones: `docs/work-queue.md`, 0-ownstation.

## Since 27 Dec

- **The station's own name** goes out in its set list (`library.name`), and its listeners' phones show it (`StationNames`). A station that says none goes by the name its key gives it.
- **An event** (was the poster, BL-253): a place and a time for a station, kept in `events.txt` in the app's own folder, then pictures to post. `EventPlan.kt` and `PostPlan.kt` (rules) and `PosterPlan.kt` (what the picture says) are tested in simtest; `EventStore.kt` keeps the events, `ui/EventPages.kt` is the pages, `ui/Poster.kt` draws.
  - The picture is a post or a story: over one of the station's pictures, with rings, or in the station's colour. For a station you only listen to, rings and colour only: its photos aren't yours to post. The code on it has no relay in it.
  - An event can have a photo of its own, for any station: it's then the first of the pictures. A copy without place, time or camera is kept in `event-photos/`, and goes with the event.
  - The place and the photo stay on the phone, are never logged, and go only where the user posts them. Times read in the event's own time zone.
  - Brocast hands the picture to Instagram, TikTok, Facebook or Reddit with Android's plain sharing: no account, no app id, no network. It can't see whether it was posted. Meetup, Nomads.com and Facebook events have a page to copy from.
  - **The sharing tile** (`ui/ShareTile.kt`) is what Post it opens, and a full-screen tile for Home: a strip for each app, dark until its post is out. Pull left for the next step, right for the one before, or at rest to leave that app out. How far each got is kept in `shares.txt` and goes with the event. Its pictures are its own (`ui/SharePicture.kt`), not the list's.
  - **Designs** (`DesignPlan.kt`, `ui/DesignPages.kt`): nine ready-made ones and the listener's own, kept for every event; posts, stories, posters and stickers each have their own pick. An app can be posted to again and again, and its strip says how often. Posters (A4, Letter, A3) and sheets of stickers go to Android's printing, as a PDF, or into the photos.
- **Before inviting people**, the page Post it, As a list, says whether another phone has every set. What else can keep a station on air: `docs/keeping-a-station-on-air.md`.
- **A private test network:** build with `-Pdht=host:port` and run a small DHT there. Such a build must not stay on a phone. After it, a phone passes the test station's listing on for up to 48 hours: take the station off the phone first, so that it says "off".
- **Off for good:** a station that's off with no time to come back isn't in the list of stations.

## A co-host

Settings › Your station › **Add a co-host** (question 20, 27 December 2026). Desktop's hand-off 60 had the station's key inside the code, locked with four digits. A photograph of that could be cracked in minutes, so it works differently now:

1. The phone that has the station shows a code. In it: which phone to connect to, a word that is good once, and whose station it is. No key.
2. The other phone scans it, in Brocast or with its own camera, and connects straight to the first. Only then does the first phone show four digits, with the three-word name of the phone that scanned.
3. The digits are typed on the other phone and checked on the first. Right: the key crosses, encrypted between the two phones, with the station's name, line, tags, colour and Firefly colours. Three wrong tries, or 2 minutes, and the code is dead.

So somebody with a photograph of the code has 3 chances in 10,000, once, and the giver sees a name that isn't their friend's.

**What it can't prevent:** a friend who scans a stranger's code instead of yours and types the digits you read out to them. Both screens show the friend's three words, to compare.

A co-host has the whole station and can pass it on. It can't be taken back. They need to write down the 24 words before they publish. If their phone has no station to listen to yet, it tunes in to this one.

Code: `pears/engine/handover.js` (both sides), `Handover.kt`, `CoHostPlan.kt` (the words), `ui/CoHostPages.kt` (the same pages in every look). Tests: `pears/tools/handover-test.js`, `testCoHost` in simtest. **Not tried on phones yet.**
