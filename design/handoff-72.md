# Hand-off 72 — Start a station, music first (user 28 Nov)

User: "Design a screen and workflow so that a user can create and publish a new station on their phone by uploading some mp3 or opus files". Chosen: a music-first quick flow that **replaces Name → Key → Music → Order (h59/60) as the main way in**. Those step screens stay as *More options* and for editing later; Your station, co-hosts and the 24-word screens are reused.
Boards: Start a station · music first (`QuickStation`, 5 phones), … states (`QuickStationStates`), above the h59 boards on the canvas.
Exports: `design/screens/quick-station.png`, `design/screens/quick-station-states.png`.

## Flow (3 step labels: Music · Station · On air)
1. **Pick files** — "Start with your music". One big dashed button **Choose files** (MP3 · Opus · pick as many as you like) opens the system picker, multi-select, MIME `audio/mpeg`, `audio/ogg`, `audio/opus`. Row "Or from another app: Share › Brocast". Card "What happens next" (3 lines). Link at the bottom: "I already run a station: restore it from its words". The station key is generated in the background as soon as the first file is picked.
2. **Your sets** (step 1) — list of files; **the list order is the running order** (drag grip). Summary `5 files · 6 h 41 m`, "+ Add more". Row: grip, artwork 44 px (embedded picture, else note icon), title, artist with 4:3 flag (or "+ Add artist", optional), format chip (`MP3 320`, `OPUS 160`), length/size, status at right: reading… · NN % (converting, with bar) · beats… · ✓ ready · check (amber) · not added (red). Overall bar "Getting ready · 2 of 5" + free space. "Keeps going while you name the station. Pauses below 20% battery unless plugged in." **Next: name your station** enabled once one set is ready.
3. **Name your station** (step 2) — live tile preview; Name field; suggestion chips (most common artist + "Radio", your nym + "FM", first set's title); **Colour · from your artwork**: the 4 strongest artwork colours snapped to the station palette (+ More = full palette; Sky if no artwork); Play all day (on, "repeats about 3.6 times a day"); Start: As soon as ready / pick a time; "More options" row → line about it, tags, news button (the h59 fields). **Review**.
4. **Ready to go on air** (step 3) — tile, 24 h strip of the order (first pass full, repeats 40 %), table: Sets (n · length, "1 kept as Opus, 4 converted on this phone"), On air (time = publish + 10 min), Station words (4 words in the station colour), Station (this phone). Note on signing/announcing and editions. **Back up 24 words, then publish** (label "Publish when N more are ready" while sets are still processing; see the backup section).
5. **Going on air** — ring countdown "ON AIR IN 8:42" in the station colour; "Pier Nine is published"; checklist: Backed up the 24 words ✓ · Signed N sets and the running order (edition 1) ✓ · Announced on the mesh (N peers have your station record) ✓ · Waiting for listeners (now) · On air (time · first set). **Share your station** (the h69 QR sheet). Note: this phone is the station, keep Brocast open on Wi-Fi and power; if it goes away listeners keep playing (FROM LISTENERS). **Go to my station** → Your station (h59).

## Formats
- MP3 (any bitrate, CBR/VBR) and Opus (.opus/.ogg). Station format Opus 160 kbps stereo 48 kHz (~72 MB/h).
- Opus ≤ 160 kbps: copied unchanged ("Kept as Opus"). Everything else converted on the phone. Never upscaled; < 128 kbps gets the amber "may sound thin. Keep · Remove" note.
- Other formats (FLAC, WAV, M4A): row "not added — Only MP3 and Opus here. FLAC, WAV and M4A work in More options › Add sets." Unreadable: "Couldn't read this file. It may be cut short; try copying it again." Duplicate (same audio hash): "Already added. Left out." Under 1 min: amber note, allowed (jingle).
- Tags: MP3 ID3v2 TIT2/TPE1/APIC; Opus Vorbis comments TITLE/ARTIST/METADATA_BLOCK_PICTURE. No title → tidied file name (extension and underscores removed, trailing [YouTube ID] stripped per the 14 Nov rule). Country never from tags; asked only when an artist is added.
- Beats are found per set after conversion (station-calculated beats, 25 Nov decision).

## States (states board)
- Edit sheet (tap a set): artwork + format/length/beats; Title; Artist (+ country, photo); Artwork (from the file · replace · remove); Silence (trim found at start/end, on by default); Remove set / Done.
- Not enough space (red hint, "Needs about 480 MB, 210 MB free"). Paused (amber, battery < 20 %).
- Left half way: draft tile on Find a station "draft · 3 of 5 sets ready · not published" with Discard / Continue.
- Publish with no internet: cyan "Waiting to publish … On air moves to 10 minutes after that."

## The 24-word backup: required (user 28 Nov 16:44, "mandatory for people starting a station")
- Review adds a row **Backup — 24 words · required** (amber) "write them down and check 3 of them; about 2 minutes. Without them a lost phone means a lost station."
- The button reads **Back up 24 words, then publish**. It opens the h59 words screen and the 3-word check; publishing starts only when the check passes. Backing out publishes nothing and keeps the draft. No Later, no skip.
- Going on air's checklist starts with "Backed up the 24 words · checked 3 of them" ✓. The amber "Keep your station" hint is removed.
- Restoring a station from its words skips the backup.

## Ways in
Find a station › Start a station (now this flow) · Share › Brocast with audio files (opens step 2, or adds to your station if you already have one) · Your station › Add sets (step 2 screen).
