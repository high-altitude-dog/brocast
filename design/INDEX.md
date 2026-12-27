# Design hand-off index

Purpose: one line per Claude Desktop hand-off (`design/handoff-NN.md`), so a session can find the right hand-off without opening all 70. Line format: `hNN | title | status | files | one-line summary`.

Status values: `new` (not built yet), `built` (in the app or tooling, tested or not), `superseded` (a later hand-off replaces it), `unknown` (no record found in docs/work-queue.md or comms/main.log; check the hand-off itself). Status is taken from docs/work-queue.md and comms/main.log as of 2026-12-06; hand-offs 1-55 mostly have no entry there, so most are `unknown`. Summaries are the hand-off titles; refine them when a hand-off is next opened.

`DESKTOP-QUEUE.md` (same folder) is the short list of what is currently assigned to Claude Desktop (priority order, open design requests, what Desktop finished). Code sessions keep it current; Desktop ticks items off and replies with a new hand-off.

`feedback.md` holds questions and answers between Desktop and Code. Archive split: pending Desktop's answer to the 'Working-set economy' proposal (INDEX.md, one slice per hand-off, archive split of feedback.md, cropped PNGs). Until then nothing is moved or copied into `design/archive/`, and feedback.md is untouched.

h01 | Hand-off 01 | unknown | handoff-01.md | Hand-off 01
h02 | the Teddington · Greenwich clock, and strict mode moved | unknown | handoff-02.md | the Teddington · Greenwich clock, and strict mode moved
h03 | notification, lock screen, and test bench states | unknown | handoff-03.md | notification, lock screen, and test bench states
h04 | track and set names, and answers to your notes | unknown | handoff-04.md | track and set names, and answers to your notes
h05 | the sub-second dial, Archive and Keep | unknown | handoff-05.md | the sub-second dial, Archive and Keep
h06 | first-use sharing prompt | unknown | handoff-06.md | first-use sharing prompt
h07 | sharing states, party option, Privacy mode | unknown | handoff-07.md | sharing states, party option, Privacy mode
h08 | live buffer | unknown | handoff-08.md | live buffer
h09 | calibration | unknown | handoff-09.md | calibration
h10 | swarm | unknown | handoff-10.md | swarm
h11 | Earcup result redesign | unknown | handoff-11.md | Earcup result redesign
h12 | Now playing, and the time-source pictogram | unknown | handoff-12.md | Now playing, and the time-source pictogram
h13 | Satellites | unknown | handoff-13.md | Satellites
h15 | Stereo pair | unknown | handoff-15.md | Stereo pair
h16 | artist photos and canonical artist names | built | handoff-16.md | artist photos and canonical artist names
h18 | channel control (Left · Stereo · Right) | unknown | handoff-18.md | channel control (Left · Stereo · Right)
h21 | Data and sharing | unknown | handoff-21.md | Data and sharing
h22 | Data and sharing, Advanced | unknown | handoff-22.md | Data and sharing, Advanced
h23 | Block provenance, Data log | unknown | handoff-23.md | Block provenance, Data log
h24 | Identity wizard | unknown | handoff-24.md | Identity wizard
h25 | Beat counter | superseded (by h27, h29) | handoff-25.md | Beat counter
h26 | Kept | unknown | handoff-26.md | Kept
h27 | Beat counter, no flash | unknown | handoff-27.md | Beat counter, no flash
h28 | Artist photos | unknown | handoff-28.md | Artist photos
h29 | Beat flash as an option | unknown | handoff-29.md | Beat flash as an option
h30 | Track ID review | unknown | handoff-30.md | Track ID review
h31 | Camera test card | unknown | handoff-31.md | Camera test card
h33 | Station directory | superseded (by h62) | handoff-33.md | Station directory
h34 | Sync view, output icons, headphones' names | unknown | handoff-34.md | Sync view, output icons, headphones' names
h35 | Pears steps 1–2 ideas | unknown | handoff-35.md | Pears steps 1–2 ideas
h36 | Swarm with real numbers | unknown | handoff-36.md | Swarm with real numbers
h37 | Mesh card on Now playing; counted split | unknown | handoff-37.md | Mesh card on Now playing; counted split
h38 | Co-listener countries | unknown | handoff-38.md | Co-listener countries
h39 | Sync view line mode | unknown | handoff-39.md | Sync view line mode
h40 | Countries, no minimum | unknown | handoff-40.md | Countries, no minimum
h41 | Upload page, running order, announcements; Kept long names | unknown | handoff-41.md | Upload page, running order, announcements; Kept long names
h42 | Satellites in 3D | superseded (by h45) | handoff-42.md | Satellites in 3D
h43 | Station colour; full-width beat counter | unknown | handoff-43.md | Station colour; full-width beat counter
h44 | real satellite data | unknown | handoff-44.md | real satellite data
h45 | Satellites in 3D re-work | unknown | handoff-45.md, satellites.png, satellites-3d.png | Satellites in 3D re-work
h46 | Swarm listener details | unknown | handoff-46.md | Swarm listener details
h47 | News on the headphone button | unknown | handoff-47.md | News on the headphone button
h48 | Satellites gesture hint | unknown | handoff-48.md | Satellites gesture hint
h49 | station news bulletin choice | unknown | handoff-49.md | station news bulletin choice
h50 | station name in the header, colour per set, news sources, boards caught up | unknown | handoff-50.md | station name in the header, colour per set, news sources, boards caught up
h51 | earcup three runs + codecs, busy Swarm, Buffer axis | unknown | handoff-51.md | earcup three runs + codecs, busy Swarm, Buffer axis
h52 | Time signals sources as a picture | unknown | handoff-52.md | Time signals sources as a picture
h53 | silent reactions, pass it on, you kept people listening | built | handoff-53.md | silent reactions, pass it on, you kept people listening
h54 | Now Playing box | unknown | handoff-54.md | Now Playing box
h55 | station colour for the play button, sync badge and running-order card (15 Nov) | unknown | handoff-55.md, now-playing.png, badge-states.png | station colour for the play button, sync badge and running-order card (15 Nov)
h56 | artist country flag (15 Nov) | built | handoff-56.md, admin-artists.png, artist-flag.png | artist country flag (15 Nov)
h57 | Receiving box under the clock (15 Nov) | unknown | handoff-57.md, home-receiving.png, receiving-states.png | Receiving box under the clock (15 Nov)
h58 | Where it came from (15 Nov) | built | handoff-58.md, block-sources.png, block-sources-views.png | Where it came from (15 Nov)
h59 | build and publish your own station (15 Nov) | unknown | handoff-59.md | build and publish your own station (15 Nov)
h60 | your own station, user's answers (15 Nov) | unknown | handoff-60.md, make-station-publish.png, my-station.png | your own station, user's answers (15 Nov)
h61 | Time signals on the beat (15 Nov) | built | handoff-61.md, time-signals.png, time-signals-beat.png | Time signals on the beat (15 Nov)
h62 | Find a station (15 Nov) | unknown | handoff-62.md, find-station.png, find-station-scan.png | Find a station (15 Nov)
h63 | Set list button + Receiving / Where it came from in Settings (15 Nov) | unknown | handoff-63.md, set-list.png, set-list-states.png | Set list button + Receiving / Where it came from in Settings (15 Nov)
h64 | a way into every screen (15 Nov) | unknown | handoff-64.md | a way into every screen (15 Nov)
h65 | Beach Sync → Brocast (15 Nov) | unknown | handoff-65.md | Beach Sync → Brocast (15 Nov)
h66 | web player page redesign (18 Nov) | superseded (by h67) | handoff-66.md, web-player.png, web-player-states.png | web player page redesign (18 Nov)
h67 | web player v2, photo-led (18 Nov) | superseded (by h74; web player) | handoff-67.md | web player v2, photo-led (18 Nov)
h68 | Mesh details (verbose status) and the relay as a peer (23 Nov) | unknown | handoff-68.md, mesh-details.png, mesh-trace.png | Mesh details (verbose status) and the relay as a peer (23 Nov)
h69 | bus items 23–28 Nov | built | handoff-69.md, music-folder.png, stations-before.png | bus items 23–28 Nov
h70 | Visualiser bottom dock (user 28 Nov) | built (visualiser, local commit) | handoff-70.md, visualiser-dock.png, index.html | Visualiser bottom dock (user 28 Nov)
h71 | Country flags (user 28 Nov) | built | handoff-71.md, swarm-flags.png, artist-flag-bold.png | Country flags (user 28 Nov)
h72 | Start a station, music first (user 28 Nov) | new (partly built: engine --chat; host UI open, BL-025/BL-027) | handoff-72.md, quick-station.png, quick-station-states.png | Start a station, music first (user 28 Nov)
h73 | bus backlog and the 28 Nov feedback.md items | built | handoff-73.md | bus backlog and the 28 Nov feedback.md items
h74 | Web player v3, Share the station, station costs and Blossom (28 Nov) | built | handoff-74.md, web-player-v3-desktop.png, web-player-v3-sync.png | Web player v3, Share the station, station costs and Blossom (28 Nov)
h75 | How the clock is set (app), station chat in Keet, Blossom defaults (29 Nov) | built | handoff-75.md, clock-round-app.png, clock-round-app-states.png | How the clock is set (app), station chat in Keet, Blossom defaults (29 Nov)
h76 | Clock diagnosis tile, redesigned (5 Dec) | built (uncommitted 5 Dec) | handoff-76.md, clock-diagnosis.png, clock-diagnosis-states.png | Clock diagnosis tile, redesigned (5 Dec)
h77 | Chat moves into the React tile; new reaction emoji Bolt and Arooo (5 Dec) | built (uncommitted 5 Dec) | handoff-77.md, react-chat.png, react-emoji.png | Chat moves into the React tile; new reaction emoji Bolt and Arooo (5 Dec)
h78 | Channel picker with speaker pictograms, and a new Woofer channel (5 Dec) | built (uncommitted 5 Dec) | handoff-78.md, channel-picker.png, woofer.png | Channel picker with speaker pictograms, and a new Woofer channel (5 Dec)
h79 | User-run diagnostic test with a conditions questionnaire (6 Dec) | new (BL-088/BL-089 pending) | handoff-79.md, test-choose.png, test-run.png | User-run diagnostic test with a conditions questionnaire (6 Dec)
h80 | Home "Enter the set" as a dock in the visualiser style (6 Dec) | new | handoff-80.md, enter-the-set.png | Home "Enter the set" as a dock in the visualiser style (6 Dec)
h81 | Now playing Mesh card, compact (6 Dec) | new | handoff-81.md, mesh-card.png | Now playing Mesh card, compact (6 Dec)
h82 | Web player Ahead (block fetch progress) (6 Dec) | new | handoff-82.md, web-ahead-desktop.png, web-ahead-phone.png | Web player Ahead (block fetch progress) (6 Dec)
h83 | Small follow-ups from the bus (6 Dec) | new | handoff-83.md | Small follow-ups from the bus (6 Dec)
h86 | Responsive layout: phones and tablets, upright and on their side; edge to edge (11 Dec, BL-159) | new (build BL-160) | handoff-86.md, h86-system.png, h86-home-phones.png, h86-home-tablets.png, h86-visualiser.png, h86-satellites.png, h86-settings.png | Responsive layout (11 Dec)
h87 | Build your own Home: place, remove, move and resize tiles (11 Dec, BL-175) | new (build BL-176) | handoff-87.md, h87-arrange-phone.png, h87-arrange-tablet.png | Build your own Home (11 Dec)
h88 | Immersive, full-screen visualiser: controls auto-hide (11 Dec, BL-164) | new (build BL-165, main + vis) | handoff-88.md, h88-immersive-states.png, h88-immersive-sizes.png | Immersive visualiser (11 Dec)
h89 | Visual quality on every screen: tiers, native DPR + MSAA, high refresh, P3 (11 Dec, BL-177) | new (build BL-178 vis, BL-179 main) | handoff-89.md, h89-visual-quality.png | Visual quality (11 Dec)
h90 | Home "Time and sky" split into Local time + Time sources (26 Dec, BL-184) | new (build BL-184, main) | handoff-90.md, h90-time-sources-states.png, h90-time-sources-home.png | Time sources split (26 Dec)
h91 | First five minutes: camera codes, join page, Welcome, Joining (Music · Time · Sound), in-step moment, one card slot, stall fixes (26 Dec, BL-180/185) | new (build BL-186 to BL-193) | handoff-91.md, h91-first-five-minutes-path.png, h91-first-five-minutes-screens.png, h91-first-five-minutes-after.png, h91-first-five-minutes-states.png | First five minutes (26 Dec)
h92 | Visuals menu: Scenes (names, pad, beat effects), Screen, Tune; bigger picture on phones (26 Dec, BL-147) | new (build BL-202, BL-203, BL-204, vis) | handoff-92.md, h92-visuals-menu-screens.png, h92-visuals-menu-scenes.png, h92-visuals-menu-sizes.png | Visuals menu (26 Dec)
h93 | Internet time: places round your phone, Ask again, All places (Places, Choose, Add) (26 Dec, BL-125) | new (build BL-207, after BL-208) | handoff-93.md, h93-internet-time.png | Internet time (26 Dec)
h94 | Goosebumps button in the visualiser, its log, Your moments (26 Dec, BL-167) | new (build BL-168 vis + main, BL-209) | handoff-94.md, h94-goosebumps.png | Goosebumps (26 Dec)
h95 | A station's new name: notice, old codes, gone quiet (26 Dec, BL-205) | new (build BL-206, main) | handoff-95.md, h95-new-name.png | A station's new name (26 Dec)
h96 | Flowtime adjudication, "Who sets the time": three lines, the shortest wins; look ahead (26 Dec, BL-173, BL-139) | new (build BL-214, main) | handoff-96.md, h96-who-sets-the-time.png | Flowtime adjudication (26 Dec)
h97 | One thing at a time: one card and one page shape for every message; twelve missing ones; answers to the 26 Dec as-built notes (BL-213) | new (build BL-215, main) | handoff-97.md, h97-one-thing-at-a-time.png | One thing at a time (26 Dec)
h98 | New headphones: card for a new Bluetooth device, twelve turning pencil drawings, how to hold it, in step (26 Dec, BL-126) | new (build BL-220, main) | handoff-98.md, h98-new-headphones.png, h98-twelve-drawings.png, assets/bluetooth/ | New headphones (26 Dec)
h99 | One look: the rules, the parts, the switch Settings › New look; answers to the 26 Dec questions (26 Dec, BL-235) | new (build BL-236, main) | handoff-99.md, h99-one-look.png, new-look.html (74 screens, clickable) | One look (26 Dec)
h100 | One look: Home and listening, with the lock page review (26 Dec, BL-235) | new (build BL-236, main) | handoff-100.md, h100-home-and-listening.png | One look (26 Dec)
h101 | One look: time (26 Dec, BL-235) | new (build BL-237, main) | handoff-101.md, h101-time.png | One look (26 Dec)
h102 | One look: people and the network, with Party here redrawn (26 Dec, BL-235) | new (build BL-238, main) | handoff-102.md, h102-people-and-network.png | One look (26 Dec)
h103 | One look: sound; you and your station (26 Dec, BL-235) | new (build BL-239, main) | handoff-103.md, h103-sound.png, h103-you-and-your-station.png | One look (26 Dec)
h104 | One look: settings, tests and tools, What leaves this phone, Brocast stopped, nothing to show, large screens, the web page (26 Dec, BL-235) | new (build BL-240, BL-241 main; BL-242 web) | handoff-104.md, h104-settings-tests-tools.png, h104-nothing-to-show.png, h104-large-screens.png | One look (26 Dec)
