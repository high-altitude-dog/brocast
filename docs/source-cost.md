# Which source a block comes from (BL-045)

26 Dec 2026. **Written, never run.** The design is "Seeding priority" in the Pears spike's `desktop-seeder.md` (user, 7 and 29 Nov). Code: `pears/engine/cost.js` (the rules), `engine/hedge.js` (`steer`, which makes Hypercore follow them), `host/worklet.js` (`fetchMore`). It changes only the order and source of downloads. Nothing here touches the audio thread or heard time.

## Kinds of source, cheapest first

| Kind | What it is | How a phone knows |
|---|---|---|
| `local` | On the same Wi-Fi | The connection's path and address |
| `hairpin` | Same public address, but not over the Wi-Fi (a guest network) | The DHT tells each phone its public address |
| `listener` | Another listener across the internet | |
| `station` | The station | The signed catalog's `seeds` |
| `crowded` | A listener who shares an uplink with 5 or more others | Its hello says so |
| `slow` | Any of the three above, when blocks lately took over 4 s each | Measured, forgotten after a minute |
| `relayed` | Through a relay | The path |
| `billed` | The station, when it pays for each byte | The signed catalog's `billed` (`station.js --egress-billed`) |
| `metered` | A listener on mobile data | Its hello says so |

A hello can lie, but only about its own sender.

## The two rules

1. **Of those who hold a block, the cheapest with room is asked.** Equals take turns. If it hasn't come after 1 s another is asked too, or after 3 s if that one costs more.
2. **A block that would have to cross a dearer link is brought in by one phone.** Phones that can reach each other cheaply each draw a lot for the block, worked out from their keys and the block's number, so no messages are needed. The highest fetches it, and the others take it from that phone. Six phones at a venue then bring in about one copy of a set, not six. The station sends less in the same way when listeners can reach each other.

**What stops a phone waiting for nothing:**

- Music due within 60 s is fetched at once from whoever has it.
- A phone has its own share of blocks to fetch meanwhile. When only the others' are left and nothing has come for 5 s (20 s on mobile data), it stops counting on those neighbours for 10 min and fetches the blocks itself.
- Waiting is always for a higher lot, so phones can't wait for each other in a ring.
- Phones on older versions don't say they share, so nobody waits for them.

**Paid sources** (`billed`, `metered`) are asked only when nobody else has the block and it's nearly due: 2 to 5 min ahead for the station's paid traffic, 1 to 2 min for a listener's mobile data. Each phone's lot sets where in that range, so one asks first and the rest find the block there.

## Where it differs from the design

- **A listener comes before the station** even when the station's traffic is free, because the station's upload serves everyone.
- **The choice is per block.** The design could only choose whom to connect to.
- **No dialling a paid station by key only under pressure.** Phones stay connected to it, which costs little, and don't ask it for blocks.
- **Relayed neighbours on the same public address aren't dropped.** To notice them, phones would have to tell a peer behind a relay their public address. They rank after every direct source instead.

## For the user to decide

- **`--egress-billed` on a cloud station:** phones would no longer download whole sets from it ahead of time, only the next few minutes of what's playing. It's off unless the station is started with it. The 1 GB cap (`--cloud-cap-bytes`) works as before either way.
- **Sharing on a metered Wi-Fi** (a friend's hotspot): decided on 27 December (question 15) and built: see "On a hotspot" below.

## On a hotspot

Phones on one hotspot, and the phone that gives it, fetch the music about once between them and pass it on over the Wi-Fi, which costs nobody data.

- The app names the Wi-Fi's own networks (`near`, `["192.168.43.0/24"]`; `wifiNet`, `PearsEngine.nearNets`). Only an address in one of them, reached
  without a relay, counts as near. A mobile network's own 10.x addresses don't, as they are told apart by the interface's name.
- Such a phone keeps what it fetches, as on ordinary Wi-Fi, still only 2 hours ahead. It isn't announced to everyone.
- They find each other on a topic made of the station's key and the public address they share (`nearTopic`). HyperDHT then takes the short way over the Wi-Fi.
- **Nothing goes to anybody else.** To every other connection the engine says, for each core but the set list, that it isn't uploading. That is
  Hypercore's own field, so others don't ask. A request that comes all the same is dropped (`shield` in `guard.js`).
- Switching a hotspot on or off starts the engine again within about 15 s; the music plays on.

Not tried on phones yet: some hotspots keep the phones on them apart, and then each fetches its own copy, as before.

## Tests

`tools/engine-test.js` section 10 (rules, lots, six phones in a room, a made-up Hypercore), `tools/cost-test.js` (the real engine: three phones, a neighbour that brings nothing, a paid station). On phones: two phones on a guest network and a station elsewhere, then look at `swarm.from` in the status.
