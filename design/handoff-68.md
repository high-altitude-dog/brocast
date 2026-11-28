# Hand-off 68: Mesh details (verbose status) and the relay as a peer (23 Nov)

User, 23 Nov: "the UI needs to be more verbose so the user understands what's happening. Assume the user is a smart developer." Brief: design/feedback.md "Verbose Pears status". Also answers the 19 Nov question "the relay as a peer".
Canvas: **Mesh details**, **Mesh details · raw trace**, **Mesh details · states and the relay**. Screens: design/screens/mesh-details.png, mesh-trace.png, mesh-details-states.png.
On screen say "mesh" and "peer-to-peer"; never the library's name. Engine error codes are shown verbatim (searchable).

## Mesh details (full screen)
Back `Settings`; `PEER-TO-PEER` / **Mesh details** / one line ("Codes are the engine's own, so you can search for them").
1. **Summary card**: status dot + one sentence (`Connected · 5 peers, 2 through the relay`), then one mono line of facts: `DHT ready · NAT randomized · station found (2 tries) · edition 14 · 3 sets complete · ↓ 1.31 GB ↑ 412 MB`.
2. **Filters**: All · Problems · N · Connections · Data (filter the sections/rows below).
3. **This phone** (key/value rows, 108 px label column, sub-line explains in plain words): DHT (ready · time, bootstrap nodes, routing table size), NAT (consistent / randomized in amber, with what it means for hole punching), Firewalled, Network (Wi-Fi SSID or mobile; Wi-Fi Direct ready + nearby count), Address (peers see it; Brocast shows only the country).
4. **Station**: Record (found after N tries · time, short key + four words), Catalog (edition, signed at, sets in order / in catalog, signature ✓), Relay (nym + RELAY mark, from the station code, open/closed, how many peers it carries).
5. **Connections**: pattern **hint** on top when one applies (amber card), then every attempt newest first: time (mono), flag + nym, **path chip** (LAN grey `#C4CBD2`, WI-FI DIRECT cyan `#5CE1FF`, HOLE PUNCH violet `#B79CFF`, RELAY amber, STATION grey `#8B95A1`), **outcome chip** (OPEN filled accent; PEER_CONNECTION_FAILED red; HOLEPUNCH_ABORTED amber; PEER_NOT_FOUND grey; TIMEOUT amber), RTT on the right, and a one-line reason ("Both sides randomized: a punch can't land. Using the relay."). After 6 rows: `N more · newest first` (expands).
6. **Sets**: per set in the order: name · when, total blocks, ✓ complete or %; a 6 px bar (already on phone = accent 45%, fetched and verified this session = accent, in flight = accent hatching, missing = `#1A1F26`); four mono counts: on phone, fetched, verified, proofs. Legend under.
7. **Visuals and photos**: Visuals (which sets, .viz + .nodes, size), Artist photos (N of M, who has none).
8. **Traffic** (this session): per peer ↓/↑ MB with a two-tone bar and its path chip; the relay row shows 0/0 (it forwards, nothing for itself); then **By path** stacked bar (relay, hole punch, station, LAN, Wi-Fi Direct) with a mono legend.
9. Buttons: **Copy as text** (whole screen as plain text for bug reports), **Raw trace ›**.
Live: rows appear as the engine reports them; counts update at most 4× a second; nothing animates beyond the status dot.

## Raw trace
The engine's TRACE lines (same as logcat tag BeachSync), newest first, mono 10.5 px, grid: time (ms) · kind · message; colour by outcome (accent open/ready, red error, amber warning/abort/hint, grey otherwise). Filters: all · conn · blocks · dht · errors. Keys shortened to 4 hex; long-press copies the full line. `● live`; Pause; Copy last 500 lines.

## Pattern hints (amber unless noted)
- **Client isolation suspected**: peers on the same Wi-Fi announce the station, LAN attempts fail, 0 LAN opens.
- **Double-randomized NAT**: HOLEPUNCH_ABORTED where both NATs are randomized; relay / Wi-Fi Direct are the only ways.
- **Station unreachable for 2 min** (grey): record not on the DHT; listeners with the sets keep you playing.
Summary-card variants: Starting (grey), Looking for the station (amber, with backoff), All direct (accent), Relay only (amber), Offline · flashmob (cyan: no internet, DHT off, Wi-Fi Direct peers, time from satellites).

## Ways in
Settings › Advanced › **Mesh details**; Swarm › **Details ›** (top right); the **Mesh card** on Now playing gains one mono line of counts (`5 peers · 3 hole punch · 2 relay · 0 LAN`) and the current hint in amber, tap → Mesh details; a **Details ›** link at the foot of Receiving and Where it came from.

## The relay as a peer (19 Nov question)
- **Mark**: amber `⇄ RELAY` tag after the nym wherever peers are listed; avatar is a rounded **square** with ⇄ in amber; on Swarm a square node, links through it dashed amber. Sub-line: `The station's relay · forwards for N peers · holds no sets`.
- **Peers carried by it** say `via <relay nym>` and their path is RELAY.
- **Counts**: never counted as a listener (listening counts, Kept people, countries). Traffic for itself is 0; forwarded traffic is shown on the peers it carries.
- **Station code screen**: under the QR, `⇄ RELAY  Includes the station's relay` / `Works on Wi-Fi that blocks phone-to-phone traffic`.
