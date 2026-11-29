# Hand-off 71 — Country flags (user 28 Nov)

**Revised 28 Nov 16:24, user: "round flags only for nodes."** Round flags are used only for Swarm graph nodes (and your badge on the centre phone). Everywhere else flags are rectangular 4:3.

User: "lets use round country flags for the nodes in the swarm. Lets also make the country flag of the artist more prominent across the app to emphasise global unity".
Boards: Swarm · round country flags (`SwarmFlags`), Artist country · more prominent (`ArtistFlagBold`), canvas x 43650 / 44100.
Exports: `design/screens/swarm-flags.png`, `design/screens/artist-flag-bold.png`.

## Flag artwork
- **Swarm nodes only:** round SVG flags from **circle-flags** (HatScripts, MIT), npm `circle-flags@2.8.3`, `flags/<iso2>.svg`.
- **Everywhere else:** 4:3 SVG flags from **flag-icons** (lipis, MIT), npm `flag-icons@7.6.0`, `flags/4x3/<iso2>.svg`. Corner radius 2 px (under 20 px high) or 3 px. Sizes are given as width×height.
- Bundle both sets for the countries in the app's country table (licence files alongside); nothing fetched at runtime.
- Every flag: the flag, then a 1 px inner line `rgba(255,255,255,.16)` so white flags (JP, KR) keep an edge, then a separator ring in the surface colour (2–3 px) where it sits on a photo or a line. Rectangular flags never overlap each other: rows are 4–5 px apart.
- Replaces the emoji flags from hand-off 56 (emoji render differently per phone) and the mono country codes from the Countries board.
- Unknown or disputed code → no flag (artist) or the grey disc (Swarm). Never a placeholder flag.

## Swarm nodes
- Node = the listener's flag, 28 px (22 px at 8+ nodes), 2.5 px background ring. While music comes to you: a 1.6 px accent ring at +4.5 px. Link lines, arrows and dashes unchanged.
- Country not shown (the listener hasn't turned on Show my country): grey disc `#1A1F26`, 1.2 px T4 stroke, two letters of the nym in mono T3.
- Relayed: grey disc with `··`, dashed link (country unknown, never guessed).
- You: the phone stays in the centre; your flag is a 16 px badge bottom-right only when your Show my country is on.
- Station and relay: unchanged (square tile, amber ⇄ RELAY square). Never a flag.
- Nym labels (hand-off 69) get a 3 px background-colour halo (`paint-order: stroke`) so lines can pass behind them.
- Layout note: keep a ~64° gap at the top for the station links; peers on the remaining arc.
- **Together line** under the graph: a row of up to 10 4:3 flags, 23×17, 4 px apart (most listeners first, wraps to two lines), "Listening together from N countries", sub "of N listeners you're connected to · M not shown". With one country: "Listening together in Canada". Hidden when nobody shows a country.
- Countries card rows: 23×17 flag + country name + bar + count (was a mono code). Mesh card Countries line: a row of 21×16 flags + `+N`. Listener list / Listener details: 19×14 flag + country name.
- Screen readers: "Amber fig heron, Canada, sending to you".
- Privacy unchanged (Countries board rules): a flag only for listeners with Show my country on; counts are of connected listeners only.

## Artist flag, more prominent
- **Now playing box:** 35×27 flag on the photo's bottom-right corner (3 px card-colour ring, 8 px overhang); 19×14 flag before the artist name (name now 14 px 600); a caps line `FRANCE · [SET NAME]` (11 px, .14em, T3).
- **On air today** (new card under the Set list button): the running order's countries as a row of 27×20 flags in play order, 5 px apart, the playing one outlined in the accent (2 px card gap + 1.5 px accent); "Artists from N countries · N sets, one running order, everyone at the same second". Shown when ≥ 3 countries are set. Tap → Set list.
- **Full-screen photo:** 45×34 flag + country in .2em caps above a 26 px name; then "heard with listeners in N countries" with up to 5 16×12 flags (connected listeners who share their country; hidden when none).
- **Set list:** 36 px flag column on every row (23×17 flag; duo = two 16×12 flags side by side, 3 px apart); subtitle `[Set name] · Country`; header shows the day's first 5 flags. No country set: empty column so names line up.
- **Two artists:** both flags side by side on the photo corner, both names in the caps line, operator's order.
- **Notification / lock screen:** flag drawn into the artwork bitmap (21×16 bottom-right, 2 px dark ring), so it's the same on every phone; system text still name only. *(Replaces "name only" from hand-off 56.)*
- **Minimal level:** now shows a 23×17 flag before the name. *(Replaces "name only".)*
- Station's own hour: no flag. Flags never tinted with the station colour; only a played Set list row dims (55 %).
- Screen readers: "[Artist], from France", flag read once as the country.
