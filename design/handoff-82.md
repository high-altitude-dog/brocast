# Hand-off 82: Web player Ahead (block fetch progress) (6 Dec)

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
