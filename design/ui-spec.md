# UI spec (hand-off 68)

Field names come from Claude Code's "Fields that exist today" table in `feedback.md`, as of 1 Nov 2026. If one has been renamed since, use the new name.

**Status of each element:**

- **now:** the data exists today.
- **later:** the element needs data or a feature that's listed in `feedback.md` under "Not in the app yet". Lay out its space and show `—`.

**Rules for every screen:**

- **Units:** below 1 ms, show µs (ns below 1 µs); from 1 ms up, ms (the user's decision, 2 Nov): `±400 µs`, never `±0.4 ms`. Every duration uses adaptive units, like `Session.fmtNs` (ns, µs, ms), at three significant figures. Every live number is in JetBrains Mono.
- **Sync error** (the user agreed, 2 Nov): the figure shown to the listener is √(flowtime error² + output lag uncertainty²) plus the absolute held gap. Flowtime error is `errAt(boot)`; output lag uncertainty is the ± of the saved value in use (Calibration); the held gap is `NudgeControl.gapAt`, added in full because it is known, not uncertain. Example: √(0.4² + 2.8²) + 0.20 = ±3.0 ms. Every term must be the same kind of range (95% is the aim) before the budget may say `95%`; until confirmed it says no percentage. Every ± in a badge is this number.
- **Flowtime error and stream gap are separate.** Never add them together on screen, except in the badge figure above.
- **Times** come from flowtime, never the system clock. Show `--:--:--` before there is a time source. The main clock and the event log show UK time (`Europe/London`, GMT or BST), branded **Teddington · Greenwich**. Local time sits beneath, using only the phone's time-zone setting, never its clock. Hide it when its offset equals UK time's. CSV logs stay in UTC ns.
- **Tightening** (see Badge states) appears once the error estimate has improved by at least 20% for 10 s, and stays for 10 s (Claude Code's `tighteningFromNs` behaviour, 2 Nov). Smaller changes update quietly, with no animation. When both figures share a unit, the unit is written once (`±11.4 → ±8.20 ms`); otherwise both are written out (`±11.4 ms → ±400 µs`).
- **Track names** (title, artist, set or show) come from the stream, stamped by sample number. They switch when the new track's first sample reaches the ear (start + n / 48 kHz + D), never when the name arrives, so the name changes with the music. With no track name, show the set or show; with neither, show the station or event, with `Live` as the second line. Show the progress line only when the stream gives the track's start and length.
- **Parked** until the Pears proof of concept is validated (user, 2 Nov): **Privacy mode** (satellites off) also turns off sharing, and any social feature added later (the user's decision, 2 Nov). It never changes the listener's saved choices: they come back when satellites go back on. Nothing in Privacy mode asks the listener to turn satellites on.
- **Required terms** (the user's decision, 2 Nov): **Rushing** (heard ahead of flowtime), **Dragging** (heard behind flowtime), **Catching-up** (nudging faster to catch up) and **Slowing-down** (nudging slower). Always these words, never "gap closes" or "sound is behind flowtime". The pitch figure shows a minus when Slowing-down.
- **Log scales** (the user's decision, 4 Nov): any scale that spans orders of magnitude is logarithmic, with labelled marks at each decade. Signed values use a signed log with a linear knee at 100 µs, so the marks sit evenly; listeners will understand it.
- **Always a time source** (the user's decision, 4 Nov): the clock runs from app open, so there is no "no time yet" state. For the first second or two, before the first fit, show the cell tower with dashed waves and `NTP · getting time`; the Stopped badge reads `■ STOPPED · · · getting time`.
- **Now playing updates once a second** (the user's decision, 2 Nov). Nothing on it needs a faster refresh.
- **Screen levels** (Full, Reduced, Minimal, Off): see the last section. Every screen follows them.
- **Accessibility:** use words and a mark, never colour alone. Every tappable item is at least 44 × 44. Respect reduced motion: no sweep and no glow pulse. Screen-reader labels match the visible words.

---

## Now playing

![](screens/now-playing.png)

| Element | Shows | Source | States and taps | Status |
|---|---|---|---|---|
| Header | Left, three lines (9 Nov): your nym as the eyebrow (`AMBER FIG HERON`); the **station name** `Brocast Radio ▾` (15 px bold, opens Stations); `● ≈ 1.2 M listening` (opens Swarm; the mesh's estimate, always with `≈`, ±3%). Inside an event, the event name replaces your nym. Right: icon buttons (44 × 44, 6 px apart) for Time signals, Calibration, Archive and Settings. Board grew 30 px. | Listener key nym; station name from its announcement; mesh listener estimate | Station line opens Stations; count opens Swarm | later (demo data now) |
| Now playing box (user, 15 Nov) | **Its own card**, like the Sync and Event log boxes (`#12161B`, 1 px `#222932`, radius 14, padding 10/12/12), labelled `NOW PLAYING` (10 px, 0.14em, grey). Inside: the **artist photo 96 × 96** (was 52; rounded 12, cropped at the photo's focus point; tap opens Artist photo) and beside it, top-aligned: the **track title** 20 px bold, now using the column's full width, **scrolling** when it doesn't fit (fade on the right edge); `Artist · Set name` 13 px; then at the bottom of the column two **compact pills**, same size: **STEREO** (two rings + `STEREO`, press and hold to change channel) and **KEPT** (bookmark + `KEPT`; tap opens Kept). Pills are 26 px tall with 10.5 px text, each with an invisible 44 px touch area. The bookmark badge on the photo is gone (now the KEPT pill). Along the bottom of the card: `LIBRARY`, a 3 px bar, `38 of 52 sets`. The card adds about 70 px; the clock and everything below move down. | Set record, artist photo, channel, Kept, library count | As before for each part | now |
| (before 15 Nov) | The **artist photo** (52 px square, rounded 12, cropped at the photo's focus point) with **Kept** as a small bookmark in its corner (keeping locked on for the beta; the bookmark is its own 44 px target that **opens Kept**, user 7 Nov), then track title (20 px, bold, one line) and `artist · set` (13 px, `textSecondary`), then the **channel chip** on the right (see Channel control), then the **library line**: `LIBRARY`, a thin bar and `38 of 52 sets` | Artist entry; file record and cue list; channel setting; library download state | The photo opens Artist photo. The chip needs press and hold. With no photo: the artist's initials in accent on a dark tile. | later |
| Brocast clock | A dial. Along the top of the bezel, curved: `TEDDINGTON · GREENWICH`, with an accent meridian tick at 12 o'clock between the two names. Inside: the zone (GMT or BST), HH:MM:SS large, the **time-source pictogram**, then local time. Updates once a second; no sub-second dial and no ns digits. | Flowtime | See the Times rule | now |
| Seconds sweep | The outer accent arc fills once per flowtime **minute**, like a second hand | Seconds of the current minute | Steps once a second at Reduced level | now |
| Time-source pictogram | **Satellites:** a mini constellation: the sky squashed into a small ellipse, one dot per satellite in view, lit in accent for each one in use, the ones in use joined by faint lines (the same shortest-path pattern as the Satellites screen), no labels; then `GPS · 10 of 14`. Tapping it opens Satellites. **Hold:** an accent hourglass beside the same sky gone dark, `HOLDING · 41 s`. **NTP:** a cell tower with radio waves, `NTP · stratum 1` (Privacy mode shows this one). **First second:** the tower with dashed waves, `NTP · getting time`, until the first fit (never a 'no time' state). | `FlowTime.chosen`, `GpsTime.used`, `seen`, `lastBoot`, `NtpClient.stratum`; per-satellite positions **later** (until then, place dots evenly) | Updates once a second | partly |
| Precision ring | A glow whose width shows the sync error on the budget's log scale; its figure is on the bottom bezel | Sync error | | now |
| Beat counter (user, 7 Nov; full width 8 Nov) | A card **under the clock**, full width. A line on top: `BAR 212` left, `BPM 124` right (label 9.5 px, value mono 14 px). Under it four beat cells **across the whole card, 44 px tall** (beat 1's cell 1.35× wider, keeps an outline at 55% station colour). The current beat's cell is filled with the station colour, with a dark line inside it filling as the beat's phase runs to the next beat; beats already played this bar stay lit at 22% (outline 35%). No flash on beat 1 by default; **Settings › Screen › Flash on each new bar** (off by default) lights the card's border in the station colour for 120 ms on beat 1, never while No flashing is on. Beats change when the sound **reaches your ears** (flowtime plus output lag), so every phone in a crowd lights beat 1 together. States: Working out the beats (dashed cells, `BEATS 62%` / `working them out`), No steady beat (`BAR —` / `no steady beat`, dashed), Tempo change (new BPM in the station colour for one bar), New set (bar 1). | `SetBeats`: bar from set start, beat 1–4, bpm, beat phase; per set, after download | Tap opens Buffer. Reduced motion: no phase line, no flash, the cell steps. Reduced level: updates on the beat only. Minimal: hidden. | now (after analysis) |
| Mesh card (user, 8 Nov) | Under the Auto row, above the three tiles: `MESH` and a status (`SHARING` / `RECEIVING` / `RECEIVE-ONLY` grey / `FROM LISTENERS` / `STARTING`). A 104 × 62 live map (you centred, station top-left as a square, listeners around, same-Wi-Fi filled, blocks moving in and out) and three lines: Connected (`12 · 3 relayed`, or `2 · station + 3f9a`), In (`1.8 MB/s 64% listeners`), Passed on (`1.2 GB today`, or `86 MB since 09:14`). Station offline: accent border and tint, station dashed, `all listeners`. Tap opens Swarm. Never names the engine or library. Reduced: numbers without moving blocks. Minimal: hidden. Board now 1030 tall (scrolls). | Live mesh: peers, paths, rates, passed on | Opens Swarm | now |
| Play control and sync badge | **In the station colour (user, 15 Nov):** the 52 px round button left of the badge: **Stop** = station-colour outline, a faint station-colour fill and a station-colour square while playing; **Play** = filled in the station colour with a dark triangle when stopped; dashed grey and disabled while the set due now is downloading. The **IN SYNC and HOLDING** badges: station-colour border, dot and a 7% station-colour fill (no fixed lime anywhere). Amber, red and grey states keep their own colours. — was: A 52 px round button left of the badge: **Stop** (a white square, outlined) while playing; **Play** (an accent-filled circle with a dark triangle) when stopped; dashed and disabled while the set due now is downloading. The badge shows words, the ± figure and the source. | See Badge states | Play starts in sync at once. Tapping the badge opens the error budget detail. | now |
| Latest event | Time, lane mark and name, and the event text, **directly under the badge**. The text wraps onto as many lines as it needs, with no ellipsis, and the row grows (the user's decision, 2 Nov). | `EventLog.latest()` | Tapping opens the Event log. A banner elsewhere links to its own event. | now |
| Sync card (replaces the error budget, user's request 3 Nov) | **Headline:** `You hear it within ±3.0 ms of everyone's clock` (the badge figure, accent). **Window:** a signed log line from 1 s earlier to 1 s later around the Brocast clock (marks at 1, 10, 100 ms and 1 s each side, knee at 100 µs; `0` at the centre) (a white tick, `BROCAST CLOCK`); an accent band shows where this phone's sound most likely is (centred on the held gap, here 200 µs later, half-width √(clock² + delay estimate²)); a dot marks the centre; dashed lines at ±5 ms mark a typical event limit, labelled `EARLIER` and `LATER`. **What makes up the ±:** one bar split by each part's share of the total (squared), output delay estimate in amber, clock in accent, then one sentence naming the largest part and what would tighten it (`Mostly your headphones' delay estimate (±2.8 ms). Clock ±400 µs. An earcup test can tighten it.`). The output word follows the output in use. | Badge figure; `errAt`; Calibration ±; `NudgeControl.gapAt` | The whole card opens Time signals for the detail. | partly |
| Gap row | The rate nudge row: mode chip, the gap value, then two small lines (`Dragging · Catching-up, 1.40 s` and `pitch +0.014%`; Rushing with Slowing-down shows `pitch −0.014%`) | `NudgeControl.gapAt`, `mode`, `secondsLeft`, `state.rate` | Opens Nudge control. The 60 s gap trace has left this screen to make room for the track; history belongs on Nudge control, **later**. | now |
| Tiles | SOURCE, the output tile (`HEADPHONES`, `SPEAKER`, `PORTABLE SPEAKER` or `CAR AUDIO` by the output in use, with lag and the device's reported name), AHEAD (how much is downloaded ahead, in hours and minutes) | `FlowTime.chosen`, `GpsTime`, `Settings.lagMs`, download state (**later**) | SOURCE opens Time signals; HEADPHONES opens Calibration; AHEAD opens Buffer | partly |
| Use satellites | A full-width row with a switch, never locked, one tap from the main screen. Shows `GPS time only · your position stays on this phone`. | `GpsTime.active` | Off: the badge becomes Privacy mode. On: asks for location permission if needed; if refused, it returns to off. | now |

## Settings

![](screens/settings.png)

| Element | Shows | Source | States and taps | Status |
|---|---|---|---|---|
| LISTENING · Use satellites | The same switch as Now playing | `GpsTime.active` | Never locked | now |
| LISTENING · Calibration | `Calibration`, then route · lag ± · source (`Bluetooth · 182 ms ±2.8 · Earcup`), as a link | `Playout.track.routedDevice`, `Settings.lagMs`; ± and source **later** | Opens Calibration | partly |
| LISTENING · Stereo pair | `Stereo pair`, then `Stereo · back to Stereo each start`, or `Left · until the app restarts` | Channel setting | Opens Stereo pair | now |
| LISTENING · Local time under the clock | A switch, on by default | A new setting | Off hides the local line on every clock | now |
| SCREEN · No flashing | A switch, off by default | Not built (light show) | Always respected; screen levels never override it | later |
| SCREEN · Flash on each new bar | A switch, off by default: `The beat counter’s border lights on beat 1. Off when No flashing is on` | Setting | Disabled and off while No flashing is on | now |
| SCREEN · Screen level | The current automatic level | Not built | Read-only | later |
| ARCHIVE · Keep | Segmented: Off, Kept only, Everything. Off by default (opt-in). | A new setting | See Archive rules | later |
| ARCHIVE · Size limit | Stepped slider: 1, 2, 5, 10, 20, 50 GB; 5 GB by default | A new setting | Disabled in Kept only and Off | later |
| ARCHIVE · Storage bar | Rolling (accent) out of the limit, then Kept (`text`) as extra | Archive store | | later |
| ARCHIVE · Open archive | A link | | Opens Archive | later |
| DELIVERY · Share with other listeners | A switch, with `On Wi-Fi as your profile allows · never on mobile data unless you choose` | Sharing setting | Set by the first-use prompt (default on). Locked off in Privacy mode (parked). | now |
| DELIVERY · Data and sharing | `Data and sharing`, then `Auto · Balanced now · shared 1.2 GB today on Wi-Fi` | Profile, today's figures | Opens Data and sharing | later |
| ADVANCED · Strict mode | A switch tagged `EVENTS ONLY`, off by default, plus a `My limit` slider (1–50 ms, default 5), dimmed while off | Not built (needs events) | Applies only inside an event, and can only tighten the event's own limit. On the radio it does nothing, and the caption says so. | later |

## Archive

![](screens/archive.png)

**Archive rules (the user's decisions, 2 Nov):**

- **Keep modes:** Off (the default), Kept only, or Everything.
  - **Everything:** every file heard goes into a rolling archive capped by the size limit. When it's full, the oldest file that isn't kept is removed first (FIFO).
  - **Keep overrides the limit (confirmed):** a kept file is never removed and doesn't count toward the limit. It's shown as `extra`.
  - **Kept only:** only files the listener keeps are stored, and the limit is disabled.
- **Files, not cues:** what's kept is the published file, a single track or a whole set. Inside a set, Keep keeps the set.
- **Joined part-way:** the rest of the file downloads on Wi-Fi, shown as `Finishing on Wi-Fi · n%`.
- **Low phone storage:** when the phone's free space runs low, the rolling archive stops adding files and says so. Kept files are never touched.

| Element | Shows | Source | States and taps | Status |
|---|---|---|---|---|
| Header link | The current mode, for example `Keeping everything ›` | Archive setting | Opens Settings › Archive | later |
| Storage card | The two-part bar; phone free space | Archive store | | later |
| Filter | All, Kept, Finishing | | One at a time | later |
| Day groups | TODAY, then dates | File play times | Newest first | later |
| Rows | Replay button, title, `artist · single`, `set, n tracks` or `show`, then `length · size · time heard` in mono; the keep mark on the right | Signed file record | Status line: `Playing now · track 9 of 14` (accent), `Finishing on Wi-Fi · 62%` (#5CE1FF), or `Oldest unkept · goes next` (muted) | later |
| Replay bar | `REPLAY · NOT SYNCED` chip, title, play and pause, a scrubber with elapsed and remaining time | Offline playback | Replay can pause and seek, because it's off the timeline. Starting a replay stops live playback, and a later `Back to live` rejoins at the live point. Replay never touches flowtime. | later |

## First use: sharing

![](screens/first-use-sharing.png)

The user's decision (2 Nov): on first use the listener chooses whether to share downloads with other listeners, and the default is on.

| Element | Shows | States and taps |
|---|---|---|
| Sheet | A bottom sheet over Now playing, shown once at first launch, before any sharing starts | It must be answered: no swipe-away, and back doesn't dismiss it. Sharing never starts before the answer. **In Privacy mode it waits (parked):** sharing stays off, and the sheet appears the first time Use satellites is turned on. |
| Picture | Your phone in accent, linked to four outlined phones | Decorative, hidden from screen readers |
| Title and body | `Pass the music on?`, then why it helps: everyone gets the music sooner, and the station needs fewer servers | |
| Conditions | Three rows: `Only on Wi-Fi. Never uses your mobile data`; `Not when your battery is under 30%. Music keeps playing as normal`; `Up to 4 GB, separate from your archive` (Balanced's values) | The figures follow the profile in use. Party-only lives in Data and sharing. |
| Share with other listeners | Primary button: the default, with initial focus | Turns sharing on |
| Not now | Secondary button | Leaves sharing off. Nothing asks again; Settings › Delivery can turn it on. |
| Footnote | Only music files are shared; as with any peer-to-peer sharing, peers can see the phone's network address; how to change it later | This line must stay, because it's the honest part of the default |

Peers are found across the network, not by distance, so the wording says **other listeners**, never "nearby".

## Sharing states

![](screens/sharing-states.png)

The sharing row in Settings › Delivery. Sharing runs on Wi-Fi as the profile allows, while music plays too (user, 7 Nov). If the listener turns on **Only during global parties** (the user's decision, 2 Nov: a listener option, off by default), it also waits for a scheduled party.

| State | Switch | Status line (under the title) | When |
|---|---|---|---|
| On · sharing | on | ● accent dot, `Sharing now` | Every condition holds |
| On · waiting | on | ○ outline dot, `Waiting for the next global party` | Only with the party option on, outside party times. Checked first, so it wins over the paused reasons. |
| On · paused | on | ○ outline dot, `Paused · ` plus the first unmet condition, in this order: `on mobile data`, `battery under 30%`, `playing` (only with Share while playing off) | A condition isn't met |
| Off | off | none; the conditions line stays | `Not now` on first use, or switched off |
| Privacy mode (**parked**) | locked: dashed outline with a lock, `aria-disabled` | lock icon, `Off in Privacy mode`; the title in `textSecondary` | Satellites off. Sharing stops at once. No button to turn satellites on. The saved choice returns when satellites go back on. |

In Settings the conditions line is the subtitle; in these states the status line takes its place while the switch is on or locked. Party windows need to come from the signed schedule (**later**); only the party option uses them.

## Buffer

![](screens/buffer.png)

Opens from the AHEAD tile on Now playing. It shows the music around the playhead, everything downloaded ahead of it, the 1 s blocks arriving at the frontier, and where tracks and sets change.

**One time axis** for this screen and every Buffer state, in a frame 390 wide (scale to the screen):

| Zone | Time | x | Scale |
|---|---|---|---|
| Played | −5 s to now | 0–60 | 12 px a second |
| Near | now to +12 s | 60–204 | 12 px a second, so each 1 s block is one 12 px tile |
| Downloaded | +12 s to the frontier | 204–330 | log |
| Not yet | the frontier to +24 h | 330–390 | log |

Whenever the frontier is more than 12 s ahead it sits at x 330, so arriving blocks always have room to land. When it is within 12 s, the near zone shows it directly, and 204–390 becomes one log span to +24 h, all not yet. An axis break (`//`) marks where seconds turn to log. Axis labels: `−5 s`, `+5 s`, `+10 s`, then `1 m`, `10 m`, `1 h`, `6 h` where they fall short of the frontier, and `24 h` at the end.

| Element | Shows | Source | Status |
|---|---|---|---|
| Track header | Set and track number, title, artist; BPM large on the right (mono) | File record and cue list; BPM **later** | partly |
| Status chip | One of the Buffer states, words plus mark | Download state | later |
| Set band | One pill per scheduled file (set, single or show), alternating two greys, named when 80 px or wider; dashed past the frontier | Signed schedule | later |
| Playhead | A thin `text` line with a small marker, and flowtime above it in UK time (no local line here) | Flowtime | now |
| Played | Four bars a second in `textMuted`, with no tile seams: played blocks are consumed | Waveform summary | later |
| Near, downloaded | One tile per 1 s block, four accent bars each | Block store, waveform summary | later |
| Downloaded, far | A loudness band in accent at 55% | Waveform summary | later |
| Beat dots | One dot a beat under the near waveform, larger on the first beat of the bar | Beat grid | later |
| Track and file lines | A track is a cut through the band plus a tick above it, drawn only 2 px or more from the last one. A new file is a full-height line at 50%. | Cue list, schedule | later |
| Next track | Its countdown above its line (`2:41`) | Cue list | later |
| Frontier | A dashed accent line, and `FRONTIER +6 h 12 m` top right | The first missing block on the timeline | later |
| Not yet | A dashed rail out to +24 h | Schedule | later |
| Blocks in flight | Tiles flying in from the right edge and shrinking onto the frontier, each with a fading trail. Solid: from the station (seed servers). Outline: from listeners. | Block arrivals, with source | later |
| Legend | played, downloaded, not yet, from the station, from listeners | | |
| Tiles | AHEAD (time to the frontier, then `no gaps` or `N gaps`), FILLING (arrival rate as a multiple of real time; `—` when steady), FROM STATION (share of this session's blocks, the rest from listeners; opens Swarm) | Download state | later |
| Up next | The next track in this set, then each scheduled file: countdown (`in m:ss` or `in h:mm:ss`), title, artist · kind · BPM, and `✓ ready` or `◐` with the percent downloaded. A short tick marks a track inside the current set; a filled square marks a new file. | Schedule, cue lists, block store | later |

**Motion:**

- **Full level:** redraw on every display frame (Choreographer), placed by flowtime at the frame's presentation time, the same as the clock. The music travels right to left into the playhead; the far zone drifts more slowly because it is log.
- **Blocks in flight:** one tile per batch of arrivals, never one per block, with at most about eight on screen. Each flies for about 400 ms, easing out as it lands. More arrivals mean more tiles, up to the cap.
- **Reduced level, or reduced motion:** step at 4 Hz, which moves exactly one bar per step. Tiles fade in at the frontier instead of flying.
- **Minimal:** text only, once a second: the status, AHEAD and Up next.
- **Cost:** draw from the waveform summary; never decode audio for the picture, and never touch the audio thread (lean timing path).

**Needs from code:**

1. **Waveform summary** per file: for example one peak every 250 ms, one byte each, about 14 KB an hour. The packager would make it at ingest and carry it in the signed file record, so the far zone works long before the audio is decoded.
2. **BPM per track**, and a beat grid if possible, from the packager. This ties in with the open light-track question about beat detection. Until then, hide BPM and the beat dots.
3. **Download state:** the frontier (the first missing block on the timeline), holes ahead of it, the arrival rate, and each block's source (station or listener).

## Buffer states

![](screens/buffer-states.png)

| State | Chip | When | In the strip |
|---|---|---|---|
| Filling | ● accent, `Filling · 7 s ahead` (the time ahead) | Arriving faster than real time | Blocks flying in |
| Full | ● accent, `Full · 24 h ahead` | The frontier has reached the end of the published schedule | About one block a second, as the station publishes |
| Thin | ▲ amber, `Thin · 3 s ahead` | Under 10 s ahead and arriving slower than playback | Few or no blocks in flight |
| Missing block | ▲ amber, `1 block missing · fetching` | A hole ahead of the frontier. It is fetched first. | A dashed amber tile. If it reaches the playhead, that second plays silent and the count carries on (playout step 6); the played zone then shows a flat red line marked `✕ SILENT`. |
| Offline | ○ `textSecondary`, `Offline · plays for 6 h 12 m` | No station or listeners reachable | Nothing in flight; the downloaded music plays on in sync |

When several apply, show the most urgent: Thin, then Missing block, then Offline, then Filling, then Full. The 10 s threshold is a starting value for the tests.

## Swarm

![](screens/swarm.png)

The user wants this to be a showcase for peer delivery (2 Nov), so the swarm gets its own screen. No Pears name or logo until the user confirms. Opens from the FROM STATION tile on Buffer.

| Element | Shows | Source | Status |
|---|---|---|---|
| Status chip | The same state as the sharing row in Settings › Delivery (see Swarm states) | Sharing state | later |
| Network | You at the centre (accent phone with a soft halo, `YOU`). Station seed servers as squares on top (`STATION`). Connected listeners on an ellipse, each labelled with the first 4 hex digits of its public key. Each listener link is two parallel lanes, each a single-headed arrow pointing the opposite way: the inner lane (to you) ends in a head at your phone, the outer lane (from you) ends in a head at the listener. A lane is accent while blocks move on it, grey when idle. Station links have only the to-you lane, because phones never upload to the station. Solid lanes: direct. Dashed: relayed. Grey dots on an outer ring: found but not connected. Never placed by location. | Swarm connections, peer keys, connection type | later |
| Blocks moving | Tiles ride their lane in the direction of the arrow, fading in at the start and out at the head, with a short trail behind. Solid: to you. Outline: from you. About 1.8 s per trip. The board animates this with SVG animation (no script). | Block transfers by peer | later |
| Tiles | CONNECTED (count, then how many relayed), TO YOU (rate, share from listeners), FROM YOU (rate, how many listeners) | Swarm stats | later |
| Passed on today | Bytes sent today, as listening time for others (at 72 MB an hour), and the held-to-share amount against the sharing allowance | Swarm stats, allowance setting | later |
| Listener list | The busiest few peers: key (8 hex digits), direct or relayed, rate to you, rate from you | Swarm connections | later |
| Footnote | Listeners are found by key, from anywhere, never by location, and can see your network address | | |

**Motion:** the same rules as Buffer. Full level: tiles move every frame, one tile per batch, at most about ten on screen. Reduced or reduced motion: 4 Hz steps, tiles fade instead of moving. Minimal: text only (chip, tiles, Passed on today). Nodes never move, so the picture is calm.

**Needs from code:** per-peer connection (key, direct or relayed, bytes each way), the station seed connections, a count of found-but-not-connected peers, and bytes sent today.

## Swarm states

![](screens/swarm-states.png)

| State | Chip | When |
|---|---|---|
| Sharing | ● accent, `Sharing · 3 listeners` | Every sharing condition holds and someone is receiving |
| Receiving only | ○ `Paused · ` plus the first unmet condition | Sharing is on but paused (Sharing states); listeners still send to you |
| Sharing off | ○ `Not sharing` | The listener switched it off. Links to Settings › Delivery; no prompts. |
| Station only | ○ `No listeners found yet` | No peers connected |
| All relayed | ▲ amber, `All connections relayed` | Every peer connection goes through a relay: it works but fills more slowly |
| Offline | ○ `Offline · plays for 6 h 12 m` | Nothing connected; the phone dims to grey |

## Satellites

![](screens/satellites.png)

**A new detail screen**, not an extension of Time signals: Time signals compares sources (GPS against internet time); Satellites explains this phone's own GPS chip and sky. It opens from Settings › Listening (a `Satellites` row under Use satellites), from the clock-face pictogram, and from Time signals. It replaces the later Sky plot.

| Element | Shows | Source | Status |
|---|---|---|---|
| Verdict | Under 1 ms total: the Very accurate wording (Satellites states), with no LIMIT tag anywhere. Otherwise one plain sentence naming the largest limit and its size (`Your phone's GPS chip limits timing to about ±10 ms.`), then the reason in words. A neutral info mark, not a fault: amber outline for a hardware limit, accent tick when the signal is the limit. | Largest of the What limits it rows | now |
| Your sky (3D, default) | **Re-worked in hand-off 45 (see Satellites in 3D).** Full-width box, 470 tall, edge to edge. A sky dome **1.55 × the Earth's radius** standing on your horizon, camera 7° above it, so the dome is a wide bowl over the planet and the **whole Earth sits inside the box** (dot-matrix land, grid, cyan rim, stars). You at top centre. Horizon disc, 30° and 60° rings, N E S W. Marks as before. **No lines from you and no line per satellite: one path at a time** (the tour). Overlays in the box: `3D · Flat` top left, compass and recentre top right, `− +` bottom right. **Under the box:** `YOUR SKY` with three level dots left, `Dome not to scale · distances are real` right; while touring, a caption line under that. | Per-satellite azimuth, elevation, system, used-in-fix; this phone's position (stays on the phone); bundled land outline | later |
| Touch | **Pinch** zooms through three levels (Your sky, Orbits, Whole Earth: Satellites in 3D). **One-finger drag** turns the scene round you. **Two-finger drag up or down** tilts; all the way down is the flat sky plot. **Tap** selects (44 px target round each mark). **Double tap** zooms in one step. Everything pivots on you, so you stay top centre. Momentum on release; Reduce motion turns it off. | — | later |
| Flat | The old sky plot (see Satellites in 3D), kept as the `Flat` option; the choice is remembered. | as before | later |
| Satellite card | Header: mark, label, system, `in use` or `in view, not used`, ×. Under it the craft and launch year (`GPS IIR-M · launched 2006`). **Distance from you, now**: big mono km figure, updating every second, with `▼ 0.4 km/s closer` (accent) or `▲ 0.2 km/s farther` (grey) and `Its signal left 70.5 ms ago; the phone allows for that.` Then height, direction and signal with its bar, as before. Then rows: **Country** (code chip and name, `Run by the US Space Force`), **Orbit** (`Medium Earth orbit · 20,180 km up`, period and tilt in words), **Speed** (km/s and km/h), **Weight** (kg at launch), **Fleet** (`one of 31 GPS satellites`). | Distance and rate: SGP4 from CelesTrak `gnss` GP elements (fetched by the station, spread over the mesh) and this phone's position, every second; fallback: direction + orbit height. Craft, name, launch, mass, plane: `design/data/gnss_table.json` (IGS satellite metadata, credit the IGS in About). Country, operator, orbit facts: per system | later |
| What limits it | Three rows, each with figure and a bar on a log scale (1 µs to 10 ms, labelled `log · 1 µs · 100 µs · 10 ms`), the largest tagged `LIMIT` in amber: **Chip time stamp** (the chip's declared uncertainty, `erUnc`), **Satellite signal** (how well the satellites agree), **Link to the Brocast clock** (Gold or Silver). A note says which figures are 95% ranges and which one standard deviation. | `erUnc`, `biasUnc`, `gold`, the fit | now |
| Will more satellites help? | A direct answer: `No, not on this phone` when the chip or the link is the limit; `Yes` with open-sky advice when the signal is. | Which row is largest | now |
| Gold or Silver | A `GOLD` or `SILVER` chip and plain words for both. Then the chip name, whether it gives raw clock reports, and where leap seconds came from. | `gnssHardwareModelName`, `gold`, leap-second source | now |
| Use satellites | The same switch as everywhere, never locked, with `Off: Privacy mode. Brocast uses internet time instead.` and a link to Time signals | `GpsTime.active` | now |

## Satellites in 3D

![](screens/satellites-3d.png)

| Part | Rule |
|---|---|
| Your sky (zoom 1) | On the Satellites screen. Directions and heights exact; distances squeezed onto a dome so it fits. |
| Orbits (zoom 2) | True scale. The dome fades and each satellite slides out along its own line to its real place; the Earth shrinks below you. The selected satellite shows its whole orbit as a ring, dashed where the Earth hides it. Labels on the ones in use only. |
| Whole Earth (zoom 3) | True scale, all four fleets. The 14 in view lit as before; every other satellite small, grey, dimmed further when behind the Earth. Faint rings for the three orbit heights; the geostationary belt as a dashed cyan ring. Only the selected one is labelled. Tapping one below the horizon opens its card in the below-horizon state. |
| Below your horizon | Card says `below your horizon`, why in words (`On the far side of the Earth, so its signal can't reach this phone`), when it rises and where, distance through the Earth, country and orbit. |
| Tilted flat | Two-finger tilt all the way down, or `Flat`, shows the original sky plot. |
| Gestures | Pinch, drag, two-finger tilt, tap, double tap; also `− +`, compass, recentre buttons for anyone who can't pinch. |
| Reduce motion | No drift or momentum; zoom jumps between the three levels; positions still update once a second without easing. |
| Screen readers | The 3D view is one image with a summary (`14 satellites in view, 10 in use. G12 selected, 21,140 km away.`). Under it, a list of satellites by height, highest first, each row opening the card. |
| Data rules | No map service and no network for the Earth: a low-detail land outline ships with the app. Nothing about your position leaves the phone. Sample craft names, years and weights on the boards are placeholders for the table. |

## Satellites in 3D: re-work (hand-off 45)

User, 8 Nov, after seeing h42 on phones. Supersedes the sizes, lines and chip placement above; zoom levels, gestures and card stay.

| Part | Rule |
|---|---|
| Box | Full width, edge to edge (no side margin, hairlines top and bottom). 470 tall on Your sky, 420 on Orbits and Whole Earth. At every level the camera fits the whole Earth plus what that level shows; nothing of the Earth is cut off. |
| Dome | Radius 1.55 × the Earth's (was 0.55), on your horizon plane. Camera 7° above the horizon, looking north. Low satellites sit beside the Earth, never on it. |
| Under the box | Level chip (`YOUR SKY` + dots) left, `Dome not to scale · distances are real` right (Orbits and Whole Earth: `True scale`). Tour caption below it. Then the legend. |
| The tour | Nothing tapped: one satellite's path at a time. Pick a satellite in use at random (never the one just shown; in-view ones join if fewer than 3 are in use). Each stays **6 s**. Switch: old path fades out 400 ms, new path draws rise → set over 800 ms, the pill `C21 · its path across your sky` slides to the new satellite (clamped inside the box). Caption under the box: a 6 s countdown ring, `Showing C21 · next in 4 s · tap a satellite to keep one`. Turning, tilting, pinching don't reset the clock. |
| The path | Your sky: where the satellite's orbit crosses your sky. Dotted since it rose (`rose 2 h 13 m ago` at the horizon end), solid with an arrow from the satellite to where it sets (`sets in 2 h 43 m`). Orbits and Whole Earth: the same satellite's whole orbit, dotted behind the Earth. The orbit plane is inferred (tilt + heading north/south); if it flips in the first minute, cross-fade like a switch. |
| Tap | Tour stops. Only that satellite's path; its pill becomes the distance tag (`21,140 km`, to its left); card opens below. Tap another satellite to switch. |
| × or tap empty sky | Card closes; the path stays 3 s, then the tour resumes with a different satellite. |
| Reduce motion / screen readers | No tour: the highest satellite's path stays until you tap another; changes are instant. Screen readers read the list. |
| Kept from the user's h42 changes | Flat only from its switch; no snap after pinch or turn; flag emoji on the card's **Built in** row (Galileo: United Kingdom, Germany; run by the EU Space Programme). |
| Whole Earth | Grey rest-of-fleet needs the h44 orbit data; until then only the satellites in view. |

## Satellites states

![](screens/satellites-states.png)

| State | Verdict |
|---|---|
| Very accurate (total under 1 ms) | `Your phone's GPS clock is accurate to about ±200 µs. Nothing is holding it back.` as one paragraph, no second line (user, 8 Nov: shorter box). Accent tick, not amber; **no row is tagged LIMIT** and the bars are neutral grey. Asked for by Claude Code (Galaxy A16, 2 Nov). |
| Chip is the limit | See Satellites (the Moto G32 case: ±10 ms with 9 to 15 satellites) |
| Signal is the limit | `Timing is limited by the satellite signal: about ±400 µs.` More satellites or a clearer sky will help |
| Silver link | `Your phone links GPS time to its clock less directly: about ±2 ms.` More satellites won't change it |
| No raw clock reports | `This phone's GPS chip doesn't share its clock.` Brocast uses internet time instead; the sky still shows, but Use satellites can't improve timing on this phone |

## Stereo pair

![](screens/stereo-pair.png)

The user's decisions (4 Nov): two phones make stereo by one playing Left and the other Right. **No pairing:** each phone plays its own channel off flowtime, which is accurate enough (listeners already hear stereo speakers at varying distances). The channel options are **Left, Stereo, Right**; "Both" is renamed **Stereo**. Every app start is **Stereo**.

| Element | Shows | Status |
|---|---|---|
| Intro | Two phones, one each side, already on the same clock; no pairing needed | |
| Picture | `L` this phone and `R` the other phone, the listener in front, `1–2 m APART` and `1–2 m BACK` | |
| This phone plays | Segmented: Left, Stereo, Right. Stereo after every app start. With headphones, locked to Stereo. | now (Test bench has the split) |
| Note | Back to Stereo every start; also changeable from Now playing by press and hold | |
| Set up | Same height, facing you, 1–2 m apart; same model matches best, otherwise run the earcup test on each phone's speaker | |

Dropped (user, 4 Nov): the partner card, pairing, the stereo image bar, the fall-back to Both, and the states that relied on them.

## Channel control

![](screens/stereo-states.png)

On Now playing, right of the track title. **Protected against pocket taps.**

| Step | Shows | Rule |
|---|---|---|
| 1 · Stereo | A neutral outline chip: two overlapping rings and `STEREO` (44 px tall) | Every app start |
| 2 · A tap | A hint bubble, `Hold to change channel`, for 2 s; nothing changes | A plain tap never changes the channel |
| 3 · Press and hold | An accent ring fills round the chip over **0.8 s**; let go early and nothing happens | Haptic tick when full |
| 4 · Pick a side | A bottom sheet, `This phone plays`, with three large buttons (Left, Stereo, Right, 76 px tall), the current one in accent | Swipe down or tap outside to cancel |
| 5 · Changed | The chip turns accent: `L LEFT` or `R RIGHT`; a toast `Playing Left only` with **Undo** for 6 s; an event `Channel changed to Left: until the app restarts` | |
| Pocket guard | Touches are ignored while the screen is off, locked or covered (proximity sensor), and for 1 s after the screen turns on. The lock screen and notification have no channel control. | |
| Headphones | Chip dimmed, `STEREO`, not changeable | |

## Artist photo

![](screens/artist-photo.png)

The user's request (4 Nov): a photo of the artist shows while their music plays, tap to enlarge to full screen. Exported screens in this repo show a placeholder instead of the real photos; the real ones are on the design canvas.

| Element | Shows | Taps |
|---|---|---|
| Photo | Fills the screen (cover), on black, centred on the focus point | Tap anywhere or swipe down to close |
| Close | A 44 px round × top right, on a translucent dark disc | Closes |
| Caption | Over a dark gradient at the bottom: `NOW PLAYING`, the artist name (30 px bold), `track · set`, the photo credit, and dots when the artist has more than one photo | Swipe sideways for the next photo |

It follows the track: if the artist changes while open, the viewer cross-fades to the new artist. Screen levels: Full and Reduced show it; Minimal and Off don't. The lock screen and notification keep the sync picture as their artwork; the artist name is in their text.

## Artist names

![](screens/artist-names.png)

Every track or set points to **one artist entry**: a canonical name, its photos with focus points and credits, and the tags that map to it. Uploads spell names differently, so ingest matches tags case-insensitively, ignoring extra spaces and accents, and treating `&`, `and`, `x` and `feat.` alike. Anything still unsure (for example a number spelled as a digit) is held for a person to confirm at upload, never guessed on a phone. Artists so far: three. Their names and photos are kept out of this repo (the user's decision, 4 Nov); the user holds them.

## Data and sharing

![](screens/data-sharing.png)

From the Pears spike (7 Nov), the user's decisions: resource **profiles**; **sharing per network** (Wi-Fi generous, mobile data never unless chosen, with its own daily cap); **Share while playing**, on by default. The user asked for detailed descriptions so listeners understand the behaviour. Settings and ranges: `docs/pears-spike-design.md` §6 on the `pears-spike` branch. Opens from Settings › Delivery › Data and sharing.

| Element | Shows | Status |
|---|---|---|
| Intro | `How much data, battery, memory and storage Brocast may use to fetch music and pass it on to other listeners. None of it changes the timing.` | |
| Profile | Segmented: Auto, Light, Balanced, Generous. With Auto, the profile Auto picked is underlined in accent, and the label top right says `Auto · Balanced now` | later |
| Auto explained | One sentence, then the reason now: `Right now: Balanced, because you're on Wi-Fi with 64% battery` | later |
| What it does | A card for the profile in force, five lines with icons: downloading (bursts and buffer levels), on Wi-Fi, on mobile data, connections, memory and allowance, and `Timing is never affected`. Exact figures per profile below. | later |
| By network | Two columns, **On Wi-Fi** and **On mobile data**. The one the phone is on has an accent border and `● YOU'RE ON IT`. Each: DOWNLOAD and SHARE in words, one line on why, and today's real figures (`today ↓ 1.4 GB · shared ↑ 1.2 GB`). Mobile says `Never uses your mobile data to share. Includes hotspots and paid Wi-Fi.` while its sharing is off. | later |
| Switches | `Allow sharing on mobile data` (off; turning it on opens the daily-cap sheet first), `Share while playing` (on), `Only during global parties` (off) | later |
| Measured today | Battery used by sharing (`≈ 3%`), radio asleep (share of the last hour), connected of allowed. Real figures, labelled so. | later |
| Data log | A link row: `Data log: every byte, today and this month`. Opens Data log | later |
| Advanced | A link row: buffer levels, connections, memory, allowance. Opens Advanced | later |

**Profile figures** (Balanced is the default):

| | Light | Balanced | Generous |
|---|---|---|---|
| Downloads | Bursts; top up to 15 min when under 2 min | Top up to 2 h when under 5 min | Top up to 24 h when under 30 min |
| On Wi-Fi | Shares only while charging, up to 1 Mbps | Shares unless battery under 30%, up to 4 Mbps | Always shares, no speed limit |
| On mobile data | Downloads up to 100 MB a day; never shares | Up to 500 MB a day; never shares unless allowed | No daily limit; never shares unless allowed |
| Connections, memory, allowance | 4, 24 MB, 1 GB; finds peers but doesn't announce | 8, 64 MB, 4 GB; announces while sharing | 24, 192 MB, 10 GB; always announces |

## Data and sharing states

![](screens/data-sharing-states.png)

| State | Shows |
|---|---|
| Light, Generous | Their What it does cards |
| Auto's reasons | The chip Auto shows, and why: `MESH · LIGHT · battery 18%` (under 20%, not charging), `MESH · LIGHT · phone warm`, `MESH · BALANCED · Wi-Fi`, `MESH · GENEROUS · charging` (Wi-Fi and charging), `MESH · DATA SAVER` (no sharing on mobile data). Shown under the profile buttons and logged as an event when Auto changes profile. |
| Moving between networks | A toast: `Moved to mobile data: sharing stopped. Downloads carry on, up to 380 MB more today.` Back on Wi-Fi, sharing resumes by itself; every byte is counted against the network it used. |
| Share on mobile data? | A sheet before opting in: why it costs paid data, a daily cap on a **log scale** from 10 MB to 1 GB (default 50 MB), that it stops at the cap until midnight, and that Data Saver always wins. `Allow up to 50 MB a day`, Cancel. |
| Safety floors | No setting can starve playback: always at least 30 s ahead, one connection, and the station's servers as fallback. |

## Data and sharing: advanced

![](screens/data-sharing-advanced.png)

Every engine setting from `docs/pears-spike-design.md` §6, with what it costs. Opens from Data and sharing › Advanced. Each row: name, value top right (mono), the control, one plain sentence on what it does and what it costs.

| Element | Shows | Status |
|---|---|---|
| Profile | `Auto · Balanced now`, and `Change any setting below and the profile becomes Custom` | later |
| Cost of these settings · a day | Battery, Wi-Fi data, Mobile data, Memory, Storage. Each: PREDICTED (outlined bar) and TODAY (a line, real figures). Predicted comes from this phone's own last 7 days. A line and its figure go amber when today runs more than 25% over. Updates while dragging. | later |
| AUTO | Low battery line (10 to 50%, 20%; Auto leaves Light 10 points higher); Auto may pick Generous (on); Generous only while charging (on); Hot phone: Moderate or Severe (Severe) | later |
| DOWNLOADING | Keep ahead: a two-thumb range on a log scale, 30 s to 24 h (5 min → 2 h). Low thumb = refill point, high thumb = refill to. | later |
| ON WI-FI | Share on Wi-Fi: Off, Charging, Over 30%, Always (Over 30%). Upload speed limit, log, 0.25 Mbps to no limit (4 Mbps) | later |
| ON MOBILE DATA | Download limit a day, log, 10 MB to no limit (500 MB). Share on mobile data (off; turning on opens the daily-cap sheet) | later |
| CONNECTIONS, MEMORY, STORAGE | Connections, log₂, 2 to 32 (8). Be findable: Never, While sharing, Always (While sharing; this is DHT announce). Memory, log, 16 to 256 MB (64). Sharing allowance, 0 to 20 GB (4) | later |
| Can't go lower | The floors: 30 s ahead, one connection, station servers; no setting touches the timing | |

Values shown are Balanced's. Every slider snaps to the steps on its tick labels and reads its value aloud (`aria-valuetext`).

## Data and sharing: advanced states

![](screens/data-sharing-advanced-states.png)

| State | Shows |
|---|---|
| Custom | Changing any setting adds a fifth profile button, **Custom**, and selects it. Auto stops choosing. Changed rows get an amber dot and `Changed from 8 (Balanced)`. `Start again from Balanced` resets. Tapping another profile drops Custom, with a 10 s Undo toast. |
| While dragging | A before → after box under the control for each cost that moves: `Storage ≤ 4 GB → ≤ 4.3 GB`, `Battery ≈ 4% → ≈ 3.5%`. |
| Running over the prediction | The amber line, `Battery is 75% over the prediction today`, the likely cause, and one suggested change as a button (`Try 8 connections`). Brocast never changes settings by itself here. |
| Not enough history yet | First day on a phone: predictions use a typical phone and say so: `≈ 4% (typical phone; yours from tomorrow)`. |

## Block provenance

![](screens/block-provenance.png)

Tap any block tile on Buffer (near zone, 44 px target including its column) and a sheet rises. Summary first, every field one tap down. Fed by `blockInfo` (`docs/engine-api.md` §6, pears-spike branch). The selected tile gets a white ring; tap another tile to switch.

| Element | Shows | Source |
|---|---|---|
| Eyebrow | `BLOCK · +8 s · PLAYS 14:32:15` | `g`, flowtime |
| Title | `From <nym>, a listener`, or `From the station` | `from`, `peer` → nym |
| Chips | route, time, size, `✓ verified` (accent) | `via`, `ms`, `bytes`, `verified` |
| Route | Sender → you. Listener: rounded pill; station: solid tile, matching Buffer's tiles. Line labelled `<route> · <ms>`. Relayed: dashed line through a padlock box, `blind relay · can't read it`. Routes: `same Wi-Fi` (lan), `direct`, `hole-punched`, `relayed`. | `via`, `ms` |
| Why you can trust it | A chain of five ticked steps: Station key (`ed25519 7c2e…19ab`, built into the app), Signed tree (signature ✓, length), Proof (nodes, bytes), This block (BLAKE2b, size), Plays (flowtime). One plain sentence each. | `signedBy`, `treeLength`, `proof`, hash, `g` |
| Footnote | `Brocast never keeps a block that fails this check…` | |
| All details | Expands to every field with its engine name in small mono under it: sender's key, kind, route, asked → verified, size in bytes, set and second, transport block, proof, signed by, tree length | `blockInfo` |

There is no "unverified" state to design: an unverified block is never stored. Station blocks get the same chain ("the station gets no shortcut"). Played blocks can't be tapped (they're consumed). Reduced motion: the sheet fades instead of rising.

## Data log

![](screens/data-ledger.png)

Every byte by the network it went over. Opens from Data and sharing › Data log. Today or This month (segmented; resets at local midnight and on the 1st). Fed by `ledger`.

| Element | Shows | Source |
|---|---|---|
| Totals | DOWNLOADED `1.53 GB` `≈ 21 h of music`; SHARED (accent) `1.20 GB` `≈ 17 listening hours given`. Hours at 72 MB an hour (160 kbps). | `ledger.today.*` |
| By network | Wi-Fi and Mobile data cards, the current one with `● YOU'RE ON IT`. ↓ down (solid bar) and ↑ shared (outline bar), same scale in both. Mobile: `Never uses your mobile data to share.` while off, and what's left of today's cap. | `ledger.today.wifi`, `.metered`, `network.kind` |
| Where the bytes went | Music downloaded, Music shared, Proof and protocol (% and MB), Duplicate blocks (% and MB, with why), Finding peers (MB). One plain line each. | `downBytes`, `upBytes`, `overheadPct`, `duplicatePct`, `dhtBytes` |
| Month so far | Day bars: downloaded above the line (Wi-Fi accent, mobile grey stacked on top), shared below as outlines. Today framed. Days to come as dots. Totals top right; mobile total in words under it. Tap a day for its lines. | `ledger.month`, daily history |

This month view: the same cards and lines for the month, chart unchanged.

## Identity wizard (first run)

From `docs/keys.md` (pears-spike branch). Runs once, before First use · sharing. Six steps with a segmented progress bar and `YOUR IDENTITY · n OF 6 · STEP` at the top. Fed by `makeSeed`'s `report`: source names and byte counts only, never values. No Pears name or logo.

| Step | Screen | Shows |
|---|---|---|
| 1 Welcome | ![](screens/id-welcome.png) | Key glyph; `Your phone makes its own identity.`; no account, email or server; key never leaves the phone. Three ticked lines (name from your key, everything signed, ~10 s). Live line `Already gathering: N sources while you read` (sensors sample during this screen). Start. |
| 2 Gathering | ![](screens/id-gather.png) | Big counts: sources (ok + gathering) and KB of raw noise (`raw noise, not key size`). Groups MACHINE · ALWAYS USED, SENSORS · 3 s EACH, OTHER, each with `n of m`. One 36 px row per source: tick / spinner / ✕, plain name, engine id in small mono, bytes. Dropped rows struck through: `dropped · stuck at 5.0 cm`, `dropped · no events`. Sensors the phone lacks aren't listed. The list grows to any length (15 to 25 typical) and scrolls; Next stays pinned. Camera and microphone: an Add card. |
| 3 Add yours | ![](screens/id-own-random.png) | `OPTIONAL · Your key is already safe without this`. Scribble or Move the phone. Scribble pad shows a fading trail. `Added  512 touch points · 6.1 KB`. Never a bit count. Skip / Add it and mix. |
| 4 Mixing | ![](screens/id-mix.png) | Source chips (dropped ones dim with ✕) → `Mixed with keyed BLAKE2b` → 32 cells `Your 32-byte seed · shown as cells, never as values` → Ed25519, X25519 (same key), Storage key, Your name. `✓ Seed made and locked in the security chip`. **How this works** (expandable): strongest source wins; never from you alone; everything from the seed by hashing; clamping, and why the seed isn't touched; stored. |
| 5 Your name | ![](screens/id-nym.png) | Nym large on its colour, `key e4a107c9…` (first 8 hex). One line on why it's verifiably yours. Shuffle (keeps the key). Same-name rule: 4 hex digits shown. Keep this name. |
| 6 Back up | ![](screens/id-backup.png) | Listener: `OPTIONAL`; what losing the phone costs (only a new name); Skip for now / Show my words. Then straight to First use · sharing. |

### Identity · back up states

![](screens/id-backup-states.png)

| State | Shows |
|---|---|
| Words (1 of 2) | 24 words in a 3-column numbered grid, `BROCAST RECOVERY WORDS · NOT A CRYPTO WALLET` in amber, warning (anyone with them is you; never into a website or wallet). `FLAG_SECURE`: no screenshots. I wrote them down. |
| Seeder | `RECOMMENDED` chip; why (peers know the computer by its key). Skip needs a second tap. |
| Publisher | `REQUIRED` chip; check 2 of 2: three random word positions, each field ticks when right; Finish disabled until all three match. No Skip. |

### Identity · gathering states

![](screens/id-gather-states.png)

| State | Shows |
|---|---|
| Camera and microphone | Before the prompt, one line on what's taken (cover the lens; 1 s of room noise, low bits, nothing kept, music not paused). Then Android's prompt. Each becomes a row. |
| Machine source fault | `STOPPED · MACHINE SOURCE FAULT` in red, the faulty row with ▲ and the fault (`repeated bytes`), why sensors are dropped but this stops it. Send details / Try again. Also covers `NEED_MACHINE_SOURCE`. |
| Privacy mode | GNSS, Wi-Fi and Bluetooth rows shown with a dash, `not used: Privacy mode` (not struck through: not a fault). |
| Few sensors | `6 sources · 96 KB  ✓ enough`. The screen never says weak. |

### Identity · desktop seeder

![](screens/id-desktop.png)

The same six steps as a left rail, the step in the middle, sources on the right. Gathering: a mouse-and-typing pad (`Only the timing is used, never the keys`; `1,204 moves · 37 keys · 3.4 KB`). Sources: system generator, engine, CPU and disk timing jitter, battery (laptops), mouse timing, key timing; microphone and webcam opt-in from the browser control page with the browser's prompt. The browser control page uses the same layout.

## Beat counter states

![](screens/beat-states.png)

One bar as it plays (beats 1, 2, 4), then: working out the beats, no steady beat, tempo change, new set, reduced motion. Rules are in the Now playing table.

## Kept

![](screens/kept.png)

Opens from the Kept bookmark on Now playing's artist photo (user, 7 Nov). Everything whole and verified on this phone (`library.sets[].state = built`; in the beta, everything is kept), with what makes each one itself. `Archive ›` top right for the date-ordered list and storage.

| Element | Shows | Source | Status |
|---|---|---|---|
| Summary | KEPT count (and by kind), LISTENING total time (`all play offline`), STORAGE (of the Archive limit) | Library | now |
| Tempo map | One bar per item across its BPM range (low to high), thickness by length, a ring at the BPM it sits at most, name beside it. A two-handle range filters the list (`116–126 BPM · 4 of 5`); items outside dim to 32%. Items with no steady tempo aren't on the map. Two taps clear it. Bars still being analysed are dashed. | SetBeats per item | later |
| Sort | Recent (kept date), BPM, Length, Artist | | |
| Legend | energy, tempo, track change | | |
| Long names | A name that doesn't fit on one line waits 1.5 s, scrolls left at 30 px/s with faded edges, loops with a 40 px gap, pauses under a finger, stops after 3 loops until next on screen. Reduced motion: ellipsis; full name on the opened card. Same for track names (user, 8 Nov). |
| Card | Artist thumbnail (56 px; photo at its focus point, or initials on a tinted tile), title, `artist · set, 14 tracks`, mono `1:52:10 · 118–124 BPM · 135 MB`, bookmark (44 px). Under it the **fingerprint**: the whole file's energy as a band (waveform summary), its tempo as a white line (beat grid), track changes as ticks (cue list). Footer `✓ verified · plays offline · kept 7 Nov`, or `● Playing now · track 9 of 14` in accent. | File record, waveform summary, SetBeats, cue list | later |
| Still finishing | A dashed row: `1 still finishing: Salt Lines · Kept, 62% built. Shows here once whole and verified.` | Library | now |

## Kept states

![](screens/kept-states.png)

| State | Shows |
|---|---|
| Getting here | The bookmark on the photo is a 44 px target overlapping its corner; the rest of the photo still opens it full screen. |
| A set, opened | Tap a card: 72 px thumbnail, a 72 px fingerprint with numbered track lines and the BPM range at its edge (drag along it to scrub), KEY · PEAK · LOUDNESS · KEPT, the track list (number, start time, title, track artist, BPM, length; the first 5, then `9 more tracks`), Replay · not synced (as Archive), Unkeep. Tap a track to replay from it. |
| No track list yet | Fingerprint without ticks, `TRACK LIST NOT PUBLISHED YET`, and why. |
| Beats still being worked out | `BPM: working out, 40%`; dashed bar on the tempo map; no tempo line. |
| Unkeep (after the beta) | Toast with Undo: back to rolling storage, deleted when space is needed. |
| Empty | Dashed tile and one line: items appear once whole and verified. |

KEY and LOUDNESS need analysis that doesn't exist yet; hide them until it does.

## Track ID review (station, desktop)

![](screens/track-id-review.png)

For the ShazamKit trial and, if it works, adding each new set (backlog). Runs where ShazamKit runs (a Mac or an Android device), never on listeners' phones. 1440 wide.

| Element | Shows |
|---|---|
| Header | `STATION · NEW SET · TRACK LIST`; right: the run (`ShazamKit · 673 windows of 10 s · own catalog: 41 tracks`). |
| Set | Thumbnail, title, artist · kind · length · BPM range; counts: matched (accent), named by you (white), ID · unknown (amber), blend to check (purple). |
| Lanes, one time axis | ENERGY · BPM (the set's fingerprint); EACH WINDOW (one bar per 10 s window: accent height = match confidence, grey = no match, purple = two matches); TRACKS (segments, brighter = surer; unknown hatched amber; blend purple; named by a person grey-white; selected = white outline). |
| Table | #, start, title (`ID` in amber when unknown), artist, source (Shazam / Own catalog / Person / `ID · unknown` / `blend · 2 matches`), match %, action (✓, `name it`, `split`). The selected row is outlined. |
| Side panel | The selected segment: times and length, why it's unknown, a player over its fingerprint, Title, Artist (picked from the artist list, chips for each artist plus `+ new artist`), Save, **Keep as ID**, Split here. |
| Footer | What's left; Save draft; **Publish track list · signed** (signed with the station key), disabled until every blend is split or merged. IDs may be published. |

## Track names on the phone

![](screens/track-id-states.png)

| State | Shows |
|---|---|
| Unnamed track playing | Title `ID` with an amber `UNNAMED` tag, `artist · set`. Lock screen and notification: `ID · artist`. |
| Kept track list | ID rows: `ID` in amber, `unnamed`, the set's artist, BPM and length still shown. Footer credit: `Track names identified with Shazam and checked by the station. 2 tracks unnamed.` |
| Buffer Up next | `ID` in amber, `artist · track 6 · BPM`. |
| Named later | The next catalog edition carries the name; it updates everywhere, and the event log says `Track 6 of Ridge Line is now named: Firn`. |
| No track list | The set's name is the title; Buffer has no track lines. |

Shazam credit wording and logo follow Apple's ShazamKit terms, checked in the trial.

## Camera test card

| Setup | Between flashes | Flash frame | Rules |
|---|---|---|---|
| ![](screens/test-card-setup.png) | ![](screens/test-card-dark.png) | ![](screens/test-card-flash.png) | ![](screens/test-card-rules.png) |

User, 7 Nov: a full-screen card filmed by a third phone (slow motion if it can) to time each phone's screen flash and sound. Entry: Settings › Calibration › a row `Camera test card · film phones side by side`.

**Setup:** Label (L, R, A, B, Name; huge on the card), Channel (Left, Stereo, Right; the home screen's channel), Flash on (Every beat, Beat 1 only, Every second), Click (on: 10 ms tone burst). An amber warning about bright flashes; filming tips; Start test card.

**The card**, 390 × 844, nothing moves between flashes:

| Element | Shows |
|---|---|
| Corners (11 px mono, 40% white/black) | `LEFT · CLICK 2 kHz` and `nym · 4 hex` |
| Label | 300 px bold, centred top (`L`) |
| Flowtime | 46 px mono, to the millisecond, the time **of the last flash** (`21:33:07.258`); changes only at a flash |
| Beat line | `FLOWTIME · UK · BEAT 1 · BAR 213`, or `NO BEAT · SECOND` |
| Code | 10 blocks of 30 px: two references (on, off), then 8 bits of the flowtime second mod 256, most significant first; `CODE 19 · 00010011 · second mod 256` under it |
| Leave hint | `Hold 2 s anywhere to leave` |

| Rule | Detail |
|---|---|
| Between flashes | Pure black, white content. |
| Flash | Whole screen white for 2 display frames (≈33 ms at 60 Hz, 17 ms at 120 Hz), content in black; scheduled to the display's presentation time for the beat (Choreographer), not draw time. |
| Click | 10 ms burst at flowtime + output lag. Left 2 kHz, Right 3 kHz, Stereo: 2 kHz left ear and 3 kHz right. |
| Rate cap | Never more than 3 flashes a second: above 180 BPM, every other beat. |
| No flashing setting | Stays on unless turned off for this test; it turns itself back on when the card closes. |
| Screen | Full brightness, kept on, system bars hidden. Taps do nothing; hold 2 s (a ring fills) to leave. |
| Out of sync | The corner shows `OUT OF SYNC ±41 ms` in amber; the card keeps going so the video records it. |

## Stations

| Directory | Station page | States |
|---|---|---|
| ![](screens/stations.png) | ![](screens/station-page.png) | ![](screens/station-states.png) |

Your 13:48 ASK; design §11a: every station is a public key, global, no local-only mode; a phone can follow any number.

**Entry:** on Now playing the station name becomes its own header line (`Brocast Radio ▾`, 15 px bold) under your nym, and opens Stations. The listener count line under it still opens Swarm. (Applied to Now playing in hand-off 50.)

| Stations element | Shows |
|---|---|
| Intro | Global, in sync, the clock doesn't change when you switch. |
| NOW | The current station, accent border: tile (initials on its colour until stations have art), name, ✓ if listed, now playing with BPM, `≈ 1.2 M listening · you're here`. |
| FOLLOWING | Followed stations, same row; tap to switch. |
| DIRECTORY | Search (stations, artists, tags), tag chips, rows with Follow. Footer: `Listed: in Brocast's signed directory, 48 stations. The tick means the name belongs to that key.` |
| ADD ANY STATION | Scan a station code; Paste a station link. Unlisted stations show their key instead of a tick. |

| Station page | Shows |
|---|---|
| Header | 84 px tile, name, ✓, tagline, tags; Listen now; Following |
| On now | Artist photo, title, artist · set · track n of m, BPM, ends in |
| Figures | LISTENING (≈, ±3%), SHARING (phones passing it on), AHEAD (published) |
| Next 12 hours | Schedule blocks from now, the current one in accent; `same moment for everyone` |
| Who runs it | Operator line, listed date, station key in groups of 4 hex, one line on what the key means |
| On this phone | Following keeps schedule and next set ready; downloads ahead only for the station you're on |

| State | Shows |
|---|---|
| Switching | The old station plays until the new one has 5 s ready, then cuts over on the next flowtime second; progress `first blocks 3 of 5`. |
| Added by link | `NOT IN THE DIRECTORY` (amber), the claimed name in quotes, key, check-with-the-sender line; Listen / Cancel. |
| Name clash | `SAME NAME, DIFFERENT KEY` (red): the listed one with ✓ and its key; the other in quotes with its key in red; opened only from its own link. |
| Quiet | No sharers and no servers answering: greyed, `quiet`, last heard; tap retries; cached schedule says what should be on. |
| Offline | Only the current station plays (from what's downloaded ahead); others say `needs network`. |
| Share | QR plus `brocast://station/<key>`; carries the key, not the name. |

Needs: a signed directory (Brocast key) with name, tagline, tags, colour, operator, listed date per station key; per-station listener estimate and now-playing from each station's catalog.

## Sync view

| Screen | States |
|---|---|
| ![](screens/sync-view.png) | ![](screens/sync-view-states.png) |

Your 2 Nov notes (`ui/SyncScope.kt`). From Settings › Sync view. For checking two phones side by side **by eye and ear**; the camera test card is for exact numbers.

| Element | Shows |
|---|---|
| Header | Back, `L · 120 Hz` (this phone's channel and refresh rate) |
| Readout | Flowtime `21:33:07.382` (34 px mono), source and its error |
| Dial (300 px) | **Outer disc:** white sweeps clockwise from 12 o'clock once per flowtime second, accent hand, 10 ticks (100 ms each, 12 o'clock heavier). **Inner disc:** accent sweeps once per beat, following tempo, beat number in the middle. With no steady beat it shows `—` and waits at 12. |
| Dial choice | Seconds, Beats, Both (default), Line (full-screen line mode, below) |
| Flash and click at 0 | On by default: screen white 2 frames and a 5 ms tick at each second's 12 o'clock (test card pitches). The tick plays only when nothing else is playing; with music on, the music is the sound (built 8 Nov). |
| Nudges | Two boxes side by side, −10 −1 +1 +10. **Screen:** moves only the picture. **Audio:** amber border, `Changes what you hear. Not saved.` |
| Reading | `This phone, by your ears: 6 ms behind` (from the audio nudge's sign), Keep as calibration, Reset |

| State | Shows |
|---|---|
| Side by side | How to read two dials: the one whose hand hasn't reached 12 is behind; 3.6° per 10 ms, so 10 ms is the smallest gap to read by eye. |
| Audio nudged | Amber banner at the top: `Audio nudged +6 ms · this screen only`, Reset. |
| Leaving | Leaving always removes the audio nudge; a toast offers `Keep it` for 10 s. |
| Keep as calibration | Sheet: lag 182 → 188 ms, marked "adjusted by ear", with a caution. |
| No flashing on | Flash off and locked; the dial and click carry on. (The test card asks to turn No flashing off; Sync view doesn't.) |
| Getting time | `NTP · getting time`, dial waits at 12. Never "No clock yet". |
| Seeing a gap? | This phone's refresh rate and frame time, and `In its header` for the other phone (built 8 Nov: no link between phones); a gap under one frame of the slower screen may be the screens, not the sound; trust the clicks; link to the camera test card. |

## Outputs and headphones' names

![](screens/outputs.png)

| Element | Shows |
|---|---|
| Icons | Phone speaker, Wired headphones, USB-C adapter or DAC, Bluetooth headphones, Bluetooth earbuds, Bluetooth speaker, Other device. 24 px grid, 1.8 stroke, round ends, currentColor; used at 28, 16 and 12 px. |
| Output tile on Now playing | 12 px icon before the heading (`SPEAKER`, `HEADPHONES`, `USB-C`, `BLUETOOTH`, `OUTPUT`), the output's lag, and the device's name (plus codec for Bluetooth: `Sony WH-1000XM5 · LDAC`). Amber `Not calibrated` when that output has no lag yet. Without permission: `Bluetooth · name?`. |
| First Bluetooth headphones | Once, on Now playing (never at first launch): `Show your headphones' name?` with what it's for and what it isn't (doesn't look for other devices, not used to find listeners); Continue → Android's Nearby devices prompt; Not now. |
| Not allowed | Tile `Bluetooth · name?` opens Calibration, row `Show headphones' name` asks again; after a second refusal it opens app settings. Without the name, all Bluetooth headphones share one lag. |

## First listen

![](screens/first-listen.png)

From the Pears step 1 and 2 results (8 Nov): finding a station by key takes about 7.5 s on the public network, under 1 s on a LAN.

| Element | Shows |
|---|---|
| Card | Station tile, name, its key words; a ring with the elapsed time (`4.1 s · usually 7 to 8 s`). |
| Stages | `Finding the station` → `Getting the set list` → `First music arrived` (5 s ready, verified; playback starts here) → `Rest of the sets` (background, `41 of 66 MB`, usually 30 to 70 s on home Wi-Fi). Each ticks with its time; the current one spins; later ones are dim. Engine states: finding station, getting the set list, fetching, all sets held. |
| Playing, rest still coming | The card folds into Now playing at stage 3; stage 4 carries on in Buffer. Event log: `Started Brocast Radio in 7.4 s`, then `All sets held · 52 s`. |
| From memory | Cached record and set list tick at once (0.1 s, 0.3 s); only music is fetched, about 1 to 2 s. |
| Over 20 s | Amber box `Taking longer than usual · 23 s`, what's stuck, that the station's servers are being tried; Keep trying, Pick another station, What's happening? |
| Can't find it | After 60 s with no record: `Can't find Brocast Radio right now.` plus causes; keeps looking in the background and says when it appears. |

## Mesh moments

![](screens/mesh-moments.png)

| Moment | Shows |
|---|---|
| Station offline, playing from listeners | Now playing: accent (not amber) banner `Playing from listeners · The station is offline. 41 other listeners are carrying it, in sync.`, in place of the latest-event row; adds `since 21:02` after 10 min. Swarm: station as a dashed outline, `offline · 14 min`. Back: event log `The station is back. Listeners carried it for 14 min.` No toast. |
| Every link relayed | Swarm only, all links dashed, one quiet line: `All links go through relays on this network. Music and sync are fine; starting can be slower.` Not on Now playing. |
| Engine updates | Settings › About row `Engine`: `Up to date · checked 3 min ago`, `Update ready · waiting until the music stops` (amber), `Rolled back to 2.4.1 · the new version failed its check` (amber). Event log lines for updated, waiting and rolled back. Never mid-set, never a pop-up. |
| New identity (only if ever offered) | Warning sheet: new name and key, other phones treat it as a stranger for a while, music/settings/calibration stay, old name back only with its 24 words. `Make a new identity` in red outline; `Keep mine` primary. |
| Data in real terms | All data figures are data used (music + ~17% proofs and connections), with music time at 160 kbps: 500 MB ≈ 6 h, 50 MB ≈ 35 min, 10 MB ≈ 7 min. Battery stays "typical phone" until step 4. |

**Also changed:** Data and sharing (mobile: `uses up to 500 MB of data a day, about 6 h of music`; column `≈ 6 h of music`), the mobile cap sheet (`≈ 35 min of music a day. Real data…`), the network-switch toast (`about 4½ h of music`), Advanced's mobile limit help, the Data log (duplicates `29 MB · 1.9%`, asked of another after 1 s, usually 1–4%), Block provenance (`Asked` field; an "Asked twice" route example: `asked twice · first sender slow`), the station page (key words `tide · comet · basalt · ember` above the hex key), and Stations states (Key renewed: old and new key words, signed by the old key, followed automatically; and a key change not signed by the old key, treated as unlisted in red).

## Swarm with real numbers

![](screens/swarm-sparse.png)

The live mesh (8 Nov) is one station and zero to two listeners. These are the normal states for now.

| State | Shows |
|---|---|
| Only the station so far | Status `RECEIVING`. Station and you, larger and close together, one link; stats `1 · the station`, `41 kB/s · all from the station`, `— · no one to pass to`; centred `You're the first listener here.` and one line on what happens as others join. No empty orbit of grey dots. |
| You and one other | Status `SHARING`. Station, you, `3f9a`, links both ways; one line under the picture: `3f9a is also listening, directly connected.` |
| Same Wi-Fi | Path `lan`: the peer filled (accent 15%) with a small Wi-Fi mark, placed nearest you, link labelled `same Wi-Fi · 2 ms`. List path reads `same Wi-Fi`. Legend: same Wi-Fi, direct or hole-punched (solid), relayed (dashed). |
| Receive-only on mobile data | Status `RECEIVE-ONLY` with a **grey** dot (the user's rule, not a fault); links only inward; a row `Receive-only on mobile data · Nothing goes out, so it costs you only what you hear. Share on mobile data…` opens the Share-on-mobile-data sheet with its cap. FROM YOU `— · receive-only`. Data and sharing's mobile column says `Receive-only · never shares unless you allow it`. |
| Listener count wording | 0 others: `just you`; 1: `you and 1 other`; 2–9: `you and 4 others` (exact); 10–999: `≈ 12 listening`; 1,000+: `≈ 1.2 M listening`. `≈` only when it's an estimate. Header and Swarm alike. |
| Passed on | Until a daily ledger exists: `PASSED ON SINCE 09:14` (the app's start time), not "since the app started". Goal stays "today" (the Data log needs the same ledger). |
| Privacy proposal | Settings › Listening: `Use satellites` (GPS time only) and a separate `Be counted as a listener` (default on). Privacy mode (parked) would turn both off later. **For the user to decide.** |

## Mesh card states

![](screens/home-mesh.png)

Busy station, you and one other, only the station so far, receive-only on mobile data, station offline (replaces the separate banner from Mesh moments), starting (stage 2 of 4, elapsed).

**Settings › Listening (user, 8 Nov: split):** `Use satellites` now reads `GPS time only · your position stays on this phone` and no longer affects being counted. New row under it: `Be counted as a listener` (default on) `Adds you to the listener estimate · off: you still listen and share`. Privacy mode (parked) would later turn both off.

## Co-listener countries

![](screens/countries.png)

User, 8 Nov: show which countries co-listeners are in, **from IP addresses**, each phone opting in, **off until asked once**.

| Element | Shows |
|---|---|
| Swarm card `WHERE YOUR CO-LISTENERS ARE` | Under the stats: one row per country (ISO code chip, English name, bar, count), most first; a same-Wi-Fi note in accent; footer counts `3 not shown`, `1 unknown · relayed`; one line on where it comes from and that a VPN shows the VPN's country. Always "of the N listeners this phone is connected to". |
| Swarm listener list | New COUNTRY column: code chip, or `not shown` / `unknown` in muted mono. |
| Mesh card on Now playing | Fourth line `Countries` with up to five code chips. |
| Asked once | At the end of first listen: `Show your country to other listeners?` (what's shared: country from the address they already see; nothing more precise; VPN note; what Off means). `Show my country` / `Not now`. |
| Settings › Listening | `Show my country` (off by default) `Others may see it from your internet address · off by default`. |

| Rule | Detail |
|---|---|
| Consent | A phone's announcement carries its Show-my-country flag; others look it up only if set. |
| Lookup | On the phone, from a country table shipped with the app and updated over the mesh. No address goes to an outside service. |
| Relayed | The address is the relay's: `unknown`, never guessed; counted, not listed by country. |
| Scope | Only connected listeners; never a station-wide claim. |
| Few listeners | No minimum: countries show however few listeners are connected (user, 8 Nov). |

## Sync view · line mode

| Screen | States |
|---|---|
| ![](screens/sync-line.png) | ![](screens/sync-line-states.png) |

User, 8 Nov. Full screen, black. On each tick a 4 px white line leaves a dashed accent **start mark** and moves down at **0.2 mm per ms** (physical, from the screen's density; 10 ms = 2 mm) for 100 mm (500 ms), then waits at the end line for the next tick. Two phones lined up by their start marks show their time gap as a height gap; the phone behind has the higher line.

| Element | Shows |
|---|---|
| Top | Label (L/R/A/B as the test card), `BEAT 3 · 124 BPM`, `0.2 mm per ms · 10 ms = 2 mm`, `screen nudge 0 ms` |
| Start mark | Dashed accent across the screen, `START · align here` |
| Rulers | Both edges, every 10 ms (2 mm), longer at 50, labelled every 100 ms (0–500) |
| Line | 4 px white, `+232 ms` above it; a faint trail of the last 3 frames (25%, 12%, 6%) so frame steps (1.7 mm at 120 Hz, 3.3 mm at 60 Hz) don't read as gaps |
| End line | Grey at 100 mm, `500 ms · 100 mm · waits here for the next beat` |
| Bottom | `Hold 2 s to leave · tap for controls` |

| State | Shows |
|---|---|
| Controls (tap) | Tick: Each beat / Each second. **This phone's screen lag** −10 −1 +1 +10, value in amber when not 0; moves only this phone's line, never the sound; `Save +8 ms for this phone`, Reset. Saved per phone and applied to the dial too. |
| Card check | First time, and from controls: lay a bank or ID card (85.6 mm) along the screen from the start mark and drag the end mark to its far edge; `Reported 420 dpi · measured 428 dpi · +1.9%`; Use 428 dpi. Saved per phone. |
| No flashing | Doesn't apply: the line moves but never flashes. |

## Station upload page (desktop, SSH tunnel only)

| Running order | Publishing |
|---|---|
| ![](screens/admin-order.png) | ![](screens/admin-publish.png) |

User, 8 Nov: redesign the page; reorder sets; announce to listeners. 1440 wide, dark, three columns.

| Area | Shows |
|---|---|
| Left rail | `BROCAST RADIO · STATION`; Running order (6 sets), Upload (1 in progress), Artists (5 · 1 to confirm), Disk (41 GB free), **Colour** (a dot and the colour's name); footer: tunnel only, no login. |
| Running order | Title, `Live: edition 14 since 09:00 · loops every 7:54:53`. Table: drag handle, #, thumbnail, set, artist, length, plays (UK, for the next loop), status (`played` muted, `● on air` accent, `ready`), ⋯ (Move up / Move down / Move to…). The on-air set can't be moved. Moved rows: amber tint and `MOVED ↑`. |
| Draft bar | Amber, `DRAFT`: what changed and that nothing reaches listeners until published; Discard; **Publish order…** |
| Track order | `TRACK ORDER · LATER`: once sets have track lists, a set opens to its tracks and reorders the same way. |
| Upload | Drop zone (FLAC, WAV, MP3, up to 4 GB); file with three-step progress Uploaded → Converting % → Signing; Title, Artist (from the artist list; a new name held to confirm), Set name (optional), Goes (At the end of the order ▾). A finished upload joins the draft. |
| Disk | Bar: sets, this upload's need (accent), 3 GB kept free (hatched red); refused before starting if it wouldn't leave 3 GB. |
| News bulletin (user, 9 Nov) | `NEWS BULLETIN` card under Station colour, cyan: radio list **BBC World Service** (hourly · about 5 min · default; URL shown with the key masked), **NPR News Now** (`feeds.npr.org/500005/podcast.xml`), **None**. Top right: the live choice. Note: each phone fetches straight from the source; nothing through this server; changes reach phones with the next announcement. Rail gets **News · BBC World Service**. Full URLs: `comms/news-feeds.local.md` (gitignored). |
| Station colour | `STATION COLOUR` card under Artists: the current colour's dot and name, then the 21 swatches (7 × 3, 40 px, the current one ringed with a tick). Picking one opens the colour dialog (Station colour section). |
| Artists | Thumbnails, Open artists ›, confirm prompt (`"2 Lanes" on an upload: same as [Artist C]?` Yes / New artist). |

| Publishing | Shows |
|---|---|
| Dialog | Now (edition 14) → New (edition 15) side by side, moved set highlighted. **When it takes effect:** `When Overpass ends · 12:31` (default: next set boundary ≥ 10 min away, nothing cut off) or `At a set time` (cuts what's playing; earliest now + 10 min). **Message to listeners** (optional, 140 chars): shown on every phone until the change, then in the event log. `Publish · takes effect 12:31`. |
| Queued bar | Top of Running order: `QUEUED · Edition 15 takes effect at 12:31, in 29 m. Phones fetching it: 71% of those seen in the last hour.` Edit message, Change order, Cancel edition (red). |
| Rules | Change order before it starts → a new edition at the same time if still ≥ 10 min away, else the next boundary. Cancel withdraws it; phones drop it and say so. Last 10 min: locked. |

## Station colour

| Upload page | Phone |
|---|---|
| ![](screens/admin-colour.png) | ![](screens/station-colour.png) |

User, 8 Nov: a colour per station, like the lights on silent-disco headphones, set on the upload page. It **replaces the lime accent** on every listener's phone. 21 colours, all chosen to work with the dark design.

| Part | Rule |
|---|---|
| Palette | Lime `#C8FF4D` (default), Chartreuse `#DEFF5C`, Lemon `#F4F56A`, Pistachio `#B8F2A0`, Spring `#7DFF7A`, Mint `#6BFFB8`, Seafoam `#5CF2D0`, Ice `#A6E4FF`, Sky `#7CC8FF`, Bluebell `#86A8FF`, Hyacinth `#A2A6FF`, Lavender `#BCA8FF`, Purple `#A98BFF`, Violet `#C483FF`, Orchid `#DE8CFF`, Lilac `#E6B3FF`, Magenta `#FF7AE0`, Pink `#FF8FC8`, Bubblegum `#FFB0D9`, Blush `#FFC4CF`, Iris `#9E95FF`. Each is at least 7 : 1 against `#0A0C0F` (the dark text on filled buttons) and against the card colour. None is amber, red or the news cyan. |
| Dialog | Picking a swatch opens `Change the station colour to Violet?` with Now playing in the current colour and the new one side by side; **When**: Now (fades over 2 s on every phone; offline phones get it on reconnect) or At the next set; **Tell listeners**: `Brocast Radio is Violet now` for 4 s (on by default); the contrast figures; Cancel / Change to Violet (filled in the new colour). |
| What takes it | Everything accent today: beat cells, clock ring and FLOWTIME arc, constellation, in-sync pill, buttons, switches, links, mesh card, Kept highlights, lock-screen and notification accents. **Every tint is the station colour at an alpha** (past beats 22%, outlines 35–55%, glows 14–22%); today some boards hard-code `rgba(200,255,77,…)`, so make it one token. |
| What doesn't | Amber warnings and LIMIT, red errors, cyan news (the running-order card follows the station colour since 15 Nov), grey off/receive-only, white text. Status never depends on the colour alone. |
| Phone | A toast at the top of Now playing when it changes (dot, `Brocast Radio is Violet now`, `Set by the station · fades in over 2 s`). Stations list: a bar of each station's colour by its name; the one you're on says `LISTENING` in its colour. |
| Delivery | A field in the station's signed announcement, spread over the mesh like the running order, kept for offline. Missing or unknown: Lime. No flashing on: change is instant. Minimal level: only the beat cells and clock ring use it. |
| Colour per set (9 Nov) | Upload page running order gets a **COLOUR** column: a filled dot + name for a set with its own colour, a ring in the station colour + `Station` otherwise. Click opens a popover `Colour for Golden Hour Set` (times): `Use the station colour (Lime)`, the 21 swatches, a preview line (`Overpass ● → ● every phone changes on beat 1 of the first bar`). Goes into the draft like a move (`Golden Hour Set: Lemon`); live on Publish. Screen `screens/admin-set-colour.png`. |
| Set colour on phones | On **beat 1 of the new set's first bar**, as the sound reaches the ears, the accent fades to the set's colour over 2 s (No flashing: instant), so the crowd changes together. Set colour if it has one, else station colour; never changes the station colour. No toast. Coming up and Stations list show the set's colour dot; Kept tracks keep the colour of their set. |
| Station-wide change | Dialog option `At the next set` now reads `Sets with their own colour (Colour column in the running order) keep it.` |
| Later | No listener override: the point is that the crowd matches. |

## Swarm · listener details

| Sheet | States |
|---|---|
| ![](screens/swarm-peer.png) | ![](screens/swarm-peer-states.png) |

User, 8 Nov: tapping a peer on Swarm shows more about them, including their country (if available) and their nym.

| Part | Rule |
|---|---|
| Opens from | A listener node on the map (44 px target) or its row in the list. Node gets a white ring while open; map stays live. Tap another node to switch. Station nodes open a station sheet instead (name, station key ✓, to you, share, round trip; no nym, country or Block). |
| Sheet | Bottom sheet, half height, drag up for all, down or × to close; numbers update each second. |
| Header | Avatar (nym colour, animal initial), **nym** 19 px bold, `✓ verified` (accent) once their signature over the name checks out, else `checking name…`; `key 3f9a·c2e1…`. Same nym as another listener: 4 hex digits after it. No nym (older app): key as the title, `no name · older app`. |
| Numbers | Three tiles: To you (kB/s), From you (kB/s or —), Round trip (ms). |
| Rows | **Country**: flag emoji + name, `From their internet address, looked up on this phone. They allow it.`; same Wi-Fi: your country; `Not shown` (they keep Show my country off); `Unknown` when relayed (relay's address, never guessed) or not in the table. **Connection**: Direct / Hole-punched / Same Wi-Fi / Relayed via <key>, with since time. **Shared**: MB to you · from you, since they connected (as built). **Holding**: `62% of the library`, from their hello every 10 s; compared with yours (as built). **App**: version and engine. |
| Footer | `Their internet address is never shown. Only the country, and only if they allow it.` and **Block** (red outline): they can't connect to you and you take nothing from them; you still hear the station; undo: Settings › Delivery › **Blocked listeners** row (`1 blocked · they can't connect to you`, **Unblock all**; no per-listener list yet); no report sent. |
| They left | Header greyed, tiles `—` with `left 40 s ago`; sheet stays until closed; resumes if they return. |
| List rows (proposal) | Lead with avatar + nym, key and path underneath, flag if allowed, to-you rate, ›. |
| Data | Nym and its signature from their announcement; country from the bundled country table (only with their permission flag); link path, RTT, rates, holding from the engine. Never the IP address on screen. |

## News on the headphone button

| Now playing | Settings | States |
|---|---|---|
| ![](screens/news-now-playing.png) | ![](screens/news-settings.png) | ![](screens/news-states.png) |

User, 8 Nov: press play/pause on the headphones while listening → music fades to 20–30%, the latest hourly news bulletin plays over it, music fades back up. Needs internet. **On by default**; music level and fade speed in Settings. Brocast is non-commercial and open source.

| Part | Rule |
|---|---|
| Button | Media-session play/pause **while music plays**: soft two-note chime at once, then fetch (or use the ready one), fade down, play. Press during the bulletin: stop it, fade up. Brocast stopped: the button starts the music as before. Setting off: play/pause stops/starts as before. Next/previous do nothing. On-screen Stop always stops the music. |
| Volume | Music under the news: slider 0–50 %, default **25 %** (≈ −12 dB). Fade down: Quick 0.5 s / **Gentle 1.5 s** / Slow 3 s. Fade back up: Quick 0.5 s / **Gentle 2 s** / Slow 4 s. Equal-power curve. Music fades only once the bulletin is ready to play. |
| Sync | Only the music's gain changes; the set keeps its synced place, beat counter and clock carry on. |
| Card on Now playing | Under the track row, above the clock. Cyan (news colour) gradient, `NEWS · BBC WORLD SERVICE`, `23:00 bulletin`; waveform fills as it plays, `2:41 / 5:02`; `Press your headphone button to stop · music at 25%`; **Stop**. States: Getting (spinner, MB, `music stays up until it starts`), Playing, Ending (`Music coming back up · 2 s`), then it slides away. |
| Can't | No internet: toast `No news without internet`, low tone, music unchanged. No answer in 10 s: `News isn't answering right now`. Newest older than 2 h 30 m: treated as not answering; otherwise plays with its age (`21:00 · 2 h old`). |
| Settings › Listening › News on the headphone button | Row `On · BBC World Service · music to 25%` → page: switch (on), **News from** (Station's choice · default / NPR News Now / Your own feed: any podcast RSS), Music under the news slider, Fade down, Fade back up, **Get the next one ready on Wi-Fi** (on: fetch each new bulletin when published, ~3 MB/hour), Play 10 s preview, fade diagram, privacy line. |
| Sources (9 Nov) | **BBC World Service and NPR News Now are built into the app** as listener options, always shown, plus `Your own feed`. The station's choice (BBC by default, NPR or None) only pre-selects one and is marked `the station's choice`. Station chose None: `This station has no news · pick one below`. Station hasn't sent a choice yet: BBC. So "hasn't chosen yet" and "not set up on the station" no longer appear. The BBC URL (with its key) is baked in at build time from a gitignored file (see `comms/news-feeds.local.md`), never committed. |
| Finding the latest | On a press (or the Wi-Fi check), read the RSS, take the item with the **newest `pubDate`** (not just the first in the list), download its `<enclosure url>`; remember its `guid`: same guid as the cached copy → play that. Newer than 2 h 30 m required. Under the options: `Latest: 10:00 bulletin · 5:02` / `Found in the BBC feed at 10:04 · ready on this phone`. |
| Ads | Played as sent, never cut. |
| Privacy | `Your phone fetches the bulletin straight from the news service, which sees your internet address.` |

## Satellites · gesture hint

![](screens/satellites-hint.png)

User, 8 Nov: on first opening of Satellites, or the 3rd opening without using gestures, show an effect that prompts two-finger navigation.

| Part | Rule |
|---|---|
| When | Opening 1, always. Opening 3, only if openings 1–2 had no pinch and no two-finger tilt. Never after. An opening counts once the screen has been up 2 s in 3D. Opened in Flat: waits for the first switch to 3D. |
| Effect (4 s, played twice) | Scene dims 35 %. 0–0.4 s: two finger marks fade in (white ring, soft fill). 0.4–1.6 s: they spread with dashed arrows and the view really zooms out ~15 %; pill `Pinch to zoom`. 1.6–2.2 s: they come together, lower. 2.2–3.4 s: they slide up together and the view really tilts +17°; pill `Slide up or down to tilt`. 3.4–4 s: marks fade; view eases back exactly to where it was. No accent colour. |
| After | Caption under the box: two-ring icon, `Two fingers: pinch to zoom, slide to tilt · or use − +`, until the first two-finger gesture or 20 s. The orbit tour starts when the hint ends. |
| Stops | Any touch on the box: marks fade in 150 ms, the user's gesture takes over from the view on screen (no snap). |
| Reduce motion | Still card over the dimmed box: two finger marks, `Pinch to zoom · slide two fingers to tilt`, Got it. Same when-rules. |
| Screen readers | No animation; the box label gains `Pinch with two fingers to zoom, slide two fingers up or down to tilt, or use the zoom buttons.` once, on opening 1. |

## Earcup test · three runs and codecs

| Test and result | States |
|---|---|
| ![](screens/earcup-runs.png) | ![](screens/earcup-runs-states.png) |

From Claude Code's 2 Nov measurements: the codec changes the result by up to ~130 ms on one headset, and the spread only shows **between** runs.

| Part | Rule |
|---|---|
| Runs | The test runs **three times** back to back (~50 s): `Run 1 ✓ 93 ms later`, `Run 2 ● listening · 14 of 20 clicks`, `Run 3 ○ next`. A failed run (too quiet / noisy) is repeated once; two fails stop the test. `Quick test: one run (Unsteady at best)` link. |
| Result | Average of the runs, in words (`94 ms later`); confidence from the **spread** (max − min): Good ≤ 10 ms, Unsteady 10–30 ms or a single run, Try again > 30 ms. ± = half the spread. Dot strip: the three runs numbered, the band they span, `runs agree within 3.3 ms`, the average marked. |
| Codec | `[Headset name] · Bluetooth · AAC` chip on the test, result and Calibration header. Saved row reads `Saved for AAC`. Note: `Saved for AAC only…` |
| Saved per codec | On Calibration, under Sources: one row per codec (`AAC 114 ms ±1.7 IN USE`, `LDAC 18 ms late ±7.0 3 Nov`, `SBC — not tested`). The row matching the codec in use is used. |
| Codec changed | Sheet `Your headphones switched to LDAC`: with a saved LDAC value → **Use the LDAC value** / Test again (+ `Not now keeps the AAC value; sync may be off by about 110 ms`). With none → **Test now · about 50 s** / Not now, and `▲ MAY BE OFF` on the HEADPHONES tile until tested. |
| Reconnect note | Longer: each connection agrees a codec and buffer, each with its own delay; LDAC adaptive and SBC can drift; matters when sync sounds off, after a codec change or a new phone; Brocast keeps a value per codec and asks. |
| Later | Codec chip, per-codec rows and the codec-changed sheets wait until an ordinary app is confirmed able to read the codec. Until then: three runs, one saved value, the longer note. |

## Swarm · busy (8+ listeners)

![](screens/swarm-busy.png)

| Part | Rule |
|---|---|
| Up to 7 | All drawn, as now. |
| 8 or more | The 6 busiest (to-you + from-you, smoothed 10 s) plus one dashed **+N** node with their total rate. Same-Wi-Fi listeners always drawn; an open listener sheet keeps its node. |
| Lines | Width and brightness follow rate; moving blocks only on the 3 busiest links. |
| +N | Tap scrolls to the list. Count changes without animation. |
| Swaps | Into the 6 only after 10 s busier; 400 ms cross-fade. |

## Buffer axis (9 Nov)

Labels only where there's room: `−5 s`, `+5 s`, `+10 s`, `1 m`, `1 h`, `24 h`; `10 m` keeps its tick without a label; `6 h` only when it's 40 px clear of `24 h`; no label within 24 px of the frontier line. The `FRONTIER +6 h 12 m` label sits on a dark backing so lines don't cross it. Canvas edits kept: Reduced steps at 10 Hz; Minimal shows no panel, the AHEAD tile only.

## Silent reactions

![](screens/reactions.png)

User, 9 Nov (mesh ideas). Six emoji, no text, nothing to moderate.

| Part | Rule |
|---|---|
| Tray | On Now playing under the mesh card: `REACT` and the top counts for the last minute (`🔥 1.4 k · 🙌 610 · last min`); six 48 px buttons (fire, hands up, love, wow, party, wave) with small counts. Rounded above 100. |
| Sending | Tap: ringed, the rest dim for 3 s (one every 3 s per phone); a soft tick on the next beat confirms. |
| Landing | Each reaction lands on the next beat 1 at the ear for everyone. On Swarm a ring and a small emoji float up from the sender's node (~1 s). |
| Travel | Small signed message (key, emoji, bar) on its own mesh channel, passed on at most 3 hops; phones sum per minute; no list of who sent what. Senders faster than 1 / 3 s ignored for a minute; Blocked listeners dropped. |
| Settings › Listening | Show reactions (on), Send reactions (on; off hides the tray). |
| Levels | No flashing / Reduce motion: counts only, nothing floats. Minimal: hidden. |

## Pass it on

![](screens/pass-it-on.png)

| Part | Rule |
|---|---|
| Giver | Kept › a set › Pass it on, or Now playing › ⋯ › Pass this set on: set header, a QR code (`brocast://pass/<station key>/<set>?via=<your key>`), `Let them scan this with Brocast`, `SIGNED BY BROCAST RADIO`. |
| Receiver | Brocast › Add › Scan: shows the set and who it's from (`SIGNED`) before anything downloads. Camera app opens Brocast. |
| Moving | Both phones: `Sending to Teal Plum Ibis` / `Getting it from Amber Fig Heron`, %, path (`Same Wi-Fi · straight between you`), rate, time left. |
| Done | `KEPT` · `Plays offline, in sync with the station when it's on air.` Every block checked against the station signature; withdrawn sets leave Kept too. |
| Can't connect | `CAN'T REACH THEIR PHONE`: join the same Wi-Fi or a hotspot; resumes where it stopped. |
| Rules | Only signed station sets held in full (and stations, via the existing Share a station). Same Wi-Fi/hotspot first, else internet (hole-punched); not on mobile data unless both allow it. Nearby holders also serve. |

## You kept people listening

![](screens/kept-people.png)

| Part | Rule |
|---|---|
| Swarm | Top of stats: `You kept 3 people listening for 2 h 10 m today` (big), explanation, this week's bars (today highlighted). |
| Mesh card | Third line `Helped 3 listeners · 2 h 10 m today` (replaces Passed on; bytes move to Swarm tiles). Not "Kept", which is the library. |
| Note | Optional, once a day after the first hour passed on, only while open: `You kept 3 people listening today`. Settings › Delivery › Thank-you notes. |
| Small numbers | 1 → `person`; minutes under an hour; none yet → a sentence, no zero; receive-only → hidden. |
| Counting | Listening time = audio bytes passed on and played ÷ bitrate, per listener. People = distinct keys with ≥ 60 s from you today. On this phone only, never named or sent. Needs the daily ledger (until then "since 09:14"). |

## New running order on the phone

![](screens/order-change.png)

| State | Shows |
|---|---|
| Until the change | In the latest-event row's place, **in the station colour (user, 15 Nov; was cyan)**, still news, not a warning: `RUNNING ORDER CHANGES · 12:31 · in 29 m`, the operator's message in quotes, `After Overpass: Meadow Hours (was Golden Hour Set) · ready on this phone ✓`. Minutes, then seconds in the last minute. |
| Notification | Once, at publish (if notifications are on and the app used in the last week). |
| Buffer up next | New next set with `new order · was Golden Hour Set` in the station colour (was cyan). |
| The switch | All phones on the same flowtime second; toast `New running order: Meadow Hours is on now.` (6 s). |
| Event log | Published (with message) and switched lines. |
| Away | On reconnect: `The running order changed at 12:31 while you were away.` |
| Called off | Card grey for 1 min: `The change at 12:31 was called off.` |

## Badge states

![](screens/badge-states.png)

| Badge | Mark and colour | When |
|---|---|---|
| IN SYNC ± | ● accent, glowing | GPS is in charge and the sync error is 5 ms or less (amber above) |
| HOLDING ± | ○ accent | The holdover clock is in charge. Turns amber by itself above 5 ms. |
| PRIVACY MODE ± | lock icon, neutral (`textSecondary`) | Satellites are off. Neutral at **any** error, with no fault words, no GPS banners and no prompts to turn satellites on. |
| INTERNET TIME ± | ▲ amber | Satellites are on but there's no GPS time yet |
| REJOINING | ▲ amber | A data gap longer than D, or a jump of more than 20 ms |
| SILENT · OVER LIMIT ± | ▲ amber, with offers | Over the event's limit. Offer what could help: **Sync from nearby phones** (**later**), and **Use satellites** if they're off. GPS is never required. |
| CLOCK CHECK FAILED | ✕ red (`danger`) | GPS and NTP differ by more than 50 ms |
| NOT IN SYNC | ✕ red | No stream while playing (there is always a time source) |
| STOPPED ± | ■ grey (`textMuted`), neutral outline | The listener has not pressed Play, or pressed Stop. Never red. The figure is the clock's own error and the source line reads `clock ready`. |
| DOWNLOADING n% | download arrow, neutral outline, with the time left | The set due now hasn't arrived; Play is disabled until it has |
| TIGHTENING chip | accent text | Under the badge, only when the tightening rule above holds |

## Stream gap · nudge control

![](screens/nudge-control.png)

| Element | Shows | Source | States and taps | Status |
|---|---|---|---|---|
| Held gap | The gap, large; why it exists (the event that moved flowtime); and flowtime's own error, labelled as separate | `NudgeControl.gapAt`, `EventLog` | | now |
| Auto / Manual | Segmented control | `NudgeControl.mode` | Auto by default | now |
| Period slider | Log scale from 1 s to 5 min. A marker shows the recommended period. The span below the rate limit is hatched. | `NudgeControl.periodS`, plus the recommended period | Manual only. Use a real slider with a value text for screen readers. | now |
| Time left, pitch change | Real time left, and the pitch change in % and cents | `secondsLeft`, `state.rate` | Updates while the gap closes | now |
| Preview | The gap falling to zero over the chosen period | Derived from the values above | | now |
| Go / Pause | Go starts closing the gap; it becomes Pause while closing | `NudgeControl` | | now |
| Jump now | Fixes the gap at once, with a short fade | `NudgeControl` | Secondary style | now |

## Event log

![](screens/event-log.png)

| Element | Shows | Source | States and taps | Status |
|---|---|---|---|---|
| Copy | The log as plain text, for support | `EventLog.recent(n)` | | now |
| Lane filter | All, Clock, Audio, Net, Output, Screen, each with its mark | `Lane` | Scrolls sideways; one chip selected at a time | now (Screen lane later) |
| Timeline scope | Five lanes of event marks over the sync-error trace, with a 5 ms line, for the last 15 min | `EventLog`, plus error history (**later**) | Tap a mark to select its row; pinch to zoom | later (marks now) |
| List | Time, lane tag, plain text; newest first; the selected row highlighted | `Event.utc`, `lane`, `text` | Text wraps; `--:--:--` with no time source | now |

Lane marks: clock ● accent, audio ■ #FFB547, net ▲ #5CE1FF, output ○ #B79CFF, screen ◆ #FF8FB1.

**Event wording** (the user's request, 3 Nov). Every event is one sentence in two parts: **what happened, with its size**, then a colon, then **what Brocast is doing about it** (or its result). Use the required terms, "This device" for the phone, the µs rule, and no internal names (no "underrun", "fit", "fetch", "NTP" in listener text; "internet time" instead). The same text shows in the latest-event row on Now playing, where it wraps.

| Lane | Example |
|---|---|
| Audio | `This device is rushing 18.2 ms: slowing-down playback over 60 s` |
| Audio | `This device is dragging 5.0 ms: catching-up playback over 20 s`, then `Caught up after 20 s: in step` |
| Audio | `Audio ran dry for 20 ms: played silence and stayed in step` |
| Clock | `GPS back after 41 s: timing tightened from ±11.4 ms to ±400 µs` |
| Clock | `GPS lost: holding time from the last fix, ±600 µs and growing` |
| Clock | `Time source changed from internet time to GPS: now ±400 µs` |
| Net | `Can't reach the station: connection timed out. Playing from downloads` |
| Net | `Station reachable again after 3 s: nothing was missed` |
| Output | `Output changed to Bluetooth "Earbuds": audio now sent 182 ms early` |
| Screen | `Screen dimmed to Reduced: phone warm, 39 °C. The music is unaffected` |

A repeated event within 10 s gets a count (`×3`) instead of new rows. The Copy action for support may add the internal detail (codes, field names) after each sentence.

## Time signals

![](screens/time-signals.png)

| Element | Shows | Source | Status |
|---|---|---|---|
| Sources field | GPS, HOLD and the NTP nodes sized by error, with the one in charge lit | `FlowTime.gps/ntp`, `chosen` | partly (one NTP server today) |
| Use satellites | The same switch as Now playing, with `Position stays on this phone · Off = Privacy mode` | `GpsTime.active` | now |
| Sky plot and legend | Satellite positions, constellation, signal strength | Counts only today | later (counts now) |
| NTP servers | Host, stratum, reference, round trip, offset from GPS | `NtpClient` (one server) | partly |
| Safety check | GPS vs NTP, and its age; PASSED or FAILED | `NtpClient.minusGpsUs` | now |


### Tap a source

![](screens/time-signals-sources.png)

The user's request (5 Nov): tapping a node in SOURCES shows what it is. Each node, its line and its label make one 44 px target. The tapped node gets a white ring and a sheet rises: the name and its state (`in charge`, `standing by`, `in use`, `discarded`), a plain definition, then live details. Tap another node to switch; swipe down or × to close. **Superseded in hand-off 52:** SOURCES is now a picture (below); the taps work the same on the satellites, the mast and the hourglass. Caption: `Tap the satellites, the mast or the hourglass to see what each is. Sunrise and sunset for where you are, worked out on this phone.`

| Node | Definition | Details |
|---|---|---|
| Flowtime | The shared clock every phone plays to: UK time, Teddington · Greenwich, following the most accurate source | Source in charge, error, hand-overs this session |
| GPS | Time from navigation satellites via this phone's GPS chip; the best a phone can get | Satellites used of seen, Gold or Silver, last fix, error; link to Satellites |
| Hold | This phone's own clock carrying on from the last satellite fix; takes over when GPS drops, error grows with time and temperature | Error now, growth rate, last fix, when internet time would take over; link to Satellites |
| Internet time server (NTP) | A time server over the internet; S1 is one step from an atomic clock; NPL is the UK's National Physical Laboratory | Server, stratum, reference, round trip, difference from GPS, error, in use or discarded |


### Sources as a picture (hand-off 52)

| Main | States |
|---|---|
| ![](screens/time-signals.png) | ![](screens/time-signals-scene.png) |

User, 9 Nov: the node diagram looked like a mesh with 4 nodes. Replace with a more accurate pictogram: a vastly exaggerated radio tower (Alexandra Palace style) for NTP, plus sunrise and sunset for the user's location.

| Part | Rule |
|---|---|
| Scene | 350 × 236, rounded. Sky gradient (day / night with stars and moon). Ground with a slight curve. **Sun** on a dotted arc from the sunrise end (left) to the sunset end (right), placed by the time of day (updates once a minute). Under the ground line: `↑ 06:59 SUNRISE` left, `↓ 16:56 SUNSET` right, warm yellow `#FFD27A`. |
| GPS | Four small satellites top left; lines to the phone. In charge: accent, solid, glow; otherwise grey, dashed. Label `GPS ±400 µs`. Tap opens Satellites. |
| NTP | **A tall lattice mast on a brick tower with arched windows** (Alexandra Palace-like), far too tall on purpose, aerials and three wave arcs on top. In charge: accent, waves glow, solid line; otherwise grey, dashed. Label `NTP ±5.5 ms` (best server). Tap scrolls to NTP servers. |
| Phone | FLOWTIME phone standing on the ground, centre, with a soft accent halo. **Hourglass** beside it = the phone's own clock (holdover), accent while holding. Label `HOLD ±600 µs`. Tap opens the holdover explanation. |
| Accuracy | Now in the labels, not in node size. |
| Sunrise / sunset | From this phone's position and date, on the phone (position never leaves it). Use satellites off: last known position, else the time zone's main city, with `approx.` Midnight sun / polar night: `Sun up all day` / `Sun doesn't rise today`. |
| Clock face | When internet time is in charge, the Now playing clock-face aerial becomes a mini mast (same symbol). |

## Calibration

![](screens/headphone-lag.png)

The user asked for calibration in Settings (2 Nov). It replaces the Headphone lag screen and keeps its file name (`headphone-lag`), so there is one home: the HEADPHONES tile, Settings › Listening › Calibration and the new-headphones prompt all open it. Accuracy figures on every Calibration screen are examples; nothing has been measured on phones yet, so the copy never promises a figure.

| Element | Shows | Source | Status |
|---|---|---|---|
| Route card | Output name and route (`Bluetooth · connected 26 min`), lag large (mono), ±, a source chip (`TABLE`, `EARCUP`, `HANDSHAKE` or `TYPED`) and when it was measured; for a handshake, the other phone's model | `Playout.track.routedDevice`, `Settings.lagMs`; the rest **later** | partly |
| Bluetooth note | Shown only on Bluetooth: its delay can change each time it connects, so a saved value may not hold | Route | now |
| Sources | One row each: Shared table, Earcup test, Two-phone test, Typed. Value, ±, and `IN USE` on the one in use; `not yet` where empty. | **later** | later |
| Which one is used | Typed, if set, overrides everything. Otherwise the most recent test (earcup or two-phone). Otherwise the table. Otherwise 0 ms ±40 (Not measured). | | later |
| Actions | `Earcup test · about 10 s` (primary), `Two-phone test`, and a `Type a value` link | | later |
| Mic note | The mic is on only during a test, and no audio leaves the phone | | |

**Applying a value:** a saved value takes effect when playback next starts, because lag is fixed for a run today. Tests stop playback, so there is no `Apply now` (Claude Code, 2 Nov).

**Sync error budget:** the Headphone lag bar uses the ± of the value in use (Typed counts as ±20 ms, Not measured as ±40 ms).

## Earcup test

![](screens/earcup-test.png)

The board shows the steps of one flow stacked; on the phone each is one screen.

| Step | Shows | Taps |
|---|---|---|
| 1 · Place the cup | A drawing of a cup held over the phone's mic; instructions; `Needs the mic for about 15 s. Nothing is recorded or sent. Playback stops during the test.` For a portable speaker: no cup, `put the phone right next to it, mic towards the speaker`. | Start. The system mic permission appears the first time. |
| 2 · Listening | Two stages, `Speaker clicks` then `Headphone clicks` (✓ done, ● now), a progress bar, clicks heard (`14 of 20`) and time left | Cancel |
| 3 · Result | See Earcup result | Save, Try again |
| Failures | ▲ `Too quiet`, ▲ `Too noisy`, ▲ `Readings disagree` (with the spread, `150–230 ms`), each with the fix in one line | Try again, Cancel. Nothing is saved. |

## Earcup result

![](screens/earcup-result.png)

Redesigned after a real run (Galaxy with ATH-M50xBT2) where `-19.7 ms ±4.0` and `-39.7 ms later than this phone's speaker` left the direction unclear. **Rule: no signs anywhere on this screen. Direction is always a word: later or earlier, early or late.**

| Element | Shows | Source |
|---|---|---|
| Eyebrow | Device's reported name · route (`[HEADSET NAME] · BLUETOOTH`); `SPEAKER` wording for a portable speaker | Output |
| Headline | `Your headphones play 182 ms later than the phone's speaker.` The number and direction word in accent, mono for the number | Measured gap: headphones minus speaker (mic) |
| Confidence | Words plus mark plus the ±: ● `GOOD` (± under 5 ms), ▲ `UNSTEADY` (5–15 ms), ✕ `TRY AGAIN` (over 15 ms) | ± = speaker's uncertainty + 1.0 + both legs' scatter. Thresholds are starting values. |
| Timeline | Two clicks on a time line, speaker then headphones, with an arrow from the speaker click to the headphone click and `182 ms later` under it. Gaps under 120 ms are drawn wider so the labels fit (schematic). | |
| What gets saved | Three labelled rows: `Phone speaker's own delay` (value, and where it comes from: `from the shared table for [Phone model]`, or `measured`), `Headphones vs speaker` (`182.0 ms later`, measured just now by the mic), `Saved delay for these headphones` (accent, bold). Then: `Brocast will send audio 202 ms early, so it reaches your ears on time.` | Saved = speaker's own + gap. A positive saved value reads `early`, a negative one `late`. |
| Mic check | Renamed from "ms from the output stamp": `How long after each headphone click left the phone the mic heard it. Good: one sharp peak. Several peaks or a flat line: try again.` Status `✓ ONE CLEAR PEAK`, or ▲ `SEVERAL PEAKS` / `NO CLEAR PEAK`. Plus the match plot. It is the mic's own measurement, not a cross-check. | Correlation by delay |
| Share this result | Switch, on by default, `Shared as [nym], with the device's own name and model` | Publishes to Hyperdrive under the listener key and nym (**later**, needs the Pears spike) |
| Applies | `Applies when playback next starts.` | |
| Buttons | Save (primary) and Try again. With ✕ TRY AGAIN: Try again only. | |

## Earcup result states

![](screens/earcup-result-states.png)

| State | Shows | Buttons |
|---|---|---|
| Unusual direction | ▲ amber `UNUSUAL RESULT`; `Your headphones played 39.7 ms earlier than the phone's speaker.`; the timeline reversed in amber; `Bluetooth headphones are almost always later. Press the cup flat over the mic and try again.`; then what saving would do (`Brocast would send audio 19.7 ms late`) | Try again (primary), Save anyway |
| Confidence | The three levels and what each allows: Good, Save is primary; Unsteady, Save allowed and Try again suggested; Try again, not saved or shared | |
| Share this result | Off by choice (`The result stays on this phone`); locked off in Privacy mode (parked); hidden for a failed test, because only passed tests publish | |
| Portable speaker | `Your speaker plays 145 ms later than the phone's own speaker.` Step 1 without a cup | |

## Two-phone test

![](screens/handshake-test.png)

| Step | Shows | Taps |
|---|---|---|
| 1 · Choose roles | `Measure this phone` (gets the result) or `Help another` (shows a code); place the phones side by side; both need GPS or internet time good enough | Start |
| 2 · Taking turns | A row of click dots (solid: this phone, outline: the other) filling in, and time left | Cancel |
| 3 · Swap the code | The helper shows a 6-digit code (`472 916`) and a QR code of it; the measuring phone has six boxes | Type the code or `Scan instead` |
| 4 · Result | Lag and ±, `HANDSHAKE` chip, the route, the other phone's model, and when it applies | Save, Try again |
| Failures | ✕ `Time not good enough` (with this phone's figure, and turn satellites on or wait), ▲ `Clicks not heard`, ▲ `Code doesn't match` | Try again |

The ±1 ms time threshold in the copy is a placeholder until the code side sets it. Whether Privacy mode allows this test is parked with the rest of Privacy mode.

## Calibration prompts

![](screens/calibration-prompts.png)

| Item | Shows | Taps |
|---|---|---|
| New headphones | A bottom sheet when an output with no saved value starts playing: name, that it may sound up to ±40 ms off, and the 10 s fix. Once per output. | Test now, Not now |
| Not in the shared table | `0 ms ±40 ms`, ▲ amber `NOT MEASURED`, and a line asking for a test | |
| Saved during playback | See Applying a value above | Apply now, Later |
| Typed (advanced) | A number field in ms, `± unknown`, and that it overrides every measured value until cleared | |
| Settings row | See Settings › LISTENING · Calibration | Opens Calibration |

## Test bench (prototype)

![](screens/test-bench.png)

This screen restyles today's test controls with the same data.

- **Locked while running:** Mode, Time source, Stream channel, Server, Tick pitch and Headphone lag.
- **Never locked:** Use satellites.
- **Status grid:**
  - OUTPUT: `Playout`
  - PLAYOUT: `Renderer`
  - GAP: `NudgeControl`
  - NTP: `NtpClient`
  - GPS: `GpsTime`, `FlowTime.gps.slope`
  - LOG: `Session.name`

## Notification, lock screen and quick settings

![](screens/notification-shade.png) ![](screens/lock-screen.png)

Android draws all three from one `MediaSession` and its media notification. The app supplies only the content below. Use Android's media style and don't design a custom notification layout. (The foreground service that keeps playback alive with the screen off is code; see `feedback.md`.)

| Slot | Content | Source | Updates |
|---|---|---|---|
| Title (`METADATA_KEY_TITLE`) | The track, for example `Sundown Tide`; falls back as in the Track names rule | Stream track metadata | At heard time (Track names rule) |
| Subtitle (`METADATA_KEY_ARTIST`) | `artist · set`, for example `Mara Okoye · Golden Hour Set` | Stream track metadata | At heard time |
| Album (`METADATA_KEY_ALBUM`) | Badge words, the ± figure and the source, for example `In sync ±3.2 ms · GPS`. Car and watch displays show it. | The badge state and sync error | Only under the redraw rule below |
| Artwork (`METADATA_KEY_ART`) | A 512 × 512 state tile, rendered by the app (`screens/notification-art.png`) | Badge state, ± figure | Only under the redraw rule |
| Playback state | `STATE_PLAYING` or `STATE_STOPPED`; no duration, so no seek bar | `Playout.state` | On change |
| Main button | Stop or Play. Play rejoins the live point at D; there's no pause. | | |
| Custom action 1 | **Use satellites:** icon on (Material Symbols `satellite_alt`) or off (the same icon crossed through). Label `Satellites on` or `Satellites off (Privacy mode)`. | `GpsTime.active` | On change |
| Content intent | Opens Now playing | | |

**Redraw rule:** update the album text and artwork only when the badge state changes, or when the ± figure moves a step (1, 2, 5, 10, 20 ms) and holds it for 10 s. Never update every second.

**Artwork tile:** a dark ground (`bg`), the tick ring, the meridian tick and the `TEDDINGTON · GREENWICH` bezel, a static arc, the state mark, the state word, and the ± figure. Use the state's colour from `tokens.color.status`. Keep everything that matters in the middle 60%, because Android crops it and lays a scrim over it. Privacy mode is neutral at any error. Not in sync has no arc.

**Lock screen:** no nudges to turn location on. If location isn't allowed yet, the satellites button opens the app after unlock to ask, and stays off until then.

## Test bench states

![](screens/test-bench-states.png)

| Part | Design |
|---|---|
| Run chip | STOPPED: an outline in `faint`, text in `textSecondary`, a square mark. RUNNING: an accent outline, a glowing dot, and elapsed `mm:ss`. |
| Start / Stop | START RUN: filled accent with dark text and a ▶. STOP RUN: a `text` outline with a ■. Both 52 high and full width. |
| Settings | 100% opacity and editable while stopped; 55% and locked while running. Use satellites is never locked. |
| Satellites switch, off | Track: a 1.5 px outline in `faint`; thumb: 18 px in `muted`, on the left. On: an accent track with a 22 px thumb in `bg`, on the right. The same on every screen. |
| Rate nudge row | A 48 px row: the mode chip (AUTO outlined in `faint`; MANUAL outlined and lettered in accent), the gap value in 14 px mono, two 11 px lines (`Dragging · Catching-up, 1.40 s` over `pitch +0.014%`; Manual and paused: `gap · paused` over `period 20 s`), then a chevron. No gap: the value reads `in step` in `muted`, with no small lines. Opens Nudge control. The same row appears on Now playing. |
| STREAM row | Stream mode only, after PLAYOUT: newest segment, seconds buffered, fetch errors, server−flowtime |
| Error lines | One extra line under the row, in `warn` with ▲, cut to one line. The **whole status row** (label, value and error line) is the tap target, at least 44 px tall. It opens the event log at that row's lane: OUTPUT opens AUDIO, NTP and STREAM open NET. The row always shows the latest error text. If the text changes while the error continues, the log adds a line (`still failing: …`). |
| Tightening | One line under the source detail in the flowtime card: `TIGHTENING` in accent, then `±from → ±to` in `muted` mono. Only under the tightening rule. |

---

## Screen levels

Each phone moves between levels automatically, based on heat, missed frames, underruns and battery. The level is always named on screen (`SCREEN · MINIMAL` in the screen's corner), along with the reason. Levels never change the audio.

| Level | Every screen |
|---|---|
| Full | As drawn |
| Reduced | No glows, no sweep, and no animated hand-overs. Clocks update to 0.1 s at 4 Hz, traces at 1 Hz. |
| Minimal | Pure black, text only, one update a second, no animation. The clock shows whole seconds, the badge is words, the event log is plain text, and the satellites switch stays. See `screens/now-playing-minimal.png`. |
| Off | Screen off. The notification and lock-screen player carry the state (see Notification, lock screen and quick settings). |

The light show follows its own rules. A screen level can reduce flashes but can never start the show without the listener's opt-in. The three-flashes limit and the "no flashing" setting always apply.

## Artist country flag (hand-off 56, user 15 Nov)
Boards: Station · artists and countries (upload page), Artist country on the phone. Screens: `admin-artists.png`, `artist-flag.png`, `now-playing.png`.

| Part | Spec |
|---|---|
| Data | Each artist entry gets `countries`: 0, 1 or 2 ISO 3166-1 alpha-2 codes, in the operator's order. Empty by default. Sent to phones with the artist's name and photo in the schedule. |
| Meaning | Where the artist is from, as they would say it. Not the label's country, not where they play. Someone who moved keeps their home country unless they say otherwise. Unknown stays empty: no flag is better than a wrong one. |
| Upload page · Artists | Table: photo, name (with a one-line note of where the country came from), **Country** (flag + name, or a dashed box + `Not set` in grey), spellings, sets. Clicking a country opens the picker. `Clear` removes it. |
| Upload page · new artist | When an upload's artist tag matches no entry, the New artist card asks Name, Photo, **Country · optional**. Picker: a search box that matches English names and two-letter codes (`de`, `fr`), results with flag, name and code; a "Used by your artists" group underneath. After one is chosen, a second box offers `second country` (duos and groups). Buttons Cancel / Add artist. |
| Phone · Now Playing box | The flag goes before the artist's name in the artist line, at the text size (14 px), one space after: `🇫🇷 [Artist A] · [Set name]`. Two countries: both flags, then the name. No country: nothing, no gap. Station shows with no artist: no flag. |
| Phone · artist photo full screen | Under the name: flag + country name (`🇫🇷 France`). |
| Screen levels | Full and Reduced: flag shown. Minimal: name only. Lock screen and notification: name only. |
| Accessibility | The flag is never shown alone on the upload page (always with the country name). On the phone the line reads "[Artist], from France, [set]": the flag is announced once, as the country name. |
| Flags | Platform emoji flags (regional-indicator pairs). Country names in English for now. |
| Existing artists | Researched 15 Nov; the names and sources are in `comms/artists.local.md` (not in git). Three of five found; two left empty for the operator. |

## Receiving box (hand-off 57, user 15 Nov)
Boards: Now playing · receiving, Receiving · states. Screens: `home-receiving.png`, `receiving-states.png`.

| Part | Spec |
|---|---|
| Where | Now Playing, directly under the clock, above the beat strip. Only while a set is arriving (the next set, a gap being filled, a kept set). Not for sending only: that stays in the Mesh card. Tap the block map: Where it came from (hand-off 58). Tap elsewhere: Swarm. |
| Box | Same card as Now Playing (`#12161B`, 14 px radius) with a `color-mix(in srgb, {{accent}} 35%, transparent)` border and a faint accent glow in the top-right corner (`radial-gradient`, accent 9%). |
| Header | Live dot (accent, soft halo) · `RECEIVING` in accent caps, under it `peer-to-peer · from 9 listeners` in grey. Right: rate `1.8 MB/s` (mono, 16 px) and a 44×18 sparkline of the last 60 s, accent line over a 14% fill. |
| Set line | Set name 15 px bold, `next · 12:31` grey, right `404 / 640 MB` mono. Several sets queued: the soonest, with `1 of 3` beside the name. |
| Block map | 32 × 5 squares (8 px, 2 px gap), one square per block in playing order, left to right then top to bottom. From a listener: accent 90%. From the station: grey `#8B95A1` 55%. Just arrived (last 2 s): near-white with an accent glow. On its way: dashed accent outline. Still needed: `#1A1F26`. Under it: a tick and `plays from here 12:31` at the left, `end 13:52` at the right (mono 8.5 px). If a set has more blocks than 160, each square stands for several and lights when all of them are in. |
| Listeners | The 3 sending most: avatar (initials in their source colour: blue `#3987e5`, orange `#d95926`, aqua `#199e70`, the same as Where it came from, hand-off 58), flag from their address (none if unknown), nym, Wi-Fi icon if on the same Wi-Fi, a rate bar (accent gradient) and kB/s. Then `The station · 12%` with a grey bar. Rows swap only after 10 s. Tap a row: that listener's blocks stay lit and the rest dim for 3 s; a second tap opens their Swarm sheet. |
| Footer | `✓ 101 blocks checked` (every block is hash-checked before it counts) · right `ready in ~2 min`. One line. |
| States | Finding listeners (station only, `looking for listeners…`); nobody near has it (grey dot, `from the station · no listeners yet`); a block fails its check (amber line: `1 block failed its check. Thrown away; fetching it from another listener.`, amber square in the map); paused on mobile data (grey `PAUSED`, map dimmed, `Change ›` to Data and sharing); ready (`READY`, `Every block checked · 87% came from 9 listeners`, folds away after 4 s). |
| Motion | Opens by pushing the beat strip down over 250 ms; folds to nothing over 300 ms. A landing block pops 40 %→100 % in 180 ms, flashes white and settles to accent over 600 ms. On-its-way outlines breathe. Map at most 4 redraws a second; rate once a second, smoothed over 5 s. Reduced motion: no pop, flash, breathing or halo pulse. |
| Minimal level | One line: `RECEIVING · Meadow Hours · 64% · 1.8 MB/s`. |
| Words | `peer-to-peer`, `listeners`, `the station`. Never the networking library's name. |

## Track and set names: no YouTube IDs (user 15 Nov)
Names must never show a YouTube video ID. A trailing ` [xxxxxxxxxxx]` (an 11-character ID of letters, digits, `-` and `_` in square brackets, as download tools add to file names) is removed from titles when a file is uploaded or its tags are read, and from every existing entry. Only that exact pattern at the end of a name is removed; other brackets (`[Live]`, `[Remix]`) stay.

## Where it came from (hand-off 58, user 15 Nov)
Boards: Where it came from, Where it came from · views. Screens: `block-sources.png`, `block-sources-views.png`.

| Part | Spec |
|---|---|
| Entry | Tap the block map in the Receiving box; **Where it came from** on a set in the Set list or Kept, and Settings › Where it came from (hand-off 63). Back returns to where you came from. Live while the set is still arriving. |
| Header | `WHERE IT CAME FROM` over the set name. Line: `4,860 blocks · 640 MB · one square is one second` (while arriving: `1,900 of 4,860 blocks · still arriving`). Hero: `92%` (34 px) `from 9 listeners, peer-to-peer`, then a 10 px stacked bar of the shares (2 px gaps, 3 px radius). |
| View switch | Segmented `Listener · Country · Route` (36 px tall). Recolours the map, bar and list. |
| Map | One square per second of the set, 60 to a row, so one row is one minute; a time label every 10 rows (`12:41`, mono 7.5 px). Squares 4.2 px with 0.9 px gaps. Missing: `#161A20`. |
| Colours | Max three named sources, fixed order: blue `#3987e5`, orange `#d95926`, aqua `#199e70` (validated for colour-blind separation on `#0A0C0F`). Everyone else: slate `#4A525C`. The station: grey `#8B95A1` with 45° stripes, so it reads without colour. Never the station accent (it could match a source). Listener view: top 3 listeners. Country: top 3 countries. Route: same Wi-Fi / across the internet / relayed, station striped. |
| List = legend | Under the map, one 44 px row per colour: swatch, flag + name (or group), sub-line (route, listener count, or what it means), block count, share. `6 other listeners` opens the full list. |
| Tap a source row | Its squares and bar segment stay lit, everything else drops to 18–25 %. Second tap: the listener's Swarm sheet. |
| Tap a square | White outline, card under that row: swatch, flag, nym, `plays 12:58:13 · 38 ms · ✓ checked`, `Proof ›` to the Block provenance sheet. Drag to scrub; the card follows. |
| Footer | `✓ Whoever sent it, every block was checked against the station's signature before it was kept. Tap a square for its proof.` |
| Data | Per set, the phone keeps which source sent each block (a 1-byte index into a small source table: key, nym, country at the time, route), about 5 kB a set. Kept with the set, deleted with it, never uploaded. |
| Words | `peer-to-peer`, `listeners`, `the station`. Never the networking library's name. |

## Your own station (hand-off 59, user 15 Nov)
Boards: Start a station, · key, · music, · running order, Publish your station, Your station · on air, Your station · states. Screens: `make-station*.png`, `my-station.png`. The example station "Pier Nine" (Orchid) is made up.

| Part | Spec |
|---|---|
| Entry | Stations › **Start a station** (row under Add any station). With a station, it's the first row in Stations with an ON AIR dot and opens Your station. One station per phone for now. |
| Steps | 4-step bar under Back: `1 · Name`, `2 · Key`, `3 · Music`, `4 · Order` (3 px bars, accent when done). Then Publish. Back keeps everything entered. |
| 1 · Name | Live preview of the Stations row. Name (required), one line (≤ 60 chars), tags (≤ 3, chips), station colour (the 21 swatches, 30 px), News on the button: BBC (default), NPR, None. Note: changes go out with the next edition. |
| 2 · Key | The key is made on the phone. Card: tile, four key words (2×2, mono, in the station colour), short key. Amber card: back up 24 words, can't skip; losing phone and words loses the station; anyone with the words can run it. `Show my 24 words`, then check words 7, 15, 22 (states board). Link: restore an existing station from its words. Same word list and checksum as the listener identity (docs/keys.md). |
| 3 · Music | Two sources: Files (MP3, M4A, FLAC, WAV, Opus) and the share sheet (Share › Brocast). One file = one set, 10 min to 6 h. Each row: title (YouTube ID removed, with a `video ID removed` tag), artist with flag, length and size, state (encoding % with bar, ready, needs artist). New artist card: name (matches existing as you type), country (optional), photo (optional). Footer: total length, ~MB vs free space, encoding note (72 MB/hour, pauses under 20% battery or 1 GB free). Refused: too short, not audio. |
| 4 · Order | Edition badge `DRAFT`. 24 h strip (first pass full, repeats at 40%). Rows: start time, colour bar, name, length, drag handle (lifted row: accent border + shadow). `Repeat to fill 24 hours` (on). Start time. Note: on air no sooner than 10 min after publishing plus fetch time; nothing goes out before then. |
| Publish | **(hand-off 60)** `Ready to publish`: preview row; `Before it goes out` (copies already kept stay kept; your phone's name and address never shown; anyone with the station key can publish as the station). `List it in Stations` switch, on by default: the listing goes into the mesh directory, signed by the station key, nobody approves it. No legal checkbox (user: legal is out of scope). `Publish <name>`. Then Share: QR (`brocast://station/<key>?n=<name>`), four words, Share link / Copy; the code never contains the key. — was: `You're the publisher` with a responsibility checkbox and `Ask to be listed`. |
| Your station | Tile, `ON AIR · YOUR STATION` dot in the station colour, edition and current set. Tiles: listening, sharing, share of blocks from you. **Who holds your sets**: per set, who has it (this phone, your computer, N listeners) as stacked dots; a set only on this phone is amber `Only on this phone` with advice. **Keep it on air**: share while charging on Wi-Fi (on), share on mobile data (off), last 24 h sent / battery. Your computer row (desktop seeder, docs/desktop-seeder.md). Links: running order, sets, name/colour/news, share, **co-hosts** (hand-off 60), back up words. |
| Nobody holds a set | Listener sees `[STATION] · WAITING`, `[Set] should be on now`, `Nobody who has it is online. It starts the moment someone is, at the right second.` Keep waiting / Another station. |
| Words | `your station`, `publish`, `listeners`, `peer-to-peer`. Never the networking library's name. |
| Directory (hand-off 60) | The directory is shared over the mesh (user, 15 Nov). Any station can list itself; each listing is signed by its station key; nobody approves listings. Same-named stations show their four key words. Stations footnote: `Listed: in the mesh directory, 48 stations. Any station can list itself; the tick means the listing is signed by that station's key.` |
| Co-hosts (hand-off 60) | User: "Users can share their private key." Your station › Co-hosts › **Add a co-host**: amber `This is the whole station` (co-host can publish, change the order, pass the key on; can't be taken back; removing means a new station). QR (key encrypted) + a 4-digit code the other phone types; works once, expires in 2 min, same room. Fallback: restore from the 24 words. Receiving phone: `Become a publisher of <name>?` with the four words to compare. List of handovers made from this phone only. |
| Co-host safety | Publishing needs the mesh: a phone must have the latest edition before it publishes (two phones appending to the same core would fork it). If another phone published meanwhile: `Edition 3 came from another phone` — your changes are rebased as a draft on top; Discard mine / Review. Offline: Publish disabled with the reason; draft kept. Station page lists editions with "from this phone" / "from another phone with the key". |

## Time signals on the beat (hand-off 61, user 15 Nov)
Boards: Time signals (scene now live), Time signals · on the beat. Screens: `time-signals.png`, `time-signals-beat.png`. The canvas boards animate (SVG); open them to watch at 124 BPM.

| Part | Spec |
|---|---|
| Every beat | A small pulse (near-white core `#F4FFE0`, accent halo) runs down each line of the source in charge (satellites, or the mast for internet time) and lands on the top of the phone exactly on the beat (eased in, leaves one beat earlier). The phone fills with accent at 55% and fades over the beat. The mast sends one expanding arc from its aerial (r 4→34 over a beat), accent at 90% when internet time leads, grey at 35% otherwise. |
| Beat 1 of each bar | An ellipse ring spreads from the phone across the ground (rx 12→150, ry 4→26, fades by 60% of the bar) and the phone's glow brightens to 35%. |
| Beat dots | The phone's single dot becomes four (1.3 px, 4 px apart), the current beat lit, like the beat counter. Label beside the phone: `BAR 212` / `124 BPM`. |
| Timing | Phase comes from flowtime and the set's beat grid (the same numbers as the BAR / BPM counter), not an animation timer. A beat-counter correction applies from the next bar. |
| No beat | Music stopped or not in sync: still picture, as before. Talk or no beat grid: one pulse a second, no ring, dots grey, label `NO BEAT · 1 s ticks`. Bars of 3–7 beats: dots follow the bar length. |
| Reduced motion | No travelling pulses, waves or rings; beat dots still step and the phone brightens slightly on beat 1. |
| Unchanged | The sun moves once a minute; accuracy stays in the labels. Caption: `Signals land on the beat: the clock that keeps everyone in time also keeps the bars. Tap the satellites, the mast or the hourglass to see what each is.` |

## Find a station (hand-off 62, user via Claude Code 15 Nov)
Boards: Find a station, Find a station · scan, Find a station · states; Now Playing (Main) header changed. Screens: `find-station*.png`, `now-playing.png`. Supersedes the Stations list (Stations board) as the way in; Station page and the switching/trust states stay.

| Part | Spec |
|---|---|
| Home header | Two rows. Row 1: **Settings** (top left), Time signals, Headphone lag, Archive (44 px squares), spacer, **Find** (top right). Row 2: nym caps, station name 17 px bold with a › (opens the station page), `≈ 1.2 M listening` (opens Swarm). Header grows 52 px. |
| Find button | 44 px tall: radar icon (two rings, a dot) + `Find`, 1.5 px station-colour border, 8% station-colour fill. Opens Find a station. |
| First start | Button filled in the station colour, dark icon and text; two rings pulse out from it every 1.6 s (0.8 s apart, scale to 1.45×1.9, fade); radar wedge sweeps in the icon. Tip below, white: `New: find more stations, or scan one from a friend's phone`. Stops for good on the first tap or the first time Find is opened. Reduced motion: filled + tip, no rings or sweep. |
| Screen | Back `Find a station`; tabs `On the mesh` / `Scan a code`. Radar card: 84 px radar (sweep turns every 3 s; each found station is a dot in its colour that brightens as the sweep passes), `23 stations on the mesh`, `Still looking · new ones appear as they're found`. Search, tag chips. Sections: NOW (current, accent border), FOLLOWING, ON THE MESH · N (most listened first; rows have **Listen**). Footnote: every listing is signed by its station's key; anyone can list; same names show four key words. |
| Scan a code | Camera at once (permission first time). Corner brackets in station colour, a scan line sweeping up and down. On a station code: frame snaps to the code, short buzz, sheet with tile, name (+ tick if listed), line, four key words in the station's colour, on now, a note (listed: words match its page; unlisted: compare the four words), **Follow** / **Listen now**. A set code: `That's a code for one set (…), not a station.` + `Open it in Pass it on`. |
| States | Searching (2 dots, `Looking on the mesh…`, skeleton rows; followed stations show at once). Nothing found (`No stations found yet`; can take a minute on a new network; suggest scanning). Offline (followed stations still show; scanning works on the same Wi-Fi or hotspot). Search no match: Clear search / Scan a code. |
| After picking | Switching card as before (current keeps playing until 5 s of the new station are ready, then cuts over on the next second, in sync). The app's colour fades to the new station's over 400 ms; toast `Now on <station> · in sync` with Undo for 6 s. |
| Words | `On the mesh`, `station code`, `listeners`. Never the networking library's name. |

## Set list (hand-off 63, user 15 Nov)
Boards: Set list, Set list · states; Now Playing (Main) updated. Screens: `set-list.png`, `set-list-states.png`, `now-playing.png`.

| Part | Spec |
|---|---|
| Button | Replaces the `LIBRARY` bar at the foot of the Now playing box: a 44 px button (`#161B21`, 1 px `#2A323C`, radius 10): list icon + `SET LIST` (12 px, bold, 0.12em), 3 px bar in the station colour (sets on this phone / all sets), `38 of 52`, chevron. Pressed `#1E242C`. Label: "Set list: 38 of 52 sets on this phone. Open the set list". Box grows 32 px. |
| Screen | Back `Now playing`; `SET LIST` over the station name; summary `38 of 52 sets on this phone · 3.9 GB`, bar in the station colour, one line on fetching. Tabs `Running order` / `All 52 sets`. |
| Running order | `Earlier today · N played since 09:00` (dashed, expands). NOW row (station-colour border and 7% tint, `NOW · ENDS 18:46`), then UP NEXT. Each row: start time (mono), 4 px set-colour bar, 44 px photo, set name, flag + artist, length · BPM, status: on this phone (station-colour check), arriving (ring filling with %), not yet (dashed ring, `by 23:44`). Footer: edition, loop length, when it starts again. Opens scrolled to Now. |
| All sets | A–Z, filters All / On this phone / Not yet. Sets not in today's order say so. |
| A set (tap) | Sheet: photo, name, flag + artist, plays at · length · BPM · tracks, on-phone line; actions Tracks, Keep, Pass it on, Where it came from. Nothing jumps the radio ahead. |
| Live | Arriving rings fill; when the order moves on, Now slides down a row (300 ms); a new edition updates in place. |
| Older boards | Now playing states still shows the old `LIBRARY · GB` row; Set list replaces it. |

## Receiving and Where it came from in Settings (hand-off 63, user 15 Nov)
Boards: Settings, Receiving (from Settings), Where it came from · pick a set. Screens: `settings.png`, `receiving-screen.png`, `where-from-pick.png`.

| Part | Spec |
|---|---|
| Settings rows | In DELIVERY, under Share with other listeners: **Receiving** (`● Meadow Hours arriving · 64% · 1.8 MB/s`, or `Nothing arriving`) and **Where it came from** (`Which listener sent each block of a set`). 60 px rows with ›. |
| Receiving screen | Back `Settings`; `PEER-TO-PEER` / `Receiving` + one line. The Receiving box (same as on Now playing, hand-off 57). QUEUED (next sets, `waiting`). ARRIVED RECENTLY: rows with photo, name, flag + artist, `arrived 17:02 · 9 listeners`, a mini block-map preview (10×4) and `91% listeners`; tap → Where it came from. Idle: `Nothing arriving right now` + when the next set is fetched. |
| Pick a set | Back `Settings`; `Where it came from` + one line; search; ARRIVING (live set, `64% here · still arriving` in station colour), ON THIS PHONE · NEWEST FIRST; same row style; tap → Where it came from for that set. |

## How to reach every screen (hand-off 64, user 15 Nov: "Check to ensure that all screens that we have designed have an intuitive UI pathway")
Checked every phone board's links on the canvas. Fixed in this hand-off: **bold**. States, rules and spec boards (…States, …Views, Badge/Beat/Buffer states, test cards' rules) aren't screens and are left out.

| Screen | Way in |
|---|---|
| Now playing | App start; Back from every top-level screen |
| Settings | Home header, top left |
| Time signals | Home header clock icon; tapping the clock or the sync detail on home |
| Time signals sources sheet | Tap a satellite, the mast or the hourglass on Time signals |
| Satellites (3D) | Satellites tile on home; Time signals › satellites |
| Headphone lag (Calibration) | Home header headphones icon; Settings › Calibration |
| Earcup test, Two-phone test, results | Calibration |
| Calibration prompts | Shown automatically (new output, drift) |
| Archive | Home header archive icon; Settings › Open archive |
| **Kept** | **KEPT pill in the Now playing box; Settings › Archive › Open Kept**; Archive |
| **Find a station** | Home header **Find**, top right (first start: pulsing) |
| **Find a station · scan** | **The Scan a code tab** (tabs are now links) |
| Station page | Home: station name ›; Find a station rows; scan sheet. **Back now returns to Find a station** |
| **Start a station (4 steps) and Publish** | **Find a station › Your own station › Start a station** (last row). Back links now say Find a station |
| **Your station · on air** | **Find a station: ON AIR · YOUR STATION row above Now when you run one** |
| Your station · co-host | Your station › Co-hosts |
| Set list | Now playing box › SET LIST |
| Set sheet (Tracks, Keep, Pass it on, Where it came from) | Tap a set in the Set list (and an item in Kept) |
| Pass it on | Set sheet › Pass it on; the receiver uses **Find › Scan a code** (board text fixed, was "Brocast › Add › Scan") |
| Receiving box | Home, under the clock, while a set arrives |
| Receiving (full screen) | Settings › Delivery › Receiving |
| Where it came from | Receiving box map; Settings › Where it came from (set picker); set sheet; Receiving screen › arrived recently |
| Block provenance | Tap a square in Where it came from › Proof; Buffer tiles |
| Swarm | Home: listening count; Mesh card; Receiving box |
| Swarm · listener details | Tap a listener on Swarm or a row in the Receiving box (second tap) |
| Co-listener countries, You kept people listening | Cards on Swarm |
| Buffer | Beat counter AHEAD tile on home |
| Event log | Latest-event row on home |
| Nudge control | Auto row on home |
| Artist photo | Photo in the Now playing box |
| **Sync view** | **Settings › Advanced › Sync view** (spec said so; the row was missing from the board) |
| Camera test card | Sync view states › test card |
| Stereo pair | Settings › Stereo pair |
| Data and sharing (+ Advanced, Data log) | Settings › Delivery › Data and sharing |
| News on the button | Settings › News on the headphone button |
| **Your name, Back up your key, Brocast on a computer** | **Settings › You** (new section). First start runs the Identity flow (Welcome → Back up) |
| First listen, First use: sharing | First start |
| Silent reactions | Tray on Now playing under the Mesh card (spec h53; not drawn on the Main board to keep it readable) |
| Notification, lock screen | System surfaces |
| Upload page (running order, publish, colours, artists) | The station's web upload page navigation |
| Stations (old list) | Superseded by Find a station; no longer linked |
| Test bench | Prototype only; not in the app |

## Name (hand-off 65, user 15 Nov)
The app is **Brocast**; the default station is **Brocast Radio** (tile initials `BR`). Every board and this spec now use these names (was Beach Sync / Beach Sync Radio / `BS`). The repository folder name is unchanged.

## Web player (hand-off 66, 18 Nov)
The web player's full spec is `design/handoff-66.md` (badge, notices, tokens, fonts, motion, R1–R6) with the layout replaced by `design/handoff-67.md` (photo-led v2, user 18 Nov). Boards: Web player, Web player · every state, Web player · desktop. Fonts in `design/web-fonts/`.

## Mesh details and the relay peer (hand-off 68, 23 Nov)
Full spec in `design/handoff-68.md`: the verbose Mesh details screen (this phone, station, connections with path and outcome codes, sets block counts, visuals/photos, traffic by peer and path), Raw trace, pattern hints, ways in (Settings › Advanced, Swarm › Details, Mesh card, Receiving), and how the relay appears as a peer (amber RELAY mark, square node, not counted as a listener). Navigation table addition: Mesh details ← Settings › Advanced › Mesh details; Swarm › Details; Mesh card. Raw trace ← Mesh details › Raw trace.

## Music folder, stations before, time rounds, station away, beat reports (hand-off 69, 23–28 Nov)
Full spec in `design/handoff-69.md`. Default music folder Documents/Brocast with a one-time notice; reinstall card "Found music from an earlier install"; Settings › Music folder (folder you choose / All files access / This app only). Find a station › Listened before rows with a QR share sheet (also the flashmob "Show my QR"). Settings › Time › Internet time rounds (1/5/10/30 min / Only when needed, default 10) with honest ± between rounds. Station away: "From listeners" (cyan) on the header and mesh card. Beat reports: hold the beat strip → What's off?; others-reported banner; station-head review with auto-correct at 3 agreeing. Swarm nym labels; Share over Wi-Fi Direct on mobile data (on). Navigation additions: Settings › Music folder; Settings › Time › Internet time; Find a station › Listened before › QR; Now playing › hold beat strip › report.

## Visualiser bottom dock (hand-off 70, user 28 Nov)
Full spec in `design/handoff-70.md`. Roll, caption and Settings in one bottom dock (nothing floats over the roll); caption left (set, track) and right (time, bar); Settings as a 44 px icon button in the dock's header; the Look picker (Nodes and the prototypes) is the last group in Settings.

## Country flags (hand-off 71, user 28 Nov: "emphasise global unity"; revised: "round flags only for nodes")
Full spec in `design/handoff-71.md`. Round flags (circle-flags, MIT) are used **only for Swarm graph nodes**. Everywhere else flags are rectangular 4:3 (flag-icons, MIT); both sets are bundled, and they replace the emoji flags and mono country codes. Swarm: each listener node is their country flag when they share it (grey disc with nym letters otherwise, `··` when relayed), plus a "Listening together from N countries" line with a row of 4:3 flags. The countries card and mesh card use 4:3 flags. Artist: 35×27 flag on the Now playing photo, flag + country caps line, a new "On air today · Artists from N countries" card (tap → Set list), 45×34 flag on the full-screen photo, a flag column in the Set list, and the flag in the notification artwork and at the Minimal level. Supersedes the "name only" rules of hand-off 56 for Minimal and the notification.

## Start a station, music first (hand-off 72, user 28 Nov)
Full spec in `design/handoff-72.md`. Replaces Name → Key → Music → Order (hand-offs 59–60) as the main way in: 1 Pick MP3/Opus files → 2 Your sets (list order = running order; tags, artwork, conversion and beats in the background) → 3 Name and colour (suggested from the music and the artwork) → 4 Review and publish → 5 Going on air (countdown, share, backup reminder) → Your station. Opus ≤ 160 kbps is kept as is; everything else is converted to Opus 160 on the phone. The 24-word backup is required before the first publish (user 28 Nov: "mandatory for people starting a station"); Review's button is "Back up 24 words, then publish". The older step screens remain under More options and for editing.

## Backlog and 28 Nov items (hand-off 73)
Full spec in `design/handoff-73.md`.
- **Beat counter** shows 3–7 cells with a metre tag, an ODD BAR tag for a single odd bar, and a `4/4?` tag when the metre is unsure. Settings › Screen › Always count in 4 (off by default).
- **Kept stats:** small unit words and wider middle column, so the figures never wrap.
- **VISUALS chip** has three states: Ready, Arriving and At the station. Everyone sees it.
- **In-app QR scanner:** an explainer before the system prompt, torch at night, a Found sheet with the station's four words, Denied and wrong-code states.
- **Lamppost sticker:** A6 with a 62 mm QR at error correction H. Your station › Share › Print a sticker.
- **Mesh gossip:**
  - the count is shown as "≈ N listening · seen from here";
  - countries are split into LINKED and HEARD, and heard-about peers get a dashed-ring flag;
  - station heartbeat: on air for 3 min, quiet from 3 to 6 min, then away.
- **Derived nym and nickname:** the nickname is always in quotes with a SELF-NAMED tag and never shown alone. The Swarm graph shows the derived nym only.
- **Blossom:**
  - Your station › Blossom: licence (checkbox, licence, attribution), servers, a manual Push with progress, Check, Push again, Remove, and plain-word errors;
  - listeners: a dotted "Blossom · domain" fallback source and a "Use Blossom servers" setting, off in Privacy mode.

## Web player v3, Share the station, station costs (hand-off 74)
Full spec in `design/handoff-74.md`.
- **Web v3 (desktop first):**
  - The right column adds the beat counter, a Sync card (green / grey / amber by size of ±, not by source), Later today with a Running order link, a co-listener line, and a footer with Headphones · Sync test · Share.
  - The clock sheet becomes the Sync sheet.
  - New tools: Measure against a phone (by microphone), headphone calibration, and a filmable Sync test.
  - Calmer Opening/Waiting; distinct Off air / Offline / Allowance. All nine polish points are accepted.
  - Phases: v3.0 / v3.1 / v3.2.
- **App:** a Share button right of Archive opens a sheet (link preview, link + Copy, Share…, QR code). The web Share works the same way.
- **Station manager:** a "Costs and Blossom" settings proposal (verdict line, resulting fetch order, Blossom use, servers, what goes up, pushing, phone timing).

## How the clock is set (app), station chat in Keet, Blossom defaults (hand-off 75)
Full spec in `design/handoff-75.md`.
- **How the clock is set (app):**
  - The web's round sheet, reworked for the app. It opens from the Now playing ± and inline in Time signals › NTP servers.
  - Each row shows the host and city, and the server's best of its last 4 answers.
  - GPS is shown as a narrow row: the safety check.
  - A "Now, between rounds" sawtooth shows how the ± grows until the next round.
- **Station chat:** a Chat chip on Now playing's station line opens the station's Keet room (`keet://chat/` from the signed catalog).
  - A one-time explainer comes first.
  - States: Get Keet, a Privacy mode warning, or hidden when there's no link.
  - Hosts add an optional "Chat room link" in Start a station › Review.
- **Blossom defaults** are decided (120/15/30 s, Blossom first when the host has no price, Monthly reminder, mirror off).
- **On air today card:** optional, in Settings › Screen, off by default.


## Clock diagnosis tile (h76, 5 Dec)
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


## React tile with Chat; Bolt and Arooo (h77, 5 Dec)
From the user, 5 Dec: "Move the button for keet chat to the React tile. Replace … the hands emoji for newly created emojis." The user clarified that **Bolt replaces 🙌** and **Arooo replaces 👋**; 🌊 is left as it is.

**Boards:** React tile with Chat · new emoji, and New reaction emoji · Bolt and Arooo (canvas y 7600 from x 45500).

**Exports:**
- `design/screens/react-chat.png`
- `design/screens/react-emoji.png`
- `design/emoji/bolt.svg`
- `design/emoji/arooo.svg`

## 1. Chat in the React tile (replaces the placement in h75 §2)
- **Remove** the Chat chip from Now playing's station name line.
- **React tile header:**
  - `REACT` and the counts (`🔥 1.4 k · ⚡ 610 · last min`) on the left.
  - The Chat chip on the right: 32 dp high, 44 dp touch target, with a speech-bubble icon.
  - When space is short, the counts wrap under REACT and Chat stays on the first line.
- **States** (unchanged from h75):
  - **Chat:** outlined.
  - **Get Keet:** accent; opens the explainer with keet.io.
  - **Privacy mode:** grey with an amber ▲; the warning comes first.
  - **First tap:** opens the Keet explainer, once.
- **No `keet://chat/` link:** no chip; the header is counts only.
- **Send reactions off, with a chat link:** the tray hides; the tile keeps its header with counts and Chat.
- **Send off, Show off and no link:** no tile.
- **Minimal screen level:** tray and counts are hidden; Chat stays in a header-only tile.
- **Screen reader:** "Chat, opens <station>'s room in the Keet app", read after the reaction buttons.

## 2. New reaction emoji
- **Bolt** (replaces 🙌): a glass lightning bolt with a rainbow rim and a spark at the bend. Screen reader: "Bolt".
- **Arooo** (replaces 👋): a wolf, head back, howling. Screen reader: "Arooo". Draw it at 1.15× the slot size so it matches the weight of the font emoji.
- Both are drawn for Brocast, with no emoji-font fallback. Ship them as vector drawables from the SVGs (64×64 viewBox); the web player uses the SVGs directly.
- Bolt below 20 dp: drop the blur filter and the inner highlight line.
- **Wire ids** become `bolt` and `arooo`. During the change, a received 🙌 is shown and counted as Bolt, and a received 👋 as Arooo, so old and new phones count together.
- Counts, the one-every-3 s limit, on-the-beat landing and the Swarm rise are unchanged.


## Channel picker pictograms and Woofer channel (h78, 5 Dec)
From the user, 5 Dec:
- "Improve the UI of the 'Stereo, Left, Right' switch so the user sees a line drawing pictogram of speakers when they hold the button for two seconds."
- "Create a 'Woofer' option … equalises the music so that the phone is effectively a bass speaker channel that will drive an external speaker."
- The user asked for this to be **built**.

**Boards:** Channel picker · pictograms, and Woofer channel (canvas y 7600 from x 46450).

**Exports:** `design/screens/channel-picker.png`, `design/screens/woofer.png`.

The app's current code is in `ui/ChannelControl.kt` and `ui/StereoScreen.kt` (h29 / h31 / h33 era).

## 1. The hold
- The channel chip on Now playing still ignores plain taps; the hint is now "Hold 2 s to change channel".
- **Hold:**
  - It now takes **2 s**, measured from touch-down (it was 0.8 s). A ring fills round the chip.
  - Haptics: a light tick at 1 s and a firmer one when the picker opens.
  - Moving the finger more than 12 dp cancels the hold. Letting go early does nothing.
- **Pocket guard** is unchanged: touches are ignored while the screen is off, locked or covered, and for 1 s after the screen turns on.
- **TalkBack:** the chip's custom action is "Change channel", with no hold needed.

## 2. The picker (bottom sheet "This phone plays")
- **Layout:** 2×2 tiles. Left · Right on the top row, Stereo · Woofer below. Each tile has a 120×72 dp line drawing, a name and one line of description.
- **Drawings:** stroke only, 1.8 dp, no fills except the cone centre.
  - **Left:** left speaker drawn with sound waves; the right speaker dashed.
  - **Right:** the mirror of Left.
  - **Stereo:** both speakers, with waves meeting in the middle.
  - **Woofer:** one square cabinet with a big cone (surround, cone, dust cap), two port dots and low waves either side.
- **Selected tile:** accent outline, tinted fill and accent drawing. The others are grey.
- **Tapping a tile:** applies **at once** with a 150 ms crossfade (not at the next Play). The sheet closes and an Undo toast shows for 6 s:
  - "Playing Left only"
  - "Playing bass only · below 120 Hz", with "Bass settings ›"
- **Chip:** Stereo is plain. Left, Right and Woofer are accent. The Woofer chip icon is a small cone in a box; the label is `WOOFER`.
- The **Stereo pair** screen in Settings uses the same four tiles instead of the 3-way switch.
- The channel returns to Stereo at every app start, as now.

## 3. Output rules
- **Phone's own speaker:** the Woofer tile is greyed and reads "Needs a speaker plugged in or on Bluetooth". Tapping it shows that line as a toast and changes nothing.
- **Wired or Bluetooth output:** Android can't tell headphones from a cable to a speaker, so Woofer is offered. Left and Right stay locked as now, with the note "Locked: may be headphones".

## 4. Woofer signal path (build this)
Applied to the PCM after decode and before the output, in this order:
1. Mono sum: `(L+R)/2` to both output channels.
2. **4th-order Linkwitz-Riley low-pass** (two cascaded 2nd-order Butterworth biquads, Q 0.707) at the crossover. The default is **120 Hz**; choices are 80 / 100 / 120 / 150 Hz.
3. **Bass level** gain, from −12 to +6 dB. The default is 0.
4. Optional **polarity flip** (×−1). The default is off.
5. **Look-ahead limiter** with its ceiling at −1 dBFS (about 5 ms look-ahead), so +6 dB on a loud set doesn't clip.

On the clock:
- Add the filter's group delay at the crossover (about 2.6 ms at 120 Hz for LR4) and the limiter look-ahead to the output-latency figure, so the bass lands on the beat with the other phones.
- When the crossover changes, recompute that delay.

Other behaviour:
- Coefficients are recalculated on a crossover change; reset state on a seek or a set change.
- **Persist** crossover, level and polarity. The channel itself is not persisted.
- **Bluetooth speaker:** until Headphone lag has been measured for that device, the Woofer sheet shows "Bluetooth adds ~180 ms; set it in Headphone lag".

## 5. Woofer · bass settings (sheet)
- **Opens from:** the toast's "Bass settings ›", a long-press on the Woofer tile, or Settings › Stereo pair › Woofer.
- **Contents:**
  - The pictogram and an explainer.
  - A response curve with the crossover marked.
  - Crossover chips, with the hint "Match the bass speaker: small portable 150 Hz, a real subwoofer 80–100 Hz."
  - The bass level slider.
  - The Flip polarity switch, with the sub-line "Try it if the bass gets thinner next to the other speakers".

## Not in this pass
- High-passing the other phones when a woofer is playing nearby. This could be a later setting.

## Test (please add to work-queue)
- Play a set on phone A in Woofer on a wired or Bluetooth speaker, with phone B in Stereo next to it.
- By ear: A gives bass only, and the kick lands with B's beat.
- Switch the crossover from 80 to 150 Hz: the change is audible and there are no clicks.
- At +6 dB on a loud track: no clipping.
- Phone A on its own speaker: the Woofer tile is greyed.


## Hand-off 79: User-run diagnostic test with a conditions questionnaire (6 Dec)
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


## Hand-off 80: Home "Enter the set" as a dock in the visualiser style (6 Dec)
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


## Hand-off 81: Now playing Mesh card, compact (6 Dec)
User, 29 Nov: "The mesh box is too large and suboptimally designed; it needs to be more interesting to the user and make better use of space."

**Board:** Now playing · Mesh card, compact (canvas x 45950, y 10000).

**Export:** `design/screens/mesh-card.png`.

## Layout: about 190 dp (was about 330)
- **Header:** as now, `MESH` plus the source chip (FROM LISTENERS cyan, FROM STATION accent, LOOKING grey).
- **Body: a 150×112 peer map on the left.**
  - YOU: white ring at the left middle, with a `YOU` label.
  - Up to 6 peers on an arc, nearest round trip first; more than that shows `+N`.
  - Each peer is a 21 dp round flag (circle-flags), with no names.
  - Line style shows the path: solid = direct, dashed = hole-punched, dotted = relay.
  - The peer serving the current block gets an accent ring and an accent line.
  - Blocks move along the lines at 1 s per line length (a block is 1 s of music). At most 2 in and 2 out per line.
    - Blocks in: filled accent squares, moving towards you.
    - Blocks you pass on: outlined T2 squares, moving away.
  - With Reduce motion the blocks sit still.
- **Body: three stacked figures on the right**, each a value over an 11 sp label:
  1. Rate (mono 16): `↓ 1.8  ↑ 0.6 MB/s` · "in · out".
  2. Peers (text 15 semibold): `5 peers` · "3 direct · 1 punched · 1 relay".
  3. Who served this block (text 15, ellipsised): a nym, "The station" or "This phone" · "this block, from Germany".

  Lines are fixed, so there is no layout jump. Values update every second.
- **One news line**, optional, with a top divider and a `›`. Only one shows at a time, in priority order:
  1. Station offline / order ends (amber): "Station offline since 15:00 · its order runs to 12:44"
  2. Relay only (amber): "Through a relay: slower, and it counts against the relay's allowance"
  3. Realignment in progress
  4. Alone (T3): "Others on this station will find you; nothing to do."

  Tapping it goes to the matching detail.
- **Mono footer**, optional: "Passed on 412 blocks · 38 MB today", and the number of reactions in the last minute.
- **Remove:** the explanatory paragraphs, the large amber box (now the news line) and the Connected / In / Passed on table.
- **Alone state:** the map shows YOU with three cyan rings (announcing). Figures: "No one yet", "Announcing · on the station's topic for 1 min" (beacons decision, 29 Nov), "↓ 0 ↑ 0".
- Tapping anywhere else opens Swarm.
- **TalkBack:** "Mesh. From listeners. 5 peers, 3 direct. Receiving 1.8 megabytes a second. This block from Opal Jackfruit Finch, Germany. Station offline since 15:00."


## Hand-off 82: Web player Ahead (block fetch progress) (6 Dec)
From web/docs/fetch-ui-desktop-request.md (30 Nov). This hand-off is for the **web** session.

**Boards:** Web player · Ahead (desktop, 1280 wide) and Web player · Ahead (phone) (canvas x 46450, y 10000).

**Exports:** `design/screens/web-ahead-desktop.png`, `design/screens/web-ahead-phone.png`.

## Status pill (always visible, under the track)
A 28 px pill: mono 12, a dot, a tinted fill. Clicking it opens Ahead: a right panel on desktop (1024 px and up), a bottom sheet below that.

| Pill | Colour | Meaning |
|---|---|---|
| `Filling · 7 s ahead` | accent | Fetching faster than it plays |
| `Ahead · 2:58` | T2 | At the fetch limit, resting |
| `Thin · 3 s ahead` | amber | Fetching slower than it plays |
| `Relay only · 2:58 ahead` | amber | Short limit, to spare the relay |
| `Gap at +0:41` | red | A block is missing; refetching |
| `Waiting · no peers` | grey | Nothing reachable yet |

## Ahead panel or sheet
- **Header:** `Ahead`, with the pill on the right.
- **Tiles:**
  - **AHEAD:** `aheadS`, with "no gaps" / "N gaps", or "at its limit" when relay-only.
  - **FILLING:** arrival rate ÷ real time, from the `fetched` log over the last 20 s.
  - **PEERS:** from the Mesh lines: "2 direct · 1 relay".
  - No FROM STATION tile until the engine says which peer served each block.
- **Strip:** the app's axis.
  - Linear 0–30 s with one tick per 1 s block, then log to +24 h.
  - Held span in accent, missing blocks in red.
  - In-flight blocks (window 4) are outlined squares above the frontier, with dashed drops onto it.
  - When there is a fetch limit, a dashed line marks it with `fetch limit 3 min` beside it, in amber when relay-only.
- **Note line:**
  - Normal: "Fetches the soonest blocks first, 4 at a time."
  - Relay-only: "Only a relay is reachable, so this page fetches just the next 3 minutes, to spare the relay's allowance. With a direct peer it fetches much further ahead."
- **IN FLIGHT:** a mono chip per in-flight block (`#4353`).
- **JUST ARRIVED:** the last 4–8 entries of the `fetched` log. Columns: BLOCK (set · #index), PLAYS AT (+m:ss), TOOK (ms), PATH.
  - PATH shows `—` until the engine reports it. Then direct is cyan and relay amber, as on the Swarm lanes.
- Refreshes once a second. With Reduce motion the squares are still.


## Hand-off 83: Small follow-ups from the bus (6 Dec)
## Lamppost sticker (h73 §5): the derived nym is 3 words (user decision, 29 Nov)
- The board now shows the station words as `cobalt · damson · heron` (colour · fruit · animal).
- The "Words to check" note now says "three words".
- The download line now reads `Get it free: github.com/high-altitude-dog/brocast/releases/latest`.
- The sticker PDF made from Your station › Share › Print a sticker should print the 3-word nym and this link.

## How the clock is set (h75 §1): the combine rule (user decision, 29 Nov 19:17)
- **Rule:** keep the overlap (Marzullo), then drop outliers by IQR among the survivors, then average what is left.
- **Steps:** now five: Ask · Each answer is a range · Keep the overlap · **Drop the odd ones (IQR)** · **Average the rest**.
- **Rejected rows** are **grey**, not amber. Each carries its reason as its label suffix:
  - `outside the overlap`
  - `outlier`
  - `round trip over 250 ms` (the new RTT cap)
- Tapping any row shows the technical caption, as in h75.
- The compare line stays: "Averaging the same answers would say ±41 ms."
- Main is building a first version; this replaces the amber treatment in h75.


## Home redesign (h84, 6 Dec)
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


## Hand-off 86: Responsive layout for phones and tablets, upright and on their side (BL-159, 11 Dec)

From the user, 8 Dec:
- Screen space is wasted at the left, right, top and bottom.
- Tablets get rotated between portrait and landscape often.
- Keep the UI and features organised in tiles.

Backlog: **BL-159** (this design). Build is **BL-160**. Related: BL-161 (each metric once), BL-162 (shorter SYNC tile), BL-164/165 (immersive visualiser, auto-hiding dock), BL-147 (Visualisations settings panel).

**Boards** (design canvas, row at y 14400): Responsive · the system, Responsive · Home on phones, Responsive · Home on tablets; row at y 16800: Responsive · Visualiser, Responsive · Satellites, Responsive · Settings.

**Exports:** `design/screens/h86-system.png`, `h86-home-phones.png`, `h86-home-tablets.png`, `h86-visualiser.png`, `h86-satellites.png`, `h86-settings.png`.

"Home" here is the Now playing screen (HomeV2); there is no separate Now playing screen to lay out.

### h86 §1. Window classes
Go by the **app window**, not the device, so split screen and freeform windows work. Read them from `currentWindowAdaptiveInfo().windowSizeClass` (material3-adaptive) or work them out from `LocalWindowInfo`/`BoxWithConstraints`.

| Class | When | Home | Visualiser | Satellites | Settings | Navigation |
|---|---|---|---|---|---|---|
| Compact | width < 600 dp | 1 column | stacked dock | sky full width, lists below | one list | top bar |
| Compact height | height < 480 dp, any width (phones on their side) | rail + 2 columns | one-row dock | sky left 470, pane right | index + detail | rail |
| Medium | width 600–839, height ≥ 480 | top bar + 2 columns | stacked dock, 24 gutters | sky ≤ 560 tall, lists side by side | index + detail | top bar |
| Expanded | width ≥ 840, height ≥ 480 | rail + 3 columns | one-row dock; settings as side sheet | sky left (fills height), pane 420 | index + 2 columns of groups | rail |

Compact height is checked first: a 915 × 412 phone is wide, but it is laid out as compact height.

### h86 §2. Spacing (dp)
| | Compact | Compact height | Medium | Expanded |
|---|---|---|---|---|
| Side space | max(12, inset) | rail, then 12 | max(24, inset) | rail, then 24 |
| Gap between tiles | 8 | 8 (12 between columns) | 12 | 12 |
| Columns | 1 | 372 + the rest | 2 equal | 3 equal |
| Tile width | full | ≥ 300 | 300–560 | 300–440; past 1440 dp of content the grid centres |
| Top | status inset + 4 | status inset + 4 | status inset + 8 | status inset + 8 |
| Bottom | nav inset + 12 | nav inset + 12 | nav inset + 16 | nav inset + 16 |

Today: Home uses 14 dp sides and 6 dp gaps. Compact becomes 12 and 8.

### h86 §3. Edge to edge
1. **Draw to every edge.** Every screen paints its background behind the status bar, the gesture or button bar and the cutout. `enableEdgeToEdge` is already on in MainActivity.
2. **Insets go on content, not on the screen.** Replace `safeDrawingPadding()` before `verticalScroll` (HomeV2, SettingsPage, Satellites) with content padding from `WindowInsets.safeDrawing`:
   - Tiles scroll under the status bar behind a scrim: a 24 dp gradient from bg at 95 % to 0.
   - The last tile stops at nav inset + 12 (16 on tablets).
3. **Side space is max(gutter, inset), never gutter + inset.** A 32 dp cutout on its side gives 32 dp, not 46.
4. **Pictures go to the edge; controls are inset.**
   - The visualiser canvas and the 3D sky draw behind every bar and the cutout.
   - Buttons, chips and text keep to the safe area.
   - VisualiserScreen's not-full-screen `safeDrawingPadding()` on the AndroidView goes; that is where the black bands come from.
5. **The rail owns the cutout side.** Its background runs under the cutout and 3-button nav. Its buttons start after the inset.
6. **Font scale 1.3:** tiles grow taller, never wider. A column that would fall under 300 dp drops a column instead (expanded → 2, medium → 1).

### h86 §4. Navigation: top bar or rail
- **Compact and medium:** the top bar as now. Four icon buttons (Settings, Time signals, Calibration, Share), then Find.
- **Compact height and expanded:** a `NavigationRail` on the start edge (72 dp on phones, 80 on tablets).
  - Find goes at the top, as a 48 × 56 outlined button with the scan icon and "Find".
  - The same four buttons follow, upright, in the same order.
  - Rail background `#0D1014`, with a 1 dp divider on its end side.
- The station line moves to the top of the first column.

### h86 §5. Home
Same tiles, same contents (h84, h80, h77, h81). Only where they sit changes.

**Compact** (360 × 800, 412 × 915): one column, as now:
top bar · station line · Now playing · Enter the set dock · beat counter · time and sky · glance row · last event · React · Mesh · Sync · Receiving · On air today · News.
- On 360 × 800 the fold falls after the glance row.
- On 412 × 915, the last event and React also come above it.

**Compact height** (915 × 412):
- Rail, then two columns.
- **Play column, 372 dp:** station line, Now playing, dock.
  - The beat counter folds into the dock header, which already reads `LIVE · BAR 165 · 4/4 · 124 BPM`. That way the column fits 412 dp without scrolling.
- **Right column:** time and sky, glance row, last event, then the rest.
- Each column scrolls on its own. A 1 dp divider sits between them.

**Medium** (800 × 1280):
- Top bar and station line across the full width.
- Then two equal columns in **one** scroll:
  - **Left:** Now playing, **live picture**, dock, beat counter, React, last event.
  - **Right:** time and sky, glance row, Mesh, Sync, Receiving, On air today, News.

**Expanded** (1280 × 800):
- Rail, then three columns:
  - **Play:** station line, Now playing, live picture (196 tall), dock, beat counter.
  - **Time:** time and sky, Sync, last event, On air today, News.
  - **People:** React, Mesh, Receiving.
- **The glance row is hidden.** Its tiles jump down the page, and here everything is already in view.

**Live picture** (medium and expanded only): the spare height goes to the visualiser itself.
- **Size:**
  - Medium: square, as wide as the column.
  - Expanded: 196 dp tall.
  - Radius 14, 1 dp border.
- **Labels:** `VISUALS · <look>` bottom left in mono 10. A `⤢ Full screen` chip top right.
- **Tapping it** opens the Visualiser, the same as the dock's caption does today.
- **It pauses (last frame, dimmed)** in each of these cases:
  - when scrolled off;
  - at Screen level Reduced or lower;
  - with Battery saver on;
  - when the set has no visuals (the tile then hides).
- No flashing rules apply as on the Visualiser.

**Tile widths:** every Home tile must work from 300 to 560 dp.
- Nothing has a fixed width except the time card's sky half (132).
- The dock's roll and the beat counter's cells take the tile width.

### h86 §6. Visualiser
The picture always fills the whole window, behind the bars and the cutout. Only the back button (44 dp, at the safe inset) and the dock are inset.

- **Compact and medium:** the stacked dock from h70.
  - Gutters: 16 on compact, 24 on medium.
  - The roll takes the full width, so its cells get wider, not taller.
- **Compact height and expanded:** the one-row dock from h70 landscape. Roll on the left (46 % of the width), caption on the right, Settings in the roll's header.
- **Camera re-fit:** on rotation and when the dock height changes, the camera re-fits to the space above the dock over 300 ms (instantly with Reduce motion).
- **Expanded, Visual settings open:**
  - The panel opens as a **380 dp side sheet** on the end side, not a bottom sheet.
  - The picture and dock take the rest of the width, and the camera re-fits to it.
  - The panel's contents are BL-147.
- Hiding the system bars and auto-hiding the dock is BL-164. This hand-off only says where things sit.

### h86 §7. Satellites
- **Compact:** order is headline, then the 3D box, edge to edge (no gutters, height as now), then level chips, BY SYSTEM and IN VIEW.
  - The level chips stay on one line (11.5 sp, 10 dp padding, no wrap).
- **Compact height:**
  - **Sky pane:** the left 470 dp, full height, behind the status bar and cutout. The back button and level chips sit on the picture.
  - **Right pane** (scrolls): headline at 28 sp, BY SYSTEM, IN VIEW.
- **Medium:**
  - The sky box is full width, capped at **560 dp** tall. Today it is `aspectRatio(1f)`, which makes it 800 dp tall.
  - BY SYSTEM and IN VIEW sit side by side in two columns.
- **Expanded:**
  - The sky box takes the width minus 420 dp, at full height.
  - A 420 dp pane on the right holds the headline, BY SYSTEM and IN VIEW, with a 1 dp divider.
  - Today the square box would be 1280 dp tall.
- **On rotation,** the sky keeps its camera angle, zoom level and the selected satellite.

### h86 §8. Settings
- **Compact:** one list, as now, with 16 dp gutters.
- **From 600 dp wide (and in compact height): index and detail.**
  - **Index** (200 on phones, 220–240 on tablets): Listening · You · Screen · Time · Archive · Delivery · Advanced · Developer.
    - Rows are 44 dp.
    - The selected row gets an accent tint at 12 % and a 3 dp accent bar on its start edge.
  - **Detail:** every group in order. Tapping an index row scrolls the detail to that group, and the index follows the scroll.
- **When the detail is 1100 dp wide or more** (expanded), the groups flow into two columns. That way a switch is never more than about 460 dp from its label.
  - Left column: Listening, You, Archive, Advanced.
  - Right column: Screen, Time, Delivery, Developer.
- **Sub-screens** (Internet time servers, Calibration and so on) open in the detail pane on wide windows, with a back arrow that returns to the group.

### h86 §9. Rotation
- **No orientation lock** on any screen.
- **Playback never restarts or drifts.** The session lives in SessionService, not the activity, so rotation is a layout change only. Test it while the set is playing.
- **Scroll stays anchored** to the top tile in view. Key the tiles so `LazyColumn`/`LazyVerticalStaggeredGrid` can keep the same anchor item.
- **Open things stay open.** A bottom sheet on compact becomes a side sheet on expanded, and back again.
- **Top bar ⇄ rail**, with the same buttons in the same order.

### h86 §10. Acceptance (BL-160's test)
Test Pixel, Galaxy and Moto, plus an emulated 10-inch tablet. Run each in portrait and landscape, at font scale 1.0 and 1.3. Pass when all of these hold:
- No clipped or overlapping text.
- No horizontal scroll.
- No gap wider than the gutters in this table.
- Playback and screen state are kept through rotation.
- Content passes under the status bar with the scrim.
- The visualiser and the 3D sky reach every edge.


## Hand-off 87: Build your own Home (BL-175, 11 Dec)

From the user, 11 Dec 12:07: "allow [users] to build their own screen by placing, deleting, and rearranging tiles."

Builds on h86 (responsive layout). Backlog: **BL-175** (this design); the build is **BL-176**, which depends on BL-160.

**Boards** (design canvas, row at y 19200): Arrange Home · phone; Arrange Home · tablet and rules.

**Exports:** `design/screens/h87-arrange-phone.png`, `design/screens/h87-arrange-tablet.png`.

### h87 §1. Getting into edit mode
There are three ways in:
- Hold any tile's **label** for 0.5 s. Labels have no other hold action. The beat-strip hold (h69) and the Stereo chip hold (h78) are not labels, so they keep their own.
- Settings › Screen › **Arrange Home**.
- **"Arrange this screen"**, a text button at the very bottom of Home.

A haptic tick plays on entry.

### h87 §2. Edit mode
- **Edit bar** (replaces the top bar or rail header):
  - Left: `Cancel`.
  - Middle: `Arrange Home`.
  - Right: `Reset`, then the accent `Done` pill.
- **Hint line** (T3 11.5): "Drag ⠿ to move · − to remove · sizes where a tile has them. Playback carries on."
- **Every tile:**
  - Gets a dashed accent outline at 45 %.
  - Gets a 30 dp strip above its content: place number (mono 10, T3), ⠿ handle, name in caps, the size control where the tile has one, and − (26 dp red-outlined circle).
  - Keeps updating its content live, but taps on the content do nothing.
- **The Play tile:**
  - Now playing and Enter the set together are one tile. It shows `🔒 always on Home` instead of −.
  - It can move, but it always stays first. In multi-column layouts it heads column 1.
- **Small tiles** (glance size) share a row, up to three per row. Each keeps its own mini strip: place, ⠿, ⤢ (make Full), −.
- **Below the last tile:** a dashed `+ Add a tile` button, 52 dp.
- **Playback** is untouched. The session isn't paused or re-laid out.

### h87 §3. Moving
- **Lift** with ⠿ immediately, or by holding anywhere on the tile for 0.3 s.
- **While lifted:**
  - The tile rises (1.5 dp accent outline, deep shadow, tilted 1°, offset 10/−6 dp).
  - The others slide apart.
  - A dashed accent slot shows where it will land.
- **Auto-scroll** near the top or bottom edge.
- **Drop:** haptic tick, and the place numbers update.
- **Reduce motion:** no tilt or slide; tiles swap places instantly.

### h87 §4. Removing, sizes, adding
- **−** removes the tile at once and shows a snackbar for 6 s: "Removed Sync · **Undo**".
- **Sizes**, only where a tile has a short form:

  | Tile | Sizes |
  |---|---|
  | Mesh, Ahead, React | Small (glance tile) · Full |
  | Sync | Line (BL-162's one line) · Full |
  | Live picture | Short · Tall |

  The segmented control is 22 dp, with the selected option on accent.
- **Add a tile** opens a drawer. It's a bottom sheet on compact and medium, and a 380 dp side sheet on expanded, where you can also drag a tile straight onto Home.
  - **Header:** "Add a tile", plus "N not on Home".
  - **Groups:**

    | Group | Tiles |
    |---|---|
    | PLAY | Live picture, Beat counter |
    | TIME | Time and sky, Clock diagnosis, Sync |
    | PEOPLE | React, Mesh, On air today |
    | LISTENING | Receiving, News on the button, Kept |

  - **Each row:** a 52 × 40 thumbnail, the name, a one-line description, and either `+ Add` (accent outline pill) or `On Home` (row at 60 %).
  - **+ Add** puts the tile at the end. TalkBack says "Added at place 9 of 9".
  - **A tile added in an app update** gets a cyan `NEW` tag in the drawer. It joins Home by itself only for people still on the default layout.
- **Each tile can be on Home once.** That also keeps BL-161's "each metric once".

### h87 §5. Done, Cancel, Reset
- **Done** saves and leaves edit mode.
- **Cancel** puts back the layout from before edit mode, after asking "Discard changes?" if anything changed.
- **Reset** asks "Put Home back the way it came?" and then shows a snackbar with Undo.

### h87 §6. One list for every screen size
- The layout is **one ordered list** of `{tileId, size}`, stored on the phone only (ScreenPrefs).
- **Compact** shows the list top to bottom.
- **Compact height, medium and expanded** flow it into columns in order (h86): down column 1, then column 2. Small tiles next to each other share a row.
- No per-device layouts, so rotation never reshuffles.
- **While the drawer is open as a side sheet,** the grid uses the space left (2 columns on a 1280 dp tablet) and goes back to 3 when the sheet closes.
- **Notices are not tiles:** first listen, taking back music, headphones name, Find help and order news still appear above the tiles when they apply.

### h87 §7. Default layout
People who never edit see h84/h86 exactly:
Play · Beat counter · Time and sky · Mesh (Small) · Ahead (Small) · React (Small) · Last event · React (Full)\* · Mesh (Full)\* · Sync · Receiving · On air today · News.

\*The glance row and the full cards are the same tiles today. For the default only, when a tile's Small size is near the top, its Full card also shows further down. Once someone edits, each tile appears once, at the size they chose.

### h87 §8. Screen readers
- Each tile in edit mode has custom actions: **Move up, Move down, Move to top, Remove, Change size**. Nothing needs dragging.
- The edit bar is announced as "Arrange Home. Editing. Done button."

### h87 §9. Acceptance (BL-176)
Run on a Pixel and on an emulated tablet:
1. Enter edit mode.
2. Move 3 tiles.
3. Remove 2 tiles, then undo one removal.
4. Add 2 tiles from the drawer.
5. Resize one tile.
6. Tap Done.

It passes when:
- The layout survives rotation and an app restart.
- Reset restores the default.
- TalkBack can move a tile without dragging.
- Playback never stops at any point.


## Hand-off 88: Immersive, full-screen visualiser (BL-164, 11 Dec)

From the user, 8 Dec: the visualisation screen doesn't use the whole screen.

Backlog: **BL-164** (this design). The build is **BL-165**: main does the app shell; the vis session does the page in `assets/visualiser/looks/`. Related: h70 (dock), h86 §6 (where the dock sits at each size), BL-147 (settings panel), BL-166 (defaults and wow).

**Boards** (design canvas, row at y 20600): Immersive visualiser · states, and Immersive visualiser · sizes.

**Exports:** `design/screens/h88-immersive-states.png`, `design/screens/h88-immersive-sizes.png`.

**Supersedes h86 §6 on one point:** the camera no longer re-fits to the space above the dock. It fits the whole window (see §3).

### h88 §1. Immersive by default
- On entry, hide the status and navigation bars with `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`. Leaving always shows them again. VisualiserScreen.kt already does both, but only when the page's Full screen setting is on.
- The page's **Settings › Display › Full screen** switch becomes **"Show the phone's bars"**, off by default. When on, the bars stay and the controls keep clear of them.
- A swipe in from an edge shows the bars over the picture for a moment. The picture and dock don't move.

### h88 §2. The picture reaches every edge
- **The WebView fills the window with no padding at all.** Remove both `safeDrawingPadding()` and the `displayCutout ∪ systemGestures.bottom` padding from the AndroidView.
- **The app sends the page its safe area** with `evaluateJavascript("window.setSafeArea&&setSafeArea(t,r,b,l)")`, in CSS px:
  - It covers the display cutout on each side, plus the bottom system-gesture zone.
  - When "Show the phone's bars" is on, it also covers the status and nav bars.
  - Send it on load and whenever insets change: rotation, a fold, or a window resize. Transient bars don't count as a change.
- **The page** keeps back, the dock, sheets and pills inside that safe area, and draws the 3D picture under everything.

### h88 §3. Camera
- **Fit:** the camera fits the whole window, not the space above the dock. Hiding or showing the dock never moves the picture.
- **Dock gradient:** while shown, the dock keeps its gradient (h70: rgba(4,6,11) 0 → .88 at 22 % → .96), so the bottom of the cloud stays readable under it.
- **Re-fit triggers:** only when the window size changes (rotation, split screen), or when Visual settings opens or closes as a side sheet on expanded screens (h86). The re-fit takes 300 ms, or is instant with Reduce motion.

### h88 §4. Controls auto-hide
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

### h88 §5. Warnings while hidden
- **Shape:** a pill at the top centre, inside the safe area. It's 82 % dark, with a 1 dp border in the warning colour and a dot.
- **Timing:** it shows for 4 s, one at a time, and doesn't bring the controls back.
- **Which warnings:**

  | Warning | Colour |
  |---|---|
  | "You're N ms out · resyncing" (over 5 ms) | amber |
  | "Clock lost · holding" | amber |
  | "Set ends in 1 min" | neutral |
  | "Downloads stalled" | amber |

### h88 §6. Screen on
- Keep the screen on (`FLAG_KEEP_SCREEN_ON`) while the visualiser is in front and a set is playing.
- Clear it after 2 min paused, and when leaving.

### h88 §7. Sizes
- **Phone portrait and tablet portrait:** the stacked dock, with gutters of 16 and 24 dp.
- **Phone landscape and tablet landscape:** the one-row dock (h86).
- In every size, the hidden state is the picture alone, edge to edge, including the cutout side.

### h88 §8. Acceptance (BL-165, as in the backlog)
Run on the Pixel and an emulated tablet, in portrait and landscape. It passes when:
- The canvas fills the screen with no bars and no letterboxing.
- The dock hides after 3 s and returns on a tap.
- A double tap still recentres.
- Warnings appear while hidden.
- The bars come back on leaving.
- The frame rate stays at or above the BL-061 baseline.


### h89 · Hand-off 89: Visual quality on every screen (BL-177, 11 Dec)

From the user, 11 Dec: optimise the visualisations for every screen type, so people with high-quality, high-DPI screens get the very best visualisation experience.

Backlog:
- **BL-177:** this design.
- **BL-178:** page build (vis, `visualiser/looks`).
- **BL-179:** app build (main).

Related: BL-165 (immersive), BL-166 (wow defaults: judge them at High or Ultra, then check Saver), BL-061 (frame rate baseline).

**Board:** Visualiser · quality on every screen (canvas y 22400).
**Export:** `design/screens/h89-visual-quality.png`.

### h89 · What the code does today (`visualiser/looks/main.js`, `look-nodes.js`, `post.js`, read 11 Dec)
- **Resolution:** `resize()` caps the render scale at **1.5 × devicePixelRatio** ("research §5"). On a 3× screen (Pixel Pro, Galaxy S Ultra, most flagship tablets) that's half the pixels on each side, so a quarter of the pixels, stretched.
- **Anti-aliasing:** `WebGLRenderer({ antialias: false })`, and the scene render target has no MSAA samples, so lines and points stair-step.
- **Point size:** `gl_PointSize = uSize`, about 2 render px and not scaled by the render scale. The sharper the screen, the smaller the nodes.
- **Adapting:** the fine scale only steps down once frames pass 32 ms (about 31 fps), and only steps up below 18.5 ms. Nothing aims for 90 or 120 Hz.
- **Wasted work:** `preserveDrawingBuffer: true` is always on, which costs a full-frame copy every frame. It's only needed for captures.

### h89 · 1. Quality tiers
| Tier | Render scale | Anti-aliasing | Bloom | Frame target | Colour |
|---|---|---|---|---|---|
| **Ultra** | the screen's own DPR (cap 3) | 4× MSAA (`samples: 4` on the scene target) | full chain, half-float | the display's rate (90/120) | Display P3 where allowed |
| **High** | up to 2× | 2× MSAA | full chain | the display's rate, at least 60 | Display P3 where allowed |
| **Standard** (today's look) | up to 1.5× | none | full chain | 60 | sRGB |
| **Saver** | 1× | none | half size, 2 levels (skip 1/16) | 30 | sRGB |

Within a tier, the existing fine scale still steps by 15 %, with a floor of 0.7 of the tier's scale.

### h89 · 2. Measure the screen (app → page, BL-179)
**Send on load and on change:** `window.setDisplay({...})` with:

| Field | Source |
|---|---|
| `dpr`, `wPx`, `hPx` | the physical size |
| `refresh` | the current rate |
| `refreshMax` | the highest refresh rate among the supported modes |
| `wideColor` | `Display.isWideColorGamut` |
| `hdr` | `Display.getHdrCapabilities` (reported, not used yet) |
| `lowRam` | `ActivityManager.isLowRamDevice` |
| `batterySaver` | Battery saver on or off |
| `thermal` | `PowerManager.currentThermalStatus`, plus `getThermalHeadroom` where available |

**The page adds** the GPU, from `WEBGL_debug_renderer_info`.

**Refresh rate:** while the visualiser is in front, set the window's `preferredDisplayModeId` to the highest-refresh mode at the current resolution. Restore it on leaving.

### h89 · 3. Start tier
- **The first time the visualiser opens on a device** (and again after each app update), run a silent **3 s benchmark**:
  - Draw the current scene at Ultra, then High, then Standard, behind the first-frame cover. Music is unaffected.
  - Pick the highest tier whose 95th-percentile frame time is under **80 % of the frame budget** (budget = 1000 / target fps).
  - Cache the result per device and app version.
- **Why? › Test again** re-runs it.

### h89 · 4. Adapting
- **Step down a tier:** if the 95th-percentile frame time stays over budget for 2 s.
- **Step up a tier:** after 15 s comfortably under 60 % of the budget, try one tier up.
- **Limit:** at most one tier change per 15 s.
- **Timing:** tier and resolution changes wait for the next bar 1, or the next cut on a drop, and cross-fade over 200 ms. They never happen during a drop.

**Heat and battery always win:**
- Thermal *moderate*: cap at High.
- Thermal *severe* or worse: Saver.
- Battery saver: Saver, 30 fps.
- Low-RAM device: High at most.

### h89 · 5. Same size in millimetres on every screen
- Set every size in **CSS px** × the render scale:
  - point size (`gl_PointSize = uSize * uDpr`);
  - line width (draw lines as quads, not GL lines);
  - label text;
  - bloom radius and the roll's cells.
- Nodes then look the same physical size on a 1.5× Moto and a 3× flagship. Ultra is simply sharper.

### h89 · 6. Wide colour
- **When to use it:** when `wideColor` is true and the WebView supports `drawingBufferColorSpace`. Set it to `'display-p3'` on Ultra and High.
- **Colours:** re-specify the 7 instrument colours and the station colour in P3, so the saturated greens, magentas and cyans no longer clip to sRGB.
- **Out of scope:** HDR output waits for WebGL support.

### h89 · 7. Cheaper for the same picture
- `preserveDrawingBuffer` only while capturing (`window.__capturing`).
- Half-float bloom targets only on Ultra and High.
- Skip the 1/16 bloom level on Saver.

### h89 · 8. Setting
In Visual settings, under LOOK (the panel itself is BL-147), add **Quality**, a 4-way segmented control:

| Option | Behaviour |
|---|---|
| **Auto** (default) | as above |
| **Best looking** | starts at Ultra; steps down only for heat, or when under 45 fps |
| **Balanced** | High at most |
| **Battery saver** | Saver |

Under the control, a mono 11 line shows what is running: `Now: Ultra · 1344 × 2992 · 120 fps · 4× MSAA · P3`. A **Why?** link opens one line per reason it isn't higher, for example:
- "Phone is warm (moderate): kept at High"
- "Battery saver on"
- "Frames under 90 for 2 s: stepped down at bar 1"

### h89 · 9. Acceptance (BL-178 + BL-179)
Run on Pixel, Galaxy, Moto and an emulated 10-inch tablet (2560 × 1600). The `perf=1` overlay and `frameLog` show the start tier and the steady tier.

It passes when:
- **Sharpness:** on any 3× phone that holds Ultra, a 1:1 screenshot crop shows no stair-stepping on lines.
- **Frame rate:** 95 % of frames meet the target over a 10-minute set.
- **Size:** nodes measure the same physical size (±10 %) on all phones.
- **Heat:** a 20-minute run shows no stutter from heat. Step-downs happen at bar 1, never mid-phrase.
- **Battery:** drain per hour is reported next to Standard.


### h90 · Hand-off 90: "Time and sky" becomes Local time + Time sources (BL-184, 26 Dec)

Request: user via main, 26 Dec 01:16 (design/feedback.md, "Time sources split").

**Boards** (design canvas, y 24000): Time sources · states, and Time sources · on Home and rules.
**Exports:** design/screens/h90-time-sources-states.png, design/screens/h90-time-sources-home.png.

This replaces the h84 "Time and sky" tile on Home:

| Old (h84 "Time and sky") | New home |
|---|---|
| Local time, GMT line, "you'd hear it within" | **Local time** tile |
| Source chip | "fed by" chip on Local time |
| Sky, "N of M in use", "would give ±X" | Satellites subtile of **Time sources** |

### h90 · Local time (h87 sizes: Full, Line)
**Content:**
- Label `LOCAL TIME · LONDON`: the phone's city, not its offset (user, 7 Dec; BL-144). Without a city: `GMT−7`.
- Flowtime as HH:mm:ss, 44 sp mono.
- GMT line, 11.5 mono T3.
- A **fed-by chip**: `● fed by satellites ±0.9 ms`, 10.5 mono, in the state colour.
- "you'd hear it within ±X", 11 sp T2.

**What the in-charge source shares with Local time** (colour is never the only signal):
1. **Edge colour:** Local time gets a 3 dp left edge in the state colour, matching the subtile's 1.5 dp border.
2. **A tag:** the subtile shows `↑ TIME` (mono 9, state colour) where its › would be.
3. **One pulse per second:** the seconds digits glow and the subtile's dot glows with them, 300 ms ease-out.

**No time yet:** the phone clock, in T3 with seconds in T4. A dashed chip reads "phone clock · not synced", plus "music waits for a time source". No edge, no pulse.

**Line size:** a single row, `00:23:02  GMT−7  ● satellites ±0.9 ms`.

### h90 · Time sources (one size; pinned in h87: can move, can't be removed, so the satellites stay on Home)
**Header:** `TIME SOURCES` on the left; `flowtime ±0.9 ms ›` on the right, which opens Time signals.

**Body:** two equal columns with an 8 dp gap.
- **Left:** the Satellites subtile, full height.
- **Right:** Internet, Nearby and Hold, stacked with 6 dp gaps.

The 1 + 3 layout holds from 300 to 560 dp. In tablet columns of 400 dp or more, the sky grows to 140 dp.

**Each subtile** (radius 12, padding 8/10, bg #0E1217, 1 dp LINE border). The whole subtile is the tap target.
1. Name, 10 sp caps T3, then › or `↑ TIME`.
2. Dot plus the state word, 13.5 sp bold.
3. ±ms: that source's own `errAt(now)`, mono 12 T1. Leave it blank when there's no fit.
4. One detail line, 10.5 sp.

**States.** Colour belongs to the state, not the source:

| State | Look | Meaning |
|---|---|---|
| IN CHARGE | lime, 1.5 dp lime border, lime tint 7 % | sets flowtime now |
| TAKING OVER | cyan; cyan border at 55 %; a 20 dp ring round the dot fills over 10 s | the challenger |
| READY | T2 | has a fit |
| SEARCHING | T3, three dots | no fit yet |
| OFF | T4, dashed border | off, no network, or nothing to hold |
| Hold in charge | amber, border and tint | flowtime runs on the last fit |

**Satellites subtile:**
- **Sky:** 106 dp, or 120 dp when Satellites are in charge, with the satellites in use ringed in lime.
- **While searching:** a slow sweep, one turn per 4 s.
- **Fading:** dots fade over 30 s as satellites drop.
- **Caption:** "4 of 9 in use · 3D fix". A second caption carries "taking over in 6 s" (cyan), "lead lost · starts again" (T3) or "a window helps" (amber).

**Countdown:**
- **Who counts down:** the GPS or NTP source that isn't in charge and whose error is below 0.8 × the chosen source's.
- **Running:** the ring fills over 10 s, the caption reads "taking over in N s", and at the switch both tiles swap over 300 ms.
- **Reset:** a single tick that isn't 20 % better drains the ring in 300 ms, sets the word back to READY, and shows "lead lost · starts again" for 3 s.
- **Code needs:** a FlowTime getter for the challenger and `challengerSince` (BL-173 needs the same one).

**Nearby:**
- READY ("· spare") while a Brocast phone on this Wi-Fi answers but this phone has its own fit.
- IN CHARGE only when there's no GPS or NTP fit.
- Never TAKING OVER.

**Hold:**
- Lit amber when `mode()` is HOLD. The detail line reads "from satellites · 12 min": the chosen source and the age since `lastInputBoot`.
- Below that, a 126 × 20 amber line plots the error since the last fit (±0.9 → ±2.1).
- A third line is reserved for the learned hold model, e.g. "learned drift 0.4 ppm" (BL-181).

**Taps:**
- Satellites → Satellites screen.
- Internet, Nearby, Hold → Time signals, scrolled to the Flowtime adjudication tile (BL-173), with that source picked.
- Local time and the header → Time signals.

**Default order** (h87): Beat counter → Local time → Time sources. On a 360 × 800 phone, Time sources starts at the fold.

**Reduce motion:** no pulse or sweep, and the ring moves in 1 s steps.

**Screen reader:** "Satellites, in charge, plus or minus 0.9 milliseconds, 4 of 9 in use. Opens Satellites." The countdown is announced at its start and at the switch only.

## First five minutes (26 Dec)
Hand-off 91 (BL-180). Full copy, states and rules: design/handoff-91.md. This section wins over "First listen", the "A station" sheet in "Find a station", and the first-run cards.

**Order of things:** music first, questions later. No Android question and no card before the first sound when there's internet.

| Step | Screen | Main action |
|---|---|---|
| Code read by any camera | Joining, through `brocast://station` or the join page | Listen |
| Opened with no station | Welcome (instead of Home) | Scan a code |
| Station known, nothing playing yet | Joining: Music · Time · Sound | Listen, from the first moment |
| First sound, once per phone | You're in step (6 s) | Carry on |
| After that | Home (h84, h87, h90 order) with one card slot under the station line | the card's |

**Ring:** 13 + 21 phones and one place for "you": dashed and empty (Welcome, join page), outside and off the beat (Joining), filled with a white outline (in step). 124 BPM opacity pulse 1 → 0.62; still with reduce motion.

**Rows:** Music, Time, Sound. A ring while busy, an accent tick when done, an amber ! when something is missing; that row opens with its fix. Problems don't block Listen unless there's no music or no time at all.

**Station name:** the three words, worked out from the key, before any connection. Never the key's characters.

**Card slot:** one at a time, two at most in the first session, Not now = 7 days, twice = never. Order: Listen to both → satellites → bring someone in → notifications → country (day 2).

**Permissions:** our own sheet first, then Android's question. After Android stops asking, the button opens Brocast's page in Android settings. Approximate location gets a message, never a silent switch-off.

**Home tiles:** no sample data. A tile with nothing real to show isn't on Home; Time sources is always there.

## Immersive visualiser: answers to the as-built notes (26 Dec)
- **Bottom-edge swipe:** dropped. A tap, a key, or a swipe that starts above Android's gesture area brings the controls back.
- **Paused:** dropped from h88 §4 and §6. Screen on while a set is on air, released 2 minutes after: good as built.
- **Back button:** the native 44 dp button stays at the top left. The page's header starts 56 dp in from the safe area's left edge, vertically centred on the button.

## Visuals menu (26 Dec)
Hand-off 92 (BL-147). Values, copy and the old-to-new map: design/handoff-92.md. This section wins over "Visualiser bottom dock" for the settings sheet, and over h88 §3 for where the picture sits while the sheet is open on a phone.

**Style for art-led screens (user, 26 Dec: "more Italian"):** few elements, large type, generous space, one gesture per page. No boxes inside boxes, no chips.

**Sheet:** 404 px on phones, right-hand panel (360 or 400 px) on wide screens. Top row: Scenes · Screen · Tune. The dock hides while it's open and the picture slides up without shrinking.

| Page | Holds |
|---|---|
| Scenes | Scene names at 44 px (Auto, Drift, Club, Chase, Stars, Lab, Mine) · the pad (calm to wild, far to close) · five beat effects |
| Screen | What's shown, on a small drawing of the phone · Comfort: No flashing, bars, movement, quality |
| Tune | Every other setting, one line each. Tapping a value leaves only that control on screen |

**Finger on the pad:** everything else fades out in 200 ms. **Auto:** the scene follows the set's sections on flowtime, the same on every phone.

**Accent:** the station colour, sent by the app. Instrument colours are fixed.

## Internet time (26 Dec)
Hand-off 93 (BL-125). Copy, states and the engine ask: design/handoff-93.md. Replaces the servers tile on Time signals and the Internet time servers page.

**Unit:** places, not servers. "36 places agree", "to within ±6 ms, 2 min ago".

**Dial:** your phone in the middle; direction = bearing, distance = round trip (√ scale, rings at 25, 100, 250 ms). Filled = used, ring = a little off or too slow (on the rim), amber × = disagreed, tick = no answer.

**Buttons:** Ask again (one round, answers replayed in order) · All places. No "Pick a fresh set" on the tile: every place is asked every round.

**Page:** Places · Choose · Add. Groups with large counts; a row opens to show its servers as counted or spare.

## Goosebumps (26 Dec)
Hand-off 94 (BL-167). Record format: design/handoff-94.md §4.

**Button:** 44 dp circle, 56 dp touch area, right edge, centre 264 dp above the bottom upright, 45 % up on its side. Off by default (Visuals › Screen › What's shown). Only on Auto with music playing.

**Tap:** fills with the station colour, hairs for 0.9 s, one tick; filled for 3 s, tap again to take it back. No count, no score, no prompt.

**Kept on the phone:** one CSV row per tap, and one per stretch the button was on screen. Shared only by Save a copy or a ticked line in Run a test.

## A station's new name (26 Dec)
Hand-off 95 (BL-205). Copy: design/handoff-95.md. Never "key", "moved" or "successor" on screen.

**Card slot order:** a new name comes before every h91 card and doesn't count towards their limit.

**States:** has a new name (while playing, with Change over now) → same station, new name (old and new words side by side) → "was …" under the station line for 7 days. Old code: says the new name before Join, makes no safety claim. Gone quiet: grey, after 24 h, only if the phone never had a next key.

## Flowtime adjudication (26 Dec)
Hand-off 96 (BL-173). Words and the look-ahead rule: design/handoff-96.md. First tile on Time signals; Home's Internet, Nearby and Hold subtiles open it.

**One line per source:** its width is that source's ±, on a linear scale, centred on one vertical line. The shortest sets the time. Ticks at 0.8 of the leading line: another has to fit between them for 10 s.

**Look ahead:** tap a source to silence it, drag from now to 6 h. The label says "What if". It never changes FlowTime.

**The word "nearest"** goes from the clock sheet and Time sources: every place is asked every round.

## One thing at a time (26 Dec)
Hand-off 97 (BL-213). Use for every new message, without waiting for a hand-off.

**Order:** what it's about (small) → what happened (large, six words at most) → what it means for you (what still works comes first) → one thing to do, at most one way out.

**Card:** 14 / 27 / 14, pills. Grey: nothing has stopped. Accent: good news. Amber: not working, and you can fix it. **Page:** 15 / 48 / 15, buttons full width at the bottom.

**Never:** a sheet over playing music, two filled buttons, "error", the name of a part of the system.

**Test results:** ✓ in T1, ▲ amber, ✕ red (tokens.json `result`). **Set lanes:** tokens.json `setLane`, fixed.

## New headphones (26 Dec)
Hand-off 98 (BL-126). Words, timing and file format: design/handoff-98.md.

**Card:** Home's slot, grey. "New headphones", the device's name at 27, a pencil drawing at the right that turns once in 12 s and can be dragged. Set them right · Not now. Never for a car. After the test: "In step now", with how late they were.

**Drawings:** twelve kinds, never a copy of a product, in design/assets/bluetooth. Lines in the station's colour, eight a second while turning. devices.json picks one by name, or by the kind Bluetooth reports.

**An output that was never measured** isn't "in step with everyone": the caption is "on time · headphones not set".

## One look (26 Dec)
Hand-offs 99 to 104 (BL-235). The user wants the look of h92 to h98 on every screen. Try it: design/new-look.html.

**The switch:** Settings › New look. Off gives today's screens back exactly. Both live side by side until the user says otherwise; this section describes the new ones, everything above it the old ones.

**Rules:** one thing first, at 40 or more; words, not capitals, codes or chips; space instead of boxes; every figure kept, at the end of its line, in mono; drawings from measured data only; one filled button; technical detail folds open in place; still unless time, music or a finger moves it.

**Sizes, colours, parts:** tokens.json `look`, h99 §3 and §4.

**Home:** station line, the set, Play, the live strip (its place always reserved), four words, one message slot, the clock, the sources, three figures, lines. Play and Stop never move: messages go below the player.

**Nothing is lost:** a figure on an old screen that a new one doesn't show goes in Technical detail.
