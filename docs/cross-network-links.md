# Links between networks: why they fail, and what the app does (BL-036)

26 Dec 2026. Built, syntax-checked only: not yet run on a testnet or on phones.

## What the 28 Nov traces show

Pixel, Galaxy and the laptop station were on one Wi-Fi, the Motorola on another. To the station all three phones had the same public IP.

| Dial | Result | Took |
|---|---|---|
| Pixel to Motorola (5), Galaxy to Motorola (4) | `HOLEPUNCH_ABORTED` every time | 12 to 13 s |
| Motorola to Galaxy | failed twice, then **open, direct** | 0.4 s for the one that opened |
| Motorola to station, Pixel to station | some `HOLEPUNCH_ABORTED`, others open, punched | aborts 1 to 2.5 s; opens 1 to 13 s |

Two different faults share one error code. How long the attempt took tells them apart.

- **Long abort, about 12 s: only one direction works.** Inferred: the Motorola's router sat behind the main one (or beside it, behind the same public IP). Its private address can't be reached from outside, but it can reach out. HyperDHT tries for about 10 s and gives up.
- **Short abort, 1 to 3 s: the random-punch limit.** With a NAT that uses a new port for each destination (`randomized: true`, as the station's was that day), HyperDHT allows one random punch at a time and none for 20 s after the last. Without a relay, an attempt that has to wait ends at once. Hyperswarm stops after 4 tries, so a few of these use them all up.

Late joiners made both worse: a topic is looked up again only every 10 to 12 min. An older peer doesn't learn of a new one until then, and nobody tried the direction that works.

## What's built (our modules only; Hyperswarm and HyperDHT are unmodified)

| Part | Where | What it does |
|---|---|---|
| Dial-back | `pears/engine/dialback.js` | A peer's handshake arrives over the DHT, with its proved key, even when the punch then fails. If there's no link 13 s later, this node dials that peer. Nothing new is sent, so it works with older versions on the other side. |
| Earlier look-up | `findAgain()` in `pears/host/worklet.js` | With fewer than 3 neighbours and a peer given up on, or with none, the catalog topic is looked up after 1 min, doubling to 10 min. |
| Better traces | `conn` lines | `nat` (this phone's NAT kind), `punches` (which punch counters moved), `back` (a dial-back). |

Dial-back limits: one dial at a time, at least 10 s apart; per peer the pause doubles from 1 to 30 min; never the station (it has its own ladder), a blocked peer, or when there's no room.

**Not solved:** two phones that both have random-port NATs can't punch at all. That needs a relay (out of scope, user 28 Nov).

**Not changed:** HyperDHT's 20 s pause between random punches. It's an option on the station (`randomPunchInterval`), but the library sets it to protect cheap routers from port-table floods.

## Reading a trace

- `HOLEPUNCH_ABORTED`, 10 s or more: expect a `dial-back:` line on the other phone, then `"back":true,"outcome":"open"`.
- `HOLEPUNCH_ABORTED`, under 3 s, with `nat:"random"` on either side: the punch limit. The next try should be 20 s or more later.
- `PEER_NOT_FOUND`: the peer isn't on the DHT (gone, or receive-only).

Tests: `pears/tools/dialback-test.js` (rules only, under 1 s) and the phone test `0-crossnet` in `work-queue.md`.
