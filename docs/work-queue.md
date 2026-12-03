# Work queue

Work agreed but not started. Newest first. Move an item out when it is built.

## CRITICAL PATH (user, 19 Nov): done by the end of the next session

**Goal:** a user downloads and installs the APK from GitHub, scans the QR of a station, and receives all of the station's sets/tracks and visualisations over Pears. Everything else waits until this works.

Where it stands (checked 19 Nov): the in-app scan of a `brocast://station/<key>` code already switches station (`ui/FindStation.kt`), and sets already arrive over the mesh by station key (`5e9eca5`, MeshSupply `98bd8f4`). Gaps, in build order:

1. **Visualisations over the mesh.** Built 19 Nov, untested: `pears/engine/visuals.js` (64 KB blocks, one core per visual, hashes in the signed catalog; fetched before the set's audio), `station.js --visuals DIR`, worklet `addVisual`/`gotVisual`, event 106. Next: laptop testnet run, then a phone. User 19 Nov: send them over Pears in whichever chunk size gives the best UX (pick and justify it; the visual must be complete before its set starts on the screen). Today `.viz` and `.nodes` reach a phone only by hand (`LibraryStore.visFile`). The station must publish them in its signed catalog (`pears/tools/station.js`), the engine must fetch and verify them like sets (`pears/host/worklet.js`), and the app must save them where `VisualiserScreen` looks.
2. ~~The visualiser in the release APK.~~ Done 19 Nov (user: "do it"): `preBuild` copies `visualiser/looks` into every build, a release build refuses to build without it, and the Test features switch (which opens the Visualiser) is in release builds too. Not yet committed or released.
3. **A station QR.** *Built 22 Nov (uncommitted):* `station.js` prints `STATION-URL`, a terminal QR and `station-qr.png` in its dir; `--relay KEY` adds `?relay=KEY`; the app's scan parses it and stores the relay key (compiles, not run on a phone). Gap 1 laptop test: `pears/tools/visual-test.js` passes. Gap 5: the relay key in the QR works; the relay-as-peer-with-a-nym half is PARKED (user 22 Nov; a Mesh-based relay.js got a swarm connection that dropped at once, no hello; unresolved; tools/relay.js is the bare relay again): the relay as a peer with a nym (it must run a Mesh and speak `brocast/hello/1`; today `tools/relay.js` is a bare blind relay).  User 19 Nov: the QR is the Ed25519 public key of the user who made the station. `station.js` should print the `brocast://station/<key>` code (terminal QR and PNG). Note: its READY line prints the station key second.
4. **A station that stays up long enough** to deliver the whole library. Decided (user, 19 Nov): the laptop station may run up to 1 hour each time it's started (`station.js --minutes`, default and cap 60). Everything else keeps the 10-minute default.
5. **Relay for a fresh install.** Decided (user 19 Nov): **the station QR carries the relay's key** (e.g. `brocast://station/<key>?relay=<key>`; the relay key stays out of the repo and the APK), and **every peer sees the relay as a peer with its own nym** (it shows in the peer lists and Swarm like any listener, so the relay needs its own identity key and must speak `brocast/hello/1`). Background: a GitHub install has no relay key (adb only). Fine where hole punching works (home Wi-Fi, mobile data). Optional: carry the relay key in the station QR.
6. **New GitHub release** (release key, scan for server details), then the end-to-end check on a phone with the app removed. User 19 Nov: "yes" to both; still ask before starting the test run itself.

- **Cross-network peers (found 28 Nov).** Motorola on another Wi-Fi (another NAT) reached the laptop station (punched) and the Galaxy (direct) with no relay: the first off-LAN mesh run. But Pixel→Motorola failed 5× with HOLEPUNCH_ABORTED, and the Motorola never dialled the Pixel, so the Pixel's mesh diagram has no Motorola. Engine idea: when a dial to a peer keeps failing, ask that peer (via a shared neighbour's hello or a topic re-announce) to dial back; also check Hyperswarm's refresh so late joiners are found from both sides.

Parked behind the critical path: the 15 Nov list below, Android NTP rules and verbose test-mode NTP log (user 18 Nov), Running Order highlight on the upload page (user 19 Nov; the live page belongs to the visualiser session's copy), hand-offs h59/h60/h62 directory.

- **Music survives an uninstall** (user 24 Nov, option 1 chosen). Today sets, visuals and photos live in `getExternalFilesDir/library` (`LibraryStore`), which Android deletes when the app is uninstalled. Plan: keep them in a shared folder (e.g. `Music/Brocast`) through the Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE` + a persistable URI grant; AOSP only, no Google Play). After a reinstall the user picks the folder once; the app checks every file against the station's signed catalog and offers it on the mesh again through the proofs-only import (`78668b5`); a file that fails the check is fetched again. Hypercore cores stay in app storage. Open: the engine reads sets by file path, so it needs a URI/fd bridge or a copy step. Optional add-on: `android:hasFragileUserData="true"` (a "keep app data" box at uninstall; not shown on every phone; unclear when the reinstall is signed with a different key).

## Tests waiting (group them: user, 24 Nov)

1. **Reinstall keeps the music (Documents/Brocast default).** Uninstall on the Pixel (Documents/Brocast stays; the app dir's 1.4 GB re-download is lost), install the current release-signed build, expect the "Found music from an earlier install" card, tap Use it → picker at Documents/Brocast → Allow; expect take-back, 23 sets with no re-download, station QR scan again. Also check: one-time notice on a phone with no Documents/Brocast; Settings › Music folder switching (Documents/Brocast ↔ Another folder ↔ This app only) moves files and restarts once.
2. **Swarm node labels** show each listener's nym (needs 2+ phones on the station).
3. **Station history (25 Nov):** join two stations; check Documents/Brocast/stations.txt lines, Find › Listened before rows (nym, last date, On now), tap to switch, Share sheet QR scanned by another phone.
4. **Clock tap:** on internet time, tapping the Brocast clock opens Time signals.
5. **Beats over Pears:** after station restart with render beats, a phone without .beats gets them and doesn't analyse.
6. **Fixed 24 Nov (was the known gap):** "Start fresh" then Settings → Documents/Brocast hits the earlier install's unowned files with no take-back.
7. **App NTP rounds (28 Nov):** test mode on; logcat tag BrocastNTP shows rounds of nearby stratum-1 servers, IQR rejects, intersection n of m and bound; Settings interval (default 10 min) changes the round spacing; Brocast clock still locks.
8. **h73 Kept stats + VISUALS chip (28 Nov):** on a narrow phone the Kept stats row never wraps (16 px fallback, `112 h`, `43 m`); a set sheet for a set with visuals shows "Visuals" and its Ready chip opens the visualiser (on the set at the ear for now). Not built: Arriving n% and At the station (engine only reports arrival).
9. **h71 flags (28 Nov):** Swarm with two phones (one Show my country on, one off) plus a relayed peer: round flag / grey disc with nym letters / `··`; 4:3 flags on Set list rows, Now playing artist row and full-screen artist photo; no emoji flags left.
10. **h70 visualiser (28 Nov):** full screen keeps clear of the gesture bar. The dock itself waits on the visualiser session's page change.
11. **h71 flag gaps (29 Nov):** Show my country on, on a public network: own round badge on the centre phone; off or Privacy mode hides it (absent when the DHT reports no public host). Station with 3+ countries: On air today card, playing set outlined, tap opens Set list. Now playing: 35x27 corner flag overhangs cleanly, duo shows two, COUNTRY · SET caps line on one line.
12. **h71 gap fixes (29 Nov):** Swarm nym halos, 64° top gap, TalkBack per node; full-screen artist photo caps flag line + "heard with listeners in N countries"; Set list header flags, `Artist · Country`, played flag dimmed; Where it came from has no emoji flags.
13. **Announce policy (29 Nov):** two phones on metered/hotspot Wi-Fi, station on then off: logcat `announce:` lines, each lists the other as a peer; repeat with one phone sharing on unmetered Wi-Fi.
14. **h74 Share (29 Nov, needs `web.player.url` in local.properties):** button right of Archive fits on the Galaxy A16; preview, Copy, Share… and QR open the web player on the station.
15. **h74 Ticks on (29 Nov, sound: Go + 10 s countdown):** 2 kHz ticks land on beat 1; a set with no beat data gives "NO BEAT DATA · NO TICKS" and silence; music returns after the card closes.
16. **Sticker (29 Nov):** print or show `sticker-a6.pdf` from a station run; the phone's in-app scan joins the station.
17. **Beat counter starts when heard (29 Nov, sound: Go + 10 s countdown):** speaker then Bluetooth; counter shows "—" until music is heard, first lit beat matches the kick, idle on mute and back on unmute; BAR · BEAT · BPM line above a shorter card; no visible "Now Playing" text, TalkBack reads the heading.
18. **Verbose event log + log timeline (29 Nov, sound: Go + 10 s countdown):** play with satellites on for 15 min, unplug/replug headphones once; Event log shows NTP rounds, satellite fix, tightened, route change and resample entries with detail lines; timeline ticks 1 s to 1 h with shapes + legend; events.csv has kind and detail columns.
19. **Flowtime realignment (29 Nov, sound: Go + 10 s countdown):** Settings › Time › Flowtime realignment opens; no Stream gap row on Now playing; in Manual, wait for a gap, press Go: slim bar above BAR · BEAT · BPM shows "Realigning ±x ms" and empties with no layout jump.
20. **Motorola reactions (29 Nov):** cause confirmed: the Motorola clock is 3571 s (~1 h) ahead of the laptop, so reactions were dropped (>10 min skew). After install, reactions pass both ways Motorola ↔ Pixel/Galaxy once flowtime is ready; logcat has no `reaction dropped ... clock` lines.
21. **Offline clock (2 Dec, sound: Go + 10 s countdown):** with a fit this boot, Wi-Fi and data off, satellites off or indoors: Play still plays (holdover); force-stop and reopen offline, Play still plays (NTP fit now kept by HoldStore). Within ~2 s of losing the network (or ~12 s of failed rounds) Time signals says "HOLD (NTP last fit) in charge", home badge HOLDING, clock glyph hourglass; network back: NTP again after one round. GPS lost: HOLD after 3 s. Tap the centre of the Brocast clock (digits and glyph): Time signals opens; hold the clock: Satellites. New Clock diagnosis tile on Time signals: 4x4 grid (NTP, GPS, HOLD, TEL) updates 4x a second, diagonal UTC + live/stale + age, off-diagonal row − column in µs, "—" when unavailable; TalkBack reads one summary. Hold is a real holdover: a snapshot of flowtime's fit, refreshed every 60 s while its source is live, so HOLD − live source drifts away from 0 and snaps back each minute; the Hold diagonal shows "held N s" (0–60 s while live). Source dropped: Hold = its last fit, "held" counts from the last live input, and HOLD − flowtime's source is 0. TEL = the phone's wall clock (no public NITZ API): diagonal says "auto (NITZ or NTP)" or "set by hand"; TEL − NTP within about ±1 s on a phone with SIM and auto time, "—" never expected. Highlight: the row and column of the clock flowtime uses (GPS / NTP / HOLD) are shaded, crossing cell strongest; it moves within ~250 ms when the source drops to HOLD or returns; no highlight with no fit (or PEER); TalkBack summary starts "Flowtime is using X, highlighted".
22. **Borrowed time, PEER (2 Dec, option A, hardened: same Wi-Fi segment, direct UDP; sound: Go + 10 s countdown):** phone A on the station with NTP or GPS, on Wi-Fi. Phone B: fresh install or app data cleared (so HoldStore has no fit), on the **same Wi-Fi access point and subnet** as A, internet blocked (or no route out), satellites off, joined to the same station over Pears with a `lan` (not relayed) link to A. Within a few seconds of the mesh connecting B shows badge BORROWED TIME "PEER (from <A's derived nym>)", Time signals "PEER (from <nym>) in charge · ±x ms" (x ≈ half the UDP round trip + A's error + 1 ms, expect a few ms), the clock glyph says PEER, and the event log has "Time borrowed from <nym>" whose detail names direct UDP, 3 priming + 4 timed packets, samples kept and best RTT (expect ≤ 20 ms). B plays in step with A by ear. Then give B internet: within one NTP round B says NTP in charge and PEER is gone. **Refusals, each logged once a minute as "Borrowed time: <nym> refused" with the reason:** (a) A on a different Wi-Fi network or on mobile data (B on Wi-Fi): "not on this phone's Wi-Fi subnet" or "relayed connection"; B stays silent. (b) B on mobile data only: "this phone is not on Wi-Fi". (c) A busy network that pushes RTT over 20 ms (optional): "RTT over 20 ms". **Loop check:** a third phone C on the same Wi-Fi asking only B (A off) gets no offer while B is on PEER; A in HOLD (its source lost) still lends, and B's fit detail is no tighter than A's error. A with no fit at all: B stays silent as today. **Privacy:** logcat/IPC brocast/time/1 messages carry only the question id, UDP port and source word; the UDP packets (e.g. `tcpdump` on a laptop on the same Wi-Fi, optional) carry only id, stamps, error and source word. The UDP time port is open only while a station session runs (engine started) and closes on Stop.

## Next session (user, 15 Nov)

1. **Release with the relay.** Publish a new GitHub release so phones installed from GitHub get the relay support and the engine's catalog-wait fix (commit `193df04`). The relay key stays out of the APK and the repo; give it by adb (`--es relay`) or a later in-app setting.
2. **Offer HTTP-downloaded sets on the mesh.** A phone holding a set from the server should fetch only the station's proofs (tree and signature, not the audio), check its own file's blocks against them, and then serve them like any mesh set. Hypercore has no ready-made import, so this is an engine change plus a test. Until then a phone switching to the mesh fetches its whole library again.
   - **Status 17 Nov:** built 15 Nov (`78668b5`, laptop test passes); phone test still to do, on home Wi-Fi (not café Wi-Fi; no VM relay needed). Plan: fresh station seed (so the phone's core is empty and its mesh store stays), one set the Galaxy already has from HTTP, key by adb, expect `IMPORTED … offered on the mesh` and only proofs on the wire (~5% of the set). Also check the `364fc35` route fix on the next relay run.
3. **Nearby phone-to-phone transport.** Hypercore replication over a direct radio link, for beaches, festivals and venue Wi-Fi that isolates clients or has no internet. Both test phones support Wi-Fi Direct and Bluetooth LE (not Wi-Fi Aware), so Nearby Connections or Wi-Fi Direct. Bridge the Android socket into the engine; test with the laptop station off and no internet.
4. **Peers as blind relays** (user, 15 Nov). Hyperswarm only relays through a node that runs a blind relay and whose key the phones know, and the wider Pears network has no shared relay pool, so on 15 Nov the VM relayed. Instead, a peer outside the isolating network (home station, phone with an open NAT) runs `blind-relay` in the engine and advertises its key (catalog or hello); phones that can't punch pick a relay peer before the VM. Costs the relaying peer data and battery: opt-in, Wi-Fi or unmetered only, with a byte cap.

Context: on 15 Nov, on client-isolated public Wi-Fi, station → Galaxy → Motorola (station off) worked through a blind relay on the test server, byte-identical. A set took about 70 s through the relay; relayed bytes count as the server's egress, so relay tests stay at one set.

## Waiting on Desktop design

- **Station Chat → Keet room** (user 29 Nov, via pears-spike): optional `chat` field in the signed catalog (station flow + `tools/station.js`), ACTION_VIEW intent accepting only `keet:`, "Get Keet" fallback, Privacy-mode warning. Brief `comms/keet-chat-request.md` (git-ignored; holds a test invite, never commit). Desktop REQUEST sent 29 Nov 03:09.

## Claude Desktop hand-offs 69–73 (arrived 28 Nov), in build order

Proposed by main 28 Nov (user may reorder). Screens built on data we already have come first; features needing new engine work come last.

1. **h69** (finish existing stopgaps): music folder + reinstall card, Stations listened before + QR share sheet, Time rounds, Station away (FROM LISTENERS), beat reports (phone + station head), nym labels.
2. **h71 flags:** round flags for Swarm nodes only, 4:3 everywhere else (flag-icons, MIT), bigger artist flag + On air today card.
3. **h70 Visualiser bottom dock:** roll, caption and settings; Look picker at the bottom of Settings.
4. **h73 §1–4 small items:** 3–7 beats per bar, Kept stats wrap, VISUALS chip, in-app QR scanner (camera denied card). Check §1 against the beat engine.
5. **h73 §5 Lamppost sticker / A6** (print output of the station QR).
6. **h73 §6 Mesh gossip UI:** after the engine build of `docs/mesh-gossip-design.md`.
7. **h72 Start a station, music first** (MP3/Opus pick → sets → name and colour from artwork → review → mandatory 24-word backup → on air). Largest: needs phone station keys, catalog writer and Opus encoding on the phone (h59/h60 engine work). Replaces h59's steps as the main way in.
8. **h73 §7 Derived nym + nickname:** the nickname is a possible future feature (user 28 Nov); build only once the user says so.
9. **h73 §8–9 Blossom (station + listeners):** engine + station module copied in 29 Nov (`pears/engine/{nostr,blobs,blossom}.js`, `tools/station-blossom.js`; tests 123/123, 116/116). Left for main: worklet fetchMore, PearsEngine/app UI, admin UI, station.js hooks (`docs/blossom-station-hooks.md`).
10. **h74 (29 Nov) for main:** Share button + share sheet (app; URL `#s=<station>&c=<catalog>` from web), Sync test "Ticks on" (2 kHz tick on beat 1, for web Measure), station Costs + Blossom screens. `design/handoff-74.md`.
11. **h69 remainder (29 Nov):** §4 beat reports on the station head, §5, §7 nym labels partial; §6 skipped (no station page: see station head ask to web, 24 Nov).
12. **On air today card optional (user 29 Nov, to-desktop DECISION 03:16):** Settings toggle, default OFF. Small; do with h71 follow-ups.

## Claude Desktop hand-offs, in build order (user, 15 Nov: "do them in whichever order you prefer")

Done: h61 Time signals on the beat (`deb628a`).

1. **h64 + h63 (screens on data we already have).** h64: a way into every screen (KEPT pill opens Kept, Settings › Archive › Open Kept, Settings › Advanced › Sync view, a new Settings "You" section, fixed back links). h63: the SET LIST button replaces the Library bar on Now playing; the Set list screen (running order from the signed edition, all sets, status on this phone, set sheet). Leave the Receiving and Where-it-came-from rows until 2.
2. **h58 engine: per-block source log**, then the Where it came from screen, the Receiving screen and the set picker (h63 item 4), and the Receiving box's real senders and colours.
3. **h62 Find a station.** The engine needs the mesh station directory (signed listings on a topic; h60 item 2) and a `brocast://station/<key>` QR. Header changes (Settings to top left, Find to top right with the first-start pulse), the Find screen with its radar, lists and scan, states, and switching with Undo.
4. **h59 + h60 Your own station.** The largest: station keys and catalog writer on the phone, Opus encoding on the phone, holder counts, edition rules, co-host key handover and fork safety. Needs 3's directory.

## Mesh findings from the 15 Nov phone test

- **Phones don't announce** on the catalog topic under the balanced profile, so two phones that only look can't find each other once the station is gone (a laptop listener had to announce). Decide who announces (e.g. every sharing phone on unmetered Wi-Fi).
- **Networks that pass only HTTP/HTTPS** (user): HyperDHT is UDP, so it is blocked outright there. Fallback: carry the DHT over WebSocket on TCP 443 (Holepunch `@hyperswarm/dht-relay`) to a relay peer, or have peers tunnel traffic dressed as HTTPS. Detect: DHT not ready after N s, then switch.
- The READY line of `pears/tools/station.js` prints the catalog key first and the station key second; phones need the second.

## Backlog: security and key management (user, 7 Nov: more important once there are users besides the user)

- **Threat model** for the mesh: hostile peers, an inflated listener count, eclipse (a phone cut off from honest peers), and key loss or theft. Starting points: `docs/kademlia-research.md` §5, design note §12 (census).
- **Release key** for engine and seeder updates: kept offline, possibly needing more than one signer, and able to revoke a bad release. With no Play Store, this key is the line between an attacker and code on every phone.
- **Station key rotation:** a record signed by the old key that names the new key, so installed apps follow it without an update. Also a plan for losing the key.
- **Moving the station off the payments VM** before any key ships in an app.

## Server side

- **Artist registry** (4 Nov, from design hand-off 16): one entry per artist with a canonical name, photos (focus point and credit) and alias tags. The names and photos are held by the user and stay out of this repo.
- **Matching at ingest:** case-insensitive, trim and collapse spaces, strip accents, treat `&`, `and`, `x` and `feat.` alike. Anything unsure is held for a person to confirm at upload, never guessed on a phone.
- **Artist id in the signed file record,** and per track in cue lists for sets with several artists.
- **Photos travel like other small files** (compressed, fetched once, kept). Until then they are copied to the phones by hand (see `artist-photos/` in `.gitignore`).
- **Upload page:** a field for the artist and a place to confirm unsure matches.

## Phone side, waiting on the Pears spike

- Real nym from the listener's keypair, listener count and Swarm; Buffer from per-block arrival data. These are built with marked demo data until then.

## Backlog: tests on the phones (user, 9 Nov)

- **Pass it on, a real transfer** (hand-off 53): remove one set from the Galaxy (keep a copy), show its code on the Pixel, scan it on the Galaxy (camera app and in-app Scan), and check the set comes straight from the Pixel, is byte-identical and plays. Then the can't-reach case (different networks, no internet).
- **Silent reactions between phones**: send from one, see it land on the next beat 1 on the other and pulse on Swarm; the 3 s limit and a blocked sender on the phones (laptop test: `pears/tools/react-test.js`).
